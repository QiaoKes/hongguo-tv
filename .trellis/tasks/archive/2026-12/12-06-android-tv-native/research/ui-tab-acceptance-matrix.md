# 统一 TV UI 逐项验收矩阵

日期：2026-12-07。初版整理旧 TV 真实可达结构与当前入口，当时全部待测；现按下节真实证据逐行增量登记。本文作者仅只读汇总主会话已执行的日志、层级和截图，本轮未启动 Gradle、设备、ADB 或 MCP。**部分实测、仅受控 UI 通过和整行完成是不同结论；测试总数通过不等于144行 UI PASS。** 源码行号保留为审查时锚点，变更后优先按函数名定位。

## 来源与填写规则

- 旧基线唯一采用 dbe3517887cb53556340bcdb549e4fda80b18e8f 的 Android TV 可达 UI，外部只读导出：/Users/saki/Downloads/hongguo-tv-reference/ui-review-baseline-dbe3517/core/cmd/hongguotv/ui/。下文 H = index.html，J = app.js，C = app.css；行号均为该提交。DOM、实际 JS 显隐/事件及 CSS 要同时判断，不能把死 DOM、仅翻译 key 或其他平台入口算成 TV 场景。
- 当前 F/ = feature/src/main/kotlin/rocks/aston/hongguotv/feature/；A/ = app/src/main/kotlin/rocks/aston/hongguotv/；DS/ = core/src/main/kotlin/rocks/aston/hongguotv/core/designsystem/。当前入口在每行列到组件/Route；数据及生命周期仍需实际操作证明。
- 环境：G 游客本地；N 真实公开读取/真实可播媒体；A 真实登录账号及相应数据；W 实际服务端写入；P 同局域网真实手机；D 物理 Android TV/C3；U 真实匹配的更新候选与系统安装器。G+N 仍可游客操作；A/W/P/D/U 条件不足时写“未验证：具体缺什么”，不能用 fixture 冒充真实成功。受控状态可单列“仅界面/导航通过”。
- 每行结果填写：部分实测/仅受控UI通过/待最终验证/未验证/通过/失败/不适用，并附证据。通过必须覆盖该行全部列出的选项与返回路径；只测部分就列出部分范围。动态返回项不适用，须记录真实响应及缺项原因，不能因为当前 UI 没显示就自动判不适用。
- 每次核销至少记：APK SHA-256、源提交/dirty 状态、设备/API/ABI、物理分辨率、density、有效 viewport、字体缩放、语言、游客/账号 owner（脱敏）、日期、起止界面、按键序列和截图/视频路径。1920×1080 density320 的有效视口为960×540；1280×720 density320 为640×360。对照截图必须采用相同有效视口；再补宽视口的 >1080/>1400 分支，不把物理 px 当 dp。
- 共同操作要求：仅用 DPAD/确认/Back 可达；选中态和焦点态分离；首尾边界不丢焦；长标题/大数字不裁切；深页滚动有可见焦点；弹层 Back 只退最上层并回原按钮；播放返回保留实际来源 tab、筛选、已加载深度、滚动及原卡片。硬件长按确认不能重复写入，长按 Back 不能连退多层。必要错误、当前筛选、真实计数/元数据、登录/扫码安全指引应保留；不为验收恢复用户已要求去掉的连接状态、技术解释、冗余方向提示或“加载更多”按钮。

已复用的分包依据：ui-parity.md、review-visual-parity.md、review-feature-parity.md、ui-home-sidebar-review.md、ui-discover-detail-layout-review.md、pagination-ui-parity-review.md。它们是带时间点的审查记录，旧问题可能已被修复；本表只把其场景纳入复验，不把其发现直接当最终 FAIL，也不把静态修正当 PASS。

## 本轮验收结果（工作树候选，2026-12-07）

证据根目录 **E** = `/Users/saki/Downloads/hongguo-tv-reference/ui-review-integration-20261207/`。逐行结果只支持列明范围，未宣称任一行的全部选项、环境和返回路径完成。新 `v2` 提交后的最终干净检出、APK/源码 ZIP 摘要由主会话构建/验收台账绑定；`f9e6a9728235cd230a5e626f8771db7bb9203e8a` 及下列 dirty 工作树产物均为候选/阶段证据。

### 最新增量与收尾冻结（build10b–13）

以下实际结果接续并更新B7/C1/C2/C3的阶段记录，不把重复执行次数相加为新的业务覆盖数：

| 最新证据键 | 外部记录 | 已执行范围 / 结论 |
| --- | --- | --- |
| B13 | `E/frozen-build13.log`、`frozen-build13-exit.json`、`jvm-counts-build13.json` | **457 JVM = core284 / feature146 / app27**，failure/error/skipped均0，三模块release lint通过，86.4秒；包含新增日期selector的4项JVM。build12为453项的历史阶段，不当最新值。 |
| C12 | `E/android-feature-build10b.log`、`android-core-build10b.log`、`android-app-build10b.log`及exit JSON；`android-feature-build12.log`、`android-core-build12.log`及exit JSON | build10b完整**73/8/4通过**；保留build12完整feature **73/73**、core **8/8**通过。build12 app实际6项中新增启动可见性2项失败，保留失败历史，不标整套通过。 |
| C13 | `E/android-app-build13.log`、`android-feature-build13.log`及exit JSON | 最后仅定向复测**app 6/6（11.3秒）+ feature 10/10（23.9秒）通过**：AppSidebarFocusTest6=两滚动+延后startup2+真实prestart2；LibraryReturnFocusTest3+DiscoveryModeFocusTest7。不是完整app8或feature73重跑；此前TV启动Intent2项保留原实测结果，不与本轮混称同包全8。 |
| M10 | `E/manual-public-ui-build10b.json`，序号从1开始 | #1统计初焦Back，#2硬件Back精准回History的statistics按钮；#4通知初焦选中Updates tab，#5 Back回当前Following rail。#3快速按键交接焦点错误明确排除，不计PASS。 |
| M12 | `E/manual-public-ui-build12.json` | #1真实History冷启动selected/focused可见；#2游客Updates只有居中登录提示，无重复错误/重试，选中Updates tab获焦；#3 Back回Following；#4 Settings重复说明删除及控件居中。只覆盖所列范围，未逐值改设置。 |
| M13 | `E/manual-public-ui-build13.json`、`E/history-date-and-covers-build13.png`、`E/build13-apks/manifest.json` | 主会话实际安装release，4条真实History均显示**2026/12/7**、封面正常、启动History focused且可见。release SHA-256 `03b7848318146f5b752fdac9b62989b94427bd773803afcbed0e99b6043d83f9`；debug `79c31f85b23b3a2c7d15921bec6b6779e74e7a84189db991abb81a157e216535`。仍为f9基础上的dirty工作树候选，不是最终clean产物绑定。 |
| F12 | `E/fixture-cleanup-build12.json`、`E/fixture-history-final-build12.json` | 仅通过原生管理动作删除两条代理自建guest升级样本：History6→4、Favorites2→0；无重置/卸载，原migration ZIP及comparison快照保持。F12的日期修正前截图由M13后续真实日期/封面观察补充，不把历史样本当用户真实收藏。 |

有效保留证据为B13的457 JVM/三lint、C12完整feature73/core8、C13受影响的最后16项定向通过及原未受影响Intent2项历史通过；不是“完整73/8/8在build13全部重跑”。统计/通知此前B9待核已由M10/M12和C12/C13的相应范围核销；全部业务选项、真实账号/写入及物理环境仍按逐行限制保留未验证。最终clean只按主会话计划执行assembleRelease、JNI三ABI重编译和APK verifier，不重复本节测试；最终源码提交/新clean产物绑定以另行外部交付报告为准。本矩阵补完即冻结，不追加全矩阵验证。

| 证据键 | 已执行及身份 | 范围与限制 |
| --- | --- | --- |
| B7 | `E/frozen-build7b.log`、`frozen-build7b-exit.json`、`jvm-counts-build7b.json` | exit0；core280 + feature145 + app23 = **448 JVM**，failure/error/skipped均0，三模块release lint任务完成。不能据此核销业务UI行。 |
| C1 | `E/android-feature-build7b.log`及exit JSON | **71/71受控Android测试通过**，106.7秒；指定Route/夹具、字体/尺寸及平台边界的具体范围见下表，不代表真实账号/写入或全数据路径。 |
| C2 | `E/android-core-build7b.log`及exit JSON | **8/8通过**，导入/搜索存储/三语言字符串替换/EGL/验签；不是三语言全页视觉或完整业务UI。 |
| C3 | `E/android-app-build7b.log`、`android-app-build8.log`及exit JSON | 各**4/4通过**，两种rail滚动各1项、TV启动Intent各1项；Radar/Calendar实际Back由M另证，不能说这4项覆盖全部页面Back。证据键C3不表示物理C3设备。 |
| M | `E/manual-public-ui-build7b8.json`；`M#n`指records从1开始的序号 | `Hongguo_TV_API34`模拟器、API34、arm64-v8a、1920×1080、density320、有效960×540、fontScale1、zh-CN、guest；sourceRevision为上述f9且`sourceTreeDirty=true`，绑定I7/I8。以层级/实际focused为准，不单凭case标题。 |
| I7/I8 | `E/build7b-apks/manifest.json`、`E/build8-apks/manifest.json` | debug SHA-256为 `9e708cffc89431e0dc2bb9ac9aab383be8b3faecfd14bf8cf048e474f7e280a6` / `02aa33c6e87338feb587143c91670a8e3767c7bfb20bef46e1d771d9894b244d`；release为 `24b210bb16a08920a3496034393304be80e8e4331f0dd2c1014c700825d315b5` / `2267674ab8d57b43055b36e0d9cea155b402f7d2763e793c15f5bcf7802a2629`。debug测试不自动变成release逐项通过。 |
| H5 | 主会话实际Home四频道观察；`E/home-following-guest-build5.json`、`home-recommended-build5.json`及对应PNG、`home-comic-build5.png`、`home-real-build5.png` | 阶段真实游客/公开媒体：关注登录提示、漫剧/真人/推荐，完整“万”字及五角星。旧build5截图不直接等价新最终包。 |
| V | `E/search-build5.png`、`radar-heading-centered-build7b.png`、`calendar-centered-build8.png`、`account-keypad-centered-build8.png`、`licenses-scrolled-build6.png` | 对应阶段布局/heading、空手机号键盘居中白焦点、许可正文滚动截图；不独立证明全部按键、后台或写入。 |
| B9历史 | `E/frozen-build9.log`及exit JSON | 此阶段仅构建/JVM/lint，统计/通知2项当时未运行Android；后续M10/M12及C12/C13已补相应真实与受控范围，保留本条时间点边界。 |

受控UI按具体行为单列，不按总数分配到144行：

