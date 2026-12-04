@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.annie.appianway.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSFileHandle
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.Foundation.closeFile
import platform.Foundation.fileHandleForReadingAtPath
import platform.UIKit.UIApplication
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UniformTypeIdentifiers.UTTypeData
import platform.UniformTypeIdentifiers.UTTypeText
import platform.UniformTypeIdentifiers.UTTypeXML
import platform.darwin.NSObject
import platform.posix.memcpy

@Composable
actual fun rememberTextFilePicker(maxBytes: Int, onPicked: (PickedFile) -> Unit): () -> Unit {
    val callback by rememberUpdatedState(onPicked)
    val limit by rememberUpdatedState(maxBytes)
    val presenter = remember { DocumentPickerPresenter(maxBytes = { limit }) { callback(it) } }
    return remember(presenter) { { presenter.present() } }
}

private class DocumentPickerPresenter(private val maxBytes: () -> Int, private val onPicked: (PickedFile) -> Unit) {

    private val delegate = object : NSObject(), UIDocumentPickerDelegateProtocol {
        override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
            val url = didPickDocumentsAtURLs.firstOrNull() as? NSURL ?: return
            onPicked(readPickedFile(url, maxBytes()))
        }
    }

    fun present() {
        val host = topViewController()
        if (host == null) {
            onPicked(PickedFile.Unreadable("", "The file browser could not be opened."))
            return
        }
        val picker = UIDocumentPickerViewController(
            forOpeningContentTypes = listOf(UTTypeXML, UTTypeText, UTTypeData),
            asCopy = true,
        )
        picker.delegate = delegate
        picker.allowsMultipleSelection = false
        host.presentViewController(picker, animated = true, completion = null)
    }
}

internal fun topViewController(): UIViewController? {
    val application = UIApplication.sharedApplication
    val window = application.keyWindow
        ?: application.windows.firstOrNull { (it as? UIWindow)?.keyWindow == true } as? UIWindow
        ?: application.windows.firstOrNull() as? UIWindow
    var controller = window?.rootViewController ?: return null
    while (true) controller = controller.presentedViewController ?: return controller
}

private fun readPickedFile(url: NSURL, maxBytes: Int): PickedFile {
    val name = url.lastPathComponent ?: "file"
    val path = url.path ?: return fileNotReadable(name, null)
    val handle = NSFileHandle.fileHandleForReadingAtPath(path) ?: return fileNotReadable(name, null)
    val data: NSData = try {
        memScoped {
            val error = alloc<ObjCObjectVar<NSError?>>()
            handle.readDataUpToLength((maxBytes + 1).toULong(), error.ptr)
                ?: return fileNotReadable(name, error.value?.localizedDescription)
        }
    } finally {
        handle.closeFile()
        NSFileManager.defaultManager.removeItemAtURL(url, error = null) //temp
    }
    val length = data.length.toInt()
    if (length > maxBytes) return PickedFile.TooLarge(name, maxBytes)
    val bytes = ByteArray(length)
    if (length > 0) bytes.usePinned { pinned -> memcpy(pinned.addressOf(0), data.bytes, data.length) }
    return PickedFile.Text(name, decodeTextFile(bytes))
}
