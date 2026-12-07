# Research: Android native build and repository cleanup

- Query: Inventory the existing build, identity, native libraries, generated assets, tests, release automation and removable platform code before a Kotlin-only Android TV migration.
- Scope: Internal, read-only inspection; no builds, device operations, signing-key reads, git mutations or product edits.
- Date: 2026-12-06
- Ownership: This research file only. Architecture and implementation sequencing belong to the parent session.

## Findings

### 1. Actual current build and identity

| Concern | Verified baseline | Evidence |
| --- | --- | --- |
| Build root | Groovy Gradle project under `android/`; `:app` and separate `:wasm-diagnostic` included | `android/settings.gradle:17` |
| AGP | `com.android.application` 8.13.2 | `android/build.gradle:2` |
| Gradle | CI installs 8.13; no tracked Android Gradle Wrapper or version catalog found by file enumeration | `.github/workflows/ci.yml:33` |
| Java | Java 17 source/target and Temurin 17 in CI | `android/app/build.gradle:42`, `.github/workflows/ci.yml:29` |
| SDK | compile 36, min 34, target 35 | `android/app/build.gradle:13`, `android/app/build.gradle:20` |
| Version | versionName `0.2.204`, MPV versionCode `154` | `android/app/build.gradle:5` |
| Namespace | `rocks.aston.hongguotv` | `android/app/build.gradle:12` |
| Production applicationId | `rocks.aston.hongguotv.mpv`: base ID plus `mpv` flavor suffix | `android/app/build.gradle:19`, `android/app/build.gradle:35` |
| Debug applicationId | `rocks.aston.hongguotv.mpv.debug` | `android/app/build.gradle:65` |
| ABI | `arm64-v8a`, `armeabi-v7a`, `x86_64` | `android/app/build.gradle:28` |
| Current app dependencies | AndroidX core 1.13.1, tvprovider 1.0.0; JUnit 4.13.2 and org.json for unit tests; no Kotlin/Compose/Hilt/Room/Retrofit yet | `android/app/build.gradle:90` |
| Core dependencies | Go 1.25; go-qrcode, Goja, goja_nodejs and their transitive dependencies | `go.mod:1` |
| Desktop | Separate Go 1.25 module using Wails v2.11.0; frontend build copies an HTML entry file | `desktop/go.mod:1`, `desktop/frontend/build.mjs:5` |
| webOS | Separate Node service and HTML shell; old engine baseline explicitly Node >=8 | `webos/package.json:8`, `webos/service/package.json:4` |

The manifest presently declares Leanback **optional**, both normal and Leanback launchers, no required touchscreen, cleartext traffic enabled, an update provider, recommended-app provider/install receivers, TV home channel receiver and a special-use foreground `CoreService` (`android/app/src/main/AndroidManifest.xml:3`, `:28`, `:36`, `:47`, `:58`, `:72`). Native TV-only migration should explicitly review Leanback-required and TV launcher declarations. Retain deep links, home channel and updater/recommended-app contracts until their replacements pass parity; these are current TV features, not disposable platform remnants.

The production certificate fingerprint is public at `android/release-signing-cert.sha256`; production identity has used a fixed signing key since code136 (`docs/release-runtime.md:15`). The document records a maintainer backup location under `~/.android/hongguo-tv-release-signing/`; it was not inspected. Preserve applicationId **and certificate** to support in-place migration of private data. Debug packages cannot inherit release private storage (`docs/release-runtime.md:21`). Same-ID delivery must use an installable monotonically higher versionCode for upgrade validation; a side-by-side debug install alone cannot validate production data compatibility.

### 2. Current Android packaging pipeline

