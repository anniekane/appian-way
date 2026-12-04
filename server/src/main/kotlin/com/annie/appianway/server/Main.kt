package com.annie.appianway.server

import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.engine.sslConnector
import io.ktor.server.netty.Netty
import io.netty.channel.ChannelHandlerContext
import io.netty.channel.ChannelInboundHandlerAdapter
import io.netty.handler.timeout.IdleStateEvent
import io.netty.handler.timeout.IdleStateHandler
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory
import java.io.File
import java.security.KeyStore
import kotlin.system.exitProcess

// Start AppianWay server
fun main(arguments: Array<String>) {
    if ("--help" in arguments || "-h" in arguments || arguments.firstOrNull() == "help") {
        println(plainly(USAGE))
        return
    }
    val (options, words) = arguments.partition { it.startsWith("--") }
    val config = try {
        configFrom(options.toTypedArray(), System.getenv())
    } catch (problem: IllegalArgumentException) {
        System.err.println(plainly(problem.message.orEmpty()))
        System.err.println()
        System.err.println(plainly(USAGE))
        exitProcess(2)
    }
    if (words.isNotEmpty()) {
        exitProcess(runCommand(words, config, ConsoleInput) { println(plainly(it)) })
    }

    val log = LoggerFactory.getLogger("AppianWay")
    val server = try {
        AppServer(config)
    } catch (problem: IllegalStateException) {
        System.err.println(plainly(problem.message.orEmpty()))
        exitProcess(1)
    }
    try {
        runBlocking { server.start() }
    } catch (problem: ApiException) {
        System.err.println(plainly(problem.message.orEmpty()))
        exitProcess(1)
    }

    val tlsKey = config.tls?.let { tls ->
        try {
            val password = tls.password.toCharArray()
            val keyStore = KeyStore.getInstance(tls.keyStore, password)
            val alias = tls.alias?.takeIf { keyStore.isKeyEntry(it) }
                ?: tls.alias?.let { throw IllegalArgumentException("There is no key called “$it” in it.") }
                ?: keyStore.aliases().toList().firstOrNull { keyStore.isKeyEntry(it) }
                ?: throw IllegalArgumentException("There is no key in it.")
            Triple(keyStore, alias, password)
        } catch (problem: Exception) {
            System.err.println(plainly("The key store ${tls.keyStore} cannot be used: ${problem.message}"))
            exitProcess(1)
        }
    }

    val engine = embeddedServer(
        Netty,
        configure = {
            channelPipelineConfig = {
                addFirst("appianway-idle-close", CloseWhenIdle())
                addFirst("appianway-idle", IdleStateHandler(0, 0, IDLE_TIMEOUT_SECONDS))
            }
            if (tlsKey == null) {
                connector {
                    host = config.host
                    port = config.port
                }
            } else {
                val (keyStore, alias, password) = tlsKey
                sslConnector(
                    keyStore = keyStore,
                    keyAlias = alias,
                    keyStorePassword = { password },
                    privateKeyPassword = { password },
                ) {
                    host = config.host
                    port = config.port
                }
            }
        },
    ) { appianWay(server) }

    Runtime.getRuntime().addShutdownHook(
        Thread {
            engine.stop(gracePeriodMillis = 500, timeoutMillis = 3_000)
            server.close()
        },
    )

    val scheme = if (config.tls == null) "http" else "https"
    val shownHost = if (config.host == "0.0.0.0" || config.host == "::") "localhost" else config.host
    log.info("Appian Way server {} - “{}”", SERVER_VERSION, server.settings.name)
    log.info("Listening on {}://{}:{}  (data in {})", scheme, shownHost, config.port, config.dataDir?.absolutePath ?: "memory only")
    if (config.tls == null && !config.behindProxy) {
        log.info(
            "This server speaks plain HTTP, over which passwords and maps travel unencrypted. This is only to be used for a network at home; " +
                "the apps will not sign in to it across the internet. To be reached from elsewhere it needs HTTPS",
        )
    }
    engine.start(wait = true)
}

private const val IDLE_TIMEOUT_SECONDS = 60

