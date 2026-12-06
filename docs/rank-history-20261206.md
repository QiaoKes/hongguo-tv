# 收藏榜、臻果榜对照记录（2026-12-06）

## 官方行为与现场接口

对照用户提供的官方 APK，以及匿名、只读的实时榜单响应。没有操作官方客户端 UI，不能据此保证不同账号或实验分组的榜单完全相同。

- 收藏榜 `ranklist_followed`：按红果累计收藏人数排序；卡片指标为 `rec_text_item.RecommendText`，例如“289万收藏”。
- 臻果榜 `ranklist_prestige`：按已开分真人剧评分排序；卡片指标也来自 `rec_text_item.RecommendText`。同一条记录通用 `score` 为 8.3，而榜单指标为“9.6分”，不能拿通用 score 代替。
- 两榜当前选中项均位于 `background_selector.inner_rows`，默认 `date_202611`（2026 年 11 月榜）。默认值由服务端的 `is_selected` 决定，不能按本机月份计算。
- 当前可选：`date_all` 总榜；2026 年 1—11 月；2025 年 1—12 月。选项随服务端更新。展示使用 `outer_text`，保留年份避免跨年月份混淆。
- 两榜当前选中节点没有 `panel_selector` 分类面板。其他未选中榜节点出现的旧面板不能当作当前榜的筛选条件。
- `background_selected_items`（榜期）和 `panel_selected_items`（分类）是独立请求参数。切换榜期时，官方清空旧分类。

官方反编译证据（本地诊断路径，不纳入仓库）：`VideoInfiniteFilterData.Companion.e` 分别解析 panel/background 并保留 isSelected；`SeriesRankTabViewModel.r/d0` 分别拼接、发送选择；`SeriesRankTabViewModel.I` 的 BACKGROUND 分支清空 PANEL；`VideoRankingListCardHolder.onBind` 直接显示 recommendText。

## 修复

Go、webOS 同步保留 background 选项和 selected 状态；UI 增加按年分组的榜期选择、筛选弹窗入口，并将服务端默认榜期固定到后续分页参数。切换榜单时清理旧榜期，切换月份时清理旧分类。榜单卡片使用榜单指标，合法的“数字+分”同步到当前列表评分，不改变详情及其他页面的通用评分解析。

验证覆盖独立月份参数、服务端默认项、跨年标签、总榜/旧月份选择、分类清理、Go/webOS 榜单指标与通用评分冲突、无效 ID。实时分别请求两榜默认、总榜、2026 年 10 月榜，均正常返回；原始响应仅留在忽略的 out/diagnostics 目录。
