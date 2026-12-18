# Playback identity, Surface and prefetch

## 1. Scope / Trigger

Apply to player coordination, media preparation/cache leases, MPV/JNI and device policies. Keep foreground playback responsive without creating another decoder, releasing a source still used by native code, or letting an old source event update the new presentation.

EOF continuation, confirmation order, related autoplay and diagnostic interpretation additionally follow [player completion and diagnostics](player-completion-and-diagnostics.md).

## 2. Signatures

```kotlin
data class PlaybackIdentity(val accountRevision: Long, val sessionRevision: Long)
data class PlaybackSourceIdentity(val playback: PlaybackIdentity, val sourceRevision: Long, val mediaId: String)
MediaRepository.prepare(request: MediaRequest): MediaLease // suspend
MediaRepository.prefetch(request: MediaRequest): MediaLease // suspend; no decoder
PlaybackController.attachSurface(surface: Surface, epoch: Long, width: Int, height: Int)
PlaybackController.detachSurface(epoch: Long)
PlaybackController.play(identity: PlaybackIdentity, source: PreparedMedia,
    startMs: Long = 0, playWhenReady: Boolean = true)
PlaybackController.stop() // suspend; native old-source use has ended before return
PrefetchLane.claim(request: MediaRequest): MediaLease? // suspend
PlayerUiState.canShowDanmaku(active: Boolean): Boolean
```

Sources: [model](../../../core/src/main/kotlin/rocks/aston/hongguotv/core/model/Playback.kt), [controller](../../../core/src/main/kotlin/rocks/aston/hongguotv/core/playback/PlaybackController.kt), [implementation](../../../core/src/main/kotlin/rocks/aston/hongguotv/core/playback/MpvPlaybackController.kt), [lane](../../../feature/src/main/kotlin/rocks/aston/hongguotv/feature/player/PrefetchLane.kt).

## Anonymous provider recovery contract

### 1. Scope / Trigger

Apply when changing `NativePlaybackProviders`, `NativePlaybackResolver`, or mobile V5 signing. The contract covers anonymous playback model requests after an upstream HTTP 200 response has no usable model.

### 2. Signatures

```kotlin
PlaybackSigner.signMobileV5(values: Map<String, List<String>>, body: ByteArray?, stampMs: Long, keys: List<String>? = null)
PlaybackSigner.signMyDouyinV5(values: Map<String, List<String>>, body: ByteArray?, stampMs: Long, keys: List<String>? = null)
NativePlaybackProviders.mobile(request: RuleRequest): List<RuleOption>
```

### 3. Contracts

- Resolve providers in `video_tab → mobile V5 → legacy → registered single → old single` order. Ordinary V5 and MyDouyin V5 share one V5 identity. Tab has its own identity.
- Ordinary and MyDouyin V5 model requests use `b → a` hosts and the fixed `/novel/player/multi_video_model/player/v1/` path. The MyDouyin query has 29 ordered keys, preserves a literal `*` in `resolution`, gzip-compresses the canonical player body, and sends the compressed-body MD5 as `X-SS-STUB`.
- MyDouyin device statistics and process counters are derived at runtime from the current anonymous identity. Fixed upstream fixture values belong in test resources only.
- Exact episode extraction requires the requested video ID and a non-null `video_model`. A valid response for another episode is a provider miss.

### 4. Validation & Error Matrix

| Condition | Required behavior |
| --- | --- |
| HTTP 200, zero response bytes, no Retry-After | Try the bounded ordinary V5 and MyDouyin recovery chain |
| Retry-After or typed throttling | Stop the recovery chain and preserve the typed rate-limit failure |
| Business rejection, malformed response, permission or TLS failure | Stop the current provider group without converting it to empty |
| Missing requested episode or `video_model` | Return a typed model failure and use only the normal provider fallback policy |
| All bounded recovery routes empty | Return the first typed empty failure, without unbounded registration |

### 5. Good / Base / Bad Cases

- Good: one V5 registration serves ordinary V5 and MyDouyin requests, with a second host attempted once for each profile.
- Base: a bodyless tab recovery is attempted once after the defined V5 misses and still validates the exact episode.
- Bad: reuse a fixed Xiaomi device envelope in production, change the MyDouyin path to the caller's arbitrary scene, or turn a Retry-After into an empty response so later providers continue.

