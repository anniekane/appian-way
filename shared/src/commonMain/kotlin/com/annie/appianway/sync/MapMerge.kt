package com.annie.appianway.sync

import com.annie.appianway.map.MarkerIcons
import com.annie.appianway.mapsource.ImportedMapSources
import com.annie.appianway.model.LinePoint
import com.annie.appianway.model.MapDocument
import com.annie.appianway.model.MapKeyEntry
import com.annie.appianway.model.MapLayer
import com.annie.appianway.model.MapLine
import com.annie.appianway.model.MapPoint

// map data between device and server
object MapMerge {

    // same map?
    fun sameContent(a: MapDocument, b: MapDocument): Boolean {
        if (a.name != b.name || a.description != b.description || a.key != b.key || a.layers.size != b.layers.size) return false
        for (index in a.layers.indices) {
            val one = a.layers[index]
            val other = b.layers[index]
            if (one.id != other.id || one.name != other.name || one.points != other.points || one.lines != other.lines) return false
        }
        return true
    }

    // map data from device to server
    fun forServer(document: MapDocument): MapDocument = document.copy(
        baseMapId = document.baseMapId.takeUnless { it.startsWith(ImportedMapSources.ID_PREFIX) } ?: MapDocument.DEFAULT_BASE_MAP_ID,
        layers = document.layers.map { if (it.visible) it else it.copy(visible = true) },
        camera = null,
        activeLayerId = null,
        schemaVersion = document.requiredSchemaVersion,
    )

    // map data from server to device
    fun forDevice(remote: MapDocument, hasBaseMap: (id: String) -> Boolean, defaultBaseMapId: String): MapDocument =
        forServer(remote).copy(baseMapId = remote.baseMapId.takeIf(hasBaseMap) ?: defaultBaseMapId)

    // merges map changes here and from elsewhere
    fun merge(base: MapDocument?, local: MapDocument, remote: MapDocument): MapDocument {
        val basePoints = base?.placed().orEmpty()
        val localPoints = local.placed()
        val remotePoints = remote.placed()

        //points
        val points = LinkedHashMap<String, Placed>()
        for (id in localPoints.keys + remotePoints.keys) {
            val was = basePoints[id]
            val here = localPoints[id]
            val there = remotePoints[id]
            val merged = when {
                here != null && there != null -> mergePoint(was, here, there)
                here != null -> here.takeUnless { was != null && here == was }
                else -> there!!.takeUnless { was != null && there == was }
            }
            if (merged != null) points[id] = merged
        }

        // lines
        val baseLines = base?.drawn().orEmpty()
        val localLines = local.drawn()
        val remoteLines = remote.drawn()
        val lines = LinkedHashMap<String, Drawn>()
        for (id in localLines.keys + remoteLines.keys) {
            val was = baseLines[id]
            val here = localLines[id]
            val there = remoteLines[id]
            val merged = when {
                here != null && there != null -> mergeLine(was, here, there)
                here != null -> here.takeUnless { was != null && here == was }
                else -> there!!.takeUnless { was != null && there == was }
            }
            if (merged != null) lines[id] = merged
        }

        // layers
        val baseLayers = base?.layers.orEmpty().associateBy { it.id }
        val localLayers = local.layers.associateBy { it.id }
        val remoteLayers = remote.layers.associateBy { it.id }
        val inUse = points.values.mapTo(HashSet()) { it.layerId }
        lines.values.mapTo(inUse) { it.layerId }
        val layers = LinkedHashMap<String, MapLayer>()
        for (id in localLayers.keys + remoteLayers.keys) {
            val was = baseLayers[id]
            val here = localLayers[id]
            val there = remoteLayers[id]
            val kept = when {
                here != null && there != null -> true
                here != null -> was == null || here.name != was.name || id in inUse
                else -> was == null || there!!.name != was.name || id in inUse
            }
            if (!kept) continue
            layers[id] = MapLayer(
                id = id,
                name = if (here != null && there != null) pick(was?.name, here.name, there.name) else (here ?: there)!!.name,
                visible = here?.visible ?: true,
            )
        }

        // ordering
        val layerOrder = mergeOrder(base?.layers.orEmpty().map { it.id }, local.layers.map { it.id }, remote.layers.map { it.id }, layers.keys)
        val pointsOfLayer = HashMap<String, MutableSet<String>>()
        for ((id, placed) in points) pointsOfLayer.getOrPut(placed.layerId) { LinkedHashSet() } += id
        val linesOfLayer = HashMap<String, MutableSet<String>>()
        for ((id, drawn) in lines) linesOfLayer.getOrPut(drawn.layerId) { LinkedHashSet() } += id
        val mergedLayers = layerOrder.map { layerId ->
            val members = pointsOfLayer[layerId].orEmpty()
            val order = mergeOrder(
                base?.layer(layerId)?.points.orEmpty().map { it.id },
                local.layer(layerId)?.points.orEmpty().map { it.id },
                remote.layer(layerId)?.points.orEmpty().map { it.id },
                members,
            )
            val lineOrder = mergeOrder(
                base?.layer(layerId)?.lines.orEmpty().map { it.id },
                local.layer(layerId)?.lines.orEmpty().map { it.id },
                remote.layer(layerId)?.lines.orEmpty().map { it.id },
                linesOfLayer[layerId].orEmpty(),
            )
            layers.getValue(layerId).copy(points = order.map { points.getValue(it).point }, lines = lineOrder.map { lines.getValue(it).line })
        }

        return local.copy(
            name = pick(base?.name, local.name, remote.name),
            description = pick(base?.description ?: NOT_SET, local.description, remote.description),
            layers = mergedLayers,
            key = mergeKey(base?.key.orEmpty(), local.key, remote.key),
            createdAt = minOf(local.createdAt, remote.createdAt),
            updatedAt = maxOf(local.updatedAt, remote.updatedAt),
            schemaVersion = maxOf(local.schemaVersion, remote.schemaVersion),
        )
    }

