package com.annie.appianway.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.annie.appianway.geo.LatLon
import com.annie.appianway.geo.Mercator
import com.annie.appianway.mapsource.MapSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt

// base map text zoom
enum class MapTextSize(val label: String, val description: String) {
    Small("Small", "Sharpest imagery"),
    Medium("Medium", "Balanced"),
    Large("Large", "Easiest to read");

    fun tileScale(density: Float): Float = when (this) {
        Small -> max(1f, density / 2f)
        Medium -> max(1f, density / 1.5f)
        Large -> max(1f, density)
    }
}

@Immutable
class MapMarker(
    val id: String,
    lat: Double,
    lon: Double,
    val color: Long,
    val iconId: String,
    val emphasized: Boolean = false,
    val label: String = "",
) {
    val worldX: Double = Mercator.lonToX(lon)
    val worldY: Double = Mercator.latToY(lat)

    internal var spriteGeneration = -1
    internal var normalSprite: MarkerSprite? = null
    internal var emphasizedSprite: MarkerSprite? = null
}

@Immutable
class LocationMark(
    val lat: Double,
    lon: Double,
    val accuracyMeters: Double? = null,
    val stale: Boolean = false,
    val headingDegrees: Float? = null,
) {
    val worldX: Double = Mercator.lonToX(lon)
    val worldY: Double = Mercator.latToY(lat)
}

interface MapDragHandler {
    fun onDragStart(position: Offset, touch: Boolean): Boolean

    fun onDrag(position: Offset)

    fun onDragEnd()

    fun onDragCancel()
}

internal data class TileGrid(val z: Int, val x0: Int, val x1: Int, val y0: Int, val y1: Int) {

    fun keys(sourceId: String): List<TileKey> {
        val n = 1 shl z
        val midX = (x0 + x1) / 2.0
        val midY = (y0 + y1) / 2.0
        val cells = ArrayList<Pair<Double, TileKey>>((x1 - x0 + 1) * (y1 - y0 + 1))
        for (y in y0..y1) for (x in x0..x1) {
            cells += hypot(x - midX, y - midY) to TileKey(sourceId, z, x.mod(n), y)
        }
        cells.sortBy { it.first }
        return cells.map { it.second }.distinct()
    }

    companion object {
        fun levelFor(source: MapSource, zoom: Double): Int =
            floor(zoom + 1e-6).toInt().coerceIn(source.minZoom, source.maxZoom)

        fun visible(
            source: MapSource,
            centerX: Double,
            centerY: Double,
            zoom: Double,
            tileScale: Float,
            width: Int,
            height: Int,
        ): TileGrid {
            val z = levelFor(source, zoom)
            val n = 1 shl z
            val tilePx = MapSource.TILE_SIZE * tileScale * 2.0.pow(zoom - z)
            val left = centerX * n - width / 2.0 / tilePx
            val top = centerY * n - height / 2.0 / tilePx
            return TileGrid(
                z = z,
                x0 = floor(left).toInt(),
                x1 = floor(left + width / tilePx - 1e-9).toInt(),
                y0 = max(0, floor(top).toInt()),
                y1 = min(n - 1, floor(top + height / tilePx - 1e-9).toInt()),
            )
        }

        fun basePyramid(source: MapSource): List<TileKey> {
            val keys = ArrayList<TileKey>()
            for (z in source.minZoom..min(TileLoader.PINNED_MAX_ZOOM, source.maxZoom)) {
                val n = 1 shl z
                for (y in 0 until n) for (x in 0 until n) keys += TileKey(source.id, z, x, y)
            }
            return keys
        }
    }
}

