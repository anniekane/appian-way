package com.annie.appianway.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState

@Composable
actual fun rememberLocalNetworkPermissionRequest(onAnswer: (PermissionAnswer) -> Unit): () -> Unit {
    val callback by rememberUpdatedState(onAnswer)
    return remember { { callback(PermissionAnswer.Granted) } }
}
