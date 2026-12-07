package rocks.aston.hongguotv.feature.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import rocks.aston.hongguotv.core.designsystem.TvDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.distinctUntilChanged
import rocks.aston.hongguotv.core.designsystem.*
import rocks.aston.hongguotv.core.model.*
import java.time.ZoneId

@Composable
fun LibraryRoute(viewModel: LibraryViewModel, kind: LibraryKind, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val account by viewModel.accountState.collectAsStateWithLifecycle()
    val inbox by viewModel.notifications.collectAsStateWithLifecycle()
    val focus = LocalTvFocusRegistry.current
    val layout = LocalTvLayout.current
    val follow = state.query.kind in setOf(LibraryKind.FOLLOWING, LibraryKind.RESERVATIONS)
    val upcoming = state.query.kind == LibraryKind.RESERVATIONS && state.query.reservation == ReservationFilter.UPCOMING
    val grid = key(account.context, state.query) { rememberLazyGridState(state.firstVisibleItemIndex, state.firstVisibleItemOffset) }
    LaunchedEffect(kind) { viewModel.enter(kind) }
    LaunchedEffect(follow, account.context) { if (follow) viewModel.reloadNotifications() }
    LaunchedEffect(grid, account.context, state.query) {
        val owner = account.context
        val query = state.query
        snapshotFlow { grid.firstVisibleItemIndex to grid.firstVisibleItemScrollOffset }.distinctUntilChanged().collect { (index, offset) -> viewModel.rememberScroll(owner, query, index, offset) }
    }
    LaunchedEffect(state.focusRequest, grid) {
        state.focusRequest?.let { key ->
            val index = state.items.indexOfFirst { key == "library:${state.query.kind}:${it.drama.seriesId}" || key == "library-remove:${it.drama.seriesId}" }
            if (index >= 0) grid.scrollToItem(index)
            focus?.request(key)
            viewModel.focusHandled(key)
        }
    }
    LaunchedEffect(grid, state.items.size, state.hasMore, state.loading, state.loadingMore, state.failure) {
        if (!state.hasMore || state.loading || state.loadingMore || state.failure != null) return@LaunchedEffect
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }.distinctUntilChanged().collect {
            if (it >= state.items.size - 5 && state.items.isNotEmpty()) viewModel.loadMore()
        }
    }
    BackHandler(state.managing) { viewModel.manage(false) }
    Column(modifier.fillMaxSize().padding(start = tvDp(34), end = tvDp(34), top = tvDp(12), bottom = tvDp(26))) {
        if (follow) {
            FollowHeading(if (state.query.kind == LibraryKind.RESERVATIONS) "reservations" else "following", inbox.inbox?.unreadCount ?: 0,
                viewModel::openNotifications, { viewModel.query(state.query.copy(kind = LibraryKind.FOLLOWING)) }, { viewModel.query(state.query.copy(kind = LibraryKind.RESERVATIONS)) }) {
                if (state.query.kind == LibraryKind.FOLLOWING) LibraryToolbarButton(tvText("common.refresh"), viewModel::refresh, enabled = !state.busy, focusKey = "library:refresh")
            }
            Spacer(Modifier.height(tvDp(22)))
        } else {
            Row(Modifier.fillMaxWidth().padding(bottom = tvDp(20)), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(tvDp(34)), verticalAlignment = Alignment.CenterVertically) {
                        LibraryHeadingTitle(tvText(if (state.query.kind == LibraryKind.HISTORY) "ui.watchHistory" else if (state.query.kind == LibraryKind.LIKES) "nav.likes" else "nav.favorites"))
                        if (state.query.kind in setOf(LibraryKind.FAVORITES, LibraryKind.LIKES)) Row(horizontalArrangement = Arrangement.spacedBy(tvDp(28))) {
                            listOf(LibraryKind.FAVORITES, LibraryKind.LIKES).forEach { tab ->
                                LibraryTab(libraryTitle(tab), state.query.kind == tab, { viewModel.query(state.query.copy(kind = tab)) }, "library-tab:$tab")
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(tvDp(12))) {
                    if (state.query.kind == LibraryKind.HISTORY && !state.managing) LibraryToolbarButton(tvText("stats.title"), viewModel::openStatistics, focusKey = "library:statistics")
                    LibraryToolbarButton(if (state.managing) tvText("ui.done") else tvText("common.manage"), { viewModel.manage() }, enabled = state.items.isNotEmpty() && !state.busy, focusKey = "library:manage")
                    LibraryToolbarButton(tvText("common.clear"), viewModel::requestClear, enabled = state.items.isNotEmpty() && !state.busy)
                }
            }
        }
        if (state.query.kind == LibraryKind.HISTORY) Row(Modifier.padding(bottom = tvDp(18)), horizontalArrangement = Arrangement.spacedBy(tvDp(14))) {
            CompletionFilter.entries.forEach { value -> LibraryFilter(tvText(when (value) { CompletionFilter.ALL -> "common.all"; CompletionFilter.IN_PROGRESS -> "library.unfinished"; CompletionFilter.COMPLETED -> "library.finished" }), state.query.completion == value, { viewModel.query(state.query.copy(completion = value)) }, "history-filter:$value") }
        }
        if (state.query.kind in setOf(LibraryKind.FAVORITES, LibraryKind.LIKES)) Row(Modifier.padding(bottom = tvDp(15)), horizontalArrangement = Arrangement.spacedBy(tvDp(10))) {
            listOf(ContentKind.ALL, ContentKind.REAL, ContentKind.COMIC, ContentKind.AI).forEach { value -> LibraryPillFilter(contentKindTitle(value), state.query.contentKind == value, { viewModel.query(state.query.copy(contentKind = value)) }, "library-kind:$value") }
        }
        if (state.query.kind == LibraryKind.RESERVATIONS) Row(Modifier.padding(bottom = tvDp(18)), horizontalArrangement = Arrangement.spacedBy(tvDp(12))) {
            LibraryPillFilter(tvText("common.online"), !upcoming, { viewModel.reservationMode(false) }, "reservation-tab:online", reservation = true)
            LibraryPillFilter(tvText("common.upcoming"), upcoming, { viewModel.reservationMode(true) }, "reservation-tab:upcoming", reservation = true)
        }
        if (!follow && state.items.isNotEmpty()) Text(tvText("ui.libraryCount", "total" to (state.total ?: state.items.size), "shown" to state.items.size), Modifier.padding(bottom = tvDp(20)), color = Color(0xFFA9A9B3), fontSize = tvSp(14))
        val failure = state.failure
        if (failure != null && state.items.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(failure.message, color = HongguoColors.Accent, modifier = Modifier.weight(1f).padding(tvDp(8)))
            TvButton(tvText("common.retry"), viewModel::refresh, focusKey = "library:refresh")
        }
        Box(Modifier.weight(1f)) {
            when {
                state.query.kind == LibraryKind.RESERVATIONS && !account.loggedIn -> FollowEmptyState(tvText("ui.reservationLoginHint"), minHeight = 260, login = viewModel::login)
                follow && !account.loggedIn -> FollowEmptyState(tvText("ui.followLogin"))
                state.loading && state.items.isEmpty() -> TvLoading()
                failure != null && state.items.isEmpty() -> TvError(failure, viewModel::refresh, focusKey = "library:refresh")
                state.items.isEmpty() && !follow -> LibraryEmpty(libraryEmptyTitle(state.query), viewModel::discover)
                state.items.isEmpty() -> FollowEmptyState(if (state.query.kind == LibraryKind.RESERVATIONS) tvText("ui.noReservation", "status" to tvText(if (upcoming) "common.upcoming" else "common.online")) else tvText("ui.followEmpty").substringBefore('。'), minHeight = if (state.query.kind == LibraryKind.RESERVATIONS) 260 else 0)
                else -> LazyVerticalGrid(GridCells.Fixed(if (upcoming) 1 else if (state.query.kind == LibraryKind.FOLLOWING) layout.followColumns else layout.catalogColumns), state = grid, modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(tvDp(if (follow) 16 else 20)), verticalArrangement = Arrangement.spacedBy(tvDp(if (upcoming) 12 else if (follow) 22 else 28)), contentPadding = PaddingValues(start = tvDp(5), end = tvDp(5), top = tvDp(5), bottom = tvDp(24))) {
                    items(state.items, key = { it.drama.seriesId }) { entry ->
                        if (upcoming) UpcomingReservation(entry, state.busy, { viewModel.focused(entry.drama.seriesId) }, { viewModel.cancelReservation(entry) })
                        else Column {
                            val libraryStyle = if (state.query.kind == LibraryKind.FOLLOWING) TvPosterStyle.FOLLOW else if (state.query.kind == LibraryKind.RESERVATIONS) TvPosterStyle.NEW else TvPosterStyle.LIBRARY
                            TvPosterCard(entry.drama, { viewModel.open(entry) }, progress = if (entry.lastPlayedAtMs > 0 && entry.durationMs > 0 && !follow) entry.positionMs.toFloat() / entry.durationMs else null,
                                focusKey = "library:${state.query.kind}:${entry.drama.seriesId}", onFocused = { viewModel.focused(entry.drama.seriesId) }, onLongClick = { viewModel.detail(entry) }, style = libraryStyle,
                                supportingText = when { state.query.kind == LibraryKind.FOLLOWING && entry.episode > 0 -> tvText("ui.watchedEpisode", "episode" to entry.episode); !follow -> libraryEntryMeta(entry); else -> null },
                                footnote = if (!follow) libraryEntryDate(entry, state.query.kind) else null,
                                posterLabel = if (state.query.kind == LibraryKind.LIKES) likedEpisodeText(entry) else null)
                            if (state.managing) LibraryRemoveButton({ viewModel.remove(entry) }, enabled = !state.busy, focusKey = "library-remove:${entry.drama.seriesId}", onFocused = { viewModel.focused(entry.drama.seriesId) })
                        }
                    }
                }
            }
        }
        if (state.loadingMore) Text(tvText("common.loading"), color = HongguoColors.Muted)
        if (state.hasMore && state.failure != null) TvButton(tvText("common.retry"), viewModel::retryMore)
    }
    if (state.confirm != null) LibraryConfirmDialog(tvText("ui.clearAll", "label" to libraryTitle(state.query.kind)), onDismiss = viewModel::dismissConfirmation, onConfirm = viewModel::confirmMutation, confirmText = tvText("common.clear"))
}

