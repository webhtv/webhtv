# C47：seek 加载圈显示与恢复时序

## Recovery anchor

- **目标**：当前 seek 等待超过约 200ms 才显示加载圈，已确认恢复即隐藏，不为网速采样强制停留。历史 2026-10-08 的 1200ms 策略由本次 2026-12-09 决策替代。
- **验收标准**：同一命令 MediaController 的本次 seek 屏障；快速 seek 不闪、慢 seek 恢复即收、连续请求/无效请求/暂停/离页/所有权替换安全；双 flavor 编译、定向行为/接线与设备回归通过；原子提交及 annotated 本地恢复标签，不 push。
- **当前状态**：2026-12-09 改进已完成验收；双 flavor 隔离包构建通过，18 个定向单测通过，电视 5 / 手机 6 个设备测试通过；交付记录由 guard 原子提交及本地恢复标签保存。
- **下一动作**：无待实施工作；本次已验证变更由 guard 一次提交并自动打 annotated recovery tag，不 push。

## 冻结基线（2026-10-08 历史实施）

| 项 | 值 |
| --- | --- |
| 本地分支 | `dev4` |
| 任务开始时 HEAD | `24265785a33d09ca1d1d3d36370d010ff1e89eac`（Merge PR #419 from Silent1566/dev3） |
| 参考上游 | `https://github.com/webhtv/webhtv` 分支 `Silent1566` = `05469a967ad32818b6e76e080100bfae1787ab76`；`main` = `4e30ffaf219b1db15fe5662aeff6f9820e2b32bf` |
| 初始脏路径 | 无（`git status` 干净） |
| 回滚锚点 | `24265785a33d09ca1d1d3d36370d010ff1e89eac` |
| 时间/时区 | 2026-10-08 约 18:30，UTC+08:00 |

## 上游取证与结论

用户要求「参考上游修复」。先确认上游到底怎么处理这条链路，避免凭空发明实现。

- `webhtv/Silent1566` 与 `webhtv/main` 以及 `feature-menu`、`feature/mpv-dv7-fel`、`media/release-1.11.0-alpha01-fongmi`、`upgrade/media3-1.11-fongmi-20260705` 全部分支：`onSeekStarted`、`SeekListener`、`mSeekProgressFallback`、`mSeekProgressPending`、`canHideSeekProgress` 的出现次数均为 **0**。
- 上游这两个文件合计 6442 / 6607 行，是「本地进度控制增强之前」的版本；`2839bb40955`（`feat(video): 添加视频播放进度控制功能`）、`4e303d30d34`（`fix(tv): stabilize Exo loading indicator state`）、`08b8bbc5401`（`refactor(exo): restore upstream playback mode`）都不是上游祖先。
- 上游的加载圈是**纯状态驱动**的：`showProgress()` 只在 `STATE_BUFFERING` 分支被调用，`STATE_READY` 分支 `hideProgress()`。也就是说上游依赖播放器在 seek 期间**如实上报 BUFFERING**，本身没有任何 seek 专属窗口。
- 上游确实已经修过「seek 期间播放器谎报 READY」这一层：本地 `dev4` 已包含 `6a5d93cf48f`（`MpvPlaybackState.resolveAfterSeekRequest` + `MPV_EVENT_SEEK` + seek 缓冲窗口 + 15s 超时兜底），该提交**只存在于本地 `dev4`**，不在上游任何分支。
- 也就是说：上游把「seek 要如实进 BUFFERING」这件事修在了播放器层，本地又额外加了 seek 专属的进度控制与「加载圈兜底收口」；本次症状正是**本地新增的兜底与 seek 提交时序**之间的竞态，上游没有对应代码可直接摘取。

**决策**：不照搬上游（上游无对应实现，且回退到纯状态驱动会丢掉本地 seek 进度控制这一已交付能力）。按上游的语义方向（seek 期间必须如实显示加载态）在本地补上缺失的「seek 窗口」这一环，即「本地适配后采用」。

## 根因

用户拖拽进度条走 `CustomSeekView.onScrubStop` → `seekToTimeBarPosition`：

1. `seekListener.onSeekStarted()` **先**回调，`VideoActivity.onSeekStarted()` 里 `showProgress()` 让圈可见，并 `App.post(mR2/mR3, 0)` **立刻**投递网速 ticker；
2. 紧接着才 `commandPlayer.seekTo(positionMs)` 把 seek 交给引擎；
3. ticker 在第一跳执行 `setTraffic()` → `hidePlaybackProgressIfStale()`，此时引擎**尚未开始 seek、仍报 READY**，于是 `showPlaybackContent()` → `hideProgress()` 把圈收掉。

