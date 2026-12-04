package com.annie.appianway.ui.editor

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.annie.appianway.map.MarkerIcons
import com.annie.appianway.map.MarkerImage
import com.annie.appianway.model.MapDocument
import com.annie.appianway.model.MapKeyEntry
import com.annie.appianway.ui.icons.AppIcons

private val KeyPanelMaxWidth = 280.dp

@Composable
fun MapKeyPanel(
    entries: List<MapKeyEntry>,
    open: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    maxHeight: Dp = 360.dp,
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 4.dp,
        modifier = modifier.widthIn(max = KeyPanelMaxWidth),
    ) {
        Column(Modifier.width(IntrinsicSize.Max).animateContentSize()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .clickable(role = Role.Button, onClickLabel = if (open) "Hide the map key" else "Show the map key", onClick = onToggle)
                    .semantics { stateDescription = if (open) "Open" else "Closed" }
                    .padding(horizontal = 14.dp),
            ) {
                Icon(AppIcons.MapKey, contentDescription = null, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
                Text("Map key", style = MaterialTheme.typography.labelLarge, maxLines = 1, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(6.dp))
                Icon(if (open) AppIcons.ExpandLess else AppIcons.ExpandMore, contentDescription = null, modifier = Modifier.size(20.dp))
            }
            if (open) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .heightIn(max = maxHeight)
                        .verticalScroll(rememberScrollState())
                        .padding(start = 14.dp, end = 16.dp, top = 12.dp, bottom = 14.dp),
                ) {
                    for (entry in entries) {
                        key(entry.id) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                MarkerImage(entry.icon, entry.color, size = 26.dp, label = entry.label)
                                Spacer(Modifier.width(12.dp))
                                Text(entry.text, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}

private val DialogMargin = 16.dp

@Composable
fun MapDetailsDialog(
    title: String,
    confirmLabel: String,
    initialName: String,
    initialDescription: String,
    initialKey: List<MapKeyEntry>,
    onConfirm: (name: String, description: String, key: List<MapKeyEntry>) -> Unit,
    onDismiss: () -> Unit,
    markersOnMap: List<MarkerStyle> = emptyList(),
) {
    var name by remember { mutableStateOf(TextFieldValue(initialName, selection = TextRange(0, initialName.length))) }
    var description by remember { mutableStateOf(initialDescription) }
    val form = remember { MapKeyForm(initialKey, markersOnMap) }
    var styling by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    val confirm: () -> Unit = { form.result()?.let { key -> onConfirm(name.text, description, key) } }

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false),
        modifier = Modifier.padding(horizontal = DialogMargin, vertical = 24.dp),
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { value ->
                        name = if (value.text.length <= MapDocument.MAX_NAME_LENGTH) value else TextFieldValue(value.text.take(MapDocument.MAX_NAME_LENGTH), selection = TextRange(MapDocument.MAX_NAME_LENGTH))
                    },
                    label = { Text("Name") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it.take(MapDocument.MAX_DESCRIPTION_LENGTH) },
                    label = { Text("Description (optional)") },
                    minLines = 2,
                    maxLines = 5,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth(),
                )
                MapKeyEditor(form, onChooseMarker = { styling = it })
            }
        },
        confirmButton = { TextButton(onClick = confirm) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
    styling?.let { id ->
        val line = form.lines.firstOrNull { it.id == id }
        if (line == null) styling = null else MarkerStyleDialog(form, line, onDismiss = { styling = null })
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

@Composable
private fun MapKeyEditor(form: MapKeyForm, onChooseMarker: (lineId: String) -> Unit) {
    var fresh by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .toggleable(
                    value = form.enabled,
                    role = Role.Switch,
                    onValueChange = { on ->
                        val had = form.lines.size
                        form.switch(on)
                        if (on && had == 0) fresh = form.lines.lastOrNull()?.id
                    },
                )
                .padding(vertical = 4.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text("Map key", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Displays map key in the corner of the map.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(checked = form.enabled, onCheckedChange = null)
        }
        if (form.enabled) {
            for (line in form.lines) {
                key(line.id) {
                    KeyLine(
                        form = form,
                        line = line,
                        takesTheCursor = line.id == fresh,
                        onChooseMarker = { onChooseMarker(line.id) },
                    )
                }
            }
            if (form.canAdd) {
                TextButton(
                    onClick = { fresh = form.add() },
                    contentPadding = ButtonDefaults.TextButtonWithIconContentPadding,
                    modifier = Modifier.offset(x = (-12).dp),
                ) {
                    Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Add a marker")
                }
            } else {
                Text(
                    "A key has room for ${MapDocument.MAX_KEY_ENTRIES} markers.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            form.problem?.let { problem ->
                Text(problem, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun KeyLine(form: MapKeyForm, line: MapKeyEntry, takesTheCursor: Boolean, onChooseMarker: () -> Unit) {
    val focus = remember { FocusRequester() }
    var menuOpen by remember { mutableStateOf(false) }
    val iconName = MarkerIcons[line.icon].label
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(48.dp)
                .clip(MaterialTheme.shapes.small)
                .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small)
                .clickable(role = Role.Button, onClickLabel = "Choose the marker", onClick = onChooseMarker)
                .semantics { contentDescription = "Marker: $iconName" },
        ) {
            MarkerImage(line.icon, line.color, size = 30.dp, label = line.label)
        }
        Spacer(Modifier.width(8.dp))
        OutlinedTextField(
            value = line.text,
            onValueChange = { form.setText(line.id, it) },
            placeholder = { Text("Value") },
            singleLine = true,
            isError = form.lacksText(line),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            modifier = Modifier.weight(1f).focusRequester(focus),
        )
        Box {
            IconButton(onClick = { menuOpen = true }) { Icon(AppIcons.MoreVert, contentDescription = "Move or remove this marker") }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                MenuItem("Move up", AppIcons.ArrowUpward, enabled = form.canMove(line.id, -1)) { menuOpen = false; form.move(line.id, -1) }
                MenuItem("Move down", AppIcons.ArrowDownward, enabled = form.canMove(line.id, +1)) { menuOpen = false; form.move(line.id, +1) }
                MenuItem("Remove", AppIcons.Delete) { menuOpen = false; form.remove(line.id) }
            }
        }
    }
    LaunchedEffect(takesTheCursor) { if (takesTheCursor) focus.requestFocus() }
}

@Composable
private fun MarkerStyleDialog(form: MapKeyForm, line: MapKeyEntry, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.padding(horizontal = DialogMargin, vertical = 24.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MarkerImage(line.icon, line.color, size = 34.dp, label = line.label)
                Spacer(Modifier.width(12.dp))
                Text("Marker")
            }
        },
        text = {
            BoxWithConstraints {
                val narrow = maxWidth < 320.dp
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Section("Color") {
                        if (narrow) {
                            ColorGrid(selected = line.color, modifier = Modifier.widthIn(max = 240.dp), columns = 5) { form.setColor(line.id, it) }
                        } else {
                            ColorGrid(selected = line.color) { form.setColor(line.id, it) }
                        }
                    }
                    Section("Icon") {
                        IconGrid(selected = line.icon, color = line.color, label = line.label) { form.setIcon(line.id, it) }
                    }
                    if (MarkerIcons[line.icon].supportsLabel) {
                        MarkerLabelField(line.label, onValueChange = { form.setLabel(line.id, it) }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}
