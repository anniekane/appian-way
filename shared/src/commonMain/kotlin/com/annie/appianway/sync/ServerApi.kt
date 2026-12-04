package com.annie.appianway.sync

import com.annie.appianway.platform.NetworkOffLimitsException
import com.annie.appianway.protocol.AdminMapEntry
import com.annie.appianway.protocol.AdminMapList
import com.annie.appianway.protocol.Api
import com.annie.appianway.protocol.ApiErrors
import com.annie.appianway.protocol.ChangePasswordRequest
import com.annie.appianway.protocol.ChangesResponse
import com.annie.appianway.protocol.CreateUserRequest
import com.annie.appianway.protocol.EndSessionsRequest
import com.annie.appianway.protocol.ErrorResponse
import com.annie.appianway.protocol.LoginRequest
import com.annie.appianway.protocol.LogoutRequest
import com.annie.appianway.protocol.MapEntry
import com.annie.appianway.protocol.MapEnvelope
import com.annie.appianway.protocol.MapList
import com.annie.appianway.protocol.ProtocolJson
import com.annie.appianway.protocol.PushRequest
import com.annie.appianway.protocol.RegisterRequest
import com.annie.appianway.protocol.ServerInfo
import com.annie.appianway.protocol.ServerSettingsRequest
import com.annie.appianway.protocol.SessionInfo
import com.annie.appianway.protocol.SessionList
import com.annie.appianway.protocol.SessionResponse
import com.annie.appianway.protocol.SetupRequest
import com.annie.appianway.protocol.ShareSpec
import com.annie.appianway.protocol.SharesRequest
import com.annie.appianway.protocol.UpdateProfileRequest
import com.annie.appianway.protocol.UpdateUserRequest
import com.annie.appianway.protocol.UserInfo
import com.annie.appianway.protocol.UserList
import com.annie.appianway.util.currentTimeMillis
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentLength
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.io.readByteArray
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.serializer

class ServerRefusal(val status: Int, val code: String, message: String, val current: MapEnvelope? = null) : Exception(message) {
    val signedOut: Boolean get() = status == 401 && code == ApiErrors.UNAUTHORIZED

    companion object {
        const val INSECURE = "insecure"
        const val NOT_THE_SERVER = "not_the_server"
    }
}

class ServerUnreachable(cause: Throwable? = null) : Exception("The server could not be reached.", cause)

