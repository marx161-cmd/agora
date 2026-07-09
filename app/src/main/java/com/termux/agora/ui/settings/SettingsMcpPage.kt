package com.termux.agora.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.termux.agora.viewmodel.ChatViewModel
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsMcpPage(viewModel: ChatViewModel, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val serverManager = viewModel.mcpServerManager
    var servers by remember { mutableStateOf(serverManager.getServers()) }
    var showAddDialog by remember { mutableStateOf(false) }
    var newUrl by remember { mutableStateOf("") }
    var newName by remember { mutableStateOf("") }
    var refreshing by remember { mutableStateOf<String?>(null) }

    fun refresh() { servers = serverManager.getServers() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("MCP Servers") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { showAddDialog = true }) {
                        Icon(Icons.Default.Add, contentDescription = "Add MCP server")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            Text(
                text = "MCP (Model Context Protocol) servers expose tools that the AI can use. Connect to any Streamable HTTP MCP endpoint.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(16.dp))

            for (server in servers) {
                SettingsGroup(title = server.name.ifBlank { server.url.take(40) }, items = listOf {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text(server.url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Server", Modifier.weight(1f))
                            Switch(
                                checked = server.isEnabled,
                                onCheckedChange = {
                                    serverManager.setServerEnabled(server.id, it)
                                    refresh()
                                }
                            )
                        }
                        Spacer(Modifier.height(4.dp))

                        val connected = serverManager.isConnected(server.id)
                        Row {
                            TextButton(onClick = {
                                refreshing = server.id
                                scope.launch {
                                    serverManager.connectAndDiscoverTools(server.id)
                                    refreshing = null
                                    refresh()
                                }
                            }) {
                                if (refreshing == server.id) {
                                    CircularProgressIndicator(Modifier.padding(12.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(Icons.Default.Refresh, null)
                                    Spacer(Modifier.width(4.dp))
                                    Text(if (connected) "Reconnect" else "Connect")
                                }
                            }
                            TextButton(onClick = {
                                serverManager.removeServer(server.id)
                                refresh()
                            }) {
                                Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error)
                            }
                        }

                        if (connected) {
                            val allMetadata = serverManager.getEnabledToolMetadata()
                                .filter { it.serverId == server.id }
                            val allToolNames = if (allMetadata.isNotEmpty()) allMetadata.map { it.name }.toSet()
                            else emptySet()

                            if (allToolNames.isEmpty()) {
                                Text("No tools discovered", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                Spacer(Modifier.height(4.dp))
                                Text("Tools:", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                for (toolName in allToolNames) {
                                    val enabled = serverManager.isToolEnabled(server.id, toolName)
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("  $toolName", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                        Switch(
                                            checked = enabled,
                                            onCheckedChange = {
                                                serverManager.setToolEnabled(server.id, toolName, it)
                                                refresh()
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                })
                Spacer(Modifier.height(8.dp))
            }

            if (servers.isEmpty()) {
                SettingsGroup(title = "No servers configured", items = listOf {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("Add a Streamable HTTP MCP server URL to get started.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                })
            }
        }
    }

    if (showAddDialog) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text("Add MCP Server") },
            text = {
                Column {
                    OutlinedTextField(value = newName, onValueChange = { newName = it }, label = { Text("Name (optional)") }, singleLine = true, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = newUrl, onValueChange = { newUrl = it }, label = { Text("Server URL") }, placeholder = { Text("http://host:port/mcp") }, singleLine = true, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(onClick = {
                    val url = newUrl.trim()
                    if (url.isNotBlank()) {
                        val name = newName.trim().ifBlank { url }
                        serverManager.addServer(name, url, emptyMap())
                        showAddDialog = false; newUrl = ""; newName = ""
                        refresh()
                        scope.launch { serverManager.connectAndDiscoverTools(serverManager.getServers().last().id); refresh() }
                    }
                }, enabled = newUrl.isNotBlank()) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { showAddDialog = false }) { Text("Cancel") } }
        )
    }
}
