# Research: Targeted acceptance matrix freshness review

- Query: Recheck stale R04/P18/P21/P24/P25 acceptance entries against actual visible old Android TV interaction, identify accidental requirements, and provide precise replacement text for the main session.
- Scope: Internal, read-only product and matrix review. The target `research/ui-tab-acceptance-matrix.md` was not modified. No Gradle, device, ADB, MCP or Git operation.
- Date: 2026-12-07
- Baseline: Only `dbe3517887cb53556340bcdb549e4fda80b18e8f`, exported outside the repository to `/Users/saki/Downloads/hongguo-tv-reference/ui-review-baseline-dbe3517/core/cmd/hongguotv/ui/`. H/J/C below mean this export's `index.html` / `app.js` / `app.css`.

## Findings

### Corrections confirmed

1. R04 inline filters have been restored statically. `DiscoveryRoute.kt:308` calls `InlineRankFilters`; `:326–385` contains collapsible recommend/hot_play and direct rows, real panel/background selection and summary. Remove the old unresolved missing-inline statement; preserve pending device acceptance.
2. P21 has no visible export action in the old TV UI. H628 contains only refresh and close in the footer; support is above at H618. J3124–3144 defines focus for support/content/refresh/close only; J9102–9104 binds close/refresh/support. Native `PlayerPanels.kt:144–155` now also shows refresh and close only. Internal `onExportDiagnostics` / `diagnosticReport()` symbols do not establish a visible old product action. Delete export from the TV UI acceptance path; privacy of any existing internal export can remain an internal check without requiring a new button or system document picker.
3. P18's "最后10秒提示与动作" is not the old behavior. Old `next-season-hint.js:36–52` displays a hint only at remaining >0 and <=3 seconds, in the current last episode, while playing and not seeking/paused/ended. Line 51 explicitly says display only: no requests/timers/focus/seek/playback calls. J4854–4867 uses an already cached strict adjacent-season catalog, only in ready cinema presentation without blocking UI. H551–554 is a noninteractive cover/title/season-position card. At inspection, native `SharedPlayerStage.kt:248` still used 10 seconds; the owner has been assigned the correction. Do not rewrite the matrix to legitimize the 10-second drift.
4. P18's native `afterEnd/reserveNextSeason` anchor is stale. EOF path is now `PlayerViewModel.onEnded:370–374` → `resumePendingContinuation:385–425` → `beginEndSequence:433–439` / `presentEndState:444–486`. Reservations are P25, not a persistent hint action. `reserveNextSeason` was not present in the current file.
5. P24/P25 are separate `PlayerEndPromptDialog` confirmations, not the generic `PlayerDialog` related-poster/options sheet. Current anchors: `PlayerEndPrompts.kt:34–59`, `SharedPlayerStage.kt:266–267`; `presentEndState:444–486`, `confirmEndPrompt:488–523`, `dismissEndPrompt:524–537`. Default cancel is explicit at `PlayerEndPrompts.kt:35,53,58`. These are existing old scenes, not new requirements.
6. P22 also accidentally demands a different product layout. The old TV diagnostic support route opens one large QR directly with two method buttons. H526 has one `support-large-qr`; J9625–9633 opens it for WeChat and focuses the WeChat method; J9611–9622 changes that same image and title; J9646–9653 closes directly to the diagnostic support button. The two-card page H518–525 is the Android-inaccessible standalone support workspace, already excluded by the matrix's condition-boundary item 6. Delete the double-QR overview and second enlargement layer from P22; do not add them as acceptance requirements. At inspection, native `SupportDialog` still had this drift; its owner has been assigned the single-image restoration.

### Exact suggested row replacements

Copy these as complete Markdown rows if useful. Results remain pending; the main session alone fills device evidence.

