package com.annie.appianway.ui.editor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.annie.appianway.geo.CoordinateFormat
import com.annie.appianway.geo.LatLon
import com.annie.appianway.map.LineImage
import com.annie.appianway.map.MarkerImage
import com.annie.appianway.model.LineRef
import com.annie.appianway.search.PlaceResult
import com.annie.appianway.ui.common.BackHandler
import com.annie.appianway.ui.icons.AppIcons
import kotlinx.coroutines.flow.drop

@Composable
fun MapSearchBar(
    editor: EditorState,
    mapFocus: FocusRequester,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    maxResultsHeight: Dp = 360.dp,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    MapSearchBar(
        search = editor.search,
        mapFocus = mapFocus,
        onPlace = editor::showPlace,
        onCoordinate = editor::showCoordinate,
        onPoint = { editor.selectPoint(it, reveal = true) },
        onLine = if (editor.lineDraft == null) ({ editor.selectLine(it, reveal = true) }) else null,
        modifier = modifier,
        onBack = onBack,
        maxResultsHeight = maxResultsHeight,
        trailing = trailing,
    )
}

@Composable
fun MapSearchBar(
    search: SearchState,
    mapFocus: FocusRequester,
    onPlace: (PlaceResult) -> Unit,
    onCoordinate: (LatLon) -> Unit,
    onPoint: (pointId: String) -> Unit,
    modifier: Modifier = Modifier,
    onLine: ((lineId: String) -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    backLabel: String = "Back to your maps",
    maxResultsHeight: Dp = 360.dp,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    var fieldFocused by remember { mutableStateOf(false) }
    LaunchedEffect(search, mapFocus) {
        snapshotFlow { search.expanded }.drop(1).collect { expanded ->
            if (!expanded && fieldFocused) {
                runCatching { mapFocus.requestFocus() }.onFailure { focusManager.clearFocus() }
                keyboard?.hide()
            }
        }
    }

    fun dismiss() {
        search.stopLooking()
        search.expanded = false
    }

    fun submit() {
        val coordinate = search.coordinate
        if (coordinate != null) {
            dismiss()
            onCoordinate(coordinate)
        } else if (!search.placesOnline) {
            val point = search.mapMatches.firstOrNull()
            val line = search.lineMatches.firstOrNull()?.takeIf { onLine != null }
            if (point != null) {
                dismiss()
                onPoint(point.point.id)
            } else if (line != null) {
                dismiss()
                onLine?.invoke(line.line.id)
            }
        } else {
            search.submit { best ->
                dismiss()
                onPlace(best)
            }
        }
    }

    BackHandler(enabled = search.expanded) { dismiss() }

    val fieldInteractions = remember { MutableInteractionSource() }
    LaunchedEffect(fieldInteractions) {
        fieldInteractions.interactions.collect { if (it is PressInteraction.Press) search.expanded = true }
    }

    Column(modifier) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 4.dp,
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
                when {
                    search.expanded -> IconButton(onClick = { dismiss() }) {
                        Icon(AppIcons.ArrowBack, contentDescription = "Close search")
                    }
                    onBack != null -> IconButton(onClick = onBack) {
                        Icon(AppIcons.ArrowBack, contentDescription = backLabel)
                    }
                    else -> Icon(
                        AppIcons.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp).size(24.dp),
                    )
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (search.query.isEmpty()) {
                        Text(
                            when {
                                search.placesOnline -> "Search places, addresses, coordinates"
                                search.hasMap -> "Offline mode: coordinates, points"
                                else -> "Offline mode: coordinates"
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = search.query,
                        onValueChange = { text ->
                            if (text != search.query) search.expanded = true
                            search.onQueryChange(text)
                        },
                        interactionSource = fieldInteractions,
                        singleLine = true,
                        textStyle = LocalTextStyle.current.merge(MaterialTheme.typography.bodyLarge)
                            .copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { submit() }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { fieldFocused = it.isFocused }
                            .onPreviewKeyEvent { event ->
                                when {
                                    event.type != KeyEventType.KeyDown -> false
                                    event.key == Key.Enter || event.key == Key.NumPadEnter -> {
                                        submit()
                                        true
                                    }
                                    event.key == Key.Escape -> {
                                        dismiss()
                                        true
                                    }
                                    else -> false
                                }
                            },
                    )
                }
                when {
                    search.loading -> CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.padding(horizontal = 12.dp).size(20.dp))
                    search.query.isNotEmpty() -> IconButton(onClick = { search.clear() }) {
                        Icon(AppIcons.Close, contentDescription = "Clear search")
                    }
                }
                trailing()
            }
        }

        AnimatedVisibility(
            visible = search.expanded,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shadowElevation = 6.dp,
                modifier = Modifier.padding(top = 8.dp).fillMaxWidth(),
            ) {
                SearchResults(
                    search = search,
                    lineMatches = if (onLine != null) search.lineMatches else emptyList(),
                    maxHeight = maxResultsHeight,
                    onChoosePlace = { place ->
                        dismiss()
                        onPlace(place)
                    },
                    onChooseCoordinate = { submit() },
                    onChoosePoint = { pointId ->
                        dismiss()
                        onPoint(pointId)
                    },
                    onChooseLine = { lineId ->
                        dismiss()
                        onLine?.invoke(lineId)
                    },
                )
            }
        }
    }
}

