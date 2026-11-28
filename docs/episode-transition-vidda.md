# Vidda C3 Pro 切集优化与验证

2026-11-29，Android 14 / JUOS 2.09.0.P1228。继续使用已验证的 `vo=mediacodec_embed`、`hwdec=mediacodec` 硬解直出，不改 HDR。

## 官方 APK 的参考实现

对用户提供的红果 APK 做定向静态分析，找到以下调用链：

- `FeedAdapter.R(boolean)` 提前请求后续条目的 VideoModel；`N4()` 将已知媒体加入 MDL 预取任务。
- `vb5.m0.onLoadProgress` 将下载进度与相邻集对应起来，首段缓存达到阈值后触发 `ib5.k` 的 `onNextPreloadFirstRangeSuccess`；预取完成也会触发准备。
- 相邻集准备任务 `adapter.c.run()` 检查目标 holder 的 Surface，区分 `PlayerHandlerExt.f`（current）和 `.g`（next），必要时另建 next player，然后调用目标 holder 的 `z2(nextPlayer, source)`。
- `sb5.b` 还实现按 key 保存、取出播放器的共享池。

因此，官方实现除了提前下载，还会提前准备下一播放器。静态代码不能证明每次实际同时运行两个硬件解码器；其中相邻集准备方法的反编译存在控制流警告。配置类默认的后续 3 条、每条 5 MiB、准备门槛 512000 字节可能被运行时实验配置覆盖，不能作为实机常量照搬。

## 本次改动

1. 原位换源原先仅允许软件解码，C3 Pro 的自动硬解每集都要显式 stop，再等回复和事件排空。现在健康的同一硬解直出配置可在原 libmpv 和 Surface 上直接 `loadfile ... replace`；保留旧集结束、新集开始、加载完成和播放重启的事件边界。
2. 当前集出现画面、稳定播放且原生绑定可复用后，下一集完整文件预下载由 12 秒提前到 1 秒；仍仅准备紧邻下一集，缓冲或暂停时取消未完成的完整文件下载。
3. 同剧的完整文件切集也保留可复用绑定，避免前端提前清空源触发 stop。默认前台 Range 已保留旧源，该项主要补全完整文件路径。
4. 历史已读取、同账号同剧、明确选择集号且从零播放时，手动切集不再等待上一集记录写盘；历史写入仍按原队列顺序执行，恢复历史路径仍等待。

这次保持一个播放客户端，切换时仍会顺序关闭旧解码器、初始化新解码器，没有实现官方的 next player 提前 prepare。网络未就绪或硬解初始化仍可能留下间隔，不能承诺零等待。

## 独立实机探针

使用与项目相同的固定 libmpv、实际显示 Surface、AudioTrack 和强制硬解参数测试，不构建或安装产品 APK。探针将 `FILE_LOADED` 后的 `PLAYBACK_RESTART` 作为输出恢复时间点，50 毫秒非阻塞轮询；该时间不是屏幕光学测量，也不包含应用取源、历史保存及前端封面阶段。

| 本地媒体场景 | 直接换源，6 次中位数 | stop + 回复/事件排空后换源，6 次中位数 |
| --- | --- | --- |
| 原始 1922×1080 HEVC 与该文件副本交替 | 约 308 毫秒 | 约 390 毫秒 |
| 原始 HEVC 与竖屏 H.264 交替 | 约 405 毫秒 | 约 617 毫秒 |

另通过 `end=1.2` 产生 keep-open EOF，连续交替换源 6 次，验证完成后继续播放的事件边界。总计 30 次切换均恢复到 `mediacodec_embed` / `mediacodec`，读取的 `frame-drop-count=0`，没有解码错误；旧条目 `END_FILE` 先于新条目 `START_FILE`。

这里只验证了原生换源机制及代码回归。完整 MPV APK 的自然连播、快速上下集、补帧和超分观感仍需最终构建后验收。

原始日志、探针源码和 APK 定向反编译证据保存在本机 `cleanyourtv/backup/playback-check-20261129-episode-transition/`。应用诊断的 `last_stop_fence_ms`、`load_to_file_loaded_ms`、`load_to_output_ready_ms` 以及前端 `playbackTiming` 可用于后续端到端对照。

## 0.2.187 跟进

完整 APK 实机反馈仍有可见加载，本轮补上两项可由代码和回归验证的多余等待：未完成的 full 预下载不再让前台先等 1.2 秒再取消，改为立即让出资源；前台 Range 解析可直接采用同键的有效完整文件缓存，覆盖回看上一集时前端没有下一集预取任务可接管的情况。未完成、失败、过期或缺失的文件不复用，后台 Range 准备保持独立。

复核发现原位切集在 PLAYBACK_RESTART 接管时先清除 inPlaceReplacement，现有 50ms 起播进度探针会正常启动；不能把该标记认定为额外 500ms 等待的原因，因此本轮没有修改它或放宽首帧、时钟及 Surface 安全边界。上述改动仍是单客户端换源，网络未缓存和解码器初始化的间隔需用新 APK 继续实机确认，未宣称零等待。
