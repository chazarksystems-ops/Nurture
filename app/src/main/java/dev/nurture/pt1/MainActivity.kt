package dev.nurture.pt1

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.view.View
import android.view.Window
import android.widget.FrameLayout
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.nurture.pt1.body.Voice
import dev.nurture.pt1.life.Creature
import dev.nurture.pt1.life.FloorItem
import dev.nurture.pt1.life.Things
import dev.nurture.pt1.ui.Icon
import dev.nurture.pt1.ui.TankThings
import dev.nurture.pt1.ui.TerrariumView
import dev.nurture.pt1.ui.ThingPreview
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
 * The one screen: the tank, with what the creature is doing as small chips over the
 * water and four picture buttons under it (Things, Talk, Tuck in, Kit).
 * In the tank: tap a line about what it did (or a word it said) to reward it, hold to
 * discourage it, tap or hold the creature to touch it. Tap a thing to say a word for it.
 * Press and hold a thing to choose what to do with it, or carry it with a finger: along
 * the floor to move it, up out of the water to take it out (with a moment to undo).
 * Things makes a new thing: a sheet that shows what will land as it is chosen.
 * With the ink body on, the creature is ink in a small fluid tank behind the
 * terrarium; drag a finger through the water to stir it. The Kit turns it off or changes its look.
 * Built in code, with no XML layouts, to keep the starter small.
 */
