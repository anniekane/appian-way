package com.annie.appianway.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.annie.appianway.AppGraph
import com.annie.appianway.data.MapFile
import com.annie.appianway.data.MapImport
import com.annie.appianway.map.MapCameraState
import com.annie.appianway.map.MapMarker
import com.annie.appianway.map.MapPadding
import com.annie.appianway.map.MapPolyline
import com.annie.appianway.map.MapView
import com.annie.appianway.mapsource.MapSource
import com.annie.appianway.model.LinePoint
import com.annie.appianway.model.MapDocument
import com.annie.appianway.model.MapSummary
import com.annie.appianway.platform.SavedFile
import com.annie.appianway.platform.rememberTextFilePicker
import com.annie.appianway.platform.rememberTextFileSaver
import com.annie.appianway.protocol.MapEntry
import com.annie.appianway.sync.Connection
import com.annie.appianway.sync.MapMerge
import com.annie.appianway.ui.common.ConfirmDialog
import com.annie.appianway.ui.common.FileProblemDialog
import com.annie.appianway.ui.common.SettingsDialog
import com.annie.appianway.ui.editor.MapCreditsDialog
import com.annie.appianway.ui.editor.MapDetailsDialog
import com.annie.appianway.ui.editor.markerStylesOf
import com.annie.appianway.ui.icons.AppIcons
import com.annie.appianway.ui.offline.OfflineUi
import com.annie.appianway.ui.sync.FetchDialog
import com.annie.appianway.ui.sync.MapSyncDialog
import com.annie.appianway.ui.sync.ServerMapRow
import com.annie.appianway.ui.sync.ServerUi
import com.annie.appianway.ui.sync.SyncStatusLine
import com.annie.appianway.util.currentTimeMillis
import com.annie.appianway.util.relativeTime
import kotlin.math.floor
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(graph: AppGraph, offlineUi: OfflineUi, serverUi: ServerUi, onOpenMap: (String) -> Unit) {
    val repository = graph.repository
    val sync = graph.sync
    val maps by repository.summaries.collectAsState()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var creating by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<MapDocument?>(null) }
    var deleting by remember { mutableStateOf<MapSummary?>(null) }
    var showingSettings by remember { mutableStateOf(false) }
    var importProblem by remember { mutableStateOf<MapImport.Rejected?>(null) }
    var syncing by remember { mutableStateOf<MapSummary?>(null) }
    var fetching by remember { mutableStateOf<MapEntry?>(null) }

    fun tell(text: String, actionLabel: String? = null, action: (() -> Unit)? = null) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val duration = if (actionLabel == null) SnackbarDuration.Short else SnackbarDuration.Long
            if (snackbar.showSnackbar(text, actionLabel, duration = duration) == SnackbarResult.ActionPerformed) action?.invoke()
        }
    }

    val saveMapFile = rememberTextFileSaver { result ->
        when (result) {
            is SavedFile.Saved -> tell("Exported as “${result.name}”")
            is SavedFile.Failed -> tell("Couldn't export the map. ${result.reason}")
        }
    }
    val exportMap: (String) -> Unit = { mapId ->
        scope.launch { repository.exportFile(mapId)?.let { saveMapFile(it.fileName, it.text) } }
    }

    val chooseMapFile = rememberTextFilePicker(maxBytes = MapFile.MAX_FILE_BYTES) { file ->
        scope.launch {
            when (val result = graph.importMap(file)) {
                is MapImport.Rejected -> importProblem = result
                is MapImport.Imported -> {
                    val leftOut = when (val count = result.skippedPoints) {
                        0 -> ""
                        1 -> " One point without usable coordinates was left out."
                        else -> " $count points without usable coordinates were left out."
                    }
                    val linesLeftOut = when (val count = result.skippedLines) {
                        0 -> ""
                        1 -> " One line that had fewer than two usable points was left out."
                        else -> " $count lines that had fewer than two usable points were left out."
                    }
                    tell("“${result.document.name}” imported.$leftOut$linesLeftOut", "Open") { onOpenMap(result.document.id) }
                }
            }
        }
    }

    val listing = maps.isNotEmpty() || sync.fetchable.isNotEmpty()

    val notice = sync.notices.firstOrNull()
    LaunchedEffect(notice, sync.notices.size) {
        if (notice == null) return@LaunchedEffect
        while (snackbar.showSnackbar(notice, "OK", duration = SnackbarDuration.Indefinite) != SnackbarResult.ActionPerformed) {
            // bloop
        }
        sync.acknowledge(notice)
    }

    Scaffold(
        topBar = {
            BoxWithConstraints {
                val roomForWords = maxWidth >= 600.dp
                val roomForThePin = maxWidth >= 400.dp
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (roomForThePin) {
                                Icon(AppIcons.PinDrop, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                                Spacer(Modifier.width(10.dp))
                            }
                            Text("Appian Way", fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    },
                    actions = {
                        if (listing) {
                            if (roomForWords) {
                                TextButton(onClick = chooseMapFile) {
                                    Icon(AppIcons.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Import")
                                }
                            } else {
                                IconButton(onClick = chooseMapFile) {
                                    Icon(AppIcons.Download, contentDescription = "Import a map")
                                }
                            }
                        }
                        if (sync.offered) {
                            IconButton(onClick = { serverUi.open() }) {
                                Icon(serverIcon(sync.account != null, sync.connection), contentDescription = if (sync.account == null) "Sign in to your server" else "Your server")
                            }
                        }
                        if (graph.offline.available) {
                            IconButton(onClick = { offlineUi.open() }) {
                                Icon(AppIcons.OfflinePin, contentDescription = "Offline base maps")
                            }
                        }
                        IconButton(onClick = { showingSettings = true }) {
                            Icon(AppIcons.Settings, contentDescription = "Settings")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                )
            }
        },
        floatingActionButton = {
            if (listing) {
                ExtendedFloatingActionButton(
                    onClick = { creating = true },
                    icon = { Icon(AppIcons.Add, contentDescription = null) },
                    text = { Text("Create a new map") },
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            if (graph.offlineMode) OfflineModeBanner(onTurnOff = { graph.setOfflineMode(false) })
            val offered = sync.fetchable
            if (!listing) {
                EmptyState(
                    onCreate = { creating = true },
                    onImport = chooseMapFile,
                    modifier = Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding()),
                )
            } else {
                MapGrid(
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 8.dp,
                        bottom = padding.calculateBottomPadding() + 96.dp,
                    ),
                ) {
                    items(maps, key = { "map:" + it.id }) { summary ->
                        MapCard(
                            summary = summary,
                            graph = graph,
                            onOpen = { onOpenMap(summary.id) },
                            onEdit = { scope.launch { editing = repository.open(summary.id) } },
                            onDuplicate = {
                                scope.launch {
                                    if (repository.duplicate(summary.id) != null) {
                                        snackbar.showSnackbar("Copied “${summary.name}”", duration = SnackbarDuration.Short)
                                    }
                                }
                            },
                            onExport = { exportMap(summary.id) },
                            onDelete = { deleting = summary },
                            onSync = { syncing = summary },
                        )
                    }
                    if (offered.isNotEmpty()) {
                        item(key = "on-the-server", span = { GridItemSpan(maxLineSpan) }) {
                            Text(
                                "On ${sync.account?.serverName ?: "the server"}, not on this device",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 12.dp, start = 4.dp),
                            )
                        }
                        items(offered, key = { "server:" + it.id }) { entry ->
                            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                                ServerMapRow(entry, enabled = !graph.offlineMode, onGet = { fetching = entry }, modifier = Modifier.padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 6.dp))
                            }
                        }
                    }
                    val pictured = maps.map { graph.mapSource(it.baseMapId) }.distinctBy { it.id }.filter { it.credits.isNotEmpty() }
                    if (pictured.isNotEmpty()) {
                        item(key = "credits", span = { GridItemSpan(maxLineSpan) }) { PreviewCredits(pictured) }
                    }
                }
            }
        }
    }

    if (creating) {
        MapDetailsDialog(
            title = "Create a new map",
            confirmLabel = "Create",
            initialName = MapDocument.DEFAULT_MAP_NAME,
            initialDescription = "",
            initialKey = emptyList(),
            onConfirm = { name, description, key ->
                creating = false
                onOpenMap(repository.create(name, description, graph.defaultBaseMapId, key).id)
            },
            onDismiss = { creating = false },
        )
    }

    editing?.let { opened ->
        MapDetailsDialog(
            title = "Map details",
            confirmLabel = "Save",
            initialName = opened.name,
            initialDescription = opened.description,
            initialKey = opened.key,
            markersOnMap = remember(opened.id) { markerStylesOf(opened) },
            onConfirm = { name, description, key ->
                editing = null
                scope.launch {
                    val document = repository.open(opened.id) ?: return@launch
                    if (!sync.canEdit(opened.id)) return@launch
                    val changed = MapMerge.withDetails(document, opened, name, description, key)
                    if (changed !== document) repository.save(changed.copy(updatedAt = currentTimeMillis()))
                }
            },
            onDismiss = { editing = null },
        )
    }

    deleting?.let { summary ->
        val points = summary.pointCount
        val lines = summary.lineCount
        val contents = listOfNotNull(
            "$points ${if (points == 1) "point" else "points"}".takeIf { points > 0 },
            "$lines ${if (lines == 1) "line" else "lines"}".takeIf { lines > 0 },
        ).joinToString(" and ")
        val synced = sync.links[summary.id]
        ConfirmDialog(
            title = "Delete this map?",
            text = "“${summary.name}”" +
                (if (contents.isNotEmpty()) " and its $contents" else "") +
                " will be removed from this device." +
                when {
                    synced == null -> ""
                    synced.unsent -> " It has not reached the server yet."
                    synced.dirty && synced.role.canEdit -> " Map stays on the server without the changes from this device made."
                    else -> " Map stays on server."
                },
            confirmLabel = "Delete",
            destructive = true,
            onConfirm = {
                deleting = null
                scope.launch {
                    val removed = repository.delete(summary.id) ?: return@launch
                    val result = snackbar.showSnackbar("“${summary.name}” deleted", "Undo", duration = SnackbarDuration.Long)
                    if (result == SnackbarResult.ActionPerformed) {
                        repository.save(removed)
                        sync.restoreLink(removed.id)
                    }
                }
            },
            onDismiss = { deleting = null },
        )
    }

    if (showingSettings) {
        SettingsDialog(
            settings = graph.settings,
            myLocation = graph.myLocation,
            offlineMode = graph.offlineMode.takeIf { graph.offline.available },
            onOfflineModeChange = graph::setOfflineMode,
            onDismiss = { showingSettings = false },
        )
    }

    syncing?.let { summary ->
        MapSyncDialog(graph, summary.id, summary.name, onOpenServer = serverUi::open, onDismiss = { syncing = null })
    }

    fetching?.let { entry ->
        FetchDialog(
            graph = graph,
            entry = entry,
            onFetched = { mapId ->
                fetching = null
                tell("“${entry.name}” is on this device now.", "Open") { onOpenMap(mapId) }
            },
            onDismiss = { fetching = null },
        )
    }

    importProblem?.let { problem ->
        FileProblemDialog(
            title = problem.title,
            fileName = problem.fileName,
            reason = problem.reason,
            onChooseAnother = {
                importProblem = null
                chooseMapFile()
            },
            onDismiss = { importProblem = null },
        )
    }
}

