package rocks.aston.hongguotv.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import rocks.aston.hongguotv.core.designsystem.*
import rocks.aston.hongguotv.core.model.*

internal data class PlayerNextSeasonHintModel(val next: SeriesSeason,val season: Int,val total: Int?)

/** Presentation-only policy: consume cached metadata and never request, seek, focus or advance. */
internal fun playerNextSeasonHint(s: PlayerUiState,active: Boolean,windowFocused: Boolean): PlayerNextSeasonHintModel? {
    val source = s.playback.source ?: return null
    if (!active || !windowFocused || !s.fullscreen || s.preparing || s.failure != null ||
        s.panel != PlayerPanel.NONE || s.endPrompt != null || s.phoneEditor != null ||
        s.playback.phase != PlaybackPhase.PLAYING || !s.playback.firstFrameReady ||
        s.presentationSource != source || s.presentationWidth <= 0 || s.presentationHeight <= 0 ||
        source.playback != s.playback.identity || source.playback.accountRevision != s.context.accountRevision ||
        s.playback.durationMs <= 0 || s.playback.positionMs < 0 ||
        s.playback.durationMs-s.playback.positionMs !in 1..3_000) return null
    val drama = s.drama ?: return null
    val lastEpisode = maxOf(drama.episodeCount,drama.videoIds.size,s.episodes.maxOfOrNull { it.index } ?: 0)
    if (lastEpisode <= 0 || s.episode?.index != lastEpisode) return null
    val current = s.seasons.singleOrNull { it.drama.seriesId == drama.seriesId } ?: return null
    val currentIndex = current.drama.seasonIndex?.takeIf { it > 0 } ?: return null
    if (s.seasons.count { it.drama.seasonIndex == currentIndex } != 1) return null
    val next = s.seasons.singleOrNull { it.drama.seasonIndex == currentIndex+1 } ?: return null
    if (next.drama.seriesId.isBlank() || next.drama.seriesId == drama.seriesId ||
        !next.playable || next.drama.upcoming || next.drama.videoId.isNullOrBlank() || next.drama.episodeCount <= 0) return null
    val indices = s.seasons.map { it.drama.seasonIndex }
    val complete = indices.all { it != null && it in 1..s.seasons.size } && indices.distinct().size == s.seasons.size
    return PlayerNextSeasonHintModel(next,currentIndex+1,s.seasons.size.takeIf { complete })
}

@Composable
internal fun PlayerNextSeasonHint(model: PlayerNextSeasonHintModel,controlsVisible: Boolean,stageWidth: Dp,modifier: Modifier = Modifier) {
    val compact = LocalConfiguration.current.screenHeightDp <= 650
    val insetEnd = if (controlsVisible) if (compact) 88 else 112 else if (compact) 18 else 28
    val insetBottom = if (controlsVisible) if (compact) 96 else 112 else if (compact) 18 else 28
    val shape = RoundedCornerShape(tvDp(12))
    Row(modifier.padding(end = tvDp(insetEnd),bottom = tvDp(insetBottom)).width(minOf(tvDp(if (compact) 290 else 332),stageWidth*.44f))
        .testTag("player-next-season-hint").semantics { liveRegion = LiveRegionMode.Polite }
        .background(Color(0xFF13141A).copy(.64f),shape).border(tvDp(1),Color.White.copy(.12f),shape).padding(tvDp(if (compact) 10 else 12)),verticalAlignment = Alignment.CenterVertically) {
        AsyncImage(model.next.drama.cover.ifBlank { model.next.drama.coverFallback.orEmpty() },null,
            Modifier.width(tvDp(if (compact) 76 else 82)).height(tvDp(if (compact) 104 else 112)).clip(RoundedCornerShape(tvDp(7))).background(Color(0xFF2B2C35)),contentScale = ContentScale.Crop)
        Column(Modifier.weight(1f).padding(start = tvDp(if (compact) 12 else 14))) {
            Text(tvText("player.nextSeasonSoon"),Modifier.padding(bottom = tvDp(8)),fontSize = tvSp(if (compact) 13 else 14),color = Color(0xFFC5C6CF),lineHeight = tvSp(if (compact) 18 else 20))
            Text(model.next.drama.title.takeIf { it.isNotBlank() }?.let { tvContent(it) } ?: tvText("ui.seasonNumber","season" to model.season),
                fontSize = tvSp(if (compact) 17 else 19),lineHeight = tvSp(if (compact) 25 else 28),fontWeight = FontWeight.Bold,maxLines = 2,overflow = TextOverflow.Ellipsis)
            Text(if (model.total != null) tvText("player.seasonPosition","season" to model.season,"total" to model.total) else tvText("ui.seasonNumber","season" to model.season),
                Modifier.padding(top = tvDp(7)),fontSize = tvSp(13),lineHeight = tvSp(18),color = Color(0xFFDEDEE5))
        }
    }
}
