package rocks.aston.hongguotv.feature.player

import androidx.compose.runtime.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import rocks.aston.hongguotv.core.designsystem.HongguoTheme
import rocks.aston.hongguotv.core.model.*

/** Real confirmation Dialog focus/actions; no playback source or repository write is needed. */
@OptIn(ExperimentalTestApi::class)
class PlayerEndPromptTest {
    @get:Rule val compose = createComposeRule()
    private val source = PlaybackSourceIdentity(PlaybackIdentity(0,1),1,"finished")

    @Test fun followPromptDefaultsToLaterAndCancelNeverConfirms() {
        var confirmations = 0
        var dismissals = 0
        var visible by mutableStateOf(true)
        val prompt = PlayerEndPrompt(source,PlayerEndPromptKind.FOLLOW,Drama("series","连载短剧"))
        compose.setContent {
            HongguoTheme { if (visible) PlayerEndPromptDialog(prompt,{ confirmations++ },{ dismissals++; visible = false }) }
        }
        compose.onNodeWithText("追更这部短剧？").assertExists()
        compose.awaitPlayerDialogFocus("暂不追更").performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(0,confirmations); assertEquals(1,dismissals) }
        compose.onNodeWithTag("player-end-prompt").assertDoesNotExist()
    }

    @Test fun reservationBusyDisablesConfirmWhileLaterRemainsReachable() {
        var confirmations = 0
        var dismissals = 0
        val prompt = PlayerEndPrompt(source,PlayerEndPromptKind.RESERVATION,Drama("next","下一季短剧"),seasonLabel = "第二季",busy = true)
        compose.setContent { HongguoTheme { PlayerEndPromptDialog(prompt,{ confirmations++ },{ dismissals++ }) } }
        compose.onNodeWithText("预约下一季？").assertExists()
        compose.onNodeWithText("预约第二季").assertIsNotEnabled()
        compose.awaitPlayerDialogFocus("稍后").performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(0,confirmations); assertEquals(1,dismissals) }
    }

    @Test fun failedPromptKeepsTheRetryActionAndRequiresExplicitConfirm() {
        var confirmations = 0
        val prompt = PlayerEndPrompt(source,PlayerEndPromptKind.FOLLOW,Drama("series","连载短剧"),failure = AppFailure(FailureKind.NETWORK,"网络不可用",retryable = true))
        compose.setContent { HongguoTheme { PlayerEndPromptDialog(prompt,{ confirmations++ },{}) } }
        compose.onNode(hasText("网络不可用",substring = true)).assertExists()
        compose.awaitPlayerDialogFocus("暂不追更").performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithText("追更").assertIsFocused()
        compose.runOnIdle { assertEquals(0,confirmations) }
        compose.onNodeWithText("追更").performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(1,confirmations) }
    }

    @Test fun movingToNextPromptRestoresCancelInsteadOfKeepingConfirmFocused() {
        var prompt by mutableStateOf(PlayerEndPrompt(source,PlayerEndPromptKind.RESERVATION,Drama("next","下一季短剧"),seasonLabel = "第二季"))
        compose.setContent { HongguoTheme { PlayerEndPromptDialog(prompt,{}, {}) } }
        compose.awaitPlayerDialogFocus("稍后").performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithText("预约第二季").assertIsFocused()
        compose.runOnIdle { prompt = PlayerEndPrompt(source,PlayerEndPromptKind.FOLLOW,Drama("series","连载短剧")) }
        compose.awaitPlayerDialogFocus("暂不追更")
        compose.onNodeWithText("追更").assertIsNotFocused()
    }

    @Test fun shortLabelsStayCenteredInsideTheirMinimumButtonBounds() {
        val prompt = PlayerEndPrompt(source,PlayerEndPromptKind.RESERVATION,Drama("next","下一季短剧"),seasonLabel = "第二季")
        compose.setContent { HongguoTheme { PlayerEndPromptDialog(prompt,{}, {}) } }
        compose.awaitPlayerDialogFocus("稍后")
        listOf("稍后","预约第二季").forEach { label ->
            val button = compose.onNode(hasText(label) and isFocusable()).fetchSemanticsNode().boundsInRoot
            val text = compose.onNode(hasText(label) and hasAnyAncestor(isFocusable()),useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertEquals("$label horizontal center",button.center.x,text.center.x,1.5f)
            assertEquals("$label vertical center",button.center.y,text.center.y,1.5f)
        }
    }
}