private class CloseWhenIdle : ChannelInboundHandlerAdapter() {
    override fun userEventTriggered(context: ChannelHandlerContext, event: Any) {
        if (event is IdleStateEvent) context.close() else super.userEventTriggered(context, event)
    }
}

internal fun plainly(text: String): String = buildString(text.length) {
    for (char in text) {
        when (char) {
            '“', '”' -> append('"')
            '‘', '’' -> append('\'')
            '—', '–' -> append('-')
            '…' -> append("...")
            else -> append(char)
        }
    }
}

internal const val USAGE = """Appian Way server

  java -jar appianway-server.jar [options]             starts the server
  java -jar appianway-server.jar [options] <command>   does one thing, and ends

Options (each can also be given in the environment, under the name in brackets):

  --port=8080            Port to listen on.                          [APPIANWAY_PORT]
  --host=0.0.0.0         Address to listen on.                       [APPIANWAY_HOST]
  --data=appianway-data  The folder for server data.                 [APPIANWAY_DATA]
  --name="..."           Server display name                         [APPIANWAY_NAME]
  --web=FOLDER           Use the website from this folder instead
                         of the copy built into the server.          [APPIANWAY_WEB]
  --behind-proxy         The server sits behind a reverse proxy
                         that speaks HTTPS for it.                   [APPIANWAY_BEHIND_PROXY=true]
  --tls-keystore=FILE    Serve HTTPS with the certificate in
                         this key store (PKCS #12 or JKS).           [APPIANWAY_TLS_KEYSTORE]
  --tls-alias=NAME       Which key of the key store to use.          [APPIANWAY_TLS_ALIAS]
  --max-maps=1000        How many maps an account may keep on
                         server                                      [APPIANWAY_MAX_MAPS]
  --max-account-mb=1024  How many MBs account can store here.        [APPIANWAY_MAX_ACCOUNT_MB]

In the environment only, so that they do not show in the list of running programs:

  APPIANWAY_TLS_PASSWORD     The password of the key store.
  APPIANWAY_ADMIN_USER       An administrator account to make when the server starts
  APPIANWAY_ADMIN_PASSWORD   without any account. (Without these, the first account can be
                             made on the website, with the setup code the server prints.)

Commands for server admin that run on data folder (give --data if it is not
the usual one), whether the server is running or not:

  accounts                   Lists the accounts.
  reset-password USERNAME    Gives an account a new password.
"""

internal interface CommandInput {
    fun secret(prompt: String): String?
}

private object ConsoleInput : CommandInput {
    override fun secret(prompt: String): String? {
        val console = System.console()
        if (console != null) return console.readPassword("%s", prompt)?.concatToString()
        return readlnOrNull()
    }
}

internal fun runCommand(words: List<String>, config: ServerConfig, input: CommandInput, say: (String) -> Unit): Int {
    val command = words.first()
    val username = words.getOrNull(1)
    if (command !in COMMANDS || words.size > 2 || (command != "accounts") != (username != null)) {
        say(if (command in COMMANDS) "Usage: ${COMMANDS.getValue(command)}" else "Not a command: $command. There are: ${COMMANDS.values.joinToString("; ")}.")
        return 2
    }
    val folder = config.dataDir
    if (folder == null || !File(folder, "appianway.db").isFile) {
        say("There is no server's data in ${folder?.absolutePath ?: "memory"}. If elsewhere, use --data=FOLDER.")
        return 1
    }
    val db = try {
        Database(File(folder, "appianway.db"))
    } catch (problem: IllegalStateException) {
        say(problem.message.orEmpty())
        return 1
    }
    try {
        val accounts = Accounts(db, PasswordHasher(config.hashCost))
        return runBlocking {
            try {
                when (command) {
                    "accounts" -> {
                        val all = accounts.list()
                        if (all.isEmpty()) say("This server has no accounts yet.")
                        for (user in all) {
                            val notes = listOfNotNull("administrator".takeIf { user.isAdmin }, "switched off".takeIf { user.disabled })
                            say(user.username.padEnd(24) + " " + user.displayName + if (notes.isEmpty()) "" else "  (" + notes.joinToString(", ") + ")")
                        }
                    }
                    "reset-password" -> {
                        val user = accounts.findByName(username!!) ?: notFound("There is no account called “$username”. (“accounts” lists accts.)")
                        val password = input.secret("New password for ${user.username}: ")
                        if (password.isNullOrEmpty()) invalid("No password was given; no change made")
                        val repeated = input.secret("The same again: ")
                        if (repeated != null && repeated != password) invalid("The two are not the same; no change made")
                        accounts.resetPassword(user.username, password)
                        say("${user.username} has a new password, and is signed out on every device.")
                        if (user.disabled) say("The account is switched off: it cannot sign in until an administrator switches it on again.")
                    }
                }
                0
            } catch (refusal: ApiException) {
                say(refusal.message.orEmpty())
                1
            }
        }
    } finally {
        db.close()
    }
}

