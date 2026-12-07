package rocks.aston.hongguotv.feature.detail

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import java.lang.reflect.Proxy
import kotlin.math.min
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import rocks.aston.hongguotv.core.designsystem.*
import rocks.aston.hongguotv.core.model.*

/** Actual routes under the same max-only overlay contract used by AppRoot. */
@OptIn(ExperimentalTestApi::class)
class DetailNaturalHeightTest {
    @get:Rule val compose = createComposeRule()

    @Test fun oneReviewAndOneRelatedCardWrapWithinTheOverlayLimit() {
        val fixture = Fixture(reviewCount = 1, relatedCount = 1)
        try {
            compose.setContent { fixture.Content(initialSection = DetailSection.REVIEWS) }
            compose.waitUntil { fixture.detail.state.value.detail != null }
            assertShort(fixture)
            review("Author 1").assertIsDisplayed()
            compose.runOnIdle { fixture.detail.selectTab(DetailTab.RELATED) }
            compose.onNode(hasText("Related 1") and isFocusable()).assertIsDisplayed()
            assertShort(fixture)
        } finally { compose.runOnIdle { fixture.store.clear() } }
    }

    @Test fun emptyReviewsAndRelatedKeepTheirNaturalMessages() {
        val fixture = Fixture()
        try {
            compose.setContent { fixture.Content(initialSection = DetailSection.REVIEWS) }
            compose.waitUntil { fixture.detail.state.value.detail != null }
            compose.onNodeWithText("暂无剧评。").assertExists()
            assertShort(fixture)
            compose.runOnIdle { fixture.detail.selectTab(DetailTab.RELATED) }
            assertShort(fixture)
        } finally { compose.runOnIdle { fixture.store.clear() } }
    }

    @Test fun manyReviewsScrollAndLargeRelatedResultsRemainLazy() {
        val fixture = Fixture(reviewCount = 30, relatedCount = 60)
        try {
            compose.setContent { fixture.Content(initialSection = DetailSection.REVIEWS) }
            compose.waitUntil { fixture.detail.state.value.detail != null }
            compose.runOnIdle { fixture.registry.request("detail-review:review-1") }
            review("Author 1").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
            review("Author 2").assertIsFocused()
            review("Author 30").performScrollTo().assertIsDisplayed()
            compose.runOnIdle { fixture.detail.selectTab(DetailTab.RELATED) }
            compose.onNode(hasText("Related 60") and isFocusable()).assertDoesNotExist()
            compose.onNode(hasScrollToIndexAction()).performScrollToIndex(59)
            compose.onNode(hasText("Related 60") and isFocusable()).assertIsDisplayed()
            assertBounded(fixture)
        } finally { compose.runOnIdle { fixture.store.clear() } }
    }

    @Test fun oneActorWorkWrapsWhileItsRemoteTargetStillActivates() {
        val fixture = Fixture(workCount = 1)
        try {
            compose.setContent { fixture.Content(actor = true) }
            compose.waitUntil { fixture.actor.state.value.works.size == 1 }
            assertShort(fixture)
            compose.onNodeWithText("共 1 部作品").assertExists()
            compose.runOnIdle { fixture.registry.request("actor-result:work-1") }
            compose.onNode(hasText("Work 1") and isFocusable()).assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.runOnIdle { assertEquals(listOf("work-1"), fixture.played) }
        } finally { compose.runOnIdle { fixture.store.clear() } }
    }

    @Test fun twoHundredFortyNineActorWorksKeepLazyScrolling() {
        val fixture = Fixture(workCount = 249)
        try {
            compose.setContent { fixture.Content(actor = true) }
            compose.waitUntil { fixture.actor.state.value.works.size == 249 }
            compose.onNode(hasText("Work 249") and isFocusable()).assertDoesNotExist()
            compose.onNode(hasScrollToIndexAction()).performScrollToIndex(248)
            compose.onNode(hasText("Work 249") and isFocusable()).assertIsDisplayed()
            compose.runOnIdle { fixture.registry.request("actor-result:work-249") }
            compose.onNode(hasText("Work 249") and isFocusable()).assertIsFocused()
            assertBounded(fixture)
        } finally { compose.runOnIdle { fixture.store.clear() } }
    }

    @Test fun episodesAndSeasonsKeepTheLegacyBoundedPanelHeight() {
        val fixture = Fixture()
        try {
            compose.setContent { fixture.Content() }
            compose.waitUntil { fixture.detail.state.value.detail != null }
            assertLegacyPanelHeight(fixture)
            compose.runOnIdle { fixture.detail.selectTab(DetailTab.SEASONS) }
            compose.waitUntil { fixture.detail.state.value.seasonsLoaded }
            assertLegacyPanelHeight(fixture)
        } finally { compose.runOnIdle { fixture.store.clear() } }
    }

    @Test fun drawerRemainsFullHeightWithOnlyOneEpisode() {
        val fixture = Fixture()
        try {
            compose.setContent { fixture.Content(drawer = true) }
            compose.waitUntil { fixture.detail.state.value.detail != null }
            val stage = compose.onNodeWithTag("stage").fetchSemanticsNode().boundsInRoot
            val frame = compose.onNodeWithTag("frame").fetchSemanticsNode().boundsInRoot
            assertEquals(stage.height, frame.height, 2f)
            assertTrue(compose.onNode(hasScrollToIndexAction()).fetchSemanticsNode().boundsInRoot.height <= fixture.legacyPanelLimitPx + 2f)
        } finally { compose.runOnIdle { fixture.store.clear() } }
    }

