package rocks.aston.hongguotv.feature.discover

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import rocks.aston.hongguotv.core.designsystem.TvDialog as Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import coil3.compose.AsyncImage
import rocks.aston.hongguotv.core.designsystem.*
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.feature.R
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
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
    BackHandler(state.phoneDialog || (state.suggestionsVisible && state.suggestions.isNotEmpty())) {
        if (state.phoneDialog) viewModel.closePhone() else { viewModel.dismissSuggestions(); focus?.request("search:input") }
    }
    val list = rememberLazyListState()
    val columns = LocalTvLayout.current.catalogColumns
    val horizontal = tvDp(if (LocalTvLayout.current.viewportWidth <= 1400) 22 else 34)
    val boundary = rememberCatalogBoundary(state.results) { target, anchor ->
        val anchorRow = anchor / columns
        val anchorKey = "search-row:${state.results.items[anchorRow * columns].seriesId}"
        list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == anchorKey }?.let {
            list.scrollToItem(it.index - anchorRow + target / columns)
        }
    }
    CatalogListTail(state.results, list, "search:tail", viewModel::loadMore, state.results.items.getOrNull(((state.results.items.size - 1).coerceAtLeast(0) / columns) * columns)?.let { "search-row:${it.seriesId}" })
    var rootPosition by remember { mutableStateOf(Offset.Zero) }
    var inputBounds by remember { mutableStateOf(Rect.Zero) }
    Box(Modifier.fillMaxSize().clipToBounds().onGloballyPositioned { rootPosition = it.positionInRoot() }) {
    LazyColumn(modifier.fillMaxSize().then(boundary.modifier(state.results, columns, viewModel::loadMore)), state = list, contentPadding = PaddingValues(start = horizontal, end = horizontal, top = tvDp(12), bottom = tvDp(50))) {
        item("search:heading") {
            val wide = LocalTvLayout.current.viewportWidth > 1080
            if (wide) Row(Modifier.fillMaxWidth().padding(bottom = tvDp(22)), horizontalArrangement = Arrangement.spacedBy(tvDp(28)), verticalAlignment = Alignment.Top) {
                Text(tvText("search.title"), Modifier.weight(1f), fontSize = tvSp((LocalTvLayout.current.viewportWidth * .03f).toInt().coerceIn(28, 42)), fontWeight = FontWeight.Bold)
                SearchEditor(state, viewModel, Modifier, { inputBounds = it }, onSidebarFocus)
            } else Column(Modifier.fillMaxWidth().padding(bottom = tvDp(22))) {
                Text(tvText("search.title"), fontSize = tvSp((LocalTvLayout.current.viewportWidth * .03f).toInt().coerceIn(28, 42)), fontWeight = FontWeight.Bold)
                SearchEditor(state, viewModel, Modifier.padding(top = tvDp(16)), { inputBounds = it }, onSidebarFocus)
            }
        }
        if (state.browsing) {
            if (state.history.isNotEmpty()) {
                item("search:history") {
                Row(Modifier.fillMaxWidth().padding(bottom = tvDp(18)), horizontalArrangement = Arrangement.spacedBy(tvDp(12)), verticalAlignment = Alignment.CenterVertically) {
                    Text(tvText("search.recent"), color = Color(0xFFB7B8C5), fontSize = tvSp(14))
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(tvDp(6)), horizontalArrangement = Arrangement.spacedBy(tvDp(10))) {
                        state.history.forEach { query -> SearchPill(tvContent(query), { viewModel.search(query) }, "search-history:$query", history = true, onLongClick = { viewModel.removeHistory(query) }) }
                    }
                    SearchPill(tvText("common.clear"), viewModel::clearHistory, "search:clear-history", clear = true)
                }
                }
            }
            state.discovery?.let { discovery ->
                if (discovery.guesses.isNotEmpty()) item("search:guesses") {
                    Row(Modifier.fillMaxWidth().padding(bottom = tvDp(12)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tvDp(16))) {
                        Text(tvText("search.guesses"), color = Color(0xFFB7B8C5), fontSize = tvSp(14))
                        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(tvDp(6)), verticalArrangement = Arrangement.spacedBy(tvDp(6))) {
                            discovery.guesses.forEach { item ->
                                val key = "search-guess:${item.drama.seriesId}"
                                SearchPill(tvContent(item.query ?: item.drama.title), { viewModel.activateDiscovery(item, key) }, key)
                            }
                        }
                    }
                }
                if (discovery.boards.isNotEmpty()) {
                    item("search:boards") {
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = tvDp(8)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tvDp(8))) {
                        Text(tvText("search.discovery"), Modifier.padding(end = tvDp(8)), color = Color(0xFFB7B8C5), fontSize = tvSp(14))
                        discovery.boards.forEach { board -> SearchPill(tvText(if (board.id == "comic") "search.hotComic" else "search.hotShort"), { viewModel.chooseBoard(board.id) }, "search-board:${board.id}", selected = state.hotBoardId == board.id) }
                    }
                    }
                    val board = discovery.boards.firstOrNull { it.id == state.hotBoardId } ?: discovery.boards.first()
                    item("search:hot:${board.id}") { SearchHotItems(board, viewModel::activateDiscovery) }
                }
            }
            item("search:filters") {
                val summary = filterSummary(state.filters, state.category.filters)
                Column(Modifier.fillMaxWidth().drawBehind {
                    val color = Color.White.copy(alpha = .09f)
                    drawLine(color, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx())
                    drawLine(color, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
                }.padding(top = tvDp(if (state.filtersExpanded) 14 else 5), bottom = tvDp(if (state.filtersExpanded) 4 else 5))) {
                    Row(Modifier.fillMaxWidth().heightIn(min = tvDp(42)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tvDp(16))) {
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            Text(tvText("search.filter"), color = Color(0xFFA7A7B1), fontSize = tvSp(14))
                            Text(summary, fontSize = tvSp(14), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        SearchAction(tvText(if (state.filtersExpanded) "search.collapseFilter" else "search.expandFilter"), viewModel::toggleFilters, "search:filters", height = 36, font = 14)
                    }
                    if (state.filtersExpanded) FilterRows(state.filters, state.category.filters, viewModel::chooseFilter, "search-filter")
                }
            }
        }
        item("search:results-heading") {
            Row(Modifier.padding(top = tvDp(22), bottom = tvDp(14)), horizontalArrangement = Arrangement.spacedBy(tvDp(12)), verticalAlignment = Alignment.Bottom) {
                Text(if (state.browsing) filterSummary(state.filters, state.category.filters) else tvText("ui.loadedSearchPrefix", "query" to state.submittedQuery), Modifier.weight(1f, fill = false), fontSize = tvSp(20), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(tvText("ui.loadedCount", "count" to state.results.items.size), color = Color(0xFF9697A3), fontSize = tvSp(13), maxLines = 1)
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
            page.items.isEmpty() && page.hasMore && page.failure == null -> item("search:loading") { TvLoading(Modifier.height(tvDp(190))) }
            page.items.isEmpty() -> item("search:empty") { TvEmpty(modifier = Modifier.height(tvDp(190))) }
            else -> items(page.items.chunked(columns), key = { "search-row:${it.first().seriesId}" }) { row ->
                Row(Modifier.fillMaxWidth().padding(top = tvDp(10), bottom = tvDp(16)), horizontalArrangement = Arrangement.spacedBy(tvDp(20))) {
                    row.forEachIndexed { index, drama ->
                        key(drama.seriesId) {
                            TvPosterCard(drama, { viewModel.play(drama) }, Modifier.weight(1f).onPreviewKeyEvent { event ->
                                if (index == 0 && event.type == KeyEventType.KeyDown && event.key == Key.DirectionLeft) { onSidebarFocus(); true } else false
                            }.onFocusChanged { if (!it.isFocused) boundary.blurred("search-result:${drama.seriesId}") }, focusKey = "search-result:${drama.seriesId}", onFocused = { boundary.focused("search-result:${drama.seriesId}") }, style = TvPosterStyle.SEARCH)
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        if (page.hasLoaded) item("search:tail") {
            if (page.loadingMore) Text(tvText("common.loadingShort"), color = HongguoColors.Muted, fontSize = tvSp(16))
            else if (page.failure != null) TvButton(tvText("common.retry"), viewModel::loadMore, focusKey = "search-result:retry")
            else Spacer(Modifier.height(1.dp))
        }
    }
    if (state.suggestionsVisible && state.suggestions.isNotEmpty() && inputBounds.width > 0) {
        val density = LocalDensity.current
        val gap = with(density) { tvDp(8).toPx() }
        val config = LocalConfiguration.current
        SearchSuggestions(state.suggestions.take(10), viewModel::activateSuggestion, Modifier.offset {
            IntOffset((inputBounds.left - rootPosition.x).roundToInt(), (inputBounds.bottom - rootPosition.y + gap).roundToInt())
        }.width(tvDp(minOf(410, (LocalTvLayout.current.viewportWidth * .78f).toInt()))).heightIn(max = tvDp(minOf(390, (config.screenHeightDp * .6f).toInt()))))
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchEditor(state: SearchUiState, viewModel: SearchViewModel, modifier: Modifier, onInputBounds: (Rect) -> Unit, onSidebarFocus: () -> Unit) {
    DisposableEffect(Unit) { onDispose { onInputBounds(Rect.Zero) } }
    val focus = LocalTvFocusRegistry.current
    FlowRow(modifier.onPreviewKeyEvent { event ->
        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp && focus?.lastKey("search") == "search:phone") {
            focus.request("search:input"); true
        } else false
    }, horizontalArrangement = Arrangement.spacedBy(tvDp(10)), verticalArrangement = Arrangement.spacedBy(tvDp(10))) {
        var focused by remember { mutableStateOf(false) }
        val placeholder = tvText("search.placeholder")
        val inputLabel = tvText("search.inputLabel")
        val shape = RoundedCornerShape(tvDp(10))
        BasicTextField(
            value = state.query, onValueChange = { viewModel.edit(it.take(100)) },
            modifier = Modifier.width(tvDp(260)).height(tvDp(48)).onGloballyPositioned { onInputBounds(it.boundsInRoot()) }.tvFocus("search:input")
                .onFocusChanged { focused = it.isFocused }.semantics { contentDescription = inputLabel }
                .background(Color(0xFF191A21), shape).border(if (focused) 3.dp else 1.dp, if (focused) HongguoColors.Accent else Color(0xFF464754), shape)
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) false else when (event.key) {
                        Key.DirectionDown -> {
                            // Text editing consumes vertical keys unless the TV route handles them first.
                            val suggestion = state.suggestions.firstOrNull().takeIf { state.suggestionsVisible }
                            focus?.request(suggestion?.let { "search-suggestion:${it.key}" } ?: "search:phone")
                            true
                        }
                        Key.DirectionUp -> { onSidebarFocus(); true }
                        else -> false
                    }
                }.padding(horizontal = tvDp(16)),
            textStyle = TextStyle(color = Color.White, fontSize = tvSp(16)), singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { viewModel.search() }),
            decorationBox = { input -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) { if (state.query.isBlank()) Text(placeholder, color = Color(0xFF797B88), fontSize = tvSp(16)); input() } },
        )
        SearchAction(tvText("search.scanInput"), viewModel::openPhone, "search:phone", icon = R.drawable.discover_ic_scan)
        if (!state.browsing) SearchAction(tvText("search.browseByCategory"), viewModel::browse, "search:browse")
    }
}

@Composable
internal fun SearchAction(text: String, onClick: () -> Unit, key: String, height: Int = 48, font: Int = 16, icon: Int? = null) {
    val shape = RoundedCornerShape(tvDp(if (height == 36) 9 else 10))
    Button(onClick, Modifier.heightIn(min = tvDp(height)).tvFocus(key).width(IntrinsicSize.Max).height(IntrinsicSize.Min), contentPadding = PaddingValues(horizontal = tvDp(if (height == 36) 14 else 22)),
        shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = Color(0xFF252631), contentColor = Color(0xFFD9D9E1), focusedContainerColor = if (height == 36) Color(0xFFB33350) else HongguoColors.Accent, focusedContentColor = Color.White),
        border = ButtonDefaults.border(border = Border(BorderStroke(1.dp, Color(0xFF454652)), shape = shape), focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = shape)),
    ) {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) Image(painterResource(icon), null, Modifier.size(tvDp(22)), colorFilter = ColorFilter.tint(Color.White))
            Text(text, Modifier.padding(start = if (icon == null) 0.dp else tvDp(8)), fontSize = tvSp(font), maxLines = 1)
        }
    }
}

