# Research: business protocols, persistence and Kotlin contracts

- Query: Inventory current Android TV business behavior, upstream protocol/signing/authentication, persistence and migration constraints; propose minimum logical contracts and parallel ownership.
- Scope: internal repository evidence only; no account calls or upstream mutations were made.
- Date: 2026-12-06
- Baseline: current `v2` checkout, initial commit `dbe3517` (as reported by root); no `.codegraph/` directory.

## Findings

### 1. Existing business surface is larger than seven feature folders

`core/cmd/hongguotv/main.go:116` registers the embedded core HTTP surface. Current UI calls paged app feeds, categories, rank selectors, publication calendar, reservations, search and suggestions/discovery/history, actor works, series/season detail, follow/unfollow, local/cloud history/favorites/per-episode likes, notifications, comments/replies/danmaku and their mutations, playback engagement/diagnostics/rules/custom device, account SMS/MFA/QR login, watch statistics, phone-assisted input and reusable phone search.

Reachability evidence, rather than just registered endpoints:

| Capability | Existing Android TV UI call anchor | Backend owner |
| --- | --- | --- |
| Category + paged search | `ui/app.js:685` | `hongguo_client.go`, `lists.go`, `search_web.go` |
| Rank/new/calendar/reservations/recommend | `ui/app.js:703` | `lists.go` |
| Comments and replies | `ui/app.js:716`, `ui/app.js:872` | `discussion.go`, `player_actions.go` |
| Comment/reply/danmaku writes, delete, comment like | `ui/app.js:784` | `player_actions.go` |
| Danmaku read | `ui/app.js:1035` | `discussion.go` |
| Follow and notifications | `ui/app.js:723`, `ui/app.js:2805`, `ui/app.js:3944` | `follow.go`, `notifications.go` |
| Same-IP season selector / next season | `ui/app.js:5094`, `ui/app.js:5171`, `ui/app.js:8217` | `series_seasons.go`, `seasons.go`, `related_seasons.go` |
| Actor works | `ui/app.js:7364` | `hongguo_client.go` |
| Ranking radar | `ui/app.js:7538` | `radar.go` |
| Reservation toggle | `ui/app.js:7695` | `lists.go` |
| Watch statistics | `ui/app.js:9322` | `watch_statistics.go` |
| LAN scanned numeric/text input | `ui/app.js:9703` | `number_input.go` |
| Reusable phone search (explicitly Android/webOS) | `ui/app.js:9732` | `phone_search.go` |
| Search discovery/history | `ui/app.js:9746`, `ui/app.js:9753` | `search_discovery.go`, `search_history.go` |
| Current-video engagement | `ui/app.js:9818` | `engagement.go` |

All UI paths above are relative to `core/cmd/hongguotv/`. Some actions have login/device/content gates; these are requirements to preserve, not removed features. `ui/app.js:787` gates discussion writes on login; there is no Android-wide removal there.

Do NOT treat compatibility HTTP aliases as new functionality. `/api/v1/Category`, `/api/v1/Rank`, `/api/v1/Search`, `/api/v1/SeriesDetail`, `/api/v1/PlayInfo` are spelling aliases; current UI uses paged `/lists/rank` and `/lists/search`. The old web HTML rank adapter is not justification for adding an additional native rank mode. Desktop mini-player, volume widget (hidden for Android at `ui/app.js:3059`), Windows WASM and webOS audio are outside Android parity. The native player UI volume remains controlled by the TV/system. Additional UI-research cross-check: apps and standalone support pages are explicitly blocked at `ui/app.js:8659` and absent from sidebar; do not restore them. Support diagnostic QR is still reachable (`ui/app.js:9625`). Android playback command drawer is explicitly disabled at `ui/app.js:1160`; Menu routes to existing inline controls instead. Persisted old menu-hint or recommended-app values are not a reason to reintroduce retired UI.

### 2. Stable models and invariants

