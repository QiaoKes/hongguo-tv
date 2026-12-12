# 原生接口与业务实现迁移清单

本清单将 `v2@dbe3517` 的 Go/JS 能力映射到当前 Kotlin 实现。表中的旧 `.go` 文件默认位于该提交的 `core/cmd/hongguotv/`，旧页面控制器位于 `core/cmd/hongguotv/ui/`，`internal/jsresolver` 与 `internal/jsupdate` 分别指 `core/internal/jsresolver/` 与 `core/internal/jsupdate/`。裁剪后用 `git show dbe3517:<完整路径>` 查阅；这些带 baseline 的历史路径不是重构后运行/构建依赖。表中“保留协议”表示客户端实现已替换，未宣称采用新的官方 API。实际端点、签名、鉴权、游标和错误语义仍由各适配器负责。

上述是源码基线。旧TV生产APK `0.2.204` 的实际 `/status` 返回Go构建版本 `0.2.204-4838f86a358f9c75002a6003d229b14f8c28d8a7`，不能把该APK内嵌构建提交与源码检出的 `dbe3517` 混为一谈；下列官方手机APK又是独立的协议参考。

## 参考版本与协议身份

2026-12-06 核验的用户参考为 `com.phoenix.read 7.4.5.32 (74532)`，路径 `/Users/saki/Downloads/红果免费短剧.apk.1`，SHA-256 `22c1dc79c465794b9f53a75076195dd3ec1dec307847ed9032d72a95656f3cf6`。

由官方网页下载链取得并验证了更新的 `7.4.7.32 (74732)`，外部路径 `/Users/saki/Downloads/hongguo-tv-reference/com.phoenix.read-official-candidate.apk`，SHA-256 `1f593cac3bb4f81067efb023c0d72b57026214ba6991a3b2d5fe23daf26d1011`。两者签名证书 SHA-256 同为 `1fe01f1425c72dc1cd158e05cb696cb9fc17259a70f9d233fc48e8e42e6510ec`。74732 是该次可获取、可验证的更新官方渠道版本，不是所有渠道全局最新的断言；定向 JADX 证据见 [参考核验](../.trellis/tasks/12-06-android-tv-native/research/reference-app.md)。APK、反编译源码和原始请求不进入仓库。

74732 的重试和榜单选择/展示实现用于交叉核对业务。没有把所有请求版本改成 74732：普通已验证请求继续使用 73532，相关季有独立 72232 profile，播放 V5/单集/注册与网站扫码身份分别维护。官方手机 UI 不作为电视布局基准，也不恢复电视已移除的页面。

## 共同网络契约

| 原实现 | 当前实现 | 保留约束 |
| --- | --- | --- |
| `passport_sign.go`、`passport_international.go`、`passport_device.go` | [PassportSigner](../core/src/main/kotlin/rocks/aston/hongguotv/core/network/PassportSigner.kt)、`PassportPrimitives`、`PassportDeviceCrypto`、`PlaybackSignatures` / `MobileV5Signatures` | 对实际编码后的 query、JSON/form/gzip body 字节签名；时间戳/随机输入可注入以验证固定向量；国际手机号使用其独立签名分支 |
| `passport_client.go` | [SignedApiClient](../core/src/main/kotlin/rocks/aston/hongguotv/core/network/SignedApiClient.kt)、[HongguoApi](../core/src/main/kotlin/rocks/aston/hongguotv/core/network/HongguoApi.kt) | 无共享 CookieJar、无自动跳转/写入重试；账号端点通常 4 MiB，指定列表端点才为 16 MiB；Content-Type 同时匹配 OkHttp RequestBody 与头字段 |
| `lists.go` 等各端点 | [CatalogRequests](../core/src/main/kotlin/rocks/aston/hongguotv/core/data/catalog/CatalogRequests.kt) 与私有映射 | 调用前/提交前核对 RequestContext；只把当前会话响应 Cookie/token 提交给当前账号；临时匿名、注册设备公共读取和已登录读取不共用凭证 |
| UI 的本地 `/api/...` 调用 | [model 仓库契约](../core/src/main/kotlin/rocks/aston/hongguotv/core/model/) → ViewModel | 不保留 Go 业务 HTTP 作为内部代理；大整数 ID 保持字符串，毫秒/秒只在明确边界转换 |

