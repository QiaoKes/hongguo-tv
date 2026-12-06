# Android MPV 播放与打包

Android 仅支持 Android 14（API 34）及以上，只保留 MPV 播放器。

- 包名沿用 `rocks.aston.hongguotv.mpv`，调试包为 `.mpv.debug`，保留现有 MPV 用户的覆盖安装与数据。
- MPV 默认自动解码，保留软件解码选择、切源隔离、绿帧检查、停播栅栏和比例校准。
- Vidda C3 Pro 自动模式使用 `mediacodec_embed` + `mediacodec`，禁用 MPV 和应用层软解回退。SurfaceView 居中等比显示，保留原始码流尺寸；实机证据与限制见 [Vidda 硬解输出](mpv-vidda-hardware-output.md)。
- 已删除标准版、Media3 依赖、HTML5/Media3 自动回退及其设置、Android 5 独立渠道。
- Android 使用现代全屏、前台服务、签名信息和 MediaStore Downloads 接口，无旧存储权限申请。
- 旧浏览器补丁位于 `webos/app/compat.js`、`compat.css`，只由 webOS 打包加载。

GitHub Actions 执行 `testMpvReleaseUnitTest assembleMpvRelease lintMpvRelease`，仅发布
`hongguo-tv-mpv-<版本>.apk`、`update-mpv.json`、校验和及 MPV 对应库源码包。
继续保留三个 ABI；Android 版本不决定 CPU 架构。

旧安装包不再构建；本次未操作远程历史 Release 附件。
