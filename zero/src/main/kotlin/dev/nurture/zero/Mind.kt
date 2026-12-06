package dev.nurture.zero

import java.util.TreeMap

/**
 * Every number the learner is born with. These are priors, not knowledge:
 * they say how fast it learns, never what. Starting values come from research
 * note 04 and are meant to be tuned from logged play.
 */
data class Params(
    /** Learning rate of the delta rule, V <- V + alpha * (outcome - V). */
    val alpha: Double = 0.3,
    /** A word said while it is not attending to anything spreads over what is present, at this share of alpha. */
    val unattendedFactor: Double = 0.6,
    /** A word is understood once its best referent reaches this strength... */
    val understoodAt: Double = 0.8,
    /** ...and leads the runner-up by this much. */
    val understoodMargin: Double = 0.2,
    /** Habituation: the response to a repeated stimulus is multiplied by this each time. */
    val habDecay: Double = 0.7,
    /** Share of the lost response that comes back per minute of rest. */
    val habRecoverPerMin: Double = 0.05,
    /** A different stimulus lifts a habituated response back to at least this. */
    val dishabituateTo: Double = 0.6,
    /** Softmax temperature for choosing actions and babble. */
    val temperature: Double = 0.3,
    /** Most words that can move from understood to said in one night. */
    val maxPromotions: Int = 8,
    /** False freezes all learning: the "frozen learner" control. */
    val plastic: Boolean = true,
)

enum class WordState { HEARD, UNDERSTOOD, SAID }

class Word(val form: String) {
    var state = WordState.HEARD
    /** Times it was heard. */
    var heard = 0
    /** Times it said the word and was patted for it. */
    var uses = 0
    var understoodNight = -1
    var saidNight = -1
    /** Association strength to each referent it has been heard with. */
    val v = TreeMap<String, Double>()
    /** Raw co-occurrence counts, kept as the evidence behind [v]. */
    val cooc = TreeMap<String, Int>()

    /** Referents, strongest first; ties broken by id so replay is exact. */
    fun ranked(among: Collection<String>? = null): List<Pair<String, Double>> =
        v.entries.filter { among == null || it.key in among }.map { it.key to it.value }
            .sortedWith(compareByDescending<Pair<String, Double>> { it.second }.thenBy { it.first })
    val referent: String? get() = ranked().firstOrNull()?.first
    val strength: Double get() = ranked().firstOrNull()?.second ?: 0.0
}

class TouchStat { var valence = 0.0; var n = 0 }
class ActionStat { var q = 0.0; var n = 0 }
private class Hab { var h = 1.0; var last = 0L }

/**
 * The creature's whole mind: a handful of small tables and nothing else.
 * No model, no dictionary, no embeddings. It is born empty.
 *
 * The mind is a pure function of the event log: [apply] is the only way it
 * changes, and it reads nothing but the event (not the clock, not a random
 * number). Replaying the same log always rebuilds the same mind, which
 * [digest] lets a test or a receipt check.
 */
class Mind(val params: Params = Params()) {
    val words = TreeMap<String, Word>()
    val touch = TreeMap<String, TouchStat>()
    /** Action values, keyed "context|action". */
    val actions = TreeMap<String, ActionStat>()
    private val hab = TreeMap<String, Hab>()
    var nights = 0
        private set
    var events = 0L
        private set

    fun apply(e: Event) {
        events++
        if (e.type == "night") nights = (e.num("night") ?: (nights + 1L)).toInt()
        if (!params.plastic) return
        when (e.type) {
            "attend" -> e.str("target")?.let { habituate("see:$it", e.t) }
            "sense" -> e.str("stim")?.let { habituate("sense:$it", e.t) }
            "label" -> onLabel(e)
            "touch" -> onTouch(e)
            "marker" -> onMarker(e)
            "act" -> onAct(e)
            "night" -> e.strs("promoted").forEach { f ->
                words[f]?.let { it.state = WordState.SAID; it.saidNight = nights }
            }
        }
    }

    // ---------------------------------------------------------------- words

    /**
     * A word was heard. If the creature was attending to something, the word
     * binds to that thing; if not, it spreads thinly over everything present
     * (cross-situational learning). Either way its link to everything else fades.
     */
    private fun onLabel(e: Event) {
        val present = e.strs("present")
        val attended = e.str("attended")
        val targets = if (attended != null) listOf(attended) else present
        val rate = params.alpha * (if (attended != null) 1.0 else params.unattendedFactor)
        for (form in e.strs("forms")) {
            val w = words.getOrPut(form) { Word(form) }
            w.heard++
            for (r in targets) w.cooc[r] = (w.cooc[r] ?: 0) + 1
            for (r in (w.v.keys + targets).toSortedSet()) {
                val cur = w.v[r] ?: 0.0
                w.v[r] = cur + rate * ((if (r in targets) 1.0 else 0.0) - cur)
            }
            if (w.state == WordState.HEARD) {
                val top = w.ranked()
                val lead = top[0].second - (top.getOrNull(1)?.second ?: 0.0)
                if (top[0].second >= params.understoodAt && lead >= params.understoodMargin) {
                    w.state = WordState.UNDERSTOOD
                    w.understoodNight = nights
                }
            }
        }
    }