- `hongguo_client.go:26` declares `Drama`; all IDs remain strings because upstream IDs have 19 digits. Fields include series identity/title/covers/intro/score/play count/episode count/accessibility/VIDs/tags/rank/heat/favorite and like text/statuses/season information/reservation and publish information/actor identity/content type/category type/follow metadata. Kotlin must not deserialize arbitrary identifiers through `Double` or infer missing IDs from positions.
- `hongguo_client.go:70` defines `Episode(index, video_id, title, locked, locked_inferred)`; index is 1-based. Upstream inaccessible or trailer rows must not become playable.
- `hongguo_client.go:107` adds detail reviews, related dramas and actors.
- `lists.go:14` states that cursor advancement counts source rows/cells, including filtered/non-video rows. Visible item count is not a universal cursor.
- `lists.go:16` carries `has_more`, `next_offset`, `session_id`, `search_id`, `passback`, `next_cursor`, calendar schema, nested rank options/panels/background selectors, source (`app`/`web`), recommendation feed cell/plan, online/offline totals, and nullable `next_subscribe_offset`. `null`/omitted subscribe offset must be distinguishable from zero.
- Rank rows can represent actors with synthetic card key `actor-<id>` and real `actor_id`; this key must not be sent to playback or generic numeric-ID detail (`lists.go:421`). Creator album details have their own route at `creator_album.go:83` and should be mapped as a different content target from a normal series. Album content type1003 is retained for detail/history, but its upload playback resolves as1001 (`ui/app.js:479`).
- `lists.go:54` clones credentials under account lock and checks generation after requests. Kotlin `flatMapLatest` cancellation should be supplemented with an owner/session generation check before state commit, since non-cancellable calls or late JNI work can return after a switch.

### 3. Network/signature/authentication contract

- Default browse base: `https://api5-normal-sinfonlineb.fqnovel.com`; public website: `https://hongguoduanju.com` (`hongguo_client.go:20`). Account base: `https://api5-normal-lq.fqnovel.com` (`passport_client.go:22`). Device registration: `https://log.snssdk.com` (`passport_device.go:25`). Playback has separate anonymous identities and gate/host profiles; do not share account cookies with these hosts.
- Current common identity is **7.3.5.32 / 73532**, Android 16 / API 36, aid 8662, novelread, update_64, Redmi 25053RT47C (`hongguo_client.go:208`, `passport_client.go:66`). This differs from user-provided reference 7.4.5.32 / 74532. Related-season requests intentionally override to 7.2.2.32 / 72232 (`related_seasons.go:48`). Replacing all version constants to 74532 without reproducing/signing/validating each branch is unsafe.
- `passport_client.go:83` signs the exact URL-encoded query and exact request body bytes. `passport_sign.go:505` produces Khronos, request ticket, Helios, Medusa, Gorgon and uppercase body MD5 stub. Canonical field ordering, numeric JSON encoding, percent encoding, compression and timestamp/randomness are observable wire behavior. Tests must compare fixed vectors, not just self-consistency.
- Headers include User-Agent, Accept, X-XS-From-Web, Sdk-Version, Passport-Sdk-Version, X-SS-DP and store-region. `/passport/` has different SDK headers. `/novel/commentapi/reply/list/` adds comment-source/server-channel. Current-video preload needs the mobile-v5 UA locally (`passport_client.go:375`), not a global account client mutation.
- `passport_client.go:133` attaches token and cookies; responses update both, honoring cookie deletion. Request does not automatically redirect; timeout 25 s; bounded response reads 4 MiB normally and 16 MiB for recommendation feed endpoints (`passport_client.go:58`, `passport_client.go:147`). Empty HTTP 200, invalid JSON, trailing JSON and missing `code=0` are failures.
- `passport_client.go:375` requires explicit success and checks nested account error even when HTTP status is 200. UI error text redacts long digit sequences and rejects raw URLs/newlines/long descriptions (`passport_client.go:315`). Cancellation must propagate instead of becoming a success/error toast from an abandoned screen.
- `passport_device.go:66` implements TTEncrypt V5 registration, deterministic gzip header, SHA512/AES-derived envelope and signed device request; durable anonymous/account device identity is separate from login credentials.
- Country-aware phone canonicalization is in `account_phone.go`; non-+86 login selects a distinct international signer (`passport_client.go:201`, `passport_international.go:25`). Phone/code form fields are XOR-5 then hex, not ordinary plaintext (`passport_client.go:186`).
- SMS send: POST `/passport/mobile/send_code/v1/`; login POST `/passport/mobile/sms_login/`; up-SMS MFA POST `/passport/upsms/verify/` with the exact `ato`, `1.1.31`, empty ticket and nested biz params (`passport_client.go:213`, `passport_client.go:266`). App-code fallback must stay available when SMS/device registration fails, as existing account feedback tests require.
- `account.go:31` account state includes phone/logged-in phases, retry deadline, country, SMS send state, MFA QR/content/number/deadline, app-code availability, sync and guest-import status. MFA is a separate lifetime from code entry. QR login uses `hongguoduanju.com`, aid 513755 / web SDK 3.4.10 (`account_scan.go:20`, `account_scan.go:70`), GET `/passport/web/get_qrcode/`, `/passport/web/check_qrconnect/`, `/passport/account/info/v2/`; checked redirect/cookie/profile conversion completes the normal account session. Poll generations prevent stale QR completion after cancel/refresh.

