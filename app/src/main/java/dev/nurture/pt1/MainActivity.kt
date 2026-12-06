package dev.nurture.pt1

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.nurture.pt1.body.Voice
import dev.nurture.pt1.brain.NativeLlama
import dev.nurture.pt1.life.Creature
import dev.nurture.pt1.ui.TerrariumView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The one screen: the terrarium, a status line, and the controls
 * (drop in, talk, tuck in) plus a door to the science kit.
 * In the terrarium: tap a thought to pat it, hold to poke it, tap the creature to touch it.
 * Tap the status line to mute or unmute its sounds.
 * Built in code, with no XML layouts, to keep the starter small.
 */
class MainActivity : Activity() {
    private val ui = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var creature: Creature
    private lateinit var terrarium: TerrariumView
    private lateinit var status: TextView
    private lateinit var sleepButton: Button
    private var heatTest: Job? = null
    private val voice = Voice()
    private val prefs by lazy { getSharedPreferences("ui", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        creature = (application as NurtureApp).creature

        voice.muted = !prefs.getBoolean("sound", Settings.SOUND_ON_BY_DEFAULT)
        terrarium = TerrariumView(this).apply {
            onPat = { creature.react(it, pat = true) }
            onPoke = { creature.react(it, pat = false) }
            onTouched = { creature.touched() }
            onWhy = { creature.why(it) }
            onItemTapped = { item ->
                askText("What is it called?", "one word for \"${item.text.take(30)}\"") { creature.name(item.hash, it) }
            }
        }
        status = TextView(this).apply {
            setTextColor(Color.rgb(170, 185, 175)); textSize = 12f; setPadding(24, 8, 24, 8)
            setBackgroundColor(Color.rgb(20, 26, 24))
            setOnClickListener {
                voice.muted = !voice.muted
                prefs.edit().putBoolean("sound", !voice.muted).apply()
                showStatus()
            }
        }
        sleepButton = button("Tuck in") {
            if (creature.ui.value.asleep) creature.wake() else creature.tuckIn()
        }
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.rgb(20, 26, 24))
            addView(button("Drop in") { askText("Drop something in", "a word, a note, a link") { creature.feed(it) } }, weight())
            addView(button("Talk") { askText("Talk", "say something") { creature.talk(it) } }, weight())
            addView(sleepButton, weight())
            addView(button("Kit") { showKit() }, weight())
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(terrarium, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(status, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(controls, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            // Android 15+ draws edge to edge: keep the controls clear of the system bars.
            setBackgroundColor(Color.rgb(20, 26, 24))
            setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        })

        ui.launch {
            creature.ui.collect { s ->
                terrarium.render(s, creature.drives)
                sleepButton.text = if (s.asleep) "Wake" else "Tuck in"
                showStatus()
            }
        }
        // The body and the voice: every reaction is a movement and a small sound.
        ui.launch {
            creature.expressions.collect { e ->
                terrarium.express(e)
                voice.play(e)
            }
        }
    }

    override fun onResume() { super.onResume(); creature.onOpen() }
    override fun onPause() { creature.onClose(); super.onPause() }
    override fun onDestroy() { ui.cancel(); voice.release(); super.onDestroy() }

    private fun showStatus() {
        val s = creature.ui.value
        status.text = if (s.mind == "bedtime") "bedtime: tap the thought to pat it, hold to poke it, or let it pass"
        else "${s.mind} · ${s.brainName} · ${if (voice.muted) "muted" else "sound on"}"
    }

    // ------------------------------------------------------------------ science kit

    private fun showKit() {
        val d = creature.drives
        val r = creature.telemetry.latest ?: creature.telemetry.read()
        val time = SimpleDateFormat("HH:mm:ss", Locale.US)
        val text = buildString {
            appendLine("DRIVES")
            appendLine("energy %.0f  curiosity %.0f  social %.0f  stress %.0f".format(d.energy, d.curiosity, d.social, d.stress))
            appendLine(if (d.asleep) "asleep" else "awake")
            appendLine("age ${creature.nights} nights · up to ${creature.wordLimit} words at a time")
            appendLine("senses: light ${creature.senses.lightWord() ?: "unknown"} (%.0f lux)".format(creature.senses.lux))
            appendLine()
            appendLine("PHONE")
            appendLine("battery ${r.batteryPct}%  ${r.batteryTempC} °C  ${r.currentMa} mA  ${if (r.charging) "charging" else "on battery"}")
            appendLine("thermal status ${r.thermalStatus}  headroom %.2f".format(r.thermalHeadroom))
            appendLine("last burst ${creature.telemetry.lastBurstTokens} tokens at %.1f tok/s".format(creature.telemetry.lastBurstTokPerSec))
            appendLine("log: ${creature.telemetry.file.absolutePath}")
            appendLine()
            appendLine("MIND")
            appendLine(creature.brain.name)
            appendLine("native llama.cpp: ${if (NativeLlama.available) "yes" else "no (stub mind)"}")
            appendLine("models folder: ${creature.modelsDir.absolutePath}")
            appendLine()
            appendLine("WORD BOOK")
            val kept = creature.wordBook.kept()
            appendLine("born with ${dev.nurture.pt1.life.WordBook.STARTER.size} words and ${dev.nurture.pt1.life.WordBook.SOUNDS.size} sounds")
            appendLine(if (kept.isEmpty()) "kept: none yet" else "kept: " + kept.joinToString(", ") { "${it.first} (night ${it.second})" })
            val trying = creature.wordBook.trying()
            appendLine(if (trying.isEmpty()) "trying: nothing heard yet" else "trying: " + trying.joinToString(", "))
            appendLine("heard and waiting: ${creature.wordBook.candidateCount()}")
            appendLine()
            appendLine("BELIEFS")
            val beliefs = creature.memory.beliefs()
            if (beliefs.isEmpty()) appendLine("(memory graph not built yet: build step 3)")
            beliefs.forEach { appendLine("• ${it.claim}") }
            appendLine()
            appendLine("TRANSCRIPT (newest last)")
            creature.transcript.recent(60).forEach { e ->
                appendLine("${time.format(Date(e.timeMs))} ${e.kind.name.lowercase()}: ${e.text}")
            }
        }
        val body = TextView(this).apply { setText(text); setTextIsSelectable(true); setPadding(40, 24, 40, 24); textSize = 12f }
        // The actions sit above the text: as dialog buttons they were pushed off screen
        // once the transcript grew long.
        lateinit var dialog: AlertDialog
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(24, 0, 24, 0)
            addView(button("Load model…") { dialog.dismiss(); pickModel() }, weight())
            addView(button(if (heatTest?.isActive == true) "Stop heat test" else "Start 1-hour heat test") { dialog.dismiss(); toggleHeatTest() }, weight())
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(actions)
            addView(ScrollView(this@MainActivity).apply { addView(body) })
        }
        dialog = AlertDialog.Builder(this)
            .setTitle("Science kit")
            .setView(content)
            .setNegativeButton("Close", null)
            .show()
    }

