package com.termux.plenum.viewmodel

import com.termux.plenum.data.CodingConnectionConfig
import com.termux.plenum.opencode.OpencodeMessageWithParts
import com.termux.plenum.opencode.OpencodePermission
import com.termux.plenum.opencode.OpencodeSession

data class CodingUiState(
    val connections: List<CodingConnectionConfig> = emptyList(),
    val activeConnectionId: String? = null,
    val isConnected: Boolean = false,
    val serverVersion: String = "",
    val connectionError: String? = null,
    val sessions: List<OpencodeSession> = emptyList(),
    val selectedSession: OpencodeSession? = null,
    val messages: List<OpencodeMessageWithParts> = emptyList(),
    val pendingPrompts: List<CodingPendingPrompt> = emptyList(),
    val pendingPermissions: List<OpencodePermission> = emptyList(),
    val isLoading: Boolean = false,
    val isStreaming: Boolean = false,
    val statusText: String = "",
    val composerText: String = ""
)

data class CodingPendingPrompt(
    val id: String = java.util.UUID.randomUUID().toString(),
    val sessionId: String,
    val text: String
)

data class CodingSnackbarEvent(
    val message: String,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null
)
