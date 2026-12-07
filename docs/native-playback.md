# 原生播放策略、设备结论与来源

本页提取 `v2@dbe3517` 中仍适用于 Android 14+ 原生工程的播放结论，并与当前 Kotlin/JNI 对照。历史探针、历史已安装 APK、当前源码和本次最终产物是四种不同证据；历史设备结果不能自动转为新 Compose APK 的验收结果。当前完整验收见 [验收记录](native-validation.md)，构建与重新链接见 [MPV 对应源码说明](mpv-library-source.md)。

`dbe3517` 是源码检出基线，不是旧APK的构建标识。用于二进制与视觉对照的TV APK版本为 `0.2.204`，实际 `/status` 返回 `0.2.204-4838f86a358f9c75002a6003d229b14f8c28d8a7`；libmpv自身另按下面的上游提交与库摘要固定。

## 固定输入与补丁归属

| 输入 | 当前来源与约束 |
| --- | --- |
| libmpv | `media-kit/libmpv-android-video-build v1.1.11/default`；构建器提交 `1ecf5100ec0f75e1d0630f48851b85769c92eed2`，mpv 提交 `78d43740f52db817d98bcf24fb30a76ab6fa13ff`，FFmpeg 提交 `ea3d24bbe3c58b171e55fe2151fc7ffaca3ab3d2` |
| 完整对应源码 | [mpv_sources.json](../native/mpv/mpv_sources.json) 固定全部依赖归档、提交、SHA-256 与许可证入口；它们是实际构建输入，不依赖旧 Go/Android 工程目录 |
| 复用的基线二进制 | [binary-pins.json](../native/mpv/binary-pins.json) 固定 `0.2.204` APK SHA-256 `deba8ac36e10e7dd1a76ed5f5f05a1b457233ea2f8e43bed4e8b4d5e813cd6a5`；arm64 libmpv SHA-256 `72e9c2df86414895279474eadc182b0bf933443aff0ca91325409c1bc7cafc12`，必须包含两项安全标记；armv7/x86_64 为各自固定的上游库，不声明同样的扩展能力 |
| AudioTrack 生命周期 | [0001 补丁](../native/mpv/patches/0001-audiotrack-multi-instance.patch) 回移 mpv 上游提交 `46fe3cded03a0505ad92830a5de7a98f1c5a592d`；共享 JNI 字段在锁内初始化及引用计数，最后一个音频输出退出后才清理 |
| 主解码器与 demux 预取 | [0002 补丁](../native/mpv/patches/0002-mediacodec-primary-decoder-reuse.patch) 仅复用健康、兼容的主 MediaCodec，并提供 `prefetch-file`；不创建第二个视频解码器 |
| JNI | [bridge.cpp](../native/mpv/jni/bridge.cpp)、[布局解析器](../native/mpv/jni/media_codec_layout_parser.h) 及独立 [MIT 许可](../native/mpv/jni/LICENSE)；Kotlin 保留 [MPVLib](../core/src/main/kotlin/rocks/aston/hongguotv/MPVLib.kt) 类名与 17 个 native 方法 ABI |

不能将原版 arm64 库标为带本地补丁版本，不能仅凭 CPU 架构推断补丁存在。Kotlin 经 JNI 能力标记才使用扩展命令/选项。最终 APK 的 JNI、库摘要、源码包和构建清单必须对应同一组输入。完整 LGPLv3/GPLv3 文本、各依赖版权、源码取得与替换步骤由 [源码/重新链接材料](mpv-library-source.md) 保存，运行依赖审计见 [许可证说明](../licenses/README.md)；本页不替代对应源码包和应用内离线声明。

## C3 Pro：直接显示 Surface 与单主硬解器

当前设备门禁在 [MpvPolicies](../core/src/main/kotlin/rocks/aston/hongguotv/core/playback/MpvPolicies.kt)：制造商 `Hisense`（忽略大小写）、board `LASER_MICRO_3DTOF`、hardware `mt9952`，且用户选择自动解码、当前不是软件回退。门禁不按模糊型号或全部 MediaTek 设备扩大。

