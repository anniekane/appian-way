package com.annie.appianway.ui.editor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetScaffoldState
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.annie.appianway.AppGraph
import com.annie.appianway.map.BaseMapTrouble
import com.annie.appianway.map.LocationMark
import com.annie.appianway.map.MapPadding
import com.annie.appianway.map.MapView
import com.annie.appianway.map.TileProblem
import com.annie.appianway.map.baseMapTrouble
import com.annie.appianway.map.markerHeightDp
import com.annie.appianway.mapsource.ImportedMapSources
import com.annie.appianway.mapsource.MapSource
import com.annie.appianway.mapsource.MapSourceImport
import com.annie.appianway.model.MapDocument
import com.annie.appianway.model.MarkerPalette
import com.annie.appianway.platform.SavedFile
import com.annie.appianway.platform.rememberTextFilePicker
import com.annie.appianway.platform.rememberTextFileSaver
import com.annie.appianway.sync.MapMerge
import com.annie.appianway.ui.common.BackHandler
import com.annie.appianway.ui.common.ConfirmDialog
import com.annie.appianway.ui.common.NameDialog
import com.annie.appianway.ui.common.SettingsDialog
import com.annie.appianway.ui.icons.AppIcons
import com.annie.appianway.ui.offline.OfflineStart
import com.annie.appianway.ui.offline.OfflineUi
import com.annie.appianway.ui.sync.MapSyncDialog
import com.annie.appianway.ui.sync.ServerUi
import com.annie.appianway.ui.sync.SyncStatusLine
import com.annie.appianway.ui.sync.said
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json

private val WideLayoutMinWidth = 720.dp
private val DockedEditorMinWidth = 1100.dp
private val PanelWidth = 360.dp
private val Edge = 12.dp
private val SearchBarHeight = 52.dp
private val SheetHandleHeight = 24.dp
private val SheetHeaderHeight = 60.dp
private val InfoWindowWidth = 340.dp

// opens map for viewing and editing
@Composable
fun EditorScreen(mapId: String, graph: AppGraph, offlineUi: OfflineUi, serverUi: ServerUi, onExit: () -> Unit) {
    var document by remember(mapId) { mutableStateOf<MapDocument?>(null) }
    LaunchedEffect(mapId) {
        val loaded = graph.repository.open(mapId)
        if (loaded == null) onExit() else document = loaded
    }
    val loaded = document
    if (loaded == null) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
    } else {
        key(loaded.id) { Editor(loaded, graph, offlineUi, serverUi, onExit) }
    }
}

private val PointDraftSaver = Saver<PointDraft?, String>(
    save = { draft -> draft?.let { Json.encodeToString(PointDraft.serializer(), it) } },
    restore = { kept -> runCatching { Json.decodeFromString(PointDraft.serializer(), kept) }.getOrNull() },
)

private val LineDraftSaver = Saver<LineDraft?, String>(
    save = { draft -> draft?.let { Json.encodeToString(LineDraft.serializer(), it) } },
    restore = { kept -> runCatching { Json.decodeFromString(LineDraft.serializer(), kept) }.getOrNull() },
)

private class EditorActions(
    val onGoToMyLocation: () -> Unit,
    val onExportMap: () -> Unit,
    val onOfflineBaseMaps: (() -> Unit)?,
    val onSyncAndSharing: (() -> Unit)?,
    val onSyncNow: (() -> Unit)?,
    val canSyncNow: Boolean,
)

private const val BASE_MAP_TROUBLE_PATIENCE_MILLIS = 6_000L

private val AddPointButtonRoom = 168.dp

// how long the map is given to come to rest with a line in view before its info window is seen to
private const val REVEAL_PATIENCE_MILLIS = 2_500L
private val MapButtonsRoom = 76.dp
private val SearchFieldMaxWidth = 440.dp
private val ToolbarHeight = 48.dp
private val KeyButtonHeight = 44.dp
private val KeyButtonRoom = 160.dp

private class MapKeyState(val open: Boolean, val onToggle: () -> Unit)

private class EditorDialogs {
    var editingDetails by mutableStateOf(false)
    var renamingLayer by mutableStateOf<String?>(null)
    var deletingLayer by mutableStateOf<String?>(null)
    var routingToLine by mutableStateOf<String?>(null) // the line whose points are offered to route to
    var showingSettings by mutableStateOf(false)
    var syncing by mutableStateOf(false)
    var importing by mutableStateOf<MapSourceImport?>(null)
    var renamingBaseMap by mutableStateOf<String?>(null)
    var removingBaseMap by mutableStateOf<String?>(null)
    var baseMapTrouble by mutableStateOf<BaseMapTrouble?>(null)
}

