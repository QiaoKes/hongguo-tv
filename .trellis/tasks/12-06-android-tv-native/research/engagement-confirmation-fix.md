# Engagement confirmation and catalog ID correction

- Date: 2026-12-07
- Scope: `core/data/catalog` discussion like/unlike/delete confirmation and the parent-assigned catalog ID guard correction.
- Baseline: read-only `git show dbe3517:<path>`; no Gradle, ADB, device MCP or upstream writes were run by this worker.

## Source findings

- `dbe3517:core/cmd/hongguotv/passport_client.go:375–397` (`cloudJSONBody`) requires the top-level `code` field to exist and stringify exactly to `0`. HTTP 200 alone does not confirm a mutation. It also rejects a nonempty, nonzero `passportErrorCode`.
- `dbe3517:core/cmd/hongguotv/passport_client.go:275–284` (`passportErrorCode`) gives `data.error_code` precedence and falls back to top-level `error_code` only when the nested key is absent.
- `dbe3517:core/cmd/hongguotv/player_actions.go:104–109` dispatches discussion actions through that strict cloud helper before accepting comment-like/comment-delete success.
- Current `CatalogRequests.post` deliberately uses a shared read envelope that permits a missing top-level code. It already preserves nested business/authentication errors and account fencing. Tightening it globally would change unrelated reads.
- `dbe3517:core/cmd/hongguotv/hongguo_client.go:1393–1396` defines `^[0-9]{1,32}$`. The catalog helper had drifted to 30 characters and `Char.isDigit`, accepting Unicode digits. The parent explicitly required retaining the current all-zero rejection.

## Changes

- `core/src/main/kotlin/rocks/aston/hongguotv/core/data/catalog/NativeEngagementRepository.kt:73`: route only `setDiscussionLike` and `deleteDiscussion` through a private `confirmed` helper. It sends one `remote.post`, preserves the existing nested-error/fence path, requires explicit numeric/string `0`, applies the baseline top-level `error_code` fallback, then returns `SERVER_CONFIRMED`. No retry, read-envelope, publishing, request body or endpoint change.
- `core/src/main/kotlin/rocks/aston/hongguotv/core/data/catalog/CatalogJson.kt:19`: accept 1–32 ASCII decimal digits, retaining non-all-zero validation.
- `core/src/test/kotlin/rocks/aston/hongguotv/core/data/catalog/NativeEngagementRepositoryTest.kt`: new mutation confirmation suite, exercising like, unlike and delete for every mutation vector.
- `core/src/test/kotlin/rocks/aston/hongguotv/core/data/catalog/CatalogMappingTest.kt:14`: add ID boundary, preservation and rejection vectors through both `requireId` and catalog row mapping.

## Exact JVM classes for the parent validation run

- `rocks.aston.hongguotv.core.data.catalog.NativeEngagementRepositoryTest`
  - `mutationsRejectMissingNullAndMalformedSuccessCodes`: missing/null/empty/object/array codes.
  - `mutationsRejectBooleanAndNonzeroCodes`: true/false and numeric/string nonzero codes.
  - `mutationsPreserveNestedBusinessAndAuthenticationFailures`: nested rejection stays BUSINESS/LOGIN_REQUIRED with its safe code.
  - `mutationsRejectTopLevelErrorWhenNestedErrorIsAbsent`: baseline top-level error fallback.
  - `mutationsConfirmExplicitNumericOrStringZeroWithOneRequest`: explicit numeric/string zero, no required data object for these POSTs, nested-zero precedence, owner receipt, unchanged request identity/action, exactly one request.
  - `discussionReadStillAcceptsAnEnvelopeWithoutCode`: protects unchanged permissive read behavior.
- `rocks.aston.hongguotv.core.data.catalog.CatalogMappingTest`
  - `catalogIdsPreserve31And32AsciiDigitsWithoutNumericConversion`: 31-digit and leading-zero 32-digit IDs survive mapping exactly.
  - `catalogIdsReject33DigitsUnicodeAndAllZero`: 33 digits, fullwidth/Arabic-Indic/mixed Unicode digits, empty and all-zero IDs fail input validation and do not become catalog rows.

The rejection harness queues a second successful response; an accidental retry would produce a false success and fail the test. Every rejection also asserts one request.

## Validation performed and pending

- Passed: `git diff --check --no-index /dev/null <file>` for all four Kotlin files, including untracked files.
- Passed: Python JSON decoding of all 15 fixed triple-quoted literals in the new engagement test; the interpolated code vector uses an explicit true/false/9/string-9 list.
- Passed: static structure checks found two private-helper callers, one helper POST and no retry loop in this repository.
- Reviewed: changed source/test line ranges and baseline source anchors above.
- Pending: Kotlin compilation, the two JVM test classes and integrated lint/tests. The main chat owns all Gradle execution. Static checks are not executable JVM or live-account evidence.

Worker edits are complete and frozen after this handoff. No commits or other source files were changed by this worker.
