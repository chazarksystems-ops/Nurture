package dev.nurture.zero

import java.io.File

/** How the body should answer a touch: [gain] fades with identical repeats, [valence] is what it has learned to feel. */
data class TouchResponse(val gain: Double, val valence: Double)

/** What hearing words did: words that just became understood, and something a known word made it look at. */
data class HeardResult(
    val newlyUnderstood: List<String>,
    val lookAt: String?,
    val lost: List<String> = emptyList(),
    /** Partial understanding: something it half links a heard word to, and glances at. Null if none (or if [lookAt] is set). */
    val glance: String? = null,
    /** True when [lookAt] is a thing the word was never said with: it used the word for something new (a kind). */
    val generalised: Boolean = false,
)

/** What it said, and whether that was a real word or babble. */
data class Utterance(val forms: List<String>, val isWord: Boolean)

/**
 * The learner as the rest of the app sees it: every call writes one event to
 * the log first and only then lets the mind change. Nothing else touches the mind.
 */
class Learner private constructor(private val log: EventLog, mind: Mind) {
    /** Its whole learned state. Replaced by a fresh replay when something is taken back. */
    var mind: Mind = mind
        private set
    /** Events that were taken back. They stay in the log; replay passes over them. */
    private val retracted = java.util.TreeSet<Long>()
    /** The last word lesson of this session that has not been taken back. */
    var lastLesson: Event? = null
        private set
    /**
     * Why it stopped learning, or null while all is well. Set when an event
     * could not be saved. From then on nothing is written and the mind does
     * not change: it never acts on something that is not in the log. Only
     * opening the creature again clears it.
     */
    val fault: String? get() = log.fault

    /** Writes the event, then lets the mind change. Returns null (and changes nothing) if it could not be saved. */
    private fun emit(t: Long, type: String, data: Map<String, Any?>): Event? {
        if (log.fault != null) return null
        val e = try { log.append(t, type, data) } catch (x: LogFault) { return null }
        mind.apply(e)
        if (type == "label") lastLesson = e
        return e
    }

    /**
     * Takes back one earlier lesson (a heard word, a pat or poke, a touch, a
     * feeling), as if it had never happened. Nothing is erased: a "retract"
     * event is added that names the old event, and the mind is rebuilt from
     * the log without it. Returns false if [seq] is not something that can be
     * taken back, or was taken back already.
     */
    @Synchronized fun retract(seq: Long, reason: String, t: Long): Boolean {
        if (seq in retracted) return false
        var target: Event? = null
        log.forEach { if (it.seq == seq) target = it }
        val old = target ?: return false
        if (old.type !in RETRACTABLE) return false
        emit(t, "retract", mapOf("target" to seq, "kind" to old.type, "reason" to reason)) ?: return false
        retracted += seq
        if (lastLesson?.seq == seq) lastLesson = null
        rebuild()
        return true
    }

    /** Replays the whole log into a fresh mind, passing over what was taken back. */
    private fun rebuild() {
        val fresh = Mind(mind.params)
        log.forEach { if (it.seq in retracted) fresh.skip() else fresh.apply(it) }
        mind = fresh
    }

    val retractedCount: Int get() = retracted.size

    /** Word counts for a screen. Safe to call from another thread while the creature is learning. */
    @Synchronized fun understands(): Int = mind.understands
    @Synchronized fun says(): Int = mind.says

    /** Tests only: the next write fails the way a full or failing disk would. */
    internal fun failWritesForTest() { log.failWrites = true }

    /**
     * A new thing appeared in its world. [item] is an opaque id and [props] are
     * opaque feature keys (such as "hue:2"): the creature can tell them apart
     * but gets no name and no description.
     */
    @Synchronized fun drop(item: String, t: Long, props: List<String> = emptyList()) {
        emit(t, "item.drop", mapOf("item" to item, "props" to props.sorted()))
    }

    /** Something felt good or bad (-1000..1000) while it was with [item]. Returns how it feels about the thing now. */
    @Synchronized fun feel(item: String, outcomeMilli: Long, cause: String, t: Long): Double {
        emit(t, "feel", mapOf("item" to item, "outcome" to outcomeMilli, "cause" to cause))
        return mind.liking(item)
    }

