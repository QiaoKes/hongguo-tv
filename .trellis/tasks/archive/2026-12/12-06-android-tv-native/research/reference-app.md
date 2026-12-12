# Research: official reference APK and protocol evidence

- Query: Verify the supplied official APK, locate and verify a newer obtainable official release, and identify evidence that must constrain Kotlin protocol migration.
- Scope: mixed (local APK metadata/signatures, local source/audits, official download website, targeted JADX).
- Date: 2026-12-06 (Asia/Shanghai).
- Product code changed: none. Raw APKs remain outside the repository. No account writes or official client UI operations were performed.

## Findings

### Verified artifact inventory

| Role | External path | Verified package/version | Size | SHA-256 |
|---|---|---|---|---|
| User-supplied prior reference | `/Users/saki/Downloads/红果免费短剧.apk.1` | `com.phoenix.read`, `7.4.5.32`, `74532` | 156400488 bytes | `22c1dc79c465794b9f53a75076195dd3ec1dec307847ed9032d72a95656f3cf6` |
| New official-channel reference | `/Users/saki/Downloads/hongguo-tv-reference/com.phoenix.read-official-candidate.apk` | `com.phoenix.read`, `7.4.7.32`, `74732` | 160421499 bytes | `1f593cac3bb4f81067efb023c0d72b57026214ba6991a3b2d5fe23daf26d1011` |

Both APKs have minSdk 21, targetSdk 35, compileSdk 35. These are attributes of the reference App, not proposed TV compatibility requirements; the native TV application remains minSdk 34.

`aapt dump badging` independently verified package and version for both files. `apksigner verify --print-certs` succeeded for both. Both share signer certificate SHA-256 `1fe01f1425c72dc1cd158e05cb696cb9fc17259a70f9d233fc48e8e42e6510ec` (DN `CN=novel, OU=fq, O=fq, L=sz, ST=gd, C=86`). This is stronger evidence than a portal's release label. The tool reported unsigned `META-INF` metadata-entry warnings; that warning does not change its successful APK signing verification result.

Suggested descriptive name for the second file is `com.phoenix.read-7.4.7.32-74732.apk`. The researcher did not rename outside its assigned write scope. The parent session downloaded the binary to the path above.

### Official acquisition chain

1. Opened official website `https://hongguoduanju.com/` and download page `https://hongguoduanju.com/download` on 2026-12-06.
2. Download page HTML supplied its Android download QR image: `https://lf-dy-sourcecdn-tos.bytegecko.com/obj/ugflow-resource/311124/static/online/742/pc_code_0910.17e98bd206a74e89268989c2544894e3.png`.
3. Decoded QR entirely in memory using OpenCV: `https://applink.novelquickapp.com/doRXv`.
4. Following the link with an Android browser User-Agent produced the vendor landing page with `androidDownloadUrl`: `https://lf9-apk.ugapk.cn/package/apk/novelread/12267_74732/novelread_seo_laxin_pc_android_v12267_74732_7b78_1795780494.apk?v=1795780495`.
5. Parent session fetched that URL to the external file above. Researcher verified the file's actual binary version and matching signer.

Conclusion: **7.4.7.32 (74732) is a newer verified official-download-channel reference available during this check.** It is not proven to be the globally newest release across every app store, device channel, or rollout cohort. Do not describe search-engine/portal claims as verified installed versions. The official web download page itself does not expose a visible version label.

Web searches also surfaced third-party portal version claims, but they were not used as artifact evidence or downloaded. The vendor chain supplies a verifiable newer binary, satisfying the request to prefer a newer obtainable reference.

### Existing business/protocol findings that must survive migration

| Evidence | Kotlin migration implication |
|---|---|
| `docs/rank-history-20261206.md:7`–`:14` | Rank display metric is `rec_text_item.RecommendText`, not generic `score`; server `is_selected` chooses default period; background and panel selections are distinct and changing period clears old panel. Preserve year-bearing labels and pagination selection. |
| `core/cmd/hongguotv/lists.go:383` | Current request already carries independent `background_selected_items`, `panel_selected_items`, rank/subrank selections, offset/session/shown IDs, plus concrete tab/client/gender defaults. A new endpoint must prove equivalence for all these dimensions. |
| `core/cmd/hongguotv/rank_filters_test.go:13` | Existing regression explicitly checks `date_all` with no stale panel parameter. Transfer the behavior assertion to Kotlin. |
| `docs/api-read-audit-20261205.md:7`–`:10` | Only three bookmall list endpoints permit 16 MiB; account endpoints retain 4 MiB; creator-album ID is not uploaded-video interaction identity; missing comment count stays unknown, explicit zero remains valid. |
| `core/cmd/hongguotv/passport_client.go:155` | Existing selective response-limit implementation is concrete code evidence. Do not globally increase all response limits. |
| `docs/api-read-audit-20261205.md:14`–`:18` | Prior anonymous live read coverage includes feed/channel pagination, new releases, ranks, calendar, comments/replies/danmaku, hot search, web-search pagination, related seasons, album directory, metadata completion. It explicitly excludes logged-in cloud writes. Treat these as migration test cases, not fresh Kotlin verification. |
| `core/cmd/hongguotv/search_web.go:70` | Existing official website fallback uses `/api/search/result?query=...`; it is part of current capability and requires independent paging/default/error checks before replacement. |
| `docs/library-request-validation.md:5`–`:10` | Normalize finite numeric scores to strings for persisted basic drama, trim description to 1000 Unicode characters/tags to eight while retaining string IDs/progress; strict library write validation and account-owner checks remain intentional. |
| `docs/playback-recovery-20261205.md:20`–`:26` | Preserve one bounded prepare retry, cancel/account/episode/background invalidation, distinction between parent cancellation and request timeout, same-media backup URL handling, strong ETag/length before continuation, and non-retryable auth/key/storage errors. |

