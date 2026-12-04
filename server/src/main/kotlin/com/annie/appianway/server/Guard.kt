package com.annie.appianway.server

import java.net.Inet6Address
import java.net.InetAddress

// Throttle: slows down guessing of passwords, setup keys
internal class Throttle(
    private val clock: () -> Long = System::currentTimeMillis,
    private val limit: Int = 10,
    private val windowMillis: Long = 15L * 60 * 1000,
) {
    private val attempts = LinkedHashMap<String, ArrayDeque<Long>>(16, 0.75f, true)

    @Synchronized
    fun begin(key: String): Boolean {
        val now = clock()
        val times = attempts.getOrPut(key) { ArrayDeque() }
        forget(times, now)
        if (times.size >= limit) return false
        times.addLast(now)
        makeRoom(now)
        return true
    }

    @Synchronized
    fun blocked(key: String): Boolean {
        val times = attempts[key] ?: return false
        forget(times, clock())
        if (times.isEmpty()) attempts.remove(key)
        return times.size >= limit
    }

    @Synchronized
    fun undo(key: String) {
        val times = attempts[key] ?: return
        times.removeLastOrNull()
        if (times.isEmpty()) attempts.remove(key)
    }

    @Synchronized
    fun succeeded(key: String) {
        attempts.remove(key)
    }

    private fun forget(times: ArrayDeque<Long>, now: Long) {
        val cutoff = now - windowMillis
        while (times.isNotEmpty() && times.first() < cutoff) times.removeFirst()
    }

    private fun makeRoom(now: Long) {
        if (attempts.size <= MAX_KEYS) return
        val cutoff = now - windowMillis
        attempts.values.removeAll { times -> times.isEmpty() || times.last() < cutoff }
        val oldest = attempts.keys.iterator()
        while (attempts.size > MAX_KEYS && oldest.hasNext()) {
            oldest.next()
            oldest.remove()
        }
    }

    private companion object {
        const val MAX_KEYS = 100_000
    }
}

// SignInGuard: attempts counted per address and per account, per account from unknown devices, per known device
internal class SignInGuard(clock: () -> Long = System::currentTimeMillis) {
    private val places = Throttle(clock, limit = PER_PLACE)
    private val strangers = Throttle(clock, limit = STRANGERS)

    fun attempt(username: String, place: String, knownDevice: String?): Attempt = Attempt(username, place, knownDevice)

    inner class Attempt internal constructor(private val username: String, place: String, private val knownDevice: String?) {
        private val own = if (knownDevice != null) "device:$knownDevice" else "from:$place|$username"

        fun begin(): Boolean {
            if (!places.begin(own)) return false
            if (knownDevice == null && !strangers.begin(username)) {
                places.undo(own)
                return false
            }
            return true
        }

        fun succeeded() {
            places.succeeded(own)
            if (knownDevice == null) strangers.undo(username)
        }
    }

    companion object {
        const val PER_PLACE = 10
        const val STRANGERS = 30
    }
}

internal fun placeOf(host: String): String {
    val literal = host.removePrefix("[").substringBefore(']').substringBefore('%')
    if (literal.count { it == ':' } < 2 || !literal.all { it in IPV6_CHARACTERS }) return host.take(MAX_PLACE_LENGTH)
    return try {
        val address = InetAddress.getByName("[$literal]")
        if (address is Inet6Address) address.address.take(8).joinToString("") { "%02x".format(it) } + "::/64" else address.hostAddress
    } catch (_: Exception) {
        host.take(MAX_PLACE_LENGTH)
    }
}

private const val IPV6_CHARACTERS = "0123456789abcdefABCDEF:."

private const val MAX_PLACE_LENGTH = 64