    /** How it expects [item] to feel, -1 feared to 1 liked. */
    @Synchronized fun liking(item: String): Double = mind.liking(item)

    /** It turned its attention to [target]. Returns how novel the thing still was (1 fresh, toward 0 familiar). */
    @Synchronized fun attend(target: String, cause: String, t: Long): Double {
        val novelty = mind.gainAt("see:$target", t)
        emit(t, "attend", mapOf("target" to target, "cause" to cause))
        return novelty
    }

    /** How novel [target] is to it right now, without looking. */
    @Synchronized fun novelty(target: String, t: Long): Double = mind.gainAt("see:$target", t)

    /** Something it can only sense as a bare stimulus (a shake, the light changing). Returns the response gain. */
    @Synchronized fun sense(stim: String, t: Long): Double {
        val gain = mind.gainAt("sense:$stim", t)
        emit(t, "sense", mapOf("stim" to stim))
        return gain
    }

    /** It heard [forms] while [present] things were around and it was attending to [attended] (or to nothing). */
    @Synchronized fun hear(forms: List<String>, present: List<String>, attended: String?, source: String, t: Long, gainMilli: Long = 1000): HeardResult {
        val before = forms.filter { mind.words[it]?.state == WordState.HEARD || it !in mind.words }
        val had = forms.filter { mind.words[it]?.let { w -> w.state != WordState.HEARD } == true }
        // Comprehension is read before this exposure can teach anything.
        val lookAt = forms.firstNotNullOfOrNull { mind.lookFor(it, present) }
        val glance = if (lookAt != null) null else forms.firstNotNullOfOrNull { mind.glanceFor(it, present) }
        val generalised = lookAt != null && forms.none { mind.words[it]?.cooc?.containsKey(lookAt) == true }
        val data = mutableMapOf<String, Any?>("forms" to forms, "present" to present.sorted(), "attended" to attended, "source" to source)
        if (gainMilli != 1000L) data["gain"] = gainMilli.coerceIn(0L, 1000L)
        emit(t, "label", data)
        return HeardResult(
            before.filter { mind.words[it]?.state == WordState.UNDERSTOOD }.distinct(), lookAt,
            had.filter { mind.words[it]?.state == WordState.HEARD }.distinct(),
            glance,
            generalised,
        )
    }

    /** A touch. [outcomeMilli] is how it felt in the body, -1000..1000: an innate signal, set by the drives. */
    @Synchronized fun touch(gesture: String, outcomeMilli: Long, t: Long): TouchResponse {
        val gain = mind.gainAt("touch:$gesture", t)
        emit(t, "touch", mapOf("gesture" to gesture, "outcome" to outcomeMilli))
        return TouchResponse(gain, mind.touch[gesture]?.valence ?: 0.0)
    }

    /** A pat or a poke on something it said, and the thing it was looking at when it said it (if any). */
    @Synchronized fun marker(pat: Boolean, forms: List<String>, t: Long, about: String? = null) {
        emit(t, "marker", mapOf("kind" to if (pat) "pat" else "poke", "forms" to forms, "about" to about))
    }

    /** It did [action] in [ctx] and the world answered with [rewardMilli]. */
    @Synchronized fun act(ctx: String, action: String, rewardMilli: Long, t: Long) {
        emit(t, "act", mapOf("ctx" to ctx, "action" to action, "reward" to rewardMilli))
    }

    /**
     * It makes a sound. If it is attending to something it has a word for
     * (one that has been through a night), it usually says the word.
     * Otherwise it babbles, leaning toward sounds that were patted.
     */
    @Synchronized fun utter(attended: String?, rng: Rng, t: Long): Utterance {
        val word = attended?.let { mind.nameFor(it) }?.takeIf { rng.nextDouble() < SAY_WORD_CHANCE }
        val forms = if (word != null) listOf(word)
        else List(1 + rng.nextInt(2)) { mind.pickAction("babble", Mind.BABBLE, rng) }
        emit(t, "utter", mapOf("forms" to forms, "attended" to attended, "word" to (word != null)))
        return Utterance(forms, word != null)
    }

