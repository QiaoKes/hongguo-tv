# MPV 库源码、构建与替换

此附件保留 Android TV 原生应用所用 MPV 库的对应源码和替换工具，基于
media-kit/libmpv-android-video-build **v1.1.11 / default**，不含
full/encoders-gpl 构建的辅助库。`native/mpv/mpv_sources.json` 固定构建器、
MPV、FFmpeg 和其他依赖的提交、源码归档 SHA256 及许可证入口。
`native/mpv/binary-pins.json` 记录原发行归档、0.2.204 基线 APK/库、
MPV client.h 和 JNI 工具链的固定值；根目录 `BINARY-PINS.json` 同时保存这些值，
并在存在已验证的本次 JNI 构建产物时附加 `prepared` 构建清单。

arm64 保留 `native/mpv/patches/` 下的两项补丁：

- `0001-audiotrack-multi-instance.patch`：AudioTrack JNI 引用生命周期安全，
  保留所回移上游提交 `46fe3cded03a0505ad92830a5de7a98f1c5a592d` 的来源。
- `0002-mediacodec-primary-decoder-reuse.patch`：兼容源切换复用健康的主
  MediaCodec 和仅 demux 的 `prefetch-file`，不创建第二个视频解码器。

0.2.204 的 arm64 库 SHA256 为
`72e9c2df86414895279474eadc182b0bf933443aff0ca91325409c1bc7cafc12`，
必须保留两个安全标记；其他 ABI 使用原 default 发行库。
源码重建记录中的 `build_key` 由当前源码清单、构建脚本和补丁共同计算，
目录或内容变更后必须重新构建；不能直接沿用旧目录的缓存清单。

mpv 使用 `-Dgpl=false`，FFmpeg 使用 `--disable-gpl --disable-nonfree
--enable-version3`；FFmpeg 及与它组合的库适用 LGPLv3 要求。完整版权和许可在
`NOTICE.txt`、各源码归档内，应用“设置 → 开源许可”也可离线查看。
FreeType 选择 FTL 许可，完整声明在 NOTICE。其他依赖保留各自原始许可。

附件只按固定允许清单收集：完整依赖源码归档、上游构建器及其补丁、上述本地补丁、
独立 MIT JNI 桥、`core/src/main/kotlin/rocks/aston/hongguotv/MPVLib.kt`
JNI ABI 门面、原生测试、来源固定值、构建与替换工具，以及本说明。
不包含账号协议、业务/UI 源码、Go/JS 应用实现、APK、预编译库或签名私钥。
此附件用于重建和替换库，完整应用构建另见项目构建说明。源码提供不代表承诺答疑，
但许可授予的研究、修改、为调试修改后的库进行必要逆向工程的权利不受限制。

## 生成源码附件与运行时声明

在应用源码检出中运行：

```sh
python3 scripts/package_mpv_sources.py --out /tmp/hongguo-tv-mpv-library-source.zip
```

脚本通过固定 SHA256 获取对应的完整源码归档和 client.h，不扫描整个检出目录。
缓存默认位于 `~/.cache/hongguo-tv/mpv-sources`，可用 `--cache` 指定。
`NOTICE.txt` 从这些已验证的归档提取，额外包含完整 LGPLv3/GPLv3 文本、
MPV Copyright、FreeType FTL 和 JNI MIT 许可；同一份内容写入应用的
`app/src/main/assets/licenses/mpv-notices.txt`。应在组装 APK 前运行，
使运行时离线许可与本次对应源码包一致。`--notices-out` 可指定临时核验位置。

源码包固定 ZIP 元数据，`KIT-SHA256SUMS.txt` 覆盖除自身以外的所有文件。
解压后先核验附件内每个文件：

```sh
sha256sum -c KIT-SHA256SUMS.txt
```

macOS 可使用 `shasum -a 256 -c KIT-SHA256SUMS.txt`。

## 重建 libmpv

在 Linux 使用 Python 3.12+、Git、CMake、Meson、Ninja、NASM、pkg-config、
Autoconf/Automake、Libtool、Make 和 Android NDK **25.2.9519653**。
先解压附件，运行（out 必须为新目录）：

```sh
python3 scripts/rebuild_mpv_libraries.py --kit . --out /tmp/mpv-library-build
```

该命令只解包所附归档、应用构建器的 patches/ffmpeg 和 patches/mpv 补丁、选择
default FFmpeg 配置和 `native/mpv/patches/` 本地 MPV 补丁，不执行上游 download-deps.sh
（它包含不需要的 GPL 依赖）。设置真实的 SDK/NDK 位置后，在 buildscripts 中构建：

```sh
export ANDROID_HOME=/path/to/android-sdk
mkdir -p /tmp/mpv-library-build/buildscripts/sdk
ln -s "$ANDROID_HOME" /tmp/mpv-library-build/buildscripts/sdk/android-sdk-linux
cd /tmp/mpv-library-build/buildscripts
bash build.sh --arch armv7l
bash build.sh --arch arm64
bash build.sh --arch x86_64
```

