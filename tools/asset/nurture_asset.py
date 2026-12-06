#!/usr/bin/env python3
"""
nurture-asset: turns a text card into the pictures a tank asset is made of, checks
them against the tank's rules, and shows them in the real tank shader.

    python3 tools/asset/nurture_asset.py all     <card folder> [--out <folder>]
    python3 tools/asset/nurture_asset.py build   <card folder>
    python3 tools/asset/nurture_asset.py check   <card folder>
    python3 tools/asset/nurture_asset.py preview <card folder> [--out <folder>]

Needs Python 3 with Pillow, and Chrome (or Chromium / Edge) for the shader bake,
the SVG bake and the preview. Blender is only needed for cards whose generator is
"blender". See README.md beside this file.
"""
import argparse
import base64
import hashlib
import io
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

from PIL import Image, ImageDraw

HERE = Path(__file__).resolve().parent
REPO = HERE.parent.parent
WEB = HERE / "web"
SHADERS_KT = REPO / "app/src/main/java/dev/nurture/pt1/ui/ink/InkShaders.kt"
REGISTRY = REPO / "assets/tank/shapes.json"

LOOK_PX = 256          # the picture of a thing
MASK_PX = 128          # its shape in the water (the water grid is coarser than this)
BACKDROP_MAX_PX = 1024
TOTAL_BYTES_MAX = 2 * 1024 * 1024
SHAPES_MAX = 8         # a ceiling for now: every extra shape is met less often
KINDS = ("floor-thing", "backdrop")
GENERATORS = ("glsl", "svg", "blender")
CARD_KEYS = {"name", "kind", "generator", "script", "seed", "adds", "body", "files", "source", "note"}
BODY_KEYS = {"rolls", "pricks", "wide", "tall"}

# The creature is never an asset, and a card never says how the creature should feel.
NOT_AN_ASSET = ("creature", "face", "eye", "mouth", "body", "tail", "ghost")
FEELING_WORDS = ("liked", "like", "love", "scary", "scared", "fear", "feared", "nice", "nasty", "good", "bad",
                 "friend", "enemy", "danger", "safe", "happy", "sad", "angry", "favourite", "favorite")
# Things that must not reach a public repository.
PRIVATE = (
    (re.compile(r"[\w.+-]+@[\w-]+\.[\w.-]+"), "an email address"),
    (re.compile(r"\b[A-Za-z]:\\"), "a path on someone's computer"),
    (re.compile(r"/(?:home|Users)/[\w.-]+"), "a path on someone's computer"),
    (re.compile(r"\b\d{1,3}(?:\.\d{1,3}){3}\b"), "a network address"),
)
HUES = [(214, 84, 74), (226, 146, 66), (226, 204, 88), (98, 178, 104), (84, 136, 214), (156, 104, 206)]


class Refused(Exception):
    """The asset breaks a rule, or a tool it needs is missing."""


# --------------------------------------------------------------------- cards

def load_card(folder: Path) -> dict:
    path = folder / "card.json"
    if not path.exists():
        raise Refused(f"no card.json in {folder}")
    try:
        card = json.loads(path.read_text(encoding="utf-8"))
    except json.JSONDecodeError as e:
        raise Refused(f"card.json is not valid JSON: {e}")
    if not isinstance(card, dict):
        raise Refused("card.json must hold one object")
    return card


def save_card(folder: Path, card: dict) -> None:
    (folder / "card.json").write_text(json.dumps(card, indent=2) + "\n", encoding="utf-8")


def registry() -> list:
    return json.loads(REGISTRY.read_text(encoding="utf-8"))["shapes"]