    /**
     * It says a word, or stays silent. It speaks only when it is attending to
     * something it has a word for (one that has been through a night), and
     * then usually does. There is no babble on this path: until it has a word
     * it shows what it feels with its body ([sign]). Returns the word, or null.
     */
    @Synchronized fun say(attended: String?, rng: Rng, t: Long): String? {
        val word = attended?.let { mind.nameFor(it) }?.takeIf { rng.nextDouble() < SAY_WORD_CHANCE } ?: return null
        emit(t, "utter", mapOf("forms" to listOf(word), "attended" to attended, "word" to true))
        return word
    }

    /**
     * It does one of [options] with its body in [ctx] (spoken to, touched,
     * idle...). The choice leans toward what was rewarded in that context
     * before; reward it with [act]. Returns the chosen option.
     */
    @Synchronized fun sign(ctx: String, options: List<String>, rng: Rng, t: Long): String {
        val action = mind.pickAction(ctx, options, rng)
        emit(t, "sign", mapOf("ctx" to ctx, "action" to action))
        return action
    }

    /**
     * Like [sign], in a particular situation ([ctx], such as "heard:hello") that
     * has a general form ([base]): it leans on what was learned in general until
     * the particular situation has rewards of its own.
     */
    @Synchronized fun signIn(ctx: String, base: String, options: List<String>, rng: Rng, t: Long): String {
        val action = mind.pickActionIn(ctx, base, options, rng)
        emit(t, "sign", mapOf("ctx" to ctx, "base" to base, "action" to action))
        return action
    }

    /** The pacing log: when each first came, sessions, signs. Read from the event log alone. */
    @Synchronized fun pacing(): String {
        val all = ArrayList<Event>()
        log.forEach { all += it }
        return Pacing.report(all, mind.params, retracted)
    }

    /** The last surprise [item] gave it, 0 none to 1 the most. */
    @Synchronized fun surprise(item: String): Double = mind.surprise[item] ?: 0.0

    /** What a word means to it, in the mind's own terms: a thing id, "you", "kind:" and features, or null. */
    @Synchronized fun meaningOf(form: String): String? = mind.words[form]?.meaning

    /** Rewards it has had for anything it did in [ctx]. */
    @Synchronized fun rewardsIn(ctx: String): Int = mind.rewardsIn(ctx)

    /**
     * A daytime nap: up to [Params.napPromotions] understood words settle and can
     * be said from now on. It does not add a night (age). Returns the words.
     */
    @Synchronized fun nap(t: Long): List<String> {
        val promoted = mind.readyToSettle(mind.params.napPromotions)
        if (promoted.isEmpty()) return emptyList()
        emit(t, "nap", mapOf("promoted" to promoted)) ?: return emptyList()
        return promoted
    }

    /** The feature of [kind] (such as "hue") it likes best, if any is liked at least [above]. For the body's tint. */
    @Synchronized fun favourite(kind: String, above: Double = 0.05): String? =
        mind.prefs.filter { it.key.startsWith("$kind:") && it.value.q >= above }.maxByOrNull { it.value.q }?.key

    /** A word's state and how many times it was heard, for milestone cards. */
    @Synchronized fun wordInfo(form: String): Pair<WordState, Int>? = mind.words[form]?.let { it.state to it.heard }

    /** A full night's sleep: understood words settle and can be said from now on. Returns tonight's words. */
    @Synchronized fun night(t: Long): List<String> {
        val promoted = mind.readyToSettle()
        emit(t, "night", mapOf("night" to mind.nights + 1L, "promoted" to promoted)) ?: return emptyList()
        return promoted
    }

