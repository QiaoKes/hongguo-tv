# Research: Playback, media cache, CENC, and native preservation

- Query: Which MPV/JNI, Surface, device, prefetch, media, and rule behaviors must survive the Kotlin/Compose Android TV migration, and where should their boundaries live?
- Scope: Internal source and repository evidence; planning only. No builds, live calls, device operations, or product changes performed.
- Date: 2026-12-06
- Baseline: `v2` sources observed in this working tree; current Android configuration is API 34 minimum, compile 36, target 35, MPV-only flavor, application ID `rocks.aston.hongguotv.mpv` (`android/app/build.gradle:13`, `:19`, `:28`, `:35`).

## Findings

### Files found

| Source | Responsibility / migration destination |
| --- | --- |
| `android/app/src/mpv/java/rocks/aston/hongguotv/MPVLib.java` | Minimal libmpv JNI API, main-thread event drain; preserve native ABI facade or rename JNI in the same change. |
| `android/app/src/mpv/java/rocks/aston/hongguotv/MpvPlayerBridge.java` | Main playback lifecycle, Surface ownership, generations, output readiness, diagnostics, fallback; extract to `core/playback`. |
| `android/app/src/mpv/java/rocks/aston/hongguotv/MpvPlaybackPool.java` | Despite its name, one primary decoder plus demux-only candidate preparation; merge into playback controller after parity. |
| `android/app/src/mpv/java/rocks/aston/hongguotv/Mpv*Policy.java`, `MpvSourceSwitchState.java`, `MpvStopFence.java`, `MpvOutputState.java`, `MpvDecodeMemory.java` | Small testable device/lifecycle policies; retain their behavior and migrate alongside controller. |
| `android/mpv-jni/bridge.cpp`, `media_codec_layout_parser.h`, `LICENSE` | MIT JNI, native-only log classification, bounded MediaCodec diagnostics; relocate to `native/mpv/jni`. |
| `scripts/mpv-patches/0001-audiotrack-multi-instance.patch` | AudioTrack process-wide JNI reference safety; preserve. |
| `scripts/mpv-patches/0002-mediacodec-primary-decoder-reuse.patch` | Primary decoder cache and demux-only `prefetch-file`; preserve. |
| `scripts/mpv_sources.json`, `prepare_mpv.py`, `build_patched_mpv.py`, `rebuild_mpv_libraries.py`, `package_mpv_sources.py`, `replace_mpv_library.py` | Pinned dependencies, bridge compilation, patch rebuild and reproducible corresponding-source/replacement materials; update paths together. |
| `core/cmd/hongguotv/minireel.go`, `minireel_range.go`, `minireel_media_routes.go` | Real media preparation/cache/job sharing/Range/CENC/URL identity, not a disposable HTTP proxy. Port to `core/media`. |
| `core/cmd/hongguotv/ui/episode-prefetch.js`, `recommendation-prefetch.js`, `mpv-prewarm.js` | Single media preparation lane, precedence, context matching, cancellation and handoff; port scheduling to `core/playback`. |
| `core/internal/resolverwire/wire.go`, `playbackprofile/`, `jsresolver/`, `jsupdate/`; `core/cmd/hongguotv/playback_profile.go`, `playback_repair.go` | Resolver/media contract, native data-only rule interpreter, optional JS repair and signed update lifecycle; `core/rules` and `core/network` ownership (coordinate with business owner). |
| `docs/mpv-vidda-hardware-output.md`, `mpv-session-lifecycle.md`, `mpv-prewarm.md`, `mpv-library-source.md`, `episode-transition-vidda.md` | Device conclusions, superseded experiments, verified output limitations and reproducibility. Consolidate current conclusions; do not delete all history indiscriminately. |

### 1. Playback invariants that must not be simplified away

