# Domain, durable data and direct upgrade

## 1. Scope / Trigger

Apply to repository/model signatures, wire mapping, account-scoped work, JSON/SharedPreferences changes and existing-install migration. Preserve the current schema until an independently verified conversion requires a change; a new storage framework is not a reason to discard compatible records.

## 2. Signatures

```kotlin
data class RequestContext(val ownerId: String, val accountRevision: Long)
data class MigrationReport(val complete: Boolean, val importedStores: Set<String>,
    val warnings: List<AppFailure> = emptyList())
SettingsRepository.update(change: PreferenceChange) // suspend
LegacyDataMigration.run(): MigrationReport // suspend
ChromiumPreferenceImporter.export(): ChromiumPreferenceImporter.Export // suspend
AppContainer.retryMigration() // suspend, serialized by initialization Mutex
SignedRuleVerifier.verify(envelope: RuleEnvelope, incoming: Boolean): RuleControl
```

`Export` contains `values`, `originsRead`, `complete`, `conflicts` and `byOrigin`. Sources: [models](../../../core/src/main/kotlin/rocks/aston/hongguotv/core/model/Foundation.kt), [migration](../../../core/src/main/kotlin/rocks/aston/hongguotv/core/data/migration/LegacyDataMigration.kt), [reader](../../../core/src/main/kotlin/rocks/aston/hongguotv/core/data/migration/ChromiumPreferenceImporter.kt), [container](../../../app/src/main/kotlin/rocks/aston/hongguotv/AppContainer.kt).

## 3. Contracts

