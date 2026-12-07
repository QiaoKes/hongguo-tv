# Android TV 原生架构

本页描述 `v2` 原生迁移的当前实现，维护的产品仅为 Android TV。[Manifest](../app/src/main/AndroidManifest.xml) 要求 `android.software.leanback`，不要求触屏。最低系统为 Android 14 / API 34，`compileSdk=36`、`targetSdk=35`；正式包名仍为 `rocks.aston.hongguotv.mpv`，调试包追加 `.debug`。构建、签名及 APK 校验见 [构建说明](native-build.md)，协议迁移见 [接口清单](native-api-migration.md)，保留的设备结论与补丁依据见 [播放说明](native-playback.md)。实现存在不代表已完成 UI 等量、整包升级或物理设备验收；文末列出证据边界。

源码对照基线为 `v2@dbe3517`；旧生产APK为 `0.2.204`，其实际 `/status` 返回的Go构建版本是 `0.2.204-4838f86a358f9c75002a6003d229b14f8c28d8a7`。源码检出提交与该APK内嵌构建标识分别记录，不将 `dbe3517` 当作旧APK的构建提交。

## 目录与依赖

只有 `:app`、`:core`、`:feature` 三个 Gradle 模块。职责目录位于标准 `src/main/kotlin/rocks/aston/hongguotv/` 包根，资源和测试跟随所属模块，不为每一屏建立独立模块。

| 路径 | 职责与主要入口 |
| --- | --- |
| `app/` | `HongguoApplication`、`MainActivity`、`AppContainer`、`AppNavigation`；导航宿主、构造注入、系统安装/文件选择、TV 桌面频道 |
| `core/.../model/` | Android 无关的领域模型、仓库契约、类型化失败、游标、账号身份、播放与媒体租约 |
| `core/.../network/` | OkHttp、签名字节、设备注册、协议身份、网站与账号 Cookie 隔离；不决定页面分页或写入成功语义 |
| `core/.../data/` | 账号、目录、剧集、互动、书架、通知、观看统计、设置、LAN 输入；存储兼容、账号栅栏和同步队列 |
| `core/.../designsystem/` | Compose for TV 主题、设计尺寸、海报/按钮、焦点键与恢复、三语言文案和繁体转换 |
| `core/.../playback/` | `PlaybackController`、`MpvPlaybackController`、Surface 生命周期、设备输出策略和安全诊断 |
| `core/.../media/` | 媒体下载、Range/顺序准备、MP4 CENC 解密、缓存、引用计数、仅媒体的回环 HTTP 端点 |
| `core/.../rules/` | Kotlin 播放源与数据规则、Rhino 动态修复、签名验证、更新/回滚；`core/rules/source/` 保存可编辑 JS 源码 |
| `feature/.../home/` | 推荐频道、自动推荐方向过滤、推荐选中状态；视频本体使用共享播放器 |
| `feature/.../discover/` | 搜索、建议/历史/热榜、分类、榜单/雷达、新剧/日历及页面状态 |
| `feature/.../detail/` | 剧集详情、选集/选季、演员与作品；详情面板返回恢复 |
| `feature/.../player/` | 共享视频舞台、遥控器控制、首帧展示门槛、互动/讨论、片尾流程、安全诊断、预取与观看记录协调 |
| `feature/.../library/` | 历史、收藏/点赞、追更/预约、提醒和统计；分页、管理、返回焦点 |
| `feature/.../account/` | 手机号/区号/验证码、官方 App 验证码、上行短信 MFA、扫码登录、访客导入 |
| `feature/.../settings/` | 设置、公告、播放规则、许可证、应用更新；`platform/` 封装 Android 安装与导出 |
| `native/mpv/` | JNI、设备布局解析、固定源码/二进制摘要、AudioTrack 与主解码器复用补丁、原生测试 |
| `scripts/`、`gradle/` | 资源生成、规则生成、原生准备、构建、验证、源码/重链接包；Gradle Wrapper 和版本目录 |
| `licenses/` | 实际运行依赖审计、来源与许可证；应用可读全文位于所属模块 assets |

