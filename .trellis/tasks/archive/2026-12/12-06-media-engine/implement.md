# Media cache Range and CENC: implementation and review

Parent requirements and normative design: ../12-06-android-tv-native/{prd,design,implement,migration-matrix}.md.

## Ordered checklist

- [ ] Read final parent plan, curated research and baseline sources; confirm shared-contract checkpoint.
- [ ] Full MP4/CENC tables, same-size metadata patching and arbitrary-offset AES-CTR.
- [ ] Bounded full/Range cache and local GET/HEAD/Range/If-Range/416 with exact validator/source identity.
- [ ] Single-flight leases, cancellation/handoff, cleanup-before-retry and bounded fallback.
- [ ] Run meaningful owned behavior tests and affected Gradle compilation/lint; report actual commands/results/skips.
- [ ] Provide root native replacement paths, resource/locale mapping, matrix rows and remaining verification risks.
- [ ] Fix assigned check-agent findings and repeat affected validation.

Root performs integration bugs, old-code removal, clean-checkout APK build/identity/native checks and final UI/device/upgrade acceptance. Archive only after this lane's required evidence passes and root accepts it.
