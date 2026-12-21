# C-TV-PERF-12 — 区分 Exo 首次加载、提取和选轨等待

## Recovery anchor

- 目标：用同一隔离 ARMv7 离线夹具五对新/热会话，拆分 C-TV-PERF-11 的加载→选轨差，找出最有证据的下一条优化路径；不改生产行为。
- dev4 基线 `1c294bdfe22209bdf095c5aae544e6e7741d0faa`，守卫 `C-TV-PERF-12-exo-track-gap`。临时改动仅 `MediaSourceFactory`、`DualSubtitleTrackSelector`、`ExoTrackGapProbe`、`AssPrototypeActivity`、`Tv32PlaybackPerformanceDeviceTest`；只提交本任务文档及索引。没有初始脏路径。仓外 `F:/temp/webhtv-tvperf/exo-track-gap-tv32/probe-sources` 存修改前后字节及 SHA 恢复清单。
- 2026-11-30 12:37 CST，目标 12:57–13:09；探针/构建 11–18、设备 4–7、复核封存 5–7 分钟。只在 5556 操作已核验的 `tv32lab` 临时双包，不更改原包、设置或备份。
- 隔离 ARMv7 双包通过（1m31s，单夹具输入）；离线门禁接受 1 份样本、拒绝 4 类异常，无 ADB。已核对固定 AVC+PCM 片源、测试入口/标记、签名、UID 隔离所需的 manifest 与两包 SHA。编完按清单散列恢复 app 源码，`git status --porcelain -- app` 为空。
- 运行 1：4 对样本完整；第 5 对夹具的 `am start -W` 未返回成功，系统事件显示 Activity 已创建并 resumed、无显示完成回执，后由清理停包。未确认根因，不将它算出帧样本。独立核实原包留存、隔离包为空，脚本确认主偏好未变。保存原完整尝试至 `attempt-1`，不拼接结果。
- 运行 2：只换临时 profile 夹具启动方式（target Context 启动，保留 ActivityMonitor、12 秒状态校验、实际出帧与解绑）。重建通过（1m17s），按第二份清单再恢复 app 源码。整轮独立 5 对/10 次通过，未拼接运行 1；设备保护和 Lead 原始数据复算通过。
- 唯一下一动作：从 `MediaPeriodHolder.applyTrackSelection` / `ExoPlayerImplInternal.handlePeriodPrepared` 到播放进度更新投递 mark 出内部工作，再与 `ExoPlayerImpl` 应用线程回调对齐；不把现有剩余区间直接算作线程等待或据此更换解码器。

## 依据与阶段口径

- C-TV-PERF-11 5/5 配对加载通知→选轨通知成对中位差约 482 ms；这批数据不区分函数执行和跨线程交接。按现有实现观测，不改选轨、媒体、缓存策略。
- 本地 pinned `third_party/maven/androidx/media3/*/1.11.0-alpha01-fongmi/*-sources.jar`（2026-11-30，实际源码 A）：`BundledExtractorsAdapter.java:84–115` 确认 `sniff/init` 与 underlying extractor 转发；`ProgressiveMediaPeriod.java:934–942,1007–1014` 说明 `endTracks` 和 `seekMap` 都调度准备，且仍须轨道格式齐备。`LoadEventInfo.elapsedRealtimeMs` 是事件本身时间，不等同回调送达时刻（该源码 `LoadEventInfo.java:55–56`）。
- `MediaSourceFactory.java:322–332,408–421` 与 `DualSubtitleTrackSelector.java:139–162` 是当前已用 seam。只为调试夹具的独立 owner 包装实有 extractor 的 sniff/init/read 与输出边界，并测当前 selector（包括原 delegate 调用），不录媒体数据或 URI。拆分加载事件→最早提取调用、提取到 endTracks/seekMap 发出、其后至 selector 入口、selector wall/线程 CPU、selector 返回→主线程 Tracks 回调；后三者间隙可能包含处理与等待，不能以剩余时间当纯调度延迟。
- 方案对比：只看 analytics 通知不修改代码但不能确定实际运行；改 Media3 二进制/依赖风险大且不必要；采用仅隔离 APK 的短生命周期委托探针，编完按散列恢复。没有上游版本、补丁或编解码策略移植，相关 PR/论文不用于裁定本实验。
- 五个独立 PID、组内进程相同且新建两次 Activity/引擎、同片源/解码器、十次真实出帧与解绑。要求每样本 loader/metadata/select/notify 原始数据可配对，并单独报告通知误差、CPU 和 wall，阶段中位差不能相加。结束独立核对两个包槽为空，原 APK 和主偏好前后不变；不称为开机冷缓存、正式播放页 TTFF 或低配真机结果。

