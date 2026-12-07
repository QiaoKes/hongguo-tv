# Repositories and compatible storage: implementation and review

Parent requirements and normative design: ../12-06-android-tv-native/{prd,design,implement,migration-matrix}.md.

## Ordered checklist

- [ ] Read final parent plan, curated research and baseline sources; confirm shared-contract checkpoint.
- [ ] All inventoried JSON, native preferences and direct Chromium-origin migration with interruption/rerun proof.
- [ ] Complete repositories, full snapshots, owner-bound sync/outbox/tombstones/guest watermark and offline favorites.
- [ ] QR/phone/MFA/account switch, stable bookmark URL/token and separate expiring phone-input leases.
- [ ] Run meaningful owned behavior tests and affected Gradle compilation/lint; report actual commands/results/skips.
- [ ] Provide root native replacement paths, resource/locale mapping, matrix rows and remaining verification risks.
- [ ] Fix assigned check-agent findings and repeat affected validation.

Root performs integration bugs, old-code removal, clean-checkout APK build/identity/native checks and final UI/device/upgrade acceptance. Archive only after this lane's required evidence passes and root accepts it.
