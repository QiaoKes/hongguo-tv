# Research: upgrade fixture blank covers and bounded cleanup

- Query: 用户截图历史卡片「升级验收样本乙」无封面是否为图片故障；定位两个游客升级样本的来源，给出仅清理本次人工样本的方法。
- Scope: mixed — 当前源码、仓库外旧 TV 源码导出、仓库外升级验收脚本及只读快照；无设备操作。
- Date: 2026-12-07

## Findings

### 1. Blank covers belong to explicit synthetic guest fixtures

外部 `/Users/saki/Downloads/hongguo-tv-reference/upgrade-probe/guest_http_fixture.py:20–24` 固定两组身份：

| 样本 | series_id | video_id | 原始 cover | 原始 cover_fallback | 所属 |
| --- | --- | --- | --- | --- | --- |
| 升级验收样本甲 | `7351234567890123456` | `7351234567890123457` | `""` | 缺失 | 游客 `owner_id=""` 的历史与收藏 |
| 升级验收样本乙 | `7351234567890123466` | `7351234567890123467` | `""` | 缺失 | 游客 `owner_id=""` 的历史与收藏 |

该脚本 `:235–255` 先核验游客，再通过旧 TV 的本地 HTTP API 写 progress/favorite。写入的 drama 只有 series_id/title/episode_count，未提供真实封面；甲保留 1.001 秒精度，乙提供末集完成态。这不是上游真实目录返回的剧集。脚本 `:136–149` 核验 guest/library namespace；`:267–269` 保存最终样本；`:271–285` 重启后只读验证。

本子代理实际只读 `native-fixed-migration.zip` 中的 `files/hongguo-tv/library.json`，只输出上述两个合成 ID、标题及 cover 字段：两项均 cover 空字符串、fallback 缺失，历史/收藏时间均大于零，owner 为空。快照 SHA256 为 `9e97c138891772441765785cb3a3fc6ca90272a55572b219337a7b8f43473aba`，与已有升级报告一致。没有读取/打印真实会话、凭据或签名 URL。

对 `app/src/main`、`core/src/main`、`feature/src/main`、native 和 scripts 搜索这两个标题/ID无匹配：样本来自本次模拟器应用数据，不是正式 APK 中硬编码的目录或占位业务。

### 2. Current and old TV reserve the same plain poster area

- 当前 `core/src/main/kotlin/rocks/aston/hongguotv/core/designsystem/Posters.kt:116–128`：图框在加载/无图/最终失败时保持 `#2D2E36` 背景；真实 primary 失败且有 fallback 时切换 fallback；空 cover 且无 fallback 时没有可解码图片，保留灰框。
- 旧基线外部导出根为 `/Users/saki/Downloads/hongguo-tv-reference/ui-review-baseline-dbe3517/`。其 `core/cmd/hongguotv/ui/app.js:4047–4061,4086` 建立 library poster；`:4460–4477` 的 `setCover` 使用 fallback 或 cover，空值/失败时移除 src/alt 并标记 is-empty；没有额外错误图标、重试按钮或说明。
- 旧 `core/cmd/hongguotv/ui/app.css:722–727` 的 library img 仍保留 2:3、10px 圆角和 `#2d2e36` 背景；`:995` 保留 poster wrapper。此处静态行为与当前灰色占位相同。

因此截图的这张空图不能证明真实 CDN/Coil 加载失败。它证明该测试记录没有真实图片。无需为此新增可见解释、图标、按钮或自动抓取假身份的元数据。不能将这一结论扩大为所有真实封面已验证；真实网络失败及 fallback 行为仍按独立测试/实际页面证据判断。

### 3. Safest cleanup uses existing per-entry UI mutations

建议主会话保存现有升级快照和报告后，在当前已安装生产包中执行：

1. 确认「我的」为游客，仍为 `RequestContext.ownerId=""`。如果已经登录，停止清理，不在其他 owner 上操作。
2. 历史 → 管理 → **仅**为以上两个精确标题的卡片点击「移除」，不按「清空」。观察两条从历史消失，其他真实条目保持。
3. 收藏 → 管理 → **仅**移除相同两项；历史与收藏先后顺序可交换。若没有某条，不制造记录。
4. 退出管理，核对历史只剩原真实条目，收藏中合成样本消失，重启后仍保持。若主会话需要严格字节级证明，可另用已有 snapshot-only 同签探针取得清理前/后快照，比较其他 namespace；本研究未执行设备步骤。

代码依据：

- `feature/.../library/LibraryRoutes.kt:96–98,131–137`：管理动作和每条移除按钮是原有产品入口。
- `LibraryViewModel.kt:173–186,195–205`：单条 remove 仅在管理状态、当前已显示 ID 内有效，传入 `setOf(seriesId)`；账号 context 被捕获，完成后检查 context/query；与 `clear` 分开。
- `core/.../library/NativeLibraryRepository.kt:118–129`：历史/收藏走 `store.remove` 的本地提交；历史同时发布该 ID 的移除事件，保持继续观看状态一致。
- `LibraryStore.kt:69–92`：只修改匹配 ID 的对应 membership；HISTORY 清该 entry 的进度/时间，FAVORITES 只清 favorite_at。guest 分支不会进入 hidden/outbox/sequence 逻辑。`:177–179` 在历史/收藏/点赞都归零后自动从 entries 去除该项，其他记录及未知字段经原 codec 合并保留。
- `LibraryCodec.kt:122–125`：guest 的唯一文件是 `files/hongguo-tv/library.json`；账户目录分离。`LibraryStore.kt:15–23` 按 context/owner 校验。
- `NativeLibraryRepository.kt:206`：guest 不唤醒同步；不存在对这两个 fake ID 的远端取消收藏写入。
- `AtomicJsonStore.kt:51–69`：原应用原子提交与校验，不需要从 shell 直接改私有 JSON。

