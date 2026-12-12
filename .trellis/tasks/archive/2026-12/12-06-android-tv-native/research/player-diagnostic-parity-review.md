# Research: Android TV playback diagnostic parity

- Query: Compare the previous TV diagnostic classifier, suggestions and evidence with the native Android implementation; identify real gaps, safe field production points, reusable test vectors and the smallest Android-only migration contract.
- Scope: Internal, read-only product inspection; research output only. No Gradle, ADB, MCP, product mutation or Git operation was performed for this research.
- Date: 2026-12-07
- Active task: `.trellis/tasks/12-06-android-tv-native`.
- Baseline: `dbe3517887cb53556340bcdb549e4fda80b18e8f`, exported by the main session to `/Users/saki/Downloads/hongguo-tv-reference/ui-review-baseline-dbe3517`; `SOURCE_REVISION.txt` identifies the full revision. Old paths below are relative to this external export. Native paths are relative to the working repository and describe the state inspected before the diagnostic implementation worker started.

## Findings

### Result and ownership

The native implementation already captures substantial real MPV, Surface, audio, MediaCodec and transition telemetry. The principal regression is the interpretation/presentation layer: `PlayerDiagnosticDetails` previously reduced the current judgment to an error message or playback phase, without the old classifier's specific suggestions and evidence. A second gap is safe structured failure metadata: the native network/media types did not contain fine-grained network reason or actual response byte count. These are absent at their production points, rather than merely discarded by `publicFailure`.

Diagnostic suggestions and evidence are legitimate user-requested troubleshooting content. They must not be removed under the request to delete redundant explanatory text from ordinary product screens.

| Responsibility | Owner agreed with main session | Boundary |
| --- | --- | --- |
| Safe failure fields, producer mapping, pure diagnostic helper and tests | `player_diagnostic_guidance` | Foundation/network/providers/media and new helper; no Player UI or ViewModel edits |
| Diagnostic panel presentation | `ui_player_comments_review` | `PlayerPanels.kt`; consume real fields and helper contract |
| Player ViewModel | `player_end_countdown` | Exclusive existing owner; diagnostic export/snapshot changes require coordination |
| Model/interface integration and remaining cross-layer decisions | Main session | Current source isolation, Loopback status ledger and optional preceding Range failure |
| This review | `ui_discover_detail_layout_review` | This research file only |

### Files found

