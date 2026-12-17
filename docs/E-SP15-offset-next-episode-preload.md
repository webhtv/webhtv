# E-SP15：下一集片头偏移预载、始终预载模式、JAR/外部回环代理支持与吞吐信任修复

- 日期：2026-12-16（Asia/Shanghai +08:00）
- 任务 ID：`E-SP15-offset-next-episode-preload`
- 基线提交：`f075e5eace`（分支 `Silent1566`）
- 证据来源：用户实机调试日志 `webhtv-debug-log-20261216-203730-1.txt` 与本仓源码/锁定 Media3 1.11.0 源码

## 1. 现象与实测根因

在开启「下一集预载」并设置片头（~91.6s）/片尾（~145s）的 4K60 HEVC 剧集（`FishMuou` JAR 爬虫 + `EXTERNAL_LOOPBACK_PROXY` 本地回环代理）切换中，切集仍需 10–17 秒缓冲：

1. **P0 — `NETWORK_CALLBACK` 抖动触发 `pathTrust` 误降级（`BLOCKED -> LIMITED`）**：
   - `PlaybackSystemConditionMonitor.onCapabilitiesChanged` 在 Wi-Fi 信号波动时每 ~3s 触发 `NETWORK_CALLBACK`；
   - `ExoThroughputCoordinator.onSystemConditionUpdate` 调用 `ExoThroughputEstimator.reset()`，后者将 `pathTrust` 硬编码为 `LIMITED` 同时保留极低首包 `effective=274472 bps`；
   - 导致 `ExoPlaybackThresholdPolicy` 误判 `throughput-deficit` 将起播阈值锁死至 `8000ms`，且 `AutoPreloadPolicy` 在前台已有 58.6s 缓冲时仍持续拒绝下一集预载。
2. **P1 — 片头/片尾跳过禁用了原生队列媒体预载且未按片头偏移预缓冲**：
   - `VideoActivity` 在 `opening > 0 || ending > 0` 时令 `queueAllowed = false`、`mVodEpisodeQueue.offer(..., null)`，切集只能冷启动（先 `stop/clear` 再从 `opening` 重新解析容器与缓冲）；
   - `NextEpisodePreload.tail` 仍以 `duration` 而非 `duration - ending` 判定尾段已缓冲完成；
   - `NextEpisodePolicy` 默认硬等实播满 15s + `AutoPreloadPolicy` 10s `front-buffer-low` 冷却，快进至片尾附近或中途手动切集时无法提前预载。
3. **P2 — JAR 爬虫（`csp_*`）与外部本地回环代理未接入预载链路**：
   - `NextEpisodePreload` 仅覆盖 `python` 与 `type == 4`，`csp_*` JAR 爬虫落入 `directPlayerContentForPreload` 直接返回空结果，1 秒内耗尽预算（`resolve_budget_exhausted`），切集时需同步等待 7–12s `spider.playerContent()`。

## 2. 方案三路对比（Material Design Gate）

| 维度 | 方案 A：不改动 | 方案 B：照搬 ClippingMediaSource + 无保护无条件预载 | 方案 C（选定）：WebHTV 适配方案（P0 + Media3 `PreloadMediaSource` 偏移预载 + 双挡位 + JAR/回环熔断） |
| --- | --- | --- | --- |
| 假性 `throughput-deficit` | 持续触发 8s 锁死与预载卡死 | 未修复 | `PlaybackSystemConditionMonitor` 过滤同网无变化能力抖动；`ExoThroughputCoordinator` 在 `reset` 时保留 `BLOCKED` 路由信任 |
| 片头偏移与时间轴 | 无法预载片头偏移媒体 | `ClippingConfiguration(startPositionMs=opening)` 会裁掉 0..opening，无法回拖片头且历史进度坐标系错位 | 使用锁定 Media3 1.11.0 原生 `PreloadMediaSource.preload(openingUs)`，原时间轴 100% 保留，`setMediaSource(source, openingMs)` 零成本复用已预载 10s `PreloadMediaPeriod` |
| 片尾切集与手动切集 | 冷启动 10–17s | 无保护并发易导致弱网/单槽代理前台卡顿 | 到达 `duration - ending` 与手动切集统一优先命中 `ExoOffsetPreloader` 10s 预载槽；标准/始终预载两挡位（默认始终预载），前台低缓冲/内存压力实时让路 |
| 短时效直链过期 | 仅临近末尾预载，中途无缓存 | 长时间播放后切集直接报错退出 | 双层防线：① 始终预载早期拉取 10s 后立即停流，临近 `duration - ending` 前若 URL 老化主动后台刷新替换；② 中途切集若命中过期链接触发 `claimOffsetPreloadRefusal -> RELOAD_PREPARED_REFUSED`，先保存当前进度再无缝重拉续播 |
| JAR 爬虫与外部回环代理 | 完全不支持（`sourceType=other`） | 盲目并发可能顶掉单槽网盘代理或误调 `Source.stop()` | `SiteApi.preloadJarPlayer` 串行加锁且不调用 `Source.stop()`，校验与当前 URL 不同，记录回环来源并受前台再缓冲熔断器保护（触发再缓冲则当集降级至尾段完成后再预载） |

