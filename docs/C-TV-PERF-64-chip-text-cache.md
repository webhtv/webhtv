# C-TV-PERF-64 — 缓存屏显诊断中的芯片信息行

## 范围与最小设计

- L1 / quick-fix；C64（运行 1/3）。基线 0bf5b8e8b5d046a809a5f4b1cabbfbde523d46b0。只允许修改 PlayerOsdController.java、PlayerOsdChipTextTest.java、本任务记录。task_guard 已保护两份初始脏文档：docs/upstream-player-dependency-merge-assessment-2026-08-20.md 与 docs/C-TV-PERF-16-detail-overlap.md。
- 观察：PlayerOsdController.java:82–85 已对设备、系统和 WebView 信息惰性复用；getChipText()（初始约 :1669）每次刷新都重新读取只读 Build 字段并 join。选用同一静态惰性缓存模式，不增加设备读取、配置或业务状态。
- 决策：保留原文字、Build SDK 分支、字段顺序和 join 规则；只缓存生成后的芯片行。动态屏幕模式、网络、播放器或速度数据均不缓存。不改则每轮重复 join；静态缓存与现有稳定设备文字缓存一致，改动最窄且可独立 revert。
- 完成标准：首次读取文本不变且仅执行一次真实 join；后续重复调用返回相同文本且不再次 join。无显示/布局、播放、设置或 API 变化；不外推 CPU/FPS/功耗收益。
- 回滚：单独 revert C64 提交即可恢复每轮动态格式化；不涉及持久数据或迁移。

## 测试与实施

- 先写 PlayerOsdChipTextTest：实际构造 OSD controller，调用真实 getChipText 五轮；Shadow 只计数 join，再直通真实 join，并断言文本与一次拼接。
- 首次红灯命令因 Robolectric 默认尝试加载本机不存在的 conscrypt_jni 结束于测试环境 UnsatisfiedLinkError；加入仓库现有 ConscryptMode(OFF) 配置后，不改生产代码重跑。
- 有效红灯结果：1 项失败，断言 expected 1 but was 5，确认覆盖的正是重复 join（日志 F:/temp/webhtv-tvperf/c64-chip-red2.log）。
- 生产差异仅新增 cachedChipText 静态 volatile 字段；getChipText 首先返回已缓存值，首次调用仍原样执行 SDK 分支、字段读取和 join。不改变格式、分支、展示位置、采样周期或其他诊断数据。后续调用省去芯片文本 join/StringBuilder 路径；未测实际分配字节、CPU、帧率、功耗或设备收益。
- 绿灯命令：`./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdChipTextTest --offline --no-build-cache --no-parallel --console=plain`，41 秒 BUILD SUCCESSFUL；新鲜 XML 为 1 通过、0 失败、0 错误、0 跳过（日志 `F:/temp/webhtv-tvperf/c64-chip-green.log`）。五次真实 getChipText 调用保持原文字，观察到 join 调用 5→1。
- Lead 验收：完整变更限定 Controller、新测试及本记录；diff --check 通过。测试确实调用实际 getChipText 和 join，观测 Shadow 只计数并直通真实 join；静态缓存前后清理与恢复。原来显示文字、Android S SOC 分支和字段顺序不变；无新增未处理风险。
- 首次测试进程因 Robolectric 尝试加载本机缺少的 conscrypt_jni 而失败；按现存测试惯例关闭该非必要 Conscrypt 后，有效红灯与绿灯均完成。此为夹具环境调整，不是生产问题。
- 未执行安装、设备测试或远端推送。已知效益仅为芯片文字首轮 join 从每次刷新执行改为每个进程一次；不宣称 CPU/FPS/功耗提升。

## Recovery anchor

- 目标：复用静态硬件/主板信息拼接结果，维持原显示文本；三文件边界，保护上述两份初始脏文档；当前分支 dev4。
- 已完成：旧实现有效红灯为 5 次调用/5 次 join；新实现定向绿灯 1/1；实际文本不变；scoped diff --check 通过。
- 未提交变更仅 Controller、新测试和本任务记录；上游评估记录及 C-TV-PERF-16-detail-overlap.md 仍受保护。无待验证生产编辑。
- 唯一下一动作：task_guard finish 原子提交并创建本地恢复标签，不重跑成功测试。
