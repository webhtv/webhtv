# C-TV-PERF-18 — 普通电视详情响应至页面观察者分段

## Recovery anchor

- 目标：在不改请求、解析、缓存或交付策略的前提下，测清 C17 最大的响应→观察者间隔，区分 HTTP 接收、清洗/反序列化、剧集准备、内存缓存及线程交付。
- `dev4` 基线 `e527506bdbdbc7735eafe1f778e4abd9dbf84c34`，守卫 `C-TV-PERF-18-detail-delivery`。仅临时 `SiteApi`、`SiteViewModel`、`VideoActivity`、`DetailPipelineProbe`、`TvDetailReadinessDeviceTest`；最终只留本文，保护上一轮未提交的两个文档（不改索引）。仓外 `F:/temp/webhtv-tvperf/detail-delivery-tv32/probe-sources` 保留字节和恢复清单。
- 2026-11-30 15:52 CST，目标 16:11–16:21（探针/构建 9–14 分钟、设备 5–8、复核 4–6）。仅 5556 上签名和归属明确的隔离双包，不动原用户设置。
- ARMv7 单夹具构建通过（3m35s），签名、片源、归属、离线时间线门禁已核对；五个临时 app 路径已按散列恢复或删除，app 无 Git 差异。
- 五轮真实遥控选择、正确取流和媒体访问通过，12 个时标、默认跳过、原 APK/主偏好和隔离槽均已独立复核。剧集数据展开及来源处理在 5/5 轮是响应→观察者间隔的最大阶段（中位 100.1 ms）。
- 唯一下一动作：在相同两线夹具分别量 `Vod.setFlags()` 与 `Source.parse()`；先验证明确命名的剧集能否安全跳过不用的默认标题格式化（`Flag.java:101–108`），保留未命名集的标题、locale 和去重，实际更早可聚焦才保留优化。

## 证据和门槛

- [C17](C-TV-PERF-17-detail-bind-phases.md) 在相同普通双线路 T4 流程内看到开始回包→观察者中位 107.4 ms，五次最大；不能先断定排队。实际源 `SiteApi.java:45–51,179–190,214–230` 划分到响应头、正文、凭据清洗、类型解析、剧集数据准备、缓存。`VodDetailCache.java:34–44` 确认是进程内 Map，不是磁盘。`SiteViewModel.java:321–346` 与 `VideoActivity.java:3057` 是 worker 完成后经 LiveData 的观察者链。关联严格要求同 `key/id` 及同 `Result` 实例；不记录正文、地址、配置或凭据。
- [LiveData `postValue`](https://developer.android.com/reference/androidx/lifecycle/LiveData)（C16 已核对，官方 B）是异步主线程交付，不保证立刻 dispatch。转发原 API，不改路径；只用可移除的 12 个同一单调时钟记号，编译后在设备运行前逐字节回滚。无上游移植、依赖、协议或 UI 设计变化，也不改安全清洗。
- 五个独立合成条目，同一个 32 位测试进程、双线路各 80 集、固定 240 ms 服务端延迟、每次无现成详情缓存。实际第二集聚焦/遥控 OK、所选线路和媒体请求照常验证；必须捕捉完整 12 个有序点并确认 cache insert 路径运行。区间按 wall 计，HTTP 分段并不是网络独占，`postValue` 到观察者也不能直接认定纯主线程阻塞。
- 先验签、资源和 ABI/包归属比对，再逐包核对散列与不同 UID；原包和主偏好前后散列一致、两临时槽为空，Lead 重读原始记录并独立算数；默认未启用应跳过。任何数据只限固定合成源和 5556 模拟器，不作正式页面已提速声明。

## 隔离 ARMv7 验收与结论（2026-11-30）

单设备测试输入 `TvDetailReadinessDeviceTest.java` 构建通过（3m35s），并非全量 AndroidTest。5/5 真实聚焦后经 OK 发起对应媒体请求，instrumentation 1/1；缺显式 opt-in 参数时 `-4` 且无采样。输出与哈希见 `F:/temp/webhtv-tvperf/detail-delivery-tv32/{build-tv32.log,verified-apks.json,instrumentation.log,default-optout.log,sampling-audit.jsonl,probe-sources/receipt.json}`。离线协议自检接受 5 样本、拒绝 4 类异常。

| 阶段 | 五轮中位 (ms) |
| --- | ---: |
| 服务端开始回包 → 观察者 | **126.3** |
| 开始回包 → HTTP 响应头就绪 | 6.4 |
| 读正文并解码为字符串 | 1.3 |
| JSON 凭据清洗 | 0.4 |
| JSON 反序列化 | 0.3 |
| 剧集数据展开及来源处理（`setFlags` + `Source.parse`） | **100.1** |
| 序列化供缓存 | 11.3 |
| 内存缓存写入 | 0.1 |
| 提交 LiveData 投递 → 观察者 | 10.5 |
| 观察者 → 实际聚焦第二集（整段未再细分） | 202.1 |

五轮剧集准备分别为 224.0 / 131.1 / 76.5 / 76.0 / 100.1 ms，五次均为「开始回包→观察者」中耗时最长的独立阶段；首轮偏长保留。各项中位数不相加；与 C17 不是前后 A/B。100.1 ms 覆盖 `Vod.setFlags()` 的线路/剧集展开和 `Source.parse()` 的进一步处理，并非纯 JSON、纯 CPU 或线程池耗时。绝不据此删除必要的来源处理、凭据清洗或缓存。`Flag.java:101–108` 每项无条件格式化备用标题是下一次可以检验的具体候选，现无该块占时证明。

脚本确认原 APK、主偏好散列前后相同；Lead 复算五轮原始时标并独立读回原包和空隔离双槽、确认 app 无 Git 差异。未覆盖原 APK、未导入备份或改设置，未推送。仅此测量文档提交；两处 C16 保护文档不变。本地恢复标签 `recovery/C-TV-PERF-18-detail-delivery/`。
