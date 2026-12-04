package com.annie.appianway.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.annie.appianway.AppGraph
import com.annie.appianway.map.BaseMapTrouble
import com.annie.appianway.map.LayerCheck
import com.annie.appianway.map.MapCameraState
import com.annie.appianway.map.MapView
import com.annie.appianway.map.SourceCheck
import com.annie.appianway.mapsource.ImportedMapSources
import com.annie.appianway.mapsource.MapSource
import com.annie.appianway.mapsource.MapSourceCandidate
import com.annie.appianway.mapsource.MapSourceImport
import com.annie.appianway.model.CameraPosition
import com.annie.appianway.ui.common.FileProblemDialog
import com.annie.appianway.ui.icons.AppIcons
import kotlin.math.floor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

class BaseMapActions(
    val onImport: () -> Unit,
    val onRename: (sourceId: String) -> Unit,
    val onRemove: (sourceId: String) -> Unit,
    val onOffline: (() -> Unit)? = null,
)

private val PreviewWidth = 96.dp
private val PreviewHeight = 64.dp
private val OptionGap = 8.dp
private val OptionWidth = PreviewWidth + 4.dp

fun baseMapColumns(available: Dp): Int = ((available + OptionGap) / (OptionWidth + OptionGap)).toInt().coerceAtLeast(2)

@Composable
fun BaseMapChooser(
    editor: EditorState,
    graph: AppGraph,
    actions: BaseMapActions,
    columns: Int,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Base map", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (graph.mapSources.isEmpty()) {
            Text(
                "You have no base map. Your maps are shown over the picture of the world that comes with the app. " +
                    "Import a base map for better detail.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        for (problem in graph.mapSourceProblems) {
            Text(problem, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        val cells: List<MapSource?> = graph.mapSources + null
        Column(verticalArrangement = Arrangement.spacedBy(OptionGap)) {
            for (row in cells.chunked(columns.coerceAtLeast(1))) {
                Row(horizontalArrangement = Arrangement.spacedBy(OptionGap)) {
                    for (source in row) {
                        if (source == null) {
                            ImportOption(onClick = actions.onImport)
                        } else {
                            key(source.id) {
                                BaseMapOption(
                                    source = source,
                                    selected = source.id == editor.baseMap.id,
                                    mainCamera = editor.camera,
                                    graph = graph,
                                    actions = actions,
                                    onClick = { editor.setBaseMap(source.id) },
                                )
                            }
                        }
                    }
                }
            }
        }
        val removed = graph.baseMaps.removedBuiltIn
        if (removed.isNotEmpty()) {
            TextButton(
                onClick = { graph.baseMaps.putBackAll() },
                contentPadding = ButtonDefaults.TextButtonWithIconContentPadding,
                modifier = Modifier.offset(x = (-12).dp),
            ) {
                Icon(AppIcons.History, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    if (removed.size == 1) "Put back “${removed.first().name}”" else "Put back the ${removed.size} base maps that came with the app",
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        actions.onOffline?.let { openOffline ->
            TextButton(
                onClick = openOffline,
                contentPadding = ButtonDefaults.TextButtonWithIconContentPadding,
                modifier = Modifier.offset(x = (-12).dp),
            ) {
                Icon(AppIcons.OfflinePin, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Offline base maps")
            }
        }
    }
}

@Composable
private fun BaseMapOption(
    source: MapSource,
    selected: Boolean,
    mainCamera: MapCameraState,
    graph: AppGraph,
    actions: BaseMapActions,
    onClick: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .width(OptionWidth)
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(
                role = Role.RadioButton,
                onClick = onClick,
                onLongClickLabel = "Move or remove",
                onLongClick = { menuOpen = true },
            )
            .padding(2.dp),
    ) {
        Box(
            Modifier
                .size(width = PreviewWidth, height = PreviewHeight)
                .border(
                    width = if (selected) 3.dp else 1.dp,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                    shape = RoundedCornerShape(12.dp),
                )
                .padding(if (selected) 3.dp else 1.dp)
                .clip(RoundedCornerShape(if (selected) 9.dp else 11.dp)),
        ) {
            val preview = remember { MapCameraState(previewPosition(mainCamera.position)) }
            LaunchedEffect(mainCamera, preview) {
                snapshotFlow { mainCamera.position }.collectLatest { position ->
                    delay(300)
                    preview.moveTo(previewPosition(position))
                }
            }
            MapView(
                camera = preview,
                source = source,
                tiles = graph.tiles,
                modifier = Modifier.matchParentSize(),
                textSize = graph.settings.mapTextSize,
                interactive = false,
            )
            val keptHere = graph.offline.available && preview.position.let { source.id in graph.offline.sourcesKeptAt(it.lat, it.lon) }
            if (graph.tiles.problemFor(source) != null && !keptHere) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(28.dp)
                        .background(Color.Black.copy(alpha = 0.6f), CircleShape),
                ) {
                    Icon(AppIcons.CloudOff, contentDescription = "Not loading", tint = Color.White, modifier = Modifier.size(17.dp))
                }
            }
            if (keptHere) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(4.dp)
                        .size(20.dp)
                        .background(Color.Black.copy(alpha = 0.6f), CircleShape),
                ) {
                    Icon(AppIcons.OfflinePin, contentDescription = "Downloaded for this area", tint = Color.White, modifier = Modifier.size(15.dp))
                }
            }
            if (selected) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                        .size(18.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape),
                ) {
                    Icon(AppIcons.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(13.dp))
                }
            }
            Box(Modifier.align(Alignment.TopEnd)) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { menuOpen = true }
                        .padding(4.dp)
                        .background(Color.Black.copy(alpha = 0.6f), CircleShape),
                ) {
                    Icon(
                        AppIcons.MoreVert,
                        contentDescription = "Options for ${source.name}",
                        tint = Color.White,
                        modifier = Modifier.size(16.dp),
                    )
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    val baseMaps = graph.baseMaps
                    if (source.imported) MenuItem("Rename", AppIcons.Edit) { menuOpen = false; actions.onRename(source.id) }
                    if (baseMaps.canMove(source.id, -1)) MenuItem("Move left", AppIcons.ArrowBack) { menuOpen = false; baseMaps.move(source.id, -1) }
                    if (baseMaps.canMove(source.id, +1)) MenuItem("Move right", AppIcons.ArrowForward) { menuOpen = false; baseMaps.move(source.id, +1) }
                    MenuItem("Remove", AppIcons.Delete) { menuOpen = false; actions.onRemove(source.id) }
                }
            }
        }
        Text(
            source.name,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ImportOption(onClick: () -> Unit) {
    val outline = MaterialTheme.colorScheme.outline
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .width(OptionWidth)
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClickLabel = "Import a map source file", onClick = onClick)
            .padding(2.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(width = PreviewWidth, height = PreviewHeight)
                .drawBehind {
                    val stroke = 1.5.dp.toPx()
                    drawRoundRect(
                        color = outline,
                        topLeft = Offset(stroke / 2f, stroke / 2f),
                        size = Size(size.width - stroke, size.height - stroke),
                        cornerRadius = CornerRadius(12.dp.toPx() - stroke / 2f),
                        style = Stroke(width = stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))),
                    )
                },
        ) {
            Icon(AppIcons.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(26.dp))
        }
        Text(
            "Import XML",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
        )
    }
}

