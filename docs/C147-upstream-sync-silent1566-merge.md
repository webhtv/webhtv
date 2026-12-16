# C147-upstream-sync-silent1566 · dev2 合并 Silent1566（2026-12-15）

## 检查点 2026-12-15 · Recovery anchor

- 用户要求合并 [webhtv/webhtv 的 Silent1566](https://github.com/webhtv/webhtv/tree/Silent1566) 最新改动。目标为本地 `dev2`，第一父 `afbcc468676e572a30515cbfe15f70abd05b970d`，共同祖先 `5c84181bf9fda3e4657e2151bf1e7d2f44a3a164`，第二父 `d5d9ce1215f1cd58ef4f83f05683c9f182ebeb6c`。8 个上游历史记录是 6 个普通提交和 2 个合并提交，并非 8 个新功能；19:50 重启恢复后核实 GitHub `origin/beta` 仍等于第一父，上游远端仍等于第二父。仅本地合并，不推送。
- 合并前工作树干净。守卫 `C147-upstream-sync-silent1566` 限定在 `app`、`docs`、`scripts`、`.codex`、`webhome-devkit` 和 `AGENTS.md`。使用完整任务 ID 与另一分支的 `C147-library-redesign` 区分。
- 验收要求为双父顺序正确，冲突和空白检查通过，仓库约束、脚本测试及双端 ARM64 定向测试通过。本次无依赖、JNI、二进制、锁或补丁变更。回退用 `git revert -m 1 <合并提交>`。
- 进度：10 个冲突文件全部解决，双端各 114 项定向测试通过，原始 beta 的 7 项额外音频测试失败已逐项复现；守卫和工作区保持安全，独立只读复审待结论。下一步验收复审结论并用守卫原子提交及创建恢复标签。

## 选择与证据

1. 保持现状会遗漏手动启用的解码预热、IJK 延迟输出绑定及不可变 headers 修复。
2. 直接覆盖冲突文件会移除 `dev2` 的 `PlaybackMediaSignalHub`、`PlaybackMediaClock`、直出倍速控制、FFmpeg 兜底优先级、`runWithProxy` 和用户配置的 `fallbackPlayback`。
3. 选择按调用链合并。Exo 在创建和重建时读取同一预热开关，保留 `effectiveLateDropThresholdUs()` 与音频路径。ASS 和双字幕包装转发二级渲染器。双端沿用既有设置主题，默认关闭预热，仅 Exo 开启下一集预载后显示。IJK 保留代理、诊断与用户回退策略，采用上游延迟 TextureView 绑定和独立首帧 6 秒阈值。已有 HLS、外挂字幕和自动档超时逻辑按等价实现保留。

依据（2026-12-15，直接源码）包括 [上游预热提交与测试](https://github.com/webhtv/webhtv/commit/933d0e6134118778294238845b75df4e2124888f)、[IJK 提交](https://github.com/webhtv/webhtv/commit/58a112df810c9fec3bbf19d0dc7f536fd9e0e7dc)、本地 `6fa2e1b6b750bafcd23f0605f9ba005ecc963c48` 和 [E-SP14](E-SP14-exo-next-episode-preload.md) 的原始适配记录。`third_party/maven` 内 Media3 `1.11.0-alpha01-fongmi` 的 `DefaultRenderersFactory.java` 第 290–309、939–985 行要求自定义主渲染器配套二级工厂，平台实现只匹配精确类型。此处按锁定版本与本地实现裁决。没有独立设备对照数据，双解码器资源压力、首帧时延和实际画面仍需设备验证。

## 共同祖先之后的全部上游提交

| 提交 | 处理 |
| --- | --- |
| `933d0e6134118778294238845b75df4e2124888f` | 适配 Exo 预热开关、重建检查、二级渲染与回归用例 |
| `8f0094c89adc10e66b9d3a4fd0ce5d97eedf14cc` | 保留上游合并历史，原调试日志基线已在本地 |
| `9656f2c9a0f80eac4f91663a20422ec4c685f57c` | 合入 PlaySpec headers 防御拷贝和测试 |
| `ec25040a085e560dbde38de13e2b20d09f58ba69` | 合入二级渲染转发检查 |
| `fd8761a5621cb4418990204ad9f6594605998330` | 合入 Gradle 多任务过滤检查 |
| `f16b0dc4ca58978f971cfa45bb4c96585bc66dfd` | 合入治理、镜像和 WebHome 校验，保留本地 Version Catalog 支持 |
| `58a112df810c9fec3bbf19d0dc7f536fd9e0e7dc` | 合并 IJK 输出与超时增量，保留既有 HLS、字幕、日志及回退 |
| `d5d9ce1215f1cd58ef4f83f05683c9f182ebeb6c` | 上游整合提交，作为本次合并第二父 |

## 验收与已处理的风险

- 双端 ARM64 Debug Java 编译通过。`app/build/c147-sync-android.log` 的电视端原始任务执行 17 类 / 122 项，其中 16 类 / 114 项合并相关测试全绿，另 1 类的 8 项中 7 项在未改动的 `ExoSpeedAudioRendererTest` 失败。原始失败日志保留，不将其记作全绿。
- 宿主重启时手机端 `app/build/c147-sync-mobile.log` 没有结果 XML 且进程已退出，保留该日志，只在 `app/build/c147-sync-mobile-resumed.log` 补跑原 16 类。退出码 0，16 类 / 114 项，0 失败、错误或跳过。两端合并相关合计 228 项。
- 两端定向类：`ExoDecoderPrewarmingTest`、`PreloadDefaultsPolicyTest`、`ExoPreparedVodAdvanceTest`、`NextEpisodeSkipPreloadTest`、`PlaybackLifecycleOwnershipTest`、`ExoFrameSchedulingPlayerSettingsTest`、`ExoFrameSchedulingRendererSettingsTest`、`IjkRuntimeProfileControllerTest`、`IjkSubtitleTrackTest`、`HlsPlaylistRewriterTest`、`HlsSegmentDecryptorTest`、`PlaySpecPlaybackTraceTest`、`KernelFallbackStateTest`、`ProxyPlaybackPolicyTest`、`PlaybackMediaAudioPipelineTest`、`CompatFfmpegVideoRendererSourceTest`。逐类 XML 核实每类有测试，均无失败、错误或跳过。
- 原始 beta 用 `git archive` 从第一父导出到忽略的 `app/build/c147-baseline-check.5boWEsdO`，不切换 dev2、不改源文件、不关闭断言。只运行 `ExoSpeedAudioRendererTest`，`app/build/c147-beta-audio.log` 同样 8 项 / 7 失败。与候选 XML 对比，7 项失败方法、消息和前四行堆栈完全相同：`android.os.Trace.beginSection` 在普通 JVM 未被模拟。对应 renderer、测试、`app/build.gradle` 和 `third_party` 相对 beta 无改动，故判为既有测试运行环境限制，不修复无关测试、不据此声称完整测试矩阵全绿。验证结束后保留逐字节相同的 `app/build/c147-beta-audio-result.xml` 和原始日志，删除本任务创建的 852 MB 临时快照。
- `python3 scripts/check_repo_invariants.py` 和 `bash .codex/scripts/check_governance.sh` 通过；`python3 -m unittest discover -s scripts/tests -p test_agent_verification.py -v` 31 项通过。`check_ui_tokens.py` 为 PASS，38 个对比度检查零失败；新增设置项沿用主题前景色，默认关闭且条件显示，本次为添加行而非改造已有视觉布局，无实机截图或首帧性能对照。
- 已有 HLS 解密、字幕与自动档策略按相同源码保留；`MpvHlsProxy` 和 `IjkMediaPlayer` 保留 beta 的本地日志、去广及 headers 保护；播放器构建保留音频时钟、直出和 FFmpeg 硬解优先；独立看门狗采用上游 6 秒阈值，回归精确检查 5999 ms 不超时和 6000 ms 超时。
- 上游 `pendingTextureView` 在切换到其他输出后可能残留；本次在每次输出设置与清除时重置，避免旧 TextureView 在 prepared 时重绑定。没有扩大到原生 Surface/JNI 或播放器架构改造。
- 50 个上游变更路径逐项对照，42 个路径相对 beta 有净差异，其余已等价或由本地兼容实现覆盖；没有额外源代码路径。此记录是额外的第 43 个交付文件。
- 独立只读复审 `playback-review`（任务边界 `app/src`，基线候选与复审路径见派发简报）：最终报告 `status: ready`，未发现合并可复现阻断。它独立确认 `ExoUtil.java:277–315,1040–1117` 保留旧构造入口、音频 sink 和 directPolicy，并只为 secondary video 启用预热；`ExoPlayerEngine.java:209–238,461–513` 与 `PlayerManager.java:6141–6151,7206–7211` 接线一致。它还核对 `IjkSimplePlayer.java:965–1062` 输出重绑/释放、`PlayerManager.java:4729–4778` 首帧用户回退、`retryLocalProxy` 本地代理恢复，以及 PlaySpec headers 定向用例。Lead 对复审范围内未列文件差异也独立完成核对。复审原尝试 1 次；宿主重启后发送续办消息，累计 2 次；未替换复审者、未编辑其只读边界。没有待解决的复审发现。

## 提交与回退

通过独立验收后执行 `bash .codex/scripts/task_guard.sh finish`，保存 `Task-Guard: C147-upstream-sync-silent1566`、验证证据与本地 `recovery/C147-upstream-sync-silent1566/*` 注释标签。双父第一父为原 beta、第二父为冻结上游。用该恢复标签定位完整合并提交；回退为单笔 `git revert -m 1`，不移动远端分支或已有标签。