@Composable
fun MapView(
    camera: MapCameraState,
    source: MapSource,
    tiles: TileLoader,
    modifier: Modifier = Modifier,
    markers: List<MapMarker> = emptyList(),
    selectedMarkerId: String? = null,
    lines: List<MapPolyline> = emptyList(),
    selectedLineId: String? = null,
    locationMark: () -> LocationMark? = { null },
    textSize: MapTextSize = MapTextSize.Medium,
    interactive: Boolean = true,
    placing: Boolean = false,
    placingOnMarkers: Boolean = false,
    focusRequester: FocusRequester? = null,
    dragHandler: MapDragHandler? = null,
    onMarkerClick: (String) -> Unit = {},
    onLineClick: (id: String, at: LatLon) -> Unit = { _, _ -> },
    onMapClick: (LatLon) -> Unit = {},
    onMapLongClick: (LatLon) -> Unit = {},
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val batch = remember { MarkerBatch() }
    val linePainter = remember(density) { LinePainter() }
    val textMeasurer = rememberTextMeasurer()
    val layers = source.layers
    val clients = remember(layers.size) { List(layers.size) { Any() } }
    val backdropClient = remember { Any() }
    val tileScale = textSize.tileScale(density.density)

    SideEffect {
        camera.setTileScale(tileScale)
        camera.setZoomRange(source)
    }

    LaunchedEffect(camera, source, tiles, interactive, clients) {
        val pyramid = if (interactive) TileGrid.basePyramid(source) else emptyList()
        snapshotFlow {
            if (!camera.hasViewport) {
                null
            } else {
                val target = camera.flightTarget
                val centerX = if (target != null) Mercator.lonToX(target.lon) else camera.centerX
                val centerY = if (target != null) Mercator.latToY(target.lat) else camera.centerY
                val zoom = target?.zoom ?: camera.zoom
                val grids = layers.map { layer ->
                    if (!layer.showsAt(zoom)) {
                        null
                    } else {
                        TileGrid.visible(layer, centerX, centerY, zoom, camera.tileScale, camera.viewportWidth, camera.viewportHeight)
                    }
                }
                grids to tiles.retryTick
            }
        }.collect { state ->
            if (state != null) {
                state.first.forEachIndexed { index, grid ->
                    val layer = layers[index]
                    tiles.request(clients[index], layer, grid?.keys(layer.id).orEmpty())
                }
                if (pyramid.isEmpty()) tiles.release(backdropClient) else tiles.request(backdropClient, layers[0], pyramid, backdrop = true)
            }
        }
    }
    DisposableEffect(tiles, clients) {
        onDispose {
            clients.forEach(tiles::release)
            tiles.release(backdropClient)
        }
    }

    var fadeFrame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(tiles) {
        snapshotFlow { tiles.revision }.collectLatest {
            val start = withFrameMillis { it }
            do {
                val now = withFrameMillis { it }
                fadeFrame = now
            } while (now - start < TILE_FADE_MILLIS + 34)
        }
    }

    val currentMarkers by rememberUpdatedState(markers)
    val currentSelected by rememberUpdatedState(selectedMarkerId)
    val currentLines by rememberUpdatedState(lines)
    val currentSelectedLine by rememberUpdatedState(selectedLineId)
    val hitBadges = remember { LineBadges() }
    val currentPlacing by rememberUpdatedState(placing)
    val currentPlacingOnMarkers by rememberUpdatedState(placingOnMarkers)
    val currentDragHandler by rememberUpdatedState(dragHandler)
    val currentOnMarkerClick by rememberUpdatedState(onMarkerClick)
    val currentOnLineClick by rememberUpdatedState(onLineClick)
    val currentOnMapClick by rememberUpdatedState(onMapClick)
    val currentOnMapLongClick by rememberUpdatedState(onMapLongClick)
    var hoveringMarker by remember { mutableStateOf(false) }

    // what a tap would land on
    fun hitTest(position: Offset, touch: Boolean): MapHit? {
        val placing = currentPlacing
        if (placing && !currentPlacingOnMarkers) return null
        hitTestMarkers(camera, currentMarkers, currentSelected, density, position, touch)?.let { return MapHit.Marker(it) }
        if (placing) return null
        return hitTestLines(camera, currentLines, density, position, touch, currentSelectedLine, hitBadges)?.let { MapHit.Line(it.id, it.at) }
    }

    var canvasModifier = modifier
        .clipToBounds()
        .onSizeChanged { camera.setViewport(it.width, it.height) }

    val ownFocusRequester = remember { FocusRequester() }
    if (interactive) {
        val focusRequester = focusRequester ?: ownFocusRequester
        LaunchedEffect(focusRequester) { runCatching { focusRequester.requestFocus() } }
        val callbacks = remember(camera, density) {
            MapGestureCallbacks(
                onPress = { runCatching { focusRequester.requestFocus() } },
                isPlacing = { currentPlacing },
                dragHandler = { currentDragHandler },
                hitTest = ::hitTest,
                onHitTap = { hit ->
                    when (hit) {
                        is MapHit.Marker -> currentOnMarkerClick(hit.id)
                        is MapHit.Line -> currentOnLineClick(hit.id, camera.screenToLatLon(hit.at))
                    }
                },
                onMapTap = { currentOnMapClick(camera.screenToLatLon(it)) },
                onLongPress = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    currentOnMapLongClick(camera.screenToLatLon(it))
                },
            )
        }
        canvasModifier = canvasModifier
            .focusRequester(focusRequester)
            .onKeyEvent { event -> handleMapKey(event, camera, scope) }
            .focusable()
            .pointerHoverIcon(
                when {
                    hoveringMarker -> PointerIcon.Hand
                    placing -> PointerIcon.Crosshair
                    else -> PointerIcon.Default
                },
            )
            .pointerInput(camera, callbacks) { detectMapGestures(camera, scope, callbacks) }
            .pointerInput(camera, callbacks) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: continue
                        when (event.type) {
                            PointerEventType.Scroll -> {
                                val levels = wheelDeltaToZoomLevels(change.scrollDelta.y)
                                if (levels != 0.0) {
                                    camera.wheelZoom(scope, levels, change.position)
                                    change.consume()
                                }
                            }
                            PointerEventType.Move, PointerEventType.Enter ->
                                if (change.type == PointerType.Mouse && !change.pressed) {
                                    val over = hitTest(change.position, touch = false) != null
                                    if (over != hoveringMarker) hoveringMarker = over
                                }
                            PointerEventType.Exit -> if (hoveringMarker) hoveringMarker = false
                        }
                    }
                }
            }
    }

    val background = Color(source.backgroundColor)
    val locationPointer = remember(density) { locationPointer(density) }
    Canvas(canvasModifier) {
        drawRect(background)
        tiles.revision
        fadeFrame
        for (layer in layers) if (layer.showsAt(camera.zoom)) drawTiles(camera, layer, tiles)
        drawLines(camera, lines, selectedLineId, editable = false, linePainter, textMeasurer)
        locationMark()?.let { drawLocationMark(camera, it, locationPointer) }
        drawMarkers(camera, markers, selectedMarkerId, batch, textMeasurer)
        drawLines(camera, lines, selectedLineId, editable = true, linePainter, textMeasurer)
    }
}

