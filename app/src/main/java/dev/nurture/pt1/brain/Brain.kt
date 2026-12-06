package dev.nurture.pt1.brain

/** One message in a prompt. Roles follow the chat convention: system, user, assistant. */
data class ChatMsg(val role: String, val content: String)

/** What one burst of thinking produced, with numbers for the heat and battery log. */
data class Burst(val text: String, val tokens: Int, val millis: Long) {
    val tokensPerSecond: Double get() = if (millis > 0) tokens * 1000.0 / millis else 0.0
}

/**
 * The creature's mind. pt1 has two: [LlamaBrain] (the real small model on the
 * phone) and [StubBrain] (canned thoughts, so the app runs with no model at all).
 */
interface Brain {
    val name: String
    val isReady: Boolean

    /**
     * Think one short burst. [grammar] is an optional GBNF grammar the output
     * must follow (see CreatureSpeech). [onText] gets the text as it grows.
     */
    suspend fun think(messages: List<ChatMsg>, maxTokens: Int, grammar: String? = null, onText: (String) -> Unit = {}): Burst

    /** Load the night's LoRA adapter (build step 4). Returns false if unsupported or failed. */
    suspend fun loadAdapter(path: String, scale: Float = 1f): Boolean = false

    fun close() {}
}