```mermaid
flowchart TD
    App[app: 入口 / 导航 / 构造注入] --> Feature[feature: 页面与 ViewModel]
    App --> Core[core: 契约与共享实现]
    Feature --> Core
    Core --> Native[native/mpv: JNI / 固定 libmpv]
```

模块方向由 [settings.gradle.kts](../settings.gradle.kts) 和各模块构建文件确定：`app → feature/core`、`feature → core`，`core` 不依赖业务页面。业务页面通过 [Navigator](../core/src/main/kotlin/rocks/aston/hongguotv/core/model/Navigation.kt) 发出目的地和来源焦点，不调用其他 feature 的 ViewModel 或仓库实现。构造注入集中于 [AppContainer](../app/src/main/kotlin/rocks/aston/hongguotv/AppContainer.kt) 和 [ScreenModels](../app/src/main/kotlin/rocks/aston/hongguotv/MainActivity.kt)。

当前使用 Kotlin、Compose for TV、ViewModel、Coroutines/StateFlow、Kotlin Serialization、OkHttp、Coil、Rhino、Bouncy Castle 和 ZXing。没有引入 Hilt、Retrofit、Room、DataStore；现有 JSON/SharedPreferences 格式与精确签名字节已有具体需求，增加另一套数据库或 HTTP 代理层会增加迁移与维护成本。依赖版本以 [版本目录](../gradle/libs.versions.toml) 为准，实际发行与调试依赖以 [审计清单](../licenses/runtime-dependencies.json) 为准。

## 高清界面

`0.2.206 / 156` 增加一个默认开启的“高清界面”设置，沿用 `playback` SharedPreferences 的 Boolean `highResolutionUi`，缺失键按开启读取。开启、关闭均在下次完整启动应用后生效；关闭只撤销本应用的显示偏好，跟随系统，不强制降为1080p。保存成功后仅给一次“重启应用后生效”，不加常驻技术说明或独立高刷选项。

`app/platform/display` 在偏好初始化后、播放器建立前只申请设备枚举的3840×2160/60Hz家族模式（包含59.94Hz），不支持则保持系统模式。`StartupDisplayState` 保留本次启动的选择与请求前逻辑视口，Activity配置重建不使用新保存的设置；`TvViewport` 仅在已有请求时用真实根像素保持原控件占屏比例，统一Compose本地Density/Configuration且保留fontScale，不改系统density。单窗口请求不引入视频帧率匹配、MEMC/ALLM、JNI或MPV策略变更。

Compose 的 Dialog/Popup 会建立独立 Android owner，应用通过 `TvDialog` / `TvPopup` 在其内容内继承启用的逻辑 viewport，统一主页面、弹窗和继续观看提示的比例；关闭时沿用平台行为。

4K物理输出不保证应用UI图层以4K渲染。验收须独立记录实际UI layer/buffer、window、输出mode/Hz、逻辑视口和视频Surface；只有模式请求或被放大的截图不算原生4K通过。真实投影仪4K60与后处理仍需物理设备验证，见[显示契约](../.trellis/spec/android/display-and-ui-resolution.md)与[验收记录](native-validation.md)。

## 契约与状态所有权

业务实体 ID 使用十进制 `String`，视频序号从 1 开始；卡片的可选 `videoId/videoIds` metadata hint 可以为 opaque 字符串，不能当成已校验的播放目录。实际播放目录仍严格验证非零数字 VID。领域播放进度、时长和时间窗口使用命名为 `*Ms` 的 `Long`；旧磁盘进度以秒存储，由 `LibraryCodec` 在边界转换。缺失统计使用 `null`，不推断为零。协议 DTO/原始 JSON 留在 network/data/rules 边界，页面接收领域对象。

