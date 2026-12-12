> Scope update (2026-12-07): the user subsequently chose default4K60, disableable, effective on next app restart. The active PRD/design now propose one default-ON high-resolution permission and omit independent high refresh. Earlier two-switch recommendations below are research alternatives only, not the current implementation contract.

# Android display feasibility — primary-source research

Date: 2026-12-07. Scope: planning; no product, emulator or projector display changes.

## Verified platform boundaries

1. Android 12 for TV introduced 4K UI rendering support. This establishes platform capability on the project's Android 14+ floor, not a guarantee that every vendor enables a native-resolution application surface. Source: [Android 12 for TV](https://developer.android.com/tv/release/12).
2. `Display.Mode.getPhysicalWidth/Height` report physical output resolution. Their documentation explicitly permits 4K physical output with a 1080p application UI that is upscaled by composition. Therefore `Display.getMode()`, HDMI marketing resolution, screenshots or a saved switch alone cannot certify a native 4K UI buffer. Source: [Display.Mode](https://developer.android.com/reference/android/view/Display.Mode).
3. `WindowManager.LayoutParams.preferredDisplayModeId` is an application preference, which the system may ignore. A nonzero mode preference takes precedence over `preferredRefreshRate`; independently writing the two is incorrect. On API 34, the refresh preference follows `Surface.setFrameRate` with default compatibility and only-seamless behavior. Source: [WindowManager.LayoutParams](https://developer.android.com/reference/android/view/WindowManager.LayoutParams).
4. Frame-rate requests express intent rather than forcing the panel. Multiple layers, system policy, user settings and seamless-change support participate. Fixed-source video and interactive UI have different cadence requirements; source matching is additional behavior, not an automatic consequence of a high-refresh UI preference. Source: [Frame rate](https://developer.android.com/media/optimize/performance/frame-rate).
5. `getAlternativeRefreshRates()` identifies same-resolution seamless alternatives for a mode. Retain actual fractional rates; do not manufacture 60/120 modes from rounded values. Enumerated physical resolution and refresh combinations must be selected together. Source: [Display.Mode](https://developer.android.com/reference/android/view/Display.Mode).
6. `preferMinimalPostProcessing` is a low-latency preference that may reduce display processing. It is not a high-refresh prerequisite and must remain untouched because this project preserves projector post-processing. Source: [WindowManager.LayoutParams](https://developer.android.com/reference/android/view/WindowManager.LayoutParams).
7. UI-resolution-specific memory guidance exists for TV: source image quality and actual target size still matter. Higher UI raster resolution does not restore detail absent from a cover/emoji source. Source: [TV memory management](https://developer.android.com/training/tv/playback/memory).

## Recommendation and limits

- Two independent user permissions, default false, with one Activity-scoped window policy. No library or new Gradle module is needed.
- **High-resolution UI:** request a supported higher-resolution mode, capped at 3840×2160 landscape UI. Preserve existing logical geometry and actual font scale. Apply a resolution-changing request on a new Activity cold-start before the playback presentation begins; a running-session toggle saves the next-launch intent. A concise one-time “重启后生效” response is meaningful effect feedback, not a permanent technical status row.
- A mode request is the supported public-API attempt, not an assured method for enlarging the HWUI/Compose buffer. Validate actual UI layer/buffer dimensions. If a vendor retains a 1080p app buffer, the 4K goal is unsupported on that device under this scope; do not replace it with density changes, bitmap/graphics-layer enlargement, private APIs or root. A no-effect result must remain documented and must not be called delivered 4K.
- **High-refresh UI:** while UI is interactive and playback is not busy, request the highest compatible seamless rate up to 120Hz at the already selected resolution. Preserve fractional rates and ordinary 50/60/90/100Hz devices. Hardware/OS refusal falls back to system behavior; the saved permission is not evidence of actual 120Hz.
- Resolution/quality wins when 4K60 and 1080p120 conflict. No automatic resolution downgrade. During preparing/buffering/playing video, remove the UI high-refresh request and preserve the existing playback path. Do not add video-rate matching, interpolation, ALLM or MPV options in this task.
- 4K UI plus 120Hz requires both the compositor and the physical output path to support the combination. A 4K panel alone proves neither. Emulator evidence cannot settle the projector-specific result.

## Measurement required after implementation approval

Record requested settings separately from: supported/current output modes, app window bounds, effective density/font scale, logical viewport, actual UI layer/buffer dimensions, observed display refresh, and MPV Surface dimensions. A 4K screenshot is insufficient if it is a compositor-scaled 1080p layer. Physical evidence is pending; no projector capability dump was provided in this task.

Policy tests can use a synthetic 4K60/1080p120 conflict and fractional 119.88Hz. Hardware results may only claim the modes the connected device actually exposes. Keep changes scoped to app/window plus preferences/settings; preserve the existing JNI and device patches.
