<p align="center">
  <img src="assets/branding/hongguo-icon-circle.svg" width="88" height="88" alt="红果短剧 TV">
</p>

<h1 align="center">红果短剧 TV</h1>

<p align="center">Android TV · webOS · macOS · Windows · Linux</p>

<p align="center">
  <a href="https://github.com/aston314/hongguo-tv-releases/releases/latest"><img src="https://img.shields.io/github/v/release/aston314/hongguo-tv-releases?filter=v*&amp;sort=semver&amp;display_name=tag&amp;label=%E6%9C%80%E6%96%B0%E6%AD%A3%E5%BC%8F%E7%89%88&amp;style=flat&amp;color=DB411E" alt="最新正式版"></a>
  <a href="https://github.com/aston314/hongguo-tv-releases/releases"><img src="https://img.shields.io/github/downloads/aston314/hongguo-tv-releases/total?label=%E5%8E%86%E5%8F%B2%E7%B4%AF%E8%AE%A1%E4%B8%8B%E8%BD%BD&amp;style=flat&amp;color=2E7D32" alt="所有历史 Release 发布附件累计下载次数"></a>
  <a href="https://github.com/aston314/hongguo-tv-releases/issues/new/choose"><img src="https://img.shields.io/badge/%E9%97%AE%E9%A2%98%E5%8F%8D%E9%A6%88-%E6%8F%90%E4%BA%A4%E5%BB%BA%E8%AE%AE-555?style=flat&amp;logo=github&amp;logoColor=white" alt="问题反馈 / 功能建议"></a>
</p>

面向电视和桌面的红果短剧客户端，采用共享页面与本机服务，安装后可独立运行。

[下载安装包](https://github.com/aston314/hongguo-tv-releases/releases/latest) · [问题反馈](https://github.com/aston314/hongguo-tv-releases/issues/new/choose)

## Android 版本

- 仅支持 **Android 14（API 34）及以上**。
- 仅保留 **MPV 播放器**，默认自动解码，可切换软件解码。
- Vidda C3 Pro 默认使用直接 Surface 硬解输出，禁止自动软解回退，保留投影仪画质处理。
- C3 Pro 支持下一视频硬解预热，优先准备下一推荐；实现与验证范围见 [视频预热](docs/mpv-prewarm.md)。
- 仅构建 MPV APK，支持 `arm64-v8a`、`armeabi-v7a` 和 `x86_64`。
- 沿用包名 `rocks.aston.hongguotv.mpv` 和 `update-mpv.json` 更新渠道。

webOS、macOS、Windows 和 Linux 的运行与构建说明见下方文档。

## 主要功能

- 推荐、搜索、分类、排行榜、新剧与详情选集。
- 连续播放、系列剧切季、播放进度恢复与本机历史记录。
- 账号登录、收藏、点赞与云端记录同步。
- 遥控器操作、播放控制、评论与弹幕。
- 应用内更新、安装包保存与播放诊断。

## 开发与构建

Android 使用 Java 壳、Go 本地服务与 MPV，WebView 承载页面和遥控器交互。APK 由 GitHub Actions 构建；构建流程及签名要求见文档。

- [构建方案](docs/build-plan.md)
- [MPV 播放与配置](docs/player-editions.md)
- [MPV 库源码与替换](docs/mpv-library-source.md)
- [应用更新](docs/app-updates.md) · [版本与签名](docs/release-runtime.md)
- [账号登录与云同步](docs/account-sync.md)
- [TV 布局与遥控器交互](docs/tv-design.md)
- [webOS](webos/README.md) · [桌面平台](docs/desktop-platforms.md)
