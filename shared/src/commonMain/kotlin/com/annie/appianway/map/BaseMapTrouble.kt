package com.annie.appianway.map

import com.annie.appianway.mapsource.MapSource

// Base map server errors
enum class BaseMapTrouble {
    Refused,
    NotImagery,
    Empty,
    Unreachable,
}

fun baseMapTrouble(source: MapSource, problems: List<LayerProblem>, online: Boolean?): BaseMapTrouble? =
    when (problems.firstOrNull { it.layer.id == source.id }?.problem) {
        TileProblem.Refused -> BaseMapTrouble.Refused
        TileProblem.NotImagery -> BaseMapTrouble.NotImagery
        TileProblem.NoImagery -> BaseMapTrouble.Empty.takeIf { source.minZoom == 0 }
        TileProblem.Unreachable -> BaseMapTrouble.Unreachable.takeIf { online == true }
        TileProblem.Offline, null -> null
    }
