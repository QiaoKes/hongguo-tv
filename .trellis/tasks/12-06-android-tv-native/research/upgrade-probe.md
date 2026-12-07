# Production TV image 的同签升级探针

日期：2026-12-07。用途是本次创建的 API34 TV AVD 同包覆盖升级验收。所有一次性源代码、APK、fixture、旧源码 oracle 与快照均放仓库外：`/Users/saki/Downloads/hongguo-tv-reference/upgrade-probe/`。本文件仅保留脱敏操作契约和验证结论，不加入最终应用。

最新结论：修复轮本地数据迁移已complete=true/pending=[]，详见文末；首轮未完成报告保留为历史事实，真实鉴权及其他未覆盖项仍单列。

## 构建与权限边界

标准 Java `android.app.Instrumentation`，目标固定 `rocks.aston.hongguotv.mpv`，runner 固定 `rocks.aston.hongguotv.upgradeprobe/rocks.aston.hongguotv.upgradeprobe.UpgradeProbe`。目标 SDK>=34，版本仅154/155，证书固定 `95c2b35005c057267669380348819c862613c818ca7c75ff8e4ab630748a0281`。平台验证同签后以目标 UID 运行，无 root/su/run-as/debuggable/backup 绕过。

Manifest 没有 Activity、Service、launcher 或网络权限；探针不启动页面、服务或网络，不触发原生容器 initialize。平台标准 instrumentation 仍会创建目标 Application；旧包使用默认 Application，新包 container 为 lazy。结果 Bundle 只输出状态、固定错误代码、数量、大小、hash、path 与包安装 metadata，不输出 cookie/token/JSON/异常详情。未修改基线 APK。

本地 JBR + SDK aapt2/javac/d8/zipalign/apksigner 构建，无 Gradle/AndroidX/Kotlin。签名密码读取后仅用 `env:` 参数，构建后核验固定证书。初始 snapshot APK 保留不覆盖。

| 工件 | 大小 / SHA256 |
| --- | --- |
| `upgrade-probe.apk`，snapshot-only | 16588B / `190af5986ef89d57fc2cde3057349f6f8caa6e8f4685353340d6f49cbc932219` |
| `upgrade-probe-seed.apk`，增强三个 mode | 33700B / `94d52b57cd5bb0e1f5873153bb20b96bf3fa59b7510c21b752fcbfec40fb4ad7` |
| 固定 synthetic fixture index | 6文件、6187B / `399f3a45169c71e4344386c23c3dd7b10c1db4e8ca630f13e9bfb7caf682092c` |

## 受限 mode

`snapshot`（154/155）：只读打包 target files/shared_prefs/app_webview，输出至 target external files 的 `upgrade-validation/<label>.zip`，带逐文件 SHA256 清单；已有 label 拒绝覆盖。排除媒体缓存与构建工件，核验规范路径/读取期间稳定性，并限制单文件64MiB、合计256MiB和10000文件。私有内容仅在外部 ZIP 内，主会话负责 pull/保管/比较。

`seed-inactive`（仅154且 account.json 无 profile 的 guest）：只写固定数字 A/B 未激活账号目录的 library/notifications 及各自 owner-hash 统计，共6文件。存在任一目标账号目录或统计文件则拒绝；不覆盖已有数据、不改 guest 凭据、不激活、不发送待同步操作。保留 JSON 原始字节，避免 Android JSONObject 对 uint64 溢出/精度损失。目标 UID 下 stage、fsync、0600/0700，再逐账号目录/统计文件原子 rename，失败回滚本次新增 roots；不是全数据根单事务。种子写入前后 account.json 和 guest library 摘要相同。固定样本含1.001秒、completed、18446744073709550000的 uint64 sequence、pending progress/favorite、tombstones、guest watermark、通知已读/未读、统计 revision/batches。该证据仅代表合成离线存储兼容。