账号默认 host 为 `api5-normal-lq.fqnovel.com`，分类/目录等公共请求按既有策略使用 `api5-normal-sinfonlineb.fqnovel.com`；注册独立为 `log.snssdk.com`。网站公开读取不携带账号 token/cookies 或移动签名。错误区分 HTTP、超时、TLS、连接、业务、鉴权、限流、签名和数据格式；`Retry-After` 被映射为重试信息。空响应/非法 JSON 不当成功，领域适配器核对各自必须存在的成功码/字段。协程取消不转为业务失败。

固定向量与隔离回归位于 [network 测试](../core/src/test/kotlin/rocks/aston/hongguotv/core/network/) 和 [network fixtures](../core/src/test/resources/network/)。这些验证签名字节与客户端策略，不证明服务器接受任意账号或新端点。

## 目录、发现、详情

以下主体实现为 [NativeCatalogRepository](../core/src/main/kotlin/rocks/aston/hongguotv/core/data/catalog/NativeCatalogRepository.kt)、[NativeSeriesRepository / NativeActorRepository](../core/src/main/kotlin/rocks/aston/hongguotv/core/data/catalog/NativeSeriesRepository.kt)、[RadarRepository](../core/src/main/kotlin/rocks/aston/hongguotv/core/data/catalog/RadarRepository.kt)。均保留协议，重新设计内部 Kotlin 契约。

| 能力 / 旧源码 | 上游方法与路径 | 默认、字段与分页契约 | 当前契约 / 主要回归 |
| --- | --- | --- | --- |
| 分类 / `hongguo_client.go` | POST `/reading/distribution/category/landpage/v/` | 临时未注册身份、无账号凭证；limit15；默认 short_play / hot_score，新剧路径 online_time；显式空筛选为“全部”；初页请求 selector；保留 offset/session/shown IDs 和完结状态选项 | `CatalogRepository.categories`；`CatalogProtocolTest`、`CatalogMappingTest` |
| 推荐 / `lists.go` | GET `/reading/bookapi/bookmall/tab/v`、`.../cell/change/v` | 频道16/39/36/45；默认频道固定 cell/plan，其他频道从 tab 获取；保留 session/cell/plan、过滤过的已见 ID 与服务端 offset；45的登录门槛留在业务入口 | `recommendations`；`CatalogProtocolTest`、`HomeViewModelTest` |
| App 搜索 / `lists.go` | GET `/reading/bookapi/search/tab/v` | plan4、correct=true、count20、tab11；offset/search_id/passback 绑定账号与关键词；识别嵌套/Lynx数据和有效可播放条目 | `search` + `SearchApp` 游标；`CatalogProtocolTest`、`CatalogMappingTest` |
| 官网搜索后备 / `search_web.go` | GET `/api/search/result` | 仅首次 App 请求失败时切官网；后续来源固定；query/page 页数不是可见卡片数；无账号凭证；403验证挑战不伪装空结果，网络/5xx才有限重试 | `search` + `SearchWeb` 游标；`CatalogProtocolTest` |
| 建议、搜索发现 / `hongguo_client.go`、`search_discovery.go`、`search_history.go` | 网站 GET `/incent_resource/suggestion`；App GET `/reading/bookapi/plan/v1/` | 建议 count10，区分演员/关键词/直达短剧；发现 scene10/from search_input_page，公共注册设备读取仅按需携带 install cookie，不发送账号 token/搜索历史；历史仍本地维护 | `suggestions`、`searchDiscovery`、`SettingsRepository`；`CatalogMappingTest`、`SearchViewModelTest` |
| 榜单 / `lists.go` | GET `/reading/bookapi/bookmall/cell/change/v` | 初始tab26/续页18、limit20、gender2；rank/subrank、panel/background分离；服务端 is_selected 决定初始选择；换背景清旧panel；展示 RecommendText，演员card身份不能送播放 | `ranks`；`CatalogProtocolTest`、`DiscoveryStateTest`、`DiscoveryViewModelTest` |
| 雷达 / `radar.go` | 公共源 `ranks_latest.json`、`growth_latest.json` | 与官方榜单独立；排名/增长各自缓存与过期状态，单路失败保留上次有效值；无账号鉴权，不把失败源清空为成功空表 | `radar`；`RadarCacheTest` |
| 新剧 / `lists.go` | GET `/reading/bookapi/bookmall/cell/change/v1/` | cell7431550523368554558、firstonlinetime_new、limit20、默认gender2；offset/session；保留新剧/日历副模式及深页返回 | `newSeries`；`CatalogProtocolTest`、`DiscoveryViewModelTest` |
| 日历 / `lists.go` | GET `/reading/user/subscribe/list/v1/` | tab5/style2/panel6、gender_type2、need_calendar_schema=true；可选YYYYMMDD日期；首请求**不发送**subscribe_offset；offset与subscribe_offset独立，保留schema/总数 | `calendar` + `Subscription`；`CatalogProtocolTest`、`DiscoveryViewModelTest` |
| 剧集详情 / `series_directory.go`、`hongguo_client.go` | 官网 `/detail?series_id=...`；POST `/novel/player/multi_video_detail/preload/v1` | web元数据可补充，但完整、校验过的目录决定VID和顺序；公共未注册一次身份；有界api3 hedge；响应剧集ID不符失败；锁定/预告不可变可播放集 | `SeriesRepository.detail`；`CatalogProtocolTest`、`CatalogMappingTest`、`DetailIntentTest` |
| 创作者合集 / `creator_album.go` | POST `/novel/player/album_detail/v1/` | content_type1003的合集与上传视频ID分离，播放映射到上传1001，保留真实集号/所属身份 | `SeriesDetail` / `Episode.playbackSeriesId`；`CatalogMappingTest`、`CatalogProtocolTest` |
| 选季、跨季 / `series_seasons.go`、`related_seasons.go`、`seasons.go` | GET `/reading/bookapi/plan/v` 和 `/reading/bookapi/plan/v:version/` | 主selector与related来源显式区分；related使用72232公共无token/cookies；相关季须双向确认；自动继续只接受已确认相邻下一季，季号缺口/冲突不跳过；未上线保留预约而不播放预告 | `seasons`、`nextSeason`、`continuation`；`SeasonContinuationTest` |
| 演员作品 / `hongguo_client.go` | 官网 GET `/character/<actorId>` | 校验路由数据演员ID；保留剧集字段；当前端点返回整份作品列表，不伪造下一页 | `ActorRepository.works`；`CatalogProtocolTest`、`DetailViewModelTest` |

