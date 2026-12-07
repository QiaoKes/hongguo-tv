# Research: Native Kotlin toolchain and dynamic rule engine

- Query: Which conservative Compose TV stack works with the existing Android build, and how can Go/WebView be removed while preserving both signed JSON profiles and optional signed JavaScript repair?
- Scope: mixed; repository source plus official Android/Kotlin/Maven/GitHub sources
- Date: 2026-12-06

## Findings

### Recommended build baseline

Keep the existing Android floor and toolchain family; a UI migration does not require an AGP major upgrade. Pin versions in the root version catalog and a checked-in Wrapper, then run actual resolution/compile before accepting the foundation.

| Component | Proposed pin | Evidence / constraint |
|---|---|---|
| Android application/library plugin | 8.13.2 | Existing `android/build.gradle:2`; official release notes explicitly support Kotlin 2.3 and require Gradle 8.13 / JDK 17. Maximum supported compile SDK is 36.1. |
| Gradle Wrapper | 8.13 | Official minimum/default for AGP 8.13; pin distribution checksum. Do not use whatever global Gradle happens to be installed. |
| Java source/target/toolchain | 17 | Existing `android/app/build.gradle:44`; matching Kotlin JVM target required. Host JDK may be newer only after Gradle validation. |
| Android SDK | min 34 / compile 36 / target 35 initially | Current application baseline; no independent target-SDK behavior migration in this task. |
| Kotlin Android / Compose / Serialization plugins | 2.3.21, identical versions | Published Kotlin Gradle plugin POM verified; official Kotlin support table allows Gradle 7.6.3–9.3.0 and AGP 8.2.2–9.0.0 for Kotlin 2.3.20–2.3.21. Compose compiler version follows Kotlin from Kotlin 2.0 onward. |
| Compose BOM | 2026.01.01 | Official Google Maven POM resolves UI, foundation, runtime to 1.10.2. Conservative compatible pin, not a claim that this is the newest release. |
| TV Material | 1.1.0 | Official release 2026-05-06; AAR metadata minCompileSdk 35, minAGP 8.6.0. Style its official TV components with existing TV visual tokens. |
| Activity Compose | 1.12.2 | AAR metadata minCompileSdk 36, minAGP 8.9.1; fits proposed baseline. |
| Lifecycle Compose / ViewModel | 2.10.0 | `lifecycle-runtime-compose-android` AAR metadata minCompileSdk 35, minAGP 8.6.0. |
| Coroutines | 1.10.2 | Published Maven POM verified; stable conservative pin compatible with the selected Kotlin generation. |
| Kotlin Serialization JSON | 1.9.0 | Published JVM POM verified; core dependency uses Kotlin stdlib 2.2.0, consumable with Kotlin 2.3.21. |
| Optional JS repair engine spike | `org.mozilla:rhino:1.9.2` | Published 2026-10-27; pure Java core, official Android tests, CPU instruction watchdog; see mandatory compatibility gate below. |

The BOM does not version TV Material, Activity, or Lifecycle. Keep their pins explicit. Prefer regular Compose lazy layouts and focus APIs with TV Material cards/buttons; do not add obsolete TV lazy-layout APIs merely because a dependency is TV-branded. Manual constructor injection, direct OkHttp, Serialization and existing JSON persistence are sufficient for the first native implementation; Hilt/Retrofit/Room are not mandatory dependencies. App/core/feature directory grouping and module count remain the coordinator's design concern.

These are researched compatibility pins, not a successful build report. Gradle metadata resolution, D8/R8 and actual Android compilation remain gate-0 checks.

### Existing dynamic rules are two distinct capabilities

1. Automatic **signed declarative JSON profiles** already exist: `core/cmd/hongguotv/playback_profile.go:264-272` configures `playback-profile`, `.json`, product `hongguo-playback-profile`, a 256 KiB maximum and `loadNativeProfile`. `core/internal/playbackprofile/profile.go:189`, `:383`, `:410`, `:487` implement parsing, query/body construction and signing. Migrate this interpreter/signer to Kotlin. Normal playback should not need an embedded JS engine.
2. Optional **signed JavaScript repair** remains reachable and must retain parity: `core/cmd/hongguotv/playback_repair.go:58-74` configures `playback-repair/modules` plus `preference.json`. It loads the embedded/downloaded resolver and generic host byte primitives. Removing this repair feature because JSON profiles exist would reduce current functionality.
3. Both share signed control validation, atomic activation, replay protection and rollback in `core/internal/jsupdate`. Keep state ownership in `core/rules`, with network transport injected from `core/network`. Neither UI features nor playback JNI should verify/update rules independently.

