package com.annie.appianway.platform

import androidx.compose.runtime.Composable

// for whats too much for the key value store: offline map tiles, etc
interface FileStore {
    fun read(path: String): ByteArray?

    fun size(path: String): Long?

    fun write(path: String, bytes: ByteArray)

    fun delete(path: String)

    fun deleteAll(directory: String)

    fun freeBytes(): Long?
}

@Composable
expect fun KeepScreenOn()