@Composable
private fun SearchResults(
    search: SearchState,
    lineMatches: List<LineRef>,
    maxHeight: Dp,
    onChoosePlace: (PlaceResult) -> Unit,
    onChooseCoordinate: () -> Unit,
    onChoosePoint: (String) -> Unit,
    onChooseLine: (String) -> Unit,
) {
    val coordinate = search.coordinate
    val mapMatches = search.mapMatches
    val onMap = mapMatches.isNotEmpty() || lineMatches.isNotEmpty()
    val results = search.results
    val error = search.error

    LazyColumn(Modifier.heightIn(max = maxHeight)) {
        if (coordinate != null) {
            item(key = "coordinate") {
                ResultRow(
                    leading = { ResultIcon(AppIcons.PinDrop) },
                    title = "Go to ${CoordinateFormat.decimal(coordinate.lat, coordinate.lon)}",
                    subtitle = CoordinateFormat.dms(coordinate.lat, coordinate.lon),
                    onClick = onChooseCoordinate,
                )
            }
        }

        if (onMap) {
            item(key = "map-header") { SectionLabel("On this map") }
            items(mapMatches, key = { "point:${it.point.id}" }) { ref ->
                ResultRow(
                    leading = { MarkerImage(ref.point.icon, ref.point.color, size = 26.dp, label = ref.point.label) },
                    title = ref.point.name,
                    subtitle = ref.layer.name,
                    onClick = { onChoosePoint(ref.point.id) },
                )
            }
            items(lineMatches, key = { "line:${it.line.id}" }) { ref ->
                ResultRow(
                    leading = { LineImage(ref.line.color, size = 26.dp, closed = ref.line.closed) },
                    title = ref.line.name,
                    subtitle = "${ref.layer.name} - line of ${ref.line.points.size} points",
                    onClick = { onChooseLine(ref.line.id) },
                )
            }
        }

        if (results.isNotEmpty()) {
            if (onMap) item(key = "places-header") { SectionLabel("Places") }
            items(results.size, key = { "place-$it" }) { index ->
                val place = results[index]
                ResultRow(
                    leading = { ResultIcon(AppIcons.LocationOn) },
                    title = place.name,
                    subtitle = listOfNotNull(place.category, place.detail.takeIf { it.isNotBlank() }).joinToString(" - "),
                    onClick = { onChoosePlace(place) },
                )
            }
        }

        when {
            !search.placesOnline -> item(key = "offline") {
                Notice(
                    AppIcons.CloudOff,
                    if (search.hasMap) {
                        "Offline mode is on, so places and addresses are not searched. Coordinates and the names of already-existing points work."
                    } else {
                        "Offline mode is on, so places and addresses are not searched. Coordinates still work."
                    },
                )
            }
            error != null -> item(key = "error") { Notice(AppIcons.CloudOff, error) }
            search.noResults -> item(key = "none") {
                Notice(AppIcons.Search, "Nothing found for “${search.query.trim()}”. Check the spelling or try a nearby area.")
            }
            coordinate == null && results.isEmpty() && !onMap && !search.loading -> item(key = "hint") {
                Notice(
                    AppIcons.TravelExplore,
                    if (search.query.isBlank()) {
                        "Find a place by name or address, or enter coordinates."
                    } else {
                        "Press search to look for “${search.query.trim()}”."
                    },
                )
            }
        }

        if (results.isNotEmpty()) {
            item(key = "attribution") {
                Column {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text(
                        "Search results © OpenStreetMap contributors",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun ResultIcon(icon: ImageVector) {
    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
}

@Composable
private fun ResultRow(leading: @Composable () -> Unit, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { leading() }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun Notice(icon: ImageVector, text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        ResultIcon(icon)
        Spacer(Modifier.width(14.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
