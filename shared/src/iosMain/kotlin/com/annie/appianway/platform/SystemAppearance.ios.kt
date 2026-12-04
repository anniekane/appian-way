package com.annie.appianway.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.annie.appianway.ui.theme.ThemeMode
import kotlinx.coroutines.delay
import platform.UIKit.UIApplication
import platform.UIKit.UIUserInterfaceStyle
import platform.UIKit.UIWindow

@Composable
actual fun SystemAppearance(mode: ThemeMode, dark: Boolean) {
    LaunchedEffect(mode) {
        val style = when (mode) {
            ThemeMode.System -> UIUserInterfaceStyle.UIUserInterfaceStyleUnspecified
            ThemeMode.Light -> UIUserInterfaceStyle.UIUserInterfaceStyleLight
            ThemeMode.Dark -> UIUserInterfaceStyle.UIUserInterfaceStyleDark
        }
        repeat(40) {
            val windows = UIApplication.sharedApplication.windows.filterIsInstance<UIWindow>()
            if (windows.isNotEmpty()) {
                windows.forEach { it.overrideUserInterfaceStyle = style }
                return@LaunchedEffect
            }
            delay(50)
        }
    }
}