@Composable
private fun Editor(initial: MapDocument, graph: AppGraph, offlineUi: OfflineUi, serverUi: ServerUi, onExit: () -> Unit) {
    val scope = rememberCoroutineScope()
    val sync = graph.sync
    var keptDraft by rememberSaveable(stateSaver = PointDraftSaver) { mutableStateOf<PointDraft?>(null) }
    var keptLineDraft by rememberSaveable(stateSaver = LineDraftSaver) { mutableStateOf<LineDraft?>(null) }
    var keptLineFormOpen by rememberSaveable { mutableStateOf(true) }
    val editor = remember {
        EditorState(
            initial, graph.repository, graph.places, graph::mapSource, scope,
            online = { !graph.offlineMode },
            canEdit = { sync.canEdit(initial.id) },
            restoredDraft = keptDraft,
            restoredLineDraft = keptLineDraft,
            restoredLineFormOpen = keptLineFormOpen,
        )
    }
    LaunchedEffect(editor) { snapshotFlow { editor.draft }.collect { keptDraft = it } }
    LaunchedEffect(editor) { snapshotFlow { editor.lineDraft }.collect { keptLineDraft = it } }
    LaunchedEffect(editor) { snapshotFlow { editor.lineFormOpen }.collect { keptLineFormOpen = it } }
    val dialogs = remember { EditorDialogs() }
    var keyOpen by rememberSaveable { mutableStateOf(false) }
    val mapKey = MapKeyState(open = keyOpen, onToggle = { keyOpen = !keyOpen })
    val snackbar = remember { SnackbarHostState() }
    val density = LocalDensity.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current

    DisposableEffect(editor) { onDispose { editor.close() } }
    SideEffect { editor.fitMarginPx = with(density) { 64.dp.toPx() } }

    fun notify(text: String, actionLabel: String? = null, action: (() -> Unit)? = null) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(text, actionLabel, duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) action?.invoke()
        }
    }

    LaunchedEffect(editor) {
        editor.messages.collectLatest { message ->
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(message.text, message.actionLabel, duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) message.action?.invoke()
        }
    }

    LaunchedEffect(editor) {
        sync.incoming
            .onSubscription {
                val stored = graph.repository.cached(initial.id)
                if (stored != null && !MapMerge.sameContent(stored, editor.document)) {
                    editor.applyRemote(stored) { earlier -> MapMerge.merge(initial, earlier, stored) }
                }
            }
            .collect { change -> if (change.mapId == initial.id) editor.applyRemote(change.document, change.rebase) }
    }

    LaunchedEffect(editor) {
        if (initial.camera == null && (initial.pointCount > 0 || initial.lineCount > 0)) {
            snapshotFlow { editor.camera.hasViewport }.first { it }
            withFrameNanos { }
            editor.zoomToFit(animate = false)
        }
    }

    val myLocation = graph.myLocation
    if (myLocation.available) {
        val lifecycleOwner = LocalLifecycleOwner.current
        LaunchedEffect(myLocation, lifecycleOwner) {
            lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) { myLocation.track() }
        }
    }
    val goToMyLocation = {
        val position = myLocation.location
        when {
            position != null -> editor.showMyLocation(position.lat, position.lon, position.accuracyMeters)
            !myLocation.deviceLocationOn -> notify("Location is turned off on this device")
            else -> notify("Still finding your position…")
        }
    }

    val saveMapFile = rememberTextFileSaver { result ->
        when (result) {
            is SavedFile.Saved -> notify("Exported as “${result.name}”")
            is SavedFile.Failed -> notify("Couldn't export the map. ${result.reason}")
        }
    }
    val openOfflineBaseMaps: (() -> Unit)? = if (graph.offline.available) {
        {
            editor.search.expanded = false
            offlineUi.open(OfflineStart(camera = editor.camera.position, sourceId = editor.baseMap.id))
        }
    } else {
        null
    }
    val screenActions = EditorActions(
        onGoToMyLocation = goToMyLocation,
        onExportMap = {
            scope.launch { graph.repository.exportFile(editor.document.id)?.let { saveMapFile(it.fileName, it.text) } }
        },
        onOfflineBaseMaps = openOfflineBaseMaps,
        onSyncAndSharing = if (sync.offered) ({ dialogs.syncing = true }) else null,
        onSyncNow = if (initial.id in sync.links) ({ scope.launch { notify(said(sync.syncNow(initial.id))) } }) else null,
        canSyncNow = !graph.offlineMode && !sync.isBusy(initial.id),
    )

    val saveError by graph.repository.saveError.collectAsState()
    LaunchedEffect(saveError) { saveError?.let { notify("Couldn't save your changes: $it") } }
    val baseMapSaveError = graph.baseMaps.saveError
    LaunchedEffect(baseMapSaveError) { baseMapSaveError?.let { notify("Couldn't save your base maps: $it") } }
    val loneBaseMap = editor.baseMap.takeIf { graph.mapSources.size == 1 }
    val itsTrouble = loneBaseMap
        ?.let { baseMapTrouble(it, graph.tiles.problemsIn(it), graph.platform.isOnline) }
        ?.takeIf { it != BaseMapTrouble.Unreachable }
    LaunchedEffect(loneBaseMap?.id, itsTrouble) {
        if (loneBaseMap == null || itsTrouble == null || loneBaseMap.id in graph.baseMapTroubleSetAside) return@LaunchedEffect
        delay(BASE_MAP_TROUBLE_PATIENCE_MILLIS)
        dialogs.baseMapTrouble = itsTrouble
    }

    val chooseMapSourceFile = rememberTextFilePicker { file ->
        dialogs.importing = graph.importedSources.examine(file, existing = graph.mapSources)
    }
    val baseMapActions = remember(dialogs, chooseMapSourceFile, openOfflineBaseMaps) {
        BaseMapActions(
            onImport = chooseMapSourceFile,
            onRename = { dialogs.renamingBaseMap = it },
            onRemove = { dialogs.removingBaseMap = it },
            onOffline = openOfflineBaseMaps,
        )
    }

    val infoActions = remember(editor) {
        PointInfoActions(
            onRoute = { lat, lon, name ->
                if (!graph.platform.openRoute(lat, lon, name)) notify("Couldn't open ${graph.platform.routeAppName}")
            },
            // a line has many points: which of them the route leads to is asked before the maps app is opened
            onRouteToLine = { line -> dialogs.routingToLine = line.id },
            onCopyCoordinates = { text ->
                clipboard.setText(AnnotatedString(text))
                notify("Coordinates copied")
            },
            onClose = editor::clearSelection,
        )
    }

    BackHandler {
        when {
            // a place that was looked up for the line that is being drawn is put away first, then the line itself
            editor.lineDraft != null -> if (editor.selection != null) editor.clearSelection() else editor.leaveLineDraft()
            editor.tool != Tool.Browse -> editor.cancelTool()
            editor.selection != null -> editor.clearSelection()
            else -> onExit()
        }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || event.key != Key.Escape) return@onKeyEvent false
                when {
                    editor.discardAsked -> editor.keepDraft()
                    editor.draft != null -> editor.leaveDraft()
                    editor.lineDraft != null -> if (editor.selection != null) editor.clearSelection() else editor.leaveLineDraft()
                    editor.tool != Tool.Browse -> editor.cancelTool()
                    editor.selection != null -> editor.clearSelection()
                    else -> return@onKeyEvent false
                }
                true
            },
    ) {
        val wide = maxWidth >= WideLayoutMinWidth
        val placement = when {
            !wide -> PointEditorPlacement.FullScreen
            maxWidth >= DockedEditorMinWidth -> PointEditorPlacement.Docked
            else -> PointEditorPlacement.Dialog
        }
        if (wide) {
            WideEditor(
                editor, graph, dialogs, snackbar, infoActions, baseMapActions, screenActions, mapKey, onExit,
                editorDocked = placement == PointEditorPlacement.Docked,
                screenWidth = maxWidth,
                screenHeight = maxHeight,
            )
        } else {
            CompactEditor(
                editor, graph, dialogs, snackbar, infoActions, baseMapActions, screenActions, mapKey, onExit,
                screenHeight = maxHeight,
            )
        }
        editor.draft?.let { draft ->
            Box(Modifier.fillMaxSize().zIndex(10f)) { PointEditor(editor, graph, draft, placement) }
        }
        // the form of a line is beside the map where there is room for both. elsewhere the two take turns
        val lineFormUp = editor.lineDraft != null && (placement == PointEditorPlacement.Docked || editor.lineFormOpen)
        editor.lineDraft?.let { draft ->
            if (lineFormUp) Box(Modifier.fillMaxSize().zIndex(10f)) { LineEditor(editor, graph, draft, placement) }
            if (editor.discardAsked) {
                val focusManager = LocalFocusManager.current
                LaunchedEffect(Unit) { focusManager.clearFocus() }
                ConfirmDialog(
                    title = if (draft.lineId == null) "Discard line?" else "Discard changes?",
                    text = if (draft.lineId == null) "The line has not been saved." else "The changes to the line have not been saved.",
                    confirmLabel = "Discard",
                    destructive = true,
                    onConfirm = editor::cancelLineDraft,
                    onDismiss = editor::keepDraft,
                )
            }
        }
        val drawnOnMap = editor.lineDraft != null && (placement == PointEditorPlacement.Docked || !editor.lineFormOpen)
        LaunchedEffect(drawnOnMap, editor.lineDraft?.lineId) {
            if (!drawnOnMap) return@LaunchedEffect
            repeat(2) { withFrameNanos { } }
            editor.bringLineDraftIntoView()
        }
    }

    EditorDialogHost(editor, graph, dialogs, serverUi, onRoute = infoActions.onRoute)
    BaseMapDialogHost(editor, graph, dialogs, onChooseFile = chooseMapSourceFile, notify = ::notify)
}

