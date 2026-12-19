package rocks.aston.hongguotv.feature.player

import android.os.SystemClock
import android.view.KeyEvent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.playback.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

sealed interface PlayerEffect {
    data class AdvanceRecommendation(val selectionRevision: Long,val source: PlaybackSourceIdentity): PlayerEffect
}

enum class PlayerPanel { NONE, QUALITY, SPEED, SEASONS, COMMENTS, DIAGNOSTICS, DANMAKU_COMPOSER, END_RECOMMENDATIONS }

data class PlayerUiState(
    val context: RequestContext,
    val drama: Drama? = null,
    val episodes: List<Episode> = emptyList(),
    val episode: Episode? = null,
    val seasons: List<SeriesSeason> = emptyList(),
    val playback: PlaybackSnapshot = PlaybackSnapshot(null),
    val preparing: Boolean = false,
    val showCover: Boolean = true,
    val presentationSource: PlaybackSourceIdentity? = null,
    val presentationWidth: Int = 0,
    val presentationHeight: Int = 0,
    val controlsVisible: Boolean = true,
    val fullscreen: Boolean = false,
    val recommendation: Boolean = false,
    val selectionRevision: Long = 0,
    val automaticSelection: Boolean = false,
    val panel: PlayerPanel = PlayerPanel.NONE,
    val quality: String? = null,
    val qualities: List<String> = emptyList(),
    val preferences: PlaybackPreferences = PlaybackPreferences(),
    val engagement: Engagement? = null,
    val favorite: Boolean = false,
    val liked: Boolean = false,
    val comments: List<DiscussionItem> = emptyList(),
    val discussionCursor: PageCursor? = null,
    val commentsTotal: Long? = null,
    val replies: Map<String,List<DiscussionItem>> = emptyMap(),
    val replyCursors: Map<String,PageCursor?> = emptyMap(),
    val replyLoaded: Set<String> = emptySet(),
    val expandedReplies: Set<String> = emptySet(),
    val replyLoading: Set<String> = emptySet(),
    val replyFailures: Map<String,AppFailure> = emptyMap(),
    val discussionLoading: Boolean = false,
    val commentsFailure: AppFailure? = null,
    val discussionFailure: AppFailure? = null,
    val composer: String = "",
    val replyingTo: DiscussionItem? = null,
    val publicationBusy: Boolean = false,
    val danmaku: List<DiscussionItem> = emptyList(),
    val phoneEditor: PhoneInputSession? = null,
    val nextSeasonHint: SeriesSeason? = null,
    val endRecommendations: List<Drama> = emptyList(),
    val endRecommendationCountdownSeconds: Int? = null,
    val endPrompt: PlayerEndPrompt? = null,
    val clock: String = "",
    val failure: AppFailure? = null,
    val notice: AppFailure? = null,
    val toolbarFocusRevision: Long = 0,
    val feedFocusRevision: Long = 0,
)

