package rocks.aston.hongguotv;

import android.view.KeyEvent;

/** The login page uses an app-owned numeric keypad, so page navigation owns TV arrows. */
final class InputKeyPolicy {
    private InputKeyPolicy() {}

    static boolean isBackKey(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE;
    }

    static boolean routePlaybackMenuKey(boolean playbackPageActive, int keyCode) {
        return playbackPageActive && (keyCode == KeyEvent.KEYCODE_MENU
                || keyCode == KeyEvent.KEYCODE_TV_CONTENTS_MENU
                || keyCode == KeyEvent.KEYCODE_TV_MEDIA_CONTEXT_MENU);
    }

    static boolean shouldDismissInputBack(InputEditingState.Snapshot state) {
        return state != null && state.shouldDismissBack();
    }

    static boolean routeVerticalKey(boolean editing) {
        return !editing;
    }

    /** Keeps page-owned navigation working after leaving the IME-backed search field. */
    static boolean routeSearchKey(boolean searchEditing, boolean searchNavigationFallback, boolean remoteNavigationTarget) {
        return searchEditing || searchNavigationFallback && remoteNavigationTarget;
    }

    static boolean routeFallbackNavigationKey(boolean searchNavigationFallback, boolean remoteNavigationTarget, boolean editing) {
        return searchNavigationFallback && remoteNavigationTarget && !editing;
    }
}
