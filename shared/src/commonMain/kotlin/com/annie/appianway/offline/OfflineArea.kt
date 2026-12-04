package com.annie.appianway.offline

import com.annie.appianway.geo.GeoBounds
import com.annie.appianway.geo.Geodesy
import com.annie.appianway.geo.Mercator
import com.annie.appianway.map.MapCameraState
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

// offline download- part of the world it covers
@Serializable
sealed interface OfflineArea {

    @Serializable
    @SerialName("circle")
    data class Circle(val lat: Double, val lon: Double, val radiusMeters: Double) : OfflineArea

    @Serializable
    @SerialName("outline")
    data class Outline(val corners: List<Corner>) : OfflineArea

    @Serializable
    data class Corner(val lat: Double, val lon: Double)

    companion object {
        const val MIN_RADIUS_METERS = 50.0

        const val MAX_RADIUS_METERS = 500_000.0

        const val MAX_CENTER_LATITUDE = 80.0

        const val MAX_CORNERS = 160
    }
}

// closed line on a map
class WorldOutline(val xs: DoubleArray, val ys: DoubleArray) {
    init {
        require(xs.size == ys.size && xs.size >= 3) { "An outline has at least three corners" }
    }

    val minX: Double = xs.min()
    val maxX: Double = xs.max()
    val minY: Double = ys.min()
    val maxY: Double = ys.max()

    fun contains(x: Double, y: Double): Boolean {
        if (y < minY || y > maxY) return false
        val px = minX + (x - minX).mod(1.0)
        if (px > maxX) return false
        var winding = 0
        var j = xs.lastIndex
        for (i in xs.indices) {
            val side = (xs[i] - xs[j]) * (y - ys[j]) - (px - xs[j]) * (ys[i] - ys[j])
            if (ys[j] <= y) {
                if (ys[i] > y && side > 0) winding++
            } else if (ys[i] <= y && side < 0) {
                winding--
            }
            j = i
        }
        return winding != 0
    }
}

private const val CIRCLE_SEGMENTS = 120

fun OfflineArea.toWorldOutline(): WorldOutline = when (this) {
    is OfflineArea.Circle -> {
        val reach = radiusMeters / cos(PI / CIRCLE_SEGMENTS)
        val xs = DoubleArray(CIRCLE_SEGMENTS)
        val ys = DoubleArray(CIRCLE_SEGMENTS)
        for (i in 0 until CIRCLE_SEGMENTS) {
            val corner = Geodesy.destination(lat, lon, bearingDegrees = 360.0 * i / CIRCLE_SEGMENTS, distanceMeters = reach)
            xs[i] = Mercator.lonToX(corner.lon)
            ys[i] = Mercator.latToY(corner.lat)
        }
        WorldOutline(xs, ys)
    }
    is OfflineArea.Outline -> {
        val xs = DoubleArray(corners.size)
        val ys = DoubleArray(corners.size)
        for (i in corners.indices) {
            val x = Mercator.lonToX(corners[i].lon)
            xs[i] = if (i == 0) x else xs[i - 1] + MapCameraState.wrapDelta(x - xs[i - 1])
            ys[i] = Mercator.latToY(corners[i].lat)
        }
        WorldOutline(xs, ys)
    }
}

fun OfflineArea.bounds(): GeoBounds = toWorldOutline().let { outline ->
    GeoBounds(
        south = Mercator.yToLat(outline.maxY),
        west = Mercator.normalizeLon(Mercator.xToLon(outline.minX)),
        north = Mercator.yToLat(outline.minY),
        east = Mercator.normalizeLon(Mercator.xToLon(outline.maxX)),
    )
}

fun OfflineArea.contains(lat: Double, lon: Double): Boolean = when (this) {
    is OfflineArea.Circle -> Geodesy.distanceMeters(this.lat, this.lon, lat, lon) <= radiusMeters
    is OfflineArea.Outline -> toWorldOutline().contains(Mercator.lonToX(lon), Mercator.latToY(lat))
}

data class TileCount(val tiles: Long, val exact: Boolean = true) {
    operator fun plus(other: TileCount) = TileCount(tiles + other.tiles, exact && other.exact)

    companion object {
        val None = TileCount(0)
    }
}

// map tiles covered by an outline
class TileCoverage(private val outline: WorldOutline) {

    private val area: Double
    private val edge: Double

    init {
        var twiceArea = 0.0
        var steps = 0.0
        var j = outline.xs.lastIndex
        for (i in outline.xs.indices) {
            twiceArea += outline.xs[j] * outline.ys[i] - outline.xs[i] * outline.ys[j]
            steps += abs(outline.xs[i] - outline.xs[j]) + abs(outline.ys[i] - outline.ys[j])
            j = i
        }
        area = abs(twiceArea) / 2.0
        edge = steps / 2.0
    }

