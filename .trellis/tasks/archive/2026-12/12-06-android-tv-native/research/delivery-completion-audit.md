# 完整交付要求与证据审计

冻结日期：2026-12-07。审计范围为父任务 R1–R13、A1–A8；当前源码基线 `v2@dbe3517`，生产升级基线为 `0.2.204 / 154`。这是最终源码提交及干净检出构建前的只读审计，不是完整交付通过声明。

本审计仅新增本报告；未改产品、规范或八份交付文档，未运行 Gradle、ADB、MCP、设备或测试。已读 PRD、设计、实施计划、M01–M26 矩阵、Android 三份契约、八份现行 docs、最终/功能/集成审查报告及计数字形报告；按疑点定向读取当前源码和测试。不存在 `.codegraph/`。另一只读 explorer 独立复核旧 F1–F8、播放入口消费及更新流程；其结论仍只是静态证据。

## 结论与状态口径

- **已证**只限被记录的具体向量、场景、产物或观察；实现存在、编译、fixture、真实只读、模拟器和物理 C3 为不同证据层。
- **未验证**表示实现已存在但该场景尚无足够运行证据；不自动判为缺实现，也不能标通过。
- **缺实现/配置差异**须有当前源码的具体触发和契约；已被新代码修复的旧审查发现不继续计为未修复。
- 本次未确认仍存的生产 TODO、样例目录、固定成功响应或静默禁用路径。定向搜索中的 `placeholder` 为输入框提示，`x-ss-stub` 为协议头；不能据关键词判缺实现。
- 当前有一项明确发布配置差异 D01，已交主会话；最终 commit、clean worktree 签名构建、源码 ZIP/COMMIT/hash、验证及缓存清理为正在执行的交付余项，审计不重复执行。
- 用户允许缺设备/凭据/环境的项目明确记未验证。物理 C3、真实认证写入和完整 Linux MPV rebuild 不能用受控 fixture 补成通过；完整设备/视觉验收尚未达到 PRD A7 的全部条件。

## 当前明确差异

### D01 — TV 专用范围的 manifest 门禁仍可选（待主会话整合）

`app/src/main/AndroidManifest.xml:3` 当前为 `android.software.leanback` / `required="false"`，且 MAIN 同时声明普通 `LAUNCHER` 与 `LEANBACK_LAUNCHER`。PRD 的产品范围只有 Android TV；当前可选声明不足以表达该发行目标。最小修复为 leanback `required="true"`，继续保持 touchscreen `required="false"` 与 `LEANBACK_LAUNCHER`。普通 LAUNCHER 不是 mobile UI 存在的证据，但仅 TV 入口可以移除它。无需以额外 `android.hardware.type.television` 代替 leanback。

`scripts/verify_apks.py:91` 当时仅要求存在 `LEANBACK_LAUNCHER`，未检查 leanback 是否 required。建议同时增强最终 APK manifest 校验，确保配置不会回退；由主会话执行相应工具回归和最终构建。本审计未改产品。若主会话后续修复，必须用后续源码/验证回执关闭本条，不能把本条文字当实际失败继续沿用。

## R1–R13 逐项核对

下表路径相对仓库根。中央运行结果以 `docs/native-validation.md` 为准；矩阵早期第30轮数字不是最新第35轮的替代。外部证据根为 `/Users/saki/Downloads/hongguo-tv-reference/`。

