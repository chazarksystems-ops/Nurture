package dev.nurture.pt1.ui.ink

/**
 * The fluid's GPU programs, OpenGL ES 3.0 (GLSL ES 3.00).
 *
 * Ported pass for pass from the user's Ink-Water browser tank (stable fluids on a
 * staggered grid, MacCormack ink advection, vorticity confinement, multigrid
 * pressure). Changes for the creature: the display has a second look ("smoke":
 * coloured light on a dark tank), and the background colour comes from the scene.
 *
 * Every string here is also valid WebGL2, which is how they were checked in the cloud.
 */
internal object InkShaders {

    const val VERT = """#version 300 es
precision highp float;
in vec2 aPos;
uniform vec2 texel;
out vec2 vUv;
out vec2 vL;
out vec2 vR;
out vec2 vT;
out vec2 vB;
void main () {
  vUv = aPos * 0.5 + 0.5;
  vL = vUv - vec2(texel.x, 0.0);
  vR = vUv + vec2(texel.x, 0.0);
  vT = vUv + vec2(0.0, texel.y);
  vB = vUv - vec2(0.0, texel.y);
  gl_Position = vec4(aPos, 0.0, 1.0);
}"""

    private const val HEAD = """#version 300 es
precision highp float;
precision highp sampler2D;
in vec2 vUv;
in vec2 vL;
in vec2 vR;
in vec2 vT;
in vec2 vB;
out vec4 fragColor;
"""

    // The velocity grid is staggered: x is the speed through a cell's left edge,
    // y the speed through its bottom edge.
    private const val VEL_AT = """
uniform sampler2D uVelocity;
uniform vec2 simTexel;
vec2 velAt (vec2 uv) {
  return vec2(texture(uVelocity, uv + vec2(0.5 * simTexel.x, 0.0)).x,
              texture(uVelocity, uv + vec2(0.0, 0.5 * simTexel.y)).y);
}
"""

    // Trace back along the flow, never through a solid (the floor).
    private const val TRACE = """
vec2 traceBack (vec2 uv, float dt) {
  vec2 d = -dt * velAt(uv) * simTexel;
  float n = clamp(ceil(length(d / simTexel) * 2.0), 1.0, 32.0);
  vec2 last = uv;
  for (int i = 1; i <= 32; i++) {
    if (float(i) > n) break;
    vec2 q = uv + d * (float(i) / n);
    if (texture(uMask, q).r >= 0.5) return last;
    last = q;
  }
  return last;
}
"""

    /** A soft Gaussian blob of velocity or ink. */
    const val SPLAT = HEAD + """
uniform sampler2D uTarget;
uniform sampler2D uMask;
uniform float aspect;
uniform vec2 point;
uniform vec3 value;
uniform float radius;
uniform float cap;
void main () {
  vec2 p = vUv - point;
  p.x *= aspect;
  vec3 add = exp(-dot(p, p) / radius) * value;
  vec3 base = texture(uTarget, vUv).xyz;
  vec3 result = clamp(base + add, -cap, cap);
  result *= 1.0 - step(0.5, texture(uMask, vUv).r);
  fragColor = vec4(result, 1.0);
}"""

