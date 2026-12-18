# 移植副项目最新 MyDouyin V5 播放恢复方案

## Goal

让 Android TV 播放请求更接近副项目最新主分支和官方手机的恢复链路，降低空播放模型触发后的失败概率，同时保留当前已经验证的失败停播行为。

## Background and confirmed facts

- 副项目 `aston314/hongguo-tv` 主分支最新提交为 `cb9ed0e`，新增 MyDouyin V5 profile fallback。
- 副项目当前主链路为 `video_tab → mobile V5 → legacy → registered single → old single`。
- 普通 V5 在空响应后尝试备用主机。MyDouyin V5 使用独立的 Xiaomi/Android 14 设备画像和独立的 Medusa envelope。
- 副项目区分官方 tab identity 与普通 V5 identity，在特定恢复路径中复用对应身份。
- 当前 TV 提交 `4716e56` 已修复自动下一集失败后的递进问题，并把多个 provider 绑定到一个匿名身份，同时使用 `b → hl → lf` 的 mobile host 顺序。
- 当前生产包已在海信 VIDAA/MT9655 Android 14 投影仪上验证覆盖安装和 `VIDEO_MODEL_EMPTY` 后停播。

## Requirements

### R1. Preserve player failure safety

自动选中的下一集返回空播放模型或其他取源失败时，播放器暂停、保留当前集和 typed failure、显示控制与诊断入口，不继续请求后续集。健康 EOF continuation 的既有行为保持不变。

### R2. Add MyDouyin V5 fallback

新增与副项目 `cb9ed0e` 对齐的 MyDouyin V5 profile，包括查询字段、请求头、签名查询编码、gzip body、body MD5 和 MyDouyin 专用 Medusa envelope。设备统计字段必须从当前匿名设备身份稳定派生或以等价的受控方式生成，不能把副项目 fixture 中的固定值直接作为所有设备的真实画像。

### R3. Separate protocol identities where required

保留官方 tab identity 与 V5 identity 的边界，使恢复路径能够表达副项目的身份复用关系。普通 V5 与 MyDouyin V5 必须复用同一 V5 identity。不得因 fallback 为每一集无条件重新注册设备。

### R4. Align provider order and bounded recovery

将 source resolver 的首选顺序调整为 `video_tab → mobile V5 → legacy → registered single → old single`。空 HTTP 200 且无 Retry-After 时才进入下一种已定义恢复路径。Retry-After、业务拒绝、权限、TLS 和明确锁定等状态不得被伪装成普通空模型继续扩散。全链路保持总预算和每组预算。

### R5. Keep exact episode and model validation

每个 fallback 只接受请求的 video ID 和 content type 对应的 `video_model`。空 body、缺少所选分集、无可用清晰度、ByteVC2 兼容性和 fallback API 校验继续遵循现有 typed error contract。

### R6. Add regression and integration evidence

测试覆盖 MyDouyin 查询顺序、签名 branch、Medusa wire 结构、gzip body digest、身份复用、host fallback、Retry-After 截止、exact episode extraction、source order 和自动失败停播。完成 Debug/Release 构建、单测、Lint、connected tests，并在已连接投影仪上使用正式签名覆盖安装后执行播放失败停播验证。

## Acceptance Criteria

- [ ] 正常 V5 空响应时按设计顺序尝试普通备用路径和 MyDouyin profile，且每个 identity 的注册次数有上界。
- [ ] MyDouyin 请求的 query key 顺序、关键画像字段、签名 headers、gzip body 和 `X-SS-STUB` 与副项目测试契约一致。
- [ ] 普通 V5 与 MyDouyin V5 复用同一个 V5 identity。官方 tab identity 只在其定义的 tab/recovery 路径使用。
- [ ] Retry-After 或业务拒绝不会继续触发 MyDouyin 或 tab 恢复。
- [ ] 返回其他集、空模型或无清晰度时不会被误认为当前集可播放。
- [ ] 自动下一集失败后播放器停在失败集，不再递进。健康 EOF 仍能继续下一集。
- [ ] `:core:testDebugUnitTest`、`:feature:testDebugUnitTest`、三模块 Debug Lint、相关 connected tests 全部通过，或明确记录设备/网络造成的非代码阻塞。
- [ ] 正式 Release APK 使用现有生产证书覆盖安装到海信 VIDAA/MT9655 投影仪，数据保留，现场验证失败停播行为。
- [ ] 代码、测试、协议来源说明和验收证据形成一个可审查提交并推送到远端。

## Out of scope

- 绕过上游账号、设备或网络风控。
- 修改官方手机应用或其本地数据。
- 复制副项目完整 WebOS/Go resolver 或其与 Android TV 无关的 UI、媒体缓存和桌面代码。
- 用固定 Xiaomi 设备值伪造所有投影仪真实硬件信息。
- 取消当前失败诊断、自动停播或播放器 source fencing。

## Open questions

- 无阻塞产品问题。MyDouyin profile 的具体随机字段实现以副项目 wire/test 契约和当前 Kotlin 安全边界为准，真实上游是否解除投影仪风控仍属于外部状态。