## 3. 架构设计与模块边界

1. **P0 吞吐与系统网络监控**：
   - `PlaybackSystemConditionMonitor`：对 `onCapabilitiesChanged` 进行同会话同 `NetworkSnapshot` 去重（网络句柄/传输/计费/校验/漫游/省流完全一致时不重复发射 `NETWORK_CALLBACK`）。
   - `ExoThroughputEstimator` / `ExoThroughputCoordinator`：`reset(...)` 新增接收 `initialPathTrust` 重载；协调器按 `ExoThroughputPathPolicy.resolve(...)` 在 `BLOCKED` 路径上保持 `Trust.BLOCKED`，其他路径保持保守 `Trust.LIMITED`。
2. **P1 预载模式与策略**：
   - `PreloadSetting`：保持 `isNextEpisodePreload()` 布尔总开关不变；新增 `getNextEpisodePreloadMode()`（`NEXT_EPISODE_MODE_ALWAYS = 1` 始终预载[默认]、`NEXT_EPISODE_MODE_STANDARD = 0` 标准），及 `NEXT_EPISODE_OFFSET_PRELOAD_MS = 10_000L`；双端播放器设置页在「下一集预载」开启时显示「预载时机」挡位项。
   - `NextEpisodePolicy`：无参构造保持标准行为兼容全部既有单测；新增 `NextEpisodePolicy(boolean alwaysPreload)` / `setAlwaysPreload(boolean)`，始终预载模式免去 15s 实播门槛（首帧稳定 1s + 前台 ≥6s 缓冲即可启动），seek 冷却缩短至 2s，并保留临近切集前 `REFRESH` 刷新能力。
   - `NextEpisodePreload`：按 `playbackEnd = duration - ending` 计算 `fullTail`；在始终预载模式下若 `AutoPreloadPolicy` 仅因启动/seek 后的 `front-buffer-low` 冷却锁住但当前缓冲已达 ≥6s（或 `fullTail`）则放行；支持 Python / Type 4 / JAR（`csp_*`）/ Direct 四类源并产出 `OffsetPreloadCandidate`。
3. **P1+P2 Media3 偏移预载引擎与无缝切集**：
   - `ExoUtil`：提供 `buildPlayerComponents(...)` 返回 `ExoPlayer` 与共享 `LoadControl` / `BandwidthMeter` / `RenderersFactory` 引用（不破坏任何既有 `buildPlayer` 重载）。
   - `ExoOffsetPreloader`：封装 Media3 `PreloadMediaSource` 生命周期，按 `startPositionMs = max(0, openingMs)` 预载最多 10 秒媒体至 `PreloadMediaPeriod`，达到 10 秒即停流；支持 `openingMs` 变更自动重偏移、内存压力取消、错误清理与严格释放 `RendererCapabilitiesList`。
   - `ExoPlayerEngine` / `PlayerManager`：暴露 `preloadOffsetVod`、`cancelOffsetPreloadVod`、`activateOffsetPreloadedVod`、`claimOffsetPreloadRefusal`；切集后通过 `setMediaSource(preloadedSource, startPos)` 秒开并标记一次性过期自愈通道。
   - `VideoActivity`（Mobile + Leanback）：保留 `updateNextEpisodePreload()` 与 `mVodEpisodeQueue` 原生队列（无片头片尾时仍享二级解码预热）；新增 `syncNextEpisodeOffsetPreload()` 驱动片头偏移/JAR/始终预载槽；`checkEnded()` 与 `checkNext()` 统一先走 `advancePreparedNext()` 命中偏移预载槽；`onReload(RELOAD_PREPARED_REFUSED)` 先保存当前进度再重刷，确保过期续播不回退。

## 4. 验收标准与回退