internal sealed interface MapHit {
    class Marker(val id: String) : MapHit
    class Line(val id: String, val at: Offset) : MapHit
}

private const val TILE_FADE_MILLIS = 180L

private const val MAX_STAND_IN_EXTENT_PX = 4_000_000.0

internal const val OVERLAY_STAND_IN_LEVELS = 2

private fun DrawScope.drawTiles(camera: MapCameraState, source: MapSource, tiles: TileLoader) {
    val width = size.width.toInt()
    val height = size.height.toInt()
    if (width <= 0 || height <= 0) return
    val grid = TileGrid.visible(source, camera.centerX, camera.centerY, camera.zoom, camera.tileScale, width, height)
    val z = grid.z
    val n = 1 shl z
    val tilePx = MapSource.TILE_SIZE * camera.tileScale * 2.0.pow(camera.zoom - z)
    val left = camera.centerX * n - width / 2.0 / tilePx
    val top = camera.centerY * n - height / 2.0 / tilePx

    for (ty in grid.y0..grid.y1) {
        val t = ((ty - top) * tilePx).roundToInt()
        val b = ((ty + 1 - top) * tilePx).roundToInt()
        for (tx in grid.x0..grid.x1) {
            val l = ((tx - left) * tilePx).roundToInt()
            val r = ((tx + 1 - left) * tilePx).roundToInt()
            val x = tx.mod(n)
            val dstOffset = IntOffset(l, t)
            val dstSize = IntSize(r - l, b - t)
            if (dstSize.width <= 0 || dstSize.height <= 0) continue

            val tile = tiles.get(TileKey(source.id, z, x, ty))
            val alpha = when {
                tile == null -> 0f
                tile.empty -> 1f
                else -> (tile.ageMillis.toFloat() / TILE_FADE_MILLIS).coerceIn(0f, 1f)
            }
            if (alpha < 1f) {
                val standInAlpha = if (source.isSeeThrough) source.opacity * (1f - alpha) else 1f
                drawStandIn(
                    source, tiles, z, x, ty, dstOffset, dstSize,
                    exactLeft = (tx - left) * tilePx, exactTop = (ty - top) * tilePx, tilePx = tilePx, alpha = standInAlpha,
                )
            }
            if (tile != null && !tile.empty) {
                if (tilePx > MAX_STAND_IN_EXTENT_PX) {
                    drawMagnified(tile.image, left = (tx - left) * tilePx, top = (ty - top) * tilePx, extent = tilePx, alpha = alpha * source.opacity)
                } else {
                    drawImage(tile.image, dstOffset = dstOffset, dstSize = dstSize, alpha = alpha * source.opacity)
                }
            }
        }
    }
}

