package com.annie.appianway.sync

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.annie.appianway.data.KeyValueStore
import com.annie.appianway.data.MapListener
import com.annie.appianway.data.MapRepository
import com.annie.appianway.model.MapDocument
import com.annie.appianway.platform.NetworkOffLimitsException
import com.annie.appianway.platform.SecretStore
import com.annie.appianway.protocol.AccountRules
import com.annie.appianway.protocol.Api
import com.annie.appianway.protocol.ApiErrors
import com.annie.appianway.protocol.LoginRequest
import com.annie.appianway.protocol.MapEntry
import com.annie.appianway.protocol.MapEnvelope
import com.annie.appianway.protocol.MapList
import com.annie.appianway.protocol.MapRole
import com.annie.appianway.protocol.MapRules
import com.annie.appianway.protocol.RegisterRequest
import com.annie.appianway.protocol.ServerInfo
import com.annie.appianway.protocol.SessionResponse
import com.annie.appianway.protocol.SetupRequest
import com.annie.appianway.protocol.ShareSpec
import com.annie.appianway.protocol.UserRef
import com.annie.appianway.util.currentTimeMillis
import com.annie.appianway.util.newId
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

// need to know about device in order to sync
class SyncDevice(
    val clientName: String,
    val hostedAt: String? = null,
    val hasBaseMap: (id: String) -> Boolean = { true }, // if doesnt have same base map, another used
    val defaultBaseMapId: () -> String = { MapDocument.DEFAULT_BASE_MAP_ID },
)

enum class Connection { //between app and server
    SignedOut,

    Connecting,

    Online,

    Unreachable,

    Paused,

    SessionEnded,
}

//found at typed server address
sealed interface ServerLookup {
    class Found(
        val address: String,
        val info: ServerInfo,
        val unfamiliar: Boolean = false,
        val movedFrom: String? = null,
    ) : ServerLookup {
        val encrypted: Boolean get() = Transport.isEncrypted(address)
    }

    class NotFound(val reason: String, val unanswered: Boolean = false) : ServerLookup
}

// result of syncing a map
sealed interface SyncOutcome {
    data object UpToDate : SyncOutcome

    data class Done(val sent: Boolean, val received: Boolean) : SyncOutcome

    data class Failed(val reason: String) : SyncOutcome
}

// response from server
sealed interface Answer<out T> {
    class Ok<T>(val value: T) : Answer<T>
    class Failed(val reason: String) : Answer<Nothing>
}

// map change from the server
class Incoming(val mapId: String, val document: MapDocument, val rebase: (MapDocument) -> MapDocument)

