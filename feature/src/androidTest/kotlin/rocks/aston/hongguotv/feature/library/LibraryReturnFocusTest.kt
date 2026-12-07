package rocks.aston.hongguotv.feature.library

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.tv.material3.Text
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import rocks.aston.hongguotv.core.designsystem.*
import rocks.aston.hongguotv.core.model.*
import java.time.LocalDate

/** Exercises the real lazy grid, composition removal, return focus and deletion focus on Android TV. */
class LibraryReturnFocusTest {
    @get:Rule val compose = createComposeRule()

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun statisticsEntryAndBackKeepTheExactHistoryActionWithoutRefreshFocusTheft() {
        val store = ViewModelStore()
        val library = FocusLibrary()
        val navigator = StatisticsFocusNavigator()
        lateinit var vm: LibraryViewModel
        lateinit var registry: TvFocusRegistry
        lateinit var backDispatcher: OnBackPressedDispatcher
        val today = LocalDate.now().toString()
        try {
            compose.runOnIdle {
                vm = LibraryViewModel(FocusAccounts(), library, navigator)
                store.put("library", vm)
            }
            compose.setContent {
                val nav by navigator.state.collectAsState()
                HongguoTheme(referenceViewportWidth = 960) {
                    registry = rememberTvFocusRegistry()
                    backDispatcher = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
                    CompositionLocalProvider(LocalTvFocusRegistry provides registry) {
                        LaunchedEffect(Unit) { registry.request("rail:home") }
                        // The same one-shot origin consumption as AppRoot, after route replacement.
                        LaunchedEffect(nav.restoreFocus) {
                            nav.restoreFocus?.let { key ->
                                registry.request(key.actionKey ?: "${key.destinationKey}:${key.itemKey}")
                                navigator.focusRestored()
                            }
                        }
                        BackHandler(nav.destination == Destination.Statistics) { vm.back() }
                        Row(Modifier.width(tvDp(960)).height(tvDp(480))) {
                            Column(Modifier.width(tvDp(180))) {
                                TvButton("推荐", {}, focusKey = "rail:home")
                                TvButton("历史", {}, focusKey = "rail:history")
                            }
                            Box(Modifier.weight(1f).fillMaxHeight()) {
                                when (nav.destination) {
                                    Destination.Statistics -> StatisticsRoute(vm)
                                    else -> LibraryRoute(vm, LibraryKind.HISTORY)
                                }
                            }
                        }
                    }
                }
            }
            compose.waitUntil { vm.state.value.items.size >= 60 }
            compose.runOnIdle { registry.request("library:statistics") }
            val entry = compose.onNode(hasText("观看统计") and isFocusable())
            entry.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.onNode(hasText("‹") and isFocusable()).assertIsDisplayed().assertIsFocused()
            compose.onNodeWithText("管理").assertDoesNotExist()
            compose.runOnIdle {
                assertEquals(NavigationOrigin("library:HISTORY", FocusKey("library:HISTORY", "statistics", "library:statistics")), navigator.state.value.stack.last().second)
            }
            compose.waitUntil { vm.statistics.value.statistics != null }
            compose.runOnIdle { registry.request("statistics:$today") }
            val chartDay = compose.onNode(hasContentDescription(DateFormats.date(LocalDate.parse(today)), substring = true) and isFocusable())
            chartDay.assertIsDisplayed().assertIsFocused()
            compose.runOnIdle { library.watch.value = library.watch.value.copy(revision = "chart-refresh") }
            compose.waitUntil { vm.statistics.value.statistics?.revision == "chart-refresh" }
            chartDay.assertIsFocused()
            compose.runOnIdle { registry.request("statistics:genres") }
            val genres = compose.onNode(hasText("题材偏好") and isFocusable())
            genres.assertIsDisplayed().assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.runOnIdle { library.watch.value = library.watch.value.copy(revision = "preference-refresh") }
            compose.waitUntil { vm.statistics.value.statistics?.revision == "preference-refresh" }
            genres.assertIsFocused().assertIsSelected()
            compose.runOnIdle { backDispatcher.onBackPressed() }
            entry.assertIsDisplayed().assertIsFocused()
            compose.onNode(hasText("‹") and isFocusable()).assertDoesNotExist()
            compose.runOnIdle {
                assertEquals(Destination.Library(LibraryKind.HISTORY), navigator.state.value.destination)
                assertEquals(1, navigator.state.value.stack.size)
                assertEquals(1, library.pageRequests)
            }
            // A fresh composition with the retained VM enters Back again, rather than the old chart/tab.
            entry.performKeyInput { pressKey(Key.DirectionCenter) }
            compose.onNode(hasText("‹") and isFocusable()).assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            entry.assertIsDisplayed().assertIsFocused()
        } finally { compose.runOnIdle { store.clear() } }
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun notificationsEnterTheirTabButPlaybackReturnAndRefreshKeepTheExactRowAction() {
        val store = ViewModelStore()
        val library = FocusLibrary()
        val accounts = FocusAccounts().apply {
            state.value = AccountState(RequestContext("owner", 1), AccountProfile("owner", "Owner"))
        }
        val navigator = StatisticsFocusNavigator(Destination.Library(LibraryKind.FOLLOWING))
        lateinit var vm: LibraryViewModel
        lateinit var registry: TvFocusRegistry
        try {
            compose.runOnIdle {
                vm = LibraryViewModel(accounts, library, navigator)
                store.put("library", vm)
            }
            compose.setContent {
                val nav by navigator.state.collectAsState()
                HongguoTheme(referenceViewportWidth = 960) {
                    registry = rememberTvFocusRegistry()
                    CompositionLocalProvider(LocalTvFocusRegistry provides registry) {
                        LaunchedEffect(Unit) { registry.request("rail:home") }
                        LaunchedEffect(nav.restoreFocus) {
                            nav.restoreFocus?.let { key ->
                                registry.request(key.actionKey ?: "${key.destinationKey}:${key.itemKey}")
                                navigator.focusRestored()
                            }
                        }
                        LaunchedEffect(nav.destination) {
                            if (nav.destination is Destination.Player) registry.request("test-player:return")
                        }
                        Row(Modifier.width(tvDp(960)).height(tvDp(480))) {
                            TvButton("推荐", {}, Modifier.width(tvDp(180)), focusKey = "rail:home")
                            Box(Modifier.weight(1f).fillMaxHeight()) {
                                when (nav.destination) {
                                    Destination.Notifications -> NotificationsRoute(vm)
                                    is Destination.Player -> TvButton("Player return", vm::back, focusKey = "test-player:return")
                                    else -> LibraryRoute(vm, LibraryKind.FOLLOWING)
                                }
                            }
                        }
                    }
                }
            }
            compose.waitUntil { vm.state.value.query.kind == LibraryKind.FOLLOWING && !vm.state.value.loading }
            compose.runOnIdle { registry.request("follow-tab:notifications") }
            val updates = compose.onNode(hasText("更新提醒") and isFocusable())
            updates.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            updates.assertIsDisplayed().assertIsSelected().assertIsFocused()
            compose.runOnIdle { assertEquals(Destination.Notifications, navigator.state.value.destination) }
            compose.waitUntil { vm.notifications.value.inbox != null && !vm.notifications.value.loading }
            compose.runOnIdle { registry.request("notification-detail:update-1") }
            val detail = compose.onNode(hasText("详情") and isFocusable())
            detail.assertIsDisplayed().assertIsFocused()
            compose.runOnIdle {
                library.inbox = library.inbox.copy(checkedAtMs = 2, items = library.inbox.items.map { it.copy(message = "Updated episode") })
                vm.reloadNotifications(true)
            }
            compose.waitUntil { vm.notifications.value.inbox?.checkedAtMs == 2L && !vm.notifications.value.loading }
            detail.assertIsDisplayed().assertIsFocused()
            updates.assertIsSelected().assertIsNotFocused()
            compose.runOnIdle { registry.request("notification:update-1") }
            val notification = compose.onNode(hasText("Drama 1") and isFocusable())
            notification.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.onNodeWithText("Player return").assertIsDisplayed().assertIsFocused()
            updates.assertDoesNotExist()
            compose.runOnIdle {
                assertTrue(navigator.state.value.destination is Destination.Player)
                assertEquals(FocusKey("notification", "update-1"), navigator.state.value.stack.last().second?.focus)
            }
            compose.onNodeWithText("Player return").performKeyInput { pressKey(Key.DirectionCenter) }
            notification.assertIsDisplayed().assertIsFocused()
            // The old entry effect ran a frame later and would overwrite this exact restored row.
            compose.mainClock.advanceTimeByFrame()
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            notification.assertIsFocused()
            updates.assertIsSelected().assertIsNotFocused()
            compose.runOnIdle { assertNull(vm.notifications.value.entryFocusRequest) }
            compose.runOnIdle { registry.request("follow-tab:following") }
            compose.onNode(hasText("追更") and isFocusable()).performKeyInput { pressKey(Key.DirectionCenter) }
            compose.runOnIdle { registry.request("follow-tab:notifications") }
            updates.performKeyInput { pressKey(Key.DirectionCenter) }
            updates.assertIsSelected().assertIsFocused()
        } finally { compose.runOnIdle { store.clear() } }
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun deepDetailReturnKeepsTheCardVisibleAndDeletionFocusesTheAdjacentCard() {
        val store = ViewModelStore()
        val library = FocusLibrary()
        var showingLibrary by mutableStateOf(true)
        val navigator = FocusNavigator { showingLibrary = false }
        lateinit var vm: LibraryViewModel
        lateinit var registry: TvFocusRegistry
        try {
            compose.runOnIdle {
                vm = LibraryViewModel(FocusAccounts(), library, navigator)
                store.put("library", vm)
            }
            compose.setContent {
                HongguoTheme(referenceViewportWidth = 1280) {
                    registry = rememberTvFocusRegistry()
                    CompositionLocalProvider(LocalTvFocusRegistry provides registry) {
                        if (showingLibrary) LibraryRoute(vm, LibraryKind.HISTORY) else Text("Detail destination")
                    }
                }
            }
            compose.waitUntil { vm.state.value.items.size >= 60 }
            compose.runOnIdle { vm.loadMore() }
            compose.waitUntil { vm.state.value.items.size >= 120 }
            compose.onNode(hasScrollAction()).performScrollToIndex(89)
            compose.runOnIdle { registry.request("library:HISTORY:90") }
            val current = compose.onNode(hasText("Drama 90") and isFocusable())
            current.assertIsDisplayed().assertIsFocused()
            // TV Material surfaces consume D-pad repeat=1 for long press, not pointer gestures.
            current.performKeyInput { keyDown(Key.DirectionCenter); advanceEventTime(1_000); keyUp(Key.DirectionCenter) }
            compose.onNodeWithText("Detail destination").assertIsDisplayed()
            compose.runOnIdle {
                assertEquals(FocusKey("library:HISTORY", "90"), navigator.origin?.focus)
                showingLibrary = true
            }
            compose.waitForIdle()
            compose.runOnIdle { registry.request("library:HISTORY:90") }
            compose.onNode(hasText("Drama 90") and isFocusable()).assertIsDisplayed().assertIsFocused()
            compose.runOnIdle {
                assertEquals(2, library.pageRequests)
                assertEquals(120, vm.state.value.items.size)
                vm.manage()
            }
            compose.onNode(hasText("Drama 90") and isFocusable()).performKeyInput { pressKey(Key.DirectionCenter) }
            compose.onNode(hasText("移除") and isFocused()).assertIsDisplayed().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.waitUntil { !vm.state.value.busy && !vm.state.value.loading && vm.state.value.items.none { it.drama.seriesId == "90" } }
            compose.waitForIdle()
            compose.onNode(hasText("Drama 91") and isFocusable()).assertIsDisplayed().assertIsFocused()
            compose.onNodeWithText("Drama 90").assertDoesNotExist()
            compose.runOnIdle { assertTrue(vm.state.value.managing) }
        } finally { compose.runOnIdle { store.clear() } }
    }
}

private data class StatisticsFocusNavigationState(
    val stack: List<Pair<Destination, NavigationOrigin?>> = listOf(Destination.Library(LibraryKind.HISTORY) to null),
    val restoreFocus: FocusKey? = null,
) {
    val destination: Destination get() = stack.last().first
}

/** Changing route/origin stack keeps the test sensitive to removed requester registrations. */
private class StatisticsFocusNavigator(initial: Destination = Destination.Library(LibraryKind.HISTORY)) : Navigator {
    val state = MutableStateFlow(StatisticsFocusNavigationState(stack = listOf(initial to null)))
    override fun open(destination: Destination, origin: NavigationOrigin?) {
        state.value = state.value.copy(stack = state.value.stack + (destination to origin))
    }
    override fun back() {
        val current = state.value
        state.value = current.copy(stack = current.stack.dropLast(1), restoreFocus = current.stack.last().second?.focus)
    }
    fun focusRestored() { state.value = state.value.copy(restoreFocus = null) }
    override fun restoreFocus(key: FocusKey) { state.value = state.value.copy(restoreFocus = key) }
    override fun play(intent: PlayIntent) = open(Destination.Player(intent), intent.origin)
    override fun openInstallPermission() = error("unused")
    override fun chooseApkSaveDestination(suggestedName: String) = error("unused")
}

private class FocusNavigator(private val openDetail: () -> Unit) : Navigator {
    var origin: NavigationOrigin? = null
    override fun open(destination: Destination, origin: NavigationOrigin?) { this.origin = origin; openDetail() }
    override fun play(intent: PlayIntent) = error("unused")
    override fun back() = Unit
    override fun restoreFocus(key: FocusKey) = Unit
    override fun openInstallPermission() = Unit
    override fun chooseApkSaveDestination(suggestedName: String) = Unit
}
private class FocusAccounts : AccountRepository {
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
private class FocusLibrary : LibraryRepository {
    val watch = MutableStateFlow(WatchStatistics(RequestContext("", 1), "initial", 0, null,
        listOf(WatchDay(LocalDate.now().toString(), 60_000, mapOf(ContentKind.REAL to 60_000), mapOf("都市" to 60_000)))))
    var inbox = NotificationInbox(listOf(NotificationItem("update-1", NotificationKind.SERIES_UPDATE, "Series update", "New episode", 1, false,
        seriesId = "1", drama = Drama("1", "Drama 1", episodeCount = 80))), 1, 1)
    override val state = MutableStateFlow(LibraryState(RequestContext("", 1), (1..180).map {
        LibraryEntry(Drama("$it", "Drama $it", episodeCount = 80), episode = 1, lastPlayedAtMs = (181 - it).toLong())
    }, load = LoadState.Ready))
    var pageRequests = 0
    override suspend fun page(context: RequestContext, query: LibraryQuery, cursor: PageCursor?): Page<LibraryEntry> {
        pageRequests++
        val offset = (cursor as? PageCursor.Opaque)?.value?.toInt() ?: 0
        val end = minOf(offset + 60, state.value.entries.size)
        return Page(state.value.entries.subList(offset, end), if (end < state.value.entries.size) PageCursor.Opaque("history", "library", "$end") else null, total = state.value.entries.size.toLong())
    }
    override suspend fun remove(context: RequestContext, kind: LibraryKind, seriesIds: Set<String>): MutationReceipt {
        state.value = state.value.copy(entries = state.value.entries.filterNot { it.drama.seriesId in seriesIds })
        return MutationReceipt(context, MutationAcknowledgement.LOCAL_COMMITTED)
    }
    override fun observeStatistics(context: RequestContext) = watch
    override suspend fun load(context: RequestContext) = Unit
    override suspend fun progress(context: RequestContext, seriesId: String): LibraryEntry? = null
    override suspend fun saveProgress(context: RequestContext, progress: PlaybackProgress): MutationReceipt = error("unused")
    override suspend fun setFavorite(context: RequestContext, drama: Drama, favorite: Boolean): MutationReceipt = error("unused")
    override suspend fun setVideoLike(context: RequestContext, drama: Drama, videoId: String, episode: Int, liked: Boolean): MutationReceipt = error("unused")
    override suspend fun clear(context: RequestContext, kind: LibraryKind): MutationReceipt = error("unused")
    override suspend fun synchronize(context: RequestContext) = Unit
    override suspend fun setFollow(context: RequestContext, drama: Drama, followed: Boolean): FollowState = error("unused")
    override suspend fun setReservation(context: RequestContext, drama: Drama, reserved: Boolean): ReservationState = error("unused")
    override suspend fun notifications(context: RequestContext, forceRefresh: Boolean): NotificationInbox = inbox
    override suspend fun markNotificationsRead(context: RequestContext, ids: Set<String>) = Unit
    override suspend fun markNotificationPopupsSeen(context: RequestContext, ids: Set<String>) = Unit
    override suspend fun recordWatch(context: RequestContext, batch: WatchBatch) = Unit
    override suspend fun resetStatistics(context: RequestContext): WatchStatistics = error("unused")
}