private fun previewPosition(main: CameraPosition): CameraPosition =
    main.copy(zoom = floor(main.zoom - 1.5).coerceAtLeast(1.0))

// one stops working
@Composable
fun BaseMapTroubleDialog(
    source: MapSource,
    trouble: BaseMapTrouble,
    removedBuiltIn: List<MapSource>,
    onImport: () -> Unit,
    onPutBack: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(AppIcons.CloudOff, contentDescription = null) },
        title = { Text("This base map isn't loading") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    when (trouble) {
                        BaseMapTrouble.Refused -> "The server of “${source.name}” is turning requests away."
                        BaseMapTrouble.NotImagery -> "The server of “${source.name}” is answering, but not with map imagery."
                        BaseMapTrouble.Empty -> "The server of “${source.name}” has no map imagery to give."
                        BaseMapTrouble.Unreachable -> "The server of “${source.name}” can't be reached, though this device is online."
                    },
                )
                Text(
                    "This is the only base map you have, so there is no base map " +
                        "imagery until it works again or until you add another one.",
                )
            }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End, modifier = Modifier.fillMaxWidth()) {
                TextButton(onClick = onImport) { Text("Import a base map") }
                if (removedBuiltIn.isNotEmpty()) {
                    TextButton(onClick = onPutBack) {
                        Text(
                            if (removedBuiltIn.size == 1) "Put back “${removedBuiltIn.first().name}”" else "Put back the app's base maps",
                            textAlign = TextAlign.End,
                        )
                    }
                }
                TextButton(onClick = onDismiss) { Text("Not now") }
            }
        },
    )
}

