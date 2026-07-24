package com.termux.plenum.di

import android.app.Application
import android.content.Context
import com.termux.plenum.data.MemoryManager
import com.termux.plenum.data.SettingsManager
import com.termux.plenum.data.local.ChatDao
import com.termux.plenum.data.local.ChatDatabase
import com.termux.plenum.data.repository.ConversationRepository
import com.termux.plenum.data.repository.SettingsRepository
import com.termux.plenum.data.AutoBackupManager
import com.termux.plenum.sandbox.SandboxManagerFactory
import com.termux.plenum.sandbox.TermuxSandboxManagerFactory
import com.termux.plenum.viewmodel.ChatViewModel
import com.termux.plenum.viewmodel.ChatViewModelFactory
import kotlinx.coroutines.flow.first

/**
 * Centralized dependency container (manual DI).
 *
 * Replaces the ad-hoc dependency creation previously spread across
 * MainActivity (ChatDatabase.build, ChatViewModelFactory instantiation).
 * All shared dependencies are created once and reused.
 *
 * This is a stepping stone toward a full DI framework (Hilt/Koin);
 * for a single-module project it provides sufficient decoupling and
 * testability without annotation processing overhead.
 */
class AppContainer(private val appContext: Context) {
    private val application = appContext.applicationContext as Application

    /** App-lifetime scope that backs the shared settings StateFlows. */
    private val appScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default
    )

    // ── Data Layer ────────────────────────────────────────────

    val settingsManager: SettingsManager by lazy { SettingsManager(appContext) }
    val memoryManager: MemoryManager by lazy { MemoryManager(appContext) }
    val database: ChatDatabase by lazy { ChatDatabase.build(appContext) }
    val chatDao: ChatDao by lazy { database.chatDao() }

    // ── Repositories ──────────────────────────────────────────

    val conversationRepository: ConversationRepository by lazy {
        ConversationRepository(chatDao)
    }
    val settingsRepository: SettingsRepository by lazy {
        SettingsRepository(settingsManager, appScope)
    }

    // ── Sandbox (Termux-backed) ───────────────────────────

    val sandboxManagerFactory: SandboxManagerFactory by lazy {
        TermuxSandboxManagerFactory(appContext) {
            runCatching {
                kotlinx.coroutines.runBlocking {
                    settingsManager.rootShellEnabled.first()
                }
            }.getOrDefault(false)
        }
    }

    // ── Auto Backup ───────────────────────────────────────────

    val autoBackupManager: AutoBackupManager by lazy {
        AutoBackupManager(appContext, settingsManager, chatDao, memoryManager)
    }

    // ── ViewModel Factory ─────────────────────────────────────

    fun chatViewModelFactory(): ChatViewModelFactory =
        ChatViewModelFactory(
            application, chatDao, settingsManager, memoryManager, appContext, sandboxManagerFactory,
            autoBackupManager, conversationRepository, settingsRepository
        )
}
