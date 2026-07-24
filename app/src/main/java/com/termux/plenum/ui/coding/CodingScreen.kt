package com.termux.plenum.ui.coding

import android.app.Application
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.termux.plenum.data.CodingConnectionConfig
import com.termux.plenum.data.SettingsManager
import com.termux.plenum.opencode.OpencodeMessageWithParts
import com.termux.plenum.opencode.OpencodePart
import com.termux.plenum.opencode.OpencodePermission
import com.termux.plenum.opencode.OpencodeSession
import com.termux.plenum.viewmodel.CodingPendingPrompt
import com.termux.plenum.viewmodel.CodingUiState
import com.termux.plenum.viewmodel.CodingViewModel
import com.termux.plenum.viewmodel.CodingViewModelFactory
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonPrimitive

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CodingScreen(
    settingsManager: SettingsManager,
    snackbarHostState: SnackbarHostState,
    onOpenSettings: () -> Unit,
    onSwitchToAgora: () -> Unit
) {
    val context = LocalContext.current
    val viewModel: CodingViewModel = viewModel(
        factory = CodingViewModelFactory(context.applicationContext as Application, settingsManager)
    )
    val state by viewModel.uiState.collectAsState()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var showConnectionDialog by remember { mutableStateOf(false) }
    var editingConnection by remember { mutableStateOf<CodingConnectionConfig?>(null) }

    LaunchedEffect(Unit) {
        viewModel.snackbarMessage.collect { event ->
            if (event != null) {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(event.message, event.actionLabel)
                viewModel.snackbarShown()
            }
        }
    }

    if (showConnectionDialog) {
        CodingConnectionDialog(
            existing = editingConnection,
            onDismiss = { showConnectionDialog = false; editingConnection = null },
            onSave = { viewModel.saveConnection(it); showConnectionDialog = false; editingConnection = null },
            onTest = { config, callback -> viewModel.testConnection(config, callback) }
        )
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            CodingDrawerContent(
                state = state,
                drawerState = drawerState,
                onSwitchToAgora = onSwitchToAgora,
                onOpenSettings = onOpenSettings,
                onAddConnection = { editingConnection = null; showConnectionDialog = true },
                onEditConnection = { editingConnection = it; showConnectionDialog = true },
                onRemoveConnection = viewModel::removeConnection,
                onSelectConnection = viewModel::selectConnection,
                onSelectSession = viewModel::selectSession,
                onCreateSession = viewModel::createSession,
                onRefresh = viewModel::loadSessions
            )
        }
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(state.selectedSession?.title?.takeIf { it.isNotBlank() } ?: "Coding Sessions", fontWeight = FontWeight.Bold)
                            Text(
                                statusLine(state),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) { Icon(Icons.Default.Menu, null) }
                    },
                    actions = {
                        IconButton(onClick = viewModel::loadSessions) { Icon(Icons.Default.Refresh, null) }
                        if (state.isStreaming) IconButton(onClick = viewModel::abortSelectedSession) { Icon(Icons.Default.Close, null) }
                    }
                )
            },
            bottomBar = {
                CodingComposer(
                    text = state.composerText,
                    enabled = state.isConnected && state.selectedSession != null,
                    isStreaming = state.isStreaming,
                    onTextChange = viewModel::updateComposerText,
                    onSend = viewModel::sendPrompt,
                    onStop = viewModel::abortSelectedSession
                )
            }
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                when {
                    !state.isConnected -> EmptyCodingState(
                        title = "No opencode connection",
                        body = state.connectionError ?: "Add your opencode server to start coding sessions.",
                        onAction = { showConnectionDialog = true }
                    )
                    state.selectedSession == null -> EmptyCodingState(
                        title = "No session selected",
                        body = "Pick a session from the drawer or create a new one.",
                        onAction = viewModel::createSession
                    )
                    else -> CodingMessageList(
                        state = state,
                        onPermission = viewModel::replyPermission,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }
}

private fun statusLine(state: CodingUiState): String = when {
    state.connectionError != null -> state.connectionError
    state.pendingPrompts.any { it.sessionId == state.selectedSession?.id } -> "${state.statusText.ifBlank { "running" }} · queued"
    state.isStreaming -> state.statusText.ifBlank { "running" }
    state.isConnected -> "Connected ${state.serverVersion}".trim()
    else -> "Disconnected"
}

