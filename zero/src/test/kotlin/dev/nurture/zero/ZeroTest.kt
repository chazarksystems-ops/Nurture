package dev.nurture.zero

import dev.nurture.zero.pilot.Agency
import dev.nurture.zero.pilot.Grounding
import dev.nurture.zero.pilot.Taste
import dev.nurture.zero.pilot.runTaste
import dev.nurture.zero.pilot.runAgency
import dev.nurture.zero.pilot.runGrounding
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ZeroTest {
    private fun tmp() = File(createTempDirectory("zero").toFile(), "events.jsonl")

    // ---------------------------------------------------------------- the log

    @Test fun canonicalJsonSortsKeysAndRoundTrips() {
        val v = mapOf("b" to listOf(1L, true, null, "x\"y\n"), "a" to mapOf("z" to -5L, "é" to "ü"))
        val s = Canon.encode(v)
        assertEquals("""{"a":{"z":-5,"é":"ü"},"b":[1,true,null,"x\"y\n"]}""", s)
        assertEquals(s, Canon.encode(Canon.parse(s)))
        assertFailsWith<IllegalArgumentException> { Canon.encode(mapOf("x" to 0.5)) }
        assertFailsWith<IllegalArgumentException> { Canon.parse("""{"x":0.5}""") }
    }

    /** Golden vector: the digest below was computed outside this code (Python hashlib). */
    @Test fun eventHashMatchesGoldenVector() {
        val e = Event.make(0, 1000, "label", mapOf("forms" to listOf("kiv"), "present" to listOf("o1", "o2"), "attended" to "o1", "source" to "talk"), Event.GENESIS)
        assertEquals(GOLDEN, e.hash)
    }

    @Test fun replayRebuildsTheSameMind() {
        val f = tmp()
        val a = Learner.open(f)
        val rng = Rng(7)
        a.drop("o1", 10); a.drop("o2", 11)
        repeat(6) { i -> a.attend("o1", "own", 100L + i * 30_000); a.hear(listOf("kiv"), listOf("o1", "o2"), "o1", "talk", 101L + i * 30_000) }
        a.touch("tap", 1000, 400_000); a.touch("tap", 1000, 401_000); a.touch("hold", -500, 402_000)
        a.marker(true, a.utter("o1", rng, 403_000).forms, 404_000)
        a.night(500_000)
        a.act("play", "interact:o1", 1000, 600_000)
        a.drop("o3", 600_100, listOf("hue:2", "soft:1")); a.feel("o3", 1000, "touch", 600_200)
        a.marker(false, listOf("kiv"), 600_300, about = "o1")
        a.close()
        val b = Learner.open(f)
        assertEquals(a.digest(), b.digest())
        assertEquals(a.head, b.head)
        assertEquals(EventLog.verify(f), b.eventCount)
        b.close()
    }

    @Test fun tamperingIsCaught() {
        val f = tmp()
        Learner.open(f).apply { drop("o1", 1); hear(listOf("kiv"), listOf("o1"), "o1", "talk", 2); close() }
        val lines = f.readLines()
        f.writeText(lines.joinToString("\n") { it.replace("kiv", "kov") } + "\n")
        assertFailsWith<LogCorrupt> { Learner.open(f) }
        // Dropping a line and reordering lines are caught too.
        f.writeText((lines.take(1) + lines.drop(2)).joinToString("\n") + "\n")
        assertFailsWith<LogCorrupt> { EventLog.verify(f) }
        f.writeText(listOf(lines[1], lines[0], lines[2]).joinToString("\n") + "\n")
        assertFailsWith<LogCorrupt> { EventLog.verify(f) }
    }

    @Test fun tornLastLineFromACrashIsCutOff() {
        val f = tmp()
        Learner.open(f).apply { drop("o1", 1); drop("o2", 2); close() }
        val whole = f.readText()
        f.appendText("""{"data":{"item":"o3"},"hash":"ab""")
        val l = Learner.open(f)
        assertTrue(l.tornTail)
        assertEquals(3, l.eventCount)
        l.drop("o3", 3); l.close()
        assertTrue(f.readText().startsWith(whole))
        assertEquals(4, EventLog.verify(f))
    }

    // ---------------------------------------------------------------- learning rules

    @Test fun bornKnowingNothing() {
        val l = Learner.open(null)
        assertEquals(0, l.mind.words.size)
        assertNull(l.mind.choose("kiv", listOf("o1", "o2")))
        assertNull(l.mind.nameFor("o1"))
    }

    @Test fun attendedNamingFollowsTheDeltaRule() {
        val l = Learner.open(null)
        val seen = ArrayList<Double>()
        var understoodAt = -1
        repeat(5) { i ->
            val r = l.hear(listOf("kiv"), listOf("o1", "o2"), "o1", "talk", 10L + i)
            seen += l.mind.words.getValue("kiv").strength
            if (r.newlyUnderstood.isNotEmpty()) understoodAt = i + 1
        }
        // Note 04's toy numbers at alpha 0.3: 0.30, 0.51, 0.66, 0.76, 0.83.
        listOf(0.30, 0.51, 0.657, 0.7599, 0.83193).forEachIndexed { i, x -> assertEquals(x, seen[i], 1e-9) }
        assertEquals(5, understoodAt)
        assertEquals("o1", l.mind.lookFor("kiv", listOf("o1", "o2")))
        assertNull(l.mind.lookFor("kiv", listOf("o2")))
    }

    @Test fun wordsAreSaidOnlyAfterANight() {
        val l = Learner.open(null)
        repeat(5) { l.hear(listOf("kiv"), listOf("o1"), "o1", "talk", 10L + it) }
        assertEquals(1, l.mind.understands); assertEquals(0, l.mind.says)
        assertTrue(!l.utter("o1", Rng(1), 50).isWord)
        assertEquals(listOf("kiv"), l.night(1000))
        assertEquals(1, l.mind.says)
        assertEquals("kiv", l.mind.nameFor("o1"))
        assertTrue(List(20) { l.utter("o1", Rng(it.toLong()), 2000L + it) }.any { it.isWord && it.forms == listOf("kiv") })
    }

    @Test fun anUnderstoodWordCanBeLostAgain() {
        val l = Learner.open(null)
        repeat(5) { l.hear(listOf("kiv"), listOf("o1", "o2"), "o1", "talk", 10L + it) }
        l.night(1000)
        assertEquals(1, l.mind.says)
        // Now the word keeps turning up with something else: the old meaning does not survive.
        val lost = (0 until 3).flatMap { l.hear(listOf("kiv"), listOf("o1", "o2"), "o2", "talk", 2000L + it).lost }
        assertEquals(listOf("kiv"), lost)
        assertEquals(0, l.mind.understands); assertEquals(0, l.mind.says)
        assertNull(l.mind.nameFor("o1"))
        assertEquals(1, l.mind.words.getValue("kiv").lost)
    }

    @Test fun pokingASaidWordIsACorrection() {
        val l = Learner.open(null)
        repeat(5) { l.hear(listOf("kiv"), listOf("o1"), "o1", "talk", 10L + it) }
        l.night(1000)
        l.marker(true, listOf("kiv"), 2000, about = "o1")
        assertEquals(1, l.mind.says)
        l.marker(false, listOf("kiv"), 2001, about = "o1")
        l.marker(false, listOf("kiv"), 2002, about = "o1")
        assertEquals(0, l.mind.says)
    }

    @Test fun randomLabelsLeaveAlmostNothingUnderstood() {
        val falsely = List(300) { runGrounding(Grounding.SHUFFLED, 7000L + it).understood }.average()
        assertTrue(falsely < 0.05, "falsely understood per agent: $falsely")
    }

    @Test fun feelingsCarryOverToThingsThatShareAFeature() {
        val l = Learner.open(null)
        l.drop("a", 1, listOf("hue:1", "shape:0")); l.drop("b", 2, listOf("hue:1", "shape:1")); l.drop("c", 3, listOf("hue:2", "shape:0"))
        repeat(10) { l.feel("a", 1000, "touch", 10L + it); l.feel("b", 1000, "touch", 30L + it); l.feel("c", -1000, "shake", 50L + it) }
        l.drop("new1", 100, listOf("hue:1", "shape:2")); l.drop("new2", 101, listOf("hue:2", "shape:2")); l.drop("new3", 102, listOf("hue:0", "shape:2"))
        assertTrue(l.liking("new1") > 0.2); assertTrue(l.liking("new2") < -0.2)
        assertEquals(0.0, l.liking("new3"), 1e-9)
        assertTrue(l.liking("a") > 0.8)
    }

    @Test fun likesAndFearsBeatChanceAndControlsDoNot() {
        val seeds = List(200) { 9000L + it }
        fun score(c: Taste) = seeds.map { runTaste(c, it) }.average()
        assertTrue(score(Taste.PAIRED) > 0.9)
        for (c in listOf(Taste.SHUFFLED, Taste.FROZEN, Taste.LESIONED)) assertEquals(0.5, score(c), 0.05, c.name)
    }

    @Test fun ambiguousNamingNeedsMoreThanOneScene() {
        val l = Learner.open(null)
        // "kiv" always comes with o1, next to a different thing each time.
        repeat(12) { i -> l.hear(listOf("kiv"), listOf("o1", "o${2 + i % 3}"), null, "talk", 10L + i) }
        assertEquals("o1", l.mind.choose("kiv", listOf("o1", "o2")))
        // Always the same pair: it cannot tell which one is meant.
        val m = Learner.open(null)
        repeat(12) { i -> m.hear(listOf("kiv"), listOf("o1", "o2"), null, "talk", 10L + i) }
        assertNull(m.mind.choose("kiv", listOf("o1", "o2")))
        assertEquals(0, m.mind.understands)
    }

    @Test fun identicalTouchesFadeAndRestOrVarietyRestores() {
        val l = Learner.open(null)
        val gains = List(6) { l.touch("tap", 1000, 1000L + it).gain }
        // Note 04's toy numbers: 1.00, 0.70, 0.49, 0.34, 0.24, 0.17.
        listOf(1.0, 0.7, 0.49, 0.343, 0.2401, 0.16807).forEachIndexed { i, x -> assertEquals(x, gains[i], 1e-9) }
        assertTrue(l.mind.gainAt("touch:tap", 1005L + 20 * 60_000) > 0.6)   // 20 minutes of rest
        l.touch("hold", 0, 2000)
        assertTrue(l.mind.gainAt("touch:tap", 2001) >= 0.6)                 // a different touch
        assertTrue(l.mind.touch.getValue("tap").valence > 0.8)
    }

    @Test fun patsShapeBabble() {
        val l = Learner.open(null)
        repeat(8) { l.marker(true, listOf("bu"), 10L + it); l.marker(false, listOf("da"), 20L + it) }
        val rng = Rng(3)
        val said = List(300) { l.mind.pickAction("babble", Mind.BABBLE, rng) }
        assertTrue(said.count { it == "bu" } > 5 * said.count { it == "da" }.coerceAtLeast(1))
    }

    // ---------------------------------------------------------------- the pilot, on a few agents

    @Test fun groundingBeatsChanceAndControlsDoNot() {
        val seeds = List(12) { 2000L + it }
        fun post(c: Grounding) = seeds.map { runGrounding(c, it).post }.average()
        assertEquals(0.5, seeds.map { runGrounding(Grounding.ATTENDED, it).pre }.average(), 0.06)
        assertTrue(post(Grounding.ATTENDED) > 0.95)
        assertTrue(post(Grounding.CROSS_SITUATIONAL) > 0.85)
        // One agent's score on random labels swings widely, so the controls are averaged over many agents.
        val many = List(300) { 5000L + it }
        for (c in listOf(Grounding.SHUFFLED, Grounding.FROZEN, Grounding.LESIONED))
            assertEquals(0.5, many.map { runGrounding(c, it).post }.average(), 0.05, c.name)
    }

    @Test fun contingencyBeatsChanceAndControlsDoNot() {
        val seeds = List(200) { 3000L + it }
        val real = seeds.map { runAgency(Agency.CONTINGENT, it) }
        val yoked = seeds.mapIndexed { i, s -> runAgency(Agency.YOKED, s, real[i].second).first }.average()
        val frozen = seeds.map { runAgency(Agency.FROZEN, it).first }.average()
        assertTrue(real.map { it.first }.average() > 0.8)
        assertEquals(0.25, yoked, 0.06, "yoked")
        assertEquals(0.25, frozen, 0.04, "frozen")
    }

    private companion object {
        const val GOLDEN = "ffebf5cc450da8c86e95f830212cb32391ffe6095611fc501c6692d0f2f43d34"
    }
}