结果：圈在同一帧（毫秒级）被自己亮起又收掉，用户「大概率看不到加载中」；而且 `hideProgress()` 会 `Traffic.reset()` 重置计数基线，第二跳（+1000ms）本来才是能算出速度的那一跳，圈既然已经收了，网速永远没机会渲染。

次要缺口：`onStateChanged(STATE_READY)` 无条件 `showPlaybackContent()`；`onControllerReadyReconciled()` 在 mobile 已有覆写且无条件收圈（leanback 此前没有该覆写，`PlaybackActivity` 里是空实现，即完全不会补发收口）。引擎在 seek 真正生效前的那一次 READY 读数同样会收圈。

## 方案比较

| 方案 | 决策 | 理由 |
| --- | --- | --- |
| 不变更 | 拒绝 | 无法满足「拖拽后要看到加载中/网速」。 |
| 照搬上游（纯 BUFFERING 驱动，删掉本地 seek 兜底） | 拒绝 | 上游没有这段代码可摘；且会回退 `4e303d30d34` 已交付的「加载圈兜底收口」，重新留出「转圈不消失」缺口。 |
| 关掉网速 ticker 上的兜底收口 | 拒绝 | 兜底收口本身是修「圈永久残留」的，去掉会回归旧缺陷。 |
| **seek 期间开一个「最小可见 + 确实可收」窗口**（采用） | 采用 | 只在 seek 这一次交互上加闸门，不动其余路径；窗口由显式收圈关闭，无新增循环。 |

## 实现

仅两个 flavor 的 `VideoActivity`（无新生产类，无 native/ABI/依赖改动）：

- 新增 `SEEK_PROGRESS_MIN_VISIBLE_MS = 1200L`、`mSeekProgressPending`、`mSeekProgressStartedAtMs`。
- `onSeekStarted()`：**先**开窗口（`pending = true` + 记时），**再** `showProgress()`，最后挂 `SEEK_PROGRESS_MIN_VISIBLE_MS` 计时器。顺序是关键——`showProgress()` 会立刻投递 ticker。
- 新增 `canHideSeekProgress()`：窗口未开即放行；窗口开着时要求「已过最小可见时长」且「播放器有效、READY、且不在真实加载阻塞中（`!isLoading() || isPlaying()`）」。
- `hidePlaybackProgressIfStale()`（网速 ticker 的兜底收口）：加同一道闸门。这是症状的直接执行者。
- `hideSeekProgressIfReady()`（最小可见计时器）：窗口未关时不得收圈；通过闸门才关窗口并收圈。
- `onStateChanged(STATE_READY)` 与 `onControllerReadyReconciled()`：改走同一道闸门，消除「旧 READY 读数收圈」。其中 mobile 是既有覆写改走闸门；**leanback 此前没有该覆写**（基类为空实现），本次为补齐与 mobile 一致的「控制器晚绑定补发收口」而**新增**该覆写，同样受闸门约束（`if (canHideSeekProgress()) showPlaybackContent();`）。
- `hideProgress()`：任何显式收圈同时关闭窗口，保证窗口不比圈活得久（音频舞台路径也借此自动收口）。
- `showProgress()`：窗口开着时不摘掉最小可见计时器（BUFFERING 分支那次 `showProgress` 属于 seek 自身）。

### 为什么最小可见时长取 1200ms 而不是 500ms

网速读数由 `PlaybackSpeedMeter` 相邻两次采样的字节差算出，而 `setTraffic` 每秒一跳（`App.post(mR2/mR3, 1000)`），且 `hideProgress()` 每次都 `Traffic.reset()` 重置基线——所以**首跳必然空白**，只有跨过一跳之后才有读数。若窗口沿用旧实现的 500ms，圈虽能停留，网速仍会来不及渲染，只修到用户诉求的一半。取 1200ms 留 200ms 余量，避免收圈与首跳采样同帧竞争。

代价（有意接受并锁定）：缓冲内的瞬时 seek 也会多显示约 0.7s 的圈。方向上偏向「显示」而非「不显示」，与本次诉求一致；代价为纯粹观感冗余，不涉及功能或数据。

### 不做重试循环

