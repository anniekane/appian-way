package com.annie.appianway.ui.offline

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.annie.appianway.offline.OfflineMaps
import com.annie.appianway.offline.OfflineRegion
import com.annie.appianway.offline.OfflineState
import com.annie.appianway.ui.icons.AppIcons
import com.annie.appianway.util.formatBytes
import com.annie.appianway.util.formatCount

@Composable
fun OfflineDownloadsPanel(
    state: OfflineScreenState,
    offline: OfflineMaps,
    onDownloadArea: () -> Unit,
    onRename: (regionId: String) -> Unit,
    onDelete: (regionId: String) -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    val regions = state.regions
    val focusedId = state.focusedId
    var free by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(regions.map { it.id to it.state }, offline.cleared) { free = offline.freeBytes() }

    val list = rememberLazyListState()
    LaunchedEffect(focusedId) {
        val index = regions.indexOfFirst { it.id == focusedId }
        if (index < 0) return@LaunchedEffect
        val layout = list.layoutInfo
        val row = layout.visibleItemsInfo.firstOrNull { it.key == focusedId }
        val inView = row != null && row.offset >= layout.viewportStartOffset && row.offset + row.size <= layout.viewportEndOffset
        if (!inView) list.animateScrollToItem(index + ITEMS_BEFORE_ROWS)
    }

    Column(modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = if (onBack != null) 4.dp else 20.dp, end = 16.dp, top = if (onBack != null) 8.dp else 4.dp, bottom = 4.dp),
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack) { Icon(AppIcons.ArrowBack, contentDescription = "Back") }
                Spacer(Modifier.width(6.dp))
            } else {
                Icon(AppIcons.OfflinePin, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
            }
            Text(
                "Offline base maps",
                style = if (onBack != null) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                fontWeight = if (onBack != null) FontWeight.Normal else FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        LazyColumn(state = list, contentPadding = contentPadding, modifier = Modifier.weight(1f, fill = false)) {
            item(key = "about") {
                Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 12.dp)) {
                    Text(
                        if (regions.isEmpty()) {
                            "Download part of a base map on this device."
                        } else {
                            "Parts of the base maps downloaded on this device."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = onDownloadArea,
                        enabled = state.canDownload && state.hasBaseMaps,
                        contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                        modifier = Modifier.padding(top = 12.dp).fillMaxWidth(),
                    ) {
                        Icon(AppIcons.DownloadForOffline, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Download an area")
                    }
                    if (!state.hasBaseMaps || !state.canDownload) {
                        Text(
                            if (!state.hasBaseMaps) {
                                "You have no base map to download an area of. Import one first: open a map, and choose Import XML under Base map."
                            } else {
                                "Offline mode is on, so nothing can be downloaded. It can be disabled in Settings."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            }

            items(regions, key = { it.id }) { region ->
                RegionRow(
                    region = region,
                    baseMaps = region.maps.joinToString(", ") { state.nameOf(it) },
                    focused = region.id == focusedId,
                    canDownload = state.canDownload,
                    onClick = { state.focus(region.id) },
                    onPause = { offline.pause(region.id) },
                    onResume = { offline.resume(region.id) },
                    onRename = { onRename(region.id) },
                    onDelete = { onDelete(region.id) },
                )
            }

        }

        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val storage = listOfNotNull(
                if (regions.isNotEmpty()) "Up to ${formatBytes(regions.sumOf { it.bytes })} used by offline base maps" else null,
                free?.let { "${formatBytes(it)} free on this device" },
            )
            if (storage.isNotEmpty()) {
                Text(storage.joinToString(" - "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            offline.saveError?.let {
                Text(
                    "The list of downloads could not be saved: $it",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

private const val ITEMS_BEFORE_ROWS = 1

@Composable
private fun RegionRow(
    region: OfflineRegion,
    baseMaps: String,
    focused: Boolean,
    canDownload: Boolean,
    onClick: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val status = statusOf(region)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (focused) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .clickable(role = Role.Button, onClickLabel = "Show on the map", onClick = onClick)
            .padding(start = 12.dp, top = 8.dp, bottom = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f).padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    region.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "$baseMaps - ${zoomLevels(region)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    status.text,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (status.problem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }) { Icon(AppIcons.MoreVert, contentDescription = "Options for ${region.name}") }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    when {
                        region.active -> Item("Pause", AppIcons.Pause) { menuOpen = false; onPause() }
                        region.state == OfflineState.Paused -> Item("Resume", AppIcons.PlayArrow, enabled = canDownload) { menuOpen = false; onResume() }
                        region.tilesStored < region.tileCount -> Item("Try again", AppIcons.PlayArrow, enabled = canDownload) { menuOpen = false; onResume() }
                    }
                    Item("Rename", AppIcons.Edit) { menuOpen = false; onRename() }
                    Item("Delete", AppIcons.Delete) { menuOpen = false; onDelete() }
                }
            }
        }
        if (region.unfinished) {
            LinearProgressIndicator(
                progress = { region.progress },
                modifier = Modifier.padding(top = 8.dp, end = 12.dp).fillMaxWidth().height(4.dp),
                drawStopIndicator = {},
            )
        }
    }
}

@Composable
private fun Item(text: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text) },
        leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp)) },
        enabled = enabled,
        onClick = onClick,
    )
}

internal fun zoomLevels(region: OfflineRegion): String =
    if (region.minZoom == region.maxZoom) "zoom level ${region.minZoom}" else "zoom levels ${region.minZoom}–${region.maxZoom}"

internal fun tilesOf(region: OfflineRegion): String = "${formatCount(region.tilesStored)} of ${formatCount(region.tileCount)} tiles"

internal class RegionStatus(val text: String, val problem: Boolean = false)

internal fun statusOf(region: OfflineRegion): RegionStatus {
    val size = formatBytes(region.bytes)
    val percent = "${(region.progress * 100).toInt()}%"
    return when (region.state) {
        OfflineState.Queued -> RegionStatus("Waiting for another download to finish")
        OfflineState.Downloading -> RegionStatus("Downloading - ${tilesOf(region)} - $size")
        OfflineState.Waiting -> RegionStatus("The map server can't be reached; trying again shortly -- $percent")
        OfflineState.Paused -> RegionStatus("Paused at $percent - $size")
        OfflineState.Failed -> RegionStatus(region.problem ?: "The download stopped.", problem = true)
        OfflineState.Complete, OfflineState.Removing -> {
            val missing = region.tileCount - region.tilesStored
            if (missing > 0) {
                RegionStatus(
                    "$size - ${formatCount(region.tilesStored)} tiles -- ${formatCount(missing)} ${if (missing == 1L) "tile" else "tiles"} could not be downloaded",
                    problem = true,
                )
            } else {
                RegionStatus("$size - ${formatCount(region.tileCount)} tiles")
            }
        }
    }
}
