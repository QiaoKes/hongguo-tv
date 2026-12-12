package rocks.aston.hongguotv.feature.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import rocks.aston.hongguotv.core.designsystem.HongguoTheme
import rocks.aston.hongguotv.core.designsystem.LocalTvFocusRegistry
import rocks.aston.hongguotv.core.designsystem.TvButton
import rocks.aston.hongguotv.core.designsystem.TvFocusRegistry
import rocks.aston.hongguotv.core.designsystem.rememberTvFocusRegistry
import rocks.aston.hongguotv.core.designsystem.tvDp
import rocks.aston.hongguotv.core.model.RecommendationChannel
import rocks.aston.hongguotv.core.model.RequestContext

/** Remote-key scenarios; execution requires an Android 14+ device or emulator. */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
class HomeChannelFocusTest {
    @get:Rule val compose = createComposeRule()

    @Test fun selectionAndFocusStaySeparateAndDownReturnsToTheFeed() {
        lateinit var registry: TvFocusRegistry
        var sidebarEntries = 0
        var refreshes = 0
        compose.setContent {
            HongguoTheme(referenceViewportWidth = 1280) {
                registry = rememberTvFocusRegistry()
                CompositionLocalProvider(LocalTvFocusRegistry provides registry) {
                    Box {
                        HomeChannelBar(
                            state = HomeUiState(RequestContext("", 1), RecommendationChannel.RECOMMENDED),
                            onChannel = {}, onRefresh = { refreshes++ },
                            onSidebarFocus = { sidebarEntries++ },
                            onFeedFocus = { registry.request("player:media") },
                        )
                        TvButton("feed", {}, Modifier.padding(top = tvDp(100)), focusKey = "player:media")
                    }
                }
            }
        }
        compose.runOnIdle { registry.request("home-channel:RECOMMENDED") }
        val recommended = compose.onNode(hasText("推荐") and isFocusable())
        recommended.assertIsFocused().assertIsSelected()
        recommended.performKeyInput { pressKey(Key.DirectionLeft) }
        val real = compose.onNode(hasText("真人剧") and isFocusable())
        real.assertIsFocused().assertIsNotSelected()
        recommended.assertIsSelected()
        real.performKeyInput { pressKey(Key.DirectionUp) }
        compose.runOnIdle { assertEquals(1, sidebarEntries) }
        real.performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNode(hasText("feed") and isFocusable()).assertIsFocused()
        compose.runOnIdle { registry.request("home-channel:RECOMMENDED") }
        recommended.assertIsFocused()
        compose.runOnIdle { registry.request("home-channel:FOLLOWING") }
        compose.onNode(hasText("关注") and isFocusable()).performKeyInput { pressKey(Key.DirectionLeft) }
        compose.runOnIdle { assertEquals(2, sidebarEntries); registry.request("home-channel:refresh") }
        val refresh = compose.onNode(hasText("换一批") and isFocusable())
        refresh.performKeyInput { pressKey(Key.DirectionRight) }
        refresh.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(1, refreshes) }
    }
}
