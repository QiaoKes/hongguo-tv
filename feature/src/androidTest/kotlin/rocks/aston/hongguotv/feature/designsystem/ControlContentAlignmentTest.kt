package rocks.aston.hongguotv.feature.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import rocks.aston.hongguotv.core.designsystem.HongguoTheme
import rocks.aston.hongguotv.core.designsystem.LocalTvFocusRegistry
import rocks.aston.hongguotv.core.designsystem.TvAccountAction
import rocks.aston.hongguotv.core.designsystem.TvButton
import rocks.aston.hongguotv.core.designsystem.TvChip
import rocks.aston.hongguotv.core.designsystem.TvEmpty
import rocks.aston.hongguotv.core.designsystem.TvFocusRegistry
import rocks.aston.hongguotv.core.designsystem.rememberTvFocusRegistry
import rocks.aston.hongguotv.feature.account.AccountLoginMethod
import rocks.aston.hongguotv.feature.account.NumericKey

/** Measures the rendered paragraph against the actual focusable control, including fixed bounds. */
class ControlContentAlignmentTest {
    @get:Rule val compose = createComposeRule()

    @Test fun sharedAndAccountControlsAreCenteredAtDefaultFontScale() = verifyControls(1f, false)

    @Test fun selectedAndFocusedControlsAreCenteredAtLargerFontScale() = verifyControls(1.2f, true)

    @Test fun naturalWidthsAndHeightsMatchTheOriginalWrapContentButtons() {
        val actualSizes = mutableMapOf<String, IntSize>()
        val originalSizes = mutableMapOf<String, IntSize>()
        compose.setContent {
            AlignmentFixture(1.2f) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    controlLabels.forEach { (kind, label) ->
                        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                            Control(kind, label, false, Modifier.testTag("wrap:$kind").onSizeChanged { actualSizes[kind] = it })
                            OriginalControl(kind, label, Modifier.testTag("reference:$kind").onSizeChanged { originalSizes[kind] = it })
                        }
                    }
                }
            }
        }
        controlLabels.forEach { (kind, label) ->
            compose.runOnIdle {
                val actual = actualSizes.getValue(kind)
                val original = originalSizes.getValue(kind)
                assertEquals("$kind must retain its natural width", original.width, actual.width)
                assertEquals("$kind must retain its natural height", original.height, actual.height)
            }
            assertCentered("wrap:$kind", label)
        }
    }

    @Test fun originalMaterialButtonReproducesTheWideKeypadMisalignment() {
        compose.setContent {
            AlignmentFixture(1f) {
                Button({}, Modifier.padding(20.dp).size(180.dp, 64.dp).testTag("original-key"),
                    scale = ButtonDefaults.scale(focusedScale = 1f), contentPadding = PaddingValues(8.dp)) {
                    Text("2", fontSize = 26.sp, maxLines = 1)
                }
            }
        }
        val control = compose.onNodeWithTag("original-key").fetchSemanticsNode().boundsInRoot
        val text = label("original-key", "2").fetchSemanticsNode().boundsInRoot
        assertTrue("The regression fixture must expose the original left alignment", abs(control.center.x - text.center.x) > 20f)
    }

    @Test fun everyWrappedEmptyStateLineIsCentered() {
        val title = "暂时没有可以观看的短剧"
        val message = "换个分类看看，或者稍后再来寻找喜欢的短剧"
        compose.setContent {
            AlignmentFixture(1.2f) {
                TvEmpty(title, message, Modifier.size(320.dp, 320.dp).testTag("empty"))
            }
        }
        val center = compose.onNodeWithTag("empty").fetchSemanticsNode().boundsInRoot.center.x
        for (value in listOf(title, message)) {
            val node = label("empty", value)
            val bounds = node.fetchSemanticsNode().boundsInRoot
            val layout = node.textLayout()
            assertTrue("The fixture must exercise a wrapped paragraph", layout.lineCount > 1)
            assertFalse("Empty-state text must retain its natural height", layout.didOverflowHeight)
            for (line in 0 until layout.lineCount) {
                val lineCenter = bounds.left + (layout.getLineLeft(line) + layout.getLineRight(line)) / 2f
                assertEquals("Each visible line must be centered, including the shorter last line", center, lineCenter, 2f)
            }
        }
    }

    private fun verifyControls(fontScale: Float, selected: Boolean) {
        lateinit var registry: TvFocusRegistry
        compose.setContent {
            AlignmentFixture(fontScale) { focus ->
                registry = focus
                Row(Modifier.padding(20.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        controlLabels.forEach { (kind, label) ->
                            Control(kind, label, selected, Modifier.size(210.dp, 72.dp).testTag("fixed:$kind"))
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        keypadLabels.forEach { (digit, _) ->
                            NumericKey(digit, {}, Modifier.size(180.dp, 72.dp).testTag("key:$digit"))
                        }
                    }
                }
            }
        }
        controlLabels.forEach { (kind, label) ->
            assertCentered("fixed:$kind", label)
            compose.runOnIdle { registry.request("control:$kind") }
            compose.onNodeWithTag("fixed:$kind").assertIsFocused()
            assertCentered("fixed:$kind", label)
        }
        keypadLabels.forEach { (digit, label) ->
            assertCentered("key:$digit", label)
            compose.runOnIdle { registry.request("keypad:$digit") }
            compose.onNodeWithTag("key:$digit").assertIsFocused()
            assertCentered("key:$digit", label)
        }
    }

    private fun assertCentered(tag: String, value: String) {
        val control = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val node = label(tag, value)
        val textBounds = node.fetchSemanticsNode().boundsInRoot
        val layout = node.textLayout()
        assertFalse("$tag clips text vertically", layout.didOverflowHeight)
        assertFalse("$tag clips text horizontally", layout.didOverflowWidth)
        val paragraphCenterX = textBounds.left + (layout.getLineLeft(0) + layout.getLineRight(0)) / 2f * textBounds.width / layout.size.width
        val paragraphCenterY = textBounds.top + (layout.getLineTop(0) + layout.getLineBottom(0)) / 2f * textBounds.height / layout.size.height
        assertEquals("$tag paragraph must be horizontally centered", control.center.x, paragraphCenterX, 2f)
        assertEquals("$tag paragraph must be vertically centered", control.center.y, paragraphCenterY, 2f)
    }

    private fun label(tag: String, text: String) = compose.onNode(
        hasText(text) and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true)

    private fun SemanticsNodeInteraction.textLayout(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single()
    }
}

