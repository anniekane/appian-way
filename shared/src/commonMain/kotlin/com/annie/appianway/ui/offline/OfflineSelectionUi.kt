package com.annie.appianway.ui.offline

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.annie.appianway.geo.Mercator
import com.annie.appianway.geo.toFixed
import com.annie.appianway.map.MapCameraState
import com.annie.appianway.mapsource.MapSource
import com.annie.appianway.offline.OfflineArea
import com.annie.appianway.offline.OfflineEstimator
import com.annie.appianway.offline.OfflineMaps
import com.annie.appianway.offline.OfflinePlan
import com.annie.appianway.offline.OfflineRegion
import com.annie.appianway.offline.WorldOutline
import com.annie.appianway.offline.toWorldOutline
import com.annie.appianway.ui.editor.OnMapText
import com.annie.appianway.ui.icons.AppIcons
import com.annie.appianway.util.formatBytes
import com.annie.appianway.util.formatCount
import com.annie.appianway.util.formatDistance
import kotlin.math.roundToInt

private val HandleSize = 36.dp
private val ShapeLine = Color.White
private val ShapeCasing = Color.Black.copy(alpha = 0.55f)
private val ShapeFill = Color.White.copy(alpha = 0.16f)

@Composable
fun OfflineMapOverlay(
    camera: MapCameraState,
    kept: List<OfflineRegion>,
    focusedId: String?,
    selection: OfflineSelection?,
    imperial: Boolean,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    if (selection != null) {
        SideEffect {
            with(density) {
                selection.handleReachPx = 30.dp.toPx()
                selection.strokeStepPx = 3.dp.toPx()
            }
        }
    }
    val keptAreas = kept.map { it.id to it.area }
    val keptOutlines = remember(keptAreas) { keptAreas.map { (id, area) -> id to area.toWorldOutline() } }
    val area = selection?.area
    val outline = remember(area) { area?.toWorldOutline() }
    val circleTool = selection?.tool == AreaTool.Circle

    Box(modifier) {
        Canvas(Modifier.matchParentSize()) {
            val thin = 1.5.dp.toPx()
            val dashes = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))
            for ((id, keptOutline) in keptOutlines) {
                if (id == focusedId) continue
                val path = pathOf(camera, keptOutline)
                drawPath(path, ShapeCasing, style = Stroke(thin * 2, join = StrokeJoin.Round))
                drawPath(path, ShapeLine, style = Stroke(thin, join = StrokeJoin.Round, pathEffect = dashes))
            }
            keptOutlines.firstOrNull { it.first == focusedId }?.let { (_, focused) ->
                val path = pathOf(camera, focused)
                drawPath(path, ShapeFill)
                drawPath(path, ShapeCasing, style = Stroke(4.5.dp.toPx(), join = StrokeJoin.Round))
                drawPath(path, ShapeLine, style = Stroke(2.5.dp.toPx(), join = StrokeJoin.Round))
            }

            if (outline != null) {
                val path = pathOf(camera, outline)
                drawPath(path, ShapeFill)
                drawPath(path, ShapeCasing, style = Stroke(4.5.dp.toPx(), join = StrokeJoin.Round))
                drawPath(path, ShapeLine, style = Stroke(2.5.dp.toPx(), join = StrokeJoin.Round))
            }

            if (selection != null && circleTool) {
                val from = selection.centerPosition()
                val to = selection.handlePosition()
                drawLine(ShapeCasing, from, to, strokeWidth = thin * 2)
                drawLine(ShapeLine, from, to, strokeWidth = thin, pathEffect = dashes)
            }

            val stroke = selection?.stroke.orEmpty()
            if (stroke.size > 1) {
                val line = Path().apply {
                    moveTo(stroke[0].x, stroke[0].y)
                    for (index in 1 until stroke.size) lineTo(stroke[index].x, stroke[index].y)
                }
                drawPath(line, ShapeCasing, style = Stroke(4.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(line, ShapeLine, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawLine(ShapeLine, stroke.last(), stroke.first(), strokeWidth = thin, pathEffect = dashes)
            }
        }

        if (selection != null && circleTool) {
            val lift = with(density) { 22.dp.toPx() }
            val back = with(density) { 18.dp.toPx() }
            val knob = with(density) { HandleSize.toPx() }
            OnMapText(
                formatDistance(selection.circle.radiusMeters, imperial),
                Modifier.offset {
                    val from = selection.centerPosition()
                    val to = selection.handlePosition()
                    val middle = (from + to) / 2f
                    val crowded = (to - from).getDistance() < knob * 2.5f
                    IntOffset((middle.x - back).roundToInt(), (middle.y - if (crowded) lift + knob / 2f else lift).roundToInt())
                },
            )
            Handle(AppIcons.OpenWith) { selection.centerPosition() }
            Handle(AppIcons.ZoomOutMap) { selection.handlePosition() }
        }
    }
}

@Composable
private fun Handle(icon: ImageVector, position: () -> Offset) {
    val half = with(LocalDensity.current) { (HandleSize / 2).toPx() }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .offset {
                val at = position()
                IntOffset((at.x - half).roundToInt(), (at.y - half).roundToInt())
            }
            .size(HandleSize)
            .shadow(4.dp, CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
    }
}

private fun DrawScope.pathOf(camera: MapCameraState, outline: WorldOutline): Path {
    val world = camera.worldSize()
    val firstX = size.width / 2.0 + MapCameraState.wrapDelta(outline.xs[0] - camera.centerX) * world
    val centerY = size.height / 2.0
    return Path().apply {
        for (index in outline.xs.indices) {
            val x = (firstX + (outline.xs[index] - outline.xs[0]) * world).toFloat()
            val y = (centerY + (outline.ys[index] - camera.centerY) * world).toFloat()
            if (index == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
}

//controls for download: name, shape, base map, detail level
@Composable
fun OfflineSelectionPanel(
    selection: OfflineSelection,
    offline: OfflineMaps,
    estimator: OfflineEstimator,
    imperial: Boolean,
    onToggleSource: (sourceId: String) -> Unit,
    onRename: () -> Unit,
    onCancel: () -> Unit,
    onDownload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(selection, estimator) { selection.keepEstimating(estimator) }
    var free by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(offline) { free = offline.freeBytes() }
    val outcome = outcomeOf(selection, free)

    Column(modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(AppIcons.DownloadForOffline, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("New download", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    selection.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onRename) { Icon(AppIcons.Edit, contentDescription = "Name the download") }
            IconButton(onClick = onCancel) { Icon(AppIcons.Close, contentDescription = "Cancel") }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            SingleChoiceSegmentedButtonRow {
                AreaTool.entries.forEachIndexed { index, tool ->
                    SegmentedButton(
                        selected = selection.tool == tool,
                        onClick = { selection.choose(tool) },
                        shape = SegmentedButtonDefaults.itemShape(index, AreaTool.entries.size),
                        icon = {
                            Icon(
                                if (tool == AreaTool.Circle) AppIcons.Circle else AppIcons.LassoSelect,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        label = { Text(tool.label) },
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            if (selection.tool == AreaTool.Circle) {
                TextButton(onClick = selection::centerCircleInView) { Text("Center here") }
            } else {
                TextButton(onClick = selection::clearOutline, enabled = selection.outline != null) { Text("Clear") }
            }
        }
        Hint(
            if (selection.tool == AreaTool.Circle) "Drag the middle of the circle to move it, and the handle on its edge to change its size."
            else "Draw around the area with one finger. Use two fingers to move the map.",
            Modifier.padding(top = 6.dp),
        )

        Label("Base maps", Modifier.padding(top = 14.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (source in selection.sources) SourceChip(source, selected = source.id in selection.selectedIds) { onToggleSource(source.id) }
        }

        val limits = selection.zoomLimits
        val range = selection.zoomRange
        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = 10.dp)) {
            Label("Detail", Modifier.weight(1f))
            Text(
                if (range.first == range.last) "Zoom level ${range.first}" else "Zoom levels ${range.first}–${range.last}",
                style = MaterialTheme.typography.labelLarge,
            )
        }
        if (limits.first < limits.last) {
            RangeSlider(
                value = range.first.toFloat()..range.last.toFloat(),
                onValueChange = { selection.setZoomRange(it.start.roundToInt()..it.endInclusive.roundToInt()) },
                valueRange = limits.first.toFloat()..limits.last.toFloat(),
                steps = limits.last - limits.first - 1,
                modifier = Modifier.padding(horizontal = 14.dp),
            )
        }
        Hint(finestDetail(selection, range.last, imperial))

        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(
                    outcome.headline,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (outcome.problem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
                outcome.detail?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (outcome.problem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Button(
                onClick = onDownload,
                enabled = outcome.ready,
                contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
            ) {
                Icon(AppIcons.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Download")
            }
        }
    }
}

@Composable
private fun SourceChip(source: MapSource, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(source.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = if (selected) {
            { Icon(AppIcons.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
        } else {
            null
        },
    )
}

@Composable
private fun Label(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}

@Composable
private fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}

private fun finestDetail(selection: OfflineSelection, level: Int, imperial: Boolean): String {
    val lat = when (val area = selection.area) {
        is OfflineArea.Circle -> area.lat
        is OfflineArea.Outline -> area.corners.map { it.lat }.average()
        null -> selection.circle.lat
    }
    val metersPerPixel = Mercator.metersPerPixel(lat, MapSource.TILE_SIZE * (1 shl level).toDouble())
    val size = when {
        imperial && metersPerPixel / 0.3048 < 10 -> "${(metersPerPixel / 0.3048).toFixed(1)} ft"
        metersPerPixel < 10 && !imperial -> "${metersPerPixel.toFixed(1)} m"
        else -> formatDistance(metersPerPixel, imperial)
    }
    return "At level $level one pixel of the map is about $size across."
}

private class Outcome(val headline: String, val detail: String? = null, val problem: Boolean = false, val ready: Boolean = false)

private fun outcomeOf(selection: OfflineSelection, free: Long?): Outcome {
    if (selection.selectedIds.isEmpty()) return Outcome("Choose at least one base map")
    if (selection.area == null) return Outcome("Draw around the area to download")
    val estimate = selection.currentEstimate ?: return Outcome("Counting tiles…")
    val tiles = "${if (estimate.tiles.exact) "" else "About "}${formatCount(estimate.tiles.tiles)} tiles"
    if (estimate.tiles.tiles > OfflinePlan.MAX_TILES) {
        return Outcome(
            tiles,
            "One download may hold up to ${formatCount(OfflinePlan.MAX_TILES)} tiles. Choose a smaller area or less detail.",
            problem = true,
        )
    }
    val headline = "$tiles - about ${formatBytes(estimate.bytes)}"
    if (free != null && estimate.bytes > free) {
        return Outcome(headline, "That is more than the ${formatBytes(free)} that are free on this device.", problem = true)
    }
    if (free != null && estimate.bytes + ROOM_TO_SPARE_BYTES > free) {
        return Outcome(headline, "That would nearly fill this device: ${formatBytes(free)} are free.", problem = true)
    }
    val room = free?.let { "${formatBytes(it)} free on this device" }
    val detail = when {
        !selection.settled -> "Estimating size of the tiles..."
        !estimate.measured -> listOfNotNull("A rough estimate: the map server can't be reached", room).joinToString(" - ")
        else -> room
    }
    return Outcome(headline, detail, ready = true)
}

private const val ROOM_TO_SPARE_BYTES = 128L * 1024 * 1024
