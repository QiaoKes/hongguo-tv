package rocks.aston.hongguotv;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.ViewTreeObserver;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.FrameLayout;
import org.json.JSONObject;

/** Two persistent, independent MPV clients. Only the foreground client owns JS events. */
public final class MpvPlaybackPool {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final WebView web;
    private final Slot[] slots = new Slot[2];
    private final MpvPrewarmState preparation = new MpvPrewarmState();
    private volatile Slot foreground;
    private volatile boolean available, destroyed;
    private boolean background;
    private double volume = 1;
    private boolean muted = true;
    private Runnable expiry;
    private long preparationDeadline;
    private static final class Prepared {
        final String ticket;
        final long deadline;
        Prepared(String ticket, long deadline) { this.ticket = ticket; this.deadline = deadline; }
    }
    private volatile Prepared prepared;

    private final class Slot implements MpvPlayerBridge.EventSink {
        final FrameLayout layer;
        final MpvPlayerBridge bridge;
        final MpvSlotLease lease = new MpvSlotLease();
        Slot(FrameLayout parent) {
            layer = new FrameLayout(web.getContext());
            parent.addView(layer, new FrameLayout.LayoutParams(-1, -1));
            layer.setAlpha(0f);
            // The pool alone owns the outer alpha. The bridge may freely
            // resize/show its inner holder while decoding a hidden standby.
            FrameLayout video = new FrameLayout(web.getContext());
            layer.addView(video, new FrameLayout.LayoutParams(-1, -1));
            bridge = new MpvPlayerBridge(web, video, this);
            bridge.poolVisible(false);
        }
        @Override public void event(String id, String name, JSONObject detail) {
            if (destroyed) return;
            if (foreground != this) {
                if ("frame".equals(name) && preparation.pending(id, now()) && bridge.poolReady()) {
                    preparation.ready(id, now());
                    prepared = new Prepared(id, preparationDeadline);
                }
                if ("error".equals(name) || "preparation_surface_lost".equals(name)) cancelOnMain(id);
                return;
            }
            available = !background && bridge.poolCanPrepare();
            if ("error".equals(name)) cancelOnMain("");
            web.evaluateJavascript("window.HongguoNativePlayback&&window.HongguoNativePlayback.event("
                + JSONObject.quote(id) + "," + JSONObject.quote(name) + ","
                + (detail == null ? "{}" : detail.toString()) + ")", null);
        }
        @Override public void progress(String id, long position, long duration) {
            if (destroyed || foreground != this) return;
            available = !background && bridge.poolCanPrepare();
            web.evaluateJavascript("window.HongguoNativePlayback&&window.HongguoNativePlayback.progress("
                + JSONObject.quote(id) + "," + position + "," + duration + ")", null);
        }
    }
    MpvPlaybackPool(WebView web, FrameLayout parent) {
        this.web = web;
        slots[0] = new Slot(parent); slots[1] = new Slot(parent);
        foreground = slots[0]; visible(foreground, true);
    }
    private static long now() { return SystemClock.elapsedRealtime(); }
    private void visible(Slot slot, boolean show) {
        slot.layer.setAlpha(show ? 1f : 0f);
        slot.bridge.poolVisible(show);
    }
    private void retireAfterFrameCommit(Slot old, Slot next) {
        final long lease = old.lease.current();
        final ViewTreeObserver observer = next.layer.getViewTreeObserver();
        final Runnable stop = () -> {
            if (!destroyed && foreground != old) old.lease.retire(lease, old.bridge::stop);
        };
        // View alpha/Surface transactions are submitted later than this UI
        // callback. Keep the muted, paused old Surface intact until then.
        final Runnable committed = () -> handler.post(stop);
        if (observer.isAlive() && next.layer.isHardwareAccelerated()) {
            observer.registerFrameCommitCallback(committed);
            next.layer.invalidate();
        }
        handler.postDelayed(() -> {
            if (observer.isAlive()) observer.unregisterFrameCommitCallback(committed);
            stop.run();
        }, 100);
    }
    private Slot standby() { return foreground == slots[0] ? slots[1] : slots[0]; }
    private static boolean validId(String id) { return id != null && id.matches("[A-Za-z0-9_-]{1,80}"); }
    private static JSONObject payload(String value) {
        if (value == null || value.length() > 65536) return null;
        try {
            JSONObject data = new JSONObject(value);
            return MediaUrlPolicy.valid(data.optString("source")) ? data : null;
        } catch (Exception ignored) { return null; }
    }
    @JavascriptInterface public boolean isAvailable() { return true; }
    @JavascriptInterface public String engine() { return "mpv"; }
    @JavascriptInterface public boolean canPrewarm() { return available && !destroyed; }
    @JavascriptInterface public boolean isPrepared(String ticket) {
        Prepared snapshot = prepared;
        return !destroyed && snapshot != null && snapshot.ticket.equals(ticket) && now() < snapshot.deadline;
    }
    @JavascriptInterface public boolean canReplaceInPlace() { return foreground.bridge.canReplaceInPlace(); }
    @JavascriptInterface public boolean portraitBackdropSupported() { return true; }
    @JavascriptInterface public String diagnostics() { return foreground.bridge.diagnostics(); }
    @JavascriptInterface public String decoderMode() { return foreground.bridge.decoderMode(); }
    @JavascriptInterface public void requestDiagnosticSample(String id) { foreground.bridge.requestDiagnosticSample(id); }
    @JavascriptInterface public void capturePortraitBackdrop(String id, String ticket) { foreground.bridge.capturePortraitBackdrop(id, ticket); }
    @JavascriptInterface public void showLicenses() { foreground.bridge.showLicenses(); }

