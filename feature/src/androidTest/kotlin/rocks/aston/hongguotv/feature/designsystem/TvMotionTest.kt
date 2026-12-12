package rocks.aston.hongguotv.feature.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import rocks.aston.hongguotv.core.designsystem.rememberTvContentMotion

class TvMotionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun onlyAcceptedManualSelectionsMoveAndReverseWithoutWaiting() {
        val index = mutableIntStateOf(2)
        val pending = mutableStateOf(false)
        val manual = mutableStateOf(true)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Box(Modifier.padding(30.dp)) {
                Box(rememberTvContentMotion(index.intValue, manual.value, pending.value)
                    .size(20.dp).testTag("title"))
            }
        }
        fun top() = compose.onNodeWithTag("title").getUnclippedBoundsInRoot().top.value
        val rest = top()
        pending.value = true
        index.intValue = 3
        compose.mainClock.advanceTimeBy(48)
        assertEquals(rest, top(), .5f)
        pending.value = false
        compose.mainClock.advanceTimeBy(48)
        assertTrue(top() > rest)
        index.intValue = 2
        compose.mainClock.advanceTimeBy(48)
        assertTrue(top() < rest)
        compose.mainClock.advanceTimeBy(200)
        assertEquals(rest, top(), .5f)
        manual.value = false
        index.intValue = 3
        compose.mainClock.advanceTimeBy(32)
        assertEquals(rest, top(), .5f)
    }
}
