package com.annie.appianway.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.annie.appianway.geo.CoordinateFormat
import com.annie.appianway.geo.toFixed
import com.annie.appianway.map.LineImage
import com.annie.appianway.map.MarkerImage
import com.annie.appianway.model.LinePoint
import com.annie.appianway.model.MapLine
import com.annie.appianway.model.MarkerPalette
import com.annie.appianway.ui.icons.AppIcons
import kotlin.math.roundToLong

class PointInfoActions(
    val onRoute: (lat: Double, lon: Double, name: String) -> Unit,
    val onRouteToLine: (MapLine) -> Unit,
    val onCopyCoordinates: (String) -> Unit,
    val onClose: () -> Unit,
)

@Composable
fun PointInfoCard(
    editor: EditorState,
    selection: Selection,
    routeAppName: String,
    actions: PointInfoActions,
    modifier: Modifier = Modifier,
    imperial: Boolean = false,
) {
    val pointRef = (selection as? Selection.Point)?.let { editor.document.locate(it.pointId) }
    if (selection is Selection.Point && pointRef == null) return
    val lineRef = (selection as? Selection.Line)?.let { editor.document.locateLine(it.lineId) }
    if (selection is Selection.Line && lineRef == null) return
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 2.dp,
        shadowElevation = 6.dp,
    ) {
        when (selection) {
            is Selection.Point -> {
                val ref = pointRef ?: return@Surface
                val point = ref.point
                InfoLayout(
                    title = point.name,
                    subtitle = ref.layer.name,
                    body = point.description,
                    actions = actions,
                    image = { MarkerImage(point.icon, point.color, size = 32.dp, label = point.label) },
                    details = { Coordinates(point.lat, point.lon, actions) },
                ) {
                    RouteButton(routeAppName, primary = true) { actions.onRoute(point.lat, point.lon, point.name) }
                    if (!editor.readOnly) {
                        Spacer(Modifier.weight(1f))
                        CardIconButton(AppIcons.Edit, "Edit") { editor.editPoint(point.id) }
                        CardIconButton(AppIcons.OpenWith, "Move") { editor.startMovingPoint(point.id) }
                        CardIconButton(AppIcons.Delete, "Delete") { editor.deletePoint(point.id) }
                    }
                }
            }
            is Selection.Line -> {
                val ref = lineRef ?: return@Surface
                val line = ref.line
                InfoLayout(
                    title = line.name,
                    subtitle = ref.layer.name,
                    body = line.description,
                    actions = actions,
                    image = { LineImage(line.color, size = 32.dp, closed = line.closed) },
                    details = { LineDetails(line, imperial, onPoint = { editor.showLinePoint(line.id, it.id) }) },
                ) {
                    RouteButton(routeAppName, primary = true) { actions.onRouteToLine(line) }
                    if (!editor.readOnly) {
                        Spacer(Modifier.weight(1f))
                        CardIconButton(AppIcons.Edit, "Edit") { editor.editLine(line.id) }
                        CardIconButton(AppIcons.Delete, "Delete") { editor.deleteLine(line.id) }
                    }
                }
            }
            is Selection.Place -> {
                val drawing = editor.lineDraft != null
                InfoLayout(
                    title = selection.name,
                    subtitle = null,
                    body = selection.detail,
                    actions = actions,
                    image = { MarkerImage(MarkerPalette.DEFAULT_ICON, MarkerPalette.SEARCH_RESULT_COLOR, size = 32.dp) },
                    details = { Coordinates(selection.lat, selection.lon, actions) },
                ) {
                    if (drawing) {
                        Button(
                            onClick = { editor.addSelectedPlaceToLine() },
                            contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                        ) {
                            Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Add to line")
                        }
                        Spacer(Modifier.width(8.dp))
                    } else if (!editor.readOnly) {
                        Button(
                            onClick = { editor.addSelectedPlaceToMap() },
                            contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                        ) {
                            Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Add to map")
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                    RouteButton(routeAppName, primary = editor.readOnly && !drawing) { actions.onRoute(selection.lat, selection.lon, selection.name) }
                }
            }
        }
    }
}

@Composable
private fun InfoLayout(
    title: String,
    subtitle: String?,
    body: String,
    actions: PointInfoActions,
    image: @Composable () -> Unit,
    details: @Composable ColumnScope.() -> Unit,
    buttons: @Composable RowScope.() -> Unit,
) {
    Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            image()
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(onClick = actions.onClose) {
                Icon(AppIcons.Close, contentDescription = "Close")
            }
        }

        if (body.isNotBlank()) {
            SelectionContainer {
                Text(
                    body,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .padding(end = 8.dp, top = 2.dp)
                        .heightIn(max = 132.dp)
                        .verticalScroll(rememberScrollState()),
                )
            }
        }

        details()

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Start,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp, end = 4.dp),
            content = buttons,
        )
    }
}

