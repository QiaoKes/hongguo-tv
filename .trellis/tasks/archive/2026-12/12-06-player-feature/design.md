# Playback and engagement UI: design

Parent requirements and normative design: ../12-06-android-tv-native/{prd,design,implement,migration-matrix}.md.

The final parent design is normative, including units, identities, cursor/error/mutation/lease/focus and upgrade contracts.

Owned paths: feature player package with owner-prefixed resources/tests.

Public boundary: SharedPlayerStage, playback/media/data interfaces and root overlay/navigation host.

Root freezes compileable contracts and dependency/source roots before entry. Use domain contracts and owner-prefixed resource files; feature workers do not parse raw wire JSON, open legacy stores or import sibling implementations. Root coordinates model/locale/manifest/native consumer handoffs. All data writers preserve captured owner and acknowledgement behavior.

## Required evidence

- ../12-06-android-tv-native/research/ui-parity.md
- ../12-06-android-tv-native/research/playback-media.md
- ../12-06-android-tv-native/research/business-contracts.md

Entry prerequisites: latest parent planning-summary approval, task activation, root contract/build checkpoint and dependencies listed in parent implement.md. Engine/importer spikes preserve the full scope and cannot be skipped by deleting functionality.