    /**
     * The creature itself. Its whole form, head and tail, is a density field that the ink
     * is drawn toward a little every step: the fluid keeps tearing at it and carrying it
     * off, and this keeps filling it back in, so the body is always made of moving ink
     * and never a hard shape. Eyes and mouth are gaps where the ink is taken away, and ink
     * that strays far from the form fades quickly.
     * Positions are 0..1 of the view (x is scaled by aspect here); sizes are in view heights.
     */
    const val BODY = HEAD + """
uniform sampler2D uTarget;
uniform sampler2D uMask;
uniform float aspect;
uniform vec2 head;
uniform vec3 headR;      // across, above the centre, below it
uniform vec2 pts[6];     // tail joints, from the head down
uniform float r;         // the creature's size
uniform vec3 color;      // the ink it is made of
uniform float k;         // share of the missing ink restored this step
uniform float kGap;      // share of the ink removed from the face gaps this step
uniform vec4 eyes;
uniform vec2 eyeR;
uniform vec4 mouth;
uniform float time;
uniform float wisp;      // how ragged its edge is
uniform float reach;     // how far from its form loose ink may drift, in body sizes
uniform float kFar;      // share of the ink removed beyond that reach this step
float hash (vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }
float noise (vec2 p) {
  vec2 i = floor(p);
  vec2 f = fract(p);
  f = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);   // quintic: no faint grid lines where noise cells meet
  return mix(mix(hash(i), hash(i + vec2(1.0, 0.0)), f.x),
             mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), f.x), f.y);
}
// noise that changes in place over time instead of travelling
float boil (vec2 p, float t) {
  float i = floor(t);
  float f = fract(t);
  f = f * f * (3.0 - 2.0 * f);
  return mix(noise(p + vec2(37.0, 17.0) * mod(i, 64.0)), noise(p + vec2(37.0, 17.0) * mod(i + 1.0, 64.0)), f);
}
float smin (float a, float b, float s) {
  float h = clamp(0.5 + 0.5 * (b - a) / s, 0.0, 1.0);
  return mix(b, a, h) - s * h * (1.0 - h);
}
float gap (vec2 p, vec2 c, vec2 rad) {
  if (rad.x <= 0.0 || rad.y <= 0.0) return 0.0;
  return 1.0 - smoothstep(0.75, 1.15, length((p - c) / rad));
}
void main () {
  vec2 p = vec2(vUv.x * aspect, vUv.y);
  vec2 q = p - vec2(head.x * aspect, head.y);
  vec2 qs = vec2(q.x / headR.x, q.y / (q.y > 0.0 ? headR.y : headR.z));
  float dHead = (length(qs) - 1.0) * min(headR.x, headR.z);
  float dTail = 1e3;
  float along = 0.0;
  float alongSum = 0.0;
  float wtSum = 0.0;
  for (int i = 0; i < 5; i++) {
    vec2 a = vec2(pts[i].x * aspect, pts[i].y);
    vec2 b = vec2(pts[i + 1].x * aspect, pts[i + 1].y);
    vec2 pa = p - a;
    vec2 ba = b - a;
    float h = clamp(dot(pa, ba) / max(dot(ba, ba), 1e-8), 0.0, 1.0);
    float u = (float(i) + h) / 5.0;
    // The plain distance to the spine has a crease along it (a V), which the depth
    // shading lit up as a line running down through the body. Rounding the bottom of
    // the V keeps the same edge and the same depth at the centre, with no crease.
    float rad = r * (0.52 * (1.0 - pow(u, 1.5)) + 0.04);
    float soft = 0.5 * rad;
    vec2 off = pa - ba * h;
    float edge = sqrt(rad * rad + soft * soft);
    float ds = (sqrt(dot(off, off) + soft * soft) - edge) * (rad / (edge - soft));
    // how far down the tail this point is, blended between segments: taking it from the
    // nearest one alone made it jump where the tail bends, which showed as short lines
    float wt = exp(-8.0 * ds / r);
    alongSum += wt * u; wtSum += wt;
  }
  wtSum = max(wtSum, 1e-30);
  along = alongSum / wtSum;
  dTail = -(r / 8.0) * log(wtSum);   // the segments melt into one another: no crease where they meet
  float d = smin(dHead, dTail, 0.35 * r);
  // loose ink is let go of the further it strays, so the silhouette stays a ghost's:
  // close wisps and a curl where the tail meets the ground, no plume across the tank
  float far = smoothstep(0.25 * reach * r, reach * r, d);
  float tailness = smoothstep(0.0, 0.5 * r, dHead);
  // the edge is never still or round: slow billows plus finer, faster ripples
  vec2 np = p / r;
  // The noise used to slide straight down at a steady speed and reached right through the
  // body, so its rows showed as a band rolling down through the creature like a bad TV
  // picture. Now it churns in place, sits at a slant, and only the edge is stirred.
  float n = (boil(mat2(0.8, -0.6, 0.6, 0.8) * np * 1.6, time * 0.5) - 0.5)
          + 0.5 * (boil(mat2(0.6, 0.8, -0.8, 0.6) * np * 3.9, time * 0.8 + 0.5) - 0.5);
  float nearEdge = smoothstep(-0.6 * r, -0.1 * r, d);
  d += n * r * (0.16 + 0.22 * wisp + tailness * along * 0.5) * nearEdge;
  float dens = 1.0 - smoothstep(-0.32 * r, 0.06 * r, d);
  float core = 1.0 - smoothstep(-0.85 * r, -0.2 * r, d);
  // the tail is too thin for its core to level off, so it peaked along the spine and the
  // shading drew that peak as a bright line; the tail gets an even core instead
  core = mix(core, 0.5, tailness);
  float amount = dens * (0.7 + 0.7 * core) * mix(1.0, 1.0 - 0.8 * along, tailness);
  float g = max(max(gap(p, vec2(eyes.x * aspect, eyes.y), eyeR), gap(p, vec2(eyes.z * aspect, eyes.w), eyeR)),
                gap(p, vec2(mouth.x * aspect, mouth.y), mouth.zw));
  vec3 base = texture(uTarget, vUv).rgb;
  vec3 result = base + max(color * amount * (1.0 - g) - base, 0.0) * k;
  result *= 1.0 - g * kGap;
  result *= 1.0 - far * kFar;
  result *= 1.0 - step(0.5, texture(uMask, vUv).r);
  fragColor = vec4(result, 1.0);
}"""