### Proposed engine decision: Rhino first, validate before adopting

Use `org.mozilla:rhino:1.9.2` **core only** for the initial compatibility spike. The release is available on Maven Central and its `Context.class` bytecode target is Java 11. The official release tag includes Android integration tests, documents Android minSdk 26, and requires interpreted mode. This fits application minSdk 34 and avoids a second native ABI distribution, Kotlin metadata coupling and a new JS-specific JNI layer. Mozilla's repository had approximately 4,651 stars at inspection; popularity is supporting maintenance evidence, not a correctness test.

Verified APIs in the exact `Rhino1_9_2_Release` source:

- `Context.setInterpretedMode(true)` (`Context.java:2078`); Android must not attempt to load JVM-generated bytecode.
- `Context.initSafeStandardObjects()` (`:1132`, `:1238`) excludes Java package globals; combine with a deny-all `ClassShutter` (`:2180`). Do not initialize the shell/tools `Global`, JavaAdapter, filesystem loaders or arbitrary Java object wrappers.
- `Context.setInstructionObserverThreshold()` (`:2411`) plus a task-owned `ContextFactory.observeInstructionCount()` (`:2452`) checks a monotonic deadline/cancellation flag and throws a host termination `Error`. A Kotlin coroutine timeout by itself does not terminate a CPU-bound script loop.
- `Context.processMicrotasks()` (`:2523`) drains Promise jobs. Capture Promise fulfillment/rejection and require a completed result, rather than stringify a Promise object.
- The exact release initializes `Uint8Array`, `BigInt64Array`, and `BigInt` in `ScriptRuntime.java:269`, `:276`, `:292`.

Keep one mutex/serialized executor owner for an engine/context and call off the UI thread. Store deadline and cancellation state outside the script. Clear termination state before the next request. Return only script-native values/typed bytes to JS; never expose Kotlin classes, `Throwable` instances, reflection or native media/network objects through automatic Java wrapping.

Rhino has no per-context native heap quota equivalent to QuickJS memoryLimit. This is a documented tradeoff: script/source/body/output sizes and instruction deadline can be bounded; shared JVM heap allocation is not a hard process-isolation boundary. Existing Goja also has no explicit per-runtime memory cap in `runtime.go`. Gate-0 must measure cold/warm memory and CPU, stress oversized output and allocation, and avoid claiming stronger containment than implemented.

### QuickJS alternatives and why they are not drop-in choices

| Candidate | Verified capabilities | Cost / constraint |
|---|---|---|
| dokar3 QuickJS-KT v1.1.2 | Published 2026-12-03; explicit `evaluationTimeoutMillis`, `interruptEvaluation`, cancellation of infinite JS, memoryLimit/maxStackSize; sync and async bindings; Android/JVM tests supported | Current artifact depends on Kotlin stdlib 2.4.21 and Coroutines 1.11.0; source uses AGP 9.5.3 / compileSdk 37. About 163 stars. Kotlin 2.3 / AGP 8.13.2 compatibility must not be assumed; an upgrade or maintained source adaptation and native ABI packaging would be required. |
| QuickJS-KT v1.0.5 | Kotlin 2.3.20 generation | CPU interrupt support was introduced in v1.0.7 on 2026-07-23. v1.0.5 is not a safe replacement for existing infinite-loop cancellation. Later releases contain additional JNI lifetime, pending-job interruption and race fixes; do not choose an arbitrary old version to satisfy metadata. |
| Cash App Zipline 1.25.0 | Mature repository (~2,321 stars at inspection); tag itself pins Kotlin 2.3.0 / AGP 8.13.2. Public QuickJs exposes interruptHandler, memoryLimit, stack size. | Arbitrary six-primitive binding is not public in bare QuickJs: `initOutboundChannel` and `getInboundChannel` are internal. Zipline's public service path implies its K/JS bridge/compiler plugin or a custom native binding; this adds architecture for a small repair sandbox. Latest 1.28.0 uses Kotlin 2.4.20. |
| Raw upstream QuickJS / QuickJS-NG | Native header exposes `JS_SetInterruptHandler`, `JS_SetMemoryLimit`, `JS_SetMaxStackSize`, `JS_ExecutePendingJob` | A private Kotlin/JNI wrapper means more C ownership and ABI maintenance, conflicting with the simplification goal. Use only if an existing, verified binding or measured Rhino failure justifies it. |

