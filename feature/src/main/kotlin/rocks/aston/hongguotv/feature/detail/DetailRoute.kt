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
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import rocks.aston.hongguotv.core.designsystem.TvDialog as Dialog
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
    cached: ((RequestContext, String, String) -> SeriesDetail?)? = null,
    onEpisodeFocus: ((Episode?) -> Unit)? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var initialEpisodeFocusPending by rememberSaveable(presentationId) { mutableStateOf(true) }
    LaunchedEffect(viewModel, seriesId, contentType, activeVideoId, initialSection, resumePresentation, presentationId) { viewModel.open(seriesId, contentType, activeVideoId, initialSection, resumePresentation, presentationId, cached) }
    DisposableEffect(viewModel, presentationId) { onDispose { viewModel.pause(presentationId) } }
    BackHandler { if (state.castOpen) viewModel.cast(false) else onDismiss() }
    val frame = RoundedCornerShape(tvDp(if (drawer) 0 else 18))
    val panelHeight = tvDp(minOf(550, (LocalConfiguration.current.screenHeightDp * .58f).toInt()))
    Column((if (drawer) modifier.fillMaxSize() else modifier.fillMaxWidth()).clip(frame).background(Color(0xFF202126)).border(1.dp, Color.White.copy(alpha = .15f), frame).focusGroup()) {
        val detail = state.detail
        DetailHeader(detail, state, viewModel, drawer, onDismiss)
        when {
            state.loading && detail == null -> DetailPanelMessage(tvText("common.loading"), Modifier.weight(1f, fill = false))
            state.failure != null && detail == null -> DetailPanelMessage(state.failure!!.message, Modifier.weight(1f, fill = false), viewModel::retry, "detail:retry")
            detail == null -> DetailPanelMessage(tvText("common.empty"), Modifier.weight(1f, fill = false))
            else -> {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = tvDp(if (drawer) 16 else 24), end = tvDp(if (drawer) 16 else 24), top = tvDp(8)), horizontalArrangement = Arrangement.spacedBy(tvDp(16))) {
                    DetailTab.entries.filter { !drawer || it == DetailTab.EPISODES || it == DetailTab.SEASONS }.forEach { tab -> DetailTabButton(tvText(tab.labelKey()), state.tab == tab, { viewModel.selectTab(tab) }, "detail-tab:${tab.name}", if (tab == DetailTab.SEASONS && state.seasonsLoaded) state.seasons.size else null) }
                }
                when (state.tab) {
                    DetailTab.EPISODES -> {
                        Text(tvText("content.currentEpisodeTotal", "episode" to state.rememberedEpisode, "count" to (detail.drama.episodeCount.takeIf { it > 0 } ?: detail.episodes.size)), Modifier.padding(start = tvDp(if (drawer) 18 else 24), top = tvDp(if (drawer) 12 else 18), bottom = tvDp(if (drawer) 8 else 12)), color = HongguoColors.Muted, fontSize = tvSp(if (drawer) 14 else 16))
                        EpisodeGrid(detail, state, drawer, Modifier.weight(1f, fill = false).height(panelHeight), initialEpisodeFocusPending && !resumePresentation, { initialEpisodeFocusPending = false }, { viewModel.play(it) }, onEpisodeFocus)
                    }
                    DetailTab.SEASONS -> SeasonsList(state, viewModel, drawer, Modifier.weight(1f, fill = false).height(panelHeight))
                    DetailTab.REVIEWS -> Reviews(detail.reviews, Modifier.weight(1f, fill = false))
                    DetailTab.RELATED -> DetailPosters(detail.related, viewModel::related, Modifier.weight(1f, fill = false), "detail-related", TvPosterStyle.RELATED)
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
    Row(Modifier.fillMaxWidth().heightIn(min = tvDp(if (drawer) 112 else 138)).drawBehind { drawLine(Color.White.copy(alpha = .1f), Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx()) }.padding(horizontal = tvDp(if (drawer) 16 else 24), vertical = tvDp(if (drawer) 14 else 16)), horizontalArrangement = Arrangement.spacedBy(tvDp(if (drawer) 12 else 16)), verticalAlignment = Alignment.CenterVertically) {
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
    val actors = detail?.actors.orEmpty().filter { it.name.isNotBlank() }
    if (!drawer && actors.isNotEmpty()) Row(Modifier.fillMaxWidth().heightIn(min = tvDp(62)).drawBehind { drawLine(Color.White.copy(alpha = .08f), Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx()) }.padding(horizontal = tvDp(24), vertical = tvDp(8)), horizontalArrangement = Arrangement.spacedBy(tvDp(13)), verticalAlignment = Alignment.CenterVertically) {
        Text(tvText("ui.cast"), color = Color(0xFF9FA0AC), fontSize = tvSp(14))
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(tvDp(8)), verticalAlignment = Alignment.CenterVertically) {
            actors.take(5).forEach { actor -> ActorButton(actor, { viewModel.actor(actor) }, Modifier.widthIn(max = tvDp(148))) }
        }
        if (actors.size > 5) {
            val shape = RoundedCornerShape(tvDp(6))
            Button({ viewModel.cast(true) }, Modifier.heightIn(min = tvDp(36)).tvFocus("detail:all-cast").width(IntrinsicSize.Max).height(IntrinsicSize.Min), contentPadding = PaddingValues(horizontal = tvDp(10)),
                shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
                colors = ButtonDefaults.colors(containerColor = Color.Transparent, contentColor = Color(0xFFF58CA2), focusedContainerColor = Color.Transparent, focusedContentColor = Color.White),
                border = ButtonDefaults.border(border = Border(BorderStroke(1.dp, HongguoColors.Accent.copy(alpha = .45f)), shape = shape), focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = shape)),
            ) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(tvText("ui.allActorsCount", "count" to actors.size), fontSize = tvSp(13), maxLines = 1) } }
        }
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
internal fun DetailAction(text: String, icon: Int, selected: Boolean, enabled: Boolean, drawer: Boolean, onClick: () -> Unit, focusKey: String) {
    val shape = RoundedCornerShape(tvDp(7))
    Button(onClick, Modifier.heightIn(min = tvDp(if (drawer) 36 else 40)).widthIn(min = tvDp(if (drawer) 76 else 82)).tvFocus(focusKey).semantics { this.selected = selected }.width(IntrinsicSize.Max).height(IntrinsicSize.Min), enabled = enabled,
        contentPadding = PaddingValues(horizontal = tvDp(11)), shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = if (selected) HongguoColors.Accent.copy(alpha = .24f) else Color(0xFF30313A), contentColor = Color(0xFFDEDEE6), focusedContainerColor = Color(0xFF30313A), focusedContentColor = Color.White),
        border = ButtonDefaults.border(border = Border(BorderStroke(1.dp, if (selected) HongguoColors.Accent else Color(0xFF494A56)), shape = shape), focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = shape)),
    ) {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(icon), null, Modifier.size(tvDp(18)), colorFilter = ColorFilter.tint(LocalContentColor.current))
            Text(text, Modifier.padding(start = tvDp(7)), fontSize = tvSp(14), maxLines = 1)
        }
    }
}

