package rocks.aston.hongguotv.platform.tvhome

import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Read-only Intent parsing; never changes launcher/provider/user preference state. */
@RunWith(AndroidJUnit4::class)
class TvHomeLaunchIntentTest {
    @Test fun launcherPlayRetainsOpaqueIdAndBoundedTitle() {
        val uri = Uri.parse("hongguo://play").buildUpon().appendQueryParameter("series_id", "7690163276214176792")
            .appendQueryParameter("title", "x".repeat(121)).build()
        val launch = TvHomeChannelManager.parseLaunchIntent(Intent(Intent.ACTION_VIEW, uri))
        assertEquals("7690163276214176792", launch?.seriesId)
        assertEquals(120, launch?.title?.length)
    }
    @Test fun unrelatedOrInvalidLaunchesCannotSelectAProgram() {
        assertNull(TvHomeChannelManager.parseLaunchIntent(null))
        assertNull(TvHomeChannelManager.parseLaunchIntent(Intent(Intent.ACTION_MAIN, Uri.parse("hongguo://play?series_id=12"))))
        for (uri in listOf("https://play?series_id=12", "hongguo://home", "hongguo://play?series_id=0", "hongguo://play?series_id=12%2F3")) {
            assertNull(TvHomeChannelManager.parseLaunchIntent(Intent(Intent.ACTION_VIEW, Uri.parse(uri))))
        }
    }
}
