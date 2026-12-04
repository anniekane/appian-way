package com.annie.appianway.platform

import androidx.compose.runtime.Composable

// no offline maps for web rn
@Composable
actual fun KeepScreenOn() = Unit

@Composable
actual fun rememberNotificationPermissionRequest(): () -> Unit = {}
