package rocks.aston.hongguotv.core.model

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

enum class PhoneInputPurpose { SEARCH, PHONE_NUMBER, VERIFICATION_CODE, APP_CODE, COMMENT, DANMAKU, REPLY }
enum class PhoneInputPhase { WAITING, RECEIVED, EXPIRED, CANCELED, FAILED }

/** Bookmark capability is persistent; a foreground lease is a separate renewable capability. */
data class PhoneSearchBookmark(val url: String, val qr: String, val port: Int)
data class PhoneInputLease(val id: String, val purpose: PhoneInputPurpose, val expiresAtMs: Long)
data class PhoneInputSession(
    val id: String,
    val purpose: PhoneInputPurpose,
    val phase: PhoneInputPhase,
    val qr: String,
    val expiresAtMs: Long?,
    val failure: AppFailure? = null,
)

data class PhoneInputSubmission(
    val id: String,
    val sessionId: String,
    val purpose: PhoneInputPurpose,
    val value: String,
    val countryCode: String? = null,
)

data class PhoneInputState(
    val bookmark: PhoneSearchBookmark? = null,
    val foregroundLease: PhoneInputLease? = null,
    val editor: PhoneInputSession? = null,
    val failure: AppFailure? = null,
)

interface PhoneInputRepository {
    val state: StateFlow<PhoneInputState>
    val submissions: Flow<PhoneInputSubmission>
    suspend fun initialize()
    suspend fun acquireSearchLease(): PhoneInputLease
    suspend fun renewSearchLease(leaseId: String): PhoneInputLease
    suspend fun releaseSearchLease(leaseId: String)
    suspend fun startEditor(purpose: PhoneInputPurpose, initialValue: String = "", countryCode: String = "+86"): PhoneInputSession
    suspend fun cancelEditor(sessionId: String)
    /** Acknowledge only the displayed session; a stale editor must never consume a newer result. */
    suspend fun acknowledge(submissionId: String, sessionId: String)
    suspend fun close()
}
