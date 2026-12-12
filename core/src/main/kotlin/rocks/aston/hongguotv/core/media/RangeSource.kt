package rocks.aston.hongguotv.core.media

import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import rocks.aston.hongguotv.core.model.ResolvedRendition

/** Immutable stream identity; changing CDN URLs may never change these bytes. */
internal class RangeSource private constructor(
    private val transport: MediaTransport,
    initial: ResolvedRendition,
    val etag: String,
    val length: Long,
    private val index: CencMp4.Index,
    private val refresh: suspend () -> List<ResolvedRendition>,
) : MediaBytes {
    private val key = initial.contentKey() ?: ByteArray(0)
    private val quality = initial.quality
    private val codec = initial.codec
    private val updateMutex = Mutex()
    @Volatile private var url = initial.mainUrl
    private var backups = mediaUrls(initial).drop(1).toMutableList()
    private val indexBytes = index.patchedPrefix.size + key.size + index.samples.sumOf { 64L + it.iv.size } + 128L
    @Volatile private var routeBytes = routeSize()

    override val byteLength: Long get() = length
    override val validator: String get() = etag
    @Volatile private var firstBlock: ByteArray? = null
    override val cachedBytes: Long get() = indexBytes + routeBytes + (firstBlock?.size ?: 0)

    override suspend fun read(start: Long, end: Long): ByteArray {
        val block = firstBlock
        if (block != null && start >= 0 && end >= start && end < block.size)
            return block.copyOfRange(start.toInt(), end.toInt() + 1)
        return CencMp4.transform(fetch(start, end), start, index, key)
    }

    private suspend fun fetch(start: Long, end: Long): ByteArray {
        if (start < 0 || end < start || end >= length || end - start >= CHUNK_BYTES) invalid(MediaStage.RANGE_READ)
        var target = url
        var refreshed = false
        var requestStart = start
        val output = ByteArrayOutputStream((end - start + 1).toInt())
        var failures = 0
        var last: Exception = MediaFailure(MediaStage.RANGE_READ, MediaProblem.INVALID)
        while (requestStart <= end) {
            currentCoroutineContext().ensureActive()
            val reply = try {
                transport.read(target, requestStart, end, etag) { response ->
                    when {
                        response.status in AUTH_STATUSES -> FetchReply.Auth(response.status)
                        response.status != 206 -> {
                            val failure = MediaFailure(MediaStage.RANGE_READ, MediaProblem.HTTP, response.status)
                            if (!retryableStatus(response.status)) throw failure
                            FetchReply.Retry(failure)
                        }
                        else -> {
                            val range = ContentRange.parse(response.contentRange)
                            if (range == null || range.start != requestStart || range.end > end ||
                                range.total != length || response.etag != etag) invalid(MediaStage.RANGE_READ)
                            val body = readPartial(response.body, (range.end - range.start + 1).toInt())
                            if (body.bytes.size > range.end - range.start + 1) invalid(MediaStage.RANGE_READ)
                            FetchReply.Chunk(body, range.end)
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: MediaFailure) {
                throw error
            } catch (error: Exception) {
                FetchReply.Retry(mediaTransportFailure(MediaStage.RANGE_READ, error))
            }
            when (reply) {
                is FetchReply.Auth -> {
                    if (useBackup(target)) { target = url; continue }
                    if (refreshed) throw MediaFailure(MediaStage.RANGE_READ, MediaProblem.HTTP, reply.status)
                    try {
                        refreshUrl(target)
                        target = url
                        refreshed = true
                        continue
                    } catch (error: CancellationException) { throw error }
                    catch (error: Exception) { last = error }
                }
                is FetchReply.Retry -> last = reply.failure
                is FetchReply.Chunk -> {
                    output.write(reply.body.bytes)
                    requestStart += reply.body.bytes.size
                    if (requestStart > end) return output.toByteArray()
                    if (reply.body.error == null && requestStart == reply.end + 1) {
                        failures = 0
                        continue
                    }
                    last = reply.body.error ?: MediaFailure(MediaStage.RANGE_READ, MediaProblem.INVALID)
                }
            }
            currentCoroutineContext().ensureActive()
            failures++
            if (failures > 2) throw mediaTransportFailure(MediaStage.RANGE_READ, last)
            if (useBackup(target)) { target = url; continue }
            delay(if (failures == 1) 300L else 700L)
        }
        throw mediaTransportFailure(MediaStage.RANGE_READ, last)
    }

    private suspend fun useBackup(failed: String): Boolean = updateMutex.withLock {
        while (true) {
            currentCoroutineContext().ensureActive()
            if (url != failed) return@withLock true
            if (backups.isEmpty()) return@withLock false
            val candidate = backups.removeAt(0)
            routeBytes = routeSize()
            if (candidate == failed) continue
            if (probeMatches(candidate)) {
                currentCoroutineContext().ensureActive()
                url = candidate
                routeBytes = routeSize()
                return@withLock true
            }
        }
        @Suppress("UNREACHABLE_CODE") false
    }

    private suspend fun probeMatches(candidate: String): Boolean = try {
        transport.read(candidate, 0, 0) { response ->
            val range = ContentRange.parse(response.contentRange)
            response.status == 206 && range?.start == 0L && range.end == 0L &&
                range.total == length && response.etag == etag
        }
    } catch (error: CancellationException) { throw error }
    catch (_: Exception) { false }

    private suspend fun refreshUrl(failed: String) = updateMutex.withLock {
        currentCoroutineContext().ensureActive()
        if (url != failed) return@withLock
        val option = refresh().firstOrNull { it.quality == quality }
            ?: invalid(MediaStage.RANGE_READ)
        if (option.codec != codec || !(option.contentKey() ?: ByteArray(0)).contentEquals(key) ||
            !probeMatches(option.mainUrl)) invalid(MediaStage.RANGE_READ)
        currentCoroutineContext().ensureActive()
        url = option.mainUrl
        backups = mediaUrls(option).drop(1).toMutableList()
        routeBytes = routeSize()
    }

    private fun routeSize(): Long = (listOf(url) + backups).sumOf { it.toByteArray(Charsets.UTF_8).size.toLong() }

    private sealed interface FetchReply {
        data class Auth(val status: Int) : FetchReply
        data class Retry(val failure: MediaFailure) : FetchReply
        data class Chunk(val body: PartialBody, val end: Long) : FetchReply
    }

    companion object {
        const val CHUNK_BYTES = 512L * 1024
        private val AUTH_STATUSES = setOf(401, 403, 404, 410)

        suspend fun open(
            transport: MediaTransport,
            option: ResolvedRendition,
            warmStart: Boolean = false,
            refresh: suspend () -> List<ResolvedRendition>,
        ): RangeSource {
            try {
                val initialEnd = if (warmStart) CHUNK_BYTES - 1 else 65535L
                val initial = transport.read(option.mainUrl, 0, initialEnd) { response ->
                    if (response.status != 206) throw MediaFailure(MediaStage.RANGE_INIT, MediaProblem.HTTP, response.status)
                    val etag = response.etag
                    if (etag == null || etag.length < 2 || !etag.startsWith('"') || !etag.endsWith('"'))
                        invalid(MediaStage.RANGE_INIT)
                    val range = ContentRange.parse(response.contentRange)
                    if (range == null || range.start != 0L || range.end > initialEnd || range.total > CencMp4.MAX_FILE)
                        invalid(MediaStage.RANGE_INIT)
                    Triple(etag, range.total, readExact(response.body, (range.end + 1).toInt()))
                }
                val moov = CencMp4.findMoovEnd(initial.third, initial.second)
                if (moov.offset <= 0 || moov.offset > CencMp4.MAX_MOOV) invalid(MediaStage.RANGE_INIT)
                val prefix = if (moov.complete) initial.third.copyOf(moov.offset) else
                    transport.read(option.mainUrl, 0, moov.offset - 1L) { response ->
                        val range = ContentRange.parse(response.contentRange)
                        if (response.status != 206 || response.etag != initial.first || range?.start != 0L ||
                            range.end != moov.offset - 1L || range.total != initial.second) invalid(MediaStage.RANGE_INIT)
                        readExact(response.body, moov.offset)
                    }
                val index = CencMp4.index(prefix, option.contentKey() ?: ByteArray(0), initial.second)
                return RangeSource(transport, option, initial.first, initial.second, index, refresh).also {
                    if (warmStart && initial.third.size.toLong() == minOf(CHUNK_BYTES, initial.second))
                        it.firstBlock = CencMp4.transform(initial.third, 0L, index, it.key)
                }
            } catch (error: CancellationException) { throw error }
            catch (error: MediaFailure) { throw error }
            catch (error: MediaFormatException) {
                throw MediaFailure(MediaStage.RANGE_INIT, MediaProblem.INVALID, cause = error)
            } catch (error: Exception) { throw mediaTransportFailure(MediaStage.RANGE_INIT, error) }
        }

        private fun retryableStatus(status: Int) = status in setOf(408, 425, 429) || status >= 500
    }
}

internal fun mediaUrls(option: ResolvedRendition): List<String> =
    (listOf(option.mainUrl) + option.backupUrls).distinct().take(3)

internal fun invalid(stage: MediaStage): Nothing = throw MediaFailure(stage, MediaProblem.INVALID)

internal interface MediaBytes {
    val byteLength: Long
    val validator: String
    val cachedBytes: Long
    suspend fun read(start: Long, end: Long): ByteArray
}
