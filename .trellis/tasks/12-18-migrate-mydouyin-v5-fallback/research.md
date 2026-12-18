# Research and validation notes

## Upstream comparison

Reviewed `aston314/hongguo-tv` main at `cb9ed0e` and the MyDouyin profile implementation from the related Apache-2.0 source. The Android port uses the upstream 29-key query order, literal `*` query encoding, gzip player body, body MD5 stub, MyDouyin device-envelope derivation, process counter, and `/novel/player/multi_video_model/player/v1/` endpoint. The production signed JSON profile remains unchanged because the upstream fixture contains illustrative fixed device statistics. A test-only fixture verifies parser and signing compatibility.

## Implemented behavior

- Provider sequence starts with tab, then ordinary mobile V5, then bounded recovery and retained legacy and single paths.
- Ordinary V5 and MyDouyin V5 reuse the V5 identity. Tab identity is separate. Empty responses do not trigger unbounded registration.
- Ordinary V5 hosts and MyDouyin hosts use the upstream `b` then `a` order.
- Retry-After and typed throttling failures stop the recovery chain and remain visible to the caller.
- Each response must contain the requested video ID and a usable video model. Player failure-stop behavior from `4716e56` remains unchanged.

## Validation evidence

- Focused core tests for signatures, provider model, provider sequence, and profile compatibility passed.
- `:core:testDebugUnitTest :feature:testDebugUnitTest` passed.
- `:app:lintDebug :core:lintDebug :feature:lintDebug` passed.
- Connected tests passed on `Hongguo_TV_API34` with 81 feature tests and 13 app tests, including one pre-existing skipped smoke test.
- Release build passed. APK SHA-256 is `f4de1ef839c538ca93e26fa776f80e6a44f43ab6a33b639d007201ffe30f67ad`.
- Release APK certificate SHA-256 is `95c2b35005c057267669380348819c862613c818ca7c75ff8e4ab630748a0281`, matching the existing production certificate. Package `rocks.aston.hongguotv.mpv`, version `0.2.242`, versionCode `192` installed successfully with `adb install -r` on `VIDAA_TV`.
- The projector launched the installed package successfully. A live upstream playback recovery result was not claimed because the acceptance session did not run a selected episode through the risk-controlled upstream service.

## Known limitation

The connected physical phone available during this session was Android 13 and below the app minimum API 34. The API 34 emulator supplied the connected test evidence. The projector was reachable for installation and launch, but upstream risk control remains an external condition.