def card_faults(folder: Path, card: dict) -> list:
    """Everything wrong with the card itself, before anything is built."""
    bad = []
    extra = set(card) - CARD_KEYS
    if extra:
        bad.append(f"unknown fields: {', '.join(sorted(extra))}")
    name = card.get("name", "")
    if not re.fullmatch(r"[a-z][a-z0-9-]{1,30}", str(name)):
        bad.append("name must be lower-case letters, digits and hyphens")
    elif folder.name != name:
        bad.append(f"the folder is called {folder.name} but the card is called {name}")
    kind = card.get("kind")
    if kind not in KINDS:
        hint = " (the creature is never an asset: it stays pure ink)" if any(w in str(kind) for w in NOT_AN_ASSET) else ""
        bad.append(f"kind must be one of {', '.join(KINDS)}{hint}")
    if card.get("generator") not in GENERATORS:
        bad.append(f"generator must be one of {', '.join(GENERATORS)}")
    script = card.get("script")
    if not isinstance(script, str) or "/" in script or "\\" in script or not (folder / script).is_file():
        bad.append("script must name a file beside the card")
    if not isinstance(card.get("seed"), int):
        bad.append("seed must be a whole number")
    source = card.get("source")
    if source != "made in repo" and not (isinstance(source, dict) and source.get("licence") == "CC0" and str(source.get("url", "")).startswith("https://")):
        bad.append('source must be "made in repo", or {"licence": "CC0", "url": "https://..."}')

    adds = card.get("adds", {})
    body = card.get("body", {})
    if kind == "floor-thing":
        shape = adds.get("shape") if isinstance(adds, dict) else None
        if not isinstance(adds, dict) or set(adds) != {"shape"} or not re.fullmatch(r"[a-z]{3,12}", str(shape)):
            bad.append('a floor thing adds exactly one thing: {"shape": "<one lower-case word>"}')
        else:
            known = registry()
            if shape in known[:3]:
                bad.append(f"{shape} is one of the built-in shapes")
            if shape not in known and len(known) + 1 > SHAPES_MAX:
                bad.append(f"there are already {len(known)} shapes; the ceiling is {SHAPES_MAX}")
        if not isinstance(body, dict) or set(body) - BODY_KEYS:
            bad.append("body may only say rolls, pricks, wide and tall")
        else:
            for k in ("rolls", "pricks"):
                if not isinstance(body.get(k), bool):
                    bad.append(f"body.{k} must be true or false")
            for k in ("wide", "tall"):
                v = body.get(k, 1.0)
                if not isinstance(v, (int, float)) or not 0.3 <= v <= 1.6:
                    bad.append(f"body.{k} must be between 0.3 and 1.6")
    elif adds or body:
        bad.append("only a floor thing has adds and body")

    words = set(re.findall(r"[a-z]+", " ".join(str(v).lower() for v in (name, adds, card.get("note", "")))))
    for w in words & set(FEELING_WORDS):
        bad.append(f'"{w}" is a feeling: the creature finds that out for itself')
    for w in words & set(NOT_AN_ASSET):
        bad.append(f'"{w}": the creature is never an asset')

    text = (folder / "card.json").read_text(encoding="utf-8")
    if isinstance(script, str) and (folder / script).is_file():
        text += (folder / script).read_text(encoding="utf-8", errors="replace")
    for pattern, what in PRIVATE:
        if pattern.search(text):
            bad.append(f"the card or its script holds {what}")
    return bad


def script_faults(folder: Path, card: dict) -> list:
    """A still picture only: nothing in the script may move."""
    path = folder / str(card.get("script", ""))
    if not path.is_file():
        return []
    src = path.read_text(encoding="utf-8", errors="replace")
    bad = []
    gen = card.get("generator")
    if gen == "glsl":
        if not re.search(r"\bvec4\s+asset\s*\(\s*vec2\s+\w+\s*,\s*float\s+\w+\s*\)", src):
            bad.append("the shader must define: vec4 asset(vec2 p, float seed)")
        if re.search(r"\b(i?time|u_?time|frame|iframe|date)\b", src, re.I):
            bad.append("the shader reads time: an asset is a still, the water does the moving")
        if re.search(r"\b(uniform|sampler\w*|texture\w*)\b", src):
            bad.append("the shader may not declare uniforms or read textures: everything comes from p and seed")
    elif gen == "svg":
        if re.search(r"<\s*(script|animate\w*|set|foreignObject|image|use)\b", src, re.I):
            bad.append("the SVG holds script, animation or an outside picture")
        if re.search(r"https?://(?!www\.w3\.org/)", src):
            bad.append("the SVG points at something outside itself")
    return bad


# --------------------------------------------------------------------- Chrome

def find_chrome() -> str:
    for name in (os.environ.get("NURTURE_CHROME"), "google-chrome", "chromium", "chromium-browser", "chrome", "msedge"):
        if name and shutil.which(name):
            return shutil.which(name)
    for p in (r"C:\Program Files\Google\Chrome\Application\chrome.exe", r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe",
              "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"):
        if os.path.exists(p):
            return p
    raise Refused("Chrome was not found. Install Chrome, or set NURTURE_CHROME to its path.")


