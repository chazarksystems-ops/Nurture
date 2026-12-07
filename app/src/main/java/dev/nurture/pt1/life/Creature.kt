package dev.nurture.pt1.life

import android.content.Context
import dev.nurture.pt1.Settings
import dev.nurture.pt1.body.Expression
import dev.nurture.pt1.body.ExpressionLayers
import dev.nurture.pt1.body.Senses
import dev.nurture.pt1.memory.MemoryGraph
import dev.nurture.pt1.memory.StubMemoryGraph
import dev.nurture.pt1.telemetry.TelemetryLogger
import dev.nurture.zero.Canon
import dev.nurture.zero.HeardResult
import dev.nurture.zero.Learner
import dev.nurture.zero.LogCorrupt
import dev.nurture.zero.LogRefused
import dev.nurture.zero.Rng
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A thought on screen. [hash] points at its transcript entry. */
data class Bubble(val hash: String, val text: String, val kind: EntryKind, val tag: String? = null, val timeMs: Long = 0L)

/** Something dropped into the terrarium and how often the creature has looked at it. */
data class FloorItem(val hash: String, val text: String, var looks: Int = 0, val props: List<String> = emptyList())

data class UiState(
    val bubbles: List<Bubble> = emptyList(),
    /** The last thing the user said to it. */
    val heard: Bubble? = null,
    val floor: List<FloorItem> = emptyList(),
    /** Hash of the floor item it is looking at right now. */
    val lookingAt: String? = null,
    /** How it feels about each thing on the floor, by hash: -1 feared to 1 liked. Its body shows it by keeping near or away. */
    val feelings: Map<String, Double> = emptyMap(),
    /** Bedtime review: the thought it is replaying for a pat or a poke. */
    val review: Bubble? = null,
    /** Unused on this branch (the LLM arm showed text as it was generated). */
    val live: String? = null,
    val mind: String = "waking",
    val asleep: Boolean = false,
    val brainName: String = "",
    /** Why the creature is held still (its memory cannot be opened or saved to), or null. */
    val trouble: String? = null,
    /** False until the user first touches the glass (or talks, or makes a thing): until then it is a faint cloud. */
    val met: Boolean = true,
    /** It is facing the user: words said now are about "you". */
    val facingYou: Boolean = false,
    /** Hash of a thing it glances at because a heard word half means it (partial understanding). */
    val glanceAt: String? = null,
    /** A first-time moment, shown once as a small card. */
    val card: Card? = null,
    /** One plain hint for a new user, or null once they have done each thing once. */
    val hint: String? = null,
    /** The colour feature it likes best ("hue:4"), which tints its body from night 2. */
    val likedHue: String? = null,
    /** It has come to enjoy gentle swirls: it drifts toward the finger stirring the water. */
    val likesSwirl: Boolean = false,
)

/** A milestone card: shown once, with the logged evidence. [id] changes for each new card. */
data class Card(val id: Long, val text: String)

/** One thing the creature notices. The text is for the transcript only: the learner never reads it. */
private data class Notice(
    val text: String,
    val kind: EntryKind = EntryKind.THOUGHT,
    val item: FloorItem? = null,
    val weight: Int = 1,
    /** For a want: what its body shows, in words for the screen. */
    val show: String? = null,
)

/**
 * The creature, near-zero arm: drives, senses, transcript and floor, with the
 * near-zero learner (the :zero module) as its whole mind. There is no language
 * model on this branch. It is born knowing no words and nothing about the world.
 *
 *  - Things dropped in reach it as opaque ids. It cannot read them.
 *  - Words the user says reach it as bare word forms. A word comes to mean the
 *    thing it was looking at when it heard it.
 *  - It never says a nonsense word. Until it has a real word it answers with
 *    its body: small signs (it looks at you, tilts its head, wiggles) that
 *    rise as a line you can tap to reward or hold to discourage. What is
 *    rewarded in a situation comes back more often in that situation.
 *  - A word it has understood can be said only after a full night's sleep.
 *  - Everything that happens to it is written to a verified event log first.
 */
