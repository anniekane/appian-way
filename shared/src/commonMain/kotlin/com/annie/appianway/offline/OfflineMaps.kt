package com.annie.appianway.offline

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.annie.appianway.data.KeyValueStore
import com.annie.appianway.map.OfflineTileSource
import com.annie.appianway.map.TileKey
import com.annie.appianway.mapsource.MapSource
import com.annie.appianway.platform.BackgroundDownloads
import com.annie.appianway.platform.FileStore
import com.annie.appianway.util.newId
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.floor
import kotlin.math.max
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

// downloaded base maps local to client device
@Stable
class OfflineMaps(
    private val files: FileStore?,
    private val store: KeyValueStore,
    private val scope: CoroutineScope,
    private val mapSources: () -> List<MapSource>,
    createHttpClient: () -> HttpClient,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val background: BackgroundDownloads = BackgroundDownloads.None,
    private val networkAllowed: () -> Boolean = { true },
) : OfflineTileSource {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val http: HttpClient by lazy(LazyThreadSafetyMode.NONE, createHttpClient)

    private var all: List<OfflineRegion> by mutableStateOf(emptyList())

    private var holdings: Map<String, List<Holding>> = emptyMap()
    private val holdingOf = HashMap<String, Map<String, Holding>>()

    private var runner: Job? = null
    private var download: Job? = null
    private var downloadingId: String? = null
    private var clearing: Job? = null

    val available: Boolean get() = files != null

    val unattended: Boolean get() = background.unattended

    private var interrupted: List<String>

    private var held: List<String>

    val regions: List<OfflineRegion> get() = all.filter { it.state != OfflineState.Removing }

    var finished: OfflineRegion? by mutableStateOf(null)
        private set

    var saveError: String? by mutableStateOf(null)
        private set

    var cleared: Int by mutableIntStateOf(0)
        private set

    init {
        val stored = load()
        interrupted = stored.regions.filter { it.active }.map { it.id }
        held = stored.held
        setRegions(stored.regions.map { if (it.active) it.copy(state = OfflineState.Paused) else it })
        if (all.any { it.state == OfflineState.Removing }) clearAway()
        background.onLeftUnattended(::leftUnattended)
    }

    // starts downloading an area at zoom range specified
    fun download(name: String, area: OfflineArea, minZoom: Int, maxZoom: Int, sources: List<MapSource>): OfflineRegion? {
        if (files == null || sources.isEmpty() || !networkAllowed()) return null
        val maps = sources.map { OfflineMap.of(it, minZoom, maxZoom) }
        val tiles = OfflinePlan(area, maps.flatMap { it.layers }).tileCount.tiles
        if (tiles > OfflinePlan.MAX_TILES) return null
        val region = OfflineRegion(
            id = newId(),
            name = uniqueName(name.trim().ifEmpty { DEFAULT_NAME }),
            area = area,
            minZoom = minZoom,
            maxZoom = maxZoom,
            maps = maps,
            state = OfflineState.Queued,
            tileCount = tiles,
        )
        setRegions(all + region)
        persist()
        keepDownloading()
        return region
    }

    fun pause(id: String) {
        val region = find(id)?.takeIf { it.active } ?: return
        update(region.id) { it.copy(state = OfflineState.Paused) }
        held = held - id 
        persist()
        if (downloadingId == id) download?.cancel()
    }

    fun resume(id: String) {
        if (!networkAllowed()) return
        val region = find(id) ?: return
        val incomplete = region.state == OfflineState.Paused || region.state == OfflineState.Failed ||
            (region.state == OfflineState.Complete && region.tilesStored < region.tileCount)
        if (!incomplete) return
        update(id) { it.copy(state = OfflineState.Queued, problem = null) }
        persist()
        keepDownloading()
    }

    fun resumeInterrupted() {
        val ids = interrupted
        interrupted = emptyList()
        for (id in ids) if (find(id)?.state == OfflineState.Paused) resume(id)
    }

    fun leftUnattended() {
        val ids = all.filter { it.active }.map { it.id }
        if (ids == held) return
        held = ids
        persist()
    }

    fun appCameToFront() {
        background.appInFront()
        val underWay = runner?.isActive == true
        val waiting = held
        if (waiting.isNotEmpty()) {
            held = emptyList()
            persist()
            for (id in waiting) if (find(id)?.state == OfflineState.Paused) resume(id)
        }
        if (underWay) background.setActive(true)
    }

    fun networkAccessChanged() {
        if (networkAllowed()) return
        for (region in all.toList()) if (region.active) pause(region.id)
    }

    fun rename(id: String, name: String) {
        val cleaned = name.trim().take(MAX_NAME_LENGTH)
        val region = find(id)?.takeIf { cleaned.isNotEmpty() && it.name != cleaned } ?: return
        update(region.id) { it.copy(name = cleaned) }
        persist()
    }

    fun delete(id: String) {
        val region = find(id)?.takeIf { it.state != OfflineState.Removing } ?: return
        update(region.id) { it.copy(state = OfflineState.Removing) }
        held = held - id
        persist()
        if (finished?.id == id) finished = null
        if (downloadingId == id) download?.cancel()
        clearAway()
    }

    fun nameFor(wanted: String): String = uniqueName(wanted.trim().ifEmpty { DEFAULT_NAME })

    fun sourcesKeptAt(lat: Double, lon: Double): Set<String> {
        val kept = LinkedHashSet<String>()
        for (region in all) {
            if (region.state == OfflineState.Removing || region.tilesStored <= 0) continue
            if (region.maps.all { it.sourceId in kept } || !region.area.contains(lat, lon)) continue
            region.maps.mapTo(kept) { it.sourceId }
        }
        return kept
    }

    fun acknowledgeFinished() {
        finished = null
    }

    suspend fun freeBytes(): Long? {
        val files = files ?: return null
        return withContext(ioDispatcher) { runCatching { files.freeBytes() }.getOrNull() }
    }

    private fun keepDownloading() {
        if (runner?.isActive == true) return
        runner = scope.launch {
            background.setActive(true)
            try {
                while (true) {
                    val next = all.firstOrNull { it.state == OfflineState.Queued } ?: break
                    val job = launch {
                        try {
                            run(next.id)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            update(next.id) { it.copy(state = OfflineState.Failed, problem = "The download stopped unexpectedly. It can be tried again.") }
                            persist()
                        }
                    }
                    download = job
                    downloadingId = next.id
                    job.join()
                    downloadingId = null
                    download = null
                }
            } finally {
                background.setActive(false)
            }
        }
    }

    private suspend fun run(id: String) {
        val files = files ?: return
        clearing?.join()
        var wait = FIRST_WAIT
        var lookedTwice = false
        while (true) {
            val region = find(id)?.takeIf { it.active } ?: return
            val layers = layersOf(region)
            if (layers == null) {
                update(id) { it.copy(state = OfflineState.Failed, problem = "A base map of this download is no longer among your base maps.") }
                persist()
                return
            }
            update(id) { it.copy(state = OfflineState.Downloading, problem = null) }
            persist()

            val tally = Tally(region)
            val result = try {
                pass(id, files, region.plan(), layers, tally)
            } finally {
                publish(id, tally)
                persist()
            }
            when (result) {
                PassResult.Done -> {
                    if (tally.failed > 0 && tally.stored > 0 && !lookedTwice) {
                        lookedTwice = true
                        continue
                    }
                    if (tally.pictures == 0L && (tally.handled > 0 || tally.failed > 0)) {
                        withContext(NonCancellable) { runCatching { clear(region) } }
                        update(id) {
                            it.copy(state = OfflineState.Failed, problem = "The map server sent no map imagery for this area.", tilesStored = 0, bytes = 0)
                        }
                    } else {
                        update(id) {
                            it.copy(state = OfflineState.Complete, tilesStored = tally.handled, bytes = tally.bytes, problem = null)
                        }
                        finished = find(id)
                    }
                    persist()
                    return
                }
                is PassResult.Stopped -> {
                    update(id) { it.copy(state = OfflineState.Failed, problem = result.reason) }
                    persist()
                    return
                }
                PassResult.Unreachable -> {
                    if (tally.stored > 0) wait = FIRST_WAIT 
                    update(id) { it.copy(state = OfflineState.Waiting) }
                    persist()
                    delay(wait)
                    wait = (wait * 2).coerceAtMost(LONGEST_WAIT)
                }
            }
        }
    }

    private class Tally(val before: OfflineRegion) {
        var found = 0L
        var stored = 0L
        var failed = 0L
        var bytes = 0L
        var pictures = 0L
        val handled: Long get() = found + stored
    }

    private sealed interface PassResult {
        data object Done : PassResult
        data object Unreachable : PassResult
        
        class Stopped(val reason: String) : PassResult
    }

    // goes through tiles fetching whats not on the device
    private suspend fun pass(id: String, files: FileStore, plan: OfflinePlan, layers: Map<String, MapSource>, tally: Tally): PassResult {
        val free = withContext(ioDispatcher) { runCatching { files.freeBytes() }.getOrNull() }
        if (free != null && free < MIN_FREE_BYTES) return PassResult.Stopped(DEVICE_FULL)

        val verdict = CompletableDeferred<PassResult>()
        val tiles = plan.tiles().iterator()
        var unansweredInARow = 0
        var turnedDownInARow = 0
        var storedSinceSpaceCheck = 0
        var published = timeSource.markNow()
        var saved = timeSource.markNow()

        fun progressed() {
            if (published.elapsedNow() < PUBLISH_EVERY) return
            published = timeSource.markNow()
            publish(id, tally)
            if (saved.elapsedNow() >= SAVE_EVERY) {
                saved = timeSource.markNow()
                persist()
            }
        }

        fun turnedDown(reason: String) {
            tally.failed++
            if (++turnedDownInARow >= TURNED_DOWN_BEFORE_GIVING_UP) verdict.complete(PassResult.Stopped(reason))
        }

        suspend fun fetchAndKeep(key: TileKey) {
            val path = tilePath(key)
            val existing = withContext(ioDispatcher) { files.size(path) }
            if (existing != null) {
                tally.found++
                tally.bytes += onDisk(existing)
                if (existing > 0) tally.pictures++
                return
            }
            val url = layers.getValue(key.sourceId).tileUrl(key.z, key.x, key.y)
            var attempts = 0
            while (true) {
                when (val answer = fetch(url)) {
                    is Answer.Picture, Answer.Nothing -> {
                        val bytes = (answer as? Answer.Picture)?.bytes ?: NOTHING
                        try {
                            withContext(ioDispatcher) { files.write(path, bytes) }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            tally.failed++
                            val left = withContext(ioDispatcher) { runCatching { files.freeBytes() }.getOrNull() }
                            val reason = if (left == null || left < MIN_FREE_BYTES) DEVICE_FULL else "A tile could not be stored on this device (${e.message ?: "-- no reason given"}). Try again."
                            verdict.complete(PassResult.Stopped(reason))
                            return
                        }
                        tally.stored++
                        tally.bytes += onDisk(bytes.size.toLong())
                        if (bytes.isNotEmpty()) tally.pictures++
                        unansweredInARow = 0
                        turnedDownInARow = 0
                        if (++storedSinceSpaceCheck >= SPACE_CHECK_EVERY) {
                            storedSinceSpaceCheck = 0
                            val left = withContext(ioDispatcher) { runCatching { files.freeBytes() }.getOrNull() }
                            if (left != null && left < MIN_FREE_BYTES) verdict.complete(PassResult.Stopped(DEVICE_FULL))
                        }
                        return
                    }
                    Answer.NotAPicture -> return turnedDown(
                        "The map server is not sending map pictures -- more likely an error page or a sign-in page.",
                    )
                    is Answer.Refused -> return turnedDown(
                        "The map server refused the request (HTTP ${answer.status}). It may need an access key, or not allow downloads like this one.",
                    )
                    is Answer.Busy -> {
                        if (++attempts >= ATTEMPTS_WHEN_BUSY) {
                            tally.failed++
                            verdict.complete(
                                PassResult.Stopped("The map server is turning requests away for now (HTTP 429, too many requests). Try again later."),
                            )
                            return
                        }
                        delay(answer.waitMillis)
                    }
                    Answer.Unanswered -> {
                        if (++attempts >= ATTEMPTS_PER_TILE) {
                            tally.failed++
                            if (++unansweredInARow >= UNANSWERED_BEFORE_WAITING) verdict.complete(PassResult.Unreachable)
                            return
                        }
                        delay(RETRY_AFTER * attempts)
                    }
                }
            }
        }

        coroutineScope {
            val workers = List(PARALLEL_DOWNLOADS) {
                launch {
                    while (!verdict.isCompleted && tiles.hasNext()) {
                        fetchAndKeep(tiles.next())
                        progressed()
                    }
                }
            }
            val callingOff = launch {
                verdict.await()
                workers.forEach { it.cancel() }
            }
            workers.joinAll()
            callingOff.cancel()
        }
        return if (verdict.isCompleted) verdict.await() else PassResult.Done
    }

    private sealed interface Answer {
        class Picture(val bytes: ByteArray) : Answer

        data object Nothing : Answer

        data object NotAPicture : Answer
        class Refused(val status: Int) : Answer

        class Busy(val waitMillis: Long) : Answer

        data object Unanswered : Answer
    }

    private suspend fun fetch(url: String): Answer = try {
        val response = http.get(url)
        when (val status = response.status.value) {
            200 -> {
                val bytes = response.bodyAsBytes()
                when {
                    bytes.isEmpty() -> Answer.Nothing
                    looksLikeAPicture(bytes, response.headers[HttpHeaders.ContentType]) -> Answer.Picture(bytes)
                    else -> Answer.NotAPicture
                }
            }
            204, 400, 404, 410 -> Answer.Nothing
            401, 403 -> Answer.Refused(status)
            429 -> {
                val asked = response.headers[HttpHeaders.RetryAfter]?.trim()?.toLongOrNull()?.let { it * 1000 }
                Answer.Busy((asked ?: BUSY_WAIT_MILLIS).coerceIn(1_000, LONGEST_BUSY_WAIT_MILLIS))
            }
            else -> Answer.Unanswered
        }
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive()
        Answer.Unanswered
    } catch (e: Throwable) {
        Answer.Unanswered
    }

    private fun publish(id: String, tally: Tally) = update(id) {
        it.copy(
            tilesStored = max(tally.before.tilesStored, tally.handled).coerceAtMost(it.tileCount),
            bytes = max(tally.before.bytes, tally.bytes),
        )
    }

    private fun layersOf(region: OfflineRegion): Map<String, MapSource>? {
        val known = mapSources().flatMap { it.layers }.associateBy { it.id }
        return region.layers.associate { layer -> layer.layerId to (known[layer.layerId] ?: return null) }
    }

    private fun clearAway() {
        if (clearing?.isActive == true) return
        clearing = scope.launch {
            while (true) {
                val next = all.firstOrNull { it.state == OfflineState.Removing } ?: break
                if (downloadingId == next.id) download?.join()
                runCatching { clear(next) }.onFailure { if (it is CancellationException) throw it }
                setRegions(all.filter { it.id != next.id })
                persist()
                cleared++
            }
        }
    }

    private suspend fun clear(region: OfflineRegion) {
        val files = files ?: return
        val staying = all.filter { it.id != region.id && it.state != OfflineState.Removing }
        withContext(ioDispatcher) {
            for (layer in region.layers) {
                val sharing = staying.filter { other -> other.layers.any { it.layerId == layer.layerId } }.map { it.plan() }
                if (sharing.isEmpty()) {
                    files.deleteAll(layerDirectory(layer.layerId))
                    continue
                }
                var checked = 0
                for (key in OfflinePlan(region.area, listOf(layer)).tiles()) {
                    if (++checked % 256 == 0) ensureActive()
                    if (sharing.none { it.contains(key) }) files.delete(tilePath(key))
                }
            }
        }
    }

    // -------tiles to map--------------------------------

    override suspend fun read(key: TileKey): ByteArray? {
        val files = files ?: return null
        if (!mayHave(key)) return null
        return withContext(ioDispatcher) { runCatching { files.read(tilePath(key)) }.getOrNull() }
    }

    /** False for a tile that no download can have: outside the box around every area, or at a level none of them keeps. */
    override fun mayHave(key: TileKey): Boolean = holdings[key.sourceId]?.any { it.mayHave(key) } == true

    /** Roughly what one download has of one layer: enough to tell most tiles it has not got without looking. */
    private class Holding(layer: OfflineLayer, outline: WorldOutline) {
        private val levels = layer.levels.toSet()
        private val worldLevels = layer.worldLevels.toSet()
        private val minX = outline.minX
        private val maxX = outline.maxX
        private val minY = outline.minY
        private val maxY = outline.maxY

        fun mayHave(key: TileKey): Boolean {
            if (key.z in worldLevels) return true
            if (key.z !in levels) return false
            val n = (1 shl key.z).toDouble()
            if ((key.y + 1) / n < minY || key.y / n > maxY) return false
            // The outline may lie a whole world to either side of where the tile is numbered.
            val shift = floor(minX)
            val left = key.x / n + shift
            return (left + 1 / n >= minX && left <= maxX) || (left + 1 + 1 / n >= minX && left + 1 <= maxX)
        }
    }

    // --------record----------------------------------

    private fun find(id: String): OfflineRegion? = all.firstOrNull { it.id == id }

    private fun update(id: String, change: (OfflineRegion) -> OfflineRegion) {
        if (all.none { it.id == id }) return
        setRegions(all.map { if (it.id == id) change(it) else it })
    }

    private fun setRegions(regions: List<OfflineRegion>) {
        all = regions
        holdingOf.keys.retainAll(regions.mapTo(HashSet()) { it.id })
        val byLayer = HashMap<String, MutableList<Holding>>()
        for (region in regions) {
            val ofRegion = holdingOf.getOrPut(region.id) {
                val outline = region.area.toWorldOutline()
                region.layers.associate { it.layerId to Holding(it, outline) }
            }
            for ((layerId, holding) in ofRegion) byLayer.getOrPut(layerId) { ArrayList() } += holding
        }
        holdings = byLayer
    }

    private fun uniqueName(name: String): String {
        val cleaned = name.take(MAX_NAME_LENGTH)
        val taken = regions.mapTo(HashSet()) { it.name }
        if (cleaned !in taken) return cleaned
        fun numbered(number: Int) = " $number".let { suffix -> cleaned.take(MAX_NAME_LENGTH - suffix.length).trimEnd() + suffix }
        var number = 2
        while (numbered(number) in taken) number++
        return numbered(number)
    }

    @Serializable
    private data class Stored(
        val version: Int = 1,
        val regions: List<OfflineRegion> = emptyList(),
        val held: List<String> = emptyList(),
    )

    private fun load(): Stored {
        val files = files ?: return Stored()
        val text = runCatching { store.read(KEY) }.getOrNull() ?: return Stored()
        val stored = runCatching { json.decodeFromString<Stored>(text) }.getOrElse {
            scope.launch(ioDispatcher) { runCatching { files.deleteAll("") } }
            return Stored()
        }
        return stored.copy(regions = stored.regions.distinctBy { it.id })
    }

    fun canGoOn(region: OfflineRegion): Boolean = layersOf(region) != null

    private fun persist() {
        saveError = try {
            store.write(KEY, json.encodeToString(Stored(regions = all, held = held)))
            null
        } catch (e: Exception) {
            e.message ?: "the device would not store it."
        }
    }

    companion object {
        const val PARALLEL_DOWNLOADS = 4

        const val MAX_NAME_LENGTH = 60
        const val DEFAULT_NAME = "Offline area"

        private const val KEY = "offline"

        private val NOTHING = ByteArray(0)

        private const val ATTEMPTS_PER_TILE = 3
        private const val ATTEMPTS_WHEN_BUSY = 2
        private val RETRY_AFTER = 1.5.seconds

        private const val UNANSWERED_BEFORE_WAITING = 8

        private const val TURNED_DOWN_BEFORE_GIVING_UP = 12

        private val FIRST_WAIT = 5.seconds
        private val LONGEST_WAIT = 60.seconds
        private const val BUSY_WAIT_MILLIS = 15_000L
        private const val LONGEST_BUSY_WAIT_MILLIS = 30_000L

        private val PUBLISH_EVERY = 250.milliseconds
        private val SAVE_EVERY = 5.seconds

        private const val MIN_FREE_BYTES = 64L * 1024 * 1024
        private const val SPACE_CHECK_EVERY = 200
        private const val DEVICE_FULL = "This device is almost out of storage. Free some room, then try again."

        private const val BLOCK_BYTES = 4096L

        fun onDisk(size: Long): Long = (size + BLOCK_BYTES - 1) / BLOCK_BYTES * BLOCK_BYTES

        fun tilePath(key: TileKey): String = "${layerDirectory(key.sourceId)}/${key.z}/${key.x}/${key.y}"

        fun layerDirectory(layerId: String): String {
            val name = StringBuilder(layerId.length + 8)
            for (c in layerId) {
                if (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '_' || c == '-') name.append(c) else name.append('.').append(c.code.toString(16)).append('.')
            }
            return name.toString()
        }

        // does it seem like a tile
        internal fun looksLikeAPicture(bytes: ByteArray, contentType: String?): Boolean {
            val type = contentType?.lowercase().orEmpty()
            if (type.startsWith("image/")) return true
            if (type.startsWith("text/") || "html" in type || "json" in type || "xml" in type) return false
            val first = bytes.firstOrNull { it.toInt().toChar() !in " \t\r\n" } ?: return false
            return first != '<'.code.toByte() && first != '{'.code.toByte()
        }
    }
}
