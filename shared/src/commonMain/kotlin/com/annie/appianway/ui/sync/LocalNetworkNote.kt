package com.annie.appianway.ui.sync

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.annie.appianway.AppGraph
import com.annie.appianway.platform.PermissionAnswer
import com.annie.appianway.platform.rememberLocalNetworkPermissionRequest
import com.annie.appianway.sync.ServerApi
import com.annie.appianway.sync.Transport
import com.annie.appianway.ui.icons.AppIcons

@Composable
internal fun rememberLocalNetworkBlocked(graph: AppGraph): MutableState<Boolean> {
    val access = graph.platform.localNetwork
    val blocked = remember(access) { mutableStateOf(access.isBlocked()) }
    LifecycleResumeEffect(access) {
        blocked.value = access.isBlocked()
        onPauseOrDispose { }
    }
    return blocked
}

internal fun isLocalAddress(address: String): Boolean {
    val normalized = ServerApi.normalizeAddress(address)?.first ?: return false
    return Transport.isOnLocalNetwork(Transport.hostOf(normalized))
}

@Composable
internal fun LocalNetworkNote(graph: AppGraph, onAllowed: () -> Unit, modifier: Modifier = Modifier) {
    val access = graph.platform.localNetwork
    var asksNoMore by remember { mutableStateOf(false) }
    val ask = rememberLocalNetworkPermissionRequest { answer ->
        when (answer) {
            PermissionAnswer.Granted -> onAllowed()
            is PermissionAnswer.Denied -> asksNoMore = !answer.canAskAgain
        }
    }
    Column(modifier) {
        Note(
            AppIcons.Info,
            "If the server is on the same network, Android has not let Appian Way reach other devices on it." +
                if (asksNoMore) " Allow in system settings for Appian Way, under 'Nearby devices'." else "",
        )
        TextButton(onClick = { if (asksNoMore) access.openSystemSettings() else ask() }) {
            Text(if (asksNoMore) "Open settings" else "Allow")
        }
    }
}
