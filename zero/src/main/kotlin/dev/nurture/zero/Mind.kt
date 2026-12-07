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
    /** ...and leads the runner-up by this much... */
    val understoodMargin: Double = 0.2,
    /** ...and that referent was there for at least this share of the times the word was heard. */
    val understoodShare: Double = 0.6,
    /** An understood word is lost again if its strength falls below this... */
    val loseAt: Double = 0.5,
    /** ...or its share of hearings falls below this, or it starts pointing at something else. */
    val loseShare: Double = 0.4,
    /** How hard a poke on a said word pulls the word away from the thing it was said about. */
    val correctRate: Double = 0.5,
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
    /** Most words that can settle during a daytime nap. */
    val napPromotions: Int = 2,
    /** A word not yet understood makes it glance at its best referent once that link is this strong (about 2 namings). */
    val glanceAt: Double = 0.5,
    /** Rewards in a word's own situation take over from the general one after about this many of them. */
    val ownContextAfter: Int = 3,
    /** A word said about a thing also binds to the thing's features, at this share of the rate. */
    val featureRate: Double = 0.7,
    /** A feature whose link to a word is this strong is part of the kind of thing the word means. */
    val kindCoreAt: Double = 0.7,
    /** A word can mean a kind of thing only after it was said about this many different things. */
    val kindExamples: Int = 2,
    /** Associability (Pearce-Hall): how much of the last surprise a feature's learning rate keeps. */
    val assocKeep: Double = 0.7,
    /** A feeling this far from what it expected of a thing is a surprise: it looks again (its interest comes back). */
    val surpriseAt: Double = 0.6,
    /** False freezes all learning: the "frozen learner" control. */
    val plastic: Boolean = true,
)

enum class WordState { HEARD, UNDERSTOOD, SAID }

/** Prefix of a word's meaning when it means a kind of thing (a set of features) rather than one thing. */
const val KIND = "kind:"

class Word(val form: String) {
    var state = WordState.HEARD
    /** Times it was heard. */
    var heard = 0
    /** Times it said the word and was patted for it. */
    var uses = 0
    var understoodNight = -1
    var saidNight = -1
    /** The referent it settled on when it came to understand the word. */
    var meaning: String? = null
    /** Times it understood the word and then lost it again. */
    var lost = 0
    /** Corrections: times it was poked for using the word about a referent. */
    val against = TreeMap<String, Int>()
    /** Association strength to each referent it has been heard with. */
    val v = TreeMap<String, Double>()
    /** Raw co-occurrence counts, kept as the evidence behind [v]. */
    val cooc = TreeMap<String, Int>()
    /** Association strength to each feature of things it was said about (shape, colour, size...). */
    val fv = TreeMap<String, Double>()
    /** The different things it was said about while it was looking at them. */
    val examples = java.util.TreeSet<String>()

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
    /** What it has come to feel about each feature of things: above 0 liked, below 0 feared. */
    val prefs = TreeMap<String, ActionStat>()
    /** The features of each thing it has met. Opaque keys: it knows them apart, not what they are. */
    private val features = TreeMap<String, List<String>>()
    /** Action values, keyed "context|action". */
    val actions = TreeMap<String, ActionStat>()
    private val hab = TreeMap<String, Hab>()
    /** Associability of each feature: high after surprises, so it learns about them faster (Pearce-Hall). */
    val assoc = TreeMap<String, Double>()
    /** The last surprise each thing gave it: how far a feeling was from what it expected. */
    val surprise = TreeMap<String, Double>()
    var nights = 0
        private set
    var events = 0L
        private set

    /** An event that was taken back: counted, and otherwise passed over. */
    fun skip() { events++ }

