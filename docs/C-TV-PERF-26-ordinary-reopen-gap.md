# C-TV-PERF-26 — 正式电视起播：最长读间隙的重开与调用栈

## Recovery anchor

- 目标：承接 [C25](C-TV-PERF-25-ordinary-loader-gap.md)，在同一正式播放路径确认最长 `read→read` 是否跨 `RESULT_SEEK`／close/re-open；有限栈样本用于归属 CPU。不改播放器。
- dev4 `013168e8b41c42ae5b3c7f5238dd17ebd6db8104`，守卫 `C-TV-PERF-26-ordinary-reopen-gap`。仅临时工厂、两 probe、selector、C22 设备夹具和本文；最终只提交本文，保护两处 C16 原有脏文件。仓外 `F:/temp/webhtv-tvperf/ordinary-reopen-gap-tv32/probe-sources` 保存源 SHA 和原字节。
- 2026-11-30 18:23 CST，预计 18:42–18:54；准备/构建 9–14、设备 6–11、复核 4–6。仅 5556 ARMv7 隔离双包，保留原 APK、主偏好，不导入备份。
- 已接续成功的 ARMv7 单夹具构建（1m24s），不重编。验签、包归属、固定片源与报表入口均通过，离线协议接受 5 条并拒收 5 类异常；五处临时 app 路径按 SHA 恢复或删除，app 无 Git 差异。
- 五个独立 PID 的所有有效样本均是 `RESULT_SEEK`、2 次 open / 1 次 close，且最长 read 间隙内分别包含本轮的 open/close；五次全部抓到 `OkHttpDataSource.skipFully`，读前又有 Okio `skipAll/discard`。Lead 实测确认原始固定 fixture 对所有 GET 一律返回完整 200，且没有 range route。API 正式源码表明 HTTP 200 遇 `position != 0` 会本地 `skipFully` 到目标 offset；因此本地“最长 loader gap”受测试 fixture 不支持 Range 的方式严重影响，不能直接当成正常 Range 支持站源的瓶颈证据。
- 五轮原始数据、事件顺序、归属和真实视频/音频门槛均有效；原 APK与主偏好未变，app 源还原且隔离槽清空。
- 唯一下一动作：在**同一隔离构建、同一媒体、同一测试流程**用受控 Range 对照验证这项夹具偏差：旧返回完整 200 与正确 206 分别记录请求 Range/实际响应、字节数和 A/V；依据同条件成对结果决定后续是否保留 loader 性能结论，不重测或拼接历史数据。

## 设计与限度

- 本地当前 Media3 固定源码（2026-11-30，A）`Extractor.java:41,48,54` 与 `ProgressiveMediaPeriod.java:1344–1365`：`CONTINUE=0, SEEK=1`，`SEEK` 可退出内循环后关闭并重开；原转发 `DataSource.open/close` 现在临时记真正调用的起止，不猜 HTTP 首读包含 open。
- 严格匹配同一个已选合成 URI、实际 loader 线程、最长间隙的 wall 边界、前次 `read` 返回码与在窗内重叠的 HTTP open/close。每轮至多 24 条生命周期事件，超限不悄悄忽略。每轮至多 4 个长间隙 (≥18 ms) 的 RUNNABLE 栈，只输出仍归属最长间隙的采样，最多八帧 Java 类名/方法名，不收集 URL、数据和配置。采样本身会扰动，不能将观测状态视为 OS 调度或完整 profile。
- 保留 C23–25 的固定本地 AVC+PCM、正式遥控选集、首字节到真实音视频、继续播放和五个独立 PID；缺参数跳过。没有样本的阶段只报告缺失，不以网络或排队假定填补。选择透明 probe，不重编依赖或更改真实路径、线程优先级、参数或接口；没有适用上游移植、PR 或论文。
- 编完按散列还原 app 后才测量。原 APK、主偏好和两槽清理须通过，Lead 重新核对原始行和 app 状态；不是生产优化、实机或跨轮 A/B。

## 5556 实测与 fixture 偏差（2026-11-30）

ARMv7 隔离包已成功构建及签名核验：5 个独立 PID，instrumentation 5/5，真实所选媒体出帧、音频推进并继续播放。五轮都报告 extractor `RESULT_SEEK`；最长 gap 的 HTTP 事件里五轮都观测到 1 次由隔离 DataSource 包装的 open 与 close，整个播放会话为 2 次 open / 1 次 close。最长 read→read 的 gap wall 中位 123.5 ms，线程 CPU 86.0 ms；HTTP 后续 read 计时没有覆盖同量级。

**关键边界：当前固定 HTTP server 未实现 Range。** `TvOrdinaryPlaybackFirstFrameDeviceTest.java` 对全部请求都用无条件 `200` 和整份固定 body。5 份窄窗堆栈的重复线索命中 `OkHttpDataSource.skipFully` 以及 Okio `skipAll/discard`。pinned Media3 本地 `OkHttpDataSource.java:323–340,464–...` 明确写出：当请求 position 非零却收到 `200` 而非 `206`，会在 loader 线程本地读/丢弃到所需位置。先前原始阶段记录确认 5/5 对 `Result.SEEK` 和实际 open/close。由此可解释为何测量出现较高 CPU gap 的可信测试夹具根因线索；但这**不是**真实站点一定耗时相同的证据。此次隔离程序可能执行 Range，fixture 却忽略，故先前从该夹具外推的正式流媒体 loader 瓶颈判断**不具代表性**，在 Range 对照之前不作产品根因归属。

| 五轮中位指标 | 值 |
| --- | ---: |
| 最长 loader gap wall | 123.5 ms |
| 同一 gap loader thread CPU | 86.0 ms |
| 重叠 Range 忽略导致的 HTTP/DataSource 生命周期 wall | 121.7 ms |
| 生命周期占最长 gap | 98.5% |
| gap 内 RUNNABLE／非屏障 WAITING 样本 | 45／8（全五轮） |
| gap 内捕获 `ConditionVariable.block` | 0 |

这里的状态轮询非 OS trace；RUNNABLE 样本不能证明无等待，8 个 WAITING/栈与真实 await 函数也不能据此认定正常媒体工作会普遍迟滞。Range 导致的重复流读取也不在 extractor `read` wrapper 中，故仅靠正常调用间隙/少量 Java 栈容易把同步 discard 误判为“应用 renderer 或选轨很慢”。这次重要结论是先修复负向 control 的 HTTP 语义，再重测，而不是先改生产代码。

清理与 scope：Lead 复查 5 个 PID 和范围摘要。原 APK SHA、主偏好不变；两个隔离包已清空；临时探针源码已 SHA 复原，仅留本文，之前两个 C16 文档未动。task guard 完成后本记录和路径可由标签 `recovery/C-TV-PERF-26-ordinary-reopen-gap/` 定位；不推送。
