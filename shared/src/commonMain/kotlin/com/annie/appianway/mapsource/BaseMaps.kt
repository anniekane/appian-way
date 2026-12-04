package com.annie.appianway.mapsource

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.annie.appianway.data.KeyValueStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// user's xml file base maps
@Stable
class BaseMaps(private val store: KeyValueStore, val imported: ImportedMapSources) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    var builtIn: List<MapSource> by mutableStateOf(emptyList())
        private set

    private var kept: Kept by mutableStateOf(load())

    private var ownSaveError: String? by mutableStateOf(null)

    val saveError: String? get() = ownSaveError ?: imported.saveError

    val sources: List<MapSource> by derivedStateOf {
        inOrder(builtIn.filter { it.id !in kept.removed } + imported.sources, kept.order)
    }

    fun builtInRead(sources: List<MapSource>) {
        builtIn = sources.distinctBy { it.id }
    }

    fun find(id: String): MapSource? = sources.firstOrNull { it.id == id }

    fun canMove(id: String, places: Int): Boolean {
        val all = sources
        val from = all.indexOfFirst { it.id == id }
        return from >= 0 && places != 0 && from + places in all.indices
    }

    fun move(id: String, places: Int) {
        if (!canMove(id, places)) return
        val showing = sources.map { it.id }
        val neighbor = showing[showing.indexOf(id) + places]
        val order = (kept.order + wholeOrder()).distinct().toMutableList()
        order.remove(id)
        order.add(order.indexOf(neighbor) + if (places > 0) 1 else 0, id)
        keep(kept.copy(order = order))
    }

    fun remove(id: String): Removed? {
        if (sources.none { it.id == id }) return null
        val own = builtIn.firstOrNull { it.id == id }
        if (own != null) {
            keep(kept.copy(removed = kept.removed + id))
            return Removed(own.name, builtInId = id, imported = null)
        }
        return imported.remove(id)?.let { Removed(it.label, builtInId = null, imported = it) }
    }

    fun restore(removed: Removed) {
        removed.builtInId?.let(::putBack)
        removed.imported?.let(imported::restore)
    }

    class Removed internal constructor(
        val label: String,
        internal val builtInId: String?,
        internal val imported: ImportedMapSources.Removed?,
    )

    val removedBuiltIn: List<MapSource> get() = builtIn.filter { it.id in kept.removed }

    fun putBack(id: String) {
        if (id in kept.removed) keep(kept.copy(removed = kept.removed - id))
    }

    fun putBackAll() {
        if (kept.removed.isNotEmpty()) keep(kept.copy(removed = emptyList()))
    }

    @Serializable
    private data class Kept(
        val version: Int = 1,
        val order: List<String> = emptyList(),
        val removed: List<String> = emptyList(),
    )

    private fun wholeOrder(): List<String> = inOrder(builtIn + imported.sources, kept.order).map { it.id }

    private fun load(): Kept = runCatching { store.read(KEY)?.let { json.decodeFromString<Kept>(it) } }.getOrNull() ?: Kept()

    private fun keep(changed: Kept) {
        kept = changed.copy(order = changed.order.distinct(), removed = changed.removed.distinct())
        ownSaveError = try {
            store.write(KEY, json.encodeToString(kept))
            null
        } catch (e: Exception) {
            e.message ?: "Your base maps could not be saved."
        }
    }

    companion object {
        private const val KEY = "basemap_order"

        internal fun inOrder(candidates: List<MapSource>, order: List<String>): List<MapSource> {
            val each = candidates.distinctBy { it.id }
            if (order.isEmpty()) return each
            val place = HashMap<String, Int>(order.size * 2)
            order.forEachIndexed { index, id -> if (id !in place) place[id] = index }
            return each.withIndex()
                .sortedWith(compareBy({ place[it.value.id] ?: Int.MAX_VALUE }, { it.index }))
                .map { it.value }
        }
    }
}
