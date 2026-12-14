package rocks.aston.hongguotv.feature.discover

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import rocks.aston.hongguotv.core.model.*

data class DiscoveryUiState(
    val destination: Destination = Destination.Ranks(),
    val results: CatalogUiState = CatalogUiState(),
    val filters: List<FilterRow> = emptyList(),
    val ranks: List<RankOption> = emptyList(),
    val calendar: CalendarSchema? = null,
    val radar: RadarSnapshot? = null,
    val radarGrowth: Boolean = false,
    val radarKind: RadarRankKind = RadarRankKind.HOT,
    val radarMetric: RadarMetric = RadarMetric.HEAT,
    val radarContent: ContentKind = ContentKind.ALL,
    val rankFilterOpen: Boolean = false,
    val rankDraft: RankQuery = RankQuery(),
    val mutationIds: Set<String> = emptySet(),
    val mutationFailure: AppFailure? = null,
)

/** An explicit mode click hands focus to that mode once; cached pages never retain it. */
internal data class DiscoveryModeFocusRequest(val id: Long, val pageKey: String, val focusKey: String)

internal fun discoveryPageKey(destination: Destination): String = when (destination) {
    is Destination.Ranks -> "rank"
    Destination.Radar -> "radar"
    is Destination.Calendar -> "calendar"
    is Destination.NewSeries -> "new"
    else -> "category"
}

