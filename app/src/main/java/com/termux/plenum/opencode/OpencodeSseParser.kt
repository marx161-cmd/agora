package com.termux.plenum.opencode

import com.termux.plenum.util.DebugLog
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okio.BufferedSource

object OpencodeSseParser {
    private const val TAG = "OpencodeSseParser"
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(source: BufferedSource, onEvent: (OpencodeEvent) -> Unit) {
        val dataLines = mutableListOf<String>()
        while (true) {
            val line = source.readUtf8Line() ?: return
            when {
                line.startsWith("data:") -> dataLines.add(line.removePrefix("data:").trimStart())
                line.isBlank() -> {
                    if (dataLines.isEmpty()) continue
                    val payload = dataLines.joinToString("\n")
                    dataLines.clear()
                    parsePayload(payload)?.let(onEvent)
                }
            }
        }
    }

    private fun parsePayload(payload: String): OpencodeEvent? = try {
        val root = json.parseToJsonElement(payload).jsonObject
        val eventObject = (root["payload"] as? JsonObject) ?: root
        json.decodeFromJsonElement(OpencodeEvent.serializer(), eventObject)
    } catch (e: Exception) {
        DebugLog.e(TAG, "Failed to parse SSE payload", e)
        null
    }
}
