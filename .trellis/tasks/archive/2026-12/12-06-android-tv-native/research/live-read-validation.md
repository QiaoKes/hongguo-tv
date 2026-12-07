# 原生目录接口只读验收

状态：**第 33 轮手动中央真实接口验收通过：`OK (1 test)`，17.148 秒、15 次领域读取。** 16 项 PASS（含游客初始化），演员榜入口因本轮 schema 缺失且使用显式候选记为 1 项 NOT_APPLICABLE，无 FAIL/BLOCKED。演员作品真实返回 83 部作品、249 个 opaque metadata hint，身份、姓名和非空作品检查均通过；未把 fixture 或显式候选当成上游响应。

## 执行边界

- 测试：`app/src/androidTest/kotlin/rocks/aston/hongguotv/NativeCatalogReadSmokeTest.kt`。
- 默认通过 JUnit Assume 跳过；只有 instrumentation 参数 `liveReads=true` 才联网。
- 使用真实 `AppContainer`、真实账号签名链路和原生 catalog/series/actor 仓库；不替换响应，不注入模拟服务器。
- 单独隔离 files/cache/SharedPreferences，初始化全新游客账号。允许仓库为只读请求完成匿名设备注册；不登录、不发短信、不改已有账号/设置/历史，不调用收藏、点赞、预约、评论等写接口。
- 不调用应用整体 `initialize()`，避免旧数据迁移、规则更新与 TV launcher 写入。构造器启动的 updater 使用隔离偏好中的检查时间抑制自动检查；收尾关闭 scopes、TV home、媒体和手机输入组件，并删除隔离数据。
- 领域读取至多 16 次（通常 11–16 次）；一次领域读取可能包含仓库已有的匿名注册、重试/备用主机或并行雷达来源请求，**不是 16 次 HTTP 硬限额**。单次通常 18 秒，详情和雷达 25 秒，整体 180 秒；取消不转换成成功。

## 覆盖与断言

| 读取 | 使用的实际参数 | 结构断言 |
| --- | --- | --- |
| 推荐首页 | `RECOMMENDED` 默认首屏 | 非空、字符串业务 ID、标题、集数/metadata hint 字段、游标契约 |
| 分类 | `CategoryQuery()`，保留官方默认筛选 | 非空、筛选行与选项结构、分页 |
| 搜索 | 优先使用本次分类/推荐标题（限 24 码点），无数据才用公共关键词 | 非空、业务 ID、标题、分页 |
| 搜索建议 | 同一搜索词 | 允许合法空列表；返回项键/名称、演员/剧集 ID |
| 热搜与猜你想搜 | 仓库实际公共读取 | 至少一组结果；热搜榜结构；关键词卡片允许没有剧集 ID |
| 榜单 | `RankQuery()` 默认选项 | 非空，榜单选择器/筛选字段；演员榜允许明确 actor ID 的合成导航卡片 |
| 榜单雷达 | 新隔离缓存，`forceRefresh=true` | 四类榜单及飙升数据均成功且新鲜；日期、非空结果、领域 ID、排序数值；局部失败不算整体验收成功 |
| 新剧 | 默认 `GenderFilter.ALL` | 非空、业务字段、游标契约 |
| 追剧日历 | 默认日期/性别，首次不传订阅游标 | 允许当天没有项目；必须有合法日期 schema、默认/当前日期、非负统计与分页契约 |
| 推荐/分类/搜索续页 | 只传本次首屏返回的对应游标 | 无游标记 `NOT_APPLICABLE:NO_CURSOR`；有游标时真实读取，验证游标推进及页内去重 |
| 详情、目录、相关作品 | 从本次各列表取得有效真人短剧 ID，最多尝试 2 个 | 响应身份一致、非空目录、唯一正数集号、严格数值型目录视频 ID；相关作品逐项 metadata 结构校验（空列表不宣称有相关作品） |
| 演员选样补充 | 若前述结果无演员 ID，从本次榜单树选择已返回的演员榜 parent/child，再读取该演员榜 | 必须实际存在对应 selector，真实榜单必须返回合法 `Drama.actorId`；不硬编码演员业务 ID、不请求额外演员猜测 |
| 可选显式候选 | instrumentation 参数 `actorCandidateId`，默认无；只作为最后候选 | 必须为非零、至多 30 位数字字符串；无效参数记 FAIL；报告不输出候选值 |
| 演员作品 | 优先本次详情演员、建议或榜单；仍无候选才用可选显式候选 | 必须真实请求并严格验证身份一致、姓名非空、作品非空及分页契约；上游拒绝继续 FAIL；完全无候选则 BLOCKED |