@Composable
internal fun DetailCloseButton(onClick: () -> Unit, focusKey: String, size: Int) {
    val label = tvText("common.close")
    Button(onClick, Modifier.size(tvDp(size)).tvFocus(focusKey).semantics { contentDescription = label }.width(IntrinsicSize.Max).height(IntrinsicSize.Min), contentPadding = PaddingValues(0.dp),
        shape = ButtonDefaults.shape(RoundedCornerShape(tvDp(8))), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = Color.White.copy(alpha = .1f), contentColor = Color.White),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = RoundedCornerShape(tvDp(8)))),
    ) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("×", fontSize = tvSp(26)) } }
}

@Composable
internal fun DetailTabButton(text: String, selected: Boolean, onClick: () -> Unit, focusKey: String, count: Int? = null) {
    val shape = RoundedCornerShape(tvDp(6))
    Button(onClick, Modifier.heightIn(min = tvDp(46)).tvFocus(focusKey).semantics { this.selected = selected }.drawBehind {
        if (selected) drawLine(HongguoColors.Accent, Offset(0f, size.height - 1.5.dp.toPx()), Offset(size.width, size.height - 1.5.dp.toPx()), 3.dp.toPx())
    }.width(IntrinsicSize.Max).height(IntrinsicSize.Min), contentPadding = PaddingValues(horizontal = tvDp(12)), shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = Color.Transparent, contentColor = if (selected) Color.White else Color(0xFFA9A9B3), focusedContainerColor = Color.Transparent, focusedContentColor = Color.White),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = shape)),
    ) {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Text(text, fontSize = tvSp(19))
            count?.let { Text(it.toString(), Modifier.padding(start = tvDp(7)), color = Color(0xFFA9A9B3), fontSize = tvSp(15)) }
        }
    }
}