The authoritative current UI and feature set remain the TV repository. The official reference is used for protocol and business evidence, not to restore removed phone-App functionality.

### Targeted JADX verification

The researcher launched only its own managed JADX instance for the supplied 74532 file, then verified its backend target and reachability. No pre-existing unrelated instance was replaced.

On 74532, directly read `com.ss.ttvideoengine.fetcher.VideoInfoFetcher` with source line numbers. This independently confirms prior audit findings: cancellation returns before retry (`_retryIfNeeded`, lines 281–286); error category `-9969` exits through terminal error handling (lines 296–303); retry is bounded by `mRetryIndex < mMaxRetryCount` (lines 305–311); constructor sets `mMaxRetryCount = 1` (line 480). This is static implementation evidence, not observed runtime AB configuration.

Class-name queries on 74532 located:

- `com.dragon.read.kmp.shortvideo.distribution.page.tab.SeriesRankTabViewModel`
- `com.dragon.read.feed.bookmall.subtab.commontab.VideoInfiniteFilterData`
- `com.dragon.read.component.biz.impl.bookmall.holder.video.VideoRankingListCardHolder`

After binary/signature verification, the researcher closed only its own managed 74532 instance (no GUI edits were made), started the verified 74732 file, and confirmed backend reachability with that exact target. The following were directly re-read on **74732**; only these focused behaviors are established by this pass:

| 74732 fully qualified class | JADX numbered source evidence | Result |
|---|---|---|
| `com.ss.ttvideoengine.fetcher.VideoInfoFetcher` | lines 281–311 and 480 | Same bounded retry guard, cancelled-fetch exit and default maximum retry count of one remain present. |
| `com.dragon.read.feed.bookmall.subtab.commontab.VideoInfiniteFilterData` | lines 563–564; 664–665; 669–705; 727–734 | `isSelected` still supplies the initial chosen state; panel and background models are distinct; background rows use `outerText` for chosen display. |
| `com.dragon.read.component.biz.impl.bookmall.holder.video.VideoRankingListCardHolder` | lines 653–669 | Rank card still reads and adds `videoData.recTextItem.recommendText`, supporting the existing distinction from generic score. |
| `com.dragon.read.kmp.shortvideo.distribution.page.tab.SeriesRankTabViewModel` | lines 2021–2052 and 2283–2311 | Panel/background selection collections remain separate; changing background sets the chosen ID and clears panel selected-set/text/wire field. |

These checks support preservation of the recent TV fixes when migrating to Kotlin. They do not establish that all 74732 APIs are unchanged or that every runtime experiment enables each static branch. No wholesale import of the official UI or SDK is recommended. Keep the existing verified protocol until a specific replacement has wire-level and behavioral proof.

## Files Found

- `docs/rank-history-20261206.md` — static official rank evidence plus current anonymous live rank/default observations.
- `docs/api-read-audit-20261205.md` — response-size, creator identity, count/null semantics and read coverage audit.
- `docs/library-request-validation.md` — strict local library schema and account-owner compatibility details.
- `docs/playback-recovery-20261205.md` — official bounded recovery evidence and current preservation rules.
- `core/cmd/hongguotv/lists.go` — actual current rank wire parameters.
- `core/cmd/hongguotv/rank_filters_test.go` — selected-period/no-stale-panel regression.
- `core/cmd/hongguotv/passport_client.go` — selective account/list response-size limits.
- `core/cmd/hongguotv/search_web.go` — current official web-search fallback.
- `.trellis/spec/backend/index.md` — repository spec index exists but its backend conventions remain template placeholders.

## Related Specs

- `.trellis/workflow.md` — planning and persisted research requirements.
- `.trellis/spec/backend/index.md` — existing backend index; does not establish Android/Kotlin conventions yet.

## Caveats / Not Found

- This research does not validate the native Kotlin implementation, live authenticated write paths, Android TV screenshots, rendering, device codecs or HDR output.
- No new upstream endpoint is approved merely by finding it in an APK. Replacement requires signing/authentication/field/default/pagination/error equivalence with old behavior, plus tests/live evidence as applicable.
- New APK obfuscated symbols may move. Use fully qualified class/path evidence and recheck when needed, rather than assuming 74532 method short names remain stable.
- A broad JADX source-content search across the full old APK was too slow and was abandoned; use targeted class-name and direct-source reads.
- No decompiled source dumps, raw requests, APKs or credentials were added to the repository.