1. **One primary libmpv client, SurfaceView and video decoder.** `MpvPlaybackPool.java:10` explicitly states the next source is prefetched without decoding. `prepare()` calls `bridge.poolPrefetch()` only when the actual current hardware output is eligible (`:54-67`); `isPrepared()` deliberately returns false (`:43-45`). Do not recreate the superseded two-player warmup scheme. `docs/mpv-prewarm.md` records device gray-image failure with a second concurrent decoder, and the later single-decoder implementation supersedes historical double-instance sections.
2. **Direct output remains a device policy, not a universal GPU rewrite.** `MpvVideoOutput.java:15-23` matches `Hisense` / `LASER_MICRO_3DTOF` / `mt9952` in automatic mode, selecting `mediacodec_embed`. Other modes/devices use `gpu`. `MpvPlayerBridge.java:359-384` retains direct `hwdec=mediacodec`, `hwdec-codecs=all`, `vd-lavc-software-fallback=no`; GPU retains Android GLES settings. This preserves the existing hardware policy exactly while keeping software choice available.
3. **Never change decoded dimensions/crop to hide corruption.** Existing device evidence names valid 1922×1080 display output; `MpvVideoOutput.java:17-19` warns not to rewrite it. Direct output does not implement MPV keepaspect/scaling, so fit the SurfaceView using actual video aspect, without changing buffers (`:30-37`). Compose must host the SurfaceView and fit its view, not route frames through a texture or raster effect.
4. **Direct hardware failure remains an error.** Automatic GPU paths can retry software on narrow signals; direct hardware excludes known-broken decode memory, green probes and stall fallback (`MpvPlayerBridge.java:624-629`, `:729-750`, `:769-807`). Do not accidentally re-enable generic soft fallback on the adapted direct output path.
5. **Retain a healthy client and Surface across source replacement.** `requestPlay()` selects in-place replacement or full stop (`MpvPlayerBridge.java:208-240`). In-place is allowed only for both software/GPU or both automatic/direct paths, healthy current session, matching current hwdec/output and same live Surface; no active stop/background (`MpvSourceTransitionPolicy.java:7-23`). GPU hardware, same-URL reload, mode/output changes, Surface loss, and errors go through a stop fence.
6. **A source boundary is not a single boolean.** Session generation, presentation epoch, player identity and playlist entry ID must all guard callbacks (`MpvPlayerBridge.java:387-407`, `:413-485`). Replacement requires previous END_FILE, distinct START_FILE, FILE_LOADED, PLAYBACK_RESTART (`MpvSourceSwitchState.java:21-85`). Late end/progress/frame/error from a retired source must never update new UI/history.
7. **Stop must finish before resource reuse or destruction.** Async `stop` reply + expected END_FILE + two empty event polls release the fence (`MpvStopFence.java:9-47`). Current bridge timeout is 3 seconds (`MpvPlayerBridge.java:1221-1237`); failure/changed Surface retires the client (`:1244-1260`). Queue only the latest next session, preserving play/pause intent.
8. **Surface recreation invalidates the native consumer.** A live VO captures ANativeWindow; changing `wid` cannot rebind it. `surfaceDestroyed()` snapshots position and recreates player after the replacement Surface exists; during an existing fence it defers destruction until that fence settles (`MpvPlayerBridge.java:1141-1177`). Compose recomposition must not destroy this view on every UI state update. Keep the Surface owner above individual source/overlay composables.
9. **Presentation readiness is honest.** `MpvOutputState.java:14-16` requires loaded, attached, valid Surface, restart, configured accepted VO/hwdec and positive view/video dimensions. The current frame event means presentation-ready, not an optical first-frame callback (`MpvPlayerBridge.java:634-643`). Download completion or FILE_LOADED alone cannot hide the cover or unlock output controls.
10. **Lifecycle retains intent.** Background pauses and cancels preparation, resume restores source/position only when appropriate; shutdown mutes, stops through fence, then destroys (`MpvPlaybackPool.java:105-117`, `MpvPlayerBridge.java:1326-1379`). No hidden continuing audio or second preparation decoder.
11. **Surface visibility has a known trap.** `SurfaceView.setAlpha` for a below-window Surface does not reliably hide the decoder layer. Current code uses `SurfaceControl.Transaction` and reapplies after Surface creation (`MpvPlayerBridge.java:1291-1302`, `:1120-1122`). Retaining this mechanism avoids reviving the old dual-Surface composition issue.
12. **Units are currently mixed at the JS boundary.** JNI/Java progress is milliseconds, HTML-style JS state is seconds (`ui/native-player.js:434-446`); resume/seek into MPV uses seconds (`MpvPlayerBridge.java:544-545`). New typed contract should use Long milliseconds everywhere outside the JNI/libmpv adapter to eliminate that historical error class.

