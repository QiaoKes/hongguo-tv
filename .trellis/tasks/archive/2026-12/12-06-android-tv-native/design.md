# Native Android TV migration design

Status: implementing on v2 after explicit user approval. Source baseline is `v2@dbe3517`.

## Architecture and directory contract

Use Kotlin, Compose for TV, ViewModel and Coroutines/StateFlow. Retain the established MPV/JNI backend and Android device policies. Prefer three Gradle modules initially: `:app`, `:core`, `:feature`. This bounds build configuration without creating a module for every screen. Source packages inside core and feature correspond to the user's requested responsibilities; standard Gradle source/resource/test roots keep tooling conventional.

```text
app/                       application, Activity, composition root, navigation, manifest
core/src/main/kotlin/.../  model/, network/, data/, designsystem/, playback/, media/, rules/
feature/src/main/kotlin/.../ home/, discover/, detail/, player/, library/, account/, settings/
native/mpv/                JNI, parser, patches, pins, build metadata, bridge license
scripts/                   native preparation, build, verification, source/relink packaging
docs/                      current architecture/build/migration/API/removal/acceptance docs
licenses/                  applicable application/dependency/asset notices and license texts
gradle/                    checked-in Wrapper, checksum, version catalog
.github/workflows/         Android TV verification/artifact build, rules/source-kit workflows
```

Resources and tests use their owning Gradle module, with feature/package names reflected in resource names and test packages. Directory expansion into more Gradle modules needs a measurable reason such as an unwanted dependency that package checks cannot prevent; it is not the default.

Gradle direction: app → feature/core; feature → core; core → neither app nor feature. Logical core direction: model has no UI/native/network implementation dependencies; network → model; rules → model/network; media → model/network/rules contracts; data → model/network/rules/media contracts as needed; playback → model/media contract/Android; designsystem → model only when necessary. Features use domain contracts, designsystem and public playback surfaces; no sibling repository implementation imports. App constructs repositories, controllers and ViewModel factories.

Use constructor injection and a small application-owned container initially. Hilt, Room and Retrofit are not prerequisites: preserve atomic JSON storage and existing preference schema for migration, use OkHttp and Kotlin Serialization directly where exact signed wire bytes matter, and Coil for images with the existing JPEG fallback. Adopt DataStore/Room only if an actual retained behavior requires it; avoid introducing a new storage schema solely to use a library. Persist durable state independently from screen lifetimes.

Remove the single-value MPV flavor if it simplifies configuration: production application ID remains directly `rocks.aston.hongguotv.mpv`; debug remains `.debug`; namespace/JNI ABI names remain stable. Initial compile/min/target values stay 36/34/35. Do not combine this rewrite with an unrelated target-SDK or native-library upgrade. Proposed researched pins: AGP 8.13.2, Gradle 8.13, JDK 17, Kotlin Android/Compose/Serialization plugins 2.3.21, Compose BOM 2026.01.01, TV Material 1.1.0, Activity Compose 1.12.2, Lifecycle 2.10.0, Coroutines 1.10.2 and Serialization 1.9.0. Metadata compatibility was checked in research; actual dependency resolution/D8/R8/compile remains Gate 0. Pin distribution checksum and exact networking/image-library versions in the catalog during that gate. Leanback launcher and no-touchscreen requirement are retained; enforce any additional device-install filter only after verifying it does not exclude the supported projector.

## Shared interface rules (contract v1)

The root integrator owns `core/model` and shared signatures. Workers request contract changes through the root, which updates all consumers and the contract ledger before changes are used. No worker publishes a private second DTO/parser for a shared response.