    private fun review(author: String): SemanticsNodeInteraction {
        val target = compose.onNode(hasText(author) and isFocusable())
        try { target.fetchSemanticsNode() } catch (error: AssertionError) {
            throw AssertionError("Review target missing: $author\n${compose.onRoot().printToString()}", error)
        }
        return target
    }

    private fun assertShort(fixture: Fixture) {
        compose.waitForIdle()
        val frame = compose.onNodeWithTag("frame").fetchSemanticsNode().boundsInRoot
        assertTrue("Small content must wrap below the 88% maximum", frame.height < fixture.overlayLimitPx - 2f)
    }

    private fun assertBounded(fixture: Fixture) {
        val frame = compose.onNodeWithTag("frame").fetchSemanticsNode().boundsInRoot
        assertTrue(frame.height <= fixture.overlayLimitPx + 2f)
    }

    private fun assertLegacyPanelHeight(fixture: Fixture) {
        compose.waitForIdle()
        val frame = compose.onNodeWithTag("frame").fetchSemanticsNode().boundsInRoot
        val panel = compose.onNode(hasScrollToIndexAction()).fetchSemanticsNode().boundsInRoot
        val available = fixture.overlayLimitPx - (panel.top - frame.top)
        assertEquals(min(fixture.legacyPanelLimitPx, available), panel.height, 3f)
        assertTrue("A single item must not shrink the fixed episode/season panel", panel.height > fixture.episodeCellHeightPx + 4f)
    }

    private inner class Fixture(reviewCount: Int = 0, relatedCount: Int = 0, workCount: Int = 0) {
        val store = ViewModelStore()
        private val context = RequestContext("owner", 1)
        private val accounts = MutableStateFlow(AccountState(context))
        private val library = MutableStateFlow(LibraryState(context))
        lateinit var registry: TvFocusRegistry
        var overlayLimitPx = 0f
        var legacyPanelLimitPx = 0f
        var episodeCellHeightPx = 0f
        val played = mutableListOf<String>()
        private val accountRepo = stub<AccountRepository> { name, _ -> if (name == "getState") accounts else error(name) }
        private val navigation = stub<Navigator> { name, args ->
            if (name != "play") error(name)
            played += (requireNotNull(args)[0] as PlayIntent).seriesId
            Unit
        }
        val detail = DetailViewModel(
            object : SeriesRepository {
                override suspend fun detail(context: RequestContext, seriesId: String, contentType: String) = SeriesDetail(
                    Drama(seriesId, "Series", episodeCount = 1), listOf(Episode(1, "video-1")),
                    reviews = (1..reviewCount).map { SeriesReview("review-$it", "Author $it", "Review $it") },
                    related = (1..relatedCount).map { Drama("related-$it", "Related $it") },
                )
                override suspend fun seasons(context: RequestContext, seriesId: String) = listOf(SeriesSeason(Drama("season-1", "Season 1"), playable = true))
                override suspend fun nextSeason(context: RequestContext, seriesId: String): SeriesSeason? = null
                override suspend fun continuation(context: RequestContext, seriesId: String) = SeasonContinuation(null, null, SeasonContinuationSource.NO_RELATION, complete = false, allowRecommendationAdvance = false)
            },
            stub<LibraryRepository> { name, _ -> when (name) { "getState" -> library; "progress" -> null; else -> error(name) } },
            accountRepo, navigation,
        ).also { store.put("detail", it) }
        val actor = ActorViewModel(
            stub<ActorRepository> { name, _ -> if (name == "works") ActorWorks(Actor("actor", "Actor"), Page((1..workCount).map { Drama("work-$it", "Work $it") })) else error(name) },
            accountRepo, navigation,
        ).also { store.put("actor", it) }

        @Composable fun Content(initialSection: DetailSection = DetailSection.EPISODES, actor: Boolean = false, drawer: Boolean = false) {
            HongguoTheme(referenceViewportWidth = 960) {
                registry = rememberTvFocusRegistry()
                CompositionLocalProvider(LocalTvFocusRegistry provides registry) {
                    BoxWithConstraints(Modifier.fillMaxSize().testTag("stage")) {
                        val density = LocalDensity.current
                        val maximum = maxHeight * .88f
                        overlayLimitPx = with(density) { maximum.toPx() }
                        legacyPanelLimitPx = with(density) { tvDp(minOf(550, (LocalConfiguration.current.screenHeightDp * .58f).toInt())).toPx() }
                        episodeCellHeightPx = with(density) { tvDp(38).toPx() }
                        val size = if (drawer) Modifier.width(tvDp(320)).fillMaxHeight() else Modifier.width(tvDp(600)).heightIn(max = maximum)
                        if (actor) ActorRoute(this@Fixture.actor, "actor", {}, size.testTag("frame"))
                        else DetailRoute(detail, "series", drawer = drawer, onDismiss = {}, modifier = size.testTag("frame"), initialSection = initialSection)
                    }
                }
            }
        }
    }

    private inline fun <reified T> stub(crossinline call: (String, Array<out Any?>?) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args -> call(method.name, args) } as T
}
