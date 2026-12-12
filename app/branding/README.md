# 应用图标

采用用户提供的 `files (4).zip` 中的“果实＋播放键”设计，品牌色为 `#DB411E`。保留方形和圆形矢量源文件，去除不参与绘制的导出元数据。

- Android TV 默认入口使用 `app/src/main/res/drawable/ic_launcher.xml`；系统请求 `roundIcon` 时使用同目录的 `ic_launcher_round.xml`。两者保留原生 VectorDrawable 几何，不转为位图。
- 应用内侧栏使用方形标识，品牌色保持 `#DB411E`。
- `hongguo-tv-banner.svg` 使用 320×180 品牌色画布，只保留居中的果实播放图标，不显示应用名称。

TV banner 位于 `app/src/main/res/drawable-xhdpi/tv_banner.png`。正式构建直接使用已提交资源，无需 Node 或绘图依赖。修改 SVG 后，可在仓库外安装开发工具 `sharp`（本次核验版本 0.34.5）并执行：

```sh
node scripts/render_brand_icons.mjs
node scripts/render_brand_icons.mjs --check
```

用 `HONGGUO_SHARP_MODULE` 指定仓库外工具的绝对模块路径。脚本只生成原生 TV banner，并核对 VectorDrawable 文件存在；修改图标 SVG 时须同时更新对应 VectorDrawable 并作视觉核对。`--check` 比较解码后的像素；像素不变时生成模式也保留原 PNG 字节，避免压缩器差异造成无意义变动。
