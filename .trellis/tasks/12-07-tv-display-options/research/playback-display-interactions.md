> Scope update (2026-12-07): the user subsequently chose default4K60, disableable, effective on next app restart. The active PRD/design now propose one default-ON high-resolution permission and omit independent high refresh. Earlier two-switch recommendations below are research alternatives only, not the current implementation contract.

# Research: Playback and display policy interactions

- Query: How can optional higher-resolution UI and a UI refresh ceiling of 120Hz coexist with retained MPV output, C3 adaptation, decoder reuse and prefetch?
- Scope: mixed — current repository, pinned upstream MPV source and official Android API contracts; planning only.
- Date: 2026-12-07
- No product/build/device changes and no builds/tests were performed for this research.

## Findings

### Current files and contracts

| File | Responsibility / evidence |
| --- | --- |
| `core/src/main/kotlin/rocks/aston/hongguotv/core/playback/PlaybackController.kt:24` | One main-thread controller owns one MPV client/decoder. Surface attachment/detachment carries epochs; no window/display setting API exists. |
| `core/src/main/kotlin/rocks/aston/hongguotv/core/playback/MpvSurfaceHost.kt:10` | Retained host creates one non-focusable SurfaceView. Creation gets a new epoch; size changes reuse the epoch; destruction detaches only that epoch (`:20–25`). |
| `core/src/main/kotlin/rocks/aston/hongguotv/core/playback/MpvPlaybackController.kt:141` | Rejects older Surface epochs; replaces native output only when epoch/object changes; pure size change updates geometry. Surface loss saves progress, retires the affected player and resets presentation readiness (`:155–175`). |
| `core/src/main/kotlin/rocks/aston/hongguotv/core/playback/MpvPolicies.kt:20` | Selects direct MediaCodec output using the exact C3 manufacturer/board/hardware gate; fitting changes View geometry, never decoder pixels/crop. |
| `core/src/main/kotlin/rocks/aston/hongguotv/core/playback/MpvPlaybackController.kt:240` | Creates one selected VO, preserves C3 hardware-only options and capability-gated decoder reuse (`:248–250`). Generic output retains Android GLES (`:252–254`). |
| `core/src/main/kotlin/rocks/aston/hongguotv/core/playback/MpvPlaybackController.kt:392` | `android-surface-size` is applied only to non-direct GPU output. Direct mode fits the SurfaceView to real video aspect (`:396–403`). |
| `native/mpv/jni/bridge.cpp:210` | Passes the Java Surface through MPV `wid` and retains a global reference; `:83–86` destroys MPV before releasing that reference. No display-mode or frame-rate JNI API is present. |
| `native/mpv/patches/0002-mediacodec-primary-decoder-reuse.patch:52` | Decoder cache is scoped to compatible direct VO/device/Surface; errors do not enter the cache (`:113–127`). Local patch adds no refresh control. |
| `core/src/main/kotlin/rocks/aston/hongguotv/core/playback/MpvPlaybackController.kt:698` | Native `prefetch-file` is a demux-only candidate on the existing healthy direct hardware session; foreground/fence/capability gated and expires after 90 seconds. |
| `core/src/main/kotlin/rocks/aston/hongguotv/core/playback/MpvPlaybackController.kt:734` | Stop fence keeps source and Surface lifetimes ordered; reuse requires successful stop plus the same still-available Surface (`:754–762`). |
| `docs/native-playback.md:20` | Preserved physical C3 observations, direct output, second-decoder degradation, MEMC/super-resolution evidence boundaries. |
| `native/mpv/mpv_sources.json:3` | Pinned MPV `78d43740f52db817d98bcf24fb30a76ab6fa13ff`; FFmpeg pin is on `:4`. |

### There is currently no application frame-rate matching policy