1. Domain IDs are opaque decimal strings. Never convert 64-bit server IDs through Double or JavaScript-number semantics. Playback positions/durations are `Long` milliseconds; epoch timestamps name their unit. Watch-stat day boundaries preserve device-local calendar dates/midnight (including timezone and DST changes); the player display clock separately uses Beijing time.
2. Network DTOs are private to network/data mappings. Features receive domain models and typed failures, not JSON maps or transport Response objects. Absent, zero, false and empty string remain distinct where the protocol distinguishes them.
3. `RequestContext` captures account ID/guest owner plus monotonically increasing account revision before work begins. Query, playback, Surface and source replacements have separate revision counters. Results commit only if their captured identity still owns the target state.
4. Repository reads are suspend functions; observable durable state is StateFlow; one-shot navigation/UI effects are typed events. Coroutines cancellation releases the caller's lease without canceling another caller's shared work. Do not turn cancellation into an API error or auto-retry.
5. Failures distinguish input, auth/session/MFA/captcha, permission/locked/business, rate limit/retry-after, HTTP/network/TLS/timeout, schema/signature, rules verification/runtime, media range/layout/decryption/cache, native decoder/output and storage/migration. Retry policy belongs to the producing layer. UI localizes the code; no string-regex classification.
6. `Page<T>` contains stable ordered items, an opaque cursor tied to query identity, has-more and optional server total. Each endpoint adapter owns its actual offset/cursor/page-size/termination rules. Never impose one numeric page model or a new total-count cap across endpoints.
7. Mutations preserve their existing acknowledgement model. Progress and favorites can succeed after an atomic local commit and remain pending in a durable cloud-sync queue, including offline use. Video likes, reservations and discussion publications require confirmed upstream success; failed writes do not show a successful badge or auto-retry a potentially duplicated publication. All writes capture the owner. Incomplete remote snapshots cannot erase local records.

### Repository and navigation surfaces

| Contract | Input/output and behavior | Owner |
|---|---|---|
| `CatalogRepository` | recommendation channels/session cursors; search, suggestions/history/hot boards; discovery metadata/defaults/filter queries; official ranks/radar; new/calendar dates and content types | data worker, network DTO mapping supplied by protocol worker |
| `SeriesRepository` / `ActorRepository` | detail, episodes, seasons/availability, creator album/upload mapping, cast, related and actor works; stable IDs and explicit play/resume intent | data worker |
| `AccountRepository` | account/profile flow, phone/country/code/MFA and QR state machines, switch/logout, scoped RequestContext and auth expiry | data worker |
| `LibraryRepository` | guest/account histories/progress, favorites vs per-video likes, follows/reservations, inbox/read state, statistics and sync/import; all pagination/filter/sort semantics | data worker |
| `EngagementRepository` | episode comments/replies/likes and danmaku read/write; timeline milliseconds, authenticated confirmed actions | data worker |
| `SettingsRepository` | validated typed preferences including locales, Traditional conversion, decode/prefetch mode, sidebar/startup/feed/fullscreen/danmaku options | data worker |
| `AppUpdateRepository` | current release channel/check/download/verified install/save state, installer permission/result and collision-safe export; certificate verification | settings worker, platform integration by root |
| `PhoneInputRepository` | preserve the persistent bookmark-search capability token/port and stable URL separately from short foreground leases; expiring per-purpose sessions/QR for login/search/engagement, explicit bind/unbind/cancel, no stale-editor submission | data worker, typed callers in account/discover/player |
| `Navigator` | destination + stable content IDs, origin/focus key, explicit episode/resume intent; root routes effects without importing sibling implementations into features | root |

Small method names and exhaustive data classes are frozen in a compileable Kotlin contract checkpoint before implementation workers start; the table defines required semantics. Add contract methods for every ledger item, not generic success maps. Root reviews each method against the research inventory. Missing signatures are a gate, not permission for workers to stub behavior.

### Media, rule and playback boundary

