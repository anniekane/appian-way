package com.annie.appianway.ui.offline

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.annie.appianway.AppGraph
import com.annie.appianway.map.LocationMark
import com.annie.appianway.map.MapPadding
import com.annie.appianway.map.MapView
import com.annie.appianway.model.CameraPosition
import com.annie.appianway.offline.OfflineMaps
import com.annie.appianway.platform.rememberNotificationPermissionRequest
import com.annie.appianway.ui.common.BackHandler
import com.annie.appianway.ui.common.ConfirmDialog
import com.annie.appianway.ui.common.NameDialog
import com.annie.appianway.ui.editor.MapButton
import com.annie.appianway.ui.editor.MapSearchBar
import com.annie.appianway.ui.editor.MapSourceLabel
import com.annie.appianway.ui.editor.ScaleBar
import com.annie.appianway.ui.editor.StatusBarScrim
import com.annie.appianway.ui.editor.TileProblemChip
import com.annie.appianway.ui.editor.ZoomControls
import com.annie.appianway.ui.editor.rememberBaseMapsKeptHere
import com.annie.appianway.ui.icons.AppIcons
import com.annie.appianway.util.formatBytes
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private val WideLayoutMinWidth = 720.dp
private val PanelWidth = 360.dp
private val Edge = 12.dp
private val SearchBarHeight = 52.dp

private class OfflineDialogs {
    var renaming by mutableStateOf<String?>(null)
    var deleting by mutableStateOf<String?>(null)
    var naming by mutableStateOf(false)
}

private class OfflineActions(
    val onBack: () -> Unit,
    val onGoToMyLocation: () -> Unit,
)

@Composable
fun OfflineScreen(graph: AppGraph, ui: OfflineUi, start: OfflineStart, onExit: () -> Unit) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val state = remember {
        OfflineScreenState(
            offline = graph.offline,
            sources = { graph.mapSources },
            places = graph.places,
            scope = scope,
            start = start,
            fallbackView = graph.repository.summaries.value.firstOrNull()?.let { latest ->
                latest.camera ?: latest.bounds?.let { CameraPosition(it.centerLat, it.centerLon, 10.0) }
            },
            online = { !graph.offlineMode },
        )
    }
    val dialogs = remember { OfflineDialogs() }
    val snackbar = remember { SnackbarHostState() }
    val mapFocus = remember { FocusRequester() }
    SideEffect { state.fitMarginPx = with(density) { 40.dp.toPx() } }

    fun notify(text: String) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(text, duration = SnackbarDuration.Short)
        }
    }

    LaunchedEffect(state) {
        runCatching { mapFocus.requestFocus() }
        val regionId = state.initialRegionId ?: return@LaunchedEffect
        snapshotFlow { state.camera.hasViewport }.first { it }
        repeat(2) { withFrameNanos { } }
        state.focus(regionId, animate = false)
    }
    val wanted = ui.wantedRegionId
    LaunchedEffect(wanted) {
        if (wanted != null) {
            state.focus(wanted)
            ui.wantedRegionId = null
        }
    }

    val myLocation = graph.myLocation
    if (myLocation.available) {
        val lifecycleOwner = LocalLifecycleOwner.current
        LaunchedEffect(myLocation, lifecycleOwner) {
            lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) { myLocation.track() }
        }
    }
    val actions = OfflineActions(
        onBack = { if (state.selection != null) state.cancelSelecting() else onExit() },
        onGoToMyLocation = {
            val position = myLocation.location
            when {
                position != null -> state.showMyLocation(position.lat, position.lon, position.accuracyMeters)
                !myLocation.deviceLocationOn -> notify("Location is turned off on this device")
                else -> notify("Still finding your position…")
            }
        },
    )

    BackHandler(onBack = actions.onBack)

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onKeyEvent { event ->
                when {
                    event.type != KeyEventType.KeyDown || event.key != Key.Escape -> false
                    state.selection != null -> {
                        state.cancelSelecting()
                        true
                    }
                    state.focusedId != null -> {
                        state.clearFocus()
                        true
                    }
                    else -> false
                }
            },
    ) {
        if (maxWidth >= WideLayoutMinWidth) {
            WideOffline(state, graph, dialogs, snackbar, mapFocus, actions)
        } else {
            CompactOffline(state, graph, dialogs, snackbar, mapFocus, actions, screenHeight = maxHeight)
        }
    }

    OfflineDialogHost(state, graph.offline, dialogs)
}

@Composable
private fun OfflineMap(state: OfflineScreenState, graph: AppGraph, focusRequester: FocusRequester, modifier: Modifier = Modifier) {
    val myLocation = graph.myLocation
    val locationMark by remember(myLocation) {
        derivedStateOf {
            myLocation.location?.takeIf { myLocation.enabled }
                ?.let { LocationMark(it.lat, it.lon, it.accuracyMeters, myLocation.stale, myLocation.heading) }
        }
    }
    MapView(
        camera = state.camera,
        source = state.baseMap,
        tiles = graph.tiles,
        modifier = modifier,
        locationMark = { locationMark },
        textSize = graph.settings.mapTextSize,
        focusRequester = focusRequester,
        dragHandler = state.selection,
        onMapClick = { location ->
            if (state.search.expanded) state.search.expanded = false else state.onMapClick(location)
        },
    )
}