命中时 [MpvPlaybackController](../core/src/main/kotlin/rocks/aston/hongguotv/core/playback/MpvPlaybackController.kt) 使用 `vo=mediacodec_embed`、`hwdec=mediacodec`、`hwdec-codecs=all`、`vd-lavc-software-fallback=no`；有能力标记才设置 `vd-lavc-mediacodec-reuse=yes`。此路径要求实际输出为 `mediacodec_embed/mediacodec`。失败保留明确错误，不由绿帧、掉帧或已记忆的坏 profile 自动转成软解。用户明确选择的软件模式及其他设备继续使用原有 Android GLES 输出和受限的软件回退策略。

2026-11-29 的历史物理设备为 Vidda C3 Pro、Android 14/API34、JUOS `2.09.0.P1228`。原始 HEVC Main、8-bit、25fps 样本的编码宽为 1928，SPS 右裁剪 6，实际显示 1922×1080。同库/同媒体对照中，`gpu/mediacodec`、`gpu/mediacodec-copy` 与独立 MediaCodec 读回 YUV 均复现花屏；`mediacodec_embed/mediacodec` 正常，历史观测解码/渲染掉帧均为零。SurfaceFlinger 记录 `DEVICE` 合成及 1922×1080 buffer/source crop。该证据支持保留直接显示路径，但没有定位到某一条驱动 stride 或纹理导入实现。重新编码的 1920 视频能够播放不能证明“宽度本身是根因”。

直接显示时只按真实宽高比摆放 SurfaceView，不改有效尺寸、SPS、像素/色彩范围，不转码。`mediacodec_embed` 的缩放和叠层由 Android Surface 布局及 Compose 处理，不能套用 GPU 的滤镜/OSD 假设。“直出”描述应用主视频路径，不保证厂商内部绝无拷贝；可选 PixelCopy 装饰是另一项能力。未增加 HDR 色调映射或全链路 HDR 保证，历史 SDR 样本也不能证明 HDR。

同日历史对照还发现第二个并发 MediaCodec 即使输出同源同时间戳，投影画面也会发灰，独立 Android 探针可复现；调 alpha、优先级或停止旧实例不足以恢复。因此旧 `0.2.189/0.2.190` 双 MPV/双 Surface 预热方案已被单主实例替代。`0.2.192`（历史构建提交 `fd9700b`，版本码142，CI run `46229978495`）从原签名 `0.2.191` 覆盖安装；其上述 arm64 库执行三轮 HTTP 换流，记录同一硬解 client ID、demux 接管和主 MediaCodec 复用，区域 RGB 未复现发灰，用户现场确认正常。探针加载到 restart 为196–207ms，含指定位置解码，不能作为新 APK 切集耗时、光学首帧或零间隔承诺。厂商内部资源分配原因仍未确认。

历史补帧/超分为现场视觉确认，没有仪器数值；当前 Compose APK 的 MEMC/超分、硬解资源、画面色彩、叠层、长时间连续播放和最终音画同步仍须在物理 C3 复验。

其他保留适配在当前 `MpvPortraitAspectPolicy`：自动模式的 `MiTV4-ANSM0` 使用 `mediacodec-copy`；HEVC读回高度被夹到1088时，只有匹配源尺寸、竖屏、无旋转和方形像素等条件才修正显示比例，不修改码流或解码buffer。通用GPU路径仍对固定的已知坏profile、连续绿帧或实际掉帧作有界软件回退；C3直出门禁不参与该逻辑。这些是源码保留的策略与单测条件，不是本次已在对应型号上复验的结论。

## Surface、换源和音频

[AppRoot](../app/src/main/kotlin/rocks/aston/hongguotv/AppRoot.kt) 保留一个稳定的共享舞台，[MpvSurfaceHost](../core/src/main/kotlin/rocks/aston/hongguotv/core/playback/MpvSurfaceHost.kt) 持有唯一 SurfaceView。推荐与播放页共享同一控制器；页面叠层、输入焦点和播放输出分别管理。旧 CSS 黑底曾遮住正常的原生 Surface，这一历史问题提示必须检查实际最终叠层，不能用进度变化推断可见画面；当前没有保留该 WebView/CSS 修复代码。

