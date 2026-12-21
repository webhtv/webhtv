# P-MPV-NEXT-RUNWAY-20261219 · MPV 下一集按可播时间准入

2026-12-19：用户指定与 Exo 相同的提前解析/预载条件，上游先修再合入 dev2。只修 App Java 的准入，不改播放器依赖、原生协议、开关或缓存容量。

基线（直接源码与实测）：webhtv/webhtv Silent1566 @ 89fe2ab51ce84bc5d02059f3d0d9285ac52bdf1f；Silent1566/webhtv dev2 @ 3c6e726d958affdbb9510dc6fe989aa3103d0a99。
- 不改 / 原样合入上游：两边的 `NextEpisodePolicy.evaluate` 与 `wantsResolveSoon` 都拒绝未缓到片尾的 MPV；同一 30.2 秒缓冲、1× 稳定样本回放，Exo RESOLVE，MPV WAIT / tail_not_confirmed。
- 只删策略判断不够：`NextEpisodePreload.tick` 的 foregroundAdmitted、`Job.runtimeRunway` 和 `PlaylistDraft` 的入队检查仍可能拒绝；直接把通过检查当成 fullTail 又会给普通缓冲传入 Long.MAX_VALUE。
- 采用既有 Exo 可播时间阈值：进入 ≥6 秒，维持 ≥3 秒，按倍速折算；片尾证据独立，串行本地代理仍需完整覆盖。保留首帧、暂停、广告、拖动、系统压力、实际播放时长和过期地址保护。`NextEpisodeResolution.canStartBy` 要求剩余播放时间加 3 秒不超过地址有效期，解析不代表已挂接原生队列。
- 验收：部分缓冲可解析、刷新和在有效窗口内预载，低缓冲能让路，完整短尾段仍可用。Mobile/Leanback 定向测试、仓库校验，合入后在 5555 检查实际解析与切集。
- 回退：分别在 dev2 对合并提交执行 `git revert -m 1`、在 Silent1566 对修复提交执行 `git revert`，均以各自任务恢复标签定位。

## 上游验收

- 改前：两项策略回归红灯，2× 速度下 12 秒媒体缓冲也被拒绝入队。改后同样的 30.2 秒样本 MPV / Exo 均为 RESOLVE，双倍速进入和维持边界通过。
- Mobile ARM64 109/109、Leanback ARM64 119/119（含 50ms 片尾容差、串行本地代理及已预热后继保留）。仓库不变量及 34 项治理测试通过。

## dev2 合并验收

- 合入 webhtv/webhtv@911d1d93a2c4b08b4ff2d15a9d2c00ca763ae801，保留 dev2 的注册代理校验和诊断节流；nativeBlock 展示可播时间判断，fullTail 仍是片尾证据。
- ARM64 Mobile 116/116、Leanback 127/127，仓库不变量、45 项治理测试及 Mobile Debug 构建通过。5555 安装包与构建 SHA-256 同为 `14b53f88256e09ec3ff8458aea10fcc87ee99f9ddc3ff595b5aa823f7f1eb5bc`。
- 5555《逐玉》21 → 22：11:51:39.392，positionMs=518408、bufferedMs=29440、fullTail=false 即 RESOLVE；拖到自动片尾之前，11:53:17.267 仍为 fullTail=false 即 REFRESH，耗时 8839ms。11:53:26.152 备妥，11:53:31.293 fallback_reuse_result，11:53:35.409 恢复播放。
- 该集有 152 秒自动片尾，`VideoActivity.updateNextEpisodePreload` 的 queueAllowed=false 保留原设计，跳过时只复用地址，至恢复播放仍有 4116ms；本次不把跳片头片尾改为从零开始的原生队列。
- 另用原样提取的 `NextEpisodeMediaSourceDeviceTest.protectedMpvQueueWarmsAndReusesItsSelectedHlsSegment` 和必要方法验证原生 HLS 分片预取、一次回源和同实例接管，1/1。已恢复旧测试 APK。常规全量 AndroidTest 仍受既有元数据用例和另一个旧 MpvPlayerEngine 构造调用的编译问题阻塞，未改无关测试。
