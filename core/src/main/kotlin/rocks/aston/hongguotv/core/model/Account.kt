package rocks.aston.hongguotv.core.model

import kotlinx.coroutines.flow.StateFlow

data class AccountProfile(val uid: String, val name: String, val avatar: String = "", val phone: String = "")

data class PassportDevice(
    val deviceId: String,
    val installId: String,
    val cdid: String,
    val clientUdid: String,
    val openUdid: String,
    val createdAtMs: Long,
)

/** Captured once per request; never log this object or serialize it into a UI state. */
class CredentialSnapshot(
    val context: RequestContext,
    val device: PassportDevice,
    cookies: Map<String, String>,
    val token: String?,
    val registered: Boolean,
) {
    val cookies: Map<String, String> = cookies.toMap()
    override fun toString(): String = "CredentialSnapshot(context=$context, redacted=true)"
}

interface CredentialProvider {
    suspend fun snapshot(context: RequestContext): CredentialSnapshot
    /** Null cookie deletes it; absent token keeps it, while empty token explicitly clears it. */
    suspend fun commitResponse(snapshot: CredentialSnapshot, cookies: Map<String, String?>, token: String? = null)
    /** Response changes may commit only while this snapshot still owns the account. */
    suspend fun updateCookies(snapshot: CredentialSnapshot, cookies: Map<String, String>) {
        commitResponse(snapshot, cookies)
    }
}

enum class LoginMethod { PHONE_CODE, QR_CODE, APP_CODE }
enum class LoginPhase { IDLE, REQUESTING_CODE, CODE_SENT, VERIFYING, MFA_REQUIRED, AUTHENTICATED, FAILED }
enum class SmsDeliveryState { IDLE, PREPARING, UNCERTAIN, SENT, REJECTED, RATE_LIMITED }
enum class QrLoginPhase { WAITING, SCANNED, CONFIRMED, EXPIRED, CANCELED, FAILED }

data class QrLoginSession(
    val id: String,
    val phase: QrLoginPhase,
    val image: String,
    val expiresAtMs: Long,
    val failure: AppFailure? = null,
)

/** The protocol's encrypted identifiers remain private to the account implementation. */
data class OutgoingSmsChallenge(
    val destination: String,
    val content: String,
    val qr: String,
    val safetyDeadlineMs: Long?,
)

data class GuestHistoryAvailability(val total: Int = 0, val available: Int = 0)
data class GuestHistoryImport(val imported: Int, val remaining: Int)

data class AccountState(
    val context: RequestContext,
    val profile: AccountProfile? = null,
    val loginMethod: LoginMethod? = null,
    val phase: LoginPhase = LoginPhase.IDLE,
    val phone: String = "",
    val countryCode: String = "+86",
    val retryAtMs: Long? = null,
    val outgoingSms: OutgoingSmsChallenge? = null,
    val qrLogin: QrLoginSession? = null,
    val qrLoginAvailable: Boolean = false,
    val appCodeAvailable: Boolean = false,
    val guestHistory: GuestHistoryAvailability = GuestHistoryAvailability(),
    val failure: AppFailure? = null,
    val smsDeliveryState: SmsDeliveryState = SmsDeliveryState.IDLE,
) {
    val loggedIn: Boolean get() = profile != null && !context.isGuest
}

interface AccountRepository {
    val state: StateFlow<AccountState>
    suspend fun initialize()
    suspend fun refresh(context: RequestContext)
    suspend fun requestPhoneCode(phone: String, countryCode: String)
    suspend fun loginWithPhoneCode(phone: String, countryCode: String, code: String)
    /** Bind the code to the current form, including when no SMS attempt exists. */
    suspend fun loginWithAppCode(phone: String, countryCode: String, code: String)
    suspend fun confirmOutgoingSms()
    suspend fun startQrLogin()
    suspend fun cancelLogin()
    suspend fun logout(context: RequestContext)
    suspend fun importGuestHistory(context: RequestContext): GuestHistoryImport
}