// dialog for importing, renaming, removing base maps
@Composable
private fun BaseMapDialogHost(
    editor: EditorState,
    graph: AppGraph,
    dialogs: EditorDialogs,
    onChooseFile: () -> Unit,
    notify: (text: String, actionLabel: String?, action: (() -> Unit)?) -> Unit,
) {
    val imported = graph.importedSources
    when (val import = dialogs.importing) {
        null -> Unit
        is MapSourceImport.Rejected -> ImportProblemDialog(
            problem = import,
            onChooseAnother = {
                dialogs.importing = null
                onChooseFile()
            },
            onDismiss = { dialogs.importing = null },
        )
        is MapSourceImport.Usable -> AddBaseMapDialog(
            candidate = import.candidate,
            view = editor.camera.position,
            graph = graph,
            onAdd = { label ->
                val source = imported.add(import.candidate, label)
                dialogs.importing = null
                editor.setBaseMap(source.id)
                notify("“${source.name}” added to your base maps", null, null)
            },
            onDismiss = { dialogs.importing = null },
        )
    }
    dialogs.renamingBaseMap?.let { sourceId ->
        val source = imported.sources.firstOrNull { it.id == sourceId }
        if (source == null) {
            dialogs.renamingBaseMap = null
        } else {
            NameDialog(
                title = "Base map label",
                initialName = source.name,
                nameLabel = "Label",
                confirmLabel = "Save",
                maxNameLength = ImportedMapSources.MAX_LABEL_LENGTH,
                onConfirm = { label, _ ->
                    imported.rename(sourceId, label)
                    dialogs.renamingBaseMap = null
                },
                onDismiss = { dialogs.renamingBaseMap = null },
            )
        }
    }
    dialogs.removingBaseMap?.let { sourceId ->
        val baseMaps = graph.baseMaps
        val source = baseMaps.find(sourceId)
        if (source == null) {
            dialogs.removingBaseMap = null
        } else {
            val maps by graph.repository.summaries.collectAsState()
            val inUse = maps.count { it.baseMapId == sourceId }
            val instead = graph.mapSources.firstOrNull { it.id != sourceId }?.name
            val consequence = when {
                instead == null ->
                    " It is your last base map: without one, your maps are shown over the picture of the world that comes " +
                        "with the app, which has no detail close up. You can import a base map again at any time."
                inUse == 0 -> ""
                inUse == 1 -> " One of your maps uses it and will be shown on “$instead” instead."
                else -> " $inUse of your maps use it and will be shown on “$instead” instead."
            }
            val comesBack = if (source.imported) "" else " It came with the app, so you can put it back whenever you like."
            ConfirmDialog(
                title = "Remove this base map?",
                text = "“${source.name}” will be removed from your base maps.$consequence$comesBack",
                confirmLabel = "Remove",
                destructive = true,
                onConfirm = {
                    dialogs.removingBaseMap = null
                    baseMaps.remove(sourceId)?.let { removed ->
                        notify("“${removed.label}” removed", "Undo") { baseMaps.restore(removed) }
                    }
                },
                onDismiss = { dialogs.removingBaseMap = null },
            )
        }
    }
    dialogs.baseMapTrouble?.let { trouble ->
        val source = editor.baseMap
        val removed = graph.baseMaps.removedBuiltIn
        fun answered() {
            dialogs.baseMapTrouble = null
            if (source.id !in graph.baseMapTroubleSetAside) graph.baseMapTroubleSetAside += source.id
        }
        BaseMapTroubleDialog(
            source = source,
            trouble = trouble,
            removedBuiltIn = removed,
            onImport = {
                answered()
                onChooseFile()
            },
            onPutBack = {
                answered()
                graph.baseMaps.putBackAll()
                removed.firstOrNull()?.let { editor.setBaseMap(it.id) }
            },
            onDismiss = ::answered,
        )
    }
}

