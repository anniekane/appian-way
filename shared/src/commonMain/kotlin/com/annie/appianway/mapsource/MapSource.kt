package com.annie.appianway.mapsource

// what the app uses of one customMapSource MOBAC style xml file
data class MapSource(
    val id: String,
    val name: String,
    val urlTemplate: String,
    val minZoom: Int = DEFAULT_MIN_ZOOM,
    val maxZoom: Int = DEFAULT_MAX_ZOOM,
    val tileType: String = "png",
    val serverParts: List<String> = emptyList(),
    val invertYCoordinate: Boolean = false,
    val backgroundColor: Long = 0xFF000000,
    val imported: Boolean = false,
    val overlays: List<MapSource> = emptyList(),
    val opacity: Float = 1f,
    val isOverlay: Boolean = false,
    val layerName: String = name,
    val attribution: String = "",
    val attributionLinks: List<String> = emptyList(),
    val viewableTo: Int? = null,
) {
    val layers: List<MapSource> = if (overlays.isEmpty()) listOf(this) else listOf(this) + overlays

    val shallowestZoom: Int get() = layers.minOf { it.minZoom }
    val deepestZoom: Int get() = layers.maxOf { it.maxZoom }

    val deepestView: Int get() = maxOf(deepestZoom, viewableTo ?: 0)

    fun showsAt(zoom: Double): Boolean = zoom + 1e-6 >= minZoom

    val credits: List<MapCredit>
        get() = layers.filter { it.attribution.isNotBlank() }.map { MapCredit(it.attribution, it.attributionLinks) }

    val host: String
        get() = urlTemplate
            .substringAfter("://")
            .substringBefore('/').substringBefore('?').substringBefore('#')
            .substringAfterLast('@')
            .replace(SERVER_PART, serverParts.firstOrNull().orEmpty())

    fun tileUrl(z: Int, x: Int, y: Int): String {
        val requestY = if (invertYCoordinate) (1 shl z) - 1 - y else y
        var url = urlTemplate
            .replace(X, x.toString())
            .replace(Y, requestY.toString())
            .replace(Z, z.toString())
        if (url.contains(Q)) url = url.replace(Q, quadKey(z, x, requestY))
        if (url.contains(SERVER_PART) && serverParts.isNotEmpty()) {
            url = url.replace(SERVER_PART, serverParts[(x + y).mod(serverParts.size)])
        }
        return url
    }

    companion object {
        const val TILE_SIZE = 256
        const val DEFAULT_MIN_ZOOM = 0
        const val DEFAULT_MAX_ZOOM = 18
        const val MAX_SUPPORTED_ZOOM = 24

        internal const val X = "{\$x}"
        internal const val Y = "{\$y}"
        internal const val Z = "{\$z}"
        internal const val Q = "{\$q}"
        internal const val SERVER_PART = "{\$serverpart}"

        fun quadKey(z: Int, x: Int, y: Int): String {
            val sb = StringBuilder(z)
            for (i in z downTo 1) {
                val mask = 1 shl (i - 1)
                var digit = 0
                if (x and mask != 0) digit += 1
                if (y and mask != 0) digit += 2
                sb.append(digit)
            }
            return sb.toString()
        }
    }
}

data class MapCredit(val text: String, val links: List<String> = emptyList())

class MapSourceFormatException(message: String) : Exception(message)

// reads MOBAC style customMapSource documents and customMultiLayerMapSource documents
object MobacMapSourceParser {

    class Result(
        val source: MapSource,
        val declaredName: String?,
        val upgradedToHttps: Boolean,
    ) {
        val layerNames: List<String> get() = source.layers.map { it.layerName }
    }

    fun parse(xml: String, id: String): MapSource = read(xml, id).source

    fun read(xml: String, id: String): Result {
        val text = xml.removePrefix("﻿").trim()
        if (text.isEmpty()) fail("The file is empty.")
        otherKindOfFile(text)?.let { fail(it) }
        val root = try {
            SimpleXml.parse(text)
        } catch (e: XmlParseException) {
            fail("The file is not well-formed XML: ${e.message}.")
        }
        return when (val kind = root.name.lowercase()) {
            "custommapsource" -> readTileSource(root, id)
            "custommultilayermapsource" -> readMultiLayer(root, id)
            "customwmsmapsource" ->
                fail("This file describes a WMS map service (<${root.name}>). Only tile sources (<customMapSource>) can be used at the moment.")
            "localtilefiles", "localtilesqlite", "localtilezip", "localimagefile" ->
                fail("This file points to maps stored on a computer (<${root.name}>). Only online tile sources (<customMapSource>) can be used.")
            "kml" -> fail("This is a KML file (places and shapes), not a map source. $EXPECTED")
            "gpx" -> fail("This is a GPX file (tracks and waypoints), not a map source. $EXPECTED")
            else -> fail(
                if (kind == "cloudmade") "This file is a <${root.name}> source, which is not supported; only <customMapSource> is."
                else "This is an XML file, but not a map source: it contains <${root.name}> where <customMapSource> was expected.",
            )
        }
    }

