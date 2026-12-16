package rocks.aston.hongguotv.feature.player

import android.graphics.BitmapFactory
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Border
import androidx.tv.material3.Icon
import rocks.aston.hongguotv.feature.R
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import rocks.aston.hongguotv.core.designsystem.TvDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import rocks.aston.hongguotv.core.designsystem.*
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.playback.MpvSurfaceHost
import java.util.Base64

// The channel bar and the media surface are siblings. Menu must work from either.
@Composable
fun Modifier.playerMenuKeys(vm: PlayerViewModel, active: Boolean): Modifier {
    val registry = LocalTvFocusRegistry.current
    return onPreviewKeyEvent { event ->
        val key = event.nativeKeyEvent
        val state = vm.state.value
        if (!active || !state.controlsVisible || state.panel != PlayerPanel.NONE ||
            state.phoneEditor != null || state.failure != null || state.endPrompt != null ||
            !key.isPlayerMenu()) return@onPreviewKeyEvent false
        if (event.type == KeyEventType.KeyDown && key.repeatCount == 0) {
            vm.revealControls()
            val last = registry?.lastKey("player-controls")?.takeUnless { it.endsWith(":timeline") }
            registry?.request(last ?: "player-controls:pause")
        }
        true
    }
}

private fun KeyEvent.isPlayerMenu() = keyCode == KeyEvent.KEYCODE_MENU ||
    keyCode == KeyEvent.KEYCODE_TV_CONTENTS_MENU || keyCode == KeyEvent.KEYCODE_TV_MEDIA_CONTEXT_MENU

