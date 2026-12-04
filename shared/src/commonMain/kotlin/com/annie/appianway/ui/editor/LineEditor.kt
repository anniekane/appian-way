package com.annie.appianway.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.annie.appianway.AppGraph
import com.annie.appianway.geo.GeoBounds
import com.annie.appianway.geo.LatLon
import com.annie.appianway.map.MapCameraState
import com.annie.appianway.map.MapDragHandler
import com.annie.appianway.map.MapPolyline
import com.annie.appianway.map.MapView
import com.annie.appianway.model.LinePoint
import com.annie.appianway.model.MapDocument
import com.annie.appianway.model.MapLine
import com.annie.appianway.ui.common.ReorderGroup
import com.annie.appianway.ui.common.rememberReorderState
import com.annie.appianway.ui.common.reorderRow
import com.annie.appianway.ui.common.reorderable
import com.annie.appianway.ui.icons.AppIcons

private const val POINT_ROW = "point-"
private const val POINTS = "points"
private const val PREVIEW_LINE = "preview"
private const val PREVIEW_MAX_ZOOM = 16.0
private val PointHandleZone = 52.dp

@Composable
fun LineEditor(editor: EditorState, graph: AppGraph, draft: LineDraft, placement: PointEditorPlacement) {
    val fullScreen = placement == PointEditorPlacement.FullScreen
    val fillsHeight = placement != PointEditorPlacement.Dialog
    val form: @Composable (Modifier) -> Unit = { modifier ->
        Surface(
            modifier = modifier,
            shape = if (fullScreen) RoundedCornerShape(0.dp) else MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = if (fullScreen) 0.dp else 3.dp,
            shadowElevation = if (fullScreen) 0.dp else 10.dp,
        ) {
            Column(
                Modifier
                    .then(if (fullScreen) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier)
                    .imePadding(),
            ) {
                EditorHeader(
                    title = if (draft.lineId == null) "Add line" else "Edit line",
                    onCancel = editor::leaveLineDraft,
                    onSave = editor::saveLineDraft,
                    saveEnabled = draft.points.size >= MapLine.MIN_POINTS,
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                LineFields(
                    editor = editor,
                    graph = graph,
                    draft = draft,
                    mapVisible = placement == PointEditorPlacement.Docked,
                    modifier = Modifier.weight(1f, fill = fillsHeight),
                )
            }
        }
    }

    val quiet = remember { MutableInteractionSource() }
    Box(
        modifier = when (placement) {
            PointEditorPlacement.Dialog ->
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f))
                    .clickable(interactionSource = quiet, indication = null) {}
            PointEditorPlacement.FullScreen, PointEditorPlacement.Docked -> Modifier.fillMaxSize()
        },
        contentAlignment = when (placement) {
            PointEditorPlacement.FullScreen -> Alignment.TopStart
            PointEditorPlacement.Dialog -> Alignment.Center
            PointEditorPlacement.Docked -> Alignment.TopEnd
        },
    ) {
        form(
            when (placement) {
                PointEditorPlacement.FullScreen -> Modifier.fillMaxSize()
                PointEditorPlacement.Dialog -> Modifier.padding(24.dp).widthIn(max = 500.dp)
                PointEditorPlacement.Docked ->
                    Modifier
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(12.dp)
                        .width(DockedPointEditorWidth)
                        .fillMaxHeight()
            },
        )
    }
}

