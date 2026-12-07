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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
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
import java.text.DateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date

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
            val index = state.items.indexOfFirst { key == "library:${state.query.kind}:${it.drama.seriesId}" }
            if (index >= 0) grid.scrollToItem(index)
            focus?.request(key)
            viewModel.focusHandled(key)
        }
    }
    LaunchedEffect(grid, state.items.size) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }.distinctUntilChanged().collect {
            if (it >= state.items.size - 5 && state.items.isNotEmpty()) viewModel.loadMore()
        }
    }
    BackHandler(state.managing) { viewModel.manage(false) }
    Column(modifier.fillMaxSize().padding(start = tvDp(34), end = tvDp(34), top = tvDp(12), bottom = tvDp(26))) {
        if (follow) {
            FollowHeading(if (state.query.kind == LibraryKind.RESERVATIONS) "reservations" else "following", inbox.inbox?.unreadCount ?: 0,
                viewModel::openNotifications, { viewModel.query(state.query.copy(kind = LibraryKind.FOLLOWING)) }, { viewModel.query(state.query.copy(kind = LibraryKind.RESERVATIONS)) }) {
                if (state.query.kind == LibraryKind.FOLLOWING) TvButton(tvText("common.refresh"), viewModel::refresh, enabled = !state.busy, focusKey = "library:refresh")
            }
            Spacer(Modifier.height(tvDp(22)))
        } else {
            Row(Modifier.fillMaxWidth().padding(bottom = tvDp(20)), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(tvDp(28)), verticalAlignment = Alignment.CenterVertically) {
                        LibraryHeadingTitle(tvText(if (state.query.kind == LibraryKind.HISTORY) "ui.watchHistory" else if (state.query.kind == LibraryKind.LIKES) "nav.likes" else "nav.favorites"))
                        if (state.query.kind in setOf(LibraryKind.FAVORITES, LibraryKind.LIKES)) listOf(LibraryKind.FAVORITES, LibraryKind.LIKES).forEach { tab ->
                            LibraryTab(libraryTitle(tab), state.query.kind == tab, { viewModel.query(state.query.copy(kind = tab)) }, "library-tab:$tab")
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(tvDp(12))) {
                    if (state.query.kind == LibraryKind.HISTORY && !state.managing) TvButton(tvText("stats.title"), viewModel::openStatistics)
                    TvButton(if (state.managing) tvText("ui.keypadDone") else tvText("common.manage"), { viewModel.manage() }, enabled = state.items.isNotEmpty() && !state.busy, focusKey = "library:manage")
                    TvButton(tvText("common.clear"), viewModel::requestClear, enabled = state.items.isNotEmpty() && !state.busy)
                }
            }
        }
        if (state.query.kind == LibraryKind.HISTORY) Row(Modifier.padding(bottom = tvDp(18)), horizontalArrangement = Arrangement.spacedBy(tvDp(14))) {
            CompletionFilter.entries.forEach { value -> LibraryFilter(tvText(when (value) { CompletionFilter.ALL -> "common.all"; CompletionFilter.IN_PROGRESS -> "library.unfinished"; CompletionFilter.COMPLETED -> "library.finished" }), state.query.completion == value, { viewModel.query(state.query.copy(completion = value)) }, "history-filter:$value") }
        }
        if (state.query.kind in setOf(LibraryKind.FAVORITES, LibraryKind.LIKES)) Row(Modifier.padding(bottom = tvDp(18)), horizontalArrangement = Arrangement.spacedBy(tvDp(14))) {
            listOf(ContentKind.ALL, ContentKind.REAL, ContentKind.COMIC, ContentKind.AI).forEach { value -> LibraryFilter(contentKindTitle(value), state.query.contentKind == value, { viewModel.query(state.query.copy(contentKind = value)) }, "library-kind:$value") }
        }
        if (state.query.kind == LibraryKind.RESERVATIONS) Row(Modifier.padding(bottom = tvDp(20)), horizontalArrangement = Arrangement.spacedBy(tvDp(14))) {
            LibraryFilter(tvText("common.online"), !upcoming, { viewModel.reservationMode(false) }, "reservation-tab:online")
            LibraryFilter(tvText("common.upcoming"), upcoming, { viewModel.reservationMode(true) }, "reservation-tab:upcoming")
            TvButton(tvText("common.refresh"), viewModel::refresh, enabled = !state.busy, focusKey = "library:refresh")
        }
        if (!follow && state.items.isNotEmpty()) Text(tvText("ui.libraryCount", "total" to (state.total ?: state.items.size), "shown" to state.items.size), Modifier.padding(bottom = tvDp(20)), color = Color(0xFFA9A9B3), fontSize = tvSp(14))
        if (state.managing) Row(Modifier.padding(bottom = tvDp(10)), horizontalArrangement = Arrangement.spacedBy(tvDp(10))) {
            TvButton(tvText("common.all"), viewModel::selectAll)
            TvButton("${tvText("common.delete")} (${state.selected.size})", viewModel::requestRemove, enabled = state.selected.isNotEmpty() && !state.busy)
        }
        val failure = state.failure
        if (failure != null && state.items.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(failure.message, color = HongguoColors.Accent, modifier = Modifier.weight(1f).padding(tvDp(8)))
            TvButton(tvText("common.retry"), viewModel::refresh, focusKey = "library:refresh")
        }
        Box(Modifier.weight(1f)) {
            when {
                state.loading && state.items.isEmpty() -> TvLoading()
                failure != null && state.items.isEmpty() -> TvError(failure, viewModel::refresh, focusKey = "library:refresh")
                state.items.isEmpty() -> TvEmpty(tvText("common.empty"), actionText = tvText("library.findDrama"), onAction = viewModel::discover, actionFocusKey = "library:discover")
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
                            if (state.managing) TvButton((if (entry.drama.seriesId in state.selected) "✓ " else "○ ") + tvText("ui.remove"), { viewModel.select(entry.drama.seriesId) }, Modifier.fillMaxWidth(), selected = entry.drama.seriesId in state.selected, focusKey = "library-remove:${entry.drama.seriesId}")
                        }
                    }
                }
            }
        }
        if (state.loadingMore) Text(tvText("common.loading"), color = HongguoColors.Muted)
        if (state.hasMore && state.failure != null) TvButton(tvText("common.retry"), viewModel::loadMore)
    }
    state.confirm?.let { confirmation -> LibraryConfirmDialog(tvText(if (confirmation == LibraryConfirmation.CLEAR) "common.clear" else "common.delete"), onDismiss = viewModel::dismissConfirmation, onConfirm = viewModel::confirmMutation) }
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
            val expected = drama.publishAtMs?.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).atZone(ZoneId.of("Asia/Shanghai")).format(DateTimeFormatter.ofPattern("M/d HH:mm")) }
            Text(if (expected != null) tvText("ui.publishExpected", "time" to expected) else tvContent(drama.publishText?.ifBlank { null } ?: tvText("ui.publishPending")), Modifier.padding(top = tvDp(7)), color = Color(0xFF50D69B), fontSize = tvSp(15))
        }
        TvButton(tvText("ui.cancelReservation"), cancel, Modifier.widthIn(min = tvDp(110)), enabled = !busy, selected = true, focusKey = "library:RESERVATIONS:${drama.seriesId}", onFocused = onFocused)
    }
}

