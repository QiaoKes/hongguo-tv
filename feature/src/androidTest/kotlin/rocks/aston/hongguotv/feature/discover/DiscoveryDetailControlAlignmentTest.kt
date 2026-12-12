package rocks.aston.hongguotv.feature.discover

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import rocks.aston.hongguotv.core.designsystem.*
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.feature.R
import rocks.aston.hongguotv.feature.detail.*

/** Real controls retain their natural/fixed sizes while centering their complete content. */
class DiscoveryDetailControlAlignmentTest {
    @get:Rule val compose = createComposeRule()
    private val buttonRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)

    @Test fun controlsCenterAtDefaultFontScale() = verifyControls(1f, false)

    @Test fun selectedAndFocusedControlsCenterWithLargerFonts() = verifyControls(1.2f, true)

    private fun verifyControls(fontScale: Float, selected: Boolean) {
        lateinit var focus: TvFocusRegistry
        var unit = 1f
        val filterLabel = "都市情感短剧\n家庭"
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                HongguoTheme(referenceViewportWidth = 960) {
                    focus = rememberTvFocusRegistry()
                    unit = with(LocalDensity.current) { tvDp(1).toPx() }
                    CompositionLocalProvider(LocalTvFocusRegistry provides focus) {
                        Column(Modifier.width(tvDp(680)).padding(tvDp(16)), verticalArrangement = Arrangement.spacedBy(tvDp(12))) {
                            Row(horizontalArrangement = Arrangement.spacedBy(tvDp(12))) {
                                SearchAction("按分类找剧", {}, "alignment:browse")
                                SearchAction("扫码输入", {}, "alignment:scan", icon = R.drawable.discover_ic_scan)
                                SearchPill("最近搜索", {}, "alignment:history", history = true, selected = selected)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(tvDp(12))) {
                                Box(Modifier.width(tvDp(150))) { RankFilterOption(filterLabel, selected, {}, "alignment:option") }
                                ReleaseGender("全部", selected, {}, "alignment:gender")
                                CalendarDay("20261207", "20261207", selected, {})
                                Box(Modifier.width(tvDp(140))) { RankSubnavButton("热播榜", selected, {}, "alignment:subnav") }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(tvDp(12))) {
                                DetailAction("收藏", R.drawable.detail_ic_favorite, selected, true, false, {}, "alignment:favorite")
                                DetailCloseButton({}, "alignment:close", 46)
                                DetailTabButton("系列", selected, {}, "alignment:tab", 2)
                            }
                            EpisodeGrid(
                                SeriesDetail(Drama("alignment", "Title", episodeCount = 100), listOf(Episode(1, "one"), Episode(100, "hundred"))),
                                DetailUiState(), false, Modifier.fillMaxWidth().height(tvDp(80)), false, {}, {},
                            )
                        }
                    }
                }
            }
        }
        val labels = listOf(
            "按分类找剧" to "alignment:browse", "最近搜索" to "alignment:history",
            filterLabel to "alignment:option", "全部" to "alignment:gender", "×" to "alignment:close",
            "1" to "detail-episode:one", "100" to "detail-episode:hundred",
        )
        labels.forEach { (label, key) ->
            assertCentered(label)
            compose.runOnIdle { focus.request(key) }
            button(label).assertIsFocused()
            assertCentered(label)
        }
        assertIconGroupCentered("扫码输入", 22f * unit, 8f * unit)
        compose.runOnIdle { focus.request("alignment:scan") }
        button("扫码输入").assertIsFocused()
        assertIconGroupCentered("扫码输入", 22f * unit, 8f * unit)
        assertIconGroupCentered("收藏", 18f * unit, 7f * unit)
        compose.runOnIdle { focus.request("alignment:favorite") }
        button("收藏").assertIsFocused()
        assertIconGroupCentered("收藏", 18f * unit, 7f * unit)

        val tab = button("系列").fetchSemanticsNode().boundsInRoot
        val tabLabel = text("系列").fetchSemanticsNode().boundsInRoot
        val count = text("2").fetchSemanticsNode().boundsInRoot
        assertEquals(tab.center.x, (tabLabel.left + count.right) / 2f, 1f)
        assertEquals(tab.center.y, tabLabel.center.y, 1f)
        assertEquals(tab.center.y, count.center.y, 1f)
        compose.runOnIdle { focus.request("alignment:tab") }
        button("系列").assertIsFocused()

        val calendar = button("今天").fetchSemanticsNode().boundsInRoot
        val week = text("今天").fetchSemanticsNode().boundsInRoot
        val date = text("12/7").fetchSemanticsNode().boundsInRoot
        assertEquals(calendar.center.x, week.center.x, 1f)
        assertEquals(calendar.center.x, date.center.x, 1f)
        assertEquals(calendar.center.y, (week.top + date.bottom) / 2f, 1f)
        assertEquals(88f * unit, calendar.width, 1f)
        assertEquals(46f * unit, button("×").fetchSemanticsNode().boundsInRoot.width, 1f)
        assertEquals(38f * unit, button("100").fetchSemanticsNode().boundsInRoot.height, 1f)
        assertEquals(58f * unit, button("100").fetchSemanticsNode().boundsInRoot.width, 1f)

        val subnav = button("热播榜").fetchSemanticsNode().boundsInRoot
        val subnavLabel = text("热播榜").fetchSemanticsNode().boundsInRoot
        assertEquals("Subnav must retain its original left padding", 26f * unit, subnavLabel.left - subnav.left, 1f)
        assertEquals(subnav.center.y, subnavLabel.center.y, 1f)
        assertTrue("Gender pill minimum width was lost", button("全部").fetchSemanticsNode().boundsInRoot.width >= 70f * unit - 1f)
        assertTrue("Wrap-content action expanded to the row width", button("按分类找剧").fetchSemanticsNode().boundsInRoot.width < 180f * unit)
        assertTrue("History pill expanded to the row width", button("最近搜索").fetchSemanticsNode().boundsInRoot.width < 180f * unit)

        val filter = text(filterLabel).textLayout()
        assertEquals(2, filter.lineCount)
        repeat(filter.lineCount) { line ->
            assertEquals("Every filter line must be centered", filter.size.width / 2f, (filter.getLineLeft(line) + filter.getLineRight(line)) / 2f, 1f)
        }
    }

    private fun button(label: String) = compose.onNode(hasText(label) and buttonRole)
    private fun text(label: String) = compose.onNode(hasText(label) and !buttonRole, useUnmergedTree = true)

    private fun assertCentered(label: String) {
        val control = button(label).fetchSemanticsNode().boundsInRoot
        val content = text(label)
        val bounds = content.fetchSemanticsNode().boundsInRoot
        assertEquals("$label horizontal center", control.center.x, bounds.center.x, 1f)
        assertEquals("$label vertical center", control.center.y, bounds.center.y, 1f)
        assertFits(label, bounds, content.textLayout(), control)
    }

    private fun assertIconGroupCentered(label: String, iconWidth: Float, gap: Float) {
        val control = button(label).fetchSemanticsNode().boundsInRoot
        val content = text(label)
        val bounds = content.fetchSemanticsNode().boundsInRoot
        val layout = content.textLayout()
        val glyphLeft = bounds.right - layout.size.width
        assertEquals("$label icon and text group center", control.center.x, (glyphLeft - iconWidth - gap + bounds.right) / 2f, 1f)
        assertEquals("$label vertical center", control.center.y, bounds.center.y, 1f)
        assertFits(label, bounds, layout, control)
    }

    private fun assertFits(label: String, bounds: Rect, layout: TextLayoutResult, control: Rect) {
        assertFalse("$label width is clipped", layout.didOverflowWidth)
        assertFalse("$label height is clipped", layout.didOverflowHeight)
        assertTrue("$label escapes its control", bounds.left >= control.left - 1f && bounds.right <= control.right + 1f && bounds.top >= control.top - 1f && bounds.bottom <= control.bottom + 1f)
    }

    private fun SemanticsNodeInteraction.textLayout(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single()
    }
}