def run_in_chrome(script: str, job: dict, timeout: int = 900) -> dict:
    """Run one of the web/ scripts on a job and return what it wrote."""
    with tempfile.TemporaryDirectory() as tmp:
        page = Path(tmp) / "page.html"
        page.write_text(
            '<!doctype html><html><body><pre id="out"></pre><script>window.JOB = '
            + json.dumps(job).replace("</", "<\\/") + ";</script><script>\n"
            + (WEB / script).read_text(encoding="utf-8") + "\n</script></body></html>", encoding="utf-8")
        cmd = [find_chrome(), "--headless=new", "--no-sandbox", "--disable-gpu-sandbox", "--use-gl=angle",
               "--use-angle=swiftshader", "--enable-unsafe-swiftshader", "--ignore-gpu-blocklist",
               "--allow-file-access-from-files", f"--user-data-dir={tmp}/profile",
               f"--virtual-time-budget={timeout * 1000}", "--dump-dom", page.as_uri()]
        done = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout)
    m = re.search(r'<pre id="out">(.*?)</pre>', done.stdout, re.S)
    if not m or not m.group(1).strip():
        raise Refused("Chrome gave nothing back: " + (done.stderr.strip().splitlines() or ["no message"])[-1])
    import html
    result = json.loads(html.unescape(m.group(1)))
    if not result.get("ok"):
        raise Refused(result.get("error", "the page failed"))
    return result


def data_url(path: Path) -> str:
    kind = "image/png" if path.suffix == ".png" else "image/jpeg"
    return f"data:{kind};base64," + base64.b64encode(path.read_bytes()).decode()


def from_data_url(url: str) -> Image.Image:
    return Image.open(io.BytesIO(base64.b64decode(url.split(",", 1)[1])))


# --------------------------------------------------------------------- build

def generate(folder: Path, card: dict, size: int, channels: str) -> Image.Image:
    """Run the card's generator. Returns RGBA for a thing, or grey for a backdrop."""
    gen, script = card["generator"], folder / card["script"]
    if gen == "glsl":
        r = run_in_chrome("bake.js", {"mode": "glsl", "size": size, "source": script.read_text(encoding="utf-8"),
                                      "seed": card["seed"], "channels": channels})
        img = Image.frombytes("RGBA", (size, size), base64.b64decode(r["raw"])).transpose(Image.FLIP_TOP_BOTTOM)
    elif gen == "svg":
        r = run_in_chrome("bake.js", {"mode": "svg", "size": size, "source": script.read_text(encoding="utf-8")})
        img = from_data_url(r["png"]).convert("RGBA")
    else:  # blender: the script renders an RGBA picture to the path it is given
        import importlib.util
        blender = os.environ.get("NURTURE_BLENDER") or shutil.which("blender")
        if blender:
            head = [blender, "-b", "--factory-startup", "--python-exit-code", "1", "-P", str(script), "--"]
        elif importlib.util.find_spec("bpy"):      # Blender as a Python module (pip install bpy): no window, no install
            head = [sys.executable, str(script), "--"]
        else:
            raise Refused("Blender was not found. Install it, run pip install bpy, or set NURTURE_BLENDER to its path.")
        with tempfile.TemporaryDirectory() as tmp:
            target = Path(tmp) / "render.png"
            done = subprocess.run(head + ["--out", str(target), "--size", str(size), "--seed", str(card["seed"])],
                                  capture_output=True, text=True, timeout=900)
            if done.returncode != 0 or not target.exists():
                raise Refused("Blender did not make the picture: " + (done.stderr.strip().splitlines() or done.stdout.strip().splitlines() or ["no message"])[-1])
            img = Image.open(target).convert("RGBA").resize((size, size), Image.LANCZOS)
    return img


def write_png(img: Image.Image, path: Path) -> None:
    img.save(path, format="PNG", optimize=True)   # no metadata, so the same picture is the same file


def build_into(folder: Path, card: dict, out: Path) -> dict:
    """Make the card's pictures in [out]. Returns the files it made."""
    name = card["name"]
    if card["kind"] == "floor-thing":
        rgba = generate(folder, card, LOOK_PX, "thing")
        grey = rgba.convert("L")
        alpha = rgba.getchannel("A")
        # The look is grey plus see-through: the app tints it with the thing's hue.
        write_png(Image.merge("LA", (grey, alpha)), out / f"{name}.png")
        # The mask has no see-through pixels, so an image loader cannot alter its values.
        write_png(alpha.resize((MASK_PX, MASK_PX), Image.BOX), out / f"{name}-mask.png")
        return {"look": f"{name}.png", "mask": f"{name}-mask.png"}
    size = 512
    grey = generate(folder, card, size, "grey").convert("L")
    write_png(grey, out / f"{name}.png")
    return {"backdrop": f"{name}.png"}


