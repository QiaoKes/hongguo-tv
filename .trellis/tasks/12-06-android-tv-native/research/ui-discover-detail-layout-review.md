# Research: Discover / detail 各 Tab 布局复核

- Query: 对照原 Android TV UI 审阅找剧、分类、红果榜、雷达、新剧、上新日历、详情、季、选集、评价、关联、演员及作品，找出新增控件、内容层级、版式及滚动区域差异；补核 AppRoot overlay 几何。
- Scope: internal；只读产品代码，仅写本研究文件。未运行 Gradle、ADB、MCP 或 Git。
- Date: 2026-12-07

## Baseline and evidence

- 唯一权威旧 UI 基线为 `dbe3517887cb53556340bcdb549e4fda80b18e8f`。主会话用 `git archive` 导出到仓库外 `/Users/saki/Downloads/hongguo-tv-reference/ui-review-baseline-dbe3517/core/cmd/hongguotv/ui/`，导出根目录 `SOURCE_REVISION.txt` 记录完整提交。本研究读取该导出，不依赖已删除旧源或其他 oracle 副本。
- 下文旧源码均相对于上述 `ui/`：`index.html` 为 DOM 次序，`app.css` 为几何与视觉，`app.js` 为运行时显隐及内容拼装。原 `v2` UI 是参照，不采用官方手机 App UI。
- 本机旧版截图 `/Users/saki/Downloads/hongguo-tv-reference/baseline-search-37-api34.png` 已只读查看。1920×1080、density 320 对应 960×540 CSS/dp 视口；CSS px 到本任务 dp 的 1:1 映射依据见现行 `core/.../designsystem/Theme.kt:44` 附近注释。不能把 1920 物理像素当 1920dp 决定列数。
- 现行代码审阅期间 `discover_detail` 实施代理和主会话持续修改。因此本文记录“审阅时发现 / 已静态看到修正 / 仍待复核”，不是变更后最终验收结果。行号对应 2026-12-07 本轮读取，实施后可用符号名定位。
- 用户 2026-12-07 新要求优先于字面还原：收藏心形改五角星；去掉连接状态、技术说明和多余解释；移除旧版没有的“加载更多”等入口。不得为还原旧 DOM 而恢复无用说明、硬塞冗余操作。

## Findings

### 1. 覆盖清单及已确认的等价基础

| 页面 / Tab | 源码比较范围 | 静态结果 |
| --- | --- | --- |
| 找剧未搜索 | 标题、输入、扫码、历史、猜你想搜、热搜、分类筛选、结果标题 | 存在输入宽度 / 联想浮层 / 历史与猜词 / 筛选摘要差异，见 2 |
| 搜索结果 | Android 提交入口、结果标题、卡片、列数、分页 | Android 额外“搜索”按钮已在本轮静态看到删除；结果层级仍需复核；分页由实施代理处理 |
| 分类筛选 | 行布局、选中样式、默认 / 当前条件、独立滚动 | 原是整页的一部分；现有独立 240dp 滚动区和通用 chip 不等价，见 2 |
| 红果榜 / 类型 / 子榜 | 顶行排列、二级导航、主榜行、计数、操作 | 本轮已静态看到恢复单行标题 / view switch / 类型；剩余对齐和滚动问题见 3 |
| 排行榜筛选弹窗 | 标题、三列选项、分组、背景 / 面板、取消 / 应用 | 当前仍是横 chip + 独立 FilterRows，见 3 |
| 雷达官方榜 | 本页标题 / 刷新、切换、类别、表头、指标、变化 | 表格列宽和列次序基本相符；局部标题 / 刷新与筛选样式有差异，见 4 |
| 雷达飙升榜 | 指标、类别、表头、表格、空 / 错状态 | 指标及类型存在；generic chip 与独立固定滚动结构不等价，见 4 |
| 新剧推荐 | 页标题、推荐 / 日历 Tab、性别、海报 | 本轮已静态看到“新剧”及单行 header 恢复；5 / 7 列及 2:3 封面正确，见 5 |
| 上新日历 | 日期条、出版行、播放 / 预约、状态 | 日期 88×70 基本等价；额外详情入口及内容顺序 / 样式需修，见 5 |
| 详情 / 选集 | 普通弹层 / 播放抽屉、header、cast、tabs、进度、单元 | 主体尺寸接近；cast 数量 / 条件、季计数、单元固定宽等差异，见 6 |
| 详情 / 季 | 行高、封面、文字、状态、内边距 | 主尺寸接近；状态 pill / 当前项边框和计数存在差异，见 6 |
| 详情 / 评价 | 面板内边距、卡片、作者 / 正文 / meta | 可证的字号、颜色、边距差异，见 6 |
| 详情 / 关联 | 4 / 5 列、175 封面、面板 inset | 列数 / 封面正确；调用缺 24dp 横向面板 inset，见 6 |
| 全部演员 | 4 列、头像、标题、关闭、最大高度 | 主体 4 列及 32 头像接近；需看实际焦点裁切，不以测试存在算 UI 通过 |
| 演员作品 | dialog、头像、简介、关闭、作品数量、网格 | 4 / 6 列及 2:3 封面正确；关闭与简介 / 数量层级及自然高有差异，见 7 |

