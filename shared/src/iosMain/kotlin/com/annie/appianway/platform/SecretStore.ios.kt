@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.annie.appianway.platform

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.create
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.errSecItemNotFound
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleWhenUnlockedThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData
import platform.darwin.OSStatus
import platform.posix.memcpy

internal class KeychainSecretStore : SecretStore {

    override fun read(name: String): String? = keychainRead(name)

    override fun write(name: String, value: String) {
        if (!keychainWrite(name, value)) throw IllegalStateException("The Keychain did not take it")
    }

    override fun delete(name: String) {
        keychainDelete(name)
    }

    private fun keychainRead(name: String): String? = memScoped {
        val found = alloc<CFTypeRefVar>()
        val status = withQuery(name, kSecReturnData to kCFBooleanTrue, kSecMatchLimit to kSecMatchLimitOne) { SecItemCopyMatching(it, found.ptr) }
        if (status == errSecItemNotFound) return null
        if (status != errSecSuccess) throw IllegalStateException("The Keychain cannot be read: ($status)")
        val data = CFBridgingRelease(found.value) as? NSData ?: return null
        val bytes = ByteArray(data.length.toInt())
        if (bytes.isNotEmpty()) bytes.usePinned { pinned -> memcpy(pinned.addressOf(0), data.bytes, data.length) }
        bytes.decodeToString().takeIf { it.isNotEmpty() }
    }

    private fun keychainWrite(name: String, value: String): Boolean {
        keychainDelete(name)
        val bytes = value.encodeToByteArray()
        if (bytes.isEmpty()) return true
        val data = bytes.usePinned { pinned -> NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong()) }
        val held = CFBridgingRetain(data)
        try {
            return withQuery(name, kSecValueData to held, kSecAttrAccessible to kSecAttrAccessibleWhenUnlockedThisDeviceOnly) { SecItemAdd(it, null) } == errSecSuccess
        } finally {
            CFBridgingRelease(held)
        }
    }

    private fun keychainDelete(name: String) {
        withQuery(name) { SecItemDelete(it) }
    }

    private inline fun withQuery(name: String, vararg more: Pair<CFStringRef?, CFTypeRef?>, operation: (CFDictionaryRef?) -> OSStatus): OSStatus {
        val service = CFBridgingRetain(SERVICE)
        val account = CFBridgingRetain(name)
        val query = CFDictionaryCreateMutable(null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
        try {
            CFDictionaryAddValue(query, kSecClass, kSecClassGenericPassword)
            CFDictionaryAddValue(query, kSecAttrService, service)
            CFDictionaryAddValue(query, kSecAttrAccount, account)
            for ((key, value) in more) CFDictionaryAddValue(query, key, value)
            return operation(query)
        } finally {
            if (query != null) CFRelease(query)
            CFBridgingRelease(service)
            CFBridgingRelease(account)
        }
    }

    private companion object {
        const val SERVICE = "com.annie.appianway.server"
    }
}
