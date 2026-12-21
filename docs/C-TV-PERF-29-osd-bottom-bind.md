# C-TV-PERF-29 — 进度与网速文字相同时跳过重复赋值

## 范围与计划

- 目标：仅减少播放 OSD 进度／网速已显示相同字符时的 TextView.setText；不降低采样或刷新频率，不改变播放、画质、解码、缓冲、时序、显隐和布局。
- L1 / quick-fix，Lead 直接执行，运行1/3；基线 dev4 9eac1c87362885554a1483aa1f9127e4e1de6e28。只允许 PlayerOsdController.java、PlayerOsdBottomBindingTest.java 与本文三个文件。
- 初始脏文件 docs/C-TV-PERF-16-detail-overlap.md 与 docs/upstream-player-dependency-merge-assessment-2026-08-20.md 受保护，不修改、不暂存。无设备操作、设置迁移、依赖或构建配置变更。
- 2026-11-30 23:06 CST（UTC+8）开始，目标23:18–23:23；红绿测试与最小修正7–10分钟，风险回归及提交4–6分钟。用户要求继续且不再请求审批，本项不引入产品/UI选择。

## 现有依据与决策

- PlayerOsdController.java:252–253 每秒 render；:304–308 调用底部绑定。:390–402 的进度路径仍每次 setText，:405–409 的网速路径仍每次 setText。时钟 :131 为 HH:mm:ss，本轮不碰时钟。
- C28 已落地同一控制器 :356–376 对实际 TextView.getText 与最新普通 String 的 TextUtils.equals 比较，无独立状态。沿用这一已建立局部设计，属于小范围既有模式修正，不做新架构或播放器方案研究。依据参见 docs/C-TV-PERF-28-osd-title-bind.md 的 Android 9 TextView 源码和真实回调验证。
- 保持原状有重复文本通知；缓存播放器读数或降低 tick 会降低时效，拒绝。仅在最终显示字符相同时跳过赋值，依旧每次读取当前位置／时长，网速采样器完全不动。
- 网速字段初值可能为 null；TextView 显示为空串。比较时按同样的空串语义归一化，避免 null 与空串重复互换仍触发赋值。显隐继续由原规则决定，不用上次输入缓存。

## 验收与回退

- 先写真实 Controller + 真实 view_player_osd 布局 + TextWatcher 测试，在生产代码未改时看到重复通知断言失败，然后只修改两个底部绑定方法。
- 进度：5次相同读数只通知1次，每次仍读取位置／时长；同一显示秒内的小幅变化不重设；跨秒、时长变化和小时显示及时更新；负位置归零、直播、空播放器、控制层、设置关闭和未知时长的原显隐保持。
- 网速：相同5次只通知1次，变化即时更新；null／空串隐藏且不重复重设；设置关闭／再开及实际 View 文字被外部修改后恢复。
- 目标验证：TV ARMv7 新增底部绑定回归、C28标题、现有屏显设置、内嵌标题和网速采样器测试；只跑对应一个 Gradle unit-test 目标，不全 ABI、不装机。
- 仅逻辑变化，无布局/样式变化，不需要视觉截图。成功后 task_guard finish 原子本地提交与 annotated recovery tag，不推送。收益只报告消除的文本通知，不外推 CPU、帧率或真机平均提速。

## 实施与验收

- 生产差异只有两处渲染边界：对进度文案与 TextView 当前文本做 TextUtils.equals；网速候选将 null 归一为空串后再比较。仅不等时 setText。时间采样、播放器 position/duration 读取、speed sampler、两处原有 visibility/setVisibility 均未改变。
- 首轮旧实现红灯：5项真实 View 测试中3项因同值重复文字通知预期失败；已保存 `F:/temp/webhtv-tvperf/osd-bottom-stage/c29-red.log` 和 XML。补充空值与格式/显隐边界后，又在旧实现运行7项，其中4个重复/空值断言按预期失败、无错误；`c29-red-final.log/xml`。余下失败已通过最小生产修正。
- 最终验收命令：`./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdBottomBindingTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdTitleBindingTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --tests com.fongmi.android.tv.ui.activity.TmdbDetailInlineOsdTitleTest --tests com.fongmi.android.tv.player.PlaybackSpeedMeterTest --offline --console=plain`；本轮日志 `F:/temp/webhtv-tvperf/osd-bottom-stage/c29-green-acceptance.log`。唯一一次 final Gradle pass 退出0，用时1分03秒：底部7、标题6、屏显设置14、内嵌标题1、速度采样23，**合计51/51，失败/错误/跳过均0**。没有重跑不变的成功测试。
- 对照相同最终字符的受控场景，TextWatcher 通知从每5次赋值产生5次，降为1次；null/空显示维持0次。这是测试中重复文本变更次数减少，不是通常播放期缩短80%，也不测量CPU、内存、帧率、电视起播或整体平均性能。每次进度/速度照旧重新读取和更新，不改变任何播放刷新时效。
- 终检 `git diff --check` 通过。差异只有本任务的控制器、底部绑定测试与本文；初始两份脏文档继续受保护。无设备操作。未发现需扩界的缺陷。

## Recovery anchor

- 状态：生产最小修正与红绿验证均完成，Lead 已审查两处变更及7项底部场景；C29运行1/3尚待本地原子闭合。
- 证据：最终 ARMv7 unit test 51/51，失败/错误/跳过0；`git diff --check`通过。收益只限稳定相同文本的实际 TextWatcher 通知减少。
- 回退：本任务独立提交可单独 revert，不涉及历史优化或原有脏文档。
- 唯一下一动作：task_guard finish 创建本地原子提交及 annotated recovery tag（不推送）。
