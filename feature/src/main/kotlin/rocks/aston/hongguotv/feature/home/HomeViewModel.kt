package rocks.aston.hongguotv.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import rocks.aston.hongguotv.core.model.AccountRepository
import rocks.aston.hongguotv.core.model.AppException
import rocks.aston.hongguotv.core.model.AppFailure
import rocks.aston.hongguotv.core.model.CatalogRepository
import rocks.aston.hongguotv.core.model.Drama
import rocks.aston.hongguotv.core.model.FailureKind
import rocks.aston.hongguotv.core.model.PageCursor
import rocks.aston.hongguotv.core.model.PreferenceChange
import rocks.aston.hongguotv.core.model.RecommendationChannel
import rocks.aston.hongguotv.core.model.RecommendationDirection
import rocks.aston.hongguotv.core.model.RequestContext
import rocks.aston.hongguotv.core.model.SettingsRepository

data class HomePlaybackSelection(
    val drama: Drama,
    val revision: Long,
    val automatic: Boolean,
    val direction: RecommendationDirection,
)

data class HomeUiState(
    val context: RequestContext,
    val channel: RecommendationChannel = RecommendationChannel.RECOMMENDED,
    val items: List<Drama> = emptyList(),
    val index: Int = -1,
    val nextCursor: PageCursor? = null,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val loaded: Boolean = false,
    val loginRequired: Boolean = false,
    val failure: AppFailure? = null,
    val pagingFailure: AppFailure? = null,
    val selection: HomePlaybackSelection? = null,
    val noticeKey: String? = null,
) {
    val current: Drama? get() = items.getOrNull(index)
    val hasMore: Boolean get() = nextCursor != null
    val counter: String get() = if (items.isEmpty()) "0 / 0" else "${index + 1} / ${items.size}${if (hasMore) "+" else ""}"
}