    fun rows(z: Int): IntRange {
        val n = 1 shl z
        val first = floor(outline.minY * n).toInt().coerceIn(0, n - 1)
        val last = (ceil(outline.maxY * n).toInt() - 1).coerceIn(first, n - 1)
        return first..last
    }

    fun spans(z: Int, y: Int): List<IntRange> {
        val n = 1 shl z
        val scale = n.toDouble()
        val top = y.toDouble()
        val bottom = top + 1.0
        val xs = outline.xs
        val ys = outline.ys

        val touched = ArrayList<Stretch>()
        val crossings = ArrayList<Crossing>()
        var j = xs.lastIndex
        for (i in xs.indices) {
            val ax = xs[j] * scale
            val ay = ys[j] * scale
            val bx = xs[i] * scale
            val by = ys[i] * scale
            j = i
            if (max(ay, by) < top || min(ay, by) > bottom) continue
            if (ay == by) {
                touched += Stretch(min(ax, bx), max(ax, bx))
                continue
            }
            val enter = ax + ((top - ay) / (by - ay)).coerceIn(0.0, 1.0) * (bx - ax)
            val leave = ax + ((bottom - ay) / (by - ay)).coerceIn(0.0, 1.0) * (bx - ax)
            if (enter != leave || floor(enter) != enter) touched += Stretch(min(enter, leave), max(enter, leave))
            if ((ay <= top) != (by <= top)) {
                crossings += Crossing(ax + (top - ay) / (by - ay) * (bx - ax), if (by > ay) 1 else -1)
            }
        }
        if (crossings.size > 1) {
            crossings.sortBy { it.x }
            var winding = 0
            var start = 0.0
            for (crossing in crossings) {
                val before = winding
                winding += crossing.direction
                if (before == 0 && winding != 0) start = crossing.x
                if (before != 0 && winding == 0) touched += Stretch(start, crossing.x)
            }
        }
        if (touched.isEmpty()) return emptyList()

        touched.sortBy { it.from }
        val spans = ArrayList<IntRange>()
        var first = touched[0].firstColumn
        var last = touched[0].lastColumn
        for (index in 1 until touched.size) {
            val next = touched[index]
            if (next.firstColumn <= last + 1) {
                last = max(last, next.lastColumn)
            } else {
                spans += first..last
                first = next.firstColumn
                last = next.lastColumn
            }
        }
        spans += first..last
        if (spans.last().last - spans.first().first + 1 >= n) return listOf(0 until n)
        return spans
    }

    fun contains(z: Int, x: Int, y: Int): Boolean {
        if (y !in rows(z)) return false
        val n = 1 shl z
        val columns = floor(outline.minX * n).toInt()..floor(outline.maxX * n).toInt()
        if (x !in columns && x - n !in columns && x + n !in columns) return false
        return spans(z, y).any { x in it || x - n in it || x + n in it }
    }

    fun count(z: Int): Long {
        var total = 0L
        for (y in rows(z)) for (span in spans(z, y)) total += span.last - span.first + 1
        return total
    }

    fun approximateCount(z: Int): Double {
        val n = (1 shl z).toDouble()
        return area * n * n + edge * n + 1.0
    }

    fun tileCount(z: Int): TileCount {
        val roughly = approximateCount(z)
        return if (roughly > COUNTED_UP_TO) TileCount(roughly.roundToLong(), exact = false) else TileCount(count(z))
    }

    private class Stretch(val from: Double, val to: Double) {
        val firstColumn: Int get() = floor(from).toInt()

        val lastColumn: Int
            get() {
                val column = floor(to).toInt()
                return if (to > from && column.toDouble() == to) column - 1 else column
            }
    }

    private class Crossing(val x: Double, val direction: Int)

    companion object {
        const val COUNTED_UP_TO = 400_000.0
    }
}

internal fun simplifyLine(xs: DoubleArray, ys: DoubleArray, tolerance: Double): IntArray {
    val size = xs.size
    if (size <= 2) return IntArray(size) { it }
    val keep = BooleanArray(size)
    keep[0] = true
    keep[size - 1] = true
    val pending = ArrayDeque<IntRange>()
    pending += 0..(size - 1)
    while (pending.isNotEmpty()) {
        val range = pending.removeLast()
        val a = range.first
        val b = range.last
        if (b - a < 2) continue
        val dx = xs[b] - xs[a]
        val dy = ys[b] - ys[a]
        val length = hypot(dx, dy)
        var farthest = -1
        var distance = tolerance
        for (i in a + 1 until b) {
            val d = if (length == 0.0) {
                hypot(xs[i] - xs[a], ys[i] - ys[a])
            } else {
                abs(dy * (xs[i] - xs[a]) - dx * (ys[i] - ys[a])) / length
            }
            if (d > distance) {
                distance = d
                farthest = i
            }
        }
        if (farthest >= 0) {
            keep[farthest] = true
            pending += a..farthest
            pending += farthest..b
        }
    }
    return (0 until size).filter { keep[it] }.toIntArray()
}
