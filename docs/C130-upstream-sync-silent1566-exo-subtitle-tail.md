# C130 · 同步 Silent1566 的 Exo 字幕接管与片尾修复

## Recovery anchor

- 目标是将 webhtv/webhtv:Silent1566 的 [PR #159](https://github.com/webhtv/webhtv/pull/159) 及其前置 CI 提交合入 dev2。2026-12-02 12:04 +08:00 确认分支头为 `3de1258fcbe55e7a5531884cfa77d6e80a022d62`。
- 本地基线和回滚锚点为 `8301dcf1ac3a29f0fd557ed2045eea0e19928184`（C129），共同祖先为 `842beb951a4b4d0aeee1d24833eb34dff8971e7a`。初始 tracked 和 untracked 路径均干净，原有恢复标签及忽略的诊断文件保留。
- 用户于本轮明确要求「合入最新改动」。`upstream` 车道限定为共同祖先至目标的 53 个路径、本记录与主索引，共 55 路径。预演确认 Gradle、双端播放页和媒体源工厂各一处冲突。
- 2026-12-02 13:12 +08:00。Lead已读取最终源码补丁和原始设备结果：8个上游提交、53个路径已完成三方合并，93项宿主与14项独立设备回归通过。Media3重包一致，四处冲突和恢复测试前提差异均闭合，U=0。原始日志与最终测试哈希保留如下；唯一下一步：最后的checkpoint核验后，task_guard finish原子本地合并提交与annotated恢复标签。

## 上游提交台账

| 完整提交 | 用途与处置 |
| --- | --- |
| `d22a709547f78ba3d8fdf5dfdd0cb7cbf3e29239` | 合入。Robolectric 4.16 从电视端测试作用域移到共享单元测试作用域。 |
| `6fa1b117107b1bbcc4aa72b1c6099f8c6c0c89ee` | 合入。允许带字幕媒体进入 Exo 原生预载，并隔离每个媒体源的字幕 cue 与 ASS 字体生命周期。 |
| `86ccac92aa981c02518dba42c69fd81d1be56c26` | 合入。业务接管允许字幕轨，应用逻辑进度受已知有效时长约束，seek 确认继续使用原始播放器值。 |
| `f62b04aade34129633f38d647778ca5df4621177` | 合入。两端收到有效 READY 后恢复周期调度。 |
| `327045d3b920a1d3d672020933e52eecdd008f49` | 合入。限制有已准备后继的有限跨窗 VOD 播放尾部的备用时钟，避免给后继留下时钟偏移。 |
| `1081a80a5478c6a14b84b00cf1a5d0a2716aa942` | 合入。仅对当期有有效且持续的视频读取进展、后继已就绪的片尾延后 not-ending 判断。 |
| `5f2b8ff50124bd099799ebdae1c71f54e0cbbe83` | 合入上游宿主、设备及恢复记录。 |
| `3de1258fcbe55e7a5531884cfa77d6e80a022d62` | PR #159 合并节点，作为本次合并的第二父。 |

## 证据与集成选择

- A 级，2026-12-02。冻结目标的 `ExoPlayerEngine.appendVodPlaylistItem`、`VodEpisodeQueue.hasSupportedSuccessorVideo`、`MediaSourceFactory.createMediaSource`、`ExoAssSession` 和上游 AndroidTest 源码表明，字幕准入扩大与 cue/附件 owner 切换缺一不可。测试覆盖字幕开启、关闭、内嵌 ASS 附件与撤队重入。来源为 PR #159 与目标树 `docs/E-SP8-exo-short-drama-queue.md` §字幕及业务接管。
- A 级，2026-12-02。[Media3 发布说明](https://developer.android.com/jetpack/androidx/releases/media3) 说明超过申报时长且 READY 不结束的一分钟保护。锁定的 [FongMi Media3 源码](https://github.com/fish2018/webhtv/tree/e3e922d5c01bc0b564849940fe589daf37360d15)、上游两支 Java patch 和 `ExoClockHandoffDeviceTest` 给出本次适用条件。选中 renderer 时钟、直播、广告、期限内无读取进度继续按各自合同处理。
- B 级，2026-12-02。[上游的非等长轨道记录](https://github.com/google/ExoPlayer/issues/1874) 支持检查各轨读完与播放结束的独立条件。当前同源晚入队设备证据取自目标记录 line 373（5556，木偶站 vod=8147，AUTO 0 ms，最终 17091 ms，后继画面提交计数继续增长）。历史 issue 不用于归因本次解码器行为。论文及通用跑分对本次具体 API、状态机与产物验证无决定作用。
- A 级，2026-12-02。本地 `8301dcf1ac` 与共同祖先比较，两个 Media3 AAR 的旧 blob 相同，锁另含 `nextlib-av3a-diag.patch`。`C129VodIntegrationContractTest`、`C129StartupAdblockFactoryTest` 和 `C129VodHistoryHandoffTest` 覆盖本地守卫。Media3 Maven 坐标、来源 commit 和本地 ABI 固定，验收时核对打包内容。
- 不合入会保留字幕拒绝和片尾缺口。原样选择上游冲突侧会丢掉本地 HLS 去广、专用媒体源、播放请求门闩和错误及 seek UI 保护。采用三方合并，在现有各媒体源分支统一绑定 ASS 生命周期，并在有效 READY 恢复时钟回调。共享 Robolectric 保留一次 JUnit 声明。共同的 Media3 变更按 common 与 exoplayer 整组接入，包括 AAR、sources、Gradle module、校验文件、补丁顺序与锁。

## 验收与回滚

- 锁中两个新补丁和两个 Media3 模块与随附哈希一致。按锁验证来源和重打包产物，检查 JNI 文件和其他模块的净差。
- 验证双端 Java、相关宿主回归及可运行的隔离设备用例。单独记录真实站源和标准安装包的覆盖边界。
- 合并前基线为上述 C129，完成后以 `git revert -m 1 <merge-commit>` 原子回滚 App 与依赖。真实提交／标签由 `task_guard.sh finish` 输出定位。

## 集成与宿主验证

- Gradle 合并采用共享 Robolectric 4.16 和已有的一处 JUnit 声明。双端 READY 恢复时钟回调，电视播放请求门闩以及手机错误处理和 seek UI 条件同时生效。媒体源各路径统一绑定 ASS 生命周期，本地媒体源配置、HLS 去广、续播与分集进度保护一并保留。
- `app/build/c130-integration/host-gradle.log` 与对应退出码记录了 9m17s 的成功构建。Mobile ARM64 单测 29 项，Leanback ARM64 单测 64 项，各组均无失败、错误或跳过。Mobile ARM64 AndroidTest Java 编译通过。
- `artifact-digests.json` 与 `repack-comparison.txt` 记录两份补丁、锁、Gradle 模块元数据及 32 个 digest sidecar 的核对。本机按 `build_media3_predecessor_eos.py` 重包得到与来件 SHA-256 一致的两个 AAR、两个 sources JAR 和两份 module 元数据。Windows 检出 CRLF 的补丁和文本元数据以 Git 暂存区的 LF 原始字节核对。Media3 Maven 坐标及来源提交保持原版本。

## 设备验证与范围内问题闭合

- 5556 独立包 `com.silent.android.webhtv.c130proof`，正式包和 5560 原现场未安装、未修改。按 output-metadata 核实包名、instrumentation target 和签名，app SHA256 `a8bde6ff92149088a56a1b22a78ffb02f13c6ce0deb1b2af62de0995e6ebdee8`、test `09dd8c8f64178144c243ee9dbaf4230ca8da81707c18b0d4a31bf01066b368ea`。第一次安装脚本APK路径错误在执行安装前失败，改以真实产物路径运行，无构建重试。
- 一次 14 项回归实际执行 98.324s；13 项通过、`realExoPageResumesPreloadAfterErrorRecovery` 在「同条目 prepare/play 恢复」前置等待失败。退出码需同时检查 instrumentation 正文，ADB 进程 exit0 不是用例成功。完整 device-instrumentation.log 与 device-failure-logcat.txt 已保全。
- 本地 mobile onError 与 TV onError 均为已有的强制 kernel 引擎重建；错误控件绑定 onReset 后重新取址，不等同上游保留同一引擎后直接 onPlay。失败时 local log 有 spec=null / owner=false。需要核实后以实际业务重试验证，不降低正常字幕/预载/时钟断言，不删除本地失败隔离 safeguard。已派 c130-review run1/3 只读复核本地契约和测试假设。

## 恢复用例适配决定

- 独立只读审查认定4处冲突处理保留两侧意图；当前局部失败不属于字幕准入或Media3补丁不完整。mobile错误回调已有强制重建，PlaySpec为空，反射私有onPlay绕开了空播放器感知的真实retry/play按钮。保持生产行为不变，按本地实际调用适配测试。
- click-only测试可能被onPrepare/onTracksChanged的旧时钟setter掩盖，因此要求重新捕获并挂载native观察者，明确在恢复后的同一Player做清空clock+stop/prepare/READY周期，保留initTrack及归属；assert advancingHistory/one-next-resolve/nativeAUTO/successorcues-frame继续有效。不手动调用tick，不删除断言。
- 委派 c130-review 已按run1/3完成唯一AndroidTest文件适配（+106/-29，未改生产/stage）；使用可见errorRetry按钮、接管新native Player观察者，并在同一Player进行独立idle/prepare/READY周期；加入委托callback计数避免onPrepare/onTracksChanged掩盖READY时钟回调，finally恢复代理，保留字幕、队列/帧/Historical进度断言。APK构建pwsh-0ffb6f3842224015运行中，尚无测试结论。原本地生产复合SHA256 7FB3625013EB42764D5DB59537246AEA8CFF303E499F854084237D017ACCF5D5，installed proof APK SHA256 A8BDE6FF92149088A56A1B22A78FFB02F13C6CE0DEB1B2AF62DE0995E6EBDEE8，runner target匹配。唯一下一步：等待该包完成再只运行恢复用例，逐项读入以上约束并验收。

- 适配验证进展：一次适配包已完成真实重试、callback计数0/0、READY与history、解析一次和后继字节/帧/字幕，但使用最初marker的负向日志断言含旧会话拒绝而失败，未记作通过。当前测试仍保留该负向断言，marker移至恢复后URI确认阶段。另一次控制器STOP验证失败，源码确认该command为stopAndClear，不能复用同条目；已切换保留spec的PlayerManager.stop再prepare/play。这两次失败均分类并保留原输出；唯一下一步为带恢复区间诊断的定向回归，成功后停止额外检查并Lead收口。

## 最终Lead验收与交付决定

- Lead实际读取目标与最终AndroidTest的完整差异及其checkRecoveredReadyClock辅助方法：仅按本地已存在的errorRetry入口适配，不删除生产错误引擎隔离；恢复后重新绑定native监听，不使用旧Player。清空实际页面Clock callback，PlayerManager.stop保留spec后等待native/controller双IDLE，再真实controller.prepare/play；onPrepare=0、onTracksChanged=0且历史fresh timestamp递增，证明READY setter独立生效。
- 最终adapter-ordered-device.log有完整顺序：13:07:11.177 retry_click、11.179旧scope拒绝、11.942恢复URI后的新marker；恢复区间保留fallback否决断言，随后13:07:34.202 queue_draft_ready、34.683 queued、40.402 source_committed、40.433 native_transition engine=exo，解析次数1，后继字节、实际帧/字幕、history和同一Player接管全部断言通过。旧会话拒绝不混入恢复后的日志窗口。
- AndroidJUnitRunner原始结果OK (1 test)，34.068s，test STATUS_CODE=0、INSTRUMENTATION_CODE=-1、ADB exit0。外层脚本首版对OK括号的匹配错误造成exit1，修正为保存原文literal匹配验证exit0；未为匹配错误重复运行成功设备用例。原14项中13通过+该项定向通过，共14个不同设备回归；最终未重跑其余13项。
- AndroidTest文件SHA256为2545c87085e264fe2071875b39f980d1408f7405cf2054f1389196a8602e515d，staged blob f368fddb385a6e2d619a5837d747c400cee9bd96；相对上游仅test-only +138/-30。生产12路径复合哈希保持7fb3625013eb42764d5db59537246aea8cff303e499f854084237d017accf5d5。proof app SHA256保持a8bde6ff92149088a56a1b22a78ffb02f13c6ce0deb1b2af62de0995e6ebdee8；最终test APK SHA256 e120edeb9e0807852889bf3dff35f1b07c03fc6e3f99eb259ce6be05e162f08d；包名/runner/target/证书已验证，签名digest 95e4b2e7043f82a052bebfe1bd44a4a6df3eb383f2d01688144d60e27cff7e4d。
- 已发现风险全部有处理结果：四处冲突以本地媒体工厂/concat/去广和请求/错误/seek合同并入ASS生命周期和READY时钟；测试原重播前提、controller STOP清媒体前提均查实并改为真实业务路径；负向诊断窗口保留但不包含旧会话；外层成功匹配错误只核对原输出。测试不是反射onPlay强行假播、无假tick/降低watchdog/截断视频EOS。
- 本地已继承的ASS释放后dead-handler警告经与父提交源码对照为既有detach/schedule/quit序列，非当前合并新增或此次empty-player失败原因，代码未纳入扩修；不将该既有生命周期边界宣称已修。测试辅助对象finally恢复callback，仅本次独立proof包受到安装/运行影响。
- 校验阶段最初按Windows检出CRLF文本计算patch/module摘要产生差异；查实后使用Git暂存LF原始字节核对，两补丁、两个AAR/sources/module、32sidecar及本地AV3A lock全部匹配。两AAR重打包结果与上游字节一致；本轮没有修改native、nextlib库或全局Git换行设置。
- 最终生产/测试与验收内容稳定，无源码冲突标记/未解决项；主任务记录55路径含上游53及两文档，不stage或丢弃其他文件。Lead独立acceptance记录app/build/c130-integration/lead-acceptance.json。交付只完成本地dev2真实双父merge commit与立即annotated recovery tag，实际坐标以task_guard finish输出为准，不为回填坐标新增文档提交。
- 验证边界：本轮93host与14device定向验证，实际设备5556独立包；没有本地重放用户原木偶站完整剧情、全ABI/native重建、全量测试或性能评测，不用上游实源记录冒充本地结果。5560应用和正式包未更新；本轮没有推送、PR或发布。回滚git revert -m 1 <本次merge commit>，同时撤App与Media3产物。

- 最终checkpoint严格模式返回0error/1warning：受保护依赖产物在本任务中发生预期变更。Lead已核对警告恰为2个Media3 AAR、2个新增Java patch和media-lock，共5/5，均在初始55path scope内；无native/其他依赖变化，先前AAR重包/locks/sidecars验证仍成立。按upstream实施场景运行默认checkpoint（0error，保留该已核实warning），不把strict警告视为文件安全通过、不改脚本或放宽断言。最终task_guard仍独立强制声明范围/branch/HEAD/脏文件/staged安全。
