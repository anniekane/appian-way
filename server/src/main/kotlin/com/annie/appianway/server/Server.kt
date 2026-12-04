package com.annie.appianway.server

import com.annie.appianway.protocol.ApiErrors
import com.annie.appianway.protocol.MapRules
import com.annie.appianway.protocol.ServerInfo
import com.annie.appianway.protocol.UserInfo
import com.annie.appianway.protocol.UserRole
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.slf4j.LoggerFactory
import java.io.File
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.security.SecureRandom

internal const val SERVER_VERSION = "1.0.0"

internal const val SELF_MADE_ACCOUNTS_PER_HOUR = 30

internal class TlsConfig(val keyStore: File, val password: String, val alias: String? = null)

// ServerConfig: server setup read by main
internal data class ServerConfig(
    val host: String = "0.0.0.0",
    val port: Int = 8080,
    val dataDir: File? = File("appianway-data"),
    val webDir: File? = null,
    val name: String = "Appian Way",
    val behindProxy: Boolean = false,
    val adminUsername: String? = null,
    val adminPassword: String? = null,
    val tls: TlsConfig? = null,
    val hashCost: HashCost = HashCost(),
    val authAttemptsPerMinute: Int = 20,
    val maxMapsPerAccount: Int = 1_000,
    val maxBytesPerAccount: Long = 1024L * 1024 * 1024,
    val setupCode: String? = null,
    val clock: () -> Long = System::currentTimeMillis,
)

internal class AppServer(val config: ServerConfig) : AutoCloseable {
    private val log = LoggerFactory.getLogger("AppianWay")

    init {
        config.dataDir?.let { folder -> if (!folder.exists() && folder.mkdirs()) folder.keepPrivate() }
    }

    val db = Database(config.dataDir?.let { File(it, "appianway.db") }).also {
        config.dataDir?.let { folder -> listOf("appianway.db", "appianway.db-wal", "appianway.db-shm").map { name -> File(folder, name) }.filter(File::exists).forEach(File::keepPrivate) }
    }
    val accounts = Accounts(db, PasswordHasher(config.hashCost), clock = config.clock)
    val maps = Maps(db, clock = config.clock, maxMapsPerAccount = config.maxMapsPerAccount, maxBytesPerAccount = config.maxBytesPerAccount)
    val changes = ChangeHub()
    val settings = Settings(db, config.name)
    val setup = SetupCode(config.dataDir, config.setupCode)

    val guard = SignInGuard()

    val throttle = Throttle()

    val newAccounts = Throttle(limit = SELF_MADE_ACCOUNTS_PER_HOUR, windowMillis = 60L * 60 * 1000)

    @Volatile
    var hasAccounts: Boolean = false
        private set

    suspend fun start() {
        settings.load()
        hasAccounts = accounts.count() > 0
        val username = config.adminUsername
        val password = config.adminPassword
        if (!hasAccounts && username != null && password != null) {
            val admin = accounts.create(username, "", password, UserRole.Admin)
            accountMade()
            log.info("Made the administrator account “{}” from the server settings.", admin.username)
        } else if (hasAccounts && username != null) {
            log.info("The administrator account in the server settings was not made: the server has accounts already.")
        }
        setup.prepare(needed = !hasAccounts)
    }

    fun accountMade() {
        hasAccounts = true
        setup.done()
    }

    private val settingUp = Mutex()

    suspend fun createFirstAccount(create: suspend () -> UserInfo): UserInfo = settingUp.withLock {
        if (hasAccounts) throw ApiException(HttpStatusCode.Conflict, ApiErrors.SETUP_DONE, "This server has been set up already.")
        create().also { accountMade() }
    }

    fun info(): ServerInfo = ServerInfo(
        name = settings.name,
        version = SERVER_VERSION,
        setupNeeded = !hasAccounts,
        registrationOpen = settings.registrationOpen,
        id = settings.id,
        mapSchema = MapRules.SCHEMA_VERSION,
    )

    override fun close() = db.close()
}

internal class Settings(private val db: Database, private val defaultName: String) {
    @Volatile
    var name: String = defaultName
        private set

