package com.annie.appianway.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.annie.appianway.geo.LatLon
import com.annie.appianway.geo.Mercator
import com.annie.appianway.model.LinePoint
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

// a line (containing two or more points) drawn on map
@Immutable
class MapPolyline(
    val id: String,
    val points: List<LinePoint>,
    val color: Long,
    val closed: Boolean = false,
    val editable: Boolean = false, 
) {
    internal val xs = DoubleArray(points.size)
    internal val ys = DoubleArray(points.size)

    internal val closingX: Double

    internal val joined: Boolean get() = closed && points.size > 2

    internal val hasNames: Boolean = points.any { it.name.isNotEmpty() }

    internal val minX: Double
    internal val maxX: Double
    internal val minY: Double
    internal val maxY: Double
    internal val middleX: Double
    internal val middleY: Double

    init {
        var x = 0.0
        for (index in points.indices) {
            val raw = Mercator.lonToX(points[index].lon)
            x = if (index == 0) raw else x + MapCameraState.wrapDelta(raw - x)
            xs[index] = x
            ys[index] = Mercator.latToY(points[index].lat)
        }
        closingX = if (points.isEmpty()) 0.0 else x + MapCameraState.wrapDelta(xs[0] - x)
        var left = if (joined) closingX else xs.firstOrNull() ?: 0.0
        var right = left
        var top = ys.firstOrNull() ?: 0.0
        var bottom = top
        for (index in points.indices) {
            left = min(left, xs[index])
            right = max(right, xs[index])
            top = min(top, ys[index])
            bottom = max(bottom, ys[index])
        }
        minX = left
        maxX = right
        minY = top
        maxY = bottom

        val centerX = (minX + maxX) / 2.0
        val centerY = (minY + maxY) / 2.0
        var midX = centerX
        var midY = centerY
        if (!joined && points.isNotEmpty()) {
            midX = xs[0]
            midY = ys[0]
            var nearest = Double.MAX_VALUE
            for (index in 0 until points.size - 1) {
                val dx = xs[index + 1] - xs[index]
                val dy = ys[index + 1] - ys[index]
                val lengthSquared = dx * dx + dy * dy
                val along = if (lengthSquared <= 0.0) 0.0 else (((centerX - xs[index]) * dx + (centerY - ys[index]) * dy) / lengthSquared).coerceIn(0.0, 1.0)
                val nearX = xs[index] + dx * along
                val nearY = ys[index] + dy * along
                val distance = (centerX - nearX) * (centerX - nearX) + (centerY - nearY) * (centerY - nearY)
                if (distance < nearest) {
                    nearest = distance
                    midX = nearX
                    midY = nearY
                }
            }
        }
        middleX = midX
        middleY = midY
    }

    fun middle(): LatLon? =
        if (points.isEmpty()) null else LatLon(Mercator.yToLat(middleY), Mercator.normalizeLon(Mercator.xToLon(middleX)))

    // too small line == badge
    internal fun collapsedAt(world: Double, extentPx: Float): Boolean =
        !editable && points.size > 1 && max(maxX - minX, maxY - minY) * world < extentPx

    fun pointAt(camera: MapCameraState, position: Offset, reachPx: Float): Int? {
        var best: Int? = null
        var bestDistance = reachPx
        for (index in points.indices) {
            val distance = (camera.worldToScreen(xs[index], ys[index]) - position).getDistance()
            if (distance <= bestDistance) {
                best = index
                bestDistance = distance
            }
        }
        return best
    }
}

internal class LinePainter {
    val path = Path()
    val clip = SegmentClip()
    val badges = LineBadges()
    private val labels = HashMap<String, TextLayoutResult>()

    fun label(text: String, measurer: TextMeasurer, maxWidthPx: Int): TextLayoutResult {
        labels[text]?.let { return it }
        if (labels.size >= MAX_KEPT_LABELS) labels.clear()
        return measurer.measure(
            text = text,
            style = LabelStyle,
            overflow = TextOverflow.Ellipsis,
            maxLines = 1,
            constraints = Constraints(maxWidth = maxWidthPx),
        ).also { labels[text] = it }
    }

    private companion object {
        const val MAX_KEPT_LABELS = 300
    }
}

private val LabelStyle = TextStyle(color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)

private val LineWidth = 4.dp
private val EmphasizedLineWidth = 5.5.dp
private val CasingWidth = 1.5.dp
private val EdgeWidth = 1.dp
private val DotRadius = 3.5.dp
private val HandleRadius = 7.dp
private val HandleHole = 3.dp
private val Rim = 1.5.dp
private val ClipMargin = 48.dp
private val LabelGap = 5.dp
private val LabelMaxWidth = 180.dp
private const val MAX_WORLD_COPIES = 32
private const val MAX_LABELS_PER_LINE = 60
private val CollapseExtent = 24.dp
private val BadgeRadius = 9.dp
private val BadgeRing = 2.dp
private val BadgeGlyphSize = 11.dp
private val BadgeGlyphWidth = 1.6.dp

