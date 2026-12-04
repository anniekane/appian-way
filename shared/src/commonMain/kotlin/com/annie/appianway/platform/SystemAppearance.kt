package com.annie.appianway.platform

import androidx.compose.runtime.Composable
import com.annie.appianway.ui.theme.ThemeMode

@Composable
expect fun SystemAppearance(mode: ThemeMode, dark: Boolean)
