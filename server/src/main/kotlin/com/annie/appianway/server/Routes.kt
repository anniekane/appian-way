package com.annie.appianway.server

import com.annie.appianway.protocol.AccountRules
import com.annie.appianway.protocol.AdminMapList
import com.annie.appianway.protocol.Api
import com.annie.appianway.protocol.ApiErrors
import com.annie.appianway.protocol.ChangePasswordRequest
import com.annie.appianway.protocol.ChangesResponse
import com.annie.appianway.protocol.CreateUserRequest
import com.annie.appianway.protocol.EndSessionsRequest
import com.annie.appianway.protocol.LoginRequest
import com.annie.appianway.protocol.LogoutRequest
import com.annie.appianway.protocol.MapList
import com.annie.appianway.protocol.PushRequest
import com.annie.appianway.protocol.RegisterRequest
import com.annie.appianway.protocol.ServerSettingsRequest
import com.annie.appianway.protocol.SessionList
import com.annie.appianway.protocol.SessionResponse
import com.annie.appianway.protocol.SetupRequest
import com.annie.appianway.protocol.SharesRequest
import com.annie.appianway.protocol.UpdateProfileRequest
import com.annie.appianway.protocol.UpdateUserRequest
import com.annie.appianway.protocol.UserInfo
import com.annie.appianway.protocol.UserList
import com.annie.appianway.protocol.UserRole
import io.ktor.http.ContentType
import io.ktor.http.CookieEncoding
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.auth.HttpAuthHeader
import io.ktor.http.renderSetCookieHeader
import io.ktor.util.AttributeKey
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.createApplicationPlugin
import io.ktor.server.application.createRouteScopedPlugin
import io.ktor.server.application.install
import io.ktor.server.application.log
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.bearer
import io.ktor.server.auth.parseAuthorizationHeader
import io.ktor.server.auth.principal
import io.ktor.server.plugins.autohead.AutoHeadResponse
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.compression.Compression
import io.ktor.server.plugins.compression.CompressionConfig
import io.ktor.server.plugins.compression.gzip
import io.ktor.server.plugins.compression.minimumSize
import io.ktor.server.plugins.conditionalheaders.ConditionalHeaders
import io.ktor.server.plugins.defaultheaders.DefaultHeaders
import io.ktor.server.plugins.ratelimit.RateLimit
import io.ktor.server.plugins.ratelimit.RateLimitName
import io.ktor.server.plugins.ratelimit.rateLimit
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.contentLength
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.slf4j.event.Level
import kotlin.time.Duration.Companion.minutes

private val AuthAttempts = RateLimitName("auth")
private const val SESSION = "session"
private const val BEARER = "Bearer"

private const val COOKIE_MAX_AGE_SECONDS = (SESSION_LIFETIME_MILLIS / 1000).toInt()

private val SessionFromCookie = AttributeKey<Boolean>("appianway.sessionFromCookie")

private const val DEVICE_COOKIE_MAX_AGE_SECONDS = 365 * 24 * 60 * 60

