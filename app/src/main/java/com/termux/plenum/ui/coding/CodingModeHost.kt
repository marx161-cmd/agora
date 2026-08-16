package com.termux.plenum.ui.coding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.termux.plenum.data.SettingsManager

/**
 * Hosts the parallel "Coding Sessions" mode alongside the normal chat surface.
 * When [showCoding] is true, [CodingScreen] replaces [chatContent]; otherwise the
 * chat content renders as-is. A small Chat/Coding chip row floats at the top of
 * the parent [BoxScope] while a switch is offered.
 */
@Composable
fun BoxScope.CodingModeHost(
    showCoding: Boolean,
    settingsManager: SettingsManager,
    snackbarHostState: SnackbarHostState,
    onOpenSettings: () -> Unit,
    onSwitchToChat: () -> Unit,
    showSwitchChips: Boolean,
    onSelectChat: () -> Unit,
    onSelectCoding: () -> Unit,
    chatContent: @Composable () -> Unit,
) {
    if (showCoding) {
        CodingScreen(
            settingsManager = settingsManager,
            snackbarHostState = snackbarHostState,
            onOpenSettings = onOpenSettings,
            onSwitchToAgora = onSwitchToChat,
        )
    } else {
        chatContent()
    }

    if (showSwitchChips) {
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FilterChip(
                selected = !showCoding,
                onClick = onSelectChat,
                label = { Text("Chat") },
            )
            FilterChip(
                selected = showCoding,
                onClick = onSelectCoding,
                label = { Text("Coding") },
            )
        }
    }
}
