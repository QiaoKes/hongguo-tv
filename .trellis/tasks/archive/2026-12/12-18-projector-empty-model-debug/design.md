# Technical design

## Boundaries

- `core/rules/NativePlaybackProviders.kt` owns request stages, identity reuse, response classification and bounded fallback.
- `core/rules/NativePlaybackResolver.kt` owns provider order, group deadlines and provider memory.
- `core/network/*Signatures.kt` owns query tuning and V5 envelopes.
- `core/media` and `feature/player/PlayerViewModel.kt` are inspected for preparation and failure fencing. They change only if evidence shows a distinct local defect.
- `SwitchTiming` remains redacted and bounded. Device IDs, cookies, URLs and signature values stay out of logs.

## Investigation flow

1. Capture current projector package, process, network validation and diagnostic state.
2. Add safe stage markers for registration, tab, ordinary V5, MyDouyin V5, legacy and media preparation if the current evidence cannot distinguish them.
3. Reproduce one selected episode with no repeated rapid retries.
4. Compare the Android request construction with the upstream MyDouyin implementation and the phone behavior without copying account or device secrets.
5. Fix only the smallest verified mismatch. Preserve player stop-on-failure.
6. Validate locally, in API 34 emulator tests, then on the projector with the production certificate.

## Error contract

`HTTP 200 + responseBytes == 0` is an upstream empty-model signal only when the response stage is a model/tab stage. Retry-After, business rejection, TLS and transport failures retain their typed failure and do not fan out through later profiles. A missing requested episode is a model failure, not a successful response.

## Rollback

If the new change worsens playback, revert only the new debug/fix commit. Keep the already shipped `4716e56` player failure-stop behavior and the production signing certificate.
