# Final integration check — native TV and all-tab UI

日期：2026-12-07。审查者：`ui_integrated_check`（已派发的 Trellis check 子代理）。本记录是集成静态复核和中央执行证据复读，不是最终 UI / 交付通过证明。

当前状态：中央build13已实际通过 **457项JVM（core284/feature146/app27）、三模块release lint与全部APK/测试包构建**，86.4秒；本子代理已复读最终exit与定向Android最终exit：**AppSidebar6/6（11.3秒）、LibraryReturn3+DiscoveryMode7共feature10/10（23.9秒）全部OK**，process_exit0且assertions_passed=true。保留build12完整feature73/core8成功证据，未把build13的10项定向结果冒称全feature重跑；既有未变TV Intent2项不重复运行。build12两项startup显示断言失败已由本轮原断言保留的延迟start两项及新增prestart两项实际关闭，日期4项新JVM和受影响页面定向测试亦已通过。build11复制旧APK及中断instrumentation仍明确INVALID，不作为新证据。**本子代理报告冻结，未发现剩余生产实现阻断，不扩展审计或测试**。最后提交与交付由主会话收尾；工作树快照不冒充最终干净检出或完整UI矩阵证明。

## Scope and evidence ownership

- 当前审查树为 `v2`、`HEAD=f9e6a9728235cd230a5e626f8771db7bb9203e8a` 之后的工作树。`f9e6a97` 的干净构建证明只覆盖当时的冻结候选，不覆盖本轮用户反馈后的改动。
- TV UI 唯一对照基线为 `dbe3517887cb53556340bcdb549e4fda80b18e8f`；外部只读导出在 `/Users/saki/Downloads/hongguo-tv-reference/ui-review-baseline-dbe3517/`。实际可达 DOM、事件、显隐和 CSS 一起构成旧行为依据，不能将死 DOM、翻译 key 或其他平台入口当作 TV 功能。
- 已按 `check.jsonl`、PRD、design、implement、`get_context.py --mode packages`（单仓、android 层）与 Android index 的 Quality Check，复核 app/core/feature/native/mpv、构建与发布脚本、workflows、rules、source-kit、存储迁移及裁剪/交付引用。具体范围见下表。
- 主会话是唯一 Gradle / ADB / MCP / 模拟器执行者。本子代理未启动这些工具，未修改外部证据与交付目录，也未提交 Git。自己的安全本地修复已报告主会话并冻结；不并写其他 owner 的 PlayerViewModel、面板、诊断、AppRoot、Gradle 或文档。
- 使用的分包审查记录：`pagination-ui-parity-review.md`、`ui-home-sidebar-review.md`、`ui-discover-detail-layout-review.md`、`ui-library-account-settings-review.md`、`ui-player-comments-review.md`、`player-diagnostic-parity-review.md` 和 `ui-tab-acceptance-matrix.md`。分包记录是时间点证据，后续修正应以当前代码与最终实测为准。

## Findings fixed by this reviewer

### 1. Stop endless continuation after three nonproductive catalog pages

- 文件：`feature/src/main/kotlin/rocks/aston/hongguotv/feature/discover/DiscoveryState.kt`。
- 问题：原生 `CatalogUiState.loaded` 直接采用后端 `hasMore`。当后端 cursor 持续前进、但响应只含空项、无效 ID 或已显示身份时，移除“加载更多”后的自动续页可能不断请求。旧 `ui/pagination.js:60–85` 对每页去重后新增身份计数，并要求 `emptyPages < 3`。
- 修复：在页面渲染状态记录连续无新增页数；新增有效身份或新查询重置计数。第三页后终止自动续页，同时保留 repository 返回的实际 cursor 和元数据，不设计统一数字页码，不新增按钮。
- 回归用例：`DiscoveryStateTest` 新增三项，覆盖三页空结果、重复/无效身份、出现新身份与重新查询重置；原“一页空结果保留续页”用例保持。
- Player 评论与每个父评论回复的同类上限由现有 PlayerViewModel owner 负责，已向主会话交接，未越界并写。

### 2. Prevent automatic retry loops after library continuation failure

- 文件：`feature/.../library/LibraryRoutes.kt`、`LibraryViewModel.kt`。
- 问题：列表 observer 没有错误门禁；追加请求失败后，继续移动/滚动可再次自动请求同一 cursor。旧 pager 在 `p.error` 存在时等待显式重试。
- 修复：续页 observer 跟随 `hasMore/loading/loadingMore/failure` 重启并在错误时退出；`loadMore` 在有 failure 时不发请求。保留显式 `retryMore`，重试同一真实 cursor，并复用既有 busy 门禁；界面既有 Retry 指向该入口。
- 回归用例：`LibraryViewModelTest.failedContinuationRequiresExplicitRetryAndKeepsItsCursor` 覆盖错误后四次自动调用无新增请求、显式同 cursor 重试、请求中再次调用不并发、成功后正确合并。
- 没有给 Library 引入新的空结果自动泵：生产远端关注/预约 repository 先取得完整有限快照，再做本地页切分，首个空本地页仍带后续页的假设不适用于该实现。

