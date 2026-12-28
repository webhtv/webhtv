# C-SWITCH-20261228 · 手动切核起播按有效进度限时恢复

## Recovery anchor
- 目标：手动切换网络点播内核时，若列表已到达则给首个分片加载时间；仍超时自动按原剧集、原核心和进度刷新至多一次。用户在故障分析与方案后明确要求开始。
- 基线：上游 `91db3a0dfc87a8bca9738d8b815ac17fb5f32705`，dev1 `5f70621fe570082e77a08ce48aa8a2fd4991402a`。两端 VideoActivity、PlayerManager、SwitchStartupGuard 及测试。
- 验收：复现慢列表，验证无进展、硬上限、重试上限、会话失效与不适用场景；双端编译、门禁和 5561 定向检查。上游已完成：手机 48/48（7 个新增案例）、电视 ARM64 javac、约束、34 项流程检查、checkpoint 零错误/警告。红灯：缺少策略类及 eligibility；转绿日志 `/tmp/C-SWITCH-20261228-u-green.log`。下一步：按本地请求代次与回退设置移植 dev1，在 5561 做受控验证。

## 决策与实施顺序
1. 不改：5561 20:10:21.896 至 20:10:36.907 两个 HLS 列表耗时 8622 + 6235 ms，首段启动后仅 31 ms 即报错；再次使用同一 Exo 硬解 4467 ms 首帧。
2. 原样保留上游：`Constant.TIMEOUT_PLAY` 固定 15 秒、`PlayerManager.onPlaybackTimeout` 直接报错；dev1 原 `PlayerManager.java:10663` 手动切换分支还会跳过常规回退。全局加时只会拖慢无响应请求。
3. 采用 WebHTV 适配：仅当前网络点播切核生效；按 Media3 的非空列表和首段事件给有限宽限，无进展不加时；超时后复用刷新取址，不写设置，不重新武装，后续沿用已有策略。
- 接口证据：[Media3 AnalyticsListener](https://developer.android.com/reference/androidx/media3/exoplayer/analytics/AnalyticsListener#onLoadCompleted(androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,androidx.media3.exoplayer.source.LoadEventInfo,androidx.media3.exoplayer.source.MediaLoadData))；本地 `ExoPlayerEngine.getPlayer`、`PlayerManager.switchPlayer`、`VideoActivity.onRefresh`。不变更二进制、依赖或外部 API。
- 每仓独立本地提交、注释标签；回滚用对应提交的 git revert，先 dev1 后上游。
