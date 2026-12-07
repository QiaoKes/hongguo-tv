# 原生 Android TV 实际裁剪结果

更新：2026-12-07。主会话已完成旧产品与旧业务实现裁剪，共删除 **1,079 个 tracked 文件**。`android/`、`desktop/`、`webos/`、`core/cmd/`、`core/internal/`、旧 Go manifests、`memory.md` 及旧 backend spec 已不存在。源码裁剪与最终交付/磁盘生成物清理分别记录；最终状态以 [构建说明](native-build.md) 和 [统一验收](native-validation.md) 为准。

## 已执行的删除

精确路径清单保存在仓库外 `/Users/saki/Downloads/hongguo-tv-reference/native-pruning-manifest.json`，1,079 条路径互不重复；本次逐项检查均已不存在。清单 SHA-256 为 `f41642687d5da84e8b649f88b07a00c2ded5fefa3ce79ca619146e3974426b3c`。按该清单统计：

| 已删除集合 | 文件数 | 结果 |
| --- | ---: | --- |
| `android/` | 113 | 旧 Groovy 工程、Java/WebView/Go 服务壳、旧 JNI 位置及 WASM 诊断 App 移除 |
| `core/cmd/` | 281 | Go 业务服务、HTML/JS/CSS 主界面与重复资源移除 |
| `core/internal/` | 36 | 旧 Go 规则运行、profile、签名发布实现移除 |
| `desktop/` | 63 | Wails、桌面平台与 WASM 产品移除 |
| `webos/` | 97 | IPK、Node service、旧系统/音频兼容产品移除 |
| `docs/` 旧文档 | 274 | 183 项历史发布记录、91 项旧操作/研究说明移除；有效设备结论已提取 |
| `tests/` 旧测试与 fixture | 153 | 删除旧 UI 源码片段、平台专属及重复 native 测试；保留新交付工具测试 |
| `scripts/` 旧工具 | 38 | Go 构建/生成器、旧 native 路径、平台打包/探针/发布与 QR selector 移除 |
| `.github/workflows/` 旧平台工作流 | 7 | desktop、Linux、Windows WASM、webOS、WASM 诊断工作流移除 |
| `assets/support-qr/` | 6 | 旧金额方案归档与重复图片移除；当前图片/配置/来源保留 |
| `research/webos-audio/` | 2 | 一次性旧音频实验脚本移除 |
| `.trellis/spec/backend/` | 6 | 已失效的旧后端规范移除，使用当前 Android 契约 |
| 根 `go.mod`、`go.sum`、`memory.md` | 3 | Go 依赖清单和旧一次性会话记忆移除 |
| **合计** | **1,079** | **精确删除清单逐项核对通过** |

已删除的七项工作流为 `desktop.yml`、`desktop-window-checks.yml`、`linux-appimage.yml`、`linux-playback-validation.yml`、`windows-wasm-validation.yml`、`webos-experimental.yml`、`wasm-diagnostic.yml`。没有建立 `legacy/`、`backup/` 或 `old/` 替代树。

## 必要能力、资产与来源的提取结果

