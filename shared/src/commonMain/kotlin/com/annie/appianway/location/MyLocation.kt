package com.annie.appianway.location

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.annie.appianway.AppSettings
import com.annie.appianway.platform.LocationAccess
import com.annie.appianway.platform.PermissionAnswer
import com.annie.appianway.platform.UserLocation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

// Directional "you are here" marker
@Stable
class MyLocation(private val access: LocationAccess, private val settings: AppSettings) {

    val available: Boolean get() = access.supported

    private var permitted by mutableStateOf(access.supported && access.isPermitted())

    val enabled: Boolean get() = available && settings.showMyLocation && permitted

    var location: UserLocation? by mutableStateOf(null)
        private set

    var stale: Boolean by mutableStateOf(false)
        private set

    var heading: Float? by mutableStateOf(null)
        private set

    var blocked: Boolean by mutableStateOf(false)
        private set

    var permissionRequestPending: Boolean by mutableStateOf(false)
        private set

    private var requestedByUser = false

    val deviceLocationOn: Boolean get() = access.isDeviceLocationOn()

    fun onAppOpened() {
        if (!available) return
        refresh()
        if (settings.locationPermissionAsked) return
        settings.markLocationPermissionAsked()
        if (!permitted && settings.showMyLocation) request(byUser = false)
    }

    fun setEnabled(on: Boolean) {
        if (!available) return
        settings.updateShowMyLocation(on)
        if (!on) {
            blocked = false
            return
        }
        refresh()
        if (!permitted) request(byUser = true)
    }

    private fun request(byUser: Boolean) {
        requestedByUser = byUser
        permissionRequestPending = true
    }

    fun takePermissionRequest(): Boolean {
        val pending = permissionRequestPending
        permissionRequestPending = false
        return pending
    }

    fun onPermissionAnswer(answer: PermissionAnswer) {
        val byUser = requestedByUser
        requestedByUser = false
        permitted = access.isPermitted()
        blocked = !permitted && byUser && answer is PermissionAnswer.Denied && !answer.canAskAgain
    }

    fun refresh() {
        if (!available) return
        permitted = access.isPermitted()
        if (permitted) blocked = false
    }

    fun openSystemSettings() = access.openSystemSettings()

    suspend fun track() {
        snapshotFlow { enabled }.collectLatest { on ->
            if (!on) {
                location = null
                stale = false
                return@collectLatest
            }
            stale = location != null
            coroutineScope {
                val compass = launch { followHeading() }
                try {
                    access.updates().collectLatest { fix ->
                        location = fix
                        stale = false
                        delay(STALE_AFTER_MILLIS)
                        stale = true
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    refresh()
                } finally {
                    compass.cancel()
                }
            }
        }
    }

    private var headingFollowers = 0

    private suspend fun followHeading() {
        headingFollowers++
        try {
            access.headings().collect { heading = it }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        } finally {
            if (--headingFollowers == 0) heading = null
        }
    }

    companion object {
        const val STALE_AFTER_MILLIS = 60_000L
    }
}
