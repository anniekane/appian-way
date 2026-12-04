package com.annie.appianway.data

// Persistent string storage
interface KeyValueStore {
    fun read(key: String): String?

    fun write(key: String, value: String)

    fun delete(key: String)

    fun keys(): List<String>
}

// volatile store
class InMemoryKeyValueStore : KeyValueStore {
    private val values = LinkedHashMap<String, String>()
    override fun read(key: String): String? = values[key]
    override fun write(key: String, value: String) {
        values[key] = value
    }
    override fun delete(key: String) {
        values.remove(key)
    }
    override fun keys(): List<String> = values.keys.toList()
}
