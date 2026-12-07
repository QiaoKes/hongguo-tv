# Android TV visual parity review

Date: 2026-12-07. Reviewer: `review_visual_parity`; account/settings/statistics second read: `account_settings_visual`.

This is a source-based review of the native implementation during integration, against the reachable TV UI at `v2@dbe3517`. It is not a screenshot or device acceptance pass. No product files, assets, Gradle tasks or device UI were changed by these reviewers. Owners started addressing findings after the initial review; the anchors below identify the reviewed implementation and are not proof that a subsequent fix has passed visual acceptance. Player controls are excluded because their owner is already restoring them independently.

## Coordinate baseline

- Existing measured TV emulator baseline is 1920×1080, density 320, CSS/native viewport 960×540. `core/designsystem/Theme.kt:42-50` documents this mapping, and `tvDp`/`tvSp` currently use scale 1. CSS px therefore correspond to dp for this measured setup; a claim of parity cannot excuse a structural difference by dividing all old CSS values by two.
- Media queries use the viewport, not physical screenshot pixels. At 960×540 the old `app.css:856-876` compact rules apply; actor and following grids also apply their `max-width:1080px` four-column rules. `watch-statistics.css:116-130` supplies the compact statistics layout.
- Capture resolution **and density** for both acceptance sizes; preserve the same effective viewport when comparing. Focus-visible changes may be deliberate TV improvements, but rearranging the baseline page or dropping visible data is outside the stated migration goal.

## Findings and handoff

All findings below prevent claiming visual equivalence until the corresponding scene is compared after the fix. P1 denotes a page/container/grid/content structure change; P2 denotes prominent styling, sizing or reflow differences.

### V1 — P1: official rank loses its left sub-navigation

Old evidence: `core/cmd/hongguotv/ui/app.css:644-678,867-870`. The heading has title/tabs/actions on one line; the content has a 140px vertical sub-navigation at the measured compact viewport, an 18px gap and a separate right list. A compact rank row uses columns `34px 98px minmax(0,1fr) 82px`; title is 19px, metadata/intro 13px, with distinct top-three rank colors.

Reviewed native: `feature/.../discover/DiscoveryRoute.kt:34-64,110-128`. Rank kinds and children are separate horizontal chip rows above a full-width list. The list uses a 44dp rank column, 24sp title and two generic action buttons, without the original left column. This is a different page composition rather than remote optimization.

Handoff: discovery/detail owner received the anchors. Restore the old heading/left-subnav/right-list shape and compact row metrics while retaining the current query and return-focus logic.

### V2 — P1: search discovery and suggestion layouts are materially different

Old evidence: `app.css:500-524,546-562,569-574,873-876`; `index.html` search section. At 960px the heading is above the search form; the input is 260px with 48px height. Suggestions are an anchored overlay below that input, with image/icon, name, metadata and kind. Hot-board items wrap into two equal columns and include a right-side score; guesses wrap as compact 34px items.

Reviewed native: `SearchRoute.kt:51-120`. The input expands to the remaining form width, suggestions are a full-width `LazyColumn` inserted into the main flow, and each suggestion is one text button. Hot-board entries are in a single horizontally scrolling `Row` and omit the score; guesses also scroll as one row. These choices change visible information, grid density and the relative location of catalog results.

Handoff: discovery/detail owner is fixing the two-column hot board and score. The input/suggestion overlay and compact guess presentation also need comparison and restoration. Keep the existing stable-bookmark and foreground lease fixes.

### V3 — P1: shared poster cards change proportions and text hierarchy; context-specific grids collapse together

Old evidence: `app.css:632-636,689-697,720-729,848-854,863-866,1141-1146,1211`.

- Search/new/library posters use a 2:3 image and a single-line 15px bold title. Search and new use 12px metadata; library uses 13px metadata plus a separate 12px time line and progress below the copy.
- New-show episode badge is at the image bottom-right; score is below metadata rather than at the image top-right.
- Actor works have six columns normally and four at 960px, with a single-line 14px title. Related items have five columns normally and four at 960px. Following items use a different card and also four columns at 960px.

Reviewed native: `core/.../designsystem/Components.kt:145-172,188-201`; `Theme.kt:36`; `DetailRoute.kt:76,196`; `LibraryRoutes.kt:98-106`. The shared poster has ratio `.7`, a fixed two-line 17sp title, image-top score and a full-width image-bottom metadata strip. The shared grid is five columns below 1400 for every caller, including actor/related/following. Library progress is inside the poster rather than below the copy.

Handoff: designsystem owner received the complete style/grid anchors. Add explicit per-context presentation/column parameters where needed instead of one global card replacing all old variants; discovery and library owners must select the correct variants.

### V4 — P1: detail and actor modal composition no longer matches

