package com.termux.plenum.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.termux.plenum.data.CodingConnectionConfig
import com.termux.plenum.data.SettingsManager
import com.termux.plenum.opencode.OpencodeEvent
import com.termux.plenum.opencode.OpencodeMessageInfo
import com.termux.plenum.opencode.OpencodeMessageWithParts
import com.termux.plenum.opencode.OpencodePart
import com.termux.plenum.opencode.OpencodePermission
import com.termux.plenum.opencode.OpencodeRepository
import com.termux.plenum.opencode.OpencodeSession
import com.termux.plenum.util.DebugLog
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class CodingViewModel(
    application: Application,
    private val settingsManager: SettingsManager
) : AndroidViewModel(application) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _uiState = MutableStateFlow(CodingUiState())
    val uiState: StateFlow<CodingUiState> = _uiState.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<CodingSnackbarEvent?>(null)
    val snackbarMessage: StateFlow<CodingSnackbarEvent?> = _snackbarMessage.asStateFlow()

    private var repository: OpencodeRepository? = null
    private var eventJob: Job? = null
    private var pendingFlushJob: Job? = null

    init {
        viewModelScope.launch { loadConnections(connectActive = true) }
    }

    fun snackbarShown() {
        _snackbarMessage.value = null
    }

    private suspend fun loadConnections(connectActive: Boolean = false) {
        val connections = settingsManager.getCodingConnections()
        val activeId = settingsManager.getCodingActiveConnectionId() ?: connections.firstOrNull()?.id
        _uiState.update { it.copy(connections = connections, activeConnectionId = activeId) }
        if (activeId != null && connectActive) selectConnection(activeId)
    }

    fun saveConnection(config: CodingConnectionConfig) {
        viewModelScope.launch {
            val normalized = config.copy(baseUrl = config.baseUrl.trim().trimEnd('/'))
            val current = settingsManager.getCodingConnections().toMutableList()
            val idx = current.indexOfFirst { it.id == normalized.id }
            if (idx >= 0) current[idx] = normalized else current.add(normalized)
            settingsManager.saveCodingConnections(current)
            if (_uiState.value.activeConnectionId == null) settingsManager.saveCodingActiveConnection(normalized.id)
            loadConnections(connectActive = true)
        }
    }

    fun removeConnection(id: String) {
        viewModelScope.launch {
            val current = settingsManager.getCodingConnections().filterNot { it.id == id }
            settingsManager.saveCodingConnections(current)
            if (_uiState.value.activeConnectionId == id) {
                disconnect()
                settingsManager.saveCodingActiveConnection(current.firstOrNull()?.id)
            }
            loadConnections(connectActive = true)
        }
    }

    fun selectConnection(id: String) {
        viewModelScope.launch {
            disconnect()
            settingsManager.saveCodingActiveConnection(id)
            val config = settingsManager.getCodingConnections().find { it.id == id }
            if (config == null) {
                _uiState.update { it.copy(activeConnectionId = id, isConnected = false, connectionError = "Connection not found") }
                return@launch
            }
            repository = OpencodeRepository(config)
            _uiState.update {
                it.copy(
                    activeConnectionId = id,
                    isConnected = false,
                    connectionError = null,
                    sessions = emptyList(),
                    selectedSession = null,
                    messages = emptyList(),
                    pendingPrompts = emptyList(),
                    pendingPermissions = emptyList(),
                    isLoading = true
                )
            }
            runCatching { repository!!.health() }
                .onSuccess { health ->
                    _uiState.update { it.copy(isConnected = health.healthy, serverVersion = health.version, isLoading = false) }
                    if (health.healthy) {
                        startEvents()
                        loadSessions()
                    } else {
                        _uiState.update { it.copy(connectionError = "opencode server reported unhealthy") }
                    }
                }
                .onFailure { error ->
                    DebugLog.e("CodingViewModel", "Connection failed", error)
                    _uiState.update { it.copy(isConnected = false, isLoading = false, connectionError = error.message ?: "Connection failed") }
                }
        }
    }

    fun testConnection(config: CodingConnectionConfig, onResult: (Boolean, String) -> Unit) {
        viewModelScope.launch {
            val result = runCatching { OpencodeRepository(config.copy(baseUrl = config.baseUrl.trim().trimEnd('/'))).health() }
            result.onSuccess { onResult(it.healthy, if (it.healthy) "Connected (${it.version})" else "Server unhealthy") }
                .onFailure { onResult(false, it.message ?: "Connection failed") }
        }
    }

    fun loadSessions() {
        viewModelScope.launch {
            val repo = repository ?: return@launch
            _uiState.update { it.copy(isLoading = true, connectionError = null) }
            runCatching { repo.listSessions() }
                .onSuccess { sessions ->
                    val lastId = settingsManager.getCodingLastSessionId()
                    val selected = sessions.firstOrNull { it.id == lastId } ?: _uiState.value.selectedSession
                    _uiState.update { it.copy(sessions = sessions, selectedSession = selected, isLoading = false) }
                    selected?.let { selectSession(it.id) }
                }
                .onFailure { error ->
                    _uiState.update { it.copy(isLoading = false, connectionError = error.message ?: "Failed to load sessions") }
                }
        }
    }

    fun createSession() {
        viewModelScope.launch {
            val repo = repository ?: return@launch
            _uiState.update { it.copy(isLoading = true) }
            runCatching { repo.createSession() }
                .onSuccess { session ->
                    settingsManager.saveCodingLastSession(session.id)
                    _uiState.update { state ->
                        state.copy(
                            isLoading = false,
                            selectedSession = session,
                            sessions = listOf(session) + state.sessions.filterNot { it.id == session.id },
                            messages = emptyList()
                        )
                    }
                }
                .onFailure { error ->
                    _uiState.update { it.copy(isLoading = false) }
                    _snackbarMessage.value = CodingSnackbarEvent(error.message ?: "Failed to create session")
                }
        }
    }

    fun selectSession(sessionId: String) {
        viewModelScope.launch {
            val repo = repository ?: return@launch
            _uiState.update { it.copy(isLoading = true, connectionError = null) }
            runCatching {
                val session = _uiState.value.sessions.firstOrNull { it.id == sessionId } ?: repo.getSession(sessionId)
                val messages = repo.getMessages(sessionId)
                val permissions = runCatching { repo.listPermissions().filter { it.sessionId == sessionId } }.getOrDefault(emptyList())
                Triple(session, messages, permissions)
            }.onSuccess { (session, messages, permissions) ->
                settingsManager.saveCodingLastSession(session.id)
                _uiState.update {
                    it.copy(
                        selectedSession = session,
                        messages = messages,
                        pendingPermissions = permissions,
                        isLoading = false,
                        isStreaming = false,
                        statusText = ""
                    )
                }
            }.onFailure { error ->
                _uiState.update { it.copy(isLoading = false, connectionError = error.message ?: "Failed to load session") }
            }
        }
    }

    fun updateComposerText(text: String) {
        _uiState.update { it.copy(composerText = text) }
    }

    fun sendPrompt() {
        val text = _uiState.value.composerText.trim()
        val sessionId = _uiState.value.selectedSession?.id ?: return
        if (text.isBlank()) return
        if (_uiState.value.pendingPrompts.any { it.sessionId == sessionId }) {
            queuePrompt(sessionId, text)
            return
        }
        viewModelScope.launch {
            if (isSessionBusy(sessionId)) queuePrompt(sessionId, text) else sendPromptNow(sessionId, text)
        }
    }

    private fun sendPromptNow(sessionId: String, text: String, fromQueue: Boolean = false) {
        viewModelScope.launch {
            val repo = repository ?: run {
                if (!fromQueue) _snackbarMessage.value = CodingSnackbarEvent("No active opencode connection")
                return@launch
            }
            _uiState.update { it.copy(composerText = if (fromQueue) it.composerText else "", isStreaming = true, statusText = "Sending") }
            runCatching { repo.sendPrompt(sessionId, text) }
                .onFailure { error ->
                    val message = error.message ?: "Failed to send prompt"
                    if (message.contains("busy", ignoreCase = true) || message.contains("running", ignoreCase = true)) {
                        queuePrompt(sessionId, text, fromQueue = fromQueue)
                    } else if (fromQueue) {
                        _uiState.update { state ->
                            state.copy(
                                isStreaming = false,
                                statusText = ""
                            )
                        }
                        _snackbarMessage.value = CodingSnackbarEvent("Queued prompt failed: $message")
                    } else {
                        _uiState.update { it.copy(isStreaming = false, statusText = "", composerText = text) }
                        _snackbarMessage.value = CodingSnackbarEvent(message)
                    }
                }
        }
    }

    private fun queuePrompt(sessionId: String, text: String, fromQueue: Boolean = false) {
        _uiState.update { state ->
            state.copy(
                composerText = if (fromQueue) state.composerText else "",
                isStreaming = true,
                statusText = "queued",
                pendingPrompts = state.pendingPrompts + CodingPendingPrompt(sessionId = sessionId, text = text)
            )
        }
        ensurePendingFlushLoop()
    }

    fun abortSelectedSession() {
        val sessionId = _uiState.value.selectedSession?.id ?: return
        viewModelScope.launch {
            runCatching { repository?.abort(sessionId) }
            _uiState.update { it.copy(isStreaming = false, statusText = "") }
        }
    }

    fun replyPermission(permissionId: String, reply: String) {
        viewModelScope.launch {
            val sessionId = _uiState.value.pendingPermissions.firstOrNull { it.id == permissionId }?.sessionId
                ?: _uiState.value.selectedSession?.id
                ?: return@launch
            runCatching { repository?.replyPermission(sessionId, permissionId, reply) == true }
                .onSuccess { ok ->
                    if (ok) _uiState.update { state -> state.copy(pendingPermissions = state.pendingPermissions.filterNot { it.id == permissionId }) }
                }
                .onFailure { _snackbarMessage.value = CodingSnackbarEvent(it.message ?: "Permission reply failed") }
        }
    }

    private fun startEvents() {
        eventJob?.cancel()
        val repo = repository ?: return
        eventJob = viewModelScope.launch {
            repo.events().collect { handleEvent(it) }
        }
    }

    private fun handleEvent(event: OpencodeEvent) {
        val props = event.properties
        when (event.type) {
            "connection.auth_error" -> _uiState.update { it.copy(isConnected = false, connectionError = "opencode authentication failed") }
            "session.status" -> {
                val sessionId = props.string("sessionID") ?: return
                if (sessionId != _uiState.value.selectedSession?.id) return
                val status = props["status"] as? JsonObject
                val type = status?.string("type").orEmpty()
                _uiState.update { it.copy(isStreaming = type != "idle", statusText = type) }
                if (type == "idle") onSessionIdle(sessionId)
            }
            "session.idle" -> {
                val sessionId = props.string("sessionID") ?: return
                if (sessionId == _uiState.value.selectedSession?.id) {
                    _uiState.update { it.copy(isStreaming = false, statusText = "") }
                    onSessionIdle(sessionId)
                }
            }
            "session.created", "session.updated" -> props.decode<OpencodeSession>("info")?.let { session ->
                _uiState.update { state -> state.copy(sessions = upsertSession(state.sessions, session)) }
            }
            "message.updated" -> props.decode<OpencodeMessageInfo>("info")?.let { info ->
                if (info.sessionId != _uiState.value.selectedSession?.id) return
                _uiState.update { state -> state.copy(messages = upsertMessageInfo(state.messages, info)) }
                if (info.finish != null) {
                    _uiState.update { it.copy(isStreaming = false, statusText = "") }
                    onSessionIdle(info.sessionId)
                }
            }
            "message.part.updated" -> props.decode<OpencodePart>("part")?.let { part ->
                if (part.sessionId != null && part.sessionId != _uiState.value.selectedSession?.id) return
                _uiState.update { state ->
                    val partStatus = part.state?.string("status")
                    val partStillRunning = partStatus == null || partStatus == "running" || partStatus == "pending"
                    state.copy(
                        messages = upsertPart(state.messages, part),
                        isStreaming = state.isStreaming || partStillRunning,
                        statusText = if (partStillRunning) statusFromPart(part) else state.statusText
                    )
                }
            }
            "session.error" -> {
                val sessionId = props.string("sessionID") ?: return
                if (sessionId == _uiState.value.selectedSession?.id) {
                    val message = (props["error"] as? JsonObject)?.string("message") ?: "Session error"
                    _uiState.update { it.copy(isStreaming = false, statusText = "", connectionError = message) }
                    _snackbarMessage.value = CodingSnackbarEvent(message)
                    refreshSelectedSession()
                }
            }
            "permission.updated" -> props.decode<OpencodePermission>()?.let { permission ->
                if (permission.sessionId == _uiState.value.selectedSession?.id) {
                    _uiState.update { state ->
                        state.copy(pendingPermissions = listOf(permission) + state.pendingPermissions.filterNot { it.id == permission.id })
                    }
                }
            }
            "permission.replied" -> {
                val permissionId = props.string("permissionID") ?: return
                _uiState.update { state -> state.copy(pendingPermissions = state.pendingPermissions.filterNot { it.id == permissionId }) }
            }
        }
    }

    private fun refreshSelectedSession() {
        val sessionId = _uiState.value.selectedSession?.id ?: return
        viewModelScope.launch {
            runCatching { repository?.getMessages(sessionId).orEmpty() }
                .onSuccess { messages -> _uiState.update { it.copy(messages = messages) } }
        }
    }

    private fun onSessionIdle(sessionId: String) {
        refreshSelectedSession()
        flushPendingPrompt(sessionId)
    }

    private fun flushPendingPrompt(sessionId: String) {
        val next = _uiState.value.pendingPrompts.firstOrNull { it.sessionId == sessionId } ?: return
        viewModelScope.launch {
            if (isSessionBusy(sessionId)) {
                ensurePendingFlushLoop()
                return@launch
            }
            _uiState.update { state ->
                state.copy(pendingPrompts = state.pendingPrompts.filterNot { it === next })
            }
            sendPromptNow(sessionId, next.text, fromQueue = true)
        }
    }

    private fun ensurePendingFlushLoop() {
        if (pendingFlushJob?.isActive == true) return
        pendingFlushJob = viewModelScope.launch {
            while (_uiState.value.pendingPrompts.isNotEmpty()) {
                val sessionIds = _uiState.value.pendingPrompts.map { it.sessionId }.distinct()
                sessionIds.forEach { sessionId ->
                    if (!isSessionBusy(sessionId)) flushPendingPrompt(sessionId)
                }
                delay(3000)
            }
        }
    }

    private suspend fun isSessionBusy(sessionId: String): Boolean {
        val repo = repository ?: return _uiState.value.isStreaming
        val statusResult = runCatching { repo.sessionStatus() }
        val statuses = statusResult.getOrElse { return _uiState.value.isStreaming }
        val type = statuses[sessionId]?.type
        if (type == "idle") {
            if (sessionId == _uiState.value.selectedSession?.id) _uiState.update { it.copy(isStreaming = false, statusText = "") }
            return false
        }
        if (type == "busy" || type == "retry") {
            if (sessionId == _uiState.value.selectedSession?.id) _uiState.update { it.copy(isStreaming = true, statusText = type) }
            return true
        }
        // /session/status only reports active sessions; absence means idle.
        if (sessionId == _uiState.value.selectedSession?.id) _uiState.update { it.copy(isStreaming = false, statusText = "") }
        return false
    }

    private fun disconnect() {
        eventJob?.cancel()
        eventJob = null
        pendingFlushJob?.cancel()
        pendingFlushJob = null
        repository = null
    }

    override fun onCleared() {
        disconnect()
        super.onCleared()
    }

    private inline fun <reified T> JsonObject.decode(key: String): T? = runCatching {
        json.decodeFromJsonElement<T>(getValue(key))
    }.getOrNull()

    private inline fun <reified T> JsonObject.decode(): T? = runCatching {
        json.decodeFromJsonElement<T>(this)
    }.getOrNull()

    private fun JsonObject.string(key: String): String? = get(key)?.jsonPrimitive?.content

    private fun upsertSession(sessions: List<OpencodeSession>, session: OpencodeSession): List<OpencodeSession> =
        listOf(session) + sessions.filterNot { it.id == session.id }

    private fun upsertMessageInfo(messages: List<OpencodeMessageWithParts>, info: OpencodeMessageInfo): List<OpencodeMessageWithParts> {
        val idx = messages.indexOfFirst { it.info.id == info.id }
        return if (idx >= 0) messages.toMutableList().also { it[idx] = it[idx].copy(info = info) }
        else messages + OpencodeMessageWithParts(info = info)
    }

    private fun upsertPart(messages: List<OpencodeMessageWithParts>, part: OpencodePart): List<OpencodeMessageWithParts> {
        val idx = messages.indexOfFirst { it.info.id == part.messageId }
        if (idx < 0) return messages
        val updated = messages.toMutableList()
        val parts = updated[idx].parts.toMutableList()
        val partIdx = parts.indexOfFirst { it.id == part.id }
        if (partIdx >= 0) parts[partIdx] = part else parts.add(part)
        updated[idx] = updated[idx].copy(parts = parts)
        return updated
    }

    private fun statusFromPart(part: OpencodePart): String = when (part.type) {
        "tool" -> part.state?.string("status") ?: part.tool ?: "tool"
        "reasoning" -> "reasoning"
        "text" -> "writing"
        else -> part.type
    }
}
