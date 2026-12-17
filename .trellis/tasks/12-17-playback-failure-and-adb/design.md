# Technical Design

## Boundaries
- `feature/player/PlayerViewModel` owns automatic episode transition and failure state.
- Automatic continuation on source/model failure will be removed. The existing failure state remains visible.
- EOF completion logic remains unchanged so successful episodes continue normally.
- ADB investigation is diagnostic only and will not alter phone app data.

## Data flow
1. Episode load fails inside `playEpisode`.
2. The failure is converted to `AppFailure` and stored in player state.
3. Automatic episode mode must end at this state without invoking another `playEpisode`.
4. Completion after a healthy playback reaches the existing EOF continuation path.

## Compatibility and rollback
- Existing manual episode selection remains available.
- Existing prefetch remains allowed, but failed playback must not trigger another playback request.
- Rollback is a single feature commit reverting the failure branch and tests.

## Device evidence
- `adb devices` currently reports `10.0.0.219:5555 unauthorized`.
- After authorization, collect package/logcat/network diagnostics that are available without modifying user data. Missing packet-level evidence will be recorded explicitly.
