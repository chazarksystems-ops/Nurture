package dev.nurture.pt1.life

import dev.nurture.pt1.Settings
import org.json.JSONObject

/**
 * The four drives from the pt1 spec, each 0..100, run against the wall clock.
 * Call [advanceTo] before reading or changing them.
 */
data class Drives(
    var energy: Double = Settings.ENERGY_START,
    var curiosity: Double = Settings.CURIOSITY_START,
    var social: Double = Settings.SOCIAL_START,
    var stress: Double = Settings.STRESS_START,
    var asleep: Boolean = false,
    var sleptAtMs: Long = 0L,
    var hibernating: Boolean = false,
    var updatedAtMs: Long = System.currentTimeMillis(),
) {
    /** Move the drives forward to [nowMs], in steps of at most one minute so thresholds apply in order. */
    fun advanceTo(nowMs: Long) {
        var gapMs = nowMs - updatedAtMs
        if (gapMs <= 0) return
        val hibernateMs = (Settings.HIBERNATE_AFTER_HOURS * 3_600_000).toLong()
        if (gapMs > hibernateMs) {
            // Left alone too long: it lived through the first three days, then froze.
            gapMs = hibernateMs
            hibernating = true
        }
        val stepMs = 60_000L
        var done = 0L
        while (done < gapMs) {
            val dt = minOf(stepMs, gapMs - done)
            step(dt / 3_600_000.0)
            done += dt
        }
        updatedAtMs = nowMs
    }

    private fun step(hours: Double) {
        if (asleep) {
            energy += Settings.ENERGY_RISE_PER_SLEEPING_HOUR * hours
        } else {
            energy -= Settings.ENERGY_FALL_PER_WAKING_HOUR * hours
            social += Settings.SOCIAL_RISE_PER_WAKING_HOUR * hours
        }
        curiosity -= Settings.CURIOSITY_FALL_PER_HOUR * hours
        if (energy < Settings.STRESS_WHEN_ENERGY_BELOW || social > Settings.STRESS_WHEN_SOCIAL_ABOVE) {
            stress += Settings.STRESS_RISE_PER_HOUR * hours
        }
        clamp()
    }

    fun clamp() {
        energy = energy.coerceIn(0.0, 100.0)
        curiosity = curiosity.coerceIn(0.0, 100.0)
        social = social.coerceIn(0.0, 100.0)
        stress = stress.coerceIn(0.0, 100.0)
    }

    /** Plain-words mood for the prompt. The main screen never shows numbers. */
    fun describe(): String = buildList {
        add(if (energy < 30) "tired" else if (energy > 70) "lively" else "steady")
        if (curiosity > 65) add("very curious") else if (curiosity < 25) add("a bit bored")
        if (social > Settings.SOCIAL_WANT_THRESHOLD) add("lonely")
        if (stress > 50) add("tense")
    }.joinToString(", ")

    fun snapshot(): JSONObject = JSONObject()
        .put("energy", round1(energy)).put("curiosity", round1(curiosity))
        .put("social", round1(social)).put("stress", round1(stress))
        .put("asleep", asleep)

    fun toJson(): String = snapshot()
        .put("sleptAtMs", sleptAtMs).put("hibernating", hibernating).put("updatedAtMs", updatedAtMs)
        .toString()

    companion object {
        private fun round1(v: Double) = Math.round(v * 10) / 10.0

        fun fromJson(s: String?): Drives {
            if (s.isNullOrBlank()) return Drives()
            return try {
                val o = JSONObject(s)
                Drives(
                    energy = o.getDouble("energy"), curiosity = o.getDouble("curiosity"),
                    social = o.getDouble("social"), stress = o.getDouble("stress"),
                    asleep = o.optBoolean("asleep"), sleptAtMs = o.optLong("sleptAtMs"),
                    hibernating = o.optBoolean("hibernating"),
                    updatedAtMs = o.optLong("updatedAtMs", System.currentTimeMillis()),
                )
            } catch (e: Exception) {
                Drives()
            }
        }
    }
}
