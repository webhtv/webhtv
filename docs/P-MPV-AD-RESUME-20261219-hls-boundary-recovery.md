# P-MPV-AD-RESUME-20261219 · HLS 跨广告拖动与中插停播恢复

2026-12-19：用户要求一起修复 5555 跳集与共享文档 `MPV-AD-RESUME-hls-boundary-recovery.md` 的电视停播。只修应用 MPV 适配，不更新依赖或改清单、公共超时、预载策略。
基线：webhtv/webhtv Silent1566 `f0073fd1b5f3c510ab9b815dd477cbfdf656b44f`，dev2 `fcd88b32786cfac8c8106852ced165a7b3a338c0`。

## 证据与选择

- 不改：电视 19–22 集在中插起点前 17 ms 收到卸载，随后 `seek=-12`，无重启却就绪。5555 第 23 集 985715 → 2547032 / 2859120，重启 159 ms 后原生 EOF，尚余 312088 ms 却自动切集。现场未采集实际 `end` 回读，不能把精度复现等同现场实证。
- 原上游 `MpvPlayer.handleEndFile` 与属性 EOF 共用 seek，未区分卸载；自然片尾校验失败仍落入 `fileLoaded` 的结束分支。只依赖 `keep-open` 不能复活卸载文件。dev2 另有回读问题：写入 1696.994，`%g` 返回 1696.99，超过旧 1 ms 容差。
- 采用：按文件代次处理选项与边界；文件还在则精确跳转，卸载、拒绝或无进展时仅重开当前 HLS 一次，复用播放入口。只对已识别中插及紧邻用户拖动的异常早停生效。重启和原生落点、播放进展之前不能发布 READY；保留用户暂停、停止、显式裁剪、自然结束与队列优先权。
- 一手依据：[END_FILE 已卸载](../third_party/mpv-player-jni/include/mpv/client.h#L1283)、[相对时间输出](https://github.com/mpv-player/mpv/blob/cca559b41ceb0bb7731cf6ef2e1f33276cd30c42/options/m_option.c#L3005)、[裁剪](https://github.com/mpv-player/mpv/blob/cca559b41ceb0bb7731cf6ef2e1f33276cd30c42/player/video.c#L658)、[P10](P10-mpv-smart-adblock.md)、[P12](P12-mpv-episode-queue.md)。这是本地回调修复，不涉及库移植、性能或编码标准变更。

## Recovery anchor

目标与验收：验证两种 EOF 顺序、重复/迟到通知、拒绝/超时、暂停与手动接管、短尾/真实片尾和原生裁剪归属；先跑 Exo 对照和 MPV 定向测试，再合入 dev2 验证设备。
范围：`MpvPlayer`、`MpvHlsAdBoundaryState`、`MpvHlsAdRecovery` 及对应测试；`task_guard` 活跃且 6 文件范围校验通过（未提交）。
已完成结果：补齐并验证 6 处边界缺口（重开 `START_FILE` 到 `FILE_LOADED` 期间重复/迟到 EOF 不再过早结束或清恢复；手动 `WATCH_SEEK` 需播放且推进 ≥1500 ms 才解除，避免 159 ms 早停前误清及暂停误清；`restore-failed`/`release-failed` 保留硬裁剪占用标志，不让渡队列/单片循环并继续保护后续拖动；外挂字幕按 URI/规范路径身份重绑定新 `track-list` 轨道 ID；短尾/拖动护栏回退读取原生 `duration`；失败后屏蔽迟到 EOF/idle/shutdown 回调且只上报一次错误）。Mobile 定向 12 组 145/145 通过（含 `HlsAdTimelineTest` 13、`MpvHlsAdBoundaryStateTest` 20、`MpvHlsAdRecoveryTest` 32），Leanback 定向 13 组 183/183 通过（含 `LocalProxyPreloadTaskTest` 38），日志 `/tmp/mpv-ad-logs/verify-mobile.log`、`/tmp/mpv-ad-logs/verify-leanback.log`；`git diff --check`、`task_guard.sh check`、`check_repo_invariants.py` 全过。尚未执行物理电视/真机验证。
补充修补：独立只读复核发现 `onAdRecoveryTimeout()` 读到原生 `paused-for-cache=true` 时未置位 `adWaitingForCache=true`，可能导致缓存解除后不再重新武装 15 秒超时的条件性 P2 风险；已补齐置位及回归测试 `cachePausedWithoutTrueTransitionRearmsDeadlineWhenCacheClears`，双端定向单测复跑通过（Mobile 33+20=53/53，Leanback 33+20=53/53，日志 `/tmp/mpv-ad-logs/dotty-p2-green.log`）。
下一步：已合入 `dev2` 并在 `192.168.50.3:5555` 执行实机验证。
回退：出现回跳、循环重载、误吞片尾或用户选项覆盖时，按任务恢复标签定位，在 dev2 对合并提交执行 `git revert -m 1`，在 Silent1566 对修复提交 `git revert`。