曾写过一个 200ms 重试以更快收口，随后移除：网速 ticker 在圈可见期间本就每秒重判一次，已足够收尾；自发重试会在「播放器长期报 loading」时变成一个每秒 5 次的空转唤醒，属于净负担。故窗口收尾只有两条路径：1200ms 计时器 + 每秒 ticker。

## 验证

- **编译**：`:app:compileMobileArm64_v8aDebugJavaWithJavac`、`:app:compileLeanbackArm64_v8aDebugJavaWithJavac` 均 BUILD SUCCESSFUL。
- **定向回归**（真实执行，`skipped=0`）：
  - `C47SeekLoadingProgressSourceTest`：5 用例 × mobile/leanback = 10，0 failure 0 error。
  - `VideoActivityLayoutTest`（mobile）：154 用例，0 failure（含本次按新契约改写的 `assertSeekProgressFallback`）。
  - `PlaybackOwnershipSourceTest`：15 用例 × 2 flavor = 30，0 failure（归属与收圈闸门断言未回退）。
  - 合计 **194 次用例执行，0 failure 0 error 0 skipped**。
- **变异验证（两处，均精确命中）**：
  1. 删掉 `hidePlaybackProgressIfStale()` 里的 `if (!canHideSeekProgress()) return;`（重现原始缺陷）→ `theMinimumVisibleGateIsTheOnlyWayToCloseTheSeekWindow` 变红（断言点「网速 ticker 不得收掉挂起的 seek」）。
  2. 把 `SEEK_PROGRESS_MIN_VISIBLE_MS` 从 1200 改回 500 → 同测试在「最小可见时长必须盖过一个网速采样间隔」断言变红。
  - 两处变异均在断言后按 md5 校验恢复为变异前内容（`e21ac2279f16fba59deed4be73053ebc` / `5a3134b05ab83ab4400bc95b4899aaf8`）。
- **接口面核查**：全仓测试源集内无其它用例钉住旧的 500ms/`App.post(mSeekProgressFallback, 500)` 形状；`TmdbDetailActivity` 内嵌播放器不走 seek 专属亮圈（`onSeekStarted` 未覆写、加载态纯由 `isLoading()` 驱动），不存在同款「先亮后收」竞态，故未纳入本次范围。
- **实机（模拟器）验收**：设备 `192.168.50.3:5561`（= `emulator-5560`，HD1910，x86_64 + ARM 转译），mobile/arm64-v8a Debug 覆盖安装（签名一致，`-r`，未卸载）。
  - 环境阻塞与排除：安装后 App 启动即崩 `Room IllegalStateException: Migration didn't properly handle: History`（`HomeActivity.initView`）。经只读排查为**设备预存状态**：`PRAGMA user_version=37` 但 `History` 仅 17 列，缺 `MIGRATION_36_37` 应加的 5 列（`typeName/area/actor/director/year`，Room 期望 31 列），且 `tv` 文件时间戳早于本次安装。C47 提交不触碰 `db/`（仅 2 个 VideoActivity + 测试 + 文档），故与本次改动无关。为完成验收把 `databases/tv` 暂时移开让 Room 重建，**验收后已完整还原**。
  - 关键判据纠正：`dumpsys activity top` 报的 `V`/`G` 是视图自身标志，**对 overlay 容器不可靠**（根 `app:id/progress` 为 `G` 时其子 `app:id/traffic` 仍可能显示 `V`）。必须用**根节点** `app:id/progress` 判定覆盖层可见性。
  - 可复现路径辨析：`onSeekStarted()` 有两个调用点——① 进度条 `CustomSeekView` 的 `onScrubStop`；② `PlaybackActivity.seekTo(long deltaMs)`（`PlaybackActivity.java:477`），后者是相对 seek 入口。两个 flavor 的手势/按键横滑在抬手时都走 `onSeekEnd(time)` → `seekTo(time)`（leanback `VideoActivity:8295`、mobile `VideoActivity:9613`），因此**横滑路径同样会开窗**（拖动期间 `onSeeking()` 先 `hideProgress()` 关窗，抬手后又由 `seekTo → onSeekStarted()` 开窗并按最小可见 1200ms 收尾）。用户所述「拖拽进度」对应**进度条**路径，验收须用 `app:id/timeBar`（`uiautomator` 实测绝对坐标 `[178,597][794,675]`），不能用横滑代替；横滑路径的行为变化属上述「最小可见 1200ms」的既有代价。
  - 进度条拖拽实测（设备端紧循环采样 `app:id/progress`，单次 ~30–160ms）：基线 `G`（隐藏）→ 抬手瞬间 `V`（出现）→ 持续约 1.0–2.0s 后回到 `G`；越过缓冲区拖拽时可见窗口更长（实测 s19–s22 + t1、t2 共约 2s 后干净收口）。与「最小可见 1.2s + 闸门」的预期一致，**未复现「抬手即被收圈」**。
  - 采样精度边界（如实记录）：该实例 `loadavg≈9–12`（x86_64 + ARM 转译 + 软件渲染），`uiautomator dump` 需 ~3.9s、`dumpsys` 读取后取时戳会滞后 150–800ms，因此**无法逐帧分辨 1.2s 窗口的起止**，也无法稳定读到覆盖层内的网速文本（`traffic` 文本在 dump 中不落 `mText`）。故本次**不宣称**「网速观感已逐帧确认」，只宣称：进度条拖拽会立即亮圈并保持到可收口为止，且收口后不残留。
  - 设备已还原：原 APK 重新覆盖安装（sha256 `315e7d03…` 与安装前一致）、`databases/tv` 还原为 `user_version=37` / 17 列、移除全部临时文件；未打正式包（遵守 webhtv 约定）。