    private fun readMultiLayer(root: XmlElement, id: String): Result {
        val elements = root.child("layers")?.children.orEmpty()
        if (elements.isEmpty()) fail("This multi-layer file lists no layers: its <layers> element is missing or empty.")
        if (elements.size > MAX_LAYERS) fail("This file combines ${elements.size} map layers; at most $MAX_LAYERS can be used.")

        val alphaText = root.childText("layersAlpha")
        val alphas = alphaText?.split(Regex("\\s+"))?.filter { it.isNotEmpty() }?.map { value ->
            value.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
                ?: fail("<layersAlpha> must be a list of numbers between 0 and 1, but the file says “${alphaText.take(30)}”.")
        }.orEmpty()

        val layers = elements.mapIndexed { index, element ->
            val number = index + 1
            when (element.name.lowercase()) {
                "custommapsource" -> try {
                    readTileSource(element, if (index == 0) id else "$id$LAYER_ID_SEPARATOR$index")
                } catch (e: MapSourceFormatException) {
                    val called = element.childText("name")?.let { " (“${it.take(40)}”)" }.orEmpty()
                    fail("Layer $number$called of this file cannot be used. ${e.message}")
                }
                "customwmsmapsource" ->
                    fail("Layer $number of this file is a WMS map service (<${element.name}>). Only tile layers (<customMapSource>) can be used at the moment.")
                "mapsource" ->
                    fail("Layer $number of this file refers to a map that is built into another program (<${element.name}>), which is not available here.")
                "localtilefiles", "localtilesqlite", "localtilezip", "localimagefile" ->
                    fail("Layer $number of this file points to maps stored on a computer (<${element.name}>). Only online tile layers (<customMapSource>) can be used.")
                else -> fail("Layer $number of this file is a <${element.name}>, which is not supported; only <customMapSource> layers are.")
            }
        }

        val names = layers.mapIndexed { index, layer -> layer.declaredName ?: "Layer ${index + 1}" }
        val declaredName = root.childText("name")
        val mapName = declaredName ?: id
        val bottom = layers.first().source
        val source = bottom.copy(
            name = mapName,
            layerName = if (layers.size > 1) names.first() else mapName,
            backgroundColor = parseColor(root.childText("backgroundColor")) ?: 0xFF000000,
            attribution = bottom.attribution.ifBlank { credit(root) },
            attributionLinks = bottom.attributionLinks.ifEmpty { creditLinks(root) },
            opacity = alphas.getOrElse(0) { 1f },
            overlays = layers.drop(1).mapIndexed { index, layer ->
                val layerName = names[index + 1]
                layer.source.copy(name = layerName, layerName = layerName, isOverlay = true, opacity = alphas.getOrElse(index + 1) { 1f })
            },
        )
        return Result(source, declaredName, upgradedToHttps = layers.any { it.upgradedToHttps })
    }

