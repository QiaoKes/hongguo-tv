package rocks.aston.hongguotv.feature.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import rocks.aston.hongguotv.core.model.*

data class ActorUiState(val actorId: String = "", val actor: Actor? = null, val works: List<Drama> = emptyList(), val cursor: PageCursor? = null, val hasMore: Boolean = false, val loading: Boolean = false, val loadingMore: Boolean = false, val failure: AppFailure? = null)
class ActorViewModel(private val actors: ActorRepository, private val accounts: AccountRepository, private val navigator: Navigator) : ViewModel() {
    private val mutableState = MutableStateFlow(ActorUiState())
    val state = mutableState.asStateFlow()
    private var job: Job? = null
    private var generation = 0L
    private var open = false
    init { viewModelScope.launch { accounts.state.map { it.context }.distinctUntilChanged().collect { if (open) load(false) } } }
    fun open(actorId: String) { if (open && state.value.actorId == actorId) return; open = true; mutableState.value = ActorUiState(actorId); load(false) }
    fun close() { open = false; generation++; job?.cancel() }
    fun retry() = load(false)
    fun loadMore() { if (state.value.hasMore && !state.value.loadingMore && !state.value.loading) load(true) }
    private fun load(append: Boolean) {
        job?.cancel()
        val context = accounts.state.value.context
        val captured = state.value
        val token = ++generation
        mutableState.update { if (append) it.copy(loadingMore = true, failure = null) else ActorUiState(actorId = it.actorId, loading = true) }
        job = viewModelScope.launch {
            try {
                val result = actors.works(context, captured.actorId, if (append) captured.cursor else null)
                if (token != generation || context != accounts.state.value.context || !open) return@launch
                mutableState.update { it.copy(actor = result.actor, works = ((if (append) it.works else emptyList()) + result.works.items).distinctBy { drama -> drama.seriesId }, cursor = result.works.nextCursor, hasMore = result.works.hasMore, loading = false, loadingMore = false) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (token == generation && context == accounts.state.value.context && open) mutableState.update { it.copy(loading = false, loadingMore = false, failure = e.detailFailure()) } }
        }
    }
    fun detail(drama: Drama) { navigator.open(Destination.Detail(drama.seriesId, drama.contentType), NavigationOrigin("actor:${state.value.actorId}", FocusKey("actor:${state.value.actorId}", drama.seriesId, "actor-result:${drama.seriesId}"))) }
    fun play(drama: Drama) { navigator.play(PlayIntent(drama.seriesId, drama.contentType, drama = drama, origin = NavigationOrigin("actor:${state.value.actorId}", FocusKey("actor:${state.value.actorId}", drama.seriesId, "actor-result:${drama.seriesId}")))) }
}
