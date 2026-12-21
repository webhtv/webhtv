# C139 · dev1 合并 Silent1566 最新改动（2026-12-09）

## Recovery anchor

- 用户授权：合并 https://github.com/webhtv/webhtv/tree/Silent1566 最新改动到 dev1；本地完成 merge、验证与恢复标签，不 push、不发布 APK。
- 基线 `5411709052632e7ea009a82d211dbf61e86177f1`（dev1）；目标 `upstream/Silent1566@212e7423b106bbbd3ad71d0cfca8efa8f48fb386`；共同祖先 `dd60007d49f76a76c0e5e408b8ce88e6657c4c38`（= C138 目标，即前次合并点）。
- Lane `upstream`；guard `C139-upstream-sync-silent1566-20261209`。范围：8 个上游路径 + 本记录。保护 374 个任务前脏路径（含 `.scratch-goal/`、两个未跟踪 `ProxyChunkedResponsePolicy` 文件、以及脏的 `MpvHlsAdBoundaryStateTest.java`），不编辑、不暂存。
- 时间：2026-12-09 12:45 CST(+0800) 开始，估计 25–35 分钟，目标 13:10–13:20。整合 8 分钟，验证 10–12 分钟，收尾 3 分钟。
- 拓扑：Lead-Core。三个冲突文件共享同一 E-SP14 预载合同（`NextEpisodePreload` 签名与准入语义），拆给子任务会重复读取并产生 hand_back 循环，故由 Lead 连续处理。
- 下一步：等待全量 Leanback 单测结果，写交付坐标，由 guard 原子闭合为两父 merge 提交 + annotated recovery 标签。

## 最佳实践与决策

访问/复核日期：2026-12-09。来源为用户明确指定的分支；本次不新增播放器架构、native/ABI、依赖或 UI 变更，因此沿用既有唯一任务记录的研究，不重复通用研究。

| 证据/等级 | 支持结论、适用性与限制 | 决策影响 |
|---|---|---|
| webhtv/webhtv 下列 3 个提交及双方源码/测试，A | 精确来源与本地差异；自动合并不能证明语义兼容 | 逐块保留双方意图并独立验证 |
| 本地 `docs/E-SP14-exo-next-episode-preload.md`（含 E-SP14-SKIP-TRACE 诊断），A | 预载准入、代理租约、MPV 回退与诊断限频为已有合同 | 不得整文件覆盖本地后续修复 |
| 本地 C137/C138 合并记录，A | 前两次合并保留的隔离 worker、预载所有权、fallback 修复 | 冲突处不得以 theirs 覆盖 |
| 上游同一提交内新增的 `NextEpisodeSkipPreloadTest`，A | 上游用源码抽取夹具锁定 4 个 hook 行为，可作为本地合同的回归证据 | 适配本地 hook 后纳入验收 |

证据类别：精确源码/提交/测试直接复核；官方 Media3/MPV 规范与成熟项目先例复用上述唯一任务记录中的既有引用，本次无新算法或性能结论；PR/issue/revert 以上游提交本身及本地记录为准，不重复浏览。任何新发现的未决接口扩展一律回退到 Lead 决策。

替代方案：

1. 不变更：不满足用户明确的合并目标，排除。
2. 无修改照搬上游：上游 `NextEpisodePreload` 分支删除了本地 `reportBlocked` 诊断早退、本地 `traceScheduler` 调用、本地 `projection_source_unsupported` 追踪，并把 `updatePlaybackWindow` 退回原始时长；照搬会删除 C137 已验收的诊断能力，排除。
3. 窄适配三路合并（选定）：完整纳入上游祖先，冲突处保留本地合同并按上游意图合并参数。

## 全量提交台账

| 仓库 | 完整 commit ID | 内容 | 处置 |
| --- | --- | --- | --- |
| webhtv/webhtv | `f962b37a603983690cc22dd5f8904dcf91a55b94` | fix(playback): keep next episode preload with opening and ending skips | 合并并窄适配；冲突已按本地合同解决 |
| webhtv/webhtv | `47246f610c14f4215acbcf1e73062dbb4cb58349` | docs: record E-SP14 real-activity skip cutover diagnosis | 合并来源文档；不视为本机设备验收 |
| webhtv/webhtv | `212e7423b106bbbd3ad71d0cfca8efa8f48fb386` | 文档：记录 E-SP14 诊断结果与 5561 最新包安装交付 | 合并来源文档；不视为本机设备验收 |

上游路径 8 个：`app/src/leanback/.../VideoActivity.java`、`app/src/mobile/.../VideoActivity.java`、`app/src/main/java/com/fongmi/android/tv/player/exo/NextEpisodePreload.java`、新增 `app/src/test/java/com/fongmi/android/tv/ui/activity/NextEpisodeSkipPreloadTest.java`、`app/src/testLeanback/java/com/fongmi/android/tv/api/ExtensionlessMp4PreloadTest.java`、`docs/E-SP14-exo-next-episode-preload.md`、`docs/upstream-player-dependency-merge-assessment-2026-08-20.md`。其中 3 个冲突：两个 `VideoActivity`、`NextEpisodePreload`。

