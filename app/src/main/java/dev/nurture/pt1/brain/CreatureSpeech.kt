package dev.nurture.pt1.brain

/**
 * How the creature is allowed to speak: one short fragment of small lowercase
 * words. The grammar makes this a hard rule for the model, not a request, so it
 * cannot slip into polite full sentences. The word limit is the creature's
 * "age": it starts tiny and grows (see Settings.WORDS_*).
 */
object CreatureSpeech {

    /**
     * GBNF grammar: 1..[maxWords] words, joined by a space or ? ! ... ,
     * With [vocabulary] the words must come from it (the word book); without,
     * any small lowercase word is allowed.
     */
    fun grammar(maxWords: Int, vocabulary: Collection<String>? = null): String {
        val word = if (vocabulary.isNullOrEmpty()) "[a-z']{1,12}"
        else vocabulary.filter { it.matches(Regex("[a-z']+")) }.sortedByDescending { it.length }
            .joinToString(" | ") { "\"$it\"" }
        return """
            root ::= word (sep word){0,${(maxWords - 1).coerceAtLeast(0)}} end?
            word ::= $word
            sep ::= " " | ", " | "? " | "! " | "... "
            end ::= "?" | "!" | "..."
        """.trimIndent()
    }

    /** Enough tokens for [maxWords] words plus punctuation. */
    fun tokenBudget(maxWords: Int): Int = maxWords * 3 + 4

    /** Second line of defence (and what shapes the stub mind): lowercase, one line, word cap. */
    fun clean(raw: String, maxWords: Int): String {
        val line = LlamaBrain.cleanThought(raw).lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        val words = line.lowercase()
            .replace(Regex("\\.{2,}"), "…")
            .replace(Regex("[^a-z'?!,… ]"), " ")
            .replace("…", "...")
            .trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        return words.take(maxWords).joinToString(" ").trim(' ', ',')
    }

    private fun bag(s: String): Set<String> =
        s.lowercase().split(Regex("[^a-z']+")).filter { it.isNotBlank() }.toSet()

    /** True when [text] says the same thing as something in [others]. */
    fun isRepeat(text: String, others: Collection<String>): Boolean {
        val a = bag(text)
        if (a.isEmpty()) return true
        return others.any { o ->
            val b = bag(o)
            if (b.isEmpty()) return@any false
            val overlap = a.intersect(b).size.toDouble() / minOf(a.size, b.size)
            a == b || (overlap >= 0.75 && kotlin.math.abs(a.size - b.size) <= 1)
        }
    }
}
