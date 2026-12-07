package rocks.aston.hongguotv.platform.display

import android.view.Display
import android.view.Window

/**
 * One instance per Activity window. The caller retains the enabled startup snapshot
 * across Activity recreation; changing Settings never reapplies a new value here.
 */
class StartupDisplayPolicy {
    private var attempted = false
    private var requestedDisplayId: Int? = null
    private var originalModeId = 0
    private var request: DisplayModeRequest? = null

    /** Returns the requested mode only; Android may ignore the preference. */
    fun apply(window: Window, display: Display?, enabled: Boolean): DisplayModeRequest? {
        if (attempted) return request
        attempted = true
        val selected = StartupDisplayModeSelector.select(enabled, modes(display)) ?: return null
        val attributes = window.attributes
        originalModeId = attributes.preferredDisplayModeId
        requestedDisplayId = display?.displayId
        request = selected
        // This ID includes resolution and refresh. Do not add an independent rate hint.
        attributes.preferredDisplayModeId = selected.modeId
        window.attributes = attributes
        return selected
    }

    /** Remove only an invalid request we still own; never select a new mode mid-session. */
    fun clearInvalidRequest(window: Window, display: Display?) {
        val selected = request ?: return
        val available = modes(display)
        if (display?.displayId == requestedDisplayId && selected in available) return
        val attributes = window.attributes
        if (attributes.preferredDisplayModeId == selected.modeId) {
            attributes.preferredDisplayModeId = originalModeId.takeIf { id ->
                id == 0 || display?.displayId == requestedDisplayId && available.any { it.modeId == id }
            } ?: 0
            window.attributes = attributes
        }
        request = null
    }

    private fun modes(display: Display?): List<DisplayModeRequest> =
        display?.takeIf { it.isValid }?.supportedModes?.map { mode ->
            DisplayModeRequest(mode.modeId, mode.physicalWidth, mode.physicalHeight, mode.refreshRate)
        }.orEmpty()
}
