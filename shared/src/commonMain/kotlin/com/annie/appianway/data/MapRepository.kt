package com.annie.appianway.data

import com.annie.appianway.model.MapDocument
import com.annie.appianway.model.MapKeyEntry
import com.annie.appianway.model.MapLayer
import com.annie.appianway.model.MapSummary
import com.annie.appianway.platform.PickedFile
import com.annie.appianway.util.currentTimeMillis
import com.annie.appianway.util.newId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// Stores a user's maps locally
class MapRepository(
    private val store: KeyValueStore,
    scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val clock: () -> Long = ::currentTimeMillis,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val openDocuments = HashMap<String, MapDocument>()
    private val writes = Channel<WriteOp>(Channel.UNLIMITED)

    private val _summaries = MutableStateFlow(loadIndex())

    val summaries: StateFlow<List<MapSummary>> = _summaries.asStateFlow()

    private val _saveError = MutableStateFlow<String?>(null)

    val saveError: StateFlow<String?> = _saveError.asStateFlow()

    var listener: MapListener? = null

    init {
        scope.launch(ioDispatcher) { runWriter() }
    }

    suspend fun open(id: String): MapDocument? {
        openDocuments[id]?.let { return it }
        val loaded = withContext(ioDispatcher) {
            store.read(mapKey(id))?.let { text -> runCatching { json.decodeFromString<MapDocument>(text) }.getOrNull() }
        } ?: return null
        return openDocuments.getOrPut(id) { loaded }
    }

    // Fresh map
    fun create(name: String, description: String, baseMapId: String, key: List<MapKeyEntry> = emptyList()): MapDocument {
        val now = clock()
        val document = MapDocument(
            id = newId(),
            name = name.trim().ifEmpty { MapDocument.DEFAULT_MAP_NAME },
            description = description.trim(),
            createdAt = now,
            updatedAt = now,
            baseMapId = baseMapId,
            layers = listOf(MapLayer(id = newId(), name = MapDocument.DEFAULT_LAYER_NAME)),
            key = key,
        )
        store(document, isNew = true)
        return document
    }

    fun save(document: MapDocument) = store(document, isNew = false)

    private fun store(document: MapDocument, isNew: Boolean) {
        openDocuments[document.id] = document
        val summary = document.summary()
        _summaries.value = (_summaries.value.filter { it.id != document.id } + summary).sortedForDisplay()
        writes.trySend(WriteOp.Put(mapKey(document.id)) { json.encodeToString(document) })
        writeIndex()
        listener?.onSaved(document, isNew)
    }

    fun cached(id: String): MapDocument? = openDocuments[id]

    suspend fun delete(id: String): MapDocument? {
        val document = open(id)
        openDocuments.remove(id)
        _summaries.value = _summaries.value.filter { it.id != id }
        writes.trySend(WriteOp.Delete(mapKey(id)))
        writeIndex()
        listener?.onDeleted(id)
        return document
    }

    suspend fun duplicate(id: String): MapDocument? {
        val source = open(id) ?: return null
        val now = clock()
        val copy = source.copy(
            id = newId(),
            name = "Copy of ${source.name}",
            createdAt = now,
            updatedAt = now,
            layers = source.layers.map { layer ->
                layer.copy(
                    id = newId(),
                    points = layer.points.map { it.copy(id = newId()) },
                    lines = layer.lines.map { line -> line.copy(id = newId(), points = line.points.map { it.copy(id = newId()) }) },
                )
            },
            key = source.key.map { it.copy(id = newId()) },
        )
        store(copy, isNew = true)
        return copy
    }

    suspend fun importFile(file: PickedFile, hasBaseMap: (id: String) -> Boolean, defaultBaseMapId: String): MapImport = when (file) {
        is PickedFile.Unreadable -> MapImport.Rejected(file.name, "This file could not be read", file.reason)
        is PickedFile.TooLarge -> MapImport.Rejected(
            file.name,
            NOT_IMPORTABLE,
            "The file is larger than ${file.limit}, which is more than a map exported from Appian Way ever is.",
        )
        is PickedFile.Text -> when (val decoded = withContext(ioDispatcher) { MapFile.decode(file.text, now = clock()) }) {
            is MapFile.Decoded.Rejected -> MapImport.Rejected(file.name, NOT_IMPORTABLE, decoded.reason)
            is MapFile.Decoded.Usable -> {
                val document = decoded.forDevice(hasBaseMap, defaultBaseMapId)
                store(document, isNew = true)
                MapImport.Imported(document, decoded.skippedPoints, decoded.skippedLines)
            }
        }
    }

    suspend fun exportFile(id: String): ExportedMap? {
        val document = open(id) ?: return null
        val text = withContext(ioDispatcher) { MapFile.encode(document, exportedAt = clock()) }
        return ExportedMap(MapFile.fileName(document.name), text)
    }

    suspend fun awaitWrites() {
        val done = CompletableDeferred<Unit>()
        writes.trySend(WriteOp.Sync(done))
        done.await()
    }

    // ---------persistence----------------------------

    @Serializable
    private data class MapIndex(val version: Int = 1, val maps: List<MapSummary> = emptyList())

    private sealed interface WriteOp {
        class Put(val key: String, val encode: () -> String) : WriteOp
        class Delete(val key: String) : WriteOp
        class Sync(val done: CompletableDeferred<Unit>) : WriteOp
    }

    private fun writeIndex() {
        val snapshot = _summaries.value
        writes.trySend(WriteOp.Put(INDEX_KEY) { json.encodeToString(MapIndex(maps = snapshot)) })
    }

    private suspend fun runWriter() {
        for (first in writes) {
            val batch = ArrayList<WriteOp>()
            batch += first
            while (true) batch += writes.tryReceive().getOrNull() ?: break

            val lastForKey = HashMap<String, Int>()
            batch.forEachIndexed { index, op ->
                when (op) {
                    is WriteOp.Put -> lastForKey[op.key] = index
                    is WriteOp.Delete -> lastForKey[op.key] = index
                    is WriteOp.Sync -> Unit
                }
            }
            batch.forEachIndexed { index, op ->
                try {
                    when (op) {
                        is WriteOp.Put -> if (lastForKey[op.key] == index) {
                            store.write(op.key, op.encode())
                            _saveError.value = null
                        }
                        is WriteOp.Delete -> if (lastForKey[op.key] == index) store.delete(op.key)
                        is WriteOp.Sync -> op.done.complete(Unit)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    _saveError.value = e.message ?: "Your changes could not be saved."
                }
            }
        }
    }

    private fun loadIndex(): List<MapSummary> {
        val stored = runCatching {
            store.read(INDEX_KEY)?.let { json.decodeFromString<MapIndex>(it).maps }
        }.getOrNull()

        val maps = stored ?: store.keys().filter { it.startsWith(MAP_KEY_PREFIX) }.mapNotNull { key ->
            runCatching { store.read(key)?.let { json.decodeFromString<MapDocument>(it).summary() } }.getOrNull()
        }
        return maps.sortedForDisplay()
    }

    private fun List<MapSummary>.sortedForDisplay(): List<MapSummary> =
        sortedWith(compareByDescending<MapSummary> { it.updatedAt }.thenBy { it.name })

    private companion object {
        const val INDEX_KEY = "index"
        const val MAP_KEY_PREFIX = "map_"
        const val NOT_IMPORTABLE = "This file can't be imported"
        fun mapKey(id: String) = MAP_KEY_PREFIX + id
    }
}

interface MapListener {
    fun onSaved(document: MapDocument, isNew: Boolean)
    fun onDeleted(id: String)
}

class ExportedMap(val fileName: String, val text: String)

sealed interface MapImport {
    class Imported(val document: MapDocument, val skippedPoints: Int, val skippedLines: Int = 0) : MapImport
    class Rejected(val fileName: String, val title: String, val reason: String) : MapImport
}