private fun DrawScope.drawMagnified(image: ImageBitmap, left: Double, top: Double, extent: Double, alpha: Float) {
    val perPixelX = extent / image.width
    val perPixelY = extent / image.height
    val x0 = (floor(-left / perPixelX).toInt() - 1).coerceIn(0, image.width - 1)
    val x1 = (ceil((size.width - left) / perPixelX).toInt() + 1).coerceIn(x0 + 1, image.width)
    val y0 = (floor(-top / perPixelY).toInt() - 1).coerceIn(0, image.height - 1)
    val y1 = (ceil((size.height - top) / perPixelY).toInt() + 1).coerceIn(y0 + 1, image.height)
    drawImage(
        image,
        srcOffset = IntOffset(x0, y0),
        srcSize = IntSize(x1 - x0, y1 - y0),
        dstOffset = IntOffset((left + x0 * perPixelX).roundToInt(), (top + y0 * perPixelY).roundToInt()),
        dstSize = IntSize(((x1 - x0) * perPixelX).roundToInt(), ((y1 - y0) * perPixelY).roundToInt()),
        alpha = alpha,
    )
}

private val MapSource.isSeeThrough: Boolean get() = isOverlay || opacity < 1f

private fun DrawScope.drawStandIn(
    source: MapSource,
    tiles: TileLoader,
    z: Int,
    x: Int,
    y: Int,
    dstOffset: IntOffset,
    dstSize: IntSize,
    exactLeft: Double,
    exactTop: Double,
    tilePx: Double,
    alpha: Float,
) {
    val mayHaveChildren = z < source.maxZoom
    var ancestorLevels = min(z, if (source.isOverlay) OVERLAY_STAND_IN_LEVELS else z)
    if (source.isSeeThrough && mayHaveChildren) {
        for (dy in 0..1) for (dx in 0..1) {
            if (tiles.peek(TileKey(source.id, z + 1, x * 2 + dx, y * 2 + dy))?.empty == false) ancestorLevels = 0
        }
    }
    for (step in 1..ancestorLevels) {
        val ancestor = tiles.peek(TileKey(source.id, z - step, x shr step, y shr step)) ?: continue
        if (ancestor.empty) break 
        val image = ancestor.image
        val cells = 1 shl step
        val extent = tilePx * cells
        if (extent <= MAX_STAND_IN_EXTENT_PX) {
            val ancestorLeft = exactLeft - (x and (cells - 1)) * tilePx
            val ancestorTop = exactTop - (y and (cells - 1)) * tilePx
            clipRect(
                left = dstOffset.x.toFloat(),
                top = dstOffset.y.toFloat(),
                right = (dstOffset.x + dstSize.width).toFloat(),
                bottom = (dstOffset.y + dstSize.height).toFloat(),
            ) {
                drawImage(
                    image,
                    dstOffset = IntOffset(ancestorLeft.roundToInt(), ancestorTop.roundToInt()),
                    dstSize = IntSize(extent.roundToInt(), extent.roundToInt()),
                    alpha = alpha,
                )
            }
        } else {
            val srcX = ((x and (cells - 1)).toLong() * image.width / cells).toInt().coerceAtMost(image.width - 1)
            val srcY = ((y and (cells - 1)).toLong() * image.height / cells).toInt().coerceAtMost(image.height - 1)
            drawImage(image, srcOffset = IntOffset(srcX, srcY), srcSize = IntSize(1, 1), dstOffset = dstOffset, dstSize = dstSize, alpha = alpha)
        }
        break
    }

    if (mayHaveChildren) {
        val midX = dstSize.width / 2
        val midY = dstSize.height / 2
        for (dy in 0..1) for (dx in 0..1) {
            val child = tiles.peek(TileKey(source.id, z + 1, x * 2 + dx, y * 2 + dy)) ?: continue
            if (child.empty) continue
            drawImage(
                child.image,
                dstOffset = IntOffset(dstOffset.x + dx * midX, dstOffset.y + dy * midY),
                dstSize = IntSize(if (dx == 0) midX else dstSize.width - midX, if (dy == 0) midY else dstSize.height - midY),
                alpha = alpha,
            )
        }
    }
}

