package rocks.aston.hongguotv.feature.discover

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import rocks.aston.hongguotv.core.designsystem.*
import rocks.aston.hongguotv.core.model.*
import java.util.Locale
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
fun DiscoveryRoute(viewModel: DiscoveryViewModel, destination: Destination, modifier: Modifier = Modifier, onSidebarFocus: () -> Unit = {}) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel, destination) { viewModel.enter(destination) }
    BackHandler(state.rankFilterOpen) { viewModel.closeRankFilters(false) }
    val ranks = state.destination is Destination.Ranks || state.destination == Destination.Radar
    val releases = state.destination is Destination.NewSeries || state.destination is Destination.Calendar
    val compact = LocalTvLayout.current.viewportWidth <= 1400
    Column(modifier.fillMaxSize().padding(start = tvDp(if (compact) 22 else 34), end = tvDp(if (compact) 22 else 34), top = tvDp(12), bottom = tvDp(50))) {
        TvPageHeader(tvText(when { ranks -> "rank.title"; releases -> "new.recommend"; else -> "search.title" })) {
            TvButton(tvText("common.refresh"), viewModel::refresh, focusKey = "discover:refresh")
        }
        if (ranks) {
            Row(horizontalArrangement = Arrangement.spacedBy(tvDp(8))) {
                TvChip(tvText("rank.official"), state.destination is Destination.Ranks, { viewModel.selectMode(Destination.Ranks()) }, focusKey = "rank-view:official")
                TvChip(tvText("rank.radar"), state.destination == Destination.Radar, { viewModel.selectMode(Destination.Radar) }, focusKey = "rank-view:radar")
            }
        }
        if (releases) {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TvChip(tvText("new.recommend"), state.destination is Destination.NewSeries, { viewModel.selectMode(Destination.NewSeries()) }, focusKey = "release-view:new")
                TvChip(tvText("new.calendar"), state.destination is Destination.Calendar, { viewModel.selectMode(Destination.Calendar()) }, focusKey = "release-view:calendar")
                val gender = when (val target = state.destination) { is Destination.NewSeries -> target.query.gender; is Destination.Calendar -> target.query.gender; else -> GenderFilter.ALL }
                if (state.destination is Destination.NewSeries) GenderFilter.entries.forEach { filter -> TvChip(tvText(when (filter) { GenderFilter.ALL -> "rank.all"; GenderFilter.MALE -> "new.male"; GenderFilter.FEMALE -> "new.female" }), filter == gender, { viewModel.selectGender(filter) }, focusKey = "release-gender:${filter.name}") }
            }
        }
        when (val target = state.destination) {
            Destination.Radar -> RadarContent(state, viewModel, Modifier.weight(1f))
            is Destination.Ranks -> {
                val rank = state.ranks.firstOrNull { it.id == target.query.rankId } ?: state.ranks.firstOrNull { it.selected } ?: state.ranks.firstOrNull()
                val sub = rank?.children?.firstOrNull { it.id == target.query.subRankId } ?: rank?.children?.firstOrNull { it.selected } ?: rank?.children?.firstOrNull()
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = tvDp(10), bottom = tvDp(22)), horizontalArrangement = Arrangement.spacedBy(tvDp(28)), verticalAlignment = Alignment.CenterVertically) {
                    if (rank?.panels?.isNotEmpty() == true || rank?.backgrounds?.isNotEmpty() == true || sub?.panels?.isNotEmpty() == true || sub?.backgrounds?.isNotEmpty() == true) TvButton(tvText("rank.filter"), viewModel::openRankFilters, focusKey = "rank:filter")
                    state.ranks.forEach { option -> RankKindTab(optionLabel(option.id, option.label), rank?.id == option.id, { viewModel.selectRank(option) }, "rank-kind:${option.id}") }
                }
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(tvDp(if (compact) 18 else 32))) {
                    Column(Modifier.width(tvDp(if (compact) 140 else 160)).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(tvDp(6))) {
                        rank?.children.orEmpty().forEach { child -> RankSubnavButton(optionLabel(child.id, child.label), sub?.id == child.id, { viewModel.selectRankSub(child) }, "rank-sub:${child.id}") }
                    }
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        Row(Modifier.fillMaxWidth().heightIn(min = tvDp(48)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tvDp(13))) {
                            Text(sub?.let { optionLabel(it.id, it.label) } ?: tvText("rank.hot"), fontSize = tvSp(22), fontWeight = FontWeight.Bold)
                            Text(tvText("ui.rankLoaded", "count" to state.results.items.size, "unit" to tvText(if (state.results.items.firstOrNull()?.actorId != null) "ui.personUnit" else "ui.dramaUnit")), color = Color(0xFF767783), fontSize = tvSp(13))
                        }
                        RankedList(state.results, viewModel, Modifier.weight(1f))
                    }
                }
            }
            is Destination.Calendar -> {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = tvDp(4), end = tvDp(4), top = tvDp(4), bottom = tvDp(20)), horizontalArrangement = Arrangement.spacedBy(tvDp(10))) {
                    state.calendar?.dates.orEmpty().forEach { date -> CalendarDay(date, state.calendar?.currentDate, date == (target.query.date ?: state.calendar?.defaultDate), { viewModel.selectDate(date) }) }
                }
                PublicationList(state, viewModel, Modifier.weight(1f))
            }
            is Destination.Category -> {
                FilterRows(state.filters, target.query.filters, viewModel::selectCategory, "category-filter")
                CatalogResults(state.results, viewModel::play, viewModel::refresh, viewModel::loadMore, Modifier.weight(1f), "category-result", onSidebarFocus)
            }
            else -> CatalogResults(state.results, viewModel::play, viewModel::refresh, viewModel::loadMore, Modifier.weight(1f), "new-result", onSidebarFocus, TvPosterStyle.NEW)
        }
        state.mutationFailure?.let { Text(it.message, color = HongguoColors.Accent, fontSize = tvSp(16)) }
    }
    if (state.rankFilterOpen) {
        val rank = state.ranks.firstOrNull { it.id == state.rankDraft.rankId } ?: state.ranks.firstOrNull { it.selected } ?: state.ranks.firstOrNull()
        val sub = rank?.children?.firstOrNull { it.id == state.rankDraft.subRankId } ?: rank?.children?.firstOrNull { it.selected }
        Dialog(onDismissRequest = { viewModel.closeRankFilters(false) }) {
            Column(Modifier.width(tvDp(760)).background(HongguoColors.Surface, RoundedCornerShape(tvDp(20))).padding(tvDp(24))) {
                Text(tvText("rank.filterTitle"), fontSize = tvSp(26))
                Column(Modifier.heightIn(max = tvDp(280)).verticalScroll(rememberScrollState())) {
                    state.ranks.forEach { group ->
                        Text(optionLabel(group.id, group.label), Modifier.padding(top = tvDp(10)), color = HongguoColors.Muted, fontSize = tvSp(16))
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            group.children.forEach { child -> TvChip(optionLabel(child.id, child.label), state.rankDraft.rankId == group.id && state.rankDraft.subRankId == child.id, { viewModel.draftRank(group, child) }, focusKey = "rank-draft:${group.id}:${child.id}") }
                        }
                    }
                }
                FilterRows((rank?.panels.orEmpty() + sub?.panels.orEmpty()).distinctBy { it.type }, state.rankDraft.panelSelections, { row, option -> viewModel.draftFilter(row, option, false) }, "rank-panel")
                FilterRows((rank?.backgrounds.orEmpty() + sub?.backgrounds.orEmpty()).distinctBy { it.type }, state.rankDraft.backgroundSelections, { row, option -> viewModel.draftFilter(row, option, true) }, "rank-background")
                Row(horizontalArrangement = Arrangement.spacedBy(tvDp(12))) {
                    TvButton(tvText("common.cancel"), { viewModel.closeRankFilters(false) }, focusKey = "rank-filter:cancel")
                    TvButton(tvText("common.confirm"), { viewModel.closeRankFilters(true) }, focusKey = "rank-filter:apply")
                }
            }
        }
    }
}

