package com.localmind.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.localmind.LocalMindApp
import com.localmind.data.ChatMessage
import com.localmind.data.Conversation
import com.localmind.data.InferenceSettings
import com.localmind.data.LocalModel
import com.localmind.data.Role
import com.localmind.device.DeviceInfo
import com.localmind.device.ModelFit
import com.localmind.llm.EngineState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class TransferState(val label: String, val progress: Float) // progress < 0 = indeterminate

data class ChatUiState(
    val conversations: List<Conversation> = emptyList(),
    val currentConversationId: String? = null,
    val isGenerating: Boolean = false,
    val generatingConversationId: String? = null,
    val streamingText: String = "",
    val models: List<LocalModel> = emptyList(),
    val engineState: EngineState = EngineState.NoModel,
    val transfer: TransferState? = null,
    val settings: InferenceSettings,
    val deviceInfo: DeviceInfo,
    val notice: String? = null,
) {
    val currentConversation: Conversation?
        get() = conversations.firstOrNull { it.id == currentConversationId }
}

class ChatViewModel(app: Application) : AndroidViewModel(app) {
    private val container = (app as LocalMindApp).container
    private val engine = container.engine

    private val _ui = MutableStateFlow(
        ChatUiState(
            settings = container.settingsStore.load(),
            deviceInfo = container.deviceProfiler.snapshot(),
        ),
    )
    val ui: StateFlow<ChatUiState> = _ui.asStateFlow()

    private var generationJob: Job? = null
    private var transferJob: Job? = null

    init {
        viewModelScope.launch {
            engine.state.collect { s -> _ui.update { it.copy(engineState = s) } }
        }
        viewModelScope.launch {
            val conversations = container.chatStore.loadAll()
            val models = container.modelRepository.listModels()
            _ui.update { it.copy(conversations = conversations, models = models) }
            // Re-open the last model automatically (only if nothing is loaded yet,
            // e.g. not after a configuration change).
            if (engine.state.value is EngineState.NoModel) {
                models.firstOrNull { it.path == container.settingsStore.lastModelPath }?.let(::loadModel)
            }
        }
    }

    // ---- Chat -----------------------------------------------------------------