private val LocationLiveColor = Color(0xFF1A73E8)
private val LocationStaleColor = Color(0xFF8A9099)
private val LocationDotRadius = 7.dp
private val LocationDotRing = 2.5.dp

private val LocationPointerTip = 16.dp
private val LocationPointerWing = 11.dp
private val LocationPointerBack = 12.dp
private val LocationPointerNotch = 6.dp

private fun locationPointer(density: Density): Path = with(density) {
    Path().apply {
        moveTo(0f, -LocationPointerTip.toPx())
        lineTo(LocationPointerWing.toPx(), LocationPointerBack.toPx())
        lineTo(0f, LocationPointerNotch.toPx())
        lineTo(-LocationPointerWing.toPx(), LocationPointerBack.toPx())
        close()
    }
}

private fun DrawScope.drawLocationMark(camera: MapCameraState, mark: LocationMark, pointer: Path) {
    val world = camera.worldSize()
    val x = (size.width / 2.0 + MapCameraState.wrapDelta(mark.worldX - camera.centerX) * world).toFloat()
    val y = (size.height / 2.0 + (mark.worldY - camera.centerY) * world).toFloat()
    val dot = LocationDotRadius.toPx()
    val ring = LocationDotRing.toPx()
    val heading = mark.headingDegrees
    val extent = if (heading == null) dot + ring else LocationPointerTip.toPx() + ring
    val uncertainty = mark.accuracyMeters
        ?.takeIf { it > 0.0 && !it.isNaN() }
        ?.let { (it / Mercator.metersPerPixel(mark.lat, world)).toFloat() }
        ?: 0f
    val reach = max(uncertainty, extent) + 4.dp.toPx()
    if (x < -reach || x > size.width + reach || y < -reach || y > size.height + reach) return

    val color = if (mark.stale) LocationStaleColor else LocationLiveColor
    val center = Offset(x, y)
    if (uncertainty > extent) {
        drawCircle(color, uncertainty, center, alpha = 0.14f)
        drawCircle(color, uncertainty, center, alpha = 0.5f, style = Stroke(1.dp.toPx()))
    }
    val shadow = 1.dp.toPx()
    if (heading == null) {
        drawCircle(Color.Black, dot + ring + shadow, Offset(x, y + shadow), alpha = 0.22f)
        drawCircle(Color.White, dot + ring, center)
        drawCircle(color, dot, center)
    } else {
        withTransform({
            translate(x, y + shadow)
            rotate(heading, pivot = Offset.Zero)
        }) {
            drawPath(pointer, Color.Black, alpha = 0.22f, style = Stroke(2 * (ring + shadow), join = StrokeJoin.Round))
        }
        withTransform({
            translate(x, y)
            rotate(heading, pivot = Offset.Zero)
        }) {
            drawPath(pointer, Color.White, style = Stroke(2 * ring, join = StrokeJoin.Round))
            drawPath(pointer, color)
        }
    }
}