## 5556 隔离实测及裁定（2026-11-30）

设备门禁：Android 9 电视 ARMv7，两包同单一签名、测试归属/标记、固定 960×540 媒体 SHA 核实。构建只选 `Tv32PlaybackPerformanceDeviceTest.java`，不是全量 AndroidTest。`F:/temp/webhtv-tvperf/exo-track-gap-tv32/{build-tv32-attempt2.log,verified-apks.json,probe-sources/receipt.retry.json,pair-{1..5}.log,sampling-audit.jsonl}` 为此次验收证据。`attempt-1` 独立保留启动回执失败与前 4 对，不纳入本表。

5 次 instrumentation 各 1/1、5 个独立新 PID，组内两个新会话同 PID，10/10 实际输出并解绑，同一视频解码器。引擎创建开始→首帧各列中位数为新进程 1452.1 ms、同进程 585.2 ms；逐对差中位 866.9 ms，五组同向。与 C-TV-PERF-11 不是 A/B。

| 区间 / 指标 | 新进程中位 (ms) | 同进程中位 (ms) | 成对中位差 (ms) |
| --- | ---: | ---: | ---: |
| 加载通知 → 选轨通知 | 463.2 | 101.0 | +349.0 |
| 加载事件 → 首次提取调用 | 64.8 | 5.2 | +59.4 |
| 提取调用 wall（截至输出标记） | 37.5 | 4.9 | +31.1 |
| 提取调用线程 CPU | 32.8 | 4.7 | +26.0 |
| 输出标记 → selector 入口 | 3.1 | 1.6 | +1.3 |
| 选轨调用 wall | 67.7 | 10.8 | +55.2 |
| 选轨线程 CPU | 48.4 | 4.2 | +41.5 |
| selector 返回 → 主线程选轨通知 | 351.8 | 132.4 | **+194.8** |

**判读：**5/5 对中最后一个区间都更慢，且是本次测得的最大单段成对差（初次尝试的 4 对方向也一致）。真正的提取和选轨工作亦有差距，但不是最大单段。`LoadEventInfo` 事件→加载通知的成对中位差约 −1.2 ms，不支持把整个差距当成统一的主线程通知迟到。`endTracks/seekMap` 只是已发出两个信号，不能等同所有格式已就绪。各项中位数不相加。

**可行动边界（本地同版 sources.jar）**：`MediaPeriodHolder.java:211,337` 有准备和应用选择，`ExoPlayerImplInternal.java:3452,1055–1071` 调度内部准备/播放更新，`ExoPlayerImpl.java:389,2488` 跨应用线程并通知 Tracks。现有探针未拆内部回调、renderer 应用和 Looper 排队，不能把 194.8 ms 定为其中任何一项。先据此归因再改，不把隔离离线测量当作用户正式场景提速。

**保护**：两轮脚本均核对原 APK 和主偏好散列不变，两个临时包移除。Lead 另核对当前原 APK、包槽和空 app 源码 Git 差异，从 5 份原始记录复算关键指标；不导入备份、不提交临时 Java 探针、不推送。恢复标签 `recovery/C-TV-PERF-12-exo-track-gap/`。