1. `scripts/build_android_binaries.sh:6` cross-compiles a Go PIE executable to API34 for all three ABIs and names it `libhongguotv.so`. It is carried as an extracted native library, not a JNI business library (`:34`, `:39`, `:50`). The script first removes its entire `android/app/src/main/jniLibs` output (`:10`), so do not share this generated destination with independently staged libraries during coexistence.
2. `CoreService` launches that executable from `nativeLibraryDir`, gives it dynamic port/instance/parent-process identity, and sets media cache to `cache/minireel` and durable data to `files/hongguo-tv` (`android/app/src/main/java/rocks/aston/hongguotv/CoreService.java:91`, `:98`, `:105`, `:109`).
3. Go embeds the whole `core/cmd/hongguotv/ui` tree as the Android/browser/desktop page source (`core/cmd/hongguotv/main.go:21`). Removing Go before extracting TV assets also removes icons, emoji, translations, conversion dictionaries, QR assets, third-party notices and the external phone-entry/search companion pages.
4. `prepare_mpv.py` hash-pins media-kit default libmpv v1.1.11 for three ABIs and the public MPV client header (`scripts/prepare_mpv.py:15`). It stages into a separate MPV flavor source set and compiles `libhongguompv.so` from `android/mpv-jni/bridge.cpp` with NDK27.2.12479018, API34, C++17 and 16KB maximum page size (`:13`, `:55`, `:75`).
5. Patched arm64 libmpv is built separately with NDK25.2.9519653 and source pins. Cache verification checks build-input hash, ELF machine183, content SHA256 and required exports including Java VM registration and decoder-reuse marker (`scripts/build_patched_mpv.py:14`, `:16`, `:28`). The build key hashes file-relative paths plus bytes; moving patches/scripts changes the key and must invalidate the cache (`:18`).
6. `package_mpv_sources.py` packages allowlisted corresponding library source, native bridge, licenses and patches, writes app `mpv-notices.txt` and records optional patched-arm64 provenance (`scripts/package_mpv_sources.py:11`, `:25`, `:43`, `:51`). These are build inputs and deliverables, not disposable diagnostic baggage.

Both native preparation/build scripts reject ordinary local execution using a `GITHUB_ACTIONS=true` guard, and the bridge compiler only locates Linux NDK tools (`scripts/prepare_mpv.py:24`, `:71`, `scripts/build_patched_mpv.py:40`). These are **current implementation restrictions**, not an unavoidable Android limitation. The user's explicit clean-checkout build requirement needs a deliberate supported build path; do not spoof an environment variable and describe that as reproducibility. Either retain a documented clean Linux CI build with artifact identity or update tooling to support a real local build. The parent must reconcile contradictory historical CI-only docs with the authorized new workflow.

### 3. CI/release inventory and a significant parity gap

| Existing workflow | Action |
| --- | --- |
| `ci.yml` | Replace Go/Node/old Python sweeps with native Kotlin unit tests, Android lint and meaningful build checks after migration; preserve relevant packaging tests. Current commands: `:37`–`:43`. |
| `release.yml` | Retain signing, native patch verification, source-kit packaging, APK identity/hash/build identity. Rewrite paths/tasks and allow a `v2` build artifact flow without publishing or silently moving branches. Current release job is `main` only (`:15`). |
| `device-preview.yml` | Rewrite as native TV validation build. **Current non-main preview stages stock libmpv and never builds/passes `--patched`**, unlike release (`:41` vs `release.yml:53`, `:68`). Reusing it unchanged loses arm64 patches despite successful APK compilation. |
| `mpv-software-check.yml` | Retain useful Android14 x86_64 software HEVC decode checks, update path filters/native location. It executes a native probe against exact pinned libmpv (`:39`, `:68`); it does not validate real-device hardware output. |
| `update-export-checks.yml` | Retain/update permission, checked-byte, collision and cleanup instrumentation on API34 (`:34`, `:43`); replace Java source filters and Gradle task/path assumptions. |
| `resolver-rules.yml` | Preserve signed rule publishing capability while replacing Go generation/publisher contracts only after Kotlin runtime parity. It currently reads webOS modules and Go packages, so deleting `webos/` first breaks it (`:39`, `:65`). Rule format/revision controls remain TV capabilities. |
| `publish-downloads.yml` | Retain/update verified allowlist publishing and update-mpv channel compatibility if release remains in scope; no automatic release is implied by the user's request for an installable APK. |
| `desktop.yml`, `desktop-window-checks.yml`, `linux-appimage.yml`, `linux-playback-validation.yml`, `windows-wasm-validation.yml`, `webos-experimental.yml`, `wasm-diagnostic.yml` | Remove when their associated products/code are removed and remaining references have been audited. |