@Composable
private fun EmptyCodingState(title: String, body: String, onAction: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(Icons.Default.CloudOff, null, modifier = Modifier.size(56.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        Button(onClick = onAction) { Text("Continue") }
    }
}

@Composable
private fun CodingDrawerContent(
    state: CodingUiState,
    drawerState: DrawerState,
    onSwitchToAgora: () -> Unit,
    onOpenSettings: () -> Unit,
    onAddConnection: () -> Unit,
    onEditConnection: (CodingConnectionConfig) -> Unit,
    onRemoveConnection: (String) -> Unit,
    onSelectConnection: (String) -> Unit,
    onSelectSession: (String) -> Unit,
    onCreateSession: () -> Unit,
    onRefresh: () -> Unit
) {
    val scope = rememberCoroutineScope()
    ModalDrawerSheet(modifier = Modifier.width(312.dp), drawerContainerColor = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxHeight().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onSwitchToAgora, modifier = Modifier.weight(1f)) { Text("Plenum") }
                Button(onClick = {}, modifier = Modifier.weight(1f)) { Text("Coding") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Connections", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                IconButton(onClick = onAddConnection) { Icon(Icons.Default.Add, null) }
            }
            state.connections.forEach { connection ->
                val selected = connection.id == state.activeConnectionId
                Surface(
                    modifier = Modifier.fillMaxWidth().clickable { onSelectConnection(connection.id) },
                    shape = RoundedCornerShape(12.dp),
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest
                ) {
                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Cloud, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(connection.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(connection.baseUrl, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = { onEditConnection(connection) }) { Icon(Icons.Default.Link, null, modifier = Modifier.size(18.dp)) }
                        IconButton(onClick = { onRemoveConnection(connection.id) }) { Icon(Icons.Default.Delete, null, modifier = Modifier.size(18.dp)) }
                    }
                }
            }
            HorizontalDivider()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Sessions", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                IconButton(onClick = onRefresh) { Icon(Icons.Default.Refresh, null) }
            }
            Button(
                onClick = { scope.launch { drawerState.close(); onCreateSession() } },
                modifier = Modifier.fillMaxWidth(),
                shape = CircleShape,
                enabled = state.isConnected
            ) {
                Icon(Icons.Default.Add, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("New Session")
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(state.sessions, key = { it.id }) { session ->
                    SessionRow(session, selected = session.id == state.selectedSession?.id) {
                        scope.launch { drawerState.close(); onSelectSession(session.id) }
                    }
                }
            }
            TextButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) { Text("Plenum Settings") }
        }
    }
}