- **仍未覆盖**：`screenrecord`/`screencap` 逐帧观感（需宿主 ffmpeg 抽帧，本机无 ffmpeg 且模拟器负载使 `screencap` 单次达 3.2–4.2s）；leanback 侧的实机验收（该设备装的是 mobile flavor）。

## 回滚

按本任务 `recovery/C47/<timestamp>-<commit>` 标签整体回滚该原子提交即可；改动只涉及两个 flavor 的 `VideoActivity` 与测试，不触碰 native、AAR、依赖或构建配置。

## 交付

- 提交与 tag 见本文件末尾由 `task_guard.sh finish` 生成；未推送。


## 2026-12-09：恢复后转圈残留改进（用户已批准）

### 决策与范围

基线 `dev1` / `4d3830d82f96d8c24baf95bea5b3b51b69600cca`；本地 CST 22:27 开始，预计 23:02 完成。保护初始 MPV 测试修改、两个 ProxyChunkedResponsePolicy 文件及 `.scratch-goal/`。本节取代上文强制显示网速、1200ms 最短可见的验收合同；不改内核、依赖、缓存、播放/暂停意图或视觉布局。

方案比较：不变更保留已确认残留，拒绝；纯上游 BUFFERING 立即亮圈会闪烁且缺少本地请求保护，不照搬；仅缩短 1200ms 仍靠时间猜测完成，拒绝；采用 200ms 延迟亮圈、同一命令 MediaController 的 BUFFERING→READY 完成屏障、事件驱动立即隐藏。保持单次定时任务，无常驻轮询。连续 seek 重置代次，已显示的圈不闪退；取消/换媒体/解绑/销毁撤销延迟任务。暂停、suppression、后台 isLoading 不阻止已确认 READY 的 seek 收圈。

### 最佳实践证据（访问 2026-12-09）

- A / 本地：`CustomSeekView.java:278–292` 先通知再 seek；两端 `VideoActivity.canHideSeekProgress` 存在 1200ms 门槛；`PlaybackActivity.java:1211–1240` 的回调来自 MediaController。不得将控制器 mask 与 engine 旧 READY 混读。
- A / Media3 源码及测试，revision `826f7866cc600e673786204025fff875f463a7d6`：`https://github.com/androidx/media/blob/826f7866cc600e673786204025fff875f463a7d6/libraries/session/src/main/java/androidx/media3/session/MediaControllerImplBase.java`，seekTo/maskPlaybackInfoForSeek/onPlayerInfoChanged 等待 pending masking operations 清空；同 controller 的 BUFFERING→READY 可作为恢复依据。`libraries/exoplayer/src/main/java/androidx/media3/exoplayer/ExoPlayerImpl.java`、`ExoPlayerImplInternal.java` 与 `libraries/exoplayer/src/test/java/androidx/media3/exoplayer/ExoPlayerTest.java` 说明缓存内 seek 的位置也是乐观 mask，位置变化不是完成证据。公共 revision 不等于本地打包 fork，另查本地 artifact。
- A / 官方 API：同 revision `libraries/common/src/main/java/androidx/media3/common/Player.java`；READY 表示当前位置可立即播放，isLoading 表示源加载（不是播放阻塞），isPlaying 可能因暂停/suppression 为假；onRenderedFirstFrame 不保证每次 seek，且没有请求身份。官方指南 `https://developer.android.com/media/media3/exoplayer/listening-to-player-events`。
- B / 上游 issue `https://github.com/androidx/media/issues/3503`：报告 CLOSEST_SYNC/暂停同位置 seek 的乐观位置与 seek adjustment 缺失；尚非已接受修复，佐证不以精确目标或首帧作通用完成门槛，不移植其补丁。
- A/B / 成熟 AndroidX 实现，revision `cfe5777efa8d0b6cdef1a79385109e051fd69991`：`https://github.com/androidx/androidx/blob/cfe5777efa8d0b6cdef1a79385109e051fd69991/core/core/src/main/java/androidx/core/widget/ContentLoadingProgressBar.java`，采用取消 delayed show、生命周期清理模式；不采用其 500ms 最短显示，因为与本次立即隐藏目标冲突。
- 论文/解码 benchmark 不适用：本次是具体事件时序正确性，不改变解码算法或宣称吞吐提升；200ms 为批准的产品起点，非文献证明的普适最优值。

