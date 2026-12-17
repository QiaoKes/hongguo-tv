# Player completion and current-source diagnostics

## 1. Scope / Trigger

Apply to EOF continuation, reservation/follow confirmations, the related-show sheet and playback diagnostic guidance. These cross UI, account, catalog/library and media/controller boundaries; an old completion or diagnostic sample must never control a replacement source. Native/lease fencing remains in [playback and media](playback-and-media.md).

## 2. Signatures

```kotlin
PlayerViewModel.confirmEndPrompt(source: PlaybackSourceIdentity, kind: PlayerEndPromptKind)
PlayerViewModel.dismissEndPrompt(source: PlaybackSourceIdentity, kind: PlayerEndPromptKind)
PlayerViewModel.endRecommendationsReady(source: PlaybackSourceIdentity)
PlayerViewModel.endRecommendationFocusChanged(source: PlaybackSourceIdentity, firstCardFocused: Boolean)
PlayerViewModel.cancelEndRecommendationCountdown(source: PlaybackSourceIdentity? = state.value.playback.source)
PlayerViewModel.chooseEndRecommendation(drama: Drama)
endFollowEligible(drama: Drama): Boolean
endRecommendationItems(rows: List<Drama>, seriesId: String): List<Drama>
data class PlayerNextSeasonHintModel(val next: SeriesSeason, val season: Int, val total: Int?)
playerNextSeasonHint(s: PlayerUiState, active: Boolean, windowFocused: Boolean): PlayerNextSeasonHintModel?
MediaRepository.diagnostics(mediaId: String): MediaDiagnostics?
playerDiagnosticGuidance(s: PlayerUiState): PlayerDiagnosticGuidance
```

Qualified lines describe existing methods. Sources: [player VM](../../../feature/src/main/kotlin/rocks/aston/hongguotv/feature/player/PlayerViewModel.kt), [end eligibility](../../../feature/src/main/kotlin/rocks/aston/hongguotv/feature/player/PlayerEndRecommendations.kt), [sheet readiness](../../../feature/src/main/kotlin/rocks/aston/hongguotv/feature/player/PlayerPanels.kt), [media contract](../../../core/src/main/kotlin/rocks/aston/hongguotv/core/model/Playback.kt), [diagnostic guidance](../../../feature/src/main/kotlin/rocks/aston/hongguotv/feature/player/PlayerDiagnosticGuidance.kt).

## 3. Contracts