    /** Semi-Lagrangian advection of ink (one leg of MacCormack, or the plain step). */
    const val ADVECT = HEAD + """
uniform sampler2D uSource;
uniform sampler2D uMask;
uniform vec2 srcTexel;
uniform float dt;
uniform float decay;
uniform float diffusion;
""" + VEL_AT + TRACE + """
void main () {
  vec2 coord = traceBack(vUv, dt);
  vec4 result = texture(uSource, coord);
  if (diffusion > 0.0) {
    vec4 around = texture(uSource, coord - vec2(srcTexel.x, 0.0)) + texture(uSource, coord + vec2(srcTexel.x, 0.0))
                + texture(uSource, coord - vec2(0.0, srcTexel.y)) + texture(uSource, coord + vec2(0.0, srcTexel.y));
    result = max(result + diffusion * dt * (around - 4.0 * result), 0.0);
  }
  result /= 1.0 + decay * dt;
  result *= 1.0 - step(0.5, texture(uMask, vUv).r);
  fragColor = result;
}"""

    /** Advection of the velocity field itself, each component from its own cell edge. */
    const val ADVECT_VELOCITY = HEAD + VEL_AT + """
uniform float dt;
void main () {
  vec2 hx = vec2(0.5 * simTexel.x, 0.0);
  vec2 hy = vec2(0.0, 0.5 * simTexel.y);
  vec2 pu = vUv - hx;
  vec2 pv = vUv - hy;
  float u = texture(uVelocity, pu - dt * velAt(pu) * simTexel + hx).x;
  float v = texture(uVelocity, pv - dt * velAt(pv) * simTexel + hy).y;
  fragColor = vec4(u, v, 0.0, 1.0);
}"""

    /** MacCormack correction, limited to the four source texels so it never overshoots. */
    const val MACCORMACK = HEAD + """
uniform sampler2D uSource;
uniform sampler2D uHat;
uniform sampler2D uBack;
uniform sampler2D uMask;
uniform vec2 srcTexel;
uniform float dt;
uniform float decay;
uniform float diffusion;
""" + VEL_AT + TRACE + """
void main () {
  vec2 coord = traceBack(vUv, dt);
  vec2 base = (floor(coord / srcTexel - 0.5) + 0.5) * srcTexel;
  vec4 a = texture(uSource, base);
  vec4 b = texture(uSource, base + vec2(srcTexel.x, 0.0));
  vec4 c = texture(uSource, base + vec2(0.0, srcTexel.y));
  vec4 d = texture(uSource, base + srcTexel);
  vec4 lo = min(min(a, b), min(c, d));
  vec4 hi = max(max(a, b), max(c, d));
  vec4 result = texture(uHat, vUv) + 0.5 * (texture(uSource, vUv) - texture(uBack, vUv));
  result = clamp(result, lo, hi);
  vec4 around = texture(uHat, vL) + texture(uHat, vR) + texture(uHat, vT) + texture(uHat, vB);
  result += diffusion * dt * (around - 4.0 * texture(uHat, vUv));
  result = max(result, 0.0) / (1.0 + decay * dt);
  result *= 1.0 - step(0.5, texture(uMask, vUv).r);
  fragColor = result;
}"""

    const val CURL = HEAD + """
uniform sampler2D uVelocity;
void main () {
  vec2 C = texture(uVelocity, vUv).xy;
  float L = texture(uVelocity, vL).y;
  float B = texture(uVelocity, vB).x;
  fragColor = vec4((C.y - L) - (C.x - B), 0.0, 0.0, 1.0);
}"""

