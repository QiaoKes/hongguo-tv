# 同签覆盖升级验收方案

日期：2026-12-07。研究基准为 `v2@dbe3517` 的 Android/Go/JS 与当前原生 Kotlin 工作树。本文件是主会话执行指南，**不是已完成的设备验收记录**。本子任务没有运行 Gradle、ADB、MCP 或修改产品代码；最终命令、截图、摘要与结果由主会话另行记录。

## 范围与证据边界

目标是在本次任务创建的 API 34 TV AVD 上，对已安装的 `rocks.aston.hongguotv.mpv` 0.2.204 / versionCode 154 做同包、同证书、较大 versionCode 的直接覆盖安装。保持 `firstInstallTime`、Linux UID 和应用私有数据，不能通过卸载、`pm clear`、wipe-data 或清 Chromium 数据绕过迁移。

最小方案优先让**旧包自己的真实读写路径**产生 guest 历史、收藏、搜索、观看统计、设置、手机书签和浏览器偏好。没有真实账号凭据时，用独立的未激活账号目录验证保留、多命名空间及离线 outbox 格式，明确标为合成样本。合成 profile/cookie 能证明本地恢复，不能证明远端仍认可登录、云同步、SMS、MFA 或 QR 登录成功。

原生 `.debug` 是另一个包，不能代替这个门禁。原生 core 的 `ChromiumPreferenceImporterTest` 已验证单个已知 origin 的 reader，但其注释也明确 origin discovery 是另一个升级门禁。

## 真实位置与新旧契约

生产包私有根为 `/data/user/0/rocks.aston.hongguotv.mpv/`（`/data/data/...` 通常是同一位置）。旧 `CoreService.java:109` 和新 `AppContainer.kt` 都以 `files/hongguo-tv/` 为持久化根，沿用这些文件而不搬迁成另一套数据库。

| 位置 | 旧读写者 | 新读写者与验收不变量 |
| --- | --- | --- |
| `files/hongguo-tv/account.json` | `account.go:newAccountManager/saveDisk`；`passport_client.go:accountSession` | `AccountDisk.read/json`、`NativeAccountRepository.initialize`；version 1，device/install/cdid/clientudid/openudid/created、cookies、token、profile、login_method 保留。无 profile 仍是 guest。已有完整 device 时 initialize 不应无故重写文件。正常首次注册或服务器响应可更新 session，比较时需与迁移恢复分开。 |
| `library.json` | `library.go:newLibraryStore/apply` | `LibraryCodec`、`LibraryStore`；guest owner 是空串；ID 始终字符串；`position`/`duration` 在盘上为**秒**，Kotlin 边界为**毫秒**；其余时间戳是 epoch 毫秒。`1.001` 秒应成为 `1001` 毫秒。 |
| `accounts/<uid>/library.json` | `account.go:accountLibrary`、`cloud.go` | 保留所有有效数字 UID 目录，`owner_id` 匹配目录；entries、cloud.sequence、pending、hidden、guest_history、last_sync 均保留。不能仅迁当前账号。 |
| `accounts/<uid>/notifications.json` | `notifications.go:readNotificationState` | `NotificationStore`；read 标记与 Chromium 中 popup seen 是不同状态，不可互相替代；follow/reservation snapshots 和 items 保留。 |
| `search-history.json` | `search_history.go` | `NativeSettingsRepository`；设备级最近搜索，最多 10 条，规范化去重及顺序一致，不归属某个账号。 |
| `watch-statistics/<hash>.json` | `watch_statistics.go` | `WatchStatisticsStore`；hash 是 owner UTF-8 的 SHA-256 前 16 字节小写 hex。guest 空串对应 `e3b0c44298fc1c149afbf4c8996fb924.json`。保留 since/reset_at/revision/days/batches，统计不是观看位置相加。 |
| `phone-search.json` | `phone_search.go:start` | `NativePhoneInputRepository.initialize/ensureServerLocked`；64 hex token 保留；原端口可绑定时复用，实际冲突才可换端口。foreground lease/nonce 是临时状态，不应跨进程恢复。 |
| `shared_prefs/playback.xml` | `PlaybackPreferences.java`，JS `HongguoTVPreferences` | `NativeSettingsRepository` 原名读取。settings JSON、sidebarDisplay、startupPage、locale、autoCinema、recommendationAutoCinema、recommendationDirection、playbackMenuHint 和 announcementRead:<id> 保留。 |
| `shared_prefs/hongguo_mpv_playback.xml` | `MpvPlayerBridge.java:decoderMode/setDecoderMode` | `AppContainer.settings`；`mpv_decode_mode=mpv_auto/mpv_software` 保留，不能把它误当 settings JSON 成员。 |
| `app_webview/Default/Local Storage/` | 随机 loopback origin 下的 Chromium LocalStorage | `ChromiumPreferenceImporter.export` 发现后逐 origin 读取；只导入国家、最后自动推荐 ID、数字 UID 命名空间 popup seen。保留原目录与 `web-preferences.json.imported_origins`，不导出任意 secret。 |
| `playback-repair/`、`playback-profile/`、`playback-custom-device.json` | 旧 rules / custom-device 存储 | 由规则实现验证原工件后记录；不能为迁移过关而替换为未签名 fixture。该部分应记录实际已有/缺失状态及规则测试证据。 |