def build(folder: Path) -> dict:
    card = load_card(folder)
    bad = card_faults(folder, card) + script_faults(folder, card)
    if bad:
        raise Refused("the card is refused:\n  - " + "\n  - ".join(bad))
    card["files"] = build_into(folder, card, folder)
    save_card(folder, card)
    return card


# --------------------------------------------------------------------- check

def check(folder: Path) -> list:
    """Every rule the asset breaks. An empty list means it passes."""
    card = load_card(folder)
    bad = card_faults(folder, card) + script_faults(folder, card)
    files = card.get("files") or {}
    if bad or not files:
        return bad or ["nothing has been built yet: run build first"]

    def picture(key, mode, limit):
        path = folder / files.get(key, "")
        if not path.is_file():
            bad.append(f"the {key} picture is missing")
            return None
        img = Image.open(path)
        if img.mode != mode:
            bad.append(f"the {key} picture is {img.mode}, it must be {mode}")
        if max(img.size) > limit:
            bad.append(f"the {key} picture is {img.size[0]} px, the limit is {limit}")
        if "transparency" in img.info:
            bad.append(f"the {key} picture carries a transparency table")
        return img

    if card["kind"] == "floor-thing":
        look = picture("look", "LA", LOOK_PX)
        mask = picture("mask", "L", MASK_PX)
        if mask is not None and mask.mode == "L":
            solid = sum(1 for v in mask.tobytes() if v >= 128) / (mask.size[0] * mask.size[1])
            if solid < 0.05:
                bad.append(f"only {solid:.0%} of the mask is solid: the water would not notice it")
            if solid > 0.9:
                bad.append(f"{solid:.0%} of the mask is solid: it is a square block, not a shape")
            box = mask.point(lambda v: 255 if v >= 128 else 0).getbbox()
            if box and ((box[2] - box[0]) < 0.85 * mask.size[0] or (box[3] - box[1]) < 0.85 * mask.size[1]):
                bad.append("the shape does not fill its square picture: give it its proportions with body.wide and body.tall instead")
            if look is not None and look.mode == "LA":
                # the thing stands on the floor, so its shape should reach the bottom of its box
                bottom = max(mask.crop((0, mask.size[1] - 6, mask.size[0], mask.size[1])).tobytes())
                if bottom < 128:
                    bad.append("the shape does not reach the bottom of its box, so it would float above the floor")
                raw = look.tobytes()
                inside = [raw[i] for i in range(0, len(raw), 2) if raw[i + 1] > 200]
                if inside and max(inside) < 150:
                    bad.append("the look is dark all over: tinted with a hue it would be nearly black")
    else:
        back = picture("backdrop", "L", BACKDROP_MAX_PX)
        if back is not None and back.mode == "L":
            vals = back.tobytes()
            mean = sum(vals) / len(vals)
            if not 96 <= mean <= 160:
                bad.append(f"the backdrop's mean grey is {mean:.0f}; it must sit near 128 so the room light still sets the tank's brightness")
            if max(vals) - min(vals) > 150:
                bad.append("the backdrop's contrast is too strong: it would fight the ink for attention")

    total = sum(p.stat().st_size for p in (REPO / "assets/tank").rglob("*") if p.is_file())
    if folder.resolve().is_relative_to((REPO / "assets/tank").resolve()) is False:
        total += sum(p.stat().st_size for p in folder.rglob("*") if p.is_file())
    if total > TOTAL_BYTES_MAX:
        bad.append(f"all tank assets together are {total // 1024} KB, the limit is {TOTAL_BYTES_MAX // 1024} KB")

    # Repeatable: the saved script and seed must rebuild exactly the same files here.
    with tempfile.TemporaryDirectory() as tmp:
        again = build_into(folder, card, Path(tmp))
        for key, fname in again.items():
            a, b = (Path(tmp) / fname).read_bytes(), (folder / files[key]).read_bytes() if (folder / files.get(key, "")).is_file() else b""
            if hashlib.sha256(a).digest() != hashlib.sha256(b).digest():
                bad.append(f"rebuilding gave a different {key} picture: the asset is not repeatable")

    # The shape list only grows: nothing already in it is renamed, moved or removed.
    try:
        old = json.loads(subprocess.run(["git", "-C", str(REPO), "show", "HEAD:assets/tank/shapes.json"],
                                        capture_output=True, text=True, check=True).stdout)["shapes"]
        if registry()[:len(old)] != old:
            bad.append("the shape list changed an existing entry: it may only grow at its end")
    except (subprocess.CalledProcessError, json.JSONDecodeError, KeyError):
        pass   # not committed yet
    return bad