- EOF captures full source, account context and player generation. Handle the next playable episode first; an incomplete episode directory cannot masquerade as series completion. Resolve season continuation in one lane; a canceled noncooperative request retains that lane until its finally block settles. Hidden/background EOF waits for return. Recheck ownership after each suspend before opening media or offering UI.
- The final-three-second [next-season hint](../../../feature/src/main/kotlin/rocks/aston/hongguotv/feature/player/PlayerNextSeasonHint.kt) is a pure presentation of cached `s.seasons`, independent of reservation/EOF's `s.nextSeasonHint`. Require `active`, window focus, fullscreen, PLAYING, first-frame readiness, matching accepted source/playback/account identities and positive presentation dimensions; preparation, failure, any panel/end prompt/phone editor suppress it. The current episode must equal the maximum known episode index/count/video-ID count, and remaining playback time must be strictly positive and at most `3000ms`. Require a unique cached current season/index and unique strictly adjacent `seasonIndex + 1` with a different nonblank ID, playable/non-upcoming status, nonblank video ID and positive episode count. Show a total only when cached season indices uniquely cover `1..seasons.size`; a partial catalog must not invent one. The hint starts no metadata request, timer, focus request or playback action. Preserve the VM's existing `maybePrefetch` media path and real EOF `series.continuation` independently.
- A confirmed playable, non-upcoming successor starts from the beginning. `upcoming` wins over a contradictory playable flag. Unconfirmed primary-selector evidence suspends automatic continuation; fallback/error evidence can expose related items for manual choice only, without prompts or autoplay. Recommendation-feed advance remains its existing separate policy.
- End related rows come from the current `SeriesDetail.related`, captured when opening that source; do not call the general recommendation endpoint as a substitute. Exclude the current series, blank ID/title, upcoming and explicitly unavailable rows, deduplicate IDs and keep at most 20. The dedicated-player related sheet does not appear in the recommendation feed.
- Process eligible prompts in order: reservation, follow, related. Reservation requires the same logged-in context, an upcoming successor, a nonblank reservation ID and no existing reservation. Follow requires a dedicated player, the same authenticated context, a positively known ongoing status, no existing follow/update flag and no same-context local follow. Unknown/finished status is ineligible. Recommendation feeds may show eligible reservation only. Present prompts only while foreground/visible, the playback window is focused and other panels are closed; feed focus is not a prompt prerequisite.
- Confirm invokes `LibraryRepository.setReservation`/`setFollow` and advances only after an upstream-confirmed true result. Busy blocks duplicate confirms; failure retains retry/cancel. Every prompt opens with Later/cancel focused. Dismissal advances the sequence and invalidates its attempt; late success cannot close the next prompt or mutate a replaced account/source. Background/page leave/account/source replacement clears obsolete UI.
- Related presentation additionally waits for the actual feed focus and an uncovered playback window. Readiness requires the first cover's success/error or 2500ms fallback, the parallel 220ms entrance delay, then two frames, and first-card focus. Pass the accepted source to ready/focus/cancel callbacks. Only the VM's monotonic 30s deadline starts autoplay, once per offer. Key/pointer input, first-card focus loss or window loss permanently cancels that offer's countdown; returning focus cannot rearm it. Manual choice remains restricted to an offered identity/content type. A stale ready/cancel cannot start or cancel another source's offer.
- `MediaRepository.diagnostics(mediaId)` is a bounded read for that exact active endpoint; unknown/released IDs return null. [NativeMediaRepository](../../../core/src/main/kotlin/rocks/aston/hongguotv/core/media/NativeMediaRepository.kt) obtains loopback status by that ID, and [MpvPlaybackController](../../../core/src/main/kotlin/rocks/aston/hongguotv/core/playback/MpvPlaybackController.kt) calls `mediaDiagnostics(target.media.id)`. Never expose a global last-HTTP failure. The loopback status ledger holds at most 24 sources for 30min; diagnostic reads issue no new network/media preparation and reveal no endpoint tokens, signed URLs or keys.
- Guidance is a pure interpretation of typed current request facts, with at most two suggestions. Keep absent HTTP/body/telemetry unknown rather than inventing zero. Typed network causes precede HTTP/storage/decrypt advice. `upstreamEmpty` requires `VIDEO_MODEL_EMPTY`/`VIDEO_TAB_EMPTY`, an actual source-request stage other than `source_select`, HTTP 200 and `responseBytes == 0L`; missing byte size is unconfirmed. Retained failures during preparation/recovered playback cannot reclassify the new source. Local HTTP failure applies only to the matching current MPV failure; direct/hardware-only C3 output never offers software fallback. Raw error text is not classification input.
- A failure while opening an automatically selected next episode is terminal for that automatic transition. Store the typed failure on the current player state, pause the controller and keep controls available. Do not recursively select later episodes from the failure branch. Healthy EOF continuation remains the only automatic path to the next episode.

## 4. Validation & Error Matrix

| Condition | Required behavior |
| --- | --- |
| Late EOF/continuation for another source/account | No playback, prompt, sheet or storage mutation |
| EOF occurs while hidden or a continuation is canceling | Defer; never run a parallel continuation lane |
| Upcoming successor is marked playable | Preserve upcoming/reservation semantics; do not auto-open it |
| Remaining time is >3000ms, zero, or the current episode is not the final known episode | No next-season hint |
| Missing/ambiguous cached adjacent season or stale/covered presentation | Suppress the hint; do not fetch metadata or use `s.nextSeasonHint` as a substitute |
| Guest, missing reservation ID, existing reservation/follow, unknown/finished status | Skip the ineligible prompt while preserving sequence order |
| Prompt write fails or is dismissed while busy | Retry/cancel remains reachable; old result cannot advance a newer prompt |
| Old sheet reports ready/cancel | Ignore it; only its captured source may control its offer |
| User cancels the countdown then returns focus | Keep manual choices, never restart autoplay |
| Unknown media ID or another source's recent HTTP 500 | Return null/its own status; do not taint the active source |
| HTTP 200 with unknown response size | Do not claim a verified zero-byte upstream response |
| Automatic next-episode open fails | Pause, expose the current failure and stop automatic progression at that episode |

