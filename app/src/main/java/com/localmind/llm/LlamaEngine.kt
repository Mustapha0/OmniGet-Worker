package com.localmind.llm

import com.localmind.data.InferenceSettings
import com.localmind.data.LocalModel
import com.localmind.data.Role
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

sealed interface EngineState {
    data object NoModel : EngineState
    data class Loading(val model: LocalModel) : EngineState
    data class Ready(
        val model: LocalModel,
        val description: String,
        val contextSize: Int,
        val threads: Int,
    ) : EngineState
    data class Error(val message: String) : EngineState
}

class GenerationException(val code: Int) : Exception(describeError(code))

private fun describeError(code: Int): String = when (code) {
    -1 -> "No model is loaded."
    -2 -> "This model's chat template couldn't be applied."
    -3 -> "The message couldn't be tokenized."
    -4 -> "This message is longer than the context window. Shorten it or raise the context size in Models."
    -5 -> "Inference failed, most likely out of memory. Try a smaller model or context size."
    else -> "Generation failed (code $code)."
}

/**
 * Owns the native session. Every native call runs on one dedicated thread, so
 * load/generate/unload can never overlap and llama.cpp state needs no locks.
 */
class LlamaEngine {
    private val dispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "llama-inference").apply { isDaemon = true }
    }.asCoroutineDispatcher()

    @Volatile private var handle = 0L
    private var nativeReady = false

    private val _state = MutableStateFlow<EngineState>(EngineState.NoModel)
    val state: StateFlow<EngineState> = _state.asStateFlow()

    suspend fun load(model: LocalModel, contextSize: Int, threads: Int): Boolean = withContext(dispatcher) {
        freeCurrent()
        _state.value = EngineState.Loading(model)
        try {
            if (!nativeReady) {
                LlamaNative.nativeInit()
                nativeReady = true
            }
            val h = LlamaNative.nativeLoad(model.path, contextSize, threads)
            if (h == 0L) {
                _state.value = EngineState.Error(
                    "Couldn't load ${model.name}. The file may be damaged, use an architecture this " +
                        "llama.cpp build doesn't support, or need more memory than is free.",
                )
                false
            } else {
                handle = h
                _state.value = EngineState.Ready(
                    model = model,
                    description = LlamaNative.nativeModelDescription(h),
                    contextSize = LlamaNative.nativeContextSize(h),
                    threads = threads,
                )
                true
            }
        } catch (t: Throwable) {
            _state.value = EngineState.Error("Native engine unavailable: ${t.message}")
            false
        }
    }

    suspend fun unload() = withContext(dispatcher) {
        freeCurrent()
        _state.value = EngineState.NoModel
    }

    /** Thread-safe; may be called from the UI thread while generation runs. */
    fun stop() {
        if (nativeReady) runCatching { LlamaNative.nativeStop() }
    }

    /**
     * Streams the assistant reply for [history] piece by piece.
     * The whole conversation is passed every time; the native side reuses
     * its KV cache for the part it has already processed.
     */
    fun generate(history: List<Pair<Role, String>>, settings: InferenceSettings): Flow<String> = channelFlow {
        withContext(dispatcher) {
            val h = handle
            if (h == 0L) throw GenerationException(-1)
            val roles = history.map { it.first.key }.toTypedArray()
            val contents = history.map { it.second.toByteArray(Charsets.UTF_8) }.toTypedArray()
            val result = LlamaNative.nativeGenerate(
                h, roles, contents,
                settings.maxTokens, settings.temperature, settings.topP, settings.minP, settings.repeatPenalty,
            ) { bytes ->
                trySend(String(bytes, Charsets.UTF_8)).isSuccess && isActive
            }
            if (result < 0) throw GenerationException(result)
        }
    }.buffer(Channel.UNLIMITED)

    private fun freeCurrent() {
        val h = handle
        if (h != 0L) {
            handle = 0L
            LlamaNative.nativeFree(h)
        }
    }
}
