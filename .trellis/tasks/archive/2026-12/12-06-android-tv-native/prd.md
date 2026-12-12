# Android TV native Kotlin migration

## Goal

Replace the current multi-platform Java/WebView/Go/JS implementation on `v2` with a maintainable native Android TV application for Android 14 (API 34) and later. Preserve the current TV visual design, reachable functionality and business behavior, while improving remote-control usability and retaining device-specific MPV quality and performance.

## Confirmed baseline

- Source baseline: `v2`, commit `dbe3517`; clean checkout at task creation on 2026-12-06. Changes remain on `v2`; historic instructions to merge into `main` do not apply to this request.
- Existing Android release: 0.2.204, versionCode 154, application ID `rocks.aston.hongguotv.mpv`, API 34 minimum, compile SDK 36, target SDK 35, arm64-v8a / armeabi-v7a / x86_64 (`android/app/build.gradle:5–61`).
- Existing shell embeds a Go local service and WebView; there is no existing Compose application to incrementally restyle. Current TV behavior is the UI baseline, not the official mobile application's UI.
- Reference APK: `/Users/saki/Downloads/红果免费短剧.apk.1`; locally verified package `com.phoenix.read`, version 7.4.5.32 (74532), SHA-256 `22c1dc79c465794b9f53a75076195dd3ec1dec307847ed9032d72a95656f3cf6`. Reference APKs, decompiled code and raw traffic remain outside Git.
- A newer official-channel APK was obtained through the official download QR chain and locally verified: `com.phoenix.read` 7.4.7.32 (74732), `/Users/saki/Downloads/hongguo-tv-reference/com.phoenix.read-official-candidate.apk`, SHA-256 `1f593cac3bb4f81067efb023c0d72b57026214ba6991a3b2d5fe23daf26d1011`; signer matches 74532. This is the verified downloadable channel version, not a claim of the latest version across all stores. Prefer this for targeted protocol reference.
- Current device discovery and `adb devices -l` show no connected TV or emulator. Historical device evidence does not count as migration verification.

## Requirements

| ID | Required outcome |
|---|---|
| R1 | Native Kotlin UI using Compose for TV, ViewModel, Coroutines and StateFlow; no production WebView/HTML interface or Go service after migration acceptance. Preserve the layout, colors, typography hierarchy, card proportions, overlays, navigation and loading/error behavior of reachable Android TV screens. |
| R2 | Preserve recommendation, search and search history/input methods, discovery/filtering, charts/rank radar, new shows/calendar, detail/episodes/seasons, actors/works and supported content types. |
| R3 | Preserve playback, continuous play, recommendation/episode/season transitions, resume, quality/speed/audio/subtitle options where currently exposed, background styling, remote controls, comments/replies/danmaku and their reachable actions. |
| R4 | Preserve account selection/login/phone/MFA/QR and LAN assisted entry, per-account and guest records, synchronization, favorites/likes/follow/reservations/notifications/watch statistics, including current pagination/filter/order/error behavior. Do not truncate existing data. |
| R5 | Preserve reachable settings, update/download/install/save, diagnostics, licenses and support QR. Do not restore previously removed/unreachable recommended-app or support navigation pages. Retain Android TV home integrations and supported deep links after tracing their current reachability. |
| R6 | Keep MPV Surface output, device detection, hardware/software policy, portrait aspect safeguards, media prefetch and patched primary decoder reuse. Retain necessary JNI, native patches, source provenance, build inputs and license/relink materials. Generic-device behavior and C3 Pro policy remain distinct. |
| R7 | Preserve media cache, Range semantics, CENC/decryption and authenticated dynamic playback-rule validation/update/rollback. Kotlin replaces fixed Go/JS business logic; necessary isolated dynamic JS rule execution may remain behind a typed contract, without browser UI. |
| R8 | Support in-place upgrade with the same package and release certificate; migrate existing accounts, local/cloud history, pending changes and settings durably and idempotently. Preserve old readable data until verified migration commits. No uninstall/reset as a migration technique. |
| R9 | Replacement APIs require evidence for signing/authentication, default filters, cursor semantics, field types and error behavior. Do not substitute global app-version constants or call a static decode an end-to-end validation. Prefer a newer reference only after obtaining and locally verifying it. |
| R10 | Organize app/core/feature/native responsibilities with inward dependencies and explicit contracts; use mature dependencies only where needed. Remove other platforms and obsolete implementations only after extracting Android-relevant behavior and replacing build/test references. |
| R11 | Remove old APKs, generated outputs, caches, temporary diagnostics, duplicate resources and obsolete documentation from the repository workspace; preserve current device conclusions and source/license/build evidence. Keep reference and raw research artifacts outside the repository. Improve ignore rules. |
| R12 | Deliver installable APK, refactored source, directory/architecture guide, API replacement and code-removal ledgers, reproducible clean-checkout build instructions, and evidence-based verification results. Label pending verification accurately; placeholders and disabled features do not satisfy parity. |
| R13 | User refinement (2026-12-07): show a five-point star for the player's favorite action/count, with outlined and filled states. Remove the connected-service label and visible technical or redundant explanatory copy. Retain actual content, action names, necessary results/errors and instructions needed to complete login or another action. Accessibility labels remain. This refinement supersedes literal baseline icon/copy parity. |
| R14 | User review refinement (2026-12-07): remove the added visible load-more controls; preserve original automatic/remote-boundary pagination. Review every main tab, subtab and popup against the current TV baseline, restoring original layout and reachable actions without adding controls. Verify the resulting UI and remote behavior on the accelerated TV emulator; source review alone is not visual acceptance. |

