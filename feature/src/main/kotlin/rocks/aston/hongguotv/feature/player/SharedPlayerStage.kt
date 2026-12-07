package rocks.aston.hongguotv.feature.player

import android.graphics.BitmapFactory
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import rocks.aston.hongguotv.core.designsystem.*
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.playback.MpvSurfaceHost
import java.util.Base64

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
    onOpenSeasons: (String,String)->Unit = onOpenDetail,
    onAdvanceRecommendation: (Long)->Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val feed = remember { FocusRequester() }
    val registry = LocalTvFocusRegistry.current
    val surfaceLabel = tvText("hero.recommendVideo")
    val timelineLabel = tvText("hero.playbackProgress")
    var lastControl by remember { mutableStateOf("player-controls:pause") }
    var focusedControl by remember { mutableStateOf<String?>(null) }
    val toolbarList = rememberLazyListState()
    val showSeasons = state.drama?.multiSeason == true || (state.drama?.seasonIndex ?: 0) > 0 || state.seasons.size > 1 || state.seasons.any { it.label.isNotBlank() || (it.drama.seasonIndex ?: 0) > 0 }
    val controlIds = buildList { add("pause"); add("episodes"); if (showSeasons) add("seasons"); addAll(listOf("quality","speed","diagnostics","danmaku","send","fullscreen")) }
    var stageFocused by remember { mutableStateOf(false) }
    LaunchedEffect(state.fullscreen) { onFullscreenChanged(state.fullscreen) }
    LaunchedEffect(active) { viewModel.setVisible(active) }
    val advanceRecommendation by rememberUpdatedState(onAdvanceRecommendation)
    LaunchedEffect(viewModel,active) {
        if (active) viewModel.effects.collect { effect -> when (effect) {
            is PlayerEffect.AdvanceRecommendation -> {
                val current = viewModel.state.value
                if (current.recommendation && current.selectionRevision == effect.selectionRevision && current.playback.source == effect.source) advanceRecommendation(effect.selectionRevision)
            }
        } }
    }
    LaunchedEffect(state.feedFocusRevision) { if (active && state.feedFocusRevision > 0) feed.requestFocus() }
    LaunchedEffect(state.toolbarFocusRevision) {
        if (active && state.toolbarFocusRevision > 0) {
            val index = controlIds.indexOf(lastControl.substringAfter(':')).takeIf { it >= 0 } ?: 0
            lastControl = "player-controls:${controlIds[index]}"
            toolbarList.scrollToItem(index)
            withFrameNanos { }
            registry?.request(lastControl)
        }
    }
    LaunchedEffect(active,state.recommendation,state.playback.firstFrameReady,state.presentationSource,state.selectionRevision) {
        if (active && state.recommendation && state.playback.firstFrameReady && state.presentationSource == state.playback.source && state.presentationWidth > 0 && state.presentationHeight > 0) {
            onDimensions(state.selectionRevision,state.presentationWidth,state.presentationHeight)
        }
    }
    BackHandler(enabled = active && (state.phoneEditor != null || state.panel != PlayerPanel.NONE || state.fullscreen || (stageFocused && state.controlsVisible))) { viewModel.back() }
    LaunchedEffect(active,state.failure) { if (active && state.failure != null) registry?.request("player-failure:retry") }
    BoxWithConstraints(modifier.background(Color.Black).onFocusChanged { stageFocused = it.hasFocus; viewModel.playbackFocus(it.hasFocus) }.focusGroup().onPreviewKeyEvent { event ->
        val code = event.nativeKeyEvent.keyCode
        val global = code in setOf(KeyEvent.KEYCODE_MENU,KeyEvent.KEYCODE_TV_CONTENTS_MENU,KeyEvent.KEYCODE_TV_MEDIA_CONTEXT_MENU,KeyEvent.KEYCODE_MEDIA_PLAY,KeyEvent.KEYCODE_MEDIA_PAUSE,KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,KeyEvent.KEYCODE_MEDIA_REWIND)
        if (!active || !global || state.panel != PlayerPanel.NONE) false
        else { if (event.type == KeyEventType.KeyDown) viewModel.handleKey(code,event.nativeKeyEvent.repeatCount); true }
    }) {
        PortraitBackdrop(viewModel,state,active,Modifier.fillMaxSize())
        AndroidView(factory = { MpvSurfaceHost(it,viewModel.controller) },modifier = Modifier.fillMaxSize(),onRelease = { it.release() })
        if (state.showCover && !state.playback.firstFrameReady) AsyncImage(state.drama?.cover,null,Modifier.fillMaxSize(),contentScale = ContentScale.Fit)
        if (active && state.controlsVisible) {
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color(0xFF0B0C10).copy(.74f),.5f to Color.Transparent,1f to Color.Transparent)))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent,.56f to Color.Transparent,1f to Color(0xFF0B0C10).copy(.95f))))
        }
        // Sole feed target. Buttons and editors consume their own keys; no held-confirm duplicates.
        Box(Modifier.fillMaxSize().semantics { contentDescription = surfaceLabel; role = Role.Button }.focusRequester(feed).focusProperties { canFocus = active }.onFocusChanged { if (it.isFocused) viewModel.toolbarFocus(false) }
            .onKeyEvent { event ->
                val native = event.nativeKeyEvent
                if (!active || state.panel != PlayerPanel.NONE) false
                else if (native.keyCode == KeyEvent.KEYCODE_DPAD_LEFT && state.recommendation && !state.fullscreen) {
                    if (event.type == KeyEventType.KeyDown && native.repeatCount == 0) onSidebarFocus(); true
                } else if (native.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && state.recommendation && !state.fullscreen) {
                    if (event.type == KeyEventType.KeyDown && native.repeatCount == 0) registry?.request("player-actions:like"); true
                } else if (native.keyCode in setOf(KeyEvent.KEYCODE_DPAD_UP,KeyEvent.KEYCODE_DPAD_DOWN) && state.recommendation && !state.fullscreen) {
                    if (event.type == KeyEventType.KeyDown && native.repeatCount == 0) onFeedStep(if (native.keyCode == KeyEvent.KEYCODE_DPAD_UP) -1 else 1); true
                } else if (event.type == KeyEventType.KeyDown) viewModel.handleKey(native.keyCode,native.repeatCount)
                else native.keyCode in setOf(KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_NUMPAD_ENTER,KeyEvent.KEYCODE_MENU,KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent.KEYCODE_DPAD_RIGHT,KeyEvent.KEYCODE_DPAD_UP,KeyEvent.KEYCODE_DPAD_DOWN)
            }.focusable())
        Text(state.clock,Modifier.align(Alignment.TopEnd).padding(top = tvDp(26),end = tvDp(34)),fontSize = tvSp(14),lineHeight = tvSp(20),fontWeight = FontWeight.Normal,color = Color.White.copy(.82f),style = TextStyle(shadow = Shadow(Color.Black.copy(.8f),Offset(0f,1f),4f)))
        if (active && state.controlsVisible) {
            val title = tvContent(state.drama?.title.orEmpty())
            val episodeLabel = state.episode?.let { tvText("content.episodeNumber","episode" to it.index) }.orEmpty()
            val totalLabel = state.drama?.episodeCount?.takeIf { it > 0 }?.let { tvText("content.episodeCount","count" to it) }.orEmpty()
            Column(Modifier.align(Alignment.TopStart).padding(start = tvDp(34),top = tvDp(84)).widthIn(max = minOf(tvDp(560),tvDp(LocalTvLayout.current.viewportWidth)/2)),verticalArrangement = Arrangement.spacedBy(tvDp(6))) {
                Text(title,fontSize = tvSp(17),lineHeight = tvSp(20),fontWeight = FontWeight.Bold,maxLines = 1,overflow = TextOverflow.Ellipsis,color = Color.White)
                if (!state.preparing) Text(episodeLabel,fontSize = tvSp(14),lineHeight = tvSp(17),color = Color(0xFFC9C9D2))
            }
            val copyLeft = maxWidth*.08f
            val copyWidth = maxWidth*.65f
            Column(Modifier.align(Alignment.BottomStart).padding(start = copyLeft,bottom = tvDp(208)).widthIn(max = copyWidth)) {
                (state.engagement?.rankBadge ?: state.drama?.rankBadge)?.takeIf { it.isNotBlank() }?.let { badge ->
                    Row(Modifier.padding(bottom = tvDp(9)).clip(RoundedCornerShape(tvDp(7))).background(Color.Black.copy(.24f)).border(tvDp(1),Color.White.copy(.18f),RoundedCornerShape(tvDp(7))).padding(horizontal = tvDp(9),vertical = tvDp(5)),verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(tvDp(6))) {
                        Icon(painterResource(R.drawable.player_ic_rank),null,Modifier.size(tvDp(16)),tint = Color.White.copy(.88f))
                        Text(tvContent(badge),fontSize = tvSp(15),lineHeight = tvSp(21),fontWeight = FontWeight.Medium,maxLines = 1,overflow = TextOverflow.Ellipsis,color = Color.White.copy(.88f))
                    }
                }
                Text(title,fontSize = tvSp(22),lineHeight = tvSp(26),fontWeight = FontWeight.Bold,color = Color.White)
            }
            Text(listOf(if (state.preparing) "" else episodeLabel,totalLabel).filter { it.isNotBlank() }.joinToString(" · "),Modifier.align(Alignment.BottomStart).padding(start = copyLeft,bottom = tvDp(178)).widthIn(max = copyWidth),fontSize = tvSp(15),lineHeight = tvSp(18),color = Color(0xFFC9C9D2))
            Text(tvContent(state.drama?.intro.orEmpty()),Modifier.align(Alignment.BottomStart).padding(start = copyLeft,bottom = tvDp(130)).widthIn(max = minOf(tvDp(650),copyWidth)),fontSize = tvSp(14),lineHeight = tvSp(21),color = HongguoColors.Muted,maxLines = 2,overflow = TextOverflow.Ellipsis)
            val compact = LocalTvLayout.current.viewportWidth <= 1400
            val actionTextMeasurer = rememberTextMeasurer()
            val actionDensity = LocalDensity.current
            val actionCountStyle = TextStyle(fontSize = tvSp(19),lineHeight = tvSp(22),fontWeight = FontWeight.SemiBold)
            val actionTextWidth = listOf(state.engagement?.likes,state.engagement?.favorites,state.engagement?.comments)
                .maxOf { actionTextMeasurer.measure(it?.let(::compactCount) ?: "—",actionCountStyle,maxLines = 1).size.width }
            // The original action column has a 66px minimum, then grows to its widest count.
            // Reserve both 8dp insets and a small glyph allowance so the unit never wraps away.
            val actionWidth = maxOf(tvDp(66),with(actionDensity) { actionTextWidth.toDp() }+tvDp(18))
            Column(Modifier.align(Alignment.CenterEnd).padding(end = tvDp(if (compact) 16 else 30)),verticalArrangement = Arrangement.spacedBy(tvDp(12))) {
                PlayerAction(R.drawable.player_ic_like,tvText("nav.likes"),state.engagement?.likes,state.liked,"player-actions:like",actionWidth) { viewModel.toggleLike() }
                PlayerAction(if (state.favorite) R.drawable.player_ic_favorite_filled else R.drawable.player_ic_favorite,tvText("nav.favorites"),state.engagement?.favorites,state.favorite,"player-actions:favorite",actionWidth) { viewModel.toggleFavorite() }
                PlayerAction(R.drawable.player_ic_comment,tvText("modal.reviews"),state.engagement?.comments,false,"player-actions:comments",actionWidth) { viewModel.showPanel(PlayerPanel.COMMENTS) }
            }
            val controlSide = tvDp(if (compact) 16 else 28)
            val playing = state.playback.phase in setOf(PlaybackPhase.PLAYING,PlaybackPhase.BUFFERING)
            val labels = mapOf(
                "pause" to tvText(if (playing) "ui.pause" else "common.play"),
                "episodes" to totalLabel.ifBlank { tvText("modal.selectEpisode") },
                "seasons" to tvText("ui.selectSeasonCount","count" to state.seasons.count { it.playable && !it.drama.upcoming }),
                "quality" to (state.quality?.let { (if (state.preferences.quality == null) tvText("diagnostic.auto")+" · " else "")+it } ?: tvText("ui.quality")),
                "speed" to "${state.preferences.speed}x",
                "diagnostics" to tvText("modal.diagnostics"),
                "danmaku" to tvText(if (state.preferences.danmaku.enabled) "ui.danmakuOpen" else "ui.danmakuClosed"),
                "send" to tvText("player.sendDanmaku"),
                "fullscreen" to tvText(if (state.fullscreen) "ui.exitFullscreen" else "ui.fullscreen"),
            )
            val textMeasurer = rememberTextMeasurer()
            val density = LocalDensity.current
            val focusedLabel = focusedControl?.substringAfter(':')?.let(labels::get)
            val labelWidth = focusedLabel?.let { textMeasurer.measure(it,TextStyle(fontSize = tvSp(16),lineHeight = tvSp(20),fontWeight = FontWeight.Normal),maxLines = 1).size.width } ?: 0
            val focusedExtra = if (focusedLabel == null) tvDp(0) else minOf(with(density) { labelWidth.toDp() },tvDp(220))+tvDp(3)
            // One lazy row retains sequential remote navigation; the utility controls stay at its
            // trailing edge exactly as the original flex group's margin-left:auto.
            val utilityGap = (maxWidth-controlSide*2-tvDp(controlIds.size*44+(controlIds.size-1)*13)-focusedExtra).coerceAtLeast(tvDp(0))
            val onControlFocus: (String,Boolean)->Unit = { key,focused ->
                if (focused) { lastControl = key; focusedControl = key }
                else if (focusedControl == key) focusedControl = null
            }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = controlSide,end = controlSide,bottom = tvDp(16)),verticalArrangement = Arrangement.spacedBy(tvDp(if (compact) 6 else 12))) {
                val duration = state.playback.durationMs
                Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(tvDp(13))) {
                    Text("${timeLabel(state.playback.positionMs)} / ${if (duration > 0) timeLabel(duration) else "--:--"}",fontSize = tvSp(15),color = Color(0xFFEEEEF3))
                    var timelineFocus by remember { mutableStateOf(false) }
                    val trackHeight = tvDp(4)
                    val knobRadius = tvDp(if (timelineFocus) 9 else 5)
                    val haloRadius = tvDp(13)
                    Canvas(Modifier.weight(1f).height(tvDp(44))
                        .semantics { contentDescription = timelineLabel; progressBarRangeInfo = ProgressBarRangeInfo(state.playback.positionMs.coerceIn(0,duration.coerceAtLeast(1)).toFloat(),0f..duration.coerceAtLeast(1).toFloat()); setProgress { vmPosition -> viewModel.seekTo(vmPosition.toLong()); true } }.focusProperties { canFocus = duration > 0 && state.playback.firstFrameReady }.tvFocus("player-controls:timeline").onFocusChanged { timelineFocus = it.isFocused; if (it.isFocused) viewModel.toolbarFocus(true) }
                        .onKeyEvent { event ->
                            val code = event.nativeKeyEvent.keyCode
                            if (code !in setOf(KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent.KEYCODE_DPAD_RIGHT,KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER)) false
                            else { if (event.type == KeyEventType.KeyDown) when (code) {
                                KeyEvent.KEYCODE_DPAD_LEFT -> viewModel.seek(-10_000)
                                KeyEvent.KEYCODE_DPAD_RIGHT -> viewModel.seek(10_000)
                                else -> if (event.nativeKeyEvent.repeatCount == 0) registry?.request(lastControl)
                            }; true }
                        }.focusable()) {
                        val bar = trackHeight.toPx()
                        val progress = if (duration > 0) (state.playback.positionMs.toFloat()/duration).coerceIn(0f,1f) else 0f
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
                LazyRow(Modifier.fillMaxWidth().testTag("player-controls"),state = toolbarList,horizontalArrangement = Arrangement.spacedBy(tvDp(13)),contentPadding = PaddingValues(vertical = tvDp(3))) {
                    item(key = "pause") { PlayerControl(labels.getValue("pause"),if (playing) R.drawable.player_ic_pause else R.drawable.player_ic_play,"pause",{ viewModel.togglePause() },viewModel,onFocused = onControlFocus) }
                    item(key = "episodes") { PlayerControl(labels.getValue("episodes"),R.drawable.player_ic_episodes,"episodes",{ state.drama?.let { onOpenDetail(it.seriesId,it.contentType) } },viewModel,onFocused = onControlFocus) }
                    if (showSeasons) item(key = "seasons") { PlayerControl(labels.getValue("seasons"),R.drawable.player_ic_seasons,"seasons",{ state.drama?.let { onOpenSeasons(it.seriesId,it.contentType) } },viewModel,onFocused = onControlFocus) }
                    item(key = "quality") { PlayerControl(labels.getValue("quality"),R.drawable.player_ic_quality,"quality",{ viewModel.showPanel(PlayerPanel.QUALITY) },viewModel,onFocused = onControlFocus) }
                    item(key = "speed") { PlayerControl(labels.getValue("speed"),R.drawable.player_ic_speed,"speed",{ viewModel.showPanel(PlayerPanel.SPEED) },viewModel,onFocused = onControlFocus) }
                    item(key = "diagnostics") { PlayerControl(labels.getValue("diagnostics"),R.drawable.player_ic_diagnostics,"diagnostics",{ viewModel.showPanel(PlayerPanel.DIAGNOSTICS) },viewModel,onFocused = onControlFocus) }
                    item(key = "danmaku") { PlayerControl(labels.getValue("danmaku"),if (state.preferences.danmaku.enabled) R.drawable.player_ic_danmaku else R.drawable.player_ic_danmaku_off,"danmaku",{ viewModel.toggleDanmaku() },viewModel,Modifier.padding(start = utilityGap),onControlFocus) }
                    item(key = "send") { PlayerControl(labels.getValue("send"),R.drawable.player_ic_send,"send",{ viewModel.showPanel(PlayerPanel.DANMAKU_COMPOSER) },viewModel,onFocused = onControlFocus) }
                    item(key = "fullscreen") { PlayerControl(labels.getValue("fullscreen"),if (state.fullscreen) R.drawable.player_ic_fullscreen_exit else R.drawable.player_ic_fullscreen,"fullscreen",{ viewModel.setFullscreen(!state.fullscreen) },viewModel,onFocused = onControlFocus) }
                }
            }
        }
        state.nextSeasonHint?.takeIf { it.playable && state.playback.durationMs-state.playback.positionMs in 1..10_000 }?.let { next ->
            Column(Modifier.align(Alignment.BottomEnd).padding(end = tvDp(28),bottom = tvDp(160)).background(HongguoColors.Surface,RoundedCornerShape(tvDp(12))).padding(tvDp(14))) {
                Text(tvText("player.nextSeasonSoon"),fontSize = tvSp(16)); Text(tvContent(next.drama.title),fontSize = tvSp(19),fontWeight = FontWeight.Bold)
            }
        }
        if (state.preparationLabelVisible || state.spinnerVisible) Column(Modifier.align(Alignment.Center).background(Color.Black.copy(.6f),RoundedCornerShape(tvDp(12))).padding(tvDp(20)),horizontalAlignment = Alignment.CenterHorizontally) {
            if (state.spinnerVisible) Text("◌",fontSize = tvSp(34))
            Text(tvText("player.waiting"),fontSize = tvSp(19))
        }
        state.failure?.takeIf { active }?.let { failure -> Column(Modifier.align(Alignment.Center).widthIn(max = tvDp(650)).background(HongguoColors.Surface,RoundedCornerShape(tvDp(15))).padding(tvDp(24))) {
            Text(tvText("player.unavailable"),fontSize = tvSp(24)); Text(failure.message,Modifier.padding(vertical = tvDp(14)),fontSize = tvSp(17))
            Row(horizontalArrangement = Arrangement.spacedBy(tvDp(10))) { TvButton(tvText("common.retry"),{ viewModel.retry() },focusKey = "player-failure:retry"); TvButton(tvText("modal.diagnostics"),{ viewModel.showPanel(PlayerPanel.DIAGNOSTICS) }) }
            if (failure.kind in setOf(FailureKind.RULE_RUNTIME,FailureKind.RULE_VALIDATION,FailureKind.SIGNATURE)) TvButton(tvText("repair.enableRetry"),{ viewModel.enableRepairAndRetry() },Modifier.padding(top = tvDp(12)))
        } }
        state.notice?.takeIf { active }?.let { notice -> TvButton(notice.message,{ viewModel.clearNotice() },Modifier.align(Alignment.TopCenter).padding(tvDp(12))) }
        DanmakuLayer(state,active,Modifier.fillMaxSize())
    }
    if (active && state.panel != PlayerPanel.NONE) PlayerDialog(state,viewModel,onOpenSupport,onExportDiagnostics)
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