共同已成立的静态基础：

- `core/.../designsystem/Theme.kt:33–40` 以完整视口分断点：catalog >1400 为 7 列，否则 5；actor >1080 为 6，否则 4；related >1080 为 5，否则 4。与旧 CSS `app.css:856–875`、`854`、关联断点规则一致。
- `core/.../designsystem/Posters.kt:110–119,165–183,238–288` 提供各卡片独立 style；SEARCH / NEW / ACTOR 保留 2:3，RELATED 保留高 175，actor gap18、related gap14，不能因通用组件存在便认定这些卡片全错。
- `AppRoot.kt:242` 的非 Home / 非 Player `padding(top=72dp)` 对应旧 `app.css:500` search 和 `642` page-workspace `top:72px`。账户 / 设置也使用 page-workspace（旧 `index.html:319,357`）。该 72dp 不是无根据空白，应保留并通过同密度截图验收。
- 现行 `DetailRoute` 保留普通弹层四 Tab；播放 drawer 仅集 / 季，符合旧 `app.css:776` 显隐及 `.trellis/spec/android/navigation-and-focus.md:27`，无需把评价 / 关联硬加进 drawer。

### 2. 找剧 / 搜索 / 分类

**S1：输入布局和样式仍不等价。**

- 旧 `index.html:105–118`，`app.css:501–510,873–876`：>1080 时标题与编辑区同一行，<=1080 才 block + 输入区 margin-top16；输入宽 260、min160，48 高，左右16，背景 `#191a21`、边框 `#464754`、圆角10、focus粉边与 glow；扫码含22px图标。
- 审阅时 `SearchRoute.kt:71–96` 始终标题单独一项、编辑单独一行，输入 `weight(1f)` 占剩余整行；20sp、pad12、圆角12、白 focus。扫码是 generic `TvButton` 文字。960dp 原截图已能看到输入不应横向填满；宽屏标题并排还需额外视口核对。
- 旧 Android 明确隐藏网页提交按钮：`app.js:326` 根据 androidShell 切换 `.search-submit.is-hidden`。实施代理本轮已从 `SearchRoute` 删除额外“搜索”按钮，不能再将该按钮列为未修项。

**S2：联想从输入框下的浮层变为页面内容，层级和几何均改变。**