    @JavascriptInterface public void prepare(String ticket, String value) {
        if (!validId(ticket)) return;
        JSONObject data = payload(value);
        if (data == null) return;
        handler.post(() -> {
            if (destroyed || background || !foreground.bridge.poolCanPrepare()) return;
            cancelOnMain("");
            Slot target = standby();
            if (!target.bridge.poolHardwareEligible()) return;
            try { data.put("paused", true); } catch (Exception ignored) { return; }
            preparationDeadline = now() + MpvPrewarmState.TTL_MS;
            preparation.prepare(ticket, data.optString("source"),
                PlaybackStart.positionMs(data.optDouble("start_position", 0), false), decoderMode(), now());
            target.lease.reuse();
            visible(target, false);
            target.bridge.poolPrepare(ticket, data);
            expiry = () -> cancelOnMain(ticket);
            handler.postDelayed(expiry, MpvPrewarmState.TTL_MS);
        });
    }
    @JavascriptInterface public void cancelPrepare(String ticket) {
        handler.post(() -> { if (!destroyed) cancelOnMain(ticket == null ? "" : ticket); });
    }
    private void cancelOnMain(String ticket) {
        if (!preparation.cancel(ticket)) return;
        prepared = null;
        if (expiry != null) handler.removeCallbacks(expiry);
        expiry = null;
        Slot old = standby(); old.lease.reuse(); visible(old, false);
        old.bridge.poolDeactivate(); old.bridge.stop();
    }
    @JavascriptInterface public void play(String id, String value) {
        if (!validId(id)) return;
        JSONObject data = payload(value);
        if (data == null) {
            handler.post(() -> { if (!destroyed) { cancelOnMain(""); foreground.bridge.play(id, value); } });
            return;
        }
        handler.post(() -> {
            if (destroyed) return;
            long start = PlaybackStart.positionMs(data.optDouble("start_position", 0), false);
            Slot next = standby();
            if (!background && preparation.matches(data.optString("source"), start, decoderMode(), now())
                    && next.bridge.poolReady()) {
                Slot previous = foreground;
                previous.bridge.poolDeactivate();
                visible(previous, false);
                prepared = null;
                preparation.cancel("");
                if (expiry != null) handler.removeCallbacks(expiry);
                expiry = null;
                next.lease.reuse();
                foreground = next;
                next.layer.bringToFront(); visible(next, true);
                if (next.bridge.poolPromote(id, data, volume, muted)) {
                    retireAfterFrameCommit(previous, next);
                    // Release the retired decoder through its existing stop fence,
                    // retaining the client for the next preparation.
                    available = next.bridge.poolCanPrepare();
                    return;
                }
                previous.bridge.stop();
                available = false;
            }
            cancelOnMain("");
            foreground.lease.reuse();
            visible(foreground, true);
            foreground.bridge.play(id, value);
        });
    }
    @JavascriptInterface public void begin(String id) { handler.post(() -> { if (!destroyed) foreground.bridge.begin(id); }); }
    @JavascriptInterface public void pause() { handler.post(() -> { if (!destroyed) foreground.bridge.pause(); }); }
    @JavascriptInterface public void resume() { handler.post(() -> { if (!destroyed) foreground.bridge.resume(); }); }
    @JavascriptInterface public void seekTo(double seconds) { handler.post(() -> { if (!destroyed) foreground.bridge.seekTo(seconds); }); }
    @JavascriptInterface public void seekBy(int seconds) { handler.post(() -> { if (!destroyed) foreground.bridge.seekBy(seconds); }); }
    @JavascriptInterface public void stop() {
        handler.post(() -> { if (destroyed) return; available = false; cancelOnMain(""); visible(foreground, false); foreground.bridge.stop(); });
    }
    @JavascriptInterface public void setVolume(double value, boolean silent) {
        if (!Double.isFinite(value)) return;
        handler.post(() -> {
            if (destroyed) return;
            volume = Math.max(0, Math.min(1, value)); muted = silent;
            foreground.bridge.setVolume(volume, muted);
        });
    }
    @JavascriptInterface public void setSpeed(double value) {
        if (!Double.isFinite(value) || value <= 0 || value > 4) return;
        handler.post(() -> { if (!destroyed) foreground.bridge.setSpeed(value); });
    }
    @JavascriptInterface public void setDecoderMode(String value) {
        handler.post(() -> {
            if (destroyed) return;
            available = false; cancelOnMain("");
            for (Slot slot : slots) slot.bridge.setDecoderMode(value);
        });
    }
    @JavascriptInterface public void bounds(float l, float t, float w, float h) {
        if (!destroyed) for (Slot slot : slots) slot.bridge.bounds(l, t, w, h);
    }
    public void onPause() {
        if (destroyed) return;
        background = true; available = false; cancelOnMain("");
        for (Slot slot : slots) slot.bridge.onPause();
    }
    public void onResume() {
        if (destroyed) return;
        background = false;
        for (Slot slot : slots) slot.bridge.onResume();
        available = foreground.bridge.poolCanPrepare();
    }
    public void destroy() {
        if (destroyed) return;
        prepared = null; available = false; cancelOnMain(""); destroyed = true;
        handler.removeCallbacksAndMessages(null);
        for (Slot slot : slots) { slot.lease.reuse(); slot.bridge.poolStopThenDestroy(); }
    }
}