@Composable
private fun SessionRow(session: OpencodeSession, selected: Boolean, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Chat, null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Column {
                Text(session.title?.takeIf { it.isNotBlank() } ?: session.id.take(8), maxLines = 1, overflow = TextOverflow.Ellipsis)
                session.directory?.let { Text(it, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

@Composable
private fun CodingMessageList(
    state: CodingUiState,
    onPermission: (String, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    LaunchedEffect(state.messages.size, state.pendingPermissions.size) {
        val count = state.messages.size + state.pendingPrompts.count { it.sessionId == state.selectedSession?.id } + state.pendingPermissions.size
        if (count > 0) listState.animateScrollToItem(count - 1)
    }
    val visiblePendingPrompts = state.pendingPrompts.filter { it.sessionId == state.selectedSession?.id }
    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(state.messages, key = { it.info.id }) { message -> CodingMessageCard(message) }
        items(visiblePendingPrompts, key = { "pending-${it.id}" }) { prompt -> CodingPendingPromptCard(prompt) }
        items(state.pendingPermissions, key = { it.id }) { permission -> CodingPermissionCard(permission, onPermission) }
    }
}

@Composable
private fun CodingPendingPromptCard(prompt: CodingPendingPrompt) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.secondaryContainer
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Queued", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            Text(prompt.text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun CodingMessageCard(message: OpencodeMessageWithParts) {
    val isUser = message.info.role == "user"
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = if (isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (isUser) "You" else "opencode", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            message.parts.forEach { CodingPartView(it) }
        }
    }
}

@Composable
private fun CodingPartView(part: OpencodePart) {
    when (part.type) {
        "text" -> part.text?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        "reasoning" -> ExpandableBox("Reasoning", part.text.orEmpty())
        "tool" -> CodingToolCard(part)
        "patch" -> ExpandableBox("Patch", part.text.orEmpty(), monospace = true)
        "file" -> Text(part.filename ?: part.url ?: "file", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
        else -> part.text?.takeIf { it.isNotBlank() }?.let { ExpandableBox(part.type, it, monospace = true) }
    }
}

@Composable
private fun ExpandableBox(title: String, body: String, monospace: Boolean = false) {
    var expanded by remember { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded },
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest
    ) {
        Column(Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(title, style = MaterialTheme.typography.labelMedium)
            }
            if (expanded && body.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(body.take(6000), fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun CodingToolCard(part: OpencodePart) {
    val status = part.state?.get("status")?.jsonPrimitive?.content ?: "pending"
    val input = part.state?.get("input") ?: part.state
    val output = part.state?.get("output")
    val error = (part.state?.get("error") as? JsonObject)?.get("message")?.jsonPrimitive?.content
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Terminal, null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(part.tool ?: "tool", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Text(status, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            input?.let { JsonPreview("Input", it) }
            output?.let { JsonPreview("Output", it) }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontFamily = FontFamily.Monospace) }
        }
    }
}

@Composable
private fun JsonPreview(label: String, value: JsonElement) {
    ExpandableBox(label, value.toString(), monospace = true)
}

@Composable
private fun CodingPermissionCard(permission: OpencodePermission, onPermission: (String, String) -> Unit) {
    val patternText = when {
        permission.patterns.isNotEmpty() -> permission.patterns.joinToString("\n")
        permission.pattern != null -> permission.pattern.toString()
        else -> null
    }
    Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.tertiaryContainer) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Security, null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(permission.title ?: permission.permission ?: permission.type ?: "Tool approval", fontWeight = FontWeight.Bold)
            }
            patternText?.let { Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
            permission.input?.let { JsonPreview("Request", it) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(onClick = { onPermission(permission.id, "reject") }) { Text("Deny") }
                TextButton(onClick = { onPermission(permission.id, "once") }) { Text("Allow once") }
                Button(onClick = { onPermission(permission.id, "always") }) { Text("Always") }
            }
        }
    }
}

@Composable
private fun CodingComposer(text: String, enabled: Boolean, isStreaming: Boolean, onTextChange: (String) -> Unit, onSend: () -> Unit, onStop: () -> Unit) {
    val hasText = text.isNotBlank()
    Surface(
        modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(8.dp),
        shape = RoundedCornerShape(28.dp),
        tonalElevation = 2.dp,
        shadowElevation = 8.dp
    ) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = text,
                onValueChange = onTextChange,
                modifier = Modifier.weight(1f),
                placeholder = { Text("Prompt opencode...") },
                minLines = 1,
                maxLines = 5,
                enabled = enabled
            )
            Spacer(Modifier.width(8.dp))
            FilledIconButton(
                onClick = {
                    if (isStreaming && !hasText) onStop() else onSend()
                },
                enabled = (enabled && hasText) || isStreaming
            ) {
                Icon(if (isStreaming && !hasText) Icons.Default.Close else Icons.Default.Send, null)
            }
        }
    }
}

@Composable
private fun CodingConnectionDialog(
    existing: CodingConnectionConfig?,
    onDismiss: () -> Unit,
    onSave: (CodingConnectionConfig) -> Unit,
    onTest: (CodingConnectionConfig, (Boolean, String) -> Unit) -> Unit
) {
    var name by remember(existing) { mutableStateOf(existing?.name ?: "comrade opencode") }
    var baseUrl by remember(existing) { mutableStateOf(existing?.baseUrl ?: "http://100.108.8.60:4096") }
    var password by remember(existing) { mutableStateOf(existing?.password ?: "") }
    var directory by remember(existing) { mutableStateOf(existing?.defaultDirectory ?: "") }
    var testText by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }

    fun currentConfig() = CodingConnectionConfig(
        id = existing?.id ?: java.util.UUID.randomUUID().toString(),
        name = name.ifBlank { "opencode" },
        baseUrl = baseUrl.trim().trimEnd('/'),
        password = password,
        defaultDirectory = directory.trim()
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Add opencode" else "Edit opencode") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(baseUrl, { baseUrl = it }, label = { Text("Server URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(directory, { directory = it }, label = { Text("Directory header (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                testText?.let { Text(it, color = if (it.startsWith("Connected")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    enabled = !testing && baseUrl.isNotBlank(),
                    onClick = {
                        testing = true
                        onTest(currentConfig()) { _, message -> testText = message; testing = false }
                    }
                ) { if (testing) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else Text("Test") }
                Button(enabled = baseUrl.isNotBlank(), onClick = { onSave(currentConfig()) }) { Text("Save") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