### 2. Device settings, quality and diagnostics

- Preserve SharedPreferences file `hongguo_mpv_playback`, keys `mpv_decode_mode` and `mpv_hwdec_broken_profiles` (`MpvPlayerBridge.java:107-108`, `:162-170`; `MpvDecodeMemory.java:8`). Values `mpv_auto`, `mpv_software` remain readable (`MpvDecodeMode.java:5-16`). Changing mode clears broken profiles and candidate preparation.
- `MpvDecodeMemory.java:8-17`, `:47-52` stores at most eight narrow codec:pixel-format:dimensions failures, semicolon encoded. Avoid importing a generic permanent device blacklist.
- Xiaomi `MiTV4-ANSM0` automatic mode prefers `mediacodec-copy` (`MpvPortraitAspectPolicy.java:9-14`). That model may be outside Android 14+ production devices; keep the pure policy until device/OS inventory confirms it is obsolete, rather than blanket-deleting every named older device adaptation.
- HEVC reported-height repair uses independently established container portrait dimensions, zero rotation and square pixels, only for 720/1080×1088 decoded clamp; limits ten checks and resets per source (`MpvPortraitAspectPolicy.java:5`, `:21-42`; `MpvPlayerBridge.java:75-78`, `:671-699`). It does not claim missing pixels were recovered.
- Audio settings are 48 kHz, AudioTrack then OpenSLES, PCM float disabled, no global timing offset (`MpvPlayerBridge.java:375-378`). Keep the current device-specific evidence; do not generalize an experimental audio delay.
- Detailed MediaCodec sample is explicitly user-triggered and current-session bound (`MpvPlayerBridge.java:147-158`); native raw logs can contain signed URLs and are classified locally instead of passing raw text across JNI (`bridge.cpp:98-114`). Preserve bounded decoder name/numeric layout parsing, no credential-bearing log text in UI/diagnostic exports.

### 3. Native patches, source provenance and ABI

