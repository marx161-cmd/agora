package com.termux.plenum.sandbox

/**
 * Factory for creating [SandboxManager] instances.
 * Each flavor provides its own implementation:
 * - fdroid → FdroidSandboxManagerFactory (creates ProotSandboxManager)
 * - play   → PlaySandboxManagerFactory (creates no-op stub)
 */
interface SandboxManagerFactory {
    /** Create a new SandboxManager instance. */
    fun create(): SandboxManager

    /** Whether the sandbox feature is available in this build. */
    fun isAvailable(): Boolean
}

/**
 * The two independent local execution backends: the real Termux install
 * (shares this app's UID, no isolation from the actual device) and the
 * proot-isolated Alpine Linux sandbox (own rootfs, contained from Termux
 * and the rest of the device). Threaded as one object through the
 * AppContainer → ChatViewModelFactory → ChatViewModel → GenerationManager →
 * ShellToolProvider chain instead of doubling every constructor signature.
 */
data class SandboxFactories(
    val termux: SandboxManagerFactory?,
    val alpine: SandboxManagerFactory?
)
