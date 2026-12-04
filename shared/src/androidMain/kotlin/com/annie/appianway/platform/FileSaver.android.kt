package com.annie.appianway.platform

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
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

@Composable
actual fun rememberTextFileSaver(onResult: (SavedFile) -> Unit): (suggestedName: String, text: String) -> Unit {
    val context = LocalContext.current.applicationContext
    val callback by rememberUpdatedState(onResult)
    val scope = rememberCoroutineScope()
    val pending = remember { arrayOfNulls<String>(1) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(JSON_MIME_TYPE)) { uri ->
        val text = pending[0]
        pending[0] = null
        when {
            uri == null -> Unit 
            text == null -> {
                runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
                callback(SavedFile.Failed("The file could not be saved this time. Please try again."))
            }
            else -> scope.launch { callback(withContext(Dispatchers.IO) { writeTextFile(context, uri, text) }) }
        }
    }
    return remember(launcher) {
        { suggestedName, text ->
            pending[0] = text
            try {
                launcher.launch(suggestedName)
            } catch (_: ActivityNotFoundException) {
                pending[0] = null
                callback(SavedFile.Failed("This device has no app for saving files."))
            }
        }
    }
}

private const val JSON_MIME_TYPE = "application/json"

private fun writeTextFile(context: Context, uri: Uri, text: String): SavedFile {
    return try {
        val stream = context.contentResolver.openOutputStream(uri, "wt")
            ?: return SavedFile.Failed("The file could not be written.")
        stream.use { it.write(text.encodeToByteArray()) }
        SavedFile.Saved(displayName(context, uri))
    } catch (e: Exception) {
        writingFailed(context, uri, e)
    }
}

private fun writingFailed(context: Context, uri: Uri, problem: Exception): SavedFile {
    runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
    val detail = problem.localizedMessage
    return SavedFile.Failed("The file could not be written" + if (detail.isNullOrBlank()) "." else ": $detail")
}
