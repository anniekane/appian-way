package com.annie.appianway.server

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

internal data class HashCost(val memoryKiB: Int = 19_456, val iterations: Int = 2, val parallelism: Int = 1)

internal class PasswordHasher(private val cost: HashCost = HashCost(), private val random: SecureRandom = SecureRandom()) {

    fun hash(password: String): String {
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val hash = argon2id(password, salt, cost, HASH_BYTES)
        return "\$argon2id\$v=$VERSION\$m=${cost.memoryKiB},t=${cost.iterations},p=${cost.parallelism}\$${encode(salt)}\$${encode(hash)}"
    }

    fun verify(password: String, stored: String): Boolean {
        val parsed = parse(stored) ?: return false
        val candidate = argon2id(password, parsed.salt, parsed.cost, parsed.hash.size)
        return MessageDigest.isEqual(candidate, parsed.hash)
    }

    fun needsRehash(stored: String): Boolean = parse(stored)?.cost != cost

    private class Parsed(val cost: HashCost, val salt: ByteArray, val hash: ByteArray)

    private fun parse(stored: String): Parsed? {
        val parts = stored.split('$')
        if (parts.size != 6 || parts[0].isNotEmpty() || parts[1] != "argon2id" || parts[2] != "v=$VERSION") return null
        val settings = parts[3].split(',').mapNotNull { setting ->
            val name = setting.substringBefore('=', "")
            setting.substringAfter('=', "").toIntOrNull()?.let { name to it }
        }.toMap()
        val cost = HashCost(
            memoryKiB = settings["m"] ?: return null,
            iterations = settings["t"] ?: return null,
            parallelism = settings["p"] ?: return null,
        )
        if (cost.memoryKiB !in 8..MAX_MEMORY_KIB || cost.iterations !in 1..MAX_ITERATIONS || cost.parallelism !in 1..MAX_PARALLELISM) return null
        return try {
            val salt = Base64.getDecoder().decode(parts[4])
            val hash = Base64.getDecoder().decode(parts[5])
            if (salt.size < 8 || hash.size < 16) null else Parsed(cost, salt, hash)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun argon2id(password: String, salt: ByteArray, cost: HashCost, length: Int): ByteArray {
        val parameters = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withMemoryAsKB(cost.memoryKiB)
            .withIterations(cost.iterations)
            .withParallelism(cost.parallelism)
            .withSalt(salt)
            .build()
        val generator = Argon2BytesGenerator()
        generator.init(parameters)
        val hash = ByteArray(length)
        generator.generateBytes(password.toByteArray(Charsets.UTF_8), hash)
        return hash
    }

    private fun encode(bytes: ByteArray): String = Base64.getEncoder().withoutPadding().encodeToString(bytes)

    private companion object {
        const val VERSION = 19
        const val SALT_BYTES = 16
        const val HASH_BYTES = 32
        const val MAX_MEMORY_KIB = 1_048_576
        const val MAX_ITERATIONS = 20
        const val MAX_PARALLELISM = 16
    }
}
