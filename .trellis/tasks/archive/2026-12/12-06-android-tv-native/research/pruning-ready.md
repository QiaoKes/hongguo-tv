# Pruning readiness and clean signed-build preflight

- Date: 2026-12-07, Asia/Shanghai.
- Scope: read-only audit against `docs/native-pruning.md`; this research file is the only write in this follow-up. No deletion, Gradle, device, signing or publication command was executed.
- Baseline Git HEAD observed: `dbe3517887cb53556340bcdb549e4fda80b18e8f`.
- Conclusion: the retained native source/build paths have no actual dependency on the proposed old product trees. Deletion remains subject to root's feature/data/device gates. Two build-environment conditions and newly added keep-list entries need explicit treatment below.

## Actual references into the removal set

Scanned `app/src`, `core/src`, `core/rules/source`, `feature/src`, retained `native/mpv` source, root Gradle/Wrapper configuration, the explicit retained scripts, all seven retained workflows, root README/notices, licenses and the current native documents. Excluded generated build/staged/node_modules/binary files; filtered upstream URL path fragments so `.../android/maven2/...` and `hongguo-short-drama-desktop` are not confused with repository directories. Also searched for every exact old script path listed for deletion.

No retained code, Gradle configuration, script or workflow reads a file below `android/`, `desktop/`, `webos/`, `core/cmd/`, `core/internal/`, `assets/support-qr/` or `research/webos-audio/`. There is no remaining call to the explicit old script deletion set. The new rule publisher and `resolver-rules.yml` no longer invoke Go generation or read webOS source/trust files.

The remaining textual matches are valid evidence, not deletion blockers:

| Retained file | Match and reason |
| --- | --- |
| `core/src/main/assets/designsystem/NOTICE:4-6` | Explicit baseline `dbe3517` attribution for the 1,401 translated messages; no JavaScript wrapper is loaded. |
| `core/src/main/assets/rules/provenance.json:10,38` | `baselineSource` uses `v2@dbe3517:...`; the current profile source is the native `profile.json`. |
| `core/src/main/assets/rules/resolver.js:2` and `scripts/build_playback_rules.mjs:60` | Historical GPL source credit `webos/service`; generator reads the allowlisted extracted `core/rules/source` files. Retain credit and byte-stable generated comment. |
| `core/src/main/kotlin/.../network/ProfilePrimitives.kt:2` | Port attribution to a Go file at `v2@dbe3517`; Kotlin implementation does not open that file. |
| `core/src/test/resources/media/README.md:8` | Independent byte-vector oracle tied to `v2@dbe3517:core/cmd/hongguotv/minireel.go`. |
| `feature/src/main/assets/player/icons-source.json:2` | SVG extraction origin with the baseline commit and source SHA; the Android VectorDrawables already exist. |
| `docs/native-api-migration.md:3` | Documents how to inspect the baseline with `git show`; explicitly says the paths are historical. |
| `docs/native-build.md:85` and `docs/native-pruning.md` | Describes the migration/removal set itself, not a build input. |
| `scripts/run_tv_emulator.py` and graphics document | `~/.android/avd` is the external SDK/AVD environment, not the old repository `android/` project. |

The pinned source builder's local `source/buildscripts` in `scripts/build_patched_mpv.py:58-68` is extracted upstream builder source in a fresh external workspace. It is not an old repository directory.

Checked **97** relative Markdown links in current native docs, README, notices, license/native/rule READMEs: zero missing targets and zero links to retired old operating documents. Device conclusions have been extracted into `docs/native-playback.md`; the root can remove the eight source histories after its evidence gate.

### Retained housekeeping references

`.gitignore:20-21,34-43` still names old Android/desktop/WASM generated destinations. These do not break a build, but should be removed with their products. The planned general data/media-cache ignores are still absent at audit time. Keep the existing new `native/mpv/staged`, `mpv-stage-*`, generated notice, `.kotlin`, Gradle/build/APK/key exclusions. `gradle/wrapper/gradle-wrapper.jar` must remain trackable.

## New keep-list entries added after the pruning document

The exact script keep list in `docs/native-pruning.md` predates these independently added files. Preserve them explicitly when root applies an allowlist:

```text
scripts/run_tv_emulator.py
scripts/test_run_tv_emulator.py
docs/android-tv-emulator-graphics.md
docs/native-playback.md
```

