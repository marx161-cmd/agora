package com.termux.plenum.viewmodel

import android.app.Application
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.termux.plenum.data.AutoBackupManager
import com.termux.plenum.data.MemoryManager
import com.termux.plenum.data.SettingsManager
import com.termux.plenum.api.local.LocalProvider
import com.termux.plenum.automation.TaskExecutionEngine
import com.termux.plenum.automation.TaskManager
import com.termux.plenum.automation.LoopManager
import com.termux.plenum.automation.ConversationExecutionCoordinator
import com.termux.plenum.automation.AutomationExecutionGate
import com.termux.plenum.tool.AutomationToolProvider
import com.termux.plenum.tool.McpToolProvider
import com.termux.plenum.mcp.McpRegistry
import com.termux.plenum.data.local.ChatDao
import com.termux.plenum.data.local.ChatDatabase
import com.termux.plenum.data.repository.ConversationRepository
import com.termux.plenum.data.repository.SettingsRepository
import com.termux.plenum.sandbox.SandboxManagerFactory
import com.termux.plenum.sandbox.TermuxSandboxManagerFactory

class ChatViewModelFactory(
    private val application: Application,
    private val database: ChatDatabase,
    private val chatDao: ChatDao,
    private val settingsManager: SettingsManager,
    private val memoryManager: MemoryManager,
    private val context: Context,
    private val sandboxFactory: SandboxManagerFactory? = null,
    private val termuxSandboxManagerFactory: TermuxSandboxManagerFactory? = null,
    private val autoBackupManager: AutoBackupManager,
    private val conversationRepository: ConversationRepository,
    private val settingsRepository: SettingsRepository,
    private val localProvider: LocalProvider,
    private val providerRegistry: ProviderRegistry,
    private val taskManager: TaskManager,
    private val loopManager: LoopManager,
    private val automationToolProvider: AutomationToolProvider,
    private val conversationExecutionCoordinator: ConversationExecutionCoordinator,
    private val automationExecutionGate: AutomationExecutionGate,
    private val conversationStateRegistry: ConversationStateRegistry,
    private val shellConfirmationController: ShellConfirmationController,
    private val mcpRegistry: McpRegistry,
    private val mcpToolProvider: McpToolProvider,
    private val taskExecutionEngine: TaskExecutionEngine,
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(ChatViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return ChatViewModel(
                application, database, chatDao, settingsManager, memoryManager, context, sandboxFactory,
                termuxSandboxManagerFactory,
                autoBackupManager, conversationRepository, settingsRepository, localProvider, providerRegistry,
                taskManager, loopManager, automationToolProvider, conversationExecutionCoordinator,
                automationExecutionGate, conversationStateRegistry, shellConfirmationController,
                mcpRegistry, mcpToolProvider, taskExecutionEngine,
            ) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