| 身份或状态 | 所有者 | 失效规则 |
| --- | --- | --- |
| `RequestContext(ownerId, accountRevision)` | 账号仓库 | 所有读写在调用前捕获并在提交前核对；退出/切账号后旧结果不提交给新账号 |
| 查询键和 `PageCursor` | 各仓库及页面 ViewModel | 包含账号代次、搜索/筛选身份；换筛选不能复用原游标；游标格式由端点决定 |
| 评论/回复分页 | PlayerViewModel | 评论单请求，回复按父 ID 独立请求/游标；收起取消该父请求，关闭/换源/切号使讨论代次失效 |
| `PlaybackIdentity` | PlayerViewModel | 同一账号下的换剧/重新选择也递增播放会话代次 |
| `PlaybackSourceIdentity` | MPV 控制器 | 换源单独递增；旧 MPV 事件、首帧、截图与进度不能覆盖新源 |
| EOF 确认和推荐 offer | PlayerViewModel | 捕获源、账号和播放代次；确认结果、就绪回调与一次性倒计时不能控制替换后的来源 |
| Surface epoch | 共享舞台与 MPV 控制器 | Surface 替换或销毁拒绝迟到 attach/detach；停止栅栏完成后才释放旧引用 |
| 媒体租约 | media；player 持有 | 取消一个消费者只释放自己的引用，最后一位等待者取消才停止未完成准备 |
| LAN 搜索/编辑租约 | PhoneInputRepository 与当前页面 | 稳定搜索书签独立于前台租约；后台、覆盖、账号/表单替换撤销输入提交能力 |

[Foundation](../core/src/main/kotlin/rocks/aston/hongguotv/core/model/Foundation.kt) 定义 `AppFailure`、`LoadState` 和 `MutationReceipt`。网络、鉴权、挑战、限流、签名/数据、存储/迁移、规则、媒体和原生输出失败保持类型与阶段；协程取消继续抛出。重试由产生失败的层决定，不能把界面消失后的取消显示成新页面错误。

历史进度和收藏在本地原子提交后即可返回 `LOCAL_COMMITTED` 或 `SYNC_PENDING`，云端操作留在持久队列；每视频点赞、追更/预约与评论发布按其端点保留服务端确认语义。发布结果不明确时不自动重发。历史删除完成后发送带账号身份的删除事件，清除对应“继续观看”入口；收藏删除不等于历史删除。

页面通过可见尾部和遥控器边界自动续页，不新增“加载更多”业务按钮；失败保留已有内容并暂停自动请求，提供显式重试。目录页连续三页没有新增有效身份即停止，评论/回复还会在游标不前进时立即停止；回复无进展计数按父 ID 隔离。等待追加时保留原焦点，只有锚点仍有效才移到新增内容。具体边界见 [分页契约](../.trellis/spec/android/paging-and-scroll.md)。

按钮与选项在实际内容区域内居中，保留原有固定、最小或自然尺寸；图标/文字、标签/计数作为整体，多行居中文案逐行居中。共享控件先保留调用方尺寸和 padding，再用 intrinsic 外部尺寸及内部填满对齐，避免把自然宽按钮拉满整行。原本左对齐的子导航、标题和正文继续左对齐；几何约束与实际验收入口见 [导航与焦点契约](../.trellis/spec/android/navigation-and-focus.md)。

官网详情的实际元数据、演员、评价和 `SeriesDetail.related` 与校验过的播放目录合并后继续传给页面与播放器；片尾相关推荐使用该源打开时的 `related`，不以首页推荐接口替代。官网延迟数据只解析已知 `mergeLoaderData` 属性里的 JSON，不执行网站脚本。状态、未上线/可播放和追更等字段必须保留，不能以删冗余文案为由丢掉业务数据。

## 播放、预取与 Surface

```mermaid
sequenceDiagram
    participant F as home / detail / library
    participant P as PlayerViewModel
    participant M as MediaRepository
    participant R as PlaybackResolver
    participant C as PlaybackController
    F->>P: PlayIntent + 账号 / 选择身份
    P->>M: prepare(MediaRequest)
    M->>R: openSequence / next
    R-->>M: 受保护的媒体 URL / 密钥 / 候选
    M-->>P: MediaLease + 本机媒体 URI
    P->>C: play(identity, PreparedMedia)
    C-->>P: 带 source 身份的状态 / 展示就绪事件
    P->>C: stop 或安全换源
    C-->>P: 旧源停止栅栏完成
    P->>M: close 旧租约
```