所有 MPV 变更与事件归约在 Android 主线程；JNI 持有 Java Surface 的全局引用，直至 MPV 完成销毁。播放身份、源身份、playlist entry ID 与 Surface epoch 共同阻断旧回调。完整停止栅栏在 [MpvState](../core/src/main/kotlin/rocks/aston/hongguotv/core/playback/MpvState.kt) 要求 stop 回复、需要时的旧 `END_FILE`、两次安静的事件排空；超时或 Surface 换代不能继续复用旧绑定。Surface 在停止期间销毁先让停止边界收敛，再释放/重建；媒体租约也必须保留到旧 native 使用结束。

受限的 `loadfile ... replace` 快速路径只接受同为软件输出，或同为已适配的自动 `mediacodec_embed/mediacodec`，且旧会话健康、已就绪、同一有效 Surface/客户端、无停止栅栏、应用在前台、不是相同 URL reload。GPU 硬解、模式/输出变更、失败与 Surface 换代保留完整停止路径。自然 EOF 可以保留健康绑定；新源仍须通过旧源结束、新 `START_FILE`/`FILE_LOADED`/restart 边界，不表示并行解码。

原生兼容性键包括解码器、设备、初始化 extradata、宽高、位深、色彩及解码 AVOptions。任一不兼容先释放旧硬解器再创建新实例，失败实例不进入缓存，最多缓存一个 context，VO 销毁时释放。历史独立探针对原位换源观察到 HEVC同编码样本中位308ms、显式stop390ms，HEVC/H264交替405ms与617ms；这是 `FILE_LOADED→PLAYBACK_RESTART` 的50ms轮询结果，不含网络/准备时间，不是新应用端到端或光学测量。

当前全设备音频配置为 `ao=audiotrack,opensles`、`audiotrack-pcm-float=no`、`audio-samplerate=48000`、`audio-delay=0`，在实例初始化前设置。历史 Android6/ZIDOO 单设备听感曾采用+100ms，随后用户确认恢复0；该偏移已不适用，Android6也不在当前支持范围。保留 AudioTrack JNI 安全补丁不等于重新启用双会话。诊断须读实际 `current-ao`、采样率、delay、mute/volume；历史 AudioFlinger普通Mixer记录不能写为 FAST 通道或全设备音画同步通过。

`PresentationReady` 要求文件加载、有效已绑定 Surface、正的窗口/视频尺寸、期望 VO/HWDEC、`vo-configured` 与restart。它不是光学首帧。`END_FILE` 的真实原因/有符号错误与固定原生失败枚举保留，不能用等待超时覆盖提前发生的媒体、EGL或音频错误。公开诊断只给固定字段/枚举及有界数值，不输出原始 native 日志、上游URL、签名、账号或密钥。

## 片尾续播、确认与讨论

EOF 先处理真实下一集，再在单条 continuation lane 中核对相邻季。未完整的集目录不作“全剧结束”；未上线优先于矛盾的可播标记，未确认的主选择器不能自动跨季。fallback/错误证据只能提供手动相关推荐，不弹追更/预约或启动自动播放。隐藏/后台 EOF 延后处理，旧任务即使不响应取消，也须完成清理后才能开启下一条 lane。

[PlayerViewModel](../feature/src/main/kotlin/rocks/aston/hongguotv/feature/player/PlayerViewModel.kt) 捕获当前源、账号及播放代次，按预约→追更→相关推荐推进。预约要求已登录、下一季待上线、有预约 ID 且未预约；追更只在专门播放器、已登录、明确连载、尚未追更时提示。每个确认默认焦点为“稍后/暂不追更”；确认写入须获服务端确认才推进，失败保留重试和取消。取消使该次写入尝试失效，并按原顺序进入后续步骤。换源、换号或离开后迟到结果不能关闭下一层或写到新上下文。

下一季预告仅在当前季最后一集实际播放、剩余时间大于0且不超过3秒、已呈现当前来源首帧并且全屏/前台/窗口获焦、没有遮挡面板时显示。它只读取已缓存季目录中的唯一严格相邻可播季，不发专用元数据请求，不占焦点或触发播放；媒体预取与EOF关系查询各自保留。

