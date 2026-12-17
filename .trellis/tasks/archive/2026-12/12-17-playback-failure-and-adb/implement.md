# Implementation Plan

1. Inspect current player failure and completion tests and the playback diagnostics contract.
2. Change automatic failure handling so it records the failure and stops, without recursive next-episode selection.
3. Add or update tests covering automatic failure stop and successful EOF continuation.
4. Authorize the connected phone, collect ADB package/logcat/network evidence, and save a sanitized research note.
5. Run focused feature tests, then the required Gradle unit tests and lint checks.
6. Review the diff for compatibility with existing uncommitted work before commit.
