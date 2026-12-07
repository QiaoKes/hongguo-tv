package rocks.aston.hongguotv

import androidx.lifecycle.ViewModel

data class StartupDisplayActivation(val enabled: Boolean, val widthDp: Int, val heightDp: Int)

/** Retained across configuration recreation; a new app session reads the saved choice. */
class StartupDisplayState : ViewModel() {
    private var activation: StartupDisplayActivation? = null

    fun capture(enabled: Boolean, widthDp: Int, heightDp: Int): StartupDisplayActivation =
        activation ?: StartupDisplayActivation(enabled, widthDp, heightDp).also { activation = it }
}
