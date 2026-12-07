package rocks.aston.hongguotv.feature.player

import kotlinx.coroutines.*
import rocks.aston.hongguotv.core.model.*

/** Main-confined scheduler. Cancellation retains the lane until actual work has settled. */
internal class PrefetchLane(
    private val scope: CoroutineScope,
    private val media: MediaRepository,
    private val ready: (String, MediaLease) -> Unit,
    private val retired: (String) -> Unit,
    private val now: () -> Long,
) {
    enum class Priority { RECOMMENDATION, EPISODE }
    private class Entry(val request: MediaRequest, val priority: Priority) {
        val result = CompletableDeferred<MediaLease?>()
        var job: Job? = null
        var lease: MediaLease? = null
        var readyAt = 0L
        var canceled = false
        var claimed = false
        val ticket = "prefetch-${java.util.UUID.randomUUID()}"
    }
    private var high: Entry? = null
    private var low: Entry? = null
    private var active: Entry? = null
    private fun same(a: MediaRequest, b: MediaRequest) = a.copy(purpose = MediaPurpose.PLAYBACK) == b.copy(purpose = MediaPurpose.PLAYBACK)
    private fun matches(a: MediaRequest, b: MediaRequest) = same(a,b) ||
        ((a.readingMode == ReadingMode.SEQUENTIAL || a.readingMode == ReadingMode.RANGE && b.readingMode == ReadingMode.AUTO) && same(a.copy(readingMode = b.readingMode),b))
    private fun lifetime(e: Entry) = if (e.request.readingMode == ReadingMode.SEQUENTIAL) 110 * 60_000L else 120_000L
    fun offer(request: MediaRequest, priority: Priority) {
        val old = if (priority == Priority.RECOMMENDATION) high else low
        if (old != null && same(old.request, request)) {
            if (old.lease != null && now() - old.readyAt >= lifetime(old)) cancel(old)
            else {
                if (old.job == null && old.lease == null && !old.result.isCompleted) {
                    if (priority == Priority.RECOMMENDATION) active?.takeIf { it.priority == Priority.EPISODE && !it.claimed }?.job?.cancel()
                    pump()
                }
                return
            }
        } else old?.let(::cancel)
        val entry = Entry(request, priority)
        if (priority == Priority.RECOMMENDATION) {
            high = entry
            // Leave the low slot queued so it can restart after the preferred feed candidate.
            active?.takeIf { it.priority == Priority.EPISODE && !it.claimed }?.job?.cancel()
        } else low = entry
        pump()
    }
    private fun pump() {
        if (active != null) return
        val entry = listOfNotNull(high, low).firstOrNull { !it.canceled && !it.claimed && it.lease == null && it.job == null && !it.result.isCompleted } ?: return
        active = entry
        entry.job = scope.launch {
            var produced: MediaLease? = null
            try {
                produced = withTimeout(if (entry.priority == Priority.RECOMMENDATION) 8_000 else 30_000) { media.prefetch(entry.request) }
                if (entry.canceled) produced.close() else {
                    entry.lease = produced; entry.readyAt = now()
                    // MPV has one demux candidate. A completed lower-priority episode must not
                    // replace the already prepared recommendation while both leases are retained.
                    if (!entry.claimed && (entry.priority == Priority.RECOMMENDATION || high?.lease == null)) ready(entry.ticket, produced)
                    entry.result.complete(produced)
                }
            } catch (error: CancellationException) {
                if (entry.claimed || entry.canceled || error is TimeoutCancellationException) {
                    entry.result.complete(null)
                    if (error is TimeoutCancellationException) entry.canceled = true
                } // A recommendation may preempt an episode and restart it only after this finally.
            } catch (_: Throwable) {
                // Android MPV has no speculative retry budget. A new eligible context may
                // prepare again; repeated ticks for this failed candidate must stay quiet.
                entry.result.complete(null)
            } finally {
                if (entry.canceled && !entry.claimed) { retired(entry.ticket); produced?.close() }
                entry.job = null
                if (active === entry) active = null
                pump()
            }
        }
    }
    fun hasReadyFullCandidate(request: MediaRequest): Boolean = listOfNotNull(high,low).any { entry ->
        entry.request.readingMode == ReadingMode.SEQUENTIAL && same(entry.request.copy(readingMode = request.readingMode),request) && !entry.canceled && entry.lease != null && now()-entry.readyAt < lifetime(entry)
    }
    /** Completed full files transfer immediately; pending full downloads never block navigation. */
    suspend fun claim(request: MediaRequest): MediaLease? {
        val entry = listOfNotNull(high, low).firstOrNull { matches(it.request,request) && !it.canceled && (it.lease == null || now() - it.readyAt < lifetime(it)) } ?: return null
        if (entry.lease == null && (entry.request.readingMode == ReadingMode.SEQUENTIAL || entry.job == null)) { cancel(entry); return null }
        entry.claimed = true
        try {
            val lease = entry.lease ?: withTimeoutOrNull(1_200) { entry.result.await() }
            if (lease != null) {
                if (high === entry) high = null
                if (low === entry) low = null
                entry.lease = null
            } else {
                // Keep the Range consumer alive while the foreground media repository joins
                // the same in-flight key. clear()/owner changes still own and cancel it.
                entry.claimed = false
            }
            return lease
        } catch (error: CancellationException) { cancel(entry); throw error }
    }
    private fun cancel(entry: Entry) {
        entry.canceled = true
        entry.claimed = false
        if (high === entry) high = null
        if (low === entry) low = null
        retired(entry.ticket)
        if (entry.job != null) entry.job?.cancel() else { entry.lease?.close(); entry.lease = null; entry.result.complete(null) }
    }
    fun clear() { listOfNotNull(high, low).distinct().forEach(::cancel) }
    suspend fun clearAndJoin() { val jobs = listOfNotNull(high?.job,low?.job,active?.job).distinct(); clear(); jobs.forEach { it.join() } }
}
