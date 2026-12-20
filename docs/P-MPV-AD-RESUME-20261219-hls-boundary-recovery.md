# P-MPV-AD-RESUME-20261219 · HLS 跨广告拖动与中插停播恢复

2026-12-19：一起修复 5555 跨广告拖动误切下一集与电视中插广告停播。只修应用 MPV 适配，不更新依赖或改清单、公共超时、预载策略。
来源身份：Silent1566 `fdba8d577ded3b3b1502da6c4a257090a77bdd9e`（tag `recovery/P-MPV-AD-RESUME-20261219/20261220002330-fdba8d577ded`），合入基线 dev2 `0662c6abedaa0530783862761a33a31b563a8e90`（已含 `fcd88b327` 及预载偏移交接修复）。

## 证据与选择

- 不改：电视 19–22 集在中插起点前 17 ms 收到卸载，随后 `seek=-12`，无重启却就绪。5555 第 23 集 985715 → 2547032 / 2859120，重启 159 ms 后原生 EOF，尚余 312088 ms 却自动切集。现场未采集实际 `end` 回读，不能把精度复现等同现场实证。
- 原上游 `MpvPlayer.handleEndFile` 与属性 EOF 共用 seek，未区分卸载；自然片尾校验失败仍落入 `fileLoaded` 的结束分支。只依赖 `keep-open` 不能复活卸载文件。dev2 另有回读问题：写入 1696.994，`%g` 返回 1696.99，超过旧 1 ms 容差。
- 采用：按文件代次处理选项与边界；文件还在则精确跳转，卸载、拒绝或无进展时仅重开当前 HLS 一次，复用播放入口。只对已识别中插及紧邻用户拖动的异常早停生效。重启和原生落点、播放进展之前不能发布 READY；保留用户暂停、停止、显式裁剪、自然结束、队列优先权，以及 dev2 异步属性缓存、基线选项追踪与 `seekBuffering` 保护（`timeOutSeekBuffering` 在 `recoveringAd()` 时不抢发 READY）。
- 一手依据：[END_FILE 已卸载](../third_party/mpv-player-jni/include/mpv/client.h#L1283)、[相对时间输出](https://github.com/mpv-player/mpv/blob/cca559b41ceb0bb7731cf6ef2e1f33276cd30c42/options/m_option.c#L3005)、[裁剪](https://github.com/mpv-player/mpv/blob/cca559b41ceb0bb7731cf6ef2e1f33276cd30c42/player/video.c#L658)、[P10](P10-mpv-smart-adblock.md)、[P12](P12-mpv-episode-queue.md)。这是本地回调修复，不涉及库移植、性能或编码标准变更。

## Recovery anchor

- 目标：补全 MPV HLS 跨广告边界卸载恢复与伪就绪准入，同步闭合独立复核发现的 `onAdRecoveryTimeout()` 缓存阻塞置位缺口，并在 5555 验证跨广告拖动与带片头片尾跳过的预载交接。
- 范围：`MpvPlayer`、`MpvHlsAdBoundaryState`、`MpvHlsAdRecovery`、两项对应单测及本文档。
- 已完成结果：TDD RED→GREEN 验证完成；保留 dev2 异步属性观察缓存与拖动缓冲保护；修复 `onAdRecoveryTimeout()` 读到原生 `paused-for-cache=true` 时置位 `adWaitingForCache=true` 以便缓存解除后重新武装 15 秒超时（新增 `cachePausedWithoutTrueTransitionRearmsDeadlineWhenCacheClears`）。
- 验证记录（dev2）：
  - 双端定向单测通过：Mobile ARM64 `155/155`、Leanback ARM64 `155/155`（含 `MpvHlsAdRecoveryTest` 33、`MpvHlsAdBoundaryStateTest` 22、`MpvMainThreadPropertySourceTest` 7、`MpvSeekPositionStateTest` 3、`HlsAdTimelineTest` 14、`VodEpisodeQueueExplicitTest` 18、`NextEpisodeSkipPreloadTest` 10、`VodMpvQueueTransportTest` 48；日志 `/tmp/mpv-ad-logs/dev2-final-tests.log`）。
  - 仓库不变量 `check_repo_invariants.py` PASS，`test_agent_verification.py` 45/45 OK，`task_guard.sh check` PASS。
  - `assembleMobileArm64_v8aDebug` 构建通过（日志 `/tmp/mpv-ad-logs/dev2-apk-build.log`）并安装至 `192.168.50.3:5555` 实机联验：
    - **跨广告拖动**：第 26 集（`clip armed start=1695874 end=1713240`）两次跨中插广告拖动（376s→2282s、1508s→2507s 附近）均停留在当前集并平滑进入 `playback-restart` / `READY`，未误切集，自然到达 356s 中插广告边界也正常跨过并重装下一个广告裁剪边界（日志 `/tmp/mpv-ad-logs/5555-cross-ad-seek.log`、`/tmp/mpv-ad-logs/5555-cross-ad-to-outro.log`）。
    - **带片头片尾跳过预载交接**：第 27 集命中 `OUTRO[2524160-2676160]` 时 `actor=queue phase=explicit_next_accepted` 成功接管（不再误拒、不再回退冷解析），第 28 集直接从 `380000ms` 起播（`resumeMs=380000`），约 1.5s 内进入 `playback-restart`（日志 `/tmp/mpv-ad-logs/5555-ep27-to-ep28-handoff.log`）。
- 回退：出现回跳、循环重载、误吞片尾或用户选项覆盖时，按恢复标签在 dev2 对提交执行 `git revert`。
