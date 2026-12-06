package dev.nurture.pt1.brain

import dev.nurture.pt1.Settings
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import kotlin.random.Random

/**
 * The creature's real mind: a small GGUF model run by llama.cpp on the phone's CPU.
 * All native calls go through one thread, so bursts never overlap.
 */
class LlamaBrain private constructor(private val handle: Long, private val modelFile: File) : Brain {

    private val dispatcher = Executors.newSingleThreadExecutor { r -> Thread(r, "creature-brain") }
        .asCoroutineDispatcher()

    override val name: String = "llama.cpp: ${modelFile.name}"
    override val isReady: Boolean get() = handle != 0L

    override suspend fun think(messages: List<ChatMsg>, maxTokens: Int, grammar: String?, onText: (String) -> Unit): Burst =
        withContext(dispatcher) {
            val roles = messages.map { it.role }.toTypedArray()
            val contents = messages.map { it.content }.toTypedArray()
            var prompt = NativeLlama.nativeApplyTemplate(handle, roles, contents, true)
                ?.toString(Charsets.UTF_8)
                ?: error("chat template failed")
            if (Settings.SUPPRESS_REASONING) {
                // Qwen-style models: an empty reasoning block means "answer directly".
                prompt += "<think>\n\n</think>\n\n"
            }

            val sb = StringBuilder()
            val start = System.currentTimeMillis()
            val tokens = NativeLlama.nativeGenerate(
                handle, prompt, maxTokens, Settings.TEMPERATURE, Settings.TOP_P, Random.nextInt(), grammar.orEmpty(),
            ) { bytes ->
                sb.append(bytes.toString(Charsets.UTF_8))
                onText(cleanThought(sb.toString()))
                isActive   // stop generating as soon as the burst is cancelled (app closed)
            }
            val millis = System.currentTimeMillis() - start
            if (tokens < 0) error("generation failed ($tokens)")
            Burst(cleanThought(sb.toString()), tokens, millis)
        }

    override suspend fun loadAdapter(path: String, scale: Float): Boolean =
        withContext(dispatcher) { NativeLlama.nativeLoadAdapter(handle, path, scale) }

    override fun close() {
        NativeLlama.nativeFree(handle)
        dispatcher.close()
    }

    companion object {
        /** Load a model, or return null if the native library or the model won't load. */
        fun load(modelFile: File): LlamaBrain? {
            if (!NativeLlama.available || !modelFile.exists()) return null
            val h = NativeLlama.nativeLoad(modelFile.absolutePath, Settings.CONTEXT_TOKENS, Settings.THREADS)
            return if (h != 0L) LlamaBrain(h, modelFile) else null
        }

        /** Drop reasoning tags and trim to something that fits in a bubble. */
        fun cleanThought(raw: String): String =
            raw.replace(Regex("(?s)<think>.*?</think>"), "")
                .replace("<think>", "")
                .replace("</think>", "")
                .trim()
    }
}
