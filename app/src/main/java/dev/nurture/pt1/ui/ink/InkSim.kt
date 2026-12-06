package dev.nurture.pt1.ui.ink

import android.opengl.GLES30
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The tank: a 2D stable-fluids solver on the GPU, ported from the user's Ink-Water
 * browser tank. Call everything on the GL thread.
 *
 * Coordinates: x, y in 0..1 with y pointing UP (GL texture space). Velocities are in
 * velocity-grid cells per second. Dye is three channels: light colour in the smoke
 * look, absorbance in the ink look.
 */
class InkSim private constructor() {

    /** [velocity grid, dye grid] along the long side, as in the browser tank. */
    enum class Detail(val sim: Int, val dye: Int) { LOW(192, 512), MEDIUM(256, 768), HIGH(384, 1024), ULTRA(512, 1536) }

    private class Target(val tex: Int, val fbo: Int, val w: Int, val h: Int)
    private class PingPong(var read: Target, var write: Target) { fun swap() { val t = read; read = write; write = t } }
    private class Level(val w: Int, val h: Int, val h2: Float, val p: PingPong, val rhs: Target, val res: Target)
    private class Prog(val id: Int) {
        private val cache = HashMap<String, Int>()
        fun u(name: String): Int = cache.getOrPut(name) { GLES30.glGetUniformLocation(id, name) }
    }

    var simW = 0; private set
    var simH = 0; private set
    var dyeW = 0; private set
    var dyeH = 0; private set
    var aspect = 1f; private set
    var detail = Detail.MEDIUM; private set
    /** Velocity grid size relative to the 256 baseline; forces scale with it. */
    val simScale get() = max(simW, simH) / 256f

    private lateinit var velocity: PingPong
    private lateinit var dye: PingPong
    private lateinit var curl: Target
    private lateinit var dyeTmpA: Target
    private lateinit var dyeTmpB: Target
    private lateinit var blurA: Target
    private lateinit var blurB: Target
    private val levels = ArrayList<Level>()
    private var mask: Target? = null
    private val maskTex get() = mask?.tex ?: 0
    private var floorY = 0f
    private var ready = false
    private var quad = 0
    private var vao = 0
    var stepCount = 0L; private set

    private lateinit var pSplat: Prog
    private lateinit var pBody: Prog
    private lateinit var pAdvect: Prog
    private lateinit var pAdvectVel: Prog
    private lateinit var pMac: Prog
    private lateinit var pCurl: Prog
    private lateinit var pForces: Prog
    private lateinit var pDiv: Prog
    private lateinit var pScale: Prog
    private lateinit var pPressure: Prog
    private lateinit var pResidual: Prog
    private lateinit var pAdd: Prog
    private lateinit var pGradient: Prog
    private lateinit var pBlur: Prog
    private lateinit var pDisplay: Prog
    private lateinit var pMask: Prog

    // ------------------------------------------------------------------ setup

    private fun build() {
        val vert = compile(GLES30.GL_VERTEX_SHADER, InkShaders.VERT)
        fun prog(src: String): Prog {
            val frag = compile(GLES30.GL_FRAGMENT_SHADER, src)
            val id = GLES30.glCreateProgram()
            GLES30.glAttachShader(id, vert)
            GLES30.glAttachShader(id, frag)
            GLES30.glBindAttribLocation(id, 0, "aPos")
            GLES30.glLinkProgram(id)
            val ok = IntArray(1)
            GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, ok, 0)
            if (ok[0] == 0) throw IllegalStateException("link: " + GLES30.glGetProgramInfoLog(id))
            GLES30.glDeleteShader(frag)
            return Prog(id)
        }
        pSplat = prog(InkShaders.SPLAT)
        pBody = prog(InkShaders.BODY)
        pAdvect = prog(InkShaders.ADVECT)
        pAdvectVel = prog(InkShaders.ADVECT_VELOCITY)
        pMac = prog(InkShaders.MACCORMACK)
        pCurl = prog(InkShaders.CURL)
        pForces = prog(InkShaders.FORCES)
        pDiv = prog(InkShaders.DIVERGENCE)
        pScale = prog(InkShaders.SCALE)
        pPressure = prog(InkShaders.PRESSURE)
        pResidual = prog(InkShaders.RESIDUAL)
        pAdd = prog(InkShaders.ADD)
        pGradient = prog(InkShaders.GRADIENT)
        pBlur = prog(InkShaders.BLUR)
        pDisplay = prog(InkShaders.DISPLAY)
        pMask = prog(InkShaders.MASK)
        GLES30.glDeleteShader(vert)