| File | Purpose |
| --- | --- |
| Old `core/cmd/hongguotv/ui/playback-diagnostics.js` | Pure guidance classifier at 56–123; diagnostic detail rows at 124–337 |
| Old `core/cmd/hongguotv/ui/playback-recovery.js` | Bounded, allowlisted public error normalization at 4–28 |
| Old `core/cmd/hongguotv/ui/app.js` | Diagnostic refresh, focus, scrolling and stale-context guards at 3070–3286 |
| Old `core/cmd/hongguotv/ui/locales/zh-CN.js` | Existing diagnostic guidance text at 167–239 |
| Old `tests/diagnostic-guidance.test.cjs` | Category, suggestion, privacy, priority and stale-error vectors |
| Old `tests/playback-diagnostics.test.cjs` | Real telemetry semantics, missing/zero distinction, native errors, privacy and current-source rows |
| Old `tests/mpv-mediacodec-diagnostics.test.cjs` | Hardware layout presence, fallback/copy distinction and applicability |
| Old `tests/diagnostic-support.test.cjs` | Support/export coverage; test names inspected, full body not audited |
| Old `docs/playback-diagnostics.md` | Existing diagnostic acquisition and interpretation contract |
| Old `core/cmd/hongguotv/playback_diagnostics.go` | Bounded source-specific local media HTTP status ledger |
| Old `core/cmd/hongguotv/playback_diagnostics_test.go` | Source isolation, HTTP/Range and timing/privacy tests |
| Old `core/cmd/hongguotv/playback_network_diagnostic_test.go` | Typed DNS/TLS/timeout/cancel/refused/reset/unreachable mapping and privacy |
| Native `core/src/main/kotlin/rocks/aston/hongguotv/core/model/Playback.kt` | Playback diagnostics, snapshot and media diagnostics |
| Native `core/src/main/kotlin/rocks/aston/hongguotv/core/model/Foundation.kt` | Coarse failure kinds and public `AppFailure` |
| Native `core/src/main/kotlin/rocks/aston/hongguotv/core/network/NetworkContracts.kt` | Network exception boundary |
| Native `core/src/main/kotlin/rocks/aston/hongguotv/core/network/SignedApiClient.kt` | Transport mapping and actual raw response |
| Native `core/src/main/kotlin/rocks/aston/hongguotv/core/rules/NativePlaybackProviders.kt` | Current preparation HTTP operation and safe provider failure construction |
| Native `core/src/main/kotlin/rocks/aston/hongguotv/core/rules/NativePlaybackResolver.kt` | Preparation stage order, budget and fallback |
| Native `core/src/main/kotlin/rocks/aston/hongguotv/core/media/MediaTransport.kt` | Media response/failure and transport cause |
| Native `core/src/main/kotlin/rocks/aston/hongguotv/core/media/NativeMediaRepository.kt` | Range/full preparation, lease diagnostics and public failure conversion |
| Native `core/src/main/kotlin/rocks/aston/hongguotv/core/media/LoopbackMediaServer.kt` | Actual local media HTTP responses |
| Native `core/src/main/kotlin/rocks/aston/hongguotv/core/playback/MpvPlaybackController.kt` | Real optional telemetry, output state, diagnostic sample trigger and source fencing |
| Native `core/src/main/kotlin/rocks/aston/hongguotv/core/playback/MpvMediaCodecDiagnostics.kt` | Presence-gated interpretation of the bounded native tuple |
| Native `core/src/main/kotlin/rocks/aston/hongguotv/core/playback/MpvState.kt` | Actual output readiness and safe fixed native failure categories |
| Native `native/mpv/jni/bridge.cpp` and `media_codec_layout_parser.h` | Native sample acquisition, fixed parser data and raw-log exclusion |
| Native `feature/src/main/kotlin/rocks/aston/hongguotv/feature/player/PlayerPanels.kt` | Diagnostic dialog and display |
| Native `feature/src/main/kotlin/rocks/aston/hongguotv/feature/player/PlayerViewModel.kt` | Current playback/UI state, read-only refresh and diagnostic export |

Paths above are the verified current package layout; files may move during integration.

### Classifier parity and minimal contract

Old `playback-diagnostics.js:56–123` returns a stable category/state, title, at most two suggestions and evidence. A pure Android-free helper can retain this contract, fed only a current-context immutable snapshot. UI wording can reuse the existing Chinese meanings; it must not expose native logs, raw exception messages, URLs, tokens or identifiers.

Suggested contract: `DiagnosticGuidance(category, state, titleKey, suggestionKeys, evidence)`, with evidence containing typed values or safe localization parameters. Inputs include current failure and its structured metadata, preparation/phase, current source presence, readiness, real buffering state, requested/actual decode and hardware-only policy. Unknown optional data stays absent. No new network request, retry, playback mutation or MediaCodec trace start should occur while classifying.

| Priority | Existing category | Required evidence/guard | Suggestions retained |
| --- | --- | --- | --- |
| 1 | `interrupted` | Current failed preparation; typed cancellation | Retry, report |
| 1 | `dns` | Typed DNS reason, never message substring | Check DNS, compare hotspot |
| 1 | `tls` | Typed TLS reason | Check device time, network filter |
| 1 | `timeout` | Typed timeout | Compare hotspot, network filter |
| 1 | `connection` | Typed refused/reset/unreachable or known transport connection | Compare hotspot, network filter |
| 2 | `rateLimited` | Actual upstream HTTP 429 | Wait, report |
| 2 | `rejected` | Actual upstream HTTP 403 | Wait, compare hotspot |
| 2 | `server` | Actual upstream HTTP at least 500 | Wait, report |
| 3 | `storage` | Current `cache_write` stage | Storage action, report |
| 3 | `decrypt` | Current `media_decrypt` stage | Retry, report |
| 3 | `upstreamEmpty` | Strict condition below | Upstream/identity/rule possibilities remain explicitly unconfirmed; report |
| 3 | `empty` | Empty preparation result without strict upstream-empty evidence | Retry, report |
| 3 | `noQuality` | Source selection or explicit no compatible quality code | Change quality, report |
| 3 | `registration` | `device_register`, without a stronger typed reason/status | Compare hotspot, report |
| 3 | `source` / `preparation` | Other current structured source/preparation failure | Retry, report |
| 4 | `preparing` | Not currently failed and currently resolving/preparing | Wait; do not diagnose a held previous decoder error |
| 5 | `localMedia` | Actual current local HTTP failure, current source and failed/network playback | Local read/Range evidence, not upstream HTTP |
| 6 | `decode` | Real native decoder/unsupported media failure | Software only when policy permits; otherwise quality, report |
| 7 | `mediaNetwork` | Real current native network failure after source exists | Compare hotspot, change quality |
| 8 | `unknownFailure` | Failure exists without a stronger grounded classifier | Retry, report; explicitly uncertain |
| 9 | `pendingPlayback` | Background or seeking | Resume/wait |
| 10 | `buffering` | Real waiting/buffering state | Wait/change quality; buffer seconds do not prove bandwidth |
| 11 | `ready` | Current source and configured/presented output readiness | Healthy status is not a physical screen/audio guarantee |
| 12 | `incomplete` | Diagnostic acquisition genuinely unavailable | Refresh, report |
| 13 | `preparing` / `idle` | Current source but not ready / no source | Wait / start playback |

