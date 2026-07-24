package com.termux.plenum.opencode

import com.termux.plenum.data.CodingConnectionConfig
import kotlinx.coroutines.flow.Flow

class OpencodeRepository(private val connection: CodingConnectionConfig) {
    private val client = OpencodeClient(
        baseUrl = connection.baseUrl,
        password = connection.password,
        directory = connection.defaultDirectory.takeIf { it.isNotBlank() }
    )
    private val eventStream = OpencodeEventStream(client)

    fun events(): Flow<OpencodeEvent> = eventStream.events()
    suspend fun health(): OpencodeHealthResponse = client.health()
    suspend fun listSessions(): List<OpencodeSession> = client.listSessions()
    suspend fun createSession(): OpencodeSession = client.createSession()
    suspend fun sessionStatus(): Map<String, OpencodeSessionStatus> = client.sessionStatus()
    suspend fun getSession(sessionId: String): OpencodeSession = client.getSession(sessionId)
    suspend fun getMessages(sessionId: String): List<OpencodeMessageWithParts> = client.getMessages(sessionId)
    suspend fun sendPrompt(sessionId: String, text: String) = client.sendPrompt(sessionId, text)
    suspend fun abort(sessionId: String): Boolean = client.abort(sessionId)
    suspend fun listPermissions(): List<OpencodePermission> = client.listPermissions()
    suspend fun replyPermission(sessionId: String, permissionId: String, response: String): Boolean = client.replyPermission(sessionId, permissionId, response)
}
