package com.annie.appianway.server

import com.annie.appianway.protocol.ApiErrors
import com.annie.appianway.protocol.ErrorResponse
import com.annie.appianway.protocol.ProtocolJson
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.contentLength
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.respondText
import io.ktor.utils.io.readBuffer
import kotlinx.io.readByteArray
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.serializer

// ApiException: refused requests
internal class ApiException(
    val status: HttpStatusCode,
    val code: String,
    message: String,
    val current: StoredMap? = null,
) : Exception(message) {

    fun json(): String = buildString {
        append("{\"error\":").append(JsonPrimitive(code))
        append(",\"message\":").append(JsonPrimitive(message.orEmpty()))
        if (current != null) append(",\"current\":").append(current.json())
        append('}')
    }
}

internal fun invalid(message: String): Nothing = throw ApiException(HttpStatusCode.BadRequest, ApiErrors.INVALID, message)

internal fun forbidden(message: String): Nothing = throw ApiException(HttpStatusCode.Forbidden, ApiErrors.FORBIDDEN, message)

internal fun notFound(message: String): Nothing = throw ApiException(HttpStatusCode.NotFound, ApiErrors.NOT_FOUND, message)

internal const val MAX_SMALL_REQUEST_BYTES = 64 * 1024

internal suspend fun ApplicationCall.receiveBody(maxBytes: Int = MAX_SMALL_REQUEST_BYTES): String {
    val length = request.contentLength()
        ?: throw ApiException(HttpStatusCode.LengthRequired, ApiErrors.INVALID, "The request does not say how long it is.")
    if (length > maxBytes) throw tooLarge()
    val bytes = receiveChannel().readBuffer(maxBytes + 1L).readByteArray()
    if (bytes.size > maxBytes) throw tooLarge()
    return bytes.decodeToString()
}

private fun tooLarge() = ApiException(HttpStatusCode.PayloadTooLarge, ApiErrors.TOO_LARGE, "The request is too large for the server.")

internal fun jsonValuesAtMost(text: String, limit: Int): Boolean {
    var count = 0
    var inString = false
    var escaped = false
    for (c in text) {
        if (inString) {
            when {
                escaped -> escaped = false
                c == '\\' -> escaped = true
                c == '"' -> inString = false
            }
        } else {
            when (c) {
                '"' -> inString = true
                ',', ':', '[', '{' -> if (++count > limit) return false
            }
        }
    }
    return true
}

internal inline fun <reified T> decodeJson(text: String): T = try {
    ProtocolJson.decodeFromString(serializer<T>(), text)
} catch (_: SerializationException) {
    invalid("The request could not be read.")
} catch (_: IllegalArgumentException) {
    invalid("The request could not be read.")
}

internal suspend inline fun <reified T> ApplicationCall.receiveJson(maxBytes: Int = MAX_SMALL_REQUEST_BYTES): T = decodeJson(receiveBody(maxBytes))

internal suspend inline fun <reified T> ApplicationCall.respondJson(value: T, status: HttpStatusCode = HttpStatusCode.OK) {
    respondText(ProtocolJson.encodeToString(serializer<T>(), value), ContentType.Application.Json, status)
}

internal suspend fun ApplicationCall.respondError(status: HttpStatusCode, code: String, message: String) {
    respondJson(ErrorResponse(code, message), status)
}
