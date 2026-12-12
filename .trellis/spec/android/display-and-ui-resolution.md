# Startup 4K60 UI preference

## 1. Scope / Trigger

Apply to display preferences, Activity startup/configuration, logical TV sizing and Settings feedback. Physical output resolution, UI layer resolution and MPV decoder/Surface size are separate facts.

## 2. Signatures

```kotlin
AppPreferences.highResolutionUi: Boolean // default true
PreferenceChange.HighResolutionUi(enabled: Boolean)
StartupDisplayState.capture(enabled: Boolean, widthDp: Int, heightDp: Int): StartupDisplayActivation
StartupDisplayModeSelector.select(enabled: Boolean, modes: List<DisplayModeRequest>): DisplayModeRequest?
StartupDisplayPolicy.apply(window: Window, display: Display?, enabled: Boolean): DisplayModeRequest?
StartupDisplayPolicy.clearInvalidRequest(window: Window, display: Display?)
TvViewport(widthDp: Int?, heightDp: Int?, content: @Composable () -> Unit)
TvDialog(onDismissRequest: () -> Unit, properties: DialogProperties, content: @Composable () -> Unit)
TvPopup(popupPositionProvider: PopupPositionProvider, onDismissRequest: (() -> Unit)?, properties: PopupProperties, content: @Composable () -> Unit)
```

Sources: core/model/Preferences, core/data/settings/NativeSettingsRepository, app/StartupDisplayState, app/platform/display, core/designsystem/TvViewport, TvDialog and TvPopup. Storage is the Boolean `highResolutionUi` key in existing `playback` SharedPreferences; never store Android mode IDs.

## 3. Contracts

- One default-on “高清界面” switch. Missing-key upgrade means true. Durable narrow commit precedes preference emission and the one-time restart-required event. Preserve unrelated keys and unknown JSON; no explanation/status rows or separate high-refresh control.
- Both toggle directions take effect next full app start. Retain activation choice and pre-request logical viewport in an Activity ViewModel through configuration recreation; a fresh session reads the saved value. Do not serialize activation into saved state across process restart. Background/resume/navigation are not a new activation.
- After settings initialization, complete the one startup window request before AppRoot creates ScreenModels/PlayerViewModel or consumes an external launch. Keep start→consumeLaunchIntent→play ordering and single-consumption semantics.
- Only enumerated 3840×2160 modes with finite rates in 59.8–60.1Hz qualify; closest to60 wins, with mode ID as deterministic tie-break. Preserve actual59.94Hz. OFF/no suitable mode leaves system output alone; do not choose1080p60,4K50 or4K120 as a fabricated match.
- One Activity window adapter writes preferredDisplayModeId once. That ID includes resolution/rate; do not add a competing preferredRefreshRate. A removed display/mode may clear only a still-owned stale request, never select a new mode mid-session. Do not retry an ignored request indefinitely.
- Only a selected request enables the captured logical viewport. TvViewport measures actual bounded root pixels and provides matching Compose-local Density/Configuration while preserving current fontScale and original proportions. This is layout normalization, not a system density override and not proof of extra raster detail. Dialogs/Popup have independent Android owners that replace density/configuration. All product Dialog/Popup calls use TvDialog/TvPopup, which capture the parent locals before entering the platform window and restore them inside only when TvViewport is active. Preserve platform LocalView, focus/Back/window properties; OFF leaves native owner locals untouched. Raw configuration users must see the same logical geometry.
- No MPV/JNI/video FPS/MEMC/ALLM changes, second Surface/decoder, fixed4K media buffer or source reload. Existing Surface epochs own system-caused replacement.
- Physical4K output may upscale a1080p app UI. Record actual UI layer/buffer separately from window bounds, physical mode, density/logical geometry, display Hz and media Surface. A saved switch, supported mode or scaled screenshot cannot certify native4K.

## 4. Validation & Error Matrix

| Condition | Required result |
| --- | --- |
| Missing setting | Enabled; other existing settings unchanged |
| Commit fails/cancels | No successful restart notice; preserve error/cancellation semantics |
| No compatible4K60 / OFF / invalid display | No forced display request; usable system UI |
| Toggle then Activity recreates | Original activation retained; new preference waits for full restart |
| Mode disappears / display changes | Clear only stale owned field; no mid-session reselection |
| Actual UI layer stays1080p | Native4K unsupported/unverified; no achieved4K success |
| UI root pixels grow | Original logical geometry and fontScale retained; no smaller controls |
| Separate Dialog/Popup owner | Active viewport locals restored inside window; OFF matches platform window baseline |

## 5. Good / Base / Bad Cases

- Good: true startup selects enumerated4K59.94, actual native UI buffer is measured, and logical grid/focus stays unchanged.
- Base:1080p60-only emulator stays1080p60 despite default permission.
- Bad: select120Hz, globally change density, apply a saved toggle during video, or report4K solely from preferredDisplayModeId.

## 6. Tests Required

- StartupDisplayModeSelectorTest: actual/fractional mode selection, OFF/malformed/no4K60, no downshift/high refresh and deterministic ties.
- StartupDisplayStateTest: recreation retains activation/viewport, disabled session cannot live-enable, fresh session reads new choice.
- NativeSettingsRepositoryTest: missing=true, both writes/restart and byte-identical unrelated preferences/history.
- SettingsViewModelTest: notice only after durable success, no replay to a new collector, failure has no success notice.
- TvViewportTest: real Compose control/text measurement at doubled root pixels in main, Dialog and Popup owners; proportions, Configuration, fontScale and null/invalid/OFF platform fallback. Snapshot density/fontScale/fontSize as scalars immediately, because TextLayoutInput may retain a reused mutable Density. Assert these exactly and text single-line/no-overflow; permit only bounded5% raster/line-metric rounding rather than assuming CJK glyph height scales to an exact integer multiple.
- Focused signed APK install-over + Settings D-pad/Back/restart and unchanged grid/player. Physical projector4K60/native UI/C3/MEMC evidence is separate and cannot be inferred from emulator/tests.

## 7. Wrong vs Correct

Wrong: collect every preference emission and rewrite window mode, or change layout tokens to3840 and call that4K.

Correct: capture initialized startup intent once, request only a supported4K60 mode before playback, retain logical proportions, and independently verify the real UI buffer.
