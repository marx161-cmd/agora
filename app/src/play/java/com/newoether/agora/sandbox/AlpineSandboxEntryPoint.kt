package com.termux.plenum.sandbox

import android.content.Context

/**
 * Flavor-specific resolution point: the play flavor's no-op stub (proot/Alpine
 * isn't available in Play builds). The fdroid flavor provides its own real
 * implementation of this same function signature under its own source set.
 */
fun newAlpineSandboxManagerFactory(context: Context): SandboxManagerFactory =
    PlaySandboxManagerFactory()
