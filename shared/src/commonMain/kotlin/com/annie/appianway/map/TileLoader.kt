package com.annie.appianway.map

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import com.annie.appianway.geo.Mercator
import com.annie.appianway.mapsource.MapSource
import com.annie.appianway.offline.OfflineMaps
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlin.math.floor
import kotlin.math.min
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

data class TileKey(val sourceId: String, val z: Int, val x: Int, val y: Int) {
    fun parent(): TileKey = TileKey(sourceId, z - 1, x shr 1, y shr 1)
}

class Tile(private val picture: ImageBitmap?, val kept: Boolean = false, private val expiresAfterMillis: Long? = null) {
    val empty: Boolean get() = picture == null

    val image: ImageBitmap get() = picture ?: error("An empty tile has no picture")

    private val loadedAt = TimeSource.Monotonic.markNow()

    val ageMillis: Long get() = loadedAt.elapsedNow().inWholeMilliseconds

    val expired: Boolean get() = expiresAfterMillis != null && ageMillis >= expiresAfterMillis
}

enum class TileProblem {
    Unreachable,
    Refused,
    NotImagery,
    NoImagery,
    Offline,
}

class LayerProblem(val layer: MapSource, val problem: TileProblem)

sealed interface SourceCheck {
    data object Working : SourceCheck

    data object NoImagery : SourceCheck

    data class Refused(val status: Int) : SourceCheck

    data class ServerError(val status: Int) : SourceCheck

    data object NotAnImage : SourceCheck

    data object NoAnswer : SourceCheck

    companion object {
        private const val MAX_UNANSWERED = 2

        private val SourceCheck.weight: Int
            get() = when (this) {
                NoAnswer -> 0
                NoImagery -> 1
                is ServerError -> 2
                NotAnImage -> 3
                is Refused -> 4
                Working -> 5
            }

        internal suspend fun <T> combine(
            candidates: List<T>,
            onProgress: (SourceCheck) -> Unit = {},
            attempt: suspend (T) -> SourceCheck,
        ): SourceCheck {
            var verdict: SourceCheck = NoAnswer
            var unanswered = 0
            for (candidate in candidates) {
                val outcome = attempt(candidate)
                if (outcome == Working || outcome is Refused) return outcome
                if (outcome.weight > verdict.weight) verdict = outcome
                onProgress(verdict)
                if (outcome == NoAnswer && ++unanswered >= MAX_UNANSWERED) break
            }
            return verdict
        }
    }
}

class LayerCheck(val layer: MapSource, val result: SourceCheck)

fun interface OfflineTileSource {
    suspend fun read(key: TileKey): ByteArray?
    fun mayHave(key: TileKey): Boolean = true
}

fun MapSource.tilesForCheck(lat: Double, lon: Double, zoom: Double): List<TileKey> {
    val deepest = floor(zoom).toInt().coerceIn(minZoom, maxZoom)
    val levels = listOf(deepest, min(deepest, 12), min(deepest, 6), minZoom).map { it.coerceAtLeast(minZoom) }.distinct()
    val worldX = Mercator.lonToX(lon)
    val worldY = Mercator.latToY(lat)
    return levels.map { z ->
        val count = 1 shl z
        TileKey(id, z, floor(worldX * count).toInt().coerceIn(0, count - 1), floor(worldY * count).toInt().coerceIn(0, count - 1))
    }
}


