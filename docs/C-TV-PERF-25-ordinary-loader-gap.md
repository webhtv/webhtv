# C-TV-PERF-25 — 正式电视起播：HTTP 读取与提取调用间隙

## Recovery anchor

- 目标：承接 [C24](C-TV-PERF-24-ordinary-prepare.md) 的约 199.5 ms 未覆盖时间，在同一正式播放路径分辨实际 HTTP read、提取器间隙与 loader CPU/状态。本轮仅测量，不调播放器。
- dev4 基线 `15a93c5342f1664f48c20fc7c1f7d00a20372b71`，守卫 `C-TV-PERF-25-ordinary-loader-gap`；仅临时 app 工厂、两 probe、selector 和 C22 夹具，最终只提交本文，保护两处 C16 文件。仓外 `F:/temp/webhtv-tvperf/ordinary-loader-gap-tv32/probe-sources` 存还原字节和 SHA。
- 2026-11-30 18:02 CST，预计 18:27–18:39；探针/构建 12–17、设备 7–12、复核 5–7 分钟。仅 5556 的已验签 ARMv7 隔离双包，原 APK、主偏好及两个槽按散列保护。
- ARMv7 单夹具构建通过（1m03s），验签、归属、ABI、固定片源与三个报表入口通过；五处临时 app 文件逐字节恢复或删除。离线协议接受 5 条有效、拒收 4 类异常。
- 五个独立 PID 的同线程首字节、提取间隙、后续 HTTP read 和真实 A/V 证据均通过。提取调用间隙中位 wall/CPU 138.2/103.7 ms；五轮最大间隙均在 read→read，已记录 HTTP read wall 中位 11.9 ms，全部在提取调用内。
- 唯一下一动作：优先核对最长 read→read 间隙是否跨 `RESULT_SEEK` 和 DataSource close/re-open，必要时只在此窗取少量 RUNNABLE 栈来归属 CPU；没有依据先调缓冲、解码或线程优先级。

## 证据、方法与门槛

- Pinned Media3 本地源码 `ProgressiveMediaPeriod.java:1311,1328,1341–1355`（2026-11-30，A）：loader 外层包含 open、init、seek、loadCondition.block、读取和 continueLoading 的 handler；`BundledExtractorsAdapter.java:72–113,150` 是相关 `sniff/init/read` 委托。实际 `DefaultMediaSourceFactory.java:927` 没有可以直接替换 `ProgressiveMediaExtractor.Factory` 的入口，不重写 factory 或重编 Media3。
- 同一 URI 的 C24 first positive byte 与 loader 线程身份必须一致；仅暂时给应用已使用的 HTTP DataSource.Factory 加透明转发，测该线程对 HTTP `read` 的 wall/CPU，并标记是否在已包装的 extractor 调用内。官方本地 `DataSource.java` 的 open/close、getUri、headers、listener、read 均原样转发。实际提取调用按 sniff/init/seek/read 记录间隙 wall/CPU、最大间隙和两端；各阶段可能重叠，不能叠加。
- 独立 daemon 约 12 ms 间隔在同一 loader 的调用间隙采状态、至多 64 个，最多 4 个等待态栈查看 `ConditionVariable.block`；采样不在应用主线程。Java RUNNABLE 不证明在 CPU 上运行，样本不是 OS 调度/内核 I/O trace，读 wall 也包含调用期间的等待。未测量的现象不硬归因。
- 保持 C23/C24 正式 `VideoActivity`、Exo、固定双线路本地 AVC+PCM、实际同 URI A/V 输出和继续播放；五轮各独立新 PID，默认缺参数跳过。匹配同 run/PID 三份报表、时间顺序/CPU 计数有效、最大间隙原始左右标记；无补采或拼装不同场景。
- 只允许本地模拟器诊断，不改变缓冲、网络申请、Media3 二进制/依赖、解码、播放优先级和功能。没有适用的上游移植、外部 PR 或论文。用已验签隔离产物、复核源已按 SHA 恢复，原 APK 和主偏好前后一致、两槽清空。

## 5556 的正式路径测量（2026-11-30）

ARMv7 单夹具构建 1m03s（非全量 AndroidTest），APK、签名、测试归属和固定片源通过。五个隔离应用 PID 各 1/1 instrumentation，三份报表逐轮同 run、同 PID；首读线程与被观测 loader 一致。五轮实际所选集视频出帧、音频播放位置推进且继续播放。缺 opt-in `-4`、无样本；离线协议 5 条完整和 4 类拒收。证据 `F:/temp/webhtv-tvperf/ordinary-loader-gap-tv32/{run-1.log ... run-5.log,verified-apks.json,sampling-audit.jsonl,default-optout.log,build-tv32.log,probe-sources/receipt.json}`。

| 阶段 | 五轮中位 (ms) |
| --- | ---: |
| 首次正数读取 → 提取器发齐信息 | 169.9 |
| 被测提取器调用累计 wall | 28.0 |
| 提取器调用之间累计 wall／loader 线程 CPU | **138.2／103.7** |
| 最长单段调用间隙 wall／loader 线程 CPU | 138.1／103.6 |
| 同线程后续 HTTP read 累计 wall／CPU | 11.9／10.5 |

五轮最长间隙均为 `read→read`，原始 wall 为 166.1 / 94.0 / 221.4 / 138.1 / 107.1 ms。加载线程观测到的后续 HTTP read 次数中位 311，每轮记录的读取全部位于已包装的提取器调用内部，不能再与提取器 wall 相加。五轮在调用间隙内合计 45 个 RUNNABLE、2 个 WAITING 状态样本；两个等待采样的栈都不是 `ConditionVariable.block`，不排除未被采到的阻塞，RUNNABLE 也不表示持续执行。

**裁定：**大间隙有显著的实际线程 CPU，不宜归为纯后续 read、纯阻塞或纯调度。转发仅计 `read`，没有计 `open/close`。本地实际 `ProgressiveMediaPeriod.java:1344–1365` 存在继续加载检查、条件门和 `RESULT_SEEK` 后的 close/re-open 路径；两次读之间不必是同一个输入打开周期，尚未证明此次走了哪条。下一次先对齐返回码、打开/关闭，再做窄窗栈归属；不是 C24 前后对照或实机提速依据。

Lead 复算五个不同 PID 的原始三份报表，独立读回原 APK、确认隔离槽为空、app 按 SHA 复原；脚本核对主偏好前后散列相同。仅提交本文，C16 的两份原有文件保持不变，不导入备份、不推送。本地恢复标签 `recovery/C-TV-PERF-25-ordinary-loader-gap/`。