`LegacyDataMigration.inventory` 当前会列举 account、guest library、search、phone、所有账号 library/notification、所有统计 hash 文件；规则另经 `validateRules`。它记录校验结果和 marker，未把这些 JSON 清空重建。完成 marker 为 `files/hongguo-tv/native-migration.json` 的 `{version:1,complete:true,stores:[...],pending:[]}`；看到 marker 不足以证明全部字段或 UI 已正确恢复。

## 主会话执行顺序

### 1. 固定包与数据基线

1. 核验安装的是外部保存的真实旧 release APK；其完整 SHA-256 为 `deba8ac36e10e7dd1a76ed5f5f05a1b457233ea2f8e43bed4e8b4d5e813cd6a5`。读取包 metadata、签名摘要、UID、versionCode、firstInstallTime、lastUpdateTime，证书应与固定 release SHA-256 `95c2b35005c057267669380348819c862613c818ca7c75ff8e4ab630748a0281` 一致。
2. 通过 MCP 启动旧生产包并确认旧 UI 可读；新硬件图形后端不得仅因新 UI 可读就推断旧基线也已验收。
3. 将当前整个私有数据快照导出到仓库外的验收目录，只输出文件名/摘要/数量。若使用 `adb root`，等待 adbd 重连并核对 serial；不要把真实 session、书签能力 token 或浏览器原始数据打印到聊天/日志。此 AVD 是本次任务创建的，但仍先保存已有状态。
4. 把启动页设置为“历史”，以便升级后的首次显示不自动播放并改写被比较的 progress/statistics；其他偏好通过旧设置 UI 选取有辨识度但有效的值。最后 force-stop 后再取 before 快照，避免内存写入与截图期间计时造成伪差异。

### 2. 优先经旧包自身生成 guest 样本

自然 UI 路径：真实播放 15 秒后暂停/退出得到历史及统计；收藏一部已读到的剧；在旧搜索页输入 2–3 个短词；打开手机搜索生成持久书签；旧设置页改变 sidebar/startup/prefetch/portrait/danmaku 等。国家选择可用 +852，**不点击发送短信**。这组验证最接近真实用户数据。

需要精确秒/毫秒与 completed 样本时，可追加旧本地 API fixture。旧 Go 服务绑定 `127.0.0.1` 随机端口：`CoreService.java` 每次传 `-port 0`，`runtime.go:coreListener` 通过 ready line 报告。`CoreService` 会消费 ready line，故不能假定 logcat 一定有它；服务自己的 listening 日志、该进程 socket 或已有安全的屏幕/层级信息可用于确认端口。不要固定用默认 8797，也不要误连原生媒体 Range 端口。

