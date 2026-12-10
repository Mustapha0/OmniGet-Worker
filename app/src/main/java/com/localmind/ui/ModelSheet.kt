@file:OptIn(ExperimentalMaterial3Api::class)

package com.localmind.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.localmind.data.InferenceSettings
import com.localmind.data.LocalModel
import com.localmind.device.DeviceInfo
import com.localmind.device.ModelFit
import com.localmind.llm.EngineState
import com.localmind.ui.theme.Accent
import java.util.Locale
import kotlin.math.roundToInt

private const val EXAMPLE_URL =
    "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf"

@Composable
fun ModelSheet(state: ChatUiState, vm: ChatViewModel, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importModel(uri)
    }
    var pendingDelete by remember { mutableStateOf<LocalModel?>(null) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        LazyColumn(
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Text("Models", style = MaterialTheme.typography.headlineSmall) }
            item { DeviceSummary(state.deviceInfo) }

            item { SectionTitle("On this phone") }
            if (state.models.isEmpty()) {
                item {
                    Text(
                        "No models yet. Import a .gguf file or download one below.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(state.models, key = { it.path }) { model ->
                ModelCard(
                    model = model,
                    engineState = state.engineState,
                    fit = vm.assess(model),
                    onLoad = { vm.loadModel(model) },
                    onUnload = vm::unloadModel,
                    onDelete = { pendingDelete = model },
                )
            }

            item { SectionTitle("Add a model") }
            item {
                AddModelCard(
                    transfer = state.transfer,
                    onPickFile = { picker.launch(arrayOf("*/*")) },
                    onDownload = vm::downloadModel,
                    onCancel = vm::cancelTransfer,
                )
            }

            item { SectionTitle("Generation") }
            item { SettingsCard(state.settings, state.deviceInfo, vm::updateSettings) }

            item { SectionTitle("Compatibility") }
            item { CompatibilityNotes() }
        }
    }

    pendingDelete?.let { model ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete ${model.name}?") },
            text = { Text("This removes the ${formatBytes(model.sizeBytes)} file from your phone. Your conversations are kept.") },
            confirmButton = {
                TextButton(onClick = { vm.deleteModel(model); pendingDelete = null }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(top = 12.dp),
    )
}

@Composable
private fun DeviceSummary(info: DeviceInfo) {
    Text(
        "This phone has ${formatBytes(info.totalRamBytes)} of RAM (${formatBytes(info.availableRamBytes)} free now) " +
            "and ${info.cpuCores} CPU cores, ${info.performanceCores} of them fast. Models up to about " +
            "${formatBytes(info.comfortableModelBytes)} should run smoothly.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun ModelCard(
    model: LocalModel,
    engineState: EngineState,
    fit: ModelFit,
    onLoad: () -> Unit,
    onUnload: () -> Unit,
    onDelete: () -> Unit,
) {
    val ready = (engineState as? EngineState.Ready)?.takeIf { it.model.path == model.path }
    val loadingThis = (engineState as? EngineState.Loading)?.model?.path == model.path
    val anyLoading = engineState is EngineState.Loading

    OutlinedCard(
        border = BorderStroke(if (ready != null) 2.dp else 1.dp, if (ready != null) Accent else MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(model.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "${formatBytes(model.sizeBytes)}, ${fitLabel(fit)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = fitColor(fit),
                    )
                    if (ready != null) {
                        Text(
                            "Loaded: ${ready.description}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                IconButton(onClick = onDelete, enabled = !loadingThis) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete ${model.name}")
                }
            }
            Spacer(Modifier.height(10.dp))
            when {
                loadingThis -> LinearProgressIndicator(Modifier.fillMaxWidth())
                ready != null -> OutlinedButton(onClick = onUnload) { Text("Unload") }
                else -> Button(onClick = onLoad, enabled = !anyLoading) { Text("Load") }
            }
        }
    }
}

@Composable
private fun fitColor(fit: ModelFit): Color = when (fit) {
    ModelFit.GOOD -> MaterialTheme.colorScheme.onSurfaceVariant
    ModelFit.TIGHT -> Color(0xFFE0A030)
    ModelFit.TOO_LARGE -> MaterialTheme.colorScheme.error
}

private fun fitLabel(fit: ModelFit) = when (fit) {
    ModelFit.GOOD -> "fits this phone"
    ModelFit.TIGHT -> "tight on memory, may be slow"
    ModelFit.TOO_LARGE -> "likely too large for this phone"
}

@Composable
private fun AddModelCard(
    transfer: TransferState?,
    onPickFile: () -> Unit,
    onDownload: (String) -> Unit,
    onCancel: () -> Unit,
) {
    var url by rememberSaveable { mutableStateOf("") }
    val busy = transfer != null
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onPickFile, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Import .gguf from storage")
            }
            Text(
                "The file is copied into LocalMind so it can be memory-mapped. You can delete the original afterwards.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text("Direct download link (https)") },
                singleLine = true,
                enabled = !busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { onDownload(url) }, enabled = !busy && url.trim().startsWith("https://")) {
                    Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Download")
                }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = { url = EXAMPLE_URL }, enabled = !busy) { Text("Use Qwen2.5 1.5B (1 GB)") }
            }
            if (transfer != null) {
                val pct = if (transfer.progress >= 0f) " ${(transfer.progress * 100).roundToInt()}%" else "…"
                Text("${transfer.label}$pct", style = MaterialTheme.typography.bodyMedium)
                if (transfer.progress >= 0f) {
                    LinearProgressIndicator(progress = { transfer.progress }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                TextButton(onClick = onCancel) { Text("Cancel") }
            }
        }
    }
}

