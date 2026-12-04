@file:OptIn(ExperimentalWasmJsInterop::class)

package com.annie.appianway.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.annie.appianway.data.InMemoryKeyValueStore
import com.annie.appianway.data.KeyValueStore
import io.ktor.client.HttpClient
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

private external interface BrowserStorage : JsAny {
    val length: Int
    fun key(index: Int): String?
    fun getItem(key: String): String?
    fun setItem(key: String, value: String)
    fun removeItem(key: String)
}

private external interface BrowserNavigator : JsAny {
    val userAgent: String
    val onLine: Boolean
}

private external interface BrowserLocation : JsAny {
    val protocol: String
    val origin: String
    val pathname: String
}

private external interface BrowserWindow : JsAny {
    val localStorage: BrowserStorage
    val navigator: BrowserNavigator
    val location: BrowserLocation
    fun open(url: String, target: String): JsAny?
    fun addEventListener(type: String, listener: () -> Unit)
}

private external val window: BrowserWindow

@Composable
actual fun rememberPlatformServices(): PlatformServices = remember { WebPlatformServices }

private object WebPlatformServices : PlatformServices {

    private val isApplePlatform: Boolean by lazy {
        try {
            val agent = window.navigator.userAgent
            agent.contains("iPhone") || agent.contains("iPad") || agent.contains("iPod") || agent.contains("Macintosh")
        } catch (_: Throwable) {
            false
        }
    }

    override val store: KeyValueStore by lazy {
        try {
            val storage = window.localStorage
            storage.setItem(PROBE_KEY, "1")
            storage.removeItem(PROBE_KEY)
            LocalStorageStore(storage)
        } catch (_: Throwable) {
            InMemoryKeyValueStore()
        }
    }

    override val routeAppName: String get() = if (isApplePlatform) "Apple Maps" else "Google Maps"

    override val isOnline: Boolean?
        get() = try {
            window.navigator.onLine
        } catch (_: Throwable) {
            null
        }

    override val restrictsCrossOriginRequests: Boolean get() = true

    override val secrets: SecretStore = InMemorySecretStore()

    override val syncClientName: String by lazy {
        val agent = try {
            window.navigator.userAgent
        } catch (_: Throwable) {
            ""
        }
        // keep this in order lol
        val browser = when {
            "Edg/" in agent || "EdgA/" in agent || "EdgiOS/" in agent -> "Edge"
            "OPR/" in agent -> "Opera"
            "Firefox/" in agent || "FxiOS/" in agent -> "Firefox"
            "Chrome/" in agent || "CriOS/" in agent -> "Chrome"
            "Safari/" in agent -> "Safari"
            else -> "A browser"
        }
        val system = when {
            "iPhone" in agent -> "iPhone"
            "iPad" in agent -> "iPad"
            "Android" in agent -> "Android"
            "Windows" in agent -> "Windows"
            "CrOS" in agent -> "ChromeOS"
            "Macintosh" in agent || "Mac OS" in agent -> "Mac"
            "Linux" in agent -> "Linux"
            else -> null
        }
        (if (system == null) browser else "$browser on $system") + " - website"
    }

    override fun whenConnected(listener: () -> Unit) {
        try {
            window.addEventListener("online", listener)
        } catch (_: Throwable) {
            // bleh
        }
    }

    override val hostedAt: String? by lazy {
        try {
            val location = window.location
            if (location.protocol != "http:" && location.protocol != "https:") null
            else location.origin + location.pathname.substringBeforeLast('/', "")
        } catch (_: Throwable) {
            null
        }
    }

    override fun createHttpClient(purpose: HttpPurpose): HttpClient = HttpClient { applySharedConfig(userAgent = null, purpose = purpose) }

    override fun openRoute(lat: Double, lon: Double, label: String): Boolean {
        val url = if (isApplePlatform) appleDirectionsUrl(lat, lon) else googleDirectionsUrl(lat, lon)
        return try {
            window.open(url, "_blank") != null
        } catch (_: Throwable) {
            false
        }
    }

    private const val PROBE_KEY = "appianway:probe"
}

private class LocalStorageStore(private val storage: BrowserStorage) : KeyValueStore {
    override fun read(key: String): String? = storage.getItem(PREFIX + key)

    override fun write(key: String, value: String) {
        try {
            storage.setItem(PREFIX + key, value)
        } catch (e: Throwable) {
            throw IllegalStateException("This browser's storage for the site is full; the change could not be saved.")
        }
    }

    override fun delete(key: String) = storage.removeItem(PREFIX + key)

    override fun keys(): List<String> {
        val result = ArrayList<String>()
        for (i in 0 until storage.length) {
            val name = storage.key(i) ?: continue
            if (name.startsWith(PREFIX)) result += name.removePrefix(PREFIX)
        }
        return result
    }

    private companion object {
        const val PREFIX = "appianway:"
    }
}
