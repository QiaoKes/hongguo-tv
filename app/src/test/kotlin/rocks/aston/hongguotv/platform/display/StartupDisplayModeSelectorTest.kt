package rocks.aston.hongguotv.platform.display

import org.junit.Assert.*
import org.junit.Test

class StartupDisplayModeSelectorTest {
    private fun mode(id: Int, rate: Float = 60f, width: Int = 3840, height: Int = 2160) =
        DisplayModeRequest(id, width, height, rate)

    @Test fun disabledDoesNotRequestEvenAnAvailable4KMode() {
        assertNull(StartupDisplayModeSelector.select(false, listOf(mode(1))))
    }

    @Test fun choosesReal4K60OverFractionalAndHighRefreshAlternatives() {
        val desired = mode(4)
        val modes = listOf(mode(1, width = 1920, height = 1080), mode(2, 120f), mode(3, 59.94f), desired)
        assertSame(desired, StartupDisplayModeSelector.select(true, modes))
    }

    @Test fun fractional4KModeKeepsItsActualRateAndIdentity() {
        val fractional = mode(7, 59.94f)
        val selected = StartupDisplayModeSelector.select(true, listOf(fractional))
        assertSame(fractional, selected)
        assertEquals(59.94f, selected!!.refreshRate, 0f)
    }

    @Test fun noCompatible4K60LeavesResolutionAndRefreshToSystem() {
        val otherModes = listOf(
            mode(1, width = 1920, height = 1080),
            mode(2, 50f), mode(3, 120f),
            mode(4, width = 4096), mode(5, width = 2160, height = 3840),
        )
        assertNull(StartupDisplayModeSelector.select(true, otherModes))
        assertNull(StartupDisplayModeSelector.select(true, emptyList()))
    }

    @Test fun rejectsInvalidIdentitiesDimensionsAndRatesInsteadOfFabricatingModes() {
        val malformed = listOf(
            mode(0), mode(-1), mode(1, width = 0), mode(2, height = -1),
            mode(3, Float.NaN), mode(4, Float.POSITIVE_INFINITY), mode(5, Float.NEGATIVE_INFINITY),
            mode(6, 0f), mode(7, 59.7f), mode(8, 60.2f),
        )
        assertNull(StartupDisplayModeSelector.select(true, malformed))
    }

    @Test fun equalQualityModesChooseTheSameIdRegardlessOfEnumerationOrder() {
        val first = mode(3)
        val second = mode(9)
        assertSame(first, StartupDisplayModeSelector.select(true, listOf(second, first)))
        assertSame(first, StartupDisplayModeSelector.select(true, listOf(first, second)))
    }
}
