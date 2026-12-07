package rocks.aston.hongguotv.feature.player

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.ComposeContentTestRule

/** Window-focus callbacks are asynchronous to Compose idle; only observe the actual default focus. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeContentTestRule.awaitPlayerDialogFocus(label: String): SemanticsNodeInteraction {
    val target = hasText(label) and isFocusable()
    waitUntil(timeoutMillis = 5_000) { onAllNodes(target and isFocused()).fetchSemanticsNodes().size == 1 }
    return onNode(target).assertIsDisplayed().assertIsFocused()
}