The old current-failure branch is gated by both `flags.failed` and the current `preparationError`; a retained failure object alone is insufficient. Native should capture the current source/generation/owner and reject stale completions rather than infer currentness from a non-null error.

Strict `upstreamEmpty` contract, old `playback-diagnostics.js:90–95` and `diagnostic-guidance.test.cjs:43–65`:

- Code is `VIDEO_MODEL_EMPTY` or `VIDEO_TAB_EMPTY`.
- Stage is one of `video_tab`, `video_model`, `multi_video_model`, `multi_video_model_transport`, `fallback_api`; exclude `source_select`, `range_init` and other stages.
- Actual HTTP status is 200 and actual response byte count is the number 0.
- Missing byte count, nonzero bytes, string `"0"`, other status or a stale failure must not enter this category.
- Provider `EMPTY` includes whitespace-only bodies. Record actual `body.size`; do not derive zero from the code.
- Typed network reason and meaningful HTTP failure keep their higher precedence.

Do not suggest software decoding when `hardwareOnly`, actual direct-Surface policy or requested software mode makes the suggestion inapplicable. The old Android MPV rule additionally required automatic mode, current hardware decoding and an engine that supports the switch (`diagnostic-guidance.test.cjs:13–19,98–104`).

### Safe field production points

| Field/capability | State inspected | Smallest truthful production point |
| --- | --- | --- |
| `networkReason` | Absent from public/network/media models; coarse TLS/timeout/network kinds only | Add an allowlisted enum/value; map typed exception classes and known errno values before discarding the cause. Preserve cancellation semantics |
| `responseBytes` | Absent; cannot distinguish absent response vs empty payload | At `NativePlaybackProviders.execute:91–105`, use actual `response.body.size`; propagate through `providerFailure:32–33`. For media, add only where real bytes have actually been observed |
| `httpStatus` | Already present on failures | Preserve real upstream status; never relabel it as Loopback status |
| `elapsedMs` | Group/preparation duration exists but failed-operation duration does not | Measure monotonic elapsed at the specific HTTP/transport operation if needed; otherwise null |
| `attempt` | No accurate public request attempt field | Null until a real retrying operation owns a counter; do not use source-stage index or fixed 1 |
| `businessCode` | Not preserved in the reviewed public failure | Preserve only a validated bounded numeric server code, where a real parsed response provides it |
| Current local media HTTP status | Server sends responses but no source-bound diagnostic ledger | Optional bounded ledger/callback described below |
| Preceding Range-init failure | Lost when Range init fails and full fallback also fails | Optional single-level safe previous failure attached to final failure; final failure stays primary |
| Split resolve/range/download/decrypt timings | Native only exposes total successful preparation duration | Add only at actual operation boundaries; avoid inventing phase values from the total |

Exact inspected anchors:

- `NetworkContracts.kt:7–15`: `NetworkException` has kind/code/status/retry delay, no fine reason/bytes. `SignedApiClient.kt:208–214` maps TLS/timeout/connection and has the actual raw status/body.
- `NativePlaybackProviders.kt:35–40` bounds cause-chain inspection, but collapses other IO failures to NETWORK; `execute:91–105` is the concrete operation where status/body size exist. Cancellation is rethrown.
- `NativePlaybackResolver.kt:94,131–153,178` records cumulative budget or grouped provider duration. These are not last HTTP request timing or request attempts. `bounded:187–196` preserves/maps operation failures.
- `MediaTransport.kt:143–171`: `MediaFailure` retains the cause and coarse TLS/timeout flags. `NativeMediaRepository.kt:429–453` maps it to public kind/code/stage/status and loses the cause. A safe typed reason can be extracted there, but missing response bytes cannot be recovered there.
- `NativeMediaRepository.kt:91–104`: Range-init fallback discards the first error if full preparation also fails. `createEntry:197–224` measures total successful preparation; `lease:279–287` exposes cache/byte/read mode and total preparation duration.

Use typed `UnknownHostException`, `SSLException`, actual timeout exceptions and known connection/errno signals. Do not classify by matching arbitrary exception text such as `"DNS TLS timeout secret"`. Preserve `CancellationException` rather than wrapping normal coroutine cancellation as a product failure. A cancelled preparation diagnosis is only meaningful when the application intentionally exposes an actual current interrupted result.

Public safe metadata must be bounded: allowlisted stage/reason/code, HTTP 100–599 only, finite nonnegative counts/durations, validated numeric business code, and at most one preceding Range failure. Do not expose the exception cause, raw request, host, path, credentials or arbitrary cause text. Old normalization is at `playback-recovery.js:4–28`.

### Existing real MPV data should be reused

| Existing acquisition | Data and display rule |
| --- | --- |
| `MpvPlaybackController.kt:513–557` | Real Surface dimensions/attachment/visibility, open/file-loaded/restart/VO configured/core-idle, requested/current decode/output, stop/load/output timing, end-file reason, fixed native failure, MediaCodec flags and source-safe events |
| `MpvPlaybackController.kt:560–594` | Safe bounded decoder/pixel/audio text; finite FPS/dimensions/frame drops/mistimed/delayed/AV sync/cache/audio rate/channels/delay/volume; real mute/pause |
| `MpvPlaybackController.kt:650–659` | User-requested MediaCodec sample only for actual `mediacodec-copy`, subsequent read fenced by current player/source revision |
| `MpvPolicies.kt:75–77` | Steady optional telemetry cadence 2 s, 500 ms during the first 2 s after explicit diagnostic request |
| `MpvMediaCodecDiagnostics.kt:1–27` | Fixed 30-value tuple; flags independently gate dimensions/crop/stride/slice/copy data, including zero-valued crop edges |
| `MpvState.kt:87–132` | Actual output-ready semantics, safe fixed native failures and signed end-file errors |
| `native/mpv/jni/bridge.cpp:25–35,88–148` | Bounded MediaCodec capture, fixed native failure/component/layout values; raw native logs are not returned to Kotlin |

The existing `safeEvents.takeLast(30)` display/export strategy can discard earlier Surface/layout/open flags when later metric rows are appended. Display known allowlisted keys grouped by purpose instead of showing only an arbitrary tail. Do not interpret arbitrary event text as a classifier cause.

`PlaybackDiagnostics.droppedFrames` defaulted to zero (`Playback.kt:114–124`); this must not be presented as a measured zero when optional acquisition has not produced a real value. Prefer actual optional `decoder_frame_drop_count`/`frame_drop_count` values, or make typed metrics nullable. Likewise absent timings represented internally by -1 must display as unavailable rather than negative elapsed time.

MediaCodec layout has three separate concepts: reported format/crop, FFmpeg fallback/override, and CPU copy planes/strides. Do not substitute one for another. Software decoding and direct Surface are not applicable to copy-layout checks. Partial/sample-active states must be visibly distinct from a complete sample; a complete sample does not prove that the physical display is correct. Do not start a new sample merely because an automatic refresh reads diagnostics.

Keep signed AV sync and native error codes. Configured dimensions, VO ready and playback restart are operational readiness signals, not optical first frame or audible output. The C3 direct-Surface device requires physical acceptance for final picture/MEMC claims.

### Optional current-source Loopback ledger

