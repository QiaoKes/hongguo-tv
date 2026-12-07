package rocks.aston.hongguotv.feature.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import rocks.aston.hongguotv.core.designsystem.TvEmpty
import rocks.aston.hongguotv.core.designsystem.TvError
import rocks.aston.hongguotv.core.designsystem.TvFocusZone
import rocks.aston.hongguotv.core.designsystem.TvLoading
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
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val registry = LocalTvFocusRegistry.current ?: rememberTvFocusRegistry()
    LaunchedEffect(state.selection?.revision) { state.selection?.let(onSelection) }
    LaunchedEffect(viewModel) {
        if (showChrome) registry.restore("home-channel", "home-channel:${state.channel.name}") else onFeedFocus()
    }
    LaunchedEffect(state.noticeKey) {
        if (state.noticeKey != null) { delay(2800); viewModel.clearNotice() }
    }
    CompositionLocalProvider(LocalTvFocusRegistry provides registry) {
        Box(modifier.fillMaxSize().background(if (stageIsExternal) Color.Transparent else HongguoColors.Background)) {
            playerStage(state)
            when {
                state.loading -> TvLoading(text = tvText("ui.readingRecommendations"))
                state.loginRequired -> TvEmpty(
                    title = tvText("ui.followLoginShort"),
                    actionText = tvText("account.login"),
                    onAction = onLogin,
                    actionFocusKey = "home-status:login",
                )
                state.failure != null -> TvError(tvText("ui.recommendationFailed"), viewModel::refresh, focusKey = "home-status:retry")
                state.loaded && state.items.isEmpty() -> TvEmpty(
                    title = tvText("ui.noRecommendations"),
                    actionText = tvText("channel.refresh"),
                    onAction = viewModel::refresh,
                    actionFocusKey = "home-status:refresh",
                )
            }
            if (showChrome) HomeChannelBar(
                state = state,
                onChannel = viewModel::selectChannel,
                onRefresh = viewModel::refresh,
                onSidebarFocus = onSidebarFocus,
                onFeedFocus = {
                    when {
                        state.loading -> Unit
                        state.loginRequired -> registry.request("home-status:login")
                        state.failure != null -> registry.request("home-status:retry")
                        state.items.isEmpty() -> registry.request("home-status:refresh")
                        else -> onFeedFocus()
                    }
                },
                modifier = Modifier.align(Alignment.TopCenter),
            )
            if (showChrome && !state.loading && state.items.isNotEmpty()) {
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
                        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown) {
                            onFeedFocus(); true
                        } else false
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
                    modifier = Modifier.padding(start = tvDp(8)))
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
        modifier = modifier.widthIn(min = tvDp(if (refresh) 1 else 76)).height(tvDp(38))
            .tvFocus(focusKey).semantics { this.selected = selected },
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
        Text(text, fontSize = tvSp(16), lineHeight = tvSp(20), fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
    }
}
