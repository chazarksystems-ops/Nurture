package dev.nurture.pt1.life

import android.content.Context
import dev.nurture.pt1.Settings
import dev.nurture.pt1.body.Expression
import dev.nurture.pt1.body.Senses
import dev.nurture.pt1.brain.Brain
import dev.nurture.pt1.brain.ChatMsg
import dev.nurture.pt1.brain.CreatureSpeech
import dev.nurture.pt1.brain.LlamaBrain
import dev.nurture.pt1.brain.StubBrain
import dev.nurture.pt1.memory.MemoryGraph
import dev.nurture.pt1.memory.StubMemoryGraph
import dev.nurture.pt1.telemetry.TelemetryLogger
import kotlinx.coroutines.CancellationException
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A thought on screen. [hash] points at its transcript entry. */
data class Bubble(val hash: String, val text: String, val kind: EntryKind, val tag: String? = null, val timeMs: Long = 0L)

/** Something dropped into the terrarium and how often the creature has looked at it. */
data class FloorItem(val hash: String, val text: String, var looks: Int = 0)

data class UiState(
    val bubbles: List<Bubble> = emptyList(),
    /** The last thing the user said to it. */
    val heard: Bubble? = null,
    val floor: List<FloorItem> = emptyList(),
    /** Hash of the floor item it is looking at right now. */
    val lookingAt: String? = null,
    /** Bedtime review: the thought it is replaying for a pat or a poke. */
    val review: Bubble? = null,
    /** Text still being generated. */
    val live: String? = null,
    val mind: String = "waking",
    val asleep: Boolean = false,
    val brainName: String = "",
)

/** One thing the creature notices: the only input a thought ever gets. */
private data class Notice(
    val text: String,
    val kind: EntryKind = EntryKind.THOUGHT,
    val item: FloorItem? = null,
    val weight: Int = 1,
)

