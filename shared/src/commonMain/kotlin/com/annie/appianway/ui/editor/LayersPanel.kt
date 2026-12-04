package com.annie.appianway.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.annie.appianway.AppGraph
import com.annie.appianway.map.LineImage
import com.annie.appianway.map.MarkerImage
import com.annie.appianway.model.MapDocument
import com.annie.appianway.model.MapLayer
import com.annie.appianway.model.MapLine
import com.annie.appianway.model.MapPoint
import com.annie.appianway.ui.common.ReorderGroup
import com.annie.appianway.ui.common.rememberReorderState
import com.annie.appianway.ui.common.reorderRow
import com.annie.appianway.ui.common.reorderable
import com.annie.appianway.ui.icons.AppIcons

class LayerPanelActions(
    val onAddLayer: () -> Unit,
    val onRenameLayer: (layerId: String) -> Unit,
    val onDeleteLayer: (layerId: String) -> Unit,
    val onPointChosen: (pointId: String) -> Unit,
    val onLineChosen: (lineId: String) -> Unit,
)

private const val POINT_ROW = "point-"
private const val LINE_ROW = "line-"
private const val POINTS_OF = "points-of-"
private const val LINES_OF = "lines-of-"

private val RowHandleZone = 44.dp
private val RowShape = RoundedCornerShape(10.dp)

// the rows that the row under a key can be dragged to
private fun rowsAround(document: MapDocument, key: Any): ReorderGroup? {
    val row = key as? String ?: return null
    return when {
        row.startsWith(POINT_ROW) -> document.locate(row.removePrefix(POINT_ROW))?.layer?.takeIf { it.points.size > 1 }
            ?.let { layer -> ReorderGroup(POINTS_OF + layer.id, layer.points.map { POINT_ROW + it.id }) }
        row.startsWith(LINE_ROW) -> document.locateLine(row.removePrefix(LINE_ROW))?.layer?.takeIf { it.lines.size > 1 }
            ?.let { layer -> ReorderGroup(LINES_OF + layer.id, layer.lines.map { LINE_ROW + it.id }) }
        else -> null
    }
}

