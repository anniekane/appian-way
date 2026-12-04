package com.annie.appianway.util

import kotlin.time.Clock
import kotlin.uuid.Uuid

private const val ID_ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789"

fun newId(): String {
    val random = Uuid.random().toByteArray()
    return buildString(random.size - 2) {
        for ((index, byte) in random.withIndex()) {
            if (index == UUID_VERSION_BYTE || index == UUID_VARIANT_BYTE) continue
            append(ID_ALPHABET[(byte.toInt() and 0xFF) % ID_ALPHABET.length])
        }
    }
}

private const val UUID_VERSION_BYTE = 6
private const val UUID_VARIANT_BYTE = 8

fun currentTimeMillis(): Long = Clock.System.now().toEpochMilliseconds()

fun relativeTime(thenMillis: Long, now: Long = currentTimeMillis()): String {
    val seconds = ((now - thenMillis) / 1000).coerceAtLeast(0)
    val minutes = seconds / 60
    val hours = minutes / 60
    val days = hours / 24
    return when {
        seconds < 45 -> "just now"
        minutes < 2 -> "a minute ago"
        minutes < 60 -> "$minutes minutes ago"
        hours < 2 -> "an hour ago"
        hours < 24 -> "$hours hours ago"
        days < 2 -> "yesterday"
        days < 7 -> "$days days ago"
        days < 14 -> "last week"
        days < 31 -> "${days / 7} weeks ago"
        days < 61 -> "last month"
        days < 365 -> "${days / 30} months ago"
        days < 730 -> "last year"
        else -> "${days / 365} years ago"
    }
}
