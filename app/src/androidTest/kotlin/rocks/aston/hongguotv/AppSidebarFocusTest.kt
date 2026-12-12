package rocks.aston.hongguotv

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import rocks.aston.hongguotv.core.designsystem.HongguoTheme
import rocks.aston.hongguotv.core.designsystem.LocalTvFocusRegistry
import rocks.aston.hongguotv.core.designsystem.TvFocusRegistry
import rocks.aston.hongguotv.core.designsystem.TvButton
import rocks.aston.hongguotv.core.designsystem.rememberTvFocusRegistry
import rocks.aston.hongguotv.core.model.Destination
import rocks.aston.hongguotv.core.model.Drama
import rocks.aston.hongguotv.core.model.LibraryEntry
import rocks.aston.hongguotv.core.model.SidebarMode
import rocks.aston.hongguotv.core.model.StartupPage

/** The rail retains the old nearest-edge scroll instead of the TV catalog pivot. */
@OptIn(ExperimentalTestApi::class)
class AppSidebarFocusTest {
    @get:Rule val compose = createComposeRule()

    @Test fun expandedRailKeepsVisibleItemsStillAndRevealsItsEnds() = verifyRail(SidebarMode.EXPANDED)
    @Test fun iconRailKeepsVisibleItemsStillAndRevealsItsEnds() = verifyRail(SidebarMode.ICONS)
    @Test fun historyStartupRevealsAndFocusesHistoryBeforeTheFirstRemoteKey() = verifyStartup(StartupPage.HISTORY, "历史")
    @Test fun favoritesStartupRevealsAndFocusesFavoritesBeforeTheFirstRemoteKey() = verifyStartup(StartupPage.FAVORITES, "收藏")
    @Test fun activityPrestartedHistoryIsVisibleBeforeTheFirstRemoteKey() = verifyStartup(StartupPage.HISTORY, "历史", startBeforeContent = true)
    @Test fun activityPrestartedFavoritesIsVisibleBeforeTheFirstRemoteKey() = verifyStartup(StartupPage.FAVORITES, "收藏", startBeforeContent = true)

    private fun verifyStartup(page: StartupPage, label: String, startBeforeContent: Boolean = false) {
        val navigation = AppNavigation()
        if (startBeforeContent) navigation.start(page)
        var contentEntries = 0
        compose.setContent {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val density = Density(constraints.maxHeight / 540f, fontScale = 1f)
                CompositionLocalProvider(LocalDensity provides density) {
                    HongguoTheme(referenceViewportWidth = 960) {
                        val registry = rememberTvFocusRegistry()
                        val nav by navigation.state.collectAsState()
                        CompositionLocalProvider(LocalTvFocusRegistry provides registry) {
                            LaunchedEffect(Unit) { navigation.start(page) }
                            // The production root consumes the same deferred stable focus request.
                            LaunchedEffect(nav.restoreFocus) {
                                nav.restoreFocus?.let { key ->
                                    registry.request(key.actionKey ?: "${key.destinationKey}:${key.itemKey}")
                                    navigation.focusRestored()
                                }
                            }
                            Row(Modifier.width(960.dp).height(540.dp)) {
                                AppSidebar(nav.destination, SidebarMode.EXPANDED, false, false,
                                    LibraryEntry(Drama("100", "继续观看的短剧"), episode = 2, positionMs = 70_000),
                                    onNavigate = navigation::selectSidebar, onResume = {}, onPlayerFocus = {
                                        contentEntries++
                                        registry.request("startup-content:entry")
                                    })
                                TvButton("startup content", {}, Modifier.width(180.dp).height(54.dp),
                                    focusKey = "startup-content:entry")
                            }
                        }
                    }
                }
            }
        }
        item(label).assertIsFocused().assertIsSelected().assertIsDisplayed()
        item("推荐").assertIsNotFocused()
        compose.runOnIdle { assertNull(navigation.state.value.restoreFocus) }
        item(label).performKeyInput { pressKey(Key.DirectionRight) }
        val content = compose.onNode(hasText("startup content") and isFocusable())
        content.assertIsFocused()
        compose.runOnIdle {
            assertEquals("The first remote key must enter content from the startup selection", 1, contentEntries)
            navigation.start(StartupPage.RECOMMENDED)
        }
        content.assertIsFocused()
        item(label).assertIsSelected().assertIsDisplayed()
    }

    private fun verifyRail(mode: SidebarMode) {
        lateinit var registry: TvFocusRegistry
        compose.setContent {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                // Match the baseline 960x540 TV viewport on either physical output resolution.
                val density = Density(constraints.maxHeight / 540f, fontScale = 1f)
                CompositionLocalProvider(LocalDensity provides density) {
                    HongguoTheme(referenceViewportWidth = 960) {
                        registry = rememberTvFocusRegistry()
                        CompositionLocalProvider(LocalTvFocusRegistry provides registry) {
                            Box(Modifier.width(200.dp).height(540.dp)) {
                                AppSidebar(Destination.Search(), mode, false, false,
                                    LibraryEntry(Drama("100", "继续观看的短剧"), episode = 2, positionMs = 70_000),
                                    onNavigate = {}, onResume = {}, onPlayerFocus = {})
                            }
                        }
                    }
                }
            }
        }
        compose.runOnIdle { registry.request("rail:home") }
        item("推荐").assertIsFocused().assertIsDisplayed()
        val initialTop = item("推荐").getUnclippedBoundsInRoot().top.value
        step("推荐", Key.DirectionDown, "找剧")
        step("找剧", Key.DirectionDown, "排行榜")
        assertEquals("Moving among fully visible items must not push the first item away", initialTop,
            item("推荐").getUnclippedBoundsInRoot().top.value, .5f)
        item("推荐").assertIsDisplayed()

        val tail = listOf("排行榜", "新剧", "历史", "收藏", "追更")
        tail.zipWithNext().forEach { (from, to) -> step(from, Key.DirectionDown, to) }
        item("追更").assertIsDisplayed()
        val head = listOf("追更", "收藏", "历史", "新剧", "排行榜", "找剧", "推荐")
        head.zipWithNext().forEach { (from, to) -> step(from, Key.DirectionUp, to) }
        item("推荐").assertIsDisplayed()
        step("推荐", Key.DirectionUp, "设置")
        step("设置", Key.DirectionDown, "推荐")
        item("推荐").assertIsDisplayed()
        item("推荐").performKeyInput {
            pressKey(Key.DirectionDown)
            pressKey(Key.DirectionDown)
            pressKey(Key.DirectionUp)
        }
        item("找剧").assertIsFocused().assertIsDisplayed()
        step("找剧", Key.DirectionUp, "推荐")
    }

    private fun item(label: String) = compose.onNode((hasText(label) or hasContentDescription(label)) and isFocusable())
    private fun step(from: String, direction: Key, to: String) {
        item(from).assertIsFocused().performKeyInput { pressKey(direction) }
        item(to).assertIsFocused().assertIsDisplayed()
    }
}
