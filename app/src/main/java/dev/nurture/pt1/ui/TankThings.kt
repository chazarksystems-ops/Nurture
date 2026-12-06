package dev.nurture.pt1.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import dev.nurture.pt1.Settings
import dev.nurture.pt1.life.FloorItem
import dev.nurture.pt1.ui.ink.InkInput
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/**
 * The things on the floor as real objects in the tank: each has a body (size and shape
 * from its properties), stands in the water so the water and the creature's ink flow
 * around it, can glow, and rolls or slides when the phone is tipped. Where each one
 * rests is kept between visits. This is the world, not the mind: nothing here is
 * logged as learning. Contacts are reported, and the creature decides what they mean.
 *
 * Positions are view pixels; [step] runs once a frame on the UI thread.
 */
class TankThings(context: Context) {

    class Thing(val item: FloorItem) {
        val shape = item.props.firstOrNull { it.startsWith("shape:") }?.substringAfter(':')?.toIntOrNull() ?: -1
        val size = item.props.firstOrNull { it.startsWith("size:") }?.substringAfter(':')?.toIntOrNull() ?: -1
        val hue = item.props.firstOrNull { it.startsWith("hue:") }?.substringAfter(':')?.toIntOrNull() ?: -1
        val glows = "glow:1" in item.props
        val soft = "soft:1" in item.props
        var x = Float.NaN
        var vx = 0f
        var angle = 0f
        /** A wobble after something brushes it, decaying. */
        var shiver = 0f
        var rx = 0f
        var ry = 0f
        var cy = 0f
        /** How far a finger has lifted it off the floor, in pixels. It sinks back when let go. */
        var lift = 0f
        /** A finger is carrying it. */
        var held = false
        val color: Int = colorOf(hue)
        val canRoll get() = shape == 0 || shape == -1
    }

