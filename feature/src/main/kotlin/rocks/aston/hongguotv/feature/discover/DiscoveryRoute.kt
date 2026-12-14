package rocks.aston.hongguotv.feature.discover

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import rocks.aston.hongguotv.core.designsystem.TvDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import rocks.aston.hongguotv.core.designsystem.*
import rocks.aston.hongguotv.core.model.*
import java.util.Locale
import java.time.ZoneId
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
fun DiscoveryRoute(viewModel: DiscoveryViewModel, destination: Destination, modifier: Modifier = Modifier, onSidebarFocus: () -> Unit = {}) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val pendingModeFocus by viewModel.pendingModeFocus.collectAsStateWithLifecycle()
    val pageKey = discoveryPageKey(destination)
    DisposableEffect(viewModel, pageKey) {
        val owner = viewModel.attachModeRoute(destination)
        onDispose { viewModel.detachModeRoute(owner) }
    }
    val routeModeFocus = pendingModeFocus?.takeIf { it.pageKey == pageKey }
    DisposableEffect(viewModel, routeModeFocus) {
        onDispose { routeModeFocus?.let(viewModel::cancelModeFocus) }
    }
    LaunchedEffect(viewModel, destination) { viewModel.enter(destination) }
    BackHandler(pageKey == discoveryPageKey(state.destination) && state.rankFilterOpen) { viewModel.closeRankFilters(false) }
    val compact = LocalTvLayout.current.viewportWidth <= 1400
    val pageModifier = modifier.fillMaxSize().padding(horizontal = tvDp(if (compact) 22 else 34))
    // A retained VM enters in an effect. Never mount its previous mode inside a new
    // SaveableStateProvider: it could consume the new page's pending focus first.
    if (pageKey == discoveryPageKey(state.destination)) when (val target = state.destination) {
        is Destination.Ranks -> RankedWorkspace(state, viewModel, pageModifier, routeModeFocus)
        is Destination.NewSeries -> NewSeriesWorkspace(state, viewModel, pageModifier, onSidebarFocus, routeModeFocus)
        is Destination.Calendar -> PublicationWorkspace(state, viewModel, pageModifier, routeModeFocus)
        Destination.Radar -> RadarWorkspace(state, viewModel, pageModifier, routeModeFocus)
        else -> Column(pageModifier.padding(top = tvDp(12), bottom = tvDp(50))) {
            TvPageHeader(tvText("search.title"))
            if (target is Destination.Category) FilterRows(state.filters, target.query.filters, viewModel::selectCategory, "category-filter")
            CatalogResults(state.results, viewModel::play, viewModel::refresh, viewModel::loadMore, Modifier.weight(1f), "category-result", onSidebarFocus)
        }
    }
    if (pageKey == discoveryPageKey(state.destination) && state.rankFilterOpen) {
        val config = LocalConfiguration.current
        Dialog(onDismissRequest = { viewModel.closeRankFilters(false) }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Column(Modifier.width(tvDp(minOf(760, (config.screenWidthDp * .94f).toInt()))).heightIn(max = tvDp((config.screenHeightDp * .88f).toInt())).background(Color(0xFF24252E), RoundedCornerShape(tvDp(15))).padding(tvDp(22))) {
                Row(Modifier.fillMaxWidth().padding(bottom = tvDp(14)), verticalAlignment = Alignment.CenterVertically) {
                    Text(tvText("rank.filterTitle"), Modifier.weight(1f), fontSize = tvSp(24), fontWeight = FontWeight.Bold)
                    TvButton(tvText("common.close"), { viewModel.closeRankFilters(false) }, focusKey = "rank-filter:close")
                }
                LazyVerticalGrid(columns = GridCells.Fixed(3), modifier = Modifier.weight(1f, fill = false), contentPadding = PaddingValues(tvDp(3)), horizontalArrangement = Arrangement.spacedBy(tvDp(10)), verticalArrangement = Arrangement.spacedBy(tvDp(10))) {
                    state.ranks.forEach { group ->
                        item(key = "group:${group.id}", span = { GridItemSpan(maxLineSpan) }) {
                            Text(optionLabel(group.id, group.label), Modifier.padding(top = tvDp(8)), color = Color(0xFFF58CA2), fontSize = tvSp(16))
                        }
                        group.children.forEach { child ->
                            val childSelected = state.rankDraft.rankId == group.id && state.rankDraft.subRankId == child.id
                            item(key = "child:${group.id}:${child.id}") {
                                RankFilterOption(optionLabel(child.id, child.label), childSelected && state.rankDraft.panelSelections.isEmpty() && state.rankDraft.backgroundSelections.isEmpty(), { viewModel.draftRank(group, child) }, "rank-draft:${group.id}:${child.id}")
                            }
                            (group.backgrounds + child.backgrounds).distinctBy { it.type }.forEach { row -> row.options.forEach { option ->
                                item(key = "background:${group.id}:${child.id}:${row.type}:${option.id}") {
                                    RankFilterOption("${optionLabel(row.type, row.label, true)}：${optionLabel(option.id, option.label)}", childSelected && state.rankDraft.backgroundSelections[row.type] == option.id, { viewModel.draftRank(group, child); viewModel.draftFilter(row, option, true) }, "rank-background:${group.id}:${child.id}:${row.type}:${option.id}")
                                }
                            } }
                            (group.panels + child.panels).distinctBy { it.type }.forEach { row -> row.options.forEach { option ->
                                item(key = "panel:${group.id}:${child.id}:${row.type}:${option.id}") {
                                    RankFilterOption("${optionLabel(row.type, row.label, true)}：${optionLabel(option.id, option.label)}", childSelected && state.rankDraft.panelSelections[row.type] == option.id, { viewModel.draftRank(group, child); viewModel.draftFilter(row, option, false) }, "rank-panel:${group.id}:${child.id}:${row.type}:${option.id}")
                                }
                            } }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = tvDp(16)), horizontalArrangement = Arrangement.spacedBy(tvDp(12), Alignment.End)) {
                    TvButton(tvText("common.cancel"), { viewModel.closeRankFilters(false) }, focusKey = "rank-filter:cancel")
                    TvButton(tvText("common.apply"), { viewModel.closeRankFilters(true) }, focusKey = "rank-filter:apply")
                }
            }
        }
    }
}

/** Compose the lazy heading first; a saved workspace may currently be far below it. */
@Composable
private fun readyModeFocus(request: DiscoveryModeFocusRequest?, scrollToHeading: suspend () -> Unit): DiscoveryModeFocusRequest? {
    var readyId by remember { mutableStateOf<Long?>(null) }
    val scroll by rememberUpdatedState(scrollToHeading)
    LaunchedEffect(request?.id) {
        readyId = null
        if (request != null) {
            scroll()
            withFrameNanos { }
            readyId = request.id
        }
    }
    return request?.takeIf { it.id == readyId }
}

