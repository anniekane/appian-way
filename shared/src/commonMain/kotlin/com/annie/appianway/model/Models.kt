package com.annie.appianway.model

import com.annie.appianway.geo.GeoBounds
import com.annie.appianway.geo.Geodesy
import kotlinx.serialization.Serializable
import kotlin.math.round

// marker on the map
@Serializable
data class MapPoint(
    val id: String,
    val name: String,
    val description: String = "",
    val lat: Double,
    val lon: Double,
    val color: Long = MarkerPalette.DEFAULT_COLOR,
    val icon: String = MarkerPalette.DEFAULT_ICON,
    val label: String = "",
)

// one of the points a line runs through
@Serializable
data class LinePoint(
    val id: String,
    val lat: Double,
    val lon: Double,
    val name: String = "",
)

// line through two or more points
@Serializable
data class MapLine(
    val id: String,
    val name: String,
    val description: String = "",
    val color: Long = MarkerPalette.DEFAULT_COLOR,
    val closed: Boolean = false, // last point is joined back to the first in a closed route
    val points: List<LinePoint> = emptyList(),
) {
    fun lengthMeters(): Double {
        var length = 0.0
        for (index in 1 until points.size) {
            length += Geodesy.distanceMeters(points[index - 1].lat, points[index - 1].lon, points[index].lat, points[index].lon)
        }
        if (closed && points.size > 2) {
            length += Geodesy.distanceMeters(points.last().lat, points.last().lon, points.first().lat, points.first().lon)
        }
        return length
    }

    companion object {
        const val MIN_POINTS = 2
        const val MAX_POINTS = 500
    }
}

// map layer
@Serializable
data class MapLayer(
    val id: String,
    val name: String,
    val visible: Boolean = true,
    val points: List<MapPoint> = emptyList(),
    val lines: List<MapLine> = emptyList(),
)

//entry in a map key
@Serializable
data class MapKeyEntry(
    val id: String,
    val icon: String = MarkerPalette.DEFAULT_ICON,
    val color: Long = MarkerPalette.DEFAULT_COLOR,
    val label: String = "",
    val text: String = "",
)

// zoom level and camera position
@Serializable
data class CameraPosition(val lat: Double, val lon: Double, val zoom: Double)

// a created map
@Serializable
data class MapDocument(
    val id: String,
    val name: String,
    val description: String = "",
    val createdAt: Long,
    val updatedAt: Long,
    val baseMapId: String = DEFAULT_BASE_MAP_ID,
    val layers: List<MapLayer> = emptyList(),
    val key: List<MapKeyEntry> = emptyList(),
    val camera: CameraPosition? = null,
    val activeLayerId: String? = null,
    val schemaVersion: Int = 1,
) {
    val pointCount: Int get() = layers.sumOf { it.points.size }

    val lineCount: Int get() = layers.sumOf { it.lines.size }

    // lines only came in v 2
    val requiredSchemaVersion: Int get() = if (layers.any { it.lines.isNotEmpty() }) 2 else 1

    fun layer(layerId: String): MapLayer? = layers.firstOrNull { it.id == layerId }

    fun locate(pointId: String): PointRef? {
        for (layer in layers) {
            val point = layer.points.firstOrNull { it.id == pointId } ?: continue
            return PointRef(layer, point)
        }
        return null
    }

    fun locateLine(lineId: String): LineRef? {
        for (layer in layers) {
            val line = layer.lines.firstOrNull { it.id == lineId } ?: continue
            return LineRef(layer, line)
        }
        return null
    }

    fun bounds(visibleOnly: Boolean = true): GeoBounds? = GeoBounds.of(
        layers.asSequence()
            .filter { !visibleOnly || it.visible }
            .flatMap { it.places() }
            .asIterable(),
    )

    fun summary(): MapSummary {
        val visibleLayers = layers.filter { it.visible }
        val visiblePoints = visibleLayers.flatMap { it.points }
        return MapSummary(
            id = id,
            name = name,
            description = description,
            createdAt = createdAt,
            updatedAt = updatedAt,
            baseMapId = baseMapId,
            layerCount = layers.size,
            pointCount = pointCount,
            lineCount = lineCount,
            camera = camera,
            bounds = bounds(),
            preview = visiblePoints.take(MapSummary.MAX_PREVIEW_POINTS).map { PreviewPoint(it.lat, it.lon, it.color, it.icon, it.label) },
            previewLines = visibleLayers.flatMap { it.lines }.take(MapSummary.MAX_PREVIEW_LINES).map(PreviewLine::of),
        )
    }

    companion object {
        const val DEFAULT_BASE_MAP_ID = "eox_2016_hybrid"
        const val DEFAULT_MAP_NAME = "Untitled map"
        const val DEFAULT_LAYER_NAME = "Untitled layer"

        const val MAX_NAME_LENGTH = 200
        const val MAX_DESCRIPTION_LENGTH = 20_000

        const val MAX_KEY_ENTRIES = 50
        const val MAX_KEY_TEXT_LENGTH = 100
    }
}

