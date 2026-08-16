package com.termux.plenum.opencode

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject

@Serializable
data class OpencodeHealthResponse(
    val healthy: Boolean = false,
    val version: String = ""
)

@Serializable
data class OpencodeSession(
    val id: String,
    val slug: String? = null,
    @SerialName("projectID") val projectId: String? = null,
    val directory: String? = null,
    @SerialName("parentID") val parentId: String? = null,
    val title: String? = null,
    val version: String? = null,
    val time: JsonElement? = null,
    val summary: JsonElement? = null,
    val revert: JsonElement? = null
)

@Serializable
data class OpencodeMessageInfo(
    val id: String,
    @SerialName("sessionID") val sessionId: String,
    val role: String,
    @SerialName("parentID") val parentId: String? = null,
    val time: JsonElement? = null,
    val agent: String? = null,
    val model: JsonElement? = null,
    @SerialName("modelID") val modelId: String? = null,
    @SerialName("providerID") val providerId: String? = null,
    val error: JsonElement? = null,
    val finish: String? = null
)

@Serializable
data class OpencodePart(
    val id: String,
    @SerialName("sessionID") val sessionId: String? = null,
    @SerialName("messageID") val messageId: String,
    val type: String,
    val text: String? = null,
    val tool: String? = null,
    @SerialName("callID") val callId: String? = null,
    val state: JsonObject? = null,
    val time: JsonElement? = null,
    val mime: String? = null,
    val url: String? = null,
    val filename: String? = null
)

@Serializable
data class OpencodeMessageWithParts(
    val info: OpencodeMessageInfo,
    val parts: List<OpencodePart> = emptyList()
)

@Serializable
data class OpencodePermission(
    val id: String,
    val type: String? = null,
    @SerialName("sessionID") val sessionId: String,
    @SerialName("messageID") val messageId: String? = null,
    @SerialName("callID") val callId: String? = null,
    val title: String? = null,
    val permission: String? = null,
    val pattern: JsonElement? = null,
    val patterns: List<String> = emptyList(),
    val metadata: JsonObject = buildJsonObject { },
    val tool: JsonObject? = null,
    val input: JsonElement? = null
)

@Serializable
data class OpencodeEvent(
    val type: String,
    val properties: JsonObject = buildJsonObject { }
)

@Serializable
data class OpencodePromptPart(
    val type: String = "text",
    val text: String
)

@Serializable
data class OpencodePromptRequest(
    val parts: List<OpencodePromptPart>
)

@Serializable
data class OpencodeCreateSessionRequest(
    val title: String? = null
)

@Serializable
data class OpencodeSessionStatus(
    val type: String,
    val attempt: Int? = null,
    val message: String? = null,
    val next: Long? = null
)

@Serializable
data class OpencodePermissionReplyRequest(
    val response: String
)