/** Page controls are normal workspace content, never a second fixed toolbar. */
@Composable
private fun DiscoveryPageHeading(state: DiscoveryUiState, viewModel: DiscoveryViewModel, modeFocus: DiscoveryModeFocusRequest? = null) {
    val focus = LocalTvFocusRegistry.current
    LaunchedEffect(modeFocus, focus) {
        if (modeFocus != null && focus != null) {
            // tvFocus requesters attach during composition, after the workspace scroll.
            withFrameNanos { }
            if (viewModel.consumeModeFocus(modeFocus)) focus.request(modeFocus.focusKey)
        }
    }
    val ranks = state.destination is Destination.Ranks || state.destination == Destination.Radar
    Row(Modifier.fillMaxWidth().testTag("discover-heading").padding(bottom = tvDp(if (ranks) 22 else 18)), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(tvDp(if (ranks) 24 else 34))) {
        DiscoveryHeading(tvText(if (ranks) "rank.title" else "nav.new"))
        if (ranks) {
            val target = state.destination as? Destination.Ranks
            val rank = state.ranks.firstOrNull { it.id == target?.query?.rankId } ?: state.ranks.firstOrNull { it.selected } ?: state.ranks.firstOrNull()
            BoxWithConstraints(Modifier.weight(1f)) {
                Row(Modifier.horizontalScroll(rememberScrollState()).widthIn(min = maxWidth), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(tvDp(24), Alignment.End)) {
                    Row(Modifier.background(Color(0xFF20212A), RoundedCornerShape(tvDp(10))).border(1.dp, Color(0xFF393B49), RoundedCornerShape(tvDp(10))).padding(tvDp(4)), horizontalArrangement = Arrangement.spacedBy(tvDp(4))) {
                        RankViewTab(tvText("rank.official"), target != null, { viewModel.selectMode(Destination.Ranks()) }, "rank-view:official")
                        RankViewTab(tvText("rank.radar"), state.destination == Destination.Radar, { viewModel.selectMode(Destination.Radar) }, "rank-view:radar")
                    }
                    if (target != null) {
                        RankFilterButton(viewModel::openRankFilters)
                        Row(horizontalArrangement = Arrangement.spacedBy(tvDp(28)), verticalAlignment = Alignment.CenterVertically) {
                            state.ranks.forEach { option -> RankKindTab(optionLabel(option.id, option.label), rank?.id == option.id, { viewModel.selectRank(option) }, "rank-kind:${option.id}") }
                        }
                    }
                }
            }
        } else {
            BoxWithConstraints(Modifier.weight(1f)) {
                Row(Modifier.horizontalScroll(rememberScrollState()).widthIn(min = maxWidth), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(tvDp(28))) {
                    RankKindTab(tvText("new.recommend"), state.destination is Destination.NewSeries, { viewModel.selectMode(Destination.NewSeries()) }, "release-view:new")
                    RankKindTab(tvText("new.calendar"), state.destination is Destination.Calendar, { viewModel.selectMode(Destination.Calendar()) }, "release-view:calendar")
                    if (state.destination is Destination.NewSeries) {
                        Spacer(Modifier.weight(1f))
                        val gender = state.destination.query.gender
                        Row(horizontalArrangement = Arrangement.spacedBy(tvDp(10))) {
                            GenderFilter.entries.forEach { filter -> ReleaseGender(tvText(when (filter) { GenderFilter.ALL -> "common.all"; GenderFilter.MALE -> "new.male"; GenderFilter.FEMALE -> "new.female" }), filter == gender, { viewModel.selectGender(filter) }, "release-gender:${filter.name}") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RankFilterButton(onClick: () -> Unit) {
    val shape = RoundedCornerShape(tvDp(9))
    Button(onClick, Modifier.heightIn(min = tvDp(42)).tvFocus("rank:filter").width(IntrinsicSize.Max).height(IntrinsicSize.Min),
        contentPadding = PaddingValues(horizontal = tvDp(18)), shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = Color(0xFF272832), contentColor = Color.White, focusedContainerColor = Color(0xFF272832), focusedContentColor = Color.White),
        border = ButtonDefaults.border(border = Border(BorderStroke(1.dp, Color(0xFF474854)), shape = shape), focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = shape)),
    ) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(tvText("rank.filter"), fontSize = tvSp(16), maxLines = 1) } }
}

@Composable
private fun NewSeriesWorkspace(state: DiscoveryUiState, viewModel: DiscoveryViewModel, modifier: Modifier, onSidebarFocus: () -> Unit, modeFocus: DiscoveryModeFocusRequest?) {
    val page = state.results
    val grid = rememberPosterGridState()
    var repeating by remember { mutableStateOf(false) }
    val registry = LocalTvFocusRegistry.current
    val scope = rememberCoroutineScope()
    var targetIndex by remember(grid, state.destination) { mutableIntStateOf(-1) }
    var move by remember(grid) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val readyFocus = readyModeFocus(modeFocus) { grid.scrollToItem(0) }
    val columns = LocalTvLayout.current.catalogColumns
    val boundary = rememberCatalogBoundary(page) { target, _ -> grid.scrollToItem(target + 1) }
    val load by rememberUpdatedState(viewModel::loadMore)
    LaunchedEffect(grid, columns, page.cursor, page.hasLoaded, page.hasMore, page.loading, page.loadingMore, page.failure, page.items.lastOrNull()?.seriesId) {
        if (page.hasLoaded && page.hasMore && !page.loading && !page.loadingMore && page.failure == null) {
            // Index zero is the header. Start the next request two rows before the tail.
            snapshotFlow { page.items.isEmpty() || grid.layoutInfo.visibleItemsInfo.any {
                it.index > 0 && it.index >= page.items.size - 2 * columns
            } }
                .distinctUntilChanged().collect { if (it) load() }
        }
    }
    LazyVerticalGrid(GridCells.Fixed(columns), modifier.onFocusChanged {
        if (!it.hasFocus) {
            repeating = false
            move?.cancel()
            targetIndex = -1
        }
    }.onPreviewKeyEvent {
        if (it.type == KeyEventType.KeyDown) repeating = it.nativeKeyEvent.repeatCount > 0
        false
    }.then(boundary.modifier(page, columns, viewModel::loadMore)).testTag("discover-workspace"), state = grid,
        contentPadding = PaddingValues(top = tvDp(12), bottom = tvDp(68)),
        horizontalArrangement = Arrangement.spacedBy(tvDp(20))) {
        item("new:heading", span = { GridItemSpan(maxLineSpan) }) { DiscoveryPageHeading(state, viewModel, readyFocus) }
        if (page.items.isEmpty()) item("new:state", span = { GridItemSpan(maxLineSpan) }) {
            CatalogWorkspaceState(page, viewModel::refresh)
        }
        itemsIndexed(page.items, key = { _, drama -> drama.seriesId }) { index, drama ->
            val key = "new-result:${drama.seriesId}"
            Box(Modifier.padding(bottom = if (index / columns == page.items.lastIndex / columns) tvDp(0) else tvDp(28))) {
            TvPosterCard(drama, { viewModel.play(drama) }, Modifier.onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val origin = targetIndex.takeIf { it >= 0 } ?: index
                move?.cancel()
                targetIndex = -1
                if (index % columns == 0 && event.key == Key.DirectionLeft) {
                    onSidebarFocus()
                    return@onPreviewKeyEvent true
                }
                val next = when (event.key) {
                    Key.DirectionDown -> origin + columns
                    Key.DirectionUp -> origin - columns
                    else -> return@onPreviewKeyEvent false
                }
                if (registry == null) return@onPreviewKeyEvent false
                val target = viewModel.state.value.results.items.getOrNull(next)?.seriesId
                    ?: return@onPreviewKeyEvent false
                if (next == index) return@onPreviewKeyEvent true
                if (grid.layoutInfo.visibleItemsInfo.any { it.key == target }) {
                    registry.request("new-result:$target")
                } else {
                    // Consecutive key events can arrive before the next row has been composed.
                    targetIndex = next
                    move = scope.launch {
                        withFrameNanos { }
                        targetIndex = -1
                        if (boundary.focusedKey != key || viewModel.state.value.results.items.getOrNull(next)?.seriesId != target) return@launch
                        val layout = grid.layoutInfo
                        val rowHeight = layout.visibleItemsInfo.firstOrNull { it.key == drama.seriesId }?.size?.height ?: 0
                        val offset = if (next > index && rowHeight > 0)
                            (layout.viewportEndOffset - rowHeight).coerceAtLeast(0) else 0
                        grid.scrollToItem(next + 1, -offset)
                        registry.request("new-result:$target")
                    }
                }
                true
            }, focusKey = key, onFocused = { boundary.focused(key) }, style = TvPosterStyle.NEW,
                animateFocus = { TvMotion.animateFocus(repeating, grid.isScrollInProgress) })
            }
        }
        item("new:tail", span = { GridItemSpan(maxLineSpan) }) { PageTail(page, viewModel::loadMore) }
        state.mutationFailure?.let { failure -> item("new:mutation", span = { GridItemSpan(maxLineSpan) }) { Text(failure.message, color = HongguoColors.Accent, fontSize = tvSp(16)) } }
    }
}

@Composable
private fun CatalogWorkspaceState(page: CatalogUiState, onRetry: () -> Unit, emptyText: String = tvText("common.empty")) {
    when {
        page.loading -> TvLoading(Modifier.fillMaxWidth().heightIn(min = tvDp(190)))
        page.failure != null && !page.hasLoaded -> TvError(page.failure, onRetry, Modifier.fillMaxWidth().heightIn(min = tvDp(190)))
        !page.hasMore -> Box(Modifier.fillMaxWidth().heightIn(min = tvDp(190)).border(1.dp, Color.White.copy(alpha = .14f), RoundedCornerShape(tvDp(12))), contentAlignment = Alignment.Center) {
            Text(emptyText, color = Color(0xFF91929D), fontSize = tvSp(16))
        }
    }
}

@Composable
private fun DiscoveryHeading(text: String) {
    Text(text, fontSize = tvSp((LocalTvLayout.current.viewportWidth * .03f).toInt().coerceIn(28, 42)), fontWeight = FontWeight.Bold, maxLines = 1)
}

@Composable
private fun RankViewTab(text: String, selected: Boolean, onClick: () -> Unit, focusKey: String) {
    val shape = RoundedCornerShape(tvDp(7))
    Button(onClick, Modifier.heightIn(min = tvDp(36)).tvFocus(focusKey).semantics { this.selected = selected }.width(IntrinsicSize.Max).height(IntrinsicSize.Min),
        contentPadding = PaddingValues(horizontal = tvDp(14)), shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = if (selected) HongguoColors.Accent else Color.Transparent, contentColor = if (selected) Color.White else Color(0xFFAAAAB6), focusedContainerColor = if (selected) HongguoColors.Accent else Color.Transparent, focusedContentColor = Color.White),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = shape)),
    ) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text, fontSize = tvSp(14), maxLines = 1) } }
}