## Acceptance criteria

- A1 (R1–R5): Every reachable baseline feature has a source anchor, native destination, observable scenario and recorded result in the parity ledger. No stub response, sample catalog, TODO screen or silently disabled action counts as complete.
- A2 (R1–R5): Compare native UI against baseline at 1280×720 and 1920×1080; verify initial focus, visible focus, direction/edge behavior, repeat/long-press handling, scrolling/pagination, Back and focus restoration using remote-key sequences. Player input remains coherent across loading and overlays.
- A3 (R2–R4, R9): Protocol vectors and sanitized fixtures cover exact signing bytes/types, defaults, cursors, partial/duplicate/empty pages, API/session errors, account switching, canceled work and writes. Live read paths are verified separately; real SMS or publishing comments/danmaku requires explicit user instruction.
- A4 (R6–R7): Byte/range/decryption equivalence and race tests pass before old media/rules code is removed. Verify stale callbacks cannot switch sources or commit progress. Check Surface lifetime, one active decoder, prefetch cancellation, hardware policy and retained native marker/hash requirements.
- A5 (R8): Upgrade fixtures preserve credentials/account identity, guest/account history, favorites/likes, sync queues and preferences across interruption and rerun; same-signature install-over test does not wipe existing data.
- A6 (R6, R10–R12): A clean checkout builds with a checked-in Gradle Kotlin DSL/Wrapper and pinned inputs; lint, relevant JVM/instrumentation tests, APK package/certificate/API/ABI checks and native patch provenance checks pass. Runtime includes no Go executable, WebView business UI or non-MPV player engine.
- A7 (R6, R12): On Android 14+ TV, record remote navigation, real playback/seek/transitions/resume and upgrade results; on C3 Pro verify Surface direct output, decoder reuse, image behavior, audio sync and prefetch. Unavailable devices remain pending and prevent claiming full device acceptance.
- A8 (R10–R12): Removal ledger cross-checks build/CI/source references, retained licenses and current docs; artifact cleanup preserves required evidence outside the repo. Deliver APK path and SHA-256, build commit and a passed/failed/pending matrix.

## Out of scope

- Desktop, webOS, mobile touch UI and Android versions below API 34.
- Restoring features already removed or unreachable in the current Android TV UI.
- Publishing a public release, changing remote update channels, merging into `main`, replacing the release key, or deleting remote release history without separate instruction.
- A long-term legacy/backup implementation or reducing this migration to an MVP with incomplete parity.

## Risks and verification limits

- Protocol differences between current 73532-era identities and the verified 74732 reference require per-endpoint validation; obtaining a newer APK does not validate replacing all endpoint identities.
- Signed dynamic JS, exact integer/JSON behavior and media CENC/Range handling need independent equivalence checks before removal.
- Existing JNI symbol names, patched MPV binaries and release-certificate identity constrain relocation and install-over compatibility.
- No TV is connected at planning time; final device verification cannot be claimed until a suitable TV becomes available.
- Existing Trellis layer specs are unfilled backend templates. Migration-specific boundary and acceptance contracts must be persisted and reviewed before parallel implementation.

## R15 — Unified text alignment review (2026-12-07)

User: “像是这种文字没有居中，你统一review处理”. Review all retained tabs, buttons, filters, keyboard, dialogs and empty states. Correct content centering within actual focus bounds without changing intentional left-aligned business content or adding controls/help text. Preserve wrap/fixed dimensions and complete glyphs, including decimal 万 counts. Validate real production controls at normal/larger font scales and on the accelerated API34 TV emulator.

## R16 — Numeric dates and acceptance-fixture cleanup (2026-12-07)

User: “时间应该显示 2026/1/6 这种”. Full dates use locale-independent `yyyy/M/d`, without zero-padding month/day. Date-time labels retain their existing time-zone semantics and append numeric 24-hour time; compact chart axes, split calendar cells, clock-only and relative-time labels retain their purposeful layout. Never hard-code the example date. Verify year boundaries, local time-zone boundaries and multiple device locales. The blank covers on the two explicitly named upgrade acceptance samples are fixture metadata without real images; preserve the external migration evidence and remove only these agent-created guest samples through normal library actions, leaving real records and account state intact.