[AppRoot](../app/src/main/kotlin/rocks/aston/hongguotv/AppRoot.kt) 在稳定的 composition 位置保存一个 `SharedPlayerStage`；推荐与播放页共用一个 SurfaceView 和 PlayerViewModel。Activity 的 ViewModelStore 持有播放协调器；结束后重新进入创建新的控制器，不能复用已 `close()` 的实例。离开播放页面和进入后台分别更新可见性与前后台状态，暂停音频、取消前台输入及不再符合条件的预取；进度仍写入捕获的原账号。

[Playback.kt](../core/src/main/kotlin/rocks/aston/hongguotv/core/model/Playback.kt) 区分 `ResolvedRendition`、`PreparedMedia` 与 `MediaLease`：上游签名 URL 和内容密钥只由 rules/media 消费，MPV 接收应用自己的媒体端点。Range 初始化受到布局或验证器限制时可以转顺序准备；鉴权、密钥与存储失败不能盲目消耗第二个源预算。`markPrepared()` 只有在媒体字节准备成功后训练源偏好。

预取分为媒体准备和 MPV demux 候选，两者都不代表已分配第二个解码器。`PrefetchLane` 只有一个后台通道，下一推荐优先于下一集；暂停、后台、换账号、清晰度/方向/来源变化会撤销旧票据。当前 arm64 补丁保留健康的主 MediaCodec 实例，遵守编码参数和 Surface 兼容性；armv7/x86_64 不声明同一补丁能力。

所有 MPV 变更和事件归约在 Android 主线程执行；JNI 保留 `rocks.aston.hongguotv.MPVLib` 及其 17 个 native 方法 ABI。诊断只公开固定字段/枚举及有界实际值，不公开 URL、密钥、Cookie 或原生原始日志。`AppFailure` 的类型化网络原因、实际响应字节数与单层先前 Range 失败来自生产边界；缺值不补零、不按任意错误文本分类。`MediaRepository.diagnostics(mediaId)` 只读该媒体端点的状态，控制器按当前源接入快照。片尾与诊断的跨层规则见 [专门契约](../.trellis/spec/android/player-completion-and-diagnostics.md)。`PresentationReady` 是配置后的输出就绪门槛，不是光学首帧测量。

### 保留的设备结论

匹配 Hisense / `LASER_MICRO_3DTOF` / `mt9952` 的 C3 Pro 在自动模式使用 `vo=mediacodec_embed`、`hwdec=mediacodec`、`vd-lavc-software-fallback=no`。2026-11-29 的既有 Android 14 / JUOS `2.09.0.P1228` 实机对照显示：原始 1922×1080 HEVC 样本在直接显示 Surface 上正常，GPU 与 CPU 读取路径出现花屏。保留有效宽度/裁剪并按真实宽高比摆放 SurfaceView；不强改为 1920、不转码、不以绿帧或停顿探针触发 C3 自动软解。其他设备仍按其原有 GLES 输出策略运行。

该历史结果是输出策略的依据，不证明新 Compose APK 已在 C3 上通过。补帧/超分是现场视觉确认，未测量其数值；HDR、音画同步、连续切集和最终 APK 叠层仍需物理设备复验。[播放说明](native-playback.md) 汇总八份 baseline 文档的有效结论、单主实例依据、音频/预取/PixelCopy边界和当前源码归属；[native/mpv/README.md](../native/mpv/README.md) 保存当前策略，[MPV 源码与替换说明](mpv-library-source.md) 保存来源、补丁、许可、构建及重新链接路径。

## 持久化与直接升级

私有目录继续为 `files/hongguo-tv/`。本次不把已有账号、库和规则数据重新命名到另一套库：

