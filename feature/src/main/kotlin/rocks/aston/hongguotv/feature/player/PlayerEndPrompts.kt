package rocks.aston.hongguotv.feature.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import rocks.aston.hongguotv.core.designsystem.TvDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import rocks.aston.hongguotv.core.designsystem.*

/** EOF confirmations remain separate from the related-poster sheet, with cancel focused first. */
@Composable
internal fun PlayerEndPromptDialog(prompt: PlayerEndPrompt,onConfirm:()->Unit,onDismiss:()->Unit) {
    val cancelFocus = remember(prompt.source,prompt.kind) { FocusRequester() }
    val follow = prompt.kind == PlayerEndPromptKind.FOLLOW
    val title = tvText(if (follow) "content.followOnEndTitle" else "content.reserveNextTitle")
    val copy = prompt.failure?.let {
        tvText(if (follow) "content.followOnEndFailed" else "content.reserveFailed","error" to it.message)
    } ?: tvText(if (follow) "content.followOnEndCopy" else "content.reserveNextCopy","title" to tvContent(prompt.drama.title))
    val cancel = tvText(if (follow) "content.followOnEndLater" else "content.later")
    val seasonLabel = prompt.seasonLabel.takeIf { it.isNotBlank() }?.let { tvContent(it) }
        ?: prompt.drama.seasonIndex?.takeIf { it > 0 }?.let { tvText("ui.seasonNumber","season" to it) }.orEmpty()
    val accept = if (follow) tvText("ui.follow") else tvText("content.reserve")+seasonLabel
    Dialog(onDismissRequest = onDismiss,properties = DialogProperties(usePlatformDefaultWidth = false,decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        DisposableEffect(window) { window?.setDimAmount(.76f); onDispose {} }
        BoxWithConstraints(Modifier.fillMaxSize().padding(tvDp(28)),contentAlignment = Alignment.Center) {
            Column(Modifier.width(minOf(maxWidth*.9f,tvDp(540))).heightIn(max = maxHeight).testTag("player-end-prompt").background(Color(0xFF22232C),RoundedCornerShape(tvDp(17))).border(tvDp(1),Color(0xFF454652),RoundedCornerShape(tvDp(17))).padding(tvDp(30)).focusGroup()) {
                Text(title,fontSize = tvSp(26),fontWeight = FontWeight.Bold)
                Text(copy,Modifier.padding(top = tvDp(14)).weight(1f,false).verticalScroll(rememberScrollState()),fontSize = tvSp(16),lineHeight = tvSp(27),color = Color(0xFFA9A9B3))
                Row(Modifier.fillMaxWidth().padding(top = tvDp(26)),horizontalArrangement = Arrangement.spacedBy(tvDp(14),Alignment.End)) {
                    EndPromptButton(cancel,onDismiss,Modifier.focusRequester(cancelFocus))
                    EndPromptButton(accept,onConfirm,enabled = !prompt.busy,confirm = true)
                }
            }
        }
        PlayerDialogInitialFocus(cancelFocus,prompt.source to prompt.kind)
    }
}

@Composable
private fun EndPromptButton(label: String,onClick:()->Unit,modifier: Modifier = Modifier,enabled: Boolean = true,confirm: Boolean = false) {
    val shape = RoundedCornerShape(tvDp(9))
    Button(onClick,modifier.widthIn(min = tvDp(100),max = tvDp(260)).heightIn(min = tvDp(46)).width(IntrinsicSize.Max).height(IntrinsicSize.Min),enabled = enabled,
        shape = ButtonDefaults.shape(shape),scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = if (confirm) HongguoColors.Accent else Color(0xFF3A3B47),contentColor = HongguoColors.Text,focusedContainerColor = if (confirm) HongguoColors.Accent else Color(0xFF3A3B47),focusedContentColor = Color.White),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(tvDp(3),Color.White),shape = shape)),
        contentPadding = PaddingValues(horizontal = tvDp(22),vertical = tvDp(10))) {
        Box(Modifier.fillMaxSize(),contentAlignment = Alignment.Center) { Text(label,fontSize = tvSp(16),maxLines = 2,overflow = TextOverflow.Ellipsis,textAlign = TextAlign.Center) }
    }
}
