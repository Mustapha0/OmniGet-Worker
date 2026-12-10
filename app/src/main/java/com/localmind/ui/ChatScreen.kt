@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.localmind.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material3.Button
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.localmind.data.ChatMessage
import com.localmind.data.Conversation
import com.localmind.data.Role
import com.localmind.llm.EngineState
import com.localmind.ui.theme.Accent
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LocalMindRoot(vm: ChatViewModel) {
    val state by vm.ui.collectAsStateWithLifecycle()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val snackbarHost = remember { SnackbarHostState() }
    var showModels by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(state.notice) {
        val notice = state.notice ?: return@LaunchedEffect
        snackbarHost.showSnackbar(notice)
        vm.consumeNotice()
    }
    BackHandler(enabled = drawerState.isOpen) { scope.launch { drawerState.close() } }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ConversationDrawer(
                conversations = state.conversations,
                currentId = state.currentConversationId,
                onNewChat = { vm.newConversation(); scope.launch { drawerState.close() } },
                onSelect = { vm.selectConversation(it); scope.launch { drawerState.close() } },
                onDelete = vm::deleteConversation,
                onOpenModels = { showModels = true; scope.launch { drawerState.close() } },
            )
        },
    ) {
        Scaffold(
            topBar = {
                ChatTopBar(
                    engineState = state.engineState,
                    canStartNew = state.currentConversationId != null,
                    onMenu = { scope.launch { drawerState.open() } },
                    onModelClick = { vm.refreshDevice(); showModels = true },
                    onNewChat = vm::newConversation,
                )
            },
            snackbarHost = { SnackbarHost(snackbarHost) },
            containerColor = MaterialTheme.colorScheme.background,
        ) { padding ->
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding)
                    .imePadding(),
            ) {
                val conversation = state.currentConversation
                val streamingHere = state.isGenerating && state.generatingConversationId == state.currentConversationId
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (conversation == null || conversation.messages.isEmpty()) {
                        EmptyState(
                            engineState = state.engineState,
                            hasModels = state.models.isNotEmpty(),
                            onOpenModels = { showModels = true },
                            onSuggestion = vm::send,
                        )
                    } else {
                        MessageList(conversation.messages, state.streamingText, streamingHere)
                    }
                }
                ChatInput(
                    isGenerating = state.isGenerating,
                    modelReady = state.engineState is EngineState.Ready,
                    onSend = vm::send,
                    onStop = vm::stopGeneration,
                )
            }
        }
    }

    if (showModels) {
        ModelSheet(state = state, vm = vm, onDismiss = { showModels = false })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatTopBar(
    engineState: EngineState,
    canStartNew: Boolean,
    onMenu: () -> Unit,
    onModelClick: () -> Unit,
    onNewChat: () -> Unit,
) {
    val (title, subtitle) = when (engineState) {
        EngineState.NoModel -> "LocalMind" to "Choose a model"
        is EngineState.Loading -> engineState.model.name to "Loading…"
        is EngineState.Ready -> engineState.model.name to "On device, ${engineState.contextSize} token context"
        is EngineState.Error -> "LocalMind" to "Model failed to load"
    }
    CenterAlignedTopAppBar(
        navigationIcon = {
            IconButton(onClick = onMenu) { Icon(Icons.Outlined.Menu, contentDescription = "Conversations") }
        },
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onModelClick)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.widthIn(max = 210.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Switch model", modifier = Modifier.size(20.dp))
            }
        },
        actions = {
            IconButton(onClick = onNewChat, enabled = canStartNew) {
                Icon(Icons.Outlined.EditNote, contentDescription = "New chat")
            }
        },
        colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = MaterialTheme.colorScheme.background),
    )
}

@Composable
private fun MessageList(messages: List<ChatMessage>, streamingText: String, showStreaming: Boolean) {
    val listState = rememberLazyListState()
    val reversed = remember(messages) { messages.asReversed() }
    // reverseLayout keeps the newest content pinned to the bottom while tokens stream in.
    LaunchedEffect(messages.size, showStreaming) { listState.animateScrollToItem(0) }
    LazyColumn(
        state = listState,
        reverseLayout = true,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.Top),
    ) {
        if (showStreaming) {
            item(key = "streaming") { AssistantMessage(streamingText, streaming = true) }
        }
        items(reversed, key = { it.id }) { message ->
            if (message.role == Role.USER) UserMessage(message.content) else AssistantMessage(message.content, streaming = false)
        }
    }
}

@Composable
private fun UserMessage(text: String) {
    Box(Modifier.fillMaxWidth().padding(start = 48.dp), contentAlignment = Alignment.CenterEnd) {
        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(22.dp)) {
            SelectionContainer {
                Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
            }
        }
    }
}