@Composable
private fun ImageryNotice(state: OfflineScreenState, graph: AppGraph) {
    val problems = graph.tiles.problemsIn(state.baseMap)
    if (problems.isEmpty()) return
    val keptHere by rememberBaseMapsKeptHere(state.camera, graph.offline)
    TileProblemChip(state.baseMap, problems, keptHere = state.baseMap.id in keptHere, online = graph.platform.isOnline)
}

@Composable
private fun OfflineAreas(state: OfflineScreenState, graph: AppGraph) {
    OfflineMapOverlay(
        camera = state.camera,
        kept = state.regions,
        focusedId = state.focusedId,
        selection = state.selection,
        imperial = graph.settings.imperialUnits,
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
private fun OfflineSearchBar(
    state: OfflineScreenState,
    mapFocus: FocusRequester,
    maxResultsHeight: Dp,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    MapSearchBar(
        search = state.search,
        mapFocus = mapFocus,
        onPlace = state::showPlace,
        onCoordinate = state::showCoordinate,
        onPoint = {},
        modifier = modifier,
        onBack = onBack,
        backLabel = "Back",
        maxResultsHeight = maxResultsHeight,
    )
}

@Composable
private fun OfflinePanel(
    state: OfflineScreenState,
    graph: AppGraph,
    dialogs: OfflineDialogs,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    listPadding: PaddingValues = PaddingValues(0.dp),
) {
    val choosing = state.selection
    val askAboutNotifications = rememberNotificationPermissionRequest()
    if (choosing != null) {
        OfflineSelectionPanel(
            selection = choosing,
            offline = graph.offline,
            estimator = graph.offlineEstimator,
            imperial = graph.settings.imperialUnits,
            onToggleSource = state::toggleSource,
            onRename = { dialogs.naming = true },
            onCancel = state::cancelSelecting,
            onDownload = { if (state.download() != null) askAboutNotifications() },
            modifier = modifier,
        )
    } else {
        OfflineDownloadsPanel(
            state = state,
            offline = graph.offline,
            onDownloadArea = state::startSelecting,
            onRename = { dialogs.renaming = it },
            onDelete = { dialogs.deleting = it },
            modifier = modifier,
            onBack = onBack,
            contentPadding = listPadding,
        )
    }
}

// --------phone layout------------

@Composable
private fun CompactOffline(
    state: OfflineScreenState,
    graph: AppGraph,
    dialogs: OfflineDialogs,
    snackbar: SnackbarHostState,
    mapFocus: FocusRequester,
    actions: OfflineActions,
    screenHeight: Dp,
) {
    val density = LocalDensity.current
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    var panelHeight by remember { mutableIntStateOf(0) }
    val panelHeightDp = with(density) { panelHeight.toDp() }
    val topInset = statusBar + Edge + SearchBarHeight + Edge
    SideEffect {
        state.camera.padding = with(density) { MapPadding(top = topInset.toPx(), bottom = panelHeight.toFloat()) }
    }

    val choosing = state.selection
    if (choosing != null) {
        LaunchedEffect(choosing, panelHeight) {
            withFrameNanos { }
            choosing.centerCircleIfUntouched()
        }
    }

    Box(Modifier.fillMaxSize()) {
        OfflineMap(state, graph, mapFocus, Modifier.fillMaxSize())
        OfflineAreas(state, graph)
        StatusBarScrim(Modifier.align(Alignment.TopCenter))

        var noticesHeight by remember { mutableIntStateOf(0) }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(Edge)
                .zIndex(2f),
        ) {
            OfflineSearchBar(state, mapFocus, maxResultsHeight = screenHeight * 0.5f, onBack = actions.onBack)
            if (!state.search.expanded) {
                Box(Modifier.onSizeChanged { noticesHeight = it.height }) { ImageryNotice(state, graph) }
            }
        }

        if (!state.search.expanded && graph.myLocation.enabled) {
            val notices = if (noticesHeight > 0) with(density) { noticesHeight.toDp() } + 8.dp else 0.dp
            MapButton(
                AppIcons.MyLocation,
                "Go to my location",
                onClick = actions.onGoToMyLocation,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End))
                    .padding(top = Edge + SearchBarHeight + Edge + notices, end = Edge),
            )
        }

        Column(
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))
                .padding(start = Edge, end = Edge, bottom = panelHeightDp + 4.dp),
        ) {
            ScaleBar(
                camera = state.camera,
                imperial = graph.settings.imperialUnits,
                onToggleUnits = { graph.settings.updateImperialUnits(!graph.settings.imperialUnits) },
                modifier = Modifier.padding(start = 4.dp),
            )
            MapSourceLabel(state.baseMap, state.camera, graph.creditsShown)
        }

        Surface(
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shadowElevation = 12.dp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .onSizeChanged { panelHeight = it.height },
        ) {
            OfflinePanel(
                state = state,
                graph = graph,
                dialogs = dialogs,
                modifier = Modifier
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                    .padding(top = 12.dp)
                    .heightIn(max = screenHeight * (if (choosing != null) 0.56f else 0.5f)),
            )
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = panelHeightDp + 4.dp),
        )
    }
}