@Composable
private fun Coordinates(lat: Double, lon: Double, actions: PointInfoActions) {
    // 5 decimals
    val coordinates = CoordinateFormat.decimal(lat, lon)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .padding(top = 6.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClickLabel = "Copy coordinates") { actions.onCopyCoordinates(coordinates) }
            .padding(vertical = 6.dp, horizontal = 2.dp),
    ) {
        Icon(
            AppIcons.LocationOn,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(coordinates, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(8.dp))
        Icon(
            AppIcons.ContentCopy,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(14.dp),
        )
    }
}

// how many points a line has and how long it is
@Composable
private fun LineDetails(line: MapLine, imperial: Boolean, onPoint: (LinePoint) -> Unit) {
    val length = remember(line.points, line.closed) { line.lengthMeters() }
    val named = remember(line.points) { line.points.filter { it.name.isNotBlank() } }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(top = 6.dp).padding(vertical = 6.dp, horizontal = 2.dp),
    ) {
        Icon(
            AppIcons.Polyline,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            "${line.points.size} points - ${lengthText(length, imperial)}${if (line.closed && line.points.size > 2) " around" else ""}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (named.isNotEmpty()) {
        LazyColumn(Modifier.heightIn(max = 108.dp).padding(end = 8.dp)) {
            items(named, key = { it.id }) { point ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClickLabel = "Show on the map", role = Role.Button) { onPoint(point) }
                        .padding(vertical = 7.dp, horizontal = 5.dp),
                ) {
                    Box(Modifier.size(10.dp).background(Color(line.color), CircleShape))
                    Spacer(Modifier.width(9.dp))
                    Text(point.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

// asks which point of a line to route to
@Composable
internal fun RoutePointDialog(line: MapLine, routeAppName: String, onChoose: (LinePoint) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Route to which point?") },
        text = {
            LazyColumn(Modifier.heightIn(max = 336.dp)) {
                itemsIndexed(line.points, key = { _, point -> point.id }) { index, point ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClickLabel = "Open in $routeAppName", role = Role.Button) { onChoose(point) }
                            .heightIn(min = 48.dp)
                            .padding(vertical = 6.dp, horizontal = 8.dp),
                    ) {
                        Box(Modifier.size(10.dp).background(Color(line.color), CircleShape))
                        Spacer(Modifier.width(12.dp))
                        Text(
                            linePointTitle(point, index),
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (point.name.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

internal fun linePointTitle(point: LinePoint, index: Int): String = point.name.trim().ifEmpty { "Point ${index + 1}" }

internal fun routeLabel(line: MapLine, point: LinePoint): String =
    if (point.name.isBlank()) line.name else "${point.name.trim()}, ${line.name}"

internal fun lengthText(meters: Double, imperial: Boolean): String {
    val small = (if (imperial) meters / 0.3048 else meters).roundToLong()
    if (small < 1000) return "$small ${if (imperial) "ft" else "m"}"
    val large = if (imperial) meters / 1609.344 else meters / 1000.0
    return "${if (large < 99.95) large.toFixed(1) else large.roundToLong().toString()} ${if (imperial) "mi" else "km"}"
}

@Composable
private fun RouteButton(routeAppName: String, primary: Boolean, onClick: () -> Unit) {
    val content: @Composable RowScope.() -> Unit = {
        Icon(AppIcons.Directions, contentDescription = "Open in $routeAppName", modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("Route")
    }
    if (primary) {
        Button(onClick = onClick, contentPadding = ButtonDefaults.ButtonWithIconContentPadding, content = content)
    } else {
        FilledTonalButton(onClick = onClick, contentPadding = ButtonDefaults.ButtonWithIconContentPadding, content = content)
    }
}

@Composable
private fun CardIconButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(icon, contentDescription = label, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