由主会话建立 `adb -s emulator-5554 forward tcp:<外部空闲端口> tcp:<旧 guest 端口>` 后，在宿主经 Python HTTP client 请求 loopback。旧 `main.go:privateLocalRequest` 要求 Host/RemoteAddr loopback，无跨站 Origin/Referer；不需要账号 token。请求不带 Origin/Referer，绝不把本地服务发布到 LAN。先 GET `/api/v1/status` 核验 `service=hongguo-tv-core`、旧版本及当前实例，再写入。

| 请求 | 关键 body/query | 旧实现读回与验收 |
| --- | --- | --- |
| POST `/api/v1/library` | `owner_id:""`, `action:"progress"`, `drama:{series_id:"7351234567890123456",title:"升级验收样本甲",episode_count:80}`, `episode:3`, `video_id:"7351234567890123457"`, `position:1.001`, `duration:60.001`, `completed:false` | GET 同路径应有 episode 3、相同字符串 ID、秒数 1.001/60.001、非零 last_played_at。此为**本地合成记录**，不要点击它并声称真实视频播放通过。真实视频另用上游动态读到的 ID。 |
| POST `/api/v1/library` | 同一 drama + `owner_id:""`, `action:"favorite"`, `value:true` | GET 同路径应保留 progress 并有非零 favorite_at，证明它们是同一 entry 的不同 membership。 |
| POST `/api/v1/library` | 另一个字符串 series/video ID，“样本乙”，`episode:80`, `position:60.001`, `duration:60.001`, `completed:true` | 保留 completed 与最后一集。原生卡片恢复/再播意图应走“已看完下一集或从第1集重播”的既有规则，不能盲用已完成位置。 |
| POST `/api/v1/search-history` | `{"query":"升级  验收"}`，再 `{"query":"遥控器"}` | GET 结果前两项为 `遥控器`、`升级 验收`；旧后端自身执行规范化与落盘。 |
| GET/POST `/api/v1/watch-statistics?owner_id=&day=<设备本地日期>` | 先 GET 取实际 revision；POST `{owner_id:"",id:"upgrade_fixture_batch_01",revision:<原值>,items:[{day:<设备本地日期>,ms:12345,type:"comic",genre:"升级验收"}]}` | 相同 batch 重复 POST 一次，GET 日总量只增加 12345，type/genre 对应增加；盘上 batches 仅出现一次。不要 DELETE statistics 取 revision，那会重置真实基线。 |
| POST `/api/v1/search/phone` | 不传凭据，进入/离开搜索最好仍走 UI | 旧后端生成 phone-search.json；记录文件摘要及端口，token 只比较一致性。临时 lease 不应恢复。 |

`watch-statistics` 的 day 从设备本地日期取得，而非宿主日期或北京显示时钟；旧服务还检查其与 UTC 日期在一天以内。所有 HTTP 响应须校验 status、`ok=true`、实际字段，不能只看 status 200。随后关闭旧包、重开、重新定位随机端口并 GET 读回，确认旧实现确实从盘恢复，不只是仍在内存。新增字样统一记录为 synthetic fixture。

### 3. 未激活多账号/outbox fixture（可追加，需单独标记）

这些能力在 guest 下不能自然产生；不要编造真实登录或向上游发送假账号写入。保持真实旧 account.json 为 guest，force-stop 旧包后，仅在任务 AVD 的私有 files 根追加两个**未激活**账号目录，例如 `9000000000000000101`、`9000000000000000102`。以原 App UID/GID、私有权限写入并恢复 SELinux label，避免 root-owned 文件被误判为存储迁移故障。