## 5. Good / Base / Bad Cases

- Good: an eligible upcoming season prompts reservation, then an ongoing current series prompts follow, then its detail-related sheet starts a 30s countdown only after cover/entrance/focus readiness.
- Base: the user moves off the first card; countdown stays canceled and another offered show remains manually selectable.
- Bad: fetch a generic recommendation list at EOF, let a stale ready callback start a new source's timer, or classify the active media from another endpoint's last failure.

## 6. Tests Required

- [PlayerEndRecommendationTest](../../../feature/src/test/kotlin/rocks/aston/hongguotv/feature/player/PlayerEndRecommendationTest.kt): episode/season precedence, fallback manual-only behavior, detail-related filtering, reservation→follow→related order/eligibility, upstream-confirmed retry/cancel, hidden EOF and noncooperative lane fencing, current source/account ownership, cover/focus readiness, once-only 30s deadline, permanent cancel and stale callbacks.
- [PlayerNextSeasonHintTest](../../../feature/src/test/kotlin/rocks/aston/hongguotv/feature/player/PlayerNextSeasonHintTest.kt): five cases require exact final-three-second/last-episode boundaries, active/fullscreen/window/panel/phase gating, stale and ambiguous successor rejection, independence from EOF prompt metadata and truthful partial-catalog totals. [PlayerViewModelTest](../../../feature/src/test/kotlin/rocks/aston/hongguotv/feature/player/PlayerViewModelTest.kt), `finalSecondsUseCachedSeasonsWithoutASeparateHintRequestAndKeepEofContinuation`: at remaining 10/3/1 seconds, initial cached catalog reads stay 1, `relationshipReads == 0` and continuation reads stay 0; actual EOF then calls continuation once and opens the successor. These are source/test contracts, not a final UI acceptance claim.
- [PlayerEndPromptTest](../../../feature/src/androidTest/kotlin/rocks/aston/hongguotv/feature/player/PlayerEndPromptTest.kt): Later initial focus for each new prompt, no accidental confirm, busy duplicate protection and explicit failure retry. Check the actual bottom-sheet layout, image fallback and input/window cancellation on the target TV viewport.
- [PlayerDiagnosticGuidanceTest](../../../feature/src/test/kotlin/rocks/aston/hongguotv/feature/player/PlayerDiagnosticGuidanceTest.kt): typed cause precedence, exact zero-body proof, retained/stale/recovered failures, local-source isolation, protected direct output and truthful buffering facts.
- [LocalMediaDiagnosticTest](../../../core/src/test/kotlin/rocks/aston/hongguotv/core/media/LocalMediaDiagnosticTest.kt) and [NativeMediaRepositoryTest](../../../core/src/test/kotlin/rocks/aston/hongguotv/core/media/NativeMediaRepositoryTest.kt): actual loopback statuses, source isolation, 24-entry/30min bounds, unknown-ID null and cancellation propagation. Test references define required coverage; only the integration validation ledger can report actual passed runs.

## 7. Wrong vs Correct

Wrong: launch a UI timer from composition and call an unscoped `ready()`/`lastHttpStatus()`; a late callback or prior endpoint can affect the current source.

Correct: report `endRecommendationsReady(source)` after the accepted sheet is ready, let the VM own one monotonic deadline, and read `mediaDiagnostics(target.media.id)` for the snapshot's exact source.

Wrong: fetch `series.nextSeason` near the end, reuse `s.nextSeasonHint` for the passive hint, or start playback/focus/timers from its composition.

Correct: derive `playerNextSeasonHint(s, active, windowFocused)` from the accepted current snapshot and cached seasons; keep media prefetch and the actual EOF continuation in their existing VM lanes.
