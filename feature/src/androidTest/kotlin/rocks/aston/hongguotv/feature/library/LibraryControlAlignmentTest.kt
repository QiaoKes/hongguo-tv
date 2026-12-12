package rocks.aston.hongguotv.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import rocks.aston.hongguotv.core.designsystem.HongguoTheme
import rocks.aston.hongguotv.core.designsystem.LocalTvFocusRegistry
import rocks.aston.hongguotv.core.designsystem.TvFocusRegistry
import rocks.aston.hongguotv.core.designsystem.rememberTvFocusRegistry
import rocks.aston.hongguotv.core.model.RecommendationChannel
import rocks.aston.hongguotv.core.model.RequestContext
import rocks.aston.hongguotv.feature.home.HomeChannelBar
import rocks.aston.hongguotv.feature.home.HomeUiState

/** Measure the real control surfaces and their labels, including spare fixed/minimum width. */
class LibraryControlAlignmentTest {
    @get:Rule val compose = createComposeRule()

    @Test fun libraryControlsCenterTheirLabelsAndRetainNaturalWidths() = verifyLibrary(fontScale = 1f, selected = false)

    @Test fun selectedAndFocusedLibraryControlsCenterAtLargerFontScale() = verifyLibrary(fontScale = 1.2f, selected = true)

    @Test fun homeChannelsCenterTheirLabelsAndRetainNaturalWidths() = verifyHome(fontScale = 1f)

    @Test fun selectedAndFocusedHomeChannelsKeepCompleteLargerLabels() = verifyHome(fontScale = 1.2f)

    private fun verifyLibrary(fontScale: Float, selected: Boolean) {
        lateinit var registry: TvFocusRegistry
        var pixelsPerDp = 1f
        compose.setContent {
            val density = LocalDensity.current
            pixelsPerDp = density.density
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                HongguoTheme(referenceViewportWidth = 960) {
                    registry = rememberTvFocusRegistry()
                    CompositionLocalProvider(LocalTvFocusRegistry provides registry) {
                        Column(Modifier.width(500.dp).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                LibraryFilter("全部", selected, {}, "alignment:filter")
                                LibraryPillFilter("未上线", selected, {}, "alignment:reservation", reservation = true)
                                LibraryFilledAction("查看详情", {}, compact = true, focusKey = "alignment:detail")
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                LibraryToolbarButton("管理", {}, focusKey = "alignment:manage")
                                LibraryToolbarButton("清空", {}, enabled = false)
                                LibraryFilledAction("立即登录", {}, focusKey = "alignment:login")
                            }
                            Box(Modifier.width(220.dp)) {
                                LibraryRemoveButton({}, enabled = true, focusKey = "alignment:remove", onFocused = {})
                            }
                            LibraryTab("收藏", selected, {}, "alignment:tab")
                        }
                    }
                }
            }
        }
        listOf(
            "全部" to "alignment:filter", "未上线" to "alignment:reservation", "查看详情" to "alignment:detail",
            "管理" to "alignment:manage", "立即登录" to "alignment:login", "移除" to "alignment:remove",
        ).forEach { (label, key) ->
            assertCentered(label)
            compose.runOnIdle { registry.request(key) }
            button(label).assertIsFocused()
            assertCentered(label)
        }
        assertCentered("清空")
        val removeWidth = button("移除").fetchSemanticsNode().boundsInRoot.width
        assertEquals("The card-width remove action must keep its full width", 220f * pixelsPerDp, removeWidth, 1f)
        val manageWidth = button("管理").fetchSemanticsNode().boundsInRoot.width
        assertTrue("The toolbar action must retain its natural width", manageWidth < 130f * pixelsPerDp)
        val reservationWidth = button("未上线").fetchSemanticsNode().boundsInRoot.width
        assertTrue("Reservation minimum width was lost", reservationWidth >= 94f * pixelsPerDp - 1f)
        assertTrue("Reservation minimum width must not become the row width", reservationWidth < 140f * pixelsPerDp)
        compose.runOnIdle { registry.request("alignment:tab") }
        button("收藏").assertIsFocused()
        val tab = button("收藏").fetchSemanticsNode().boundsInRoot
        val tabLabel = compose.onNode(hasText("收藏") and !buttonRole, useUnmergedTree = true)
        val label = tabLabel.fetchSemanticsNode().boundsInRoot
        assertEquals("The heading tab label is not horizontally centered", tab.center.x, label.center.x, 1f)
        // Its three-dp underline sits below the centered forty-dp label area in the TV source.
        assertEquals("The heading tab label moved relative to its underline", tab.center.y - 1.5f * pixelsPerDp, label.center.y, 1f)
        assertFalse("The heading tab label was clipped", tabLabel.textLayout().didOverflowHeight)
    }

    private fun verifyHome(fontScale: Float) {
        lateinit var registry: TvFocusRegistry
        var pixelsPerDp = 1f
        compose.setContent {
            val density = LocalDensity.current
            pixelsPerDp = density.density
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                HongguoTheme(referenceViewportWidth = 960) {
                    registry = rememberTvFocusRegistry()
                    CompositionLocalProvider(LocalTvFocusRegistry provides registry) {
                        HomeChannelBar(
                            HomeUiState(RequestContext("", 1), RecommendationChannel.RECOMMENDED),
                            onChannel = {}, onRefresh = {}, onSidebarFocus = {}, onFeedFocus = {},
                        )
                    }
                }
            }
        }
        listOf(
            "关注" to "FOLLOWING", "漫剧" to "COMIC", "真人剧" to "REAL", "推荐" to "RECOMMENDED", "换一批" to "refresh",
        ).forEach { (label, key) ->
            assertCentered(label)
            compose.runOnIdle { registry.request("home-channel:$key") }
            button(label).assertIsFocused()
            assertCentered(label)
            val width = button(label).fetchSemanticsNode().boundsInRoot.width
            assertTrue("Channel label must not expand to its row width", width < 160f * pixelsPerDp)
        }
    }

    private val buttonRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)

    private fun button(label: String) = compose.onNode(hasText(label) and buttonRole)

    private fun assertCentered(label: String) {
        val control = button(label).fetchSemanticsNode().boundsInRoot
        val text = compose.onNode(hasText(label) and !buttonRole and hasAnyAncestor(buttonRole), useUnmergedTree = true)
        val bounds = text.fetchSemanticsNode().boundsInRoot
        assertEquals("$label is not horizontally centered", control.center.x, bounds.center.x, 1f)
        assertEquals("$label is not vertically centered", control.center.y, bounds.center.y, 1f)
        val layout = text.textLayout()
        assertFalse("$label has a clipped horizontal label", layout.didOverflowWidth)
        assertFalse("$label has a clipped vertical label", layout.didOverflowHeight)
    }

    private fun SemanticsNodeInteraction.textLayout(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single()
    }
}
