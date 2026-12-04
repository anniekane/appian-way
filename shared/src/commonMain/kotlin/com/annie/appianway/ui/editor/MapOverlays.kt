package com.annie.appianway.ui.editor

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.annie.appianway.geo.CoordinateFormat
import com.annie.appianway.geo.LatLon
import com.annie.appianway.geo.niceFloor
import com.annie.appianway.map.LayerProblem
import com.annie.appianway.map.MapCameraState
import com.annie.appianway.map.TileProblem
import com.annie.appianway.mapsource.MapSource
import com.annie.appianway.model.MapLine
import com.annie.appianway.offline.OfflineMaps
import com.annie.appianway.ui.icons.AppIcons
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

private val OnMapTextStyle = TextStyle(
    color = Color.White,
    fontSize = 11.sp,
    fontWeight = FontWeight.Medium,
    shadow = Shadow(color = Color.Black, offset = Offset(0f, 0f), blurRadius = 5f),
)

private val OnMapCreditStyle = OnMapTextStyle.copy(fontSize = 10.sp, lineHeight = 13.sp)

@Composable
internal fun OnMapText(text: String, modifier: Modifier = Modifier, style: TextStyle = OnMapTextStyle) {
    val outline = with(LocalDensity.current) { 2.5.dp.toPx() }
    Box(modifier) {
        Text(
            text,
            style = style.copy(
                color = Color.Black.copy(alpha = 0.8f),
                shadow = null,
                drawStyle = Stroke(width = outline, join = StrokeJoin.Round),
            ),
        )
        Text(text, style = style)
    }
}