无上游代码/二进制合并；上述 revision 仅参考。性能：单个 200ms timer 和现有事件，不新增高频轮询；兼容：双 flavor 共享状态机、内核独立的 MediaController barrier；ABI/安全/依赖/包体无实质变化。回滚：原子 revert 本次 C47 提交即可恢复旧策略，不涉及数据库迁移。

### 任务与验收

1. 新增纯 Java 状态机红/绿测试：提前 READY、快速完成不闪、200ms 显示、已显示立即收、重复请求、取消、终态、暂停/后台加载无需额外条件。
2. 共用 PlaybackActivity 关联 command controller 与代次，双端调用同门槛，删除最短显示；调整旧时序合同测试。
3. 双端编译与定向单测；独立包设备测试检查实际 scrub 入口、READY 隐藏、连续 seek、暂停和销毁。纯逻辑变更，不需要视觉布局 Before/After。
4. 记录证据、独立 review、guard finish 本地提交及恢复标签，不 push。

### 当前恢复锚点

方案已批准；核心已实现，8个行为/5个初始接线测试通过。独立 review 发现绑定被替换时 pending 未撤销，已补取消及隐藏，新增 source test 先红验证。task guard `C47-seek-progress-recovery` 活跃，双端production已编译；设备测试待验收。

### 本地打包版核查及实现增量

本地 `third_party/maven/androidx/media3/media3-session/1.11.0-alpha01-fongmi/*-sources.jar` SHA256 `a706161ac3abda502bc05805c08ed7472bf9fec175a3d666f784422d0b0c1215`：`MediaControllerImplBase.java:2410–2412,2453–2460,2968–2983` 确认正常 seek mask BUFFERING 并过滤 pending ack 期间旧 READY；**同位置、不可用命令或无效索引可能无 mask**，已加入 `onSeekDispatched()` 同步检查：无 mask 不将该交互保留为等待中的 seek，后续真实 BUFFERING 仍按原播放器加载策略显示。rapid seek 从已 BUFFERING 的同 controller 开始时继承当前屏障，不要求重复状态回调。

共享 `SeekProgressState` 与 `PlaybackActivity` 持有单次 show task、代次/控制器身份；双端只保留 show/hide 回调和统一闸门。离页、解绑、销毁、换媒体取消任务。初始8个行为单测在实现前缺类红测、实现后 `OK (8 tests)`；双端编译和隔离包设备验证进行中。

### 2026-12-09 最终验收与交付