| C1具体入口（rail来自C3） | 已运行范围 | 关联行 / 未覆盖条件 |
| --- | --- | --- |
| `ControlContentAlignmentTest`、`DiscoveryDetailControlAlignmentTest`、`LibraryControlAlignmentTest` | 共享/账号/发现/详情/库/Home自然尺寸和整组居中，指定1.0/1.2字体，含复现旧Material偏移的预期负对照 | G05及相关按钮几何；不是全部语言/640/宽视口。 |
| `ThemeFocusScrollTest`、`AppSidebarFocusTest` | 最近边缘滚动、已可见项不移动、展开/图标rail首尾 | G01/G02子范围，不含全业务Right/Back及冷启。 |
| `HomeChannelFocusTest`、`SearchDiscoveryFocusTest` | 频道选中/焦点分离；空输入/无建议方向、建议浮层/失败隐藏、历史/热搜两列 | H/S指定受控路径；真实建议种类、长词及手机链路未验证。 |
| `CatalogPagingTest`、`DiscoveryWorkspaceTest`、`DiscoveryModeFocusTest` | 搜索/新剧DPAD接页、日历空页有界、共享workspace滚动；hot折叠/direct正文选项；模式焦点与迟到数据取消 | S15/R04/N07/R01/N04子范围；真实selector/筛选组合及真实三页未穷举。 |
| `DetailCastFocusTest`、`DetailNaturalHeightTest` | 演员/详情嵌套返回、5/>5演员、评价/related自然高度、长列表懒加载和短drawer | D系列受控布局/返回；不等于真实各类数据样本通过。 |
| `LibraryReturnFocusTest`（C1既有1项，C12/C13更新为3项） | 深层详情回库/删除相邻焦点，新增统计入口/刷新/Back、通知tab/刷新保焦均已执行通过 | L07/L13/ST01/L08的受控子范围；真实全部库、通知内容及云写入仍未验证。 |
| `PlayerActionLayoutTest`、`PlayerDanmakuTest`、`PlayerFocusTest` | 完整“万”字/大字体计数，弹幕像素边界/离页清理，MENU恢复/闲置stage不抢焦，速度两列和短屏尾行关闭，评论drawer宽度且无more动作 | P01/P03/P08/P10/P13子范围；非真实六倍速/弹幕发布/评论回复分页/C3音画。 |
| `PlayerEndPromptTest`、`PlayerSupportDialogTest` | EOF默认取消/重试/busy/下一prompt回焦及按钮居中；单QR支付方式替换、一次关闭/Back | P24/P25/P22受控UI；真实EOF写入及付款不在其中。 |
| `SettingsLicenseFocusTest`、`NativeAppUpdateRepositoryTest` | 长许可正文DPAD滚动/返回；包元数据、导出清理及候选身份栅栏 | SE19受控UI、SE17/18平台边界；非真实候选下载→授权→安装全程。 |

人工部分范围：M#4–5证关闭IME后Down扫码、Up回输入/rail（最初M#2–3仍EditText获焦，不计成功）；M#6/10–11证红果→雷达heading保焦、12/7官方100/飙升804、Back回当前“排行榜”rail；M#7–9/12–13证新剧→日历heading保焦、12/7两条与Back回当前“新剧”rail。M#16–20证收藏/点赞tab及游客追更/预约/通知提示；M#22–23证实际账号页、未提交的空手机号键盘。后续M12#4已归档实际Settings控件居中与删重复说明观察，未逐值操作，不核销各设置值。

M#14–15只证统计打开及一次Back回历史，实际焦点不在`library:statistics`；M#20通知焦点落其他rail。两项在该历史阶段未通过；后续M10/M12与C12/C13已补统计/通知对应范围，不保留为当前阻塞。M#21误入历史、M#24虽名为Settings实际仍账号页，均不算设置通过。人工M只在960×540/zh-CN/guest取样；动态主/子榜、筛选组合、语言、640和宽视口未实际穷举；A/W/P/D/U、物理C3、真实评论/回复及EOF写入无本轮完整成功证据，逐行继续明确未验证。

本轮后续设置变更按用户最新要求覆盖旧文案差异：仅删除5处重复description，保留适用范围、性能和生效时机；隐藏更新IDLE状态文案、去重版本；规则AVAILABLE改用正确规则文案；许可证不显示hash，保留版本、来源和正文。此为获授权的展示调整，不按旧说明文字缺失判功能失败；M12#4已记录设置实际展示调整，C12/C13保留相关受控结果；未操作的逐值、在线更新/规则候选与许可逐份流程仍未验证，不沿用B7/C1扩大通过结论。

## 全局导航与层级

| ID / 项目 | 旧真实结构与锚点 | 当前入口 | 必要 DPAD / Back 路径 | 环境 | 结果 / 证据 |
| --- | --- | --- | --- | --- | --- |
| G01 侧栏九入口 | 主推荐/找剧/排行榜/新剧/历史/收藏/追更，底部我的/设置；H60–81，C22–37 | A/AppSidebar.kt:90、110–122 | 逐项上下/确认；每页 Right 进入该页有效入口，Left/Back 回 rail；推荐 Up 到设置；尾部可滚动到追更，已可见项不被无谓推走 | G+N | 部分实测：M主页面与M12设置；M13实际release冷启History焦点可见，C13两rail/startup/prestart6项通过。九入口Right/Left/全边界仍未逐项完成。 |
| G02 展开/仅图标 rail | 200/104px，图标模式固定宽，底部及未读圆点；C22–37、58–65 | AppSidebar.kt:90、132、218；F/settings/SettingsRoute.kt:68 | 两模式分别走全部入口，焦点/选中/长标题 tooltip、上/下边界；切换模式后继续操作；冷启动保持 | G | 仅受控UI通过：C13两rail滚动及延后startup/prestart6项；M13历史启动项可见。真实两模式全部入口/tooltip/设置持久未穷举。 |
| G03 非首页继续观看 | 封面、标题、当前集/进度；H72–83，C38–54，watching-return.js:14–42 | AppSidebar.kt:266 WatchingReturn | 播放一段→非首页→继续观看→恢复→Back 原来源；展开/图标及矮屏都可达、不遮尾部菜单 | G+N | 部分界面取样：M可见继续观看入口；确认续播及回原来源未验证。 |
| G04 页面/弹层/退出优先级 | 焦点分区与返回；J1266–1305、1452–1479、3590–3592、10348–10365 | A/AppRoot.kt:207、274；A/AppNavigation.kt back | 内容 Back→rail；普通页从 rail Back→退出确认；默认取消/Back；最上层 Dialog/账号瞬态/播放器面板优先，不先退出应用 | G | 部分实测：M搜索/雷达/日历回rail，M10统计Back精准statistics、Updates Back Following，M12复核通知返回；退出及全部叠层仍未穷举。 |
| G05 尺寸与主题 | 暗色背景、粉选中/白焦点；72px workspace 预留；C4、21–32、68、500、642、864、874 | DS/Theme.kt；AppRoot.kt:251；各 Route | 640/960有效视口和宽视口重复截图；保持顶空、列数、卡片2:3、阴影/边框/字体层级；弹层不过屏、滚动到底可操作 | G+N | 部分视觉/受控几何：M仅960×540/font1/zh-CN；C1指定1.2和短屏case通过，640/宽视口全页及语言未穷举。 |
| G06 生命周期与返回来源 | 播放前保存页面/原卡片；J6435–6437、6464–6474、8715–8733 | AppRoot.kt overlay presentation；各 ViewModel navigation origin | 主页/搜索/榜单/新剧/库分别→详情/演员→播放→Back；HOME/系统界面→返回；焦点、滚动和媒体所有权正确，旧结果不覆盖新 owner | G+N；切号 A | 未验证（真实全来源/生命周期/切号）；C1详情/库返回及模式取消仅受控通过。 |

## 首页四频道

旧频道顺序确为关注、漫剧、真人剧、推荐、换一批（H86–94），不新增第五频道。共享播放器另在 P 系列核销。

| ID / 项目 | 旧真实结构与锚点 | 当前入口 | 必要 DPAD / Back 路径 | 环境 | 结果 / 证据 |
| --- | --- | --- | --- | --- | --- |
| H01 关注 | 关注频道；未登录显示原 hero 状态；H88、535–539，J4726–4736 | F/home/HomeScreen.kt:61、86–91、150 | 左右到关注→确认；游客 Down 不进入被遮视频控件；先可播推荐再切关注时旧视频/音频/进度停止；登录后上下换剧→返回频道 | G；真实关注 A | 部分阶段实测：H5游客关注提示；C1频道焦点通过。旧音视频停止、真实登录关注及完整往返未验证。 |
| H02 漫剧 | 同一 Home feed 的漫剧 channel；H89，J4580–4582 | HomeScreen.kt:150，HomeViewModel.selectChannel | 频道确认→Down feed→上/下换剧→Up/Back 回频道/rail；切回保持该频道状态，不读成真人 | G+N | 部分阶段实测：H5对应频道真实媒体截图；C1频道焦点/居中通过。上下换剧、切回保持/无串源及全部Back未验证。 |
| H03 真人剧 | 真人 channel；H90，J4580–4582 | HomeScreen.kt:150 | 同 H02；实际标题/封面/播放内容对应；切频道不串旧视频 | G+N | 部分阶段实测：H5对应频道真实媒体截图；C1频道焦点/居中通过。上下换剧、切回保持/无串源及全部Back未验证。 |
| H04 推荐 | 默认推荐 channel；H91，J4580–4582 | HomeScreen.kt:150 | 初次进入→Down feed；上/下换剧；回来频道仍选中；打开正常详情/播放控制后 Back 不重开播放器 | G+N | 部分阶段实测：H5对应频道真实媒体截图；C1频道焦点/居中通过。上下换剧、切回保持/无串源及全部Back未验证。 |
| H05 换一批与频道边界 | 刷新按钮；Left/Right，左边界回 rail，Down feed，Up rail；H93，J1755–1762 | HomeScreen.kt:169–193 | 四频道→换一批→确认；中途换频道/离页不接受迟到批次；关注/失败/空态仍可由原频道/换一批恢复；不新增 hero 状态按钮 | G+N | 未验证：换批/迟到批次/空错恢复未逐项执行；C1仅频道焦点子范围通过。 |
| H06 加载/空/错误 | 左8%、top33%、max500的 hero 标题/必要安全错误；H535–539，C229–232，J8145–8156 | HomeScreen.kt:85–89、129 HomeStatus | 每种实际状态截图；频道/rail可达；Down 无隐藏控件；错误可恢复；不把无样本填成功 | G+N；失败可受控另记 | 部分阶段取样：H5关注登录提示与可播态；全部加载/空/真实错误和恢复未验证。 |
| H07 feed 位置与深页 | 当前/已加载总量及+，旧“已加载至少”只在 aria/title；J4568–4577，C227–228 | HomeScreen.kt:101–110 | 换剧使计数准确；到页尾自动补批而无加载更多按钮；评论开启隐藏计数/让位；Back 位置不倒退；不恢复冗余可见方向说明 | G+N | 部分阶段取样：H5可见feed位置；三页续批/评论让位/Back位置未验证。 |