Rhino spike failure is a **technical gate**, not permission to drop signed JS repair or switch to placeholders. If actual vectors/performance fail, select a demonstrated QuickJS binding/build combination, document its toolchain change, and rerun the same tests before product implementation depends on it. No engine has been executed or benchmarked in this research-only step.

### Host ABI that must survive the engine change

`core/internal/jsresolver/runtime.go` is the reference. Preserve capabilities, byte semantics and error classes rather than exposing high-level business operations to the script.

| Boundary | Current contract |
|---|---|
| API | Script evaluation returns API with `resolve(string JSON)`, `metadata()`, `selfTest(string JSON)`; version `2026.11.24.1`, protocol 1, `native_sm3` true. Load/metadata/self-test are not allowed to perform HTTP; current shared validation deadline defaults to 3 seconds (`jsupdate/manager.go:120-121`). |
| Primitives | `__resolverHost.hash`, `.cipher`, `.random`, `.gzip`, `.gunzip`, `.http`; no native signer/register/resolve helper. Hash algorithms are SM3, MD5, SHA256, SHA512. AES-128 CBC/CTR, explicit decrypt/padding, secure random up to 4,096 bytes. (`runtime.go:66-78`, `:262-365`) |
| Buffer | Existing bundle assumes Node Buffer. Supply a pinned mature Buffer-compatible implementation or a proven equivalent host; do not assume Uint8Array alone is sufficient. `source/buffer-compat.js:1-14` makes slice/subarray views, not copies, and defines in-place copy. Keep encodings, unsigned byte conversion and read/write endianness exact. |
| JS modules | Current generated artifact is a closed CommonJS factory bundle with its own local require; global require/process/filesystem loader are absent. `scripts/resolver_js_codegen/main.go:112-140` currently pulls indispensable source from `webos/service`; extract these sources and attribution into rules **before** deleting webOS. |
| IDs / JSON | IDs remain String; `source/exact-json.js:4-7` quotes integer tokens with 16+ digits without modifying quoted URLs/signatures/nested strings. Kotlin must not parse IDs via Double or rewrite signed URL bytes. |
| Request/output | Script max 1 MiB; input max 16 KiB; result max 256 KiB; 1–32 media options; main URL plus at most two distinct ordered backup URLs, HTTPS; output width/height/duration nonnegative, nonempty quality/codec, key <=128 bytes. (`runtime.go:37`, `:141-185`; `resolverwire/wire.go:6-52`) |
| Binary JSON | Go `[]byte` serializes as base64, not a JSON number array. In particular result `Option.Key` uses this representation. Go Option fields currently serialize with uppercase names (`URL`, `BackupURLs`, `Key`, `Codec`, `Width`, `Height`, `Quality`, `Duration`), because the struct has no field tags. Use an explicit ABI decoder; Kotlin Serialization's default ByteArray encoding/camel-case models are not equivalent. |
| HTTP budget | GET/POST only; <=24 requests per resolve; HTTPS fqnovel.com/snssdk.com boundary with no userinfo/fragment or non443 port; <=32 headers, <=4KiB each, no CR/LF, no Authorization/Set-Cookie; narrowly allowed playback cookies. Request body <=16KiB, response <=5MiB; each timeout 1–8,000ms. Redirects are not silently followed by host. (`runtime.go:367-425`; `http.go:13-50`) |
| Failure | Standard sanitized uppercase error code / lowercase stage; bad ABI/output/execution differs from cancellation/deadline/upstream errors. Never leak source/URL/credentials in failures. |

The resolver Promise chain itself sets a 30-second overall deadline and bounded provider group deadlines in `source/resolver.js:62`; the host's overall request deadline remains authoritative. Gzip/deflate byte streams can differ between implementations: compare the exact existing signed vector inputs and signed wire, not merely a successful round-trip decompress.