// layer legend with checkbox to show or hide
@Composable
fun LayersList(
    editor: EditorState,
    graph: AppGraph,
    actions: LayerPanelActions,
    baseMapActions: BaseMapActions,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    header: (LazyListScope.() -> Unit)? = null,
) {
    val collapsed = remember(editor) { mutableStateMapOf<String, Boolean>() }
    val document = editor.document
    val selectedId = editor.selectedMarkerId
    val selectedLineId = editor.selectedLineId
    val activeId = editor.activeLayer?.id
    val canReorder = !editor.readOnly && !editor.editing

    val listState = rememberLazyListState()
    val reorder = rememberReorderState(
        list = listState,
        handleZone = RowHandleZone,
        groupOf = { key -> rowsAround(editor.document, key) },
        onMoved = { _, key, toIndex ->
            val row = key as String
            if (row.startsWith(POINT_ROW)) editor.reorderPoint(row.removePrefix(POINT_ROW), toIndex)
            if (row.startsWith(LINE_ROW)) editor.reorderLine(row.removePrefix(LINE_ROW), toIndex)
        },
    )

    LazyColumn(modifier = modifier.reorderable(reorder, enabled = canReorder), state = listState, contentPadding = contentPadding) {
        header?.invoke(this)

        item(key = "add-layer") {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                if (!editor.readOnly) {
                    TextButton(onClick = actions.onAddLayer) {
                        Icon(AppIcons.Layers, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Add layer")
                    }
                }
                Spacer(Modifier.weight(1f))
                if (document.pointCount > 0 || document.lineCount > 0) {
                    TextButton(onClick = { editor.zoomToFit() }) {
                        Icon(AppIcons.ZoomOutMap, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Show all")
                    }
                }
            }
        }

        document.layers.forEachIndexed { index, layer ->
            val isCollapsed = collapsed[layer.id] == true
            item(key = "layer-${layer.id}") {
                LayerHeader(
                    layer = layer,
                    active = layer.id == activeId && !editor.readOnly,
                    showActiveHint = document.layers.size > 1 && !editor.readOnly,
                    collapsed = isCollapsed,
                    canMoveUp = index > 0,
                    canMoveDown = index < document.layers.lastIndex,
                    editor = editor,
                    actions = actions,
                    onToggleCollapsed = { collapsed[layer.id] = !isCollapsed },
                )
            }
            if (!isCollapsed) {
                if (layer.points.isEmpty() && layer.lines.isEmpty()) {
                    item(key = "empty-${layer.id}") {
                        Text(
                            if (editor.readOnly) "No points yet." else "No points yet. Tap Add point, or search for a place.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 56.dp, end = 16.dp, top = 2.dp, bottom = 10.dp),
                        )
                    }
                }
                val points = reorder.ordered(POINTS_OF + layer.id, layer.points) { POINT_ROW + it.id }
                items(points, key = { POINT_ROW + it.id }) { point ->
                    val key = POINT_ROW + point.id
                    val draggable = canReorder && layer.points.size > 1
                    PointRow(
                        point = point,
                        selected = point.id == selectedId,
                        dimmed = !layer.visible,
                        draggable = draggable,
                        held = reorder.draggedKey == key,
                        onClick = { actions.onPointChosen(point.id) },
                        onStep = if (draggable) ({ step -> editor.reorderPoint(point.id, layer.points.indexOfFirst { it.id == point.id } + step) }) else null,
                        modifier = if (reorder.makesRoom(key)) Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null) else Modifier.reorderRow(reorder, key),
                    )
                }
                val lines = reorder.ordered(LINES_OF + layer.id, layer.lines) { LINE_ROW + it.id }
                items(lines, key = { LINE_ROW + it.id }) { line ->
                    val key = LINE_ROW + line.id
                    val draggable = canReorder && layer.lines.size > 1
                    LineRow(
                        line = line,
                        selected = line.id == selectedLineId,
                        dimmed = !layer.visible,
                        draggable = draggable,
                        held = reorder.draggedKey == key,
                        onClick = { actions.onLineChosen(line.id) },
                        onStep = if (draggable) ({ step -> editor.reorderLine(line.id, layer.lines.indexOfFirst { it.id == line.id } + step) }) else null,
                        modifier = if (reorder.makesRoom(key)) Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null) else Modifier.reorderRow(reorder, key),
                    )
                }
            }
        }

        item(key = "base-map") {
            Column {
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
                BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    BaseMapChooser(editor, graph, baseMapActions, columns = baseMapColumns(maxWidth))
                }
            }
        }
    }
}

internal fun contentsText(points: Int, lines: Int): String {
    val pointsText = if (points == 1) "1 point" else "$points points"
    val linesText = if (lines == 1) "1 line" else "$lines lines"
    return when {
        lines == 0 -> pointsText
        points == 0 -> linesText
        else -> "$pointsText - $linesText"
    }
}

