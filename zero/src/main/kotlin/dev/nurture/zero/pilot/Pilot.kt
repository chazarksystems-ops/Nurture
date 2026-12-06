package dev.nurture.zero.pilot

import dev.nurture.zero.Learner
import dev.nurture.zero.Mind
import dev.nurture.zero.Params
import dev.nurture.zero.Rng

/**
 * The headless pilot: a tiny world with no phone, no screen and no model.
 *
 * World: a few objects known to the creature only as opaque ids, shown two
 * at a time. A caregiver gives each object an arbitrary made-up symbol,
 * assigned at random per agent, so nothing about a symbol hints at its object.
 *
 * Two questions, each with controls that should NOT learn:
 *  1. Symbol grounding: after hearing symbols alongside objects, does it pick
 *     the right object for a symbol more often than chance (1 in 2)?
 *  2. Contingency: when one action reliably pays off, does it come to choose it
 *     more often than chance (1 in [OBJECTS])?
 *
 * Testing is isolated from learning: test trials write no events, and the
 * tester's answer key is never shown to the creature.
 *
 * This is an exploratory smoke run. No thresholds were frozen beforehand, so
 * it is not an entry in the experiment register.
 */
const val OBJECTS = 4
const val LABEL_EPISODES = 60
const val TEST_TRIALS = 200
const val ACT_TRIALS = 80
const val ACT_SCORED_LAST = 20

enum class Grounding(val what: String) {
    ATTENDED("caregiver names what it is looking at"),
    CROSS_SITUATIONAL("names one of two things, no attention cue"),
    SHUFFLED("control: symbols unrelated to what is present"),
    FROZEN("control: learning switched off"),
    LESIONED("control: trained, then word table wiped"),
}

enum class Agency(val what: String) {
    CONTINGENT("one action pays off"),
    YOKED("control: same rewards, unrelated to its actions"),
    FROZEN("control: learning switched off"),
}

class GroundingResult(val pre: Double, val post: Double, val understood: Int, val said: Int)

private fun symbols(rng: Rng): List<String> {
    val c = "ktpsmnlrvzbdg"; val v = "aeiou"
    val out = LinkedHashSet<String>()
    while (out.size < OBJECTS) out += "" + c[rng.nextInt(c.length)] + v[rng.nextInt(v.length)] + c[rng.nextInt(c.length)]
    return out.toList()
}

/** Two-alternative test: target and one distractor on show, the symbol is spoken, which does it pick? */
private fun comprehension(mind: Mind, objects: List<String>, symbolOf: Map<String, String>, rng: Rng): Double {
    var right = 0
    repeat(TEST_TRIALS) {
        val scene = rng.shuffled(objects).take(2)
        val target = scene[rng.nextInt(2)]
        val pick = mind.choose(symbolOf.getValue(target), scene) ?: scene[rng.nextInt(2)]
        if (pick == target) right++
    }
    return right.toDouble() / TEST_TRIALS
}

fun runGrounding(cond: Grounding, seed: Long): GroundingResult {
    val world = Rng(seed)            // decides scenes and labels: the same for every condition of this agent
    val tester = Rng(seed xor 0x5eed) // decides test trials
    val objects = List(OBJECTS) { "o$it" }
    val syms = symbols(world)
    val symbolOf = objects.zip(world.shuffled(syms)).toMap()
    val learner = Learner.open(null, Params(plastic = cond != Grounding.FROZEN))
    var t = 1_000L
    objects.forEach { learner.drop(it, t++) }
    val pre = comprehension(learner.mind, objects, symbolOf, tester)

    repeat(LABEL_EPISODES) {
        t += 20_000
        val scene = world.shuffled(objects).take(2)
        val target = scene[world.nextInt(2)]
        val unrelated = syms[world.nextInt(syms.size)]   // drawn every time so all conditions see the same world
        when (cond) {
            Grounding.CROSS_SITUATIONAL ->
                learner.hear(listOf(symbolOf.getValue(target)), scene, null, "caregiver", t)
            Grounding.SHUFFLED -> {
                learner.attend(target, "own", t)
                learner.hear(listOf(unrelated), scene, target, "caregiver", t + 1)
            }
            else -> {
                // The creature looks at one thing; the caregiver follows its gaze and names that thing.
                learner.attend(target, "own", t)
                learner.hear(listOf(symbolOf.getValue(target)), scene, target, "caregiver", t + 1)
            }
        }
    }
    learner.night(t + 8 * 3_600_000L)
    if (cond == Grounding.LESIONED) learner.mind.lesionWords()
    val post = comprehension(learner.mind, objects, symbolOf, tester)
    return GroundingResult(pre, post, learner.mind.understands, learner.mind.says)
}