class Creature(private val context: Context) {
    private val prefs = context.getSharedPreferences("creature", Context.MODE_PRIVATE)
    // One thread for all creature state; the model runs on its own thread and is awaited.
    private val creatureThread = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + creatureThread)
    private val thinking = Mutex()
    private var loop: Job? = null

    val drives: Drives = Drives.fromJson(prefs.getString("drives", null))
    val transcript = Transcript(File(context.filesDir, "transcript.jsonl"))
    val memory: MemoryGraph = StubMemoryGraph()
    val telemetry = TelemetryLogger(context)
    val senses = Senses(context)
    /**
     * Set when the event log could not be opened as this creature's own: it
     * failed its check, went missing, lost its end, or is another creature's.
     * While it is set the creature is held still and [learner] is an empty
     * stand-in that saves nothing. Nothing is deleted and no new creature is
     * started unless the user asks for one ([startOver]).
     */
    var learnerError: String? = null
        private set
    /** A note for the science kit about the last recovery, if there was one. */
    var learnerNote: String? = null
        private set
    /** Its whole mind: small tables rebuilt from the event log. */
    var learner: Learner = openLearner()
        private set
    /**
     * Why the creature is held still, or null when all is well: its memory
     * could not be opened, or an event could not be saved. It does nothing
     * and learns nothing until [retryMemory] or [startOver] clears it.
     */
    val trouble: String? get() = learnerError ?: learner.fault?.let { "It cannot save what happens to it ($it)." }
    private val layers = ExpressionLayers()
    private val rng = Rng(System.nanoTime())
    /** What each thing id stands for, for the science kit only. The learner never sees this. */
    private val thingNames = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Full nights slept: the creature's age. */
    var nights: Int = prefs.getInt("nights", 0)
        private set

    private val floor = loadFloor()
    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui

    private val _expressions = MutableSharedFlow<Expression>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Body movements and sounds, for the screen and the voice. */
    val expressions: SharedFlow<Expression> = _expressions

    private var lastNotice = ""
    private var lastLight: String? = null
    private var lastTouchLogMs = 0L
    private var lastTouchThoughtMs = 0L
    /** The floor item it is looking at. It stays on it until its next idle moment, so a word can be timed to its gaze. */
    private var attending: FloorItem? = null
    /** The thing it was looking at when it made each recent sound, so a pat or a poke can be about that thing. */
    private val saidAbout = HashMap<String, String>()
    private var reviewing = false
    private var reviewAnswer: CompletableDeferred<Unit>? = null
    private var lastWantTryMs = 0L
    /** Until when it is facing the user (words then are about "you"). */
    private var facingYouUntil = 0L
    /** When the user last touched, talked or made a thing. */
    private var lastUserMs = 0L
    /** A thing it glances at (partial understanding), and until when. */
    private var glance: Pair<String, Long>? = null
    private var card: Card? = null
    /** A new thing it looked to you about, and until when your touch counts as your cue about it. */
    private var referencing: Pair<FloorItem, Long>? = null
    private val referenceTaps = ArrayList<Long>()
    private var lastStirLogMs = 0L
    /** Whether the user has touched the glass yet. Before that it is a faint cloud and shows no signs. */
    private var met: Boolean = prefs.getBoolean("met", false) || transcript.recent(500).any {
        it.kind == EntryKind.TALK_IN || it.kind == EntryKind.TOUCH || it.kind == EntryKind.ITEM || it.kind == EntryKind.NAMING
    }

    init {
        // A creature that was already being raised before these milestones existed: mark what it has
        // already done, so it is not shown "first" cards or beginner hints for things long past.
        if (!prefs.getBoolean("pacing.v1", false)) {
            val e = prefs.edit().putBoolean("pacing.v1", true)
            if (met) {
                val past = transcript.recent(500)
                if (past.any { it.kind == EntryKind.PAT }) e.putBoolean("first.rewarded", true).putBoolean("hint.rewarded", true)
                if (past.any { it.kind == EntryKind.NAMING }) e.putBoolean("hint.named", true)
                if (runCatching { learner.understands() > 0 }.getOrDefault(false)) e.putBoolean("first.understood", true)
                if (runCatching { learner.says() > 0 }.getOrDefault(false)) e.putBoolean("first.said", true)
                e.putBoolean("met", true)
            }
            e.apply()
        }
    }

    // ---------------------------------------------------------------- lifecycle

    /** Called when the screen comes up. */
    fun onOpen() {
        telemetry.start(scope)
        senses.onShake = { scope.launch { shaken() } }
        senses.onTilt = { scope.launch { moved("tilt") } }
        senses.onRock = { scope.launch { moved("rock") } }
        senses.start()
        if (loop?.isActive == true) return
        telemetry.mindState = if (drives.asleep) "asleep" else "resting"
        loop = scope.launch {
            tick()
            floor.forEach { thingNames[refOf(it.text)] = it.text }
            if (drives.hibernating) {
                drives.hibernating = false
                record(EntryKind.WAKE, "Came out of hibernation.")
            }
            publish()
            delay(1500)
            while (isActive) {
                if (!drives.asleep && !reviewing && trouble == null) idleMoment()
                restBetweenBursts()
            }
        }
    }

    /** Called when the screen goes away. No thinking while closed. */
    fun onClose() {
        loop?.cancel(); loop = null
        senses.stop()
        telemetry.stop()
        telemetry.mindState = "closed"
        scope.launch { tick() }   // drives are only ever touched on the creature's own thread
    }

    // ---------------------------------------------------------------- care

    /** The thing the user last took out and where it stood, so it can be put back. */
    private var takenOut: Pair<FloorItem, Int>? = null

    /**
     * The user takes a thing out of the tank. Only the world changes: nothing is
     * logged as learning, and whatever it learned about the thing stays learned.
     */
    fun takeOut(itemHash: String) = scope.launch {
        val i = floor.indexOfFirst { it.hash == itemHash }
        if (i < 0) return@launch
        val item = floor.removeAt(i)
        if (attending === item) attending = null
        takenOut = item to i
        saveFloor()
        publish()
    }

    /** Puts back the thing last taken out, where it was. */
    fun putBack() = scope.launch {
        val (item, i) = takenOut ?: return@launch
        takenOut = null
        if (floor.none { it.hash == item.hash }) floor.add(i.coerceIn(0, floor.size), item)
        saveFloor()
        publish()
    }

    /**
     * Drop a thing into the terrarium. To the creature it is a new opaque thing
     * with some opaque features: it cannot read the name or the properties.
     */
    fun feed(name: String, props: List<String> = emptyList()) = scope.launch {
        if (stopped()) return@launch
        tick()
        userHere()
        // The label carries the properties so they can be seen on the floor. Same label, same thing.
        val text = if (props.isEmpty()) name else "$name (${Things.describe(props)})"
        val isNew = floor.none { it.text.equals(text, ignoreCase = true) } &&
            transcript.recent(500).none { it.kind == EntryKind.ITEM && it.text.equals(text, ignoreCase = true) }
        drives.energy += if (isNew) Settings.FEED_ENERGY else Settings.FEED_REPEAT_ENERGY
        val early = isNew && prefs.getInt("thingsEver", 0) < Settings.EARLY_THINGS
        if (isNew) {
            drives.curiosity += Settings.FEED_NEW_CURIOSITY * (if (early) Settings.EARLY_THING_CURIOSITY else 1.0)
            prefs.edit().putInt("thingsEver", prefs.getInt("thingsEver", 0) + 1).apply()
        }
        drives.clamp()
        val e = record(EntryKind.ITEM, text)
        learner.drop(refOf(text), System.currentTimeMillis(), props)
        thingNames[refOf(text)] = text
        floor.add(FloorItem(e.hash, text, props = props))
        saveFloor()
        if (!drives.asleep) express(Expression.PERK)
        publish()
        // Something new: it looks to you about it (social referencing). For a few seconds your touch is
        // your cue: hold to reassure, two quick taps to warn. Otherwise it decides for itself.
        if (isNew && !drives.asleep && met) {
            val item = floor.last()
            delay(1500)
            thinking.withLock {
                if (drives.asleep || floor.none { it === item }) return@withLock
                faceYou(Settings.REFERENCE_SECONDS * 1000)
                referencing = item to System.currentTimeMillis() + Settings.REFERENCE_SECONDS * 1000
                referenceTaps.clear()
                record(EntryKind.SIGN, "looked at you, then at the ${plain(item)}", ref = "sign:newthing|look-you")
                express(Expression.PERK, voiced = true)
                publish()
                scope.launch { delay(Settings.REFERENCE_SECONDS * 1000 + 100); publish() }
            }
        }
    }

    /**
     * Talk box. The creature hears bare word forms. If it is looking at a
     * thing, the words bind to that thing; if not, they spread thinly over
     * everything on the floor. A word it already understands makes it turn
     * to what the word means.
     */
    fun talk(text: String) = scope.launch {
        if (stopped()) return@launch
        tick()
        userHere()
        val said = record(EntryKind.TALK_IN, text)
        drives.social -= Settings.TALK_SOCIAL_DROP
        drives.clamp()
        publish()
        if (drives.asleep) return@launch
        val forms = WordBook.tokens(text).distinct().take(Settings.ZERO_WORDS_PER_TALK)
        if (forms.isEmpty()) { express(Expression.PERK); return@launch }
        thinking.withLock {
            if (drives.asleep) return@launch   // it was tucked in while these words waited their turn
            val heard = learner.hear(forms, present(), attendedRef(), "talk", System.currentTimeMillis(), learningGain())
            afterHearing(heard, said.hash, word = forms.first())
        }
    }

    /** A pat or a poke marks one thing it said: patted sounds come back more often, poked ones less. */
    fun react(bubble: Bubble, pat: Boolean) = scope.launch {
        if (stopped()) return@launch
        // The bubble on screen can be a moment old, so the record decides: one sound, one mark.
        val alreadyMarked = transcript.recent(60).any { (it.kind == EntryKind.PAT || it.kind == EntryKind.POKE) && it.ref == bubble.hash }
        if (bubble.tag != null || alreadyMarked) return@launch
        record(if (pat) EntryKind.PAT else EntryKind.POKE, bubble.text, ref = bubble.hash)
        userHere()
        val sign = transcript.find(bubble.hash)?.takeIf { it.kind == EntryKind.SIGN }?.ref?.removePrefix("sign:")?.split("|")
        if (sign != null && sign.size == 2) {
            // A sign: the reward goes to doing that in that situation, so it comes back more (or less) often there.
            // A situation about one word ("heard:hello") also passes half of it to the general one ("heard").
            val now = System.currentTimeMillis()
            learner.act(sign[0], sign[1], if (pat) 1000 else -1000, now)
            if (':' in sign[0]) learner.act(sign[0].substringBefore(':'), sign[1], if (pat) 500 else -500, now)
            if (pat) {
                if (sign[1] == "look-you") faceYou()
                firstTime("rewarded", "First reward: it ${bubble.text}, and you tapped. It will do that a little more often when this happens again.")
                prefs.edit().putBoolean("hint.rewarded", true).apply()
            }
        } else {
            // If it said this about a thing, a pat confirms the word for that thing and a poke corrects it.
            learner.marker(pat, bubble.text.split(" ").filter { it.isNotBlank() }, System.currentTimeMillis(), about = saidAbout[bubble.hash])
        }
        if (_ui.value.review?.hash == bubble.hash) reviewAnswer?.complete(Unit)
        drives.social -= 5.0
        drives.clamp()
        express(if (pat) Expression.HAPPY else Expression.FLINCH)
        publish()
    }

    /** A tap on the creature itself. */
    fun touched() = touch("tap")

    /** A long press on the creature itself. */
    fun held() = touch("hold")

    /**
     * A finger on the creature. How it feels is innate and comes from the
     * drives; what it learns is how each kind of touch usually feels. The same
     * touch again and again fades (it yawns); rest or a different touch brings
     * the response back.
     */
    private fun touch(gesture: String) = scope.launch {
        if (stopped()) return@launch
        val now = System.currentTimeMillis()
        if (drives.asleep) { express(Expression.SQUISH); return@launch }
        tick()
        userHere()
        if (takeCue(gesture, now)) { publish(); return@launch }
        faceYou()
        val felt = when {
            drives.stress > 60 -> -500L                                  // too much when tense
            drives.social > Settings.ZERO_TOUCH_WELCOME_ABOVE -> 1000L   // welcome when it wants company
            else -> 300L
        }
        val r = learner.touch(gesture, felt, now)
        // What it feels while it is with a thing rubs off on the thing, and on things like it.
        attending?.let { learner.feel(refOf(it.text), (felt * r.gain).toLong(), "touch", now) }
        express(when {
            r.gain < Settings.ZERO_BORED_BELOW -> Expression.YAWN
            r.valence < -0.2 -> Expression.FLINCH
            r.valence > 0.5 && r.gain > 0.5 -> Expression.HAPPY
            else -> Expression.SQUISH
        })
        if (now - lastTouchLogMs > 10_000) {
            lastTouchLogMs = now
            drives.social -= 3.0 * r.gain
            drives.clamp()
            record(EntryKind.TOUCH, "Touched ($gesture).")
        }
        if (r.gain >= 0.5 && now - lastTouchThoughtMs > 20_000 && thinking.tryLock()) {
            lastTouchThoughtMs = now
            try { respond("touched")?.let { express(it, voiced = true) }; publish() } finally { thinking.unlock() }
        }
    }

    /**
     * While it is looking to you about a new thing, a hold reassures and two quick taps warn:
     * the thing's feeling is set by your cue, and carries over to things like it.
     * Returns true when the touch was taken as a cue (or as the first of two taps).
     */
    private fun takeCue(gesture: String, now: Long): Boolean {
        val (item, until) = referencing ?: return false
        if (now > until || floor.none { it === item }) { referencing = null; return false }
        val soothe = gesture == "hold"
        if (!soothe) {
            referenceTaps += now
            referenceTaps.removeAll { now - it > 1500 }
            if (referenceTaps.size < 2) { express(Expression.BLIP); return true }
        }
        referencing = null
        val ref = refOf(item.text)
        learner.feel(ref, if (soothe) Settings.CUE_SOOTHE else Settings.CUE_ALARM, if (soothe) "soothed" else "alarmed", now)
        if (soothe) lookAt(item, "reassured") else { attending = null; drives.stress += 3.0; drives.clamp() }
        express(if (soothe) Expression.HAPPY else Expression.FLINCH)
        record(EntryKind.NOTE, if (soothe) "You reassured it about the ${plain(item)}." else "You warned it about the ${plain(item)}.")
        firstTime("cue", "It looked to you about the ${plain(item)} and took your cue: it ${if (soothe) "went to it" else "keeps clear of it"}. Things like it will feel the same.")
        return true
    }

    /**
     * A finger stirring the water. A slow swirl is innately pleasant (play), a hard flick startles.
     * Both habituate; what it learns is how each usually feels, and if swirls come to feel good
     * it drifts toward the finger that makes them.
     */
    fun stirred(fast: Boolean) = scope.launch {
        if (stopped()) return@launch
        tick()
        userHere()
        if (drives.asleep) { if (fast) express(Expression.SQUISH); return@launch }
        val now = System.currentTimeMillis()
        val gesture = if (fast) "flick" else "swirl"
        val felt = when {
            fast -> Settings.STIR_FLICK
            drives.stress > 60 -> 0L
            else -> Settings.STIR_SWIRL
        }
        val r = learner.touch(gesture, felt, now)
        if (fast) { drives.stress += 3.0 * r.gain; drives.clamp() }
        express(when {
            r.gain < Settings.ZERO_BORED_BELOW -> Expression.YAWN
            fast -> Expression.STARTLE
            r.valence > 0.3 -> Expression.HAPPY
            else -> Expression.CURIOUS
        })
        if (now - lastStirLogMs > 10_000) {
            lastStirLogMs = now
            record(EntryKind.TOUCH, if (fast) "A flick stirred the water hard." else "A finger swirled the water.")
        }
        if (!fast && r.gain >= 0.5 && Math.random() < 0.3 && thinking.tryLock()) {
            try { respond("stirred")?.let { express(it, voiced = true) } } finally { thinking.unlock() }
        }
        publish()
    }

    private fun shaken() {
        if (drives.asleep || stopped()) return
        val gain = learner.sense("shake", System.currentTimeMillis())
        // A fright while it is with a thing makes it wary of the thing, and of things like it.
        attending?.let { learner.feel(refOf(it.text), (-1000 * gain).toLong(), "shake", System.currentTimeMillis()) }
        // A shake it has felt many times in a row stops being startling.
        express(if (gain < Settings.ZERO_BORED_BELOW) Expression.LOOK else Expression.STARTLE)
        drives.stress += 3.0 * gain
        drives.clamp()
        record(EntryKind.SHAKE, "The phone was shaken.")
        if (gain >= 0.5 && thinking.tryLock()) {
            try { respond("shaken")?.let { express(it, voiced = true) }; publish() } finally { thinking.unlock() }
        }
    }

    /**
     * Its body or tail came against a thing in the tank. It turns to the thing, and the
     * touch itself is felt in the body: a spiky thing pricks, a soft one is a comfort
     * (more so when it is tired or tense), anything else is just there. Those are
     * innate, like the feel of a touch; what it learns is which things, and which
     * features, usually feel that way, so it can come to keep clear of spiky things
     * without being told what spiky is.
     */
    fun bumped(itemHash: String) = scope.launch {
        if (stopped() || drives.asleep) return@launch
        val item = floor.firstOrNull { it.hash == itemHash } ?: return@launch
        val now = System.currentTimeMillis()
        tick()
        val ref = refOf(item.text)
        attending = item
        learner.attend(ref, "contact", now)
        val felt = when {
            "shape:1" in item.props -> Settings.TANK_PRICK
            "soft:1" in item.props -> if (drives.energy < 40 || drives.stress > 40) Settings.TANK_SOFT_COMFORT else Settings.TANK_SOFT_PLAIN
            else -> 0L
        }
        if (felt != 0L) learner.feel(ref, felt, "contact", now)
        if (felt < 0) { drives.stress += 2.0; drives.clamp() }
        // Not what it expected of a thing like this: a double take, and it keeps going back to it.
        val surprised = felt != 0L && learner.surprise(ref) >= Settings.SURPRISE_SHOWS
        express(when {
            surprised -> Expression.STARTLE
            felt < 0 -> Expression.FLINCH
            felt > 0 -> Expression.SQUISH
            else -> Expression.LOOK
        })
        if (surprised) {
            record(EntryKind.SIGN, "did a double take at the ${plain(item)}", ref = "sign:surprised|double-take")
            firstTime("surprise", "First surprise: the ${plain(item)} ${if (felt < 0) "pricked" else "comforted"} it, not what it expected of a thing like that. It will keep going back to it for a while.")
            scope.launch { delay(900); express(Expression.CURIOUS) }
        }
        record(EntryKind.CONTACT, when {
            felt < 0 -> "Pricked itself on \"${item.text.take(60)}\"."
            felt > 0 -> "Leaned against \"${item.text.take(60)}\"."
            else -> "Brushed against \"${item.text.take(60)}\"."
        }, ref)
        publish()
    }

    /**
     * The tank was tipped or rocked. Both are bare stimuli it habituates to. Rocking
     * when it is tired settles it a little (innate, as for a baby); a tip it has not
     * felt for a while makes it look about.
     */
    private fun moved(how: String) {
        if (drives.asleep || stopped()) return
        val gain = learner.sense(how, System.currentTimeMillis())
        if (how == "rock" && drives.energy < 45) {
            drives.stress -= 3.0 * gain
            drives.clamp()
            express(Expression.YAWN)
        } else if (gain >= 0.5) express(Expression.LOOK)
        record(EntryKind.MOTION, if (how == "rock") "The tank was rocked." else "The tank tipped.")
        publish()
    }

    /** Double-tap on something it said. It has no idea what "why" is: it only notices the attention and tries again. */
    fun why(bubble: Bubble) = scope.launch {
        if (stopped()) return@launch
        if (drives.asleep || reviewing) return@launch
        record(EntryKind.WHY, bubble.text, ref = bubble.hash)
        express(Expression.CURIOUS)
        thinking.withLock { respond("heard", bubble.hash)?.let { express(it, voiced = true) }; publish() }
    }

    /**
     * Naming: the user taps a thing on the floor and gives one word for it. The
     * tap draws its eyes to the thing, so the word binds to it. About five of
     * these and it understands the word; after a night it can say it.
     */
    fun name(itemHash: String, word: String) = scope.launch {
        if (stopped()) return@launch
        if (drives.asleep || reviewing) return@launch
        val item = floor.firstOrNull { it.hash == itemHash } ?: return@launch
        val w = WordBook.tokens(word).firstOrNull() ?: return@launch
        userHere()
        prefs.edit().putBoolean("hint.named", true).apply()
        val said = record(EntryKind.NAMING, w, ref = item.hash)
        thinking.withLock {
            lookAt(item, "pointed")
            val heard = learner.hear(listOf(w), present(), refOf(item.text), "naming", System.currentTimeMillis(), learningGain())
            afterHearing(heard, said.hash, turn = false, word = w)
        }
    }

    /** What its body does after hearing words. */
    private fun afterHearing(heard: HeardResult, replyTo: String, turn: Boolean = true, word: String? = null) {
        // Comprehension shows in the body: a word it understands turns it toward the thing (or to you).
        val toYou = turn && heard.lookAt == YOU
        val target = if (turn && !toYou) heard.lookAt?.let { ref -> floor.firstOrNull { refOf(it.text) == ref } } else null
        if (target != null) lookAt(target, "word")
        if (toYou) faceYou()
        if (target != null && heard.generalised) {
            val w = word ?: ""
            record(EntryKind.NOTE, "Used \"$w\" for something new: the ${plain(target)}.")
            firstTime("kind", "First word for a kind of thing: you said \"$w\" and it turned to the ${plain(target)}, which it had never heard called that. To it, \"$w\" means ${learner.meaningOf(w)?.let { describeMeaning(it) } ?: "a kind of thing"}.")
        }
        // Half understood: it glances at what the word half means, without turning.
        val glanced = if (turn) heard.glance else null
        if (glanced == YOU) faceYou(Settings.GLANCE_MS)
        else glanced?.let { ref -> floor.firstOrNull { refOf(it.text) == ref } }?.let { glance = it.hash to System.currentTimeMillis() + Settings.GLANCE_MS; scope.launch { delay(Settings.GLANCE_MS + 50); publish() } }
        if (heard.newlyUnderstood.isNotEmpty()) {
            record(EntryKind.NOTE, "Understands now: ${heard.newlyUnderstood.joinToString(", ")}")
            val w = heard.newlyUnderstood.first()
            val times = learner.wordInfo(w)?.second ?: 0
            val about = learner.meaningOf(w)?.let { describeMeaning(it) } ?: "something"
            firstTime("understood", "First word understood: \"$w\" means $about to it, after hearing it $times times. It can say it after a sleep.")
        }
        if (heard.lost.isNotEmpty()) record(EntryKind.NOTE, "No longer sure of: ${heard.lost.joinToString(", ")}")
        // Spoken to: it may show that it noticed (and that can be rewarded), or carry on as it was.
        val shown = respond(if (word != null) "heard:$word" else "heard", replyTo)
        express(when {
            heard.newlyUnderstood.isNotEmpty() -> Expression.EXCITED
            target != null || toYou -> Expression.HAPPY
            heard.lost.isNotEmpty() -> Expression.LOOK            // it looks from one thing to another: unsure
            glanced != null -> Expression.CURIOUS
            else -> shown ?: Expression.LOOK
        })
        publish()
    }

    /**
     * Tuck in. First the bedtime review: it replays a few of the day's unmarked
     * sounds one at a time, and each can be patted, poked, or left to pass.
     * Then it sleeps. A full night is when understood words settle.
     */
    fun tuckIn() = scope.launch {
        if (stopped()) return@launch
        tick()
        if (drives.asleep || reviewing) return@launch
        reviewing = true
        try {
            thinking.withLock {
                val recent = transcript.recent(500)
                val since = recent.lastOrNull { it.kind == EntryKind.WAKE }?.timeMs ?: (System.currentTimeMillis() - 18 * 3_600_000L)
                val marked = recent.filter { it.kind == EntryKind.PAT || it.kind == EntryKind.POKE }.mapNotNull { it.ref }.toSet()
                val picks = recent.filter { it.kind in SPOKEN && it.timeMs > since && it.hash !in marked }
                    .shuffled().take(Settings.REVIEW_THOUGHTS)
                telemetry.mindState = "bedtime"
                for (e in picks) {
                    val answer = CompletableDeferred<Unit>()
                    reviewAnswer = answer
                    _ui.value = _ui.value.copy(review = Bubble(e.hash, e.text, e.kind, null, System.currentTimeMillis()), mind = "bedtime")
                    express(Expression.BLIP)
                    withTimeoutOrNull(Settings.REVIEW_SECONDS * 1000) { answer.await() }
                    delay(700)
                }
            }
        } finally {
            reviewAnswer = null
            reviewing = false
            _ui.value = _ui.value.copy(review = null)
        }
        express(Expression.YAWN)
        attending = null
        drives.asleep = true
        drives.sleptAtMs = System.currentTimeMillis()
        record(EntryKind.TUCK_IN, "Tucked in.")
        telemetry.mindState = "asleep"
        publish()
    }

    fun wake() = scope.launch {
        if (stopped()) return@launch
        tick()
        if (!drives.asleep) return@launch
        val hours = (System.currentTimeMillis() - drives.sleptAtMs) / 3_600_000.0
        val full = hours >= Settings.FULL_NIGHT_HOURS
        val today = java.time.LocalDate.now().toString()
        val nap = !full && hours * 60 >= Settings.NAP_MINUTES && prefs.getString("napDay", "") != today
        drives.asleep = false
        var newWords = emptyList<String>()
        if (full) {
            drives.stress -= Settings.FULL_NIGHT_STRESS_DROP
            nights++
            prefs.edit().putInt("nights", nights).apply()
            // Sleep settling: words it understood can be said from this morning on.
            newWords = learner.night(System.currentTimeMillis())
        } else if (nap) {
            // A nap settles a word or two (once a day). It is not a night: it does not age.
            newWords = learner.nap(System.currentTimeMillis())
            if (newWords.isNotEmpty()) prefs.edit().putString("napDay", today).apply()
        } else if (hours * 60 < Settings.NAP_MINUTES) {
            drives.stress += Settings.INTERRUPTED_NIGHT_STRESS
        }
        drives.clamp()
        telemetry.mindState = "resting"
        record(EntryKind.WAKE, when {
            full -> "Woke after a full night (night $nights)."
            nap || hours * 60 >= Settings.NAP_MINUTES -> "Woke from a nap (%.0f min).".format(hours * 60)
            else -> "Woken early (%.1f h). Groggy.".format(hours)
        })
        express(if (full || nap) Expression.EXCITED else Expression.YAWN)
        if (newWords.isNotEmpty()) {
            record(EntryKind.NOTE, "Woke up able to say ${newWords.size} new word(s)${if (nap) " after a nap" else ""}: ${newWords.joinToString(", ")}")
            if (nap) firstTime("nap", "First nap word: ${newWords.joinToString(", ")} settled while it napped. A full night settles up to 8.")
        }
        if (full) BODY_STEPS[nights]?.let { record(EntryKind.NOTE, "Grew overnight: $it"); showCard("Night $nights: $it") }
        // It wakes facing you, and may greet you with a word it has for you.
        if (full || nap) scope.launch {
            delay(1500)
            thinking.withLock {
                if (drives.asleep) return@withLock
                faceYou()
                respond("woke")?.let { express(it, voiced = true) }
                publish()
            }
        }
        publish()
    }

    /**
     * The first touch on the glass. A new creature is a faint cloud until then;
     * now it gathers itself into its body and, once formed, looks at you.
     */
    fun meet() = scope.launch {
        if (met || stopped()) return@launch
        met = true
        prefs.edit().putBoolean("met", true).apply()
        userHere()
        record(EntryKind.NOTE, "Gathered itself together.")
        publish()
        delay(Settings.ARRIVAL_SECONDS * 1000L)
        thinking.withLock {
            if (drives.asleep) return@withLock
            faceYou()
            val key = learner.sign("met", listOf("look-you"), rng, System.currentTimeMillis())
            SIGNS[key]?.let { record(EntryKind.SIGN, it.first, ref = "sign:met|$key"); express(it.second, voiced = true) }
            publish()
        }
    }

    // ---------------------------------------------------------------- living

    /** One idle moment: often just a movement and a small sound, sometimes it looks at a thing and makes a sound. */
    private suspend fun idleMoment() {
        tick()
        attending = null
        if (!met) { express(Expression.LOOK); publish(); return }   // a faint cloud drifting: no lines yet
        val notice = pickNotice()
        val urgent = notice.kind == EntryKind.WANT
        val away = System.currentTimeMillis() - lastUserMs > Settings.ACTIVE_SECONDS * 1000
        if (!urgent && ((notice.item == null && Math.random() < Settings.WORDLESS_CHANCE) || (away && Math.random() > Settings.IDLE_SIGN_AWAY_CHANCE))) {
            express(wordlessMood())
            publish()
            return
        }
        thinking.withLock { thought(notice) }
    }

    /** What the body does when it has nothing to say. */
    private fun wordlessMood(): Expression = when {
        drives.energy < 30 -> Expression.YAWN
        drives.social > Settings.SOCIAL_WANT_THRESHOLD -> Expression.DROOP
        drives.stress > 50 -> Expression.FLINCH
        drives.curiosity > 55 -> Expression.LOOK
        else -> listOf(Expression.LOOK, Expression.BLIP, Expression.LOOK).random()
    }

    /** Choose the one thing it notices right now. Every option is something real. */
    private fun pickNotice(): Notice {
        // A drive at an extreme comes first: it says what it wants, at most once an hour.
        val lastWant = transcript.recent(200).lastOrNull { it.kind == EntryKind.WANT }?.timeMs ?: 0L
        // A want that came out blank or as a repeat is not logged, so it is retried, but only
        // every few minutes: otherwise every idle moment would be a wasted burst.
        val nowMs = System.currentTimeMillis()
        if (nowMs - lastWant > 60 * 60_000L && nowMs - lastWantTryMs > 5 * 60_000L) {
            val want = when {
                drives.social > Settings.SOCIAL_WANT_THRESHOLD -> "nobody has come for a long time. it wants company" to "reached toward you"
                drives.energy < 20 -> "it is very heavy and wants sleep" to "sagged, heavy-eyed"
                drives.curiosity < 15 -> "nothing new for a long time. it wants something new" to "looked about, restless"
                else -> null
            }
            if (want != null) {
                lastWantTryMs = nowMs
                return Notice(want.first, EntryKind.WANT, show = want.second)
            }
        }

        val options = mutableListOf<Notice>()
        // Curiosity decides whether it bothers with the floor.
        if (floor.isNotEmpty() && Math.random() * 100 < drives.curiosity + 20) {
            // It goes for whatever is still most novel to it; a familiar thing holds less interest.
            val nowLook = System.currentTimeMillis()
            // It is drawn to what it likes and keeps away from what it fears.
            val early = floor.take(Settings.EARLY_THINGS).toSet().takeIf { prefs.getInt("thingsEver", 0) <= Settings.EARLY_THINGS + 1 } ?: emptySet()
            val item = floor.maxByOrNull { learner.novelty(refOf(it.text), nowLook) + learner.liking(refOf(it.text)) +
                (if (it in early && it.looks < 10) Settings.EARLY_THING_NOVELTY else 0.0) }!!
            options += Notice("looked at a thing: \"${item.text.take(80)}\"", item = item, weight = 4)
        }
        senses.lightWord()?.let { now ->
            // the light as a bare stimulus, logged with its time so a daily rhythm can be learned later
            if (lastLight != now) learner.sense("light:$now", System.currentTimeMillis())
            if (lastLight != null && lastLight != now) options += Notice("the light changed. now it is $now", weight = 5)
            else options += Notice("the light is $now")
            lastLight = now
        }
        telemetry.latest?.let { r ->
            if (r.batteryTempC >= 37) options += Notice("it is hot here", weight = 3)
            else if (r.batteryTempC in 1.0..20.0) options += Notice("it is cold here", weight = 2)
            if (r.charging) options += Notice("a warm hum flows in from below")
        }
        options += Notice("nothing new. it is quiet")

        val fresh = options.filter { it.text != lastNotice }.ifEmpty { options }
        var roll = (Math.random() * fresh.sumOf { it.weight }).toInt()
        val chosen = fresh.first { roll -= it.weight; roll < 0 }
        lastNotice = chosen.text
        return chosen
    }

    /**
     * One moment of attention and one sound. If the notice is a thing on the
     * floor it turns to it (and stays on it until its next idle moment), then
     * says its word for it if it has one, or shows a sign.
     * Must be called holding [thinking].
     */
    private fun thought(notice: Notice, replyTo: String? = null) {
        tick()
        if (drives.asleep) return   // it was tucked in while this moment waited its turn
        var novelty = 0.0
        var liking = 0.0
        notice.item?.let { novelty = lookAt(it, "own"); liking = learner.liking(refOf(it.text)) }
        if (liking < -Settings.ZERO_FEELING_SHOWS) { drives.stress += 2.0; drives.clamp() }
        val shown: Expression?
        if (notice.show != null) {
            // A want is not a choice: its body shows the drive, and the line says what it did.
            record(EntryKind.WANT, notice.show)
            shown = if (drives.energy < 20) Expression.YAWN else if (drives.social > Settings.SOCIAL_WANT_THRESHOLD) Expression.DROOP else Expression.LOOK
        } else shown = respond(if (notice.item != null) "thing" else "idle", replyTo)
        express(when {
            shown == Expression.EXCITED && lastWasWord -> Expression.EXCITED   // it said a real word
            liking < -Settings.ZERO_FEELING_SHOWS -> Expression.FLINCH   // something it has come to fear
            liking > Settings.ZERO_FEELING_SHOWS -> Expression.HAPPY     // something it has come to like
            shown != null -> shown
            novelty > 0.6 -> Expression.CURIOUS         // something still new to it
            else -> Expression.BLIP
        })
        // Things stay until the user takes them out; a familiar one just holds less interest.
        notice.item?.let { saveFloor() }
        publish()
    }

    /** It turns to a thing. Returns how novel the thing still was. */
    private fun lookAt(item: FloorItem, cause: String): Double {
        attending = item
        facingYouUntil = 0L
        item.looks++
        thingNames[refOf(item.text)] = item.text
        return learner.attend(refOf(item.text), cause, System.currentTimeMillis())
    }

    private var lastWasWord = false

    /**
     * Its answer to a moment. If it is looking at a thing it has a word for, it
     * usually says the word. Otherwise it never makes a nonsense sound: it
     * picks one of the signs for this situation (leaning toward what was
     * rewarded there before), or does nothing. A sign rises as a line the
     * user can tap to reward or hold to discourage.
     * Returns the movement to show, or null if it did nothing.
     */
    private fun respond(ctx: String, replyTo: String? = null): Expression? {
        val now = System.currentTimeMillis()
        lastWasWord = false
        val about = attendedRef()
        val word = learner.say(about, rng, now)
        if (word != null) {
            val entry = record(EntryKind.TALK_OUT, word, ref = replyTo ?: attending?.hash)
            about?.let { saidAbout[entry.hash] = it; if (saidAbout.size > 200) saidAbout.clear() }
            lastWasWord = true
            firstTime("said", "First word said: \"$word\"${if (about == YOU) " to you" else ""}. Tap it to reward, hold if it got it wrong.")
            return Expression.EXCITED
        }
        val base = ctx.substringBefore(':')
        val options = signsFor(base)
        val key = if (base != ctx) learner.signIn(ctx, base, options, rng, now) else learner.sign(ctx, options, rng, now)
        val sign = SIGNS[key] ?: return null   // "none": it carries on as it was
        record(EntryKind.SIGN, sign.first, ref = "sign:$ctx|$key")
        if (key == "look-you") faceYou()
        return sign.second
    }

    /** Rest between idle moments, longer when the phone is warm, paused when it is hot. */
    private suspend fun restBetweenBursts() {
        publish()
        var restMs = Settings.ZERO_REST_SECONDS * 1000
        while (true) {
            val status = telemetry.thermalStatus()
            when {
                status >= Settings.PAUSE_AT_THERMAL_STATUS -> { telemetry.mindState = "cooling"; delay(30_000); continue }
                status >= 1 -> restMs *= Settings.WARM_REST_MULTIPLIER
            }
            break
        }
        if (telemetry.mindState == "cooling") telemetry.mindState = if (drives.asleep) "asleep" else "resting"
        delay(restMs)
    }

    /**
     * The body's one door. A reflex shows at once; a reaction waits until the
     * body is free rather than cutting off what is playing; an idle movement
     * is dropped if the body is busy. [voiced] is for a sound it is making:
     * that is never dropped, only delayed.
     */
    private fun express(e: Expression, voiced: Boolean = false) {
        val now = System.nanoTime() / 1_000_000
        val layer = ExpressionLayers.layerOf(e).let { if (voiced && it == ExpressionLayers.Layer.IDLE) ExpressionLayers.Layer.REACTION else it }
        when (val d = layers.request(e, now, layer)) {
            ExpressionLayers.Decision.Show -> _expressions.tryEmit(e)
            is ExpressionLayers.Decision.Held -> scope.launch {
                delay(d.waitMs + 20)
                layers.release(System.nanoTime() / 1_000_000)?.let { _expressions.tryEmit(it) }
            }
            ExpressionLayers.Decision.Dropped -> {}
        }
    }

    // ---------------------------------------------------------------- memory trouble

    /** True (and the screen is told why) while the creature is held still. */
    private fun stopped(): Boolean {
        if (trouble == null) return false
        publish()
        return true
    }

    /** Opens its memory again. For a failed save this is the recovery: everything that was saved comes back. */
    fun retryMemory() = scope.launch {
        if (trouble == null) return@launch
        runCatching { learner.close() }
        learnerError = null
        learner = openLearner()
        if (trouble == null) learnerNote = "Its memory was opened again at ${java.util.Date()} after a problem."
        publish()
    }

    /**
     * The user's own decision to begin a new creature when the old one's
     * memory cannot be opened. The old log and its anchor are set aside under
     * new names, never deleted.
     */
    fun startOver() = scope.launch {
        if (learnerError == null) return@launch
        val stamp = System.currentTimeMillis()
        val log = logFile()
        val anchor = dev.nurture.zero.Anchor.fileFor(log)
        val asideLog = File(context.filesDir, "zero-events.set-aside-$stamp.jsonl")
        if (log.exists() && !log.renameTo(asideLog)) { publish(); return@launch }
        if (anchor.exists() && !anchor.renameTo(File(asideLog.path + ".anchor"))) { publish(); return@launch }
        val why = learnerError
        learnerError = null
        learner = openLearner()
        if (learnerError == null) {
            learnerNote = "A new creature was started by the user. The old memory was set aside as ${asideLog.name}. Reason: $why"
            nights = 0
            prefs.edit().putInt("nights", 0).apply()
            floor.clear(); saveFloor()
            record(EntryKind.NOTE, "A new creature was started. The old memory was set aside.")
        }
        publish()
    }

    /**
     * Takes back the last word lesson of this session (a word said or a thing
     * named by mistake). The lesson stays in the log; a new event marks it as
     * taken back and the mind is rebuilt without it.
     */
    fun takeBackLastWord() = scope.launch {
        if (stopped()) return@launch
        val lesson = learner.lastLesson ?: return@launch
        thinking.withLock {
            if (learner.retract(lesson.seq, "the user took it back", System.currentTimeMillis())) {
                record(EntryKind.NOTE, "Took back the last word lesson: ${lesson.strs("forms").joinToString(" ")}")
                express(Expression.CURIOUS)
            }
        }
        publish()
    }

    /** The words of the last lesson that can still be taken back, for the science kit. Null if there is none. */
    fun lastLessonWords(): String? = learner.lastLesson?.strs("forms")?.joinToString(" ")

    // ---------------------------------------------------------------- pacing helpers

    /** The things present to it: everything on the floor, and you. */
    private fun present(): List<String> = (floor.map { refOf(it.text) } + YOU).distinct()

    /** What it is attending to right now: you (for a few seconds after it looks at you), a thing, or nothing. */
    private fun attendedRef(): String? =
        if (System.currentTimeMillis() < facingYouUntil) YOU else attending?.let { refOf(it.text) }

    /** It turns to face you for [ms]; words said meanwhile are about you. */
    private fun faceYou(ms: Long = Settings.FACING_YOU_SECONDS * 1000) {
        facingYouUntil = System.currentTimeMillis() + ms
        attending = null
        scope.launch { delay(ms + 50); publish() }
    }

    /** The user did something: it counts as present for a while, and has met the creature. */
    private fun userHere() {
        lastUserMs = System.currentTimeMillis()
        if (!met) meet()
    }

    /** How ready it is to learn right now, from its drives (research note 04): never below a quarter. In thousandths. */
    private fun learningGain(): Long {
        val e = 0.4 + 0.6 * drives.energy / 100.0
        val c = 0.5 + 0.5 * drives.curiosity / 100.0
        val s = 1.0 - 0.7 * drives.stress / 100.0
        return ((e * c * s).coerceIn(Settings.LEARN_GAIN_FLOOR, 1.0) * 1000).toLong()
    }

    /** A word's meaning in plain words: a thing's name, you, or a kind ("round, blue things"). */
    private fun describeMeaning(m: String): String = when {
        m == YOU -> "you"
        m.startsWith(dev.nurture.zero.KIND) -> Things.describe(m.removePrefix(dev.nurture.zero.KIND).split(",")).ifEmpty { "a kind of thing" }.let { "$it things" }
        else -> "the " + thingName(m).substringBefore(" (")
    }

    private fun plain(item: FloorItem) = item.text.substringBefore(" (")

    /** The signs it can choose from in [base], fewer when it is young. */
    private fun signsFor(base: String): List<String> =
        (SIGNS_FOR[base] ?: SIGNS_FOR.getValue("idle")) + (if (nights >= Settings.SIGNS_WIDEN_AT_NIGHT) SIGNS_LATER[base].orEmpty() else emptyList())

    /** A milestone: recorded in the diary and shown as a card, only the first time. */
    private fun firstTime(key: String, text: String) {
        if (prefs.getBoolean("first.$key", false)) return
        prefs.edit().putBoolean("first.$key", true).apply()
        record(EntryKind.NOTE, "Milestone: $text")
        showCard(text)
    }

    private fun showCard(text: String) {
        card = Card(System.currentTimeMillis(), text)
        publish()
    }

    /** One plain hint at a time for a new user; each goes for good once it has been done. */
    private fun hint(): String? = when {
        !met -> "Touch the glass."
        drives.asleep -> null
        referencing?.let { it.second > System.currentTimeMillis() } == true ->
            "It is looking to you about the new thing. Hold it to reassure, or tap it twice quickly to warn."
        !prefs.getBoolean("hint.rewarded", false) -> "When a line rises, tap it to reward it, or hold it to discourage."
        learner.understands() == 0 -> "Say hello while it is looking at you."
        !prefs.getBoolean("hint.named", false) && floor.isNotEmpty() -> "Tap a thing and give it a word."
        else -> null
    }

    // ---------------------------------------------------------------- state

    private fun tick() {
        drives.advanceTo(System.currentTimeMillis())
        prefs.edit().putString("drives", drives.toJson()).apply()
    }

    private fun record(kind: EntryKind, text: String, ref: String? = null): Entry {
        tick()
        return transcript.append(kind, text, drives, ref)
    }

    private fun publish(mind: String? = null) {
        tick()
        val shown = SPOKEN
        val recent = transcript.recent(60)
        val tags = recent.filter { it.kind == EntryKind.PAT || it.kind == EntryKind.POKE }
            .associate { it.ref to if (it.kind == EntryKind.PAT) "pat" else "poke" }
        val bubbles = recent.filter { it.kind in shown }.takeLast(3)
            .map { Bubble(it.hash, it.text, it.kind, tags[it.hash], it.timeMs) }
        val heard = recent.lastOrNull { it.kind == EntryKind.TALK_IN || it.kind == EntryKind.CORRECTION }?.let { Bubble(it.hash, it.text, it.kind, null, it.timeMs) }
        _ui.value = _ui.value.copy(
            bubbles = bubbles,
            heard = heard,
            floor = floor.toList(),
            lookingAt = attending?.hash,
            feelings = floor.associate { it.hash to runCatching { learner.liking(refOf(it.text)) }.getOrDefault(0.0) },
            mind = mind ?: when {
                learnerError != null -> "cannot open its memory"
                learner.fault != null -> "cannot save: not learning"
                drives.asleep -> "asleep"
                else -> telemetry.mindState
            },
            trouble = trouble,
            asleep = drives.asleep,
            brainName = "near-zero learner",
            met = met,
            facingYou = System.currentTimeMillis() < facingYouUntil && !drives.asleep,
            glanceAt = glance?.takeIf { it.second > System.currentTimeMillis() }?.first,
            card = card,
            hint = hint(),
            likedHue = runCatching { learner.favourite("hue") }.getOrNull(),
            likesSwirl = runCatching { (learner.mind.touch["swirl"]?.valence ?: 0.0) > Settings.ZERO_FEELING_SHOWS }.getOrDefault(false),
        )
        // First like and first fear, from what its body now shows.
        val fs = _ui.value.feelings
        floor.firstOrNull { (fs[it.hash] ?: 0.0) > Settings.ZERO_FEELING_SHOWS }?.let {
            firstTime("like", "First like: it has come to like the ${it.text.substringBefore(" (")}, and things that share its features.")
        }
        floor.firstOrNull { (fs[it.hash] ?: 0.0) < -Settings.ZERO_FEELING_SHOWS }?.let {
            firstTime("fear", "First fear: it keeps clear of the ${it.text.substringBefore(" (")}, and things that share its features.")
        }
    }

    private fun loadFloor(): MutableList<FloorItem> {
        val arr = runCatching { JSONArray(prefs.getString("floor", "[]")) }.getOrNull() ?: JSONArray()
        return MutableList(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            val p = o.optJSONArray("props") ?: JSONArray()
            FloorItem(o.getString("hash"), o.getString("text"), o.optInt("looks"), List(p.length()) { p.getString(it) })
        }
    }

    private fun saveFloor() {
        val arr = JSONArray()
        floor.forEach { arr.put(JSONObject().put("hash", it.hash).put("text", it.text).put("looks", it.looks).put("props", JSONArray(it.props))) }
        prefs.edit().putString("floor", arr.toString()).apply()
    }

    /** How it feels about each thing on the floor right now, for the science kit. */
    fun floorReport(): String = _ui.value.floor.joinToString("\n") { "%s  %+.2f".format(it.text, learner.liking(refOf(it.text))) }

    /** The name the science kit shows for a thing id. */
    fun thingName(ref: String): String = thingNames[ref] ?: ref

    private fun logFile() = File(context.filesDir, "zero-events.jsonl")

    /**
     * Opens the learner's event log, checking every line and checking that it
     * is this creature's own. A log that fails is never used, never deleted
     * and never replaced by a new creature on its own: the reason is kept in
     * [learnerError], the creature is held still, and the user decides
     * ([retryMemory] or [startOver]). Until then the learner is an empty
     * stand-in that lives in memory and saves nothing.
     */
    private fun openLearner(): Learner {
        return try {
            Learner.open(logFile(), nowMs = System.currentTimeMillis())
        } catch (e: LogCorrupt) {
            learnerError = "Its memory failed its check. ${e.message}."
            Learner.open(null)
        } catch (e: LogRefused) {
            learnerError = e.message
            Learner.open(null)
        } catch (e: java.io.IOException) {
            learnerError = "Its memory could not be read (${e.message})."
            Learner.open(null)
        }
    }

    private companion object {
        /**
         * A thing's id as the creature gets it: opaque, and the same every time
         * the same text is dropped in. It carries nothing readable.
         */
        fun refOf(text: String): String = "thing:" + Canon.sha256(text.trim().lowercase()).take(12)

        /** The kinds of transcript entry that are the creature making a sound. */
        val SPOKEN = setOf(EntryKind.THOUGHT, EntryKind.TALK_OUT, EntryKind.WANT, EntryKind.SIGN)

        /** Everything its body can say without words: the line shown for it, and the movement. */
        val SIGNS = mapOf(
            "look-you" to ("looked at you" to Expression.PERK),
            "tilt" to ("tilted its head" to Expression.CURIOUS),
            "wiggle" to ("wiggled" to Expression.HAPPY),
            "hop" to ("hopped" to Expression.EXCITED),
            "peek" to ("looked around" to Expression.LOOK),
            "sigh" to ("sighed" to Expression.DROOP),
            "shrink" to ("shrank back" to Expression.FLINCH),
        )

        /**
         * Which signs it can choose from in each situation. "none" is doing nothing.
         * All start equally likely; rewards change that, one situation at a time.
         */
        val SIGNS_FOR = mapOf(
            "heard" to listOf("look-you", "peek", "none"),
            "touched" to listOf("look-you", "wiggle", "shrink"),
            "shaken" to listOf("look-you", "shrink", "none"),
            "thing" to listOf("tilt", "peek", "look-you"),
            "idle" to listOf("look-you", "peek", "sigh", "none"),
            "woke" to listOf("look-you", "wiggle", "none"),
            "stirred" to listOf("look-you", "wiggle", "none"),
        )

        /** Signs that join in from night [Settings.SIGNS_WIDEN_AT_NIGHT]: its repertoire grows with age, not with care. */
        val SIGNS_LATER = mapOf(
            "heard" to listOf("tilt"),
            "touched" to listOf("hop"),
            "shaken" to listOf("peek"),
            "thing" to listOf("hop"),
            "idle" to listOf("wiggle"),
            "woke" to listOf("hop"),
            "stirred" to listOf("hop"),
        )

        /** The user, as a referent: words said while it faces you come to mean you. */
        const val YOU = "you"

        /** What grows each night of the first week, by night. Growth comes with nights slept, never with care given. */
        val BODY_STEPS = mapOf(
            1 to "its tail is a little longer.",
            2 to "a tint of the colour it likes best has come into its ink.",
            3 to "its ink is finer and more detailed.",
            4 to "it has new ways to answer (a tilt, a hop, a wiggle).",
            5 to "it is a little bigger.",
            6 to "its edges curl and wisp more.",
            7 to "its ink is finer again.",
            14 to "its ink is at its finest.",
        )
    }
}