每个 library 必须为 `{version:1,owner_id:<对应目录>,entries:[...],cloud:{...}}`。账号 A 包含同一剧的 progress/favorite/liked_videos；账号 B 用不同剧和时间，验证隔离。A 的 cloud 至少有：

- `sequence:18446744073709550000`，以 JSON **十进制整数**写入，生成器不得经过 Double；该数小于 uint64 上限。
- pending 含 progress 和 favorite 各一条，真实字段为 `{sequence,kind,series_id,value?,entry}`；entry 使用完整 LibraryEntry；没有 like 队列。
- hidden 含 `history:<series_id>`、`favorites:<series_id>` 毫秒 tombstone；guest_history 有原 guest 导入 watermark；last_sync 为毫秒。
- notifications 为 `{version:1,follow_snapshots:{...},reservation_snapshots:{...},items:[已读一条,未读一条],last_check_at:<毫秒>}`，read 与 popup seen 分开比较。
- 在两 UID 各自的统计 hash 文件放不同毫秒值、revision、batch ID（可用当前/昨天日期）；hash 必须由 UTF-8 UID 计算，不能拿 guest 文件覆盖。

**旧实现自身验证方式**：在仓库外制作 `dbe3517` 源码副本/快照，在该副本添加一次性 Go `_test.go`，从 `HONGGUO_UPGRADE_FIXTURE_DIR` 指向已导出的 fixture 目录。只调用 `newLibraryStore(dir)`、`newAccountManager(dir,guest,newHongguoClient())`、`m.accountLibrary(uid)`、`newSearchHistoryStore(dir)`、`readNotificationState(path)` 和 `(&watchStatisticsStore{dir:dir}).read(owner)`，断言上述字段和序列精度；不调用 `m.run`、`signalSync` 或任何远端方法。`newHongguoClient` 构造器本身仅创建 client/config，不发网络请求。旧 guest/account manager 读 schema 后仍是 guest，inactive A/B 通过 `accountLibrary` 的 owner 检查。该 oracle 通过再做设备升级；源码副本/测试/原始 JSON 放仓库外，不把一次性测试留在最终原生工程中。

此项实际证明“旧 schema 接受的各账号离线数据保留”，不证明当前 UI 已登录 A/B 或真实云端可同步。若旧账号文件有真实 profile，应先照常保留，不用这些合成文件覆盖它。完整 authenticated upgrade 可另用明确标为 fake 的离线 fixture 在独立快照/AVD 中测本地恢复，并依赖 `AccountDiskTest` 的 credential exact roundtrip；真实 authenticated session 的活性另标 pending。

### 4. Chromium 多 origin 是独立门禁

旧 app.js 在初始化（9697–9701）从该 origin 读国家并调用 `setAccountPhoneCountry`；setter（2312 起）即使缺省 +86 也写 LocalStorage。旧服务每次换随机端口，故多次正常启动就可能产生多个国家值。自动推荐（4589–4604）也会在每个 origin 保存最后自动推荐 ID，通常不同。不要把 origin 排序的最后一个值当“最近使用”。

本地存储真实来源可以通过旧 UI 自然产生：旧推荐开始播放得到最后推荐 ID，账号页选择国家，然后 force-stop/reopen 在第二个实际 origin 选择国家。当前 release 没有显式开启 WebView debugging，不应假设 CDP console 可用。不要直接修改 LevelDB 字节或跨包复制局部 .ldb/.log 文件；那不能保证有效的 Chromium 状态。直接升级方案不要求用户先安装一个特殊导出版本。

