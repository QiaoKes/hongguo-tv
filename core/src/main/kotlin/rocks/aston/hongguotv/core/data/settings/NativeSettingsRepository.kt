package rocks.aston.hongguotv.core.data.settings

import android.content.Context
import android.content.SharedPreferences
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import rocks.aston.hongguotv.core.data.storage.*
import rocks.aston.hongguotv.core.model.*

/** Keeps the existing playback SharedPreferences names, so upgrade is direct and reversible. */
class NativeSettingsRepository(
    context: Context,
    private val disk: AtomicJsonStore,
    private val migrate: suspend () -> MigrationReport,
    private val readDecode: () -> DecodeMode,
    private val writeDecode: suspend (DecodeMode) -> Unit,
) : SettingsRepository {
    private val prefs = context.getSharedPreferences("playback", Context.MODE_PRIVATE)
    private val gate = Mutex()
    private val mutablePreferences = MutableStateFlow(AppPreferences())
    override val preferences: StateFlow<AppPreferences> = mutablePreferences.asStateFlow()
    private val mutableHistory = MutableStateFlow<List<String>>(emptyList())
    override val searchHistory: StateFlow<List<String>> = mutableHistory.asStateFlow()

    override suspend fun initialize(): MigrationReport = gate.withLock {
        val report = migrate()
        mutablePreferences.value = withContext(Dispatchers.IO) { decode() }
        mutableHistory.value = history(disk.read("search-history.json") { buildJsonObject { put("items", JsonArray(emptyList())) } })
        report
    }

    override suspend fun update(change: PreferenceChange) = gate.withLock {
        currentCoroutineContext().ensureActive()
        val old = decode(); val p = old.playback
        if(change is PreferenceChange.Decode) {
            withContext(NonCancellable) {
                writeDecode(change.value)
                mutablePreferences.value = old.copy(playback = p.copy(decodeMode = change.value))
            }
            return@withLock
        }
        val next = when (change) {
            is PreferenceChange.Locale -> old.copy(locale = change.value)
            is PreferenceChange.Sidebar -> old.copy(sidebar = change.value)
            is PreferenceChange.Startup -> old.copy(startupPage = change.value)
            is PreferenceChange.AutoCinema -> old.copy(autoCinema = change.enabled)
            is PreferenceChange.RecommendationAutoCinema -> old.copy(recommendationAutoCinema = change.enabled)
            is PreferenceChange.Direction -> old.copy(recommendationDirection = change.value)
            is PreferenceChange.Speed -> { if (change.value !in speeds) invalid(); old.copy(playback = p.copy(speed = change.value)) }
            is PreferenceChange.Quality -> { if (change.value != null && !quality.matches(change.value)) invalid(); old.copy(playback = p.copy(quality = change.value)) }
            is PreferenceChange.Decode -> error("Decode change is handled by its native preference owner")
            is PreferenceChange.Prefetch -> old.copy(playback = p.copy(prefetch = change.value))
            is PreferenceChange.Portrait -> old.copy(playback = p.copy(portraitBackground = change.value))
            is PreferenceChange.DanmakuEnabled -> old.copy(playback = p.copy(danmaku = p.danmaku.copy(enabled = change.enabled)))
            is PreferenceChange.DanmakuArea -> old.copy(playback = p.copy(danmaku = p.danmaku.copy(region = change.value)))
            is PreferenceChange.DanmakuTextScale -> { if (change.percent !in sizes) invalid(); old.copy(playback = p.copy(danmaku = p.danmaku.copy(textScalePercent = change.percent))) }
            is PreferenceChange.PlaybackMenuHint -> old.copy(playback = p.copy(menuHint = change.enabled))
            is PreferenceChange.CountryCode -> { if (!Regex("\\+[0-9]{1,4}").matches(change.value)) invalid(); old.copy(countryCode = change.value) }
            is PreferenceChange.LastAutomaticRecommendation -> { if (change.seriesId != null && !validId(change.seriesId)) invalid(); old.copy(lastAutomaticRecommendationSeriesId = change.seriesId) }
            is PreferenceChange.HighResolutionUi -> old.copy(highResolutionUi = change.enabled)
        }
        withContext(Dispatchers.IO + NonCancellable) {
            // Preserve unrecognized settings fields until their owning platform adapter has consumed them.
            val saved = parseSettings().fields("speed" to JsonPrimitive(next.playback.speed), "volume" to JsonPrimitive(100),
                "quality" to JsonPrimitive(next.playback.quality.orEmpty()), "danmaku" to JsonPrimitive(next.playback.danmaku.enabled),
                "danmaku_region" to JsonPrimitive(when (next.playback.danmaku.region) { DanmakuRegion.FULL -> "current"; DanmakuRegion.HALF -> "half"; DanmakuRegion.QUARTER -> "quarter" }),
                "danmaku_size" to JsonPrimitive(next.playback.danmaku.textScalePercent), "prefetch_mode" to JsonPrimitive(when(next.playback.prefetch) { PrefetchMode.FULL -> "full"; PrefetchMode.PARTIAL -> "range"; PrefetchMode.DISABLED -> "disabled" }),
                "portrait_background" to JsonPrimitive(if(next.playback.portraitBackground == PortraitBackground.BLUR) "blur" else "black"))
            val editor = prefs.edit()
            when(change) {
                is PreferenceChange.Locale -> editor.putString("locale", next.locale.languageTag)
                is PreferenceChange.Sidebar -> editor.putString("sidebarDisplay", if(next.sidebar == SidebarMode.ICONS) "icons" else "expanded")
                is PreferenceChange.Startup -> editor.putString("startupPage", when(next.startupPage) { StartupPage.RECOMMENDED -> "recommend"; StartupPage.RANKS -> "rank"; StartupPage.NEW_SERIES -> "new"; StartupPage.HISTORY -> "history"; StartupPage.FAVORITES -> "favorites" })
                is PreferenceChange.AutoCinema -> editor.putString("autoCinema", if(next.autoCinema) "enabled" else "disabled")
                is PreferenceChange.RecommendationAutoCinema -> editor.putString("recommendationAutoCinema", if(next.recommendationAutoCinema) "enabled" else "disabled")
                is PreferenceChange.Direction -> editor.putString("recommendationDirection", next.recommendationDirection.name.lowercase())
                is PreferenceChange.PlaybackMenuHint -> editor.putString("playbackMenuHint", if(next.playback.menuHint) "unseen" else "seen")
                is PreferenceChange.CountryCode -> editor.putString("phoneCountryCode", next.countryCode)
                is PreferenceChange.LastAutomaticRecommendation -> editor.putString("lastAutoRecommendationSeries", next.lastAutomaticRecommendationSeriesId)
                is PreferenceChange.HighResolutionUi -> editor.putBoolean("highResolutionUi", next.highResolutionUi)
                else -> editor.putString("settings", saved.toString())
            }
            commit(editor)
            mutablePreferences.value = next
        }
    }

    override suspend fun recordSearch(query: String) { val value = normalizeSearch(query); mutateHistory { listOf(value) + it.filter { s -> s != value } } }
    override suspend fun removeSearch(query: String) { mutateHistory { it.filter { s -> s != query } } }
    override suspend fun clearSearchHistory() { mutateHistory { emptyList() } }
    private suspend fun mutateHistory(transform: (List<String>) -> List<String>) = gate.withLock {
        currentCoroutineContext().ensureActive()
        withContext(NonCancellable) {
            val saved = disk.update("search-history.json", { buildJsonObject { put("items", JsonArray(emptyList())) } }) { before -> before.fields("items" to JsonArray(transform(history(before)).take(10).map(::JsonPrimitive))) }
            mutableHistory.value = history(saved)
        }
    }
    override suspend fun markAnnouncementRead(id: String) { validAnnouncement(id); withContext(Dispatchers.IO) { commit(prefs.edit().putBoolean("announcementRead:$id", true)) } }
    override suspend fun isAnnouncementRead(id: String): Boolean { validAnnouncement(id); return prefs.getBoolean("announcementRead:$id", false) }

    private fun decode(): AppPreferences {
        val saved = parseSettings()
        val system = Locale.getDefault().language
        val locale = AppLocale.entries.firstOrNull { it.languageTag == prefs.getString("locale", null) } ?: if(system == "ja") AppLocale.JAPANESE else if(Locale.getDefault().script == "Hant" || Locale.getDefault().country in setOf("TW", "HK", "MO")) AppLocale.TRADITIONAL_CHINESE else AppLocale.SIMPLIFIED_CHINESE
        return AppPreferences(locale = locale,
            sidebar = if(prefs.getString("sidebarDisplay", "expanded") == "icons") SidebarMode.ICONS else SidebarMode.EXPANDED,
            startupPage = when(prefs.getString("startupPage", "recommend")) { "rank" -> StartupPage.RANKS; "new" -> StartupPage.NEW_SERIES; "history" -> StartupPage.HISTORY; "favorites" -> StartupPage.FAVORITES; else -> StartupPage.RECOMMENDED },
            autoCinema = prefs.getString("autoCinema", "enabled") != "disabled",
            recommendationAutoCinema = prefs.getString("recommendationAutoCinema", "disabled") == "enabled",
            recommendationDirection = when(prefs.getString("recommendationDirection", "all")) { "landscape" -> RecommendationDirection.LANDSCAPE; "portrait" -> RecommendationDirection.PORTRAIT; else -> RecommendationDirection.ALL },
            playback = PlaybackPreferences(saved.decimal("speed", 1.0).takeIf { it in speeds } ?: 1.0, saved.text("quality").takeIf { quality.matches(it) }, readDecode(),
                when(saved.text("prefetch_mode", "full")) { "range" -> PrefetchMode.PARTIAL; "disabled" -> PrefetchMode.DISABLED; else -> PrefetchMode.FULL },
                if(saved.text("portrait_background") == "blur") PortraitBackground.BLUR else PortraitBackground.BLACK,
                DanmakuPreferences(saved.flag("danmaku"), when(saved.text("danmaku_region")) { "half" -> DanmakuRegion.HALF; "quarter" -> DanmakuRegion.QUARTER; else -> DanmakuRegion.FULL }, saved.number("danmaku_size", 100).toInt().takeIf { it in sizes } ?: 100),
                prefs.getString("playbackMenuHint", "unseen") != "seen"),
            countryCode = prefs.getString("phoneCountryCode", "+86") ?: "+86",
            lastAutomaticRecommendationSeriesId = prefs.getString("lastAutoRecommendationSeries", null),
            highResolutionUi = prefs.getBoolean("highResolutionUi", true))
    }
    private fun parseSettings(): JsonObject = try { Json.parseToJsonElement(prefs.getString("settings", "{}") ?: "{}") as? JsonObject ?: JsonObject(emptyMap()) } catch (_: IllegalArgumentException) { JsonObject(emptyMap()) }
    private fun history(data: JsonObject): List<String> = data.array("items").mapNotNull { (it as? JsonPrimitive)?.content?.let { raw -> runCatching { normalizeSearch(raw) }.getOrNull() } }.distinct().take(10)
    private fun normalizeSearch(value: String): String {
        // Android uses ICU rather than the JDK's inline UNICODE_CHARACTER_CLASS
        // flag. Use the same portable Unicode separators as phone search input.
        val clean = value.split(searchWhitespace).filter(String::isNotEmpty).joinToString(" ")
        if(clean.isEmpty() || clean.length > 100 || clean.any(Char::isISOControl)) invalid()
        clean.forEachIndexed { index, c -> if((c.isHighSurrogate() && clean.getOrNull(index + 1)?.isLowSurrogate() != true) || (c.isLowSurrogate() && clean.getOrNull(index - 1)?.isHighSurrogate() != true)) invalid() }
        return clean
    }
    private fun validAnnouncement(id: String) { if(id.isBlank() || id.length > 512) invalid() }
    private fun commit(editor: SharedPreferences.Editor) { if(!editor.commit()) storageFailure("设置未保存") }
    private fun invalid(): Nothing = throw AppException(AppFailure(FailureKind.INVALID_INPUT, "设置或搜索内容无效"))
    companion object { private val speeds = setOf(.5, .75, 1.0, 1.25, 1.5, 2.0); private val sizes = setOf(100,125,150,175,200); private val quality = Regex("[1-9][0-9]{2,3}P"); private val searchWhitespace = Regex("[\\p{Z}\\s\\u0085]+") }
}