- **验收标准**：
  1. P0 单测证实 `EXTERNAL_LOOPBACK_PROXY` 经历 `NETWORK_CALLBACK` / `resetForNetworkChange` 后 `pathTrust` 保持 `BLOCKED`，`AutoPreloadPolicy` 与 `ExoPlaybackThresholdPolicy` 不再误报 `throughput-deficit`。
  2. `NextEpisodePolicyTest` 原有用例全绿，新增始终预载即刻触发、短冷却与临近片尾刷新用例全绿。
  3. `ExoOffsetPreloaderTest` 证实 10s 偏移目标截停、片头变化重偏移、JAR/回环预解析与同 URL 拒绝、外部回环前台再缓冲熔断、以及过期回放错误触发一次性自愈。
  4. `NextEpisodeSkipPreloadTest` 与既有 Exo/Vod 预载单测集、Leanback + Mobile ARM64 Debug 编译、`check_repo_invariants.py`、`test_agent_verification.py` 全部通过。
- **回退**：本任务全部变更收纳于单一 `task_guard` 原子提交与 `recovery/E-SP15-offset-next-episode-preload/*` 恢复标签，可直接单笔 `git revert` 回退，不改动任何第三方二进制或原生库。


## 5. 最终实现摘要（2026-12-16/17 Asia/Shanghai）

### 5.1 实际落地行为
- **P0 吞吐信任修复（通用）**：
  - `PlaybackSystemConditionMonitor` 保持既有系统状态发布（网络/省电/温控 TTL 均正常刷新），不做会跳过发布的粗粒度丢包。
  - `ExoThroughputCoordinator` 仅在 `SESSION_START` 或真实 `NETWORK_CALLBACK` 记录网络基线；同会话、同有效身份且完整 `NetworkSnapshot` 相同（Wi-Fi 信号/RSSI 波动）时跳过 generation 增长和 estimator reset；失网、缺身份、传输/计费/校验/身份改变仍 reset 并使跨 generation 样本失效；既有 `throughputHistory.invalidate()` 契约保留。
  - `ExoThroughputEstimator.reset(...)` 新增 trust/confidence 重载；对 `EXTERNAL_LOOPBACK_PROXY` / `OPAQUE` 等 `BLOCKED` 路径，初始化、`resetForNetworkChange` 与 `NETWORK_CALLBACK` 重置后都保持 `BLOCKED`，不再因保留的首包低速率被 `AutoPreloadPolicy`/`ExoPlaybackThresholdPolicy` 误判 `throughput-deficit`（日志 Session 13 中 `startMs=8000` 锁死与 58.6s 缓冲仍被拒绝预载的根因）。
- **P1 偏移预载与模式挡位**：
  - `PreloadSetting`：保留 `isNextEpisodePreload()` 布尔总开关；新增 `NEXT_EPISODE_MODE_ALWAYS(1)`（**默认**）与 `NEXT_EPISODE_MODE_STANDARD(0)`，目标偏移时长 `NEXT_EPISODE_OFFSET_PRELOAD_MS = 10_000L`；双端播放器设置页在「下一集预载」开启时显示「下一集预载策略」挡位（始终预载 (10秒) / 标准），并在三语字符串资源中补齐。
  - `NextEpisodePolicy(true)`（始终预载）：首帧后前景缓冲达 6s（或尾段已满）且稳定 1 秒即可开始解析，无需等待 15s 实播；seek 冷却从 5s 缩短为 2s；保留临近片尾前 `REFRESH` 刷新（attempts 上限 2）与全部原有标准模式契约（无参构造默认标准行为不变）。
  - `NextEpisodePreload`：
    - `fullTail` 按 `playbackEnd = duration - endingSkipMs` 判定，设置片尾后缓冲到逻辑片尾即视为尾段已满；
    - `ALWAYS` 模式若 `AutoPreloadPolicy` 因启动/seek 后的 front-buffer-low 暂停，而当前前台 ready/playing/firstFrame、缓冲 ≥6s（或 fullTail）且内存未暂停，则仍允许预载；硬限制（网络不可用/未校验/计费/省电/温控/低内存）继续有效；
    - 新增 `OffsetPreloadCandidate` 发布/peek/take/clear API，供活动层将已解析结果映射到偏移预载槽。
  - `ExoOffsetPreloader`（新增，Media3 1.11.0 原生 `PreloadMediaSource`）：
    - 按 `startPositionMs = max(0, opening)` 启动 `PreloadMediaSource.preload(startPositionUs)`，原时间轴 100% 保留（不使用会裁掉片头的 `ClippingConfiguration`，可正常回拖片头、历史进度坐标不错位）；
    - 目标缓冲上限严格封顶 10 秒（`normalizeTargetMs` 上限 10_000ms），达到目标立即拒绝继续加载；`PreloadMediaSource` 到达片尾通过 `onLoadedToTheEndOfSource` 标记 ready；
    - 同 URL/同创建时间/同片头偏移（精确相等）复用一个 Slot；片头/片尾或目标变化时取消旧槽重建；
    - 独立预载 `DefaultLoadControl` 目标缓冲 64MB（通过 `ExoOffsetPreloader.withBoundedOffsetPreloading` 包装，前台 LoadControl 语义不变）；
    - 共享前台 `ExoPlayer` 的播放 Looper、BandwidthMeter、RendererCapabilities 与 TrackSelector 参数；交接后（`STATE_READY` 前）`finishHandoff()` 仅关闭预载流量注册，不提前释放仍由主播放器使用的 `PreloadMediaSource`；
    - 通过 `ExoPreloadTrafficCoordinator` 获取流量租约，避免与当前集 PreCache/原生队列同时抢占；媒体范围与 `MediaItem` 元数据重建兼容（按 mediaId+URI 比较前驱）。
  - `ExoUtil/ExoPlayerEngine/PlayerManager`：新增 `PlayerComponents` 与 `buildPlayerComponents(...)` 共享 LoadControl/BandwidthMeter/RenderersFactory；原生队列在`始终预载`时将 Media3 `PreloadConfiguration` 目标从 5s 提升到 10s；新增 `preloadOffsetVod` / `cancelOffsetPreloadVod` / `hasOffsetPreloadedVod` / `activateOffsetPreloadedVod` / `setOffsetPreloadLoadingAllowed` / `claimOffsetPreloadRefusal`；`activateOffsetPreloadedVod` 直接调用 `player.setMediaSource(preloadedSource, startMs)`，使 Media3 `PreloadMediaSource.createPeriod` 复用已加载 `PreloadMediaPeriod`（同 `MediaPeriodKey`：periodUid + startPositionUs）。