/** Keep this composable at one stable app position when changing recommendation/fullscreen routes. */
@Composable
fun SharedPlayerStage(
    viewModel: PlayerViewModel,
    modifier: Modifier = Modifier,
    onOpenDetail: (String,String)->Unit = { _,_ -> },
    onOpenSupport: ()->Unit = {},
    onFeedStep: (Int)->Unit = {},
    onDimensions: (Long,Int,Int)->Unit = { _,_,_ -> },
    onFullscreenChanged: (Boolean)->Unit = {},
    onSidebarFocus: ()->Unit = {},
    onExportDiagnostics: (String)->Unit = {},
    active: Boolean = true,
    feedHandoff: Boolean = false,
    onOpenSeasons: (String,String)->Unit = onOpenDetail,
    onAdvanceRecommendation: (Long)->Unit = {},
    feedIndex: Int = -1,
) {
    val live = viewModel.state.collectAsStateWithLifecycle()

    // Playback clock ticks belong to time-dependent UI, not the whole video surface.
    val state by remember(live) {
        derivedStateOf(structuralEqualityPolicy()) {
            val current = live.value
            current.copy(playback = current.playback.copy(positionMs = 0L, bufferedUntilMs = 0L))
        }
    }
    val feed = remember { FocusRequester() }
    val registry = LocalTvFocusRegistry.current
    val surfaceLabel = tvText("hero.recommendVideo")
    val copyMotion = rememberTvContentMotion(feedIndex, !state.automaticSelection && state.recommendation, feedHandoff)
    val timelineLabel = tvText("hero.playbackProgress")
    var lastControl by remember { mutableStateOf("player-controls:pause") }
    val controlFocus = remember { mutableStateOf<String?>(null) }
    var focusedControl by controlFocus
    val toolbarList = rememberLazyListState()
    val view = LocalView.current
    var openingMenu by remember(active, state.panel) { mutableStateOf(false) }
    val pendingKeys = remember(active, state.panel) { ArrayList<KeyEvent>() }
    val showSeasons = state.drama?.multiSeason == true || (state.drama?.seasonIndex ?: 0) > 0 || state.seasons.size > 1 || state.seasons.any { it.label.isNotBlank() || (it.drama.seasonIndex ?: 0) > 0 }
    val controlIds = remember(showSeasons) {
        buildList { add("pause"); add("episodes"); if (showSeasons) add("seasons"); addAll(listOf("quality","speed","diagnostics","danmaku","send","fullscreen")) }
    }
    var stageFocused by remember { mutableStateOf(false) }
    LaunchedEffect(state.fullscreen) { onFullscreenChanged(state.fullscreen) }
    // A new selection can reach Compose before the player. Keep its pending media lease.
    val stageVisible = active || feedHandoff
    LaunchedEffect(stageVisible) { viewModel.setVisible(stageVisible) }
    val playbackWindowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(viewModel,playbackWindowFocused) { viewModel.playbackWindowFocus(playbackWindowFocused) }
    val advanceRecommendation by rememberUpdatedState(onAdvanceRecommendation)
    LaunchedEffect(viewModel,active) {
        if (active) viewModel.effects.collect { effect -> when (effect) {
            is PlayerEffect.AdvanceRecommendation -> {
                val current = viewModel.state.value
                if (current.recommendation && current.selectionRevision == effect.selectionRevision && current.playback.source == effect.source) advanceRecommendation(effect.selectionRevision)
            }
        } }
    }
    var consumedFeedFocus by remember { mutableStateOf(0L) }
    LaunchedEffect(active,state.feedFocusRevision) {
        if (active && state.feedFocusRevision != consumedFeedFocus && feed.requestFocus()) {
            consumedFeedFocus = state.feedFocusRevision
        }
    }
    LaunchedEffect(state.toolbarFocusRevision) {
        if (active && state.controlsVisible && state.toolbarFocusRevision > 0) {
            val index = controlIds.indexOf(lastControl.substringAfter(':')).takeIf { it >= 0 } ?: 0
            lastControl = "player-controls:${controlIds[index]}"
            if (toolbarList.layoutInfo.visibleItemsInfo.none { it.index == index }) toolbarList.scrollToItem(index)
            registry?.request(lastControl)
            if (openingMenu) {
                if (focusedControl != lastControl) withFrameNanos { }
                openingMenu = false
                if (focusedControl == lastControl) pendingKeys.forEach { view.dispatchKeyEvent(it) }
                pendingKeys.clear()
            }
        }
    }
    LaunchedEffect(active,state.recommendation,state.playback.firstFrameReady,state.presentationSource,state.selectionRevision) {
        if (active && state.recommendation && state.playback.firstFrameReady && state.presentationSource == state.playback.source && state.presentationWidth > 0 && state.presentationHeight > 0) {
            onDimensions(state.selectionRevision,state.presentationWidth,state.presentationHeight)
        }
    }
    BackHandler(enabled = active && (state.phoneEditor != null || state.panel != PlayerPanel.NONE || state.fullscreen || (stageFocused && state.controlsVisible))) {
        openingMenu = false
        pendingKeys.clear()
        val fullscreen = state.fullscreen
        viewModel.back()
        if (fullscreen && !viewModel.state.value.fullscreen) onSidebarFocus()
    }
    LaunchedEffect(active,state.failure) { if (active && state.failure != null) registry?.request("player-failure:retry") }
    val discussionWidth = playerDiscussionPanelWidth()
    val showChrome = active && state.controlsVisible && state.panel != PlayerPanel.END_RECOMMENDATIONS
    val stageModifier = if (active && state.panel == PlayerPanel.COMMENTS) modifier.padding(end = discussionWidth) else modifier
    BoxWithConstraints(stageModifier.background(Color.Black).onFocusChanged { stageFocused = it.hasFocus; viewModel.playbackFocus(it.hasFocus) }.focusGroup().onPreviewKeyEvent { event ->
        val code = event.nativeKeyEvent.keyCode
        if (openingMenu && (code in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER ||
                code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER)) {
            if (pendingKeys.size < 12) pendingKeys.add(KeyEvent(event.nativeKeyEvent))
            return@onPreviewKeyEvent true
        }
        val menu = event.nativeKeyEvent.isPlayerMenu()
        val global = menu || code in setOf(KeyEvent.KEYCODE_MEDIA_PLAY,KeyEvent.KEYCODE_MEDIA_PAUSE,KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,KeyEvent.KEYCODE_MEDIA_REWIND)
        if (!active || !global || state.panel != PlayerPanel.NONE) false
        else {
            if (event.type == KeyEventType.KeyDown) {
                if (menu && event.nativeKeyEvent.repeatCount == 0) openingMenu = true
                viewModel.handleKey(code,event.nativeKeyEvent.repeatCount)
            }
            true
        }
    }) {
        PortraitBackdrop(viewModel,state,active,Modifier.fillMaxSize())
        AndroidView(factory = { MpvSurfaceHost(it,viewModel.controller) },modifier = Modifier.fillMaxSize(),onRelease = { it.release() })
        // SurfaceView clears its bounds in the window. Paint all controls after both surfaces.
        LiveDanmaku(live,active,Modifier.fillMaxSize())
        if (active && state.showCover && state.preparing) {
            // Some TV HEIC decoders return a successful image with green columns.
            val drama = state.drama
            var cover by remember(drama?.cover, drama?.coverFallback) {
                mutableStateOf(drama?.coverFallback ?: drama?.cover)
            }
            AsyncImage(cover, null, Modifier.fillMaxSize().background(Color.Black), contentScale = ContentScale.Fit, onError = { cover = drama?.cover })
        }
        if (showChrome) {
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color(0xFF0B0C10).copy(.74f),.5f to Color.Transparent,1f to Color.Transparent)))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent,.56f to Color.Transparent,1f to Color(0xFF0B0C10).copy(.95f))))
        }
        // Sole feed target. Buttons and editors consume their own keys; no held-confirm duplicates.
        var feedFocused by remember { mutableStateOf(false) }
        val retainFeed = feedHandoff && feedFocused && state.recommendation && !state.fullscreen && state.panel == PlayerPanel.NONE
        Box(Modifier.fillMaxSize().semantics { contentDescription = surfaceLabel; role = Role.Button }.focusRequester(feed).focusProperties { canFocus = active || retainFeed }.onFocusChanged {
                feedFocused = it.isFocused
                viewModel.feedFocus(it.isFocused)
                if (it.isFocused) viewModel.toolbarFocus(false)
            }
            .onKeyEvent { event ->
                val native = event.nativeKeyEvent
                val vertical = native.keyCode == KeyEvent.KEYCODE_DPAD_UP || native.keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                if ((!active && !(retainFeed && vertical)) || state.panel != PlayerPanel.NONE) false
                else if (native.keyCode == KeyEvent.KEYCODE_DPAD_LEFT && !state.fullscreen && (state.recommendation || state.controlsVisible)) {
                    if (event.type == KeyEventType.KeyDown && native.repeatCount == 0) onSidebarFocus(); true
                } else if (native.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && !state.fullscreen && (state.recommendation || state.controlsVisible)) {
                    if (event.type == KeyEventType.KeyDown && native.repeatCount == 0) {
                        viewModel.revealControls()
                        registry?.request("player-actions:like")
                    }
                    true
                } else if (vertical && state.recommendation && !state.fullscreen) {
                    if (event.type == KeyEventType.KeyDown && native.repeatCount == 0) onFeedStep(if (native.keyCode == KeyEvent.KEYCODE_DPAD_UP) -1 else 1); true
                } else if (event.type == KeyEventType.KeyDown) viewModel.handleKey(native.keyCode,native.repeatCount)
                else native.keyCode in setOf(KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_NUMPAD_ENTER,KeyEvent.KEYCODE_MENU,KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent.KEYCODE_DPAD_RIGHT,KeyEvent.KEYCODE_DPAD_UP,KeyEvent.KEYCODE_DPAD_DOWN)
            }.focusable())
        if (state.panel != PlayerPanel.COMMENTS) Text(state.clock,Modifier.align(Alignment.TopEnd).padding(top = tvDp(26),end = tvDp(34)),fontSize = tvSp(14),lineHeight = tvSp(20),fontWeight = FontWeight.Normal,color = Color.White.copy(.82f),style = TextStyle(shadow = Shadow(Color.Black.copy(.8f),Offset(0f,1f),4f)))
        if (showChrome) {
            val title = tvContent(state.drama?.title.orEmpty())
            val episodeLabel = state.episode?.let { tvText("content.episodeNumber","episode" to it.index) }.orEmpty()
            val totalLabel = state.drama?.episodeCount?.takeIf { it > 0 }?.let { tvText("content.episodeCount","count" to it) }.orEmpty()
            Column(Modifier.align(Alignment.TopStart).then(copyMotion).padding(start = tvDp(34),top = tvDp(84)).widthIn(max = minOf(tvDp(560),tvDp(LocalTvLayout.current.viewportWidth)/2)),verticalArrangement = Arrangement.spacedBy(tvDp(6))) {
                Text(title,fontSize = tvSp(17),lineHeight = tvSp(20),fontWeight = FontWeight.Bold,maxLines = 1,overflow = TextOverflow.Ellipsis,color = Color.White)
                if (!state.preparing) Text(episodeLabel,fontSize = tvSp(14),lineHeight = tvSp(17),color = Color(0xFFC9C9D2))
            }
            val copyLeft = maxWidth*.08f
            val copyWidth = maxWidth*.65f
            Column(Modifier.align(Alignment.BottomStart).then(copyMotion).padding(start = copyLeft,bottom = tvDp(208)).widthIn(max = copyWidth)) {
                (state.engagement?.rankBadge ?: state.drama?.rankBadge)?.takeIf { it.isNotBlank() }?.let { badge ->
                    Row(Modifier.padding(bottom = tvDp(9)).clip(RoundedCornerShape(tvDp(7))).background(Color.Black.copy(.24f)).border(tvDp(1),Color.White.copy(.18f),RoundedCornerShape(tvDp(7))).padding(horizontal = tvDp(9),vertical = tvDp(5)),verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(tvDp(6))) {
                        Icon(painterResource(R.drawable.player_ic_rank),null,Modifier.size(tvDp(16)),tint = Color.White.copy(.88f))
                        Text(tvContent(badge),fontSize = tvSp(15),lineHeight = tvSp(21),fontWeight = FontWeight.Medium,maxLines = 1,overflow = TextOverflow.Ellipsis,color = Color.White.copy(.88f))
                    }
                }
                Text(title,fontSize = tvSp(22),lineHeight = tvSp(26),fontWeight = FontWeight.Bold,color = Color.White)
            }
            Text(listOf(if (state.preparing) "" else episodeLabel,totalLabel).filter { it.isNotBlank() }.joinToString(" · "),Modifier.align(Alignment.BottomStart).then(copyMotion).padding(start = copyLeft,bottom = tvDp(178)).widthIn(max = copyWidth),fontSize = tvSp(15),lineHeight = tvSp(18),color = Color(0xFFC9C9D2))
            Text(tvContent(state.drama?.intro.orEmpty()),Modifier.align(Alignment.BottomStart).then(copyMotion).padding(start = copyLeft,bottom = tvDp(130)).widthIn(max = minOf(tvDp(650),copyWidth)),fontSize = tvSp(14),lineHeight = tvSp(21),color = HongguoColors.Muted,maxLines = 2,overflow = TextOverflow.Ellipsis)
            val compact = LocalTvLayout.current.viewportWidth <= 1400
            val actionTextMeasurer = rememberTextMeasurer()
            val actionDensity = LocalDensity.current
            val actionCountStyle = TextStyle(fontSize = tvSp(19),lineHeight = tvSp(22),fontWeight = FontWeight.SemiBold)
            val engagement = state.engagement
            val commentCount = state.commentsTotal ?: engagement?.comments
            val actionTextWidth = remember(actionTextMeasurer, actionCountStyle, engagement, commentCount) {
                listOf(engagement?.likes, engagement?.favorites, commentCount)
                    .maxOf { actionTextMeasurer.measure(it?.let(::compactCount) ?: "—",actionCountStyle,maxLines = 1).size.width }
            }
            // The original action column has a 66px minimum, then grows to its widest count.
            // Reserve both 8dp insets and a small glyph allowance so the unit never wraps away.
            val actionWidth = maxOf(tvDp(66),with(actionDensity) { actionTextWidth.toDp() }+tvDp(18))
            Column(Modifier.align(Alignment.CenterEnd).padding(end = tvDp(if (compact) 16 else 30)).onPreviewKeyEvent { event ->
                val code = event.nativeKeyEvent.keyCode
                if (code !in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown) {
                    viewModel.revealControls()
                    val current = registry?.lastKey("player-actions")
                    when (code) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> feed.requestFocus()
                        KeyEvent.KEYCODE_DPAD_UP -> registry?.request(if (current == "player-actions:comments") "player-actions:favorite" else "player-actions:like")
                        KeyEvent.KEYCODE_DPAD_DOWN -> when (current) {
                            "player-actions:like" -> registry.request("player-actions:favorite")
                            "player-actions:favorite" -> registry.request("player-actions:comments")
                            "player-actions:comments" -> {
                                lastControl = "player-controls:fullscreen"
                                viewModel.revealControls(true)
                            }
                        }
                    }
                }
                true
            },verticalArrangement = Arrangement.spacedBy(tvDp(12))) {
                PlayerAction(R.drawable.player_ic_like,tvText("nav.likes"),state.engagement?.likes,state.liked,"player-actions:like",actionWidth) { viewModel.toggleLike() }
                PlayerAction(if (state.favorite) R.drawable.player_ic_favorite_filled else R.drawable.player_ic_favorite,tvText("nav.favorites"),state.engagement?.favorites,state.favorite,"player-actions:favorite",actionWidth) { viewModel.toggleFavorite() }
                PlayerAction(R.drawable.player_ic_comment,tvText("modal.reviews"),commentCount,false,"player-actions:comments",actionWidth) { viewModel.showPanel(PlayerPanel.COMMENTS) }
            }
            val controlSide = tvDp(if (compact) 16 else 28)
            val toolbarWidth = maxWidth - controlSide * 2
            val playing = state.playback.phase in setOf(PlaybackPhase.PLAYING,PlaybackPhase.BUFFERING)
            val onControlFocus: (String,Boolean)->Unit = { key,focused ->
                if (focused) { lastControl = key; focusedControl = key }
                else if (focusedControl == key) focusedControl = null
            }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = controlSide,end = controlSide,bottom = tvDp(16)),verticalArrangement = Arrangement.spacedBy(tvDp(if (compact) 6 else 12))) {
                val duration = if (state.preparing) 0L else state.playback.durationMs
                Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(tvDp(13))) {
                    val seconds by remember(live) { derivedStateOf { live.value.playback.positionMs / 1000L } }
                    Text("${timeLabel(if (state.preparing) 0L else seconds * 1000L)} / ${if (duration > 0) timeLabel(duration) else "--:--"}",fontSize = tvSp(15),color = Color(0xFFEEEEF3))
                    var timelineFocus by remember { mutableStateOf(false) }
                    val trackHeight = tvDp(4)
                    val knobRadius = tvDp(if (timelineFocus) 9 else 5)
                    val haloRadius = tvDp(13)
                    Canvas(Modifier.weight(1f).height(tvDp(44))
                        .semantics { contentDescription = timelineLabel; progressBarRangeInfo = ProgressBarRangeInfo(live.value.playback.positionMs.coerceIn(0,duration.coerceAtLeast(1)).toFloat(),0f..duration.coerceAtLeast(1).toFloat()); setProgress { vmPosition -> viewModel.seekTo(vmPosition.toLong()); true } }.focusProperties { canFocus = duration > 0 && state.playback.firstFrameReady }.tvFocus("player-controls:timeline").onFocusChanged { timelineFocus = it.isFocused; if (it.isFocused) viewModel.toolbarFocus(true) }
                        .onKeyEvent { event ->
                            val code = event.nativeKeyEvent.keyCode
                            if (code !in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER && code != KeyEvent.KEYCODE_ENTER && code != KeyEvent.KEYCODE_NUMPAD_ENTER) false
                            else { if (event.type == KeyEventType.KeyDown) when (code) {
                                KeyEvent.KEYCODE_DPAD_LEFT -> viewModel.seek(-10_000)
                                KeyEvent.KEYCODE_DPAD_RIGHT -> viewModel.seek(10_000)
                                KeyEvent.KEYCODE_DPAD_UP -> feed.requestFocus()
                                else -> if (event.nativeKeyEvent.repeatCount == 0) viewModel.revealControls(true)
                            }; true }
                        }.focusable()) {
                        val bar = trackHeight.toPx()
                        val progress = if (duration > 0) (live.value.playback.positionMs.toFloat()/duration).coerceIn(0f,1f) else 0f
                        val fill = size.width*progress
                        drawRoundRect(Color.White.copy(.35f),Offset(0f,(size.height-bar)/2),Size(size.width,bar),CornerRadius(bar,bar))
                        if (fill > 0) drawRoundRect(HongguoColors.Accent,Offset(0f,(size.height-bar)/2),Size(fill,bar),CornerRadius(bar,bar))
                        if (duration > 0 && state.playback.firstFrameReady) {
                            val center = Offset(fill,size.height/2)
                            if (timelineFocus) drawCircle(Color.White.copy(.18f),haloRadius.toPx(),center)
                            drawCircle(Color.White,knobRadius.toPx(),center)
                        }
                    }
                }
                PlayerToolbar(
                    viewModel, toolbarList, controlFocus, onControlFocus, feed,
                    toolbarWidth, controlIds.size, playing,
                    duration > 0 && state.playback.firstFrameReady, state.fullscreen,
                    state.preferences, state.quality, state.drama, totalLabel, showSeasons, state.seasons,
                    onOpenDetail, onOpenSeasons, onSidebarFocus,
                )
            }
        }
        val seasonHint by remember(live, active, playbackWindowFocused) {
            derivedStateOf { playerNextSeasonHint(live.value, active, playbackWindowFocused) }
        }
        seasonHint?.let { hint ->
            PlayerNextSeasonHint(hint,state.controlsVisible,maxWidth,Modifier.align(Alignment.BottomEnd))
        }
        state.failure?.takeIf { active }?.let { failure -> Column(Modifier.align(Alignment.Center).widthIn(max = tvDp(650)).background(HongguoColors.Surface,RoundedCornerShape(tvDp(15))).padding(tvDp(24)).onPreviewKeyEvent { event ->
            val key = event.nativeKeyEvent
            if (state.panel != PlayerPanel.NONE || key.keyCode !in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_DOWN) false
            else {
                if (event.type == KeyEventType.KeyDown && key.repeatCount == 0) {
                    val delta = if (key.keyCode == KeyEvent.KEYCODE_DPAD_UP) -1 else 1
                    if (state.recommendation && !state.fullscreen) onFeedStep(delta) else viewModel.stepEpisode(delta)
                }
                true
            }
        }) {
            Text(tvText("player.unavailable"),fontSize = tvSp(24)); Text(failure.message,Modifier.padding(vertical = tvDp(14)),fontSize = tvSp(17))
            Row(horizontalArrangement = Arrangement.spacedBy(tvDp(10))) { TvButton(tvText("common.retry"),{ viewModel.retry() },focusKey = "player-failure:retry"); TvButton(tvText("modal.diagnostics"),{ viewModel.showPanel(PlayerPanel.DIAGNOSTICS) }) }
        } }
        state.notice?.takeIf { active }?.let { notice -> TvButton(notice.message,{ viewModel.clearNotice() },Modifier.align(Alignment.TopCenter).padding(tvDp(12))) }
        if (active && state.panel != PlayerPanel.NONE) PlayerDialog(live.value,viewModel,onOpenSupport,onExportDiagnostics,maxWidth)
    }
    state.endPrompt?.takeIf { active }?.let { prompt ->
        PlayerEndPromptDialog(prompt,{ viewModel.confirmEndPrompt(prompt.source,prompt.kind) },{ viewModel.dismissEndPrompt(prompt.source,prompt.kind) })
    }
}

