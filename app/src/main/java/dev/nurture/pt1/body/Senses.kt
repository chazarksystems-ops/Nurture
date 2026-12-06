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
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