    /**
     * Vorticity confinement plus the weight of the ink. [sink] > 0 makes ink sink,
     * < 0 makes it rise like warm smoke.
     */
    const val FORCES = HEAD + """
uniform sampler2D uVelocity;
uniform sampler2D uCurl;
uniform sampler2D uDye;
uniform float curlStrength;
uniform float sink;
uniform float dt;
uniform float aspect;
uniform float time;
uniform float unevenness;
uniform vec2 down;
float hash (vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }
float noise (vec2 p) {
  vec2 i = floor(p);
  vec2 f = fract(p);
  f = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);   // quintic: no faint grid lines where noise cells meet
  return mix(mix(hash(i), hash(i + vec2(1.0, 0.0)), f.x),
             mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), f.x), f.y);
}
void main () {
  float L = abs(texture(uCurl, vL).x);
  float R = abs(texture(uCurl, vR).x);
  float T = abs(texture(uCurl, vT).x);
  float B = abs(texture(uCurl, vB).x);
  float C = texture(uCurl, vUv).x;
  vec2 grad = 0.5 * vec2(R - L, T - B);
  vec2 n = grad / (length(grad) + 1e-4);
  vec2 vel = texture(uVelocity, vUv).xy;
  vel += curlStrength * C * vec2(n.y, -n.x) * dt;
  float ink = dot(texture(uDye, 0.5 * (vUv + vB)).rgb, vec3(0.3333));
  vec2 q = vUv * vec2(aspect, 1.0);
  float uneven = noise(q * 46.0 + vec2(0.0, time * 0.25)) + 0.5 * noise(q * 110.0 - vec2(time * 0.2, 0.0));
  float weight = 1.0 + unevenness * (uneven / 0.75 - 1.0);
  vel += down * sink * min(ink, 3.0) * weight * dt;   // ink sinks toward whichever way is down
  fragColor = vec4(clamp(vel, -1500.0, 1500.0), 0.0, 1.0);
}"""

    const val DIVERGENCE = HEAD + """
uniform sampler2D uVelocity;
uniform sampler2D uMask;
void main () {
  vec2 C = texture(uVelocity, vUv).xy;
  float uL = C.x;
  float vBot = C.y;
  float uR = texture(uVelocity, vR).x;
  float vTop = texture(uVelocity, vT).y;
  if (vL.x < 0.0 || texture(uMask, vL).r > 0.5) uL = 0.0;
  if (vR.x > 1.0 || texture(uMask, vR).r > 0.5) uR = 0.0;
  if (vB.y < 0.0 || texture(uMask, vB).r > 0.5) vBot = 0.0;
  if (vT.y > 1.0 || texture(uMask, vT).r > 0.5) vTop = 0.0;
  float div = uR - uL + vTop - vBot;
  div *= 1.0 - step(0.5, texture(uMask, vUv).r);
  fragColor = vec4(div, 0.0, 0.0, 1.0);
}"""

    const val SCALE = HEAD + """
uniform sampler2D uSource;
uniform float amount;
void main () {
  fragColor = amount * texture(uSource, vUv);
}"""

    /** One damped-Jacobi pass of laplacian(p) = divergence; solid neighbours mirror the centre. */
    const val PRESSURE = HEAD + """
uniform sampler2D uPressure;
uniform sampler2D uDivergence;
uniform sampler2D uMask;
uniform float h2;
uniform float omega;
void main () {
  float C = texture(uPressure, vUv).x;
  float L = texture(uPressure, vL).x;
  float R = texture(uPressure, vR).x;
  float T = texture(uPressure, vT).x;
  float B = texture(uPressure, vB).x;
  if (texture(uMask, vL).r > 0.5) L = C;
  if (texture(uMask, vR).r > 0.5) R = C;
  if (texture(uMask, vT).r > 0.5) T = C;
  if (texture(uMask, vB).r > 0.5) B = C;
  float div = texture(uDivergence, vUv).x;
  float jacobi = (L + R + B + T - h2 * div) * 0.25;
  fragColor = vec4(mix(C, jacobi, omega), 0.0, 0.0, 1.0);
}"""