    fun apply(e: Event) {
        events++
        if (e.type == "night") nights = (e.num("night") ?: (nights + 1L)).toInt()
        if (!params.plastic) return
        when (e.type) {
            "item.drop" -> e.str("item")?.let { features[it] = e.strs("props").sorted() }
            "feel" -> onFeel(e)
            "attend" -> e.str("target")?.let { habituate("see:$it", e.t) }
            "sense" -> e.str("stim")?.let { habituate("sense:$it", e.t) }
            "label" -> onLabel(e)
            "touch" -> onTouch(e)
            "marker" -> onMarker(e)
            "act" -> onAct(e)
            "night", "nap" -> e.strs("promoted").forEach { f ->
                words[f]?.takeIf { it.state == WordState.UNDERSTOOD }?.let { it.state = WordState.SAID; it.saidNight = nights }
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
        // How ready it was to learn (its drives), logged with the event so replay is exact. Old events: 1.
        val gain = (e.num("gain") ?: 1000L) / 1000.0
        val rate = params.alpha * gain * (if (attended != null) 1.0 else params.unattendedFactor)
        // Said about a thing it was looking at: the word also binds to that thing's features,
        // and away from the features of the other things present.
        val seen = attended?.let { features[it] }?.takeIf { it.isNotEmpty() }
        val around = if (seen != null) present.flatMap { features[it] ?: emptyList() }.toSet() + seen else emptySet()
        for (form in e.strs("forms")) {
            val w = words.getOrPut(form) { Word(form) }
            w.heard++
            for (r in targets) w.cooc[r] = (w.cooc[r] ?: 0) + 1
            for (r in (w.v.keys + targets).toSortedSet()) {
                val cur = w.v[r] ?: 0.0
                w.v[r] = cur + rate * ((if (r in targets) 1.0 else 0.0) - cur)
            }
            if (seen != null) {
                w.examples += attended!!
                for (f in (w.fv.keys + around).toSortedSet()) {
                    val cur = w.fv[f] ?: 0.0
                    w.fv[f] = cur + rate * params.featureRate * ((if (f in seen) 1.0 else 0.0) - cur)
                }
            }
            judge(w)
        }
    }

    /**
     * Decides, from the evidence as it stands, whether a word is understood.
     * It works both ways: a word that stops passing is lost again and has to
     * be re-learned, whether or not it had already been said.
     */
    private fun judge(w: Word) {
        val top = w.ranked()
        if (top.isEmpty() || w.heard == 0) return
        val (best, strength) = top[0]
        val lead = strength - (top.getOrNull(1)?.second ?: 0.0)
        val share = ((w.cooc[best] ?: 0) - (w.against[best] ?: 0)).toDouble() / w.heard
        val kind = kindOf(w)
        if (w.state == WordState.HEARD) {
            if (strength >= params.understoodAt && lead >= params.understoodMargin && share >= params.understoodShare) {
                w.state = WordState.UNDERSTOOD
                w.understoodNight = nights
                w.meaning = best
            } else if (kind != null) {
                w.state = WordState.UNDERSTOOD
                w.understoodNight = nights
                w.meaning = kind
            }
        } else if (w.meaning?.startsWith(KIND) == true) {
            // A kind of thing: it holds while the evidence still points at a kind (which may sharpen).
            if (kind != null) w.meaning = kind else lose(w)
        } else if (strength < params.loseAt || share < params.loseShare || best != w.meaning) {
            // Said about a second, similar thing: rather than lose the word, it may now mean the kind.
            if (kind != null) w.meaning = kind else lose(w)
        }
    }

    private fun lose(w: Word) {
        w.state = WordState.HEARD
        w.understoodNight = -1; w.saidNight = -1; w.meaning = null
        w.lost++
    }

    /** The features that make up a word's kind, strongest links only. */
    fun coreOf(w: Word): List<String> = w.fv.filter { it.value >= params.kindCoreAt }.keys.toList()

    private fun hasAll(thing: String, core: List<String>): Boolean {
        val fs = features[thing] ?: return false
        return core.all { it in fs }
    }

    /**
     * The kind of thing a word means, as "kind:" and its core features, or null.
     * Needs [Params.kindExamples] different things that share the core, and those
     * things must account for at least [Params.understoodShare] of its hearings.
     */
    private fun kindOf(w: Word): String? {
        if (w.examples.size < params.kindExamples) return null
        val core = coreOf(w)
        if (core.isEmpty()) return null
        val fitting = w.examples.filter { hasAll(it, core) }
        if (fitting.size < params.kindExamples) return null
        val share = (fitting.sumOf { w.cooc[it] ?: 0 } - fitting.sumOf { w.against[it] ?: 0 }).toDouble() / w.heard
        return if (share >= params.understoodShare) KIND + core.joinToString(",") else null
    }

    /** Whether [thing] is of the kind [meaning] names. */
    fun isKind(meaning: String, thing: String): Boolean =
        meaning.startsWith(KIND) && hasAll(thing, meaning.removePrefix(KIND).split(","))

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
        val m = w.meaning
        if (m != null && m.startsWith(KIND)) {
            // A kind: the thing here that fits it, the most familiar one first.
            return present.filter { isKind(m, it) }.sortedWith(compareByDescending<String> { w.v[it] ?: 0.0 }.thenBy { it }).firstOrNull()
        }
        return w.referent?.takeIf { it in present }
    }

    /** The word it would say for [referent]: only words that have been through a night. */
    fun nameFor(referent: String): String? =
        words.values.filter { it.state == WordState.SAID && (it.referent == referent || it.meaning?.let { m -> isKind(m, referent) } == true) }
            .sortedWith(compareByDescending<Word> { it.strength }.thenBy { it.form }).firstOrNull()?.form

    /** Understood words waiting for a night (or a nap), oldest understanding first. */
    fun readyToSettle(max: Int = params.maxPromotions): List<String> =
        words.values.filter { it.state == WordState.UNDERSTOOD }
            .sortedWith(compareBy<Word> { it.understoodNight }.thenBy { it.form })
            .take(max).map { it.form }

    /**
     * Partial understanding: for a word it does not understand yet, the thing
     * among [present] it already half links the word to (strength at least
     * [Params.glanceAt], and ahead of the rest). Null when there is none.
     */
    fun glanceFor(form: String, present: Collection<String>): String? {
        val w = words[form] ?: return null
        if (w.state != WordState.HEARD) return null
        val top = w.ranked(present)
        if (top.isEmpty() || top[0].second < params.glanceAt) return null
        if (top.size > 1 && top[0].second - top[1].second < params.understoodMargin / 2) return null
        return top[0].first
    }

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

    /**
     * A pat or a poke on something it said. Babble sounds gain or lose value.
     * For a word said about a thing, a pat confirms the link and a poke is a
     * correction ("not that") that pulls the word away from the thing.
     */
    private fun onMarker(e: Event) {
        val r = if (e.str("kind") == "pat") 1.0 else -1.0
        val about = e.str("about")
        for (f in e.strs("forms")) {
            if (f in BABBLE) actions.getOrPut("babble|$f") { ActionStat() }.also { it.q += params.alpha * (r - it.q); it.n++ }
            val w = words[f] ?: continue
            if (r > 0) w.uses++
            if (about != null && about in w.v) {
                val cur = w.v.getValue(about)
                if (r > 0) w.v[about] = cur + params.alpha * (1.0 - cur)
                else { w.v[about] = cur - params.correctRate * cur; w.against[about] = (w.against[about] ?: 0) + 1 }
                judge(w)
            }
        }
    }

    // ---------------------------------------------------------------- likes and fears

    /** Everything it can tell about a thing: its features, plus the thing itself. */
    fun featuresOf(item: String): List<String> = (features[item] ?: emptyList()) + "id:$item"

    /**
     * Something felt good or bad while it was with a thing. The feeling is
     * shared out over the thing's features (Rescorla-Wagner: only the part it
     * did not already expect is learned), so it carries over to new things
     * that share those features.
     */
    private fun onFeel(e: Event) {
        val item = e.str("item") ?: return
        val fs = featuresOf(item)
        val error = (e.num("outcome") ?: 0L) / 1000.0 - fs.sumOf { prefs[it]?.q ?: 0.0 }
        val size = Math.abs(error).coerceAtMost(1.0)
        surprise[item] = size
        for (f in fs) {
            // Pearce-Hall: features that surprised it lately are learned about faster. Starts at 0.5 (rate x1).
            val a = assoc[f] ?: 0.5
            prefs.getOrPut(f) { ActionStat() }.also { it.q += params.alpha * (0.5 + a) / fs.size * error; it.n++ }
            assoc[f] = params.assocKeep * a + (1 - params.assocKeep) * size
        }
        // A big surprise makes the thing interesting again: it goes back to look.
        if (size >= params.surpriseAt) hab["see:$item"]?.let { it.h = 1.0; it.last = e.t }
    }

    /** How it expects a thing to feel, -1 feared to 1 liked. 0 for something with no familiar feature. */
    fun liking(item: String): Double = featuresOf(item).sumOf { prefs[it]?.q ?: 0.0 }.coerceIn(-1.0, 1.0)

    fun q(ctx: String, action: String): Double = actions["$ctx|$action"]?.q ?: 0.0

    /** Softmax choice among [options] by learned value. The caller supplies the randomness and logs what was chosen. */
    fun pickAction(ctx: String, options: List<String>, rng: Rng): String {
        val weights = options.map { StrictMath.exp(q(ctx, it) / params.temperature) }
        var roll = rng.nextDouble() * weights.sum()
        for (i in options.indices) { roll -= weights[i]; if (roll < 0) return options[i] }
        return options.last()
    }

    /** How many rewards it has had for anything in [ctx]. */
    fun rewardsIn(ctx: String): Int = actions.subMap("$ctx|", "$ctx|\uffff").values.sumOf { it.n }

    /**
     * Softmax choice in a situation that has a general form ([base], such as
     * "heard") and a particular one ([ctx], such as "heard:hello"). Until the
     * particular one has had [Params.ownContextAfter] rewards, what was learned
     * in the general one carries over; after that the particular one decides.
     */
    fun pickActionIn(ctx: String, base: String, options: List<String>, rng: Rng): String {
        val own = (rewardsIn(ctx).toDouble() / params.ownContextAfter).coerceIn(0.0, 1.0)
        val weights = options.map { StrictMath.exp((own * q(ctx, it) + (1 - own) * q(base, it)) / params.temperature) }
        var roll = rng.nextDouble() * weights.sum()
        for (i in options.indices) { roll -= weights[i]; if (roll < 0) return options[i] }
        return options.last()
    }

    // ---------------------------------------------------------------- controls

    /** Ablation: wipe what it learned about words, leaving everything else. For experiments only. */
    fun lesionWords() { words.clear() }

    /** Ablation: wipe its likes and fears. For experiments only. */
    fun lesionPrefs() { prefs.clear() }

    /** A fingerprint of the whole learned state, exact to the last bit. */
    fun digest(): String {
        fun bits(d: Double) = java.lang.Double.doubleToRawLongBits(d).toString(16)
        val sb = StringBuilder("nights=$nights;")
        for (w in words.values) {
            sb.append("w:${w.form},${w.state},${w.heard},${w.uses},${w.understoodNight},${w.saidNight},${w.meaning},${w.lost}")
            w.v.forEach { (r, x) -> sb.append(",$r=${bits(x)}/${w.cooc[r] ?: 0}/${w.against[r] ?: 0}") }
            w.fv.forEach { (f, x) -> sb.append(",f.$f=${bits(x)}") }
            if (w.examples.isNotEmpty()) sb.append(",ex=${w.examples.joinToString("+")}")
            sb.append(';')
        }
        touch.forEach { (g, s) -> sb.append("t:$g,${bits(s.valence)},${s.n};") }
        actions.forEach { (k, s) -> sb.append("a:$k,${bits(s.q)},${s.n};") }
        prefs.forEach { (k, s) -> sb.append("p:$k,${bits(s.q)},${s.n};") }
        assoc.forEach { (k, a) -> sb.append("as:$k,${bits(a)};") }
        surprise.forEach { (k, a) -> sb.append("su:$k,${bits(a)};") }
        features.forEach { (k, f) -> sb.append("f:$k=${f.joinToString(",")};") }
        hab.forEach { (k, s) -> sb.append("h:$k,${bits(s.h)},${s.last};") }
        return Canon.sha256(sb.toString())
    }

    companion object {
        /** Bump when [apply] changes meaning, so old logs are not replayed under new rules unnoticed. */
        const val VERSION = "zero-0.5"

        /**
         * The sounds it can make from birth: a motor prior, like a baby's babble.
         * They mean nothing until something gives them meaning.
         */
        val BABBLE = listOf("ba", "da", "ga", "ma", "na", "pa", "bu", "du", "mu", "bi", "di", "gu")
    }
}
