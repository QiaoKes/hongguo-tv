package rocks.aston.hongguotv.core.data.migration

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.webkit.*
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

/** Upgrade-only reader. It runs no application bundle and every network request is blocked. */
class ChromiumPreferenceImporter(private val context: Context) {
    internal enum class ReadFailure { ORIGIN, NAVIGATION, MAIN_FRAME, DOCUMENT_ORIGIN, STORAGE_SECURITY, STORAGE_ACCESS, SERIALIZATION, SCRIPT, RESPONSE }
    internal enum class ReadDocument { EXPECTED, BLANK, DATA, ERROR, OTHER }
    internal enum class MainRequest { NONE, EXPECTED, DATA, OTHER }
    internal data class ReadDiagnostic(
        val failure: ReadFailure,
        val originMatches: Boolean? = null,
        val documentAboutBlank: Boolean? = null,
        val callbackAboutBlank: Boolean = false,
        val pageCallbacks: Int = 0,
        val document: ReadDocument? = null,
        val mainRequest: MainRequest = MainRequest.NONE,
        val virtualDocumentPassed: Boolean = false,
    )
    data class Export(
        val values: Map<String, String>,
        val originsRead: Int,
        val complete: Boolean,
        val conflicts: Set<String> = emptySet(),
        val byOrigin: Map<String, Map<String, String>> = emptyMap(),
    )

    suspend fun export(): Export {
        val directory = File(context.applicationInfo.dataDir, "app_webview/Default/Local Storage")
        if(!directory.exists()) return Export(emptyMap(), 0, true)
        val origins = withContext(Dispatchers.Main.immediate) {
            withTimeoutOrNull(5000) { suspendCancellableCoroutine<Set<String>> { continuation -> WebStorage.getInstance().getOrigins { values ->
                if(continuation.isActive) continuation.resume(values.keys.filterIsInstance<String>().filter(::allowedOrigin).toSet()) {}
            } } }.orEmpty()
        }.toMutableSet()
        // Chromium's quota API does not list LocalStorage-only origins on all WebView releases.
        // Origin metadata is ASCII even though stored values may be UTF-16 or Snappy compressed.
        withContext(Dispatchers.IO) {
            directory.walkTopDown().filter { it.isFile && it.extension in setOf("log", "ldb", "sqlite", "db") && it.length() <= 32L * 1024 * 1024 }.forEach { file ->
                val bytes = file.readBytes().toString(Charsets.ISO_8859_1)
                Regex("https?://(?:127\\.0\\.0\\.1|localhost):[0-9]{1,5}").findAll(bytes).forEach { match -> if(allowedOrigin(match.value)) origins.add(match.value) }
            }
        }
        if(origins.isEmpty()) return Export(emptyMap(), 0, false)
        val values = linkedMapOf<String, String>(); val conflicts = linkedSetOf<String>(); val byOrigin = linkedMapOf<String, Map<String, String>>(); var read = 0; var complete = true
        // Read states are a union so the upgrade never resurrects dismissed notifications.
        // Chromium does not expose last-use ordering; conflicting scalar values stay explicit.
        origins.sorted().forEach { origin ->
            val result = withContext(Dispatchers.Main.immediate) { withTimeoutOrNull(5000) { readOrigin(origin) } }
            if(result == null) complete = false else {
                read++; byOrigin[origin] = result
                result.forEach { (key, value) -> if(key.startsWith("hongguo-notification-seen:")) values[key] = mergeSeen(values[key], value) else {
                    if(values[key] != null && values[key] != value) conflicts.add(key)
                    values[key] = value
                } }
            }
        }
        return Export(values, read, complete, conflicts, byOrigin)
    }

