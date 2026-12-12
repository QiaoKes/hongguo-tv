package rocks.aston.hongguotv.core.data.input

import java.net.Inet4Address
import java.net.URLDecoder
import java.security.SecureRandom
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import rocks.aston.hongguotv.core.data.account.AccountPhones
import rocks.aston.hongguotv.core.data.storage.AtomicJsonStore
import rocks.aston.hongguotv.core.model.*

/** Owns the persistent search capability and volatile, independently revocable input leases. */
class NativePhoneInputRepository(
    private val store: AtomicJsonStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val selectAddress: () -> Inet4Address = { LanInputServer.selectAddress() },
) : PhoneInputRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gate = Mutex()
    private val mutableState = MutableStateFlow(PhoneInputState())
    override val state = mutableState.asStateFlow()
    private val inbox = MutableStateFlow<List<PhoneInputSubmission>>(emptyList())
    override val submissions: Flow<PhoneInputSubmission> = flow {
        val observed = mutableSetOf<String>()
        inbox.collect { pending ->
            observed.retainAll(pending.map { it.id }.toSet())
            pending.forEach { if (observed.add(it.id)) emit(it) }
        }
    }
    private var initialized = false
    private var closed = false
    private var token = ""
    private var savedPort = 0
    private var nonce = ""
    private var server: LanInputServer? = null
    private var editor: Editor? = null
    private class Editor(val id: String, val purpose: PhoneInputPurpose, val country: String, val formKey: String, val initial: String, val expiresAt: Long)

    init {
        scope.launch {
            while (true) { delay(1_000); gate.withLock { expireLocked() } }
        }
    }

    override suspend fun initialize() = gate.withLock { initializeLocked() }

    private suspend fun initializeLocked() {
        checkOpen()
        if (initialized) return
        val saved = store.read("phone-search.json")
        val oldToken = (saved["token"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull.orEmpty()
        val oldPort = (saved["port"] as? JsonPrimitive)?.intOrNull ?: 0
        if (saved.isNotEmpty() && (!oldToken.matches(Regex("[0-9a-fA-F]{64}")) || oldPort !in 1024..65535)) {
            fail(FailureKind.MIGRATION, "手机搜索书签数据无效，请保留数据后重试", "PHONE_BOOKMARK")
        }
        token = oldToken.ifEmpty(::randomToken)
        savedPort = oldPort
        initialized = true
    }

    private suspend fun ensureServerLocked(): LanInputServer {
        initializeLocked()
        val address = try { withContext(Dispatchers.IO) { selectAddress() } } catch (_: java.io.IOException) {
            fail(FailureKind.NETWORK, "未找到局域网连接，可继续使用遥控器输入", "LAN_UNAVAILABLE")
        }
        if (!LanInputServer.privateIpv4(address) && !address.isLoopbackAddress) fail(FailureKind.INVALID_INPUT, "局域网地址无效", "LAN_ADDRESS")
        server?.takeIf { it.address == address }?.let { return it }
        server?.close(); server = null
        editor?.let { stale ->
            editor = null
            inbox.value = inbox.value.filterNot { it.sessionId == stale.id }
            mutableState.value = mutableState.value.copy(editor = mutableState.value.editor?.copy(phase = PhoneInputPhase.CANCELED, qr = ""))
        }
        var candidate: LanInputServer? = null
        try {
            withContext(Dispatchers.IO) {
                candidate = try { LanInputServer(address, savedPort, scope, ::handle) } catch (_: java.io.IOException) {
                    if (savedPort == 0) fail(FailureKind.NETWORK, "手机输入暂不可用，请使用遥控器", "LAN_BIND")
                    try { LanInputServer(address, 0, scope, ::handle) } catch (_: java.io.IOException) { fail(FailureKind.NETWORK, "手机输入暂不可用，请使用遥控器", "LAN_BIND") }
                }
            }
            val replacement = checkNotNull(candidate)
            val url = "http://${replacement.host}/search/$token/"
            val bookmark = PhoneSearchBookmark(url, QrImages.encode(url), replacement.port)
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                store.write("phone-search.json", buildJsonObject { put("token", token); put("port", replacement.port) })
                savedPort = replacement.port; server = replacement
                mutableState.value = mutableState.value.copy(bookmark = bookmark, foregroundLease = null)
                nonce = ""
                inbox.value = inbox.value.filterNot { it.purpose == PhoneInputPurpose.SEARCH }
            }
            return replacement
        } finally { candidate?.takeIf { server !== it }?.close() }
    }

    override suspend fun acquireSearchLease(): PhoneInputLease = gate.withLock {
        ensureServerLocked()
        currentCoroutineContext().ensureActive()
        val lease = PhoneInputLease(randomToken(), PhoneInputPurpose.SEARCH, clock() + SEARCH_LEASE_MS)
        nonce = randomToken()
        inbox.value = inbox.value.filterNot { it.purpose == PhoneInputPurpose.SEARCH }
        mutableState.value = mutableState.value.copy(foregroundLease = lease, failure = null)
        lease
    }

    override suspend fun renewSearchLease(leaseId: String): PhoneInputLease = gate.withLock {
        checkOpen(); expireLocked()
        val lease = mutableState.value.foregroundLease?.takeIf { it.id == leaseId }
            ?: fail(FailureKind.INVALID_INPUT, "手机搜索会话已结束，请重新打开", "INPUT_EXPIRED")
        lease.copy(expiresAtMs = clock() + SEARCH_LEASE_MS).also { mutableState.value = mutableState.value.copy(foregroundLease = it) }
    }

    override suspend fun releaseSearchLease(leaseId: String) = gate.withLock {
        if (mutableState.value.foregroundLease?.id == leaseId) {
            nonce = ""; inbox.value = inbox.value.filterNot { it.sessionId == leaseId }
            mutableState.value = mutableState.value.copy(foregroundLease = null)
        }
    }

    override suspend fun startEditor(purpose: PhoneInputPurpose, initialValue: String, countryCode: String): PhoneInputSession = gate.withLock {
        val endpoint = ensureServerLocked()
        currentCoroutineContext().ensureActive()
        if (purpose == PhoneInputPurpose.PHONE_NUMBER) AccountPhones.country(countryCode)
        editor?.let { old -> inbox.value = inbox.value.filterNot { it.sessionId == old.id } }
        val next = Editor(randomToken(), purpose, countryCode, randomToken(), initialValue.take(1000), clock() + EDITOR_TTL_MS)
        editor = next
        PhoneInputSession(next.id, purpose, PhoneInputPhase.WAITING,
            QrImages.encode("http://${endpoint.host}/input/${next.id}"), next.expiresAt).also {
            mutableState.value = mutableState.value.copy(editor = it, failure = null)
        }
    }

    override suspend fun cancelEditor(sessionId: String) = gate.withLock {
        if (editor?.id == sessionId) {
            editor = null; inbox.value = inbox.value.filterNot { it.sessionId == sessionId }
            mutableState.value = mutableState.value.copy(editor = mutableState.value.editor?.copy(phase = PhoneInputPhase.CANCELED, qr = ""))
        }
    }

    override suspend fun acknowledge(submissionId: String, sessionId: String) = gate.withLock {
        val submission = inbox.value.firstOrNull { it.id == submissionId && it.sessionId == sessionId } ?: return@withLock
        inbox.value = inbox.value.filterNot { it.id == submission.id }
        if (editor?.id == sessionId) {
            editor = null
            mutableState.value = mutableState.value.copy(editor = null)
        }
    }

    override suspend fun close() {
        gate.withLock {
            closed = true; server?.close(); server = null; editor = null; nonce = ""; inbox.value = emptyList()
            mutableState.value = mutableState.value.copy(foregroundLease = null, editor = null)
        }
        scope.cancel()
    }

    private fun expireLocked() {
        val now = clock()
        mutableState.value.foregroundLease?.takeIf { it.expiresAtMs <= now }?.let { lease ->
            nonce = ""; inbox.value = inbox.value.filterNot { it.sessionId == lease.id }
            mutableState.value = mutableState.value.copy(foregroundLease = null)
        }
        editor?.takeIf { it.expiresAt <= now }?.let { expired ->
            editor = null; inbox.value = inbox.value.filterNot { it.sessionId == expired.id }
            mutableState.value = mutableState.value.copy(editor = mutableState.value.editor?.copy(phase = PhoneInputPhase.EXPIRED, qr = ""))
        }
    }

    private suspend fun handle(request: LanRequest): LanResponse = gate.withLock {
        if (closed) return@withLock LanResponse(404)
        expireLocked()
        val base = "/search/$token"
        when (request.path) {
            base -> return@withLock if (request.method == "GET") LanResponse(307, headers = mapOf("Location" to "$base/")) else LanResponse(405)
            "$base/" -> return@withLock if (request.method == "GET") html(CompanionPages.searchHtml) else LanResponse(405)
            "$base/mobile.js" -> return@withLock if (request.method == "GET") LanResponse(200, "application/javascript; charset=utf-8", CompanionPages.searchScript) else LanResponse(405)
            "$base/state" -> return@withLock searchState(request)
        }
        val active = editor?.takeIf { request.path == "/input/${it.id}" } ?: return@withLock LanResponse(404)
        if (request.method !in listOf("GET", "POST")) return@withLock LanResponse(405)
        if (mutableState.value.editor?.phase == PhoneInputPhase.RECEIVED) return@withLock html(editorPage(active, complete = true), 410)
        if (request.method == "GET") return@withLock html(editorPage(active))
        if (!request.headers["content-type"].orEmpty().startsWith("application/x-www-form-urlencoded")) return@withLock LanResponse(400)
        val fields = parseForm(request.body) ?: return@withLock LanResponse(400)
        if (fields.keys != setOf("form_key", "value") || fields["form_key"] != active.formKey) return@withLock LanResponse(403)
        val value = normalize(active.purpose, fields["value"].orEmpty(), active.country)
            ?: return@withLock html(editorPage(active, error = "输入内容无效，请检查长度和格式"), 400)
        val submission = PhoneInputSubmission(randomToken(), active.id, active.purpose, value, active.country.takeIf { active.purpose == PhoneInputPurpose.PHONE_NUMBER })
        inbox.value = inbox.value + submission
        mutableState.value = mutableState.value.copy(editor = mutableState.value.editor?.copy(phase = PhoneInputPhase.RECEIVED, qr = ""))
        html(editorPage(active, complete = true))
    }

    private fun searchState(request: LanRequest): LanResponse {
        val lease = mutableState.value.foregroundLease
        val pending = lease != null && inbox.value.any { it.sessionId == lease.id }
        if (request.method == "GET") return json(200, buildJsonObject {
            put("ready", lease != null); put("pending", pending); if (lease != null) put("nonce", nonce)
        })
        if (request.method != "POST") return LanResponse(405)
        if (lease == null) return error(409, "TV_NOT_READY")
        if (!request.headers["content-type"].orEmpty().startsWith("application/json")) return error(400, "INVALID_INPUT")
        val payload = runCatching { Json.parseToJsonElement(request.body) as? JsonObject }.getOrNull()
            ?: return error(400, "INVALID_INPUT")
        if (payload.keys != setOf("nonce", "query") || payload.values.any { it !is JsonPrimitive || !it.isString }) return error(400, "INVALID_INPUT")
        if (payload["nonce"]?.jsonPrimitive?.content != nonce) return error(409, "STALE_FORM")
        if (pending) return error(409, "PENDING_INPUT")
        val query = normalize(PhoneInputPurpose.SEARCH, payload["query"]!!.jsonPrimitive.content, "+86") ?: return error(400, "INVALID_INPUT")
        nonce = randomToken()
        inbox.value = inbox.value + PhoneInputSubmission(randomToken(), lease.id, PhoneInputPurpose.SEARCH, query)
        return json(200, buildJsonObject { put("accepted", true) })
    }

    private fun editorPage(active: Editor, error: String = "", complete: Boolean = false): String {
        val title = when (active.purpose) {
            PhoneInputPurpose.PHONE_NUMBER -> "输入手机号（${active.country}）"
            PhoneInputPurpose.VERIFICATION_CODE, PhoneInputPurpose.APP_CODE -> "输入验证码"
            PhoneInputPurpose.SEARCH -> "输入搜索内容"
            PhoneInputPurpose.COMMENT -> "输入评论"
            PhoneInputPurpose.REPLY -> "输入回复"
            PhoneInputPurpose.DANMAKU -> "输入弹幕"
        }
        val number = active.purpose in listOf(PhoneInputPurpose.PHONE_NUMBER, PhoneInputPurpose.VERIFICATION_CODE, PhoneInputPurpose.APP_CODE)
        val max = when (active.purpose) { PhoneInputPurpose.PHONE_NUMBER -> AccountPhones.country(active.country).max; PhoneInputPurpose.VERIFICATION_CODE, PhoneInputPurpose.APP_CODE -> 8; PhoneInputPurpose.COMMENT, PhoneInputPurpose.REPLY -> 1000; else -> 100 }
        val body = if (complete) "<p>已发送到电视，请返回电视继续。</p>" else """<p class="error">${escape(error)}</p><form method="post" action="/input/${active.id}"><input type="hidden" name="form_key" value="${active.formKey}"><textarea name="value" maxlength="$max" ${if (number) "inputmode=\"numeric\"" else ""} required autofocus>${escape(active.initial)}</textarea><button>发送到电视</button></form><p>此入口五分钟内有效，输入仅发送到本机电视。</p>"""
        return document(title, body)
    }

    private fun checkOpen() { if (closed) fail(FailureKind.INVALID_INPUT, "手机输入服务已关闭", "INPUT_CLOSED") }
    private fun fail(kind: FailureKind, message: String, code: String): Nothing {
        val failure = AppFailure(kind, message, code = code)
        mutableState.value = mutableState.value.copy(failure = failure)
        throw AppException(failure)
    }

    companion object {
        const val SEARCH_LEASE_MS = 10_000L
        const val EDITOR_TTL_MS = 300_000L
        private val random = SecureRandom()
        private fun randomToken(): String = ByteArray(32).also(random::nextBytes).joinToString("") { "%02x".format(it.toInt() and 255) }
        internal fun normalize(purpose: PhoneInputPurpose, raw: String, country: String): String? {
            if (raw.any { Character.isSurrogate(it) } && !validSurrogates(raw)) return null
            val text = raw.trim()
            return when (purpose) {
                PhoneInputPurpose.PHONE_NUMBER -> runCatching { AccountPhones.normalize(country, text); text }.getOrNull()
                PhoneInputPurpose.VERIFICATION_CODE, PhoneInputPurpose.APP_CODE -> raw.takeIf { it.matches(Regex("[0-9]{4,8}")) }
                PhoneInputPurpose.SEARCH -> raw.split(Regex("[\\p{Z}\\s\\u0085]+")).filter(String::isNotEmpty).joinToString(" ")
                    .takeIf { it.isNotEmpty() && it.length <= 100 && it.none(Char::isISOControl) }
                PhoneInputPurpose.DANMAKU -> text.takeIf { it.isNotEmpty() && it.length <= 100 && it.none(Char::isISOControl) }
                PhoneInputPurpose.COMMENT, PhoneInputPurpose.REPLY -> text.takeIf { it.isNotEmpty() && it.codePointCount(0, it.length) <= 500 && it.none(Char::isISOControl) }
            }
        }
        private fun validSurrogates(text: String): Boolean {
            var index = 0
            while (index < text.length) {
                val char = text[index++]
                if (Character.isHighSurrogate(char)) { if (index == text.length || !Character.isLowSurrogate(text[index++])) return false }
                else if (Character.isLowSurrogate(char)) return false
            }
            return true
        }
        private fun parseForm(body: String): Map<String, String>? = runCatching {
            val result = linkedMapOf<String, String>()
            body.split('&').forEach { part ->
                val pair = part.split('=', limit = 2)
                require(pair.size == 2)
                val key = URLDecoder.decode(pair[0], "UTF-8")
                require(!result.containsKey(key))
                result[key] = URLDecoder.decode(pair[1], "UTF-8")
            }
            result
        }.getOrNull()
        private fun escape(value: String) = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")
        private fun document(title: String, body: String) = """<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>${escape(title)}</title><style>body{font:18px system-ui;background:#0c0d12;color:#f7f7fb;margin:8vh auto;padding:24px;max-width:560px}input,textarea,button{box-sizing:border-box;width:100%;font:inherit;border-radius:10px;padding:16px;margin:8px 0}textarea{height:120px}button{background:#f35d7b;border:0}button:disabled{opacity:.4}.error{color:#f35d7b}p{line-height:1.6}</style><h1>${escape(title)}</h1>$body</html>"""
        private fun html(body: String, status: Int = 200) = LanResponse(status, "text/html; charset=utf-8", body)
        private fun json(status: Int, value: JsonObject) = LanResponse(status, body = value.toString())
        private fun error(status: Int, code: String) = json(status, buildJsonObject { put("error", code) })
    }
}
