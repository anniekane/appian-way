package com.annie.appianway.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

val ProtocolJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

@Serializable
data class ServerInfo(
    val product: String = Api.PRODUCT,
    val name: String, //display name the server admin gave it
    val version: String,
    val api: Int = Api.VERSION,
    val setupNeeded: Boolean = false,
    val registrationOpen: Boolean = false,
    val id: String = "",
    val mapSchema: Int = 1,
)

@Serializable
data class ServerSettingsRequest(val name: String? = null, val registrationOpen: Boolean? = null)

@Serializable
enum class UserRole {
    @SerialName("admin")
    Admin,

    @SerialName("user")
    User,
}

@Serializable
data class UserRef(val id: String, val username: String, val displayName: String)

@Serializable
data class UserInfo(
    val id: String,
    val username: String,
    val displayName: String,
    val role: UserRole = UserRole.User,
    val disabled: Boolean = false,
    val createdAt: Long = 0,
) {
    val ref: UserRef get() = UserRef(id, username, displayName)
    val isAdmin: Boolean get() = role == UserRole.Admin
}

@Serializable
data class UserList(val users: List<UserInfo>)

@Serializable
data class LoginRequest(
    val username: String,
    val password: String,
    val client: String = "", //android app, website, ios app
    val cookie: Boolean = false,
    val device: String? = null,
)

@Serializable
data class SetupRequest(
    val setupCode: String,
    val username: String,
    val displayName: String = "",
    val password: String,
    val client: String = "",
    val cookie: Boolean = false,
)

// if you want to let people sign themselves up
@Serializable
data class RegisterRequest(
    val username: String,
    val displayName: String = "",
    val password: String,
    val client: String = "",
    val cookie: Boolean = false,
)

@Serializable
data class SessionResponse(val user: UserInfo, val server: ServerInfo, val token: String? = null, val device: String? = null)

@Serializable
data class LogoutRequest(val forgetDevice: Boolean = false, val device: String? = null)

@Serializable
data class ChangePasswordRequest(val current: String, val new: String)

@Serializable
data class SessionInfo(
    val id: String,
    val client: String,
    val createdAt: Long,
    val lastUsedAt: Long,
    val current: Boolean = false,
)

@Serializable
data class SessionList(val sessions: List<SessionInfo>)

@Serializable
data class EndSessionsRequest(val password: String, val sessionId: String? = null)

@Serializable
data class UpdateProfileRequest(val displayName: String)

//admin makes account for someone else
@Serializable
data class CreateUserRequest(
    val username: String,
    val displayName: String = "",
    val password: String,
    val role: UserRole = UserRole.User,
)

//admin changes an account
@Serializable
data class UpdateUserRequest(
    val displayName: String? = null,
    val role: UserRole? = null,
    val disabled: Boolean? = null,
    val password: String? = null,
)

@Serializable
enum class MapRole {
    @SerialName("owner")
    Owner,

    @SerialName("viewer")
    Viewer,
    ;

    val canEdit: Boolean get() = this == Owner
}

// if map is shared to a user, they become a viewer
@Serializable
data class MapShare(val user: UserRef, val role: MapRole)

@Serializable
data class MapEntry(
    val id: String,
    val name: String,
    val revision: Long,
    val updatedAt: Long,
    val updatedBy: UserRef? = null,
    val owner: UserRef,
    val role: MapRole,
    val layerCount: Int = 0,
    val pointCount: Int = 0,
    val shares: List<MapShare> = emptyList(),
)

@Serializable
data class MapList(val maps: List<MapEntry>, val changes: String)

@Serializable
data class MapEnvelope(val entry: MapEntry, val document: JsonElement)

@Serializable
data class PushRequest(val baseRevision: Long, val document: JsonElement)

@Serializable
data class ShareSpec(val userId: String, val role: MapRole = MapRole.Viewer)

@Serializable
data class SharesRequest(val shares: List<ShareSpec>)

@Serializable
data class ChangesResponse(val token: String)

@Serializable
data class AdminMapEntry(
    val id: String,
    val name: String,
    val owner: UserRef,
    val revision: Long,
    val updatedAt: Long,
    val layerCount: Int = 0,
    val pointCount: Int = 0,
    val bytes: Long = 0,
    val sharedWith: Int = 0,
)

@Serializable
data class AdminMapList(val maps: List<AdminMapEntry>)

@Serializable
data class ErrorResponse(val error: String, val message: String, val current: MapEnvelope? = null)
