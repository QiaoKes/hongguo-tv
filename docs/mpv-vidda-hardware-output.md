# Vidda C3 Pro 硬解输出

2026-11-29，在 Vidda C3 Pro、Android 14 / API 34、JUOS `2.09.0.P1228` 上验证。
匹配的系统标识为 `MANUFACTURER=Hisense`、`BOARD=LASER_MICRO_3DTOF`、`HARDWARE=mt9952`。

## 定位证据

原始样本为《高武严父：永远比儿子高五个境界》第 22 集：HEVC Main 8 bit、25 fps，
编码尺寸 1928×1080，SPS 右裁剪 6 像素，显示尺寸 1922×1080。
1922 是码流的有效显示宽度，不应改成 1920。

使用项目固定的 libmpv，在设备上以同一真实显示 Surface 做对照：

| 视频输出 | 解码方式 | 实测 |
| --- | --- | --- |
| `gpu` | `mediacodec` | 原始样本花屏 |
| `gpu` | `mediacodec-copy` | 原始样本花屏 |
| Android MediaCodec，无 Surface，按 Image Plane 的 stride 读 YUV | `c2.mtk.hevc.decoder` | 同样花屏 |
| `mediacodec_embed`，直接显示 Surface | `mediacodec` | 原始样本正常，保留 1922×1080，采样时解码/渲染掉帧均为 0 |

直接输出的 SurfaceFlinger 记录为 `composition=DEVICE`、`forceClientComposition=false`，
缓冲区与 source crop 均为 1922×1080。用户现场观察确认正常播放，有补帧与超分辨率效果；
这项属于现场视觉验收，没有使用仪器测量补帧率或超分辨率增益。

1920×1080 HEVC 对照文件在 GPU 硬解下正常。该对照文件经过重新编码，
只能说明另一份常规尺寸码流可用，不能据此把宽度认定为唯一变量，也不用于比较画质。

证据把问题定位到本机 MediaCodec 非直接显示输出路径与消费者的交互。
尚未定位到厂商驱动里某一处 stride、压缩布局或纹理导入的具体实现，不能声称已修补驱动。
单纯改 MPV GPU 缩放参数、切 Java/NDK MediaCodec 或强改视频宽度，没有实测修复依据。

## 源码处理

这台设备的自动模式采用：

```ini
vo=mediacodec_embed
hwdec=mediacodec
hwdec-codecs=all
vd-lavc-software-fallback=no
```

MPV 将硬解缓冲直接交给应用的 SurfaceView 显示，继续由本机显示链处理。
不做 CPU 帧拷贝，不转码，不修改 SPS、输入尺寸或裁剪，不启动外部播放器。
应用层的旧花屏记忆、绿帧检查和解码停顿策略也不能在这条路径上触发软解。
若硬解失败则报告错误。其他设备与用户明确选择的软件模式仍使用各自原来的输出方式。

`mediacodec_embed` 不处理 MPV 的缩放/字幕/OSD/视频滤镜；应用按实际显示宽高比居中适配
SurfaceView，播放控件与弹幕仍由现有 WebView 提供。改变输出模式时在停播栅栏后重建客户端，
Surface 销毁时仍先销毁 MPV、再释放 Java Surface 引用，避免复用旧消费者。

“零拷贝”指解码到显示的应用视频帧主通路：MPV 持有帧引用并释放缓冲到 Surface，
不下载 CPU 像素，不走 MPV GPU 着色器。它不保证厂商驱动/显示器内部完全没有拷贝，
可选背景截图也不属于这条主通路。SurfaceFlinger 的直接硬件合成有实机记录，
但补帧/超分是否启用仍以设备设置和现场验证为准。

不强制色域、输出格式或色调映射。当前样本是 BT.709 SDR；尚未用 HDR 样本核对
解码器元数据、Surface dataspace 和投影端 HDR 模式，因此不承诺完整 HDR 保真。
不添加 MPV 补帧、GPU 超分着色器或无效的 GPU 参数；投影仪使用自己的画质处理链。

当前固定库实测不包含 `gpu-next`，设置后报 `Video output gpu-next not found!`。
升级渲染器不能代替此次输出链的修复；这台设备的默认路径不需要经过 GLES 缩放着色器。

## 验证范围

已有原始视频的独立实机硬解对照、用户现场画质确认，以及输出就绪门槛、设备匹配、
横竖屏比例适配的 Java 单元测试。独立诊断程序与最终 APK 是两层验证；
APK 安装后的切集、控件叠层、后台恢复需单独验收，不能用诊断程序的成功代替。

官方依据：固定 mpv 提交 `78d43740f52db817d98bcf24fb30a76ab6fa13ff` 的
`video/out/vo_mediacodec_embed.c`、`video/decode/vd_lavc.c` 与 `DOCS/man/vo.rst`；
AOSP 的 SurfaceTexture / BufferQueue 图形架构文档。