- 旧 `app.css:511–522`：绝对定位到输入框下 `top:calc(100% + 8px)`，宽410 / max78vw，maxheight390（后写60vh生效），滚动、边框、阴影。不会把下方卡片挤下去。
- 旧 `app.js:6692–6723`：最多10条；有 `item.drama.cover` 就30×40封面，否则按原 kind 画人物 / 角色 / 专辑 / 标题 / 搜索图标。左图、name15 + meta12 两层、右 kind11；实际 meta 优先使用 `item.meta`。
- 审阅时 `SearchRoute.kt:98–106` 是整页 LazyColumn 中独立全宽 item，内嵌 max230dp LazyColumn，内容只是 `TvButton("类型 · 名称")`，缺缩略图及实际 description，且会推动整个布局。
- 契约边界：`core/model/Catalog.kt:124–132` 仅 `SuggestionKind.KEYWORD/ACTOR/DRAMA`，但有 `description` 和 `drama.cover`；可不改共享契约先恢复这些现有内容。旧 role/title 的细分 kind 已被压平，不能由 UI 凭空推断；album 可依据 `drama.contentType == "1003"`。需要恢复细分时由 root 协调 model / mapper。
- 用户已要求删解释文字；旧 meta fallback“按此关键词搜索”不是必须恢复。实际剧集 / 演员 description 则是内容，可保留层级。

**S3：历史和猜词的滚动 / 排列改变。**

- 旧 `index.html:121–129`、`app.css:547–572`：历史 label 与清除固定，中间 items 横向滚动；历史14字、min38、pill19。猜你想搜为 label + 可换行 items（`flex-wrap`），词条14、min34、圆角8。
- 审阅时 `SearchRoute.kt:108–127`：整个历史 row（含 label、清除）一起横滚；猜你想搜也变成单条横滚；两者复用18sp / min44 的 TvButton，导致可见项数、换行和视觉明显不同。
- 热搜项 `SearchHotItems` 保留常规两列、<=600一列、min42、名次16、名称15、score12，基本符合旧 `app.css:557` 等；但热搜 Tab 仍 generic TvChip17，旧独立 button14 / min34，需连同选中样式核对。

**S4：筛选和结果标题被合并 / 丢失。**

- 旧 `index.html:132–139`：分割线包裹 filter panel，summary 在左、展开在右；然后单独 result head（“全部短剧 / 当前筛选摘要 / 搜索关键词”的结果标题 + 已加载数）。`app.css:525–540,629–631` 分别指定 summary14、toggle14/min36、结果title20/count13、上22下14。
- 旧 `app.js:6845–6852` `filterSummary()` 按 `filterRows` 顺序找 `searchFilters[row.type]` 对应 option，`labels.join(" · ")`，空回“全部短剧”。这是当前条件内容，不是技术说明。
- 审阅时 `SearchRoute.kt:139–145` 只有左“展开筛选”加紧邻已加载16，无左 summary、无独立 result head；搜索态浏览区被隐藏后，结果标题亦缺失。
- 旧 FilterRows 是整个 Search 滚动页组成部分；`app.css:534–540,623–626` 为43min行、54label14、options各自横向滚动 / gap14，active粉色。新 `FilterRows` (`SearchRoute.kt:232–240`) 整组 max240 独立纵滚，整个 row（包含label）横滚、label70/16、generic chip17 / 透明或白选中，改变布局及选中提示。
- 旧 filter row 操作说明 `左右选择，上下切换…` 属于用户要求去除的冗余说明，不能为了字面还原加回。

### 3. 红果榜 / 类型 / 子榜 / 筛选

