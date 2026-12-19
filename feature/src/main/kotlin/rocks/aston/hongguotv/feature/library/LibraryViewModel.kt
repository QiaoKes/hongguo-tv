package rocks.aston.hongguotv.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import rocks.aston.hongguotv.core.model.*
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.time.DayOfWeek

data class LibraryUiState(
    val query: LibraryQuery = LibraryQuery(LibraryKind.HISTORY),
    val items: List<LibraryEntry> = emptyList(),
    val cursor: PageCursor? = null,
    val hasMore: Boolean = false,
    val total: Long? = null,
    val loading: Boolean = true,
    val loadingMore: Boolean = false,
    val busy: Boolean = false,
    val failure: AppFailure? = null,
    val managing: Boolean = false,
    val confirm: LibraryConfirmation? = null,
    val firstVisibleItemIndex: Int = 0,
    val firstVisibleItemOffset: Int = 0,
    val focusRequest: String? = null,
)
enum class LibraryConfirmation { CLEAR }
data class NotificationsUiState(val inbox: NotificationInbox? = null, val loading: Boolean = true, val failure: AppFailure? = null, val firstVisibleItemIndex: Int = 0, val firstVisibleItemOffset: Int = 0, val entryFocusRequest: Long? = null)
data class StatisticsUiState(val statistics: WatchStatistics? = null, val loading: Boolean = true, val failure: AppFailure? = null, val confirmReset: Boolean = false)

