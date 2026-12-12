# Research: business persistence, rule contracts and migration

Continuation of `business-contracts.md`, split to preserve complete sub-agent context without injection truncation. Source findings, schema anchors and caveats below are unchanged. Date: 2026-12-06.

### 5. Exact persistent data and migration ownership

Android `CoreService.java:105` uses `cacheDir/minireel` for media and `filesDir/hongguo-tv` for `HONGGUO_TV_DATA_DIR` (`CoreService.java:109`). Read account data from existing app-private paths during upgrade; changing applicationId/signature or uninstalling before install destroys that upgrade path.

| Existing location | Schema / facts | Native owner and constraints |
| --- | --- | --- |
| `files/hongguo-tv/account.json` | version 1; session `{device_id,install_id,cookies,token?,device?,registered?}`, profile `{uid,name,avatar?,phone?}` (phone already masked), login_method; device `{cdid,clientudid,openudid,created}` | `core/data` account/session persistence only; network sees immutable credential snapshots, no independent writer |
| `files/hongguo-tv/library.json` | version1 guest library; entries detailed below | `core/data` library owner; guest remains distinct from signed-in state |
| `files/hongguo-tv/accounts/<uid>/library.json` | same schema plus owner_id and cloud outbox/tombstones/import watermarks | same single writer; must preserve all accounts, not just current profile |
| `files/hongguo-tv/accounts/<uid>/notifications.json` | version1, follow_snapshots, reservation_snapshots, items, last_check_at; item read flag and checked state | `core/data` notifications; preserve account scoping |
| `files/hongguo-tv/search-history.json` | `{items:[...]}`, max10, device-scoped; normalization max100 UTF-16 units | `core/data` discovery persistence; do not fold into viewing history/account cloud |
| `files/hongguo-tv/watch-statistics/<hash>.json` | hash = first16 SHA256 bytes of owner ID in lowercase hex; version1/since/reset_at/revision/days/batches; daily ms + type and genre aggregates, last366 days | `core/data`; retain revision and dedupe batch IDs; never reconstruct from playback positions |
| `files/hongguo-tv/phone-search.json` | persistent 64-hex capability token and port; short foreground lease is runtime only | `core/data` imports bytes; phone-input implementation receives config; preserving token keeps bookmarked phone form valid when address/port still available |
| `files/hongguo-tv/playback-custom-device.json` | anonymous playback custom-device preference, separate from account ID | `core/data` imports; `core/rules` consumes; never overwrite account device identity |
| `files/hongguo-tv/playback-repair/preference.json` | `{enabled:bool}` | `core/data` preference import; rules runtime must honor it |
| `playback-repair/modules/` and `playback-profile/` under data dir | signed cached control/active/previous/quarantine state | `core/rules` owns validation/activation; import verified artifacts or retain source until reverified, never blindly trust old file names |
| `SharedPreferences` file `playback` | `settings` JSON; sidebarDisplay expanded/icons; startupPage recommend/rank/new/history/favorites; locale zh-CN/zh-TW/ja-JP; autoCinema enabled default; recommendationAutoCinema disabled default; recommendationDirection all/landscape/portrait; playbackMenuHint seen/unseen; announcementRead:<id> booleans | `core/data` one-time migration with DataStore target; existing Java source `PlaybackPreferences.java:13` |
| `SharedPreferences` `tv_home_channel` | channel/program row metadata and suppression choice | data/platform TV-home integration; retain suppression instead of republishing removed programs |
| `SharedPreferences` `HongguoTVUpdates`, `HongguoRecommendedApps` | verified manifest/install and permission/status state | settings/platform updater owns current app-update lifecycle; recommended-app page is retired and does not require reintroduction; avoid resurrecting stale pending installs |
| Chromium localStorage | phone country `hongguo.account.phoneCountryCode`; notification popup seen IDs `hongguo-notification-seen:<uid>`; last auto-recommendation series `hongguo.lastAutoRecommendationSeries` | native migration owner must explicitly account for origin storage; there is no existing universal native export of these keys |

Library schema (`library.go:24`): entry `{drama,episode,video_id,position,duration,completed,last_played_at,favorite_at,liked_at,liked_videos:[{video_id,episode,liked_at}]}`; times for stored history/favorite/like are milliseconds, position/duration are seconds. Library aggregate `{version:1,entries,owner_id?,cloud?}`. Cloud (`cloud.go:18`) `{sequence,pending:[{sequence,kind,series_id,value?,entry}],hidden:{kind:id -> timestamp},last_sync,guest_history:{series_id -> lastImportedTimestamp}}`.

Important atomicity:

- Existing JSON stores fsync a private temp file and rename; only then publish in-memory success (`library.go:285`, `account.go:89`). Kotlin must preserve this atomicity (AtomicFile or a Room transaction), including new outbox + library record + guest watermark in one commit.
- Pending progress/favorite operations are coalesced by kind+series, bounded2000; hidden tombstones bounded2000 (`cloud.go:39`). Likes are synchronous confirmed upstream writes, never legacy queued operations (`cloud.go:49`, `video_likes.go:48`). Do not turn a failed authenticated like into a local successful badge.
- Owner check guards every mutation (`account.go:171`). Guest history import is explicit, preserves original timestamp, imports only newer valid progress and respects hidden/import watermarks; does not import favorites/likes implicitly or modify guest store (`guest_history.go:21`, `guest_history.go:70`).
- Cloud pull must obtain the complete remote snapshot before merging so partial network failures never erase local memberships (`cloud_test.go` regression tests). Metadata failures must not prevent valid membership/progress updates.
- Preserve restart behavior, offline writes, rollback on disk failure, repeated migration, corrupt/partial files, all accounts, owner switching during a request, large IDs, milliseconds/seconds and pending mutations in meaningful fixtures.

`settings` JSON defaults from `ui/app.js:548`: speed1, volume100, quality empty(auto), danmaku false, danmaku_region current, danmaku_size100, prefetch_mode full, portrait_background black. Restore validates speeds .5/.75/1/1.25/1.5/2, quality 3-4-digit P, danmaku region current/half/quarter, size100/125/150/175/200; Android forces system volume100 and hides app volume (`ui/app.js:3038`). Decoder mode is separately persisted by native MPV integration; coordinate with playback researcher rather than assuming it is part of this JSON.

No existing Kotlin/DataStore/Room migration is present in inspected business files. WebView origin storage extraction is a genuine technical unknown: majority settings already live in native SharedPreferences, but country/popup/auto-recommendation keys do not. Retain these source files until there is a tested importer; do not claim a full settings migration by importing only `playback.xml`. A transitional one-shot exporter is an option; it must work for a direct supported upgrade path and not force all users through an undocumented intermediate build.

### 6. Encryption and dynamic playback rules

- `minireel.go:2011` decodes content keys; MP4 CENC media decrypt at `minireel.go:2220` requires a16-byte AES key. Sample AES-CTR with8/16-byte IV is at `minireel.go:2477`; protection metadata is removed without moving sample offsets (`minireel.go:2536`). Media cache/download/Range/decrypt belongs to `core/media`; key/resolution algorithms belong to `core/rules`; Surface/native decoders belong to `core/playback`. Do not let UI hold decryption key material.
- `resolverwire/wire.go:13` is a useful reference boundary: input VID/codec_mode/content_type; output main HTTPS URL, ordered max2 backup URLs, key, codec/width/height/quality/duration. Max input16KiB, result256KiB, HTTP5MiB; signed media URL bytes must never be normalized (`wire.go:58`).
- Current dynamic system has **two real formats**, not just a JSON settings file: data-only native playback profile and signed JS resolver repair. Profile schema carries gate hosts/path/UA/query/body/signing constants, whitelisted substitutions and fixed algorithms (`playbackprofile/profile.go:38`); builtin version2026.11.25.1. Source attribution/license cites `miaoxiaohu/hongguoTV` commit312e7f2 and GPL-3.0-only (`profile.go:1`).
- JS runtime is Goja, max1MiB script, builtin version2026.11.24.1, no filesystem/account state/native signing or native resolver fallback; exposed host functions only hash/cipher/random/gzip/gunzip/http (`jsresolver/runtime.go:1`, `runtime.go:57`). Replace the Go host with Kotlin and a bounded embedded JS runtime only if the JS update channel remains required; removing all executable-rule support while claiming rule parity would be false. An equivalent supported-format migration needs validated old/new artifacts before old channel removal.
- `jsupdate/manifest.go:19` products: hongguo-playback-resolver and hongguo-playback-profile; schema1/protocol1/host_api1. Ed25519 signature verifies exact canonical payload bytes; revision high-watermark, issue/expiry (<=30 days), enabled/disable semantics, SHA256, size, URL allowlist. Profile <=256KiB; manifest <=8192. Strict unknown/trailing/duplicate fields and bounded nesting are required by profile parser, not Kotlin Serialization defaults.
- `jsupdate/manager.go:40` persists active_verified/control/active/previous/quarantine; runtime swaps are serial and rollback-capable. One immutable profile per in-flight runtime prevents mixing signed fields (`playback_profile.go:24`).
- `jsupdate/download.go:15` dedicated resolver-js and resolver-profile release roots, explicit proxy routes then direct; updates send no cookie/token/referrer and follow no redirects. An HTTP200 HTML/invalid signature/truncated response must not prevent trying the next route. Preserve official trust anchor and publisher source/build reproduction; private signing material never enters APK.

