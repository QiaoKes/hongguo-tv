package rocks.aston.hongguotv

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import rocks.aston.hongguotv.core.designsystem.TvPopup as Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import rocks.aston.hongguotv.core.designsystem.HongguoColors
import rocks.aston.hongguotv.core.designsystem.LocalTvFocusRegistry
import rocks.aston.hongguotv.core.designsystem.TvFocusRegistry
import rocks.aston.hongguotv.core.designsystem.TvMotion
import rocks.aston.hongguotv.core.designsystem.rememberTvFocusRegistry
import rocks.aston.hongguotv.core.designsystem.tvContent
import rocks.aston.hongguotv.core.designsystem.tvDp
import rocks.aston.hongguotv.core.designsystem.tvFocus
import rocks.aston.hongguotv.core.designsystem.tvSp
import rocks.aston.hongguotv.core.designsystem.tvText
import rocks.aston.hongguotv.core.model.Destination
import rocks.aston.hongguotv.core.model.LibraryEntry
import rocks.aston.hongguotv.core.model.LibraryKind
import rocks.aston.hongguotv.core.model.SidebarMode

/** App chrome only: navigation and the owner-scoped playback snapshot remain app-owned. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppSidebar(
    destination: Destination,
    mode: SidebarMode,
    unreadUpdates: Boolean,
    unreadAnnouncements: Boolean,
    watching: LibraryEntry?,
    onNavigate: (Destination) -> Unit,
    onResume: (LibraryEntry) -> Unit,
    onPlayerFocus: () -> Unit,
) {
    val registry = LocalTvFocusRegistry.current ?: rememberTvFocusRegistry()
    val compact = mode == SidebarMode.ICONS
    val short = LocalConfiguration.current.screenHeightDp <= 560
    val resume = watching.takeUnless { destination is Destination.Home || destination is Destination.Player }
    val directSelection = sidebarSelection(destination)
    var lastSelection by rememberSaveable { mutableStateOf(directSelection ?: "home") }
    SideEffect { if (directSelection != null) lastSelection = directSelection }
    val selection = directSelection ?: lastSelection
    val navItems = remember {
        listOf(
            RailItem("home", "nav.recommend", R.drawable.rail_recommend, Destination.Home()),
            RailItem("search", "nav.search", R.drawable.rail_search, Destination.Search()),
            RailItem("ranks", "nav.rank", R.drawable.rail_rank, Destination.Ranks()),
            RailItem("new", "nav.new", R.drawable.rail_new, Destination.NewSeries()),
            RailItem("history", "nav.history", R.drawable.rail_history, Destination.Library(LibraryKind.HISTORY)),
            RailItem("favorites", "nav.favorites", R.drawable.rail_favorite, Destination.Library(LibraryKind.FAVORITES)),
            RailItem("following", "nav.follow", R.drawable.rail_bell, Destination.Library(LibraryKind.FOLLOWING)),
        )
    }
    val bottomItems = remember {
        listOf(
            RailItem("account", "nav.account", R.drawable.rail_user, Destination.Account),
            RailItem("settings", "nav.settings", R.drawable.rail_settings, Destination.Settings),
        )
    }
    val keys = remember(resume != null) {
        navItems.map { "rail:${it.key}" } +
            (if (resume != null) listOf("rail:watch") else emptyList()) + bottomItems.map { "rail:${it.key}" }
    }
    val navDescription = tvText("accessibility.mainNav")
    val indicator = remember { RailIndicator() }
    var navViewportHeight by remember { mutableStateOf(0) }
    val focusMargin = with(LocalDensity.current) { tvDp(6).toPx() }
    // Unlike catalog rows, the original rail reveals only an obscured edge, with room for its ring.
    val railScrollSpec = remember(focusMargin) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = when {
                offset < focusMargin -> offset - focusMargin
                offset + size > containerSize - focusMargin -> offset + size - containerSize + focusMargin
                else -> 0f
            }
        }
    }
    CompositionLocalProvider(LocalTvFocusRegistry provides registry, LocalBringIntoViewSpec provides railScrollSpec) {
        Column(
            Modifier.width(tvDp(if (compact) 104 else 200)).fillMaxHeight()
                .background(HongguoColors.Sidebar)
                .then(railIndicator(indicator, keys))
                .drawBehind { drawLine(Color.White.copy(alpha = .04f), Offset(size.width, 0f), Offset(size.width, size.height), 1.dp.toPx()) }
                .padding(start = tvDp(15), end = tvDp(15), top = tvDp(20), bottom = tvDp(16))
                .semantics { contentDescription = navDescription },
        ) {
            Row(
                Modifier.fillMaxWidth().height(tvDp(48)).padding(horizontal = tvDp(if (compact) 0 else 9)),
                horizontalArrangement = if (compact) Arrangement.Center else Arrangement.spacedBy(tvDp(11)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(painterResource(R.drawable.ic_launcher), contentDescription = null, Modifier.size(tvDp(if (compact) 44 else 29)))
                if (!compact) Text(tvText("app.name"), color = Color(0xFFF8F8FB), fontSize = tvSp(21), fontWeight = FontWeight.Bold, letterSpacing = .03.em, maxLines = 1)
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().padding(top = tvDp(20))
                    .onSizeChanged { navViewportHeight = it.height }
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = tvDp(8), vertical = tvDp(if (short && resume != null) 4 else 10)),
                verticalArrangement = Arrangement.spacedBy(tvDp(if (short && resume != null) 3 else 5)),
            ) {
                navItems.forEach { item ->
                    RailButton(item, compact, selection == item.key, item.key == "following" && unreadUpdates,
                        registry, keys, indicator, onPlayerFocus, onNavigate, navViewportHeight)
                }
            }
            if (resume != null) {
                Box(Modifier.fillMaxWidth().padding(start = tvDp(3), end = tvDp(3), top = tvDp(6))
                    .drawBehind { drawLine(Color(0xFF30313B), Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) }
                    .padding(top = tvDp(if (short) 6 else 10))) {
                    WatchingReturn(resume, compact, short, Modifier.railKeys("rail:watch", keys, registry, indicator, onPlayerFocus), onResume)
                }
            }
            Column(Modifier.fillMaxWidth().padding(top = tvDp(24)), verticalArrangement = Arrangement.spacedBy(tvDp(5))) {
                bottomItems.forEach { item ->
                    RailButton(item, compact, selection == item.key, item.key == "settings" && unreadAnnouncements,
                        registry, keys, indicator, onPlayerFocus, onNavigate)
                }
            }
        }
    }
}

private data class RailItem(val key: String, val textKey: String, @DrawableRes val icon: Int, val destination: Destination)

internal fun sidebarSelection(destination: Destination): String? = when (destination) {
    is Destination.Home -> "home"
    Destination.Discover, is Destination.Search, is Destination.Category -> "search"
    is Destination.Ranks, Destination.Radar -> "ranks"
    is Destination.NewSeries, is Destination.Calendar -> "new"
    is Destination.Library -> when (destination.kind) {
        LibraryKind.HISTORY -> "history"
        LibraryKind.FAVORITES, LibraryKind.LIKES -> "favorites"
        LibraryKind.FOLLOWING, LibraryKind.RESERVATIONS -> "following"
    }
    Destination.Notifications -> "following"
    Destination.Account -> "account"
    Destination.Statistics -> "history"
    Destination.Settings -> "settings"
    is Destination.Detail, is Destination.ActorDetail, is Destination.Player -> null
}

private class RailIndicator {
    var focused by mutableStateOf<String?>(null)
    val bounds = androidx.compose.runtime.mutableStateMapOf<String, Rect>()
    var origin by mutableStateOf(Offset.Zero)
    var lastDrawn: Rect? = null
    var lastKey: String? = null
    var lastMoveAt: Long? = null
    var repeating = false
}

private fun railIndicator(indicator: RailIndicator, keys: List<String>): Modifier = Modifier.composed {
    val key = indicator.focused
    val start = remember(key) {
        val previous = indicator.lastKey
        indicator.lastDrawn?.takeIf { !indicator.repeating && previous != null && key != null &&
            kotlin.math.abs(keys.indexOf(previous) - keys.indexOf(key)) == 1 }
    }
    // Show movement on the focus frame, before the animation clock's first tick.
    val fraction = remember(key) { Animatable(if (start == null) 1f else .16f) }
    LaunchedEffect(fraction) {
        if (start != null) fraction.animateTo(1f, TvMotion.rail)
    }
    val radius = tvDp(if (key == "rail:watch") 10 else 13)
    Modifier.onGloballyPositioned { indicator.origin = it.positionInRoot() }
        .drawWithContent {
            val target = key?.let { indicator.bounds[it] }
            indicator.lastKey = key
            if (target == null || target.isEmpty) {
                indicator.lastDrawn = null
                drawContent()
                return@drawWithContent
            }
            val rect = if (start == null) target else lerp(start, target, fraction.value)
            indicator.lastDrawn = rect
            val position = rect.topLeft - indicator.origin
            val corner = CornerRadius(radius.toPx())
            val fill = if (key == "rail:watch") Color(0xFF272831) else HongguoColors.Focused
            drawRoundRect(fill, position, rect.size, corner)
            drawContent()
            drawRoundRect(Color.White, position, rect.size, corner, style = Stroke(2.dp.toPx()))
        }
}

private fun Modifier.railKeys(key: String, keys: List<String>, registry: TvFocusRegistry, indicator: RailIndicator, onContentFocus: () -> Unit): Modifier =
    onGloballyPositioned { indicator.bounds[key] = it.boundsInRoot() }
    .onFocusChanged {
        if (it.isFocused) indicator.focused = key
        else if (indicator.focused == key) indicator.focused = null
    }.onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) false else when (event.key) {
            Key.DirectionUp, Key.DirectionDown -> {
                val input = event.nativeKeyEvent
                indicator.repeating = input.repeatCount > 0 ||
                    indicator.lastMoveAt?.let { input.eventTime - it in 0L..120L } == true
                indicator.lastMoveAt = input.eventTime
                val index = keys.indexOf(key)
                val delta = if (event.key == Key.DirectionUp) -1 else 1
                val target = (index + delta).mod(keys.size)
                if (target != index) registry.request(keys[target])
                true
            }
            Key.DirectionLeft -> true
            Key.DirectionRight -> { onContentFocus(); true }
            else -> false
        }
    }

@Composable
private fun RailButton(
    item: RailItem,
    compact: Boolean,
    selected: Boolean,
    unread: Boolean,
    registry: TvFocusRegistry,
    keys: List<String>,
    indicator: RailIndicator,
    onContentFocus: () -> Unit,
    onNavigate: (Destination) -> Unit,
    scrollViewportHeight: Int = 0,
) {
    val reveal = remember { BringIntoViewRequester() }
    var focused by remember { mutableStateOf(false) }
    // tvFocus already reveals each move. Only correct a changed viewport here.
    LaunchedEffect(scrollViewportHeight) {
        if (focused && scrollViewportHeight > 0) {
            // Startup may focus before placement, or add Continue watching and shrink the rail.
            // Reveal again with the measured viewport without issuing another focus request.
            withFrameNanos { }
            if (focused) reveal.bringIntoView()
        }
    }
    val label = tvText(item.textKey)
    val unreadLabel = if (item.key == "following") tvText("ui.followHasUnread") else tvText("settings.announcementsTitle")
    val shape = RoundedCornerShape(tvDp(13))
    Button(
        onClick = { onNavigate(item.destination) },
        modifier = Modifier.fillMaxWidth().height(tvDp(54)).railKeys("rail:${item.key}", keys, registry, indicator, onContentFocus)
            .bringIntoViewRequester(reveal).tvFocus("rail:${item.key}").onFocusChanged { focused = it.isFocused }.semantics {
                this.selected = selected
                if (compact) contentDescription = label
                if (unread) stateDescription = unreadLabel
            },
        shape = ButtonDefaults.shape(shape),
        scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(
            containerColor = if (selected) HongguoColors.Selected else Color.Transparent,
            contentColor = if (selected) HongguoColors.Accent else HongguoColors.Muted,
            focusedContainerColor = Color.Transparent,
            focusedContentColor = Color.White,
        ),
        border = ButtonDefaults.border(focusedBorder = Border.None),
        contentPadding = PaddingValues(horizontal = tvDp(if (compact) 0 else 16)),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = if (compact) Alignment.Center else Alignment.CenterStart) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tvDp(15))) {
                Icon(painterResource(item.icon), contentDescription = null, Modifier.size(tvDp(if (compact) 36 else 32)))
                if (!compact) Text(label, fontSize = tvSp(20), fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (unread) Box(
                Modifier.align(if (compact) Alignment.TopCenter else Alignment.CenterEnd)
                    .offset(x = tvDp(if (compact) 16 else 0), y = tvDp(if (compact) 6 else 0))
                    .size(tvDp(9)).drawBehind { drawCircle(HongguoColors.Sidebar, radius = size.minDimension / 2 + 2.dp.toPx()) }
                    .background(HongguoColors.Accent, CircleShape),
            )
        }
    }
}

@Composable
private fun WatchingReturn(entry: LibraryEntry, compact: Boolean, short: Boolean, modifier: Modifier, onResume: (LibraryEntry) -> Unit) {
    val shape = RoundedCornerShape(tvDp(10))
    var focused by remember { mutableStateOf(false) }
    var titleOverflow by remember(entry.drama.title, compact) { mutableStateOf(false) }
    val title = tvContent(entry.drama.title.ifBlank { tvText("ui.unnamedDrama") })
    val seconds = entry.positionMs.coerceAtLeast(0) / 1000
    val position = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
    val episode = entry.episode.coerceAtLeast(1)
    val metadata = tvText("watching.episodePosition", "episode" to episode, "position" to position)
    val accessibility = tvText("watching.accessibility", "title" to title, "episode" to episode, "position" to position)
    Box {
        Button(
            onClick = { onResume(entry) },
            modifier = modifier.fillMaxWidth().tvFocus("rail:watch").onFocusChanged { focused = it.isFocused }
                .semantics { contentDescription = accessibility },
            shape = ButtonDefaults.shape(shape),
            scale = ButtonDefaults.scale(focusedScale = 1f),
            colors = ButtonDefaults.colors(containerColor = Color(0xFF1B1C24), contentColor = HongguoColors.Text,
                focusedContainerColor = Color.Transparent, focusedContentColor = Color.White),
            border = ButtonDefaults.border(
                border = Border(BorderStroke(1.dp, Color(0xFF2B2C35)), shape = shape),
                focusedBorder = Border.None,
            ),
            contentPadding = PaddingValues(tvDp(if (compact || short) 7 else 9)),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (compact) Arrangement.Center else Arrangement.Start) {
                Box(Modifier.width(tvDp(36)).height(tvDp(if (short) 46 else 50)).clip(RoundedCornerShape(tvDp(5))).background(Color(0xFF30313B))) {
                    var image by remember(entry.drama.cover, entry.drama.coverFallback) { mutableStateOf(entry.drama.cover) }
                    AsyncImage(model = image, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                        onError = { entry.drama.coverFallback?.takeIf { it != image }?.let { image = it } })
                    Box(Modifier.align(Alignment.BottomEnd).padding(end = tvDp(3), bottom = tvDp(3)).size(tvDp(17))
                        .background(HongguoColors.Text, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.rail_play), contentDescription = null, modifier = Modifier.size(tvDp(11)), tint = Color(0xFF25252F))
                    }
                }
                if (!compact) Column(Modifier.weight(1f).padding(start = tvDp(9))) {
                    Text(tvText("watching.continue"), color = Color(0xFFAAAAB8), fontSize = tvSp(11), lineHeight = tvSp(11) * 1.5f)
                    Text(title, color = Color(0xFFECECF2), fontSize = tvSp(14), fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, onTextLayout = { titleOverflow = it.hasVisualOverflow })
                    Text(metadata, Modifier.padding(top = tvDp(3)), color = Color(0xFFB7B8C6), fontSize = tvSp(11), lineHeight = tvSp(11) * 1.5f, maxLines = 1)
                }
            }
        }
        if (focused && (compact || titleOverflow)) WatchingTooltip(title, metadata)
    }
}

@Composable
private fun WatchingTooltip(title: String, metadata: String) {
    val gap = with(LocalDensity.current) { tvDp(12).roundToPx() }
    val margin = with(LocalDensity.current) { tvDp(8).roundToPx() }
    val position = remember(gap, margin) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset =
                IntOffset((anchorBounds.right + gap).coerceIn(margin, (windowSize.width - popupContentSize.width - margin).coerceAtLeast(margin)),
                    anchorBounds.top.coerceIn(margin, (windowSize.height - popupContentSize.height - margin).coerceAtLeast(margin)))
        }
    }
    Popup(popupPositionProvider = position, properties = PopupProperties(focusable = false, dismissOnBackPress = false, dismissOnClickOutside = false)) {
        Column(Modifier.width(tvDp(230).coerceAtMost((LocalConfiguration.current.screenWidthDp - 16).coerceAtLeast(1).dp))
            .background(Color(0xFF24242F), RoundedCornerShape(tvDp(8)))
            .border(1.dp, Color(0xFF4A4A58), RoundedCornerShape(tvDp(8)))
            .padding(horizontal = tvDp(15), vertical = tvDp(12))) {
            Text(tvText("watching.continue"), color = Color(0xFFAAAAB8), fontSize = tvSp(11), lineHeight = tvSp(11) * 1.5f)
            Text(title, Modifier.padding(top = tvDp(3)), color = HongguoColors.Text, fontSize = tvSp(16), fontWeight = FontWeight.Bold)
            Text("$metadata · ${tvText("watching.fullscreen")}", Modifier.padding(top = tvDp(3)), color = Color(0xFFB7B8C6), fontSize = tvSp(11), lineHeight = tvSp(11) * 1.5f)
        }
    }
}
