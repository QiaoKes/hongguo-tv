# 播放器与评论 UI 对照审阅

基线为提交 `dbe3517` 的 Android TV Web UI；主会话导出位置为仓库外 `/Users/saki/Downloads/hongguo-tv-reference/ui-review-baseline-dbe3517/core/cmd/hongguotv/ui/`。本轮只修改 `feature/player` 与所属测试，不改 Home、AppRoot、共享设计系统、Gradle 或播放底层。参考 APK 的手机 UI 不作为布局依据。

## 接口与修改归属

- `playerDiscussionPanelWidth(): Dp` 由播放器导出，以 `LocalTvLayout.viewportWidth` 的 CSS/dp 宽度计算 `clamp(380,30vw,480)`，再应用现有 token scale。SharedPlayerStage 与 AppRoot/Home 顶栏使用同一个结果，不各自推算。
- 评论分页属于 PlayerViewModel；顶层单 Job，回复按 parentId 单 Job。展开状态、加载状态、分页错误分别建模。关闭/换源/账号切换使讨论代次失效，收起只取消该父评论请求；晚到旧响应不能覆盖重新展开的新请求。
- PlayerViewModel.kt 和 PlayerViewModelTest.kt 在本轮回复修复完成后交给 `player_end_countdown` 代理，主会话已知交接，不再并行写同文件；倒计时代理新增独立测试。
- 片尾倒计时由该代理提供 `endRecommendationCountdownSeconds`、`endRecommendationsReady(source)`、`endRecommendationFocusChanged(source,firstFocused)`、`cancelEndRecommendationCountdown(source)`、`chooseEndRecommendation(drama)`。本轮 UI 接入这些真实状态/动作，不在界面另起计时器。
- 诊断解释器由 `player_diagnostic_guidance` 代理独占 helper/core 安全元数据；本轮面板只渲染 `playerDiagnosticGuidance(state)` 的判断、建议和依据。

## 逐面板核对

