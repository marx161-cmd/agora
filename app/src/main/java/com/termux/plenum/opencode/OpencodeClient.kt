package com.termux.plenum.opencode

import com.termux.plenum.api.HttpClient
import com.termux.plenum.util.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

class OpencodeClient(
    baseUrl: String,
    private val password: String = "",
    private val directory: String? = null
) {
    private val baseUrl = baseUrl.trimEnd('/')
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private fun headers(): Map<String, String> = buildMap {
        if (password.isNotBlank()) put("Authorization", Credentials.basic("opencode", password))
        directory?.takeIf { it.isNotBlank() }?.let { put("x-opencode-directory", URLEncoder.encode(it, StandardCharsets.UTF_8.name())) }
    }

    private fun guardCleartext() {
        if (!baseUrl.startsWith("http://", ignoreCase = true) || password.isBlank()) return
        val host = try { URI(baseUrl).host ?: "" } catch (_: Exception) { "" }
        val h = host.lowercase().trim('[', ']')
        if (h == "localhost" || h == "::1" || h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home") || h.endsWith(".internal")) return
        if (!h.contains('.')) return
        val octets = h.split('.')
        if (octets.size == 4 && octets.all { it.toIntOrNull() in 0..255 }) {
            val a = octets[0].toInt()
            val b = octets[1].toInt()
            if (a == 127 || a == 10 || (a == 192 && b == 168) || (a == 172 && b in 16..31) || (a == 169 && b == 254)) return
        }
        throw IOException("Refusing to send opencode password over cleartext HTTP to $host")
    }

    private suspend fun request(path: String, method: String = "GET", bodyJson: String? = null): String = withContext(Dispatchers.IO) {
        guardCleartext()
        val requestBuilder = Request.Builder().url("$baseUrl$path")
        headers().forEach { (key, value) -> requestBuilder.header(key, value) }
        when (method) {
            "GET" -> requestBuilder.get()
            "POST" -> requestBuilder.post((bodyJson ?: "{}").toRequestBody(jsonType))
            "PATCH" -> requestBuilder.patch((bodyJson ?: "{}").toRequestBody(jsonType))
            "DELETE" -> requestBuilder.delete()
            else -> error("Unsupported method $method")
        }
        HttpClient.client.newCall(requestBuilder.build()).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                DebugLog.e("OpencodeClient", "$method $path failed: ${response.code}")
                throw IOException("opencode HTTP ${response.code}: ${body.take(300)}")
            }
            body
        }
    }

    suspend fun health(): OpencodeHealthResponse = json.decodeFromString(request("/global/health"))

    suspend fun listSessions(): List<OpencodeSession> = json.decodeFromString(
        ListSerializer(OpencodeSession.serializer()),
        request("/session?roots=true&limit=50")
    )

    suspend fun createSession(title: String? = null): OpencodeSession = json.decodeFromString(
        request("/session", "POST", json.encodeToString(OpencodeCreateSessionRequest(title)))
    )

    suspend fun sessionStatus(): Map<String, OpencodeSessionStatus> = json.decodeFromString(
        MapSerializer(String.serializer(), OpencodeSessionStatus.serializer()),
        request("/session/status")
    )

    suspend fun getSession(sessionId: String): OpencodeSession = json.decodeFromString(request("/session/$sessionId"))

    suspend fun getMessages(sessionId: String, limit: Int? = null): List<OpencodeMessageWithParts> {
        val query = limit?.let { "?limit=$it" }.orEmpty()
        return json.decodeFromString(
            ListSerializer(OpencodeMessageWithParts.serializer()),
            request("/session/$sessionId/message$query")
        )
    }

    suspend fun sendPrompt(sessionId: String, text: String) {
        val body = json.encodeToString(OpencodePromptRequest(parts = listOf(OpencodePromptPart(text = text))))
        request("/session/$sessionId/prompt_async", "POST", body)
    }

    suspend fun abort(sessionId: String): Boolean = json.decodeFromString(request("/session/$sessionId/abort", "POST"))

    suspend fun listPermissions(): List<OpencodePermission> = json.decodeFromString(
        ListSerializer(OpencodePermission.serializer()),
        request("/permission")
    )

    suspend fun replyPermission(sessionId: String, permissionId: String, response: String): Boolean = json.decodeFromString(
        request("/session/$sessionId/permissions/$permissionId", "POST", json.encodeToString(OpencodePermissionReplyRequest(response)))
    )

    fun eventRequest(): Request {
        guardCleartext()
        val requestBuilder = Request.Builder().url("$baseUrl/global/event").get().header("Accept", "text/event-stream")
        headers().forEach { (key, value) -> requestBuilder.header(key, value) }
        return requestBuilder.build()
    }
}
