package com.annie.appianway.server

import com.annie.appianway.protocol.AccountRules
import com.annie.appianway.protocol.ApiErrors
import com.annie.appianway.protocol.SessionInfo
import com.annie.appianway.protocol.UpdateUserRequest
import com.annie.appianway.protocol.UserInfo
import com.annie.appianway.protocol.UserRole
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.security.SecureRandom
import java.sql.Connection
import java.sql.ResultSet
import java.util.Base64

internal const val SESSION_LIFETIME_MILLIS = 30L * 24 * 60 * 60 * 1000 //30 days since last use

internal class Session(val user: UserInfo, val tokenHash: String, val id: String, val extended: Boolean = false)

internal class Checked(val user: UserInfo, val proof: String)

// Accounts: accounts, sessions, login/logout, devices
internal class Accounts(
    private val db: Database,
    private val hasher: PasswordHasher = PasswordHasher(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
    private val sessionLifetimeMillis: Long = SESSION_LIFETIME_MILLIS,
) {

    private val hashing = Semaphore((Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 8))
    private val decoy: String by lazy { hasher.hash(newToken(TOKEN_PREFIX)) }    // no account
    private val confirmations = Throttle(clock)

    // -------------accounts-------------------

    suspend fun count(): Int = db.read { it.first("SELECT COUNT(*) FROM users") { row -> row.getInt(1) } ?: 0 }

    suspend fun find(id: String): UserInfo? = db.read { it.first("SELECT * FROM users WHERE id = ?", id, row = ::user) }

    suspend fun findByName(username: String): UserInfo? =
        db.read { it.first("SELECT * FROM users WHERE username = ?", AccountRules.normalizeUsername(username), row = ::user) }

    suspend fun list(): List<UserInfo> = db.read {
        it.query("SELECT * FROM users ORDER BY role = 'admin' DESC, display_name COLLATE NOCASE, username", row = ::user)
    }

    // makes an account
    suspend fun create(username: String, displayName: String, password: String, role: UserRole): UserInfo {
        val name = AccountRules.normalizeUsername(username)
        AccountRules.usernameProblem(name)?.let { invalid(it) }
        AccountRules.passwordProblem(password, name)?.let { invalid(it) }
        val hash = hash(password)
        val info = UserInfo(
            id = newId(),
            username = name,
            displayName = AccountRules.displayName(displayName, name),
            role = role,
            createdAt = clock(),
        )
        db.write { connection ->
            if (connection.first("SELECT 1 FROM users WHERE username = ?", name) { true } == true) {
                throw ApiException(HttpStatusCode.Conflict, ApiErrors.USERNAME_TAKEN, "There is an account called “$name” already.")
            }
            connection.update(
                "INSERT INTO users (id, username, display_name, password_hash, role, disabled, created_at) VALUES (?, ?, ?, ?, ?, 0, ?)",
                info.id, info.username, info.displayName, hash, role.stored, info.createdAt,
            )
        }
        return info
    }

    suspend fun signIn(username: String, password: String): Checked? {
        val name = AccountRules.normalizeUsername(username)
        val found = db.read { it.first("SELECT * FROM users WHERE username = ?", name) { row -> user(row) to row.getString("password_hash") } }
        if (password.length > AccountRules.MAX_PASSWORD_LENGTH) return null
        val stored = found?.second ?: decoy
        val matches = withContext(Dispatchers.Default) { hashing.withPermit { hasher.verify(password, stored) } }
        val (user, _) = found ?: return null
        if (!matches || user.disabled) return null
        if (hasher.needsRehash(stored)) {
            val fresh = hash(password)
            val replaced = db.write { it.update("UPDATE users SET password_hash = ? WHERE id = ? AND password_hash = ?", fresh, user.id, stored) }
            if (replaced == 1) return Checked(user, fresh)
        }
        return Checked(user, stored)
    }

    suspend fun rename(userId: String, displayName: String): UserInfo {
        val current = find(userId) ?: notFound(NO_ACCOUNT)
        val name = AccountRules.displayName(displayName, current.username)
        db.write { it.update("UPDATE users SET display_name = ? WHERE id = ?", name, userId) }
        return current.copy(displayName = name)
    }

    // user changes own password
    suspend fun changePassword(session: Session, current: String, new: String) {
        val user = session.user
        requirePassword(session, current, "That is not your current password.")
        AccountRules.passwordProblem(new, user.username)?.let { invalid(it) }
        val hash = hash(new)
        db.write { connection ->
            connection.update("UPDATE users SET password_hash = ? WHERE id = ?", hash, user.id)
            connection.update("DELETE FROM sessions WHERE user_id = ? AND token_hash <> ?", user.id, session.tokenHash)
            connection.update("DELETE FROM devices WHERE user_id = ?", user.id)
        }
    }

    // server admin changes an account
    suspend fun update(userId: String, change: UpdateUserRequest): UserInfo {
        val username = (find(userId) ?: notFound(NO_ACCOUNT)).username
        val hash = change.password?.let { password ->
            AccountRules.passwordProblem(password, username)?.let { invalid(it) }
            hash(password)
        }
        return db.write { connection ->
            val current = connection.first("SELECT * FROM users WHERE id = ?", userId, row = ::user) ?: notFound(NO_ACCOUNT)
            val updated = current.copy(
                displayName = change.displayName?.let { AccountRules.displayName(it, current.username) } ?: current.displayName,
                role = change.role ?: current.role,
                disabled = change.disabled ?: current.disabled,
            )
            val wasActiveAdmin = current.isAdmin && !current.disabled
            val staysActiveAdmin = updated.isAdmin && !updated.disabled
            if (wasActiveAdmin && !staysActiveAdmin) connection.requireAnotherAdmin(userId)
            connection.update(
                "UPDATE users SET display_name = ?, role = ?, disabled = ? WHERE id = ?",
                updated.displayName, updated.role.stored, updated.disabled, userId,
            )
            if (hash != null) connection.setPassword(userId, hash)
            if (updated.disabled) connection.update("DELETE FROM sessions WHERE user_id = ?", userId)
            updated
        }
    }

    suspend fun resetPassword(username: String, password: String): UserInfo {
        val user = findByName(username) ?: notFound("There is no account called “${AccountRules.normalizeUsername(username)}”.")
        AccountRules.passwordProblem(password, user.username)?.let { invalid(it) }
        val hash = hash(password)
        db.write { it.setPassword(user.id, hash) }
        return user
    }

    private fun Connection.setPassword(userId: String, hash: String) {
        update("UPDATE users SET password_hash = ? WHERE id = ?", hash, userId)
        update("DELETE FROM sessions WHERE user_id = ?", userId)
        update("DELETE FROM devices WHERE user_id = ?", userId)
    }

    suspend fun remove(userId: String, heirId: String): Set<String> {
        if (userId == heirId) invalid("An account cannot be removed by itself.")
        return db.write { connection ->
            val user = connection.first("SELECT * FROM users WHERE id = ?", userId, row = ::user) ?: notFound(NO_ACCOUNT)
            if (user.isAdmin && !user.disabled) connection.requireAnotherAdmin(userId)
            val affected = HashSet<String>()
            affected += heirId
            affected += connection.query(
                "SELECT DISTINCT s.user_id FROM map_shares s JOIN maps m ON m.id = s.map_id WHERE m.owner_id = ?", userId,
            ) { it.getString(1) }
            affected += connection.query("SELECT DISTINCT m.owner_id FROM map_shares s JOIN maps m ON m.id = s.map_id WHERE s.user_id = ?", userId) { it.getString(1) }
            connection.update("DELETE FROM map_shares WHERE user_id = ? AND map_id IN (SELECT id FROM maps WHERE owner_id = ?)", heirId, userId)
            connection.update("UPDATE maps SET owner_id = ? WHERE owner_id = ?", heirId, userId)
            connection.update("DELETE FROM users WHERE id = ?", userId)
            affected - userId
        }
    }

    private fun Connection.requireAnotherAdmin(exceptUserId: String) {
        val others = first("SELECT COUNT(*) FROM users WHERE role = 'admin' AND disabled = 0 AND id <> ?", exceptUserId) { it.getInt(1) } ?: 0
        if (others == 0) {
            throw ApiException(HttpStatusCode.Conflict, ApiErrors.LAST_ADMIN, "This is the server's only administrator. Make someone else one first.")
        }
    }

    private suspend fun hash(password: String): String = withContext(Dispatchers.Default) { hashing.withPermit { hasher.hash(password) } }

    private suspend fun requirePassword(session: Session, password: String, wrong: String) {
        if (!confirmations.begin(session.id)) tooManyAttempts()
        val stored = db.read { it.first("SELECT password_hash FROM users WHERE id = ?", session.user.id) { row -> row.getString(1) } } ?: notFound(NO_ACCOUNT)
        val matches = password.length <= AccountRules.MAX_PASSWORD_LENGTH &&
            withContext(Dispatchers.Default) { hashing.withPermit { hasher.verify(password, stored) } }
        if (!matches) throw ApiException(HttpStatusCode.Forbidden, ApiErrors.WRONG_PASSWORD, wrong)
        confirmations.succeeded(session.id)
    }

    // ----------- sessions -----------

    suspend fun startSession(user: UserInfo, client: String, proof: String? = null): String? {
        val token = newToken(TOKEN_PREFIX)
        val now = clock()
        val label = client.filter { !it.isISOControl() }.trim().take(MAX_CLIENT_LENGTH).ifEmpty { "Unknown device" }
        val started = db.write { connection ->
            if (proof != null && connection.first("SELECT 1 FROM users WHERE id = ? AND password_hash = ? AND disabled = 0", user.id, proof) { true } != true) {
                return@write false
            }
            connection.update("DELETE FROM sessions WHERE expires_at < ?", now)
            connection.update(
                "INSERT INTO sessions (token_hash, id, user_id, client, created_at, last_used_at, expires_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
                hashOf(token), newId(), user.id, label, now, now, now + sessionLifetimeMillis,
            )
            connection.update(
                """
                DELETE FROM sessions WHERE user_id = ? AND token_hash NOT IN (
                    SELECT token_hash FROM sessions WHERE user_id = ? ORDER BY last_used_at DESC, created_at DESC LIMIT ?
                )
                """,
                user.id, user.id, MAX_SESSIONS,
            )
            true
        }
        return token.takeIf { started }
    }

    //format check only
    fun isMadeLikeASession(value: String): Boolean = value.startsWith(TOKEN_PREFIX)

    suspend fun authenticate(token: String): Session? {
        if (token.length !in MIN_TOKEN_LENGTH..MAX_TOKEN_LENGTH) return null
        val tokenHash = hashOf(token)
        val now = clock()
        class Found(val user: UserInfo, val id: String, val lastUsed: Long, val expires: Long)
        val found = db.read { connection ->
            connection.first(
                "SELECT u.*, s.id AS session_id, s.last_used_at, s.expires_at FROM sessions s JOIN users u ON u.id = s.user_id WHERE s.token_hash = ?", tokenHash,
            ) { row -> Found(user(row), row.getString("session_id"), row.getLong("last_used_at"), row.getLong("expires_at")) }
        } ?: return null
        if (found.expires < now || found.user.disabled) {
            db.write { it.update("DELETE FROM sessions WHERE token_hash = ?", tokenHash) }
            return null
        }
        val extended = now - found.lastUsed > TOUCH_EVERY_MILLIS
        if (extended) {
            db.write { it.update("UPDATE sessions SET last_used_at = ?, expires_at = ? WHERE token_hash = ?", now, now + sessionLifetimeMillis, tokenHash) }
        }
        return Session(found.user, tokenHash, found.id, extended)
    }

    suspend fun endSession(session: Session) {
        db.write { it.update("DELETE FROM sessions WHERE token_hash = ?", session.tokenHash) }
    }

    suspend fun endSessionOf(token: String) {
        if (token.length !in MIN_TOKEN_LENGTH..MAX_TOKEN_LENGTH) return
        db.write { it.update("DELETE FROM sessions WHERE token_hash = ?", hashOf(token)) }
    }

    /** The devices the account is signed in on, the one last used first; [session]'s own is marked. */
    suspend fun sessionsOf(session: Session): List<SessionInfo> {
        val now = clock()
        return db.read { connection ->
            connection.query(
                "SELECT id, client, created_at, last_used_at, token_hash FROM sessions WHERE user_id = ? AND expires_at >= ? ORDER BY last_used_at DESC, created_at DESC",
                session.user.id, now,
            ) { row ->
                SessionInfo(
                    id = row.getString(1),
                    client = row.getString(2),
                    createdAt = row.getLong(3),
                    lastUsedAt = row.getLong(4),
                    current = row.getString(5) == session.tokenHash,
                )
            }
        }
    }

    suspend fun endSessions(session: Session, password: String, sessionId: String?) {
        if (sessionId == session.id) {
            endSession(session)
            return
        }
        requirePassword(session, password, "That is not your password.")
        val ended = db.write { connection ->
            if (sessionId == null) {
                connection.update("DELETE FROM sessions WHERE user_id = ? AND token_hash <> ?", session.user.id, session.tokenHash)
                true
            } else {
                connection.update("DELETE FROM sessions WHERE user_id = ? AND id = ?", session.user.id, sessionId) > 0
            }
        }
        if (!ended) notFound("That device is not signed in (any more).")
    }

    suspend fun endAllSessions(userId: String): UserInfo {
        val user = find(userId) ?: notFound(NO_ACCOUNT)
        db.write { it.update("DELETE FROM sessions WHERE user_id = ?", userId) }
        return user
    }

    // -------- known devices----------------------

    suspend fun knownDevice(username: String, deviceToken: String?): String? {
        if (deviceToken == null || deviceToken.length !in MIN_TOKEN_LENGTH..MAX_TOKEN_LENGTH) return null
        val hash = hashOf(deviceToken)
        val name = AccountRules.normalizeUsername(username)
        return db.read { connection ->
            connection.first("SELECT d.token_hash FROM devices d JOIN users u ON u.id = d.user_id WHERE d.token_hash = ? AND u.username = ?", hash, name) { it.getString(1) }
        }
    }

    suspend fun rememberDevice(user: UserInfo, knownAs: String?): String? {
        val now = clock()
        if (knownAs != null) {
            db.write { it.update("UPDATE devices SET last_used_at = ? WHERE token_hash = ? AND user_id = ?", now, knownAs, user.id) }
            return null
        }
        val token = newToken(DEVICE_PREFIX)
        db.write { connection ->
            connection.update("INSERT INTO devices (token_hash, user_id, created_at, last_used_at) VALUES (?, ?, ?, ?)", hashOf(token), user.id, now, now)
            connection.update(
                """
                DELETE FROM devices WHERE user_id = ? AND token_hash NOT IN (
                    SELECT token_hash FROM devices WHERE user_id = ? ORDER BY last_used_at DESC, created_at DESC LIMIT ?
                )
                """,
                user.id, user.id, MAX_DEVICES,
            )
        }
        return token
    }

    suspend fun forgetDevice(deviceToken: String?) {
        if (deviceToken == null || deviceToken.length !in MIN_TOKEN_LENGTH..MAX_TOKEN_LENGTH) return
        db.write { it.update("DELETE FROM devices WHERE token_hash = ?", hashOf(deviceToken)) }
    }

    // -------------utils---------------------

    private fun user(row: ResultSet) = UserInfo(
        id = row.getString("id"),
        username = row.getString("username"),
        displayName = row.getString("display_name"),
        role = if (row.getString("role") == UserRole.Admin.stored) UserRole.Admin else UserRole.User,
        disabled = row.getInt("disabled") != 0,
        createdAt = row.getLong("created_at"),
    )

    private fun newToken(prefix: String): String {
        val bytes = ByteArray(32).also(random::nextBytes)
        return prefix + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun newId(): String = buildString(ID_LENGTH) { repeat(ID_LENGTH) { append(ID_ALPHABET[random.nextInt(ID_ALPHABET.length)]) } }

    private companion object {
        const val TOKEN_PREFIX = "aw1_"
        const val DEVICE_PREFIX = "awd1_"
        const val MIN_TOKEN_LENGTH = 40
        const val MAX_TOKEN_LENGTH = 80
        const val MAX_CLIENT_LENGTH = 60
        const val MAX_SESSIONS = 50
        const val MAX_DEVICES = 20
        const val TOUCH_EVERY_MILLIS = 60L * 60 * 1000
        const val ID_LENGTH = 16
        const val ID_ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789"

        const val NO_ACCOUNT = "There is no such account."

        fun hashOf(token: String): String =
            MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}

internal val UserRole.stored: String get() = if (this == UserRole.Admin) "admin" else "user"

internal fun tooManyAttempts(message: String = "Too many failed attempts. Try again in a quarter of an hour."): Nothing =
    throw ApiException(HttpStatusCode.TooManyRequests, ApiErrors.RATE_LIMITED, message)