### 6. Tests Required

- Signature tests assert all 29 query keys and order, literal `*`, compressed-body MD5, deterministic MyDouyin Medusa bytes for fixed process input, and required headers.
- Provider tests assert ordinary-to-MyDouyin host order, shared V5 identity, separate tab identity, exact episode extraction, bounded registration, and Retry-After termination.
- Resolver tests assert tab-first ordering, provider memory expiry, cancellation propagation, and no automatic next-episode recursion after a source failure.

### 7. Wrong vs Correct

Wrong: treat every non-empty HTTP 200 body as the requested episode or retry indefinitely with fresh registrations.

Correct: validate business status and the requested ID, then stop after the bounded identity-preserving route sequence and return a typed failure.

## 3. Contracts

- One retained `PlayerViewModel` owns one controller; each controller owns one MPV client/decoder, with mutators reduced on main. `AppRoot` keeps one `SharedPlayerStage` at a fixed composition position and one `MpvSurfaceHost`/`SurfaceView`. MPV has no global singleton guard: preserve this ownership in the composition root rather than assuming native code enforces it.
- Account, session, source and Surface identities are separate. `PlayerViewModel.owns` checks the full captured `RequestContext` plus generation; snapshots require current playback identity and events also require the current media ID. Controller observer callbacks additionally capture session, source revision and presentation epoch. Replacement/fallback increments source revision; stale callbacks cannot publish readiness, EOF or failures for a replacement.
- `attachSurface` rejects older epochs; a changed epoch/object loses the prior Surface. `detachSurface` only accepts the current epoch. During a stop fence, record a new Surface without starting a source early. `MpvStopFence` waits for the matching successful stop reply, required old `END_FILE` and two consecutive quiet event drains; intervening events reset the quiet count. Timeout is `3000ms`. Failure/unavailable or changed Surface retires the client, while the latest pending source waits for a usable Surface.
- Hold a media lease until `stop()` returns or a replacement reaches current-source presentation readiness. Lease `close()` is idempotent and releases only its reference; one canceled consumer must not evict another active lease. Before an account switch, invalidate generation, cancel/join opens and prefetch, flush to the captured old owner, stop native use, then close its leases and publish the new owner.
- In-place source replacement requires ready/foreground/same player and Surface/no fence. Allowed combinations are software→software on GPU, or automatic→automatic on direct output with actual `mediacodec`. `MpvSourceSwitchState` fences old/new playlist entry IDs through old `END_FILE`, new `START_FILE`, `FILE_LOADED`, `PLAYBACK_RESTART`; untagged replacement events fall back to the stop fence, never bypass it.
- `MpvVideoOutput.select` permits direct `mediacodec_embed` only for manufacturer `Hisense` (case-insensitive), board `LASER_MICRO_3DTOF`, hardware `mt9952`, automatic decode and no software fallback. Direct mode uses `hwdec=mediacodec`, `hwdec-codecs=all`, `vd-lavc-software-fallback=no`; decoder reuse is enabled only when `MPVLib.decoderReuseSupported()`. Direct mode avoids green/stall/bad-profile software fallback, fits the SurfaceView and does not set `android-surface-size`. Other devices/explicit software retain GPU policy; do not widen the device allowlist from emulator results.
- `prepareCandidate` is demux-only. Require a valid ticket/app-owned media URI, foreground, no fence, ready automatic direct mode, actual `mediacodec` and decoder-reuse support; candidate TTL is `90000ms`. Same-URI adoption does not clear the candidate before use. `PresentationReady` means configured output readiness, not an optical first-frame callback.
- Player prefetch requests use `FULL → ReadingMode.SEQUENTIAL`, `PARTIAL → RANGE`; foreground uses `AUTO`. `PrefetchLane` has a single active preparation lane, recommendation priority over episode, and owner/request matching. An unfinished full candidate is canceled and `claim` returns null **without joining cancellation cleanup**; a completed full lease transfers immediately. A pending Range claim waits at most `1200ms`; on timeout it returns null and retains shared work for the foreground repository to join. Caller cancellation/owner clear still cancels its lane entry.
- A failed speculative candidate is completed with null and does not retry on repeated eligible ticks for the same request. This restriction is specific to Android speculative scheduling; it does not remove verified provider or decoder fallback policies. A new eligible request/context can prepare again.
- `PreparedMedia.uri` is the application-owned media endpoint, not an upstream signed URL. Resolved keys/URLs stay within rules/media. Preserve Range validators/offsets, cache identity, CENC byte layout and cancellation tests before changing transport or removing an old oracle. Native pins, patches, JNI exports and corresponding-source kit must describe the exact distributed libraries.
- The persistent player Surface does not authorize persistent Compose overlays. [DanmakuLayer](../../../feature/src/main/kotlin/rocks/aston/hongguotv/feature/player/Danmaku.kt) renders only when `canShowDanmaku(active)` accepts the current presentation: active, not preparing, enabled, no panel/failure, first-frame ready, `playback.source == presentationSource`, matching playback identity, and phase PLAYING/PAUSED/BUFFERING. Navigating to another page immediately removes the layer even if background playback position still changes. Clip the player viewport with `modifier.clipToBounds()` **before content padding and animated child offsets**; children moving off-screen cannot paint over the rail or another page.
- [SharedPlayerStage](../../../feature/src/main/kotlin/rocks/aston/hongguotv/feature/player/SharedPlayerStage.kt) formats all three interaction counts, measures their maximum with the actual `tvSp(19)`/`SemiBold` style and reserves `tvDp(18)` beyond the measured width (`tvDp(66)` minimum). All three actions use that width; rendered text has `maxLines=1` and `softWrap=false`. Keep the decimal and `万` together. Use `heightIn(min = tvDp(69))` and explicit horizontal8/vertical6 padding so the actual CJK paragraph can determine height. A 22sp requested line can measure 55px at density320; forcing the button to 69dp constrained it to44px and clipped the glyph bottom. Do not infer complete glyphs from semantic text or a horizontal measurement. A fixed-width box or clipping/ellipsis that hides the unit does not satisfy this contract; see also [navigation/chrome](navigation-and-focus.md).

