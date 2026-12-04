package com.annie.appianway.platform

import androidx.compose.runtime.Composable
import com.annie.appianway.data.KeyValueStore
import com.annie.appianway.geo.toFixed
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.UserAgent
import io.ktor.client.plugins.plugin

enum class HttpPurpose {
    Tiles,

    Api,

    OfflineTiles,

    Sync,
}

interface PlatformServices {
    //map store
    val store: KeyValueStore

    // for now: google maps or apple maps
    val routeAppName: String

    val isOnline: Boolean? get() = null

    val restrictsCrossOriginRequests: Boolean get() = false

    val location: LocationAccess get() = NoLocationAccess

    val localNetwork: LocalNetworkAccess get() = OpenLocalNetwork

    val offlineFiles: FileStore? get() = null

    val backgroundDownloads: BackgroundDownloads get() = BackgroundDownloads.None

    val secrets: SecretStore

    val syncClientName: String

    val hostedAt: String? get() = null

    fun whenConnected(listener: () -> Unit) {}

    fun createHttpClient(purpose: HttpPurpose): HttpClient

    fun closeIdleConnections() {}

    fun openRoute(lat: Double, lon: Double, label: String): Boolean
}

@Composable
expect fun rememberPlatformServices(): PlatformServices

// offline mode
class NetworkOffLimitsException : IllegalStateException("The app is in offline mode and makes no requests")

fun HttpClient.refusingWhen(offLimits: () -> Boolean): HttpClient = apply {
    plugin(HttpSend).intercept { request ->
        if (offLimits()) throw NetworkOffLimitsException()
        execute(request)
    }
}

const val APP_USER_AGENT = "AppianWay/1.0 (Kotlin Multiplatform)"

fun HttpClientConfig<*>.applySharedConfig(userAgent: String?, purpose: HttpPurpose = HttpPurpose.Api) {
    expectSuccess = false
    if (purpose == HttpPurpose.Sync) followRedirects = false
    install(HttpTimeout) {
        requestTimeoutMillis = 20_000
    }
    if (userAgent != null) {
        install(UserAgent) { agent = userAgent }
    }
}

internal fun routeCoordinate(lat: Double, lon: Double): String = "${lat.toFixed(6)},${lon.toFixed(6)}"

internal fun googleDirectionsUrl(lat: Double, lon: Double): String =
    "https://www.google.com/maps/dir/?api=1&destination=${routeCoordinate(lat, lon)}"

internal fun appleDirectionsUrl(lat: Double, lon: Double): String =
    "https://maps.apple.com/?daddr=${routeCoordinate(lat, lon)}&dirflg=d"
