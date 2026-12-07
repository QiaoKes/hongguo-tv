package rocks.aston.hongguotv.core.designsystem

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import rocks.aston.hongguotv.core.model.AppFailure

@Composable
fun TvButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    focusKey: String? = null,
    onFocused: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(tvDp(13))
    Button(
        onClick = onClick,
        onLongClick = onLongClick,
        enabled = enabled,
        modifier = modifier.tvFocus(focusKey, onFocused).semantics { this.selected = selected }.defaultMinSize(minHeight = tvDp(44))
            .width(IntrinsicSize.Max).height(IntrinsicSize.Min),
        shape = ButtonDefaults.shape(shape),
        scale = ButtonDefaults.scale(focusedScale = 1.018f),
        colors = ButtonDefaults.colors(
            containerColor = if (selected) HongguoColors.Selected else Color.White.copy(alpha = .06f),
            contentColor = if (selected) HongguoColors.Accent else HongguoColors.Text,
            focusedContainerColor = HongguoColors.Focused,
            focusedContentColor = Color.White,
        ),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = shape)),
        contentPadding = PaddingValues(horizontal = tvDp(16), vertical = tvDp(10)),
    ) {
        // TV Material's clickable Surface does not pass minimum sizes to its content.
        // Intrinsic outer bounds preserve wrap sizing while this Box fills fixed bounds.
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(text, fontSize = tvSp(18), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun TvChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    focusKey: String? = null,
    onFocused: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(tvDp(24))
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.tvFocus(focusKey, onFocused).semantics { this.selected = selected }.defaultMinSize(minHeight = tvDp(38))
            .width(IntrinsicSize.Max).height(IntrinsicSize.Min),
        shape = ButtonDefaults.shape(shape),
        scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(
            containerColor = if (selected) Color.White.copy(alpha = .18f) else Color.Transparent,
            contentColor = if (selected) Color.White else HongguoColors.Muted,
            focusedContainerColor = HongguoColors.Focused,
            focusedContentColor = Color.White,
        ),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = shape)),
        contentPadding = PaddingValues(horizontal = tvDp(18), vertical = tvDp(9)),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(text, fontSize = tvSp(17), fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
        }
    }
}

@Composable
fun TvPageHeader(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(modifier.fillMaxWidth().padding(bottom = tvDp(18)), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = tvSp(30), fontWeight = FontWeight.Bold)
            if (!subtitle.isNullOrBlank()) Text(subtitle, Modifier.padding(top = tvDp(6)), color = HongguoColors.Muted, fontSize = tvSp(16))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(tvDp(10)), verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

@Composable
fun TvLoading(modifier: Modifier = Modifier, text: String = tvText("common.loading")) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, color = HongguoColors.Muted, fontSize = tvSp(20))
    }
}

@Composable
fun TvEmpty(
    title: String = tvText("common.empty"),
    message: String? = null,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
    actionFocusKey: String? = null,
) {
    Column(modifier.fillMaxSize().padding(tvDp(32)), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, fontSize = tvSp(24), fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        if (!message.isNullOrBlank()) Text(message, Modifier.padding(top = tvDp(12)), color = HongguoColors.Muted, fontSize = tvSp(17), textAlign = TextAlign.Center)
        if (actionText != null && onAction != null) {
            Spacer(Modifier.height(tvDp(20)))
            TvButton(actionText, onAction, focusKey = actionFocusKey)
        }
    }
}

@Composable
fun TvError(failure: AppFailure, onRetry: () -> Unit, modifier: Modifier = Modifier, focusKey: String? = null) =
    TvError(failure.message, onRetry, modifier, focusKey)

@Composable
fun TvError(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier, focusKey: String? = null) {
    TvEmpty(title = tvText("common.operationFailed"), message = message, modifier = modifier, actionText = tvText("common.retry"), onAction = onRetry, actionFocusKey = focusKey)
}
