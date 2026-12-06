# MPV 媒体预取与主硬解器复用

## 0.2.192：单路主硬解器

Vidda C3 Pro 上的同源、同时间戳对照发现：第二个并发 MediaCodec 实例即使输出
相同像素，最终投影画面也会发灰；停止旧实例、调整 Surface 显隐或优先级均未恢复。
独立 Android MediaCodec 探针也能复现，因此无法通过修改 WebView 遮罩或 MPV 伽马修复。
厂商内部显示资源分配的具体实现仍未完全确认。只保留主实例并 flush 的原生探针连续
三次维持正常画面，flush 等待期间上一帧仍保留。后续整包验证记录见下文。

现改为一个 MPV client、一个 Surface、一个主视频硬解器：

- Go 的整文件／Range 缓存照常工作，推荐候选仍优先于下一集。
- 新增 `prefetch-file URL` 命令复用 MPV 的异步 demux opener，提前打开并缓存候选媒体；
  不创建视频解码器、音频输出或额外 Surface。空 URL 只取消后台预取。
- 正常 `loadfile ... replace` 由原生 `open_demux_reentrant` 按精确 URL 接管预取，
  不添加播放列表项，也不会让下一集在 JS 确认之前自行播放。
- `vd-lavc-mediacodec-reuse=yes` 仅用于 `mediacodec_embed`。旧过滤器正常销毁时，
  flush 健康的 AVCodecContext，交给同一 VO 管理。新流必须具有相同解码器、设备、
  初始化 extradata、尺寸、位深、色彩参数与解码 AVOptions，才复用该 context；
  任一项不兼容时先释放旧硬解器，再创建新硬解器。错误恢复路径不缓存失败实例。
- 缓存最多一个解码器，VO 销毁时释放；显式 stop 取消 force-window，退出不保留硬解资源。
- JNI 通过库导出能力标记启用新命令和选项。未带补丁的 ABI 不调用扩展 API。
- 预取不宣称已显示第一帧：`isPrepared` 返回 false。健康主 Surface 通过原有原地换流
  能力保留上一帧，免于重新显示模糊封面；新会话仍须通过来源边界、restart 和硬解输出检查。

未调整 HDR、色彩范围、gamma、投影仪画面设置或视频尺寸，直通硬解输出保持不变。
补丁见 `scripts/mpv-patches/0002-mediacodec-primary-decoder-reuse.patch`。
C 兼容性测试使用真实 libavcodec context 验证尺寸／SPS／色彩／位深／选项变化均拒绝复用。

### 0.2.192 构建与实机验证

2026-11-29，GitHub Actions run `46229978495` 构建 commit `fd9700b` 成功。
APK 为 49,577,263 字节，版本码 142；原证书的 v1/v2/v3 签名均通过，已从 0.2.191
覆盖安装到 C3。该产物的 arm64 MPV SHA-256 为
`72e9c2df86414895279474eadc182b0bf933443aff0ca91325409c1bc7cafc12`。

从最终 APK 提取的库执行三次 HTTP 换流：每次均在切换前发出候选媒体的 Range 请求，
日志确认接管预取及复用主 MediaCodec；系统资源记录中的硬解器 client ID 全程一致。
固定同源、同时间戳画面的区域 RGB 均值保持稳定，未复现第二并发实例的抬亮、发灰。
此次探针的加载至 restart 为 196–207ms，包含关键帧到指定位置的解码，不能作为实际
应用切集的光学首帧耗时或零间隔承诺。此前也验证了结尾 EOS 后 flush，以及 1920 与
1922 宽视频之间按不兼容参数重建，未强改尺寸。

本地 1,079 项 JavaScript 测试、68 项 Python 测试（另 3 项跳过）、Android 单元测试及
lint 通过，GitHub CI 通过。安装后用户现场确认“可以了，没啥问题”，随后要求停止测试。
保留现有硬解直出、HDR 与投影仪设置；本轮没有独立测量光学帧间隔或 MEMC／超分的活动状态。

## 历史方案及验证记录

以下为旧双实例方案的研究与版本记录，已由上述单实例实现取代。

## GitHub 实现核查

