package com.annie.appianway.platform

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

@Composable
actual fun rememberTextFilePicker(maxBytes: Int, onPicked: (PickedFile) -> Unit): () -> Unit {
    val context = LocalContext.current.applicationContext
    val callback by rememberUpdatedState(onPicked)
    val limit by rememberUpdatedState(maxBytes)
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch { callback(withContext(Dispatchers.IO) { readPickedFile(context, uri, limit) }) }
        }
    }
    return remember(launcher) {
        {
            try {
                launcher.launch(arrayOf("*/*"))
            } catch (_: ActivityNotFoundException) {
                callback(PickedFile.Unreadable("", "This device has no app for browsing files."))
            }
        }
    }
}

private fun readPickedFile(context: Context, uri: Uri, maxBytes: Int): PickedFile {
    val name = displayName(context, uri)
    return try {
        val stream = context.contentResolver.openInputStream(uri) ?: return fileNotReadable(name, null)
        val bytes = stream.use { input ->
            val collected = ByteArrayOutputStream()
            val chunk = ByteArray(16 * 1024)
            while (collected.size() <= maxBytes) {
                val count = input.read(chunk)
                if (count < 0) break
                collected.write(chunk, 0, count)
            }
            collected.toByteArray()
        }
        if (bytes.size > maxBytes) PickedFile.TooLarge(name, maxBytes) else PickedFile.Text(name, decodeTextFile(bytes))
    } catch (e: Exception) {
        fileNotReadable(name, e.localizedMessage)
    }
}

internal fun displayName(context: Context, uri: Uri): String {
    val fromProvider = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()
    return fromProvider?.takeIf { it.isNotBlank() }
        ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        ?: "file"
}