@Composable
fun NotificationsRoute(viewModel: LibraryViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.notifications.collectAsStateWithLifecycle()
    val account by viewModel.accountState.collectAsStateWithLifecycle()
    val list = key(account.context) { rememberLazyListState(state.firstVisibleItemIndex, state.firstVisibleItemOffset) }
    LaunchedEffect(viewModel, account.context) { viewModel.reloadNotifications() }
    LaunchedEffect(list, account.context) {
        val owner = account.context
        snapshotFlow { list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset }.distinctUntilChanged().collect { (index, offset) -> viewModel.rememberNotificationScroll(owner, index, offset) }
    }
    Column(modifier.fillMaxSize().padding(start = tvDp(34), end = tvDp(34), top = tvDp(12), bottom = tvDp(26))) {
        FollowHeading("notifications", state.inbox?.unreadCount ?: 0, {}, { viewModel.openFollowTab(LibraryKind.FOLLOWING) }, { viewModel.openFollowTab(LibraryKind.RESERVATIONS) })
        Spacer(Modifier.height(tvDp(22)))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(tvText("follow.notifications"), Modifier.weight(1f), fontSize = tvSp(24), fontWeight = FontWeight.Bold)
            TvButton(tvText("follow.markAllRead"), { viewModel.readNotifications(state.inbox?.items.orEmpty().map { it.id }.toSet()) }, enabled = (state.inbox?.unreadCount ?: 0) > 0)
        }
        Spacer(Modifier.height(tvDp(16)))
        state.failure?.let { Row(verticalAlignment = Alignment.CenterVertically) { Text(it.message, Modifier.weight(1f), color = HongguoColors.Accent); TvButton(tvText("common.retry"), { viewModel.reloadNotifications(true) }) } }
        when {
            state.loading && state.inbox == null -> TvLoading()
            state.inbox == null && state.failure != null -> TvError(state.failure!!, { viewModel.reloadNotifications(true) })
            state.inbox?.items.isNullOrEmpty() -> TvEmpty(tvText("common.empty"))
            else -> LazyColumn(Modifier.weight(1f), state = list, contentPadding = PaddingValues(tvDp(5)), verticalArrangement = Arrangement.spacedBy(tvDp(10))) {
                items(state.inbox!!.items, key = { it.id }) { item -> NotificationRow(item, { viewModel.playNotification(item) }, { viewModel.openNotification(item) }) }
            }
        }
    }
}

