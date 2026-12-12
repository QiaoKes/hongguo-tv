# Android TV 模拟器图形验证

## 适用范围

这是 Apple Silicon macOS 开发环境的图形兼容记录。应用继续使用已固定的 libmpv、同一 JNI ABI、Surface 直出和原有硬解策略；没有用模拟器识别条件改变生产播放参数，也没有修改二进制。HVF 的 CPU 加速、Vulkan 的 GPU 加速、Android MediaCodec 的视频解码能力是三个独立验证项。

记录日期：2026-12-07。宿主为 Apple M5 / macOS 26，原 SDK Emulator 为 36.5.10.0（15081367）。`emulator -accel-check` 返回 0 和 Hypervisor.Framework；启动明确使用 `-accel on`。

## 已发现的问题与证据

| 环境 | EGL 探针 | 实际观察 | 状态 |
| --- | --- | --- | --- |
| API34 TV，`ro.hardware.egl=emulation`，host OpenGL Translator | 固定 MPV 属性失败 `0x3004`；去掉零值 flags 的属性成功 `0x3000` | 新原生 APK 和旧生产 0.2.204 都不能呈现视频 | 复现 |
| API34 TV，guest ANGLE + host MoltenVK | 固定属性和最小属性均成功 `0x3000` | 原生 APK 视频开始播放，Compose 文字空白；MoltenVK 大量报 `uint2` / `MTLAttributeFormatFloat4` 着色器编译错误 | 不通过 |
| API34 TV，Emulator36.5.10，guest ANGLE + host KosmicKrisp | 通过 | 已确认 Apple M5 硬件 Vulkan，但 SystemUI / TV launcher 因 Skia OpenGL 错误反复中止，系统黑屏 | 不通过 |
| API34 TV，Emulator37.3.10，guest ANGLE + host KosmicKrisp | 1/1 通过，两个上下文均为 `true / 0x3000` | Compose 文字与清晰剧集视频已由 MCP 截图确认同时可见，时间推进到 `00:12 / 02:48`；GLES3.1、Apple M5 硬件 Vulkan，无上述编译错误或 Skia 中止 | 本轮三个环境门槛通过 |
| API36 TV ARM64 revision 4 独立 AVD | 未运行 | 镜像安装与独立 AVD 准备完成 | 待验证 |

探针位于 `core/src/androidTest/kotlin/rocks/aston/hongguotv/core/playback/MpvEglContextProbeTest.kt`。它直接调用 Android EGL，没有网络、媒体、Surface 或应用导航依赖。固定属性复现所固定 MPV 源码 `video/out/opengl/egl_helpers.c` 的 GLES 分支，包括 `EGL_CONTEXT_FLAGS_KHR=0`。

gfxstream 的 guest EGL 实现对 `EGL_CONTEXT_FLAGS_KHR` 仅接受包含 DEBUG、FORWARD 或 ROBUST 中至少一个非零位的值，否则返回 `EGL_BAD_ATTRIBUTE`。该行为与本机探针和旧 APK 结果一致。切换 guest ANGLE 可避开此解析路径；单独更换 host OpenGL 驱动仍可能经过原解析器。

## 可复现启动

先关闭同名 AVD，再在项目根目录运行。以下配置已通过上表的文字、真实视频及 EGL 探针三个门槛；完整业务验收另由主会话记录。此命令冷启动并保留应用数据，不读取或保存快照，不自动降级软件 CPU / GPU：

```sh
python3 scripts/run_tv_emulator.py \
  --avd Hongguo_TV_API34 \
  --emulator /Users/saki/Downloads/hongguo-tv-reference/runtime/emulator-37.3.10/emulator/emulator \
  --icd kosmickrisp
```

启动必须显式指定 `--emulator` 和 `--icd`，以免默默使用已知不兼容的旧运行时。`--emulator` 可指向仓库外的已校验运行时；`--avd` 必须是 ARM64、API34 以上的 TV AVD。`--dry-run` 仅打印命令，`--port 5556` 可指定独立偶数端口。脚本只修改启动进程的环境，不编辑 AVD、SDK 或全局 `advancedFeatures.ini`。它固定使用 `-gpu host -accel on -feature Vulkan -feature GuestAngle`，不提供软件渲染选项。

选择 ICD 应使用 `ANDROID_EMU_VK_SELECT_ICD`。本机运行日志已确认该变量把 ICD 指定为 `libkosmickrisp_icd.json`；只设置 `ANDROID_EMU_VK_ICD` 可能被 `emuglConfig_setupEnv` 覆盖。KosmicKrisp 是 Mesa 的 Vulkan→Metal 硬件驱动，不能与 Lavapipe、SwiftShader 混淆。

启动后可只读检查驱动，以下校验拒绝 SwiftShader、Lavapipe、llvmpipe、softpipe，并要求 ANGLE、Vulkan 和 Apple GPU：

```sh
python3 scripts/run_tv_emulator.py \
  --avd Hongguo_TV_API34 --verify-graphics emulator-5554

./gradlew :core:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=rocks.aston.hongguotv.core.playback.MpvEglContextProbeTest
```

驱动检查和 EGL 探针都不能替代 UI 与播放验收。还需确认 Compose 中文、英文、数字均可见，视频画面、声音、进度递增、选集、返回和停止可正常工作，并核对诊断页的实际解码器与输出路径。

## 持久设置与隔离

