@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.annie.appianway.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSFileManager
import platform.Foundation.NSString
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUUID
import platform.Foundation.create
import platform.Foundation.writeToFile
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.darwin.NSObject

@Composable
actual fun rememberTextFileSaver(onResult: (SavedFile) -> Unit): (suggestedName: String, text: String) -> Unit {
    val callback by rememberUpdatedState(onResult)
    val presenter = remember { DocumentExportPresenter { callback(it) } }
    return remember(presenter) { { suggestedName, text -> presenter.present(suggestedName, text) } }
}

private class DocumentExportPresenter(private val onResult: (SavedFile) -> Unit) {

    private var temporaryFolder: String? = null
    private var offeredName = ""

    private val delegate = object : NSObject(), UIDocumentPickerDelegateProtocol {
        override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
            cleanUp()
            val saved = didPickDocumentsAtURLs.firstOrNull() as? NSURL
            onResult(SavedFile.Saved(saved?.lastPathComponent ?: offeredName))
        }

        override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
            cleanUp()
        }
    }

    fun present(suggestedName: String, text: String) {
        val host = topViewController()
        if (host == null) {
            onResult(SavedFile.Failed("The file browser could not be opened."))
            return
        }
        cleanUp() 

        val folder = NSTemporaryDirectory() + "export-" + NSUUID().UUIDString
        val path = "$folder/$suggestedName"
        val written = NSFileManager.defaultManager
            .createDirectoryAtPath(folder, withIntermediateDirectories = true, attributes = null, error = null) &&
            NSString.create(string = text).writeToFile(path, atomically = true, encoding = NSUTF8StringEncoding, error = null)
        if (!written) {
            NSFileManager.defaultManager.removeItemAtPath(folder, error = null)
            onResult(SavedFile.Failed("The file could not be written."))
            return
        }
        temporaryFolder = folder
        offeredName = suggestedName
        val picker = UIDocumentPickerViewController(forExportingURLs = listOf(NSURL.fileURLWithPath(path)), asCopy = true)
        picker.delegate = delegate
        host.presentViewController(picker, animated = true, completion = null)
    }

    private fun cleanUp() {
        temporaryFolder?.let { NSFileManager.defaultManager.removeItemAtPath(it, error = null) }
        temporaryFolder = null
    }
}