private fun serverIcon(signedIn: Boolean, connection: Connection): ImageVector = when {
    !signedIn -> AppIcons.Cloud
    connection == Connection.Online -> AppIcons.CloudDone
    connection == Connection.Connecting -> AppIcons.CloudSync
    else -> AppIcons.CloudOff
}

@Composable
private fun MapGrid(contentPadding: PaddingValues, content: LazyGridScope.() -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 300.dp),
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize(),
        content = content,
    )
}

@Composable
private fun OfflineModeBanner(onTurnOff: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)) {
            Icon(AppIcons.CloudOff, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Offline mode is on", style = MaterialTheme.typography.labelLarge)
                Text(
                    "Maps show downloads only, no internet access.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            TextButton(onClick = onTurnOff) { Text("Turn off") }
        }
    }
}

@Composable
private fun EmptyState(onCreate: () -> Unit, onImport: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier.padding(32.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(112.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
        ) {
            Icon(AppIcons.Map, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(56.dp))
        }
        Spacer(Modifier.height(24.dp))
        Text("No maps yet", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(
            "Create a map, organize your places into layers and points, and see them on the globe.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 420.dp),
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onCreate, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
            Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Create a new map")
        }
        Spacer(Modifier.height(4.dp))
        TextButton(onClick = onImport, contentPadding = ButtonDefaults.TextButtonWithIconContentPadding) {
            Icon(AppIcons.Download, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Import a map")
        }
    }
}

@Composable
private fun MapCard(
    summary: MapSummary,
    graph: AppGraph,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    onSync: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val sync = graph.sync
    Card(
        onClick = onOpen,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        MapThumbnail(summary, graph, Modifier.fillMaxWidth().height(152.dp).clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)))
        Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 14.dp, end = 4.dp)) {
            Column(Modifier.weight(1f)) {
                Text(
                    summary.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (summary.description.isNotBlank()) {
                    Text(
                        summary.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                val layers = "${summary.layerCount} ${if (summary.layerCount == 1) "layer" else "layers"}"
                val points = "${summary.pointCount} ${if (summary.pointCount == 1) "point" else "points"}"
                val lines = when (summary.lineCount) {
                    0 -> ""
                    1 -> " - 1 line"
                    else -> " - ${summary.lineCount} lines"
                }
                Text(
                    "$layers - $points$lines - edited ${relativeTime(summary.updatedAt)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 6.dp),
                )
                SyncStatusLine(sync, summary.id, Modifier.padding(top = 4.dp), withSharing = true)
            }
            Box {
                IconButton(onClick = { menuOpen = true }) { Icon(AppIcons.MoreVert, contentDescription = "Map options") }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (sync.canEdit(summary.id)) CardMenuItem("Map details", AppIcons.Edit) { menuOpen = false; onEdit() }
                    CardMenuItem("Make a copy", AppIcons.ContentCopy) { menuOpen = false; onDuplicate() }
                    CardMenuItem("Export", AppIcons.Upload) { menuOpen = false; onExport() }
                    if (sync.offered) CardMenuItem("Sync & sharing", AppIcons.CloudSync) { menuOpen = false; onSync() }
                    CardMenuItem("Delete", AppIcons.Delete) { menuOpen = false; onDelete() }
                }
            }
        }
    }
}