/** Returns the share of the last [ACT_SCORED_LAST] choices that were the paying action, and the rewards it saw. */
fun runAgency(cond: Agency, seed: Long, yokedRewards: List<Long>? = null): Pair<Double, List<Long>> {
    val world = Rng(seed)
    // The yoked twin makes its own choices: only the rewards are borrowed.
    val own = Rng(if (cond == Agency.YOKED) seed xor 0x70c3d else seed xor 0xac7)
    val options = List(OBJECTS) { "interact:o$it" }
    val paying = options[world.nextInt(options.size)]
    val learner = Learner.open(null, Params(plastic = cond != Agency.FROZEN))
    val rewards = ArrayList<Long>()
    var hits = 0
    var t = 1_000L
    repeat(ACT_TRIALS) { i ->
        t += 8_000
        val a = learner.mind.pickAction("play", options, own)
        val r = when (cond) {
            Agency.YOKED -> yokedRewards!![i]            // what its twin earned on this trial, whatever this one did
            else -> if (a == paying) 1000L else 0L
        }
        rewards += r
        learner.act("play", a, r, t)
        if (i >= ACT_TRIALS - ACT_SCORED_LAST && a == paying) hits++
    }
    return hits.toDouble() / ACT_SCORED_LAST to rewards
}

private fun mean(x: List<Double>) = x.sum() / x.size
private fun sd(x: List<Double>): Double { val m = mean(x); return Math.sqrt(x.sumOf { (it - m) * (it - m) } / (x.size - 1)) }
private fun row(name: String, what: String, x: List<Double>, extra: String = "") =
    "| %s | %s | %.2f | %.2f | %.2f | %.2f |%s".format(name, what, mean(x), sd(x), x.min(), x.max(), extra)

/** Optional argument: how many agents per condition (default 30). */
fun main(args: Array<String>) {
    val AGENTS = args.firstOrNull()?.toIntOrNull() ?: 30
    val seeds = List(AGENTS) { 1000L + it }
    println("# Near-zero pilot receipt")
    println()
    println("Learner ${Mind.VERSION}, ${Params()}")
    println("$AGENTS independent agents per condition (seeds ${seeds.first()}..${seeds.last()}), $OBJECTS objects, two on show at a time.")
    println("Exploratory smoke run: no thresholds were frozen beforehand.")
    println()
    println("## 1. Symbol grounding (share of correct picks, chance 0.50)")
    println()
    println("$LABEL_EPISODES naming episodes, then one night, then $TEST_TRIALS test trials per agent.")
    println()
    println("| Condition | What happens | Mean after | SD | Min | Max | Mean before | Understood | Said after night |")
    println("|---|---|---|---|---|---|---|---|---|")
    for (c in Grounding.values()) {
        val rs = seeds.map { runGrounding(c, it) }
        println(row(c.name.lowercase(), c.what, rs.map { it.post },
            " %.2f | %.1f | %.1f |".format(mean(rs.map { it.pre }), mean(rs.map { it.understood.toDouble() }), mean(rs.map { it.said.toDouble() }))))
    }
    println()
    println("## 2. Contingency (share of the last $ACT_SCORED_LAST of $ACT_TRIALS choices that were the paying action, chance %.2f)".format(1.0 / OBJECTS))
    println()
    println("| Condition | What happens | Mean | SD | Min | Max |")
    println("|---|---|---|---|---|---|")
    val contingent = seeds.map { runAgency(Agency.CONTINGENT, it) }
    println(row("contingent", Agency.CONTINGENT.what, contingent.map { it.first }))
    println(row("yoked", Agency.YOKED.what, seeds.mapIndexed { i, s -> runAgency(Agency.YOKED, s, contingent[i].second).first }))
    println(row("frozen", Agency.FROZEN.what, seeds.map { runAgency(Agency.FROZEN, it).first }))
}
