# Third-party notices

This file records source attribution for the native Android TV distribution.
The exact runtime dependency inventory, artifact hashes, original copyright
notices and full license texts are described in [licenses/README.md](licenses/README.md)
and [licenses/runtime-dependencies.json](licenses/runtime-dependencies.json).
The application displays the same texts through its third-party license index.

## Playback-v5 signing

The native signing primitives in `core/src/main/kotlin/rocks/aston/hongguotv/core/network/`
(`MobileV5Signatures.kt`, `PlaybackV5Constants.kt` and related playback/profile
primitives), and the editable rule modules `core/rules/source/playback-v5-{sign,carrier}.js`
and `playback-v5-constants.json`, adapt N3urda/hongguoTV commit
`18c37c2afd0567520135abcae312352542f09083`.
Upstream source files are `Signer.kt`, `AesV3.kt` and `V5Constants.kt` under
`kotlin-tv/core/src/main/kotlin/com/hongguotv/core/`. Upstream attributes its
v5 protocol to drpys commit `22261ad`. Copyright remains with the upstream authors.

These ports are **GPL-3.0-only**. Preserve this attribution and provide the
corresponding source and [full license](licenses/GPL-3.0-only.txt) when
distributing covered binaries. This notice does not relicense unrelated code
or waive GPL requirements applicable to a combined distributed work.

The synthetic signing fixtures are retained under `core/src/test/resources/`
and the rule assets/test resources. They use synthetic identity, fixed clock
`1800000000000`, synthetic nonce and controlled random words, covering all four
timestamp-dependent carrier branches. They contain no registered production
identity, account credential, media address or content key. Historical Go/webOS
implementations are traceable at `v2@dbe3517`; they are not the native runtime.

## Official playback envelope and dynamic resolver

The full device query, anonymous registration/activation and expanded Medusa
device envelope additionally adapt OOIUa/hongguo-android v0.8.0 commit
`12e373137e33f0155cbc33484dfdfdfa632c9906` (GPL-3.0-only):
`PlaybackDevice.java`, `MobilePlayerV5.kt` and `Signer.kt`.
Current editable source is `core/rules/source/official-playback.js` and the
official-envelope functions in `playback-v5-sign.js`; the generated Android
bundle and source provenance are in `core/src/main/assets/rules/`.
`official-signing-vectors.json` uses independently generated synthetic inputs;
it supplements the established wire vectors.

The native bounded dynamic-rule host uses Mozilla Rhino (MPL-2.0 and embedded
notices), not a Go runtime. The generated bundle retains the upstream signing
attributions. Its corresponding editable modules, pinned npm development
toolchain and generator are in `core/rules/source/` and
`scripts/build_playback_rules.mjs`. Buffer 6.0.3, base64-js, ieee754 and the
generated Babel/Browserify compatibility code have their full licenses beside
the rule assets. Exact versions and scopes are in the dependency audit.

## Native JSON playback profile

The schema, baseline field tables and data interpreter adapt miaoxiaohu/hongguoTV
commit `312e7f210bf37d3b47236426f0292201eb403199` (release `kotlin-v1.0.0`):
`PlaybackProfile.kt` and `playback-profile.json`. Current covered files are
`core/src/main/kotlin/rocks/aston/hongguotv/core/rules/PlaybackProfile.kt`,
its shared native signing primitives, and `core/src/main/assets/rules/profile.json`.
They are GPL-3.0-only; original copyright remains with the upstream authors.
The local baseline adds explicit content-type substitution rather than a fixed
1004 request body; validation rejects invalid types and dependencies before use.

## Native playback libraries and other assets

libmpv and its LGPL build dependencies are dynamically linked. Exact pinned
sources, local patches, complete license/copyright texts, provenance and tools
for rebuilding/replacing the libraries accompany the
[MPV source kit](docs/mpv-library-source.md). The JNI bridge retains its MIT
license in `native/mpv/jni/LICENSE`. Debugging modifications to the LGPL
libraries and the necessary library replacement/relinking are permitted;
the original application signing key is not supplied.

OpenCC dictionary inputs, attribution and notices remain under `third_party/opencc/`
and the native design-system assets. Brand SVG sources remain under
`assets/branding/`. Current support images retain their source manifest under
the player assets. The inherited 53 emoji images have source records but their
image rights have not been independently confirmed; this limitation is recorded
in the asset notice and dependency audit. They are not represented as Apache
licensed merely because an extraction tool or surrounding code uses that license.
