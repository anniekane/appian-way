package com.annie.appianway.offline

import com.annie.appianway.map.TileKey
import com.annie.appianway.map.TileLoader
import com.annie.appianway.mapsource.MapSource
import kotlinx.serialization.Serializable
import kotlin.math.min

// base map layer(s) downloaded
@Serializable
data class OfflineLayer(
    val layerId: String,
    val levels: List<Int>,
    val worldLevels: List<Int> = emptyList(),
) {
    val allLevels: List<Int> get() = (levels + worldLevels).distinct().sorted()
}

@Serializable
data class OfflineMap(val sourceId: String, val name: String, val layers: List<OfflineLayer>) {
    companion object {
        fun of(source: MapSource, minZoom: Int, maxZoom: Int): OfflineMap = OfflineMap(
            sourceId = source.id,
            name = source.name,
            layers = source.layers.map { layer ->
                OfflineLayer(
                    layerId = layer.id,
                    levels = levelsShown(layer, minZoom, maxZoom),
                    worldLevels = if (layer.isOverlay) emptyList() else (layer.minZoom..min(TileLoader.PINNED_MAX_ZOOM, layer.maxZoom)).toList(),
                )
            },
        )

        // zoom range
        fun levelsShown(layer: MapSource, minZoom: Int, maxZoom: Int): List<Int> =
            (minZoom..maxZoom).filter { it >= layer.minZoom }.map { min(it, layer.maxZoom) }.distinct()
    }
}

//downloads: an area and parts of layer(s) to keep
class OfflinePlan(val area: OfflineArea, val layers: List<OfflineLayer>) {

    val coverage = TileCoverage(area.toWorldOutline())

    val levels: List<Int> = layers.flatMap { it.allLevels }.distinct().sorted()

    private val areaCounts = HashMap<Int, TileCount>()

    private fun areaCount(z: Int): TileCount = areaCounts.getOrPut(z) { coverage.tileCount(z) }

    fun count(layer: OfflineLayer, z: Int): TileCount = when (z) {
        in layer.worldLevels -> TileCount(1L shl (2 * z))
        in layer.levels -> areaCount(z)
        else -> TileCount.None
    }

    fun count(layer: OfflineLayer): TileCount = layer.allLevels.fold(TileCount.None) { sum, z -> sum + count(layer, z) }

    val tileCount: TileCount by lazy { layers.fold(TileCount.None) { sum, layer -> sum + count(layer) } }

    fun tiles(): Sequence<TileKey> = sequence {
        for (z in levels) {
            val n = 1 shl z
            val ofWorld = layers.filter { z in it.worldLevels }
            for (layer in ofWorld) {
                for (y in 0 until n) for (x in 0 until n) yield(TileKey(layer.layerId, z, x, y))
            }
            val ofArea = layers.filter { z in it.levels && z !in it.worldLevels }
            if (ofArea.isEmpty()) continue
            for (y in coverage.rows(z)) {
                val spans = coverage.spans(z, y)
                for (layer in ofArea) {
                    for (span in spans) for (x in span) yield(TileKey(layer.layerId, z, x.mod(n), y))
                }
            }
        }
    }

    // is tile part of download
    fun contains(key: TileKey): Boolean = layers.any { layer ->
        layer.layerId == key.sourceId && (key.z in layer.worldLevels || (key.z in layer.levels && coverage.contains(key.z, key.x, key.y)))
    }

    // up to count tiles of level z over an area, so can test a layer in that region to ensure tiles are served without checking the whole area
    fun samples(layerId: String, z: Int, count: Int): List<TileKey> {
        val n = 1 shl z
        val rows = coverage.rows(z)
        val height = rows.last - rows.first + 1
        val picked = LinkedHashSet<TileKey>()
        for (index in 1..count) {
            val y = rows.first + (height.toLong() * index / (count + 1)).toInt().coerceAtMost(height - 1)
            val span = coverage.spans(z, y).maxByOrNull { it.last - it.first } ?: continue
            val width = span.last - span.first + 1
            val across = when (index % 3) {
                1 -> width / 2
                2 -> width / 4
                else -> width * 3 / 4
            }
            picked += TileKey(layerId, z, (span.first + across).mod(n), y)
        }
        return picked.toList()
    }

    companion object {
        const val MAX_TILES = 200_000L
    }
}
