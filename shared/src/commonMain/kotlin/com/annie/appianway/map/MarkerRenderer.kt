package com.annie.appianway.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.annie.appianway.ui.icons.SYMBOL_VIEWPORT
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

internal class MarkerGeometry private constructor(
    val shape: MarkerShape,
    val radius: Float,
    val centerHeight: Float,
) {
    val bounds: Rect
        get() = Rect(
            left = -(radius + MARGIN),
            top = -(centerHeight + radius + MARGIN),
            right = radius + MARGIN,
            bottom = (if (shape == MarkerShape.Pin) 0f else radius) + MARGIN + SHADOW_DROP,
        )

    val art: Rect
        get() = Rect(
            left = -(radius + OUTLINE),
            top = -(centerHeight + radius + OUTLINE),
            right = radius + OUTLINE,
            bottom = (if (shape == MarkerShape.Pin) 0f else radius) + OUTLINE,
        )

    companion object {
        const val OUTLINE = 1.5f
        const val SHADOW_DROP = 1.5f
        const val MARGIN = OUTLINE + 3f
        private const val PIN_CENTER_FACTOR = 2.2f
        private const val LABELED_SCALE = 1.25f

        fun of(icon: MarkerIcon, label: String = ""): MarkerGeometry {
            val grow = if (label.isEmpty()) 1f else LABELED_SCALE
            return when (icon.shape) {
                MarkerShape.Pin -> MarkerGeometry(MarkerShape.Pin, 10.5f, 10.5f * PIN_CENTER_FACTOR)
                MarkerShape.Circle -> MarkerGeometry(MarkerShape.Circle, 9f * grow, 0f)
                MarkerShape.Square -> MarkerGeometry(MarkerShape.Square, 8.5f * grow, 0f)
                MarkerShape.Diamond -> MarkerGeometry(MarkerShape.Diamond, 10.5f * grow, 0f)
                MarkerShape.Glyph -> MarkerGeometry(MarkerShape.Glyph, 13f, 0f)
            }
        }
    }
}

internal class MarkerGlyphs {
    private val paths = HashMap<String, Path>()
    fun path(icon: MarkerIcon): Path? {
        val data = icon.glyphPath ?: return null
        return paths.getOrPut(icon.id) { PathParser().parsePathString(data).toPath() }
    }
}

internal fun DrawScope.drawMarker(
    icon: MarkerIcon,
    color: Color,
    anchor: Offset,
    glyphs: MarkerGlyphs,
    scale: Float = 1f,
    shadow: Boolean = true,
    label: String = "",
    textMeasurer: TextMeasurer? = null,
) {
    val text = icon.labelFor(label)
    val geometry = MarkerGeometry.of(icon, text)
    val unit = density * scale 
    val r = geometry.radius * unit
    val center = Offset(0f, -geometry.centerHeight * unit)
    val glyph = if (geometry.shape == MarkerShape.Glyph) glyphs.path(icon) else null
    val outline = if (glyph != null) glyphOutline(glyph, r) else outlinePath(geometry, r, center)
    val light = color.luminance() > 0.55f
    val ink = if (light) Color(0xE6202124) else Color.White
    val edge = if (glyph != null && light) Color(0xFF202124) else Color.White

    translate(anchor.x, anchor.y) {
        if (shadow) {
            translate(0f, MarkerGeometry.SHADOW_DROP * unit) {
                drawPath(outline, Color.Black.copy(alpha = 0.10f), style = Stroke(width = 5f * unit, join = StrokeJoin.Round))
                drawPath(outline, Color.Black.copy(alpha = 0.13f), style = Stroke(width = 2.5f * unit, join = StrokeJoin.Round))
                drawPath(outline, Color.Black.copy(alpha = 0.18f))
            }
        }
        drawPath(outline, edge, style = Stroke(width = 2f * MarkerGeometry.OUTLINE * unit, join = StrokeJoin.Round))
        drawPath(outline, color)

        if (geometry.shape == MarkerShape.Pin) {
            drawCircle(ink, radius = r * 0.38f, center = center)
        } else if (text.isNotEmpty() && textMeasurer != null) {
            val room = when (geometry.shape) {
                MarkerShape.Diamond -> if (text.length == 1) 0.95f else 0.76f
                MarkerShape.Square -> if (text.length == 1) 1.3f else 1.02f
                else -> if (text.length == 1) 1.25f else 0.98f
            }
            val fontPx = r * room
            val layout = textMeasurer.measure(
                text = text,
                style = TextStyle(color = ink, fontSize = fontPx.toSp(), fontWeight = FontWeight.Bold),
                softWrap = false,
                maxLines = 1,
                density = this,
            )
            drawText(
                layout,
                topLeft = Offset(center.x - layout.size.width / 2f, center.y - (layout.firstBaseline - fontPx * 0.36f)),
            )
        }
    }
}

