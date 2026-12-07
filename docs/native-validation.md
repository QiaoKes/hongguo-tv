# 原生 Android TV 验收记录

更新：2026-12-07。源码迁移基线为 `v2@dbe3517`；生产升级基线为签名版本 `0.2.204 / 154`，实际运行时版本串为 `0.2.204-4838f86a358f9c75002a6003d229b14f8c28d8a7`。下列结果区分源码检查、可控测试与真实设备/接口证据；未验证项不视为通过。

## 自动化结果

| 范围 | 已执行结果 | 限定 |
| --- | --- | --- |
| 核心 JVM | UI build13：284项，0失败/错误/跳过 | 媒体字节/Range/CENC、签名、存储、规则、生命周期、历史删除、发现缓存及类型化诊断；新增4项数字日期、Locale与时区边界 |
| 功能层 JVM | UI build13：146项，0失败/错误/跳过 | 分页边界、EOF/预约/追更/相关推荐、提示仅用缓存、预取让出、诊断及弹幕门槛；游客通知不请求且保留焦点/滚动 |
| 应用层 JVM | UI build13：27项，0失败/错误/跳过 | 播放请求消费、导航来源与迁移呈现；五种启动页一次初焦及真实start→play顺序不残留侧栏请求 |
| core Android | UI build12：API34 TV，8/8通过 | Chromium单来源1、字符串2、EGL1、旧规则签名2、旧搜索偏好2 |
| feature Android | UI build12：API34 TV，73/73通过 | 包含真实统计入口返回、通知播放卸载后精确回焦；其余覆盖首页、播放器、升级导出、长按、键盘、嵌套详情/演员返回、弹幕像素裁剪和整页热搜滚动 |
| TV启动协议与侧栏 | UI build13定向侧栏6/6通过；未变TV启动协议2项沿用build12通过 | 两种rail滚动、延后startup2项及Activity真实prestart2项；首Right进入内容、重复start不抢焦均断言 |
| 末轮受影响页面 | UI build13定向feature10/10通过 | LibraryReturnFocus3项与DiscoveryModeFocus7项，覆盖数字日期selector及雷达合法ISO夹具；不重复全量73项 |
| 真实读取 | 第33轮显式开启，15次领域读取，整体测试通过 | 见下文，不包含真实账号写入 |
| Android lint | UI build13：app/feature/core release lint，0 fatal/error | 无lint baseline；最终干净检出只构建release与校验产物，不重复该轮测试 |
| 原生补丁 | 裁剪后两项实际C/C++测试通过 | 不替代C3实机、MEMC及解码器复用测量 |
| 构建工具 | 裁剪后Python交付19、MPV源码8、模拟器启动8项通过 | 包含显式SDK传至Linux builder的回归；不等于Linux全量编译通过 |
| 动态规则 | Node8项通过；第16–18轮JS/JSON/禁用三种候选独立Kotlin验收通过 | 每次强制重跑并产生回执，未公开发布 |
| 中文内容 | 裁剪后字典一致性通过 | 不替代三语言全页面视觉验收 |
| 许可证 | release92/debug98实际依赖、111索引项、26文本路径校验通过 | 继承53张表情图片权利未独立核验，已记录 |

当前457项JVM与三模块release lint来自仓库外 `ui-review-integration-20261207/frozen-build13.log`、`jvm-counts-build13.json`，86.4秒。完整Android feature73/core8保留build12通过结果；末轮只执行受影响的app侧栏6项（11.3秒）和feature库返回/发现模式10项（23.9秒），全部通过，日志 `android-{app,feature}-build13.log`。build12两个延后启动首帧不可见失败已被这次保留原断言并新增真实prestart顺序的用例核销；侧栏在视口变化后等布局帧揭示仍持焦点的项，不重新请求焦点。历史中间失败均保留，包括build6测试选择/窗口等待、build7漏import、build11游客通知测试夹具未登录；build11失败后误复制的旧APK及中断测试已明确INVALID，未计为新代码证据。结果来自JUnit XML及手动instrumentation日志。依用户“快速验证、不要反复测试”，不再扩展或重复全量测试。轮次仅为集成标记。仓库外证据根目录：`/Users/saki/Downloads/hongguo-tv-reference/`。原始APK、账号快照、原始响应和临时诊断不进入仓库。