# --------------------------------------------------------------------- preview

def app_shaders() -> dict:
    """The app's own shader strings, read out of InkShaders.kt."""
    src = SHADERS_KT.read_text(encoding="utf-8")
    parts = {}
    for m in re.finditer(r'const val (\w+) = ((?:\s*(?:"""[\s\S]*?"""|[A-Z_]+)\s*\+?)+)', src):
        text = ""
        for piece in re.finditer(r'"""([\s\S]*?)"""|([A-Z_]+)', m.group(2)):
            text += piece.group(1) if piece.group(1) is not None else parts[piece.group(2)]
        parts[m.group(1)] = text
    return parts


def patched(shader: str, name: str, old: str, new: str) -> str:
    if old not in shader:
        raise Refused(f"the app's {name} shader has changed, so the preview's copy of the phase 1 change no longer fits. Update PROPOSED in nurture_asset.py.")
    return shader.replace(old, new)


def proposed_shaders() -> dict:
    """
    The app's shaders plus the two small inputs an asset needs, which the app does not
    have yet. These edits are the proposal for the app (phase 1), kept here so the
    preview shows exactly what that change would do.
    """
    s = app_shaders()
    # A thing whose kind is 3 or more takes its shape from a picture: layer (kind - 3).
    m = patched(s["MASK"], "MASK", "uniform vec4 kinds[8];", "uniform vec4 kinds[8];\nuniform highp sampler2DArray uShapes;")
    m = patched(m, "MASK", "    float inside = step(r, edge);\n    if (k.y > 0.5) drag = max(drag, inside * (1.0 - smoothstep(0.5 * edge, edge, r)));\n    else solid = max(solid, inside);",
                "    float inside = step(r, edge);\n"
                "    if (k.x > 2.5) {\n"
                "      vec2 uv = q * 0.5 + 0.5;\n"
                "      float v = (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) ? 0.0 : texture(uShapes, vec3(uv, k.x - 3.0)).r;\n"
                "      if (k.y > 0.5) drag = max(drag, v); else solid = max(solid, step(0.5, v));\n"
                "    }\n"
                "    else if (k.y > 0.5) drag = max(drag, inside * (1.0 - smoothstep(0.5 * edge, edge, r)));\n"
                "    else solid = max(solid, inside);")
    s["MASK"] = m
    # A backdrop is a grey picture that lightens and darkens the back colour (128 = no change).
    d = patched(s["DISPLAY"], "DISPLAY", "uniform vec3 bg;", "uniform vec3 bg;\nuniform sampler2D uBackdrop;")
    d = patched(d, "DISPLAY", "vec3 back = bg * (1.0 - 0.18 * dot(q, q));", "vec3 back = bg * (1.0 - 0.18 * dot(q, q)) * (2.0 * texture(uBackdrop, vUv).r);")
    s["DISPLAY"] = d
    return s


def labelled(img: Image.Image, text: str, width: int) -> Image.Image:
    img = img.convert("RGB")
    img = img.resize((width, round(img.size[1] * width / img.size[0])), Image.LANCZOS)
    tile = Image.new("RGB", (width, img.size[1] + 18), (18, 20, 22))
    tile.paste(img, (0, 18))
    ImageDraw.Draw(tile).text((4, 3), text, fill=(220, 224, 228))
    return tile


