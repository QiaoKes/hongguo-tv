package rocks.aston.hongguotv.core.media

import rocks.aston.hongguotv.core.playback.SwitchTiming
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import rocks.aston.hongguotv.core.model.AppException
import rocks.aston.hongguotv.core.model.AppFailure
import rocks.aston.hongguotv.core.model.FailureKind
import rocks.aston.hongguotv.core.model.MediaCacheState
import rocks.aston.hongguotv.core.model.MediaDiagnostics
import rocks.aston.hongguotv.core.model.MediaLease
import rocks.aston.hongguotv.core.model.MediaPurpose
import rocks.aston.hongguotv.core.model.MediaRepository
import rocks.aston.hongguotv.core.model.MediaRequest
import rocks.aston.hongguotv.core.model.PlaybackResolver
import rocks.aston.hongguotv.core.model.PreparedMedia
import rocks.aston.hongguotv.core.model.PreparationFailureEvidence
import rocks.aston.hongguotv.core.model.ReadingMode
import rocks.aston.hongguotv.core.model.ResolveRequest
import rocks.aston.hongguotv.core.model.ResolvedRendition

/** Shared preparation, bounded caches and byte leases; no decoder or account credentials live here. */
class NativeMediaRepository(
    cacheDirectory: File,
    parentScope: CoroutineScope,
    private val resolver: PlaybackResolver,
    mediaClient: OkHttpClient,
    private val maxCacheBytes: Long = CencMp4.MAX_FILE,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 },
    private val wallClockMs: () -> Long = System::currentTimeMillis,
) : MediaRepository {
    private val guard = Any()
    private val lifetime = SupervisorJob(parentScope.coroutineContext[Job])
    private val scope = CoroutineScope(parentScope.coroutineContext + lifetime + Dispatchers.IO)
    private val transport = MediaTransport(mediaClient)
    private val disk = MediaDisk(cacheDirectory)
    private val jobs = linkedMapOf<String, Preparation>()
    private data class RejectedRange(val key: String, val at: Long, val failure: AppFailure)
    private var rejectedRange: RejectedRange? = null
    private val endpoints = mutableMapOf<String, Preparation>()
    private var closed = false
    private val mutableCache = MutableStateFlow(MediaCacheState(0, 0, 0))
    override val cacheState: StateFlow<MediaCacheState> = mutableCache.asStateFlow()
    private val server = LoopbackMediaServer(scope, ::acquireRead, wallClockMs)

    override fun diagnostics(mediaId: String): MediaDiagnostics? = synchronized(guard) {
        if (closed) return@synchronized null
        val entry = endpoints[mediaId]?.entry ?: return@synchronized null
        val status = server.status(mediaId)
        MediaDiagnostics(cachedBytes = entry.bytes.cachedBytes, sourceBytes = entry.bytes.byteLength,
            readingMode = entry.mode, preparationMs = entry.preparationMs,
            localHttpStatus = status?.status, localHttpStatusAtMs = status?.atMs)
    }

    init {
        require(maxCacheBytes in 1..CencMp4.MAX_FILE)
        scope.launch {
            while (isActive) {
                delay(60_000)
                reclaim(synchronized(guard) { cleanupLocked() })
            }
        }
    }

    override suspend fun prefetch(request: MediaRequest): MediaLease = prepare(request.copy(purpose = MediaPurpose.PREFETCH))

    override suspend fun prepare(request: MediaRequest): MediaLease {
        currentCoroutineContext().ensureActive()
        val normalized = normalize(request)
        val mode = when (normalized.readingMode) {
            ReadingMode.AUTO -> if (normalized.purpose == MediaPurpose.PREFETCH) ReadingMode.SEQUENTIAL else ReadingMode.RANGE
            else -> normalized.readingMode
        }
        try {
            if (mode == ReadingMode.RANGE && normalized.purpose == MediaPurpose.PLAYBACK) {
                completedFull(normalized)?.let { return it }
            }
            return try { prepareMode(normalized, mode) }
            catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                // A layout/validator limitation can be repaired by whole-file preparation;
                // a resolver/auth/business failure cannot spend a second source budget.
                val stage = when (error) {
                    is MediaFailure -> error.stage.wire
                    is AppException -> error.failure.stage
                    else -> null
                }
                if (mode != ReadingMode.RANGE || normalized.purpose != MediaPurpose.PLAYBACK || stage != "range_init") throw error
                val full = try { prepareMode(normalized, ReadingMode.SEQUENTIAL) }
                catch (cancel: CancellationException) { throw cancel }
                catch (fullError: Exception) {
                    fun publicFailure(error: Exception) = when (error) {
                        is AppException -> error.failure
                        is MediaFailure -> error.publicFailure().failure
                        else -> null
                    }
                    val current = publicFailure(fullError)
                    val previous = publicFailure(error)
                    if (current != null && previous != null) throw AppException(current.copy(precedingRangeFailure =
                        PreparationFailureEvidence(previous.kind, previous.code, previous.stage, previous.httpStatus,
                            previous.networkReason, previous.responseBytes)))
                    throw fullError
                }
                WrappedLease(full, full.media.copy(diagnostics = full.media.diagnostics.copy(rangeFallback = true)))
            }
        } catch (error: CancellationException) { throw error }
        catch (error: MediaFailure) { throw error.publicFailure() }
    }

    @OptIn(DelicateCoroutinesApi::class)
    private suspend fun prepareMode(request: MediaRequest, mode: ReadingMode): MediaLease {
        val key = cacheKey(request, mode)
        while (true) {
            currentCoroutineContext().ensureActive()
            var obsolete: List<File> = emptyList()
            val plan = synchronized(guard) {
                checkOpen()
                // Only hand off a recent structural rejection. Never replay transient HTTP,
                // auth or transport errors, and prefer an existing producer over this hint.
                if (mode == ReadingMode.RANGE) {
                    rejectedRange?.takeIf { it.key == key }?.let { rejection ->
                        rejectedRange = null
                        if (jobs[key] == null && request.purpose == MediaPurpose.PLAYBACK && nowMs() - rejection.at in 0L until 15_000L)
                            throw AppException(rejection.failure)
                    }
                }
                obsolete = cleanupLocked()
                val existing = jobs[key]
                if (existing != null && !existing.complete && existing.worker?.isCancelled == true)
                    AwaitPlan(existing, cleanupOnly = true, cacheHit = false)
                else {
                    val record = existing ?: Preparation(key, token(), request, mode, nowMs()).also { fresh ->
                        jobs[key] = fresh
                        // Even cancellation before dispatch must run the producer's cleanup
                        // and complete cleaned; otherwise a same-key retry waits forever.
                        fresh.worker = scope.launch(start = CoroutineStart.ATOMIC) { runPreparation(fresh) }
                    }
                    record.waiters++
                    record.accessedAt = nowMs()
                    AwaitPlan(record, cleanupOnly = false, cacheHit = record.entry != null)
                }
            }
            reclaim(obsolete)
            if (plan.cleanupOnly) {
                // A canceled producer owns its files until its finalizer completes.
                plan.record.cleaned.await()
                continue
            }
            try {
                val entry = plan.record.ready.await()
                currentCoroutineContext().ensureActive()
                return synchronized(guard) {
                    checkOpen()
                    leaseLocked(plan.record, entry, plan.cacheHit)
                }
            } finally {
                val removed = synchronized(guard) {
                    plan.record.waiters--
                    if (plan.record.waiters == 0 && !plan.record.complete) plan.record.worker?.cancel()
                    cleanupLocked()
                }
                reclaim(removed)
            }
        }
    }

    private fun completedFull(request: MediaRequest): MediaLease? = synchronized(guard) {
        checkOpen()
        val record = jobs[cacheKey(request, ReadingMode.SEQUENTIAL)] ?: return@synchronized null
        val entry = record.entry ?: return@synchronized null
        if (!record.complete || !available(entry) || nowMs() - record.accessedAt >= FULL_TTL_MS) return@synchronized null
        leaseLocked(record, entry, cacheHit = true)
    }

    private suspend fun runPreparation(record: Preparation) {
        var entry: Entry? = null
        var failure: Throwable? = null
        val producer = currentCoroutineContext()[Job]!!
        try {
            entry = withTimeout(95_000) { createEntry(record) }
        } catch (_: TimeoutCancellationException) {
            failure = AppException(AppFailure(FailureKind.TIMEOUT, "媒体准备超时", "MEDIA_PREPARE_TIMEOUT", "prepare", retryable = true))
        } catch (error: Throwable) { failure = error }
        withContext(NonCancellable) {
            if (failure == null && !producer.isActive) failure = CancellationException("media preparation canceled")
            if (failure != null) {
                record.directory?.let { directory ->
                    try { deleteMediaDirectory(directory) }
                    catch (error: IOException) { failure.addSuppressed(error) }
                }
            }
            val removed = synchronized(guard) {
                record.complete = true
                record.entry = if (failure == null) entry else null
                record.accessedAt = nowMs()
                if (failure == null) {
                    endpoints[record.token] = record
                    record.ready.complete(entry!!)
                } else {
                    val reason = (failure as? AppException)?.failure
                    if (record.mode == ReadingMode.RANGE && record.request.purpose == MediaPurpose.PREFETCH &&
                        !record.evictWhenIdle && reason?.code == "RANGE_INIT_INVALID" && reason.stage == "range_init") {
                        rejectedRange = RejectedRange(record.key, record.accessedAt, reason)
                    }
                    record.ready.completeExceptionally(failure)
                }
                record.cleaned.complete(Unit)
                cleanupLocked()
            }
            reclaim(removed)
        }
    }

    private suspend fun createEntry(record: Preparation): Entry {
        currentCoroutineContext().ensureActive()
        val started = nowMs()
        val request = record.request
        val resolve = ResolveRequest(request.context, request.videoId, request.codecMode, request.contentType,
            request.seriesId, request.quality, request.allowQualityFallback,
            providerScene = if (request.purpose == MediaPurpose.PREFETCH) "preload" else "player")
        resolver.openSequence(resolve).use { sequence ->
            var previous: AppFailure? = null
            while (true) {
                val options = try {
                    sequence.next(previous)
                } catch (e: AppException) {
                    SwitchTiming.mark("resolve ${request.purpose} failed kind=${e.failure.kind} http=${e.failure.httpStatus} bytes=${e.failure.responseBytes}")
                    throw e
                }
                if (options.isEmpty()) throw AppException(AppFailure(FailureKind.INVALID_DATA,
                    "本集没有兼容的视频来源", "VIDEO_MODEL_NO_QUALITY", "source_select"))
                val selected = try { selectRendition(options, request.quality, request.allowQualityFallback) }
                catch (error: AppException) { previous = error.failure; continue }
                val qualities = options.filter { it.height > 0 && it.quality.isNotEmpty() }
                    .map { it.height }.distinct().sorted().map { "${it}P" }
                var last: MediaFailure? = null
                for (target in mediaUrls(selected)) {
                    currentCoroutineContext().ensureActive()
                    val candidate = selected.withUrl(target)
                    try {
                        val bytes = if (record.mode == ReadingMode.RANGE)
                            RangeSource.open(transport, candidate, warmStart = true) { resolver.resolve(resolve) }
                        else prepareFile(record, candidate)
                        currentCoroutineContext().ensureActive()
                        sequence.markPrepared()
                        return Entry(bytes, selected.quality, qualities, selected.codec, selected.width, selected.height,
                            selected.durationMs, record.mode, maxOf(0, nowMs() - started))
                    } catch (error: MediaFailure) {
                        SwitchTiming.mark("media-reject ${request.purpose} stage=${error.publicFailure().failure.stage}")
                        last = error
                        if (!error.sourceFallbackAllowed) break
                    }
                }
                previous = (last ?: MediaFailure(MediaStage.DOWNLOAD, MediaProblem.INVALID)).publicFailure().failure
            }
        }
    }

    private suspend fun prepareFile(record: Preparation, option: ResolvedRendition): MediaBytes {
        val directory = try { disk.directory(record.token) }
        catch (error: IOException) { throw MediaFailure(MediaStage.STORAGE, MediaProblem.STORAGE, cause = error) }
        record.directory = directory
        val file = File(directory, "media.mp4")
        val context = currentCoroutineContext()
        try {
            transport.read(option.mainUrl, timeoutMs = 90_000) { response ->
                if (response.status !in 200..299) throw MediaFailure(MediaStage.DOWNLOAD, MediaProblem.HTTP, response.status)
                if (response.contentLength > CencMp4.MAX_FILE) invalid(MediaStage.DOWNLOAD)
                val output = try { FileOutputStream(file, false) }
                catch (error: IOException) { throw MediaFailure(MediaStage.STORAGE, MediaProblem.STORAGE, cause = error) }
                output.use {
                    var length = 0L
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        context.ensureActive()
                        val count = response.body.read(buffer)
                        if (count < 0) break
                        length += count
                        if (length > CencMp4.MAX_FILE) invalid(MediaStage.DOWNLOAD)
                        try { output.write(buffer, 0, count) }
                        catch (error: IOException) { throw MediaFailure(MediaStage.STORAGE, MediaProblem.STORAGE, cause = error) }
                    }
                    if (length < 12) invalid(MediaStage.DOWNLOAD)
                    try { output.fd.sync() }
                    catch (error: IOException) { throw MediaFailure(MediaStage.STORAGE, MediaProblem.STORAGE, cause = error) }
                }
            }
        } catch (error: CancellationException) { throw error }
        catch (error: Exception) { throw mediaTransportFailure(MediaStage.DOWNLOAD, error) }
        context.ensureActive()
        val key = option.contentKey()
        if (key != null && key.isNotEmpty()) {
            try { CencMp4.decryptFile(file, key) { context.ensureActive() } }
            catch (error: CancellationException) { throw error }
            catch (error: MediaFormatException) { throw MediaFailure(MediaStage.DECRYPT, MediaProblem.DECRYPT, cause = error) }
            catch (error: IOException) { throw MediaFailure(MediaStage.STORAGE, MediaProblem.STORAGE, cause = error) }
            catch (error: Exception) { throw MediaFailure(MediaStage.DECRYPT, MediaProblem.DECRYPT, cause = error) }
        }
        context.ensureActive()
        return FileMediaBytes(file)
    }

    private fun leaseLocked(record: Preparation, entry: Entry, cacheHit: Boolean): MediaLease {
        record.leases++
        record.accessedAt = nowMs()
        updateStateLocked()
        val media = PreparedMedia(record.token, record.request.seriesId, record.request.videoId, server.uri(record.token),
            entry.quality, entry.qualities, entry.codec, entry.width, entry.height, entry.durationMs,
            wallClockMs() + if (entry.mode == ReadingMode.RANGE) RANGE_TTL_MS else FULL_TTL_MS,
            MediaDiagnostics(cacheHit, entry.bytes.cachedBytes, entry.bytes.byteLength,
                readingMode = entry.mode, preparationMs = entry.preparationMs))
        return object : MediaLease {
            private val released = AtomicBoolean(false)
            override val media: PreparedMedia = media
            override fun close() {
                if (!released.compareAndSet(false, true)) return
                release(record, reader = false)
            }
        }
    }

    private suspend fun acquireRead(token: String): MediaReadLease? = synchronized(guard) {
        if (closed) return@synchronized null
        val record = endpoints[token] ?: return@synchronized null
        val entry = record.entry ?: return@synchronized null
        if (!available(entry)) return@synchronized null
        record.readers++
        record.accessedAt = nowMs()
        MediaReadLease(entry.bytes) { release(record, reader = true) }
    }

    private fun release(record: Preparation, reader: Boolean) {
        val removed = synchronized(guard) {
            if (reader) record.readers-- else record.leases--
            record.accessedAt = nowMs()
            cleanupLocked()
        }
        reclaim(removed)
    }

    override suspend fun clearCache() {
        val removed = synchronized(guard) {
            rejectedRange = null
            jobs.values.forEach { it.evictWhenIdle = true }
            cleanupLocked()
        }
        withContext(Dispatchers.IO) { removed.forEach(::deleteMediaDirectory) }
    }

    override suspend fun close() {
        synchronized(guard) { if (closed) return; closed = true }
        server.close()
        lifetime.cancelAndJoin()
        withContext(NonCancellable + Dispatchers.IO) { disk.close() }
        synchronized(guard) { jobs.clear(); endpoints.clear(); updateStateLocked() }
    }

    /** The monitor is never held during network, decryption or file deletion. */
    private fun cleanupLocked(): List<File> {
        val removed = mutableListOf<File>()
        fun evict(record: Preparation) {
            jobs.remove(record.key)
            endpoints.remove(record.token)
            record.directory?.let(removed::add)
        }
        fun idle(record: Preparation) = record.complete && record.waiters == 0 && record.leases == 0 && record.readers == 0
        for (record in jobs.values.toList()) {
            val entry = record.entry
            val ttl = if (entry?.mode == ReadingMode.RANGE) RANGE_TTL_MS else FULL_TTL_MS
            if (idle(record) && (record.evictWhenIdle || entry == null || !available(entry) || nowMs() - record.accessedAt >= ttl)) evict(record)
        }
        var bytes = jobs.values.sumOf { it.entry?.bytes?.cachedBytes ?: 0 }
        for (record in jobs.values.filter(::idle).sortedBy { it.accessedAt }) {
            if (bytes <= maxCacheBytes) break
            bytes -= record.entry?.bytes?.cachedBytes ?: 0
            evict(record)
        }
        updateStateLocked()
        return removed
    }

    private fun updateStateLocked() {
        mutableCache.value = MediaCacheState(jobs.values.sumOf { it.entry?.bytes?.cachedBytes ?: 0 },
            jobs.values.count { it.entry != null }, jobs.values.sumOf { it.leases })
    }

    private fun reclaim(directories: List<File>) {
        if (directories.isEmpty()) return
        scope.launch { directories.forEach { runCatching { deleteMediaDirectory(it) } } }
    }

    private fun checkOpen() {
        if (closed || !lifetime.isActive) throw AppException(AppFailure(FailureKind.CACHE, "媒体缓存已关闭", "MEDIA_CLOSED", "cache"))
    }

    private fun available(entry: Entry): Boolean = (entry.bytes as? FileMediaBytes)?.available ?: true
    private data class AwaitPlan(val record: Preparation, val cleanupOnly: Boolean, val cacheHit: Boolean)
    private class Preparation(val key: String, val token: String, val request: MediaRequest, val mode: ReadingMode, var accessedAt: Long) {
        val ready = CompletableDeferred<Entry>()
        val cleaned = CompletableDeferred<Unit>()
        var worker: Job? = null
        var complete = false
        var entry: Entry? = null
        var waiters = 0
        var leases = 0
        var readers = 0
        var directory: File? = null
        var evictWhenIdle = false
    }
    /** Completed full files retain only safe metadata, never their CDN URL or content key. */
    private data class Entry(val bytes: MediaBytes, val quality: String, val qualities: List<String>, val codec: String,
                             val width: Int, val height: Int, val durationMs: Long?, val mode: ReadingMode, val preparationMs: Long)
    private class WrappedLease(private val delegate: MediaLease, override val media: PreparedMedia) : MediaLease {
        override fun close() = delegate.close()
    }

    companion object {
        private const val FULL_TTL_MS = 2 * 60 * 60 * 1000L
        private const val RANGE_TTL_MS = 15 * 60 * 1000L
        private fun token(): String = UUID.randomUUID().toString().replace("-", "").take(24)

        internal fun cacheKey(request: MediaRequest, mode: ReadingMode): String {
            // Keep all v3 selection inputs and add the captured account namespace.
            val payload = listOf("v3", request.seriesId, request.videoId, request.quality.orEmpty(),
                request.allowQualityFallback.toString(), if (mode == ReadingMode.RANGE) "range" else "full",
                request.codecMode.wireValue, request.contentType, request.context.ownerId,
                request.context.accountRevision.toString()).joinToString("\u0000")
            return MessageDigest.getInstance("SHA-256").digest(payload.toByteArray()).joinToString("") { "%02x".format(it) }.take(24)
        }

        private fun normalize(request: MediaRequest): MediaRequest {
            val quality = request.quality?.trim()?.uppercase().orEmpty().let { if (it == "AUTO") "" else it }
            val contentType = request.contentType.trim().ifEmpty { "1004" }
            if (request.seriesId.isBlank() || request.videoId.isBlank() ||
                (quality.isNotEmpty() && !Regex("[1-9][0-9]{2,3}P").matches(quality)) ||
                !Regex("[0-9]{1,16}").matches(contentType))
                throw AppException(AppFailure(FailureKind.INVALID_INPUT, "播放参数无效", "MEDIA_ARGUMENT", "input"))
            return request.copy(quality = quality, contentType = contentType)
        }

        internal fun selectRendition(options: List<ResolvedRendition>, quality: String?, fallback: Boolean): ResolvedRendition {
            if (!quality.isNullOrEmpty()) {
                options.firstOrNull { it.quality == quality }?.let { return it }
                if (!fallback) throw AppException(AppFailure(FailureKind.INVALID_INPUT, "本集不提供所选清晰度", "VIDEO_MODEL_NO_QUALITY", "source_select"))
            }
            return options.filter { it.height <= 720 }.maxByOrNull { it.height } ?: options.maxByOrNull { it.height }
                ?: throw AppException(AppFailure(FailureKind.INVALID_DATA, "本集没有兼容的视频来源", "VIDEO_MODEL_NO_QUALITY", "source_select"))
        }
    }
}

