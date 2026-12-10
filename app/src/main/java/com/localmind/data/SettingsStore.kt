package com.localmind.data

import android.content.Context
import com.localmind.device.DeviceProfiler

class SettingsStore(context: Context, private val profiler: DeviceProfiler) {
    private val prefs = context.getSharedPreferences("localmind_settings", Context.MODE_PRIVATE)

    fun load(): InferenceSettings {
        val d = defaults()
        return InferenceSettings(
            contextSize = prefs.getInt(KEY_CTX, d.contextSize),
            threads = prefs.getInt(KEY_THREADS, d.threads),
            temperature = prefs.getFloat(KEY_TEMP, d.temperature),
            topP = prefs.getFloat(KEY_TOP_P, d.topP),
            minP = prefs.getFloat(KEY_MIN_P, d.minP),
            repeatPenalty = prefs.getFloat(KEY_REPEAT, d.repeatPenalty),
            maxTokens = prefs.getInt(KEY_MAX_TOKENS, d.maxTokens),
            systemPrompt = prefs.getString(KEY_SYSTEM, d.systemPrompt) ?: d.systemPrompt,
        )
    }

    fun save(s: InferenceSettings) {
        prefs.edit()
            .putInt(KEY_CTX, s.contextSize)
            .putInt(KEY_THREADS, s.threads)
            .putFloat(KEY_TEMP, s.temperature)
            .putFloat(KEY_TOP_P, s.topP)
            .putFloat(KEY_MIN_P, s.minP)
            .putFloat(KEY_REPEAT, s.repeatPenalty)
            .putInt(KEY_MAX_TOKENS, s.maxTokens)
            .putString(KEY_SYSTEM, s.systemPrompt)
            .apply()
    }

    var lastModelPath: String?
        get() = prefs.getString(KEY_LAST_MODEL, null)
        set(value) = prefs.edit().putString(KEY_LAST_MODEL, value).apply()

    private fun defaults() = InferenceSettings(
        contextSize = profiler.recommendedContextSize(),
        threads = profiler.recommendedThreads(),
        temperature = 0.7f,
        topP = 0.95f,
        minP = 0.05f,
        repeatPenalty = 1.1f,
        maxTokens = 1024,
        systemPrompt = "You are a helpful, accurate assistant. Answer clearly and concisely.",
    )

    private companion object {
        const val KEY_CTX = "ctx"
        const val KEY_THREADS = "threads"
        const val KEY_TEMP = "temperature"
        const val KEY_TOP_P = "top_p"
        const val KEY_MIN_P = "min_p"
        const val KEY_REPEAT = "repeat_penalty"
        const val KEY_MAX_TOKENS = "max_tokens"
        const val KEY_SYSTEM = "system_prompt"
        const val KEY_LAST_MODEL = "last_model"
    }
}