- 旧 `index.html:142–160`、`app.css:644–658`：h1、带外框的红果榜 / 雷达切换、筛选按钮和类型 Tab 在同一 heading row。subnav 160（<=1400为140），主栏间距32（compact18）。main heading title22 / 已加载13，后接榜单。
- 最初审阅候选拆成 header + view chips + 类型3行且添加全局刷新；实施代理已在 `DiscoveryRoute.kt:53–85` 改为同一行，移除无基线的全局刷新并补局部按钮样式。此项仅“静态看到改动”，没有本代理设备验收。
- 还需核对对齐：旧 `.rank-view-switch {margin-left:auto}` 与 `.new-filters {margin-left:auto}` 把对应组推向右侧；当前 header Row 内普通 `weight(1f)` 内容 start 排布，不自动等价于 margin-left:auto。视口变宽时位置差最明显。
- `RankedList` (`DiscoveryRoute.kt:191–225`) 保留 compact34编号 / 98×132封面 / 82actions 与 wide42 / 116×150 / 94；标题19、meta13、简介13、heat15、间距18/12 对应 `app.css:663–680,868–870`。差异：旧文案 Column gap7、row细底分割线 / 圆角10封面；当前 copy Column无间距、封面无clip、row缺底线，尚需补视觉细节。
- 已加载计数是基线真实内容：`app.js:7562–7568` 原本就是“已加载 N部 / N位”，不能误当新增说明而一刀删。
- 排行榜筛选：旧 `index.html:208`、`app.css:1155–1166` 是760/max94vw/max88vh、整体纵滚、pad22、圆角15，标题+关闭，3列grid/gap9，各group标题通栏，底部取消 / 应用筛选。旧 `app.js:7152–7178` 将子榜及background/panel展平为三列选项。审阅时新 `DiscoveryRoute.kt:119–140` 为默认平台 Dialog +width760，group横向chips、280高独立纵滚、再串两个FilterRows，缺右上关闭，footer是取消/确认。需要恢复可见结构，不能在修布局时擅改已验证筛选逻辑；旧background和panel点击清另一项的行为应保持。

### 4. 雷达官方 / 飙升

- 旧 `index.html:163–205` 顺序：雷达heading（title23、数据状态、该页刷新）、官方/飙升带外框切换、当前section标题及类别 / 指标 / 类型、数据表。
- `app.css:1168–1185` 规定内部切换40高/15字/圆角7/粉选中/外框；类型 / 指标36高/14字/圆角18/粉色选中。新 `RadarContent` (`DiscoveryRoute.kt:290–315`) 使用通用chip17、白透明选中，与原配色 / 密度不同；缺雷达标题、section标题、原本本地刷新。移除全局新增刷新时必须保留旧有雷达刷新入口。
- 旧 `app.js:7498–7523` 数据状态包括官方/增长数据日期、当前类型指标、stale及条数。此处保留用户有意义的数据日期 / 失效状态；“按指标查看日增趋势”“打开后读取…”等解释可按用户要求删除。
- 表格并没有封面列：旧官方第2列76是“变化”，不是图像。`app.css:1189–1190` 的列宽顺序已在新 `RadarCells` (`DiscoveryRoute.kt:377–384`) 基本对应；不能误补封面。
- 官方最小表宽1002 / growth931 与旧最小轨道总和、gap13、padding28相合；新按左右键水平滚动是 TV 操作优化，需设备验证末列可达、左回页面焦点，不以静态轨道正确就当可用。
- 旧表头42 / row58 /头13 / row15 / title粗、分割线 / 暖色heat，新基本对应；新rank数字16而旧15附近，属于次级视觉误差。

### 5. 新剧 / 上新日历

- 旧 `index.html:210–227`、`app.css:683–697`：h1“新剧”，同一行推荐/上新日历Tab，推荐态性别筛选右对齐；日历态隐藏性别（`app.js:7863–7869`）。新已静态看到 title及Tab同一行、日历性别隐藏；宽屏gender右对齐仍需核对。
- 新剧海报5/7列、2:3、gap28/20、title15/meta12、金色score14已由 `TvPosterStyle.NEW` 保留；实际封面文案需截图验收。
- `CalendarDay` (`DiscoveryRoute.kt:238–252`) 的88宽/min70、pad8/6、weekday13、date16，与旧 `app.css:748–754` 接近。
- 日历 publication：旧 `app.js:7837–7858` 整行是焦点 / 点击播放目标；唯一侧按钮是播放或预约 / 取消预约（待上新但无reservation_id时不显示预约按钮）。原来没有独立“详情”。新 `PublicationList` 审阅时 `DiscoveryRoute.kt:275` 给每行再加详情，属于用户明确反对的新增入口。
- 旧 publication 顺序为 title → `dramaMeta` → 两行intro → 绿色schedule，见 `app.js:7841–7848`；`app.css:614–621` 背景#1b1c24/border/radius13、min160/pad16/gap20，86×120封面，title21bold、meta15、intro15/line1.5、schedule15绿色，side110min48粉按钮。新行pad12/gap18/radius10，无metadata，title24，publishText粉18放intro前，intro16，缺原row目标，仅按钮可聚焦。需整体恢复基线密度与顺序。