任何读取错误记录 `FAIL`（领域/网络失败枚举、结构失败枚举或 TIMEOUT），随后继续有限的独立读取；结尾统一抛出安全摘要。缺少前置数据的必验项记录 `BLOCKED`，同样失败。不得把登录要求、空壳数据或局部雷达降级作为通过。可选续页缺少游标只代表**未验证该续页**。

`Drama.videoId/videoIds` 是可选 metadata hint，允许 opaque 字符串；出现时必须非空白、长度不超过 512 字符且无控制字符。已有 `CatalogMappingTest.feedRejectsDisabledParentAndOpaqueWebsiteVidsAreNotDirectory` 明确保留 opaque hint，并拒绝把它当完整播放目录。因此此次修正的是通用 metadata 的验收模型，未改 mapper、未丢弃有效 hint；`detail.episodes` 的实际播放必需 ID 仍使用非零、至多 30 位数值字符串的严格校验，演员身份和非空作品也仍是必验项。

各 metadata 结果增加 `metadataHintFormats.numeric/opaque` 计数：按卡片合并 `videoId` 与 `videoIds` 后去重，只报告纯数字/非纯数字格式的数量，不输出值；该计数只描述提示值格式，不表示已经取得可播放 ID。

演员榜选择使用已核对的 selector 协议名 `ranklist_celebrity → ranklist_actor_fans`：仅当**本次服务端返回的树**中实际存在这组父子节点时，将它们的 `id` 分别传入 `RankQuery.rankId/subRankId`；不凭协议名伪造响应。榜单返回后再选择真实 `Drama.actorId`。若无演员节点且提供有效显式候选，则演员榜记 `NOT_APPLICABLE:NO_SELECTOR_EXPLICIT_CANDIDATE`，作品仍必须实际请求，成功/失败都标记 `source=explicit_candidate`；未提供候选时维持 BLOCKED。演员榜实际请求若失败，不因显式候选作品成功而抹去原失败。代码没有固定演员业务 ID。

## 主会话执行命令

由主会话选择已启动的硬件加速 Android TV 14+ AVD，以项目实际 Java/Android SDK 环境执行（示例 serial 为 `emulator-5554`）。为保留 target 私有 JSON，先编译 APK：

```sh
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
```

再由主会话通过 mobile MCP 依次安装 `app/build/outputs/apk/debug/app-debug.apk` 和 `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`，最后直接运行 instrumentation：

```sh
adb -s emulator-5554 shell am instrument -w -r \
  -e class rocks.aston.hongguotv.NativeCatalogReadSmokeTest \
  -e liveReads true \
  rocks.aston.hongguotv.mpv.debug.test/androidx.test.runner.AndroidJUnitRunner
```

仅在已有待验证候选且本轮响应无法取得演员时，可为同一 runner 命令额外传入 `-e actorCandidateId "$ACTOR_CANDIDATE_ID"`；候选由操作者在仓库外提供。它只决定待真实请求的输入，不替换网络响应、不保证有效，也不宣称证明了当轮上游演员发现路径。只有实际返回身份严格一致、姓名有效且作品非空，演员作品接口才能记 PASS。

该手动 runner 流程不会由 Gradle 结束清理卸载 target，因此须在下一次卸载/清除应用数据前提取下述报告。默认跳过验证可使用同一 runner 命令但不传 `-e liveReads true`。`connectedDebugAndroidTest` 仍可运行测试和生成中央 JUnit XML，但本机实际观察其结束清理会卸载 `.debug` target；此后 `run-as` 的 `unknown package` 表示 APK 已卸载，不代表接口或报告写入失败。

