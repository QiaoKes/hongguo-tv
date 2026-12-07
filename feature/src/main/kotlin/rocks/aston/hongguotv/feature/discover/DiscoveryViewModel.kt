package rocks.aston.hongguotv.feature.discover

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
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

class DiscoveryViewModel(
    private val catalog: CatalogRepository,
    private val library: LibraryRepository,
    private val accounts: AccountRepository,
    private val navigator: Navigator,
) : ViewModel() {
    private val mutableState = MutableStateFlow(DiscoveryUiState())
    val state = mutableState.asStateFlow()
    private var job: Job? = null
    private var generation = 0L
    private var initialized = false
    private val pages = mutableMapOf<String, DiscoveryUiState>()
    init {
        viewModelScope.launch {
            accounts.state.map { it.context }.distinctUntilChanged().collect {
                job?.cancel(); generation++; pages.clear()
                mutableState.update { it.copy(results = CatalogUiState(), radar = null, mutationIds = emptySet(), mutationFailure = null) }
                if (initialized) refresh()
            }
        }
    }
    /** A sidebar return restores that page's query and successful cards; filter actions use open. */
    fun enter(destination: Destination) {
        val target = if (destination == Destination.Discover) Destination.Category() else destination
        if (initialized && state.value.destination == target) return
        val key = pageKey(target)
        val currentKey = pageKey(state.value.destination)
        if (initialized && key == currentKey && isDefaultDestination(target)) return
        if (initialized) pages[currentKey] = state.value.copy(rankFilterOpen = false)
        val saved = pages[key]
        if (saved != null && isDefaultDestination(target)) {
            job?.cancel(); generation++
            mutableState.value = saved.copy(results = saved.results.copy(loading = false, loadingMore = false), mutationIds = emptySet())
            initialized = true
            if (!saved.results.hasLoaded && saved.radar == null) refresh()
        } else open(target)
    }
    private fun pageKey(destination: Destination): String = when (destination) {
        is Destination.Ranks -> "rank"
        Destination.Radar -> "radar"
        is Destination.Calendar -> "calendar"
        is Destination.NewSeries -> "new"
        else -> "category"
    }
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
        if (pageKey(destination) == pageKey(state.value.destination)) return
        val key = when (destination) {
            Destination.Radar -> "rank-view:radar"
            is Destination.Ranks -> "rank-view:official"
            is Destination.Calendar -> "release-view:calendar"
            is Destination.NewSeries -> "release-view:new"
            else -> return
        }
        navigator.open(destination, NavigationOrigin("discover", FocusKey("discover", key, key)))
    }
    fun open(destination: Destination) {
        val normalized = if (destination == Destination.Discover) Destination.Category() else destination
        if (initialized && state.value.destination == normalized) return
        if (initialized && pageKey(state.value.destination) != pageKey(normalized)) pages[pageKey(state.value.destination)] = state.value.copy(rankFilterOpen = false)
        initialized = true
        mutableState.update { it.copy(destination = normalized, rankFilterOpen = false, filters = emptyList(), ranks = emptyList(), calendar = null) }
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
    fun draftFilter(row: FilterRow, option: FilterOption, background: Boolean) {
        mutableState.update {
            val draft = it.rankDraft
            it.copy(rankDraft = if (background) draft.copy(backgroundSelections = mapOf(row.type to option.id), panelSelections = emptyMap())
                else draft.copy(panelSelections = mapOf(row.type to option.id), backgroundSelections = emptyMap()))
        }
    }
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
    fun radarKind(kind: RadarRankKind) { mutableState.update { it.copy(radarKind = kind) } }
    fun radarMetric(metric: RadarMetric) { mutableState.update { it.copy(radarMetric = metric) } }
    fun radarContent(kind: ContentKind) { mutableState.update { it.copy(radarContent = kind) } }
    fun refresh() = load(false)
    fun loadMore() { if (state.value.results.hasMore && !state.value.results.loading && !state.value.results.loadingMore) load(true) }
    private fun load(append: Boolean) {
        if (append && state.value.results.cursor == null) return
        job?.cancel()
        val token = ++generation
        val captured = state.value
        val context = accounts.state.value.context
        mutableState.update { it.copy(results = if (append) it.results.copy(loadingMore = true, failure = null) else CatalogUiState(loading = true)) }
        job = viewModelScope.launch {
            try {
                if (captured.destination == Destination.Radar) {
                    val radar = catalog.radar(context, forceRefresh = captured.radar != null)
                    if (generation == token && context == accounts.state.value.context) mutableState.update { it.copy(radar = radar, results = CatalogUiState()) }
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
                if (generation != token || context != accounts.state.value.context) return@launch
                mutableState.update { it.copy(results = it.results.loaded(page.page, append), filters = page.filters.ifEmpty { it.filters }, ranks = page.ranks.ifEmpty { it.ranks }, calendar = page.calendar ?: it.calendar) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (generation == token && context == accounts.state.value.context) mutableState.update { it.copy(results = it.results.copy(loading = false, loadingMore = false, failure = e.discoveryFailure())) } }
        }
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