private fun glyphOutline(glyph: Path, r: Float): Path {
    val k = 2f * r / SYMBOL_VIEWPORT
    return Path().apply {
        addPath(glyph)
        transform(Matrix().apply {
            translate(-r, r)
            scale(k, k)
        })
    }
}

private fun outlinePath(geometry: MarkerGeometry, r: Float, center: Offset): Path = Path().apply {
    when (geometry.shape) {
        MarkerShape.Pin -> {
            val sinB = sin(PIN_SHOULDER_RADIANS)
            val cosB = cos(PIN_SHOULDER_RADIANS)
            val shoulderX = r * cosB
            val shoulderY = center.y + r * sinB
            val controlX = shoulderX - 1.1f * r * sinB
            val controlY = shoulderY + 1.1f * r * cosB
            moveTo(0f, 0f)
            quadraticTo(-controlX, controlY, -shoulderX, shoulderY)
            arcTo(
                rect = Rect(center = center, radius = r),
                startAngleDegrees = 180f - PIN_SHOULDER_DEGREES,
                sweepAngleDegrees = 180f + 2f * PIN_SHOULDER_DEGREES,
                forceMoveTo = false,
            )
            quadraticTo(controlX, controlY, 0f, 0f)
            close()
        }
        MarkerShape.Circle -> addOval(Rect(center = center, radius = r))
        MarkerShape.Square -> addRoundRect(
            androidx.compose.ui.geometry.RoundRect(Rect(center = center, radius = r), CornerRadius(r * 0.3f)),
        )
        MarkerShape.Diamond -> {
            moveTo(center.x, center.y - r)
            lineTo(center.x + r, center.y)
            lineTo(center.x, center.y + r)
            lineTo(center.x - r, center.y)
            close()
        }
        MarkerShape.Glyph -> addOval(Rect(center = center, radius = r * 0.6f))
    }
}

private const val PIN_SHOULDER_DEGREES = 32f
private const val PIN_SHOULDER_RADIANS = (PIN_SHOULDER_DEGREES * kotlin.math.PI / 180.0).toFloat()

internal expect fun ImageBitmap.markImmutable()

internal class MarkerSprite(
    val page: MarkerAtlas.Page,
    val srcOffset: IntOffset,
    val srcSize: IntSize,
    val anchorX: Int,
    val anchorY: Int,
    val hitCenterY: Float,
    val hitRadius: Float,
)

internal object MarkerAtlas {
    const val EMPHASIS_SCALE = 1.3f

    private const val PAGE_WIDTH = 1024
    private const val MAX_PAGE_HEIGHT = 4096
    private const val HEIGHT_STEP = 256
    private const val GUTTER = 1

    private const val MAX_PAGES = 8

    private const val FRAMES_BETWEEN_FRESH_STARTS = 600

    private const val PLAIN_COLOR = 0xFF757575

    private data class Key(val iconId: String, val color: Long, val emphasized: Boolean, val label: String)

