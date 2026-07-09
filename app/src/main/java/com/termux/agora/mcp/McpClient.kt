package com.termux.agora.mcp

import android.util.Log
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

class McpClient(
    private val url: String,
    private val headers: Map<String, String>,
) {
    companion object {
        private const val TAG = "AgoraMCP"
    }

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
        explicitNulls = false
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private var sessionId: String? = null
    private var requestId = 0

    private fun nextId(): Int = ++requestId

    private fun sendRequest(method: String, params: kotlinx.serialization.json.JsonElement? = null): JsonRpcResponse {
        val request = JsonRpcRequest(id = nextId(), method = method, params = params)
        val requestBody = json.encodeToString(JsonRpcRequest.serializer(), request)
        val body = requestBody.toRequestBody("application/json".toMediaType())

        val requestBuilder = Request.Builder()
            .url(url)
            .post(body)
            .header("Accept", "application/json, text/event-stream")
            .header("Content-Type", "application/json")
        sessionId?.let { requestBuilder.header("Mcp-Session-Id", it) }
        for ((key, value) in this@McpClient.headers) {
            requestBuilder.header(key, value)
        }

        try {
            val response = client.newCall(requestBuilder.build()).execute()
            response.header("Mcp-Session-Id")?.let { sessionId = it }
            val responseText = response.body?.string() ?: ""
            val contentType = response.header("Content-Type") ?: ""
            Log.d(TAG, "MCP $method → HTTP ${response.code}, session=${sessionId}, ct=$contentType")

            return if (contentType.contains("text/event-stream")) {
                parseSseResponse(responseText)
            } else {
                json.decodeFromString(JsonRpcResponse.serializer(), responseText)
            }
        } catch (e: Exception) {
            Log.e(TAG, "MCP $method failed: ${e.message}", e)
            throw McpException("${e.message}")
        }
    }

    private fun parseSseResponse(sseText: String): JsonRpcResponse {
        val dataLines = sseText.lines().filter { it.startsWith("data: ") }
        for (line in dataLines) {
            val data = line.removePrefix("data: ").trim()
            if (data.isEmpty()) continue
            try {
                return json.decodeFromString(JsonRpcResponse.serializer(), data)
            } catch (_: Exception) {}
        }
        throw McpException("No valid JSON-RPC response found in SSE stream")
    }

    fun initialize() {
        val params = buildJsonObject {
            put("protocolVersion", JsonPrimitive("2024-11-05"))
            put("capabilities", buildJsonObject {})
            put("clientInfo", buildJsonObject {
                put("name", JsonPrimitive("Agora"))
                put("version", JsonPrimitive("1.0"))
            })
        }
        val response = sendRequest("initialize", params)
        if (response.error != null) {
            throw McpException("Initialize failed: ${response.error.message}")
        }
        sendNotification("notifications/initialized")
    }

    private fun sendNotification(method: String) {
        val body = buildJsonObject {
            put("jsonrpc", JsonPrimitive("2.0"))
            put("method", JsonPrimitive(method))
        }
        val requestBody = json.encodeToString(JsonObject.serializer(), body)
            .toRequestBody("application/json".toMediaType())

        val requestBuilder = Request.Builder()
            .url(url)
            .post(requestBody)
            .header("Content-Type", "application/json")
        sessionId?.let { requestBuilder.header("Mcp-Session-Id", it) }
        for ((key, value) in this@McpClient.headers) {
            requestBuilder.header(key, value)
        }
        client.newCall(requestBuilder.build()).execute().close()
    }

    fun listTools(): List<McpToolDefinition> {
        val response = sendRequest("tools/list")
        if (response.error != null) {
            throw McpException("tools/list failed: ${response.error.message}")
        }
        val result = response.result ?: return emptyList()
        val toolsResult = json.decodeFromJsonElement<McpToolsResult>(result)
        return toolsResult.tools
    }

    fun callTool(name: String, arguments: JsonObject): String {
        val params = buildJsonObject {
            put("name", JsonPrimitive(name))
            put("arguments", arguments)
        }
        val response = sendRequest("tools/call", params)
        if (response.error != null) {
            throw McpException("tools/call failed: ${response.error.message}")
        }
        val result = response.result ?: return ""
        val callResult = json.decodeFromJsonElement<McpCallToolResult>(result)
        if (callResult.isError) {
            val errorText = callResult.content.mapNotNull { it.text }.joinToString("\n")
            throw McpException("Tool error: $errorText")
        }
        return callResult.content.mapNotNull { it.text }.joinToString("\n")
    }

    fun close() {
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }
}

class McpException(message: String) : Exception(message)