The existing release pipeline installs Go1.25/JDK17/Gradle8.13; prepares patched arm64 in Linux, compiles business core and JNI, signs from four environment variables, verifies the pinned cert and stores artifacts (`.github/workflows/release.yml:22`, `:49`, `:55`, `:72`, `:84`). It currently provides artifacts only and does not itself publish a public update. Historical release instructions insist on `main`, while this migration explicitly targets `v2` (`docs/development-and-release-flow.md:3`, `:14`). Do not silently integrate `v2` into `main` to bypass that restriction.

### 4. Coupled contracts that must change together

| Existing contract | Required coordinated change |
| --- | --- |
| `scripts/release_metadata.py:9` parses Groovy `android/app/build.gradle` via regex | Move version metadata to one explicit source (catalog/properties) readable by Kotlin DSL and scripts; update consumer tests/CI instead of preserving fragile regex against Kotlin syntax. |
| `scripts/verify_apks.py:13` requires `libhongguotv.so` in every ABI | After Go removal, positively require libmpv/JNI and negatively reject the Go executable and removed runtime assets. Preserve package, minSDK, code, name, signer/hash checks (`:25`, `:39`). |
| `android/app/build.gradle:99` resolves `mpvDebug/ReleaseRuntimeClasspath` for player isolation | Update to unflavored configurations if `mpv` flavor removed; keep rejection of accidental Media3/NextLib runtimes. |
| Native source-kit allowlists | `scripts/package_mpv_sources.py:11`, `scripts/publish_public_release.py:63`, `tests/test_mpv_release.py:115` all name old paths and `MPVLib.java`; update together when JNI wrapper moves or becomes Kotlin. |
| Native include and patch paths | `scripts/prepare_mpv.py:56`, `scripts/build_patched_mpv.py:19`, `scripts/rebuild_mpv_libraries.py:49`, `tests/mpv_mediacodec_layout_parser_test.cpp:2`, `tests/test_patched_mpv.py:84`, CI cache keys and docs all share locations. |
| `scripts/profile_codegen/main.go:87` copies `webos/service/playback-profile.json` into Go | Extract the authoritative profile before removing webOS; replace duplicate source-of-truth/generator arrangements with the native owner. |
| `scripts/resolver_js_codegen/main.go:49` reads `webos/service/passport-sign.js` | Extract the required dynamic resolver source and provenance before webOS deletion; user allows necessary dynamic rules. |
| Current manifest foreground service / native extraction | Remove CoreService and its special-use foreground permissions once Go lifecycle disappears; re-evaluate native extraction based on retained JNI/MPV loading, not old Go executable assumptions (`android/app/build.gradle:75`). |
| `scripts/render_brand_icons.mjs:13` writes desktop and webOS outputs before Android banner | Narrow to TV resources or replace with a TV-only optional generator. Retain committed Android branding/source assets (`:20`). |
| `scripts/build_chinese_content.py:12` outputs into Go UI; `select_support_qr.py:12` does likewise | Retarget native resources/assets and keep hash/source/active-set consistency. Do not remove user-visible Traditional conversion or support QR just because UI moved. |

### 5. Suggested native root structure and ownership boundaries

This is a proposed layout for the parent to finalize, not implementation work. Match the user's role-based root directories. Use **few Gradle modules** and package boundaries unless an actual visibility/build requirement justifies another module. Do not make seven feature modules plus seven core modules automatically.