| 页面/面板 | 旧 UI 精确锚点 | 修复前偏差 | 本轮结果与新锚点 |
| --- | --- | --- | --- |
| 首页共用播放器、专门播放器 | app.css 287–323；app.js 3401–3465 | 共用原生 Stage，动作计数此前有 CJK 高度裁剪 | 保留现有 Stage、Surface 直出和控制栏；未回退 PlayerAction 的动态计数宽度、自然高度、万字单行、收藏五角星。SharedPlayerStage.kt `PlayerAction`、`actionWidth` |
| 质量与倍速 | app.css 323、348–353；app.js 3426–3464 | 通用 900px/90% 高的居中单列 Dialog | 恢复右28/下132、宽320、padding18、圆角14、两列gap12、选中粉色；初始焦点到当前选项。速度列表仍为原来的六项。PlayerPanels.kt `QUALITY/SPEED` |
| 剧评面板 | app.css 427–454；app.js 900–920 | 居中950宽面板，覆盖视频/控制区 | 恢复右侧全高 clamp 宽度、padding20、左侧视频和控制区让位、时钟隐藏；Home 频道栏/计数同步由主会话接同 helper。标题显示第几集与真实返回评论总数。PlayerPanels.kt `COMMENTS`、SharedPlayerStage.kt `stageModifier` |
| 评论与回复 | app.js 714–737、741–779、795–823、864–882、923–963 | 多个新增“加载更多”按钮；回复不能收起；回复复用了带点赞/删除的整条评论卡 | 删除显式续页按钮，恢复可见尾部自动续页和遥控边界等待后进入新行；按焦点所在父线程优先续回复；无内容但 cursor 前进可继续。恢复展开/收起、40头像、粉色作者、18字号正文、相对时间、右侧评论点赞、动作换行、缩进42的简洁回复。PlayerDiscussion.kt `PlayerDiscussionList/DiscussionComment/DiscussionReply` |
| 评论发送 | index.html 剧评 composer；app.css 454–455 | 评论发送额外新增扫码入口 | 恢复两行编辑区、回复目标/取消回复、右下发送；仅弹幕保留基线已有的扫码入口。SharedPlayerStage.kt `PlayerComposer` |
| 弹幕发送 | index.html 631；app.css 465–469；app.js 3434–3438 | 通用大居中面板 | 恢复右下宽440的自然高度面板、三行编辑区、当前集数/位置、扫码/发送，初始焦点进入编辑框。SharedPlayerStage.kt `PlayerComposer`、PlayerPanels.kt `DANMAKU_COMPOSER` |
| 片尾推荐 | index.html 607–610；app.css 187–215；app.js 4918–4989 | 居中推荐网格，并新增关注/预约行；缺失倒计时 | 恢复底部横排海报、标题/集数、首卡焦点，隐藏播放 chrome；按旧 max-height650断点144×202/112×157。移除新增关注/预约行。首图 success/error 或2500ms fallback，与220ms入场等待并行，再等两帧通知 VM ready；首图右上显示真实倒计时。完整 Dialog 键/指针、首卡失焦、窗口失焦通知取消。PlayerPanels.kt `END_RECOMMENDATIONS`；倒计时业务由协作代理实现/验收 |
| 播放诊断 | app.css 354–423；index.html 613–631；app.js 3147–3182；playback-diagnostics.js 56–123 | 整块 raw 文本、支持按钮混在底部；缺少建议/依据 | 恢复居中max900、顶部支持、可聚焦滚动内容、判断/建议/依据、双列字段、底部刷新/关闭。移除旧 footer 没有的“诊断内容”导出入口，保留上层导出 API。缺失实测掉帧使用“—”，不拿默认0冒充观测；safeEvents 不再仅取最后30条而丢掉 Surface/open/布局字段。PlayerPanels.kt `DIAGNOSTICS/PlayerDiagnosticDetails`；classifier安全数据由协作代理补齐 |
| 选集与选季 | SharedPlayerStage.kt toolbar `onOpenDetail/onOpenSeasons`；旧 detail-modal | 真实入口使用 DetailRoute，非 PlayerPanel.SEASONS | 由 detail 所有者对照全详情与专门播放器抽屉；此 worker 不同时改 detail。未新增播放菜单/隐藏音量页 |
| MENU、全屏、返回 | design.md 109–115；SharedPlayerStage.kt `handleKey/BackHandler` | 当前MENU进入最后工具栏是已批准原生遥控优化 | 保留该已批准行为；没有增设旧播放命令抽屉。主会话要求的 `LaunchedEffect(active,feedFocusRevision)` 已加入，唯一 feed target 通过 `feedFocus(isFocused)` 上报真实焦点给片尾 pending-offer |
| 弹幕图层、二维码编辑、删除确认 | Danmaku.kt；SharedPlayerStage.kt `PhoneEditorDialog/PlayerDialog` | 本轮未确认有必要重做 | 保留既有行为；发送编辑框补可见焦点边框。没有移除必要错误、等待、QR有效期和取消动作 |
| 诊断支持二维码 | index.html526；app.js9600–9653；app.css1037–1053 | 将 Android 不可达的 support-page 双码页和放大流程搬成 TV 弹窗 | 恢复实际诊断入口的单张大码、微信/支付宝 method、对应标题/图片/selected、初始微信与一次返回。PlayerSupportDialog.kt `SupportDialog` |
| 下一季提示 | next-season-hint.js36–52；app.js4836–4867；app.css170–185 | 提前10秒显示，仅标题，缺少封面/季位置/资格/原偏移 | 恢复末3秒、末集、真实本源播放/全屏/无覆盖窗口/无面板的只读提示，严格缓存相邻季，完整连续目录才显示总季数；封面/标题/季位置、332宽/max44%、650高断点290宽及controls偏移全部恢复。PlayerNextSeasonHint.kt |

## 分页安全核对

1. 无显式“加载更多”；点击展开才取第一页回复，收起缓存数据但不渲染，展开可复用已加载内容。
2. 同父线程只能有一个请求，顶层/不同父线程互不撤销；同 cursor 并发被 guard 阻止；上游返回同 continuation 时截断，避免自动循环。
3. 空但前进的顶层 cursor 可自动续页。回复分页随当前聚焦线程选择，对隐藏/收起线程不自动请求。
4. 每个线程分页失败停止自动续页，显示必要错误重试动作；发布错误与顶层分页错误分开，避免“发送失败”变成列表重试按钮。
5. D-pad在有下一页的边界保留当前锚点；新行到达后只在锚点仍聚焦时进入对应线程的新行，不因另一个线程或顶层同时追加而抢焦点。
6. 关闭面板、换片源、切账号、收起后旧非可取消响应均不得覆盖当前状态。