测试只向 `HongguoLiveRead` 日志及 target APK 私有目录 `files/native-live-read-validation/native-live-read-result.json` 写入安全字段：构建版本、SDK、时间、端点别名、读取次数、结果条数、游标**类型**、metadata hint 格式计数、候选来源枚举、错误枚举及 HTTP 数字状态。默认榜单额外记录公开 selector 协议树（仅 `all` 和 `ranklist_*` 的白名单格式），用于说明当轮实际有哪些榜单入口，不输出标签或业务 ID。禁止输出请求 URL、标题/查询、演员/剧集 ID、hint 值、设备 ID、cookie、token、nonce、原始 JSON 或异常消息/堆栈。

instrumentation 进程使用 target UID，因此报告使用应用自己的独立验收子目录，并显式创建目录；不写入 `.test` APK 数据目录。测试数据 files/cache/SharedPreferences 继续隔离和清理，报告子目录单独保留。报告写入错误记为 `report.write:REPORT_WRITE_FAILED`，保留原有读取错误和取消，不让导出错误遮蔽它们。

当前 debug applicationId 为 `rocks.aston.hongguotv.mpv.debug`，主会话可执行：

```sh
adb -s emulator-5554 exec-out run-as rocks.aston.hongguotv.mpv.debug \
  cat files/native-live-read-validation/native-live-read-result.json \
  > /tmp/hongguo-native-live-read-result.json
```

文件仅代表最后一次**显式开启**的执行；默认跳过不会重写旧文件，须结合文件 `runAt` 和当次测试报告判断。导出失败时须读取当次 `HongguoLiveRead` 安全日志，不得沿用旧 JSON 宣称成功。

## 最终实际运行结果（第 33 轮，通过）

已只读核对仓库外原始验收材料：

- `/Users/saki/Downloads/hongguo-tv-reference/native-live-final-thirty-third.json`
- `/Users/saki/Downloads/hongguo-tv-reference/native-live-final-thirty-third.log`

报告 `runAt=2026-12-06T18:04:01.965283Z`（北京时间 2026-12-07 02:04:01），SDK 34，版本 `0.2.205-native-dev` / 155。主会话使用手动 instrumentation 保留 debug target 后，已成功提取 target 私有 JSON。日志明确为 `Time: 17.148`、`OK (1 test)`；JSON 为 15 次领域读取、16 项 PASS、1 项 NOT_APPLICABLE。

| 读取 | 最终安全观测 | 结果 |
| --- | --- | --- |
| 推荐/分类/搜索首屏 | 3 / 15 / 6 条；对应 Recommendation / Category / SearchApp 游标 | PASS |
| 搜索建议、热门发现 | 10 条建议；3 个猜你想搜、2 个热搜榜 | PASS |
| 默认榜单 | 11 条、5 个榜单选择器、Rank 游标 | PASS |
| 雷达 | 4 类榜单共 400 条；809 条飙升数据 | PASS |
| 新剧、日历 | 9 / 15 条；对应 NewSeries / Subscription 游标 | PASS |
| 推荐/分类/搜索续页 | 4 / 15 / 18 条；真实续页及游标推进检查通过 | PASS |
| 详情 1 | 1000 集，目录数值 ID 严格检查通过；16 个相关作品；1000 个 numeric metadata hint | PASS |
| 详情 2 | 655 集，目录数值 ID 严格检查通过；16 个相关作品；655 个 numeric metadata hint | PASS |
| 演员榜入口 | 本轮 schema 无对应节点，采用显式候选继续验收作品 | NOT_APPLICABLE: NO_SELECTOR_EXPLICIT_CANDIDATE |
| 演员作品 | `source=explicit_candidate`；真实身份一致、姓名非空、83 部作品；0 个 numeric / 249 个 opaque metadata hint | PASS |

上述通过覆盖本轮实际只读接口及结构契约，不代表本轮存在演员榜发现入口。目录数值播放 ID 校验与 opaque metadata hint 校验分别生效；候选只作为请求输入，未替换真实响应。报告目录与提取流程已实际验证成功。

