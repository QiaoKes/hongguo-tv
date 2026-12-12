package rocks.aston.hongguotv.feature.player

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import android.content.Context
import android.os.SystemClock
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.os.Handler
import android.os.HandlerThread
import android.view.Choreographer
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.text.SpannableString
import android.text.style.ImageSpan
import android.widget.TextView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.text.*
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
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
    Text(annotated,modifier,fontSize = tvSp(20)*scale,lineHeight = lineHeight,color = Color.White,inlineContent = emojiContent,style = TextStyle(shadow = if (shadow) Shadow(Color.Black,blurRadius = 4f) else null))
}

private val emojiContent by lazy {
    emojiAssets.values.distinct().associate { id -> "emoji-$id" to InlineTextContent(Placeholder(1.25.em,1.25.em,PlaceholderVerticalAlign.TextCenter)) { alternative ->
        var failed by remember(id) { mutableStateOf(false) }
        if (failed) Text(alternative,color = Color.White)
        else AsyncImage("file:///android_asset/player/emoji/$id.webp",alternative,Modifier.fillMaxSize(),onError = { failed = true })
    } }
}

@Composable
internal fun DanmakuLayer(s: PlayerUiState,active: Boolean,modifier: Modifier) {
    if (!s.canShowDanmaku(active)) return
    val scale = s.preferences.danmaku.textScalePercent.coerceIn(100,200)/100f
    val fraction = when (s.preferences.danmaku.region) { DanmakuRegion.FULL -> .85f; DanmakuRegion.HALF -> .5f; DanmakuRegion.QUARTER -> .25f }
    // Animated offsets intentionally leave the visible viewport. Clip this Compose layer,
    // independently of the persistent native Surface, before any content padding/offset.
    BoxWithConstraints(modifier.clipToBounds().padding(top = tvDp(60),bottom = tvDp(90))) {
        val rowHeight = tvDp((34*scale).roundToInt())
        val rows = (maxHeight.value*fraction/rowHeight.value).toInt().coerceIn(0,16)
        if (rows == 0 || maxWidth.value <= 0) return@BoxWithConstraints
        val assets = LocalContext.current.assets
        val icons by produceState<Map<Int, Bitmap>>(emptyMap(), assets) {
            value = withContext(Dispatchers.IO) {
                emojiAssets.values.distinct().mapNotNull { id ->
                    runCatching {
                        assets.open("player/emoji/$id.webp").use { BitmapFactory.decodeStream(it) }
                    }.getOrNull()?.let { id to it }
                }.toMap()
            }
        }
        val strings = LocalTvStrings.current
        val sizePx = with(LocalDensity.current) { tvSp(20).toPx() * scale }
        val playback = s.playback
        val playing = playback.phase == PlaybackPhase.PLAYING
        val queue = remember(playback.source, rows) { DanmakuQueue(rows) }
        LaunchedEffect(queue, playback.positionMs, playing, s.danmaku) {
            queue.tick(playback.positionMs, playing, s.danmaku)
        }
        val height = with(LocalDensity.current) { rowHeight.roundToPx() }
        key(queue, sizePx, strings.locale) {
            AndroidView(
                modifier = Modifier.fillMaxWidth().height(rowHeight * rows),
                factory = { DanmakuSurface(it, sizePx, height, strings) },
                update = { it.submit(queue, playing, icons) },
                onRelease = { it.release() },
            )
        }
    }
}

internal const val TRAVEL_MS = 9_000L

internal class DanmakuLine(val item: DiscussionItem, val lane: Int, val started: Long)

// Media time selects comments. Only unpaused wall time drives travel, even at 2x speed.
internal class DanmakuQueue(private val rows: Int) {
    val lines = mutableStateListOf<DanmakuLine>()
    private var lastPosition = -1L
    private var lastEmission = -700L
    private var nextLane = 0
    private var elapsed = 0L
    private var runningSince: Long? = null
    private val shown = mutableMapOf<String, Long>()

    fun now(time: Long = SystemClock.uptimeMillis()) = elapsed + (runningSince?.let { time - it } ?: 0L)

    fun tick(position: Long, playing: Boolean, items: List<DiscussionItem>, time: Long = SystemClock.uptimeMillis()) {
        elapsed = now(time)
        runningSince = if (playing) time else null
        if (lastPosition >= 0 && (position < lastPosition - 500 || position > lastPosition + 3_000)) {
            lines.clear()
            shown.clear()
            lastEmission = -700L
            nextLane = 0
        }
        lastPosition = position
        lines.removeAll { elapsed - it.started >= TRAVEL_MS }
        shown.entries.removeAll { it.value < position - 2_500 }
        if (!playing || position - lastEmission < 700 || lines.size >= 8) return
        val item = items.firstOrNull { it.offsetMs in (position - 2_000)..position && it.id !in shown } ?: return
        val lane = (0 until rows).map { (nextLane + it) % rows }.firstOrNull { lane ->
            lines.none { it.lane == lane && elapsed - it.started < 2_000 }
        } ?: return
        lines.add(DanmakuLine(item, lane, elapsed))
        shown[item.id] = position
        nextLane = (lane + 1) % rows
        lastEmission = position
    }
}

