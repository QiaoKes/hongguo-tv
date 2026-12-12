# Repositories and compatible storage

Parent requirements and normative design: ../12-06-android-tv-native/{prd,design,implement,migration-matrix}.md.

## Goal and scope

Deliver this lane's complete current Android TV capability without production stubs, sample content or silent feature removal. Parent PRD requirement IDs and matrix rows apply.

## Exclusive ownership

core data package and corresponding fixtures/tests. Source roots are conventional under core/src/main/kotlin/rocks/aston/hongguotv/core and feature/src/main/kotlin/rocks/aston/hongguotv/feature. Matching tests/resources follow their owner.

You are not alone. Preserve other edits. Root alone changes shared models/signatures, app/navigation, Gradle/catalog/scripts/CI and pruning. Request cross-boundary edits; do not revert unfamiliar work or independently delete the old comparison oracle.

## Acceptance

- No lost or truncated guest/multi-account records/settings; all repositories are real and migration/owner/sync fixtures pass.
- Native source, tests, exact commands/results and parent matrix evidence are reviewed by root.
- No real SMS/comment/danmaku publication without direct user instruction; isolated fixtures cover those writes.
- Compile/fixture evidence is distinct from UI/device acceptance. No pending required work is called complete.

## Exclusions

Other platforms, restoring retired features, public release, changing package/certificate, and independent contract/storage redesign.
