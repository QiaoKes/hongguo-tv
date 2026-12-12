package rocks.aston.hongguotv.platform.tvhome

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.net.Uri
import android.provider.BaseColumns
import androidx.tvprovider.media.tv.ChannelLogoUtils
import androidx.tvprovider.media.tv.PreviewProgram
import androidx.tvprovider.media.tv.TvContractCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import rocks.aston.hongguotv.core.model.AppFailure
import rocks.aston.hongguotv.core.model.Drama
import rocks.aston.hongguotv.core.model.FailureKind
import rocks.aston.hongguotv.core.model.RecommendationChannel
import rocks.aston.hongguotv.core.model.RequestContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

sealed interface TvHomeChannelState {
    data object Idle : TvHomeChannelState
    data class Ready(val channelId: Long, val programs: Int?) : TvHomeChannelState
    data class Unavailable(val failure: AppFailure) : TvHomeChannelState
}

/** Best-effort system launcher integration; receives domain cards and never network/JSON payloads. */
class TvHomeChannelManager(
    context: Context,
    private val isCurrentRequest: (RequestContext) -> Boolean,
    private val activityComponent: ComponentName = defaultLaunchComponent(context),
) : AutoCloseable {
    private val context = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val closed = AtomicBoolean()
    private val updates = Channel<RecommendationUpdate>(Channel.CONFLATED)
    private val mutableState = MutableStateFlow<TvHomeChannelState>(TvHomeChannelState.Idle)
    val state = mutableState.asStateFlow()
    private data class RecommendationUpdate(val owner: RequestContext, val items: List<Drama>)
    init {
        scope.launch {
            for (update in updates) {
                if (!closed.get() && isCurrentRequest(update.owner)) {
                    val result = syncNow(update)
                    if (!closed.get() && isCurrentRequest(update.owner)) mutableState.value = result
                }
            }
        }
    }

    fun ensureDefaultChannel(requestBrowsable: Boolean = false) {
        if (closed.get()) return
        scope.launch { if (!closed.get()) mutableState.value = ensureDefaultChannel(context, activityComponent, requestBrowsable) }
    }

    /** Only the recommendation channel has ever populated the TV launcher shelf. */
    fun syncRecommendations(owner: RequestContext, channel: RecommendationChannel, items: List<Drama>) {
        if (closed.get() || channel != RecommendationChannel.RECOMMENDED || !isCurrentRequest(owner)) return
        updates.trySend(RecommendationUpdate(owner, items.take(HomeChannelPolicy.MAX_PROGRAMS).toList()))
    }

    override fun close() { if (closed.compareAndSet(false, true)) { updates.close(); scope.cancel() } }

    private fun syncNow(update: RecommendationUpdate): TvHomeChannelState = synchronized(PROVIDER_LOCK) {
        try {
            fun owned() = !closed.get() && isCurrentRequest(update.owner)
            if (!owned()) return@synchronized TvHomeChannelState.Idle
            val channelId = findChannel(context) ?: createChannel(context, activityComponent)
            if (channelId == null) return@synchronized unavailable()
            val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val suppressed = preferences.all.filter { it.key.startsWith(SUPPRESSED_PREFIX) && it.value == true }.keys.map { it.removePrefix(SUPPRESSED_PREFIX) }.toSet()
            val desired = HomeChannelPolicy.programs(update.items, suppressed).associateByTo(linkedMapOf()) { it.seriesId }
            val existing = readPrograms(context, channelId) ?: return@synchronized unavailable()
            for ((seriesId, rowId) in existing) {
                if (!owned()) return@synchronized TvHomeChannelState.Idle
                val item = desired.remove(seriesId)
                val row = TvContractCompat.buildPreviewProgramUri(rowId)
                if (item == null) {
                    context.contentResolver.delete(row, null, null)
                    preferences.edit().remove(PROGRAM_ROW_PREFIX + rowId).commit()
                } else {
                    context.contentResolver.update(row, programValues(activityComponent, channelId, item), null, null)
                    preferences.edit().putString(PROGRAM_ROW_PREFIX + rowId, seriesId).commit()
                }
            }
            for ((seriesId, item) in desired) {
                if (!owned()) return@synchronized TvHomeChannelState.Idle
                context.contentResolver.insert(TvContractCompat.PreviewPrograms.CONTENT_URI, programValues(activityComponent, channelId, item))?.let { uri ->
                    preferences.edit().putString(PROGRAM_ROW_PREFIX + ContentUris.parseId(uri), seriesId).commit()
                }
            }
            TvHomeChannelState.Ready(channelId, HomeChannelPolicy.programs(update.items, suppressed).size)
        } catch (_: RuntimeException) { unavailable() }
    }

    companion object {
        private const val PREFS = "tv_home_channel"
        private const val CHANNEL_INTERNAL_ID = "hongguo-picks-v1"
        private const val CHANNEL_NAME = "红果精选"
        private const val SUPPRESSED_PREFIX = "suppressed_"
        private const val PROGRAM_ROW_PREFIX = "program_row_"
        private const val BROWSE_REQUEST_PREFIX = "browse_requested_"
        private const val PROGRAM_INTERNAL_ID_COLUMN = "internal_provider_id"
        private val PROVIDER_LOCK = Any()
        private val CHANNEL_COLUMNS = arrayOf(BaseColumns._ID, TvContractCompat.Channels.COLUMN_PACKAGE_NAME, TvContractCompat.Channels.COLUMN_INTERNAL_PROVIDER_ID)
        private val PROGRAM_COLUMNS = arrayOf(BaseColumns._ID, PROGRAM_INTERNAL_ID_COLUMN)

        fun defaultLaunchComponent(context: Context): ComponentName = context.packageManager.getLeanbackLaunchIntentForPackage(context.packageName)?.component
            ?: context.packageManager.getLaunchIntentForPackage(context.packageName)?.component
            ?: ComponentName(context.packageName, "rocks.aston.hongguotv.MainActivity")

        fun ensureDefaultChannel(context: Context, activityComponent: ComponentName = defaultLaunchComponent(context), requestBrowsable: Boolean = false): TvHomeChannelState = synchronized(PROVIDER_LOCK) {
            try {
                val id = findChannel(context) ?: createChannel(context, activityComponent) ?: return@synchronized unavailable()
                if (requestBrowsable) requestBrowsableOnce(context, id)
                TvHomeChannelState.Ready(id, null)
            } catch (_: RuntimeException) { unavailable() }
        }

        fun parseLaunchIntent(intent: Intent?): HomeProgramLaunch? {
            if (intent?.action != Intent.ACTION_VIEW) return null
            val uri = intent.data ?: return null
            if (uri.scheme != "hongguo" || uri.host != "play") return null
            return try {
                val id = uri.getQueryParameter("series_id")
                if (HomeChannelPolicy.validSeriesId(id)) HomeProgramLaunch(checkNotNull(id), HomeChannelPolicy.cleanText(uri.getQueryParameter("title"), 120)) else null
            } catch (_: RuntimeException) { null }
        }

        fun removeProgram(context: Context, intent: Intent) {
            val id = intent.getLongExtra(TvContractCompat.EXTRA_PREVIEW_PROGRAM_ID, -1)
            if (id <= 0) return
            synchronized(PROVIDER_LOCK) {
                val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val rowKey = PROGRAM_ROW_PREFIX + id
                val seriesId = preferences.getString(rowKey, "")
                if (HomeChannelPolicy.validSeriesId(seriesId)) preferences.edit().putBoolean(SUPPRESSED_PREFIX + seriesId, true).remove(rowKey).commit()
                try { context.contentResolver.delete(TvContractCompat.buildPreviewProgramUri(id), null, null) } catch (_: RuntimeException) { /* Unsupported launchers are optional. */ }
            }
        }

        private fun unavailable() = TvHomeChannelState.Unavailable(AppFailure(FailureKind.STORAGE, "TV launcher provider unavailable", stage = "tv_home"))

        private fun requestBrowsableOnce(context: Context, channelId: Long) {
            val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val key = BROWSE_REQUEST_PREFIX + channelId
            if (preferences.getBoolean(key, false)) return
            TvContractCompat.requestChannelBrowsable(context, channelId)
            preferences.edit().putBoolean(key, true).commit()
        }

        private fun findChannel(context: Context): Long? {
            context.contentResolver.query(TvContractCompat.Channels.CONTENT_URI, CHANNEL_COLUMNS, null, null, null)?.use { cursor ->
                val idColumn = cursor.getColumnIndexOrThrow(BaseColumns._ID)
                val packageColumn = cursor.getColumnIndexOrThrow(TvContractCompat.Channels.COLUMN_PACKAGE_NAME)
                val internalColumn = cursor.getColumnIndexOrThrow(TvContractCompat.Channels.COLUMN_INTERNAL_PROVIDER_ID)
                while (cursor.moveToNext()) if (context.packageName == cursor.getString(packageColumn) && CHANNEL_INTERNAL_ID == cursor.getString(internalColumn)) return cursor.getLong(idColumn)
                return null
            }
            // An unknown provider result must not create duplicate channels.
            throw IllegalStateException("TV launcher provider unavailable")
        }

        private fun createChannel(context: Context, activityComponent: ComponentName): Long? {
            val appLink = Intent(Intent.ACTION_VIEW, Uri.parse("hongguo://home")).setComponent(activityComponent)
            val values = ContentValues().apply {
                put(TvContractCompat.Channels.COLUMN_TYPE, TvContractCompat.Channels.TYPE_PREVIEW)
                put(TvContractCompat.Channels.COLUMN_DISPLAY_NAME, CHANNEL_NAME)
                put(TvContractCompat.Channels.COLUMN_APP_LINK_INTENT_URI, appLink.toUri(Intent.URI_INTENT_SCHEME))
                put(TvContractCompat.Channels.COLUMN_INTERNAL_PROVIDER_ID, CHANNEL_INTERNAL_ID)
            }
            val channelUri = context.contentResolver.insert(TvContractCompat.Channels.CONTENT_URI, values) ?: return null
            val id = ContentUris.parseId(channelUri)
            val logo = channelLogo(context)
            try { ChannelLogoUtils.storeChannelLogo(context, id, logo) } finally { logo.recycle() }
            return id
        }

        private fun readPrograms(context: Context, channelId: Long): Map<String, Long>? {
            val rows = linkedMapOf<String, Long>()
            context.contentResolver.query(TvContractCompat.buildPreviewProgramsUriForChannel(channelId), PROGRAM_COLUMNS, null, null, null)?.use { cursor ->
                val idColumn = cursor.getColumnIndexOrThrow(BaseColumns._ID)
                val internalColumn = cursor.getColumnIndexOrThrow(PROGRAM_INTERNAL_ID_COLUMN)
                while (cursor.moveToNext()) {
                    val id = cursor.getString(internalColumn)?.takeIf { it.startsWith("series:") }?.removePrefix("series:")
                    if (HomeChannelPolicy.validSeriesId(id)) rows[checkNotNull(id)] = cursor.getLong(idColumn)
                }
                return rows
            }
            return null
        }

        @SuppressLint("WrongConstant", "RestrictedApi")
        private fun programValues(activityComponent: ComponentName, channelId: Long, item: HomeChannelProgram): ContentValues {
            val uri = Uri.parse("hongguo://play").buildUpon().appendQueryParameter("series_id", item.seriesId).appendQueryParameter("title", item.title).build()
            return PreviewProgram.Builder().setChannelId(channelId).setType(4)
                .setTitle(item.title.ifEmpty { CHANNEL_NAME }).setDescription(item.description)
                .setPosterArtUri(Uri.parse(item.poster)).setPosterArtAspectRatio(4)
                .setIntent(Intent(Intent.ACTION_VIEW, uri).setComponent(activityComponent))
                .setInternalProviderId("series:${item.seriesId}").setBrowsable(true).build().toContentValues()
        }

        private fun channelLogo(context: Context): Bitmap {
            val size = (80 * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(80)
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap); canvas.drawColor(0xFFF35D7B.toInt())
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
            val triangle = Path().apply { moveTo(size * .39f, size * .28f); lineTo(size * .68f, size * .5f); lineTo(size * .39f, size * .72f); close() }
            canvas.drawPath(triangle, paint)
            return bitmap
        }
    }
}