## 4. Validation & Error Matrix

| Condition | Required behavior |
| --- | --- |
| Old owner/generation/source callback | Discard; no new-owner UI/storage write |
| Old Surface destroy/attach epoch | Ignore stale destroy/older attach; preserve current binding |
| Stop reply failure/timeout or unsafe Surface | Retire client; pending source remains fenced |
| Unfinished full prefetch selected | Cancel without await/join, prepare foreground immediately |
| Range not ready at 1200ms | Return null; shared work stays available, no speculative retry loop |
| Same speculative candidate previously failed | Repeated offer stays quiet; do not add a retry budget |
| Direct-device decoder/output not ready | No false `PresentationReady`; no automatic software escape from protected direct policy |
| Malformed Range/layout/decryption/cache data | Typed producer failure; no partial bytes treated as playable success |
| Inactive page, stale/unaccepted presentation or stopped/covered playback | No danmaku layer; background position updates cannot draw over another page |
| Animated danmaku exits the player viewport | Clip before content padding/offset; no pixels escape the viewport |
| Longest decimal count exceeds minimum width | Grow every action to the measured maximum plus allowance; preserve the unit on the same line |
| Actual CJK paragraph exceeds the requested line height or font scale increases | Allow natural button height; no vertical overflow or missing glyph pixels |

## 5. Good / Base / Bad Cases

- Good: switch while full-prefetch cancellation cleanup takes 500ms; foreground proceeds immediately and the old lease closes only after native source ownership ends.
- Base: ready Range/full lease is adopted once; another active consumer survives the first consumer's cancellation.
- Bad: allocate a second MPV player to warm a candidate, accept an old `END_FILE` as the new episode ending, or silently replace the C3 direct path with software because an emulator driver fails.
- UI case: leave a playing page with 125%-size moving danmaku; other pages/rail stay clear. Counts such as `7.0万` and `231.0万` keep the entire unit visible at the actual TV density.

