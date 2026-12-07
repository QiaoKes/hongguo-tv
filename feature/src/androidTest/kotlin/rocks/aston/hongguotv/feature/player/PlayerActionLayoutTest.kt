package rocks.aston.hongguotv.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import rocks.aston.hongguotv.core.designsystem.HongguoColors
import rocks.aston.hongguotv.core.designsystem.HongguoTheme
import rocks.aston.hongguotv.core.designsystem.LocalTvFocusRegistry
import rocks.aston.hongguotv.core.designsystem.TvFocusRegistry
import rocks.aston.hongguotv.core.designsystem.rememberTvFocusRegistry
import rocks.aston.hongguotv.feature.R

/** Compare actual action glyphs against an unconstrained, generously spaced reference. */
@OptIn(ExperimentalTestApi::class)
class PlayerActionLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun decimalUnitHasTheCompleteGlyphAtDefaultFontScale() = verifyCount(fontScale = 1f, selected = false)

    @Test fun selectedAndFocusedCountFitsAtLargerFontScale() = verifyCount(fontScale = 1.2f, selected = true)

    private fun verifyCount(fontScale: Float, selected: Boolean) {
        lateinit var registry: TvFocusRegistry
        val text = "231.5万"
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density,fontScale)) {
                HongguoTheme {
                    registry = rememberTvFocusRegistry()
                    CompositionLocalProvider(LocalTvFocusRegistry provides registry) {
                        Row(Modifier.background(Color.Black).padding(30.dp)) {
                            PlayerAction(R.drawable.player_ic_favorite,"收藏",2_315_000,selected,"count-layout",160.dp) {}
                            Column(Modifier.padding(start = 24.dp)) {
                                Spacer(Modifier.height(28.dp))
                                Text(text,Modifier.width(160.dp).testTag("count-reference"),fontSize = 19.sp,lineHeight = 32.sp,
                                    fontWeight = FontWeight.SemiBold,color = if (selected) HongguoColors.Accent else Color.White,
                                    maxLines = 1,softWrap = false)
                            }
                        }
                    }
                }
            }
        }
        val actual = compose.onNode(hasText(text) and hasAnyAncestor(hasContentDescription("收藏")),useUnmergedTree = true)
        val reference = compose.onNodeWithTag("count-reference",useUnmergedTree = true)
        // The reference has the same glyphs/weight/size, enough vertical room and no button clip.
        val actualLayout = actual.textLayout()
        assertFalse("Action text was vertically constrained: ${actualLayout.description()}",actualLayout.didOverflowHeight)
        assertFalse("Action text was horizontally constrained: ${actualLayout.description()}",actualLayout.didOverflowWidth)
        val actualInk = actual.ink()
        val referenceInk = reference.ink()
        assertTrue("The reference must contain a visible CJK glyph",referenceInk.height > 10 && referenceInk.pixels > 50)
        assertTrue("Action ink height ${actualInk.height} clips the reference ${referenceInk.height}; ${actualLayout.description()}",actualInk.height >= referenceInk.height-1)
        assertTrue("Action lost glyph pixels: actual=$actualInk reference=$referenceInk; ${actualLayout.description()}",actualInk.pixels >= referenceInk.pixels*.97)
        if (selected) {
            compose.runOnIdle { registry.request("count-layout") }
            compose.onNodeWithContentDescription("收藏").assertIsFocused()
            val focused = actual.textLayout()
            assertFalse("Focused text was vertically constrained: ${focused.description()}",focused.didOverflowHeight)
            assertFalse("Focused text was horizontally constrained: ${focused.description()}",focused.didOverflowWidth)
        }
    }

    private fun SemanticsNodeInteraction.textLayout(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single()
    }

    private fun TextLayoutResult.description(): String =
        "size=$size paragraphHeight=${multiParagraph.height} baseline=$firstBaseline lastLine=${getLineBottom(0)}"

    private data class Ink(val height: Int,val pixels: Int)
    private fun SemanticsNodeInteraction.ink(): Ink {
        val pixels = captureToImage().toPixelMap()
        var top = pixels.height
        var bottom = -1
        var count = 0
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
            val color = pixels[x,y]
            if (color.red > .6f && (color.green > .6f && color.blue > .6f || color.green > .12f && color.blue > .2f)) {
                count++
                top = minOf(top,y)
                bottom = maxOf(bottom,y)
            }
        }
        return Ink(if (bottom < top) 0 else bottom-top+1,count)
    }
}