@Composable
private fun RankKindTab(text: String, selected: Boolean, onClick: () -> Unit, focusKey: String) {
    val shape = RoundedCornerShape(tvDp(5))
    Button(onClick, Modifier.heightIn(min = tvDp(43)).tvFocus(focusKey).drawBehind {
        if (selected) drawLine(HongguoColors.Accent, Offset(0f, size.height - 1.5.dp.toPx()), Offset(size.width, size.height - 1.5.dp.toPx()), 3.dp.toPx())
    }, contentPadding = PaddingValues(horizontal = tvDp(3)), shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = Color.Transparent, contentColor = if (selected) Color.White else Color(0xFF9C9CA8), focusedContainerColor = Color.Transparent, focusedContentColor = Color.White),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = shape)),
    ) { Text(text, fontSize = tvSp(17), maxLines = 1) }
}

@Composable
private fun RankSubnavButton(text: String, selected: Boolean, onClick: () -> Unit, focusKey: String) {
    val shape = RoundedCornerShape(tvDp(11))
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = tvDp(48)).tvFocus(focusKey), contentPadding = PaddingValues(horizontal = tvDp(26)),
        shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = if (selected) HongguoColors.Selected else Color.Transparent, contentColor = if (selected) HongguoColors.Accent else Color(0xFFB8B8C2), focusedContainerColor = Color.White.copy(alpha = .14f), focusedContentColor = Color.White),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = shape)),
    ) { Text(text, Modifier.fillMaxWidth(), fontSize = tvSp(16), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal) }
}