private val contextOptions = listOf(1024, 2048, 4096, 8192, 16384)
private val maxTokenOptions = listOf(256, 512, 1024, 2048, 4096)

@Composable
private fun SettingsCard(settings: InferenceSettings, device: DeviceInfo, onChange: (InferenceSettings) -> Unit) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            StepSlider("Context window", "${settings.contextSize} tokens", contextOptions, settings.contextSize) {
                onChange(settings.copy(contextSize = it))
            }
            val maxThreads = device.cpuCores.coerceAtLeast(1)
            LabeledSlider(
                title = "CPU threads",
                valueLabel = "${settings.threads}",
                value = settings.threads.toFloat(),
                range = 1f..maxThreads.toFloat(),
                steps = (maxThreads - 2).coerceAtLeast(0),
            ) { onChange(settings.copy(threads = it.roundToInt())) }
            LabeledSlider(
                title = "Temperature",
                valueLabel = String.format(Locale.US, "%.2f", settings.temperature),
                value = settings.temperature,
                range = 0f..1.5f,
                steps = 29,
            ) { onChange(settings.copy(temperature = (it * 20).roundToInt() / 20f)) }
            StepSlider("Max response length", "${settings.maxTokens} tokens", maxTokenOptions, settings.maxTokens) {
                onChange(settings.copy(maxTokens = it))
            }
            OutlinedTextField(
                value = settings.systemPrompt,
                onValueChange = { onChange(settings.copy(systemPrompt = it)) },
                label = { Text("System prompt") },
                minLines = 2,
                maxLines = 5,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            )
            Text(
                "Context window and threads apply the next time you load a model. Larger contexts use more RAM.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StepSlider(title: String, valueLabel: String, options: List<Int>, current: Int, onPick: (Int) -> Unit) {
    val index = options.indexOf(current).takeIf { it >= 0 } ?: options.indexOfFirst { it >= current }.coerceAtLeast(0)
    LabeledSlider(
        title = title,
        valueLabel = valueLabel,
        value = index.toFloat(),
        range = 0f..(options.size - 1).toFloat(),
        steps = options.size - 2,
    ) { onPick(options[it.roundToInt().coerceIn(0, options.lastIndex)]) }
}

@Composable
private fun LabeledSlider(
    title: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValue: (Float) -> Unit,
) {
    Column {
        Row {
            Text(title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(valueLabel, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Slider(value = value.coerceIn(range), onValueChange = onValue, valueRange = range, steps = steps)
    }
}

@Composable
private fun CompatibilityNotes() {
    Text(
        "LocalMind runs GGUF files, the format used by llama.cpp. Instruction-tuned models at Q4_K_M " +
            "quantization give the best balance of quality and speed on phones.\n\n" +
            "Ollama models are stored as GGUF blobs plus a manifest; the model folder itself can't be opened. " +
            "Export the large blob (or re-download the same model as a .gguf from Hugging Face) and import that file.\n\n" +
            "Safetensors or PyTorch models must be converted on a computer first with llama.cpp's " +
            "convert_hf_to_gguf.py and then quantized with llama-quantize.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var value = bytes / 1024.0
    var i = 0
    while (value >= 1024 && i < units.lastIndex) {
        value /= 1024
        i++
    }
    return String.format(Locale.US, if (value >= 100) "%.0f %s" else "%.1f %s", value, units[i])
}