The first two reproduce the authorized hardware-accelerated TV environment and test its preconditions. They are not libmpv source-kit entries; do not add them to `package_mpv_sources.expected_entries`. The graphics document contains the verified environment failure/correction evidence and is linked by current native architecture/validation/API docs. `native-playback.md` contains the extracted current device conclusions.

Also retain all new documentation and asset inputs already present in the directory-level keep boundary: `docs/native-{architecture,api-migration,build,pruning,validation}.md`, `docs/mpv-library-source.md`, `licenses/{README.md,runtime-dependencies.json,release-signing-cert.sha256}`, `app/src/main/assets/licenses/`, `core/rules/source/tooling/{package.json,package-lock.json}`, `scripts/tests/playback_rules_publish.test.mjs`, `feature/src/main/assets/player/{emoji,support,icons-source.json}`. Do not interpret “remove old tests/docs” as deleting these trees wholesale.

The inherited emoji artwork permission is still explicitly unverified in the license audit. Retain its source manifest/notice and open-item status; this does not require keeping the old desktop implementation. The current support images and their `source.json` preserve the supplied author artwork and `fixed20-v1` configuration without the old selector/archive.

## Clean worktree feasibility

### Current Git snapshot gate — required before checkout

At this audit's HEAD, `git cat-file -e HEAD:<path>` fails for all of:

```text
app/build.gradle.kts
settings.gradle.kts
gradlew
gradle/wrapper/gradle-wrapper.jar
native/mpv/binary-pins.json
core/src/main/kotlin/rocks/aston/hongguotv/MPVLib.kt
scripts/build_native_android.py
```

These exist in the working tree but are not yet in the current commit. Therefore `git worktree add --detach <path> HEAD` **currently checks out the old Go/WebView project**, not the native migration. Root must first provide a reviewable final source snapshot/commit containing the new tracked files and intended deletions. Do not label copying the current ignored build products into an old HEAD worktree as clean-checkout verification. This child did not stage or commit anything.

The build script records HEAD/`SOURCE_REVISION` and `source_tree_dirty`; it does not force a clean tree. An acceptance run must assert clean status before building, use a revision that actually contains the native source, and keep caches/output outside that worktree. JNI staging and `mpv-notices.txt` are generated by preparation/package before Gradle; no prior copy is needed.

### External environment/input requirements

| Requirement | Baseline/JNI route on this Mac | Full source route |
| --- | --- | --- |
| Host | macOS with executable NDK Darwin toolchain, Git, Python and JDK17 | Linux **x86_64** with JDK17, Git, Python **3.12+**, bash/make/compiler tools |
| Android SDK | platform36, build-tools35.0.0, NDK27.2.12479018; accepted licenses | Same plus NDK25.2.9519653 |
| Native inputs | External complete 0.2.204 APK with exact whole-file/library hashes | Empty cache is supported: pinned source archives, patched arm64 build, pinned original armeabi-v7a/x86_64 archives |
| Signing | Existing four Android signing environment variables; original production keystore outside repository | Same; a substitute key is rejected by the public certificate pin |
| Network | Fixed mpv client header/source archives plus Gradle/Maven artifacts | Same plus native source downloads; no old app/Go/Node business service needed |
| Other build tools | Native clang is from pinned NDK27.2 | meson, ninja, nasm, pkg-config, autoconf, automake, libtool, cmake, gettext, make and standard build tools; upstream builder uses sudo chmod, so provide the controlled Linux runner's required sudo capability |

The local SDK files checked under `/Users/saki/Library/Android/sdk` exist for platform36, aapt/apksigner/zipalign35.0.0, and NDK27.2. This is a file-presence check, not a toolchain build run. None of the four signing variables is populated in this child tool environment; no secret store or keystore was inspected. Root can load the already authorized production signing configuration through its secure existing mechanism without logging values.

The saved external baseline exists and was independently SHA-256 checked:

```text
/Users/saki/Downloads/hongguo-tv-reference/baseline/hongguo-tv-mpv-0.2.204.apk
49,619,403 bytes
deba8ac36e10e7dd1a76ed5f5f05a1b457233ea2f8e43bed4e8b4d5e813cd6a5
```

This is the TV project's pinned baseline, **not** the official `com.phoenix.read` reference APK. It can remain outside the repository after `out/releases` is removed.

