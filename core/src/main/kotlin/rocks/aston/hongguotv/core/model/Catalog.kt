package rocks.aston.hongguotv.core.model

/** Stable TV-facing content. IDs and display scores preserve upstream precision/meaning. */
data class Drama(
    val seriesId: String,
    val title: String,
    val cover: String = "",
    val coverFallback: String? = null,
    val intro: String = "",
    val score: String? = null,
    val playCount: Long? = null,
    val episodeCount: Int = 0,
    val accessibleEpisodeCount: Int? = null,
    val videoId: String? = null,
    val videoIds: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val rank: Int? = null,
    val rankBadge: String? = null,
    val heat: String? = null,
    val favoriteText: String? = null,
    val likeText: String? = null,
    val statusTags: List<String> = emptyList(),
    val episodes: List<Episode> = emptyList(),
    val seasonIndex: Int? = null,
    val multiSeason: Boolean = false,
    val reservationId: String? = null,
    val upcoming: Boolean = false,
    val reserved: Boolean = false,
    val publishAtMs: Long? = null,
    val publishText: String? = null,
    val actorId: String? = null,
    val metadataPending: Boolean = false,
    val contentType: String = "1004",
    val videoCategoryType: String? = null,
    val followingUpdate: Boolean = false,
    val followed: Boolean = false,
    val followCount: Long? = null,
    val updateFrequency: String? = null,
    val followUpdatedAtMs: Long? = null,
    val latestWatchedEpisode: Int? = null,
    val hasWatchedLatest: Boolean = false,
    val seriesStatus: String? = null,
    /** Null means the source did not state availability; false must stay distinct. */
    val playable: Boolean? = null,
)

data class Episode(
    val index: Int,
    val videoId: String,
    val title: String = "",
    val locked: Boolean = false,
    val lockedInferred: Boolean = false,
    /** Creator albums may map uploads to a different playback series identity. */
    val playbackSeriesId: String? = null,
    val contentType: String? = null,
)

data class Actor(val id: String, val name: String, val avatar: String? = null, val description: String? = null)

data class SeriesReview(
    val id: String,
    val author: String,
    val content: String,
    val avatar: String? = null,
    val rating: Int? = null,
    val likes: Long? = null,
    val replies: Long? = null,
    val createdAtMs: Long? = null,
)

data class SeriesDetail(
    val drama: Drama,
    val episodes: List<Episode>,
    val actors: List<Actor> = emptyList(),
    val reviews: List<SeriesReview> = emptyList(),
    val related: List<Drama> = emptyList(),
)

data class SeriesSeason(val drama: Drama, val playable: Boolean, val label: String = "", val subtitle: String = "")
data class ActorWorks(val actor: Actor, val works: Page<Drama>)

enum class RecommendationChannel(val wireId: String) {
    RECOMMENDED("16"), REAL("39"), COMIC("36"), FOLLOWING("45"),
}

data class FilterOption(val id: String, val label: String, val selected: Boolean = false)
data class FilterRow(val type: String, val label: String, val options: List<FilterOption>)

data class CategoryQuery(
    val path: String = "short_play",
    /** A present empty value means all, and must not be replaced with a default. */
    val filters: Map<String, String> = emptyMap(),
    val includeSelectors: Boolean = true,
)

data class RankQuery(
    val rankId: String? = null,
    val subRankId: String? = null,
    val panelSelections: Map<String, String> = emptyMap(),
    val backgroundSelections: Map<String, String> = emptyMap(),
)

data class RankOption(
    val id: String,
    val label: String,
    val selected: Boolean = false,
    val children: List<RankOption> = emptyList(),
    val panels: List<FilterRow> = emptyList(),
    val backgrounds: List<FilterRow> = emptyList(),
)

enum class GenderFilter(val wireValue: String) { ALL("2"), MALE("1"), FEMALE("0") }
data class NewSeriesQuery(val gender: GenderFilter = GenderFilter.ALL)
data class CalendarQuery(val date: String? = null, val gender: GenderFilter = GenderFilter.ALL)
data class CalendarSchema(val dates: List<String>, val defaultDate: String?, val currentDate: String?)

data class CatalogPage(
    val page: Page<Drama>,
    val filters: List<FilterRow> = emptyList(),
    val ranks: List<RankOption> = emptyList(),
    val calendar: CalendarSchema? = null,
    val onlineTotal: Long? = null,
    val offlineTotal: Long? = null,
)