## 找剧、浏览、建议、筛选和搜索结果

| ID / 项目 | 旧真实结构与锚点 | 当前入口 | 必要 DPAD / Back 路径 | 环境 | 结果 / 证据 |
| --- | --- | --- | --- | --- | --- |
| S01 未搜索浏览页 | 标题/输入/扫码，历史、猜词、热搜、筛选、结果；H105–139，C500–540 | F/discover/SearchRoute.kt:66、95–164 | rail Right→输入；下走每个区块再回顶部；640/960及宽视口检查输入260宽/48高与标题响应布局、整页滚动 | G+N | 部分实测：M#1/#4–5浏览/历史/猜词/热搜/已加载15及方向；640/宽视口与全部区块滚动未验证。 |
| S02 电视输入与提交 | Android 隐藏网页“搜索”按钮；J326、8946、9734–9757 | SearchRoute.kt:223 SearchEditor | 确认打开 IME→编辑→键盘搜索/Enter提交→结果；Back 关输入而不错误退应用；不存在新增电视搜索按钮 | G+N | 部分实测：M#4–5关IME后方向/返回；真实输入提交和查询结果未验证，M#2–3仍输入获焦不计成功。 |
| S03 关键词建议 | 输入下方浮层最多10条；J6692–6723，C511–522 | SearchRoute.kt:198、274 SearchSuggestions | 输入出现建议→Down首条→上下→首条Up回输入；确认关键词搜索；Back 先关建议；不挤动后面的浏览布局 | G+N | 未验证（真实建议样本）；C1建议浮层/回输入/失败关闭受控通过。 |
| S04 剧/专辑建议 | 封面或图标、name/meta、右侧kind，专辑有自身类型；J6692–6723 | SearchSuggestions:278–295；SearchViewModel.activateSuggestion | 分别取样实际剧与专辑建议→确认对应内容→Back 原输入/建议位置；无样本记录未验证；不删除实际description作为“解释文字” | G+N；需相应返回项 | 未验证：真实该种建议及原来源返回未取样；通用建议/演员受控测试不代替。 |
| S05 演员建议 | 演员图标/姓名/meta→作品；J6692–6723、7325–7343 | SearchSuggestions；F/detail/DetailRoute.kt:297 ActorRoute | 实际actor建议→演员作品→播放/Back；退作品回建议来源，不落到无效modal key | G+N；需actor项 | 未验证：真实该种建议及原来源返回未取样；通用建议/演员受控测试不代替。 |
| S06 搜索历史 | label/清除固定，中间横滚，长按删单项；H121–124，C547–552，J6767、6901–6920 | SearchRoute.kt:107–116、263 SearchPill | 生成多词→历史左右滚→确认搜索→Back；长按删除仅一次；清除后空态；label/清除不被一起卷走 | G+N | 部分实测：M浏览可见历史；C1历史可达。多词生成/长按删除/清空/真实返回未验证。 |
| S07 猜你想搜 | label+可换行猜词；H126–129，C569–574 | SearchRoute.kt:118–128 FlowRow | 上下左右跨行、长词可读→确认真实内容→Back 恢复词项；不改为单条水平列表 | G+N | 部分实测：M可见猜词；跨行逐词确认和内容返回未验证。 |
| S08 短剧热搜 | 短剧/漫剧热榜切换，名次/词/score，两列；H130–131，C553–562 | SearchRoute.kt:130–138、303 SearchHotItems | 切短剧tab→首/尾条→确认→Back 同tab/条目；两列跨行与分数不截断 | G+N | 部分实测：M可见短剧热搜词/分值；C1两列/原点返回通过，真实首尾确认及播放返回未验证。 |
| S09 漫剧热搜 | 同上漫剧榜；H130–131 | SearchRoute.kt:134、303 | 切漫剧重复 S08；两个榜选中与缓存不串；实际无榜需记录响应 | G+N | 未验证：真实漫剧榜切换/数据/返回未执行，通用热搜布局不代替。 |
| S10 浏览筛选收起 | summary在左、展开在右，结果标题/已加载数另起；H132–139，J6845–6852 | SearchRoute.kt:141–164 | 收起时看到当前真实条件摘要→展开→Back/收起；不把摘要或实际计数误删，不增加解释/加载入口 | G+N | 部分界面取样：M见结果标题/计数；筛选展开/收起/摘要与Back未验证。 |
| S11 浏览筛选展开/各行 | 每个真实filter row、每行全部/选项横滚；C534–540、623–626，J6845–6852 | SearchRoute.kt:339 FilterRows | 对当次返回每一行登记ID/label/默认值；各选项确认→结果更新；横向滚动label仍可读；上下跨行和回结果；重入/播放返回保持 | G+N；附动态表 | 未验证：真实filter全部行/选项及组合未登记，见动态表。 |
| S12 搜索结果 | query结果标题、已加载N、2:3卡片；H137–139，J6551–6595/6561，C629–636 | SearchRoute.kt:159–194 | 搜普通词/长词/无结果→网格→深页→播放/长按详情→Back；真实标题/集数/评分/类型/计数准确；不把metadata当冗余解释 | G+N | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| S13 回分类浏览 | 搜索态保留“按分类浏览”原动作；J6955–6976 | SearchRoute.kt:245；SearchViewModel.browse | 搜索结果→按分类浏览→清输入/还原筛选和浏览内容；焦点到有效筛选/输入；再搜不串旧页 | G+N | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| S14 搜索扫码/书签/弹层 | Android优先可复用phoneSearch，原弹层含QR/状态/重连/关闭；J8096–8099，phone-search.js:35–43 | SearchRoute.kt:207–217；SearchViewModel.openPhone/foreground | QR→手机提交→TV结果；关闭Back回扫码；同书签冷启仍稳定，离开搜索/后台失去lease，不接受旧nonce；重连后新lease可用 | G+N+P；TV弹层 G | 部分实测：M#4–5只证Down扫码按钮/Up输入及rail；P真实提交、书签冷启/lease/弹层链未验证。 |
| S15 分类/搜索尾页和错误 | 可见尾/DPAD边界自动加载、加载/错误重试；无成功态加载更多按钮；J629–773、8777–8778、8822–8823 | SearchRoute.kt:91、175–194、369 CatalogResults；F/discover/CatalogPaging.kt:16、66 | 向下跨至少三页，焦点到新增首项；离页停止；请求中重复Down不重复页；页失败可重试；无新cursor/空页有界停止 | G+N；故障受控另记 | 仅受控UI通过：C1搜索尾行Down接页；真实三页/离页/错误重试与终止边界未验证。 |

## 红果榜：主类型、子榜与两种筛选入口

类型/子榜由真实 selector 返回，不能依据旧翻译映射就宣称服务当前提供该榜。旧 J7026–7051 映射过全部/真人/漫剧/AI，热播/预约/演员/明星/新季/综合等；R02/R03 应把当次实际返回的所有项展开登记。不存在演员类数据时，演员卡样式另记“未取样”，不能靠普通剧榜通过代替。

| ID / 项目 | 旧真实结构与锚点 | 当前入口 | 必要 DPAD / Back 路径 | 环境 | 结果 / 证据 |
| --- | --- | --- | --- | --- | --- |
| R01 红果榜/榜单雷达主切换 | 标题、带框views、筛选、类型同一heading row；H142–160，C644–658 | F/discover/DiscoveryRoute.kt:55、63–81 | rail Right进入view；官方↔雷达；回官方保留类型/子榜；宽窄视口检查单行/横滚，不添加全局刷新 | G+N | 部分实测：M#6/#10–11红果→雷达、加载heading保焦/Back排行榜rail；C1模式焦点。回红果类型保持及各视口未验证。 |
| R02 每个主类型 | 动态rank-tabs；J7087–7118；H149 | DiscoveryRoute.kt:65、77 | 当次所有主类型分别确认，默认优先hot_play子榜；左右首尾到view/filter，Down左子导航；对应数据不串，选中/焦点分离 | G+N；附动态表 | 未验证：当次动态主/子榜未逐项登记选择，默认榜或夹具不能替代全部项。 |
| R03 每个子榜 | 左160/compact140竖nav；J7119，H152，C650–658 | DiscoveryRoute.kt:100–111 | 每主类型所有子榜逐项上下确认→Right榜单→Left；回该子榜保留；热播/预约/演员/明星/新季/综合只在真实返回时逐项取样 | G+N；附动态表 | 未验证：当次动态主/子榜未逐项登记选择，默认榜或夹具不能替代全部项。 |
| R04 正文 inline 筛选/摘要 | 正文rank-panels实际填充；recommend/hot_play可收起，其余direct；H155–158，J7056–7078、7102–7143，C594–605 | DiscoveryRoute.kt RankedWorkspace:308、InlineRankFilters:326–385（已源恢复，待最终包实测） | 有panel/background子榜→正文展开/收起或直接选项→选择→榜单刷新；当前条件摘要准确；Back/播放返回保留；Dialog不能替代正文入口 | G+N；需对应selector | 未验证（真实selector）；C1 hot折叠/展开和direct正文立即应用通过；真实摘要/Back/播放返回未验证。 |
| R05 筛选 Dialog 总结构 | 760/max94vw/max88vh，三列、分组通栏、右上关闭、取消/应用；H208，J7152–7178，C1155–1166 | DiscoveryRoute.kt:129–165 | filter→每group/child/panel/background可达→底部；Back/关闭/取消不应用；应用才更新；回原filter按钮；矮屏所有尾项可滚动 | G+N | 未验证：真实Dialog各组/草稿/互斥/取消应用及矮屏回焦组合未逐项执行。 |
| R06 筛选互斥/草稿 | background选择清panel，主/子选择清之前条件；J7112–7140、7152–7208 | DiscoveryViewModel.openRankFilters/draftRank/draftFilter/closeRankFilters | 先panel→background→应用；换主/子→取消/重开验证草稿；逐实际group各选项，不用单一filter样本代替全部 | G+N；附动态表 | 未验证：真实Dialog各组/草稿/互斥/取消应用及矮屏回焦组合未逐项执行。 |
| R07 剧集榜行/分页 | 名次/封面/标题/meta/intro/热度/动作，已加载N部；H154、159–160，J7562–7568，C663–680/868–870 | DiscoveryRoute.kt:226 RankedList、263 RankAction、337 PageTail | 名次/封面整行/播放详情动作分别可达；深页播放/详情→Back同榜原行；尾页自动补页，无加载更多；选中项/长标题/单位完整 | G+N | 未验证：真实榜仅入口/首段取样，完整行动作、深页与播放返回未执行。 |
| R08 演员榜行/作品入口 | actor数据时N位及演员作品，非剧集集数；J7325–7343、7562–7568 | RankedList actorId分支；ActorRoute | 真实演员榜→演员作品→作品播放→Back原演员榜行；没有真实演员selector/项时明确未验证 | G+N；需actor榜 | 未验证：本轮无真实演员selector/榜行取样，不标不适用或通过。 |

