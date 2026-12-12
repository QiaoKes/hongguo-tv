package rocks.aston.hongguotv.feature.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import rocks.aston.hongguotv.core.designsystem.HongguoColors
import rocks.aston.hongguotv.core.designsystem.LocalTvFocusRegistry
import rocks.aston.hongguotv.core.designsystem.LocalTvLayout
import rocks.aston.hongguotv.core.designsystem.TvFocusZone
import rocks.aston.hongguotv.core.designsystem.rememberTvFocusRegistry
import rocks.aston.hongguotv.core.designsystem.tvDp
import rocks.aston.hongguotv.core.designsystem.tvFocus
import rocks.aston.hongguotv.core.designsystem.tvSp
import rocks.aston.hongguotv.core.designsystem.tvText
import rocks.aston.hongguotv.core.model.RecommendationChannel

/** A video feed. The application supplies the existing singleton playback stage. */
@Composable
fun HomeRoute(
    viewModel: HomeViewModel,
    playerStage: @Composable (HomeUiState) -> Unit,
    onSelection: (HomePlaybackSelection) -> Unit,
    onSidebarFocus: () -> Unit,
    onLogin: () -> Unit,
    onFeedFocus: () -> Unit,
    modifier: Modifier = Modifier,
    showChrome: Boolean = true,
    stageIsExternal: Boolean = false,
    showCounter: Boolean = true,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val registry = LocalTvFocusRegistry.current ?: rememberTvFocusRegistry()
    LaunchedEffect(state.selection?.revision) { state.selection?.let(onSelection) }
    LaunchedEffect(viewModel) {
        if (showChrome) registry.request("home-channel:${state.channel.name}") else onFeedFocus()
    }
    LaunchedEffect(state.noticeKey) {
        if (state.noticeKey != null) { delay(2800); viewModel.clearNotice() }
    }
    CompositionLocalProvider(LocalTvFocusRegistry provides registry) {
        Box(modifier.fillMaxSize().background(if (stageIsExternal) Color.Transparent else HongguoColors.Background)) {
            playerStage(state)
            when {
                state.loading -> HomeStatus(tvText("ui.readingRecommendations"))
                state.loginRequired -> HomeStatus(tvText("ui.followLoginShort"), tvText("ui.loginInAccount"))
                state.failure != null -> HomeStatus(tvText("ui.recommendationFailed"), state.failure?.message)
                state.loaded && state.items.isEmpty() -> HomeStatus(tvText("ui.noRecommendations"))
            }
            if (showChrome) HomeChannelBar(
                state = state,
                onChannel = viewModel::selectChannel,
                onRefresh = viewModel::refresh,
                onSidebarFocus = onSidebarFocus,
                onFeedFocus = {
                    if (!state.loading && !state.loginRequired && state.failure == null && state.items.isNotEmpty()) onFeedFocus()
                },
                modifier = Modifier.align(Alignment.TopCenter),
            )
            if (showChrome && showCounter && !state.loading && state.items.isNotEmpty()) {
                val counterDescription = tvText(
                    if (state.hasMore) "ui.feedPositionAtLeast" else "ui.feedPositionTotal",
                    "current" to (state.index + 1).coerceAtLeast(0), "count" to state.items.size,
                )
                val switchDescription = tvText("hero.switchHint")
                Text(state.counter,
                    Modifier.align(Alignment.TopEnd).padding(top = tvDp(88), end = tvDp(34))
                        .semantics { contentDescription = counterDescription; stateDescription = switchDescription },
                    color = Color(0xFFF0F0F5), fontSize = tvSp(15), fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.End)
            }
            if (state.noticeKey != null) {
                Text(
                    tvText(state.noticeKey!!),
                    Modifier.align(Alignment.BottomCenter).padding(bottom = tvDp(36))
                        .background(Color.Black.copy(alpha = .8f), RoundedCornerShape(tvDp(12)))
                        .padding(horizontal = tvDp(20), vertical = tvDp(12))
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    fontSize = tvSp(17),
                )
            }
        }
    }
}