@Composable
fun AddBaseMapDialog(
    candidate: MapSourceCandidate,
    view: CameraPosition,
    graph: AppGraph,
    onAdd: (label: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val source = candidate.source
    var label by remember(candidate) { mutableStateOf(candidate.suggestedLabel) }

    var checks by remember(candidate) { mutableStateOf<List<LayerCheck>?>(null) }
    val offlineMode = graph.offlineMode
    LaunchedEffect(candidate, offlineMode) {
        if (!offlineMode) checks = graph.tiles.checkLayers(source, view.lat, view.lon, view.zoom)
    }
    val status = if (offlineMode) {
        CheckStatus(AppIcons.CloudOff, "Offline mode is on, so the map server has not been tried.")
    } else {
        checkStatus(checks, candidate, inBrowser = graph.platform.restrictsCrossOriginRequests)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add base map") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                val preview = remember(candidate) { MapCameraState(previewPosition(view)) }
                MapView(
                    camera = preview,
                    source = source,
                    tiles = graph.tiles,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(128.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                    textSize = graph.settings.mapTextSize,
                    interactive = false,
                )
                StatusLine(status)
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it.take(ImportedMapSources.MAX_LABEL_LENGTH) },
                    label = { Text("Label") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { onAdd(label) }),
                    modifier = Modifier.fillMaxWidth(),
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val first = source.shallowestZoom
                    val last = source.deepestZoom
                    val zoomLevels = if (first == last) "zoom level $first" else "zoom levels $first–$last"
                    Detail("${source.layers.map { it.host }.distinct().joinToString(", ")} - $zoomLevels")
                    if (candidate.layerNames.size > 1) {
                        Detail("${candidate.layerNames.size} layers: ${candidate.layerNames.joinToString(", ")}")
                    }
                    if (candidate.fileName.isNotBlank()) Detail("From ${candidate.fileName}")
                    if (source.credits.isNotEmpty()) Detail("Credit: ${creditLine(listOf(source))}")
                    if (candidate.upgradedToHttps && checks?.none { it.result == SourceCheck.NoAnswer } != false) {
                        Detail("The file gives an http:// address; the map is loaded over https:// instead.")
                    }
                    candidate.sameAs?.let { Detail("This is the same map as “$it”, which you already have.") }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onAdd(label) }) { Text(if (status.problem) "Add anyway" else "Add") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun Detail(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private class CheckStatus(
    val icon: ImageVector?,
    val text: String,
    val problem: Boolean = false,
    val good: Boolean = false,
)

private fun checkStatus(checks: List<LayerCheck>?, candidate: MapSourceCandidate, inBrowser: Boolean): CheckStatus {
    if (checks == null) return CheckStatus(null, "Checking the map server…")
    val failing = checks.indexOfFirst { it.result != SourceCheck.Working && it.result != SourceCheck.NoImagery }
    val index = if (failing >= 0) failing else 0
    val layer = candidate.layerNames.getOrNull(index)?.takeIf { failing >= 0 && checks.size > 1 }
    return checkStatus(checks[index].result, candidate, inBrowser, layer)
}

private fun checkStatus(check: SourceCheck, candidate: MapSourceCandidate, inBrowser: Boolean, layer: String?): CheckStatus {
    fun problem(text: String) = CheckStatus(
        AppIcons.Error,
        if (layer == null) "$text You can still add it, but it may not show anything."
        else "Layer “$layer”: $text You can still add the map, but this layer may not show.",
        problem = true,
    )
    return when (check) {
        SourceCheck.Working -> CheckStatus(AppIcons.Check, "The server is sending map imagery.", good = true)
        SourceCheck.NoImagery -> CheckStatus(
            AppIcons.Info,
            "The server answered, but has no imagery for the area the map is showing. It may only cover part of the world.",
        )
        is SourceCheck.Refused -> problem(
            if (check.status == 429) "The server is turning requests away for now (HTTP 429, too many requests)."
            else "The server refused the request (HTTP ${check.status}). It may need an access key, or not allow this app.",
        )
        is SourceCheck.ServerError -> problem("The server reported an error (HTTP ${check.status}).")
        SourceCheck.NotAnImage -> problem("The server did not send a map picture.")
        SourceCheck.NoAnswer -> problem(
            when {
                candidate.upgradedToHttps ->
                    "No answer over a secure connection. The file gives an http:// address; Appian Way only loads maps over https://, which this server does not seem to offer."
                inBrowser ->
                    "No answer from the server. Either it cannot be reached, or it does not let web pages load its maps."
                else -> "No answer from the server. Check the address in the file and your internet connection."
            },
        )
    }
}

@Composable
private fun StatusLine(status: CheckStatus) {
    val color = when {
        status.problem -> MaterialTheme.colorScheme.error
        status.good -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 1.dp).size(18.dp), contentAlignment = Alignment.Center) {
            if (status.icon == null) {
                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
            } else {
                Icon(status.icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(status.text, style = MaterialTheme.typography.bodyMedium, color = if (status.problem) color else MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
fun ImportProblemDialog(problem: MapSourceImport.Rejected, onChooseAnother: () -> Unit, onDismiss: () -> Unit) {
    FileProblemDialog(problem.title, problem.fileName, problem.reason, onChooseAnother, onDismiss)
}