- `scripts/mpv_sources.json:2-4` pins media-kit builder `1ecf5100ec0f75e1d0630f48851b85769c92eed2`, mpv `78d43740f52db817d98bcf24fb30a76ab6fa13ff`, FFmpeg `ea3d24bbe3c58b171e55fe2151fc7ffaca3ab3d2` plus SHA-256s for every source dependency.
- Distribution is media-kit default libmpv Android v1.1.11, not full/GPL flavor (`prepare_mpv.py:15-22`, `:61-65`). Current arm64 is patched; armv7 and x86_64 use pinned original release libraries (`:58-69`). Do not claim every ABI has decoder reuse. Kotlin capabilities must query the loaded library.
- Patch 0001 backports upstream AudioTrack shared JNI reference counting and mutex, exposes `mpv_hongguo_audiotrack_instance_safe` (`0001...patch:8-16`, `:36-66`). Single primary decode is not grounds to drop a tested safety fix.
- Patch 0002 caches at most one healthy primary AVCodecContext owned by a direct Surface VO, never between clients/devices/Surfaces/software/copy decoders (`0002...patch:52-65`, `:77-97`, `:105-165`). It compares codec/bit depth/profile/level/width/height/aspect/field/color/extradata plus serialized AVOptions (`:203-239`); mismatch clears the old decoder before creating the next.
- The same patch adds `prefetch-file URL` through MPV asynchronous demux opener and exact-URL adoption; no tracks, decoder, AO or Surface initialized (`0002...patch:264-310`). Empty URL cancels.
- `bridge.cpp:52` hard-codes JNI class `rocks.aston.hongguotv.MPVLib`. Merely relocating Kotlin package will break all native calls. Preferred initial migration: retain a tiny facade with this package/class and current static native method ABI; move controller/policies to the new package. Any later ABI rename must update C++ exports, native tests and shrinker keep rules atomically. `bridge.cpp:209-217` owns the global Surface ref and destroys MPV before deleting it (`:83-86`).
- Feature detection resolves `mpv_hongguo_mediacodec_reuse_safe` from loaded `libmpv.so` via RTLD_NOLOAD/dlsym (`bridge.cpp:53-63`). Missing marker disables extensions, not core playback.
- Rebuild script currently supports only Linux CI and NDK 25.2.9519653 for patched MPV (`build_patched_mpv.py:14`, `:40-42`, `:60-79`). Bridge staging uses Linux NDK 27.2.12479018, API34, C++17 and 16 KiB alignment (`prepare_mpv.py:13`, `:24-35`, `:70-79`). Local macOS builds cannot reproduce current native generation unchanged; root must choose a concrete prebuilt verification/staging or cross-platform build path before clean-checkout acceptance.
- Current app legacy native extraction is required for the Go executable (`android/app/build.gradle:75-79`), not intrinsically required for Kotlin. Remove only when Go has gone and native load/packaging checks pass.

### 4. Media cache, Range and CENC invariants

**The existing backend does necessary work. Replacing it with a raw CDN URL is not parity.**

- `minireel.go:74-105` distinguishes resolver option (main/backup URLs, key, codec, dimensions, quality, duration) from prepared job (file or Range source, ready/error, context/cancel/waiters, diagnostics). Keep raw URLs/key internal; player consumes only an app-owned prepared source.
- Current Java URL policy accepts only loopback HTTP(S), no user info/query/fragment, path `/minireel-proxy/media/[24 lowercase hex].mp4` (`MediaUrlPolicy.java:10-20`). A Kotlin media service can retain this URL shape to avoid JNI protocol changes. MPV requires a readable HTTP Range source for on-demand decrypt; no business JSON HTTP server is needed after Kotlin migration.
- Full and Range identity is SHA256 first 24 hex over NUL-separated `v3, series, vid, normalizedQuality, fallback, mode, codecMode, contentType` (`minireel.go:854-863`); content type defaults `1004`, IDs remain decimal strings and quality/codec aliases normalize (`:797-829`). No cross-quality/codec/content-type reuse.
- Jobs single-flight by identity, each caller counts as waiter; last waiter cancellation aborts work; new same-key work waits for cancelled partial-file cleanup. Failed jobs/missing files are dropped; current operation cap is 95s (`minireel.go:415-490`). Port as shared Deferred + lease/reference ownership, not a caller-owned Deferred that cancels everybody.
- Full-file mode resolves, bounded download, CENC decrypt, exposes only after complete (`minireel.go:527-572`). Whole-file source max 512 MiB, total cache budget 512 MiB, full TTL 2h, Range TTL 15m (`:53-56`, `:709-766`). Files and index live under app-private cache, separate from account data (`CoreService.java:101-109`). The old job index is process-local, so after process exit files are not playable simply because present. Cleanup checks lease locks, names and symlinks before deleting stale roots (`minireel.go:575-617`, `:642-706`). Kotlin may simplify to single process but must never sweep durable account/history files.
- Foreground Range may reuse a **completed** compatible full file immediately; it never joins an unfinished full download; speculative Range stays independent. Only `range_init` failures can downgrade to full, and speculative requests prohibit that fallback (`minireel_range.go:57-101`, `main.go:445-448`). A failed model API request must not spend a second source budget as full mode.
- Range probe is first 64KiB; moov/index max 16MiB, response chunks 512KiB, max 1,000,000 samples, two transient retries with 300/700ms delay, per request 12s (`minireel_range.go:19-29`). Upstream must return 206, strong ETag, exact valid Content-Range/length <=512MiB, front-loaded moov; weak/missing validators, ignored Range and unsupported layout fall back only under foreground policy (`:140-194`).
- Remote Range requests use `Accept-Encoding: identity`, fixed UA/referrer/origin, Range and If-Range (`minireel_range.go:338-355`). Validate total length and ETag on every partial response (`:441-448`). Resume from actually received offset after truncated responses; never append unchecked bytes from another rendition.
- Media backup switching probes exact ETag/length; source URL refresh must preserve selected quality/codec/key and same validator/length (`minireel_range.go:522-599`). `minireel_media_routes.go:30-49` excludes business errors, cancellation and TLS errors from inappropriate same-source fallback.
- Local media server implements GET/HEAD, 200/206/416, open/suffix single ranges, `Content-Range`, `Content-Length`, strong ETag, and If-Range fallback; HEAD must not download media (`minireel_range.go:601-711`). Reads are bounded 512KiB; arbitrary byte ranges merge patched prefix and AES-CTR sample fragments (`:714-784`). Preserve this contract if retaining HTTP transport.
- CENC AES-CTR key is exactly 16 bytes; per sample IV 8 or 16 bytes, arbitrary fragment offsets advance the big-endian counter and skip partial first block (`minireel.go:2220-2280`, `:2477-2486`; `minireel_range.go:760-784`). MP4 sample tables stsc/stsz/stco/co64/senc and all bounds are validated (`minireel.go:2300-2471`); subsample encryption is explicitly unsupported, not silently decrypted (`:2462-2471`).
- Sample-entry codec is recovered from `sinf/frma` for avc1/hvc1/hev1; protection box is overwritten with same-size `free` to retain all file offsets (`minireel.go:2490-2598`). Preserve this for libmpv to recognize already-cleared samples. Use differential fixtures for prefix and full transformed bytes; reimplementing only AES is insufficient.