- Domain IDs remain `String`; playback positions/durations are `Long` milliseconds. `RequestContext("", revision)` is guest. Capture context before work and compare the full context before publishing/committing; the same owner ID after logout/login may have another revision. UI gets typed models/`AppFailure`, not JSON, credentials, signed URLs or transport responses. Rethrow `CancellationException` unchanged.
- `PageCursor` belongs to its endpoint and `queryKey`; preserve missing vs zero/false/default values. Do not replace the per-endpoint cursor/signing profiles with a shared numeric page abstraction. Exact endpoint identities/defaults are maintained in [API contracts](../../../docs/native-api-migration.md).
- Keep `files/hongguo-tv/` and named SharedPreferences. `LibraryCodec` maps legacy `position`/`duration` **seconds** to domain milliseconds using decimal arithmetic (`1.001` → `1001`); other named epoch timestamps stay milliseconds. Preserve unknown JSON fields during updates. Cloud sequence is an exact unsigned 64-bit decimal JSON number; `LibraryStore` increments with `BigInteger`, validates positive value/≤64 bits and never routes it through `Double`/signed `Long`.
- `AtomicJsonStore` serializes writers per canonical data directory. Membership/progress/outbox/tombstone updates share one validated atomic file commit. Progress/favorite can acknowledge local commit plus durable pending sync; likes, reservations and publications require upstream confirmation. Partial pulls cannot erase local rows/pending work. Watch-statistics dates use the device-local calendar, independently of the Beijing player clock.
- Historical cloud library durations may exceed 86400 seconds: the old cloud adapter converted upstream milliseconds to disk seconds without a duration cap. Read these finite nonnegative durations in place with exact decimal seconds-to-milliseconds conversion, including pending entries. Do not apply the local progress-write limit to historical duration reads, divide disk values by 1000 again, delete rows or rewrite files on read. Keep native write validation unchanged.
- Search normalization must work on both JVM and Android ICU. Use the portable regex `[\p{Z}\s\u0085]+` (Kotlin `Regex("[\\p{Z}\\s\\u0085]+")`), split/filter empty/join with one ASCII space; do not use the JDK-only inline `(?U)` flag. Keep existing length/control/surrogate validation, order, deduplication and ten-item history limit. Reading valid `search-history.json` must not rewrite its bytes; writes preserve unknown fields and unrelated old queries. Phone search uses the same whitespace class.
- `LegacyDataMigration.run` inventories guest files, every valid numeric account library/notification directory, statistics hashes and separately validated rule artifacts. Existing JSON stays in place. Marker `native-migration.json` records `{version:1,complete,stores,pending}`; validation failure preserves originals and leaves complete false. A marker is not evidence of field-by-field upgrade acceptance.
- Startup must distinguish an operation's own deadline from cancellation of the Activity/caller. Convert a local rule-load timeout to a typed rule failure; an active startup owner reports a retryable timeout instead of retaining `loading=true`. Parent timeout/cancellation continues unchanged. Rhino initialization keeps a real CPU watchdog and all signature vectors, with a 15-second validation budget and 1-second outer scheduling margin for TV hardware; native profile loading remains 3 seconds and resolve/network limits stay unchanged. Never disable validation or mark migration complete to escape a timeout.
- Signed-rule restoration cannot depend on optional platform `KeyFactory`/`Signature` Ed25519 services: the API34 device lacked them and rejected a valid old profile. [SignedRuleVerifier](../../../core/src/main/kotlin/rocks/aston/hongguotv/core/rules/SignedRuleVerifier.kt) uses the already-included BC lightweight `Ed25519Signer` with the pinned raw 32-byte public key and exact decoded payload/signature bytes; do not rotate the trust key, reserialize before verification, skip verification or register a global provider as a migration workaround. Preserve canonical payload/schema/product/URL/size/hash checks, incoming freshness and existing stored-control restoration semantics. [RuleArtifactManager](../../../core/src/main/kotlin/rocks/aston/hongguotv/core/rules/RuleArtifactManager.kt) keeps the control revision high-water mark across rollback; changing the crypto backend cannot reset it or permit revision conflicts/replay.
- Chromium reader is upgrade-only, invisible and runs no application bundle. Allow origins only `http://127.0.0.1:<1..65535>` or `http://localhost:<1..65535>`. Block network/navigation, file/content access and windows; load the in-memory page with the **exact base origin**. Only export `hongguo.account.phoneCountryCode`, `hongguo.lastAutoRecommendationSeries` and `hongguo-notification-seen:<1..32 decimal digits>` (values ≤65536 chars). Existing LocalStorage with no discovered origins is pending, not success.
- Across origins, union notification popup-seen flags within their numeric owner namespace; keep them separate from inbox read flags. Archive every exported source in `web-preferences.json.imported_origins`. Conflicting scalar values are not “newest” merely because their origin sorts last. Import a nonconflicting validated scalar only when its native key is absent; existing native choices remain authoritative.
- Unresolved scalar conflicts leave `WEB_STORAGE_CONFLICT` and complete false, while [MigrationPresentation](../../../app/src/main/kotlin/rocks/aston/hongguotv/MigrationPresentation.kt) keeps ordinary use uninterrupted. `WEB_STORAGE_PENDING`, invalid stores and other failures remain actionable. Durable native `phoneCountryCode`/`lastAutoRecommendationSeries` changes trigger a container-scope retry only after startup is ready and the report remains incomplete; use normal country choice/actual automatic playback, never a technical “choose origin” UI or a fake complete marker.

## 4. Validation & Error Matrix

| Condition | Required behavior |
| --- | --- |
| Captured context differs from current context | `SESSION_CHANGED` or discard stale presentation; do not write replacement owner |
| Invalid/malformed account, library or escaping storage path | Typed storage/input failure; original bytes remain, not an empty guest/library |
| Outbox sequence overflow or capacity exhausted | Reject the entire local mutation; no optimistic favorite survives the failed commit |
| Android lacks a platform Ed25519 JCA service | Verify with existing BC lightweight implementation; a valid stored envelope still restores without rewriting source |
| Tampered/noncanonical signed control or invalid artifact hash | Reject with the existing rule validation policy; never bypass trust to complete migration |
| Expired signed control | Incoming control is rejected; stored restoration retains its existing `incoming=false` signature/schema policy, without lowering high-water revision |
| Unicode separators/NEL in old or new search text | Normalize identically on Android/JVM; valid old queries and unknown fields remain intact |
| Existing browser directory, zero origins or failed origin read | `WEB_STORAGE_PENDING`, complete false; retain source for retry |
| Scalar differs across origins and native key absent | Archive candidates; `WEB_STORAGE_CONFLICT`, complete false; no arbitrary import |
| Native scalar is present | Preserve it; historical scalar conflict does not override the choice |
| Source data invalid or unread | Actionable recovery, not suppressed as a harmless scalar conflict |