    @Volatile
    var registrationOpen: Boolean = false
        private set

    @Volatile
    var id: String = ""
        private set

    suspend fun load() {
        val stored = db.read { connection -> connection.query("SELECT name, value FROM settings") { it.getString(1) to it.getString(2) }.toMap() }
        name = stored[NAME]?.takeIf { it.isNotBlank() } ?: defaultName
        registrationOpen = stored[REGISTRATION] == "open"
        id = stored[ID]?.takeIf { it.isNotBlank() } ?: run {
            val drawn = ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
            db.write { it.put(ID, drawn) }
            drawn
        }
    }

    private val updating = Mutex()

    suspend fun update(newName: String?, newRegistrationOpen: Boolean?) {
        val cleaned = newName?.trim()?.replace(Regex("\\s+"), " ")?.take(MAX_NAME_LENGTH)
        if (cleaned != null && cleaned.isEmpty()) invalid("A server has a name.")
        updating.withLock {
            db.write { connection ->
                if (cleaned != null) connection.put(NAME, cleaned)
                if (newRegistrationOpen != null) connection.put(REGISTRATION, if (newRegistrationOpen) "open" else "closed")
            }
            if (cleaned != null) name = cleaned
            if (newRegistrationOpen != null) registrationOpen = newRegistrationOpen
        }
    }

    private fun java.sql.Connection.put(key: String, value: String) {
        update("INSERT INTO settings (name, value) VALUES (?, ?) ON CONFLICT(name) DO UPDATE SET value = excluded.value", key, value)
    }

    private companion object {
        const val NAME = "server_name"
        const val REGISTRATION = "registration"
        const val ID = "server_id"
        const val MAX_NAME_LENGTH = 60
    }
}

// SetupCode: proof for server with no account yet that this is the admin
internal class SetupCode(private val dataDir: File?, private val fixed: String?, private val random: SecureRandom = SecureRandom()) {
    private val log = LoggerFactory.getLogger("AppianWay")
    private val file: File? get() = dataDir?.let { File(it, FILE_NAME) }

    @Volatile
    private var code: String? = null

    val current: String? get() = code

    fun prepare(needed: Boolean) {
        if (!needed) {
            done()
            return
        }
        val existing = fixed ?: file?.takeIf { it.isFile }?.readText()?.lineSequence()?.firstOrNull()?.trim()?.takeIf { normalize(it).length == LENGTH }
        val chosen = existing ?: draw()
        code = chosen
        if (existing == null) {
            runCatching {
                file?.let {
                    it.absoluteFile.parentFile?.mkdirs()
                    it.createNewFile()
                    it.keepPrivate()
                    it.writeText("$chosen\n\nThis is the setup code of your Appian Way server: the website asks for it when the\nadministrator account is made. The file is removed once that has been done.\n")
                    it.keepPrivate()
                }
            }.onFailure { log.warn("The setup code could not be written to {}: {}", file, it.message) }
        }
        log.info("This server has no accounts yet. Open its website to make the administrator account; it will ask for this setup code: {}", chosen)
    }

    fun matches(typed: String): Boolean {
        val expected = code ?: return false
        return MessageDigest.isEqual(normalize(typed).toByteArray(), normalize(expected).toByteArray())
    }

    fun done() {
        code = null
        runCatching { file?.delete() }
    }

    private fun draw(): String {
        val letters = CharArray(LENGTH) { ALPHABET[random.nextInt(ALPHABET.length)] }.concatToString()
        return letters.chunked(4).joinToString("-")
    }

    private fun normalize(code: String): String = code.uppercase().filter { it in ALPHABET }

    private companion object {
        const val FILE_NAME = "setup-code.txt"
        const val LENGTH = 12
        const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    }
}

internal fun File.keepPrivate() {
    try {
        if ("posix" !in FileSystems.getDefault().supportedFileAttributeViews()) return
        Files.setPosixFilePermissions(toPath(), PosixFilePermissions.fromString(if (isDirectory) "rwx------" else "rw-------"))
    } catch (_: Exception) {
        //  fs that wont have it
    }
}