@Composable
internal fun SearchPill(text: String, onClick: () -> Unit, key: String, history: Boolean = false, clear: Boolean = false, selected: Boolean = false, onLongClick: (() -> Unit)? = null) {
    val shape = RoundedCornerShape(tvDp(if (history) 19 else 8))
    Button(onClick = onClick, onLongClick = onLongClick, modifier = Modifier.widthIn(max = tvDp(if (history) 240 else LocalTvLayout.current.viewportWidth)).heightIn(min = tvDp(if (history || clear) 38 else 34)).tvFocus(key).semantics { this.selected = selected }.width(IntrinsicSize.Max).height(IntrinsicSize.Min),
        contentPadding = PaddingValues(horizontal = tvDp(if (history) 16 else 12), vertical = tvDp(if (history || clear) 0 else 5)),
        shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = when { clear -> Color.Transparent; selected -> Color(0xFF35202B); history -> Color(0xFF252631); else -> Color(0xFF20212B) }, contentColor = when { clear -> Color(0xFF9B9CA9); selected -> Color(0xFFFFB1C2); history -> Color(0xFFC6C7D2); else -> Color(0xFFD6D7DF) }, focusedContainerColor = if (history) Color(0xFFB33350) else Color(0xFF44303C), focusedContentColor = Color.White),
        border = ButtonDefaults.border(border = Border(BorderStroke(if (history || clear) 0.dp else 1.dp, if (selected) Color(0xFF915165) else Color(0xFF383A47)), shape = shape), focusedBorder = Border(BorderStroke(if (history) 3.dp else 2.dp, Color.White), shape = shape)),
    ) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text, fontSize = tvSp(14), maxLines = 1, overflow = TextOverflow.Ellipsis) } }
}

