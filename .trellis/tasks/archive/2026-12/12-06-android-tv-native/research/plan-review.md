# Research: independent migration-plan review

- Query: Does the parent native-TV migration plan preserve the requested scope, define non-conflicting ownership/contracts, and provide achievable removal and acceptance gates?
- Scope: internal; review of planning artifacts, research inventories and selected current source. No product edits, tests, builds, devices, credentials or Git operations.
- Date: 2026-12-06 (Asia/Shanghai).
- Review state: planning only. Implementation has not started. Final planning-summary approval is still required before task activation and implementation.

## Findings

The plan covers the requested full migration rather than a reduced MVP. Three Gradle modules with finer package ownership are compatible with the user's allowance not to split every responsibility into a Gradle module. The current parity ledger covers the rich reachable TV functionality, including calendars, follows, notifications, statistics, creator albums, comments and danmaku. The plan correctly retains Surface/JNI/patch behavior and distinguishes current one-decoder/demux prefetch from superseded dual-decoder experiments.

The following corrections were sent to the parent before final planning review. References identify the draft inspected; the parent may already have updated them. They are technical contract corrections, not unresolved product preferences.

### P1 — Preserve device-local statistics days; do not replace them with Beijing days

- Draft `design.md:33` says watch-stat day boundaries preserve existing Beijing-time behavior.
- Current `core/cmd/hongguotv/ui/watch-statistics.js:8–12` derives the day using local `Date.getFullYear/getMonth/getDate`; `:39` splits segments at local midnight. Summary dates and chart labels also use local Date (`:162`, `:175`, `:225–230`). `ui/app.js:9322` sends this locally derived day to the statistics API.
- The player clock separately uses `Intl.DateTimeFormat` with `Asia/Shanghai` (`ui/app.js:10368`), and calendar schedule formatting also explicitly uses that zone (`:7846`). Those facts do not establish the statistics timezone.
- Correction: define statistics day/week/month grouping and segment split in the device's local calendar zone. Keep the player clock and schedule date formatting's existing explicit Beijing behavior separately. Add midnight, timezone-change and a DST-zone fixture to prevent conflating them.

### P1 — Distinguish locally durable favorites/progress from upstream-confirmed actions

- Draft `design.md:39` says all remote mutations return confirmed results, naming favorites among failures that must not appear successful. This can be read as requiring online server confirmation for favorites.
- Current `account.go:171–182` applies a library change durably, then signals asynchronous synchronization. `library.go:244–249` updates favorite membership, and `:273–282` atomically records cloud changes and persists before returning success.
- `cloud.go:39–102` enqueues progress/favorite mutations, coalesces them and rejects only when the bounded outbox is full. In contrast, likes explicitly bypass that queue (`:49–51`), and `video_likes.go:48–98` waits for accepted upstream status before applying local membership. Reservations/comments/publications have their own confirmed-write contracts.
- Correction: model `local commit accepted / sync pending / sync failed / server confirmed` for queued operations. Preserve offline favorite/progress behavior and pending data. Keep synchronous confirmation for authenticated video likes and the existing relevant social/reservation mutations. Never turn an ambiguous failed publication into an automatic duplicate retry.

### P1 — Preserve bookmarked phone search separately from expiring input sessions

- Draft `design.md:52` and `:91` describe only expiring per-purpose phone-input sessions/tokens.
- Current `phone_search.go:22–23` explicitly distinguishes a persistent search bookmark capability from a renewable short foreground lease. `:65–104` loads and persists its 64-hex token and port in `phone-search.json`; `:122` uses that token in `/search/<token>/`. The short lease/nonces expire independently (`:126–128`, `:132–144`).
- Correction: retain/import token and port so an existing bookmarked URL continues to work when address/port remain available. Preserve port-conflict fallback, foreground readiness, bounded inbox, nonce checking and cancellation. Account/SMS/text one-shot sessions remain separate. Add a direct-upgrade bookmarked-search scenario to M03/M22.

### P2 — Keep Android Surface types outside pure domain models

- Draft `design.md:23` makes model UI/native-free, and `:31` assigns shared signatures to `core/model`.
- The representative `PlaybackController` at `:73–88` includes Android `Surface` (`:76`). Without an explicit placement distinction, implementation workers could put an Android surface API in the pure domain contract package or independently create competing abstractions.
- Correction: keep domain playback identity/state/commands and prepared-media lease contracts surface-free in model. Place the Android Surface-facing adapter/controller API in `core/playback`, with root-owned interface freeze and playback-owned implementation. State the exact interface-file ownership before workers edit callers. A single Android `:core` module does not remove the logical boundary.

### P2 — State achievable JS memory guarantees

- Draft `design.md:99` requires bounded HTTP/memory/instructions; the dependency research recommends an initial Rhino compatibility spike.
- `research/kotlin-toolchain-rules.md` explicitly establishes that Rhino has an instruction watchdog but lacks a hard per-context heap quota. Current Goja also lacks an explicit per-runtime heap cap; this is a preservation tradeoff rather than evidence for claiming a new quota.
- Correction: distinguish hard script/input/output/HTTP limits and CPU cancellation from measured heap growth/retention. If hard per-context memory isolation is required, reject Rhino at gate 0 and choose an engine that can prove it. Otherwise record actual measured production-path heap behavior and avoid a stronger sandbox guarantee than implemented. Keep unchanged signed-JS/Buffer/Promise/BigInt compatibility as a mandatory gate.

### P2 — Reconcile the now-verified newer reference and artifact readiness

