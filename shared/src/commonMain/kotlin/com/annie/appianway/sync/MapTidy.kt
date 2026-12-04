package com.annie.appianway.sync

import com.annie.appianway.geo.Mercator
import com.annie.appianway.map.MarkerLabel
import com.annie.appianway.model.LinePoint
import com.annie.appianway.model.MapDocument
import com.annie.appianway.model.MapKeyEntry
import com.annie.appianway.model.MapLayer
import com.annie.appianway.model.MapLine
import com.annie.appianway.model.MapPoint
import com.annie.appianway.model.MarkerPalette
import com.annie.appianway.protocol.MapRules

//sterilizes a map from the server
object MapTidy {

    fun incoming(document: MapDocument): MapDocument {
        val layerIds = HashSet<String>()
        val pointIds = HashSet<String>()
        val lineIds = HashSet<String>()
        var changed = false
        val layers = ArrayList<MapLayer>(minOf(document.layers.size, MapRules.MAX_LAYERS))
        for (layer in document.layers) {
            if (layers.size >= MapRules.MAX_LAYERS || !MapRules.ID.matches(layer.id) || !layerIds.add(layer.id)) {
                changed = true
                continue
            }
            val points = ArrayList<MapPoint>(layer.points.size)
            var pointsChanged = false
            for (point in layer.points) {
                val tidy = point(point)
                if (tidy == null || !pointIds.add(tidy.id)) {
                    pointsChanged = true
                    continue
                }
                if (tidy !== point) pointsChanged = true
                points += tidy
            }
            val lines = ArrayList<MapLine>(layer.lines.size)
            var linesChanged = false
            for (line in layer.lines) {
                val tidy = line(line)
                if (tidy == null || !lineIds.add(tidy.id)) {
                    linesChanged = true
                    continue
                }
                if (tidy !== line) linesChanged = true
                lines += tidy
            }
            val name = text(layer.name, MapRules.MAX_NAME_LENGTH)
            if (pointsChanged || linesChanged || name != layer.name) {
                changed = true
                layers += layer.copy(name = name, points = if (pointsChanged) points else layer.points, lines = if (linesChanged) lines else layer.lines)
            } else {
                layers += layer
            }
        }
        val name = text(document.name, MapRules.MAX_NAME_LENGTH)
        val description = text(document.description, MapRules.MAX_DESCRIPTION_LENGTH)
        val baseMapId = document.baseMapId.takeIf { MapRules.ID.matches(it) } ?: MapDocument.DEFAULT_BASE_MAP_ID
        val key = key(document.key)
        if (!changed && name == document.name && description == document.description && baseMapId == document.baseMapId && key === document.key) return document
        return document.copy(name = name, description = description, baseMapId = baseMapId, layers = if (changed) layers else document.layers, key = key)
    }

    // map's key
    private fun key(key: List<MapKeyEntry>): List<MapKeyEntry> {
        val ids = HashSet<String>()
        var changed = false
        val entries = ArrayList<MapKeyEntry>(minOf(key.size, MapRules.MAX_KEY_ENTRIES))
        for (entry in key) {
            if (entries.size >= MapRules.MAX_KEY_ENTRIES || !MapRules.ID.matches(entry.id) || !ids.add(entry.id)) {
                changed = true
                continue
            }
            val icon = entry.icon.takeIf { MapRules.ID.matches(it) } ?: MarkerPalette.DEFAULT_ICON
            val label = MarkerLabel.clean(entry.label)
            val color = entry.color and 0xFFFFFFFFL
            val text = text(entry.text, MapRules.MAX_NAME_LENGTH)
            if (icon == entry.icon && label == entry.label && color == entry.color && text == entry.text) {
                entries += entry
            } else {
                changed = true
                entries += entry.copy(icon = icon, label = label, color = color, text = text)
            }
        }
        return if (changed) entries else key
    }

    private fun point(point: MapPoint): MapPoint? {
        if (!MapRules.ID.matches(point.id)) return null
        if (!point.lat.isFinite() || !point.lon.isFinite()) return null
        if (point.lat < -MapRules.MAX_LATITUDE || point.lat > MapRules.MAX_LATITUDE) return null
        if (point.lon < -MapRules.MAX_LONGITUDE || point.lon > MapRules.MAX_LONGITUDE) return null
        val lon = if (point.lon in -180.0..180.0) point.lon else Mercator.normalizeLon(point.lon)
        val name = text(point.name, MapRules.MAX_NAME_LENGTH)
        val description = text(point.description, MapRules.MAX_DESCRIPTION_LENGTH)
        val icon = point.icon.takeIf { MapRules.ID.matches(it) } ?: MarkerPalette.DEFAULT_ICON
        val label = MarkerLabel.clean(point.label)
        val color = point.color and 0xFFFFFFFFL
        if (lon == point.lon && name == point.name && description == point.description && icon == point.icon && label == point.label && color == point.color) return point
        return point.copy(lon = lon, name = name, description = description, icon = icon, label = label, color = color)
    }

    private fun line(line: MapLine): MapLine? {
        if (!MapRules.ID.matches(line.id)) return null
        val ids = HashSet<String>()
        val points = ArrayList<LinePoint>(minOf(line.points.size, MapRules.MAX_LINE_POINTS))
        var pointsChanged = false
        for (point in line.points) {
            val tidy = if (points.size < MapRules.MAX_LINE_POINTS) linePoint(point) else null
            if (tidy == null || !ids.add(tidy.id)) {
                pointsChanged = true
                continue
            }
            if (tidy !== point) pointsChanged = true
            points += tidy
        }
        if (points.size < MapLine.MIN_POINTS) return null
        val name = text(line.name, MapRules.MAX_NAME_LENGTH)
        val description = text(line.description, MapRules.MAX_DESCRIPTION_LENGTH)
        val color = line.color and 0xFFFFFFFFL
        if (!pointsChanged && name == line.name && description == line.description && color == line.color) return line
        return line.copy(name = name, description = description, color = color, points = if (pointsChanged) points else line.points)
    }

    private fun linePoint(point: LinePoint): LinePoint? {
        if (!MapRules.ID.matches(point.id)) return null
        if (!point.lat.isFinite() || !point.lon.isFinite()) return null
        if (point.lat < -MapRules.MAX_LATITUDE || point.lat > MapRules.MAX_LATITUDE) return null
        if (point.lon < -MapRules.MAX_LONGITUDE || point.lon > MapRules.MAX_LONGITUDE) return null
        val lon = if (point.lon in -180.0..180.0) point.lon else Mercator.normalizeLon(point.lon)
        val name = text(point.name, MapRules.MAX_NAME_LENGTH)
        if (lon == point.lon && name == point.name) return point
        return point.copy(lon = lon, name = name)
    }

    private fun text(text: String, maxLength: Int): String {
        val cut = if (text.length > maxLength) text.take(maxLength) else text
        return if (cut.any(::isNoText)) cut.filterNot(::isNoText) else cut
    }

    private fun isNoText(char: Char): Boolean = char.code < 0x20 && char != '\n' && char != '\t' && char != '\r' || char.code == 0x7f
}