- **P2 JAR 爬虫与外部回环代理支持**：
  - `BaseLoader` 新增 `supportsJarPreload(Site)` 与 `currentPreloadRevision(Site)` 对 `type==3 && csp_*` JAR 源返回稳定 revision，对 type<3 直连源也返回稳定 revision；
  - `SiteApi` 新增 `externalLoopbackOrigin(String)`（识别 `http(s)://127.0.0.1:port`/`localhost`/`::1` 的外部回环代理地址）、`preloadJarPlayer(...)`（`synchronized(JAR_PRELOAD_LOCK)` 串行调用 `site.recent().spider().playerContent(flag,id,flags)`，校验响应、flag、非当前 URL、合法回环来源；不调用 `Source.stop()`）、`preloadDirectPlayer(...)`、`prepareOffsetPreloadResult(...)`（本地 5000–5009 Python 代理租约仍交给原有队列，JAR 外部回环/远程/直连结果返回可供 `PreloadMediaSource` 使用的 `Result`）；
  - `NextEpisodePreload` 识别 `jar = !python && !typeFour && SiteApi.supportsJarPreload(site)`，JAR 源通过 `preloadJarPlayer` 后台解析；`directRouteAllowed` 与 `routeAllowed` 放行外部回环来源与 `ALWAYS`/JAR/Python/Type4 的远程 prepared shape；`Job.run()` 也支持普通直连源 `preloadDirectPlayer` 结果；
  - 前台再缓冲熔断：JAR 外部回环源解析时记录当前 `rebufferCount` 基线，`tick()` 检测到预载期间前台发生新 rebuffer 即取消该预载；`foregroundAdmitted` 仅在首帧、ready、playing、缓冲≥3s 或 fullTail 时成立。
- **双端切集接线**：
  - `VideoActivity`（Mobile + Leanback）`updateNextEpisodePreload()` 在原有 tick 后调用 `syncNextEpisodeOffsetPreload()`；
  - 偏移预载来源：带片头/片尾、JAR 源、外部回环、直连源，或未走原生 playlist 投影的源；无片头片尾的 Python/Type4 原生投影仍走 `VodEpisodeQueue`，避免两条预载路径重复占带宽；
  - `advancePreparedNext(autoTriggered)` 先尝试偏移槽（不受 `opening/ending<=0` 限制），失败再回退原队列与常规解析；`checkNext()`（手动下一集）与 `checkEnded()`（自然结束/片尾逻辑触发，自动触发时要求 `PlayerSetting.isAutoPlay()`）都优先消费偏移槽；
  - 偏移槽消费后保存当前集位置/时长、切换 `mFlagAdapter`/`setEpisodeAdapter`/`prepareVodEpisodeUi`、更新历史并清理预载状态；
  - `onReload(RELOAD_PREPARED_REFUSED)` 在清理预载/重拉前保存当前播放进度；`ExoPlayerEngine.claimOffsetPreloadRefusal` 仅对 IO/HTTP/解析类可恢复播放错误给一次当前集重新解析续播机会（不重试解码器错误）。
