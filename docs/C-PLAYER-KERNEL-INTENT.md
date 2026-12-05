# C-PLAYER-KERNEL-INTENT — 自动回退后的新播放内核恢复

## Recovery anchor

- 目标：自动换核只影响当前播放；下一次 start/parse 恢复回退前的内核意图，显式手动选择和历史 preparePlayer 优先。
- 用户决定：2026-12-04，说明“补齐现有入口覆盖”后，用户明确“开始吧”；不含 DASH、收藏、UI 或上游整提交。
- 本地基线：dev1 @ dfa3a2a917ae0f33823cec3a3c0b20d70e7b3ab6；在当前 dev1 独立原子提交，不推送。
- 上游：AZHUZHITAN/webhtv 的 8adee4e6d0e8eabf3d2ec4f4eea8a094af49db7b；PR #583 最终 head 56201b65372369c7b62e7d5e9817f7087877a83b，base 3f469e2fe51716c2068a13b9d48f61de34a89e0d。仅采用回退状态隔离意图，源提交其余改动拒绝/不在本阶段。
- 允许路径：PlayerManager.java、KernelFallbackState.java；对应 KernelFallbackStateTest.java、PlayerManagerKernelIntentContractTest.java；本记录及上游评估索引。路径均位于 app/src/{main,test}/java/com/fongmi/android/tv/player/ 或 docs/。
- 保护：.scratch-goal/；app/src/main/java/com/fongmi/android/tv/server/process/ProxyChunkedResponsePolicy.java；app/src/test/java/com/fongmi/android/tv/server/process/ProxyChunkedResponsePolicyTest.java。
- 状态：实现与 Lead 验收完成；新增 16/16 测试通过，Leanback 定向 136 项中 133 通过、3 项既有陈旧 source-contract 失败，双端 ARM64 Java 编译通过。用户明确选择“保持原范围，记录旧失败后提交”，三项测试维护不纳入本次原子提交。提交由 Task-Guard: C-PLAYER-KERNEL-INTENT 定位，恢复标签前缀 recovery/C-PLAYER-KERNEL-INTENT/；仅本地，不推送。
- 回滚：revert 本任务单一提交；无数据迁移、偏好键、native 库或外部 API 变化，基线为上述 dfa3a2a9 完整提交。
- 下一动作：按用户批准的范围用 task_guard finish 提交并打恢复标签；后续设备播放验证、旧测试维护均为单独任务，不重复本轮已完成检查。

## 设计与最佳实践证据（访问日 2026-12-04）

决策问题：如何在新条目进入时撤销自动换核，而不覆盖用户/历史的显式内核选择、不重置同条目重试、不把软硬解回退当作内核切换？

| 来源 / 等级 | 事实及决策影响 |
| --- | --- |
| 本地源码 A：PlayerManager.java:2436-2465,2577-2607,6446-6500,9806-9862；PlayerSetting.java:90-113 @ dfa3a2a917ae0f33823cec3a3c0b20d70e7b3ab6 | 会话 activePlayer 必须等于实际引擎。自动失败切核与软解回退共用 switchEngine，但 start/parse 均无通用恢复；不能将 putActivePlayer 改成只在 chosen=true 时写。 |
| 本地消费者 A：AudioMiniPlayer.java:524-538；PlaybackActivity.java:621-630；mobile VideoActivity.java:2561-2575,3214-3223；leanback VideoActivity.java:2338-2357 | 普通 VOD 在取址前用 preparePlayer 恢复历史/默认；原源会话跳过该调用，音频小窗直接 start/parse。新条目入口与当前条目 reparseForPlayerSwitch/setMediaItem 分开。 |
| 精确上游 A：8adee4e6d0e8eabf3d2ec4f4eea8a094af49db7b，最终 head 56201b65372369c7b62e7d5e9817f7087877a83b 的 PlayerManager.java:334,2416,2606,6505-6515,6541-6566 | autoKernelOverride 在 switchEngine(!chosen) 标记、start 恢复全局默认；遗漏 parse，且同内核软解也会设置标记。只借鉴意图，不能照搬。 |
| 官方 A：https://developer.android.com/media/media3/exoplayer/listening-to-player-events（通过 urllib 读取原始 HTML 并提取段落） | 官方明确失败/停止可通过 ExoPlayer.prepare 重试；media-item transition 与当前 item 重试是不同事件。恢复放在 App 新播放边界，而不是通用 prepare/retry。官方不规定 WebHTV 的跨内核策略。 |
| PR/维护者讨论 B：https://github.com/Silent1566/webhtv/pull/583；gh api issues/583/comments | PR 要求自动回退不粘滞、手动选择保持；评审指出 requested/actual 身份混淆风险。保留本地 activePlayer 契约，不引入上游 effectivePlayerType/DASH 委派架构。 |
| 成熟相关实现 A/B：本地 preparePlayer、applyHistoryPlayerKernel，以及 PlayerManagerTest 的纯状态对象测试先例 | 复用当前引擎重建与可用性解析流程，避免新增跨模块协议。比较的是实际源码，不把方法名当作等价证明。 |
| 论文/性能基准、额外技术博客与现场报告 | 不适用：没有算法或性能提升主张，只有有限生命周期状态修复；跨库方案没有可直接套用的本项目契约。设备播放效果仍需单独实测，不用静态证据声称已复现用户故障。 |

