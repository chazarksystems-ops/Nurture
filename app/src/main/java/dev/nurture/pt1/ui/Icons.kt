package dev.nurture.pt1.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** The small pictures on the main buttons, drawn as lines so the app needs no image files. */
class Icon(private val kind: Kind, color: Int) : Drawable() {
    enum class Kind { THINGS, TALK, SLEEP, WAKE, KIT }

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    private val path = Path()
    private val cut = Path()

    override fun draw(c: Canvas) {
        val b = bounds
        val s = minOf(b.width(), b.height()).toFloat()
        val ox = b.left + (b.width() - s) / 2f; val oy = b.top + (b.height() - s) / 2f
        fun x(v: Float) = ox + v * s
        fun y(v: Float) = oy + v * s
        line.strokeWidth = s * 0.075f
        when (kind) {
            Kind.THINGS -> {
                c.drawCircle(x(0.36f), y(0.62f), s * 0.24f, line)
                c.drawRoundRect(x(0.56f), y(0.14f), x(0.88f), y(0.46f), s * 0.07f, s * 0.07f, line)
            }
            Kind.TALK -> {
                path.reset()
                path.addRoundRect(x(0.12f), y(0.18f), x(0.88f), y(0.68f), s * 0.16f, s * 0.16f, Path.Direction.CW)
                path.moveTo(x(0.32f), y(0.68f)); path.lineTo(x(0.28f), y(0.88f)); path.lineTo(x(0.5f), y(0.68f))
                c.drawPath(path, line)
            }
            Kind.SLEEP -> {
                path.reset(); path.addCircle(x(0.5f), y(0.5f), s * 0.34f, Path.Direction.CW)
                cut.reset(); cut.addCircle(x(0.66f), y(0.38f), s * 0.3f, Path.Direction.CW)
                path.op(cut, Path.Op.DIFFERENCE)
                c.drawPath(path, fill)
            }
            Kind.WAKE -> {
                c.drawCircle(x(0.5f), y(0.5f), s * 0.17f, line)
                for (i in 0 until 8) {
                    val a = i * PI.toFloat() / 4f
                    c.drawLine(x(0.5f) + cos(a) * s * 0.29f, y(0.5f) + sin(a) * s * 0.29f, x(0.5f) + cos(a) * s * 0.4f, y(0.5f) + sin(a) * s * 0.4f, line)
                }
            }
            Kind.KIT -> {
                path.reset()
                path.moveTo(x(0.36f), y(0.14f)); path.lineTo(x(0.64f), y(0.14f))
                path.moveTo(x(0.42f), y(0.14f)); path.lineTo(x(0.42f), y(0.42f)); path.lineTo(x(0.2f), y(0.84f))
                path.lineTo(x(0.8f), y(0.84f)); path.lineTo(x(0.58f), y(0.42f)); path.lineTo(x(0.58f), y(0.14f))
                path.moveTo(x(0.31f), y(0.63f)); path.lineTo(x(0.69f), y(0.63f))
                c.drawPath(path, line)
            }
        }
    }

    override fun setAlpha(alpha: Int) { line.alpha = alpha; fill.alpha = alpha }
    override fun setColorFilter(filter: ColorFilter?) { line.colorFilter = filter; fill.colorFilter = filter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/**
 * The thing being made, as it will stand in the tank: the same outline and colours
 * the tank draws ([TankThings.trace]), so what is chosen is what lands.
 */
class ThingPreview(context: Context) : View(context) {
    var shape = 0
    var hue = 4
    var size = 1
    var glows = false
    var soft = false

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f }
    private val path = Path()

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val t = SystemClock.uptimeMillis() / 1000f
        val round = h * 0.14f
        paint.color = Color.rgb(15, 21, 19)
        c.drawRoundRect(0f, 0f, w, h, round, round, paint)
        val floor = h * 0.8f
        c.save()
        path.reset(); path.addRoundRect(0f, 0f, w, h, round, round, Path.Direction.CW)
        c.clipPath(path)
        paint.color = Color.rgb(38, 47, 43)
        c.drawRect(0f, floor, w, h, paint)
        val (rx, ry) = TankThings.halfSize(shape, h * (if (size == 0) 0.17f else 0.28f))
        val cx = w / 2f; val cy = floor - ry
        val color = TankThings.colorOf(hue)
        if (glows) {
            val glowR = max(rx, ry) * 2.6f
            paint.shader = RadialGradient(cx, cy, glowR, Color.argb(150, Color.red(color), Color.green(color), Color.blue(color)),
                Color.argb(0, Color.red(color), Color.green(color), Color.blue(color)), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, glowR, paint)
            paint.shader = null
        }
        val lit = if (glows) 1f else 0.85f
        fun dim(k: Float) = Color.rgb((Color.red(color) * k).toInt(), (Color.green(color) * k).toInt(), (Color.blue(color) * k).toInt())
        paint.color = dim(lit); edge.color = dim(lit * 0.6f)
        if (soft) { c.save(); c.rotate(sin(t * 1.3f) * 3.5f, cx, floor) }
        TankThings.trace(path, shape, soft, cx, cy, rx, ry, t)
        if (soft) paint.alpha = 215
        c.drawPath(path, paint); c.drawPath(path, edge)
        paint.alpha = 255
        if (shape == 0) {
            paint.color = Color.argb(60, 255, 255, 255)
            c.drawCircle(cx - rx * 0.35f, cy - ry * 0.35f, rx * 0.22f, paint)
        }
        if (soft) c.restore()
        c.restore()
        if (soft && isAttachedToWindow) postInvalidateDelayed(40)
    }
}
