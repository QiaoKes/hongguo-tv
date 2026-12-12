package rocks.aston.hongguotv.core.data.migration

import android.annotation.SuppressLint
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Device proof for the origin-preserving reader; origin discovery is a separate upgrade gate. */
@RunWith(AndroidJUnit4::class)
class ChromiumPreferenceImporterTest {
    @SuppressLint("SetJavaScriptEnabled")
    @Test fun sameOriginReaderExportsOnlyAllowlistedPreferencesWithoutApplicationBundle() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation(); val context = instrumentation.targetContext
        val origin = "http://127.0.0.1:49193"; val loaded = CountDownLatch(1); val seeded = AtomicReference<String>()
        instrumentation.runOnMainSync {
            val web = WebView(context); web.settings.javaScriptEnabled = true; web.settings.domStorageEnabled = true; web.settings.blockNetworkLoads = true
            web.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    web.evaluateJavascript("localStorage.setItem('hongguo.account.phoneCountryCode','+852');localStorage.setItem('hongguo.lastAutoRecommendationSeries','7351234567890123456');localStorage.setItem('hongguo-notification-seen:7123456789','[\"follow:1:2:3\"]');localStorage.setItem('account-secret','must-never-export');true") { raw -> seeded.set(raw); web.destroy(); loaded.countDown() }
                }
            }
            web.loadDataWithBaseURL("$origin/", "<!doctype html><html></html>", "text/html", "utf-8", null)
        }
        assertTrue(loaded.await(10, TimeUnit.SECONDS))
        assertEquals("Seed must commit LocalStorage in the same-origin document", "true", seeded.get())
        try {
            val failure = AtomicReference<ChromiumPreferenceImporter.ReadDiagnostic>()
            val exported = withContext(Dispatchers.Main.immediate) { withTimeout(10_000) { ChromiumPreferenceImporter(context).readOrigin(origin, failure::set) } }
            assertNotNull("Origin reader failure: ${failure.get()}", exported)
            assertEquals(3, exported!!.size)
            assertEquals("+852", exported["hongguo.account.phoneCountryCode"])
            assertEquals("7351234567890123456", exported["hongguo.lastAutoRecommendationSeries"])
            assertEquals("[\"follow:1:2:3\"]", exported["hongguo-notification-seen:7123456789"])
            assertFalse(exported.containsKey("account-secret"))
        } finally {
            val cleaned = CountDownLatch(1)
            instrumentation.runOnMainSync {
                val web = WebView(context); web.settings.javaScriptEnabled = true; web.settings.domStorageEnabled = true; web.settings.blockNetworkLoads = true
                web.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        web.evaluateJavascript("localStorage.clear();true") { web.destroy(); cleaned.countDown() }
                    }
                }
                web.loadDataWithBaseURL("$origin/", "<!doctype html><html></html>", "text/html", "utf-8", null)
            }
            assertTrue(cleaned.await(10, TimeUnit.SECONDS))
        }
    }
}