    fun send(text: String) {
        val prompt = text.trim()
        val state = _ui.value
        if (prompt.isEmpty() || state.isGenerating) return
        val ready = state.engineState as? EngineState.Ready ?: run {
            notify("Load a model first.")
            return
        }

        val now = System.currentTimeMillis()
        val base = state.currentConversation ?: Conversation(
            id = UUID.randomUUID().toString(),
            title = prompt.lineSequence().first().take(60),
            messages = emptyList(),
            createdAt = now,
            updatedAt = now,
            modelName = ready.model.name,
        )
        val withUser = base.copy(
            messages = base.messages + ChatMessage(role = Role.USER, content = prompt),
            updatedAt = now,
        )
        upsert(withUser)
        _ui.update {
            it.copy(
                currentConversationId = withUser.id,
                isGenerating = true,
                generatingConversationId = withUser.id,
                streamingText = "",
            )
        }

        generationJob = viewModelScope.launch {
            container.chatStore.save(withUser)
            val settings = _ui.value.settings
            val history = buildList {
                if (settings.systemPrompt.isNotBlank()) add(Role.SYSTEM to settings.systemPrompt.trim())
                withUser.messages.forEach { add(it.role to it.content) }
            }
            val reply = StringBuilder()
            var failure: String? = null
            try {
                engine.generate(history, settings).collect { piece ->
                    reply.append(piece)
                    _ui.update { it.copy(streamingText = reply.toString()) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = e.message ?: "Generation failed."
            } finally {
                val answer = reply.toString().trim()
                val latest = _ui.value.conversations.firstOrNull { it.id == withUser.id }
                if (answer.isNotEmpty() && latest != null) {
                    val updated = latest.copy(
                        messages = latest.messages + ChatMessage(role = Role.ASSISTANT, content = answer),
                        updatedAt = System.currentTimeMillis(),
                        modelName = ready.model.name,
                    )
                    upsert(updated)
                    viewModelScope.launch { container.chatStore.save(updated) }
                }
                _ui.update {
                    it.copy(
                        isGenerating = false,
                        generatingConversationId = null,
                        streamingText = "",
                        notice = failure ?: it.notice,
                    )
                }
            }
        }
    }

    fun stopGeneration() = engine.stop()

    fun newConversation() {
        engine.stop()
        _ui.update { it.copy(currentConversationId = null) }
    }

    fun selectConversation(id: String) {
        if (_ui.value.generatingConversationId != id) engine.stop()
        _ui.update { it.copy(currentConversationId = id) }
    }

    fun deleteConversation(id: String) {
        if (_ui.value.generatingConversationId == id) engine.stop()
        _ui.update { s ->
            s.copy(
                conversations = s.conversations.filterNot { it.id == id },
                currentConversationId = s.currentConversationId.takeUnless { it == id },
            )
        }
        viewModelScope.launch { container.chatStore.delete(id) }
    }

    // ---- Models ---------------------------------------------------------------

    fun assess(model: LocalModel): ModelFit =
        container.deviceProfiler.assessModel(model.sizeBytes, _ui.value.settings.contextSize)

    fun loadModel(model: LocalModel) {
        viewModelScope.launch {
            stopAndWait()
            val s = _ui.value.settings
            if (assess(model) == ModelFit.TOO_LARGE) {
                notify("${model.name} is probably too large for this device's RAM. Trying anyway…")
            }
            val ok = engine.load(model, s.contextSize, s.threads)
            if (ok) {
                container.settingsStore.lastModelPath = model.path
                notify("${model.name} is ready.")
            } else {
                notify((engine.state.value as? EngineState.Error)?.message ?: "Couldn't load ${model.name}.")
            }
            refreshDevice()
        }
    }

    fun unloadModel() {
        viewModelScope.launch {
            stopAndWait()
            engine.unload()
            container.settingsStore.lastModelPath = null
            refreshDevice()
        }
    }

    fun deleteModel(model: LocalModel) {
        viewModelScope.launch {
            val loaded = (engine.state.value as? EngineState.Ready)?.model?.path == model.path
            if (loaded) {
                stopAndWait()
                engine.unload()
            }
            container.modelRepository.delete(model)
            if (container.settingsStore.lastModelPath == model.path) container.settingsStore.lastModelPath = null
            refreshModels()
            notify("Deleted ${model.name}.")
        }
    }

    fun importModel(uri: Uri) = runTransfer("Importing") { onProgress ->
        container.modelRepository.importFromUri(uri, onProgress)
    }

    fun downloadModel(url: String) = runTransfer("Downloading") { onProgress ->
        container.modelRepository.download(url, onProgress)
    }

    fun cancelTransfer() {
        transferJob?.cancel()
    }

    // ---- Settings & misc ------------------------------------------------------

    fun updateSettings(settings: InferenceSettings) {
        _ui.update { it.copy(settings = settings) }
        container.settingsStore.save(settings)
    }

    fun refreshDevice() {
        _ui.update { it.copy(deviceInfo = container.deviceProfiler.snapshot()) }
    }

    fun consumeNotice() {
        _ui.update { it.copy(notice = null) }
    }

    private fun runTransfer(label: String, block: suspend ((Float) -> Unit) -> LocalModel) {
        if (transferJob?.isActive == true) return
        transferJob = viewModelScope.launch {
            _ui.update { it.copy(transfer = TransferState(label, 0f)) }
            try {
                val model = block { p -> _ui.update { s -> s.copy(transfer = s.transfer?.copy(progress = p)) } }
                refreshModels()
                notify("Added ${model.name}.")
            } catch (e: CancellationException) {
                notify("$label cancelled.")
                throw e
            } catch (e: Exception) {
                notify(e.message ?: "$label failed.")
            } finally {
                _ui.update { it.copy(transfer = null) }
            }
        }
    }

    private suspend fun stopAndWait() {
        if (_ui.value.isGenerating) {
            engine.stop()
            generationJob?.join()
        }
    }

    private suspend fun refreshModels() {
        val models = container.modelRepository.listModels()
        _ui.update { it.copy(models = models) }
    }

    private fun upsert(conversation: Conversation) {
        _ui.update { s ->
            s.copy(
                conversations = (listOf(conversation) + s.conversations.filterNot { it.id == conversation.id })
                    .sortedByDescending { it.updatedAt },
            )
        }
    }

    private fun notify(message: String) {
        _ui.update { it.copy(notice = message) }
    }
}