- **短时效直链策略**：
  - 不做每 30 秒全量蜘蛛刷新（避免网盘爬虫风控/重复调用）；始终预载只下载约 10 秒目标即停；
  - 首帧稳定后早解析 1 次 + 临近片尾按实测 timing 触发 1 次 `REFRESH`（attempts 上限 2），刷新过期 URL；
  - 仍发生过期/失效时：播放阶段可恢复错误触发 `claimOffsetPreloadRefusal → RELOAD_PREPARED_REFUSED` 保存进度并仅重拉一次当前集（不无限循环）；`PreparedVodPlayer` 30s TTL 仍为现有契约，长时播放手切命中过期候选会走该一次性恢复路径。

## 6. 验证证据

- 编译（JDK 21 / GCC 离线 / `--no-build-cache`）：
  - `build/e-sp15-final-compile-both2.log`：`:app:compileMobileArm64_v8aDebugJavaWithJavac :app:compileLeanbackArm64_v8aDebugJavaWithJavac` **BUILD SUCCESSFUL**（exit 0，15s）。
- 最终 Mobile 聚焦 JVM 测试（`build/e-sp15-final-tests-all.log`，`:app:testMobileArm64_v8aDebugUnitTest`）：**BUILD SUCCESSFUL**；JUnit XML 全绿：
  - `ExoThroughputCoordinatorTest` 12/12、`ExoThroughputEstimatorTest` 9/9、`ExoThroughputPathPolicyTest` 5/5、`AutoPreloadPolicyTest` 22/22、`PlaybackSystemConditionCoordinatorTest` 7/7、`PlaybackSystemConditionPolicyTest` 7/7、`PlaybackThroughputHistoryTest` 7/7；
  - `ExoOffsetPreloaderTest` 6/6、`NextEpisodePolicyTest` 9/9、`NextEpisodeSkipPreloadTest` 6/6、`ExoPreparedVodAdvanceTest` 19/19、`ExoDecoderPrewarmingTest` 4/4、`VodEpisodeQueueExplicitTest` 16/16、`VodExplicitEpisodeTest` 9/9、`VodPlaybackControllerTest` 12/12、`VodPreloaderTest` 4/4。
- 最终 Leanback 回归 JVM 测试（`build/e-sp15-final-leanback-tests.log`，`:app:testLeanbackArm64_v8aDebugUnitTest`）：**BUILD SUCCESSFUL**；JUnit XML 全绿：
  - `ExtensionlessMp4PreloadTest` 61/61、`LocalProxyPreloadTaskTest` 38/38、`ExoPreparedVodAdvanceTest` 19/19、`ExoDecoderPrewarmingTest` 4/4、`ExoOffsetPreloaderTest` 6/6。
- P0 子任务 `preload-p0`（仅写边界内 3 个实质文件，无新 guard/commit）独立红绿证据：
  - 修复前纯 Java/JUnit harness：`Tests run: 12, Failures: 1`（`same network must not reset the estimator generation expected:<0> but was:<1>`）；
  - 修复后：`OK (12 tests)`；既有相关纯 Java 测试 `OK (12 tests)`；`PlaybackSystemConditionMonitor.java` 恢复 HEAD，最终无 scoped diff。
- 仓库不变量 / 脚本测试（基线环境限制，非本任务改动引入）：
  - `python3 scripts/check_repo_invariants.py` 仅报 `third_party/*lock.json` 的 22 个 patch/header 哈希不匹配；`git diff -- third_party` 为空，`third_party` 未在本任务改动。
  - `python3 -m unittest discover -s scripts/tests -p 'test_agent_verification.py'`：34 tests，2 failures + 1 error，均为既有 Windows 环境限制（缺少 `grep`、GBK stderr 解码失败、清理失败用例 `result.stderr` 为 None）；未改动脚本/治理文件。

## 7. 未验证范围与已知风险（已路由）

