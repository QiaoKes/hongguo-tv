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
    val preparationLabelVisible: Boolean = false,
    val spinnerVisible: Boolean = false,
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
    val discussionLoading: Boolean = false,
    val discussionFailure: AppFailure? = null,
    val composer: String = "",
    val replyingTo: DiscussionItem? = null,
    val publicationBusy: Boolean = false,
    val danmaku: List<DiscussionItem> = emptyList(),
    val phoneEditor: PhoneInputSession? = null,
    val nextSeasonHint: SeriesSeason? = null,
    val endRecommendations: List<Drama> = emptyList(),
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
    private val rules: RuleUpdateRepository,
    private val navigator: Navigator,
    private val monotonic: ()->Long = SystemClock::elapsedRealtime,
    private val wallClock: ()->Long = System::currentTimeMillis,
) : ViewModel() {
    private val mutableState = MutableStateFlow(PlayerUiState(account.state.value.context))
    val state: StateFlow<PlayerUiState> = mutableState.asStateFlow()
    private val effectChannel = Channel<PlayerEffect>(Channel.BUFFERED)
    val effects = effectChannel.receiveAsFlow()
    private var handledEndSource: PlaybackSourceIdentity? = null
    private val mutableDimensions = MutableStateFlow(0 to 0)
    val presentationDimensions: StateFlow<Pair<Int,Int>> = mutableDimensions.asStateFlow()
    private var generation = 0L
    private var playbackIdentity: PlaybackIdentity? = null
    private var openJob: Job? = null
    private var commentsJob: Job? = null
    private var danmakuJob: Job? = null
    private var hideJob: Job? = null
    private val transition = Mutex()
    private var currentLease: MediaLease? = null
    private val retiredLeases = mutableListOf<MediaLease>()
    private var preparationTimer: Job? = null
    private var lastIntent: PlayIntent? = null
    private var foreground = true
    private var visible = true
    private var closed = false
    private var wantsPlay = true
    private var candidate: Drama? = null
    private var candidateContextRevision = 0L
    private var candidateTarget: Pair<Drama,Episode>? = null
    private var candidateLookup: Job? = null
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
                if (snapshot.identity == playbackIdentity && playbackIdentity != null) {
                    val old = state.value.playback
                    mutableState.update { it.copy(playback = snapshot, failure = snapshot.failure ?: it.failure,
                        spinnerVisible = when { snapshot.phase == PlaybackPhase.BUFFERING -> true; !it.preparing && snapshot.phase in setOf(PlaybackPhase.PLAYING,PlaybackPhase.PAUSED) -> false; else -> it.spinnerVisible },
                        preparationLabelVisible = when { snapshot.phase == PlaybackPhase.BUFFERING -> true; !it.preparing && snapshot.phase in setOf(PlaybackPhase.PLAYING,PlaybackPhase.PAUSED) -> false; else -> it.preparationLabelVisible }) }
                    if (old.phase != snapshot.phase) {
                        if (snapshot.phase == PlaybackPhase.PLAYING) { stableSince = monotonic(); revealControls() }
                        else { stableSince = 0; prefetch.clear(); hideJob?.cancel() }
                    }
                    collectWatch(snapshot)
                }
            }
        }
        viewModelScope.launch { controller.events.collect { event ->
            if (event.source.playback != playbackIdentity || event.source.mediaId != currentLease?.media?.id) return@collect
            when (event) {
                is PlaybackEvent.Ended -> { if (handledEndSource != event.source) { handledEndSource = event.source; flushProgress(completed = true); onEnded(event.source) } }
                is PlaybackEvent.Failed -> { retiredLeases.forEach { it.close() }; retiredLeases.clear(); preparationTimer?.cancel(); prefetch.clear(); mutableState.update { it.copy(failure = event.failure, controlsVisible = true, preparing = false,spinnerVisible = false,preparationLabelVisible = false) } }
                is PlaybackEvent.PresentationReady -> { mutableDimensions.value = event.width to event.height; preparationTimer?.cancel(); retiredLeases.forEach { it.close() }; retiredLeases.clear(); mutableState.update { it.copy(preparing = false, spinnerVisible = false, preparationLabelVisible = false,presentationSource = event.source,presentationWidth = event.width,presentationHeight = event.height) } }
                is PlaybackEvent.SoftwareFallback -> mutableState.update { it.copy(notice = AppFailure(FailureKind.DECODER, event.reason)) }
            }
        } }
        viewModelScope.launch { settings.preferences.collect { prefs ->
            val previous = state.value.preferences
            mutableState.update { it.copy(preferences = prefs.playback) }
            controller.setSpeed(prefs.playback.speed)
            controller.setDecodeMode(prefs.playback.decodeMode)
            if (previous.prefetch != prefs.playback.prefetch || previous.decodeMode != prefs.playback.decodeMode || previous.quality != prefs.playback.quality) prefetch.clear()
            if (!prefs.playback.danmaku.enabled) { danmakuJob?.cancel(); mutableState.update { it.copy(danmaku = emptyList()) } }
            else { lastDanmakuWindow = -1 }
        } }
        viewModelScope.launch { account.state.map { it.context }.distinctUntilChanged().collect { context ->
            if (context != state.value.context) {
                ++generation; openJob?.cancel(); commentsJob?.cancel(); danmakuJob?.cancel(); hideJob?.cancel(); prefetch.clear()
                transition.withLock { flushProgress(); controller.stop(); currentLease?.close(); retiredLeases.forEach { it.close() }; retiredLeases.clear(); currentLease = null; playbackIdentity = null }
                flushWatch(); watch.reset(); watchSegments.clear(); statRevision = null; candidateLookup?.cancel(); candidateTarget = null; candidate = null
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
                    if (s.playback.durationMs > 0 && s.playback.durationMs - s.playback.positionMs in 1..10_000 && s.episodes.lastOrNull()?.index == s.episode?.index && s.nextSeasonHint == null) loadNextSeasonHint()
                }
                if (watchSegments.sumOf { it.durationMs } >= 10_000) flushWatch()
                drainWatch()
                delay(1_000)
            }
        }
    }

    fun open(intent: PlayIntent) = start(intent, recommendation = intent.kind == PlayIntentKind.RECOMMENDATION)
    fun selectRecommendation(drama: Drama, selectionRevision: Long, automatic: Boolean) {
        if (state.value.recommendation && state.value.selectionRevision == selectionRevision && state.value.drama?.seriesId == drama.seriesId) return
        start(PlayIntent(drama.seriesId, drama.contentType, PlayIntentKind.RECOMMENDATION, drama = drama), true, selectionRevision, automatic)
    }
    fun setRecommendationCandidate(drama: Drama?, contextRevision: Long = 0) {
        if (candidate?.seriesId == drama?.seriesId && candidateContextRevision == contextRevision) return
        candidateContextRevision = contextRevision
        candidate = drama; candidateTarget = null; candidateLookup?.cancel(); prefetch.clear()
        val context = state.value.context
        if (drama != null) candidateLookup = viewModelScope.launch {
            try {
                val detail = series.detail(context,drama.seriesId,drama.contentType)
                val history = library.progress(context,drama.seriesId)
                if (candidate?.seriesId == drama.seriesId && context == state.value.context && candidateContextRevision == contextRevision) {
                    val target = detail.episodes.firstOrNull { it.index == history?.episode } ?: detail.episodes.firstOrNull()
                    if (target != null) candidateTarget = detail.drama to target
                }
            } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { }
        }
    }

    private fun start(intent: PlayIntent, recommendation: Boolean = state.value.recommendation, selectionRevision: Long = state.value.selectionRevision, automatic: Boolean = false, preservePause: Boolean = false) {
        if (closed) return
        cancelPhoneEditor()
        lastIntent = intent
        val revision = ++generation
        val context = account.state.value.context
        if (!preservePause) wantsPlay = true
        val oldState = state.value
        openJob?.cancel(); commentsJob?.cancel(); danmakuJob?.cancel(); hideJob?.cancel()
        openJob = viewModelScope.launch {
            var lease: MediaLease? = null
            preparationTimer?.cancel()
            preparationTimer = viewModelScope.launch { delay(800); if (owns(revision, context)) mutableState.update { it.copy(preparationLabelVisible = true) }; delay(2_200); if (owns(revision,context)) mutableState.update { it.copy(spinnerVisible = true) } }
            val ownedTimer = preparationTimer
            mutableState.update { it.copy(context = context, drama = intent.drama ?: it.drama?.takeIf { drama -> drama.seriesId == intent.seriesId }, preparing = true, presentationSource = null, presentationWidth = 0, presentationHeight = 0, showCover = !oldState.playback.firstFrameReady, preparationLabelVisible = !oldState.playback.firstFrameReady, spinnerVisible = !oldState.playback.firstFrameReady, recommendation = recommendation, selectionRevision = selectionRevision, automaticSelection = automatic, failure = null, panel = PlayerPanel.NONE, phoneEditor = null, nextSeasonHint = null, endRecommendations = emptyList(), publicationBusy = false, composer = "", replyingTo = null, discussionFailure = null, comments = emptyList(), replies = emptyMap(), replyCursors = emptyMap(), replyLoaded = emptySet(), danmaku = emptyList(), engagement = null) }
            try {
                transition.withLock {
                    ensureCurrent(revision, context)
                    flushProgress(oldState)
                    val detail = series.detail(context, intent.seriesId, intent.contentType)
                    ensureCurrent(revision, context)
                    val episodes = detail.episodes.ifEmpty { detail.drama.videoIds.mapIndexed { index, id -> Episode(index+1,id) } }
                    val history = if (intent.kind in setOf(PlayIntentKind.RESUME,PlayIntentKind.RECOMMENDATION)) library.progress(context,intent.seriesId) else null
                    ensureCurrent(revision, context)
                    val episode = intent.videoId?.let { vid -> episodes.firstOrNull { it.videoId == vid } }
                        ?: episodes.firstOrNull { it.index == (intent.episodeIndex ?: history?.episode ?: 1) } ?: episodes.firstOrNull()
                        ?: throw AppException(AppFailure(FailureKind.INVALID_DATA,"剧集没有可播放内容"))
                    if (episode.locked && !episode.lockedInferred) throw AppException(AppFailure(FailureKind.LOCKED,"当前剧集暂不可播放"))
                    val start = intent.startPositionMs ?: if (intent.kind == PlayIntentKind.FROM_START || history?.completed == true) 0 else history?.positionMs ?: 0
                    val request = request(context,detail.drama,episode,MediaPurpose.PLAYBACK)
                    if (!prefetch.hasReadyFullCandidate(request)) mutableState.update { it.copy(preparationLabelVisible = true,spinnerVisible = true) }
                    lease = prefetch.claim(request) ?: media.prepare(request)
                    ensureCurrent(revision, context)
                    prefetch.clear()
                    // Keep healthy primary client/Surface: controller owns replacement fencing. Old source lease remains
                    // valid until accepted replacement presentation or a completed stop, on this same controller.
                    currentLease?.let { retiredLeases += it }
                    currentLease = lease; lease = null
                    val identity = PlaybackIdentity(context.accountRevision,revision)
                    playbackIdentity = identity
                    val prepared = currentLease!!.media
                    mutableState.update { it.copy(drama = detail.drama, episodes = episodes, episode = episode, qualities = prepared.availableQualities, quality = prepared.quality, playback = PlaybackSnapshot(identity), favorite = false, liked = false) }
                    updateLibraryFlags(library.state.value)
                    controller.setDecodeMode(state.value.preferences.decodeMode)
                    controller.setSpeed(state.value.preferences.speed)
                    controller.play(identity,prepared,start.coerceAtLeast(0),wantsPlay && visible)
                    lastDanmakuWindow = -1; stableSince = 0; watch.reset(); nextSeasonChecked = null
                    loadEngagement(revision,context)
                    loadSeasons(revision,context,detail.drama.seriesId)
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Throwable) { if (owns(revision,context)) { controller.pause(); mutableState.update { it.copy(preparing = false, failure = safeFailure(error), controlsVisible = true,spinnerVisible = false,preparationLabelVisible = false) } } }
            finally { if (state.value.failure != null || !owns(revision,context)) ownedTimer?.cancel(); lease?.close() }
        }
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
    private fun loadEngagement(revision: Long, context: RequestContext) = viewModelScope.launch {
        val s = state.value; val drama = s.drama ?: return@launch; val episode = s.episode ?: return@launch
        try { val data = engagement.engagement(context,drama.seriesId,episode.videoId); if (owns(revision,context)) mutableState.update { it.copy(engagement = data) } }
        catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { /* Counts stay unavailable, never become invented zeroes. */ }
    }
    private fun loadSeasons(revision: Long, context: RequestContext, id: String) = viewModelScope.launch {
        try { val result = series.seasons(context,id); if (owns(revision,context)) mutableState.update { it.copy(seasons = result) } }
        catch (cancel: CancellationException) { throw cancel } catch (error: Exception) { if (owns(revision,context)) mutableState.update { it.copy(notice = safeFailure(error)) } }
    }
    private fun loadNextSeasonHint() {
        val s = state.value; val id = s.drama?.seriesId ?: return
        // Set a sentinel request via separate job so a slow read is not repeated each tick.
        if (nextSeasonJob?.isActive == true || nextSeasonChecked == id) return
        nextSeasonChecked = id
        nextSeasonJob = viewModelScope.launch {
            try { val next = series.nextSeason(s.context,id); if (state.value.drama?.seriesId == id && state.value.context == s.context) mutableState.update { it.copy(nextSeasonHint = next) } }
            catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { }
        }
    }
    private var nextSeasonJob: Job? = null
    private var nextSeasonChecked: String? = null
    private fun onEnded(source: PlaybackSourceIdentity) {
        flushWatch()
        val s = state.value
        val next = PlayerPolicies.adjacent(s.episodes,s.episode?.index ?: 0,1)
        if (next != null) { playEpisode(next); return }
        if ((s.episode?.index ?: 0) < maxOf(s.drama?.episodeCount ?: 0,s.episodes.maxOfOrNull { it.index } ?: 0)) {
            mutableState.update { it.copy(failure = AppFailure(FailureKind.LOCKED,"下一集不可播放，或当前集列表不完整"),controlsVisible = true) }; return
        }
        val revision = generation
        viewModelScope.launch {
            try {
                val continuation = series.continuation(s.context,s.drama?.seriesId ?: return@launch)
                if (!owns(revision,s.context)) return@launch
                if (!continuation.complete && continuation.source == SeasonContinuationSource.PRIMARY_SELECTOR) throw AppException(AppFailure(FailureKind.INVALID_DATA,"系列剧集列表尚未确认，连续播放已暂停",stage = "continuation"))
                val nextSeason = continuation.next
                if (nextSeason?.playable == true) { open(PlayIntent(nextSeason.drama.seriesId,nextSeason.drama.contentType,PlayIntentKind.FROM_START,drama = nextSeason.drama)); return@launch }
                if (s.recommendation && nextSeason == null && continuation.allowRecommendationAdvance && candidate != null) {
                    effectChannel.send(PlayerEffect.AdvanceRecommendation(s.selectionRevision,source)); return@launch
                }
                val recommendations = catalog.recommendations(s.context,RecommendationChannel.RECOMMENDED).page.items.filter { it.seriesId != s.drama?.seriesId }
                if (owns(revision,s.context)) mutableState.update { it.copy(panel = PlayerPanel.END_RECOMMENDATIONS,nextSeasonHint = nextSeason,endRecommendations = recommendations,controlsVisible = true) }
            } catch (cancel: CancellationException) { throw cancel } catch (error: Exception) { if (owns(revision,s.context)) mutableState.update { it.copy(notice = safeFailure(error),controlsVisible = true) } }
        }
    }
    fun playEpisode(episode: Episode) {
        val s = state.value; val drama = s.drama ?: return
        start(PlayIntent(drama.seriesId,drama.contentType,PlayIntentKind.EPISODE,episode.index,episode.videoId,0,drama),s.recommendation,s.selectionRevision,false)
    }
    fun stepEpisode(delta: Int) { PlayerPolicies.adjacent(state.value.episodes,state.value.episode?.index ?: 0,delta)?.let(::playEpisode) }
    fun retry() { lastIntent?.let { start(it.copy(startPositionMs = state.value.playback.positionMs),preservePause = true) } }
    fun enableRepairAndRetry() = viewModelScope.launch { try { rules.setRepairEnabled(true); retry() } catch (error: Exception) { if (error is CancellationException) throw error; notice(error) } }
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
    fun seek(delta: Long) { if (state.value.preparing) return; controller.seekTo(PlayerPolicies.seek(state.value.playback.positionMs,delta,state.value.playback.durationMs)); watch.reset(); lastDanmakuWindow = -1; mutableState.update { it.copy(danmaku = emptyList()) }; revealControls() }
    fun seekTo(position: Long) { if (state.value.preparing) return; controller.seekTo(position.coerceIn(0,state.value.playback.durationMs.coerceAtLeast(0))); watch.reset(); lastDanmakuWindow = -1; revealControls() }
    fun setQuality(quality: String?) = viewModelScope.launch { try { settings.update(PreferenceChange.Quality(quality)); closePanel(); retry() } catch (error: Exception) { if (error is CancellationException) throw error; notice(error) } }
    fun setSpeed(speed: Double) = viewModelScope.launch { try { settings.update(PreferenceChange.Speed(speed)); closePanel(); revealControls() } catch (error: Exception) { if (error is CancellationException) throw error; notice(error) } }
    fun toggleDanmaku() = viewModelScope.launch { try { settings.update(PreferenceChange.DanmakuEnabled(!state.value.preferences.danmaku.enabled)) } catch (error: Exception) { if (error is CancellationException) throw error; notice(error) } }
    fun setFullscreen(enabled: Boolean) { mutableState.update { it.copy(fullscreen = enabled) }; revealControls() }
    fun setVisible(value: Boolean) {
        if (visible == value) return
        visible = value; controller.setVideoVisible(value)
        if (!value) { prefetch.clear(); danmakuJob?.cancel(); lastDanmakuWindow = -1; watch.reset(); controller.pause(); cancelPhoneEditor(); viewModelScope.launch { flushProgress(); flushWatch() } }
        else applyPlaybackIntent()
    }
    fun setForeground(value: Boolean) {
        if (foreground == value) return
        foreground = value
        if (!value) { cancelPhoneEditor(); prefetch.clear(); danmakuJob?.cancel(); lastDanmakuWindow = -1; watch.reset(); viewModelScope.launch { flushProgress(); flushWatch() } }
        controller.setForeground(value)
        if (value) applyPlaybackIntent()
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
    fun showPanel(panel: PlayerPanel) { hideJob?.cancel(); mutableState.update { it.copy(panel = panel,controlsVisible = true,notice = null) }; if (panel == PlayerPanel.COMMENTS) loadComments(); if (panel == PlayerPanel.DIAGNOSTICS) controller.requestDiagnostics() }
    fun closePanel() { cancelPhoneEditor(); mutableState.update { it.copy(panel = PlayerPanel.NONE,replyingTo = null,discussionFailure = null,toolbarFocusRevision = it.toolbarFocusRevision+1) }; revealControls() }
    fun back(): Boolean {
        if (state.value.phoneEditor != null) { cancelPhoneEditor(); return true }
        if (state.value.panel != PlayerPanel.NONE) { closePanel(); return true }
        if (state.value.fullscreen) { setFullscreen(false); return true }
        if (state.value.controlsVisible) { mutableState.update { it.copy(controlsVisible = false,feedFocusRevision = it.feedFocusRevision+1) }; return true }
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
            KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent.KEYCODE_MEDIA_REWIND -> { seek(-10_000); true }
            KeyEvent.KEYCODE_DPAD_RIGHT,KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { seek(10_000); true }
            KeyEvent.KEYCODE_DPAD_UP -> if (!state.value.recommendation || state.value.fullscreen) { stepEpisode(-1); true } else false
            KeyEvent.KEYCODE_DPAD_DOWN -> if (!state.value.recommendation || state.value.fullscreen) { stepEpisode(1); true } else false
            else -> false
        }
    }

    private fun isPlaybackEligible() = foreground && visible && state.value.playback.phase == PlaybackPhase.PLAYING && state.value.playback.firstFrameReady && !state.value.preparing
    private suspend fun maybePrefetch() {
        val s = state.value; val drama = s.drama ?: return; val episode = s.episode ?: return
        if (s.preferences.prefetch == PrefetchMode.DISABLED) return
        if (s.playback.durationMs <= 0 || s.playback.positionMs < 0 || s.playback.positionMs >= s.playback.durationMs) return
        val direct = s.playback.diagnostics.outputPath == OutputPath.SURFACE_DIRECT
        if (monotonic() - stableSince < PlayerPolicies.prefetchThreshold(s.preferences.prefetch,direct)) return
        candidateTarget?.takeIf { s.recommendation && it.first.seriesId != drama.seriesId }?.let { (next,target) ->
            prefetch.offer(request(s.context,next,target,MediaPurpose.PREFETCH),PrefetchLane.Priority.RECOMMENDATION)
        }
        PlayerPolicies.adjacent(s.episodes,episode.index,1)?.let { prefetch.offer(request(s.context,drama,it,MediaPurpose.PREFETCH),PrefetchLane.Priority.EPISODE) }
    }
    private suspend fun flushProgress(snapshot: PlayerUiState = state.value, completed: Boolean = false) {
        val drama = snapshot.drama ?: return; val episode = snapshot.episode ?: return
        if (!snapshot.playback.firstFrameReady || snapshot.playback.identity?.accountRevision != snapshot.context.accountRevision) return
        try { library.saveProgress(snapshot.context,PlaybackProgress(drama,episode.index,episode.videoId,snapshot.playback.positionMs,snapshot.playback.durationMs,completed || snapshot.playback.phase == PlaybackPhase.ENDED,wallClock())); lastSaveAt = monotonic() }
        catch (cancel: CancellationException) { throw cancel } catch (error: Exception) { if (snapshot.context == state.value.context) notice(error) }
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
    fun followAtEnd() = viewModelScope.launch {
        val s = state.value; val drama = s.drama ?: return@launch
        try { val result = library.setFollow(s.context,drama,!drama.followed); if (s.context == state.value.context && drama.seriesId == state.value.drama?.seriesId) mutableState.update { it.copy(drama = it.drama?.copy(followed = result.followed)) } }
        catch (cancel: CancellationException) { throw cancel } catch (error: Exception) { notice(error) }
    }
    fun reserveNextSeason() = viewModelScope.launch {
        val s = state.value; val next = s.nextSeasonHint ?: return@launch
        try { val result = library.setReservation(s.context,next.drama,!next.drama.reserved); if (s.context == state.value.context && s.drama?.seriesId == state.value.drama?.seriesId) mutableState.update { it.copy(nextSeasonHint = it.nextSeasonHint?.copy(drama = next.drama.copy(reserved = result.reserved))) } }
        catch (cancel: CancellationException) { throw cancel } catch (error: Exception) { notice(error) }
    }
    fun clearNotice() { mutableState.update { it.copy(notice = null) } }
    private fun notice(error: Throwable) { mutableState.update { it.copy(notice = safeFailure(error)) } }
    private fun safeFailure(error: Throwable): AppFailure = (error as? AppException)?.failure ?: AppFailure(FailureKind.BUSINESS,"操作失败，请重试",retryable = true)
    suspend fun beforeAccountChange() {
        ++generation; openJob?.cancelAndJoin(); commentsJob?.cancel(); danmakuJob?.cancel(); hideJob?.cancel(); preparationTimer?.cancel(); nextSeasonJob?.cancel(); candidateLookup?.cancel()
        cancelPhoneEditor(); prefetch.clearAndJoin()
        transition.withLock {
            flushProgress(); flushWatch(); drainWatch(); controller.stop()
            currentLease?.close(); retiredLeases.forEach { it.close() }; currentLease = null; retiredLeases.clear(); playbackIdentity = null
        }
        watch.reset(); candidate = null; candidateTarget = null
    }
    suspend fun closeAndFlush() {
        if (closed) return
        closed = true; ++generation; openJob?.cancelAndJoin(); commentsJob?.cancel(); danmakuJob?.cancel(); hideJob?.cancel(); prefetch.clear()
        transition.withLock { flushProgress(); flushWatch(); drainWatch(); controller.close(); currentLease?.close(); retiredLeases.forEach { it.close() }; retiredLeases.clear(); currentLease = null }
    }
    override fun onCleared() {
        closed = true; ++generation; prefetch.clear(); preparationTimer?.cancel(); effectChannel.close()
        val leases = retiredLeases.toList() + listOfNotNull(currentLease)
        currentLease = null; retiredLeases.clear()
        CoroutineScope(Dispatchers.Main.immediate).launch { try { controller.close() } finally { leases.forEach { it.close() } } }
        super.onCleared()
    }

    fun loadComments(more: Boolean = false) {
        if (commentsJob?.isActive == true || (more && state.value.discussionCursor == null)) return
        val s = state.value; val episode = s.episode ?: return; val drama = s.drama ?: return
        val revision = generation
        commentsJob = viewModelScope.launch {
            mutableState.update { it.copy(discussionLoading = true,discussionFailure = null) }
            try {
                val result = engagement.discussions(s.context,DiscussionQuery(episode.playbackSeriesId ?: drama.seriesId,episode.videoId,DiscussionKind.COMMENT),if (more) s.discussionCursor else null)
                if (owns(revision,s.context)) mutableState.update { it.copy(comments = ((if (more) it.comments else emptyList()) + result.page.items).distinctBy { item -> item.id },discussionCursor = result.page.nextCursor,commentsTotal = result.total,discussionLoading = false) }
            } catch (cancel: CancellationException) { throw cancel } catch (error: Exception) { if (owns(revision,s.context)) mutableState.update { it.copy(discussionLoading = false,discussionFailure = safeFailure(error)) } }
        }
    }
    fun loadReplies(parent: DiscussionItem, more: Boolean = false) = viewModelScope.launch {
        val s = state.value; val episode = s.episode ?: return@launch; val drama = s.drama ?: return@launch
        val revision = generation
        if (more && s.replyCursors[parent.id] == null) return@launch
        try {
            val result = engagement.discussions(s.context,DiscussionQuery(episode.playbackSeriesId ?: drama.seriesId,episode.videoId,DiscussionKind.REPLY,parent.id),if (more) s.replyCursors[parent.id] else null)
            if (owns(revision,s.context)) mutableState.update { it.copy(replies = it.replies + (parent.id to ((if (more) it.replies[parent.id].orEmpty() else emptyList()) + result.page.items).distinctBy { row -> row.id }),replyCursors = it.replyCursors + (parent.id to result.page.nextCursor),replyLoaded = it.replyLoaded + parent.id) }
        } catch (cancel: CancellationException) { throw cancel } catch (error: Exception) { if (owns(revision,s.context)) mutableState.update { it.copy(discussionFailure = safeFailure(error)) } }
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
            s.failure?.let { appendLine("failure=${it.kind}; stage=${it.stage}; code=${it.code}") }
        }.take(12_000)
    }
}
