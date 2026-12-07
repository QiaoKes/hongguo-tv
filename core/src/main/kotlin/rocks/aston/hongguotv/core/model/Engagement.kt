package rocks.aston.hongguotv.core.model

data class EngagementMetadata(
    val contentType: String,
    val videoCategoryType: String? = null,
    val tags: List<String> = emptyList(),
)

/** Null upstream counts mean unavailable; they must not be displayed as zero. */
data class Engagement(
    val seriesId: String,
    val videoId: String,
    val likes: Long? = null,
    val favorites: Long? = null,
    val comments: Long? = null,
    val episodeCover: String? = null,
    val metadata: EngagementMetadata? = null,
    val rankBadge: String? = null,
)

enum class DiscussionKind { COMMENT, DANMAKU, REPLY }
data class DiscussionItem(
    val id: String,
    val text: String,
    val author: String,
    val avatar: String = "",
    val createdAtMs: Long,
    val likes: Long = 0,
    val replies: Long = 0,
    val offsetMs: Long? = null,
    val liked: Boolean = false,
    val own: Boolean = false,
)

data class DiscussionQuery(
    val seriesId: String,
    val videoId: String,
    val kind: DiscussionKind,
    val parentId: String? = null,
    val windowStartMs: Long? = null,
    val windowEndMs: Long? = null,
    val durationMs: Long? = null,
)

data class DiscussionPage(
    val page: Page<DiscussionItem>,
    val total: Long?,
    val windowEndMs: Long? = null,
)

data class DiscussionPublication(
    val seriesId: String,
    val videoId: String,
    val kind: DiscussionKind,
    val text: String,
    val parentId: String? = null,
    val offsetMs: Long? = null,
)

interface EngagementRepository {
    suspend fun engagement(context: RequestContext, seriesId: String, videoId: String): Engagement
    suspend fun discussions(context: RequestContext, query: DiscussionQuery, cursor: PageCursor? = null): DiscussionPage
    /** Writes are acknowledged only by an upstream returned ID and are never automatically retried. */
    suspend fun publish(context: RequestContext, publication: DiscussionPublication): DiscussionItem
    suspend fun setDiscussionLike(context: RequestContext, itemId: String, liked: Boolean): MutationReceipt
    suspend fun deleteDiscussion(context: RequestContext, itemId: String): MutationReceipt
}
