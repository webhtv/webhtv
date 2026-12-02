# C-TV-PERF-28 — 播放 OSD 标题不变时跳过重复赋值

## Recovery anchor

- 目标：共享 PlayerOsdController 的常驻／控制层标题与分辨率文本相同时跳过 TextView.setText；内容变化、显示规则、刷新周期和播放行为不变。实机阶段按用户要求暂跳过，不延长旧合成起播链。
- dev4 基线 `40888d098665400e690b98f297a29169ead0e237`，守卫 `C-TV-PERF-28-osd-title-bind`。仅 `PlayerOsdController.java`、`PlayerOsdTitleBindingTest.java` 与本文可写；保护旧 C16 文档及总索引，无其它初始脏路径。不操作设备、设置或依赖。
- 2026-11-30 22:15 CST 进入写入范围，目标 22:22–22:30；实现和真实文本赋值红绿验证约 7–10 分钟，Lead 差异和独立回归/本地收尾约 4–5 分钟。如构建环境延迟只继续必要路径。
- 子任务运行 1/3 已返回 ready：旧实现 6 项均因真实文本变更计数断言失败（零环境错误），两个相同输入用例连续 5 次绑定收到 5 次通知而非 1 次；最小生产修正后 6/6 通过（46 秒）。最初 SpannableStringBuilder 测试 stub 构造问题仅在测试修正为 StringBuilder，保留日志，不算业务失败。
- Lead 已读最终差异：两处标题入口仅增加内容比较，无新增缓存、时序/资源/样式变化。独立 TV ARMv7 回归 21/21 通过（41秒、零失败/错误/跳过）：新增6项、既有屏显设置14项、内嵌标题1项。本任务验收通过，只能报告消除重复文本赋值，不外推 CPU/帧率。
- 当前变更：生产控制器两个最小 hunk、新增一份6项真实 TextView 回归及本文；没有设备、偏好、依赖、布局或其它产品文件变更。原两份脏文档继续受保护。
- 唯一下一动作：沿后续独立优化任务继续；本项完成后不重复该已通过的回归，不把本用例80%的文本通知降幅记为整机性能平均收益。

## 设计与依据

- 当前 `PlayerOsdController.java:252–253` 每秒驱动 render；常驻和控制层标题 `:356–375` 都无条件 `topLeft.setText(join(...))`，即使标题/分辨率不变。隐藏诊断已有主动停止 sampler 的分支（`:237–249,271–292,410–415`），不会将已有保护重新包装为优化。
- [Android 9 TextView 源码](https://android.googlesource.com/platform/frameworks/base/+/android-9.0.0_r1/core/java/android/widget/TextView.java)（2026-11-30，官方源码；读取桥返回方法摘录）：setText 有过滤、文本回调和布局/可访问通知步骤；需要实测回调计数验证实际减少，不能用源码单独声称 GPU/帧率收益。
- 保持原状无视觉风险但每 tick 重设相同标题；缓存播放器/降低刷新频率会引入状态或时效损失，否决。本轮仅比较 TextView 当前实际字符与本次普通 String，跳过相同值，无独立缓存、全局状态或 API；不用于有独立 span 语义的诊断段，不扩展到时钟、进度、网速或媒体徽标。无上游移植、依赖、ABI 或产品/UI 决策，故外部 PR/论文不决定该已知局部模式。
- 两个标题入口都要保留，播放器/来源始终实时读取；标题、分辨率、设置变化及外部对实际 View 文本的修改都必须生效。null 播放器、空标题/隐藏与两路径切换也要通过。只统计少做的真实文本变更与最终文字可见性，不证明整机 CPU、布局帧数或起播变快。

## 验收与回退

- 真实 Robolectric TextView + 可计数 TextWatcher：旧实现相同输入重复产生文本变更，新实现只首次；变化输入及时更新。使用构造完整的 Controller/布局，测试不得只断言新增 helper 自己。
- 通过 TV ARMv7 的定向回归，再由 Lead 读最终 diff 并核对现有屏显契约；不跑全 ABI，不安装设备，不修改所有者/播放时序。逻辑-only 无视觉布局/样式改动，故无需前后截图。
- 本地任务独立提交与唯一 annotated recovery 标签，不推送；任何回归或需要跨出本范围时先退回重定界，不和旧脏文档混提交。

## 实施与最终验收

- 两处原始标题入口仍先读取标题／分辨率并调用原 join，再以 `TextUtils.equals(topLeft.getText(), text)` 比较实际当前字符；相同则不 setText，原有可见性判断照常执行。无额外状态，外部替换实际文字后下次会恢复，分辨率或标题变化即时生效。
- 子任务运行1/3（一次完成，无重新派发）：真实Controller、实际 `view_player_osd` 布局和 TextWatcher；PlayerManager仅在测试中shadow构造及可变尺寸读取，不启动播放引擎。红灯6/6为实际文本回调断言：两个相同输入用例5次绑定产生5次通知；最小修正后6/6通过，仍保留5次标题／尺寸读取。
- 覆盖两入口、同值重复、标题及尺寸变化、实际View文字被外部修改、不同CharSequence的相同字符、空/null标题、null播放器、空尺寸、隐藏/显示、设置开关、控制层强制文字、跨入口往返和诊断抑制。设置在测试结束复原。
- Lead最终审查与独立验证：
```text
./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdTitleBindingTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --tests com.fongmi.android.tv.ui.activity.TmdbDetailInlineOsdTitleTest --offline --console=plain
```
以本机Android Studio JBR执行，41秒退出0。XML分别6/14/1项，总21项，零失败、错误、跳过；没有跑全ABI或安装设备。
- 仓外证据：`F:/temp/webhtv-tvperf/osd-title-stage/` 的 `red.log`（首次测试stub构造环境错误）、`red-assertion.log/xml`（有效红灯）、`green.log/xml`（子任务绿灯）和 `lead-acceptance.log`（独立验收）。
- 收益仅为稳定标题绑定工作量：5次相同输入的真实文本通知5→1（本用例减少80%，后4次不再setText）；不能推断分配、布局耗时、CPU、帧率或起播性能。样式和布局未变，属于逻辑-only优化，不需要视觉回归截图。
- 已发现并处理的风险：测试环境SpannableStringBuilder构造stub差异仅在测试用StringBuilder修正；未添加独立缓存以免过期；保留最新值读取及可见性更新，避免文字变化或外部修改被跳过。最终审查未发现需要额外重派或扩展范围的缺陷。
- 子任务模型通过运行时目录选择；本会话未记录会话级allowlist，不声称任务路由经过白名单授权。Lead独立承担验收，无需用户配置。