@Composable
private fun EditorDialogHost(
    editor: EditorState,
    graph: AppGraph,
    dialogs: EditorDialogs,
    serverUi: ServerUi,
    onRoute: (lat: Double, lon: Double, name: String) -> Unit,
) {
    if (dialogs.syncing) {
        MapSyncDialog(graph, editor.document.id, editor.document.name, onOpenServer = serverUi::open, onDismiss = { dialogs.syncing = false })
    }
    if (dialogs.editingDetails && !editor.readOnly) {
        val opened = remember { editor.document }
        MapDetailsDialog(
            title = "Map details",
            confirmLabel = "Save",
            initialName = opened.name,
            initialDescription = opened.description,
            initialKey = opened.key,
            markersOnMap = remember { markerStylesOf(opened) },
            onConfirm = { name, description, key ->
                editor.updateDetails(name, description, key, opened)
                dialogs.editingDetails = false
            },
            onDismiss = { dialogs.editingDetails = false },
        )
    }
    dialogs.renamingLayer?.let { layerId ->
        val layer = editor.document.layer(layerId)
        if (layer == null) {
            dialogs.renamingLayer = null
        } else {
            NameDialog(
                title = "Layer name",
                initialName = layer.name,
                confirmLabel = "Save",
                onConfirm = { name, _ ->
                    editor.renameLayer(layerId, name)
                    dialogs.renamingLayer = null
                },
                onDismiss = { dialogs.renamingLayer = null },
            )
        }
    }
    dialogs.deletingLayer?.let { layerId ->
        val layer = editor.document.layer(layerId)
        if (layer == null) {
            dialogs.deletingLayer = null
        } else {
            val points = layer.points.size
            val lines = layer.lines.size
            val contents = listOfNotNull(
                "$points ${if (points == 1) "point" else "points"}".takeIf { points > 0 || lines == 0 },
                "$lines ${if (lines == 1) "line" else "lines"}".takeIf { lines > 0 },
            ).joinToString(" and ")
            ConfirmDialog(
                title = "Delete this layer?",
                text = "“${layer.name}” and its $contents will be removed from the map.",
                confirmLabel = "Delete",
                destructive = true,
                onConfirm = {
                    editor.deleteLayer(layerId)
                    dialogs.deletingLayer = null
                },
                onDismiss = { dialogs.deletingLayer = null },
            )
        }
    }
    dialogs.routingToLine?.let { lineId ->
        val line = editor.document.locateLine(lineId)?.line
        if (line == null) {
            dialogs.routingToLine = null
        } else {
            RoutePointDialog(
                line = line,
                routeAppName = graph.platform.routeAppName,
                onChoose = { point ->
                    dialogs.routingToLine = null
                    onRoute(point.lat, point.lon, routeLabel(line, point))
                },
                onDismiss = { dialogs.routingToLine = null },
            )
        }
    }
    if (dialogs.showingSettings) {
        SettingsDialog(
            settings = graph.settings,
            myLocation = graph.myLocation,
            offlineMode = graph.offlineMode.takeIf { graph.offline.available },
            onOfflineModeChange = graph::setOfflineMode,
            onDismiss = { dialogs.showingSettings = false },
        )
    }
}

@Composable
private fun layerPanelActions(
    editor: EditorState,
    dialogs: EditorDialogs,
    onPointChosen: (String) -> Unit,
    onLineChosen: (String) -> Unit,
) = LayerPanelActions(
    onAddLayer = { dialogs.renamingLayer = editor.addLayer() },
    onRenameLayer = { dialogs.renamingLayer = it },
    onDeleteLayer = { layerId ->
        val layer = editor.document.layer(layerId)
        if (layer == null || (layer.points.isEmpty() && layer.lines.isEmpty())) editor.deleteLayer(layerId) else dialogs.deletingLayer = layerId
    },
    onPointChosen = onPointChosen,
    onLineChosen = onLineChosen,
)

@Composable
private fun EditorMap(
    editor: EditorState,
    graph: AppGraph,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
    onTapped: () -> Unit = {},
) {
    fun closeSearch(): Boolean {
        if (!editor.search.expanded) return false
        editor.search.expanded = false
        return true
    }
    val myLocation = graph.myLocation
    val locationMark by remember(myLocation) {
        derivedStateOf {
            myLocation.location?.takeIf { myLocation.enabled }
                ?.let { LocationMark(it.lat, it.lon, it.accuracyMeters, myLocation.stale, myLocation.heading) }
        }
    }
    val density = LocalDensity.current
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val linePointDrag = remember(editor, density, touchSlop) { LinePointDrag(editor, density, touchSlop) }
    val drawing = editor.lineDraft != null
    MapView(
        camera = editor.camera,
        source = editor.baseMap,
        tiles = graph.tiles,
        modifier = modifier,
        markers = editor.markers,
        selectedMarkerId = editor.selectedMarkerId,
        lines = editor.lines,
        selectedLineId = editor.selectedLineId,
        locationMark = { locationMark },
        textSize = graph.settings.mapTextSize,
        placing = editor.tool != Tool.Browse || editor.editing,
        // a line that is being drawn can be taken through a marker by tapping it
        placingOnMarkers = drawing,
        focusRequester = focusRequester,
        dragHandler = if (drawing) linePointDrag else null,
        onMarkerClick = { id ->
            onTapped()
            closeSearch()
            editor.onMarkerClick(id)
        },
        onLineClick = { id, at ->
            onTapped()
            closeSearch()
            editor.onLineClick(id, at)
        },
        onMapClick = { location ->
            onTapped()
            if (editor.draft != null) {
                editor.updateDraft { it.copy(lat = location.lat, lon = location.lon) }
            } else {
                val closed = closeSearch()
                if (!closed || editor.tool != Tool.Browse) editor.onMapClick(location)
            }
        },
        onMapLongClick = { location ->
            if (editor.draft == null) {
                closeSearch()
                editor.onMapLongClick(location)
            }
        },
    )
}

@Composable
internal fun StatusBarScrim(modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .windowInsetsTopHeight(WindowInsets.statusBars)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)),
    )
}

