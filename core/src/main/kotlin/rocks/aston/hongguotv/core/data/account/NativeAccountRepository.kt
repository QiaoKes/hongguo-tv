package rocks.aston.hongguotv.core.data.account

import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import rocks.aston.hongguotv.core.data.storage.AtomicJsonStore
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.network.*

/** Implemented by the library owner; the app wires it lazily to avoid a dependency cycle. */
interface AccountLibraryBridge {
    /** Validate a namespace before the durable identity transition; never mutates current owner. */
    suspend fun prepareOwner(ownerId: String)
    suspend fun onOwnerChanged(context: RequestContext)
    suspend fun importGuestHistory(context: RequestContext): GuestHistoryImport
    suspend fun guestHistoryAvailability(context: RequestContext): GuestHistoryAvailability
}

/** Sole owner of credentials, durable account transitions and login-attempt generations. */
class NativeAccountRepository internal constructor(
    private val store: AtomicJsonStore,
    private val protocol: AccountProtocol,
    private val library: AccountLibraryBridge,
    private val clock: () -> Long,
    private val qrPollIntervalMs: Long,
    private val beforeOwnerChange: suspend (RequestContext) -> Unit = {},
) : AccountRepository, CredentialProvider {
    constructor(store: AtomicJsonStore, api: HongguoApi, library: AccountLibraryBridge,
        beforeOwnerChange: suspend (RequestContext) -> Unit,
        clock: () -> Long = System::currentTimeMillis, qrPollIntervalMs: Long = 1800) :
        this(store, HongguoAccountProtocol(api), library, clock, qrPollIntervalMs, beforeOwnerChange)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gate = Mutex()
    private val registration = Mutex()
    private val fence = AtomicReference(RequestContext("", 0))
    private val mutableState = MutableStateFlow(AccountState(fence.get(), qrLoginAvailable = true))
    override val state = mutableState.asStateFlow()
    private var initialized = false
    private var disk: AccountDisk? = null
    private var generation = 0L
    private var attempt: Attempt? = null
    private var qrJob: Job? = null
    private var operation: Job? = null
    private class Attempt(val generation: Long, val phone: String, var session: PassportSession, val expiresAt: Long,
        var code: String = "", var method: LoginMethod = LoginMethod.PHONE_CODE, var mfa: MfaSecret? = null, var mfaExpiresAt: Long = 0)

    init {
        scope.launch {
            while (true) {
                delay(1000)
                gate.withLock {
                    val current = attempt
                    if (current?.mfa != null && clock() >= current.mfaExpiresAt) {
                        cancelAttemptLocked()
                        mutableState.value = mutableState.value.copy(phase = LoginPhase.IDLE, outgoingSms = null,
                            appCodeAvailable = false, failure = AppFailure(FailureKind.CHALLENGE, "本次短信验证已结束，请重新获取验证码", code = "MFA_EXPIRED"))
                    }
                }
            }
        }
    }

    override suspend fun initialize() {
        val owner = gate.withLock {
            if (initialized) return
            val saved = store.read("account.json")
            val loaded = AccountDisk.read(saved, clock())
            library.prepareOwner(loaded.profile?.uid.orEmpty())
            durableCommit {
                // Publish memory only after the durable device/account state is committed.
                if (saved.isEmpty() || (saved["session"] as? JsonObject)?.get("device") == null) store.write("account.json", loaded.json())
                disk = loaded; initialized = true
                val context = advanceFence(loaded.profile?.uid.orEmpty())
                mutableState.value = AccountState(context, loaded.profile, loaded.method,
                    if (loaded.profile == null) LoginPhase.IDLE else LoginPhase.AUTHENTICATED, qrLoginAvailable = true)
                context
            }
        }
        completeOwnerChange(owner)
    }

    fun currentContext(): RequestContext = fence.get()
    fun isCurrent(context: RequestContext): Boolean = fence.get() == context
    suspend fun close() {
        gate.withLock { cancelAttemptLocked() }
        scope.cancel()
    }
    private fun checkContext(context: RequestContext) { if (!isCurrent(context)) sessionChanged() }

    override suspend fun snapshot(context: RequestContext): CredentialSnapshot {
        initialize()
        return registration.withLock {
            val session = gate.withLock { checkContext(context); disk!!.session }
            val registered = if (session.registered) session else protocol.register(session)
            gate.withLock {
                checkContext(context)
                if (disk!!.session.deviceId != session.deviceId || disk!!.session.installId != session.installId) sessionChanged()
                if (registered !== session) {
                    val replacement = disk!!.copy(session = registered)
                    durableCommit { store.write("account.json", replacement.json()); disk = replacement }
                }
                credentials(context, disk!!.session)
            }
        }
    }

    override suspend fun commitResponse(snapshot: CredentialSnapshot, cookies: Map<String, String?>, token: String?) {
        gate.withLock {
            checkContext(snapshot.context)
            val previous = disk ?: sessionChanged()
            if (previous.session.deviceId != snapshot.device.deviceId || previous.session.installId != snapshot.device.installId) sessionChanged()
            val updated = previous.copy(session = previous.session.updated(SessionUpdate(cookies, token)))
            durableCommit { store.write("account.json", updated.json()); disk = updated }
        }
    }

    override suspend fun requestPhoneCode(phone: String, countryCode: String) {
        initialize()
        val canonical = AccountPhones.normalize(countryCode, phone)
        val currentJob = currentCoroutineContext()[Job]
        val active = gate.withLock {
            requireSignedOut(); requireIdle()
            if (mutableState.value.retryAtMs?.let { clock() < it } == true) invalid("请等待倒计时结束后再发送", "SMS_COOLDOWN")
            cancelAttemptLocked()
            Attempt(generation, canonical, disk!!.session, clock() + ATTEMPT_TTL).also {
                attempt = it; operation = currentJob
                mutableState.value = mutableState.value.copy(phase = LoginPhase.REQUESTING_CODE, phone = AccountPhones.mask(canonical),
                    countryCode = AccountPhones.countryCode(canonical), outgoingSms = null, qrLogin = null, appCodeAvailable = false,
                    smsDeliveryState = SmsDeliveryState.PREPARING, failure = null)
            }
        }
        try {
            val registered = snapshot(currentContext()).asPassportSession()
            gate.withLock {
                requireAttempt(active); active.session = registered
                mutableState.value = mutableState.value.copy(retryAtMs = clock() + 60_000, appCodeAvailable = true, smsDeliveryState = SmsDeliveryState.UNCERTAIN)
            }
            val response = protocol.sendCode(active.session, active.phone)
            gate.withLock {
                requireAttempt(active); active.session = response.session
                val sent = AuthPayload.success(response.payload)
                val retry = AuthPayload.text(AuthPayload.data(response.payload)["retry_time"]).toLongOrNull()?.takeIf { it in 1..3600 }
                mutableState.value = mutableState.value.copy(
                    retryAtMs = if (sent) clock() + (retry ?: 60) * 1000 else retry?.let { clock() + it * 1000 },
                    phase = if (sent) LoginPhase.CODE_SENT else LoginPhase.IDLE, appCodeAvailable = !sent,
                    smsDeliveryState = if (sent) SmsDeliveryState.SENT else SmsDeliveryState.REJECTED,
                    failure = if (sent) null else AuthPayload.failure(response.payload).failure)
                operation = null
                if (!sent) throw AuthPayload.failure(response.payload)
            }
        } catch (error: CancellationException) { cancelOperation(active, LoginPhase.IDLE); throw error
        } catch (error: Exception) {
            gate.withLock {
                if (attempt === active && generation == active.generation) {
                    operation = null
                    val failure = safeFailure(error)
                    val definiteRejection = failure.httpStatus?.let { it in 400..499 && it != 408 && it != 429 } == true || error is AppException && error.failure.kind == FailureKind.BUSINESS
                    val limited = failure.kind == FailureKind.RATE_LIMITED || failure.httpStatus == 429
                    mutableState.value = mutableState.value.copy(phase = LoginPhase.IDLE, appCodeAvailable = true, failure = failure,
                        smsDeliveryState = when { limited -> SmsDeliveryState.RATE_LIMITED; definiteRejection || !active.session.registered -> SmsDeliveryState.REJECTED; else -> SmsDeliveryState.UNCERTAIN },
                        retryAtMs = failure.retryAfterMs?.let { clock() + it } ?: if (limited) clock() + 60_000 else if (definiteRejection || !active.session.registered) null else mutableState.value.retryAtMs)
                }
            }
            throw publicException(error)
        }
    }

    override suspend fun loginWithPhoneCode(phone: String, countryCode: String, code: String) {
        val canonical = AccountPhones.normalize(countryCode, phone)
        loginCode(canonical, code, LoginMethod.PHONE_CODE)
    }

    override suspend fun loginWithAppCode(phone: String, countryCode: String, code: String) {
        initialize()
        loginCode(AccountPhones.normalize(countryCode, phone), code, LoginMethod.APP_CODE)
    }

    private suspend fun loginCode(phone: String, code: String, method: LoginMethod) {
        if (!code.matches(Regex("[0-9]{4,8}"))) invalid("请输入4至8位验证码", "LOGIN_CODE")
        val active = gate.withLock {
            requireSignedOut(); requireIdle()
            val matching = attempt?.takeIf { it.phone == phone && it.mfa == null && clock() < it.expiresAt }
            val active = if (method == LoginMethod.APP_CODE) {
                matching ?: run {
                    // Current explicit phone intent replaces a stale/other-phone attempt, without sending SMS.
                    cancelAttemptLocked()
                    Attempt(generation, phone, disk!!.session, clock() + ATTEMPT_TTL).also { attempt = it }
                }
            } else matching ?: invalid("请重新获取验证码", "LOGIN_EXPIRED")
            active.code = code; active.method = method; operation = currentCoroutineContext()[Job]
            mutableState.value = mutableState.value.copy(phase = LoginPhase.VERIFYING, phone = AccountPhones.mask(phone),
                countryCode = AccountPhones.countryCode(phone), outgoingSms = null, qrLogin = null,
                appCodeAvailable = method == LoginMethod.APP_CODE || mutableState.value.appCodeAvailable,
                smsDeliveryState = if (matching == null) SmsDeliveryState.IDLE else mutableState.value.smsDeliveryState, failure = null)
            active
        }
        try {
            // A reference-app code may be used after anonymous registration or send-code failure.
            if (!active.session.registered) active.session = snapshot(currentContext()).asPassportSession()
            val response = protocol.smsLogin(active.session, active.phone, active.code)
            gate.withLock { requireAttempt(active); active.session = response.session }
            if (AuthPayload.success(response.payload)) finishLogin(active, response.payload)
            else {
                val challenge = AuthPayload.mfa(response.payload) ?: throw AuthPayload.failure(response.payload)
                gate.withLock {
                    requireAttempt(active)
                    active.mfa = challenge; active.mfaExpiresAt = clock() + ATTEMPT_TTL; operation = null
                    mutableState.value = mutableState.value.copy(phase = LoginPhase.MFA_REQUIRED, appCodeAvailable = false,
                        outgoingSms = OutgoingSmsChallenge(challenge.number, challenge.content, AuthPayload.smsQr(challenge.number, challenge.content), active.mfaExpiresAt), failure = null)
                }
            }
        } catch (error: CancellationException) { cancelOperation(active, LoginPhase.CODE_SENT); throw error
        } catch (error: Exception) { failAttempt(active, error, LoginPhase.CODE_SENT); throw publicException(error) }
    }

    override suspend fun confirmOutgoingSms() {
        val active = gate.withLock {
            requireSignedOut(); requireIdle()
            val active = attempt?.takeIf { it.mfa != null && clock() < it.mfaExpiresAt } ?: invalid("本次短信验证已结束，请重新获取验证码", "MFA_EXPIRED")
            operation = currentCoroutineContext()[Job]
            mutableState.value = mutableState.value.copy(phase = LoginPhase.VERIFYING, failure = null)
            active
        }
        try {
            val verify = protocol.verifyMfa(active.session, active.phone, active.mfa!!)
            gate.withLock { requireAttempt(active); active.session = verify.session }
            if (AuthPayload.code(verify.payload) == "1045") {
                gate.withLock { requireAttempt(active); operation = null; mutableState.value = mutableState.value.copy(phase = LoginPhase.MFA_REQUIRED) }
                return
            }
            if (!AuthPayload.success(verify.payload)) {
                rejectExpiredMfa(active, verify.payload)
                throw AuthPayload.failure(verify.payload)
            }
            val data = AuthPayload.data(verify.payload)
            val ticket = AuthPayload.text(data["ticket"]).ifEmpty { AuthPayload.text(data["verify_ticket"]) }
            if (ticket.isEmpty()) AuthPayload.invalid("验证响应缺少登录票据", "MFA_TICKET")
            val login = protocol.smsLogin(active.session, active.phone, active.code, ticket)
            gate.withLock { requireAttempt(active); active.session = login.session }
            if (!AuthPayload.success(login.payload)) {
                rejectExpiredMfa(active, login.payload)
                throw AuthPayload.failure(login.payload)
            }
            finishLogin(active, login.payload)
        } catch (error: CancellationException) { cancelOperation(active, LoginPhase.MFA_REQUIRED); throw error
        } catch (error: Exception) { failAttempt(active, error, LoginPhase.MFA_REQUIRED); throw publicException(error) }
    }

    private suspend fun finishLogin(active: Attempt, payload: JsonObject) {
        val data = AuthPayload.data(payload)
        val uid = AuthPayload.uid(payload)
        if (!hasCredentials(active.session)) AuthPayload.invalid("登录响应缺少会话凭证", "LOGIN_CREDENTIALS")
        val profile = AccountProfile(uid, AuthPayload.text(data["screen_name"]).ifEmpty { AuthPayload.text(data["name"]) }.ifEmpty { "红果用户" },
            AuthPayload.text(data["avatar_url"]), AccountPhones.mask(active.phone))
        commitAccount(active.generation, active.session, profile, active.method)
    }

    private suspend fun commitAccount(expected: Long, session: PassportSession, profile: AccountProfile, method: LoginMethod) {
        val previousContext = gate.withLock {
            if (generation != expected || disk!!.profile != null) sessionChanged()
            currentContext()
        }
        library.prepareOwner(profile.uid)
        // Progress flush may need credentials. Do not hold the account mutex here.
        beforeOwnerChange(previousContext)
        val next = gate.withLock {
            if (generation != expected || disk!!.profile != null || !isCurrent(previousContext)) sessionChanged()
            durableCommit {
                val replacement = AccountDisk(session, profile, method)
                val newContext = advanceFence(profile.uid)
                try { store.write("account.json", replacement.json()) } catch (error: Exception) {
                    val restored = advanceFence(disk!!.profile?.uid.orEmpty())
                    mutableState.value = mutableState.value.copy(context = restored)
                    throw error
                }
                disk = replacement; attempt = null; operation = null
                mutableState.value = AccountState(newContext, profile, method, LoginPhase.AUTHENTICATED,
                    qrLogin = mutableState.value.qrLogin?.takeIf { method == LoginMethod.QR_CODE }?.copy(phase = QrLoginPhase.CONFIRMED, image = ""), qrLoginAvailable = true)
                newContext
            }
        }
        completeOwnerChange(next)
    }

    override suspend fun refresh(context: RequestContext) {
        val captured = snapshot(context)
        if (context.isGuest) { refreshGuest(context); return }
        try {
            val response = protocol.profile(captured.asPassportSession())
            gate.withLock {
                checkContext(context)
                val current = disk!!
                val data = AuthPayload.data(response.payload)
                val returnedUid = AuthPayload.text(data["user_id_str"]).ifEmpty { AuthPayload.text(data["user_id"]) }
                if (returnedUid.isNotEmpty() && returnedUid != context.ownerId) sessionChanged()
                val old = current.profile ?: sessionChanged()
                val profile = old.copy(name = AuthPayload.text(data["name"]).ifEmpty { AuthPayload.text(data["screen_name"]) }.ifEmpty { old.name },
                    avatar = AuthPayload.text(data["avatar_url"]).ifEmpty { old.avatar })
                val changedCookies = (captured.cookies.keys + response.session.cookies.keys).mapNotNull { key ->
                    if (captured.cookies[key] == response.session.cookies[key]) null else key to response.session.cookies[key]
                }.toMap()
                val token = response.session.token.takeIf { it != captured.token.orEmpty() }
                val updated = current.copy(session = current.session.updated(SessionUpdate(changedCookies, token)), profile = profile)
                durableCommit {
                    store.write("account.json", updated.json()); disk = updated
                    mutableState.value = mutableState.value.copy(profile = profile, failure = null)
                }
            }
            refreshGuest(context)
        } catch (error: CancellationException) { throw error
        } catch (error: Exception) {
            gate.withLock { if (isCurrent(context)) mutableState.value = mutableState.value.copy(failure = safeFailure(error)) }
            throw publicException(error)
        }
    }

    override suspend fun cancelLogin() = gate.withLock {
        if (disk?.profile != null) return@withLock
        cancelAttemptLocked()
        mutableState.value = mutableState.value.copy(phase = LoginPhase.IDLE, phone = "", outgoingSms = null,
            qrLogin = mutableState.value.qrLogin?.copy(phase = QrLoginPhase.CANCELED, image = ""), appCodeAvailable = false, smsDeliveryState = SmsDeliveryState.IDLE, failure = null)
    }

    override suspend fun logout(context: RequestContext) {
        gate.withLock { checkContext(context); if (disk == null) sessionChanged() }
        library.prepareOwner("")
        beforeOwnerChange(context)
        val next = gate.withLock {
            checkContext(context)
            durableCommit {
                val old = disk ?: sessionChanged()
                val replacement = AccountDisk(old.session.anonymous())
                val next = advanceFence("")
                try { store.write("account.json", replacement.json()) } catch (error: Exception) {
                    val restored = advanceFence(old.profile?.uid.orEmpty())
                    mutableState.value = mutableState.value.copy(context = restored)
                    throw error
                }
                cancelAttemptLocked(); disk = replacement
                mutableState.value = AccountState(next, qrLoginAvailable = true)
                next
            }
        }
        completeOwnerChange(next)
    }

    override suspend fun importGuestHistory(context: RequestContext): GuestHistoryImport {
        checkContext(context)
        if (context.isGuest) throw AppException(AppFailure(FailureKind.LOGIN_REQUIRED, "请先登录", code = "LOGIN_REQUIRED"))
        val result = library.importGuestHistory(context)
        checkContext(context); refreshGuest(context)
        return result
    }

    private suspend fun refreshGuest(context: RequestContext) {
        val availability = library.guestHistoryAvailability(context)
        gate.withLock { if (isCurrent(context)) mutableState.value = mutableState.value.copy(guestHistory = availability) }
    }
    /** Once replacement begins, cancellation cannot split durable and observable identity. */
    private suspend fun <T> durableCommit(block: suspend () -> T): T {
        currentCoroutineContext().ensureActive()
        return withContext(NonCancellable) { block() }
    }
    private suspend fun completeOwnerChange(context: RequestContext) = withContext(NonCancellable) {
        library.onOwnerChanged(context)
        refreshGuest(context)
    }

    private suspend fun failAttempt(active: Attempt, error: Exception, phase: LoginPhase) = gate.withLock {
        if (attempt === active && generation == active.generation) {
            operation = null
            mutableState.value = mutableState.value.copy(phase = phase, failure = safeFailure(error))
        }
    }
    private suspend fun cancelOperation(active: Attempt, phase: LoginPhase) = withContext(NonCancellable) {
        gate.withLock {
            if (attempt === active && generation == active.generation) {
                operation = null
                mutableState.value = mutableState.value.copy(phase = phase)
            }
        }
    }
    private suspend fun rejectExpiredMfa(active: Attempt, payload: JsonObject) {
        if (!AuthPayload.mfaExpired(payload)) return
        gate.withLock {
            requireAttempt(active)
            // Do not cancel the current coroutine while reporting a terminal server rejection.
            generation++; attempt = null; operation = null
            val rejected = AuthPayload.failure(payload).failure
            val failure = rejected.copy(kind = FailureKind.CHALLENGE, message = "红果已结束本次短信验证，请重新获取验证码：${rejected.message}")
            mutableState.value = mutableState.value.copy(phase = LoginPhase.IDLE, outgoingSms = null, appCodeAvailable = false, failure = failure)
            throw AppException(failure)
        }
    }
    private fun requireSignedOut() { if (disk?.profile != null) invalid("请先退出当前账号", "ALREADY_LOGGED_IN") }
    private fun requireIdle() { if (operation?.isActive == true) invalid("正在验证，请稍候", "LOGIN_BUSY") }
    private fun requireAttempt(active: Attempt) { if (attempt !== active || generation != active.generation || disk?.profile != null) sessionChanged() }
    private fun cancelAttemptLocked() { generation++; qrJob?.cancel(); qrJob = null; operation?.cancel(); operation = null; attempt = null }
    private fun advanceFence(owner: String): RequestContext = RequestContext(owner, fence.get().accountRevision + 1).also(fence::set)
    private fun credentials(context: RequestContext, session: PassportSession) = CredentialSnapshot(context,
        session.device ?: PassportDeviceCrypto.newDevice(clock()).copy(deviceId = session.deviceId, installId = session.installId), session.cookies, session.token, session.registered)
    private fun hasCredentials(session: PassportSession) = session.token.isNotEmpty() || session.cookies["sessionid"].orEmpty().isNotEmpty() || session.cookies["sessionid_ss"].orEmpty().isNotEmpty()
    private fun invalid(message: String, code: String): Nothing = throw AppException(AppFailure(FailureKind.INVALID_INPUT, message, code = code))
    private fun sessionChanged(): Nothing = throw AppException(AppFailure(FailureKind.SESSION_CHANGED, "账号或登录会话已变更，请重试", code = "SESSION_CHANGED"))

    override suspend fun startQrLogin() {
        initialize()
        gate.withLock {
            requireSignedOut(); cancelAttemptLocked()
            val expected = generation
            val id = UUID.randomUUID().toString()
            mutableState.value = mutableState.value.copy(phase = LoginPhase.IDLE, outgoingSms = null, appCodeAvailable = false,
                qrLogin = QrLoginSession(id, QrLoginPhase.WAITING, "", clock() + ATTEMPT_TTL), smsDeliveryState = SmsDeliveryState.IDLE, failure = null)
            qrJob = scope.launch { runQr(expected, id) }
        }
    }

    private suspend fun runQr(expected: Long, id: String) {
        val web = protocol.newQrSession()
        try {
            withTimeout(ATTEMPT_TTL) {
                var data = qrJson("/passport/web/get_qrcode/", mapOf("next" to "${QrProtocol.BASE}/"), web)
                var token = AuthPayload.text(data["token"])
                var image = QrProtocol.image(AuthPayload.text(data["qrcode_index_url"])).ifEmpty { QrProtocol.image(AuthPayload.text(data["qrcode"])) }
                var expiry = QrProtocol.expiry(data["expire_time"], clock())
                if (token.isEmpty() || token.length > 8192 || image.isEmpty()) AuthPayload.invalid("扫码登录响应缺少有效二维码", "QR_IMAGE")
                if (expiry <= clock()) { updateQr(expected, id, QrLoginPhase.EXPIRED, "", expiry); return@withTimeout }
                updateQr(expected, id, QrLoginPhase.WAITING, image, expiry)
                while (true) {
                    delay(qrPollIntervalMs)
                    data = try { qrJson("/passport/web/check_qrconnect/", mapOf("next" to "${QrProtocol.BASE}/", "token" to token), web) }
                    catch (error: CancellationException) { throw error }
                    catch (error: Exception) { updateQr(expected, id, failure = safeFailure(error).copy(message = "连接暂时中断，正在重试")); continue }
                    updateQr(expected, id)
                    when (AuthPayload.text(data["status"])) {
                        "", "1", "new", "pending" -> Unit
                        "2", "scanned" -> updateQr(expected, id, QrLoginPhase.SCANNED)
                        "4", "cancelled", "canceled" -> { updateQr(expected, id, QrLoginPhase.CANCELED, ""); return@withTimeout }
                        "5", "expired" -> {
                            val nextToken = AuthPayload.text(data["token"])
                            val nextImage = QrProtocol.image(AuthPayload.text(data["qrcode_index_url"])).ifEmpty { QrProtocol.image(AuthPayload.text(data["qrcode"])) }
                            val nextExpiry = QrProtocol.expiry(data["expire_time"], clock())
                            if (nextToken.isNotEmpty() && nextToken.length <= 8192 && nextImage.isNotEmpty() && nextExpiry > clock()) {
                                token = nextToken; image = nextImage; expiry = nextExpiry; updateQr(expected, id, QrLoginPhase.WAITING, image, expiry)
                            } else { updateQr(expected, id, QrLoginPhase.EXPIRED, ""); return@withTimeout }
                        }
                        "3", "confirmed" -> {
                            updateQr(expected, id, QrLoginPhase.CONFIRMED)
                            withTimeout(45_000) { completeQr(expected, data, web) }
                            return@withTimeout
                        }
                        else -> AuthPayload.invalid("扫码登录状态无效，请重新获取二维码", "QR_STATUS")
                    }
                }
            }
        } catch (error: TimeoutCancellationException) { updateQr(expected, id, QrLoginPhase.EXPIRED, "", failure = AppFailure(FailureKind.TIMEOUT, "二维码已过期，请重新获取", code = "QR_EXPIRED"))
        } catch (error: CancellationException) { throw error
        } catch (error: Exception) { updateQr(expected, id, QrLoginPhase.FAILED, "", failure = safeFailure(error))
        } finally { web.close() }
    }

    private suspend fun qrJson(path: String, params: Map<String, String>, web: AccountQrSession): JsonObject {
        val response = qrGet(QrProtocol.requestUrl(path, params), web)
        if (response.status != 200) throw NetworkException(NetworkFailure.HTTP, "QR_HTTP", response.status, response.retryAfterSeconds)
        if (response.body.toByteArray().size > 2 * 1024 * 1024) AuthPayload.invalid("扫码登录响应过大", "QR_RESPONSE")
        val payload = runCatching { Json.parseToJsonElement(response.body) as? JsonObject }.getOrNull() ?: AuthPayload.invalid("扫码登录响应无效", "QR_RESPONSE")
        if (!AuthPayload.success(payload) || AuthPayload.text(payload["code"]).let { it.isNotEmpty() && it != "0" }) throw AuthPayload.failure(payload)
        return AuthPayload.data(payload)
    }

    private suspend fun qrGet(url: String, web: AccountQrSession): WebResponse {
        return web.request(QrProtocol.redirect(url))
    }

    private suspend fun completeQr(expected: Long, confirmation: JsonObject, web: AccountQrSession) {
        var redirect = AuthPayload.text(confirmation["redirect_url"])
        if (redirect.isNotEmpty()) {
            var url = QrProtocol.redirect(redirect)
            var complete = false
            repeat(5) {
                if (!complete) {
                    val response = qrGet(url, web)
                    if (response.status == 200) complete = true
                    else if (response.status in setOf(301, 302, 303, 307, 308) && !response.location.isNullOrEmpty()) url = QrProtocol.redirect(response.location, url)
                    else AuthPayload.invalid("登录确认未完成，请重新扫码", "QR_CONFIRMATION")
                }
            }
            if (!complete) AuthPayload.invalid("登录确认跳转次数过多", "QR_REDIRECT_LIMIT")
        }
        val confirmedCookies = web.rootCookies()
        if (confirmedCookies["sessionid"].orEmpty().isEmpty() && confirmedCookies["sessionid_ss"].orEmpty().isEmpty()) AuthPayload.invalid("扫码登录缺少会话凭证", "QR_CREDENTIALS")
        val profileData = qrJson("/passport/account/info/v2/", emptyMap(), web)
        val uid = AuthPayload.uid(buildJsonObject { put("data", profileData) })
        val registered = protocol.register(PassportSession("", "", device = PassportDeviceCrypto.newDevice(clock())))
        val merged = registered.cookies.toMutableMap().apply { putAll(web.rootCookies().filterKeys { it != "install_id" }) }
        val session = PassportSession(registered.deviceId, registered.installId, merged, registered.token, registered.device, registered.registered)
        val profile = AccountProfile(uid, AuthPayload.text(profileData["name"]).ifEmpty { AuthPayload.text(profileData["screen_name"]) }.ifEmpty { AuthPayload.text(profileData["username"]) }.ifEmpty { "红果用户" }, AuthPayload.text(profileData["avatar_url"]))
        commitAccount(expected, session, profile, LoginMethod.QR_CODE)
    }

    private suspend fun updateQr(expected: Long, id: String, phase: QrLoginPhase? = null, image: String? = null, expiry: Long? = null, failure: AppFailure? = null) = gate.withLock {
        if (generation != expected || disk?.profile != null || mutableState.value.qrLogin?.id != id) return@withLock
        val current = mutableState.value.qrLogin!!
        mutableState.value = mutableState.value.copy(qrLogin = current.copy(phase = phase ?: current.phase, image = image ?: current.image,
            expiresAtMs = expiry ?: current.expiresAtMs, failure = failure), failure = failure)
    }

    companion object {
        private const val ATTEMPT_TTL = 600_000L
        private fun publicException(error: Exception): AppException = if (error is AppException) error else AppException(safeFailure(error))
        internal fun safeFailure(error: Exception): AppFailure = when (error) {
            is AppException -> error.failure
            is NetworkException -> AppFailure(when (error.kind) {
                NetworkFailure.INPUT -> FailureKind.INVALID_INPUT; NetworkFailure.HTTP -> FailureKind.HTTP; NetworkFailure.TIMEOUT -> FailureKind.TIMEOUT
                NetworkFailure.TLS -> FailureKind.TLS; NetworkFailure.CONNECTION -> FailureKind.NETWORK; NetworkFailure.SCHEMA -> FailureKind.INVALID_DATA
                NetworkFailure.SIGNATURE -> FailureKind.SIGNATURE; NetworkFailure.BUSINESS -> FailureKind.BUSINESS; NetworkFailure.AUTH -> FailureKind.LOGIN_REQUIRED; NetworkFailure.RATE_LIMIT -> FailureKind.RATE_LIMITED
            }, when (error.kind) { NetworkFailure.RATE_LIMIT -> "操作过于频繁，请稍后重试"; NetworkFailure.TIMEOUT -> "连接超时，请重试"; NetworkFailure.AUTH -> "登录状态已失效，请重新登录"; else -> "账号请求未完成，请重试" },
                code = error.code, httpStatus = error.status, retryAfterMs = error.retryAfterSeconds?.toLong()?.times(1000), retryable = error.kind in setOf(NetworkFailure.CONNECTION, NetworkFailure.TIMEOUT), networkReason = error.networkReason, responseBytes = error.responseBytes)
            else -> AppFailure(FailureKind.INVALID_DATA, "账号操作未完成，请重试", code = "ACCOUNT_FAILURE")
        }
    }
}