@Composable
internal fun RankFilterOption(text: String, selected: Boolean, onClick: () -> Unit, focusKey: String) {
    val shape = RoundedCornerShape(tvDp(8))
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = tvDp(44)).tvFocus(focusKey).semantics { this.selected = selected }.width(IntrinsicSize.Max).height(IntrinsicSize.Min),
        contentPadding = PaddingValues(horizontal = tvDp(10), vertical = tvDp(7)), shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = if (selected) HongguoColors.Accent else Color(0xFF2D2E39), contentColor = Color(0xFFD9D9E2), focusedContainerColor = if (selected) HongguoColors.Accent else Color(0xFF2D2E39), focusedContentColor = Color.White),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = shape)),
    ) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text, fontSize = tvSp(14), maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center) } }
}

@Composable
internal fun ReleaseGender(text: String, selected: Boolean, onClick: () -> Unit, focusKey: String) {
    val shape = RoundedCornerShape(tvDp(20))
    Button(onClick, Modifier.widthIn(min = tvDp(70)).heightIn(min = tvDp(38)).tvFocus(focusKey).semantics { this.selected = selected }.width(IntrinsicSize.Max).height(IntrinsicSize.Min),
        contentPadding = PaddingValues(horizontal = tvDp(16)), shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = if (selected) HongguoColors.Accent else Color(0xFF20212A), contentColor = if (selected) Color.White else Color(0xFFAAAAB6), focusedContainerColor = if (selected) HongguoColors.Accent else Color(0xFF20212A), focusedContentColor = Color.White),
        border = ButtonDefaults.border(border = Border(BorderStroke(1.dp, if (selected) HongguoColors.Accent else Color(0xFF393B49)), shape = shape), focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = shape)),
    ) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text, fontSize = tvSp(14), maxLines = 1) } }
}

@Composable
private fun RankKindTab(text: String, selected: Boolean, onClick: () -> Unit, focusKey: String) {
    val shape = RoundedCornerShape(tvDp(5))
    Button(onClick, Modifier.heightIn(min = tvDp(43)).tvFocus(focusKey).drawBehind {
        if (selected) drawLine(HongguoColors.Accent, Offset(0f, size.height - 1.5.dp.toPx()), Offset(size.width, size.height - 1.5.dp.toPx()), 3.dp.toPx())
    }.width(IntrinsicSize.Max).height(IntrinsicSize.Min), contentPadding = PaddingValues(horizontal = tvDp(3)), shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = Color.Transparent, contentColor = if (selected) Color.White else Color(0xFF9C9CA8), focusedContainerColor = Color.Transparent, focusedContentColor = Color.White),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = shape)),
    ) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text, fontSize = tvSp(17), maxLines = 1) } }
}

@Composable
internal fun RankSubnavButton(text: String, selected: Boolean, onClick: () -> Unit, focusKey: String) {
    val shape = RoundedCornerShape(tvDp(11))
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = tvDp(48)).tvFocus(focusKey).semantics { this.selected = selected }.width(IntrinsicSize.Max).height(IntrinsicSize.Min), contentPadding = PaddingValues(horizontal = tvDp(26)),
        shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = if (selected) HongguoColors.Selected else Color.Transparent, contentColor = if (selected) HongguoColors.Accent else Color(0xFFB8B8C2), focusedContainerColor = Color.White.copy(alpha = .14f), focusedContentColor = Color.White),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = shape)),
    ) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) { Text(text, Modifier.fillMaxWidth(), fontSize = tvSp(16), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal) } }
}