## 雷达：官方、飙升、指标与类型

| ID / 项目 | 旧真实结构与锚点 | 当前入口 | 必要 DPAD / Back 路径 | 环境 | 结果 / 证据 |
| --- | --- | --- | --- | --- | --- |
| RD01 雷达头部/刷新/数据状态 | title、真实日期/指标/类型/stale/数量，局部刷新；H163–174，J7498–7523 | DiscoveryRoute.kt:344 RadarContent、350–359 | 进入雷达→刷新→切view；日期/stale按响应准确；刷新后焦点保留；不恢复无用“打开后读取/按指标查看”解释 | G+N | 部分实测：M#10真实12/7官方100/飙升804、默认热度日增/全部与保焦；刷新/失效/全view未验证。 |
| RD02 官方·综合 | 官方view/综合；H175–184 | RadarContent:372–404，RadarRankKind.HOT | 官方→综合→表格首尾→播放→Back原综合行；变化列及9列表头/数据对齐，无封面列 | G+N | 部分实测：M#10–11官方默认表头/首段及总100可见；首尾/播放返回/全列未验证。 |
| RD03 官方·真人 | H179；同官方表 | RadarRankKind.REAL | 官方→真人；重复首尾/播放返回，类别和所显示行一致 | G+N | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| RD04 官方·AI | H180；同官方表 | RadarRankKind.AI | 官方→AI；数据/空/失效态与焦点正常，播放返回同类别 | G+N | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| RD05 官方·漫剧 | H181；同官方表 | RadarRankKind.COMIC | 官方→漫剧；同 RD04 | G+N | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| RD06 飙升·热度日增 | H187–193/190，J7498–7523 | RadarContent:365–371；RadarMetric.HEAT | 飙升→热度日增→各类型；数值/正负号/排序/日期与响应一致→播放/Back同指标 | G+N | 部分数据取样：M#10显示默认热度日增/全部及飙升804；未逐类型进入飙升表核排序/播放返回。 |
| RD07 飙升·收藏日增 | H191 | RadarMetric.FAVORITES | 切收藏日增；完整数值/排序与类型联动；返回保持 | G+N | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| RD08 飙升·热度增长率 | H192；百分比列 | RadarMetric.RATE | 切增长率；百分比不是整数热度；正负/0/缺失区分；返回保持 | G+N | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| RD09 飙升类型：全部 | H194–199/195 | ContentKind.ALL | 三指标下分别确认全部；向下进表再Up到原类型；真实总行数与状态准确 | G+N | 部分界面取样：M显示默认全部；三指标逐选/表格上下/总行核对未验证。 |
| RD10 飙升类型：真人 | H196 | ContentKind.REAL | 同 RD09，类型行不得串AI/漫剧 | G+N | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| RD11 飙升类型：AI | H197 | ContentKind.AI | 同 RD09，空态也有返回焦点 | G+N | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| RD12 飙升类型：漫剧 | H198 | ContentKind.COMIC | 同 RD09 | G+N | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| RD13 飙升类型：未知 | H199 | ContentKind.UNKNOWN | 同 RD09；未知为真实数据类型，不能机械删除或伪造条目 | G+N；需样本 | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| RD14 宽表/窄屏横滚 | 官方9列/飙升8列；C1186–1206，H183/202 | RadarContent:378–408；RadarHeader/RadarCells | 640/960视口Right至最末列、Left回最左再回页面导航；上下仍能访问首尾行；无焦点陷阱；各列不重叠/裁切；空错重试不丢view | G+N | 未验证：M只取960×540首段，640横滚/末列/首尾行/空错未完整操作。 |

## 新剧与上新日历

| ID / 项目 | 旧真实结构与锚点 | 当前入口 | 必要 DPAD / Back 路径 | 环境 | 结果 / 证据 |
| --- | --- | --- | --- | --- | --- |
| N01 新剧推荐/全部 | 新剧标题、推荐/日历tabs，性别右侧；H210–227/218，J7628–7637 | DiscoveryRoute.kt:82–95、125；GenderFilter.ALL | 推荐→全部→网格→深页播放/Back；5/7列2:3卡片，标题/元数据/新剧badge符合旧结构 | G+N | 部分实测：M#7新剧入口/heading；C1 workspace滚动/接页。真实深页播放返回/5或7列未逐项验证。 |
| N02 男频 | H219；J7695 | GenderFilter.MALE | 男频→深页→播放/Back同男频原卡；切条件不接受旧请求 | G+N | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| N03 女频 | H220；J7695 | GenderFilter.FEMALE | 同N02，女频数据/选中保持 | G+N | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| N04 上新日历/日期条 | 日历tab隐藏性别；88×70两行日期；H215、223，J7757–7765、7863–7869，C748–755 | DiscoveryRoute.kt:87、115–119、273 CalendarDay | 切日历→左右默认日/今日/过去/未来可用日期→Down列表→Up原日；超宽横滚，日期/weekday完整；回推荐再回日历保持 | G+N | 部分实测：M#8–9/#12–13日历heading保焦、12/7两条及Back新剧rail；C1日期workspace/模式焦点。全部日期/横滚/往返未验证。 |
| N05 已上线 publication | 整行播放，右侧播放动作，封面/title/meta/时间；J7827–7858 | DiscoveryRoute.kt:291 PublicationList、327 PublicationAction | 日期→已上线整行确认/侧播放分别测试→Back同日期/行/页深；不新增独立详情操作 | G+N | 部分实测：M#9/#12见两条已上线内容/播放动作；第二行完整滚动、确认播放及原行返回未验证。 |
| N06 待上新/预约/取消 | 未上新但无reservation_id不显示预约；J7837–7858 | PublicationList/PublicationAction；DiscoveryViewModel.reserve | 待上线行状态；游客必要登录提示；有可预约项→预约→取消→服务端重读一致；不可预约不假成功 | G+N；真实写入 A+W | 未验证：真实未来/可预约样本及A+W预约/取消未取得。 |
| N07 日历/新剧分页及空错 | 独立new/calendar pager；H225–227，J704–706、741–773 | CatalogResults；PublicationList/PageTail | 两view分别到尾补页/失败重试/空日；返回原日期、gender、scroll和已加载深度；无加载更多按钮 | G+N | 仅受控UI通过：C1新剧接页与日历空推进页有界；真实两view深页/空日/错误重试/返回未验证。 |

## 详情、系列、评价、关联与演员

普通详情四tab，播放器选集/系列抽屉仅两tab；这是旧真实显隐，不应为“全tab”把评价/关联硬加进抽屉（C776、J8570）。

| ID / 项目 | 旧真实结构与锚点 | 当前入口 | 必要 DPAD / Back 路径 | 环境 | 结果 / 证据 |
| --- | --- | --- | --- | --- | --- |
| D01 普通详情头部 | 92vw/max1080/88vh；封面、title/meta/intro、追更/收藏、关闭；H631–647，C767–835 | A/AppRoot.kt:274–285；F/detail/DetailRoute.kt:56、112 DetailHeader | 从Home及搜索长按/原动作各打开→动作/演员/tab可达→Back原卡；不是额外整页；960/640/宽屏检查头部、截断及关闭可达 | G+N | 未验证（真实对应样本/完整返回）；C1 DetailCastFocus/DetailNaturalHeight仅证列明演员返回、自然高度/懒加载受控范围。 |
| D02 选集 tab | 当前集/总集数、滚动grid、loading/retry；H648–652，J8504–8548，C831–835 | DetailRoute.kt:83–88、191 EpisodeGrid | 选集→当前项（包括>200集）→四向/首尾→确认目标集→Back保留来源；当前集高亮、锁定/不可播正确；重复确认仅一次 | G+N；需多集样本 | 未验证（真实对应样本/完整返回）；C1 DetailCastFocus/DetailNaturalHeight仅证列明演员返回、自然高度/懒加载受控范围。 |
| D03 系列剧 tab | 季计数、封面行、当前/可播/待上线状态、重试；H648/654，J8466–8618 | DetailRoute.kt:90、218 SeasonsList | 切系列→已播季确认/当季/未来季；可播跳正确series，未上线预约动作按返回能力；Back原tab/季；异步迟到不覆新详情 | G+N；预约 A+W | 未验证（真实对应样本/完整返回）；C1 DetailCastFocus/DetailNaturalHeight仅证列明演员返回、自然高度/懒加载受控范围。 |
| D04 剧评 tab | 作者/正文/评分/赞数，非本集评论编辑器；H655，C相关reviews规则 | DetailRoute.kt:91、248 Reviews | tab→首/尾评价→长正文滚动→Back；有/无评价分别取样，不能以comment drawer代替剧评 | G+N | 未验证（真实对应样本/完整返回）；C1 DetailCastFocus/DetailNaturalHeight仅证列明演员返回、自然高度/懒加载受控范围。 |
| D05 相关推荐 tab | 原关联卡片网格4/5列、175高封面、面板padding；H656，C837–854 | DetailRoute.kt:92；DS/Posters.kt RELATED | 首/尾关联→另详情→Back返回原关联tab/卡；关联→播放→Back来源合法；空态真实显示 | G+N | 未验证（真实对应样本/完整返回）；C1 DetailCastFocus/DetailNaturalHeight仅证列明演员返回、自然高度/懒加载受控范围。 |
| D06 演员条：0/1–5/>5 | 只显示具名演员，前5人，>5出现“全部N位”；J7272–7293，H647，C814–818 | DetailHeader:127；ActorButton:263 | 无演员不留空占位；少演员逐个焦点；>5条末尾全部动作；头像/姓名/数量真值，不假补演员 | G+N；需三类样本 | 未验证（真实对应样本/完整返回）；C1 DetailCastFocus/DetailNaturalHeight仅证列明演员返回、自然高度/懒加载受控范围。 |
| D07 全部演员 Dialog | 4列、avatar/name、关闭；H657，J7294–7311 | DetailRoute.kt:98、286 AllCastGrid | 全部→第6人或以后→演员作品→Back仍在全部演员同格/scroll；再Back关全部→原全部按钮；不能只测首5人 | G+N；需>5演员样本 | 未验证（真实对应样本/完整返回）；C1 DetailCastFocus/DetailNaturalHeight仅证列明演员返回、自然高度/懒加载受控范围。 |
| D08 演员作品 Dialog | 头像/姓名/简介、关闭、数量、4/6列作品；H209，J7325–7343、7375–7385，C972–987 | DetailRoute.kt:297 ActorRoute | 由建议/演员榜/详情/全部演员分别进入；少/多/空作品；深页播放→Back回真实原来源；关闭作品只退一层 | G+N；需actor实际数据 | 未验证（真实对应样本/完整返回）；C1 DetailCastFocus/DetailNaturalHeight仅证列明演员返回、自然高度/懒加载受控范围。 |
| D09 收藏与追更动作 | 原header两动作；H639–640 | DetailActions:148；DetailViewModel.favorite/follow | 收藏用用户指定五角星；游客收藏本机保持；追更/账号项必要登录路径；真实账号切换/失败不伪成功；回库读取一致 | G+N；追更 A+W | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 所列账号/写入/手机/设备/更新分支仍需对应环境证据。 |
| D10 播放选集/系列抽屉 | 右320px，媒体让位，仅选集/系列，关闭回控件；C769/776，J8570 | AppRoot.kt:279–285；DetailRoute drawer=true | 播放→选集/系列分别打开→选当集/别集/另一季→Back；<=800dp适配与>800dp320drawer分别验；评论/抽屉不同时占位 | G+N | 未验证（真实对应样本/完整返回）；C1 DetailCastFocus/DetailNaturalHeight仅证列明演员返回、自然高度/懒加载受控范围。 |
| D11 详情请求/错误/嵌套返回 | 读取进度、安全错误/重试/关闭；H650–654，J8528–8548 | DetailRoute loading/failure；DetailViewModel presentation cache | 打开即关闭/换剧；loading切tab；失败重试；关联详情/演员来回保留各自tab/current episode/scroll；旧请求不改新层 | G+N；故障受控另记 | 未验证（真实对应样本/完整返回）；C1 DetailCastFocus/DetailNaturalHeight仅证列明演员返回、自然高度/懒加载受控范围。 |