    /** Which creature this is: an id fixed at birth. */
    val creature: String? get() = log.creature
    /** True when its log predates anchors and was given one at this start. */
    val adopted: Boolean get() = log.adopted
    val head: String get() = log.head
    val eventCount: Long get() = log.nextSeq
    val tornTail: Boolean get() = log.tornTail
    val logPath: String? get() = log.path
    @Synchronized fun digest(): String = mind.digest()
    /** A plain-text picture of what it has learned, for the science kit. [name] and [feature] turn a thing id and a feature key into something readable. */
    @Synchronized fun report(nowMs: Long, name: (String) -> String = { it }, feature: (String) -> String = { it }): String = buildString {
        appendLine("understands ${mind.understands} · says ${mind.says} · heard ${mind.words.size} · nights ${mind.nights}" + (if (retracted.isEmpty()) "" else " · taken back ${retracted.size}"))
        for (w in mind.words.values.sortedWith(compareByDescending<Word> { it.state }.thenByDescending { it.strength })) {
            val m = w.meaning
            val about = if (m != null && m.startsWith(KIND)) " -> kind: " + m.removePrefix(KIND).split(",").joinToString(" ") { feature(it) }
                else w.referent?.let { " -> ${name(it)}" }.orEmpty()
            val lost = if (w.lost > 0) ", lost ${w.lost}x" else ""
            appendLine("%s  %s  %.2f%s  (heard %d, patted %d%s)".format(w.form, w.state.name.lowercase(), w.strength, about, w.heard, w.uses, lost))
        }
        val felt = mind.prefs.filter { !it.key.startsWith("id:") && Math.abs(it.value.q) >= 0.05 }.entries.sortedByDescending { it.value.q }
        if (felt.isNotEmpty()) appendLine("likes and fears: " + felt.joinToString("  ") { "%s %+.2f".format(feature(it.key), it.value.q) })
        if (mind.touch.isNotEmpty()) appendLine("touch:")
        mind.touch.forEach { (g, s) ->
            appendLine("%s  feels %+.2f after %d, responds at %.2f now".format(g, s.valence, s.n, mind.gainAt("touch:$g", nowMs)))
        }
        val signs = mind.actions.filter { !it.key.startsWith("babble|") && it.value.q != 0.0 }.entries.sortedByDescending { it.value.q }
        if (signs.isNotEmpty()) appendLine("signs (context|sign, rewarded +, discouraged -): " + signs.joinToString("  ") { "%s %+.2f".format(it.key, it.value.q) })
        val liked = Mind.BABBLE.map { it to mind.q("babble", it) }.filter { it.second != 0.0 }.sortedByDescending { it.second }
        if (liked.isNotEmpty()) appendLine("babble: " + liked.joinToString("  ") { "%s %+.2f".format(it.first, it.second) })
    }
    fun close() = log.close()

    companion object {
        const val SAY_WORD_CHANCE = 0.8
        /** What can be taken back: things done to it from outside. Its birth, its nights and its own sounds cannot. */
        val RETRACTABLE = setOf("label", "marker", "touch", "feel")

        /**
         * Opens the creature at [file] (replaying and verifying its whole life), or one in memory when null.
         * Throws [LogCorrupt] or [LogRefused] rather than start a new creature over an old one.
         */
        fun open(file: File?, params: Params = Params(), nowMs: Long = 0L): Learner {
            val mind = Mind(params)
            val taken = ArrayList<Long>()
            val log = if (file == null) EventLog.memory() else EventLog.open(file) {
                mind.apply(it)
                if (it.type == "retract") it.num("target")?.let { seq -> taken += seq }
            }
            val learner = Learner(log, mind)
            if (taken.isNotEmpty()) { learner.retracted += taken; learner.rebuild() }
            if (log.nextSeq == 0L) learner.emit(nowMs, "birth", mapOf(
                // Its identity. Random, so it is made here and written down, never recomputed.
                "creature" to java.util.UUID.randomUUID().toString(),
                "learner" to Mind.VERSION,
                "hash" to Format.HASH,
                "canon" to Format.CANON,
                "params" to params.toString(),
                "babble" to Mind.BABBLE,
                // Declared priors: everything it is given rather than learns.
                "priors" to listOf(
                    "objects arrive already individuated, as opaque ids",
                    "heard speech arrives already cut into word forms",
                    "a fixed babble pool",
                    "things arrive with opaque feature keys",
                    "delta-rule plasticity, habituation, softmax choice",
                    "a feeling while with a thing attaches to the thing's features",
                    "touch outcome is set by the drives",
                ),
            ))
            return learner
        }
    }
}