    // current map with its details
    fun withDetails(current: MapDocument, opened: MapDocument, name: String, description: String, key: List<MapKeyEntry>): MapDocument {
        val newName = pick(opened.name, name.trim().ifEmpty { MapDocument.DEFAULT_MAP_NAME }, current.name)
        val newDescription = pick(opened.description, description.trim(), current.description)
        val newKey = if (key == opened.key) current.key else mergeKey(opened.key, key, current.key)
        if (newName == current.name && newDescription == current.description && newKey == current.key) return current
        return current.copy(name = newName, description = newDescription, key = newKey)
    }

    private fun mergeKey(base: List<MapKeyEntry>, local: List<MapKeyEntry>, remote: List<MapKeyEntry>): List<MapKeyEntry> {
        if (local == remote) return local
        val was = base.byId()
        val here = local.byId()
        val there = remote.byId()
        val entries = LinkedHashMap<String, MapKeyEntry>()
        for (id in here.keys + there.keys) {
            val before = was[id]
            val mine = here[id]
            val theirs = there[id]
            val merged = when {
                mine != null && theirs != null -> {
                    val icon = pick(before?.icon, mine.icon, theirs.icon)
                    val label = pick(before?.label, mine.label, theirs.label)
                    MapKeyEntry(
                        id = id,
                        icon = icon,
                        color = pick(before?.color, mine.color, theirs.color),
                        label = fitted(icon, label, mine.icon to mine.label, theirs.icon to theirs.label),
                        text = pick(before?.text, mine.text, theirs.text),
                    )
                }
                mine != null -> mine.takeUnless { before != null && mine == before }
                else -> theirs!!.takeUnless { before != null && theirs == before }
            }
            if (merged != null) entries[id] = merged
        }
        return mergeOrder(base.map { it.id }, local.map { it.id }, remote.map { it.id }, entries.keys).map(entries::getValue)
    }

    private fun List<MapKeyEntry>.byId(): Map<String, MapKeyEntry> {
        val byId = LinkedHashMap<String, MapKeyEntry>()
        for (entry in this) if (entry.id !in byId) byId[entry.id] = entry
        return byId
    }

    private data class Placed(val point: MapPoint, val layerId: String)

    private fun MapDocument.placed(): Map<String, Placed> {
        val placed = LinkedHashMap<String, Placed>()
        for (layer in layers) for (point in layer.points) if (point.id !in placed) placed[point.id] = Placed(point, layer.id)
        return placed
    }