## 媒体库、追更、预约、通知与统计

追更的三个tab是更新提醒/追更/预约；预约内部才是已上线/待上线。统计通过历史入口进入，非新增主侧栏tab。

| ID / 项目 | 旧真实结构与锚点 | 当前入口 | 必要 DPAD / Back 路径 | 环境 | 结果 / 证据 |
| --- | --- | --- | --- | --- | --- |
| L01 历史·全部 | title同排tabs、history filters、count、网格/进度/时间；H265–297，J4003–4114，C699–735 | F/library/LibraryRoutes.kt:85–104、124–144 | 全部→深页→续播/长按详情→Back原行；进度放文案下方、日期/当前集准确；新进度刷新不塌回第一页 | G+N；云读 A | 部分实测：F12正常清理后4条真实History，M13 release日期2026/12/7/封面正常、冷启History焦点可见；深页续播/返回和云读未验证。 |
| L02 历史·未看完 | H278–283，J4003–4114 | LibraryRoutes history filter | 未看完→真实进行中记录→播放到完成/返回；成员与进度重算，焦点回相邻有效项 | G+N | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| L03 历史·已看完 | 同历史筛选 | LibraryRoutes history filter | 已看完→已完成样本→重播/Back；完成标准/类型筛选准确，无假完成 | G+N | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| L04 收藏 tab | 收藏/点赞同排主tabs；H270–293，J3846–3876/8730–8733 | LibraryRoutes.kt:85–104；LibraryChrome | 收藏→全部/真人/漫剧/AI分别→深页播放/详情/Back；真元数据和五角星；不得以单一类型替代其他类型 | G+N；真实云读写 A+W | 部分实测：M#16两条自建迁移收藏由F12正常管理清理至0；不作真实收藏数据样本。各类型/云读写/深页返回未验证。 |
| L05 点赞 tab | 点赞针对播放集，集数badge；同H270–293/J3846–3876 | LibraryRoutes；LibraryKind.LIKES | 点赞→每类型→具体集播放→Back仍点赞tab/原集；游客明确账号需求，不能用收藏数据代替点赞 | G提示；数据 A+N | 部分实测：M#17点赞tab获焦及guest空态；真实账号点赞/类型/播放返回未验证。 |
| L06 库类型筛选 | 全部/真人/漫剧/AI，history与favorites/likes适用；H283–293 | LibraryRoutes.kt:94–104 | 每适用tab逐一选四类→无结果/有结果；再tab/播放/Back保留条件；选择状态区别focus | G+N；点赞 A | 部分界面取样：M#16–17四类可见、默认全部；各tab四类逐选与返回保持未验证。 |
| L07 管理/移除/清空确认 | 原管理/清空、default cancel、single remove；H287–297、662 | LibraryRoutes.kt:110–144；LibraryViewModel | 各适用库→管理→移除首/中/末项→相邻焦点；Back先退管理；清空→Back/取消不删→确认准确范围；不误清guest/其他owner | G；账号库写 A+W | 部分实测：F12原生管理只删两条自建guest样本，History6→4/收藏2→0，无重置且迁移快照保留；C12/C13库返回/相邻焦点通过。全部库首中末/清空确认与账号owner未穷举。 |
| L08 更新提醒 tab | 追更头部更新提醒/追更/预约；刷新/全部已读、通知列表；H230–254 | F/library/LibraryChrome.kt:122–129；LibraryRoutes.kt:165 NotificationsRoute | 三tab往返；刷新→读全部→行；通知主体播放与右侧详情各自返回原行；无series项正确禁用 | G提示；真实 A+N | 部分实测：M10#4–5和M12#2–3证Updates选中tab初焦、Back Following；M12游客居中登录提示无重复错误/重试。C12/C13通知刷新保焦通过；真实通知行/已读写入未验证。 |
| L09 追更 tab | 追更卡片/新集状态，与普通history布局不同；H230–249，C1081–1128 | LibraryRoutes.kt:75–79、118–135 | 追更→首/末卡→播放/详情→Back原追更tab/scroll；取消追更服务端复读一致；游客不提供假卡数据 | G提示；数据 A，写 W | 部分实测：M#18游客追更提示，无假卡；真实数据/取消追更写入/播放返回未验证。 |
| L10 预约 tab·已上线 | 预约已上线/待上线子切换及count；H255–261，J3944–3951 | LibraryRoutes.kt:106–108、118–127、148–161 | 预约→已上线→可播网格→播放/Back同子tab/原卡；切其他追更tab再回保持 | G提示；真实 A+N | 部分实测：M#19预约默认已上线子tab/登录提示；真实记录、播放返回及tab保持未验证。 |
| L11 预约 tab·待上线 | 封面86×120、日期/状态、取消预约动作；H255–261，C1210–1214，J7780–7858 | LibraryRoutes.kt:148–161 | 预约→待上线→首/尾行→取消预约→相邻焦点/重读；缺可用ID不假显示操作；无记录空态 | G提示；真实 A+W | 部分界面取样：M#19待上线子tab可见；未确认该子tab/真实预约行/取消写入。 |
| L12 通知行/未读badge/popup | poster98×132、metadata/time/heat、未读整行；popup队列；J2664–2827/2723–2754，C1210–1214 | LibraryRoutes.kt:204 NotificationRow；A/AppRoot.kt:188–203、266–270 | 单条读/全部已读后badge更新；popup关闭/排队不抢视频控制；owner切换清旧队列；后台迟到无跨号泄漏 | G空态；真实 A+W | 部分游客实测：M12单一居中登录提示/无错误重试，M10/M12选中tab焦点及Back正确；真实通知行/badge/popup/已读写入未验证。 |
| L13 库深页自动分页/返回 | 旧保留已加载数量和次序；J4032–4042、629–773 | LibraryRoute+shared poster pagination；LibraryViewModel return reconcile | 历史/收藏/点赞/追更/两预约各到第三页→播放→Back；深度/scroll/item保留，删除/新进度后只合理对齐；无加载更多按钮 | G+N；账号分支 A | 仅受控UI通过：C1深详情回库保卡；真实各类库第三页与增删/播放返回未验证。 |
| ST01 统计入口/硬件Back | 历史统计入口；一次Back关闭并恢复library-statistics；H298–315，J3590、9339–9343 | F/library/LibraryStatistics.kt:38 StatisticsRoute、49 back；AppRoot.kt:207–210已加Statistics优先back分支 | 历史→统计→焦点到柱/类型→硬件Back一次应回统计入口；显式‹也验；root已静态修正，仍须实际按键核销 | G+N | 部分实测通过：M10#1–2统计初焦Back、硬件Back精准回History:statistics；C12/C13统计入口/刷新不抢焦/硬件Back与显式‹回焦通过。真实各柱/类型和全部媒体上下文未穷举。 |
| ST02 今日/本周/本月总量 | 含今日日期及各汇总卡；H298–315，J9317–9390 | LibraryStatistics.kt:38–115 | 实际播放计时→统计核对今日/周/月；暂停/seek/后台不累计；日期与owner正确，空记录自然为0 | G+N；云owner A | 部分界面取样：M#14今日/周/月13分钟和日期可见；真实计时、暂停/seek/后台排除与owner未验证。 |
| ST03 七日趋势/选日 | y轴/3格网线/值/weekday/date、选中摘要；watch-statistics.css:16–100 | LibraryStatistics trend组件 | 左右逐7柱、上下离开/返回；选日摘要/颜色准确；640/960矮屏不裁尾部；实际当天增量可见 | G+N | 部分界面取样：M#14七日柱/日期可见；逐柱/摘要、640与实际增量未验证。 |
| ST04 类型/题材偏好 | 两种偏好切换、轨道/比例/题材网格；watch-statistics.css:116–134 | LibraryStatistics preference组件 | 类型↔题材→所有项纵滚→Back；真实duration/ratio不把文本列表当完整图形；未知值不伪补类别 | G+N | 仅受控焦点子范围通过：C12/C13统计刷新保持柱/题材焦点；真实类型/题材全部项、duration/ratio与完整滚动未验证。 |
| ST05 重置统计 Dialog | 独立重置、不删历史；J9317–9390，H662 | LibraryStatistics reset；LibraryViewModel.requestResetStatistics | 重置→默认取消→Back不改→确认后统计清零且历史仍在；owner正确；焦点返回重置按钮 | G；账号owner A | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 所列账号/写入/手机/设备/更新分支仍需对应环境证据。 |

## 账号：登录方式、国家、编辑、MFA、同步

账号不是若干新增页面tab：主登录方式为扫码/手机号；AppCode 是实际国家/响应条件下的手机验证码路线与必要操作步骤；MFA 是认证中间态。不得为了覆盖矩阵随意发短信或写真实账号，缺授权凭证就准确标未验证。