    private fun readTileSource(root: XmlElement, id: String): Result {
        val declaredUrl = root.childText("url")?.let(SimpleXml::decodeEntities)?.trim()
            ?: fail("There is no <url> — the address the map tiles are downloaded from.")
        val insecure = declaredUrl.startsWith("http://", ignoreCase = true)
        if (!insecure && !declaredUrl.startsWith("https://", ignoreCase = true)) {
            fail("The tile address in <url> must start with https:// — the file says “${declaredUrl.take(60)}”.")
        }
        var address = declaredUrl.substringAfter("://")
        if (insecure) {
            val server = address.substringBefore('/').substringBefore('?')
            if (server.endsWith(":80")) address = server.removeSuffix(":80") + address.substring(server.length)
        }
        val url = "https://$address"

        val serverParts = root.childText("serverParts")?.split(Regex("\\s+"))?.filter { it.isNotEmpty() } ?: emptyList()
        val positional = url.contains(MapSource.X) && url.contains(MapSource.Y) && url.contains(MapSource.Z)
        if (!positional && !url.contains(MapSource.Q)) {
            fail("The tile address in <url> does not say which tile to load: it needs the placeholders {\$x}, {\$y} and {\$z} (or {\$q}).")
        }
        if (url.contains(MapSource.SERVER_PART) && serverParts.isEmpty()) {
            fail("The tile address uses {\$serverpart}, but the file has no <serverParts> to fill it in with.")
        }
        PLACEHOLDER.findAll(url).map { it.value }.firstOrNull { it !in KNOWN_PLACEHOLDERS }?.let { unknown ->
            fail("The tile address uses the placeholder $unknown, which is not supported. The ones that are: {\$x}, {\$y}, {\$z}, {\$q} and {\$serverpart}.")
        }
        if (url.substringAfter("://").substringBefore('/').substringBefore('?').substringAfterLast('@').isBlank()) {
            fail("The tile address in <url> has no server name.")
        }

        root.childText("coordinatesystem")?.let { crs ->
            val code = crs.substringAfter(':', crs).trim()
            if (code != "3857" && code != "900913") {
                fail("This source uses the coordinate system $crs. Only Web Mercator (EPSG:3857), the usual one for online maps, is supported.")
            }
        }

        val minZoom = (root.intChild("minZoom") ?: MapSource.DEFAULT_MIN_ZOOM).coerceIn(0, MapSource.MAX_SUPPORTED_ZOOM)
        val maxZoom = (root.intChild("maxZoom") ?: MapSource.DEFAULT_MAX_ZOOM).coerceIn(0, MapSource.MAX_SUPPORTED_ZOOM)
        if (minZoom > maxZoom) fail("<minZoom> ($minZoom) is greater than <maxZoom> ($maxZoom).")

        val declaredName = root.childText("name")
        val source = MapSource(
            id = id,
            name = declaredName ?: id,
            urlTemplate = url,
            minZoom = minZoom,
            maxZoom = maxZoom,
            tileType = root.childText("tileType")?.lowercase() ?: "png",
            serverParts = serverParts,
            invertYCoordinate = root.childText("invertYCoordinate").equals("true", ignoreCase = true),
            backgroundColor = parseColor(root.childText("backgroundColor")) ?: 0xFF000000,
            attribution = credit(root),
            attributionLinks = creditLinks(root),
        )
        return Result(source, declaredName, upgradedToHttps = insecure)
    }

    private fun credit(element: XmlElement): String =
        element.childText("attribution")
            ?.split(Regex("\\s+"))?.filter { it.isNotEmpty() }?.joinToString(" ")
            ?.take(MAX_CREDIT_LENGTH)?.trim()
            .orEmpty()

    private fun creditLinks(element: XmlElement): List<String> =
        element.children.asSequence()
            .filter { it.name.equals("attributionUrl", ignoreCase = true) }
            .map { it.text.trim() }
            .filter { link ->
                link.startsWith("https://") && link.length in 9..MAX_CREDIT_LINK_LENGTH && link.none { it.isWhitespace() || it.isISOControl() }
            }
            .distinct()
            .take(MAX_CREDIT_LINKS)
            .toList()

    private fun otherKindOfFile(text: String): String? = when {
        text.startsWith("PK\u0003\u0004") ->
            "This is a ZIP archive, not a map source file. Unpack it first, then choose one of the .xml files inside."
        text.startsWith("<!doctype html", ignoreCase = true) || text.startsWith("<html", ignoreCase = true) ->
            "This is a web page, not a map source file. The download may have saved an error or sign-in page instead of the file itself."
        text.startsWith("{") || text.startsWith("[") -> "This looks like a JSON file, not a map source. $EXPECTED"
        !text.startsWith("<") -> "This is not a map source file. $EXPECTED"
        else -> null
    }

    private fun fail(message: String): Nothing = throw MapSourceFormatException(message)

    private fun XmlElement.intChild(name: String): Int? {
        val text = childText(name) ?: return null
        return text.toIntOrNull() ?: fail("<$name> must be a whole number, but the file says “${text.take(20)}”.")
    }

    private const val EXPECTED = "A map source is a small XML file that starts with <customMapSource>."

    private const val MAX_LAYERS = 8

    private const val MAX_CREDIT_LENGTH = 300
    private const val MAX_CREDIT_LINK_LENGTH = 300
    private const val MAX_CREDIT_LINKS = 4

    private const val LAYER_ID_SEPARATOR = "#"
    private val PLACEHOLDER = Regex("\\{\\$[^{}]*\\}")
    private val KNOWN_PLACEHOLDERS = setOf(MapSource.X, MapSource.Y, MapSource.Z, MapSource.Q, MapSource.SERVER_PART)

    internal fun parseColor(text: String?): Long? {
        val hex = text?.trim()?.removePrefix("#") ?: return null
        val value = hex.toLongOrNull(16) ?: return null
        return when (hex.length) {
            6 -> 0xFF000000 or value
            8 -> ((value and 0xFF) shl 24) or (value shr 8)
            else -> null
        }
    }
}
