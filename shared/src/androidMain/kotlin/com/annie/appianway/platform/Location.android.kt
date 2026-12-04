package com.annie.appianway.platform

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

// to put your own location marker on the map
private val LOCATION_PERMISSIONS = arrayOf(
    Manifest.permission.ACCESS_FINE_LOCATION,
    Manifest.permission.ACCESS_COARSE_LOCATION,
)

@Composable
actual fun rememberLocationPermissionRequest(onAnswer: (PermissionAnswer) -> Unit): () -> Unit {
    val activity = LocalActivity.current
    val callback by rememberUpdatedState(onAnswer)
    val question = remember(activity) { PermissionQuestion(activity, LOCATION_PERMISSIONS) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        callback(
            when {
                result.values.any { it } -> PermissionAnswer.Granted
                result.isEmpty() -> PermissionAnswer.Denied(canAskAgain = true)
                else -> PermissionAnswer.Denied(canAskAgain = question.canAskAgain())
            },
        )
    }
    return remember(launcher, question) {
        {
            question.asking()
            launcher.launch(LOCATION_PERMISSIONS)
        }
    }
}

internal class AndroidLocationAccess(private val context: Context) : LocationAccess {

    private val manager: LocationManager? by lazy { context.getSystemService(LocationManager::class.java) }

    private val compass = AndroidCompass(context)

    override val supported: Boolean get() = manager != null

    override fun isPermitted(): Boolean =
        LOCATION_PERMISSIONS.any { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    override fun isDeviceLocationOn(): Boolean = manager?.isLocationEnabled != false

    @SuppressLint("MissingPermission") 
    override fun updates(): Flow<UserLocation> = callbackFlow {
        val manager = manager
        if (manager == null) {
            close()
            return@callbackFlow
        }
        val precise = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val providers = if (manager.hasProvider(LocationManager.FUSED_PROVIDER)) {
            listOf(LocationManager.FUSED_PROVIDER)
        } else {
            listOfNotNull(
                LocationManager.GPS_PROVIDER.takeIf { precise && manager.hasProvider(it) },
                LocationManager.NETWORK_PROVIDER.takeIf { manager.hasProvider(it) },
            )
        }

        var lastSatelliteFix = -1L
        val listener = LocationListener { fix ->
            if (fix.provider == LocationManager.GPS_PROVIDER) {
                lastSatelliteFix = fix.elapsedRealtimeNanos
            } else if (providers.size > 1 && lastSatelliteFix >= 0 && fix.elapsedRealtimeNanos - lastSatelliteFix < PREFER_SATELLITES_NANOS) {
                return@LocationListener
            }
            compass.isAt(fix)
            trySend(fix.toUserLocation())
        }

        try {
            val now = SystemClock.elapsedRealtimeNanos()
            providers.mapNotNull { manager.getLastKnownLocation(it) }
                .filter { now - it.elapsedRealtimeNanos <= MAX_KNOWN_AGE_NANOS }
                .maxByOrNull { it.elapsedRealtimeNanos }
                ?.let {
                    compass.isAt(it)
                    trySend(it.toUserLocation())
                }

            val request = LocationRequest.Builder(UPDATE_INTERVAL_MILLIS)
                .setQuality(LocationRequest.QUALITY_HIGH_ACCURACY)
                .setMinUpdateIntervalMillis(MIN_UPDATE_INTERVAL_MILLIS)
                .build()
            for (provider in providers) manager.requestLocationUpdates(provider, request, context.mainExecutor, listener)
        } catch (e: SecurityException) {
            manager.removeUpdates(listener)
            close(e)
            return@callbackFlow
        } catch (e: IllegalArgumentException) {
            manager.removeUpdates(listener)
            close(e)
            return@callbackFlow
        }
        awaitClose { manager.removeUpdates(listener) }
    }.conflate()

    override fun headings(): Flow<Float?> = compass.headings()

    override fun openSystemSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            // doesn't exist on this device
        }
    }

    private fun Location.toUserLocation() =
        UserLocation(lat = latitude, lon = longitude, accuracyMeters = if (hasAccuracy()) accuracy.toDouble() else null)

    private companion object {
        const val UPDATE_INTERVAL_MILLIS = 2_000L

        const val MIN_UPDATE_INTERVAL_MILLIS = 1_000L

        const val MAX_KNOWN_AGE_NANOS = 120_000_000_000L

        const val PREFER_SATELLITES_NANOS = 10_000_000_000L
    }
}