@Composable
internal fun PlayerAction(icon: Int,label: String,count: Long?,selected: Boolean,key: String,width: Dp,onClick:()->Unit) {
    val shape = RoundedCornerShape(tvDp(13))
    val tint = if (selected) HongguoColors.Accent else Color.White
    // Android's CJK fallback paragraph can exceed the requested 22sp line height.
    // A fixed height constrained its 55px paragraph to 44px at the TV's density,
    // cutting the bottoms of digits and 万 even though the count stayed on one line.
    Button(onClick = onClick,modifier = Modifier.width(width).heightIn(min = tvDp(69)).tvFocus(key).semantics { contentDescription = label; this.selected = selected },shape = ButtonDefaults.shape(shape),
        scale = ButtonDefaults.scale(focusedScale = 1.08f),
        colors = ButtonDefaults.colors(containerColor = Color(0xFF0A0A0D).copy(.38f),contentColor = tint,focusedContentColor = tint,focusedContainerColor = Color.White.copy(.2f)),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(tvDp(3),Color.White),shape = shape)),contentPadding = PaddingValues(horizontal = tvDp(8),vertical = tvDp(6))) {
        Column(Modifier.fillMaxWidth(),horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(painterResource(icon),null,Modifier.padding(vertical = tvDp(2)).size(tvDp(24)))
            Text(count?.let(::compactCount) ?: "—",Modifier.fillMaxWidth().padding(top = tvDp(3)),fontSize = tvSp(19),lineHeight = tvSp(22),fontWeight = FontWeight.SemiBold,maxLines = 1,softWrap = false,textAlign = TextAlign.Center)
        }
    }
}