/** The same owner is captured for reads, mutations and navigation. Late results cannot enter a replacement account. */
class LibraryViewModel(
    private val accounts: AccountRepository,
    private val library: LibraryRepository,
    private val navigator: Navigator,
) : ViewModel() {
    val accountState = accounts.state
    private val mutable = MutableStateFlow(LibraryUiState())
    val state = mutable.asStateFlow()
    private val mutableInbox = MutableStateFlow(NotificationsUiState())
    val notifications = mutableInbox.asStateFlow()
    private val mutableStatistics = MutableStateFlow(StatisticsUiState())
    val statistics = mutableStatistics.asStateFlow()
    private var pageJob: Job? = null
    private var statisticsJob: Job? = null
    private var generation = 0L
    private var loaded = false
    private var focusedId: String? = null
    private var listOwner = accounts.state.value.context
    private var routeKind: LibraryKind? = null
    private var notificationFocusSequence = 0L
    private val context get() = accounts.state.value.context

    init {
        viewModelScope.launch {
            accounts.state.map { it.context }.distinctUntilChanged().collectLatest {
                listOwner = it
                generation++
                pageJob?.cancel()
                loaded = false
                focusedId = null
                mutable.update { previous -> LibraryUiState(query = previous.query) }
                mutableInbox.value = NotificationsUiState(entryFocusRequest = ++notificationFocusSequence)
                mutableStatistics.value = StatisticsUiState()
                refresh()
            }
        }
        viewModelScope.launch {
            library.state.collect { snapshot ->
                if (snapshot.context == context && snapshot.context == listOwner && snapshot.load == LoadState.Ready) reconcileStoredEntries(snapshot)
            }
        }
    }

    fun enter(kind: LibraryKind) {
        if (routeKind != kind) {
            routeKind = kind
            if (state.value.query.kind != kind || kind == LibraryKind.RESERVATIONS && state.value.query.reservation == ReservationFilter.ALL) query(LibraryQuery(kind))
            else if (!loaded && !state.value.loading) refresh()
            return
        }
        // Returning from a detail/player keeps the exact loaded snapshot and continuation.
        // Durable local changes are overlaid below; public follow/reservation snapshots refresh explicitly.
        else if (!loaded && !state.value.loading) refresh()
    }
    fun query(query: LibraryQuery) {
        val normalized = query.copy(
            completion = if (query.kind == LibraryKind.HISTORY) query.completion else CompletionFilter.ALL,
            contentKind = if (query.kind in setOf(LibraryKind.FAVORITES, LibraryKind.LIKES)) query.contentKind else ContentKind.ALL,
            reservation = if (query.kind == LibraryKind.RESERVATIONS) query.reservation.takeUnless { it == ReservationFilter.ALL } ?: ReservationFilter.ONLINE else ReservationFilter.ALL,
        )
        if (normalized == state.value.query) return
        generation++
        pageJob?.cancel()
        loaded = false
        focusedId = null
        mutable.value = LibraryUiState(query = normalized)
        refresh()
    }
    fun reservationMode(upcoming: Boolean) { query(state.value.query.copy(reservation = if (upcoming) ReservationFilter.UPCOMING else ReservationFilter.ONLINE)) }
    fun refresh() = loadPage(false)
    fun loadMore() { if (state.value.failure == null) retryMore() }
    fun retryMore() { if (state.value.hasMore && !state.value.loading && !state.value.loadingMore) loadPage(true) }
    private fun loadPage(append: Boolean, preserveFailure: AppFailure? = null) {
        pageJob?.cancel()
        val captured = context
        val query = state.value.query
        val token = ++generation
        val cursor = if (append) state.value.cursor else null
        val retainedCount = if (append) 0 else state.value.items.size
        mutable.update { it.copy(loading = !append, loadingMore = append, failure = preserveFailure) }
        pageJob = viewModelScope.launch {
            try {
                var result = library.page(captured, query, cursor)
                // Refresh/mutation obtains a fresh cursor but keeps the loaded depth, never just page one.
                var incoming = result.items
                val visited = mutableSetOf<PageCursor>()
                while (!append && incoming.size < retainedCount && result.hasMore && result.nextCursor != null) {
                    if (captured != context || token != generation) return@launch
                    val next = result.nextCursor!!
                    if (!visited.add(next)) throw AppException(AppFailure(FailureKind.INVALID_INPUT, "列表分页重复，请重试"))
                    result = library.page(captured, query, next)
                    incoming = (incoming + result.items).distinctBy { it.drama.seriesId }
                }
                if (captured != context || token != generation) return@launch
                loaded = true
                mutable.update { old ->
                    val items = overlayStored((if (append) old.items + incoming else incoming).distinctBy { it.drama.seriesId }, query, library.state.value)
                    withItems(old, items).copy(cursor = result.nextCursor, hasMore = result.hasMore, total = result.total, loading = false, loadingMore = false, failure = preserveFailure)
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { if (captured == context && token == generation) mutable.update { it.copy(loading = false, loadingMore = false, failure = error.safeFailure()) } }
        }
    }
    fun rememberScroll(owner: RequestContext, query: LibraryQuery, index: Int, offset: Int) {
        if (owner == context && query == state.value.query) mutable.update { it.copy(firstVisibleItemIndex = index, firstVisibleItemOffset = offset) }
    }
    fun focused(id: String) { if (state.value.items.any { it.drama.seriesId == id }) focusedId = id }
    fun focusHandled(key: String) { mutable.update { if (it.focusRequest == key) it.copy(focusRequest = null) else it } }
    private fun reconcileStoredEntries(snapshot: LibraryState) {
        mutable.update { old -> withItems(old, overlayStored(old.items, old.query, snapshot)) }
    }
    private fun overlayStored(items: List<LibraryEntry>, query: LibraryQuery, snapshot: LibraryState): List<LibraryEntry> {
        if (snapshot.context != context || snapshot.context != listOwner || snapshot.load != LoadState.Ready || query.kind !in setOf(LibraryKind.HISTORY, LibraryKind.FAVORITES, LibraryKind.LIKES)) return items
        val entries = snapshot.entries.associateBy { it.drama.seriesId }
        return items.mapNotNull { old ->
            val current = entries[old.drama.seriesId] ?: return@mapNotNull null
            val member = when (query.kind) { LibraryKind.HISTORY -> current.lastPlayedAtMs > 0; LibraryKind.FAVORITES -> current.favoriteAtMs > 0; LibraryKind.LIKES -> current.likedAtMs > 0; else -> false }
            val finished = current.lastPlayedAtMs > 0 && current.drama.episodeCount > 0 && current.episode >= current.drama.episodeCount
            current.takeIf { member && (query.completion == CompletionFilter.ALL || (query.completion == CompletionFilter.COMPLETED) == finished) }
        }
    }
    private fun withItems(old: LibraryUiState, items: List<LibraryEntry>): LibraryUiState {
        val ids = items.map { it.drama.seriesId }.toSet()
        val focused = focusedId
        var request = old.focusRequest
        if (focused != null && focused !in ids) {
            val previousIndex = old.items.indexOfFirst { it.drama.seriesId == focused }.coerceAtLeast(0)
            focusedId = items.getOrNull(previousIndex.coerceAtMost((items.size - 1).coerceAtLeast(0)))?.drama?.seriesId
            request = focusedId?.let { "library:${old.query.kind}:$it" } ?: "library:discover"
        }
        return old.copy(items = items, focusRequest = request)
    }
    fun manage(enabled: Boolean = !state.value.managing) { mutable.update { it.copy(managing = enabled) } }
    fun remove(entry: LibraryEntry) {
        val snapshot = state.value
        if (!snapshot.managing || snapshot.query.kind !in setOf(LibraryKind.HISTORY, LibraryKind.FAVORITES, LibraryKind.LIKES)) return
        removeEntry(entry, snapshot)
    }
    fun cancelReservation(entry: LibraryEntry) {
        val snapshot = state.value
        if (snapshot.query.kind == LibraryKind.RESERVATIONS) removeEntry(entry, snapshot)
    }
    private fun removeEntry(entry: LibraryEntry, snapshot: LibraryUiState) {
        if (snapshot.busy || snapshot.items.none { it.drama.seriesId == entry.drama.seriesId }) return
        focused(entry.drama.seriesId)
        mutate(snapshot, clear = false, seriesId = entry.drama.seriesId)
    }
    fun requestClear() { mutable.update { it.copy(confirm = LibraryConfirmation.CLEAR) } }
    fun dismissConfirmation() { mutable.update { it.copy(confirm = null) } }
    fun confirmMutation() {
        val snapshot = state.value
        if (snapshot.busy || snapshot.confirm == null) return
        mutate(snapshot, clear = true)
    }
    private fun mutate(snapshot: LibraryUiState, clear: Boolean, seriesId: String? = null) {
        val captured = context
        mutable.update { it.copy(busy = true, confirm = null, failure = null) }
        viewModelScope.launch {
            try {
                if (clear) library.clear(captured, snapshot.query.kind)
                else library.remove(captured, snapshot.query.kind, setOf(requireNotNull(seriesId)))
                if (captured == context && snapshot.query == state.value.query) {
                    mutable.update { it.copy(busy = false, managing = snapshot.managing && !clear) }
                    refresh()
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) {
                if (captured == context && snapshot.query == state.value.query) {
                    val failure = error.safeFailure()
                    mutable.update { it.copy(busy = false, failure = failure) }
                    // Server-confirmed earlier removals may have succeeded before a later item failed.
                    loadPage(false, preserveFailure = failure)
                }
            }
        }
    }
    fun open(entry: LibraryEntry) {
        focused(entry.drama.seriesId)
        if (state.value.managing) { mutable.update { it.copy(focusRequest = "library-remove:${entry.drama.seriesId}") }; return }
        if (entry.drama.upcoming) navigator.open(Destination.Detail(entry.drama.seriesId, entry.drama.contentType), origin(entry))
        else navigator.play(PlayIntent(
            entry.drama.seriesId,
            entry.drama.contentType,
            kind = PlayIntentKind.RESUME,
            episodeIndex = entry.episode.takeIf { it > 0 },
            videoId = entry.videoId.takeIf { it.isNotBlank() },
            startPositionMs = entry.positionMs.takeIf { it > 0 },
            drama = entry.drama,
            origin = origin(entry),
        ))
    }
    fun detail(entry: LibraryEntry) { focused(entry.drama.seriesId); navigator.open(Destination.Detail(entry.drama.seriesId, entry.drama.contentType), origin(entry)) }
    private fun origin(entry: LibraryEntry) = NavigationOrigin("library:${state.value.query.kind}", FocusKey("library:${state.value.query.kind}", entry.drama.seriesId))
    fun discover() = navigator.open(Destination.Search())
    fun login() = navigator.open(Destination.Account)
    fun openStatistics() {
        val destination = "library:${state.value.query.kind}"
        navigator.open(Destination.Statistics, NavigationOrigin(destination, FocusKey(destination, "statistics", actionKey = "library:statistics")))
    }
    fun openNotifications() {
        val request = ++notificationFocusSequence
        mutableInbox.update { it.copy(entryFocusRequest = request) }
        navigator.open(Destination.Notifications)
    }
    fun consumeNotificationEntryFocus(request: Long, owner: RequestContext): Boolean {
        while (true) {
            val snapshot = mutableInbox.value
            if (owner != context || snapshot.entryFocusRequest != request) return false
            if (mutableInbox.compareAndSet(snapshot, snapshot.copy(entryFocusRequest = null))) return true
        }
    }
    private fun cancelNotificationEntryFocus() { mutableInbox.update { it.copy(entryFocusRequest = null) } }
    fun openFollowTab(kind: LibraryKind) {
        require(kind == LibraryKind.FOLLOWING || kind == LibraryKind.RESERVATIONS)
        cancelNotificationEntryFocus()
        navigator.open(Destination.Library(kind))
    }
    fun back() = navigator.back()
    fun reloadNotifications(force: Boolean = false) {
        val account = accounts.state.value
        val captured = account.context
        if (!account.loggedIn) {
            mutableInbox.update { if (captured == context) it.copy(inbox = null, loading = false, failure = null) else it }
            return
        }
        mutableInbox.update { it.copy(loading = true, failure = null) }
        viewModelScope.launch {
            try { val inbox = library.notifications(captured, force); if (captured == context) mutableInbox.update { it.copy(inbox = inbox, loading = false, failure = inbox.failure) } }
            catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { if (captured == context) mutableInbox.update { it.copy(loading = false, failure = error.safeFailure()) } }
        }
    }
    fun rememberNotificationScroll(owner: RequestContext, index: Int, offset: Int) {
        if (owner == context) mutableInbox.update { it.copy(firstVisibleItemIndex = index, firstVisibleItemOffset = offset) }
    }
    fun readNotifications(ids: Set<String>) {
        val captured = context
        viewModelScope.launch {
            try {
                library.markNotificationsRead(captured, ids)
                if (captured == context) mutableInbox.update { old -> old.copy(inbox = old.inbox?.let { inbox ->
                    val items = inbox.items.map { if (it.id in ids) it.copy(read = true) else it }
                    inbox.copy(items = items, unreadCount = items.count { !it.read })
                }) }
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { if (captured == context) mutableInbox.update { it.copy(failure = error.safeFailure()) } }
        }
    }
    fun openNotification(item: NotificationItem) {
        cancelNotificationEntryFocus()
        readNotifications(setOf(item.id))
        item.seriesId?.let { navigator.open(Destination.Detail(it, item.drama?.contentType ?: "1004"), notificationOrigin(item, false)) }
    }
    fun playNotification(item: NotificationItem) {
        cancelNotificationEntryFocus()
        readNotifications(setOf(item.id))
        item.seriesId?.let { navigator.play(PlayIntent(it, item.drama?.contentType ?: "1004", drama = item.drama, origin = notificationOrigin(item, true))) }
    }
    private fun notificationOrigin(item: NotificationItem, play: Boolean) = NavigationOrigin("notifications", FocusKey(if (play) "notification" else "notification-detail", item.id))
    fun observeStatistics() {
        statisticsJob?.cancel()
        val captured = context
        statisticsJob = viewModelScope.launch {
            library.observeStatistics(captured).catch { error ->
                if (error is CancellationException) throw error
                if (context == captured) mutableStatistics.update { it.copy(loading = false, failure = (error as? Exception)?.safeFailure() ?: AppFailure(FailureKind.STORAGE, "统计读取失败")) }
            }.collect { if (captured == context) mutableStatistics.value = StatisticsUiState(it, false) }
        }
    }
    fun requestResetStatistics() { mutableStatistics.update { it.copy(confirmReset = true) } }
    fun dismissResetStatistics() { mutableStatistics.update { it.copy(confirmReset = false) } }
    fun resetStatistics() {
        val captured = context
        mutableStatistics.update { it.copy(confirmReset = false) }
        viewModelScope.launch {
            try { val result = library.resetStatistics(captured); if (captured == context) mutableStatistics.value = StatisticsUiState(result, false) }
            catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { if (captured == context) mutableStatistics.update { it.copy(failure = error.safeFailure()) } }
        }
    }
}

internal fun Exception.safeFailure() = (this as? AppException)?.failure ?: AppFailure(FailureKind.STORAGE, "操作未完成，请重试", retryable = true)

data class WatchSummary(val todayMs: Long, val weekMs: Long, val monthMs: Long, val recent: List<WatchDay>)
/** Calendar boundaries follow the device date and ISO Monday, including DST/zone changes. */
fun summarizeWatch(days: List<WatchDay>, today: LocalDate): WatchSummary {
    val indexed = days.associateBy { it.day }
    val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val month = today.withDayOfMonth(1)
    fun total(start: LocalDate) = days.filter { runCatching { LocalDate.parse(it.day) }.getOrNull()?.let { date -> !date.isBefore(start) && !date.isAfter(today) } == true }.sumOf { it.durationMs }
    return WatchSummary(indexed[today.toString()]?.durationMs ?: 0, total(monday), total(month), (6 downTo 0).map { offset ->
        val date = today.minusDays(offset.toLong()).toString()
        indexed[date] ?: WatchDay(date, 0, emptyMap(), emptyMap())
    })
}
