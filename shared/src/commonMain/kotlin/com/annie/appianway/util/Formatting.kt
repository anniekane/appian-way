package com.annie.appianway.util

import com.annie.appianway.geo.toFixed
import kotlin.math.roundToLong

//big number with commas
fun formatCount(value: Long): String {
    val digits = kotlin.math.abs(value).toString()
    val grouped = StringBuilder(digits.length + digits.length / 3 + 1)
    for ((index, digit) in digits.withIndex()) {
        if (index > 0 && (digits.length - index) % 3 == 0) grouped.append(',')
        grouped.append(digit)
    }
    return if (value < 0) "-$grouped" else grouped.toString()
}

//amount of storage plus best unit to show it
fun formatBytes(bytes: Long): String {
    val kilobytes = bytes / 1024.0
    val megabytes = kilobytes / 1024.0
    val gigabytes = megabytes / 1024.0
    return when {
        bytes <= 0L -> "0 KB"
        megabytes < 1.0 -> "${kilobytes.roundToLong().coerceAtLeast(1)} KB"
        megabytes < 10.0 -> "${megabytes.toFixed(1)} MB"
        gigabytes < 1.0 -> "${megabytes.roundToLong()} MB"
        gigabytes < 100.0 -> "${gigabytes.toFixed(1)} GB"
        else -> "${formatCount(gigabytes.roundToLong())} GB"
    }
}

//distance with best unit to support it
fun formatDistance(meters: Double, imperial: Boolean): String {
    if (imperial) {
        val feet = meters / 0.3048
        val miles = feet / 5280.0
        return when {
            miles < 0.5 -> "${formatCount(feet.roundToLong())} ft"
            miles < 100.0 -> "${miles.toFixed(1)} mi"
            else -> "${formatCount(miles.roundToLong())} mi"
        }
    }
    val kilometers = meters / 1000.0
    return when {
        kilometers < 1.0 -> "${meters.roundToLong()} m"
        kilometers < 100.0 -> "${kilometers.toFixed(1)} km"
        else -> "${formatCount(kilometers.roundToLong())} km"
    }
}
