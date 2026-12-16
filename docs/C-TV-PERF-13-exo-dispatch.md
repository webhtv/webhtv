# C-TV-PERF-13 — Exo 选轨返回、投递及主线程通知

## Recovery anchor

- 目标：同一 5556 电视 ARMv7 离线夹具五对，拆分 C-TV-PERF-12 的 selector 返回→通知段，区分播放线程投递前 wall/CPU、投递到主线程开始执行、及通知前主线程工作；保持播放策略。
- dev4 基线 `86cb191649c1d305715cbe860a4e2137a558ca16`，守卫 `C-TV-PERF-13-exo-dispatch`。仅允许 `ExoUtil`、`DualSubtitleTrackSelector`、`ExoPlaybackDispatchProbe`、调试宿主及 `Tv32PlaybackPerformanceDeviceTest` 临时写入；最终只提交本文和索引。初始无脏路径，仓外 `F:/temp/webhtv-tvperf/exo-dispatch-tv32/probe-sources` 存源码前后字节、散列恢复清单。
- 2026-11-30 13:00 CST 起，目标 13:15–13:25：准备/构建 8–12、设备 4–7、复核封存 3–6 分钟。仅 emulator-5556 隔离双包，原 app APK 和主偏好前后比对，不修改或导入备份。
- 纠正临时 HandlerWrapper 的 `sendEmptyMessageDelayed(int, int)` 真实编译签名后，隔离构建通过（1m22s，仅单夹具）；离线门禁接受 1 份有效协议、拒绝 5 种错误。已钉住 APK/签名/固定片源/测试入口；编完按清单恢复 app 源码并核对无差异。
- 五对十次出帧/解绑、同一更新消息内的通知归属、原 APK/主偏好与两个包槽保护均通过；Lead 独立从原始行计算并复核 app 源已恢复。
- 唯一下一动作：先把测试 `runOnMainSync` 轮询换为事件驱动等待作同场景反证；如果投递延差仍在，用短时间窗检查应用主线程正在执行的工作与未被调度区间，实机再确认。不改选轨、渲染器或线程优先级。

## 依据和验收

- 首访慢在 C-TV-PERF-12 的 post-select→notice 成对中位差 +194.8 ms。实际 pinned `third_party/maven/.../1.11.0-alpha01-fongmi/*-sources.jar`（2026-11-30，源码 A）：`ExoPlayerImplInternal.java:1055–1072,3452–3498` 确认选择后的应用、启用 renderer、内部更新投递；`ExoPlayerImpl.java:388–391,1183,2488,2547` 用独立 handler 接收更新、批量清理并同步 flush tracks 事件，`DefaultAnalyticsCollector.java:518,920` 同事件派发。`ExoPlayer.Builder.setClock` 与 `Clock/HandlerWrapper` 合约已核对。
- 只启用一次调试 host owner；使用 Media3 `Clock.DEFAULT` 委托所有时钟和其它 handler，仅包裹已核验类构造直接创建的 `playbackInfoUpdateHandler` 的 `post`。在被执行的同一个 Runnable 内匹配第一次真实选中视频的 Analytics 通知；只有在同一个播放线程测得 selector 返回和投递才接受。检查每播放器只有一个精确 handler。
- 测量选轨返回→调用 post（wall / 同线程 CPU）、调用 post→Runnable 实际开始、Runnable 开始→通知。这里 post 到执行包含入队调用成本；投递前包含不止 renderer 的后续处理和 off-CPU 时间，不能分别认定为纯排队、纯 codec 或单个函数耗时。
- 不直接更换依赖或改 Renderer，以避免污染同源测量；仅原逻辑与临时转发探针作对照，日志相关诊断粒度不够。本次无上游候选移植、锁、AAR、补丁或 ABI 修改，不需要额外外部 PR/论文改变探针设计。临时源码 hash 核完即恢复；另保存编译日志、APK 与脱敏原始行。
- 五对各独立 PID、组内新建两次同进程会话，保持 AVC+PCM 和实际 codec 一致，10 次均出帧/解绑。时间标记完整、顺序及 owner/PID 能核对，失败不拼接。只安装并移除本轮已登记散列的隔离包；结束比对原 APK、主偏好与两个包槽，独立复算。所有收益结论仅限此测量的模拟器，不称正式播放页或真机提速。

## 5556 隔离实测与裁定（2026-11-30）

ARMv7 隔离构建 1m22s，仅设备测试 `Tv32PlaybackPerformanceDeviceTest.java`，不是全量 AndroidTest。离线协议接受 1 份样本、拒绝 5 种异常。`F:/temp/webhtv-tvperf/exo-dispatch-tv32/{build-tv32-abi-fix.log,probe-sources/receipt.json,verified-apks.json,pair-{1..5}.log,sampling-audit.jsonl}` 记录产物身份、固定媒体和原始计时。探针仅进该隔离 APK，源码先校验修改后 SHA，再恢复原字节、移除临时新文件。

五次 instrumentation 各 1/1、五个独立 PID，组内新建两个 Exo 会话同 PID，10/10 实际视频输出并解绑，同解码器。总首帧各列中位数 969.9 / 370.1 ms，逐对差中位 605.3 ms，5/5 同向；不同阶段结果不能当 A/B。每样本只匹配一个更新 Handler，且首个有效 `onTracksChanged` 直接发生在该投递 Runnable 中。

| 区间 | 新进程中位 (ms) | 同进程中位 (ms) | 成对中位差 (ms) |
| --- | ---: | ---: | ---: |
| 选轨返回 → 调用 post（wall） | 7.103 | 1.622 | +5.198 |
| 同播放线程 CPU | 6.908 | 1.626 | +4.994 |
| 调用 post → 主线程开始执行所匹配 Runnable | 288.518 | 103.830 | **+176.305** |
| 主线程开始执行 → 真实选轨通知 | 2.270 | 1.671 | −0.083 |
| 选轨返回 → 真实选轨通知 | 298.097 | 107.927 | +182.451 |

五对消息交付差分别为 81.088、192.299、63.797、209.958、176.305 ms，全部同向；不同列成对中位差不能直接相加。投递前 wall/CPU 都没有同量级额外开销，因此本夹具不支持优先改选轨后处理或 renderer 初始化。消息交付从调用 post 起算，包含入队与等待，不能据此区分主线程已有工作、屏障、轮询测量干扰和模拟器调度。优先做一次无主线程轮询的对照，只有差距保留才追具体任务；不猜测性使用异步 Handler 或提高线程优先级。

设备验收：脚本核对原 APK 与主偏好 SHA 前后一致；Lead 独立读取原 APK、检查两个包槽为空、逐对解析原始行并确认 app 路径无差异。没有覆盖原 APK、改设置、导入备份或提交探针。本地恢复标签 `recovery/C-TV-PERF-13-exo-dispatch/`；未推送。
