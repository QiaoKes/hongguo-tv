package rocks.aston.hongguotv.feature.player

import android.view.KeyEvent
import androidx.compose.runtime.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import rocks.aston.hongguotv.core.designsystem.HongguoTheme

/** The real diagnostic modal keeps one QR, two methods and a single close boundary. */
@OptIn(ExperimentalTestApi::class)
class PlayerSupportDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test fun methodSelectionReplacesTheSingleQrAndCloseExitsOnce() {
        var visible by mutableStateOf(true)
        var closes = 0
        compose.setContent { HongguoTheme { if (visible) SupportDialog { closes++; visible = false } } }
        val wechat = button("微信打赏")
        val alipay = button("支付宝打赏")
        compose.awaitPlayerDialogFocus("微信打赏").assertIsSelected()
        compose.onNodeWithContentDescription("微信打赏二维码").assertExists()
        compose.onNodeWithContentDescription("支付宝打赏二维码").assertDoesNotExist()
        listOf("微信打赏","支付宝打赏","关闭").forEach(::assertLabelCentered)
        wechat.performKeyInput { pressKey(Key.DirectionRight) }
        alipay.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        alipay.assertIsFocused().assertIsSelected()
        wechat.assertIsNotSelected()
        compose.onNodeWithContentDescription("微信打赏二维码").assertDoesNotExist()
        compose.onNodeWithContentDescription("支付宝打赏二维码").assertExists()
        compose.onAllNodes(hasContentDescription("微信打赏二维码") or hasContentDescription("支付宝打赏二维码")).assertCountEquals(1)
        compose.onNodeWithText("确认键放大").assertDoesNotExist()
        alipay.performKeyInput { pressKey(Key.DirectionUp) }
        button("关闭").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        alipay.assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        button("关闭").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithTag("player-support-dialog").assertDoesNotExist()
        compose.runOnIdle { assertEquals(1,closes) }
    }

    @Test fun backFromTheOtherMethodExitsWithoutAnIntermediatePage() {
        var visible by mutableStateOf(true)
        var closes = 0
        compose.setContent { HongguoTheme { if (visible) SupportDialog { closes++; visible = false } } }
        compose.awaitPlayerDialogFocus("微信打赏").performKeyInput { pressKey(Key.DirectionRight) }
        button("支付宝打赏").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.waitForIdle()
        compose.onNodeWithTag("player-support-dialog").assertDoesNotExist()
        compose.runOnIdle { assertEquals(1,closes) }
    }

    private fun button(label: String) = compose.onNode(hasText(label) and isFocusable())

    private fun assertLabelCentered(label: String) {
        val target = button(label).fetchSemanticsNode().boundsInRoot
        val text = compose.onNode(hasText(label) and hasAnyAncestor(isFocusable()),useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals("$label horizontal center",target.center.x,text.center.x,1.5f)
        assertEquals("$label vertical center",target.center.y,text.center.y,1.5f)
    }
}
