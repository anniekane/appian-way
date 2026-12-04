package com.annie.appianway.map

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Velocity
import com.annie.appianway.geo.GeoBounds
import com.annie.appianway.geo.LatLon
import com.annie.appianway.geo.Mercator
import com.annie.appianway.mapsource.MapSource
import com.annie.appianway.model.CameraPosition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cosh
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tanh

data class MapPadding(val left: Float = 0f, val top: Float = 0f, val right: Float = 0f, val bottom: Float = 0f) {
    companion object {
        val Zero = MapPadding()
    }
}

// part of the world that's onscreen at the zoom level
@Stable
class MapCameraState(initial: CameraPosition? = null) {

    var centerX by mutableDoubleStateOf(Mercator.lonToX(initial?.lon ?: DEFAULT_POSITION.lon))
        private set
    var centerY by mutableDoubleStateOf(Mercator.latToY(initial?.lat ?: DEFAULT_POSITION.lat))
        private set
    var zoom by mutableDoubleStateOf(initial?.zoom ?: DEFAULT_POSITION.zoom)
        private set

    var viewportWidth by mutableIntStateOf(0)
        private set
    var viewportHeight by mutableIntStateOf(0)
        private set

    var tileScale by mutableFloatStateOf(1f)
        private set

    private var sourceMinZoom by mutableIntStateOf(MapSource.DEFAULT_MIN_ZOOM)
    private var sourceMaxZoom by mutableIntStateOf(MapSource.DEFAULT_MAX_ZOOM)

    var padding by mutableStateOf(MapPadding.Zero)

    var flightTarget by mutableStateOf<CameraPosition?>(null)
        private set

    var isMoving by mutableStateOf(false)
        private set

    private var animation: Job? = null
    private var pendingFit: (() -> Unit)? = null
    private var tileScaleSet = false
    private var wheelJob: Job? = null
    private var wheelTarget = 0.0
    private var wheelFocus = Offset.Zero

    val hasViewport: Boolean get() = viewportWidth > 0 && viewportHeight > 0

    val minZoom: Double
        get() {
            val fromViewport = if (viewportHeight > 0) log2(viewportHeight / (MapSource.TILE_SIZE * tileScale.toDouble())) else 0.0
            return max(sourceMinZoom.toDouble(), fromViewport).coerceAtMost(maxZoom)
        }

    val maxZoom: Double get() = sourceMaxZoom + OVER_ZOOM

    val position: CameraPosition
        get() = CameraPosition(lat = Mercator.yToLat(centerY), lon = Mercator.xToLon(centerX), zoom = zoom)

    internal fun setViewport(width: Int, height: Int) {
        if (width == viewportWidth && height == viewportHeight) return
        viewportWidth = width
        viewportHeight = height
        if (hasViewport) {
            pendingFit?.let { it() }
            pendingFit = null
            constrain()
        }
    }

    internal fun setTileScale(scale: Float) {
        if (scale <= 0f) return
        if (!tileScaleSet) {
            tileScaleSet = true
            tileScale = scale
        } else if (scale != tileScale) {
            val world = worldSize()
            tileScale = scale
            zoom = log2(world / (MapSource.TILE_SIZE * scale.toDouble()))
        }
        constrain()
    }

    internal fun setZoomRange(source: MapSource) {
        sourceMinZoom = source.shallowestZoom
        sourceMaxZoom = source.deepestView
        constrain()
    }

    fun worldSize(atZoom: Double = zoom): Double = MapSource.TILE_SIZE * tileScale * 2.0.pow(atZoom)

    fun screenToWorldX(x: Float): Double = centerX + (x - viewportWidth / 2.0) / worldSize()
    fun screenToWorldY(y: Float): Double = centerY + (y - viewportHeight / 2.0) / worldSize()

    fun screenToLatLon(point: Offset): LatLon = LatLon(
        lat = Mercator.yToLat(screenToWorldY(point.y).coerceIn(0.0, 1.0)),
        lon = Mercator.normalizeLon(Mercator.xToLon(screenToWorldX(point.x))),
    )

    fun worldToScreen(worldX: Double, worldY: Double): Offset {
        val world = worldSize()
        return Offset(
            x = (viewportWidth / 2.0 + wrapDelta(worldX - centerX) * world).toFloat(),
            y = (viewportHeight / 2.0 + (worldY - centerY) * world).toFloat(),
        )
    }