```text
| R04 正文 inline 筛选/摘要 | 正文rank-panels实际填充；recommend/hot_play可收起，其余direct；H155–158，J7056–7078、7102–7143，C594–605 | DiscoveryRoute.kt RankedWorkspace:308、InlineRankFilters:326–385（已源恢复，待最终包实测） | 有panel/background子榜→正文展开/收起或直接选项→选择→榜单刷新；当前条件摘要准确；Back/播放返回保留；Dialog不能替代正文入口 | G+N；需对应selector | 待测 / 已源恢复待实测 |
| P18 下集/下一季连续播放与提示 | EOF自动下集/严格相邻季；末集剩余≤3秒仅展示可播下一季封面、标题与季位置，不可点击；H551–554，J4836–4867、5094–5187、9579–9596，next-season-hint.js:36–52 | SharedPlayerStage nextSeasonHint；PlayerViewModel.onEnded/resumePendingContinuation；待播预约另按P25 | 普通EOF→下集；季末有严格相邻可播下一季→第一集；提示仅在末集正在播放、remaining>0且≤3秒和允许展示时可见，暂停/seek/面板/后台隐藏；手动切换/失败/后台迟到不抢新视频 | G+N；需下一季样本 | 待测 |
| P21 诊断弹层 | 当前判断/建议/依据与详细数据，支持、刷新诊断、关闭；无可见导出动作；H617–628，J3124–3182、3201–3307、9102–9104 | PlayerPanels.kt DIAGNOSTICS、PlayerDiagnosticDetails | controls/error→诊断→纵滚到底→刷新→关闭/Back回原控件；判断/建议/依据与数据取当次source，刷新不重开媒体且保持滚动/焦点；内容脱敏，不用诊断文本替代实际音画通过 | G+N；C3 D | 待测 |
| P22 支持弹层/支付方式切换 | 诊断内支持直接打开单张大QR，微信/支付宝method切换同一图与标题；初焦微信，一次关闭回诊断；H526，J9600–9653，C1037–1052 | SharedPlayerStage SupportDialog（单图method结构由owner恢复，待最终包定位） | 诊断→支持默认微信→Right/确认支付宝→Left/确认微信；Up到关闭、Down回当前method；Back/关闭一次回诊断支持按钮；两个渠道QR分别完整，不存在二级放大层；不执行付款 | G离线 | 待测 |
| P24 季末追更确认 | 仅player/同owner/ongoing/未follow/已登录/无其他confirm时提示；默认暂不追更，关闭后再offer推荐；J4874–4916 | PlayerEndPrompts.kt PlayerEndPromptDialog；SharedPlayerStage endPrompt；PlayerViewModel.presentEndState/confirmEndPrompt/dismissEndPrompt（FOLLOW） | 自然EOF→确认先焦暂不追更；暂不/Back→后续推荐；确认→真实follow并复读；失败留窗可重试；换视频/切号后旧确认不可写新上下文 | A+N+W；需ongoing样本 | 待测 |
| P25 下一季预约确认 | 有reservation_id的未来季才offer；已预约仅提示；游客登录指引；已登录默认稍后、确认后区分待确认与成功；J5190–5235 | PlayerEndPrompts.kt PlayerEndPromptDialog；SharedPlayerStage endPrompt；PlayerViewModel.presentEndState/confirmEndPrompt/dismissEndPrompt（RESERVATION） | 下一季未来/未开放/已预约/游客/已登录分别取样；稍后/Back不写；确认pending不可误报已预约，成功后真实重读；失败可重试；换源/换号不继续旧预约，之后追更/推荐顺序正确 | G提示；真实A+N+W | 待测 |
```

The P18 line does not require an extra hint action or extra metadata request. For P25, pending-vs-confirmed means an existing server result must not be called confirmed; it does not require an additional pending dialog. Old J5218 displays a notice for unconfirmed writes and returns through the existing confirmation close flow.

### Exact suggested static-boundary replacement

Replace the matrix's "源码确认的差异与条件边界" item 2 with:

```text
2. **红果榜正文inline筛选（R04，已源恢复待实测）**：旧J7056–7078/7102–7143实际调用updateRankFilterPanel、填sub.panels/background并绑定事件；recommend/hot_play可折叠，其他子榜direct展示，并非死DOM。当前DiscoveryRoute RankedWorkspace:308已调用InlineRankFilters:326–385，正文结构已恢复；仍需最终包对真实selector取样，核展开/收起、摘要、选项、Back及播放返回，不把源码存在填成UI PASS。旧inline panel选择J7125只设rank_panel，background选择J7134清panel；Dialog的panel/background在J7170/7177双向互斥，别混同两条路径。默认background取旧J7011–7013选中项，摘要见J6990–7005。
```

Optional addendum to existing condition-boundary item 6, clarifying the same visible-source rule without expanding scope:

```text
诊断没有旧TV可见导出按钮（H628/J9102–9104）；不以内部export函数或回调要求新增入口。诊断支持是H526/J9625–9633的单大QR+method切换，不把不可达support-page的双卡/放大步骤纳入P22。
```

### Support layout and focus anchors supplied to its implementation owner

- C1037: full viewport shade, black 0.86, outer padding18. C1038: diagnostic modal fixed. C1039: panel min width360/max100%.
- C1046: panel padding18×22, background `#1d1e27`, border `#3c3d49`, radius20. C1047–1049: heading margin bottom12, title22, close padding10×20/radius10.
- C1040–1044: method row margin bottom14/padding4; equal method buttons min-height42/padding8×14/radius8, gap12; selected background `#73364b` and border `#be647b`; white3 focus border.
- C1045/C1051: diagnostic QR height `viewportHeight−240`, auto width capped100%, radius8; not a new 440px enlargement view.
- J9600–9609: method Up→Close, Left→WeChat, Right→Alipay; Close Down→selected method. J9625–9633 default WeChat selected and focused. J9646–9653 direct return to diagnostic support.
- H526 has historical `support.scanHint`; the user's later request removes redundant directional/helper copy, so the matrix should not require restoration of that sentence. QR identity/title and method choices remain meaningful content.

### Files found and code patterns

- `.trellis/tasks/12-06-android-tv-native/research/ui-tab-acceptance-matrix.md:70,220–227,241–248`: reviewed matrix entries and stale static gap.
- `feature/src/main/kotlin/rocks/aston/hongguotv/feature/discover/DiscoveryRoute.kt:277–385`: restored rank workspace and inline filters.
- `feature/src/main/kotlin/rocks/aston/hongguotv/feature/player/PlayerPanels.kt:144–155,198–255`: visible diagnostic actions and content.
- `feature/src/main/kotlin/rocks/aston/hongguotv/feature/player/PlayerEndPrompts.kt:34–59`: separate cancel-first EOF confirmation.
- `feature/src/main/kotlin/rocks/aston/hongguotv/feature/player/PlayerViewModel.kt:370–425,433–537`: source-fenced EOF continuation and sequential reservation/follow/recommendation handling.
- `feature/src/main/kotlin/rocks/aston/hongguotv/feature/player/SharedPlayerStage.kt:248–267,372–391`: hint and end-prompt presentation; support layout at the inspection time before owner changes.
- Old baseline H518–526/H551–554/H617–628; J3124–3144/J4836–4916/J5094–5235/J9102–9104/J9600–9653; C170–185/C1037–1052; `next-season-hint.js:36–52`: first-party old visible interaction and styling.

### Related specs / references

- `.trellis/spec/android/navigation-and-focus.md`: modal Back priority, cancel focus and restore origin.
- `.trellis/spec/android/playback-and-media.md`: read-only current-source diagnostics and playback ownership.
- Task `prd.md`: UI/function parity and removal of redundant helper copy; no new export or support workflow requirement.
- External references: none; only the exact exported first-party old source and current local native source were required.

## Caveats / Not Found

- This is a targeted static freshness review, not a new complete UI or device acceptance round. No row should become PASS from these findings.
- Other workers are actively editing the native hint and support modal. Use function anchors after integration; recorded current line numbers can shift, and the pre-fix SupportDialog observation must not be presented as the final package state.
- The main session owns matrix edits and device evidence. No existing result was overwritten here.
- Real ongoing/next-season/reservable samples and authenticated write success remain subject to the matrix's actual service/account conditions; controlled UI state proves only the scope explicitly tested.