## 新增与保留的验证

本 worker 没有运行 Gradle、MCP、ADB 或安装；主会话统一执行，不能把以下“已添加”写成“通过”。本轮仅 `git diff --check` 静态检查通过。

- PlayerViewModelTest `replyPagesSerializeAndRepeatedCursorTerminatesWithoutAButton`：重复请求串行、去重、同 cursor 终止。
- PlayerViewModelTest `collapsedReplyRequestCannotOverwriteReopenedRepliesAndFailureCanRetry`：收起/重开、非可取消旧响应、失败隔离和显式重试。
- DiscussionListRowsTest 两项：收起不渲染缓存回复、跨父线程同 reply ID 的稳定 key 唯一性。
- PlayerFocusTest `speedOptionsKeepTheOriginalCompactTwoColumnLayout`：真实倍速选项的两列坐标、320dp宽、当前倍速焦点。
- PlayerFocusTest `discussionKeepsTheOriginalRightDrawerWidthWithoutMoreButtons`：1280 CSS viewport的384dp drawer、没有续页/扫码按钮、发送仍在。
- 原有 PlayerActionLayoutTest 默认/1.2字号下的完整计数字形像素检查必须重跑，原有 PlayerFocusTest MENU恢复/隐藏播放器不抢焦点必须重跑。

## 必须设备验收的路径

- 推荐/关注/漫剧/真人剧切换，再进入剧评：频道栏、feed计数、时钟隐藏，Surface和控制区完整让位，关闭后恢复同源/同位置/原焦点。
- 专门播放器全屏与非全屏：清晰度、六倍速的右下双列布局、选中值、返回焦点；发送弹幕的输入/扫码/返回不泄露播放键。
- 评论多页、空但前进页、回复多页与收起重开：D-pad走到尾部无需按钮，新增页焦点连续；失败只出现重试不自循环；关面板/换片时晚响应不混入。
- 片尾首卡可见后30秒、手动方向/确认/媒体键、指针、失焦、退后台、关闭、选其他卡、继续/换源：倒计时只由当前有效 offer 运行一次。首图失败/慢图与两帧等待也需覆盖。
- 播放诊断初始焦点在滚动区，上下滚动、顶部支持、底部刷新/关闭均可达；建议/依据与真实 typed failure一致，缺失遥测不能显示成实测0。
- 真实截图复核 `2.3万`、`231.5万` 及更宽计数在正常/放大字号和聚焦缩放下完整显示；不以更换假数据或调整截屏几何掩盖问题。

诊断 classifier 与片尾 VM 的协作提交及主会话构建/设备验收结果，以各自研究记录与统一验证台账为准；本记录不宣称这些未执行项已经通过。

## 续轮：恢复两个 EOF 确认对话框

追加审阅确认，移除横排新增“追更/预约”按钮后，原有业务还需要两个独立确认步骤；不能把入口删除当成完整迁移。

- 追更确认来源：旧 app.js 4874–4916。仅登录、专门播放器、连载且未追更时由 VM 决定呈现；标题 `content.followOnEndTitle`、正文 `content.followOnEndCopy`、左侧“暂不追更”、右侧“追更”。取消默认聚焦；确认失败保留同一对话框并使用 `content.followOnEndFailed`。
- 下一季预约来源：旧 app.js 5190–5238。仅待上线并带有效 reservationId 的下一季由 VM 决定呈现；标题/正文 `content.reserveNextTitle/Copy`、左侧“稍后”、右侧“预约”加下一季 label。取消默认聚焦；确认失败使用 `content.reserveFailed`。
- 外观来源：旧 app.css 740–747、992 及 index.html 662。恢复独立居中确认卡，宽90%且上限540、padding30、圆角17、边框1、背景#22232c、阴影层.76、标题26、右对齐按钮gap14/min100×46，确认粉色。
- 新实现：`PlayerEndPrompts.kt::PlayerEndPromptDialog`；`SharedPlayerStage.kt` 在 `active && endPrompt != null` 时单独显示，不依赖 END_RECOMMENDATIONS 面板。捕获 `source/kind` 传给确认/取消 callback，来源/账号失效、队列顺序与关闭完全由 VM 所有者控制。busy 只禁止重复确认，取消保留；每个新 source/kind 都把焦点恢复到取消。
- VM 契约：`PlayerEndPrompt(source,kind,drama,seasonLabel,busy,failure)`、`confirmEndPrompt(source,kind)`、`dismissEndPrompt(source,kind)`。业务队列为预约→追更→相关推荐；不在 UI 复制队列或推导资格，不重新把按钮放回海报横排。
- 同轮补 active 栅栏：旧源封面 `AsyncImage` 现在要求 `active && showCover && !firstFrameReady`，未登录/加载等非播放 Home 状态不会透出此前封面。计数和 clock 未改。

