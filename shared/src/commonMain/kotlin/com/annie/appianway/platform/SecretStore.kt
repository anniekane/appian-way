package com.annie.appianway.platform

//session token for apps
interface SecretStore {
    fun read(name: String): String?

    fun write(name: String, value: String)

    fun delete(name: String)
}

class InMemorySecretStore : SecretStore {
    private val values = HashMap<String, String>()
    override fun read(name: String): String? = values[name]
    override fun write(name: String, value: String) {
        values[name] = value
    }
    override fun delete(name: String) {
        values.remove(name)
    }
}
