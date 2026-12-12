package rocks.aston.hongguotv.core.model

import kotlinx.coroutines.flow.StateFlow

enum class AppLocale(val languageTag: String) { SIMPLIFIED_CHINESE("zh-CN"), TRADITIONAL_CHINESE("zh-TW"), JAPANESE("ja-JP") }
enum class SidebarMode { EXPANDED, ICONS }
enum class StartupPage { RECOMMENDED, RANKS, NEW_SERIES, HISTORY, FAVORITES }
enum class RecommendationDirection { ALL, LANDSCAPE, PORTRAIT }
enum class DanmakuRegion { FULL, HALF, QUARTER }
enum class PortraitBackground { BLACK, BLUR }
enum class PrefetchMode { DISABLED, PARTIAL, FULL }
enum class DecodeMode { AUTO, SOFTWARE }

data class DanmakuPreferences(
    val enabled: Boolean = false,
    val region: DanmakuRegion = DanmakuRegion.FULL,
    val textScalePercent: Int = 100,
)

data class PlaybackPreferences(
    val speed: Double = 1.0,
    val quality: String? = null,
    val decodeMode: DecodeMode = DecodeMode.AUTO,
    val prefetch: PrefetchMode = PrefetchMode.FULL,
    val portraitBackground: PortraitBackground = PortraitBackground.BLACK,
    val danmaku: DanmakuPreferences = DanmakuPreferences(),
    val menuHint: Boolean = true,
)

data class AppPreferences(
    val locale: AppLocale = AppLocale.SIMPLIFIED_CHINESE,
    val sidebar: SidebarMode = SidebarMode.EXPANDED,
    val startupPage: StartupPage = StartupPage.RECOMMENDED,
    val autoCinema: Boolean = true,
    val recommendationAutoCinema: Boolean = false,
    val recommendationDirection: RecommendationDirection = RecommendationDirection.ALL,
    val playback: PlaybackPreferences = PlaybackPreferences(),
    val countryCode: String = "+86",
    val lastAutomaticRecommendationSeriesId: String? = null,
    val highResolutionUi: Boolean = true,
)

/** Narrow changes avoid lost updates when independent screens edit different settings. */
sealed interface PreferenceChange {
    data class Locale(val value: AppLocale) : PreferenceChange
    data class Sidebar(val value: SidebarMode) : PreferenceChange
    data class Startup(val value: StartupPage) : PreferenceChange
    data class AutoCinema(val enabled: Boolean) : PreferenceChange
    data class RecommendationAutoCinema(val enabled: Boolean) : PreferenceChange
    data class Direction(val value: RecommendationDirection) : PreferenceChange
    data class Speed(val value: Double) : PreferenceChange
    data class Quality(val value: String?) : PreferenceChange
    data class Decode(val value: DecodeMode) : PreferenceChange
    data class Prefetch(val value: PrefetchMode) : PreferenceChange
    data class Portrait(val value: PortraitBackground) : PreferenceChange
    data class DanmakuEnabled(val enabled: Boolean) : PreferenceChange
    data class DanmakuArea(val value: DanmakuRegion) : PreferenceChange
    data class DanmakuTextScale(val percent: Int) : PreferenceChange
    data class PlaybackMenuHint(val enabled: Boolean) : PreferenceChange
    data class CountryCode(val value: String) : PreferenceChange
    data class LastAutomaticRecommendation(val seriesId: String?) : PreferenceChange
    data class HighResolutionUi(val enabled: Boolean) : PreferenceChange
}

data class MigrationReport(
    val complete: Boolean,
    val importedStores: Set<String>,
    val warnings: List<AppFailure> = emptyList(),
)

interface SettingsRepository {
    val preferences: StateFlow<AppPreferences>
    val searchHistory: StateFlow<List<String>>
    suspend fun initialize(): MigrationReport
    suspend fun update(change: PreferenceChange)
    suspend fun recordSearch(query: String)
    suspend fun removeSearch(query: String)
    suspend fun clearSearchHistory()
    suspend fun markAnnouncementRead(id: String)
    suspend fun isAnnouncementRead(id: String): Boolean
}
