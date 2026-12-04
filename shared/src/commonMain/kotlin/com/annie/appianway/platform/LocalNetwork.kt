package com.annie.appianway.platform

import androidx.compose.runtime.Composable

// for home servers
interface LocalNetworkAccess {
    fun isBlocked(): Boolean

    fun openSystemSettings()
}

object OpenLocalNetwork : LocalNetworkAccess {
    override fun isBlocked(): Boolean = false
    override fun openSystemSettings() = Unit
}

@Composable
expect fun rememberLocalNetworkPermissionRequest(onAnswer: (PermissionAnswer) -> Unit): () -> Unit
