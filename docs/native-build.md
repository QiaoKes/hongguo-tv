# Android TV 原生构建与产物验证

项目仅面向 Android TV / Android 14（API 34）及以上。入口为仓库根目录 Gradle Kotlin DSL，模块为 `app`、`core`、`feature`。使用随源码提供的 Gradle Wrapper 8.13；AGP、Kotlin、Compose 和运行库版本以 `gradle/libs.versions.toml` 为准。

本机已完成固定基线库/JNI 准备、签名 release 构建和生产同签覆盖升级，旧账号文件、历史、设置及搜索兼容证据见[验收记录](native-validation.md)。最终产物必须以交付目录的 `COMMIT.txt`、`apk-verification.json`、`mpv-library-build.json`、源码 ZIP 和 `SHA256SUMS.txt` 绑定同一冻结提交。较早的 `f9e6a97` 干净构建是候选证据，后续 UI 修正须重新提交和干净检出构建。

## 工具链与输入

- JDK 17 或兼容版本；Android SDK platform 36、build-tools 35.0.0。
- JNI：NDK **27.2.12479018**，API 34、C++17、16 KB ZIP/链接对齐。
- 完整 arm64 libmpv 重编译：Linux x86_64、Python 3.12+、NDK **25.2.9519653**，以及 meson、ninja、nasm、pkg-config、autoconf、automake、libtool、cmake、gettext、make 与常规构建工具。macOS 可以验证保留的 libmpv 并重新编译 JNI；完整 Linux MPV 构建仍未执行，不记为通过。
- 三个 ABI：arm64-v8a、armeabi-v7a、x86_64。arm64 必须保留 AudioTrack 安全与主解码器复用补丁；不接受 stock arm64 代替。另两个 ABI 使用原版已固定摘要的 LGPL 库。

`native/mpv/binary-pins.json` 是二进制、上游归档和 client header 的固定来源；`native/mpv/mpv_sources.json` 固定完整对应源码。所有下载都核对 SHA-256。准备过程检查 ELF 架构、arm64 安全标记、JNI 导出，生成 `native/mpv/staged/manifest.json`。此目录为可重建输出，不应提交 `.so`。

## 构建入口与干净检出要求

以下入口支持从源码准备 native 输入并构建。最终干净检出验收须先形成包含全部原生源码、资源、许可、Wrapper 和裁剪结果的提交，再建立仓库外 worktree；使用独立 Gradle/native 缓存与外部输出，不复制当前 `build/`、staging 或 ignored notices。构建报告的 `source_tree_dirty` 应为 `false`，`SOURCE_REVISION` 应对应实际检出提交。工作树构建成功不能代替同提交的干净检出验收。

统一使用绝对路径，并让 `ANDROID_HOME` 与 `--sdk` 指向同一 SDK；若设置 `ANDROID_SDK_ROOT`，它也应一致。当前脚本将显式 SDK 传给 Linux source builder、JNI、Gradle 和验证器，避免各阶段选择不同 SDK。命令从检出根目录运行。

Linux 完整路线，无需仓库外参考 APK、旧 Go 服务或 Node 运行时：

```sh
export ANDROID_HOME=/path/to/android-sdk
export ANDROID_SDK_ROOT="$ANDROID_HOME"
python3 scripts/build_native_android.py --source-build \
  --sdk "$ANDROID_HOME" --variant debug \
  --output /path/outside/repo/native-tv-build
```

脚本下载固定完整源码，应用两项必要补丁，构建/验证 arm64，获取固定的其他 ABI，重新编译 JNI，生成对应源码包与应用内许可，再运行 Kotlin 单元测试、Android lint 和 APK 构建。缓存默认在 `~/.cache/hongguo-tv/native-build/`，首次构建不依赖该缓存存在；改变构建输入会改变 patched cache key。中断的 source builder 使用新临时目录重试。