- The inspected PRD baseline/risk still identifies only 74532 and says a newer verified APK is research work. `research/reference-app.md:15–31` now records verified official-channel 7.4.7.32 (74732), matching signer and external path/hash; it carefully does not claim a globally newest release.
- Correction: update parent baseline/risk/ledger and gate-0 research checkbox with those verified facts. Do not globally rewrite existing protocol identity/version constants merely because the new APK exists. No endpoint replacement is approved by the static JADX pass alone.
- At inspection, parent `implement.jsonl` and `check.jsonl` were empty and child artifacts were still being drafted. This is expected during ongoing planning; it is not a defect if completed before the final summary. Curate real spec/research references, validate every child, and preserve the required final-summary approval gate. Readiness is not established solely by creating eight child directories.

## Ownership and execution assessment

- Root ownership of app/navigation/composition, shared models, Gradle/dependency pins, CI/scripts and final pruning resolves the main concurrent-edit hazards. Package-scoped feature ownership, feature-prefixed resources and root locale catalog merge are appropriate. Before dispatch, replace abbreviated `core/model/**` ownership with actual conventional source paths so a worker cannot interpret it as permission to create a competing top-level source tree.
- The home/player shared-stage handoff should remain a root-composed slot or public surface contract. This avoids a home → player implementation import while enforcing one native playback instance. Home may progress on chrome/state before the actual stage lands, but a test-only fake must not ship as production completion.
- Rules artifact/control storage remains rules-owned; data owns accounts/library/settings/import coordination. Ensure the data worker's “all persistent writers” shorthand is not interpreted as permission to write rules' active/quarantine files independently.
- Root must update native relocation consumers in the same checkpoint: cache key paths, build preparation, binary/source pins, JNI facade, source-kit allowlists, notices, APK verifier and CI. The plan explicitly includes these handoffs and preserves patched arm64 for previews.
- Avoid deleting valid old Go/JS/vector source before native equivalents pass. The plan's baseline Git commit plus external reference artifact strategy supports comparison without creating a permanent legacy tree.

### Parent correction follow-up

The parent reported and source reinspection confirmed the substantive draft corrections: device-local statistics day grouping, queued favorite/progress acknowledgement, persistent phone-search bookmark plus foreground lease, Surface API placement under playback, honest Rhino bounds and the verified 74732 reference. The persistence section now explicitly permits a one-shot allowlisted, network-disabled WebStorage exporter solely for direct upgrade, with no visible old UI, old app.js or Go service; it remains subject to the executable import gate. No additional release-blocking planning omission was found. Manifest/child-artifact readiness and final-summary approval remain procedural gates, and actual engine/import/build/device proof remains implementation work.

## Technical spikes and acceptance gates

The engine, Chromium-origin import and supported clean native build path are explicit technical spikes. They do not require reducing product scope or introducing a new user choice. Their success must precede the corresponding removal gates:

1. JS engine: unchanged current resolver, exact wire/Buffer/base64/BigInt/Promise behavior, hard cancellation of all execution stages, post-cancel reuse, HTTP budgets, atomic update/rollback and target-TV performance.
2. Upgrade: a direct supported baseline-to-native upgrade path must recover WebView-only country/notification/last-auto-recommendation values as well as native prefs/JSON; no undocumented mandatory intermediate release. No empty/default reset counts as import.
3. Build: checked-in Wrapper/pins, supported staging/preparation rather than faking `GITHUB_ACTIONS`, patched MPV provenance, same signer/package and three ABIs from a clean source checkout.
4. Device: no TV/emulator is currently connected. Continue implementation/build/fixture work independently, but do not claim final remote/Surface/C3/data-upgrade acceptance until a final APK has been tested on a suitable device. Historical device observations and emulator software rendering cannot substitute.

No requirement-level omission requiring an additional product-scope question was found. Once the draft corrections/readiness checks are complete, the parent can present one concrete final planning summary and request the workflow-required approval. That approval must precede implementation; research completion alone is not delivery.

## Files found

- `.trellis/tasks/12-06-android-tv-native/{prd,design,implement,migration-matrix}.md` — reviewed parent requirements, architecture, ownership, gates and initial parity ledger.
- `.trellis/tasks/12-06-android-tv-native/research/{ui-parity,business-contracts,playback-media,build-cleanup,reference-app,kotlin-toolchain-rules}.md` — source-backed inventories and external/version research.
- `core/cmd/hongguotv/ui/watch-statistics.js` — device-local date/segment/summary semantics.
- `core/cmd/hongguotv/ui/app.js` — local statistics API day and separate Beijing player/calendar formatters.
- `core/cmd/hongguotv/{account,library,cloud,video_likes}.go` — durable local mutations versus synchronous confirmed likes.
- `core/cmd/hongguotv/phone_search.go` — persistent bookmark token/port plus short foreground lease contract.
- `.trellis/workflow.md` — planning artifacts, final review/activation and manifest readiness.

## External references

No new external source was needed for this internal plan review. Library/reference facts above come from the named research files; no unverified “latest” claim is introduced.

## Related specs

- `.trellis/spec/guides/cross-layer-thinking-guide.md` — one owner for units, state projections and contract decoding.
- `.trellis/spec/backend/index.md` — current template does not yet supply Android/Kotlin rules; explicit migration contracts must be established before implementation.

## Caveats / Not Found

- This is a source/planning review, not a build/test/device verification report. No product code was changed.
- Parent planning files are being edited concurrently; finding anchors refer to the reviewed draft and should be checked against the final revisions.
- Actual Compose screen/dp fidelity, native library loading, signing-key availability, live endpoint/auth behavior and interruption-safe upgrade remain implementation/acceptance work.
