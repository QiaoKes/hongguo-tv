package rocks.aston.hongguotv.feature.discover

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import rocks.aston.hongguotv.core.model.*

data class SearchUiState(
    val query: String = "",
    val submittedQuery: String = "",
    val browsing: Boolean = true,
    val filtersExpanded: Boolean = false,
    val category: CategoryQuery = CategoryQuery(path = "/category/real-drama", filters = mapOf("genre" to "", "sort" to "hot_score")),
    val filters: List<FilterRow> = emptyList(),
    val history: List<String> = emptyList(),
    val discovery: SearchDiscovery? = null,
    val discoveryFailure: AppFailure? = null,
    val hotBoardId: String? = null,
    val suggestions: List<SearchSuggestion> = emptyList(),
    val suggestionsVisible: Boolean = false,
    val results: CatalogUiState = CatalogUiState(),
    val phone: PhoneInputState = PhoneInputState(),
    val phoneDialog: Boolean = false,
)

class SearchViewModel(
    private val catalog: CatalogRepository,
    private val settings: SettingsRepository,
    private val accounts: AccountRepository,
    private val phoneInput: PhoneInputRepository,
    private val navigator: Navigator,
) : ViewModel() {
    private val mutableState = MutableStateFlow(SearchUiState())
    val state = mutableState.asStateFlow()
    private var generation = 0L
    private var suggestionGeneration = 0L
    private var queryJob: Job? = null
    private var suggestionJob: Job? = null
    private var leaseJob: Job? = null
    private var active = false
    private var leaseGeneration = 0L
    private var lease: SearchLeaseOwner? = null
    private val leaseGate = Mutex()
    private var phoneContext = accounts.state.value.context
    private var initialized = false

    private data class SearchLeaseOwner(val id: String, val generation: Long, val context: RequestContext)

    init {
        viewModelScope.launch { settings.searchHistory.collect { history -> mutableState.update { it.copy(history = history) } } }
        viewModelScope.launch { phoneInput.state.collect { phone -> mutableState.update { it.copy(phone = phone) } } }
        viewModelScope.launch {
            accounts.state.map { it.context }.distinctUntilChanged().collect { context ->
                queryJob?.cancel(); cancelSuggestionRequest(); generation++
                mutableState.update { it.copy(results = CatalogUiState(), discovery = null, suggestions = emptyList(), suggestionsVisible = false) }
                if (phoneContext != context) {
                    phoneContext = context
                    closePhone()
                    if (active) startPhoneLease() else stopPhoneLease()
                }
                if (initialized) { refresh(); loadDiscovery() }
            }
        }
        viewModelScope.launch {
            phoneInput.submissions.collect { submission ->
                val captured = lease
                if (captured != null && submission.purpose == PhoneInputPurpose.SEARCH &&
                    submission.sessionId == captured.id && ownsPhoneLease(captured.generation, captured.context)) {
                    phoneInput.acknowledge(submission.id, submission.sessionId)
                    if (lease != captured || !ownsPhoneLease(captured.generation, captured.context)) return@collect
                    mutableState.update { it.copy(phoneDialog = false) }
                    edit(submission.value, suggestions = false)
                    search()
                }
            }
        }
    }

    fun initialize(initialQuery: String = "") {
        if (initialized) return
        initialized = true
        if (initialQuery.isNotBlank()) { edit(initialQuery, false); search() } else refresh()
        loadDiscovery()
    }

    fun foreground(value: Boolean) {
        if (active == value) { if (!value) closePhone(); return }
        active = value
        if (value) startPhoneLease() else { closePhone(); stopPhoneLease() }
    }

    private fun ownsPhoneLease(token: Long, context: RequestContext): Boolean =
        active && token == leaseGeneration && context == accounts.state.value.context

    private fun stopPhoneLease() {
        leaseGeneration++
        lease = null
        leaseJob?.cancel()
        leaseJob = null
    }

    private fun startPhoneLease() {
        stopPhoneLease()
        if (!active) return
        val token = leaseGeneration
        val context = accounts.state.value.context
        leaseJob = viewModelScope.launch {
            // Retire a canceled creation before replacing it, just like the persistent phone form.
            leaseGate.withLock {
                var createdId: String? = null
                try {
                    phoneInput.initialize()
                    ensureActive()
                    // Capture the bounded local capability before cancellation can discard its result.
                    withContext(NonCancellable) { createdId = phoneInput.acquireSearchLease().id }
                    ensureActive()
                    val id = requireNotNull(createdId)
                    if (!ownsPhoneLease(token, context)) return@launch
                    lease = SearchLeaseOwner(id, token, context)
                    while (isActive && ownsPhoneLease(token, context)) {
                        delay(3_000)
                        phoneInput.renewSearchLease(id)
                    }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    if (ownsPhoneLease(token, context)) mutableState.update { it.copy(phone = it.phone.copy(failure = e.discoveryFailure())) }
                } finally {
                    if (lease?.generation == token) lease = null
                    withContext(NonCancellable) { createdId?.let { phoneInput.releaseSearchLease(it) } }
                }
            }
        }
    }

    fun edit(value: String, suggestions: Boolean = true) {
        val normalized = value.take(100)
        val token = cancelSuggestionRequest()
        val enabled = suggestions && normalized.isNotBlank()
        mutableState.update { it.copy(query = normalized, suggestions = if (enabled) it.suggestions else emptyList(), suggestionsVisible = enabled && it.suggestionsVisible && it.suggestions.isNotEmpty()) }
        if (!enabled) return
        val context = accounts.state.value.context
        suggestionJob = viewModelScope.launch {
            delay(220)
            try {
                val result = catalog.suggestions(context, normalized.trim())
                publishSuggestions(token, context, normalized, result.take(10))
            } catch (e: CancellationException) { throw e } catch (_: Exception) {
                // Optional suggestions close on failure without replacing usable search results.
                publishSuggestions(token, context, normalized, emptyList())
            }
        }
    }

    private fun cancelSuggestionRequest(): Long {
        suggestionJob?.cancel()
        suggestionJob = null
        return ++suggestionGeneration
    }

    private fun publishSuggestions(token: Long, context: RequestContext, query: String, items: List<SearchSuggestion>) {
        mutableState.update {
            if (token == suggestionGeneration && context == accounts.state.value.context && it.query == query) {
                it.copy(suggestions = items, suggestionsVisible = items.isNotEmpty())
            } else it
        }
    }

    fun dismissSuggestions(): Boolean {
        val visible = state.value.suggestionsVisible
        cancelSuggestionRequest()
        mutableState.update { it.copy(suggestionsVisible = false) }
        return visible
    }

    /** Root calls before restoring a suggestion-origin modal, because opening it hid the list. */
    fun restoreSuggestionFocus(actionKey: String) {
        val key = actionKey.removePrefix("search-suggestion:")
        if (actionKey.startsWith("search-suggestion:") && state.value.suggestions.any { it.key == key }) {
            mutableState.update { it.copy(suggestionsVisible = true) }
        }
    }

    fun search(query: String = state.value.query) {
        val value = query.trim().take(100)
        if (value.isBlank()) { browse(); return }
        cancelSuggestionRequest()
        mutableState.update { it.copy(query = value, submittedQuery = value, browsing = false, suggestionsVisible = false) }
        viewModelScope.launch { try { settings.recordSearch(value) } catch (e: CancellationException) { throw e } catch (e: Exception) { mutableState.update { it.copy(discoveryFailure = e.discoveryFailure()) } } }
        refresh()
    }

    fun browse() {
        cancelSuggestionRequest()
        mutableState.update { it.copy(query = "", browsing = true, submittedQuery = "", suggestionsVisible = false) }
        refresh()
    }
    fun toggleFilters() { mutableState.update { it.copy(filtersExpanded = !it.filtersExpanded) } }
    fun chooseFilter(row: FilterRow, option: FilterOption) {
        mutableState.update { it.copy(category = selectCategory(it.category, row, option), browsing = true, submittedQuery = "") }
        refresh()
    }
    fun chooseBoard(id: String) { mutableState.update { it.copy(hotBoardId = id) } }
    fun clearHistory() { viewModelScope.launch { try { settings.clearSearchHistory() } catch (e: CancellationException) { throw e } catch (e: Exception) { mutableState.update { it.copy(discoveryFailure = e.discoveryFailure()) } } } }
    fun removeHistory(query: String) { viewModelScope.launch { try { settings.removeSearch(query) } catch (e: CancellationException) { throw e } catch (e: Exception) { mutableState.update { it.copy(discoveryFailure = e.discoveryFailure()) } } } }
    fun activateSuggestion(item: SearchSuggestion) {
        dismissSuggestions()
        when {
            item.actorId != null -> navigator.open(Destination.ActorDetail(requireNotNull(item.actorId)), NavigationOrigin("search", FocusKey("search", item.key, "search-suggestion:${item.key}")))
            item.drama != null -> item.drama?.let { navigator.open(Destination.Detail(it.seriesId, it.contentType), NavigationOrigin("search", FocusKey("search", item.key, "search-suggestion:${item.key}"))) }
            else -> search(item.name)
        }
    }
    fun activateDiscovery(item: SearchHotItem, actionKey: String) {
        val query = item.query
        if (query != null) search(query) else play(item.drama, actionKey)
    }
    fun play(drama: Drama, actionKey: String = "search-result:${drama.seriesId}") {
        if (drama.actorId != null) navigator.open(Destination.ActorDetail(requireNotNull(drama.actorId)), NavigationOrigin("search", FocusKey("search", drama.seriesId, actionKey)))
        else navigator.play(PlayIntent(drama.seriesId, drama.contentType, drama = drama, origin = NavigationOrigin("search", FocusKey("search", drama.seriesId, actionKey))))
    }
    fun detail(drama: Drama) { navigator.open(Destination.Detail(drama.seriesId, drama.contentType), NavigationOrigin("search", FocusKey("search", drama.seriesId, "search-result:${drama.seriesId}"))) }

    fun openPhone() {
        if (!active) return
        mutableState.update { it.copy(phoneDialog = true) }
        if (leaseJob?.isActive != true) startPhoneLease()
    }
    fun closePhone() {
        mutableState.update { it.copy(phoneDialog = false) }
    }
    fun reconnectPhone() { if (active) startPhoneLease() }
    fun refresh() = load(false)
    fun loadMore() { if (!state.value.results.loading && !state.value.results.loadingMore && state.value.results.hasMore) load(true) }
    private fun load(append: Boolean) {
        if (append && state.value.results.cursor == null) return
        queryJob?.cancel()
        val token = ++generation
        val context = accounts.state.value.context
        val captured = state.value
        mutableState.update { it.copy(results = if (append) it.results.copy(loadingMore = true, failure = null) else CatalogUiState(loading = true)) }
        queryJob = viewModelScope.launch {
            try {
                val page = if (captured.browsing) catalog.categories(context, captured.category, if (append) captured.results.cursor else null)
                    else catalog.search(context, captured.submittedQuery, if (append) captured.results.cursor else null)
                if (token != generation || context != accounts.state.value.context) return@launch
                mutableState.update { it.copy(results = it.results.loaded(page.page, append), filters = page.filters.ifEmpty { it.filters }) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (token == generation && context == accounts.state.value.context) mutableState.update { it.copy(results = it.results.copy(loading = false, loadingMore = false, failure = e.discoveryFailure())) } }
        }
    }
    fun retryDiscovery() = loadDiscovery()
    private fun loadDiscovery() {
        val context = accounts.state.value.context
        viewModelScope.launch {
            try {
                val value = catalog.searchDiscovery(context)
                if (context == accounts.state.value.context) mutableState.update { it.copy(discovery = value, discoveryFailure = null, hotBoardId = it.hotBoardId ?: value.boards.firstOrNull()?.id) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (context == accounts.state.value.context) mutableState.update { it.copy(discoveryFailure = e.discoveryFailure()) } }
        }
    }
    override fun onCleared() { active = false; cancelSuggestionRequest(); closePhone(); stopPhoneLease(); super.onCleared() }
}
