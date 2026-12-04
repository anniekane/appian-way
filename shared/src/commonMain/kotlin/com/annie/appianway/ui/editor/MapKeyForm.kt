package com.annie.appianway.ui.editor

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.annie.appianway.map.MarkerIcons
import com.annie.appianway.model.MapDocument
import com.annie.appianway.model.MapKeyEntry
import com.annie.appianway.model.MarkerPalette
import com.annie.appianway.util.newId

data class MarkerStyle(val icon: String, val color: Long)

fun markerStylesOf(document: MapDocument): List<MarkerStyle> =
    document.layers.asSequence().flatMap { it.points.asSequence() }.map { MarkerStyle(it.icon, it.color) }.distinct().toList()

@Stable
class MapKeyForm(
    initial: List<MapKeyEntry>,
    private val onMap: List<MarkerStyle> = emptyList(),
    private val createId: () -> String = ::newId,
) {
    var enabled by mutableStateOf(initial.isNotEmpty())
        private set

    private val entries = mutableStateListOf<MapKeyEntry>().apply { addAll(initial) }

    val lines: List<MapKeyEntry> get() = entries

    var pointingOut by mutableStateOf(false)
        private set

    fun switch(on: Boolean) {
        enabled = on
        if (on && entries.isEmpty()) add()
    }

    val canAdd: Boolean get() = entries.size < MapDocument.MAX_KEY_ENTRIES

    fun add(): String? {
        if (!canAdd) return null
        val style = nextStyle()
        val entry = MapKeyEntry(id = createId(), icon = style.icon, color = style.color)
        entries += entry
        return entry.id
    }

    fun remove(id: String) {
        entries.removeAll { it.id == id }
    }

    fun canMove(id: String, places: Int): Boolean {
        val from = entries.indexOfFirst { it.id == id }
        return from >= 0 && places != 0 && from + places in entries.indices
    }

    fun move(id: String, places: Int) {
        if (!canMove(id, places)) return
        val from = entries.indexOfFirst { it.id == id }
        entries.add(from + places, entries.removeAt(from))
    }

    fun setText(id: String, text: String) = update(id) { it.copy(text = text.replace('\n', ' ').replace('\r', ' ').take(MapDocument.MAX_KEY_TEXT_LENGTH)) }

    fun setIcon(id: String, icon: String) = update(id) { it.copy(icon = icon) }

    fun setColor(id: String, color: Long) = update(id) { it.copy(color = color) }

    fun setLabel(id: String, label: String) = update(id) { it.copy(label = label) }

    private fun update(id: String, change: (MapKeyEntry) -> MapKeyEntry) {
        val index = entries.indexOfFirst { it.id == id }
        if (index >= 0) entries[index] = change(entries[index])
    }

    fun lacksText(entry: MapKeyEntry): Boolean = pointingOut && enabled && entry.text.isBlank()

    val problem: String? get() = if (pointingOut) problemNow() else null

    private fun problemNow(): String? = when {
        !enabled -> null
        entries.isEmpty() -> "A map key needs at least one marker."
        entries.any { it.text.isBlank() } -> "Enter the marker's value."
        else -> null
    }

    fun result(): List<MapKeyEntry>? {
        if (!enabled) return emptyList()
        if (problemNow() != null) {
            pointingOut = true
            return null
        }
        return entries.map { entry ->
            entry.copy(
                text = entry.text.trim().replace(SPACES, " "),
                label = MarkerIcons.labelFor(entry.icon, entry.label),
            )
        }
    }

    private fun nextStyle(): MarkerStyle {
        val taken = entries.mapTo(HashSet()) { MarkerStyle(it.icon, it.color) }
        onMap.firstOrNull { it !in taken }?.let { return it }
        val icon = entries.lastOrNull()?.icon ?: MarkerPalette.DEFAULT_ICON
        val color = COLOR_ORDER.firstOrNull { MarkerStyle(icon, it) !in taken } ?: MarkerPalette.DEFAULT_COLOR
        return MarkerStyle(icon, color)
    }

    private companion object {
        val SPACES = Regex("\\s+")

        val COLOR_ORDER: List<Long> = listOf(MarkerPalette.DEFAULT_COLOR) + MarkerPalette.colors.filter { it != MarkerPalette.DEFAULT_COLOR }
    }
}