@Composable
internal fun EpisodeGrid(detail: SeriesDetail, state: DetailUiState, drawer: Boolean, modifier: Modifier, requestInitialFocus: Boolean, onInitialFocus: () -> Unit, onEpisode: (Episode) -> Unit, onEpisodeFocus: ((Episode?) -> Unit)? = null) {
    val registry = LocalTvFocusRegistry.current
    val current = highlightedEpisode(detail, state.activeVideoId, state.rememberedEpisode)
    if (detail.episodes.isEmpty()) { TvEmpty(tvText("content.noPlayableEpisodes"), modifier = modifier); return }
    val index = detail.episodes.indexOfFirst { it.index == current }.coerceAtLeast(0)
    val grid = rememberLazyGridState(initialFirstVisibleItemIndex = if (requestInitialFocus) index else 0)
    val notifyFocus by rememberUpdatedState(onEpisodeFocus)
    DisposableEffect(detail.drama.seriesId) { onDispose { notifyFocus?.invoke(null) } }
    LaunchedEffect(detail.drama.seriesId, detail.episodes, current, state.castOpen, requestInitialFocus) {
        if (!requestInitialFocus || state.castOpen) return@LaunchedEffect
        if (grid.firstVisibleItemIndex != index) grid.scrollToItem(index)
        registry?.request("detail-episode:${detail.episodes[index].videoId}")
        onInitialFocus()
    }
    val focusRegion = modifier.onFocusChanged { if (!it.hasFocus) notifyFocus?.invoke(null) }.focusGroup()
    LazyVerticalGrid(columns = GridCells.FixedSize(tvDp(58)), modifier = focusRegion, state = grid, contentPadding = PaddingValues(start = tvDp(if (drawer) 18 else 24), end = tvDp(if (drawer) 18 else 24), top = tvDp(12), bottom = tvDp(if (drawer) 20 else 22)), horizontalArrangement = Arrangement.spacedBy(tvDp(8)), verticalArrangement = Arrangement.spacedBy(tvDp(8))) {
        items(detail.episodes, key = { it.videoId }) { episode ->
            val selected = episode.index == current
            val label = "${episode.index}${if (episode.locked) " · ${tvText("ui.unavailable")}" else ""}"
            val shape = RoundedCornerShape(tvDp(6))
            Button({ onEpisode(episode) }, Modifier.fillMaxWidth().height(tvDp(38)).tvFocus("detail-episode:${episode.videoId}")
                .onFocusChanged { focus -> if (focus.isFocused) notifyFocus?.invoke(episode) }
                .semantics { this.selected = selected; contentDescription = label },
                contentPadding = PaddingValues(horizontal = tvDp(4)), shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
                colors = ButtonDefaults.colors(containerColor = if (selected) HongguoColors.Accent else Color.White.copy(alpha = .1f), contentColor = Color(0xFFEEEEF3), focusedContainerColor = if (selected) HongguoColors.Accent else Color.White.copy(alpha = .16f), focusedContentColor = Color.White),
                border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = shape)),
            ) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(label, fontSize = tvSp(14), maxLines = 1, overflow = TextOverflow.Ellipsis) } }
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
            val shape = RoundedCornerShape(tvDp(if (drawer) 8 else 12))
            Button({ viewModel.season(season) }, Modifier.fillMaxWidth().heightIn(min = tvDp(if (drawer) 76 else 108)).tvFocus("detail-season:${season.drama.seriesId}").semantics { this.selected = selected }.width(IntrinsicSize.Max).height(IntrinsicSize.Min),
                enabled = !state.mutationPending && (season.playable || !season.drama.reservationId.isNullOrBlank()),
                contentPadding = PaddingValues(horizontal = tvDp(if (drawer) 9 else 16), vertical = tvDp(if (drawer) 7 else 12)),
                shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
                colors = ButtonDefaults.colors(containerColor = Color(0xFF2A2B34), contentColor = Color.White, focusedContainerColor = Color(0xFF3B3D49), focusedContentColor = Color.White),
                border = ButtonDefaults.border(border = Border(BorderStroke(2.dp, if (selected) HongguoColors.Accent else Color.Transparent), shape = shape), focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = shape)),
            ) {
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    AsyncImage(season.drama.cover, null, Modifier.width(tvDp(if (drawer) 40 else 58)).height(tvDp(if (drawer) 56 else 82)).clip(RoundedCornerShape(tvDp(6))).background(Color(0xFF30313A)), contentScale = ContentScale.Crop)
                    Column(Modifier.weight(1f).padding(horizontal = tvDp(if (drawer) 8 else 18))) {
                        Text(tvContent(season.drama.title), fontSize = tvSp(if (drawer) 15 else 20), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(tvContent(listOf(season.label, season.subtitle).filter { it.isNotBlank() }.joinToString(" · ")), Modifier.padding(top = tvDp(if (drawer) 3 else 6)), color = HongguoColors.Muted, fontSize = tvSp(if (drawer) 14 else 16), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(tvText(when { season.drama.upcoming && season.drama.reserved -> "ui.cancelReservation"; season.drama.upcoming -> "ui.reserve"; selected -> "ui.seasonPlaying"; season.playable -> "common.play"; else -> "ui.seasonUnavailable" }), Modifier.widthIn(min = tvDp(if (drawer) 0 else 104), max = tvDp(if (drawer) 92 else 160)).border(1.dp, if (selected) Color.Transparent else Color(0xFF565864), RoundedCornerShape(tvDp(24))).padding(horizontal = tvDp(if (drawer) 8 else 14), vertical = tvDp(if (drawer) 5 else 8)), color = if (selected) HongguoColors.Accent else Color.White, fontSize = tvSp(if (drawer) 14 else 17), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
private fun Reviews(reviews: List<SeriesReview>, modifier: Modifier) {
    if (reviews.isEmpty()) { DetailPanelMessage(tvText("ui.noReviews"), modifier); return }
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = tvDp(24), end = tvDp(24), top = tvDp(14), bottom = tvDp(22)), verticalArrangement = Arrangement.spacedBy(tvDp(10))) {
        reviews.forEach { review -> key(review.id) {
            var focused by remember(review.id) { mutableStateOf(false) }
            Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.tvFocus("detail-review:${review.id}").onFocusChanged { focused = it.isFocused }.border(if (focused) 3.dp else 0.dp, if (focused) Color.White else Color.Transparent, RoundedCornerShape(tvDp(10))).focusable().background(Color(0xFF2A2B34), RoundedCornerShape(tvDp(10))).padding(horizontal = tvDp(17), vertical = tvDp(15))) {
                Text(tvContent(review.author), color = Color(0xFFF58CA2), fontSize = tvSp(16), fontWeight = FontWeight.Bold)
                Text(tvContent(review.content), Modifier.padding(vertical = tvDp(9)), color = Color(0xFFE9E9EF), fontSize = tvSp(17))
                Text(listOfNotNull(review.rating?.toString(), review.likes?.let { tvText("ui.likeCount", "count" to it) }).joinToString(" · "), color = HongguoColors.Muted, fontSize = tvSp(14))
            }
        } }
    }
}

@Composable
private fun ActorButton(actor: Actor, onClick: () -> Unit, modifier: Modifier = Modifier, focusKey: String = "detail-actor:${actor.id}", allCast: Boolean = false) {
    val shape = RoundedCornerShape(tvDp(if (allCast) 7 else 22))
    Button(onClick, modifier.heightIn(min = tvDp(if (allCast) 54 else 42)).tvFocus(focusKey).width(IntrinsicSize.Max).height(IntrinsicSize.Min),
        contentPadding = if (allCast) PaddingValues(tvDp(7)) else PaddingValues(start = tvDp(4), end = tvDp(8), top = tvDp(3), bottom = tvDp(3)),
        shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = Color(0xFF30313A), contentColor = Color(0xFFD9D9E2), focusedContainerColor = Color(0xFF44303C), focusedContentColor = Color.White),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = shape)),
    ) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            ActorAvatar(actor, 32)
            Text(tvContent(actor.name), Modifier.padding(start = tvDp(if (allCast) 9 else 7)), fontSize = tvSp(if (allCast) 16 else 13), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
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
    Column(modifier.fillMaxWidth().clip(shape).background(Color(0xFF202126)).border(1.dp, Color.White.copy(alpha = .15f), shape)) {
        Row(Modifier.fillMaxWidth().drawBehind { drawLine(Color.White.copy(alpha = .1f), Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx()) }.padding(horizontal = tvDp(24), vertical = tvDp(18)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tvDp(14))) {
            if (!state.actor?.avatar.isNullOrBlank()) ActorAvatar(state.actor, 52)
            Column(Modifier.weight(1f)) {
                Text(tvContent(state.actor?.name ?: tvText("ui.viewWorks")), fontSize = tvSp(24), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                state.actor?.description?.takeIf { it.isNotBlank() }?.let { Text(tvContent(it), Modifier.padding(top = tvDp(5)), color = HongguoColors.Muted, fontSize = tvSp(14), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            ActorCloseButton(onDismiss)
        }
        if (!state.loading && state.works.isNotEmpty()) Text(tvText("ui.actorWorksCount", "count" to state.works.size), Modifier.padding(start = tvDp(24), top = tvDp(18), bottom = tvDp(10)), color = Color(0xFFC5C5CE), fontSize = tvSp(16))
        when {
            state.loading -> DetailPanelMessage(tvText("ui.actorWorksLoading"), Modifier.weight(1f, fill = false))
            state.failure != null && state.works.isEmpty() -> DetailPanelMessage(state.failure!!.message, Modifier.weight(1f, fill = false), viewModel::retry, "actor:retry")
            state.works.isEmpty() -> DetailPanelMessage(tvText("ui.actorWorksEmpty"), Modifier.weight(1f, fill = false))
            else -> {
                DetailPosters(state.works, viewModel::play, Modifier.weight(1f, fill = false), "actor-result", TvPosterStyle.ACTOR, onLoadMore = { if (state.hasMore && state.failure == null) viewModel.loadMore() })
                if (state.loadingMore) Text(tvText("common.loadingShort"), fontSize = tvSp(16))
                if (state.failure != null) TvButton(tvText("common.retry"), viewModel::loadMore)
            }
        }
    }
}

@Composable
private fun ActorCloseButton(onDismiss: () -> Unit) {
    val shape = RoundedCornerShape(tvDp(8))
    Button(onDismiss, Modifier.widthIn(min = tvDp(70)).heightIn(min = tvDp(44)).tvFocus("actor:close").width(IntrinsicSize.Max).height(IntrinsicSize.Min), contentPadding = PaddingValues(horizontal = tvDp(15)),
        shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = Color.White.copy(alpha = .1f), contentColor = Color.White),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = shape)),
    ) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(tvText("common.close"), fontSize = tvSp(16), maxLines = 1) } }
}