@Composable
private fun RankedList(state: CatalogUiState, viewModel: DiscoveryViewModel, modifier: Modifier) {
    if (state.loading && state.items.isEmpty()) { TvLoading(modifier); return }
    if (state.failure != null && !state.hasLoaded) { TvError(state.failure, viewModel::refresh, modifier); return }
    if (state.items.isEmpty() && !state.hasMore && state.failure == null) { TvEmpty(tvText("rank.noContent"), modifier = modifier); return }
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(tvDp(2)), contentPadding = PaddingValues(bottom = tvDp(18))) {
        items(state.items, key = { it.seriesId }) { drama ->
            val compact = LocalTvLayout.current.viewportWidth <= 1400
            val position = drama.rank ?: state.items.indexOf(drama) + 1
            Row(Modifier.fillMaxWidth().padding(top = tvDp(12), bottom = tvDp(12), end = tvDp(10)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tvDp(if (compact) 12 else 18))) {
                Text("$position", Modifier.width(tvDp(if (compact) 34 else 42)), color = when (position) { 1 -> Color(0xFFFF413E); 2 -> Color(0xFFFF8C2E); 3 -> Color(0xFFFFC61C); else -> Color(0xFF858691) }, fontSize = tvSp(28), fontWeight = FontWeight.Bold)
                var cover by remember(drama.cover, drama.coverFallback) { mutableStateOf(drama.cover) }
                AsyncImage(cover, tvContent(drama.title), Modifier.width(tvDp(if (compact) 98 else 116)).height(tvDp(if (compact) 132 else 150)), contentScale = ContentScale.Crop, onError = { drama.coverFallback?.let { cover = it } })
                Column(Modifier.weight(1f)) {
                    Text(tvContent(drama.title), fontSize = tvSp(19), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(tvContent(drama.tags.joinToString(" · ")), color = Color(0xFF9E9FAA), fontSize = tvSp(13), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(tvContent(drama.intro), color = Color(0xFF777985), fontSize = tvSp(13), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(tvContent(drama.heat ?: drama.favoriteText ?: drama.likeText ?: ""), color = Color(0xFFFF8B25), fontSize = tvSp(15), fontWeight = FontWeight.Bold)
                }
                Column(Modifier.width(tvDp(if (compact) 82 else 94)), verticalArrangement = Arrangement.spacedBy(tvDp(6)), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (drama.actorId != null) RankAction(tvText("ui.viewWorks"), { viewModel.play(drama) }, "rank-result:${drama.seriesId}")
                    else {
                        RankAction(tvText("common.play"), { viewModel.play(drama) }, "rank-result:${drama.seriesId}")
                        RankAction(tvText("common.detail"), { viewModel.detail(drama) }, "rank-detail:${drama.seriesId}", secondary = true)
                    }
                }
            }
        }
        item { PageTail(state, viewModel::loadMore) }
    }
}

@Composable
private fun RankAction(text: String, onClick: () -> Unit, focusKey: String, secondary: Boolean = false) {
    val shape = RoundedCornerShape(tvDp(7))
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = tvDp(if (secondary) 28 else 39)).tvFocus(focusKey),
        contentPadding = PaddingValues(horizontal = tvDp(if (secondary) 0 else 13)), shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = if (secondary) Color.Transparent else HongguoColors.Accent, contentColor = if (secondary) Color(0xFF8D8E9A) else Color.White, focusedContainerColor = if (secondary) Color.White.copy(alpha = .08f) else HongguoColors.Accent, focusedContentColor = Color.White),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = shape)),
    ) { Text(text, fontSize = tvSp(14), maxLines = 1) }
}