- 当前基线：`dev1` / `4d3830d82f96d8c24baf95bea5b3b51b69600cca`；guard `C47-seek-progress-recovery`。初始 dirty 的 MPV 测试、ProxyChunkedResponsePolicy 两文件及 `.scratch-goal/` 不属本任务，全部保留。
- 生产改动仅共享 `SeekProgressState`、`PlaybackActivity`、`CustomSeekView` 与两端 `VideoActivity`；没有依赖、内核、缓存策略或视觉布局变更。MPV 现有 `MpvPlayer.seekToPosition:853–917` 已发布真实 seek BUFFERING，本次沿用 controller 屏障，不接管内核完成判定。
- 独立 review 核实同 controller、pending ack、连续 seek 和 no-op；发现所有权被替换后无回调会遗留 pending，已在 `onPlaybackBindingReplaced` 的 close 策略前撤销并隐藏，新增测试先红再绿。离页 `onStop`、解绑、销毁及换媒体取消延迟任务；no-mask seek 立即取消等待。
- 构建：双端 arm64 debug 应用和 instrumentation APK 成功，`/tmp/c47-scoped-build.log`；手机测试定位修正后的增量构建成功，`/tmp/c47-phone-test-build.log`。APK manifest 实测应用/测试 target 为 `com.silent.android.webhtv.c47phone` / `com.silent.android.webhtv.c47tv`；未覆盖设备日常包。
- 单测：`SeekProgressStateTest` 8、`C47SeekLoadingProgressSourceTest` 6、`VideoActivityLayoutTest` 4，共 **18 passed / 0 failed / 0 skipped**。后者选择两个 seek 契约及两个 pending-resume READY 初始化契约。
- 设备：电视 `192.168.50.3:5561`，**5/5，32.673s**，`/tmp/c47-tv-device.log`；手机 `192.168.50.3:5555`，**6/6，30.583s**，`/tmp/c47-phone-device-fixed.log`。两端覆盖缓存内 seek、不继承旧请求的连续 seek、seek 后暂停、退出、实际 HTTP gate 的慢 seek；手机另跑受影响的错误恢复契约。手机首跑因测试误把同名 ID 容器转为 CustomSeekView 而失败，改用真实 `getSeekView()` 后通过；电视两种获取方式均对应 `mBinding.control.seek`，没有 production 修正。
- 慢场景先阻塞媒体读取，确认同 controller BUFFERING；前 150ms 不亮圈，亮圈时间至少 190ms（200ms 采样容差）；释放 gate 后 **READY→隐藏 <300ms、总可见 <1000ms**，直接排除旧 1200ms 最低显示。仅 Exo 执行设备计时，不将此结果宣称为所有公网媒体或 MPV 真机计时。
- fixture：45s、320×180、24fps、H264/AAC、GOP24、`-movflags +faststart`；SHA256 `97cb062b66e737c1da4a19e9abcd21e480aee07b7e31491c2454b69bbe7ae0c1`。测试 localhost server 支持 Range，无公网依赖。逻辑变化不改样式/布局，无视觉截图门槛；设备检查 progress root 的主线程可见性。
- 完整仓库测试源编译并非全绿：初始已修改的 `MpvHlsAdBoundaryStateTest` 引用不存在的 `consumeEndFile`；既有 `Meta3bGalleryDeviceTest` / `Meta3cCommentsDeviceTest` 引用已失配的 MetadataPreferences API。没有改动或弱化这些文件，临时 init script 用 JavaCompile 的 **includes** 精确编译本次测试源（早期 setSource 过滤被 AGP 覆盖，改为 projectsEvaluated/setIncludes 后成功）。没有声称全量测试通过。
- 本地提交由 `bash .codex/scripts/task_guard.sh finish --verified ... --commit-message ...` 完成并立即创建唯一 annotated `recovery/C47-seek-progress-recovery/<timestamp>`；不 push。回退可 revert 本次单一提交；旧版工作树锚点为上述 base HEAD，禁止覆盖初始脏文件。

#### 定向复验入口

临时 init script 的 `androidComponents.finalizeDsl` 只将 mobile / leanback applicationId 改为上述隔离 ID；`gradle.projectsEvaluated` 下 `JavaCompile.setIncludes` 只包含：

- UnitTest：`**/SeekProgressStateTest.java`、`**/C47SeekLoadingProgressSourceTest.java`、`**/VideoActivityLayoutTest.java`。
- AndroidTest：`**/SeekProgressDeviceTest.java`、`**/MobilePlayerErrorRecoveryDeviceTest.java`。

用 `bash gradlew -I /tmp/c47-isolation.gradle` 执行两端 `assemble{Mobile,Leanback}Arm64_v8aDebug` 与对应 `DebugAndroidTest`；定向 unit task 为 `:app:testMobileArm64_v8aDebugUnitTest`，筛选上述两完整类及 LayoutTest 的 `seek*` / `mobileReadyStateKeepsPlaybackInitializationAfterPendingResumeSeek` / `leanbackReadyStateKeepsPlaybackInitializationAfterPendingResumeSeek`。安装前核对 manifest 的 package 和 targetPackage；fixture 放隔离应用 `cache/c47-seek.mp4`，错误恢复另复制为 `cache/mobile-error-recovery.mp4`。设备执行 `am instrument -w -r -e class com.fongmi.android.tv.ui.activity.SeekProgressDeviceTest <isolated-id>.test/androidx.test.runner.AndroidJUnitRunner`。
