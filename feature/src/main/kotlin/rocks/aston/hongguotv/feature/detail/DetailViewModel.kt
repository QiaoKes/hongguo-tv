package rocks.aston.hongguotv.feature.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import rocks.aston.hongguotv.core.model.*

enum class DetailTab { EPISODES, SEASONS, REVIEWS, RELATED }
internal fun DetailSection.toDetailTab(): DetailTab = when (this) {
    DetailSection.EPISODES -> DetailTab.EPISODES
    DetailSection.SEASONS -> DetailTab.SEASONS
    DetailSection.REVIEWS -> DetailTab.REVIEWS
    DetailSection.RELATED -> DetailTab.RELATED
}
data class DetailUiState(
    val seriesId: String = "",
    val contentType: String = "1004",
    val detail: SeriesDetail? = null,
    val loading: Boolean = false,
    val failure: AppFailure? = null,
    val tab: DetailTab = DetailTab.EPISODES,
    val rememberedEpisode: Int = 1,
    val activeVideoId: String? = null,
    val favorite: Boolean = false,
    val followed: Boolean = false,
    val seasons: List<SeriesSeason> = emptyList(),
    val seasonsLoading: Boolean = false,
    val seasonsLoaded: Boolean = false,
    val seasonsFailure: AppFailure? = null,
    val castOpen: Boolean = false,
    val mutationPending: Boolean = false,
    val mutationFailure: AppFailure? = null,
)

/** Select the actual episode identity first; history is one-based and may exceed a shortened directory. */
internal fun highlightedEpisode(detail: SeriesDetail, activeVideoId: String?, remembered: Int): Int =
    detail.episodes.firstOrNull { it.videoId == activeVideoId }?.index
        ?: detail.episodes.minByOrNull { kotlin.math.abs(it.index - remembered.coerceAtLeast(1)) }?.index ?: 1

internal fun episodeIntent(detail: SeriesDetail, episode: Episode): PlayIntent = PlayIntent(
    seriesId = episode.playbackSeriesId ?: detail.drama.seriesId,
    contentType = episode.contentType ?: if (detail.drama.contentType == "1003") "1001" else detail.drama.contentType,
    kind = PlayIntentKind.EPISODE,
    episodeIndex = episode.index,
    videoId = episode.videoId,
    startPositionMs = 0,
    drama = detail.drama,
)