领域游标定义见 [Foundation.kt](../core/src/main/kotlin/rocks/aston/hongguotv/core/model/Foundation.kt)。详情、演员弹层与播放保留来源焦点；页面返回不会把 Radar/Calendar 或 Likes/Reservations 强制切回各自入口模式。详情“恢复现有面板”和“新开同剧”是不同操作，账号切换清除旧面板缓存。

官网详情同时提取实际演员、评价和相关推荐：读取初始 `detail_page` 字段，必要时解析已知 `mergeLoaderData` 数据属性中的 JSON，不执行远端脚本。补齐播放目录时保留 `SeriesDetail.related` 等详情字段；播放器在打开该源时捕获 `related` 供片尾使用，不改调通用推荐端点。`seriesStatus`、待上线/可播放、追更等元数据仍按真实响应传递，缺失不推断为已完结或可写入。

页面近尾与 DPAD 边界自动续页，不新增“加载更多”操作；等待时保留稳定锚点，追加后只在原焦点仍有效时移到对应新增行/列。目录连续三页无新增有效身份停止；失败暂停自动请求并保留重试。当前计数、筛选摘要、日期及其他实际业务内容不因去除冗余说明而删除。具体契约见 [分页与滚动](../.trellis/spec/android/paging-and-scroll.md)。

### 真实只读验证

第33轮在API34 TV模拟器手动运行 [NativeCatalogReadSmokeTest](../app/src/androidTest/kotlin/rocks/aston/hongguotv/NativeCatalogReadSmokeTest.kt)，使用真实AppContainer和Kotlin仓库、独立数据目录，只有显式 `liveReads=true` 才发起读取。实际结果为1项通过、17.148秒、15次domain调用；这不是底层HTTP次数，也不包含登录和业务写入。安全报告为 `/Users/saki/Downloads/hongguo-tv-reference/native-live-final-thirty-third.json`，脱敏方法与各轮背景见 [真实读取记录](../.trellis/tasks/12-06-android-tv-native/research/live-read-validation.md)。

