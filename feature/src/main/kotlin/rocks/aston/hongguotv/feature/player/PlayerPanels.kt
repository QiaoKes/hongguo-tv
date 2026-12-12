package rocks.aston.hongguotv.feature.player

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import rocks.aston.hongguotv.core.designsystem.TvDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import rocks.aston.hongguotv.core.designsystem.*
import rocks.aston.hongguotv.core.model.*

/** Same clamp(380px,30vw,480px) as the TV baseline, shared with the home top bar. */
@Composable
fun playerDiscussionPanelWidth(): Dp {
    val layout = LocalTvLayout.current
    return layout.dp((layout.viewportWidth*.30f).coerceIn(380f,480f))
}

@Composable
internal fun PlayerPanelWindow(s: PlayerUiState,vm: PlayerViewModel,stageWidth: Dp,onDelete:(DiscussionItem)->Unit,onSupport:()->Unit,onExport:(String)->Unit,modifier: Modifier = Modifier) {
    val focus = remember(s.panel) { FocusRequester() }
    Dialog(onDismissRequest = vm::closePanel,properties = DialogProperties(usePlatformDefaultWidth = false,decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        DisposableEffect(window,s.panel) { window?.setDimAmount(if (s.panel == PlayerPanel.DIAGNOSTICS) .72f else 0f); onDispose {} }
        BoxWithConstraints(modifier.fillMaxSize().onPreviewKeyEvent { event ->
            if (s.panel == PlayerPanel.END_RECOMMENDATIONS && event.type == KeyEventType.KeyDown) vm.cancelEndRecommendationCountdown(s.playback.source)
            false
        }.pointerInput(s.panel,s.playback.source) {
            val source = s.playback.source
            if (s.panel == PlayerPanel.END_RECOMMENDATIONS && source != null) awaitPointerEventScope { while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type in setOf(PointerEventType.Press,PointerEventType.Move,PointerEventType.Scroll,PointerEventType.Enter)) vm.cancelEndRecommendationCountdown(source)
            } }
        }) {
            when (s.panel) {
                PlayerPanel.COMMENTS -> Column(Modifier.align(Alignment.CenterEnd).width(playerDiscussionPanelWidth()).fillMaxHeight().testTag("player-discussion").background(Color(0xFF16171E).copy(.98f)).border(tvDp(1),Color(0xFF454652)).padding(tvDp(20)).focusGroup()) {
                    PanelHeading(if (s.episode != null) tvText("content.commentCount","episode" to s.episode.index,"count" to (s.commentsTotal ?: 0)).let { if (s.commentsTotal == null) it.replace(Regex(" · 0$"),"") else it } else tvText("modal.reviews"),24,focus,vm::closePanel,closeWord = true)
                    PlayerDiscussionList(s,vm,onDelete,Modifier.weight(1f))
                    PlayerComposer(s,vm)
                }
                PlayerPanel.QUALITY,PlayerPanel.SPEED,PlayerPanel.DANMAKU_COMPOSER -> {
                    val panel = s.panel
                    Column(Modifier.align(Alignment.BottomEnd).padding(end = tvDp(28),bottom = tvDp(132)).width(tvDp(if (panel == PlayerPanel.DANMAKU_COMPOSER) 440 else 320)).testTag("player-options").heightIn(max = (maxHeight-tvDp(152)).coerceAtLeast(tvDp(100))).background(Color(0xFF22232C),RoundedCornerShape(tvDp(14))).border(tvDp(1),Color(0xFF454652),RoundedCornerShape(tvDp(14))).padding(tvDp(18)).focusGroup()) {
                        PanelHeading(tvText(when (panel) { PlayerPanel.QUALITY -> "ui.quality"; PlayerPanel.SPEED -> "ui.playbackSpeed"; else -> "player.sendDanmaku" }),20,null,vm::closePanel)
                        Spacer(Modifier.height(tvDp(12)))
                        when (panel) {
                            PlayerPanel.QUALITY -> {
                                val options = listOf<String?>(null)+s.qualities
                                Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(tvDp(12))) {
                                    options.chunked(2).forEach { pair -> Row(horizontalArrangement = Arrangement.spacedBy(tvDp(12))) { pair.forEach { quality ->
                                        val selected = if (quality == null) s.preferences.quality == null else s.preferences.quality == quality
                                        PlayerOption(quality ?: tvText("ui.auto"),{ vm.setQuality(quality) },Modifier.weight(1f).then(if (selected || quality == null && s.preferences.quality !in s.qualities) Modifier.focusRequester(focus) else Modifier),selected)
                                    }; if (pair.size == 1) Spacer(Modifier.weight(1f)) } }
                                }
                            }
                            PlayerPanel.SPEED -> Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(tvDp(12))) {
                                listOf(.5,.75,1.0,1.25,1.5,2.0).chunked(2).forEach { pair -> Row(horizontalArrangement = Arrangement.spacedBy(tvDp(12))) { pair.forEach { speed ->
                                    val selected = speed == s.preferences.speed
                                    PlayerOption("${speed}×",{ vm.setSpeed(speed) },Modifier.weight(1f).then(if (selected || speed == 1.0 && s.preferences.speed !in listOf(.5,.75,1.0,1.25,1.5,2.0)) Modifier.focusRequester(focus) else Modifier),selected)
                                } } }
                            }
                            else -> Column(Modifier.verticalScroll(rememberScrollState())) { PlayerComposer(s,vm,focus) }
                        }
                    }
                }
                PlayerPanel.END_RECOMMENDATIONS -> {
                    val compact = LocalConfiguration.current.screenHeightDp <= 650
                    val source = s.playback.source
                    val firstPoster = s.endRecommendations.firstOrNull()?.seriesId
                    var posterSettled by remember(source,firstPoster) { mutableStateOf(false) }
                    var entranceReady by remember(source,firstPoster) { mutableStateOf(false) }
                    var firstFocusedOnce by remember(source,firstPoster) { mutableStateOf(false) }
                    LaunchedEffect(source,firstPoster) { delay(220); entranceReady = true }
                    LaunchedEffect(source,firstPoster) { delay(2_500); posterSettled = true }
                    LaunchedEffect(source,firstPoster,posterSettled,entranceReady) {
                        if (source != null && firstPoster != null && posterSettled && entranceReady) { withFrameNanos {}; withFrameNanos {}; vm.endRecommendationsReady(source) }
                    }
                    val view = LocalView.current
                    DisposableEffect(view,source) {
                        var focusedBefore = view.hasWindowFocus()
                        val listener = android.view.ViewTreeObserver.OnWindowFocusChangeListener { focused ->
                            if (focused) focusedBefore = true else if (focusedBefore && source != null) vm.cancelEndRecommendationCountdown(source)
                        }
                        view.viewTreeObserver.addOnWindowFocusChangeListener(listener)
                        onDispose { if (view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnWindowFocusChangeListener(listener) }
                    }
                    Column(Modifier.align(Alignment.BottomEnd).width(stageWidth).background(Brush.verticalGradient(0f to Color.Transparent,.3f to Color(0xFF101117).copy(.97f),1f to Color(0xFF101117))).padding(start = tvDp(if (compact) 22 else 28),end = tvDp(if (compact) 22 else 28),top = tvDp(if (compact) 28 else 34),bottom = tvDp(if (compact) 12 else 22))) {
                        PanelHeading(tvText("modal.recommendations"),if (compact) 19 else 22,if (s.endRecommendations.isEmpty()) focus else null,vm::closePanel,closeWord = true)
                        Spacer(Modifier.height(tvDp(if (compact) 10 else 14)))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(tvDp(if (compact) 14 else 18)),contentPadding = PaddingValues(tvDp(3))) {
                            itemsIndexed(s.endRecommendations,key = { _,drama -> drama.seriesId }) { index,drama ->
                                var focused by remember { mutableStateOf(false) }
                                Column(Modifier.width(tvDp(if (compact) 112 else 144)).border(if (focused) tvDp(3) else tvDp(0),if (focused) Color.White else Color.Transparent,RoundedCornerShape(tvDp(8))).then(if (index == 0) Modifier.focusRequester(focus) else Modifier).tvFocus("player-end:${drama.seriesId}").onFocusChanged {
                                    focused = it.isFocused
                                    if (index == 0 && source != null) {
                                        if (it.isFocused) { firstFocusedOnce = true; vm.endRecommendationFocusChanged(source,true) }
                                        else if (firstFocusedOnce) vm.endRecommendationFocusChanged(source,false)
                                    }
                                }.clickable { vm.chooseEndRecommendation(drama) }.padding(tvDp(3))) {
                                    Box(Modifier.fillMaxWidth().height(tvDp(if (compact) 157 else 202))) {
                                        AsyncImage(drama.cover,null,Modifier.fillMaxSize().clip(RoundedCornerShape(tvDp(10))),contentScale = ContentScale.Crop,onSuccess = { if (index == 0) posterSettled = true },onError = { if (index == 0) posterSettled = true })
                                        if (index == 0) s.endRecommendationCountdownSeconds?.let { seconds ->
                                            val countdownLabel = tvText("ui.autoplayIn","seconds" to seconds)
                                            Text(seconds.toString(),Modifier.semantics { contentDescription = countdownLabel }.align(Alignment.TopEnd).padding(tvDp(8)).background(Color(0xFFB42447),RoundedCornerShape(tvDp(10))).border(tvDp(1),Color.White.copy(.35f),RoundedCornerShape(tvDp(10))).padding(horizontal = tvDp(8),vertical = tvDp(6)),fontSize = tvSp(22),fontWeight = FontWeight.Bold) }
                                    }
                                    Text(tvContent(drama.title),Modifier.padding(top = tvDp(9)),fontSize = tvSp(if (compact) 15 else 17),maxLines = 1,overflow = TextOverflow.Ellipsis)
                                    Text(if (drama.episodeCount > 0) tvText("content.episodeCount","count" to drama.episodeCount) else tvText("app.name"),Modifier.padding(top = tvDp(4)),fontSize = tvSp(13),color = HongguoColors.Muted)
                                }
                            }
                        }
                    }
                }
                PlayerPanel.DIAGNOSTICS -> Column(Modifier.align(Alignment.Center).padding(tvDp(20)).widthIn(max = tvDp(900)).fillMaxWidth().heightIn(max = maxHeight-tvDp(40)).background(Color(0xFF20212B),RoundedCornerShape(tvDp(14))).padding(horizontal = tvDp(24),vertical = tvDp(20))) {
                    Text(tvText("modal.diagnostics"),fontSize = tvSp(20),fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(tvDp(12)))
                    Row(Modifier.fillMaxWidth().background(Color(0xFF352630),RoundedCornerShape(tvDp(10))).border(tvDp(1),Color(0xFF754151),RoundedCornerShape(tvDp(10))).padding(tvDp(14)),verticalAlignment = Alignment.CenterVertically) {
                        Text(tvText("support.diagnosticTitle"),Modifier.weight(1f),fontSize = tvSp(18))
                        PlayerOption(tvText("support.author"),onSupport)
                    }
                    PlayerDiagnosticDetails(s,Modifier.weight(1f,false).padding(top = tvDp(12)).focusRequester(focus))
                    Row(Modifier.fillMaxWidth().padding(top = tvDp(12)),horizontalArrangement = Arrangement.spacedBy(tvDp(12),Alignment.End)) {
                        PlayerOption(tvText("common.refresh"),{ vm.controller.requestDiagnostics() })
                        PlayerOption(tvText("common.close"),vm::closePanel)
                    }
                }
                PlayerPanel.SEASONS -> Column(Modifier.align(Alignment.Center).widthIn(max = tvDp(900)).fillMaxHeight(.9f).background(HongguoColors.Sidebar,RoundedCornerShape(tvDp(18))).padding(tvDp(24))) {
                    PanelHeading(tvText("player.menuHintSeasonShort"),24,focus,vm::closePanel)
                    LazyColumn { items(s.seasons,key = { it.drama.seriesId }) { season -> TvButton(tvContent(season.label.ifBlank { season.drama.title }),{ vm.open(PlayIntent(season.drama.seriesId,season.drama.contentType,drama = season.drama)) },enabled = season.playable,selected = season.drama.seriesId == s.drama?.seriesId) } }
                }
                else -> Unit
            }
        }
        PlayerDialogInitialFocus(focus,s.panel)
    }
}