    fun latLonToScreen(lat: Double, lon: Double): Offset = worldToScreen(Mercator.lonToX(lon), Mercator.latToY(lat))

    fun visibleBounds(): GeoBounds {
        val topLeft = screenToLatLon(Offset.Zero)
        val bottomRight = screenToLatLon(Offset(viewportWidth.toFloat(), viewportHeight.toFloat()))
        return GeoBounds(south = bottomRight.lat, west = topLeft.lon, north = topLeft.lat, east = bottomRight.lon)
    }

    fun metersPerPixel(): Double = Mercator.metersPerPixel(Mercator.yToLat(centerY), worldSize())

    val focusPoint: Offset
        get() = Offset(
            x = padding.left + (viewportWidth - padding.left - padding.right) / 2f,
            y = padding.top + (viewportHeight - padding.top - padding.bottom) / 2f,
        )

    fun moveTo(lat: Double, lon: Double, zoom: Double = this.zoom) {
        stop()
        val destination = centerFor(Mercator.lonToX(lon), Mercator.latToY(lat), zoom.coerceIn(minZoom, maxZoom))
        apply(destination.x, destination.y, destination.zoom)
    }

    fun moveTo(position: CameraPosition) {
        stop()
        apply(Mercator.lonToX(position.lon), Mercator.latToY(position.lat), position.zoom)
    }

    fun panBy(dx: Float, dy: Float) {
        val world = worldSize()
        apply(centerX - dx / world, centerY - dy / world, zoom)
    }

    fun zoomBy(delta: Double, focus: Offset) = zoomAround(zoom + delta, focus)

    fun zoomAround(newZoom: Double, focus: Offset) {
        val worldX = screenToWorldX(focus.x)
        val worldY = screenToWorldY(focus.y)
        placeWorldPointAt(worldX, worldY, newZoom.coerceIn(minZoom, maxZoom), focus)
    }

    fun stop() {
        animation?.cancel()
        animation = null
        flightTarget = null
        isMoving = false
    }

    internal fun markGesture(active: Boolean) {
        isMoving = active
    }

    fun animateZoomStep(scope: CoroutineScope, direction: Int, focus: Offset = focusPoint) {
        val target = if (direction > 0) floor(zoom + 1.0 + SNAP_EPSILON) else ceil(zoom - 1.0 - SNAP_EPSILON)
        animateZoomTo(scope, target, focus)
    }

    fun animateZoomTo(scope: CoroutineScope, target: Double, focus: Offset = focusPoint) {
        val from = zoom
        val to = target.coerceIn(minZoom, maxZoom)
        if (abs(to - from) < 1e-6) return
        val worldX = screenToWorldX(focus.x)
        val worldY = screenToWorldY(focus.y)
        val endWorld = worldSize(to)
        val endX = worldX - (focus.x - viewportWidth / 2.0) / endWorld
        val endY = (worldY - (focus.y - viewportHeight / 2.0) / endWorld).coerceIn(0.0, 1.0)
        launchAnimation(scope) {
            flightTarget = CameraPosition(lat = Mercator.yToLat(endY), lon = Mercator.xToLon(endX), zoom = to)
            animate(0f, 1f, animationSpec = tween(ZOOM_STEP_MILLIS, easing = FastOutSlowInEasing)) { t, _ ->
                placeWorldPointAt(worldX, worldY, from + (to - from) * t, focus)
            }
        }
    }