### 5. Prefetch, priority and handoff

- One recommendation and one next-episode candidate share **one actual preparation lane**; recommendation preempts next episode, cancellation still owns lane until its promise settles; low-priority work may restart afterward (`recommendation-prefetch.js:3-4`, `:54-95`). Recommended work cap 8s, episode 30s (`:9`, `:72`); cached media lifetime full 110min, Range 2min (`:11`).
- Identity includes owner/account, playback generation, quality, read/prefetch/codec mode, content type; recommendation further includes list generation/channel/index and history starting point (`recommendation-prefetch.js:12-24`). These remain necessary when coroutines replace abort controllers.
- Next episode is strictly adjacent, never skip episodes. Explicit locked episode blocks; an inferred lock from accessible count is not a final playback permission decision (`episode-prefetch.js:194-208`). Preparation request retains quality/fallback/prefetch/content type/codec mode (`:185-192`).
- Current stable-start thresholds: direct hardware ready 1s; other MPV full-file prefetch 12s; MPV Range 1s (`episode-prefetch.js:178-183`). Only active, started, unpaused, unended, valid duration/position/stable state can start (`:46-68`). Cancellation on pause/buffering/hidden/account/mode changes is part of parity.
- Failures retry only within budget on a later eligible tick; no auth/permission/locked/business/429 escalation (`episode-prefetch.js:91-103`, `:149-163`). Natural handoff can claim an in-flight job, transferring cancellation ownership to foreground (`:124-132`); do not force wait or duplicate source API calls.
- Demux prewarm starts after 1s stable only on eligible direct hardware, recommendation before episode (`mpv-prewarm.js:25-49`; `MpvPlayerBridge.java:1304-1319`). Candidate native lease 90s, client retires by 80s; exact source URL adoption in `play()` must not cancel prefetch immediately before loadfile (`MpvPlaybackPool.java:65-67`, `:80-88`). No native first-frame readiness is claimed.

### 6. Rules seam and migration risk

