# Automatic paging and nearest-edge focus

## 1. Scope / Trigger

Apply to search, categories, ranks, new series/calendar, library, actor works and player comments/replies. Preserve the TV page's content and remote path when replacing an old pager; removing a More button must not remove its continuation behavior.

## 2. Signatures

```kotlin
CatalogUiState.loaded(page: Page<Drama>, append: Boolean): CatalogUiState
CatalogListTail(page: CatalogUiState, list: LazyListState, tailKey: String,
    onMore: () -> Unit, lastContentKey: String? = page.items.lastOrNull()?.seriesId)
CatalogEmptyContinuation(page: CatalogUiState, onMore: () -> Unit)
CatalogBoundary.modifier(page: CatalogUiState, columns: Int, onMore: () -> Unit,
    allowBoundary: (String) -> Boolean = { true }): Modifier
PlayerViewModel.loadComments(more: Boolean = false)
PlayerViewModel.loadReplies(parent: DiscussionItem, more: Boolean = false)
```

Qualified lines describe existing methods, not extension declarations. Sources: [catalog state](../../../feature/src/main/kotlin/rocks/aston/hongguotv/feature/discover/DiscoveryState.kt), [paging helpers](../../../feature/src/main/kotlin/rocks/aston/hongguotv/feature/discover/CatalogPaging.kt), [discussion list](../../../feature/src/main/kotlin/rocks/aston/hongguotv/feature/player/PlayerDiscussion.kt), [player VM](../../../feature/src/main/kotlin/rocks/aston/hongguotv/feature/player/PlayerViewModel.kt). Endpoint cursor ownership follows [data and upgrade](data-and-upgrade.md); default focus scrolling follows [navigation and focus](navigation-and-focus.md).

## 3. Contracts

- No new visible More/Load more business action. A visible or approaching tail continues automatically; catalog list preload distance is `280` scaled dp. Empty successful pages with continuation also advance. Keep a stable tail/content anchor after removing an old button, and keep meaningful loaded counts, reply expansion, content states and recoverable errors.
- Request only the active page/query, after an initial successful load, with continuation available, no request in flight and no unresolved failure. Capture owner/query generation; obsolete results cannot append to a different tab, account or query. An error pauses automatic requests and exposes an explicit retry.
- `CatalogUiState.loaded` merges valid nonblank series IDs in original identity order, updating existing metadata without duplicating cards. Three consecutive responses adding no new visible identity stop `hasMore`, including empty, invalid-only and duplicate-only pages. A new identity resets the counter; a fresh query starts a new counter. Preserve the endpoint's typed cursor rather than inventing a numeric next page.
- `CatalogBoundary` consumes Down on the final loaded row while continuation exists, records the focused key/anchor/column and loads once. After append, move to that column in the next row, clamped to the final item of a short row. Keep focus on the anchor while waiting; abandon the pending move if the user leaves that key, its identity changes, loading fails or pagination ends. Nearest-edge relocation must not recenter already visible cards.
- Comments have one top-level request job; replies have one job and cursor per parent. The focused expanded thread's visible reply tail has priority over top-level comment continuation. Down at a continuable tail waits on its stable key, then focuses the first newly appended row of that same thread. Collapse cancels only that parent's reply request and hides its rows while retaining already loaded replies.
- Comment/reply results require the captured account/generation/discussion revision; replies also require the current parent job and expanded parent. Nonblank discussion IDs are deduplicated. An unchanged cursor terminates immediately; three consecutive pages with no new IDs terminate even when cursors keep changing. Track reply no-progress counts per parent, reset them with the discussion session, and never let a late collapsed/reopened request overwrite its replacement.

## 4. Validation & Error Matrix

| Condition | Required behavior |
| --- | --- |
| Visible tail with an eligible cursor | Load automatically without a new focusable More target |
| Empty/duplicate-only pages keep advancing cursors | Continue at most three consecutive no-progress responses, then stop |
| Comment/reply response repeats the request cursor | Clear that continuation immediately |
| Down at the final loaded grid row | Retain the anchor while loading, then use the same column in the next row |
| User moves focus or query/account changes during a request | Do not steal focus or append stale results |
| Page request fails | Preserve existing rows, stop automatic retry and offer a retry action |
| Reply thread collapses and reopens before old completion | Preserve unrelated jobs; reject the old parent completion |

## 5. Good / Base / Bad Cases

- Good: Down from search item17 in a five-column grid waits for append and focuses item22 with no intermediate button.
- Base: a calendar's first two pages contain no cards but valid new cursors; the third provides a card and resets no-progress counting.
- Bad: use item-count changes alone to spin requests forever, let a duplicate-only page reset the guard, or replace reply expansion with a More control.

## 6. Tests Required

- [DiscoveryStateTest](../../../feature/src/test/kotlin/rocks/aston/hongguotv/feature/discover/DiscoveryStateTest.kt): stable identity order/metadata, terminal state, three empty or duplicate/invalid-only pages, and reset after real progress/fresh query.
- [CatalogPagingTest](../../../feature/src/androidTest/kotlin/rocks/aston/hongguotv/feature/discover/CatalogPagingTest.kt): search/new-series final-row Down preserves its column, no More target exists, and advancing empty calendar pages reach content automatically.
- [PlayerDiscussionPaginationTest](../../../feature/src/test/kotlin/rocks/aston/hongguotv/feature/player/PlayerDiscussionPaginationTest.kt): seven cases cover comment/per-parent reply three-page limits after filtering/deduplication, counting an empty first page and resetting after a new ID, failed continuation without automatic retry or false no-progress counting, first-page retry cursor reset, reply retry retention, and stale source/account/panel isolation.
- [PlayerViewModelTest](../../../feature/src/test/kotlin/rocks/aston/hongguotv/feature/player/PlayerViewModelTest.kt) separately checks serialized reply requests, repeated-cursor termination and collapse/reopen stale results. [DiscussionListRowsTest](../../../feature/src/test/kotlin/rocks/aston/hongguotv/feature/player/DiscussionListRowsTest.kt) checks hidden versus retained reply rows.
- [ThemeFocusScrollTest](../../../feature/src/androidTest/kotlin/rocks/aston/hongguotv/feature/designsystem/ThemeFocusScrollTest.kt) checks actual list/grid relocation. Exercise the remaining affected tabs and comment/reply tail handoff with D-pad and real viewport evidence. This list defines required assertions; it does not declare that the current integration run passed.

## 7. Wrong vs Correct

Wrong: `if (page.nextCursor != null) loadMore()` on every composition, or keep adding a focusable More button to solve a missing tail anchor.

Correct: observe the visible stable tail, require loaded/hasMore/not-loading/no-failure state, serialize the VM request, preserve cursor ownership and stop on no progress. Record a boundary focus move only for the still-focused stable anchor.
