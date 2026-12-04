package com.annie.appianway.ui.offline

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.annie.appianway.offline.OfflineMaps
import com.annie.appianway.offline.OfflineRegion
import com.annie.appianway.offline.OfflineState
import com.annie.appianway.platform.KeepScreenOn
import com.annie.appianway.ui.icons.AppIcons
import com.annie.appianway.util.formatBytes
import com.annie.appianway.util.formatCount
import kotlinx.coroutines.delay

private val BarHeight = 56.dp
private val BarProgressHeight = 3.dp

private const val FINISHED_SHOWN_MILLIS = 8_000L

@Composable
fun DownloadBarHost(offline: OfflineMaps, offlineMode: Boolean, onOpen: (OfflineRegion) -> Unit, content: @Composable () -> Unit) {
    val regions = offline.regions
    val finished = offline.finished
    var setAside by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val current = regions.firstOrNull { it.state == OfflineState.Downloading || it.state == OfflineState.Waiting }
        ?: regions.firstOrNull { it.state == OfflineState.Queued }
        ?: regions.lastOrNull { (it.state == OfflineState.Paused || it.state == OfflineState.Failed) && it.id !in setAside }
    LaunchedEffect(regions) {
        val stopped = regions.filter { it.state == OfflineState.Paused || it.state == OfflineState.Failed }.map { it.id }
        if (setAside.any { it !in stopped }) setAside = setAside.filter { it in stopped }
    }
    val shown = current ?: finished

    if (finished != null) {
        LaunchedEffect(finished.id) {
            delay(FINISHED_SHOWN_MILLIS)
            offline.acknowledgeFinished()
        }
    }
    if (!offline.unattended && regions.any { it.state == OfflineState.Downloading }) KeepScreenOn()

    val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val height by animateDpAsState(if (shown != null && !typing) BarHeight else 0.dp)

    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().padding(bottom = height)) { content() }
        if (shown != null && height > 0.dp) {
            DownloadBar(
                region = shown,
                waiting = regions.count { it.state == OfflineState.Queued && it.id != shown.id },
                offlineMode = offlineMode,
                canGoOn = offline.canGoOn(shown),
                onOpen = { onOpen(shown) },
                onPause = { offline.pause(shown.id) },
                onResume = { offline.resume(shown.id) },
                onDismiss = { if (shown.state == OfflineState.Complete) offline.acknowledgeFinished() else setAside = setAside + shown.id },
                modifier = Modifier.align(Alignment.BottomCenter).offset(y = BarHeight - height),
            )
        }
    }
}

@Composable
private fun DownloadBar(
    region: OfflineRegion,
    waiting: Int,
    offlineMode: Boolean,
    canGoOn: Boolean,
    onOpen: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val look = lookOf(region, waiting, offlineMode)
    Surface(
        onClick = onOpen,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 8.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column {
            if (region.state == OfflineState.Queued || region.state == OfflineState.Waiting) {
                LinearProgressIndicator(Modifier.fillMaxWidth().height(BarProgressHeight))
            } else {
                LinearProgressIndicator(
                    progress = { region.progress },
                    modifier = Modifier.fillMaxWidth().height(BarProgressHeight),
                    color = if (look.problem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    drawStopIndicator = {},
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .height(BarHeight - BarProgressHeight)
                    .padding(start = 16.dp, end = 4.dp),
            ) {
                Icon(
                    look.icon,
                    contentDescription = null,
                    tint = if (look.problem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp),
                )
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(look.title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        look.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                when {
                    region.active -> IconButton(onClick = onPause) { Icon(AppIcons.Pause, contentDescription = "Pause download") }
                    region.state == OfflineState.Complete || offlineMode || !canGoOn ->
                        IconButton(onClick = onDismiss) { Icon(AppIcons.Close, contentDescription = "Dismiss") }
                    else -> IconButton(onClick = onResume) { Icon(AppIcons.PlayArrow, contentDescription = "Continue download") }
                }
            }
            Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.safeDrawing))
        }
    }
}

private class BarLook(val icon: ImageVector, val title: String, val detail: String, val problem: Boolean = false)

private fun lookOf(region: OfflineRegion, waiting: Int, offlineMode: Boolean): BarLook {
    val name = "“${region.name}”"
    val more = if (waiting > 0) " - $waiting more to come" else ""
    val size = formatBytes(region.bytes)
    return when (region.state) {
        OfflineState.Downloading -> BarLook(AppIcons.DownloadForOffline, "Downloading $name", "${tilesOf(region)} - $size$more")
        OfflineState.Queued -> BarLook(AppIcons.DownloadForOffline, "Getting ready to download $name", "${formatCount(region.tileCount)} tiles$more")
        OfflineState.Waiting -> BarLook(AppIcons.CloudOff, "Waiting for the map server…", "$name - ${tilesOf(region)}$more")
        OfflineState.Paused -> BarLook(
            AppIcons.Pause,
            if (offlineMode) "Download paused: offline mode is on" else "Download paused",
            "$name - ${tilesOf(region)} - $size",
        )
        OfflineState.Failed -> BarLook(AppIcons.Error, "The download of $name stopped", region.problem ?: "Tap to see more.", problem = true)
        OfflineState.Complete, OfflineState.Removing ->
            BarLook(AppIcons.CheckCircle, "$name is ready to use offline", "${formatCount(region.tilesStored)} tiles -- $size")
    }
}
