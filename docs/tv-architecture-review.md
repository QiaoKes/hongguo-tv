# Android TV 架构与依赖审查

以 main@7275011 的 Android 入口为产品基线，源码行号按 v2@b8537bd。建议保留 Kotlin、Compose、单主 MPV、稳定 Surface 和媒体租约。首先减少每次切换必须等待的工作，再决定是否拆模块。本文列出结构风险和方案，耗时、内存及掉帧需要设备采样。

## 当前结构

main 的 android/app/src/main/java/rocks/aston/hongguotv/MainActivity.java:100 创建 WebView，播放桥在 src/mpv 的 MpvPlayerBridge.java，页面逻辑位于 core/cmd/hongguotv/ui。v2 的 app/build.gradle.kts:81、feature/build.gradle.kts:25、core/build.gradle.kts:24 显示三个 Gradle 模块单向依赖，无模块环。core 同时导出 Compose 和数据接口，feature 仍直接处理应用更新 HTTP。无需恢复旧 Go 服务或 WebView 页面。

```mermaid
flowchart TD
    A[AppContainer / AppRoot] --> B[feature 页面与 ViewModel]
    A --> C[core 账户与数据仓库]
    B --> C
    B --> D[PlayerViewModel]
    D --> E[PrefetchLane]
    D --> F[NativeMediaRepository]
    E --> F
    F --> G[NativePlaybackResolver]
    G --> H[签名 JSON 配置]
    G --> I[Kotlin 规则与来源]
    F --> J[磁盘与回环服务]
    D --> K[MpvPlaybackController]
    K --> L[JNI / MPV]
    L --> J
    L --> M[Surface]
```

## 优先级与处置

| 级别 | 代码证据与影响 | 建议及验证 |
|---|---|---|
| P0 | 本次静态检查未证实阻断或数据丢失 | 账户切换、权限变更和升级迁移仍需独立验收 |
| P1 | PlayerViewModel.kt:290–306 在锁内保存进度、取目录、读历史再接管媒体。NativeSeriesRepository.kt:19–30 会访问远端。即使有媒体也可能等待详情 | 同一账户版本、内容类型、剧集及权限有效时复用已取得的目录。缺集、过期或权限不明回源。分别统计详情请求次数和首帧 |
| P1 | AppRoot.kt:177 与 PlayerViewModel.kt:699–702 只指定正向目标。PrefetchLane.kt:87–92 可等待在途请求 1200 ms | 快速反向优先复用上一源，保留一个预取执行位。比较复用、取消和接管实际等待，再决定等待上限，避免重复下载 |
| P2 | NativeMediaRepository.kt:53、359–377 与 CencMp4.kt:14 默认 512 MiB 为缓存淘汰目标，活跃读者、租约和未完成任务不可淘汰 | 这是磁盘媒体数据量，不能据此推断 RAM。低空间时先停止额外整集预取，连续切换检查磁盘峰值、闲置回落、租约及读者数 |
| P2 | AppRoot.kt:85–89 同时收集完整播放器、首页、账户状态，进度更新可能扩大重组范围 | 先采 Compose 重组计数。根层仅订阅路由、全屏、浮层等必要字段，进度留给播放器，验证返回时续看卡位置正确 |
| P2 | AppContainer.kt:101–114 在 ready 前顺序初始化设置、账户、手机输入和安装权限，规则检查和 TV 频道工作在 ready 后。升级时校验原生配置 | 分新装、已有签名规则升级、普通重启测首个可交互焦点。先检查手机输入与安装权限是否允许延后，保留迁移和账户顺序 |
| P3 | feature/settings/platform/PublicUpdateHttp.kt:5–8 与 core 网络代码分别依赖 OkHttp，AppContainer.kt:57 也直接传递媒体客户端 | 后续将更新传输归入数据层，保留独立 Cookie 策略。重复声明依赖本身不足以证明重复打包 |

## 推荐结构

```mermaid
flowchart LR
    A[遥控器与自动连播] --> B[当前播放意图与版本]
    B --> C[会话内有效目录]
    C -->|缺失或失效| D[远程目录]
    D --> E[目标剧集]
    C -->|命中| E
    E --> F[前台与相邻候选共享媒体仓库]
    F --> G[按需解析与有界缓存]
    F --> H[单主 MPV / JNI / Surface]
    H --> I[播放器局部状态]
    I --> J[进度与历史顺序保存]
    I -->|仅路由相关变化| K[根页面]
```

先在当前模块内收窄状态和生命周期。PlayerViewModel 保留播放意图、历史顺序与源版本校验，评论和弹幕按源取消。仓库负责同请求复用与租约，控制器独占原生生命周期。切换成功或停止完成才可回收旧租约，取消候选不能误杀前台读取。保留 MpvPlaybackController.kt:237 的原位替换及 :742–766 的停止确认。MpvState.kt:106 的就绪条件用于判断输出状态，真实首帧需关联目标画面。

## 跨语言与依赖决策

| 组件 | 结论、成本与收益 |
|---|---|
| MPV、JNI、FFmpeg | 固定保留。设备硬解策略见 MpvPolicies.kt，源码和补丁见 [重链接说明](mpv-library-source.md)。减少高频 JNI 属性读取前先测调用次数，保留输出与旧源事件校验。按 ABI 分发成本中等，需保留通用旁加载包并验证各 ABI 的升级和签名 |
| Rhino 与 JS 规则 | 已删除，改用 Kotlin 与签名 JSON。现有手机输入页面仅供手机浏览器使用。 |
| Bouncy Castle、ZXing | 保留。SignedRuleVerifier.kt:5–6 用于 Ed25519，QrImages.kt:3–6 用于二维码。替换前需覆盖旧签名与真机扫码。单纯换库没有已测收益 |
| Coil、OkHttp | 保留。DiscoveryRoute.kt:520 约束列表图，SharedPlayerStage.kt:124 可能解码全屏封面。未发现业务层统一的 ImageLoader 预算。先统计图片峰值与回滚命中，再按低内存机型调整，避免二级缓存。MediaTransport.kt 与 RuleHttpClients.kt 的传输、账户隔离应保留 |
| 构建和测试工具 | Python 验证及发布配置。Node 仅用于可选品牌素材生成。 |

## 迁移前的包体实测

本次基线 app/build/outputs/apk/debug/app-debug.apk 为 84,961,210 字节，SHA-256 为 `5fb8f35f8a626a1a88b6798a9b50e321142a9f24d8cb70fa13625f9be2d40bde`。使用 `unzip -lv` 读取条目，以下原生库均按原长保存。

| ABI | libmpv.so 字节 | libhongguompv.so 字节 |
|---|---:|---:|
| arm64-v8a | 12,373,648 | 423,016 |
| armeabi-v7a | 11,746,596 | 262,908 |
| x86_64 | 15,816,336 | 403,544 |

两份 JS 压缩后合计 77,560 字节，未计 Rhino 的 DEX 代码。移除脚本的收益需用等配置 release 对照包测量。三个 ABI 同装于一个包，不代表进程同时加载三套库。本文未将 debug 包大小换算为内存或启动速度。