internal fun Application.appianWay(server: AppServer) {
    val config = server.config

    install(DefaultHeaders) {
        header("X-Content-Type-Options", "nosniff")
        header("Referrer-Policy", "no-referrer")
        header("X-Frame-Options", "DENY")
        header("Cross-Origin-Opener-Policy", "same-origin")
        header("Cross-Origin-Resource-Policy", "same-origin")
        header("Permissions-Policy", "geolocation=(self), camera=(), microphone=(), payment=(), usb=(), bluetooth=(), serial=(), hid=()")
    }
    install(transportSecurity(config.behindProxy))
    install(Compression) {
        mode = CompressionConfig.Mode.CompressResponse
        gzip { minimumSize(1024) }
    }
    install(ConditionalHeaders)
    install(AutoHeadResponse)
    install(CallLogging) {
        level = Level.INFO
        filter { call -> call.request.path().startsWith("/${Api.BASE}/") && !call.request.path().endsWith("/${Api.CHANGES}") }
    }

    install(StatusPages) {
        exception<ApiException> { call, refusal -> call.respondText(refusal.json(), ContentType.Application.Json, refusal.status) }
        exception<Throwable> { call, failure ->
            call.application.log.error("A request failed: ${call.request.httpMethod.value} ${call.request.path()}", failure)
            call.respondError(HttpStatusCode.InternalServerError, "internal", "Something went wrong on the server.")
        }
        status(HttpStatusCode.Unauthorized) { call, status ->
            call.respondError(status, ApiErrors.UNAUTHORIZED, NOT_SIGNED_IN)
        }
        status(HttpStatusCode.TooManyRequests) { call, status ->
            call.respondError(status, ApiErrors.RATE_LIMITED, "Too many attempts. Wait a minute, then try again.")
        }
        status(HttpStatusCode.NotFound) { call, status ->
            if (call.request.path().startsWith("/${Api.BASE}/")) call.respondError(status, ApiErrors.NOT_FOUND, "There is no such thing on this server.")
        }
    }

    install(RateLimit) {
        register(AuthAttempts) {
            rateLimiter(limit = config.authAttemptsPerMinute, refillPeriod = 1.minutes)
            requestKey { call -> call.place(config.behindProxy) }
        }
    }

    install(Authentication) {
        bearer(SESSION) {
            authHeader { call ->
                val (token, fromCookie) = call.presentedSession(server.accounts) ?: return@authHeader null
                if (fromCookie) call.attributes.put(SessionFromCookie, true)
                HttpAuthHeader.Single(BEARER, token)
            }
            authenticate { credential ->
                server.accounts.authenticate(credential.token)?.also { session ->
                    // 30 days since last use
                    if (session.extended && attributes.getOrNull(SessionFromCookie) == true) {
                        setCookie(Api.SESSION_COOKIE, credential.token, COOKIE_MAX_AGE_SECONDS, isSecure(config.behindProxy))
                    }
                }
            }
        }
    }

    routing {
        route(Api.BASE) {
            install(ApiGuard)
            publicRoutes(server)
            authenticate(SESSION) {
                accountRoutes(server)
                mapRoutes(server)
            }
        }
        website(config)
    }
}

private fun ApplicationCall.presentedSession(accounts: Accounts): Pair<String, Boolean>? {
    val apps = runCatching { request.parseAuthorizationHeader() }.getOrNull()
        ?.takeIf { it is HttpAuthHeader.Single && it.authScheme.equals(BEARER, ignoreCase = true) && accounts.isMadeLikeASession(it.blob) }
    if (apps is HttpAuthHeader.Single) return apps.blob to false
    val cookie = runCatching { request.cookies[Api.SESSION_COOKIE, CookieEncoding.RAW] }.getOrNull()?.takeIf(::couldBeAToken) ?: return null
    return cookie to true
}

private fun couldBeAToken(value: String): Boolean =
    value.length in 1..200 && value.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '_' || it == '-' }

private fun ApplicationCall.place(behindProxy: Boolean): String {
    val forwarded = if (behindProxy) lastForwarded(HttpHeaders.XForwardedFor) else null
    return placeOf(forwarded ?: request.local.remoteAddress)
}

private fun ApplicationCall.isSecure(behindProxy: Boolean): Boolean =
    if (behindProxy) lastForwarded(HttpHeaders.XForwardedProto)?.equals("https", ignoreCase = true) ?: true else request.local.scheme == "https"

private fun ApplicationCall.lastForwarded(header: String): String? =
    request.headers.getAll(header)?.flatMap { it.split(',') }?.map { it.trim() }?.lastOrNull { it.isNotEmpty() }

private fun transportSecurity(behindProxy: Boolean) = createApplicationPlugin("TransportSecurity") {
    onCall { call ->
        if (call.isSecure(behindProxy)) call.response.header("Strict-Transport-Security", "max-age=31536000")
    }
}

private val ApiGuard = createRouteScopedPlugin("ApiGuard") {
    onCall { call ->
        call.response.header(HttpHeaders.CacheControl, "no-store")
        call.response.header("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'")
        val method = call.request.httpMethod
        val changesSomething = method != HttpMethod.Get && method != HttpMethod.Head && method != HttpMethod.Options
        if (changesSomething && call.request.headers[Api.CLIENT_HEADER] == null) {
            forbidden("This request did not come from Appian Way.")
        }
    }
}