@Composable
internal fun CalendarDay(date: String, currentDate: String?, selected: Boolean, onClick: () -> Unit) {
    val parsed = remember(date) { runCatching { LocalDate.parse(date, DateTimeFormatter.BASIC_ISO_DATE) }.getOrNull() }
    val weekday = parsed?.dayOfWeek?.value?.rem(7)
    val weekLabel = if (date == currentDate) tvText("ui.today") else if (weekday != null) tvText("ui.weekPrefix") + tvText("ui.weekday$weekday") else date
    val shape = RoundedCornerShape(tvDp(13))
    Button(onClick, Modifier.width(tvDp(88)).heightIn(min = tvDp(70)).tvFocus("calendar-date:$date").semantics { this.selected = selected },
        contentPadding = PaddingValues(horizontal = tvDp(6), vertical = tvDp(8)), shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = if (selected) HongguoColors.Accent else Color(0xFF1B1C24), contentColor = if (selected) Color.White else Color(0xFF9C9DA8), focusedContainerColor = if (selected) HongguoColors.Accent else Color(0xFF1B1C24), focusedContentColor = Color.White),
        border = ButtonDefaults.border(border = Border(BorderStroke(1.dp, if (selected) HongguoColors.Accent else Color(0xFF373846)), shape = shape), focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = shape)),
    ) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(weekLabel, fontSize = tvSp(13), maxLines = 1)
            Text(parsed?.let { "${it.monthValue}/${it.dayOfMonth}" } ?: date, Modifier.padding(top = tvDp(4)), color = if (selected) Color.White else Color(0xFFD7D7DF), fontSize = tvSp(16), maxLines = 1, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun PublicationList(state: DiscoveryUiState, viewModel: DiscoveryViewModel, modifier: Modifier) {
    val page = state.results
    if (page.loading && page.items.isEmpty()) { TvLoading(modifier); return }
    if (page.failure != null && !page.hasLoaded) { TvError(page.failure, viewModel::refresh, modifier); return }
    if (page.items.isEmpty() && !page.hasMore && page.failure == null) { TvEmpty(modifier = modifier); return }
    LazyColumn(modifier, contentPadding = PaddingValues(tvDp(8)), verticalArrangement = Arrangement.spacedBy(tvDp(12))) {
        items(page.items, key = { it.seriesId }) { drama ->
            Row(Modifier.fillMaxWidth().background(HongguoColors.Surface, RoundedCornerShape(tvDp(10))).padding(tvDp(12)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tvDp(18))) {
                AsyncImage(drama.cover, tvContent(drama.title), Modifier.width(tvDp(86)).height(tvDp(120)), contentScale = ContentScale.Crop)
                Column(Modifier.weight(1f)) {
                    Text(tvContent(drama.title), fontSize = tvSp(24))
                    Text(tvContent(drama.publishText ?: ""), color = HongguoColors.Accent, fontSize = tvSp(18))
                    Text(tvContent(drama.intro), maxLines = 2, overflow = TextOverflow.Ellipsis, color = HongguoColors.Muted, fontSize = tvSp(16))
                }
                if (drama.upcoming) TvButton(tvText(if (drama.reserved) "ui.cancelReservation" else "ui.reserve"), { viewModel.reserve(drama) }, enabled = drama.seriesId !in state.mutationIds && !drama.reservationId.isNullOrBlank(), focusKey = "calendar-result:${drama.seriesId}")
                else TvButton(tvText("common.play"), { viewModel.play(drama) }, focusKey = "calendar-result:${drama.seriesId}")
                TvButton(tvText("common.detail"), { viewModel.detail(drama) }, focusKey = "calendar-detail:${drama.seriesId}")
            }
        }
        item { PageTail(page, viewModel::loadMore) }
    }
}

@Composable
private fun PageTail(state: CatalogUiState, onMore: () -> Unit) {
    if (state.loadingMore) Text(tvText("common.loadingShort"), fontSize = tvSp(16))
    else if (state.failure != null) TvButton(tvText("common.retry"), onMore)
    else if (state.hasMore) TvButton(tvText("content.loadMore"), onMore, onFocused = onMore)
}

@Composable
private fun RadarContent(state: DiscoveryUiState, viewModel: DiscoveryViewModel, modifier: Modifier) {
    Column(modifier) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = tvDp(8))) {
            TvChip(tvText("rank.official"), !state.radarGrowth, { viewModel.radarView(false) }, focusKey = "radar-view:official")
            TvChip(tvText("rank.growth"), state.radarGrowth, { viewModel.radarView(true) }, focusKey = "radar-view:growth")
        }
        if (state.radarGrowth) {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                RadarMetric.entries.forEach { metric -> TvChip(tvText(when (metric) { RadarMetric.HEAT -> "rank.hotDaily"; RadarMetric.FAVORITES -> "rank.favoriteDaily"; RadarMetric.RATE -> "rank.hotRate" }), state.radarMetric == metric, { viewModel.radarMetric(metric) }, focusKey = "radar-metric:${metric.name}") }
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                ContentKind.entries.forEach { kind -> TvChip(kindLabel(kind), state.radarContent == kind, { viewModel.radarContent(kind) }, focusKey = "radar-type:${kind.name}") }
            }
        } else Row(Modifier.horizontalScroll(rememberScrollState())) {
            RadarRankKind.entries.forEach { kind -> TvChip(tvText(when (kind) { RadarRankKind.HOT -> "rank.overall"; RadarRankKind.REAL -> "rank.real"; RadarRankKind.AI -> "rank.ai"; RadarRankKind.COMIC -> "rank.comic" }), state.radarKind == kind, { viewModel.radarKind(kind) }, focusKey = "radar-kind:${kind.name}") }
        }
        val snapshot = state.radar
        if (state.results.loading && snapshot == null) { TvLoading(); return }
        if (state.results.failure != null && snapshot == null) { TvError(state.results.failure, viewModel::refresh); return }
        val official = snapshot?.ranks?.get(state.radarKind)
        val growth = radarGrowth(snapshot, state.radarContent, state.radarMetric)
        Row(Modifier.padding(vertical = tvDp(10)), horizontalArrangement = Arrangement.spacedBy(tvDp(13))) {
            val date = if (state.radarGrowth) snapshot?.growth?.date else official?.date
            date?.let { Text(it, color = HongguoColors.Muted, fontSize = tvSp(14)) }
            Text(tvText("ui.rankLoaded", "count" to if (state.radarGrowth) growth.size else official?.items.orEmpty().size, "unit" to tvText("ui.dramaUnit")), color = HongguoColors.Muted, fontSize = tvSp(14))
        }
        if (state.results.failure != null) TvButton(tvText("common.retry"), viewModel::refresh)
        BoxWithConstraints(Modifier.weight(1f)) {
            val tableWidth = maxOf(maxWidth, tvDp(if (state.radarGrowth) 931 else 1002))
            val horizontal = rememberScrollState()
            val scope = rememberCoroutineScope()
            val step = with(LocalDensity.current) { tvDp(220).roundToPx() }
            Box(Modifier.fillMaxSize().horizontalScroll(horizontal).onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) false
                else if (event.key == Key.DirectionRight && horizontal.value < horizontal.maxValue) {
                    scope.launch { horizontal.animateScrollTo((horizontal.value + step).coerceAtMost(horizontal.maxValue)) }; true
                } else if (event.key == Key.DirectionLeft && horizontal.value > 0) {
                    scope.launch { horizontal.animateScrollTo((horizontal.value - step).coerceAtLeast(0)) }; true
                } else false
            }) {
            LazyColumn(Modifier.width(tableWidth).fillMaxHeight().border(1.dp, Color.White.copy(alpha = .08f), RoundedCornerShape(tvDp(10)))) {
            if (state.radarGrowth) {
                item { RadarHeader(true) }
                items(growth, key = { it.seriesId }) { item ->
                    RadarRow(item.seriesId, item.title, "${growth.indexOf(item) + 1}", listOf(kindLabel(item.kind), number(item.heat), signed(item.deltaHeat), String.format(Locale.ROOT, "%.2f%%", item.heatRate * 100).replace(".00%", "%"), signed(item.deltaFavorites), item.sevenDayHeat?.let { signed(it) } ?: "—")) { viewModel.play(Drama(item.seriesId, item.title)) }
                }
                if (growth.isEmpty()) item { Text(tvText("ui.radarGrowthEmpty"), Modifier.padding(tvDp(24))) }
            } else {
                item { RadarHeader(false) }
                items(official?.items.orEmpty(), key = { it.seriesId }) { item ->
                    val metrics = snapshot?.growth?.items?.firstOrNull { it.seriesId == item.seriesId }
                    val type = when (state.radarKind) { RadarRankKind.HOT -> metrics?.kind ?: ContentKind.UNKNOWN; RadarRankKind.REAL -> ContentKind.REAL; RadarRankKind.AI -> ContentKind.AI; RadarRankKind.COMIC -> ContentKind.COMIC }
                    val delta = item.delta?.let { if (it > 0) "↑ $it" else if (it < 0) "↓ ${-it}" else "— ${tvText("ui.flat")}" } ?: tvText("ui.newRank")
                    RadarRow(item.seriesId, item.title, item.rank.toString(), listOf(kindLabel(type), metrics?.heat?.let { number(it) } ?: "—", metrics?.deltaHeat?.let { signed(it) } ?: "—", metrics?.deltaFavorites?.let { signed(it) } ?: "—", metrics?.score?.toString() ?: "—", item.streak?.let { tvText("ui.daysOnRank", "days" to it) } ?: "—"), delta) { viewModel.play(Drama(item.seriesId, item.title)) }
                }
                if (official?.items.isNullOrEmpty()) item { Text(tvText("ui.radarOfficialEmpty"), Modifier.padding(tvDp(24))) }
            }
        }
            }
        }
    }
}