    const val RESIDUAL = HEAD + """
uniform sampler2D uPressure;
uniform sampler2D uDivergence;
uniform sampler2D uMask;
uniform float h2;
void main () {
  float C = texture(uPressure, vUv).x;
  float L = texture(uPressure, vL).x;
  float R = texture(uPressure, vR).x;
  float T = texture(uPressure, vT).x;
  float B = texture(uPressure, vB).x;
  if (texture(uMask, vL).r > 0.5) L = C;
  if (texture(uMask, vR).r > 0.5) R = C;
  if (texture(uMask, vT).r > 0.5) T = C;
  if (texture(uMask, vB).r > 0.5) B = C;
  float r = texture(uDivergence, vUv).x - (L + R + T + B - 4.0 * C) / h2;
  r *= 1.0 - step(0.5, texture(uMask, vUv).r);
  fragColor = vec4(r, 0.0, 0.0, 1.0);
}"""

    const val ADD = HEAD + """
uniform sampler2D uA;
uniform sampler2D uB;
void main () {
  fragColor = texture(uA, vUv) + texture(uB, vUv);
}"""

    /** Subtract the pressure gradient: this is what keeps the water incompressible. */
    const val GRADIENT = HEAD + """
uniform sampler2D uPressure;
uniform sampler2D uVelocity;
uniform sampler2D uMask;
uniform float damping;
uniform float softDrag;
void main () {
  float C = texture(uPressure, vUv).x;
  float L = texture(uPressure, vL).x;
  float B = texture(uPressure, vB).x;
  vec2 vel = texture(uVelocity, vUv).xy - vec2(C - L, C - B);
  float solid = step(0.5, texture(uMask, vUv).r);
  if (vL.x < 0.0 || solid > 0.5 || texture(uMask, vL).r > 0.5) vel.x = 0.0;
  if (vB.y < 0.0 || solid > 0.5 || texture(uMask, vB).r > 0.5) vel.y = 0.0;
  vel *= 1.0 - softDrag * texture(uMask, vUv).g;   // a soft thing slows the water passing through it
  fragColor = vec4(vel * damping, 0.0, 1.0);
}"""

    const val BLUR = HEAD + """
uniform sampler2D uSource;
uniform vec2 dir;
void main () {
  vec4 sum = texture(uSource, vUv) * 0.227;
  sum += (texture(uSource, vUv + dir * 1.0) + texture(uSource, vUv - dir * 1.0)) * 0.194;
  sum += (texture(uSource, vUv + dir * 2.0) + texture(uSource, vUv - dir * 2.0)) * 0.122;
  sum += (texture(uSource, vUv + dir * 3.0) + texture(uSource, vUv - dir * 3.0)) * 0.054;
  sum += (texture(uSource, vUv + dir * 4.0) + texture(uSource, vUv - dir * 4.0)) * 0.016;
  fragColor = sum;
}"""

    /**
     * The solids: the floor band and every thing standing in the water. Red is solid (the
     * water goes around it), green is a soft thing (the water passes through, slowed).
     * Things: x, y (0..1, y up) and radii in view heights; kinds: shape (0 round, 1 spiky,
     * 2 flat), soft, angle.
     */
    const val MASK = HEAD + """
uniform float floorY;
uniform float aspect;
uniform int count;
uniform vec4 shapes[8];
uniform vec4 kinds[8];
void main () {
  float solid = step(vUv.y, floorY);
  float drag = 0.0;
  for (int i = 0; i < 8; i++) {
    if (i >= count) break;
    vec4 s = shapes[i];
    vec4 k = kinds[i];
    vec2 d = vec2((vUv.x - s.x) * aspect, vUv.y - s.y);
    float c = cos(k.z);
    float n = sin(k.z);
    d = vec2(c * d.x + n * d.y, -n * d.x + c * d.y);
    vec2 q = d / max(s.zw, vec2(1e-4));
    float r = length(q);
    float edge = 1.0;
    if (k.x > 0.5 && k.x < 1.5) edge = 0.74 + 0.26 * cos(7.0 * atan(q.y, q.x));   // spiky: a seven-pointed star
    float inside = step(r, edge);
    if (k.y > 0.5) drag = max(drag, inside * (1.0 - smoothstep(0.5 * edge, edge, r)));
    else solid = max(solid, inside);
  }
  fragColor = vec4(solid, drag, 0.0, 1.0);
}"""

