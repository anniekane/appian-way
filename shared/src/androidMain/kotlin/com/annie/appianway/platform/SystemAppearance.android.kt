package com.annie.appianway.platform

import android.app.UiModeManager
import android.content.Context
import android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
import android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.annie.appianway.ui.theme.ThemeMode

@Composable
actual fun SystemAppearance(mode: ThemeMode, dark: Boolean) {
    val activity = LocalActivity.current ?: return

    LaunchedEffect(activity, mode) {
        val uiModes = activity.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        uiModes?.setApplicationNightMode(
            when (mode) {
                ThemeMode.System -> UiModeManager.MODE_NIGHT_AUTO
                ThemeMode.Light -> UiModeManager.MODE_NIGHT_NO
                ThemeMode.Dark -> UiModeManager.MODE_NIGHT_YES
            },
        )
    }

    LaunchedEffect(activity, dark) {
        val bars = APPEARANCE_LIGHT_STATUS_BARS or APPEARANCE_LIGHT_NAVIGATION_BARS
        activity.window.insetsController?.setSystemBarsAppearance(if (dark) 0 else bars, bars)
    }
}
