package dev.nurture.pt1.brain

/**
 * Thin Kotlin face of app/src/main/cpp/nurture_llm.cpp.
 * [available] is false when the native library is missing (for example on an
 * x86 emulator, or when built with nurture.useLlama=false); the app then uses StubBrain.
 */
object NativeLlama {
    val available: Boolean = try {
        System.loadLibrary("nurture_llm")
        nativeInit()
        true
    } catch (t: Throwable) {
        false
    }

    fun interface PieceCallback {
        /** Receives a complete UTF-8 piece of text. Return false to stop generating. */
        fun onPiece(bytes: ByteArray): Boolean
    }

    external fun nativeInit()
    external fun nativeSystemInfo(): String
    external fun nativeLoad(path: String, nCtx: Int, nThreads: Int): Long
    external fun nativeFree(handle: Long)
    external fun nativeApplyTemplate(handle: Long, roles: Array<String>, contents: Array<String>, addAssistant: Boolean): ByteArray?
    external fun nativeGenerate(handle: Long, prompt: String, maxTokens: Int, temp: Float, topP: Float, seed: Int, grammar: String, callback: PieceCallback): Int
    external fun nativeLoadAdapter(handle: Long, path: String, scale: Float): Boolean
    external fun nativeClearAdapter(handle: Long)
}