private fun ResolvedRendition.withUrl(url: String) = ResolvedRendition(url, backupUrls, contentKey(), quality, codec, width, height, durationMs, expiresAtMs)

private fun MediaFailure.publicFailure(): AppException {
    val kind = when {
        problem == MediaProblem.STORAGE -> FailureKind.STORAGE
        problem == MediaProblem.DECRYPT -> FailureKind.DECRYPTION
        tls -> FailureKind.TLS
        timedOut -> FailureKind.TIMEOUT
        problem == MediaProblem.HTTP -> FailureKind.HTTP
        problem == MediaProblem.TRANSPORT -> FailureKind.NETWORK
        stage == MediaStage.RANGE_INIT || stage == MediaStage.RANGE_READ -> FailureKind.MEDIA_RANGE
        else -> FailureKind.MEDIA_LAYOUT
    }
    val code = when (stage) {
        MediaStage.DOWNLOAD -> when (problem) {
            MediaProblem.HTTP -> "MEDIA_DOWNLOAD_HTTP"
            else -> "MEDIA_DOWNLOAD_FAILED" + if (timedOut) "_TIMEOUT" else ""
        }
        MediaStage.DECRYPT -> "MEDIA_DECRYPT_FAILED"
        MediaStage.STORAGE -> "MEDIA_CACHE_WRITE_FAILED"
        else -> "${stage.wire.uppercase()}_" + when (problem) {
            MediaProblem.TRANSPORT -> "TRANSPORT" + if (timedOut) "_TIMEOUT" else ""
            else -> problem.name
        }
    }
    return AppException(AppFailure(kind, "媒体准备失败", code, stage.wire, status,
        retryable = sourceFallbackAllowed, networkReason = networkReason, responseBytes = responseBytes))
}