@Composable
private fun OverflowMenu(editor: EditorState, dialogs: EditorDialogs, actions: EditorActions) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(AppIcons.MoreVert, contentDescription = "More options") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            MenuItem("Undo", AppIcons.Undo, enabled = editor.canUndo) { open = false; editor.undo() }
            MenuItem("Redo", AppIcons.Redo, enabled = editor.canRedo) { open = false; editor.redo() }
            HorizontalDivider()
            MenuItem(
                if (editor.document.lineCount > 0) "Show all points and lines" else "Show all points",
                AppIcons.ZoomOutMap,
                enabled = editor.hasVisiblePoints,
            ) { open = false; editor.zoomToFit() }
            if (!editor.readOnly) MenuItem("Add line", AppIcons.Polyline, enabled = !editor.editing) { open = false; editor.startLine() }
            MenuItem("Map details", AppIcons.Edit, enabled = !editor.readOnly) { open = false; dialogs.editingDetails = true }
            MenuItem("Export map", AppIcons.Upload) { open = false; actions.onExportMap() }
            actions.onSyncAndSharing?.let { openSync ->
                HorizontalDivider()
                actions.onSyncNow?.let { syncNow -> MenuItem("Sync now", AppIcons.Sync, enabled = actions.canSyncNow) { open = false; syncNow() } }
                MenuItem("Sync & sharing", AppIcons.CloudSync) { open = false; openSync() }
            }
            actions.onOfflineBaseMaps?.let { openOffline ->
                HorizontalDivider()
                MenuItem("Offline base maps", AppIcons.OfflinePin) { open = false; openOffline() }
                HorizontalDivider()
            }
            MenuItem("Settings", AppIcons.Settings) { open = false; dialogs.showingSettings = true }
        }
    }
}

//when imagery is not arriving
@Composable
private fun ImageryNotices(editor: EditorState, graph: AppGraph, onImportBaseMap: () -> Unit) {
    val problems = graph.tiles.problemsIn(editor.baseMap)
    if (problems.isEmpty()) return
    val keptHere by rememberBaseMapsKeptHere(editor.camera, graph.offline)
    val current = editor.baseMap
    val online = graph.platform.isOnline
    TileProblemChip(current, problems, keptHere = current.id in keptHere, online = online)
    if (current.id !in keptHere && problems.any { it.problem == TileProblem.Unreachable || it.problem == TileProblem.Offline }) {
        graph.mapSources.firstOrNull { it.id in keptHere }?.let { OfflineBaseMapOffer(it, onUse = { editor.setBaseMap(it.id) }) }
    }
    if (graph.mapSources.size == 1 && baseMapTrouble(current, problems, online) != null) {
        ImportBaseMapOffer(onImport = onImportBaseMap)
    }
}

