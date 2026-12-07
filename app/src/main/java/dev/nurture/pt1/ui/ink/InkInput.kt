package dev.nurture.pt1.ui.ink

/**
 * What the UI thread tells the tank. The terrarium writes it about 30 times a
 * second; the GL thread reads it every frame. Positions are 0..1 of the view with
 * y pointing UP; speeds are view-fractions per second; dye is 0..1 RGB light colour.
 */
class InkInput {
    /** One snapshot of the creature, replaced whole so the GL thread never sees half of one. */
    class Body(
        val x: Float, val y: Float,
        /** Head radius as a fraction of the view's height. */
        val r: Float,
        val vx: Float, val vy: Float,
        /** Six tail joints from the head down, x,y pairs, same units as [x], [y]. */
        val joints: FloatArray,
        val red: Float, val green: Float, val blue: Float,
        val energy: Float, val curiosity: Float, val lonely: Float, val stress: Float,
        val asleep: Boolean,
        /** Full nights slept: the tank's detail and liveliness grow with it. */
        val nights: Int,
        /** Head radii in view heights: across, above the centre, below it. */
        val headRx: Float, val headUp: Float, val headDown: Float,
        /** Two eye centres (x, y, x, y) and their radii in view heights. The eyes are gaps in the ink. */
        val eyes: FloatArray, val eyeRx: Float, val eyeRy: Float,
        /** A mouth gap: x, y, half-width, half-height (zero size = none). */
        val mouth: FloatArray,
        /** 0 a faint cloud (a new creature before the first touch) to 1 fully formed. */
        val formed: Float = 1f,
        /** Extra raggedness at its edge, grown with nights. */
        val wisp: Float = 0f,
    )

    class Splat(val x: Float, val y: Float, val vx: Float, val vy: Float, val r: Float, val g: Float, val b: Float, val radius: Float)

    @Volatile var body: Body? = null
    /** 0 = smoke (light in a dark tank), 1 = ink (dark ink in pale water). */
    @Volatile var look = 0
    /** The floor line, 0..1 from the bottom: the tank's only solid. */
    @Volatile var floor = 0.18f
    @Volatile var bgR = 24 / 255f
    @Volatile var bgG = 32 / 255f
    @Volatile var bgB = 30 / 255f
    /**
     * Things standing in the water, replaced whole whenever one moves. Each is a solid
     * the water flows around (or, if soft, a patch that slows it). Positions 0..1 with y up;
     * sizes in view heights; [angle] in radians for a thing that rolls.
     */
    class Solid(
        val x: Float, val y: Float, val rx: Float, val ry: Float,
        /** 0 round, 1 spiky, 2 flat (and anything unset is drawn as a pebble: round). */
        val shape: Int, val soft: Boolean, val angle: Float,
        /** Light colour 0..1 if it glows, else all zero. */
        val glowR: Float, val glowG: Float, val glowB: Float,
    )
    @Volatile var solids: Array<Solid> = emptyArray()
    /** Which way is down in the tank, 0..1 view units with y up; (0, -1) when the phone is upright. */
    @Volatile var downX = 0f
    @Volatile var downY = -1f
    /** Highest grid the creature may grow into (the user's cap). */
    @Volatile var maxDetail = InkSim.Detail.ULTRA
    /** Set by the user to wipe the tank. */
    @Volatile var clearRequested = false

    private val queue = ArrayList<Splat>()

    /** A one-off push or puff: a touch, a flinch, a happy swirl. */
    fun push(s: Splat) = synchronized(queue) { if (queue.size < 256) queue += s }

    fun drain(into: MutableList<Splat>) = synchronized(queue) { into += queue; queue.clear() }

    // ---- frame statistics, written by the GL thread, shown in the Kit
    @Volatile var statFps = 0f
    @Volatile var statFrameMs = 0f
    @Volatile var statDetail = ""
    @Volatile var statStatus = "starting"
}
