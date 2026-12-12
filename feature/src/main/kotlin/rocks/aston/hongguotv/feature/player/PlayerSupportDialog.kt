package rocks.aston.hongguotv.feature.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import rocks.aston.hongguotv.core.designsystem.TvDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import rocks.aston.hongguotv.core.designsystem.*

/** The TV diagnostic entry opens this single QR directly; it has no separate enlargement page. */
@Composable
internal fun SupportDialog(onClose:()->Unit) {
    var method by remember { mutableStateOf("wechat") }
    val wechatFocus = remember { FocusRequester() }
    val alipayFocus = remember { FocusRequester() }
    val closeFocus = remember { FocusRequester() }
    val wechat = method == "wechat"
    val title = tvText(if (wechat) "support.wechat" else "support.alipay")
    Dialog(onDismissRequest = onClose,properties = DialogProperties(usePlatformDefaultWidth = false,decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        DisposableEffect(window) { window?.setDimAmount(.86f); onDispose {} }
        BoxWithConstraints(Modifier.fillMaxSize().padding(tvDp(18)),contentAlignment = Alignment.Center) {
            val qrHeight = (maxHeight-tvDp(204)).coerceAtLeast(tvDp(1))
            // These are the intrinsic aspect ratios of the retained, source-verified support assets.
            val qrWidth = minOf(qrHeight*(if (wechat) 828f/1124f else 1708f/2560f),(maxWidth-tvDp(44)).coerceAtLeast(tvDp(1)))
            val panelWidth = (qrWidth+tvDp(44)).coerceAtLeast(tvDp(360)).coerceAtMost(maxWidth)
            val shape = RoundedCornerShape(tvDp(20))
            Column(Modifier.width(panelWidth).testTag("player-support-dialog").background(Color(0xFF1D1E27),shape).border(tvDp(1),Color(0xFF3C3D49),shape).padding(horizontal = tvDp(22),vertical = tvDp(18)).focusGroup()) {
                Row(Modifier.fillMaxWidth().padding(bottom = tvDp(12)),verticalAlignment = Alignment.CenterVertically) {
                    Text(title,Modifier.weight(1f).padding(end = tvDp(35)),fontSize = tvSp(22),fontWeight = FontWeight.Bold)
                    SupportButton(tvText("common.close"),onClose,Modifier.focusRequester(closeFocus).focusProperties {
                        down = if (wechat) wechatFocus else alipayFocus
                        up = FocusRequester.Cancel; left = FocusRequester.Cancel; right = FocusRequester.Cancel
                    },close = true)
                }
                Row(Modifier.fillMaxWidth().padding(bottom = tvDp(14)).padding(tvDp(4)),horizontalArrangement = Arrangement.spacedBy(tvDp(12))) {
                    SupportButton(tvText("support.wechat"),{ method = "wechat" },Modifier.weight(1f).focusRequester(wechatFocus).focusProperties {
                        up = closeFocus; down = FocusRequester.Cancel; left = FocusRequester.Cancel; right = alipayFocus
                    },selected = wechat)
                    SupportButton(tvText("support.alipay"),{ method = "alipay" },Modifier.weight(1f).focusRequester(alipayFocus).focusProperties {
                        up = closeFocus; down = FocusRequester.Cancel; left = wechatFocus; right = FocusRequester.Cancel
                    },selected = !wechat)
                }
                AsyncImage("file:///android_asset/player/support/support-$method.png",tvText(if (wechat) "support.wechatQrImage" else "support.alipayQrImage"),
                    Modifier.align(Alignment.CenterHorizontally).width(qrWidth).height(qrHeight).clip(RoundedCornerShape(tvDp(8))),contentScale = ContentScale.Fit)
            }
        }
        PlayerDialogInitialFocus(wechatFocus,"diagnostic-support")
    }
}

@Composable
private fun SupportButton(label: String,onClick:()->Unit,modifier: Modifier,selected: Boolean = false,close: Boolean = false) {
    val shape = RoundedCornerShape(tvDp(if (close) 10 else 8))
    val base = if (close) Color(0xFF363742) else if (selected) Color(0xFF73364B) else Color(0xFF343540)
    Button(onClick,modifier.heightIn(min = tvDp(42)).width(IntrinsicSize.Max).height(IntrinsicSize.Min).semantics { this.selected = selected },
        shape = ButtonDefaults.shape(shape),scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = base,contentColor = Color.White,focusedContainerColor = base,focusedContentColor = Color.White),
        border = ButtonDefaults.border(border = if (close) Border.None else Border(BorderStroke(tvDp(1),if (selected) Color(0xFFBE647B) else Color(0xFF4A4B57)),shape = shape),focusedBorder = Border(BorderStroke(tvDp(3),Color.White),shape = shape)),
        contentPadding = PaddingValues(horizontal = tvDp(if (close) 20 else 14),vertical = tvDp(if (close) 10 else 8))) {
        Box(Modifier.fillMaxSize(),contentAlignment = Alignment.Center) { Text(label,fontSize = tvSp(16),textAlign = TextAlign.Center) }
    }
}