```kotlin
data class PlaybackIdentity(val accountRevision: Long, val sessionRevision: Long)
data class MediaRequest(
    val seriesId: String, val videoId: String, val contentType: String,
    val quality: String?, val codecMode: CodecMode, val readingMode: ReadingMode,
    val allowQualityFallback: Boolean, val purpose: PreparationPurpose,
)
interface PlaybackResolver {
    suspend fun resolve(context: RequestContext, request: ResolveRequest): List<ResolvedRendition>
}
interface MediaRepository {
    suspend fun prepare(context: RequestContext, request: MediaRequest): PreparedMediaLease
}
interface PreparedMediaLease : AutoCloseable { val source: PreparedMedia }
interface PlaybackController {
    val state: StateFlow<PlaybackSnapshot>
    val events: Flow<PlaybackEvent>
    fun attachSurface(surface: Surface, epoch: Long, width: Int, height: Int)
    fun detachSurface(epoch: Long)
    fun play(identity: PlaybackIdentity, source: PreparedMedia, startMs: Long, playWhenReady: Boolean)
    fun pause()
    fun resume()
    fun seekTo(positionMs: Long)
    fun setSpeed(speed: Double)
    fun setDecodeMode(mode: DecodeMode)
    fun prepareCandidate(ticket: String, source: PreparedMedia)
    fun cancelCandidate(ticket: String?)
    suspend fun stop()
    suspend fun close()
}
```

These are design signatures, not a placeholder implementation. The Surface-facing `PlaybackController` interface above belongs to `core/playback`, not pure `core/model`; its contract file is frozen by root and coordinated with the MPV worker. Domain state/commands and all non-Android repository contracts remain surface-free in model. `PreparedMedia` exposes an app-owned readable URI plus safe metadata, actual reading mode and expiry. CDN URLs and content keys remain internal to media/rules. The player owns the lease through native stop/replacement; it releases old bytes only after MPV stops consuming them. The media-only loopback Range endpoint may remain because it serves libmpv bytes; remove the old business JSON server and Go process after migration. External phone input uses a small Kotlin endpoint/phone companion page, preserving stable bookmarked search token/port plus foreground lease and short-lived input sessions; this is not an in-app WebView UI.

All MPV control/Surface lifecycle changes reduce on one dispatcher with stop fences and stale-generation rejection. Keep the `rocks.aston.hongguotv.MPVLib` JNI class and native method ABI facade until explicitly migrated in one synchronized change. Compose AndroidView hosts one retained SurfaceView. Player supplies the shared media stage used by the home feed, so home never constructs a second decoder.

Keep the current one-decoder design, demux-only prefetch and patched primary MediaCodec reuse. C3 direct output remains gated by the existing manufacturer/device/platform policy; generic devices retain their own output path. Preserve requested vs actual decode state, no automatic software fallback on the protected C3 direct path, aspect safeguards, mute-before-stop and exact Surface epochs. Prefetch has one actual lane with recommendation priority over adjacent episode, bounded budgets, typed failures and cancellation ownership transfer on foreground claim.

Media equivalence includes the entire MP4/CENC parser and byte-patching behavior, not just AES. Retain cache-key inputs, single-flight/waiter ownership, cleanup-before-retry, 512MiB budgets, exact ETag/length checks, arbitrary AES-CTR offsets, If-Range/HEAD/416 behavior and bounded fallback rules described in `research/playback-media.md`. A raw CDN URL is not an equivalent replacement.

Rule execution is isolated behind `PlaybackResolver`. Kotlin implements fixed protocol/profile algorithms; signed dynamic JS repair remains in a small engine adapter. Preserve the six-function host ABI, uppercase option keys/base64 Key representation, exact integers/JSON, Ed25519/hash/product/expiry/vector validation, existing script/input/output/HTTP/decompression limits, hard CPU interruption and atomic activation/rollback. A coroutine timeout alone cannot terminate CPU-bound JS. Rhino 1.9.2 is the first compatibility spike because it is a maintained pure-JVM engine with an instruction observer; it does not provide a per-context hard heap quota, and the current Goja runtime does not establish one either. Measure heap/performance under the existing bounds; do not claim a hard quota. If compatibility/watchdog/performance tests fail, evaluate a proven QuickJS runtime and its Kotlin/NDK/dependency costs without removing JS repair. Engine selection is gated on executable vectors in `research/kotlin-toolchain-rules.md`; no migration declaration until those pass. Existing data-only profiles do not justify silently deleting dynamic repair.