/** Only the rows needed to balance the left subnav share the first item; the rest stay lazy. */
@Composable
private fun RankedWorkspace(state: DiscoveryUiState, viewModel: DiscoveryViewModel, modifier: Modifier, modeFocus: DiscoveryModeFocusRequest?) {
    val page = state.results
    val target = state.destination as Destination.Ranks
    val rank = state.ranks.firstOrNull { it.id == target.query.rankId } ?: state.ranks.firstOrNull { it.selected } ?: state.ranks.firstOrNull()
    val sub = rank?.children?.firstOrNull { it.id == target.query.subRankId } ?: rank?.children?.firstOrNull { it.selected } ?: rank?.children?.firstOrNull()
    val compact = LocalTvLayout.current.viewportWidth <= 1400
    val sideWidth = tvDp(if (compact) 140 else 160)
    val gutter = tvDp(if (compact) 18 else 32)
    val density = LocalDensity.current
    var measuredSubnavHeight by remember { mutableIntStateOf(0) }
    val estimatedSubnavHeight = with(density) { tvDp((rank?.children.orEmpty().size * 54 - 6).coerceAtLeast(0)).roundToPx() }
    val rowHeight = with(density) { tvDp(if (compact) 158 else 176).toPx() }
    val headingHeight = with(density) { tvDp(48).toPx() }
    val prefixCount = kotlin.math.ceil(((maxOf(estimatedSubnavHeight, measuredSubnavHeight) - headingHeight) / rowHeight).coerceAtLeast(0f)).toInt().coerceAtLeast(1).coerceAtMost(page.items.size)
    val list = rememberLazyListState()
    val readyFocus = readyModeFocus(modeFocus) { list.scrollToItem(0) }
    val boundary = rememberCatalogBoundary(page) { targetIndex, _ -> list.scrollToItem(if (targetIndex < prefixCount) 1 else targetIndex - prefixCount + 2) }
    CatalogListTail(page, list, "rank:tail", viewModel::loadMore)
    LazyColumn(modifier.then(boundary.modifier(page, 1, viewModel::loadMore) { key ->
        key.startsWith("rank-detail:") || page.items.firstOrNull { it.seriesId == key.substringAfter(':') }?.actorId != null
    }).testTag("discover-workspace"), state = list, contentPadding = PaddingValues(top = tvDp(12), bottom = tvDp(68))) {
        item("rank:heading") { DiscoveryPageHeading(state, viewModel, readyFocus) }
        item("rank:prefix") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gutter)) {
                Column(Modifier.width(sideWidth).onSizeChanged { measuredSubnavHeight = it.height }, verticalArrangement = Arrangement.spacedBy(tvDp(6))) {
                    rank?.children.orEmpty().forEach { child -> RankSubnavButton(optionLabel(child.id, child.label), sub?.id == child.id, { viewModel.selectRankSub(child) }, "rank-sub:${child.id}") }
                }
                Column(Modifier.weight(1f)) {
                    Row(Modifier.fillMaxWidth().heightIn(min = tvDp(48)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tvDp(13))) {
                        Text(sub?.let { optionLabel(it.id, it.label) } ?: tvText("rank.hot"), fontSize = tvSp(22), fontWeight = FontWeight.Bold)
                        Text(tvText("ui.rankLoaded", "count" to page.items.size, "unit" to tvText(if (page.items.firstOrNull()?.actorId != null) "ui.personUnit" else "ui.dramaUnit")), color = Color(0xFF767783), fontSize = tvSp(13))
                    }
                    InlineRankFilters(target.query, rank, sub, viewModel)
                    if (page.items.isEmpty()) CatalogWorkspaceState(page, viewModel::refresh, tvText("rank.noContent"))
                    page.items.take(prefixCount).forEach { drama ->
                        key(drama.seriesId) { RankedRow(drama, page, viewModel, boundary); Spacer(Modifier.height(tvDp(2))) }
                    }
                }
            }
        }
        items(page.items.drop(prefixCount), key = { it.seriesId }) { drama ->
            Box(Modifier.padding(start = sideWidth + gutter, bottom = tvDp(2))) { RankedRow(drama, page, viewModel, boundary) }
        }
        item("rank:tail") { Box(Modifier.padding(start = sideWidth + gutter)) { PageTail(page, viewModel::loadMore) } }
        state.mutationFailure?.let { failure -> item("rank:mutation") { Text(failure.message, color = HongguoColors.Accent, fontSize = tvSp(16)) } }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InlineRankFilters(query: RankQuery, rank: RankOption?, sub: RankOption?, viewModel: DiscoveryViewModel) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var pendingFocus by rememberSaveable { mutableStateOf<String?>(null) }
    val collapsible = sub?.id?.let { Regex("recommend|hot_play", RegexOption.IGNORE_CASE).containsMatchIn(it) } == true
    val focus = LocalTvFocusRegistry.current
    val summary = mutableListOf<String>()
    if (rank != null && rank.id != "all") summary += optionLabel(rank.id, rank.label)
    if (sub != null) summary += optionLabel(sub.id, sub.label)
    sub?.panels.orEmpty().forEach { row ->
        row.options.firstOrNull { it.id == query.panelSelections[row.type] }?.let { summary += optionLabel(it.id, it.label) }
    }
    sub?.backgrounds.orEmpty().forEach { row ->
        (row.options.firstOrNull { it.id == query.backgroundSelections[row.type] } ?: row.options.firstOrNull { it.selected })?.let { summary += tvContent(it.label) }
    }
    val rows = sub?.panels.orEmpty().map { it to false } + sub?.backgrounds.orEmpty().map { it to true }
    LaunchedEffect(rows, pendingFocus) {
        val key = pendingFocus ?: return@LaunchedEffect
        if (rows.any { (row, background) -> row.options.any { "rank-panel:$background:${row.type}:${it.id}" == key } }) {
            focus?.request(key)
            pendingFocus = null
        }
    }
    if (!collapsible && rows.isEmpty()) return
    val inset = if (collapsible) tvDp(if (expanded) 8 else 3) else tvDp(0)
    Column(Modifier.fillMaxWidth().padding(bottom = tvDp(14)).drawBehind {
        if (collapsible) {
            val color = Color.White.copy(alpha = .09f)
            drawLine(color, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx())
            drawLine(color, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
        }
    }.padding(top = inset, bottom = if (collapsible) tvDp(if (expanded) 2 else 3) else tvDp(0))) {
        if (collapsible) Row(Modifier.fillMaxWidth().heightIn(min = tvDp(38)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tvDp(16))) {
            Text(tvText("search.filter"), color = Color(0xFFA7A7B1), fontSize = tvSp(14))
            Text(summary.joinToString(" · ").ifEmpty { tvText("rank.hot") }, Modifier.weight(1f), color = Color(0xFFF2F2F6), fontWeight = FontWeight.Bold, fontSize = tvSp(14), maxLines = 1, overflow = TextOverflow.Ellipsis)
            InlineRankOption(tvText(if (expanded) "search.collapseFilter" else "search.expandFilter"), false, {
                expanded = !expanded
                if (expanded) {
                    val row = rows.firstOrNull()
                    val choice = row?.first?.options?.firstOrNull { it.selected } ?: row?.first?.options?.firstOrNull()
                    if (row != null && choice != null) focus?.request("rank-panel:${row.second}:${row.first.type}:${choice.id}")
                }
            }, "rank-filter:toggle", toggle = true)
        }
        if (!collapsible || expanded) rows.forEach { (row, background) ->
            Row(Modifier.fillMaxWidth().padding(start = tvDp(4), end = tvDp(4), top = tvDp(6)), verticalAlignment = Alignment.Top) {
                Text(if (background) tvContent(row.label) else optionLabel(row.type, row.label, true), Modifier.width(tvDp(68)).padding(top = tvDp(8)), color = Color(0xFFA9A9B3), fontSize = tvSp(13))
                FlowRow(Modifier.weight(1f).padding(start = tvDp(12)), horizontalArrangement = Arrangement.spacedBy(tvDp(8)), verticalArrangement = Arrangement.spacedBy(tvDp(8))) {
                    row.options.forEach { option ->
                        val selections = if (background) query.backgroundSelections else query.panelSelections
                        InlineRankOption(optionLabel(option.id, option.label), selections[row.type]?.let { it == option.id } ?: option.selected,
                            {
                                pendingFocus = "rank-panel:$background:${row.type}:${option.id}"
                                viewModel.selectRankFilter(row, option, background)
                            }, "rank-panel:$background:${row.type}:${option.id}")
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineRankOption(text: String, selected: Boolean, onClick: () -> Unit, key: String, toggle: Boolean = false) {
    val shape = RoundedCornerShape(tvDp(if (toggle) 8 else 7))
    Button(onClick, Modifier.heightIn(min = tvDp(if (toggle) 32 else 34)).tvFocus(key).semantics { this.selected = selected }.width(IntrinsicSize.Max).height(IntrinsicSize.Min),
        contentPadding = PaddingValues(horizontal = tvDp(if (toggle) 11 else 12), vertical = tvDp(if (toggle) 0 else 6)), shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = if (selected) HongguoColors.Accent else Color(0xFF252631), contentColor = if (selected) Color.White else Color(0xFFBBBBBB), focusedContainerColor = if (selected) HongguoColors.Accent else Color(0xFF252631), focusedContentColor = Color.White),
        border = if (toggle) ButtonDefaults.border(border = Border(BorderStroke(1.dp, Color(0xFF454652)), shape = shape), focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = shape))
            else ButtonDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = shape)),
    ) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text, fontSize = tvSp(if (toggle) 13 else 14), maxLines = 1) } }
}