    fun wheelZoom(scope: CoroutineScope, deltaLevels: Double, focus: Offset) {
        val running = wheelJob?.isActive == true
        wheelTarget = ((if (running) wheelTarget else zoom) + deltaLevels).coerceIn(minZoom, maxZoom)
        wheelFocus = focus
        if (running) return
        launchAnimation(scope) {
            var last = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                val dt = ((now - last) / 1e9).coerceIn(0.0, 0.1)
                last = now
                val remaining = wheelTarget - zoom
                if (abs(remaining) < 0.003) {
                    zoomAround(wheelTarget, wheelFocus)
                    break
                }
                val before = zoom
                zoomAround(zoom + remaining * (1.0 - exp(-dt * WHEEL_RESPONSE)), wheelFocus)
                if (zoom == before && dt > 0.0) break 
            }
        }
        wheelJob = animation
    }

    fun fling(scope: CoroutineScope, velocity: Velocity) {
        val speed = hypot(velocity.x, velocity.y)
        if (speed < MIN_FLING_SPEED || speed.isNaN()) return
        val dirX = velocity.x / speed
        val dirY = velocity.y / speed
        launchAnimation(scope) {
            var traveled = 0f
            AnimationState(initialValue = 0f, initialVelocity = speed)
                .animateDecay(exponentialDecay(frictionMultiplier = FLING_FRICTION, absVelocityThreshold = 12f)) {
                    val step = value - traveled
                    traveled = value
                    panBy(dirX * step, dirY * step)
                }
        }
    }

    fun flyTo(
        scope: CoroutineScope,
        lat: Double,
        lon: Double,
        zoom: Double = this.zoom,
        screenOffset: Offset = Offset.Zero,
    ) {
        if (!hasViewport) {
            moveTo(lat, lon, zoom)
            return
        }
        val end = centerFor(Mercator.lonToX(lon), Mercator.latToY(lat), zoom.coerceIn(minZoom, maxZoom), screenOffset)
        flyToCenter(scope, end.x, end.y, end.zoom)
    }

    fun fitBounds(
        bounds: GeoBounds,
        scope: CoroutineScope? = null,
        maxFitZoom: Double = DEFAULT_FIT_MAX_ZOOM,
        marginPx: Float = 0f,
        wholeLevel: Boolean = true,
    ) {
        if (!hasViewport) {
            pendingFit = { fitBounds(bounds, null, maxFitZoom, marginPx, wholeLevel) }
            return
        }
        val x0 = Mercator.lonToX(bounds.west)
        var x1 = Mercator.lonToX(bounds.east)
        if (x1 < x0) x1 += 1.0
        val y0 = Mercator.latToY(bounds.north)
        val y1 = Mercator.latToY(bounds.south)

        val availableWidth = (viewportWidth - padding.left - padding.right - 2 * marginPx).coerceAtLeast(64f)
        val availableHeight = (viewportHeight - padding.top - padding.bottom - 2 * marginPx).coerceAtLeast(64f)
        val base = MapSource.TILE_SIZE * tileScale.toDouble()
        val zoomX = if (x1 - x0 > 1e-12) log2(availableWidth / (base * (x1 - x0))) else Double.MAX_VALUE
        val zoomY = if (y1 - y0 > 1e-12) log2(availableHeight / (base * (y1 - y0))) else Double.MAX_VALUE
        val exactZoom = min(min(zoomX, zoomY), maxFitZoom)
        val fitZoom = (if (wholeLevel) floor(exactZoom + SNAP_EPSILON) else exactZoom).coerceIn(minZoom, maxZoom)
        val destination = centerFor((x0 + x1) / 2.0, (y0 + y1) / 2.0, fitZoom)

        if (scope == null) {
            stop()
            apply(destination.x, destination.y, destination.zoom)
        } else {
            flyToCenter(scope, destination.x, destination.y, destination.zoom)
        }
    }

    private class Center(val x: Double, val y: Double, val zoom: Double)

    private fun centerFor(worldX: Double, worldY: Double, atZoom: Double, screenOffset: Offset = Offset.Zero): Center {
        val world = worldSize(atZoom)
        val focus = focusPoint + screenOffset
        return Center(
            x = worldX - (focus.x - viewportWidth / 2.0) / world,
            y = worldY - (focus.y - viewportHeight / 2.0) / world,
            zoom = atZoom,
        )
    }

    private fun placeWorldPointAt(worldX: Double, worldY: Double, atZoom: Double, screen: Offset) {
        val world = worldSize(atZoom)
        apply(
            x = worldX - (screen.x - viewportWidth / 2.0) / world,
            y = worldY - (screen.y - viewportHeight / 2.0) / world,
            newZoom = atZoom,
        )
    }

    private fun apply(x: Double, y: Double, newZoom: Double) {
        zoom = newZoom
        centerX = x
        centerY = y
        constrain()
    }

    private fun constrain() {
        val clampedZoom = zoom.coerceIn(minZoom, maxZoom)
        if (clampedZoom != zoom) zoom = clampedZoom
        var x = centerX % 1.0
        if (x < 0) x += 1.0
        if (x != centerX) centerX = x
        if (viewportHeight > 0) {
            val half = viewportHeight / 2.0 / worldSize()
            val y = if (half >= 0.5) 0.5 else centerY.coerceIn(half, 1.0 - half)
            if (y != centerY) centerY = y
        }
    }

    private fun launchAnimation(scope: CoroutineScope, block: suspend () -> Unit) {
        stop()
        isMoving = true
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                block()
            } finally {
                if (animation == coroutineContext[Job]) {
                    animation = null
                    flightTarget = null
                    isMoving = false
                }
            }
        }
        animation = job
        job.start()
    }

    private fun flyToCenter(scope: CoroutineScope, endX: Double, endY: Double, endZoom: Double) {
        val startX = centerX
        val startY = centerY
        val startZoom = zoom
        val dx = wrapDelta(endX - startX)
        val dy = endY - startY

        val w0 = max(viewportWidth, viewportHeight).toDouble()
        val w1 = w0 / 2.0.pow(endZoom - startZoom)
        val u1 = hypot(dx, dy) * worldSize(startZoom)
        val rho = FLIGHT_CURVE
        val rho2 = rho * rho

        fun r(end: Boolean): Double {
            val b = (w1 * w1 - w0 * w0 + (if (end) -1 else 1) * rho2 * rho2 * u1 * u1) / (2 * (if (end) w1 else w0) * rho2 * u1)
            return ln(sqrt(b * b + 1) - b)
        }

        val r0 = if (u1 > 1e-6) r(false) else 0.0
        var pathLength = if (u1 > 1e-6) (r(true) - r0) / rho else Double.NaN
        var span: (Double) -> Double = { s -> cosh(r0) / cosh(r0 + rho * s) }
        var progress: (Double) -> Double = { s -> w0 * ((cosh(r0) * tanh(r0 + rho * s) - sinh(r0)) / rho2) / u1 }
        if (pathLength.isNaN() || pathLength.isInfinite() || u1 <= 1e-6) {
            if (abs(w0 - w1) < 1e-6) {
                stop()
                apply(endX, endY, endZoom)
                return
            }
            val k = if (w1 < w0) -1.0 else 1.0
            pathLength = abs(ln(w1 / w0)) / rho
            span = { s -> exp(k * rho * s) }
            progress = { 0.0 }
        }

        val duration = (1000.0 * pathLength / FLIGHT_SPEED).coerceIn(MIN_FLIGHT_MILLIS, MAX_FLIGHT_MILLIS).toInt()
        val total = pathLength
        launchAnimation(scope) {
            flightTarget = CameraPosition(lat = Mercator.yToLat(endY.coerceIn(0.0, 1.0)), lon = Mercator.xToLon(endX), zoom = endZoom)
            animate(0f, 1f, animationSpec = tween(duration, easing = FLIGHT_EASING)) { t, _ ->
                if (t >= 1f) {
                    apply(endX, endY, endZoom)
                } else {
                    val s = t * total
                    val along = progress(s)
                    apply(startX + dx * along, startY + dy * along, startZoom + log2(1.0 / span(s)))
                }
            }
            apply(endX, endY, endZoom)
        }
    }

    companion object {
        val DEFAULT_POSITION = CameraPosition(lat = 25.0, lon = 10.0, zoom = 2.0)
        const val OVER_ZOOM = 1.0
        const val DEFAULT_FIT_MAX_ZOOM = 16.0

        private const val SNAP_EPSILON = 1e-3
        private const val ZOOM_STEP_MILLIS = 260
        private const val MIN_FLING_SPEED = 120f
        private const val FLING_FRICTION = 1.35f
        private const val WHEEL_RESPONSE = 14.0
        private const val FLIGHT_CURVE = 1.42
        private const val FLIGHT_SPEED = 1.4
        private const val MIN_FLIGHT_MILLIS = 350.0
        private const val MAX_FLIGHT_MILLIS = 2400.0
        private val FLIGHT_EASING = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)

        fun wrapDelta(delta: Double): Double = delta - round(delta)
    }
}