class MainActivity : Activity() {
    private val ui = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var creature: Creature
    private lateinit var terrarium: TerrariumView
    private val inkInput = InkInput()
    private var inkView: InkView? = null
    private lateinit var mindChip: TextView
    private lateinit var wordsChip: TextView
    private lateinit var soundChip: TextView
    private lateinit var hint: TextView
    private lateinit var cardView: TextView
    private var cardJob: Job? = null
    /** The last milestone card shown, so each is shown once. */
    private var shownCard = 0L
    private lateinit var notice: LinearLayout
    private lateinit var sleepIcon: ImageView
    private lateinit var sleepLabel: TextView
    private var noticeJob: Job? = null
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
            onFirstTouch = { creature.meet() }
            onStir = { fast -> creature.stirred(fast) }
            senses = creature.senses
            onItemTapped = { item -> askWord(item) }
            onItemHeld = { item -> showThingMenu(item) }
            onItemTakenOut = { item -> takeOut(item) }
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
        mindChip = chip()
        wordsChip = chip()
        soundChip = chip().apply {
            setOnClickListener {
                voice.muted = !voice.muted
                prefs.edit().putBoolean("sound", !voice.muted).apply()
                showStatus()
            }
        }
        hint = TextView(this).apply {
            setTextColor(DIM); textSize = 13f; setPadding(dp(6), dp(8), dp(6), 0)
        }
        // A first-time moment: shown once, quietly, and kept in the diary. Tap to put it away.
        cardView = TextView(this).apply {
            setTextColor(TEXT); textSize = 14f
            background = rounded(PANEL, dp(14).toFloat(), ACCENT)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            elevation = dp(4).toFloat()
            visibility = View.GONE
            setOnClickListener { visibility = View.GONE }
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), 0)
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(mindChip, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(8) })
                addView(wordsChip, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
                addView(View(this@MainActivity), LinearLayout.LayoutParams(0, 1, 1f))
                addView(soundChip, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            })
            addView(hint)
            addView(cardView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        }
        // A line that comes up for a few seconds, with one thing to tap ("Undo").
        notice = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(PANEL, dp(22).toFloat(), LINE)
            setPadding(dp(18), dp(4), dp(8), dp(4))
            elevation = dp(6).toFloat()
            visibility = View.GONE
        }
        val stage = FrameLayout(this).apply {
            inkView?.let { addView(it, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)) }
            addView(terrarium, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(top, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP))
            addView(notice, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(16) })
        }
        sleepIcon = ImageView(this)
        sleepLabel = TextView(this)
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(PANEL)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            addView(picture(Icon.Kind.THINGS, "Things") { makeThing() }, weight())
            addView(picture(Icon.Kind.TALK, "Talk") { askText("Talk to it", "a word or two, while it looks at a thing") { creature.talk(it) } }, weight())
            addView(picture(Icon.Kind.SLEEP, "Tuck in", sleepIcon, sleepLabel) {
                if (creature.ui.value.asleep) creature.wake() else creature.tuckIn()
            }, weight())
            addView(picture(Icon.Kind.KIT, "Kit") { showKit() }, weight())
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(stage, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(View(this@MainActivity).apply { setBackgroundColor(LINE) }, LinearLayout.LayoutParams(MATCH_PARENT, 1))
            addView(controls, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            // Android 15+ draws edge to edge: keep the controls clear of the system bars.
            setBackgroundColor(PANEL)
            setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        })

        ui.launch {
            creature.ui.collect { s ->
                terrarium.render(s, creature.drives)
                sleepLabel.text = if (s.asleep) "Wake" else "Tuck in"
                sleepIcon.setImageDrawable(Icon(if (s.asleep) Icon.Kind.WAKE else Icon.Kind.SLEEP, ACCENT))
                showStatus()
                s.card?.let { c -> if (c.id != shownCard) { shownCard = c.id; showCard(c.text) } }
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
        mindChip.text = if (s.mind.startsWith("bedtime")) "bedtime" else s.mind
        wordsChip.text = "knows ${m.understands()} · says ${m.says()}"
        wordsChip.visibility = if (s.trouble != null) View.GONE else View.VISIBLE
        soundChip.text = if (voice.muted) "sound off" else "sound on"
        val line = when {
            s.trouble != null -> "Something is wrong with its memory. Tap Kit for details."
            s.mind == "bedtime" -> "Bedtime: tap what it did to reward it, hold to discourage it, or let it pass."
            s.hint != null -> s.hint
            s.floor.isEmpty() && !s.asleep -> "The tank is empty. Tap Things to make something for it."
            else -> null
        }
        hint.text = line ?: ""
        hint.visibility = if (line == null) View.GONE else View.VISIBLE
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
            appendLine("PACING (from its event log; nothing leaves the phone)")
            append(runCatching { creature.learner.pacing() }.getOrElse { "could not read: ${it.message}\n" })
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

    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun rounded(fill: Int, radius: Float, stroke: Int? = null) = GradientDrawable().apply {
        setColor(fill); cornerRadius = radius
        if (stroke != null) setStroke(dp(1), stroke)
    }

    private fun pressable(shape: GradientDrawable) = RippleDrawable(ColorStateList.valueOf(Color.argb(60, 255, 255, 255)), shape, shape)

    /** A small label over the water. */
    private fun chip() = TextView(this).apply {
        setTextColor(TEXT); textSize = 13f
        setPadding(dp(12), dp(6), dp(12), dp(6))
        background = rounded(Color.argb(205, 24, 33, 30), dp(16).toFloat(), LINE)
    }

    /** One of the main buttons: a picture with a word under it. */
    private fun picture(kind: Icon.Kind, label: String, image: ImageView = ImageView(this), text: TextView = TextView(this), onClick: () -> Unit) =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(8), 0, dp(6))
            background = pressable(rounded(PANEL, dp(14).toFloat()))
            image.setImageDrawable(Icon(kind, ACCENT))
            addView(image, LinearLayout.LayoutParams(dp(30), dp(30)))
            text.text = label; text.setTextColor(TEXT); text.textSize = 12f; text.gravity = Gravity.CENTER
            addView(text, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(3) })
            contentDescription = label
            setOnClickListener { onClick() }
        }

    /** A panel that comes up from the bottom of the screen. */
    private fun sheet(build: LinearLayout.(Dialog) -> Unit): Dialog {
        val d = Dialog(this)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val r = dp(22).toFloat()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(22))
            background = GradientDrawable().apply {
                setColor(PANEL); setStroke(dp(1), LINE)
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
        }
        box.build(d)
        d.setContentView(ScrollView(this).apply { addView(box) })
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM)
            setLayout(MATCH_PARENT, WRAP_CONTENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        d.show()
        d.window?.setLayout(MATCH_PARENT, WRAP_CONTENT)
        return d
    }

    private fun sheetTitle(text: String) = TextView(this).apply {
        this.text = text; setTextColor(TEXT); textSize = 19f; setPadding(0, 0, 0, dp(4))
    }

    private fun small(text: String) = TextView(this).apply {
        this.text = text; setTextColor(DIM); textSize = 13f; setPadding(0, dp(14), 0, dp(6))
    }

    /** A wide button in a sheet. */
    private fun action(label: String, fill: Int, ink: Int, onClick: () -> Unit) = TextView(this).apply {
        text = label; setTextColor(ink); textSize = 16f; gravity = Gravity.CENTER
        background = pressable(rounded(fill, dp(14).toFloat()))
        minHeight = dp(50)
        setOnClickListener { onClick() }
    }

    /** A row of choices where exactly one is picked. */
    private fun choices(labels: List<String>, picked: Int, onPick: (Int) -> Unit): LinearLayout {
        val views = ArrayList<TextView>()
        fun show(sel: Int) = views.forEachIndexed { i, v ->
            v.background = if (i == sel) rounded(Color.rgb(34, 56, 51), dp(12).toFloat(), ACCENT) else rounded(Color.rgb(20, 28, 25), dp(12).toFloat(), LINE)
            v.setTextColor(if (i == sel) ACCENT else TEXT)
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            labels.forEachIndexed { i, label ->
                val v = TextView(this@MainActivity).apply {
                    text = label; textSize = 15f; gravity = Gravity.CENTER
                    setOnClickListener { show(i); onPick(i) }
                }
                views += v
                addView(v, LinearLayout.LayoutParams(0, dp(44), 1f).apply { if (i < labels.size - 1) marginEnd = dp(8) })
            }
            show(picked)
        }
    }

    /** Shows a line over the tank for a few seconds, with one thing to tap. */
    private fun showCard(text: String) {
        cardJob?.cancel()
        cardView.text = text
        cardView.visibility = View.VISIBLE
        cardJob = ui.launch { delay(Settings.CARD_SECONDS * 1000L); cardView.visibility = View.GONE }
    }

    private fun showNotice(text: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
        noticeJob?.cancel()
        notice.removeAllViews()
        notice.addView(TextView(this).apply {
            this.text = text; setTextColor(TEXT); textSize = 14f; maxLines = 2
            setPadding(0, dp(8), dp(10), dp(8))
        })
        if (actionLabel != null) notice.addView(TextView(this).apply {
            this.text = actionLabel; setTextColor(ACCENT); textSize = 14f
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { noticeJob?.cancel(); notice.visibility = View.GONE; onAction?.invoke() }
        })
        notice.visibility = View.VISIBLE
        noticeJob = ui.launch { delay(Settings.TAKE_OUT_UNDO_SECONDS * 1000L); notice.visibility = View.GONE }
    }

    // ------------------------------------------------------------------ things

    /** The name the user gave a thing, without the properties in brackets. */
    private fun plainName(item: FloorItem) = item.text.substringBefore(" (").take(24)

    private fun askWord(item: FloorItem) =
        askText("Say a word for it", "one word for the ${plainName(item)}") { creature.name(item.hash, it) }

    /** Out of the tank, with a few seconds to change one's mind. What it learned about the thing stays. */
    private fun takeOut(item: FloorItem) {
        creature.takeOut(item.hash)
        showNotice("Took out the ${plainName(item)}", "Undo") { creature.putBack() }
    }

    /** Press and hold a thing: what can be done with it. */
    private fun showThingMenu(item: FloorItem) {
        sheet { d ->
            addView(sheetTitle(plainName(item).replaceFirstChar { it.uppercase() }))
            Things.describe(item.props).takeIf { it.isNotEmpty() }?.let {
                addView(TextView(this@MainActivity).apply { text = it; setTextColor(DIM); textSize = 13f })
            }
            addView(action("Say a word for it", Color.rgb(34, 56, 51), ACCENT) { d.dismiss(); askWord(item) },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(16) })
            addView(action("Take it out", Color.rgb(43, 27, 25), Color.rgb(255, 180, 168)) { d.dismiss(); takeOut(item) },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
            addView(small("You can also carry a thing with your finger: along the floor to move it, or up out of the water to take it out. It keeps what it learned about a thing that is taken out."))
        }
    }

    /**
     * Make a thing: what it looks like is shown as it is chosen, and every choice starts
     * filled in, so what lands is never a surprise. The name is for the person; the
     * creature senses only the properties (as features it has no words for).
     */
    private fun makeThing() {
        if (creature.ui.value.floor.size >= TankThings.ROOM) {
            showNotice("The tank is full. Press and hold a thing to take one out first.")
            return
        }
        val nouns = listOf("ball", "star", "slab")
        var shape = prefs.getInt("makeShape", 0).coerceIn(0, 2)
        var hue = prefs.getInt("makeHue", 4).coerceIn(0, Things.HUES.size - 1)
        var size = prefs.getInt("makeSize", 1).coerceIn(0, 1)
        var glows = false
        var soft = false
        val preview = ThingPreview(this)
        val name = EditText(this).apply {
            setTextColor(TEXT); setHintTextColor(DIM); textSize = 15f; isSingleLine = true
            background = rounded(Color.rgb(20, 28, 25), dp(12).toFloat(), LINE)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val what = TextView(this).apply { setTextColor(TEXT); textSize = 14f; gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0) }
        fun refresh() {
            preview.shape = shape; preview.hue = hue; preview.size = size; preview.glows = glows; preview.soft = soft
            preview.invalidate()
            val words = listOfNotNull(Things.SIZES[size], if (soft) "soft" else null, if (glows) "glowing" else null, Things.HUES[hue], nouns[shape])
            what.text = "A " + words.joinToString(" ")
            name.hint = "Name it for yourself (optional): ${nouns[shape]}"
        }
        sheet { d ->
            addView(sheetTitle("Make a thing"))
            addView(preview, LinearLayout.LayoutParams(MATCH_PARENT, dp(150)).apply { topMargin = dp(8) })
            addView(what)
            addView(small("Shape"))
            addView(choices(listOf("Ball", "Spiky", "Flat"), shape) { shape = it; refresh() })
            addView(small("Colour"))
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                val dots = ArrayList<View>()
                fun show() = dots.forEachIndexed { i, v ->
                    v.background = GradientDrawable().apply {
                        setShape(GradientDrawable.OVAL); setColor(TankThings.colorOf(i))
                        setStroke(dp(3), if (i == hue) Color.WHITE else Color.TRANSPARENT)
                    }
                }
                Things.HUES.forEachIndexed { i, word ->
                    val v = View(this@MainActivity).apply {
                        contentDescription = word
                        setOnClickListener { hue = i; show(); refresh() }
                    }
                    dots += v
                    addView(View(this@MainActivity), LinearLayout.LayoutParams(0, 1, 1f))
                    addView(v, LinearLayout.LayoutParams(dp(40), dp(40)))
                }
                addView(View(this@MainActivity), LinearLayout.LayoutParams(0, 1, 1f))
                show()
            })
            addView(small("Size"))
            addView(choices(listOf("Small", "Big"), size) { size = it; refresh() })
            addView(small("Extras"))
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(choices(listOf("No glow", "Glows"), 0) { glows = it == 1; refresh() }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
                addView(choices(listOf("Hard", "Soft"), 0) { soft = it == 1; refresh() }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            })
            addView(name, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(16) })
            addView(action("Drop it in", ACCENT, Color.rgb(12, 30, 26)) {
                prefs.edit().putInt("makeShape", shape).putInt("makeHue", hue).putInt("makeSize", size).apply()
                creature.feed(name.text.toString().trim().ifEmpty { nouns[shape] }, Things.props(hue, size, shape, glows, soft))
                d.dismiss()
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(14) })
        }
        refresh()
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

    private companion object {
        val PANEL = Color.rgb(24, 33, 30)
        val LINE = Color.rgb(44, 58, 53)
        val TEXT = Color.rgb(219, 231, 227)
        val DIM = Color.rgb(143, 163, 156)
        val ACCENT = Color.rgb(159, 224, 212)
    }
}
