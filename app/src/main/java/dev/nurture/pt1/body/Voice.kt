package dev.nurture.pt1.body

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * The creature's noises: short synthesized chirps and hums, no sound files.
 * Each is a few sine sweeps. Quiet on purpose; follows the media volume.
 */
class Voice {
    @Volatile var muted = false
    private val player = Executors.newSingleThreadExecutor { r -> Thread(r, "creature-voice").apply { isDaemon = true } }

    /** One sweep from [from] Hz to [to] Hz lasting [ms]. */
    private data class Note(val from: Double, val to: Double, val ms: Int)

    private fun notesFor(e: Expression): List<Note> = when (e) {
        Expression.PERK -> listOf(Note(520.0, 780.0, 90))
        Expression.STARTLE -> listOf(Note(900.0, 1300.0, 60), Note(1200.0, 700.0, 120))
        Expression.SQUISH -> listOf(Note(420.0, 300.0, 70), Note(300.0, 460.0, 90))
        Expression.BLIP -> listOf(Note(600.0, 640.0, 70))
        Expression.CURIOUS -> listOf(Note(480.0, 520.0, 80), Note(560.0, 880.0, 140))
        Expression.EXCITED -> listOf(Note(660.0, 990.0, 70), Note(880.0, 1180.0, 90))
        Expression.DROOP -> listOf(Note(420.0, 250.0, 320))
        Expression.HAPPY -> listOf(Note(660.0, 700.0, 70), Note(830.0, 870.0, 70), Note(990.0, 1100.0, 110))
        Expression.FLINCH -> listOf(Note(700.0, 240.0, 130))
        Expression.YAWN -> listOf(Note(380.0, 520.0, 220), Note(520.0, 220.0, 420))
        Expression.LOOK -> listOf(Note(500.0, 560.0, 60))
    }

    fun play(e: Expression) {
        if (muted || player.isShutdown) return
        player.execute { runCatching { playNow(notesFor(e)) } }
    }

    /** Stop the sound thread when the screen that owns this voice goes away. */
    fun release() = player.shutdown()

    private fun playNow(notes: List<Note>) {
        val rate = 22050
        val pitch = 0.9 + Random.nextDouble() * 0.25      // never quite the same twice
        val total = notes.sumOf { it.ms } * rate / 1000
        val pcm = ShortArray(total)
        var i = 0
        var phase = 0.0
        for (n in notes) {
            val len = n.ms * rate / 1000
            for (k in 0 until len) {
                val t = k.toDouble() / len
                val f = (n.from + (n.to - n.from) * t) * pitch
                phase += 2 * PI * f / rate
                val envelope = sin(PI * t)                 // fade in and out, no clicks
                pcm[i++] = (sin(phase) * envelope * 0.22 * Short.MAX_VALUE).toInt().toShort()
            }
        }
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            )
            .setAudioFormat(
                AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2)
            .build()
        try {
            track.write(pcm, 0, pcm.size)
            track.play()
            Thread.sleep(notes.sumOf { it.ms } + 60L)
        } finally {
            track.release()
        }
    }
}