新增 Android 回归 `PlayerEndPromptTest` 四项：默认取消且取消不触发确认；busy 预约仍可稍后；错误后显式确认重试；预约→追更的下一对话框重新默认取消。仍只完成代码与静态差异检查，测试执行/真实请求及设备通过记录由主会话统一填写。需要设备补验 source/context 失效关闭、busy 取消后旧响应不推进新流程、预约失败/成功/取消后追更与推荐顺序。

## 集成修复：短屏内容与独立 Dialog 初始焦点

主会话中央 build2 Android 执行发现 `PlayerEndPromptTest` 四项及倍速初始选中焦点断言失败，日志位于仓库外 `ui-review-integration-20261207/android-feature-build2.log`。没有删除或放宽这些默认焦点断言。根因是原先焦点副作用在外层 composition 执行，未与 Dialog 独立窗口获焦和布局同步；`PlayerDialogInitialFocus` 现位于实际 Dialog content 内，等待该窗口 `LocalWindowInfo.isWindowFocused` 与一布局帧后请求，每个 requester/key 仅首次执行。新确认的 source/kind 变化仍恢复默认取消，后续重获窗口焦点不抢走用户已选择的按钮。

短屏核对来源：旧 app.css 21 的 app-shell 有最小960×540画布，323/348–351 的普通 options 无短屏滚动规则；原生需额外覆盖真实640×360 TV视口。当前卡片限高为 `H−152`，扣两侧纵向padding36、heading至少44、间距12后，360高仅剩116dp，六倍速三行却至少156dp。`PlayerPanels.kt` 仅给 SPEED 内容列与弹幕 composer body 补 `verticalScroll`，保持标题固定、原位置/尺寸、两列六选项及既有扫码/发送动作；QUALITY 已有相同内容滚动，不重复修改，不加新按钮。

新增 `PlayerFocusTest.shortScreenSpeedOptionsKeepTheirLastRowAndCloseReachableByDpad`：实际 Dialog 以640×360逻辑视口运行，断言卡片208dp限高、末行按钮保持完整44dp高度，遥控下到1.5×、右到2.0×、再上行至关闭。此续轮仅静态 `git diff --check` 通过，新增及原有五项焦点测试均待主会话重编并重跑，不将旧 build2 失败记为已通过。

主会话 build4 随后确认上述原有五项焦点测试已通过；feature 共46项中只有新增短屏 fixture 失败。该 fixture 原先在父窗口覆写 Density，但 Dialog 独立 owner 使用实际设备密度，故实际自然高度248dp被错误按3px/dp换算为165.33，尚未形成360dp高约束，不能靠放宽208断言处理。现给 `PlayerPanelWindow` 增加默认空 `modifier` 并应用在 Dialog 内的 `BoxWithConstraints`；生产调用保持默认，测试直接传640×360尺寸，先断言实际内容视口宽高，再从该视口像素推导密度，保留208限高、44dp完整末行与全程遥控焦点路径。此 fixture 修正仍待主会话下一轮重编执行；没有调整生产滚动、尺寸 token 或原有焦点修复。

## 可达入口复核与播放器按钮居中

支持页面需按可达入口核对，不能以仓库中同名 desktop 页面代替。旧 app.js9625–9633 的 TV 诊断入口直接显示 index.html526 的单张大码，9611–9622 切换 method 只替换该图片的 src/alt 与标题；9600–9609 指定 method Up→关闭、关闭 Down→当前所选、左右切 method，9646–9653 一次关闭返回诊断支持按钮。新 `PlayerSupportDialog.kt` 对齐这些路径，按 app.css1037–1053 恢复遮罩.86、padding18、panel min360/内padding18×22/圆角20/背景#1d1e27、标题22、method42/gap12/粉色selected、二维码高viewport−240与原图片比例。移除双二维码并列、二级放大、重复解释文案；二维码资源及来源记录保留。新增 `PlayerSupportDialogTest` 两项覆盖单码替换、选中与初始/上下/左右焦点、一次关闭、切至支付宝后真实 Back 一次关闭，method/关闭的文字中心也做几何断言。

