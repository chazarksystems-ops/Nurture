package dev.nurture.zero

import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Round 2: words for kinds of things, surprise, and drives setting learning speed. */
class KindsTest {
    private val redBall = "thing:redball"
    private val blueBall = "thing:blueball"
    private val greenBall = "thing:greenball"
    private val redCube = "thing:redcube"

    private fun world(l: Learner) {
        l.drop(redBall, 0, listOf("hue:0", "shape:0", "size:1"))
        l.drop(blueBall, 0, listOf("hue:4", "shape:0", "size:1"))
        l.drop(greenBall, 0, listOf("hue:3", "shape:0", "size:1"))
        l.drop(redCube, 0, listOf("hue:0", "shape:2", "size:1"))
    }

    private fun name(l: Learner, word: String, thing: String, present: List<String>, times: Int) =
        repeat(times) { l.hear(listOf(word), present, thing, "naming", 1L + it) }

    @Test fun aWordSaidAboutTwoBallsComesToMeanBalls() {
        val l = Learner.open(null); world(l)
        name(l, "ball", redBall, listOf(redBall, redCube), 4)
        name(l, "ball", blueBall, listOf(blueBall, redCube), 4)
        val m = l.meaningOf("ball")
        assertTrue(m != null && m.startsWith(KIND) && "shape:0" in m, "meaning $m")
        assertTrue("hue:0" !in m!!, "colour should not be part of the kind: $m")
        // A green ball it has never heard named: it turns to it, not to the cube.
        val r = l.hear(listOf("ball"), listOf(greenBall, redCube), null, "talk", 100)
        assertEquals(greenBall, r.lookAt)
        assertTrue(r.generalised)
    }

    @Test fun oneThingIsNotAKind() {
        val l = Learner.open(null); world(l)
        name(l, "ball", redBall, listOf(redBall, redCube), 8)
        assertEquals(redBall, l.meaningOf("ball"))
        assertNull(l.hear(listOf("ball"), listOf(greenBall, redCube), null, "talk", 100).lookAt)
    }

    @Test fun aColourWordFollowsColourAcrossShapes() {
        val l = Learner.open(null); world(l)
        name(l, "red", redBall, listOf(redBall, blueBall), 4)
        name(l, "red", redCube, listOf(redCube, greenBall), 4)
        val m = l.meaningOf("red")!!
        assertTrue(m.startsWith(KIND) && "hue:0" in m && "shape:0" !in m, m)
    }

    @Test fun lowDrivesSlowLearningAndReplayKeepsIt() {
        val f = File(createTempDirectory("kinds").toFile(), "events.jsonl")
        val tired = Learner.open(f); world(tired)
        repeat(5) { tired.hear(listOf("ball"), listOf(redBall), redBall, "naming", 1L + it, gainMilli = 400) }
        assertEquals(WordState.HEARD, tired.mind.words.getValue("ball").state)
        val d = tired.digest(); tired.close()
        assertEquals(d, Learner.open(f).digest())
        val fresh = Learner.open(null); world(fresh)
        repeat(5) { fresh.hear(listOf("ball"), listOf(redBall), redBall, "naming", 1L + it) }
        assertEquals(WordState.UNDERSTOOD, fresh.mind.words.getValue("ball").state)
    }

    @Test fun aFeelingAgainstExpectationIsASurprise() {
        val l = Learner.open(null); world(l)
        repeat(8) { l.feel(redBall, 800, "contact", it.toLong()) }   // red round things feel good
        assertTrue(l.surprise(redBall) < 0.3)
        l.feel(redCube, -400, "contact", 20)                         // a red thing that pricks
        assertTrue(l.surprise(redCube) >= 0.6, "surprise ${l.surprise(redCube)}")
    }

    @Test fun thePacingLogFindsTheFirsts() {
        val l = Learner.open(null, nowMs = 0); world(l)
        l.act("heard:hello", "look-you", 1000, 30_000)
        l.act("heard", "look-you", 500, 30_000)
        repeat(5) { l.hear(listOf("ball"), listOf(redBall), redBall, "naming", 60_000L + it * 10_000) }
        val p = l.pacing()
        assertTrue("first reward after 0:30" in p, p)
        assertTrue("first word understood after" in p && "(ball)" in p, p)
        assertTrue("rewarded 1 " in p, p)
    }
}
