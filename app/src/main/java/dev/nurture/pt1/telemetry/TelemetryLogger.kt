package dev.nurture.pt1.telemetry

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import dev.nurture.pt1.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One reading of the phone's heat and battery. */
data class Reading(
    val batteryPct: Int,
    val batteryTempC: Double,
    val charging: Boolean,
    val currentMa: Int,
    val voltageMv: Int,
    val thermalStatus: Int,
    val thermalHeadroom: Float,
)

/**
 * Build step 1's check: log temperature and battery every few seconds while the
 * app is open, so an hour of play shows whether thinking in bursts keeps the
 * phone comfortable. Writes CSV to Android/data/dev.nurture.pt1/files/telemetry/.
 */
class TelemetryLogger(private val context: Context) {
    private val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "telemetry").apply { mkdirs() }
    private val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val battery = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    private var job: Job? = null
    private val startMs = System.currentTimeMillis()

    /** Free-text label written on each row, e.g. "heat-test" during the one-hour test. */
    @Volatile var sessionTag: String = "play"
    /** What the creature is doing right now: thinking, resting, asleep, idle. */
    @Volatile var mindState: String = "idle"
    @Volatile var lastBurstTokens: Int = 0
    @Volatile var lastBurstTokPerSec: Double = 0.0
    @Volatile var latest: Reading? = null
        private set

    val file: File
        get() = File(dir, "telemetry-" + SimpleDateFormat("yyyyMMdd", Locale.US).format(Date()) + ".csv")

    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        job = scope.launch {
            while (isActive) {
                write(read())
                delay(Settings.TELEMETRY_INTERVAL_SECONDS * 1000)
            }
        }
    }

    fun stop() { job?.cancel(); job = null }

    /** Current PowerManager thermal status: 0 none, 1 light, 2 moderate, 3 severe, 4+ critical. */
    fun thermalStatus(): Int = power.currentThermalStatus

    fun read(): Reading {
        val sticky: Intent? = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val tempTenths = sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val plugged = (sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val voltage = sticky?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        // Microamps on most phones; some report milliamps. Sign: negative = discharging on Samsung.
        val currentUa = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        val r = Reading(
            batteryPct = if (level >= 0 && scale > 0) level * 100 / scale else -1,
            batteryTempC = tempTenths / 10.0,
            charging = plugged,
            currentMa = if (kotlin.math.abs(currentUa) > 20_000) currentUa / 1000 else currentUa,
            voltageMv = voltage,
            thermalStatus = power.currentThermalStatus,
            thermalHeadroom = power.getThermalHeadroom(30),
        )
        latest = r
        return r
    }

    private fun write(r: Reading) {
        val f = file
        val isNew = !f.exists()
        f.appendText(buildString {
            if (isNew) appendLine(
                "time,elapsed_s,session,mind,battery_pct,battery_temp_c,charging,current_ma,voltage_mv," +
                    "thermal_status,thermal_headroom_30s,burst_tokens,burst_tok_per_s"
            )
            val now = System.currentTimeMillis()
            append(SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(Date(now))).append(',')
            append((now - startMs) / 1000).append(',')
            append(sessionTag).append(',').append(mindState).append(',')
            append(r.batteryPct).append(',').append(r.batteryTempC).append(',').append(r.charging).append(',')
            append(r.currentMa).append(',').append(r.voltageMv).append(',')
            append(r.thermalStatus).append(',').append("%.3f".format(Locale.US, r.thermalHeadroom)).append(',')
            append(lastBurstTokens).append(',').append("%.1f".format(Locale.US, lastBurstTokPerSec))
            appendLine()
        })
    }
}
