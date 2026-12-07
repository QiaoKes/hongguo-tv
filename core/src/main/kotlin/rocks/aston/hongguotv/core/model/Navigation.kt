package rocks.aston.hongguotv.core.model

/** Keys use content identity, never list indices, so paging and back navigation preserve focus. */
data class FocusKey(val destinationKey: String, val itemKey: String, val actionKey: String? = null)
data class NavigationOrigin(val destinationKey: String, val focus: FocusKey?, val scrollAnchorId: String? = null)
enum class PlayIntentKind { RESUME, EPISODE, FROM_START, RECOMMENDATION }
enum class DetailSection { EPISODES, SEASONS, REVIEWS, RELATED }

data class PlayIntent(
    val seriesId: String,
    val contentType: String = "1004",
    val kind: PlayIntentKind = PlayIntentKind.RESUME,
    val episodeIndex: Int? = null,
    val videoId: String? = null,
    val startPositionMs: Long? = null,
    val drama: Drama? = null,
    val origin: NavigationOrigin? = null,
)

sealed interface Destination {
    data class Home(val channel: RecommendationChannel = RecommendationChannel.RECOMMENDED) : Destination
    data object Discover : Destination
    data class Search(val query: String = "") : Destination
    data class Category(val query: CategoryQuery = CategoryQuery()) : Destination
    data class Ranks(val query: RankQuery = RankQuery()) : Destination
    data class NewSeries(val query: NewSeriesQuery = NewSeriesQuery()) : Destination
    data class Calendar(val query: CalendarQuery = CalendarQuery()) : Destination
    data object Radar : Destination
    data class Detail(val seriesId: String, val contentType: String = "1004", val initialSection: DetailSection = DetailSection.EPISODES) : Destination
    data class ActorDetail(val actorId: String) : Destination
    data class Library(val kind: LibraryKind) : Destination
    data object Notifications : Destination
    data object Statistics : Destination
    data object Account : Destination
    data object Settings : Destination
    data class Player(val intent: PlayIntent) : Destination
}

sealed interface NavigationEffect {
    data class Open(val destination: Destination, val origin: NavigationOrigin? = null) : NavigationEffect
    data class Play(val intent: PlayIntent) : NavigationEffect
    data object Back : NavigationEffect
    data class RestoreFocus(val key: FocusKey) : NavigationEffect
    data object OpenInstallPermission : NavigationEffect
    data class ChooseApkSaveDestination(val suggestedName: String) : NavigationEffect
}

/** The app implements routing; features never import sibling feature implementations. */
interface Navigator {
    fun open(destination: Destination, origin: NavigationOrigin? = null)
    fun play(intent: PlayIntent)
    fun back()
    fun restoreFocus(key: FocusKey)
    fun openInstallPermission()
    fun chooseApkSaveDestination(suggestedName: String)
}