@Composable
private fun LayerHeader(
    layer: MapLayer,
    active: Boolean,
    showActiveHint: Boolean,
    collapsed: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    editor: EditorState,
    actions: LayerPanelActions,
    onToggleCollapsed: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val hasContents = layer.points.isNotEmpty() || layer.lines.isNotEmpty()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .background(if (active && showActiveHint) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f) else Color.Transparent)
            .clickable(enabled = !editor.readOnly, onClickLabel = "Add new points to this layer") { editor.setActiveLayer(layer.id) },
    ) {
        Box(
            Modifier
                .width(4.dp)
                .fillMaxHeight()
                .background(if (active) MaterialTheme.colorScheme.primary else Color.Transparent),
        )
        Checkbox(
            checked = layer.visible,
            onCheckedChange = { editor.setLayerVisible(layer.id, it) },
        )
        Column(Modifier.weight(1f)) {
            Text(
                layer.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val count = contentsText(layer.points.size, layer.lines.size)
            Text(
                if (active && showActiveHint) "$count - new points go here" else count,
                style = MaterialTheme.typography.labelSmall,
                color = if (active && showActiveHint) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (hasContents) {
            IconButton(onClick = onToggleCollapsed) {
                val what = if (layer.lines.isEmpty()) "points" else "points and lines"
                Icon(
                    if (collapsed) AppIcons.ExpandMore else AppIcons.ExpandLess,
                    contentDescription = if (collapsed) "Show $what" else "Hide $what",
                )
            }
        }
        val canChange = !editor.readOnly
        if (canChange || hasContents) {
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(AppIcons.MoreVert, contentDescription = "Layer options")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (canChange) MenuItem("Rename", AppIcons.Edit) { menuOpen = false; actions.onRenameLayer(layer.id) }
                    if (hasContents) {
                        MenuItem("Zoom to layer", AppIcons.ZoomOutMap) { menuOpen = false; editor.zoomToLayer(layer.id) }
                    }
                    if (canChange && canMoveUp) MenuItem("Move up", AppIcons.ArrowUpward) { menuOpen = false; editor.moveLayer(layer.id, -1) }
                    if (canChange && canMoveDown) MenuItem("Move down", AppIcons.ArrowDownward) { menuOpen = false; editor.moveLayer(layer.id, +1) }
                    if (canChange) MenuItem("Delete layer", AppIcons.Delete) { menuOpen = false; actions.onDeleteLayer(layer.id) }
                }
            }
        }
    }
}

@Composable
internal fun MenuItem(text: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text) },
        leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp)) },
        enabled = enabled,
        onClick = onClick,
    )
}

@Composable
private fun PointRow(
    point: MapPoint,
    selected: Boolean,
    dimmed: Boolean,
    draggable: Boolean,
    held: Boolean,
    onClick: () -> Unit,
    onStep: ((Int) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    EntryRow(point.name, selected, dimmed, draggable, held, onClick, onStep, modifier) {
        MarkerImage(point.icon, point.color, size = 24.dp, label = point.label)
    }
}

@Composable
private fun LineRow(
    line: MapLine,
    selected: Boolean,
    dimmed: Boolean,
    draggable: Boolean,
    held: Boolean,
    onClick: () -> Unit,
    onStep: ((Int) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    EntryRow(line.name, selected, dimmed, draggable, held, onClick, onStep, modifier, detail = "${line.points.size} points") {
        LineImage(line.color, size = 24.dp, closed = line.closed)
    }
}

@Composable
private fun EntryRow(
    name: String,
    selected: Boolean,
    dimmed: Boolean,
    draggable: Boolean,
    held: Boolean,
    onClick: () -> Unit,
    onStep: ((Int) -> Unit)?,
    modifier: Modifier,
    detail: String? = null,
    image: @Composable () -> Unit,
) {
    val background = when {
        held -> MaterialTheme.colorScheme.surfaceContainerHighest
        selected -> MaterialTheme.colorScheme.secondaryContainer
        else -> Color.Transparent
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .padding(horizontal = 8.dp)
            .then(if (held) Modifier.shadow(6.dp, RowShape) else Modifier)
            .clip(RowShape)
            .background(background)
            .clickable(role = Role.Button, onClick = onClick)
            .then(
                if (onStep == null) {
                    Modifier
                } else {
                    Modifier.semantics {
                        customActions = listOf(
                            CustomAccessibilityAction("Move up") { onStep(-1); true },
                            CustomAccessibilityAction("Move down") { onStep(+1); true },
                        )
                    }
                },
            )
            .padding(start = 14.dp, end = if (draggable) 6.dp else 12.dp),
    ) {
        image()
        Spacer(Modifier.width(14.dp))
        Text(
            name,
            style = MaterialTheme.typography.bodyMedium,
            color = if (dimmed) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f) else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (detail != null) {
            Text(
                detail,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (dimmed) 0.5f else 1f),
                maxLines = 1,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        if (draggable) {
            Icon(
                AppIcons.DragHandle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier.padding(start = 6.dp).size(20.dp),
            )
        }
    }
}