### 3. Remove obsolete load-more asset notice

- 文件：`core/src/main/assets/designsystem/NOTICE`。
- 问题：NOTICE 仍宣称原生目录新增显式 `content.loadMore` 操作，与已恢复的旧 TV 无按钮交互矛盾。
- 修复：只删除该过时说明一句，保留旧语言数据、OpenCC 字典、来源和许可证说明。

以上六个文件的本子代理增量已冻结；并不拥有这些文件中其他实施者的更早 UI / 业务修正。新增四项 JVM 已纳入后续中央冻结执行。`git diff --check` 实际通过。

### 4. Remove the hint-only late metadata request

- 文件：`feature/.../player/PlayerViewModel.kt`、`PlayerNextSeasonHint.kt` 与对应两个 JVM 测试文件；主会话在原owner冻结后明确移交这四个文件的限定修复范围。
- 问题：旧的原生 tick 在末集剩余10秒时另调用 `series.nextSeason`，而新3秒纯展示 helper 仍要求该请求写入的 `nextSeasonHint`。旧 `next-season-hint.js:36–52` / `app.js:4854–4867` 只消费选剧时已有的季目录，明确不为提示请求 metadata、媒体、计时、焦点或播放。该迟到请求还只检查 seriesId/context，不能用它假称当前generation的缓存展示。
- 修复：删除仅为提示服务的10秒请求、job/sentinel及其清理代码；保留媒体 `maybePrefetch`、真正 EOF 的 `series.continuation` 关系读取、预约所用 `nextSeasonHint` 状态和既有 source/account fences。展示直接从 `s.seasons` 选择唯一当前季与严格下一季，拒绝空ID/待播/不可播/不完整可播元数据，仍只在正在播放的末集剩余>0且<=3秒时显示。
- 测试：纯 helper 不再设置请求结果来模拟缓存，并新增“EOF提示元数据不能取代 cached selector”用例；VM 新增真实 ticker 用例，在末10/3/1秒断言季目录只读一次、relationship请求零次、3秒提示正常出现，随后发送真实当前source的EOF事件仍读取 continuation 并自动播放下一季。
- 四个文件已重新freeze，`git diff --check` 通过。新用例已纳入中央build6与build7b的成功JVM执行；最终实际UI提示仍需有相邻可播季的样本。

## Full-scope static review

以下结论只表示已读到具体实现和契约路径，不表示像素、真实服务或物理设备通过。