private fun DrawScope.drawMarkers(
    camera: MapCameraState,
    markers: List<MapMarker>,
    selectedId: String?,
    batch: MarkerBatch,
    textMeasurer: TextMeasurer,
) {
    if (markers.isEmpty()) return
    val world = camera.worldSize()
    val centerX = size.width / 2.0
    val centerY = size.height / 2.0
    val cameraX = camera.centerX
    val cameraY = camera.centerY
    val worldRepeats = world < size.width + 2 * MARKER_CULL_MARGIN_PX
    batch.clear()

    fun place(marker: MapMarker, emphasized: Boolean) {
        val sy = centerY + (marker.worldY - cameraY) * world
        if (sy < -MARKER_CULL_MARGIN_PX || sy > size.height + MARKER_CULL_MARGIN_PX) return
        val sx = centerX + MapCameraState.wrapDelta(marker.worldX - cameraX) * world
        if (!worldRepeats) {
            if (sx < -MARKER_CULL_MARGIN_PX || sx > size.width + MARKER_CULL_MARGIN_PX) return
            val sprite = MarkerAtlas.sprite(marker, emphasized, this)
            batch.add(sprite, sx.roundToInt() - sprite.anchorX, sy.roundToInt() - sprite.anchorY)
        } else {
            val sprite = MarkerAtlas.sprite(marker, emphasized, this)
            val top = sy.roundToInt() - sprite.anchorY
            var copy = sx
            while (copy - world > -MARKER_CULL_MARGIN_PX) copy -= world
            while (copy < size.width + MARKER_CULL_MARGIN_PX) {
                batch.add(sprite, copy.roundToInt() - sprite.anchorX, top)
                copy += world
            }
        }
    }

    var selected: MapMarker? = null
    var anyEmphasized = false
    for (marker in markers) {
        when {
            marker.id == selectedId -> selected = marker
            marker.emphasized -> anyEmphasized = true
            else -> place(marker, emphasized = false)
        }
    }
    if (anyEmphasized) {
        for (marker in markers) if (marker.emphasized && marker.id != selectedId) place(marker, emphasized = true)
    }
    selected?.let { place(it, emphasized = true) }

    MarkerAtlas.commit(this, textMeasurer)
    batch.draw(this)
}

private const val MARKER_CULL_MARGIN_PX = 200f

private fun hitTestMarkers(
    camera: MapCameraState,
    markers: List<MapMarker>,
    selectedId: String?,
    density: Density,
    position: Offset,
    touch: Boolean,
): String? {
    if (markers.isEmpty() || !camera.hasViewport) return null
    val world = camera.worldSize()
    val centerX = camera.viewportWidth / 2.0
    val centerY = camera.viewportHeight / 2.0
    val minRadius = with(density) { (if (touch) 22.dp else 6.dp).toPx() }
    val extra = with(density) { (if (touch) 6.dp else 3.dp).toPx() }
    var best: String? = null
    var bestDistance = Double.MAX_VALUE
    for (marker in markers) {
        val emphasized = marker.emphasized || marker.id == selectedId
        val sprite = MarkerAtlas.sprite(marker, emphasized, density)
        val limit = max(sprite.hitRadius + extra, minRadius).toDouble()
        val dy = centerY + (marker.worldY - camera.centerY) * world + sprite.hitCenterY - position.y
        if (abs(dy) > limit) continue
        var dx = centerX + MapCameraState.wrapDelta(marker.worldX - camera.centerX) * world - position.x
        dx -= round(dx / world) * world 
        val distance = hypot(dx, dy)
        val score = if (emphasized) distance * 0.75 else distance
        if (distance <= limit && score <= bestDistance) {
            best = marker.id
            bestDistance = score
        }
    }
    return best
}

