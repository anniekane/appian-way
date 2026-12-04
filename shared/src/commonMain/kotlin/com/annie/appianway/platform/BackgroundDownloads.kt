package com.annie.appianway.platform

import androidx.compose.runtime.Composable

// download becomes a background service if app isnt in the foreground
interface BackgroundDownloads {
    val unattended: Boolean get() = false

    fun setActive(active: Boolean) {}

    fun appInFront() {}

    fun onLeftUnattended(tell: () -> Unit) {}

    companion object {
        val None: BackgroundDownloads = object : BackgroundDownloads {}
    }
}

@Composable
expect fun rememberNotificationPermissionRequest(): () -> Unit