/**
 * The creature: drives, senses, transcript, mind and floor, and the
 * burst-and-rest loop. It thinks only while the app is open.
 *
 * It is built to be a creature and not a chatbot:
 *  - it is told only what it can really sense (drives, light, warmth, motion,
 *    touch, and what the user gives it), one thing at a time;
 *  - its words are held to a short lowercase fragment by a grammar;
 *  - about half its idle moments have no words at all, only body and sound;
 *  - anything it has already said is dropped.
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
    /** Teaching layer 1: the words it knows. */
    val wordBook = WordBook(File(context.filesDir, "wordbook.json"))
    val modelsDir: File = File(context.getExternalFilesDir(null) ?: context.filesDir, "models").apply { mkdirs() }

    @Volatile var brain: Brain = StubBrain()
        private set

    /** Full nights slept: the creature's age. */
    var nights: Int = prefs.getInt("nights", 0)
        private set

    /** How many words it can string together at its current age. */
    val wordLimit: Int
        get() = (Settings.WORDS_AT_BIRTH + nights * Settings.WORDS_PER_NIGHT).coerceAtMost(Settings.WORDS_MAX)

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
    /** What each recent thought was about, so "why?" can point back at it. */
    private val noticeOf = HashMap<String, String>()
    /** Naming game: the thought that was a try at a word, and the word. */
    private val namingTries = HashMap<String, String>()
    private var reviewing = false
    private var reviewAnswer: CompletableDeferred<Unit>? = null
    private var lastWantTryMs = 0L

    // ---------------------------------------------------------------- lifecycle

    /** Called when the screen comes up: load the model if there is one, then live in bursts. */
    fun onOpen() {
        telemetry.start(scope)
        senses.onShake = { scope.launch { shaken() } }
        senses.start()
        if (loop?.isActive == true) return
        telemetry.mindState = if (drives.asleep) "asleep" else "resting"
        loop = scope.launch {
            if (brain is StubBrain) loadModelIfPresent()
            tick()
            if (drives.hibernating) {
                drives.hibernating = false
                record(EntryKind.WAKE, "Came out of hibernation.")
            }
            publish()
            delay(1500)
            while (isActive) {
                if (!drives.asleep && !reviewing) idleMoment()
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

    /** Feeding is reading: drop a note, word or link into the terrarium. */
    fun feed(text: String) = scope.launch {
        tick()
        val isNew = floor.none { it.text.equals(text, ignoreCase = true) } &&
            transcript.recent(500).none { it.kind == EntryKind.ITEM && it.text.equals(text, ignoreCase = true) }
        drives.energy += if (isNew) Settings.FEED_ENERGY else Settings.FEED_REPEAT_ENERGY
        if (isNew) drives.curiosity += Settings.FEED_NEW_CURIOSITY
        drives.clamp()
        val e = record(EntryKind.ITEM, text)
        wordBook.hear(text)
        floor.add(FloorItem(e.hash, text))
        saveFloor()
        if (!drives.asleep) express(Expression.PERK)
        publish()
        // It chooses when to look at it; nothing is forced.
    }

    /**
     * Talk box. The body reacts at once; the words come when the mind is free.
     * Starting with "no" just after it spoke is a correction: the two are saved
     * as a pair and it tries again.
     */
    fun talk(text: String) = scope.launch {
        tick()
        val now = System.currentTimeMillis()
        val lastSaid = transcript.recent(40).lastOrNull { it.kind in SPOKEN }
        val correcting = lastSaid != null && now - lastSaid.timeMs < 120_000 &&
            Regex("^(no|nope|wrong)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text.trim())
        val said = if (correcting) record(EntryKind.CORRECTION, text, ref = lastSaid!!.hash) else record(EntryKind.TALK_IN, text)
        wordBook.hear(text)
        drives.social -= Settings.TALK_SOCIAL_DROP
        drives.clamp()
        publish()
        if (drives.asleep) return@launch
        express(if (correcting) Expression.FLINCH else Expression.PERK)
        val notice = if (correcting) "you thought \"${lastSaid!!.text}\". the voice said no: \"${text.take(120)}\""
        else "a voice said: \"${text.take(120)}\""
        thinking.withLock { thought(Notice(notice, EntryKind.TALK_OUT), replyTo = said.hash) }
    }

    /** A pat or a poke marks one thought, never the creature as a whole. */
    fun react(bubble: Bubble, pat: Boolean) = scope.launch {
        // The bubble on screen can be a moment old, so the record decides: one thought, one mark.
        val alreadyMarked = transcript.recent(60).any { (it.kind == EntryKind.PAT || it.kind == EntryKind.POKE) && it.ref == bubble.hash }
        if (bubble.tag != null || alreadyMarked) return@launch
        record(if (pat) EntryKind.PAT else EntryKind.POKE, bubble.text, ref = bubble.hash)
        // Layer 1: the candidate words in this thought gain or lose a count.
        wordBook.mark(bubble.text, if (pat) 1 else -1)
        namingTries.remove(bubble.hash)?.let { word ->
            if (pat && word in WordBook.tokens(bubble.text)) wordBook.named(word)
        }
        if (_ui.value.review?.hash == bubble.hash) reviewAnswer?.complete(Unit)
        drives.social -= 5.0
        drives.clamp()
        express(if (pat) Expression.HAPPY else Expression.FLINCH)
        publish()
    }

    /** A finger on the creature itself. It feels it; it is not a reward or a punishment. */
    fun touched() = scope.launch {
        val now = System.currentTimeMillis()
        express(Expression.SQUISH)
        if (drives.asleep) return@launch
        if (now - lastTouchLogMs > 10_000) {
            lastTouchLogMs = now
            drives.social -= 3.0
            drives.clamp()
            record(EntryKind.TOUCH, "Touched.")
        }
        if (now - lastTouchThoughtMs > 20_000 && thinking.tryLock()) {
            lastTouchThoughtMs = now
            try { thought(Notice("something touched you")) } finally { thinking.unlock() }
        }
    }

    private suspend fun shaken() {
        if (drives.asleep) return
        express(Expression.STARTLE)
        drives.stress += 3.0
        drives.clamp()
        record(EntryKind.SHAKE, "The phone was shaken.")
        if (thinking.tryLock()) {
            try { thought(Notice("the whole world shook")) } finally { thinking.unlock() }
        }
    }

    /** "Why?": double-tap a thought and it says a little more about the same thing. */
    fun why(bubble: Bubble) = scope.launch {
        if (drives.asleep || reviewing) return@launch
        record(EntryKind.WHY, bubble.text, ref = bubble.hash)
        express(Expression.CURIOUS)
        val about = noticeOf[bubble.hash]?.let { " it was when: $it" }.orEmpty()
        thinking.withLock {
            thought(Notice("the voice asks why you thought \"${bubble.text}\".$about"), replyTo = bubble.hash)
        }
    }

    /**
     * The naming game: the user taps a thing on the floor and gives one word for it.
     * The creature tries the word. If the user pats a try that has the word in it,
     * the word is kept that night.
     */
    fun name(itemHash: String, word: String) = scope.launch {
        if (drives.asleep || reviewing) return@launch
        val item = floor.firstOrNull { it.hash == itemHash } ?: return@launch
        val w = WordBook.tokens(word).firstOrNull() ?: return@launch
        wordBook.hear(w)
        val said = record(EntryKind.NAMING, w, ref = item.hash)
        express(Expression.PERK)
        thinking.withLock {
            _ui.value = _ui.value.copy(lookingAt = item.hash)
            val attempt = thought(
                Notice("the voice points at the thing \"${item.text.take(60)}\" and calls it \"$w\". try the word"),
                replyTo = said.hash,
            )
            if (attempt != null) namingTries[attempt.hash] = w
        }
    }

    /**
     * Tuck in. First the bedtime review: it replays a few of the day's unmarked
     * thoughts one at a time, and the user can pat, poke, or let each one pass.
     * These are the day's cleanest marks. Then it sleeps.
     */
    fun tuckIn() = scope.launch {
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
        drives.asleep = true
        drives.sleptAtMs = System.currentTimeMillis()
        record(EntryKind.TUCK_IN, "Tucked in.")
        telemetry.mindState = "asleep"
        // Build step 4 goes here: package the day and send it to the PC.
        publish()
    }

    fun wake() = scope.launch {
        tick()
        if (!drives.asleep) return@launch
        val hours = (System.currentTimeMillis() - drives.sleptAtMs) / 3_600_000.0
        val full = hours >= Settings.FULL_NIGHT_HOURS
        drives.asleep = false
        var newWords = emptyList<String>()
        if (full) {
            drives.stress -= Settings.FULL_NIGHT_STRESS_DROP
            nights++
            prefs.edit().putInt("nights", nights).apply()
            // The night's learning, layer 1: decide which heard words stay.
            newWords = wordBook.sleep(nights)
        } else {
            drives.stress += Settings.INTERRUPTED_NIGHT_STRESS
        }
        drives.clamp()
        telemetry.mindState = "resting"
        record(EntryKind.WAKE, if (full) "Woke after a full night (night $nights)." else "Woken early (%.1f h). Groggy.".format(hours))
        express(if (full) Expression.EXCITED else Expression.YAWN)
        if (newWords.isNotEmpty()) record(EntryKind.NOTE, "Kept words on night $nights: ${newWords.joinToString(", ")}")
        // Build step 4/5 goes here: load the night's adapter and show the dream.
        publish()
        if (newWords.isNotEmpty()) thinking.withLock {
            thought(Notice("you woke up. new words stayed in you: ${newWords.take(4).joinToString(", ")}"))
        }
    }

    // ---------------------------------------------------------------- model

    /** Copy a model picked by the user into the models folder, then load it. */
    suspend fun installModel(open: () -> java.io.InputStream?, name: String): String = withContext(Dispatchers.IO) {
        val target = File(modelsDir, if (name.endsWith(".gguf")) name else Settings.MODEL_FILE_NAME)
        // Copy beside the target and rename when complete: the model in use may be this very
        // file (it is memory-mapped), and a half-copied .gguf must never be picked up at start.
        val part = File(modelsDir, target.name + ".part")
        try {
            open()?.use { input -> part.outputStream().use { input.copyTo(it, 1 shl 20) } }
                ?: return@withContext "Could not read the file."
        } catch (e: java.io.IOException) {
            part.delete()
            return@withContext "Copy failed: ${e.message}"
        }
        if (!part.renameTo(target)) { part.delete(); return@withContext "Could not save the model." }
        if (loadModel(target)) "Loaded ${target.name}." else "Copied, but llama.cpp could not load it."
    }

    private suspend fun loadModelIfPresent() {
        val preferred = File(modelsDir, Settings.MODEL_FILE_NAME)
        val file = if (preferred.exists()) preferred else modelsDir.listFiles { f -> f.name.endsWith(".gguf") }?.firstOrNull()
        if (file != null) loadModel(file)
        publish()
    }

    private suspend fun loadModel(file: File): Boolean = withContext(creatureThread) {
        thinking.withLock {
            val loaded = withContext(Dispatchers.IO) { LlamaBrain.load(file) } ?: return@withLock false
            brain.close()
            brain = loaded
            record(EntryKind.NOTE, "Mind loaded: ${file.name}")
            publish()
            true
        }
    }

    // ---------------------------------------------------------------- living

    /** One idle moment: often just a movement and a sound, sometimes a thought. */
    private suspend fun idleMoment() {
        tick()
        val notice = pickNotice()
        val urgent = notice.kind == EntryKind.WANT
        if (!urgent && Math.random() < Settings.WORDLESS_CHANCE) {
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
                drives.social > Settings.SOCIAL_WANT_THRESHOLD -> "nobody has come for a long time. you want company"
                drives.energy < 20 -> "you are very heavy and want sleep"
                drives.curiosity < 15 -> "nothing new for a long time. you want something new"
                else -> null
            }
            if (want != null) {
                lastWantTryMs = nowMs
                return Notice(want, EntryKind.WANT)
            }
        }

        val options = mutableListOf<Notice>()
        // Curiosity decides whether it bothers with the floor.
        if (floor.isNotEmpty() && Math.random() * 100 < drives.curiosity + 20) {
            val item = floor.minByOrNull { it.looks }!!
            options += Notice("a thing lies near: \"${item.text.take(80)}\"", item = item, weight = 4)
        }
        senses.lightWord()?.let { now ->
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
     * One thought about one notice. The model sees a tiny "feel / notice" line
     * and a few examples of creature speech, and must answer inside the grammar.
     * Must be called holding [thinking].
     */
    private suspend fun thought(notice: Notice, replyTo: String? = null): Entry? {
        tick()
        if (drives.asleep) return null   // it was tucked in while this thought waited its turn
        val words = wordLimit
        if (notice.item != null) _ui.value = _ui.value.copy(lookingAt = notice.item.hash)

        val msgs = buildList {
            add(ChatMsg("system", systemPrompt(words)))
            EXAMPLES.shuffled().take(4).forEach { (seen, said) ->
                add(ChatMsg("user", seen))
                add(ChatMsg("assistant", CreatureSpeech.clean(said, words)))
            }
            val knows = memory.recall(notice.text, 2).joinToString("") { " know: ${it.claim}." }
            val trying = wordBook.trying().take(6)
            val newWords = if (trying.isEmpty()) "" else " new words you can try: ${trying.joinToString(", ")}."
            add(ChatMsg("user", "feel: ${drives.describe()}. notice: ${notice.text}.$knows$newWords"))
        }
        // Strict word book: the grammar only lets through words it knows or is trying.
        val vocabulary = if (Settings.STRICT_WORDS) wordBook.allowed() else null
        val raw = runBurst(msgs, CreatureSpeech.tokenBudget(words), CreatureSpeech.grammar(words, vocabulary), words)
        var text = raw?.let { CreatureSpeech.clean(it, words) }.orEmpty()
        if (Settings.STRICT_WORDS) text = wordBook.filter(text)

        val said = transcript.recent(80).filter { it.kind in SPOKEN }.map { it.text }
        // With so few words some echo is natural: only the last few things said count as
        // repeats, and an answer to the user is held to an even shorter memory.
        val alreadySaid = said.takeLast(if (replyTo != null) 2 else 6)

        var entry: Entry? = null
        if (text.isBlank() || CreatureSpeech.isRepeat(text, alreadySaid)) {
            // Nothing new to say: it just looks about instead of repeating itself.
            express(Expression.LOOK)
        } else {
            entry = record(notice.kind, text, ref = replyTo ?: notice.item?.hash)
            noticeOf[entry.hash] = notice.text
            if (noticeOf.size > 200) noticeOf.clear()
            express(Expression.fromThought(text))
        }
        notice.item?.let { it.looks++; if (it.looks >= 3) floor.remove(it); saveFloor() }
        _ui.value = _ui.value.copy(lookingAt = null)
        publish()
        return entry
    }

    private suspend fun runBurst(msgs: List<ChatMsg>, maxTokens: Int, grammar: String, words: Int): String? {
        telemetry.mindState = "thinking"
        publish(mind = "thinking")
        return try {
            val burst = brain.think(msgs, maxTokens, grammar) { partial ->
                _ui.value = _ui.value.copy(live = CreatureSpeech.clean(partial, words))
            }
            telemetry.lastBurstTokens = burst.tokens
            telemetry.lastBurstTokPerSec = burst.tokensPerSecond
            burst.text.ifBlank { null }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            record(EntryKind.NOTE, "Thinking failed: ${e.message}")
            null
        } finally {
            telemetry.mindState = if (drives.asleep) "asleep" else "resting"
            _ui.value = _ui.value.copy(live = null)
        }
    }

    /** Rest between bursts, longer when the phone is warm, paused when it is hot. */
    private suspend fun restBetweenBursts() {
        publish()
        var restMs = Settings.REST_SECONDS * 1000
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

    private fun systemPrompt(words: Int) =
        "You are the inner voice of a tiny newborn creature. It knows very few words and no facts. " +
            "It can feel only what the line tells it, and nothing else. " +
            "Answer with one broken fragment of at most $words small words, the way a small animal might think. " +
            "Not a sentence. No greetings. Never describe anything the line did not give."

    private fun express(e: Expression) { _expressions.tryEmit(e) }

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
        val shown = setOf(EntryKind.THOUGHT, EntryKind.TALK_OUT, EntryKind.WANT)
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
            mind = mind ?: if (drives.asleep) "asleep" else telemetry.mindState,
            asleep = drives.asleep,
            brainName = brain.name,
        )
    }

    private fun loadFloor(): MutableList<FloorItem> {
        val arr = runCatching { JSONArray(prefs.getString("floor", "[]")) }.getOrNull() ?: JSONArray()
        return MutableList(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            FloorItem(o.getString("hash"), o.getString("text"), o.optInt("looks"))
        }
    }

    private fun saveFloor() {
        val arr = JSONArray()
        floor.forEach { arr.put(JSONObject().put("hash", it.hash).put("text", it.text).put("looks", it.looks)) }
        prefs.edit().putString("floor", arr.toString()).apply()
    }

    private companion object {
        /**
         * Examples of creature speech, shown to the model a few at a time in a
         * random order. This is where its "voice" lives: edit these to change it.
         */
        val EXAMPLES = listOf(
            "feel: lively. notice: the light is bright." to "bright! so bright",
            "feel: tired. notice: the light is dark." to "dark... sleepy",
            "feel: steady, lonely. notice: nothing new. it is quiet." to "quiet... where you?",
            "feel: lively, very curious. notice: a thing lies near: \"ocean\". new words you can try: ocean." to "ocean? what thing?",
            "feel: steady. notice: a voice said: \"hello little one\". new words you can try: hello, one." to "oh! voice... hello?",
            "feel: steady, tense. notice: the whole world shook." to "whoa! no no",
            "feel: lively. notice: something touched you." to "eep! touch... nice",
            "feel: tired, a bit bored. notice: nothing new. it is quiet." to "mm... want new",
            "feel: steady. notice: it is hot here." to "hot... too warm",
            "feel: steady, very curious. notice: a thing lies near: \"a red kite\". new words you can try: red, kite." to "kite? new... up?",
            "feel: lively. notice: a voice said: \"do you like music\". new words you can try: music." to "music? like! more",
            "feel: steady. notice: the light changed. now it is dim." to "oh... dim now",
        )

        /** The kinds of transcript entry that are the creature speaking. */
        val SPOKEN = setOf(EntryKind.THOUGHT, EntryKind.TALK_OUT, EntryKind.WANT)
    }
}
