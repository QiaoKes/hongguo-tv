package rocks.aston.hongguotv.core.model

/** Identifies the store a result may update. Empty ownerId is the guest namespace. */
data class RequestContext(val ownerId: String, val accountRevision: Long) {
    val isGuest: Boolean get() = ownerId.isEmpty()
}

enum class FailureKind {
    INVALID_INPUT, LOGIN_REQUIRED, SESSION_CHANGED, CHALLENGE, PERMISSION, LOCKED,
    BUSINESS, RATE_LIMITED, HTTP, NETWORK, TLS, TIMEOUT, INVALID_DATA, SIGNATURE,
    RULE_VALIDATION, RULE_RUNTIME, MEDIA_RANGE, MEDIA_LAYOUT, DECRYPTION, CACHE,
    DECODER, OUTPUT, STORAGE, MIGRATION,
}

/** Transport facts only; no URL, upstream message or request/account identity. */
enum class NetworkReason { DNS, TLS, TIMEOUT, REFUSED, RESET, UNREACHABLE, CONNECTION, INTERRUPTED }

/** One preceding Range attempt, without messages or recursively nested failures. */
data class PreparationFailureEvidence(
    val kind: FailureKind,
    val code: String? = null,
    val stage: String? = null,
    val httpStatus: Int? = null,
    val networkReason: NetworkReason? = null,
    val responseBytes: Long? = null,
)

/** Safe, structured failure. Producers must not put credentials or signed URLs in message. */
data class AppFailure(
    val kind: FailureKind,
    val message: String,
    val code: String? = null,
    val stage: String? = null,
    val httpStatus: Int? = null,
    val retryable: Boolean = false,
    val retryAfterMs: Long? = null,
    val networkReason: NetworkReason? = null,
    /** Actual received body size, when known. Null is not an empty response. */
    val responseBytes: Long? = null,
    val precedingRangeFailure: PreparationFailureEvidence? = null,
)

class AppException(val failure: AppFailure) : Exception(failure.message)

/** Coroutines cancellation is thrown unchanged, never represented as a failed API read. */
sealed interface LoadState {
    data object Idle : LoadState
    data object Loading : LoadState
    data object Ready : LoadState
    data class Failed(val failure: AppFailure) : LoadState
}

enum class MutationAcknowledgement { LOCAL_COMMITTED, SYNC_PENDING, SERVER_CONFIRMED }

data class MutationReceipt(
    val context: RequestContext,
    val acknowledgement: MutationAcknowledgement,
    val pendingCount: Int = 0,
)

/** An endpoint-owned continuation; queryKey prevents reuse with different filters/owner. */
sealed interface PageCursor {
    val queryKey: String

    data class Category(
        override val queryKey: String,
        val offset: Long,
        val sessionId: String?,
        val shownIds: List<String> = emptyList(),
    ) : PageCursor

    data class Recommendation(
        override val queryKey: String,
        val offset: Long,
        val sessionId: String?,
        val cellId: String,
        val planId: String,
        val shownIds: List<String> = emptyList(),
    ) : PageCursor

    data class Rank(
        override val queryKey: String,
        val offset: Long,
        val sessionId: String?,
        val nextCursor: String?,
    ) : PageCursor

    data class NewSeries(
        override val queryKey: String,
        val offset: Long,
        val sessionId: String?,
    ) : PageCursor

    data class SearchApp(
        override val queryKey: String,
        val offset: Long,
        val searchId: String?,
        val passback: String?,
    ) : PageCursor

    data class SearchWeb(override val queryKey: String, val consumedPages: Int) : PageCursor

    /** Null subscribeOffset on the first calendar call means omit it, not send zero. */
    data class Subscription(
        override val queryKey: String,
        val offset: Long,
        val sessionId: String?,
        val subscribeOffset: Long?,
    ) : PageCursor

    data class Opaque(
        override val queryKey: String,
        val endpoint: String,
        val value: String,
    ) : PageCursor
}

data class Page<T>(
    val items: List<T>,
    val nextCursor: PageCursor? = null,
    val hasMore: Boolean = nextCursor != null,
    val total: Long? = null,
)