### Actual build-script caveat to preserve in the execution command

`scripts/build_native_android.py:66-69` invokes `prepare_source_build()` before constructing the child Gradle environment at line77. `scripts/build_patched_mpv.py:61` directly reads the process `ANDROID_HOME`. Thus the Linux `--source-build --sdk /absolute/sdk` combination alone is insufficient if `ANDROID_HOME` is unset, and can select a different full-builder SDK if the two values disagree. Either root fixes/validates this propagation in its next owned change, or run with `export ANDROID_HOME` and `--sdk "$ANDROID_HOME"` pointing to the same SDK. The following commands do the latter. Baseline mode passes `--sdk` directly to JNI preparation and does not hit that full-builder condition.

The parser defaults to a Mac SDK path if `ANDROID_HOME` is absent; Linux acceptance must not rely on that default. Supply absolute cache/output/input paths and run from the worktree root. `ANDROID_SDK_ROOT`, if set, must agree with `ANDROID_HOME`.

## Commands for root to execute after the final source snapshot

These commands are provided for execution by root; they were **not run** in this audit. They contain no private key path/value or password. Load the existing four signing variables securely first; do not enable shell tracing. The source snapshot gate fails safely at the current old HEAD.

### 1. Create the isolated native worktree

Run from the integration repository after final native source is included in HEAD, or set `PRUNING_REVISION` to that explicit integration snapshot instead:

```sh
set -eu
PRUNING_REVISION="$(git rev-parse HEAD)"
git cat-file -e "$PRUNING_REVISION:app/build.gradle.kts"
git cat-file -e "$PRUNING_REVISION:scripts/build_native_android.py"
git cat-file -e "$PRUNING_REVISION:gradle/wrapper/gradle-wrapper.jar"
PRUNING_WORKTREE=/tmp/hongguo-tv-native-clean-release-20261207
test ! -e "$PRUNING_WORKTREE"
git worktree add --detach "$PRUNING_WORKTREE" "$PRUNING_REVISION"
cd "$PRUNING_WORKTREE"
test -z "$(git status --porcelain)"
test -x ./gradlew
test ! -e app/build
test ! -e native/mpv/staged
test ! -e app/src/main/assets/licenses/mpv-notices.txt
export SOURCE_REVISION="$PRUNING_REVISION"
export GRADLE_USER_HOME=/tmp/hongguo-tv-native-clean-gradle-20261207
test ! -e "$GRADLE_USER_HOME"
```

Use an unused dated suffix if a previous audit directory already exists; do not wipe an existing worktree/cache to force this check. Before source packaging, the clean checkout must include the wrapper/catalog, all new Kotlin/resources/licenses, native pins/patches and source-kit allowlisted files, including `docs/mpv-library-source.md`.

### 2. Local signed release with retained patched libmpv

In that same shell and worktree, with JDK17 selected through the existing `JAVA_HOME`/PATH:

```sh
export ANDROID_HOME=/Users/saki/Library/Android/sdk
export ANDROID_SDK_ROOT="$ANDROID_HOME"
: "${ANDROID_KEYSTORE_FILE:?Load the existing release signing configuration}"
: "${ANDROID_KEYSTORE_PASSWORD:?Load the existing release signing configuration}"
: "${ANDROID_KEY_ALIAS:?Load the existing release signing configuration}"
: "${ANDROID_KEY_PASSWORD:?Load the existing release signing configuration}"
test -f "$ANDROID_KEYSTORE_FILE"
export ANDROID_KEYSTORE_FILE ANDROID_KEYSTORE_PASSWORD ANDROID_KEY_ALIAS ANDROID_KEY_PASSWORD
PRUNING_CACHE=/tmp/hongguo-tv-native-clean-cache-20261207
PRUNING_OUTPUT=/tmp/hongguo-tv-native-clean-delivery-20261207
test ! -e "$PRUNING_CACHE"
test ! -e "$PRUNING_OUTPUT"
python3 scripts/build_native_android.py \
  --baseline-apk /Users/saki/Downloads/hongguo-tv-reference/baseline/hongguo-tv-mpv-0.2.204.apk \
  --sdk "$ANDROID_HOME" --cache "$PRUNING_CACHE" \
  --variant release --output "$PRUNING_OUTPUT"
```

