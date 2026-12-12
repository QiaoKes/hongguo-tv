package rocks.aston.hongguotv

import android.content.Context
import android.graphics.drawable.AnimatedVectorDrawable
import android.view.View
import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Text
import rocks.aston.hongguotv.core.designsystem.HongguoColors
import rocks.aston.hongguotv.core.designsystem.tvDp
import rocks.aston.hongguotv.core.designsystem.tvSp
import rocks.aston.hongguotv.core.designsystem.tvText

/** Original native TV startup artwork and 1400ms rotation, retained from the pre-Compose app. */
@Composable
internal fun StartupSplash() {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    Column(
        Modifier.fillMaxSize().background(HongguoColors.Background).padding(tvDp(24)),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        AndroidView(
            factory = ::StartupLogo,
            modifier = Modifier.size(tvDp(72)),
            onRelease = StartupLogo::release,
            update = { it.bind(lifecycle) },
        )
        Spacer(Modifier.height(tvDp(20)))
        Text(tvText("app.starting"), color = Color.White, fontSize = tvSp(22), textAlign = TextAlign.Center)
        Text(
            tvText("common.version", "version" to BuildConfig.VERSION_NAME),
            Modifier.padding(vertical = tvDp(8)),
            color = Color(0xFFA9A9B3), fontSize = tvSp(14), textAlign = TextAlign.Center,
        )
    }
}

/** Stops when covered by the background lifecycle or removed on success/failure. */
private class StartupLogo(context: Context) : ImageView(context) {
    private var lifecycle: Lifecycle? = null
    private val observer = LifecycleEventObserver { _, _ -> syncAnimation() }

    init {
        setImageDrawable(context.getDrawable(R.drawable.startup_loading))
        scaleType = ScaleType.FIT_CENTER
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun bind(next: Lifecycle) {
        if (lifecycle !== next) {
            lifecycle?.removeObserver(observer)
            lifecycle = next
            next.addObserver(observer)
        }
        syncAnimation()
    }

    fun release() {
        lifecycle?.removeObserver(observer)
        lifecycle = null
        syncAnimation()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncAnimation()
    }

    override fun onDetachedFromWindow() {
        (drawable as? AnimatedVectorDrawable)?.stop()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        syncAnimation()
    }

    private fun syncAnimation() {
        val animation = drawable as? AnimatedVectorDrawable ?: return
        if (isAttachedToWindow && windowVisibility == View.VISIBLE &&
            lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) == true
        ) {
            if (!animation.isRunning) animation.start()
        } else animation.stop()
    }
}