### 6. 详情 / 集 / 季 / 评价 / 关联 / 演员

- 旧 `index.html:631–650`、`app.css:796–832,972–987,1134–1147`；现 `DetailRoute.kt:54–289`。
- Header 76×106封面、min138、24横/16纵、24 title、14 meta、14三行intro、普通action82×40 /drawer76×36 基本有对应。旧header `align-items:center` 且底边细线；新Header对齐Top、缺细线需看实际。
- **Cast明确差异**：旧 `app.js:7272–7286` 先滤无name，取5位，只有 `length>5` 才显示“全部 N 位”。审阅时 `DetailRoute.kt:127–135` take4且任何非空演员都给全部演员按钮。旧label固定、strip只裁切、more固定；当前整个row横滚，label和more也滚。应优先修避免新增无用按钮 / 减少可见演员。
- 普通 / drawer tabs上8、横24/16、gap16、46高、19字接近。旧季Tab有15sp数量badge (`app.css:976`, `app.js:8387`)，新统一 `DetailTabButton(text)` 没数量badge。计数是内容，不属于连接说明。
- **选集几何澄清**：旧 `.detail-episodes` `app.css:831` 明确 `height:58vh;max-height:550px`，并非纯内容自然高；旧季panel `app.css:978` 同样。因此不能因为外dialog只有max88vh就认定“少集数必然自然短”。960×540的常见frame通常仍逼近88vh上限。
- 旧选集button固定58×38、gap8；新 `GridCells.Adaptive(58dp)` 会把列余数摊开、宽度可能大于58，而旧flex-basis固定58留尾空白。必要时在依赖现有API范围内使用固定cell策略；先设备看，不必新造布局系统。
- Progress旧 `app.js:8519–8524` 总数优先 `currentDetail.episode_count`，后备loadedepisodes.length；新 `detail.episodes.size`，有部分集数场景会漏业务总数。这是内容等价点，不应从UI另造新total模型，应使用已有drama.episodeCount语义。
- 季：新header /封面58×82或40×56、row108或76、panel横24/14与top18/12等主要尺寸接近。旧 `series-status` outline pill radius24、min104、pad8/14，当前rect填色label；旧current边2、新边1，oldrowradius12新10，copy水平18新16；这些不是新业务，恢复样式即可。
- **评价**：旧panel top14/h24/bottom22，cards gap10/pad15×17、作者粉#f58ca2/16、正文17/line1.5。新 `Reviews` (`DetailRoute.kt:243–252`) panelpad6 /cardpad16 /gap12、作者白19bold/正文18，影响同屏密度并偏离风格。
- **关联**：`DetailRoute.kt:92` 直接调用RELATED网格，无panel inset；`Posters.kt:265–269` RELATED defaultPadding=0。旧有top14/h24/bottom22；封面175、列4/5、gap14已对，不应因此改掉卡片。
- 全部演员：新 `AllCastGrid` 四列、gap8、pad8×5、32头像/min54，大体对应旧 `app.css:820–825`。旧cast模态遮罩是detail面板内绝对定位，新使用独立全屏Dialog，坐标系 /背景调暗范围存在差异，需截图而不能静态认已一致。

### 7. 演员作品及 AppRoot 几何（主会话拥有）

