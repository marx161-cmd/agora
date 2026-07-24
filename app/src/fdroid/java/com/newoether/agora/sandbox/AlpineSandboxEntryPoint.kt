package com.termux.plenum.sandbox

import android.content.Context

/**
 * Flavor-specific resolution point: the fdroid flavor's real proot/Alpine
 * factory. The play flavor provides its own no-op implementation of this
 * same function signature under its own source set — Gradle includes
 * exactly one at compile time depending on the active flavor.
 */
fun newAlpineSandboxManagerFactory(context: Context): SandboxManagerFactory =
    FdroidSandboxManagerFactory(context)