@Composable
private fun RankedRow(drama: Drama, state: CatalogUiState, viewModel: DiscoveryViewModel, boundary: CatalogBoundary) {
    val compact = LocalTvLayout.current.viewportWidth <= 1400
    val position = drama.rank ?: state.items.indexOf(drama) + 1
    Row(Modifier.fillMaxWidth().drawBehind { drawLine(Color.White.copy(alpha = .06f), Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx()) }.padding(top = tvDp(12), bottom = tvDp(12), end = tvDp(10)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tvDp(if (compact) 12 else 18))) {
        Text("$position", Modifier.width(tvDp(if (compact) 34 else 42)), color = when (position) { 1 -> Color(0xFFFF413E); 2 -> Color(0xFFFF8C2E); 3 -> Color(0xFFFFC61C); else -> Color(0xFF858691) }, fontSize = tvSp(28), fontWeight = FontWeight.Bold)
        var cover by remember(drama.cover, drama.coverFallback) { mutableStateOf(drama.cover) }
        AsyncImage(cover, tvContent(drama.title), Modifier.width(tvDp(if (compact) 98 else 116)).height(tvDp(if (compact) 132 else 150)).clip(RoundedCornerShape(tvDp(10))), contentScale = ContentScale.Crop, onError = { drama.coverFallback?.let { cover = it } })
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(tvDp(7))) {
            Text(tvContent(drama.title), fontSize = tvSp(19), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(tvContent(drama.tags.joinToString(" · ")), color = Color(0xFF9E9FAA), fontSize = tvSp(13), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(tvContent(drama.intro), color = Color(0xFF777985), fontSize = tvSp(13), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(tvContent(drama.heat ?: drama.favoriteText ?: drama.likeText ?: ""), color = Color(0xFFFF8B25), fontSize = tvSp(15), fontWeight = FontWeight.Bold)
        }
        Column(Modifier.width(tvDp(if (compact) 82 else 94)), verticalArrangement = Arrangement.spacedBy(tvDp(6)), horizontalAlignment = Alignment.CenterHorizontally) {
            if (drama.actorId != null) RankAction(tvText("ui.viewWorks"), { viewModel.play(drama) }, "rank-result:${drama.seriesId}", onFocused = { boundary.focused("rank-result:${drama.seriesId}") })
            else {
                RankAction(tvText("common.play"), { viewModel.play(drama) }, "rank-result:${drama.seriesId}", onFocused = { boundary.focused("rank-result:${drama.seriesId}") })
                RankAction(tvText("common.detail"), { viewModel.detail(drama) }, "rank-detail:${drama.seriesId}", secondary = true, onFocused = { boundary.focused("rank-detail:${drama.seriesId}") })
            }
        }
    }
}

@Composable
private fun RankAction(text: String, onClick: () -> Unit, focusKey: String, secondary: Boolean = false, onFocused: () -> Unit = {}) {
    val shape = RoundedCornerShape(tvDp(7))
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = tvDp(if (secondary) 28 else 39)).tvFocus(focusKey, onFocused).width(IntrinsicSize.Max).height(IntrinsicSize.Min),
        contentPadding = PaddingValues(horizontal = tvDp(if (secondary) 0 else 13)), shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = if (secondary) Color.Transparent else HongguoColors.Accent, contentColor = if (secondary) Color(0xFF8D8E9A) else Color.White, focusedContainerColor = if (secondary) Color.White.copy(alpha = .08f) else HongguoColors.Accent, focusedContentColor = Color.White),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = shape)),
    ) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text, fontSize = tvSp(14), maxLines = 1) } }
}