## 设备、播放和UI

- 硬件加速Android14 TV ARM64模拟器 `Hongguo_TV_API34`：1920×1080、density320、有效960×540dp，HVF CPU与Apple M5 GPU。独立Emulator37.3.10 + KosmicKrisp同时通过原固定MPV EGL探针、Compose文字和真实视频正向进度，见[图形环境](android-tv-emulator-graphics.md)。旧36.5、MoltenVK丢字和GLES2/Skia崩溃均记录为失败，没有改变生产C3/硬解策略迁就模拟器。
- 真正安装的原生Compose应用读取推荐、详情、互动和弹幕，执行媒体解密/下载/播放，按真实进度更新历史与统计。实际选择1.25x，保留单一播放器与Surface宿主。
- 计数按三项格式化文本最大实测宽度排版，单位与小数保持同一行。`native-20-star-counts.png` 实际显示「7.0万」「231.0万」，后续release页面显示「42.3万」「231.5万」。收藏已换五角星，首页「已连接」等冗余说明已删除。此前截图仅核对单位存在，没有识别字形底部仍被裁切，不能作为完整字形通过证据。后续用户复报后新增真实段落/像素负对照：旧按钮2/2失败，文字实际55/61px被限制44px；改为最小69dp、自然内容高度与horizontal8/vertical6内边距后，默认及1.2倍字号2/2通过。签名release已覆盖安装，实际同剧第7集显示「2.4万」「240.6万」，Text节点高55px、完整字形可见；证据 `count-unit-device-fixed-same-series.png`。feature lint亦通过。
- 弹幕仅当前页面呈现并在视频内容区裁剪；实际Search页不再出现后台弹幕，播放器文本未越过x=400边界，另有Android像素测试。
- 外部播放Intent进入后切到第7集、暂停于27,200ms；改变font_scale触发manifest未接管的配置重建并恢复原设置，第7集、27,200ms与暂停态保持，未重放初始第1集。证据为 `native-recreation-before.png`、`native-recreation-after.png` 和配置日志。此项不等于进程死亡恢复。
- 全 tab 源码对照与共享/局部控件居中复核已完成：按钮、筛选、日期、选集、数字键盘、图标加文字及徽标按整体居中；标题、列表和元数据保留原左对齐。默认与1.2倍字体的真实段落、自然尺寸、换行及旧布局负对照均通过Android测试。搜索输入在系统IME关闭后 Down 至扫码、Up 至当前侧栏；榜单/日历模式切换后标题接焦一次，延迟加载不回侧栏；实际 Back 分别回排行榜/新剧，统计一次Back回历史统计入口。证据见仓库外 `ui-review-integration-20261207/` 与任务 `research/ui-tab-acceptance-matrix.md`。完整页面/语言/账号同数据组合未全量执行。
- build12真实游客更新提醒仅呈现居中的登录空态与禁用的全部已读，已移除此前额外错误/重试；进入时更新tab聚焦，Back回追更侧栏。两个封面为空的升级验收样本本就没有图片地址，已通过原生管理→移除，仅删除其游客历史/收藏；真实4条历史保留，外部升级迁移快照保持。证据分别为 `manual-public-ui-build12.json`、`fixture-cleanup-build12.json`。
- 日期统一`yyyy/M/d`，月日不补零，完整日期时间保留本地/显式北京时间及原有时分秒精度；图表和日历紧凑格保留`M/d`。build13签名release覆盖安装后，历史4条均显示`2026/12/7`、真实封面正常、历史侧栏启动焦点可见；见`manual-public-ui-build13.json`、`history-date-and-covers-build13.png`。没有将示例日期写死，查询/存储日期格式未改。

## 真实只读接口