private class MapGestureCallbacks(
    val onPress: () -> Unit,
    val isPlacing: () -> Boolean,
    val dragHandler: () -> MapDragHandler?,
    val hitTest: (Offset, Boolean) -> MapHit?,
    val onHitTap: (MapHit) -> Unit,
    val onMapTap: (Offset) -> Unit,
    val onLongPress: (Offset) -> Unit,
)

private fun handleMapKey(event: KeyEvent, camera: MapCameraState, scope: CoroutineScope): Boolean {
    if (event.type != KeyEventType.KeyDown || !camera.hasViewport) return false
    val stepX = camera.viewportWidth / 5f
    val stepY = camera.viewportHeight / 5f
    when (event.key) {
        Key.Plus, Key.Equals, Key.NumPadAdd -> camera.animateZoomStep(scope, +1)
        Key.Minus, Key.NumPadSubtract -> camera.animateZoomStep(scope, -1)
        Key.DirectionLeft -> camera.panBy(stepX, 0f)
        Key.DirectionRight -> camera.panBy(-stepX, 0f)
        Key.DirectionUp -> camera.panBy(0f, stepY)
        Key.DirectionDown -> camera.panBy(0f, -stepY)
        else -> return false
    }
    return true
}

private fun wheelDeltaToZoomLevels(deltaY: Float): Double {
    if (deltaY == 0f || deltaY.isNaN()) return 0.0
    val notches = if (abs(deltaY) > 20f) deltaY / 100.0 else deltaY.toDouble()
    return -(notches * WHEEL_LEVELS_PER_NOTCH).coerceIn(-1.5, 1.5)
}

private const val WHEEL_LEVELS_PER_NOTCH = 0.7

private const val QUICK_ZOOM_DP_PER_LEVEL = 110f

