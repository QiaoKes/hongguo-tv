# 首页各频道与侧栏布局复核

日期：2026-12-07。响应用户“加载更多原 UI 没有”“不同 Tab 布局都 review，不要画蛇添足”。旧 TV 基线为 `dbe3517887cb53556340bcdb549e4fda80b18e8f`，当前比较点为原生提交 `f9e6a97` 及本轮后续改动。初始负责 Home 与 AppSidebar；主会话随后明确追加 Theme 与独立焦点滚动测试，见下方追加审查。未运行 Gradle、ADB 或 MCP；下列“已复核”指源码/库字节码核对，设备截图通过另由主会话记录。

## 对照与处理

| 页面/模式 | 旧 TV 实际锚点（均为 git show dbe3517 路径） | 原生对照与本轮结果 |
| --- | --- | --- |
| 关注/漫剧/真人剧/推荐 | `core/cmd/hongguotv/ui/index.html:86–94`；`app.css:90–96`；`app.js:4580–4582` | `HomeChannelBar` 保留原四频道顺序、换一批、76px 最小宽度、4px gap、9/18px tab 内边距与选中/焦点分离。没有增加第五类内容或加载更多按钮。频道切换仍调用原有 HomeViewModel 各 channel。 |
| 频道遥控器方向 | `app.js:1755–1762`：Left/Right 频道、Left 边界回侧栏、Down 进入可见 feed、Up 返回侧栏 | 修复原生缺少的 Up 回侧栏；加载/未登录/失败/空状态不把 Down 引到新增状态按钮或被遮住的媒体控件。主会话另协调侧栏 Right 在 Home 无可播内容时进入频道。 |
| 首页加载/空推荐/关注未登录/失败 | `index.html:535–539`；`app.css:229–232`；`app.js:4726–4736,8145–8156` | 确认原生使用居中 TvLoading/TvEmpty/TvError、并附加登录/刷新/重试按钮，偏离旧页面。现恢复左 8% / top 33%、max500px、clamp(28px,3vw,48px) 标题的 hero 状态区；删除这三个新增按钮。登录仍由“我的”完成，频道/换一批保留刷新重试，未删业务能力。关注保留必要“在我的账号中登录红果账号”指引；失败保留安全错误信息。重复品牌 kicker 按用户去冗余要求不恢复。 |
| 首页计数/切换提示 | `app.js:4568–4577`；`app.css:227–228` | 当前 `1 / N+`、top88/right34、15sp 与旧版一致。`ui.feedPositionAtLeast` 的“已加载至少”在旧版 aria-label/title 与当前无障碍语义中都存在，不是新增可见文案，未误删。用户已要求删除冗余可见“↑↓切换”，不恢复。按 root 评论面板协调新增 `HomeRoute.showCounter=true` 默认参数，可在评论打开时隐藏计数。 |
| 侧栏主导航/底部导航 | `index.html:60–81`；`app.css:22–37` | 推荐/找剧/排行榜/新剧/历史/收藏/追更七项、底部我的/设置均旧有；宽200px、品牌48px、主导航54px、gap5、底部24px总间距、背景/圆角/图标尺寸已逐项核对；未增加导航项。不可见尾项应由独立导航滚动访问，不是删除尾项。 |
| 侧栏仅图标模式 | `app.css:58–65` | 保留104px rail、44px 品牌、36px 导航图标与隐藏文字，保留可访问名称、未读圆点。布局不因焦点扩展。 |
| 侧栏滚动与上下边界 | `app.js:1293–1305,1590–1597` | 旧版仅在越过上下6px边界时最近滚动，首项 Up 回底部 Settings。原生先前直接使用 TV 默认 pivot，将已可见的排行榜向上搬并隐藏推荐。AppSidebar 局部提供官方 `BringIntoViewSpec` 最近边界+6dp；首项 Up 亦恢复为底部设置。追加 Theme 默认规则后，侧栏该局部覆盖仍优先，不失去6dp焦点边距。 |
| 非首页继续观看 | `index.html:72–83`；`app.css:38–54`；`watching-return.js:14–42` | 宽度、封面36x50（矮屏46）、标题/元数据、非首页显示、仅图标版/溢出标题焦点 tooltip、返回播放均保留旧语义与样式。没有新增解释区。继续观看占用高度时导航原本就允许滚动；本轮修正的是无谓 pivot，并非禁用滚动。 |
| Home 视频标题/互动/底部控制 | `app.css:223–228,253–255`、旧 `index.html:541–550` | 实际由 SharedPlayerStage 拥有；主会话另派 player worker 复核。Home 不重复造播放器。保留用户已验的五角星、计数单位自然高度与去已连接，未修改这些实现。 |

