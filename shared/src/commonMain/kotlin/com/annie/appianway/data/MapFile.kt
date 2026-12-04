package com.annie.appianway.data

import com.annie.appianway.geo.Mercator
import com.annie.appianway.geo.toFixed
import com.annie.appianway.map.MarkerIcons
import com.annie.appianway.mapsource.ImportedMapSources
import com.annie.appianway.model.LinePoint
import com.annie.appianway.model.MapDocument
import com.annie.appianway.model.MapKeyEntry
import com.annie.appianway.model.MapLayer
import com.annie.appianway.model.MapLine
import com.annie.appianway.model.MapPoint
import com.annie.appianway.model.MarkerPalette
import com.annie.appianway.util.newId
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Map file import and export. Format:
 * ```json
 * {
 *   "format": "appianway-map",
 *   "version": 2,
 *   "exported": "2026-11-25T09:30:00Z",
 *   "map": {
 *     "name": "Roman Holiday",
 *     "description": "Sights around Rome",
 *     "baseMap": "eox_2016_hybrid",
 *     "key": [
 *       {"icon": "museum", "color": "#F57C00", "text": "Museums and sights"},
 *       {"icon": "circle", "color": "#0288D1", "label": "7", "text": "Gates, by their number"}
 *     ],
 *     "layers": [
 *       {
 *         "name": "Sights",
 *         "visible": true,
 *         "points": [
 *           {"name": "Colosseum", "description": "", "lat": 41.8902, "lon": 12.4922, "color": "#F57C00", "icon": "museum"},
 *           {"name": "Gate 7", "description": "", "lat": 41.8899, "lon": 12.4915, "color": "#0288D1", "icon": "circle", "label": "7"}
 *         ],
 *         "lines": [
 *           {"name": "Via Sacra", "description": "", "color": "#C2185B", "points": [
 *             {"lat": 41.8925, "lon": 12.4853, "name": "Arch of Titus"},
 *             {"lat": 41.8919, "lon": 12.4868},
 *             {"lat": 41.8907, "lon": 12.4906}
 *           ]}
 *         ]
 *       }
 *     ]
 *   }
 * }
 * ```
 */
object MapFile {
    const val FORMAT = "appianway-map"
    const val VERSION = 2
    private const val VERSION_WITHOUT_LINES = 1
    const val EXTENSION = ".appianway.json"
    const val MAX_FILE_BYTES = 16 * 1024 * 1024

    // ------------writing---------------