## 6. Tests Required

- [PrefetchLaneTest](../../../feature/src/test/kotlin/rocks/aston/hongguotv/feature/player/PrefetchLaneTest.kt): no same-candidate retry; full handoff at virtual 0ms despite 500ms cleanup; completed-full transfer; Range incomplete at 1199ms/returns null at 1200ms without cancellation; ready Range transfers at 800ms.
- [PlayerViewModelTest](../../../feature/src/test/kotlin/rocks/aston/hongguotv/feature/player/PlayerViewModelTest.kt): explicit PARTIAL/FULL reading modes, old lease retained until replacement readiness, stale noncancellable directory rejected on account switch.
- [MpvStopFenceTest](../../../core/src/test/java/rocks/aston/hongguotv/core/playback/MpvStopFenceTest.java), [MpvSurfaceLifecyclePolicyTest](../../../core/src/test/java/rocks/aston/hongguotv/core/playback/MpvSurfaceLifecyclePolicyTest.java), [MpvSourceSwitchStateTest](../../../core/src/test/java/rocks/aston/hongguotv/core/playback/MpvSourceSwitchStateTest.java): reply/EOF/quiet-drain ordering, timeout/late replies, pending Surface, tagged replacement boundaries.
- [MpvSourceTransitionPolicyTest](../../../core/src/test/java/rocks/aston/hongguotv/core/playback/MpvSourceTransitionPolicyTest.java), [MpvVideoOutputTest](../../../core/src/test/java/rocks/aston/hongguotv/core/playback/MpvVideoOutputTest.java), [MpvOutputStateTest](../../../core/src/test/java/rocks/aston/hongguotv/core/playback/MpvOutputStateTest.java): actual direct decoder/VO, exact device allowlist and lifecycle/reuse guards.
- [Media tests](../../../core/src/test/kotlin/rocks/aston/hongguotv/core/media): exact Range/CENC bytes, validators, cache restart, concurrent consumers and stale/canceled ownership. Native patch tests live in [native/mpv/tests](../../../native/mpv/tests).
- [PlayerDanmakuVisibilityTest](../../../feature/src/test/kotlin/rocks/aston/hongguotv/feature/player/PlayerDanmakuVisibilityTest.kt): inactive/preparing/stale source, mismatched identity, missing readiness, panels/failures and stopped phases all suppress drawing; paused/buffering current presentations remain valid.
- [PlayerDanmakuTest](../../../feature/src/androidTest/kotlin/rocks/aston/hongguotv/feature/player/PlayerDanmakuTest.kt): the real Compose layer disappears on page leave and stale presentation, returns only for the accepted source, and a moving 125%-size message draws visible pixels inside but none outside an offset player viewport. [PlayerActionLayoutTest](../../../feature/src/androidTest/kotlin/rocks/aston/hongguotv/feature/player/PlayerActionLayoutTest.kt) compares actual TextLayoutResult overflow and glyph ink with a generously spaced same-font reference at default and1.2 font scale, including selected/focus. Old fixed-height negative control must fail. Count layout additionally requires same-density screenshot/device verification; source inspection or semantics alone is insufficient.
- Record actual video/text/progress and final APK/source-kit verification separately from unit results. Physical C3 direct/MEMC/reuse and Linux full MPV rebuild remain separate evidence; do not infer them from a generic TV emulator or a relinked binary.

## 7. Wrong vs Correct

Wrong: await an unfinished sequential prefetch or `cancelAndJoin()` before beginning the foreground media request.

Correct: `claim` cancels that unfinished full entry and immediately returns null; the caller uses `prefetch.claim(request) ?: media.prepare(request)`.

Wrong: close the old lease when a new media URL is resolved, or handle EOF using playback identity alone.

Correct: keep the lease through native stop/current replacement readiness, and require the current playback, source/media and Surface/presentation identities at the producing and consuming boundaries.

Wrong: draw danmaku whenever it is enabled, put clipping after content padding/animated offsets, or rely on a fixed action width for `万` counts.

Correct: gate on the active accepted presentation, clip its outer Compose viewport first, and measure the actual formatted count strings with the rendering font before sizing all actions.