// keep user's maps in sync with server
// device has changed the map == send to server
// server has changed the map == fetch that version
// both have == attempt to merge both (TODO: make more robust)
@Stable
class ServerSync(
    private val repository: MapRepository,
    store: KeyValueStore,
    private val secrets: SecretStore,
    createHttpClient: () -> HttpClient,
    private val scope: CoroutineScope,
    private val device: SyncDevice,
    private val networkAllowed: () -> Boolean = { true },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val clock: () -> Long = ::currentTimeMillis,
) : MapListener {

    private val storage = SyncStorage(store, scope, ioDispatcher)
    private val http: HttpClient by lazy(LazyThreadSafetyMode.NONE, createHttpClient)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    var account: Account? by mutableStateOf(null)
        private set

    var lastAccount: Account? by mutableStateOf(null)
        private set

    var connection: Connection by mutableStateOf(Connection.SignedOut)
        private set

    private val linksById = mutableStateMapOf<String, SyncLink>()

    val links: Map<String, SyncLink> get() = linksById

    var serverMaps: List<MapEntry> by mutableStateOf(emptyList())
        private set

    var serverMapsKnown: Boolean by mutableStateOf(false)
        private set

    val fetchable: List<MapEntry> get() = serverMaps.filter { it.id !in linksById }

    private val busyIds = mutableStateMapOf<String, Boolean>()

    fun isBusy(mapId: String): Boolean = busyIds[mapId] == true

    private val problemsById = mutableStateMapOf<String, String>()

    fun problemOf(mapId: String): String? = problemsById[mapId]

    val notices: List<String> get() = noticeList
    private val noticeList = mutableStateListOf<String>()

    fun acknowledge(notice: String) {
        if (noticeList.remove(notice)) persist()
    }

    var host: ServerInfo? by mutableStateOf(null)
        private set

    var hostKnown: Boolean by mutableStateOf(device.hostedAt == null)
        private set

    val tiedToHost: Boolean get() = device.hostedAt != null

    val offered: Boolean get() = !tiedToHost || host != null

    val hostAddress: String? get() = device.hostedAt

    private var syncNewMapsChoice: Boolean? by mutableStateOf(null)

    val syncNewMaps: Boolean get() = syncNewMapsChoice ?: tiedToHost

    fun updateSyncNewMaps(value: Boolean) {
        syncNewMapsChoice = value
        persist()
    }

    private val incomingChanges = MutableSharedFlow<Incoming>(extraBufferCapacity = 32)

    val incoming: SharedFlow<Incoming> = incomingChanges.asSharedFlow()

    private var api: ServerApi? = null
    private var token: String? = null

    // one sign in at a time
    private val atTheDoor = Mutex()

    private val safe = Mutex()

    private var unreadSession: Account? = null

    private var signOutOwed = false
    private var signOutForgets = false

    private var dormant: List<SyncLink> = emptyList()

    private val working = Mutex()
    private var runner: Job? = null

    private val backOnANetwork = Channel<Unit>(Channel.CONFLATED)
    private var inFront = false
    private var started = false

    private val waitingToSend = HashMap<String, Job>()

    private val sendFailures = HashMap<String, Int>()

    private val queuedContent = HashMap<String, MapDocument>()

    private val refusedContent = HashMap<String, MapDocument>()

    private var applying = false

    private class Forgotten(val link: SyncLink, val base: MapDocument?)

    private val forgotten = LinkedHashMap<String, Forgotten>()

    init {
        val stored = storage.load()
        noticeList += stored.notices
        lastAccount = stored.account
        syncNewMapsChoice = stored.syncNewMaps
        dormant = stored.links
        signOutOwed = stored.signOutOwed
        signOutForgets = stored.signOutForgets
        val remembered = stored.account
        if (remembered != null && stored.signedIn) {
            if (device.hostedAt == null) {
                unreadSession = remembered
                takeUpSession()
            } else if (remembered.address == device.hostedAt) {
                host = ServerInfo(name = remembered.serverName, version = "")
                hostKnown = true
                signedIn(remembered, token = null)
            }
        } else if (device.hostedAt == null) {
            runCatching { secrets.delete(TOKEN) }
        }
        repository.listener = this
    }

    private fun takeUpSession() {
        val who = unreadSession ?: return
        if (account != null) {
            unreadSession = null
            return
        }
        val kept = try {
            secrets.read(TOKEN)
        } catch (_: Exception) {
            return 
        }
        unreadSession = null
        val session = when {
            kept == null -> null
            '\n' in kept -> kept.substringAfter('\n').takeIf { kept.substringBefore('\n') == who.address }
            else -> kept
        }
        if (session != null && couldBeAToken(session)) {
            signedIn(who, session)
        } else {
            connection = Connection.SessionEnded
            persist()
        }
    }

    private suspend fun <T> inTheSafe(work: (SecretStore) -> T): T = safe.withLock { withContext(ioDispatcher) { work(secrets) } }

    fun start() {
        if (started) return
        started = true
        val hostedAt = device.hostedAt
        if (hostedAt != null && !hostKnown) scope.launch { lookForHost(hostedAt) }
        scope.launch { checkWhatIsUnsent() }
        reconsider()
    }

    private suspend fun lookForHost(address: String) {
        val probe = ServerApi(http, address) { null }
        val info = try {
            if (networkAllowed()) probe.info().takeIf { it.product == Api.PRODUCT } else null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null 
        }
        if (info != null) {
            host = info
            if (signOutOwed) {
                settleSignOut()
            } else {
                val session = try {
                    probe.me()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (session != null && account == null) entered(address, session)
            }
        }
        hostKnown = true
    }

    private suspend fun settleSignOut() {
        val address = device.hostedAt ?: return
        atTheDoor.withLock {
            if (!signOutOwed || account != null || !networkAllowed()) return
            try {
                ServerApi(http, address) { null }.signOut(forgetDevice = signOutForgets)
            } catch (e: CancellationException) {
                throw e
            } catch (refusal: ServerRefusal) {
                if (!refusal.signedOut) return
            } catch (_: Exception) {
                return
            }
            signOutOwed = false
            signOutForgets = false
            persist()
        }
    }

    suspend fun lookUp(typed: String): ServerLookup {
        if (!networkAllowed()) return ServerLookup.NotFound(OFFLINE_MODE)
        val (address, explicit) = ServerApi.normalizeAddress(typed)
            ?: return ServerLookup.NotFound("This is not the format of a server address.")
        val bare = address.substringAfter("://")
        val candidates = when {
            !explicit -> listOf(address, "http://$bare")
            address.startsWith("http://") -> listOf(address, "https://$bare")
            else -> listOf(address)
        }
        var reason = "No server answered at $bare. Check the address, and that this device is connected."
        var refused = false
        var answered = false
        for (candidate in candidates) {
            try {
                val info = ServerApi(http, candidate) { null }.info()
                if (info.product != Api.PRODUCT) return ServerLookup.NotFound(NOT_A_SERVER)
                if (info.api > Api.VERSION) return ServerLookup.NotFound("That server is newer than this app. Update the app to use it.")
                if (!Transport.isAllowed(candidate)) {
                    refused = true
                    continue
                }
                val before = lastAccount
                val unfamiliar = before != null && before.address == candidate && before.serverId.isNotEmpty() && info.id != before.serverId
                val movedFrom = before?.address?.takeIf { it != candidate && before.serverId.isNotEmpty() && info.id == before.serverId && dormant.isNotEmpty() }
                return ServerLookup.Found(candidate, info, unfamiliar, movedFrom)
            } catch (e: CancellationException) {
                throw e
            } catch (_: NetworkOffLimitsException) {
                return ServerLookup.NotFound(OFFLINE_MODE)
            } catch (_: ServerRefusal) {
                reason = NOT_A_SERVER
                answered = true
            } catch (_: ServerUnreachable) {
                // pass
            }
        }
        return ServerLookup.NotFound(if (refused) Transport.REFUSED else reason, unanswered = !refused && !answered)
    }

    suspend fun signIn(address: String, username: String, password: String, sameServerAsBefore: Boolean = false): String? =
        enter(address, sameServerAsBefore) { server ->
            server.signIn(LoginRequest(username, password, device.clientName, cookie = tiedToHost, device = knownAs(address, username)))
        }

    suspend fun setUp(address: String, setupCode: String, username: String, displayName: String, password: String): String? =
        enter(address) { it.setUp(SetupRequest(setupCode, username, displayName, password, device.clientName, cookie = tiedToHost)) }

    suspend fun register(address: String, username: String, displayName: String, password: String): String? =
        enter(address) { it.register(RegisterRequest(username, displayName, password, device.clientName, cookie = tiedToHost)) }

    private suspend fun enter(address: String, movedHere: Boolean = false, request: suspend (ServerApi) -> SessionResponse): String? =
        if (!networkAllowed()) OFFLINE_MODE else seenThrough { atTheDoor.withLock { entering(address, movedHere, request) } }

    private suspend fun entering(address: String, movedHere: Boolean, request: suspend (ServerApi) -> SessionResponse): String? {
        if (account != null) return "Someone is signed in on this device already. Sign out first."
        val session = try {
            request(ServerApi(http, address) { null })
        } catch (e: CancellationException) {
            throw e
        } catch (refusal: ServerRefusal) {
            return refusal.message
        } catch (_: ServerUnreachable) {
            return UNREACHABLE
        } catch (_: NetworkOffLimitsException) {
            return OFFLINE_MODE
        }
        if (!tiedToHost) {
            val newToken = session.token?.takeIf(::couldBeAToken) ?: return "The server did not start a session. Try again."
            try {
                inTheSafe { safe ->
                    safe.write(TOKEN, "$address\n$newToken")
                    session.device?.takeIf(::couldBeAToken)?.let { safe.write(DEVICE, listOf(address, session.user.username, it).joinToString("\n")) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // pass
            }
            token = newToken
        }
        entered(address, session, movedHere)
        return null
    }

    private suspend fun knownAs(address: String, username: String): String? {
        if (tiedToHost) return null 
        val kept = inTheSafe { runCatching { it.read(DEVICE) }.getOrNull() } ?: return null
        val (keptAddress, keptUsername, known) = kept.split('\n').takeIf { it.size == 3 } ?: return null
        return known.takeIf { keptAddress == address && keptUsername == AccountRules.normalizeUsername(username) }
    }

    private fun entered(address: String, session: SessionResponse, movedHere: Boolean = false) {
        val entering = Account(address, session.server.name, session.user, serverId = session.server.id)
        val before = lastAccount
        val sameServer = before != null && when {
            before.address == entering.address -> before.serverId.isEmpty() || entering.serverId.isEmpty() || before.serverId == entering.serverId
            else -> movedHere && before.serverId.isNotEmpty() && before.serverId == entering.serverId
        }
        val sameAsBefore = before != null && sameServer && before.user.id == entering.user.id
        if (!sameAsBefore) {
            dormant.forEach { storage.deleteBase(it.mapId) }
            dormant = emptyList()
        }
        if (tiedToHost) host = session.server
        signOutOwed = false
        signOutForgets = false
        signedIn(entering, token)
        persist()
        reconsider()
        scope.launch { checkWhatIsUnsent() }
    }

    private fun signedIn(who: Account, token: String?) {
        stopWork()
        unreadSession = null
        account = who
        lastAccount = who
        this.token = token
        api = ServerApi(http, who.address, who.serverId, clock) { token }
        linksById.clear()
        dormant.forEach { linksById[it.mapId] = it }
        dormant = emptyList()
        connection = Connection.Connecting
    }

    fun signOut(removeMaps: Boolean) {
        val who = account
        val session = token
        if (tiedToHost && who != null) {
            signOutOwed = true
            signOutForgets = removeMaps
        }
        left(Connection.SignedOut)
        val going = if (removeMaps) dormant else emptyList()
        if (removeMaps) {
            dormant = emptyList()
            lastAccount = null
            noticeList.clear()
            persist()
        }
        scope.launch {
            for (link in going) {
                storage.deleteBase(link.mapId)
                storing { repository.delete(link.mapId) }
            }
            if (tiedToHost) {
                withTimeoutOrNull(SIGN_OUT_TIMEOUT_MILLIS) { settleSignOut() }
                return@launch
            }
            val known = if (!removeMaps) {
                null
            } else {
                inTheSafe { safe ->
                    try {
                        runCatching { safe.read(DEVICE) }.getOrNull()
                    } finally {
                        runCatching { safe.delete(DEVICE) }
                    }
                }?.split('\n')?.takeIf { it.size == 3 && it[0] == who?.address }?.get(2)
            }
            if (who != null && networkAllowed()) {
                withTimeoutOrNull(SIGN_OUT_TIMEOUT_MILLIS) {
                    try {
                        ServerApi(http, who.address, who.serverId, clock) { session }.signOut(forgetDevice = removeMaps, device = known)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    private fun left(now: Connection) {
        stopWork()
        api = null
        token = null
        unreadSession = null
        scope.launch { inTheSafe { runCatching { it.delete(TOKEN) } } }
        dormant = linksById.values.toList()
        linksById.clear()
        busyIds.clear()
        problemsById.clear()
        serverMaps = emptyList()
        serverMapsKnown = false
        account = null
        connection = now
        persist()
    }

    private fun stopWork() {
        runner?.cancel()
        runner = null
        waitingToSend.values.forEach { it.cancel() }
        waitingToSend.clear()
        sendFailures.clear()
        queuedContent.clear()
        refusedContent.clear()
    }

    private fun forgetSending(mapId: String) {
        waitingToSend.remove(mapId)?.cancel()
        sendFailures.remove(mapId)
        queuedContent.remove(mapId)
        refusedContent.remove(mapId)
    }

    fun canEdit(mapId: String): Boolean {
        val link = linksById[mapId] ?: dormant.firstOrNull { it.mapId == mapId } ?: return true
        return link.role.canEdit
    }

    fun syncsAfterSignIn(mapId: String): Boolean = account == null && dormant.any { it.mapId == mapId }

    fun startSyncing(mapId: String, mode: SyncMode) {
        val who = account ?: return
        if (mapId in linksById) return
        val there = serverMaps.firstOrNull { it.id == mapId }
        linksById[mapId] = SyncLink(
            mapId = mapId,
            mode = mode,
            role = there?.role ?: MapRole.Owner,
            owner = there?.owner ?: who.user.ref,
            sharedWith = there?.shares?.size ?: 0,
            serverRevision = there?.revision ?: 0,
            dirty = true,
        )
        problemsById.remove(mapId)
        persist()
        if (networkAllowed()) scope.launch { syncMap(mapId) }
    }

    fun setMode(mapId: String, mode: SyncMode) {
        val link = linksById[mapId] ?: return
        if (link.mode == mode) return
        linksById[mapId] = link.copy(mode = mode)
        persist()
        if (mode == SyncMode.Auto && networkAllowed()) {
            scope.launch { syncMap(mapId) }
        } else if (sendFailures.remove(mapId) != null) {
            waitingToSend.remove(mapId)?.cancel()
        }
    }

    fun stopSyncing(mapId: String) {
        if (linksById.remove(mapId) == null) return
        forgetSending(mapId)
        storage.deleteBase(mapId)
        problemsById.remove(mapId)
        persist()
    }

    suspend fun syncNow(mapId: String): SyncOutcome {
        if (!networkAllowed()) return SyncOutcome.Failed(OFFLINE_MODE)
        if (api == null) return SyncOutcome.Failed("Sign in to your server first.")
        forgetSending(mapId)
        return seenThrough { syncMap(mapId, askServerFirst = true) }
    }

    suspend fun syncAll(): String? {
        if (!networkAllowed()) return OFFLINE_MODE
        if (api == null) return "Sign in to your server first."
        return seenThrough {
            val failure = refresh()
            if (failure == null) for (mapId in linksById.keys.toList()) syncMap(mapId)
            failure
        }
    }

    suspend fun fetch(entry: MapEntry, mode: SyncMode): String? {
        if (!networkAllowed()) return OFFLINE_MODE
        val server = api ?: return "Sign in to your server first."
        val mapId = entry.id
        if (!Api.MAP_ID.matches(mapId)) return "That is not a map this app can import."
        if (mapId in linksById) return null
        return seenThrough { fetching(server, mapId, mode) }
    }

    private suspend fun fetching(server: ServerApi, mapId: String, mode: SyncMode): String? {
        return working.withLock {
            busyIds[mapId] = true
            try {
                val envelope = server.map(mapId)
                still(server)
                val remote = read(envelope, mapId)
                val here = repository.open(mapId)
                if (here != null && !MapMerge.sameContent(here, remote)) keepAsDeviceCopy(here)
                val onDevice = here?.takeIf { MapMerge.sameContent(it, remote) }
                    ?: MapMerge.forDevice(remote, device.hasBaseMap, device.defaultBaseMapId())
                storing { repository.save(onDevice) }
                repository.awaitWrites()
                storage.saveBase(mapId, remote)
                linksById[mapId] = link(mapId, mode, envelope.entry)
                persist()
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                explain(e, server)
            } finally {
                busyIds.remove(mapId)
            }
        }
    }

    private suspend fun <T> seenThrough(work: suspend () -> T): T = scope.async { work() }.await()

    suspend fun share(mapId: String, shares: List<ShareSpec>): String? {
        return when (val answer = ask { it.share(mapId, shares) }) {
            is Answer.Failed -> answer.reason
            is Answer.Ok -> {
                noteEntry(answer.value, mapId)
                null
            }
        }
    }

    suspend fun <T> ask(request: suspend (ServerApi) -> T): Answer<T> {
        if (!networkAllowed()) return Answer.Failed(OFFLINE_MODE)
        val server = api ?: return Answer.Failed("Sign in to your server first.")
        return seenThrough {
            try {
                Answer.Ok(request(server))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Answer.Failed(explain(e, server))
            }
        }
    }

    suspend fun refreshAccount(): String? = when (val answer = ask { it.me() }) {
        is Answer.Failed -> answer.reason
        is Answer.Ok -> {
            val who = account
            if (who != null) {
                val updated = who.copy(serverName = answer.value.server.name, user = answer.value.user, serverId = who.serverId.ifEmpty { answer.value.server.id })
                account = updated
                lastAccount = updated
                if (tiedToHost) host = answer.value.server
                persist()
            }
            null
        }
    }

    fun appCameToFront() {
        inFront = true
        api?.forgetVouching()
        if (unreadSession != null) {
            takeUpSession()
            if (account != null) scope.launch { checkWhatIsUnsent() }
        }
        if (signOutOwed) scope.launch { settleSignOut() }
        reconsider()
    }

    fun appLeftFront() {
        inFront = false
        val unsent = waitingToSend.keys.toList()
        waitingToSend.values.forEach { it.cancel() }
        waitingToSend.clear()
        if (networkAllowed() && api != null) for (mapId in unsent) scope.launch { syncMap(mapId) }
        reconsider()
    }

    fun networkAccessChanged() {
        if (!networkAllowed()) {
            waitingToSend.values.forEach { it.cancel() }
            waitingToSend.clear()
            sendFailures.clear()
        } else if (signOutOwed) {
            scope.launch { settleSignOut() }
        }
        reconsider()
    }

    fun connectionRegained() {
        api?.forgetVouching()
        if (signOutOwed) scope.launch { settleSignOut() }
        backOnANetwork.trySend(Unit)
        for (mapId in waitingToSend.keys.filter { it in sendFailures }) {
            waitingToSend.remove(mapId)?.cancel()
            scope.launch { syncMap(mapId) }
        }
    }

    fun restoreLink(mapId: String) {
        val kept = forgotten.remove(mapId) ?: return
        if (account == null || mapId in linksById) return
        val link = kept.link
        if (kept.base != null) {
            storage.saveBase(mapId, kept.base)
            linksById[mapId] = link
            persist()
            scope.launch { noteLocalChange(mapId) }
        } else {
            linksById[mapId] = link.copy(dirty = true)
            persist()
            if (link.mode == SyncMode.Auto && link.role.canEdit) sendSoon(mapId)
        }
    }

    override fun onSaved(document: MapDocument, isNew: Boolean) {
        if (applying) return
        val mapId = document.id
        if (mapId in linksById) {
            scope.launch { noteLocalChange(mapId) }
        } else if (isNew && account != null && syncNewMaps) {
            startSyncing(mapId, SyncMode.Auto)
        }
    }

    override fun onDeleted(id: String) {
        if (applying) return
        val link = linksById.remove(id) ?: return
        forgotten.remove(id)
        forgotten[id] = Forgotten(link, storage.cachedBase(id))
        while (forgotten.size > MAX_FORGOTTEN) forgotten.remove(forgotten.keys.first())
        forgetSending(id)
        storage.deleteBase(id)
        problemsById.remove(id)
        persist()
    }

    private fun reconsider() {
        val server = api
        val watching = started && account != null && server != null && inFront && networkAllowed()
        if (watching) {
            if (runner?.isActive != true) runner = scope.launch { watch(server) }
        } else {
            runner?.cancel()
            runner = null
        }
        connection = when {
            account == null -> if (connection == Connection.SessionEnded) Connection.SessionEnded else Connection.SignedOut
            !networkAllowed() -> Connection.Paused
            connection == Connection.Online || connection == Connection.Unreachable -> connection
            else -> Connection.Connecting
        }
    }

    private suspend fun watch(server: ServerApi) {
        var failures = 0
        var hurried = 0
        while (true) {
            val began = clock()
            try {
                val list = working.withLock {
                    server.maps().also {
                        still(server)
                        applyList(it)
                    }
                }
                failures = 0
                backOnANetwork.tryReceive()
                connection = Connection.Online
                syncWhatIsDue()
                val changes = list.changes
                while (true) {
                    val asked = clock()
                    if (server.changes(changes, Api.MAX_CHANGES_WAIT_SECONDS) != changes) break
                    if (connection == Connection.Unreachable) connection = Connection.Online
                    unhurried(asked)
                }
                if (clock() - began >= WATCH_ROUND_MILLIS) hurried = 0 else if (++hurried > QUICK_ROUNDS) unhurried(began)
            } catch (e: CancellationException) {
                throw e
            } catch (_: SessionGone) {
                return
            } catch (_: NetworkOffLimitsException) {
                return 
            } catch (refusal: ServerRefusal) {
                if (ends(refusal)) {
                    sessionEnded(server)
                    return
                }
                connection = Connection.Unreachable
                failures = waitToTryAgain(failures)
            } catch (_: ServerUnreachable) {
                connection = Connection.Unreachable
                failures = waitToTryAgain(failures)
            }
        }
    }

    private suspend fun unhurried(since: Long) {
        val spent = clock() - since
        if (spent in 0 until WATCH_ROUND_MILLIS) delay(WATCH_ROUND_MILLIS - spent)
    }

    private fun still(server: ServerApi) {
        if (api !== server) throw SessionGone()
    }

    private class SessionGone : Exception()

    private suspend fun waitToTryAgain(failures: Int): Int {
        val told = withTimeoutOrNull(retryDelay(failures + 1)) { backOnANetwork.receive() }
        return if (told == null) failures + 1 else 0
    }

    private fun retryDelay(failures: Int): Long = (FIRST_RETRY_MILLIS shl (failures - 1).coerceIn(0, 4)).coerceAtMost(LONGEST_RETRY_MILLIS)

    private suspend fun refresh(): String? {
        val server = api ?: return "Sign in to your server first."
        return try {
            working.withLock {
                val list = server.maps()
                still(server)
                applyList(list)
            }
            connection = Connection.Online
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            explain(e, server)
        }
    }

    private fun applyList(list: MapList) {
        serverMaps = list.maps.filter { Api.MAP_ID.matches(it.id) }.distinctBy { it.id }.map(::tidied)
        serverMapsKnown = true
        val listed = serverMaps.associateBy { it.id }
        for (link in linksById.values.toList()) {
            val entry = listed[link.mapId]
            if (entry != null) {
                var updated = link.copy(role = entry.role, owner = entry.owner, sharedWith = entry.shares.size, serverRevision = entry.revision)
                if (entry.revision < link.revision) {
                    updated = updated.copy(revision = entry.revision)
                    if (updated.role.canEdit) {
                        storage.deleteBase(link.mapId)
                        updated = updated.copy(dirty = true)
                    }
                }
                if (updated != link) linksById[link.mapId] = updated
            } else if (!link.unsent) {
                detach(link.mapId)
            }
        }
        persist()
    }

    private fun detach(mapId: String) {
        val link = linksById.remove(mapId) ?: return
        forgetSending(mapId)
        storage.deleteBase(mapId)
        problemsById.remove(mapId)
        val name = repository.summaries.value.firstOrNull { it.id == mapId }?.name ?: return
        val what = if (link.role == MapRole.Owner) "was removed from the server" else "is no longer on the server, or is no longer shared with you"
        noticeList += "“$name” $what. The copy on this device stays, and is not synced any more."
    }

    private suspend fun syncWhatIsDue() {
        for (link in linksById.values.toList()) {
            if (link.mode != SyncMode.Auto || !(link.unsent || link.behind || link.dirty)) continue
            val refused = refusedContent[link.mapId]
            if (refused != null && !link.behind && repository.open(link.mapId)?.let { MapMerge.sameContent(it, refused) } == true) continue
            syncMap(link.mapId)
        }
    }

    private suspend fun checkWhatIsUnsent() {
        for (mapId in linksById.keys.toList()) noteLocalChange(mapId, sendIfChanged = false)
        if (runner?.isActive == true && connection == Connection.Online) syncWhatIsDue()
    }

    private suspend fun noteLocalChange(mapId: String, sendIfChanged: Boolean = true) {
        val base = storage.base(mapId)
        val here = repository.open(mapId) ?: return
        val link = linksById[mapId] ?: return
        val dirty = link.unsent || base == null || !MapMerge.sameContent(here, base)
        if (dirty != link.dirty) {
            linksById[mapId] = link.copy(dirty = dirty)
            persist()
        }
        if (dirty && sendIfChanged && link.mode == SyncMode.Auto && link.role.canEdit) {
            val queued = queuedContent[mapId]
            if (queued == null || !MapMerge.sameContent(queued, here)) {
                queuedContent[mapId] = here
                sendSoon(mapId)
            }
        }
    }

    private fun sendSoon(mapId: String) = syncAfter(mapId, SEND_AFTER_MILLIS)

    private fun syncAfter(mapId: String, millis: Long) {
        if (!networkAllowed() || api == null) return
        waitingToSend[mapId]?.cancel()
        waitingToSend[mapId] = scope.launch {
            delay(millis)
            waitingToSend.remove(mapId)
            syncMap(mapId)
        }
    }

    private fun retryLater(mapId: String) {
        if (!inFront || linksById[mapId]?.mode != SyncMode.Auto) return
        val failures = (sendFailures[mapId] ?: 0) + 1
        sendFailures[mapId] = failures
        if (failures > MAX_SEND_RETRIES) return
        syncAfter(mapId, (FIRST_RETRY_MILLIS shl (failures - 1).coerceIn(0, 6)).coerceAtMost(LONGEST_SEND_RETRY_MILLIS))
    }

    private fun mayPass(refusal: ServerRefusal): Boolean =
        refusal.status == 408 || refusal.status == 429 || refusal.status in 500..599 ||
            (refusal.code.startsWith("http_") && refusal.status in 200..299) || refusal.code == ServerRefusal.NOT_THE_SERVER

    private suspend fun syncMap(mapId: String, askServerFirst: Boolean = false): SyncOutcome = working.withLock {
        val server = api ?: return@withLock SyncOutcome.Failed("Sign in to your server first.")
        if (mapId !in linksById) return@withLock SyncOutcome.UpToDate
        busyIds[mapId] = true
        var sent = false
        var received = false
        var reached = false
        var lookFirst = askServerFirst
        try {
            for (round in 1..MAX_ROUNDS) {
                val link = linksById[mapId] ?: break
                val here = repository.open(mapId)
                if (here == null) {
                    linksById.remove(mapId)
                    storage.deleteBase(mapId)
                    persist()
                    break
                }
                val base = storage.base(mapId)
                val dirty = link.unsent || base == null || !MapMerge.sameContent(here, base)
                when {
                    (!link.unsent && (link.behind || lookFirst)) || (link.unsent && (link.behind || !link.role.canEdit)) -> {
                        lookFirst = false
                        val theirs = server.map(mapId)
                        still(server)
                        reached = true
                        val changed = when {
                            link.role.canEdit -> take(mapId, theirs, base)
                            link.unsent -> adopt(mapId, theirs)
                            else -> follow(mapId, theirs)
                        }
                        if (changed) received = true
                    }
                    dirty && link.role.canEdit -> {
                        val sending = MapMerge.forServer(here)
                        try {
                            val entry = server.push(mapId, link.revision, encode(sending))
                            still(server)
                            reached = true
                            agreed(mapId, entry, sending)
                            sent = true
                        } catch (refusal: ServerRefusal) {
                            still(server)
                            val current = refusal.current
                            when {
                                refusal.code == ApiErrors.CONFLICT && current != null && current.entry.id == mapId -> {
                                    reached = true
                                    if (take(mapId, current, base)) received = true
                                }
                                refusal.code == ApiErrors.FORBIDDEN && link.unsent -> {
                                    reached = true
                                    linksById[mapId] = link.copy(role = MapRole.Viewer)
                                }
                                else -> {
                                    if (!mayPass(refusal)) refusedContent[mapId] = here
                                    throw tooNewForServer(server, sending, refusal) ?: refusal
                                }
                            }
                        }
                    }
                    else -> {
                        if (dirty != link.dirty) linksById[mapId] = link.copy(dirty = dirty)
                        break
                    }
                }
            }
            problemsById.remove(mapId)
            sendFailures.remove(mapId)
            if (reached && api === server && connection == Connection.Unreachable) connection = Connection.Online
            persist()
            if (sent || received) SyncOutcome.Done(sent, received) else SyncOutcome.UpToDate
        } catch (e: CancellationException) {
            throw e
        } catch (refusal: ServerRefusal) {
            if (api !== server) return@withLock SyncOutcome.Failed(SIGNED_OUT_MEANWHILE)
            val reason = refused(mapId, refusal, server)
            if (mayPass(refusal)) retryLater(mapId)
            SyncOutcome.Failed(reason)
        } catch (e: Exception) {
            if (e is ServerUnreachable && api === server) {
                if (connection == Connection.Online) connection = Connection.Unreachable
                retryLater(mapId)
            }
            SyncOutcome.Failed(explain(e, server))
        } finally {
            busyIds.remove(mapId)
        }
    }

    private suspend fun tooNewForServer(server: ServerApi, sending: MapDocument, refusal: ServerRefusal): ServerRefusal? {
        if (refusal.code != ApiErrors.INVALID || sending.schemaVersion <= OLDEST_SCHEMA_VERSION) return null
        val takes = try {
            server.info().mapSchema
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        if (takes >= sending.schemaVersion) return null
        return ServerRefusal(refusal.status, refusal.code, SERVER_TOO_OLD)
    }

    private fun refused(mapId: String, refusal: ServerRefusal, server: ServerApi): String {
        val link = linksById[mapId]
        when {
            ends(refusal) -> sessionEnded(server)
            refusal.code == ApiErrors.NOT_FOUND -> detach(mapId)
            refusal.code == ApiErrors.ID_TAKEN -> {
                linksById.remove(mapId)
                forgetSending(mapId)
                storage.deleteBase(mapId)
                problemsById.remove(mapId)
                val said = "Another map on the server has the same id as this one."
                repository.summaries.value.firstOrNull { it.id == mapId }?.name?.let { name -> noticeList += "“$name” could not be put on the server. $said" }
                persist()
                return said
            }
            refusal.code == ApiErrors.FORBIDDEN && link != null -> linksById[mapId] = link.copy(role = MapRole.Viewer)
        }
        if (mapId in linksById) problemsById[mapId] = refusal.message.orEmpty()
        persist()
        return refusal.message.orEmpty()
    }

    private suspend fun take(mapId: String, envelope: MapEnvelope, base: MapDocument?): Boolean {
        val remote = read(envelope, mapId)
        repository.open(mapId)
        val here = repository.cached(mapId) ?: return false
        val merged = MapMerge.merge(base, here, remote)
        val changed = !MapMerge.sameContent(merged, here)
        if (changed) {
            storing { repository.save(merged) }
            incomingChanges.tryEmit(Incoming(mapId, merged) { earlier -> MapMerge.merge(base, earlier, remote) })
            repository.awaitWrites()
        }
        storage.saveBase(mapId, remote)
        val link = linksById[mapId] ?: return changed
        val now = repository.cached(mapId) ?: merged
        linksById[mapId] = link(mapId, link.mode, envelope.entry).copy(dirty = !MapMerge.sameContent(now, remote))
        return changed
    }

    private fun keepAsDeviceCopy(here: MapDocument) {
        storing { repository.save(here.copy(id = newId(), name = "${here.name} (device copy)")) }
    }

    private suspend fun adopt(mapId: String, envelope: MapEnvelope): Boolean {
        val remote = read(envelope, mapId)
        repository.open(mapId)
        val here = repository.cached(mapId) ?: return false
        val changed = !MapMerge.sameContent(here, remote)
        if (changed) {
            keepAsDeviceCopy(here)
            val adopted = MapMerge.merge(here, here, remote)
            storing { repository.save(adopted) }
            incomingChanges.tryEmit(Incoming(mapId, adopted) { earlier -> MapMerge.merge(earlier, earlier, remote) })
            repository.awaitWrites()
        }
        storage.saveBase(mapId, remote)
        val link = linksById[mapId] ?: return changed
        linksById[mapId] = link(mapId, link.mode, envelope.entry).copy(dirty = false)
        return changed
    }

    private suspend fun follow(mapId: String, envelope: MapEnvelope): Boolean {
        val remote = read(envelope, mapId)
        repository.open(mapId)
        val here = repository.cached(mapId) ?: return false
        val followed = MapMerge.merge(here, here, remote)
        val changed = !MapMerge.sameContent(followed, here)
        if (changed) {
            storing { repository.save(followed) }
            incomingChanges.tryEmit(Incoming(mapId, followed) { earlier -> MapMerge.merge(earlier, earlier, remote) })
            repository.awaitWrites()
        }
        storage.saveBase(mapId, remote)
        val link = linksById[mapId] ?: return changed
        linksById[mapId] = link(mapId, link.mode, envelope.entry).copy(dirty = false)
        return changed
    }

    private fun agreed(mapId: String, entry: MapEntry, sent: MapDocument) {
        storage.saveBase(mapId, sent)
        queuedContent.remove(mapId)
        refusedContent.remove(mapId)
        val link = linksById[mapId] ?: return
        val now = repository.cached(mapId)
        linksById[mapId] = link(mapId, link.mode, entry).copy(dirty = now != null && !MapMerge.sameContent(now, sent))
        noteEntry(entry, mapId)
    }

    private fun link(mapId: String, mode: SyncMode, entry: MapEntry) = SyncLink(
        mapId = mapId,
        mode = mode,
        revision = entry.revision,
        role = entry.role,
        owner = entry.owner,
        sharedWith = entry.shares.size,
        serverRevision = maxOf(entry.revision, linksById[mapId]?.serverRevision ?: 0),
    )

    private fun tidied(entry: MapEntry): MapEntry {
        fun short(ref: UserRef) = if (ref.username.length <= MAX_PERSON_LENGTH && ref.displayName.length <= MAX_PERSON_LENGTH) ref
        else ref.copy(username = ref.username.take(MAX_PERSON_LENGTH), displayName = ref.displayName.take(MAX_PERSON_LENGTH))
        return entry.copy(
            name = entry.name.take(MapRules.MAX_NAME_LENGTH),
            owner = short(entry.owner),
            updatedBy = entry.updatedBy?.let(::short),
            shares = entry.shares.take(MAX_SHARES_SHOWN).map { it.copy(user = short(it.user)) }.distinctBy { it.user.id },
        )
    }

    private fun noteEntry(told: MapEntry, mapId: String) {
        if (told.id != mapId || !Api.MAP_ID.matches(told.id)) return
        val entry = tidied(told)
        serverMaps = if (serverMaps.any { it.id == entry.id }) serverMaps.map { if (it.id == entry.id) entry else it } else serverMaps + entry
        val link = linksById[entry.id] ?: return
        val updated = link.copy(role = entry.role, owner = entry.owner, sharedWith = entry.shares.size)
        if (updated != link) {
            linksById[entry.id] = updated
            persist()
        }
    }

    private fun read(envelope: MapEnvelope, mapId: String): MapDocument {
        val document = decode(envelope.document)
            ?: throw ServerRefusal(0, UNREADABLE, "The server's copy of this map cannot be read by this version of the app.")
        if (document.schemaVersion > SCHEMA_VERSION) {
            throw ServerRefusal(0, UNREADABLE, "This map was last changed by a newer version of Appian Way. Update the app to sync it.")
        }
        return MapMerge.forServer(MapTidy.incoming(document.copy(id = mapId)))
    }

    private fun encode(document: MapDocument): JsonElement = json.encodeToJsonElement(MapDocument.serializer(), document)

    private fun decode(document: JsonElement): MapDocument? = try {
        json.decodeFromJsonElement(MapDocument.serializer(), document)
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private inline fun storing(store: () -> Unit) {
        applying = true
        try {
            store()
        } finally {
            applying = false
        }
    }

//-----------troubleshooting--------------

    private fun sessionEnded(server: ServerApi?) {
        if (account == null || (server != null && server !== api)) return
        left(Connection.SessionEnded)
    }

    private fun ends(refusal: ServerRefusal): Boolean = refusal.signedOut || refusal.code == ServerRefusal.INSECURE

    private fun explain(failure: Exception, server: ServerApi?): String = when (failure) {
        is SessionGone -> SIGNED_OUT_MEANWHILE
        is ServerRefusal -> {
            if (ends(failure)) sessionEnded(server)
            failure.message.orEmpty()
        }
        is NetworkOffLimitsException -> OFFLINE_MODE
        is ServerUnreachable -> UNREACHABLE
        else -> failure.message ?: "Something went wrong."
    }

    private fun persist() {
        storage.save(
            StoredSync(
                account = account ?: lastAccount,
                signedIn = account != null || unreadSession != null,
                links = if (account != null) linksById.values.toList() else dormant,
                syncNewMaps = syncNewMapsChoice,
                notices = noticeList.toList(),
                signOutOwed = signOutOwed,
                signOutForgets = signOutForgets,
            ),
        )
    }

    companion object {
        const val SEND_AFTER_MILLIS = 1_500L

        const val OFFLINE_MODE = "Offline mode is on, so nothing is synced. Switch off in Settings."
        const val UNREACHABLE = "The server could not be reached. Check the connection, then try again."
        private const val NOT_A_SERVER = "Something answers at that address, but it is not an Appian Way server."
        private const val SIGNED_OUT_MEANWHILE = "This device was signed out."

        private const val TOKEN = "server_session"
        private const val DEVICE = "server_device"
        private const val UNREADABLE = "unreadable"
        private const val SCHEMA_VERSION = MapRules.SCHEMA_VERSION
        private const val OLDEST_SCHEMA_VERSION = 1
        const val SERVER_TOO_OLD = "This map has lines, server too old for that. Update the server, then sync again."
        private const val MAX_ROUNDS = 6
        private const val MAX_FORGOTTEN = 5
        private const val FIRST_RETRY_MILLIS = 5_000L
        private const val LONGEST_RETRY_MILLIS = 60_000L
        private const val LONGEST_SEND_RETRY_MILLIS = 5 * 60_000L

        private const val MAX_SEND_RETRIES = 10
        private const val SIGN_OUT_TIMEOUT_MILLIS = 5_000L
        private const val MAX_SHARES_SHOWN = 1_000

        private const val WATCH_ROUND_MILLIS = 1_000L
        private const val QUICK_ROUNDS = 5

        private fun couldBeAToken(value: String): Boolean = value.length in 1..512 && value.all { it in '!'..'~' }
    }
}
