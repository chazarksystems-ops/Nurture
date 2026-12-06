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

    /** Golden vector for format 0: the digest below was computed outside this code (Python hashlib). */
    @Test fun eventHashMatchesGoldenVector() {
        val e = Event.make(0, 1000, "label", mapOf("forms" to listOf("kiv"), "present" to listOf("o1", "o2"), "attended" to "o1", "source" to "talk"), Event.GENESIS, v = 0)
        assertEquals(GOLDEN, e.hash)
    }

    /** Every published vector, both formats. A failure here means the format changed: add a format, never edit a vector. */
    @Suppress("UNCHECKED_CAST")
    @Test fun everyGoldenVectorStillHashesTheSame() {
        val doc = Canon.parse(javaClass.getResource("/golden-events.json")!!.readText(Charsets.UTF_8)) as Map<String, Any?>
        assertEquals(Format.HASH, doc["hash"]); assertEquals(Format.CANON, doc["canon"])
        val vectors = doc["vectors"] as List<Map<String, Any?>>
        assertTrue(vectors.size >= 8)
        for (x in vectors) {
            val e = Event.make(x["seq"] as Long, x["t"] as Long, x["type"] as String, x["data"] as Map<String, Any?>, x["prev"] as String, (x["v"] as Long).toInt())
            assertEquals(x["hash"], e.hash, x["name"] as String)
            // What is written to disk reads back to the same event.
            assertEquals(e.line(), Canon.encode(Canon.parse(e.line())))
        }
        assertEquals(GOLDEN, vectors[0]["hash"])
    }

    @Test fun newEventsCarryTheirFormatAndOldLogsStillOpen() {
        val f = tmp()
        // A log as the first builds wrote it: format 0, no "v", no creature id, no anchor.
        val e0 = Event.make(0, 1, "birth", mapOf("learner" to "zero-0.2"), Event.GENESIS, v = 0)
        val e1 = Event.make(1, 2, "item.drop", mapOf("item" to "o1", "props" to emptyList<String>()), e0.hash, v = 0)
        f.writeText(e0.line() + "\n" + e1.line() + "\n")
        assertTrue("\"v\"" !in e0.line())
        val l = Learner.open(f)
        assertTrue(l.adopted)
        assertEquals("legacy-" + e0.hash.take(12), l.creature)
        l.hear(listOf("kiv"), listOf("o1"), "o1", "talk", 3); l.close()
        val lines = f.readLines()
        assertTrue(lines[2].contains("\"v\":1"))
        assertEquals(3, EventLog.verify(f))
        // An event from a format this code does not know is refused, not guessed at.
        f.appendText(lines[2].replace("\"v\":1", "\"v\":9").replace("\"seq\":2", "\"seq\":3") + "\n")
        assertFailsWith<LogCorrupt> { EventLog.verify(f) }
    }

    // ---------------------------------------------------------------- identity

    @Test fun aMissingLogIsRefusedNotRebornAsANewCreature() {
        val f = tmp()
        val a = Learner.open(f)
        val who = a.creature
        a.drop("o1", 1); a.close()
        assertTrue(who != null && !a.adopted)
        val kept = f.readText()
        f.delete()
        assertEquals(LogRefused.Kind.MISSING, assertFailsWith<LogRefused> { Learner.open(f) }.kind)
        assertTrue(!f.exists(), "refusing must not create a new log")
        // Put back, it is the same creature.
        f.writeText(kept)
        val b = Learner.open(f)
        assertEquals(who, b.creature); b.close()
    }

    @Test fun aLogThatLostItsEndOrBelongsToAnotherCreatureIsRefused() {
        val f = tmp()
        Learner.open(f).apply { drop("o1", 1); drop("o2", 2); close() }
        val lines = f.readLines()
        // Rolled back to an earlier, perfectly valid state.
        f.writeText(lines.take(2).joinToString("\n") + "\n")
        assertEquals(LogRefused.Kind.SHORTER, assertFailsWith<LogRefused> { Learner.open(f) }.kind)
        // Another creature's valid log of the same length, dropped in its place.
        val g = tmp()
        Learner.open(g).apply { drop("o1", 1); drop("o2", 2); close() }
        f.writeText(g.readText())
        assertEquals(LogRefused.Kind.DIFFERENT, assertFailsWith<LogRefused> { Learner.open(f) }.kind)
        // A damaged anchor is refused too, never guessed at.
        f.writeText(lines.joinToString("\n") + "\n")
        Learner.open(f).close()
        Anchor.fileFor(f).writeText("{}")
        assertEquals(LogRefused.Kind.BAD_ANCHOR, assertFailsWith<LogRefused> { Learner.open(f) }.kind)
    }

    @Test fun aLogOneEventAheadOfItsAnchorIsCaughtUp() {
        val f = tmp()
        Learner.open(f).apply { drop("o1", 1); close() }
        val before = Anchor.fileFor(f).readText()
        Learner.open(f).apply { drop("o2", 2); close() }
        Anchor.fileFor(f).writeText(before)   // as if it crashed between the two writes
        val l = Learner.open(f)
        assertEquals(3, l.eventCount); l.close()
        assertEquals(3L, Anchor.read(Anchor.fileFor(f))!!.count)
    }

    // ---------------------------------------------------------------- taking things back

    @Test fun takingALessonBackIsAnAppendedEventAndReplaysExactly() {
        val f = tmp()
        val a = Learner.open(f)
        a.drop("o1", 1); a.drop("o2", 2)
        repeat(5) { a.hear(listOf("kiv"), listOf("o1", "o2"), "o1", "talk", 10L + it) }
        assertEquals(1, a.mind.understands)
        val last = a.lastLesson!!
        val linesBefore = f.readLines()
        assertTrue(a.retract(last.seq, "said by mistake", 100))
        assertEquals(0, a.mind.understands)
        assertEquals(4, a.mind.words.getValue("kiv").heard)
        assertNull(a.lastLesson)
        // Nothing was erased: the old lines are untouched and one line was added.
        val linesAfter = f.readLines()
        assertEquals(linesBefore, linesAfter.dropLast(1))
        assertTrue(linesAfter.last().contains("\"type\":\"retract\""))
        // Not twice, and not things that are its own or its history.
        assertTrue(!a.retract(last.seq, "again", 101))
        assertTrue(!a.retract(0, "its birth", 102))
        assertTrue(!a.retract(999, "nothing there", 103))
        a.close()
        val b = Learner.open(f)
        assertEquals(a.digest(), b.digest()); assertEquals(1, b.retractedCount)
        b.close()
        // The mind is exactly what it would have been had the lesson never happened.
        val c = Learner.open(null)
        c.drop("o1", 1); c.drop("o2", 2)
        repeat(4) { c.hear(listOf("kiv"), listOf("o1", "o2"), "o1", "talk", 10L + it) }
        assertEquals(c.digest(), a.digest())
    }

    // ---------------------------------------------------------------- when saving fails

    @Test fun whenAnEventCannotBeSavedItStopsLearningAndSaysSo() {
        val f = tmp()
        val a = Learner.open(f)
        a.drop("o1", 1)
        repeat(2) { a.hear(listOf("kiv"), listOf("o1"), "o1", "talk", 10L + it) }
        val digest = a.digest(); val count = a.eventCount
        assertNull(a.fault)
        a.failWritesForTest()
        a.hear(listOf("kiv"), listOf("o1"), "o1", "talk", 20)
        assertTrue(a.fault != null)
        // Nothing unsaved got into the mind, and it stays that way.
        repeat(5) { a.hear(listOf("kiv"), listOf("o1"), "o1", "talk", 21L + it) }
        assertEquals(emptyList(), a.night(30))
        assertEquals(digest, a.digest()); assertEquals(count, a.eventCount)
        a.close()
        // Opening it again is the recovery: everything that was saved is there.
        val b = Learner.open(f)
        assertNull(b.fault)
        assertEquals(digest, b.digest()); assertEquals(count, b.eventCount)
        b.hear(listOf("kiv"), listOf("o1"), "o1", "talk", 40); b.close()
        assertEquals(count + 1, EventLog.verify(f))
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

    /** No babble: it is silent until it has a word that has been through a night. */
    @Test fun itSaysNothingUntilItHasAWord() {
        val l = Learner.open(null)
        l.drop("o1", 10)
        assertNull(l.say("o1", Rng(1), 20))
        assertNull(l.say(null, Rng(1), 21))
        repeat(8) { l.hear(listOf("kiv"), listOf("o1"), "o1", "naming", 100L + it) }
        assertNull(l.say("o1", Rng(1), 200))          // understood, but no night yet
        l.night(1000)
        assertTrue(List(20) { l.say("o1", Rng(it.toLong()), 2000L + it) }.any { it == "kiv" })
    }

    /** A sign that is rewarded in a context is chosen more often there, and only there. */
    @Test fun rewardedSignsComeBackMoreOften() {
        val l = Learner.open(null)
        val options = listOf("look-you", "tilt", "peek", "none")
        val rng = Rng(7)
        val before = List(400) { l.mind.pickAction("heard", options, rng) }.count { it == "look-you" }
        repeat(4) { l.act("heard", "look-you", 1000, 10L + it) }
        val after = List(400) { l.mind.pickAction("heard", options, rng) }.count { it == "look-you" }
        val elsewhere = List(400) { l.mind.pickAction("idle", options, rng) }.count { it == "look-you" }
        assertTrue(before in 60..140, "starts as one chance in four, was $before of 400")
        assertTrue(after > 250, "rewarded: $after of 400")
        assertTrue(elsewhere in 60..140, "other contexts unchanged: $elsewhere of 400")
        assertTrue(l.sign("heard", options, rng, 99) in options)
    }

    private companion object {
        const val GOLDEN = "ffebf5cc450da8c86e95f830212cb32391ffe6095611fc501c6692d0f2f43d34"
    }
}
