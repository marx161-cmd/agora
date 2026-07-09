package com.termux.agora.mcp

import com.termux.agora.api.ToolDefinition
import com.termux.agora.api.ToolFunction
import com.termux.agora.api.ToolParameters
import com.termux.agora.api.ToolProperty
import com.termux.agora.tool.ToolProvider
import com.termux.agora.viewmodel.GenerationContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class McpToolProvider(
    private val serverManager: McpServerManager
) : ToolProvider {

    private val toolIds = mutableSetOf<String>()

    override fun definitions(ctx: GenerationContext): List<ToolDefinition> {
        val metadata = serverManager.getEnabledToolMetadata()
        toolIds.clear()
        return metadata.map { meta ->
            val toolId = toolId(meta.serverId, meta.name)
            toolIds.add(toolId)
            ToolDefinition(
                function = ToolFunction(
                    name = toolId,
                    description = meta.description,
                    parameters = convertToolParameters(meta.inputSchema),
                )
            )
        }
    }

    override suspend fun execute(name: String, arguments: String, ctx: GenerationContext): String {
        val serverId = toolIds.find { toolId(it, name.substringAfter("mcp_").substringBefore("_")) == name }
            ?: run {
                val parts = name.removePrefix("mcp_").split("_", limit = 2)
                if (parts.size == 2) parts[0] else return "Invalid MCP tool ID: $name"
            }

        val serverId2 = if (serverId != null) {
            name.removePrefix("mcp_").split("_", limit = 2).getOrNull(0) ?: return "Invalid tool ID"
        } else name.removePrefix("mcp_").split("_", limit = 2).getOrNull(0) ?: return "Invalid tool ID"

        val toolName = name.removePrefix("mcp_${serverId2}_")

        val client = serverManager.getClientForServer(serverId2)
            ?: return "MCP server '$serverId2' is not connected. Enable it in settings."

        val jsonArgs = try {
            kotlinx.serialization.json.Json.parseToJsonElement(arguments).jsonObject
        } catch (_: Exception) {
            buildJsonObject {}
        }

        return try {
            client.callTool(toolName, jsonArgs)
        } catch (e: Exception) {
            "MCP tool '$name' failed: ${e.message}"
        }
    }

    override fun handles(name: String): Boolean = name.startsWith("mcp_")

    companion object {
        fun toolId(serverId: String, toolName: String): String = "mcp_${serverId}_$toolName"

        fun convertToolParameters(inputSchema: JsonObject?): ToolParameters {
            if (inputSchema == null) return ToolParameters(properties = emptyMap())
            val properties = inputSchema["properties"]?.jsonObject ?: return ToolParameters(properties = emptyMap())
            val required = try {
                inputSchema["required"]?.jsonArray?.map { it.jsonPrimitive.content }?.toSet() ?: emptySet()
            } catch (_: Exception) { emptySet() }

            val propMap = mutableMapOf<String, ToolProperty>()
            for ((propName, prop) in properties) {
                try {
                    val obj = prop.jsonObject
                    val type = obj["type"]?.jsonPrimitive?.content ?: "string"
                    val desc = obj["description"]?.jsonPrimitive?.content ?: ""
                    val items = obj["items"]?.jsonObject?.let { itemObj ->
                        ToolProperty(
                            type = itemObj["type"]?.jsonPrimitive?.content ?: "string",
                            description = itemObj["description"]?.jsonPrimitive?.content ?: "",
                        )
                    }
                    propMap[propName] = ToolProperty(type = type, description = desc, items = items)
                } catch (_: Exception) {}
            }

            return ToolParameters(properties = propMap, required = required.toList())
        }
    }
}
