package rocks.aston.hongguotv;

import android.content.Context;
import android.content.SharedPreferences;
import android.webkit.JavascriptInterface;
import java.util.Locale;

/** Local UI and playback settings survive restarts even when the core port changes. */
final class PlaybackPreferences {
    private final SharedPreferences preferences;

    PlaybackPreferences(Context context) {
        preferences = context.getSharedPreferences("playback", Context.MODE_PRIVATE);
    }

    @JavascriptInterface
    public String read() { return preferences.getString("settings", "{}"); }

    @JavascriptInterface
    public void write(String value) {
        if (value == null || value.length() > 4096) throw new IllegalArgumentException("invalid preferences");
        if (!preferences.edit().putString("settings", value).commit()) {
            throw new IllegalStateException("preferences were not saved");
        }
    }

    @JavascriptInterface
    public String readSidebarDisplay() {
        return preferences.getString("sidebarDisplay", "expanded");
    }

    @JavascriptInterface
    public void writeSidebarDisplay(String value) {
        if (!"expanded".equals(value) && !"icons".equals(value)) {
            throw new IllegalArgumentException("invalid sidebar display");
        }
        if (!preferences.edit().putString("sidebarDisplay", value).commit()) {
            throw new IllegalStateException("sidebar display was not saved");
        }
    }

    @JavascriptInterface
    public String readStartupPage() {
        return preferences.getString("startupPage", "recommend");
    }

    @JavascriptInterface
    public void writeStartupPage(String value) {
        if (!"recommend".equals(value) && !"rank".equals(value) && !"new".equals(value) &&
                !"history".equals(value) && !"favorites".equals(value)) {
            throw new IllegalArgumentException("invalid startup page");
        }
        if (!preferences.edit().putString("startupPage", value).commit()) {
            throw new IllegalStateException("startup page was not saved");
        }
    }

    @JavascriptInterface
    public String readLocale() {
        return preferences.getString("locale", "zh-CN");
    }

    @JavascriptInterface
    public boolean hasLocaleOverride() {
        return preferences.contains("locale");
    }

    @JavascriptInterface
    public String readSystemLocale() {
        return Locale.getDefault().toLanguageTag();
    }

    @JavascriptInterface
    public void writeLocale(String value) {
        if (!"zh-CN".equals(value) && !"zh-TW".equals(value) && !"ja-JP".equals(value)) {
            throw new IllegalArgumentException("invalid locale");
        }
        if (!preferences.edit().putString("locale", value).commit()) {
            throw new IllegalStateException("locale was not saved");
        }
    }

    @JavascriptInterface
    public String readAutoCinema() {
        return preferences.getString("autoCinema", "enabled");
    }

    @JavascriptInterface
    public void writeAutoCinema(String value) {
        if (!"enabled".equals(value) && !"disabled".equals(value)) {
            throw new IllegalArgumentException("invalid auto cinema preference");
        }
        if (!preferences.edit().putString("autoCinema", value).commit()) {
            throw new IllegalStateException("auto cinema preference was not saved");
        }
    }

    @JavascriptInterface
    public String readRecommendationAutoCinema() {
        return preferences.getString("recommendationAutoCinema", "disabled");
    }

    @JavascriptInterface
    public void writeRecommendationAutoCinema(String value) {
        if (!"enabled".equals(value) && !"disabled".equals(value)) {
            throw new IllegalArgumentException("invalid recommendation auto cinema preference");
        }
        if (!preferences.edit().putString("recommendationAutoCinema", value).commit()) {
            throw new IllegalStateException("recommendation auto cinema preference was not saved");
        }
    }

    @JavascriptInterface
    public String readRecommendationDirection() {
        return preferences.getString("recommendationDirection", "all");
    }

    @JavascriptInterface
    public void writeRecommendationDirection(String value) {
        if (!"all".equals(value) && !"landscape".equals(value) && !"portrait".equals(value)) {
            throw new IllegalArgumentException("invalid recommendation direction");
        }
        if (!preferences.edit().putString("recommendationDirection", value).commit()) {
            throw new IllegalStateException("recommendation direction was not saved");
        }
    }

    @JavascriptInterface
    public String readPlaybackMenuHint() {
        return preferences.getString("playbackMenuHint", "unseen");
    }

    @JavascriptInterface
    public void writePlaybackMenuHint(String value) {
        if (!"seen".equals(value) && !"unseen".equals(value)) {
            throw new IllegalArgumentException("invalid playback menu hint state");
        }
        if (!preferences.edit().putString("playbackMenuHint", value).commit()) {
            throw new IllegalStateException("playback menu hint state was not saved");
        }
    }

    @JavascriptInterface
    public boolean isAnnouncementRead(String id) {
        return validAnnouncementId(id) && preferences.getBoolean("announcementRead:" + id, false);
    }

    @JavascriptInterface
    public void acknowledgeAnnouncement(String id) {
        if (!validAnnouncementId(id)) throw new IllegalArgumentException("invalid announcement id");
        if (!preferences.edit().putBoolean("announcementRead:" + id, true).commit()) {
            throw new IllegalStateException("announcement read state was not saved");
        }
    }

    private static boolean validAnnouncementId(String id) {
        return id != null && !id.trim().isEmpty() && id.length() <= 512;
    }
}
