package rocks.aston.hongguotv

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import rocks.aston.hongguotv.core.model.*

data class AppNavigationState(
    val stack: List<Destination> = listOf(Destination.Home()),
    val overlays: List<Destination> = emptyList(),
    val overlayIds: List<Long> = emptyList(),
    val restoreFocus: FocusKey? = null,
    val exitRequested: Boolean = false,
    val playRequestId: Long = 0,
) {
    val destination: Destination get() = stack.last()
    val overlay: Destination? get() = overlays.lastOrNull()
}

class AppNavigation : ViewModel(), Navigator {
    private val mutable = MutableStateFlow(AppNavigationState())
    val state = mutable.asStateFlow()
    private val platform = Channel<NavigationEffect>(Channel.BUFFERED)
    val platformEffects = platform.receiveAsFlow()
    private val overlayOrigins = mutableMapOf<Long, NavigationOrigin?>()
    private var stackOrigins: List<NavigationOrigin?> = listOf(null)
    private var started = false
    private var overlaySequence = 0L
    private var playbackSequence = 0L
    private var consumedPlaybackRequest = 0L

    fun start(page: StartupPage) {
        if (started) return
        started = true
        val (destination, railKey) = when (page) {
            StartupPage.RECOMMENDED -> Destination.Home() to "home"
            StartupPage.RANKS -> Destination.Ranks() to "ranks"
            StartupPage.NEW_SERIES -> Destination.NewSeries() to "new"
            StartupPage.HISTORY -> Destination.Library(LibraryKind.HISTORY) to "history"
            StartupPage.FAVORITES -> Destination.Library(LibraryKind.FAVORITES) to "favorites"
        }
        mutable.value = AppNavigationState(listOf(destination), restoreFocus = FocusKey("rail", railKey))
        stackOrigins = listOf(null)
        overlayOrigins.clear()
    }

    override fun open(destination: Destination, origin: NavigationOrigin?) {
        started = true
        val current = mutable.value
        mutable.value = if (destination is Destination.Detail || destination is Destination.ActorDetail) {
            val presentation = ++overlaySequence
            overlayOrigins[presentation] = origin
            current.copy(overlays = current.overlays + destination, overlayIds = current.overlayIds + presentation, exitRequested = false)
        } else {
            val stack = if (destination == current.destination) current.stack else current.stack + destination
            stackOrigins = if (destination == current.destination) stackOrigins.dropLast(1) + (origin ?: stackOrigins.last()) else stackOrigins + origin
            overlayOrigins.clear()
            current.copy(stack = stack, overlays = emptyList(), overlayIds = emptyList(), exitRequested = false)
        }
    }

    fun selectSidebar(destination: Destination) {
        started = true
        stackOrigins = listOf(null)
        overlayOrigins.clear()
        mutable.value = AppNavigationState(listOf(destination))
    }

    override fun play(intent: PlayIntent) {
        val current = mutable.value
        val next = Destination.Player(intent)
        val requestId = ++playbackSequence
        if (current.destination is Destination.Player) {
            // Selecting another episode/series replaces this player; Back still returns to its caller.
            overlayOrigins.clear()
            mutable.value = current.copy(stack = current.stack.dropLast(1) + next, overlays = emptyList(), overlayIds = emptyList(), restoreFocus = null, playRequestId = requestId)
        } else {
            // Modal-local controls disappear when playback opens. Restore their outer page origin.
            val returnOrigin = if (current.overlays.isEmpty()) intent.origin else overlayOrigins[current.overlayIds.first()]
            open(next, returnOrigin)
            mutable.value = mutable.value.copy(restoreFocus = null, playRequestId = requestId)
        }
    }

    /** Retained across Activity recreation; only a new navigation request opens the player. */
    fun consumePlaybackRequest(requestId: Long): Boolean {
        if (requestId != mutable.value.playRequestId || requestId <= consumedPlaybackRequest) return false
        consumedPlaybackRequest = requestId
        return true
    }

    override fun back() {
        val current = mutable.value
        val origin = if (current.overlays.isNotEmpty()) overlayOrigins.remove(current.overlayIds.last()) else stackOrigins.last()
        if (current.overlays.isEmpty() && current.stack.size > 1) stackOrigins = stackOrigins.dropLast(1)
        mutable.value = when {
            current.overlays.isNotEmpty() -> current.copy(overlays = current.overlays.dropLast(1), overlayIds = current.overlayIds.dropLast(1), restoreFocus = origin?.focus)
            current.stack.size > 1 -> current.copy(stack = current.stack.dropLast(1), restoreFocus = origin?.focus)
            else -> current.copy(exitRequested = true)
        }
    }

    fun dismissExit() { mutable.value = mutable.value.copy(exitRequested = false) }
    override fun restoreFocus(key: FocusKey) { mutable.value = mutable.value.copy(restoreFocus = key) }
    fun focusRestored() { mutable.value = mutable.value.copy(restoreFocus = null) }
    override fun openInstallPermission() { platform.trySend(NavigationEffect.OpenInstallPermission) }
    override fun chooseApkSaveDestination(suggestedName: String) { platform.trySend(NavigationEffect.ChooseApkSaveDestination(suggestedName)) }
}
