package com.annie.appianway.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

//no user location of web rn
@Composable
actual fun rememberLocationPermissionRequest(onAnswer: (PermissionAnswer) -> Unit): () -> Unit = remember { {} }
