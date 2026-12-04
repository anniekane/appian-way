package com.annie.appianway.offline

import com.annie.appianway.map.TileKey
import com.annie.appianway.mapsource.MapSource
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToLong

// download space est to show user
data class OfflineEstimate(
    val tiles: TileCount,
    val bytes: Long,
    val measured: Boolean,
)

class OfflineEstimator(private val http: () -> HttpClient, private val layerOf: (layerId: String) -> MapSource?) {

    private val weighed = LinkedHashMap<TileKey, Long>()

    fun rough(plan: OfflinePlan): OfflineEstimate = estimate(plan, emptyMap())

    suspend fun measure(plan: OfflinePlan): OfflineEstimate {
        val averages = withTimeoutOrNull(SAMPLING_TIMEOUT_MILLIS) {
            coroutineScope {
                plan.layers.map { layer ->
                    async {
                        val source = layerOf(layer.layerId) ?: return@async layer.layerId to emptyMap()
                        val levels = layer.levels.sortedDescending().take(LEVELS_SAMPLED)
                        val perLevel = levels.map { z ->
                            async { z to plan.samples(layer.layerId, z, SAMPLES_PER_LEVEL).mapNotNull { weigh(source, it) } }
                        }.awaitAll()
                        layer.layerId to perLevel.filter { it.second.isNotEmpty() }.associate { (z, weights) -> z to weights.average() }
                    }
                }.awaitAll().toMap()
            }
        }
        return estimate(plan, averages.orEmpty())
    }

    private fun estimate(plan: OfflinePlan, averages: Map<String, Map<Int, Double>>): OfflineEstimate {
        var bytes = 0.0
        var measured = plan.layers.isNotEmpty()
        for (layer in plan.layers) {
            val known = averages[layer.layerId].orEmpty()
            if (known.isEmpty()) measured = false
            val typical = typicalBytes(layerOf(layer.layerId)).toDouble()
            for (z in layer.allLevels) {
                val perTile = known[z] ?: known.minByOrNull { abs(it.key - z) }?.value ?: typical
                bytes += plan.count(layer, z).tiles * perTile
            }
        }
        return OfflineEstimate(plan.tileCount, bytes.roundToLong(), measured)
    }

    private suspend fun weigh(source: MapSource, key: TileKey): Long? {
        weighed[key]?.let { return it }
        val weight = try {
            val response = http().get(source.tileUrl(key.z, key.x, key.y))
            when (response.status.value) {
                200 -> OfflineMaps.onDisk(response.bodyAsBytes().size.toLong())
                204, 400, 404, 410 -> 0L
                else -> null
            }
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        } catch (e: Throwable) {
            null
        } ?: return null
        weighed[key] = weight
        if (weighed.size > MAX_REMEMBERED) weighed.remove(weighed.keys.first())
        return weight
    }

    companion object {
        private const val LEVELS_SAMPLED = 3
        private const val SAMPLES_PER_LEVEL = 3
        private const val SAMPLING_TIMEOUT_MILLIS = 8_000L
        private const val MAX_REMEMBERED = 600

        internal fun typicalBytes(layer: MapSource?): Long = OfflineMaps.onDisk(
            when {
                layer?.isOverlay == true -> 6_000L
                layer?.tileType == "jpg" || layer?.tileType == "jpeg" -> 18_000L
                else -> 24_000L
            },
        )
    }
}