class PlayerViewModel(
    val controller: PlaybackController,
    private val media: MediaRepository,
    private val series: SeriesRepository,
    private val catalog: CatalogRepository,
    private val library: LibraryRepository,
    private val engagement: EngagementRepository,
    private val settings: SettingsRepository,
    private val account: AccountRepository,
    private val phoneInput: PhoneInputRepository,
    private val navigator: Navigator,
    private val monotonic: ()->Long = SystemClock::elapsedRealtime,
    private val wallClock: ()->Long = System::currentTimeMillis,
) : ViewModel() {
    private val mutableState = MutableStateFlow(PlayerUiState(account.state.value.context))
    val state: StateFlow<PlayerUiState> = mutableState.asStateFlow()
    private val effectChannel = Channel<PlayerEffect>(Channel.BUFFERED)
    val effects = effectChannel.receiveAsFlow()
    private var handledEndSource: PlaybackSourceIdentity? = null
    private data class EndRecommendationOffer(
        val source: PlaybackSourceIdentity,
        val context: RequestContext,
        val generation: Long,
        val items: List<Drama>,
        val manualOnly: Boolean,
        var canceled: Boolean = false,
        var started: Boolean = false,
    )
    private var relatedRecommendations: List<Drama> = emptyList()
    private var endRecommendationOffer: EndRecommendationOffer? = null
    private var endRecommendationJob: Job? = null
    private var endRecommendationFirstFocused = false
    private var feedFocused = false
    private var pendingCardCinema = false
    private var playbackWindowFocused = true
    private data class PendingCompletion(val source: PlaybackSourceIdentity,val context: RequestContext,val generation: Long)
    private var pendingCompletion: PendingCompletion? = null
    private var continuationJob: Job? = null
    private var continuationRevision = 0L
    private data class EndSequence(
        val source: PlaybackSourceIdentity,val context: RequestContext,val generation: Long,
        val related: List<Drama>,val nextSeason: SeriesSeason?,val manualOnly: Boolean,
        var reservationHandled: Boolean = false,var followHandled: Boolean = false,var prompted: Boolean = false,
    )
    private var endSequence: EndSequence? = null
    private var endPromptJob: Job? = null
    private var endPromptRevision = 0L
    private val mutableDimensions = MutableStateFlow(0 to 0)
    val presentationDimensions: StateFlow<Pair<Int,Int>> = mutableDimensions.asStateFlow()
    private var generation = 0L
    private var playbackIdentity: PlaybackIdentity? = null
    // The UI can show the next recommendation before the current source retires.
    private var progressDrama: Drama? = null
    private var progressEpisode: Episode? = null
    private var reversingEpisodes = false
    private var savedOnExit: PlaybackIdentity? = null
    private var openJob: Job? = null
    private var commentsJob: Job? = null
    private val replyJobs = mutableMapOf<String,Job>()
    private var commentsEmptyPages = 0
    private val replyEmptyPages = mutableMapOf<String,Int>()
    private var discussionRevision = 0L
    private var danmakuJob: Job? = null
    private var hideJob: Job? = null
    private val transition = Mutex()
    private var currentLease: MediaLease? = null
    private val retiredLeases = mutableListOf<MediaLease>()
    private var feedRequest: MediaRequest? = null
    private var retiringFeedRequest: MediaRequest? = null
    private var previousFeed: Pair<MediaRequest, MediaLease>? = null
    private var previousExpiry: Job? = null

    private fun discardFeedHistory() {
        feedRequest = null
        retiringFeedRequest = null
        previousExpiry?.cancel()
        previousFeed?.second?.close()
        previousFeed = null
    }

    // Until replacement presentation, native code may still read every retired lease.
    private fun onReplacementReady() {
        val key = retiringFeedRequest
        retiringFeedRequest = null
        if (key != null && retiredLeases.isNotEmpty()) {
            previousFeed = key to retiredLeases.removeAt(retiredLeases.lastIndex)
            previousExpiry = viewModelScope.launch {
                delay(if (key.seriesId != feedRequest?.seriesId) 120_000L else 10_000L)
                previousFeed?.second?.close()
                previousFeed = null
            }
        }
        retiredLeases.forEach { it.close() }
        retiredLeases.clear()
    }
    private var lastIntent: PlayIntent? = null
    private var foreground = true
    private var visible = true
    private var closed = false
    private var wantsPlay = true
    private var candidate: Drama? = null
    private var candidateContextRevision = 0L
    private var candidateTarget: Pair<Drama,Episode>? = null
    private var feedWarmupRevision = -1L
    private var candidateLookup: Job? = null
    private data class Lookup(val context: RequestContext, val drama: Drama, val result: Deferred<SeriesDetail>)
    private var speculative: Lookup? = null
    private var following: Lookup? = null
    private var selectedLookup: Lookup? = null

    private fun takeLookup(context: RequestContext, selected: Drama?): Lookup? {
        val lookup = listOfNotNull(speculative, following).firstOrNull {
            it.context == context && selected == it.drama && it.result.isActive
        } ?: return null
        if (lookup === speculative) speculative = null else following = null
        return lookup
    }

    private fun clearLookups() {
        candidateLookup?.cancel()
        speculative?.result?.cancel()
        following?.result?.cancel()
        following = null
        selectedLookup?.result?.cancel()
        speculative = null
        selectedLookup = null
    }
    private data class Directory(val owner: RequestContext, val detail: SeriesDetail, val fetchedAt: Long)
    private val directories = ArrayDeque<Directory>(4)
    private var renewal: Job? = null
    private var renewalRevision = -1L

    // Playing and previous plus two upcoming directories. Hits never extend freshness.
    fun cachedDetail(context: RequestContext, id: String, type: String): SeriesDetail? =
        directories.firstOrNull { entry ->
            entry.owner == context && entry.detail.drama.seriesId == id && entry.detail.drama.contentType == type &&
                monotonic() - entry.fetchedAt in 0L until 120_000L
        }?.detail

    private suspend fun directory(context: RequestContext, intent: PlayIntent, refresh: Boolean = false): SeriesDetail {
        val cached = directories.firstOrNull {
            it.owner == context && it.detail.drama.seriesId == intent.seriesId && it.detail.drama.contentType == intent.contentType
        }
        if (cached != null) {
            val drama = cached.detail.drama
            val hint = intent.drama
            if (!refresh && monotonic() - cached.fetchedAt in 0L until 120_000L &&
                (hint == null || (hint.episodeCount <= 0 || hint.episodeCount == drama.episodeCount) &&
                    (hint.accessibleEpisodeCount == null || hint.accessibleEpisodeCount == drama.accessibleEpisodeCount) &&
                    (hint.videoIds.isEmpty() || hint.videoIds == drama.videoIds)) &&
                (intent.kind == PlayIntentKind.RECOMMENDATION || intent.kind == PlayIntentKind.EPISODE &&
                    cached.detail.episodes.any { it.index == intent.episodeIndex && it.videoId == intent.videoId })
            ) return cached.detail
            directories.remove(cached)
        }
        return fetchDirectory(context, intent.seriesId, intent.contentType)
    }

    private suspend fun fetchDirectory(context: RequestContext, seriesId: String, contentType: String): SeriesDetail {
        val detail = series.detail(context, seriesId, contentType)
        currentCoroutineContext().ensureActive()
        val drama = detail.drama
        if (context != account.state.value.context || drama.seriesId != seriesId || drama.contentType != contentType) return detail
        directories.removeAll { it.owner == context && it.detail.drama.seriesId == seriesId && it.detail.drama.contentType == contentType }
        if (drama.episodeCount > 0 && detail.episodes.size == drama.episodeCount &&
            (drama.accessibleEpisodeCount ?: drama.episodeCount) >= drama.episodeCount &&
            detail.episodes.withIndex().all { (i, e) -> e.index == i + 1 && e.videoId.isNotBlank() && !e.locked && !e.lockedInferred }
        ) {
            if (directories.size == 4) directories.removeFirst()
            directories.addLast(Directory(context, detail, monotonic()))
        }
        return detail
    }
    private fun renewBeforeEnd(s: PlayerUiState, drama: Drama) {
        val remaining = s.playback.durationMs - s.playback.positionMs
        if (remaining !in 1..20_000L || renewalRevision == generation) return
        val cached = directories.firstOrNull { it.owner == s.context &&
            it.detail.drama.seriesId == drama.seriesId && it.detail.drama.contentType == drama.contentType }
        if (cached != null && monotonic() - cached.fetchedAt + remaining < 120_000L) return
        renewalRevision = generation
        renewal = viewModelScope.launch {
            try {
                fetchDirectory(s.context, drama.seriesId, drama.contentType)
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { /* Normal foreground validation still runs on a miss. */ }
        }
    }
    private var focusedEpisodeJob: Job? = null
    fun focusEpisode(episode: Episode?) {
        focusedEpisodeJob?.cancel()
        focusedEpisodeJob = null
        prefetch.focus(null)
        val s = state.value
        val drama = s.drama ?: return
        if (episode == null || episode.videoId == s.episode?.videoId || episode.locked ||
            s.episodes.none { it.index == episode.index && it.videoId == episode.videoId }) return
        val revision = generation
        focusedEpisodeJob = viewModelScope.launch {
            delay(140)
            if (!owns(revision, s.context) || !visible || !foreground || state.value.preparing ||
                settings.preferences.value.playback.prefetch == PrefetchMode.DISABLED) return@launch
            val target = request(s.context, drama, episode, MediaPurpose.PREFETCH).copy(readingMode = ReadingMode.RANGE)
            prefetch.focus(target)
        }
    }
    private var stableSince = 0L
    private var lastSaveAt = 0L
    private var lastDanmakuWindow = -1L
    private var phoneEditorRevision = 0L
    private val watch = WatchAccumulator()
    private val pendingWatch = mutableListOf<Pair<RequestContext,WatchBatch>>()
    private var watchSegments = mutableListOf<WatchSegment>()
    private var statRevision: String? = null
    private var statJob: Job? = null
    private val prefetch = PrefetchLane(viewModelScope, media,
        ready = { ticket, lease -> if (isPlaybackEligible()) controller.prepareCandidate(ticket, lease.media) },
        retired = { controller.cancelCandidate(it) }, now = monotonic)

    init {
        controller.setVolume(100.0)
        viewModelScope.launch {
            controller.state.collect { snapshot ->
                if (snapshot.identity == playbackIdentity && playbackIdentity?.sessionRevision == generation) {
                    val old = state.value.playback
                    mutableState.update { it.copy(playback = snapshot, failure = snapshot.failure ?: it.failure) }
                    if (old.phase != snapshot.phase) {
                        if (snapshot.phase == PlaybackPhase.PLAYING) {
                            stableSince = monotonic()
                            if (!state.value.automaticSelection || lastIntent?.kind != PlayIntentKind.EPISODE) revealControls()
                        }
                        else {
                            stableSince = 0
                            // EOF continuation still needs the prepared next episode.
                            if (snapshot.phase != PlaybackPhase.ENDED && !(feedWarmupRevision == generation && state.value.preparing && wantsPlay)) prefetch.clear()
                            hideJob?.cancel()
                        }
                    }
                    if (snapshot.phase != PlaybackPhase.ENDED) {
                        if (endRecommendationOffer != null) resetEndRecommendations()
                        if (endSequence != null) resetEndSequence()
                    }
                    if (old.phase != snapshot.phase || old.firstFrameReady != snapshot.firstFrameReady) maybePrefetch()
                    collectWatch(snapshot)
                }
            }
        }
        viewModelScope.launch { controller.events.collect { event ->
            if (event.source.playback != playbackIdentity || event.source.playback.sessionRevision != generation ||
                event.source.mediaId != currentLease?.media?.id) return@collect
            when (event) {
                is PlaybackEvent.Ended -> { if (handledEndSource != event.source) { handledEndSource = event.source; queueProgress(completed = true); onEnded(event.source) } }
                is PlaybackEvent.Failed -> { pendingCardCinema = false; discardFeedHistory(); retiredLeases.forEach { it.close() }; retiredLeases.clear(); prefetch.clear(); mutableState.update { it.copy(failure = event.failure, controlsVisible = true, preparing = false) } }
                is PlaybackEvent.PresentationReady -> {
                    mutableDimensions.value = event.width to event.height
                    onReplacementReady()
                    val enterCinema = pendingCardCinema && settings.preferences.value.autoCinema &&
                        foreground && visible && feedFocused && playbackWindowFocused &&
                        state.value.panel == PlayerPanel.NONE && state.value.failure == null
                    pendingCardCinema = false
                    mutableState.update { it.copy(preparing = false, fullscreen = it.fullscreen || enterCinema, presentationSource = event.source,presentationWidth = event.width,presentationHeight = event.height) }
                    if (enterCinema) revealControls()
                    maybePrefetch()
                }
                is PlaybackEvent.SoftwareFallback -> mutableState.update { it.copy(notice = AppFailure(FailureKind.DECODER, event.reason)) }
            }
        } }
        viewModelScope.launch { settings.preferences.collect { prefs ->
            val previous = state.value.preferences
            mutableState.update { it.copy(preferences = prefs.playback) }
            controller.setSpeed(prefs.playback.speed)
            controller.setDecodeMode(prefs.playback.decodeMode)
            if (previous.prefetch != prefs.playback.prefetch || previous.decodeMode != prefs.playback.decodeMode || previous.quality != prefs.playback.quality) {
                renewal?.cancel()
                discardFeedHistory()
                prefetch.clear()
            }
            if (!prefs.playback.danmaku.enabled) { danmakuJob?.cancel(); mutableState.update { it.copy(danmaku = emptyList()) } }
            else { lastDanmakuWindow = -1 }
        } }
        viewModelScope.launch { account.state.map { it.context }.distinctUntilChanged().collect { context ->
            if (context != state.value.context) {
                ++generation; renewal?.cancel(); cancelPendingContinuation(clear = true); resetEndSequence(); resetEndRecommendations(); relatedRecommendations = emptyList(); openJob?.cancel(); cancelDiscussion(); danmakuJob?.cancel(); hideJob?.cancel(); prefetch.clear()
                discardFeedHistory()
                transition.withLock { flushProgress(); controller.stop(); currentLease?.close(); retiredLeases.forEach { it.close() }; retiredLeases.clear(); currentLease = null; playbackIdentity = null }
                flushWatch(); watch.reset(); watchSegments.clear(); statRevision = null; clearLookups(); candidateTarget = null; candidate = null
                directories.clear()
                mutableState.value = PlayerUiState(context, preferences = settings.preferences.value.playback)
            }
            statJob?.cancel()
            statJob = launch {
                try { library.observeStatistics(context).collect { stats -> if (context == state.value.context) {
                    if (statRevision != null && statRevision != stats.revision) { watch.reset(); watchSegments.clear(); pendingWatch.removeAll { it.first == context } }
                    statRevision = stats.revision
                } } }
                catch (cancel: CancellationException) { throw cancel }
                catch (error: Exception) { if (context == state.value.context) notice(error) }
            }
        } }
        viewModelScope.launch { library.state.collect(::updateLibraryFlags) }
        viewModelScope.launch { phoneInput.state.collect { input ->
            val current = state.value.phoneEditor
            if (current != null) mutableState.update { it.copy(phoneEditor = input.editor?.takeIf { editor -> editor.id == current.id }) }
        } }
        viewModelScope.launch { phoneInput.submissions.collect { submission ->
            val editor = state.value.phoneEditor ?: return@collect
            if (submission.sessionId != editor.id) return@collect
            mutableState.update { it.copy(composer = submission.value, phoneEditor = null) }
            try { phoneInput.acknowledge(submission.id, editor.id) } catch (cancel: CancellationException) { throw cancel } catch (error: Exception) { notice(error) }
        } }
        viewModelScope.launch {
            val format = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.of("Asia/Shanghai"))
            while (isActive) {
                mutableState.update { it.copy(clock = format.format(Instant.ofEpochMilli(wallClock()))) }
                val s = state.value
                if (isPlaybackEligible()) {
                    maybePrefetch()
                    if (s.preferences.danmaku.enabled) requestDanmaku()
                    if (monotonic() - lastSaveAt >= 5_000) flushProgress()
                }
                if (watchSegments.sumOf { it.durationMs } >= 10_000) flushWatch()
                drainWatch()
                delay(1_000)
            }
        }
    }

    fun open(intent: PlayIntent) {
        val fromCard = when (intent.origin?.destinationKey?.substringBefore(':')) {
            "discover", "search", "library", "actor" -> intent.kind != PlayIntentKind.RECOMMENDATION
            else -> false
        }
        start(intent, recommendation = intent.kind == PlayIntentKind.RECOMMENDATION, fromCard = fromCard)
        if (fromCard) requestFeedFocus()
    }
    fun selectRecommendation(drama: Drama, selectionRevision: Long, automatic: Boolean) {
        if (state.value.recommendation && state.value.selectionRevision == selectionRevision && state.value.drama?.seriesId == drama.seriesId) return
        start(PlayIntent(drama.seriesId, drama.contentType, PlayIntentKind.RECOMMENDATION, drama = drama), true, selectionRevision, automatic)
    }
    private fun lookupDirectory(context: RequestContext, drama: Drama) = viewModelScope.async {
        directory(context, PlayIntent(drama.seriesId, drama.contentType, PlayIntentKind.RECOMMENDATION, drama = drama))
    }

    fun setRecommendationCandidate(drama: Drama?, contextRevision: Long = 0, selected: Drama? = null, afterNext: Drama? = null) {
        val ahead = afterNext?.takeIf { it != drama && it != selected && settings.preferences.value.playback.prefetch != PrefetchMode.DISABLED }
        val context = state.value.context
        if (candidate == drama && candidateContextRevision == contextRevision) {
            if (following?.drama != ahead) {
                following?.result?.cancel()
                following = ahead?.let { Lookup(context, it, lookupDirectory(context, it)) }
            }
            return
        }
        // Home can advance the candidate before its selection effect starts playback.
        if (selected == null || selected.seriesId != candidate?.seriesId || selected.contentType != candidate?.contentType) prefetch.clearRecommendation()
        val pending = takeLookup(context, selected)
        val promoted = takeLookup(context, drama)
        clearLookups()
        selectedLookup = pending
        candidateContextRevision = contextRevision
        candidate = drama; candidateTarget = null
        if (drama == null) return
        val lookup = promoted?.result ?: lookupDirectory(context, drama)
        speculative = Lookup(context, drama, lookup)
        if (ahead != null) following = Lookup(context, ahead, lookupDirectory(context, ahead))
        candidateLookup = viewModelScope.launch {
            try {
                val detail = lookup.await()
                val history = resumeEntry(context,drama.seriesId)
                if (candidate?.seriesId == drama.seriesId && context == state.value.context && candidateContextRevision == contextRevision) {
                    val target = detail.episodes.firstOrNull { it.index == history?.episode } ?: detail.episodes.firstOrNull()
                    if (target != null) {
                        candidateTarget = detail.drama to target
                        if (settings.preferences.value.playback.prefetch != PrefetchMode.DISABLED && foreground) {
                            if (selected == drama && state.value.drama == null && !target.locked && !target.lockedInferred) {
                                val entry = request(context, detail.drama, target, MediaPurpose.PREFETCH)
                                prefetch.offer(entry.copy(readingMode = ReadingMode.RANGE), PrefetchLane.Priority.RECOMMENDATION)
                            }
                            counts(context, detail.drama.seriesId, target.videoId)
                        }
                        maybePrefetch()
                    }
                }
            } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { }
        }
    }

    private fun start(intent: PlayIntent, recommendation: Boolean = state.value.recommendation, selectionRevision: Long = state.value.selectionRevision, automatic: Boolean = false, preservePause: Boolean = false, fromCard: Boolean = false) {
        if (closed) return
        cancelPhoneEditor()
        cancelPendingContinuation(clear = true)
        resetEndSequence()
        resetEndRecommendations()
        relatedRecommendations = emptyList()
        lastIntent = intent
        renewal?.cancel()
        pendingCardCinema = fromCard && settings.preferences.value.autoCinema
        focusEpisode(null)
        val revision = ++generation
        val context = account.state.value.context
        if (!preservePause) wantsPlay = true
        val oldState = state.value
        val switchingSeries = oldState.drama?.seriesId != intent.seriesId
        if (oldState.playback.phase == PlaybackPhase.PLAYING) controller.pause()
        val cover = switchingSeries || oldState.preparing && oldState.showCover
        val autoEpisode = automatic && intent.kind == PlayIntentKind.EPISODE && !switchingSeries
        SwitchTiming.mark("begin ${intent.kind} auto=$autoEpisode")
        val record = library.state.value.takeIf { it.context == context }?.entries?.firstOrNull { it.drama.seriesId == intent.seriesId }
        val feedSwitch = switchingSeries && intent.kind == PlayIntentKind.RECOMMENDATION && !preservePause
        val cached = if (intent.kind == PlayIntentKind.RECOMMENDATION)
            cachedDetail(context, intent.seriesId, intent.contentType) else null
        val resumeIndex = writes[context to intent.seriesId]?.episode ?: record?.episode ?: 1
        val previewEpisode = cached?.episodes?.let { episodes ->
            episodes.firstOrNull { it.index == resumeIndex } ?: episodes.firstOrNull()
        }
        val previewId = intent.videoId ?: previewEpisode?.videoId
        fun readyForSwitch(media: MediaRequest) =
            previousFeed?.first == media || prefetch.hasReadyCandidate(media)
        val skipCover = feedSwitch && cached != null && previewEpisode != null &&
            readyForSwitch(request(context, cached.drama, previewEpisode, MediaPurpose.PLAYBACK))
        val preview = previewId?.let { recentCounts[CountKey(context, intent.seriesId, it)] }
            ?.takeIf { monotonic() - it.first in 0L until 30_000 && it.second.isCompleted && !it.second.isCancelled }?.second
        val target = intent.drama?.takeIf { intent.kind == PlayIntentKind.RECOMMENDATION && !preservePause }
        val pending = selectedLookup?.takeIf { it.context == context && it.drama == target } ?: takeLookup(context, target)
        if (selectedLookup !== pending) selectedLookup?.result?.cancel()
        selectedLookup = null
        openJob?.cancel(); cancelDiscussion(); danmakuJob?.cancel(); hideJob?.cancel()
        openJob = viewModelScope.launch {
            var lease: MediaLease? = null
            val cachedCounts = preview?.await()?.takeIf { it.seriesId == intent.seriesId && it.videoId == previewId }
            mutableState.update { it.copy(context = context, drama = intent.drama ?: it.drama?.takeIf { drama -> drama.seriesId == intent.seriesId }, preparing = true, presentationSource = null, presentationWidth = 0, presentationHeight = 0, showCover = cover && !skipCover, controlsVisible = !autoEpisode && (cover || it.controlsVisible), favorite = (record?.favoriteAtMs ?: 0) > 0, liked = record?.likedVideos?.any { it.videoId == previewId } == true, episode = if (switchingSeries) null else it.episode, episodes = if (switchingSeries) emptyList() else it.episodes, recommendation = recommendation, selectionRevision = selectionRevision, automaticSelection = automatic, failure = null, panel = PlayerPanel.NONE, phoneEditor = null, nextSeasonHint = null, endRecommendations = emptyList(), endRecommendationCountdownSeconds = null, endPrompt = null, publicationBusy = false, composer = "", replyingTo = null, discussionFailure = null, commentsFailure = null, comments = emptyList(), replies = emptyMap(), replyCursors = emptyMap(), replyLoaded = emptySet(), expandedReplies = emptySet(), replyLoading = emptySet(), replyFailures = emptyMap(), discussionCursor = null, discussionLoading = false, commentsTotal = null, danmaku = emptyList(), engagement = cachedCounts) }
            try {
                transition.withLock {
                    ensureCurrent(revision, context)
                    queueProgress(oldState)
                    val detail = run {
                        val joined = try { pending?.result?.await() } catch (_: Exception) {
                            currentCoroutineContext().ensureActive()
                            null
                        }
                        try {
                            (joined ?: directory(context, intent, refresh = preservePause)).also { SwitchTiming.mark("directory") }
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (error: Exception) {
                            // Recommendation cards and history entries can carry a
                            // verified video ID. Use that identity only when the
                            // directory really was an empty HTTP 200 response.
                            // Business, auth, lock and malformed-data failures must
                            // remain visible to the caller.
                            if (!isEmptyDirectoryFailure(error)) throw error
                            val card = intent.drama
                            val vid = intent.videoId ?: card?.videoId
                            val index = intent.episodeIndex?.takeIf { it > 0 } ?: 1
                            if (intent.kind in setOf(PlayIntentKind.RECOMMENDATION, PlayIntentKind.RESUME) &&
                                !vid.isNullOrEmpty() && vid.length <= 32 && vid.all { it in '0'..'9' } && vid.any { it != '0' }) {
                                val episode = Episode(index, vid)
                                SeriesDetail(card?.copy(
                                    videoId = vid,
                                    videoIds = card.videoIds.ifEmpty { listOf(vid) },
                                    episodeCount = maxOf(card.episodeCount, index),
                                ) ?: Drama(intent.seriesId, "未命名短剧", videoId = vid, videoIds = listOf(vid), episodeCount = index), listOf(episode))
                            } else throw error
                        }
                    }
                    ensureCurrent(revision, context)
                    val episodes = detail.episodes.ifEmpty { detail.drama.videoIds.mapIndexed { index, id -> Episode(index+1,id) } }
                    val history = if (intent.kind in setOf(PlayIntentKind.RESUME,PlayIntentKind.RECOMMENDATION)) resumeEntry(context,intent.seriesId) else null
                    ensureCurrent(revision, context)
                    val episode = intent.videoId?.let { vid -> episodes.firstOrNull { it.videoId == vid } }
                        ?: episodes.firstOrNull { it.index == (intent.episodeIndex ?: history?.episode ?: 1) } ?: episodes.firstOrNull()
                        ?: throw AppException(AppFailure(FailureKind.INVALID_DATA,"剧集没有可播放内容"))
                    if (episode.locked && !episode.lockedInferred) throw AppException(AppFailure(FailureKind.LOCKED,"当前剧集暂不可播放"))
                    SwitchTiming.mark("episode ${episode.index}")
                    val start = intent.startPositionMs ?: if (intent.kind == PlayIntentKind.FROM_START || history?.completed == true) 0 else history?.positionMs ?: 0
                    mutableState.update { it.copy(drama = detail.drama, episode = episode, episodes = episodes, engagement = cachedCounts?.takeIf { data -> data.videoId == episode.videoId }) }
                    updateLibraryFlags(library.state.value)
                    loadEngagement(revision,context)
                    val request = request(context,detail.drama,episode,MediaPurpose.PLAYBACK)
                    // History may resolve to a different episode than the immediate preview.
                    if (feedSwitch) {
                        val ready = readyForSwitch(request)
                        if (ready != skipCover) mutableState.update { it.copy(showCover = !ready) }
                        SwitchTiming.mark("feed cover=${!ready}")
                    }
                    if (!preservePause && previousFeed?.first == request) {
                        previousExpiry?.cancel()
                        lease = previousFeed?.second
                        previousFeed = null
                    } else {
                        lease = prefetch.claim(request)
                        SwitchTiming.mark("claim ${lease != null}")
                    }
                    ensureCurrent(revision, context)
                    // A timed-out range request must stay alive until prepare joins its producer.
                    if (lease != null || !prefetch.hasPendingRange(request)) {
                        if (recommendation && !preservePause && intent.kind == PlayIntentKind.EPISODE)
                            prefetch.clearEpisode() else prefetch.clear()
                        if (recommendation && !preservePause && lease != null) {
                            feedWarmupRevision = revision
                            maybePrefetch()
                        }
                    }
                    if (lease == null) lease = media.prepare(request)
                    ensureCurrent(revision, context)
                    if (feedWarmupRevision != revision) prefetch.clear()
                    // Keep healthy primary client/Surface: controller owns replacement fencing. Old source lease remains
                    // valid until accepted replacement presentation or a completed stop, on this same controller.
                    val previous = feedRequest
                    discardFeedHistory()
                    if (visible && foreground && settings.preferences.value.playback.prefetch != PrefetchMode.DISABLED) {
                        feedRequest = request
                        if (oldState.playback.firstFrameReady && oldState.failure == null && previous != request)
                            retiringFeedRequest = previous
                    }
                    currentLease?.let { retiredLeases += it }
                    currentLease = lease; lease = null
                    val identity = PlaybackIdentity(context.accountRevision,revision)
                    playbackIdentity = identity
                    reversingEpisodes = intent.kind == PlayIntentKind.EPISODE &&
                        progressDrama?.seriesId == detail.drama.seriesId && episode.index < (oldState.episode?.index ?: 0)
                    progressDrama = detail.drama
                    progressEpisode = episode
                    relatedRecommendations = detail.related
                    val prepared = currentLease!!.media
                    SwitchTiming.mark("media ${prepared.diagnostics.readingMode}")
                    mutableState.update { it.copy(drama = detail.drama, episodes = episodes, episode = episode, qualities = prepared.availableQualities, quality = prepared.quality, playback = PlaybackSnapshot(identity)) }
                    updateLibraryFlags(library.state.value)
                    controller.setDecodeMode(state.value.preferences.decodeMode)
                    controller.setSpeed(state.value.preferences.speed)
                    controller.play(identity,prepared,start.coerceAtLeast(0),wantsPlay && visible)
                    lastDanmakuWindow = -1; stableSince = 0; watch.reset()
                    loadSeasons(revision,context,detail.drama.seriesId)
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Throwable) {
                if (owns(revision,context)) {
                    controller.pause()
                    val failure = safeFailure(error)
                    // A failed automatic episode must stop the sequence at the failed
                    // source. Continuing through consecutive source/model failures can
                    // trigger an upstream risk-control loop and hides the first useful
                    // diagnostic from the user.
                    mutableState.update { it.copy(preparing = false, failure = failure, controlsVisible = true) }
                }
            }
            finally {
                lease?.close()
            }
        }
        if (pending != null) openJob?.invokeOnCompletion { pending.result.cancel() }
    }
    private fun request(context: RequestContext, drama: Drama, episode: Episode, purpose: MediaPurpose): MediaRequest {
        val prefs = settings.preferences.value.playback
        return MediaRequest(context,episode.playbackSeriesId ?: drama.seriesId,episode.videoId,episode.contentType ?: if (drama.contentType == "1003") "1001" else drama.contentType,prefs.quality,
            if (prefs.decodeMode == DecodeMode.SOFTWARE) CodecMode.SOFTWARE else CodecMode.DEFAULT,
            if (purpose == MediaPurpose.PREFETCH) {
                if (prefs.prefetch == PrefetchMode.FULL) ReadingMode.SEQUENTIAL else ReadingMode.RANGE
            } else ReadingMode.AUTO,true,purpose)
    }
    private fun owns(revision: Long, context: RequestContext) = !closed && generation == revision && account.state.value.context == context
    private fun ensureCurrent(revision: Long, context: RequestContext) { if (!owns(revision,context)) throw CancellationException("Retired playback session") }
    private fun updateLibraryFlags(libraryState: LibraryState) {
        mutableState.update { s ->
            if (s.context != libraryState.context) s else {
                val entry = libraryState.entries.firstOrNull { it.drama.seriesId == s.drama?.seriesId }
                s.copy(favorite = (entry?.favoriteAtMs ?: 0) > 0,liked = entry?.likedVideos?.any { it.videoId == s.episode?.videoId } == true)
            }
        }
    }
    private data class CountKey(val context: RequestContext, val series: String, val video: String)
    private val recentCounts = linkedMapOf<CountKey, Pair<Long, Deferred<Engagement?>>>()
    private fun counts(context: RequestContext, series: String, video: String): Deferred<Engagement?> {
        val key = CountKey(context, series, video)
        val now = monotonic()
        recentCounts[key]?.let { (at, task) ->
            if (!task.isCancelled && now - at in 0L until 30_000) return task
        }
        if (recentCounts.size >= 3) recentCounts.remove(recentCounts.keys.first())
        val task = viewModelScope.async {
            try { engagement.engagement(context,series,video) }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { null }
        }
        recentCounts[key] = now to task
        task.invokeOnCompletion {
            viewModelScope.launch {
                if (recentCounts[key]?.second === task && (task.isCancelled || task.await() == null))
                    recentCounts.remove(key)
            }
        }
        return task
    }
    private fun loadEngagement(revision: Long, context: RequestContext) = viewModelScope.launch {
        val s = state.value; val drama = s.drama ?: return@launch; val episode = s.episode ?: return@launch
        val data = counts(context,drama.seriesId,episode.videoId).await() ?: return@launch
        if (owns(revision,context) && data.seriesId == drama.seriesId && data.videoId == episode.videoId)
            mutableState.update { it.copy(engagement = data) }
    }
    private fun loadSeasons(revision: Long, context: RequestContext, id: String) = viewModelScope.launch {
        try { val result = series.seasons(context,id); if (owns(revision,context)) mutableState.update { it.copy(seasons = result) } }
        catch (cancel: CancellationException) { throw cancel } catch (error: Exception) { if (owns(revision,context)) mutableState.update { it.copy(notice = safeFailure(error)) } }
    }
    private fun onEnded(source: PlaybackSourceIdentity) {
        flushWatch()
        pendingCompletion = PendingCompletion(source,state.value.context,generation)
        resumePendingContinuation()
    }
    private fun ownsCompletion(completion: PendingCompletion): Boolean =
        pendingCompletion === completion && owns(completion.generation,completion.context) &&
            // PlaybackEvent.Ended is emitted immediately after the controller
            // publishes its terminal snapshot. The state collector and event
            // collector run independently, so the event can arrive while the
            // snapshot still reports PLAYING. The event source and generation
            // already fence stale completions.
            state.value.playback.source == completion.source

    /** EOF while hidden is deferred, including a read already in flight when the app leaves. */
    private fun cancelPendingContinuation(clear: Boolean) {
        ++continuationRevision
        if (clear) pendingCompletion = null
        continuationJob?.cancel()
    }
    private fun resumePendingContinuation() {
        val completion = pendingCompletion ?: return
        // A canceled non-cooperative request still owns this lane until its finally block runs.
        if (continuationJob != null || !foreground || !visible || !ownsCompletion(completion)) return
        val s = state.value
        val seriesId = s.drama?.seriesId ?: return
        val revision = ++continuationRevision
        val related = relatedRecommendations
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                val next = PlayerPolicies.adjacent(s.episodes,s.episode?.index ?: 0,1)
                if (next != null) { pendingCompletion = null; playEpisode(next, automatic = true); return@launch }
                if ((s.episode?.index ?: 0) < maxOf(s.drama?.episodeCount ?: 0,s.episodes.maxOfOrNull { it.index } ?: 0)) {
                    pendingCompletion = null
                    mutableState.update { it.copy(failure = AppFailure(FailureKind.LOCKED,"下一集不可播放，或当前集列表不完整"),controlsVisible = true) }
                    return@launch
                }
                val continuation = series.continuation(s.context,seriesId)
                currentCoroutineContext().ensureActive()
                if (!ownsCompletion(completion) || revision != continuationRevision || !foreground || !visible) return@launch
                if (!continuation.complete && continuation.source == SeasonContinuationSource.PRIMARY_SELECTOR) throw AppException(AppFailure(FailureKind.INVALID_DATA,"系列剧集列表尚未确认，连续播放已暂停",stage = "continuation"))
                // No further asynchronous work: this completed source is consumed once.
                pendingCompletion = null
                val nextSeason = continuation.next
                if (nextSeason?.playable == true && !nextSeason.drama.upcoming) { open(PlayIntent(nextSeason.drama.seriesId,nextSeason.drama.contentType,PlayIntentKind.FROM_START,drama = nextSeason.drama)); return@launch }
                if (s.recommendation && nextSeason == null && continuation.allowRecommendationAdvance && candidate != null) {
                    effectChannel.trySend(PlayerEffect.AdvanceRecommendation(s.selectionRevision,completion.source)); return@launch
                }
                mutableState.update { it.copy(nextSeasonHint = nextSeason,controlsVisible = true) }
                val manualOnly = nextSeason == null && continuation.source != SeasonContinuationSource.PRIMARY_SELECTOR
                beginEndSequence(completion.source,s.context,completion.generation,related,nextSeason,manualOnly)
            } catch (cancel: CancellationException) { throw cancel } catch (error: Exception) {
                if (ownsCompletion(completion) && revision == continuationRevision && foreground && visible) {
                    pendingCompletion = null
                    mutableState.update { it.copy(notice = safeFailure(error),controlsVisible = true) }
                    beginEndSequence(completion.source,s.context,completion.generation,related,null,manualOnly = true)
                }
            } finally {
                if (continuationJob === coroutineContext[Job]) {
                    continuationJob = null
                    resumePendingContinuation()
                }
            }
        }
        continuationJob = job
        job.start()
    }

    private fun beginEndSequence(source: PlaybackSourceIdentity, context: RequestContext, revision: Long,
                                 related: List<Drama>, nextSeason: SeriesSeason?, manualOnly: Boolean) {
        if (!owns(revision,context) || !foreground || !visible || state.value.playback.source != source) return
        resetEndSequence()
        endSequence = EndSequence(source,context,revision,related,nextSeason,manualOnly,
            reservationHandled = manualOnly,followHandled = manualOnly)
        presentEndState()
    }
    private fun ownsEndSequence(sequence: EndSequence): Boolean = endSequence === sequence &&
        owns(sequence.generation,sequence.context) && foreground && visible &&
        state.value.playback.source == sequence.source && state.value.playback.phase == PlaybackPhase.ENDED
    private fun presentEndState() {
        val sequence = endSequence
        if (sequence != null) {
            if (!ownsEndSequence(sequence) || state.value.endPrompt != null || state.value.panel != PlayerPanel.NONE ||
                !playbackWindowFocused) return
            val authenticated = account.state.value.loggedIn && account.state.value.context == sequence.context
            if (!sequence.reservationHandled) {
                val next = sequence.nextSeason
                if (next?.drama?.upcoming == true && !next.drama.reservationId.isNullOrBlank() && !next.drama.reserved && authenticated) {
                    sequence.prompted = true
                    hideJob?.cancel()
                    mutableState.update { it.copy(endPrompt = PlayerEndPrompt(sequence.source,PlayerEndPromptKind.RESERVATION,next.drama,next.label),controlsVisible = true) }
                    return
                }
                if (next?.drama?.upcoming == true) {
                    val label = endSeasonLabel(next.drama,next.label)
                    endNotice(sequence,when {
                        next.drama.reservationId.isNullOrBlank() -> "本季已播放完，下一季待上线，尚未开放预约"
                        next.drama.reserved -> "您已预约${label}，敬请期待"
                        !authenticated -> "本季已播放完，${label}待上线。登录后可在“选集 → 系列剧”预约"
                        else -> null
                    })
                } else if (next != null && !next.playable) endNotice(sequence,"下一季暂不可播放")
                sequence.reservationHandled = true
            }
            if (!sequence.followHandled) {
                val drama = state.value.drama
                val locallyFollowed = library.state.value.takeIf { it.context == sequence.context }?.entries?.any {
                    it.drama.seriesId == drama?.seriesId && (it.drama.followed || it.drama.followingUpdate)
                } == true
                if (!state.value.recommendation && authenticated && drama != null && endFollowEligible(drama) && !locallyFollowed) {
                    sequence.prompted = true
                    hideJob?.cancel()
                    mutableState.update { it.copy(endPrompt = PlayerEndPrompt(sequence.source,PlayerEndPromptKind.FOLLOW,drama),controlsVisible = true) }
                    return
                }
                sequence.followHandled = true
            }
            endSequence = null
            val offered = offerEndRecommendations(sequence.source,sequence.context,sequence.generation,sequence.related,sequence.manualOnly)
            if (!offered && !sequence.prompted && sequence.nextSeason == null && !sequence.manualOnly)
                endNotice(sequence,"本剧已播放完，暂无可播放的下一季")
        } else presentEndRecommendations()
    }
    fun confirmEndPrompt(source: PlaybackSourceIdentity, kind: PlayerEndPromptKind) {
        val sequence = endSequence ?: return
        val prompt = state.value.endPrompt ?: return
        if (!ownsEndSequence(sequence) || prompt.source != source || prompt.kind != kind || prompt.busy || endPromptJob != null) return
        val attempt = ++endPromptRevision
        mutableState.update { it.copy(endPrompt = prompt.copy(busy = true,failure = null)) }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                when (kind) {
                    PlayerEndPromptKind.FOLLOW -> {
                        val result = library.setFollow(sequence.context,prompt.drama,true)
                        currentCoroutineContext().ensureActive()
                        if (!ownsEndSequence(sequence) || attempt != endPromptRevision) return@launch
                        if (!result.followed) throw AppException(AppFailure(FailureKind.BUSINESS,"追更未确认成功，请重试",retryable = true))
                        mutableState.update { it.copy(drama = it.drama?.copy(followed = true,followingUpdate = true)) }
                        endNotice(sequence,"已加入追更")
                    }
                    PlayerEndPromptKind.RESERVATION -> {
                        val result = library.setReservation(sequence.context,prompt.drama,true)
                        currentCoroutineContext().ensureActive()
                        if (!ownsEndSequence(sequence) || attempt != endPromptRevision) return@launch
                        if (!result.reserved) throw AppException(AppFailure(FailureKind.BUSINESS,"预约未确认成功，请重试",retryable = true))
                        mutableState.update { it.copy(nextSeasonHint = it.nextSeasonHint?.let { next -> next.copy(drama = next.drama.copy(reserved = true)) }) }
                        endNotice(sequence,"已预约"+endSeasonLabel(prompt.drama,prompt.seasonLabel))
                    }
                }
                finishEndPrompt(sequence,kind)
            } catch (cancel: CancellationException) { throw cancel } catch (error: Exception) {
                if (ownsEndSequence(sequence) && attempt == endPromptRevision) mutableState.update {
                    it.copy(endPrompt = it.endPrompt?.takeIf { current -> current.source == source && current.kind == kind }?.copy(busy = false,failure = safeFailure(error)))
                }
            } finally { if (endPromptJob === coroutineContext[Job]) endPromptJob = null }
        }
        endPromptJob = job
        job.start()
    }
    fun dismissEndPrompt(source: PlaybackSourceIdentity, kind: PlayerEndPromptKind) {
        val sequence = endSequence ?: return
        val prompt = state.value.endPrompt ?: return
        if (!ownsEndSequence(sequence) || prompt.source != source || prompt.kind != kind) return
        ++endPromptRevision; endPromptJob?.cancel(); endPromptJob = null
        finishEndPrompt(sequence,kind)
    }
    private fun finishEndPrompt(sequence: EndSequence, kind: PlayerEndPromptKind) {
        when (kind) {
            PlayerEndPromptKind.RESERVATION -> sequence.reservationHandled = true
            PlayerEndPromptKind.FOLLOW -> sequence.followHandled = true
        }
        mutableState.update { it.copy(endPrompt = null) }
        presentEndState()
    }
    private fun resetEndSequence() {
        ++endPromptRevision; endPromptJob?.cancel(); endPromptJob = null; endSequence = null
        mutableState.update { it.copy(endPrompt = null) }
    }
    private fun endSeasonLabel(drama: Drama,label: String): String = label.takeIf { it.isNotBlank() }
        ?: drama.seasonIndex?.takeIf { it > 0 }?.let { "第${it}季" } ?: "下一季"
    /** Existing operation feedback has the same short lifetime as the original TV toast. */
    private fun endNotice(sequence: EndSequence,message: String?) {
        if (message == null || !owns(sequence.generation,sequence.context)) return
        val notice = AppFailure(FailureKind.BUSINESS,message)
        mutableState.update { it.copy(notice = notice) }
        viewModelScope.launch { delay(3_200); if (state.value.notice === notice) mutableState.update { it.copy(notice = null) } }
    }

    private fun offerEndRecommendations(source: PlaybackSourceIdentity, context: RequestContext, revision: Long, rows: List<Drama>, manualOnly: Boolean): Boolean {
        val current = state.value
        if (!owns(revision,context) || current.recommendation || current.playback.source != source ||
            current.playback.phase != PlaybackPhase.ENDED || !foreground || !visible) return false
        val items = endRecommendationItems(rows,current.drama?.seriesId.orEmpty())
        if (items.isEmpty()) return false
        resetEndRecommendations()
        endRecommendationOffer = EndRecommendationOffer(source,context,revision,items,manualOnly)
        presentEndRecommendations()
        return true
    }
    private fun presentEndRecommendations() {
        val offer = endRecommendationOffer ?: return
        if (!owns(offer.generation,offer.context) || !foreground || !visible || !feedFocused || !playbackWindowFocused ||
            state.value.panel != PlayerPanel.NONE || state.value.endPrompt != null || state.value.playback.source != offer.source ||
            state.value.playback.phase != PlaybackPhase.ENDED) return
        hideJob?.cancel()
        mutableState.update { it.copy(panel = PlayerPanel.END_RECOMMENDATIONS,endRecommendations = offer.items,controlsVisible = true) }
    }
    /** Only the media feed target reports this; focused toolbar descendants are not the feed. */
    fun feedFocus(focused: Boolean) {
        if (feedFocused && !focused) pendingCardCinema = false
        feedFocused = focused
        if (focused) presentEndState()
    }
    /** Dialogs can leave the covered feed semantically focused; use its window as well. */
    fun playbackWindowFocus(focused: Boolean) {
        playbackWindowFocused = focused
        if (!focused && state.value.panel != PlayerPanel.END_RECOMMENDATIONS) cancelEndRecommendationCountdown()
        if (focused) presentEndState()
    }
    private fun ownsEndRecommendations(offer: EndRecommendationOffer): Boolean =
        endRecommendationOffer === offer && owns(offer.generation,offer.context) && foreground && visible &&
            state.value.panel == PlayerPanel.END_RECOMMENDATIONS && state.value.playback.source == offer.source &&
            state.value.playback.phase == PlaybackPhase.ENDED

    /** The view reports its accepted source after the opening transition and first cover settle. */
    fun endRecommendationsReady(source: PlaybackSourceIdentity) {
        val offer = endRecommendationOffer ?: return
        if (offer.source != source || offer.started || offer.canceled || offer.manualOnly) return
        if (!ownsEndRecommendations(offer) || !endRecommendationFirstFocused) { cancelEndRecommendationCountdown(source); return }
        offer.started = true
        val deadline = monotonic() + 30_000
        endRecommendationJob = viewModelScope.launch {
            while (isActive && !offer.canceled && ownsEndRecommendations(offer)) {
                if (!endRecommendationFirstFocused) { cancelEndRecommendationCountdown(source); return@launch }
                val remaining = (deadline-monotonic()).coerceAtLeast(0)
                if (remaining == 0L) { chooseEndRecommendation(offer.items.first()); return@launch }
                mutableState.update { it.copy(endRecommendationCountdownSeconds = ((remaining+999)/1_000).toInt()) }
                delay(minOf(1_000,remaining))
            }
        }
    }
    fun endRecommendationFocusChanged(source: PlaybackSourceIdentity, firstCardFocused: Boolean) {
        val offer = endRecommendationOffer ?: return
        if (offer.source != source) return
        if (!firstCardFocused && (endRecommendationFirstFocused || offer.started)) cancelEndRecommendationCountdown(source)
        endRecommendationFirstFocused = firstCardFocused
    }
    /** A canceled offer remains manually selectable, but never starts another countdown. */
    fun cancelEndRecommendationCountdown(source: PlaybackSourceIdentity? = state.value.playback.source) {
        val offer = endRecommendationOffer ?: return
        if (offer.source != source) return
        offer.canceled = true
        endRecommendationJob?.cancel(); endRecommendationJob = null
        mutableState.update { it.copy(endRecommendationCountdownSeconds = null) }
    }
    fun chooseEndRecommendation(drama: Drama) {
        val offer = endRecommendationOffer ?: return
        if (!ownsEndRecommendations(offer)) return
        val item = offer.items.firstOrNull { it.seriesId == drama.seriesId && it.contentType == drama.contentType } ?: return
        resetEndRecommendations()
        navigator.play(PlayIntent(item.seriesId,item.contentType,drama = item))
    }
    private fun resetEndRecommendations() {
        endRecommendationJob?.cancel(); endRecommendationJob = null
        endRecommendationOffer = null; endRecommendationFirstFocused = false
        mutableState.update { it.copy(endRecommendations = emptyList(),endRecommendationCountdownSeconds = null,
            panel = if (it.panel == PlayerPanel.END_RECOMMENDATIONS) PlayerPanel.NONE else it.panel) }
    }
    fun playEpisode(episode: Episode, automatic: Boolean = false) {
        val s = state.value; val drama = s.drama ?: return
        start(PlayIntent(drama.seriesId,drama.contentType,PlayIntentKind.EPISODE,episode.index,episode.videoId,0,drama),s.recommendation,s.selectionRevision,automatic)
    }
    fun stepEpisode(delta: Int) {
        val s = state.value
        // Until the new directory arrives the displayed episode can belong to the old selection.
        val current = if (playbackIdentity?.sessionRevision != generation) {
            val intent = lastIntent ?: return
            if (intent.kind != PlayIntentKind.EPISODE || intent.seriesId != s.drama?.seriesId) return
            s.episodes.firstOrNull { it.index == intent.episodeIndex && it.videoId == intent.videoId }
        } else s.episode
        PlayerPolicies.adjacent(s.episodes,current?.index ?: return,delta)?.let(::playEpisode)
    }
    fun retry() {
        val intent = lastIntent ?: return
        val playback = state.value.playback
        val resume = playback.identity?.sessionRevision == generation && playback.firstFrameReady
        val current = state.value.episode
        val retryIntent = if (resume && current != null) intent.copy(
            videoId = current.videoId, episodeIndex = current.index, startPositionMs = playback.positionMs
        ) else intent
        start(retryIntent, preservePause = true)
    }
    fun togglePause() {
        val playing = if (state.value.preparing) wantsPlay else state.value.playback.phase in setOf(PlaybackPhase.PLAYING,PlaybackPhase.BUFFERING)
        wantsPlay = !playing
        applyPlaybackIntent()
        revealControls()
    }
    private fun applyPlaybackIntent() {
        // A preparing request still leaves the retired frame attached. Never resume that source.
        if (!wantsPlay || !visible) controller.pause()
        else if (foreground && !state.value.preparing) controller.resume()
    }
    fun seek(delta: Long, reveal: Boolean = true) {
        val s = state.value
        if (s.preparing) return
        controller.seekTo(PlayerPolicies.seek(s.playback.positionMs,delta,s.playback.durationMs))
        watch.reset()
        lastDanmakuWindow = -1
        mutableState.update { it.copy(danmaku = emptyList()) }
        if (reveal) revealControls()
    }
    fun seekTo(position: Long) { if (state.value.preparing) return; controller.seekTo(position.coerceIn(0,state.value.playback.durationMs.coerceAtLeast(0))); watch.reset(); lastDanmakuWindow = -1; revealControls() }
    fun setQuality(quality: String?) = viewModelScope.launch { try { settings.update(PreferenceChange.Quality(quality)); closePanel(); retry() } catch (error: Exception) { if (error is CancellationException) throw error; notice(error) } }
    fun setSpeed(speed: Double) = viewModelScope.launch { try { settings.update(PreferenceChange.Speed(speed)); closePanel(); revealControls() } catch (error: Exception) { if (error is CancellationException) throw error; notice(error) } }
    fun toggleDanmaku() = viewModelScope.launch { try { settings.update(PreferenceChange.DanmakuEnabled(!state.value.preferences.danmaku.enabled)) } catch (error: Exception) { if (error is CancellationException) throw error; notice(error) } }
    fun setFullscreen(enabled: Boolean) { pendingCardCinema = false; mutableState.update { it.copy(fullscreen = enabled) }; revealControls() }
    fun setVisible(value: Boolean) {
        if (!value) discardFeedHistory()
        if (visible == value) return
        visible = value; controller.setVideoVisible(value)
        if (!value) renewal?.cancel()
        if (!value) pendingCardCinema = false
        if (!value) { cancelPendingContinuation(clear = false); resetEndSequence(); resetEndRecommendations(); prefetch.clear(); danmakuJob?.cancel(); lastDanmakuWindow = -1; watch.reset(); controller.pause(); cancelPhoneEditor(); viewModelScope.launch { flushProgress(); flushWatch() } }
        else { applyPlaybackIntent(); resumePendingContinuation() }
    }
    fun setForeground(value: Boolean) {
        if (foreground == value) return
        foreground = value
        if (!value) renewal?.cancel()
        if (!value) pendingCardCinema = false
        if (!value) discardFeedHistory()
        if (!value) { cancelPendingContinuation(clear = false); resetEndSequence(); resetEndRecommendations(); cancelPhoneEditor(); prefetch.clear(); danmakuJob?.cancel(); lastDanmakuWindow = -1; watch.reset(); viewModelScope.launch { flushProgress(); flushWatch() } }
        controller.setForeground(value)
        if (value) { applyPlaybackIntent(); resumePendingContinuation() }
    }
    fun requestFeedFocus() { mutableState.update { it.copy(feedFocusRevision = it.feedFocusRevision+1) } }
    fun revealControls(focusToolbar: Boolean = false) {
        mutableState.update { it.copy(controlsVisible = true,toolbarFocusRevision = it.toolbarFocusRevision + if (focusToolbar) 1 else 0) }
        hideJob?.cancel()
        hideJob = viewModelScope.launch { delay(4_000); if (isPlaybackEligible() && state.value.panel == PlayerPanel.NONE && playbackFocused) {
            mutableState.update { it.copy(controlsVisible = false,feedFocusRevision = it.feedFocusRevision+1,fullscreen = it.fullscreen || (it.recommendation && settings.preferences.value.recommendationAutoCinema)) }
        } }
    }
    private var playbackFocused = false
    fun playbackFocus(value: Boolean) { if (playbackFocused == value) return; playbackFocused = value; if (value) revealControls() else hideJob?.cancel() }
    fun toolbarFocus(value: Boolean) { if (value) revealControls() }
    fun showPanel(panel: PlayerPanel) { pendingCardCinema = false; if (state.value.panel == PlayerPanel.END_RECOMMENDATIONS && panel != PlayerPanel.END_RECOMMENDATIONS) resetEndRecommendations(); hideJob?.cancel(); if (state.value.panel == PlayerPanel.COMMENTS && panel != PlayerPanel.COMMENTS) cancelDiscussion(); mutableState.update { it.copy(panel = panel,controlsVisible = true,notice = null) }; if (panel == PlayerPanel.COMMENTS) loadComments(); if (panel == PlayerPanel.DIAGNOSTICS) controller.requestDiagnostics() }
    fun closePanel() { if (state.value.panel == PlayerPanel.END_RECOMMENDATIONS) resetEndRecommendations(); cancelPhoneEditor(); cancelDiscussion(); mutableState.update { it.copy(panel = PlayerPanel.NONE,replyingTo = null,discussionFailure = null,commentsFailure = null,toolbarFocusRevision = it.toolbarFocusRevision+1) }; revealControls(); presentEndState() }
    fun back(): Boolean {
        pendingCardCinema = false
        state.value.endPrompt?.let { dismissEndPrompt(it.source,it.kind); return true }
        if (state.value.phoneEditor != null) { cancelPhoneEditor(); return true }
        if (state.value.panel != PlayerPanel.NONE) { closePanel(); return true }
        if (state.value.fullscreen) { setFullscreen(false); return true }
        if (state.value.controlsVisible) {
            hideJob?.cancel()
            val autoCinema = isPlaybackEligible() && state.value.recommendation && settings.preferences.value.recommendationAutoCinema
            mutableState.update { it.copy(controlsVisible = false,feedFocusRevision = it.feedFocusRevision+1,fullscreen = autoCinema) }
            return true
        }
        return false
    }
    /** Called only while the media surface owns focus. Editors/modals have separate focus scopes. */
    fun handleKey(keyCode: Int, repeatCount: Int): Boolean {
        if (state.value.panel != PlayerPanel.NONE) return false
        val seek = keyCode in setOf(KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent.KEYCODE_DPAD_RIGHT,KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,KeyEvent.KEYCODE_MEDIA_REWIND)
        if (repeatCount > 0 && !seek) return true
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_NUMPAD_ENTER,KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { togglePause(); true }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { wantsPlay = true; applyPlaybackIntent(); revealControls(); true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { wantsPlay = false; applyPlaybackIntent(); revealControls(); true }
            KeyEvent.KEYCODE_MENU,KeyEvent.KEYCODE_TV_CONTENTS_MENU,KeyEvent.KEYCODE_TV_MEDIA_CONTEXT_MENU -> { revealControls(true); true }
            KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent.KEYCODE_MEDIA_REWIND -> { seek(-10_000,reveal = keyCode == KeyEvent.KEYCODE_MEDIA_REWIND); true }
            KeyEvent.KEYCODE_DPAD_RIGHT,KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { seek(10_000,reveal = keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD); true }
            KeyEvent.KEYCODE_DPAD_UP -> if (!state.value.recommendation || state.value.fullscreen) { stepEpisode(-1); true } else false
            KeyEvent.KEYCODE_DPAD_DOWN -> if (!state.value.recommendation || state.value.fullscreen) { stepEpisode(1); true } else false
            else -> false
        }
    }

    private fun isPlaybackEligible() = foreground && visible && state.value.playback.phase == PlaybackPhase.PLAYING && state.value.playback.firstFrameReady && !state.value.preparing
    private fun maybePrefetch() {
        if (focusedEpisodeJob != null) return
        val s = state.value
        val warming = s.preparing && feedWarmupRevision == generation && foreground && visible && wantsPlay
        if (closed || (!warming && !isPlaybackEligible())) return
        val drama = s.drama ?: return
        if (s.preferences.prefetch == PrefetchMode.DISABLED || s.context != account.state.value.context) return
        // Feed selection can advance before the current player. Keep its pending handoff intact.
        if (s.recommendation && candidateContextRevision != s.selectionRevision && candidate != null) return
        candidateTarget?.takeIf { s.recommendation && it.first.seriesId != drama.seriesId }?.let { (next,target) ->
            val feed = request(s.context,next,target,MediaPurpose.PREFETCH).copy(readingMode = ReadingMode.RANGE)
            val playback = feed.copy(purpose = MediaPurpose.PLAYBACK, readingMode = ReadingMode.AUTO)
            if (previousFeed?.first != playback && retiringFeedRequest != playback && feedRequest != playback)
                prefetch.offer(feed,PrefetchLane.Priority.RECOMMENDATION)
        }
        if (warming) return
        val episode = s.episode ?: return
        if (s.playback.durationMs <= 0 || s.playback.positionMs < 0 || s.playback.positionMs >= s.playback.durationMs) return
        val backward = reversingEpisodes && s.playback.durationMs - s.playback.positionMs > 15_000
        val next = PlayerPolicies.adjacent(s.episodes,episode.index,1)
        if (next != null) renewBeforeEnd(s, drama)
        val previous = PlayerPolicies.adjacent(s.episodes,episode.index,-1)
        val target = if (backward) previous ?: next else next ?: previous
        val other = if (target == next) previous else next
        fun warm(item: Episode?): MediaRequest? {
            if (item == null || item.locked) return null
            val key = request(s.context,drama,item,MediaPurpose.PLAYBACK)
            if (key == previousFeed?.first || key == retiringFeedRequest) return null
            return key.copy(purpose = MediaPurpose.PREFETCH, readingMode = ReadingMode.RANGE)
        }
        prefetch.warmEpisodes(warm(target), warm(other),
            !s.recommendation || s.fullscreen || s.playback.durationMs - s.playback.positionMs <= 15_000)
        prefetch.publishReady()
        val direct = s.playback.diagnostics.outputPath == OutputPath.SURFACE_DIRECT
        if (s.preferences.prefetch == PrefetchMode.FULL && target != null && !target.locked &&
            monotonic() - stableSince >= PlayerPolicies.prefetchThreshold(s.preferences.prefetch,direct))
            prefetch.offer(request(s.context,drama,target,MediaPurpose.PREFETCH),PrefetchLane.Priority.EPISODE)
    }
    private val writes = linkedMapOf<Pair<RequestContext,String>, PlaybackProgress>()
    private var writer: Job? = null
    private suspend fun resumeEntry(context: RequestContext, id: String): LibraryEntry? {
        writes[context to id]?.let {
            return LibraryEntry(it.drama, it.episode, it.videoId, it.positionMs, it.durationMs,
                completed = it.completed, lastPlayedAtMs = it.playedAtMs)
        }
        val current = library.state.value
        if (current.context == context && current.load == LoadState.Ready)
            return current.entries.firstOrNull { it.drama.seriesId == id && it.lastPlayedAtMs > 0 }
        return library.progress(context,id)
    }
    private suspend fun flushProgress() {
        queueProgress()
        writer?.join()
    }
    private fun queueProgress(snapshot: PlayerUiState = state.value, completed: Boolean = false) {
        val identity = snapshot.playback.identity ?: return
        val drama = progressDrama ?: return
        val episode = progressEpisode ?: return
        if (identity != playbackIdentity || savedOnExit == identity || !snapshot.playback.firstFrameReady ||
            identity.accountRevision != snapshot.context.accountRevision) return
        if (completed || identity.sessionRevision != generation) savedOnExit = identity
        lastSaveAt = monotonic()
        val key = snapshot.context to drama.seriesId
        writes.remove(key)
        writes[key] = PlaybackProgress(drama,episode.index,episode.videoId,snapshot.playback.positionMs,snapshot.playback.durationMs,completed || snapshot.playback.phase == PlaybackPhase.ENDED,wallClock())
        if (writer?.isActive == true) return
        writer = viewModelScope.launch {
            while (writes.isNotEmpty()) {
                val (owner, progress) = writes.entries.first()
                try {
                    library.saveProgress(owner.first, progress)
                    SwitchTiming.mark("saved")
                } catch (cancel: CancellationException) { throw cancel }
                catch (error: Exception) { if (owner.first == state.value.context) notice(error) }
                if (writes[owner] === progress) writes.remove(owner)
            }
        }
    }
    private fun collectWatch(snapshot: PlaybackSnapshot) {
        val s = state.value; val drama = s.drama ?: return
        watchSegments.addAll(watch.tick(snapshot.source.toString(),snapshot,drama,isPlaybackEligible(),monotonic(),wallClock()))
    }
    private fun flushWatch() {
        val revision = statRevision ?: return
        if (watchSegments.isEmpty()) return
        val segments = watchSegments.toList(); watchSegments.clear()
        pendingWatch += state.value.context to WatchBatch(UUID.randomUUID().toString(),revision,segments)
        while (pendingWatch.sumOf { pair -> pair.second.segments.sumOf { it.durationMs } } > 360_000) pendingWatch.removeAt(0)
    }
    private suspend fun drainWatch() {
        val item = pendingWatch.firstOrNull() ?: return
        try { library.recordWatch(item.first,item.second); pendingWatch.remove(item) }
        catch (cancel: CancellationException) { throw cancel } catch (error: Exception) {
            if ((error as? AppException)?.failure?.kind in setOf(FailureKind.SESSION_CHANGED,FailureKind.INVALID_INPUT)) pendingWatch.remove(item)
        }
    }
    fun toggleFavorite() = mutate { s, drama, _ -> library.setFavorite(s.context,drama,!s.favorite) }
    fun toggleLike() = mutate { s, drama, episode -> library.setVideoLike(s.context,drama,episode.videoId,episode.index,!s.liked) }
    private fun mutate(block: suspend (PlayerUiState,Drama,Episode)->Unit) = viewModelScope.launch {
        val s = state.value; val drama = s.drama ?: return@launch; val episode = s.episode ?: return@launch
        val revision = generation
        try { block(s,drama,episode) } catch (cancel: CancellationException) { throw cancel } catch (error: Exception) { if (owns(revision,s.context)) notice(error) }
    }
    fun clearNotice() { mutableState.update { it.copy(notice = null) } }
    private fun notice(error: Throwable) { mutableState.update { it.copy(notice = safeFailure(error)) } }
    private fun isEmptyDirectoryFailure(error: Throwable): Boolean {
        val failure = (error as? AppException)?.failure ?: return false
        if (failure.code == "DIRECTORY_EMPTY") return true
        return failure.code == "EMPTY_RESPONSE" && failure.httpStatus == 200 && failure.responseBytes == 0L
    }
    private fun safeFailure(error: Throwable): AppFailure = (error as? AppException)?.failure ?: AppFailure(FailureKind.BUSINESS,"操作失败，请重试",retryable = true)
    suspend fun beforeAccountChange() {
        renewal?.cancel()
        discardFeedHistory()
        ++generation; cancelPendingContinuation(clear = true); resetEndSequence(); resetEndRecommendations(); openJob?.cancelAndJoin(); cancelDiscussion(); danmakuJob?.cancel(); hideJob?.cancel(); clearLookups()
        cancelPhoneEditor(); prefetch.clearAndJoin()
        transition.withLock {
            flushProgress(); flushWatch(); drainWatch(); controller.stop()
            currentLease?.close(); retiredLeases.forEach { it.close() }; currentLease = null; retiredLeases.clear(); playbackIdentity = null
        }
        watch.reset(); candidate = null; candidateTarget = null
        directories.clear()
    }
    suspend fun closeAndFlush() {
        renewal?.cancel()
        discardFeedHistory()
        if (closed) return
        closed = true; ++generation; cancelPendingContinuation(clear = true); resetEndSequence(); resetEndRecommendations(); openJob?.cancelAndJoin(); cancelDiscussion(); danmakuJob?.cancel(); hideJob?.cancel(); prefetch.clear()
        clearLookups()
        directories.clear()
        transition.withLock { flushProgress(); flushWatch(); drainWatch(); controller.close(); currentLease?.close(); retiredLeases.forEach { it.close() }; retiredLeases.clear(); currentLease = null }
    }
    override fun onCleared() {
        discardFeedHistory()
        closed = true; ++generation; cancelPendingContinuation(clear = true); resetEndSequence(); resetEndRecommendations(); cancelDiscussion(); prefetch.clear(); effectChannel.close()
        val leases = retiredLeases.toList() + listOfNotNull(currentLease)
        currentLease = null; retiredLeases.clear()
        CoroutineScope(Dispatchers.Main.immediate).launch { try { controller.close() } finally { leases.forEach { it.close() } } }
        super.onCleared()
    }

    fun loadComments(more: Boolean = false) {
        if (commentsJob?.isActive == true || (more && state.value.discussionCursor == null)) return
        val s = state.value; val episode = s.episode ?: return; val drama = s.drama ?: return
        val revision = generation; val discussion = discussionRevision
        commentsJob = viewModelScope.launch {
            mutableState.update { it.copy(discussionLoading = true,commentsFailure = null,discussionCursor = if (more) it.discussionCursor else null) }
            try {
                val result = engagement.discussions(s.context,DiscussionQuery(episode.playbackSeriesId ?: drama.seriesId,episode.videoId,DiscussionKind.COMMENT),if (more) s.discussionCursor else null)
                if (ownsDiscussion(revision,s.context,discussion)) {
                    val existing = if (more) state.value.comments else emptyList()
                    val seen = existing.mapTo(mutableSetOf()) { it.id }
                    val added = result.page.items.filter { it.id.isNotBlank() && seen.add(it.id) }
                    commentsEmptyPages = if (added.isEmpty()) (if (more) commentsEmptyPages else 0)+1 else 0
                    val cursor = result.page.nextCursor?.takeUnless { next -> commentsEmptyPages >= 3 || more && next == s.discussionCursor }
                    mutableState.update { it.copy(comments = existing+added,discussionCursor = cursor,commentsTotal = result.total,discussionLoading = false) }
                }
            } catch (cancel: CancellationException) { throw cancel } catch (error: Exception) { if (ownsDiscussion(revision,s.context,discussion)) mutableState.update { it.copy(discussionLoading = false,commentsFailure = safeFailure(error)) } }
        }
    }
    private fun ownsDiscussion(revision: Long,context: RequestContext,discussion: Long) = owns(revision,context) && discussionRevision == discussion && state.value.panel == PlayerPanel.COMMENTS
    private fun cancelDiscussion() {
        ++discussionRevision; commentsJob?.cancel(); commentsJob = null
        replyJobs.values.forEach { it.cancel() }; replyJobs.clear()
        commentsEmptyPages = 0; replyEmptyPages.clear()
        mutableState.update { it.copy(discussionLoading = false,replyLoading = emptySet()) }
    }
    fun toggleReplies(parent: DiscussionItem) {
        if (parent.id in state.value.expandedReplies) {
            replyJobs.remove(parent.id)?.cancel()
            mutableState.update { it.copy(expandedReplies = it.expandedReplies-parent.id,replyLoading = it.replyLoading-parent.id) }
        } else {
            mutableState.update { it.copy(expandedReplies = it.expandedReplies+parent.id) }
            if (parent.id !in state.value.replyLoaded) loadReplies(parent)
        }
    }
    fun loadReplies(parent: DiscussionItem, more: Boolean = false) {
        val s = state.value; val episode = s.episode ?: return; val drama = s.drama ?: return
        if (s.panel != PlayerPanel.COMMENTS || parent.id !in s.expandedReplies || replyJobs[parent.id]?.isActive == true || (more && s.replyCursors[parent.id] == null)) return
        val revision = generation; val discussion = discussionRevision
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = engagement.discussions(s.context,DiscussionQuery(episode.playbackSeriesId ?: drama.seriesId,episode.videoId,DiscussionKind.REPLY,parent.id),if (more) s.replyCursors[parent.id] else null)
                if (ownsDiscussion(revision,s.context,discussion) && replyJobs[parent.id] === coroutineContext[Job] && parent.id in state.value.expandedReplies) {
                    val existing = if (more) state.value.replies[parent.id].orEmpty() else emptyList()
                    val seen = existing.mapTo(mutableSetOf()) { it.id }
                    val added = result.page.items.filter { it.id.isNotBlank() && seen.add(it.id) }
                    val emptyPages = if (added.isEmpty()) (if (more) replyEmptyPages[parent.id] ?: 0 else 0)+1 else 0
                    replyEmptyPages[parent.id] = emptyPages
                    val cursor = result.page.nextCursor?.takeUnless { next -> emptyPages >= 3 || more && next == s.replyCursors[parent.id] }
                    mutableState.update { it.copy(replies = it.replies + (parent.id to (existing+added)),replyCursors = it.replyCursors + (parent.id to cursor),replyLoaded = it.replyLoaded + parent.id) }
                }
            } catch (cancel: CancellationException) { throw cancel } catch (error: Exception) {
                if (ownsDiscussion(revision,s.context,discussion) && replyJobs[parent.id] === coroutineContext[Job]) mutableState.update { it.copy(replyFailures = it.replyFailures + (parent.id to safeFailure(error))) }
            } finally {
                if (replyJobs[parent.id] === coroutineContext[Job]) { replyJobs.remove(parent.id); mutableState.update { it.copy(replyLoading = it.replyLoading-parent.id) } }
            }
        }
        replyJobs[parent.id] = job
        mutableState.update { it.copy(replyLoading = it.replyLoading+parent.id,replyFailures = it.replyFailures-parent.id) }
        job.start()
    }
    fun replyTo(item: DiscussionItem?) { mutableState.update { it.copy(replyingTo = item,composer = "") } }
    fun editComposer(text: String) { mutableState.update { it.copy(composer = text) } }
    fun startPhoneEditor() {
        val s = state.value
        if (s.publicationBusy || s.panel !in setOf(PlayerPanel.COMMENTS,PlayerPanel.DANMAKU_COMPOSER)) return
        val revision = generation
        val editorRevision = ++phoneEditorRevision
        val purpose = if (s.panel == PlayerPanel.DANMAKU_COMPOSER) PhoneInputPurpose.DANMAKU else if (s.replyingTo != null) PhoneInputPurpose.REPLY else PhoneInputPurpose.COMMENT
        viewModelScope.launch {
            try { val editor = phoneInput.startEditor(purpose,s.composer); if (owns(revision,s.context) && phoneEditorRevision == editorRevision && s.panel == state.value.panel) mutableState.update { it.copy(phoneEditor = editor) } else phoneInput.cancelEditor(editor.id) }
            catch (cancel: CancellationException) { throw cancel } catch (error: Exception) { if (owns(revision,s.context) && phoneEditorRevision == editorRevision) notice(error) }
        }
    }
    fun cancelPhoneEditor() { ++phoneEditorRevision; val s = state.value; val editor = s.phoneEditor ?: return; val revision = generation; mutableState.update { it.copy(phoneEditor = null) }; viewModelScope.launch { try { phoneInput.cancelEditor(editor.id) } catch (cancel: CancellationException) { throw cancel } catch (error: Exception) { if (owns(revision,s.context)) notice(error) } } }
    fun publish() {
        val s = state.value
        if (s.publicationBusy) return
        if (s.context.isGuest) { navigator.open(Destination.Account); return }
        val drama = s.drama ?: return; val episode = s.episode ?: return
        val text = s.composer.trim()
        val kind = if (s.panel == PlayerPanel.DANMAKU_COMPOSER) DiscussionKind.DANMAKU else if (s.replyingTo != null) DiscussionKind.REPLY else DiscussionKind.COMMENT
        val limit = if (kind == DiscussionKind.DANMAKU) 100 else 500
        if (text.isBlank() || text.codePointCount(0,text.length) > limit) { mutableState.update { it.copy(discussionFailure = AppFailure(FailureKind.INVALID_INPUT,"请输入1至${limit}字")) }; return }
        val revision = generation
        mutableState.update { it.copy(publicationBusy = true,discussionFailure = null) }
        viewModelScope.launch {
            try {
                val published = engagement.publish(s.context,DiscussionPublication(episode.playbackSeriesId ?: drama.seriesId,episode.videoId,kind,text,s.replyingTo?.id,if (kind == DiscussionKind.DANMAKU) s.playback.positionMs.coerceIn(0,86_400_000) else null))
                if (owns(revision,s.context)) mutableState.update {
                    when (kind) {
                        DiscussionKind.COMMENT -> it.copy(composer = "",comments = listOf(published) + it.comments,commentsTotal = it.commentsTotal?.plus(1),publicationBusy = false)
                        DiscussionKind.REPLY -> it.copy(composer = "",replies = it.replies + (s.replyingTo!!.id to (it.replies[s.replyingTo.id].orEmpty()+published)),replyingTo = null,publicationBusy = false)
                        DiscussionKind.DANMAKU -> it.copy(composer = "",danmaku = (it.danmaku+published).sortedBy { row -> row.offsetMs },publicationBusy = false,panel = PlayerPanel.NONE)
                    }
                }
            } catch (cancel: CancellationException) { throw cancel } catch (error: Exception) { if (owns(revision,s.context)) mutableState.update { it.copy(publicationBusy = false,discussionFailure = safeFailure(error)) } }
        }
    }
    fun likeDiscussion(item: DiscussionItem) = viewModelScope.launch {
        val s = state.value; val revision = generation
        try {
            engagement.setDiscussionLike(s.context,item.id,!item.liked)
            if (owns(revision,s.context)) updateDiscussion(item.id) { it.copy(liked = !item.liked,likes = (it.likes + if (item.liked) -1 else 1).coerceAtLeast(0)) }
        } catch (cancel: CancellationException) { throw cancel } catch (error: Exception) { if (owns(revision,s.context)) notice(error) }
    }
    fun deleteDiscussion(item: DiscussionItem) = viewModelScope.launch {
        if (!item.own) return@launch
        val s = state.value; val revision = generation
        try {
            engagement.deleteDiscussion(s.context,item.id)
            if (owns(revision,s.context)) mutableState.update { it.copy(comments = it.comments.filterNot { row -> row.id == item.id },replies = it.replies.mapValues { (_, rows) -> rows.filterNot { row -> row.id == item.id } },danmaku = it.danmaku.filterNot { row -> row.id == item.id }) }
        } catch (cancel: CancellationException) { throw cancel } catch (error: Exception) { if (owns(revision,s.context)) notice(error) }
    }
    private fun updateDiscussion(id: String, change: (DiscussionItem)->DiscussionItem) { mutableState.update { s -> s.copy(comments = s.comments.map { if (it.id == id) change(it) else it },replies = s.replies.mapValues { (_,rows) -> rows.map { if (it.id == id) change(it) else it } },danmaku = s.danmaku.map { if (it.id == id) change(it) else it }) } }
    private fun requestDanmaku() {
        val s = state.value; val episode = s.episode ?: return; val drama = s.drama ?: return
        val window = s.playback.positionMs / 30_000
        if (window == lastDanmakuWindow || danmakuJob?.isActive == true) return
        lastDanmakuWindow = window
        val revision = generation
        danmakuJob = viewModelScope.launch {
            try {
                val result = engagement.discussions(s.context,DiscussionQuery(episode.playbackSeriesId ?: drama.seriesId,episode.videoId,DiscussionKind.DANMAKU,windowStartMs = window*30_000,windowEndMs = (window+1)*30_000,durationMs = s.playback.durationMs.takeIf { it > 0 }))
                if (owns(revision,s.context)) mutableState.update { it.copy(danmaku = (it.danmaku.filter { row -> (row.offsetMs ?: 0) >= (window-1)*30_000 } + result.page.items).distinctBy { row -> row.id }.sortedBy { row -> row.offsetMs }) }
            } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { if (owns(revision,s.context)) lastDanmakuWindow = -1 }
        }
    }
    fun diagnosticReport(): String {
        val s = state.value; val d = s.playback.diagnostics
        return buildString {
            appendLine("Hongguo TV playback diagnostics")
            appendLine("phase=${s.playback.phase}; episode=${s.episode?.index}; positionMs=${s.playback.positionMs}; durationMs=${s.playback.durationMs}")
            appendLine("quality=${s.quality}; requestedDecode=${d.requestedDecode}; actualDecode=${d.actualDecode}; decoder=${d.decoderName?.take(120)}; output=${d.outputPath}; vo=${d.videoOutput}")
            appendLine("presentationReady=${s.playback.firstFrameReady}; droppedFrames=${d.droppedFrames}")
            d.media?.let { appendLine("cacheHit=${it.cacheHit}; cachedBytes=${it.cachedBytes}; sourceBytes=${it.sourceBytes}; readingMode=${it.readingMode}; rangeFallback=${it.rangeFallback}; preparationMs=${it.preparationMs}") }
            // Only classifier-provided, URL-free messages can enter an exported diagnostic.
            (d.safeEvents + d.media?.safeEvents.orEmpty()).takeLast(30).filterNot { it.contains("://") || Regex("[0-9]{12,}").containsMatchIn(it) }.forEach { appendLine(it.take(240)) }
            val trace = java.io.StringWriter().also { writer -> rocks.aston.hongguotv.core.playback.SwitchTiming.dump(java.io.PrintWriter(writer)) }.toString()
                .lineSequence().filter { it.startsWith("TVSW ") }.toList().takeLast(40).forEach { appendLine(it.take(240)) }
            s.failure?.let { appendLine("failure=${it.kind}; stage=${it.stage}; code=${it.code}") }
        }.take(12_000)
    }
}
