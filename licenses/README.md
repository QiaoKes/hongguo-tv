# Runtime dependency notices

The application ships the index at `app/src/main/assets/licenses/third-party-index.json`.
Each row contains `name`, `version`, `license`, `source`, and `textAssetPath`; the latter
is a path in the merged app/core/feature Android assets. Optional `scope` distinguishes
release runtime, debug-only, build tool, and unconfirmed artwork provenance. Six
coordinates are debug-only and are also marked in the visible component name.

`runtime-dependencies.json` records the exact debug/release artifacts, original binary
and POM hashes, exact published source archives, selected platform/multiplatform
metadata, license text provenance, and merged asset hashes. It was generated from the
actual Gradle resolution, not the version catalog or all contents of the Gradle cache.
The current record has 91 release runtime coordinates, 97 debug runtime coordinates,
67 platform/metadata coordinates and one hidden bundled FlatBuffers Java component.
The 2026-12-12 audit verified both Gradle runtime classpaths against the artifact
coordinates and SHA-256 values. To reproduce `gradleArtifactsReportSha256`, take
the runtime-artifact entries as arrays of coordinate, artifact SHA-256 and
resolvedIn, sort by coordinate in code-point order, and hash the compact UTF-8
JSON array without a trailing newline.

The full license/NOTICE assets reuse byte-identical licence text while retaining
source copyright notices from the exact version's published source archive.
The OkHttp Public Suffix List MPL notice,
Bouncy Castle mixed source notices, ZXing's full upstream LICENSE/NOTICE,
AndroidX graphics-path native copyrights and Emoji2's embedded FlatBuffers notices
are included. Full upstream ZXing project notices mentioning optional tools are
preserved without claiming those tools are Android runtime dependencies.

Runtime software notices live with the application resources. `GPL-3.0-only.txt`
is the retained source-tree GPL text. `release-signing-cert.sha256` is release identity
metadata and is maintained by the release build owner. MPV/FFmpeg source and notice
reproduction are maintained separately under `native/mpv/`; this audit does not replace
their source archive or library replacement/relinking materials.

Verification covers resolved dependency provenance, text hashes, nonempty merged asset
paths, and notice delivery. It is not a legal compliance approval. The inherited 53-image
emoji pack has extraction provenance but no independently confirmed artwork permission;
this open item is recorded in the app index and audit. No Noto/Apache licence is assigned
to those images. The separately supplied support images remain project author assets,
with provenance in `feature/src/main/assets/player/support/source.json`.

To refresh, independently export both Gradle runtime artifact views while excluding
project components, retrieve exact official source artifacts/POMs, retain embedded and
source notices, update this manifest/index together, then verify all `textAssetPath`
files through the final APK. Keep downloaded reference/source artifacts and raw reports
outside the repository. Do not add a dependency merely to collect license text.