| 实际读取范围 | 第33轮结果与边界 |
| --- | --- |
| 推荐、分类、搜索、建议、搜索发现、默认榜单、四路雷达与增长、新剧、日历 | 必需结构/身份/默认查询检查通过；推荐、分类、搜索继续使用本轮返回游标读取下一页并通过 |
| 两份剧集详情 | 目录分别1000/655集，校验剧集身份、唯一集号与实际播放VID；每份相关作品16项；演员列表均为0，未覆盖动态cast发现路径 |
| 演员作品 | 真实响应83项，演员ID与请求一致、姓名和作品非空；卡片metadata hint统计为numeric0/opaque249，不把这些hint当播放目录VID |
| 演员榜选择器 | 当前服务端默认榜单没有对应父子selector，记录 `NOT_APPLICABLE:NO_SELECTOR_EXPLICIT_CANDIDATE`，不能标该路径通过 |

本轮演员作品由显式候选输入进入真实端点，报告保留 `source=explicit_candidate`。候选只提供待校验入口，未替代网络响应、伪造selector或跳过演员身份检查；源码没有固定演员业务ID，文档不公开候选值。若本轮服务端实际返回演员selector，测试只用该树返回的父子ID；真实演员榜请求失败也不能被其他入口的作品成功掩盖。卡片可选 `videoId/videoIds` 允许有界、非空且无控制字符的opaque metadata hint；实际详情播放VID继续使用严格非零数字ID校验。此前把hint当播放VID的验收错误已修正，未放宽播放目录契约。

## 账号、库与手机输入

| 能力 / 旧源码 | 当前实现与协议 | 保留的成功、分页和取消语义 | 回归入口 |
| --- | --- | --- | --- |
| 设备注册 / `passport_device.go` | `HongguoApi.registerDevice`、`PassportDeviceCrypto` → POST `/service/2/device_register/` | TTEncrypt V5、gzip/签名字节、注册与账号身份分离；合法大整数 did/iid，不把注册失败当登录成功 | `PassportPrimitivesTest`、`NetworkCryptoTest` |
| 手机号/SMS/App码/MFA / `account.go`、`passport_client.go`、`account_phone.go` | [NativeAccountRepository](../core/src/main/kotlin/rocks/aston/hongguotv/core/data/account/NativeAccountRepository.kt)、`AccountPhones` / `AccountProtocol` → send_code/v1、sms_login、upsms/verify | E.164/区号规范化，表单XOR编码和国际签名；App码可在没有成功SMS尝试时使用当前手机号；MFA有独立过期/取消；迟到响应不复活已取消表单 | `AccountProtocolWireTest`、`NativeAccountRepositoryTest`、`AccountPhonesTest`、`AccountViewModelTest` |
| 官方网站扫码登录 / `account_scan.go` | `QrProtocol`、`QrWebSession` → get_qrcode、check_qrconnect、account/info/v2 | aid513755 / JS SDK3.4.10；独立有域/路径约束的Cookie会话；核对跳转origin、PNG、过期及正常账号会话提交；取消/后台停止轮询 | `QrProtocolTest`、`QrAccountRepositoryTest` |
| 历史/收藏/进度 / `library.go`、`cloud.go` | [LibraryStore](../core/src/main/kotlin/rocks/aston/hongguotv/core/data/library/LibraryStore.kt)、[LibraryRemote](../core/src/main/kotlin/rocks/aston/hongguotv/core/data/library/LibraryRemote.kt)、`NativeLibraryRepository` | 旧guest/accounts路径与schema；读全量历史、服务端next_offset或端点特定+500；收藏成员与元数据独立；进度边界秒↔毫秒；原子本地提交/outbox/删除隐藏记录；部分拉取不清本地，自己的同步超时记录失败后继续周期重试 | `LibraryStoreTest`、`LibraryRemoteTest`、`LibrarySyncLifecycleTest`、`HistoryRemovalEventTest` |
| 视频点赞 / `video_likes.go` | POST `/novel/articleapi/do_action/v1/`；GET `/reading/ugc/action/mget/v` | object_type6/category1，action3/4，当前VID不是剧集首集；pull action_type3及types6/15/10；接受原有幂等101045/101046；上游确认后落本地 | `LibraryRemoteTest`、`CatalogProtocolTest` |
| 追更/预约 / `follow.go`、`lists.go` | subscribe/list/v1的tab14和tab13；follow使用subscribe/delete/v，预约使用gzip uncover_subscribe/v | 追更用opaque cursor；预约初页省session、subscribe_offset0、online按模式，保留快照session；合法空页只要游标前进可继续，非空缺offset才允许+20；写入先获得服务端确认 | `LibraryRemoteTest`、`LibraryViewModelTest` |
| 通知与统计 / `notifications.go`、`watch_statistics.go` | `NotificationStore`、`WatchStatisticsStore`、`WatchAccumulator` | 首次拉取建立快照；失败保留原快照；已读与弹窗已展示独立；统计以设备本地日历分日、单调时钟计时、批次与reset代次去重，播放器显示钟另用北京时间 | `WatchStatisticsStoreTest`、`WatchSummaryTest`、`PlayerViewModelTest` |
| LAN 数字/文本输入、手机找剧 / `number_input.go`、`phone_search.go` | [NativePhoneInputRepository](../core/src/main/kotlin/rocks/aston/hongguotv/core/data/input/NativePhoneInputRepository.kt)、`LanInputServer`、`CompanionPages` | 固定可收藏token/端口与短前台租约分离；nonce、Host/Origin/Sec-Fetch和表单身份校验；后台/弹层/换账号/换表单撤销，迟到输入不进入新页面；外部手机页面可有JS，电视无浏览器业务UI | `NativePhoneInputRepositoryTest`、`SearchViewModelTest`、`AccountViewModelTest` |