- 旧 `app.css:837–854` actor overlay居中32padding，宽92vw/max1000（Detail则max1080），maxheight88vh，header18×24、avatar52/name24、description14/单行/ellipsis、关闭文字“关闭”70min×44，progress“共 N 部作品”，作品4/6列、2:3、gap18/h24/top10/bottom24。
- 新 `ActorRoute` (`DetailRoute.kt:292–317`) 4/6列、头像52、name24、卡片style ACTOR正确；description变max2行、关闭44方×、缺作品数progress，header下边线也缺。
- 旧 `app.js:7314–7330` 若没有avatar就hide，不是必须给空字母圆；作品为空显示必要空状态于progress。用户要求删除冗余解释不意味着删除作品数量或空结果。
- 本轮root已在 `AppRoot.kt:269–273` 静态修复：Actor宽上限1000，<=800dp drawer全宽。旧依据 `app.css:790–794,838`。但共享stage `padding(end=320)` (`AppRoot.kt:220`) 要一起跟随fullwidth drawer，旧<=800时hero.width0；避免dialog全宽但底层保留不一致viewport。
- 现普通overlay `fillMaxHeight(.88f)` + Route `fillMaxSize` 为固定88vh。旧Actorworklist / reviews /related无固定height，空 /少内容可能较矮；这是可证约束不同，但**实际差异仍待截图**。选集和季有明确58vh，不要混为同一问题。建议仅在root / Route协作后用max约束与`weight(fill=false)`处理自然内容；Lazy网格本身仍可能吞最大高度，不要凭改一个heightIn就声明完成，也不建议为此引入复杂测量架构。

### 8. 固定区与滚动区：跨多个 Tab 的结构变化

- 旧 `app.css:642` `.page-workspace {position:absolute;top:72px;...;overflow-y:auto;...}`，rank/new/calendar内容在正常文档流。heading、日期条、rank子栏、结果一起随workspace滚动。详情则明确header/tabs固定，panel内滚动；两者不能混用一个通用“全页固定header”模板。
- 新 `DiscoveryRoute.kt:52,87–115` 外Column固定heading，body `weight(1f)` + `RankedList` / `PublicationList` / `CatalogResults` 内Lazy；rank子栏还自己fillMaxHeight.verticalScroll。这是能从源码证明的行为变化。允许按TV习惯改善焦点和滚动，但用户要求UI布局一致，本次应由root明确审查其可见结果，不能默认所有固定header都是无害等价。
- SearchRoute自身用全页LazyColumn较符合旧workspace滚动，但联想项混入流以及FilterRows内置独立240高滚动又改变局部行为。

### 9. 空态 / 错误 / 分页与附加文案

- 旧找剧空结果为min170浅背景虚线框（`app.css:638`），rank/calendar为min190虚线框（`681`），actor空态在progress；新通用 `TvEmpty` (`Components.kt:119–143`) 24粗标题、32pad、居中fillMaxSize，视觉及占高不同。必要错误、重试应保留；具体文案 /边界需场景截图。
- 正常加载更多旧版是触底 /边界驱动，`.list-status` 仅loading /error /retry状态，不是常驻“加载更多”按钮，相关证据另见同任务 `pagination-ui-parity-review.md`。实施代理本轮已删除可见more入口、补本地边界处理；本研究不重复改代码或把已删除按钮当未修。
- 当前本地正在补pagination仪器用例；测试存在或通过只说明状态 /按键行为，不证明像素、标题顺序和overlay几何一致。
- 手机扫码弹窗在现行 `SearchRoute.kt:180–190` 有始终显示reconnect、URL和关闭；旧同样具有手机辅助输入必要链接与恢复动作。应依据真实过期 /断连状态与原可达性审阅，不因“都是说明文字”删掉完成操作必需的内容。QR大小260接近旧240加白边的总量，中心对齐 /默认Dialog平台宽限制尚需截图。

## Files found

