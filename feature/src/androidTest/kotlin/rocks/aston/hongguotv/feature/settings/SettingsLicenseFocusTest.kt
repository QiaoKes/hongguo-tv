package rocks.aston.hongguotv.feature.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import rocks.aston.hongguotv.core.designsystem.*
import rocks.aston.hongguotv.core.model.AppInformation
import rocks.aston.hongguotv.core.model.ThirdPartyLicense

/** Exercises the production Dialog and D-pad scrolling without an update/network repository. */
@OptIn(ExperimentalTestApi::class)
class SettingsLicenseFocusTest {
    @get:Rule val compose = createComposeRule()

    @Test fun longLicenseBodyAcceptsFocusScrollsAndReturnsToBackAndClose() {
        val license = ThirdPartyLicense("Test Library", "1.0", "MIT", "https://example.invalid/source",
            (1..120).joinToString("\n\n") { "Paragraph $it. Permission is hereby granted to read, use and redistribute this software under the license terms." })
        val information = AppInformation("2.0", 2, "test", listOf(license))
        var selected by mutableStateOf<ThirdPartyLicense?>(null)
        var open by mutableStateOf(true)
        lateinit var registry: TvFocusRegistry
        compose.setContent {
            HongguoTheme(referenceViewportWidth = 960) {
                registry = rememberTvFocusRegistry()
                CompositionLocalProvider(LocalTvFocusRegistry provides registry) {
                    if (open) SettingsLicensesDialog(information, selected, { selected = it }, { open = false })
                }
            }
        }
        compose.runOnIdle { registry.request("settings-license:Test Library") }
        compose.onNodeWithText("Test Library 1.0").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        val back = compose.onNodeWithText("返回")
        back.assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        val body = compose.onNodeWithTag("settings-license-body")
        body.assertIsDisplayed().assertIsFocused().assert(hasScrollAction())
        fun scrollValue(): Float {
            val range = body.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            return compose.runOnIdle { range.value() }
        }
        assertEquals(0f, scrollValue(), 1f)
        repeat(3) { body.performKeyInput { pressKey(Key.DirectionDown) } }
        body.assertIsFocused()
        assertTrue("D-pad Down must move the long license rather than leave focus on Back", scrollValue() > 0f)
        repeat(3) { body.performKeyInput { pressKey(Key.DirectionUp) } }
        assertEquals(0f, scrollValue(), 1f)
        body.assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        back.assertIsDisplayed().assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("Test Library 1.0").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        back.assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        body.assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        back.assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithText("关闭").assertIsDisplayed().assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithTag("settings-license-body").assertDoesNotExist()
        compose.runOnIdle { assertTrue(!open) }
    }
}