/** Small panels wrap their real cards; larger actor responses keep grid virtualization. */
@Composable
private fun DetailPosters(items: List<Drama>, onClick: (Drama) -> Unit, modifier: Modifier, focusZone: String, style: TvPosterStyle, onLoadMore: (() -> Unit)? = null) {
    val columns = if (style == TvPosterStyle.ACTOR) LocalTvLayout.current.actorWorkColumns else LocalTvLayout.current.relatedColumns
    val padding = if (style == TvPosterStyle.ACTOR) PaddingValues(start = tvDp(24), end = tvDp(24), top = tvDp(10), bottom = tvDp(24)) else PaddingValues(start = tvDp(24), end = tvDp(24), top = tvDp(14), bottom = tvDp(22))
    if (items.isEmpty()) { DetailPanelMessage(tvText("common.empty"), modifier); return }
    if (items.size > columns * 2) {
        TvPosterGrid(items, onClick, modifier, focusZone = focusZone, onLoadMore = onLoadMore, style = style, columns = columns, contentPadding = padding)
        return
    }
    val scroll = rememberScrollState()
    val load by rememberUpdatedState(onLoadMore)
    LaunchedEffect(items.size, scroll.maxValue) {
        snapshotFlow { scroll.value >= scroll.maxValue }.collect { atTail -> if (atTail) load?.invoke() }
    }
    Column(modifier.fillMaxWidth().verticalScroll(scroll).padding(padding), verticalArrangement = Arrangement.spacedBy(tvDp(if (style == TvPosterStyle.ACTOR) 18 else 14))) {
        items.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(tvDp(if (style == TvPosterStyle.ACTOR) 18 else 14))) {
                row.forEach { drama -> key(drama.seriesId) {
                    TvPosterCard(drama, { onClick(drama) }, Modifier.weight(1f), focusKey = "$focusZone:${drama.seriesId}", style = style)
                } }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun DetailPanelMessage(text: String, modifier: Modifier, onRetry: (() -> Unit)? = null, focusKey: String? = null) {
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = tvDp(24), end = tvDp(24), top = tvDp(18), bottom = tvDp(22)), verticalArrangement = Arrangement.spacedBy(tvDp(12))) {
        Text(text, color = HongguoColors.Muted, fontSize = tvSp(17))
        if (onRetry != null) TvButton(tvText("common.retry"), onRetry, focusKey = focusKey)
    }
}