| 原位置 | 当前读取/所有者 |
| --- | --- |
| `account.json` | `AccountDisk` / `NativeAccountRepository`；会话、注册设备、Cookie/token 和登录方式 |
| `library.json`、`accounts/<uid>/library.json` | `LibraryStore` / `LibraryCodec`；访客与账号分离、进度、收藏、点赞、云端隐藏状态和 outbox |
| `accounts/<uid>/notifications.json` | `NotificationStore`；提醒已读和追更/预约快照 |
| `watch-statistics/<owner-hash>.json` | `WatchStatisticsStore`；设备本地日期与时区/DST边界、批次去重、重置代次 |
| `search-history.json`、`phone-search.json` | 搜索历史；稳定手机搜索 token/端口 |
| SharedPreferences `playback` | 原设置 JSON、语言、侧栏、启动页、自动全屏、方向、区号、最近自动推荐等键 |
| SharedPreferences `hongguo_mpv_playback` | 解码模式、设备解码记忆；控制器和设置适配器共用原键 |
| `playback-profile/`、`playback-repair/`、`playback-custom-device.json` | 仅 rules 管理签名控制、active/previous、隔离摘要、开关与自定义设备 |

[AtomicJsonStore](../core/src/main/kotlin/rocks/aston/hongguotv/core/data/storage/AtomicJsonStore.kt) 对同目录建立共享单写锁：先变换并校验、写临时文件、同步、原子替换，再发布变化。错误或损坏文件不静默替换为空库。outbox 与对应本地记录在同一次文件事务中修改；云端拉取不完整不能删除本地未上传内容。

[LegacyDataMigration](../core/src/main/kotlin/rocks/aston/hongguotv/core/data/migration/LegacyDataMigration.kt) 校验原文件并调用 rules 的迁移适配器，最后记录 `native-migration.json`。缺失浏览器来源、数据损坏和偏好冲突保留 pending，不记为成功。已有有效 SharedPreferences 优先，重复启动不得覆盖迁移后的新选择。

旧 Chromium 的动态 `127.0.0.1`/`localhost` 来源仅由升级专用 [ChromiumPreferenceImporter](../core/src/main/kotlin/rocks/aston/hongguotv/core/data/migration/ChromiumPreferenceImporter.kt) 读取：没有旧应用 bundle、没有可见 WebView UI、禁止网络/file/content访问。白名单只有 `hongguo.account.phoneCountryCode`、`hongguo.lastAutoRecommendationSeries` 和 `hongguo-notification-seen:<uid>`。跨来源通知已展示集合做并集；冲突标量不猜测当前值，保留各来源导出与 pending。此组件用于同包升级兼容，不承载业务页面。

仅含 `WEB_STORAGE_CONFLICT` 的标量冲突由 [MigrationPresentation](../app/src/main/kotlin/rocks/aston/hongguotv/MigrationPresentation.kt) 保留真实 pending，但不弹出要求用户理解浏览器来源的启动技术提示；严重读取/校验等可操作失败仍显示重试。正常区号选择或成功自动推荐将原生设置写入 `playback.phoneCountryCode` / `playback.lastAutoRecommendationSeries` 后，AppContainer 在已就绪且迁移未完成时后台重跑迁移，按原生有效值收敛，不随意选某个旧来源或篡改原始导出。

API34 TV模拟器已实际完成正式同包同签 `154 → 155` 覆盖安装，UID与firstInstallTime保持。首次迁移的旧13个durable文件逐字节保持；两个未激活合成账号的6文件及两份签名profile在修复后的最终快照中仍一致，5个origin归档保持。首次快照曾有 `PROFILE_STATE_REJECTED` 和标量冲突；修复Android验签并正常进入Home播放、写入新的最近自动推荐偏好后，最终 `native-fixed-migration` 快照的marker为 `complete=true`、`pending=[]`、16 stores。首轮失败与最终收敛分别留证，未改原导出或强制填写完成标记；比较范围见 [升级探针](../.trellis/tasks/12-06-android-tv-native/research/upgrade-probe.md) 与 [中央验收](native-validation.md)。这是本次访客/离线合成账号与现有数据的兼容证据，不证明真实登录凭据、云端同步或所有中断恢复路径。

