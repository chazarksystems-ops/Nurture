package dev.nurture.pt1.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Build
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import dev.nurture.pt1.Settings
import dev.nurture.pt1.body.Expression
import dev.nurture.pt1.body.Senses
import dev.nurture.pt1.life.Bubble
import dev.nurture.pt1.life.Drives
import dev.nurture.pt1.life.EntryKind
import dev.nurture.pt1.life.FloorItem
import dev.nurture.pt1.life.UiState
import dev.nurture.pt1.ui.ink.InkInput
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * The terrarium. The placeholder creature does most of the talking with its
 * body: it wanders, breathes, blinks, looks at things, hops, droops, flinches
 * and changes colour with its drives. Thoughts are small, float up and fade.
 *
 * Tap a thought to pat it, press and hold to poke it, tap the creature to touch it.
 * On Android 13+ the body is a small glowing ghost drawn by a shader ([GhostBody]);
 * older phones get the plain blob. The full ghost is a separate PC build.
 *
 * With the ink tank on ([ink] set), an [dev.nurture.pt1.ui.ink.InkView] sits behind this
 * view: this view then draws no background and no body at all. The whole creature, head,
 * tail and face, is formed from the fluid in the tank (its eyes are gaps in the ink).
 * Dragging a finger through the water stirs it, and the creature with it.
 *
 * The tank is a place ([TankThings]): things dropped in stand on the floor as solid
 * objects the water flows around, glowing ones light the water, round ones roll when
 * the phone is tipped, and the tank's light follows the room's and dims at bedtime.
 * When the creature's body or tail brushes a thing, [onBumped] says so.
 */
class TerrariumView(context: Context) : View(context) {
    var onPat: ((Bubble) -> Unit)? = null
    var onPoke: ((Bubble) -> Unit)? = null
    var onTouched: (() -> Unit)? = null
    /** A long press on the creature itself: a second kind of touch. */
    var onHeld: (() -> Unit)? = null
    /** Double-tap a thought: "why?". */
    var onWhy: ((Bubble) -> Unit)? = null
    /** Tap a thing on the floor: the naming game. */
    var onItemTapped: ((FloorItem) -> Unit)? = null
    /** Press and hold a thing: what to do with it. */
    var onItemHeld: ((FloorItem) -> Unit)? = null
    /** A thing was dragged up out of the water and let go. */
    var onItemTakenOut: ((FloorItem) -> Unit)? = null

    /** The creature's body or tail brushed against a thing (at most every few seconds per thing). */
    var onBumped: ((FloorItem) -> Unit)? = null
    /** Any touch on the glass before the creature has met the user: it gathers itself together. */
    var onFirstTouch: (() -> Unit)? = null
    /** A finger stirred the water: [fast] for a hard flick, else a slow swirl. At most about once a second. */
    var onStir: ((fast: Boolean) -> Unit)? = null
    private var stirPath = 0f
    private var stirPeak = 0f
    private var stirSentMs = 0L
    /** Where and when a finger last swirled the water, so a creature that likes swirls can drift to it. */
    private var stirX = 0f
    private var stirAtMs = 0L

    /** The ink tank behind this view, or null to draw the plain background and shader tail. */
    var ink: InkInput? = null
    /** The phone's light and tilt, which the tank follows. */
    var senses: Senses? = null