`configure-old-preferences`（仅154/guest）：反射构造已安装旧 `PlaybackPreferences(Context)`，经其实际 read/write 桥保存并回读 startupPage=history、locale=zh-CN、autoCinema=disabled、recommendationAutoCinema=disabled、playbackMenuHint=seen；settings 保留未知 member 的原始值文字，只更新 speed1.25、range预取、blur背景、弹幕true、字号125。保存其他 preference keys 不变，禁止写国家/最后自动推荐键。MPV设为mpv_auto并通过旧 `MpvDecodeMode.stored`（实际 decoderMode getter 的委托）读取；为避免构造WebView/播放器，不直接构造 MpvPlayerBridge。解码选项仍由主会话旧设置 UI 回读补足。

## 已执行检查与主会话设备证据

- 探针编译、D8、打包、zipalign、签名及固定证书校验通过；aapt2 metadata 无权限/launcher。
- 从 v2@dbe3517 的真实 Go core 外部副本运行单一 `TestUpgradeFixtureOracle`：PASS。GOPROXY=off/GOTOOLCHAIN=local；默认HTTP transport拒绝网络，未调用run/sync/远程方法。真实旧 accountManager/libraryStore/notification/watchStatistics 读取两账号，校验 owner隔离、1.001→1001ms、completed、精确uint64与两条outbox、tombstones/watermark、通知read和统计/batches，读后原始fixture哈希不变，manager仍guest。
- 纯Java `ProbePureTest`：PASS。保留未知超Long整数文字、嵌套/转义JSON、固定字段值、空对象、拒绝损坏JSON及固定6路径allowlist。使用已缓存org.json与Android编译stub，仅验证纯逻辑，不能代替Android实测。
- 主会话回报标准 snapshot instrumentation 在本次 production TV image **实际 PASS**：version154、UID10122、45文件、4372846B source、64906B ZIP，SHA256 `de48daaa427068a7e388e9fd3254f6a712ebe320c19b90aaa8ddcf6e99569ef2`。这是主会话执行结果，非本子代理ADB调用。
- 更新：主会话已实际执行增强探针配置/seed和同签覆盖155；四份快照独立比较见文末。首次迁移仍complete=false，不以设备执行通过替代未决项验收。

## 执行和清理

增强 APK 用 install -r 覆盖探针，runner 不变。主会话保全 baseline-before 后执行 configure-old-preferences、seed-inactive，再 snapshot baseline-preupgrade；同签同包覆盖新155前后及原生只读迁移后 snapshot，比较六个 inactive 文件逐字节未动。重复 seed 按设计拒绝。

验收完成、快照外部保存并形成脱敏结论后，主会话删除本次 target external `upgrade-validation` 并卸载探针包；不得为通过迁移卸载目标应用或清目标数据。一次性探针与 fixtures 不进入发布 APK/最终源码。

## 外部游客 HTTP fixture 脚本

`upgrade-probe/guest_http_fixture.py` 已完成，SHA256 `c4be12fb28ab6f7cdf934bba3574535fc1fbae8fe02dfc5d25eca3bfd02fba2f`。完整外部 runbook 为 `guest-http-runbook.md`。主会话传入本次实际 loopback base 和设备日期；脚本固定要求当前安装旧 core 的真实版本 `0.2.204-4838f86a358f9c75002a6003d229b14f8c28d8a7`，支持已装包 `{ok,data}` 与源码直接 `/status` 差异，其他数据协议均按 handler 实际解析。

先基于 guest 公共状态/空 owner 验证身份，再追加两个固定 progress/favorite、两个搜索词与单个固定统计 batch；不读账号凭据、不提供上游写接口。每个 POST 后 GET 断言，保护自然库记录原字段，精确核对1.001秒/完成集数。统计GET隐藏batches，故用外部journal保存初始值/写意图，首次精确增加12345ms，同ID再提交后零增量。完整journal再次执行只GET；已有fixture但缺原journal则拒绝，避免重复记数。第二次 `--verify-only` 全GET且要求 instance_id/started_at 都变化，核对真正旧进程重启后恢复。原始HTTP响应和journal均外部0700目录/0600文件；stdout仅断言、数量、hash，safe-summary明确pending。

