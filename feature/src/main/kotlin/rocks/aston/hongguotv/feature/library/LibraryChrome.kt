package rocks.aston.hongguotv.feature.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import rocks.aston.hongguotv.core.designsystem.*

/** Baseline heading tabs and rectangular filters retain independent TV focus rings. */
@Composable
internal fun LibraryTab(text: String, selected: Boolean, onClick: () -> Unit, key: String, badge: Int = 0) {
    val shape = RoundedCornerShape(tvDp(5))
    Button(onClick, Modifier.tvFocus(key).semantics { this.selected = selected },
        shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = Color.Transparent, contentColor = if (selected) Color.White else Color(0xFF9C9CA8), focusedContainerColor = Color.Transparent, focusedContentColor = Color.White),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(tvDp(3), Color.White), shape = shape)),
        contentPadding = PaddingValues(0.dp)) {
        Column(Modifier.width(IntrinsicSize.Max)) {
            Row(Modifier.height(tvDp(40)).padding(horizontal = tvDp(3)), verticalAlignment = Alignment.CenterVertically) {
                Text(text, fontSize = tvSp(20), maxLines = 1)
                if (badge > 0) Box(Modifier.padding(start = tvDp(7)).height(tvDp(19)).background(HongguoColors.Accent, RoundedCornerShape(tvDp(10))).padding(horizontal = tvDp(5)), contentAlignment = Alignment.Center) {
                    Text(if (badge > 99) "99+" else badge.toString(), fontSize = tvSp(12), color = Color.White)
                }
            }
            Box(Modifier.fillMaxWidth().height(tvDp(3)).background(if (selected) HongguoColors.Accent else Color.Transparent))
        }
    }
}

@Composable
internal fun LibraryFilter(text: String, selected: Boolean, onClick: () -> Unit, key: String) {
    val shape = RoundedCornerShape(tvDp(11))
    Button(onClick, Modifier.tvFocus(key).semantics { this.selected = selected }.heightIn(min = tvDp(46)),
        shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = if (selected) HongguoColors.Accent.copy(alpha = .12f) else Color(0xFF252631), contentColor = if (selected) Color(0xFFF97893) else Color(0xFFD5D5DF), focusedContainerColor = Color(0xFF252631), focusedContentColor = Color.White),
        border = ButtonDefaults.border(border = Border(BorderStroke(tvDp(2), if (selected) HongguoColors.Accent else Color(0xFF3D3E49)), shape = shape), focusedBorder = Border(BorderStroke(tvDp(3), Color.White), shape = shape)),
        contentPadding = PaddingValues(horizontal = tvDp(18), vertical = tvDp(8))) { Text(text, fontSize = tvSp(18), maxLines = 1) }
}

@Composable
internal fun LibraryHeadingTitle(text: String) = Text(text, fontSize = tvSp((LocalTvLayout.current.viewportWidth * .03f).toInt().coerceIn(28, 42)), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)

@Composable
internal fun FollowHeading(selected: String, unread: Int, onNotifications: () -> Unit, onFollowing: () -> Unit, onReservations: () -> Unit, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(tvDp(34)), verticalAlignment = Alignment.CenterVertically) {
            LibraryHeadingTitle(tvText("nav.follow"))
            Row(horizontalArrangement = Arrangement.spacedBy(tvDp(28)), verticalAlignment = Alignment.CenterVertically) {
                LibraryTab(tvText("follow.notifications"), selected == "notifications", onNotifications, "follow-tab:notifications", unread)
                LibraryTab(tvText("nav.follow"), selected == "following", onFollowing, "follow-tab:following")
                LibraryTab(tvText("nav.reservations"), selected == "reservations", onReservations, "follow-tab:reservations")
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(tvDp(10)), content = actions)
    }
}
