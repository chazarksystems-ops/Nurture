package dev.nurture.pt1.body

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * What the creature can really perceive, through the phone: how bright it is
 * and whether its world is being moved. The creature is only ever told things
 * that come from here, from its drives, or from what the user gives it, so it has
 * nothing to make up.
 */
class Senses(context: Context) : SensorEventListener {
    private val manager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val light: Sensor? = manager.getDefaultSensor(Sensor.TYPE_LIGHT)
    private val accel: Sensor? = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    /** Ambient light in lux, or -1 when the phone has no light sensor. */
    @Volatile var lux: Float = -1f
        private set
    /** Called (at most every few seconds) when the phone is shaken. */
    var onShake: (() -> Unit)? = null
    private var lastShakeMs = 0L

    /**
     * Which way is down across the screen, smoothed over about a second: x is + when the
     * right edge is lower, y is + when the top is lower; each is a share of gravity, so
     * (0, -1) is upright and (0, 0) is lying flat on its back.
     */
    @Volatile var downX = 0f
        private set
    @Volatile var downY = -1f
        private set
    /** Called (at most every few seconds) when the phone is tipped well to one side. */
    var onTilt: (() -> Unit)? = null
    /** Called (at most every few seconds) when the phone is rocked gently back and forth. */
    var onRock: (() -> Unit)? = null
    private var lastTiltMs = 0L
    private var lastRockMs = 0L
    private var tipped = false
    private var slowX = 0f
    private var lastSwing = 0
    private val swings = ArrayDeque<Long>()

    fun start() {
        light?.let { manager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        // UI rate (about 16 readings a second): the normal rate is too slow to catch a quick shake.
        accel?.let { manager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }

    fun stop() = manager.unregisterListener(this)

    /** dark, dim, bright, or null when unknown. */
    fun lightWord(): String? = when {
        lux < 0 -> null
        lux < 8 -> "dark"
        lux < 120 -> "dim"
        lux < 2000 -> "bright"
        else -> "very bright"
    }

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_LIGHT -> lux = e.values[0]
            Sensor.TYPE_ACCELEROMETER -> {
                val g = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2])
                val now = System.currentTimeMillis()
                if (abs(g - SensorManager.GRAVITY_EARTH) > 7f && now - lastShakeMs > 4000) {
                    lastShakeMs = now
                    onShake?.invoke()
                }
                // The reading is the push that holds the phone up, so down is the other way.
                val gx = -e.values[0] / SensorManager.GRAVITY_EARTH
                val gy = -e.values[1] / SensorManager.GRAVITY_EARTH
                downX += (gx - downX) * 0.12f       // about a second at the UI rate
                downY += (gy - downY) * 0.12f
                // Tipped: well over to one side, held there.
                val side = abs(downX) > 0.35f
                if (side && !tipped && now - lastTiltMs > 8000) { lastTiltMs = now; onTilt?.invoke() }
                tipped = side
                // Rocked: gentle swings from side to side, three in a few seconds, not a shake.
                slowX += (downX - slowX) * 0.03f
                val swing = when { downX - slowX > 0.06f -> 1; downX - slowX < -0.06f -> -1; else -> 0 }
                if (swing != 0 && swing != lastSwing) {
                    lastSwing = swing
                    swings.addLast(now)
                    while (swings.isNotEmpty() && now - swings.first() > 4000) swings.removeFirst()
                    if (swings.size >= 4 && now - lastRockMs > 8000 && now - lastShakeMs > 3000) {
                        lastRockMs = now; swings.clear(); onRock?.invoke()
                    }
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