    private val prefs = context.getSharedPreferences("tank", Context.MODE_PRIVATE)
    private val things = LinkedHashMap<String, Thing>()
    private var savedAtMs = 0L
    private var moved = false
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f }
    private val path = Path()

    val all: Collection<Thing> get() = things.values

    fun find(hash: String): Thing? = things[hash]

    /** A finger put it down somewhere new: where it rests is saved again. */
    fun letGo(th: Thing) { th.held = false; th.vx = 0f; moved = true; savedAtMs = 0L }

    companion object {
        /** The room the tank has for things: more than this are not shown. */
        const val ROOM = 6

        fun colorOf(hue: Int): Int = when (hue) {
            0 -> Color.rgb(214, 84, 74); 1 -> Color.rgb(226, 146, 66); 2 -> Color.rgb(226, 204, 88)
            3 -> Color.rgb(98, 178, 104); 4 -> Color.rgb(84, 136, 214); 5 -> Color.rgb(156, 104, 206)
            else -> Color.rgb(150, 156, 150)
        }

        /** Half width and half height of a thing of [shape] whose plain radius is [base]. */
        fun halfSize(shape: Int, base: Float): Pair<Float, Float> = when (shape) {
            2 -> base * 1.45f to base * 0.42f      // flat: a slab
            1 -> base to base                      // spiky: a star
            0 -> base to base                      // round: a ball
            else -> base * 1.1f to base * 0.75f    // nothing set: a pebble
        }

        /** The outline of a thing into [path]. The maker's preview draws with this too, so it shows what will land. */
        fun trace(path: Path, shape: Int, soft: Boolean, x: Float, cy: Float, rx: Float, ry: Float, t: Float) {
            path.reset()
            when (shape) {
                1 -> {
                    val n = 14
                    for (i in 0..n) {
                        val a = i * 2f * PI.toFloat() / n
                        val rr = if (i % 2 == 0) 1f else 0.55f
                        val px = x + cos(a) * rx * rr; val py = cy + sin(a) * ry * rr
                        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                    path.close()
                }
                2 -> path.addRoundRect(x - rx, cy - ry, x + rx, cy + ry, ry * 0.8f, ry * 0.8f, Path.Direction.CW)
                else -> {
                    val n = 32
                    for (i in 0..n) {
                        val a = i * 2f * PI.toFloat() / n
                        val wave = if (soft) 1f + 0.06f * sin(a * 5f + t * 2f) else 1f
                        val px = x + cos(a) * rx * wave; val py = cy + sin(a) * ry * wave
                        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                    path.close()
                }
            }
        }
    }

    /** Keep the set of things in step with the floor (at most [ROOM], as the floor shows). */
    fun sync(floor: List<FloorItem>) {
        val want = floor.take(ROOM)
        val keep = want.map { it.hash }.toSet()
        things.keys.retainAll(keep)
        for (item in want) if (item.hash !in things) things[item.hash] = Thing(item).also {
            val saved = prefs.getFloat(item.hash, Float.NaN)
            if (!saved.isNaN()) it.x = saved   // a share of the width until the first layout
        }
    }

    /**
     * One frame: sizes from the creature's size [r], positions on the floor at [floorTop],
     * rolling with the tilt [downX] (a share of gravity, + = right edge lower).
     */
    fun step(w: Float, floorTop: Float, r: Float, downX: Float, dt: Float, nowMs: Long) {
        if (w <= 0f) return
        var slot = 0
        for (t in things.values) {
            val k = when (t.size) { 0 -> Settings.TANK_THING_SMALL; 1 -> Settings.TANK_THING_BIG; else -> Settings.TANK_THING_PLAIN }
            val base = r * k
            val (hx, hy) = halfSize(t.shape, base)
            t.rx = hx; t.ry = hy
            if (!t.held && t.lift > 0f) t.lift = max(0f, t.lift - (t.lift * 9f + 240f) * dt)   // it sinks back to the floor
            t.cy = floorTop - t.ry - t.lift
            if (t.x.isNaN()) t.x = (0.12f + 0.76f * ((slot * 0.37f + 0.18f) % 1f)) * w
            else if (t.x <= 1f) t.x *= w     // a saved share of the width
            slot++
        }

        val tilt = if (abs(downX) < Settings.TANK_TILT_DEADZONE) 0f else downX - Settings.TANK_TILT_DEADZONE * Math.signum(downX)
        val g = Settings.TANK_ROLL * floorTop
        for (t in things.values) {
            if (t.held) { t.vx = 0f; continue }
            when {
                t.canRoll -> { t.vx += tilt * g * dt; t.vx *= max(0f, 1f - 0.7f * dt) }
                t.shape == 2 -> { if (abs(tilt) > 0.25f) t.vx += tilt * g * 0.35f * dt; t.vx *= max(0f, 1f - 3f * dt) }
                else -> { if (abs(tilt) > 0.5f) t.vx += tilt * g * 0.2f * dt; t.vx *= max(0f, 1f - 6f * dt) }   // spiky digs in
            }
            t.x += t.vx * dt
            if (t.canRoll) t.angle -= t.vx * dt / max(1f, t.rx)
            if (t.x < t.rx) { t.x = t.rx; t.vx = -t.vx * 0.3f }
            if (t.x > w - t.rx) { t.x = w - t.rx; t.vx = -t.vx * 0.3f }
            t.shiver *= max(0f, 1f - 4f * dt)
            if (abs(t.vx) > 2f) moved = true
        }
        // things do not pass through each other
        val list = things.values.sortedBy { it.x }
        for (i in 1 until list.size) {
            val a = list[i - 1]; val b = list[i]
            val gap = (b.x - b.rx) - (a.x + a.rx)
            if (gap < 0f && a.lift < 1f && b.lift < 1f) {
                a.x += gap / 2; b.x -= gap / 2
                val v = (a.vx + b.vx) / 2; a.vx = v; b.vx = v
            }
        }
        if (moved && nowMs - savedAtMs > 5000) {
            savedAtMs = nowMs; moved = false
            prefs.edit().apply { for (t in things.values) putFloat(t.item.hash, t.x / w) }.apply()
        }
    }

    /** Whether any part of the creature (head at [cx], [cy] of radius [r], and its tail joints) touches [t]. */
    fun touches(t: Thing, cx: Float, cy: Float, r: Float, tailX: FloatArray, tailY: FloatArray): Boolean {
        val reach = max(t.rx, t.ry)
        if (hypot(cx - t.x, (cy - t.cy) * 1.2f) < r * 0.7f + reach) return true
        for (i in 2 until tailX.size) if (hypot(tailX[i] - t.x, tailY[i] - t.cy) < reach + r * 0.12f) return true
        return false
    }

    /** The things for the tank as solids, 0..1 with y up, sizes in view heights. */
    fun solids(w: Float, h: Float): Array<InkInput.Solid> = things.values.map { t ->
        val glow = if (t.glows) t.color else 0
        InkInput.Solid(
            t.x / w, 1f - t.cy / h, t.rx / h, t.ry / h,
            if (t.shape < 0) 0 else t.shape, t.soft, if (t.canRoll) t.angle else 0f,
            if (t.glows) Color.red(glow) / 255f else 0f, if (t.glows) Color.green(glow) / 255f else 0f, if (t.glows) Color.blue(glow) / 255f else 0f,
        )
    }.toTypedArray()

    /** Draw every thing standing on the floor. [light] dims them with the room (0..1). */
    fun draw(c: Canvas, light: Float, t: Float, lookingAt: String?) {
        for (th in things.values) {
            val wob = sin(t * 23f) * th.shiver
            val sway = if (th.soft) sin(t * 1.3f + th.x * 0.01f) * 0.06f else 0f
            if (th.glows) {
                val glowR = max(th.rx, th.ry) * 2.6f
                paint.shader = RadialGradient(th.x, th.cy, glowR,
                    Color.argb((150 * (1.15f - light * 0.6f)).toInt().coerceIn(40, 170), Color.red(th.color), Color.green(th.color), Color.blue(th.color)),
                    Color.argb(0, Color.red(th.color), Color.green(th.color), Color.blue(th.color)), Shader.TileMode.CLAMP)
                c.drawCircle(th.x, th.cy, glowR, paint)
                paint.shader = null
            }
            val lit = if (th.glows) 1f else (0.45f + 0.55f * light)
            paint.color = scale(th.color, lit)
            edge.color = if (th.item.hash == lookingAt) Color.argb(200, 255, 255, 255) else scale(th.color, lit * 0.6f)
            c.save()
            c.rotate(((if (th.canRoll) th.angle else 0f) + wob + sway) * 180f / PI.toFloat(), th.x, th.cy + (if (th.canRoll) 0f else th.ry))
            trace(path, th.shape, th.soft, th.x, th.cy, th.rx, th.ry, t)
            if (th.soft) paint.alpha = 215
            c.drawPath(path, paint)
            c.drawPath(path, edge)
            paint.alpha = 255
            // a highlight so a round thing reads as a ball and shows its roll
            if (th.canRoll && th.shape == 0) {
                paint.color = Color.argb((70 * lit).toInt(), 255, 255, 255)
                c.drawCircle(th.x - th.rx * 0.35f, th.cy - th.ry * 0.35f, th.rx * 0.22f, paint)
            }
            c.restore()
        }
    }

    /** Something brushed it: it shivers. */
    fun nudge(th: Thing, push: Float) { th.shiver = 0.12f; th.vx += push }

    private fun scale(color: Int, k: Float): Int = Color.rgb(
        (Color.red(color) * k).toInt().coerceIn(0, 255), (Color.green(color) * k).toInt().coerceIn(0, 255), (Color.blue(color) * k).toInt().coerceIn(0, 255))
}
