# Validation: one restart-applied 4K60 preference

Date: 2026-12-07 (Asia/Shanghai). Version 0.2.206 / 156, branch v2.

## Implementation and review

One default-on “高清界面” switch uses the existing durable settings store. Startup captures the enabled value and logical viewport once in a retained Activity ViewModel, before creating playback models or consuming an external launch. Only enumerated 3840×2160/59.8–60.1Hz modes qualify. OFF/unsupported leaves the system mode alone. No independent high-refresh setting, dependencies, native/MPV changes or runtime mode loop.

Parallel ownership: settings persistence, Settings UI/locales, display selector/adapter, viewport/tests; root owned model signatures, startup integration, independent-window fixes, review and acceptance. Read-only integration review identified Dialog and Popup owners replacing the viewport locals. Root added TvDialog/TvPopup and covered all 15 product Dialog calls plus the one tooltip Popup. Final static review has no remaining blockers.

## Executed checks

External logs and captures: `/Users/saki/Downloads/hongguo-tv-delivery-20261207-4k60/`.

| Check | Result / evidence |
| --- | --- |
| JVM tests | core284 + feature148 + app36 = 468; failures/errors/skips all0. Integrated run and post-Dialog run passed. |
| Lint / compilation | Three modules debug lint, release vital and signed release build passed. After Popup correction, affected core/app lint and release/debug/Android-test compilation passed (`final-window-build.log`). |
| Settings Android tests | NativeSettingsRepositoryTest3/3 passed; missing=true, narrow durable writes and restart, unrelated preferences/history preservation (`android-settings.log`). Not rerun after unrelated window changes. |
| Real window Android tests | TvViewportTest3/3 passed, 3.970s (`android-viewport-snapshot-final.log`): main, real Dialog, real Popup; OFF native baseline and ON root pixels doubling, logical configuration, controls, font scale and complete single-line text. |
| APK package | Candidate0.2.206/156: production package, fixed release certificate, v1/v2/v3, three ABIs, prepared native hashes, 16KB ZIP/ELF constraints and Android TV min34 verified (`candidate-apk-verification.json`). Final clean-checkout APK report is separate. |
| Static / task context | `git diff --check`, locale JSON validation and both7-entry Trellis context manifests passed. |

Intermediate failures remain in the external logs. The original exact CJK line-height doubling expectation failed162vs165px; the test now checks exact density/fontScale/fontSize, no overflow and bounded5% raster geometry. A subsequent test retained TextLayoutInput's reused mutable Density reference, producing an invalid first-phase baseline; scalar snapshots fixed the harness. Product control/configuration assertions already passed, and final all3 tests passed. These earlier runs are not counted as passing evidence.

## Bounded accelerated TV emulator pass

Device `Hongguo_TV_API34` / `emulator-5554`, Android14, accelerated Apple GPU/HVF. Existing emulator session was retained; no ADB-forced display mode, font scale or system density change.

- Signed install-over upgraded155→156. App ID10122 and firstInstallTime `2026-12-06 23:37:58` (device-local dump) remained unchanged. No uninstall or data clear.
- Default “高清界面” showed “已开启”, reached with D-pad. Center switched it OFF, kept focus and showed one “重启应用后生效” Toast. OFF survived complete terminate/relaunch. Then ON was saved; Back restored the Settings sidebar focus, and a complete restart returned to the existing History startup page. Both persistence directions are also covered by the storage test.
- Four real History entries, covers, `2026/12/7` dates and grid geometry were retained through the preference restart cycle. Existing autoCinema/startup/sidebar/language choices remained visible. No new permanent technical explanation or second refresh control.
- Continue-watching tooltip rendered with complete title and metadata. D-pad activation resumed real video; progression and a later paused frame were observed, with1.25x retained. SurfaceFlinger recorded one MPV BLAST SurfaceView; AudioFlinger had the production process and an active output track. This is a bounded playback check, not physical listening/C3 certification.
- Device capabilities list only1920×1080 at60.000004Hz. ON before/after restart and OFF remained at that mode. The actual main application layer separately reported `activeBuffer=[1920x1080,...,RGBA_8888]`, window1920×1080, density320 and logical960×540. This verifies fallback and does **not** verify native4K UI.

Captures: `settings-hd-default-on.png`, `settings-hd-off-feedback.png`, `settings-hd-off-after-restart.png`, `settings-hd-history-after-on-restart.png`, `settings-hd-tooltip.png`, `settings-hd-player.png`. Mode/window/UI-buffer/audio/package dumps are separate files in that directory.

## Delivery and limitations

The final source commit, clean worktree build, APK/source/library-kit hashes and final install identity belong in the external delivery `COMMIT.txt`, `apk-verification.json`, `source-archive-verification.json`, `SHA256SUMS.txt` and README. A working-tree candidate is not clean-checkout evidence. The final build runs assemble/verification only; successful unit/instrumented suites are not repeated without another relevant change.

Physical projector native4K60/59.94, actual4K UI buffer, performance/frame pacing and C3/MEMC/hardware decoder behavior remain **unverified**, because no such device is connected. Activity-recreation choice retention and external-launch ordering are covered by pure tests/static review; a new physical4K configuration transition and external launch during that transition were not device-tested. Existing full migration/unrelated account/live-write boundaries remain in docs/native-validation.md. No120Hz claim, public release or push.

## Projector startup / animation continuation — 2026-12-08

Original0.2.206 reproduced loading=true/ready=false at1/4/10s while profile restored, repair manager absent and signedrepair state/enabled=true present. Main idle; embedded Kotlin profile159ms. This isolates legacy repairJS initialization cancellation, rather than the4K selection path. All data preserved. Native original startup artwork/animator are byte-identical to old source; no new dependency/forced waiting.

Integrated quality scope476JVM (core288/feature148/app40). First run had two new test failures because coroutine stack recovery copies cancellation exceptions; assertions now require the original exact caller exception in cause chain. Only affected8tests rerun, all pass. Remaining474 had passed/cached success; three-moduledebuglint all pass. No native tests or unrelated device suites repeated. Read-only cross-layer reviewer found no blocker. Product fix remains pending final cleanrelease build and realprojectorstartup acceptance.

0.2.207 realprojector probe proved both profile/repair restored and original animation visible (two frames differ), but then surfaced a second pre-existing compatibility defect: LOCAL_STORAGE/本地播放进度无效. Read-only anonymousshape probe found2855account rows,7durations above86400 seconds (maximum247284.526), guest3rows andpending1valid. OldGo cloud adapter allowed these durations and alreadyconverted upstreamms to diskseconds. They must remain intact; the24h write cap cannot be imposed on historical duration reads.0.2.207 is an intermediate failed acceptance, not the accepted final delivery.0.2.208 corrects only this read validation boundary, retaining all data/write limits.

0.2.208 duration compatibility: affected LibraryStoreTest 7 tests passed; coredebuglint passed. No unrelated suite rerun. Final install-over pending.
