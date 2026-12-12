# Design proposal: default4K60 UI permission

Approved for implementation on 2026-12-07. The latest user instruction supersedes the earlier two-default-off design. This proposal has one default-on high-resolution permission, no independent high-refresh feature.

## Ownership and contracts

| Owner | Assigned files/responsibility |
| --- | --- |
| Root | `core/model/Preferences.kt`: append `highResolutionUi: Boolean = true` to AppPreferences and one `PreferenceChange.HighResolutionUi(enabled: Boolean)` variant; keep models Android-free. |
| Persistence worker | Only `core/data/settings/NativeSettingsRepository.kt` + scoped tests. Read missing `highResolutionUi` as true, write only that key with existing durable mutex/IO semantics. Preserve unknown/old settings and use named AppPreferences construction where appropriate. |
| Settings worker | Only `feature/settings/SettingsRoute.kt`, SettingsViewModel, scoped setting tests and three assigned locale JSON catalogs. Reuse one stable-key toggle, concise label/next-restart feedback; no platform access or explanatory rows. |
| Display worker | Only app/platform/display selector/adapter and pure tests. |
| Viewport worker | TvViewport and scoped real owner tests; no launch/storage/native edits. |
| Root | MainActivity/AppRoot startup/retained-state integration, shared TvDialog/TvPopup local restoration and call sites; integration fixes and documentation. |
| Reviewer | Read-only cross-layer review; root fixes verified integration defects. |

Workers are not alone and must not revert others. Dependencies remain app→feature/core, feature→core. No Display/Window classes in core/model; no new Gradle module/dependency. Native/playback files are not assigned for editing.

## Data flow

`Settings → narrow PreferenceChange → durable existing preferences → StateFlow`.

At a genuine new playback/session startup, root takes an activation snapshot of the stored permission before media presentation. That snapshot remains fixed through Settings edits, configuration recreation, background/resume and navigation. Avoid applying a newly saved preference to an Activity that retains an existing player ViewModel/source. The next complete app restart uses the new value. Preserve existing start→consumeLaunchIntent→play ordering and one-time explicit-launch consumption.

The one startup adapter reads current/supported modes, computes one request, and writes only its own window display preference. Do not create a runtime mode listener/retry framework. On a truly replaced display/window where the chosen ID is no longer valid, clear the stale owned preference rather than forcing that old ID; the next full startup re-enumerates. Never persist mode IDs.

## Selection

- OFF: no app-specific mode/rate request, preserve system behavior.
- ON: prefer an actually enumerated landscape3840×2160 mode in the60Hz family, including59.94. Keep its real rate and mode ID; do not round unsupported values into existence.
- Choose a documented narrow60-family tolerance (e.g.59.8–60.1Hz), then prefer closest to60Hz; deterministic tie handling. Do not select4K120 or1080p60 when the requested combination is absent. Fall back to the existing/system mode with no forced request.
- The selected preferredDisplayModeId already encodes resolution and rate; do not independently assign competing refresh preferences. Public API preference may be ignored.
- At most one bounded request/observation cycle per startup. No busy-state refresh voting, pause debouncing, Surface.setFrameRate, video FPS parsing, interpolation, ALLM or minimal-postprocessing changes.

## Rendering and compatibility

4K physical output does not certify native4K UI. Observe actual app layer/buffer size separately from physical mode, app bounds, density/font scale, logical viewport and video Surface. Verify Android already preserves logical geometry through density; if not, define one coherent logical layout including Dialog/raw-configuration consumers. TvViewport preserves pre-request logical Configuration and normalizes Compose density from actual root width. Dialog and Popup create their own Android owners, so TvDialog/TvPopup capture and restore these logical locals inside the new window only for an active viewport; OFF remains the platform baseline. All existing window/focus/Back properties are forwarded. Never enlarge a bitmap or override system density to claim4K. Native vectors/text gain detail only when rasterized into a genuinely larger buffer. Finite covers/emoji/QR sources remain finite; do not invent new CDN URLs or decode all images at screen size.

Startup requests may cause system configuration/Surface replacement. Existing retained launch, focus and Surface epoch paths own that transition; no new player/decoder, fixed4K video holder, media reload or native option. C3 exact allowlist, hardware/direct/reuse/prefetch remain unchanged.

If a vendor keeps the UI buffer1080p despite4K output, this feature has not achieved native4K on that device. Record unsupported/ineffective, keep usable system behavior and never show achieved4K success. PersistedON means preference. A concise one-time “重启应用后生效” after a setting change is meaningful feedback; no permanent technical copy.

## Rollback and evidence

Turn OFF and fully restart the app to stop requesting the mode. Do not force1080p or reset system configuration. Releasing the Activity window releases its preference; do not create a new background mode-switch loop. Configuration recreation retains the activation intent while new display IDs are revalidated rather than blindly reused.

Emulator verifies defaults, fallback, UI and lifecycle only. Actual native4K60, unchanged physical playback/post-processing and observed frame pacing require the projector. No4K120 promise or silent successful placeholder.
