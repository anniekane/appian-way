package com.annie.appianway.server

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.util.concurrent.Executors

//Database: server sqlite file: accounts, sessions, maps, shares
internal class Database(file: File?) : AutoCloseable {

    private val executor = Executors.newSingleThreadExecutor { work -> Thread(work, "appianway-db").apply { isDaemon = true } }
    private val dispatcher = executor.asCoroutineDispatcher()
    private val connection: Connection

    init {
        file?.absoluteFile?.parentFile?.mkdirs()
        connection = DriverManager.getConnection(if (file == null) "jdbc:sqlite::memory:" else "jdbc:sqlite:${file.absolutePath}")
        connection.createStatement().use { statement ->
            statement.execute("PRAGMA foreign_keys = ON")
            statement.execute("PRAGMA journal_mode = WAL")
            statement.execute("PRAGMA synchronous = NORMAL")
            statement.execute("PRAGMA busy_timeout = 5000")
        }
        migrate()
    }

    suspend fun <T> read(work: (Connection) -> T): T = withContext(dispatcher) { work(connection) }

    suspend fun <T> write(work: (Connection) -> T): T = withContext(dispatcher + NonCancellable) {
        connection.autoCommit = false
        try {
            val result = work(connection)
            connection.commit()
            result
        } catch (e: Throwable) {
            runCatching { connection.rollback() }
            throw e
        } finally {
            connection.autoCommit = true
        }
    }

    override fun close() {
        executor.submit { runCatching { connection.close() } }.get()
        executor.shutdown()
    }

    private fun migrate() {
        val version = connection.createStatement().use { statement ->
            statement.executeQuery("PRAGMA user_version").use { if (it.next()) it.getInt(1) else 0 }
        }
        if (version > SCHEMA.size) {
            throw IllegalStateException("This database was made by a newer version of the server (schema $version; this one knows ${SCHEMA.size}).")
        }
        for (step in version until SCHEMA.size) {
            connection.autoCommit = false
            try {
                connection.createStatement().use { statement -> SCHEMA[step].forEach(statement::execute) }
                connection.createStatement().use { it.execute("PRAGMA user_version = ${step + 1}") }
                connection.commit()
            } catch (e: Throwable) {
                runCatching { connection.rollback() }
                throw e
            } finally {
                connection.autoCommit = true
            }
        }
    }

    private companion object {
        val SCHEMA: List<List<String>> = listOf(
            listOf(
                "CREATE TABLE settings (name TEXT PRIMARY KEY, value TEXT NOT NULL)",
                """
                CREATE TABLE users (
                    id TEXT PRIMARY KEY,
                    username TEXT NOT NULL UNIQUE,
                    display_name TEXT NOT NULL,
                    password_hash TEXT NOT NULL,
                    role TEXT NOT NULL,
                    disabled INTEGER NOT NULL DEFAULT 0,
                    created_at INTEGER NOT NULL
                )
                """,
                """
                CREATE TABLE sessions (
                    token_hash TEXT PRIMARY KEY,
                    user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                    client TEXT NOT NULL,
                    created_at INTEGER NOT NULL,
                    last_used_at INTEGER NOT NULL,
                    expires_at INTEGER NOT NULL
                )
                """,
                "CREATE INDEX sessions_user ON sessions(user_id)",
                """
                CREATE TABLE maps (
                    id TEXT PRIMARY KEY,
                    owner_id TEXT NOT NULL REFERENCES users(id),
                    name TEXT NOT NULL,
                    revision INTEGER NOT NULL,
                    document TEXT NOT NULL,
                    layer_count INTEGER NOT NULL DEFAULT 0,
                    point_count INTEGER NOT NULL DEFAULT 0,
                    created_at INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL,
                    updated_by TEXT REFERENCES users(id) ON DELETE SET NULL
                )
                """,
                "CREATE INDEX maps_owner ON maps(owner_id)",
                """
                CREATE TABLE map_shares (
                    map_id TEXT NOT NULL REFERENCES maps(id) ON DELETE CASCADE,
                    user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                    role TEXT NOT NULL,
                    PRIMARY KEY (map_id, user_id)
                )
                """,
                "CREATE INDEX map_shares_user ON map_shares(user_id)",
            ),
            listOf(
                "ALTER TABLE sessions ADD COLUMN id TEXT NOT NULL DEFAULT ''",
                "UPDATE sessions SET id = lower(hex(randomblob(8)))",
                "CREATE UNIQUE INDEX sessions_id ON sessions(id)",
                """
                CREATE TABLE devices (
                    token_hash TEXT PRIMARY KEY,
                    user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                    created_at INTEGER NOT NULL,
                    last_used_at INTEGER NOT NULL
                )
                """,
                "CREATE INDEX devices_user ON devices(user_id)",
                "ALTER TABLE maps ADD COLUMN bytes INTEGER NOT NULL DEFAULT 0",
                "UPDATE maps SET bytes = LENGTH(CAST(document AS BLOB))",
            ),
        )
    }
}

private fun PreparedStatement.bind(arguments: Array<out Any?>) {
    arguments.forEachIndexed { index, value ->
        when (value) {
            null -> setObject(index + 1, null)
            is String -> setString(index + 1, value)
            is Long -> setLong(index + 1, value)
            is Int -> setInt(index + 1, value)
            is Boolean -> setInt(index + 1, if (value) 1 else 0)
            else -> throw IllegalArgumentException("Cannot bind a ${value::class.simpleName}")
        }
    }
}

internal fun <T> Connection.query(sql: String, vararg arguments: Any?, row: (ResultSet) -> T): List<T> =
    prepareStatement(sql).use { statement ->
        statement.bind(arguments)
        statement.executeQuery().use { results ->
            val rows = ArrayList<T>()
            while (results.next()) rows += row(results)
            rows
        }
    }

internal fun <T> Connection.first(sql: String, vararg arguments: Any?, row: (ResultSet) -> T): T? =
    prepareStatement(sql).use { statement ->
        statement.bind(arguments)
        statement.executeQuery().use { results -> if (results.next()) row(results) else null }
    }

internal fun Connection.update(sql: String, vararg arguments: Any?): Int =
    prepareStatement(sql).use { statement ->
        statement.bind(arguments)
        statement.executeUpdate()
    }