@Composable
private fun ImportBaseMapOffer(onImport: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onImport,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shadowElevation = 3.dp,
        modifier = modifier,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Import another base map", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun OfflineBaseMapOffer(source: MapSource, onUse: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onUse,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shadowElevation = 3.dp,
        modifier = modifier,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            Icon(AppIcons.OfflinePin, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                "“${source.name}” is downloaded here",
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.width(12.dp))
            Text("Use it", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun SavedStatus(graph: AppGraph, mapId: String, modifier: Modifier = Modifier) {
    val saveError by graph.repository.saveError.collectAsState()
    Column(modifier) {
        Text(
            if (saveError == null) "All changes saved on this device" else "Changes are not being saved",
            style = MaterialTheme.typography.labelSmall,
            color = if (saveError == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
        )
        SyncStatusLine(graph.sync, mapId, Modifier.padding(top = 3.dp), withSharing = true, style = MaterialTheme.typography.labelSmall)
    }
}

// --------phone layout-----------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CompactEditor(
    editor: EditorState,
    graph: AppGraph,
    dialogs: EditorDialogs,
    snackbar: SnackbarHostState,
    infoActions: PointInfoActions,
    baseMapActions: BaseMapActions,
    screenActions: EditorActions,
    mapKey: MapKeyState,
    onExit: () -> Unit,
    screenHeight: Dp,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val sheetState = rememberBottomSheetState(SheetValue.PartiallyExpanded, setOf(SheetValue.PartiallyExpanded, SheetValue.Expanded))
    val scaffoldState = rememberBottomSheetScaffoldState(bottomSheetState = sheetState)
    val navigationBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    val selection = editor.selection
    val sheetVisible = selection == null && editor.tool == Tool.Browse && editor.lineDraft == null
    val peekHeight by animateDpAsState(if (sheetVisible) SheetHandleHeight + SheetHeaderHeight + navigationBar else 0.dp)
    var infoCardHeight by remember { mutableIntStateOf(0) }
    val infoCardHeightDp = with(density) { infoCardHeight.toDp() }
    val bottomOccupied = if (selection != null) infoCardHeightDp + Edge + navigationBar else peekHeight

    LaunchedEffect(sheetVisible) {
        if (!sheetVisible && sheetState.currentValue == SheetValue.Expanded) sheetState.partialExpand()
    }
    BackHandler(enabled = sheetState.targetValue == SheetValue.Expanded) { scope.launch { sheetState.partialExpand() } }

    val topInset = statusBar + Edge + SearchBarHeight + Edge
    SideEffect {
        editor.camera.padding = with(density) { MapPadding(top = topInset.toPx(), bottom = bottomOccupied.toPx()) }
    }

    LaunchedEffect(selection) {
        if (selection == null) return@LaunchedEffect
        repeat(3) { withFrameNanos { } } 
        val camera = editor.camera
        if (!camera.hasViewport) return@LaunchedEffect
        // a line picked from the list is shown whole, above the card that has come up for it by now
        if (selection is Selection.Line && selection.bringIntoView) {
            editor.revealLine(selection.lineId)
            return@LaunchedEffect
        }
        if (camera.isMoving) return@LaunchedEffect
        val (lat, lon) = selection.location(editor) ?: return@LaunchedEffect
        val position = camera.latLonToScreen(lat, lon)
        val margin = with(density) { 40.dp.toPx() }
        val padding = camera.padding
        val visible = position.x in margin..(camera.viewportWidth - margin) &&
            position.y in (padding.top + margin)..(camera.viewportHeight - padding.bottom - margin / 2)
        if (!visible) camera.flyTo(scope, lat, lon)
    }

    val actions = layerPanelActions(
        editor,
        dialogs,
        onPointChosen = { pointId ->
            scope.launch { sheetState.partialExpand() }
            editor.selectPoint(pointId, reveal = true)
        },
        onLineChosen = { lineId ->
            scope.launch { sheetState.partialExpand() }
            editor.selectLine(lineId, reveal = true)
        },
    )

    BottomSheetScaffold(
        scaffoldState = scaffoldState,
        sheetPeekHeight = peekHeight,
        sheetShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        sheetContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        sheetShadowElevation = 12.dp,
        sheetDragHandle = {
            Box(Modifier.fillMaxWidth().height(SheetHandleHeight), contentAlignment = Alignment.Center) {
                Box(Modifier.size(width = 36.dp, height = 4.dp).background(MaterialTheme.colorScheme.outlineVariant, CircleShape))
            }
        },
        containerColor = Color.Black,
        sheetContent = {
            val expanded = sheetState.targetValue == SheetValue.Expanded
            SheetHeader(
                editor = editor,
                onToggle = { scope.launch { if (expanded) sheetState.partialExpand() else sheetState.expand() } },
                onEdit = { dialogs.editingDetails = true },
            )
            val collapsedTopPx = with(density) { (screenHeight - peekHeight).toPx() }
            val fadeDistancePx = with(density) { 72.dp.toPx() }
            LayersList(
                editor = editor,
                graph = graph,
                actions = actions,
                baseMapActions = baseMapActions,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = screenHeight * 0.62f)
                    .graphicsLayer {
                        val top = runCatching { sheetState.requireOffset() }.getOrDefault(collapsedTopPx)
                        alpha = ((collapsedTopPx - top) / fadeDistancePx).coerceIn(0f, 1f)
                    },
                contentPadding = PaddingValues(bottom = navigationBar + 12.dp),
                header = { mapDescriptionItem(editor, graph) },
            )
        },
    ) {
        Box(Modifier.fillMaxSize()) {
            val mapFocus = remember { FocusRequester() }
            EditorMap(
                editor = editor,
                graph = graph,
                focusRequester = mapFocus,
                modifier = Modifier.fillMaxSize(),
                onTapped = { if (sheetState.targetValue == SheetValue.Expanded) scope.launch { sheetState.partialExpand() } },
            )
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
                val keyboard = with(density) { WindowInsets.ime.getBottom(this).toDp() }
                val topInset = with(density) { WindowInsets.safeDrawing.getTop(this).toDp() }
                val aboveKeyboard = screenHeight - keyboard - topInset - Edge - SearchBarHeight - Edge
                MapSearchBar(
                    editor = editor,
                    mapFocus = mapFocus,
                    onBack = onExit,
                    maxResultsHeight = minOf(screenHeight * 0.5f, aboveKeyboard).coerceAtLeast(96.dp),
                    trailing = { OverflowMenu(editor, dialogs, screenActions) },
                )
                if (!editor.search.expanded) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.onSizeChanged { noticesHeight = it.height },
                    ) {
                        ToolBanner(editor)
                        if (!editor.lineFormOpen) LineBanner(editor, Modifier.fillMaxWidth())
                        ImageryNotices(editor, graph, onImportBaseMap = baseMapActions.onImport)
                    }
                }
            }

            if (!editor.search.expanded) {
                val notices = if (noticesHeight > 0) with(density) { noticesHeight.toDp() } + 8.dp else 0.dp
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                        .padding(start = Edge, top = Edge + SearchBarHeight + Edge + notices, end = Edge),
                ) {
                    val entries = editor.document.key
                    if (entries.isNotEmpty()) {
                        MapKeyPanel(
                            entries = entries,
                            open = mapKey.open,
                            onToggle = mapKey.onToggle,
                            maxHeight = screenHeight * 0.4f,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        BaseMapButton(editor = editor, graph = graph, actions = baseMapActions)
                        if (graph.myLocation.enabled) {
                            MapButton(AppIcons.MyLocation, "Go to my location", onClick = screenActions.onGoToMyLocation)
                        }
                    }
                }
            }

            Column(
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))
                    .padding(start = Edge, end = AddPointButtonRoom, bottom = bottomOccupied + 4.dp),
            ) {
                ScaleBar(
                    camera = editor.camera,
                    imperial = graph.settings.imperialUnits,
                    onToggleUnits = { graph.settings.updateImperialUnits(!graph.settings.imperialUnits) },
                    modifier = Modifier.padding(start = 4.dp),
                )
                MapSourceLabel(editor.baseMap, editor.camera, graph.creditsShown)
            }

            AnimatedVisibility(
                visible = sheetVisible && !editor.readOnly,
                enter = fadeIn() + scaleIn(),
                exit = fadeOut() + scaleOut(),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End))
                    .padding(end = 16.dp, bottom = SheetHandleHeight + SheetHeaderHeight + navigationBar + 16.dp),
            ) {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ExtendedFloatingActionButton(
                        onClick = editor::startLine,
                        icon = { Icon(AppIcons.Polyline, contentDescription = null) },
                        text = { Text("Add line") },
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.primary,
                        elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 4.dp),
                    )
                    ExtendedFloatingActionButton(
                        onClick = editor::startPlacingPoint,
                        icon = { Icon(AppIcons.AddLocation, contentDescription = null) },
                        text = { Text("Add point") },
                    )
                }
            }

            val shown = remember { arrayOfNulls<Selection>(1) }
            if (selection != null) shown[0] = selection
            AnimatedVisibility(
                visible = selection != null,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                shown[0]?.let { current ->
                    PointInfoCard(
                        editor = editor,
                        selection = current,
                        routeAppName = graph.platform.routeAppName,
                        actions = infoActions,
                        imperial = graph.settings.imperialUnits,
                        modifier = Modifier
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                            .padding(Edge)
                            .fillMaxWidth()
                            .onSizeChanged { infoCardHeight = it.height },
                    )
                }
            }

            SnackbarHost(
                hostState = snackbar,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = bottomOccupied + 4.dp),
            )
        }
    }
}

