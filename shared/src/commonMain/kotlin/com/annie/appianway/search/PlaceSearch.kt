package com.annie.appianway.search

import com.annie.appianway.geo.GeoBounds
import com.annie.appianway.geo.LatLon
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.roundToInt
import kotlin.time.TimeSource

//place found by name or address
data class PlaceResult(
    val name: String,
    val detail: String,
    val lat: Double,
    val lon: Double,
    val bounds: GeoBounds? = null,
    val category: String? = null,
)

class PlaceSearchException(message: String, cause: Throwable? = null) : Exception(message, cause)

interface PlaceFinder {
    suspend fun suggest(query: String, near: LatLon?, zoom: Double, language: String): List<PlaceResult>

    suspend fun search(query: String, near: LatLon?, zoom: Double, viewport: GeoBounds?, language: String): List<PlaceResult>
}

// finds places via:
// - Photon (photon.komoot.io): search-as-you-type, used for suggestions while typing.
// - Nominatim (nominatim.openstreetmap.org): reference OSM geocoder
// both return data © OpenStreetMap contributors (ODbL); the UI shows that attribution with results.
class PlaceSearch(private val http: HttpClient) : PlaceFinder {

    private var lastNominatimRequest: TimeSource.Monotonic.ValueTimeMark? = null

    override suspend fun suggest(query: String, near: LatLon?, zoom: Double, language: String): List<PlaceResult> =
        photon(query, near, zoom, language, limit = 8)

    override suspend fun search(query: String, near: LatLon?, zoom: Double, viewport: GeoBounds?, language: String): List<PlaceResult> {
        val primary = try {
            nominatim(query, viewport, language)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (!primary.isNullOrEmpty()) return primary
        return try {
            photon(query, near, zoom, language, limit = 10)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (primary != null) emptyList() else throw e
        }
    }

    private suspend fun nominatim(query: String, viewport: GeoBounds?, language: String): List<PlaceResult> {
        lastNominatimRequest?.let { mark ->
            val elapsed = mark.elapsedNow().inWholeMilliseconds
            if (elapsed < NOMINATIM_MIN_INTERVAL_MS) delay(NOMINATIM_MIN_INTERVAL_MS - elapsed)
        }
        lastNominatimRequest = TimeSource.Monotonic.markNow()
        val body = fetch("https://nominatim.openstreetmap.org/search") {
            parameter("q", query)
            parameter("format", "jsonv2")
            parameter("limit", 10)
            parameter("accept-language", language)
            if (viewport != null && viewport.west < viewport.east) {
                parameter("viewbox", "${viewport.west},${viewport.north},${viewport.east},${viewport.south}")
            }
        }
        return parseNominatim(body)
    }

    private suspend fun photon(query: String, near: LatLon?, zoom: Double, language: String, limit: Int): List<PlaceResult> {
        val body = fetch("https://photon.komoot.io/api/") {
            parameter("q", query)
            parameter("limit", limit)
            if (language in PHOTON_LANGUAGES) parameter("lang", language)
            if (near != null) {
                parameter("lat", near.lat)
                parameter("lon", near.lon)
                parameter("zoom", zoom.roundToInt().coerceIn(1, 18))
                parameter("location_bias_scale", 0.2)
            }
        }
        return parsePhoton(body)
    }

    private suspend fun fetch(url: String, block: io.ktor.client.request.HttpRequestBuilder.() -> Unit): String {
        val response = try {
            http.get(url, block)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw PlaceSearchException("Could not reach the search service. Check your connection.", e)
        }
        if (!response.status.isSuccess()) {
            throw PlaceSearchException("The search service answered with an error (${response.status.value}).")
        }
        return response.bodyAsText()
    }

    companion object {
        private const val NOMINATIM_MIN_INTERVAL_MS = 1100L
        private val PHOTON_LANGUAGES = setOf("en", "de", "fr")
        private val json = Json { ignoreUnknownKeys = true }

        internal fun parseNominatim(body: String): List<PlaceResult> {
            val array = runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonArray ?: return emptyList()
            return array.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val lat = obj.double("lat") ?: return@mapNotNull null
                val lon = obj.double("lon") ?: return@mapNotNull null
                val displayName = obj.string("display_name").orEmpty()
                val name = obj.string("name")?.takeIf { it.isNotBlank() } ?: displayName.substringBefore(',').trim()
                if (name.isEmpty()) return@mapNotNull null
                val detail = when {
                    displayName.startsWith("$name,") -> displayName.removePrefix("$name,").trim()
                    displayName == name -> ""
                    else -> displayName
                }
                val box = (obj["boundingbox"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.asDouble() }
                val bounds = if (box != null && box.size == 4) GeoBounds(south = box[0], west = box[2], north = box[1], east = box[3]) else null
                PlaceResult(name, detail, lat, lon, bounds, humanize(obj.string("type") ?: obj.string("addresstype")))
            }.distinctByPlace()
        }

        internal fun parsePhoton(body: String): List<PlaceResult> {
            val root = runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return emptyList()
            val features = root["features"] as? JsonArray ?: return emptyList()
            return features.mapNotNull { element ->
                val feature = element as? JsonObject ?: return@mapNotNull null
                val coordinates = (feature["geometry"] as? JsonObject)?.get("coordinates") as? JsonArray ?: return@mapNotNull null
                val lon = (coordinates.getOrNull(0) as? JsonPrimitive)?.asDouble() ?: return@mapNotNull null
                val lat = (coordinates.getOrNull(1) as? JsonPrimitive)?.asDouble() ?: return@mapNotNull null
                val p = feature["properties"] as? JsonObject ?: return@mapNotNull null

                val street = p.string("street")
                val streetAddress = listOfNotNull(p.string("housenumber"), street).joinToString(" ").takeIf { it.isNotBlank() }
                val name = p.string("name")?.takeIf { it.isNotBlank() }
                    ?: streetAddress
                    ?: p.string("city") ?: p.string("county") ?: p.string("state") ?: p.string("country")
                    ?: return@mapNotNull null
                val detail = listOfNotNull(
                    streetAddress,
                    p.string("district") ?: p.string("locality"),
                    p.string("city"),
                    p.string("county").takeIf { p.string("city") == null },
                    p.string("state"),
                    p.string("country"),
                ).filter { it.isNotBlank() && it != name }.distinct().joinToString(", ")

                val extent = (p["extent"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.asDouble() }
                val bounds = if (extent != null && extent.size == 4) GeoBounds(south = extent[3], west = extent[0], north = extent[1], east = extent[2]) else null
                PlaceResult(name, detail, lat, lon, bounds, humanize(p.string("osm_value")))
            }.distinctByPlace()
        }

        private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

        private fun JsonObject.double(key: String): Double? = (this[key] as? JsonPrimitive)?.asDouble()

        private fun JsonPrimitive.asDouble(): Double? = doubleOrNull ?: contentOrNull?.toDoubleOrNull()

        private fun humanize(value: String?): String? {
            if (value.isNullOrBlank() || value == "yes" || value == "unclassified") return null
            return value.replace('_', ' ').replaceFirstChar { it.uppercase() }
        }

        private fun List<PlaceResult>.distinctByPlace(): List<PlaceResult> =
            distinctBy { Triple(it.name.lowercase(), (it.lat * 2000).roundToInt(), (it.lon * 2000).roundToInt()) }
    }
}
