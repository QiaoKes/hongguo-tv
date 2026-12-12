package rocks.aston.hongguotv.platform.display

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.tv.material3.Text
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import rocks.aston.hongguotv.core.designsystem.HongguoTheme
import rocks.aston.hongguotv.core.designsystem.LocalTvLayout
import rocks.aston.hongguotv.core.designsystem.TvDialog
import rocks.aston.hongguotv.core.designsystem.TvPopup
import rocks.aston.hongguotv.core.designsystem.TvViewport

/** Exercise real measurement/text at two root pixel sizes, without changing emulator density. */
class TvViewportTest {
    @get:Rule val compose = createComposeRule()

    @Test fun viewportPreservesLayoutAndFontScaleWhenRootPixelsDouble() {
        val rootScale = mutableStateOf(1)
        val logicalWidth = mutableStateOf<Int?>(null)
        val logicalHeight = mutableStateOf<Int?>(null)
        val observed = AtomicReference<Observation>()
        val textLayout = AtomicReference<TextLayoutResult>()
        compose.setContent {
            val configuration = Configuration(LocalConfiguration.current).apply {
                screenWidthDp = 777
                screenHeightDp = 444
                smallestScreenWidthDp = 444
                fontScale = 1.2f
            }
            CompositionLocalProvider(
                LocalDensity provides Density(1f, 1.2f),
                LocalConfiguration provides configuration,
            ) {
                Box(Modifier.requiredSize((320 * rootScale.value).dp, (180 * rootScale.value).dp).testTag("host")) {
                    TvViewport(logicalWidth.value, logicalHeight.value) {
                        HongguoTheme {
                            Probe(observed, textLayout)
                        }
                    }
                }
            }
        }

        compose.runOnIdle {
            assertEquals(777, observed.get().widthDp)
            assertEquals(444, observed.get().heightDp)
            assertEquals(1f, observed.get().density, 0f)
            logicalWidth.value = 0
            logicalHeight.value = 180
        }
        compose.runOnIdle {
            // Invalid startup dimensions must preserve the ordinary platform layout too.
            assertEquals(777, observed.get().themeViewportWidth)
            assertEquals(1f, observed.get().density, 0f)
            logicalWidth.value = 320
        }
        compose.waitForIdle()
        val firstControl = compose.onNodeWithTag("control").fetchSemanticsNode().boundsInRoot
        val firstHost = compose.onNodeWithTag("host").fetchSemanticsNode().boundsInRoot
        val firstText = textLayout.get().snapshot()
        assertNotNull(firstText)
        compose.runOnIdle {
            assertViewport(observed.get(), expectedDensity = 1f)
            rootScale.value = 2
        }
        compose.waitForIdle()
        val secondControl = compose.onNodeWithTag("control").fetchSemanticsNode().boundsInRoot
        val secondHost = compose.onNodeWithTag("host").fetchSemanticsNode().boundsInRoot
        val secondText = textLayout.get().snapshot()
        compose.runOnIdle { assertViewport(observed.get(), expectedDensity = 2f) }
        assertEquals(80f, firstControl.width, .5f)
        assertEquals(160f, secondControl.width, .5f)
        assertEquals(40f, firstControl.height, .5f)
        assertEquals(80f, secondControl.height, .5f)
        assertEquals(firstControl.width / firstHost.width, secondControl.width / secondHost.width, .001f)
        assertEquals(firstControl.height / firstHost.height, secondControl.height / secondHost.height, .001f)
        assertDoubleDensityText(firstText, secondText)
    }