模拟器官方源码将每个 AVD 的 guest GLES 偏好存放在 `<AVD目录>/AVD.conf` 的 `[set] guestGlesDriverPreference=1`。三个门槛通过后，已仅向本任务的 `~/.android/avd/Hongguo_TV_API34.avd/AVD.conf` 追加该设置，其余设置保留。没有修改 Pjsk AVD 或全局 `~/.android/advancedFeatures.ini`。该偏好本身不固定运行时、ICD，也不保证 API34 的 Vulkan feature 已启用，因此可复现入口仍应使用上述脚本和显式运行时 / ICD 参数。

API34 TV 的模拟器设置页未把 guest ANGLE 列为正式支持（设置页对非 XR 镜像要求 API35 以上），但本镜像包含 guest ANGLE 库，显式 feature 启动已经生效。不能把已通过的环境项扩写成所有 API34 镜像或物理电视通过。

准备的新 AVD 名为 `Hongguo_TV_API36_Gpu`，位置在 `~/.android/avd/Hongguo_TV_API36_Gpu.avd`，使用 `system-images;android-36;android-tv;arm64-v8a` revision 4、1080p、host GPU、4 核和 2048 MB 内存。它与保留账号和迁移样本的 API34 AVD 分离。

另已按 Google 官方稳定仓库 metadata 下载 Emulator 37.3.10（16970787），放在仓库外。实际 `-version` 已核验，不覆盖原 SDK Emulator：

| 项目 | 值 |
| --- | --- |
| 外置可执行文件 | `/Users/saki/Downloads/hongguo-tv-reference/runtime/emulator-37.3.10/emulator/emulator` |
| 下载包大小 | 420629851 字节 |
| 官方 metadata SHA1 | `3ec739595d44092e835f006d806dd380bc8d6dd7` |
| 本地 SHA256 | `9824ef77c4319fe123e6446d9a8b88e49c51eea458ef85986f7fc309499ee3ac` |
| 来源与校验记录 | `/Users/saki/Downloads/hongguo-tv-reference/emulator-37.3.10-provenance.json` |

37.3.10 的发行说明明确记载 macOS26 以上的 KosmicKrisp 支持。本机 36.5.10 已能实际选择该驱动；升级运行时仍须重新执行同一验证，不能凭版本号视为修复。

## 本轮证据位置

原始诊断、截图和运行时均保存在仓库外的 `/Users/saki/Downloads/hongguo-tv-reference/`。下列文件保留了此次环境修复的复现证据：

- `emulator-37-kosmickrisp-api34.log`：首行记录运行时路径、ICD、`-gpu host -accel on`、两个 feature 及冷启动参数；随后 `accel-check` 返回 0、`Hypervisor.Framework OS X Version 26.6`。图形初始化明确选择 `libkosmickrisp_icd.json`、Apple M5 和 Vulkan，使用 Metal external memory。没有选软件 ICD。
- 同一运行时 `-help-accel` 明确说明 `on` 强制加速，HVF 不可用则拒绝启动。实际 QEMU 进程完成开机；只读进程映射同时确认已加载 `Hypervisor.framework` 和 `/usr/lib/libhvf.dylib`。这些证据共同确认本轮 CPU 使用 HVF，并非仅检查宿主能力。
- `native-egl-37-fifteenth.log`：主会话执行原始 EGL 仪器探针，`Starting 1 tests`、`Finished 1 tests`、`BUILD SUCCESSFUL`。
- `native-egl-37-fifteenth.xml`：从实际 Gradle Android 测试输出复制的原始 XML，suite 为 `MpvEglContextProbeTest`，`tests=1 failures=0 errors=0 skipped=0`，case 为 `pinnedGlesAttributesCanCreateContext`。
- `native-egl-37-fifteenth-safe-events.txt`：仅提取探针固定安全事件，消息为 `pinned_context=true,pinned_error=0x3000,minimal_context=true,minimal_error=0x3000`。
- `emulator-37-api34-graphics-validation.json`：汇总运行时、硬件图形路径、探针及主会话的手动观察，不包含媒体 URL、签名或账号信息。

`scripts/test_run_tv_emulator.py` 的 8 项回归已通过，覆盖 API/TV/ABI 门槛、HVF/host 启动参数、不清除数据、拒绝软件 ICD，以及驱动识别。未启动独立 API36 AVD，未执行本轮完整 Linux MPV 源码重建；环境修复未改变 MPV 库或生产策略。物理 TV、C3 设备补丁、实际硬解性能和整套业务回归仍需分别验收。

## 官方来源

- [Android Emulator 发行说明](https://developer.android.com/studio/releases/emulator)
- [Google SDK 包 metadata](https://dl.google.com/android/repository/repository2-3.xml)
- [Mesa KosmicKrisp 驱动说明](https://docs.mesa3d.org/drivers/kosmickrisp.html)
- [gfxstream guest EGL 实现](https://android.googlesource.com/platform/hardware/google/gfxstream/+/refs/heads/main/guest/egl/egl.cpp)
- [guest ANGLE 启动属性生成](https://android.googlesource.com/platform/external/qemu/+/refs/heads/emu-master-dev/android/android-emu/android/userspace-boot-properties.cpp)
- [模拟器 per-AVD 设置常量](https://android.googlesource.com/platform/external/qemu/+/refs/heads/emu-master-dev/android/android-ui/modules/aemu-ui-widgets/src/android/skin/qt/qt-settings.h)
- [模拟器 guest GLES 偏好枚举](https://android.googlesource.com/platform/external/qemu/+/refs/heads/emu-master-dev/android/android-ui/modules/aemu-ui-common/include/android/skin/backend-defs.h)