@Composable
private fun SheetHeader(editor: EditorState, onToggle: () -> Unit, onEdit: () -> Unit) {
    val document = editor.document
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .height(SheetHeaderHeight)
            .clickable(onClickLabel = "Show or hide layers", onClick = onToggle)
            .padding(start = 20.dp, end = 8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                document.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                summaryLine(document),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        if (!editor.readOnly) IconButton(onClick = onEdit) { Icon(AppIcons.Edit, contentDescription = "Edit map details") }
    }
}

private fun summaryLine(document: MapDocument): String {
    val layers = document.layers.size
    return "$layers ${if (layers == 1) "layer" else "layers"} - ${contentsText(document.pointCount, document.lineCount)}"
}

private fun LazyListScope.mapDescriptionItem(editor: EditorState, graph: AppGraph) {
    item(key = "description") {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 4.dp)) {
            if (editor.document.description.isNotBlank()) {
                Text(
                    editor.document.description,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
            }
            SavedStatus(graph, editor.document.id)
        }
    }
}

@Composable
private fun BaseMapButton(editor: EditorState, graph: AppGraph, actions: BaseMapActions, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    val closingFirst = remember(actions) {
        BaseMapActions(
            onImport = { open = false; actions.onImport() },
            onRename = { open = false; actions.onRename(it) },
            onRemove = { open = false; actions.onRemove(it) },
            onOffline = actions.onOffline?.let { openOffline -> { open = false; openOffline() } },
        )
    }
    Box(modifier) {
        MapButton(AppIcons.Layers, "Base map", onClick = { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            BaseMapChooser(editor, graph, closingFirst, columns = 2, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
        }
    }
}

// ---------wide layout (browser)---------------

@Composable
private fun WideEditor(
    editor: EditorState,
    graph: AppGraph,
    dialogs: EditorDialogs,
    snackbar: SnackbarHostState,
    infoActions: PointInfoActions,
    baseMapActions: BaseMapActions,
    screenActions: EditorActions,
    mapKey: MapKeyState,
    onExit: () -> Unit,
    editorDocked: Boolean,
    screenWidth: Dp,
    screenHeight: Dp,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    val panelSpace = insets.calculateStartPadding(layoutDirection) + Edge + PanelWidth + Edge
    val topInset = insets.calculateTopPadding() + Edge + SearchBarHeight + Edge
    val editing = editor.draft != null
    // the form of a point or of a line, when it stands beside the map
    val editorSpace = if (editor.editing && editorDocked) Edge + DockedPointEditorWidth + Edge else 0.dp
    val selection = editor.selection.takeUnless { editing }
    var infoWindowSize by remember { mutableStateOf(IntSize.Zero) }

    SideEffect {
        editor.camera.padding = with(density) {
            if (layoutDirection == LayoutDirection.Rtl) {
                MapPadding(left = editorSpace.toPx(), top = topInset.toPx(), right = panelSpace.toPx())
            } else {
                MapPadding(left = panelSpace.toPx(), top = topInset.toPx(), right = editorSpace.toPx())
            }
        }
    }

    LaunchedEffect(editing, editorDocked) {
        if (!editing || !editorDocked) return@LaunchedEffect
        repeat(2) { withFrameNanos { } }
        val draft = editor.draft ?: return@LaunchedEffect
        val camera = editor.camera
        if (!camera.hasViewport) return@LaunchedEffect
        val pin = camera.latLonToScreen(draft.lat, draft.lon)
        val margin = with(density) { 48.dp.toPx() }
        val padding = camera.padding
        val clear = pin.x in (padding.left + margin)..(camera.viewportWidth - padding.right - margin) &&
            pin.y in (padding.top + margin)..(camera.viewportHeight - margin)
        if (!clear) camera.flyTo(scope, draft.lat, draft.lon)
    }

    LaunchedEffect(selection) {
        if (selection == null) return@LaunchedEffect
        repeat(3) { withFrameNanos { } }
        val camera = editor.camera
        if (!camera.hasViewport) return@LaunchedEffect
        if (selection is Selection.Line && selection.bringIntoView) {
            // a line picked from the list is shown whole; where that leaves its window is seen to once the map is at rest
            editor.revealLine(selection.lineId)
            withTimeoutOrNull(REVEAL_PATIENCE_MILLIS) { snapshotFlow { camera.isMoving }.first { !it } } ?: return@LaunchedEffect
        } else if (camera.isMoving) {
            return@LaunchedEffect
        }
        val (lat, lon) = selection.location(editor) ?: return@LaunchedEffect
        val marker = camera.latLonToScreen(lat, lon)
        val margin = with(density) { 16.dp.toPx() }
        val above = with(density) { selection.markerHeight(editor).dp.toPx() } + infoWindowSize.height + margin
        val halfWidth = infoWindowSize.width / 2f
        val padding = camera.padding
        val fits = marker.x - halfWidth >= padding.left + margin &&
            marker.x + halfWidth <= camera.viewportWidth - margin &&
            marker.y - above >= padding.top &&
            marker.y <= camera.viewportHeight - margin
        if (!fits) camera.flyTo(scope, lat, lon, screenOffset = Offset(0f, above / 2f))
    }

    val actions = layerPanelActions(
        editor,
        dialogs,
        onPointChosen = { pointId -> editor.selectPoint(pointId, reveal = true) },
        onLineChosen = { lineId -> editor.selectLine(lineId, reveal = true) },
    )
    val keyEntries = editor.document.key
    val mapWidth = screenWidth - panelSpace - Edge - editorSpace
    val keyBesideSearch = mapWidth >= SearchFieldMaxWidth + KeyButtonRoom
    val keyTop = when {
        keyBesideSearch -> insets.calculateTopPadding() + Edge + (SearchBarHeight - KeyButtonHeight) / 2
        editor.readOnly -> topInset
        else -> topInset + ToolbarHeight + 8.dp
    }
    val underSearchEnd = if (keyEntries.isNotEmpty() && !keyBesideSearch) Edge + KeyButtonRoom else Edge

    Box(Modifier.fillMaxSize()) {
        val mapFocus = remember { FocusRequester() }
        EditorMap(editor, graph, mapFocus, Modifier.fillMaxSize())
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
            Column {
                PanelHeader(editor, graph, dialogs, onExit, screenActions)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                LayersList(
                    editor = editor,
                    graph = graph,
                    actions = actions,
                    baseMapActions = baseMapActions,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 8.dp),
                )
            }
        }

        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = panelSpace, top = topInset, end = Edge + editorSpace),
        ) {
            if (!editor.readOnly) EditorToolbar(editor)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(end = underSearchEnd - Edge)) {
                ToolBanner(editor, Modifier.widthIn(max = 420.dp))
                if (!editorDocked && !editor.lineFormOpen) LineBanner(editor, Modifier.widthIn(max = 420.dp))
                ImageryNotices(editor, graph, onImportBaseMap = baseMapActions.onImport)
            }
        }
        if (keyEntries.isNotEmpty()) {
            MapKeyPanel(
                entries = keyEntries,
                open = mapKey.open,
                onToggle = mapKey.onToggle,
                maxHeight = screenHeight * 0.5f,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End))
                    .padding(top = keyTop, end = Edge + editorSpace),
            )
        }
        MapSearchBar(
            editor = editor,
            mapFocus = mapFocus,
            maxResultsHeight = 420.dp,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = panelSpace, top = insets.calculateTopPadding() + Edge, end = Edge + editorSpace)
                .widthIn(max = SearchFieldMaxWidth)
                .zIndex(2f),
        )

        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = panelSpace, end = MapButtonsRoom + editorSpace, bottom = insets.calculateBottomPadding() + 6.dp),
        ) {
            ScaleBar(
                camera = editor.camera,
                imperial = graph.settings.imperialUnits,
                onToggleUnits = { graph.settings.updateImperialUnits(!graph.settings.imperialUnits) },
            )
            MapSourceLabel(editor.baseMap, editor.camera, graph.creditsShown, Modifier.weight(1f, fill = false))
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End + WindowInsetsSides.Bottom))
                .padding(end = 16.dp + editorSpace, bottom = 20.dp),
        ) {
            if (graph.myLocation.enabled) {
                MapButton(AppIcons.MyLocation, "Go to my location", onClick = screenActions.onGoToMyLocation)
            }
            if (editor.hasVisiblePoints) {
                MapButton(
                    AppIcons.ZoomOutMap,
                    if (editor.document.lineCount > 0) "Show all points and lines" else "Show all points",
                    onClick = { editor.zoomToFit() },
                )
            }
            ZoomControls(
                onZoomIn = { editor.camera.animateZoomStep(scope, +1) },
                onZoomOut = { editor.camera.animateZoomStep(scope, -1) },
            )
        }

        val shown = remember { arrayOfNulls<Selection>(1) }
        if (selection != null) shown[0] = selection
        AnimatedVisibility(visible = selection != null, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(AbsoluteAlignment.TopLeft)) {
            shown[0]?.let { current ->
                val location = current.location(editor)
                if (location != null) {
                    val liftPx = with(density) { (current.markerHeight(editor) + 6f).dp.toPx() }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .absoluteOffset {
                                val marker = editor.camera.latLonToScreen(location.first, location.second)
                                IntOffset(
                                    x = (marker.x - infoWindowSize.width / 2f).roundToInt(),
                                    y = (marker.y - liftPx - infoWindowSize.height).roundToInt(),
                                )
                            }
                            .onSizeChanged { infoWindowSize = it }
                            .width(InfoWindowWidth),
                    ) {
                        PointInfoCard(
                            editor, current, graph.platform.routeAppName, infoActions, Modifier.fillMaxWidth(),
                            imperial = graph.settings.imperialUnits,
                        )
                        InfoWindowCaret()
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(start = panelSpace, end = editorSpace, bottom = insets.calculateBottomPadding() + 16.dp)
                .widthIn(max = 480.dp),
        )
    }
}

