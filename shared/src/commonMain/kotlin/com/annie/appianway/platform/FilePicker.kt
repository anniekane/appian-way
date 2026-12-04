package com.annie.appianway.platform

import androidx.compose.runtime.Composable

sealed interface PickedFile {
    val name: String

    class Text(override val name: String, val text: String) : PickedFile

    class Unreadable(override val name: String, val reason: String) : PickedFile

    class TooLarge(override val name: String, val limitBytes: Int) : PickedFile {
        val limit: String
            get() = if (limitBytes >= 1024 * 1024) "${limitBytes / (1024 * 1024)} MB" else "${limitBytes / 1024} KB"
    }
}

@Composable
expect fun rememberTextFilePicker(maxBytes: Int = MAX_PICKED_FILE_BYTES, onPicked: (PickedFile) -> Unit): () -> Unit

const val MAX_PICKED_FILE_BYTES = 512 * 1024

internal fun fileNotReadable(name: String, detail: String?) = PickedFile.Unreadable(
    name,
    "The file could not be opened" + if (detail.isNullOrBlank()) "." else ": $detail",
)

internal fun decodeTextFile(bytes: ByteArray): String {
    fun at(index: Int) = bytes[index].toInt() and 0xFF
    val size = bytes.size
    return when {
        size >= 3 && at(0) == 0xEF && at(1) == 0xBB && at(2) == 0xBF -> bytes.decodeToString(startIndex = 3)
        size >= 2 && at(0) == 0xFF && at(1) == 0xFE -> decodeUtf16(bytes, littleEndian = true)
        size >= 2 && at(0) == 0xFE && at(1) == 0xFF -> decodeUtf16(bytes, littleEndian = false)
        else -> bytes.decodeToString()
    }
}

private fun decodeUtf16(bytes: ByteArray, littleEndian: Boolean): String {
    val chars = CharArray((bytes.size - 2) / 2) { index ->
        val first = bytes[2 + 2 * index].toInt() and 0xFF
        val second = bytes[3 + 2 * index].toInt() and 0xFF
        (if (littleEndian) (second shl 8) or first else (first shl 8) or second).toChar()
    }
    return chars.concatToString()
}
