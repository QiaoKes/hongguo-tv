package rocks.aston.hongguotv.core.model

import kotlinx.coroutines.flow.StateFlow

/** Resolver capability policy, independent of the codec returned in a rendition. */
enum class CodecMode(val wireValue: String) { DEFAULT("default"), AUTO("auto"), SOFTWARE("software") }
enum class ReadingMode { AUTO, RANGE, SEQUENTIAL }
enum class MediaPurpose { PLAYBACK, PREFETCH }

data class ResolveRequest(
    val context: RequestContext,
    val videoId: String,
    val codecMode: CodecMode = CodecMode.DEFAULT,
    val contentType: String = "1004",
    val seriesId: String? = null,
    val requestedQuality: String? = null,
    val allowQualityFallback: Boolean = true,
    val providerScene: String = "player",
)

/** Secret-bearing rule result. Only rules/media consume this; never publish in playback UI state. */
class ResolvedRendition(
    val mainUrl: String,
    backupUrls: List<String> = emptyList(),
    contentKey: ByteArray? = null,
    val quality: String,
    val codec: String,
    val width: Int,
    val height: Int,
    val durationMs: Long?,
    val expiresAtMs: Long? = null,
) {
    val backupUrls: List<String> = backupUrls.toList()
    private val key: ByteArray? = contentKey?.copyOf()
    fun contentKey(): ByteArray? = key?.copyOf()
    override fun toString(): String = "ResolvedRendition(quality=$quality, codec=$codec, width=$width, height=$height, redacted=true)"
}

interface PlaybackResolver {
    suspend fun openSequence(request: ResolveRequest): PlaybackResolveSequence
    suspend fun resolve(request: ResolveRequest): List<ResolvedRendition> =
        openSequence(request).use { it.next() }
}

/** One preparation owns this cursor and its cumulative model-resolution time budget. */
interface PlaybackResolveSequence : AutoCloseable {
    /** Media failure feedback permits the next provider only under the retained fallback policy. */
    suspend fun next(previousFailure: AppFailure? = null): List<ResolvedRendition>
    /** Successful byte preparation, rather than parsing a model, trains provider preference. */
    fun markPrepared()
    override fun close()
}

data class MediaRequest(
    val context: RequestContext,
    val seriesId: String,
    val videoId: String,
    val contentType: String = "1004",
    val quality: String? = null,
    val codecMode: CodecMode = CodecMode.DEFAULT,
    val readingMode: ReadingMode = ReadingMode.AUTO,
    val allowQualityFallback: Boolean = true,
    val purpose: MediaPurpose = MediaPurpose.PLAYBACK,
)

data class MediaDiagnostics(
    val cacheHit: Boolean = false,
    val cachedBytes: Long = 0,
    val sourceBytes: Long? = null,
    val rangeFallback: Boolean = false,
    val readingMode: ReadingMode = ReadingMode.AUTO,
    val preparationMs: Long? = null,
    val safeEvents: List<String> = emptyList(),
    /** Response emitted by the app-owned media endpoint for this media ID only. */
    val localHttpStatus: Int? = null,
    val localHttpStatusAtMs: Long? = null,
)

/** uri is an application-owned media endpoint, never an upstream signed URL. */
data class PreparedMedia(
    val id: String,
    val seriesId: String,
    val videoId: String,
    val uri: String,
    val quality: String,
    val availableQualities: List<String>,
    val codec: String,
    val width: Int,
    val height: Int,
    val durationMs: Long?,
    val expiresAtMs: Long?,
    val diagnostics: MediaDiagnostics,
)

interface MediaLease : AutoCloseable {
    val media: PreparedMedia
    /** Idempotent; cancellation/close releases references without evicting another active lease. */
    override fun close()
}

data class MediaCacheState(val bytes: Long, val entries: Int, val activeLeases: Int)

interface MediaRepository {
    val cacheState: StateFlow<MediaCacheState>
    /** A bounded current-media diagnostic read. Null means unavailable, never another source's last error. */
    fun diagnostics(mediaId: String): MediaDiagnostics? = null
    suspend fun prepare(request: MediaRequest): MediaLease
    /** Demux/decrypt/cache preparation only; this must not allocate a decoder. */
    suspend fun prefetch(request: MediaRequest): MediaLease
    suspend fun clearCache()
    suspend fun close()
}

data class PlaybackIdentity(val accountRevision: Long, val sessionRevision: Long)
data class PlaybackSourceIdentity(val playback: PlaybackIdentity, val sourceRevision: Long, val mediaId: String)
enum class PlaybackPhase { IDLE, PREPARING, BUFFERING, PLAYING, PAUSED, ENDED, FAILED, RELEASED }
enum class HardwareDecode { UNKNOWN, SOFTWARE, HARDWARE, HARDWARE_COPY }
enum class OutputPath { UNKNOWN, SURFACE_DIRECT, SURFACE_COPY }

data class PlaybackDiagnostics(
    val requestedDecode: DecodeMode = DecodeMode.AUTO,
    val actualDecode: HardwareDecode = HardwareDecode.UNKNOWN,
    val decoderName: String? = null,
    val outputPath: OutputPath = OutputPath.UNKNOWN,
    val videoOutput: String? = null,
    val firstFrameAtMs: Long? = null,
    val droppedFrames: Long = 0,
    val media: MediaDiagnostics? = null,
    val safeEvents: List<String> = emptyList(),
)

data class PlaybackSnapshot(
    val identity: PlaybackIdentity?,
    val source: PlaybackSourceIdentity? = null,
    val phase: PlaybackPhase = PlaybackPhase.IDLE,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val bufferedUntilMs: Long = 0,
    val speed: Double = 1.0,
    val firstFrameReady: Boolean = false,
    val diagnostics: PlaybackDiagnostics = PlaybackDiagnostics(),
    val failure: AppFailure? = null,
)
