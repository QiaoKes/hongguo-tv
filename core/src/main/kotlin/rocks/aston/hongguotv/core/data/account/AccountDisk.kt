package rocks.aston.hongguotv.core.data.account

import kotlinx.serialization.json.*
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.network.PassportDeviceCrypto
import rocks.aston.hongguotv.core.network.PassportSession

internal data class AccountDisk(val session: PassportSession, val profile: AccountProfile? = null, val method: LoginMethod? = null) {
    fun json() = buildJsonObject {
        put("version", 1)
        put("session", buildJsonObject {
            put("device_id", session.deviceId); put("install_id", session.installId)
            put("cookies", JsonObject(session.cookies.mapValues { JsonPrimitive(it.value) }))
            if (session.token.isNotEmpty()) put("token", session.token)
            if (session.registered) put("registered", true)
            session.device?.let { device -> put("device", buildJsonObject {
                put("cdid", device.cdid); put("clientudid", device.clientUdid); put("openudid", device.openUdid); put("created", device.createdAtMs)
            }) }
        })
        profile?.let { profile -> put("profile", buildJsonObject {
            put("uid", profile.uid); put("name", profile.name)
            if (profile.avatar.isNotEmpty()) put("avatar", profile.avatar)
            if (profile.phone.isNotEmpty()) put("phone", profile.phone)
        }) }
        method?.let { put("login_method", when (it) { LoginMethod.QR_CODE -> "qr"; LoginMethod.PHONE_CODE, LoginMethod.APP_CODE -> "phone" }) }
    }

    companion object {
        fun read(value: JsonObject, now: Long): AccountDisk {
            if (value.isEmpty()) return AccountDisk(PassportSession("", "", device = PassportDeviceCrypto.newDevice(now)))
            fun invalid(): Nothing = throw AppException(AppFailure(FailureKind.MIGRATION, "账号数据格式无效，请保留应用数据后重试", code = "ACCOUNT_STORAGE"))
            if ((value["version"] as? JsonPrimitive)?.intOrNull != 1) invalid()
            val session = value["session"] as? JsonObject ?: invalid()
            fun string(obj: JsonObject, key: String, optional: Boolean = false): String {
                val item = obj[key] ?: return if (optional) "" else invalid()
                return (item as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: invalid()
            }
            val did = string(session, "device_id"); val iid = string(session, "install_id")
            val registered = (session["registered"] as? JsonPrimitive)?.booleanOrNull ?: false
            if (did.isNotEmpty() && !AuthPayload.validId(did) || iid.isNotEmpty() && !AuthPayload.validId(iid) || registered && (did.isEmpty() || iid.isEmpty())) invalid()
            val cookieObject = session["cookies"] as? JsonObject ?: invalid()
            val cookies = cookieObject.mapValues { (_, item) -> (item as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: invalid() }
            val deviceValue = session["device"]
            val device = if (deviceValue == null || deviceValue == JsonNull) PassportDeviceCrypto.newDevice(now).copy(deviceId = did, installId = iid) else {
                val obj = deviceValue as? JsonObject ?: invalid()
                val created = (obj["created"] as? JsonPrimitive)?.longOrNull ?: invalid()
                PassportDevice(did, iid, string(obj, "cdid"), string(obj, "clientudid"), string(obj, "openudid"), created).also {
                    if (it.cdid.isBlank() || it.clientUdid.isBlank() || !it.openUdid.matches(Regex("[0-9a-fA-F]{16}")) || created <= 0) invalid()
                }
            }
            val profile = value["profile"]?.takeUnless { it == JsonNull }?.let { item ->
                val obj = item as? JsonObject ?: invalid()
                AccountProfile(string(obj, "uid"), string(obj, "name"), string(obj, "avatar", true), string(obj, "phone", true)).also {
                    if (!AuthPayload.validId(it.uid)) invalid()
                }
            }
            if (profile != null && string(session, "token", true).isEmpty() && cookies["sessionid"].orEmpty().isEmpty() && cookies["sessionid_ss"].orEmpty().isEmpty()) invalid()
            val method = when (string(value, "login_method", true)) { "qr" -> LoginMethod.QR_CODE; "phone", "" -> if (profile == null) null else LoginMethod.PHONE_CODE; else -> invalid() }
            return AccountDisk(PassportSession(did, iid, cookies, string(session, "token", true), device, registered), profile, method)
        }
    }
}