@Composable
internal fun CalendarDay(date: String, currentDate: String?, selected: Boolean, onClick: () -> Unit) {
    val parsed = remember(date) { runCatching { LocalDate.parse(date, DateTimeFormatter.BASIC_ISO_DATE) }.getOrNull() }
    val weekday = parsed?.dayOfWeek?.value?.rem(7)
    val weekLabel = if (date == currentDate) tvText("ui.today") else if (weekday != null) tvText("ui.weekPrefix") + tvText("ui.weekday$weekday") else date
    val shape = RoundedCornerShape(tvDp(13))
    Button(onClick, Modifier.width(tvDp(88)).heightIn(min = tvDp(70)).tvFocus("calendar-date:$date").semantics { this.selected = selected }.width(IntrinsicSize.Max).height(IntrinsicSize.Min),
        contentPadding = PaddingValues(horizontal = tvDp(6), vertical = tvDp(8)), shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = if (selected) HongguoColors.Accent else Color(0xFF1B1C24), contentColor = if (selected) Color.White else Color(0xFF9C9DA8), focusedContainerColor = if (selected) HongguoColors.Accent else Color(0xFF1B1C24), focusedContentColor = Color.White),
        border = ButtonDefaults.border(border = Border(BorderStroke(1.dp, if (selected) HongguoColors.Accent else Color(0xFF373846)), shape = shape), focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = shape)),
    ) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(weekLabel, fontSize = tvSp(13), maxLines = 1)
            Text(parsed?.let(DateFormats::monthDay) ?: date, Modifier.padding(top = tvDp(4)), color = if (selected) Color.White else Color(0xFFD7D7DF), fontSize = tvSp(16), maxLines = 1, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun PublicationWorkspace(state: DiscoveryUiState, viewModel: DiscoveryViewModel, modifier: Modifier, modeFocus: DiscoveryModeFocusRequest?) {
    val page = state.results
    val target = state.destination as Destination.Calendar
    val list = rememberLazyListState()
    val readyFocus = readyModeFocus(modeFocus) { list.scrollToItem(0) }
    val boundary = rememberCatalogBoundary(page) { targetIndex, _ -> list.scrollToItem(targetIndex + 2) }
    CatalogListTail(page, list, "calendar:tail", viewModel::loadMore)
    LazyColumn(modifier.then(boundary.modifier(page, 1, viewModel::loadMore)).testTag("discover-workspace"), state = list,
        contentPadding = PaddingValues(top = tvDp(12), bottom = tvDp(50))) {
        item("calendar:heading") { DiscoveryPageHeading(state, viewModel, readyFocus) }
        item("calendar:dates") {
            Row(Modifier.horizontalScroll(rememberScrollState()).testTag("calendar-dates").padding(start = tvDp(4), end = tvDp(4), top = tvDp(4), bottom = tvDp(20)), horizontalArrangement = Arrangement.spacedBy(tvDp(10))) {
                state.calendar?.dates.orEmpty().forEach { date -> CalendarDay(date, state.calendar?.currentDate, date == (target.query.date ?: state.calendar?.defaultDate), { viewModel.selectDate(date) }) }
            }
        }
        if (page.items.isEmpty()) item("calendar:state") { CatalogWorkspaceState(page, viewModel::refresh) }
        items(page.items, key = { it.seriesId }) { drama ->
            PublicationRow(drama, state, viewModel, boundary, Modifier.padding(bottom = tvDp(12)))
        }
        item("calendar:tail") { PageTail(page, viewModel::loadMore) }
        state.mutationFailure?.let { failure -> item("calendar:mutation") { Text(failure.message, color = HongguoColors.Accent, fontSize = tvSp(16)) } }
    }
}

@Composable
private fun PublicationRow(drama: Drama, state: DiscoveryUiState, viewModel: DiscoveryViewModel, boundary: CatalogBoundary, modifier: Modifier) {
    val focus = LocalTvFocusRegistry.current
    val key = "calendar-result:${drama.seriesId}"
    var focused by remember(drama.seriesId) { mutableStateOf(false) }
    val shape = RoundedCornerShape(tvDp(13))
    Row(modifier.fillMaxWidth().heightIn(min = tvDp(160)).tvFocus(key, onFocused = { boundary.focused(key) }).onFocusChanged { focused = it.isFocused }
        .clip(shape).background(Color(0xFF1B1C24)).border(if (focused) 3.dp else 1.dp, if (focused) Color.White else Color(0xFF30313E), shape)
        .clickable { if (drama.upcoming) { if (!drama.reservationId.isNullOrBlank()) focus?.request("calendar-action:${drama.seriesId}") } else viewModel.play(drama) }
        .padding(tvDp(16)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tvDp(20))) {
        AsyncImage(drama.cover, tvContent(drama.title), Modifier.width(tvDp(86)).height(tvDp(120)).clip(RoundedCornerShape(tvDp(8))), contentScale = ContentScale.Crop)
        Column(Modifier.weight(1f)) {
            Text(tvContent(drama.title), fontSize = tvSp(21), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val metadata = listOfNotNull(drama.score?.let { it + tvText("ui.scoreSuffix") }, drama.episodeCount.takeIf { it > 0 }?.let { tvText("content.episodeCount", "count" to it) }, drama.tags.take(2).joinToString(" · ").takeIf { it.isNotBlank() }).joinToString(" · ")
            Text(tvContent(metadata), Modifier.padding(top = tvDp(8)), color = Color(0xFFA3A4AF), fontSize = tvSp(15), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(tvContent(drama.intro), Modifier.padding(vertical = tvDp(8)), maxLines = 2, overflow = TextOverflow.Ellipsis, color = Color(0xFFA3A4AF), fontSize = tvSp(15), lineHeight = tvSp(23))
            val time = drama.publishAtMs?.let { DateFormats.dateTime(it, ZoneId.of("Asia/Shanghai")) }
            val schedule = if (drama.upcoming) tvText("ui.upcoming") + " · " + (time?.let { tvText("ui.publishExpected", "time" to it) } ?: drama.publishText ?: tvText("ui.publishPending")) else tvText("common.online") + (time?.let { " · $it" } ?: "")
            Text(tvContent(schedule), color = Color(0xFF50D69B), fontSize = tvSp(15))
        }
        if (!drama.upcoming || !drama.reservationId.isNullOrBlank()) PublicationAction(tvText(if (!drama.upcoming) "common.play" else if (drama.reserved) "ui.cancelReservation" else "ui.reserve"), { if (drama.upcoming) viewModel.reserve(drama) else viewModel.play(drama) }, !drama.upcoming || drama.seriesId !in state.mutationIds, "calendar-action:${drama.seriesId}") { boundary.focused(key) }
    }
}

@Composable
private fun PublicationAction(text: String, onClick: () -> Unit, enabled: Boolean, key: String, onFocused: () -> Unit) {
    val shape = RoundedCornerShape(tvDp(9))
    Button(onClick, Modifier.widthIn(min = tvDp(110)).heightIn(min = tvDp(48)).tvFocus(key, onFocused).width(IntrinsicSize.Max).height(IntrinsicSize.Min), enabled = enabled,
        contentPadding = PaddingValues(horizontal = tvDp(18), vertical = tvDp(10)), shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = HongguoColors.Accent, contentColor = Color.White, focusedContainerColor = HongguoColors.Accent, focusedContentColor = Color.White),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = shape)),
    ) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text, fontSize = tvSp(17), maxLines = 1) } }
}

@Composable
private fun PageTail(state: CatalogUiState, onMore: () -> Unit) {
    if (state.loadingMore) Text(tvText("common.loadingShort"), fontSize = tvSp(16))
    else if (state.failure != null) TvButton(tvText("common.retry"), onMore)
    else Spacer(Modifier.height(1.dp))
}