@Composable
private fun UpcomingReservation(entry: LibraryEntry, busy: Boolean, onFocused: () -> Unit, cancel: () -> Unit) {
    val drama = entry.drama
    val shape = RoundedCornerShape(tvDp(13))
    Row(Modifier.fillMaxWidth().heightIn(min = tvDp(160)).background(Color(0xFF1B1C24), shape).border(tvDp(1), Color(0xFF30313E), shape).padding(tvDp(16)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tvDp(20))) {
        AsyncImage(drama.cover, null, Modifier.width(tvDp(86)).height(tvDp(120)).clip(RoundedCornerShape(tvDp(8))).background(Color(0xFF30313A)), contentScale = ContentScale.Crop)
        Column(Modifier.weight(1f)) {
            Text(tvContent(drama.title), fontSize = tvSp(21), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(tvContent(drama.tags.take(3).joinToString(" · ").ifBlank { tvText("common.upcoming") }), Modifier.padding(top = tvDp(8)), fontSize = tvSp(15), color = Color(0xFFA9AAB5), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(tvContent(drama.intro.ifBlank { tvText("ui.noIntro") }), Modifier.padding(top = tvDp(6)), fontSize = tvSp(15), color = Color(0xFF9293A0), maxLines = 2, overflow = TextOverflow.Ellipsis)
            val expected = drama.publishAtMs?.takeIf { it > 0 }?.let { DateFormats.dateTime(it, ZoneId.of("Asia/Shanghai")) }
            Text(tvText("ui.upcoming") + " · " + if (expected != null) tvText("ui.publishExpected", "time" to expected) else tvContent(drama.publishText?.ifBlank { null } ?: tvText("ui.publishPending")), Modifier.padding(top = tvDp(8)), color = Color(0xFF50D69B), fontSize = tvSp(15))
        }
        LibraryFilledAction(tvText("ui.cancelReservation"), cancel, enabled = !busy, focusKey = "library:RESERVATIONS:${drama.seriesId}", onFocused = onFocused)
    }
}

@Composable
fun NotificationsRoute(viewModel: LibraryViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.notifications.collectAsStateWithLifecycle()
    val account by viewModel.accountState.collectAsStateWithLifecycle()
    val focus = LocalTvFocusRegistry.current
    val list = key(account.context) { rememberLazyListState(state.firstVisibleItemIndex, state.firstVisibleItemOffset) }
    LaunchedEffect(viewModel, account.context) { viewModel.reloadNotifications() }
    LaunchedEffect(viewModel, state.entryFocusRequest, account.context, focus) {
        val request = state.entryFocusRequest ?: return@LaunchedEffect
        val owner = account.context
        val registry = focus ?: return@LaunchedEffect
        withFrameNanos { }
        // A playback/detail return remounts this route but retains its exact row origin.
        if (viewModel.consumeNotificationEntryFocus(request, owner)) registry.request("follow-tab:notifications")
    }
    LaunchedEffect(list, account.context) {
        val owner = account.context
        snapshotFlow { list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset }.distinctUntilChanged().collect { (index, offset) -> viewModel.rememberNotificationScroll(owner, index, offset) }
    }
    Column(modifier.fillMaxSize().padding(start = tvDp(34), end = tvDp(34), top = tvDp(12), bottom = tvDp(26))) {
        FollowHeading("notifications", state.inbox?.unreadCount ?: 0, {}, { viewModel.openFollowTab(LibraryKind.FOLLOWING) }, { viewModel.openFollowTab(LibraryKind.RESERVATIONS) })
        Spacer(Modifier.height(tvDp(22)))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(tvText("follow.notifications"), Modifier.weight(1f), fontSize = tvSp(22), fontWeight = FontWeight.Bold)
            LibraryToolbarButton(tvText("follow.markAllRead"), { viewModel.readNotifications(state.inbox?.items.orEmpty().map { it.id }.toSet()) }, enabled = (state.inbox?.unreadCount ?: 0) > 0)
        }
        Spacer(Modifier.height(tvDp(16)))
        if (account.loggedIn && state.inbox != null) state.failure?.let { Row(verticalAlignment = Alignment.CenterVertically) { Text(it.message, Modifier.weight(1f), color = HongguoColors.Accent); TvButton(tvText("common.retry"), { viewModel.reloadNotifications(true) }) } }
        when {
            !account.loggedIn -> FollowEmptyState(tvText("follow.notificationLogin"), minHeight = 260)
            state.loading && state.inbox == null -> TvLoading()
            state.inbox == null && state.failure != null -> TvError(state.failure!!, { viewModel.reloadNotifications(true) })
            state.inbox?.items.isNullOrEmpty() -> FollowEmptyState(tvText("content.noFollowNotifications"), minHeight = 260)
            else -> LazyColumn(Modifier.weight(1f), state = list, contentPadding = PaddingValues(tvDp(5)), verticalArrangement = Arrangement.spacedBy(tvDp(10))) {
                items(state.inbox!!.items, key = { it.id }) { item -> NotificationRow(item, { viewModel.playNotification(item) }, { viewModel.openNotification(item) }) }
            }
        }
    }
}

@Composable
private fun FollowEmptyState(title: String, minHeight: Int = 0, login: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().heightIn(min = tvDp(minHeight)).padding(tvDp(40)), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(tvDp(20), Alignment.CenterVertically)) {
        Text(title, color = Color(0xFFA9A9B3), fontSize = tvSp(18), textAlign = TextAlign.Center)
        if (login != null) LibraryFilledAction(tvText("ui.loginAccount"), login, focusKey = "library:login")
    }
}