macOS/Linux 复用已核验的原生库路线，要求显式提供仓库外的已记录 0.2.204 APK。本机已核验的输入为 `/Users/saki/Downloads/hongguo-tv-reference/baseline/hongguo-tv-mpv-0.2.204.apk`，49,619,403 bytes，SHA-256 `deba8ac36e10e7dd1a76ed5f5f05a1b457233ea2f8e43bed4e8b4d5e813cd6a5`。它是 TV 项目的库基线，与 `com.phoenix.read` 官方参考 APK 分开保存。例如本机：

```sh
export ANDROID_HOME=/Users/saki/Library/Android/sdk
export ANDROID_SDK_ROOT="$ANDROID_HOME"
python3 scripts/build_native_android.py \
  --baseline-apk /Users/saki/Downloads/hongguo-tv-reference/baseline/hongguo-tv-mpv-0.2.204.apk \
  --sdk "$ANDROID_HOME" --variant debug \
  --output /path/outside/repo/native-tv-build
```

完整 APK 摘要必须等于 pins 中 `baseline.apkSha256`，三个 libmpv 摘要也分别匹配；任一差异即拒绝。脚本重新编译 JNI，保留原 arm64 补丁，不使用旧 JNI/Go 可执行文件。此路线验证的是已记录的库输入；完整库源码重编译另按 Linux 路线验证。

已有 Linux source-build 输出可用 `--rebuilt /verified/output`，其中须有当前 build key 的 `manifest.json`、arm64 库以及固定的其他两个 ABI。只准备输入可加 `--prepare-only`；它不表示 APK 已构建。

## 签名与版本

`app/build.gradle.kts` 是版本唯一来源；`scripts/release_metadata.py` 读取明确的 `versionName`、`versionCode`、`minSdk`。生产包 `rocks.aston.hongguotv.mpv`，调试包追加 `.debug`，调试版本追加 `-native-dev`。原位升级必须使用同一生产包、同一签名及高于基线 154 的 versionCode。

生产构建使用现有四个环境变量：`ANDROID_KEYSTORE_FILE`、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_ALIAS`、`ANDROID_KEY_PASSWORD`。通过已有安全配置加载后，将上述构建命令的 `--variant` 改为 `release`；使用仓库外的原生产 keystore，不在终端打印变量值或开启 shell tracing。不得把密钥或口令写入仓库、文档、命令日志或产物。

固定生产证书的公开 SHA-256 保存在 `licenses/release-signing-cert.sha256`。验证器默认以它验证 release，拒绝换签；检查 v1/v2/v3 签名及安装包身份。调试包并行安装不能证明生产数据升级成功。

### ADB 安装与首启性能

在 Android 14 电视上测试首次启动和滚动时，用同一次 release 构建的 APK 和 DEX 元数据覆盖安装。按 `output-metadata.json` 中的 `baselineProfiles` 匹配设备 API，当前 API 34 对应目录 0。

```sh
adb install-multiple -r app/build/outputs/apk/release/app-release.apk app/build/outputs/apk/release/baselineProfiles/0/app-release.dm
adb shell dumpsys package rocks.aston.hongguotv.mpv
```

记录 Dexopt 的实际状态。C3 Pro 配套安装后为 `speed-profile`、`install-dm`，仅安装 APK 后曾为 `verify`。分开报告普通安装、配套安装与手动编译的结果，分别测首轮和回滚，避免将编译状态差异归因于界面改动。

## 验证与交付文件

构建脚本输出 APK、对应 MPV 源码 ZIP、`apk-verification.json`、`mpv-library-build.json`、`release-signing-cert.sha256`、`COMMIT.txt` 和 `SHA256SUMS.txt`。验证包括：

- 包名、版本、最低 API、可调试状态、TV Launcher；无旧 CoreService 注册和 DEX 类。
- MPV/JNI 与 Compose Path 库的精确 ABI 集合；无 Go 可执行文件及其他播放器引擎。
- APK 内库字节与准备清单逐项 SHA-256 相等，arm64 补丁标记/JNI 导出/ELF 架构及 ZIP 对齐正确。
- 对应源码包的固定 allowlist、每个文件摘要、源码归档、client header 与二进制 provenance。
- 无打包的旧 `app.js`/`index.html` 业务 UI。源码边界只允许升级用、禁网络且仅提取白名单偏好的 Chromium reader；外部手机输入页及签名动态规则仍是明确保留的 JS 能力。

独立复查已构建的 APK：

```sh
ANDROID_HOME=/path/to/android-sdk python3 scripts/verify_apks.py \
  --mpv /path/to/app-release.apk --version 0.2.205 --mpv-code 155 \
  --native-manifest /path/to/mpv-library-build.json