@Composable
private fun PlayerControl(label: String,icon: Int,id: String,onClick: ()->Unit,vm: PlayerViewModel,modifier: Modifier = Modifier,onFocused:(String,Boolean)->Unit) {
    var focused by remember(id) { mutableStateOf(false) }
    DisposableEffect(id) { onDispose { onFocused("player-controls:$id",false) } }
    val shape = RoundedCornerShape(tvDp(7))
    val width = if (focused) Modifier.widthIn(min = tvDp(44),max = tvDp(264)) else Modifier.width(tvDp(44))
    Button(onClick = onClick,modifier = modifier.then(width).height(tvDp(44)).tvFocus("player-controls:$id").onFocusChanged {
        focused = it.isFocused; onFocused("player-controls:$id",it.isFocused)
        if (it.isFocused) vm.toolbarFocus(true)
    }.semantics { contentDescription = label },shape = ButtonDefaults.shape(shape),scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = Color(0xFF141419).copy(.68f),contentColor = Color(0xFFECECF2),focusedContainerColor = Color.White.copy(.2f),focusedContentColor = Color(0xFFECECF2)),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(tvDp(3),Color.White),shape = shape)),contentPadding = PaddingValues(horizontal = tvDp(10),vertical = tvDp(9))) {
        Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(if (focused) tvDp(7) else tvDp(0))) {
            Icon(painterResource(icon),null,Modifier.size(tvDp(20)))
            if (focused) Text(label,Modifier.widthIn(max = tvDp(220)),fontSize = tvSp(16),lineHeight = tvSp(20),fontWeight = FontWeight.Normal,maxLines = 1,overflow = TextOverflow.Ellipsis)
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
private fun PlayerDialog(s: PlayerUiState,vm: PlayerViewModel,onSupport:()->Unit,onExport:(String)->Unit) {
    val initialFocus = remember(s.panel) { FocusRequester() }
    var deleteTarget by remember { mutableStateOf<DiscussionItem?>(null) }
    var supportOpen by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = { vm.closePanel() },properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.widthIn(max = tvDp(if (s.panel == PlayerPanel.COMMENTS) 950 else 900)).fillMaxHeight(.9f).background(HongguoColors.Sidebar,RoundedCornerShape(tvDp(18))).padding(tvDp(24)).focusGroup()) {
            Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
                Text(tvText(when (s.panel) { PlayerPanel.QUALITY -> "ui.quality"; PlayerPanel.SPEED -> "ui.speed"; PlayerPanel.SEASONS -> "player.menuHintSeasonShort"; PlayerPanel.COMMENTS -> "modal.reviews"; PlayerPanel.DIAGNOSTICS -> "modal.diagnostics"; PlayerPanel.DANMAKU_COMPOSER -> "player.sendDanmaku"; else -> "common.play" }),Modifier.weight(1f),fontSize = tvSp(25),fontWeight = FontWeight.Bold)
                TvButton(tvText("common.close"),{ vm.closePanel() },Modifier.focusRequester(initialFocus))
            }
            Spacer(Modifier.height(tvDp(16)))
            when (s.panel) {
                PlayerPanel.QUALITY -> LazyColumn(verticalArrangement = Arrangement.spacedBy(tvDp(10))) {
                    item { TvButton(tvText("ui.auto"),{ vm.setQuality(null) },selected = s.preferences.quality == null) }
                    items(s.qualities,key = { it }) { quality -> TvButton(quality,{ vm.setQuality(quality) },selected = quality == s.quality) }
                }
                PlayerPanel.SPEED -> LazyColumn(verticalArrangement = Arrangement.spacedBy(tvDp(10))) { items(listOf(.5,.75,1.0,1.25,1.5,2.0)) { rate -> TvButton("$rate×",{ vm.setSpeed(rate) },selected = rate == s.preferences.speed) } }
                PlayerPanel.SEASONS -> LazyColumn(verticalArrangement = Arrangement.spacedBy(tvDp(12))) { items(s.seasons,key = { it.drama.seriesId }) { season -> TvButton(tvContent(season.label.ifBlank { season.drama.title }),{ vm.open(PlayIntent(season.drama.seriesId,season.drama.contentType,drama = season.drama)) },enabled = season.playable,selected = season.drama.seriesId == s.drama?.seriesId) } }
                PlayerPanel.COMMENTS -> {
                    LazyColumn(Modifier.weight(1f),verticalArrangement = Arrangement.spacedBy(tvDp(15))) {
                        items(s.comments,key = { it.id }) { comment ->
                            DiscussionRow(comment,{ vm.likeDiscussion(comment) },{ vm.replyTo(comment) },{ deleteTarget = comment })
                            if (comment.replies > 0 || s.replyLoaded.contains(comment.id)) TvButton("${tvText("ui.reply")} (${comment.replies})",{ vm.loadReplies(comment) })
                            s.replies[comment.id].orEmpty().forEach { reply -> Box(Modifier.padding(start = tvDp(35))) { DiscussionRow(reply,{ vm.likeDiscussion(reply) },{ vm.replyTo(comment) },{ deleteTarget = reply }) } }
                            if (s.replyCursors[comment.id] != null) TvButton(tvText("content.loadMore"),{ vm.loadReplies(comment,true) },Modifier.padding(start = tvDp(35)))
                        }
                        if (s.discussionLoading) item { Text(tvText("common.loading")) }
                        if (!s.discussionLoading && s.comments.isEmpty() && s.discussionFailure == null) item { Text(tvText("common.empty")) }
                        s.discussionFailure?.let { failure -> item { TvButton(failure.message,{ vm.loadComments(s.comments.isNotEmpty()) }) } }
                        if (s.discussionCursor != null) item { TvButton(tvText("content.loadMore"),{ vm.loadComments(true) },enabled = !s.discussionLoading) }
                    }
                    Composer(s,vm)
                }
                PlayerPanel.DANMAKU_COMPOSER -> Composer(s,vm)
                PlayerPanel.DIAGNOSTICS -> {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        Text(vm.diagnosticReport(),fontSize = tvSp(17),color = HongguoColors.Muted)
                        Spacer(Modifier.height(tvDp(18)))
                        Row(horizontalArrangement = Arrangement.spacedBy(tvDp(12))) {
                            TvButton(tvText("common.refresh"),{ vm.controller.requestDiagnostics() })
                            TvButton(tvText("ui.diagnosticContent"),{ onExport(vm.diagnosticReport()) })
                            TvButton(tvText("support.author"),{ supportOpen = true; onSupport() })
                        }
                    }
                }
                PlayerPanel.END_RECOMMENDATIONS -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(tvDp(12))) {
                        TvButton(tvText(if (s.drama?.followed == true) "ui.followed" else "nav.follow"),{ vm.followAtEnd() },selected = s.drama?.followed == true)
                        s.nextSeasonHint?.takeIf { it.drama.upcoming && it.drama.reservationId != null }?.let { next -> TvButton(tvText(if (next.drama.reserved) "content.reservationAction" else "content.reserve")+" · "+tvContent(next.drama.title),{ vm.reserveNextSeason() },selected = next.drama.reserved) }
                    }
                    TvPosterGrid(s.endRecommendations,{ vm.open(PlayIntent(it.seriesId,it.contentType,drama = it)) },Modifier.weight(1f),focusZone = "player-end")
                }
                else -> Unit
            }
        }
    }
    LaunchedEffect(s.panel) { initialFocus.requestFocus() }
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
private fun DiscussionRow(item: DiscussionItem,onLike:()->Unit,onReply:()->Unit,onDelete:()->Unit) {
    Column(Modifier.fillMaxWidth().background(HongguoColors.Raised,RoundedCornerShape(tvDp(10))).padding(tvDp(12))) {
        Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(tvDp(10))) { AsyncImage(item.avatar,null,Modifier.size(tvDp(32)).clip(RoundedCornerShape(50))); Text(tvContent(item.author),fontSize = tvSp(17),fontWeight = FontWeight.Bold) }
        EmojiText(item.text,Modifier.padding(vertical = tvDp(10)))
        Row(horizontalArrangement = Arrangement.spacedBy(tvDp(10))) { TvButton("♥ ${item.likes}",onLike,selected = item.liked); TvButton(tvText("ui.reply"),onReply); if (item.own) TvButton(tvText("common.delete"),onDelete) }
    }
}

