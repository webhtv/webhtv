# C-TV-PERF-09 — 缺失海报时仅构造实际显示的占位图

## Recovery anchor

- 目标：去掉点播文字占位图被立即丢弃的一次 `TextDrawable` 构造；原显示字符、颜色、4 dp 圆角、Glide 路径和缩放/可见性不变。
- dev4 基线 `62a5e02c5a17342762a2bdcc6eb6d09870910950`，守卫 `C-TV-PERF-09-poster-fallback`。允许共享 `ImgUtil.java`、TV 回归测试、本任务文档与索引。初始干净，无设备、APK 或设置变更。
- 2026-11-30 11:53 CST 开始，预计 12:07–12:15：旧版复现 5–8 分钟、修正/复验 6–10、收尾 3。
- 旧版真红灯：ARMv7 两项中，占位点播用例按预期报告 `expected:<1> but was:<2>`；非点播用例通过，没有错误或跳过（仓外 `poster-fallback-tv32/red-tv32.log`）。
- 去掉弃用的矩形构造与文字生成的私有 `vod` 参数；电视 ARMv7 定向 2/2 通过（52 秒），点播回退只构造实际使用的一个 Drawable，非点播仍为一个。
- 唯一下一动作：封存本次独立优化；电视真机慢帧复测保持待设备，不用本地对象计数代替帧时实测。

## 依据与验收

- `ImgUtil.java:112–132,165–182,188–217`：只有缺少/失败的海报路径调用文字占位。`vod=true` 先构建矩形并丢弃，之后总是将同字符、颜色和 4 dp 圆角的第二份 drawable 交给 ImageView。非点播本来只有一次构建。
- 本地 Gradle 缓存 `com.github.jahirfiquitiva:TextDrawable:1.0.3`（2026-11-30，`javap -c -p` A）：`buildRect(String,int)` 设矩形后调 `build` 并 `new TextDrawable`；`buildRoundRect` 无条件重设形状、半径、文本和颜色，再构造实际结果。`ColorGenerator.java:57–58` 按固定字符哈希选色，重复查色无副作用。无上游迁移、版本或新视觉设计。
- 不改会继续浪费每次缺失点播海报回退的一个对象及构造步骤；改为真的矩形会改视觉，不采用。只构建原本最终使用的圆角对象，让占位生成不再接收无关的 `vod`。`vod` 仍用于调用层的缩放、可见性、图片请求和重试。
- Robolectric 计数旁路只观察 `Builder.build(String,int)` 并直接执行原方法。通过 `ImgUtil.load` 验证点播 2→1、非点播保持 1 次，字符、颜色、实际圆角 drawable 和非点播可见性保持。已连接设备只有模拟器，低配真机对照继续保留；不据此宣称帧率或全部图片性能提升。验证后本地独立提交/恢复标签。

## 验收结果

- `./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.utils.ImgUtilPlaceholderAllocationTest --offline --console=plain`：原版 1/2 通过，点播实测 2 次构造；候选 2/2 通过，无失败、错误或跳过。两条路径挂上实际生成的圆角 Drawable，首字、空标题全角叹号、调色板、缩放和可见性断言均通过。保留 4 dp 参数与请求出错回退流程。
- Lead 检查生产差异与 `git diff --check`：私有参数和构造调用以外未改。日志在 `F:/temp/webhtv-tvperf/poster-fallback-tv32/{red-tv32.log,green-tv32.log}`。未装包、改设备或设置；可用本地 `recovery/C-TV-PERF-09-poster-fallback/` 标签定位回退。