@Composable
private fun NotificationRow(item: NotificationItem, play: () -> Unit, detail: () -> Unit) {
    val drama = item.drama
    val compact = LocalTvLayout.current.viewportWidth <= 1080
    val shape = RoundedCornerShape(tvDp(10))
    var focused by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = tvDp(if (compact) 156 else 176)).background(if (item.read) Color(0xFF1D1E27) else Color(0xFF24202A), shape).border(tvDp(if (focused) 3 else 1), if (focused) Color.White else if (item.read) Color(0xFF30313C) else HongguoColors.Accent.copy(alpha = .7f), shape).padding(vertical = tvDp(12), horizontal = tvDp(16)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tvDp(18))) {
        Button(play, Modifier.weight(1f).tvFocus("notification:${item.id}").onFocusChanged { focused = it.isFocused }, enabled = item.seriesId != null,
            shape = ButtonDefaults.shape(RoundedCornerShape(tvDp(1))), scale = ButtonDefaults.scale(focusedScale = 1f),
            colors = ButtonDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = Color.Transparent),
            border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(0.dp, Color.Transparent))), contentPadding = PaddingValues(0.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tvDp(18))) {
                AsyncImage(drama?.cover, null, Modifier.width(tvDp(if (compact) 98 else 116)).height(tvDp(if (compact) 132 else 150)).clip(RoundedCornerShape(tvDp(8))).background(Color(0xFF30313A)), contentScale = ContentScale.Crop)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(tvDp(7))) {
                    Text(tvContent(drama?.title?.ifBlank { null } ?: item.title), fontSize = tvSp(19), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (drama != null) {
                        Text(dramaMetadata(drama), color = Color(0xFF9E9FAA), fontSize = tvSp(13), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(tvContent(drama.intro.ifBlank { tvText("ui.noIntro") }), color = Color(0xFF777985), fontSize = tvSp(13), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        (drama.heat ?: drama.favoriteText ?: drama.likeText)?.takeIf { it.isNotBlank() }?.let { Text(tvContent(it), color = Color(0xFFFF8B25), fontSize = tvSp(15), fontWeight = FontWeight.Bold) }
                    }
                    Text(tvContent(item.message), color = Color(0xFFBDBEC9), fontSize = tvSp(14), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (compact) Text(formatNotificationTime(item.createdAtMs), color = Color(0xFF8F909D), fontSize = tvSp(13))
                }
                if (!compact) Text(formatNotificationTime(item.createdAtMs), color = Color(0xFF8F909D), fontSize = tvSp(13))
            }
        }
        TvButton(tvText("common.detail"), detail, enabled = item.seriesId != null, selected = true, focusKey = "notification-detail:${item.id}")
    }
}

@Composable
internal fun LibraryConfirmDialog(title: String, onDismiss: () -> Unit, onConfirm: () -> Unit, message: String? = null) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.width(tvDp(460)).background(HongguoColors.Surface, RoundedCornerShape(tvDp(18))).padding(tvDp(28)), verticalArrangement = Arrangement.spacedBy(tvDp(24))) {
            Text(title, fontSize = tvSp(24), fontWeight = FontWeight.Bold)
            if (message != null) Text(message, color = HongguoColors.Muted, fontSize = tvSp(16))
            Row(horizontalArrangement = Arrangement.spacedBy(tvDp(16))) { TvButton(tvText("common.cancel"), onDismiss, focusKey = "library-confirm:cancel"); TvButton(tvText("common.confirm"), onConfirm, focusKey = "library-confirm:yes") }
        }
    }
}
@Composable internal fun libraryTitle(kind: LibraryKind) = tvText(when (kind) { LibraryKind.HISTORY -> "nav.history"; LibraryKind.FAVORITES -> "nav.favorites"; LibraryKind.LIKES -> "nav.likes"; LibraryKind.FOLLOWING -> "nav.follow"; LibraryKind.RESERVATIONS -> "nav.reservations" })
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
    return if (time > 0) DateFormat.getDateInstance().format(Date(time)) else ""
}
@Composable private fun likedEpisodeText(entry: LibraryEntry): String {
    val episodes = entry.likedVideos.map { it.episode }.filter { it > 0 }.distinct().sorted()
    if (episodes.isEmpty()) return tvText("ui.liked")
    val shown = if (episodes.size > 4) episodes.take(3).joinToString("、") + "等${episodes.size}" else episodes.joinToString("、")
    return tvText("ui.likeSummary", "value" to shown + tvText("ui.episodesSuffix"))
}
private fun formatNotificationTime(ms: Long) = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(ms))
private fun positionClock(ms: Long): String { val seconds = ms.coerceAtLeast(0) / 1000; return "%d:%02d".format(seconds / 60, seconds % 60) }