- **未做真机/模拟器实播**：未在设备上验证 4K60 HEVC 剧集片头 91s 偏移下的 `PreloadMediaSource` 10 秒加载、`PreloadMediaPeriod` 实际复用与首帧无缓冲收益；现有证据仅到双端 Java 编译与 JVM/API 级单测，**不宣称已实测“零缓冲”**。
- **双端设置页新增“下一集预载策略”行**：为纯布局/文案新增，未做设备截图 Before/After（无实机 UI 运行）；布局已通过 DataBinding 编译。
- **JAR 外部回环代理并发**：`preloadJarPlayer` 只串行化预载自身，不阻塞前台 `SiteApi.playerContent`；个别单槽网盘代理若同时响应两条请求可能争抢连接，已加前台新 rebuffer 熔断（取消预载），但未做站点白名单或代理能力探测；下游实机需观察必要时在设置中切回“标准”。
- **长时播放 URL 过期与 30s TTL**：`PreparedVodPlayer.matches()` 的 30s 硬 TTL 仍是现有安全边界；始终预载不会无限每 30s 调用蜘蛛。30s 后或临近切集前刷新失败时，依赖 `RELOAD_PREPARED_REFUSED` 保存进度重拉一次；若切集后立即 403 且重拉仍失败，回退原错误提示流程。
- **Python 本地 5000–5009 队列源**：为保持 `LocalProxyPreloadTask.QueueLease` 单槽授权与释放契约，仍走原 `VodEpisodeQueue` 预热队列，未纳入独立偏移预载槽（无片头片尾正常受益，带片头片尾保持既有行为）。
- **Worktree 既有未跟踪路径 `%SystemDrive%/`**：任务期间未触碰、未暂存。

## 8. Recovery Anchor

- **Task ID**：`E-SP15-offset-next-episode-preload`（基线 `f075e5eacede59f77d1469ee96fa7b0b046773ba`，分支 `Silent1566`）。
- **Completed**：P0/P1/P2 实现、双端接线、方案文档、最终双端 Java 编译、Mobile 154 tests + Leanback 128 tests 全部通过；P0 子任务报告 ready。
- **Unverified edits**：无未验证源码改动；仅缺真机/模拟器实播与 UI 截图。
- **Next action**：执行 `task_guard.sh check`，随后 `task_guard.sh finish --verified ... --commit-message ...` 生成单一原子提交与恢复标签；不 push。

## 9. 模拟器实播调试与发现修复（2026-12-17 Asia/Shanghai，`E-SP15-emulator-verify`）

在 Mobile（`emulator-5562`，ARM64，SDK 28）与 Leanback（`emulator-5558`，ARM64，SDK 28）两台模拟器上对真实 `ExoPlayerEngine`、Media3 `PreloadMediaSource`、真实 `VideoActivity` 与真实设置页进行了端到端调试验证。

### 9.1 模拟器调试阶段暴露并修复的 5 个真 Bug
1. **`ExoOffsetPreloader` 死锁门控（`admittedAtMs == 0`）**：原实现 `admittedAtMs` 未在 `preload()` 中初始化且 `VideoActivity` 未周期调用 `setOffsetPreloadLoadingAllowed`，导致 `canLoad()` 恒为 `false`，真实运行中 `PreloadMediaSource` 永远无法继续加载。已修复为启动时初始化、每次 `syncNextEpisodeOffsetPreload` 续租（5 秒宽限），并将 `DefaultTrackSelector` 生命周期绑定至 `Slot`；交接完成（`finishHandoff`）时调用 `releasePreloadMediaSource()` 以免切离后泄漏 `PlayerId.PRELOAD` 所有权。
2. **`NextEpisodePreload.directRouteAllowed` 运算符优先级缺陷**：`externalLoopback || (python||...) ? isRemotePreparedHttpShape(uri) : ...` 把 `externalLoopback` 错带入三元条件，导致所有 `127.0.0.1` 外部回环源在真机被 `isRemotePreparedHttpShape` 拒绝。已修复为显式短路 `externalLoopback || ...`。
3. **超过 50 秒片头（如 90s / 91.6s）被 Media3 `DefaultLoadControl` 误拒**：实机 90s 片头测试证实 Media3 `PreloadMediaSource` 把绝对位置 `mediaPeriod.getBufferedPositionUs()`（如 `91_600_000us`）传给 `LoadControl.shouldContinueLoading`，导致 `DefaultLoadControl` 默认 50s 上限直接拒绝拉流。已实现 `OffsetPreloadLoadControl`（减去 `windowStartUs` 计算相对缓冲，按 10s 目标 + 码率估算字节预算上限 `estimatedOffsetPreloadByteBudget` 严格限流）。
4. **偏移切集后 `SiteViewModel` 未同步 `Result`**：原 `advanceOffsetPreloadedNext` 未将 `slot.result()` 写入 `SiteViewModel`，导致切集后若发生过期链接 403，`onReload(RELOAD_PREPARED_REFUSED)` 会因 `isCurrentVodResult(mViewModel.getPlayer().getValue())` 为 `false` 而跳过自愈重拉。已新增 `SiteViewModel.adoptOffsetPreloadResult` 并在双端 `VideoActivity` 接线（通过 `mApplyingOffsetPreloadResult` 避免二次冷启动）。
5. **直连/外部回环源 `preloadDirectPlayer` 与 `ALWAYS` 候选 TTL**：为 `preloadDirectPlayer` 补齐 `EXTERNAL_LOOPBACK_RAW` 登记，并在 `Job.run()` 统一计数 `startedResolve`；`ALWAYS` 模式下 `offsetCandidate` 不因 30s TTL 自动销毁（仍受 scope 校验、临近片尾刷新与 403 一次性自愈保护）。