| Path | Responsibility |
| --- | --- |
| 外部权威导出 `ui/index.html` | 各页面、Tab、modal结构与顺序 |
| 外部权威导出 `ui/app.css` | 基线尺寸、断点、颜色、固定 /滚动区 |
| 外部权威导出 `ui/app.js` | Android显隐、cast条件、suggestions、summary、rank和calendar实际内容 |
| `app/src/main/kotlin/rocks/aston/hongguotv/AppRoot.kt` | overlay、drawer、页面top72及sharedstage几何；root独占 |
| `feature/src/main/kotlin/rocks/aston/hongguotv/feature/discover/SearchRoute.kt` | 找剧、结果、分类、联想、手机输入 |
| `feature/src/main/kotlin/rocks/aston/hongguotv/feature/discover/DiscoveryRoute.kt` | 排行榜、雷达、新剧、日历 |
| `feature/src/main/kotlin/rocks/aston/hongguotv/feature/detail/DetailRoute.kt` | 详情、集 /季 /评价 /关联、演员与作品 |
| `core/src/main/kotlin/rocks/aston/hongguotv/core/designsystem/Theme.kt` | CSS/dp基准及响应式列数 |
| `core/src/main/kotlin/rocks/aston/hongguotv/core/designsystem/Posters.kt` | 不同海报style和grid默认padding |
| `core/src/main/kotlin/rocks/aston/hongguotv/core/designsystem/Components.kt` | 通用按钮、chip、header、空错状态；不能覆盖所有基线专属视觉 |
| `core/src/main/kotlin/rocks/aston/hongguotv/core/model/Catalog.kt` | suggestions字段与kind契约边界 |

## Related specs and implementation boundaries

- `.trellis/workflow.md`：先研究、将结论持久化；本代理遵守research-only，不加载 implement/check jsonl，不碰产品代码。
- `.trellis/tasks/12-06-android-tv-native/prd.md:20–23,32,36–42`：可达TV场景等量迁移、用户新icon/文案要求、两个分辨率 + D-pad验证；不能以占位或测试存在替代视觉验收。
- `.trellis/tasks/12-06-android-tv-native/design.md:109–115`：暗色TV布局、CSS/dp依据、五/七列、普通dialog与drawer、stableFocus及返回路径。
- `.trellis/tasks/12-06-android-tv-native/implement.md:15–20,61,70–75`：discover/detail归属、root集成 /验收职责、全场景视觉仍有待办。
- `.trellis/spec/android/index.md:26–30`：完整变更范围、同视口密度UI对照、焦点 /返回 /长按 /文字单位。
- `.trellis/spec/android/navigation-and-focus.md:24–32,60–61`：overlay身份、Home full dialog与Player drawer、焦点恢复、visiblecopy边界、设备证据。
- 本研究已及时将feature布局差异发给 `/root/discover_detail`，AppRoot几何发给 `/root`。未修改其拥有文件，未反复验同一分页实现。

## External references

未做网络研究：本题是项目内既有TV版与当前源码的精确等价比较，权威一手资料为指定提交的外部只读导出及已有基线截图。未以当前网页 /手机App的UI取代基线。

## Caveats / Not Found

- 只读静态审阅不等于UI验收。没有本代理截图新包、设备按键、运行后焦点或真机通过声明。
- 静态发现已发实施者，仍需实施者 /root逐项核销，并记录实际新包commit和场景截图。本文不是动态同步的最终passed列表。
- 只有search旧截图在本代理范围实际查看；其他页面根据DOM/CSS/JS复核。复杂字体行高、Compose Material默认最小尺寸 /padding、平台Dialog宽度与焦点ring仍需同视口图像和实际D-pad验证。
- 需要至少验证：找剧未搜索 /有建议 /搜索结果 /展开筛选；rank不同类型与filter；Radar官方与growth指标、表格最右列；new不同gender；calendar今日 /未来、预约不可用；detail集 /季 /评价 /关联、<=5与>5 cast；Actor空 /少 /多作品；全屏drawer在<=800和>800dp。空错与长标题也不能遗漏。
- 需要明确区分640dp（1280物理px、density320）、960dp（1920物理px、density320）和宽视口：Actor1000上限只有宽视口才显现，普通960dp截图看不出该修复。
- 用户“去掉解释性文字”允许删指引和技术说明，但计数、当前筛选条件、必要失效状态和可恢复错误是内容 /操作结果，不能机械全部清空。