def preview(folder: Path, out: Path, seconds: float = 6.0) -> list:
    card = load_card(folder)
    files = card.get("files") or {}
    if not files:
        raise Refused("nothing has been built yet: run build first")
    out.mkdir(parents=True, exist_ok=True)
    floor, creature_r = 0.18, 0.075
    things, layers, backdrop = [], [], None
    if card["kind"] == "floor-thing":
        body = card.get("body", {})
        layers.append(data_url(folder / files["mask"]))
        look = data_url(folder / files["look"])
        hue = card["seed"] % len(HUES)
        for x, size, soft, glow, h in ((0.64, 0.55, False, False, hue), (0.27, 0.32, True, True, (hue + 2) % len(HUES))):
            base = creature_r * size
            rx, ry = base * body.get("wide", 1.0), base * body.get("tall", 1.0)
            things.append({"x": x, "y": floor + ry, "rx": rx, "ry": ry, "kind": 3, "soft": soft, "glow": glow, "rgb": list(HUES[h]), "look": look})
    else:
        backdrop = data_url(folder / files["backdrop"])
        base = creature_r * 0.55
        things.append({"x": 0.64, "y": floor + base, "rx": base, "ry": base, "kind": 0, "soft": False, "glow": False, "rgb": list(HUES[4]), "look": None})
    job = {"shaders": proposed_shaders(), "view": {"w": 432, "h": 936}, "detail": {"sim": 192, "dye": 512},
           "floor": floor, "bg": [24 / 255, 32 / 255, 30 / 255], "creature": {"r": creature_r}, "things": things,
           "maskLayers": layers, "backdrop": backdrop, "seconds": seconds, "clipEvery": 6, "looks": [0, 1], "tilt": 0.45}
    r = run_in_chrome("tank.js", job)

    made = []
    frames = [from_data_url(u).convert("RGB") for u in r["clip"]]
    small = [f.resize((216, 468), Image.LANCZOS).convert("P", palette=Image.ADAPTIVE, colors=128) for f in frames]
    clip = out / f"{card['name']}-clip.gif"
    small[0].save(clip, save_all=True, append_images=small[1:], duration=100, loop=0, optimize=True)
    made.append(clip)

    width = 300
    names = (("look0-bright", "smoke, bright room"), ("look0-dim", "smoke, dim room"), ("look0-tilted", "smoke, phone tilted"),
             ("look1-bright", "ink, bright room"), ("look1-dim", "ink, dim room"), ("look1-tilted", "ink, phone tilted"))
    tiles = [labelled(from_data_url(r["stills"][k]), text, width) for k, text in names]
    extras = []
    if card["kind"] == "floor-thing":   # the things are small in the tank, so show the new one close up too
        still = from_data_url(r["stills"]["look0-bright"])
        t = things[0]
        cx, cy, half = t["x"] * still.size[0], (1 - t["y"]) * still.size[1], max(t["rx"], t["ry"]) * still.size[1] * 2.2
        extras.append(labelled(still.crop((round(cx - half), round(cy - half), round(cx + half), round(cy + half))), "close up, in the tank", width))
    extras.append(labelled(from_data_url(r["mask"]), "what the water sees (red solid, green soft)", width))
    if card["kind"] == "floor-thing":
        look = Image.open(folder / files["look"]).convert("RGBA")
        board = Image.new("RGBA", look.size, (70, 74, 78, 255))
        board.alpha_composite(look)
        extras.append(labelled(board, f"the look, {look.size[0]} px, before its hue", width))
        extras.append(labelled(Image.open(folder / files["mask"]), f"the mask, {MASK_PX} px", width))
    else:
        extras.append(labelled(Image.open(folder / files["backdrop"]), "the backdrop picture (128 = no change)", width))
    row_h = tiles[0].size[1]
    cols = max(3, len(extras))
    sheet = Image.new("RGB", (width * cols + 4 * cols + 4, row_h * 2 + max(t.size[1] for t in extras) + 16), (18, 20, 22))
    for i, t in enumerate(tiles):
        sheet.paste(t, (4 + (i % 3) * (width + 4), 4 + (i // 3) * (row_h + 4)))
    for i, t in enumerate(extras):
        sheet.paste(t, (4 + i * (width + 4), 12 + row_h * 2))
    path = out / f"{card['name']}-sheet.png"
    sheet.save(path, optimize=True)
    made.append(path)
    print(f"preview grid: {r['grid']}")
    return made


# --------------------------------------------------------------------- command line

def main() -> int:
    ap = argparse.ArgumentParser(description="Build, check and preview a tank asset from its card.")
    ap.add_argument("command", choices=("build", "check", "preview", "all"))
    ap.add_argument("folder", type=Path, help="the folder holding card.json")
    ap.add_argument("--out", type=Path, help="where previews go (default: <folder>/preview)")
    a = ap.parse_args()
    folder = a.folder.resolve()
    out = (a.out or folder / "preview").resolve()
    try:
        if a.command in ("build", "all"):
            card = build(folder)
            print("built: " + ", ".join(card["files"].values()))
        if a.command in ("check", "all"):
            bad = check(folder)
            if bad:
                print("REFUSED:\n  - " + "\n  - ".join(bad))
                return 1
            print("checks passed")
        if a.command in ("preview", "all"):
            for p in preview(folder, out):
                print(f"preview: {p}")
    except Refused as e:
        print(f"REFUSED: {e}")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