两项仅Android上暴露的问题已经修复并实测：平台JCA没有Ed25519提供者导致旧签名profile被拒绝，现由Bouncy Castle轻量验签直接验证相同原始字节和固定公钥，保留全部信任约束；搜索历史使用的 `(?U)` 正则不兼容，现改为可移植Unicode空白表达式，旧两词已在实际搜索页恢复。对应 [规则Android测试](../core/src/androidTest/kotlin/rocks/aston/hongguotv/core/rules/RuleTrustAndroidTest.kt) 与 [搜索历史Android测试](../core/src/androidTest/kotlin/rocks/aston/hongguotv/core/data/settings/NativeSettingsRepositoryTest.kt) 共新增4项并通过。

## 仍然存在的 JS 与本地 HTTP

动态播放修复必须可随签名规则更新，因此保留 Rhino 的受限 JS 环境与锁定的 Buffer 兼容实现；Kotlin 是默认业务/播放源实现，JS 只承担必要动态修复。规则源中的 `network-diagnostic.js` 随规则构建，用于保留固定安全网络原因，不是恢复旧 UI 或 Node 业务服务。宿主仅提供 hash、cipher、random、gzip、gunzip、HTTP 六类能力，阻断 Java 类访问，限制输入/输出、HTTP范围与次数，使用真实解释器指令中断。Rhino 共用 JVM 堆，不能声称有单独的硬内存配额。

本地服务仅有两个具体消费者：libmpv 使用回环媒体 Range 端点，手机浏览器使用 LAN 输入/可收藏搜索页面。它们均由 Kotlin 实现，不是旧 Go 业务 HTTP API 的长期代理；外部手机页面的 JS 不用于电视应用界面。

## 证据边界与维护入口

各轮 JVM、Android、lint、安装升级和图形环境的实际命令、结果与日志统一见 [验收记录](native-validation.md)。本轮 UI、评论分页、EOF 和诊断契约的测试清单不代表已经执行；新增修复必须绑定实际运行结果，不沿用较早包的通过数。

第33轮手动开启的真实只读smoke为1项通过、17.148秒，15次domain读取全部必需检查通过：推荐、分类、搜索/建议/发现、榜单、雷达、新剧/日历、三类续页、两份详情和演员作品。演员作品真实返回83项并严格核对演员身份、姓名与非空作品；本轮默认榜单没有演员selector，相关选择器路径记为不适用，详情cast仍为0样本。候选输入不替代真实网络响应验证；15次调用也不是底层HTTP请求总数。安全报告位于 `/Users/saki/Downloads/hongguo-tv-reference/native-live-final-thirty-third.json`，方法与边界见 [接口清单](native-api-migration.md#真实只读验证)。

计数、五角星收藏、原 TV 各页结构、自动续页、焦点/Back 与弹层使用 [统一 UI 矩阵](../.trellis/tasks/12-06-android-tv-native/research/ui-tab-acceptance-matrix.md) 分项记录。单张播放截图、媒体下载或受控 UI 回归不代表所有 tab、真实账号写入和物理设备等价通过。

旧 Emulator `36.5.10` 的文字丢失/Skia失败与新 `37.3.10` + API34 + KosmicKrisp 的文字、视频、时间和 EGL 观察分别保存在 [图形环境记录](android-tv-emulator-graphics.md)。旧跨平台实现等1079个tracked文件的删除与保留来源见 [裁剪记录](native-pruning.md)。最终提交、干净检出、正式APK/对应源码包摘要和清理状态以 [构建说明](native-build.md) 与中央验收为准；真实账号写入、全部 UI、物理 C3 及完整 Linux libmpv 重编译须保留各自证据边界。

新改动首先遵循 [Android 契约](../.trellis/spec/android/index.md)。可执行入口包括模块 JVM/Android 测试、`native/mpv/tests/run_tests.py`、构建脚本与 APK 校验器；最终交付应以与最终 APK/源码摘要绑定的验收记录为准。
