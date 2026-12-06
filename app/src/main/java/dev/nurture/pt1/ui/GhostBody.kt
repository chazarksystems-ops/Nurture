package dev.nurture.pt1.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.os.Build
import android.annotation.TargetApi

/**
 * The ghost body: a glowing head with a smoky tail, drawn by one small GPU
 * program (AGSL, Android 13+). The head is a soft ball, the tail a chain of soft
 * segments that the view swings about like a rope, and Perlin-style noise stirs
 * both into smoke. Everything about the look is a number, so the
 * drives can push it around and the nights can grow it.
 *
 * Space inside the shader: the head centre is (0,0), one unit is the creature's
 * radius, and y points down toward the floor.
 */
@TargetApi(Build.VERSION_CODES.TIRAMISU)
class GhostBody private constructor(private val shader: RuntimeShader) {
    private val paint = Paint().apply { this.shader = this@GhostBody.shader }

    /** Everything the look depends on. All 0..1 unless noted. */
    class Look {
        var color = Color.WHITE
        /** Head squash and stretch (1 = round). */
        var sx = 1f; var sy = 1f
        /** How far the top of the head stretches up (1 = none). */
        var reach = 1f
        /** The tail's six joints from the head down, as x,y pairs in pixels. The view moves them. */
        val joints = FloatArray(12)
        /** How torn and restless the smoke is. */
        var wisp = 0.3f
        /** Inner light and halo. */
        var glow = 0.8f
        /** Overall solidity. */
        var alpha = 1f
        /** False when the ink tank draws the tail as real smoke: the shader then draws the head only. */
        var tail = true
    }

    fun draw(c: Canvas, cx: Float, cy: Float, r: Float, seconds: Float, look: Look) {
        shader.setFloatUniform("iCenter", cx, cy)
        shader.setFloatUniform("iR", r)
        shader.setFloatUniform("iTime", seconds)
        shader.setFloatUniform("iColor", Color.red(look.color) / 255f, Color.green(look.color) / 255f, Color.blue(look.color) / 255f)
        shader.setFloatUniform("iSquash", look.sx, look.sy * look.reach, look.sy)
        shader.setFloatUniform("iPts", look.joints)
        shader.setFloatUniform("iWisp", look.wisp)
        shader.setFloatUniform("iGlow", look.glow)
        shader.setFloatUniform("iAlpha", look.alpha)
        shader.setFloatUniform("iTail", if (look.tail) 1f else 0f)
        // Only the box around the creature is shaded, which keeps it cheap.
        var left = cx; var right = cx; var bottom = cy
        if (look.tail) for (i in 0 until 6) {
            left = minOf(left, look.joints[i * 2]); right = maxOf(right, look.joints[i * 2])
            bottom = maxOf(bottom, look.joints[i * 2 + 1])
        }
        c.drawRect(left - r * 2.8f, cy - r * 2.8f, right + r * 2.8f, bottom + r * 1.6f, paint)
    }

