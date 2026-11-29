package rocks.aston.hongguotv;

import android.os.Handler;
import android.os.Looper;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.FrameLayout;
import org.json.JSONObject;

/** One primary video decoder. The next source is prefetched without decoding. */
public final class MpvPlaybackPool implements MpvPlayerBridge.EventSink {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final WebView web;
    private final MpvPlayerBridge bridge;
    private volatile boolean available, destroyed;
    private boolean background;
    private String preparation = "";
    private Runnable expiry;

    MpvPlaybackPool(WebView web, FrameLayout parent) {
        this.web = web;
        bridge = new MpvPlayerBridge(web, parent, this);
        bridge.poolVisible(true);
    }
    @Override public void event(String id, String name, JSONObject detail) {
        if (destroyed) return;
        available = !background && bridge.poolCanPrepare();
        if ("error".equals(name)) cancelOnMain("", true);
        web.evaluateJavascript("window.HongguoNativePlayback&&window.HongguoNativePlayback.event("
            + JSONObject.quote(id) + "," + JSONObject.quote(name) + ","
            + (detail == null ? "{}" : detail.toString()) + ")", null);
    }
    @Override public void progress(String id, long position, long duration) {
        if (destroyed) return;
        available = !background && bridge.poolCanPrepare();
        web.evaluateJavascript("window.HongguoNativePlayback&&window.HongguoNativePlayback.progress("
            + JSONObject.quote(id) + "," + position + "," + duration + ")", null);
    }
    private static boolean validId(String id) { return id != null && id.matches("[A-Za-z0-9_-]{1,80}"); }
    @JavascriptInterface public boolean isAvailable() { return true; }
    @JavascriptInterface public String engine() { return "mpv"; }
    @JavascriptInterface public boolean canPrewarm() { return available && !destroyed; }
    // Demux prefetch is not a presented frame. The new session must still pass
    // FILE_LOADED / PLAYBACK_RESTART and the existing hardware output gate.
    @JavascriptInterface public boolean isPrepared(String ticket) { return false; }
    @JavascriptInterface public boolean canReplaceInPlace() { return bridge.canReplaceInPlace(); }
    @JavascriptInterface public boolean portraitBackdropSupported() { return true; }
    @JavascriptInterface public String diagnostics() { return bridge.diagnostics(); }
    @JavascriptInterface public String decoderMode() { return bridge.decoderMode(); }
    @JavascriptInterface public void requestDiagnosticSample(String id) { bridge.requestDiagnosticSample(id); }
    @JavascriptInterface public void capturePortraitBackdrop(String id, String ticket) { bridge.capturePortraitBackdrop(id, ticket); }
    @JavascriptInterface public void showLicenses() { bridge.showLicenses(); }

    @JavascriptInterface public void prepare(String ticket, String value) {
        if (!validId(ticket) || value == null || value.length() > 65536) return;
        final JSONObject data;
        try { data = new JSONObject(value); } catch (Exception ignored) { return; }
        String source = data.optString("source");
        if (!MediaUrlPolicy.valid(source)) return;
        handler.post(() -> {
            if (destroyed || background || !bridge.poolCanPrepare()) return;
            cancelOnMain("", true);
            if (!bridge.poolPrefetch(source)) return;
            preparation = ticket;
            expiry = () -> cancelOnMain(ticket, true);
            handler.postDelayed(expiry, 90000);
        });
    }
    @JavascriptInterface public void cancelPrepare(String ticket) {
        handler.post(() -> { if (!destroyed) cancelOnMain(ticket, true); });
    }
    private void cancelOnMain(String ticket, boolean abort) {
        if (ticket != null && !ticket.isEmpty() && !ticket.equals(preparation)) return;
        boolean pending = !preparation.isEmpty();
        preparation = "";
        if (expiry != null) handler.removeCallbacks(expiry);
        expiry = null;
        if (abort && pending) bridge.poolCancelPrefetch();
    }
    @JavascriptInterface public void play(String id, String value) {
        if (!validId(id)) return;
        handler.post(() -> {
            if (destroyed) return;
            // loadfile adopts the prefetched demuxer only for an exact URL.
            // Cancelling here would discard it just before the handoff.
            cancelOnMain("", false);
            available = false;
            bridge.play(id, value);
        });
    }
    @JavascriptInterface public void begin(String id) { bridge.begin(id); }
    @JavascriptInterface public void pause() { bridge.pause(); }
    @JavascriptInterface public void resume() { bridge.resume(); }
    @JavascriptInterface public void seekTo(double seconds) { bridge.seekTo(seconds); }
    @JavascriptInterface public void seekBy(int seconds) { bridge.seekBy(seconds); }
    @JavascriptInterface public void stop() {
        handler.post(() -> { if (!destroyed) { available = false; cancelOnMain("", true); bridge.stop(); } });
    }
    @JavascriptInterface public void setVolume(double value, boolean silent) { bridge.setVolume(value, silent); }
    @JavascriptInterface public void setSpeed(double value) { bridge.setSpeed(value); }
    @JavascriptInterface public void setDecoderMode(String value) {
        handler.post(() -> { if (!destroyed) { available = false; cancelOnMain("", true); bridge.setDecoderMode(value); } });
    }
    @JavascriptInterface public void bounds(float l, float t, float w, float h) { if (!destroyed) bridge.bounds(l, t, w, h); }
    public void onPause() {
        if (destroyed) return;
        background = true; available = false; cancelOnMain("", true); bridge.onPause();
    }
    public void onResume() {
        if (destroyed) return;
        background = false; bridge.onResume(); available = bridge.poolCanPrepare();
    }
    public void destroy() {
        if (destroyed) return;
        available = false; cancelOnMain("", true); destroyed = true;
        handler.removeCallbacksAndMessages(null);
        bridge.poolStopThenDestroy();
    }
}
