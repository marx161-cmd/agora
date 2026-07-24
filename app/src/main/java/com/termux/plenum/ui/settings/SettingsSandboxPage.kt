package com.termux.plenum.ui.settings

import android.util.Log
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Switch
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.termux.plenum.data.repository.SettingsRepository
import com.termux.plenum.sandbox.SandboxManager
import com.termux.plenum.sandbox.openSandboxHome

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSandboxPage(sandboxManager: SandboxManager, settings: SettingsRepository? = null, onBack: () -> Unit, showDocFab: Boolean = false) {
    val ctx = LocalContext.current
    val available by remember { mutableStateOf(sandboxManager.isAvailableSync()) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Sandbox") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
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
                text = "Termux Sandbox",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (available) "Termux shell is available for command execution and file operations."
                else "Termux is not available. Install Termux and ensure this app is signed with the same key.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(16.dp))

            val statusColor = if (available) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.error;
            Text(
                text = if (available) "Ready" else "Not available",
                style = MaterialTheme.typography.titleMedium,
                color = statusColor
            )

            Spacer(Modifier.height(24.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = available) {
                        try {
                            ctx.openSandboxHome()
                        } catch (e: Exception) {
                            Log.w("SettingsSandboxPage", "Failed to open sandbox home", e)
                        }
                    },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Default.Folder,
                    null,
                    tint = if (available) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                    modifier = Modifier.size(24.dp)
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = "Open Termux Home",
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (available) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                )
            }

            Spacer(Modifier.height(24.dp))

            Text(
                text = "Permissions",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(Modifier.height(8.dp))

            // ── Clock Access ──
            val clockAccessEnabled by (settings?.clockAccessEnabled?.collectAsState() ?: remember { mutableStateOf(true) })
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { settings?.setClockAccessEnabled(!clockAccessEnabled) },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Default.Security,
                    null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Clock Access",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "When disabled, the AI won't know the current time and can't guilt-trip you about bedtime.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = clockAccessEnabled, onCheckedChange = { settings?.setClockAccessEnabled(it) })
            }

            Spacer(Modifier.height(8.dp))

            // ── Root Shell Access ──
            val rootShellEnabled by (settings?.rootShellEnabled?.collectAsState() ?: remember { mutableStateOf(false) })
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { settings?.setRootShellEnabled(!rootShellEnabled) },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Default.Folder,
                    null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Root Shell Access",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "When enabled, the AI assistant can use su/sudo in shell commands. Destructive system commands are always blocked.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = rootShellEnabled, onCheckedChange = { settings?.setRootShellEnabled(it) })
            }
        }
    }
}
