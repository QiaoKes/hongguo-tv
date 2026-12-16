package rocks.aston.hongguotv.feature.player

import rocks.aston.hongguotv.core.playback.SwitchTiming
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
    private var head: Entry? = null
    private var reverse: Entry? = null
    private var preferEpisode = false
    private fun entries() = listOfNotNull(high, low, head, reverse)
    fun warmEpisodes(next: MediaRequest?, previous: MediaRequest?, prefer: Boolean) {
        preferEpisode = prefer
        if (next != null && reverse?.request == next) {
            val old = head
            head = reverse
            reverse = old
        }
        fun update(old: Entry?, target: MediaRequest?): Entry? {
            val request = target?.copy(readingMode = ReadingMode.RANGE)
            if (old != null && request == old.request && !old.canceled &&
                (old.lease == null || now() - old.readyAt < lifetime(old))) return old
            old?.let(::cancel)
            return request?.let { Entry(it, Priority.EPISODE) }
        }
        head = update(head, next)
        reverse = update(reverse, previous)
        pump()
    }

    fun publishReady(completedTicket: String? = null) {
        val episode = low?.takeIf { it.lease != null } ?: head
        val preferred = if (preferEpisode || browsing) listOfNotNull(episode, high) else listOfNotNull(high, episode)
        val best = preferred.firstOrNull { !it.canceled && !it.claimed && it.lease != null && now() - it.readyAt < lifetime(it) } ?: return
        if (completedTicket == null || best.ticket == completedTicket) ready(best.ticket, checkNotNull(best.lease))
    }
    private var active: Entry? = null
    private var browsing = false
    fun focus(request: MediaRequest?) {
        browsing = request != null
        if (request == null) return
        val existing = low
        if (existing != null && matches(existing.request, request) && existing.lease != null &&
            now() - existing.readyAt < lifetime(existing)) {
            ready(existing.ticket, checkNotNull(existing.lease))
            return
        }
        active?.takeIf { it === high && !it.claimed }?.job?.cancel()
        offer(request, Priority.EPISODE)
    }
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
    @OptIn(DelicateCoroutinesApi::class, ExperimentalCoroutinesApi::class)
    private fun pump() {
        if (active != null || !scope.isActive) return
        val order = when {
            browsing -> listOfNotNull(low, high, head, reverse)
            preferEpisode -> listOfNotNull(head, high, reverse, low)
            else -> listOfNotNull(high, head, reverse, low)
        }
        val entry = order.firstOrNull { !it.canceled && !it.claimed && it.lease == null && it.job == null && !it.result.isCompleted } ?: return
        active = entry
        // Even cancellation before dispatch must run finally and release the lane.
        entry.job = scope.launch(start = CoroutineStart.ATOMIC) {
            var produced: MediaLease? = null
            try {
                ensureActive()
                SwitchTiming.mark("prefetch ${entry.priority} started")
                produced = withTimeout(if (entry.priority == Priority.RECOMMENDATION) 8_000 else 30_000) { media.prefetch(entry.request) }
                if (entry.canceled) produced.close() else {
                    SwitchTiming.mark("prefetch ${entry.priority} ready")
                    entry.lease = produced; entry.readyAt = now()
                    // MPV has one demux candidate. A completed lower-priority episode must not
                    // replace the already prepared recommendation while both leases are retained.
                    if (!entry.claimed && entry !== reverse) publishReady(entry.ticket)
                    entry.result.complete(produced)
                }
            } catch (error: CancellationException) {
                SwitchTiming.mark("prefetch ${entry.priority} ${if (error is TimeoutCancellationException) "timeout" else "cancel"}")
                if (entry.claimed || entry.canceled || error is TimeoutCancellationException) {
                    entry.result.complete(null)
                    if (error is TimeoutCancellationException) entry.canceled = true
                } // A recommendation may preempt an episode and restart it only after this finally.
            } catch (error: Throwable) {
                SwitchTiming.mark("prefetch ${entry.priority} failed ${(error as? AppException)?.failure?.kind}")
                // Android MPV has no speculative retry budget. A new eligible context may
                // prepare again; repeated ticks for this failed candidate must stay quiet.
                entry.result.complete(null)
            } finally {
                if (entry.canceled && !entry.claimed) { retired(entry.ticket); produced?.close() }
                entry.job = null
                if (active === entry) active = null
                pump()
            }
        }.takeUnless { it.isCompleted } // Main.immediate can finish before launch returns.
    }
    fun hasPendingRange(request: MediaRequest) = active?.let {
        !it.canceled && it.request.readingMode == ReadingMode.RANGE && matches(it.request, request)
    } == true
    fun hasReadyCandidate(request: MediaRequest): Boolean = entries().any { entry ->
        matches(entry.request, request) && !entry.canceled && entry.lease != null && now()-entry.readyAt < lifetime(entry)
    }
    /** Completed full files transfer immediately; pending full downloads never block navigation. */
    suspend fun claim(request: MediaRequest): MediaLease? {
        val candidates = entries().filter { matches(it.request,request) && !it.canceled && (it.lease == null || now() - it.readyAt < lifetime(it)) }
        val entry = candidates.firstOrNull { it.lease != null } ?: candidates.firstOrNull { it === active } ?: candidates.firstOrNull() ?: return null
        if (entry.lease == null && (entry.request.readingMode == ReadingMode.SEQUENTIAL || entry.job == null)) { cancel(entry); return null }
        entry.claimed = true
        try {
            val lease = entry.lease ?: withTimeoutOrNull(1_200) { entry.result.await() }
            if (lease != null) {
                if (high === entry) high = null
                if (low === entry) low = null
                if (head === entry) head = null
                if (reverse === entry) reverse = null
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
        if (head === entry) head = null
        if (reverse === entry) reverse = null
        retired(entry.ticket)
        if (entry.job != null) entry.job?.cancel() else { entry.lease?.close(); entry.lease = null; entry.result.complete(null) }
    }
    fun clearEpisode() { browsing = false; preferEpisode = false; listOfNotNull(low, head, reverse).forEach(::cancel) }
    fun clearRecommendation() { high?.let(::cancel) }
    fun clear() { clearEpisode(); high?.let(::cancel) }
    suspend fun clearAndJoin() { val jobs = (entries() + listOfNotNull(active)).mapNotNull { it.job }.distinct(); clear(); jobs.forEach { it.join() } }
}
