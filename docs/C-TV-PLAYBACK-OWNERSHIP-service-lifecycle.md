# C-TV-PLAYBACK-OWNERSHIP 播放服务生命周期与媒体浏览

## 已确认范围与验收条件

2026-12-14 用户确认实施通用层 #12 与 #153。起点为 webhtv/webhtv 的 Silent1566 分支 `6bd82bf27d3877a9a32af9efc48532c02e7d05a0`，upstream 单元仅修改共享 PlaybackActivity、PlaybackService、两个 flavor 的 PlaybackLifecycleOwnershipTest 和本记录及两份索引。保护 app/.cxx/ 原有 35 项。

页面尚未启动、已经停止、退出或被更新的播放页取代时，迟到连接不得发起播放或改写会话。页面重新可用时补发当次连接一次，正常前后台切换不重新初始化，断连后的新连接可重新初始化。旧页不得因同名播放键清掉新页导航或暂停新页。已激活的后台音频、PiP、ASS 和配置重建沿用本地策略。外部媒体浏览器解绑仍保存进度、清理浏览缓存，在服务存活时重新绑定能重新阻止误关，最后一位使用者离开后允许停服。

## 设计依据与取舍

以下证据于 2026-12-14 查阅。上游最终树为 [FongMi/TV](https://github.com/FongMi/TV/tree/e31a664b0fe55dcce2a60de711247c4599d6168d/)。

- A 级 [#12](https://github.com/FongMi/TV/commit/9c61c1b4562a96b21f069074b36e4ed6e5b6ae49) `9c61c1b4562a96b21f069074b36e4ed6e5b6ae49`，父提交 dfcf83c71726cc75cce5c71bd7c3111d77734702。采用激活与初始化分开、绑定归属、断连复位。与台账所列 bcb11b230586e7c509199c75f94cd100053b84e0 同补丁，只计一次。[最终 PlaybackActivity](https://raw.githubusercontent.com/FongMi/TV/e31a664b0fe55dcce2a60de711247c4599d6168d/app/src/main/java/com/fongmi/android/tv/ui/activity/PlaybackActivity.java) 仍有 canActivate、canDispatch、initService。
- A 级 [#153](https://github.com/FongMi/TV/commit/dea4faae30b807dc460f063780c985961b5749aa) dea4faae30b807dc460f063780c985961b5749aa，父提交 fa5a39261ba053174b3a2b100c4a1073e2bd39c0。采用浏览 action 单独请求 rebind、onRebind 恢复占用、保留父类回调。[最终 PlaybackService](https://raw.githubusercontent.com/FongMi/TV/e31a664b0fe55dcce2a60de711247c4599d6168d/app/src/main/java/com/fongmi/android/tv/service/PlaybackService.java) 保留该路径。两份补丁均只有一个生产文件。GitHub API 返回 403，父提交和改动据公开提交页与 .patch 核对。未从讨论中取得额外的行为约束。
- A 级 [Android 绑定服务指南](https://developer.android.com/develop/background-work/services/bound-services) 和 [AOSP Service.java](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-14.0.0_r1/core/java/android/app/Service.java#L583-L601) 规定同一服务存活时 onUnbind 返回 true 才申请 onRebind。默认 false。系统缓存每种绑定的 Binder，布尔状态足够表示该浏览 action 是否在用。
- A 级 [AndroidX ReportFragment](https://github.com/androidx/androidx/blob/androidx-main/lifecycle/lifecycle-runtime/src/androidMain/kotlin/androidx/lifecycle/ReportFragment.android.kt) 的 ON_START 可在 Activity.onStart 返回后派发。以实际启动与停止事件管理激活机会，避免只在 onStart 内读取陈旧 Lifecycle 状态。
- A 级 本地 third_party/media-lock.json 对应 e3e922d5c01bc0b564849940fe589daf37360d15。MediaSessionService.onBind 分流平台浏览与 Media3 控制器，未覆盖 onUnbind/onRebind。libraries/test_session_current 中 MediaBrowserCompatWithMediaLibraryServiceTest 覆盖连接与取根，不能替代本地停服测试。平台契约已有明确规范，本次不改算法或原生性能，论文与吞吐基准不适用。

PlaybackActivity.initView 可延迟首帧绑定。原 onServiceConnected 直接 replaceBinding、写通知入口、前台和导航并进入双端 VideoActivity 的详情与待播结果、LiveActivity.checkLive、电视 CastActivity.setAction。仅凭媒体 key 无法区分同片的两个页面。PlaybackService 外部标志由 onBind 设置、releaseExternal 清除，tryShutdown 依赖该标志和导航。AndroidManifest.xml 注册平台浏览 action。

保持原状会留下上述窗口。原样移植会引入 observeForever 和不同的停播策略，影响音频后台与画中画。建议在当前共享入口用页面激活代次及绑定身份保护派发和释放，保留现有播放器、导航、浏览树与通知封面实现。开销是主线程常数级状态检查，无额外线程、网络、权限、依赖、原生制品、ABI 或数据格式变动。仅 Java 代码体积变化，未测包体。

## 实施与验证计划

1. Robolectric 驱动真实页面启动、停止、迟连、同键替换与重连，模拟浏览器解绑和重绑，先验证失败断言。
2. 在共享入口修复两处生命周期问题，检查原有音频、配置、PiP、回收与通知路径。
3. JDK 21、Gradle 9.5.1 离线运行 Leanback 和 Mobile ARM64 Debug 编译与定向测试，复核 diff 与守卫，随一份本地提交交付。

## Recovery anchor

## Checkpoint 1（2026-12-14 验收完成）

- 目标与范围：窄适配 FongMi/TV #12（`9c61c1b4562a96b21f069074b36e4ed6e5b6ae49`）与 #153（`dea4faae30b807dc460f063780c985961b5749aa`），仅修改 `PlaybackActivity.java`、`PlaybackService.java`、双端 `PlaybackLifecycleOwnershipTest.java` 及任务文档/索引；保护 `app/.cxx/` 原有 35 项。
- 红-绿验证：修复前 `PlaybackLifecycleOwnershipTest` 3/3 失败（未启动即初始化、同键旧页仍为 owner、外部浏览 `onUnbind` 返回 `false`）；修复后双端全绿。
- 最终离线验证（JDK 21 / Gradle 9.5.1 / ARM64）：
  - Leanback：`:app:compileLeanbackArm64_v8aDebugJavaWithJavac` 与 4 类定向单测 **36/36 通过**（`PlaybackLifecycleOwnershipTest` 3、`TvSeekOwnershipIntegrationTest` 5、`VideoDanmakuOwnershipTest` 23、`ArtworkBitmapLoaderTest` 5；0 失败 / 0 错误 / 0 跳过）。
  - Mobile：`:app:compileMobileArm64_v8aDebugJavaWithJavac` 与 2 类定向单测 **8/8 通过**（`PlaybackLifecycleOwnershipTest` 3、`ArtworkBitmapLoaderTest` 5；0 失败 / 0 错误 / 0 跳过）。
- 未测范围：离线 JVM/Robolectric 验收，未在真机/车机上实测 Android Auto 外部浏览器重绑与真机多任务切页。
- 回滚锚点：基线 `6bd82bf27d3877a9a32af9efc48532c02e7d05a0`，合入后可直接 `git revert` 本次原子提交。
- 下一步：已通过 `task_guard.sh finish` 完成本地原子提交与恢复标签。

## Checkpoint 2（2026-12-14 #151 播放状态与尺寸归属恢复）

- 目标与范围：窄适配 FongMi/TV #151（`6e9dd1bb3065d205dfe4774add9578ea2e52ea2f`），仅修改 `PlayerManager.java`、`PlaybackActivity.java`、`mobile/VideoActivity.java`、`PlaybackLifecycleOwnershipTest.java` 及本记录/总台账；不引入上游新 `TrackManager`、`BrowserWebView` 或 `ExoCommand`。
- 关键改动：
  - `PlayerManager.getVideoWidth()` / `getVideoHeight()` 直接读取当前 `player.getVideoSize()`（移除过期的 `videoSize` 缓存字段），`start(...)` 入口补 `stopParse()` 防止过期解析覆盖新起播。
  - `PlaybackActivity` 新增 `syncPlaybackState()`（在 `onControllerConnected()` 与 `activateService()` 后同步当前播放状态、播放中标志、已知视频尺寸与轨道），在 `mPlayerCallback.onPrepare()` 中为当前 owner 恢复已知视频尺寸；`isIdle()`/`isEnded()`/`isBuffering()` 改为优先读当前活跃 `player` 并判空；`surfaceHolderSize()` 补 `frame`/`surface` 空保护。
  - `mobile/VideoActivity.onSizeChanged(VideoSize)` 将实时 `size` 直接传入 `checkOrientation(VideoSize)`，避免依赖过期尺寸。
- 红-绿验证：修复前 `playerManagerReadsLiveVideoSizeFromCurrentPlayer` 失败（返回 0 而非 1920），且 `surfaceHolderSize()` 在未创建 Surface 时触发 `NullPointerException`；修复后双端全绿。
- 最终离线验证（JDK 21 / Gradle 9.5.1 / ARM64）：
  - `:app:compileLeanbackArm64_v8aDebugJavaWithJavac` 与 `:app:compileMobileArm64_v8aDebugJavaWithJavac` 通过。
  - `PlaybackLifecycleOwnershipTest`：Leanback **5/5**、Mobile **5/5**（0 失败 / 0 错误 / 0 跳过）。
  - `python3 scripts/check_repo_invariants.py`：`PASS: all repository invariants satisfied`。
- 未测范围：离线 JVM/Robolectric 验收，未做真机横竖屏切换与多任务后台恢复实播。
- 回滚锚点：基线 `4faa8f0dddd0ab1aa6bced23f4c44172f2110116`，可直接 `git revert` 本次原子提交。

### #151 复核与补测（2026-12-14）

初版 `19d5cf62cd67411cc530f4f47fe872e12f00aefc` 的恢复路径会重放片尾。双端 VideoActivity.onStateChanged 调用 checkEnded(true)，LiveActivity 和电视 CastActivity 也会处理结束。新增 Robolectric 用例复现一次片尾收到三次、未激活同键页收到轨道、迟到 1920 覆盖当前 720 和返回重复同步。

- A 级依据 [FongMi/TV #151](https://github.com/FongMi/TV/commit/6e9dd1bb3065d205dfe4774add9578ea2e52ea2f) 将播放归属、尺寸同步和片尾处理一起调整，六处均为生产文件。本地保留现有视图绑定、音频后台及 PiP 策略。
- A 级依据 `third_party/media-lock.json` 锁定的 `fish2018/webhtv@e3e922d5c01bc0b564849940fe589daf37360d15`，`libraries/common/.../Player.java` 约定未知尺寸为零，`libraries/ui/.../PlayerView.java` 绑定已播放的视频时主动读取尺寸，`libraries/test_session_current/.../MediaControllerTest.getVideoSize_returnsVideoSizeOfPlayerInSession` 验证了会话尺寸读取。只读现有依赖源码，未运行其仪器测试。
- 保持初版会重复派发，照搬上游依赖独立的结束分发器。本次在共享 PlaybackActivity 校验服务绑定与媒体键，从当前播放器恢复已知尺寸，跳过合成片尾并保留正常结束事件。只在激活时补发界面状态，保持现有轨道偏好、播放进度和输出策略。无新增依赖、ABI 或持久化改动。验收要求双端通过同键接管、迟到尺寸、片尾一次与后台返回回归。
- 保持初版会重复派发，照搬上游依赖独立的结束分发器。本次在共享 PlaybackActivity 校验服务绑定与媒体键，从当前播放器恢复已知尺寸，跳过合成片尾并保留正常结束事件。只在激活时补发界面状态，保持现有轨道偏好、播放进度和输出策略。无新增依赖、ABI 或持久化改动。验收要求双端通过同键接管、迟到尺寸、片尾一次与后台返回回归。

- 离线验证（JDK 21 / Gradle 9.5.1 / ARM64）：Leanback 4 类 **60/60**（`PlaybackLifecycleOwnershipTest` 8、`TvSeekOwnershipIntegrationTest` 5、`VideoDanmakuOwnershipTest` 23、`VideoPlaybackDetailsTest` 24），Mobile 2 类 **27/27**（`PlaybackLifecycleOwnershipTest` 8、`VideoPlaybackDetailsTest` 19），总计 **87/87**；双端 ARM64 Debug 编译、`check_repo_invariants.py` 与 `verify_upstream_checkpoint.sh --strict` 均通过。
- 未测范围：真机/模拟器实播、多任务横竖屏切换与片尾连续切集。
- 回滚锚点：本次提交可在本地 `git revert`，与 `19d5cf62cd67411cc530f4f47fe872e12f00aefc` 共同覆盖 #151；基线 `4faa8f0dddd0ab1aa6bced23f4c44172f2110116`。