| 情景 | 新实现当前预期 | 必须记录 |
| --- | --- | --- |
| 同一 scalar 值出现在多个历史 origin | export 汇总后导入 playback 的 phoneCountryCode / lastAutoRecommendationSeries，仅在 native prefs 尚不存在时写入 | production discovery 实际读到 >=2 个 origin、每个 origin 的 key 集、导入值与来源一致；不打印 URL/token/private payload。 |
| 不同 origin 的国家或最后推荐值冲突 | `web-preferences.json.imported_origins` 保留每源值；没有已有 native 决议时 marker complete=false/pending 包含 WEB_STORAGE_CONFLICT；不能任选一个或清库 | 保留原目录摘要/内容；首次 warning 可见；重试仍不得丢数据。pending 是预期受控状态，但**不等于完整迁移完成**。 |
| 用户在原生选择国家、真实自动推荐开始后，下次启动自动重试 | `AccountViewModel.country` 写 phoneCountryCode；`HomeViewModel.onPlaybackStarted` 写 lastAutoRecommendationSeries；现有 native 值优先，不再被 scalar 冲突覆盖 | 下次启动 complete 可收敛（其余项正常时），新值保持；不要仅写 marker.complete=true。当前弹窗只有 retry/close，没有直接决议选择；Close 后本进程也没有重开 retry 入口。 |
| popup-seen 在相同 UID 的不同 origin 有交集 | union、去重；最终与该 UID notification item 的 read flag 分离 | seen IDs 不复弹；不因为 unseen 的另一 namespace 而串号；原件不删除。guest `hongguo-notification-seen:` 空 UID 不在新 allowlist，guest本来没有登录账号通知。 |
| 某 origin 失败/超时/中断 | complete=false/pending；已成功值可保存，原存储保持以便重试 | 不把目录存在但 origins=0 记成功。单已知 origin reader 测试不能代替 production discovery。 |

无真实账号时，numeric UID popup-seen 不能通过 guest UI 自然生成；应标记本机该子项未覆盖，保留已有单 reader 仪器测试证据，不编造一条已发生的通知。需要完全覆盖时，在独立离线合成账号/旧 UI oracle 环境验证，仍标 synthetic。

#### 当前实际收敛路径与产品建议（只读审查）

当前精确路径为：**关闭本次升级提示 → 我的/账号中切换手机号方式并实际选择国家/地区 → 推荐页等自动推荐的真实视频开始播放 → 结束应用进程再打开**。新启动执行 `migrate()`，这时两个 native preference key 已存在，旧 scalar 冲突不再生成 warning；其余项通过时 complete=true。国家选择不需要填手机号或发送短信。只播放但从未选国家，country 冲突依旧；只关闭提示，没有任何写入，也不会决议。仅点“重试”无法从同一批历史 scalar 确定哪个来源最新。

原因是 `AppRoot.migrationDismissed` 仅为 `remember`，新进程恢复 false；关闭后唯一的 retry 按钮也一起消失。全仓只有这个按钮调用 `AppContainer.retryMigration`。故**当前实现会在尚未自然产生 native 决议时每次启动重复显示 pending**，并且完成普通操作后要等下次启动才自动收敛。这是现状，不应写成已具备自然、无提示的恢复体验。

面向普通用户不应要求理解 Chromium/origin、技术性“确认差异”或手改文件。最小的产品改进建议由主会话决定并实现：

1. 相同值照常自动导入；歧义值及每源原件保留在内部记录，用户看到的唯一决策是现有业务里的“手机号国家/地区”。不在启动 UI 展示端口、来源、存储或规则技术说明。
2. 上述国家或最后自动推荐 native key 成功持久化后，在 app/container 层调度一次去重的后台 migration retry，使正常操作可在本进程收敛；不要让普通用户去找技术性重试按钮。只监测已持久化 key 的变化，避免初始化 emit 或同值重试产生循环。
3. “最后自动推荐”只是自动推荐去重状态，不应要求用户选择某个技术 ID；让实际开始播放的新推荐成为新的决议。国家仍有歧义且用户从未使用手机号登录时，保留原始候选供以后业务选择，避免每次启动打断其他功能。
4. 严重 JSON 损坏、规则校验或 origin 读取失败与上述 scalar 歧义区分；前者保留可操作的用户恢复提示与脱敏诊断，后者不应反复显示技术告警。若调整 marker/warning 合约，要诚实区分“原件完整保存”和“偏好已决议”，不能直接把 unresolved scalar 假标为已选定。

