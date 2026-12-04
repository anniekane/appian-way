@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.annie.appianway.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.annie.appianway.data.InMemoryKeyValueStore
import com.annie.appianway.data.KeyValueStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSURLCache
import platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData
import platform.Foundation.NSURLRequestReturnCacheDataElseLoad
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile
import platform.Network.nw_path_get_status
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Network.nw_path_monitor_t
import platform.Network.nw_path_status_satisfied
import platform.UIKit.UIApplication
import platform.UIKit.UIDevice
import platform.darwin.dispatch_get_main_queue

@Composable
actual fun rememberPlatformServices(): PlatformServices = remember { IosPlatformServices }

private object IosPlatformServices : PlatformServices {

    private val dataDirectory: String? by lazy {
        (NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true).firstOrNull() as? String)
            ?.let { "$it/AppianWay" }
    }

    override val store: KeyValueStore by lazy {
        dataDirectory?.let { FileKeyValueStore(it) } ?: InMemoryKeyValueStore()
    }

    override val routeAppName: String = "Apple Maps"

    override val location: LocationAccess get() = IosLocationAccess

    override val offlineFiles: FileStore? by lazy { dataDirectory?.let { DirectoryFileStore("$it/offline_tiles") } }

    override val backgroundDownloads: BackgroundDownloads get() = GraceBackedDownloads

    override val secrets: SecretStore by lazy { KeychainSecretStore() }

    override val syncClientName: String by lazy { "${UIDevice.currentDevice.model} - iOS app" }

    private var networkMonitor: nw_path_monitor_t = null

    private var connected: Boolean? = null

    override val isOnline: Boolean? get() = connected

    override fun whenConnected(listener: () -> Unit) {
        val monitor = nw_path_monitor_create()
        nw_path_monitor_set_update_handler(monitor) { path ->
            val satisfied = nw_path_get_status(path) == nw_path_status_satisfied
            connected = satisfied
            if (satisfied) listener()
        }
        nw_path_monitor_set_queue(monitor, dispatch_get_main_queue())
        nw_path_monitor_start(monitor)
        networkMonitor = monitor
    }

    override fun createHttpClient(purpose: HttpPurpose): HttpClient = HttpClient(Darwin) {
        applySharedConfig(APP_USER_AGENT, purpose)
        engine {
            configureSession {
                if (purpose == HttpPurpose.Tiles) {
                    setURLCache(
                        NSURLCache(
                            memoryCapacity = 16uL * 1024uL * 1024uL,
                            diskCapacity = 256uL * 1024uL * 1024uL,
                            diskPath = "appianway_map_tiles",
                        ),
                    )
                    setRequestCachePolicy(NSURLRequestReturnCacheDataElseLoad)
                }
                if (purpose == HttpPurpose.OfflineTiles) {
                    setURLCache(null)
                    setRequestCachePolicy(NSURLRequestReloadIgnoringLocalCacheData)
                }
            }
        }
    }

    override fun openRoute(lat: Double, lon: Double, label: String): Boolean {
        val url = NSURL.URLWithString(appleDirectionsUrl(lat, lon)) ?: return false
        UIApplication.sharedApplication.openURL(url, options = emptyMap<Any?, Any>(), completionHandler = null)
        return true
    }
}

private class FileKeyValueStore(private val directory: String) : KeyValueStore {
    private val fileManager = NSFileManager.defaultManager

    private fun path(key: String) = "$directory/$key$EXTENSION"

    override fun read(key: String): String? =
        NSString.stringWithContentsOfFile(path(key), encoding = NSUTF8StringEncoding, error = null)

    override fun write(key: String, value: String) {
        fileManager.createDirectoryAtPath(directory, withIntermediateDirectories = true, attributes = null, error = null)
        val ok = NSString.create(string = value)
            .writeToFile(path(key), atomically = true, encoding = NSUTF8StringEncoding, error = null)
        if (!ok) throw IllegalStateException("Could not write ${path(key)}")
    }

    override fun delete(key: String) {
        fileManager.removeItemAtPath(path(key), error = null)
    }

    override fun keys(): List<String> =
        fileManager.contentsOfDirectoryAtPath(directory, error = null)
            ?.mapNotNull { (it as? String)?.takeIf { name -> name.endsWith(EXTENSION) }?.removeSuffix(EXTENSION) }
            ?: emptyList()

    private companion object {
        const val EXTENSION = ".json"
    }
}