The old `playback_diagnostics.go:13–46,84–130` uses a maximum 24-source, 30-minute bounded ledger, storing local HTTP status/time by strict media token. It is read-only diagnostic state, not another media request. Old tests cover source isolation and GET/HEAD 200/206/416 at `playback_diagnostics_test.go:23–89`.

In the native server, actual local statuses exist at `LoopbackMediaServer.kt:80–96` (host/token/acquire/range failures), `:109` (normal 200/206), and `:114–115` (first source read fails before headers, giving 502). Mid-body failure at `:124` closes a truncated response after the headers have already been sent; do not retroactively claim the response became HTTP 502.

Smallest safe contract, if this parity item is included in the current integration:

1. A server callback records internal source/media identity, actual status and monotonic observation time when headers are chosen/sent.
2. The repository exposes status plus age only for the currently prepared media identity; absent mapping is unknown. Bound capacity/TTL, and keep token/URL private.
3. The controller/snapshot attaches the diagnostic only after matching current playback source/generation. Global last status is invalid.
4. Only a current local error plus failed/network current playback yields `localMedia`; a stale local 416 after recovery must not override `ready`.

Benefit: distinguish a local Range/file/cache serving problem after source preparation from an upstream registration/API/CDN rejection. Current upstream `AppFailure.httpStatus` is not a valid substitute. If the ledger is deferred, mark this branch unavailable/pending rather than assert it is implemented.

### Optional preceding Range failure

If Range initialization and full-download fallback both fail, retain one safe previous Range failure alongside the primary full-download failure. This explains the actual fallback path without leaking a recursive exception tree. Suggested shape: `{code,stage,httpStatus?,responseBytes?,networkReason?,elapsedMs?}`. It is evidence/export detail; the final failure drives the current judgment. Actual source identity must still match the current preparation. The old vector is `playback-diagnostics.test.cjs:200–210`.

This is smaller than a general error-chain framework. If deferred, document the missing evidence explicitly; do not claim the first cause is available from the final cause chain.

### Refresh and focus semantics

Old `app.js:3124–3145` gives the diagnostic content a scroll focus target, uses D-pad up/down for approximately 70% viewport paging, right toward refresh, and close/back to return to the invoking control. `:3146–3182` replaces judgment/suggestions/evidence and data rows on refresh while retaining scroll/focus. Native Compose can use normal focusable scroll and buttons; exact DOM mechanics need not be copied.

Old `app.js:3183–3199,3259–3286` fences asynchronous reads by playback generation/owner/presentation/source and current diagnostic identity. Refresh is read-only (`:3201–3258`): no pause, source resolution or retry. Native already has source-revision fencing in the MediaCodec request path; preserve it for any new classifier/export snapshot. Refresh should replace the three interpretation sections together, with no stale result appended below the new one.

### Platform exclusions

Do not port desktop/webOS-specific diagnostic runtime, Node error-code heuristics, HTML video readyState/CSS visibility, WebView/Chromium/User-Agent/JavaScript recovery internals, Go core launch/route details, Media3 track/decoder fallback branches, or webOS WSOLA details. Old `diagnostic-guidance.test.cjs:116–125` includes Node-only network mapping; those are not Android production code.

Retain the platform-independent semantics those tests sometimes cover: no raw secrets, unknown is not zero, current source isolation, typed network causes, real Range fallback history, signed errors, actual requested vs active decoding, and physical readiness limits. App/device/version/process bitness remain useful, whereas historical browser/runtime rows do not.

### Reusable vectors and checks performed

Old test extraction is feasible without bringing the removed application/runtime back into the repository. `playback-diagnostics.js` exposes a pure classifier. The old `diagnostic-guidance.test.cjs` imports webOS support at module top level, so running the entire file directly would unnecessarily revive a deleted platform dependency. Extract the Android-neutral synthetic input/expected category/action assertions into Kotlin helper tests or a small neutral fixture set instead.