private val COMMANDS = mapOf(
    "accounts" to "accounts",
    "reset-password" to "reset-password USERNAME",
)

internal fun configFrom(arguments: Array<String>, environment: Map<String, String>): ServerConfig {
    val options = HashMap<String, String>()
    for (argument in arguments) {
        if (!argument.startsWith("--")) throw IllegalArgumentException("Not an option: $argument")
        val name = argument.removePrefix("--").substringBefore('=')
        if (name !in OPTIONS) throw IllegalArgumentException("Unknown option: --$name")
        options[name] = if ('=' in argument) argument.substringAfter('=') else "true"
    }
    fun setting(option: String, variable: String): String? = options[option] ?: environment[variable]?.takeIf { it.isNotBlank() }
    fun number(option: String, variable: String, range: LongRange, what: String): Long? = setting(option, variable)?.let { text ->
        text.toLongOrNull()?.takeIf { it in range } ?: throw IllegalArgumentException("Not $what: $text")
    }

    val defaults = ServerConfig()
    val port = number("port", "APPIANWAY_PORT", 1L..65_535L, "a port")?.toInt()
    val keyStore = setting("tls-keystore", "APPIANWAY_TLS_KEYSTORE")?.let(::File)
    if (keyStore != null && !keyStore.isFile) throw IllegalArgumentException("There is no key store at ${keyStore.absolutePath}")
    val web = setting("web", "APPIANWAY_WEB")?.let(::File)
    if (web != null && !File(web, "index.html").isFile) throw IllegalArgumentException("There is no website (no index.html) in ${web.absolutePath}")
    val data = setting("data", "APPIANWAY_DATA")?.let(::File) ?: defaults.dataDir
    if (web != null && data != null && data.canonicalFile.startsWith(web.canonicalFile)) {
        throw IllegalArgumentException("The data folder (${data.absolutePath}) is inside the folder the website is handed out from: put it elsewhere with --data=FOLDER.")
    }

    return defaults.copy(
        host = setting("host", "APPIANWAY_HOST") ?: defaults.host,
        port = port ?: defaults.port,
        dataDir = data,
        webDir = web,
        name = setting("name", "APPIANWAY_NAME") ?: defaults.name,
        behindProxy = setting("behind-proxy", "APPIANWAY_BEHIND_PROXY")?.lowercase() in setOf("true", "yes", "1", "on"),
        adminUsername = environment["APPIANWAY_ADMIN_USER"]?.takeIf { it.isNotBlank() },
        adminPassword = environment["APPIANWAY_ADMIN_PASSWORD"]?.takeIf { it.isNotEmpty() },
        tls = keyStore?.let { TlsConfig(it, environment["APPIANWAY_TLS_PASSWORD"].orEmpty(), setting("tls-alias", "APPIANWAY_TLS_ALIAS")) },
        maxMapsPerAccount = number("max-maps", "APPIANWAY_MAX_MAPS", 1L..1_000_000L, "a number of maps")?.toInt() ?: defaults.maxMapsPerAccount,
        maxBytesPerAccount = number("max-account-mb", "APPIANWAY_MAX_ACCOUNT_MB", 1L..1_000_000L, "a number of megabytes")?.let { it * 1024 * 1024 }
            ?: defaults.maxBytesPerAccount,
    )
}

private val OPTIONS = setOf("port", "host", "data", "name", "web", "behind-proxy", "tls-keystore", "tls-alias", "max-maps", "max-account-mb")
