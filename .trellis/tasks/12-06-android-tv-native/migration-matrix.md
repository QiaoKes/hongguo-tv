# Migration and acceptance ledger

更新：2026-12-07，包含主会话第30/32轮自动化、第33轮真实读取、同签覆盖升级及1079个tracked旧文件删除结果。本矩阵记录当前迁移工作树，不是最终交付通过声明。主会话负责统一执行，本文更新未运行Gradle或设备操作；连续运行结果由 [中央验收记录](../../../docs/native-validation.md) 统一留存。

源码对照基线为 `v2@dbe3517`。旧TV生产APK为 `0.2.204`，实际 `/status` 返回Go构建版本 `0.2.204-4838f86a358f9c75002a6003d229b14f8c28d8a7`；不能将APK内嵌提交与源码检出基线混淆。官方手机参考APK `74532/74732` 又是独立协议参考，见 [版本、摘要与签名核验](research/reference-app.md)。

## 状态口径

- **implemented**：原生实现及明确归属已存在；不表示该能力已全部验收。
- **fixture passed**：对应固定向量、存储、协议、状态机或受控UI回归已实际通过；不等于真实账号或上游操作通过。
- **device partial**：API34 TV模拟器上已有列明的真实观察或Android仪器结果，覆盖仅限证据所列场景；不是物理TV/C3通过。
- **pending**：尚未执行、完整场景未覆盖或最终产物尚未绑定。**blocked**只描述已确认的具体前置依赖缺失，不将其转换为成功。
- **device passed**保留给绑定最终APK、完整覆盖该行要求的设备验收；当前没有任何一行达到该完整状态。

## 能力矩阵

