package rocks.aston.hongguotv.feature.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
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
import rocks.aston.hongguotv.core.designsystem.*

/** Baseline heading tabs and rectangular filters retain independent TV focus rings. */
@Composable
internal fun LibraryTab(text: String, selected: Boolean, onClick: () -> Unit, key: String, badge: Int = 0) {
    val shape = RoundedCornerShape(tvDp(5))
    Button(onClick, Modifier.tvFocus(key).semantics { this.selected = selected }.width(IntrinsicSize.Max).height(IntrinsicSize.Min),
        shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = Color.Transparent, contentColor = if (selected) Color.White else Color(0xFF9C9CA8), focusedContainerColor = Color.Transparent, focusedContentColor = Color.White),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(tvDp(3), Color.White), shape = shape)),
        contentPadding = PaddingValues(0.dp)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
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
}

@Composable
internal fun LibraryFilter(text: String, selected: Boolean, onClick: () -> Unit, key: String) {
    val shape = RoundedCornerShape(tvDp(11))
    Button(onClick, Modifier.tvFocus(key).semantics { this.selected = selected }.heightIn(min = tvDp(46)).width(IntrinsicSize.Max).height(IntrinsicSize.Min),
        shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = if (selected) HongguoColors.Accent.copy(alpha = .12f) else Color(0xFF252631), contentColor = if (selected) Color(0xFFF97893) else Color(0xFFD5D5DF), focusedContainerColor = Color(0xFF252631), focusedContentColor = Color.White),
        border = ButtonDefaults.border(border = Border(BorderStroke(tvDp(2), if (selected) HongguoColors.Accent else Color(0xFF3D3E49)), shape = shape), focusedBorder = Border(BorderStroke(tvDp(3), Color.White), shape = shape)),
        contentPadding = PaddingValues(horizontal = tvDp(18), vertical = tvDp(8))) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text, fontSize = tvSp(18), maxLines = 1) }
    }
}

/** Favorites/likes and reservation status use the baseline's filled round filters. */
@Composable
internal fun LibraryPillFilter(text: String, selected: Boolean, onClick: () -> Unit, key: String, reservation: Boolean = false) {
    val shape = RoundedCornerShape(tvDp(if (reservation) 22 else 20))
    Button(onClick, Modifier.tvFocus(key).semantics { this.selected = selected }.then(if (reservation) Modifier.widthIn(min = tvDp(94)) else Modifier).heightIn(min = tvDp(if (reservation) 42 else 40)).width(IntrinsicSize.Max).height(IntrinsicSize.Min),
        shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = if (selected) HongguoColors.Accent else Color(0xFF20212A), contentColor = if (selected) Color.White else Color(0xFFBFC0CB), focusedContainerColor = if (selected) HongguoColors.Accent else Color(0xFF20212A), focusedContentColor = Color.White),
        border = ButtonDefaults.border(border = Border(BorderStroke(tvDp(1), if (selected) HongguoColors.Accent else Color(0xFF3D3E4C)), shape = shape), focusedBorder = Border(BorderStroke(tvDp(3), Color.White), shape = shape)),
        contentPadding = PaddingValues(horizontal = tvDp(if (reservation) 20 else 18), vertical = 0.dp)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text, fontSize = tvSp(16), maxLines = 1) }
    }
}

@Composable
internal fun LibraryToolbarButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, focusKey: String? = null) {
    val shape = RoundedCornerShape(tvDp(10))
    Button(onClick, modifier.heightIn(min = tvDp(42)).tvFocus(focusKey).width(IntrinsicSize.Max).height(IntrinsicSize.Min), enabled = enabled,
        shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = Color(0xFF252631), focusedContainerColor = HongguoColors.Accent),
        border = ButtonDefaults.border(border = Border(BorderStroke(tvDp(1), Color(0xFF454652)), shape = shape), focusedBorder = Border(BorderStroke(tvDp(3), Color.White), shape = shape)),
        contentPadding = PaddingValues(horizontal = tvDp(22), vertical = 0.dp)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text, fontSize = tvSp(16), maxLines = 1) }
    }
}

@Composable
internal fun LibraryRemoveButton(onClick: () -> Unit, enabled: Boolean, focusKey: String, onFocused: () -> Unit) {
    val shape = RoundedCornerShape(tvDp(8))
    Button(onClick, Modifier.padding(top = tvDp(6)).fillMaxWidth().heightIn(min = tvDp(38)).tvFocus(focusKey, onFocused).width(IntrinsicSize.Max).height(IntrinsicSize.Min), enabled = enabled,
        shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = Color(0xFF45232B), contentColor = Color(0xFFFFB1BD), focusedContainerColor = Color(0xFF45232B), focusedContentColor = Color(0xFFFFB1BD)),
        border = ButtonDefaults.border(border = Border(BorderStroke(tvDp(1), Color(0xFF75404D)), shape = shape), focusedBorder = Border(BorderStroke(tvDp(3), Color.White), shape = shape)),
        contentPadding = PaddingValues(horizontal = tvDp(12), vertical = 0.dp)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(tvText("ui.remove"), fontSize = tvSp(16), maxLines = 1) }
    }
}

@Composable
internal fun LibraryFilledAction(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, focusKey: String? = null, onFocused: (() -> Unit)? = null, compact: Boolean = false) {
    val shape = RoundedCornerShape(tvDp(if (compact) 8 else 9))
    Button(onClick, modifier.widthIn(min = tvDp(if (compact) 94 else 110)).heightIn(min = tvDp(if (compact) 39 else 48)).tvFocus(focusKey, onFocused).width(IntrinsicSize.Max).height(IntrinsicSize.Min), enabled = enabled,
        shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = HongguoColors.Accent, focusedContainerColor = HongguoColors.Accent),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(tvDp(3), Color.White), shape = shape)),
        contentPadding = PaddingValues(horizontal = tvDp(if (compact) 13 else 18), vertical = tvDp(if (compact) 0 else 10))) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text, fontSize = tvSp(if (compact) 16 else 17), fontWeight = if (compact) FontWeight.Bold else FontWeight.Normal, maxLines = 1) }
    }
}

@Composable
internal fun LibraryEmpty(title: String, discover: () -> Unit) {
    val border = tvDp(1)
    val radius = tvDp(16)
    val icon = remember { PathParser().parsePathString("M4 12a8 8 0 1 0 2.3-5.7M4 5v5h5M12 7v5l3 2").toPath() }
    Column(Modifier.fillMaxWidth().heightIn(min = tvDp(280)).drawBehind {
        drawRoundRect(Color(0xFF393A46), cornerRadius = CornerRadius(radius.toPx()), style = Stroke(border.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4 * border.toPx(), 4 * border.toPx()))))
    }.padding(tvDp(28)), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(tvDp(14), Alignment.CenterVertically)) {
        Canvas(Modifier.size(tvDp(48))) { scale(size.width / 24f, size.height / 24f, pivot = androidx.compose.ui.geometry.Offset.Zero) { drawPath(icon, HongguoColors.Accent, style = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)) } }
        Text(title, color = Color(0xFFDDDDE6), fontSize = tvSp(21), fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        LibraryToolbarButton(tvText("library.findDrama"), discover, focusKey = "library:discover")
    }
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