/** A Dialog owns a separate focus root; wait for its window and first layout before entering it. */
@Composable
internal fun PlayerDialogInitialFocus(focus: FocusRequester,key: Any?) {
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    var requested by remember(focus,key) { mutableStateOf(false) }
    LaunchedEffect(focus,key,windowFocused) {
        if (windowFocused && !requested) {
            withFrameNanos {}
            focus.requestFocus()
            requested = true
        }
    }
}

@Composable
private fun PanelHeading(title: String,size: Int,focus: FocusRequester?,close:()->Unit,closeWord: Boolean = false) {
    val closeLabel = tvText("common.close")
    Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(tvDp(12))) {
        Text(title,Modifier.weight(1f),fontSize = tvSp(size),fontWeight = FontWeight.Bold)
        PlayerOption(if (closeWord) closeLabel else "×",close,(if (closeWord) Modifier else Modifier.width(tvDp(44))).then(if (focus != null) Modifier.focusRequester(focus) else Modifier).semantics { contentDescription = closeLabel })
    }
}

@Composable
private fun PlayerOption(label: String,onClick:()->Unit,modifier: Modifier = Modifier,selected: Boolean = false) {
    val shape = RoundedCornerShape(tvDp(8))
    Button(onClick,modifier.heightIn(min = tvDp(44)).width(IntrinsicSize.Max).height(IntrinsicSize.Min),shape = ButtonDefaults.shape(shape),scale = ButtonDefaults.scale(focusedScale = 1f),colors = ButtonDefaults.colors(containerColor = if (selected) HongguoColors.Accent else Color(0xFF343540),contentColor = Color.White,focusedContainerColor = if (selected) HongguoColors.Accent else Color(0xFF454652),focusedContentColor = Color.White),border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(tvDp(3),Color.White),shape = shape)),contentPadding = PaddingValues(horizontal = tvDp(12),vertical = tvDp(8))) {
        Box(Modifier.fillMaxSize(),contentAlignment = Alignment.Center) { Text(label,fontSize = tvSp(16),maxLines = 1,overflow = TextOverflow.Ellipsis,textAlign = TextAlign.Center) }
    }
}

