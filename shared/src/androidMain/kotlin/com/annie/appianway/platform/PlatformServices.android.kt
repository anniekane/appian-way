package com.annie.appianway.platform

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.annie.appianway.AppGraph
import com.annie.appianway.data.KeyValueStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit
import okhttp3.Cache
import okhttp3.ConnectionPool

@Composable
actual fun rememberPlatformServices(): PlatformServices {
    val context = LocalContext.current.applicationContext
    return remember(context) { AndroidPlatformServices(context) }
}

internal fun appGraphFor(context: Context): AppGraph = AppGraph.get(AndroidPlatformServices(context.applicationContext))

private class AndroidPlatformServices(private val context: Context) : PlatformServices {

    override val store: KeyValueStore by lazy { FileKeyValueStore(File(context.filesDir, "appianway")) }

    override val routeAppName: String = "Google Maps"

    override val location: LocationAccess by lazy { AndroidLocationAccess(context) }

    override val localNetwork: LocalNetworkAccess by lazy { AndroidLocalNetworkAccess(context) }

    override val offlineFiles: FileStore by lazy { DirectoryFileStore(File(context.noBackupFilesDir, "offline_tiles")) }

    override val backgroundDownloads: BackgroundDownloads by lazy { ServiceBackedDownloads(context) }

    override val secrets: SecretStore by lazy { SealedSecretStore(File(context.noBackupFilesDir, "secrets"), KeystoreSeal()) }

    override val syncClientName: String by lazy {
        val maker = Build.MANUFACTURER.orEmpty().trim().replaceFirstChar { it.uppercase() }
        val model = Build.MODEL.orEmpty().trim()
        val device = if (maker.isEmpty() || model.startsWith(maker, ignoreCase = true)) model else "$maker $model"
        if (device.isEmpty()) "Android app" else "$device - Android app"
    }

    override val isOnline: Boolean?
        get() {
            val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return null
            return try {
                val network = connectivity.activeNetwork ?: return false
                val can = connectivity.getNetworkCapabilities(network) ?: return false
                can.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && can.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            } catch (_: RuntimeException) {
                null
            }
        }

    override fun whenConnected(listener: () -> Unit) {
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return
        val told = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = listener()
        }
        try {
            connectivity.registerDefaultNetworkCallback(told, Handler(Looper.getMainLooper()))
        } catch (_: RuntimeException) {
            // pass
        }
    }

    private val connections = ConnectionPool()

    override fun closeIdleConnections() = connections.evictAll()

    override fun createHttpClient(purpose: HttpPurpose): HttpClient = HttpClient(OkHttp) {
        applySharedConfig(APP_USER_AGENT, purpose)
        engine {
            config {
                connectionPool(connections)
                connectTimeout(10, TimeUnit.SECONDS)
                if (purpose == HttpPurpose.Tiles) {
                    cache(Cache(File(context.cacheDir, "map_tiles"), TILE_CACHE_BYTES))
                    addNetworkInterceptor { chain ->
                        val response = chain.proceed(chain.request())
                        if (response.isSuccessful && response.cacheControl.maxAgeSeconds < MIN_TILE_AGE_SECONDS) {
                            response.newBuilder()
                                .removeHeader("Pragma")
                                .removeHeader("Expires")
                                .header("Cache-Control", "public, max-age=$MIN_TILE_AGE_SECONDS")
                                .build()
                        } else {
                            response
                        }
                    }
                }
            }
        }
    }

    override fun openRoute(lat: Double, lon: Double, label: String): Boolean {
        val directions = Uri.parse(googleDirectionsUrl(lat, lon))
        val attempts = listOf(
            Intent(Intent.ACTION_VIEW, directions).setPackage("com.google.android.apps.maps"),
            Intent(Intent.ACTION_VIEW, directions),
            Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${routeCoordinate(lat, lon)}(${Uri.encode(label)})")),
        )
        for (intent in attempts) {
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return true
            } catch (_: ActivityNotFoundException) {
                // try the next option
            } catch (_: SecurityException) {
                // try the next option
            }
        }
        return false
    }

    private companion object {
        const val TILE_CACHE_BYTES = 256L * 1024 * 1024
        const val MIN_TILE_AGE_SECONDS = 7 * 24 * 60 * 60
    }
}

private class FileKeyValueStore(private val directory: File) : KeyValueStore {

    private fun file(key: String) = File(directory, "$key$EXTENSION")

    private fun fresh(key: String) = File(directory, "$key$EXTENSION.new")

    @Synchronized
    override fun read(key: String): String? = try {
        file(key).readBytes().decodeToString()
    } catch (_: IOException) {
        null
    }

    @Synchronized
    override fun write(key: String, value: String) {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create $directory")
        val fresh = fresh(key)
        try {
            FileOutputStream(fresh).use { out ->
                out.write(value.encodeToByteArray())
                out.fd.sync()
            }
            Files.move(fresh.toPath(), file(key).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: IOException) {
            fresh.delete()
            throw e
        }
    }

    @Synchronized
    override fun delete(key: String) {
        file(key).delete()
        fresh(key).delete()
    }

    @Synchronized
    override fun keys(): List<String> =
        directory.list()?.filter { it.endsWith(EXTENSION) }?.map { it.removeSuffix(EXTENSION) } ?: emptyList()

    private companion object {
        const val EXTENSION = ".json"
    }
}