## 历史失败事实（保留）

第 22 轮：主会话在 `Hongguo_TV_API34` / `emulator-5554`（Android 14）中央运行。JUnit XML 为 `app/build/outputs/androidTest-results/connected/debug/TEST-Hongguo_TV_API34(AVD) - 14-_app-.xml`；原报告 timestamp 为 `2026-12-06T17:37:38`（XML 未标时区），1 个用例、1 个失败、耗时 15.731 秒。下表取自同次 `HongguoLiveRead` 日志，仅保留安全字段。

| 读取 | 安全观测 | 结果 |
| --- | --- | --- |
| 推荐/分类/搜索首屏 | 分别 4 / 15 / 6 条；Recommendation / Category / SearchApp 游标 | PASS |
| 搜索建议、热门发现 | 10 条建议；3 个猜你想搜、2 个热搜榜 | PASS |
| 默认榜单 | 11 条、5 个榜单选择器、Rank 游标 | PASS |
| 雷达 | 4 类榜单共 400 条；809 条飙升数据 | PASS |
| 新剧、日历 | 分别 12 / 15 条；NewSeries / Subscription 游标 | PASS |
| 推荐/分类/搜索续页 | 分别 3 / 15 / 18 条；返回有效对应游标 | PASS |
| 详情 1 | 80 集、0 演员、16 个相关作品 | PASS |
| 详情 2（演员探查） | 100 集、0 演员、0 个相关作品 | PASS |
| 演员作品 | 本轮详情、建议、默认榜单均未提供可用演员 ID | BLOCKED: NO_ACTOR_IN_CURRENT_RESPONSES |
| 报告导出 | 原实现写 `.test` APK 私有目录触发 ENOENT，遮蔽最终聚合断言 | 首轮 FAIL；修复后中央执行不再出现写入错误 |

该轮共完成 14 次领域读取。报告路径修复后，当时的演员依赖缺失仍应继续使该轮整体失败；未通过更改断言、虚构演员 ID 或吞掉错误来宣称该轮完成。

后续中央反馈：报告写入错误已消失；Gradle connected 结束卸载了 debug target，导致事后 `run-as` 为 unknown package。为保留 JSON，改用上述编译、MCP 安装、手动 instrumentation 流程。演员取样优先沿用原返回数据，无 ID 时增加一次实际演员榜读取及一次演员作品读取；最坏由 14 次增至 16 次，继续保持严格断言。此改进的实际运行结果见下段。

第 27 轮中央反馈：手动 runner 的 14 次实际读取均通过；本轮 5 个榜单 selector 未包含演员父子节点，所以 `ranks.actor` 为 `BLOCKED:ACTOR_RANK_SELECTOR_MISSING`，`actor.works` 仍为 BLOCKED。JSON 已成功提取，确认报告路径问题已解决。本轮没有完成演员作品接口读取，不能把缺少入口当成演员接口失败，也不能算其通过。下一轮可用受控显式候选真实请求，默认断言及至多 16 次预算保持不变。

第 29 轮中央反馈：使用最后显式候选实际读取演员作品，真实响应已通过身份一致、姓名非空和作品非空检查，但后续通用 `Drama` 校验将 opaque hint 误当数值播放 ID，触发 `DRAMA_VIDEO_ID`，该轮整体失败。随后依据现有 mapper/协议回归将 metadata hint 与播放目录 ID 分别验证，并新增安全格式计数；未改变网络映射和实际播放 ID 要求。该轮失败事实保留，修正后的最终通过证据为上面的第 33 轮真实报告。

## 未覆盖与保留限制

- 本轮无演员榜 selector，未实际请求该入口；演员作品使用显式候选真实验证，未证明默认数据中的演员发现路径。
- 第 33 轮报告为显式 `liveReads=true`；默认 Assume 跳过行为不由这份报告证明。
- 本轮设备是 Android TV API 34 模拟器；实体 Android TV 设备网络与协议差异不由此证明。
- 本测试不覆盖 UI、账号登录、播放/媒体解密和用户互动写请求，不能替代对应验收。
