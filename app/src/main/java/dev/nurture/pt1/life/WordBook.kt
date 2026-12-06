package dev.nurture.pt1.life

import dev.nurture.pt1.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The words the creature knows. Teaching layer 1: no training, phone only.
 *
 *  - It is born with a small starter set and its baby sounds.
 *  - Every word the user drops in or says becomes a candidate ("heard").
 *  - It may try the few candidates it heard most recently, so a new word can
 *    turn up in a thought and be patted.
 *  - At night a candidate is kept if it was used in a patted thought (more pats
 *    than pokes), taught in the naming game, or heard on three different days.
 *  - Kept words are never lost in pt1.
 *
 * Its speech is held to these words by the grammar (see CreatureSpeech).
 */
class WordBook(private val file: File) {

    class Word(
        var score: Int = 0,                       // pats minus pokes on thoughts that used it
        val days: MutableSet<Long> = mutableSetOf(), // days it was heard on
        var named: Boolean = false,               // taught in the naming game and the try was patted
        var keptNight: Int = -1,                  // the night it was kept, or -1 while a candidate
        var lastHeardMs: Long = 0L,
    )

    private val words = HashMap<String, Word>()

    init {
        runCatching {
            if (file.exists()) {
                val o = JSONObject(file.readText())
                for (k in o.keys()) {
                    val w = o.getJSONObject(k)
                    val days = w.optJSONArray("days") ?: JSONArray()
                    words[k] = Word(
                        score = w.optInt("score"), named = w.optBoolean("named"),
                        keptNight = w.optInt("kept", -1), lastHeardMs = w.optLong("heard"),
                        days = MutableList(days.length()) { days.getLong(it) }.toMutableSet(),
                    )
                }
            }
        }
    }

    /** Words it has kept, oldest first, with the night each was kept. */
    @Synchronized fun kept(): List<Pair<String, Int>> =
        words.filter { it.value.keptNight >= 0 }.map { it.key to it.value.keptNight }.sortedBy { it.second }

    /** Candidates it may try right now: the most recently heard few. */
    @Synchronized fun trying(): List<String> =
        words.filter { it.value.keptNight < 0 }.entries
            .sortedByDescending { it.value.lastHeardMs }.take(Settings.TRY_WORDS).map { it.key }

    /** How many candidates are waiting in total. */
    @Synchronized fun candidateCount(): Int = words.count { it.value.keptNight < 0 }

    /** Everything it can say right now. */
    @Synchronized fun allowed(): Set<String> =
        SOUNDS + STARTER + words.filter { it.value.keptNight >= 0 }.keys + trying()

    /** The user dropped in or said [text]: its words become candidates. */
    @Synchronized fun hear(text: String, nowMs: Long = System.currentTimeMillis()) {
        if ("://" in text) return   // a link is not words
        var i = 0
        for (w in tokens(text).distinct().take(12)) {
            if (w in STARTER || w in SOUNDS) continue
            val word = words.getOrPut(w) { Word() }
            // Days are counted on the phone's own clock, so an afternoon and an evening are one day.
            word.days += (nowMs + java.util.TimeZone.getDefault().getOffset(nowMs)) / 86_400_000L
            word.lastHeardMs = nowMs - i++   // keep the order they were said in
        }
        save()
    }

    /** A thought was patted (+1) or poked (-1): its candidate words gain or lose a count. */
    @Synchronized fun mark(thought: String, delta: Int) {
        for (w in tokens(thought).distinct()) words[w]?.takeIf { it.keptNight < 0 }?.let { it.score += delta }
        save()
    }

    /** The naming game: the user named something and patted the creature's try. */
    @Synchronized fun named(word: String) {
        words[word.lowercase()]?.named = true
        save()
    }

    /** The night's work for this layer. Returns the words kept tonight. */
    @Synchronized fun sleep(night: Int): List<String> {
        val keep = words.filter { (_, w) ->
            w.keptNight < 0 && (w.score >= 1 || w.named || w.days.size >= Settings.DAYS_HEARD_TO_KEEP)
        }.keys.sorted()
        keep.forEach { words[it]!!.keptNight = night }
        save()
        return keep
    }

    /** Drop any word it does not know. The grammar already enforces this for the real model. */
    fun filter(text: String): String {
        val ok = allowed()
        return text.split(" ").filter { piece ->
            val w = piece.trim('?', '!', '.', ',')
            w.isEmpty() || w in ok
        }.joinToString(" ").trim()
    }

    private fun save() {
        val o = JSONObject()
        for ((k, w) in words) {
            o.put(k, JSONObject().put("score", w.score).put("named", w.named).put("kept", w.keptNight)
                .put("heard", w.lastHeardMs).put("days", JSONArray(w.days.toList())))
        }
        runCatching { file.writeText(o.toString()) }
    }

    companion object {
        fun tokens(text: String): List<String> =
            // Whole words only: a word that is too long is skipped, not cut into pieces.
            Regex("[a-z']+").findAll(text.lowercase()).map { it.value.trim('\'') }.filter { it.length in 2..12 }.toList()

        /** Noises it can always make. */
        val SOUNDS = setOf("mm", "oh", "oo", "hm", "ah", "eep", "whoa", "eh", "uh")

        /** What it knows on day one. Edit freely: this is its whole world of words at birth. */
        val STARTER = setOf(
            "warm", "hot", "cold", "dark", "bright", "dim", "light", "quiet",
            "big", "little", "more", "no", "yes", "what", "where", "here",
            "up", "now", "nice", "like", "want", "sleepy", "alone", "new",
            "thing", "voice", "touch", "me", "you", "too", "so", "not",
        )
    }
}
