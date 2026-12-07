package rocks.aston.hongguotv

import org.junit.Assert.*
import org.junit.Test

class StartupDisplayStateTest {
    @Test fun recreationKeepsTheStartupChoiceAndLogicalViewport() {
        val retained = StartupDisplayState()
        val original = retained.capture(true, 960, 540)
        assertSame(original, retained.capture(false, 1920, 1080))
        assertEquals(StartupDisplayActivation(true, 960, 540), original)
    }

    @Test fun disabledStartupCannotBeEnabledByNavigationOrRecreation() {
        val retained = StartupDisplayState()
        assertFalse(retained.capture(false, 1280, 720).enabled)
        assertFalse(retained.capture(true, 1280, 720).enabled)
    }

    @Test fun aNewAppSessionReadsTheNewlySavedPreference() {
        assertTrue(StartupDisplayState().capture(true, 960, 540).enabled)
        assertFalse(StartupDisplayState().capture(false, 960, 540).enabled)
    }
}