    private val things = TankThings(context)
    private var lastFrameMs = 0L
    /** 0..1: how much of the room's light the tank has (it follows slowly). -1 until the first frame. */
    private var ambient = -1f
    /** 0 day .. 1 night: a slow dusk after bedtime and dawn after waking. */
    private var dusk = -1f
    /** Where its wandering is centred; it drifts toward things it likes and away from ones it fears. */
    private var homeX = Float.NaN
    private val contactMs = HashMap<String, Long>()
    private val touching = HashSet<String>()
    private var lastDownX = 0f
    private var lastDownY = -1f
    // A finger carrying a thing: along the floor to move it, up out of the water to take it out.
    private var grabbed: TankThings.Thing? = null
    private var carrying = false
    private var grabX = 0f
    private var grabY = 0f
    private var floorTopPx = 0f
    private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    private val outPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f; pathEffect = android.graphics.DashPathEffect(floatArrayOf(18f, 14f), 0f) }
    private val outText = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 36f; textAlign = Paint.Align.CENTER }

    private var state = UiState()
    private var drives = Drives()

    private var emote: Expression? = null
    private var emoteStartMs = 0L
    private var touchX = 0f
    private var touchY = 0f
    private var touchMs = 0L

    // Where things were drawn last frame, for taps and for the eyes.
    private val bubbleRects = mutableListOf<Pair<RectF, Bubble>>()
    private val floorX = HashMap<String, Float>()
    private val floorRects = mutableListOf<Pair<RectF, FloorItem>>()
    private var bodyX = 0f
    private var bodyY = 0f
    private var bodyR = 1f

    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 0, 0, 0) }
    private val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(30, 30, 40); strokeCap = Paint.Cap.ROUND }
    private val mouthPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(30, 30, 40); style = Paint.Style.STROKE; strokeWidth = 5f; strokeCap = Paint.Cap.ROUND }
    private val bubblePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val floorPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(220, 225, 255) }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(30, 30, 40); textSize = 46f }
    private val glyphPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 72f; textAlign = Paint.Align.CENTER; isFakeBoldText = true }
    private val smallText = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(200, 210, 200); textSize = 30f }
    private val heardText = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(170, 200, 175); textSize = 34f; textSkewX = -0.2f; textAlign = Paint.Align.RIGHT }
    private val path = Path()

    // The ghost body, if this phone can run it, and the numbers that shape it.
    private val ghost: GhostBody? = if (Build.VERSION.SDK_INT >= 33) GhostBody.createOrNull() else null
    private val look: GhostBody.Look? = if (ghost != null && Build.VERSION.SDK_INT >= 33) GhostBody.Look() else null
    private val bornMs = SystemClock.uptimeMillis()
    private val creaturePrefs = context.getSharedPreferences("creature", Context.MODE_PRIVATE)
    private var nights = creaturePrefs.getInt("nights", 0)
    // The tail is a little rope of six joints: each remembers where it was (Verlet), so it
    // trails behind movement, swings, and settles on its own.
    private val tailX = FloatArray(6); private val tailY = FloatArray(6)
    private val tailPx = FloatArray(6); private val tailPy = FloatArray(6)
    private var tailReady = false
    private val glintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(215, 255, 255, 255) }
    private var hover = -1f
    /** How formed it is, 0 a faint cloud to 1 its whole body. A new creature gathers itself after the first touch. */
    private var formed = -1f
    private var lastBodyX = Float.NaN
    private var lastBodyY = 0f
    private var lastBodyMs = 0L
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var lastTouchMs = 0L
    private val hsv = FloatArray(3)

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            if (bubbleAt(e.x, e.y) != null) return true   // thoughts wait to see if it is a double tap
            val item = floorRects.firstOrNull { it.first.contains(e.x, e.y) }?.second
            if (item != null) {
                onItemTapped?.invoke(item)
            } else if (hypot(e.x - bodyX, e.y - bodyY) < bodyR * 1.4f) {
                touchX = e.x; touchY = e.y; touchMs = SystemClock.uptimeMillis()
                onTouched?.invoke()
            }
            return true
        }

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            bubbleAt(e.x, e.y)?.let { onPat?.invoke(it) }
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            bubbleAt(e.x, e.y)?.let { onWhy?.invoke(it) }
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            val bubble = bubbleAt(e.x, e.y)
            val item = floorRects.firstOrNull { it.first.contains(e.x, e.y) }?.second
            if (bubble != null) onPoke?.invoke(bubble)
            else if (item != null) { grabbed = null; onItemHeld?.invoke(item) }
            else if (hypot(e.x - bodyX, e.y - bodyY) < bodyR * 1.4f) {
                touchX = e.x; touchY = e.y; touchMs = SystemClock.uptimeMillis()
                onHeld?.invoke()
            }
        }
    })

    fun render(newState: UiState, newDrives: Drives) {
        if (state.asleep && !newState.asleep) nights = creaturePrefs.getInt("nights", 0)   // it may have grown overnight
        if (formed < 0f) formed = if (newState.met) 1f else 0f
        state = newState
        drives = newDrives.copy()
        things.sync(newState.floor)
        invalidate()
    }

    /** Play a body movement. */
    fun express(e: Expression) {
        emote = e
        emoteStartMs = SystemClock.uptimeMillis()
        ink?.let { burst(it, e) }
        invalidate()
    }

    /** Some movements also move the water: a flinch puffs, joy swirls, a yawn sighs out a cloud. */
    private fun burst(ink: InkInput, e: Expression) {
        if (width == 0 || height == 0 || bodyR <= 1f) return
        val w = width.toFloat(); val h = height.toFloat()
        val x = bodyX / w; val y = 1f - bodyY / h
        val r = bodyR / h
        val rgb = bodyPaint.color
        val cr = Color.red(rgb) / 255f; val cg = Color.green(rgb) / 255f; val cb = Color.blue(rgb) / 255f
        fun ring(n: Int, speed: Float, tangential: Float, dye: Float, at: Float) {
            for (i in 0 until n) {
                val a = 2f * PI.toFloat() * i / n
                val ox = cos(a); val oy = sin(a)
                val vx = ox * speed - oy * tangential
                val vy = oy * speed + ox * tangential
                ink.push(InkInput.Splat(x + ox * r * at * h / w, y + oy * r * at, vx * h / w, vy, cr * dye, cg * dye, cb * dye, r * 0.35f))
            }
        }
        when (e) {
            Expression.STARTLE, Expression.FLINCH -> ring(8, 0.9f, 0f, 0.25f, 1.1f)
            Expression.HAPPY, Expression.EXCITED -> ring(6, 0.1f, 0.8f, 0.2f, 1.2f)
            Expression.SQUISH -> { ring(2, 0.7f, 0f, 0.15f, 1.0f) }
            Expression.YAWN -> ink.push(InkInput.Splat(x, y + r * 0.9f, 0f, 0.15f, cr * 0.6f, cg * 0.6f, cb * 0.6f, r * 0.6f))
            // gentle and broad: a hard, narrow push squeezed the ink into thin straight streaks over the head
            Expression.PERK, Expression.CURIOUS -> ink.push(InkInput.Splat(x, y + r, 0f, 0.15f, 0f, 0f, 0f, r * 1.2f))
            else -> {}
        }
    }

    private fun bubbleAt(x: Float, y: Float): Bubble? =
        bubbleRects.firstOrNull { (r, _) -> x > r.left - 24 && x < r.right + 24 && y > r.top - 24 && y < r.bottom + 24 }?.second

    @Suppress("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!state.met && event.actionMasked == MotionEvent.ACTION_DOWN) onFirstTouch?.invoke()
        if (carry(event)) return true
        ink?.let { stir(it, event) }
        return gestures.onTouchEvent(event)
    }

    /** How high a carried thing must be let go to leave the tank. */
    private fun outLine() = floorTopPx - height * 0.36f

    /**
     * A finger that goes down on a thing and moves picks it up. Let go low and it
     * stays where it was put; let go above the line and it is taken out.
     */
    private fun carry(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                carrying = false; grabX = e.x; grabY = e.y
                grabbed = if (bubbleAt(e.x, e.y) != null) null
                else floorRects.firstOrNull { it.first.contains(e.x, e.y) }?.let { things.find(it.second.hash) }
            }
            MotionEvent.ACTION_MOVE -> {
                val th = grabbed ?: return false
                if (!carrying && hypot(e.x - grabX, e.y - grabY) > slop) {
                    carrying = true
                    th.held = true
                    // the tap and long-press watcher lets go of this touch
                    val cancel = MotionEvent.obtain(e)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    gestures.onTouchEvent(cancel)
                    cancel.recycle()
                }
                if (carrying) {
                    th.x = e.x.coerceIn(th.rx, (width - th.rx).coerceAtLeast(th.rx))
                    th.lift = (floorTopPx - th.ry - e.y).coerceAtLeast(0f)
                    invalidate()
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val th = grabbed
                grabbed = null
                if (carrying && th != null) {
                    carrying = false
                    things.letGo(th)
                    if (e.actionMasked == MotionEvent.ACTION_UP && e.y < outLine()) onItemTakenOut?.invoke(th.item)
                    invalidate()
                    return true
                }
            }
        }
        return false
    }

    /** While a thing is carried: the line it must cross to leave the tank. */
    private fun drawOutLine(c: Canvas, w: Float) {
        val th = grabbed ?: return
        if (!carrying) return
        val y = outLine()
        val over = th.cy < y
        outPaint.color = if (over) Color.argb(230, 255, 180, 168) else Color.argb(120, 219, 231, 227)
        outText.color = outPaint.color
        c.drawLine(24f, y, w - 24f, y, outPaint)
        c.drawText(if (over) "let go to take it out" else "lift above the line to take it out", w / 2f, y - 22f, outText)
    }

    /** A finger dragged through the water pushes it, and leaves a faint warm trace of its own. */
    private fun stir(ink: InkInput, e: MotionEvent) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { lastTouchX = e.x; lastTouchY = e.y; lastTouchMs = e.eventTime; stirPath = 0f; stirPeak = 0f }
            MotionEvent.ACTION_MOVE -> {
                val dt = ((e.eventTime - lastTouchMs) / 1000f).coerceAtLeast(0.008f)
                val dx = e.x - lastTouchX; val dy = e.y - lastTouchY
                if (hypot(dx, dy) < 2f) return
                // The creature feels the stir: a slow swirl or a hard flick, about once a second.
                stirPath += hypot(dx, dy) / h
                stirPeak = maxOf(stirPeak, hypot(dx, dy) / h / dt)
                stirX = e.x; stirAtMs = SystemClock.uptimeMillis()
                if (stirPath > 0.15f && e.eventTime - stirSentMs > 1000) {
                    onStir?.invoke(stirPeak > Settings.STIR_FLICK_SPEED)
                    stirSentMs = e.eventTime; stirPath = 0f; stirPeak = 0f
                }
                val steps = (hypot(dx, dy) / (h * 0.01f)).toInt().coerceIn(1, 8)
                for (i in 1..steps) {
                    val t = i.toFloat() / steps
                    val px = lastTouchX + dx * t; val py = lastTouchY + dy * t
                    ink.push(InkInput.Splat(px / w, 1f - py / h, dx / w / dt * 0.5f / steps, -dy / h / dt * 0.5f / steps,
                        0.05f, 0.042f, 0.03f, 0.022f))
                }
                lastTouchX = e.x; lastTouchY = e.y; lastTouchMs = e.eventTime
            }
        }
    }

    // ------------------------------------------------------------------ drawing

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val now = SystemClock.uptimeMillis()
        val t = now / 1000f
        val asleep = state.asleep

        val dt = if (lastFrameMs == 0L) 0f else ((now - lastFrameMs) / 1000f).coerceIn(0f, 0.1f)
        lastFrameMs = now

        // Light: the tank follows the room's light slowly, and dims through a dusk after bedtime.
        val room = senses?.lux?.let { lux -> if (lux < 0f) 0.8f else ((kotlin.math.log10(lux + 1f) - 0.3f) / 2.4f).coerceIn(0f, 1f) } ?: 0.8f
        ambient = if (ambient < 0f) room else ambient + (room - ambient) * (dt / Settings.TANK_LIGHT_SECONDS).coerceAtMost(1f)
        val night = if (asleep) 1f else 0f
        dusk = if (dusk < 0f) night else dusk + (night - dusk) * (dt / Settings.TANK_DUSK_SECONDS * 4f).coerceAtMost(1f)
        val light = (0.45f + 0.55f * ambient) * (1f - 0.45f * dusk)
        val back = mix(Color.rgb(24, 32, 30), Color.rgb(12, 14, 26), dusk, light)
        val floorTop = h * 0.82f
        floorTopPx = floorTop
        val r = minOf(w, h) * 0.15f
        val down = senses
        val downX = down?.downX ?: 0f
        val downY = down?.downY ?: -1f
        things.step(w, floorTop, r, downX, dt, now)
        val tank = ink
        if (tank == null) canvas.drawColor(back)
        else {
            // the tank behind draws the water; this view stays see-through above the floor
            tank.bgR = Color.red(back) / 255f; tank.bgG = Color.green(back) / 255f; tank.bgB = Color.blue(back) / 255f
            tank.floor = 1f - floorTop / h
            tank.solids = things.solids(w, h)
            // ink sinks whichever way is down, but never upward (the tank has a floor)
            val dx = if (abs(downX) < Settings.TANK_TILT_DEADZONE) 0f else downX
            val dy = minOf(downY, -0.3f)
            val len = hypot(dx, dy).coerceAtLeast(1e-3f)
            tank.downX = dx / len; tank.downY = dy / len
            slosh(tank, downX - lastDownX, downY - lastDownY)
        }
        lastDownX = downX; lastDownY = downY
        floorPaint.color = mix(Color.rgb(48, 58, 52), Color.rgb(28, 32, 44), dusk, light)
        canvas.drawRect(0f, floorTop, w, h, floorPaint)
        things.draw(canvas, light, t, state.lookingAt)
        drawFloor(canvas, floorTop, w)

        // It gathers itself over ARRIVAL_SECONDS once met; it grows a little at night 5 (BODY_STEPS).
        if (state.met && formed < 1f) formed = (formed.coerceAtLeast(0f) + dt / Settings.ARRIVAL_SECONDS).coerceAtMost(1f)
        val ease = formed.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
        val grown = if (nights >= 5) 1.08f else 1f
        val rBody = r * grown * (0.45f + 0.55f * ease)
        drawCreature(canvas, w, floorTop, rBody, now, t)
        if (!asleep && formed >= 1f) feelContacts(rBody, now)
        if (formed < 1f) postInvalidateOnAnimation()
        drawHeard(canvas, w, floorTop)
        drawBubbles(canvas, w)
        drawOutLine(canvas, w)

        // About 30 frames a second awake, 8 asleep: easy on the battery.
        // One timer only: every extra redraw (a new state, a movement) used to start another
        // repeating timer, so the view crept up to the screen's full rate and the tail sped up.
        removeCallbacks(nextFrame)
        if (isAttachedToWindow) postDelayed(nextFrame, if (asleep) 120L else 33L)
    }

    private val nextFrame = Runnable { invalidate() }

    /** Day colour [a] toward night colour [b] by [k], then dimmed by [light]. */
    private fun mix(a: Int, b: Int, k: Float, light: Float): Int {
        fun ch(x: Int, y: Int) = ((x + (y - x) * k) * light).toInt().coerceIn(0, 255)
        return Color.rgb(ch(Color.red(a), Color.red(b)), ch(Color.green(a), Color.green(b)), ch(Color.blue(a), Color.blue(b)))
    }

    /** Tipping the phone sloshes the water: a wave runs the way the tank now slopes. */
    private fun slosh(tank: InkInput, ddx: Float, ddy: Float) {
        if (abs(ddx) + abs(ddy) < 0.004f) return
        val k = Settings.TANK_SLOSH * 6f
        for (i in 0 until 4) {
            val y = 0.3f + 0.15f * i
            tank.push(InkInput.Splat(0.5f, y, ddx * k, ddy * k * 0.5f, 0f, 0f, 0f, 0.35f))
        }
    }

    /**
     * When its body or tail comes against a thing, the thing shivers and the creature is
     * told. Once per contact, and not again for that thing for a little while.
     */
    private fun feelContacts(r: Float, now: Long) {
        for (th in things.all) {
            val on = things.touches(th, bodyX, bodyY, r, tailX, tailY)
            if (on && th.item.hash !in touching) {
                touching += th.item.hash
                val last = contactMs[th.item.hash] ?: 0L
                if (now - last > Settings.TANK_CONTACT_SECONDS * 1000L) {
                    contactMs[th.item.hash] = now
                    things.nudge(th, if (th.x > bodyX) 30f else -30f)
                    onBumped?.invoke(th.item)
                }
            } else if (!on) touching -= th.item.hash
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(nextFrame)
        super.onDetachedFromWindow()
    }

    private fun drawCreature(c: Canvas, w: Float, floorTop: Float, r: Float, now: Long, t: Float) {
        val asleep = state.asleep
        val thinking = state.mind == "thinking"
        val energy = (drives.energy / 100.0).toFloat()
        val stress = (drives.stress / 100.0).toFloat()
        val curiosity = (drives.curiosity / 100.0).toFloat()
        val lonely = (drives.social / 100.0).toFloat()

        // --- the current movement: p runs 0..1 through it, env is a soft in-and-out
        var on = emote
        var p = 1f
        if (on != null) {
            val duration = when (on) {
                Expression.YAWN, Expression.DROOP -> 1700f
                Expression.LOOK, Expression.HAPPY, Expression.CURIOUS -> 1300f
                else -> 800f
            }
            p = (now - emoteStartMs) / duration
            if (p >= 1f) { p = 1f; emote = null; on = null }
        }
        val env = if (on != null) sin(PI.toFloat() * p) else 0f

        var dx = 0f; var dy = 0f; var sx = 1f; var sy = 1f; var tilt = 0f
        var eyeW = 1f; var eyeH = 1f; var lookX = 0f; var lookY = 0f
        var mouth = 0   // 0 none, 1 smile, 2 open, 3 frown
        when (on) {
            Expression.PERK -> { sy += 0.12f * env; dy -= 0.12f * r * env; eyeW += 0.5f * env; eyeH += 0.5f * env }
            Expression.STARTLE -> { dx += sin(p * 40f) * 0.1f * r * (1 - p); sy += 0.2f * env; sx -= 0.1f * env; eyeW += 0.8f * env; eyeH += 0.8f * env; mouth = 2 }
            Expression.SQUISH -> { sy -= 0.25f * env; sx += 0.2f * env; eyeH -= 0.5f * env }
            Expression.BLIP -> { dy -= 0.1f * r * env }
            Expression.CURIOUS -> { tilt = 14f * env; eyeW += 0.2f * env; eyeH += 0.2f * env; lookY = -0.4f * env }
            Expression.EXCITED -> { dy -= abs(sin(2 * PI.toFloat() * p)) * 0.5f * r; sy += 0.08f * env; mouth = 1 }
            Expression.DROOP -> { sy -= 0.15f * env; sx += 0.08f * env; lookY = 0.8f * env; mouth = 3 }
            Expression.HAPPY -> { tilt = sin(p * 6 * PI.toFloat()) * 10f * (1 - p); dy -= 0.15f * r * env; mouth = 1; eyeH -= 0.4f * env }
            Expression.FLINCH -> { sx -= 0.2f * env; dx -= 0.2f * r * env; eyeH -= 0.7f * env; tilt = -8f * env }
            Expression.YAWN -> { sy += 0.15f * env; eyeH -= 0.8f * env; mouth = 2 }
            Expression.LOOK -> { lookX = sin(2 * PI.toFloat() * p); dx += lookX * 0.06f * r }
            null -> {}
        }

        // --- resting life: wander, breathe, sag, tremble
        val wander = if (asleep) 0f else sin(t * 0.11f) * w * 0.14f * (0.3f + energy * 0.7f) + sin(t * 0.37f) * w * 0.03f
        val breath = sin(t * (if (asleep) 0.9f else if (thinking) 4.5f else 1.6f)) * (if (asleep) 0.05f else 0.035f)
        sy += breath; sx -= breath * 0.6f
        if (asleep) { sy -= 0.22f; sx += 0.15f }
        if (energy < 0.3f && !asleep) { sy -= 0.08f; eyeH -= 0.35f }           // tired: sags, heavy lids
        if (stress > 0.5f && !asleep) dx += sin(t * 31f) * r * 0.02f * stress  // tense: trembles

        // It drifts toward a thing it likes that it is looking at, and keeps clear of things it fears.
        var home = w / 2
        val target = state.lookingAt?.let { floorX[it] }
        val liking = state.lookingAt?.let { state.feelings[it] } ?: 0.0
        if (target != null && liking > Settings.ZERO_FEELING_SHOWS) home = target
        // It has come to enjoy swirls: it drifts toward the finger making them.
        if (state.likesSwirl && now - stirAtMs < 1500) home = stirX
        for (th in things.all) {
            val f = state.feelings[th.item.hash] ?: 0.0
            if (f < -Settings.ZERO_FEELING_SHOWS && abs(home - th.x) < r * 2.2f) home = th.x + (if (home >= th.x) 1f else -1f) * r * 2.2f
        }
        home = home.coerceIn(r, w - r)
        homeX = if (homeX.isNaN()) home else homeX + (home - homeX) * 0.01f
        val cx = homeX + wander * (if (target != null && liking > Settings.ZERO_FEELING_SHOWS) 0.4f else 1f) + dx
        // The ghost floats: higher the longer its tail, low and curled up when asleep.
        val ghostOn = ghost != null && look != null && c.isHardwareAccelerated
        val tail = (1.8f + (if (nights >= 1) 0.3f else 0f) + nights * 0.1f).coerceAtMost(3.4f) * (if (asleep) 0.45f else 1f)   // grows every full night, most after the first
        val hoverTarget = if (!ghostOn) 1.05f else if (asleep) 0.95f else 1.0f + tail * 0.5f + sin(t * 0.8f) * 0.05f
        hover = if (hover < 0f) hoverTarget else hover + (hoverTarget - hover) * 0.08f
        val baseY = floorTop - r * hover
        val cy = baseY + dy + r * (1f - sy)   // a squash keeps its bottom on the floor
        bodyX = cx; bodyY = cy; bodyR = r

        // --- where the eyes go when no movement is steering them
        if (on == null && !asleep) {
            val item = (state.lookingAt ?: state.glanceAt)?.let { floorX[it] }
            when {
                now - touchMs < 1200 -> { lookX = ((touchX - cx) / r).coerceIn(-1f, 1f); lookY = ((touchY - cy) / r).coerceIn(-1f, 1f) }
                state.facingYou -> { lookX = 0f; lookY = -0.15f }      // it faces you, out of the glass
                item != null -> { lookX = ((item - cx) / (w * 0.3f)).coerceIn(-1f, 1f); lookY = 0.9f }
                thinking -> { lookX = sin(t * 2f) * 0.4f; lookY = -0.8f }
                else -> { lookX = sin(t * 0.5f) * 0.3f * curiosity; lookY = lonely * 0.3f }
            }
        }

        // --- colour: energy is brightness, loneliness cools it, stress reddens it
        val baseHue = if (ghostOn) 222f else 265f        // the ghost is blue-white, the blob lilac
        val redden = if (ghostOn) 125f else 80f
        hsv[0] = (baseHue - lonely * 45f + stress * redden + (if (thinking) sin(t * 3f) * 8f else 0f) + 360f) % 360f
        // From night 2 a tint of the colour it likes best comes into its body (BODY_STEPS).
        val liked = state.likedHue?.substringAfter(':')?.toIntOrNull()?.let { LIKED_HUES.getOrNull(it) }
        if (nights >= 2 && liked != null) {
            val d = ((liked - hsv[0] + 540f) % 360f) - 180f
            hsv[0] = (hsv[0] + d * 0.35f + 360f) % 360f
        }
        hsv[1] = (0.12f + curiosity * 0.22f + stress * 0.2f + (if (nights >= 2 && liked != null) 0.12f else 0f)).coerceIn(0f, 1f)
        hsv[2] = if (asleep) 0.42f else (0.55f + energy * 0.45f).coerceIn(0f, 1f)
        bodyPaint.color = Color.HSVToColor(hsv)

        // the shadow shrinks as it leaves the ground
        val lift = (-dy / r).coerceIn(0f, 1f)
        val shadowHalf = r * (0.9f - lift * 0.4f) * (if (ghostOn) 0.75f else 1f)
        if (ghostOn) shadowPaint.alpha = 40
        c.drawOval(cx - shadowHalf, floorTop - r * 0.08f, cx + shadowHalf, floorTop + r * 0.1f, shadowPaint)

        val wobble = 0.04f + stress * 0.12f
        val reach = 1f + curiosity * 0.18f     // curious: stretches upward
        val inkOn = ink != null
        if (inkOn || ghostOn) swingTail(cx, cy + r * 0.45f * sy, tail * r / 5f, r, t, (0.25f + stress * 0.6f).coerceIn(0f, 1f), floorTop, asleep)
        if (ghostOn && !inkOn && Build.VERSION.SDK_INT >= 33) {
            val lk = look!!
            lk.color = bodyPaint.color
            lk.sx = sx; lk.sy = sy; lk.reach = reach
            lk.wisp = (0.25f + stress * 0.6f + (if (thinking) 0.15f else 0f) + (if (nights >= 6) 0.12f else 0f)).coerceIn(0f, 1f)
            lk.glow = if (asleep) 0.35f else (0.45f + energy * 0.55f + env * 0.15f).coerceIn(0f, 1.2f)
            lk.alpha = if (asleep) 0.8f else (0.95f - lonely * 0.3f).coerceIn(0.5f, 1f)   // lonely: fades a little
            for (i in 0 until 6) { lk.joints[i * 2] = tailX[i]; lk.joints[i * 2 + 1] = tailY[i] }
            ghost!!.draw(c, cx, cy, r, (now - bornMs) / 1000f, lk)
        }

        c.save()
        c.rotate(tilt, cx, cy + r * sy)
        if (!ghostOn && !inkOn) {
            path.reset()
            val n = 48
            for (i in 0..n) {
                val a = (i.toFloat() / n) * 2 * PI.toFloat()
                val wob = 1f + wobble * sin(a * 3 + t * 2.4f) * cos(a * 2 - t * 1.2f)
                val x = cx + cos(a) * r * sx * wob
                val y = cy + sin(a) * r * sy * wob * (if (sin(a) < 0) reach else 1f)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            c.drawPath(path, bodyPaint)
        }

        // eyes
        val blink = !asleep && ((t % 4.3f) < 0.12f || ((t + 1.7f) % 9.1f) < 0.12f)
        val ex = r * 0.3f * sx
        val eyeY = cy - r * 0.22f * sy + lookY * r * 0.12f
        val eyeX = cx + lookX * r * 0.14f
        val er = r * (if (inkOn) 0.16f else if (ghostOn) 0.13f else 0.1f) * ((formed - 0.5f) * 2f).coerceIn(0f, 1f)
        val tall = if (ghostOn || inkOn) 1.45f else 1f      // the ghost has big, tall, dark eyes
        val shut = asleep || blink || eyeH < 0.25f
        if (inkOn) {
            // the tank forms the body and leaves gaps for the face; nothing is drawn here
            val mouthW = when (mouth) { 1, 3 -> r * 0.13f; 2 -> r * 0.09f * (0.5f + env); else -> 0f }
            val mouthH = when (mouth) { 1, 3 -> r * 0.035f; 2 -> r * 0.11f * env; else -> 0f }
            publish(ink!!, cx, cy, r, now, energy, curiosity, lonely, stress, asleep, w,
                sx, sy * reach, sy, eyeX - ex, eyeX + ex, eyeY, er * eyeW, if (shut) er * 0.14f else er * eyeH * tall,
                eyeX, cy + r * 0.22f * sy, mouthW, mouthH)
        } else if (shut) {
            eyePaint.strokeWidth = 6f
            c.drawLine(eyeX - ex - er, eyeY, eyeX - ex + er, eyeY, eyePaint)
            c.drawLine(eyeX + ex - er, eyeY, eyeX + ex + er, eyeY, eyePaint)
        } else {
            c.drawOval(eyeX - ex - er * eyeW, eyeY - er * eyeH * tall, eyeX - ex + er * eyeW, eyeY + er * eyeH * tall, eyePaint)
            c.drawOval(eyeX + ex - er * eyeW, eyeY - er * eyeH * tall, eyeX + ex + er * eyeW, eyeY + er * eyeH * tall, eyePaint)
            if (ghostOn && eyeH > 0.6f) {      // a glint of its own light in each eye
                c.drawCircle(eyeX - ex - er * 0.3f, eyeY - er * 0.6f * eyeH, er * 0.28f, glintPaint)
                c.drawCircle(eyeX + ex - er * 0.3f, eyeY - er * 0.6f * eyeH, er * 0.28f, glintPaint)
            }
        }
        // a mouth, only while a movement calls for one
        val my = cy + r * 0.18f * sy
        if (!inkOn) when (mouth) {
            1 -> c.drawArc(eyeX - r * 0.14f, my - r * 0.12f, eyeX + r * 0.14f, my + r * 0.1f, 20f, 140f, false, mouthPaint)
            2 -> c.drawOval(eyeX - r * 0.08f * (0.5f + env), my - r * 0.1f * env, eyeX + r * 0.08f * (0.5f + env), my + r * 0.1f * env, eyePaint)
            3 -> c.drawArc(eyeX - r * 0.12f, my, eyeX + r * 0.12f, my + r * 0.16f, 200f, 140f, false, mouthPaint)
        }
        c.restore()

        val headTop = cy - r * sy * reach
        // thinking: three motes circle its head
        if (thinking) {
            for (i in 0 until 3) {
                val a = t * 4f + i * 2.094f
                c.drawCircle(cx + cos(a) * r * 0.5f, headTop - r * 0.35f + sin(a) * r * 0.14f, r * 0.045f, dotPaint)
            }
        }
        // a wordless mark over its head
        val glyph = if (asleep) "z" else on?.glyph
        if (glyph != null) {
            val gp = if (asleep) (t * 0.35f) % 1f else p
            glyphPaint.alpha = (255 * sin(PI.toFloat() * gp)).toInt().coerceIn(0, 255)
            glyphPaint.textSize = if (asleep) 44f + gp * 30f else 72f
            c.drawText(glyph, cx + r * 0.75f + (if (asleep) gp * r * 0.4f else 0f), headTop - r * 0.15f - gp * r * 0.6f, glyphPaint)
        }
    }

    /** Hand the tank this frame's creature: where it is, how it moves, its colour and mood. */
    private fun publish(ink: InkInput, cx: Float, cy: Float, r: Float, now: Long,
                        energy: Float, curiosity: Float, lonely: Float, stress: Float, asleep: Boolean, w: Float,
                        sx: Float, syUp: Float, syDown: Float, eyeLx: Float, eyeRx: Float, eyeY: Float, eyeW: Float, eyeH: Float,
                        mouthX: Float, mouthY: Float, mouthW: Float, mouthH: Float) {
        val h = height.toFloat()
        if (h <= 0f) return
        var vx = 0f; var vy = 0f
        if (!lastBodyX.isNaN() && now > lastBodyMs) {
            val dt = ((now - lastBodyMs) / 1000f).coerceAtLeast(0.008f)
            vx = (cx - lastBodyX) / w / dt
            vy = -(cy - lastBodyY) / h / dt
        }
        lastBodyX = cx; lastBodyY = cy; lastBodyMs = now
        val joints = FloatArray(12)
        for (i in 0 until 6) { joints[i * 2] = tailX[i] / w; joints[i * 2 + 1] = 1f - tailY[i] / h }
        val c = bodyPaint.color
        ink.body = InkInput.Body(
            cx / w, 1f - cy / h, r / h, vx, vy, joints,
            Color.red(c) / 255f, Color.green(c) / 255f, Color.blue(c) / 255f,
            energy, curiosity, lonely, stress, asleep, nights,
            r * 0.8f * sx / h, r * 0.8f * syUp / h, r * 0.8f * syDown / h,
            floatArrayOf(eyeLx / w, 1f - eyeY / h, eyeRx / w, 1f - eyeY / h), eyeW / h, eyeH / h,
            floatArrayOf(mouthX / w, 1f - mouthY / h, mouthW / h, mouthH / h),
            formed.coerceIn(0f, 1f),
            if (nights >= 6) 0.12f else 0f,
        )
    }

    /** One step of the tail rope: joint 0 is pinned under the head, the rest follow. */
    private fun swingTail(ax: Float, ay: Float, seg: Float, r: Float, t: Float, wisp: Float, floorTop: Float, asleep: Boolean) {
        if (!tailReady || hypot(tailX[0] - ax, tailY[0] - ay) > r * 4f) {
            for (i in 0 until 6) { tailX[i] = ax; tailY[i] = ay + seg * i; tailPx[i] = tailX[i]; tailPy[i] = tailY[i] }
            tailReady = true
        }
        for (i in 1 until 6) {
            val vx = (tailX[i] - tailPx[i]) * 0.86f
            val vy = (tailY[i] - tailPy[i]) * 0.86f
            tailPx[i] = tailX[i]; tailPy[i] = tailY[i]
            // it sinks gently, wavers like smoke, streams to one side on a slow current,
            // and curls beside the head when asleep
            val current = if (asleep) r * 0.012f else sin(t * 0.17f) * r * 0.007f
            tailX[i] += vx + sin(t * 1.9f + i * 1.1f) * r * 0.006f * (0.5f + wisp * 2f) + current
            tailY[i] += vy + r * 0.007f
        }
        repeat(4) {
            tailX[0] = ax; tailY[0] = ay
            for (i in 1 until 6) {
                val dx = tailX[i] - tailX[i - 1]
                val dy = tailY[i] - tailY[i - 1]
                val d = hypot(dx, dy).coerceAtLeast(0.001f)
                tailX[i] = tailX[i - 1] + dx / d * seg
                tailY[i] = tailY[i - 1] + dy / d * seg
                if (tailY[i] > floorTop + r * 0.1f) tailY[i] = floorTop + r * 0.1f   // it pools on the floor
            }
        }
    }

    private fun drawFloor(c: Canvas, top: Float, w: Float) {
        floorX.clear()
        floorRects.clear()
        // each thing stands in the water; its label lies on the floor below it
        for (th in things.all) {
            val item = th.item
            val name = item.text.substringBefore(" (")   // the name it was given; its properties are what is drawn
            val label = if (name.length > 12) name.take(11) + "…" else name
            val width = smallText.measureText(label)
            smallText.color = if (item.hash == state.lookingAt) Color.WHITE else Color.rgb(200, 210, 200)
            val lx = (th.x - width / 2).coerceIn(8f, (w - width - 8f).coerceAtLeast(8f))
            c.drawText(label, lx, top + 50f, smallText)
            floorX[item.hash] = th.x
            floorRects += RectF(minOf(lx, th.x - th.rx) - 12f, th.cy - th.ry - 12f, maxOf(lx + width, th.x + th.rx) + 12f, top + 80f) to item
        }
    }

    /** What the user last said drifts by at the edge for a few seconds: something heard, not a chat line. */
    private fun drawHeard(c: Canvas, w: Float, floorTop: Float) {
        val heard = state.heard ?: return
        val age = (System.currentTimeMillis() - heard.timeMs) / 1000f
        if (age < 0 || age > 8f) return
        heardText.alpha = (200 * (1f - age / 8f)).toInt().coerceIn(0, 255)
        val text = "“" + (if (heard.text.length > 40) heard.text.take(39) + "…" else heard.text) + "”"
        c.drawText(text, w - 28f, floorTop - 40f - age * 14f, heardText)
    }

    /** Thoughts leave the head, float up and fade. Nothing piles up like a chat log. */
    private fun drawBubbles(c: Canvas, w: Float) {
        bubbleRects.clear()
        val life = Settings.BUBBLE_SECONDS.toFloat()
        val wall = System.currentTimeMillis()
        val headTop = bodyY - bodyR * 1.25f
        var ceiling = Float.MAX_VALUE

        // Bedtime review: one thought held still, waiting for a pat, a poke, or to be let go.
        state.review?.let { r ->
            drawBubble(c, w, r.text, headTop - 40f, 255, Color.rgb(250, 240, 215), r)
            return
        }

        state.live?.takeIf { it.isNotBlank() }?.let { live ->
            ceiling = drawBubble(c, w, live, headTop - 30f, 150, Color.rgb(225, 235, 255), null)
        }
        for (b in state.bubbles.sortedByDescending { it.timeMs }) {
            val age = (wall - b.timeMs) / 1000f
            if (age < 0 || age > life || b.tag == "poke") continue   // a poked thought pops
            val fadeIn = (age / 0.3f).coerceAtMost(1f)
            val fadeOut = ((life - age) / 3f).coerceIn(0f, 1f)
            val rise = (age / life) * height * 0.28f
            val y = minOf(headTop - 30f - rise, ceiling - 16f)
            val color = when {
                b.tag == "pat" -> Color.rgb(255, 240, 200)
                b.kind == EntryKind.WANT -> Color.rgb(255, 225, 190)
                b.kind == EntryKind.SIGN -> Color.rgb(205, 222, 232)   // something it did, not something it said
                else -> Color.rgb(240, 244, 250)
            }
            ceiling = drawBubble(c, w, if (b.tag == "pat") b.text + " ♪" else b.text, y, (235 * fadeIn * fadeOut).toInt(), color, b)
            if (ceiling < 20f) break
        }
    }

    /** Draws one bubble with its bottom at [bottom]; returns its top. */
    private fun drawBubble(c: Canvas, w: Float, text: String, bottom: Float, alpha: Int, color: Int, bubble: Bubble?): Float {
        val a = alpha.coerceIn(0, 255)
        val maxW = (w * 0.7f).toInt()
        // what it did is set in a slant, so it never reads as speech
        textPaint.textSkewX = if (bubble?.kind == EntryKind.SIGN || bubble?.kind == EntryKind.WANT) -0.2f else 0f
        textPaint.alpha = a
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, textPaint, maxW - 56)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).setMaxLines(3).build()
        val bh = layout.height + 32f
        val bw = (0 until layout.lineCount).maxOf { layout.getLineWidth(it) } + 56f
        val sway = sin(bottom * 0.02f) * 14f
        val left = (bodyX - bw / 2 + sway).coerceIn(12f, (w - bw - 12f).coerceAtLeast(12f))
        val rect = RectF(left, bottom - bh, left + bw, bottom)
        bubblePaint.color = color
        bubblePaint.alpha = a
        c.drawRoundRect(rect, 30f, 30f, bubblePaint)
        c.save(); c.translate(left + 28f, bottom - bh + 16f); layout.draw(c); c.restore()
        if (bubble != null && a > 40) bubbleRects += rect to bubble
        return rect.top
    }

    private companion object {
        /** Hue in degrees for each colour a thing can have (Things.HUES: red, orange, yellow, green, blue, purple). */
        val LIKED_HUES = listOf(0f, 30f, 55f, 125f, 215f, 280f)
    }
}