### 方案比较

1. 不改：普通 VOD 已覆盖；直接入口仍可能沿用上次自动换核，未满足批准的入口补齐目标。
2. 原样 PR boolean + 全局默认：遗漏 parse；把同内核软解回退也记为内核覆盖；可能丢弃非全局默认的手动意图。不选。
3. WebHTV 适配（选定）：只在真实自动换核时保存首次回退前的内核；连续回退不覆盖它；显式 prepare/手动选择取消待恢复；start 与 parse 的新播放入口一次性消费并复用现有可用性/引擎准备流程。保持 activePlayer 始终反映实际引擎。

### 冻结的验收契约

- 连续 IJK→EXO→MPV 自动回退：下一条恢复 IJK；没有回退时不得额外重建引擎。
- 回退前是用户手动选定的非默认内核：恢复该选择，不无条件覆盖成设置页默认。
- 回退后用户显式换核、同核确认或 preparePlayer(历史内核)：新意图优先，旧恢复目标作废；同核早退也必须清除旧状态。
- EXO 硬解→EXO 软解不应单独创建内核恢复目标；已有真实换核目标不会被后续软解覆盖。
- reset/clear 位于新条目前的既有清理不能提前丢弃待恢复目标；同条目重试/reparse/setMediaItem 不消费它。
- start 和 parse 均在准备新输入前恢复；不改变参数、续播位置、速度、重复播放、Surface ownership 回调契约；IJK 专属 runtime fallback 不被误当成普通失败换核。
- 目标不可用时仍经现有 resolveAvailablePlayer 处理，不绕开保护、不制造回退循环。
- 不写全局默认偏好/History，不改变自动回退次序、失败策略、媒体取址 API 或二进制。

## 执行与验证计划

- 拓扑：契约/文档由 Lead 冻结；一个实现子任务独占两份 production 与两份 test 文件。Lead 不编辑活动子任务边界，负责最终全量 diff 和风险验收。
- 最便宜的决定性验证：先让入口回归测试在基线失败；纯 Java 状态测试覆盖连续回退、显式选择和同核软解；再验证 production start/parse 接线与不变的重试边界。
- 最终只跑相关新测试与 PlayerManagerTest、PlayerManagerLifecycleSourceTest、PlayerManagerSwitchCauseSourceTest、必要 ownership/IJK-runtime 邻接测试；Leanback/Mobile ARM64 编译，不做全 ABI/native 构建。
- 测试只读源码的部分必须明确为 wiring contract，不能替代状态行为测试或设备播放验证。负对照至少覆盖遗漏 parse 接线及错误覆盖原内核。
- 兼容/包体/性能：不新增依赖、无 ABI/存储/网络契约变化；常规无回退入口只作有限状态检查；不能声称实测性能或设备播放无回归。
- 收尾：记录精确命令、结果和边界；task_guard finish 原子提交及本地 recovery tag；不推送。

## 实施与验收记录（2026-12-04）

### 实现与评审闭环