下一季提示使用 `playerNextSeasonHint` 纯函数与无动作的 `PlayerNextSeasonHint`：只读当前 state 与已缓存季目录，不写 VM、不请求/跳转/seek/抢焦点。当前本源已呈现首帧且真实 PLAYING、fullscreen、active、窗口获焦、无panel/确认/手机输入、末集且剩余(0,3秒]才允许；目录必须当前季唯一、相邻下一季唯一且可播/非待上线/有vid与集数，并匹配准备的下一季身份。仅完整连续目录显示总季数，缺失前季不以目录行数冒充总数。恢复332/max44%宽度、82×112封面、标题/季位置，以及650高断点290宽/76×104封面；controls隐藏和可见的右下偏移分别为28/28、112/112（短屏18/18、88/96）。提前10秒的数据准备由 VM 保留，显示阈值独立为3秒。新增 `PlayerNextSeasonHintTest` 四项覆盖时间/末集、暂停及覆盖、旧源/歧义/待上线、目录缺项；seeking 没有独立原生状态，不能虚造该观测，实际拖动中显示行为仍由中央设备验收记录。

用户后续要求统一居中：`PlayerOption`、EOF取消/确认、支持method/关闭、播放toolbar图标文字组已显式居中；外部固定/weight/min尺寸在前，`width(IntrinsicSize.Max).height(IntrinsicSize.Min)` 保持自然内容尺寸，再由内部 `Box(fillMaxSize,Alignment.Center)` 填满实际按钮内容区。评论回复/展开/删除动作的自然尺寸 Box 居中，正文/作者/metadata/标题布局保持左对齐。PlayerComposer扫码/发送使用共享 TvButton，由共享组件所有者统一修复；本 worker 不另写共享控件。PlayerAction 的计数字形自然高度、宽度测量与五角星未改。`PlayerEndPromptTest` 新增最小按钮内短文字中心几何1项，既有倍速布局测试补三个选项的水平/垂直中心断言。

上述可达性/居中新改动仅静态 `git diff --check` 通过，新增4项JVM、3项Android及原计数像素/短屏焦点回归均交主会话统一执行；没有把源码核对当成设备通过。

## Build6 焦点同步回归

主会话中央 build6 的编译、443 项 JVM 与三个 release lint 均通过；Android 61 项中，播放器仅 `movingToNextPromptRestoresCancelInsteadOfKeepingConfirmFocused` 在初始“稍后”焦点断言失败，尚未执行到下一提示切换。相同 build6 APK 在未修改源码时隔离重跑该用例，2.052 秒内通过（仓库外 `android-end-prompt-build6-isolation.log`）。其他初始焦点与按钮几何断言通过。这一证据支持测试在语义节点已出现、独立 Dialog 的原生窗口获焦回调尚未完成时提前断言的同步竞态；本轮不改已经观察实际窗口并等待布局帧的生产 `PlayerDialogInitialFocus`。

新增 Android 测试共用 `PlayerDialogTestSync.kt::awaitPlayerDialogFocus`：最长等待 5 秒，只观察唯一真实可聚焦节点已获焦，随后仍断言显示与聚焦。EOF 确认、支持 method 与倍速的初始焦点均使用此有界观察；预约→追更后也重新等待并验证默认取消，确认按钮保持未聚焦。没有人工 `requestFocus`、固定 sleep、时钟快进或移除焦点断言；遥控确认/取消/切换、几何与末行完整性验证均保留。该测试同步修正仅静态检查，实际结果等待主会话 build7，不能以隔离旧 APK 的成功代替新 suite 通过。

所有权补记：下一季提示纯函数及专属测试已交 `ui_integrated_check`，VM 也由相应所有者处理。复核确认旧提示仅读缓存季目录，先前记录“保留提前 10 秒提示请求”已被纠正；移除的是提示专用网络 lane，真实媒体预取和 EOF 关系请求保留。此后本 worker 不再修改这些交接文件。