    private fun mergePoint(was: Placed?, here: Placed, there: Placed): Placed {
        val base = was?.point
        val local = here.point
        val remote = there.point
        val position = pick(base?.let { it.lat to it.lon }, local.lat to local.lon, remote.lat to remote.lon)
        val icon = pick(base?.icon, local.icon, remote.icon)
        val label = pick(base?.label, local.label, remote.label)
        return Placed(
            point = MapPoint(
                id = local.id,
                name = pick(base?.name, local.name, remote.name),
                description = pick(base?.description ?: NOT_SET, local.description, remote.description),
                lat = position.first,
                lon = position.second,
                color = pick(base?.color, local.color, remote.color),
                icon = icon,
                label = fitted(icon, label, local.icon to local.label, remote.icon to remote.label),
            ),
            layerId = pick(was?.layerId, here.layerId, there.layerId),
        )
    }

    private data class Drawn(val line: MapLine, val layerId: String)

    private fun MapDocument.drawn(): Map<String, Drawn> {
        val drawn = LinkedHashMap<String, Drawn>()
        for (layer in layers) for (line in layer.lines) if (line.id !in drawn) drawn[line.id] = Drawn(line, layer.id)
        return drawn
    }

    private fun mergeLine(was: Drawn?, here: Drawn, there: Drawn): Drawn {
        val base = was?.line
        val local = here.line
        val remote = there.line
        return Drawn(
            line = MapLine(
                id = local.id,
                name = pick(base?.name, local.name, remote.name),
                description = pick(base?.description ?: NOT_SET, local.description, remote.description),
                color = pick(base?.color, local.color, remote.color),
                closed = pick(base?.closed, local.closed, remote.closed),
                points = mergeLinePoints(base?.points.orEmpty(), local.points, remote.points),
            ),
            layerId = pick(was?.layerId, here.layerId, there.layerId),
        )
    }

    // the points of one line
    private fun mergeLinePoints(base: List<LinePoint>, local: List<LinePoint>, remote: List<LinePoint>): List<LinePoint> {
        if (local == remote) return local
        val was = base.pointsById()
        val here = local.pointsById()
        val there = remote.pointsById()
        val merged = LinkedHashMap<String, LinePoint>()
        for (id in here.keys + there.keys) {
            val before = was[id]
            val mine = here[id]
            val theirs = there[id]
            val point = when {
                mine != null && theirs != null -> {
                    val position = pick(before?.let { it.lat to it.lon }, mine.lat to mine.lon, theirs.lat to theirs.lon)
                    LinePoint(id = id, lat = position.first, lon = position.second, name = pick(before?.name ?: NOT_SET, mine.name, theirs.name))
                }
                mine != null -> mine.takeUnless { before != null && mine == before }
                else -> theirs!!.takeUnless { before != null && theirs == before }
            }
            if (point != null) merged[id] = point
        }
        if (merged.size < MapLine.MIN_POINTS) return local
        return mergeOrder(base.map { it.id }, local.map { it.id }, remote.map { it.id }, merged.keys).map(merged::getValue)
    }

    private fun List<LinePoint>.pointsById(): Map<String, LinePoint> {
        val byId = LinkedHashMap<String, LinePoint>()
        for (point in this) if (point.id !in byId) byId[point.id] = point
        return byId
    }

    private const val NOT_SET = ""

    private fun fitted(icon: String, label: String, local: Pair<String, String>, remote: Pair<String, String>): String =
        if (icon to label == local || icon to label == remote) label else MarkerIcons.labelFor(icon, label)

    private fun <T> pick(base: T?, local: T, remote: T): T = if (local == base) remote else local

    private fun mergeOrder(base: List<String>, local: List<String>, remote: List<String>, members: Set<String>): List<String> {
        val localSet = local.toSet()
        val remoteSet = remote.toSet()
        val baseSet = base.toSet()
        val localRearranged = local.filter { it in baseSet } != base.filter { it in localSet }
        val remoteRearranged = remote.filter { it in baseSet } != base.filter { it in remoteSet }
        val (leading, following) = if (remoteRearranged && !localRearranged) remote to local else local to remote

        val led = leading.filter { it in members }
        val placed = led.toHashSet()
        val newcomers = HashMap<String?, MutableList<String>>()
        val added = HashSet<String>()
        var neighbor: String? = null
        for (id in following) {
            if (id in placed) {
                neighbor = id
            } else if (id in members && added.add(id)) {
                newcomers.getOrPut(neighbor) { ArrayList() } += id
            }
        }
        val order = ArrayList<String>(members.size)
        newcomers[null]?.let(order::addAll)
        for (id in led) {
            order += id
            newcomers[id]?.let(order::addAll)
        }
        val ordered = order.toHashSet()
        for (id in members) if (id !in ordered) order += id
        return order
    }
}
