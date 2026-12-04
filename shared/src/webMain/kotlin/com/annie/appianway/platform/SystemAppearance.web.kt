@file:OptIn(ExperimentalWasmJsInterop::class)

package com.annie.appianway.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.annie.appianway.ui.theme.ThemeMode
import kotlin.js.ExperimentalWasmJsInterop

@Composable
actual fun SystemAppearance(mode: ThemeMode, dark: Boolean) {
    LaunchedEffect(mode) { applyPageTheme(mode.storedName) }
}

private fun applyPageTheme(theme: String): Unit = js("{ if (window.appianWaySetTheme) window.appianWaySetTheme(theme); }")
