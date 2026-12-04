package com.annie.appianway.platform

class InMemoryFileStore : FileStore {
    val files = LinkedHashMap<String, ByteArray>()

    var free: Long? = null

    var reads = 0

    override fun read(path: String): ByteArray? {
        reads++
        return files[path]
    }

    override fun size(path: String): Long? = files[path]?.size?.toLong()

    override fun write(path: String, bytes: ByteArray) {
        files[path] = bytes
    }

    override fun delete(path: String) {
        files.remove(path)
    }

    override fun deleteAll(directory: String) {
        if (directory.isEmpty()) files.clear() else files.keys.removeAll { it.startsWith("$directory/") }
    }

    override fun freeBytes(): Long? = free
}
