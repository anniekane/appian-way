package com.annie.appianway.ui.editor

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.intl.Locale
import com.annie.appianway.geo.CoordinateParser
import com.annie.appianway.geo.LatLon
import com.annie.appianway.map.MapCameraState
import com.annie.appianway.model.LineRef
import com.annie.appianway.model.MapDocument
import com.annie.appianway.model.PointRef
import com.annie.appianway.search.PlaceResult
import com.annie.appianway.search.PlaceFinder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Stable
class SearchState(
    private val places: PlaceFinder,
    private val scope: CoroutineScope,
    private val camera: MapCameraState,
    private val document: () -> MapDocument?,
    private val online: () -> Boolean = { true },
) {
    val placesOnline: Boolean get() = online()

    val hasMap: Boolean get() = document() != null

    var query by mutableStateOf("")
        private set

    var expanded by mutableStateOf(false)

    var loading by mutableStateOf(false)
        private set

    var results by mutableStateOf<List<PlaceResult>>(emptyList())
        private set

    var error by mutableStateOf<String?>(null)
        private set

    var noResults by mutableStateOf(false)
        private set

    val coordinate: LatLon? by derivedStateOf { CoordinateParser.parse(query) }

    val mapMatches: List<PointRef> by derivedStateOf {
        val text = query.trim()
        if (text.length < 2 || coordinate != null) {
            emptyList()
        } else {
            val found = ArrayList<PointRef>()
            for (layer in document()?.layers.orEmpty()) {
                for (point in layer.points) {
                    if (point.name.contains(text, ignoreCase = true)) found += PointRef(layer, point)
                    if (found.size >= MAX_MAP_MATCHES) break
                }
                if (found.size >= MAX_MAP_MATCHES) break
            }
            found
        }
    }

    val lineMatches: List<LineRef> by derivedStateOf {
        val text = query.trim()
        if (text.length < 2 || coordinate != null) {
            emptyList()
        } else {
            val found = ArrayList<LineRef>()
            for (layer in document()?.layers.orEmpty()) {
                for (line in layer.lines) {
                    if (line.name.contains(text, ignoreCase = true)) found += LineRef(layer, line)
                    if (found.size >= MAX_LINE_MATCHES) break
                }
                if (found.size >= MAX_LINE_MATCHES) break
            }
            found
        }
    }

    private var job: Job? = null

    fun onQueryChange(text: String) {
        query = text
        error = null
        noResults = false
        job?.cancel()
        val trimmed = text.trim()
        if (trimmed.length < MIN_SUGGEST_LENGTH || coordinate != null || !online()) {
            results = emptyList()
            loading = false
            return
        }
        job = scope.launch {
            delay(SUGGEST_DELAY_MILLIS)
            loading = true
            try {
                results = places.suggest(trimmed, bias(), camera.zoom, language())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // pass
            } finally {
                loading = false
            }
        }
    }

    fun submit(onFirstResult: (PlaceResult) -> Unit) {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || coordinate != null) return
        job?.cancel()
        error = null
        noResults = false
        if (!online()) {
            results = emptyList()
            loading = false
            return
        }
        job = scope.launch {
            loading = true
            try {
                val found = places.search(
                    query = trimmed,
                    near = bias(),
                    zoom = camera.zoom,
                    viewport = if (camera.hasViewport) camera.visibleBounds() else null,
                    language = language(),
                )
                results = found
                noResults = found.isEmpty()
                found.firstOrNull()?.let(onFirstResult)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Search failed. Check your connection and try again."
            } finally {
                loading = false
            }
        }
    }

    fun stopLooking() {
        job?.cancel()
        loading = false
    }

    fun clear() {
        job?.cancel()
        query = ""
        results = emptyList()
        error = null
        noResults = false
        loading = false
    }

    private fun bias(): LatLon? = if (camera.hasViewport) camera.position.let { LatLon(it.lat, it.lon) } else null

    private fun language(): String = Locale.current.language.ifEmpty { "en" }

    private companion object {
        const val MIN_SUGGEST_LENGTH = 3
        const val SUGGEST_DELAY_MILLIS = 350L
        const val MAX_MAP_MATCHES = 4
        const val MAX_LINE_MATCHES = 3
    }
}