    /** Forced choice: which of [present] does it take [form] to mean? Null means it has no idea (guess). */
    fun choose(form: String, present: Collection<String>): String? {
        val top = words[form]?.ranked(present) ?: return null
        if (top.isEmpty() || top[0].second <= 0.0) return null
        if (top.size > 1 && top[0].second == top[1].second) return null
        return top[0].first
    }

    /** What an understood word makes it look at, if that thing is here. */
    fun lookFor(form: String, present: Collection<String>): String? {
        val w = words[form] ?: return null
        if (w.state == WordState.HEARD) return null
        return w.referent?.takeIf { it in present }
    }

    /** The word it would say for [referent]: only words that have been through a night. */
    fun nameFor(referent: String): String? =
        words.values.filter { it.state == WordState.SAID && it.referent == referent }
            .sortedWith(compareByDescending<Word> { it.strength }.thenBy { it.form }).firstOrNull()?.form

    /** Understood words waiting for a night, oldest understanding first. */
    fun readyToSettle(): List<String> =
        words.values.filter { it.state == WordState.UNDERSTOOD }
            .sortedWith(compareBy<Word> { it.understoodNight }.thenBy { it.form })
            .take(params.maxPromotions).map { it.form }

    val understands: Int get() = words.values.count { it.state != WordState.HEARD }
    val says: Int get() = words.values.count { it.state == WordState.SAID }

    // ---------------------------------------------------------------- touch and habituation

    private fun onTouch(e: Event) {
        val g = e.str("gesture") ?: return
        habituate("touch:$g", e.t)
        // Something different wakes the faded responses back up.
        for ((k, s) in hab) if (k.startsWith("touch:") && k != "touch:$g") s.h = maxOf(gainAt(k, e.t), params.dishabituateTo).also { s.last = e.t }
        val s = touch.getOrPut(g) { TouchStat() }
        s.valence += params.alpha * ((e.num("outcome") ?: 0L) / 1000.0 - s.valence)
        s.n++
    }

    /** How strongly it would respond to [stim] right now: 1 fresh, falling with repeats, recovering with rest. */
    fun gainAt(stim: String, t: Long): Double {
        val s = hab[stim] ?: return 1.0
        var h = s.h
        repeat(((t - s.last) / 60_000L).coerceIn(0L, 2_000L).toInt()) { h += (1.0 - h) * params.habRecoverPerMin }
        return h
    }

    private fun habituate(stim: String, t: Long) {
        val h = gainAt(stim, t)
        hab.getOrPut(stim) { Hab() }.also { it.h = h * params.habDecay; it.last = t }
    }

    // ---------------------------------------------------------------- actions

    private fun onAct(e: Event) {
        val key = "${e.str("ctx") ?: return}|${e.str("action") ?: return}"
        val s = actions.getOrPut(key) { ActionStat() }
        s.q += params.alpha * ((e.num("reward") ?: 0L) / 1000.0 - s.q)
        s.n++
    }

    /** A pat or a poke on something it said: babble sounds gain or lose value, words gain a use. */
    private fun onMarker(e: Event) {
        val r = if (e.str("kind") == "pat") 1.0 else -1.0
        for (f in e.strs("forms")) {
            if (f in BABBLE) actions.getOrPut("babble|$f") { ActionStat() }.also { it.q += params.alpha * (r - it.q); it.n++ }
            if (r > 0) words[f]?.let { it.uses++ }
        }
    }

    fun q(ctx: String, action: String): Double = actions["$ctx|$action"]?.q ?: 0.0

    /** Softmax choice among [options] by learned value. The caller supplies the randomness and logs what was chosen. */
    fun pickAction(ctx: String, options: List<String>, rng: Rng): String {
        val weights = options.map { StrictMath.exp(q(ctx, it) / params.temperature) }
        var roll = rng.nextDouble() * weights.sum()
        for (i in options.indices) { roll -= weights[i]; if (roll < 0) return options[i] }
        return options.last()
    }

    // ---------------------------------------------------------------- controls

    /** Ablation: wipe what it learned about words, leaving everything else. For experiments only. */
    fun lesionWords() { words.clear() }

    /** A fingerprint of the whole learned state, exact to the last bit. */
    fun digest(): String {
        fun bits(d: Double) = java.lang.Double.doubleToRawLongBits(d).toString(16)
        val sb = StringBuilder("nights=$nights;")
        for (w in words.values) {
            sb.append("w:${w.form},${w.state},${w.heard},${w.uses},${w.understoodNight},${w.saidNight}")
            w.v.forEach { (r, x) -> sb.append(",$r=${bits(x)}/${w.cooc[r] ?: 0}") }
            sb.append(';')
        }
        touch.forEach { (g, s) -> sb.append("t:$g,${bits(s.valence)},${s.n};") }
        actions.forEach { (k, s) -> sb.append("a:$k,${bits(s.q)},${s.n};") }
        hab.forEach { (k, s) -> sb.append("h:$k,${bits(s.h)},${s.last};") }
        return Canon.sha256(sb.toString())
    }

    companion object {
        /** Bump when [apply] changes meaning, so old logs are not replayed under new rules unnoticed. */
        const val VERSION = "zero-0.1"

        /**
         * The sounds it can make from birth: a motor prior, like a baby's babble.
         * They mean nothing until something gives them meaning.
         */
        val BABBLE = listOf("ba", "da", "ga", "ma", "na", "pa", "bu", "du", "mu", "bi", "di", "gu")
    }
}
