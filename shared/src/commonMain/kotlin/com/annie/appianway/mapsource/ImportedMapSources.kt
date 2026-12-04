package com.annie.appianway.mapsource

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.annie.appianway.data.KeyValueStore
import com.annie.appianway.platform.PickedFile
import com.annie.appianway.util.currentTimeMillis
import com.annie.appianway.util.newId
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

//xml base map visual imported by the user
@Serializable
data class ImportedMapSource(
    val id: String,
    val label: String,
    val xml: String,
    val fileName: String = "",
    val addedAt: Long = 0,
)

class MapSourceCandidate internal constructor(
    val id: String,
    val fileName: String,
    val xml: String,
    val source: MapSource,
    val suggestedLabel: String,
    val upgradedToHttps: Boolean,
    val layerNames: List<String>,
    val sameAs: String?,
)

sealed interface MapSourceImport {
    class Usable(val candidate: MapSourceCandidate) : MapSourceImport
    class Rejected(val fileName: String, val title: String, val reason: String) : MapSourceImport
}

@Stable
class ImportedMapSources(
    private val store: KeyValueStore,
    private val clock: () -> Long = ::currentTimeMillis,
    private val createId: () -> String = { ID_PREFIX + newId() },
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    var entries: List<ImportedMapSource> by mutableStateOf(load())
        private set

    var sources: List<MapSource> by mutableStateOf(entries.mapNotNull(::toSource))
        private set

    var saveError: String? by mutableStateOf(null)
        private set

    fun examine(file: PickedFile, existing: List<MapSource>): MapSourceImport = when (file) {
        is PickedFile.Unreadable -> MapSourceImport.Rejected(file.name, "This file could not be read", file.reason)
        is PickedFile.TooLarge -> MapSourceImport.Rejected(
            file.name,
            "This file cannot be used as a base map",
            "The file is larger than ${file.limit}. A map source file is only a few lines of text.",
        )
        is PickedFile.Text -> try {
            val id = createId()
            val read = MobacMapSourceParser.read(file.text, id)
            val fromFileName = file.name.substringBeforeLast('.', missingDelimiterValue = file.name).replace('_', ' ')
            val label = cleanLabel(read.declaredName.orEmpty(), fallback = cleanLabel(fromFileName, fallback = DEFAULT_LABEL))
            val source = read.source.copy(name = label, imported = true)
            MapSourceImport.Usable(
                MapSourceCandidate(
                    id = id,
                    fileName = file.name,
                    xml = file.text,
                    source = source,
                    suggestedLabel = label,
                    upgradedToHttps = read.upgradedToHttps,
                    layerNames = read.layerNames,
                    sameAs = existing.firstOrNull { it.loadsTheSameTilesAs(source) }?.name,
                ),
            )
        } catch (e: MapSourceFormatException) {
            MapSourceImport.Rejected(file.name, "This file cannot be used as a base map", e.message ?: "It is not a map source file.")
        }
    }

    fun add(candidate: MapSourceCandidate, label: String): MapSource {
        sources.firstOrNull { it.id == candidate.id }?.let { return it } 
        val entry = ImportedMapSource(
            id = candidate.id,
            label = cleanLabel(label, fallback = candidate.suggestedLabel),
            xml = candidate.xml,
            fileName = candidate.fileName,
            addedAt = clock(),
        )
        val source = candidate.source.copy(name = entry.label)
        entries = entries + entry
        sources = sources + source
        persist()
        return source
    }

    fun rename(id: String, label: String) {
        val current = entries.firstOrNull { it.id == id } ?: return
        val cleaned = cleanLabel(label, fallback = current.label)
        if (cleaned == current.label) return
        entries = entries.map { if (it.id == id) it.copy(label = cleaned) else it }
        sources = sources.map { if (it.id == id) it.copy(name = cleaned) else it }
        persist()
    }

    fun remove(id: String): Removed? {
        val index = entries.indexOfFirst { it.id == id }
        if (index < 0) return null
        val removed = Removed(entries[index], index)
        entries = entries.filter { it.id != id }
        sources = sources.filter { it.id != id }
        persist()
        return removed
    }

    fun restore(removed: Removed) {
        if (entries.any { it.id == removed.entry.id }) return
        val source = toSource(removed.entry)
        entries = entries.toMutableList().apply { add(removed.index.coerceAtMost(size), removed.entry) }
        if (source != null) {
            val position = entries.take(entries.indexOf(removed.entry)).count { entry -> sources.any { it.id == entry.id } }
            sources = sources.toMutableList().apply { add(position, source) }
        }
        persist()
    }

    class Removed internal constructor(internal val entry: ImportedMapSource, internal val index: Int) {
        val label: String get() = entry.label
    }

    @Serializable
    private data class Stored(val version: Int = 1, val sources: List<ImportedMapSource> = emptyList())

    private fun load(): List<ImportedMapSource> =
        runCatching { store.read(KEY)?.let { json.decodeFromString<Stored>(it).sources } }
            .getOrNull().orEmpty()
            .distinctBy { it.id }

    private fun persist() {
        saveError = try {
            store.write(KEY, json.encodeToString(Stored(sources = entries)))
            null
        } catch (e: Exception) {
            e.message ?: "Your base maps could not be saved."
        }
    }

    private fun toSource(entry: ImportedMapSource): MapSource? =
        runCatching { MobacMapSourceParser.parse(entry.xml, entry.id).copy(name = entry.label, imported = true) }.getOrNull()

    private fun MapSource.loadsTheSameTilesAs(other: MapSource): Boolean =
        layers.size == other.layers.size && layers.indices.all { index ->
            val mine = layers[index]
            val theirs = other.layers[index]
            mine.urlTemplate == theirs.urlTemplate && mine.serverParts == theirs.serverParts &&
                mine.invertYCoordinate == theirs.invertYCoordinate
        }

    companion object {
        const val MAX_LABEL_LENGTH = 40

        const val DEFAULT_LABEL = "Imported map"

        const val ID_PREFIX = "imported_"

        private const val KEY = "basemaps"

        fun cleanLabel(text: String, fallback: String): String {
            val sb = StringBuilder(text.length)
            for (c in text) {
                val blank = c.isWhitespace() || c.isISOControl()
                if (!blank) sb.append(c) else if (sb.isNotEmpty() && sb.last() != ' ') sb.append(' ')
            }
            var cut = sb.trim().take(MAX_LABEL_LENGTH)
            if (cut.isNotEmpty() && cut.last().isHighSurrogate()) cut = cut.dropLast(1)
            return cut.trim().toString().ifEmpty { fallback }
        }
    }
}