本方案不规定用 origin 的字典序、LevelDB 文件 mtime 或随意取第一个值恢复“最近偏好”；这些排序没有当前用户选择的证明。完成这些产品改进后，需要在真实多 origin 直接升级样本上重新验收，不因建议本身而判通过。

### 5. 直接安装与 after 核对

1. root 完成最终 release 构建，核验同 application ID、固定证书、versionCode >154、minSdk 34、实际三 ABI 和当前 JNI；用同一个 emulator serial 执行 `adb install -r <最终APK>`。不得先卸载；不加清数据 workaround。
2. 比较 UID/firstInstallTime 不变、lastUpdateTime 改变、versionCode 正确；before 目录在新包进程首次运行前应仍完整。
3. 启动原生包，先在“历史”页确认正确布局、合成和自然产生记录、收藏状态、精确集数和 UI 进度；打开旧搜索词、统计、设置、国家选择，核对非默认值。尚未点击播放/删除/切换前导出 after-readonly 快照。
4. 比较所有旧 JSON 的结构化内容或精确摘要：迁移-only 阶段应无故不变；有正常写入时只能预期字段改变。所有 inactive account libraries/outboxes/notifications/statistics 应逐字节未动，marker stores 需包含这些路径。
5. 验证手机搜索首次重新绑定时 capability token 保持，端口可用则保持；书签网页在搜索前台可用，离开前台后旧 lease 不应继续提交。书签、URL 和 nonce 不写入公开报告。
6. 按上面的现状流程完成多 origin 决议并结束进程再开（若根会话已实现自动后台重试则走新的实际路径），检查 marker.complete=true 及 pending=[]。再次 force-stop 再启动，确认不重复迁移、无记录丢失、idempotent 的 popup seen/搜索/统计/outbox；existing native prefs 不被旧源覆盖。
7. 实际点击自然历史的真实剧集，验证正确续播与播放位置推进，再次重启读回。此时新统计/进度正常增加；不能再要求整个 library/stat 文件摘要与 readonly 快照完全相同。

中断恢复可以用独立 AVD snapshot / 外部数据快照复现：在 marker 未完成时终止进程，再启动并比较源未丢失和操作不重复。不要在主升级成功证据上卸载退回旧包、降级覆盖新 schema 或写假 marker；另开回滚试验数据组并明确区分。

## 结果记录模板

| 门禁 | 结果与本次证据路径 |
| --- | --- |
| 旧 release 身份/证书/数据快照；新 release 同签 install-over、UID/firstInstallTime | 待主会话执行 |
| 旧 UI/API 原生生成 guest 记录，经旧重启读回 | 待主会话执行 |
| 原生 guest 历史/收藏/搜索/设置/统计恢复、秒转毫秒与 completed resume | 待主会话执行 |
| inactive 多账号、outbox/seq/tombstone/watermark、notification read 与统计 hash | 待主会话执行；合成样本须标明 |
| production Chromium origin discovery、冲突保留与实际 UI 决议后收敛 | 待主会话执行 |
| allowlist reader 同源读取、排除任意 secret | 既有 core Android 仪器测试独立证据，见 data-verification.md；不能代替上一行 |
| 连续重启/重试幂等、必要中断恢复 | 待主会话执行 |
| 真实账号仍登录、真实云同步/通知、SMS/MFA/QR | 无真实凭据/发送授权时保留 pending；本方案没有执行上游账号写操作 |

完整结果附 synthetic/真实数据来源、每个场景的 before/after 文件摘要、安装命令退出码、设备/图形后端与 APK SHA-256。原始 JSON、LevelDB、HTTP 响应、截图和临时 oracle 位于仓库外，仓库只留脱敏结论。