Old evidence: `app.css:767-835,837-854,972-987`; `index.html:631-657`. Normal detail is `92vw`, max1080px, max88vh, with `#202126` surface, 1px border and 18px corners. Cover, title/meta/intro and right-aligned follow/favorite icon actions share one header. Close is a compact × control. Tabs use a 3px pink underline and 19px text. All cast is a four-column avatar grid. Seasons are horizontal rows with a 58×82 cover (40×56 in drawer), copy and status/action. Actor works preserve a circular 52px avatar and their own grid.

Reviewed native: `app/AppRoot.kt` overlay sizing (`.88f` width, `.9f` height); `DetailRoute.kt:53-76,82-107,145-175,186-196`. The modal is a flat `#111217` column; title/close occupy a new separate full-width row above a second cover/metadata/actions row. Tabs are pills, all-cast is a single-column list, seasons omit cover art and use a text column with an action below, and avatars are not clipped circular. The normal modal shape/background/dimensions differ as well. Generic 44dp buttons also replace the original 38px episode cells (`app.css:831-835`).

Handoff: discovery/detail owner received both the cast/actor findings and the remaining header/tabs/seasons findings. Root owns final overlay dimensions and frame. Preserve modal identity, actor origin and cached tab/scroll restoration while restoring visual structure.

### V5 — P1: following, reservations and notifications are rendered as generic library pages

Old evidence: `index.html:230-260`; `app.css:1081-1128,1210-1214`; `app.js:2723-2754,7827-7855`.

- Following heading contains three adjacent underlined tabs: updates, following and reservations, with refresh at right. At 960px following is a four-column grid with bordered `#1d1e27` cards, fixed 220px poster and distinct status text.
- Reservations uses publication rows: 86×120 cover, title/meta/intro/schedule, then a pink reservation/play action. It is not a poster grid.
- Update reminders retain the following tabs/header and display full horizontal cards with cover, title, metadata, intro, heat, message, timestamp and a separate detail action. Unread is a pink border with `#24202a` background. The compact cover is 98×132.

Reviewed native: `LibraryRoutes.kt:60-106,124-140`. Following and reservations use the same generic poster grid as local history, with extra manage/clear controls rather than the baseline heading. Notifications are a separate page with a generic title button and message only; no poster, metadata, time, heat, full-row unread surface or separate detail control is rendered. The existing data models carry the omitted fields; they are not a reason to reduce the UI.

Handoff: library/account/settings owner received all HTML/CSS/JS anchors. Restore each page variant and the shared following tabs, preserving deep pagination, context fences and deletion focus fixes.

### V6 — P2: favorites/likes and history controls lose their original hierarchy

Old evidence: `index.html:265-297`; `app.css:699-735`. Favorites/likes are underlined title-line tabs (20px, 43px minimum height); history completion filters are 46px bordered rectangular controls with 18px text. The loaded count is a separate line before the grid. History empty state includes its icon, dedicated heading and explanatory copy.

Reviewed native: `LibraryRoutes.kt:60-106`. Tabs and history filters use the same generic pill appearance, tabs move below the title/header, count becomes the header subtitle, and empty state is only generic empty text plus a button. Likes' episode badge moves from an overlay on the poster to a text line below it.

Handoff: library owner has these anchors; designsystem owner is handling poster variants. Use the baseline title-line tabs/filter style and scene-specific empty copy rather than changing every chip globally.

### V7 — P1: account layout, input chrome and initial form visibility differ

Old evidence: `app.css:878,881-882,903`; `index.html:336`; `app.js:4229,4235-4236,4290`. Page horizontal padding is 2.3rem (36.8px at the inherited 16px root), two cards share width 1:1, cards have 32px padding, `#181820` surface and `#30303a` border. Inputs use dark dedicated field chrome with 2px border and left-aligned content. The card contains a phone-login heading; verification input and login action follow the old code/App-code state; unavailable QR hides the whole method switch.

Reviewed native: `AccountRoute.kt:65,68,93,110-122,141`. Page padding is 28dp, cards have 1.3:1 weights, 24dp padding, surface `#111217` and no border. Phone/code fields use ordinary buttons; the card heading is omitted and verification/login controls always occupy space. A single phone method chip remains when QR is unavailable.

Handoff: account owner received exact anchors. Restore local account card/field components and state-dependent visibility without changing the current cancellation and focus contracts.

### V8 — P1: statistics keeps values but omits the baseline visualization

Old evidence: `index.html:298-317`; `watch-statistics.css:16-62,73-100,116-134`. Separate trend/preference panels have backgrounds; trend has a unit/vertical axis, three grid lines, muted versus selected bars, values above bars, weekday plus date labels and selected-day information. Preferences have progress tracks and a two-column genre grid at 960px. Today's summary has its own background and date. In the measured 960×540 viewport the trend is 125px tall and its bar/axis region is 82px.

