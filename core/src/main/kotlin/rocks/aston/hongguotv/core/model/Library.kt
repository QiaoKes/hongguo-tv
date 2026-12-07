package rocks.aston.hongguotv.core.model

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

data class LikedVideo(val videoId: String, val episode: Int, val likedAtMs: Long)

data class LibraryEntry(
    val drama: Drama,
    val episode: Int = 0,
    val videoId: String = "",
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val completed: Boolean = false,
    val lastPlayedAtMs: Long = 0,
    val favoriteAtMs: Long = 0,
    val likedAtMs: Long = 0,
    val likedVideos: List<LikedVideo> = emptyList(),
)

enum class SyncPhase { IDLE, PULLING, UPLOADING, COMPLETE, FAILED }
enum class SyncFailureStage { PULL, UPLOAD }
data class SyncState(
    val phase: SyncPhase = SyncPhase.IDLE,
    val pendingCount: Int = 0,
    val lastSyncedAtMs: Long? = null,
    val failureStage: SyncFailureStage? = null,
    val failure: AppFailure? = null,
)

data class LibraryState(
    val context: RequestContext,
    val entries: List<LibraryEntry> = emptyList(),
    val sync: SyncState = SyncState(),
    val load: LoadState = LoadState.Idle,
)

enum class LibraryKind { HISTORY, FAVORITES, LIKES, FOLLOWING, RESERVATIONS }
/** Emitted only after a durable explicit history deletion; null means every series. */
data class HistoryRemoval(val context: RequestContext, val seriesIds: Set<String>?)
enum class LibrarySort { RECENT, TITLE, PROGRESS }
enum class CompletionFilter { ALL, IN_PROGRESS, COMPLETED }
enum class ReservationFilter { ALL, ONLINE, UPCOMING }
data class LibraryQuery(
    val kind: LibraryKind,
    val sort: LibrarySort = LibrarySort.RECENT,
    val completion: CompletionFilter = CompletionFilter.ALL,
    val contentKind: ContentKind = ContentKind.ALL,
    val keyword: String = "",
    val reservation: ReservationFilter = ReservationFilter.ALL,
)

data class PlaybackProgress(
    val drama: Drama,
    val episode: Int,
    val videoId: String,
    val positionMs: Long,
    val durationMs: Long,
    val completed: Boolean,
    val playedAtMs: Long,
)

data class FollowState(val seriesId: String, val followed: Boolean, val count: Long? = null)
data class ReservationState(val seriesId: String, val reservationId: String?, val reserved: Boolean)
enum class NotificationKind { SERIES_UPDATE, RESERVATION, SYSTEM, UNKNOWN }
data class NotificationItem(
    val id: String,
    val kind: NotificationKind,
    val title: String,
    val message: String,
    val createdAtMs: Long,
    val read: Boolean,
    val seriesId: String? = null,
    val reservationId: String? = null,
    val drama: Drama? = null,
    val episode: Int? = null,
    val popupSeen: Boolean = false,
)

data class NotificationInbox(
    val items: List<NotificationItem>,
    val unreadCount: Int,
    val checkedAtMs: Long?,
    val stale: Boolean = false,
    val failure: AppFailure? = null,
)

/** Day uses the device-local ISO calendar date; elapsed time never comes from wall-clock deltas. */
data class WatchSegment(val day: String, val durationMs: Long, val kind: ContentKind, val genre: String)
data class WatchBatch(val id: String, val revision: String, val segments: List<WatchSegment>)
data class WatchDay(
    val day: String,
    val durationMs: Long,
    val byKind: Map<ContentKind, Long>,
    val byGenre: Map<String, Long>,
)

data class WatchStatistics(
    val context: RequestContext,
    val revision: String,
    val sinceMs: Long,
    val resetAtMs: Long?,
    val days: List<WatchDay>,
)

interface LibraryRepository {
    val state: StateFlow<LibraryState>
    fun observeStatistics(context: RequestContext): Flow<WatchStatistics>
    suspend fun load(context: RequestContext)
    suspend fun page(context: RequestContext, query: LibraryQuery, cursor: PageCursor? = null): Page<LibraryEntry>
    suspend fun progress(context: RequestContext, seriesId: String): LibraryEntry?
    suspend fun saveProgress(context: RequestContext, progress: PlaybackProgress): MutationReceipt
    suspend fun setFavorite(context: RequestContext, drama: Drama, favorite: Boolean): MutationReceipt
    suspend fun setVideoLike(context: RequestContext, drama: Drama, videoId: String, episode: Int, liked: Boolean): MutationReceipt
    suspend fun remove(context: RequestContext, kind: LibraryKind, seriesIds: Set<String>): MutationReceipt
    suspend fun clear(context: RequestContext, kind: LibraryKind): MutationReceipt
    suspend fun synchronize(context: RequestContext)
    suspend fun setFollow(context: RequestContext, drama: Drama, followed: Boolean): FollowState
    suspend fun setReservation(context: RequestContext, drama: Drama, reserved: Boolean): ReservationState
    suspend fun notifications(context: RequestContext, forceRefresh: Boolean = false): NotificationInbox
    suspend fun markNotificationsRead(context: RequestContext, ids: Set<String>)
    suspend fun markNotificationPopupsSeen(context: RequestContext, ids: Set<String>)
    suspend fun recordWatch(context: RequestContext, batch: WatchBatch)
    suspend fun resetStatistics(context: RequestContext): WatchStatistics
}
