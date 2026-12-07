package rocks.aston.hongguotv.feature.detail

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.LocalContentColor
import coil3.compose.AsyncImage
import rocks.aston.hongguotv.core.designsystem.*
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.feature.R

/** Root chooses regular dialog or 320px playback drawer and synchronizes the media viewport. */
@Composable
fun DetailRoute(
    viewModel: DetailViewModel,
    seriesId: String,
    contentType: String = "1004",
    drawer: Boolean = false,
    activeVideoId: String? = null,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    initialSection: DetailSection = DetailSection.EPISODES,
    resumePresentation: Boolean = false,
    presentationId: Long = 0,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var initialEpisodeFocusPending by rememberSaveable(presentationId) { mutableStateOf(true) }
    LaunchedEffect(viewModel, seriesId, contentType, activeVideoId, initialSection, resumePresentation, presentationId) { viewModel.open(seriesId, contentType, activeVideoId, initialSection, resumePresentation, presentationId) }
    DisposableEffect(viewModel, presentationId) { onDispose { viewModel.pause(presentationId) } }
    BackHandler { if (state.castOpen) viewModel.cast(false) else onDismiss() }
    val frame = RoundedCornerShape(tvDp(if (drawer) 0 else 18))
    Column(modifier.fillMaxSize().clip(frame).background(Color(0xFF202126)).border(1.dp, Color.White.copy(alpha = .15f), frame).focusGroup()) {
        val detail = state.detail
        DetailHeader(detail, state, viewModel, drawer, onDismiss)
        when {
            state.loading && detail == null -> TvLoading(Modifier.weight(1f))
            state.failure != null && detail == null -> TvError(state.failure!!, viewModel::retry, Modifier.weight(1f))
            detail == null -> TvEmpty(modifier = Modifier.weight(1f))
            else -> {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = tvDp(if (drawer) 16 else 24), end = tvDp(if (drawer) 16 else 24), top = tvDp(8)), horizontalArrangement = Arrangement.spacedBy(tvDp(16))) {
                    DetailTab.entries.filter { !drawer || it == DetailTab.EPISODES || it == DetailTab.SEASONS }.forEach { tab -> DetailTabButton(tvText(tab.labelKey()), state.tab == tab, { viewModel.selectTab(tab) }, "detail-tab:${tab.name}") }
                }
                when (state.tab) {
                    DetailTab.EPISODES -> {
                        Text(tvText("content.currentEpisodeTotal", "episode" to state.rememberedEpisode, "count" to detail.episodes.size), Modifier.padding(start = tvDp(if (drawer) 18 else 24), top = tvDp(if (drawer) 12 else 18), bottom = tvDp(if (drawer) 8 else 12)), color = HongguoColors.Muted, fontSize = tvSp(if (drawer) 14 else 16))
                        EpisodeGrid(detail, state, drawer, Modifier.weight(1f), initialEpisodeFocusPending && !resumePresentation, { initialEpisodeFocusPending = false }) { viewModel.play(it) }
                    }
                    DetailTab.SEASONS -> SeasonsList(state, viewModel, drawer, Modifier.weight(1f))
                    DetailTab.REVIEWS -> Reviews(detail.reviews, Modifier.weight(1f))
                    DetailTab.RELATED -> TvPosterGrid(detail.related, viewModel::related, Modifier.weight(1f), focusZone = "detail-related", style = TvPosterStyle.RELATED)
                }
                state.mutationFailure?.let { Text(it.message, Modifier.padding(top = tvDp(8)), color = HongguoColors.Accent, fontSize = tvSp(15)) }
            }
        }
    }
    if (state.castOpen && state.detail != null) Dialog(onDismissRequest = { viewModel.cast(false) }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val config = LocalConfiguration.current
        val shape = RoundedCornerShape(tvDp(10))
        Column(Modifier.width(tvDp(minOf(760, (config.screenWidthDp * .94f).toInt()))).heightIn(max = tvDp((config.screenHeightDp * .78f).toInt())).background(Color(0xFF24252E), shape).border(1.dp, Color(0xFF484A56), shape).padding(tvDp(20))) {
            Row(Modifier.fillMaxWidth().padding(bottom = tvDp(12)), verticalAlignment = Alignment.CenterVertically) {
                Text(tvText("ui.allActors"), Modifier.weight(1f), fontSize = tvSp(20), fontWeight = FontWeight.Bold)
                DetailCloseButton({ viewModel.cast(false) }, "detail-cast:close", 42)
            }
            AllCastGrid(state.detail!!.actors, viewModel::actor, Modifier.weight(1f, fill = false))
        }
    }
}