| ID | Capability | Native owner | 当前实现与证据 | 分层状态与剩余门禁 |
| --- | --- | --- | --- | --- |
| M01 | app shell/sidebar/startup/exit/deep links/TV home | app + core/designsystem | 三模块原生入口、导航来源和启动消费实现；第30轮app JVM18项通过，同签升级后已进入原生Home并播放；[架构](../../../docs/native-architecture.md)、[导航/平台测试](../../../app/src/test/kotlin/rocks/aston/hongguotv/) | **implemented / fixture passed / device partial**：启动/侧栏与本次升级可见；**pending**：全部返回/退出/deep link/TV home实际路径、最终APK与UI全量对照。 |
| M02 | recommendation video feed/channels/refresh/return | feature/home + player | 推荐/游标/选择状态回归，真实推荐及播放画面；第23轮首页频道焦点通过；[HomeChannelFocusTest](../../../feature/src/androidTest/kotlin/rocks/aston/hongguotv/feature/home/HomeChannelFocusTest.kt)、[接口](../../../docs/native-api-migration.md) | **implemented / fixture passed / device partial**；**pending**：所有频道、连续刷新/返回、自动推荐/自然结束及同视口视觉全量对照。 |
| M03 | search/history/IME/suggestions/hot/filter/LAN | feature/discover + core/data | 输入/取消/来源游标与LAN隔离回归；第33轮搜索/建议/发现及续页真实通过；第32轮整页10条热榜在真实Route滚动通过，旧两词已实际恢复；[真实读取记录](research/live-read-validation.md)、[SearchDiscoveryFocusTest](../../../feature/src/androidTest/kotlin/rocks/aston/hongguotv/feature/discover/SearchDiscoveryFocusTest.kt) | **implemented / fixture passed / device partial**；**pending**：真实手机浏览器提交、完整IME/长输入/筛选与返回路径、所有视口视觉对照。 |
| M04 | category defaults/filters/pagination | feature/discover + core/network/data | 默认筛选/显式空值/分页协议回归；第33轮分类首屏与本轮游标续页真实通过；[CatalogProtocolTest](../../../core/src/test/kotlin/rocks/aston/hongguotv/core/data/catalog/CatalogProtocolTest.kt)、[真实读取](research/live-read-validation.md) | **implemented / fixture passed / device partial**；**pending**：全部筛选组合、深页滚动/焦点及视觉对照。 |
| M05 | official ranks/filter panels/radar | feature/discover + core/data | 榜单选择器/背景与panel、字段/缓存回归；第33轮默认榜单、四路雷达和增长真实通过；本轮无演员selector，其路径记NOT_APPLICABLE；[接口映射](../../../docs/native-api-migration.md)、[真实读取](research/live-read-validation.md) | **implemented / fixture passed / device partial**；**pending**：演员selector动态路径、所有榜单/筛选UI、局部源失败现场表现、完整刷新/返回与视觉对照。 |
| M06 | new shows/calendar/date/gender/reservations | feature/discover + library + core/data | 日期schema/双游标/默认请求及预约写入fixture；第33轮新剧/日历真实读取通过；[协议](../../../docs/native-api-migration.md)、[真实读取](research/live-read-validation.md) | **implemented / fixture passed / device partial**；**pending**：日期/性别完整UI及真实账号预约/取消；只读结果不证明写入。 |
| M07 | detail/episodes/seasons/related/actors/albums | feature/detail + core/data | 目录身份/合集/跨季与独立presentation回归；3项演员/嵌套详情焦点已通过；第33轮两详情目录及演员作品83项真实通过，严格核对演员身份/姓名/非空作品；[DetailCastFocusTest](../../../feature/src/androidTest/kotlin/rocks/aston/hongguotv/feature/detail/DetailCastFocusTest.kt)、[真实读取](research/live-read-validation.md) | **implemented / fixture passed / device partial**；**pending**：本轮详情cast均0样本，动态演员发现未覆盖；所有季/合集与视觉对照。显式候选只作真实请求入口，不能当响应替身。 |
| M08 | main Surface/play/pause/seek/quality/speed | core/playback + feature/player | 单Surface、源代次/停止栅栏和控制回归；新图形环境实际视频与时间推进；[播放契约](../../../docs/native-playback.md)、[图形证据](../../../docs/android-tv-emulator-graphics.md) | **implemented / fixture passed / device partial**；**pending**：全部解码/清晰度/倍速、实际Activity重建续播、持续音画同步与最终APK全流程。 |
| M09 | C3 direct output/patched reuse/aspect/audio | core/playback + native/mpv | 精确设备门禁、两项补丁/能力标记、库与源码pins已保留；真实C/C++及Kotlin策略回归通过；[设备条件/历史证据](../../../docs/native-playback.md)、[对应源码](../../../docs/mpv-library-source.md) | **implemented / fixture passed / pending**：最终APK的物理C3直出、单主解码器、MEMC/超分、HDR边界和音画同步；历史C3与模拟器播放均不替代本次验收。 |
| M10 | full/Range preparation/cache/CENC | core/media | Go golden字节、Range验证器/偏移、取消/租约回归；实际媒体准备/下载与播放已发生；[媒体测试](../../../core/src/test/kotlin/rocks/aston/hongguotv/core/media/)、[播放说明](../../../docs/native-playback.md) | **implemented / fixture passed / device partial**；**pending**：最终产物下全部Range后备/断网/磁盘/缓存峰值场景及物理设备持续播放。 |
| M11 | recommend/adjacent-episode prefetch/handoff | feature/player + core/media/playback | 单lane/推荐优先、FULL立即让前台、Range1200ms保活、无失败自动重试及显式模式；9项lane+VM请求回归通过；[PrefetchLaneTest](../../../feature/src/test/kotlin/rocks/aston/hongguotv/feature/player/PrefetchLaneTest.kt)、[契约](../../../docs/native-playback.md) | **implemented / fixture passed / pending**：真实网络连续接管、快速连按、后台抢占和物理C3主解码器复用；不以demux完成标为真实首帧。 |
| M12 | controls/loading/detail drawer/EOF/season | feature/player | 控制/EOF/迟到季结果回归，第23轮2项播放器焦点通过；已安装APK截图确认计数完整/五角星/移除上下箭头说明；[PlayerFocusTest](../../../feature/src/androidTest/kotlin/rocks/aston/hongguotv/feature/player/PlayerFocusTest.kt)、[窄范围截图结论](../../../docs/native-architecture.md) | **implemented / fixture passed / device partial**；**pending**：全控制/加载/弹层/EOF/自然下一季实播对照；焦点测试使用受控controller，不证明解码生命周期。 |
| M13 | engagement/comments/replies/danmaku/emoji | feature/player + core/data | VID/合集互动身份、评论/弹幕游标与毫秒窗口、发布确认fixture；实际计数可见；第30/32轮弹幕边界像素裁剪/离页移除2项通过；[PlayerDanmakuTest](../../../feature/src/androidTest/kotlin/rocks/aston/hongguotv/feature/player/PlayerDanmakuTest.kt)、[接口与许可](../../../docs/native-api-migration.md) | **implemented / fixture passed / device partial**：真实读取/计数及受控叠层；**pending**：真实评论/回复/点赞/删除/弹幕写入、全部画幅与物理叠层；继承emoji图片授权仍未独立核验。 |
| M14 | QR/phone/country/code/MFA/logout/switch | feature/account + core/data | 认证阶段/签名字节/过期/旧账号栅栏/表单取消回归；[账号测试](../../../core/src/test/kotlin/rocks/aston/hongguotv/core/data/account/)、[AccountViewModelTest](../../../feature/src/test/kotlin/rocks/aston/hongguotv/feature/account/AccountViewModelTest.kt) | **implemented / fixture passed / pending**：真实手机号/SMS/App码/上行MFA/扫码、退出切号与登录态持续有效；合成响应不视为真实登录。 |
| M15 | history/progress/guest import/favorites/video likes | feature/library + core/data | 原schema/精度/outbox/tombstone/账号隔离与返回回归；长按/深页返回/删除邻居焦点通过；同签升级保留游客及inactive合成账号库数据；[LibraryReturnFocusTest](../../../feature/src/androidTest/kotlin/rocks/aston/hongguotv/feature/library/LibraryReturnFocusTest.kt)、[升级快照](research/upgrade-probe.md) | **implemented / fixture passed / device partial**；**pending**：真实登录云端读写/点赞与完整guest导入；受控图库及合成离线账号不等于真实账号同步。 |
| M16 | follow/reservations/inbox/popups | feature/library + core/data | 不同分页/写入确认/read与popup-seen分离/快照fixture；同签升级中inactive通知文件及5个origin归档保持；[接口](../../../docs/native-api-migration.md)、[升级证据](research/upgrade-probe.md) | **implemented / fixture passed / device partial**；**pending**：真实账号追更/预约/取消、通知轮询/已读/弹窗；本次origin无numeric UID popup-seen样本，union仅有fixture证据。 |
| M17 | watch statistics/reset/retention | feature/library + core/data | 单调计时/本地日期/DST/批次/reset代次回归；同签升级的guest及inactive统计文件保持；历史模拟器另读回91,660ms/9批；[统计契约](../../../docs/native-architecture.md)、[升级证据](research/upgrade-probe.md) | **implemented / fixture passed / device partial**：文件保留与独立数据观测，旧图形路径整体未通过；**pending**：最终APK统计UI、重置/重启与真实时长完整验收。 |
| M18 | locales/Traditional/rail/start/feed/portrait/danmaku | feature/settings + core/designsystem/data | 偏好原键/默认值、繁体语料和三语言回归；Android ICU2项和旧搜索schema2项通过，旧两词实际可见；同签升级偏好保持；[设计系统](../../../docs/native-architecture.md)、[播放装饰边界](../../../docs/native-playback.md) | **implemented / fixture passed / device partial**；**pending**：全部设置/语言/尺寸视觉对照；PixelCopy2秒策略不同于旧绘制/失败预算，不能继承旧性能结论。 |
| M19 | update/check/download/install/save/signature | feature/settings/platform + app | 6项真实MediaStore导出、字节/失败清理、权限查询和目标栅栏通过；正式同签154→155覆盖已实际执行；[NativeAppUpdateRepositoryTest](../../../feature/src/androidTest/kotlin/rocks/aston/hongguotv/feature/settings/platform/NativeAppUpdateRepositoryTest.kt)、[更新契约](../../../docs/native-api-migration.md) | **implemented / fixture passed / device partial**；**pending**：最终正式候选从检查/下载/系统授权到安装返回的整条产品流程、最终干净构建APK绑定。 |
| M20 | diagnostics/support QR/licenses/announcements | feature/settings + player | 安全枚举/有界诊断、公告策略、support资源/来源与实际依赖许可审计；[许可](../../../licenses/README.md)、[资源与工具检查](../../../docs/native-pruning.md) | **implemented / fixture passed / pending**：最终APK离线许可全路径/公告交互/诊断导出/QR视觉；emoji权利待核验，不以审计通过充当授权结论。 |
| M21 | data-only/signed JS dynamic rules | core/rules + rule tooling | 信任/版本/隔离回滚/真实Rhino预算回归；第16–18轮候选验收及Node8项通过；Android Ed25519改BC轻量验签后2项仪器通过，旧签名profile2文件最终保持；[规则契约](../../../docs/native-api-migration.md)、[中央结果](../../../docs/native-validation.md) | **implemented / fixture passed / device partial**；**pending**：真实在线更新/失败回滚与最终候选产物绑定；未公开发布，信任条件未放宽。 |
| M22 | existing account/JSON/prefs/Chromium upgrade | core/data + app | 同包同签154→155实际通过，UID/firstInstallTime保持，首次旧13 durable一致；最终inactive6/signed profile2/5origin归档保持；BC修复及正常Home播放形成原生偏好后marker complete=true、pending=[]、stores16；[探针](research/upgrade-probe.md)、[当前迁移策略](../../../docs/native-architecture.md) | **implemented / fixture passed / device partial**；**pending**：真实已认证账号持续有效/云同步、手机书签提交、全部中断/重启组合；合成inactive数据和已列快照不能推为真实登录或所有升级场景通过。 |
| M23 | signing/identity/defaults/errors/API changes | core/network + rules/data | 精确签名字节/隔离/默认值/错误fixture；官方74532/74732核验；第33轮真实smoke1项17.148秒通过，15次domain读取必需检查全过，演员作品83项；[接口迁移清单](../../../docs/native-api-migration.md)、[真实读取](research/live-read-validation.md) | **implemented / fixture passed / device partial**；**pending**：真实账号/业务写入、全部筛选/后备源；演员selector本轮不适用，详情cast为0；候选输入与opaque hint不替代真实身份/目录验证。 |
| M24 | Gradle/CI/native source kit/APK verification | root + native/build owners | 根Kotlin DSL/三ABI/JNI准备/固定补丁/源码包/校验工具已实现；工作树debug与正式升级包已构建安装，交付Python11项和MPV工具8项通过；[构建说明](../../../docs/native-build.md)、[干净构建预审](research/pruning-ready.md) | **implemented / fixture passed / device partial**；**pending**：含全部原生文件和删除项的最终提交/干净源码检出、正式APK/摘要/对应源码包核验；Linux完整libmpv重编译仍未执行。 |
| M25 | remove other platforms/Go/WebView UI/dead features | root | 必要资源/规则/JNI与有效设备结论已提取；1079个tracked旧平台/Go/UI/脚本/测试/历史文档文件已实际删除，裁剪后feature Android17项通过；[逐路径裁剪](../../../docs/native-pruning.md)、[引用预审](research/pruning-ready.md) | **implemented / fixture passed**；**pending**：最终删除集合/引用再扫与干净检出构建；裁剪已执行，不以现工作树测试代替完整来源包核验。 |
| M26 | cleanup/artifact relocation/licenses/provenance | root + asset/license/build owners | 参考APK/反编译/原始请求/一次性探针在仓库外；10项资源摘要、固定源码/补丁/许可与重链接材料保留，tracked旧树已删除；[裁剪清单](../../../docs/native-pruning.md)、[MPV对应源码](../../../docs/mpv-library-source.md)、[许可审计](../../../licenses/README.md) | **implemented**（保留/归档与旧树清理） / **fixture passed** / **pending**：最终构建停止后的生成物/缓存清理、ignore复核、交付快照/摘要、emoji授权及完整源码包验收。 |