- Scoped search across `app/src/main`, `core/src/main`, `feature/src/main` and `native/mpv` found no `Surface.setFrameRate`, `preferredRefreshRate`, `preferredDisplayModeId`, `display-fps` or `video-sync` setting. The only SurfaceControl transaction is visibility alpha (`MpvPlaybackController.kt:649–655`). This means the application does not currently select a physical display mode or explicitly vote for video cadence.
- `container-fps` is read solely into optional, bounded diagnostic text as `source_fps` (`MpvPlaybackController.kt:566–600`, specifically `:583`). `PlaybackSnapshot` has speed/readiness/phase but no typed source FPS (`core/model/Playback.kt:131–142`). Do not parse `safeEvents` back into display policy: diagnostic strings are not a stable behavioral contract.
- Source playback speed is a separate operation (`MpvPlaybackController.kt:620–622`); a UI refresh switch must never call it. The current MPV setup leaves upstream video-sync defaults intact (`:246–262`).
- Reviewed pinned upstream `vo_mediacodec_embed.c`: frames are released to MediaCodec using presentation timing, with the existing direct Surface. Reviewed pinned `video/out/opengl/context_android.c`: the Android GPU output uses its EGL window and supplies display timing through the existing MPV path. Neither of these inspected files adds an Android display-mode request. This is deliberately narrower than claiming that the vendor compositor, decoder, or every FFmpeg dependency makes no scheduling decisions.

### C3 requirements are hard constraints for the new options

- Direct output applies only to automatic decode on `Hisense` (case-insensitive) / `LASER_MICRO_3DTOF` / `mt9952` (`MpvPolicies.kt:27–29`). Do not widen it based on the emulator.
- Preserve `vo=mediacodec_embed`, `hwdec=mediacodec`, `hwdec-codecs=all`, `vd-lavc-software-fallback=no` and capability-gated reuse (`MpvPlaybackController.kt:247–250`). The new settings must not switch VO, alter decoding policy or modify a valid 1922×1080 decoded/cropped buffer.
- The historical direct-output result is from C3 Android 14 / JUOS `2.09.0.P1228` on 2026-11-29 (`docs/native-playback.md:26`). A second concurrent MediaCodec caused image degradation in historical tests; retaining one main instance resolved that historical scenario (`:30`). No extra decoder or Surface may be created to probe or prewarm high refresh.
- MEMC/super-resolution observations were visual historical evidence, without instrumented numeric measurements. The current native Compose APK still requires physical C3 verification (`docs/native-playback.md:32`). Higher UI Hz does not establish MEMC behavior, create intermediate video frames or prove video cadence.
- Avoid setting `Window.setPreferMinimalPostProcessing` as a side effect of high refresh. Android documents it as a gaming/low-latency preference that can ask a display to reduce post-processing; this conflicts with assuming the existing projector post-processing remains available. No ALLM, private MEMC API or vendor system setting belongs in these two switches.

### Recommended ownership and interface contract

This is a proposal for the root design, not implementation approval.

1. **App/window adapter owns one coordinated display policy.** It receives the two persisted booleans and supported/current display facts. Only this adapter writes window display preferences, observes display/lifecycle changes and clears its requests. UI and high-refresh switches must not independently write competing window attributes.
2. **Playback keeps the existing controller/host owner.** A display option is not a new playback session. Do not recreate `PlayerViewModel`, key the shared Surface by a display setting, force a 4K `SurfaceHolder.setFixedSize`, call `loadfile`, or restart the decoder merely because Compose remeasures. Keep `attachSurface` dimensions as actual Surface dimensions. Existing epoch logic handles unavoidable system replacement.
3. **Resolution and refresh are separate intent and actual facts.** A high-resolution UI request must not redefine video dimensions or certify a 4K decoder buffer. A high-refresh request must use the device's actual supported rates, capped at 120Hz, not assume exactly 60/120. Fractional values such as 59.94 and 119.88 need tolerance and must not be rounded into fabricated modes. Prefer the retained/native resolution rather than silently downgrade 4K to 1080p for 120Hz.
4. **Use supported, non-disruptive requests.** On Android 14, `preferredRefreshRate` is documented as a frame-rate preference using `FRAME_RATE_COMPATIBILITY_DEFAULT` and `CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS`; `preferredDisplayModeId` overrides that refresh preference when nonzero. The single selector must account for that precedence. Do not layer an independent fixed 120Hz mode on top of a high-resolution mode choice.
5. **Do not add automatic video matching.** Root planning direction is a UI-only high-refresh option, primarily for browsing/focus/scrolling. Withdraw its competing UI rate request during actual playback, buffering/preparation and Activity background, including a hidden video; retain only an already-established safe high-resolution intent without changing resolution mid-playback. Do not send `container-fps` to `Surface`, add a new content-FPS model, or change MPV sync, JNI, MEMC or ALLM. Existing behavior has no application video-rate vote. A 25fps source and a 120Hz UI request have distinct cadence implications; the switch must not promise automatic video matching or interpolation.
6. **No native changes should be necessary for the two UI settings.** Retain JNI ABI, patch/source pins, media leases and demux prefetch. If implementation changes MPV options/patches, treat that as an expanded playback/native change with its own required verification rather than scope creep.

