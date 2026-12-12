package rocks.aston.hongguotv.core.designsystem

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.distinctUntilChanged
import rocks.aston.hongguotv.core.model.Drama

/** Baseline TV surfaces share focus/image handling but retain their own card geometry. */
enum class TvPosterStyle { SEARCH, NEW, LIBRARY, ACTOR, FOLLOW, RELATED }

@Composable
fun TvPosterCard(
    drama: Drama,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    progress: Float? = null,
    focusKey: String? = null,
    onFocused: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    style: TvPosterStyle = TvPosterStyle.SEARCH,
    supportingText: String? = null,
    footnote: String? = null,
    posterLabel: String? = null,
    animateFocus: () -> Boolean = { false },
) {
    var focused by remember { mutableStateOf(false) }
    val posterFocus = style == TvPosterStyle.SEARCH || style == TvPosterStyle.NEW || style == TvPosterStyle.LIBRARY
    val shape = RoundedCornerShape(tvDp(when (style) {
        TvPosterStyle.RELATED -> 9
        TvPosterStyle.ACTOR, TvPosterStyle.FOLLOW -> 10
        else -> 11
    }))
    val posterShape = RoundedCornerShape(tvDp(if (style == TvPosterStyle.ACTOR) 9 else 10))
    val cardColor = when (style) {
        TvPosterStyle.FOLLOW -> Color(0xFF1D1E27)
        TvPosterStyle.RELATED -> Color(0xFF2A2B34)
        else -> Color.Transparent
    }
    val horizontalInset = when (style) {
        TvPosterStyle.FOLLOW -> 12
        TvPosterStyle.RELATED -> 9
        else -> 4
    }
    val bottomPadding = when (style) {
        TvPosterStyle.FOLLOW, TvPosterStyle.LIBRARY -> 10
        TvPosterStyle.NEW, TvPosterStyle.RELATED -> 9
        else -> 8
    }
    val content: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().padding(if (style == TvPosterStyle.RELATED) 0.dp else 1.dp).padding(bottom = tvDp(bottomPadding))) {
            val coverSize = when (style) {
                TvPosterStyle.FOLLOW -> Modifier.height(tvDp(220))
                TvPosterStyle.RELATED -> Modifier.height(tvDp(175))
                else -> Modifier.aspectRatio(2f / 3f)
            }
            Box(Modifier.fillMaxWidth().then(coverSize).clip(posterShape).background(when (style) {
                TvPosterStyle.ACTOR -> Color(0xFF2B2C34)
                TvPosterStyle.FOLLOW -> Color(0xFF30313A)
                TvPosterStyle.RELATED -> Color(0xFF353640)
                else -> Color(0xFF2D2E36)
            })) {
                var image by remember(drama.cover, drama.coverFallback) { mutableStateOf(drama.cover) }
                AsyncImage(
                    model = image,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                    onError = { drama.coverFallback?.takeIf { it != image }?.let { image = it } },
                )
                if (style != TvPosterStyle.ACTOR) {
                    posterSeasonIndex(drama)?.let { season ->
                        Text(
                            tvText("ui.seasonNumber", "season" to season),
                            Modifier.align(Alignment.TopCenter).padding(top = tvDp(8), start = tvDp(8), end = tvDp(8))
                                .background(Color(0xFF0C0D12).copy(alpha = .82f), RoundedCornerShape(tvDp(6)))
                                .border(1.dp, Color.White.copy(alpha = .18f), RoundedCornerShape(tvDp(6)))
                                .padding(horizontal = tvDp(9), vertical = tvDp(4)),
                            color = Color.White, fontSize = tvSp(13), fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (style == TvPosterStyle.NEW && drama.episodeCount > 0) Text(
                    tvText("ui.totalEpisodes", "count" to drama.episodeCount),
                    Modifier.align(Alignment.BottomEnd).padding(end = tvDp(6), bottom = tvDp(7))
                        .background(Color.Black.copy(alpha = .65f), RoundedCornerShape(tvDp(6)))
                        .padding(horizontal = tvDp(7), vertical = tvDp(3)),
                    color = Color.White, fontSize = tvSp(12), maxLines = 1,
                )
                if (!posterLabel.isNullOrBlank()) Text(
                    tvContent(posterLabel),
                    Modifier.align(Alignment.BottomCenter).padding(start = tvDp(8), end = tvDp(8), bottom = tvDp(8))
                        .fillMaxWidth().background(Color(0xFF08090D).copy(alpha = .78f), RoundedCornerShape(tvDp(6)))
                        .padding(horizontal = tvDp(8), vertical = tvDp(5)),
                    color = Color.White, fontSize = tvSp(12), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                // Baseline search/new/library focus belongs to the entire button, but only
                // the reserved cover paints an inset ring, including on image failure.
                if (posterFocus) {
                    val width = tvDp(3)
                    val radius = tvDp(10)
                    PosterFocusRing({ focused }, animateFocus, width, radius)
                }
            }
            val unnamed = tvText("ui.unnamedDrama")
            Text(
                tvContent(drama.title.ifBlank { unnamed }),
                Modifier.fillMaxWidth().padding(start = tvDp(horizontalInset), end = tvDp(horizontalInset),
                    top = tvDp(when (style) { TvPosterStyle.ACTOR -> 8; TvPosterStyle.RELATED -> 7; else -> 10 }),
                    bottom = tvDp(when (style) { TvPosterStyle.FOLLOW, TvPosterStyle.RELATED -> 0; TvPosterStyle.LIBRARY -> 3; else -> 2 })),
                fontSize = tvSp(when (style) { TvPosterStyle.FOLLOW -> 17; TvPosterStyle.RELATED -> 16; TvPosterStyle.ACTOR -> 14; else -> 15 }),
                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            val metadata = supportingText ?: posterSupportingText(drama, style)
            if (metadata.isNotBlank()) Text(
                tvContent(metadata),
                Modifier.fillMaxWidth().padding(horizontal = tvDp(horizontalInset))
                    .padding(top = tvDp(when (style) { TvPosterStyle.FOLLOW -> 6; TvPosterStyle.RELATED -> 4; else -> 0 })),
                color = when (style) {
                    TvPosterStyle.SEARCH -> Color(0xFF9697A3)
                    TvPosterStyle.NEW -> Color(0xFF92939E)
                    TvPosterStyle.LIBRARY -> Color(0xFFB2B3BE)
                    TvPosterStyle.ACTOR -> Color(0xFF9E9FAA)
                    TvPosterStyle.FOLLOW -> Color(0xFFBDBEC9)
                    TvPosterStyle.RELATED -> Color(0xFFBFC0CB)
                },
                fontSize = tvSp(when (style) { TvPosterStyle.FOLLOW -> 14; TvPosterStyle.RELATED, TvPosterStyle.LIBRARY -> 13; else -> 12 }),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (style == TvPosterStyle.NEW) {
                val score = drama.score?.takeIf(String::isNotBlank)?.let { "$it ${tvText("ui.scoreSuffix")}" }
                    ?: drama.episodeCount.takeIf { it > 0 }?.let { tvText("ui.totalEpisodes", "count" to it) }
                if (score != null) Text(score, Modifier.padding(start = tvDp(4), end = tvDp(4), top = tvDp(5)),
                    color = Color(0xFFF3BB2F), fontSize = tvSp(14), fontWeight = FontWeight.Bold, maxLines = 1)
            }
            if (style == TvPosterStyle.FOLLOW) Text(
                tvContent(followStatus(drama)),
                Modifier.padding(start = tvDp(12), end = tvDp(12), top = tvDp(7)),
                color = Color(0xFFF58CA2), fontSize = tvSp(13), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (!footnote.isNullOrBlank()) Text(tvContent(footnote),
                Modifier.padding(start = tvDp(horizontalInset), end = tvDp(horizontalInset), top = tvDp(5)),
                color = Color(0xFF7D7E8A), fontSize = tvSp(12), maxLines = 1, overflow = TextOverflow.Ellipsis)
            progress?.let { value ->
                Box(Modifier.fillMaxWidth().padding(start = tvDp(4), end = tvDp(4), top = tvDp(7))
                    .height(tvDp(3)).clip(RoundedCornerShape(tvDp(3))).background(Color(0xFF33343F))) {
                    Box(Modifier.fillMaxWidth(value.coerceIn(0f, 1f)).height(tvDp(3)).background(HongguoColors.Accent))
                }
            }
        }
    }
    if (posterFocus) {
        // Cover-only focus needs no animated TV surface around the entire card.
        Box(modifier.tvFocus(focusKey, onFocused).onFocusChanged { focused = it.isFocused }
            .combinedClickable(interactionSource = null, indication = null, role = Role.Button,
                onLongClick = onLongClick, onClick = onClick)) {
            content()
        }
        return
    }
    Button(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier.tvFocus(focusKey, onFocused).onFocusChanged { focused = it.isFocused }
            .offset(y = if (style == TvPosterStyle.FOLLOW && focused) -tvDp(3) else 0.dp),
        contentPadding = PaddingValues(0.dp),
        shape = ButtonDefaults.shape(shape),
        scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(
            containerColor = cardColor,
            contentColor = Color.White,
            focusedContainerColor = if (style == TvPosterStyle.ACTOR) Color.White.copy(alpha = .06f) else cardColor,
            focusedContentColor = Color.White,
        ),
        border = ButtonDefaults.border(
            border = Border(BorderStroke(1.dp, if (style == TvPosterStyle.FOLLOW) Color(0xFF30313C) else Color.Transparent), shape = shape),
            focusedBorder = Border(BorderStroke(tvDp(3), Color.White), shape = shape),
        ),
    ) {
        content()
    }
}

@Composable
private fun PosterFocusRing(focused: () -> Boolean, animate: () -> Boolean, width: androidx.compose.ui.unit.Dp, radius: androidx.compose.ui.unit.Dp) {
    val emphasis = if (focused() && animate()) {
        val value = remember { Animatable(1.4f) }
        LaunchedEffect(value) { value.animateTo(1f, tween(100)) }
        value
    } else null
    Box(Modifier.fillMaxSize().drawWithContent {
        if (!focused()) return@drawWithContent
        val w = width.toPx() * (emphasis?.value ?: 1f)
        val inset = w / 2
        drawRoundRect(Color.White, Offset(inset, inset),
            Size(size.width - w, size.height - w), CornerRadius(radius.toPx() - inset),
            style = Stroke(w))
    })
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun rememberPosterGridState(): LazyGridState {
    val window = remember { LazyLayoutCacheWindow(aheadFraction = .65f, behindFraction = .65f) }
    return rememberLazyGridState(cacheWindow = window)
}

@Composable
private fun posterSupportingText(drama: Drama, style: TvPosterStyle): String {
    val episodeCount = drama.episodeCount.takeIf { it > 0 }?.let { tvText("content.episodeCount", "count" to it) }
    return when (style) {
        TvPosterStyle.SEARCH -> listOfNotNull(episodeCount,
            drama.score?.takeIf(String::isNotBlank)?.let { "$it ${tvText("ui.scoreSuffix")}" }).joinToString(" · ").ifEmpty { tvText("app.name") }
        TvPosterStyle.NEW -> drama.tags.take(3).joinToString(" · ").ifEmpty { tvText("ui.newDrama") }
        TvPosterStyle.ACTOR -> listOfNotNull(drama.score?.takeIf(String::isNotBlank)?.let { "$it${tvText("ui.scoreSuffix")}" },
            episodeCount, drama.tags.take(2).joinToString(" · ").takeIf(String::isNotBlank)).joinToString(" · ").ifEmpty { tvText("app.name") }
        TvPosterStyle.LIBRARY -> episodeCount ?: tvText("ui.startFirstEpisode")
        TvPosterStyle.FOLLOW -> drama.latestWatchedEpisode?.takeIf { it > 0 }?.let { tvText("ui.watchedEpisode", "episode" to it) }
            ?: episodeCount ?: tvText("common.updating")
        TvPosterStyle.RELATED -> episodeCount ?: tvText("app.name")
    }
}

@Composable
private fun followStatus(drama: Drama): String {
    val status = drama.seriesStatus.orEmpty().trim().lowercase()
    val ended = status == "1" || listOf("ended", "finished", "complete", "已完结", "完结", "已结束").any { it in status }
    return when {
        ended -> tvText("common.finished")
        drama.hasWatchedLatest -> tvText("ui.followCaughtUp")
        else -> drama.updateFrequency?.takeIf(String::isNotBlank) ?: tvText("common.updating")
    }
}

@Composable
fun TvPosterGrid(
    items: List<Drama>,
    onClick: (Drama) -> Unit,
    modifier: Modifier = Modifier,
    state: LazyGridState = rememberLazyGridState(),
    focusZone: String = "catalog",
    onFocused: (Drama) -> Unit = {},
    onLoadMore: (() -> Unit)? = null,
    onSidebarFocus: (() -> Unit)? = null,
    style: TvPosterStyle = TvPosterStyle.SEARCH,
    columns: Int? = null,
    contentPadding: PaddingValues? = null,
) {
    val layout = LocalTvLayout.current
    val count = columns ?: when (style) {
        TvPosterStyle.ACTOR -> layout.actorWorkColumns
        TvPosterStyle.FOLLOW -> layout.followColumns
        TvPosterStyle.RELATED -> layout.relatedColumns
        else -> layout.catalogColumns
    }
    require(count > 0)
    LaunchedEffect(state, items.size, onLoadMore) {
        snapshotFlow { state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .distinctUntilChanged().collect { last ->
                if (items.isNotEmpty() && last >= items.lastIndex - 5) onLoadMore?.invoke()
            }
    }
    val defaultPadding = when (style) {
        TvPosterStyle.ACTOR -> PaddingValues(start = tvDp(24), end = tvDp(24), top = tvDp(10), bottom = tvDp(24))
        TvPosterStyle.LIBRARY -> PaddingValues(bottom = tvDp(24))
        TvPosterStyle.SEARCH, TvPosterStyle.NEW -> PaddingValues(bottom = tvDp(18))
        else -> PaddingValues(0.dp)
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(count),
        modifier = modifier,
        state = state,
        contentPadding = contentPadding ?: defaultPadding,
        verticalArrangement = Arrangement.spacedBy(tvDp(when (style) {
            TvPosterStyle.SEARCH -> 26
            TvPosterStyle.NEW, TvPosterStyle.LIBRARY -> 28
            TvPosterStyle.ACTOR -> 18
            TvPosterStyle.FOLLOW -> 22
            TvPosterStyle.RELATED -> 14
        })),
        horizontalArrangement = Arrangement.spacedBy(tvDp(when (style) {
            TvPosterStyle.ACTOR -> 18
            TvPosterStyle.FOLLOW -> 16
            TvPosterStyle.RELATED -> 14
            else -> 20
        })),
    ) {
        itemsIndexed(items, key = { _, drama -> drama.seriesId }) { index, drama ->
            TvPosterCard(
                drama, { onClick(drama) },
                modifier = Modifier.onPreviewKeyEvent { event ->
                    if (onSidebarFocus != null && index % count == 0 && event.type == KeyEventType.KeyDown && event.key == Key.DirectionLeft) {
                        onSidebarFocus(); true
                    } else false
                },
                focusKey = "$focusZone:${drama.seriesId}", onFocused = { onFocused(drama) }, style = style,
            )
        }
    }
}

/** Display-only fallback retained from the TV poster decoration; never changes series identity. */
internal fun posterSeasonIndex(drama: Drama): Int? {
    drama.seasonIndex?.takeIf { it in 1..999 }?.let { return it }
    val raw = POSTER_SEASON.find(drama.title)?.groupValues?.get(1) ?: return null
    val text = raw.map { if (it in '０'..'９') (it.code - 65248).toChar() else it }.joinToString("")
    val number = if (text.all(Char::isDigit)) text.toIntOrNull() else {
        if (text.any { it in '0'..'9' }) return null
        val digits = mapOf('零' to 0, '〇' to 0, '一' to 1, '二' to 2, '两' to 2, '三' to 3,
            '四' to 4, '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9)
        if (text.none { it == '十' || it == '百' }) text.map { digits.getValue(it) }.joinToString("").toIntOrNull()
        else {
            var total = 0
            var digit = 0
            text.forEach { character ->
                val unit = when (character) { '百' -> 100; '十' -> 10; else -> 0 }
                if (unit > 0) { total += (if (digit > 0) digit else 1) * unit; digit = 0 }
                else digit = digits.getValue(character)
            }
            total + digit
        }
    }
    return number?.takeIf { it in 1..999 }
}

private val POSTER_SEASON = Regex("第\\s*([0-9０-９零〇一二两三四五六七八九十百]+)\\s*季")