### Signed activation / rollback are part of functionality

- `jsupdate/manifest.go:50-100`: Ed25519 signature covers exact canonical payload bytes; strict schema with no unknown/trailing fields, schema/product/revision/freshness/size/SHA256/host_api/protocol allowlist. Preserve integer/string/boolean types and JSON escaping; do not verify a parsed-and-reserialized approximation of the signed bytes.
- `jsupdate/manager.go:144-182`: candidate load/metadata/self-test cannot make network calls; even a swallowed denied HTTP attempt rejects the candidate.
- `jsupdate/manager.go:207-234`: a successful real resolve marks candidate verified. Host ABI/execution faults can roll back; upstream business errors, caller validation errors, cancellation and deadlines must not quarantine a valid script. Do not silently replay the same request through a second algorithm.
- Keep JSON and JS products/channels/storage independently validated. Native app process restart must restore high-water/revision/active/verified/fallback state atomically.

### Required gate-0 executable evidence

1. Resolve selected versions from clean Gradle Wrapper build; assert resolved plugin/BOM versions and native ABI list. Run D8/R8 and lint rather than relying on metadata inspection alone.
2. Load the exact current generated resolver unchanged with Buffer compatibility; check metadata and all four independent V5 wire vectors. Check standard SM3 (`abc`), device TTDecrypt/SHA512 vectors and official signing vectors.
3. Differential fixture tests: current Goja vs Kotlin host/new engine on exact IDs/nested JSON/URLs, Buffer slice/subarray mutation and negative boundaries, binary base64, AES CBC padding rejection/CTR, gzip/gunzip bounds, ordered backup URLs, forbidden URL/headers/cookies and retry-after/fallback behavior.
4. Prove deadline/cancellation for infinite top-level load, metadata getter, self-test, resolve loop, endless Promise jobs, and blocked HTTP; cancellation must not poison a later valid call. Concurrent resolve/update/close must serialize without deadlock.
5. Port signed manager rejection/activation/restore/disable/replay/rollback/quarantine/storage-fault tests. Test attempted HTTP swallowed by candidate code and upstream business failures that must not cause rollback.
6. Measure equivalent cold load, self-test, 24KiB exact-JSON parse, V5 signing, options and first repair resolve on host plus target TV. Record memory and P50/P95 alongside the existing baseline. Normal Kotlin profile playback must not initialize JS on every call; keep watchdog enabled in measured production path.
7. Preserve optional JS repair UI/status/preference and automatic JSON profile UI/status across upgrade. A successful native JSON profile test alone is insufficient acceptance of the whole rules module.

## Files found

- `android/build.gradle`, `android/app/build.gradle` — existing plugin/SDK/JVM baseline.
- `core/internal/jsresolver/runtime.go`, `http.go`, `source/*.js`, `resolver.js` — current engine, capability, Buffer and Promise ABI.
- `core/internal/resolverwire/wire.go` — size/media/binary wire contracts.
- `core/internal/jsresolver/runtime_test.go`, `exact_json_test.go`, `performance_test.go`, `backup_urls_test.go` — existing vectors, infinite-loop cancellation, exact JSON and benchmark scenarios.
- `core/internal/jsupdate/{manifest,manager,restore,download}.go`, `manager_test.go`, `profile_test.go` — rule trust/activation/storage/concurrency/rollback contracts.
- `core/internal/playbackprofile/{profile,primitives_generated}.go`, `builtin.json` — native declarative profile capability.
- `core/cmd/hongguotv/playback_profile.go`, `playback_repair.go` — production automatic and optional repair wiring.
- `scripts/resolver_js_codegen/main.go` — closed resolver bundle currently imports sources from webOS; extraction must precede deletion.

## External primary references

Inspected on 2026-12-06. `web.run` queries/open returned empty output in this environment; the actual documentation and artifact metadata were fetched directly from their official HTTPS origins. No third-party tutorial informed these recommendations, and no downloaded binary/decompiled reference source was written into the repository.