// ---------------public routes------------------------

private fun Route.publicRoutes(server: AppServer) {
    val behindProxy = server.config.behindProxy

    get(Api.SERVER) { call.respondJson(server.info()) }

    post(Api.LOGOUT) {
        val request = if ((call.request.contentLength() ?: 0L) > 0L) call.receiveJson<LogoutRequest>() else LogoutRequest()
        call.presentedSession(server.accounts)?.let { (token, _) -> server.accounts.endSessionOf(token) }
        val secure = call.isSecure(behindProxy)
        call.setCookie(Api.SESSION_COOKIE, "", maxAgeSeconds = 0, secure)
        if (request.forgetDevice) {
            server.accounts.forgetDevice(request.device ?: call.request.cookies[Api.DEVICE_COOKIE, CookieEncoding.RAW]?.takeIf(::couldBeAToken))
            call.setCookie(Api.DEVICE_COOKIE, "", maxAgeSeconds = 0, secure)
        }
        call.respondJson(server.info())
    }

    rateLimit(AuthAttempts) {
        post(Api.LOGIN) {
            val request = call.receiveJson<LoginRequest>()
            val username = AccountRules.normalizeUsername(request.username)
            val shown = if (request.cookie) call.request.cookies[Api.DEVICE_COOKIE, CookieEncoding.RAW]?.takeIf(::couldBeAToken) else request.device
            val knownAs = server.accounts.knownDevice(username, shown)
            val attempt = server.guard.attempt(username.take(AccountRules.MAX_USERNAME_LENGTH + 1), call.place(behindProxy), knownAs)
            if (!attempt.begin()) tooManyAttempts()
            val checked = server.accounts.signIn(request.username, request.password)
                ?: throw ApiException(HttpStatusCode.Unauthorized, ApiErrors.WRONG_PASSWORD, "The username or the password is not right.")
            attempt.succeeded()
            if (request.cookie) {
                call.request.cookies[Api.SESSION_COOKIE, CookieEncoding.RAW]?.takeIf(::couldBeAToken)?.let { old -> server.accounts.authenticate(old)?.let { server.accounts.endSession(it) } }
            }
            call.respondWithSession(server, checked.user, request.client, request.cookie, knownAs, shown, proof = checked.proof)
        }

        post(Api.SETUP) {
            val request = call.receiveJson<SetupRequest>()
            if (server.hasAccounts) throw ApiException(HttpStatusCode.Conflict, ApiErrors.SETUP_DONE, "This server has been set up already.")
            val guesses = "$SETUP_KEY|${call.place(behindProxy)}"
            if (!server.throttle.begin(guesses)) tooManyAttempts()
            if (!server.setup.matches(request.setupCode)) {
                throw ApiException(HttpStatusCode.Forbidden, ApiErrors.WRONG_SETUP_CODE, "That is not the setup code. It is in the server console, and in setup-code.txt in data folder.")
            }
            server.throttle.succeeded(guesses)
            val user = server.createFirstAccount { server.accounts.create(request.username, request.displayName, request.password, UserRole.Admin) }
            call.respondWithSession(server, user, request.client, request.cookie)
        }

        post(Api.REGISTER) {
            val request = call.receiveJson<RegisterRequest>()
            if (!server.hasAccounts || !server.settings.registrationOpen) {
                throw ApiException(HttpStatusCode.Forbidden, ApiErrors.REGISTRATION_CLOSED, "Accounts on this server are made by its administrator.")
            }
            if (!server.newAccounts.begin(EVERYONE)) {
                tooManyAttempts("Too many accounts have been made on this server just now. Try again in an hour.")
            }
            val user = try {
                server.accounts.create(request.username, request.displayName, request.password, UserRole.User)
            } catch (refusal: ApiException) {
                server.newAccounts.undo(EVERYONE)
                throw refusal
            }
            call.respondWithSession(server, user, request.client, request.cookie)
        }
    }
}

private const val SETUP_KEY = "setup"
private const val EVERYONE = "everyone"