@Composable
private fun RadarWorkspace(state: DiscoveryUiState, viewModel: DiscoveryViewModel, modifier: Modifier, modeFocus: DiscoveryModeFocusRequest?) {
    val list = rememberLazyListState()
    val readyFocus = readyModeFocus(modeFocus) { list.scrollToItem(0) }
    val snapshot = state.radar
    val official = snapshot?.ranks?.get(state.radarKind)
    val growth = remember(snapshot, state.radarContent, state.radarMetric) {
        radarGrowth(snapshot, state.radarContent, state.radarMetric)
    }
    val metricsById = remember(snapshot) { snapshot?.growth?.items.orEmpty().associateBy { it.seriesId } }
    val pending = LocalTvFocusRegistry.current?.pendingItem("radar-result")
    LaunchedEffect(pending, growth, official, state.radarGrowth) {
        if (pending == null) return@LaunchedEffect
        val index = if (state.radarGrowth) growth.indexOfFirst { it.seriesId == pending }
            else official?.items.orEmpty().indexOfFirst { it.seriesId == pending }
        // Controls and column headings precede the lazy rows.
        if (index >= 0) list.scrollToItem(index + 2)
    }
    val horizontal = rememberScrollState()
    val scope = rememberCoroutineScope()
    val step = with(LocalDensity.current) { tvDp(220).roundToPx() }
    BoxWithConstraints(modifier) {
        val tableWidth = maxOf(maxWidth, tvDp(if (state.radarGrowth) 931 else 1002))
        val track = Modifier.fillMaxWidth().horizontalScroll(horizontal).onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) false
            else if (event.key == Key.DirectionRight && horizontal.value < horizontal.maxValue) {
                scope.launch { horizontal.animateScrollTo((horizontal.value + step).coerceAtMost(horizontal.maxValue), TvMotion.scroll) }; true
            } else if (event.key == Key.DirectionLeft && horizontal.value > 0) {
                scope.launch { horizontal.animateScrollTo((horizontal.value - step).coerceAtLeast(0), TvMotion.scroll) }; true
            } else false
        }
        LazyColumn(Modifier.fillMaxSize().testTag("discover-workspace"), state = list,
            contentPadding = PaddingValues(top = tvDp(12), bottom = tvDp(50))) {
            item("radar:controls") {
                Column {
                    DiscoveryPageHeading(state, viewModel, readyFocus)
                    RadarControls(state, viewModel, growth.size)
                }
            }
            if (snapshot == null && (state.results.loading || state.results.failure != null)) return@LazyColumn
            item("radar:header") {
                Box(track) { Box(Modifier.width(tableWidth)) { RadarHeader(state.radarGrowth) } }
            }
            if (state.radarGrowth) {
                items(growth.size) { index ->
                    val item = growth[index]
                    Box(track) {
                        Box(Modifier.width(tableWidth)) {
                            RadarRow(viewModel, list, index, item.seriesId, item.title, "${index + 1}", listOf(kindLabel(item.kind), number(item.heat), signed(item.deltaHeat), String.format(Locale.ROOT, "%.2f%%", item.heatRate * 100).replace(".00%", "%"), signed(item.deltaFavorites), item.sevenDayHeat?.let { signed(it) } ?: "—")) { viewModel.play(Drama(item.seriesId, item.title)) }
                        }
                    }
                }
                if (growth.isEmpty()) item { Text(tvText("ui.radarGrowthEmpty"), Modifier.padding(tvDp(24))) }
            } else {
                items(official?.items.orEmpty().size) { index ->
                    val item = checkNotNull(official).items[index]
                    val metrics = metricsById[item.seriesId]
                    val type = when (state.radarKind) { RadarRankKind.HOT -> metrics?.kind ?: ContentKind.UNKNOWN; RadarRankKind.REAL -> ContentKind.REAL; RadarRankKind.AI -> ContentKind.AI; RadarRankKind.COMIC -> ContentKind.COMIC }
                    val delta = item.delta?.let { if (it > 0) "↑ $it" else if (it < 0) "↓ ${-it}" else "— ${tvText("ui.flat")}" } ?: tvText("ui.newRank")
                    Box(track) {
                        Box(Modifier.width(tableWidth)) {
                            RadarRow(viewModel, list, index, item.seriesId, item.title, item.rank.toString(), listOf(kindLabel(type), metrics?.heat?.let { number(it) } ?: "—", metrics?.deltaHeat?.let { signed(it) } ?: "—", metrics?.deltaFavorites?.let { signed(it) } ?: "—", metrics?.score?.toString() ?: "—", item.streak?.let { tvText("ui.daysOnRank", "days" to it) } ?: "—"), delta) { viewModel.play(Drama(item.seriesId, item.title)) }
                        }
                    }
                }
                if (official?.items.isNullOrEmpty()) item { Text(tvText("ui.radarOfficialEmpty"), Modifier.padding(tvDp(24))) }
            }
        }
    }
}

@Composable
private fun RadarControls(state: DiscoveryUiState, viewModel: DiscoveryViewModel, growthCount: Int) {
    val snapshot = state.radar
    val official = snapshot?.ranks?.get(state.radarKind)
    val metric = tvText(when (state.radarMetric) { RadarMetric.HEAT -> "rank.hotDaily"; RadarMetric.FAVORITES -> "rank.favoriteDaily"; RadarMetric.RATE -> "rank.hotRate" })
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(bottom = tvDp(22)), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(tvDp(18))) {
            Column(Modifier.weight(1f)) {
                Text(tvText("rank.radar"), fontSize = tvSp(23), fontWeight = FontWeight.Bold)
                Text(tvText("ui.radarStatus", "official" to (official?.date?.let { DateFormats.date(LocalDate.parse(it)) } ?: tvText("ui.noDate")), "growth" to (snapshot?.growth?.date?.let { DateFormats.date(LocalDate.parse(it)) } ?: tvText("ui.noDate")), "metric" to metric, "type" to kindLabel(state.radarContent), "stale" to if (snapshot?.ranksStale == true || snapshot?.growthStale == true) " · ${tvText("ui.recentData")}" else "", "officialCount" to official?.items.orEmpty().size, "growthCount" to growthCount), Modifier.padding(top = tvDp(6)), color = Color(0xFF858693), fontSize = tvSp(13))
            }
            TvButton(tvText("common.refresh"), viewModel::refresh, focusKey = "radar:refresh")
        }
        Row(Modifier.padding(bottom = tvDp(22)).background(Color(0xFF20212A), RoundedCornerShape(tvDp(10))).border(1.dp, Color(0xFF393B49), RoundedCornerShape(tvDp(10))).padding(tvDp(4)), horizontalArrangement = Arrangement.spacedBy(tvDp(4))) {
            RadarViewTab(tvText("rank.official"), !state.radarGrowth, { viewModel.radarView(false) }, "radar-view:official")
            RadarViewTab(tvText("rank.growth"), state.radarGrowth, { viewModel.radarView(true) }, "radar-view:growth")
        }
        Row(Modifier.padding(bottom = tvDp(11)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tvDp(13))) {
            Text(tvText(if (state.radarGrowth) "rank.growth" else "rank.official"), fontSize = tvSp(20), fontWeight = FontWeight.Bold)
            Text(tvText("ui.rankLoaded", "count" to if (state.radarGrowth) growthCount else official?.items.orEmpty().size, "unit" to tvText("ui.dramaUnit")), color = HongguoColors.Muted, fontSize = tvSp(13))
        }
        if (state.radarGrowth) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = tvDp(11)), horizontalArrangement = Arrangement.spacedBy(tvDp(8))) {
                RadarMetric.entries.forEach { value -> RadarFilter(tvText(when (value) { RadarMetric.HEAT -> "rank.hotDaily"; RadarMetric.FAVORITES -> "rank.favoriteDaily"; RadarMetric.RATE -> "rank.hotRate" }), state.radarMetric == value, { viewModel.radarMetric(value) }, "radar-metric:${value.name}") }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = tvDp(11)), horizontalArrangement = Arrangement.spacedBy(tvDp(8))) {
                ContentKind.entries.forEach { kind -> RadarFilter(kindLabel(kind), state.radarContent == kind, { viewModel.radarContent(kind) }, "radar-type:${kind.name}") }
            }
        } else Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = tvDp(11)), horizontalArrangement = Arrangement.spacedBy(tvDp(8))) {
            RadarRankKind.entries.forEach { kind -> RadarFilter(tvText(when (kind) { RadarRankKind.HOT -> "rank.overall"; RadarRankKind.REAL -> "rank.real"; RadarRankKind.AI -> "rank.ai"; RadarRankKind.COMIC -> "rank.comic" }), state.radarKind == kind, { viewModel.radarKind(kind) }, "radar-kind:${kind.name}") }
        }
        if (state.results.loading && snapshot == null) { TvLoading(); return }
        if (state.results.failure != null && snapshot == null) { TvError(state.results.failure, viewModel::refresh); return }
        if (state.results.failure != null) TvButton(tvText("common.retry"), viewModel::refresh)
    }
}

@Composable
private fun RadarViewTab(text: String, selected: Boolean, onClick: () -> Unit, key: String) {
    RadarControl(text, selected, onClick, key, 40, 18, 15, 7)
}

@Composable
private fun RadarFilter(text: String, selected: Boolean, onClick: () -> Unit, key: String) {
    RadarControl(text, selected, onClick, key, 36, 15, 14, 18)
}

