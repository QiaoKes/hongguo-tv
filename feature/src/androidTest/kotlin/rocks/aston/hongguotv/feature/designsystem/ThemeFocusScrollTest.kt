package rocks.aston.hongguotv.feature.designsystem

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import rocks.aston.hongguotv.core.designsystem.HongguoTheme
import rocks.aston.hongguotv.core.designsystem.LocalTvFocusRegistry
import rocks.aston.hongguotv.core.designsystem.TvFocusRegistry
import rocks.aston.hongguotv.core.designsystem.rememberTvFocusRegistry
import rocks.aston.hongguotv.core.designsystem.tvFocus

/** Exercises actual focus relocation through both lazy layouts under the shared theme. */
@OptIn(ExperimentalTestApi::class)
class ThemeFocusScrollTest {
    @get:Rule val compose = createComposeRule()

    @Test fun visibleListItemsStayStillAndTheNextItemScrollsOnlyToTheEdge() {
        lateinit var registry: TvFocusRegistry
        lateinit var list: LazyListState
        compose.setContent {
            FocusFixture { focus ->
                registry = focus
                list = rememberLazyListState()
                LazyColumn(Modifier.size(240.dp).testTag("viewport"), state = list,
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items((0..11).toList(), key = { it }) { FocusCell(it) }
                }
            }
        }
        compose.runOnIdle { registry.request("cell:0") }
        cell(0).assertIsFocused().assertIsDisplayed()
        val firstTop = cell(0).getUnclippedBoundsInRoot().top.value
        for (index in 1..3) {
            step(index - 1, Key.DirectionDown, index)
            assertEquals("An already visible row must not move toward the TV pivot", firstTop,
                cell(0).getUnclippedBoundsInRoot().top.value, .5f)
        }
        step(3, Key.DirectionDown, 4)
        compose.runOnIdle { assertTrue(list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0) }
        assertAtViewportEnd(4)
    }

    @Test fun visibleGridRowsStayStillAndCrossingTheBottomRevealsTheNextRow() {
        lateinit var registry: TvFocusRegistry
        lateinit var grid: LazyGridState
        compose.setContent {
            FocusFixture { focus ->
                registry = focus
                grid = rememberLazyGridState()
                LazyVerticalGrid(GridCells.Fixed(3), Modifier.size(240.dp).testTag("viewport"), state = grid,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items((0..29).toList(), key = { it }) { FocusCell(it) }
                }
            }
        }
        compose.runOnIdle { registry.request("cell:0") }
        cell(0).assertIsFocused().assertIsDisplayed()
        val firstTop = cell(0).getUnclippedBoundsInRoot().top.value
        step(0, Key.DirectionRight, 1)
        step(1, Key.DirectionRight, 2)
        for ((from, to) in listOf(2 to 5, 5 to 8, 8 to 11)) {
            step(from, Key.DirectionDown, to)
            assertEquals("Moving within fully visible grid rows must keep the viewport still", firstTop,
                cell(0).getUnclippedBoundsInRoot().top.value, .5f)
        }
        step(11, Key.DirectionDown, 14)
        compose.runOnIdle { assertTrue(grid.firstVisibleItemIndex > 0 || grid.firstVisibleItemScrollOffset > 0) }
        assertAtViewportEnd(14)
    }

    @Test fun anOversizedItemAlreadySpanningTheViewportDoesNotJumpOnFocus() {
        lateinit var registry: TvFocusRegistry
        lateinit var list: LazyListState
        compose.setContent {
            FocusFixture { focus ->
                registry = focus
                list = rememberLazyListState(initialFirstVisibleItemScrollOffset = 80)
                LazyColumn(Modifier.size(240.dp).testTag("viewport"), state = list) {
                    item { FocusCell(0, height = 400) }
                    items((1..4).toList(), key = { it }) { FocusCell(it) }
                }
            }
        }
        val initialTop = cell(0).getUnclippedBoundsInRoot().top.value
        compose.runOnIdle { registry.request("cell:0") }
        cell(0).assertIsFocused()
        assertEquals("A long comment or card spanning both edges must retain its current scroll", initialTop,
            cell(0).getUnclippedBoundsInRoot().top.value, .5f)
        compose.runOnIdle { assertEquals(80, list.firstVisibleItemScrollOffset) }
    }

    private fun cell(index: Int) = compose.onNodeWithTag("cell:$index")

    private fun step(from: Int, key: Key, to: Int) {
        cell(from).assertIsFocused().performKeyInput { pressKey(key) }
        cell(to).assertIsFocused().assertIsDisplayed()
    }

    private fun assertAtViewportEnd(index: Int) {
        val viewport = compose.onNodeWithTag("viewport").getUnclippedBoundsInRoot()
        val item = cell(index).getUnclippedBoundsInRoot()
        assertTrue("Focused item must fit below the viewport's top edge", item.top.value >= viewport.top.value - .5f)
        assertTrue("Focused item must fit above the viewport's bottom edge", item.bottom.value <= viewport.bottom.value + .5f)
        assertEquals("Scrolling must stop at the nearest edge", viewport.bottom.value, item.bottom.value, .5f)
    }
}

@Composable
private fun FocusFixture(content: @Composable (TvFocusRegistry) -> Unit) {
    HongguoTheme {
        val registry = rememberTvFocusRegistry()
        CompositionLocalProvider(LocalTvFocusRegistry provides registry) { content(registry) }
    }
}

@Composable
private fun FocusCell(index: Int, height: Int = 48) {
    Box(Modifier.fillMaxWidth().height(height.dp).tvFocus("cell:$index").focusable().testTag("cell:$index"))
}
