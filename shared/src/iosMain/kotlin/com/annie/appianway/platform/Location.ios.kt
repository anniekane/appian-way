@file:OptIn(ExperimentalForeignApi::class)

package com.annie.appianway.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import platform.CoreLocation.CLDeviceOrientationLandscapeLeft
import platform.CoreLocation.CLDeviceOrientationLandscapeRight
import platform.CoreLocation.CLDeviceOrientationPortrait
import platform.CoreLocation.CLDeviceOrientationPortraitUpsideDown
import platform.CoreLocation.CLHeading
import platform.CoreLocation.CLLocation
import platform.CoreLocation.CLLocationManager
import platform.CoreLocation.CLLocationManagerDelegateProtocol
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedAlways
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedWhenInUse
import platform.CoreLocation.kCLAuthorizationStatusNotDetermined
import platform.CoreLocation.kCLLocationAccuracyBest
import platform.Foundation.NSError
import platform.Foundation.NSURL
import platform.Foundation.timeIntervalSinceNow
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.UIKit.UIInterfaceOrientationLandscapeLeft
import platform.UIKit.UIInterfaceOrientationLandscapeRight
import platform.UIKit.UIInterfaceOrientationPortraitUpsideDown
import platform.UIKit.UIWindowScene
import platform.darwin.NSObject

@Composable
actual fun rememberLocationPermissionRequest(onAnswer: (PermissionAnswer) -> Unit): () -> Unit {
    val callback by rememberUpdatedState(onAnswer)
    return remember { { IosLocationAccess.requestPermission { callback(it) } } }
}

internal object IosLocationAccess : LocationAccess {

    private val delegate = Delegate()

    private val manager: CLLocationManager by lazy {
        CLLocationManager().also {
            it.delegate = delegate
            it.desiredAccuracy = kCLLocationAccuracyBest
            it.pausesLocationUpdatesAutomatically = false
        }
    }

    private var pendingAnswer: ((PermissionAnswer) -> Unit)? = null
    private val fixListeners = mutableListOf<(UserLocation) -> Unit>()
    private val headingListeners = mutableListOf<(Float?) -> Unit>()

    override val supported: Boolean get() = true

    override fun isPermitted(): Boolean {
        val status = manager.authorizationStatus
        return status == kCLAuthorizationStatusAuthorizedWhenInUse || status == kCLAuthorizationStatusAuthorizedAlways
    }

    fun requestPermission(onAnswer: (PermissionAnswer) -> Unit) {
        when {
            isPermitted() -> onAnswer(PermissionAnswer.Granted)
            manager.authorizationStatus == kCLAuthorizationStatusNotDetermined -> {
                pendingAnswer = onAnswer
                manager.requestWhenInUseAuthorization()
            }
            else -> onAnswer(PermissionAnswer.Denied(canAskAgain = false))
        }
    }

    private fun authorizationChanged() {
        if (manager.authorizationStatus == kCLAuthorizationStatusNotDetermined) return
        val answer = pendingAnswer ?: return
        pendingAnswer = null
        answer(if (isPermitted()) PermissionAnswer.Granted else PermissionAnswer.Denied(canAskAgain = false))
    }

    private fun located(fix: CLLocation) {
        if (-fix.timestamp.timeIntervalSinceNow > MAX_KNOWN_AGE_SECONDS) return
        val accuracy = fix.horizontalAccuracy
        if (accuracy < 0) return // coord is invalid
        val (lat, lon) = fix.coordinate.useContents { latitude to longitude }
        val location = UserLocation(lat, lon, accuracy)
        for (listener in fixListeners.toList()) listener(location)
    }

    override fun updates(): Flow<UserLocation> = callbackFlow {
        val listener: (UserLocation) -> Unit = { trySend(it) }
        fixListeners += listener
        if (fixListeners.size == 1) manager.startUpdatingLocation()
        awaitClose {
            fixListeners -= listener
            if (fixListeners.isEmpty()) manager.stopUpdatingLocation()
        }
    }.conflate()

    private fun followScreen(): Boolean {
        val scene = UIApplication.sharedApplication.connectedScenes.firstOrNull { it is UIWindowScene } as? UIWindowScene ?: return false
        val reference = when (scene.interfaceOrientation) {
            UIInterfaceOrientationLandscapeLeft -> CLDeviceOrientationLandscapeRight
            UIInterfaceOrientationLandscapeRight -> CLDeviceOrientationLandscapeLeft
            UIInterfaceOrientationPortraitUpsideDown -> CLDeviceOrientationPortraitUpsideDown
            else -> CLDeviceOrientationPortrait
        }
        if (manager.headingOrientation == reference) return false
        manager.headingOrientation = reference
        return true
    }

    private fun restartHeadings() {
        manager.stopUpdatingHeading()
        manager.startUpdatingHeading()
    }

    private fun turned(heading: CLHeading) {
        if (headingListeners.isEmpty()) return
        if (followScreen()) {
            restartHeadings()
            return
        }
        val direction: Float? = if (heading.headingAccuracy < 0) {
            null
        } else {
            val degrees = (if (heading.trueHeading >= 0) heading.trueHeading else heading.magneticHeading).toFloat()
            when {
                degrees >= 0f && degrees < 360f -> degrees
                degrees == 360f -> 0f
                else -> null
            }
        }
        for (listener in headingListeners.toList()) listener(direction)
    }

    override fun headings(): Flow<Float?> = callbackFlow {
        if (!CLLocationManager.headingAvailable()) {
            close()
            return@callbackFlow
        }
        val listener: (Float?) -> Unit = { trySend(it) }
        headingListeners += listener
        if (headingListeners.size == 1) {
            manager.headingFilter = LEAST_TURN_DEGREES
            followScreen()
            manager.startUpdatingHeading()
        } else {
            restartHeadings()
        }
        launch {
            while (true) {
                delay(SCREEN_CHECK_MILLIS)
                if (followScreen()) restartHeadings()
            }
        }
        awaitClose {
            headingListeners -= listener
            if (headingListeners.isEmpty()) manager.stopUpdatingHeading()
        }
    }.conflate()

    override fun openSystemSettings() {
        val url = NSURL.URLWithString(UIApplicationOpenSettingsURLString) ?: return
        UIApplication.sharedApplication.openURL(url, options = emptyMap<Any?, Any>(), completionHandler = null)
    }

    private class Delegate : NSObject(), CLLocationManagerDelegateProtocol {
        override fun locationManager(manager: CLLocationManager, didUpdateLocations: List<*>) {
            (didUpdateLocations.lastOrNull() as? CLLocation)?.let(::located)
        }

        override fun locationManager(manager: CLLocationManager, didUpdateHeading: CLHeading) = turned(didUpdateHeading)

        override fun locationManager(manager: CLLocationManager, didFailWithError: NSError) {
            // no pos yet
        }

        override fun locationManagerDidChangeAuthorization(manager: CLLocationManager) = authorizationChanged()
    }

    private const val MAX_KNOWN_AGE_SECONDS = 120.0

    private const val LEAST_TURN_DEGREES = 1.0

    private const val SCREEN_CHECK_MILLIS = 500L
}
