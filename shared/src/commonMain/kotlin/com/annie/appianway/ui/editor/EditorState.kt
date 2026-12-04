package com.annie.appianway.ui.editor

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.annie.appianway.data.MapRepository
import com.annie.appianway.geo.CoordinateFormat
import com.annie.appianway.geo.GeoBounds
import com.annie.appianway.geo.LatLon
import com.annie.appianway.map.MapCameraState
import com.annie.appianway.map.MapMarker
import com.annie.appianway.map.MapPolyline
import com.annie.appianway.map.MarkerIcons
import com.annie.appianway.mapsource.MapSource
import com.annie.appianway.model.LinePoint
import com.annie.appianway.model.MapDocument
import com.annie.appianway.model.MapKeyEntry
import com.annie.appianway.model.MapLayer
import com.annie.appianway.model.MapLine
import com.annie.appianway.model.MapPoint
import com.annie.appianway.model.MarkerPalette
import com.annie.appianway.model.places
import com.annie.appianway.search.PlaceFinder
import com.annie.appianway.search.PlaceResult
import com.annie.appianway.sync.MapMerge
import com.annie.appianway.ui.common.goToCoordinate
import com.annie.appianway.ui.common.goToPlace
import com.annie.appianway.ui.common.goToPosition
import com.annie.appianway.util.currentTimeMillis
import com.annie.appianway.util.newId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

// info card
sealed interface Selection {
    data class Point(val pointId: String) : Selection

    data class Line(val lineId: String, val at: LatLon? = null, val bringIntoView: Boolean = false) : Selection

    data class Place(
        val name: String,
        val detail: String,
        val lat: Double,
        val lon: Double,
        val unnamed: Boolean = false,
    ) : Selection
}

sealed interface Tool {
    data object Browse : Tool

    data object PlacePoint : Tool

    data class MovePoint(val pointId: String) : Tool
}

@Serializable
data class PointDraft(
    val pointId: String?,
    val layerId: String,
    val name: String,
    val description: String,
    val lat: Double,
    val lon: Double,
    val color: Long,
    val icon: String,
    val label: String = "",
)

@Serializable
data class LineDraft(
    val lineId: String?,
    val layerId: String,
    val name: String,
    val description: String,
    val color: Long,
    val closed: Boolean = false,
    val points: List<LinePoint> = emptyList(),
)

class EditorMessage(val text: String, val actionLabel: String? = null, val action: (() -> Unit)? = null)

