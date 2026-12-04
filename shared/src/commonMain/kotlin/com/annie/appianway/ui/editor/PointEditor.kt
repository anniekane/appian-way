package com.annie.appianway.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.annie.appianway.AppGraph
import com.annie.appianway.geo.CoordinateFormat
import com.annie.appianway.map.MapCameraState
import com.annie.appianway.map.MapMarker
import com.annie.appianway.map.MapView
import com.annie.appianway.map.MarkerIcons
import com.annie.appianway.map.MarkerLabel
import com.annie.appianway.map.MarkerImage
import com.annie.appianway.model.CameraPosition
import com.annie.appianway.model.MapDocument
import com.annie.appianway.model.MarkerPalette
import com.annie.appianway.ui.common.BackHandler
import com.annie.appianway.ui.common.ConfirmDialog
import com.annie.appianway.ui.icons.AppIcons

enum class PointEditorPlacement {
    FullScreen,
    Dialog, //med screen
    Docked, //big screen
}

val DockedPointEditorWidth: Dp = 400.dp

@Composable
fun PointEditor(editor: EditorState, graph: AppGraph, draft: PointDraft, placement: PointEditorPlacement) {
    BackHandler { editor.leaveDraft() }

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
                    title = if (draft.pointId == null) "Add point" else "Edit point",
                    onCancel = editor::leaveDraft,
                    onSave = editor::saveDraft,
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                EditorFields(
                    editor = editor,
                    graph = graph,
                    draft = draft,
                    mapVisible = placement == PointEditorPlacement.Docked,
                    modifier = Modifier
                        .weight(1f, fill = fillsHeight)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 16.dp),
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

    if (editor.discardAsked) {
        val focusManager = LocalFocusManager.current
        LaunchedEffect(Unit) { focusManager.clearFocus() }
        ConfirmDialog(
            title = if (draft.pointId == null) "Discard point?" else "Discard changes?",
            text = "Form has not been saved.",
            confirmLabel = "Discard",
            destructive = true,
            onConfirm = editor::cancelDraft,
            onDismiss = editor::keepDraft,
        )
    }
}

@Composable
internal fun EditorHeader(title: String, onCancel: () -> Unit, onSave: () -> Unit, saveEnabled: Boolean = true) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 4.dp),
    ) {
        IconButton(onClick = onCancel) { Icon(AppIcons.Close, contentDescription = "Cancel") }
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.weight(1f).padding(start = 8.dp),
        )
        Button(onClick = onSave, enabled = saveEnabled, modifier = Modifier.padding(end = 12.dp)) { Text("Save") }
    }
}