Reviewed native: `LibraryRoutes.kt:164-200`. Summary surfaces are all identical and omit today's date. Trend is a fixed 180dp row of pink bars plus generic date buttons, without axis, grids, weekday, value labels or selected colors. Preferences are only a text/value list, without tracks or genre grid. This is a simplified replacement rather than the original visualization.

Handoff: library owner received standalone CSS anchors. The old analysis flow itself is vertical (`watch-statistics.css:22`); do not introduce a new two-panel horizontal layout while fixing it.

### V9 — P2: settings cards and choice rows use a different reflow rule

Old evidence: `app.css:878-885`. Cards retain the same 32px padding, border and `#181820` surface as account cards. Choice rows use flex-wrap based on measured available width; short five-option groups may fit on one line.

Reviewed native: `SettingsRoute.kt:119,128`. Cards use 24dp padding/no border/`#111217`, and `chunked(3)` forces every group into batches of three regardless of width, changing visible row count and scroll density for startup, danmaku sizing and other groups.

Handoff: settings owner received the anchors. Use width-based FlowRow wrapping and the original card treatment; keep selected/focused distinctions and option semantics intact.

### V10 — P2: announcements change from inline unread content into another modal

Old evidence: `core/cmd/hongguotv/ui/announcements.js:116-138`. Unread announcements render title, summary, body and actions inline in settings. When there are no unread items the whole card is hidden.

Reviewed native: `SettingsRoute.kt:43-46,100`. An announcements card is always added, showing a title-button list and extra refresh action; the body moves into a separate modal. Empty announcements therefore consume space and the reading layout/path differs.

Handoff: settings owner received the anchors. Restore inline unread content and hide empty state without losing the existing mark-read logic.

### V11 — P2: account keypad/QR and danmaku font preview are reduced

Old evidence: `app.css:892,926-936,1223`; `app.js:10292`. Keypad is 780px wide with a 270px assisted-entry region and 240px QR; value field has a centered dark frame and character spacing. QR-login has a 280px white frame. Font preview uses the real danmaku content, emoji and 128 likes inside an 88px bordered preview surface.

Reviewed native: `AccountRoute.kt:100,179,189-191,204`; `SettingsRoute.kt:72`. Account modals share 650dp width, assisted entry/QR are 210/190dp, the value is plain pink text, QR-login is a 240dp image, and the danmaku sample is a normal text line with no emoji/likes or preview frame.

Handoff: account/settings owner received the anchors. Restore per-modal dimensions and the real native danmaku renderer for preview; size choices remain usable with a remote.

### V12 — P2: calendar date strip and radar compact handling are redesigned

Old evidence: `app.css:748-755,1186-1206`; `app.js:7757-7765`; `index.html:175-203`. Calendar days are two-line 88px-wide/70px-high cards, showing relative day/date. Radar preserves explicit table columns, a minimum 860px row width and horizontal scrolling below 1200px instead of squeezing numeric columns into available width.

Reviewed native: `DiscoveryRoute.kt:66-68,213-229`. Dates are ordinary one-line chips. Radar row/header children share all remaining space via weights at 960px, without the minimum-width horizontal table wrapper, and values can wrap onto two lines. This changes both hierarchy and legibility in the measured TV viewport.

Handoff: discovery/detail owner should compare these two scenes after the larger rank/search fixes. Preserve all values and the original horizontal table behavior while retaining remote-friendly scrolling/focus.

### V13 — P2: native workspaces start much higher than the baseline

Old evidence: `app.css:500,642,864,874`. Search and workspaces reserve a 72px top-bar area; content then begins with 12px top padding (84px total), with compact 22px horizontal padding. Account/settings add their own card/page rules within that workspace. The shared `page-context` is hidden in workspace modes, but the reserved area is not removed (`app.css:74-75`).

Reviewed native: `SearchRoute.kt:51`, `DiscoveryRoute.kt:34`, `LibraryRoutes.kt:60,124`; the root renders these directly in its content box without a 72dp top-bar region. Their first content starts at 24/28dp. This shifts every non-player page upward by roughly 56–60dp at the measured density.

Handoff: root owns the shared workspace frame. Choose one consistent baseline-preserving frame and coordinate owner page padding, so adding top offset does not get applied twice. Verify actual rendered baseline before final spacing signoff; this review has not captured another device screenshot.

## Acceptance required after owner fixes

For each changed scene, record baseline/native screenshots at equal viewport and density, with the same data/state when practical. Cover history/favorites/likes/following/reservations/reminders, initial phone and verification login, QR/keypad, settings populated/empty announcements, statistics nonempty/empty, official rank/radar, search suggestions/hotboard, calendar, normal detail/drawer/all-cast/seasons/actor works. Record focus-visible frames separately from unfocused style. Run the existing focus/lifecycle/unit regressions centrally so restoring visuals does not undo the behavior fixes.

No finding in this document is marked fixed merely because an owner accepted it. The root integration session owns screenshot comparison and final passed/failed/pending evidence.