private val LightCasing = Color.White.copy(alpha = 0.92f)
private val DarkCasing = Color.Black.copy(alpha = 0.6f)
private val Edge = Color.Black.copy(alpha = 0.35f)
private val LabelOutline = Color.Black.copy(alpha = 0.8f)
private val BadgeLightFill = Color.White
private val BadgeDarkFill = Color(0xFF202124)

private val OpenGlyph = floatArrayOf(0.14f, 0.78f, 0.4f, 0.26f, 0.62f, 0.7f, 0.86f, 0.22f)
private val ClosedGlyph = floatArrayOf(0.2f, 0.28f, 0.84f, 0.2f, 0.8f, 0.78f, 0.24f, 0.8f)

private fun isLight(color: Color): Boolean = color.luminance() > 0.6f

private fun casingFor(color: Color): Color = if (isLight(color)) DarkCasing else LightCasing

internal fun DrawScope.drawLines(
    camera: MapCameraState,
    lines: List<MapPolyline>,
    selectedId: String?,
    editable: Boolean,
    painter: LinePainter,
    textMeasurer: TextMeasurer,
) {
    if (lines.isEmpty()) return
    val world = camera.worldSize()
    val collapse = CollapseExtent.toPx()
    var selected: MapPolyline? = null
    for (line in lines) {
        if (line.editable != editable || line.collapsedAt(world, collapse)) continue
        if (line.id == selectedId) selected = line else drawLine(camera, line, emphasized = line.editable, painter, textMeasurer)
    }
    selected?.let { drawLine(camera, it, emphasized = true, painter, textMeasurer) }
    if (!editable) drawBadges(camera, lines, selectedId, painter)
}

private fun DrawScope.drawBadges(camera: MapCameraState, lines: List<MapPolyline>, selectedId: String?, painter: LinePainter) {
    val badges = painter.badges
    badges.layOut(camera, lines, selectedId, this, size.width, size.height)
    for (index in badges.count - 1 downTo 0) {
        val line = badges.line(index)
        drawBadge(line, badges.x(index), badges.y(index), emphasized = line.id == selectedId, painter)
    }
}