Python编译通过。真实旧Go handler 的 `TestGuestHTTPFixtureOracle` 通过：创建/精度/收藏/搜索、盘上batch仅一次、重复执行、缺journal拒绝、新端口和重载磁盘reader后的verify-only、非guest拒绝。host测试为版本guard显式设置与已装包相同的version字符串，仅证明协议/脚本逻辑，不能证明该APK来自dbe提交。外部host evidence：`http-oracle-3162169409`。本子代理未执行设备接口。

手机搜索未通过此脚本创建：旧接口只给QR图像和临时lease，HTTP本身不能回读持久token/port，单次start/poll不能充当书签恢复证据。保持该项待主会话旧UI创建及同签snapshot比较，不额外开放LAN listener。真实播放、已认证云端和Chromium origin仍分别验收。

## 2026-12-07 四份设备快照独立比较（实际）

主会话实际执行configure-old-preferences PASS（2files/754B）、seed-inactive PASS（6files/6187B）；游客HTTP38response首轮PASS、6response重启verify-only PASS且restartObserved=true。独立脚本 `upgrade-probe/compare_upgrade_snapshots.py` 读取真实guest-http-state报告/journal，未使用host-oracle替代设备数据；没有设备/ADB/Gradle调用、没有产品改动。四份ZIP固定SHA256、逐源manifest size/hash与总量验证通过，共220项。

| 快照 | ZIP字节 | 源文件数 | SHA256 |
| --- | ---: | ---: | --- |
| baseline-before | 64906 | 45 | `de48daaa427068a7e388e9fd3254f6a712ebe320c19b90aaa8ddcf6e99569ef2` |
| baseline-preupgrade | 70506 | 56 | `576ed1882d5251632c2d8201baa7866452b1e9e586d005cfeddf9635c057e184` |
| native-installed-before-launch | 70510 | 56 | `03ec136f73b47913d201659ec74c997076ba38f503112f7d63ab4132b2d4b03c` |
| native-first-migration | 74143 | 63 | `f2d09867411abf5275175877298318a02754fb6a60f3835b8f7231b900f8372b` |

排除PROBE-MANIFEST自身metadata，覆盖安装前后56源文件100%相同、0增删；metadata验证154→155、UID/firstInstallTime保持、lastUpdateTime前进。首次迁移保留原files/hongguo-tv全部13个文件字节，只新增marker和web-preferences。guest account/library/search/phone及3个stats保持。库4条=2自然+2合成，全部同旧HTTP journal；两个合成收藏、精确1.001秒→1001ms、completed80集保持。guest统计1天8batch、固定验收batch恰1，与+12345ms/重复0ms预期一致。

inactive A/B各3文件完全同原fixture/preupgrade；owner隔离、精确uint64（大于Long.MAX_VALUE）、2outbox及entry关联、2tombstone/1guest_history/last_sync/liked_videos保持；通知各1已读1未读，follow/reservation snapshot各1，stats各1天2batch。11个JSON全部在实际marker stores中，加playback.xml与Chromium共13stores。

实际XML的5标量、5settings字段及解码断言通过，原playback6key和settings8字段保持，只新增一致导入的phoneCountryCode。未知settings字段及解码pref保持。这里是磁盘/解码契约验证，未执行原生运行时getter；旧桥配置及原生历史4卡片UI由主会话验收。

byOrigin实际5，均严格loopback合法端口且旧LocalStorage元数据可见，只导出国家/最后推荐两个allowlist字段、有界字符串、无任意secret键。国家候选1并一致导入；最后推荐候选2，全部逐源保留且未选值。numeric UID popup-seen namespace为0，不能宣称union设备验证。app_webview原35路径未删，但10文件变化+4新增，不能说整个目录字节不变；非allowlist值未逐项枚举。

**首次迁移complete=false，pending为PROFILE_STATE_REJECTED、WEB_STORAGE_CONFLICT，尚未完成。** 前者由规则负责人调查，后者有真实标量冲突。phone token/port盘上保持；绑定/书签页面/lease、真实鉴权/云同步/SMS/MFA/QR仍需独立证据。后续修复另取快照，不覆盖首轮事实。