    @SuppressLint("SetJavaScriptEnabled")
    internal suspend fun readOrigin(origin: String, onFailure: (ReadDiagnostic) -> Unit = {}): Map<String, String>? = suspendCancellableCoroutine { continuation ->
        if(!allowedOrigin(origin)) {
            onFailure(ReadDiagnostic(ReadFailure.ORIGIN))
            continuation.resume(null) {}
            return@suspendCancellableCoroutine
        }
        val view = WebView(context.applicationContext)
        val finished = AtomicBoolean()
        val mainRequest = AtomicReference(MainRequest.NONE)
        val virtualDocumentPassed = AtomicBoolean()
        val documentUrl = "$origin/"
        val document = "<!doctype html><html><head><meta charset='utf-8'></head><body></body></html>"
        var pageCallbacks = 0
        fun finish(result: Map<String, String>?, failure: ReadDiagnostic? = null) {
            if(!finished.compareAndSet(false, true)) return
            failure?.let(onFailure)
            view.stopLoading(); view.destroy()
            if(continuation.isActive) continuation.resume(result) {}
        }
        continuation.invokeOnCancellation { android.os.Handler(android.os.Looper.getMainLooper()).post { if(finished.compareAndSet(false, true)) { view.stopLoading(); view.destroy() } } }
        view.settings.apply {
            javaScriptEnabled = true; domStorageEnabled = true; blockNetworkLoads = true
            allowFileAccess = false; allowContentAccess = false; javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                if(request?.isForMainFrame == true) {
                    val kind = when {
                        request.url.toString() == documentUrl -> MainRequest.EXPECTED
                        request.url.scheme == "data" -> MainRequest.DATA
                        else -> MainRequest.OTHER
                    }
                    mainRequest.set(kind)
                    // Keep WebView's own in-memory data loader and its base-origin metadata.
                    // blockNetworkLoads still forbids a network fallback for the virtual URL.
                    if(request.method == "GET" && kind != MainRequest.OTHER) {
                        virtualDocumentPassed.set(true)
                        return null
                    }
                }
                return WebResourceResponse("text/plain", "utf-8", 403, "Blocked during migration", emptyMap(), ByteArrayInputStream(ByteArray(0)))
            }
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) { if(url != null && url != "about:blank" && url != origin && !url.startsWith("$origin/")) finish(null, ReadDiagnostic(ReadFailure.NAVIGATION, pageCallbacks = pageCallbacks)) }
            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) { if(request?.isForMainFrame == true) finish(null, ReadDiagnostic(ReadFailure.MAIN_FRAME, pageCallbacks = pageCallbacks)) }
            override fun onPageFinished(view: WebView?, url: String?) {
                if(finished.get()) return
                pageCallbacks++
                view?.evaluateJavascript(readerScript(origin)) { raw ->
                    val payload = runCatching {
                        val encoded = Json.parseToJsonElement(raw) as? JsonPrimitive ?: return@runCatching null
                        Json.parseToJsonElement(encoded.content) as? JsonObject
                    }.getOrNull()
                    val reason = (payload?.get("failure") as? JsonPrimitive)?.content
                    val result = if(reason == null) runCatching { (payload?.get("values") as? JsonObject)?.mapValues { (it.value as JsonPrimitive).content } }.getOrNull() else null
                    val failure = when {
                        result != null -> null
                        raw == "null" -> ReadFailure.SCRIPT
                        reason != null -> ReadFailure.entries.firstOrNull { it.name == reason } ?: ReadFailure.RESPONSE
                        else -> ReadFailure.RESPONSE
                    }
                    finish(result, failure?.let { ReadDiagnostic(it, (payload?.get("originMatches") as? JsonPrimitive)?.booleanOrNull, (payload?.get("aboutBlank") as? JsonPrimitive)?.booleanOrNull, url == "about:blank", pageCallbacks, ReadDocument.entries.firstOrNull { item -> item.name == (payload?.get("document") as? JsonPrimitive)?.content }, mainRequest.get(), virtualDocumentPassed.get()) })
                }
            }
        }
        // HTTP cache modes are deliberately left at their default for this in-memory load.
        view.loadDataWithBaseURL(documentUrl, document, "text/html", "utf-8", null)
    }
    private fun readerScript(origin: String): String = """
        (function(){
          var originMatches=false,aboutBlank=false,documentKind='OTHER';
          function failed(kind){return JSON.stringify({failure:kind,originMatches:originMatches,aboutBlank:aboutBlank,document:documentKind});}
          try{
            originMatches=location.origin===${JsonPrimitive(origin)};aboutBlank=location.href==='about:blank';
            documentKind=originMatches?'EXPECTED':aboutBlank?'BLANK':location.protocol==='data:'?'DATA':location.protocol==='chrome-error:'?'ERROR':'OTHER';
            var out={},storage;
            try{
              storage=window.localStorage;
              for(var i=0;i<storage.length;i++){
                var k=storage.key(i);
                if(k==='hongguo.account.phoneCountryCode'||k==='hongguo.lastAutoRecommendationSeries'||/^hongguo-notification-seen:[0-9]{1,32}${'$'}/.test(k)){
                  var v=storage.getItem(k);if(typeof v==='string'&&v.length<=65536)out[k]=v;
                }
              }
            }catch(e){return failed(e&&e.name==='SecurityError'?'STORAGE_SECURITY':'STORAGE_ACCESS');}
            if(!originMatches)return failed('DOCUMENT_ORIGIN');
            try{return JSON.stringify({values:out});}catch(e){return '{"failure":"SERIALIZATION"}';}
          }catch(e){return '{"failure":"SCRIPT"}';}
        })()
    """.trimIndent()
    private fun allowedOrigin(value: String): Boolean = Regex("http://(?:127\\.0\\.0\\.1|localhost):[0-9]{1,5}").matches(value) && value.substringAfterLast(':').toIntOrNull() in 1..65535
    private fun mergeSeen(first: String?, second: String): String {
        if(first == null) return second
        return runCatching {
            val a = Json.parseToJsonElement(first); val b = Json.parseToJsonElement(second)
            when { a is JsonArray && b is JsonArray -> JsonArray((a + b).distinct()).toString(); a is JsonObject && b is JsonObject -> JsonObject(a + b).toString(); else -> second }
        }.getOrDefault(second)
    }
}