| 原来源/能力 | 当前保留位置 | 验证边界 |
| --- | --- | --- |
| 旧 Android 入口、业务页面、Go 数据层 | `app/`、`core/src/`、`feature/`；根 Kotlin DSL | Kotlin 原生替代已落地；UI、接口与数据迁移验收按[验收记录](native-validation.md)分别记录 |
| MPV/JNI、C3 补丁、构建来源与公开证书 | `native/mpv/`、`licenses/release-signing-cert.sha256`；`core/.../playback/` 与保留的 `MPVLib.kt` JNI ABI | 保留 Surface 直出、AudioTrack 安全、单主解码器复用与 demux 预取；物理 C3 仍需独立验证 |
| 动态播放规则、profile、签名/更新协议 | `core/src/main/kotlin/.../rules/`、`core/src/main/assets/rules/`、`core/rules/source/` | 显式规则清单保留必要 JS，包括注册播放 profile 使用的 `network-diagnostic.js` 固定安全原因映射；新生成/发布链路无需旧 Go/webOS 文件，来源/公钥/版本语义保留 |
| 详情关联与片尾业务 | `NativeSeriesRepository`、`SeriesDetail.related`、`feature/.../player/` | 官网初始/延迟 JSON数据解析为领域对象，目录补齐不丢关联数据；EOF使用当前详情related、确认与倒计时状态机，不保留旧HTML主界面或执行网站脚本 |
| 旧 UI 三语言与繁体转换字典 | `core/src/main/assets/designsystem/`、`third_party/opencc/` | 四项字典可离线重建；固定原始字典、上游提交、LICENSE/NOTICE 保留 |
| 品牌 SVG、原生图标与 banner | `assets/branding/`、`app/src/main/res/` | 原生资源生成校验后摘要未变化，构建无需绘图依赖 |
| 表情与播放器图标来源 | `feature/src/main/assets/player/emoji/`、`icons-source.json` 及原生 drawable | 53 张原图与来源摘要保留；表情 artwork 权利未独立核验，仍列于许可审计开放项 |
| 当前赞助图片 | `feature/src/main/assets/player/support/` | 保留 `source.json` 的作者来源、`fixed20-v1` 配置和微信/支付宝两张原图，已核对来源摘要及 PNG CRC；界面只显示当前方式的一张大图，不保留旧 selector |
| 手机输入/搜索 companion 页面 | `core/.../data/input/CompanionPages.kt`、`LanInputServer`、`NativePhoneInputRepository` | 保留外部手机使用的必要 HTML/JS；App 主界面使用原生 Compose |
| 缓存/Range/CENC 与协议测试向量 | `core/.../media/`、`core/src/test/resources/` | 保留独立字节、签名、身份/分页及生命周期向量；历史 oracle 以 baseline 提交号说明来源 |
| 有效设备适配结论 | [当前播放说明](native-playback.md)、`native/mpv/README.md` | 已从八份历史播放文档整理；保留验证条件与物理设备边界 |

OpenCC 四文件、banner、两个 VectorDrawable 与三个 support 文件共 **10 项**，在资源工具迁移、实际生成/校验后均逐字节一致。历史来源中的 `v2@dbe3517:core/...`、规则源码信用注释 `webos/service`、外部表情项目名称继续保留，它们不是对已删除目录的运行/构建依赖。

## 当前保留目录与工具

根 Gradle 工程只有 `app`、`core`、`feature` 三个模块，依赖为 `app → feature/core`、`feature → core`。`core` 保留模型、网络、数据、设计系统、播放、媒体、规则职责包与所属资源/测试；`feature` 保留各业务页面及所属资源/测试。JNI/pins/patches/native tests 位于 `native/mpv/`。Wrapper 8.13、版本目录和 Kotlin DSL 位于根与 `gradle/`。

保留的脚本为：

```text
scripts/build_native_android.py
scripts/prepare_native_mpv.py
scripts/build_patched_mpv.py
scripts/rebuild_mpv_libraries.py
scripts/replace_mpv_library.py
scripts/package_mpv_sources.py
scripts/test_mpv_source_tools.py
scripts/release_metadata.py
scripts/verify_apks.py
scripts/generate_update.py
scripts/publish_public_release.py
scripts/check_mpv_software.c
scripts/build_chinese_content.py
scripts/render_brand_icons.mjs
scripts/build_playback_rules.mjs
scripts/publish_playback_rules.mjs
scripts/tests/playback_rules_publish.test.mjs
scripts/run_tv_emulator.py
scripts/test_run_tv_emulator.py
```

模拟器两脚本保留硬件加速、运行时与图形环境约束；它们不进入 LGPL 对应源码包。`tests/` 当前保留 `test_native_delivery.py`；模块行为/设备测试跟随模块，真实 C/C++ 补丁测试位于 `native/mpv/tests/`。