    internal class Pending(val icon: MarkerIcon, val color: Long, val scale: Float, val anchor: Offset, val label: String)

    class Page {
        var image: ImageBitmap? = null
            internal set

        internal val pending = ArrayList<Pending>()
        private var rowX = 0
        private var rowY = 0
        private var rowHeight = 0

        internal val usedHeight: Int get() = rowY + rowHeight

        internal fun reserve(width: Int, height: Int): IntOffset? {
            if (rowX + width > PAGE_WIDTH) {
                rowY += rowHeight + GUTTER
                rowX = 0
                rowHeight = 0
            }
            if (rowY + height > MAX_PAGE_HEIGHT) return null
            val slot = IntOffset(rowX, rowY)
            rowX += width + GUTTER
            rowHeight = maxOf(rowHeight, height)
            return slot
        }
    }

    private val sprites = HashMap<Key, MarkerSprite>()
    private val pages = ArrayList<Page>()
    private val glyphs = MarkerGlyphs()
    private var densityValue = 0f

    private var plain: MarkerSprite? = null
    private var plainEmphasized: MarkerSprite? = null

    private var full = false
    private var frames = 0L
    private var lastFreshStart = -FRAMES_BETWEEN_FRESH_STARTS.toLong()

    var generation = 0
        private set

    fun sprite(marker: MapMarker, emphasized: Boolean, density: Density): MarkerSprite {
        adoptDensity(density)
        if (marker.spriteGeneration != generation) {
            marker.spriteGeneration = generation
            marker.normalSprite = null
            marker.emphasizedSprite = null
        }
        return if (emphasized) {
            marker.emphasizedSprite ?: sprite(marker.iconId, marker.color, true, density, marker.label).also { marker.emphasizedSprite = it }
        } else {
            marker.normalSprite ?: sprite(marker.iconId, marker.color, false, density, marker.label).also { marker.normalSprite = it }
        }
    }

    fun sprite(iconId: String, color: Long, emphasized: Boolean, density: Density, label: String = ""): MarkerSprite {
        adoptDensity(density)
        if (plain == null) {
            plain = reserve(MarkerIcons.default, PLAIN_COLOR, false, density, "")
            plainEmphasized = reserve(MarkerIcons.default, PLAIN_COLOR, true, density, "")
        }
        val icon = MarkerIcons[iconId]
        val text = icon.labelFor(label)
        val key = Key(icon.id, color, emphasized, text)
        sprites[key]?.let { return it }
        val made = reserve(icon, color, emphasized, density, text)
        if (made != null) {
            sprites[key] = made
            return made
        }
        full = true
        return (if (emphasized) plainEmphasized else plain) ?: error("The atlas has no room for a single picture")
    }

    fun commit(density: Density, textMeasurer: TextMeasurer) {
        for (page in pages) {
            if (page.pending.isEmpty()) continue
            val previous = page.image
            val needed = ((page.usedHeight + HEIGHT_STEP - 1) / HEIGHT_STEP) * HEIGHT_STEP
            val height = maxOf(needed, previous?.height ?: 0).coerceAtMost(MAX_PAGE_HEIGHT)
            val image = ImageBitmap(PAGE_WIDTH, height)
            val canvas = Canvas(image)
            if (previous != null) canvas.drawImage(previous, Offset.Zero, Paint())
            CanvasDrawScope().draw(density, LayoutDirection.Ltr, canvas, Size(PAGE_WIDTH.toFloat(), height.toFloat())) {
                for (item in page.pending) {
                    drawMarker(item.icon, Color(item.color), item.anchor, glyphs, item.scale, label = item.label, textMeasurer = textMeasurer)
                }
            }
            image.markImmutable() //needed on Skia platforms
            page.image = image
            page.pending.clear()
        }
        frames++
        if (full && frames - lastFreshStart >= FRAMES_BETWEEN_FRESH_STARTS) {
            lastFreshStart = frames
            startAfresh()
        }
    }