- Root: `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradlew`, `gradlew.bat`, `gradle/wrapper/*`, `gradle/libs.versions.toml`. Pin the supported Gradle distribution checksum and compatible AGP/Kotlin/Compose versions during dependency research; no new-version compatibility claim is made here.
- `app/`: application/activity, composition root/navigation, manifest, TV icon/banner and entry resources; production applicationId should be directly `rocks.aston.hongguotv.mpv` if the now-redundant MPV flavor disappears. Preserve namespace and JNI linkage until deliberately updated.
- `core/model`, `network`, `data`, `designsystem`, `playback`, `media`, `rules`: Kotlin packages/source ownership; tests and resources under their owner. Use Gradle source mappings if these are source bundles rather than separate modules, and document the mapping once. A single app module is possible but should not scatter compile/source-set configuration across every feature.
- `feature/*`: screens + ViewModel/state/events, consuming interfaces from core; no sibling implementation imports and no raw signing/media protocol in UI.
- `native/mpv/`: `bridge.cpp`, layout parser, MIT license, patches, source/binary pins and reproducible build configuration. Native producer owns relocation; build integrator updates all consumers in one integration gate.
- `scripts/`: entry scripts for native preparation, verification, packaging and permitted publication; keep orchestration scripts here while native-specific pins/patches can move under `native/mpv/`.
- `licenses/`: preserve existing GPL, native bridge MIT, OpenCC license/notice and applicable corresponding-source attribution; add audited dependency notices for new native libraries.
- `docs/`: current architecture, directory map, development/build, migration map, endpoint changes, pruning list, device contracts and final verification results. Consolidate valid historical conclusions into current docs, then remove obsolete histories.

Parallel implementation ownership should be path-scoped: the build worker owns root Gradle/wrapper/CI/scripts and APK contracts; playback worker owns `native/mpv` and playback wrappers; data/rules worker owns profiles and migrations; UI workers own their feature paths. Only the root integrator changes shared model signatures, manifest merge points, root dependency versions and source-set topology after contracts freeze. Native moves require a short synchronized handoff so the build worker does not retain old allowlist paths.

### 6. Retain/extract/delete matrix

| Source area | Preserve/extract first | Delete condition |
| --- | --- | --- |
| `android/app/src/mpv` + `android/mpv-jni` | All active device policies, pool/surface behavior, JNI events, parser, native license | Relocate to native/core playback and pass behavioral/native/device gates; do not replace proven behavior with a skeleton. |
| `android/app/src/main` | Updater/provider/export, recommended-app install, TV home channel/deep links, durable preference names, valid branding | Kotlin counterparts and same-ID data migration verified. Remove WebView-only recovery/focus shell, Go service and stale assets afterward. |
| `core/cmd/hongguotv` + `core/internal` | Protocol/signing golden vectors, JSON/profile schema, signed-rule public key/update semantics, media/cache behavior, storage fixtures and current UI parity evidence | Kotlin equivalence on every required capability; old Go source/executable/build step removed rather than moved into legacy/. |
| Go UI assets | Current translations, emoji/source notice, conversion dictionary, QR/support and recommended-app art; companion external phone pages assessed separately | All native/companion consumers migrated, then remove HTML/JS/CSS resources no longer needed. Companion HTTP pages must not be mistaken for the main WebView UI. |
| `desktop/` | Any still-shared source/branding reference; currently Android branding is already independently present | Parent reference scan proves no retained runtime/build/doc dependency; remove Wails module and OS packaging/probes/desktop workflows. |
| `webos/` | Profile JSON and resolver/signing sources consumed by Go generators; attribution | Native rule owner has authoritative copy and test vectors; remove service/vendor/audio/compat/app sources, IPK builders/probes/tests/workflows. |
| `android/wasm-diagnostic/`, `research/webos-audio/` | Useful hardware conclusion only if still relevant to current devices | Remove separate old-system/WASM diagnostic app, sample videos, research probes and workflow. |
| `third_party/opencc` | License, source manifest/hashes and dictionaries needed for retained Traditional display feature | Relocate under native data/design owner, or keep a justified source-only third-party directory; do not delete before native conversion parity. |
| `assets/branding`, `assets/support-qr` | Editable SVG and currently selected QR; no lost active artwork | Relocate by owner. Active TV assets are not obsolete because they were shared. Remove duplicate inactive resources only after policy/reference audit. |
| `docs/releases`, platform-specific and Android6 docs | Summarize still-valid decisions, MPV source reproduction and device constraints | Current docs cover retained behavior; replace outdated links and remove histories/one-off experiments with no current maintenance value. |
| `memory.md` | Any unique valid current device/build contract into docs/spec | Remove stale one-off session memory after extraction rather than preserve a competing architecture source. |
| `out/`, `tmp/`, build/.gradle, generated JNI libs | Final current artifact + sanitised acceptance report stored outside source tree; preserve unique useful summarized device evidence | Parent-authorized cleanup; generated caches can be reconstructed. Do not delete active workers' build files while they are in use. |
| `data/`, `media-cache/` | Check whether actual user data before deleting; observed directories were empty at inspection | Remove empty dev runtime dirs, ignore app-local accidental runtime paths. |