| 要求 | 权威证据与已证范围 | 未验证 / 缺实现区分 |
| --- | --- | --- |
| R1 原生 UI/TV 等量 | PRD R1；`docs/native-architecture.md` 目录/依赖/共享舞台；`settings.gradle.kts` 仅 app/core/feature；`app/build.gradle.kts`、模块 Kotlin/Compose/ViewModel/StateFlow 代码；`scripts/build_native_android.py:50` 只放行升级 Chromium reader。旧 Go/Web 业务入口已裁剪，单 Surface 宿主存在。 | D01 是已确认配置差异。全部页面 720p/1080p、语言、状态、焦点/加载/错误的视觉等量仍未验证；不能由原生源码和部分截图推出全部 R1 通过。升级白名单 Chromium 与外部手机页是明确保留能力，不应误记为生产 Web UI。 |
| R2 发现/内容功能 | M02–M07、`docs/native-api-migration.md` 目录/发现/详情台账；`NativeCatalogRepository`、`NativeSeriesRepository`、`NativeActorRepository`、`RadarRepository` 与相应 routes/VM；第33轮15次真实领域读取及三类续页，两个目录1000/655集、演员作品83项。 | 真实默认榜单无演员 selector，详情 cast=0；显式候选作品请求不等于动态演员发现通过。全部筛选/深页/合集/季与完整 UI 未验证。没有据此确认功能缺实现。 |
| R3 播放/交互/评论弹幕 | M08/M10–M13；`docs/native-playback.md`；`PlayerViewModel`、`SharedPlayerStage`、`PrefetchLane`、`NativeEngagementRepository`；媒体/状态机/EOF/过期结果 fixture、焦点与弹幕像素测试；模拟器实际媒体准备、视频与进度；计数字形负对照失败→修复通过。 | 自然连续播放/全清晰度倍速/叠层、断网/磁盘、完整遥控序列、长期音画同步、真实评论/回复/弹幕写入未全面验证。定向核对 baseline app.js/index.html 未发现 Android 音轨/字幕选择器；PRD“where currently exposed”不能据内部音频能力推定需要新增未暴露 UI。没有确认被禁用的应达操作。 |
| R4 账号/同步/库/输入 | M03/M06/M13–M17/M22；API台账账号/库/输入部分；`NativeAccountRepository`、`LibraryStore/Remote`、`NotificationStore`、`WatchStatisticsStore`、`NativePhoneInputRepository`；原 schema/uint64/outbox/owner/取消/分页 fixture，同签升级已列数据保持。 | 真实手机号/SMS/App码/MFA/QR、实际云同步/点赞/追更/预约/通知写入、真实手机提交及持续登录态未验证。合成 inactive 账号保留不等于真实凭据有效；已加载窗口/磁盘全量不截断有源码与 fixture，不能据60条显示窗口误报截断。 |
| R5 设置/更新/系统集成 | M01/M18–M20；`SettingsRoute.kt:79`/`SettingsViewModel.kt:43`→`NativeAppUpdateRepository` 的检查/下载/授权/安装/导出生产路径；六项实际 Android 导出/权限/候选栅栏测试；TV-home 2项仪器；support/licenses/announcements 生产入口。 | 最终候选检查→下载→未知来源授权→安装返回整条产品流程、全许可/QR/公告/诊断 UI、完整 deep link/TV-home 返回场景未验证。未确认占位更新按钮。已移除不可达应用推荐/支持导航，不要求恢复；support QR 能力仍在。 |
| R6 MPV/C3/原生材料 | M08/M09/M11/M24；`docs/native-playback.md`、`docs/mpv-library-source.md`、`native/mpv/{binary-pins.json,mpv_sources.json,patches,jni}`；`MpvPolicies` 精确设备门禁、JNI能力标记、主解码器reuse/demux-only策略，真实C/C++补丁回归；固定三ABI/JNI准备有记录。 | C3 本次最终 APK Surface/MEMC/超分/主实例复用/画色/HDR边界/音画同步均未验证；历史 2026-11-29 结果仅是策略依据。通用模拟器不替代 C3。完整 Linux MPV 重编译未执行；这是验证缺口，不是源码/补丁材料缺失。 |
| R7 cache/Range/CENC/动态规则 | M10/M21；媒体 Go golden/Range验证器/取消与租约测试；`NativeMediaRepository`、`RangeSource`、`CencMp4`；`SignedRuleVerifier`/`RuleArtifactManager`/`RhinoRuleRuntime`；规则真实指令预算、签名/高水位/隔离/回滚 fixture 和 Android BC 两项仪器。 | 真实在线规则更新/失败回滚、最终产物全网络/缓存压力未验证；Rhino共JVM堆，文档明确不声称独立硬内存配额。保留必要规则JS不违反R1；没有确认用默认空结果替代失败的当前路径。 |
| R8 同签直接升级 | M22；`docs/native-validation.md`、`research/upgrade-probe.md`；`LegacyDataMigration`/`ChromiumPreferenceImporter`/原 stores；生产154→155未卸载覆盖，UID/firstInstallTime保持，旧13 durable首次一致，最终 inactive6/profile2/5origin归档保持，marker complete=true/pending=[]/stores16。 | 全部中断组合、真实 authenticated session/cloud、数字UID popup-seen union 实样未验证；本次实样无该namespace，union只有fixture。不能把marker alone当全部字段保真；旧图形/首次迁移失败历史不得抹去。没有要求卸载/reset的迁移路径。 |
| R9 API证据 | M23；`research/reference-app.md`、API台账、network精确签名字节及端点身份测试；74532/官方渠道74732签名/摘要核验；未全局替换版本常量；第33轮真实只读单独记录。 | 所有 query/后备源/真实认证与写入未验证；静态JADX/解码不当端到端证据；opaque metadata hint不当播放VID。当前没有确认静态解码冒充真实读取。 |
| R10 模块与裁剪 | `settings.gradle.kts`、三模块 build.gradle.kts、AppContainer/领域契约；`review-final-delivery.md` 静态边界；`docs/native-pruning.md` 1079条外部精确manifest及消费者台账。app→feature/core、feature→core；已删除旧平台/Go/UI，无长期旧实现树。 | 最终提交删除集合/CI引用扫描和干净源码包仍待 root绑定。定向检查未确认反向模块依赖或feature调用数据层实现。历史基线路径不等于现行构建依赖。 |
| R11 工作区与证据清理 | `docs/native-pruning.md`、`.gitignore`；参考APK/反编译/原始请求/截图留仓库外；必要补丁、源码/许可/重链接及设备结论已保留。 | `build/.gradle/staged/out/tmp/__pycache__`等最终停止后清理尚待执行；ignore不是磁盘清理证据。这是可执行交付余项，不是设备阻塞；须保留运行证据，不能抢先删仍在用的staging。 |
| R12 可安装包/源码/文档/证据 | 八份现行 docs 齐全；Kotlin DSL/Wrapper/catalog、build/verify/source-kit/relink工具存在；工作树签名包/正式覆盖已有记录；最终源码包 archive identity已修复，`COMMIT.txt`完整40hex规则与Python18项回归有审查回执。 | 最终clean commit签名APK/完整应用sourceZIP/MPV源码包/摘要/安装证据尚未绑定。源码ZIP声明revision不证明clean checkout；`source_kind=archive,dirty=null`不能替代git clean构建。D01修复及最新Gradle来源逻辑必须包含在最终构建。 |
| R13 收藏五角星/删冗余技术说明 | `SharedPlayerStage.kt:265`及favorite outlined/filled资源/semantics；`navigation-and-focus.md`；`research/player-count-vertical-clip.md`与中央验收。旧布局2/2实际失败、修复2/2实际通过；正式签名覆盖后真实同剧第7集「2.4万」「240.6万」Text高55px、字形完整。首页connected及上下箭头冗余说明已移除，必要动作/错误/无障碍标签保留。 | 该窄范围修复已证；不能扩大为任意字号、全部语言/设备/页面均通过。早期 `native-20-star-counts.png`仅证明单位存在，其字形底部结论已被后续负对照纠正，不能继续把该旧图写成完整字形证明。 |