保留七项工作流：`ci.yml`、`release.yml`、`device-preview.yml`、`update-export-checks.yml`、`mpv-software-check.yml`、`publish-downloads.yml`、`resolver-rules.yml`。构建与预览只上传 artifact；应用/规则的公开发布仍由独立手动入口控制，本次未公开发布。

当前 `docs/` 保留以下 **8 份**说明：

- [当前架构](native-architecture.md)
- [接口替换与兼容](native-api-migration.md)
- [原生构建](native-build.md)
- [本裁剪结果](native-pruning.md)
- [统一验收记录](native-validation.md)
- [播放与设备适配](native-playback.md)
- [模拟器图形环境](android-tv-emulator-graphics.md)
- [MPV 对应源码、重建与替换](mpv-library-source.md)

`.trellis/` 保留有效迁移研究、当前 Android 契约与协作记录；项目工具配置保留。第三方声明、runtime 许可索引、固定来源清单和原始必需许可证继续随源码/应用交付，不与旧产品一并删除。

## 引用、构建与验收状态

裁剪前只读预检未发现保留原生代码、Gradle、脚本或七项工作流读取旧产品树/旧脚本。当前文档本地链接已核验，保留的 provenance 与 baseline 测试引用均为历史来源。规则 profile 的当前 `source` 指向原生资产，旧路径在 `baselineSource` 中。

显式 pinned 0.2.204 APK/JNI 构建与第31轮同包同签覆盖安装属于已留证的阶段结果；Ed25519、正则与弹幕回归的实际执行记录保存在统一验收台账。本轮 UI、分页、EOF 和诊断变更须绑定自己的集成运行，不能沿用旧包通过数。真实账号写入、物理 C3 与完整 Linux libmpv 重编译也分别保留验证边界。

最终源码提交、仓库外干净检出构建、版本、APK/源码附件路径及摘要由主会话统一记录于 [构建说明](native-build.md) 和 [验收记录](native-validation.md)，本页不复制滚动中的交付状态。工作树构建/安装结果不能替代最终源码与生成物绑定。

最终 MPV 源码包必须在 JNI、pins、补丁、构建/替换工具与说明冻结后重新生成，并核对实际 APK 库、staged manifest、源码包内 prepared provenance 和应用内 notices。迁移期间较早的 ZIP 快照摘要不作为最终交付证明。

## 生成物清理顺序

`out/`、`tmp/`、根 `build/`、`.gradle/`、`app/build/`、`core/build/`、`feature/build/` 与 `native/mpv/staged/` 等生成物按下列顺序处理，实际删除结果由中央验收记录；忽略规则或本页的顺序说明不代表已经清理：

1. 将最终 APK、对应源码附件、摘要及验收报告放仓库外，保留固定基线 APK。参考 APK、反编译源码、原始请求样本、一次性截图/日志继续放仓库外。
2. 完成最终源码提交，在外部干净检出使用显式基线或真实 Linux source-build 输入构建；使用独立缓存/输出，验证最终签名、版本、三 ABI、补丁与源码包。
3. 待本机 Gradle/设备验收停止并保存必要证据后，再统一清理旧 `out/`、`tmp/`、build/cache、临时 APK/`.so`、`__pycache__` 及可选工具 `node_modules`。不能提前删除仍服务验收的 staging。
4. 最后复查 `data/`、`media-cache/` 等本地运行目录；如有真实数据先识别归属。源码清理与本地缓存清理分别记录。

`.gitignore` 已移除旧 Android/desktop/WASM 专属路径，保留 APK、密钥、构建/cache、native staging、generated notices 等忽略，并加入 `/data/`、`/media-cache/`、`/reference/`、`/references/`、`/decompiled/`、PCAP/HAR/heapdump 等本地或原始资料规则。Wrapper JAR 与固定源码配置仍可提交。忽略规则生效不代表磁盘产物已经删除。