@Composable
private fun RadarHeader(growth: Boolean) {
    val labels = if (growth) listOf("rank.type", "rank.heat", "rank.hotDaily", "rank.growthRate", "rank.favoriteDaily", "rank.hot7Days") else listOf("rank.type", "rank.heat", "rank.hotDaily", "rank.favoriteDaily", "rank.score", "rank.onRank")
    Row(Modifier.fillMaxWidth().heightIn(min = tvDp(42)).background(Color(0xFF1B1C24)).padding(horizontal = tvDp(14)), horizontalArrangement = Arrangement.spacedBy(tvDp(13)), verticalAlignment = Alignment.CenterVertically) {
        RadarCells(growth, tvText("rank.rankPosition"), tvText("rank.dramaName"), labels.map { tvText(it) }, if (growth) null else tvText("rank.change"), heading = true)
    }
}

/** The whole table row is one remote target; fixed metric tracks stay readable while scrolling. */
@Composable
private fun RadarRow(id: String, title: String, rank: String, values: List<String>, delta: String? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(0.dp)
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = tvDp(58)).tvFocus("radar-result:$id").drawBehind { drawLine(Color.White.copy(alpha = .06f), Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) },
        contentPadding = PaddingValues(horizontal = tvDp(14)), shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = Color.White.copy(alpha = .018f), contentColor = Color(0xFFD9D9E2), focusedContainerColor = HongguoColors.Accent.copy(alpha = .16f), focusedContentColor = Color.White),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = shape)),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tvDp(13))) {
            RadarCells(delta == null, rank, tvContent(title), values, delta, heading = false)
        }
    }
}

@Composable
private fun RowScope.RadarCells(growth: Boolean, rank: String, title: String, values: List<String>, delta: String?, heading: Boolean) {
    val muted = Color(0xFF898A96)
    Text(rank, Modifier.width(tvDp(46)), color = if (heading) muted else Color(0xFFF58CA2), fontSize = tvSp(if (heading) 13 else 16), fontWeight = if (heading) FontWeight.Normal else FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (!growth) Text(delta ?: "—", Modifier.width(tvDp(76)), color = if (heading) muted else if (delta?.startsWith("↑") == true) Color(0xFFFF6E6E) else if (delta?.startsWith("↓") == true) Color(0xFF75C995) else Color(0xFFA9AAB5), fontSize = tvSp(13), maxLines = 1, overflow = TextOverflow.Ellipsis)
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