### 7. Minimum logical Kotlin contracts (proposal for root to freeze)

Put domain models and narrow interfaces in `core/model`; no HTTP/Room/JNI/Compose types. Repository implementation names below identify responsibilities, not separate Gradle modules. A single `CatalogRepository` can expose scoped methods; avoid building a generic string-based endpoint dispatcher in UI.

| Contract | Minimum operations / state | Implementation ownership |
| --- | --- | --- |
| `CatalogRepository` | `recommendations(channel, token)`, `categories(selection, token, includeSelectors)`, `ranks(selection, token)`, `newSeries(gender, token)`, `releaseCalendar(date, token)`, `rankingRadar(refresh)`, `search(query, token)`, `suggestions(query)`, `searchDiscovery()`, `actorWorks(actorId)` | `core/network` protocol adapters + `core/data` repository; feature/home and discover consume |
| `DetailRepository` | `series(target)`, `seasons(seriesId)`, `nextSeason(seriesId)`; target differentiates series/album/actor; return complete validated episode directory plus web/social metadata | same data owner, separate adapter files; detail/player consume |
| `AccountRepository` | `StateFlow<AccountState>`; start/refresh/cancel QR login, send SMS, submit code, verify MFA, cancel, logout, sync, importGuestHistory(owner) | `core/data`; exclusive session owner; network signer/client has no independent persistence writer |
| `LibraryRepository` | `Flow<LibrarySnapshot>` scoped to owner; progress/favorite/current-video like/remove/clear, `followUpdates(token)`, setFollow, reservations(token/mode), setReservation, notifications/read/all-read | `core/data`; do not merge distinct upstream mutation semantics into one optimistic toggle |
| `DiscussionRepository` | comments, replies, danmaku windows, engagement; publish comment/reply/danmaku, set comment like, delete own comment | `core/data` with network adapters; `feature/player` UI owns panel state, not protocol |
| `SettingsRepository` | `StateFlow<AppSettings>`, persisted setting edits, search-history read/record/clear, watch-statistics observe/reset/record segments | `core/data`; search/history feature may use a focused wrapper rather than new persistence writer |
| `PhoneInputService` | short-lived scanned input sessions (phone/code/search/text) + reusable bookmark search foreground lease/start/ack/cancel and QR payload; no Activity/Composable in contract | Kotlin LAN service + data token config; feature/account/discover/player share it |
| `RuleResolver` + `RuleUpdateRepository` | typed resolve input -> playback candidates; immutable versioned profile/JS runtime; status/check/setRepairEnabled/custom-device; validated rollback/disable | `core/rules`; interface can be existing separate root-owned contract files |
| `MediaRepository` | prepare/observe/cancel/prefetch/release lease for resolved candidates; Range URL/local media reference with diagnostics, never cleartext key to feature | `core/media` |
| `PlaybackController` | Surface lifecycle, load/prewarm/promote/switch/seek/pause/speed/decoder policy, playback state and diagnostics; device patches remain native | `core/playback`; main player coordinator connects data, media and controller |
| Platform settings contracts | app update, TV-home publication/suppression, app diagnostics including reachable support QR, announcements/read acknowledgement | settings/platform implementation; root/playback researcher to freeze current Android platform methods; recommended apps and standalone support pages remain excluded |