@Composable
private fun SearchSuggestions(items: List<SearchSuggestion>, onActivate: (SearchSuggestion) -> Unit, modifier: Modifier) {
    val shape = RoundedCornerShape(tvDp(10))
    val focus = LocalTvFocusRegistry.current
    LazyColumn(modifier.background(Color(0xFF1A1B23), shape).border(1.dp, Color(0xFF3B3D4A), shape), contentPadding = PaddingValues(horizontal = tvDp(6), vertical = tvDp(10)), verticalArrangement = Arrangement.spacedBy(tvDp(2))) {
        items(items, key = { it.key }) { suggestion ->
            val kind = when { suggestion.actorId != null -> tvText("search.suggestionActor"); suggestion.drama?.contentType == "1003" -> tvText("search.suggestionAlbum"); suggestion.drama != null -> tvText("search.suggestionDrama"); else -> tvText("search.suggestionKeyword") }
            val rowShape = RoundedCornerShape(tvDp(7))
            Button({ onActivate(suggestion) }, Modifier.fillMaxWidth().heightIn(min = tvDp(48)).tvFocus("search-suggestion:${suggestion.key}").onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp && items.first().key == suggestion.key) { focus?.request("search:input"); true } else false
            }, contentPadding = PaddingValues(horizontal = tvDp(10), vertical = tvDp(6)),
                shape = ButtonDefaults.shape(rowShape), scale = ButtonDefaults.scale(focusedScale = 1f), colors = ButtonDefaults.colors(containerColor = Color.Transparent, contentColor = Color(0xFFF5F5F7), focusedContainerColor = Color(0xFF30313D), focusedContentColor = Color.White),
                border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = rowShape)),
            ) {
                if (!suggestion.drama?.cover.isNullOrBlank()) AsyncImage(suggestion.drama?.cover, null, Modifier.width(tvDp(30)).height(tvDp(40)).clip(RoundedCornerShape(tvDp(4))).background(Color(0xFF2D2E36)), contentScale = ContentScale.Crop)
                else Box(Modifier.size(tvDp(34)).background(Color(0xFF2A2B34), CircleShape), contentAlignment = Alignment.Center) {
                    Image(painterResource(if (suggestion.kind == SuggestionKind.ACTOR) R.drawable.discover_ic_actor else R.drawable.discover_ic_search), null, Modifier.size(tvDp(20)), colorFilter = ColorFilter.tint(Color(0xFFC1C3CE)))
                }
                Column(Modifier.weight(1f).padding(start = tvDp(10)), verticalArrangement = Arrangement.spacedBy(tvDp(3))) {
                    Text(tvContent(suggestion.name), fontSize = tvSp(15), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    suggestion.description?.takeIf { it.isNotBlank() }?.let { Text(tvContent(it), color = Color(0xFF9B9CA8), fontSize = tvSp(12), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                Text(kind, Modifier.padding(start = tvDp(10)), color = Color(0xFF8F91A0), fontSize = tvSp(11), maxLines = 1)
            }
        }
    }
}

/** Accepted discovery results wrap into two TV columns, retaining score and exact card origin. */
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
    Column {
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth().heightIn(min = tvDp(43)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tvDp(17))) {
                Text(optionLabel(row.type, row.label, heading = true), Modifier.width(tvDp(54)), fontSize = tvSp(14), color = Color(0xFF8E8F9C), fontWeight = FontWeight.Medium)
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(tvDp(6)), horizontalArrangement = Arrangement.spacedBy(tvDp(14))) {
                    (if (row.options.none { it.id.isEmpty() }) listOf(FilterOption("", tvText("common.all"))) + row.options else row.options).forEach { option ->
                        SearchFilter(optionLabel(option.id, option.label), selections[row.type]?.let { it == option.id } ?: option.selected, { onChoose(row, option) }, "$zone:${row.type}:${option.id}")
                    }
                }
            }
        }
    }
}