// Keep position ticks out of the button row and focus changes out of the video stage.
@Composable
private fun PlayerToolbar(
    viewModel: PlayerViewModel,
    toolbarList: LazyListState,
    controlFocus: State<String?>,
    onControlFocus: (String, Boolean) -> Unit,
    feed: FocusRequester,
    availableWidth: Dp,
    controlCount: Int,
    playing: Boolean,
    canSeek: Boolean,
    fullscreen: Boolean,
    preferences: PlaybackPreferences,
    quality: String?,
    drama: Drama?,
    totalLabel: String,
    showSeasons: Boolean,
    seasons: List<SeriesSeason>,
    onOpenDetail: (String, String) -> Unit,
    onOpenSeasons: (String, String) -> Unit,
    onSidebarFocus: () -> Unit,
) {
    val registry = LocalTvFocusRegistry.current
    val focusedControl by controlFocus
    val labels = mapOf(
        "pause" to tvText(if (playing) "ui.pause" else "common.play"),
        "episodes" to totalLabel.ifBlank { tvText("modal.selectEpisode") },
        "seasons" to tvText("ui.selectSeasonCount","count" to seasons.count { it.playable && !it.drama.upcoming }),
        "quality" to (quality?.let { (if (preferences.quality == null) tvText("diagnostic.auto")+" · " else "")+it } ?: tvText("ui.quality")),
        "speed" to "${preferences.speed}x",
        "diagnostics" to tvText("modal.diagnostics"),
        "danmaku" to tvText(if (preferences.danmaku.enabled) "ui.danmakuOpen" else "ui.danmakuClosed"),
        "send" to tvText("player.sendDanmaku"),
        "fullscreen" to tvText(if (fullscreen) "ui.exitFullscreen" else "ui.fullscreen"),
    )
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val focusedLabel = focusedControl?.substringAfter(':')?.let(labels::get)
    val labelWidth = focusedLabel?.let { textMeasurer.measure(it,TextStyle(fontSize = tvSp(16),lineHeight = tvSp(20),fontWeight = FontWeight.Normal),maxLines = 1).size.width } ?: 0
    val focusedExtra = if (focusedLabel == null) tvDp(0) else minOf(with(density) { labelWidth.toDp() },tvDp(220))+tvDp(3)
    // One lazy row retains sequential remote navigation; the utility controls stay at its
    // trailing edge exactly as the original flex group's margin-left:auto.
    val utilityGap = (availableWidth-tvDp(controlCount*44+(controlCount-1)*13)-focusedExtra).coerceAtLeast(tvDp(0))
    LazyRow(Modifier.fillMaxWidth().testTag("player-controls").onPreviewKeyEvent { event ->
        when (event.nativeKeyEvent.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (event.type == KeyEventType.KeyDown) {
                    if (canSeek) registry?.request("player-controls:timeline")
                    else if (focusedControl != "player-controls:fullscreen") feed.requestFocus()
                }
                true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> true
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                val atStart = focusedControl == "player-controls:pause"
                if (atStart && !fullscreen && event.type == KeyEventType.KeyDown) onSidebarFocus()
                atStart
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> focusedControl == "player-controls:fullscreen"
            else -> false
        }
    },state = toolbarList,horizontalArrangement = Arrangement.spacedBy(tvDp(13)),contentPadding = PaddingValues(vertical = tvDp(3))) {
        item(key = "pause") { PlayerControl(labels.getValue("pause"),if (playing) R.drawable.player_ic_pause else R.drawable.player_ic_play,"pause",{ viewModel.togglePause() },viewModel,onFocused = onControlFocus) }
        item(key = "episodes") { PlayerControl(labels.getValue("episodes"),R.drawable.player_ic_episodes,"episodes",{ drama?.let { onOpenDetail(it.seriesId,it.contentType) } },viewModel,onFocused = onControlFocus) }
        if (showSeasons) item(key = "seasons") { PlayerControl(labels.getValue("seasons"),R.drawable.player_ic_seasons,"seasons",{ drama?.let { onOpenSeasons(it.seriesId,it.contentType) } },viewModel,onFocused = onControlFocus) }
        item(key = "quality") { PlayerControl(labels.getValue("quality"),R.drawable.player_ic_quality,"quality",{ viewModel.showPanel(PlayerPanel.QUALITY) },viewModel,onFocused = onControlFocus) }
        item(key = "speed") { PlayerControl(labels.getValue("speed"),R.drawable.player_ic_speed,"speed",{ viewModel.showPanel(PlayerPanel.SPEED) },viewModel,onFocused = onControlFocus) }
        item(key = "diagnostics") { PlayerControl(labels.getValue("diagnostics"),R.drawable.player_ic_diagnostics,"diagnostics",{ viewModel.showPanel(PlayerPanel.DIAGNOSTICS) },viewModel,onFocused = onControlFocus) }
        item(key = "danmaku") { PlayerControl(labels.getValue("danmaku"),if (preferences.danmaku.enabled) R.drawable.player_ic_danmaku else R.drawable.player_ic_danmaku_off,"danmaku",{ viewModel.toggleDanmaku() },viewModel,Modifier.padding(start = utilityGap),onControlFocus) }
        item(key = "send") { PlayerControl(labels.getValue("send"),R.drawable.player_ic_send,"send",{ viewModel.showPanel(PlayerPanel.DANMAKU_COMPOSER) },viewModel,onFocused = onControlFocus) }
        item(key = "fullscreen") { PlayerControl(labels.getValue("fullscreen"),if (fullscreen) R.drawable.player_ic_fullscreen_exit else R.drawable.player_ic_fullscreen,"fullscreen",{ viewModel.setFullscreen(!fullscreen) },viewModel,onFocused = onControlFocus) }
    }
}