```

调试包加 `--debug`。`SOURCE_REVISION` 可显式记录构建提交；否则读取 Git HEAD。报告另有 `source_tree_dirty`，未提交源码的 HEAD 标识不应被当作该全部源码的可复现提交。

最终源码包应在 JNI、pins、补丁、构建/替换工具与对应说明冻结后重新生成，核对 APK 库、`mpv-library-build.json`、源码 ZIP 的 `BINARY-PINS.json` 和 App 内 notices 一致。迁移期间较早的源码 ZIP/hash 不代替最终包。最终版本以 Kotlin DSL 与交付记录为准，上面的版本参数仅为当前配置示例。

## 自动化边界

- `ci.yml`：Kotlin 行为测试、lint、保留的 native patch 测试和交付工具回归；不触发公开发布。
- `device-preview.yml`：手动以当前分支生成带补丁的调试产物；不创建 release。
- `release.yml`：手动签名构建与验证，生成匹配更新元数据，仅上传工作流 artifact。允许现有 `v2`，不隐式合并 `main`。
- `update-export-checks.yml`：Android TV 设备上的导出/权限/完整字节/冲突命名/失败清理回归。Google 镜像仓库的 API34 TV 仅 x86/arm64，本项目没有 x86 库；Linux CI 因此用支持 x86_64 的 API36 TV 与 KVM。本机 API34 arm64 验收独立记录。
- `mpv-software-check.yml`：API34 x86_64 普通 Android 镜像中的实际 HEVC 软件解码探针，仅证明底层软件解码，不代替 TV UI/C3 验收。
- `publish-downloads.yml`：保留独立、手动请求的发布操作，输入成功签名构建 run ID，验证对应源码提交、固定签名、实际 APK 和源码包后才发布。日常构建不会调用它；本次迁移未授权执行发布。

Android TV 真机/C3 Pro 的 Surface、MEMC、主解码器复用、音画同步及真实协议行为，必须在最终 APK 上另记通过/失败/待验证。源码检查、构建、模拟器截图和软件探针不能替代这些结果。

## 资源维护与旧树清理

原生构建消费随源码保留的资源。`python3 scripts/build_chinese_content.py --check` 离线验证 `core/src/main/assets/designsystem/chinese-content/`；不带参数时从 `core/third_party/opencc/` 的固定字典重建。原始版本、上游提交、解压后摘要、LICENSE 和 NOTICE 一并保留，构建不需要 OpenCC 可执行文件或网络。

品牌 SVG 源在 `app/branding/`，原生 VectorDrawable 在 `app/src/main/res/drawable/`。可选的 `scripts/render_brand_icons.mjs` 只生成原生 TV banner；`--check` 校验像素。将 `sharp` 安装在仓库外并通过 `HONGGUO_SHARP_MODULE` 指定路径，正式构建无需 Node。修改图标 SVG 时同步核对 VectorDrawable。

赞助页保留 `feature/src/main/assets/player/support/source.json` 记录的 `fixed20-v1` 当前图片、来源与摘要；原生 UI 不依赖旧 `assets/support-qr` 归档或金额选择工具。本次资源维护实际运行后，OpenCC 四文件、banner、两项 VectorDrawable 及三项 support 文件的 SHA-256 均未变化。

旧源码、测试、工作流等 **1,079 个 tracked 文件已实际删除**，结果见[裁剪记录](native-pruning.md)。原生构建和维护入口不再依赖已删除的 `android/`、`desktop/`、`webos/`、`core/cmd/`、`core/internal/`；历史 provenance 中带提交号的路径继续说明来源。`out/`、`tmp/`、build/cache 与 staging 是可重建输出；保留仓库外验证资料后统一清理，不收入源码包。Linux 完整库重编译及物理 TV/C3 验收仍按实际执行结果分别记录。
