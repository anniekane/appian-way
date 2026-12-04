package com.annie.appianway.sync

import com.annie.appianway.data.KeyValueStore
import com.annie.appianway.model.MapDocument
import com.annie.appianway.protocol.MapRole
import com.annie.appianway.protocol.UserInfo
import com.annie.appianway.protocol.UserRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class SyncMode {
    @SerialName("manual")
    Manual,

    @SerialName("auto")
    Auto,
}

@Serializable
data class Account(
    val address: String,
    val serverName: String,
    val user: UserInfo,
    val serverId: String = "",
)

// ties map on this device to map on the server
@Serializable
data class SyncLink(
    val mapId: String,
    val mode: SyncMode,
    val revision: Long = 0,
    val role: MapRole = MapRole.Owner,
    val owner: UserRef? = null,
    val sharedWith: Int = 0,
    val serverRevision: Long = 0,
    val dirty: Boolean = false,
) {
    val behind: Boolean get() = serverRevision > revision

    val unsent: Boolean get() = revision == 0L
}

@Serializable
internal data class StoredSync(
    val version: Int = 1,
    val account: Account? = null,
    val signedIn: Boolean = false,
    val links: List<SyncLink> = emptyList(),
    val syncNewMaps: Boolean? = null,
    val notices: List<String> = emptyList(),
    val signOutOwed: Boolean = false,
    val signOutForgets: Boolean = false,
)

internal class SyncStorage(private val store: KeyValueStore, scope: CoroutineScope, private val ioDispatcher: CoroutineDispatcher) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }
    private val writes = Channel<() -> Unit>(Channel.UNLIMITED)
    private val bases = HashMap<String, MapDocument?>()

    init {
        scope.launch(ioDispatcher) {
            for (write in writes) {
                try {
                    write()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // device full?
                }
            }
        }
    }

    fun load(): StoredSync = runCatching { store.read(STATE_KEY)?.let { json.decodeFromString(StoredSync.serializer(), it) } }.getOrNull() ?: StoredSync()

    fun save(state: StoredSync) {
        writes.trySend { store.write(STATE_KEY, json.encodeToString(StoredSync.serializer(), state)) }
    }

    //map this device and server last synced on
    suspend fun base(mapId: String): MapDocument? {
        if (mapId in bases) return bases[mapId]
        val loaded = withContext(ioDispatcher) {
            runCatching { store.read(baseKey(mapId))?.let { json.decodeFromString(MapDocument.serializer(), it) } }.getOrNull()
        }
        if (mapId !in bases) bases[mapId] = loaded
        return bases[mapId]
    }

    fun saveBase(mapId: String, document: MapDocument) {
        bases[mapId] = document
        writes.trySend { store.write(baseKey(mapId), json.encodeToString(MapDocument.serializer(), document)) }
    }

    fun cachedBase(mapId: String): MapDocument? = bases[mapId]

    fun deleteBase(mapId: String) {
        bases[mapId] = null
        writes.trySend { store.delete(baseKey(mapId)) }
    }

    private companion object {
        const val STATE_KEY = "sync"

        fun baseKey(mapId: String) = "syncbase_$mapId"
    }
}