@Composable
private fun RadarControl(text: String, selected: Boolean, onClick: () -> Unit, key: String, height: Int, padding: Int, font: Int, radius: Int) {
    val shape = RoundedCornerShape(tvDp(radius))
    Button(onClick, Modifier.heightIn(min = tvDp(height)).tvFocus(key).semantics { this.selected = selected }.width(IntrinsicSize.Max).height(IntrinsicSize.Min),
        contentPadding = PaddingValues(horizontal = tvDp(padding)), shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = if (selected) HongguoColors.Accent else Color(0xFF20212A), contentColor = if (selected) Color.White else Color(0xFFAAAAB6), focusedContainerColor = if (selected) HongguoColors.Accent else Color(0xFF20212A), focusedContentColor = Color.White),
        border = ButtonDefaults.border(border = Border(BorderStroke(1.dp, if (selected) HongguoColors.Accent else Color(0xFF393B49)), shape = shape), focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = shape)),
    ) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text, fontSize = tvSp(font), maxLines = 1) } }
}

@Composable
private fun RadarHeader(growth: Boolean) {
    val labels = if (growth) listOf("rank.type", "rank.heat", "rank.hotDaily", "rank.growthRate", "rank.favoriteDaily", "rank.hot7Days") else listOf("rank.type", "rank.heat", "rank.hotDaily", "rank.favoriteDaily", "rank.score", "rank.onRank")
    Row(Modifier.fillMaxWidth().heightIn(min = tvDp(42)).background(Color(0xFF1B1C24)).padding(horizontal = tvDp(14)), horizontalArrangement = Arrangement.spacedBy(tvDp(13)), verticalAlignment = Alignment.CenterVertically) {
        RadarCells(growth, tvText("rank.rankPosition"), tvText("rank.dramaName"), labels.map { tvText(it) }, if (growth) null else tvText("rank.change"), heading = true)
    }
}

@Composable
private fun RadarCover(model: DiscoveryViewModel, list: androidx.compose.foundation.lazy.LazyListState, index: Int, id: String) {
    val visible by remember(list, index) { derivedStateOf {
        list.layoutInfo.visibleItemsInfo.any { it.index == index + 2 }
    } }
    var url by remember(id) { mutableStateOf<String?>(null) }
    LaunchedEffect(id, visible) {
        if (visible && url == null) {
            if (list.isScrollInProgress) {
                kotlinx.coroutines.delay(75)
                snapshotFlow { list.isScrollInProgress }.first { !it }
            }
            url = model.radarCover(id)
        }
    }
    Box(Modifier.width(tvDp(32)).height(tvDp(45)).clip(RoundedCornerShape(tvDp(4)))) {
        url?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

/** The whole table row is one remote target; fixed metric tracks stay readable while scrolling. */
@Composable
private fun RadarRow(viewModel: DiscoveryViewModel, list: androidx.compose.foundation.lazy.LazyListState, index: Int, id: String, title: String, rank: String, values: List<String>, delta: String? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(0.dp)
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = tvDp(58)).tvFocus("radar-result:$id").drawBehind { drawLine(Color.White.copy(alpha = .06f), Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) }.width(IntrinsicSize.Max).height(IntrinsicSize.Min),
        contentPadding = PaddingValues(horizontal = tvDp(14)), shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = Color.White.copy(alpha = .018f), contentColor = Color(0xFFD9D9E2), focusedContainerColor = HongguoColors.Accent.copy(alpha = .16f), focusedContentColor = Color.White),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = shape)),
    ) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tvDp(13))) {
            RadarCells(delta == null, rank, tvContent(title), values, delta, heading = false) { RadarCover(viewModel, list, index, id) }
        }
    }
}

@Composable
private fun RowScope.RadarCells(growth: Boolean, rank: String, title: String, values: List<String>, delta: String?, heading: Boolean, cover: (@Composable () -> Unit)? = null) {
    val muted = Color(0xFF898A96)
    Text(rank, Modifier.width(tvDp(46)), color = if (heading) muted else Color(0xFFF58CA2), fontSize = tvSp(if (heading) 13 else 16), fontWeight = if (heading) FontWeight.Normal else FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (!growth) Text(delta ?: "—", Modifier.width(tvDp(76)), color = if (heading) muted else if (delta?.startsWith("↑") == true) Color(0xFFFF6E6E) else if (delta?.startsWith("↓") == true) Color(0xFF75C995) else Color(0xFFA9AAB5), fontSize = tvSp(13), maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (heading) Spacer(Modifier.width(tvDp(32))) else cover?.invoke()
    Text(title, Modifier.weight(1f), color = if (heading) muted else Color.White, fontSize = tvSp(if (heading) 13 else 15), fontWeight = if (heading) FontWeight.Normal else FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    val widths = if (growth) listOf(58, 92, 100, 88, 100, 118) else listOf(58, 92, 100, 100, 54, 54)
    values.forEachIndexed { index, value ->
        Text(tvContent(value), Modifier.width(tvDp(widths[index])), color = if (heading) muted else if (index == 1) Color(0xFFFF9A45) else Color(0xFFC9CAD4), fontSize = tvSp(if (heading) 13 else 15), fontWeight = if (!heading && index == 1) FontWeight.Bold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
@Composable
private fun kindLabel(kind: ContentKind): String = tvText(when (kind) { ContentKind.ALL -> "rank.all"; ContentKind.REAL -> "rank.real"; ContentKind.AI -> "rank.ai"; ContentKind.COMIC -> "rank.comic"; ContentKind.UNKNOWN -> "rank.unknown" })
@Composable
private fun number(value: Long): String = when {
    value >= 100_000_000 -> String.format(Locale.ROOT, if (value >= 1_000_000_000) "%.1f" else "%.2f", value / 100_000_000.0).replace(Regex("\\.0+$"), "") + tvText("ui.unitBillion")
    value >= 10_000 -> String.format(Locale.ROOT, if (value >= 1_000_000) "%.0f" else "%.1f", value / 10_000.0).replace(Regex("\\.0+$"), "") + tvText("ui.unitTenThousand")
    else -> value.toString()
}
@Composable
private fun signed(value: Long): String = if (value > 0) "+${number(value)}" else number(value)

@Composable
internal fun optionLabel(id: String, fallback: String, heading: Boolean = false): String {
    val key = when (id) {
        "all", "" -> "common.all"; "short_play" -> "channel.real"; "comic_series" -> "channel.comic"; "ai_series" -> "rank.ai"; "hot_score" -> "search.sortHot"; "hot_collect" -> "search.sortFavorite"; "creation_status_0" -> "search.finished"; "creation_status_1" -> "search.ongoing"; "human" -> "channel.real"; "comic_series_rank" -> "channel.comic"; "ai_playlet" -> "rank.ai"
        "ranklist_hot_play_sc", "human_hot_play", "comic_series_hot_play", "ai_playlet_hot_play" -> "rank.hot"
        "ranklist_subscribe" -> "rank.reservation"; "ranklist_celebrity" -> "rank.actor"; "ranklist_actor_fans" -> "rank.starRank"
        "series_album" -> "modal.series"; "series_album_new_rank" -> "rank.newSeason"; "other" -> "rank.overall"
        "gender_male" -> "new.male"; "gender_female" -> "new.female"; "genre" -> "search.category"; "sort" -> "search.sort"
        "creation_status" -> "search.status"; "online_time" -> if (heading) "search.time" else "search.sortLatest"; "category_dim_theme" -> "search.theme"
        "category_dim_role" -> "search.role"; "category_dim_epoch" -> "search.background"; "gender" -> "search.audience"
        else -> null
    }
    return if (key != null) tvText(key) else tvContent(fallback)
}
