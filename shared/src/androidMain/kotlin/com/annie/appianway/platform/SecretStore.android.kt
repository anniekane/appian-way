package com.annie.appianway.platform

import android.security.KeyStoreException as KeystoreReport
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal interface Seal {
    fun seal(plain: ByteArray): ByteArray
    fun open(sealed: ByteArray): ByteArray?
}

internal class SealedSecretStore(private val directory: File, private val seal: Seal) : SecretStore {

    private fun file(name: String) = File(directory, "$name.bin")

    @Synchronized
    override fun read(name: String): String? {
        val stored = try {
            file(name).readBytes()
        } catch (_: FileNotFoundException) {
            return null
        }
        val opened = if (stored.isEmpty() || stored[0] != SEALED) null else seal.open(stored.copyOfRange(1, stored.size))
        if (opened == null) {
            delete(name)
            return null
        }
        return opened.decodeToString()
    }

    @Synchronized
    override fun write(name: String, value: String) {
        val sealed = seal.seal(value.encodeToByteArray())
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create $directory")
        val fresh = File(directory, "$name.new")
        try {
            FileOutputStream(fresh).use { out ->
                out.write(byteArrayOf(SEALED))
                out.write(sealed)
                out.fd.sync()
            }
            Files.move(fresh.toPath(), file(name).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: IOException) {
            fresh.delete()
            throw e
        }
    }

    @Synchronized
    override fun delete(name: String) {
        file(name).delete()
        File(directory, "$name.new").delete()
    }

    private companion object {
        const val SEALED: Byte = 1
    }
}

internal class KeystoreSeal(private val alias: String = "appianway_secrets") : Seal {

    override fun seal(plain: ByteArray): ByteArray {
        val cipher = try {
            encrypting(existingKey() ?: newKey())
        } catch (failure: Exception) {
            if (KeystoreFailure.of(failure).verdict == KeystoreVerdict.NotTheKeys) throw failure
            keyStore().deleteEntry(alias)
            encrypting(newKey())
        }
        val nonce = cipher.iv
        return byteArrayOf(nonce.size.toByte()) + nonce + cipher.doFinal(plain)
    }

    override fun open(sealed: ByteArray): ByteArray? {
        val nonceLength = sealed.firstOrNull()?.toInt() ?: return null
        if (nonceLength != NONCE_BYTES || sealed.size < 1 + nonceLength + TAG_BITS / 8) return null
        return try {
            val key = existingKey() ?: return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, sealed, 1, nonceLength))
            cipher.doFinal(sealed, 1 + nonceLength, sealed.size - 1 - nonceLength)
        } catch (failure: Exception) {
            if (failure is AEADBadTagException || KeystoreFailure.of(failure).verdict == KeystoreVerdict.KeyGone) null else throw failure
        }
    }

    private fun encrypting(key: SecretKey): Cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key) }

    private fun keyStore(): KeyStore = KeyStore.getInstance(KEY_STORE).apply { load(null) }

    private fun existingKey(): SecretKey? = keyStore().getKey(alias, null) as? SecretKey

    private fun newKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEY_STORE)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEY_STORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
        const val NONCE_BYTES = 12
    }
}

internal enum class KeystoreVerdict {
    KeyGone,
    NotTheKeys,
    Unclear,
}

internal data class KeystoreFailure(
    val permanentlyInvalidated: Boolean = false,
    val unrecoverable: Boolean = false,
    val report: Report? = null,
) {
    data class Report(
        val keyLost: Boolean = false,
        val mayPass: Boolean = false,
        val systemsFault: Boolean = false,
        val needsUnlocking: Boolean = false,
    )

    val verdict: KeystoreVerdict
        get() = when {
            permanentlyInvalidated || report?.keyLost == true -> KeystoreVerdict.KeyGone
            report == null -> if (unrecoverable) KeystoreVerdict.KeyGone else KeystoreVerdict.NotTheKeys
            report.mayPass || report.systemsFault || report.needsUnlocking -> KeystoreVerdict.NotTheKeys
            else -> KeystoreVerdict.Unclear
        }

    companion object {
        fun of(failure: Throwable): KeystoreFailure {
            val chain = generateSequence(failure) { it.cause }.take(MAX_CAUSES).toList()
            val report = chain.firstNotNullOfOrNull { it as? KeystoreReport }
            return KeystoreFailure(
                permanentlyInvalidated = chain.any { it is KeyPermanentlyInvalidatedException },
                unrecoverable = chain.any { it is UnrecoverableKeyException },
                report = report?.let {
                    Report(
                        keyLost = it.numericErrorCode == KeystoreReport.ERROR_KEY_DOES_NOT_EXIST || it.numericErrorCode == KeystoreReport.ERROR_KEY_CORRUPTED,
                        mayPass = it.isTransientFailure,
                        systemsFault = it.isSystemError,
                        needsUnlocking = it.requiresUserAuthentication(),
                    )
                },
            )
        }

        private const val MAX_CAUSES = 8
    }
}
