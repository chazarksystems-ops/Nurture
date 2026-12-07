package dev.nurture.zero

/**
 * The pacing log: how fast the first moments came, worked out from the event
 * log alone (nothing is sent anywhere). Used by the app's Kit so that real play
 * becomes the data for tuning the numbers in [Params] and the app's Settings.
 */
object Pacing {
    /** Events that only happen because the user did something. */
    private val USER = setOf("touch", "label", "item.drop", "act", "marker")
    private const val SESSION_GAP_MS = 30 * 60_000L

    fun report(events: List<Event>, params: Params, retracted: Set<Long> = emptySet()): String = buildString {
        val birth = events.firstOrNull { it.type == "birth" }?.t
        val contact = events.firstOrNull { it.type in USER && it.seq !in retracted }?.t
        if (contact == null) { appendLine("no play yet"); return@buildString }
        fun since(t: Long?) = if (t == null) "not yet" else "after " + span(t - contact)

        // Replay into a scratch mind to find when each first happened.
        val m = Mind(params)
        var understood: Pair<Long, String>? = null
        var kind: Pair<Long, String>? = null
        var said: Pair<Long, String>? = null
        var like: Long? = null
        var fear: Long? = null
        var surprise: Long? = null
        var reward: Long? = null
        for (e in events) {
            if (e.seq in retracted || e.type == "retract") { m.skip(); continue }
            m.apply(e)
            when (e.type) {
                "label" -> {
                    if (understood == null) m.words.values.firstOrNull { it.state != WordState.HEARD }?.let { understood = e.t to it.form }
                    if (kind == null) m.words.values.firstOrNull { it.meaning?.startsWith(KIND) == true }?.let { kind = e.t to it.form }
                }
                "utter" -> if (said == null && e.strs("forms").isNotEmpty() && (e.data["word"] == true)) said = e.t to e.strs("forms").first()
                "feel" -> e.str("item")?.let { item ->
                    val l = m.liking(item)
                    if (like == null && l > 0.3) like = e.t
                    if (fear == null && l < -0.3) fear = e.t
                    if (surprise == null && (m.surprise[item] ?: 0.0) >= params.surpriseAt) surprise = e.t
                }
                "act" -> if (reward == null && (e.num("reward") ?: 0L) > 0) reward = e.t
            }
        }
        appendLine("first play ${if (birth != null) span(contact - birth) + " after birth" else ""}".trim())
        appendLine("first reward ${since(reward)}")
        appendLine("first word understood ${since(understood?.first)}${understood?.let { " (${it.second})" } ?: ""}")
        appendLine("first word for a kind of thing ${since(kind?.first)}${kind?.let { " (${it.second})" } ?: ""}")
        appendLine("first word said ${since(said?.first)}${said?.let { " (${it.second})" } ?: ""}")
        appendLine("first like ${since(like)} · first fear ${since(fear)} · first surprise ${since(surprise)}")

        // Sessions: user events with no gap longer than 30 minutes.
        val times = events.filter { it.type in USER && it.seq !in retracted }.map { it.t }
        val sessions = ArrayList<Pair<Long, Long>>()
        for (t in times) if (sessions.isEmpty() || t - sessions.last().second > SESSION_GAP_MS) sessions += t to t else sessions[sessions.size - 1] = sessions.last().first to t
        val days = ((times.last() - times.first()) / 86_400_000L + 1).coerceAtLeast(1)
        val lengths = sessions.map { it.second - it.first }.sorted()
        appendLine("${sessions.size} sessions over $days day(s), median length ${span(lengths[lengths.size / 2])}")

        // Signs: shown, rewarded, discouraged (an act with the same time is one tap, even when it reaches two situations).
        val signs = events.count { it.type == "sign" }
        val acts = events.filter { it.type == "act" && it.seq !in retracted }.groupBy { it.t }.values.map { g -> g.maxOf { it.num("reward") ?: 0L } }
        val up = acts.count { it > 0 }; val down = acts.count { it < 0 }
        appendLine("signs shown $signs · rewarded $up · discouraged $down · let pass ${(signs - up - down).coerceAtLeast(0)}")
        appendLine("words: knows ${m.understands} · says ${m.says} · nights ${m.nights} · naps ${events.count { it.type == "nap" }}")
    }

    private fun span(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return when {
            s < 3600 -> "%d:%02d".format(s / 60, s % 60)
            s < 86_400 -> "%dh %02dm".format(s / 3600, (s % 3600) / 60)
            else -> "%dd %dh".format(s / 86_400, (s % 86_400) / 3600)
        }
    }
}
