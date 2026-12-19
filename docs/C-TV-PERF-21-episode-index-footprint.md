# C-TV-PERF-21 — 长剧集索引的阈值与分配成本

## Recovery anchor

- 目标：没有低配真机连接时，先在 emulator-5556 的电视 ARMv7 隔离包测 80 / 127 / 128 / 320 拆分项，验证 128 边界及相对 Java 分配成本。不改 C20 阈值或正式行为，不算新的真机/UI 验收。
- dev4 基线 `4d65bb0d0d7b2af2140c1f100a34242e94999bde`；守卫 `C-TV-PERF-21-episode-index-footprint`。仅临时 `Flag.java`、`EpisodeIndexFootprintProbe`、`TvEpisodeIndexFootprintDeviceTest` 与本文；最终只留本文。保护原 C16 文档和总索引。仓外 `F:/temp/webhtv-tvperf/episode-index-footprint-tv32/probe-sources` 存按散列复原的字节与收据。
- 2026-11-30 16:49 CST；预计 17:07–17:18：准备/构建 8–13、设备 6–10、复核 4–6 分钟。不改原 APK/主偏好，不导入备份。
- 隔离单夹具构建通过（1m27s），签名、包归属及 ABI 已核对，48 条离线协议检查、4 类拒收。三个临时路径按散列原样恢复或删除，app 无差异。
- 48 个有效批次、288 次解析通过独立核对；128 条未见稳定 CPU 收益，额外分配约 12 KiB/次；320 条成对中位 CPU 省 4.9 ms，额外分配约 29.3 KiB/次。两臂原 APK、主偏好与空槽保护通过，保留 C20 的 128 门槛不变。
- 唯一下一动作：有低配真机时才对照常见目录的实际聚焦与内存/GC，核实边界取舍；没有该证据不动阈值，不把模拟器解析结果当作现场性能报告。

## 设计与限度

- [C20](C-TV-PERF-20-episode-index.md) 的真实双线路 320 集对照达保留门槛；`Flag.setEpisodes` 以拆分项数（非去重后的条数）达到 128 才建局部 `HashSet`；`Episode.equals/hashCode` 均为标题及地址。此次直接驱动真实解析方法，临时在同线程切换原扫描和当前实现，短输入两臂路径相同；不含站源、焦点/音视频或 Activity 启动。
- [Android Debug.getRuntimeStat](https://developer.android.com/reference/android/os/Debug#getRuntimeStat(java.lang.String))（2026-11-30 官方 API B）：`art.gc.bytes-allocated`、`art.gc.gc-count` 是进程级累计计数；用相邻事件差额观察分配流量与 GC，不是 PSS/RSS、保留内存、堆峰值，也不排除测试和背景分配。`threadCpuTimeNanos` 为执行解析的测试线程 CPU，另录 elapsed realtime。不会强制 GC、降低阈值或修改运行策略。
- 每个尺寸 3 个确切重复，共保留 N−3；每轮核对长度、第一/第二标题及末项地址。每臂 4 次热身；6 个配对按奇偶调换前后；每批 6 次新建 Flag，共 48 个原始批次，无异常补样。统计各臂及逐对中位，短路径同逻辑可估量重跑噪声；没有绝对毫秒或内存保证，物理设备未接入。
- 只以临时隔离 APK 比较原扫描/已合入索引；不改变生产性能/格式/接口、依赖、上游工作或播放质量。C19/C20 设备验签/UID/散列先例继续使用；缺测试参数默认跳过。编译结束逐字节恢复 app 代码；最后 Lead 复算原始批次、核对原 APK/主偏好散列与空的两个包槽。

## ARMv7 模拟器验收（2026-11-30）

单夹具 `TvEpisodeIndexFootprintDeviceTest.java` 隔离构建 1m27s，通过 APK 归属、签名、ABI 等核对（不是全量 AndroidTest）。1/1 instrumentation，48 批次共 288 次正式测量解析；不包括热身。无显式 opt-in 时 `-4`、无采样。离线门禁 48 条有效、4 类拒收。原记录 `F:/temp/webhtv-tvperf/episode-index-footprint-tv32/{build-tv32.log,verified-apks.json,instrumentation.log,default-optout.log,sampling-audit.jsonl,probe-sources/receipt.json}`。

以下都是每次 `Flag.setEpisodes` 解析的归一化差额（6 次/批）。CPU、wall 为原扫描减去现实现（正表示省时）；分配为现实现减去扫描（正表示增量）。

| 拆分项 | 成对中位 CPU 省时 (ms) | 成对中位 wall 省时 (ms) | 成对新增 ART 分配 (KiB/次) | CPU 较早对数 | 批次 GC（扫描／现实现） |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 80 | 1.39 | 3.52 | −1.33 | 5/6 | 3／4 |
| 127 | −0.53 | −0.43 | −1.33 | 2/6 | 5／5 |
| 128 | 0.08 | −0.29 | 12.00 | 3/6 | 5／6 |
| 320 | 4.93 | 5.89 | 29.33 | 4/6 | 12／13 |

80 和 127 都还走相同扫描，应将这些差作为运行波动而非索引效果。128 已进入索引路径，本轮未见稳定时间收益，但分配更多；320 的线程 CPU 有更多节省，同时产生更多临时分配。它是同进程反复解析 Flag的局部证据，并不抵消 C20 固定双线路真实焦点结果，也不可与 C20 的整体 A/B 毫秒直接对比。少量 GC 计数差不能归因于索引，ART 字节的增加也不等于驻留内存、堆峰值或泄漏。没有低配真机，不能把 128 判为最优或决定下调／上调，本轮不改。

独立复算原始 48 行、确切交错顺序、计数合法及原应用读回；脚本核对前后原 APK 与主偏好 SHA 一致、两个隔离包移除，app 源按散列复原。只提交本文、保留两份已存在的 C16 脏文件，不改设置、不导入备份、不推送。恢复标签 `recovery/C-TV-PERF-21-episode-index-footprint/`。