## Persistence and upgrade

Data worker exclusively owns `files/hongguo-tv/account.json`, `library.json`, `accounts/<uid>/library.json`, other retained settings/notification/stat/input files and SharedPreferences schema mapping. Rules owns verified artifact/control/active/previous/quarantine persistence; data coordinates import via an explicit rules adapter and never writes those files independently. Root retains application/certificate identity and installs over baseline for acceptance. Preserve guest and each account namespace, server ID/string precision, pending upload/deletion state, timestamp precedence and existing keys/defaults. Read the full existing record set; do not introduce arbitrary import/pagination limits.

Migration algorithm: read and validate → create versioned target/temp data → fsync/atomic replace under single-writer ownership → reopen and validate target → persist commit marker. Crash before commit retries from intact source; crash after commit reopens target. Never rename/delete the only valid old credential/history copy before validation. Keep migration source in existing data paths only as long as needed for rollback; no repository legacy tree. Corrupt data produces a recoverable typed diagnostic; it never silently becomes an empty library. Preserve existing preference names initially instead of changing storage and UI simultaneously. Android SharedPreferences is authoritative for current playback choices, but Chromium origin storage also contains country/notification/last-auto-recommendation values. Gate 0 must prove a direct importer across existing dynamic origins. A narrowly scoped one-shot read-only WebStorage exporter is permitted solely inside the upgrade routine if needed: no visible WebView UI, no old app.js/Go service, no network, only allowlisted keys and durable migration commit. This migration component is not a second UI implementation. Prefer a tested direct reader if it is simpler; do not force users through an intermediate APK or silently reset these values.

Account switch cancels scoped reads/prefetch, fences playback, flushes eligible progress to the captured old owner, advances account revision, then publishes the new owner. Late callbacks cannot write to the new account. Sync keeps local pending changes on partial remote fetch/error and distinguishes pull from upload failures.

## TV UI and focus

Port the current dark video-feed layout and fixed left rail. Theme starting tokens: background `#0c0d12`, rail `#15151c`, content `#111217`, text `#f7f7fb`, accent `#f35d7b`; brand red `#DB411E`. CSS pixel measurements are reference evidence; determine dp from baseline viewport/density before final spacing acceptance. Maintain five/seven-column responsive catalogs and normal-dialog versus player-detail-drawer distinction.

Designsystem owns visible focus separate from selection, stable FocusKey/zone restoration, modal focus trapping, scroll-following and non-focusable decoration. Root owns the navigation/overlay host. Feature workers own local focus routes and expose entry/return focus keys. Use official Compose focus/navigation primitives, predictable explicit zone boundaries, stable item keys and FocusRequester/BringIntoView where needed.

Preserve the baseline Android key contract: confirm toggles play/pause and reveals controls in one press; MENU focuses last bottom control; seeks may repeat, destructive/confirm/feed/episode switches do not. Up/down in feed versus fullscreen/player retains different drama/episode meaning. Back unwinds IME/editor/modal/controls/fullscreen/detail/destination/exit in baseline order and restores prior focus. Modal/IME interaction never leaks playback keys. Focus and list state survive pagination/filter return without rebuilding all cards. No separate Android playback command drawer, hidden volume panel, duplicate decode card or restored recommended-app page.

## Parallel ownership and handoffs

Every implement/check worker is told it is not alone and must preserve other workers' edits. A worker edits only its assigned paths and tests, reports requested shared edits to root, and never reverts an unfamiliar change. Root owns integration commits and conflict resolution on `v2`.