class ServerApi(
    private val http: HttpClient,
    val address: String,
    private val expectedId: String? = null,
    private val clock: () -> Long = ::currentTimeMillis,
    private val token: () -> String?,
) {
    private var vouchedAt = Long.MIN_VALUE

    fun forgetVouching() {
        vouchedAt = Long.MIN_VALUE
    }

    private suspend fun vouchFor() {
        val expected = expectedId?.takeIf { it.isNotEmpty() } ?: return
        if (Transport.isEncrypted(address) || token() == null) return
        if (clock() - vouchedAt in 0..VOUCHED_FOR_MILLIS) return
        val there = info()
        if (there.product != Api.PRODUCT || there.id != expected) {
            throw ServerRefusal(
                0, ServerRefusal.NOT_THE_SERVER,
                "What answered at the server address just now is not the correct server.",
            )
        }
        vouchedAt = clock()
    }

    suspend fun info(): ServerInfo = call<ServerInfo>(HttpMethod.Get, Api.SERVER, anyTransport = true, maxBytes = MAX_SMALL_ANSWER_BYTES).tidied()

    suspend fun signIn(request: LoginRequest): SessionResponse = send<LoginRequest, SessionResponse>(HttpMethod.Post, Api.LOGIN, request, maxBytes = MAX_SMALL_ANSWER_BYTES).tidied()

    suspend fun setUp(request: SetupRequest): SessionResponse = send<SetupRequest, SessionResponse>(HttpMethod.Post, Api.SETUP, request, maxBytes = MAX_SMALL_ANSWER_BYTES).tidied()

    suspend fun register(request: RegisterRequest): SessionResponse =
        send<RegisterRequest, SessionResponse>(HttpMethod.Post, Api.REGISTER, request, maxBytes = MAX_SMALL_ANSWER_BYTES).tidied()

    suspend fun signOut(forgetDevice: Boolean = false, device: String? = null) {
        send<LogoutRequest, ServerInfo>(HttpMethod.Post, Api.LOGOUT, LogoutRequest(forgetDevice, device))
    }

    suspend fun me(): SessionResponse = call<SessionResponse>(HttpMethod.Get, Api.ME, maxBytes = MAX_SMALL_ANSWER_BYTES).tidied()

    suspend fun rename(displayName: String): SessionResponse =
        send<UpdateProfileRequest, SessionResponse>(HttpMethod.Patch, Api.ME, UpdateProfileRequest(displayName), maxBytes = MAX_SMALL_ANSWER_BYTES).tidied()

    suspend fun changePassword(current: String, new: String) {
        send<ChangePasswordRequest, SessionResponse>(HttpMethod.Post, Api.MY_PASSWORD, ChangePasswordRequest(current, new), maxBytes = MAX_SMALL_ANSWER_BYTES)
    }

    suspend fun sessions(): List<SessionInfo> = call<SessionList>(HttpMethod.Get, Api.SESSIONS).tidied()

    suspend fun endSessions(password: String, sessionId: String? = null): List<SessionInfo> =
        send<EndSessionsRequest, SessionList>(HttpMethod.Post, Api.SESSIONS_END, EndSessionsRequest(password, sessionId)).tidied()

    suspend fun users(): List<UserInfo> = call<UserList>(HttpMethod.Get, Api.USERS, maxBytes = MAX_LIST_BYTES).tidied()

    suspend fun createUser(request: CreateUserRequest): UserInfo = send<CreateUserRequest, UserInfo>(HttpMethod.Post, Api.USERS, request).tidied()

    suspend fun updateUser(userId: String, change: UpdateUserRequest): UserInfo = send<UpdateUserRequest, UserInfo>(HttpMethod.Patch, Api.user(userId), change).tidied()

    suspend fun removeUser(userId: String): List<UserInfo> = call<UserList>(HttpMethod.Delete, Api.user(userId), maxBytes = MAX_LIST_BYTES).tidied()

    suspend fun endSessionsOf(userId: String): UserInfo = call<UserInfo>(HttpMethod.Delete, Api.userSessions(userId)).tidied()

    suspend fun updateServer(change: ServerSettingsRequest): ServerInfo = send<ServerSettingsRequest, ServerInfo>(HttpMethod.Patch, Api.SERVER, change).tidied()

    suspend fun maps(): MapList = call(HttpMethod.Get, Api.MAPS, maxBytes = MAX_LIST_BYTES)

    suspend fun map(mapId: String): MapEnvelope =
        call<MapEnvelope>(HttpMethod.Get, Api.map(mapId), timeoutMillis = MAP_TIMEOUT_MILLIS, maxBytes = MAX_MAP_ANSWER_BYTES).also { about(it.entry, mapId) }

    suspend fun push(mapId: String, baseRevision: Long, document: JsonElement): MapEntry =
        send<PushRequest, MapEntry>(HttpMethod.Put, Api.map(mapId), PushRequest(baseRevision, document), timeoutMillis = MAP_TIMEOUT_MILLIS, maxBytes = MAX_MAP_ANSWER_BYTES)
            .also { about(it, mapId) }

    suspend fun share(mapId: String, shares: List<ShareSpec>): MapEntry =
        send<SharesRequest, MapEntry>(HttpMethod.Put, Api.shares(mapId), SharesRequest(shares)).also { about(it, mapId) }

    private fun about(entry: MapEntry, mapId: String) {
        if (entry.id != mapId) throw ServerRefusal(0, "another_map", "The server answered about another map; not the one it was asked about.")
    }

    suspend fun allMaps(): List<AdminMapEntry> = call<AdminMapList>(HttpMethod.Get, Api.ADMIN_MAPS, maxBytes = MAX_LIST_BYTES).maps

    suspend fun removeMap(mapId: String): List<AdminMapEntry> = call<AdminMapList>(HttpMethod.Delete, Api.map(mapId), maxBytes = MAX_LIST_BYTES).maps

    suspend fun changes(since: String?, waitSeconds: Int): String {
        val query = buildString {
            append("?wait=").append(waitSeconds)
            if (since != null) append("&since=").append(since.encodeURLParameter())
        }
        return call<ChangesResponse>(HttpMethod.Get, Api.CHANGES + query, timeoutMillis = (waitSeconds + CHANGES_SLACK_SECONDS) * 1000L).token
    }

    private suspend inline fun <reified B, reified T> send(
        method: HttpMethod,
        path: String,
        body: B,
        timeoutMillis: Long? = null,
        maxBytes: Int = MAX_ANSWER_BYTES,
    ): T = call(method, path, ProtocolJson.encodeToString(serializer<B>(), body), timeoutMillis, maxBytes = maxBytes)

    private suspend inline fun <reified T> call(
        method: HttpMethod,
        path: String,
        body: String? = null,
        timeoutMillis: Long? = null,
        anyTransport: Boolean = false,
        maxBytes: Int = MAX_ANSWER_BYTES,
    ): T {
        if (!anyTransport) {
            if (!Transport.isAllowed(address)) throw ServerRefusal(0, ServerRefusal.INSECURE, Transport.REFUSED)
            vouchFor()
        }
        val (status, text) = exchange(method, path, body, timeoutMillis, maxBytes, withToken = !anyTransport)
        if (status in 200..299) {
            if (!anyTransport && vouchedAt != Long.MIN_VALUE) vouchedAt = clock()
            return try {
                ProtocolJson.decodeFromString(serializer<T>(), text)
            } catch (_: SerializationException) {
                throw notAppianWay(status)
            } catch (_: IllegalArgumentException) {
                throw notAppianWay(status)
            }
        }
        val error = try {
            ProtocolJson.decodeFromString(ErrorResponse.serializer(), text)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
        throw if (error != null) ServerRefusal(status, error.error.take(MAX_CODE_LENGTH), error.message.take(MAX_REASON_LENGTH), error.current) else notAppianWay(status)
    }

    private fun notAppianWay(status: Int) = ServerRefusal(
        status,
        "http_$status",
        if (status in 200..299) "What answered at this address is not an Appian Way server." else "The server answered with an error ($status).",
    )

    private suspend fun exchange(method: HttpMethod, path: String, body: String?, timeoutMillis: Long?, maxBytes: Int, withToken: Boolean): Pair<Int, String> = try {
        val request = http.prepareRequest("$address/${Api.BASE}/$path") {
            this.method = method
            header(Api.CLIENT_HEADER, "1")
            if (withToken) token()?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            if (body != null) {
                contentType(ContentType.Application.Json)
                setBody(body)
            }
            if (timeoutMillis != null) {
                timeout {
                    requestTimeoutMillis = timeoutMillis
                    socketTimeoutMillis = timeoutMillis
                }
            }
        }
        request.execute { response -> response.status.value to read(response, maxBytes) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: NetworkOffLimitsException) {
        throw e
    } catch (e: ServerRefusal) {
        throw e
    } catch (e: Throwable) {
        vouchedAt = Long.MIN_VALUE
        throw ServerUnreachable(e)
    }

    private suspend fun read(response: HttpResponse, maxBytes: Int): String {
        val announced = response.contentLength()
        if (announced != null && announced > maxBytes) throw tooLong(response)
        val bytes = response.bodyAsChannel().readBuffer(maxBytes + 1L).readByteArray()
        if (bytes.size > maxBytes) throw tooLong(response)
        return bytes.decodeToString()
    }

    private fun tooLong(response: HttpResponse) =
        ServerRefusal(response.status.value, TOO_LONG, "The server answer is longer than this app allows.")

    companion object {
        private const val MAP_TIMEOUT_MILLIS = 90_000L
        private const val CHANGES_SLACK_SECONDS = 15
        private const val MAX_SMALL_ANSWER_BYTES = 64 * 1024
        private const val MAX_ANSWER_BYTES = 1024 * 1024
        private const val MAX_LIST_BYTES = 16 * 1024 * 1024
        private const val MAX_MAP_ANSWER_BYTES = Api.MAX_MAP_BYTES + 1024 * 1024
        private const val TOO_LONG = "answer_too_long"
        private const val MAX_CODE_LENGTH = 64
        private const val MAX_REASON_LENGTH = 500
        private const val VOUCHED_FOR_MILLIS = 60_000L

        fun normalizeAddress(typed: String): Pair<String, Boolean>? {
            val text = typed.trim()
            if (text.isEmpty() || text.any { it.isWhitespace() }) return null
            val explicit = text.startsWith("http://", ignoreCase = true) || text.startsWith("https://", ignoreCase = true)
            if (!explicit && "://" in text) return null
            val scheme = if (explicit) text.substringBefore("://").lowercase() else "https"
            var rest = (if (explicit) text.substringAfter("://") else text).trimEnd('/')
            for (suffix in listOf("/${Api.BASE}", "/api")) if (rest.endsWith(suffix)) rest = rest.removeSuffix(suffix)
            rest = rest.trimEnd('/')
            val typedHost = rest.substringBefore('/')
            if (!HOST.matches(typedHost)) return null
            val port = if (!typedHost.endsWith("]")) typedHost.substringAfterLast(':', "").takeIf { it.isNotEmpty() && it.all(Char::isDigit) && ':' in typedHost } else null
            val name = (if (port != null) typedHost.removeSuffix(":$port") else typedHost).trimEnd('.')
            if (name.isEmpty()) return null
            val host = if (port != null) "$name:$port" else name
            return "$scheme://${host.lowercase()}${rest.removePrefix(typedHost)}" to explicit
        }

        private val HOST = Regex("""(\[[0-9A-Fa-f:.]+\]|[A-Za-z0-9._-]+)(:\d{1,5})?""")
    }
}

internal const val MAX_PERSON_LENGTH = 100
private const val MAX_SERVER_NAME_LENGTH = 200
private const val MAX_DETAIL_LENGTH = 64
private const val MAX_DEVICES_LISTED = 200

internal fun ServerInfo.tidied(): ServerInfo =
    if (name.length <= MAX_SERVER_NAME_LENGTH && version.length <= MAX_DETAIL_LENGTH && id.length <= MAX_DETAIL_LENGTH && product.length <= MAX_DETAIL_LENGTH) this
    else copy(name = name.take(MAX_SERVER_NAME_LENGTH), version = version.take(MAX_DETAIL_LENGTH), id = id.take(MAX_DETAIL_LENGTH), product = product.take(MAX_DETAIL_LENGTH))

internal fun UserInfo.tidied(): UserInfo =
    if (id.length <= MAX_DETAIL_LENGTH && username.length <= MAX_PERSON_LENGTH && displayName.length <= MAX_PERSON_LENGTH) this
    else copy(id = id.take(MAX_DETAIL_LENGTH), username = username.take(MAX_PERSON_LENGTH), displayName = displayName.take(MAX_PERSON_LENGTH))

internal fun SessionResponse.tidied(): SessionResponse = copy(user = user.tidied(), server = server.tidied())

private fun UserList.tidied(): List<UserInfo> = users.map { it.tidied() }.distinctBy { it.id }

private fun SessionList.tidied(): List<SessionInfo> = sessions.take(MAX_DEVICES_LISTED)
    .map { it.copy(id = it.id.take(MAX_DETAIL_LENGTH), client = it.client.take(MAX_PERSON_LENGTH)) }
    .distinctBy { it.id }