- Dependency-free resolver contract already exists (`resolverwire/wire.go:13-44`): request VID/codec mode/content type; options include ordered main + <=2 distinct HTTPS backup URLs, content key/codec/dimensions/quality/duration. Signed URL bytes are validated without rewriting (`:58-79`). Kotlin should preserve that seam and golden byte vectors.
- Current code supports both native data-only profile rules and an optional JS repair runtime. Native profile is fixed algorithms driven by bounded JSON (`playbackprofile/profile.go:1-3`, `:27-29`, `:67-89`; `playback_profile.go:264-272`). JS service preference is persisted separately (`playback_repair.go:58-74`). Removing goja must not silently remove existing dynamically updatable playback repair behavior; coordinate with rules owner to prove an equivalent Kotlin rule/interpreter path or record an explicit blocker.
- Signed rules use Ed25519 envelopes, product/URL/expiry/hash restrictions, vector validation, atomic activation, per-runtime gate and rollback (`jsupdate/manifest.go:19-23`, `:73-78`; `manager.go:155-173`, `:207-229`, `:329-335`). A typed upstream business failure/cancellation/timeout is not proof rules are corrupt and must not trigger rollback. Keep that distinction.

## Proposed ownership and Kotlin interface contracts

These are proposed design contracts, not existing implementations. Main session should freeze actual packages/types in `design.md` before workers edit callers.

| Owner | Exclusive paths / responsibilities | Allowed dependencies |
| --- | --- | --- |
| Playback worker | `core/playback/**`, native player/policies migrated here, optional ABI facade, `native/mpv/**` JNI/patch/source metadata | `core/model`, Android Surface/lifecycle, `core/media` prepared source API; no feature imports |
| Media worker | `core/media/**` MP4/CENC/Range HTTP/cache/job leases, focused fixtures/tests | `core/model`, `core/network` transport, `core/rules` resolver API; no UI/MPV native calls |
| Rules/network worker | `core/rules/**`, `core/network/**`, resolver/error contracts | `core/model`; no media/cache/player/feature imports |
| Player feature worker | `feature/player/**` overlays, controls, ViewModel, navigation/history intentions | public playback/media/data interfaces; no raw native handles, keys or CDN URLs |
| Main/integration | `app/**`, root Gradle/scripts/CI, shared contract edits, final cleanup/device test | composes implementations; worker requests go through main for shared files |

Use one Gradle app initially if desired; package ownership still enforces direction. Do not add a separate module solely for every directory.

Suggested interface shape:

```kotlin
// IDs stay opaque decimal strings; all durations and positions use Long milliseconds.
data class PlaybackIdentity(val accountGeneration: Long, val sessionGeneration: Long)
data class MediaRequest(
    val seriesId: String, val videoId: String, val contentType: String,
    val quality: String?, val codecMode: CodecMode, val readingMode: ReadingMode,
    val allowQualityFallback: Boolean, val purpose: PreparationPurpose,
)
interface PlaybackResolver {
    suspend fun resolve(request: ResolveRequest): List<ResolvedRendition>
}
interface MediaRepository {
    // Caller cancellation releases only its lease; last consumer cancels actual preparation.
    suspend fun prepare(request: MediaRequest): PreparedMediaLease
}
interface PreparedMediaLease : AutoCloseable {
    val source: PreparedMedia // app-owned readable URI, metadata, actual mode, expiry
}
interface PlaybackController {
    val state: StateFlow<PlaybackSnapshot> // identity + buffering/playing/paused/ended/error
    val events: Flow<PlaybackEvent> // identity-bound terminal/readiness events
    fun attachSurface(surface: Surface, epoch: Long, width: Int, height: Int)
    fun detachSurface(epoch: Long)
    fun play(identity: PlaybackIdentity, source: PreparedMedia, startMs: Long, playWhenReady: Boolean)
    fun pause(); fun resume(); fun seekTo(positionMs: Long); fun setSpeed(speed: Double)
    fun setDecodeMode(mode: DecodeMode)
    fun prepareCandidate(ticket: String, source: PreparedMedia)
    fun cancelCandidate(ticket: String?)
    suspend fun stop() // completes stop fence; latest request wins across transitions
    suspend fun close() // mute -> stop fence -> release VO/client -> release owned refs
}
```

