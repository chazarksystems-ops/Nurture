package dev.nurture.pt1

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import dev.nurture.pt1.body.Voice
import dev.nurture.pt1.life.Creature
import dev.nurture.pt1.life.Things
import dev.nurture.pt1.ui.TerrariumView
import dev.nurture.pt1.ui.ink.InkInput
import dev.nurture.pt1.ui.ink.InkView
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
 * In the terrarium: tap a line about what it did (or a word it said) to reward it, hold to discourage it, tap or hold the creature
 * to touch it, tap a thing on the floor to name it.
 * Tap the status line to mute or unmute its sounds.
 * With the ink body on, the creature's tail is smoke in a small fluid tank behind the
 * terrarium; drag a finger through the water to stir it. The Kit turns it off or changes its look.
 * Built in code, with no XML layouts, to keep the starter small.
 */
class MainActivity : Activity() {
    private val ui = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var creature: Creature
    private lateinit var terrarium: TerrariumView
    private val inkInput = InkInput()
    private var inkView: InkView? = null
    private lateinit var status: TextView
    private lateinit var sleepButton: Button
    private var heatTest: Job? = null
    /** The trouble the user has already been asked about, so the same one is not asked twice. */
    private var askedAbout: String? = null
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
            onHeld = { creature.held() }
            onWhy = { creature.why(it) }
            onBumped = { creature.bumped(it.hash) }
            senses = creature.senses
            onItemTapped = { item ->
                askText("Name it", "one word for \"${item.text.take(30)}\"") { creature.name(item.hash, it) }
            }
        }
        if (prefs.getBoolean("ink", Settings.INK_ON_BY_DEFAULT)) {
            inkInput.look = prefs.getInt("inkLook", 0)
            terrarium.ink = inkInput
            inkView = InkView(this, inkInput).apply {
                onUnavailable = {
                    // this phone cannot run the tank: back to the shader tail
                    terrarium.ink = null
                    (parent as? android.view.ViewGroup)?.removeView(this)
                    inkView = null
                }
            }
        }
        val stage = FrameLayout(this).apply {
            inkView?.let { addView(it, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)) }
            addView(terrarium, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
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
            addView(button("Drop in") { askThing() }, weight())
            addView(button("Talk") { askText("Talk", "a word or two, while it looks at a thing") { creature.talk(it) } }, weight())
            addView(sleepButton, weight())
            addView(button("Kit") { showKit() }, weight())
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(stage, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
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
                s.trouble.let { if (it == null) askedAbout = null else if (it != askedAbout) { askedAbout = it; askAboutTrouble(it) } }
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

    override fun onResume() { super.onResume(); inkView?.onResume(); creature.onOpen() }
    override fun onPause() { creature.onClose(); inkView?.onPause(); super.onPause() }
    override fun onDestroy() { ui.cancel(); voice.release(); super.onDestroy() }

    private fun showStatus() {
        val s = creature.ui.value
        val m = creature.learner
        status.text = if (s.trouble != null) "${s.mind} · tap Kit for details"
        else if (s.mind == "bedtime") "bedtime: tap what it did to reward it, hold to discourage it, or let it pass"
        else "${s.mind} · understands ${m.understands()} · says ${m.says()} · ${if (voice.muted) "muted" else "sound on"}"
    }

    /**
     * Its memory could not be opened, or could not be saved to. The creature
     * is held still and the user chooses. A new creature is never started
     * without being asked for, and nothing is deleted either way.
     */
    private fun askAboutTrouble(why: String) {
        val cannotOpen = creature.learnerError != null
        val b = AlertDialog.Builder(this)
            .setTitle(if (cannotOpen) "It cannot open its memory" else "It cannot save")
            .setMessage(why + "\n\n" + (if (cannotOpen)
                "It is held still and nothing has been changed or deleted. You can try again (for example after putting the file back), or start a new creature. Starting a new one sets the old memory aside under a new name; it is not deleted."
            else "It has stopped learning so that nothing happens to it that is not saved. Everything saved so far is safe. Free some storage if it is full, then try again."))
            .setPositiveButton("Try again") { _, _ -> askedAbout = null; creature.retryMemory() }
            .setNegativeButton("Leave it", null)
        if (cannotOpen) b.setNeutralButton("Start a new creature") { _, _ ->
            AlertDialog.Builder(this)
                .setTitle("Start a new creature?")
                .setMessage("The old memory will be set aside, not deleted, but this creature will begin knowing nothing.")
                .setPositiveButton("Start new") { _, _ -> askedAbout = null; creature.startOver() }
                .setNegativeButton("Cancel", null)
                .show()
        }
        b.show()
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
            appendLine("age ${creature.nights} nights")
            appendLine("senses: light ${creature.senses.lightWord() ?: "unknown"} (%.0f lux)".format(creature.senses.lux))
            appendLine()
            appendLine("PHONE")
            appendLine("battery ${r.batteryPct}%  ${r.batteryTempC} °C  ${r.currentMa} mA  ${if (r.charging) "charging" else "on battery"}")
            appendLine("thermal status ${r.thermalStatus}  headroom %.2f".format(r.thermalHeadroom))
            appendLine("log: ${creature.telemetry.file.absolutePath}")
            appendLine()
            appendLine("INK BODY")
            if (inkView == null) appendLine(if (prefs.getBoolean("ink", Settings.INK_ON_BY_DEFAULT)) "not available on this phone: shader tail instead" else "off: shader tail instead")
            else {
                appendLine("${inkInput.statStatus}, look: ${if (inkInput.look == 0) "smoke" else "ink"}")
                appendLine("grid ${inkInput.statDetail.ifEmpty { "starting" }} · grows finer at nights ${Settings.INK_DETAIL_AT_NIGHTS.joinToString("/")}")
                appendLine("%.0f fps, %.1f ms of work per frame".format(inkInput.statFps, inkInput.statFrameMs))
            }
            appendLine()
            appendLine("MIND")
            appendLine("near-zero learner ${dev.nurture.zero.Mind.VERSION}: no language model. Born knowing no words.")
            creature.trouble?.let { appendLine("MEMORY PROBLEM, held still: $it") }
            creature.learnerNote?.let { appendLine("note: $it") }
            appendLine("creature ${creature.learner.creature ?: "(none)"} · log format ${dev.nurture.zero.Format.CURRENT}, ${dev.nurture.zero.Format.HASH}")
            if (creature.learner.adopted) appendLine("note: this log predates identity anchors and was given one at start")
            if (creature.learner.tornTail) appendLine("note: a half-written last event from a crash was cut off at start")
            appendLine("${creature.learner.eventCount} events, every one checked at start · head ${creature.learner.head.take(12)}")
            appendLine("event log: ${creature.learner.logPath}")
            appendLine()
            appendLine("WHAT IT HAS LEARNED")
            append(creature.learner.report(System.currentTimeMillis(), { creature.thingName(it) }, { Things.describeKey(it) }))
            creature.floorReport().takeIf { it.isNotEmpty() }?.let { appendLine("how it feels about the floor (-1 fears, +1 likes):"); appendLine(it) }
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
            addView(button(if (heatTest?.isActive == true) "Stop heat test" else "Start 1-hour heat test") { dialog.dismiss(); toggleHeatTest() }, weight())
            // Undo for a word said or a thing named by mistake. The lesson stays in the log, marked as taken back.
            creature.lastLessonWords()?.let { w ->
                addView(button("Take back \"${w.take(16)}\"") { dialog.dismiss(); creature.takeBackLastWord() }, weight())
            }
            if (creature.trouble != null) addView(button("Memory problem") { dialog.dismiss(); askAboutTrouble(creature.trouble ?: return@button) }, weight())
        }
        val inkActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(24, 0, 24, 0)
            val on = prefs.getBoolean("ink", Settings.INK_ON_BY_DEFAULT)
            addView(button(if (on) "Ink body: on" else "Ink body: off") {
                prefs.edit().putBoolean("ink", !on).apply()
                dialog.dismiss(); recreate()
            }, weight())
            if (inkView != null) {
                addView(button(if (inkInput.look == 0) "Look: smoke" else "Look: ink") {
                    inkInput.look = 1 - inkInput.look
                    inkInput.clearRequested = true          // the two looks store the colour differently
                    prefs.edit().putInt("inkLook", inkInput.look).apply()
                    dialog.dismiss()
                }, weight())
                addView(button("Clear water") { inkInput.clearRequested = true; dialog.dismiss() }, weight())
            }
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(actions)
            addView(inkActions)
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

    // ------------------------------------------------------------------ helpers

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setOnClickListener { onClick() }
    }

    private fun weight() = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)

    /**
     * Drop a thing in: a name for the person's own use, and the properties the
     * creature will actually sense (as features it has no words for).
     */
    private fun askThing() {
        fun spinner(none: String, options: List<String>) = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, listOf(none) + options)
        }
        val name = EditText(this).apply { hint = "a name for you to tell it by (it cannot read it)" }
        val hue = spinner("no colour", Things.HUES)
        val size = spinner("any size", Things.SIZES)
        val shape = spinner("no shape", Things.SHAPES)
        val glows = CheckBox(this).apply { text = "glows" }
        val soft = CheckBox(this).apply { text = "soft" }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 16, 40, 0)
            listOf(name, hue, size, shape, glows, soft).forEach { addView(it) }
        }
        AlertDialog.Builder(this)
            .setTitle("Drop a thing in")
            .setView(form)
            .setPositiveButton("OK") { _, _ ->
                val props = Things.props(hue.selectedItemPosition - 1, size.selectedItemPosition - 1, shape.selectedItemPosition - 1, glows.isChecked, soft.isChecked)
                val text = name.text.toString().trim().ifEmpty { "thing" }
                creature.feed(text, props)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun askText(title: String, hint: String, onOk: (String) -> Unit) {
        val input = EditText(this).apply { this.hint = hint; gravity = Gravity.TOP }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(input)
            .setPositiveButton("OK") { _, _ -> input.text.toString().trim().takeIf { it.isNotEmpty() }?.let(onOk) }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