此方案避免自己解析/重写 cloud uint64、tombstone、pending、未知字段，不触及两个未激活账户 fixture、旧凭据、搜索、统计、偏好、native migration marker 或任何真实记录。不要借清理这两条记录删除整个 `library.json`、清应用数据、卸载生产包，或回滚旧 snapshot 覆盖后续真实播放进度。

### 4. Existing probe does not implement cleanup

外部 `upgrade-probe/src/rocks/aston/hongguotv/upgradeprobe/UpgradeProbe.java:39–52` 只支持 snapshot / seed-inactive / configure-old-preferences，两个写入 mode 要求旧版本154；当前155不能调用它们。`:52` 会拒绝不支持的 mode。不得假称已存在 cleanup mode，也没有必要为四次本地 UI 移除新增一次性权限入口。

### 5. Actual bounded cleanup recorded by the main session (build12)

主会话随后在 build12 已安装原生 UI 的游客命名空间执行上述单条「管理 → 移除」，没有调用清空、卸载、清应用数据或直接改私有 JSON。仓库外证据 `/Users/saki/Downloads/hongguo-tv-reference/ui-review-integration-20261207/fixture-cleanup-build12.json` 已由本子代理只读复核，SHA256 为 `1d449a91a8e2f352bb3a00e00f6349d70795a129daf8160e9c7c4d714632c4e4`：

| 局部动作 | 实际证据 | 限定 |
| --- | --- | --- |
| 历史移除乙、再移除甲 | raw record0 显示6部及乙；record1显示5部及甲；两次操作均定位对应样本的「移除」 | 主会话实际回报最终4部，仅剩四部真实已观看剧；JSON顶层 afterHistory=4。当前五条raw记录未单列最终History4的层级，不将该metadata冒充独立最终层级 |
| 收藏移除甲、再移除乙 | raw record2为2部且两样本；record3为1部仅乙；record4为「还没有收藏的短剧」空态；顶层afterFavorites=0 | 证明该游客收藏样本均已不可见，不扩大为已登录账号远端取消收藏 |
| 已有升级证据保留 | 本子代理重新计算 native-fixed-migration.zip 为 `9e97c138891772441765785cb3a3fc6ca90272a55572b219337a7b8f43473aba`，fixed-snapshot-comparison/safe-summary.json 为 `25f4eb6db5103a50d918a289a24425d3addd53b14f943039c51e406a7fbaba7e` | 与原记录一致；未重新证明当前设备全部账户/uint64/outbox逐字节不变 |

这次操作关闭的是本次游客 history/favorite 的两个人工样本清理。它不是最终干净检出 APK 的验证，也不是全部真实图片网络路径、所有账户数据、统计或搜索样本清理证明。设备操作归主会话；本子代理只读证据并更新本报告。

## Files found

- `upgrade-probe/guest_http_fixture.py`（仓库外）：固定游客样本、自然数据守卫和旧真实 HTTP 写入/重启回读。
- `upgrade-probe/native-fixed-migration.zip`（仓库外）：含完成修复后的原生升级快照；两样本的原值证据。
- `upgrade-probe/src/.../UpgradeProbe.java`（仓库外）：既有同签、版本受限的 snapshot/seed/config instrumentation。
- `research/upgrade-probe.md`：本任务既有脱敏升级验收方法与快照身份。
- `core/.../library/LibraryStore.kt` / `LibraryCodec.kt`：namespace、membership 和精确持久状态。
- `core/.../library/NativeLibraryRepository.kt`：本地原子提交、历史移除事件及 guest 无远端同步。
- `feature/.../library/LibraryRoutes.kt` / `LibraryViewModel.kt`：管理、单条移除和 owner/query 门禁。
- `core/.../designsystem/Posters.kt`：灰色图框、primary/fallback 加载。
- 旧基线 `ui/app.js` / `ui/app.css`（仓库外）：原 library 无图呈现。

## External references / versions

仅使用本地一手源码与已验证快照，无新增网络资料。旧 TV UI 对照 commit `dbe3517887cb53556340bcdb549e4fda80b18e8f`；升级 snapshot package `rocks.aston.hongguotv.mpv`、native versionCode155。引用的 APK、原始 JSON 和探针均不复制到仓库或最终源码包。

## Related specs

- `.trellis/spec/android/index.md`：测试 fake 不能成为正式业务；设备/账号证据与静态检查分开。
- `.trellis/spec/android/data-and-upgrade.md`：guest owner 为空、每 owner 存储隔离、未知 JSON 字段保留、uint64 精度、原子 mutation，不通过卸载/重置修复升级。
- parent PRD R4/R8/R11/A5：数据保留、同签覆盖升级、原始验收材料仓库外保存。

## Caveats / Not Found

- 本子代理未操作模拟器、未执行任何数据 mutation、未调用 ADB/Gradle、未生成新探针，也未修改产品实现。
- 原字段来自固定升级快照；清理动作及局部页面结果由主会话 build12 实测并保存，见第5节。最终History4仅在该JSON汇总和主会话回报中，未单列raw层级；不能因此扩大为全部数据逐字节复验。
- 仅建议删除这两个有来源证明的游客 history/favorite 记录。未授权扩大为清理所有合成账号、搜索词或统计验收数据；后者可能影响已有精度与升级取证，应独立评估。
- 旧 UI 的无图行为来自静态一手源码，不是本轮相同视口重新运行旧包的截图证明。