    @OptIn(ExperimentalTime::class)
    fun encode(document: MapDocument, exportedAt: Long): String = buildString {
        append("{\n")
        append("  \"format\": ${quoted(FORMAT)},\n")
        append("  \"version\": ${if (document.lineCount > 0) VERSION else VERSION_WITHOUT_LINES},\n")
        append("  \"exported\": ${quoted(Instant.fromEpochMilliseconds(exportedAt).toString())},\n")
        append("  \"map\": {\n")
        append("    \"name\": ${quoted(document.name)},\n")
        append("    \"description\": ${quoted(document.description)},\n")
        if (!document.baseMapId.startsWith(ImportedMapSources.ID_PREFIX)) {
            append("    \"baseMap\": ${quoted(document.baseMapId)},\n") //note that base maps are decoupled from the map itself. this doesnt matter
        }
        if (document.key.isNotEmpty()) {
            append("    \"key\": [")
            document.key.forEachIndexed { index, entry ->
                append(if (index == 0) "\n" else ",\n")
                append("      {")
                append("\"icon\": ${quoted(entry.icon)}, ")
                append("\"color\": ${quoted(colorText(entry.color))}, ")
                if (entry.label.isNotEmpty()) append("\"label\": ${quoted(entry.label)}, ")
                append("\"text\": ${quoted(entry.text)}")
                append("}")
            }
            append("\n    ],\n")
        }
        append("    \"layers\": [")
        document.layers.forEachIndexed { layerIndex, layer ->
            append(if (layerIndex == 0) "\n" else ",\n")
            append("      {\n")
            append("        \"name\": ${quoted(layer.name)},\n")
            append("        \"visible\": ${layer.visible},\n")
            append("        \"points\": [")
            layer.points.forEachIndexed { pointIndex, point ->
                append(if (pointIndex == 0) "\n" else ",\n")
                append("          {")
                append("\"name\": ${quoted(point.name)}, ")
                append("\"description\": ${quoted(point.description)}, ")
                append("\"lat\": ${coordinate(point.lat)}, ")
                append("\"lon\": ${coordinate(point.lon)}, ")
                append("\"color\": ${quoted(colorText(point.color))}, ")
                append("\"icon\": ${quoted(point.icon)}")
                if (point.label.isNotEmpty()) append(", \"label\": ${quoted(point.label)}")
                append("}")
            }
            append(if (layer.points.isEmpty()) "]" else "\n        ]")
            if (layer.lines.isNotEmpty()) {
                append(",\n        \"lines\": [")
                layer.lines.forEachIndexed { lineIndex, line ->
                    append(if (lineIndex == 0) "\n" else ",\n")
                    append("          {")
                    append("\"name\": ${quoted(line.name)}, ")
                    append("\"description\": ${quoted(line.description)}, ")
                    append("\"color\": ${quoted(colorText(line.color))}, ")
                    if (line.closed) append("\"closed\": true, ")
                    append("\"points\": [")
                    line.points.forEachIndexed { pointIndex, point ->
                        append(if (pointIndex == 0) "\n" else ",\n")
                        append("            {\"lat\": ${coordinate(point.lat)}, \"lon\": ${coordinate(point.lon)}")
                        if (point.name.isNotEmpty()) append(", \"name\": ${quoted(point.name)}")
                        append("}")
                    }
                    append("\n          ]}")
                }
                append("\n        ]")
            }
            append("\n      }")
        }
        append(if (document.layers.isEmpty()) "]\n" else "\n    ]\n")
        append("  }\n")
        append("}\n")
    }

    fun fileName(mapName: String): String {
        val cleaned = buildString {
            for (char in mapName) append(if (char.code < 32 || char in FORBIDDEN_IN_FILE_NAMES) ' ' else char)
        }.replace(WHITESPACE, " ").trim().trim('.').take(MAX_FILE_NAME_LENGTH).trim()
        val base = when {
            cleaned.isEmpty() -> "Map"
            cleaned.uppercase() in RESERVED_FILE_NAMES -> "Map $cleaned"
            else -> cleaned
        }
        return base + EXTENSION
    }

    private fun quoted(text: String): String = JsonPrimitive(text).toString()

    private fun coordinate(value: Double): String {
        val text = value.toFixed(COORDINATE_DECIMALS)
        return if ('.' in text) text.trimEnd('0').trimEnd('.') else text
    }

    private fun colorText(color: Long): String {
        val argb = color and 0xFFFFFFFFL
        val alpha = (argb shr 24).toInt()
        val digits = if (alpha == 0xFF) 6 else 8
        return "#" + (if (digits == 6) argb and 0xFFFFFFL else argb).toString(16).uppercase().padStart(digits, '0')
    }

    // ------------reading----------------

    sealed interface Decoded {
        class Usable(private val document: MapDocument, val baseMapHint: String?, val skippedPoints: Int, val skippedLines: Int = 0) : Decoded {

            val pointCount: Int get() = document.pointCount

            val lineCount: Int get() = document.lineCount

            fun forDevice(hasBaseMap: (id: String) -> Boolean, defaultBaseMapId: String): MapDocument =
                document.copy(baseMapId = baseMapHint?.takeIf(hasBaseMap) ?: defaultBaseMapId)
        }

        class Rejected(val reason: String) : Decoded
    }