@Composable
private fun filterSummary(rows: List<FilterRow>, selections: Map<String, String>): String = rows.mapNotNull { row ->
    row.options.firstOrNull { it.id == selections[row.type] }?.let { optionLabel(it.id, it.label) }
}.joinToString(" · ").ifBlank { tvText("ui.allDrama") }

@Composable
private fun SearchFilter(text: String, selected: Boolean, onClick: () -> Unit, key: String) {
    val shape = RoundedCornerShape(tvDp(17))
    Button(onClick, Modifier.heightIn(min = tvDp(32)).tvFocus(key).semantics { this.selected = selected }.width(IntrinsicSize.Max).height(IntrinsicSize.Min), contentPadding = PaddingValues(horizontal = tvDp(11)),
        shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f), colors = ButtonDefaults.colors(containerColor = if (selected) HongguoColors.Accent else Color.Transparent, contentColor = if (selected) Color.White else Color(0xFFAAAAB5), focusedContainerColor = if (selected) HongguoColors.Accent else Color.Transparent, focusedContentColor = Color.White),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = shape)),
    ) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text, fontSize = tvSp(14), maxLines = 1) } }
}

@Composable
internal fun CatalogResults(state: CatalogUiState, onPlay: (Drama) -> Unit, onRetry: () -> Unit, onMore: () -> Unit, modifier: Modifier, zone: String, onSidebarFocus: () -> Unit, style: TvPosterStyle = TvPosterStyle.SEARCH) {
    val grid = rememberLazyGridState()
    val columns = LocalTvLayout.current.catalogColumns
    val boundary = rememberCatalogBoundary(state) { target, _ -> grid.scrollToItem(target) }
    CatalogEmptyContinuation(state, onMore)
    Column(modifier) {
        when {
            state.loading && state.items.isEmpty() -> TvLoading()
            state.failure != null && !state.hasLoaded -> TvError(state.failure, onRetry)
            state.items.isEmpty() && state.hasMore && state.failure == null -> TvLoading()
            state.items.isEmpty() -> TvEmpty(tvText("common.empty"))
            else -> {
                TvPosterGrid(state.items, onPlay, Modifier.weight(1f).then(boundary.modifier(state, columns, onMore)), state = grid, focusZone = zone, onFocused = { boundary.focused("$zone:${it.seriesId}") }, onSidebarFocus = onSidebarFocus, onLoadMore = { if (state.hasMore && state.failure == null) onMore() }, style = style)
            }
        }
        if (state.hasLoaded) {
            if (state.loadingMore) Text(tvText("common.loadingShort"), color = HongguoColors.Muted, fontSize = tvSp(16))
            else if (state.failure != null) TvButton(tvText("common.retry"), onMore, focusKey = "$zone:retry")
        }
    }
}