2026-11-29，目标为 Vidda C3 Pro、Android 14、MediaCodec 硬解和 `mediacodec_embed` Surface 直出。

最接近的是 MIT 许可的 [media-kit 短视频 Seamless 示例](https://github.com/media-kit/media-kit/blob/16ea5564266ae7e6a53df62c6cff4ba69e9288d9/media_kit_test/lib/tests/09.seamless.dart#L30-L130)。它提前创建相邻视频的 Player 和 VideoController，执行 `open(play: false)`，翻页时播放已存在的实例。示例禁用了音轨；Android 默认 GPU/Flutter 纹理输出，因此只能参考它的有限实例池与预热调度，不能原样用于本项目。这里没有引入 Flutter，也没有复制该示例代码。

另外核查了几个容易混淆的结果：

- [mpv #13284](https://github.com/mpv-player/mpv/issues/13284) 因报告者确认样本自身带黑帧而关闭，不能作为跨视频无缝功能已实现的证据。
- [mpv PR #10748](https://github.com/mpv-player/mpv/pull/10748) 和 [#13296](https://github.com/mpv-player/mpv/pull/13296) 均未合并，处理的是同一文件循环，不是下一集解码预热。
- [mpv #6437](https://github.com/mpv-player/mpv/issues/6437) 及其中的队列脚本主要处理地址解析、播放列表和缓存，没有提供 Android Surface 直出的视频预热交接。
- 原生 EDL 可拼接静态时间线，但本项目固定版本的 [分段解码逻辑](https://github.com/mpv-player/mpv/blob/78d43740f52db817d98bcf24fb30a76ab6fa13ff/filters/f_decoder_wrapper.c#L1039) 会在源 codec 对象变化时重新初始化解码器；独立 MP4 即使都是 HEVC，也不能据此保证无缝。动态推荐还需要额外的时间线更新机制。

没有找到可直接移植、同时满足本项目直出方式和带音频交接要求的完整组件。采用现成的双会话预热思路，先改本项目的 Android 集成层，保持固定的 MPV 内核和解码配置。

### `prefetch-playlist` 文档校正

不能把该选项说成“只打开 URL，不缓存视频数据”。固定 MPV 版本的 [loadfile.c](https://github.com/mpv-player/mpv/blob/78d43740f52db817d98bcf24fb30a76ab6fa13ff/player/loadfile.c#L1177) 已启动 demux 预取；上游 [PR #16499](https://github.com/mpv-player/mpv/pull/16499) 于 2025-07-05 合并，删除了旧文档中的错误描述。准确的限制是：它没有提前建立下一视频的硬解器并准备真实输出，而且触发受当前文件读取进度与播放列表预测约束。

## 验证范围

预热就绪需要真实的 MPV 输出状态，不能只检查下载完成或 `FILE_LOADED`。`PLAYBACK_RESTART`、输出配置和播放时钟均不等于投影屏幕的光学首帧测量。画面交接、声音连续性及投影仪补帧、超分效果仍分别验证，不能仅凭一次就绪事件宣称零间隔。

## 0.2.189 的接入

Android 集成层保留两个独立 libmpv 客户端和 SurfaceView，同时最多播放当前视频、预热一个候选。前端沿用现有文件缓存，下一推荐优先，缺少有效推荐结果时才预热下一集。备用实例静音、暂停且隐藏，完成真实输出准备后才能接管；取源或解码预热尚未完成时不额外阻塞前台。

接管匹配媒体地址、起始位置和解码模式，前端另校验账号、代次、剧集、VID、清晰度、推荐列表、历史起点及缓存期限。备用实例最长保留 90 秒，失效、后台、模式变化、输出失败或 Surface 丢失时取消。预热事件不会修改当前页面、进度或播放记录。命中实际就绪的预热实例时跳过低清剧集封面，首帧、播放时钟和音频释放保护继续生效。

### AudioTrack 多实例修复

独立设备探针确认：原固定库的两个 AudioTrack 实例共享 JNI 字段，一个实例停止时会清空另一个仍在使用的方法 ID，导致 `JNI DETECTED ERROR / mid == null` 崩溃；仅加 stop fence 无法解决。相同硬解、Surface 和媒体使用 OpenSLES 的三轮对照完整退出成功，作为隔离根因的证据，不用于替代产品音频路径。

采用上游 2024-11-06 的 [AudioTrack 多实例/多线程安全修复](https://github.com/mpv-player/mpv/commit/46fe3cded03a0505ad92830a5de7a98f1c5a592d)，对固定版本做最小 backport：锁内初始化及引用计数，最后一个音频输出退出后才清理共享 JNI 字段。补丁位于 `scripts/mpv-patches/`。

只有库导出 `mpv_hongguo_audiotrack_instance_safe` 时才开放双会话；未打补丁的库维持单会话。GitHub Actions 只重建 C3 使用的 arm64 库并按源码/补丁缓存，其他 ABI 沿用原固定库。补丁、构建脚本和库身份随 LGPL 对应源码包提供，不另建分支或标签。

### 0.2.189 构建与实机复测

GitHub Actions run `46220212689` 使用修复后的源码构建成功；补丁应用与反向检查均通过，库动态导出同时检查 Java VM 接口及安全标记。APK 为 49,585,764 字节，版本码 139，相同证书的 v1/v2/v3 签名均通过，并已在 C3 从 0.2.188 覆盖安装成功。

从该 APK 提取的 arm64 库在 C3 的原 AudioTrack 路径执行三轮完整探针，每轮七次交接，覆盖 HEVC/HEVC、HEVC/H264、alpha 隐藏和 hide，全部正常退出，`errors=0`，两实例均完成销毁；未复现旧库的 JNI 崩溃。输出记录为 `mediacodec_embed / mediacodec`，1922×1080 样本保持原尺寸。观察到恢复时的 Audio device underrun 提示，因此不能据此宣称声音零间隔。上述计时为输出状态/时钟观察，应用最终封面与双 Surface 交接的主观流畅度、MEMC/超分仍需现场观看确认。

### 0.2.190 Surface 隐藏修复

0.2.189 的应用现场验证发现花屏/停住：`SurfaceView.setAlpha(0)` 在窗口下方主要影响挖洞，备用解码 Surface 仍参与合成并覆盖当前画面。SurfaceFlinger 同时出现两路可见输出，备用 1922 宽缓冲进入 CLIENT 合成；用户确认现场异常。因此 0.2.189 不作为最终验收版本。

0.2.190 改为 `SurfaceControl.Transaction` 显式设置 Surface 根层 alpha，并在 Surface 创建、变化时重申状态。GitHub run `46221068706` 构建成功，原证书 v1/v2/v3 签名通过，C3 覆盖安装成功。安装后及后续播放的截图恢复正常，SurfaceFlinger 输出仅当前视频层，并为 DEVICE 合成。最终主观切换流畅度、音频及 MEMC/超分仍由现场观看验收；不得将本次截图当作光学帧间隔测量。

### 0.2.191 系统菜单返回焦点修复

2026-11-29 用户明确偶发白框的触发步骤：全屏播放时打开投影仪系统菜单，再返回应用。0.2.190 现场截图捕获整屏白色细框，按中键、界面刷新后消失。检查时未发现独立的可见系统叠加窗口；原生 WebView 的默认焦点高亮已禁用，仍有每次窗口获焦都强制 `clearFocus` 后重新申请焦点的逻辑。

0.2.191 保留已有 WebView 焦点，仅在输入法修复时强制重置；窗口返回后，若 DOM 焦点落到布局容器，则恢复已校验的原控件，保留有效按钮、弹窗和编辑器。原生播放的 `main-surface` 容器取消默认 outline，实际控件焦点样式保留。此次仅修改焦点恢复，不调整 MPV 解码或 Surface 输出。

1,078 项 Node 测试、127 项 Android JVM 测试及 lint 通过。GitHub run `46222469985` 构建 commit `056e347`，版本码 141，APK 49,586,328 字节，同证书 v1/v2/v3 校验及 C3 覆盖安装成功。用户连续多次打开系统菜单并返回，确认未再出现白框。这验证了该触发步骤的修复；不据此推断所有偶发焦点问题均已消除。现场资料保存在本地 `out/diagnostics/projector-menu-focus-20261129/`。