    fun decode(text: String, now: Long, createId: () -> String = ::newId): Decoded {
        val content = text.removePrefix("﻿").trim()
        if (content.isEmpty()) return Decoded.Rejected("The file is empty.")
        otherKindOfFile(content)?.let { return Decoded.Rejected(it) }

        val root = try {
            Json.parseToJsonElement(content) as? JsonObject
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } ?: return Decoded.Rejected(
            if (quoted(FORMAT) in content.take(500)) "$DAMAGED it is cut short, or was changed in a way that broke it."
            else "This is not a map exported from Appian Way. $EXPECTED",
        )

        if (root.text("format") != FORMAT) {
            val geoJson = root.text("type") in GEOJSON_TYPES
            return Decoded.Rejected(
                (if (geoJson) "This is a GeoJSON file, which Appian Way cannot import." else "This is a JSON file, but not a map exported from Appian Way.") +
                    " $EXPECTED",
            )
        }
        val version = (root["version"] as? JsonPrimitive)?.intOrNull
        if (version == null || version < 1) return Decoded.Rejected("$DAMAGED it does not say which version of the format it is in.")
        if (version > VERSION) {
            return Decoded.Rejected("This map was exported by a newer version of Appian Way than this one. Update the app, then import the file again.")
        }
        val map = root["map"] as? JsonObject ?: return Decoded.Rejected("$DAMAGED there is no map in it.")

        var skipped = 0
        var skippedLines = 0
        val layers = (map["layers"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.map { layer ->
            val points = ArrayList<MapPoint>()
            for (entry in (layer["points"] as? JsonArray).orEmpty()) {
                val point = (entry as? JsonObject)?.let { readPoint(it, numberInLayer = points.size + 1, createId) }
                if (point == null) skipped++ else points += point
            }
            val lines = ArrayList<MapLine>()
            for (entry in (layer["lines"] as? JsonArray).orEmpty()) {
                val line = (entry as? JsonObject)?.let { readLine(it, numberInLayer = lines.size + 1, createId) }
                if (line == null) skippedLines++ else lines += line
            }
            MapLayer(
                id = createId(),
                name = layer.text("name").orEmpty().trim().take(MAX_NAME_LENGTH).ifEmpty { MapDocument.DEFAULT_LAYER_NAME },
                visible = (layer["visible"] as? JsonPrimitive)?.booleanOrNull ?: true,
                points = points,
                lines = lines,
            )
        }

        val key = (map["key"] as? JsonArray).orEmpty()
            .mapNotNull { entry -> (entry as? JsonObject)?.let { readKeyEntry(it, createId) } }
            .take(MapDocument.MAX_KEY_ENTRIES)

        val document = MapDocument(
            id = createId(),
            name = map.text("name").orEmpty().trim().take(MAX_NAME_LENGTH).ifEmpty { MapDocument.DEFAULT_MAP_NAME },
            description = map.text("description").orEmpty().trim().take(MAX_DESCRIPTION_LENGTH),
            createdAt = now,
            updatedAt = now,
            key = key,
            layers = layers.ifEmpty { listOf(MapLayer(id = createId(), name = MapDocument.DEFAULT_LAYER_NAME)) },
            camera = null,
        )
        return Decoded.Usable(
            document,
            baseMapHint = map.text("baseMap")?.takeIf { IDENTIFIER.matches(it) },
            skippedPoints = skipped,
            skippedLines = skippedLines,
        )
    }

    // line containing 2 or more points
    private fun readLine(line: JsonObject, numberInLayer: Int, createId: () -> String): MapLine? {
        val points = ArrayList<LinePoint>()
        for (entry in (line["points"] as? JsonArray).orEmpty()) {
            if (points.size >= MapLine.MAX_POINTS) break
            val point = entry as? JsonObject ?: continue
            val lat = point.number("lat")?.takeIf { it in -90.0..90.0 } ?: continue
            val lon = point.number("lon")?.takeIf { it in -540.0..540.0 } ?: continue
            points += LinePoint(
                id = createId(),
                lat = lat,
                lon = if (lon in -180.0..180.0) lon else Mercator.normalizeLon(lon),
                name = point.text("name").orEmpty().trim().take(MAX_NAME_LENGTH),
            )
        }
        if (points.size < MapLine.MIN_POINTS) return null
        return MapLine(
            id = createId(),
            name = line.text("name").orEmpty().trim().take(MAX_NAME_LENGTH).ifEmpty { "Line $numberInLayer" },
            description = line.text("description").orEmpty().trim().take(MAX_DESCRIPTION_LENGTH),
            color = line.text("color")?.let(::parseColor) ?: MarkerPalette.DEFAULT_COLOR,
            closed = (line["closed"] as? JsonPrimitive)?.booleanOrNull ?: false,
            points = points,
        )
    }

    private fun readPoint(point: JsonObject, numberInLayer: Int, createId: () -> String): MapPoint? {
        val lat = point.number("lat")?.takeIf { it in -90.0..90.0 } ?: return null
        val lon = point.number("lon")?.takeIf { it in -540.0..540.0 } ?: return null
        val icon = point.text("icon")?.takeIf { IDENTIFIER.matches(it) } ?: MarkerPalette.DEFAULT_ICON
        return MapPoint(
            id = createId(),
            name = point.text("name").orEmpty().trim().take(MAX_NAME_LENGTH).ifEmpty { "Point $numberInLayer" },
            description = point.text("description").orEmpty().trim().take(MAX_DESCRIPTION_LENGTH),
            lat = lat,
            lon = if (lon in -180.0..180.0) lon else Mercator.normalizeLon(lon),
            color = point.text("color")?.let(::parseColor) ?: MarkerPalette.DEFAULT_COLOR,
            icon = icon,
            label = MarkerIcons.labelFor(icon, point.text("label").orEmpty()),
        )
    }

    private fun readKeyEntry(entry: JsonObject, createId: () -> String): MapKeyEntry? {
        val text = entry.text("text").orEmpty().replace(WHITESPACE, " ").trim().take(MapDocument.MAX_KEY_TEXT_LENGTH).trim()
        if (text.isEmpty()) return null
        val icon = entry.text("icon")?.takeIf { IDENTIFIER.matches(it) } ?: MarkerPalette.DEFAULT_ICON
        return MapKeyEntry(
            id = createId(),
            icon = icon,
            color = entry.text("color")?.let(::parseColor) ?: MarkerPalette.DEFAULT_COLOR,
            label = MarkerIcons.labelFor(icon, entry.text("label").orEmpty()),
            text = text,
        )
    }

    private fun parseColor(text: String): Long? {
        val hex = text.trim().removePrefix("#")
        if (hex.length != 6 && hex.length != 8) return null
        val value = hex.toLongOrNull(16) ?: return null
        return if (hex.length == 6) 0xFF000000L or value else value
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.number(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }

    private fun otherKindOfFile(content: String): String? {
        val start = content.take(2000).lowercase()
        return when {
            content.startsWith("PK\u0003\u0004") ->
                "This is a ZIP archive, not a map exported from Appian Way. $EXPECTED"
            "<custommapsource" in start || "<custommultilayermapsource" in start || "<customwmsmapsource" in start ->
                "This is a base map file (a map source). Open one of your maps and add it under Base map -> Import XML."
            "<kml" in start -> "This is a KML file, which Appian Way cannot import. $EXPECTED"
            "<gpx" in start -> "This is a GPX file, which Appian Way cannot import. $EXPECTED"
            start.startsWith("<!doctype html") || start.startsWith("<html") ->
                "This is a web page, not a map file."
            content.startsWith("<") -> "This is an XML file, not a map exported from Appian Way. $EXPECTED"
            !content.startsWith("{") -> "This is not a map exported from Appian Way. $EXPECTED"
            else -> null
        }
    }

    private const val EXPECTED = "Maps are imported from the files that Export makes; their names end in $EXTENSION."
    private const val DAMAGED = "This looks like a map exported from Appian Way, but the file is damaged:"

    private const val COORDINATE_DECIMALS = 7
    private const val MAX_FILE_NAME_LENGTH = 60

    private const val MAX_NAME_LENGTH = 200
    private const val MAX_DESCRIPTION_LENGTH = 20_000

    private const val FORBIDDEN_IN_FILE_NAMES = "\\/:*?\"<>|"
    private val WHITESPACE = Regex("\\s+")
    private val RESERVED_FILE_NAMES = setOf("CON", "PRN", "AUX", "NUL") + (1..9).flatMap { listOf("COM$it", "LPT$it") }

    private val IDENTIFIER = Regex("[A-Za-z0-9_-]{1,64}")
    private val GEOJSON_TYPES = setOf("FeatureCollection", "Feature", "GeometryCollection", "Point", "MultiPoint", "LineString", "Polygon")
}