| ID / 项目 | 旧真实结构与锚点 | 当前入口 | 必要 DPAD / Back 路径 | 环境 | 结果 / 证据 |
| --- | --- | --- | --- | --- | --- |
| A01 游客两卡/方法切换 | 1:1账号卡/同步卡，heading、条件显示方法按钮；H319–353，C878–885 | F/account/AccountRoute.kt:67–93、123–175 | rail→扫码/手机号→同步卡；游客sync/import禁用并说明必要账号状态；只有真实可用方法显示，不孤立无用chip；640/960均可达 | G+N | 部分实测：M#22guest两卡/扫码等待/同步合并禁用，#23手机号编辑；640/全部方法/同步卡导航未完整验证。 |
| A02 扫码登录内联panel | QR280白底、status/expiry/刷新/取消；H323–334，J4285–4320、3591 | AccountRoute.kt:67–81、123–140 | 生成QR→刷新→等待/失效/错误→取消；硬件Back一次先取消精确attempt；HOME/换页后迟到认证不登录 | G+N；真实确认 A+P | 部分实测：M#22 QR等待/600秒；刷新/过期/取消/后台迟到与A+P真实确认未验证。 |
| A03 手机号初始阶段 | 国家+号码，先获取码，code/login/change-phone后显；H335–341，J4326–4412 | AccountRoute.kt:123–175 | 选手机→国家→号码编辑→无效号码提示；初始不提前挤出验证码/登录；下一阶段再显code/action | G；发码 A+W | 部分实测：M#23空手机号及初始获取码阶段；无效号码/国家/发码和下一阶段未验证。 |
| A04 国家/地区 Dialog | 当前国家、列表/关闭；H663，J2354–2370 | AccountRoute.kt:188–191、247–252 | 国家按钮→初焦当前项→上下长列表→选新国→回号码；Back取消恢复原国家按钮；名称/区号完整 | G | 未验证：旧build2截图不作为当前国家列表DPAD/选择/取消/回焦通过。 |
| A05 电话编辑数字键盘 | 780宽，号码/错误、数字/删除/完成、QR同屏；H664，C892/926–936，J2372起 | AccountRoute.kt:193–199、209–240 | DPAD0–9/删除/完成；遥控数字/DEL；无效完成不关闭；Back保留编辑文本关层/回号码；不提交登录 | G | 部分实测：M#23/V空号键盘数字1居中白焦点，未提交；C1账号键几何通过。0–9/DEL/完成/Back未逐项执行。 |
| A06 电话/代码LAN编辑 | 手机同LAN、5分钟/关闭失效、TV继续；H664，number-input.js | AccountRoute keypad phone editor；AccountViewModel foreground | 真实手机输入→TV填值；关闭/HOME/换页后旧session不再修改；回来新session不接受旧提交；不以本地fake回调代替手机链路 | G+P | 未验证：只有TV侧手机QR可见，无P真实提交/旧session撤销证据。 |
| A07 SMS验证码阶段 | code/login/change-phone/countdown/错误；H338–339，J4326–4412 | AccountRoute phone表单、AccountViewModel | 经授权实际发码→编辑验证码→错误/正确登录→换手机号；倒计时/重试/焦点与国家号码准确；长期等待不叠发 | A+W+P；UI受控另记 | 未验证：缺真实账号/适用响应或A/W/P链路；本地迁移/夹具/TV界面不能替代本行认证或云端成功。 |
| A08 AppCode路线/指引 | 国家/响应条件的App验证码说明及3步；H340/351，J4332–4338 | AccountRoute.kt:123–175 appCode分支 | 对真实适用国家/响应→AppCode说明与编辑→提交→失败可恢复；同号码/国家不丢；不可删必要操作步骤充当“去解释” | A+P；无样本待条件 | 未验证：缺真实账号/适用响应或A/W/P链路；本地迁移/夹具/TV界面不能替代本行认证或云端成功。 |
| A09 MFA上行短信 | 收件号/内容/二维码、90秒确认说明、我已发送/取消；H342–348，J4418–4428 | AccountRoute.kt:94–121 | 真实MFA→核对号码/内容→已发送→等待/过期/错误；Back先撤销认证；重复确认不重启并行会话 | A+W+P；UI受控另记 | 未验证：缺真实账号/适用响应或A/W/P链路；本地迁移/夹具/TV界面不能替代本行认证或云端成功。 |
| A10 MFA二维码放大 | 确认放大，返回仅关放大；H344，J9657–9659 | AccountRoute.kt:201 | QR→确认放大→Back回原MFA、不取消认证→再Back取消；二维码/号码/内容未裁切 | A+P；需MFA样本 | 未验证：缺真实账号/适用响应或A/W/P链路；本地迁移/夹具/TV界面不能替代本行认证或云端成功。 |
| A11 登录后profile | avatar/name/phone mask/退出；H350，J4430–4450 | AccountRoute.kt:87–93 | 真实登录→资料正确→切页/冷启仍正确；私密号码脱敏；账号改变旧profile立即失效 | A+P | 未验证：缺真实账号/适用响应或A/W/P链路；本地迁移/夹具/TV界面不能替代本行认证或云端成功。 |
| A12 云同步 | 状态/详情/立即同步；同剧较新进度规则；H353，J4187–4219 | AccountRoute.kt:178–184 | 真实sync→busy/完成/失败/重试；统计/库正确owner；同步中离页/切号旧工作不落新账号 | A+W+N | 未验证：缺真实账号/适用响应或A/W/P链路；本地迁移/夹具/TV界面不能替代本行认证或云端成功。 |
| A13 合并登录前记录 | 原guest保留、剩余/结果、较新进度；H353，J4187–4219/4276 | AccountRoute sync/import；AccountViewModel | 有guest记录→登录→合并→剩余/部分失败重试→退出仍guest原记录；不把fixture合并算真实云写通过 | G建样本；A+W | 未验证：缺真实账号/适用响应或A/W/P链路；本地迁移/夹具/TV界面不能替代本行认证或云端成功。 |
| A14 退出账号确认 | 原退出动作/确认/取消；J4430–4450，H662 | AccountRoute.kt:202–204 | 默认取消/Back保登录→确认退出→guest库恢复；换号后旧手机号editor/auth/同步失效；焦点有有效入口 | A | 未验证：缺真实账号/适用响应或A/W/P链路；本地迁移/夹具/TV界面不能替代本行认证或云端成功。 |

## 设置滚动卡片、规则、公告、更新、许可

旧TV设置没有新增一级/二级tab菜单。下表是原卡片/选项组；同组每个值都要操作且冷启动复核。桌面/WebOS选项、Android隐藏音量/命令抽屉不应硬加回TV。

| ID / 项目 | 旧真实结构与锚点 | 当前入口 | 必要 DPAD / Back 路径 | 环境 | 结果 / 证据 |
| --- | --- | --- | --- | --- | --- |
| SE01 公告inline/动作 | 有未读才展示，title/summary/body/action；H359–362，announcements.js:116–138 | F/settings/SettingsRoute.kt:54–65、179 AnnouncementActions | 实际公告→每action/ack；规则动作落对应卡；不可dismiss不得假ack；空公告不占空卡；长正文/动作可滚动；返回原焦点 | G+N；需公告样本 | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| SE02 公告详情Dialog条件分支 | 依实际公告动作/原打开方式核对，不能强制把inline正文改modal；J10032–10064 | SettingsRoute.kt:104–109 | 只有实际触发该Dialog时验标题/正文/操作→Back一层回原卡；无触发源记录不可达，不能凭Dialog代码写通过 | G+N；需公告样本 | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| SE03 规则自动修复开/关 | enabled状态/检查/关闭能力；H364–370，J9922–9964 | SettingsRoute.kt:202 RulesSettingsCard | 开/关→状态变化→冷启保持；关闭期间不会假称active；按键busy不重复；旧重复关闭按钮不需为了DOM重复造控件 | G+N | 部分实测：M12#4实际规则/设置控件居中及重复说明移除；未逐值开关/冷启，规则功能未验证。 |
| SE04 规则检查/下载/验证/应用/回退 | checking/available/apply、可信状态、失败可重试；同H/J | RulesSettingsCard:202–236；SettingsViewModel | 检查→真实候选→下载/verify→应用；失败保旧active→重试；关闭/离页恢复正确；签名拒绝不伪成功 | G+N；需真实签名候选 | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| SE05 侧栏选择 | 展开/仅图标；H372起，J10102–10347 | SettingsRoute.kt:68 | 两值分别确认→立刻继续rail导航→冷启；焦点不因文字隐藏丢失；同时核G02 | G | 部分实测：M12#4侧栏设置控件居中，C13两rail滚动/startup/prestart通过；设置两值逐次切换和持久未验证。 |
| SE06 启动页选择 | 推荐/排行榜/新剧/历史/收藏；H设置startup组 | SettingsRoute.kt:69 | 五值逐个设→退出冷启→落对应主页面；首次可用焦点；最后恢复用户期望值并记录 | G+N | 部分实测：M12/M13真实History冷启动selected/focused可见；C13延后startup/prestart受控通过。其余四启动页逐值冷启未验证。 |
| SE07 语言选择 | 简中/繁中/日文；H语言组，J10102–10347 | SettingsRoute.kt:70 | 三值分别切→当前页/rail/弹层/错误文案→冷启；长日文不裁切，用户内容不机械翻译；焦点不丢 | G+N | 未验证：人工仅zh-CN；C2字符串加载替换不代表三语言全页/弹层/冷启视觉通过。 |
| SE08 推荐方向 | 全部/横屏/竖屏；H方向组 | SettingsRoute.kt:71 | 三值→推荐换批/播放取样→冷启保持；读取中切值不接受旧方向批次 | G+N；需方向样本 | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| SE09 自动隐藏侧栏 | 原autoCinema开关；H对应组 | SettingsRoute.kt:72 | 开/关→卡片/播放控制获焦及超时→Back；进入/离开隐藏后rail可恢复，非播放页不乱隐藏 | G+N | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| SE10 推荐自动全屏 | AndroidTV原有开关；H对应组，J10393–10397附近平台分支 | SettingsRoute.kt:73 | 开/关→Home推荐实际播放→全屏/返回频道；不新增桌面全屏行为；冷启持久 | G+N | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| SE11 竖屏背景 | 黑色/模糊；H对应组 | SettingsRoute.kt:74 | 两值→竖视频→两侧画面/字幕/模糊效果→Back；不覆盖/拉伸主视频；物理性能另记 | G+N；C3结论 D | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 所列账号/写入/手机/设备/更新分支仍需对应环境证据。 |
| SE12 弹幕区域 | 默认全屏/半屏/四分之一；H对应组 | SettingsRoute.kt:75；F/player/Danmaku.kt | 三值→真实有弹幕段→轨道范围/字幕/重复seek；持久；空弹幕样本不能判渲染通过 | G+N；需弹幕段 | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| SE13 弹幕字号/预览 | 100/125/150/175/200%，预览真文本+emoji+128赞88高框；C1223，J10292 | SettingsRoute.kt:76、DanmakuSizePreview | 五值每个→预览文本/emoji/赞数完整→真实弹幕→冷启；不缩成单行普通说明 | G；真实弹幕 N | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| SE14 下集准备 | range/完整两种；H预取组 | SettingsRoute.kt:77 | 两值→播放可预取episode→下一集；显示选中/冷启；流量/缓存/无权失败按真实结果，不以UI选择代替引擎成功 | G+N；网络分支需样本 | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| SE15 MPV解码 | 自动/软解，按下次加载生效；H解码组 | SettingsRoute.kt:78；播放coordinator | 两值→换集重新加载→诊断requested/actual核对；持久；模拟器结果单记，C3 AUTO策略/音画另需D | G+N；C3 D | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 所列账号/写入/手机/设备/更新分支仍需对应环境证据。 |
| SE16 更新检查/版本/说明 | 当前版本、检查、可用新版本；H468–474，J9990–10031 | SettingsRoute.kt:79–101 | check→checking/uptodate/available/failed→重试；版本/说明来自候选，不硬塞“已连接”；相同/旧版本不假更新 | G+N+U | 未验证（真实更新流程）：更新IDLE隐藏/版本去重属本轮获授权展示调整；M12#4只证设置所列控件/说明观察，缺U真实候选及检查各状态完整路径。 |
| SE17 下载/取消/验证/安装器返回 | update动作及系统安装；旧Android bridge负责系统UI | SettingsRoute.kt:87–96；SettingsViewModel.kt:43–52 | download→取消/重试→verify→未知来源授权→安装器取消/返回→原按钮；错误可恢复，重复确认不叠任务 | G+N+U；实际TV安装器 D | 未验证（真实U/D完整产品链）；C1平台元数据/权限回调/导出字节清理子范围通过，不等于真实下载至系统选择器/安装完成。 |
| SE18 保存安装包系统选择器 | 必要原Android下载保存能力以bridge/更新实现核对；不把新版本状态当保存成功 | SettingsRoute.kt:95、99 | ready→保存→系统选择器取消/完成→回设置；文件名/内容正确；拒绝写入有错误；失去candidate不假显示旧文件成功 | G+U；系统UI | 未验证（真实U/D完整产品链）；C1平台元数据/权限回调/导出字节清理子范围通过，不等于真实下载至系统选择器/安装完成。 |
| SE19 开源许可列表/正文 | H472/J10393–10396启动native showLicenses；正文需旧Android bridge作补源 | SettingsRoute.kt:100、110–118、144 SettingsModal | 设置→许可列表逐项→长正文滚动→正文显式返回回列表；硬件Back/关闭回设置原按钮；离线可读；不得凭网页DOM推断旧系统许可页布局 | G离线 | 仅受控UI/阶段观察：C1许可正文DPAD滚动/返回/关闭通过，V有build6截图；逐份许可和最终包离线全链未穷举。 |

