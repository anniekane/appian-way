package com.annie.appianway.server

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

// ChangeHub: long-poll notifications that an account's map list changed
internal class ChangeHub(random: SecureRandom = SecureRandom()) {

    private val epoch: String = java.lang.Long.toHexString(random.nextLong())
    private val counters = ConcurrentHashMap<String, MutableStateFlow<Long>>()

    private val waiting = ConcurrentHashMap<String, AtomicInteger>()

    private fun counter(userId: String): MutableStateFlow<Long> = counters.computeIfAbsent(userId) { MutableStateFlow(0L) }

    private fun token(count: Long): String = "$epoch-$count"

    //token for [userId]'s map list
    fun token(userId: String): String = token(counter(userId).value)

    //called after any changes to what the account sees
    fun changedFor(userIds: Collection<String>) {
        for (userId in userIds) counter(userId).update { it + 1 }
    }

    //waits for a change since [since] and returns the current token
    suspend fun await(userId: String, since: String?, waitSeconds: Int): String {
        val counter = counter(userId)
        if (waitSeconds > 0) {
            val open = waiting.computeIfAbsent(userId) { AtomicInteger() }
            if (open.incrementAndGet() <= MAX_WAITING_PER_ACCOUNT) {
                try {
                    withTimeoutOrNull(waitSeconds * 1000L) { counter.first { token(it) != since } }
                } finally {
                    open.decrementAndGet()
                }
            } else {
                open.decrementAndGet()
            }
        }
        return token(counter.value)
    }

    private companion object {
        const val MAX_WAITING_PER_ACCOUNT = 32
    }
}
