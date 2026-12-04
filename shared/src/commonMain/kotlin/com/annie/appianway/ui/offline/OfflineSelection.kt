package com.annie.appianway.ui.offline

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import com.annie.appianway.geo.Geodesy
import com.annie.appianway.geo.LatLon
import com.annie.appianway.geo.Mercator
import com.annie.appianway.map.MapCameraState
import com.annie.appianway.map.MapDragHandler
import com.annie.appianway.mapsource.MapSource
import com.annie.appianway.offline.OfflineArea
import com.annie.appianway.offline.OfflineEstimate
import com.annie.appianway.offline.OfflineEstimator
import com.annie.appianway.offline.OfflineMap
import com.annie.appianway.offline.OfflineMaps
import com.annie.appianway.offline.OfflinePlan
import com.annie.appianway.offline.simplifyLine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

enum class AreaTool(val label: String) {
    Circle("Circle"),
    Lasso("Lasso"),
}

data class DownloadRequest(val area: OfflineArea, val minZoom: Int, val maxZoom: Int, val sources: List<MapSource>) {
    fun plan(): OfflinePlan = OfflinePlan(area, sources.flatMap { OfflineMap.of(it, minZoom, maxZoom).layers })
}

//selecting an area of a base map for download
@Stable
class OfflineSelection(
    private val camera: MapCameraState,
    val sources: List<MapSource>,
    current: MapSource,
    private val nameFor: (OfflineArea?) -> String = { OfflineMaps.DEFAULT_NAME },
) : MapDragHandler {

    var tool by mutableStateOf(AreaTool.Circle)
        private set

    var circle: OfflineArea.Circle by mutableStateOf(circleInView())
        private set

    var handleBearing by mutableStateOf(DEFAULT_HANDLE_BEARING)
        private set

    var outline: OfflineArea.Outline? by mutableStateOf(null)
        private set

    var stroke: List<Offset> by mutableStateOf(emptyList())
        private set

    var selectedIds: Set<String> by mutableStateOf(setOf(current.id))
        private set

    var givenName: String? by mutableStateOf(null)
        private set

    val name: String get() = givenName ?: nameFor(area)

    private var wantedZoom: IntRange by mutableStateOf(0..0)

    var handleReachPx = 64f
    var strokeStepPx = 8f

    private var circleMoved = false

    init {
        val limits = zoomLimits
        wantedZoom = limits.first..(floor(camera.zoom).toInt() + DEFAULT_LEVELS_BEYOND_VIEW).coerceIn(limits.first, limits.last)
    }

    val selectedSources: List<MapSource> get() = sources.filter { it.id in selectedIds }

    val zoomLimits: IntRange
        get() {
            val considered = selectedSources.ifEmpty { sources }
            return considered.minOf { it.shallowestZoom }..considered.maxOf { it.deepestZoom }
        }

    val zoomRange: IntRange
        get() {
            val limits = zoomLimits
            val first = wantedZoom.first.coerceIn(limits.first, limits.last)
            return first..wantedZoom.last.coerceIn(first, limits.last)
        }

    val area: OfflineArea? get() = if (tool == AreaTool.Circle) circle else outline

    val request: DownloadRequest?
        get() {
            val area = area ?: return null
            val chosen = selectedSources.ifEmpty { return null }
            return DownloadRequest(area, zoomRange.first, zoomRange.last, chosen)
        }

    // ---------- estimate of space req to show user----------
    
    var estimate: OfflineEstimate? by mutableStateOf(null)
        private set

    var estimatedRequest: DownloadRequest? by mutableStateOf(null)
        private set

    var settled by mutableStateOf(false)
        private set

    val currentEstimate: OfflineEstimate? get() = estimate?.takeIf { estimatedRequest == request }

    suspend fun keepEstimating(estimator: OfflineEstimator, countDispatcher: CoroutineDispatcher = Dispatchers.Default) {
        snapshotFlow { request }.collectLatest { request ->
            settled = false
            if (request == null) return@collectLatest
            delay(COUNT_AFTER_MILLIS)
            val plan = withContext(countDispatcher) { request.plan().also { it.tileCount } }
            estimate = estimator.rough(plan)
            estimatedRequest = request
            if (plan.tileCount.tiles > OfflinePlan.MAX_TILES) return@collectLatest
            delay(MEASURE_AFTER_MILLIS)
            estimate = estimator.measure(plan)
            settled = true
        }
    }

    // -------download selection choices------------------------

    fun choose(tool: AreaTool) {
        onDragCancel()
        this.tool = tool
        stroke = emptyList()
    }

    fun toggleSource(id: String) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }

    fun rename(name: String) {
        givenName = name.trim().take(OfflineMaps.MAX_NAME_LENGTH).ifEmpty { null }
    }

    fun setZoomRange(range: IntRange) {
        val limits = zoomLimits
        val first = range.first.coerceIn(limits.first, limits.last)
        wantedZoom = first..range.last.coerceIn(first, limits.last)
    }

    fun centerCircleInView() {
        circle = circleInView()
        handleBearing = DEFAULT_HANDLE_BEARING
    }

    fun centerCircleIfUntouched() {
        if (!circleMoved) centerCircleInView()
    }

    fun clearOutline() {
        if (grab == Grab.Draw) onDragCancel()
        outline = null
        stroke = emptyList()
    }

    private fun circleInView(): OfflineArea.Circle {
        if (!camera.hasViewport) {
            val position = camera.position
            return OfflineArea.Circle(position.lat.coerceIn(-MAX_LATITUDE, MAX_LATITUDE), position.lon, 1_000.0)
        }
        val padding = camera.padding
        val room = min(camera.viewportWidth - padding.left - padding.right, camera.viewportHeight - padding.top - padding.bottom)
        val center = camera.screenToLatLon(camera.focusPoint)
        val lat = center.lat.coerceIn(-MAX_LATITUDE, MAX_LATITUDE)
        val radius = max(room, 64f) * CIRCLE_SHARE_OF_VIEW * Mercator.metersPerPixel(lat, camera.worldSize())
        return OfflineArea.Circle(lat, center.lon, radius.coerceIn(OfflineArea.MIN_RADIUS_METERS, OfflineArea.MAX_RADIUS_METERS))
    }

    fun centerPosition(): Offset = camera.latLonToScreen(circle.lat, circle.lon)

    fun handlePosition(): Offset {
        val edge = Geodesy.destination(circle.lat, circle.lon, handleBearing, circle.radiusMeters)
        return camera.latLonToScreen(edge.lat, Mercator.normalizeLon(edge.lon))
    }

    // ----clicking and dragging-----------------

    private sealed interface Grab {
        class Move(val offset: Offset) : Grab
        data object Resize : Grab
        data object Draw : Grab
    }

    private var grab: Grab? = null
    private var circleBefore = circle
    private var bearingBefore = handleBearing

    override fun onDragStart(position: Offset, touch: Boolean): Boolean {
        grab = when (tool) {
            AreaTool.Lasso -> {
                stroke = listOf(position)
                Grab.Draw
            }
            AreaTool.Circle -> {
                circleBefore = circle
                bearingBefore = handleBearing
                val reach = if (touch) handleReachPx else handleReachPx * MOUSE_REACH
                val center = centerPosition()
                val toCenter = (position - center).getDistance()
                val toHandle = (position - handlePosition()).getDistance()
                when {
                    toHandle <= reach && toHandle <= toCenter -> Grab.Resize
                    toCenter <= reach -> Grab.Move(center - position)
                    else -> null
                }
            }
        }
        return grab != null
    }

    override fun onDrag(position: Offset) {
        when (val current = grab) {
            null -> Unit
            Grab.Draw -> {
                val last = stroke.lastOrNull()
                if (last == null || (position - last).getDistance() >= strokeStepPx) stroke = stroke + position
            }
            Grab.Resize -> {
                val under = camera.screenToLatLon(position)
                val radius = Geodesy.distanceMeters(circle.lat, circle.lon, under.lat, under.lon)
                if (radius > 0.0) handleBearing = Geodesy.bearingDegrees(circle.lat, circle.lon, under.lat, under.lon)
                circle = circle.copy(radiusMeters = radius.coerceIn(OfflineArea.MIN_RADIUS_METERS, OfflineArea.MAX_RADIUS_METERS))
                circleMoved = true
            }
            is Grab.Move -> {
                val under = camera.screenToLatLon(position + current.offset)
                circle = circle.copy(lat = under.lat.coerceIn(-MAX_LATITUDE, MAX_LATITUDE), lon = under.lon)
                circleMoved = true
            }
        }
    }

    override fun onDragEnd() {
        if (grab == Grab.Draw) {
            outlineFrom(stroke)?.let { outline = it }
            stroke = emptyList()
        }
        grab = null
    }

    override fun onDragCancel() {
        when (grab) {
            Grab.Draw -> stroke = emptyList()
            Grab.Resize, is Grab.Move -> {
                circle = circleBefore
                handleBearing = bearingBefore
            }
            null -> Unit
        }
        grab = null
    }

    //turn line into area
    private fun outlineFrom(line: List<Offset>): OfflineArea.Outline? {
        if (line.size < 3) return null
        val width = line.maxOf { it.x } - line.minOf { it.x }
        val height = line.maxOf { it.y } - line.minOf { it.y }
        if (max(width, height) < strokeStepPx * MIN_OUTLINE_STEPS || min(width, height) < strokeStepPx) return null

        val xs = DoubleArray(line.size) { line[it].x.toDouble() }
        val ys = DoubleArray(line.size) { line[it].y.toDouble() }
        var tolerance = strokeStepPx * STROKE_TOLERANCE
        var kept = simplifyLine(xs, ys, tolerance)
        while (kept.size > OfflineArea.MAX_CORNERS) {
            tolerance *= 1.5
            kept = simplifyLine(xs, ys, tolerance)
        }
        if (kept.size < 3) return null
        return OfflineArea.Outline(
            kept.map { index ->
                val place: LatLon = camera.screenToLatLon(line[index])
                OfflineArea.Corner(place.lat, place.lon)
            },
        )
    }

    companion object {
        const val DEFAULT_HANDLE_BEARING = 90.0
        private const val CIRCLE_SHARE_OF_VIEW = 0.3
        private const val DEFAULT_LEVELS_BEYOND_VIEW = 3
        private const val MAX_LATITUDE = OfflineArea.MAX_CENTER_LATITUDE
        private const val MOUSE_REACH = 0.5f
        private const val STROKE_TOLERANCE = 0.4
        private const val MIN_OUTLINE_STEPS = 6f
        private const val COUNT_AFTER_MILLIS = 120L
        private const val MEASURE_AFTER_MILLIS = 500L
    }
}