Contract requirements:

- All MPV calls and Surface lifecycle reduction run on one main dispatcher. IO/crypto use IO/Default; actor/gate ownership prevents races. Calling suspend does not imply native calls can run concurrently.
- `PreparedMedia` excludes AES keys and CDN URLs from diagnostics/UI. Store raw key/URL only inside rules/media owners. Source expiry/media lease lifetime outlives actual MPV use; stop old source before closing its lease.
- `PlaybackSnapshot` reports requested decode mode and actual VO/hwdec, presentation readiness, position/duration, current source identity; include error code/stage/http/retry classification rather than only a display string. Feature maps to existing localized messages.
- `prepareCandidate` is capability-gated demux only, never sets play state, never produces ready/frame or writes history. Exact URI must be reused when foreground claims candidate.
- Media/rules failures preserve typed category: invalid input, permission/business failure, throttled/retry-after, network timeout/TLS/cancel, bad Range/validator/layout, storage, CENC, native output timeout/error. ViewModels must not reinterpret them by regex.
- Player UI owns user actions and history save intent; media owns bytes and resolver choices; playback owns native lifecycle; data owns account/history/settings. Account/list generation travels with prefetch inputs and completion, rather than querying mutable current account at callback time.

## Native relocation and removal sequence

1. Freeze contracts and collect baseline screenshots/device playback traces before modifying player. Preserve existing package/signature so upgrade reads old data.
2. Copy/move MIT bridge, parser, license and exact patches/pins to `native/mpv/` as one owned change. Update staging/source packaging/tests/CI references in the same integration change; keep wrapper scripts under `scripts/` only where useful.
3. Retain JNI class facade initially, detach all `WebView`, `JavascriptInterface`, `evaluateJavascript`, JSON event formatting, view-based license dialog and JS bounds dependencies from controller. Compose `AndroidView` hosts the one SurfaceView; use typed bounds/lifecycle and events.
4. Port media and prefetch behavior against old fixtures while old backend is still a temporary comparison oracle. Then switch typed callers to Kotlin. Remove Go executable/CoreService/business localhost server only after all feature/network/data/rules/media capabilities pass equivalence.
5. After Kotlin parity, remove embedded `native-player.js`, `episode-prefetch.js`, `recommendation-prefetch.js`, `mpv-prewarm.js` and JS-specific source-regex tests; retain their behavioral vectors as Kotlin tests. Delete obsolete desktop/webOS cache policy branches only after extracting shared Android requirements.
6. Consolidate current device facts into maintained MPV/device docs; preserve source/patch hashes, upstream attribution, all license texts and corresponding-source/relink/replacement workflow. Keep reference media, probe APKs and raw logs outside repository.

## Verification matrix / tests to port

No tests were run for this research. Existing tests provide acceptance inputs, not a statement that the migration passes.

