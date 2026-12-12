package rocks.aston.hongguotv.core.designsystem

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.tv.material3.ButtonDefaults

/** Frame-clock driven feedback. Navigation and media never wait for animation completion. */
object TvMotion {
    val rail = tween<Float>(80, easing = LinearOutSlowInEasing)
    val focus = tween<Float>(100, easing = LinearOutSlowInEasing)
    val travel = tween<Float>(145, easing = FastOutSlowInEasing)
    val scroll = tween<Float>(165, easing = LinearOutSlowInEasing)

    fun animateFocus(repeating: Boolean, scrolling: Boolean) = !repeating && !scrolling

    @Composable
    fun buttonScale() = ButtonDefaults.scale(focusedScale = 1.018f, pressedScale = .985f)
}

private class PreviousIndex(var value: Int)

/** Share one translation across the incoming labels without retaining an outgoing tree. */
@Composable
fun rememberTvContentMotion(index: Int, enabled: Boolean, pending: Boolean = false): Modifier {
    val previous = remember { PreviousIndex(index) }
    if (pending) return Modifier
    val direction = remember(index, enabled) {
        if (enabled && previous.value >= 0 && index >= 0) index.compareTo(previous.value) else 0
    }
    SideEffect { previous.value = index }
    if (direction == 0) return Modifier
    val offset = remember(index) { Animatable(direction.toFloat()) }
    LaunchedEffect(offset) { offset.animateTo(0f, TvMotion.travel) }
    val distance = tvDp(14)
    return remember(offset, distance) {
        Modifier.graphicsLayer { translationY = distance.toPx() * offset.value }
    }
}
