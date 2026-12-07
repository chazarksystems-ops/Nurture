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

enum class Taste(val what: String) {
    PAIRED("one feature goes with good feelings, another with bad"),
    SHUFFLED("control: same feelings, handed out at random"),
    FROZEN("control: learning switched off"),
    LESIONED("control: trained, then likes and fears wiped"),
}

const val TASTE_THINGS = 12
const val TASTE_VISITS = 40
const val TASTE_TESTS = 40

/**
 * Likes and fears. Things carry four opaque features (one value each of
 * four kinds). For each agent one random feature value is "good" and another
 * of the same kind is "bad": being with a thing that has it feels good or bad.
 * Test: brand-new things it has never met, half with the good feature and half
 * with the bad. Does it expect the right feeling? Chance is 0.50. New things
 * have new ids, so remembering individual things cannot help.
 */
fun runTaste(cond: Taste, seed: Long): Double {
    val world = Rng(seed)
    val tester = Rng(seed xor 0x7a57e)
    val kinds = listOf("a", "b", "c", "d")
    fun thing(rng: Rng, force: String? = null): List<String> =
        kinds.map { k -> if (force != null && force.startsWith("$k:")) force else "$k:${rng.nextInt(3)}" }
    val kind = kinds[world.nextInt(kinds.size)]
    val good = "$kind:0"; val bad = "$kind:1"
    val learner = Learner.open(null, Params(plastic = cond != Taste.FROZEN))
    var t = 1_000L
    val things = List(TASTE_THINGS) { i -> "t$i" to thing(world, if (i % 3 == 0) good else if (i % 3 == 1) bad else "$kind:2") }
    things.forEach { (id, props) -> learner.drop(id, t++, props) }
    repeat(TASTE_VISITS) {
        t += 15_000
        val (id, props) = things[world.nextInt(things.size)]
        val real = if (good in props) 1000L else if (bad in props) -1000L else 0L
        val random = listOf(1000L, -1000L, 0L)[world.nextInt(3)]
        learner.attend(id, "own", t)
        learner.feel(id, if (cond == Taste.SHUFFLED) random else real, "pilot", t + 1)
    }
    if (cond == Taste.LESIONED) learner.mind.lesionPrefs()
    var right = 0
    repeat(TASTE_TESTS) { i ->
        val wantGood = i % 2 == 0
        val id = "new$i"
        learner.drop(id, t++, thing(tester, if (wantGood) good else bad))   // meeting a thing teaches nothing by itself
        val liking = learner.mind.liking(id)
        val saysGood = if (liking == 0.0) tester.nextInt(2) == 0 else liking > 0
        if (saysGood == wantGood) right++
    }
    return right.toDouble() / TASTE_TESTS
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
    println("| Condition | What happens | Mean after | SD | Min | Max | Mean before | Understood at the end | Said after night |")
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
    println()
    println("## 3. Likes and fears (share of never-seen things whose feeling it expects correctly, chance 0.50)")
    println()
    println("$TASTE_THINGS things, $TASTE_VISITS visits, then $TASTE_TESTS brand-new things per agent.")
    println()
    println("| Condition | What happens | Mean | SD | Min | Max |")
    println("|---|---|---|---|---|---|")
    for (c in Taste.values()) println(row(c.name.lowercase(), c.what, seeds.map { runTaste(c, it) }))
    printKinds(seeds)
}

enum class Kinds(val what: String) {
    PAIRED("each word is said about things of one shape, in any colour"),
    SHUFFLED("control: each naming uses a word picked at random"),
    FROZEN("control: learning switched off"),
}

/**
 * Words for kinds. Three shapes, each with its own made-up word. The caregiver
 * names [KIND_NAMINGS] things (random shape, random colour from 4), each while
 * the creature looks at it, with one other random thing present. Test: for each
 * shape, a never-seen colour (hue 5) of that shape next to one of another shape;
 * does the word make it turn to the right one? Returns share correct (chance 0.5,
 * counting no turn as a coin flip).
 */
const val KIND_NAMINGS = 18

fun runKinds(c: Kinds, seed: Long): Double {
    val rng = Rng(seed)
    val l = Learner.open(null, Params(plastic = c != Kinds.FROZEN))
    val words = List(3) { "k" + rng.nextInt(100000) }
    fun thing(shape: Int, hue: Int) = "thing:s${shape}h$hue".also { l.drop(it, 0, listOf("shape:$shape", "hue:$hue")) }
    var t = 1L
    repeat(KIND_NAMINGS) {
        val shape = rng.nextInt(3); val hue = rng.nextInt(4)
        val target = thing(shape, hue)
        val other = thing((shape + 1 + rng.nextInt(2)) % 3, rng.nextInt(4))
        val w = if (c == Kinds.SHUFFLED) words[rng.nextInt(3)] else words[shape]
        l.hear(listOf(w), listOf(target, other), target, "naming", t++)
    }
    var score = 0.0
    var n = 0
    for (shape in 0 until 3) for (otherShape in 0 until 3) {
        if (otherShape == shape) continue
        val right = thing(shape, 5); val wrong = thing(otherShape, 5)
        val look = l.mind.lookFor(words[shape], listOf(right, wrong))
        score += when (look) { right -> 1.0; null -> 0.5; else -> 0.0 }
        n++
    }
    return score / n
}

fun printKinds(seeds: List<Long>) {
    println()
    println("## 4. Words for kinds (share of right turns to a never-seen colour, chance 0.50)")
    println()
    println("$KIND_NAMINGS namings of things in 3 shapes and 4 colours, then tests on a fifth colour.")
    println()
    println("| Condition | What happens | Mean | SD | Min | Max |")
    println("|---|---|---|---|---|---|")
    for (c in Kinds.values()) println(row(c.name.lowercase(), c.what, seeds.map { runKinds(c, it) }))
}