internal class DanmakuSurface(
    context: Context, private val sizePx: Float, private val rowHeight: Int, private val strings: TvStrings
) : SurfaceView(context), SurfaceHolder.Callback, Choreographer.FrameCallback {
    private val worker = HandlerThread("Danmaku").apply { start() }
    private val handler = Handler(worker.looper)
    private val cache = mutableMapOf<DanmakuLine, Bitmap>()
    private var assets: Map<Int, Bitmap> = emptyMap()

    // Only the drawing looper accesses these fields.
    private var ready = false
    private var sprites = emptyList<Pair<DanmakuLine, Bitmap>>()
    private var elapsed = 0L
    private var origin: Long? = null

    init {
        setZOrderMediaOverlay(true)
        holder.setFormat(PixelFormat.TRANSLUCENT)
        holder.addCallback(this)
    }

    fun submit(queue: DanmakuQueue, playing: Boolean, icons: Map<Int, Bitmap>) {
        if (assets !== icons) {
            assets = icons
            cache.clear()
        }
        cache.keys.retainAll(queue.lines)
        val next = queue.lines.map { line -> line to cache.getOrPut(line) { rasterize(line, icons) } }
        val now = SystemClock.uptimeMillis()
        val position = queue.now(now)
        handler.post {
            sprites = next
            elapsed = position
            origin = if (playing) now else null
            schedule()
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) = Unit
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        handler.post { ready = true; schedule() }
    }
    override fun surfaceDestroyed(holder: SurfaceHolder) {
        handler.post { ready = false; Choreographer.getInstance().removeFrameCallback(this) }
    }

    fun release() {
        holder.removeCallback(this)
        handler.post { ready = false; Choreographer.getInstance().removeFrameCallback(this) }
        worker.quitSafely()
    }

    private fun schedule() {
        if (!ready) return
        val clock = Choreographer.getInstance()
        clock.removeFrameCallback(this)
        clock.postFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!ready || !holder.surface.isValid) return
        val time = elapsed + (origin?.let { frameTimeNanos / 1_000_000L - it } ?: 0L)
        val canvas = holder.lockHardwareCanvas() ?: return
        var visible = false
        try {
            canvas.drawColor(0, PorterDuff.Mode.CLEAR)
            for ((line, bitmap) in sprites) {
                val age = (time - line.started).coerceAtLeast(0)
                if (age >= TRAVEL_MS) continue
                val x = canvas.width - (canvas.width + bitmap.width) * (age.toFloat() / TRAVEL_MS)
                canvas.drawBitmap(bitmap, x, (line.lane * rowHeight).toFloat(), null)
                visible = true
            }
        } finally {
            holder.unlockCanvasAndPost(canvas)
        }
        if (visible && origin != null) Choreographer.getInstance().postFrameCallback(this)
    }

    private fun rasterize(line: DanmakuLine, icons: Map<Int, Bitmap>): Bitmap {
        val raw = strings.content(line.item.text) + if (line.item.likes > 0) " ♥${line.item.likes}" else ""
        val text = SpannableString(raw)
        val side = (sizePx * 1.25f).roundToInt()
        emojiPattern.findAll(raw).forEach { match ->
            val bitmap = icons[emojiAssets[match.value]] ?: return@forEach
            val icon = BitmapDrawable(resources, bitmap).apply { setBounds(0, 0, side, side) }
            text.setSpan(ImageSpan(icon, ImageSpan.ALIGN_CENTER), match.range.first, match.range.last + 1, 0)
        }
        val label = TextView(context).apply {
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, sizePx)
            setTextColor(android.graphics.Color.WHITE)
            setShadowLayer(4f, 0f, 0f, android.graphics.Color.BLACK)
            isSingleLine = true
            ellipsize = null
            gravity = android.view.Gravity.CENTER_VERTICAL
            this.text = text
        }
        label.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.makeMeasureSpec(rowHeight, MeasureSpec.EXACTLY))
        val w = label.measuredWidth.coerceIn(1, 8192)
        label.layout(0, 0, w, rowHeight)
        return Bitmap.createBitmap(w, rowHeight, Bitmap.Config.ARGB_8888).also { label.draw(Canvas(it)) }
    }
}

/** A first-frame flag may still describe the retired source while another source is preparing. */
internal fun PlayerUiState.canShowDanmaku(active: Boolean): Boolean {
    val source = playback.source ?: return false
    return active && !preparing && preferences.danmaku.enabled && panel == PlayerPanel.NONE &&
        failure == null && playback.firstFrameReady && source == presentationSource &&
        source.playback == playback.identity && playback.phase in setOf(PlaybackPhase.PLAYING,PlaybackPhase.PAUSED,PlaybackPhase.BUFFERING)
}
