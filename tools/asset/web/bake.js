// Runs inside headless Chrome. Bakes one still picture from a GLSL snippet or an SVG.
// Input: window.JOB = { mode: "glsl"|"svg", size, source, seed, channels: "thing"|"grey" }
// Output: a PNG data URL written into <pre id="out"> as JSON.
(async function () {
  const out = (o) => { document.getElementById('out').textContent = JSON.stringify(o); };
  try {
    const job = window.JOB;
    const size = job.size;
    const canvas = document.createElement('canvas');
    canvas.width = size; canvas.height = size;
    if (job.mode === 'svg') {
      const ctx = canvas.getContext('2d');
      const img = new Image();
      await new Promise((ok, bad) => { img.onload = ok; img.onerror = () => bad(new Error('the SVG did not load')); img.src = 'data:image/svg+xml;base64,' + btoa(unescape(encodeURIComponent(job.source))); });
      ctx.clearRect(0, 0, size, size);
      ctx.drawImage(img, 0, 0, size, size);
      out({ ok: true, png: canvas.toDataURL('image/png') });
      return;
    }
    const gl = canvas.getContext('webgl2', { premultipliedAlpha: false, preserveDrawingBuffer: true, antialias: false });
    if (!gl) throw new Error('no WebGL2');
    const vert = `#version 300 es
precision highp float;
in vec2 aPos;
out vec2 vUv;
void main () { vUv = aPos * 0.5 + 0.5; gl_Position = vec4(aPos, 0.0, 1.0); }`;
    // The snippet defines: vec4 asset(vec2 p, float seed)
    //   thing:  p is -1..1 with y up; returns (shade, shade, shade, coverage)
    //   grey:   p is 0..1 with y up;  returns the grey level in .r
    // Every pixel is the mean of 4x4 samples, so edges come out smooth.
    const frag = `#version 300 es
precision highp float;
in vec2 vUv;
out vec4 fragColor;
uniform float seed;
uniform float size;
uniform float thing;
` + job.source + `
void main () {
  vec4 sum = vec4(0.0);
  for (int j = 0; j < 4; j++) for (int i = 0; i < 4; i++) {
    vec2 uv = vUv + (vec2(float(i), float(j)) + 0.5 - 2.0) / (4.0 * size);
    vec4 c = clamp(asset(thing > 0.5 ? uv * 2.0 - 1.0 : uv, seed), 0.0, 1.0);
    if (thing > 0.5) sum += vec4(c.rgb * c.a, c.a); else sum += vec4(c.rrr, 1.0);
  }
  sum /= 16.0;
  fragColor = vec4(sum.a > 0.0 ? sum.rgb / sum.a : vec3(0.0), sum.a);
}`;
    const sh = (type, src) => {
      const s = gl.createShader(type);
      gl.shaderSource(s, src); gl.compileShader(s);
      if (!gl.getShaderParameter(s, gl.COMPILE_STATUS)) throw new Error('shader: ' + gl.getShaderInfoLog(s));
      return s;
    };
    const p = gl.createProgram();
    gl.attachShader(p, sh(gl.VERTEX_SHADER, vert));
    gl.attachShader(p, sh(gl.FRAGMENT_SHADER, frag));
    gl.bindAttribLocation(p, 0, 'aPos');
    gl.linkProgram(p);
    if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw new Error('link: ' + gl.getProgramInfoLog(p));
    gl.useProgram(p);
    const b = gl.createBuffer();
    gl.bindBuffer(gl.ARRAY_BUFFER, b);
    gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 1, -1, -1, 1, 1, 1]), gl.STATIC_DRAW);
    gl.enableVertexAttribArray(0);
    gl.vertexAttribPointer(0, 2, gl.FLOAT, false, 0, 0);
    gl.uniform1f(gl.getUniformLocation(p, 'seed'), job.seed);
    gl.uniform1f(gl.getUniformLocation(p, 'size'), size);
    gl.uniform1f(gl.getUniformLocation(p, 'thing'), job.channels === 'thing' ? 1 : 0);
    gl.viewport(0, 0, size, size);
    gl.disable(gl.BLEND);
    gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4);
    // Read the raw values rather than a PNG of the canvas, so nothing premultiplies them.
    const px = new Uint8Array(size * size * 4);
    gl.readPixels(0, 0, size, size, gl.RGBA, gl.UNSIGNED_BYTE, px);
    let bin = '';
    for (let i = 0; i < px.length; i += 8192) bin += String.fromCharCode.apply(null, px.subarray(i, i + 8192));
    out({ ok: true, raw: btoa(bin), size: size });
  } catch (e) {
    out({ ok: false, error: String(e && e.message || e) });
  }
})();
