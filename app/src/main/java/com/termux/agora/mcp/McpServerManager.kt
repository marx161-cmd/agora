package com.termux.agora.mcp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

private val serverIdRegex = Regex("[^a-z0-9]")

class McpServerManager {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private val mutex = Mutex()
    private val clients = mutableMapOf<String, McpClient>()
    private val discoveredTools = mutableMapOf<String, List<McpToolMetadata>>()

    private var cachedServersJson: String? = null
    private var cachedServers: List<McpServerConfig> = emptyList()

    private var getServersJson: () -> String = { "" }
    private var setServersJson: (String) -> Unit = {}

    fun setPersistence(read: () -> String, write: (String) -> Unit) {
        getServersJson = read
        setServersJson = write
    }

    fun getServers(): List<McpServerConfig> {
        val jsonStr = getServersJson()
        if (jsonStr.isBlank()) return emptyList()
        if (jsonStr == cachedServersJson) return cachedServers
        return try {
            json.decodeFromString<List<McpServerConfig>>(jsonStr).also {
                cachedServersJson = jsonStr
                cachedServers = it
            }
        } catch (_: Exception) { emptyList() }
    }

    private fun saveServers(servers: List<McpServerConfig>) {
        val jsonStr = json.encodeToString(
            kotlinx.serialization.builtins.ListSerializer(McpServerConfig.serializer()), servers
        )
        setServersJson(jsonStr)
        cachedServersJson = jsonStr
        cachedServers = servers
    }

    fun addServer(name: String, url: String, headers: Map<String, String>): McpServerConfig {
        val servers = getServers().toMutableList()
        val id = generateServerId(name, servers)
        val config = McpServerConfig(id = id, name = name, url = url, headers = headers)
        servers.add(config)
        saveServers(servers)
        return config
    }

    fun removeServer(serverId: String) {
        val servers = getServers().toMutableList()
        servers.removeAll { it.id == serverId }
        saveServers(servers)
        clients[serverId]?.close()
        clients.remove(serverId)
        discoveredTools.remove(serverId)
    }

    fun setServerEnabled(serverId: String, enabled: Boolean) {
        val servers = getServers().toMutableList()
        val index = servers.indexOfFirst { it.id == serverId }
        if (index >= 0) {
            servers[index] = servers[index].copy(isEnabled = enabled)
            saveServers(servers)
        }
        if (!enabled) {
            clients[serverId]?.close()
            clients.remove(serverId)
            discoveredTools.remove(serverId)
        }
    }

    suspend fun connectAndDiscoverTools(serverId: String): Result<List<McpToolMetadata>> = withContext(Dispatchers.IO) {
        val server = getServers().find { it.id == serverId }
            ?: return@withContext Result.failure(McpException("Server not found: $serverId"))

        mutex.withLock { clients[serverId] }?.close()

        val client = McpClient(server.url, server.headers)
        try {
            client.initialize()
            val toolDefs = client.listTools()
            val metadata = toolDefs.map { def ->
                McpToolMetadata(
                    serverId = serverId,
                    name = def.name,
                    description = def.description ?: "",
                    inputSchema = def.inputSchema,
                )
            }
            mutex.withLock {
                clients[serverId] = client
                discoveredTools[serverId] = metadata
            }
            Result.success(metadata)
        } catch (e: Exception) {
            client.close()
            mutex.withLock {
                clients.remove(serverId)
                discoveredTools.remove(serverId)
            }
            Result.failure(e)
        }
    }

    fun getClientForServer(serverId: String): McpClient? = clients[serverId]

    fun getEnabledToolMetadata(): List<McpToolMetadata> {
        val enabledServers = getServers().filter { it.isEnabled }.map { it.id }.toSet()
        val disabled = disabledToolSet()
        return buildList {
            for ((serverId, tools) in discoveredTools) {
                if (serverId !in enabledServers) continue
                for (meta in tools) {
                    val id = toolIdKey(serverId, meta.name)
                    if (id !in disabled) add(meta)
                }
            }
        }
    }

    fun isToolEnabled(serverId: String, toolName: String): Boolean {
        val id = toolIdKey(serverId, toolName)
        return id !in disabledToolSet()
    }

    fun setToolEnabled(serverId: String, toolName: String, enabled: Boolean) {
        val id = toolIdKey(serverId, toolName)
        val current = disabledToolSet().toMutableSet()
        if (enabled) current.remove(id) else current.add(id)
        saveDisabledTools(current)
    }

    private var getDisabledToolsJson: () -> String = { "" }
    private var setDisabledToolsJson: (String) -> Unit = {}

    fun setToolPersistence(read: () -> String, write: (String) -> Unit) {
        getDisabledToolsJson = read
        setDisabledToolsJson = write
    }

    private fun disabledToolSet(): Set<String> {
        val json = getDisabledToolsJson()
        return json.split(",").filter { it.isNotBlank() }.toSet()
    }

    private fun saveDisabledTools(ids: Set<String>) {
        setDisabledToolsJson(ids.joinToString(","))
    }

    companion object {
        fun toolIdKey(serverId: String, toolName: String) = "$serverId/$toolName"
    }

    suspend fun connectEnabledServers() {
        val enabledServers = getServers().filter { it.isEnabled }
        coroutineScope {
            enabledServers
                .filter { !clients.containsKey(it.id) }
                .map { server ->
                    async {
                        try { connectAndDiscoverTools(server.id) }
                        catch (_: Exception) {}
                    }
                }
                .awaitAll()
        }
    }

    fun isConnected(serverId: String): Boolean = clients.containsKey(serverId)

    private fun generateServerId(name: String, existing: List<McpServerConfig>): String {
        val base = name.lowercase().replace(serverIdRegex, "_").take(30)
        val existingIds = existing.map { it.id }.toSet()
        if (base !in existingIds) return base
        var counter = 2
        while ("${base}_$counter" in existingIds) counter++
        return "${base}_$counter"
    }
}