### Minimal playback-state input contract

The app already collects `models.player.state` (`AppRoot.kt:87`) and its fields expose `preparing` plus `PlaybackSnapshot` (`PlayerViewModel.kt:25–42`). No new playback observer, native callback or public FPS interface is needed.

Suggested app-local immutable projection (conceptual, not a requested code edit):

- `foreground`: Activity lifecycle STARTED/resumed policy chosen by the window owner; do not infer this from selected tab.
- `preparing`: current `PlayerUiState.preparing`, which guards the interval while an old retained frame/source still exists.
- `phase`: current `playback.phase` (enum at `core/model/Playback.kt:115`).
- `sourcePresent`: `playback.source != null || playback.identity != null`.

`blocksUiHighRefresh = preparing || phase in {PREPARING, BUFFERING, PLAYING}` regardless of current route, `active`, visibility or cover. `setVisible(false)` currently pauses the controller but the pause event may lag (`PlayerViewModel.kt:640–644`), so deriving permission from navigation alone has a race. Fail conservatively until the existing snapshot reports a static phase.

Asymmetric settling: withdraw high refresh immediately when foreground is lost or the busy predicate becomes true; enable only after a stable non-busy foreground state, e.g. 1000ms. Compare only this projection / resulting request, not position, clock, diagnostics or animation ticks. PLAYING↔BUFFERING and source replacement remain blocked throughout, preventing request thrash. Stable PAUSED/ENDED/IDLE can allow UI refresh restoration. The 1000ms is a proposed policy constant to validate once, not an Android requirement.

Resolution changes require a **stricter** safe boundary: `!preparing && !sourcePresent && phase in {IDLE, RELEASED}` before a player Surface/decoder is established. PAUSED and ENDED retain the client/Surface/source and do not count as safe idle. If the setting changes while a retained source exists, save the intent and defer it; the lowest-risk first version applies high-resolution changes on the next launch before creating the shared player Surface. Do not clear/reapply a fixed resolution merely on every playback-state transition. Root should make the restart/apply behavior explicit in final planning because this is a user-visible timing limitation.

### Lifecycle and fallback shape

- OFF/OFF: issue no new mode/rate preference; current product behavior is the compatibility baseline. Disabling one option must preserve the other option's intent through the single selector.
- Before applying: enumerate current supported capabilities for the actual display and retain fallback/current facts. Do not persist raw mode IDs across boot/display replacement.
- Foreground entry/display change: recompute against the actual display; ignore stale observations belonging to a previous window/display epoch. Request and observation stay distinct, with a bounded no-effect path rather than retrying continuously.
- Background: withdraw the UI high-refresh vote immediately, without repeatedly flipping an established resolution preference while a retained source exists. Window teardown: release this window's policy/listeners; do not change system-wide settings. `setForeground(false)` already pauses the MPV session and cancels native candidates (`MpvPlaybackController.kt:639–647`), so no separate display option should call native stop or close media leases.
- Surface size change with the same object/epoch: update current output dimensions through the existing attach path. Surface replacement: accept the existing retirement/recreate boundary; it may interrupt playback, so defer app-initiated non-seamless changes to a safe boundary rather than advertise interruption-free switching.
- Unsupported/OS-denied/no-observable-improvement: keep usable system output and saved user intent; never display a false 4K/120 success. Product UI can remain two concise switches; actual capability observations belong to diagnostics/validation, not new explanatory chrome.