## A1–A8 逐项核对

| 验收条件 | 权威证据与已证范围 | 当前结论/余项 |
| --- | --- | --- |
| A1 全可达功能台账 | `migration-matrix.md` M01–M26；API/裁剪/架构台账提供原source→owner→scenario/test；`research/ui-parity.md`与已修复功能审查补足来源。 | **部分满足**。台账齐备且未确认生产placeholder；矩阵每行仍有场景pending，不能称每个observable场景均有通过记录。D01单列可执行修复。 |
| A2 720p/1080p视觉与遥控 | 第30/32轮feature16/17项具体focus/Back/长按/嵌套详情/热榜、播放器像素测试；真实安装计数字形及第7集27,200ms暂停态跨font_scale配置重建观察（`docs/native-validation.md`）。 | **未完整满足**。未有全页面、同数据、同viewport/density双分辨率完整对照；真实重建观察已发生，不能沿用旧报告“Activity重建完全未测”。这不覆盖进程死亡或所有生命周期。 |
| A3 协议/fixture/live分层 | 第35轮core269、feature83、app23零失败；wire/签名/默认/分页/空重复页/取消/owner/write确认等；第33轮15次真实领域read另计。 | **对应自动化与只读范围已证，整体未完整满足**。真实认证/写入与未取样组合pending；未获指示不得发SMS或公开测试内容。演员selector不适用、cast=0保留原边界。 |
| A4 媒体/竞态/原生门禁 | Go字节golden、Range/CENC/租约/取消、source/Surface epoch/stop fence测试；真实C/C++补丁测试；pins/marker/JNI及单lane代码；9项PrefetchLane回归。 | **自动化范围已证，设备范围部分**。真实连续接管/快速连按/Surface损失和磁盘峰值组合、物理C3仅主decoder仍待；demux/PresentationReady不作光学首帧证明。 |
| A5 升级保留 | 原schema/秒毫秒/uint64/outbox/所有者/中断fixture；154→155同签覆盖的UID/首次安装与已列原数据比较及最终安全摘要。 | **列明guest/离线账号实测已证**。不能推为真实登录、云队列服务端结果、所有中断重跑或未出现namespace均通过；不需编造真实凭据替身。 |
| A6 clean build/工具链/包身份 | Wrapper8.13/catalog/Kotlin DSL；三模块lint第35轮0error；JVM375 total；Python18等工具回归；APK核验器、同签公开证书、三ABI/native source kit设计与早期执行证据。 | **尚未完整满足，root执行中**。必须冻结完整提交→外部clean worktree→独立缓存/输出签名release→APK身份/SDK/ABI/16KB/补丁/源码对应核验。run35早于最后Gradle archive来源编辑，不能替代最终构建。完整Linuxlibmpv重建另外pending。 |
| A7 Android14 TV/C3现场 | API34 TV ARM64/37.3.10/KosmicKrisp文字+视频+进度/EGL已证；真实媒体/seek/集7配置重建及升级有局部观察。 | **部分满足，完整设备验收未通过**。物理C3缺设备；全遥控/连续播放/音画/图色/复用未验证。历史C3和emulator不代替本次最终APK。用户允许准确标未验证，不等于设备条件已通过。 |
| A8 删除/材料/最终交付绑定 | `docs/native-pruning.md`逐路径删除及保留清单；`licenses/README.md`、runtime dependencies、source/relink工具；8docs存在；1079精确manifest/hash外置。 | **台账与提取已证，最终交付绑定未完成**。最终应用源码ZIP/COMMIT、APK+MPV源码包的路径/hash/commit与passed/failed/pending矩阵、生成物清理及最终引用扫描需root完成。53张继承emoji权利未独立核验，应保留已记录限制；源码来源/许可审计不能自动成为授权证明。 |