enum class SuggestionKind { KEYWORD, ACTOR, DRAMA }
data class SearchSuggestion(
    val key: String,
    val name: String,
    val kind: SuggestionKind,
    val actorId: String? = null,
    val description: String? = null,
    val drama: Drama? = null,
)

data class SearchHotItem(val drama: Drama, val position: Int? = null, val score: String? = null, val query: String? = null)
data class SearchHotBoard(val id: String, val items: List<SearchHotItem>)
data class SearchDiscovery(val guesses: List<SearchHotItem>, val boards: List<SearchHotBoard>)

enum class ContentKind { ALL, REAL, AI, COMIC, UNKNOWN }
enum class RadarRankKind { HOT, REAL, AI, COMIC }
data class RadarRankItem(
    val seriesId: String,
    val rank: Int,
    val title: String,
    val statusTags: List<String> = emptyList(),
    val delta: Int? = null,
    val badge: String? = null,
    val streak: Int? = null,
    val bestRank: Int? = null,
)

data class RadarRankBucket(val date: String, val previousDate: String?, val items: List<RadarRankItem>)
data class RadarGrowthItem(
    val seriesId: String,
    val title: String,
    val kind: ContentKind,
    val heat: Long,
    val favorites: Long,
    val likes: Long,
    val deltaHeat: Long,
    val deltaFavorites: Long,
    val deltaLikes: Long,
    val heatRate: Double,
    val gapDays: Int,
    val tags: List<String> = emptyList(),
    val score: Double? = null,
    val sevenDayHeat: Long? = null,
    val sevenDayFavorites: Long? = null,
)

data class RadarGrowth(val date: String, val previousDate: String?, val gapDays: Int, val items: List<RadarGrowthItem>)
data class RadarSnapshot(
    val ranks: Map<RadarRankKind, RadarRankBucket> = emptyMap(),
    val growth: RadarGrowth? = null,
    val ranksStale: Boolean = false,
    val growthStale: Boolean = false,
    val ranksFetchedAtMs: Long? = null,
    val growthFetchedAtMs: Long? = null,
)

interface CatalogRepository {
    suspend fun recommendations(context: RequestContext, channel: RecommendationChannel, cursor: PageCursor? = null): CatalogPage
    suspend fun categories(context: RequestContext, query: CategoryQuery, cursor: PageCursor? = null): CatalogPage
    suspend fun search(context: RequestContext, query: String, cursor: PageCursor? = null): CatalogPage
    suspend fun suggestions(context: RequestContext, query: String): List<SearchSuggestion>
    suspend fun searchDiscovery(context: RequestContext): SearchDiscovery
    suspend fun ranks(context: RequestContext, query: RankQuery, cursor: PageCursor? = null): CatalogPage
    suspend fun newSeries(context: RequestContext, query: NewSeriesQuery, cursor: PageCursor? = null): CatalogPage
    suspend fun calendar(context: RequestContext, query: CalendarQuery, cursor: PageCursor? = null): CatalogPage
    suspend fun radar(context: RequestContext, forceRefresh: Boolean = false): RadarSnapshot
    suspend fun radarCover(context: RequestContext, seriesId: String): String? = null
    suspend fun cachedRadar(context: RequestContext): RadarSnapshot? = null
}

enum class SeasonContinuationSource { PRIMARY_SELECTOR, RELATED_RELATION, NO_RELATION }
data class SeasonContinuation(
    val currentSeason: Int?,
    val next: SeriesSeason?,
    val source: SeasonContinuationSource,
    val complete: Boolean,
    val allowRecommendationAdvance: Boolean,
)

interface SeriesRepository {
    suspend fun detail(context: RequestContext, seriesId: String, contentType: String = "1004"): SeriesDetail
    suspend fun seasons(context: RequestContext, seriesId: String): List<SeriesSeason>
    suspend fun nextSeason(context: RequestContext, seriesId: String): SeriesSeason?
    suspend fun continuation(context: RequestContext, seriesId: String): SeasonContinuation
}

interface ActorRepository {
    suspend fun works(context: RequestContext, actorId: String, cursor: PageCursor? = null): ActorWorks
}
