# Research: projector empty-model diagnosis

- Query: Why does the production APK on VIDAA/MT9655 still show HTTP 200 with zero bytes after the MyDouyin fallback migration?
- Scope: mixed internal and upstream comparison
- Date: 2026-12-18

## Findings

- The projector is online at `10.0.0.121:5555`, model `VIDAA_TV`, board `MT9655`, and its Wi-Fi network is validated. The installed package is `rocks.aston.hongguotv.mpv` version `0.2.242`, versionCode `192`.
- The in-app diagnostic panel reports `HTTP 200 · 响应 0 字节` during `播放准备`, which proves the failure is classified as an upstream model/tab response. It does not prove MPV decoder failure.
- The current Kotlin provider retries ordinary V5 on hosts b and a, then MyDouyin on b and a, then one bodyless tab recovery. Relevant code is `core/src/main/kotlin/rocks/aston/hongguotv/core/rules/NativePlaybackProviders.kt:176-206`.
- The upstream JavaScript resolver also uses ordinary V5 b/a, MyDouyin b/a, and only then a tab recovery, but it additionally tries MyDouyin with the `officialIdentity` after the V5 identity misses. See `/tmp/hongguo-tv-aston314-20261218-21056/core/internal/jsresolver/resolver.js:1806-1810`.
- The current Kotlin code has separate `tabIdentity` and `v5Identity` and does not retain or pass the tab identity into the MyDouyin recovery path. It only uses `mobileIdentity` for both MyDouyin and tab recovery. This is a concrete parity gap when upstream requires a second identity after the first profile is empty.
- `ProviderIdentity.refreshAfterEmpty` exists at `NativePlaybackProviders.kt:73-83`, but the current `mobile()` path never invokes it. This means repeated empty models never test a cooldown-bounded fresh identity even though the code has a refresh primitive.
- The production tests assert ordinary and MyDouyin reuse the same V5 identity and separate tab/V5 registration, but do not cover an official-identity MyDouyin retry after the V5 identity returns empty. See `core/src/test/kotlin/rocks/aston/hongguotv/core/rules/ProviderModelTest.kt:116-151`.
- The current provider uses a fixed `deviceLevel=1` for ordinary and MyDouyin request bodies. The upstream MyDouyin build also uses device level 1, so this is not the primary mismatch.
- The current MyDouyin endpoint was corrected to the fixed `/novel/player/multi_video_model/player/v1/` path, matching upstream. This is not the remaining mismatch.

## Likely root cause

The strongest code-level candidate is identity routing. The upstream recovery chain can use the official tab identity for a second MyDouyin profile after the V5 identity returns empty. The Android port currently has no equivalent second-profile request, so an upstream risk decision tied to the first anonymous registration remains unresolved and the final result stays empty.

## Caveats / Not Found

- No raw HTTPS request body or signed header values were captured from the official phone during this session.
- The upstream service may intentionally return empty bodies for the projector regardless of identity. A second identity retry can prove route parity but cannot guarantee bypass of external risk control.
- Logs contain no safe per-stage trace because the current release diagnostic only exposes the final classified failure.