### 4. Endpoint, default and pagination matrix

These are current implementation facts, not a proposal to call all endpoints from Composables.

| Use | Upstream method/path | Key defaults and continuation semantics | Source |
| --- | --- | --- | --- |
| Category/selectors | POST `/reading/distribution/category/landpage/v/` | limit 15, offset >=0, shown IDs filter; selector request uses req_type `default`, otherwise `only_content`; client_req_type 3; preserve session_id | `hongguo_client.go:268` |
| Category filters | same | default genre short_play/comic_series/ai_series by path; default sort hot_score, new paths online_time; explicit empty means all; eight supported filter kinds; stable completed/ongoing status choices even if omitted upstream | `hongguo_client.go:353` |
| Recommendations | GET `/reading/bookapi/bookmall/cell/change/v` or initial `/reading/bookapi/bookmall/tab/v` | channel 16 default; supported 16/36/39/45, 45 requires login; default channel fixed feed cell/plan, others discover cell/plan on tab/v then switch to cell/change at offset 0; carry session/cell/plan/shown | `lists.go:259` |
| New series | GET `/reading/bookapi/bookmall/cell/change/v1/` | limit 20, cell 7431550523368554558, selected_items firstonlinetime_new, default gender 2, carry offset/session | `lists.go:185` |
| Rank | GET `/reading/bookapi/bookmall/cell/change/v` | tab_type 26 initial /18 continuation, limit 20, cell 7470092475068071998, gender 2; preserve nested selectors plus rank/rank_sub/panel/background and server cursor | `lists.go:378` |
| Calendar | GET `/reading/user/subscribe/list/v1/` | tab_type 5, tab_style 2, active_panel 6, gender_type 2, need_calendar_schema true, optional target date; **omit subscribe_offset on first request**, subsequent independent subscription cursor | `lists.go:479` |
| Reservations | same | tab_type 13, limit 20, subscribe_offset 0, order/swipe 0, is_online from mode, omit initial session_id; snapshot session returned by server is significant; missing cursor fallback stride 20 only for this endpoint | `lists.go:501` |
| Reserve/cancel | gzip POST `/reading/bookapi/search/uncover_subscribe/v` | separate from follow mutation; body must retain current contract; gzip bytes are signed | `lists.go:582` |
| Paged app search | GET `/reading/bookapi/search/tab/v` | plan 4, correct true, user_is_login 0, count 20, tab 11, carry offset/search_id/passback; registered device needed; recursive bounded cells/Lynx JSON, only valid video records | `lists.go:597` |
| Web search fallback | GET `/api/search/result?query=...&page=N` on website | only first request can fall back from app; subsequent app/web source is fixed; website offset counts consumed pages, not cards; 12s total, 5s attempts, HTTP/1.1 scoped transport, no account cookie/token/signature | `search_web.go:20` |
| Suggestions | GET `/incent_resource/suggestion` on website | app_id 8662, count 10; actor, common keyword and direct drama targets remain distinct | `hongguo_client.go:746` |
| Search middle page | GET `/reading/bookapi/plan/v1/` | scene 10/from search_input_page, bookstore 16, middle version 4; strip token/account cookies before call, never send recent search history; cache 10m success/1m failure per account generation | `search_discovery.go:42`, `search_discovery.go:85` |
| Series directory | website `/detail?series_id=...` then POST `/novel/player/multi_video_detail/preload/v1` | website 6s within 20s overall; retain web social/score/actor metadata but validated app directory owns episode IDs/order; anonymous identities; api3 hedge after 350ms if api5 slow; requested-series mismatch is fatal | `series_directory.go:30`, `series_directory.go:74` |
| Creator album | POST `/novel/player/album_detail/v1/` | album cards are distinct from a normal series and preserve album episode mapping | `creator_album.go:83` |
| Seasons | GET `/reading/bookapi/plan/v` | scene 10/from single_col_same_ip_series, book/filter IDs; include unreleased subscribe items but never play their trailer as real episodes | `series_seasons.go:25` |
| Related seasons | GET `/reading/bookapi/plan/v:version/` | from detail_page_more_related, deliberate 72232 query profile; finite related-season logic separate from generic same-IP selector | `related_seasons.go:48`, `related_seasons.go:130` |
| Follow list | GET `/reading/user/subscribe/list/v1/` | tab_type 14, count 20, opaque cursor; accept mix_data plus compatibility shapes; do not conflate with recommendation channel 45 | `follow.go:13` |
| Follow/unfollow | POST `/reading/user/subscribe/delete/v` | op_type 1/2; no inferred add route; distinct from reservation | `follow.go:112` |
| History pull | GET `/reading/bookapi/read_history/list/v` | limit 0, book_type 2, full_field/query_soft_deleted false, last_min_read_timestamp_ms 0, first load flag, server next_offset or +500 fallback; >5 pages supported; repeated/broken page must fail entire snapshot | `cloud.go:343` |
| Favorites pull/write | GET `/reading/bookapi/bookshelf/video/list/v`; POST `/reading/bookapi/bookshelf/video/update/v` | target_user_id on pull; membership/metadata separated; write update_bookshelf_video_list book_type2 with operation and modify time | `cloud.go:314`, `cloud.go:413` |
| Progress pull/write | POST `/reading/bookapi/read_progress/get/v`; history update then `/reading/bookapi/read_progress/upload/v` | seconds in local store, milliseconds on wire; exact large numeric IDs where required; preserve season index/multi-season flags | `cloud.go:325`, `cloud.go:494` |
| Video likes | POST `/novel/articleapi/do_action/v1/`; GET `/reading/ugc/action/mget/v` | object_type6/action_category1/action_type3 like,4 unlike; current VID object_id and series video_id; accept idempotent 101045/101046; pull action_type3/object_type_list6,15,10/count100; type1 pull is known wrong | `video_likes.go:17`, `video_likes.go:93` |
| Engagement | POST preload or album_detail | current video identity, not first episode; comments fallback to discussion endpoint when count missing | `engagement.go:112` |
| Comments/danmaku | GET `/novel/commentapi/comment/list/<vid>/v1/` | comments type4/group30/count20/source4/channel18/sort1; danmaku type20/source601/channel1000/count90 plus ms timing window; opaque cursor/window end | `discussion.go:31` |
| Replies | POST `/novel/commentapi/reply/list/<comment>/v1/` | comment_source504/server_channel18/count10; same current series/video; cursor not card-derived | `player_actions.go:158` |
| Discussion writes | POST comment/add, reply/add, comment/do_action or comment/del under `/novel/commentapi/` | comment500/danmaku100 codepoint limits, offset 0..86400000ms; distinct commit source/data type for danmaku; require returned published ID, do not silently retry a failed publication and duplicate it | `player_actions.go:26`, `player_actions.go:62` |

HTTP API aliases can disappear from native internal architecture. Preserve the behavior behind them through typed repository methods. Do not preserve Go local HTTP as an unnecessary permanent UI facade. The bounded media Range service and LAN phone-input listener serve distinct real clients and are still needed.


## Continued persistence and migration contracts

Read `business-persistence.md` for the complete storage/upgrade inventory, dynamic-rule trust model, repository boundaries, synchronization ownership, tests and caveats. Both files are required context for implementing or reviewing this migration. This split changes no findings.
