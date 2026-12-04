package com.annie.appianway.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import java.io.File
import java.io.IOException

internal class DirectoryFileStore(private val root: File) : FileStore {

    private fun file(path: String) = File(root, path)

    override fun read(path: String): ByteArray? = try {
        file(path).readBytes()
    } catch (_: IOException) {
        null 
    }

    override fun size(path: String): Long? = file(path).takeIf { it.isFile }?.length()

    override fun write(path: String, bytes: ByteArray) {
        val target = file(path)
        val folder = target.parentFile ?: root
        for (attempt in 1..2) {
            if (!folder.isDirectory && !folder.mkdirs() && !folder.isDirectory) throw IOException("Cannot create $folder")
            val unfinished = File(folder, target.name + UNFINISHED)
            try {
                unfinished.writeBytes(bytes)
                if (!unfinished.renameTo(target)) throw IOException("Cannot write $target")
                return
            } catch (e: IOException) {
                unfinished.delete()
                if (attempt == 2 || folder.isDirectory) throw e
            }
        }
    }

    override fun delete(path: String) {
        val target = file(path)
        target.delete()
        var folder = target.parentFile
        while (folder != null && folder != root && folder.delete()) folder = folder.parentFile
    }

    override fun deleteAll(directory: String) {
        file(directory).deleteRecursively()
    }

    override fun freeBytes(): Long? {
        var existing: File? = root
        while (existing != null && !existing.exists()) existing = existing.parentFile
        return existing?.usableSpace?.takeIf { it > 0L }
    }

    private companion object {
        const val UNFINISHED = ".part"
    }
}

@Composable
actual fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}
