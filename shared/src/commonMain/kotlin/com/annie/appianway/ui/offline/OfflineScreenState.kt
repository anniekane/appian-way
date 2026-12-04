package com.annie.appianway.ui.offline

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.annie.appianway.geo.LatLon
import com.annie.appianway.map.MapCameraState
import com.annie.appianway.mapsource.MapSource
import com.annie.appianway.mapsource.WorldPicture
import com.annie.appianway.model.CameraPosition
import com.annie.appianway.offline.OfflineArea
import com.annie.appianway.offline.OfflineMap
import com.annie.appianway.offline.OfflineMaps
import com.annie.appianway.offline.OfflineRegion
import com.annie.appianway.offline.bounds
import com.annie.appianway.offline.contains
import com.annie.appianway.search.PlaceFinder
import com.annie.appianway.search.PlaceResult
import com.annie.appianway.ui.common.goToCoordinate
import com.annie.appianway.ui.common.goToPlace
import com.annie.appianway.ui.common.goToPosition
import com.annie.appianway.ui.editor.SearchState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

//initial view
data class OfflineStart(
    val camera: CameraPosition? = null,
    val sourceId: String? = null,
    val regionId: String? = null,
)

@Stable
class OfflineUi {
    var start: OfflineStart? by mutableStateOf(null)
        private set

    var lastStart: OfflineStart? by mutableStateOf(null)
        private set

    var openings: Int by mutableIntStateOf(0)
        private set

    var wantedRegionId: String? by mutableStateOf(null)

    fun open(start: OfflineStart = OfflineStart()) {
        if (this.start != null) {
            wantedRegionId = start.regionId
            return
        }
        this.start = start
        lastStart = start
        openings++
    }

    fun close() {
        start = null
        wantedRegionId = null
    }
}

@Stable
class OfflineScreenState(
    private val offline: OfflineMaps,
    private val sources: () -> List<MapSource>,
    places: PlaceFinder,
    private val scope: CoroutineScope,
    start: OfflineStart = OfflineStart(),
    fallbackView: CameraPosition? = null,
    private val online: () -> Boolean = { true },
) {
    val canDownload: Boolean get() = online()

    val hasBaseMaps: Boolean get() = sources().isNotEmpty()

    val initialRegionId: String? = (
        start.regionId?.let { id -> offline.regions.firstOrNull { it.id == id } }
            ?: offline.regions.lastOrNull().takeIf { start.camera == null }
        )?.id

    val camera = MapCameraState(
        start.camera
            ?: offline.regions.firstOrNull { it.id == initialRegionId }?.area?.bounds()?.let { CameraPosition(it.centerLat, it.centerLon, FIRST_LOOK_ZOOM) }
            ?: fallbackView,
    )
    
    var fitMarginPx: Float = 96f

    val search = SearchState(places, scope, camera, document = { null }, online = online)

    private var shownSourceId: String? by mutableStateOf(start.sourceId)

    val baseMap: MapSource
        get() {
            val all = sources()
            return all.firstOrNull { it.id == shownSourceId } ?: all.firstOrNull() ?: WorldPicture.source
        }

    var selection: OfflineSelection? by mutableStateOf(null)
        private set

    var focusedId: String? by mutableStateOf(null)
        private set

    private var searched: PlaceResult? by mutableStateOf(null)

    private var circleFollowing: Job? = null

    val regions: List<OfflineRegion> get() = offline.regions

    fun nameOf(map: OfflineMap): String = sources().firstOrNull { it.id == map.sourceId }?.name ?: map.name

    // ------creating a download---------

    fun startSelecting() {
        if (selection != null || !online()) return
        val all = sources()
        if (all.isEmpty()) return
        search.expanded = false
        focusedId = null
        selection = OfflineSelection(camera, all, current = baseMap, nameFor = ::suggestedName)
    }

    fun cancelSelecting() {
        circleFollowing?.cancel()
        selection = null
    }

    private fun suggestedName(area: OfflineArea?): String {
        val place = searched?.takeIf { area != null && area.contains(it.lat, it.lon) }
        return offline.nameFor(place?.name.orEmpty())
    }

    fun toggleSource(id: String) {
        val selection = selection ?: return
        selection.toggleSource(id)
        if (id in selection.selectedIds) {
            shownSourceId = id
        } else if (baseMap.id == id) {
            selection.selectedSources.firstOrNull()?.let { shownSourceId = it.id }
        }
    }

    fun download(): OfflineRegion? {
        val selection = selection ?: return null
        val request = selection.request ?: return null
        val region = offline.download(selection.name, request.area, request.minZoom, request.maxZoom, request.sources) ?: return null
        cancelSelecting()
        focusedId = region.id
        return region
    }

    // -------already downloaded-----------

    fun focus(regionId: String, animate: Boolean = true) {
        if (selection != null) return
        val region = regions.firstOrNull { it.id == regionId } ?: return
        focusedId = region.id
        if (region.maps.none { it.sourceId == baseMap.id }) {
            val all = sources()
            region.maps.firstOrNull { map -> all.any { it.id == map.sourceId } }?.let { shownSourceId = it.sourceId }
        }
        camera.fitBounds(region.area.bounds(), if (animate) scope else null, marginPx = fitMarginPx)
    }

    fun clearFocus() {
        focusedId = null
    }

    fun onMapClick(location: LatLon) {
        if (selection != null) return
        val under = regions.filter { it.area.contains(location.lat, location.lon) }.asReversed()
        focusedId = if (under.isEmpty()) null else under[(under.indexOfFirst { it.id == focusedId } + 1) % under.size].id
    }

    fun showPlace(place: PlaceResult) {
        searched = place
        camera.goToPlace(scope, place, marginPx = fitMarginPx / 2f)
        bringCircleAlong()
    }

    fun showCoordinate(location: LatLon) {
        camera.goToCoordinate(scope, location)
        bringCircleAlong()
    }

    fun showMyLocation(lat: Double, lon: Double, accuracyMeters: Double? = null) {
        camera.goToPosition(scope, lat, lon, accuracyMeters, marginPx = fitMarginPx / 2f)
        bringCircleAlong()
    }

    private fun bringCircleAlong() {
        val selection = selection ?: return
        circleFollowing?.cancel()
        if (!camera.isMoving) {
            selection.centerCircleInView()
            return
        }
        circleFollowing = scope.launch {
            snapshotFlow { camera.isMoving }.first { !it }
            if (this@OfflineScreenState.selection === selection) selection.centerCircleInView()
        }
    }

    private companion object {
        const val FIRST_LOOK_ZOOM = 10.0
    }
}