### 7. Tests: retain behavior, retire removed-language coupling

- Current Android JVM tests are split between `src/test` and `src/testMpv` and cover focus/input, media URL, export/update, home channel and many MPV policy/state contracts. Port tests with the owning Kotlin code; preserve meaningful expected results. Instrumentation currently uses a custom `UpdateApkSaverInstrumentation` runner (`android/app/build.gradle:24`), so changing to AndroidJUnitRunner requires an intentional test conversion.
- `tests/*.test.cjs` includes real behavioral expectations, but many evaluate slices of `app.js` or assert source text. For example `tests/episode-prefetch-handoff.test.cjs:6` extracts a production JS function and tests timeout/adoption behavior. Preserve those scenarios in Kotlin tests before removing the source-dependent suite; do not keep a Go/Node dependency solely to satisfy deleted-runtime tests.
- `tests/helpers/app-text.cjs:1` and `:27` bind the test harness to Go UI locale files and app text. Once native resource tests exist, delete the obsolete helper and its dependents instead of keeping dead UI resources.
- Keep/retarget native layout parser C++ test, MediaCodec reuse C test and Python build-cache/patch validation. `tests/test_patched_mpv.py:75` compiles the actual header extracted from the patch; it skips when host C/FFmpeg development libs are unavailable, so record skips explicitly.
- Keep/update APK signer/ABI/package and release/source-kit allowlist tests (`tests/test_apk_native_isolation.py`, `tests/test_mpv_release.py`, `tests/test_prepare_mpv.py`, `tests/test_patched_mpv.py`, `tests/test_update_release.py`). Distinguish runtime/library checks from static source-name assertions.
- Remove desktop/webOS/WASM-only tests with their implementations: e.g. `test_desktop_release.py`, `test_linux_release.py`, `test_linux_playback_pictures.py`, `test_webos_playback.py`, `test_webos_update.py`, `webos-*.test.cjs`, `desktop-*.test.cjs`, `windows-wasm-player.test.cjs`, webOS TLS fixtures and `research/webos-audio` tests. Shared core fixture scenarios migrate first.
- Final clean-checkout acceptance must run from source + pinned dependencies, without `out/`, `tmp/`, old JNI staging, ignored `mpv-notices.txt` or a preexisting Gradle cache. Artifact verification must prove the patched arm64 library identity and absence of Go/WebView UI, not merely successful Gradle task exit.

### 8. Current artifacts and ignore cleanup

