# nurture-asset: tank assets from text cards

Every asset in the tank starts as a short text card. This tool turns the card into
small still pictures, checks them against the tank's rules, and shows them in the
real tank shader before anything ships.

    python3 tools/asset/nurture_asset.py all <card folder> --out <preview folder>

`all` runs `build`, `check` and `preview` in turn; each can be run on its own.

## What an asset is

Assets are properties, never motion. The water and the creature decide what happens.

- **A floor thing** is two pictures. The **look** is grey with see-through pixels,
  256 px, and the app tints it with the thing's hue. The **mask** is 128 px grey with
  no see-through pixels: it is the thing's shape in the water (a hard thing is solid
  where the mask is over half, a soft thing slows the water by the mask's value).
  The mask is always made from the look, so the two cannot disagree.
- **A backdrop** is one grey picture that lightens and darkens the tank's back colour.
  128 means no change, so the room's light still sets how bright the tank is.

A floor thing's card adds one new **shape** value. Hue, size, glow and soft stay as
they are: the user picks them when dropping a thing in, and the creature learns from
all five. `body` says how the thing behaves physically: whether it rolls, whether it
pricks, and how wide and tall it is. A card never says how the creature should feel.

    {
      "name": "shell",
      "kind": "floor-thing",
      "generator": "glsl",
      "script": "shell.glsl",
      "seed": 4,
      "adds": { "shape": "shell" },
      "body": { "rolls": false, "pricks": false, "wide": 1.15, "tall": 1.0 },
      "source": "made in repo"
    }

The folder is named after the card, and holds the card, its script and (after
`build`) its pictures.

## Generators

Each makes a square picture that the shape fills, standing on the bottom edge.

| Generator | The script is | Notes |
|---|---|---|
| `glsl` | A GLSL ES 3.00 snippet defining `vec4 asset(vec2 p, float seed)` | Same language as the phone. For a thing, `p` is -1..1 with y up and the result is (shade, shade, shade, coverage). For a backdrop, `p` is 0..1 and the grey is in `.r`. No uniforms, no textures, no time. |
| `svg` | An SVG file | Drawn by Chrome. No script, animation or outside pictures. |
| `blender` | A Python script for Blender | Run with no window as `blender -b -P script -- --out <png> --size <px> --seed <n>`, or with Blender as a Python module (`pip install bpy`). It renders a side-on RGBA picture. |

## The checks

`check` refuses an asset when:

- the card holds a field it does not know, or the kind is not `floor-thing` or `backdrop`
  (the creature is never an asset: it stays pure ink);
- the card names a feeling (the creature finds that out for itself);
- the script moves anything: time in a shader, animation in an SVG;
- the card or script holds an email address, a path on someone's computer or a network address;
- the source is neither "made in repo" nor a linked CC0 file;
- a picture is the wrong kind or too large (look 256 px, mask 128 px, backdrop 1024 px,
  2 MB for all tank assets together);
- the shape does not fill its picture, does not reach the bottom (it would float), is
  nearly nothing or nearly a full square, or the look is too dark to take a hue;
- a backdrop's mean grey is far from 128, or its contrast would fight the ink;
- rebuilding from the saved script and seed gives a different file;
- there would be more than 8 shapes, or `assets/tank/shapes.json` changed an entry it
  already had. That list only grows at its end, because the creature remembers a shape
  by its place in it.

Rebuilding is exact on one machine. Across machines the pictures can differ by a
pixel value here and there, since graphics chips round differently.

## The preview

`preview` reads the app's own shader strings out of `InkShaders.kt`, runs a
JavaScript copy of the water step in headless Chrome with a calm creature drifting
past the asset, and writes:

- `<name>-sheet.png`: the tank in the smoke and ink looks, in a bright room, a dim
  room and tilted, with a close up, what the water sees, and the pictures themselves;
- `<name>-clip.gif`: six seconds of the smoke look.

It shows look and flow. It says nothing about speed, heat or feel on a phone.

The app cannot load these pictures yet. The preview adds the two small shader inputs
that would let it (`proposed_shaders` in `nurture_asset.py`): the mask pass reads a
shape picture for any thing whose kind is 3 or more, and the display multiplies the
back colour by the backdrop. Those edits are the proposal for the app side.

## Shipping an asset

Nothing enters the repository until the user has seen the preview and said yes.
A new shape always gets its own yes, because once a creature has met it the shape
is in its memory log for good. After a yes: copy the folder to `assets/tank/<name>/`
(without the preview), add the shape to the end of `assets/tank/shapes.json`, run
`check` once more, and commit.

## Needs

Python 3 with Pillow, and Chrome, Chromium or Edge (set `NURTURE_CHROME` if it is
not found). Blender only for `blender` cards (set `NURTURE_BLENDER`, or `pip install bpy`).
