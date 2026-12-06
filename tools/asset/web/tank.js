// Runs inside headless Chrome. A JavaScript copy of the app's water step (InkSim.kt and
// the pour in InkView.kt), driven by the app's own shader strings, which the Python side
// reads out of InkShaders.kt. It exists to show an asset in the real tank before it ships.
// It shows look and flow. It says nothing about speed on a phone.
// Input: window.JOB (see preview() in nurture_asset.py). Output: JSON in <pre id="out">.
(async function () {
  const out = (o) => { document.getElementById('out').textContent = JSON.stringify(o); };
  try {
    const J = window.JOB, S = J.shaders;
    const W = J.view.w, H = J.view.h, aspect = W / H;
    const glc = document.createElement('canvas'); glc.width = W; glc.height = H;
    const gl = glc.getContext('webgl2', { preserveDrawingBuffer: true, antialias: false, alpha: false });
    if (!gl) throw new Error('no WebGL2');
    if (!gl.getExtension('EXT_color_buffer_float') && !gl.getExtension('EXT_color_buffer_half_float')) throw new Error('no half-float render targets');
    const loadImage = (url) => new Promise((ok, bad) => { const i = new Image(); i.onload = () => ok(i); i.onerror = () => bad(new Error('image did not load')); i.src = url; });
    const redOf = (img, w, h) => {      // the red channel, rows flipped so y points up
      const c = document.createElement('canvas'); c.width = w; c.height = h;
      const x = c.getContext('2d'); x.drawImage(img, 0, 0, w, h);
      const d = x.getImageData(0, 0, w, h).data, r = new Uint8Array(w * h);
      for (let y = 0; y < h; y++) for (let i = 0; i < w; i++) r[(h - 1 - y) * w + i] = d[(y * w + i) * 4];
      return r;
    };

    // ---- programs
    const sh = (type, src, name) => {
      const s = gl.createShader(type); gl.shaderSource(s, src); gl.compileShader(s);
      if (!gl.getShaderParameter(s, gl.COMPILE_STATUS)) throw new Error(name + ': ' + gl.getShaderInfoLog(s));
      return s;
    };
    const vert = sh(gl.VERTEX_SHADER, S.VERT, 'VERT');
    const prog = (name) => {
      const id = gl.createProgram();
      gl.attachShader(id, vert); gl.attachShader(id, sh(gl.FRAGMENT_SHADER, S[name], name));
      gl.bindAttribLocation(id, 0, 'aPos'); gl.linkProgram(id);
      if (!gl.getProgramParameter(id, gl.LINK_STATUS)) throw new Error(name + ' link: ' + gl.getProgramInfoLog(id));
      const cache = {};
      return { id, u: (n) => (n in cache ? cache[n] : (cache[n] = gl.getUniformLocation(id, n))) };
    };
    const P = {};
    for (const n of ['SPLAT', 'BODY', 'ADVECT', 'ADVECT_VELOCITY', 'MACCORMACK', 'CURL', 'FORCES', 'DIVERGENCE', 'SCALE', 'PRESSURE', 'RESIDUAL', 'ADD', 'GRADIENT', 'BLUR', 'DISPLAY', 'MASK']) P[n] = prog(n);
    const quad = gl.createBuffer();
    gl.bindBuffer(gl.ARRAY_BUFFER, quad);
    gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 1, -1, -1, 1, 1, 1]), gl.STATIC_DRAW);
    gl.enableVertexAttribArray(0); gl.vertexAttribPointer(0, 2, gl.FLOAT, false, 0, 0);
    gl.disable(gl.BLEND); gl.disable(gl.DEPTH_TEST);

    // ---- grids (InkSim.resize)
    const target = (w, h, linear = true, bytes = false) => {
      const tex = gl.createTexture(); gl.bindTexture(gl.TEXTURE_2D, tex);
      const f = linear ? gl.LINEAR : gl.NEAREST;
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, f); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, f);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
      if (bytes) gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA8, w, h, 0, gl.RGBA, gl.UNSIGNED_BYTE, null);
      else gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA16F, w, h, 0, gl.RGBA, gl.HALF_FLOAT, null);
      const fbo = gl.createFramebuffer(); gl.bindFramebuffer(gl.FRAMEBUFFER, fbo);
      gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, tex, 0);
      if (gl.checkFramebufferStatus(gl.FRAMEBUFFER) !== gl.FRAMEBUFFER_COMPLETE) throw new Error('render target refused');
      gl.viewport(0, 0, w, h); gl.clearColor(0, 0, 0, 1); gl.clear(gl.COLOR_BUFFER_BIT);
      return { tex, fbo, w, h };
    };
    const pp = (w, h) => ({ read: target(w, h), write: target(w, h), swap() { const t = this.read; this.read = this.write; this.write = t; } });
    const snap = (v, m) => Math.max(m, Math.round(v / m) * m);
    const grid = (long, m) => (aspect >= 1 ? [long, snap(long / aspect, m)] : [snap(long * aspect, m), long]);
    const [simW, simH] = grid(J.detail.sim, 16), [dyeW, dyeH] = grid(J.detail.dye, 1);
    const simScale = Math.max(simW, simH) / 256;
    const velocity = pp(simW, simH), dye = pp(dyeW, dyeH);
    const curl = target(simW, simH, false);
    const blurA = target((dyeW + 3) >> 2, (dyeH + 3) >> 2), blurB = target(blurA.w, blurA.h);
    const dyeTmpA = target(dyeW, dyeH), dyeTmpB = target(dyeW, dyeH);
    const levels = [];
    for (let w = simW, h = simH, h2 = 1; ;) {
      levels.push({ w, h, h2, p: pp(w, h), rhs: target(w, h), res: target(w, h) });
      if (w % 2 || h % 2 || Math.min(w, h) / 2 < 6) break;
      w /= 2; h /= 2; h2 *= 4;
    }
    const mask = target(simW * 2, simH * 2, true, true);

    // ---- the pictures the asset brings: shape masks (a stack of layers) and a backdrop
    const M = 128, layers = Math.max(1, J.maskLayers.length);
    const shapesTex = gl.createTexture();
    gl.activeTexture(gl.TEXTURE7); gl.bindTexture(gl.TEXTURE_2D_ARRAY, shapesTex);
    gl.pixelStorei(gl.UNPACK_ALIGNMENT, 1);
    gl.texImage3D(gl.TEXTURE_2D_ARRAY, 0, gl.R8, M, M, layers, 0, gl.RED, gl.UNSIGNED_BYTE, null);
    for (let i = 0; i < J.maskLayers.length; i++) gl.texSubImage3D(gl.TEXTURE_2D_ARRAY, 0, 0, 0, i, M, M, 1, gl.RED, gl.UNSIGNED_BYTE, redOf(await loadImage(J.maskLayers[i]), M, M));
    for (const k of [gl.TEXTURE_MIN_FILTER, gl.TEXTURE_MAG_FILTER]) gl.texParameteri(gl.TEXTURE_2D_ARRAY, k, gl.LINEAR);
    gl.texParameteri(gl.TEXTURE_2D_ARRAY, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE); gl.texParameteri(gl.TEXTURE_2D_ARRAY, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
    const backTex = gl.createTexture();
    gl.activeTexture(gl.TEXTURE6); gl.bindTexture(gl.TEXTURE_2D, backTex);
    if (J.backdrop) { const im = await loadImage(J.backdrop); gl.texImage2D(gl.TEXTURE_2D, 0, gl.R8, im.width, im.height, 0, gl.RED, gl.UNSIGNED_BYTE, redOf(im, im.width, im.height)); }
    else gl.texImage2D(gl.TEXTURE_2D, 0, gl.R8, 1, 1, 0, gl.RED, gl.UNSIGNED_BYTE, new Uint8Array([128]));
    for (const k of [gl.TEXTURE_MIN_FILTER, gl.TEXTURE_MAG_FILTER]) gl.texParameteri(gl.TEXTURE_2D, k, gl.LINEAR);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);

    // ---- helpers
    const use = (p, w, h) => { gl.useProgram(p.id); gl.uniform2f(p.u('texel'), 1 / w, 1 / h); };
    const bind = (p, name, unit, tex) => { gl.activeTexture(gl.TEXTURE0 + unit); gl.bindTexture(gl.TEXTURE_2D, tex); gl.uniform1i(p.u(name), unit); };
    const draw = (t) => {
      if (t) { gl.bindFramebuffer(gl.FRAMEBUFFER, t.fbo); gl.viewport(0, 0, t.w, t.h); }
      else { gl.bindFramebuffer(gl.FRAMEBUFFER, null); gl.viewport(0, 0, W, H); }
      gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4);
    };
    const clear = (t) => { gl.bindFramebuffer(gl.FRAMEBUFFER, t.fbo); gl.viewport(0, 0, t.w, t.h); gl.clearColor(0, 0, 0, 1); gl.clear(gl.COLOR_BUFFER_BIT); };

    const setSolids = (floor, things) => {
      const shapes = new Float32Array(32), kinds = new Float32Array(32), n = Math.min(8, things.length);
      for (let i = 0; i < n; i++) {
        const t = things[i];
        shapes.set([t.x, t.y, t.rx, t.ry], i * 4);
        kinds.set([t.kind, t.soft ? 1 : 0, t.angle || 0, 0], i * 4);
      }
      const p = P.MASK; use(p, mask.w, mask.h);
      gl.uniform1f(p.u('floorY'), floor); gl.uniform1f(p.u('aspect'), aspect); gl.uniform1i(p.u('count'), n);
      gl.uniform4fv(p.u('shapes[0]'), shapes); gl.uniform4fv(p.u('kinds[0]'), kinds);
      gl.activeTexture(gl.TEXTURE7); gl.bindTexture(gl.TEXTURE_2D_ARRAY, shapesTex); gl.uniform1i(p.u('uShapes'), 7);
      draw(mask);
    };
    const splatInto = (buf, x, y, a, b, c, radius, cap) => {
      const p = P.SPLAT; use(p, buf.read.w, buf.read.h);
      bind(p, 'uTarget', 0, buf.read.tex); bind(p, 'uMask', 1, mask.tex);
      gl.uniform1f(p.u('aspect'), aspect); gl.uniform2f(p.u('point'), x, y); gl.uniform3f(p.u('value'), a, b, c);
      gl.uniform1f(p.u('radius'), radius); gl.uniform1f(p.u('cap'), cap);
      draw(buf.write); buf.swap();
    };
    const splat = (x, y, vx, vy, r, g, b, radius, pushWidth = 4) => {
      if (vx || vy) splatInto(velocity, x, y, vx, vy, 0, radius * pushWidth, 1500);
      if (r || g || b) splatInto(dye, x, y, r, g, b, radius, 8);
    };
    const diffusionRate = (t, dt, spread) => { const res = Math.max(t.w, t.h) / 1024; return Math.min(spread * res * res, 0.2 / Math.abs(dt)); };
    const advectPass = (src, t, dt, decay, diffusion) => {
      const p = P.ADVECT; use(p, t.w, t.h);
      bind(p, 'uVelocity', 0, velocity.read.tex); bind(p, 'uSource', 1, src); bind(p, 'uMask', 2, mask.tex);
      gl.uniform2f(p.u('simTexel'), 1 / simW, 1 / simH); gl.uniform2f(p.u('srcTexel'), 1 / t.w, 1 / t.h);
      gl.uniform1f(p.u('dt'), dt); gl.uniform1f(p.u('decay'), decay); gl.uniform1f(p.u('diffusion'), diffusion);
      draw(t);
    };
    const advectDye = (dt, decay, prm) => {
      advectPass(dye.read.tex, dyeTmpA, dt, 0, 0);
      advectPass(dyeTmpA.tex, dyeTmpB, -dt, 0, 0);
      const p = P.MACCORMACK; use(p, dye.read.w, dye.read.h);
      bind(p, 'uVelocity', 0, velocity.read.tex); bind(p, 'uSource', 1, dye.read.tex); bind(p, 'uHat', 2, dyeTmpA.tex);
      bind(p, 'uBack', 3, dyeTmpB.tex); bind(p, 'uMask', 4, mask.tex);
      gl.uniform2f(p.u('simTexel'), 1 / simW, 1 / simH); gl.uniform2f(p.u('srcTexel'), 1 / dye.read.w, 1 / dye.read.h);
      gl.uniform1f(p.u('dt'), dt); gl.uniform1f(p.u('decay'), decay); gl.uniform1f(p.u('diffusion'), diffusionRate(dye.write, dt, prm.spread));
      draw(dye.write); dye.swap();
    };
    const smooth = (l, passes, omega) => {
      const p = P.PRESSURE; use(p, l.w, l.h);
      bind(p, 'uDivergence', 1, l.rhs.tex); bind(p, 'uMask', 2, mask.tex);
      gl.uniform1f(p.u('h2'), l.h2); gl.uniform1f(p.u('omega'), omega);
      for (let i = 0; i < passes; i++) { bind(p, 'uPressure', 0, l.p.read.tex); draw(l.p.write); l.p.swap(); }
    };
    const vCycle = (i) => {
      const l = levels[i];
      if (i === levels.length - 1) { smooth(l, 12, 0.8); return; }
      smooth(l, 2, 0.8);
      let p = P.RESIDUAL; use(p, l.w, l.h);
      bind(p, 'uPressure', 0, l.p.read.tex); bind(p, 'uDivergence', 1, l.rhs.tex); bind(p, 'uMask', 2, mask.tex);
      gl.uniform1f(p.u('h2'), l.h2); draw(l.res);
      const c = levels[i + 1];
      p = P.SCALE; use(p, c.w, c.h); bind(p, 'uSource', 0, l.res.tex); gl.uniform1f(p.u('amount'), 1); draw(c.rhs);
      clear(c.p.read);
      vCycle(i + 1);
      p = P.ADD; use(p, l.w, l.h); bind(p, 'uA', 0, l.p.read.tex); bind(p, 'uB', 1, c.p.read.tex); draw(l.p.write); l.p.swap();
      smooth(l, 2, 0.8);
    };
    let stepCount = 0;
    const step = (dt, prm) => {
      stepCount++;
      let p = P.CURL; use(p, simW, simH); bind(p, 'uVelocity', 0, velocity.read.tex); draw(curl);
      p = P.FORCES; use(p, simW, simH);
      bind(p, 'uVelocity', 0, velocity.read.tex); bind(p, 'uCurl', 1, curl.tex); bind(p, 'uDye', 2, dye.read.tex);
      gl.uniform1f(p.u('curlStrength'), prm.curl); gl.uniform1f(p.u('sink'), prm.sink * simScale); gl.uniform1f(p.u('dt'), dt);
      gl.uniform1f(p.u('aspect'), aspect); gl.uniform1f(p.u('time'), (stepCount % 100000) * dt);
      gl.uniform1f(p.u('unevenness'), prm.unevenness); gl.uniform2f(p.u('down'), prm.downX, prm.downY);
      draw(velocity.write); velocity.swap();
      p = P.ADVECT_VELOCITY; use(p, simW, simH); bind(p, 'uVelocity', 0, velocity.read.tex);
      gl.uniform2f(p.u('simTexel'), 1 / simW, 1 / simH); gl.uniform1f(p.u('dt'), dt);
      draw(velocity.write); velocity.swap();
      const pressure = levels[0].p, divergence = levels[0].rhs;
      p = P.DIVERGENCE; use(p, simW, simH); bind(p, 'uVelocity', 0, velocity.read.tex); bind(p, 'uMask', 1, mask.tex); draw(divergence);
      p = P.SCALE; use(p, simW, simH); bind(p, 'uSource', 0, pressure.read.tex); gl.uniform1f(p.u('amount'), 0.8); draw(pressure.write); pressure.swap();
      if (levels.length > 1) for (let i = 0; i < prm.pressureCycles; i++) vCycle(0); else smooth(levels[0], 30, 1);
      p = P.GRADIENT; use(p, simW, simH);
      bind(p, 'uPressure', 0, pressure.read.tex); bind(p, 'uVelocity', 1, velocity.read.tex); bind(p, 'uMask', 2, mask.tex);
      gl.uniform1f(p.u('damping'), Math.exp(-prm.damping * dt)); gl.uniform1f(p.u('softDrag'), prm.softDrag);
      draw(velocity.write); velocity.swap();
      advectDye(dt, prm.fade, prm);
    };
    const render = (look, bg, density, shade, lights, lightColors, nLights) => {
      let p;
      p = P.SCALE; use(p, blurA.w, blurA.h); bind(p, 'uSource', 0, dye.read.tex); gl.uniform1f(p.u('amount'), 1); draw(blurA);
      p = P.BLUR; use(p, blurA.w, blurA.h);
      for (let i = 0; i < 2; i++) {
        bind(p, 'uSource', 0, blurA.tex); gl.uniform2f(p.u('dir'), 1 / blurA.w, 0); draw(blurB);
        bind(p, 'uSource', 0, blurB.tex); gl.uniform2f(p.u('dir'), 0, 1 / blurA.h); draw(blurA);
      }
      p = P.DISPLAY; use(p, W, H);
      bind(p, 'uDye', 0, dye.read.tex); bind(p, 'uMask', 1, mask.tex); bind(p, 'uBlur', 2, blurA.tex); bind(p, 'uBackdrop', 6, backTex);
      gl.uniform2f(p.u('dyeTexel'), 1 / dyeW, 1 / dyeH); gl.uniform2f(p.u('blurTexel'), 1 / blurA.w, 1 / blurA.h);
      gl.uniform1f(p.u('density'), density); gl.uniform1f(p.u('shade'), shade); gl.uniform1f(p.u('look'), look);
      gl.uniform3f(p.u('bg'), bg[0], bg[1], bg[2]); gl.uniform1f(p.u('aspect'), aspect);
      gl.uniform1i(p.u('lightCount'), nLights); gl.uniform4fv(p.u('lights[0]'), lights); gl.uniform3fv(p.u('lightColors[0]'), lightColors);
      draw(null);
    };

    // ---- the creature (InkView.pour, with a calm, awake, mildly curious creature)
    const C = { energy: 0.7, curiosity: 0.5, lonely: 0.1, stress: 0.15, red: 0.45, green: 0.85, blue: 0.8, r: J.creature.r };
    const prm = { curl: 0, sink: 0, unevenness: 0, damping: 0.35, fade: 0, spread: 0.25, pressureCycles: 2, downX: 0, downY: -1, softDrag: 0.12 };
    const dyeFor = (look, r, g, b, amount) => {
      if (look === 0) return [r * amount, g * amount, b * amount];
      const ar = -Math.log(Math.max(r, 0.04)), ag = -Math.log(Math.max(g, 0.04)), ab = -Math.log(Math.max(b, 0.04));
      const top = Math.max(ar, ag, ab);
      if (top < 0.08) return [0.6 * amount, 0.6 * amount, 0.6 * amount];
      const k = 1.6 / top * amount; return [ar * k, ag * k, ab * k];
    };
    let simTime = 0;
    const pour = (look, b, dt) => {
      prm.curl = 2.5 + 7 * C.stress + 2 * C.curiosity;
      prm.sink = 14 * (1 - C.stress) + -30 * C.stress;
      prm.fade = 0.6 + 0.45 * C.lonely + 0.25 * (1 - C.energy);
      prm.unevenness = 0.25 + 0.3 * C.stress;
      if (Math.hypot(b.vx, b.vy) > 0.002) splat(b.x, b.y, b.vx * simW * 0.08, b.vy * simH * 0.08, 0, 0, 0, (C.r * 0.9) ** 2, 1);
      const col = dyeFor(look, 0.35 + 0.65 * C.red, 0.35 + 0.65 * C.green, 0.35 + 0.65 * C.blue, (0.65 + 0.35 * C.energy) * (1 - 0.3 * C.lonely));
      const p = P.BODY; use(p, dye.read.w, dye.read.h);
      bind(p, 'uTarget', 0, dye.read.tex); bind(p, 'uMask', 1, mask.tex);
      gl.uniform1f(p.u('aspect'), aspect); gl.uniform2f(p.u('head'), b.x, b.y);
      gl.uniform3f(p.u('headR'), C.r, C.r, C.r * 0.9); gl.uniform2fv(p.u('pts[0]'), b.joints);
      gl.uniform1f(p.u('r'), C.r); gl.uniform3f(p.u('color'), col[0], col[1], col[2]);
      gl.uniform1f(p.u('k'), 1 - Math.exp(-9 * dt)); gl.uniform1f(p.u('kGap'), 1 - Math.exp(-60 * dt));
      const ex = 0.36 * C.r / aspect, ey = b.y + 0.12 * C.r;
      gl.uniform4f(p.u('eyes'), b.x - ex, ey, b.x + ex, ey); gl.uniform2f(p.u('eyeR'), 0.17 * C.r, 0.2 * C.r);
      gl.uniform4f(p.u('mouth'), 0, 0, 0, 0);
      gl.uniform1f(p.u('time'), simTime % 1000); gl.uniform1f(p.u('wisp'), 0.25 + 0.6 * C.stress);
      gl.uniform1f(p.u('reach'), 0.9 * (1 + 0.6 * C.stress)); gl.uniform1f(p.u('kFar'), 1 - Math.exp(-6 * dt));
      draw(dye.write); dye.swap();
      const j = b.joints;
      for (let k = 0; k < 3; k++) {
        let dx = (j[k * 2 + 2] - j[k * 2]) * aspect, dy = j[k * 2 + 3] - j[k * 2 + 1];
        const len = Math.max(1e-4, Math.hypot(dx, dy)); dx /= len; dy /= len;
        const sway = Math.sin(simTime * (4.5 + k) + k * 2.1) * (0.25 + 0.5 * C.stress);
        const push = (1.5 + 3 * C.energy) * simScale * Math.min(1, dt * 30) * (1 - 0.3 * k);
        const rad = C.r * (0.28 + 0.1 * k);
        splat(j[k * 2], j[k * 2 + 1], (dx - dy * sway) * push, (dy + dx * sway) * push, 0, 0, 0, rad * rad);
      }
    };
    // where the creature is at time t: it drifts across the tank and dips past the new thing
    const bodyAt = (t) => {
      const pos = (u) => [0.5 + 0.3 * Math.sin(u * 0.9 - 0.9), J.floor + 0.3 + 0.12 * Math.cos(u * 1.8 - 1.8)];
      const [x, y] = pos(t), [x1, y1] = pos(t + 0.01);
      const joints = new Float32Array(12);
      for (let i = 0; i < 6; i++) {
        const [px, py] = pos(t - i * 0.16);
        joints[i * 2] = px + 0.012 * Math.sin(t * 3 + i) * (i / 5) / aspect;
        joints[i * 2 + 1] = py - i * C.r * 0.42;
      }
      return { x, y, vx: (x1 - x) / 0.01, vy: (y1 - y) / 0.01, joints };
    };

    // ---- drawing the things over the water, as the app's Canvas does
    const shot = document.createElement('canvas'); shot.width = W; shot.height = H;
    const ctx = shot.getContext('2d');
    const sprites = [];
    for (const t of J.things) sprites.push(t.look ? await loadImage(t.look) : null);
    const tinted = (img, rgb, lit) => {
      const c = document.createElement('canvas'); c.width = img.width; c.height = img.height;
      const x = c.getContext('2d'); x.drawImage(img, 0, 0);
      x.globalCompositeOperation = 'multiply'; x.fillStyle = `rgb(${rgb.map((v) => Math.round(v * lit)).join(',')})`; x.fillRect(0, 0, c.width, c.height);
      x.globalCompositeOperation = 'destination-in'; x.drawImage(img, 0, 0);
      return c;
    };
    const drawThings = (light) => {
      ctx.drawImage(glc, 0, 0);
      J.things.forEach((t, i) => {
        const cx = t.x * W, cy = (1 - t.y) * H, rx = t.rx * H, ry = t.ry * H;
        const lit = t.glow ? 1 : 0.45 + 0.55 * light;
        if (t.glow) {
          const g = ctx.createRadialGradient(cx, cy, 0, cx, cy, Math.max(rx, ry) * 2.6);
          g.addColorStop(0, `rgba(${t.rgb.join(',')},${Math.min(0.67, Math.max(0.16, 0.59 * (1.15 - light * 0.6)))})`); g.addColorStop(1, `rgba(${t.rgb.join(',')},0)`);
          ctx.fillStyle = g; ctx.beginPath(); ctx.arc(cx, cy, Math.max(rx, ry) * 2.6, 0, 7); ctx.fill();
        }
        if (sprites[i]) { ctx.globalAlpha = t.soft ? 0.84 : 1; ctx.drawImage(tinted(sprites[i], t.rgb, lit), cx - rx, cy - ry, rx * 2, ry * 2); ctx.globalAlpha = 1; }
        else { ctx.fillStyle = `rgb(${t.rgb.map((v) => Math.round(v * lit)).join(',')})`; ctx.beginPath(); ctx.ellipse(cx, cy, rx, ry, 0, 0, 7); ctx.fill(); }
      });
    };
    const lightsFor = (bg) => {
      const lights = new Float32Array(16), cols = new Float32Array(12); let n = 0;
      for (const t of J.things) {
        if (!t.glow || n === 4) continue;
        lights.set([t.x, t.y, Math.max(t.rx, t.ry) * 3.5, 0.35 + 0.5 * (1 - Math.min(1, (bg[0] + bg[1] + bg[2]) / (3 * 30 / 255)))], n * 4);
        cols.set(t.rgb.map((v) => v / 255), n * 3); n++;
      }
      return [lights, cols, n];
    };
    const frame = (look, bg, light) => {
      const paper = (bg[0] + bg[1] + bg[2]) / (3 * (30 / 255)), pale = Math.min(1, Math.max(0.25, 0.25 + 0.75 * paper));
      const [l, c, n] = lightsFor(bg);
      if (look === 1) render(1, [0.93 * pale, 0.95 * pale, 0.97 * pale], 3.4, 1, l, c, n); else render(0, bg, 1.6, 1, l, c, n);
      drawThings(light);
      return shot.toDataURL('image/jpeg', 0.9);
    };

    // ---- run: one pass per look
    const result = { ok: true, grid: `${simW}x${simH} water, ${dyeW}x${dyeH} ink`, clip: [], stills: {} };
    const dt = 1 / 120, frames = Math.round(J.seconds * 60);
    const bright = J.bg, dim = J.bg.map((v) => v * 0.3);
    for (const look of J.looks) {
      for (const t of [velocity.read, velocity.write, dye.read, dye.write, levels[0].p.read, levels[0].p.write]) clear(t);
      setSolids(J.floor, J.things);
      simTime = 0; stepCount = 0;
      for (let f = 0; f < frames; f++) {
        const tilt = f > frames * 0.62 ? Math.min(1, (f - frames * 0.62) / 30) * J.tilt : 0;
        const n = Math.hypot(tilt, 1); prm.downX = tilt / n; prm.downY = -1 / n;
        for (let s = 0; s < 2; s++) {
          const b = bodyAt(simTime);
          pour(look, b, dt);
          for (const t of J.things) if (t.glow) splat(t.x, t.y + t.ry * 1.25, -prm.downX * 0.6 * simScale * Math.min(1, dt * 30) * 4, -prm.downY * 0.6 * simScale * Math.min(1, dt * 30) * 4, 0, 0, 0, (t.rx * 0.8) ** 2, 1);
          step(dt, prm); simTime += dt;
        }
        if (look === J.looks[0] && f % J.clipEvery === 0) result.clip.push(frame(look, bright, 1));
        if (f === Math.round(frames * 0.55)) { result.stills[`look${look}-bright`] = frame(look, bright, 1); result.stills[`look${look}-dim`] = frame(look, dim, 0.3); }
        if (f === frames - 1) result.stills[`look${look}-tilted`] = frame(look, bright, 1);
      }
    }
    // the solids as the water sees them, for checking the mask against the picture
    const mp = new Uint8Array(mask.w * mask.h * 4);
    gl.bindFramebuffer(gl.FRAMEBUFFER, mask.fbo); gl.readPixels(0, 0, mask.w, mask.h, gl.RGBA, gl.UNSIGNED_BYTE, mp);
    const mc = document.createElement('canvas'); mc.width = mask.w; mc.height = mask.h;
    const mx = mc.getContext('2d'), id = mx.createImageData(mask.w, mask.h);
    for (let y = 0; y < mask.h; y++) for (let x = 0; x < mask.w; x++) {
      const s = ((mask.h - 1 - y) * mask.w + x) * 4, d = (y * mask.w + x) * 4;
      id.data[d] = mp[s]; id.data[d + 1] = mp[s + 1]; id.data[d + 2] = 0; id.data[d + 3] = 255;
    }
    mx.putImageData(id, 0, 0);
    result.mask = mc.toDataURL('image/png');
    out(result);
  } catch (e) {
    out({ ok: false, error: String(e && e.stack || e) });
  }
})();