| 范围 | 当前代码路径与复核结论 | 仍需中央验收的边界 |
| --- | --- | --- |
| App / 模块 / 构建 | 三个 Gradle 模块依赖保持 `app → feature/core`、`feature → core`；构造注入、StateFlow 和 typed repository/navigation contracts。模型 ID 为 String、位置/时长为 Long 毫秒。manifest minSdk34、必需 leanback、可选触屏与 TV launcher 均有相应 APK 校验。 | 最终同提交干净构建、APK 声明/签名/ABI/对齐、安装结果。 |
| 共享播放器激活 | `AppRoot` Home activation 要求非 loading/loginRequired/failure、非空结果、当前选中项、账号 context、推荐模式和 selection revision 同时匹配。`setVisible(false)` 隐藏视频、暂停、清理预取并刷进度。固定位置单个 stage / Surface 宿主保留。 | 播放推荐后切游客关注，实际旧音视频/进度停止；快速切频道/后台返回不能复活旧媒体。 |
| Home / rail | 四频道与换一批、选中与焦点分离；空/游客/错误hero不新增按钮；Up/Down/rail入口与继续观看按旧布局处理。root已将Back统一为当前选中rail，Statistics归属history。`AppNavigation.start` 为5种startup偏好产生一次匹配rail请求，首次外部play清该请求。末轮AppSidebar仅在仍获焦且viewport已测量时，等一布局帧重新reveal，不重新requestFocus。 | Back已静态/build8 app4及真实Radar/Calendar通过；startup映射/外部play的JVM在build12/13通过，build12两项显示失败已由build13 AppSidebar6/6实际关闭，含延迟start与Activity prestart两组4项startup。全入口/双rail/双视口边界仍按matrix。 |
| Search / 分类 | 搜索输入、浮动建议、固定历史 label/clear、猜词换行、热搜两列、筛选与结果在旧整页滚动结构内。输入Down在编辑器前转到实际首建议/扫码，Up回当前rail，Left/Right仍编辑。独立suggestionGeneration在edit/dismiss/search/account切换时失效旧任务；空/失败响应关闭实际popup，Back只拦截非空可见建议/手机Dialog。类别切换保留显式all值并清依赖筛选；无额外搜索/加载更多按钮。 | 新代次JVM及方向键/真实popup/返回来源Android用例均在build7b通过。主会话另报告实际MCP空输入Down→扫码、扫码Up→输入，关闭系统IME后Up→rail符合预期。真实建议类型和完整同viewport视觉仍按matrix逐项记录。 |
| 排行榜 / 新剧 / 日历 | 全 workspace 使用同一滚动容器；推荐/热播筛选默认收起并在页内展开，其他 direct board 直接显示其 inline 选项；日期/标题与卡片一起滚动。独立 endpoint cursor 与 queryKey 保留。 | workspace、模式焦点与文字居中Android用例已在build7b通过；真实selector各分支及完整对照仍按matrix取样。 |
| 自动续页 | near-tail 与末行 Down 通过真实列表布局触发；焦点延续到新页同列；loading/failure 门禁保留；显式失败 Retry 与正常状态自动续页分开。Catalog 增加三页无新增上限。 | CatalogPaging / SearchDiscovery / Library等Android及三页上限JVM已在build7b通过；服务端真实多页不由fake证明。 |
| 详情 / 演员 | 普通对话框为自然高度、最大88% viewport；body 使用非强制填满的权重。小评论/related/演员作品不会仅因旧固定权重而撑满；季/集区保留有限高度。专用 Player drawer 在 <=800dp 全宽、较宽时320宽，与视频让位一致；普通 Home 详情仍完整。 | 自然高度、演员与相关居中Android用例已在build7b通过；完整实际样本/双视口仍按matrix。跨窗口不能断言全局唯一isFocused。 |
| Library / Account / Settings | 关注/预约、收藏/点赞、历史管理/清空、统计、通知、登录方式与账号操作，保留旧入口和内容语义；单项移除/清空确认按原可达行为恢复。Settings删冗余说明仍保留作用范围/资源成本；AVAILABLE含目标version且不重复，其他下载/校验/安装阶段继续显示目标version。许可证正文有独立焦点/D-pad滚动。统计精确origin/初焦Back及通知entry一次初焦均已复查。 | 许可证、按钮居中、统计/通知新增测试与Player返回不抢焦已在build10b73项Android通过；root另报告真实Stats入口/Back及游客Notifications初焦/Back通过。真实登录/写入/手机/安装器完整路径不能由受控UI代替。 |
| Player 控制 / 计数 | 收藏 outline/filled 五角星与选中/无障碍语义保留。三项计数按实际19sp SemiBold 最大文本宽度+18dp（最小66dp）统一；自然最小69dp高、单行不换行，保留 `万`。弹幕限制当前接受 source 且在 viewport 外层裁剪。 | 旧完整字形正负像素测试证据可说明原修复，最终候选仍需同密度可见数字/焦点截图。 |
| 评论 / 回复 / options | 原评论右抽屉、独立回复展开/收起与分页、composer 固定底部；错误重试、登录动作和本人删除确认均保留。短屏 SPEED 与 DANMAKU body 已由 UI owner 改为内部滚动，heading 不动；QUALITY 原有滚动保持。Dialog 采用实际 LocalWindowInfo 获焦后一帧的一次性初焦。 | 当前短屏options/初焦/居中Android用例及评论分页JVM已在build7b通过；真实评论本人删除/发送仍需对应账号。 |
| EOF / 下一季 / 完结推荐 | 继续播放按当前 source/session/account/generation 约束；隐藏/后台 EOF 延后到可见恢复；单继续任务避免协作取消延后时并发覆盖。下集/已知下一季优先，跟随/预约确认有来源与账号 fence，默认取消；完结卡片来自真实 related，过滤当前/待播/不可播/重复。30秒计时在封面、布局与首卡焦点准备后启动，输入/失焦/后台/换源取消。3秒提示只读已有季目录，额外的10秒hint请求已移除。 | 片尾、评论分页及hint/ticker JVM、当前Dialog默认焦点Android均在build7b通过。受控组件不能代替账号真实写入或真实相邻季提示样本。 |
| 诊断跨层 | typed transport reason 与真实读取字节数由 network/provider 产生，null 保持未知；没有把原始异常消息匹配或未知字节变成0。loopback 记录实际发出的HTTP状态，发出200后的body中断不伪造502。current media/source ledger 有界且匹配当前源；preceding range failure 只作受限佐证。C3直出路径不推荐软件逃逸。 | 新诊断core/feature JVM已在build7b通过；真实当前source故障向量与物理设备统计仍按matrix。缺失的设备统计保持未知。 |
| MPV / media / native | 单 decoder、Surface/source epoch、stop fence、旧 lease 生命周期、C3 精确 allowlist、主解码器复用和 demux-only prefetch 保留。Range/CENC/缓存/validator 与取消路径有对应测试。pins/source-kit/JNI 三 ABI 构建消费者引用保留补丁、来源、许可证；未创建第二播放器进行预热。 | 真实 C3/MEMC/保护硬解/复用与 Linux 全上游源码重编译未由模拟器/重链接证明。 |
| 账号 / 旧数据 / 动态规则 | 保留旧路径和 SharedPreferences；秒→毫秒用精确十进制、uint64序号用 BigInteger，保留未知字段、未激活账号与原始字节。Chromium reader 仅升级允许的 loopback origins/键、无应用 bundle/网络。signed rules 使用精确字节/既有 trust key、有 CPU watchdog；JS 仅必要动态规则和手机输入页。 | 同包同签升级证据按已有独立记录，不扩展到真实账号、缺失namespace、进程死亡和所有远端写入。 |
| 清理 / 交付引用 | 旧平台产品/build/test消费者删除与 native 来源提取配套；不建立 legacy/backup/old 堆积。忽略APK/so/build/cache/decompile/raw请求；原始参考在仓库外。CI/release/rules/软件依赖/source-kit脚本指向当前 Kotlin/Gradle/native 结构；未用lint baseline掩盖错误。 | 最终工作树提交后干净检出、交付 docs 更新和 source/archive 哈希绑定；私密原样本/旧二进制不能入仓。 |

