# P-DV5-20261228 — MPV Profile 5 过载分级

## Recovery anchor
- 目标：按用户确认的 5561 压测改进方案，先修 dottyback，验证并提交，再定向同步 dev1。只改应用层 MPV 判定、调用、提示文案与测试。
- 基线：上游 `67414989c0da9c0bc0bc833458f381152aed08cc`，dev1 `898ec938418ae5401ab2ccb67e4c2ce9dfa06697`。本任务延续 `docs/C-DV5-20261228-playback-fallback.md`，不更新播放器依赖。
- 进度：上游的两组现场序列、反例和编译已验证。下一步：将本提交的 MPV 改动移植到 dev1，按同一组用例构建并在 5561 复测。

## 依据和取舍（2026-12-28）
- 不改：dev1 基线的 `build/dv5-5561-898ec9384/mpv-load.trace`，16:37:06.086 到 16:37:16.694，媒体进度 6485→8563→11000 ms，累计输出丢帧 141→250→379，偏差 2255→5406→7963 ms。未经处理偏差曾达 13802 ms。
- 原样沿用上游：`MpvDv5PlaybackPolicy.java:24–52` 只看连续同向失步，且把推进不足半速的窗口丢弃。`mpv-load-retry.trace` 的 16:41:54.713 到 16:42:06.509 偏差仅 0→126→24 ms，累计输出丢帧却从 162 增至 746。现有按理想进度回放的测试无法覆盖这两例。
- 采用：保留正常速度、实际软解、选中 P5、队列和输出限制；仍要求连续证据。慢进度但严重失步才提前中止，无失步的持续大量丢帧只给一次建议，不改变播放状态或持久设置。证据为上述设备日志及基线 `PlayerManager.checkMpvDv5Playback`、`MpvPlayer.getFrameTimingSnapshot` 的缓存读数，不推断真实 RPU 色准或提升解码性能。
- 验收：两组原始时间和进度回放、轻载与中断反例、两仓定向测试和编译、5561 复测。回滚：分别 revert 本任务的原子提交，以各自 guard 恢复标签定位。

## 分级与验证
- `MpvDv5PlaybackPolicy.evaluate`：连续两个 3.5–7.5 秒窗口，各新增至少 50 个输出掉帧；保持原有 1×、有效软解观测、同一准备和无中断要求。以实际推进/墙钟时间计，0.5–1.5 时偏差门槛仍为 1.5 秒且同向增长至少 0.5 秒；0.2–0.5（不含 0.5）要求 3 秒且增长至少 1 秒。更慢的停顿、跳进、无效计数不累计。
- 新增 `WARN_DROPS`：连续两窗的掉帧率均达到源帧率减去可显示帧率的一半，才经 `Notify.show` 提示。未知源帧率不推测，未知显示刷新率用片源帧率，不因估算值停播。`STOP_DRIFT` 优先，沿用原有提示和停止处理。`PlayerManager` 在实际变速时清窗，仅在两条新片入口重置提示额度，重建、暂停、拖动不重置额度。
- 一手证据：上述两个现场向量分别先见 `slowVideoClockDoesNotHideSustainedDriftOn5561` 断言失败、`synchronized5561RetryWarnsOnceAndDoesNotBlockLaterDriftProtection` 期望 WARN_DROPS 实得 NONE。最终 `MpvDv5PlaybackPolicyTest` 和六组既有 MPV 回退/输出测试共 58 项全过，Leanback ARM64 Java 编译通过。
- 只处理当前项目策略，不更新上游原生实现、二进制或协议，外部依赖变更、补丁和 ABI 评估不适用。容器标称帧率和显示估算并非实际呈现率，阈值是针对可观测信号的保守策略，不是性能保证。提交与恢复点可由 `git log -1 -- docs/P-DV5-20261228-mpv-overload.md`、`git tag --list "recovery/P-DV5-20261228/*"` 定位。
