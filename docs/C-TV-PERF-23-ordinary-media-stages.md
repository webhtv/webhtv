# C-TV-PERF-23 — 正式电视媒体请求到实际输出的阶段

## Recovery anchor

- 目标：承接 [C22](C-TV-PERF-22-ordinary-first-frame.md) 用正式 `VideoActivity` 的同一个本地 T4 合成片源，区分 HTTP 首读、输入格式回调、解码器报告和真实视频/音频输出。仅 5556 模拟器，不改播放器或参数。
- dev4 基线 `43629b779b21acf8be442ee030684f8711a323d8`；守卫 `C-TV-PERF-23-ordinary-media-stages`。临时 `MediaSourceFactory`、`OrdinaryMediaInputProbe`、C22 设备夹具，仅提交本文；C16 两份已有未提交资料由守卫保护。挪走探针源码前后记录 SHA，仓外 `F:/temp/webhtv-tvperf/ordinary-media-stages-tv32/probe-sources`。
- 2026-11-30 17:24 CST 开始；预计 17:44–17:56：准备/构建 9–14、设备 6–11、复核 4–7 分钟。隔离双包、原 APK 与主偏好前后比对，不导入备份。
- ARMv7 单夹具 APK 构建通过（1m23s），验签、媒体、ABI、入口与归属已核验；三处临时 app 路径按 SHA 恢复或删除，app 无 Git 差异。离线门禁接受 5 条有效、拒绝 4 类异常。
- 首轮同进程 3 条有效，第 4 轮首帧有但音频位置推进通知未匹配，整轮拒收；同隔离 PID 有 AudioTrack underrun/restart 记录，不能证明产品静音或确定根因。日志和已验包放 `attempt-1`；原 APK/主偏好与两个槽均通过清理。
- 复验 APK 构建通过（2m18s），已验签；探针原样恢复，离线门禁验 5 样本与 5 类错误（包含 PID 重复）。
- 第二轮五个不同应用 PID 各 1/1，通过首字节、输入格式、实际 A/V 回调及继续播放；独立复算、原 APK 和主偏好保护均通过。首字节到输入格式回调是两轨最大的观察区间，不是已定位的单个函数。
- 唯一下一动作：在同一正式路径内用固定本地片源验证 extractor 发出格式及选轨前后的界线，把解析实际执行与线程交付拆开；不依据本轮回调间隔改缓冲、解码策略或线程优先级。

## 设计与证据限度

- 保留 C22 同一个明确的 Media3 `EventTime.timeline/windowIndex` URI 归属及真实 OK→出帧、音频推进和继续播放。记录相同 URI 的 OkHttp `TransferListener` 首次正数网络进度；`MediaSourceFactory.java:440–456` 没有原有 listener 被替换，在两处临时工厂挂同一被动探针。仅 isolated fixture arm 后匹配选中剧集，不收集 URL 或数据本身。
- 局部 `third_party/maven/.../1.11.0-alpha01-fongmi/*-sources.jar`（2026-11-30，当前实际源码 A）`OkHttpDataSource.java:165,529` 确认监听器与 read 后事件；`AnalyticsListener.java:1007,1031,1210,1234` 和本地 `ExoDiagnosticCollector.java:189–204,233–241` 确认 renderer 输入格式、解码器 create/configure/start 时长及 A/V 输出回调。不会把读取完成等同首字节、把 READY 当已播放或把声明格式当物理输出。
- 必须有五个独立合成条目，双线路，实际播放进度继续；严格关联第一正数 HTTP 读、音视频输入格式、视频首帧、音频位置推进的时间顺序，每轨分别验证，轨道选中通知及新解码器初始化/复用报告可缺（不猜复用、零耗时或丢包）。格式到输出包含异步等待和 Media3 回调交付，解码器上报时长与阶段间隔不相加；不做纯 demux/硬件渲染时间承诺。
- 对比单看 C22 整段、只看 Media3 `onLoadCompleted`（数据可能在输出后才读完）、和在本地受控采样加准确 first-byte 监听；选择后者，不改请求、缓存、解码选择及顺序。无上游移植、ABI、依赖或外部协议变化，暂无适用第三方 PR 或论文。设备必须确认实际 ARMv7/单测试签名、缺 opt-in 跳过、原 APK/主偏好前后一致、确认两个隔离包均移除。

## 5556 五个新进程的正式路径结果（2026-11-30）

ARMv7 单夹具复验包构建 2m18s，APK、签名、片源和 ABI 核实；不是全量 AndroidTest。选定 `tvOrdinaryFirstFrame=true`、`tvOrdinaryStageRun=1..5`，逐轮只停止已核身的隔离目标并确认旧 PID 退出。5/5 各 1/1 instrumentation，五个不同应用 PID；无参数 `-4`、零样本。不是整机重启/冷缓存。第一轮的 3 个有效条目与第 4 个音频超时一并归档，未混入。

| 区间 | 复验五轮中位 (ms) |
| --- | ---: |
| 首次媒体请求抵达本地端点 → 客户端首次正数网络读取 | 7.7 |
| 首次正数读取 → 轨道选中通知 | 360.1 |
| 首次正数读取 → 视频输入格式回调 | **432.0** |
| 首次正数读取 → 音频输入格式回调 | **483.8** |
| 视频输入格式回调 → 所选集首帧回调 | 126.5 |
| 音频输入格式回调 → 所选集音频位置推进 | 269.5 |
| 从 OK 到所选集首帧回调／音频推进回调 | 874.6／1137.7 |

五轮视频初始化时长报告为 86/41/55/66/42 ms，中位 55 ms，是 Media3 的 create/configure/start 聚合，不额外加到上表。未观察到新的音频解码器初始化或复用报告，不判为复用、零成本或失败。选中两轨、至少 3 帧且继续播放，位置中位 1207 ms。各列中位不相加。

**裁定：**第一正数读取到输入格式回调在两轨均值得优先检查；这一段还含随后读取、提取/轨道准备、播放器和应用线程队列等，不是纯解析 CPU、纯网络或纯硬件解码。首读快不能推断网络已全部读完。与同进程的 C22 或首轮不做直接 A/B，不是真机的上屏/可听起声结论。

Lead 复算 `F:/temp/webhtv-tvperf/ordinary-media-stages-tv32/{run-1.log ... run-5.log,sampling-audit.jsonl,default-optout.log,verified-apks.json,probe-sources/receipt2.json}`，核对原 APK、两个隔离槽为空；驱动核对主偏好前后散列不变。临时测试探针、工厂和 C22 夹具均按字节还原。仅提交本页，两个 C16 保护路径不动，不导入备份、不推送；恢复标签 `recovery/C-TV-PERF-23-ordinary-media-stages/`。