@Composable
private fun DetailHeader(detail: SeriesDetail?, state: DetailUiState, viewModel: DetailViewModel, drawer: Boolean, onDismiss: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = tvDp(if (drawer) 112 else 138)).padding(horizontal = tvDp(if (drawer) 16 else 24), vertical = tvDp(if (drawer) 14 else 16)), horizontalArrangement = Arrangement.spacedBy(tvDp(if (drawer) 12 else 16)), verticalAlignment = Alignment.Top) {
        if (!drawer) AsyncImage(detail?.drama?.cover, null, Modifier.width(tvDp(76)).height(tvDp(106)).clip(RoundedCornerShape(tvDp(6))).background(Color(0xFF30313A)), contentScale = ContentScale.Crop)
        Column(Modifier.weight(1f)) {
            if (drawer) {
                DetailTitle(detail)
                if (detail != null) Row(Modifier.padding(top = tvDp(8))) { DetailActions(detail, state, viewModel, true) }
            } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tvDp(18))) {
                Column(Modifier.weight(1f)) { DetailTitle(detail) }
                if (detail != null) DetailActions(detail, state, viewModel, false)
            }
            if (!drawer && !detail?.drama?.intro.isNullOrBlank()) Text(tvContent(detail!!.drama.intro), Modifier.padding(top = tvDp(9)), color = Color(0xFFD0D0D8), fontSize = tvSp(14), maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        DetailCloseButton(onDismiss, "detail:close", if (drawer) 42 else 46)
    }
    if (!drawer && !detail?.actors.isNullOrEmpty()) Row(Modifier.fillMaxWidth().heightIn(min = tvDp(62)).horizontalScroll(rememberScrollState()).padding(horizontal = tvDp(24), vertical = tvDp(8)), horizontalArrangement = Arrangement.spacedBy(tvDp(8)), verticalAlignment = Alignment.CenterVertically) {
        Text(tvText("ui.cast"), color = Color(0xFF9FA0AC), fontSize = tvSp(14))
        detail!!.actors.take(4).forEach { actor -> ActorButton(actor, { viewModel.actor(actor) }) }
        val shape = RoundedCornerShape(tvDp(6))
        Button({ viewModel.cast(true) }, Modifier.heightIn(min = tvDp(36)).tvFocus("detail:all-cast"), contentPadding = PaddingValues(horizontal = tvDp(10)),
            shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
            colors = ButtonDefaults.colors(containerColor = Color.Transparent, contentColor = Color(0xFFF58CA2), focusedContainerColor = Color.Transparent, focusedContentColor = Color.White),
            border = ButtonDefaults.border(border = Border(BorderStroke(1.dp, HongguoColors.Accent.copy(alpha = .45f)), shape = shape), focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = shape)),
        ) { Text(tvText("ui.allActors"), fontSize = tvSp(13), maxLines = 1) }
    }
}

@Composable
private fun DetailTitle(detail: SeriesDetail?) {
    Text(tvContent(detail?.drama?.title ?: tvText("modal.selectEpisode")), fontSize = tvSp(24), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
    detail?.drama?.let { drama -> Text(tvContent(listOfNotNull(drama.episodeCount.takeIf { it > 0 }?.let { tvText("content.episodeCount", "count" to it) }, drama.score, drama.tags.take(3).joinToString(" · ").takeIf { it.isNotBlank() }).joinToString(" · ")), Modifier.padding(top = tvDp(6)), color = Color(0xFFA9A9B3), fontSize = tvSp(14), maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

@Composable
private fun DetailActions(detail: SeriesDetail, state: DetailUiState, viewModel: DetailViewModel, drawer: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(tvDp(8))) {
        DetailAction(tvText(if (state.followed) "ui.followed" else "ui.follow"), R.drawable.detail_ic_follow, state.followed, !state.mutationPending, drawer, viewModel::follow, "detail:follow")
        DetailAction(tvText(if (state.favorite) "ui.favorited" else "ui.favorite"), R.drawable.detail_ic_favorite, state.favorite, !state.mutationPending, drawer, viewModel::favorite, "detail:favorite")
        if (detail.drama.upcoming) TvButton(tvText(if (detail.drama.reserved) "ui.cancelReservation" else "ui.reserve"), { viewModel.reserve() }, enabled = !state.mutationPending && !detail.drama.reservationId.isNullOrBlank(), focusKey = "detail:reserve")
    }
}

@Composable
private fun DetailAction(text: String, icon: Int, selected: Boolean, enabled: Boolean, drawer: Boolean, onClick: () -> Unit, focusKey: String) {
    val shape = RoundedCornerShape(tvDp(7))
    Button(onClick, Modifier.heightIn(min = tvDp(if (drawer) 36 else 40)).widthIn(min = tvDp(if (drawer) 76 else 82)).tvFocus(focusKey).semantics { this.selected = selected }, enabled = enabled,
        contentPadding = PaddingValues(horizontal = tvDp(11)), shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = if (selected) HongguoColors.Accent.copy(alpha = .24f) else Color(0xFF30313A), contentColor = Color(0xFFDEDEE6), focusedContainerColor = Color(0xFF30313A), focusedContentColor = Color.White),
        border = ButtonDefaults.border(border = Border(BorderStroke(1.dp, if (selected) HongguoColors.Accent else Color(0xFF494A56)), shape = shape), focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = shape)),
    ) {
        Image(painterResource(icon), null, Modifier.size(tvDp(18)), colorFilter = ColorFilter.tint(LocalContentColor.current))
        Text(text, Modifier.padding(start = tvDp(7)), fontSize = tvSp(14), maxLines = 1)
    }
}

@Composable
private fun DetailCloseButton(onClick: () -> Unit, focusKey: String, size: Int) {
    val label = tvText("common.close")
    Button(onClick, Modifier.size(tvDp(size)).tvFocus(focusKey).semantics { contentDescription = label }, contentPadding = PaddingValues(0.dp),
        shape = ButtonDefaults.shape(RoundedCornerShape(tvDp(8))), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = Color.White.copy(alpha = .1f), contentColor = Color.White),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = RoundedCornerShape(tvDp(8)))),
    ) { Text("×", fontSize = tvSp(26)) }
}