private fun DrawScope.drawBadge(line: MapPolyline, x: Float, y: Float, emphasized: Boolean, painter: LinePainter) {
    val scale = if (emphasized) MarkerAtlas.EMPHASIS_SCALE else 1f
    val color = Color(line.color)
    val center = Offset(x, y)
    val radius = BadgeRadius.toPx() * scale
    drawCircle(Edge, radius + EdgeWidth.toPx(), center)
    drawCircle(color, radius, center)
    drawCircle(if (isLight(color)) BadgeDarkFill else BadgeLightFill, radius - BadgeRing.toPx() * scale, center)

    val glyph = if (line.closed) ClosedGlyph else OpenGlyph
    val side = BadgeGlyphSize.toPx() * scale
    val path = painter.path
    path.rewind()
    for (corner in 0 until glyph.size / 2) {
        val cornerX = x + (glyph[corner * 2] - 0.5f) * side
        val cornerY = y + (glyph[corner * 2 + 1] - 0.5f) * side
        if (corner == 0) path.moveTo(cornerX, cornerY) else path.lineTo(cornerX, cornerY)
    }
    if (line.closed) path.close()
    drawPath(path, color, style = Stroke(BadgeGlyphWidth.toPx() * scale, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

private fun DrawScope.drawLine(camera: MapCameraState, line: MapPolyline, emphasized: Boolean, painter: LinePainter, textMeasurer: TextMeasurer) {
    val count = line.points.size
    if (count == 0) return
    val world = camera.worldSize()
    val color = Color(line.color)
    val width = (if (emphasized) EmphasizedLineWidth else LineWidth).toPx()
    val casingWidth = width + 2 * CasingWidth.toPx()
    val edged = !isLight(color)
    val dotRadius = (if (line.editable) HandleRadius else DotRadius).toPx() + Rim.toPx()
    val margin = (max(casingWidth / 2, dotRadius) + ClipMargin.toPx()).toDouble()

    val firstX = size.width / 2.0 + MapCameraState.wrapDelta(line.xs[0] - camera.centerX) * world
    val centerY = size.height / 2.0
    val top = centerY + (line.minY - camera.centerY) * world
    val bottom = centerY + (line.maxY - camera.centerY) * world
    if (bottom < -margin || top > size.height + margin) return
    val left = firstX + (line.minX - line.xs[0]) * world
    val right = firstX + (line.maxX - line.xs[0]) * world
    val firstCopy = ceil((-margin - right) / world).toInt()
    val lastCopy = min(floor((size.width + margin - left) / world).toInt(), firstCopy + MAX_WORLD_COPIES)

    for (copy in firstCopy..lastCopy) {
        val originX = firstX + copy * world
        if (count > 1) {
            val path = painter.path
            path.rewind()
            val inView = left + copy * world >= -margin && right + copy * world <= size.width + margin &&
                top >= -margin && bottom <= size.height + margin
            if (inView) {
                for (index in 0 until count) {
                    val x = (originX + (line.xs[index] - line.xs[0]) * world).toFloat()
                    val y = (centerY + (line.ys[index] - camera.centerY) * world).toFloat()
                    if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                if (line.joined) path.close()
            } else {
                clipped(camera, line, originX, world, margin, painter)
            }
            if (edged) drawPath(path, Edge, style = Stroke(casingWidth + 2 * EdgeWidth.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(path, casingFor(color), style = Stroke(casingWidth, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(path, color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        if (emphasized || line.hasNames) drawLinePoints(camera, line, originX, world, color, all = emphasized, painter, textMeasurer)
    }
}

private fun DrawScope.clipped(camera: MapCameraState, line: MapPolyline, originX: Double, world: Double, margin: Double, painter: LinePainter) {
    val path = painter.path
    val clip = painter.clip
    val centerY = size.height / 2.0
    val count = line.points.size
    val segments = if (line.joined) count else count - 1
    var fromX = originX
    var fromY = centerY + (line.ys[0] - camera.centerY) * world
    var penAtEnd = false
    for (segment in 0 until segments) {
        val next = segment + 1
        val toX = originX + ((if (next == count) line.closingX else line.xs[next]) - line.xs[0]) * world
        val toY = centerY + (line.ys[if (next == count) 0 else next] - camera.centerY) * world
        if (clip.cut(fromX, fromY, toX, toY, -margin, -margin, size.width + margin, size.height + margin)) {
            if (!penAtEnd || clip.start > 0.0) {
                path.moveTo((fromX + (toX - fromX) * clip.start).toFloat(), (fromY + (toY - fromY) * clip.start).toFloat())
            }
            path.lineTo((fromX + (toX - fromX) * clip.end).toFloat(), (fromY + (toY - fromY) * clip.end).toFloat())
            penAtEnd = clip.end >= 1.0
        } else {
            penAtEnd = false
        }
        fromX = toX
        fromY = toY
    }
}

private fun DrawScope.drawLinePoints(
    camera: MapCameraState,
    line: MapPolyline,
    originX: Double,
    world: Double,
    color: Color,
    all: Boolean,
    painter: LinePainter,
    textMeasurer: TextMeasurer,
) {
    val radius = (if (line.editable) HandleRadius else DotRadius).toPx()
    val rim = Rim.toPx()
    val centerY = size.height / 2.0
    val reach = radius + rim
    val rimColor = casingFor(color)
    val edged = !isLight(color)
    var labels = 0
    var lastX = Float.NEGATIVE_INFINITY
    var lastY = Float.NEGATIVE_INFINITY
    for (index in line.points.indices) {
        val x = (originX + (line.xs[index] - line.xs[0]) * world).toFloat()
        val y = (centerY + (line.ys[index] - camera.centerY) * world).toFloat()
        if (y < -reach || y > size.height + reach || x > size.width + reach) continue
        val name = line.points[index].name
        if (!all && name.isEmpty()) continue
        val labelRoom = if (name.isEmpty()) 0f else LabelMaxWidth.toPx() + LabelGap.toPx()
        if (x < -reach - labelRoom) continue
        if (!line.editable && name.isEmpty() && hypot(x - lastX, y - lastY) < reach * 2.5f) continue
        lastX = x
        lastY = y
        val center = Offset(x, y)
        if (edged) drawCircle(Edge, radius + rim + EdgeWidth.toPx(), center)
        drawCircle(rimColor, radius + rim, center)
        drawCircle(color, radius, center)
        if (line.editable && index > 0) drawCircle(Color.White, HandleHole.toPx(), center)
        if (name.isNotEmpty() && labels < MAX_LABELS_PER_LINE) {
            labels++
            val layout = painter.label(name, textMeasurer, LabelMaxWidth.roundToPx())
            val corner = Offset(x + reach + LabelGap.toPx(), y - layout.size.height / 2f)
            drawText(layout, color = LabelOutline, topLeft = corner, drawStyle = Stroke(3.dp.toPx(), join = StrokeJoin.Round))
            drawText(layout, color = Color.White, topLeft = corner, drawStyle = Fill)
        }
    }
}

internal class SegmentClip {
    var start = 0.0
        private set
    var end = 1.0
        private set

    fun cut(x0: Double, y0: Double, x1: Double, y1: Double, left: Double, top: Double, right: Double, bottom: Double): Boolean {
        start = 0.0
        end = 1.0
        val dx = x1 - x0
        val dy = y1 - y0
        return edge(-dx, x0 - left) && edge(dx, right - x0) && edge(-dy, y0 - top) && edge(dy, bottom - y0)
    }

    private fun edge(p: Double, q: Double): Boolean {
        if (p == 0.0) return q >= 0.0
        val t = q / p
        if (p < 0.0) {
            if (t > end) return false
            if (t > start) start = t
        } else {
            if (t < start) return false
            if (t < end) end = t
        }
        return true
    }
}

// badges stand in for the lines too small on screen
internal class LineBadges {
    var count = 0
        private set
    private var owners = arrayOfNulls<MapPolyline>(16)
    private var xs = FloatArray(16)
    private var ys = FloatArray(16)
    private var cells = IntArray(0)
    private var next = IntArray(16)
    private var columns = 0
    private var rows = 0
    private var spacing = 1f
    private var margin = 0f

    fun line(index: Int): MapPolyline = owners[index] ?: error("There is no badge $index")
    fun x(index: Int): Float = xs[index]
    fun y(index: Int): Float = ys[index]

    fun layOut(camera: MapCameraState, lines: List<MapPolyline>, selectedId: String?, density: Density, width: Float, height: Float) {
        count = 0
        columns = 0
        if (lines.isEmpty() || width <= 0f || height <= 0f) return
        val world = camera.worldSize()
        val collapse = with(density) { CollapseExtent.toPx() }
        spacing = with(density) { BadgeRadius.toPx() } * 2f
        margin = spacing * 3f
        if (selectedId != null) {
            for (line in lines) if (line.id == selectedId) place(camera, line, world, collapse, width, height)
        }
        for (index in lines.indices.reversed()) {
            val line = lines[index]
            if (line.id != selectedId) place(camera, line, world, collapse, width, height)
        }
    }

    private fun place(camera: MapCameraState, line: MapPolyline, world: Double, collapse: Float, width: Float, height: Float) {
        if (!line.collapsedAt(world, collapse)) return
        val y = (height / 2.0 + (line.middleY - camera.centerY) * world).toFloat()
        if (y < -margin || y > height + margin) return
        val nearest = width / 2.0 + MapCameraState.wrapDelta(line.middleX - camera.centerX) * world
        val firstCopy = ceil((-margin - nearest) / world).toInt()
        val lastCopy = min(floor((width + margin - nearest) / world).toInt(), firstCopy + MAX_WORLD_COPIES)
        for (copy in firstCopy..lastCopy) {
            if (columns == 0) startGrid(width, height)
            add(line, (nearest + copy * world).toFloat(), y)
        }
    }

    private fun startGrid(width: Float, height: Float) {
        columns = ((width + 2 * margin) / spacing).toInt() + 1
        rows = ((height + 2 * margin) / spacing).toInt() + 1
        if (cells.size < columns * rows) cells = IntArray(columns * rows)
        cells.fill(-1, 0, columns * rows)
    }

    private fun add(line: MapPolyline, x: Float, y: Float) {
        val column = ((x + margin) / spacing).toInt().coerceIn(0, columns - 1)
        val row = ((y + margin) / spacing).toInt().coerceIn(0, rows - 1)
        for (nearRow in max(row - 1, 0)..min(row + 1, rows - 1)) {
            for (nearColumn in max(column - 1, 0)..min(column + 1, columns - 1)) {
                var other = cells[nearRow * columns + nearColumn]
                while (other >= 0) {
                    val dx = xs[other] - x
                    val dy = ys[other] - y
                    if (dx * dx + dy * dy < spacing * spacing) return
                    other = next[other]
                }
            }
        }
        if (count == xs.size) {
            owners = owners.copyOf(count * 2)
            xs = xs.copyOf(count * 2)
            ys = ys.copyOf(count * 2)
            next = next.copyOf(count * 2)
        }
        owners[count] = line
        xs[count] = x
        ys[count] = y
        next[count] = cells[row * columns + column]
        cells[row * columns + column] = count
        count++
    }
}

internal class LineHit(val id: String, val at: Offset)

internal fun hitTestLines(
    camera: MapCameraState,
    lines: List<MapPolyline>,
    density: Density,
    position: Offset,
    touch: Boolean,
    selectedId: String? = null,
    badges: LineBadges = LineBadges(),
): LineHit? {
    if (lines.isEmpty() || !camera.hasViewport) return null
    hitTestBadges(camera, lines, density, position, touch, selectedId, badges)?.let { return it }
    val world = camera.worldSize()
    val collapse = with(density) { CollapseExtent.toPx() }
    val reach = with(density) { (if (touch) 16.dp else 7.dp).toPx() }.toDouble()
    val px = position.x.toDouble()
    val py = position.y.toDouble()
    val centerY = camera.viewportHeight / 2.0
    var best: String? = null
    var bestDistance = Double.MAX_VALUE
    var bestX = 0.0
    var bestY = 0.0
    for (line in lines) {
        val count = line.points.size
        if (line.editable || count < 2 || line.collapsedAt(world, collapse)) continue
        val top = centerY + (line.minY - camera.centerY) * world
        val bottom = centerY + (line.maxY - camera.centerY) * world
        if (py < top - reach || py > bottom + reach) continue
        val firstX = camera.viewportWidth / 2.0 + MapCameraState.wrapDelta(line.xs[0] - camera.centerX) * world
        val left = firstX + (line.minX - line.xs[0]) * world
        val right = firstX + (line.maxX - line.xs[0]) * world
        val firstCopy = ceil((px - reach - right) / world).toInt()
        val lastCopy = min(floor((px + reach - left) / world).toInt(), firstCopy + MAX_WORLD_COPIES)
        val segments = if (line.joined) count else count - 1
        for (copy in firstCopy..lastCopy) {
            val originX = firstX + copy * world
            var fromX = originX
            var fromY = centerY + (line.ys[0] - camera.centerY) * world
            for (segment in 0 until segments) {
                val next = segment + 1
                val toX = originX + ((if (next == count) line.closingX else line.xs[next]) - line.xs[0]) * world
                val toY = centerY + (line.ys[if (next == count) 0 else next] - camera.centerY) * world
                val dx = toX - fromX
                val dy = toY - fromY
                val lengthSquared = dx * dx + dy * dy
                val along = if (lengthSquared <= 0.0) 0.0 else (((px - fromX) * dx + (py - fromY) * dy) / lengthSquared).coerceIn(0.0, 1.0)
                val nearX = fromX + dx * along
                val nearY = fromY + dy * along
                val distance = hypot(px - nearX, py - nearY)
                if (distance <= reach && distance <= bestDistance) {
                    best = line.id
                    bestDistance = distance
                    bestX = nearX
                    bestY = nearY
                }
                fromX = toX
                fromY = toY
            }
        }
    }
    return best?.let { LineHit(it, Offset(bestX.toFloat(), bestY.toFloat())) }
}

private fun hitTestBadges(
    camera: MapCameraState,
    lines: List<MapPolyline>,
    density: Density,
    position: Offset,
    touch: Boolean,
    selectedId: String?,
    badges: LineBadges,
): LineHit? {
    badges.layOut(camera, lines, selectedId, density, camera.viewportWidth.toFloat(), camera.viewportHeight.toFloat())
    var best = -1
    var bestDistance = with(density) { (if (touch) 22.dp else 12.dp).toPx() }
    for (index in 0 until badges.count) {
        val distance = hypot(badges.x(index) - position.x, badges.y(index) - position.y)
        if (distance <= bestDistance) {
            best = index
            bestDistance = distance
        }
    }
    return if (best < 0) null else LineHit(badges.line(best).id, Offset(badges.x(best), badges.y(best)))
}

@Composable
fun LineImage(color: Long, modifier: Modifier = Modifier, size: Dp = 28.dp, closed: Boolean = false) {
    Canvas(modifier.size(size)) {
        val width = this.size.width
        val height = this.size.height
        val stroke = width * 0.12f
        val glyph = if (closed) ClosedGlyph else OpenGlyph
        val corners = List(glyph.size / 2) { Offset(glyph[it * 2] * width, glyph[it * 2 + 1] * height) }
        val path = Path().apply {
            corners.forEachIndexed { index, corner -> if (index == 0) moveTo(corner.x, corner.y) else lineTo(corner.x, corner.y) }
            if (closed) close()
        }
        val ink = Color(color)
        drawPath(path, ink, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
        for (corner in corners) {
            drawCircle(ink, stroke * 1.2f, corner)
            drawCircle(Color.White, stroke * 0.5f, corner)
        }
    }
}
