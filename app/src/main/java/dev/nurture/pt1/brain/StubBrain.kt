package dev.nurture.pt1.brain

import kotlinx.coroutines.delay
import kotlin.random.Random

/**
 * Placeholder mind used when no model is loaded. It makes small fragments out
 * of whatever it was told it notices, so the app can be tried with no model.
 */
class StubBrain : Brain {
    override val name = "stub (no model loaded)"
    override val isReady = true

    private val sounds = listOf("mm", "oh", "oo", "hm", "ah", "eep")
    private val skip = setOf("feel", "notice", "thing", "lies", "near", "said", "voice", "the", "and", "you", "your", "new")

    override suspend fun think(messages: List<ChatMsg>, maxTokens: Int, grammar: String?, onText: (String) -> Unit): Burst {
        val start = System.currentTimeMillis()
        val seen = messages.lastOrNull { it.role == "user" }?.content.orEmpty()
        val words = Regex("[a-z']{3,}").findAll(seen.lowercase()).map { it.value }.filterNot { it in skip }.toList()
        val text = buildString {
            append(sounds.random())
            append(listOf("... ", "! ", "? ", " ").random())
            if (words.isNotEmpty()) append(words.random())
            if (words.size > 1 && Random.nextBoolean()) append(" ").append(words.random())
            append(listOf("", "?", "!", "...").random())
        }
        delay(400)
        onText(text)
        return Burst(text, text.split(" ").size, System.currentTimeMillis() - start)
    }
}
