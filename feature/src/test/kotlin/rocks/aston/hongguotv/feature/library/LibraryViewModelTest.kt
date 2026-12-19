package rocks.aston.hongguotv.feature.library

import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryViewModelTest {
    @Test fun failedContinuationRequiresExplicitRetryAndKeepsItsCursor() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val library = TestLibrary()
            val vm = LibraryViewModel(TestAccounts(), library, TestNavigator())
            store.put("library", vm); runCurrent()
            val cursor = PageCursor.Opaque("history", "library", "snapshot:60")
            library.requests.single().continuation.resume(Page(listOf(LibraryEntry(Drama("a", "A"))), cursor)); runCurrent()
            vm.loadMore(); runCurrent()
            library.requests.last().continuation.resumeWithException(AppException(AppFailure(FailureKind.NETWORK, "retry"))); runCurrent()
            assertNotNull(vm.state.value.failure)
            repeat(4) { vm.loadMore(); runCurrent() }
            assertEquals(2, library.requests.size)
            vm.retryMore(); runCurrent()
            assertEquals(cursor, library.requests.last().cursor)
            assertTrue(vm.state.value.loadingMore)
            assertNull(vm.state.value.failure)
            vm.loadMore(); vm.retryMore(); runCurrent()
            assertEquals(3, library.requests.size)
            library.requests.last().continuation.resume(Page(listOf(LibraryEntry(Drama("b", "B"))))); runCurrent()
            assertEquals(listOf("a", "b"), vm.state.value.items.map { it.drama.seriesId })
            assertNull(vm.state.value.failure)
            assertFalse(vm.state.value.hasMore)
        } finally { store.clear(); Dispatchers.resetMain() }
    }
    @Test fun lateUncooperativePageCannotReplaceNewAccount() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val accounts = TestAccounts()
            val library = TestLibrary()
            val navigator = TestNavigator()
            val vm = LibraryViewModel(accounts, library, navigator)
            store.put("library", vm)
            runCurrent()
            val old = library.requests.single()
            accounts.state.value = AccountState(RequestContext("7200000000000000001", 2), AccountProfile("7200000000000000001", "B"))
            runCurrent()
            val current = library.requests.last()
            val entry = LibraryEntry(Drama("7500000000000000002", "B", contentType = "1003"))
            current.continuation.resume(Page(listOf(entry)))
            runCurrent()
            old.continuation.resume(Page(listOf(LibraryEntry(Drama("7500000000000000001", "A")))))
            runCurrent()
            assertEquals(listOf("7500000000000000002"), vm.state.value.items.map { it.drama.seriesId })
            vm.open(entry)
            assertEquals("7500000000000000002", navigator.played?.seriesId)
            assertEquals("1003", navigator.played?.contentType)
            assertEquals(PlayIntentKind.RESUME, navigator.played?.kind)
        } finally { store.clear(); Dispatchers.resetMain() }
    }
    @Test fun historyPlayCarriesEpisodeVideoAndPositionIntoResumeIntent() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val library = TestLibrary()
            val navigator = TestNavigator()
            val vm = LibraryViewModel(TestAccounts(), library, navigator)
            store.put("library", vm); runCurrent()
            library.requests.single().continuation.resume(Page(emptyList())); runCurrent()
            val entry = LibraryEntry(Drama("7500000000000000003", "History"), episode = 4,
                videoId = "7700000000000000004", positionMs = 34_000)
            vm.open(entry)
            assertEquals(4, navigator.played?.episodeIndex)
            assertEquals("7700000000000000004", navigator.played?.videoId)
            assertEquals(34_000L, navigator.played?.startPositionMs)
        } finally { store.clear(); Dispatchers.resetMain() }
    }
    @Test fun manageConfirmationFocusesSingleRemoveAndRemovalKeepsManageMode() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val library = TestLibrary()
            val navigator = TestNavigator()
            val vm = LibraryViewModel(TestAccounts(), library, navigator)
            store.put("library", vm)
            runCurrent()
            val entry = LibraryEntry(Drama("x", "X"))
            library.requests.single().continuation.resume(Page(listOf(entry, LibraryEntry(Drama("y", "Y")))))
            runCurrent()
            vm.manage(); vm.open(entry)
            assertEquals("library-remove:x", vm.state.value.focusRequest)
            assertNull(navigator.played)
            assertNull(library.removed)
            assertNull(vm.state.value.confirm)
            vm.remove(entry)
            runCurrent()
            assertEquals(setOf("x"), library.removed)
            assertTrue(vm.state.value.managing)
            assertNull(vm.state.value.confirm)
            library.requests.last().continuation.resume(Page(emptyList()))
            runCurrent()
            assertTrue(vm.state.value.items.isEmpty())
        } finally { store.clear(); Dispatchers.resetMain() }
    }
    @Test fun deepPageDetailReturnRetainsCardCursorAndViewportWhileOverlayingProgress() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val accounts = TestAccounts()
            val library = TestLibrary()
            val navigator = TestNavigator()
            val vm = LibraryViewModel(accounts, library, navigator)
            store.put("library", vm); runCurrent()
            val entries = (1..120).map { LibraryEntry(Drama("$it", "Drama $it", episodeCount = 80), episode = 1, lastPlayedAtMs = it.toLong()) }
            val pageTwo = PageCursor.Opaque("history", "library", "snapshot:60")
            val pageThree = PageCursor.Opaque("history", "library", "snapshot:120")
            library.requests.single().continuation.resume(Page(entries.take(60), pageTwo, total = 180))
            runCurrent()
            vm.loadMore(); runCurrent()
            assertEquals(pageTwo, library.requests.last().cursor)
            library.requests.last().continuation.resume(Page(entries.drop(60), pageThree, total = 180))
            runCurrent()
            vm.rememberScroll(accounts.state.value.context, vm.state.value.query, 80, 23)
            vm.detail(entries[89])
            assertEquals(FocusKey("library:HISTORY", "90"), navigator.openOrigin?.focus)
            library.state.value = LibraryState(accounts.state.value.context, entries.map { if (it.drama.seriesId == "90") it.copy(episode = 8, positionMs = 34_000) else it }, load = LoadState.Ready)
            runCurrent()
            vm.enter(LibraryKind.HISTORY); runCurrent()
            assertEquals(2, library.requests.size)
            assertEquals(120, vm.state.value.items.size)
            assertEquals(8, vm.state.value.items.single { it.drama.seriesId == "90" }.episode)
            assertEquals(pageThree, vm.state.value.cursor)
            assertEquals(80, vm.state.value.firstVisibleItemIndex)
            assertEquals(23, vm.state.value.firstVisibleItemOffset)
            vm.rememberScroll(RequestContext("stale", 0), vm.state.value.query, 0, 0)
            assertEquals(80, vm.state.value.firstVisibleItemIndex)
        } finally { store.clear(); Dispatchers.resetMain() }
    }
    @Test fun deletingFocusedCardKeepsLoadedDepthAndRequestsAdjacentFocusFallback() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val library = TestLibrary()
            val vm = LibraryViewModel(TestAccounts(), library, TestNavigator())
            store.put("library", vm); runCurrent()
            val entries = (1..4).map { LibraryEntry(Drama("$it", "Drama $it")) }
            library.requests.single().continuation.resume(Page(entries)); runCurrent()
            vm.focused("2"); vm.manage(); vm.remove(entries[1]); runCurrent()
            library.requests.last().continuation.resume(Page(entries.filterNot { it.drama.seriesId == "2" })); runCurrent()
            assertEquals(listOf("1", "3", "4"), vm.state.value.items.map { it.drama.seriesId })
            assertEquals("library:HISTORY:3", vm.state.value.focusRequest)
            vm.focusHandled("library:HISTORY:3")
            assertNull(vm.state.value.focusRequest)
        } finally { store.clear(); Dispatchers.resetMain() }
    }
    @Test fun clearStillNeedsConfirmationAndReservationCancellationIsDirect() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val library = TestLibrary()
            val vm = LibraryViewModel(TestAccounts(), library, TestNavigator())
            store.put("library", vm); runCurrent()
            library.requests.last().continuation.resume(Page(listOf(LibraryEntry(Drama("history", "History"))))); runCurrent()
            vm.manage(); vm.requestClear(); runCurrent()
            assertEquals(LibraryConfirmation.CLEAR, vm.state.value.confirm)
            assertNull(library.cleared)
            vm.dismissConfirmation(); runCurrent()
            assertNull(library.cleared)
            vm.requestClear(); vm.confirmMutation(); runCurrent()
            assertEquals(LibraryKind.HISTORY, library.cleared)
            assertFalse(vm.state.value.managing)
            library.requests.last().continuation.resume(Page(emptyList())); runCurrent()
            vm.enter(LibraryKind.RESERVATIONS); runCurrent()
            val reservation = LibraryEntry(Drama("reservation", "Upcoming", upcoming = true))
            library.requests.last().continuation.resume(Page(listOf(reservation))); runCurrent()
            vm.cancelReservation(reservation); runCurrent()
            assertEquals(LibraryKind.RESERVATIONS, library.removedKind)
            assertEquals(setOf("reservation"), library.removed)
            assertNull(vm.state.value.confirm)
            library.requests.last().continuation.resume(Page(emptyList())); runCurrent()
        } finally { store.clear(); Dispatchers.resetMain() }
    }
    @Test fun likesAndReservationsSurviveDetailAndPlayerReturnToTheirSidebarEntry() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val accounts = TestAccounts()
            val library = TestLibrary()
            val navigator = TestNavigator()
            val vm = LibraryViewModel(accounts, library, navigator)
            store.put("library", vm); runCurrent()
            library.requests.single().continuation.resume(Page(emptyList())); runCurrent()
            for ((primary, secondary) in listOf(LibraryKind.FAVORITES to LibraryKind.LIKES, LibraryKind.FOLLOWING to LibraryKind.RESERVATIONS)) {
                vm.enter(primary); runCurrent()
                library.requests.last().continuation.resume(Page(emptyList())); runCurrent()
                vm.query(vm.state.value.query.copy(kind = secondary, contentKind = ContentKind.COMIC)); runCurrent()
                val entry = LibraryEntry(Drama("$secondary-series", "secondary"))
                val cursor = PageCursor.Opaque("$secondary", "library", "snapshot:60")
                library.requests.last().continuation.resume(Page(listOf(entry), cursor)); runCurrent()
                val query = vm.state.value.query
                vm.rememberScroll(accounts.state.value.context, query, 12, 5)
                val requests = library.requests.size
                vm.detail(entry)
                vm.enter(primary); runCurrent()
                assertEquals(secondary, vm.state.value.query.kind)
                assertEquals(query, vm.state.value.query)
                assertEquals(FocusKey("library:$secondary", entry.drama.seriesId), navigator.openOrigin?.focus)
                assertEquals(cursor, vm.state.value.cursor)
                assertEquals(12, vm.state.value.firstVisibleItemIndex)
                vm.open(entry)
                vm.enter(primary); runCurrent()
                assertEquals(secondary, vm.state.value.query.kind)
                assertEquals(cursor, vm.state.value.cursor)
                assertEquals(requests, library.requests.size)
                assertEquals(FocusKey("library:$secondary", entry.drama.seriesId), navigator.played?.origin?.focus)
            }
        } finally { store.clear(); Dispatchers.resetMain() }
    }
    @Test fun notificationPlayAndDetailUseDistinctReturnFocusAndRefreshKeepsViewport() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val accounts = TestAccounts().apply {
                state.value = AccountState(RequestContext("7200000000000000001", 1), AccountProfile("7200000000000000001", "Notification owner"))
            }
            val library = TestLibrary()
            val navigator = TestNavigator()
            val vm = LibraryViewModel(accounts, library, navigator)
            store.put("library", vm); runCurrent()
            library.requests.single().continuation.resume(Page(emptyList())); runCurrent()
            val drama = Drama("series", "Title", contentType = "1003")
            val item = NotificationItem("notice", NotificationKind.SERIES_UPDATE, "Title", "Updated", 100, false, seriesId = "series", drama = drama)
            library.inbox = NotificationInbox(listOf(item), 1, 100)
            vm.reloadNotifications(); runCurrent()
            assertEquals(listOf(accounts.state.value.context to false), library.notificationRequests)
            vm.rememberNotificationScroll(accounts.state.value.context, 14, 9)
            vm.playNotification(item); runCurrent()
            assertEquals("series", navigator.played?.seriesId)
            assertEquals("1003", navigator.played?.contentType)
            assertEquals(FocusKey("notification", "notice"), navigator.played?.origin?.focus)
            assertEquals(setOf("notice"), library.markedRead)
            assertEquals(0, vm.notifications.value.inbox?.unreadCount)
            vm.openNotification(item); runCurrent()
            assertEquals(FocusKey("notification-detail", "notice"), navigator.openOrigin?.focus)
            vm.reloadNotifications(true); runCurrent()
            assertEquals(14, vm.notifications.value.firstVisibleItemIndex)
            assertEquals(9, vm.notifications.value.firstVisibleItemOffset)
            vm.rememberNotificationScroll(RequestContext("stale", 0), 0, 0)
            assertEquals(14, vm.notifications.value.firstVisibleItemIndex)
        } finally { store.clear(); Dispatchers.resetMain() }
    }
    @Test fun guestNotificationReloadSkipsTheRepositoryAndKeepsEntryFocusAndViewport() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val accounts = TestAccounts()
            val library = TestLibrary().apply {
                inbox = NotificationInbox(emptyList(), 0, 100, failure = AppFailure(FailureKind.LOGIN_REQUIRED, "请先登录"))
            }
            val vm = LibraryViewModel(accounts, library, TestNavigator())
            store.put("library", vm); runCurrent()
            library.requests.single().continuation.resume(Page(emptyList())); runCurrent()
            vm.openNotifications()
            val entryFocus = requireNotNull(vm.notifications.value.entryFocusRequest)
            vm.rememberNotificationScroll(accounts.state.value.context, 14, 9)
            vm.reloadNotifications(); vm.reloadNotifications(true); runCurrent()
            assertTrue(library.notificationRequests.isEmpty())
            assertNull(vm.notifications.value.inbox)
            assertNull(vm.notifications.value.failure)
            assertFalse(vm.notifications.value.loading)
            assertEquals(14, vm.notifications.value.firstVisibleItemIndex)
            assertEquals(9, vm.notifications.value.firstVisibleItemOffset)
            assertEquals(entryFocus, vm.notifications.value.entryFocusRequest)
            assertFalse(vm.consumeNotificationEntryFocus(entryFocus, RequestContext("stale", 0)))
            assertTrue(vm.consumeNotificationEntryFocus(entryFocus, accounts.state.value.context))
            assertNull(vm.notifications.value.entryFocusRequest)
            assertFalse(vm.consumeNotificationEntryFocus(entryFocus, accounts.state.value.context))
        } finally { store.clear(); Dispatchers.resetMain() }
    }
    @Test fun changingLibraryFamiliesCannotLeaveInvisibleCompletionOrTypeFilters() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val library = TestLibrary()
            val vm = LibraryViewModel(TestAccounts(), library, TestNavigator())
            store.put("library", vm); runCurrent()
            library.requests.last().continuation.resume(Page(emptyList())); runCurrent()
            vm.query(LibraryQuery(LibraryKind.HISTORY, completion = CompletionFilter.COMPLETED)); runCurrent()
            library.requests.last().continuation.resume(Page(emptyList())); runCurrent()
            vm.enter(LibraryKind.FAVORITES); runCurrent()
            assertEquals(CompletionFilter.ALL, vm.state.value.query.completion)
            library.requests.last().continuation.resume(Page(emptyList())); runCurrent()
            vm.query(vm.state.value.query.copy(contentKind = ContentKind.COMIC)); runCurrent()
            library.requests.last().continuation.resume(Page(emptyList())); runCurrent()
            vm.enter(LibraryKind.FOLLOWING); runCurrent()
            assertEquals(ContentKind.ALL, vm.state.value.query.contentKind)
            assertEquals(CompletionFilter.ALL, vm.state.value.query.completion)
            library.requests.last().continuation.resume(Page(emptyList())); runCurrent()
        } finally { store.clear(); Dispatchers.resetMain() }
    }
}