private suspend fun ApplicationCall.respondWithSession(
    server: AppServer,
    user: UserInfo,
    client: String,
    asCookie: Boolean,
    knownAs: String? = null,
    shown: String? = null,
    proof: String? = null,
) {
    val token = server.accounts.startSession(user, client, proof)
        ?: throw ApiException(HttpStatusCode.Unauthorized, ApiErrors.WRONG_PASSWORD, "The username or the password is not right.")
    val handed = server.accounts.rememberDevice(user, knownAs)
    val secure = isSecure(server.config.behindProxy)
    if (asCookie) {
        setCookie(Api.SESSION_COOKIE, token, COOKIE_MAX_AGE_SECONDS, secure)
        (handed ?: shown)?.let { setCookie(Api.DEVICE_COOKIE, it, DEVICE_COOKIE_MAX_AGE_SECONDS, secure) }
        respondJson(SessionResponse(user, server.info()))
    } else {
        respondJson(SessionResponse(user, server.info(), token, device = handed))
    }
}

private fun ApplicationCall.setCookie(name: String, value: String, maxAgeSeconds: Int, secure: Boolean) {
    val cookie = renderSetCookieHeader(
        name = name,
        value = value,
        encoding = CookieEncoding.RAW,
        maxAge = maxAgeSeconds,
        path = "/",
        secure = secure,
        httpOnly = true,
        extensions = mapOf("SameSite" to "Strict"),
        includeEncoding = false,
    )
    response.headers.append(HttpHeaders.SetCookie, cookie)
}

// ------ not public -----------

private const val NOT_SIGNED_IN = "You are not signed in to this server."

private val ApplicationCall.session: Session
    get() = principal<Session>() ?: throw ApiException(HttpStatusCode.Unauthorized, ApiErrors.UNAUTHORIZED, NOT_SIGNED_IN)

private val ApplicationCall.admin: Session
    get() = session.also { if (!it.user.isAdmin) forbidden("This is for the server's administrators.") }

private fun ApplicationCall.pathId(): String = parameters["id"] ?: notFound("There is no such thing on this server.")

private fun Route.accountRoutes(server: AppServer) {
    val accounts = server.accounts
    val behindProxy = server.config.behindProxy

    fun signedOutElsewhere(userId: String) = server.changes.changedFor(listOf(userId))

    get(Api.ME) { call.respondJson(SessionResponse(call.session.user, server.info())) }

    patch(Api.ME) {
        val request = call.receiveJson<UpdateProfileRequest>()
        call.respondJson(SessionResponse(accounts.rename(call.session.user.id, request.displayName), server.info()))
    }

    post(Api.MY_PASSWORD) {
        val request = call.receiveJson<ChangePasswordRequest>()
        val session = call.session
        accounts.changePassword(session, request.current, request.new)
        signedOutElsewhere(session.user.id)
        call.respondJson(SessionResponse(session.user, server.info()))
    }

    get(Api.SESSIONS) { call.respondJson(SessionList(accounts.sessionsOf(call.session))) }

    post(Api.SESSIONS_END) {
        val request = call.receiveJson<EndSessionsRequest>()
        val session = call.session
        accounts.endSessions(session, request.password, request.sessionId)
        signedOutElsewhere(session.user.id)
        call.respondJson(SessionList(accounts.sessionsOf(session)))
    }

    get(Api.USERS) {
        val asking = call.session.user
        val everyone = accounts.list()
        call.respondJson(UserList(if (asking.isAdmin) everyone else everyone.filter { !it.disabled }.map { it.copy(createdAt = 0) }))
    }

    post(Api.USERS) {
        call.admin
        val request = call.receiveJson<CreateUserRequest>()
        call.respondJson(accounts.create(request.username, request.displayName, request.password, request.role), HttpStatusCode.Created)
    }

    patch("${Api.USERS}/{id}") {
        val admin = call.admin
        val request = call.receiveJson<UpdateUserRequest>()
        val userId = call.pathId()
        if (userId == admin.user.id && request.password != null) {
            forbidden("Your own password is changed under “Change password”, which asks for the one you have.")
        }
        if (userId == admin.user.id && request.disabled == true) {
            forbidden("You cannot switch off your own account. Another administrator can.")
        }
        val updated = accounts.update(userId, request)
        if (request.password != null || request.disabled == true) signedOutElsewhere(userId)
        call.respondJson(updated)
    }

    delete("${Api.USERS}/{id}") {
        val admin = call.admin
        val userId = call.pathId()
        val affected = accounts.remove(userId, heirId = admin.user.id)
        server.changes.changedFor(affected + userId)
        call.respondJson(UserList(accounts.list()))
    }

    delete("${Api.USERS}/{id}/sessions") {
        call.admin
        val userId = call.pathId()
        val user = accounts.endAllSessions(userId)
        signedOutElsewhere(userId)
        call.respondJson(user)
    }

    patch(Api.SERVER) {
        call.admin
        val request = call.receiveJson<ServerSettingsRequest>()
        server.settings.update(request.name, request.registrationOpen)
        call.respondJson(server.info())
    }
}

