package rocks.aston.hongguotv.core.data.account

import java.net.URI
import java.nio.ByteBuffer
import java.util.Base64
import java.util.zip.CRC32
import kotlinx.serialization.json.*
import rocks.aston.hongguotv.core.data.input.QrImages
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.network.*

internal class AuthReply(val payload: JsonObject, val session: PassportSession) {
    override fun toString() = "AuthReply(redacted=true)"
}
internal class MfaSecret(val encryptUid: String, val codeKey: String, val logId: String, val number: String, val content: String) {
    override fun toString() = "MfaSecret(redacted=true)"
}
internal interface AccountQrSession : AutoCloseable {
    suspend fun request(url: String): WebResponse
    fun rootCookies(): Map<String, String>
    override fun close() = Unit
}

/** All signing/HTTP is delegated to the network owner; only the auth protocol lives here. */
internal interface AccountProtocol {
    suspend fun register(session: PassportSession): PassportSession
    suspend fun sendCode(session: PassportSession, phone: String): AuthReply
    suspend fun smsLogin(session: PassportSession, phone: String, code: String, ticket: String = ""): AuthReply
    suspend fun verifyMfa(session: PassportSession, phone: String, secret: MfaSecret): AuthReply
    suspend fun profile(session: PassportSession): AuthReply
    fun newQrSession(): AccountQrSession
}

internal class HongguoAccountProtocol(private val api: HongguoApi) : AccountProtocol {
    override suspend fun register(session: PassportSession) = api.registerDevice(session)
    private fun form(phone: String) = linkedMapOf("mobile" to xor(AccountPhones.wire(phone)), "account_sdk_source" to "app", "passport_support_flow" to "captcha,verify", "mix_mode" to "1")
    private suspend fun post(session: PassportSession, path: String, phone: String, form: Map<String, String>): AuthReply {
        val result = api.postForm(session, path, form, international = AccountPhones.countryCode(phone) != "+86")
        return AuthReply(result.payload, session.updated(result.sessionUpdate))
    }
    override suspend fun sendCode(session: PassportSession, phone: String) = post(session, "/passport/mobile/send_code/v1/", phone,
        form(phone).apply { put("auto_read", "0"); put("unbind_exist", "34"); put("type", xor("24")) })
    override suspend fun smsLogin(session: PassportSession, phone: String, code: String, ticket: String) = post(session, "/passport/mobile/sms_login/", phone,
        form(phone).apply { put("code", xor(code)); if (ticket.isNotEmpty()) { put("passport_mfa_retry_tag", "1"); put("sms_code_key", xor(ticket)) } })
    override suspend fun verifyMfa(session: PassportSession, phone: String, secret: MfaSecret): AuthReply = post(session, "/passport/upsms/verify/", phone, linkedMapOf(
        "encrypt_uid" to secret.encryptUid, "verify_ticket" to "", "verify_scene" to "sms_login", "verify_reason" to "ato",
        "copywriting_key" to "sms_login", "ies_safety_diversion_tag" to "mfa", "new_verify_flow" to "", "new_authn_sdk_version" to "1.1.31",
        "new_authn_sdk_verify_reason" to "ato", "new_authn_sdk_verify_scene" to "sms_login", "request_tag_from" to "h5",
        "biz_params" to buildJsonObject { put("passport_mfa_retry_tag", "1"); put("sms_code_key", secret.codeKey) }.toString(), "new_authn_sdk_log_id" to secret.logId,
    ))
    override suspend fun profile(session: PassportSession): AuthReply {
        val response = api.get(session, "/reading/user/info/v1/")
        ApiEnvelope.requireSuccess(response.payload, requireData = true)
        return AuthReply(response.payload, session.updated(response.sessionUpdate))
    }
    override fun newQrSession(): AccountQrSession {
        val session = api.newQrSession()
        return object : AccountQrSession {
            override suspend fun request(url: String) = session.request(url)
            override fun rootCookies() = session.rootCookies()
            override fun close() = session.close()
        }
    }
    private fun xor(value: String): String = value.toByteArray(Charsets.UTF_8).joinToString("") { "%02x".format((it.toInt() xor 5) and 255) }
}