相关推荐来自打开当前源时的 `SeriesDetail.related`，过滤当前剧、空身份/标题、待上线及明确不可播项，去重并最多20项。专门播放器用底部海报横排；推荐 feed 不打开该面板。首图成功/失败或2500ms兜底与220ms入场等待并行，再等两帧和首卡真实焦点后通知 VM；VM 用单调时钟启动该 offer 唯一一次30秒倒计时。按键/指针、首卡失焦或窗口失焦永久取消本次倒计时，回焦不重启；手动选择仍限定于该 offer。UI 不另起计时器或从通用推荐接口造片尾数据。

评论抽屉宽度由共享 helper 统一计算，主视频与控制区按该宽度让位；评论发送仍为两行编辑区，扫码仅保留在原弹幕发送入口。评论单请求，回复按父 ID 单请求/游标；展开/收起与独立失败保留原路径。可见尾部和 DPAD 边界自动续页，不增“加载更多”；同游标立即停止，连续三页无新增有效 ID 也停止。收起、换源、关层或切号拒绝旧响应，失败暂停自动续页并保留显式重试。完整规则见 [分页契约](../.trellis/spec/android/paging-and-scroll.md) 与 [片尾契约](../.trellis/spec/android/player-completion-and-diagnostics.md)。

## 当前片源诊断

[PlayerDiagnosticGuidance](../feature/src/main/kotlin/rocks/aston/hongguotv/feature/player/PlayerDiagnosticGuidance.kt) 只解释当前请求的类型化事实，生成判断、最多两条建议和依据；不因此重试、解析新源或改变播放。`AppFailure.networkReason`、`httpStatus`、实际 `responseBytes` 和单层 `precedingRangeFailure` 由网络/规则/媒体边界提供。只有实际源请求阶段、HTTP200且已知响应字节为0，才判“上游空响应”；缺字节数、缺遥测、未采集掉帧不能当实测0。没有实际测量的单次请求耗时、重试次数或分阶段耗时保持未知。

`MediaRepository.diagnostics(mediaId)` 读取该活动端点的缓存/读取模式和本地 HTTP 状态；未知或已释放 ID 返回 null。Loopback 只记录实际发出的响应，最多24来源、保留30分钟；MPV 按当前 `target.media.id` 合入源快照，不读取全局“最近失败”，不额外发网络或媒体准备。Range 初始化后完整准备仍失败时，保留一层安全 Range 原因作依据，最终失败仍为主判断。

面板保留顶部支持、可聚焦滚动的判断/建议/依据和字段、底部刷新/关闭；诊断支持直接显示一张大二维码，微信/支付宝方式切换替换同一图片与标题，Back或关闭一次返回诊断支持按钮。面板与内部报告分别使用固定安全字段，MediaCodec 报告格式、fallback/override与copy布局分别解释，面板缺值显示不可用；刷新不把旧源失败或保留帧重判为新源失败。C3直接显示/硬解限定路径不提供软解建议。内部报告及分享回调仍保留，当前诊断面板没有可见导出入口。这些当前实现不代替实际 DPAD、失败向量、真实写入或物理音画验收。

## 媒体准备与 demux 预取

[PlayerViewModel](../feature/src/main/kotlin/rocks/aston/hongguotv/feature/player/PlayerViewModel.kt) 和 [PrefetchLane](../feature/src/main/kotlin/rocks/aston/hongguotv/feature/player/PrefetchLane.kt) 协调推荐、下一集及其身份；[NativeMediaRepository](../core/src/main/kotlin/rocks/aston/hongguotv/core/media/NativeMediaRepository.kt) 只拥有媒体字节/缓存/租约；MPV控制器只拥有原生 demux候选。三者不能互相以“预取完成”代替实际画面就绪。

当前实现保留一条后台媒体准备通道，下一推荐优先于紧邻下一集；抢占先等待取消任务实际清理，不并发争用同键文件。只在当前播放连续稳定后启动：边播边下或健康直出约1秒，普通MPV完整准备约12秒；暂停、缓冲、后台和上下文失效清理未完成票据。下一集不跳过明确锁定/缺VID的集，不跨季；推断锁定与明确不可播放分别处理。后台失败不修改当前地址、焦点或历史。