/** Feed data and selection only. App supplies the one shared player/coordinator. */
class HomeViewModel(
    private val catalog: CatalogRepository,
    private val accounts: AccountRepository,
    private val settings: SettingsRepository,
) : ViewModel() {
    private val mutableState = MutableStateFlow(HomeUiState(accounts.state.value.context))
    val state: StateFlow<HomeUiState> = mutableState.asStateFlow()
    private var requestJob: Job? = null
    private var pagingJob: Job? = null
    private var queryRevision = 0L
    private var selectionRevision = 0L
    private var orientationChecks = 0
    private var orientationCheckedRevision: Long? = null
    private var recordedRevision: Long? = null
    private var pendingAdvanceRevision: Long? = null
    private var pendingAdvanceAutomatic = false

    init {
        viewModelScope.launch {
            accounts.state.map { it.context }.distinctUntilChanged().collect { context ->
                load(context, mutableState.value.channel)
            }
        }
    }

    fun selectChannel(channel: RecommendationChannel) = load(accounts.state.value.context, channel)
    fun refresh() = load(accounts.state.value.context, mutableState.value.channel)

    private fun load(context: RequestContext, channel: RecommendationChannel) {
        requestJob?.cancel()
        pagingJob?.cancel()
        val revision = ++queryRevision
        orientationChecks = 0
        orientationCheckedRevision = null
        recordedRevision = null
        pendingAdvanceRevision = null
        if (channel == RecommendationChannel.FOLLOWING && context.isGuest) {
            mutableState.value = HomeUiState(context, channel, loaded = true, loginRequired = true)
            return
        }
        mutableState.value = HomeUiState(context, channel, loading = true)
        requestJob = viewModelScope.launch {
            try {
                rocks.aston.hongguotv.core.playback.SwitchTiming.mark("feed request")
                val result = readUntilNew(context, channel, null, emptySet())
                if (!current(context, revision)) return@launch
                rocks.aston.hongguotv.core.playback.SwitchTiming.mark("feed list")
                val previous = settings.preferences.value.lastAutomaticRecommendationSeriesId
                val index = chooseStart(result.items, previous)
                mutableState.value = HomeUiState(
                    context, channel, result.items, index, result.cursor, loaded = true,
                    selection = result.items.getOrNull(index)?.let { selection(it, automatic = true) },
                )
                prefetchTail()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (current(context, revision)) mutableState.value = mutableState.value.copy(loading = false, failure = safeFailure(error))
            }
        }
    }

    /** Feed switches consume an initial key press; the stage filters key repeat. */
    fun switch(delta: Int) = switchInternal(delta, automatic = false)

    fun advanceAutomatically() = switchInternal(1, automatic = true)

    private fun switchInternal(delta: Int, automatic: Boolean) {
        if (delta == 0) return
        val current = mutableState.value
        if (current.loading || current.index < 0) return
        val target = current.index + if (delta > 0) 1 else -1
        when {
            target < 0 -> {
                pendingAdvanceRevision = null
                mutableState.value = current.copy(noticeKey = "ui.firstRecommendation")
            }
            target < current.items.size -> selectIndex(target, automatic = automatic)
            current.hasMore || current.pagingFailure != null -> loadMore(advance = true, automatic = automatic)
            else -> mutableState.value = current.copy(noticeKey = "ui.allRecommendations")
        }
    }

    fun clearNotice() { mutableState.value = mutableState.value.copy(noticeKey = null) }

    fun loadMore(advance: Boolean = false, automatic: Boolean = false) {
        val before = mutableState.value
        val cursor = before.nextCursor ?: return
        if (advance) {
            pendingAdvanceRevision = before.selection?.revision
            pendingAdvanceAutomatic = automatic
        }
        if (before.loading || before.loadingMore || pagingJob?.isActive == true) return
        val revision = queryRevision
        val oldSize = before.items.size
        mutableState.value = before.copy(loadingMore = true, pagingFailure = null, noticeKey = null)
        pagingJob = viewModelScope.launch {
            try {
                val result = readUntilNew(before.context, before.channel, cursor, before.items.mapTo(mutableSetOf()) { it.seriesId })
                if (!current(before.context, revision)) return@launch
                val latest = mutableState.value
                mutableState.value = latest.copy(items = latest.items + result.items, nextCursor = result.cursor, loadingMore = false)
                val shouldAdvance = pendingAdvanceRevision != null && latest.selection?.revision == pendingAdvanceRevision
                pendingAdvanceRevision = null
                if (shouldAdvance && result.items.isNotEmpty()) {
                    selectIndex(oldSize, automatic = pendingAdvanceAutomatic)
                } else if (shouldAdvance && result.items.isEmpty() && result.cursor == null) {
                    mutableState.value = mutableState.value.copy(noticeKey = "ui.allRecommendations")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (!current(before.context, revision)) return@launch
                val latest = mutableState.value
                val waiting = pendingAdvanceRevision != null && latest.selection?.revision == pendingAdvanceRevision
                mutableState.value = latest.copy(
                    loadingMore = false, pagingFailure = safeFailure(error),
                    noticeKey = if (waiting) "ui.recommendationRetry" else latest.noticeKey,
                )
                pendingAdvanceRevision = null
            }
        }
    }

    private data class Batch(val items: List<Drama>, val cursor: PageCursor?)

    /** Empty/duplicate pages may advance. A stalled cursor is a protocol failure, not end-of-feed. */
    private suspend fun readUntilNew(
        context: RequestContext,
        channel: RecommendationChannel,
        initialCursor: PageCursor?,
        existing: Set<String>,
    ): Batch {
        var cursor = initialCursor
        val seenCursors = mutableSetOf<PageCursor?>()
        repeat(8) {
            currentCoroutineContext().ensureActive()
            if (!seenCursors.add(cursor)) throw AppException(AppFailure(FailureKind.INVALID_DATA, "推荐分页未推进，请重试。", retryable = true))
            val response = catalog.recommendations(context, channel, cursor).page
            val items = response.items.filter { it.seriesId.isNotBlank() && it.seriesId !in existing }.distinctBy { it.seriesId }
            val next = response.nextCursor.takeIf { response.hasMore }
            if (response.hasMore && next == null) throw AppException(AppFailure(FailureKind.INVALID_DATA, "推荐分页信息缺失，请重试。", retryable = true))
            if (items.isNotEmpty() || next == null) return Batch(items, next)
            cursor = next
        }
        throw AppException(AppFailure(FailureKind.INVALID_DATA, "推荐暂未返回新内容，请重试。", retryable = true))
    }

    private fun selectIndex(index: Int, automatic: Boolean, preserveOrientation: Boolean = false) {
        val current = mutableState.value
        val drama = current.items.getOrNull(index) ?: return
        if (!preserveOrientation) orientationChecks = 0
        pendingAdvanceRevision = null
        orientationCheckedRevision = null
        recordedRevision = null
        mutableState.value = current.copy(index = index, selection = selection(drama, automatic), noticeKey = null)
        prefetchTail()
    }

    private fun selection(drama: Drama, automatic: Boolean) = HomePlaybackSelection(
        drama = drama,
        revision = ++selectionRevision,
        automatic = automatic,
        direction = if (automatic) settings.preferences.value.recommendationDirection else RecommendationDirection.ALL,
    )

    private fun prefetchTail() {
        val current = mutableState.value
        // Allow one step for paging before the two upcoming directories are needed.
        if (current.index >= current.items.lastIndex - 3 && current.hasMore && current.pagingFailure == null) loadMore()
    }

    /** Unknown or square dimensions retain baseline behavior and do not reject the source. */
    fun onVideoDimensions(revision: Long, width: Int, height: Int) {
        val current = mutableState.value
        val selection = current.selection ?: return
        if (selection.revision != revision || !selection.automatic || orientationCheckedRevision == revision) return
        val matches = matchesDirection(selection.direction, width, height) ?: return
        orientationCheckedRevision = revision
        if (!matches && ++orientationChecks < 8 && current.index + 1 < current.items.size) {
            selectIndex(current.index + 1, automatic = true, preserveOrientation = true)
        }
    }

    /** Persist only a source that actually started; preparing or rejected candidates do not count. */
    fun onPlaybackStarted(revision: Long) {
        val selection = mutableState.value.selection ?: return
        if (selection.revision != revision || !selection.automatic || recordedRevision == revision) return
        recordedRevision = revision
        val context = mutableState.value.context
        viewModelScope.launch {
            if (accounts.state.value.context == context && mutableState.value.selection?.revision == revision) {
                try {
                    settings.update(PreferenceChange.LastAutomaticRecommendation(selection.drama.seriesId))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Playback remains valid. A later automatic selection may retry this preference.
                    if (recordedRevision == revision) recordedRevision = null
                }
            }
        }
    }

    private fun current(context: RequestContext, revision: Long): Boolean =
        revision == queryRevision && context == accounts.state.value.context && context == mutableState.value.context

    private fun safeFailure(error: Exception): AppFailure =
        (error as? AppException)?.failure ?: AppFailure(FailureKind.NETWORK, "推荐加载失败，请稍后重试。", retryable = true)

    companion object {
        fun chooseStart(items: List<Drama>, previous: String?): Int = when {
            items.isEmpty() -> -1
            previous == null -> 0
            else -> items.indexOfFirst { it.seriesId != previous }.takeIf { it >= 0 } ?: 0
        }

        fun matchesDirection(direction: RecommendationDirection, width: Int, height: Int): Boolean? = when {
            direction == RecommendationDirection.ALL -> true
            width <= 0 || height <= 0 || width == height -> null
            direction == RecommendationDirection.LANDSCAPE -> width > height
            else -> height > width
        }
    }
}
