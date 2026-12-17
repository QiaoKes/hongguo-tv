# Device research

- ADB authorization was accepted on the connected iQOO 15.
- `adb devices -l` reports `10.0.0.219:5555 device product:mars model:M2102K1AC`.
- The device currently has no foreground Red Fruit process and package-name filtering did not identify an obvious Red Fruit package. Foreground activity was the system launcher.
- No phone playback request was captured in this window. A live comparison requires the Red Fruit app to be opened and actively playing.
- The TV player regression command `./gradlew :feature:testDebugUnitTest --tests '*PlayerViewModelTest' --no-daemon` completed successfully.

## Correct USB device evidence

- USB serial: `10CGAT0LCN000ZJ`
- Model: `V2505A`
- Official Red Fruit package: `com.phoenix.read`
- Playback activity: `com.dragon.read.component.shortvideo.impl.ShortSeriesActivity`
- Version: `7.4.5.32`
- App UID: `10404`
- `logcat` showed repeated `noteVideoSurfaceChanged` events for `com.phoenix.read`, confirming the official app was rendering video.
- `dumpsys netstats` showed foreground traffic for UID 10404. Device toybox has no tcpdump, and HTTPS payloads are not exposed by ADB logcat, so exact request URLs and response bodies were not recovered.

## Upstream protocol comparison and port

- The upstream `N3urda/hongguoTV` recent playback recovery uses ordered model hosts `b -> hl -> lf`, preserving one anonymous identity and confirming all configured empty routes before final failure.
- Current provider previously used `b -> a` followed by a signed tab request and refreshed identities on empty responses. The implementation now uses the upstream route order and keeps the shared identity stable.
- Tests cover bounded route attempts, signed final recovery request, and no identity refresh on persistent empty responses.
- This is a targeted protocol-recovery port. The upstream repository's full `ContentRepository` and decoder fallback architecture was not copied because this project uses different provider and MPV boundaries.

## Final projector validation

- The connected physical projector was discovered through mDNS ADB at `10.0.0.121:5555`, model `VIDAA_TV`, board `MT9655`, manufacturer Hisense, Android API 34.
- A debug build was initially installed under `rocks.aston.hongguotv.mpv.debug`. It was a separate package and did not replace the installed application. The debug package was later absent from the projector package list.
- The release artifact was built with the existing production keystore at `/Users/saki/.android/hongguo-tv-release-signing/hongguo-tv-mpv-release.jks`. Its certificate SHA-256 is `95c2b35005c057267669380348819c862613c818ca7c75ff8e4ab630748a0281`, matching the installed production package and `licenses/release-signing-cert.sha256`.
- `adb install -r app/build/outputs/apk/release/app-release.apk` completed successfully with package `rocks.aston.hongguotv.mpv`, version `0.2.242` / code `192`. No uninstall or data wipe was performed.
- Physical playback reached episode 61 of the 127-episode drama. After the upstream risk-control state returned an empty model, the release app displayed `暂时无法播放这一集`, code `VIDEO_MODEL_EMPTY`, with `重试` and `播放诊断`. The player remained on the current source and did not advance to later episodes.
- Release APK SHA-256: `3ed336214deb44f423ef752fe517ef951d93aad230051773e823e6fc3db924a4`.
- This validates signed overwrite installation and the failure-stop behavior on this projector. It does not prove that upstream risk control has cleared or that every episode currently has a playable URL.