Read-only `du` observation: `out/` approximately **2.8GB**, `tmp/` approximately **318MB**, separate WASM diagnostic source/assets **6.3MB**. `out/diagnostics` contains screenshots, raw API response JSON, build logs and device resource captures. `tmp/mpv-source-patch-check-20261129` includes a downloaded native dependency/build tree and wrapper, not the project's own Android Wrapper. These are evidence/cache categories, not clean source inputs. No artifact or raw response bodies were read or moved by this research.

The present `.gitignore:4` excludes build folders and `:7`–`:10` excludes out/tmp/captures/raw fixtures; APK/AAB/AAR/SO/key/log exclusions exist (`:15`–`:24`). Update old-path ignores for `android/mpv-jni/include` and generated notices after relocation (`:20`). Remove desktop-specific ignore entries after code removal (`:29`–`:38`). Add justified native staging/dependency-download and local runtime-data/cache locations; keep Gradle Wrapper JAR trackable rather than a blanket `*.jar` rule. Put reference APK/decompiled sources/raw request captures outside the repository as requested. Do not persist credentials or signing secrets into research, fixtures, artifacts or logs.

### 9. Provenance and documentation to retain

- `scripts/mpv_sources.json:2` pins source repository, exact commit, archive hash and license for builder/MPV/FFmpeg/mbedTLS/dav1d/libxml2/FreeType/etc. Preserve the whole manifest and libmpv binary pins.
- `scripts/mpv-patches/0001-audiotrack-multi-instance.patch` and `0002-mediacodec-primary-decoder-reuse.patch` remain required; preserve patch order, their content hashes, exported safety markers and build/source kit.
- `docs/mpv-library-source.md:18` documents corresponding-source rebuild/relink, NDK25 native build, ABI/export compatibility and library replacement. Correct paths when relocating, preserve substance.
- `THIRD_PARTY_NOTICES.md:5` attributes playback-v5 GPL ports to exact upstream source/commit; `:33` attributes official envelope adaptation; `:63` attributes the JSON profile interpreter. Kotlin rewrites/adaptations require accurate updated file attribution, not deletion of provenance with Go/webOS code.
- `android/mpv-jni/LICENSE:1` is MIT; `third_party/opencc/source.json:2` records OpenCC1.4.2 and hashes; `core/cmd/hongguotv/ui/third-party-licenses.txt:22` includes old Goja/transitive runtime notices. Remove notices for dependencies no longer distributed only after the final dependency audit; retain notices for any copied/derived code or assets still used.
- `docs/build-plan.md` is already partly stale (claims ubuntu-latest and tag release behavior while current main APK job is ubuntu24.04/manual artifact). `docs/release-runtime.md:37` still mentions Android6 acceptance although current minSdk34. Replace historical operational claims with the new actual build and acceptance evidence.

## External references

No external version recommendation or "latest" claim was made. Repository pins point to media-kit/libmpv-android-video-build v1.1.11, MPV commit `78d43740f52db817d98bcf24fb30a76ab6fa13ff`, and the exact source manifests above. New Kotlin/Compose/AGP compatibility and APK reference-version verification are separate planning research responsibilities.

## Related specs

- `.trellis/workflow.md`: planning artifacts, independently verifiable deliverables, research persistence and implementation review gates.
- `.trellis/spec/backend/index.md`: existing index is an unfilled template and does not yet define Android native contracts.
- `.trellis/spec/guides/cross-layer-thinking-guide.md`: cross-layer changes apply to package identity, metadata, source-kit paths and rule generators.

## Caveats / Not Found

- No build, tests, clean checkout, runtime/device validation or certificate/key availability check was performed. All results are inventory findings, not validation passes.
- No Gradle Wrapper in the actual Android project was found; wrapper files under ignored downloaded source trees are not usable evidence of reproducible app build.
- The full old Go/JS business migration scope and all screen parity are owned by other research agents; this file only identifies build/cleanup dependencies and examples.
- Proposed deletions are gated recommendations, not authorization to delete before extraction/equivalence/reference checks. No legacy/backup/old tree is proposed.