| Worker lane | Exclusive product paths | Public handoff | Dependencies |
|---|---|---|---|
| Root integration | app/**, core/model/** package, root Gradle/catalog/wrapper, CI/scripts, shared architecture specs and docs, final pruning | contract checkpoint, navigation, container, signing/build/device acceptance | all lanes |
| Network/rules | core network/rules packages and matching fixtures/tests | typed DTO adapters, signer/identity, PlaybackResolver, signed updates | contract checkpoint |
| Data/migration | core data package and matching tests | repositories, auth/library/settings/input state, migration and sync | contracts; endpoint adapters |
| Media | core media package and matching tests | leased app-owned byte source, Range/cache/CENC | contracts; resolver/transport |
| MPV | core playback package, native/mpv/** and matching native/JVM tests | controller, device capabilities, native pins and source package path list | contracts; PreparedMedia |
| Designsystem/home | core designsystem and feature home packages/tests/resources | theme/focus widgets/feed chrome; shared stage slot | contracts; player stage surface |
| Discovery/detail | feature discover/detail packages/tests/resources | search/ranks/radar/new/calendar/detail/actor UI and typed navigation effects | contracts; designsystem; repositories |
| Player | feature player package/tests/resources | shared stage/overlays/engagement/prefetch coordinator and history intentions | contracts; designsystem; playback/media/data |
| Library/account/settings | feature library/account/settings packages/tests/resources, update implementation under owned settings platform package | all library/auth/settings/update UI | contracts; designsystem; data/rules/update platform hooks |
| Cross-review | no uncoordinated shared writes | findings with anchors, assigned fixes, rerun evidence | integrated tree |

Physical package paths under core/feature are frozen once root creates conventional source roots. Exclusive ownership applies equally to resources; prefix names by owner and do not edit shared `strings.xml` concurrently. Root owns a localization catalog merge; each lane supplies its feature strings and existing locale mappings. Playback/native moves require root to update script/allowlist/cache consumers in the same checkpoint. No simultaneous blanket formatter or mass source relocation.

## Rollout, cleanup and risk gates

Use short-lived coexistence only while generating baseline/differential evidence. New native entry becomes the only production entry after parity checks; remove old Java shell, embedded UI, Go executable/modules, desktop and webOS once their Android contributions are extracted. Do not create legacy/backup/old trees or ship two implementations long term. Keep baseline `dbe3517` reachable in Git and store reference artifacts externally for comparisons.

The root removal ledger records old source → retained capability/artifact → replacement/test → reference scan → deletion. Remove dead recommended-app bridges/providers/queries only after confirming no reachable Android consumer. Retain support QR, emoji, locales, Traditional dictionary, launcher integration, update protocols, licenses and native relink/source artifacts. Replace version parsing and APK verification together with Kotlin DSL/Go removal; preview builds must use patched arm64 MPV, not stock binaries.

| Risk | Mitigation / release gate |
|---|---|
| Feature omissions or mobile UI drift | exhaustive reachable parity ledger, source anchors, screenshot and key-sequence comparison |
| Signing/version changes break protocol | endpoint-specific identity profile, exact byte vectors and live read evidence |
| Dynamic rules lose semantics or cannot stop | execute existing vectors against selected engine; hard interrupt/memory test before removal |
| CENC/Range corruption or cross-source reuse | byte differential fixtures, validator/offset/cancellation tests, native playback |
| Decode/MEMC/image regression | preserve patches/device policy and run final-APK C3 device matrix; do not infer from emulator |
| Lost account/history/preferences | same ID/certificate, idempotent crash-safe migration, signed install-over validation |
| Hidden build coupling | clean source checkout, no ignored outputs, pinned downloads/source kit and APK isolation checks |
| Concurrent edits | centralized shared contracts/Gradle/app, path/resource ownership and handoff gates |
| Missing TV | continue code/build/fixture work; mark device acceptance pending, never report full acceptance |

Historical CI-only guards are implementation restrictions. The explicit current user request authorizes developing a supported clean-checkout build. Root may add platform-aware JNI staging and use hash-verified pinned/patched native artifacts with provenance; Linux remains the reproducible full MPV rebuild route. Do not fake GITHUB_ACTIONS or silently use stock libmpv. Deliver signed installable artifacts without publishing a release or merging into main.