@Composable
private fun EditorFields(editor: EditorState, graph: AppGraph, draft: PointDraft, mapVisible: Boolean, modifier: Modifier) {
    val focus = remember { FocusRequester() }
    val justOpened = remember(draft.pointId) { !editor.draftChanged }
    var name by remember(draft.pointId) {
        mutableStateOf(TextFieldValue(draft.name, selection = if (justOpened) TextRange(0, draft.name.length) else TextRange(draft.name.length)))
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (!mapVisible) DraftPreview(editor, graph, draft)

        OutlinedTextField(
            value = name,
            onValueChange = { value ->
                val fitting = if (value.text.length <= MapDocument.MAX_NAME_LENGTH) value else value.copy(text = value.text.take(MapDocument.MAX_NAME_LENGTH))
                name = fitting
                editor.updateDraft { it.copy(name = fitting.text) }
            },
            label = { Text("Name") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
        OutlinedTextField(
            value = draft.description,
            onValueChange = { value -> editor.updateDraft { it.copy(description = value.take(MapDocument.MAX_DESCRIPTION_LENGTH)) } },
            label = { Text("Description") },
            minLines = 3,
            maxLines = 6,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth(),
        )

        if (editor.document.layers.size > 1) {
            LayerChooser(editor, draft.layerId) { layerId -> editor.updateDraft { it.copy(layerId = layerId) } }
        }

        Section("Color") {
            ColorGrid(selected = draft.color) { color -> editor.updateDraft { it.copy(color = color) } }
        }
        Section("Icon") {
            IconGrid(selected = draft.icon, color = draft.color, label = draft.label) { icon -> editor.updateDraft { it.copy(icon = icon) } }
        }
        if (MarkerIcons[draft.icon].supportsLabel) {
            MarkerLabelField(draft.label, onValueChange = { value -> editor.updateDraft { it.copy(label = value) } }, modifier = Modifier.fillMaxWidth())
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    AppIcons.LocationOn,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    CoordinateFormat.decimal(draft.lat, draft.lon),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (mapVisible) {
                Text(
                    "Click the map to adjust the position.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 26.dp),
                )
            }
        }
    }

    LaunchedEffect(draft.pointId) {
        if (draft.pointId == null && justOpened) focus.requestFocus()
    }
}

@Composable
private fun DraftPreview(editor: EditorState, graph: AppGraph, draft: PointDraft) {
    val camera = remember(draft.lat, draft.lon) { MapCameraState(CameraPosition(draft.lat, draft.lon, PREVIEW_ZOOM)) }
    val markers = remember(draft.lat, draft.lon, draft.color, draft.icon, draft.label) {
        listOf(MapMarker("preview", draft.lat, draft.lon, draft.color, draft.icon, emphasized = true, label = draft.label))
    }
    MapView(
        camera = camera,
        source = editor.baseMap,
        tiles = graph.tiles,
        modifier = Modifier.fillMaxWidth().height(136.dp).clip(RoundedCornerShape(16.dp)),
        markers = markers,
        textSize = graph.settings.mapTextSize,
        interactive = false,
    )
}

private const val PREVIEW_ZOOM = 16.0

@Composable
internal fun MarkerLabelField(value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = value,
        onValueChange = { onValueChange(MarkerLabel.clean(it)) },
        label = { Text("Text on the icon") },
        placeholder = { Text("e.g. 7, B or A2") },
        supportingText = { Text("Optional: up to two letters or digits") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
        modifier = modifier,
    )
}

@Composable
internal fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

@Composable
internal fun LayerChooser(editor: EditorState, layerId: String, onChoose: (layerId: String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val current = editor.document.layer(layerId)
    Section("Layer") {
        Box {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.small)
                    .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small)
                    .clickable(role = Role.DropdownList) { open = true }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            ) {
                Icon(AppIcons.Layers, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Text(
                    current?.name ?: "Choose a layer",
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(AppIcons.ExpandMore, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                for (layer in editor.document.layers) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                layer.name,
                                fontWeight = if (layer.id == layerId) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        trailingIcon = {
                            if (layer.id == layerId) Icon(AppIcons.Check, contentDescription = "Selected", modifier = Modifier.size(18.dp))
                        },
                        onClick = {
                            onChoose(layer.id)
                            open = false
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun ColorGrid(selected: Long, modifier: Modifier = Modifier, columns: Int = MarkerPalette.COLUMNS, onSelect: (Long) -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (row in MarkerPalette.colors.chunked(columns)) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (value in row) {
                    val color = Color(value)
                    val isSelected = value == selected
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(1f)
                            .clip(CircleShape)
                            .clickable(role = Role.RadioButton) { onSelect(value) }
                            .then(
                                if (isSelected) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier,
                            )
                            .padding(if (isSelected) 4.dp else 2.dp)
                            .background(color, CircleShape)
                            .semantics { contentDescription = "Color #" + value.toString(16).takeLast(6).uppercase() },
                    ) {
                        if (isSelected) {
                            Icon(
                                AppIcons.Check,
                                contentDescription = "Selected",
                                tint = if (color.luminance() > 0.55f) Color.Black else Color.White,
                                modifier = Modifier.fillMaxSize(0.62f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun IconGrid(selected: String, color: Long, label: String, onSelect: (String) -> Unit) {
    val columns = 8
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for (row in MarkerIcons.all.chunked(columns)) {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                for (icon in row) {
                    val isSelected = icon.id == selected
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(1f)
                            .clip(MaterialTheme.shapes.small)
                            .background(if (isSelected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                            .then(
                                if (isSelected) Modifier.border(1.5.dp, MaterialTheme.colorScheme.secondary, MaterialTheme.shapes.small) else Modifier,
                            )
                            .clickable(role = Role.RadioButton) { onSelect(icon.id) }
                            .semantics { contentDescription = icon.label },
                    ) {
                        MarkerImage(icon.id, color, modifier = Modifier.fillMaxSize(0.72f), size = 30.dp, label = label)
                    }
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