@Composable
private fun AssistantMessage(text: String, streaming: Boolean) {
    val clipboard = LocalClipboardManager.current
    Row(Modifier.fillMaxWidth()) {
        AssistantMark()
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).padding(top = 2.dp)) {
            if (streaming && text.isEmpty()) {
                ThinkingIndicator()
            } else {
                SelectionContainer { MarkdownText(if (streaming) "$text ▍" else text) }
            }
            if (!streaming && text.isNotEmpty()) {
                IconButton(onClick = { clipboard.setText(AnnotatedString(text)) }, modifier = Modifier.size(34.dp)) {
                    Icon(
                        Icons.Outlined.ContentCopy,
                        contentDescription = "Copy response",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun AssistantMark() {
    Box(
        Modifier.size(28.dp).clip(CircleShape).border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = Accent, modifier = Modifier.size(15.dp))
    }
}

@Composable
private fun ThinkingIndicator() {
    val transition = rememberInfiniteTransition(label = "thinking")
    val alpha by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
        label = "alpha",
    )
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(28.dp)) {
        Box(Modifier.size(10.dp).alpha(alpha).background(MaterialTheme.colorScheme.onSurface, CircleShape))
        Spacer(Modifier.width(10.dp))
        Text("Reading your message…", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ChatInput(isGenerating: Boolean, modelReady: Boolean, onSend: (String) -> Unit, onStop: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp)) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(start = 4.dp, end = 8.dp, top = 2.dp, bottom = 8.dp)) {
                TextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text(if (modelReady) "Message" else "Load a model to start") },
                    maxLines = 6,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        disabledContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent,
                    ),
                )
                val buttonColors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                )
                if (isGenerating) {
                    FilledIconButton(onClick = onStop, colors = buttonColors, modifier = Modifier.size(38.dp)) {
                        Icon(Icons.Filled.Stop, contentDescription = "Stop generating", modifier = Modifier.size(18.dp))
                    }
                } else {
                    FilledIconButton(
                        onClick = { onSend(text); text = "" },
                        enabled = modelReady && text.isNotBlank(),
                        colors = buttonColors,
                        modifier = Modifier.size(38.dp),
                    ) {
                        Icon(Icons.Filled.ArrowUpward, contentDescription = "Send", modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
        Text(
            "Runs entirely on this phone. Answers can be wrong.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        )
    }
}

private val suggestions = listOf(
    "Explain how a transformer model works, simply",
    "Write a polite email asking to reschedule a meeting",
    "Give me a 20-minute bodyweight workout",
    "Help me name a small bakery",
)

@Composable
private fun EmptyState(
    engineState: EngineState,
    hasModels: Boolean,
    onOpenModels: () -> Unit,
    onSuggestion: (String) -> Unit,
) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.widthIn(max = 420.dp)) {
            when (engineState) {
                is EngineState.Loading -> {
                    CircularProgressIndicator(strokeWidth = 3.dp, modifier = Modifier.size(36.dp))
                    Spacer(Modifier.height(20.dp))
                    Text("Loading ${engineState.model.name}", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Large models can take up to a minute the first time.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
                is EngineState.Ready -> {
                    Text("What can I help with?", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(24.dp))
                    suggestions.forEach { s ->
                        OutlinedCard(
                            onClick = { onSuggestion(s) },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        ) {
                            Text(s, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp))
                        }
                    }
                }
                else -> {
                    Icon(Icons.Outlined.Memory, contentDescription = null, modifier = Modifier.size(44.dp), tint = Accent)
                    Spacer(Modifier.height(16.dp))
                    Text(
                        if (hasModels) "Load a model to start chatting" else "Add your first model",
                        style = MaterialTheme.typography.titleLarge,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        (engineState as? EngineState.Error)?.message
                            ?: "LocalMind runs GGUF models on your phone, with no internet needed after setup. Import a .gguf file or download one.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(20.dp))
                    Button(onClick = onOpenModels) { Text(if (hasModels) "Choose a model" else "Add a model") }
                }
            }
        }
    }
}

@Composable
private fun ConversationDrawer(
    conversations: List<Conversation>,
    currentId: String?,
    onNewChat: () -> Unit,
    onSelect: (String) -> Unit,
    onDelete: (String) -> Unit,
    onOpenModels: () -> Unit,
) {
    ModalDrawerSheet(
        drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.width(304.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp)) {
            AssistantMark()
            Spacer(Modifier.width(12.dp))
            Text("LocalMind", style = MaterialTheme.typography.titleLarge)
        }
        NavigationDrawerItem(
            label = { Text("New chat") },
            icon = { Icon(Icons.Outlined.EditNote, contentDescription = null) },
            selected = false,
            onClick = onNewChat,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        NavigationDrawerItem(
            label = { Text("Models and settings") },
            icon = { Icon(Icons.Outlined.Memory, contentDescription = null) },
            selected = false,
            onClick = onOpenModels,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        HorizontalDivider(Modifier.padding(horizontal = 24.dp, vertical = 10.dp), color = MaterialTheme.colorScheme.outlineVariant)
        Text(
            "Recent",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 28.dp, vertical = 6.dp),
        )
        if (conversations.isEmpty()) {
            Text(
                "Your conversations will appear here.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 28.dp, vertical = 8.dp),
            )
        }
        LazyColumn(Modifier.weight(1f)) {
            items(conversations, key = { it.id }) { conv ->
                NavigationDrawerItem(
                    label = { Text(conv.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    selected = conv.id == currentId,
                    onClick = { onSelect(conv.id) },
                    badge = {
                        IconButton(onClick = { onDelete(conv.id) }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete conversation", modifier = Modifier.size(18.dp))
                        }
                    },
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(24.dp)) {
            Icon(Icons.Outlined.Lock, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            Text(
                "Conversations never leave this device",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