## 旧审查发现的当前核销

以下不是本次新增待修复项。以现行代码为准，避免把早期只读报告的“not fixed”直接抄成最终缺实现。

- F1副模式：`DiscoveryViewModel.kt:48`/`DiscoveryRoute.kt:55`使用真实Radar/Calendar目的地，`LibraryViewModel.kt:84`保留routeKind；F2深页返回：同文件`:118`保持已加载深度并合并持久变化；对应VM及Android返回测试已存在并由中央轮次记录。
- F3/F4稳定手机搜索：`SearchRoute.kt:178`显示bookmark，`SearchViewModel.kt:88`以后以前台context/generation/job/lease撤销迟到创建。F5/F8账号Back和后台：`AccountRoute.kt:56`监听ON_PAUSE、`:65`优先取消editor/QR/MFA；`AccountViewModel`对editor/auth attempt作代次撤销。
- F6弹层播放来源：`AppNavigation.kt:75`记录最外层origin；F7详情/AllCast：`DetailViewModel.kt:65`以owner/presentation缓存，`DetailRoute.kt:69` pause，保留返回状态；相应导航/VM/focus回归存在。
- 旧Activity重放：`AppNavigation.kt:71`请求ID与一次消费、`AppRoot.kt:152`消费后才open，`MainActivity.kt:45/86`保存外部launch已消费状态。中央记录已增加真实font_scale配置重建：第7集27,200ms暂停态保持。该结果不覆盖进程死亡。
- final-review列出的显式SDK、library lint、Home全详情、通知batch、写入确认、31/32位ASCII ID、sourceZIP无.git来源等问题均有后续修复源码/回归；不继续报为现行缺陷。最新archive Gradle编辑的实际编译由root最终干净构建验明。