@Composable
private fun NotificationRow(item: NotificationItem, play: () -> Unit, detail: () -> Unit) {
    val drama = item.drama
    val compact = LocalTvLayout.current.viewportWidth <= 1400
    val shape = RoundedCornerShape(tvDp(10))
    var focused by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = tvDp(176)).background(if (item.read) Color(0xFF1D1E27) else Color(0xFF24202A), shape).border(tvDp(if (focused) 3 else 1), if (focused) Color.White else if (item.read) Color(0xFF30313C) else HongguoColors.Accent.copy(alpha = .7f), shape).padding(vertical = tvDp(12), horizontal = tvDp(16)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tvDp(18))) {
        Button(play, Modifier.weight(1f).tvFocus("notification:${item.id}").onFocusChanged { focused = it.isFocused }, enabled = item.seriesId != null,
            shape = ButtonDefaults.shape(RoundedCornerShape(tvDp(1))), scale = ButtonDefaults.scale(focusedScale = 1f),
            colors = ButtonDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = Color.Transparent),
            border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(0.dp, Color.Transparent))), contentPadding = PaddingValues(0.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tvDp(if (compact) 12 else 18))) {
                AsyncImage(drama?.cover, null, Modifier.width(tvDp(if (compact) 98 else 116)).height(tvDp(if (compact) 132 else 150)).clip(RoundedCornerShape(tvDp(8))).background(Color(0xFF30313A)), contentScale = ContentScale.Crop)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(tvDp(7))) {
                    Text(tvContent(drama?.title?.ifBlank { null } ?: item.title), fontSize = tvSp(19), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (drama != null) {
                        Text(dramaMetadata(drama), color = Color(0xFF9E9FAA), fontSize = tvSp(13), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(tvContent(drama.intro.ifBlank { tvText("ui.noIntro") }), color = Color(0xFF777985), fontSize = tvSp(13), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        (drama.heat ?: drama.favoriteText ?: drama.likeText)?.takeIf { it.isNotBlank() }?.let { Text(tvContent(it), color = Color(0xFFFF8B25), fontSize = tvSp(15), fontWeight = FontWeight.Bold) }
                    }
                    Text(tvContent(item.message), color = Color(0xFFBDBEC9), fontSize = tvSp(14), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Text(DateFormats.dateTime(item.createdAtMs), color = Color(0xFF8F909D), fontSize = tvSp(13), maxLines = 1)
            }
        }
        LibraryFilledAction(tvText("common.detail"), detail, enabled = item.seriesId != null, focusKey = "notification-detail:${item.id}", compact = true)
    }
}

@Composable
internal fun LibraryConfirmDialog(title: String, onDismiss: () -> Unit, onConfirm: () -> Unit, message: String? = null, confirmText: String? = null) {
    val focus = LocalTvFocusRegistry.current
    LaunchedEffect(Unit) { focus?.request("library-confirm:cancel") }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val shape = RoundedCornerShape(tvDp(17))
        Column(Modifier.width(tvDp(540)).background(Color(0xFF22232C), shape).border(tvDp(1), Color(0xFF454652), shape).padding(tvDp(30))) {
            Text(title, fontSize = tvSp(26), fontWeight = FontWeight.Bold)
            if (message != null) Text(message, Modifier.padding(top = tvDp(14)), color = Color(0xFFA9A9B3), fontSize = tvSp(16), lineHeight = tvSp(27))
            Row(Modifier.fillMaxWidth().padding(top = tvDp(26)), horizontalArrangement = Arrangement.spacedBy(tvDp(14), Alignment.End)) {
                LibraryConfirmationButton(tvText("common.cancel"), onDismiss, "library-confirm:cancel", false)
                LibraryConfirmationButton(confirmText ?: tvText("common.confirm"), onConfirm, "library-confirm:yes", true)
            }
        }
    }
}
@Composable private fun LibraryConfirmationButton(text: String, action: () -> Unit, focusKey: String, danger: Boolean) {
    val shape = RoundedCornerShape(tvDp(9))
    val color = if (danger) Color(0xFF9C354E) else Color(0xFF3A3B47)
    Button(action, Modifier.widthIn(min = tvDp(100)).heightIn(min = tvDp(46)).tvFocus(focusKey).width(IntrinsicSize.Max).height(IntrinsicSize.Min), shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f), colors = ButtonDefaults.colors(containerColor = color, focusedContainerColor = color), border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(tvDp(3), Color.White), shape = shape)), contentPadding = PaddingValues(horizontal = tvDp(22), vertical = 0.dp)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text, fontSize = tvSp(16)) }
    }
}
@Composable internal fun libraryTitle(kind: LibraryKind) = tvText(when (kind) { LibraryKind.HISTORY -> "nav.history"; LibraryKind.FAVORITES -> "nav.favorites"; LibraryKind.LIKES -> "nav.likes"; LibraryKind.FOLLOWING -> "nav.follow"; LibraryKind.RESERVATIONS -> "nav.reservations" })
@Composable private fun libraryEmptyTitle(query: LibraryQuery): String = if (query.kind == LibraryKind.HISTORY) tvText(when (query.completion) {
    CompletionFilter.ALL -> "ui.noHistory"; CompletionFilter.IN_PROGRESS -> "ui.noUnfinished"; CompletionFilter.COMPLETED -> "ui.noFinished"
}) else tvText("ui.noLibraryItems", "label" to libraryTitle(query.kind))
@Composable internal fun contentKindTitle(kind: ContentKind) = tvText(when (kind) { ContentKind.REAL -> "channel.real"; ContentKind.COMIC -> "channel.comic"; ContentKind.AI -> "rank.ai"; ContentKind.UNKNOWN -> "stats.unknown"; else -> "common.all" })
@Composable private fun dramaMetadata(drama: Drama) = (listOfNotNull(drama.episodeCount.takeIf { it > 0 }?.let { tvText("content.episodeCount", "count" to it) }) + drama.tags.take(3).map { tvContent(it) }).joinToString(" · ")
@Composable private fun libraryEntryMeta(entry: LibraryEntry): String = when {
    entry.lastPlayedAtMs > 0 && entry.drama.episodeCount > 0 && entry.episode >= entry.drama.episodeCount -> tvText("ui.watchedAll", "count" to entry.drama.episodeCount)
    entry.lastPlayedAtMs > 0 -> tvText("ui.continueEpisode", "episode" to (if (entry.completed) entry.episode + 1 else entry.episode).coerceAtLeast(1)) + if (!entry.completed && entry.positionMs > 0) " · " + positionClock(entry.positionMs) else ""
    entry.drama.episodeCount > 0 -> tvText("content.episodeCount", "count" to entry.drama.episodeCount)
    else -> tvText("ui.startFirstEpisode")
}
private fun libraryEntryDate(entry: LibraryEntry, kind: LibraryKind): String {
    val time = when (kind) { LibraryKind.LIKES -> entry.likedAtMs; LibraryKind.FAVORITES -> entry.favoriteAtMs; else -> entry.lastPlayedAtMs }
    return if (time > 0) DateFormats.date(time) else ""
}
@Composable private fun likedEpisodeText(entry: LibraryEntry): String {
    val episodes = entry.likedVideos.map { it.episode }.filter { it > 0 }.distinct().sorted()
    if (episodes.isEmpty()) return tvText("ui.liked")
    val shown = if (episodes.size > 4) episodes.take(3).joinToString("、") + "等${episodes.size}" else episodes.joinToString("、")
    return tvText("ui.likeSummary", "value" to shown + tvText("ui.episodesSuffix"))
}
private fun positionClock(ms: Long): String { val seconds = ms.coerceAtLeast(0) / 1000; return "%d:%02d".format(seconds / 60, seconds % 60) }