class DiscoveryViewModel(
    private val catalog: CatalogRepository,
    private val library: LibraryRepository,
    private val accounts: AccountRepository,
    private val navigator: Navigator,
) : ViewModel() {
    private val mutableState = MutableStateFlow(DiscoveryUiState())
    val state = mutableState.asStateFlow()
    // Keep at most the current and one recently visited page in flight.
    private val loads = linkedMapOf<String, Job>()
    private var initialized = false
    private val pages = mutableMapOf<String, DiscoveryUiState>()
    private val covers = LinkedHashMap<String, String>()
    private var modeFocusSequence = 0L
    private val mutableModeFocus = MutableStateFlow<DiscoveryModeFocusRequest?>(null)
    internal val pendingModeFocus = mutableModeFocus.asStateFlow()
    private var activeModeRoute: Pair<Any, String>? = null
    init {
        viewModelScope.launch {
            accounts.state.map { it.context }.distinctUntilChanged().collect {
                loads.values.toList().forEach { job -> job.cancel() }
                loads.clear(); pages.clear(); covers.clear()
                mutableModeFocus.value = null
                mutableState.update { it.copy(results = CatalogUiState(), radar = null, mutationIds = emptySet(), mutationFailure = null) }
                if (initialized) refresh()
            }
        }
    }
    /** A sidebar return restores that page's query and successful cards; filter actions use open. */
    fun enter(destination: Destination) {
        val target = if (destination == Destination.Discover) Destination.Category() else destination
        mutableModeFocus.update { it?.takeIf { request -> request.pageKey == discoveryPageKey(target) } }
        if (initialized && state.value.destination == target) return
        val key = pageKey(target)
        val currentKey = pageKey(state.value.destination)
        if (initialized && key == currentKey && isDefaultDestination(target)) return
        if (initialized) pages[currentKey] = state.value.copy(rankFilterOpen = false)
        val saved = pages[key]
        if (saved != null && isDefaultDestination(target)) {
            loads.remove(key)?.let { running ->
                loads[key] = running
                mutableState.value = saved.copy(mutationIds = emptySet())
                return
            }
            mutableState.value = saved.copy(results = saved.results.copy(loading = false, loadingMore = false), mutationIds = emptySet())
            initialized = true
            if (!saved.results.hasLoaded && saved.radar == null) refresh()
        } else open(target)
    }
    private fun pageKey(destination: Destination): String = discoveryPageKey(destination)
    private fun isDefaultDestination(destination: Destination): Boolean = when (destination) {
        is Destination.Ranks -> destination.query == RankQuery()
        is Destination.Calendar -> destination.query == CalendarQuery()
        is Destination.NewSeries -> destination.query == NewSeriesQuery()
        is Destination.Category -> destination.query == CategoryQuery()
        Destination.Radar -> true
        else -> false
    }
    /** Modes are real destinations so player/dialog returns cannot re-enter a different mode. */
    fun selectMode(destination: Destination) {
        if (pageKey(destination) == (mutableModeFocus.value?.pageKey ?: pageKey(state.value.destination))) return
        val key = when (destination) {
            Destination.Radar -> "rank-view:radar"
            is Destination.Ranks -> "rank-view:official"
            is Destination.Calendar -> "release-view:calendar"
            is Destination.NewSeries -> "release-view:new"
            else -> return
        }
        mutableModeFocus.value = DiscoveryModeFocusRequest(++modeFocusSequence, pageKey(destination), key)
        navigator.open(destination, NavigationOrigin("discover", FocusKey("discover", key, key)))
    }
    internal fun cancelModeFocus(request: DiscoveryModeFocusRequest) {
        mutableModeFocus.compareAndSet(request, null)
    }
    internal fun attachModeRoute(destination: Destination): Any = Any().also { activeModeRoute = it to pageKey(destination) }
    internal fun detachModeRoute(owner: Any) {
        if (activeModeRoute?.first === owner) activeModeRoute = null
        viewModelScope.launch {
            // Replacement routes attach within the same composition apply. After that
            // handoff, an absent target means navigation abandoned the mode entirely.
            yield()
            mutableModeFocus.value?.let { request ->
                if (activeModeRoute?.second != request.pageKey) cancelModeFocus(request)
            }
        }
    }
    internal fun consumeModeFocus(request: DiscoveryModeFocusRequest): Boolean =
        pageKey(state.value.destination) == request.pageKey && mutableModeFocus.compareAndSet(request, null)
    fun open(destination: Destination) {
        val normalized = if (destination == Destination.Discover) Destination.Category() else destination
        if (initialized && state.value.destination == normalized) return
        if (initialized && pageKey(state.value.destination) != pageKey(normalized)) pages[pageKey(state.value.destination)] = state.value.copy(rankFilterOpen = false)
        initialized = true
        mutableState.update {
            // Keep the focused subnav mounted while the replacement page loads.
            val ranks = if (normalized is Destination.Ranks && it.destination is Destination.Ranks) it.ranks else emptyList()
            it.copy(destination = normalized, rankFilterOpen = false, filters = emptyList(), ranks = ranks, calendar = null)
        }
        refresh()
    }
    fun selectCategory(row: FilterRow, option: FilterOption) {
        val query = (state.value.destination as? Destination.Category)?.query ?: return
        open(Destination.Category(selectCategory(query, row, option)))
    }
    fun selectRank(rank: RankOption, sub: RankOption? = null) {
        open(Destination.Ranks(RankQuery(rank.id, (sub ?: rank.children.firstOrNull { it.selected } ?: rank.children.firstOrNull())?.id)))
    }
    fun selectRankSub(sub: RankOption) {
        val query = (state.value.destination as? Destination.Ranks)?.query ?: return
        open(Destination.Ranks(query.copy(subRankId = sub.id, panelSelections = emptyMap(), backgroundSelections = emptyMap())))
    }
    fun openRankFilters() {
        val query = (state.value.destination as? Destination.Ranks)?.query ?: return
        mutableState.update { it.copy(rankFilterOpen = true, rankDraft = query) }
    }
    fun draftRank(rank: RankOption, child: RankOption) { mutableState.update { it.copy(rankDraft = RankQuery(rank.id, child.id)) } }
    fun selectRankFilter(row: FilterRow, option: FilterOption, background: Boolean) {
        val query = (state.value.destination as? Destination.Ranks)?.query ?: return
        val selected = if (background) query.withFilter(row, option, true)
            else query.copy(panelSelections = mapOf(row.type to option.id))
        open(Destination.Ranks(selected))
    }
    fun draftFilter(row: FilterRow, option: FilterOption, background: Boolean) {
        mutableState.update {
            it.copy(rankDraft = it.rankDraft.withFilter(row, option, background))
        }
    }
    private fun RankQuery.withFilter(row: FilterRow, option: FilterOption, background: Boolean): RankQuery =
        if (background) copy(backgroundSelections = mapOf(row.type to option.id), panelSelections = emptyMap())
        else copy(panelSelections = mapOf(row.type to option.id), backgroundSelections = emptyMap())
    fun closeRankFilters(apply: Boolean) {
        val draft = state.value.rankDraft
        mutableState.update { it.copy(rankFilterOpen = false) }
        if (apply) open(Destination.Ranks(draft))
    }
    fun selectGender(gender: GenderFilter) {
        when (val destination = state.value.destination) {
            is Destination.Calendar -> open(destination.copy(query = destination.query.copy(gender = gender)))
            else -> open(Destination.NewSeries(NewSeriesQuery(gender)))
        }
    }
    fun selectDate(date: String) {
        val query = (state.value.destination as? Destination.Calendar)?.query ?: CalendarQuery()
        open(Destination.Calendar(query.copy(date = date)))
    }
    fun radarView(growth: Boolean) { mutableState.update { it.copy(radarGrowth = growth) } }
    private val coverSlots = Semaphore(4)

    internal suspend fun radarCover(id: String): String? {
        covers[id]?.let { return it }
        // Reuse the same URL (and Coil cache entry) as the preceding ranking page.
        pages["rank"]?.results?.items?.firstOrNull { it.seriesId == id }?.let { drama ->
            (drama.coverFallback ?: drama.cover).takeIf { it.isNotBlank() }?.let { return it }
        }
        return coverSlots.withPermit {
            covers[id]?.let { return@withPermit it }
            val url = try {
                withTimeoutOrNull(4000) { catalog.radarCover(accounts.state.value.context, id) }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
            if (url != null) {
                if (covers.size >= 256) covers.remove(covers.keys.first())
                covers[id] = url
            }
            url
        }
    }
    fun radarKind(kind: RadarRankKind) { mutableState.update { it.copy(radarKind = kind) } }
    fun radarMetric(metric: RadarMetric) { mutableState.update { it.copy(radarMetric = metric) } }
    fun radarContent(kind: ContentKind) { mutableState.update { it.copy(radarContent = kind) } }
    fun refresh() = load(false)
    fun loadMore() { if (state.value.results.hasMore && !state.value.results.loading && !state.value.results.loadingMore) load(true) }
    private fun load(append: Boolean) {
        if (append && state.value.results.cursor == null) return
        val captured = state.value
        val key = pageKey(captured.destination)
        loads.remove(key)?.cancel()
        if (loads.size >= 2) loads.remove(loads.keys.first())?.cancel()
        val context = accounts.state.value.context
        mutableState.update { it.copy(results = if (append) it.results.copy(loadingMore = true, failure = null) else CatalogUiState(loading = true)) }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val owner = coroutineContext.job
            fun publish(update: (DiscoveryUiState) -> DiscoveryUiState) {
                if (loads[key] !== owner || context != accounts.state.value.context) return
                if (state.value.destination == captured.destination) mutableState.update(update)
                else pages[key]?.takeIf { it.destination == captured.destination }?.let { pages[key] = update(it) }
            }
            try {
                if (captured.destination == Destination.Radar) {
                    if (captured.radar == null) catalog.cachedRadar(context)?.let { cached ->
                        publish { it.copy(radar = cached) }
                    }
                    val radar = catalog.radar(context, forceRefresh = captured.radar != null)
                    publish { it.copy(radar = radar, results = CatalogUiState()) }
                    return@launch
                }
                val cursor = if (append) captured.results.cursor else null
                val page = when (val target = captured.destination) {
                    is Destination.Category -> catalog.categories(context, target.query, cursor)
                    is Destination.NewSeries -> catalog.newSeries(context, target.query, cursor)
                    is Destination.Calendar -> catalog.calendar(context, target.query, cursor)
                    is Destination.Ranks -> catalog.ranks(context, target.query, cursor)
                    else -> catalog.categories(context, CategoryQuery(), cursor)
                }
                publish { it.copy(results = it.results.loaded(page.page, append), filters = page.filters.ifEmpty { it.filters }, ranks = page.ranks.ifEmpty { it.ranks }, calendar = page.calendar ?: it.calendar) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { publish { it.copy(results = it.results.copy(loading = false, loadingMore = false, failure = e.discoveryFailure())) } }
            finally { if (loads[key] === owner) loads.remove(key) }
        }
        loads[key] = job
        job.start()
    }
    fun play(drama: Drama) {
        when {
            drama.actorId != null -> navigator.open(Destination.ActorDetail(requireNotNull(drama.actorId)), catalogOrigin(drama.seriesId))
            drama.upcoming -> navigator.open(Destination.Detail(drama.seriesId, drama.contentType), catalogOrigin(drama.seriesId))
            else -> navigator.play(PlayIntent(drama.seriesId, drama.contentType, drama = drama, origin = catalogOrigin(drama.seriesId)))
        }
    }
    fun detail(drama: Drama) {
        val zone = when (state.value.destination) { is Destination.Ranks -> "rank-detail"; is Destination.Calendar -> "calendar-detail"; else -> null }
        navigator.open(Destination.Detail(drama.seriesId, drama.contentType), catalogOrigin(drama.seriesId, zone))
    }
    private fun catalogOrigin(id: String, zoneOverride: String? = null): NavigationOrigin {
        val zone = zoneOverride ?: when (state.value.destination) {
            is Destination.Ranks -> "rank-result"
            is Destination.Calendar -> "calendar-result"
            is Destination.Category -> "category-result"
            Destination.Radar -> "radar-result"
            else -> "new-result"
        }
        return NavigationOrigin("discover", FocusKey("discover", id, "$zone:$id"))
    }
    fun reserve(drama: Drama) {
        val context = accounts.state.value.context
        if (drama.seriesId in state.value.mutationIds) return
        mutableState.update { it.copy(mutationIds = it.mutationIds + drama.seriesId, mutationFailure = null) }
        viewModelScope.launch {
            try {
                val result = library.setReservation(context, drama, !drama.reserved)
                if (context == accounts.state.value.context) mutableState.update { it.copy(results = it.results.copy(items = it.results.items.map { item -> if (item.reservationId == result.reservationId) item.copy(reserved = result.reserved) else item })) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (context == accounts.state.value.context) mutableState.update { it.copy(mutationFailure = e.discoveryFailure()) } }
            finally { if (context == accounts.state.value.context) mutableState.update { it.copy(mutationIds = it.mutationIds - drama.seriesId) } }
        }
    }
}