private fun Route.mapRoutes(server: AppServer) {
    val unpacking = Semaphore(MAPS_UNPACKED_AT_ONCE)
    val unpackingLarge = Mutex()

    get(Api.MAPS) {
        val user = call.session.user
        val token = server.changes.token(user.id)
        call.respondJson(MapList(server.maps.listFor(user), token))
    }

    get("${Api.MAPS}/{id}") { call.respondText(server.maps.get(call.session.user, call.pathId()).json(), ContentType.Application.Json) }

    put("${Api.MAPS}/{id}") {
        val user = call.session.user
        val body = call.receiveBody(maxBytes = Api.MAX_MAP_BYTES + MAX_SMALL_REQUEST_BYTES)
        if (!jsonValuesAtMost(body, MAX_MAP_VALUES)) {
            throw ApiException(HttpStatusCode.PayloadTooLarge, ApiErrors.TOO_LARGE, "The map is too large for the server.")
        }
        suspend fun unpacked() = unpacking.withPermit {
            val request = decodeJson<PushRequest>(body)
            server.maps.push(user, call.pathId(), request.baseRevision, request.document)
        }
        val changed = if (body.length > LARGE_MAP_CHARS) unpackingLarge.withLock { unpacked() } else unpacked()
        server.changes.changedFor(changed.affected)
        call.respondJson(changed.result)
    }

    put("${Api.MAPS}/{id}/shares") {
        val request = call.receiveJson<SharesRequest>()
        val changed = server.maps.share(call.session.user, call.pathId(), request.shares)
        server.changes.changedFor(changed.affected)
        call.respondJson(changed.result)
    }

    delete("${Api.MAPS}/{id}") {
        call.admin
        val changed = server.maps.remove(call.pathId())
        server.changes.changedFor(changed.affected)
        call.respondJson(AdminMapList(server.maps.all()))
    }

    get(Api.ADMIN_MAPS) {
        call.admin
        call.respondJson(AdminMapList(server.maps.all()))
    }

    get(Api.CHANGES) {
        val user = call.session.user
        val since = call.request.queryParameters["since"]?.take(MAX_CHANGES_TOKEN_LENGTH)
        val wait = (call.request.queryParameters["wait"]?.toIntOrNull() ?: 0).coerceIn(0, Api.MAX_CHANGES_WAIT_SECONDS)
        call.respondJson(ChangesResponse(server.changes.await(user.id, since, wait)))
    }
}

private const val MAX_CHANGES_TOKEN_LENGTH = 64
private const val MAPS_UNPACKED_AT_ONCE = 3

private const val LARGE_MAP_CHARS = 512 * 1024

internal const val MAX_MAP_VALUES = 1_500_000

// --------website-----------------------------------

private fun Route.website(config: ServerConfig) {
    val site = config.webDir?.let(Website::inFolder) ?: Website.bundled() ?: return
    get("{path...}") {
        val path = call.parameters.getAll("path").orEmpty().joinToString("/")
        if (path == Api.BASE || path.startsWith("${Api.BASE}/")) return@get
        val page = withContext(Dispatchers.IO) { site.page(path) } ?: return@get
        call.response.header(HttpHeaders.CacheControl, "no-cache")
        page.policy?.let { call.response.header("Content-Security-Policy", it) }
        call.respond(page.content)
    }
}