## 当前统一证据快照

| 范围 | 已实际执行结果 | 不能扩大为 |
| --- | --- | --- |
| 第30轮JVM | core261、feature83、app18项全部通过，含9项预取lane、读取模式、导航/呈现隔离和迁移提示回归 | 所有真实账号、上游写入、最终UI或物理设备通过 |
| 第30轮core Android | 8项通过：Chromium白名单读取1、Android ICU文案2、EGL探针1、BC签名/旧规则恢复2、旧搜索schema/Unicode空白2 | 所有升级中断/账号/规则网络路径或最终业务验收 |
| 第30/32轮feature Android | 第30轮16/16通过，含首页/搜索/详情/图库/播放器焦点、更新导出6项与新增弹幕像素/离页清理2项；第32轮裁剪后17/17通过，新增整页10条热榜真实Route滚动 | 测试替身所未覆盖的真实媒体/云端请求、所有遥控路径或所有系统安装流程 |
| Android lint | app/feature/core均0 Fatal、0 Error；warning分别41/21/8 | 无警告、物理播放质量或整体交付完成 |
| 实际图形/播放 | API34 TV ARM64，Emulator37.3.10 + guest ANGLE/KosmicKrisp；HVF CPU和Apple GPU已核验，文字/清晰视频/时间与固定MPV EGL探针通过；[环境记录](../../../docs/android-tv-emulator-graphics.md) | 旧36.5两条失败路径已通过，或C3硬解/MEMC/主解码器复用通过 |
| 已安装APK窄范围UI | `native-20-star-counts.png` 可见7.0万/231.0万完整单位、收藏五角星及已移除的上下箭头说明；截图在仓库外 | 全页面布局/样式/交互等量完成 |
| 第33轮真实读取 | 手动真实smoke为1项/17.148秒通过，15次domain读取必需检查全过；演员作品实际83项、metadata hint为opaque249，严格演员身份/姓名/非空作品检查通过；当前默认榜单无演员selector记不适用，详情cast仍为0；[安全记录](research/live-read-validation.md)，仓库外报告 `native-live-final-thirty-third.json` | 演员selector/动态cast已覆盖、opaque hint是播放目录、任何登录/写请求或所有查询组合通过 |
| 正式同签覆盖升级 | 154→155实际安装，UID/firstInstallTime保持；首次旧13 durable逐字节保持；最终inactive6/signed profile2/5origin归档一致，正常Home播放及BC修复后marker complete=true、pending=[]、stores16；[探针范围](research/upgrade-probe.md) | 真实已认证账号/云同步、手机书签实际提交、numeric UID popup-seen union或全部中断恢复已通过 |
| 交付与清理 | 工作树debug和正式升级包已构建安装；1079个tracked旧实现文件已实际删除，裁剪后feature Android17项通过；来源/替代/保留清单已有审计 | 最终提交/干净检出构建、正式交付APK/源码包绑定、生成物缓存清理或Linux完整源码重建已通过 |