@Composable
private fun Composer(s: PlayerUiState,vm: PlayerViewModel) {
    Column(Modifier.fillMaxWidth().padding(top = tvDp(16))) {
        s.replyingTo?.let { TvButton(tvText("ui.replyTo","name" to it.author)+" · "+tvText("discussion.cancelReply"),{ vm.replyTo(null) }) }
        BasicTextField(s.composer,vm::editComposer,Modifier.fillMaxWidth().padding(vertical = tvDp(12)).background(HongguoColors.Raised,RoundedCornerShape(tvDp(10))).padding(tvDp(14)),enabled = !s.publicationBusy,textStyle = TextStyle(color = HongguoColors.Text,fontSize = tvSp(18)),decorationBox = { field -> if (s.composer.isEmpty()) Text(tvText(if (s.panel == PlayerPanel.DANMAKU_COMPOSER) "player.danmakuPlaceholder" else "discussion.placeholder"),color = HongguoColors.Muted); field() })
        s.discussionFailure?.let { Text(it.message,color = HongguoColors.Accent) }
        Row(horizontalArrangement = Arrangement.spacedBy(tvDp(12))) { TvButton(tvText("search.scanInput"),{ vm.startPhoneEditor() },enabled = !s.publicationBusy); TvButton(tvText("common.send"),{ vm.publish() },enabled = !s.publicationBusy && s.composer.isNotBlank()) }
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

@Composable
private fun SupportDialog(onClose:()->Unit) {
    var enlarged by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    Dialog(onDismissRequest = { if (enlarged != null) enlarged = null else onClose() },properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.widthIn(max = tvDp(900)).background(HongguoColors.Surface,RoundedCornerShape(tvDp(18))).padding(tvDp(26)),horizontalAlignment = Alignment.CenterHorizontally) {
            Text(tvText("support.diagnosticTitle"),fontSize = tvSp(28),fontWeight = FontWeight.Bold)
            Text(tvText("support.diagnosticDescription"),Modifier.padding(vertical = tvDp(15)),fontSize = tvSp(17),color = HongguoColors.Muted)
            enlarged?.let { kind -> AsyncImage("file:///android_asset/player/support/support-$kind.png",tvText(if (kind == "wechat") "support.wechatQrImage" else "support.alipayQrImage"),Modifier.size(tvDp(440)),contentScale = ContentScale.Fit) }
                ?: Row(horizontalArrangement = Arrangement.spacedBy(tvDp(25))) {
                    listOf("wechat","alipay").forEach { kind ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            AsyncImage("file:///android_asset/player/support/support-$kind.png",tvText(if (kind == "wechat") "support.wechatQrImage" else "support.alipayQrImage"),Modifier.size(tvDp(250)),contentScale = ContentScale.Fit)
                            TvButton(tvText(if (kind == "wechat") "support.wechat" else "support.alipay")+" · "+tvText("support.enlarge"),{ enlarged = kind })
                        }
                    }
                }
            TvButton(tvText("common.close"),{ if (enlarged != null) enlarged = null else onClose() },Modifier.padding(top = tvDp(15)).focusRequester(focus))
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

internal fun timeLabel(ms: Long): String { val seconds = ms.coerceAtLeast(0)/1_000; return if (seconds >= 3_600) "%d:%02d:%02d".format(seconds/3_600,seconds/60%60,seconds%60) else "%02d:%02d".format(seconds/60,seconds%60) }
private fun compactCount(value: Long): String = if (value >= 10_000) "%.1f万".format(value/10_000.0) else value.toString()