The build runs all three modules' Debug JVM unit tests, `:app:lintRelease`, `:app:assembleRelease`; compiles JNI for all three ABIs; packages the matching source kit/notices; verifies final package/version/API/production certificate/v1-v2-v3/ZIP alignment and actual native bytes. This validates retained library input + rebuilt JNI; it does not claim a fresh Linux libmpv compilation or physical-TV acceptance.

### 3. Explicit final APK/source-kit/report checks

Continue in the same shell. Version values are read from the current Kotlin DSL rather than hardcoded:

```sh
python3 - "$PRUNING_OUTPUT" <<'PY'
from pathlib import Path
import hashlib, json, os, subprocess, sys, zipfile
sys.path.insert(0, 'scripts')
from release_metadata import metadata
from publish_public_release import verify_library_kit
from verify_apks import verify
output = Path(sys.argv[1])
version, code, minimum = metadata(Path.cwd())
apk = output / f'hongguo-tv-mpv-{version}.apk'
kit = output / f'hongguo-tv-mpv-library-source-{version}.zip'
verify_library_kit(kit)
checked = verify(apk, 'mpv', version, code,
    native_manifest=output / 'mpv-library-build.json')
report = json.loads((output / 'apk-verification.json').read_text())
assert report['source_tree_dirty'] is False
assert report['source_revision'] == subprocess.check_output(
    ['git', 'rev-parse', 'HEAD'], text=True).strip()
assert checked['sha256'] == report['sha256']
assert set(report['native']['libraries']) == {'arm64-v8a','armeabi-v7a','x86_64'}
assert report['source_kit']['sha256'] == hashlib.sha256(kit.read_bytes()).hexdigest()
with zipfile.ZipFile(kit) as archive:
    assert archive.read('native/mpv/jni/bridge.cpp') == Path('native/mpv/jni/bridge.cpp').read_bytes()
    assert json.loads(archive.read('BINARY-PINS.json'))['prepared'] == json.loads(
        (output / 'mpv-library-build.json').read_text())
assert not subprocess.check_output(['git','status','--porcelain'], text=True).strip()
print('Signed release, exact 3 ABI provenance, source kit and clean revision verified')
PY
```

This does not invoke a publisher. `build_native_android.py` produces APK/source-kit/SHA256SUMS/COMMIT/public-cert/report/build-manifest; `update-mpv.json` is intentionally generated separately in the release workflow. Generating an update document is unnecessary for local install acceptance, and executing either public publishing workflow is outside this task.

### 4. Linux empty-cache full-source route

For a separate final native worktree on a controlled Linux x86_64 runner, use the same clean snapshot/signing/isolated Gradle prerequisites above. Install exact SDK packages and host tools as in `.github/workflows/release.yml:38-42`; use Python3.12+. Then replace step2's command with:

```sh
export ANDROID_HOME=/absolute/path/to/the/prepared/android-sdk
export ANDROID_SDK_ROOT="$ANDROID_HOME"
PRUNING_CACHE=/tmp/hongguo-tv-linux-source-cache-20261207
PRUNING_OUTPUT=/tmp/hongguo-tv-linux-source-delivery-20261207
test ! -e "$PRUNING_CACHE"
test ! -e "$PRUNING_OUTPUT"
python3 scripts/build_native_android.py --source-build \
  --sdk "$ANDROID_HOME" --cache "$PRUNING_CACHE" \
  --variant release --output "$PRUNING_OUTPUT"
```

This builds patched arm64 libmpv from exact pinned sources and obtains the other two exact pinned original ABI libraries. It does not silently use stock arm64. Run step3 afterward; keep the generated source-build manifest and output hashes as evidence. This full Linux route has not been run locally during this migration and remains explicitly unverified until the root has real runner results.

## Remaining root gates

1. Complete the integration source snapshot before claiming a clean Git checkout. Preserve the new emulator/playback files and all runtime/source provenance in the keep set.
2. Apply the exact removals after feature/media/rules/data equivalence and acceptance gates. No actual retained-path blocker was found; `.gitignore` and the pruning document's historical “pending” wording need routine final reconciliation when deletion happens.
3. Securely load the existing signing environment, run the clean signed build and strict checks above, and record final artifact/source revision hashes. No signing key availability or release build was tested by this child.
4. Keep Linux full MPV source-build, same-signature data upgrade, remaining UI parity and physical TV/C3 tests distinct. A clean signed APK build cannot substitute for those results.

