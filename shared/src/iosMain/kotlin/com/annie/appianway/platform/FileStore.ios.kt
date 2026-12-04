@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.annie.appianway.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSFileSystemFreeSize
import platform.Foundation.NSFileType
import platform.Foundation.NSFileTypeRegular
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.writeToFile
import platform.UIKit.UIApplication
import platform.posix.memcpy

internal class DirectoryFileStore(private val root: String) : FileStore {
    private val fileManager = NSFileManager.defaultManager
    private var rootReady = false

    private fun path(relative: String) = "$root/$relative"

    override fun read(path: String): ByteArray? {
        val data = NSData.dataWithContentsOfFile(path(path)) ?: return null
        val length = data.length.toInt()
        val bytes = ByteArray(length)
        if (length > 0) bytes.usePinned { pinned -> memcpy(pinned.addressOf(0), data.bytes, data.length) }
        return bytes
    }

    override fun size(path: String): Long? {
        val attributes = fileManager.attributesOfItemAtPath(path(path), error = null) ?: return null
        if (attributes[NSFileType] != NSFileTypeRegular) return null
        return (attributes[NSFileSize] as? NSNumber)?.longLongValue
    }

    override fun write(path: String, bytes: ByteArray) {
        prepareRoot()
        val target = path(path)
        val folder = target.substringBeforeLast('/')
        val data = if (bytes.isEmpty()) {
            NSData()
        } else {
            bytes.usePinned { pinned -> NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong()) }
        }
        for (attempt in 1..2) {
            if (!fileManager.createDirectoryAtPath(folder, withIntermediateDirectories = true, attributes = null, error = null)) {
                throw IllegalStateException("Cannot create $folder")
            }
            if (data.writeToFile(target, atomically = true)) return
            if (attempt == 2 || fileManager.fileExistsAtPath(folder)) throw IllegalStateException("Cannot write $target")
        }
    }

    override fun delete(path: String) {
        var current = path(path)
        fileManager.removeItemAtPath(current, error = null)
        while (true) {
            current = current.substringBeforeLast('/')
            if (current.length <= root.length) return
            val left = fileManager.contentsOfDirectoryAtPath(current, error = null) ?: return
            if (left.isNotEmpty()) return
            fileManager.removeItemAtPath(current, error = null)
        }
    }

    override fun deleteAll(directory: String) {
        fileManager.removeItemAtPath(path(directory), error = null)
    }

    override fun freeBytes(): Long? {
        val existing = if (fileManager.fileExistsAtPath(root)) root else root.substringBeforeLast('/')
        val attributes = fileManager.attributesOfFileSystemForPath(existing, error = null) ?: return null
        return (attributes[NSFileSystemFreeSize] as? NSNumber)?.longLongValue?.takeIf { it > 0L }
    }

    private fun prepareRoot() {
        if (rootReady) return
        if (fileManager.createDirectoryAtPath(root, withIntermediateDirectories = true, attributes = null, error = null)) {
            NSURL.fileURLWithPath(root).setResourceValue(NSNumber(bool = true), forKey = NSURLIsExcludedFromBackupKey, error = null)
            rootReady = true
        }
    }
}

@Composable
actual fun KeepScreenOn() {
    DisposableEffect(Unit) {
        val application = UIApplication.sharedApplication
        application.idleTimerDisabled = true
        onDispose { application.idleTimerDisabled = false }
    }
}