第33轮 `native-live-final-thirty-third.json`：15次领域读取通过，覆盖推荐/分类/搜索/建议/热搜、榜单/雷达、新剧/日历、三类续页、两个详情及演员作品。两个详情有1000/655集且分集播放ID为数字字符串；显式演员候选返回身份匹配的83部作品，249个不透明媒体提示保留为元数据，不冒充分集播放ID。

当前默认榜单没有演员selector，记录为 `NOT_APPLICABLE / NO_SELECTOR_EXPLICIT_CANDIDATE`；真实候选返回不证明默认动态演员发现已取样。测试默认跳过，仅 `liveReads=true` 才调用网络，跳过不算真实证据。第22轮报告路径错误等中间失败日志均保留。实际热搜两项与旧解析规则相符；未保存原响应，不能推断其余项为何被过滤。

## 生产同签覆盖升级

未root的TV镜像通过仓库外、同证书标准instrumentation完成旧包备份、离线fixture和覆盖安装，未卸载/清空目标包：

1. 旧154游客HTTP oracle及重启验证各10项断言通过，覆盖1.001秒进度、已完成、收藏、搜索与统计。另有两个未激活合成账号、精确uint64序号 `18446744073709550000`、待同步/删除/通知记录；合成账号不等于真实登录。
2. 安装原生155后UID10122及firstInstallTime `1796571478251` 保持。首轮发现合法旧profile因平台JCA缺算法拒绝，如实保留incomplete。改用既有BC轻量Ed25519后，原签名文件不变并通过。
3. Android ICU不支持JVM的 `(?U)` 导致旧搜索历史不显示，现使用可移植Unicode空白归一化，两个旧查询实际显示。正常原生播放持久化偏好后自动重试解决多来源标量歧义，没有技术性「选择来源」页面。
4. 最终 `upgrade-probe/native-fixed-migration.zip` 和 `fixed-snapshot-comparison/safe-summary.json` 证明 `complete=true`、`pending=[]`、16项清单完整。未激活账号6文件、profile2文件原字节保留；旧凭据/搜索/手机书签/设置/解码偏好保留。游客历史成员、精确进度、完成态及原统计batch保留，真实播放导致的进度与统计增长单独接受。
5. 五个Chromium来源候选归档保持；修复轮归档文件原字节不变。底层Chromium启动改变了部分数据库文件，不能声称整个app_webview目录原字节不变。实样没有popup-seen namespace、repair持久文件或custom-device文件，不扩大这些覆盖。

最终安全摘要SHA256：`25f4eb6db5103a50d918a289a24425d3addd53b14f943039c51e406a7fbaba7e`。完整方法、首轮失败与修复复验见任务研究 `research/upgrade-probe.md`；私密快照只在仓库外。

## 裁剪与交付门槛

提取Android共享能力、补丁、来源/许可证及构建消费者后，已删除1079个旧平台、Go、Web业务界面、测试和历史文档的跟踪路径，见[裁剪说明](native-pruning.md)。保留JS仅为签名动态规则及外部手机输入页；升级期Chromium读取器不运行应用业务界面。

最终发布检查已将leanback改为required=true，并新增APK特性正负例；19项Python交付测试通过，实际APK声明随干净构建复核。

正式交付以仓库外交付目录的 `COMMIT.txt`、`apk-verification.json`、`mpv-library-build.json`、源码包与 `SHA256SUMS.txt` 为最终依据，须记录 `source_kind=git`、`source_tree_dirty=false` 以及签名、版本、三ABI、16KB对齐。当前页记录UI冻结工作树验证；较早f9候选及其源码ZIP不能覆盖后续修正，必须重新形成提交与干净构建。

## 未验证边界

- Vidda C3 Pro实机直出、MEMC、受保护硬解、预热及主解码器复用；模拟器不能证明。
- 真实账号登录、SMS、MFA、云同步写入、预约/点赞/评论写入、真实手机绑定；可控测试不等于真实服务端写入成功。
- 全页面/多语言/多分辨率同数据截图、进程死亡恢复、系统APK安装确认完整交互及未取样的上游筛选/错误组合。
- Linux从全部上游源码重新编译libmpv。固定libmpv输入、对应源码包、补丁应用及三ABI JNI重编译/导出已验证，不扩大为完整Linux rebuild通过。

