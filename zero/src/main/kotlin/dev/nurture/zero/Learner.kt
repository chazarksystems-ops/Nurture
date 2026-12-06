package dev.nurture.zero

import java.io.File

/** How the body should answer a touch: [gain] fades with identical repeats, [valence] is what it has learned to feel. */
data class TouchResponse(val gain: Double, val valence: Double)

/** What hearing words did: words that just became understood, and something a known word made it look at. */
data class HeardResult(val newlyUnderstood: List<String>, val lookAt: String?, val lost: List<String> = emptyList())

/** What it said, and whether that was a real word or babble. */
data class Utterance(val forms: List<String>, val isWord: Boolean)

/**
 * The learner as the rest of the app sees it: every call writes one event to
 * the log first and only then lets the mind change. Nothing else touches the mind.
 */
class Learner private constructor(private val log: EventLog, val mind: Mind) {

    private fun emit(t: Long, type: String, data: Map<String, Any?>): Event {
        val e = log.append(t, type, data)
        mind.apply(e)
        return e
    }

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
    @Synchronized fun hear(forms: List<String>, present: List<String>, attended: String?, source: String, t: Long): HeardResult {
        val before = forms.filter { mind.words[it]?.state == WordState.HEARD || it !in mind.words }
        val had = forms.filter { mind.words[it]?.let { w -> w.state != WordState.HEARD } == true }
        // Comprehension is read before this exposure can teach anything.
        val lookAt = forms.firstNotNullOfOrNull { mind.lookFor(it, present) }
        emit(t, "label", mapOf("forms" to forms, "present" to present.sorted(), "attended" to attended, "source" to source))
        return HeardResult(
            before.filter { mind.words[it]?.state == WordState.UNDERSTOOD }.distinct(), lookAt,
            had.filter { mind.words[it]?.state == WordState.HEARD }.distinct(),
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

    /** A full night's sleep: understood words settle and can be said from now on. Returns tonight's words. */
    @Synchronized fun night(t: Long): List<String> {
        val promoted = mind.readyToSettle()
        emit(t, "night", mapOf("night" to mind.nights + 1L, "promoted" to promoted))
        return promoted
    }

    val head: String get() = log.head
    val eventCount: Long get() = log.nextSeq
    val tornTail: Boolean get() = log.tornTail
    val logPath: String? get() = log.path
    @Synchronized fun digest(): String = mind.digest()
    /** A plain-text picture of what it has learned, for the science kit. [name] and [feature] turn a thing id and a feature key into something readable. */
    @Synchronized fun report(nowMs: Long, name: (String) -> String = { it }, feature: (String) -> String = { it }): String = buildString {
        appendLine("understands ${mind.understands} · says ${mind.says} · heard ${mind.words.size} · nights ${mind.nights}")
        for (w in mind.words.values.sortedWith(compareByDescending<Word> { it.state }.thenByDescending { it.strength })) {
            val about = w.referent?.let { " -> ${name(it)}" }.orEmpty()
            val lost = if (w.lost > 0) ", lost ${w.lost}x" else ""
            appendLine("%s  %s  %.2f%s  (heard %d, patted %d%s)".format(w.form, w.state.name.lowercase(), w.strength, about, w.heard, w.uses, lost))
        }
        val felt = mind.prefs.filter { !it.key.startsWith("id:") && Math.abs(it.value.q) >= 0.05 }.entries.sortedByDescending { it.value.q }
        if (felt.isNotEmpty()) appendLine("likes and fears: " + felt.joinToString("  ") { "%s %+.2f".format(feature(it.key), it.value.q) })
        if (mind.touch.isNotEmpty()) appendLine("touch:")
        mind.touch.forEach { (g, s) ->
            appendLine("%s  feels %+.2f after %d, responds at %.2f now".format(g, s.valence, s.n, mind.gainAt("touch:$g", nowMs)))
        }
        val liked = Mind.BABBLE.map { it to mind.q("babble", it) }.filter { it.second != 0.0 }.sortedByDescending { it.second }
        if (liked.isNotEmpty()) appendLine("babble: " + liked.joinToString("  ") { "%s %+.2f".format(it.first, it.second) })
    }
    fun close() = log.close()

    companion object {
        const val SAY_WORD_CHANCE = 0.8

        /** Opens the creature at [file] (replaying and verifying its whole life), or one in memory when null. */
        fun open(file: File?, params: Params = Params(), nowMs: Long = 0L): Learner {
            val mind = Mind(params)
            val log = if (file == null) EventLog.memory() else EventLog.open(file) { mind.apply(it) }
            val learner = Learner(log, mind)
            if (log.nextSeq == 0L) learner.emit(nowMs, "birth", mapOf(
                "learner" to Mind.VERSION,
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
