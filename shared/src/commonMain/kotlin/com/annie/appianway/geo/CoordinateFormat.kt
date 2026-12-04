package com.annie.appianway.geo

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToLong

// locale-independent number/coordinate formatting
object CoordinateFormat {

    /** `40.71280, -74.00600`*/
    fun decimal(lat: Double, lon: Double, decimals: Int = 5): String =
        "${lat.toFixed(decimals)}, ${lon.toFixed(decimals)}"

    /** `40°42'46.1"N 74°00'21.6"W` */
    fun dms(lat: Double, lon: Double): String =
        "${dmsPart(lat, if (lat < 0) 'S' else 'N')} ${dmsPart(lon, if (lon < 0) 'W' else 'E')}"

    private fun dmsPart(value: Double, hemisphere: Char): String {
        var tenths = (abs(value) * 36000.0).roundToLong()
        val degrees = tenths / 36000
        tenths -= degrees * 36000
        val minutes = tenths / 600
        tenths -= minutes * 600
        val seconds = tenths / 10
        val fraction = tenths % 10
        val d = degrees.toString().padStart(2, '0')
        return "$d°${minutes.toString().padStart(2, '0')}'${seconds.toString().padStart(2, '0')}.$fraction\"$hemisphere"
    }

    fun distance(meters: Double, imperial: Boolean): String =
        if (imperial) {
            val feet = meters / 0.3048
            if (feet < 5280.0) "${trimmed(feet)} ft" else "${trimmed(feet / 5280.0)} mi"
        } else {
            if (meters < 1000.0) "${trimmed(meters)} m" else "${trimmed(meters / 1000.0)} km"
        }

    private fun trimmed(value: Double): String {
        val rounded = value.roundToLong()
        return if (abs(value - rounded) < 1e-6) rounded.toString() else value.toFixed(1)
    }
}

// fixed point formatting e.g. `3.14159.toFixed(2) == "3.14"`
fun Double.toFixed(decimals: Int): String {
    require(decimals in 0..9) { "decimals must be within 0..9" }
    if (isNaN() || isInfinite()) return toString()
    var scale = 1L
    repeat(decimals) { scale *= 10 }
    val scaled = (abs(this) * scale).roundToLong()
    val whole = scaled / scale
    val fraction = scaled % scale
    val negative = this < 0 && scaled != 0L
    val sb = StringBuilder()
    if (negative) sb.append('-')
    sb.append(whole)
    if (decimals > 0) {
        sb.append('.')
        sb.append(fraction.toString().padStart(decimals, '0'))
    }
    return sb.toString()
}

fun niceFloor(value: Double): Double {
    if (value <= 0.0 || value.isNaN() || value.isInfinite()) return 0.0
    var magnitude = 1.0
    while (magnitude * 10.0 <= value) magnitude *= 10.0
    while (magnitude > value) magnitude /= 10.0
    val lead = floor(value / magnitude)
    return when {
        lead >= 5.0 -> 5.0
        lead >= 2.0 -> 2.0
        else -> 1.0
    } * magnitude
}
