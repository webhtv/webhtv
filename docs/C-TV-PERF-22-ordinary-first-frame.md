# C-TV-PERF-22 — 普通电视详情页 OK 到实际画面与音频

## Recovery anchor

- 目标：暂未接入低配真机，不重测 128 边界；用 5556、正式 `VideoActivity` 与隔离 T4 固定源，建立选中第二集后 OK→实际视频输出和音频播放位置开始推进的基线。不改播放器，也不把访问地址当出帧。
- dev4 `a99392a534278234be9bb1f806141a744a954a28`，守卫 `C-TV-PERF-22-ordinary-first-frame`。只新增 `TvOrdinaryPlaybackFirstFrameDeviceTest.java` 与本文，保护 C16 的两处未提交文档；不改索引。仓外 `F:/temp/webhtv-tvperf/ordinary-first-frame-tv32` 存日志与验签。
- 2026-11-30 17:07 CST；预计 17:27–17:38：夹具/构建 10–15 分钟、测量 6–10、核对收尾 4–6。只操作 5556 已验签隔离双包，保留原用户设置。
- 已取得 ARMv7 单夹具 APK（2m32s），本地确认验签、测试入口、归属、媒体固定散列，生产源码无差异；离线解析接受五样本、拒绝四类异常。
- 5556 的正式活动五次实际 OK 均触发所选集的首帧和音频推进，且同一 URI 继续播放；独立复算 OK→首帧中位 763.9 ms、OK→音频推进中位 933.7 ms。原 APK 与主偏好不变、隔离槽均空、生产源码未修改。
- 唯一下一动作：若继续查正式起播，先把媒体首次请求→视频/音频输出拆分为读入、媒体解析/准备、解码和渲染等实际阶段，优先使用同一正式路径现有诊断，不调播放器参数。

## 门槛与计时定义

- [C15](C-TV-PERF-15-detail-ready.md) 的固定正常 T4 双线路 fixture 从可聚焦到 OK 触发正确取流和媒体读取。该基线没有实际 A/V 输出证据；此前 [C10](C-TV-PERF-10-cold-first-frame.md) 分段用 Exo debug host，此处承接正式活动路径。复用临时私有的本地站配置（先校验 `tv32lab` 包与 32 位）、修正双线路分隔，保持每线 80 集、服务端约 240 ms 和固定 AVC+PCM。
- 采用 `PlayerManager.java:536–537` 实际后端，在正确第二集拿到焦点时挂 Media3 `AnalyticsListener`；`ExoDiagnosticCollector.java:227,233–241` 同样区分输出回调与真实物理屏幕/可听音频。回调按 `EventTime.timeline/windowIndex` 匹配同一个隔离媒体 URI；记录 `elapsedRealtimeNanos` 的收到回调时刻，不作为光学显示或可听声延时。没有主线程周期轮询；两个信号后单次在 900 ms 后核对同一媒体、AVC 960×540、选中音频/视频、播放中、至少 3 帧与位置 ≥450 ms。
- 路径比较：只有 HTTP 请求不足以证明输出，新的 debug host 不能代表整个路径；只在设备测试监听正式 Exo、不加产品埋点、不根据 `READY` 单独算启动成功。本阶段不涉及上游版本、ABI 改动、外部协议或生产行为；设计依据是本地当前 Media3 回调用法。
- 五样本用不同合成剧集、同一测试进程、不同 Activity。验证真实按键、正确线路/剧集、对应媒体事件及继续播放；可能有默认首集预取，不称作冷进程或换集 A/B。默认 opt-out 跳过。原 APK 与主偏好散列同一、两个隔离槽为空，Lead 独立复算原始记录。没有真实网络、真实电视或提速结论。

## 5556 ARMv7 验收（2026-11-30）

单夹具 `TvOrdinaryPlaybackFirstFrameDeviceTest.java` 构建（2m32s），固定 AVC+PCM 与签名/归属核对，不是全量 AndroidTest。`-e tvOrdinaryFirstFrame true` 的一项 instrumentation 有 5/5 有效样本；缺参数得到 `-4`、零采样。离线解析门禁通过（5 条有效、拒四类）。原始记录 `F:/temp/webhtv-tvperf/ordinary-first-frame-tv32/{build-tv32.log,verified-apks.json,instrumentation.log,default-optout.log,sampling-audit.jsonl}`。

| 从哪里到哪里 | 五轮中位 (ms) |
| --- | ---: |
| 遥控 OK → 正确剧集取流请求到达站源 | 92.6 |
| 站源收到取流请求 → 选中媒体第一次被请求 | 263.9 |
| 首次媒体请求 → 该媒体首帧回调 | 430.2 |
| 首次媒体请求 → 该媒体音频播放位置推进回调 | 545.8 |
| 遥控 OK → 该媒体首帧回调 | **763.9** |
| 遥控 OK → 该媒体音频播放位置推进回调 | **933.7** |

五轮 OK→首帧为 758.3 / 843.4 / 763.9 / 599.8 / 1047.1 ms，音频为 933.7 / 959.6 / 821.7 / 798.9 / 1113.2 ms。两回调都绑定所选第二集 URI，而不是默认首集；其后单次读取仍是本集播放、双轨选中、解码帧至少 3 个，播放位置中位 1113 ms。各项中位不能相加，媒体读取到回调也并非纯网络或纯解码。设置使用隔离 Exo 策略；实际 `PlayerManager` 后端验为 `ExoPlayer`。Media3 回调不能证明物理屏幕呈现或声学可听；既不是冷/热 A/B，也不是低配真机、MPV 或网络源结果。

Lead 从原始五行独立复算并核对默认跳过、原 APK 及空隔离槽；脚本比较本轮前后主偏好散列不变。仅新增 opt-in 设备测试与本文，原正式代码、设备原应用、两份 C16 资料保持原状，不导入备份、不推送。本地恢复标签 `recovery/C-TV-PERF-22-ordinary-first-frame/`。