外部安全摘要 `upgrade-probe/snapshot-comparison/safe-summary.json`，SHA256 `3f23863051fe384d80eb9518949ff66b64c2ab6fbd9506f2f3db43adf5905082`；脱敏表 `snapshot-comparison/report.md`；原路径diff仅外部0600私有文件。报告不打印原URL、cookie/token或账号私密值。

## 2026-12-07 修复轮本地迁移完成复验（最新）

主会话修复Android Ed25519、搜索正则及弹幕后再次同签安装155，实际观察启动直接History、原生Search两条旧query顺序与规范化空格正确且无弹幕叠层。新 native-fixed-migration.zip 为74232B/63源文件，SHA256 `9e97c138891772441765785cb3a3fc6ca90272a55572b219337a7b8f43473aba`。独立脚本 `compare_fixed_upgrade_snapshot.py` 联合preupgrade/首轮快照核验182项manifest size/hash和安装metadata通过；UID/firstInstallTime保持，重装lastUpdateTime前进。

**最新本地升级迁移complete=true、pending=[]、16stores。** 相较首轮，16=原13+playback-profile/playback-repair/playback-custom-device.json三规则验证区域，原store无丢失/重复。不是仅凭marker布尔值：未激活6文件、旧profile2文件、账号/搜索/phone保持；五origin候选原样；新native偏好与真实自然播放前进对应；正常Home耐久写入→监听retry→完整校验后写marker的源码路径已复核。首轮未完成的ZIP/报告仍保留。

| 复验范围 | 结果 |
| --- | --- |
| 原persistent13文件 | 11字节相同；仅游客library/statistics有实际播放后的预期写入，无其他解释不明变化 |
| inactive A/B | 6文件同原fixture/preupgrade，owner/uint64/outbox/通知read等保持 |
| 旧profile | 2原工件逐字节相同，未靠删除或替换绕过签名兼容 |
| account/search/phone | 文件原样；仍guest，两个搜索规范化顺序保持，phone token/port保持 |
| playback/settings/decode | 原key全保留，settings8字段和decode原样；首轮后只新增lastAutoRecommendationSeries |
| 游客library | 4记录无增删；两合成精确进度/完成/收藏保持，旧点赞收藏membership无丢失；默认字段被显式编码 |
| 自然播放 | 一条真实自然记录position/last_played_at前进，新native lastAuto匹配该记录 |
| 游客统计 | 1天、8→12batch；旧batch全部保留，固定验收batch仍1次，revision/reset保持、原分项无丢失、总量增加 |
| 五origin归档 | web-preferences整个文件同首轮，5来源/2种最后推荐候选仍在，没有覆盖归档选赢家 |

HomeViewModel实际自动播放开始才写耐久lastAuto，AppContainer偏好监听触发未完成迁移重试，LegacyDataMigration在旧JSON/规则/来源均无warning时写complete。当前native业务决议已存在，历史scalar冲突不再覆盖它；主会话有真实Home播放和自然重启直接History证据，本快照有对应自然历史前进，结论覆盖此正常收敛路径。

marker的三规则区域中，只有profile有2个旧持久工件；旧repair文件数0、custom-device文件不存在。因此另外两个区域表示缺省/可选状态通过，不能扩写为已覆盖真实持久repair/custom-device迁移。Android密码学回归与发布构建由主会话/规则负责人负责。

本地迁移完成不扩展为数字UID popup-seen union、phone bind/书签页/lease、真实鉴权/云同步/SMS/MFA/QR全部通过。Chromium非allowlist值没有逐项枚举，整个app_webview物理文件仍有正常运行变化；离线XML读回未冒充原生VM getter执行。

外部最新安全摘要 `upgrade-probe/fixed-snapshot-comparison/safe-summary.json`，SHA256 `25f4eb6db5103a50d918a289a24425d3addd53b14f943039c51e406a7fbaba7e`；复验表 `fixed-snapshot-comparison/report.md`。首轮 `snapshot-comparison/` 报告保持原内容。
