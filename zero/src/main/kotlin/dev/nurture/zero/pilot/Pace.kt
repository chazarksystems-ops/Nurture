package dev.nurture.zero.pilot

import dev.nurture.zero.Learner
import dev.nurture.zero.Mind
import dev.nurture.zero.Params
import dev.nurture.zero.Rng
import dev.nurture.zero.WordState

/**
 * Pacing study for the first session: how soon a new user sees learning.
 *
 * A simulated user opens the app on a fresh creature and says "hello" every
 * [SAY_EVERY_S] seconds. When the creature answers with "looked at you" the
 * user taps to reward it (with probability [PAT_CHANCE]). A word heard while it
 * is facing the user binds to "you"; otherwise it spreads over what is present.
 * The app's rules are mirrored here: facing the user lasts [FACING_S] seconds
 * after a look-you sign; a reward goes to the word's own situation in full and
 * to the general "heard" situation at half.
 *
 * Exploratory, for tuning numbers. Not an experiment-register entry.
 */
const val SAY_EVERY_S = 15
const val PAT_CHANCE = 0.8
const val FACING_S = 8
const val SESSION_S = 15 * 60
/** Chance the user notices a look-you and answers within its facing window (after 3 s). */
const val RESPONSIVE = 0.6

data class PaceResult(val firstPatS: Int?, val helloUnderstoodS: Int?, val hearings: Int?, val lookYouShare: Double, val leakToNewWord: Double)

fun runPace(seed: Long, options: List<String>, perWord: Boolean, params: Params = Params(), present: List<String> = listOf("you")): PaceResult {
    val learner = Learner.open(null, params)
    val rng = Rng(seed)
    var facingUntil = -1
    var firstPat: Int? = null
    var understood: Int? = null
    var hearings: Int? = null
    var n = 0
    var t = 0
    while (t < SESSION_S) {
        val ms = t * 1000L
        val facing = t <= facingUntil
        learner.hear(listOf("hello"), present, if (facing) "you" else null, "talk", ms)
        n++
        if (understood == null && learner.wordInfo("hello")?.first == WordState.UNDERSTOOD) { understood = t; hearings = n }
        val ctx = if (perWord) "heard:hello" else "heard"
        val sign = if (perWord) learner.signIn(ctx, "heard", options, rng, ms) else learner.sign(ctx, options, rng, ms)
        if (sign == "look-you") {
            facingUntil = t + FACING_S
            if (rng.nextDouble() < PAT_CHANCE) {
                learner.act(ctx, sign, 1000, ms)
                if (perWord) learner.act("heard", sign, 500, ms)
                if (firstPat == null) firstPat = t
            }
        }
        t += if (sign == "look-you" && rng.nextDouble() < RESPONSIVE) 3 else SAY_EVERY_S
    }
    // After the session: how often it looks at you on "hello", and on a word it has never heard.
    fun share(ctx: String) = (0 until 400).count {
        val a = if (perWord) learner.mind.pickActionIn(ctx, "heard", options, rng) else learner.mind.pickAction("heard", options, rng)
        a == "look-you"
    } / 400.0
    return PaceResult(firstPat, understood, hearings, share("heard:hello"), share("heard:ball"))
}

private fun medN(x: List<Int?>): String = x.filterNotNull().sorted().let { if (it.isEmpty()) "-" else it[it.size / 2].toString() }

private fun med(x: List<Int?>): String {
    val v = x.filterNotNull().sorted()
    if (v.isEmpty()) return "never"
    val m = v[v.size / 2]
    val miss = x.size - v.size
    return "%d:%02d".format(m / 60, m % 60) + (if (miss > 0) " ($miss never)" else "")
}

fun main(args: Array<String>) {
    val agents = args.firstOrNull()?.toIntOrNull() ?: 200
    println("# Pacing study: first session")
    println()
    println("Learner ${Mind.VERSION}. $agents simulated users per row; \"hello\" every $SAY_EVERY_S s, or 3 s after a look-you ${(RESPONSIVE * 100).toInt()}% of the time; look-you rewarded ${(PAT_CHANCE * 100).toInt()}% of the time; facing lasts $FACING_S s.")
    for ((present, tank) in listOf(listOf("you") to "Empty tank", listOf("you", "thing:a") to "One thing in the tank")) {
    println()
    println("## $tank")
    println()
    println("| Signs on hearing | Reward situation | Temperature | First reward (median m:s) | \"hello\" understood (median m:s) | Hearings needed (median) | Looks at you on \"hello\" after 15 min | Looks at you on a new word |")
    println("|---|---|---|---|---|---|---|---|")
    val four = listOf("look-you", "tilt", "peek", "none")
    val three = listOf("look-you", "peek", "none")
    for ((opts, label) in listOf(four to "4 (today)", three to "3 (early repertoire)"))
        for (perWord in listOf(false, true))
            for (temp in listOf(0.3, 0.25)) {
                val p = Params(temperature = temp)
                val rs = (0 until agents).map { runPace(5000L + it, opts, perWord, p, present) }
                println("| %s | %s | %.2f | %s | %s | %s | %.2f | %.2f |".format(label, if (perWord) "per word, half to general" else "general only", temp,
                    med(rs.map { it.firstPatS }), med(rs.map { it.helloUnderstoodS }), medN(rs.map { it.hearings }),
                    rs.map { it.lookYouShare }.average(), rs.map { it.leakToNewWord }.average()))
            }
    }
}