@Composable
private fun LineFields(editor: EditorState, graph: AppGraph, draft: LineDraft, mapVisible: Boolean, modifier: Modifier) {
    val list = rememberLazyListState()
    val focus = remember { FocusRequester() }
    val nameUntouched = remember(draft.lineId) { draft.lineId == null && editor.lineNameUntouched }
    var name by remember(draft.lineId) {
        mutableStateOf(TextFieldValue(draft.name, selection = if (nameUntouched) TextRange(0, draft.name.length) else TextRange(draft.name.length)))
    }
    val reorder = rememberReorderState(
        list = list,
        handleZone = PointHandleZone,
        handleOnly = true,
        groupOf = { key ->
            val points = editor.lineDraft?.points.orEmpty()
            if (key is String && key.startsWith(POINT_ROW) && points.size > 1) ReorderGroup(POINTS, points.map { POINT_ROW + it.id }) else null
        },
        onMoved = { _, key, toIndex -> editor.reorderLinePoint((key as String).removePrefix(POINT_ROW), toIndex) },
    )
    val points = reorder.ordered(POINTS, draft.points) { POINT_ROW + it.id }

    LazyColumn(modifier.reorderable(reorder), state = list, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp)) {
        item(key = "fields") {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (!mapVisible) LinePreview(editor, graph, draft)

                OutlinedTextField(
                    value = name,
                    onValueChange = { value ->
                        val fitting = if (value.text.length <= MapDocument.MAX_NAME_LENGTH) value else value.copy(text = value.text.take(MapDocument.MAX_NAME_LENGTH))
                        name = fitting
                        editor.updateLineDraft { it.copy(name = fitting.text) }
                    },
                    label = { Text("Name") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                OutlinedTextField(
                    value = draft.description,
                    onValueChange = { value -> editor.updateLineDraft { it.copy(description = value.take(MapDocument.MAX_DESCRIPTION_LENGTH)) } },
                    label = { Text("Description") },
                    minLines = 2,
                    maxLines = 6,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth(),
                )

                if (editor.document.layers.size > 1) {
                    LayerChooser(editor, draft.layerId) { layerId -> editor.updateLineDraft { it.copy(layerId = layerId) } }
                }

                Section("Color") {
                    ColorGrid(selected = draft.color) { color -> editor.updateLineDraft { it.copy(color = color) } }
                }

                val canClose = draft.points.size > MapLine.MIN_POINTS
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .clickable(enabled = canClose || draft.closed, role = Role.Switch) { editor.updateLineDraft { it.copy(closed = !it.closed) } }
                        .padding(vertical = 4.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Closed outline", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            if (canClose || draft.closed) "The last point is joined back to the first." else "For a line of three or more points.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(checked = draft.closed, onCheckedChange = null, enabled = canClose || draft.closed)
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        if (draft.points.isEmpty()) "Points" else "Points (${draft.points.size})",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        when {
                            mapVisible && draft.points.size < MapLine.MIN_POINTS ->
                                "Click the map to add points, or search for a place and add it. A line needs at least two points."
                            mapVisible -> "Click the map to add more, and drag a point on it to move it. A name is shown on the map."
                            draft.points.size < MapLine.MIN_POINTS -> "A line needs at least two points."
                            else -> "A point that is given a name shows it on the map."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        itemsIndexed(points, key = { _, point -> POINT_ROW + point.id }) { index, point ->
            val key = POINT_ROW + point.id
            LinePointRow(
                number = index + 1,
                point = point,
                color = draft.color,
                draggable = draft.points.size > 1,
                held = reorder.draggedKey == key,
                onShow = if (mapVisible) ({ editor.showLineDraftPoint(point.id) }) else null,
                onName = { editor.nameLinePoint(point.id, it) },
                onRemove = { editor.removeLinePoint(point.id) },
                modifier = if (reorder.makesRoom(key)) Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null) else Modifier.reorderRow(reorder, key),
            )
        }
    }

    LaunchedEffect(draft.lineId) {
        if (!nameUntouched) return@LaunchedEffect
        withFrameNanos { }
        runCatching { focus.requestFocus() }
    }
}

@Composable
private fun LinePointRow(
    number: Int,
    point: LinePoint,
    color: Long,
    draggable: Boolean,
    held: Boolean,
    onShow: (() -> Unit)?,
    onName: (String) -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    val ink = Color(color)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .then(if (held) Modifier.shadow(6.dp, shape) else Modifier)
            .background(if (held) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent, shape),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(ink)
                .then(if (onShow != null) Modifier.clickable(onClickLabel = "Show on the map", role = Role.Button, onClick = onShow) else Modifier),
        ) {
            Text(
                number.toString(),
                style = MaterialTheme.typography.labelMedium,
                color = if (ink.luminance() > 0.55f) Color.Black else Color.White,
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(10.dp))
        BasicTextField(
            value = point.name,
            onValueChange = onName,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            modifier = Modifier.weight(1f),
            decorationBox = { field ->
                Box(
                    contentAlignment = Alignment.CenterStart,
                    modifier = Modifier
                        .heightIn(min = 44.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    if (point.name.isEmpty()) {
                        Text(
                            "Name (optional)",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            maxLines = 1,
                        )
                    }
                    field()
                }
            },
        )
        IconButton(onClick = onRemove) {
            Icon(AppIcons.Close, contentDescription = "Remove point $number", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (draggable) {
            Icon(
                AppIcons.DragHandle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.padding(start = 2.dp, end = 6.dp).size(22.dp),
            )
        }
    }
}

@Composable
private fun LinePreview(editor: EditorState, graph: AppGraph, draft: LineDraft) {
    val marginPx = with(LocalDensity.current) { 28.dp.toPx() }
    val camera = remember(draft.points) {
        MapCameraState(editor.camera.position).also { state ->
            GeoBounds.of(draft.points.map { it.lat to it.lon })?.let { state.fitBounds(it, maxFitZoom = PREVIEW_MAX_ZOOM, marginPx = marginPx) }
        }
    }
    val lines = remember(draft.points, draft.color, draft.closed) {
        listOf(MapPolyline(PREVIEW_LINE, draft.points, draft.color, draft.closed))
    }
    Box(Modifier.fillMaxWidth().height(168.dp).clip(RoundedCornerShape(16.dp))) {
        MapView(
            camera = camera,
            source = editor.baseMap,
            tiles = graph.tiles,
            modifier = Modifier.fillMaxSize(),
            lines = lines,
            selectedLineId = PREVIEW_LINE,
            textSize = graph.settings.mapTextSize,
            interactive = false,
        )
        FilledTonalButton(
            onClick = editor::showLineOnMap,
            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
        ) {
            Icon(AppIcons.Polyline, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (draft.points.isEmpty()) "Draw on the map" else "Add or move points")
        }
    }
}

internal class LinePointDrag(private val editor: EditorState, private val density: Density, private val slopPx: Float) : MapDragHandler {
    private var held: LinePoint? = null
    private var first = false
    private var start = Offset.Zero
    private var grip = Offset.Zero
    private var moved = false

    override fun onDragStart(position: Offset, touch: Boolean): Boolean {
        val line = editor.draftLine ?: return false
        val camera = editor.camera
        val reach = with(density) { (if (touch) 22.dp else 11.dp).toPx() }
        val index = line.pointAt(camera, position, reach) ?: return false
        val point = line.points[index]
        held = point
        first = index == 0
        start = position
        grip = camera.latLonToScreen(point.lat, point.lon) - position
        moved = false
        return true
    }

    override fun onDrag(position: Offset) {
        val point = held ?: return
        if (!moved && (position - start).getDistance() < slopPx) return
        moved = true
        editor.moveLinePoint(point.id, editor.camera.screenToLatLon(position + grip))
    }

    override fun onDragEnd() {
        if (!moved && first) editor.closeLineDraftShape()
        held = null
    }

    override fun onDragCancel() {
        val point = held ?: return
        if (moved) editor.moveLinePoint(point.id, LatLon(point.lat, point.lon))
        held = null
    }
}