上述轮次为本次集成运行编号，不是发布版本；新改动或最终源快照变化后按所属门禁重验。本矩阵没有最终发布提交或最终APK摘要，不创建完整 `device passed` 标记。

## 来源、接口与裁剪台账

当前目录与接口实现以 [原生架构](../../../docs/native-architecture.md)、[接口迁移清单](../../../docs/native-api-migration.md)、[播放说明](../../../docs/native-playback.md) 为入口；测试和运行结果以当次报告及 [中央验收记录](../../../docs/native-validation.md) 为准。下面的研究保留当时的源码调查/审查上下文，不把其早期“尚未开始”“没有模拟器”或已被后续修复的静态发现当当前状态：

- [UI清单](research/ui-parity.md)、[视觉审查](research/review-visual-parity.md)：可达TV界面、焦点/视觉基准及需最终对照的场景。
- [业务契约](research/business-contracts.md)、[持久化契约](research/business-persistence.md)：端点/默认/游标、账号/库/设置格式和写入确认。
- [播放/媒体](research/playback-media.md)：原MPV/Surface/补丁/预取/Range/CENC来源；有效设备结论已汇入当前播放说明。
- [构建清理调查](research/build-cleanup.md)、[裁剪准备](research/pruning-ready.md)：早期引用、ABI/签名、保留/删除集合及干净源码前提；实际1079文件删除结果以当前裁剪清单与中央记录为准。
- [参考APK](research/reference-app.md)、[Kotlin工具链/规则](research/kotlin-toolchain-rules.md)：实际版本/位置/摘要/证书及依赖/运行时选择依据。
- [升级验收方案](research/upgrade-acceptance-plan.md)、[升级探针](research/upgrade-probe.md)：早期方案、首轮失败快照和修复后最终收敛分别留证；不能把首次complete=false沿用为最终状态，也不能抹去其真实发生记录。当前偏好与后台重试契约见原生架构。

接口台账已位于 [native-api-migration.md](../../../docs/native-api-migration.md)，按M-ID相关能力保存旧/现路径、版本/签名/鉴权、默认/筛选、分页终止、字段/错误、fixture与真实读取边界。大多为协议保留、Kotlin实现替换；定向JADX与新版手机APK存在不能单独证明新端点已在线等价。演员作品真实读取已通过，动态cast/selector未覆盖及真实写入pending继续保留。

删除台账以 [native-pruning.md](../../../docs/native-pruning.md) 的逐路径提取/替代/许可/测试/引用记录为准。1079个tracked旧实现文件已经删除，不再描述为长期新旧共存；旧源码通过固定Git基线追溯。最终生成物/缓存清理、干净源码检出、正式交付APK和对应源码包/摘要仍由主会话完成后更新状态，不以现工作树通过替代最终交付门禁。