@Composable
private fun DetailTabButton(text: String, selected: Boolean, onClick: () -> Unit, focusKey: String) {
    val shape = RoundedCornerShape(tvDp(6))
    Button(onClick, Modifier.heightIn(min = tvDp(46)).tvFocus(focusKey).semantics { this.selected = selected }.drawBehind {
        if (selected) drawLine(HongguoColors.Accent, Offset(0f, size.height - 1.5.dp.toPx()), Offset(size.width, size.height - 1.5.dp.toPx()), 3.dp.toPx())
    }, contentPadding = PaddingValues(horizontal = tvDp(12)), shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = Color.Transparent, contentColor = if (selected) Color.White else Color(0xFFA9A9B3), focusedContainerColor = Color.Transparent, focusedContentColor = Color.White),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = shape)),
    ) { Text(text, fontSize = tvSp(19)) }
}

@Composable
private fun EpisodeGrid(detail: SeriesDetail, state: DetailUiState, drawer: Boolean, modifier: Modifier, requestInitialFocus: Boolean, onInitialFocus: () -> Unit, onEpisode: (Episode) -> Unit) {
    val grid = rememberLazyGridState()
    val registry = LocalTvFocusRegistry.current
    val current = highlightedEpisode(detail, state.activeVideoId, state.rememberedEpisode)
    if (detail.episodes.isEmpty()) { TvEmpty(tvText("content.noPlayableEpisodes"), modifier = modifier); return }
    LaunchedEffect(detail.drama.seriesId, detail.episodes, current, state.castOpen, requestInitialFocus) {
        if (!requestInitialFocus || state.castOpen) return@LaunchedEffect
        val index = detail.episodes.indexOfFirst { it.index == current }.coerceAtLeast(0)
        grid.scrollToItem(index)
        registry?.request("detail-episode:${detail.episodes[index].videoId}")
        onInitialFocus()
    }
    LazyVerticalGrid(columns = GridCells.Adaptive(tvDp(58)), modifier = modifier, state = grid, contentPadding = PaddingValues(start = tvDp(if (drawer) 18 else 24), end = tvDp(if (drawer) 18 else 24), top = tvDp(12), bottom = tvDp(if (drawer) 20 else 22)), horizontalArrangement = Arrangement.spacedBy(tvDp(8)), verticalArrangement = Arrangement.spacedBy(tvDp(8))) {
        items(detail.episodes, key = { it.videoId }) { episode ->
            val selected = episode.index == current
            val label = "${episode.index}${if (episode.locked) " · ${tvText("ui.unavailable")}" else ""}"
            val shape = RoundedCornerShape(tvDp(6))
            Button({ onEpisode(episode) }, Modifier.fillMaxWidth().height(tvDp(38)).tvFocus("detail-episode:${episode.videoId}").semantics { this.selected = selected; contentDescription = label },
                contentPadding = PaddingValues(horizontal = tvDp(4)), shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
                colors = ButtonDefaults.colors(containerColor = if (selected) HongguoColors.Accent else Color.White.copy(alpha = .1f), contentColor = Color(0xFFEEEEF3), focusedContainerColor = if (selected) HongguoColors.Accent else Color.White.copy(alpha = .16f), focusedContentColor = Color.White),
                border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = shape)),
            ) { Text(label, fontSize = tvSp(14), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

@Composable
private fun SeasonsList(state: DetailUiState, viewModel: DetailViewModel, drawer: Boolean, modifier: Modifier) {
    if (state.seasonsLoading) { TvLoading(modifier); return }
    if (state.seasonsFailure != null) { TvError(state.seasonsFailure, viewModel::loadSeasons, modifier); return }
    if (state.seasons.isEmpty()) { TvEmpty(tvText("ui.noOtherSeasons"), modifier = modifier); return }
    LazyColumn(modifier, contentPadding = PaddingValues(horizontal = tvDp(if (drawer) 14 else 24), vertical = tvDp(if (drawer) 12 else 18)), verticalArrangement = Arrangement.spacedBy(tvDp(if (drawer) 8 else 12))) {
        items(state.seasons, key = { it.drama.seriesId }) { season ->
            val selected = season.drama.seriesId == state.seriesId
            val shape = RoundedCornerShape(tvDp(if (drawer) 8 else 10))
            Button({ viewModel.season(season) }, Modifier.fillMaxWidth().heightIn(min = tvDp(if (drawer) 76 else 108)).tvFocus("detail-season:${season.drama.seriesId}").semantics { this.selected = selected },
                enabled = !state.mutationPending && (season.playable || !season.drama.reservationId.isNullOrBlank()),
                contentPadding = PaddingValues(horizontal = tvDp(if (drawer) 9 else 16), vertical = tvDp(if (drawer) 7 else 12)),
                shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
                colors = ButtonDefaults.colors(containerColor = Color(0xFF292A33), contentColor = Color.White, focusedContainerColor = Color(0xFF3B2E39), focusedContentColor = Color.White),
                border = ButtonDefaults.border(border = Border(BorderStroke(1.dp, if (selected) HongguoColors.Accent else Color(0xFF3A3B47)), shape = shape), focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = shape)),
            ) {
                AsyncImage(season.drama.cover, null, Modifier.width(tvDp(if (drawer) 40 else 58)).height(tvDp(if (drawer) 56 else 82)).clip(RoundedCornerShape(tvDp(6))).background(Color(0xFF30313A)), contentScale = ContentScale.Crop)
                Column(Modifier.weight(1f).padding(horizontal = tvDp(if (drawer) 8 else 16))) {
                    Text(tvContent(season.drama.title), fontSize = tvSp(if (drawer) 15 else 20), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(tvContent(listOf(season.label, season.subtitle).filter { it.isNotBlank() }.joinToString(" · ")), Modifier.padding(top = tvDp(3)), color = HongguoColors.Muted, fontSize = tvSp(if (drawer) 14 else 16), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(tvText(when { season.drama.upcoming && season.drama.reserved -> "ui.cancelReservation"; season.drama.upcoming -> "ui.reserve"; selected -> "ui.seasonPlaying"; season.playable -> "common.play"; else -> "ui.seasonUnavailable" }), Modifier.widthIn(min = tvDp(if (drawer) 0 else 104), max = tvDp(if (drawer) 92 else 160)).background(if (selected) HongguoColors.Accent else Color(0xFF3B3C48), RoundedCornerShape(tvDp(6))).padding(horizontal = tvDp(if (drawer) 8 else 12), vertical = tvDp(5)), fontSize = tvSp(if (drawer) 14 else 17), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Reviews(reviews: List<SeriesReview>, modifier: Modifier) {
    if (reviews.isEmpty()) { TvEmpty(tvText("ui.noReviews"), modifier = modifier); return }
    LazyColumn(modifier, contentPadding = PaddingValues(tvDp(6)), verticalArrangement = Arrangement.spacedBy(tvDp(12))) {
        items(reviews, key = { it.id }) { review ->
            var focused by remember(review.id) { mutableStateOf(false) }
            Column(Modifier.fillMaxWidth().tvFocus("detail-review:${review.id}").onFocusChanged { focused = it.isFocused }.border(if (focused) 2.dp else 0.dp, if (focused) Color.White else Color.Transparent, RoundedCornerShape(tvDp(10))).focusable().background(HongguoColors.Raised, RoundedCornerShape(tvDp(10))).padding(tvDp(16))) {
                Text(tvContent(review.author), fontSize = tvSp(19), fontWeight = FontWeight.Bold)
                Text(tvContent(review.content), Modifier.padding(vertical = tvDp(8)), fontSize = tvSp(18))
                Text(listOfNotNull(review.rating?.toString(), review.likes?.let { tvText("ui.likeCount", "count" to it) }).joinToString(" · "), color = HongguoColors.Muted, fontSize = tvSp(14))
            }
        }
    }
}

@Composable
private fun ActorButton(actor: Actor, onClick: () -> Unit, modifier: Modifier = Modifier, focusKey: String = "detail-actor:${actor.id}", allCast: Boolean = false) {
    val shape = RoundedCornerShape(tvDp(if (allCast) 7 else 22))
    Button(onClick, modifier.heightIn(min = tvDp(if (allCast) 54 else 42)).tvFocus(focusKey),
        contentPadding = if (allCast) PaddingValues(tvDp(7)) else PaddingValues(start = tvDp(4), end = tvDp(8), top = tvDp(3), bottom = tvDp(3)),
        shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = Color(0xFF30313A), contentColor = Color(0xFFD9D9E2), focusedContainerColor = Color(0xFF44303C), focusedContentColor = Color.White),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = shape)),
    ) {
        ActorAvatar(actor, 32)
        Text(tvContent(actor.name), Modifier.padding(start = tvDp(if (allCast) 9 else 7)), fontSize = tvSp(if (allCast) 16 else 13), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ActorAvatar(actor: Actor?, size: Int) {
    Box(Modifier.size(tvDp(size)).clip(CircleShape).background(Color(0xFF4B4D59)), contentAlignment = Alignment.Center) {
        if (actor?.avatar.isNullOrBlank()) Text(tvContent(actor?.name?.take(1) ?: ""), fontSize = tvSp(if (size > 32) 24 else 16))
        else AsyncImage(actor?.avatar, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

/** Cast identity is separate from the header strip so focus returns to the exact grid actor. */
@Composable
internal fun AllCastGrid(actors: List<Actor>, onActor: (Actor, String) -> Unit, modifier: Modifier = Modifier) {
    LazyVerticalGrid(columns = GridCells.Fixed(4), modifier = modifier, contentPadding = PaddingValues(horizontal = tvDp(5), vertical = tvDp(8)), horizontalArrangement = Arrangement.spacedBy(tvDp(8)), verticalArrangement = Arrangement.spacedBy(tvDp(8))) {
        items(actors, key = { it.id }) { actor ->
            val actionKey = "detail-cast-actor:${actor.id}"
            ActorButton(actor, { onActor(actor, actionKey) }, Modifier.fillMaxWidth(), actionKey, allCast = true)
        }
    }
}
private fun DetailTab.labelKey() = when (this) { DetailTab.EPISODES -> "modal.selectEpisode"; DetailTab.SEASONS -> "modal.series"; DetailTab.REVIEWS -> "modal.reviews"; DetailTab.RELATED -> "modal.related" }

@Composable
fun ActorRoute(viewModel: ActorViewModel, actorId: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel, actorId) { viewModel.open(actorId) }
    DisposableEffect(viewModel) { onDispose { viewModel.close() } }
    BackHandler(onBack = onDismiss)
    val shape = RoundedCornerShape(tvDp(18))
    Column(modifier.fillMaxSize().clip(shape).background(Color(0xFF202126)).border(1.dp, Color.White.copy(alpha = .15f), shape)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = tvDp(24), vertical = tvDp(18)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tvDp(14))) {
            ActorAvatar(state.actor, 52)
            Column(Modifier.weight(1f)) {
                Text(tvContent(state.actor?.name ?: tvText("ui.viewWorks")), fontSize = tvSp(24), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                state.actor?.description?.takeIf { it.isNotBlank() }?.let { Text(tvContent(it), Modifier.padding(top = tvDp(5)), color = HongguoColors.Muted, fontSize = tvSp(14), maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
            DetailCloseButton(onDismiss, "actor:close", 44)
        }
        when {
            state.loading -> TvLoading(Modifier.weight(1f))
            state.failure != null && state.works.isEmpty() -> TvError(state.failure!!, viewModel::retry, Modifier.weight(1f))
            state.works.isEmpty() -> TvEmpty(modifier = Modifier.weight(1f))
            else -> {
                TvPosterGrid(state.works, viewModel::play, Modifier.weight(1f), focusZone = "actor-result", onLoadMore = { if (state.hasMore && state.failure == null) viewModel.loadMore() }, style = TvPosterStyle.ACTOR)
                if (state.loadingMore) Text(tvText("common.loadingShort"), fontSize = tvSp(16))
                if (state.failure != null) TvButton(tvText("common.retry"), viewModel::loadMore)
            }
        }
    }
}
