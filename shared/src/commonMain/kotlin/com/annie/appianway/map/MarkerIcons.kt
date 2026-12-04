package com.annie.appianway.map

import com.annie.appianway.model.MarkerPalette
import com.annie.appianway.ui.icons.SymbolPaths

enum class MarkerShape {
    Pin,
    Circle, Square, Diamond,
    Glyph,
}

class MarkerIcon(val id: String, val label: String, val shape: MarkerShape, val glyphPath: String? = null) {
    val supportsLabel: Boolean
        get() = shape == MarkerShape.Circle || shape == MarkerShape.Square || shape == MarkerShape.Diamond

    fun labelFor(text: String): String = if (supportsLabel) MarkerLabel.clean(text) else ""
}

// the diamond, circle or square can fit two characters 
object MarkerLabel {
    const val MAX_LENGTH = 2
    fun clean(input: String): String = input.filter { it.isLetterOrDigit() }.uppercase().take(MAX_LENGTH)
}

object MarkerIcons {
    val all: List<MarkerIcon> = listOf(
        MarkerIcon(MarkerPalette.DEFAULT_ICON, "Pin", MarkerShape.Pin),
        MarkerIcon("circle", "Circle", MarkerShape.Circle),
        MarkerIcon("square", "Square", MarkerShape.Square),
        MarkerIcon("diamond", "Diamond", MarkerShape.Diamond),
        MarkerIcon("star", "Star", MarkerShape.Glyph, SymbolPaths.G_STAR),
        MarkerIcon("heart", "Favorite", MarkerShape.Glyph, SymbolPaths.G_HEART),
        MarkerIcon("flag", "Flag", MarkerShape.Glyph, SymbolPaths.G_FLAG),
        MarkerIcon("home", "Home", MarkerShape.Glyph, SymbolPaths.G_HOME),
        MarkerIcon("work", "Work", MarkerShape.Glyph, SymbolPaths.G_WORK),
        MarkerIcon("school", "School", MarkerShape.Glyph, SymbolPaths.G_SCHOOL),
        MarkerIcon("food", "Food", MarkerShape.Glyph, SymbolPaths.G_FOOD),
        MarkerIcon("cafe", "Café", MarkerShape.Glyph, SymbolPaths.G_CAFE),
        MarkerIcon("bar", "Bar", MarkerShape.Glyph, SymbolPaths.G_BAR),
        MarkerIcon("lodging", "Lodging", MarkerShape.Glyph, SymbolPaths.G_LODGING),
        MarkerIcon("shopping", "Shopping", MarkerShape.Glyph, SymbolPaths.G_SHOPPING),
        MarkerIcon("medical", "Medical", MarkerShape.Glyph, SymbolPaths.G_MEDICAL),
        MarkerIcon("museum", "Museum", MarkerShape.Glyph, SymbolPaths.G_MUSEUM),
        MarkerIcon("castle", "Castle", MarkerShape.Glyph, SymbolPaths.G_CASTLE),
        MarkerIcon("church", "Place of worship", MarkerShape.Glyph, SymbolPaths.G_CHURCH),
        MarkerIcon("camera", "Photo spot", MarkerShape.Glyph, SymbolPaths.G_CAMERA),
        MarkerIcon("viewpoint", "Viewpoint", MarkerShape.Glyph, SymbolPaths.G_VIEWPOINT),
        MarkerIcon("camping", "Camping", MarkerShape.Glyph, SymbolPaths.G_CAMPING),
        MarkerIcon("hiking", "Hiking", MarkerShape.Glyph, SymbolPaths.G_HIKING),
        MarkerIcon("mountain", "Mountain", MarkerShape.Glyph, SymbolPaths.G_MOUNTAIN),
        MarkerIcon("forest", "Forest", MarkerShape.Glyph, SymbolPaths.G_FOREST),
        MarkerIcon("beach", "Beach", MarkerShape.Glyph, SymbolPaths.G_BEACH),
        MarkerIcon("water", "Water", MarkerShape.Glyph, SymbolPaths.G_WATER),
        MarkerIcon("anchor", "Anchorage", MarkerShape.Glyph, SymbolPaths.G_ANCHOR),
        MarkerIcon("car", "Car", MarkerShape.Glyph, SymbolPaths.G_CAR),
        MarkerIcon("parking", "Parking", MarkerShape.Glyph, SymbolPaths.G_PARKING),
        MarkerIcon("fuel", "Fuel", MarkerShape.Glyph, SymbolPaths.G_FUEL),
        MarkerIcon("bike", "Cycling", MarkerShape.Glyph, SymbolPaths.G_BIKE),
        MarkerIcon("bus", "Bus", MarkerShape.Glyph, SymbolPaths.G_BUS),
        MarkerIcon("train", "Train", MarkerShape.Glyph, SymbolPaths.G_TRAIN),
        MarkerIcon("plane", "Airport", MarkerShape.Glyph, SymbolPaths.G_PLANE),
        MarkerIcon("boat", "Boat", MarkerShape.Glyph, SymbolPaths.G_BOAT),
        MarkerIcon("warning", "Warning", MarkerShape.Glyph, SymbolPaths.G_WARNING),
        MarkerIcon("info", "Information", MarkerShape.Glyph, SymbolPaths.G_INFO),
        MarkerIcon("target", "Target", MarkerShape.Glyph, SymbolPaths.G_TARGET),
        MarkerIcon("bolt", "Power", MarkerShape.Glyph, SymbolPaths.G_BOLT),
    )

    val default: MarkerIcon = all.first()

    private val byId = all.associateBy { it.id }

    operator fun get(id: String): MarkerIcon = byId[id] ?: default

    fun labelFor(iconId: String, text: String): String = byId[iconId]?.labelFor(text) ?: MarkerLabel.clean(text)
}
