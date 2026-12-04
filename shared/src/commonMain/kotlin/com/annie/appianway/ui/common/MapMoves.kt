package com.annie.appianway.ui.common

import com.annie.appianway.geo.GeoBounds
import com.annie.appianway.geo.LatLon
import com.annie.appianway.geo.Mercator
import com.annie.appianway.map.MapCameraState
import com.annie.appianway.search.PlaceResult
import kotlinx.coroutines.CoroutineScope

const val PLACE_ZOOM = 16.0

// travels map camera to a searched place
fun MapCameraState.goToPlace(scope: CoroutineScope, place: PlaceResult, marginPx: Float) {
    val bounds = place.bounds
    if (bounds != null && (bounds.north - bounds.south > 0.002 || bounds.widthDegrees > 0.002)) {
        fitBounds(bounds, scope, maxFitZoom = PLACE_ZOOM, marginPx = marginPx)
    } else {
        flyTo(scope, place.lat, place.lon, zoom = PLACE_ZOOM)
    }
}

//travels map camera to a pasted/entered coordinate
fun MapCameraState.goToCoordinate(scope: CoroutineScope, location: LatLon) {
    flyTo(scope, location.lat, location.lon, zoom = maxOf(zoom, PLACE_ZOOM))
}

// travels map camera to device position
fun MapCameraState.goToPosition(scope: CoroutineScope, lat: Double, lon: Double, accuracyMeters: Double?, marginPx: Float) {
    val closeUp = maxOf(zoom, PLACE_ZOOM)
    val radius = accuracyMeters?.takeIf { it > 0.0 && !it.isNaN() } ?: 0.0
    if (radius > 0.0 && hasViewport) {
        val room = minOf(
            viewportWidth - padding.left - padding.right,
            viewportHeight - padding.top - padding.bottom,
        ) / 2f - marginPx
        val reach = radius / Mercator.metersPerPixel(lat, worldSize(closeUp))
        if (reach > room) {
            fitBounds(GeoBounds.around(lat, lon, radius), scope, maxFitZoom = closeUp, marginPx = marginPx)
            return
        }
    }
    flyTo(scope, lat, lon, zoom = closeUp)
}