已完成整集候选的安全接管期限110分钟，Range候选2分钟；该前台接管期限不同于缓存条目的2小时完整文件TTL、15分钟Range TTL。默认512MiB缓存清理阈值和512MiB单文件上限不代表包含在途/租用文件的瞬时磁盘峰值。前台可复用同键有效的已完成完整文件；不以损坏、已过期或缺失文件当缓存命中。一个消费者取消仅释放自己的引用，最后一个等待者退出才取消准备；同键新任务等待旧清理结束。

仅在支持扩展的健康C3直出主会话上，准备完成后执行 `prefetch-file`。它复用异步demux opener、读取并缓存候选媒体，不创建视频解码器、音频输出或另一个Surface，不追加播放列表或自动播放。按精确本机媒体URI接管时不能提前发送空URL取消命令；失效票据、90秒候选期限、后台或停止清理候选。不能把MPV `prefetch-playlist`描述为“不缓存视频数据”；准确限制是它不提前准备下一视频的真实解码/显示，而且受播放列表及当前读取进度约束。

当前Kotlin已按历史Android MPV契约修正前台接管与后台失败行为；9项 `PrefetchLaneTest` 及ViewModel显式读取模式回归已通过，第30轮feature JVM83项也全部通过。这验证相应Kotlin状态机与请求契约，不代替物理C3切集验收：

| 行为 | 当前契约 | 归属与验证边界 |
| --- | --- | --- |
| 前台接管未完成整集 | 立即取消该票据并返回前台正常准备，不等待后台清理；lane本身仍等清理后才开启下一后台任务 | `PrefetchLane.claim()`；测试覆盖0ms前台返回及延迟清理，不能将旧无界等待当当前策略 |
| 已完成整集 | 在身份/期限匹配时直接转交已有媒体租约；媒体层持有已准备、可读的source引用，不另发业务HTTP HEAD | `hasReadyFullCandidate` / `claim` 与媒体租约；文件缺失仍由媒体边界处理 |
| Range前台接管 | 最多等待1200ms；超时后保留Range消费者让前台媒体层加入同键在途工作，clear/owner/调用者取消继续负责释放 | `PrefetchLaneTest`覆盖1199/1200ms边界、期限内接管和取消；不误杀其他消费者 |
| 后台失败 | 当前候选失败后不自动重试；新有效上下文可正常重新准备 | 已移除Android额外3秒重试；失败候选静默与新上下文分别测试 |
| 准备模式 | PARTIAL显式`ReadingMode.RANGE`，FULL显式`SEQUENTIAL`；只有前台为`AUTO` | `PlayerViewModel`请求回归；后台Range失败不悄悄整集下载 |
| 原生候选“预热” | demux-only单主实例 | 媒体完成或restart不能写为下一集首帧已准备 |

## 竖屏装饰与独立降级

黑色为默认；动态模糊只装饰竖屏两侧，主视频保持原布局/解码尺寸。当前 [SharedPlayerStage](../feature/src/main/kotlin/rocks/aston/hongguotv/feature/player/SharedPlayerStage.kt) 在同源已就绪时每2秒请求装饰，控制器对单个PixelCopy任务做限制，裁剪当前Surface内容到高192px小图，2秒后让等待方超时；取消后仍由PixelCopy回调最终释放Bitmap，迟到的源/Surface/presentation代次结果丢弃。装饰失败不换源、不改变解码或升级为播放错误。

旧WebView控制器的1秒采样、1.5秒等待、24/80ms绘制预算和三次失败禁用，与当前Compose流程不同；不能继承旧浏览器性能回归为新实现结论。最终APK仍需验证暂停/缓冲时停止采集、切源/拖动/后台清理、中央画面不被遮挡、反复失败降级及Bitmap生命周期；本页记录可保留的隔离原则，不将未迁移的预算写成已实现。

弹幕独立于PixelCopy装饰。实际发现的越界绘制和离页残留已修复：弹幕层裁剪到共享播放器边界，仅当前已展示且可见的播放页面允许绘制；离页后移除，重新进入须满足当前presentation。第30轮 [PlayerDanmakuTest](../feature/src/androidTest/kotlin/rocks/aston/hongguotv/feature/player/PlayerDanmakuTest.kt) 两项真实像素/离页状态测试通过，第32轮裁剪后整套feature Android17项再次通过。这证明受控叠层不越界、离页清理，不证明真实弹幕发布、所有画幅或物理C3最终叠层已通过。