    private fun adoptDensity(density: Density) {
        if (density.density == densityValue) return
        densityValue = density.density
        startAfresh()
    }

    private fun startAfresh() {
        sprites.clear()
        pages.clear()
        plain = null
        plainEmphasized = null
        full = false
        generation++
    }

    private fun reserve(icon: MarkerIcon, color: Long, emphasized: Boolean, density: Density, label: String): MarkerSprite? {
        val scale = if (emphasized) EMPHASIS_SCALE else 1f
        val geometry = MarkerGeometry.of(icon, label)
        val unit = density.density * scale
        val bounds = geometry.bounds
        val anchorX = ceil(-bounds.left * unit).toInt()
        val anchorY = ceil(-bounds.top * unit).toInt()
        val width = anchorX + ceil(bounds.right * unit).toInt()
        val height = anchorY + ceil(bounds.bottom * unit).toInt()

        var page = pages.lastOrNull()
        var slot = page?.reserve(width, height)
        if (page == null || slot == null) {
            if (pages.size >= MAX_PAGES) return null
            page = Page().also { pages += it }
            slot = page.reserve(width, height) ?: IntOffset.Zero
        }
        page.pending += Pending(icon, color, scale, Offset((slot.x + anchorX).toFloat(), (slot.y + anchorY).toFloat()), label)
        return MarkerSprite(
            page = page,
            srcOffset = slot,
            srcSize = IntSize(width, height),
            anchorX = anchorX,
            anchorY = anchorY,
            hitCenterY = -geometry.centerHeight * unit,
            hitRadius = geometry.radius * unit,
        )
    }
}

internal class MarkerBatch {
    var count = 0
        private set
    private var sprites = arrayOfNulls<MarkerSprite>(256)
    private var lefts = IntArray(256)
    private var tops = IntArray(256)

    fun clear() {
        count = 0
    }

    fun add(sprite: MarkerSprite, left: Int, top: Int) {
        if (count == sprites.size) {
            sprites = sprites.copyOf(count * 2)
            lefts = lefts.copyOf(count * 2)
            tops = tops.copyOf(count * 2)
        }
        sprites[count] = sprite
        lefts[count] = left
        tops[count] = top
        count++
    }

    fun draw(scope: DrawScope) {
        for (i in 0 until count) {
            val sprite = sprites[i] ?: continue
            val image = sprite.page.image ?: continue
            scope.drawImage(
                image = image,
                srcOffset = sprite.srcOffset,
                srcSize = sprite.srcSize,
                dstOffset = IntOffset(lefts[i], tops[i]),
                dstSize = sprite.srcSize,
            )
        }
    }
}

private val sharedGlyphs = MarkerGlyphs()

fun markerHeightDp(iconId: String, emphasized: Boolean, label: String = ""): Float {
    val icon = MarkerIcons[iconId]
    val scale = if (emphasized) MarkerAtlas.EMPHASIS_SCALE else 1f
    return -MarkerGeometry.of(icon, icon.labelFor(label)).art.top * scale
}

@Composable
fun MarkerImage(iconId: String, color: Long, modifier: Modifier = Modifier, size: Dp = 28.dp, label: String = "") {
    val glyphs = sharedGlyphs
    val icon = MarkerIcons[iconId]
    val textMeasurer = rememberTextMeasurer()
    Canvas(modifier.size(size)) {
        val art = MarkerGeometry.of(icon, icon.labelFor(label)).art
        val fit = minOf(this.size.width / art.width, this.size.height / art.height)
        val scale = fit / density
        val anchor = Offset(
            x = this.size.width / 2f,
            y = (this.size.height - art.height * fit) / 2f - art.top * fit,
        )
        drawMarker(icon, Color(color), anchor, glyphs, scale = scale, shadow = false, label = label, textMeasurer = textMeasurer)
    }
}
