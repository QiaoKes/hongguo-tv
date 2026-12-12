package rocks.aston.hongguotv.core.designsystem

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text

/** The account/settings .account-action style; selected denotes its primary action. */
@Composable
fun TvAccountAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    focusKey: String? = null,
    onFocused: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val layout = LocalTvLayout.current
    val shape = RoundedCornerShape(layout.dp(9.6f))
    val base = if (selected) Color(0xFFE64254) else Color(0xFF333340)
    var focused by remember { mutableStateOf(false) }
    val halo = layout.dp(3f)
    val corner = layout.dp(12.6f)
    Button(
        onClick = onClick,
        onLongClick = onLongClick,
        enabled = enabled,
        modifier = modifier.tvFocus(focusKey, onFocused).onFocusChanged { focused = it.isFocused }
            .semantics { this.selected = selected }.defaultMinSize(minHeight = tvDp(55))
            .drawBehind {
                if (focused) {
                    val spread = halo.toPx()
                    drawRoundRect(Color.White.copy(alpha = .25f), Offset(-spread, -spread),
                        Size(size.width + 2 * spread, size.height + 2 * spread), CornerRadius(corner.toPx()))
                }
            }.width(IntrinsicSize.Max).height(IntrinsicSize.Min),
        shape = ButtonDefaults.shape(shape),
        scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(
            containerColor = base,
            contentColor = Color.White,
            focusedContainerColor = Color(0xFF484856),
            focusedContentColor = Color.White,
            disabledContainerColor = base.copy(alpha = .45f),
            disabledContentColor = Color.White.copy(alpha = .45f),
        ),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(tvDp(2), Color.White), shape = shape)),
        // CSS padding plus its 2px reserved transparent border yields a 55dp target.
        contentPadding = PaddingValues(horizontal = layout.dp(22.8f), vertical = layout.dp(16.4f)),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(text, fontSize = layout.sp(18.4f), lineHeight = layout.sp(22.08f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