云端历史、书架与进度仍使用 `read_history/list/v`、`bookshelf/video/list/v`、`bookshelf/video/update/v`、`read_progress/get/v`、历史更新和 `read_progress/upload/v` 的原协议；不是单个新“同步API”。本地60条展示窗口不限制磁盘已有条目总数。管理、筛选和返回恢复对已加载窗口与游标操作，不只重新加载第一页。

升级读取不把多浏览器来源的冲突标量任选其一或标记迁移完成：保留源导出及pending，只有 `WEB_STORAGE_CONFLICT` 时不显示启动技术弹窗；正常区号/自动推荐操作形成原生设置后后台重跑迁移，其他严重读取/校验失败仍提示。本次已实际同包同签覆盖 `154 → 155`，保留UID/firstInstallTime及旧13个durable文件；最终快照中的未激活账号6文件、签名profile2文件和5个origin归档保持，正常Home播放形成新原生偏好后marker收敛为 `complete=true/pending=[]`、16 stores。具体比较范围见 [持久化与直接升级](native-architecture.md#持久化与直接升级) 与 [升级探针](../.trellis/tasks/12-06-android-tv-native/research/upgrade-probe.md)。这是已列存储与访客路径的兼容实测，真实认证、云端读写和手机书签实际提交仍须分别验收。

## 互动、播放与动态规则

两个模型接口允许在原有路径前缀内选择 v1 至 v99，保持各自结尾斜杠约定和域名限制。默认配置仍为 v1。旧客户端只接受 v1，发布新路径前需核实上游接口和客户端兼容性。规则支持受限的主机列表、请求参数、请求体模板和字段映射，新增执行逻辑需要升级客户端。

| 能力 / 旧源码 | 当前实现 / 协议 | 等价约束与回归 |
| --- | --- | --- |
| 当前集互动 / `engagement.go` | [NativeEngagementRepository](../core/src/main/kotlin/rocks/aston/hongguotv/core/data/catalog/NativeEngagementRepository.kt)；preload / album_detail | 校验剧集与当前VID；缺少评论数才补读列表，显式零不覆盖；合集统计与上传视频互动身份分离；`CatalogMappingTest`、`CatalogProtocolTest` |
| 评论/回复/弹幕 / `discussion.go`、`player_actions.go` | GET comment/list/&lt;vid&gt;/v1；POST reply/list/&lt;id&gt;/v1；comment/add、reply/add、do_action、del | 评论type4/source4/channel18/count20，回复source504/count10，弹幕type20/source601/channel1000/count90和毫秒窗口；评论单请求、回复按父ID独立请求/游标及展开状态；近尾自动续页，失败暂停自动续页并显式重试，同游标或连续三页无新增ID终止；评论500/弹幕100 Unicode字符；发布需返回ID，含糊结果不自动重试；`CatalogProtocolTest`、`PlayerDiscussionPaginationTest`、`PlayerViewModelTest` |
| 播放模型与后备源 / `minireel_source_sequence.go`、`minireel_mobile_v5.go`、`internal/jsresolver` | [NativePlaybackResolver](../core/src/main/kotlin/rocks/aston/hongguotv/core/rules/NativePlaybackResolver.kt)、`NativePlaybackProviders`、`PlaybackProfile` | 匿名独立身份；Profile/TAB/MULTI/SINGLE/自定义链保持有界预算；媒体失败反馈决定是否继续；只有真实字节准备成功训练偏好；`ProviderSequenceTest`、`ProviderModelTest`、`PlaybackSignaturesTest` |
| EOF续播/确认/相关推荐 / 原TV `app.js`、`end-recommendations.js` | `PlayerViewModel`、`PlayerEndRecommendations`、`PlayerEndPromptDialog`；复用 `continuation`、`setReservation`、`setFollow` 与当前 `SeriesDetail.related` | 下集/已确认可播相邻季优先；按资格执行预约→追更→related，确认默认取消且要求上游确认；源/账号/代次及实际封面/焦点就绪控制唯一30秒倒计时，取消不重启，fallback仅手动；`PlayerEndRecommendationTest`、`PlayerEndPromptTest` |
| 缓存/Range/解密 / `media_cache_lease_unix.go`、`minireel_range.go`、`minireel.go` | [NativeMediaRepository](../core/src/main/kotlin/rocks/aston/hongguotv/core/media/NativeMediaRepository.kt)、`RangeSource`、`CencMp4` | 内容键、ETag/长度、偏移、备用URL、取消/共享租约；回环HTTP仅接受媒体token，不接上游URL/任意文件；保留字节级Go golden fixtures；`CencMp4Test`、`RangeSourceTest`、`MediaTransportTest`、`NativeMediaRepositoryTest` |
| 当前媒体诊断 / `playback_diagnostics.go`、`playback-diagnostics.js` | `MediaRepository.diagnostics(mediaId)`、`PlayerDiagnosticGuidance`；仅本机状态与当前类型化失败 | 精确ID读取缓存/长度/模式/准备时长及实际loopback HTTP，未知/已释放ID为null；`networkReason/responseBytes/precedingRangeFailure` 保留安全生产事实，缺值不补零、不按错误原文分类，不发新请求；`LocalMediaDiagnosticTest`、`PlayerDiagnosticGuidanceTest` |
| 播放配置 | [PlaybackProfile](../core/src/main/kotlin/rocks/aston/hongguotv/core/rules/PlaybackProfile.kt) | 解析白名单字段和模板，拒绝未知操作与不受信任的来源 |
| 规则签名/更新/回滚 / `internal/jsupdate` 等 | [SignedRuleVerifier](../core/src/main/kotlin/rocks/aston/hongguotv/core/rules/SignedRuleVerifier.kt)、`RuleArtifactManager`、`NativeRuleUpdateRepository` | canonical payload、Ed25519、product/protocol/hostAPI/大小/摘要/来源/有效期；递增控制高水位、同版本内容冲突拒绝、active/previous隔离回滚、坏摘要隔离；导入原规则目录不接受未验签缓存；`RuleTrustTest`、`RuleMigrationTest`、`RulePublicationTest` |

维护 [profile.json](../core/src/main/assets/rules/profile.json) 时保持 schema 兼容。原生客户端支持约束内的服务器列表、请求参数、字段模板和响应处理所需的协议数据。新增算法或超出当前解析器的结构需要发布新版 APK。旧 JS 修复包不再参与解析。

[手动发布工作流](../.github/workflows/resolver-rules.yml) 调用 [Python 发布工具](../scripts/publish_playback_rules.py) 的 prepare、sign、verify。先由 Kotlin 生产解析器验证候选文件，再签名并检查历史控制版本。发布目标为 resolver-profile 频道。客户端启动后后台检查，保留手动检查、验签、上一版本回退和内置默认配置。禁止将私钥放进 APK 或仓库。

上述 EOF 与诊断方法的身份、缺值和取消边界见 [片尾与当前源诊断契约](../.trellis/spec/android/player-completion-and-diagnostics.md)。表中的测试名称是回归入口，不宣称本轮已运行或通过。

实际Android升级曾因平台JCA缺少Ed25519抛出 `NoSuchAlgorithmException`，导致有效旧profile未恢复。`SignedRuleVerifier` 现使用Bouncy Castle轻量API对原始canonical字节和原固定公钥验签，不依赖平台provider，也不修改product/protocol/大小/来源/版本/摘要等信任条件。[RuleTrustAndroidTest](../core/src/androidTest/kotlin/rocks/aston/hongguotv/core/rules/RuleTrustAndroidTest.kt) 的独立签名/篡改拒绝及旧签名状态恢复两项已通过；实际升级最终两份原签名profile字节保持。在线更新、隔离与回滚的完整真实网络流程仍待验收。

## 应用更新、导出和公告

旧 Android 更新桥替换为 [NativeAppUpdateRepository](../feature/src/main/kotlin/rocks/aston/hongguotv/feature/settings/platform/NativeAppUpdateRepository.kt)、[NativeUpdatePolicy](../feature/src/main/kotlin/rocks/aston/hongguotv/feature/settings/platform/UpdatePolicy.kt) 和 [NativeApkExporter](../feature/src/main/kotlin/rocks/aston/hongguotv/feature/settings/platform/NativeApkExporter.kt)。保留公开 `update-mpv.json` schema1、variant=mpv、正式包名、限定发行URL、minSdk/版本/大小/SHA256。下载后通过 PackageManager 核对包名、递增版本和已安装签名；授权返回和安装receiver还要匹配同一候选target，不复活失效包。

SAF导出只使用用户选择的content URI，拷贝后再验大小/摘要，报告provider实际文件名；校验、写入或取消失败删除这次新文档。权限不足进入系统未知来源授权，安装使用系统installer/PackageInstaller流程。`UpdatePolicyTest` 覆盖纯策略；`NativeAppUpdateRepositoryTest` 的6项真实Android包元数据/MediaStore导出与状态栅栏测试已通过。独立正式同签154→155覆盖安装也已执行，但尚未完成最终发行候选从检查、下载、系统授权、安装返回的整条产品流程。

公告由 `NativeAnnouncementRepository` 读取原公开 `announcements.json`，保留平台/版本/时间过滤、已读与声明动作；源失败留最后有效快照。应用许可证由实际依赖索引加载全文，来源和待核验的继承表情授权见 [许可证审计](../licenses/README.md)。

## 验证分层与待核验项

| 证据层 | 本清单可以支持的结论 | 不能据此推出 |
| --- | --- | --- |
| 原 Go/JS 与 74532/74732 定向静态证据 | 保留功能、字段和官方实现参考；旧live审计仅证明旧客户端当时能读 | Kotlin当前所有端点均已在线通过 |
| JVM固定向量、MockWebServer、本地存储、Go媒体golden及状态机回归 | 对应签名字节、映射、分页、异常、取消和提交语义；实际轮次/计数/结果见统一验收记录 | 所有用户账号登录/云端写入、真机画质已通过 |
| Android仪器与受控UI | 按真实Route、焦点、像素与系统行为记录执行；本轮新增评论分页、EOF、诊断和短屏场景须分别绑定实际日志 | 测试源码存在、替身通过即代表完整媒体、云端交互、所有系统安装或物理TV场景通过 |
| 第33轮真实只读 | 手动开启smoke实际1项/17.148秒通过，15次domain读取全部必需检查通过，演员作品83项；动态cast为0样本，演员selector路径不适用 | 所有筛选/来源/账号端点、任何写入或所有演员发现入口通过 |
| 实际覆盖升级与播放观察 | 同签154→155的UID/首次安装时间/已列原数据保持，正常业务后的marker完整；37.3.10/KosmicKrisp可见文字、视频与时间；计数和收藏图标有安装APK截图 | 真实登录持续有效、完整UI等量，或C3补帧/超分及硬解性能通过 |

截至 2026-12-07，旧Emulator36.5.10的两种图形环境与新37.3.10的文字/视频/EGL环境记录分别保存在 [图形环境记录](android-tv-emulator-graphics.md)。旧跨平台实现等1079个tracked文件已删除；最新测试、逐tab UI、最终干净检出、正式APK/对应源码摘要及清理状态统一由 [验收记录](native-validation.md) 确认。SMS/扫码/上行MFA、账号云端读写、评论/弹幕发布、订阅、规则在线更新/回滚、完整更新安装/导出、物理C3及完整Linux libmpv重编译各需自己的实测；未取得环境/凭证/证据的项目保留未验证。测试文件、只读端点和合成离线存储不能代替其余实测。