@Composable
private fun PlayerDiagnosticDetails(s: PlayerUiState,modifier: Modifier) {
    val d = s.playback.diagnostics
    val phase = when (s.playback.phase) { PlaybackPhase.PLAYING -> tvText("diagnostic.playing"); PlaybackPhase.PAUSED -> tvText("diagnostic.paused"); PlaybackPhase.ENDED -> tvText("diagnostic.ended"); PlaybackPhase.FAILED -> tvText("common.operationFailed"); else -> tvText("common.loading") }
    val rows = listOf(
        tvText("diagnostic.currentVideo") to listOfNotNull(s.drama?.title,s.episode?.index?.let { tvText("content.episodeNumber","episode" to it) }).joinToString(" · "),
        tvText("diagnostic.playbackState") to phase,
        tvText("diagnostic.playbackClock") to "${timeLabel(s.playback.positionMs)} / ${timeLabel(s.playback.durationMs)}",
        tvText("diagnostic.videoPicture") to tvText(if (s.playback.firstFrameReady) "diagnostic.firstFrame" else "diagnostic.noFirstFrame"),
        tvText("diagnostic.mpvDecode") to "${d.requestedDecode} · ${d.actualDecode} · ${d.decoderName ?: "—"}",
        tvText("diagnostic.mpvOutput") to "${d.outputPath} · ${d.videoOutput ?: "—"}",
        tvText("diagnostic.droppedFrames") to (d.safeEvents.firstOrNull { it.startsWith("decoder_frame_drop_count=") }?.substringAfter('=') ?: "—"),
        tvText("diagnostic.readMode") to (d.media?.readingMode?.name ?: "—")
    )
    val guidance = playerDiagnosticGuidance(s)
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var focused by remember { mutableStateOf(false) }
    val scrollStep = with(androidx.compose.ui.platform.LocalDensity.current) { tvDp(220).toPx() }
    Column(modifier.border(if (focused) tvDp(2) else tvDp(0),if (focused) Color.White else Color.Transparent,RoundedCornerShape(tvDp(8))).padding(horizontal = tvDp(10),vertical = tvDp(8)).verticalScroll(scroll).onFocusChanged { focused = it.isFocused }.onKeyEvent { event ->
        val direction = when (event.key) { Key.DirectionDown -> 1; Key.DirectionUp -> -1; else -> 0 }
        val canScroll = direction > 0 && scroll.value < scroll.maxValue || direction < 0 && scroll.value > 0
        if (direction != 0 && canScroll) { if (event.type == KeyEventType.KeyDown) scope.launch { scroll.animateScrollBy(direction*scrollStep, TvMotion.scroll) }; true } else false
    }.focusable()) {
        val assessmentColor = when (guidance.state) { "attention" -> Color(0xFF372F29); "ok" -> Color(0xFF263832); "pending" -> Color(0xFF2A3343); else -> Color(0xFF303340) }
        Column(Modifier.fillMaxWidth().background(assessmentColor,RoundedCornerShape(tvDp(8))).padding(tvDp(14))) {
            Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
                Text(tvText("diagnostic.guide.judgment"),Modifier.weight(1f),fontSize = tvSp(14),color = HongguoColors.Muted)
                Text(tvText("diagnostic.guide.${guidance.state}"),fontSize = tvSp(12),color = HongguoColors.Muted)
            }
            Text(tvText(guidance.titleKey),Modifier.padding(top = tvDp(7)),fontSize = tvSp(20),fontWeight = FontWeight.SemiBold)
        }
        val suggestions: @Composable ()->Unit = {
            DiagnosticGuideCard("diagnostic.guide.suggestions",Modifier.fillMaxWidth()) {
                guidance.suggestionKeys.forEachIndexed { index,key -> Text("${index+1}. ${tvText(key)}",Modifier.padding(top = tvDp(8)),fontSize = tvSp(15),lineHeight = tvSp(23)) }
            }
        }
        val evidence: @Composable ()->Unit = {
            DiagnosticGuideCard("diagnostic.guide.evidence",Modifier.fillMaxWidth()) {
                guidance.evidence.forEach { item ->
                    val parameters = item.parameters+item.localizedParameters.mapValues { tvText(it.value) }
                    val text = item.prefix+if (item.key.isEmpty()) "" else tvText(item.key,*parameters.toList().toTypedArray())
                    Text(text,Modifier.padding(top = tvDp(8)),fontSize = tvSp(14),lineHeight = tvSp(21),color = HongguoColors.Muted)
                }
            }
        }
        if (LocalTvLayout.current.viewportWidth <= 650) Column(Modifier.padding(top = tvDp(10)),verticalArrangement = Arrangement.spacedBy(tvDp(10))) { suggestions(); evidence() }
        else Row(Modifier.padding(top = tvDp(10)),horizontalArrangement = Arrangement.spacedBy(tvDp(10))) { Box(Modifier.weight(1.4f)) { suggestions() }; Box(Modifier.weight(1f)) { evidence() } }
        Text(tvText("diagnostic.guide.details"),Modifier.padding(top = tvDp(18),bottom = tvDp(8)),fontSize = tvSp(14),color = HongguoColors.Muted)
        rows.chunked(if (LocalTvLayout.current.viewportWidth <= 650) 1 else 2).forEach { pair ->
            Row(Modifier.fillMaxWidth()) { pair.forEach { (label,value) -> Row(Modifier.weight(1f).padding(horizontal = tvDp(10),vertical = tvDp(7))) {
                Text(label,Modifier.width(tvDp(88)),fontSize = tvSp(15),color = HongguoColors.Muted)
                Text(value,Modifier.weight(1f),fontSize = tvSp(15))
            } }; if (pair.size == 1 && LocalTvLayout.current.viewportWidth > 650) Spacer(Modifier.weight(1f)) }
            Spacer(Modifier.fillMaxWidth().height(tvDp(1)).background(Color(0xFF353642)))
        }
        val events = (d.safeEvents+d.media?.safeEvents.orEmpty()).take(128).filterNot { it.contains("://") || Regex("[0-9]{12,}").containsMatchIn(it) }
        if (events.isNotEmpty()) Text(events.joinToString("\n") { it.take(240) },Modifier.padding(top = tvDp(12)),fontSize = tvSp(14),color = HongguoColors.Muted)
    }
}

@Composable
private fun DiagnosticGuideCard(titleKey: String,modifier: Modifier,content: @Composable ColumnScope.()->Unit) {
    Column(modifier.background(Color(0xFF292B36),RoundedCornerShape(tvDp(8))).border(tvDp(1),Color(0xFF3B3E4C),RoundedCornerShape(tvDp(8))).padding(horizontal = tvDp(14),vertical = tvDp(12))) {
        Text(tvText(titleKey),fontSize = tvSp(14),fontWeight = FontWeight.SemiBold,color = Color(0xFFD9DBE6))
        content()
    }
}