## Final increment static review (through build13 startup reveal candidate)

- **模式焦点与缓存分离**：`DiscoveryViewModel` 的一次性请求由递增id、pageKey和focusKey组成，不进入 `pages` 缓存。`selectMode` 只为真实mode点击建请求；页面替换时 `DiscoveryRoute` 先要求route/state pageKey匹配，再挂载对应workspace。`readyModeFocus` 先滚动heading入composition并等待frame，heading再等待requester布局，CAS消费后只请求一次；迟到Radar/Calendar数据和刷新不会重新触发。账号替换、Back、sidebar和未挂载target通过请求比较及route-owner attach/detach清理，旧owner不会把新owner清空。新 `DiscoveryModeFocusTest` 七个用例以真实 `SaveableStateProvider`、保留VM、导航栈、延迟repository验证这些边界，已包含在build7b71项Android全通过；主会话另报告实际official→Radar跨数据加载后heading仍获焦，真实取样为官方100条/增长804条。这一实际样本不扩大为全部筛选/完整榜单通过。
- **搜索请求与不可见popup**：五项新JVM覆盖空/失败时不破坏结果、同词旧空/失败不能关闭新响应、账号revision替换、popup未出现时dismiss后迟到结果不能重新打开；新Android路径真实从 `BasicTextField` 输入Down/Up/Left/Right，建议Up与Back、无结果/失败的一次Back返回rail。没有只断言state然后冒充遥控行为。
- **内容居中与窗口初焦**：重新读取共享 `TvButton/TvChip/TvAccountAction` 的intrinsic外框和填充content布局，保留自然宽/固定宽和原padding，不给所有按钮无条件fillMaxWidth。图标+label、徽标组和多行label按同一组居中；业务正文、输入与国家列表仍按旧语义对齐。`LibraryControlAlignmentTest` 已将未合并label限定在Button祖先内，避免把Home标题“推荐”误当按钮文字。`PlayerDialogTestSync.awaitPlayerDialogFocus` 等实际focused语义节点出现，没有替生产调用 `requestFocus`；生产helper仍在Dialog内容内观察实际windowfocus并等待布局frame。build6的测试选择器/异步观察失败已由build7b完整Android成功结果关闭，而非凭源码推断。
- **build8侧栏返回修复（root所有）**：真实MCP发现Radar Back回到历史 `rail:home`，违背旧 `app.js:3590` 的 `activeSidebar()`。AppRoot现从导航栈最后一个非Player目的地计算唯一 `sidebarDestination`，展示选中与 `sidebarFocusKey` 共用 `sidebarSelection`，各内容Back/onSidebarFocus显式request该key。`SidebarSelection` 仅改internal供同app复用，没有新增跨模块契约；Radar→ranks、Calendar→new、Statistics→history语义一致，Statistics优先 `navigation.back()` 关闭自身，保留既有origin恢复。已读取AppNavigation栈/overlay/back路径和旧JS确认边界，未发现新阻塞。build8标准gate已exit0，app4项Android实际通过，root后续报告真实Radar/Calendar Back也分别回正确rail。
- **末轮Library四文件（只读）**：统计入口携带精确 `NavigationOrigin("library:HISTORY", FocusKey(..., "statistics", "library:statistics"))`；StatisticsRoute一次composition/account初焦Back，效果不依赖统计流revision，刷新/题材切换不重启。两个新增Android测试以真实导航栈与route替换、遥控确认/Back，覆盖统计再次进入、精确入口返回、数据刷新不抢图表/题材tab焦点，以及通知初始选中tab/保留详情行刷新；已纳入build10b73项全部通过。root另报告真实Stats初焦Back、硬件Back准确回History:statistics、游客Notifications初焦更新tab/Back Following rail均通过。
- **本轮发现并交原owner修复的通知Player返回抢焦**：初版NotificationsRoute每次重挂都等frame后request顶部tab，会在 `playNotification → Player → Back` 覆盖root已恢复的 `notification:<id>`，而原刷新测试不卸载route。已向root/`center_library_home`报告并复检其修复：`NotificationsUiState.entryFocusRequest: Long?` 由真实 `openNotifications()` 或owner reset递增产生，route捕获owner/request，等frame后CAS消费并只请求一次；刷新保留null，`playNotification/openNotification/openFollowTab`先清未消费意图，故播放器/详情返回不重新制造初焦。新增扩展测试真实Following→Notifications→Player卸载→Back恢复 `notification:update-1`，再等两帧仍保焦、最后再次真实进入Notifications仍初焦tab。已核实生产只有该openNotifications入口，未引入框架/公共跨层接口。**已由build10b实际Android成功关闭；修复归原owner，本子代理未越界写生产。**
- **末轮Settings/三locale精简（只读）**：不再显示IDLE更新占位、侧栏/启动页/语言/弹幕尺寸等重复解释，公告body与summary相同不重画；保留预取资源成本、竖屏模糊成本和设置作用范围这类影响用户选择的信息。规则AVAILABLE改独立 `repair.available`，避免误套“公告未取得规则”的状态；三locale各1408键，仅新增该key、没有删除键或更改变量占位，JSON实际解析通过。更新AVAILABLE的notice已含target version，删除重复版本行；其余有release的下载/校验/READY/安装阶段仍保留 `release.versionName`，失败/操作按钮不受文案改动影响。另读旧 `dbe3517:core/cmd/hongguotv/playback_repair.go` 确认 `restore` 与 `disable` 都是 `setEnabled(false)`，现存repair toggle保留旧能力；移除原生额外历史artifact rollback按钮没有删除旧TV可达业务。未发现新阻断，最后版本行已纳入build10b成功gate；不扩为实际系统安装通过。
- **末轮startup初焦及本子代理发现的外部播放顺序保护**：`AppNavigation.start` 将5种StartupPage同时映射destination与对应rail key，一次写入 `restoreFocus=FocusKey("rail",key)`，既有started门禁阻止重发/覆盖显式导航；root按既有一次request/consume处理，首DPAD_RIGHT从当前startup rail进入内容。新增2项Android以真实AppSidebar/registry验证History/Favorites初始选中/聚焦/可见、首Right进入内容且重调start不抢焦，JVM覆盖全部映射、重复start与先显式导航后延迟start。本子代理读取MainActivity发现真实顺序还包括 `start(pref)→consumeLaunchIntent→play`，首次play原copy会带入新的startup rail；原owner现已将首次play也显式 `restoreFocus=null`（与替换Player分支一致），新增JVM同时覆盖null与精确History卡origin，经play/请求消费/Back检查正确栈及唯一实际origin。该顺序保护已纳入build12 JVM通过；startup两项Android聚焦/选中断言通过，但随后`assertIsDisplayed`失败，不能以JVM或真实History的单样本通过核销。
- **build12失败后的startup可见性限定修复（原owner、只读）**：AppSidebar在`verticalScroll`前用`onSizeChanged`取得受约束的nav viewport高度；RailButton用各自`BringIntoViewRequester`，effect仅依赖`focused/scrollViewportHeight`，已获焦且高度>0才等一布局帧，并再次确认仍获焦后`bringIntoView()`。失焦或新高度会取消旧effect，不新增焦点请求，不更改共享registry或全局pivot，原nearest-edge及focus-ring留白仍保留。此路径覆盖首次焦点早于placement、延迟start从Home切History/Favorites同时加入继续观看而缩小viewport；滚动位置自身不是effect key，不形成循环。原`assertIsFocused().assertIsSelected().assertIsDisplayed()`与首Right/重复start断言保留，新增Activity在composition前真实`start`的两项用例，未通过删除断言规避失败。静态复查未发现新阻断；build13 AppSidebar6/6实际通过（含4项startup），关闭build12两项显示失败。
- **日期`yyyy/M/d`的8文件限定增量（原owner、只读）**：已读取新`core/designsystem/DateFormats.kt`及4项JVM、LibraryRoutes、LibraryStatistics、DiscoveryRoute、SettingsRoute和两个Android测试调用/fixture。helper仅接受`LocalDate`或epoch毫秒，使用不可变`DateTimeFormatter`与`Locale.ROOT`输出不补零的年/月/日；`HH:mm`保持24小时，规则检查时间显式保留`HH:mm:ss`。默认`ZoneId.systemDefault()`在每次调用求值，不缓存设备时区；预约列表与日历发布时间继续显式`Asia/Shanghai`。History/favorites/likes及通知按设备区展示，Stats正文/无障碍与Radar状态使用全日期；chart和calendar窄格保留`M/d`，没有把年字符串塞入窄日期控件。Stats持久化`WatchDay.day`、选中值与focus key仍ISO，日历query/date/focus key仍BASIC_ISO，未更改存储、接口或秒→毫秒换算。Radar展示新`LocalDate.parse`的输入在生产`RadarRepository.parseRadarRanks/parseRadarGrowth`已通过`validDate`，磁盘缓存也走该parser；不是直接解析未验证网络文本。DiscoveryModeFocusTest雷达fixture改为契约内ISO日期，LibraryReturnFocusTest只把展示selector改为numeric date，真实焦点key不变。4项JVM分别覆盖跨locale数字次序、运行时设备时区变更、固定上海区和年界/秒精度，均恢复全局Locale/TimeZone；本子代理未执行测试；build13中央core284已包含4项日期JVM且457项全部通过，LibraryReturn3/DiscoveryMode7定向Android亦通过，未发现新静态阻断。
- **全范围回查**：本轮继续用当前diff/status核对app/core/feature/native/scripts/workflows/rules/source-kit/存储迁移/裁剪与交付引用，未出现逆向Gradle依赖、重建Go/WebView业务运行时、第二预热解码器、恢复旧平台、额外可见More/export/QR层等越界变化。未发现需要更改公共接口或扩大架构的新增生产阻塞。

