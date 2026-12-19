# 弹幕搜索浅色精修与状态反馈

## 范围和决策
用户选择「浅色卡片精修」。仅修改 DanmakuSearchInputDialog、英/简中/繁中字符串、对应测试和本文。不改搜索来源、匹配规则、播放器、深色弹窗或全局 HTTP 超时。使用 task_guard danmaku-search-feedback（standard）。基线 dev2 / 09a296cb676c8f3f031ebf69b8fd8164b3292d55；初始工作区干净。

## 事实与设计依据
- 本地源码（A级，基线 revision，2026-12-07）：DanmakuDialog.java:119–130 选择白色输入弹窗；DanmakuSearchInputDialog.java:349–378、407–434 已有按钮/IME 提交、转圈和错误分支。不能断言完全没有请求或反馈。
- DanmakuSearchIntent.java:9–28 保护当前请求身份；catvod 的 OkHttp.java:170–175 配置 30 秒分阶段超时，不是整次请求截止时间。
- 5557 日志（B级）：/tmp/webhtv-danmaku-5557-Wyb1ux.log 的 PID 4782 有 553 行，其中 215 条 chatty 汇总，无关联这次点击的搜索标记；无法判断请求是否发出或卡死，不声称日志被压缩的内容一定是搜索。
- Apple HIG（A级，2026-12-07 在线原文）：https://developer.apple.com/tutorials/data/design/human-interface-guidelines/progress-indicators.json 。未知总进度用不定进度，持续可辨认、有操作文字，不伪造百分比。
- Android Material（A级，2026-12-07 在线文档）：https://developer.android.com/reference/com/google/android/material/progressindicator/CircularProgressIndicator 。沿用现有依赖和原生控件，不引入库。
- 上游提交/PR/revert、论文/性能基准及外部同类工程：本次局部补齐既定 Material 交互，没有上游移植、算法或性能结论，这些类别不适用。
- 无 PRODUCT.md / DESIGN.md。Impeccable context 非法指令退出；按现有截图、源码和精修规范执行，不安装或修复工具。

方案：不改会保留等待不清楚的问题；整套平台搜索页会改变播放器内交互；采用局部适配，保留白色/蓝色卡片，改善标题、输入与关闭触控区，同步按钮文案和状态区。成功显示原来源/结果；空结果与失败不同，失败可重试。日志只记事件、耗时和数量，不记录关键词、URL 或原始响应。过期响应须关闭 body；加载时忽略重复 IME，避免误取消；非 2xx 明确为失败。保留现有网络策略，始终可关闭取消。

## 计划与验收
1. 真实 Dialog 设备红测：等待文字、结束状态、重试、过期响应清理、短窗口可见性；基线截图。
2. 本类局部实现及三种现有语言资源，不增加抽象层或改公共接口。
3. 隔离 androidTest（全量有既有无关编译错误），在5557验证状态、横屏和真实键盘，同场景前后视觉验收。当前实景截屏已回到播放画面，不能充当匹配Before。
4. 独立验收，安装已验证 mobile 构建，task_guard finish 原子提交及本地 annotated tag，不push。

回滚：revert本任务提交，不改写前一个菜单修复；不卸载、不清空应用数据。

## 验收记录（2026-12-07）
- 5557 基线 4 项用例中 3 项按预期红测（等待文字、失败重试、过期响应关闭）；成功结果对照通过，见 `build/danmaku-search-feedback/baseline-test.log`。
- 候选 mobile arm64 APK 构建成功（`final-build.log`），leanback 共享 Java 编译通过（`acceptance-build.log`）。定向单元测试 13 项通过（搜索意图 4、来源 2、URL 策略 7）。5557 的定向设备回归 9 项通过（`final-test.log`），包括真实单击提交、重复提交抑制、空结果与重试、不可读响应、过期响应释放、配置校验、关闭弹窗不取消独立自动搜索，以及键盘可见与提交后收起。手动选择仍沿用原播放器调用和全局取消，避免晚到的自动结果覆盖选择。
- 同一设备、横屏 1920×1080、同一浅色弹窗宿主下，逐组审阅 `before-{loading,error,results}.png` 与 `after-{loading,error,results}.png`。`after-keyboard.png` 与 `after-keyboard-submitted.png` 验证真实键盘没有遮住搜索按钮，点击一次即收起键盘并显示等待状态。原拼音输入法在独立系统设置搜索中也没有绘制键盘，无可靠键盘 Before；经用户同意以临时 Simple Keyboard 验证，随后卸载并核验原默认输入法、启用列表及硬件键盘设置已恢复。
- 同一候选 APK 已在 5557 覆盖安装并启动到 WebHTV 首页；未清空应用数据。截图和日志位于 `build/danmaku-search-feedback/`，不随提交发布。

## Recovery anchor
状态：实现、定向测试、视觉验收及设备部署已完成；本地关闭以 task_guard 生成的提交和 annotated recovery tag 为准，不推送。
范围和回滚：见上。历史日志无法确定当时具体点击是否发出请求；不把设备拼音输入法问题归为搜索回归。
下一步：使用本任务的本地提交与恢复标签交付。
