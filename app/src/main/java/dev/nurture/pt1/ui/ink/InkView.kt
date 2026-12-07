package dev.nurture.pt1.ui.ink

import android.content.Context
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import dev.nurture.pt1.Settings
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The tank behind the terrarium: an OpenGL ES 3.0 surface that runs [InkSim] and
 * forms the whole creature out of the fluid in it. The terrarium view draws on top of it with a
 * see-through background.
 *
 * Renders at most 60 frames a second awake and 30 asleep, with fixed simulation steps
 * (1/120 s awake, 1/60 s asleep) so the water behaves the same at any frame rate.
 * If the phone cannot run it, [onUnavailable] is called on the main thread and the
 * terrarium goes back to drawing its own background and the shader tail.
 */
class InkView(context: Context, val input: InkInput) : GLSurfaceView(context) {
    var onUnavailable: (() -> Unit)? = null

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8, 8, 8, 8, 0, 0)
        preserveEGLContextOnPause = true
        setRenderer(TankRenderer())
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    private inner class TankRenderer : Renderer {
        private var sim: InkSim? = null
        private var failed = false
        private var viewW = 1
        private var viewH = 1
        private val prm = InkSim.Params()
        private val form = InkSim.Form()
        private val events = ArrayList<InkInput.Splat>()
        private var lastNs = 0L
        private var backlog = 0f
        private var simTime = 0f
        private var frames = 0
        private var busyNs = 0L
        private var statFromNs = 0L

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            if (failed) return
            sim?.release()   // the context may be new; the old objects are gone with it
            sim = InkSim.createOrNull()
            if (sim == null) {
                failed = true
                input.statStatus = "unavailable on this phone"
                Handler(Looper.getMainLooper()).post { onUnavailable?.invoke() }
            } else input.statStatus = "running"
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            viewW = max(1, width); viewH = max(1, height)
            sim?.resize(viewW, viewH, detailFor(input.body?.nights ?: 0), input.floor)
            lastNs = 0L
        }

        override fun onDrawFrame(gl: GL10?) {
            val s = sim
            if (s == null) {
                GLES30.glClearColor(input.bgR, input.bgG, input.bgB, 1f)
                GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
                return
            }
            val body = input.body
            val asleep = body?.asleep == true

            // Hold the frame rate down: there is no need to draw slow water 120 times a second.
            val now = SystemClock.elapsedRealtimeNanos()
            val minFrameNs = 1_000_000_000L / (if (asleep) Settings.INK_FPS_ASLEEP else Settings.INK_FPS_AWAKE)
            if (lastNs != 0L && now - lastNs < minFrameNs) {
                val waitMs = (minFrameNs - (now - lastNs)) / 1_000_000L
                if (waitMs > 0) try { Thread.sleep(waitMs) } catch (_: InterruptedException) {}
            }
            val start = SystemClock.elapsedRealtimeNanos()
            val elapsed = if (lastNs == 0L) 0f else min(1f / 15f, (start - lastNs) / 1e9f)
            lastNs = start

            // Growth: the grid gets finer as it ages (a reset of the tank, so only on change).
            val want = detailFor(body?.nights ?: 0)
            if (want != s.detail) s.resize(viewW, viewH, want, input.floor)
            val things = input.solids
            if (kotlin.math.abs(input.floor - s.floor) > 0.002f || things !== s.solids) s.setSolids(input.floor, things)
            prm.downX = input.downX; prm.downY = input.downY
            prm.softDrag = Settings.TANK_SOFT_DRAG
            if (input.clearRequested) { input.clearRequested = false; s.clearAll() }

            val step = if (asleep) 1f / 60f else 1f / 120f
            backlog += elapsed
            var n = 0
            input.drain(events)
            while (backlog >= step * 0.999f && n < 2) {
                if (n == 0) { for (e in events) applySplat(s, e); events.clear() }
                if (body != null) pour(s, body, step)
                warmth(s, things, step)
                s.step(step, prm)
                simTime += step
                backlog -= step
                n++
            }
            if (backlog > step) backlog = 0f
            // On a frame with no step the touches and puffs are kept for the next one, not lost.
            if (events.size > 256) events.clear()

            // the ink look is dark ink in pale water; the smoke look glows in the dark tank
            // (paper follows the room light and dusk, through the back colour the terrarium sets)
            val paper = (input.bgR + input.bgG + input.bgB) / (3f * (30f / 255f))
            val pale = (0.25f + 0.75f * paper).coerceIn(0.25f, 1f)
            val nLights = lightsFor(things)
            if (input.look == 1) s.render(viewW, viewH, 1, 0.93f * pale, 0.95f * pale, 0.97f * pale, Settings.INK_INK_DENSITY, Settings.INK_SHADE, lights, lightColors, nLights)
            else s.render(viewW, viewH, 0, input.bgR, input.bgG, input.bgB,
                if (input.look == 0) Settings.INK_SMOKE_DENSITY else Settings.INK_INK_DENSITY, Settings.INK_SHADE, lights, lightColors, nLights)

            // statistics for the Kit
            busyNs += SystemClock.elapsedRealtimeNanos() - start
            frames++
            if (statFromNs == 0L) statFromNs = start
            val span = start - statFromNs
            if (span > 2_000_000_000L) {
                input.statFps = frames * 1e9f / span
                input.statFrameMs = busyNs / 1e6f / frames
                input.statDetail = "${s.detail.name.lowercase()} (${s.simW}x${s.simH} water, ${s.dyeW}x${s.dyeH} smoke)"
                frames = 0; busyNs = 0L; statFromNs = start
            }
        }

        private val lights = FloatArray(16)
        private val lightColors = FloatArray(12)

        /** The glowing things, brightest first, as light pools for the display (at most 4). */
        private fun lightsFor(things: Array<InkInput.Solid>): Int {
            var n = 0
            for (t in things) {
                if (n == 4) break
                if (t.glowR + t.glowG + t.glowB <= 0f) continue
                val size = maxOf(t.rx, t.ry)
                lights[n * 4] = t.x; lights[n * 4 + 1] = t.y
                lights[n * 4 + 2] = size * Settings.TANK_GLOW_REACH
                // a glow shows more in a dark room: the light the tank gets from the room is in the back colour
                lights[n * 4 + 3] = 0.35f + 0.5f * (1f - ((input.bgR + input.bgG + input.bgB) / (3f * (30f / 255f))).coerceIn(0f, 1f))
                lightColors[n * 3] = t.glowR; lightColors[n * 3 + 1] = t.glowG; lightColors[n * 3 + 2] = t.glowB
                n++
            }
            return n
        }

        /** Water warmed by a glowing thing rises off it in a slow column, as above a lamp. */
        private fun warmth(s: InkSim, things: Array<InkInput.Solid>, dt: Float) {
            for (t in things) {
                if (t.glowR + t.glowG + t.glowB <= 0f) continue
                val top = t.y + t.ry * 1.25f
                val rise = Settings.TANK_GLOW_RISE * s.simScale * min(1f, dt * 30f) * 4f
                s.splat(t.x, top, -input.downX * rise, -input.downY * rise, 0f, 0f, 0f, (t.rx * 0.8f) * (t.rx * 0.8f), pushWidth = 1f)
            }
        }

        private fun detailFor(nights: Int): InkSim.Detail {
            var d = InkSim.Detail.LOW
            for ((i, at) in Settings.INK_DETAIL_AT_NIGHTS.withIndex()) if (nights >= at) d = InkSim.Detail.entries[i]
            return if (d.ordinal > input.maxDetail.ordinal) input.maxDetail else d
        }

        private fun applySplat(s: InkSim, e: InkInput.Splat) {
            val (r, g, b) = dyeFor(e.r, e.g, e.b, 1f)
            s.splat(e.x, e.y, e.vx * s.simW, e.vy * s.simH, r, g, b, e.radius * e.radius)
        }

        /** Light colour for the smoke look, absorbance for the ink look (as the browser tank does). */
        private fun dyeFor(r: Float, g: Float, b: Float, amount: Float): Triple<Float, Float, Float> {
            if (r == 0f && g == 0f && b == 0f) return Triple(0f, 0f, 0f)
            if (input.look == 0) return Triple(r * amount, g * amount, b * amount)
            val ar = -ln(max(r, 0.04f)); val ag = -ln(max(g, 0.04f)); val ab = -ln(max(b, 0.04f))
            val top = max(ar, max(ag, ab))
            if (top < 0.08f) return Triple(0.6f * amount, 0.6f * amount, 0.6f * amount)   // white: grey ink
            val k = 1.6f / top * amount
            return Triple(ar * k, ag * k, ab * k)
        }

        /**
         * One step of the creature living in the water: its drives set how the water
         * behaves, it stirs the water as it moves, and the ink is drawn toward its form,
         * so the whole creature is made of the fluid. All the numbers are starting guesses (Settings) to tune by eye.
         */
        private fun pour(s: InkSim, b: InkInput.Body, dt: Float) {
            val grow = min(1f, b.nights / 14f)
            if (b.asleep) {
                prm.curl = 1.5f; prm.sink = Settings.INK_SINK_ASLEEP; prm.fade = 0.06f; prm.damping = 1.2f
            } else {
                prm.curl = 2.5f + 7f * b.stress + 2f * b.curiosity + 2f * grow
                prm.sink = Settings.INK_SINK_CALM * (1f - b.stress) + Settings.INK_SINK_STRESSED * b.stress
                prm.fade = Settings.INK_FADE + 0.45f * b.lonely + 0.25f * (1f - b.energy)
                prm.damping = 0.35f
            }
            prm.unevenness = 0.25f + 0.3f * b.stress

            // its body pushes the water as it moves
            val stir = Settings.INK_STIR
            if (hypot(b.vx, b.vy) > 0.002f) {
                s.splat(b.x, b.y, b.vx * s.simW * stir, b.vy * s.simH * stir, 0f, 0f, 0f, (b.r * 0.9f) * (b.r * 0.9f), pushWidth = 1f)
            }

            // the creature itself: the ink is drawn toward its form, gaps left for the face
            val (r, g, bl) = dyeFor(0.35f + 0.65f * b.red, 0.35f + 0.65f * b.green, 0.35f + 0.65f * b.blue,
                Settings.INK_BODY * (if (b.asleep) 0.6f else 0.65f + 0.35f * b.energy) * (1f - 0.3f * b.lonely) * (0.3f + 0.7f * b.formed))
            form.x = b.x; form.y = b.y; form.r = b.r
            form.headRx = b.headRx; form.headUp = b.headUp; form.headDown = b.headDown
            System.arraycopy(b.joints, 0, form.joints, 0, 12)
            form.red = r; form.green = g; form.blue = bl
            // a new creature is a loose cloud until it is met, then the ink gathers into its form
            form.fill = 1f - exp(-Settings.INK_FORM_RATE * (0.03f + 0.97f * b.formed * b.formed) * dt)
            form.gap = 1f - exp(-60f * ((b.formed - 0.6f) * 2.5f).coerceIn(0f, 1f) * dt)
            System.arraycopy(b.eyes, 0, form.eyes, 0, 4); form.eyeRx = b.eyeRx; form.eyeRy = b.eyeRy
            System.arraycopy(b.mouth, 0, form.mouth, 0, 4)
            form.time = simTime % 1000f
            form.wisp = (0.25f + 0.6f * b.stress + b.wisp + 0.5f * (1f - b.formed)).coerceIn(0f, 1f)
            form.reach = Settings.INK_REACH * (1f + 0.6f * b.stress) * (1f + 2f * (1f - b.formed))
            form.far = 1f - exp(-Settings.INK_FAR_FADE * dt)
            s.body(form)

            // a slow current down through the body and along the tail keeps the ink streaming
            val j = b.joints
            val aspect = s.aspect
            for (k in 0 until 3) {
                val x0 = j[k * 2]; val y0 = j[k * 2 + 1]
                val x1 = j[k * 2 + 2]; val y1 = j[k * 2 + 3]
                var dx = (x1 - x0) * aspect; var dy = y1 - y0
                val len = max(1e-4f, hypot(dx, dy))
                dx /= len; dy /= len
                val sway = sin(simTime * (4.5f + k) + k * 2.1f) * (0.25f + 0.5f * b.stress)
                val px = dx - dy * sway; val py = dy + dx * sway
                val push = (if (b.asleep) 1f else 1.5f + 3f * b.energy) * Settings.INK_PUSH * s.simScale * min(1f, dt * 30f) * (1f - 0.3f * k)
                val rad = b.r * (0.28f + 0.1f * k)
                s.splat(x0, y0, px * push, py * push, 0f, 0f, 0f, rad * rad)
            }
        }
    }
}