    companion object {
        /** Null if this phone cannot run it; the caller then draws the plain blob. */
        fun createOrNull(): GhostBody? = try {
            GhostBody(RuntimeShader(AGSL))
        } catch (e: Throwable) {
            android.util.Log.w("GhostBody", "shader unavailable, using the plain body", e)
            null
        }

        private const val AGSL = """
uniform float2 iCenter;
uniform float iR;
uniform float iTime;
uniform float3 iColor;
uniform float3 iSquash;   // x, y above centre, y below centre
uniform float2 iPts[6];   // the tail's joints, from the head down, in pixels
uniform float iWisp;
uniform float iGlow;
uniform float iAlpha;
uniform float iTail;      // 0: head only (the ink tank draws the tail)

float2 grad(float2 p) {
    float a = fract(sin(dot(p, float2(127.1, 311.7))) * 43758.5453) * 6.2831853;
    return float2(cos(a), sin(a));
}

// gradient (Perlin-style) noise, about -0.7..0.7
float gnoise(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    float2 u = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);
    float a = dot(grad(i), f);
    float b = dot(grad(i + float2(1.0, 0.0)), f - float2(1.0, 0.0));
    float c = dot(grad(i + float2(0.0, 1.0)), f - float2(0.0, 1.0));
    float d = dot(grad(i + float2(1.0, 1.0)), f - float2(1.0, 1.0));
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

float fbm(float2 p) {
    float v = 0.0;
    float amp = 0.5;
    for (int i = 0; i < 3; i++) {
        v += amp * gnoise(p);
        p = float2(p.x * 1.6 + p.y * 1.2, p.y * 1.6 - p.x * 1.2) + float2(17.0, 9.0);
        amp *= 0.5;
    }
    return v;
}

float smin(float a, float b, float k) {
    float h = clamp(0.5 + 0.5 * (b - a) / k, 0.0, 1.0);
    return mix(b, a, h) - k * h * (1.0 - h);
}

half4 main(float2 fragCoord) {
    float2 p = (fragCoord - iCenter) / iR;

    // head: a soft ball that can squash and stretch
    float2 q = float2(p.x / iSquash.x, p.y / (p.y < 0.0 ? iSquash.y : iSquash.z));
    float dHead = length(q) - 0.8;

    // smoke: the space itself is stirred, more so far from the head, and drifts down
    float far = smoothstep(-0.1, 0.9, dHead);
    float2 flow = float2(0.0, -iTime * 0.55);
    float2 warp = float2(fbm(p * 1.3 + flow), fbm(p * 1.3 + flow + float2(31.7, 5.3)));
    float2 pw = p + warp * far * (0.22 + iWisp * 0.38);

    // tail: a chain of tapering soft segments that follows the joints
    float dTail = 100.0;
    float dCalm = dHead;     // the same shape without the stirring, for an even glow
    float along = 0.0;
    float side = 0.0;        // signed distance across the tail, for the strands
    if (iTail > 0.5) {
        for (int i = 0; i < 5; i++) {
            float2 a = (iPts[i] - iCenter) / iR;
            float2 b = (iPts[i + 1] - iCenter) / iR;
            float2 pa = pw - a;
            float2 ba = b - a;
            float h = clamp(dot(pa, ba) / max(dot(ba, ba), 0.0001), 0.0, 1.0);
            float u = (float(i) + h) / 5.0;
            float rad = 0.62 * iSquash.x * (1.0 - pow(u, 1.8)) + 0.03;
            float ds = length(pa - ba * h) - rad;
            if (ds < dTail) { dTail = ds; along = u; side = (ba.x * pa.y - ba.y * pa.x) / max(length(ba), 0.001); }
            float2 ca = p - a;
            float hc = clamp(dot(ca, ba) / max(dot(ba, ba), 0.0001), 0.0, 1.0);
            dCalm = min(dCalm, length(ca - ba * hc) - 0.5 * (1.0 - (float(i) + hc) / 5.0));
        }
    }

    float d = smin(dHead, dTail, 0.32);
    float tailness = far * smoothstep(0.0, 0.25, along);

    // fine wisps tear at the edge, harder toward the tip
    float n = fbm(pw * 3.1 + flow * 1.6);
    d += n * (0.04 + iWisp * 0.08 + tailness * (0.10 + along * 0.45) * (0.7 + iWisp));

    float body = 1.0 - smoothstep(-0.09, 0.06, d);
    float thin = 1.0 - 0.93 * smoothstep(0.25, 1.0, along) * tailness;      // fades out toward the tip
    float veil = mix(1.0, 1.0 - 0.38 * smoothstep(-0.30, -0.02, d), tailness); // tail is see-through at its edges
    // strands: long streaks that run down the tail, so it reads as flowing hair-like smoke
    float streak = 1.0 - abs(gnoise(float2(side * 5.5 + along * 1.5, along * 2.2 - iTime * 0.45))) * 2.2;
    float strands = mix(1.0, 0.25 + 0.75 * clamp(streak, 0.0, 1.0), tailness * smoothstep(0.15, 0.6, along));
    float a = body * iAlpha * thin * veil * strands;

    // light: a bright heart set a little high in the head, colour at the rim and down the tail
    float2 hq = q - float2(0.0, -0.12);
    float heart = exp(-dot(hq, hq) * 3.2) * (1.0 - tailness);
    float rim = smoothstep(-0.22, 0.0, dHead) * (1.0 - tailness) * 0.35;
    float white = clamp(mix(0.50, 0.12, tailness) + heart * 0.75 * iGlow - rim, 0.0, 1.0);
    float3 col = mix(iColor, float3(1.0), white);
    col *= 1.0 - 0.08 * smoothstep(-0.4, 0.9, p.y) * (1.0 - tailness);          // a little weight underneath

    // halo: a tight bright ring plus a wide soft bloom
    float halo = (exp(-max(d, 0.0) * 7.0) * 0.30 * (1.0 - 0.55 * tailness) + exp(-max(dCalm, 0.0) * 1.8) * 0.13) * iGlow * (1.0 - a);

    // sparks: a few motes that twinkle and rise around the far end of the tail
    float2 sp = p * 3.2 + float2(0.0, iTime * 0.30);
    float2 cell = floor(sp);
    float rnd = fract(sin(dot(cell, float2(41.3, 289.1))) * 43758.5453);
    float2 sf = fract(sp) - 0.5 - grad(cell + float2(3.0, 7.0)) * 0.28;
    float twinkle = max(0.0, sin(iTime * 2.3 + rnd * 40.0));
    float spark = (1.0 - smoothstep(0.0, 0.07, length(sf))) * step(0.70, rnd) * twinkle
        * exp(-max(dTail, 0.0) * 2.2) * smoothstep(0.35, 0.8, along) * iGlow;

    float outA = clamp(a + halo + spark, 0.0, 1.0);
    float3 rgb = min(col * a + mix(iColor, float3(1.0), 0.25) * halo + float3(1.0, 0.95, 0.85) * spark, float3(outA));

    // dither away banding in the soft glow
    float dth = (fract(sin(dot(fragCoord, float2(12.9898, 78.233))) * 43758.5453) - 0.5) / 255.0;
    outA = clamp(outA + dth, 0.0, 1.0);
    rgb = clamp(rgb + float3(dth), float3(0.0), float3(outA));
    return half4(rgb, outA);
}
"""
    }
}