    /**
     * Drawing the tank. look 0 = smoke: the dye is coloured light in a dark tank, thin
     * wisps glow faintly and thick cores bloom toward white. look 1 = ink: the dye is
     * absorbance on pale water, as in the browser tank. Both use the browser tank's
     * depth shading (a soft copy gives broad form, the sharp dye the fine creases).
     */
    const val DISPLAY = HEAD + """
uniform sampler2D uDye;
uniform sampler2D uBlur;
uniform sampler2D uMask;
uniform vec2 dyeTexel;
uniform vec2 blurTexel;
uniform float density;
uniform float shade;
uniform float look;
uniform vec3 bg;
uniform float aspect;
uniform int lightCount;
uniform vec4 lights[4];      // x, y (0..1, y up), reach (view heights), strength
uniform vec3 lightColors[4];
float thick (vec2 uv, sampler2D t) {
  return 1.0 - exp(-0.9 * dot(max(texture(t, uv).rgb, 0.0), vec3(0.3333)));
}
void main () {
  vec3 amount = max(texture(uDye, vUv).rgb, 0.0);
  vec2 q = vUv - 0.5;
  vec3 back = bg * (1.0 - 0.18 * dot(q, q));
  float lit = 0.0;
  float shadow = 0.0;
  if (shade > 0.0) {
    vec2 bx = vec2(blurTexel.x, 0.0);
    vec2 by = vec2(0.0, blurTexel.y);
    vec2 broad = vec2(thick(vUv + bx, uBlur) - thick(vUv - bx, uBlur),
                      thick(vUv + by, uBlur) - thick(vUv - by, uBlur));
    vec2 fx = vec2(dyeTexel.x * 1.5, 0.0);
    vec2 fy = vec2(0.0, dyeTexel.y * 1.5);
    vec2 fine = vec2(thick(vUv + fx, uDye) - thick(vUv - fx, uDye),
                     thick(vUv + fy, uDye) - thick(vUv - fy, uDye));
    vec3 n = normalize(vec3(-(broad * 7.0 + fine * 1.6), 1.0));
    vec3 light = normalize(vec3(-0.45, 0.55, 0.70));
    float facing = dot(n, light) - light.z;
    float core = thick(vUv, uBlur);
    amount *= clamp(1.0 - shade * 1.2 * facing, 0.5, 2.0) * (1.0 + 0.15 * shade * core);
    lit = shade * max(facing, 0.0);
    shadow = shade * max(-facing, 0.0);
  }
  vec3 col;
  if (look < 0.5) {
    // smoke: glow = 1 - exp(-density * amount) per channel; thick smoke veils what is behind
    vec3 glow = 1.0 - exp(-density * amount);
    float veil = exp(-0.35 * density * dot(amount, vec3(0.3333)));
    float cover = 1.0 - veil;
    col = back * veil + glow;
    col *= 1.0 - min(1.2 * shadow * cover, 0.6);
    col += glow * min(1.4 * lit, 0.8);
    col += vec3(1.0) * smoothstep(1.2, 3.0, dot(amount, vec3(0.3333)) * density) * 0.25;
  } else {
    vec3 paper = back;
    col = paper * exp(-density * amount);
    float cover = 1.0 - dot(col / max(paper, vec3(0.01)), vec3(0.3333));
    col *= 1.0 - min(1.4 * shadow * cover, 0.7);
    col += (paper - col) * min(1.1 * lit * cover, 0.6);
  }
  // Light from glowing things: a pool in the water, caught brighter by smoke or ink near it.
  vec3 pool = vec3(0.0);
  for (int i = 0; i < 4; i++) {
    if (i >= lightCount) break;
    vec2 d = vUv - lights[i].xy;
    d.x *= aspect;
    pool += lightColors[i] * lights[i].w * exp(-dot(d, d) / (lights[i].z * lights[i].z));
  }
  float body = 1.0 - exp(-dot(amount, vec3(0.3333)) * density);
  col += pool * (look < 0.5 ? (0.45 + 1.2 * body) : (0.12 + 0.4 * body));
  float m = smoothstep(0.35, 0.65, texture(uMask, vUv).r);
  col = mix(col, back, m);
  // dither away banding in the dark gradients
  float dth = (fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5453) - 0.5) / 255.0;
  fragColor = vec4(clamp(col + dth, 0.0, 1.0), 1.0);
}"""
}
