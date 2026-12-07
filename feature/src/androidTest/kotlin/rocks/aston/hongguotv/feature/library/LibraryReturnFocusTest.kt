package rocks.aston.hongguotv.feature.library

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.tv.material3.Text
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import rocks.aston.hongguotv.core.designsystem.*
import rocks.aston.hongguotv.core.model.*

/** Exercises the real lazy grid, composition removal, return focus and deletion focus on Android TV. */
class LibraryReturnFocusTest {
    @get:Rule val compose = createComposeRule()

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
                vm.manage(); vm.select("90"); vm.requestRemove(); vm.confirmMutation()
            }
            compose.waitUntil { !vm.state.value.busy && !vm.state.value.loading && vm.state.value.items.none { it.drama.seriesId == "90" } }
            compose.waitForIdle()
            compose.onNode(hasText("Drama 91") and isFocusable()).assertIsDisplayed().assertIsFocused()
            compose.onNodeWithText("Drama 90").assertDoesNotExist()
        } finally { compose.runOnIdle { store.clear() } }
    }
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
    override fun observeStatistics(context: RequestContext) = emptyFlow<WatchStatistics>()
    override suspend fun load(context: RequestContext) = Unit
    override suspend fun progress(context: RequestContext, seriesId: String): LibraryEntry? = null
    override suspend fun saveProgress(context: RequestContext, progress: PlaybackProgress): MutationReceipt = error("unused")
    override suspend fun setFavorite(context: RequestContext, drama: Drama, favorite: Boolean): MutationReceipt = error("unused")
    override suspend fun setVideoLike(context: RequestContext, drama: Drama, videoId: String, episode: Int, liked: Boolean): MutationReceipt = error("unused")
    override suspend fun clear(context: RequestContext, kind: LibraryKind): MutationReceipt = error("unused")
    override suspend fun synchronize(context: RequestContext) = Unit
    override suspend fun setFollow(context: RequestContext, drama: Drama, followed: Boolean): FollowState = error("unused")
    override suspend fun setReservation(context: RequestContext, drama: Drama, reserved: Boolean): ReservationState = error("unused")
    override suspend fun notifications(context: RequestContext, forceRefresh: Boolean): NotificationInbox = error("unused")
    override suspend fun markNotificationsRead(context: RequestContext, ids: Set<String>) = Unit
    override suspend fun markNotificationPopupsSeen(context: RequestContext, ids: Set<String>) = Unit
    override suspend fun recordWatch(context: RequestContext, batch: WatchBatch) = Unit
    override suspend fun resetStatistics(context: RequestContext): WatchStatistics = error("unused")
}