        val ids = IntArray(1)
        GLES30.glGenVertexArrays(1, ids, 0); vao = ids[0]
        GLES30.glBindVertexArray(vao)
        GLES30.glGenBuffers(1, ids, 0); quad = ids[0]
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quad)
        val verts = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
        val buf = ByteBuffer.allocateDirect(verts.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(verts)
        buf.position(0)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, verts.size * 4, buf, GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, 0)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
    }

    private fun compile(type: Int, src: String): Int {
        val s = GLES30.glCreateShader(type)
        GLES30.glShaderSource(s, src)
        GLES30.glCompileShader(s)
        val ok = IntArray(1)
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) throw IllegalStateException("compile: " + GLES30.glGetShaderInfoLog(s))
        return s
    }

    private fun target(w: Int, h: Int, linear: Boolean = true, bytes: Boolean = false): Target {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val tex = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
        val f = if (linear) GLES30.GL_LINEAR else GLES30.GL_NEAREST
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, f)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, f)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        if (bytes) GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, w, h, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
        else GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA16F, w, h, 0, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, null)
        GLES30.glGenFramebuffers(1, ids, 0)
        val fbo = ids[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, tex, 0)
        if (GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            throw IllegalStateException("half-float render target is not supported")
        }
        GLES30.glViewport(0, 0, w, h)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        return Target(tex, fbo, w, h)
    }

    private fun pingPong(w: Int, h: Int, linear: Boolean = true) = PingPong(target(w, h, linear), target(w, h, linear))

    private fun destroy(t: Target) {
        GLES30.glDeleteTextures(1, intArrayOf(t.tex), 0)
        GLES30.glDeleteFramebuffers(1, intArrayOf(t.fbo), 0)
    }

    private fun gridSize(longSide: Int, aspect: Float, multiple: Int): Pair<Int, Int> {
        fun snap(v: Float) = max(multiple, (v / multiple).roundToInt() * multiple)
        return if (aspect >= 1f) longSide to snap(longSide / aspect) else snap(longSide * aspect) to longSide
    }

    /**
     * (Re)build every grid for a view of [viewW] x [viewH] pixels at [newDetail].
     * [floor] is the floor line as a 0..1 height from the bottom: everything below is solid.
     */
    fun resize(viewW: Int, viewH: Int, newDetail: Detail, floor: Float) {
        if (ready) release()
        detail = newDetail
        aspect = viewW.toFloat() / max(1, viewH)
        gridSize(detail.sim, aspect, 16).let { simW = it.first; simH = it.second }
        gridSize(detail.dye, aspect, 1).let { dyeW = it.first; dyeH = it.second }
        velocity = pingPong(simW, simH)
        dye = pingPong(dyeW, dyeH)
        curl = target(simW, simH, linear = false)
        blurA = target((dyeW + 3) / 4, (dyeH + 3) / 4)
        blurB = target(blurA.w, blurA.h)
        dyeTmpA = target(dyeW, dyeH)
        dyeTmpB = target(dyeW, dyeH)
        levels.clear()
        var w = simW; var h = simH; var h2 = 1f
        while (true) {
            levels += Level(w, h, h2, pingPong(w, h), target(w, h), target(w, h))
            if (w % 2 != 0 || h % 2 != 0 || min(w, h) / 2 < 6) break
            w /= 2; h /= 2; h2 *= 4f
        }
        mask = target(simW * 2, simH * 2, linear = true, bytes = true)
        solidCount = 0
        setSolids(floor, emptyArray())
        stepCount = 0
        ready = true
    }

    private val shapes = FloatArray(32)
    private val kinds = FloatArray(32)
    private var solidCount = 0
    private var solidsSet: Array<InkInput.Solid>? = null

    /**
     * Redraw the solids: the floor band ([floor], a 0..1 height from the bottom) and the
     * things standing in the water (at most 8). Cheap: one pass at twice the water grid.
     */
    fun setSolids(floor: Float, things: Array<InkInput.Solid>) {
        floorY = floor.coerceIn(0f, 0.9f)
        solidsSet = things
        solidCount = minOf(8, things.size)
        for (i in 0 until solidCount) {
            val t = things[i]
            shapes[i * 4] = t.x; shapes[i * 4 + 1] = t.y; shapes[i * 4 + 2] = t.rx; shapes[i * 4 + 3] = t.ry
            kinds[i * 4] = t.shape.toFloat(); kinds[i * 4 + 1] = if (t.soft) 1f else 0f; kinds[i * 4 + 2] = t.angle; kinds[i * 4 + 3] = 0f
        }
        val m = mask ?: return
        val p = pMask
        use(p, m.w, m.h)
        GLES30.glUniform1f(p.u("floorY"), floorY)
        GLES30.glUniform1f(p.u("aspect"), aspect)
        GLES30.glUniform1i(p.u("count"), solidCount)
        GLES30.glUniform4fv(p.u("shapes[0]"), 8, shapes, 0)
        GLES30.glUniform4fv(p.u("kinds[0]"), 8, kinds, 0)
        draw(m)
    }

    /** The things last given to [setSolids], to tell whether they changed. */
    val solids get() = solidsSet

    val floor get() = floorY

    fun release() {
        if (!ready) return
        listOf(velocity.read, velocity.write, dye.read, dye.write, curl, dyeTmpA, dyeTmpB, blurA, blurB).forEach(::destroy)
        mask?.let(::destroy); mask = null
        for (l in levels) listOf(l.p.read, l.p.write, l.rhs, l.res).forEach(::destroy)
        levels.clear()
        ready = false
    }

    // ------------------------------------------------------------------ helpers

    private fun use(p: Prog, w: Int, h: Int) {
        GLES30.glUseProgram(p.id)
        GLES30.glUniform2f(p.u("texel"), 1f / w, 1f / h)
    }

    private fun bind(p: Prog, name: String, unit: Int, tex: Int) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
        GLES30.glUniform1i(p.u(name), unit)
    }

    private fun draw(t: Target?, screenW: Int = 0, screenH: Int = 0) {
        if (t != null) {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, t.fbo)
            GLES30.glViewport(0, 0, t.w, t.h)
        } else {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            GLES30.glViewport(0, 0, screenW, screenH)
        }
        GLES30.glBindVertexArray(vao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun clear(t: Target) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, t.fbo)
        GLES30.glViewport(0, 0, t.w, t.h)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
    }

    private fun splatInto(buf: PingPong, x: Float, y: Float, a: Float, b: Float, c: Float, radius: Float, cap: Float) {
        val p = pSplat
        use(p, buf.read.w, buf.read.h)
        bind(p, "uTarget", 0, buf.read.tex)
        bind(p, "uMask", 1, maskTex)
        GLES30.glUniform1f(p.u("aspect"), aspect)
        GLES30.glUniform2f(p.u("point"), x, y)
        GLES30.glUniform3f(p.u("value"), a, b, c)
        GLES30.glUniform1f(p.u("radius"), radius)
        GLES30.glUniform1f(p.u("cap"), cap)
        draw(buf.write)
        buf.swap()
    }

    /**
     * Add a push and/or some dye at (x, y). [radius] is the blob's spread in units of
     * the tank's height, squared (exp(-d^2 / radius)), as in the browser tank.
     */
    fun splat(x: Float, y: Float, velX: Float, velY: Float, r: Float, g: Float, b: Float, radius: Float, pushWidth: Float = 4f) {
        if (!ready) return
        if (velX != 0f || velY != 0f) splatInto(velocity, x, y, velX, velY, 0f, radius * pushWidth, 1500f)
        if (r != 0f || g != 0f || b != 0f) splatInto(dye, x, y, r, g, b, radius, 8f)
    }

    /** The creature's form for one step; see [InkShaders.BODY]. */
    class Form {
        var x = 0.5f; var y = 0.5f; var r = 0.1f
        var headRx = 0.08f; var headUp = 0.08f; var headDown = 0.08f
        val joints = FloatArray(12)
        var red = 1f; var green = 1f; var blue = 1f
        /** Share of the missing ink restored, and share removed from the face gaps, this step (0..1). */
        var fill = 0.1f; var gap = 0.3f
        val eyes = FloatArray(4); var eyeRx = 0f; var eyeRy = 0f
        val mouth = FloatArray(4)
        var time = 0f; var wisp = 0.3f
        /** Loose ink fades beyond [reach] body sizes from the form, by [far] (0..1) per step. */
        var reach = 1f; var far = 0.05f
    }

    /** Draw the ink toward the creature's form. */
    fun body(f: Form) {
        if (!ready) return
        val p = pBody
        use(p, dye.read.w, dye.read.h)
        bind(p, "uTarget", 0, dye.read.tex)
        bind(p, "uMask", 1, maskTex)
        GLES30.glUniform1f(p.u("aspect"), aspect)
        GLES30.glUniform2f(p.u("head"), f.x, f.y)
        GLES30.glUniform3f(p.u("headR"), f.headRx, f.headUp, f.headDown)
        GLES30.glUniform2fv(p.u("pts[0]"), 6, f.joints, 0)
        GLES30.glUniform1f(p.u("r"), f.r)
        GLES30.glUniform3f(p.u("color"), f.red, f.green, f.blue)
        GLES30.glUniform1f(p.u("k"), f.fill)
        GLES30.glUniform1f(p.u("kGap"), f.gap)
        GLES30.glUniform4f(p.u("eyes"), f.eyes[0], f.eyes[1], f.eyes[2], f.eyes[3])
        GLES30.glUniform2f(p.u("eyeR"), f.eyeRx, f.eyeRy)
        GLES30.glUniform4f(p.u("mouth"), f.mouth[0], f.mouth[1], f.mouth[2], f.mouth[3])
        GLES30.glUniform1f(p.u("time"), f.time)
        GLES30.glUniform1f(p.u("wisp"), f.wisp)
        GLES30.glUniform1f(p.u("reach"), f.reach)
        GLES30.glUniform1f(p.u("kFar"), f.far)
        draw(dye.write)
        dye.swap()
    }

    fun clearAll() {
        if (!ready) return
        listOf(velocity.read, velocity.write, dye.read, dye.write, levels[0].p.read, levels[0].p.write).forEach(::clear)
    }

    // ------------------------------------------------------------------ the step

    /** How the water behaves this step. All of these are set by the creature's state. */
    class Params {
        var curl = 5f              // vorticity confinement: small-scale swirl
        var sink = 45f             // > 0 dye sinks, < 0 it rises
        var unevenness = 0.35f
        var damping = 0.25f        // velocity loss per second
        var fade = 0.1f            // dye loss per second
        var spread = 0.25f         // molecular diffusion, browser tank units
        var sharp = true           // MacCormack ink advection
        var pressureCycles = 2
        /** Which way is down (0..1 view units, y up). */
        var downX = 0f
        var downY = -1f
        /** How much soft things slow the water, per step. */
        var softDrag = 0.12f
    }

    private fun diffusionRate(t: Target, dt: Float, spread: Float): Float {
        val res = max(t.w, t.h) / 1024f
        return min(spread * res * res, 0.2f / kotlin.math.abs(dt))
    }

    private fun advectPass(src: Int, t: Target, dt: Float, decay: Float, diffusion: Float) {
        val p = pAdvect
        use(p, t.w, t.h)
        bind(p, "uVelocity", 0, velocity.read.tex)
        bind(p, "uSource", 1, src)
        bind(p, "uMask", 2, maskTex)
        GLES30.glUniform2f(p.u("simTexel"), 1f / simW, 1f / simH)
        GLES30.glUniform2f(p.u("srcTexel"), 1f / t.w, 1f / t.h)
        GLES30.glUniform1f(p.u("dt"), dt)
        GLES30.glUniform1f(p.u("decay"), decay)
        GLES30.glUniform1f(p.u("diffusion"), diffusion)
        draw(t)
    }

    private fun advectDye(dt: Float, decay: Float, prm: Params) {
        if (!prm.sharp) {
            advectPass(dye.read.tex, dye.write, dt, decay, diffusionRate(dye.write, dt, prm.spread))
            dye.swap()
            return
        }
        advectPass(dye.read.tex, dyeTmpA, dt, 0f, 0f)     // forward
        advectPass(dyeTmpA.tex, dyeTmpB, -dt, 0f, 0f)     // and back again
        val p = pMac
        use(p, dye.read.w, dye.read.h)
        bind(p, "uVelocity", 0, velocity.read.tex)
        bind(p, "uSource", 1, dye.read.tex)
        bind(p, "uHat", 2, dyeTmpA.tex)
        bind(p, "uBack", 3, dyeTmpB.tex)
        bind(p, "uMask", 4, maskTex)
        GLES30.glUniform2f(p.u("simTexel"), 1f / simW, 1f / simH)
        GLES30.glUniform2f(p.u("srcTexel"), 1f / dye.read.w, 1f / dye.read.h)
        GLES30.glUniform1f(p.u("dt"), dt)
        GLES30.glUniform1f(p.u("decay"), decay)
        GLES30.glUniform1f(p.u("diffusion"), diffusionRate(dye.write, dt, prm.spread))
        draw(dye.write)
        dye.swap()
    }

    private fun smooth(l: Level, passes: Int, omega: Float) {
        val p = pPressure
        use(p, l.w, l.h)
        bind(p, "uDivergence", 1, l.rhs.tex)
        bind(p, "uMask", 2, maskTex)
        GLES30.glUniform1f(p.u("h2"), l.h2)
        GLES30.glUniform1f(p.u("omega"), omega)
        repeat(passes) {
            bind(p, "uPressure", 0, l.p.read.tex)
            draw(l.p.write); l.p.swap()
        }
    }

    private fun vCycle(i: Int) {
        val l = levels[i]
        if (i == levels.size - 1) { smooth(l, 12, 0.8f); return }
        smooth(l, 2, 0.8f)
        var p = pResidual
        use(p, l.w, l.h)
        bind(p, "uPressure", 0, l.p.read.tex)
        bind(p, "uDivergence", 1, l.rhs.tex)
        bind(p, "uMask", 2, maskTex)
        GLES30.glUniform1f(p.u("h2"), l.h2)
        draw(l.res)
        val c = levels[i + 1]
        p = pScale
        use(p, c.w, c.h)                     // restrict: each coarse cell averages four fine cells
        bind(p, "uSource", 0, l.res.tex)
        GLES30.glUniform1f(p.u("amount"), 1f)
        draw(c.rhs)
        clear(c.p.read)
        vCycle(i + 1)
        p = pAdd
        use(p, l.w, l.h)                     // bring the coarse correction back up
        bind(p, "uA", 0, l.p.read.tex)
        bind(p, "uB", 1, c.p.read.tex)
        draw(l.p.write); l.p.swap()
        smooth(l, 2, 0.8f)
    }

    fun step(dt: Float, prm: Params) {
        if (!ready) return
        stepCount++
        var p = pCurl
        use(p, simW, simH)
        bind(p, "uVelocity", 0, velocity.read.tex)
        draw(curl)

        p = pForces
        use(p, simW, simH)
        bind(p, "uVelocity", 0, velocity.read.tex)
        bind(p, "uCurl", 1, curl.tex)
        bind(p, "uDye", 2, dye.read.tex)
        GLES30.glUniform1f(p.u("curlStrength"), prm.curl)
        GLES30.glUniform1f(p.u("sink"), prm.sink * simScale)
        GLES30.glUniform1f(p.u("dt"), dt)
        GLES30.glUniform1f(p.u("aspect"), aspect)
        GLES30.glUniform1f(p.u("time"), (stepCount % 100_000L) * dt)
        GLES30.glUniform1f(p.u("unevenness"), prm.unevenness)
        GLES30.glUniform2f(p.u("down"), prm.downX, prm.downY)
        draw(velocity.write); velocity.swap()

        p = pAdvectVel
        use(p, simW, simH)
        bind(p, "uVelocity", 0, velocity.read.tex)
        GLES30.glUniform2f(p.u("simTexel"), 1f / simW, 1f / simH)
        GLES30.glUniform1f(p.u("dt"), dt)
        draw(velocity.write); velocity.swap()

        val pressure = levels[0].p
        val divergence = levels[0].rhs
        p = pDiv
        use(p, simW, simH)
        bind(p, "uVelocity", 0, velocity.read.tex)
        bind(p, "uMask", 1, maskTex)
        draw(divergence)

        p = pScale                            // warm start from the last pressure
        use(p, simW, simH)
        bind(p, "uSource", 0, pressure.read.tex)
        GLES30.glUniform1f(p.u("amount"), 0.8f)
        draw(pressure.write); pressure.swap()

        if (levels.size > 1) repeat(prm.pressureCycles) { vCycle(0) } else smooth(levels[0], 30, 1f)

        p = pGradient
        use(p, simW, simH)
        bind(p, "uPressure", 0, pressure.read.tex)
        bind(p, "uVelocity", 1, velocity.read.tex)
        bind(p, "uMask", 2, maskTex)
        GLES30.glUniform1f(p.u("damping"), exp(-prm.damping * dt))
        GLES30.glUniform1f(p.u("softDrag"), prm.softDrag)
        draw(velocity.write); velocity.swap()

        advectDye(dt, prm.fade, prm)
    }

    /**
     * Draw the tank to the screen. [look] 0 = smoke (light on dark), 1 = ink (absorbance
     * on pale water). [bg] is the tank's back colour, 0..1 RGB.
     */
    fun render(screenW: Int, screenH: Int, look: Int, bgR: Float, bgG: Float, bgB: Float, density: Float, shade: Float,
               lights: FloatArray = NO_LIGHTS, lightColors: FloatArray = NO_LIGHTS, lightCount: Int = 0) {
        if (!ready) return
        var p: Prog
        if (shade > 0f) {
            p = pScale
            use(p, blurA.w, blurA.h)
            bind(p, "uSource", 0, dye.read.tex)
            GLES30.glUniform1f(p.u("amount"), 1f)
            draw(blurA)
            p = pBlur
            use(p, blurA.w, blurA.h)
            repeat(2) {
                bind(p, "uSource", 0, blurA.tex)
                GLES30.glUniform2f(p.u("dir"), 1f / blurA.w, 0f)
                draw(blurB)
                bind(p, "uSource", 0, blurB.tex)
                GLES30.glUniform2f(p.u("dir"), 0f, 1f / blurA.h)
                draw(blurA)
            }
        }
        p = pDisplay
        use(p, screenW, screenH)
        bind(p, "uDye", 0, dye.read.tex)
        bind(p, "uMask", 1, maskTex)
        bind(p, "uBlur", 2, blurA.tex)
        GLES30.glUniform2f(p.u("dyeTexel"), 1f / dyeW, 1f / dyeH)
        GLES30.glUniform2f(p.u("blurTexel"), 1f / blurA.w, 1f / blurA.h)
        GLES30.glUniform1f(p.u("density"), density)
        GLES30.glUniform1f(p.u("shade"), shade)
        GLES30.glUniform1f(p.u("look"), look.toFloat())
        GLES30.glUniform3f(p.u("bg"), bgR, bgG, bgB)
        GLES30.glUniform1f(p.u("aspect"), aspect)
        GLES30.glUniform1i(p.u("lightCount"), minOf(4, lightCount))
        GLES30.glUniform4fv(p.u("lights[0]"), 4, lights, 0)
        GLES30.glUniform3fv(p.u("lightColors[0]"), 4, lightColors, 0)
        draw(null, screenW, screenH)
    }

    companion object {
        private val NO_LIGHTS = FloatArray(16)

        /**
         * Builds the solver, or returns null with the reason logged if this phone cannot
         * run it (no half-float render targets, or a shader the driver refuses).
         * Needs a current OpenGL ES 3.0 context.
         */
        fun createOrNull(): InkSim? = try {
            val ext = GLES30.glGetString(GLES30.GL_EXTENSIONS) ?: ""
            val version = GLES30.glGetString(GLES30.GL_VERSION) ?: ""
            // Rendering into half floats is core in ES 3.2; on 3.0/3.1 it needs the extension.
            val canRenderHalf = "OpenGL ES 3.2" in version || "GL_EXT_color_buffer_half_float" in ext || "GL_EXT_color_buffer_float" in ext
            if (!canRenderHalf) throw IllegalStateException("no half-float render targets ($version)")
            InkSim().also { it.build() }
        } catch (e: Throwable) {
            Log.w("InkSim", "fluid unavailable, keeping the shader ghost", e)
            null
        }
    }
}