@Composable
private fun PlayerControl(label: String,icon: Int,id: String,onClick: ()->Unit,vm: PlayerViewModel,modifier: Modifier = Modifier,onFocused:(String,Boolean)->Unit) {
    var focused by remember(id) { mutableStateOf(false) }
    DisposableEffect(id) { onDispose { onFocused("player-controls:$id",false) } }
    val shape = RoundedCornerShape(tvDp(7))
    val width = if (focused) Modifier.widthIn(min = tvDp(44),max = tvDp(264)).width(IntrinsicSize.Max) else Modifier.width(tvDp(44))
    Button(onClick = onClick,modifier = modifier.then(width).height(tvDp(44)).tvFocus("player-controls:$id").onFocusChanged {
        focused = it.isFocused; onFocused("player-controls:$id",it.isFocused)
        if (it.isFocused) vm.toolbarFocus(true)
    }.semantics { contentDescription = label },shape = ButtonDefaults.shape(shape),scale = TvMotion.buttonScale(),
        colors = ButtonDefaults.colors(containerColor = Color(0xFF141419).copy(.68f),contentColor = Color(0xFFECECF2),focusedContainerColor = Color.White.copy(.2f),focusedContentColor = Color(0xFFECECF2)),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(tvDp(3),Color.White),shape = shape)),contentPadding = PaddingValues(horizontal = tvDp(10),vertical = tvDp(9))) {
        Box(Modifier.fillMaxSize(),contentAlignment = Alignment.Center) {
            Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(if (focused) tvDp(7) else tvDp(0),Alignment.CenterHorizontally)) {
                Icon(painterResource(icon),null,Modifier.size(tvDp(20)))
                if (focused) Text(label,Modifier.widthIn(max = tvDp(220)),fontSize = tvSp(16),lineHeight = tvSp(20),fontWeight = FontWeight.Normal,maxLines = 1,overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun PortraitBackdrop(vm: PlayerViewModel,state: PlayerUiState,active: Boolean,modifier: Modifier) {
    var bitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    val enabled = active && state.preferences.portraitBackground == PortraitBackground.BLUR && state.playback.firstFrameReady
    LaunchedEffect(enabled,state.playback.source) {
        bitmap = null
        if (enabled) while (true) { val next = vm.controller.captureBackdrop(); if (next != null) { bitmap = next }; delay(2_000) }
    }
    bitmap?.takeUnless { it.isRecycled }?.let { Image(it.asImageBitmap(),null,modifier.blur(18.dp),contentScale = ContentScale.Crop,alpha = .55f) }
}

@Composable
private fun LiveDanmaku(live: State<PlayerUiState>, active: Boolean, modifier: Modifier) {
    DanmakuLayer(live.value, active, modifier)
}

@Composable
private fun PlayerDialog(s: PlayerUiState,vm: PlayerViewModel,onSupport:()->Unit,onExport:(String)->Unit,stageWidth: Dp) {
    var deleteTarget by remember { mutableStateOf<DiscussionItem?>(null) }
    var supportOpen by remember { mutableStateOf(false) }
    PlayerPanelWindow(s,vm,stageWidth,{ deleteTarget = it },{ supportOpen = true; onSupport() },onExport)
    deleteTarget?.let { target -> Dialog(onDismissRequest = { deleteTarget = null }) {
        Column(Modifier.background(HongguoColors.Surface,RoundedCornerShape(tvDp(14))).padding(tvDp(24))) {
            Text(tvText("ui.deleteCommentTitle"),fontSize = tvSp(24)); Text(tvText("ui.deleteCommentCopy"),Modifier.padding(vertical = tvDp(16)))
            Row(horizontalArrangement = Arrangement.spacedBy(tvDp(10))) { TvButton(tvText("common.cancel"),{ deleteTarget = null }); TvButton(tvText("common.delete"),{ deleteTarget = null; vm.deleteDiscussion(target) }) }
        }
    } }
    s.phoneEditor?.let { editor -> PhoneEditorDialog(editor,vm) }
    if (supportOpen) SupportDialog { supportOpen = false }
}

@Composable
internal fun PlayerComposer(s: PlayerUiState,vm: PlayerViewModel,initialFocus: FocusRequester? = null) {
    var focused by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(top = tvDp(12))) {
        if (s.panel == PlayerPanel.COMMENTS) Spacer(Modifier.fillMaxWidth().height(tvDp(1)).background(Color(0xFF3D3E49)))
        if (s.panel == PlayerPanel.DANMAKU_COMPOSER) Text(listOfNotNull(s.episode?.index?.let { tvText("content.episodeNumber","episode" to it) },timeLabel(s.playback.positionMs)).joinToString(" · "),fontSize = tvSp(15),color = HongguoColors.Muted)
        s.replyingTo?.let { TvButton(tvText("ui.replyTo","name" to it.author)+" · "+tvText("discussion.cancelReply"),{ vm.replyTo(null) }) }
        BasicTextField(s.composer,vm::editComposer,Modifier.fillMaxWidth().padding(vertical = tvDp(12)).then(if (initialFocus != null) Modifier.focusRequester(initialFocus) else Modifier).onFocusChanged { focused = it.isFocused }.background(HongguoColors.Raised,RoundedCornerShape(tvDp(10))).border(if (focused) tvDp(3) else tvDp(1),if (focused) Color.White else Color(0xFF494A57),RoundedCornerShape(tvDp(10))).padding(tvDp(14)),enabled = !s.publicationBusy,minLines = if (s.panel == PlayerPanel.DANMAKU_COMPOSER) 3 else 2,maxLines = if (s.panel == PlayerPanel.DANMAKU_COMPOSER) 3 else 2,textStyle = TextStyle(color = HongguoColors.Text,fontSize = tvSp(18)),decorationBox = { field -> if (s.composer.isEmpty()) Text(tvText(if (s.panel == PlayerPanel.DANMAKU_COMPOSER) "player.danmakuPlaceholder" else "discussion.placeholder"),color = HongguoColors.Muted); field() })
        s.discussionFailure?.let { Text(it.message,color = HongguoColors.Accent) }
        Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.spacedBy(tvDp(12),Alignment.End)) { if (s.panel == PlayerPanel.DANMAKU_COMPOSER) TvButton(tvText("search.scanInput"),{ vm.startPhoneEditor() },enabled = !s.publicationBusy); TvButton(tvText("common.send"),{ vm.publish() },enabled = !s.publicationBusy && s.composer.isNotBlank()) }
    }
}

@Composable
private fun PhoneEditorDialog(editor: PhoneInputSession,vm: PlayerViewModel) {
    val focus = remember { FocusRequester() }
    Dialog(onDismissRequest = { vm.cancelPhoneEditor() }) {
        Column(Modifier.background(HongguoColors.Surface,RoundedCornerShape(tvDp(16))).padding(tvDp(24)),horizontalAlignment = Alignment.CenterHorizontally) {
            Text(tvText("search.scanInput"),fontSize = tvSp(24))
            Text(tvText(if (editor.purpose == PhoneInputPurpose.DANMAKU) "content.scanDanmakuCopy" else "discussion.scanCopy"),Modifier.padding(top = tvDp(12)),fontSize = tvSp(17))
            val bitmap = remember(editor.qr) { runCatching { require(editor.qr.length <= 256_000); val bytes = Base64.getDecoder().decode(editor.qr.substringAfter("base64,")); BitmapFactory.decodeByteArray(bytes,0,bytes.size) }.getOrNull() }
            bitmap?.let { Image(it.asImageBitmap(),tvText("search.scanInput"),Modifier.size(tvDp(280)).padding(tvDp(16))) }
            Text(tvText(when (editor.phase) {
                PhoneInputPhase.WAITING,PhoneInputPhase.RECEIVED -> if (editor.purpose == PhoneInputPurpose.DANMAKU) "content.scanDanmakuStatus" else "discussion.scanStatus"
                PhoneInputPhase.EXPIRED -> "account.qrExpired"
                PhoneInputPhase.CANCELED -> "common.requestCancelled"
                PhoneInputPhase.FAILED -> "common.operationFailed"
            }),fontSize = tvSp(16))
            Text(tvText("content.scanNetworkHint"),Modifier.padding(vertical = tvDp(12)),fontSize = tvSp(15),color = HongguoColors.Muted)
            editor.failure?.let { Text(it.message) }
            if (editor.phase in setOf(PhoneInputPhase.EXPIRED,PhoneInputPhase.FAILED)) TvButton(tvText("content.scanRefresh"),{ vm.startPhoneEditor() })
            TvButton(tvText("common.cancel"),{ vm.cancelPhoneEditor() },Modifier.focusRequester(focus))
        }
    }
    LaunchedEffect(editor.id) { focus.requestFocus() }
}

internal fun timeLabel(ms: Long): String { val seconds = ms.coerceAtLeast(0)/1_000; return if (seconds >= 3_600) "%d:%02d:%02d".format(seconds/3_600,seconds/60%60,seconds%60) else "%02d:%02d".format(seconds/60,seconds%60) }
private fun compactCount(value: Long): String = if (value >= 10_000) "%.1f万".format(value/10_000.0) else value.toString()
