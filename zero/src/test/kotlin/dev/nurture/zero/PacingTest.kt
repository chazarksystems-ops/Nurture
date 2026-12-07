package dev.nurture.zero

import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The learner side of the first-week pacing changes (docs/near-zero/PACING.md). */
class PacingTest {
    private fun tmp() = File(createTempDirectory("pace").toFile(), "events.jsonl")

    private fun teach(l: Learner, form: String, ref: String, times: Int, t0: Long = 0L) =
        repeat(times) { l.hear(listOf(form), listOf(ref, "you"), ref, "naming", t0 + it) }

    @Test fun youIsAReferentLikeAnyThing() {
        val l = Learner.open(null)
        teach(l, "hello", "you", 5)
        assertEquals(WordState.UNDERSTOOD, l.mind.words.getValue("hello").state)
        assertEquals("you", l.hear(listOf("hello"), listOf("thing:a", "you"), null, "talk", 10).lookAt)
    }

    @Test fun halfLearnedWordsGlanceAndOnlyThen() {
        val l = Learner.open(null)
        teach(l, "ball", "thing:a", 1)                       // 0.30: not yet
        assertNull(l.hear(listOf("ball"), listOf("thing:a", "thing:b"), null, "talk", 5).glance)
        val l2 = Learner.open(null)
        teach(l2, "ball", "thing:a", 2)                      // 0.51: glances
        val r = l2.hear(listOf("ball"), listOf("thing:a", "thing:b"), null, "talk", 5)
        assertEquals("thing:a", r.glance)
        assertNull(r.lookAt)
    }

    @Test fun aNapSettlesAtMostTwoAndAddsNoNight() {
        val l = Learner.open(null)
        listOf("a", "b", "c").forEachIndexed { i, f -> teach(l, f, "thing:$f", 5, i * 100L) }
        val napped = l.nap(1000)
        assertEquals(2, napped.size)
        assertEquals(0, l.mind.nights)
        assertEquals(2, l.says())
        assertEquals(listOf("c"), l.night(2000))
        assertEquals(1, l.mind.nights)
    }

    @Test fun aNapReplaysExactly() {
        val f = tmp()
        val l = Learner.open(f)
        teach(l, "hello", "you", 5)
        l.nap(100)
        val rng = Rng(7)
        repeat(6) { l.signIn("heard:hello", "heard", listOf("look-you", "peek", "none"), rng, 200L + it) }
        l.act("heard:hello", "look-you", 1000, 300)
        l.act("heard", "look-you", 500, 300)
        val before = l.digest()
        l.close()
        assertEquals(before, Learner.open(f).digest())
    }

    @Test fun aWordsOwnSituationTakesOverAfterItsOwnRewards() {
        val l = Learner.open(null)
        val opts = listOf("look-you", "peek", "none")
        repeat(4) { l.act("heard", "peek", 1000, it.toLong()) }         // in general it peeks
        repeat(3) { l.act("heard:hello", "look-you", 1000, it.toLong()) } // on "hello" it looks at you
        val rng = Rng(3)
        val hello = (0 until 400).count { l.mind.pickActionIn("heard:hello", "heard", opts, rng) == "look-you" }
        val other = (0 until 400).count { l.mind.pickActionIn("heard:ball", "heard", opts, rng) == "look-you" }
        assertTrue(hello > 300, "hello $hello")
        assertTrue(other < 100, "other $other")
    }
}