    @Test fun realDialogInheritsActiveViewportAndLeavesPlatformDefaultsUntouchedWhenOff() {
        val rootScale = mutableStateOf(1)
        val logicalWidth = mutableStateOf<Int?>(null)
        val logicalHeight = mutableStateOf<Int?>(null)
        val nativeBaseline = mutableStateOf(true)
        val observed = AtomicReference<Observation>()
        val textLayout = AtomicReference<TextLayoutResult>()
        compose.setContent {
            val configuration = Configuration(LocalConfiguration.current).apply {
                screenWidthDp = 777
                screenHeightDp = 444
                smallestScreenWidthDp = 444
                fontScale = 1.2f
            }
            CompositionLocalProvider(
                LocalDensity provides Density(1f, 1.2f),
                LocalConfiguration provides configuration,
            ) {
                Box(Modifier.requiredSize((320 * rootScale.value).dp, (180 * rootScale.value).dp).testTag("host")) {
                    TvViewport(logicalWidth.value, logicalHeight.value) {
                        val properties = DialogProperties(usePlatformDefaultWidth = false)
                        if (nativeBaseline.value) {
                            Dialog(onDismissRequest = {}, properties = properties) {
                                HongguoTheme { Probe(observed, textLayout, tagPrefix = "native:") }
                            }
                        } else {
                            TvDialog(onDismissRequest = {}, properties = properties) {
                                HongguoTheme { Probe(observed, textLayout, tagPrefix = "dialog:") }
                            }
                        }
                    }
                }
            }
        }

        val nativeControl = compose.onNodeWithTag("native:control").fetchSemanticsNode().boundsInRoot
        val platformObservation = observed.get()
        assertNotNull(platformObservation)
        compose.runOnIdle { nativeBaseline.value = false }
        val offControl = compose.onNodeWithTag("dialog:control").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle {
            // OFF must behave exactly like the actual platform Dialog, including its owner locals.
            assertEquals(platformObservation, observed.get())
            assertEquals(nativeControl.width, offControl.width, .5f)
            assertEquals(nativeControl.height, offControl.height, .5f)
            logicalWidth.value = 320
            logicalHeight.value = 180
        }
        compose.waitForIdle()
        val firstControl = compose.onNodeWithTag("dialog:control").fetchSemanticsNode().boundsInRoot
        val firstHost = compose.onNodeWithTag("host").fetchSemanticsNode().boundsInRoot
        val firstText = textLayout.get().snapshot()
        compose.runOnIdle {
            // An unwrapped platform Dialog resets these to its Android owner's values.
            assertViewport(observed.get(), expectedDensity = 1f)
            rootScale.value = 2
        }
        compose.waitForIdle()
        val secondControl = compose.onNodeWithTag("dialog:control").fetchSemanticsNode().boundsInRoot
        val secondHost = compose.onNodeWithTag("host").fetchSemanticsNode().boundsInRoot
        val secondText = textLayout.get().snapshot()
        compose.runOnIdle { assertViewport(observed.get(), expectedDensity = 2f) }
        assertEquals(80f, firstControl.width, .5f)
        assertEquals(160f, secondControl.width, .5f)
        assertEquals(40f, firstControl.height, .5f)
        assertEquals(80f, secondControl.height, .5f)
        assertEquals(firstControl.width / firstHost.width, secondControl.width / secondHost.width, .001f)
        assertEquals(firstControl.height / firstHost.height, secondControl.height / secondHost.height, .001f)
        assertDoubleDensityText(firstText, secondText)
    }

