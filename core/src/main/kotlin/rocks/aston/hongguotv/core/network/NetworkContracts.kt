package rocks.aston.hongguotv.core.network

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import rocks.aston.hongguotv.core.model.PassportDevice
import rocks.aston.hongguotv.core.model.NetworkReason

enum class NetworkFailure { INPUT, HTTP, TIMEOUT, TLS, CONNECTION, SCHEMA, SIGNATURE, BUSINESS, AUTH, RATE_LIMIT }

/** Deliberately excludes raw request URLs, response bodies and credential-bearing causes. */
class NetworkException(
    val kind: NetworkFailure,
    val code: String,
    val status: Int? = null,
    val retryAfterSeconds: Int? = null,
    val networkReason: NetworkReason? = null,
    val responseBytes: Long? = null,
) : Exception(code)

/** A request captures this snapshot; persistence and generation checks belong to data. */
class PassportSession(
    val deviceId: String,
    val installId: String,
    cookies: Map<String, String> = emptyMap(),
    val token: String = "",
    val device: PassportDevice? = null,
    val registered: Boolean = false,
) {
    val cookies = cookies.toMap()
    fun updated(update: SessionUpdate): PassportSession {
        val next = cookies.toMutableMap()
        update.cookies.forEach { (k, v) -> if (v == null) next.remove(k) else next[k] = v }
        return PassportSession(deviceId, installId, next, update.token ?: token, device, registered)
    }
    fun anonymous(): PassportSession = PassportSession(deviceId, installId, device = device, registered = registered)
    override fun toString(): String = "PassportSession(redacted=true, registered=$registered)"
}

class SessionUpdate(cookies: Map<String, String?> = emptyMap(), val token: String? = null) {
    val cookies = cookies.toMap()
    override fun toString(): String = "SessionUpdate(redacted=true)"
}

class WireResponse(val payload: JsonObject, val sessionUpdate: SessionUpdate = SessionUpdate()) {
    override fun toString(): String = "WireResponse(redacted=true)"
}

class WebResponse(
    val status: Int,
    val body: String,
    cookies: Map<String, String?> = emptyMap(),
    val location: String? = null,
    val retryAfterSeconds: Int? = null,
) {
    val cookies = cookies.toMap()
    override fun toString(): String = "WebResponse(status=$status, redacted=true)"
}

/** Endpoint callers decide which envelope shape is valid, preserving field absence. */
object ApiEnvelope {
    fun requireSuccess(payload: JsonObject, requireData: Boolean = false): JsonObject {
        val code = text(payload["code"] as? JsonPrimitive)
        val data = payload["data"] as? JsonObject
        val nested = text(data?.get("error_code") as? JsonPrimitive)
        if (code.isNotEmpty() && code != "0" || nested.isNotEmpty() && nested != "0") {
            val error = if (nested.isNotEmpty() && nested != "0") nested else code
            throw NetworkException(if (error in setOf("10007", "10008", "1030", "1061")) NetworkFailure.AUTH else NetworkFailure.BUSINESS, safeCode(error))
        }
        if (requireData && payload["data"] == null && payload["video_data"] == null && payload["search_tabs"] == null) throw NetworkException(NetworkFailure.SCHEMA, "MISSING_DATA")
        return payload
    }
    fun requirePassportSuccess(payload: JsonObject): JsonObject {
        val data = payload["data"] as? JsonObject ?: throw NetworkException(NetworkFailure.SCHEMA, "PASSPORT_DATA_MISSING")
        val code = text(data["error_code"] as? JsonPrimitive).ifEmpty { text(payload["error_code"] as? JsonPrimitive) }
        if (text(payload["message"] as? JsonPrimitive) != "success" || code.isNotEmpty() && code != "0") throw NetworkException(NetworkFailure.BUSINESS, safeCode(code.ifEmpty { "PASSPORT_REJECTED" }))
        return data
    }
    private fun text(value: JsonPrimitive?): String = value?.takeUnless { it.content == "null" }?.content.orEmpty()
    private fun safeCode(value: String): String = value.takeIf { it.length <= 64 && it.all { c -> c.isLetterOrDigit() || c == '_' || c == '-' } } ?: "UPSTREAM_REJECTED"
}