### 9.2 模拟器实测结果（双端 6/6 全绿）
- **测试套件**：`app/src/androidTest/java/com/fongmi/android/tv/player/exo/ExoOffsetPreloadDeviceTest.java`（构建日志 `build/e-sp15-both-androidtest-final.log`，`BUILD SUCCESSFUL`）。
- **Mobile（`emulator-5562`）**：`OK (6 tests)`（20.74s）：
  - `offsetPreloadBuffersAtOpeningOffsetAndActivatesFastOnRealExo`：6s 片头预载后切集 `usedByPlayer=true`、额外 HTTP 请求 `0`（`nextReqBefore=3 -> nextReqAfter=3`）、首帧 `84ms`、起播位置 `6014ms`、完整时长 `26600ms` 保留且支持回拖至片头 `1000ms`；
  - `openingAtNinetySecondsPreloadsTenSecondsAndStopsBeforeEof`（160s MP4、90s 片头）：突破 50s 限制成功预载并在 EOF 前截停（`loadedToEnd=false`，`2866134 / 4655218 bytes`），`usedByPlayer=true`，首帧 `116ms`，落点 `90051ms`，总长 `158600ms`；
  - `expiredPreloadedUrlClaimsOneShotRecoveryAndNeverLoops`：HTTP 403（`code=2004`）首次 `claimOffsetPreloadRefusal=true`、二次 `false`（无死循环）；
  - `alwaysModeAdmitsExternalLoopbackWithoutFifteenSecondWait`：外部回环 + 带片尾跳过，约 `1.3s` 即完成候选解析（无需等 15s）；
  - `realVideoActivityPreloadsAtOpeningAndCutsOverAtEndingSkip`：真实 `VideoActivity` 设片头 6s / 片尾 4s，播放 E01 期间已预载 E02，到达片尾自动切集落地 E02 `posMs=6387`、`historyEpisode=E02`；
  - `playerSettingsDisplaysAndTogglesNextEpisodePreloadMode`：设置项布局/开关切档通过。
- **Leanback（`emulator-5558`）**：`OK (6 tests)`（21.49s）：
  - 6s 片头切集首帧 `82ms`（`usedByPlayer=true`，`nextReqBefore=3 -> nextReqAfter=3`，`posMs=6019`）；
  - 90s 片头切集首帧 `97ms`（`loadedToEnd=false`，`usedByPlayer=true`，`posMs=90017`）；
  - 真实 `SettingPlayerActivity` 打开验证「下一集预载策略」行可见、点击切换 始终预载 <-> 标准 文案联动、总开关关闭时隐藏/开启时重现均通过。
- **JVM 聚焦回归**：`ExoOffsetPreloaderTest` 12/12、`ExoThroughputCoordinatorTest` 12/12、`ExoPreparedVodAdvanceTest` 19/19、`ExoDecoderPrewarmingTest` 4/4、`NextEpisodePolicyTest` 9/9、`NextEpisodeSkipPreloadTest` 6/6，共 62/62 全部通过（日志 `build/e-sp15-verify-jvm-final.log`）。
- **非锁仓库不变量**：`check_repo_invariants.py` 除既有 `third_party/*lock.json` 基线哈希外 0 报错（`check_no_silent_flavor_test_returns` 与 RenderersFactory 检查全通过）。
- **已确认但未在模拟器覆盖的边界**：模拟器验证使用本地 NanoHTTPD MP4 Range 服务与真实 `ExoPlayerEngine`/`VideoActivity`，未连接用户私有 `FishMuou` 第三方 JAR 网盘后端，因此 JAR 网盘单槽代理并发兼容仍需真实源实测观察（异常时可切「标准」挡位）。
## 10. emulator-5558 用户黑屏/缓冲日志追查与手动切集暂停修复（2026-12-17）