- Android AGP 8.13 compatibility / Kotlin 2.3 support: https://developer.android.com/build/releases/agp-8-13-0-release-notes
- Android TV official release notes: https://developer.android.com/jetpack/androidx/releases/tv
- Kotlin plugin compatibility table: https://kotlinlang.org/docs/gradle-configure-project.html and https://raw.githubusercontent.com/JetBrains/kotlin-web-site/master/docs/topics/gradle/gradle-configure-project.md
- Compose compiler follows Kotlin: https://kotlinlang.org/docs/compose-compiler-migration-guide.html
- BOM POM: https://dl.google.com/dl/android/maven2/androidx/compose/compose-bom/2026.01.01/compose-bom-2026.01.01.pom
- TV Material metadata: https://dl.google.com/dl/android/maven2/androidx/tv/tv-material/1.1.0/tv-material-1.1.0.aar
- Compose UI metadata: https://dl.google.com/dl/android/maven2/androidx/compose/ui/ui-android/1.10.2/ui-android-1.10.2.aar
- Activity metadata: https://dl.google.com/dl/android/maven2/androidx/activity/activity-compose/1.12.2/activity-compose-1.12.2.aar
- Lifecycle metadata: https://dl.google.com/dl/android/maven2/androidx/lifecycle/lifecycle-runtime-compose-android/2.10.0/lifecycle-runtime-compose-android-2.10.0.aar
- Kotlin plugin POM: https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-gradle-plugin/2.3.21/kotlin-gradle-plugin-2.3.21.pom
- Rhino exact release/source/license: https://github.com/mozilla/rhino/releases/tag/Rhino1_9_2_Release ; https://github.com/mozilla/rhino/tree/Rhino1_9_2_Release ; https://raw.githubusercontent.com/mozilla/rhino/Rhino1_9_2_Release/LICENSE.txt
- Rhino Android restrictions: https://raw.githubusercontent.com/mozilla/rhino/Rhino1_9_2_Release/it-android/README.md
- Rhino published artifact: https://repo.maven.apache.org/maven2/org/mozilla/rhino/1.9.2/rhino-1.9.2.jar
- QuickJS-KT exact release: https://github.com/dokar3/quickjs-kt/releases/tag/v1.1.2 ; https://raw.githubusercontent.com/dokar3/quickjs-kt/v1.1.2/gradle/libs.versions.toml ; https://raw.githubusercontent.com/dokar3/quickjs-kt/v1.1.2/quickjs/src/commonMain/kotlin/com/dokar/quickjs/QuickJs.kt
- QuickJS-KT published POM: https://repo.maven.apache.org/maven2/io/github/dokar3/quickjs-kt-android/1.1.2/quickjs-kt-android-1.1.2.pom
- QuickJS-KT release history: https://api.github.com/repos/dokar3/quickjs-kt/releases?per_page=30
- Zipline 1.25.0 host API: https://raw.githubusercontent.com/cashapp/zipline/1.25.0/zipline/src/hostMain/kotlin/app/cash/zipline/QuickJs.kt and https://raw.githubusercontent.com/cashapp/zipline/1.25.0/gradle/libs.versions.toml
- QuickJS upstream: https://bellard.org/quickjs/quickjs.html ; native limits/jobs in https://raw.githubusercontent.com/quickjs-ng/quickjs/master/quickjs.h

## Related specs

- `.trellis/spec/backend/index.md` — existing generic index, mostly unfilled and not an established Kotlin convention.
- `.trellis/spec/backend/quality-guidelines.md` — template, no actual project-specific required commands yet.
- `.trellis/spec/guides/cross-layer-thinking-guide.md` — boundary decoding, single source of truth and explicit wire contracts.

## Caveats / Not Found

- This research is source/metadata verification only. No new engine, Gradle build or device benchmark was executed, and no implementation is implied complete.
- No exact Node Buffer polyfill has been proven with Rhino yet. That is an explicit gate-0 dependency, not permission to handwrite a partial substitute or alter the signed repair artifact silently.
- Rhino core is MPL-2.0 (with notices for included portions); QuickJS is MIT; QuickJS-KT/Zipline wrappers are Apache-2.0. Existing resolver contains GPL-3.0-only-derived portions (`resolver.js:2`, profile note) and their source/notice requirements survive a Kotlin translation. Preserve provenance/attribution and review the assembled notices rather than treating a new language as a license reset.
- No per-context Rhino heap isolation guarantee was found. Watchdog tests must cover busy microtasks as well as a plain loop. If containment/performance or semantic parity cannot be demonstrated, document a proven engine replacement and rerun all equivalent gates.