@Composable
fun MapButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 4.dp,
        modifier = modifier.size(44.dp),
    ) {
        IconButton(onClick = onClick, colors = IconButtonDefaults.iconButtonColors()) {
            Icon(icon, contentDescription = contentDescription, modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
fun ZoomControls(onZoomIn: () -> Unit, onZoomOut: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 4.dp,
        modifier = modifier.width(44.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            IconButton(onClick = onZoomIn) { Icon(AppIcons.Add, contentDescription = "Zoom in") }
            HorizontalDivider(Modifier.width(24.dp), color = MaterialTheme.colorScheme.outlineVariant)
            IconButton(onClick = onZoomOut) { Icon(AppIcons.Remove, contentDescription = "Zoom out") }
        }
    }
}

@Composable
fun EditorToolbar(editor: EditorState, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 4.dp,
        modifier = modifier.height(48.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
            IconButton(onClick = editor::undo, enabled = editor.canUndo) { Icon(AppIcons.Undo, contentDescription = "Undo") }
            IconButton(onClick = editor::redo, enabled = editor.canRedo) { Icon(AppIcons.Redo, contentDescription = "Redo") }
            VerticalDivider(Modifier.height(24.dp).padding(horizontal = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
            val placing = editor.tool == Tool.PlacePoint
            TextButton(
                onClick = { if (placing) editor.cancelTool() else editor.startPlacingPoint() },
                enabled = !editor.editing,
                modifier = Modifier.padding(horizontal = 2.dp),
            ) {
                Icon(AppIcons.AddLocation, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (placing) "Click map…" else "Add marker")
            }
            TextButton(
                onClick = editor::startLine,
                enabled = !editor.editing,
                modifier = Modifier.padding(horizontal = 2.dp),
            ) {
                Icon(AppIcons.Polyline, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Add line")
            }
        }
    }
}

@Composable
fun LineBanner(editor: EditorState, modifier: Modifier = Modifier) {
    val draft = editor.lineDraft ?: return
    val count = draft.points.size
    val text = when {
        count == 0 -> "Tap the map where the line starts"
        count < MapLine.MIN_POINTS -> "Tap where the line goes next"
        draft.closed -> "$count points, closed - tap to add more, drag a point to move it"
        else -> "$count points - tap to add more, drag a point to move it"
    }
    val buttons = ButtonDefaults.textButtonColors(
        contentColor = MaterialTheme.colorScheme.inversePrimary,
        disabledContentColor = MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.38f),
    )
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shadowElevation = 6.dp,
        modifier = modifier,
    ) {
        Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 12.dp)) {
                Icon(AppIcons.Polyline, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Text(text, style = MaterialTheme.typography.bodyMedium)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = editor::leaveLineDraft, colors = buttons) { Text("Cancel") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = editor::removeLastLinePoint, enabled = count > 0, colors = buttons) { Text("Remove last") }
                TextButton(onClick = editor::showLineForm, enabled = count >= MapLine.MIN_POINTS, colors = buttons) {
                    Text("Done", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun ToolBanner(editor: EditorState, modifier: Modifier = Modifier) {
    val text = when (val tool = editor.tool) {
        Tool.Browse -> return
        Tool.PlacePoint -> "Tap the map to place the point"
        is Tool.MovePoint -> {
            val name = editor.document.locate(tool.pointId)?.point?.name ?: "the point"
            "Tap the new location for “$name”"
        }
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shadowElevation = 6.dp,
        modifier = modifier,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp, end = 4.dp)) {
            Icon(AppIcons.AddLocation, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f, fill = false).padding(vertical = 12.dp))
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = editor::cancelTool) {
                Text("Cancel", color = MaterialTheme.colorScheme.inversePrimary)
            }
        }
    }
}

internal fun tileProblemText(source: MapSource, problems: List<LayerProblem>, online: Boolean? = null): String? {
    val first = problems.firstOrNull() ?: return null
    if (problems.size < source.layers.size) {
        val part =
            if (problems.size == 1) "one layer of this map: “${first.layer.layerName}”"
            else "${problems.size} of this map's ${source.layers.size} layers"
        return when (first.problem) {
            TileProblem.Unreachable -> "Can't load $part."
            TileProblem.Refused -> "A map server is refusing requests for $part."
            TileProblem.NotImagery -> "A map server isn't sending map imagery for $part."
            TileProblem.NoImagery -> "There is nothing to show here of $part."
            TileProblem.Offline ->
                if (problems.size == 1) "Offline mode-- the layer “${first.layer.layerName}” isn't downloaded here"
                else "Offline mode-- ${problems.size} of this map's ${source.layers.size} layers aren't downloaded here"
        }
    }
    return when (first.problem) {
        TileProblem.Unreachable -> if (online == true) "This base map's server can't be reached." else "Can't load map imagery."
        TileProblem.Refused -> "The map server is refusing requests right now."
        TileProblem.NotImagery -> "The map server isn't sending map imagery."
        TileProblem.NoImagery -> "This base map has nothing to show here."
        TileProblem.Offline -> "Offline mode-- this base map isn't downloaded here"
    }
}

@Composable
fun rememberBaseMapsKeptHere(camera: MapCameraState, offline: OfflineMaps): State<Set<String>> =
    remember(camera, offline) {
        derivedStateOf {
            if (!offline.available) {
                emptySet()
            } else {
                val place = if (camera.hasViewport) camera.screenToLatLon(camera.focusPoint) else camera.position.let { LatLon(it.lat, it.lon) }
                offline.sourcesKeptAt(place.lat, place.lon)
            }
        }
    }

@Composable
fun TileProblemChip(
    source: MapSource,
    problems: List<LayerProblem>,
    modifier: Modifier = Modifier,
    keptHere: Boolean = false,
    online: Boolean? = null,
) {
    val problem = tileProblemText(source, problems, online) ?: return
    val offlineMode = problems.all { it.problem == TileProblem.Offline }
    val usingDownload = keptHere && problems.all { it.problem == TileProblem.Unreachable || it.problem == TileProblem.Offline }
    val calm = usingDownload || offlineMode || problems.all { it.problem == TileProblem.NoImagery }
    Surface(
        shape = RoundedCornerShape(50),
        color = if (calm) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.errorContainer,
        contentColor = if (calm) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onErrorContainer,
        shadowElevation = 3.dp,
        modifier = modifier,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            Icon(if (usingDownload) AppIcons.OfflinePin else AppIcons.CloudOff, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                when {
                    usingDownload && offlineMode -> "Offline mode-- showing downloads"
                    usingDownload -> "No connection-- showing downloads"
                    else -> problem
                },
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

private data class Scale(val label: String, val widthPx: Int)

@Composable
fun ScaleBar(camera: MapCameraState, imperial: Boolean, onToggleUnits: () -> Unit, modifier: Modifier = Modifier) {
    val maxWidthPx = with(LocalDensity.current) { 96.dp.toPx() }

    val scale by remember(camera, imperial, maxWidthPx) {
        derivedStateOf {
            val metersPerPixel = if (camera.hasViewport) camera.metersPerPixel() else 0.0
            if (metersPerPixel <= 0.0 || metersPerPixel.isNaN()) {
                null
            } else {
                val unit = if (!imperial) 1.0 else 0.3048
                var length = niceFloor(maxWidthPx * metersPerPixel / unit) 
                var meters = length * unit
                if (imperial && length >= 5280.0) {
                    length = niceFloor(maxWidthPx * metersPerPixel / 1609.344)
                    meters = length * 1609.344
                }
                Scale(CoordinateFormat.distance(meters, imperial), (meters / metersPerPixel).roundToInt())
            }
        }
    }
    val current = scale ?: return

    Column(
        modifier = modifier
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClickLabel = "Switch units",
                onClick = onToggleUnits,
            )
            .padding(4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        OnMapText(current.label)
        val widthDp = with(LocalDensity.current) { current.widthPx.toDp() }
        Canvas(Modifier.width(widthDp).height(6.dp)) {
            val y = size.height - 1.5.dp.toPx()
            val tick = size.height
            fun draw(color: Color, width: Float) {
                drawLine(color, Offset(0f, y), Offset(size.width, y), strokeWidth = width, cap = StrokeCap.Square)
                drawLine(color, Offset(0f, y), Offset(0f, y - tick + width), strokeWidth = width, cap = StrokeCap.Square)
                drawLine(color, Offset(size.width, y), Offset(size.width, y - tick + width), strokeWidth = width, cap = StrokeCap.Square)
            }
            draw(Color.Black.copy(alpha = 0.7f), 3.5.dp.toPx())
            draw(Color.White, 1.5.dp.toPx())
        }
    }
}

private const val CREDIT_IN_FULL_MILLIS = 5_000L

@Composable
fun MapSourceLabel(source: MapSource, camera: MapCameraState, shown: SnapshotStateList<String>, modifier: Modifier = Modifier) {
    if (source.credits.isEmpty()) {
        OnMapText(source.name, modifier.padding(4.dp))
        return
    }
    var reading by remember(source.id) { mutableStateOf(false) }
    val inFull = source.id !in shown
    if (inFull) {
        LaunchedEffect(source.id, camera) {
            withTimeoutOrNull(CREDIT_IN_FULL_MILLIS) { snapshotFlow { camera.isMoving }.dropWhile { it }.first { it } }
            if (source.id !in shown) shown += source.id
        }
    }
    AnimatedContent(targetState = inFull, modifier = modifier, label = "map credit") { full ->
        if (full) {
            OnMapText(
                creditLine(listOf(source)),
                Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClickLabel = "Show the map credits", role = Role.Button) { reading = true }
                    .padding(4.dp),
                style = OnMapCreditStyle,
            )
        } else {
            CreditsButton(onClick = { reading = true })
        }
    }
    if (reading) MapCreditsDialog(listOf(source), onDismiss = { reading = false })
}

@Composable
private fun CreditsButton(onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickable(onClickLabel = "Show the map credits", role = Role.Button, onClick = onClick),
    ) {
        Icon(
            AppIcons.Info,
            contentDescription = "Map credits",
            tint = Color.White,
            modifier = Modifier.size(20.dp).background(Color.Black.copy(alpha = 0.45f), CircleShape),
        )
    }
}

internal fun creditLine(sources: List<MapSource>): String =
    sources.flatMap { it.credits }.map { it.text }.distinct().joinToString(" - ")

@Composable
fun MapCreditsDialog(sources: List<MapSource>, onDismiss: () -> Unit) {
    val browser = LocalUriHandler.current
    val credited = sources.filter { it.credits.isNotEmpty() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Map credits") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                for (source in credited) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(source.name, style = MaterialTheme.typography.titleSmall)
                        for (credit in source.credits) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(credit.text, style = MaterialTheme.typography.bodyMedium)
                                for (link in credit.links) {
                                    Text(
                                        link.removePrefix("https://").trimEnd('/'),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        textDecoration = TextDecoration.Underline,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(4.dp))
                                            .clickable(onClickLabel = "Open in the browser", role = Role.Button) { runCatching { browser.openUri(link) } }
                                            .padding(vertical = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