## 必须执行的可控交付余项（主会话所有）

1. 整合并验证D01最小TV manifest/验证器修复；冻结产品文件，纳入已获用户确认的本地commit。不得由审计agent追加产品改动或并发跑Gradle。
2. 从包含完整原生文件、Wrapper、资源、许可、最后Gradle来源逻辑与1079删除项的实际commit建立外部clean worktree。使用独立native/Gradle缓存和外部输出跑正式签名构建/相应检查，验证报告 `source_kind=git`、`source_tree_dirty=false`、实际完整commit一致。
3. 最终签名APK验证包名、155/当前version、min34/target35、三ABI、16KB对齐、固定证书、MPV/JNI/补丁及无Go/Web业务UI/其他播放器；绑定实际APK/hash与安装检查。旧工作树signed候选不替代最终产物。
4. 从冻结commit产出完整应用sourceZIP及`COMMIT.txt`，重新生成匹配MPV源码/重链接附件；核对ZIP/pins/prepared manifest/App notices/APK libraries，保存每个实际交付文件SHA256。archive `dirty=null`不作clean证据。
5. 更新最终交付路径/hash/commit和pass/fail/pending口径；停止验收进程后清理生成物与本地缓存，保留仓库外必要原始证据。复核忽略/删除引用与源码包文件集合。
6. 若交付结论要达到“完整UI等量/所有可达场景已验收”，仍需完成A1/A2矩阵中可用模拟器可执行的全场景同数据/同视口对照、长按/边缘/返回和更新安装全链。当前用户允许标未验证，但不能把该允许改写为完整视觉验收通过；不得将这些可控余项混称为C3设备阻塞。

## 外部条件与无需伪造的待验证项

| 条件 | 保持的结论 |
| --- | --- |
| 物理Vidda C3 Pro/相应TV | 最终APK直出/MEMC/超分/单主解码器复用/画色/叠层/长期音画同步未验证；保留历史策略依据。 |
| 真实账号与用户授权业务操作 | SMS/MFA/QR/生产登录态、云同步与发布/互动/预约写入未验证；受控签名/存储fixture继续只证明其本身。 |
| 完整Linux构建环境与执行 | 全上游libmpv源码重编译未验证；当前保留输入、源码附件、补丁应用、JNI重编译/导出核验不扩大结论。 |
| 未出现的真实服务端数据形态/第三方权利材料 | 动态演员selector/cast、数字UID popup-seen迁移实样、emoji图片权利等按原边界pending；不为补绿引入固定业务样本或伪响应。 |

审计到此冻结。除D01外，没有从本次定向只读范围确认需要立即改写产品的缺实现或构建阻断。此结论有明确抽查范围，不能代替全仓安全审计、最终构建回执或所有设备验收。主会话完成后续事实时，应用后续记录关闭对应pending，而不是倒改既往失败/未执行证据。

## D01后续整合回执（主会话）

2026-12-07：manifest已设leanback required=true、touchscreen optional；APK verifier新增实际badging约束及正负例，Python交付19项通过。最终干净检出APK声明仍由构建回执确认，以上冻结审计保留其当时状态。