## 历史来源索引与当前回归入口

以下文件均指 `v2@dbe3517` 中的历史路径，已随旧实现裁剪；通过 `git show dbe3517:<路径>` 查阅。有效设备结论已提取到本页，原文不再作为构建输入或当前操作说明。

| 历史路径 | 本页保留的有效结论 | 当前代码/回归归属 |
| --- | --- | --- |
| `docs/mpv-vidda-hardware-output.md` | C3设备与样本条件、GPU/读回/直出对照、保留1922裁剪、无自动软解、SDR/HDR与MEMC边界 | `MpvVideoOutput`、`MpvPlaybackController`、`MpvVideoOutputTest` |
| `docs/mpv-output-fix.md` | 原生Surface不能被UI遮罩、真实输出读回与安全诊断；历史OpenSLES优先已被后续音频策略替代 | `SharedPlayerStage`、`MpvOutputStateTest`、`MpvNativeFailure` |
| `docs/mpv-audio-sync.md` | AudioTrack优先/48kHz/0ms、实际读回；不将Android6单设备偏移推广 | `MpvPlaybackController`音频选项与安全诊断 |
| `docs/mpv-session-lifecycle.md` | 单客户端/Surface、受限原位换源、stop fence、源/Surface代次 | `MpvStopFenceTest`、`MpvSourceSwitchStateTest`、`MpvSurfaceLifecyclePolicyTest` |
| `docs/episode-transition-vidda.md` | 历史单路换源探针条件与耗时边界、预取不抢前台、记录顺序 | `MpvSourceTransitionPolicyTest`、`PlayerViewModelTest`；旧双实例部分不再适用 |
| `docs/mpv-prewarm.md` | 0.2.192单主实例、第二实例发灰证据、AudioTrack上游backport与当前reuse补丁 | `native/mpv/patches/`、`native/mpv/tests/`、`MPVLib`能力标记 |
| `docs/episode-prefetch.md` | 单后台通道/推荐优先、相邻集与账号身份、完整文件复用/取消、提示不等于超时 | `PrefetchLaneTest`、`PlayerViewModelTest`、`NativeMediaRepositoryTest`；当前接管契约见上表 |
| `docs/portrait-background.md` | 装饰与主播放隔离、单任务PixelCopy、迟到回调和Bitmap所有权 | `MpvPortraitBackdropGeometryTest`、`SharedPlayerStage`；旧性能预算不视为当前实现 |

主机原生测试入口 [run_tests.py](../native/mpv/tests/run_tests.py) 对真实C++布局解析器与从保留补丁提取的兼容性代码测试，使用真实libavcodec context；不以另写的mock兼容性模型代替。Kotlin生命周期/设备策略测试位于 [core播放测试](../core/src/test/java/rocks/aston/hongguotv/core/playback/)，预取、讨论、EOF和诊断协调位于 [feature播放测试](../feature/src/test/kotlin/rocks/aston/hongguotv/feature/player/)。各轮实际执行及失败/修正记录由 [中央验收](native-validation.md) 管理，新增测试清单不等于已经通过。主机测试、模拟器与物理C3证据不互相替代；完整 Linux libmpv 重编译仍须单列。

本次Emulator `36.5.10` 的两条图形路径均未通过完整视觉验收：guest ANGLE/MoltenVK能播放但丢失Compose文字，旧KosmicKrisp使Skia崩溃/黑屏。主会话在 `37.3.10` + API34 + KosmicKrisp 已观察文字、清晰视频与时间 `00:12 / 02:48` 同时出现；真实EGL仪器探针1/1通过，固定/最小属性均为 `true/0x3000`。这些是本轮文字/视频/EGL三项环境门槛，原始XML和硬件加速证据由 [环境记录](android-tv-emulator-graphics.md) 定位，完整业务及最终产物绑定结果以 [验收记录](native-validation.md) 为准。模拟器输出不证明C3硬解直出、MEMC/超分或主解码器复用；本页不把历史设备探针改写为本次最终APK已通过。