    @Test fun realPopupInheritsActiveViewportAndLeavesPlatformDefaultsUntouchedWhenOff() {
        val rootScale = mutableStateOf(1)
        val logicalWidth = mutableStateOf<Int?>(null)
        val logicalHeight = mutableStateOf<Int?>(null)
        val nativeBaseline = mutableStateOf(true)
        val observed = AtomicReference<Observation>()
        val textLayout = AtomicReference<TextLayoutResult>()
        val position = object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ) = IntOffset.Zero
        }
        compose.setContent {
            val configuration = Configuration(LocalConfiguration.current).apply {
                screenWidthDp = 777
                screenHeightDp = 444
                smallestScreenWidthDp = 444
                fontScale = 1.2f
            }
            CompositionLocalProvider(
                LocalDensity provides Density(1f, 1.2f),
                LocalConfiguration provides configuration,
            ) {
                Box(Modifier.requiredSize((320 * rootScale.value).dp, (180 * rootScale.value).dp).testTag("host")) {
                    TvViewport(logicalWidth.value, logicalHeight.value) {
                        val properties = PopupProperties(focusable = false)
                        if (nativeBaseline.value) {
                            Popup(popupPositionProvider = position, properties = properties) {
                                HongguoTheme { Probe(observed, textLayout, tagPrefix = "native:") }
                            }
                        } else {
                            TvPopup(popupPositionProvider = position, properties = properties) {
                                HongguoTheme { Probe(observed, textLayout, tagPrefix = "popup:") }
                            }
                        }
                    }
                }
            }
        }

        val nativeControl = compose.onNodeWithTag("native:control").fetchSemanticsNode().boundsInRoot
        val platformObservation = observed.get()
        assertNotNull(platformObservation)
        compose.runOnIdle { nativeBaseline.value = false }
        val offControl = compose.onNodeWithTag("popup:control").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle {
            assertEquals(platformObservation, observed.get())
            assertEquals(nativeControl.width, offControl.width, .5f)
            assertEquals(nativeControl.height, offControl.height, .5f)
            logicalWidth.value = 320
            logicalHeight.value = 180
        }
        compose.waitForIdle()
        val firstControl = compose.onNodeWithTag("popup:control").fetchSemanticsNode().boundsInRoot
        val firstHost = compose.onNodeWithTag("host").fetchSemanticsNode().boundsInRoot
        val firstText = textLayout.get().snapshot()
        compose.runOnIdle {
            // Popup has a separate Android owner just like Dialog; both viewport locals matter.
            assertViewport(observed.get(), expectedDensity = 1f)
            rootScale.value = 2
        }
        compose.waitForIdle()
        val secondControl = compose.onNodeWithTag("popup:control").fetchSemanticsNode().boundsInRoot
        val secondHost = compose.onNodeWithTag("host").fetchSemanticsNode().boundsInRoot
        val secondText = textLayout.get().snapshot()
        compose.runOnIdle { assertViewport(observed.get(), expectedDensity = 2f) }
        assertEquals(80f, firstControl.width, .5f)
        assertEquals(160f, secondControl.width, .5f)
        assertEquals(40f, firstControl.height, .5f)
        assertEquals(80f, secondControl.height, .5f)
        assertEquals(firstControl.width / firstHost.width, secondControl.width / secondHost.width, .001f)
        assertEquals(firstControl.height / firstHost.height, secondControl.height / secondHost.height, .001f)
        assertDoubleDensityText(firstText, secondText)
    }

    // Compose may reuse the Density object held by TextLayoutInput between measurements.
    // Capture scalars immediately; retaining TextLayoutResult alone is not a stable baseline.
    private fun TextLayoutResult.snapshot() = TextObservation(
        layoutInput.density.density, layoutInput.density.fontScale, layoutInput.style.fontSize,
        size.width, size.height, lineCount, didOverflowWidth || didOverflowHeight,
    )

    private data class TextObservation(
        val density: Float,
        val fontScale: Float,
        val fontSize: TextUnit,
        val width: Int,
        val height: Int,
        val lineCount: Int,
        val overflow: Boolean,
    )

    private fun assertDoubleDensityText(first: TextObservation, second: TextObservation) {
        assertEquals(1f, first.density, 0f)
        assertEquals(first.density * 2f, second.density, 0f)
        assertEquals(1.2f, first.fontScale, 0f)
        assertEquals(first.fontScale, second.fontScale, 0f)
        assertEquals(first.fontSize, second.fontSize)
        listOf(first, second).forEach { result ->
            assertEquals(1, result.lineCount)
            assertFalse("Text must remain fully laid out", result.overflow)
        }
        // Font hinting/line rounding is pixel-dependent; validate bounded proportional geometry
        // alongside the exact layout density, font scale, size and unclipped single-line result.
        val expectedWidth = first.width * 2f
        val expectedHeight = first.height * 2f
        assertEquals(expectedWidth, second.width.toFloat(), maxOf(1f, expectedWidth * .05f))
        assertEquals(expectedHeight, second.height.toFloat(), maxOf(1f, expectedHeight * .05f))
    }

    private fun assertViewport(observation: Observation, expectedDensity: Float) {
        assertEquals(320, observation.widthDp)
        assertEquals(180, observation.heightDp)
        assertEquals(180, observation.smallestWidthDp)
        assertEquals(320, observation.themeViewportWidth)
        assertEquals(expectedDensity, observation.density, 0f)
        assertEquals((expectedDensity * 160).toInt(), observation.densityDpi)
        assertEquals(1.2f, observation.fontScale, 0f)
        assertEquals(1.2f, observation.configurationFontScale, 0f)
    }

    @Composable
    private fun Probe(observed: AtomicReference<Observation>, textLayout: AtomicReference<TextLayoutResult>, tagPrefix: String = "") {
        val configuration = LocalConfiguration.current
        val density = LocalDensity.current
        val layout = LocalTvLayout.current
        SideEffect {
            observed.set(Observation(configuration.screenWidthDp, configuration.screenHeightDp,
                configuration.smallestScreenWidthDp, layout.viewportWidth, density.density,
                configuration.densityDpi, density.fontScale, configuration.fontScale))
        }
        Row {
            Box(Modifier.size(80.dp, 40.dp).testTag("${tagPrefix}control"))
            Text("231.5万", fontSize = 20.sp, maxLines = 1, softWrap = false, onTextLayout = textLayout::set)
        }
    }

    private data class Observation(
        val widthDp: Int,
        val heightDp: Int,
        val smallestWidthDp: Int,
        val themeViewportWidth: Int,
        val density: Float,
        val densityDpi: Int,
        val fontScale: Float,
        val configurationFontScale: Float,
    )
}