没有公开发布或远端合并。

## 高清界面单开关（2026/12/7，0.2.206 / 156）

新增默认开启、可关闭且下次完整启动生效的“高清界面”。仅申请实际枚举的4K60/59.94，不支持则跟随系统；不增加120Hz或播放帧率策略。主界面与独立Dialog/Popup统一继承逻辑viewport，保持既有比例。完整过程保存在本次Trellis任务 `12-07-tv-display-options/validation.md`。

468项JVM全通过，三个模块lint及签名release构建通过；设置存储3/3、真实主窗口/Dialog/Popup比例3/3 Android测试通过。中间CJK整数行高、复用Density测试快照失败已记录和修复，不冒充通过。Popup修复后只补受影响lint/编译和定向布局测试，没有重跑原迁移周期。

同签覆盖155→156，App ID10122及firstInstallTime保持，4部真实历史、封面和日期保留。遥控器切换、OFF完整重启持久化、ON保存及重启、Back焦点、继续观看提示和实际播放已取样。仅有1080p60的加速API34模拟器在ON/OFF均正常回退，物理输出与实际UI图层分别为1920×1080；这不等于4K通过。

真实投影仪原生4K UI/60Hz、帧节奏、C3/MEMC、硬解/Surface模式变化仍未验证。最终提交和干净检出结果以仓库外交付目录的COMMIT、APK/源码校验报告和摘要为准；本段不扩大原有未验证边界。

## 投影仪覆盖升级与启动修复（2026/12/8，0.2.207 / 157）

已通过局域网ADB连接海信VIDAA/MT9655、Android14真实投影仪。原0.2.204/154 APK SHA256与记录基线完全一致；签名证书与0.2.206/156相同，覆盖安装后UID10105及首次安装时间保持，没有卸载或清空数据。首次原生启动复现永久“加载中”，不能据安装成功报告可用。

仓库外同签名只读instrumentation在1/4/10秒观察到startup loading=true/ready=false：自动profile已restored，repair manager未完成；旧签名repair state和enabled=true均存在，尚无native-migration/web-preferences。主线程空闲，内置Kotlin profile独立解析159ms，定位为修复JS初始化双3秒预算触发取消并遗漏失败状态。修复将自身加载超时转换为明确规则失败，启动边界保留真实调用方取消，并为解释执行及完整8组签名自检保留15秒CPU上限和1秒外层余量；未禁用自检、改变信任/数据或30秒resolve策略。

恢复旧Android启动动画原3个XML及布局/文案/版本：1400ms线性无限旋转；原生AnimatedVectorDrawable随生命周期启动/停止，启动成功或失败立即退出，没有强制停留或业务WebView。后续构建、同签覆盖及实际启动验收结果以本次交付目录报告为准，尚未完成的项目不计通过。

设备DisplayManager只枚举1920×1080/60Hz；SurfaceFlinger物理输出3840×2160/60Hz，应用UI图层1920×1080。公共模式API未提供可申请的4K UI组合，不能将物理4K输出视为原生4K界面通过；保持正常回退，没有修改系统分辨率/密度。C3/MEMC、帧节奏和受保护硬解仍需独立证据。

### 0.2.208 / 158：真实历史时长兼容

0.2.207投影仪规则与动画验收后，发现第二个阻塞：旧账号2855条历史中7条duration超过86400秒，旧Go云同步本就允许并按秒落盘，新版将24小时写入上限误用于历史读取。只取消duration读取上限，保留有限/非负、position上限及全部写入校验；不删除记录、不二次换算单位、不改文件或未知字段。新增回归验证155277.551/247284.526秒精确读取为155277551/247284526毫秒，待同步条目同规则，原文件字节不变。受影响LibraryStore测试及corelint通过；此前207为失败中间验收，不能视为最终可用版本。最终208设备结果见交付报告。