// -------wide layout-----------------------------

@Composable
private fun WideOffline(
    state: OfflineScreenState,
    graph: AppGraph,
    dialogs: OfflineDialogs,
    snackbar: SnackbarHostState,
    mapFocus: FocusRequester,
    actions: OfflineActions,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    val panelSpace = insets.calculateLeftPadding(layoutDirection) + Edge + PanelWidth + Edge
    val topInset = insets.calculateTopPadding() + Edge + SearchBarHeight + Edge
    SideEffect {
        state.camera.padding = with(density) { MapPadding(left = panelSpace.toPx(), top = topInset.toPx()) }
    }

    Box(Modifier.fillMaxSize()) {
        OfflineMap(state, graph, mapFocus, Modifier.fillMaxSize())
        OfflineAreas(state, graph)
        StatusBarScrim(Modifier.align(Alignment.TopCenter))

        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shadowElevation = 6.dp,
            modifier = Modifier
                .align(Alignment.TopStart)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(Edge)
                .width(PanelWidth)
                .fillMaxHeight(),
        ) {
            OfflinePanel(
                state = state,
                graph = graph,
                dialogs = dialogs,
                modifier = Modifier.padding(top = 4.dp),
                onBack = actions.onBack,
                listPadding = PaddingValues(bottom = 8.dp),
            )
        }

        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = panelSpace, top = topInset, end = Edge),
        ) {
            ImageryNotice(state, graph)
        }
        OfflineSearchBar(
            state = state,
            mapFocus = mapFocus,
            maxResultsHeight = 420.dp,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = panelSpace, top = insets.calculateTopPadding() + Edge, end = Edge)
                .widthIn(max = 440.dp)
                .zIndex(2f),
        )

        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = panelSpace, end = 76.dp, bottom = insets.calculateBottomPadding() + 6.dp),
        ) {
            ScaleBar(
                camera = state.camera,
                imperial = graph.settings.imperialUnits,
                onToggleUnits = { graph.settings.updateImperialUnits(!graph.settings.imperialUnits) },
            )
            MapSourceLabel(state.baseMap, state.camera, graph.creditsShown, Modifier.weight(1f, fill = false))
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End + WindowInsetsSides.Bottom))
                .padding(end = 16.dp, bottom = 20.dp),
        ) {
            if (graph.myLocation.enabled) {
                MapButton(AppIcons.MyLocation, "Go to my location", onClick = actions.onGoToMyLocation)
            }
            ZoomControls(
                onZoomIn = { state.camera.animateZoomStep(scope, +1) },
                onZoomOut = { state.camera.animateZoomStep(scope, -1) },
            )
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(start = panelSpace, bottom = insets.calculateBottomPadding() + 16.dp)
                .widthIn(max = 480.dp),
        )
    }
}

// -------dialogs---------------

@Composable
private fun OfflineDialogHost(state: OfflineScreenState, offline: OfflineMaps, dialogs: OfflineDialogs) {
    val choosing = state.selection
    if (dialogs.naming) {
        if (choosing == null) {
            dialogs.naming = false
        } else {
            NameDialog(
                title = "Name of the download",
                initialName = choosing.name,
                confirmLabel = "OK",
                maxNameLength = OfflineMaps.MAX_NAME_LENGTH,
                onConfirm = { name, _ ->
                    choosing.rename(name)
                    dialogs.naming = false
                },
                onDismiss = { dialogs.naming = false },
            )
        }
    }
    dialogs.renaming?.let { id ->
        val region = state.regions.firstOrNull { it.id == id }
        if (region == null) {
            dialogs.renaming = null
        } else {
            NameDialog(
                title = "Name of the download",
                initialName = region.name,
                confirmLabel = "Save",
                maxNameLength = OfflineMaps.MAX_NAME_LENGTH,
                onConfirm = { name, _ ->
                    offline.rename(id, name)
                    dialogs.renaming = null
                },
                onDismiss = { dialogs.renaming = null },
            )
        }
    }
    dialogs.deleting?.let { id ->
        val region = state.regions.firstOrNull { it.id == id }
        if (region == null) {
            dialogs.deleting = null
        } else {
            ConfirmDialog(
                title = "Delete this download?",
                text = "“${region.name}” will be removed from this device" +
                    (if (region.bytes > 0) ", which frees up to ${formatBytes(region.bytes)}" else "") +
                    ". Your online maps are not changed; the area can be redownloaded.",
                confirmLabel = "Delete",
                destructive = true,
                onConfirm = {
                    offline.delete(id)
                    dialogs.deleting = null
                },
                onDismiss = { dialogs.deleting = null },
            )
        }
    }
}