//Downloads, decodes and caches map tiles for [MapSource]
class TileLoader(
    private val http: HttpClient,
    private val scope: CoroutineScope,
    private val isOnline: () -> Boolean? = { null },
    private val decodeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val offline: OfflineTileSource? = null,
    private val networkAllowed: () -> Boolean = { true },
    private val opaqueFailures: Boolean = false,
    private val builtIn: OfflineTileSource? = null,
) {
    private val recent = LinkedHashMap<TileKey, Tile>()
    private val pinned = HashMap<TileKey, Tile>()
    private val inFlight = HashMap<TileKey, Job>()
    private val failures = LinkedHashMap<TileKey, Failure>()

    private val awaited = HashSet<TileKey>()

    private val notKept = LinkedHashMap<TileKey, TimeSource.Monotonic.ValueTimeMark>()
    private val wantedByClient = HashMap<Any, Set<TileKey>>()

    private val backdropClients = HashSet<Any>()
    private val downloads = Semaphore(MAX_PARALLEL_DOWNLOADS)
    private var capacity = MIN_CAPACITY

    private val lastResponse = HashMap<String, TimeSource.Monotonic.ValueTimeMark>()

    private val problems = mutableStateMapOf<String, TileProblem>()

    var revision by mutableIntStateOf(0)
        private set

    var retryTick by mutableIntStateOf(0)
        private set

    fun problemsIn(source: MapSource): List<LayerProblem> =
        source.layers.mapNotNull { layer -> problems[layer.id]?.let { LayerProblem(layer, it) } }

    fun problemFor(source: MapSource): TileProblem? = problemsIn(source).firstOrNull()?.problem

    fun get(key: TileKey): Tile? {
        pinned[key]?.let { return it }
        val tile = recent.remove(key) ?: return null
        recent[key] = tile
        return tile
    }

    fun peek(key: TileKey): Tile? = pinned[key] ?: recent[key]

    fun request(client: Any, source: MapSource, wanted: List<TileKey>, backdrop: Boolean = false) {
        if (backdrop) backdropClients += client else backdropClients -= client
        val effective = LinkedHashSet<TileKey>(wanted.size * 2)
        for (key in wanted) effective += nearestAvailable(key, source.minZoom)
        val standIns = standInsFor(effective, source)
        wantedByClient[client] = if (standIns.isEmpty()) effective else effective + standIns
        val wantedInAll = wantedByClient.values.sumOf { it.size }
        capacity = (wantedInAll * 3).coerceIn(MIN_CAPACITY, MAX_CAPACITY).coerceAtLeast(wantedInAll + wantedInAll / 4)
        cancelUnwanted()
        for (key in effective) {
            if (key in inFlight || isCached(key)) continue
            if (failures[key]?.mayRetryNow() == false) continue
            start(source, key)
        }
        for (key in standIns) {
            if (key in inFlight || isCached(key)) continue
            startStandIn(source, key)
        }
        reviewProblems()
    }

    private fun isCached(key: TileKey): Boolean {
        pinned[key]?.let { tile ->
            if (!tile.expired) return true
            pinned.remove(key)
            return false
        }
        val tile = recent.remove(key) ?: return false
        if (tile.expired) return false
        recent[key] = tile
        return true
    }

    private fun standInsFor(wanted: Set<TileKey>, source: MapSource): Set<TileKey> {
        val device = offline ?: return emptySet()
        var found: LinkedHashSet<TileKey>? = null
        val reach = if (source.isOverlay) OVERLAY_STAND_IN_LEVELS else Int.MAX_VALUE
        for (key in wanted) {
            if (key !in awaited && failures[key]?.problem == null) continue
            var current = key
            var steps = 0
            while (current.z > source.minZoom && steps++ < reach) {
                current = current.parent()
                if (current in pinned || current in recent) break
                if (!device.mayHave(current) || notKept[current]?.let { it.elapsedNow() < NOT_KEPT_RECHECK } == true) continue
                (found ?: LinkedHashSet<TileKey>().also { found = it }) += current
                break
            }
        }
        return found ?: emptySet()
    }

    fun networkAccessChanged() {
        if (!networkAllowed()) {
            for (job in inFlight.values.toList()) job.cancel()
            inFlight.clear()
            awaited.clear()
            for (key in pinned.filterValues { !it.kept }.keys) pinned.remove(key)
            for (key in recent.filterValues { !it.kept }.keys) recent.remove(key)
        }
        failures.clear()
        notKept.clear()
        problems.clear()
        revision++
        retryTick++
    }

    fun release(client: Any) {
        backdropClients -= client
        if (wantedByClient.remove(client) != null) {
            cancelUnwanted()
            reviewProblems()
        }
    }

    private fun reviewProblems() {
        if (problems.isEmpty() && failures.isEmpty()) return
        var failing: HashMap<String, TileProblem>? = null
        for ((client, wanted) in wantedByClient) {
            if (client in backdropClients) continue
            for (key in wanted) {
                val problem = failures[key]?.problem ?: continue
                val found = failing ?: HashMap<String, TileProblem>().also { failing = it }
                if (key.sourceId !in found) found[key.sourceId] = problem
            }
        }
        for (sourceId in problems.keys.toList()) if (failing?.containsKey(sourceId) != true) problems.remove(sourceId)
        failing?.forEach { (sourceId, problem) -> if (sourceId !in problems) problems[sourceId] = problem }
    }

    private fun nearestAvailable(key: TileKey, minZoom: Int): TileKey {
        var resolved = key
        var current = key
        while (current.z > minZoom) {
            val parent = current.parent()
            if (failures[current]?.isMissingNow() == true) resolved = parent
            current = parent
        }
        return resolved
    }

    private fun cancelUnwanted() {
        val unwanted = inFlight.keys.filter { key -> wantedByClient.values.none { key in it } }
        for (key in unwanted) inFlight.remove(key)?.cancel()
    }

    private fun start(source: MapSource, key: TileKey) {
        val url = source.tileUrl(key.z, key.x, key.y)
        val overlay = source.isOverlay
        val background = if (overlay) null else source.backgroundColor.toInt()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            fun nothingHere(kept: Boolean, page: Boolean = false) = when {
                overlay -> onLoaded(key, emptyTile(kept))
                key.z > source.minZoom -> onFailed(key, FailureKind.Missing)
                page -> onFailed(key, FailureKind.NotImagery)
                else -> onFailed(key, FailureKind.Absent)
            }
            try {
                val onDevice = stored(key)
                val kept = onDevice != null
                when (val result = onDevice ?: if (networkAllowed()) fromNetwork(key, url) else Download.Withheld) {
                    is Download.Image -> {
                        var readable = true
                        val image = withContext(decodeDispatcher) {
                            val decoded = runCatching { result.bytes.decodeToImageBitmap() }.getOrNull()
                            readable = decoded != null
                            decoded?.takeUnless { it.isBlank(background) }
                        }
                        if (image != null) {
                            onLoaded(key, Tile(image, kept))
                        } else {
                            nothingHere(kept, page = !readable && !kept && result.isPlainlyNoPicture())
                        }
                    }
                    Download.Missing -> nothingHere(kept)
                    Download.Withheld -> onFailed(key, FailureKind.Withheld)
                    is Download.Refused -> onFailed(key, FailureKind.Refused)
                    is Download.ServerError -> onFailed(key, FailureKind.Transient)
                    Download.NoAnswer -> when {
                        !looksLikeHiddenNotFound(key) -> onFailed(key, FailureKind.Transient)
                        overlay -> onLoaded(key, emptyTile(expiresAfterMillis = INFERRED_MISSING_RETRY_MILLIS))
                        else -> onFailed(key, FailureKind.MissingInferred)
                    }
                }
            } finally {
                if (inFlight[key] == coroutineContext[Job]) inFlight.remove(key)
            }
        }
        inFlight[key] = job
        job.start()
    }

    private sealed interface Download {
        class Image(val bytes: ByteArray, val contentType: String? = null) : Download {
            fun isPlainlyNoPicture(): Boolean = bytes.isNotEmpty() && !OfflineMaps.looksLikeAPicture(bytes, contentType)
        }
        data object Missing : Download
        class Refused(val status: Int) : Download

        class ServerError(val status: Int) : Download

        data object NoAnswer : Download

        data object Withheld : Download
    }

    private suspend fun stored(key: TileKey): Download? {
        val bytes = builtIn?.read(key) ?: offline?.read(key) ?: return null
        return if (bytes.isEmpty()) Download.Missing else Download.Image(bytes)
    }

    private suspend fun fromNetwork(key: TileKey, url: String): Download {
        val standInsPossible = offline != null
        if (standInsPossible) {
            awaited += key
            retryTick++ 
        }
        try {
            return downloads.withPermit { download(key.sourceId, url) }
        } finally {
            if (standInsPossible) awaited -= key
        }
    }

    private fun startStandIn(source: MapSource, key: TileKey) {
        val background = if (source.isOverlay) null else source.backgroundColor.toInt()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val image = (stored(key) as? Download.Image)?.let { kept ->
                    withContext(decodeDispatcher) {
                        runCatching { kept.bytes.decodeToImageBitmap().takeUnless { it.isBlank(background) } }.getOrNull()
                    }
                }
                if (image != null) {
                    onLoaded(key, Tile(image, kept = true))
                } else {
                    notKept.remove(key)
                    notKept[key] = TimeSource.Monotonic.markNow()
                    if (notKept.size > MAX_REMEMBERED_FAILURES) notKept.remove(notKept.keys.first())
                    retryTick++
                }
            } finally {
                if (inFlight[key] == coroutineContext[Job]) inFlight.remove(key)
            }
        }
        inFlight[key] = job
        job.start()
    }

    private suspend fun download(sourceId: String, url: String): Download = try {
        val response = http.get(url)
        lastResponse[sourceId] = TimeSource.Monotonic.markNow()
        when (response.status.value) {
            200 -> Download.Image(response.bodyAsBytes(), response.headers[HttpHeaders.ContentType])
            401, 403, 429 -> Download.Refused(response.status.value)
            204, 400, 404, 410 -> Download.Missing 
            else -> Download.ServerError(response.status.value)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Download.NoAnswer
    }

    suspend fun check(source: MapSource, candidates: List<TileKey>): SourceCheck {
        var soFar: SourceCheck = SourceCheck.NoAnswer
        return withTimeoutOrNull(CHECK_TIMEOUT_MILLIS) {
            SourceCheck.combine(candidates, onProgress = { soFar = it }) { key -> checkTile(source, key) }
        } ?: soFar
    }

    suspend fun checkLayers(source: MapSource, lat: Double, lon: Double, zoom: Double): List<LayerCheck> = coroutineScope {
        source.layers
            .map { layer -> async { LayerCheck(layer, check(layer, layer.tilesForCheck(lat, lon, zoom))) } }
            .awaitAll()
    }

    private suspend fun checkTile(source: MapSource, key: TileKey): SourceCheck =
        if (!networkAllowed()) SourceCheck.NoAnswer else when (val result = download(source.id, source.tileUrl(key.z, key.x, key.y))) {
            is Download.Image -> {
                val background = if (source.isOverlay) null else source.backgroundColor.toInt()
                withContext(decodeDispatcher) {
                    val image = runCatching { result.bytes.decodeToImageBitmap() }.getOrNull()
                    when {
                        image == null -> SourceCheck.NotAnImage
                        image.isBlank(background) -> SourceCheck.NoImagery
                        else -> SourceCheck.Working
                    }
                }
            }
            Download.Missing -> SourceCheck.NoImagery
            is Download.Refused -> SourceCheck.Refused(result.status)
            is Download.ServerError -> SourceCheck.ServerError(result.status)
            Download.NoAnswer, Download.Withheld -> SourceCheck.NoAnswer
        }

    private fun looksLikeHiddenNotFound(key: TileKey): Boolean {
        if (!opaqueFailures || isOnline() != true) return false
        if (failures[key]?.missing == true) return true
        return lastResponse[key.sourceId]?.let { it.elapsedNow() < SERVER_ANSWERING_WINDOW } == true
    }

    private fun emptyTile(kept: Boolean = false, expiresAfterMillis: Long? = null) =
        Tile(picture = null, kept = kept, expiresAfterMillis = expiresAfterMillis)

    private fun onLoaded(key: TileKey, tile: Tile) {
        if (key.z <= PINNED_MAX_ZOOM) {
            pinned[key] = tile
        } else {
            recent[key] = tile
            while (recent.size > capacity) recent.remove(recent.keys.first())
        }
        failures.remove(key)
        reviewProblems()
        revision++
    }

    private fun onFailed(key: TileKey, kind: FailureKind) {
        val attempts = (failures[key]?.attempts ?: 0) + 1
        val missing = kind == FailureKind.Missing || kind == FailureKind.MissingInferred || kind == FailureKind.Absent
        val retryAfter = when (kind) {
            FailureKind.Missing -> MISSING_RETRY_MILLIS
            FailureKind.MissingInferred -> INFERRED_MISSING_RETRY_MILLIS
            FailureKind.Absent -> ABSENT_RETRY_MILLIS
            FailureKind.Refused, FailureKind.NotImagery -> REFUSED_RETRY_MILLIS
            FailureKind.Transient -> (FIRST_RETRY_MILLIS shl (attempts - 1).coerceAtMost(4)).coerceAtMost(MAX_RETRY_MILLIS)
            FailureKind.Withheld -> WITHHELD_RETRY_MILLIS
        }
        val problem = when (kind) {
            FailureKind.Missing, FailureKind.MissingInferred -> null
            FailureKind.Absent -> TileProblem.NoImagery
            FailureKind.Refused -> TileProblem.Refused
            FailureKind.NotImagery -> TileProblem.NotImagery
            FailureKind.Transient -> TileProblem.Unreachable
            FailureKind.Withheld -> TileProblem.Offline
        }
        failures.remove(key)
        failures[key] = Failure(attempts, retryAfter, missing, problem)
        if (failures.size > MAX_REMEMBERED_FAILURES) failures.remove(failures.keys.first())

        if (problem == null) {
            reviewProblems()
            retryTick++
            return
        }
        if (wantedByClient.any { (client, wanted) -> client !in backdropClients && key in wanted }) problems[key.sourceId] = problem
        if (kind == FailureKind.Withheld) retryTick++
        scope.launch {
            delay(retryAfter + 50)
            retryTick++
        }
    }

    private enum class FailureKind {
        Missing,
        MissingInferred,
        Absent,
        Refused,
        NotImagery,
        Transient,
        Withheld,
    }

    private class Failure(
        val attempts: Int,
        private val retryAfterMillis: Long,
        val missing: Boolean,
        val problem: TileProblem?,
    ) {
        private val at = TimeSource.Monotonic.markNow()
        fun mayRetryNow(): Boolean = at.elapsedNow().inWholeMilliseconds >= retryAfterMillis
        fun isMissingNow(): Boolean = missing && !mayRetryNow()
    }

    private fun ImageBitmap.isBlank(backgroundArgb: Int?): Boolean {
        if (width <= 0 || height <= 0) return true
        val row = IntArray(width)
        fun rowIsBlank(y: Int): Boolean {
            readPixels(row, startX = 0, startY = y, width = width, height = 1)
            for (pixel in row) if (!isBackground(pixel, backgroundArgb)) return false
            return true
        }
        if (!rowIsBlank(height / 2)) return false
        var y = 0
        while (y < height) {
            if (!rowIsBlank(y)) return false
            y += BLANK_CHECK_ROW_STEP
        }
        return true
    }

    private fun isBackground(pixel: Int, background: Int?): Boolean {
        if (pixel ushr 24 == 0) return true 
        if (background == null) return false
        val dr = ((pixel shr 16) and 0xFF) - ((background shr 16) and 0xFF)
        val dg = ((pixel shr 8) and 0xFF) - ((background shr 8) and 0xFF)
        val db = (pixel and 0xFF) - (background and 0xFF)
        return dr in -BLANK_TOLERANCE..BLANK_TOLERANCE && dg in -BLANK_TOLERANCE..BLANK_TOLERANCE && db in -BLANK_TOLERANCE..BLANK_TOLERANCE
    }

    companion object {
        const val PINNED_MAX_ZOOM = 2

        private const val MAX_PARALLEL_DOWNLOADS = 8
        private const val MIN_CAPACITY = 96
        private const val MAX_CAPACITY = 256
        private const val FIRST_RETRY_MILLIS = 2_000L
        private const val MAX_RETRY_MILLIS = 30_000L
        private const val REFUSED_RETRY_MILLIS = 60_000L
        private const val WITHHELD_RETRY_MILLIS = 5 * 60_000L
        private const val MISSING_RETRY_MILLIS = 10 * 60_000L
        private const val ABSENT_RETRY_MILLIS = 2 * 60_000L
        private const val INFERRED_MISSING_RETRY_MILLIS = 3 * 60_000L
        private const val MAX_REMEMBERED_FAILURES = 4_000
        private val NOT_KEPT_RECHECK = 30.seconds
        private val SERVER_ANSWERING_WINDOW = 5.minutes
        private const val CHECK_TIMEOUT_MILLIS = 12_000L
        private const val BLANK_TOLERANCE = 10
        private const val BLANK_CHECK_ROW_STEP = 4
    }
}
