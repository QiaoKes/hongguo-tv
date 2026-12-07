package rocks.aston.hongguotv.feature.player

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.*
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import rocks.aston.hongguotv.core.designsystem.*
import rocks.aston.hongguotv.core.model.*
import kotlin.math.roundToInt

private val emojiNames = listOf("微笑","偷笑","笑","什么","害羞","爱慕","飞吻","奸笑","尬笑","思考","撇嘴","做鬼脸","酷","翻白眼","惊呆","震惊","送心","委屈","快哭了","笑哭","哭","大笑","舔屏","怒","捂脸","吐","恐惧","抓狂","敬礼","石化","OK","赞","爱心","伤心","KISS","懂了","探究","重拳出击","吃瓜","盯","你细品","赶稿中","注意","饱了","码住","学会了","顶帖","求爆更","求关注","爽","鼓掌","没看够","送花")
private val emojiAssets = emojiNames.mapIndexed { index,name -> "[$name]" to index+1 }.toMap().let { original -> original + mapOf("破涕为笑" to "笑哭","大哭" to "哭","调皮" to "做鬼脸","色" to "爱慕","心" to "爱心","心碎" to "伤心","强" to "赞","玫瑰" to "送花","发怒" to "怒","愤怒" to "怒","白眼" to "翻白眼","尴尬" to "尬笑","酷拽" to "酷").map { (alias,name) -> "[$alias]" to original.getValue("[$name]") } }
private val emojiPattern = Regex("\\[[^\\[\\]\\r\\n]{1,12}]")

@Composable
internal fun EmojiText(raw: String,modifier: Modifier = Modifier,scale: Float = 1f,shadow: Boolean = false,lineHeight: TextUnit = TextUnit.Unspecified) {
    val display = raw
    val strings = LocalTvStrings.current
    val annotated = remember(display,strings.locale) { buildAnnotatedString {
        var start = 0
        emojiPattern.findAll(display).forEach { match ->
            val asset = emojiAssets[match.value]
            if (asset != null) { append(strings.content(display.substring(start,match.range.first))); appendInlineContent("emoji-$asset",match.value); start = match.range.last+1 }
        }
        append(strings.content(display.substring(start)))
    } }
    val inline = remember { emojiAssets.values.distinct().associate { id -> "emoji-$id" to InlineTextContent(Placeholder(1.25.em,1.25.em,PlaceholderVerticalAlign.TextCenter)) { alternative ->
        var failed by remember(id) { mutableStateOf(false) }
        if (failed) Text(alternative,color = Color.White)
        else AsyncImage("file:///android_asset/player/emoji/$id.webp",alternative,Modifier.fillMaxSize(),onError = { failed = true })
    } } }
    Text(annotated,modifier,fontSize = tvSp(20)*scale,lineHeight = lineHeight,color = Color.White,inlineContent = inline,style = TextStyle(shadow = if (shadow) Shadow(Color.Black,blurRadius = 4f) else null))
}

@Composable
internal fun DanmakuLayer(s: PlayerUiState,active: Boolean,modifier: Modifier) {
    if (!s.canShowDanmaku(active)) return
    val scale = s.preferences.danmaku.textScalePercent.coerceIn(100,200)/100f
    val fraction = when (s.preferences.danmaku.region) { DanmakuRegion.FULL -> .85f; DanmakuRegion.HALF -> .5f; DanmakuRegion.QUARTER -> .25f }
    // Animated offsets intentionally leave the visible viewport. Clip this Compose layer,
    // independently of the persistent native Surface, before any content padding/offset.
    BoxWithConstraints(modifier.clipToBounds().padding(top = tvDp(60),bottom = tvDp(90))) {
        val density = LocalDensity.current
        val width = with(density) { maxWidth.toPx() }
        val rowHeight = tvDp((34*scale).roundToInt())
        val rows = (maxHeight.value*fraction/rowHeight.value).toInt().coerceIn(0,16)
        if (rows == 0 || maxWidth.value <= 0) return@BoxWithConstraints
        val placement = remember(s.danmaku,rows) {
            val available = LongArray(rows)
            s.danmaku.sortedBy { it.offsetMs ?: Long.MAX_VALUE }.mapNotNull { item ->
                val start = item.offsetMs ?: return@mapNotNull null
                val lane = available.indexOfFirst { it <= start }
                if (lane < 0) null else { available[lane] = start+2_000; Triple(item,lane,start) }
            }
        }
        placement.forEach { (item,lane,start) ->
            val elapsed = s.playback.positionMs-start
            if (elapsed in 0..7_000) {
                val estimate = with(density) { (20.dp*scale*item.text.codePointCount(0,item.text.length).coerceAtMost(100)).toPx() }
                val x = width - (width+estimate)*(elapsed/7_000f)
                val y = with(density) { rowHeight.toPx()*lane }
                key(item.id) { EmojiText(item.text + if (item.likes > 0) " ♥${item.likes}" else "",Modifier.offset { IntOffset(x.roundToInt(),y.roundToInt()) },scale,true) }
            }
        }
    }
}

/** A first-frame flag may still describe the retired source while another source is preparing. */
internal fun PlayerUiState.canShowDanmaku(active: Boolean): Boolean {
    val source = playback.source ?: return false
    return active && !preparing && preferences.danmaku.enabled && panel == PlayerPanel.NONE &&
        failure == null && playback.firstFrameReady && source == presentationSource &&
        source.playback == playback.identity && playback.phase in setOf(PlaybackPhase.PLAYING,PlaybackPhase.PAUSED,PlaybackPhase.BUFFERING)
}