@Composable
private fun CardMenuItem(text: String, icon: ImageVector, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text) },
        leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp)) },
        onClick = onClick,
    )
}

@Composable
private fun PreviewCredits(sources: List<MapSource>) {
    var showing by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        Text(
            "Map credits",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textDecoration = TextDecoration.Underline,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClickLabel = "Show the map credits", role = Role.Button) { showing = true }
                .padding(horizontal = 4.dp, vertical = 8.dp),
        )
    }
    if (showing) MapCreditsDialog(sources, onDismiss = { showing = false })
}

@Composable
private fun MapThumbnail(summary: MapSummary, graph: AppGraph, modifier: Modifier = Modifier) {
    val marginPx = with(LocalDensity.current) { 24.dp.toPx() }
    val pinHeadroomPx = with(LocalDensity.current) { 32.dp.toPx() }
    val camera = remember(summary.id, summary.bounds, summary.camera) {
        MapCameraState(summary.camera?.let { it.copy(zoom = floor(it.zoom - 1.0).coerceAtLeast(1.0)) }).also { state ->
            state.padding = MapPadding(top = pinHeadroomPx)
            summary.bounds?.let { state.fitBounds(it, maxFitZoom = 15.0, marginPx = marginPx) }
        }
    }
    val markers = remember(summary.preview) {
        summary.preview.mapIndexed { index, point -> MapMarker("preview-$index", point.lat, point.lon, point.color, point.icon, label = point.label) }
    }
    val lines = remember(summary.previewLines) {
        summary.previewLines.mapIndexed { index, line ->
            val points = line.path.chunked(2).filter { it.size == 2 }.mapIndexed { at, place -> LinePoint("$at", place[0], place[1]) }
            MapPolyline("preview-line-$index", points, line.color, line.closed)
        }
    }
    MapView(
        camera = camera,
        source = graph.mapSource(summary.baseMapId),
        tiles = graph.tiles,
        modifier = modifier,
        markers = markers,
        lines = lines,
        textSize = graph.settings.mapTextSize,
        interactive = false,
    )
}
