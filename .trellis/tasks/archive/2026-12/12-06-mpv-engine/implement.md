# MPV Kotlin controller and JNI: implementation and review

Parent requirements and normative design: ../12-06-android-tv-native/{prd,design,implement,migration-matrix}.md.

## Ordered checklist

- [ ] Read final parent plan, curated research and baseline sources; confirm shared-contract checkpoint.
- [ ] Synchronized JNI/parser/patch/pins/license relocation and root consumer/cache/source-kit handoff.
- [ ] Preserved MPVLib ABI, one Surface/native owner, stop fences/stale revisions and Kotlin policies.
- [ ] C3 vs generic output, primary decoder reuse/demux prefetch, diagnostics and source lease lifetime.
- [ ] Run meaningful owned behavior tests and affected Gradle compilation/lint; report actual commands/results/skips.
- [ ] Provide root native replacement paths, resource/locale mapping, matrix rows and remaining verification risks.
- [ ] Fix assigned check-agent findings and repeat affected validation.

Root performs integration bugs, old-code removal, clean-checkout APK build/identity/native checks and final UI/device/upgrade acceptance. Archive only after this lane's required evidence passes and root accepts it.
