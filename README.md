# 红果短剧 TV

面向 **Android TV / Android 14（API 34）及以上**的原生客户端。使用 Kotlin、Jetpack Compose for TV、ViewModel、Coroutines/StateFlow 和 libmpv。

当前 `v2` 正在完成原生迁移与统一验收。实现存在、编译成功和设备通过分别记录；待验证项见[验收记录](docs/native-validation.md)。本次工作不自动发布公开版本。

## 能力与兼容

- 推荐、搜索、分类、排行榜、雷达、新剧与日历、详情、演员及选集。
- 历史、收藏、视频点赞、追更、预约、通知及观看统计。
- 手机验证码、App 验证码、扫码与 MFA 登录，局域网手机输入。
- 评论、回复、弹幕、播放诊断、应用更新及安装包导出。
- 保留原包名 `rocks.aston.hongguotv.mpv`、生产签名及 `update-mpv.json` 渠道；调试包使用 `.debug` 后缀。
- 原数据文件与 SharedPreferences 保持兼容；升级阶段的隐藏 Chromium 读取器只迁移白名单偏好，禁止网络和业务页面加载。
- 保留 Surface 输出、单主解码器、媒体预取、CENC/Range 缓存以及 Vidda C3 Pro 补丁。模拟器不能证明 C3 实机效果。

应用只提供 Android TV 产品。必要 JavaScript 限于签名动态播放规则和外部手机输入页面。

## 目录与开发

三个 Gradle 模块的依赖为 `app → feature/core`、`feature → core`。共享模型、网络、数据、设计系统、播放、媒体与规则按职责组织在 `core/src/`；业务页面按职责组织在 `feature/src/`，测试与资源跟随所属模块。

- [当前架构与接口边界](docs/native-architecture.md)
- [构建、签名与产物验证](docs/native-build.md)
- [接口替换与兼容清单](docs/native-api-migration.md)
- [代码与目录裁剪清单](docs/native-pruning.md)
- [验收记录与未验证项](docs/native-validation.md)
- [MPV 对应源码与库替换](docs/mpv-library-source.md)
- [第三方来源与许可证](THIRD_PARTY_NOTICES.md) · [依赖审计](licenses/README.md)

构建使用 Gradle Kotlin DSL、固定 Wrapper 与依赖版本。JNI 输入必须是哈希核验的原补丁 APK 或真实 Linux 源码重建产物，不能用未打补丁的 arm64 库代替。详细命令及外部输入位置见构建文档。