private suspend fun PointerInputScope.detectMapGestures(
    camera: MapCameraState,
    scope: CoroutineScope,
    callbacks: MapGestureCallbacks,
) {
    val touchSlop = viewConfiguration.touchSlop
    val doubleTapTimeout = viewConfiguration.doubleTapTimeoutMillis
    val longPressTimeout = viewConfiguration.longPressTimeoutMillis
    val doubleTapSlop = 40.dp.toPx()
    val quickZoomPxPerLevel = QUICK_ZOOM_DP_PER_LEVEL.dp.toPx()
    val velocityTracker = VelocityTracker()

    var lastTapUptime = Long.MIN_VALUE / 2
    var lastTapPosition = Offset.Zero
    var pendingTap: Job? = null

    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        callbacks.onPress()
        camera.stop()
        camera.markGesture(true)
        velocityTracker.resetTracking()
        velocityTracker.addPosition(down.uptimeMillis, down.position)

        val fingers = down.type == PointerType.Touch || down.type == PointerType.Stylus
        var shapeDrag = callbacks.dragHandler()?.takeIf { it.onDragStart(down.position, fingers) }
        var shapeDragDone = false
        val secondTap = shapeDrag == null && !callbacks.isPlacing() &&
            down.uptimeMillis - lastTapUptime <= doubleTapTimeout &&
            (down.position - lastTapPosition).getDistance() <= doubleTapSlop
        if (secondTap) pendingTap?.cancel()

        var moved = false
        var pinched = false 
        var longPressed = false
        var maxPointers = 1
        var slopPan = Offset.Zero
        var slopZoom = 1f
        var lastPosition = down.position
        var lastCentroid = down.position
        var pointerCount = 1
        var lastEventUptime = down.uptimeMillis
        var cancelled = false

        try {
        while (true) {
            val waitingForLongPress = fingers && !moved && !pinched && !longPressed && !secondTap && shapeDrag == null
            val event = if (waitingForLongPress) {
                val remaining = longPressTimeout - (lastEventUptime - down.uptimeMillis)
                if (remaining <= 0) null else withTimeoutOrNull(remaining) { awaitPointerEvent() }
            } else {
                awaitPointerEvent()
            }
            if (event == null) {
                longPressed = true
                callbacks.onLongPress(lastPosition)
                continue
            }

            val pressed = event.changes.filter { it.pressed }
            if (pressed.isEmpty()) {
                event.changes.firstOrNull()?.let { lastEventUptime = it.uptimeMillis }
                cancelled = event.changes.all { it.isConsumed }
                break
            }
            lastEventUptime = pressed.first().uptimeMillis
            shapeDrag?.let { drag ->
                if (pressed.size == 1) {
                    val change = pressed.first()
                    lastPosition = change.position
                    if (change.positionChange() != Offset.Zero) {
                        drag.onDrag(change.position)
                        change.consume()
                    }
                } else {
                    drag.onDragCancel()
                    shapeDrag = null
                }
            }
            if (shapeDrag != null) continue
            if (pressed.size != pointerCount) {
                pointerCount = pressed.size
                velocityTracker.resetTracking()
            }
            maxPointers = max(maxPointers, pressed.size)
            if (longPressed) {
                event.changes.forEach { it.consume() }
                continue
            }

            if (pressed.size >= 2) {
                pinched = true
                val zoomChange = event.calculateZoom()
                val panChange = event.calculatePan()
                val centroid = event.calculateCentroid(useCurrent = false)
                if (centroid != Offset.Unspecified) lastCentroid = centroid
                if (!moved) {
                    slopZoom *= zoomChange
                    slopPan += panChange
                    val zoomMotion = abs(1f - slopZoom) * event.calculateCentroidSize(useCurrent = false)
                    if (zoomMotion > touchSlop || slopPan.getDistance() > touchSlop) moved = true
                }
                if (moved) {
                    if (zoomChange != 1f && zoomChange > 0f) camera.zoomBy(log2(zoomChange.toDouble()), lastCentroid)
                    if (panChange != Offset.Zero) camera.panBy(panChange.x, panChange.y)
                    event.changes.forEach { if (it.positionChange() != Offset.Zero) it.consume() }
                }
            } else {
                val change = pressed.first()
                val delta = change.positionChange()
                lastPosition = change.position
                if (!moved) {
                    slopPan += delta
                    if (slopPan.getDistance() > touchSlop) moved = true
                } else if (secondTap && !pinched) {
                    camera.zoomBy(delta.y / quickZoomPxPerLevel.toDouble(), down.position)
                    change.consume()
                } else {
                    camera.panBy(delta.x, delta.y)
                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                    change.consume()
                }
            }
        }
        shapeDragDone = !cancelled
        } finally {
            camera.markGesture(false)
            if (!shapeDragDone) shapeDrag?.onDragCancel()
        }
        if (cancelled) return@awaitEachGesture
        shapeDrag?.let { drag ->
            drag.onDragEnd()
            return@awaitEachGesture
        }

        when {
            longPressed -> Unit
            !moved && maxPointers >= 2 -> camera.animateZoomStep(scope, -1, lastCentroid)
            !moved && secondTap -> {
                lastTapUptime = Long.MIN_VALUE / 2
                camera.animateZoomStep(scope, +1, down.position)
            }
            !moved -> {
                val placing = callbacks.isPlacing()
                val hit = callbacks.hitTest(lastPosition, fingers)
                when {
                    hit != null -> {
                        lastTapUptime = Long.MIN_VALUE / 2
                        callbacks.onHitTap(hit)
                    }
                    placing -> callbacks.onMapTap(lastPosition)
                    else -> {
                        lastTapUptime = lastEventUptime
                        lastTapPosition = lastPosition
                        val position = lastPosition
                        pendingTap = scope.launch {
                            delay(doubleTapTimeout)
                            callbacks.onMapTap(position)
                        }
                    }
                }
            }
            !pinched && !secondTap -> camera.fling(scope, velocityTracker.calculateVelocity())
        }
    }
}
