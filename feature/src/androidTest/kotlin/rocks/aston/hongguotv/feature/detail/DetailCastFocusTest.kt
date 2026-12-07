package rocks.aston.hongguotv.feature.detail

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import rocks.aston.hongguotv.core.designsystem.*
import rocks.aston.hongguotv.core.model.*
import java.lang.reflect.Proxy

@OptIn(ExperimentalTestApi::class)
class DetailCastFocusTest {
    @get:Rule val compose = createComposeRule()

    @Test fun fourthColumnAndSixthActorReturnKeepTheirExactRemoteTarget() {
        lateinit var registry: TvFocusRegistry
        var covered by mutableStateOf(false)
        val activated = mutableListOf<Pair<String, String>>()
        val actors = (1..12).map { Actor("actor-$it", "Actor $it") }
        compose.setContent {
            HongguoTheme(referenceViewportWidth = 960) {
                registry = rememberTvFocusRegistry()
                val holder = rememberSaveableStateHolder()
                CompositionLocalProvider(LocalTvFocusRegistry provides registry) {
                    if (!covered) holder.SaveableStateProvider("detail:series") {
                        Box(Modifier.size(tvDp(700), tvDp(240))) {
                            AllCastGrid(actors, { actor, origin -> activated += actor.id to origin; covered = true })
                        }
                    }
                }
            }
        }
        val first = compose.onNode(hasText("Actor 1") and isFocusable()).fetchSemanticsNode().boundsInRoot
        val fourth = compose.onNode(hasText("Actor 4") and isFocusable()).fetchSemanticsNode().boundsInRoot
        val fifth = compose.onNode(hasText("Actor 5") and isFocusable()).fetchSemanticsNode().boundsInRoot
        assertEquals(first.top, fourth.top, 1f)
        assertTrue(fourth.left > first.left)
        assertTrue(fifth.top > first.bottom)
        compose.runOnIdle { registry.request("detail-cast-actor:actor-6") }
        compose.onNode(hasText("Actor 6") and isFocusable()).assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(listOf("actor-6" to "detail-cast-actor:actor-6"), activated)
            covered = false
            registry.request("detail-cast-actor:actor-6")
        }
        compose.onNode(hasText("Actor 6") and isFocusable()).assertIsFocused().performKeyInput { pressKey(Key.DirectionLeft) }
        compose.onNode(hasText("Actor 5") and isFocusable()).assertIsFocused()
    }

    @Test fun sameSeriesOpenedFromActorReturnsToTheOriginalCastAndSeasons() {
        val fixture = DetailFixture()
        try {
            compose.setContent { fixture.Content() }
            activate(fixture, "test-search:result", hasText("Search result"))
            compose.waitUntil { fixture.vm.state.value.detail != null }
            activate(fixture, "detail-tab:SEASONS", hasText("系列剧"))
            compose.runOnIdle { assertEquals(DetailTab.SEASONS, fixture.vm.state.value.tab) }
            activate(fixture, "detail:all-cast", hasText("全部 12 位"))
            activate(fixture, "detail-cast-actor:actor-6", hasText("Actor 6"))
            compose.onNodeWithText("Open same series").assertExists()
            activate(fixture, "test-actor:series", hasText("Open same series"))
            compose.waitUntil { fixture.vm.state.value.tab == DetailTab.RELATED && fixture.vm.state.value.detail != null }
            compose.runOnIdle { assertTrue(!fixture.vm.state.value.castOpen) }
            activate(fixture, "detail-tab:REVIEWS", hasText("剧评"))
            activate(fixture, "detail:close", hasContentDescription("关闭"))
            compose.onNodeWithText("Back to detail").assertExists()
            activate(fixture, "test-actor:back", hasText("Back to detail"))
            compose.waitForIdle()
            compose.onNode(hasText("Actor 6") and isFocusable()).assertIsFocused()
            compose.runOnIdle {
                assertTrue(fixture.vm.state.value.castOpen)
                assertEquals(DetailTab.SEASONS, fixture.vm.state.value.tab)
                assertEquals(2, fixture.reads)
            }
        } finally { compose.runOnIdle { fixture.store.clear() } }
    }

    @Test fun headerActorReturnKeepsActorFocusWhileEpisodesRemainVisible() {
        val fixture = DetailFixture()
        try {
            compose.setContent { fixture.Content() }
            activate(fixture, "test-search:result", hasText("Search result"))
            compose.waitUntil { fixture.vm.state.value.detail != null }
            activate(fixture, "detail-actor:actor-2", hasText("Actor 2"))
            activate(fixture, "test-actor:back", hasText("Back to detail"))
            compose.waitForIdle()
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            compose.onNode(hasText("Actor 2") and isFocusable()).assertIsFocused()
            compose.runOnIdle {
                assertEquals(DetailTab.EPISODES, fixture.vm.state.value.tab)
                assertTrue(!fixture.vm.state.value.castOpen)
                assertEquals(1, fixture.reads)
            }
        } finally { compose.runOnIdle { fixture.store.clear() } }
    }

    @Test fun fiveActorsKeepTheirHeaderActionsWithoutAnExtraAllCastEntryAndUseBusinessEpisodeTotal() {
        val fixture = DetailFixture(actorCount = 5)
        try {
            compose.setContent { fixture.Content() }
            activate(fixture, "test-search:result", hasText("Search result"))
            compose.waitUntil { fixture.vm.state.value.detail != null }
            compose.onNode(hasText("Actor 5") and isFocusable()).assertExists()
            compose.onNodeWithText("全部 5 位").assertDoesNotExist()
            compose.onNodeWithText("全部演员").assertDoesNotExist()
            compose.onNodeWithText("当前第1集 · 共30集").assertExists()
        } finally { compose.runOnIdle { fixture.store.clear() } }
    }

    private fun activate(fixture: DetailFixture, focusKey: String, target: SemanticsMatcher) {
        compose.runOnIdle { fixture.registry.request(focusKey) }
        // A native Dialog has its own focus owner; the covered window retains its
        // last focused node. Inject only into the requested control's test root.
        compose.onNode(target and isFocusable()).assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
    }

    /** Real Route/VM with isolated repositories; only the parent navigation host is modeled. */
    private inner class DetailFixture(private val actorCount: Int = 12) {
        val store = ViewModelStore()
        private val context = RequestContext("owner", 1)
        private val account = MutableStateFlow(AccountState(context))
        private val library = MutableStateFlow(LibraryState(context))
        lateinit var registry: TvFocusRegistry
        var reads = 0
        private var layer by mutableIntStateOf(0) // Search, first A, actor, nested A.
        private var resumeOriginal by mutableStateOf(false)
        private var actorOrigin: NavigationOrigin? = null
        val vm = DetailViewModel(
            object : SeriesRepository {
                override suspend fun detail(context: RequestContext, seriesId: String, contentType: String): SeriesDetail {
                    reads++
                    return SeriesDetail(Drama(seriesId, "Same series", episodeCount = 30), listOf(Episode(1, "video-1")), actors = (1..actorCount).map { Actor("actor-$it", "Actor $it") })
                }
                override suspend fun seasons(context: RequestContext, seriesId: String) = emptyList<SeriesSeason>()
                override suspend fun nextSeason(context: RequestContext, seriesId: String): SeriesSeason? = null
                override suspend fun continuation(context: RequestContext, seriesId: String) = SeasonContinuation(null, null, SeasonContinuationSource.NO_RELATION, complete = false, allowRecommendationAdvance = false)
            },
            stub<LibraryRepository> { name, _ -> when (name) { "getState" -> library; "progress" -> null; else -> error(name) } },
            stub<AccountRepository> { name, _ -> if (name == "getState") account else error(name) },
            stub<Navigator> { name, args ->
                val arguments = requireNotNull(args)
                if (name != "open" || arguments[0] !is Destination.ActorDetail) error("Unexpected navigation $name")
                actorOrigin = arguments[1] as NavigationOrigin
                layer = 2
                Unit
            },
        ).also { store.put("detail", it) }

        @Composable
        fun Content() {
            HongguoTheme(referenceViewportWidth = 960) {
                registry = rememberTvFocusRegistry()
                val holder = rememberSaveableStateHolder()
                CompositionLocalProvider(LocalTvFocusRegistry provides registry) {
                    when (layer) {
                        0 -> TvButton("Search result", { layer = 1 }, focusKey = "test-search:result")
                        2 -> Column {
                            TvButton("Open same series", { layer = 3 }, focusKey = "test-actor:series")
                            TvButton("Back to detail", { resumeOriginal = true; layer = 1 }, focusKey = "test-actor:back")
                        }
                        else -> {
                            val id = if (layer == 1) 11L else 33L
                            holder.SaveableStateProvider("detail:$id") {
                                DetailRoute(vm, "a", onDismiss = { layer = if (layer == 3) 2 else 0 }, modifier = Modifier.size(tvDp(860), tvDp(440)), initialSection = if (id == 33L) DetailSection.RELATED else DetailSection.EPISODES, resumePresentation = id == 11L && resumeOriginal, presentationId = id)
                            }
                        }
                    }
                    LaunchedEffect(layer, resumeOriginal) {
                        if (layer == 1 && resumeOriginal) actorOrigin?.focus?.actionKey?.let(registry::request)
                    }
                }
            }
        }
    }

    private inline fun <reified T> stub(crossinline call: (String, Array<out Any?>?) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args -> call(method.name, args) } as T
}
