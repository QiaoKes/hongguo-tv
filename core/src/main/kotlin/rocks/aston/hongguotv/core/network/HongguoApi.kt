package rocks.aston.hongguotv.core.network

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import rocks.aston.hongguotv.core.model.CredentialProvider
import rocks.aston.hongguotv.core.model.CredentialSnapshot

/** Byte-exact transport facade; endpoint pagination and domain mapping remain in data. */
class HongguoApi(
    private val client: SignedApiClient = SignedApiClient(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val anonymousMutex = Mutex()
    private var anonymousIdentity: PassportSession? = null
    val apiBase: String get() = client.apiBase
    fun withApiBase(base: String): HongguoApi = HongguoApi(client.withApiBase(base), clock)

    suspend fun get(session: PassportSession, path: String, query: Map<String, String> = emptyMap(), version: String = "7.3.5.32", headers: Map<String, String> = emptyMap()): WireResponse = client.request(session, path, "GET", query, version = version, headers = headers)

    suspend fun postJson(session: PassportSession, path: String, body: JsonObject, query: Map<String, String> = emptyMap(), version: String = "7.3.5.32", headers: Map<String, String> = emptyMap()): WireResponse = client.request(session, path, "POST", query, body.toString().toByteArray(), "application/json; charset=utf-8", version, headers = headers)

    suspend fun postGzipJson(session: PassportSession, path: String, body: JsonObject, query: Map<String, String> = emptyMap(), version: String = "7.3.5.32", headers: Map<String, String> = emptyMap()): WireResponse {
        val nonce = java.nio.ByteBuffer.wrap(NetworkCrypto.random(4)).order(java.nio.ByteOrder.LITTLE_ENDIAN).int
        val extra = mapOf("Content-Encoding" to "gzip", "X-Reading-Request" to "${clock()}-${Integer.toUnsignedString(nonce)}", "Lc" to "101") + headers
        return client.request(session, path, "POST", query, NetworkCrypto.gzip(body.toString().toByteArray()), "application/json; charset=utf-8", version, headers = extra)
    }

    suspend fun postForm(session: PassportSession, path: String, form: Map<String, String>, query: Map<String, String> = emptyMap(), international: Boolean = false): WireResponse = client.request(session, path, "POST", query, WireEncoding.form(form), "application/x-www-form-urlencoded; charset=UTF-8", international = international)

    suspend fun webRequest(method: String, path: String, query: Map<String, String> = emptyMap(), form: Map<String, String> = emptyMap(), cookies: Map<String, String> = emptyMap(), followRedirects: Boolean = false, headers: Map<String, String> = emptyMap()): WebResponse = client.webRequest(method, path, query, form, cookies, followRedirects, headers)

    suspend fun webJson(path: String, query: Map<String, String> = emptyMap()): JsonObject {
        val response = client.webRequest("GET", path, query, headers = mapOf("Accept" to "application/json"))
        if (response.status != 200) throw NetworkException(NetworkFailure.HTTP, "WEB_HTTP_${response.status}", response.status, response.retryAfterSeconds)
        return client.parseObject(response.body.toByteArray())
    }

    suspend fun webHtml(path: String, query: Map<String, String> = emptyMap()): String {
        val response = client.webRequest("GET", path, query, headers = mapOf("Accept" to "text/html"))
        if (response.status != 200) throw NetworkException(NetworkFailure.HTTP, "WEB_HTTP_${response.status}", response.status, response.retryAfterSeconds)
        return response.body
    }

    suspend fun publicJson(url: String, maxBytes: Int = 5 * 1024 * 1024, timeoutMs: Long = 6000): JsonObject = client.publicJson(url, maxBytes, timeoutMs)

    suspend fun qrWebRequest(url: String, cookies: Map<String, String> = emptyMap(), headers: Map<String, String> = emptyMap()): WebResponse = client.qrWebRequest(url, cookies, headers)

    fun newQrSession(): QrWebSession = QrWebSession(client)

    /** Registration is anonymous even when called for an account snapshot. Caller persists result. */
    suspend fun registerDevice(session: PassportSession): PassportSession {
        if (session.registered && validId(session.deviceId) && validId(session.installId)) return session
        val stamp = clock()
        val device = session.device ?: PassportDeviceCrypto.newDevice(stamp)
        val profile = PassportSession(session.deviceId, session.installId, device = device)
        val q = SignedApiClient.passportQuery(profile).toMutableMap()
        q.remove("device_id"); q.remove("iid")
        q["tt_data"] = listOf("a"); q["ts"] = listOf((stamp / 1000).toString()); q["_rticket"] = listOf(stamp.toString()); q["package"] = listOf("com.phoenix.read")
        val response = client.registration(q, PassportDeviceCrypto.encrypt(PassportDeviceCrypto.payload(device, stamp)), stamp)
        val bytes = if (PassportDeviceCrypto.isEncrypted(response.bytes)) PassportDeviceCrypto.decrypt(response.bytes) else response.bytes
        val payload = client.parseObject(bytes)
        fun field(key: String): String {
            val value = payload[key] as? JsonPrimitive ?: return ""
            if (!value.isString && value.content in setOf("null", "true", "false")) return ""
            return value.content
        }
        fun id(primary: String, secondary: String): String = field(primary).ifEmpty { field(secondary) }
        val did = id("device_id_str", "device_id"); val iid = id("install_id_str", "install_id")
        if (!validId(did) || !validId(iid)) throw NetworkException(NetworkFailure.SCHEMA, "DEVICE_ID_INVALID")
        val cookies = session.cookies.toMutableMap()
        response.cookies.forEach { (k, v) -> if (k in setOf("store-region", "store-region-src", "ttreq", "odin_tt")) { if (v == null) cookies.remove(k) else cookies[k] = v } }
        cookies["install_id"] = iid
        return PassportSession(did, iid, cookies, session.token, device.copy(deviceId = did, installId = iid), true)
    }

    /** An independent public identity never reuses registered account cookies or account token. */
    suspend fun anonymousSession(fresh: Boolean = false): PassportSession = anonymousMutex.withLock {
        if (fresh) anonymousIdentity = null
        anonymousIdentity ?: registerDevice(PassportSession("", "", device = PassportDeviceCrypto.newDevice(clock()))).also { anonymousIdentity = it }
    }

    fun oneShotSession(): PassportSession = PassportSession(PassportDeviceCrypto.randomId(), PassportDeviceCrypto.randomId())

    private fun validId(value: String): Boolean = value.isNotEmpty() && value != "0" && value.all { it in '0'..'9' }
}

fun CredentialSnapshot.asPassportSession(): PassportSession = PassportSession(device.deviceId, device.installId, cookies, token.orEmpty(), device, registered)

suspend fun CredentialProvider.commitResponse(snapshot: CredentialSnapshot, response: WireResponse) = commitResponse(snapshot, response.sessionUpdate.cookies, response.sessionUpdate.token)