| Level | Existing evidence and required migration acceptance |
| --- | --- |
| Pure playback policies | `android/app/src/testMpv/java/.../Mpv{VideoOutput,PortraitAspectPolicy,SourceTransitionPolicy,SourceSwitchState,StopFence,SurfaceLifecyclePolicy,DecodeMode,DecodeMemory,FallbackPolicy,GreenFramePolicy,DecodeStallPolicy,OutputState,StartupProgress}Test.java`; preserve semantic tests when classes move. |
| Native ABI/parser | `tests/mpv_mediacodec_layout_parser_test.cpp`, `tests/native/mpv_mediacodec_reuse_test.c`, `tests/test_patched_mpv.py`; compatibility test uses actual AVCodecContext and rejects SPS/dimensions/color/bit-depth/options mismatch. Verify markers and JNI exported names on each packaged ABI. |
| MP4/Range equivalence | `minireel_range_test.go:18-311`: suffix/open/invalid ranges, AES arbitrary offsets, patched/decrypted bytes, front moov requirement, ignored Range/weak/changed ETag, transient failure/partial resume, bounded stream, HEAD. Port positive/negative fixtures to Kotlin. |
| Cache ownership | `episode_prefetch_test.go:100-262`, `minireel_completed_cache_test.go:41-151`, `media_cache_test.go:11-172`: shared work, last consumer cancellation, cleanup-before-same-key retry, partial removal, failed job retry, completed compatible full file only, waiter protection/512MiB eviction, safe stale root cleanup. |
| CDN identity/fallback | `minireel_media_routes_test.go:18-199`: same-rendition backup first, no business retry escalation, same total/ETag before continuation, cancellation no extra requests. |
| Scheduling/handoff | `tests/episode-prefetch*.test.cjs`, `recommendation-prefetch*.test.cjs`, `mpv-prewarm.test.cjs`: recommendation priority, one lane, identity/expiry changes, handoff ownership, explicit vs inferred locks, no second decoder. Replace source regex checks with executable state tests. |
| Product integration | Real initial playback + quality/read mode/decode mode changes; pause/seek/speed; remote next/previous/recommendation; natural EOF; rapid replacements while preparing/fence; old callbacks cannot update new history; long-background/Surface-loss recovery; no hidden audio; diagnostics and offline notices. |
| Real TV adapted output | On C3 Android14 verify `mediacodec_embed/mediacodec`, actual 1922×1080 sample and portrait H264/HEVC, stable picture/colors/crop, one active hardware client, reuse on compatible stream and rebuild on incompatible stream, no software fallback, DEVICE composition if observable. Repeat final APK tests, not only standalone probes. |
| Upgrade and build | Clean checkout build with no pre-existing generated libs, verified pinned native staging/source kit, signed update over baseline without uninstall/data loss, API34+ manifest/Leanback behavior, packaged binary/dependency isolation. |

## External references and related specs

- Primary source references are pinned in `scripts/mpv_sources.json` and `prepare_mpv.py`; repository docs point to upstream MPV `78d43740...` `vo_mediacodec_embed.c`, `vd_lavc.c`, `DOCS/man/vo.rst` and upstream AudioTrack fix `46fe3cded03a0505ad92830a5de7a98f1c5a592d`. This research did not perform a fresh upstream compatibility or latest-version review.
- `docs/mpv-library-source.md` documents LGPLv3/default build provenance and MIT bridge; `playbackprofile/profile.go:1-3` separately identifies GPL-3.0-only profile attribution. Native lib licensing and application/rules source licensing must not be conflated during cleanup.
- Related specs: `.trellis/spec/backend/index.md`, `error-handling.md`, `quality-guidelines.md` are templates and do not yet specify Kotlin/media/native contracts. `.trellis/spec/guides/cross-layer-thinking-guide.md` is relevant to units, cancellation, source identities and typed boundary projections. Main should establish concrete Android-native specs before implement/check context curation.

## Caveats / Not Found

- No build or device operation was authorized for this research worker; no current APK, native artifact, installed device, latest official reference APK, credential flow or live endpoint was verified here.
- Repository docs contain both current and explicitly superseded two-instance experiments. Current production source plus top of `mpv-prewarm.md` is authoritative; old dual-player sections must not become migration requirements.
- C3 direct output is supported by prior recorded Android14 evidence; HDR metadata/dataspace preservation, optical first-frame/interval, MEMC and super-resolution activity were not independently measured in that evidence. Do not claim new verification without final APK testing.
- Existing build guards prohibit local native/APK generation outside GitHub Actions; main must resolve the clean-build route without faking GITHUB_ACTIONS. ABIs, certificate availability and true device access are integration decisions outside this worker.
- The Kotlin runtime choice that preserves optional dynamic JS repair remains a technical design question. Data-only profiles are already present but do not by themselves prove all downloaded JS repair capabilities can be removed.