## 共享播放器、选项、弹幕、评论、结束推荐与诊断支持

下列操作至少分别在 Home嵌入、独立播放、全屏模式走适用分支。一个控制图标截图不能证明隐藏控制、播放状态、网络更换、物理解码或真实写入全部等价。

| ID / 项目 | 旧真实结构与锚点 | 当前入口 | 必要 DPAD / Back 路径 | 环境 | 结果 / 证据 |
| --- | --- | --- | --- | --- | --- |
| P01 stage/标题/右侧互动/clock | 同一video stage、title/meta、赞/收藏/评论计数；H528–579，C223–228/253–255 | F/player/SharedPlayerStage.kt:59、142–190 | Home与独立播放、横/竖各取样；视频比例/留边/title/count/clock位置正确；收藏五角星；自然高度单位不裁切；评论开关不重建视频 | G+N；赞真实 A+W | 部分阶段实测：H5 Home视频/完整万字/五角星；C1计数几何。独立横竖/评论让位与完整位置未逐项核销。 |
| P02 隐藏控件单次确认 | 同一次确认揭示并切播放，不需第二按；4秒自动隐藏；J2457–2463、283附近 | SharedPlayerStage onPreviewKey；PlayerViewModel.togglePause/revealControls | 等控件隐藏→一次确认暂停→一次恢复；长按不重复toggle；遮罩/面板打开不透传；失焦/paused不误隐藏焦点 | G+N | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| P03 MENU/toolbar与方向 | MENU落最后bottomcontrol；Android无commanddrawer；J1179–1194、2988–3028 | SharedPlayerStage.kt:82 controlIds、235–243；PlayerViewModel.handleRemote | MENU→toolbar→左右全控件→Up时间轴/视频；再MENU恢复最后按钮；无隐藏音量或桌面菜单；确认只触发该按钮 | G+N | 仅受控UI通过：C1 MENU恢复最后控件/闲置stage不抢焦；真实toolbar全部按键方向未逐项执行。 |
| P04 seek/按住seek/边界 | 左右±10秒及repeat；timeline；J2465–2467、2490–2493、2510–2516 | SharedPlayerStage timeline；PlayerViewModel.seek/handleRemote | stage/时间轴分别左/右短按与长按→0/duration边界；不偷触频道/评论；seek后字幕/弹幕窗口不沿用旧位置 | G+N | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| P05 上下换剧/换集 | Home非全屏上/下换推荐；独立/全屏上/下换集，不repeat；J2495–2507 | Home feed handlers；PlayerViewModel.handleRemote/stepEpisode | Home普通态换剧；Home全屏/独立换集；首/末集边界/锁集；长按只换一次；返回来源未被换集重写 | G+N | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| P06 选集控制/系列控制 | 原控件、仅有季时显示；H底部controls，J2988–3028 | SharedPlayerStage.kt:235–237→DetailRoute drawer | controls→选集/系列→按D02/D03/D10；Back恢复相应toolbar焦点及播放意图，不意外seek/退页 | G+N | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| P07 清晰度面板 | 右下浮层、auto+实际qualities、选中与焦点；H610–628，C相关player-options | F/player/PlayerPanels.kt:45、57–71 | 打开初焦当前项；auto及每种真实quality分别切；换源保时间/暂停意图；失败可恢复；Back回quality控件；不声称未返回的清晰度通过 | G+N；需quality项 | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| P08 速度面板 | 0.5/0.75/1/1.25/1.5/2；H610–628 | PlayerPanels.kt:72–76 | 六值逐个→媒体速度实际变化/时间推进→paused时切仍paused；Back回speed；换集/冷启按持久契约核对 | G+N | 仅受控UI通过：C1速度六值两列/初焦/矮屏尾行关闭及居中；真实六速度变化、paused/冷启未验证。 |
| P09 全屏与系统Back | fullscreen按钮/返回优先级；Hcontrols，J3590起 | SharedPlayerStage.kt:110 BackHandler、243；PlayerViewModel.back | Home嵌入→全屏→Back一次退全屏；独立全屏→面板→Back先关面板再退全屏再回来源；rail/方向/音频无幽灵残留 | G+N | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| P10 弹幕开/关与render | 弹幕轨道、emoji/赞、时钟同步；Hcontrols，J1035、9555、10248–10317 | SharedPlayerStage.kt:241；F/player/Danmaku.kt | 开/关→有数据段；seek/换集/暂停/恢复；避免同屏碰撞/错误重复；区域/字号结合SE12/13；空数据不填渲染PASS | G+N | 仅受控UI通过：C1弹幕像素不越界/离页清理；真实段、区域字号/seek时钟与发布未验证。 |
| P11 发送弹幕面板/输入 | 原底部发送浮层、3行输入、扫码/发送；H628，J10248–10317 | SharedPlayerStage.kt:242、331 PlayerComposer；PlayerPanels DANMAKU_COMPOSER | 打开→输入/Back→返回发送控件；空内容不能发；游客必要登录态；发送busy不可重复；真实发后同视频可读、失败保输入 | G界面；A+W真实发布 | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 所列账号/写入/手机/设备/更新分支仍需对应环境证据。 |
| P12 弹幕扫码编辑/确认 | QR编辑有时限/网络提示/关闭失效，TV继续发送；H693与number-input相关实际分支 | SharedPlayerStage.kt:343 PhoneEditorDialog；PlayerViewModel.startPhoneEditor | 手机提交只填草稿、电视明确发送；关闭/过期/后台/换集失效；收到后取消不写；Back关QR再关composer | G+P界面；A+W发布 | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 所列账号/写入/手机/设备/更新分支仍需对应环境证据。 |
| P13 本集评论右drawer | clamp(380,30vw,480)右侧、comment title/count、列表、底部2行composer；H661，J785–958 | PlayerPanels.kt:39、52–55；PlayerDiscussion.kt:40 | 右评论动作→drawer；视频/标题/clock/计数按旧让位；列表滚动但composer固定底部；Back一次回评论动作，播放不重开/音频不中断 | G+N；需comments样本 | 仅受控UI通过：C1右drawer原宽/无more；真实评论、视频让位/composer/Back音画未验证。 |
| P14 评论内容/分页/错误 | avatar/name/emoji/text/time/like/reply/deleteown；独立comment pager；J785–958/713–722 | PlayerDiscussion.kt:40–127 | 首/尾/多页DPAD→自动续页且焦点进新项；无加载更多；失败重试；切集/关drawer旧页结果不写当前集；无评论空态 | G+N；真实写 A+W | 未验证：缺真实评论多页/两父thread多reply的DPAD、错误、回焦和迟到数据样本；JVM状态机不算真实UI通过。 |
| P15 回复展开/收起/独立分页 | 每父评论展开N/收起，独立reply pager；J864–882、943–960 | PlayerDiscussion.kt:31–95、117；PlayerViewModel.toggleReplies/loadReplies | 至少两父thread分别展开/收起→各尾继续；DPAD焦点到该父新增reply，不串父id；一条失败不阻其他；关层/换集/切号迟到被丢弃 | G+N；需多reply样本 | 未验证：缺真实评论多页/两父thread多reply的DPAD、错误、回焦和迟到数据样本；JVM状态机不算真实UI通过。 |
| P16 评论点赞/回复/取消目标 | 原comment like/reply/cancel-target；H661，J785–958 | PlayerDiscussion.kt:115–123；PlayerComposer；PlayerViewModel.replyTo/likeDiscussion | guest按动作给必要登录反馈；真实like前后/重读一致；reply目标可见→取消回普通comment；Back优先关输入/面板，无双写 | G提示；A+W | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 所列账号/写入/手机/设备/更新分支仍需对应环境证据。 |
| P17 评论发送/本人删除确认 | send2行composer、own delete/default cancel；H661–662 | SharedPlayerStage.kt:316 PlayerDialog、331 PlayerComposer；PlayerViewModel.publish/deleteDiscussion | 授权账号发comment/reply→实际显示并复读；删除own→取消/Back不删→确认服务端删除；失败可重试；输入/焦点/计数准确 | A+W；可只验受控UI另记 | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 所列账号/写入/手机/设备/更新分支仍需对应环境证据。 |
| P18 下集/下一季连续播放与提示 | EOF自动下集/严格相邻季；末集剩余≤3秒仅展示可播下一季封面、标题与季位置，不可点击；H551–554，J4836–4867、5094–5187、9579–9596，next-season-hint.js:36–52 | SharedPlayerStage nextSeasonHint；PlayerViewModel.onEnded/resumePendingContinuation；待播预约另按P25 | 普通EOF→下集；季末有严格相邻可播下一季→第一集；提示仅在末集正在播放、remaining>0且≤3秒和允许展示时可见，暂停/seek/面板/后台隐藏；手动切换/失败/后台迟到不抢新视频 | G+N；需下一季样本 | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| P19 结束推荐/倒计时/取消 | 独立player季末推荐横排，首卡30秒，manualOnly不自动播；J4869–5038，end-recommendations.js:14–90 | PlayerPanels END_RECOMMENDATIONS；PlayerViewModel endRecommendation offer/countdown | 无下集时出现真实推荐；首卡focus/30秒条件→只触发一次；manualOnly只允许手动；移开focus/Back/手动选/换源/后台/切号取消，取消后不重启；空推荐可关闭；不让toolbar罩住 | G+N；需EOF/推荐样本 | 未验证：真实EOF/related首图焦点就绪、30秒一次倒计时及全部取消路径未逐项取样。 |
| P20 loading/失败/重试 | 分阶段loading、firstframe/失败、安全错误；H551–554，J2536–2569、2879–2965、3364 | SharedPlayerStage.kt:258；PlayerViewModel preparing/failure | 慢请求/首帧前/换集/失败→重试/诊断；状态不假报connected；取消后不接受旧首帧/错误；恢复后保暂停/时间意图 | G+N；故障受控另记 | 未验证：本轮未逐项执行本行完整选项、真实数据和返回路径。 |
| P21 诊断弹层 | 当前判断/建议/依据与详细数据，支持、刷新诊断、关闭；无可见导出动作；H617–628，J3124–3182、3201–3307、9102–9104 | PlayerPanels.kt DIAGNOSTICS、PlayerDiagnosticDetails | controls/error→诊断→纵滚到底→刷新→关闭/Back回原控件；判断/建议/依据与数据取当次source，刷新不重开媒体且保持滚动/焦点；内容脱敏，不用诊断文本替代实际音画通过 | G+N；C3 D | 未验证：真实当前源诊断滚动/刷新/回焦与失败向量未逐项取样；纯分类/JVM不替代。 |
| P22 支持弹层/支付方式切换 | 诊断内支持直接打开单张大QR，微信/支付宝method切换同一图与标题；初焦微信，一次关闭回诊断；H526，J9600–9653，C1037–1052 | SharedPlayerStage SupportDialog（单图method结构由owner恢复，待最终包定位） | 诊断→支持默认微信→Right/确认支付宝→Left/确认微信；Up到关闭、Down回当前method；Back/关闭一次回诊断支持按钮；两个渠道QR分别完整，不存在二级放大层；不执行付款 | G离线 | 仅受控UI通过：C1单大QR method替换、默认焦点、Back/关闭一次退出；最终包实际全按键复验待完成，不付款。 |
| P23 真实音画/解码/系统音量 | Android使用native MPV，HTML音量隐藏；J3059–3062；物理C3额外策略 | SharedPlayerStage surface；coordinator/MPV诊断 | 真实横/竖、自动/软解、暂停seek换集、长播放及系统音量；记录requested/actual/输出/掉帧/可见首帧/听到声音；模拟器不能替代C3结果 | G+N；C3 D | 部分阶段观察：H5模拟器真实视频/时钟；系统音量/听音/长播/各解码未穷举，物理C3未验证。 |
| P24 季末追更确认 | 仅player/同owner/ongoing/未follow/已登录/无其他confirm时提示；默认暂不追更，关闭后再offer推荐；J4874–4916 | PlayerEndPrompts.kt PlayerEndPromptDialog；SharedPlayerStage endPrompt；PlayerViewModel.presentEndState/confirmEndPrompt/dismissEndPrompt（FOLLOW） | 自然EOF→确认先焦暂不追更；暂不/Back→后续推荐；确认→真实follow并复读；失败留窗可重试；换视频/切号后旧确认不可写新上下文 | A+N+W；需ongoing样本 | 未验证（真实A+N+W）；C1 EOF确认默认取消/busy/重试/下一prompt回焦通过，不代表真实follow/预约写入。 |
| P25 下一季预约确认 | 有reservation_id的未来季才offer；已预约仅提示；游客登录指引；已登录默认稍后、确认后区分待确认与成功；J5190–5235 | PlayerEndPrompts.kt PlayerEndPromptDialog；SharedPlayerStage endPrompt；PlayerViewModel.presentEndState/confirmEndPrompt/dismissEndPrompt（RESERVATION） | 下一季未来/未开放/已预约/游客/已登录分别取样；稍后/Back不写；确认pending不可误报已预约，成功后真实重读；失败可重试；换源/换号不继续旧预约，之后追更/推荐顺序正确 | G提示；真实A+N+W | 未验证（真实A+N+W）；C1 EOF确认默认取消/busy/重试/下一prompt回焦通过，不代表真实follow/预约写入。 |

