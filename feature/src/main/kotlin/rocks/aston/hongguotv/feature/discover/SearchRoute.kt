package rocks.aston.hongguotv.feature.discover

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.distinctUntilChanged
import rocks.aston.hongguotv.core.designsystem.*
import rocks.aston.hongguotv.core.model.*

@Composable
fun SearchRoute(viewModel: SearchViewModel, modifier: Modifier = Modifier, onSidebarFocus: () -> Unit = {}, active: Boolean = true) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    val focus = LocalTvFocusRegistry.current
    LaunchedEffect(viewModel) { viewModel.initialize() }
    DisposableEffect(viewModel, owner, active) {
        fun syncForeground() { viewModel.foreground(active && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
        val observer = LifecycleEventObserver { _, _ -> syncForeground() }
        owner.lifecycle.addObserver(observer)
        syncForeground()
        onDispose { owner.lifecycle.removeObserver(observer); viewModel.foreground(false) }
    }
    BackHandler(state.phoneDialog || state.suggestionsVisible) {
        if (state.phoneDialog) viewModel.closePhone() else { viewModel.dismissSuggestions(); focus?.request("search:input") }
    }
    val list = rememberLazyListState()
    val columns = LocalTvLayout.current.catalogColumns
    val horizontal = tvDp(if (LocalTvLayout.current.viewportWidth <= 1400) 22 else 34)
    LaunchedEffect(list, state.results.hasMore, state.results.loadingMore, state.results.failure, state.results.items.size) {
        if (state.results.hasMore && !state.results.loadingMore && state.results.failure == null) {
            snapshotFlow { list.layoutInfo.visibleItemsInfo.any { it.key == "search:tail" } }.distinctUntilChanged()
                .collect { visible -> if (visible) viewModel.loadMore() }
        }
    }
    LazyColumn(modifier.fillMaxSize().focusGroup(), state = list, contentPadding = PaddingValues(start = horizontal, end = horizontal, top = tvDp(12), bottom = tvDp(50))) {
        item("search:heading") { TvPageHeader(tvText("search.title")) }
        item("search:editor") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(tvDp(12))) {
            var focused by remember { mutableStateOf(false) }
            val placeholder = tvText("search.placeholder")
            BasicTextField(
                value = state.query,
                onValueChange = { viewModel.edit(it) },
                modifier = Modifier.weight(1f).heightIn(min = tvDp(48)).tvFocus("search:input")
                    .onFocusChanged { focused = it.isFocused }
                    .border(if (focused) 2.dp else 1.dp, if (focused) Color.White else HongguoColors.Muted, RoundedCornerShape(tvDp(12)))
                    .padding(tvDp(12)).onPreviewKeyEvent {
                        if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionDown) {
                            focus?.request(if (state.suggestionsVisible && state.suggestions.isNotEmpty()) "search-suggestion:${state.suggestions.first().key}" else "search:submit"); true
                        } else false
                    },
                textStyle = TextStyle(color = HongguoColors.Text, fontSize = tvSp(20)),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { viewModel.search() }),
                decorationBox = { input -> if (state.query.isBlank()) Text(placeholder, color = HongguoColors.Muted, fontSize = tvSp(20)); input() },
            )
            TvButton(tvText("common.search"), { viewModel.search() }, focusKey = "search:submit")
            TvButton(tvText("search.scanInput"), viewModel::openPhone, focusKey = "search:phone")
            if (!state.browsing) TvButton(tvText("search.browseByCategory"), viewModel::browse, focusKey = "search:browse")
        }
        }
        if (state.suggestionsVisible && state.suggestions.isNotEmpty()) {
            item("search:suggestions") {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = tvDp(230)).padding(vertical = tvDp(8)).background(HongguoColors.Surface)) {
                items(state.suggestions, key = { it.key }) { suggestion ->
                    val kind = when { suggestion.actorId != null -> tvText("search.suggestionActor"); suggestion.drama?.contentType == "1003" -> tvText("search.suggestionAlbum"); suggestion.drama != null -> tvText("search.suggestionDrama"); else -> tvText("search.suggestionKeyword") }
                    TvButton("$kind · ${tvContent(suggestion.name)}", { viewModel.activateSuggestion(suggestion) }, Modifier.fillMaxWidth().padding(tvDp(4)), focusKey = "search-suggestion:${suggestion.key}")
                }
            }
            }
        }
        if (state.browsing && !state.suggestionsVisible) {
            if (state.history.isNotEmpty()) {
                item("search:history") {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = tvDp(12)), horizontalArrangement = Arrangement.spacedBy(tvDp(6))) {
                    Text(tvText("search.recent"), Modifier.padding(tvDp(10)), fontSize = tvSp(16))
                    state.history.forEach { query -> TvButton(tvContent(query), { viewModel.search(query) }, onLongClick = { viewModel.removeHistory(query) }, focusKey = "search-history:$query") }
                    TvButton(tvText("common.clear"), viewModel::clearHistory, focusKey = "search:clear-history")
                }
                }
            }
            state.discovery?.let { discovery ->
                if (discovery.guesses.isNotEmpty()) item("search:guesses") {
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = tvDp(8)), horizontalArrangement = Arrangement.spacedBy(tvDp(6))) {
                    Text(tvText("search.guesses"), Modifier.padding(tvDp(10)), fontSize = tvSp(16))
                    discovery.guesses.forEach { item ->
                        val key = "search-guess:${item.drama.seriesId}"
                        TvButton(tvContent(item.query ?: item.drama.title), { viewModel.activateDiscovery(item, key) }, focusKey = key)
                    }
                    }
                }
                if (discovery.boards.isNotEmpty()) {
                    item("search:boards") {
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = tvDp(8))) {
                        Text(tvText("search.discovery"), Modifier.padding(end = tvDp(16), top = tvDp(10)), color = HongguoColors.Muted, fontSize = tvSp(14))
                        discovery.boards.forEach { board -> TvChip(tvText(if (board.id == "comic") "search.hotComic" else "search.hotShort"), state.hotBoardId == board.id, { viewModel.chooseBoard(board.id) }, focusKey = "search-board:${board.id}") }
                    }
                    }
                    val board = discovery.boards.firstOrNull { it.id == state.hotBoardId } ?: discovery.boards.first()
                    item("search:hot:${board.id}") { SearchHotItems(board, viewModel::activateDiscovery) }
                }
            }
            item("search:filters") {
            Row(Modifier.padding(top = tvDp(10))) {
                TvButton(tvText(if (state.filtersExpanded) "search.collapseFilter" else "search.expandFilter"), viewModel::toggleFilters, focusKey = "search:filters")
                Text(tvText("ui.loadedCount", "count" to state.results.items.size), Modifier.padding(tvDp(12)), color = HongguoColors.Muted, fontSize = tvSp(16))
            }
            if (state.filtersExpanded) FilterRows(state.filters, state.category.filters, viewModel::chooseFilter, "search-filter")
            }
        }
        state.discoveryFailure?.let { failure ->
            item("search:discovery-error") {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(failure.message, Modifier.weight(1f), color = HongguoColors.Muted, fontSize = tvSp(14))
                TvButton(tvText("common.retry"), viewModel::retryDiscovery, focusKey = "search:retry-discovery")
            }
            }
        }
        val page = state.results
        when {
            page.loading && page.items.isEmpty() -> item("search:loading") { TvLoading(Modifier.height(tvDp(190))) }
            page.failure != null && !page.hasLoaded -> item("search:error") { TvError(page.failure, viewModel::refresh, Modifier.height(tvDp(190))) }
            page.items.isEmpty() -> item("search:empty") { TvEmpty(modifier = Modifier.height(tvDp(190))) }
            else -> items(page.items.chunked(columns), key = { "search-row:${it.first().seriesId}" }) { row ->
                Row(Modifier.fillMaxWidth().padding(top = tvDp(10), bottom = tvDp(16)), horizontalArrangement = Arrangement.spacedBy(tvDp(20))) {
                    row.forEachIndexed { index, drama ->
                        key(drama.seriesId) {
                            TvPosterCard(drama, { viewModel.play(drama) }, Modifier.weight(1f).onPreviewKeyEvent { event ->
                                if (index == 0 && event.type == KeyEventType.KeyDown && event.key == Key.DirectionLeft) { onSidebarFocus(); true } else false
                            }, focusKey = "search-result:${drama.seriesId}", style = TvPosterStyle.SEARCH)
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        if (page.hasLoaded) item("search:tail") {
            if (page.loadingMore) Text(tvText("common.loadingShort"), color = HongguoColors.Muted, fontSize = tvSp(16))
            else if (page.failure != null) TvButton(tvText("common.retry"), viewModel::loadMore, focusKey = "search-result:retry")
            else if (page.hasMore) TvButton(tvText("content.loadMore"), viewModel::loadMore, focusKey = "search-result:more")
        }
    }
    if (state.phoneDialog) Dialog(onDismissRequest = viewModel::closePhone) {
        Column(Modifier.width(tvDp(520)).background(HongguoColors.Surface, RoundedCornerShape(tvDp(18))).padding(tvDp(24)), verticalArrangement = Arrangement.spacedBy(tvDp(16))) {
            Text(tvText("search.scanInput"), fontSize = tvSp(26))
            val qr = state.phone.bookmark?.qr
            if (!qr.isNullOrBlank()) AsyncImage(qr, tvText("search.scanInput"), Modifier.size(tvDp(260)).background(Color.White))
            else if (state.phone.failure == null) Text(tvText("ui.scanCreating"), color = HongguoColors.Muted, fontSize = tvSp(16))
            state.phone.bookmark?.let { Text(it.url, fontSize = tvSp(16)) }
            TvButton(tvText("ui.phoneSearchReconnect"), viewModel::reconnectPhone, focusKey = "search-phone:refresh")
            state.phone.failure?.let { Text(it.message, color = HongguoColors.Accent) }
            TvButton(tvText("common.close"), viewModel::closePhone, focusKey = "search-phone:close")
        }
    }
}

/** Six bounded discovery results wrap into two TV columns, retaining score and exact card origin. */
@Composable
internal fun SearchHotItems(board: SearchHotBoard, onActivate: (SearchHotItem, String) -> Unit) {
    val columns = if (LocalTvLayout.current.viewportWidth <= 600) 1 else 2
    Column(Modifier.fillMaxWidth().padding(top = tvDp(8), bottom = tvDp(16)), verticalArrangement = Arrangement.spacedBy(tvDp(8))) {
        board.items.chunked(columns).forEachIndexed { rowIndex, row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(tvDp(8))) {
                row.forEachIndexed { column, item ->
                    key(board.id, item.drama.seriesId) {
                        val actionKey = "search-hot:${board.id}:${item.drama.seriesId}"
                        val index = rowIndex * columns + column
                        val shape = RoundedCornerShape(tvDp(8))
                        Button(
                            { onActivate(item, actionKey) },
                            Modifier.weight(1f).heightIn(min = tvDp(42)).tvFocus(actionKey),
                            shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
                            contentPadding = PaddingValues(horizontal = tvDp(12), vertical = tvDp(8)),
                            colors = ButtonDefaults.colors(containerColor = Color(0xFF1B1C25), contentColor = HongguoColors.Text, focusedContainerColor = Color(0xFF44303C), focusedContentColor = Color.White),
                            border = ButtonDefaults.border(border = Border(BorderStroke(1.dp, Color(0xFF30313D)), shape = shape), focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = shape)),
                        ) {
                            BoxWithConstraints(Modifier.fillMaxWidth()) {
                                val scoreWidth = maxWidth * .42f
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("${item.position ?: index + 1}", Modifier.width(tvDp(24)), color = if (index < 3) Color(0xFFFF91AC) else Color(0xFFA6A7B7), fontSize = tvSp(16), fontWeight = FontWeight.Bold)
                                    Text(tvContent(item.drama.title), Modifier.weight(1f), fontSize = tvSp(15), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    item.score?.takeIf { it.isNotBlank() }?.let { Text(tvContent(it), Modifier.widthIn(max = scoreWidth).padding(start = tvDp(10)), color = Color(0xFF9597A8), fontSize = tvSp(12), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                }
                            }
                        }
                    }
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
internal fun FilterRows(rows: List<FilterRow>, selections: Map<String, String>, onChoose: (FilterRow, FilterOption) -> Unit, zone: String) {
    Column(Modifier.heightIn(max = tvDp(240)).verticalScroll(rememberScrollState())) {
        rows.forEach { row ->
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = tvDp(2)), horizontalArrangement = Arrangement.spacedBy(tvDp(4))) {
                Text(optionLabel(row.type, row.label, heading = true), Modifier.width(tvDp(70)).padding(top = tvDp(10)), fontSize = tvSp(16), color = HongguoColors.Muted)
                (if (row.options.none { it.id.isEmpty() }) listOf(FilterOption("", tvText("common.all"))) + row.options else row.options).forEach { option -> TvChip(optionLabel(option.id, option.label), selections[row.type]?.let { it == option.id } ?: option.selected, { onChoose(row, option) }, focusKey = "$zone:${row.type}:${option.id}") }
            }
        }
    }
}

@Composable
internal fun CatalogResults(state: CatalogUiState, onPlay: (Drama) -> Unit, onRetry: () -> Unit, onMore: () -> Unit, modifier: Modifier, zone: String, onSidebarFocus: () -> Unit, style: TvPosterStyle = TvPosterStyle.SEARCH) {
    Column(modifier) {
        when {
            state.loading && state.items.isEmpty() -> TvLoading()
            state.failure != null && !state.hasLoaded -> TvError(state.failure, onRetry)
            state.items.isEmpty() -> TvEmpty(tvText("common.empty"))
            else -> {
                TvPosterGrid(state.items, onPlay, Modifier.weight(1f), focusZone = zone, onSidebarFocus = onSidebarFocus, onLoadMore = { if (state.hasMore && state.failure == null) onMore() }, style = style)
            }
        }
        if (state.hasLoaded) {
            if (state.loadingMore) Text(tvText("common.loadingShort"), color = HongguoColors.Muted, fontSize = tvSp(16))
            else if (state.failure != null) TvButton(tvText("common.retry"), onMore, focusKey = "$zone:retry")
            else if (state.hasMore) TvButton(tvText("content.loadMore"), onMore, focusKey = "$zone:more")
        }
    }
}