Read-only oracle check actually executed on 2026-12-07: Node v25.9.0 loaded the exact exported old `playback-diagnostics.js`; 36 synthetic vectors passed category checks and the limit of two suggestions, including a direct hardware-only no-software-action assertion. Covered 25 categories: `dns`, `tls`, `timeout`, `connection`, `interrupted`, `rateLimited`, `rejected`, `server`, `storage`, `decrypt`, `upstreamEmpty`, `empty`, `noQuality`, `registration`, `source`, `preparing`, `localMedia`, `decode`, `mediaNetwork`, `unknownFailure`, `pendingPlayback`, `buffering`, `ready`, `incomplete`, `idle`. This proves the old oracle is extractable; it is not a native equivalence test.

Suggested native test groups:

| Old anchor | Native assertions worth porting |
| --- | --- |
| `diagnostic-guidance.test.cjs:13–41,98–104` | Direct/hardware-only never suggests software; ordinary actual hardware + automatic decode can; distinct rate/storage/decrypt/no-quality categories |
| `:21–31,43–65` | Typed reason and status precedence; current strict empty-body evidence; missing/string/nonzero byte counts never masquerade as zero |
| `:83–96` | Preparing/ready do not inherit held old preparation/decoder/local status failures |
| `:106–114` | Buffering is not a proven internet outage; local 502 is not upstream 502 |
| `:127–142` | Refresh replaces judgment, suggestions and evidence, preserving focus/scroll; use Compose UI assertions rather than source/DOM regex |
| `playback-diagnostics.test.cjs:4–15,71–84,101–150,200–210` | Missing vs zero, requested vs actual decode, signed errors/AV sync, privacy, actual Surface/audio state, phase timings and one preceding Range failure |
| `mpv-mediacodec-diagnostics.test.cjs:5–29,35–95` | Reported vs fallback layout, presence-gated zero crop, partial/active sample, software/direct applicability, valid overrides |
| `playback_network_diagnostic_test.go:18–68` | Typed DNS/TLS/deadline/cancel/refused/reset/unreachable; arbitrary exception text never supplies a reason; safe public metadata |
| `playback_diagnostics_test.go:23–89,127–171` | Only if ledger/timing implemented: bounded current-source local HTTP, actual operations and redaction |

Existing native `MpvMediaCodecDiagnosticsTest.java` already checks malformed tuple, independent zero crop presence and copy stride/slice. `MpvOutputStateTest.java` and native parser tests cover fixed native categories. Those tests establish data/parser behavior; they do not establish classifier parity, layout parity or real device picture quality.

### Related specs and acceptance boundaries

- `.trellis/spec/android/playback-and-media.md`: retain Android MPV policies, optional diagnostic acquisition, no raw native logs/secrets, C3 direct Surface, source ownership and readiness semantics.
- `.trellis/spec/android/navigation-and-focus.md`: visible focus, D-pad scroll/back and return paths.
- `.trellis/spec/android/index.md`: Android-only architecture and model/data boundaries.
- Task `prd.md`: R1 UI/function parity; R6 MPV/device capabilities; R12 accurate pending status; R13 remove redundant product copy while preserving necessary errors/actions.
- Task `design.md` and `implement.md`: current scoped architecture and ownership. Research role did not load `implement.jsonl` or `check.jsonl`.

## Caveats / Not Found

- This report freezes observations before the new diagnostic helper implementation; line numbers can move as other owners integrate. Re-read changed producer types before editing; do not revert another worker's work.
- No new native classification implementation or test was written here. The 36-vector check ran the old pure oracle only. Native helper equivalence, Compose focus/scroll and generated diagnostic export still need unified acceptance by the main session.
- No Gradle, ADB, MCP or physical-device operation was performed for this review. An emulator can validate labels, null/zero formatting, refresh/focus, source isolation and many deterministic failure vectors; it cannot validate the C3 optical first frame/MEMC/direct Surface behavior or physical audio output.
- The initial native model has no truthful current-source Loopback HTTP ledger, no preceding Range failure, and no per-failed-operation attempt/timing. These require the explicit small producer contracts above or must remain marked pending.
- `PlayerUiState` did not expose every old `background`/`seeking` flag. Do not fabricate these categories from a general phase label; expose a current authoritative flag only if needed and coordinated with the ViewModel owner.
- The old support/export test body and every device-specific decoder override were not comprehensively audited. Current JNI bounded parser data is sufficient to restore Android diagnostic presentation without changing native patches merely for parity wording.
- No external documentation/version lookup was needed: this is a comparison of repository code and the exact exported first-party project baseline, not a claim about current library APIs.