internal object AuthPayload {
    fun text(value: JsonElement?): String = (value as? JsonPrimitive)?.contentOrNull.orEmpty()
    fun data(payload: JsonObject) = payload["data"] as? JsonObject ?: JsonObject(emptyMap())
    fun code(payload: JsonObject) = text(data(payload)["error_code"]).ifEmpty { text(payload["error_code"]) }
    fun success(payload: JsonObject) = payload["data"] is JsonObject && text(payload["message"]) == "success" && code(payload).let { it.isEmpty() || it == "0" }
    fun uid(payload: JsonObject): String {
        val data = data(payload)
        val numeric = text(data["user_id"])
        val string = text(data["user_id_str"])
        val uid = string.ifEmpty { numeric }
        if (!validId(uid) || numeric.isNotEmpty() && string.isNotEmpty() && numeric != string) invalid("登录响应中的账号标识无效", "LOGIN_UID")
        return uid
    }
    fun validId(value: String) = value.isNotEmpty() && value != "0" && value.length <= 40 && value.all { it in '0'..'9' }
    fun mfa(payload: JsonObject): MfaSecret? {
        val data = data(payload)
        val event = data["event_params"] as? JsonObject
        val way = (data["verify_ways"] as? JsonArray)?.filterIsInstance<JsonObject>()?.firstOrNull {
            text(it["verify_way"]) == "upsms" || text(it["sms_content"]).isNotEmpty()
        } ?: return null
        return MfaSecret(text(data["encrypt_uid"]), text(data["sms_code_key"]), text(event?.get("log_id")), text(way["channel_mobile"]), text(way["sms_content"]))
            .takeIf { it.encryptUid.isNotEmpty() && it.codeKey.isNotEmpty() && it.number.isNotEmpty() && it.content.isNotEmpty() }
    }
    fun smsQr(number: String, content: String): String {
        if (!number.matches(Regex("\\+?[0-9]{5,20}")) || content.isEmpty() || content.toByteArray(Charsets.UTF_8).size > 256 || content.any(Char::isISOControl)) return ""
        return QrImages.encode("SMSTO:$number:$content", 240)
    }
    fun failure(payload: JsonObject): AppException {
        val code = code(payload).ifEmpty { "未知" }
        var description = text(data(payload)["description"]).ifEmpty { text(payload["description"]) }
        if (description.contains('\r') || description.contains('\n') || description.contains("http", ignoreCase = true) || description.codePointCount(0, description.length) > 120) description = ""
        description = description.ifEmpty { "红果未提供具体失败原因" }.replace(Regex("[0-9]{7,}"), "***")
        return AppException(AppFailure(FailureKind.BUSINESS, "$description（$code）", code = code))
    }
    /** Passport exposes this terminal distinction in description, rather than a stable code. */
    fun mfaExpired(payload: JsonObject): Boolean {
        if (success(payload) || code(payload) == "1045") return false
        val description = text(data(payload)["description"]).ifEmpty { text(payload["description"]) }.lowercase()
        return listOf("验证已过期", "验证过期", "验证已失效", "长时间未操作").any(description::contains)
    }
    fun invalid(message: String, code: String): Nothing = throw AppException(AppFailure(FailureKind.INVALID_DATA, message, code = code))
}

internal object QrProtocol {
    const val BASE = "https://hongguoduanju.com"
    fun requestUrl(path: String, params: Map<String, String>): String {
        val fields = linkedMapOf("aid" to "513755", "passport_jssdk_version" to "3.4.10", "passport_jssdk_type" to "normal", "account_sdk_source" to "web", "is_from_ttaccountsdk" to "1", "language" to "zh")
        fields.putAll(params)
        return BASE + path + "?" + WireEncoding.query(fields.mapValues { listOf(it.value) })
    }
    fun redirect(value: String, base: String = "$BASE/"): String {
        val uri = runCatching { URI(base).resolve(value) }.getOrNull() ?: AuthPayload.invalid("登录确认跳转地址无效", "QR_REDIRECT")
        val host = uri.host?.lowercase().orEmpty()
        if (uri.scheme != "https" || uri.rawUserInfo != null || uri.isOpaque || uri.rawFragment != null || uri.port !in listOf(-1, 443) ||
            host != "hongguoduanju.com" && !host.endsWith(".hongguoduanju.com")) AuthPayload.invalid("登录确认跳转地址无效", "QR_REDIRECT")
        return uri.toASCIIString()
    }
    fun image(raw: String): String {
        val encoded = raw.trim().removePrefix("data:image/png;base64,")
        if (encoded.length > 1 shl 20) return ""
        val bytes = runCatching { Base64.getDecoder().decode(encoded.replace("\r", "").replace("\n", "")) }.getOrNull() ?: return ""
        if (bytes.size < 33 || !bytes.copyOf(8).contentEquals(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10))) return ""
        val header = ByteBuffer.wrap(bytes)
        if (header.getInt(8) != 13 || String(bytes, 12, 4, Charsets.US_ASCII) != "IHDR" || header.getInt(16) !in 32..2048 || header.getInt(20) !in 32..2048) return ""
        if (CRC32().apply { update(bytes, 12, 17) }.value.toInt() != header.getInt(29)) return ""
        val depth = bytes[24].toInt() and 255
        val validDepths = when (bytes[25].toInt() and 255) { 0 -> setOf(1, 2, 4, 8, 16); 2, 4, 6 -> setOf(8, 16); 3 -> setOf(1, 2, 4, 8); else -> emptySet() }
        if (depth !in validDepths || bytes[26] != 0.toByte() || bytes[27] != 0.toByte() || bytes[28].toInt() !in 0..1) return ""
        return "data:image/png;base64," + Base64.getEncoder().encodeToString(bytes)
    }
    fun expiry(value: JsonElement?, now: Long): Long {
        val text = AuthPayload.text(value)
        val raw = text.toLongOrNull() ?: 0
        var seconds = when { raw > 1_000_000_000_000L -> raw / 1000 - now / 1000; raw > 1_000_000_000L -> raw - now / 1000; else -> raw }
        if (seconds == 0L && text.isEmpty()) seconds = 180
        if (seconds <= 0) seconds = if (raw > 1_000_000_000) 120 else 0
        return now + seconds.coerceAtMost(600) * 1000
    }
}