class DetailViewModel(
    private val series: SeriesRepository,
    private val library: LibraryRepository,
    private val accounts: AccountRepository,
    private val navigator: Navigator,
) : ViewModel() {
    private val mutableState = MutableStateFlow(DetailUiState())
    val state = mutableState.asStateFlow()
    private var detailJob: Job? = null
    private var seasonsJob: Job? = null
    private var generation = 0L
    private var open = false
    private var ownerContext = accounts.state.value.context
    private var openInitialSection = DetailSection.EPISODES
    private data class PresentationKey(val context: RequestContext, val presentationId: Long, val seriesId: String, val contentType: String)
    private var activePresentationKey: PresentationKey? = null
    private val presentations = LinkedHashMap<PresentationKey, DetailUiState>()
    init {
        viewModelScope.launch {
            accounts.state.map { it.context }.distinctUntilChanged().collect { context ->
                if (context != ownerContext) {
                    detailJob?.cancel(); seasonsJob?.cancel(); generation++
                    ownerContext = context
                    presentations.clear()
                    activePresentationKey = activePresentationKey?.copy(context = context)
                    mutableState.update { DetailUiState(seriesId = it.seriesId, contentType = it.contentType, activeVideoId = it.activeVideoId, tab = openInitialSection.toDetailTab()) }
                    if (open) load()
                }
            }
        }
        viewModelScope.launch {
            library.state.collect { snapshot ->
                if (snapshot.context == accounts.state.value.context) {
                    val entry = snapshot.entries.firstOrNull { it.drama.seriesId == state.value.seriesId }
                    mutableState.update { state ->
                        val remembered = entry?.episode?.coerceAtLeast(1) ?: state.rememberedEpisode
                        state.copy(favorite = (entry?.favoriteAtMs ?: 0) > 0,
                            rememberedEpisode = state.detail?.let { highlightedEpisode(it, state.activeVideoId, remembered) } ?: remembered)
                    }
                }
            }
        }
    }
    fun open(seriesId: String, contentType: String = "1004", activeVideoId: String? = null, initialSection: DetailSection = DetailSection.EPISODES, resumePresentation: Boolean = false, presentationId: Long = 0, cached: ((RequestContext, String, String) -> SeriesDetail?)? = null) {
        val context = accounts.state.value.context
        val key = PresentationKey(context, presentationId, seriesId, contentType)
        if (open && activePresentationKey == key) {
            mutableState.update { it.copy(activeVideoId = activeVideoId) }; return
        }
        if (open) pause()
        if (ownerContext != context) { ownerContext = context; presentations.clear() }
        open = true
        openInitialSection = initialSection
        activePresentationKey = key
        val saved = presentations.remove(key).takeIf { resumePresentation }
        val initial = saved?.copy(activeVideoId = activeVideoId)
            ?: DetailUiState(seriesId = seriesId, contentType = contentType, activeVideoId = activeVideoId, tab = initialSection.toDetailTab())
        val hit = if (saved?.detail == null) cached?.invoke(context, seriesId, contentType) else null
        mutableState.value = if (hit == null) initial else {
            val entry = library.state.value.takeIf { it.context == context }?.entries?.firstOrNull { it.drama.seriesId == seriesId }
            initial.copy(detail = hit, loading = false, failure = null, followed = hit.drama.followed,
                favorite = (entry?.favoriteAtMs ?: 0) > 0, rememberedEpisode = highlightedEpisode(hit, activeVideoId, entry?.episode ?: 1))
        }
        if (state.value.detail == null) load()
        else if (initial.tab == DetailTab.SEASONS && !initial.seasonsLoaded) loadSeasons()
    }
    /** A covered overlay may return; retain only bounded presentation state for its exact owner. */
    fun pause(presentationId: Long? = null) {
        val key = activePresentationKey
        if (!open || key == null || presentationId != null && key.presentationId != presentationId) return
        val current = state.value.copy(loading = false, seasonsLoading = false, mutationPending = false)
        if (key.context == accounts.state.value.context) presentations[key] = current
        while (presentations.size > 8) presentations.remove(presentations.keys.first())
        open = false; generation++; detailJob?.cancel(); seasonsJob?.cancel()
        mutableState.value = current
    }
    fun close() {
        activePresentationKey?.let(presentations::remove)
        activePresentationKey = null
        open = false; generation++; detailJob?.cancel(); seasonsJob?.cancel()
        mutableState.update { it.copy(castOpen = false) }
    }
    fun retry() = load()
    private fun load() {
        if (!open || state.value.seriesId.isBlank()) return
        detailJob?.cancel(); seasonsJob?.cancel()
        val token = ++generation
        val context = accounts.state.value.context
        val captured = state.value
        mutableState.update { it.copy(loading = true, failure = null, seasons = emptyList(), seasonsLoaded = false, seasonsLoading = false, mutationPending = false) }
        detailJob = viewModelScope.launch {
            try {
                val detail = series.detail(context, captured.seriesId, captured.contentType)
                val snapshot = library.state.value
                val progress = if (snapshot.context == context && (snapshot.load == LoadState.Ready || captured.activeVideoId != null))
                    snapshot.entries.firstOrNull { it.drama.seriesId == captured.seriesId }
                else library.progress(context, captured.seriesId)
                if (!owns(token, context)) return@launch
                mutableState.update { it.copy(detail = detail, loading = false, favorite = (progress?.favoriteAtMs ?: 0) > 0, rememberedEpisode = highlightedEpisode(detail, it.activeVideoId, progress?.episode ?: 1), followed = detail.drama.followed) }
                if (state.value.tab == DetailTab.SEASONS) loadSeasons()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (owns(token, context)) mutableState.update { it.copy(loading = false, failure = e.detailFailure()) } }
        }
    }
    private fun owns(token: Long, context: RequestContext): Boolean = open && token == generation && accounts.state.value.context == context
    fun selectTab(tab: DetailTab) { mutableState.update { it.copy(tab = tab) }; if (tab == DetailTab.SEASONS && !state.value.seasonsLoaded) loadSeasons() }
    fun loadSeasons() {
        if (state.value.seasonsLoading) return
        seasonsJob?.cancel()
        val context = accounts.state.value.context
        val token = generation
        val id = state.value.seriesId
        mutableState.update { it.copy(seasonsLoading = true, seasonsFailure = null) }
        seasonsJob = viewModelScope.launch {
            try {
                val result = series.seasons(context, id)
                if (owns(token, context)) mutableState.update { it.copy(seasons = result, seasonsLoading = false, seasonsLoaded = true) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (owns(token, context)) mutableState.update { it.copy(seasonsLoading = false, seasonsFailure = e.detailFailure()) } }
        }
    }
    fun cast(open: Boolean) { mutableState.update { it.copy(castOpen = open) } }
    fun actor(actor: Actor, actionKey: String = "detail-actor:${actor.id}") { navigator.open(Destination.ActorDetail(actor.id), detailOrigin(actor.id, actionKey)) }
    fun related(drama: Drama) { navigator.open(Destination.Detail(drama.seriesId, drama.contentType), detailOrigin(drama.seriesId, "detail-related:${drama.seriesId}")) }
    fun play(episode: Episode, actionKey: String = "detail-episode:${episode.videoId}") {
        val detail = state.value.detail ?: return
        if (episode.locked || episode.videoId.isBlank()) { mutableState.update { it.copy(mutationFailure = AppFailure(FailureKind.LOCKED, "这一集暂时不可播放。")) }; return }
        navigator.play(episodeIntent(detail, episode).copy(origin = detailOrigin(episode.videoId, actionKey)))
    }
    fun playRemembered() {
        val detail = state.value.detail ?: return
        detail.episodes.firstOrNull { it.index == highlightedEpisode(detail, state.value.activeVideoId, state.value.rememberedEpisode) }?.let { play(it, "detail:play") }
    }
    fun favorite() {
        val target = !state.value.favorite
        mutate { context, detail ->
        library.setFavorite(context, detail.drama, target)
        val update: (DetailUiState) -> DetailUiState = { current -> current.copy(favorite = target) }
        update
        }
    }
    fun follow() {
        val target = !state.value.followed
        mutate { context, detail ->
        val result = library.setFollow(context, detail.drama, target)
        val update: (DetailUiState) -> DetailUiState = { current -> current.copy(followed = result.followed) }
        update
        }
    }
    fun reserve(season: SeriesSeason? = null) = mutate { context, detail ->
        val target = season?.drama ?: detail.drama
        val result = library.setReservation(context, target, !target.reserved)
        val update: (DetailUiState) -> DetailUiState = { current -> current.copy(
            detail = current.detail?.let { if (it.drama.seriesId == result.seriesId) it.copy(drama = it.drama.copy(reserved = result.reserved)) else it },
            seasons = current.seasons.map { if (it.drama.seriesId == result.seriesId) it.copy(drama = it.drama.copy(reserved = result.reserved)) else it },
        ) }
        update
    }
    fun season(season: SeriesSeason) {
        if (season.drama.upcoming) { reserve(season); return }
        if (!season.playable || season.drama.seriesId == state.value.seriesId || state.value.mutationPending) return
        val context = accounts.state.value.context
        val token = generation
        mutableState.update { it.copy(mutationPending = true, mutationFailure = null) }
        viewModelScope.launch {
            try {
                val detail = series.detail(context, season.drama.seriesId, season.drama.contentType)
                if (!owns(token, context)) return@launch
                val episode = detail.episodes.firstOrNull { !it.locked && it.videoId.isNotBlank() }
                    ?: throw AppException(AppFailure(FailureKind.LOCKED, "这季尚无可播放集数。"))
                mutableState.update { it.copy(seriesId = detail.drama.seriesId, detail = detail, rememberedEpisode = episode.index, activeVideoId = episode.videoId, followed = detail.drama.followed) }
                navigator.play(episodeIntent(detail, episode).copy(origin = detailOrigin(season.drama.seriesId, "detail-season:${season.drama.seriesId}")))
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (owns(token, context)) mutableState.update { it.copy(mutationFailure = e.detailFailure()) } }
            finally { if (owns(token, context)) mutableState.update { it.copy(mutationPending = false) } }
        }
    }
    private fun detailOrigin(item: String, actionKey: String) = NavigationOrigin("detail:${state.value.seriesId}", FocusKey("detail:${state.value.seriesId}", item, actionKey))
    private fun mutate(action: suspend (RequestContext, SeriesDetail) -> (DetailUiState) -> DetailUiState) {
        val detail = state.value.detail ?: return
        if (state.value.mutationPending) return
        val context = accounts.state.value.context
        val token = generation
        mutableState.update { it.copy(mutationPending = true, mutationFailure = null) }
        viewModelScope.launch {
            try { val update = action(context, detail); if (owns(token, context)) mutableState.update(update) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (owns(token, context)) mutableState.update { it.copy(mutationFailure = e.detailFailure()) } }
            finally { if (owns(token, context)) mutableState.update { it.copy(mutationPending = false) } }
        }
    }
}
internal fun Throwable.detailFailure(): AppFailure = (this as? AppException)?.failure ?: AppFailure(FailureKind.NETWORK, "请求未完成，请重试。", retryable = true)
