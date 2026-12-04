package com.annie.appianway.platform

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

class UserLocation(
    val lat: Double,
    val lon: Double,
    val accuracyMeters: Double? = null,
)

sealed interface PermissionAnswer {
    data object Granted : PermissionAnswer

    data class Denied(val canAskAgain: Boolean) : PermissionAnswer
}

interface LocationAccess {
    val supported: Boolean

    fun isPermitted(): Boolean

    fun isDeviceLocationOn(): Boolean = true

    fun updates(): Flow<UserLocation>

    fun headings(): Flow<Float?> = emptyFlow() //direction for marker

    fun openSystemSettings()
}

// on web, no location marker
object NoLocationAccess : LocationAccess {
    override val supported: Boolean get() = false
    override fun isPermitted(): Boolean = false
    override fun updates(): Flow<UserLocation> = emptyFlow()
    override fun openSystemSettings() = Unit
}

@Composable
expect fun rememberLocationPermissionRequest(onAnswer: (PermissionAnswer) -> Unit): () -> Unit