    /** Build step 1's check: keep the screen on and tag an hour of telemetry rows. */
    private fun toggleHeatTest() {
        if (heatTest?.isActive == true) { heatTest?.cancel(); return }
        heatTest = ui.launch {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            creature.telemetry.sessionTag = "heat-test"
            try {
                delay(Settings.HEAT_TEST_MINUTES * 60_000)
            } finally {
                creature.telemetry.sessionTag = "play"
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    // ------------------------------------------------------------------ model file

    private fun pickModel() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }
        @Suppress("DEPRECATION")
        startActivityForResult(i, PICK_MODEL)
    }

    @Deprecated("Activity result API kept simple for the starter")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode != PICK_MODEL || resultCode != RESULT_OK || uri == null) return
        val name = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':') ?: Settings.MODEL_FILE_NAME
        status.text = "copying model… (a 1-2 GB file takes a minute)"
        ui.launch {
            val msg = creature.installModel({ contentResolver.openInputStream(uri) }, name)
            AlertDialog.Builder(this@MainActivity).setMessage(msg).setPositiveButton("OK", null).show()
        }
    }

    // ------------------------------------------------------------------ helpers

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setOnClickListener { onClick() }
    }

    private fun weight() = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)

    private fun askText(title: String, hint: String, onOk: (String) -> Unit) {
        val input = EditText(this).apply { this.hint = hint; gravity = Gravity.TOP }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(input)
            .setPositiveButton("OK") { _, _ -> input.text.toString().trim().takeIf { it.isNotEmpty() }?.let(onOk) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    companion object { private const val PICK_MODEL = 41 }
}
