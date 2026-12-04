package com.annie.appianway.protocol

object Api {
    const val VERSION = 1
    const val PRODUCT = "appianway"
    const val BASE = "api/v1"

    const val CLIENT_HEADER = "X-Appian-Way"
    const val SESSION_COOKIE = "appianway_session"
    const val DEVICE_COOKIE = "appianway_device"


    const val SERVER = "server"
    const val SETUP = "auth/setup"
    const val LOGIN = "auth/login"
    const val REGISTER = "auth/register"
    const val LOGOUT = "auth/logout"
    const val ME = "me"
    const val MY_PASSWORD = "me/password"

    const val SESSIONS = "me/sessions"
    const val SESSIONS_END = "me/sessions/end" //signs out other devices
    const val USERS = "users"
    const val MAPS = "maps"
    const val CHANGES = "changes"
    const val ADMIN_MAPS = "admin/maps"

    fun user(id: String) = "$USERS/$id"
    fun userSessions(id: String) = "$USERS/$id/sessions"
    fun map(id: String) = "$MAPS/$id"
    fun shares(mapId: String) = "$MAPS/$mapId/shares"

    //limits
    const val MAX_MAP_BYTES = 8 * 1024 * 1024
    const val MAX_CHANGES_WAIT_SECONDS = 25
    val MAP_ID = Regex("[a-z0-9]{8,40}")
}

object ApiErrors {
    const val UNAUTHORIZED = "unauthorized"
    const val FORBIDDEN = "forbidden"
    const val NOT_FOUND = "not_found"
    const val INVALID = "invalid"

    // map on server vs local device sync conflict
    const val CONFLICT = "conflict"

    const val ID_TAKEN = "id_taken"
    const val USERNAME_TAKEN = "username_taken"
    const val WRONG_PASSWORD = "wrong_password"
    const val WRONG_SETUP_CODE = "wrong_setup_code"

    const val SETUP_DONE = "setup_done"
    const val REGISTRATION_CLOSED = "registration_closed"

    const val RATE_LIMITED = "rate_limited"
    const val TOO_LARGE = "too_large"

    // hit the max allowed for that account on the server
    const val NO_ROOM = "no_room"

    // server needs at least 1 admin
    const val LAST_ADMIN = "last_admin"
}

object AccountRules {
    const val MIN_USERNAME_LENGTH = 3
    const val MAX_USERNAME_LENGTH = 32
    const val MAX_DISPLAY_NAME_LENGTH = 60
    const val MIN_PASSWORD_LENGTH = 8
    const val MAX_PASSWORD_LENGTH = 200

    private val USERNAME = Regex("[a-z0-9][a-z0-9._-]*")
    fun normalizeUsername(typed: String): String = typed.trim().lowercase()

    fun usernameProblem(username: String): String? = when {
        username.length < MIN_USERNAME_LENGTH -> "A username has at least $MIN_USERNAME_LENGTH characters."
        username.length > MAX_USERNAME_LENGTH -> "A username has at most $MAX_USERNAME_LENGTH characters."
        !USERNAME.matches(username) -> "A username is made of letters, digits, dots, hyphens and underscores, and starts with a letter or a digit."
        else -> null
    }

    fun passwordProblem(password: String, username: String = ""): String? = when {
        password.length < MIN_PASSWORD_LENGTH -> "A password has at least $MIN_PASSWORD_LENGTH characters."
        password.length > MAX_PASSWORD_LENGTH -> "A password has at most $MAX_PASSWORD_LENGTH characters."
        username.isNotEmpty() && password.equals(username, ignoreCase = true) -> "The password must not be the username."
        tooEasy(password.lowercase(), username.lowercase()) -> "That password is too easy. Choose another please :)"
        else -> null
    }

    private fun tooEasy(password: String, username: String): Boolean {
        if (password in TOO_COMMON) return true
        val word = password.trimEnd { !it.isLetter() }
        if (word.length >= 4 && (word in TOO_COMMON || word in COMMON_WORDS)) return true
        if (username.length >= MIN_USERNAME_LENGTH && (word == username || password.startsWith(username) && password.length - username.length <= 4)) return true
        if (password.toSet().size <= 2) return true
        // "12121212". this is your fault, nick
        for (length in 1..4) {
            if (password.length % length == 0 && password.chunked(length).toSet().size == 1) return true
        }
        return RUNS.any { run -> isRunAlong(password, run) || isRunAlong(password, run.reversed()) }
    }

    private fun isRunAlong(password: String, line: String): Boolean {
        val start = line.indexOf(password[0])
        if (start < 0) return false
        return password.indices.all { password[it] == line[(start + it) % line.length] }
    }

    // nick laziness prevention
    private val RUNS = listOf("0123456789", "abcdefghijklmnopqrstuvwxyz", "qwertyuiop", "asdfghjkl", "zxcvbnm", "qwertzuiop", "azertyuiop", "1q2w3e4r5t6y7u8i9o0p")

    private val COMMON_WORDS = setOf(
        "password", "passwort", "passw0rd", "p@ssw0rd", "p@ssword", "qwerty", "qwertz", "azerty", "iloveyou", "sunshine", "princess",
        "football", "baseball", "basketball", "superman", "batman", "welcome", "letmein", "admin", "administrator", "changeme",
        "monkey", "dragon", "master", "shadow", "michael", "jennifer", "computer", "internet", "starwars", "pokemon", "samsung",
        "whatever", "trustno", "freedom", "secret", "summer", "winter", "spring", "autumn", "google", "login", "hello", "test",
        "appianway", "appian",
    )

    fun displayName(typed: String, username: String): String =
        typed.trim().replace(WHITESPACE, " ").take(MAX_DISPLAY_NAME_LENGTH).trim().ifEmpty { username }

    private val WHITESPACE = Regex("\\s+")

    private val TOO_COMMON = setOf(
        "password", "password1", "password12", "password123", "passw0rd", "12345678", "123456789", "1234567890",
        "87654321", "11111111", "00000000", "qwertyui", "qwertyuiop", "qwerty123", "1q2w3e4r", "1q2w3e4r5t",
        "iloveyou", "sunshine", "princess", "football", "baseball", "superman", "trustno1", "letmein1",
        "welcome1", "admin123", "administrator", "changeme", "appianway",
    )
}

object MapRules {
    const val MAX_NAME_LENGTH = 1_000
    const val MAX_DESCRIPTION_LENGTH = 100_000
    const val MAX_LAYERS = 1_000
    const val MAX_KEY_ENTRIES = 1_000
    const val MIN_LINE_POINTS = 2
    const val MAX_LINE_POINTS = 10_000
    const val MAX_DEPTH = 16    // json map nesting depth

    // 2: layers may have lines
    const val SCHEMA_VERSION = 2
    const val LINES_SCHEMA_VERSION = 2

    const val MAX_COLOR = 0xFFFFFFFFL

    val ID = Regex("[A-Za-z0-9_-]{1,64}")

    const val MAX_LATITUDE = 90.0
    const val MAX_LONGITUDE = 540.0
}