## TV 默认滚动证据

从本机实际已锁定依赖 `androidx.compose.foundation:foundation-android:1.10.3` AAR 的 `classes.jar` 使用 JDK `javap -c -p` 核对：`BringIntoViewSpec_androidKt.LocalBringIntoViewSpec$lambda$0` 检查 `PackageManager.hasSystemFeature("android.software.leanback")`，TV 返回 `PivotBringIntoViewSpec`。因此不能把“已可见 item 被移向 pivot”误当旧版最近边界行为。初始仅修侧栏，后经主会话明确授权实施下列共享默认策略；不改共享 focus registry 或各业务列表。

## 文件与接口

- `feature/.../home/HomeScreen.kt`：状态布局、方向路由，新增默认 `showCounter:Boolean=true`；原 `onLogin` 参数暂留以避免越界修改 AppRoot 外部调用，状态区不再新增按钮。
- `app/.../AppSidebar.kt`：局部 nearest-edge spec、首项 Up 回设置。
- `feature/src/androidTest/.../home/HomeChannelFocusTest.kt`：在既有遥控实测场景补 Up 返回侧栏。
- `app/src/androidTest/.../AppSidebarFocusTest.kt`：expanded/icons 各一个实际 Compose 遥控场景：推荐→找剧→排行榜不推动已可见首项；继续 Down 访问追更、Up 返回推荐；推荐 Up 聚焦设置。使用实际 AppSidebar 与 owner-scoped 继续观看 fixture，不模拟滚动模型。

`git diff --check`（仅归属文件）通过。未运行 Gradle/设备，不把新增测试源码描述为通过。

## 主会话待验证

1. 对新增侧栏测试执行 API34 TV instrumentation，并在实际不同 Tab 观察推荐/找剧/排行榜之间移动时侧栏不再突然隐藏首项；向尾端滚动仍可达追更。
2. 复核首页四频道、扩展/图标、带/不带继续观看；1920x1080 与1280x720同有效viewport截图。
3. 实际推荐播放→guest关注，验证旧视频/音频/进度均停止；旧 `loadCatalog:8132–8144` 先释放播放再读取频道。此潜在跨层问题已报告root，不能仅以本轮黑底遮挡视为修复。
4. root 的评论布局协调使用 `showCounter=false` 与右侧让位；player worker 复核共享视频布局，不能据本报告声称全 Tab 像素验收完成。

## 追加：全 Tab 自动聚焦滚动审查与最小调整

### 已确认的差异与边界

旧 `app.js:1417–1450` 的 `goFocus` 先调用 DOM `element.focus()`，没有统一30% pivot。各内容控件又明确调用最近边缘滚动：

| 旧 TV 区域 | 原源锚点与滚动目标 | 当前原生对应点 |
| --- | --- | --- |
| 搜索结果/筛选/建议/历史/热榜猜测 | `6589,6708–6709,6947,7997,8045`；完整可见则不移动；建议额外6px防裁边 | `SearchRoute` 的页面 LazyColumn、建议 LazyColumn、筛选/历史横向 Row；`TvPosterCard`/按钮均经 `tvFocus` |
| 历史、收藏、点赞、追更、新剧 | `4063,7658,7677` 最近边缘 | `LibraryRoute` LazyVerticalGrid、共享 `TvPosterGrid` |
| 排行榜/榜单选项/雷达/新剧日历 | `7109,7477,7495,7621,7766,7856` 最近边缘 | `DiscoveryRoute` 中排名/日历/雷达 LazyColumn、榜单侧选项与日期横条 |
| 评论/回复 | `823,877`，分别针对主评论块与回复最近边缘 | `DiscussionList` 的 LazyColumn、`DiscussionComment`/`DiscussionReply` |
| 选集/同系列/全部演员 | `8511,8383,7256–7257` 最近边缘，演员额外6px防裁边 | `EpisodeGrid`、`SeasonsList`、`AllCastGrid` |
| 追更通知、播完推荐 | `2757–2769` 整行上下4px最近边缘；`5012–5018` 推荐卡左右4px最近边缘 | `NotificationsRoute` LazyColumn、`PlayerPanel.END_RECOMMENDATIONS` LazyRow |