private class TestAccounts : AccountRepository {
    override val state = MutableStateFlow(AccountState(RequestContext("", 1)))
    override suspend fun initialize() = Unit
    override suspend fun refresh(context: RequestContext) = Unit
    override suspend fun requestPhoneCode(phone: String, countryCode: String) = error("unused")
    override suspend fun loginWithPhoneCode(phone: String, countryCode: String, code: String) = error("unused")
    override suspend fun loginWithAppCode(phone: String, countryCode: String, code: String) = error("unused")
    override suspend fun confirmOutgoingSms() = error("unused")
    override suspend fun startQrLogin() = error("unused")
    override suspend fun cancelLogin() = Unit
    override suspend fun logout(context: RequestContext) = error("unused")
    override suspend fun importGuestHistory(context: RequestContext): GuestHistoryImport = error("unused")
}
private class TestLibrary : LibraryRepository {
    data class Request(val context: RequestContext, val continuation: Continuation<Page<LibraryEntry>>, val cursor: PageCursor?)
    val requests = mutableListOf<Request>()
    var removed: Set<String>? = null
    var removedKind: LibraryKind? = null
    var cleared: LibraryKind? = null
    var markedRead: Set<String>? = null
    val notificationRequests = mutableListOf<Pair<RequestContext, Boolean>>()
    var inbox = NotificationInbox(emptyList(), 0, null)
    override val state = MutableStateFlow(LibraryState(RequestContext("", 1)))
    override fun observeStatistics(context: RequestContext) = emptyFlow<WatchStatistics>()
    override suspend fun load(context: RequestContext) = Unit
    override suspend fun page(context: RequestContext, query: LibraryQuery, cursor: PageCursor?): Page<LibraryEntry> = suspendCoroutine { requests += Request(context, it, cursor) }
    override suspend fun progress(context: RequestContext, seriesId: String): LibraryEntry? = null
    override suspend fun saveProgress(context: RequestContext, progress: PlaybackProgress): MutationReceipt = error("unused")
    override suspend fun setFavorite(context: RequestContext, drama: Drama, favorite: Boolean): MutationReceipt = error("unused")
    override suspend fun setVideoLike(context: RequestContext, drama: Drama, videoId: String, episode: Int, liked: Boolean): MutationReceipt = error("unused")
    override suspend fun remove(context: RequestContext, kind: LibraryKind, seriesIds: Set<String>): MutationReceipt { removed = seriesIds; removedKind = kind; return MutationReceipt(context, MutationAcknowledgement.LOCAL_COMMITTED) }
    override suspend fun clear(context: RequestContext, kind: LibraryKind): MutationReceipt { cleared = kind; return MutationReceipt(context, MutationAcknowledgement.LOCAL_COMMITTED) }
    override suspend fun synchronize(context: RequestContext) = Unit
    override suspend fun setFollow(context: RequestContext, drama: Drama, followed: Boolean): FollowState = error("unused")
    override suspend fun setReservation(context: RequestContext, drama: Drama, reserved: Boolean): ReservationState = error("unused")
    override suspend fun notifications(context: RequestContext, forceRefresh: Boolean): NotificationInbox {
        notificationRequests += context to forceRefresh
        return inbox
    }
    override suspend fun markNotificationsRead(context: RequestContext, ids: Set<String>) { markedRead = ids; inbox = inbox.copy(items = inbox.items.map { if (it.id in ids) it.copy(read = true) else it }, unreadCount = inbox.items.count { !it.read && it.id !in ids }) }
    override suspend fun markNotificationPopupsSeen(context: RequestContext, ids: Set<String>) = Unit
    override suspend fun recordWatch(context: RequestContext, batch: WatchBatch) = Unit
    override suspend fun resetStatistics(context: RequestContext): WatchStatistics = error("unused")
}
private class TestNavigator : Navigator {
    var played: PlayIntent? = null
    var openOrigin: NavigationOrigin? = null
    override fun open(destination: Destination, origin: NavigationOrigin?) { openOrigin = origin }
    override fun play(intent: PlayIntent) { played = intent }
    override fun back() = Unit
    override fun restoreFocus(key: FocusKey) = Unit
    override fun openInstallPermission() = Unit
    override fun chooseApkSaveDestination(suggestedName: String) = Unit
}