### 10.1 本次现场证据与根因
- 用户反馈 emulator-5558 再现“黑屏缓冲”。设备仍在 `VideoActivity`；应用内部诊断日志发现并不是等待网络/缓冲：冻结期间旧 trace `p-pmc50-3` 对应 `player-2 / media-23`，Media3 `state=READY`、`loading=false`、缓冲约 55s（瞬时另一路 collector 可见 99–101s）。当时 `positionMs` 持续停在 `46513ms`，`playWhenReady=false`、`isPlaying=false`；画面 Surface 在层级中 `shown=true`，无新物理输出计数。六张间隔 500ms 的 Surface 截屏在视频区域像素差为 0，确认是完全冻结画面，而非单纯有首帧的诊断误报。
- 同一 `emulator-5558` 偏好文件证实 `<boolean name="player_auto_play" value="false"/>`。诊断轨迹前一集 `media-15` 在用户选集前仍 `playWhenReady=true / isPlaying=true`，紧接 `video-episode: select old=1 new=2`，PlayerManager 给新集 `media-23` 记录 `start ... play=false`；之后新 HLS 清单与首片 Range 均得到 HTTP 206、`READY`、`loading=false`、无 rebuffer，但 `playWhenReady` 一直 false，位置固定于新集初始化进度 `46513ms`，无后续视频输出。因此确因**手动选集错误继承了 `AutoPlay=false`，启动成暂停态**，不是预载导致的网络缓冲。

### 10.2 修复与兼容性
- `PlayerManager` 新增一次性、有 60s 上限的 `requestManualEpisodeStart()`：只对紧随其后的 `start(...)` / `parse(...)` 将 `playWhenReady` 覆盖为 true，消费即清除；不改变播放器设置持久值。
- Mobile/Leanback `VideoActivity` 区分显式手动选集与自动/恢复选集：剧集列表点击、手动“下一集/上一集”、主动 karaoke“下一集”请求此一次性启动许可；正常 `checkEnded`、静默下一集及启动时的历史/显式 playId 恢复仍显式传 `manualStart=false`，继续尊重 `player_auto_play=false`。一次性请求过期后自动失效。
- 新增真实 `VideoActivity` 仪器测试 `manualEpisodeSelectionStartsPlaybackWhenAutoPlayIsDisabled`：初始 E01 READY 后显式播放；在 `AutoPlay=false` 下手动点 E02 并断言 E02 `READY + playWhenReady=true + isPlaying=true`；随后触发自然结束到 E03 并断言 E03 `READY + playWhenReady=false + isPlaying=false`。

### 10.3 修复前红测与修复后实测
- 修复前 Leanback `emulator-5558`：新的真实 Activity 测试在手动点击 E02 后准确失败，断言 `a manual episode click must start playback even when AutoPlay is false`，复现 `READY` 但暂停的症状（本轮红测日志 `build/c-manual-red-leanback7.log`；前一次更早红测 `build/c-manual-red-leanback6.log`）。
- 修复后完整设备套件 `ExoOffsetPreloadDeviceTest`：
  - Mobile `emulator-5562`：**7/7 通过**（红测后 `build/c-manual-multi-build.log` 是安装/AndroidTest 构建；修复后最终双端全套运行输出记录在本轮工具输出）。
  - Leanback `emulator-5558`：**7/7 通过**。
  - 新 manual-vs-auto 断言分别在两个 flavor 上通过：手动 E02 可播放；`AutoPlay=false` 时自动结束触发的 E03 保持暂停。
- JVM 聚焦回归：`ExoOffsetPreloaderTest`、`ExoThroughputCoordinatorTest`、`ExoPreparedVodAdvanceTest`、`ExoDecoderPrewarmingTest`、`NextEpisodePolicyTest`、`NextEpisodeSkipPreloadTest` 全部通过，Gradle `BUILD SUCCESSFUL`（`build/c-manual-jvm-final.log`）。
- 对原黑屏时间窗再采集六张截图：像素差为零、播放器位置保持 `46513ms` 的证据对应旧用户会话；新回归测试修复后，两种 flavour 的手动选集均恢复真实播放，且自动切集关闭语义保留。