## Findings not fixed here / hand-offs

1. **末轮startup可见性已关闭**：build12的2项startup Android显示断言真实失败已由build13 AppSidebar6/6关闭，包括原延迟start断言与新增Activity prestart两项；无剩余startup已知阻断。build11复制的旧APK与中断测试仍明确INVALID，未用于核销。
2. **最终公共UI与干净交付边界**：build13已通过457JVM/三release lint与16项定向Android；build12完整feature73/core8通过证据保留，未宣称本轮全量重跑。root真实Radar/Calendar/Stats/游客Notifications相应返回路径已有记录。其余publicUI矩阵、最后提交干净检出及交付绑定由中央记录，不扩大已验证范围；用户要求快速收尾，不为本报告继续新增审计或重复测试。
3. **spec与文档已同步，但记录不是运行证据**：主会话已新增 `paging-and-scroll.md`、`player-completion-and-diagnostics.md`，并同步index/navigation/playback；三页上限、error Retry、窗口初焦、drawer/短屏、3秒纯缓存提示、单QR、搜索/模式焦点及intrinsic居中契约均已实际读取。`docs/native-playback.md` 的旧双QR/放大描述亦已修正。本子代理不并写主会话文档；新required-test清单不等于新执行PASS。
4. **交付和完整 UI 矩阵仍未闭环**：全部tab、语言/账号状态、同数据同视口对照及最后干净构建由主会话统一核销。`ui-tab-acceptance-matrix.md` 的待测项不得因本静态表或JVM通过改成UI PASS。
5. **日期限定增量已通过中央门禁**：用户要求`yyyy/M/d`，8文件静态复查无阻断；build13 core284包含4项新JVM，LibraryReturn3/DiscoveryMode7定向Android通过。build12旧英文日期样本仅代表修正前快照，不冒充最新日期截图；完整页面视觉范围仍以matrix为准。