API 基线为上游的 21，应用最低 34。结果在
`prefix/{armeabi-v7a,arm64-v8a,x86_64}/lib/libmpv.so`。修改源码后仍可按上述步骤构建；
版本标识或时间戳差异可能使结果不逐字节相同。保留已导出的 libmpv API 及
`mpv_lavc_set_java_vm`，保持 ABI 一致。上游构建脚本会 sudo chmod 构建脚本，
需在你控制的 Linux 构建环境中使用。

未修改的 arm64 固定输入还可通过以下封装生成带哈希、补丁和导出标记校验的清单。
`--work` 必须是尚不存在的新目录；附件的 `sources/` 是已验证的离线输入缓存：

```sh
export ANDROID_HOME=/path/to/android-sdk
python3 scripts/build_patched_mpv.py --cache "$PWD/sources" \
  --out /tmp/hongguo-mpv-patched --work /tmp/hongguo-mpv-build
python3 scripts/build_patched_mpv.py --verify-only --out /tmp/hongguo-mpv-patched
```

此封装仅重建 arm64。为完整应用的 `prepare_native_mpv.py --rebuilt` 准备输入时，
还需将固定发行的其他两种 ABI 放入该输出目录的 `{ABI}/libmpv.so`；脚本会核验它们
与 `binary-pins.json` 的基线哈希一致。自行修改任意 ABI 的库可直接使用下文替换工具，
不受原发行库哈希限制。

## JNI 桥与替换安装

JNI 源码位于 `native/mpv/jni/`，保留独立的 MIT 许可；Kotlin 门面的 JNI 类名仍是
`rocks.aston.hongguotv.MPVLib`。桥调用 libmpv API，并使用 `mpv_lavc_set_java_vm`
注册 JVM；MediaCodec 诊断仅输出受限的解码器标识与数值，原始日志不会跨过 JNI。
应用在运行时加载独立的 `libmpv.so`，无需重新构建整个应用即可替换。

`scripts/prepare_native_mpv.py` 在真实 macOS/Linux NDK **27.2.12479018 / API34**
工具链下构建 JNI，保持 C++17、静态 C++ 运行库和 16 KB 最大页大小链接选项。
它接受外部保存的、哈希固定的 **0.2.204** APK，或上述经验证的 Linux 重建目录；
不会把原版 arm64 库当作带补丁版本使用。基线 APK SHA256：
`deba8ac36e10e7dd1a76ed5f5f05a1b457233ea2f8e43bed4e8b4d5e813cd6a5`。
在解压附件内可直接复用已附的固定头文件：

```sh
python3 scripts/prepare_native_mpv.py --baseline-apk /external/hongguo-tv-mpv-0.2.204.apk \
  --sdk /path/to/android-sdk --cache native/mpv/jni
```

输出位于 `native/mpv/staged/jniLibs/{ABI}/`，清单位于 `native/mpv/staged/manifest.json`。
完整 libmpv 源码重建使用前述 Linux/NDK25.2 路径，与 JNI 编译互相独立，
无需设置或伪造任何 CI 环境标志。

把重建库放入 `modified-libs/{ABI}/libmpv.so`，三种 ABI 都准备好，运行：

```sh
python3 scripts/replace_mpv_library.py --apk hongguo-tv-mpv-VERSION.apk \
  --libraries modified-libs --out hongguo-tv-mpv-modified.apk \
  --build-tools /path/to/android-sdk/build-tools/35.0.0 \
  --keystore /path/to/your-own.keystore --alias your-key
```

工具要求原 APK 包含全部三种 ABI 的 libmpv/JNI，只替换指定路径的 `libmpv.so`，
校验 ELF 位数和架构；保留 JNI、DEX、资源以及 Kotlin/AndroidX 非签名元数据。
删除旧 APK 签名后执行 16 KB ZIP 页对齐，再用你的密钥签名并核验签名和 ZIP 对齐。
替换工具允许自行修改的 LGPL 库，不要求其哈希仍等于原发行版本。
没有原发行私钥时，Android 通常不允许覆盖原签名版本；安装自签修改版前，
请自行保存需要的数据。卸载会影响此包的本地账号、历史和设置。
可用 Android 系统安装器或 `adb install`。系统不限制只运行发行方签名版本。
修改版的自动升级会拒绝不同签名，不会覆盖你修改过的库。

运行效率和具体盒子的画面/音画同步需要设备验证；软件 HEVC 不保证低端 CPU
能够流畅处理所有分辨率。

## 验证边界

`python3 native/mpv/tests/run_tests.py` 验证主机侧原生诊断解析与补丁兼容性逻辑；
源码打包和替换工具测试验证允许清单、哈希、许可生成和 APK 条目保留。
macOS 的 JNI/APK 构建成功不代表完整 Linux libmpv 重建成功。
本次迁移尚未执行完整 Linux MPV 重建，也未完成 Android TV/C3 真机画面、
音画同步及主解码器复用验收；这些项目须在交付验收记录中保持待验证状态。