/** The TV feed keeps loading/empty/login states in its original left-aligned hero area. */
@Composable
internal fun HomeStatus(title: String, message: String? = null) {
    val titleSize = LocalTvLayout.current.sp((LocalTvLayout.current.viewportWidth * .03f).coerceIn(28f, 48f))
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        Column(Modifier.offset(x = maxWidth * .08f, y = maxHeight * .33f)
            .width((maxWidth * .84f).coerceAtMost(tvDp(500)))) {
            Text(title, Modifier.padding(top = tvDp(12), bottom = tvDp(10)), color = HongguoColors.Text,
                fontSize = titleSize, lineHeight = titleSize * 1.2f, fontWeight = FontWeight.Bold)
            if (!message.isNullOrBlank()) Text(message, color = Color(0xFFC3C3CB), fontSize = tvSp(16), lineHeight = tvSp(16) * 1.7f)
        }
    }
}

@Composable
internal fun HomeChannelBar(
    state: HomeUiState,
    onChannel: (RecommendationChannel) -> Unit,
    onRefresh: () -> Unit,
    onSidebarFocus: () -> Unit,
    onFeedFocus: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val channels = listOf(
        RecommendationChannel.FOLLOWING to "channel.follow",
        RecommendationChannel.COMIC to "channel.comic",
        RecommendationChannel.REAL to "channel.real",
        RecommendationChannel.RECOMMENDED to "nav.recommend",
    )
    val horizontalInset = if (LocalTvLayout.current.viewportWidth <= 1400) 22 else 34
    Box(
        modifier.fillMaxWidth().height(tvDp(78))
            .background(Brush.verticalGradient(listOf(Color(0xFF090A0E).copy(alpha = .85f), Color.Transparent)))
            .padding(horizontal = tvDp(horizontalInset)),
        contentAlignment = Alignment.Center,
    ) {
        Text(tvText("nav.recommend"), Modifier.align(Alignment.CenterStart).width(tvDp(110)),
            color = Color(0xFFE7E7EE), fontSize = tvSp(16), fontWeight = FontWeight.Bold)
        TvFocusZone(Modifier.align(Alignment.Center)) {
            Row(
                Modifier.background(Color(0xFF121217).copy(alpha = .66f), RoundedCornerShape(tvDp(24)))
                    .padding(tvDp(4)).horizontalScroll(rememberScrollState())
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) false else when (event.key) {
                            Key.DirectionDown -> { onFeedFocus(); true }
                            Key.DirectionUp -> { onSidebarFocus(); true }
                            else -> false
                        }
                    },
                horizontalArrangement = Arrangement.spacedBy(tvDp(4)),
            ) {
                channels.forEachIndexed { index, (channel, label) ->
                    HomeChannelButton(
                        text = tvText(label),
                        selected = state.channel == channel,
                        onClick = { onChannel(channel) },
                        focusKey = "home-channel:${channel.name}",
                        modifier = Modifier.onPreviewKeyEvent { event ->
                            if (index == 0 && event.type == KeyEventType.KeyDown && event.key == Key.DirectionLeft) {
                                onSidebarFocus(); true
                            } else false
                        },
                    )
                }
                HomeChannelButton(tvText("channel.refresh"), false, onRefresh,
                    focusKey = "home-channel:refresh", refresh = true,
                    modifier = Modifier.padding(start = tvDp(8)).onPreviewKeyEvent {
                        it.key == Key.DirectionRight
                    })
            }
        }
    }
}

/** Channel tabs keep their CSS dimensions rather than inheriting the larger filter chip. */
@Composable
private fun HomeChannelButton(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    focusKey: String,
    modifier: Modifier = Modifier,
    refresh: Boolean = false,
) {
    val shape = RoundedCornerShape(tvDp(20))
    val selectedBackground = if (selected) Color.White.copy(alpha = .18f) else Color.Transparent
    Button(
        onClick = onClick,
        modifier = modifier.widthIn(min = tvDp(if (refresh) 1 else 76)).heightIn(min = tvDp(38))
            .tvFocus(focusKey).semantics { this.selected = selected }.width(IntrinsicSize.Max).height(IntrinsicSize.Min),
        shape = ButtonDefaults.shape(shape),
        scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(
            containerColor = selectedBackground,
            contentColor = if (selected) Color.White else Color(0xFFD1D1DA),
            focusedContainerColor = selectedBackground,
            focusedContentColor = Color.White,
        ),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(tvDp(3), Color.White), shape = shape)),
        contentPadding = PaddingValues(horizontal = tvDp(if (refresh) 12 else 18), vertical = tvDp(9)),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(text, fontSize = tvSp(16), lineHeight = tvSp(20), fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
        }
    }
}