- 新增 package-private KernelFallbackState：只保存第一条真实跨内核自动回退前的来源；连续回退不覆盖，同核软硬解切换不产生新来源；新播放一次性消费。
- PlayerManager 的通用 fallback 与 IJK runtime 跨核 fallback 均登记来源。preparePlayer、公开 switchPlayer 的两条入口和 fresh spec/result 显式选择均清除旧意图，包括同核早退。
- start/parse 在恢复前发布新 PlaySpec，使 onPlayerRebuild 的 ownership 检查读取新会话；preparePlayer 会清空 spec，因此回调后恢复同一个新 spec。纯当前条目 setMediaItem/reparse/restart 不消费待恢复状态。
- 子任务 run 1 复核发现非 manual 标志的公开 UI switchPlayer 也表达显式选择，run 2 修正；同时补 IJK runtime→generic 连续回退的来源。
- run 2 发现跨会话重建 callback 会读旧 key，run 3 加入新 spec 前后发布及 RED/GREEN。
- 三次子任务后 Lead 发现 start 在旧遥测封存前换 spec/engine；依 R8 针对本任务接管单点修正。新增时序断言先失败（16 tests / 1 failure），再把 endPlaybackTelemetrySession("replace-start") 保持在发布新 spec 和重建之前，GREEN 16/16。不改变未授权模块。

### 命令与结果

1. 隔离纯 Java/JUnit：
   - 命令：bash app/build/reports/kernel-intent/verify-run2.sh
   - 最终 16 tests / 0 failures；其中 5 项直接运行生产状态类、11 项为生产接线 source contracts。
   - 日志：app/build/reports/kernel-intent/run4-green-command.log。
   - 删除 prepare 调用、遗漏 parse 恢复、恢复 manual-only 清除、删除 IJK 来源：分别 1/2/1/1 项失败；基线源码 9 项失败。负对照仅修改隔离临时副本，没有变异生产工作树。
   - 初始 RED（子任务 run1）和回调归属 RED（run3）均有报告；run3-red.log 为 15 tests / 1 failure。第一轮 /tmp 日志不跨 agent 可见，后续证据改写在 ignored build/reports 内。
2. Gradle 定向命令：bash gradlew --offline :app:testLeanbackArm64_v8aDebugUnitTest，分别传 --tests 限定 KernelFallbackStateTest、PlayerManagerKernelIntentContractTest、PlayerManagerTest、PlayerManagerLifecycleSourceTest、PlayerManagerSwitchCauseSourceTest、PlaybackOwnershipKeysTest、PlaybackOwnershipSourceTest、ijk.IjkRuntimeProfileControllerTest、ijk.IjkRuntimeProfilePolicyTest；同时请求 Mobile Java 编译，但因测试失败未执行后续编译。
   - 结果：9 类 / 136 tests / 3 failures / 0 errors / 0 skipped。8 类 116/116 全通过；PlaybackOwnershipSourceTest 20 项中 17 通过、3 失败。
   - Leanback ARM64 Debug Java 在该 task 前成功编译。日志 /tmp/kernel-intent-gradle-final.log，JUnit XML 位于 app/build/test-results/testLeanbackArm64_v8aDebugUnitTest/。
3. 后续只执行尚未完成的编译：bash gradlew --offline :app:compileMobileArm64_v8aDebugJavaWithJavac。
   - BUILD SUCCESSFUL，14s，日志 /tmp/kernel-intent-mobile-compile.log；不重跑已通过测试。
4. git diff --check 通过。无 UI/布局、偏好、数据库、native、Gradle 配置或外部 API 改动。

### 已路由的问题与边界

- 原始 Gradle 缓存锁处于只读根挂载，未到测试阶段；隔离 user.home 缺少 offline 插件。用户随后将会话切为 danger-full-access，使用已有缓存完成项目验证，无需下载/安装依赖或修改构建配置。
- 三项 source-contract 失败均来自基线已有测试假设：PlaybackOwnershipSourceTest.java:106 期待 taskIds.get(TaskType.PLAYER).incrementAndGet()，现 SiteViewModel.cancelPlayerContent 已用 playback.invalidate() 作废 pending token，VodPlaybackController.applyPlayback 按 pending 对象身份拒绝过期结果；:193/:310 要求完整单行 if，而现 mobile VideoActivity:5901-5902/5915-5916 额外叠加 requestId 条件但保留同一个 isCurrentPlayerContentRequest 守卫。测试文件及两份生产路径与 HEAD 未改动。此非本次回退状态引入。用户通过范围问题明确选择保持原范围、记录旧失败后提交；已接受本轮不维护这三项旧断言，不宣称定向套件全绿。
- 只做 JVM 状态/接线与双端 Java 编译；未安装 APK，未做真实媒体连续播放、Surface 实机或性能基准。source contract 不宣称等于设备验收。