@Composable
private fun PanelHeader(editor: EditorState, graph: AppGraph, dialogs: EditorDialogs, onExit: () -> Unit, actions: EditorActions) {
    val document = editor.document
    Column(Modifier.padding(bottom = 10.dp)) {
        Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp)) {
            IconButton(
                onClick = {
                    when {
                        editor.draft != null -> editor.leaveDraft()
                        editor.lineDraft != null -> editor.leaveLineDraft()
                        else -> onExit()
                    }
                },
            ) {
                Icon(AppIcons.ArrowBack, contentDescription = "Back to your maps")
            }
            Column(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = !editor.readOnly, onClickLabel = "Edit map details") { dialogs.editingDetails = true }
                    .padding(horizontal = 6.dp, vertical = 8.dp),
            ) {
                Text(
                    document.name,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (document.description.isNotBlank()) {
                    Text(
                        document.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                } else if (!editor.readOnly) {
                    Text(
                        "Add a description",
                        style = MaterialTheme.typography.bodyMedium,
                        fontStyle = FontStyle.Italic,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
            OverflowMenu(editor, dialogs, actions)
        }
        SavedStatus(graph, document.id, Modifier.padding(start = 58.dp, end = 16.dp))
    }
}

@Composable
private fun InfoWindowCaret() {
    val color = MaterialTheme.colorScheme.surfaceContainerLow
    Canvas(Modifier.size(width = 20.dp, height = 9.dp)) {
        val path = Path().apply {
            moveTo(0f, 0f)
            lineTo(size.width, 0f)
            lineTo(size.width / 2f, size.height)
            close()
        }
        drawPath(path, color)
    }
}

// ---------------helpers-------------------------

private fun Selection.location(editor: EditorState): Pair<Double, Double>? = when (this) {
    is Selection.Place -> lat to lon
    is Selection.Point -> editor.document.locate(pointId)?.point?.let { it.lat to it.lon }
    is Selection.Line -> editor.lineAnchor(this)?.let { it.lat to it.lon }
}

// how far over the place it points to an info window is held, to clear what is drawn there
private fun Selection.markerHeight(editor: EditorState): Float = when (this) {
    is Selection.Line -> LINE_CLEARANCE_DP
    is Selection.Place -> markerHeightDp(MarkerPalette.DEFAULT_ICON, emphasized = true)
    is Selection.Point -> {
        val point = editor.document.locate(pointId)?.point
        markerHeightDp(point?.icon ?: MarkerPalette.DEFAULT_ICON, emphasized = true, label = point?.label.orEmpty())
    }
}

private const val LINE_CLEARANCE_DP = 6f