## Minimal implementation validation proposal

No tests were run in this planning task. Keep future verification bounded to the affected change, respecting the user's request to avoid repeated tests.

- One JVM selector suite: OFF/OFF no request; unsupported fallback; same-resolution priorities; 50/59.94/60/90/100/119.88/120 and >120 rejection; missing/zero/non-finite rates; two-option precedence; stale/missing mode; fractional tolerances. Test meaningful policy invariants rather than copying implementation.
- One focused instrumentation/manual pass: both options start OFF on upgrade, persist independently, preserve Settings focus/Back and layout, background/foreground release/reapply, restore after display/configuration change. Record actual window/UI buffer size separately from display mode and video output.
- One emulator smoke for app lifecycle/focus/readability and single shared Surface identity. An emulator cannot prove projector 4K UI, 120Hz, C3 direct/MEMC or hardware decode behavior.
- One physical projector pass when connected: capture supported/current display modes and UI buffer dimensions; exercise the four switch combinations only if supported, verify no unexpected resolution downgrade/HDMI interruption, readable/correct focus, one decoder/Surface, direct output/crop, normal playback and audio sync. Verify fractional and 50/100Hz paths using actual available hardware; unavailable rates remain unverified.
- If the implementation stays solely in app/window + model/data/settings, do not rerun native patch/build suites just to claim new hardware evidence. If it changes playback/native code, run the relevant required native/lifecycle checks once and record physical limitations separately.

## External references

- Android official `WindowManager.LayoutParams`: `preferredRefreshRate`, `preferredDisplayModeId`, `preferMinimalPostProcessing` (checked 2026-12-07): https://developer.android.com/reference/android/view/WindowManager.LayoutParams
- Android official frame-rate guidance, API compatibility, cadence vs display rate, seamless changes (checked 2026-12-07): https://developer.android.com/media/optimize/performance/frame-rate
- Pinned primary MPV direct-output source: https://raw.githubusercontent.com/mpv-player/mpv/78d43740f52db817d98bcf24fb30a76ab6fa13ff/video/out/vo_mediacodec_embed.c
- Pinned primary MPV Android GPU context: https://raw.githubusercontent.com/mpv-player/mpv/78d43740f52db817d98bcf24fb30a76ab6fa13ff/video/out/opengl/context_android.c
- Pinned primary MPV shared Android window code: https://raw.githubusercontent.com/mpv-player/mpv/78d43740f52db817d98bcf24fb30a76ab6fa13ff/video/out/android_common.c

## Related specs

- `.trellis/spec/android/index.md`: direction of dependencies, Android-free shared models, source identity, no emulator-to-physical inference.
- `.trellis/spec/android/playback-and-media.md`: one controller/client/Surface; Surface epochs, stop fence, exact C3 policy, single decoder reuse, demux-only prefetch.
- `.trellis/spec/android/player-completion-and-diagnostics.md`: typed current-source facts; absent telemetry remains unknown; don't turn diagnostic text into policy inputs.

## Caveats / Not Found

- This planning research has no connected projector capability dump, optical measurements, 4K UI buffer capture or 120Hz observation. Current physical capabilities must not be inferred from the panel marketing resolution or the old C3 video sample.
- Public app mode requests cannot guarantee a vendor TV exposes a native 4K UI buffer. Root is researching that Android UI-resolution constraint separately. The proposed settings are subject to that outcome.
- Native decoder/frame scheduling internals were not exhaustively traced through every pinned FFmpeg and vendor component. The confirmed absence is application-level frame-rate/mode policy and the scoped upstream files above.
- Root planning direction now explicitly excludes new video-rate matching: use a conservative application-local busy/static projection above. Remaining implementation decisions are the settling constant and the exact safe high-resolution apply boundary; no product code has been changed.