## 冲突裁决

- Leanback `updateNextEpisodePreload`：保留本地 `traceScheduler("tick")`，并采用上游 `queueAllowed = opening<=0 && ending<=0 && autoPlay`；本地 `nextEpisodePreloadBlockReason` 的 `opening_skip` 早退由上游删除（改为不阻断预载、仅关闭原生队列接管）。同文件 `canCommitVodEpisodeQueue` 已自动并入上游 `opening<=0` 条件。
- Mobile 同函数：采用上游 `canCommitVodEpisodeQueue(target) ? target : null` 提交门（与 Leanback 对齐，避免本地旧表达式在 opening 注入时仍提交 target），同时保留本地的倒序集数方向 `getAdjacentEpisode(mHistory != null && mHistory.isRevPlay() ? -1 : 1)`；上游把它退化为常量 `1`，属本地合同，不得丢弃。
- `NextEpisodePreload.tick` 早退：保留本地 `reportBlocked(...)` 分支（C137 已验收的诊断入口，`reportBlocked` 内部即调用 `reset()`，语义等价于上游 `reset(); return;` 并额外记录原因）；MPV 分支保留本地结构、采用上游条件 `mpv && !queueAllowed && !PlayerSetting.isAutoPlay()` 与单一原因 `mpv_auto_advance_disabled`（片尾跳过不再拒绝 MPV 队列）。
- `updatePlaybackWindow`：采用上游 `playbackEnd`（`duration - endingSkipMs` 的收敛下界），同时保留本地 `sampleDiagnostics` 准入快照块。
- `PROJECT` 过早返回：采用上游 `(!protectedQueueAllowed || !(python || typeFour))` 条件（片尾/片头注入时不得投影原生队列），保留本地追踪并改为 `trace("projection_blocked")` 以覆盖两种拒绝原因。
- 新增测试夹具适配：上游夹具按上游 hook 集合编写，本地 hook 多出 `isOriginSession()`、`mShortDramaQueueSessionActive`、`traceScheduler(...)`，且 `mHistory` 被本地倒序逻辑读取 `isRevPlay()`。仅补齐夹具成员，不改断言与期望值（期望值 `null|1|false|<ending>|<queue>` 与本地合并后行为一致）。

## 验证

- 生产 Java 编译（Leanback/Mobile 两侧）通过；`app/src/test` 与 `app/src/testLeanback` 全量测试源码编译通过。
- 定向 JVM（Leanback ARM64 Debug）：`ExtensionlessMp4PreloadTest` 58、`NextEpisodePolicyTest` 7、`NextEpisodeDiagnosticTest` 3、`NextEpisodeSkipPreloadTest` 6，共 74 项，失败/错误/跳过均为 0。
- Mobile ARM64 Debug 同任务：`NextEpisodeSkipPreloadTest` 6 项通过，证明 Mobile 侧 hook 抽取与合并后行为一致。
- 全量 Leanback ARM64 Debug 单测：合并后 7480 项；与合并前基线 `5411709052632e7ea009a82d211dbf61e86177f1` 在同一临时 worktree 全量运行 7470 项，逐用例比对后 **新增失败 1 项、修复 0 项、无缺失用例**。该唯一新增失败 `ProxyChunkedResponsePolicyTest#addHeadersKeepsRangeMetadataAndDropsDuplicateLength` 属任务前未跟踪路径，把同一未跟踪文件放进基线 worktree 后同样失败，与本次合并无因果关系（保护路径，不在范围内，未编辑未暂存）。
- 基线既有失败构成：505 项 `UnsatisfiedLinkError: no conscrypt_jni`（本机测试环境缺 native 库）与 52 项既有断言失败，均在合并前后同集合，不属本次回归。
- 环境限制说明：任务前已脏的 `app/src/test/java/androidx/media3/mpvplayer/MpvHlsAdBoundaryStateTest.java` 调用了本分支尚未实现的 `MpvHlsAdBoundaryState.consumeEndFile(int,boolean)`，其编译错误会阻断全部 JVM 测试任务。它在本次范围外且属保护路径，故仅在测试运行期间临时移出工作树、运行结束后原样恢复，SHA-256 前后一致 (`431fb73b0e7660b8eab4e4d713f2033ac0a4d48f4d06cd4b7b97456a1925c783`)，未编辑、未暂存。该基线缺陷属另一未完成任务 `quick-fix-mpv-ad-eof-20261208`，本次不修复。
- 未执行：设备实机、真实源切集、性能与 ABI/native 验证。上游设备结论与安装记录不构成本机验收。
- 已知未处置风险：上游 `E-SP14-SKIP-TRACE` 诊断结论表明“有片头片尾实际达到无片头片尾预载体验”仍未通过（可见约 0.76–0.78s 推进间隔与黑画面）。本次合并只纳入其准入放宽与片尾边界参数，不声称修复该体验差距；后续生产修复需另行授权。

## 回滚

- 合并前基线 `5411709052632e7ea009a82d211dbf61e86177f1`。若已提交需回退，以 `git revert -m 1 <merge-commit>` 建立新提交，不 reset、不改写历史、不移动既有标签。