## 5. Good / Base / Bad Cases

- Good: same-package/same-certificate install-over preserves UID/first-install time, guest and inactive account bytes, including `18446744073709550000` and `1.001` seconds; normal native choices settle ambiguous browser scalars.
- Base: no old browser directory; export completes with no values and JSON validates in place.
- Bad: silently coerce uint64 to floating point, migrate only the active account, clear malformed stores, or mark complete after reading zero discovered origins from existing storage.
- Runtime case: a JDK-accepted regex or JCA service does not prove Android compatibility. The same old history and independently signed envelope must read on API34 without source reset or trust changes.

## 6. Tests Required

- [LibraryStoreTest](../../../core/src/test/kotlin/rocks/aston/hongguotv/core/data/library/LibraryStoreTest.kt): one-millisecond decimal conversion, offline restart, owner switch, large libraries, exact unsigned sequence and all-or-nothing full outbox.
- [AccountDiskTest](../../../core/src/test/kotlin/rocks/aston/hongguotv/core/data/account/AccountDiskTest.kt) and [AtomicJsonStoreTest](../../../core/src/test/kotlin/rocks/aston/hongguotv/core/data/storage/AtomicJsonStoreTest.kt): exact credentials/schema round-trip, invalid input retained, independent writers and interruption before atomic commit.
- [ChromiumPreferenceImporterTest](../../../core/src/androidTest/kotlin/rocks/aston/hongguotv/core/data/migration/ChromiumPreferenceImporterTest.kt): actual Android exact-origin reader, allowlist values intact, arbitrary secret excluded, no business bundle/network. This single-origin test does not prove discovery across a production upgrade.
- [MigrationPresentationTest](../../../app/src/test/kotlin/rocks/aston/hongguotv/MigrationPresentationTest.kt): ambiguity remains incomplete without interrupting use; unread/corrupt data still requires attention.
- [NativeSettingsRepositoryTest](../../../core/src/androidTest/kotlin/rocks/aston/hongguotv/core/data/settings/NativeSettingsRepositoryTest.kt): valid two-query legacy history reads byte-for-byte unchanged; ASCII/NEL/Unicode separator search writes, restarts and deduplicates while retaining old queries and an unknown field.
- [RuleTrustAndroidTest](../../../core/src/androidTest/kotlin/rocks/aston/hongguotv/core/rules/RuleTrustAndroidTest.kt): independently signed control verifies on Android, tampered payload/signature and expired incoming control reject, stored expiry policy is unchanged, and old signed state with null quarantine restores without network/source rewriting. [RuleTrustTest](../../../core/src/test/kotlin/rocks/aston/hongguotv/core/rules/RuleTrustTest.kt) additionally checks canonical bytes and rollback retaining the high-water revision; its independent JDK signer is test-only, not a production provider requirement.
- Direct production install-over must separately verify multi-origin discovery, all-account/outbox bytes, nondefault settings, old progress/statistics, idempotent restart and ordinary-action retry. Record synthetic vs real-account coverage in [validation](../../../docs/native-validation.md); no real-session/SMS/MFA/remote-write claim from offline fixtures.

## 7. Wrong vs Correct

Wrong: `(jsonSeconds.toDouble() * 1000).toLong()` or `sequence.toDouble() + 1` can lose persisted precision.

Correct: use `LibraryCodec`'s decimal seconds adapter and `LibraryStore`'s checked `BigInteger` sequence operation, preserving original schema fields.

Wrong: pick `origins.sorted().last()` as the current country and set marker complete.

Correct: retain `byOrigin`, import only unambiguous missing scalars, and let already-persisted normal native preferences settle a conflict through `retryMigration`.

Wrong: treat absent platform Ed25519 support as an invalid old signature, or erase history after Android rejects `(?U)`.

Correct: verify exact bytes with the existing BC lightweight signer and normalize search with the portable whitespace class; preserve old files, fields and trust/freshness/high-water policies.