## 动态选项登记表（执行时扩行）

R02/R03/R04/R06、S11、真实quality及calendar日期必须附当次实际返回选项清单。仅有label翻译、代码enum或已有fixture不足以证明服务当前提供该内容。以下空行不能填 PASS；执行者按真实返回复制扩行并关联矩阵ID。

| 关联ID | 来源/抓取时间/owner | 主type ID/label | 子榜或filter type ID/label | option ID/label/默认/可用 | 操作后数据/截图 | 结果 |
| --- | --- | --- | --- | --- | --- | --- |
| R02/R03 | 待真实响应 | 待填 | 待填 | 待填 | 待填 | 未取样 |
| R04/R06 | 待真实响应 | 待填 | panel/background分别登记 | 待填 | 待填 | 未取样 |
| S11 | 待真实响应 | category | 待填 | 含全部及所有返回项 | 待填 | 未取样 |
| P07 | 待真实媒体响应 | series/episode脱敏ID | quality | auto及所有返回quality | 待填 | 未取样 |
| N04 | M#9/#12，2026-12-07，guest | calendar | date | 当日2026-12-07；其余日期未操作 | 当日两条已上线；V/calendar-centered-build8.png | 部分取样；未穷举日期/横滚/播放返回 |

## 源码确认的差异与条件边界

1. **统计硬件Back（ST01，页面返回已观察，原焦点待最终验证）**：旧J3590直接closeWatchStatistics，J9339–9343还原library-statistics；最初StatisticsRoute只有显式‹而AppRoot内容区Back先回rail。root已修AppRoot.kt:208，在无overlay且Statistics时优先navigation.back；本报告已只读看到该分支。M#14–15历史阶段只证回历史、focused仍在其他rail；M10#1–2后续实际初焦Back及硬件Back精准回statistics，C12/C13新增入口/刷新/硬件Back和显式‹回焦已通过。只核销这些范围，不把历史case标题或源码修正充当其他设备PASS。
2. **红果榜正文inline筛选（R04，受控UI已过，真实selector待取样）**：旧J7056–7078/7102–7143实际调用updateRankFilterPanel、填sub.panels/background并绑定事件；recommend/hot_play可折叠，其他子榜direct展示，并非死DOM。当前DiscoveryRoute RankedWorkspace:308已调用InlineRankFilters:326–385，正文结构已恢复，C1的hot折叠/展开及direct立即应用已过；仍需最终包对真实selector取样，核展开/收起、摘要、选项、Back及播放返回，不把源码存在填成UI PASS。旧inline panel选择J7125只设rank_panel，background选择J7134清panel；Dialog的panel/background在J7170/7177双向互斥，别混同两条路径。默认background取旧J7011–7013选中项，摘要见J6990–7005。
3. 当前用户允许物理C3、真实auth/服务端写入、完整Linux libmpv重建在缺设备/凭证/环境时准确标未验证。这些不能成为虚构PASS，也不阻止先核销所有可游客复现的导航/视觉。Linux重建不是UI条目，本表不代替最终构建/源码ZIP及hash交付审计。
4. 暂无真实演员selector、>5演员、MFA、特定公告、更新候选、未来可预约季、多reply等样本时，分别保留该行未验证。受控UI/fixture证明最多覆盖布局、按键、取消与owner隔离，不能充当真实账号成功、真实写入、真实网络响应或物理解码证据。
5. 旧可见“已加载N”在搜索J6561、红果榜J7562–7568、媒体库J4107实际存在；Home“已加载至少”是aria/title。雷达日期/指标/类型/stale/条数亦在旧J7498–7523。不可机械把这些实际业务内容与冗余实现说明一并删除。成功态“加载更多”不是旧TV入口，自动尾页与错误重试才是分页验收目标。
6. 不把旧Android不可达的应用/支持独立侧栏、桌面/WebOS/WASM选择、HTML音量、Android command drawer列为缺功能；以J8659、1160/1179–1194、3059–3062及C275等实际平台显隐为准。支持仍从诊断进入并按P22验收。设置也没有凭空新增的tab。 诊断没有旧TV可见导出按钮（H628/J9102–9104）；不以内部export函数或回调要求新增入口。诊断支持是H526/J9625–9633的单大QR+method切换，不把不可达support-page的双卡/放大步骤纳入P22。

## 每轮证据页眉模板

| 字段 | 执行者补记 |
| --- | --- |
| APK路径/SHA-256，source commit/dirty | 待填 |
| 设备型号/API/ABI；物理尺寸/density/viewport/font_scale | 待填 |
| 日期/语言；guest或账号脱敏owner | 待填 |
| 本轮核销ID与未取样项 | 待填 |
| 每ID按键序列、起止状态、截图/视频/日志路径 | 待填 |
| 失败现象/最小复现；修正后新包身份与复测证据 | 待填 |

本轮冻结范围为既有144行清单、逐行部分范围和上述证据索引。仅编辑本矩阵，未写产品/其他报告/交付文档，未运行构建或设备；未把测试总数、case标题、旧候选或源码存在换算为整行通过。统计/通知、启动可见性与日期已按C12/C13和M10/M12/M13补证；最终新提交clean产物身份由主会话另行绑定，不为此重复测试或追加全矩阵核销。
