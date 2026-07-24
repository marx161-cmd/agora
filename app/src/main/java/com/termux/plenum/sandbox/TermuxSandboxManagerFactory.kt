package com.termux.plenum.sandbox

import android.content.Context

class TermuxSandboxManagerFactory(
    private val context: Context,
    private val isRootShellEnabled: () -> Boolean = { false }
) : SandboxManagerFactory {
    override fun create(): SandboxManager = TermuxSandboxManager(context, isRootShellEnabled)
    override fun isAvailable(): Boolean = shouldUseTermuxSandbox(context)
}