//state and behavior of one open map
@OptIn(FlowPreview::class)
@Stable
class EditorState(
    initial: MapDocument,
    private val repository: MapRepository,
    places: PlaceFinder,
    private val mapSource: (String) -> MapSource,
    private val scope: CoroutineScope,
    online: () -> Boolean = { true },
    private val canEdit: () -> Boolean = { true },
    restoredDraft: PointDraft? = null,
    restoredLineDraft: LineDraft? = null,
    restoredLineFormOpen: Boolean = true,
) {
    var document by mutableStateOf(initial)
        private set

    val readOnly: Boolean get() = !canEdit()

    val activeLayer: MapLayer?
        get() = document.layers.firstOrNull { it.id == document.activeLayerId } ?: document.layers.firstOrNull()

    var selection by mutableStateOf<Selection?>(null)
        private set

    var tool by mutableStateOf<Tool>(Tool.Browse)
        private set

    var draft by mutableStateOf<PointDraft?>(restoredDraft?.takeIf { canEdit() })
        private set

    private var draftAsOpened: PointDraft? = null

    val draftChanged: Boolean get() = draft != null && draft != draftAsOpened

    var lineDraft by mutableStateOf<LineDraft?>(restoredLineDraft?.takeIf { canEdit() && restoredDraft == null })
        private set

    private var lineDraftAsOpened: LineDraft? = null

    val lineDraftChanged: Boolean get() = lineDraft != null && lineDraft != lineDraftAsOpened

    val lineNameUntouched: Boolean get() = lineDraft?.name == lineDraftAsOpened?.name

    var lineFormOpen by mutableStateOf(restoredLineFormOpen)
        private set

    val editing: Boolean get() = draft != null || lineDraft != null

    var discardAsked by mutableStateOf(false)
        private set

    val camera = MapCameraState(initial.camera)

    var fitMarginPx: Float = 96f

    val search = SearchState(places, scope, camera, document = { document }, online = online)

    private val undoStack = mutableStateListOf<MapDocument>()
    private val redoStack = mutableStateListOf<MapDocument>()

    private var historyVersion = 0
    val canUndo: Boolean get() = !readOnly && !editing && undoStack.isNotEmpty()
    val canRedo: Boolean get() = !readOnly && !editing && redoStack.isNotEmpty()

    private val messageChannel = Channel<EditorMessage>(Channel.BUFFERED)
    val messages: Flow<EditorMessage> = messageChannel.receiveAsFlow()

    val baseMap: MapSource get() = mapSource(document.baseMapId)

    // anything to zoom to: points, or lines
    val hasVisiblePoints: Boolean get() = document.layers.any { it.visible && (it.points.isNotEmpty() || it.lines.isNotEmpty()) }

    private data class DraftPin(val pointId: String?, val lat: Double, val lon: Double, val color: Long, val icon: String, val label: String)

    private val draftPin by derivedStateOf { draft?.let { DraftPin(it.pointId, it.lat, it.lon, it.color, it.icon, it.label) } }

    val markers: List<MapMarker> by derivedStateOf {
        val editing = draftPin
        val result = ArrayList<MapMarker>()
        for (layer in document.layers) {
            if (!layer.visible) continue
            for (point in layer.points.sortedByDescending { it.lat }) {
                if (point.id == editing?.pointId) continue
                result += MapMarker(point.id, point.lat, point.lon, point.color, point.icon, label = point.label)
            }
        }
        if (editing != null) {
            result += MapMarker(DRAFT_MARKER_ID, editing.lat, editing.lon, editing.color, editing.icon, emphasized = true, label = editing.label)
        }
        (selection as? Selection.Place)?.let {
            result += MapMarker(PLACE_MARKER_ID, it.lat, it.lon, MarkerPalette.SEARCH_RESULT_COLOR, MarkerPalette.DEFAULT_ICON, emphasized = true)
        }
        result
    }

    val selectedMarkerId: String? get() = (selection as? Selection.Point)?.pointId

    private val editedLineId by derivedStateOf { lineDraft?.lineId }

    private val documentLines: List<MapPolyline> by derivedStateOf {
        val editing = editedLineId
        val result = ArrayList<MapPolyline>()
        for (layer in document.layers) {
            if (!layer.visible) continue
            for (line in layer.lines) {
                if (line.id != editing) result += MapPolyline(line.id, line.points, line.color, line.closed)
            }
        }
        result
    }

    val draftLine: MapPolyline? by derivedStateOf {
        lineDraft?.let { MapPolyline(DRAFT_LINE_ID, it.points, it.color, it.closed, editable = true) }
    }

    val lines: List<MapPolyline> by derivedStateOf {
        val drawing = draftLine
        if (drawing == null) documentLines else documentLines + drawing
    }

    val selectedLineId: String? get() = (selection as? Selection.Line)?.lineId

    init {
        scope.launch {
            snapshotFlow { camera.position }.drop(1).debounce(CAMERA_SAVE_DELAY_MILLIS).collect { persistCamera() }
        }
    }

    fun close() {
        persistCamera()
    }

    private fun persistCamera() {
        if (!camera.hasViewport) return
        val position = camera.position
        if (position == document.camera) return
        document = document.copy(camera = position)
        repository.save(document)
    }

    //----------selection and tools-----------
    
    fun selectPoint(pointId: String, reveal: Boolean) {
        val ref = document.locate(pointId) ?: return
        tool = Tool.Browse
        selection = if (lineDraft != null) {
            Selection.Place(ref.point.name, ref.point.description, ref.point.lat, ref.point.lon)
        } else {
            Selection.Point(pointId)
        }
        if (reveal) {
            camera.flyTo(scope, ref.point.lat, ref.point.lon, zoom = maxOf(camera.zoom, REVEAL_MIN_ZOOM))
        }
    }

    fun selectLine(lineId: String, reveal: Boolean, at: LatLon? = null) {
        if (lineDraft != null || document.locateLine(lineId) == null) return
        tool = Tool.Browse
        val chosen = Selection.Line(lineId, at, bringIntoView = reveal)
        if (reveal && selection == chosen) revealLine(lineId) else selection = chosen
    }

    fun revealLine(lineId: String) {
        val line = document.locateLine(lineId)?.line ?: return
        GeoBounds.of(line.points.map { it.lat to it.lon })?.let { camera.fitBounds(it, scope, marginPx = fitMarginPx) }
    }

    fun lineAnchor(chosen: Selection.Line): LatLon? =
        chosen.at ?: document.locateLine(chosen.lineId)?.line?.let { MapPolyline(it.id, it.points, it.color, it.closed).middle() }

    fun showLinePoint(lineId: String, pointId: String) {
        if (lineDraft != null) return
        val point = document.locateLine(lineId)?.line?.points?.firstOrNull { it.id == pointId } ?: return
        selection = Selection.Line(lineId, at = LatLon(point.lat, point.lon))
        camera.flyTo(scope, point.lat, point.lon)
    }

    fun clearSelection() {
        selection = null
    }

    fun showPlace(place: PlaceResult) {
        tool = Tool.Browse
        selection = Selection.Place(place.name, place.detail, place.lat, place.lon)
        camera.goToPlace(scope, place, marginPx = fitMarginPx / 2f)
    }

    fun showCoordinate(location: LatLon) {
        tool = Tool.Browse
        selection = Selection.Place(
            name = CoordinateFormat.decimal(location.lat, location.lon),
            detail = CoordinateFormat.dms(location.lat, location.lon),
            lat = location.lat,
            lon = location.lon,
            unnamed = true,
        )
        camera.goToCoordinate(scope, location)
    }

    fun showMyLocation(lat: Double, lon: Double, accuracyMeters: Double? = null) {
        camera.goToPosition(scope, lat, lon, accuracyMeters, marginPx = fitMarginPx / 2f)
    }

    fun startPlacingPoint() {
        if (readOnly || editing) return
        selection = null
        tool = Tool.PlacePoint
    }

    fun startMovingPoint(pointId: String) {
        if (readOnly || editing || document.locate(pointId) == null) return
        tool = Tool.MovePoint(pointId)
    }

    fun cancelTool() {
        tool = Tool.Browse
    }

    fun onMapClick(location: LatLon) {
        if (lineDraft != null) {
            selection = null
            addLinePoint(location)
            return
        }
        when (val current = tool) {
            Tool.PlacePoint -> {
                tool = Tool.Browse
                beginNewPoint(location.lat, location.lon, name = null, description = "")
            }
            is Tool.MovePoint -> {
                tool = Tool.Browse
                movePoint(current.pointId, location)
            }
            Tool.Browse -> selection = null
        }
    }

    fun onMapLongClick(location: LatLon) {
        if (tool != Tool.Browse || lineDraft != null) return
        selection = Selection.Place(
            name = "Dropped pin",
            detail = "",
            lat = location.lat,
            lon = location.lon,
            unnamed = true,
        )
    }

    fun onMarkerClick(markerId: String) {
        if (lineDraft != null) {
            when (markerId) {
                DRAFT_MARKER_ID -> Unit
                PLACE_MARKER_ID -> addSelectedPlaceToLine()
                else -> document.locate(markerId)?.point?.let { point ->
                    selection = null
                    addLinePoint(LatLon(point.lat, point.lon))
                }
            }
            return
        }
        when (markerId) {
            DRAFT_MARKER_ID, PLACE_MARKER_ID -> Unit
            else -> selectPoint(markerId, reveal = false)
        }
    }

    fun onLineClick(lineId: String, at: LatLon) {
        if (lineId != DRAFT_LINE_ID) selectLine(lineId, reveal = false, at = at)
    }

    // ---------------points---------------------------------

    fun addSelectedPlaceToMap() {
        val place = selection as? Selection.Place ?: return
        beginNewPoint(
            lat = place.lat,
            lon = place.lon,
            name = place.name.takeUnless { place.unnamed },
            description = place.detail.takeUnless { place.unnamed }.orEmpty(),
        )
        search.clear()
    }

    private fun beginNewPoint(lat: Double, lon: Double, name: String?, description: String) {
        if (readOnly || lineDraft != null) return
        val layer = activeLayer ?: run {
            addLayerInternal(MapDocument.DEFAULT_LAYER_NAME)
            activeLayer!!
        }
        val template = layer.points.lastOrNull()
        selection = null
        openDraft(
            PointDraft(
                pointId = null,
                layerId = layer.id,
                name = name ?: "Point ${layer.points.size + 1}",
                description = description,
                lat = lat,
                lon = lon,
                color = template?.color ?: MarkerPalette.DEFAULT_COLOR,
                icon = template?.icon ?: MarkerPalette.DEFAULT_ICON,
            ),
        )
    }

    private fun openDraft(opened: PointDraft) {
        draft = opened
        draftAsOpened = opened
        discardAsked = false
    }

    private fun closeDraft() {
        draft = null
        draftAsOpened = null
        discardAsked = false
    }

    fun editPoint(pointId: String) {
        if (readOnly || lineDraft != null) return
        val ref = document.locate(pointId) ?: return
        openDraft(
            PointDraft(
                pointId = ref.point.id,
                layerId = ref.layer.id,
                name = ref.point.name,
                description = ref.point.description,
                lat = ref.point.lat,
                lon = ref.point.lon,
                color = ref.point.color,
                icon = ref.point.icon,
                label = ref.point.label,
            ),
        )
    }

    fun updateDraft(transform: (PointDraft) -> PointDraft) {
        draft = draft?.let(transform)
    }

    fun leaveDraft() {
        if (draft == null) return
        if (draftChanged) discardAsked = true else closeDraft()
    }

    fun keepDraft() {
        discardAsked = false
    }

    fun cancelDraft() = closeDraft()

    fun saveDraft() {
        val current = draft ?: return
        if (readOnly) {
            closeDraft()
            announce("This map is shared with you as a viewer only.")
            return
        }
        val saved = keepingWhatTheFormDidNotChange(current)
        val existing = document.layer(saved.layerId) ?: activeLayer
        val targetLayer = existing ?: MapLayer(id = newId(), name = MapDocument.DEFAULT_LAYER_NAME)
        val before = if (existing == null) document.copy(layers = document.layers + targetLayer) else document
        val name = saved.name.trim().ifEmpty { "Point ${targetLayer.points.size + 1}" }
        val point = MapPoint(
            id = saved.pointId ?: newId(),
            name = name,
            description = saved.description.trim(),
            lat = saved.lat,
            lon = saved.lon,
            color = saved.color,
            icon = saved.icon,
            label = MarkerIcons.labelFor(saved.icon, saved.label),
        )
        val layers = before.layers.map { layer ->
            val without = if (saved.pointId == null) layer.points else layer.points.filter { it.id != saved.pointId }
            when {
                layer.id != targetLayer.id -> if (without.size == layer.points.size) layer else layer.copy(points = without)
                saved.pointId != null && layer.points.any { it.id == saved.pointId } ->
                    layer.copy(points = layer.points.map { if (it.id == saved.pointId) point else it })
                else -> layer.copy(points = without + point, visible = true)
            }
        }
        commit(before.copy(layers = layers, activeLayerId = targetLayer.id))
        closeDraft()
        selection = Selection.Point(point.id)
    }

    private fun keepingWhatTheFormDidNotChange(draft: PointDraft): PointDraft {
        val opened = draftAsOpened ?: return draft
        val now = draft.pointId?.let { document.locate(it) } ?: return draft
        val moved = draft.lat != opened.lat || draft.lon != opened.lon
        return draft.copy(
            layerId = if (draft.layerId == opened.layerId) now.layer.id else draft.layerId,
            name = if (draft.name == opened.name) now.point.name else draft.name,
            description = if (draft.description == opened.description) now.point.description else draft.description,
            lat = if (moved) draft.lat else now.point.lat,
            lon = if (moved) draft.lon else now.point.lon,
            color = if (draft.color == opened.color) now.point.color else draft.color,
            icon = if (draft.icon == opened.icon) now.point.icon else draft.icon,
            label = if (draft.label == opened.label) now.point.label else draft.label,
        )
    }

    fun deletePoint(pointId: String) {
        val ref = document.locate(pointId) ?: return
        val done = commit(document.copy(layers = document.layers.map { layer ->
            if (layer.id == ref.layer.id) layer.copy(points = layer.points.filter { it.id != pointId }) else layer
        }))
        if (!done) return
        if ((selection as? Selection.Point)?.pointId == pointId) selection = null
        if ((tool as? Tool.MovePoint)?.pointId == pointId) tool = Tool.Browse
        announceStep("\"${ref.point.name}\" deleted")
    }

    private fun movePoint(pointId: String, location: LatLon) {
        val ref = document.locate(pointId) ?: return
        val done = commit(document.copy(layers = document.layers.map { layer ->
            if (layer.id != ref.layer.id) layer
            else layer.copy(points = layer.points.map { if (it.id == pointId) it.copy(lat = location.lat, lon = location.lon) else it })
        }))
        if (!done) return
        selection = Selection.Point(pointId)
        announceStep("\"${ref.point.name}\" moved")
    }

    fun reorderPoint(pointId: String, toIndex: Int) {
        val ref = document.locate(pointId) ?: return
        val points = ref.layer.points.moved(toIndex) { it.id == pointId }
        if (points === ref.layer.points) return
        commit(document.copy(layers = document.layers.map { if (it.id == ref.layer.id) it.copy(points = points) else it }))
    }

    // ---------------lines---------------------------------

    fun startLine() {
        if (readOnly || editing) return
        val layer = activeLayer
        selection = null
        tool = Tool.Browse
        lineFormOpen = false
        openLineDraft(
            LineDraft(
                lineId = null,
                layerId = layer?.id.orEmpty(),
                name = "Line ${(layer?.lines?.size ?: 0) + 1}",
                description = "",
                color = layer?.lines?.lastOrNull()?.color ?: MarkerPalette.DEFAULT_COLOR,
            ),
        )
    }

    fun editLine(lineId: String) {
        if (readOnly || editing) return
        val ref = document.locateLine(lineId) ?: return
        selection = null
        tool = Tool.Browse
        lineFormOpen = true
        openLineDraft(
            LineDraft(
                lineId = ref.line.id,
                layerId = ref.layer.id,
                name = ref.line.name,
                description = ref.line.description,
                color = ref.line.color,
                closed = ref.line.closed,
                points = ref.line.points,
            ),
        )
    }

    private fun openLineDraft(opened: LineDraft) {
        lineDraft = opened
        lineDraftAsOpened = opened
        discardAsked = false
    }

    private fun closeLineDraft() {
        lineDraft = null
        lineDraftAsOpened = null
        discardAsked = false
    }

    fun updateLineDraft(transform: (LineDraft) -> LineDraft) {
        lineDraft = lineDraft?.let(transform)
    }

    fun addLinePoint(location: LatLon, name: String = ""): Boolean {
        val current = lineDraft ?: return false
        if (current.points.size >= MapLine.MAX_POINTS) {
            announce("A line has at most ${MapLine.MAX_POINTS} points.")
            return false
        }
        val point = LinePoint(id = newId(), lat = location.lat, lon = location.lon, name = name.trim().take(MapDocument.MAX_NAME_LENGTH))
        lineDraft = current.copy(points = current.points + point)
        return true
    }

    fun addSelectedPlaceToLine() {
        val place = selection as? Selection.Place ?: return
        if (!addLinePoint(LatLon(place.lat, place.lon), name = place.name.takeUnless { place.unnamed }.orEmpty())) return
        selection = null
        search.clear()
    }

    fun removeLinePoint(pointId: String) = updateLineDraft { draft -> draft.copy(points = draft.points.filter { it.id != pointId }) }

    fun removeLastLinePoint() = updateLineDraft { draft -> draft.copy(points = draft.points.dropLast(1)) }

    fun moveLinePoint(pointId: String, location: LatLon) = updateLineDraft { draft ->
        draft.copy(points = draft.points.map { if (it.id == pointId) it.copy(lat = location.lat, lon = location.lon) else it })
    }

    fun nameLinePoint(pointId: String, name: String) = updateLineDraft { draft ->
        draft.copy(points = draft.points.map { if (it.id == pointId) it.copy(name = name.take(MapDocument.MAX_NAME_LENGTH)) else it })
    }

    fun reorderLinePoint(pointId: String, toIndex: Int) = updateLineDraft { draft ->
        draft.copy(points = draft.points.moved(toIndex) { it.id == pointId })
    }

    fun closeLineDraftShape(): Boolean {
        val current = lineDraft ?: return false
        if (current.closed || current.points.size <= MapLine.MIN_POINTS) return false
        lineDraft = current.copy(closed = true)
        return true
    }

    fun showLineDraftPoint(pointId: String) {
        val point = lineDraft?.points?.firstOrNull { it.id == pointId } ?: return
        camera.flyTo(scope, point.lat, point.lon)
    }

    fun bringLineDraftIntoView() {
        val points = lineDraft?.points.orEmpty()
        if (points.isEmpty() || !camera.hasViewport) return
        val room = camera.padding
        val inView = points.all { point ->
            val at = camera.latLonToScreen(point.lat, point.lon)
            at.x >= room.left && at.x <= camera.viewportWidth - room.right && at.y >= room.top && at.y <= camera.viewportHeight - room.bottom
        }
        if (inView) return
        GeoBounds.of(points.map { it.lat to it.lon })?.let { camera.fitBounds(it, scope, marginPx = fitMarginPx) }
    }

    fun showLineForm() {
        if (lineDraft == null) return
        selection = null
        lineFormOpen = true
    }

    fun showLineOnMap() {
        if (lineDraft != null) lineFormOpen = false
    }

    fun leaveLineDraft() {
        if (lineDraft == null) return
        if (lineDraftChanged) discardAsked = true else cancelLineDraft()
    }

    fun cancelLineDraft() {
        val edited = lineDraft?.lineId
        closeLineDraft()
        if (edited != null && selection == null && document.locateLine(edited) != null) selection = Selection.Line(edited)
    }

    fun saveLineDraft() {
        val current = lineDraft ?: return
        if (readOnly) {
            closeLineDraft()
            announce("This map is shared with you as a viewer only.")
            return
        }
        val saved = keepingWhatTheLineFormDidNotChange(current)
        if (saved.points.size < MapLine.MIN_POINTS) {
            announce("A line needs at least two points.")
            return
        }
        val existing = document.layer(saved.layerId) ?: activeLayer
        val targetLayer = existing ?: MapLayer(id = newId(), name = MapDocument.DEFAULT_LAYER_NAME)
        val before = if (existing == null) document.copy(layers = document.layers + targetLayer) else document
        val line = MapLine(
            id = saved.lineId ?: newId(),
            name = saved.name.trim().ifEmpty { "Line ${targetLayer.lines.size + 1}" },
            description = saved.description.trim(),
            color = saved.color,
            closed = saved.closed && saved.points.size > MapLine.MIN_POINTS,
            points = saved.points.map { if (it.name == it.name.trim()) it else it.copy(name = it.name.trim()) },
        )
        val layers = before.layers.map { layer ->
            val without = if (saved.lineId == null) layer.lines else layer.lines.filter { it.id != saved.lineId }
            when {
                layer.id != targetLayer.id -> if (without.size == layer.lines.size) layer else layer.copy(lines = without)
                saved.lineId != null && layer.lines.any { it.id == saved.lineId } ->
                    layer.copy(lines = layer.lines.map { if (it.id == saved.lineId) line else it })
                else -> layer.copy(lines = without + line, visible = true)
            }
        }
        commit(before.copy(layers = layers, activeLayerId = targetLayer.id))
        closeLineDraft()
        selection = Selection.Line(line.id)
    }

    private fun keepingWhatTheLineFormDidNotChange(draft: LineDraft): LineDraft {
        val opened = lineDraftAsOpened ?: return draft
        val now = draft.lineId?.let { document.locateLine(it) } ?: return draft
        return draft.copy(
            layerId = if (draft.layerId == opened.layerId) now.layer.id else draft.layerId,
            name = if (draft.name == opened.name) now.line.name else draft.name,
            description = if (draft.description == opened.description) now.line.description else draft.description,
            color = if (draft.color == opened.color) now.line.color else draft.color,
            closed = if (draft.closed == opened.closed) now.line.closed else draft.closed,
            points = if (draft.points == opened.points) now.line.points else draft.points,
        )
    }

    fun deleteLine(lineId: String) {
        val ref = document.locateLine(lineId) ?: return
        val done = commit(document.copy(layers = document.layers.map { layer ->
            if (layer.id == ref.layer.id) layer.copy(lines = layer.lines.filter { it.id != lineId }) else layer
        }))
        if (!done) return
        if ((selection as? Selection.Line)?.lineId == lineId) selection = null
        announceStep("\"${ref.line.name}\" deleted")
    }

    fun reorderLine(lineId: String, toIndex: Int) {
        val ref = document.locateLine(lineId) ?: return
        val lines = ref.layer.lines.moved(toIndex) { it.id == lineId }
        if (lines === ref.layer.lines) return
        commit(document.copy(layers = document.layers.map { if (it.id == ref.layer.id) it.copy(lines = lines) else it }))
    }

    private inline fun <T> List<T>.moved(toIndex: Int, which: (T) -> Boolean): List<T> {
        val from = indexOfFirst(which)
        if (from < 0) return this
        val to = toIndex.coerceIn(0, lastIndex)
        if (from == to) return this
        return toMutableList().apply { add(to, removeAt(from)) }
    }

    // -----------------layers------------------------------

    fun setActiveLayer(layerId: String) {
        if (document.layer(layerId) == null || activeLayer?.id == layerId) return
        commit(document.copy(activeLayerId = layerId), undoable = false, touch = false)
    }

    fun addLayer(name: String = MapDocument.DEFAULT_LAYER_NAME): String = addLayerInternal(name)

    private fun addLayerInternal(name: String): String {
        val layer = MapLayer(id = newId(), name = name.trim().ifEmpty { MapDocument.DEFAULT_LAYER_NAME })
        commit(document.copy(layers = document.layers + layer, activeLayerId = layer.id))
        return layer.id
    }

    fun renameLayer(layerId: String, name: String) {
        val trimmed = name.trim().ifEmpty { MapDocument.DEFAULT_LAYER_NAME }
        val layer = document.layer(layerId) ?: return
        if (layer.name == trimmed) return
        commit(document.copy(layers = document.layers.map { if (it.id == layerId) it.copy(name = trimmed) else it }))
    }

    fun deleteLayer(layerId: String) {
        val layer = document.layer(layerId) ?: return
        val remaining = document.layers.filter { it.id != layerId }
        if (!commit(document.copy(layers = remaining))) return
        (selection as? Selection.Point)?.let { if (layer.points.any { p -> p.id == it.pointId }) selection = null }
        (selection as? Selection.Line)?.let { if (layer.lines.any { l -> l.id == it.lineId }) selection = null }
        (tool as? Tool.MovePoint)?.let { if (layer.points.any { p -> p.id == it.pointId }) tool = Tool.Browse }
        announceStep("Layer \"${layer.name}\" deleted")
    }

    fun setLayerVisible(layerId: String, visible: Boolean) {
        val layer = document.layer(layerId) ?: return
        if (layer.visible == visible) return
        commit(
            document.copy(layers = document.layers.map { if (it.id == layerId) it.copy(visible = visible) else it }),
            undoable = false,
            touch = false,
        )
        if (!visible) {
            (selection as? Selection.Point)?.let { if (layer.points.any { p -> p.id == it.pointId }) selection = null }
            (selection as? Selection.Line)?.let { if (layer.lines.any { l -> l.id == it.lineId }) selection = null }
        }
    }

    fun moveLayer(layerId: String, delta: Int) {
        val from = document.layers.indexOfFirst { it.id == layerId }
        if (from < 0) return
        val to = (from + delta).coerceIn(0, document.layers.lastIndex)
        if (from == to) return
        val layers = document.layers.toMutableList()
        layers.add(to, layers.removeAt(from))
        commit(document.copy(layers = layers))
    }

    // -------------map-----------------------
    
    fun updateDetails(name: String, description: String, key: List<MapKeyEntry> = document.key, opened: MapDocument = document) {
        val changed = MapMerge.withDetails(document, opened, name, description, key)
        if (changed !== document) commit(changed)
    }

    fun setBaseMap(sourceId: String) {
        if (sourceId == document.baseMapId) return
        commit(document.copy(baseMapId = sourceId), undoable = false, touch = false)
    }

    fun zoomToFit(animate: Boolean = true) {
        val bounds = document.bounds() ?: return
        camera.fitBounds(bounds, if (animate) scope else null, marginPx = fitMarginPx)
    }

    fun zoomToLayer(layerId: String) {
        val layer = document.layer(layerId) ?: return
        val bounds = GeoBounds.of(layer.places().asIterable()) ?: return
        camera.fitBounds(bounds, scope, marginPx = fitMarginPx)
    }

    // ----------history-------------------------------------------

    fun undo() {
        if (!canUndo) return
        val previous = undoStack.removeLastOrNull() ?: return
        redoStack += document
        historyVersion++
        restore(previous)
    }

    fun redo() {
        if (!canRedo) return
        val next = redoStack.removeLastOrNull() ?: return
        undoStack += document
        historyVersion++
        restore(next)
    }

    fun applyRemote(updated: MapDocument, rebase: (MapDocument) -> MapDocument) {
        val merged = if (document == updated) updated else rebase(document)
        document = merged
        if (repository.cached(merged.id) != merged) repository.save(merged)
        for (index in undoStack.indices) undoStack[index] = rebase(undoStack[index])
        for (index in redoStack.indices) redoStack[index] = rebase(redoStack[index])
        dropWhatIsGone()
    }

    private fun dropWhatIsGone() {
        (selection as? Selection.Point)?.let { if (document.locate(it.pointId) == null) selection = null }
        (selection as? Selection.Line)?.let { if (document.locateLine(it.lineId) == null) selection = null }
        (tool as? Tool.MovePoint)?.let { if (document.locate(it.pointId) == null) tool = Tool.Browse }
    }

    private fun commit(updated: MapDocument, undoable: Boolean = true, touch: Boolean = true): Boolean {
        if (undoable && readOnly) return false
        if (undoable) {
            undoStack += document
            if (undoStack.size > MAX_UNDO_STEPS) undoStack.removeAt(0)
            redoStack.clear()
            historyVersion++
        }
        document = if (touch) updated.copy(updatedAt = currentTimeMillis()) else updated
        repository.save(document)
        return true
    }

    private fun restore(snapshot: MapDocument) {
        val current = document
        document = snapshot.copy(
            baseMapId = current.baseMapId,
            camera = current.camera,
            activeLayerId = current.activeLayerId,
            updatedAt = currentTimeMillis(),
            layers = snapshot.layers.map { layer ->
                current.layer(layer.id)?.let { layer.copy(visible = it.visible) } ?: layer
            },
        )
        repository.save(document)
        dropWhatIsGone()
        closeDraft()
        closeLineDraft()
    }

    private fun announce(text: String, actionLabel: String? = null, action: (() -> Unit)? = null) {
        messageChannel.trySend(EditorMessage(text, actionLabel, action))
    }

    private fun announceStep(text: String) {
        val step = historyVersion
        if (editing) announce(text) else announce(text, "Undo") { if (historyVersion == step) undo() }
    }

    companion object {
        const val DRAFT_MARKER_ID = "\u0000draft"
        const val PLACE_MARKER_ID = "\u0000place"
        const val DRAFT_LINE_ID = "\u0000line"

        private const val CAMERA_SAVE_DELAY_MILLIS = 900L
        private const val MAX_UNDO_STEPS = 100
        private const val REVEAL_MIN_ZOOM = 15.0
    }
}
