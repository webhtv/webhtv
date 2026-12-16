# C-TV-PERF-24 — 正式电视起播：提取、选轨与回调

## Recovery anchor

- 目标：接续 [C23](C-TV-PERF-23-ordinary-media-stages.md) 正式 `VideoActivity`，验证从首字节到 renderer 输入格式中实际的提取器元数据输出、选轨调用和主线程通知边界。不调播放器。
- dev4 `16592ce91e40940bb3a11a8b5a838b11c2d49c54`；守卫 `C-TV-PERF-24-ordinary-prepare`。临时 `MediaSourceFactory`/两个 fixture probe/`DualSubtitleTrackSelector`/C22 设备测试，最后只提交本文。保护两处 C16 未提交文档。仓外 `F:/temp/webhtv-tvperf/ordinary-prepare-tv32/probe-sources` 存准确源码、SHA 与恢复单。
- 2026-11-30 17:46 CST，目标 18:06–18:18；准备/构建 9–14、设备 6–11、复核 4–7 分钟。仅 5556 ARMv7 隔离程序，原 APK 与主偏好前后保护。
- 单夹具 ARMv7 APK 构建通过（1m07s），签名、媒体、ABI 和两个测试报表入口已核验。临时 app 源按散列原样复原/删除，无 app Git 差异；离线协议接受 5 条有效、拒收 5 类异常。
- 5556 五个不同 PID 均通过所选 URI、双轨提取、选轨、实际音视频及继续播放；独立复算后，首字节→所有 metadata 输出中位 230.6 ms，但提取器调用 wall 仅 37.1 ms；选轨结果返回→主线程通知中位 114.4 ms。原 APK 和主偏好保持。
- 唯一下一动作：在相同正式路径继续核对 Media3 progressive loader 的外层循环、数据可用与线程等待边界，优先解释首字节→元数据中未被提取函数计时覆盖的区间；不猜实际根因或修改策略。

## 依据与验收

- C23 只有首字节和输入格式回调，区间不等同解析。`MediaSourceFactory.java:322–332,412–421` 的本地逐媒体 extractor 和 `DualSubtitleTrackSelector.java:139–162` 原有 delegate 是本次两处可观察点；临时只匹配同一合成 URI，保留实际正式播放器与原有工厂/选轨行为。
- [C12](C-TV-PERF-12-exo-track-gap.md) 的 debug host 已验证透明 wrapper；这里另记每轨 `TrackOutput.format`，避免把 `endTracks`/`seekMap` 当作已经有格式。当前 pinned Media3 *-sources.jar（2026-11-30，A）`ForwardingExtractorOutput.java:34`、`ForwardingTrackOutput.java:45`、`ProgressiveMediaPeriod.java:934–942,1007–1014` 确认对应输入/处理顺序；不改版本、ABI 或任何二进制。无另一个实现、PR 或论文用于替换这条路径。
- 记录 sniff/init/read 到全部四个 metadata 输出点的 elapsedRealtime wall 和 loader 线程 CPU、首次有效双轨 selector 的 wall/CPU。再和 C23 的首网络读、轨道通知、renderer 格式及输出对齐。`selector` 返回→通知仍可能含内部分配、应用轨道和队列，不能当纯排队。不是分别独占或可相加的指标，不改媒体/画质/参数。
- 保留每轮新 PID、选中 URI、视频实际出帧、音频位置开始推进和继续播放。严格归属、顺序、断言和默认 opt-out；失败不补采或拼样。验签、原 APK/主偏好 SHA 和清完隔离双包必须通过；Lead 独立读原始时标及复核。最终只算模拟器同装置的证据，不称实机提速。

## 5556 的正式路径阶段结果（2026-11-30）

ARMv7 单夹具构建 1m07s（非全量 AndroidTest），APK 归属、测试入口、固定片源和签名核对。五个新隔离应用进程各 1/1 instrumentation，每个原始文件有同一 PID/同一 run 的完整两个报表；没有强制系统冷缓存或使用其它设备。缺显式参数时 `-4` 且无样本。离线解析接受 5 个合格样本、拒绝 5 类异常。证据 `F:/temp/webhtv-tvperf/ordinary-prepare-tv32/{run-1.log ... run-5.log,verified-apks.json,sampling-audit.jsonl,default-optout.log,build-tv32.log,probe-sources/receipt.json}`。

| 已观察区间 | 五轮中位 (ms) |
| --- | ---: |
| 首次正数读取 → 两轨格式、endTracks 和 seekMap 全部发出 | **230.6** |
| 其中被观测的提取器调用累计 wall／CPU | **37.1／28.5** |
| 全部元数据发出 → 进入双轨 selector | 1.8 |
| 双轨 selector 调用 wall／CPU | 52.9／32.7 |
| selector 返回 → 应用线程轨道选中通知 | **114.4** |
| 提取器视频／音频格式输出 → 对应 renderer 输入格式回调 | 238.5／257.8 |

`sniff/init/read` 局部计时可以略早于第一正数网络读（五轮相对首读的开始中位 −0.8 ms）；逐样本用首读→元数据减去被包装的函数 wall，得到约 **199.5 ms** 未被覆盖的差额。这个差额不是纯 I/O 或纯调度指标：还可能含未覆盖的提取调用间逻辑、后续读取、loader 外部等待及线程调度。各阶段中位不相加；selector 返回到通知也不能只归为主线程排队。

五次视频和音频格式回调、对应首帧及音频位置推进且继续播放，位置中位 1061 ms；Media3 报告视频 decoder 初始化聚合中位 92 ms，未观察到音频初始化或复用报告（不等同零成本或未解码）。首字节到视频/音频 renderer 输入回调中位 450.6/470.0 ms，仍属于对照诊断，不作 C23 前后 A/B，亦非真机上屏／可听起声。

Lead 复算五个 PID 和所有原始时标，核对原 APK、两隔离槽均空；脚本对比主偏好前后散列不变。五处临时 app 路径已按 SHA 原样复原/删除。本阶段只保存文档，保护两份 C16 资料，不导入备份、不推送。本地恢复标签 `recovery/C-TV-PERF-24-ordinary-prepare/`。