未发现需要在已冻结其他模块中再扩大架构或重新设计公共接口的明确问题。没有将旧源码中仅可选诊断字段、未采到的动态项或测试 fake 状态推成新的产品能力要求。

## Actual verification read at this review point

外部证据根目录：`/Users/saki/Downloads/hongguo-tv-reference/ui-review-integration-20261207/`。本子代理只读这些文件。

| 证据 | 实际结果 | 精确范围 / 限定 |
| --- | --- | --- |
| `integration-build-1.log` | 失败 | WIP并发落盘窗口的 `precedingRangeFailure` 未解析；字段随后已落。保留真实失败，不当最终构建结论。 |
| `integration-build-2-exit.json` / `.log` | exit0，BUILD SUCCESSFUL，2m20s | `:core:testDebugUnitTest :core:lintDebug :app:assembleRelease :feature:assembleDebugAndroidTest :app:assembleDebug :app:assembleDebugAndroidTest`；标注 EOF fixtures 仍在进行。 |
| `jvm-lint-build3-exit.json` / `.log` | exit0，BUILD SUCCESSFUL，1m29s | `:feature:testDebugUnitTest :app:testDebugUnitTest :feature:lintDebug :app:lintDebug`；标注 discussion paging 仍在进行，非最终冻结验收。 |
| `jvm-counts-build3.json` | core280 + feature126 + app23，0失败/错误/跳过 | 合计429来自各当时 XML；core来自上轮、feature/app来自build3。不能自行扩大为最后所有修复均已覆盖。 |
| `android-core-build2.log` | OK，8项 | Android API34 当前测试包；没有运行真实账号写入。 |
| `android-app-build2.log` | OK，4项 | TV启动协议；不等于全页面 UI。 |
| `android-feature-build2.log` | 45项，10失败，后续已关闭 | 历史中间失败，不是当前FAIL。 |
| `build2-apks/manifest.json` | 产物存在且记录哈希 | 明确标注 working-tree integration snapshot / not final delivery；release SHA256 `4070ba479edfb7e776ed065851a1d757590363a0189cba6de6e88135b8063347`。不是最终交付 APK。 |
| `jvm-ui-build4-exit.json` | exit0，feature134项通过 | 加上core280/app23共437；已包含片尾28项、评论分页7项和本代理此前Catalog/Library回归。 |
| `frozen-build5-exit.json` / `.log` | exit0，BUILD SUCCESSFUL，84秒 | 同一冻结工作树执行三个模块JVM、三个release lint、feature Android测试包与release APK；不是最终干净检出，也不包含后续居中/support/hint增量。 |
| `android-feature-build5.log` | OK，47项 | build2旧10项和build4短屏fixture失败已关闭；包括修复后的许可证正文D-pad测试。 |
| `build5-apks/manifest.json` | 冻结验收快照，非最终交付 | release SHA256 `239008c61639814488495eae767cf8fa67ab3f5bc1c751ad9c1bfa05f8ee8ff6`，测试包SHA256 `6d606c0ae45f71b6b4383c1cb37fec518bfee906cd526a263250c75515bc157c`。 |
| `frozen-build6-exit.json` / `jvm-counts-build6.json` | exit0，core280+feature140+app23=443，0失败/错误/跳过 | 三release lint、release/debug和feature/app测试包构建通过，包含cached hint和内容居中快照，尚非最终干净检出。 |
| `android-feature-build6.log` | 61项，3失败，中间历史结果；build7b已全部关闭 | 两项Home居中测试因未合并label匹配到同文案标题而歧义，一项EOF提示测试在Dialog异步获焦前断言。修正祖先约束/实际Dialog焦点观察后，build7b最终71项全部OK。 |
| `frozen-build7-exit.json` / `.log` | exit1，52秒，新测试编译失败，build7b已修复通过 | `SearchDiscoveryFocusTest.kt` 漏 `assertFalse` import，主会话补入。没有对应生产编译失败。 |
| `frozen-build7b-exit.json` / `jvm-counts-build7b.json` | exit0，40.8秒，448 JVM全通过 | 同次执行core280/feature145/app23、三release lint、core/feature/app测试包与release/debug构建；状态明确为working-tree snapshot，非最终clean checkout。 |
| `build7b-apks/manifest.json` | 新冻结快照存在且记录哈希 | release 74,991,835 bytes，SHA256 `24b210bb16a08920a3496034393304be80e8e4331f0dd2c1014c700825d315b5`；feature测试包 `0105003d2116ddbd53999d211df00de289619fbe09d42e2cbb9a59e25c8e7833`。不将snapshot命名成最终交付APK。 |
| `android-feature/core/app-build7b.log`与各`-exit.json` | feature71/core8/app4全部OK | 已实际复读三个最终exitJSON：process_exit0、assertions_passed=true，feature106.7秒/core2.2秒/app6.9秒。共83项Android；不是完整业务账号/物理TV证明。 |
| `frozen-build8-exit.json` | exit0，27.9秒 | 侧栏返回限定修复后，三模块JVM、三release lint、三个Android测试包、release/debug构建同次执行通过；仍为工作树快照，不借用build7b Android宣称新Back行为已测。 |
| `android-app-build8.log` / `android-app-build8-exit.json` | app4项OK，process_exit0、assertions_passed=true，6.4秒 | 最新侧栏root修复的app测试执行结果；真实Radar/Calendar Back由root另行MCP复测报告，不将4项自动化扩展到所有公共页面。 |
| `frozen-build10-exit.json` | exit0，68.7秒，中央报告448JVM/三release lint通过 | 已实际读同次command含三模块JVM/三release lint/三个Android测试包/release/debug；包含通知entry token及两个新Android用例的编译。最后Settings目标版本一行随后补入，build10b已通过；本次编译记录不替代后续Android执行记录。 |
| `frozen-build10b-exit.json` / `jvm-counts-build10b.json` | exit0，56.1秒，448JVM/三release lint通过 | 已实际读core280/feature145/app23、失败/错误/跳过全0，以及全部APK/测试包成功构建command；包含Settings最后版本行与通知entry token。仍为working-tree snapshot。 |
| `android-feature/core/app-build10b.log`与各`-exit.json` | feature73/core8/app4全部OK | 已实际读三个最终exitJSON，process_exit0、assertions_passed=true；耗时分别114.6/2.0/6.5秒。两项新增统计/通知真实栈测试与通知播放返回回归已关闭；startup新测试不属于此快照。 |
| `build10b-apks/manifest.json` | 同快照APK哈希已记录，非最终交付 | release 74,991,414 bytes，SHA256 `ed1b8e0fd1181acb5f72bcaf7f5f98c3a5a76d12c29e3dd5d2e3889d025b6d02`；feature测试包 `b028a32ce710a59c19bf46546b209d58792bedb2ea9644f806c698b3a395fb16`。 |
| `build11-apks/INVALID-STILL-BUILD10B.txt` | INVALID，不计为新验证 | 明确构建在APK任务前失败，复制产物与build10b字节相同；该目录及中断的build11 instrumentation均不是新执行证据。 |
| `frozen-build12-exit.json` / `jvm-counts-build12.json` | exit0，55.9秒，453JVM/三release lint通过 | 实际读core280/feature146/app27，失败/错误/跳过全0；全部APK/测试包构建command通过。包括startup映射与真实start→外部play请求清理；仍为working-tree snapshot。 |
| `android-feature/core-build12.log`与各`-exit.json` | feature73/core8全部OK | process_exit0、assertions_passed=true；分别116.8/2.2秒。未扩大为新增AppSidebar布局修复已运行。 |
| `android-app-build12.log` / `android-app-build12-exit.json` | 6项中2失败，旧4项通过 | process_exit0但assertions_passed=false，8.9秒。History/Favorites两个startup用例在聚焦/选中通过后`assertIsDisplayed`失败；保留真实失败，后续布局reveal候选待build13。 |
| `manual-public-ui-build12.json` | 实际公共页面取样，范围有限 | 已读取1920×1080/density320/zh-CN/guest的4条记录：History冷启动rail focused+selected且完整可见；游客更新tab一次初焦、单登录状态无重复error/retry；Back返回当前Following rail；Settings控件居中与说明精简。真实History样本不抹去startup fixture失败，旧英文日期需后续日期lane修正。 |
| `frozen-build13-exit.json`，中央最终JVM统计 | exit0，86.4秒，457JVM/三release lint通过 | 已复读exit与完整command，中央实际统计core284/feature146/app27；含4项日期JVM，全部APK/测试包构建通过。仍为working-tree snapshot，未写成最终clean checkout。 |
| `android-app-build13-exit.json` | 定向AppSidebar6/6全部OK | 已复读process_exit0、assertions_passed=true，11.3秒；含原2项rail、原2项startup及新增2项prestart，关闭build12显示失败。未重复未变TV Intent2项。 |
| `android-feature-build13-exit.json` | 定向LibraryReturn3+DiscoveryMode7共10/10全部OK | 已复读process_exit0、assertions_passed=true，23.9秒；不将定向10项扩成完整feature73本轮重跑，后者保留build12结果。 |
| 三locale JSON与变更key/占位核对 | 通过（本子代理实际只读脚本） | zh-CN/zh-TW/ja-JP各1408键；每份新增`repair.available`、移除0键、9键值变更、placeholder mismatch0。没有运行Gradle或设备。 |
| `git diff --check` | 通过 | 本子代理修复后的本地实际命令；不替代编译/运行。 |

报告最终冻结：统一JVM/三lint、末轮Android失败复验与日期定向门禁已通过；未发现剩余生产实现阻断。主会话按用户快速收尾要求完成正式本地提交和交付记录，明确干净检出、UI matrix、物理TV/账号等各自实际边界；本记录不将未执行项写成通过，不追加审计或重复测试。

root最后报告build13真实History日期、四张封面与startup History焦点已有截图和层级记录：外部`manual-public-ui-build13.json`、`history-date-and-covers-build13.png`。该实际取样由中央执行并记录；本报告至此冻结，后续干净检出结果单独进入中央外部最终报告。