Page token proposal: use sealed source-aware tokens (Category offset/session/shown; Recommendation offset/session/cell/plan; Rank offset/session/selectors; SearchApp offset/searchId/passback vs SearchWeb consumedPages; Subscription offset/session/**nullable**subscribeOffset; Follow opaqueCursor). Do not make every feature construct maps of wire parameter names. UI should observe `PageState` with stable item keys, load state, error/retry and explicit continuation; empty filtered page can still advance.

Shared result proposal: `AppError` categories invalid-input, login-required, session-changed, network/timeout, upstream-rejected/challenge, invalid-data, storage, playback(stage,code). Errors carry safe display message + retryability; write ambiguity is not a retryable read. Coroutine cancellation is rethrown. Units should be explicit (`positionMs` on Kotlin boundary with lossless legacy seconds conversion) and timestamps `Long`; all upstream IDs remain `String`.

Migration ownership: one data owner builds `LegacyImport` DTOs and a migration transaction, captures all legacy paths before enabling new writes, imports under a schema/version marker and only marks complete after durable target data validation. The account/session, library/outbox/guest watermark, settings, stats, notification, phone bookmark and verified rule artifacts are one inventory, even if independent routines import them. Feature workers never read old JSON or SharedPreferences directly. Network workers never open storage. Rules worker solely validates/imports rules state; data migration passes paths/config via an explicit adapter. No worker should independently create another account.json or overwrite `playback` settings.

### 8. Suggested parallel slices and integration gates

1. Root owns `core/model` contracts, Gradle/module graph and navigation composition; publish these before implement workers. Root alone resolves cross-contract changes and shared resources/dependency versions.
2. Network worker owns transport/signature/device/DTO/website parser files in `core/network`; uses fixed signing/device/wire fixtures. Interface is pure `SignedRequest` and typed protocol adapters, plus immutable credentials from account repository.
3. Data worker owns `core/data`, legacy import and all persistent writers plus repository implementations. Can split account vs catalog adapters only after exact subdirectories are assigned and shared DTOs frozen. Interfaces above are authored by root, not edited independently by workers.
4. Rules worker owns `core/rules` (profile signer, parser, verification/update runtime), collaborates on crypto byte primitives with network owner through explicit shared core/model interface; no duplicate divergent signers.
5. Media/playback workers own independent `core/media`, `core/playback`, `native/mpv` with typed candidate->media->controller boundaries. Playback native patches must not be deleted by broad directory cleanup.
6. Feature workers own only assigned feature directories and consume repository interfaces; UI tests use in-memory fakes in tests, never placeholder production implementations.
7. Meaningful gates before removal: signing vector parity; input/default/cursor/field/error parser fixtures; direct old->new upgrade across guest/auth/multi-account/offline queue; logged-in/guest network tests; background/cancel/account switch races; real-content first/next/season playback; all current reachable UI scenarios. Record never-tested API branches as unverified.

### 9. Regression assets to retain or translate

- `passport_sign_test.go`, `passport_device_test.go`, `passport_international_test.go`, `account_mfa_regression_test.go`, `account_scan_test.go`, `account_feedback_test.go`: wire vectors, identity/QR/MFA lifecycle and failure behavior.
- `lists_test.go`, `rank_filters_test.go`, `search_web_test.go`, `search_discovery_test.go`, `search_history_test.go`: source cursor/default/filter/parser behavior.
- `library_test.go`, `library_clone_test.go`, `cloud_test.go`, `guest_history_test.go`, `video_likes_test.go`, `notifications_test.go`, `watch_statistics_test.go`: persistence, owner isolation, full snapshot, guest import, sync/like invariants.
- `series_directory_test.go`, `series_seasons_test.go`, `related_seasons_test.go`, `creator_album_test.go`, `discussion_test.go`, `player_actions_test.go`, `engagement_test.go`: episode/series identity, season/album mapping, interaction mutation correctness.
- `core/internal/jsresolver/*_test.go`, `core/internal/jsupdate/*_test.go`, `core/internal/playbackprofile/*_test.go`, playback-profile/sign/mobile-v5/media Range tests: trust/wire/cancel/rollback/CENC behavior.
- Curate minimal anonymized protocol fixtures into owning Kotlin tests before old implementation removal. Raw request dumps, personal credentials, APKs and decompilation trees stay outside repo.

## Related Specs

- `.trellis/workflow.md`: planning before implementation, persistent research and sub-agent role protocol.
- `.trellis/spec/backend/index.md`: current backend guideline index is a scaffold (entries marked To fill), so it is not an existing Android/Kotlin contract.
- `.trellis/spec/guides/cross-layer-thinking-guide.md`: use when freezing models/error/owner/cursor units across network/data/UI/media boundaries.

## External References

None were fetched for this internal protocol inventory. This report does not claim upstream endpoints still respond today, or certify reference APK version. Android/Compose/library versions and APK provenance are separate root/research responsibilities. Local source provenance for playback profile is preserved above.

## Caveats / Not Found

- No credential-bearing live reads or mutations were run. Existing tests/comments mentioning prior live verification are historical evidence, not this session verification.
- No Kotlin migration implementation exists in inspected business files. Native SharedPreferences migration is straightforward in design; Chromium origin storage importer and direct upgrade behavior still require a technical proof.
- Legacy search allows80 codepoints for actual result query,100 UTF-16 units for recent-history/UI input,100 codepoints for suggestions. Preserve observable limits or deliberately reconcile with tests; do not assume all limits are the same.
- The reference APK (74532) is newer than most baseline account/browse signature identity (73532), but newer source does not validate replacing protocol identity globally. Record each changed endpoint's APK source/version and observed wire behavior.
- Final end-to-end release needs Android TV14+ device evidence, valid package/signing upgrade, real MPV/media tests, and upstream auth/read/write verification. A successful Gradle build alone does not establish equivalence.