`Focus.kt.tvFocus` 在每次获得焦点时调用 `BringIntoViewRequester.bringIntoView()`。调整前 Theme 无 `LocalBringIntoViewSpec` 覆盖，上述实际可滚容器都会继承 TV pivot；是否肉眼移动取决于当前可滚余量，并非每个控件必然移动。固定区、无滚动余量、已在滚动起止边界的请求可能被 clamp 为0，不能以它们暂时不动推断策略一致。

实际锁定库的 `BringIntoViewSpec_androidKt$PivotBringIntoViewSpec$1.calculateScrollDistance` 没有“完整可见则0”的分支，常规短 item 的目标为 `0.3 * containerSize`。例视口400px、item100px、offset200px，item已完整可见却仍请求向前滚80px；有滚动余量时会发生跳位。巨大 item 跨满视口也不返回0。仅删 `tvFocus` 内的显式请求并不能可靠关闭 Compose 自动焦点搬移，因此未改 `Focus.kt`。

不能把旧行为概括为全局 nearest：

- 设置/我的 `goFocus:1442–1447` 明确对最近 `.settings-card` 调用 `scrollIntoView(false)`，国家选择 `1449–1450` 同样底部对齐。本次统一最近边缘属于用户已允许的 TV 遥控操作优化：完整可见保持稳定，而非声称逐次滚动位置与这两处旧版像素完全一致；仍需设备核对卡片标题、说明与所选动作的可见性。
- `renderCatalog:6544` 曾对横向目录使用 `inline:center`，该函数在旧 app.js 中只有定义没有调用，不能把它误用为实际搜索结果规则；实际搜索结果 `6589` 为 nearest。
- 日历 `7770` 在初次展示且焦点不在日期条时将选中日期居中，属于显式初始定位。当前已有的 `scrollToItem`、分页承接和返回位置恢复均未删除；此次仅替换自动带入视口的默认策略。

### 实施范围与接口

`core/.../designsystem/Theme.kt` 仅新增9行：提供 `private object NearestEdgeBringIntoViewSpec : BringIntoViewSpec`，在 `HongguoTheme` 提供给官方 `LocalBringIntoViewSpec`。直接继承 Foundation 的成熟默认实现，没有复制自定义边缘公式、没有全局猜测边距、没有新增布局组件或业务参数。锁定库 `BringIntoViewSpec$Companion.defaultCalculateScrollDistance` 已核对：完整可见返回0；巨大条目跨满上下边缘返回0；其他情况只选择距离较近的边缘。AppSidebar 显式6dp覆盖继续优先。

没有再修改冻结的 Home/AppSidebar，也没有修改 `Focus.kt`、AppRoot、业务分页或 Gradle。

### 新增验证与待办

`feature/src/androidTest/.../designsystem/ThemeFocusScrollTest.kt` 复用 feature 既有 Compose UI 测试依赖，运行实际 `HongguoTheme` + `tvFocus` + Foundation LazyColumn/LazyVerticalGrid，而非镜像算法：

1. LazyColumn 前四个完整可见条目之间 D-pad 下移，首项位置保持不变；跨底部进入下一项时确实滚动且仅到可见边缘。
2. 三列 LazyVerticalGrid 首行左右、四个可见行向下移动不跳；越界到下一行时滚动并完整显示焦点项。
3. 400dp巨大条目已在80px滚动位置跨满240dp视口，获得焦点后不跳回顶部或pivot。

本代理仅执行归属文件 `git diff --check`，没有执行 Gradle、Android tests、ADB 或 MCP。上述三项是新增测试源码，**未宣称通过**；须主会话在 Android 14+ leanback TV 统一运行。设备额外核对搜索/历史/收藏/排行/新剧/评论/选集的边缘焦点轮廓、同一行多动作切换、长评论与分页衔接，并检查设置/我的的说明和恢复动作仍可见。
