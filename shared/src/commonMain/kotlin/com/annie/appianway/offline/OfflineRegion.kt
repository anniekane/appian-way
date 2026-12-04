package com.annie.appianway.offline

import kotlinx.serialization.Serializable

//download state
@Serializable
enum class OfflineState {
    Queued,

    Downloading,

    Waiting,

    Paused,

    Failed,

    Complete,

    Removing,
}

// area that's downloading/downloaded
@Serializable
data class OfflineRegion(
    val id: String,
    val name: String,
    val area: OfflineArea,
    val minZoom: Int,
    val maxZoom: Int,
    val maps: List<OfflineMap>,
    val state: OfflineState = OfflineState.Queued,
    val tileCount: Long = 0,
    val tilesStored: Long = 0,
    val bytes: Long = 0,
    val problem: String? = null,
) {
    val layers: List<OfflineLayer> get() = maps.flatMap { it.layers }

    fun plan(): OfflinePlan = OfflinePlan(area, layers)

    val progress: Float
        get() = if (tileCount <= 0) 0f else (tilesStored.toDouble() / tileCount).toFloat().coerceIn(0f, 1f)

    val unfinished: Boolean
        get() = state != OfflineState.Complete && state != OfflineState.Removing

    val active: Boolean
        get() = state == OfflineState.Queued || state == OfflineState.Downloading || state == OfflineState.Waiting
}
