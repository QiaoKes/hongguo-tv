package rocks.aston.hongguotv.platform.tvhome

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.tvprovider.media.tv.TvContractCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class TvHomeChannelReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != TvContractCompat.ACTION_INITIALIZE_PROGRAMS && action != TvContractCompat.ACTION_PREVIEW_PROGRAM_BROWSABLE_DISABLED) return
        val pending = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                if (action == TvContractCompat.ACTION_INITIALIZE_PROGRAMS) TvHomeChannelManager.ensureDefaultChannel(context)
                else TvHomeChannelManager.removeProgram(context, intent)
            } finally { pending.finish(); scope.cancel() }
        }
    }
}
