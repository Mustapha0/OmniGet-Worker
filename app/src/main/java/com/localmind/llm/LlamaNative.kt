package com.localmind.llm

/** Raw JNI surface of liblocalmind.so. Use [LlamaEngine] instead of calling this directly. */
object LlamaNative {
    init {
        System.loadLibrary("localmind")
    }

    /** Receives UTF-8 bytes of generated text. Return false to stop generation. */
    fun interface TokenCallback {
        fun onToken(utf8: ByteArray): Boolean
    }

    external fun nativeInit()
    external fun nativeLoad(path: String, contextSize: Int, threads: Int): Long
    external fun nativeFree(handle: Long)
    external fun nativeModelDescription(handle: Long): String
    external fun nativeContextSize(handle: Long): Int
    external fun nativeSystemInfo(): String
    external fun nativeStop()
    external fun nativeClearCache(handle: Long)
    external fun nativeGenerate(
        handle: Long,
        roles: Array<String>,
        contents: Array<ByteArray>,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        minP: Float,
        repeatPenalty: Float,
        callback: TokenCallback,
    ): Int
}
