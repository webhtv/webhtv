# C-WAIT-20261228 · 网络点播起播等待

## Recovery anchor
- 用户确认：若为超时，宁可等待 60/120 秒再播放。普通 HTTP(S) 网络点播按一次准备 60 秒；保留现有回退次数，单次硬转软最多两轮约 120 秒。
- 基线：上游 `98447fd7dd13cc9c1d263107bdc826fd865a1432`；dev1 `0cd520991fd2c4a7fc92b111df42e58a60b81912`。范围为 PlayerManager.prepareMediaItem、PlaybackStartupPolicy、对应测试和索引；不改全局超时、依赖和网络层。
- 上游完成：`VideoActivity.getHistoryKey` 与 `LiveActivity` 的 URL 键区分请求；普通点播在 `start/parse` 进入窗口，首帧、就绪、终止或换会话取消，保留手动切核专用策略。定向回归 24/24、电视 ARM64 javac、仓库约束、34 项流程检查、checkpoint 0 错误 0 警告通过。日志 `/tmp/C-WAIT-20261228-u-green.log`。

## 证据与判断（2026-12-28）
- 5561：22:41:43.431 `setMediaItem timeout=15000`，续播位置 25346 ms。22:41:58.638 `fallback-decode:timeout`，22:42:13.811 `ERROR_CODE_TIMEOUT`，两次约 15 秒。另一次重试 22:43:16.729 首帧耗时 14311 ms。曾有网络错误，不能断言慢源总能恢复。
- [PlayerManager](../app/src/main/java/com/fongmi/android/tv/player/PlayerManager.java) 的准备流程在引擎启动后投递超时任务。`onPlaybackTimeout` 进入现有失败处理；并非 [SwitchStartupGuard](../app/src/main/java/com/fongmi/android/tv/player/SwitchStartupGuard.java) 的手动切核，也不是 dev1 缓冲停滞超时。
- 不改或直接用原上游：[Constant.TIMEOUT_PLAY](../app/src/main/java/com/fongmi/android/tv/Constant.java) 为 15 秒，仍可能中断可播放的慢源。全局拉长会波及字幕、切核及其他恢复。采用局部适配：仅调整正常网络点播准备等待，不延迟明确错误、不增加请求或重试次数；保留停止、首帧及就绪的取消回调。
- 代价：无明确错误的慢源可能等更久。验收：定向单测、手机与电视构建、5561 可控慢首播，明确记录范围；回滚按本任务恢复标签定位并 revert 对应提交，无偏好迁移。