data class PointRef(val layer: MapLayer, val point: MapPoint)

data class LineRef(val layer: MapLayer, val line: MapLine)

fun MapLayer.places(): Sequence<Pair<Double, Double>> =
    points.asSequence().map { it.lat to it.lon } + lines.asSequence().flatMap { line -> line.points.asSequence().map { it.lat to it.lon } }

@Serializable
data class PreviewPoint(val lat: Double, val lon: Double, val color: Long, val icon: String, val label: String = "")

@Serializable
data class PreviewLine(val color: Long, val closed: Boolean = false, val path: List<Double> = emptyList()) {
    companion object {
        const val MAX_POINTS = 24
        
        fun of(line: MapLine): PreviewLine {
            val points = line.points
            val kept = if (points.size <= MAX_POINTS) points else List(MAX_POINTS) { points[it * (points.size - 1) / (MAX_POINTS - 1)] }
            return PreviewLine(line.color, line.closed, kept.flatMap { listOf(coarse(it.lat), coarse(it.lon)) })
        }

        private fun coarse(degrees: Double): Double = round(degrees * 100_000.0) / 100_000.0
    }
}

@Serializable
data class MapSummary(
    val id: String,
    val name: String,
    val description: String = "",
    val createdAt: Long,
    val updatedAt: Long,
    val baseMapId: String = MapDocument.DEFAULT_BASE_MAP_ID,
    val layerCount: Int = 0,
    val pointCount: Int = 0,
    val lineCount: Int = 0,
    val camera: CameraPosition? = null,
    val bounds: GeoBounds? = null,
    val preview: List<PreviewPoint> = emptyList(),
    val previewLines: List<PreviewLine> = emptyList(),
) {
    companion object {
        const val MAX_PREVIEW_POINTS = 80
        const val MAX_PREVIEW_LINES = 12
    }
}

object MarkerPalette {
    const val DEFAULT_COLOR: Long = 0xFF0288D1
    const val DEFAULT_ICON: String = "pin"

    const val SEARCH_RESULT_COLOR: Long = 0xFF0F9D58

    val colors: List<Long> = listOf(
        0xFFC2185B, 0xFFFF5252, 0xFFF57C00, 0xFFFBC02D, 0xFFFFEA00, 0xFFAFB42B, 0xFF7CB342, 0xFF0F9D58, 0xFF0097A7, 0xFF0288D1,
        0xFF880E4F, 0xFFA52714, 0xFFE65100, 0xFFF9A825, 0xFFFFD600, 0xFF817717, 0xFF558B2F, 0xFF097138, 0xFF006064, 0xFF01579B,
        0xFF3949AB, 0xFF1A237E, 0xFF9C27B0, 0xFF673AB7, 0xFF795548, 0xFF4E342E, 0xFFBDBDBD, 0xFF757575, 0xFF424242, 0xFF000000,
    )

    const val COLUMNS = 10
}