private val controlLabels = listOf("button" to "播放 231.5万", "chip" to "全部分类", "account" to "同步收藏", "method" to "手机号登录")
private val keypadLabels = listOf("2" to "2", "0" to "0", "delete" to "删除", "done" to "完成")

@Composable
private fun AlignmentFixture(fontScale: Float, content: @Composable (TvFocusRegistry) -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
        HongguoTheme {
            val registry = rememberTvFocusRegistry()
            CompositionLocalProvider(LocalTvFocusRegistry provides registry) { content(registry) }
        }
    }
}

@Composable
private fun Control(kind: String, text: String, selected: Boolean, modifier: Modifier) {
    when (kind) {
        "button" -> TvButton(text, {}, modifier, selected = selected, focusKey = "control:$kind")
        "chip" -> TvChip(text, selected, {}, modifier, focusKey = "control:$kind")
        "account" -> TvAccountAction(text, {}, modifier, selected = selected, focusKey = "control:$kind")
        "method" -> AccountLoginMethod(text, selected, {}, true, "control:$kind", modifier)
    }
}

/** Pre-fix content and sizing provide a width/height oracle without the new centering layout. */
@Composable
private fun OriginalControl(kind: String, text: String, modifier: Modifier) {
    val account = kind == "account" || kind == "method"
    val minHeight = if (account) 55 else if (kind == "chip") 38 else 44
    val horizontalPadding = if (account) 22.8f else if (kind == "chip") 18f else 16f
    val verticalPadding = if (account) 16.4f else if (kind == "chip") 9f else 10f
    Button({}, modifier.defaultMinSize(minHeight = minHeight.dp),
        scale = ButtonDefaults.scale(focusedScale = 1f),
        contentPadding = PaddingValues(horizontal = horizontalPadding.dp, vertical = verticalPadding.dp)) {
        when {
            account -> Text(text, fontSize = 18.4.sp, lineHeight = 22.08.sp, maxLines = 1)
            kind == "chip" -> Text(text, fontSize = 17.sp, fontWeight = FontWeight.Normal)
            else -> Text(text, fontSize = 18.sp, maxLines = 1)
        }
    }
}
