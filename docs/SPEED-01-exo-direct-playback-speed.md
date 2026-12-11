# SPEED-01 · EXO 压缩直通导致倍速完全失效

## 1. 现象

真机诊断包（用户导出，只读）：

`/run/user/1000/gvfs/smb-share:server=192.168.50.3,share=users/Maple/共享/webhtv-debug-log (3) (6).txt`

- `play.clock`：player 上报 `speed=5.0/3.0/2.5`，但 `positionMs` 每 5000 ms 墙钟只推进约 5000 ms（1.00×）。
  倍速完全没生效，0.5× 同样失效。
- `audio.output.configure`：`encoding=10`（AAC-LC，压缩而非 PCM）、`offload=false`、`tunneling=false`。
- `audio.candidates`：`support=2`，即 `AudioOutputProvider.FORMAT_SUPPORTED_DIRECTLY`，判定由
  `ExoCompressedAudioDirectPolicy` 的厂商压缩直通路径给出。
- 时序：`audio.processing stage=requested-parameters speed=5.0` 在 11:34:57.398，
  `audio.output.configure` 在 11:34:57.499 —— 输出配置时 sink 的 speed 已经是 5.0，
  所以在选择/配置阶段加门禁即可覆盖用户报告的场景。

## 2. 根因链

1. media3 的倍速只有两条实现路径：PCM 域的 `SonicAudioProcessor`，或
   `AudioOutput.setPlaybackParameters`（`AudioTrack.setPlaybackParams`）。
2. 后者由 `DefaultAudioSink.useAudioOutputPlaybackParams()` 决定，读
   `OutputConfig.usePlaybackParameters`；`ExoCompressedAudioDirectPolicy.java:323-324` 写的是
   `setUsePlaybackParameters(config.enablePlaybackParameters)`，该值来自
   `DefaultRenderersFactory.enableAudioOutputPlaybackParameters`，media3 默认 false，
   本仓库除 `ExoUtil.java:1060` 的转发外没有任何地方打开它。
3. 压缩直通输出不经过处理器链，于是 Sonic 分支对该输出等于什么都不做 → 速率恒为 1×。
4. media3 自带的兜底 `DefaultAudioSink.maybeDisableOffload()` 开头即 `if (!config.isOffload) return;`，
   而 `ExoCompressedAudioDirectPolicy.java:319` 显式 `setIsOffload(false)`，
   所以"要变速就退回 PCM"的保护永远不会触发。
5. 直通准入发生在**格式/输出选择与配置**阶段（`getFormatSupport` → `getOutputConfig` →
   `getAudioOutput`），此时策略对象并不知道播放速率，所以它照样给出直通配置。

结论：只要在非 1.0× 时不让这套策略认领压缩直通格式，media3 就会走解码器 + PCM，
倍速由 Sonic 真正实现；1.0× 仍走直通，保留 E11 的收益。

## 3. 改动点

| 文件 | 改动 |
| --- | --- |
| `app/.../exo/ExoCompressedAudioDirectPolicy.java` | 新增 `volatile float playbackSpeed = 1f`、`public void setPlaybackSpeed(float)`、`speedRequiresPcm()`；`getFormatSupport` 与 `getOutputConfig` 在既有 `audioPassthroughEnabled` 检查之后、直通准入判断之内加门禁：`Math.abs(speed-1f) > 0.001f` 时 `vendorDirectConfigs.remove(directKey)` 并 `logDecision(..., "vendor-direct-speed-requires-pcm")`，前者返回 `standard`，后者回落 `super.getOutputConfig(config)`。 |
| `app/.../engine/ExoPlayerEngine.java` | 新增 `public void setPlaybackSpeed(float)`，转发到已持有的 `compressedAudioDirectPolicy`。 |
| `app/.../PlayerManager.java` | `applyEffectiveSpeed` 在 `player.setPlaybackParameters(...)` **之前**调用新增的 `prepareExoAudioForSpeed`：先 `exo.setPlaybackSpeed(speed)`，再在 `isExo()` + 速率离开 1× + 上一步仍是 1× + 播放已 READY + `getAudioPlaybackDiagnostics().outputMode()` 仍是压缩输出（`PASSTHROUGH`/`COMPRESSED_DIRECT`）时，用 `speedChangeAudioRebuildInProgress` 一次性标志调用一次 `rebuildAudioPipeline()`，防止 `rebuildAudioPipeline` 内部 `setSpeed` 再触发重建。 |

不改动：`setEnableAudioOutputPlaybackParameters` 的取值（全仓仍为 false）、AC3/EAC3/DTS 的 offload 语义、
E11 的成功路径判定。

## 4. 验证

- `bash ./gradlew :app:testMobileArm64_v8aDebugUnitTest --tests "*ExoCompressedAudioDirectPolicySpeedTest" --console=plain`
  → `BUILD SUCCESSFUL in 1m 53s`；新增 6 例全部通过（`tests="6" failures="0" errors="0"`），
  覆盖：1.0× 仍返回 `FORMAT_SUPPORTED_DIRECTLY` 且仍是厂商直通配置；3.0× / 2.5× / 0.5× 返回不含直通的
  standard 结果并回落到 `super.getOutputConfig`；回到 1.0× 后重新可认领直通；1.0005× 在容差内不触发门禁；
  NaN 回落为 1.0×。
- 编译由同一条测试任务覆盖（`:app:compileMobileArm64_v8aDebugJavaWithJavac` / `...UnitTestJavaWithJavac` 均为该任务的依赖）。

## 5. 残余风险

- 1×→非 1× 的首次切换会触发一次 `rebuildAudioPipeline()`：表现为一次短暂重载（重新 prepare 并回到原位置）。
  非 1×→非 1× 的后续改速不再重建；1× 从不重建。
- 该重建依赖播放处于 `STATE_READY` 且诊断输出的 `OutputMode` 已经可见（`getAudioPlaybackDiagnostics()`
  需要当前播放会话的 trace 一致）。若此刻诊断仍为 `UNKNOWN`，本次不会重建，仅靠选择期门禁在下次
  输出配置生效。
- 回落 PCM 后，高码率多声道音轨（如 5.1 真 Dolby/DTS 的压缩帧）需要设备以 PCM 承载同样通道数；
  设备 PCM 通道/采样率能力不足时会出现下混或失败，此时由既有 PCM 失败/回退链路接管，
  不再享受 E11 直通收益。
- 回到 1.0× 时只重新打开直通准入，不会主动重建回直通输出；E11 收益在下一次输出配置/管线重建时恢复。

## 6. 回滚

`git revert <本任务提交 SHA>`（等价于还原上面三处改动 + 删除对应单测与本文档）。
恢复后行为立即回到"压缩直通 + 倍速无效"，与改动前一致。

## 7. 2026-11-28 续修：长按倍速导致视频黑屏

### 授权、基线与范围

- 用户提供 `webhtv-debug-log (40).txt` 并要求“请完善”；本次实施仅处理既有倍速切换，不升级播放器依赖、原生库或公共接口，不推送。继续既有 SPEED-01 文档，不另建任务文档。
- App 基线：`dev3` / `7e51445e5cac6cb453ceb51774d5d77cc3a201b0`；日志 APK revision：`bd54443af1156b1a22cc226e17aa7bb44dcab64e`。已核对两版本同一重建调用。guard ID：`SPEED-01-BLACKOUT`，lane：`quick-fix`，保护 276 个初始 dirty 路径（237 项简略 status），均不纳入提交。
- 允许生产路径：`PlayerManager.java`、`engine/ExoPlayerEngine.java`、`exo/ExoUtil.java`、`exo/ExoCompressedAudioDirectPolicy.java`、新增 `exo/ExoSpeedAudioRenderer.java`，如必要新增 `exo/ExoAudioSpeedTransition.java`。允许对应三个定向测试及本文/索引。其它播放器、设置、UI、二进制与锁文件保持。

### 根因及决策就绪的局部设计

- 日志 18:01:24.677（288 行）记录 `speed 1.000->3.000 rebuild=pcm`，24.692 视频 flush，24.803 视频 release。AAC 输出为 `vendor-direct`，非隧道；源码 `prepareExoAudioForSpeed` 调用 `rebuildAudioPipeline`，后者调用 `rebuildPlayer`。这是已知旧方案重载风险的实际复现，不是已证实的解码器故障。
- 不变合同：真实倍速/慢速、松手恢复、普通 1x 音频直通、现有字幕/音频处理/解码器选择与失败恢复。不得只遮黑屏、关闭直通、虚报倍速。
- 采用 App `MediaCodecAudioRenderer` 子类：通过 playback-thread 消息，在当前格式上请求现有 audio bypass drain/reinitialize；只重建音频输出，保留视频 renderer、媒体 period/sample queues 与 Surface。保留工厂的 codec adapter、硬件优先/诊断 selector、fallback 与 `ExoStartupAudioRenderer` 包装。
- 非 1x 时，策略撤销所有 encoded support（vendor direct、standard passthrough、offload），PCM 保持；不发送能力变化通知，不清理设备失败记忆。1x 恢复准入但不强制切回直通。
- 在 decoded PCM 配置边界重应用最新目标参数并回传 ready，再通过 Player 确認速率；序号/player identity 拒绝旧回调，快速松手即使 Player 当前仍是 1x 也要更新目标。DRM/decrypt-only 的音频复用通过现有 codec reinitialize 合同处理，不保存可变 FormatHolder 或不受管理的 DRM 引用。
- 本次无新隧道行为：reported case 为 `tunneling=false`；隧道是共享 A/V 合同，保留既有路径。无可用音频解码器时不得悄悄引入视频 seek/reload或假称PCM已就绪，沿既有失败保护处理。

### 证据与替代方案

访问日期均为 2026-11-28。此为有既有设计的局部 App 修复，不是上游候选移植；无上游提交导入。

| 证据 | 版本/位置与等级 | 支持结论、限制及决策影响 |
| --- | --- | --- |
| 用户日志 + App 源码 | 上述两 App revision；`PlayerManager:1694,2188`，A | 变速导致整播放器重建；日志不能证明屏幕像素或修复后表现。 |
| 已固定 Media3 源码及实际 AAR API | `e3e922d5c01bc0b564849940fe589daf37360d15`；`third_party/media-lock.json:105-108`；exoplayer sources SHA256 `4d158d63ab0a99688880d6acfdc73ed340f09fa9ac9dd1934fbaa0babfcad086`、AAR `47f90bd4fc52567738847ceb59c435ddeb6d35b987866d6899de87de3170bdf6`，A | `MediaCodecAudioRenderer:630-636`/`MediaCodecRenderer:1856-1861,2711-2728` 支持仅 audio bypass 排空再选 codec；Lead 已独立核对关键片段。 |
| 同一 Media3 的 capability/clock 合同 | `ExoPlayerImplInternal:860-861,2420-2422`；`DefaultAudioSink:1684-1690,1714-1724,944-973`；`DefaultRenderersFactory:647-665`，A | 能力通知显式 seek，不可采用；encoded/隧道不能假定 Sonic 生效；工厂 API 编译可达。 |
| 官方 API/维护者 issue 搜索 | `https://developer.android.com/reference/androidx/media3/exoplayer/audio/AudioOutputProvider.Listener`；`https://github.com/google/ExoPlayer/issues/10882` | 搜索定位了历史时钟覆盖风险，但页面桥接只提供 model extract/官方页面未返回所需正文，因此不作为独立事实证明；以固定本地源码和回归测试裁决。 |
| 成熟项目/论文/博客 | 本次不设计新算法、平台兼容策略或 native 性能优化，局部内部格式重宣告已有固定库实现；无适用论文/额外项目需要改变决策 | 不把搜索摘要或论坛经验当最佳实践结论；不声称CPU/功耗收益或全设备无回归。 |

| 方案 | 取舍 |
| --- | --- |
| 不改/沿用整播放器重建 | 倍速尝试可执行，但复现视频释放、片源重载；拒绝。 |
| 正常 capability 通知/track reselection | 标准库接口但会 seek，或同等 selection 不退出 bypass；拒绝。 |
| App 适配的 audio-only 格式重宣告 | 复用库排空/DRM/PCM流程，不动视频；采用，必须覆盖竞态与真实 renderer seam。 |
| 关闭直通或打开 vendor AudioTrack playback params | 改变正常播放/厂商兼容与功耗合同，或只隐藏速率失效；拒绝。 |

### 验收、执行与回滚

- 红灯先行：standard passthrough/offload 必须不能越过非1x PCM门禁；同格式已运行 bypass 必须真正退出，而非只测 policy/setter；快速 `1→3→1` 不能确认旧3x。
- 验收：报告非隧道 compressed AAC case 不调用 `rebuildAudioPipeline/startInternal/prepare/seek`；媒体与视频 lifecycle不由本次切换重置；PCM/FFmpeg普通改速及1x准入保持。
- 一次定向 Gradle测试覆盖策略、转换状态及 renderer接缝，并由同一任务编译 Mobile arm64；额外构建/设备验证仅在本次风险需要时执行。Windows JDK21可用、SDK `android-37.0` 已装，build-tools 缺新版可能需 SDK下载；模拟器不可证明 OnePlus厂商压缩输出。
- 子任务：只读 seam review run 1/3 已结束 ready，无编辑；同一 warm 子任务实现 run 1/3 已派发，生产/测试9路径独占，Lead 独立读最终 diff 并验证。代码提交/恢复标签由 Lead guard finish完成，不推送。
- 回滚：对本次最终原子提交执行 `git revert <commit>`；恢复标签 `recovery/SPEED-01-BLACKOUT/<timestamp>`。

### Lead 独立验收与本地闭环

- 实现：局部音频renderer接收带owner/generation的请求；真正重宣告当前音频格式并退出已运行bypass，DRM引用通过库引用计数管理；工厂保留adapter/selector/兜底/启动包装。非隧道变速不走整播放器重建，原隧道路径不在本次改动合同内。
- 实际代码审查已覆盖管理器/引擎/工厂/策略及两个新增生产类、真实renderer测试断言。`startInternal`/rebuild/release先撤销generation与listener；新的Player/媒体attempt拒绝旧callback。
- Lead独立重新运行 `javac @F:/temp/speed01-harness-20261128-1910/compile.args` 与 `java @F:/temp/speed01-harness-20261128-1910/green.args`：退出均0，JUnit **23/23**，耗时0.207s；输出分别 `F:/temp/speed01-lead-compile-20261128.log`、`F:/temp/speed01-lead-green-20261128.log`。所有9个允许生产/测试文件使用当前源码、Android37 API和实际固定Media3依赖编译。
- renderer边界证明：4个encoded字节排空、创建1个音频codec、配置1次PCM、原SampleStream/STARTED保持、无额外audio flush；快速释放只确认generation2/1x，首个输出前变速也配置PCM；缺解码器不改速/不排空，DRM引用释放/弱注册回收。另用实际Sonic验证3x输出帧数约1/3和1x不激活处理。该harness不包含实际video renderer/手机AudioTrack，因此不是屏幕像素、厂商硬件或全设备性能证明；视频隔离同时以本次调用链不seek/不重建/不动Surface裁决。
- 已发现并闭合：首输出前bypass可见性补状态回写+真实回归；owner-null测试捷径删除并测试foreign-owner拒绝；提示改用已有本地化资源；PCM确认改标记 `pcm-configured`，并按固定DefaultAudioSink pendingConfiguration优先于afterDrain参数应用的源码顺序证明旧encoded输出不能在确认后把目标再改成DEFAULT。旧音频缓冲仍可能按1x排空，未承诺无音频切换延迟。
- `git diff --check` 使用仓库默认EOL设置：退出0。首次检查错误强制 `core.autocrlf=false` 导致CRLF全文件伪报告；已改正确调用分类为检查环境/参数错误，没有全文件格式清理。
- 最终普通Gradle目标 `gradlew.bat :app:testMobileArm64_v8aDebugUnitTest --tests *ExoCompressedAudioDirectPolicySpeedTest --tests *ExoAudioSpeedTransitionTest --console=plain`：**BUILD SUCCESSFUL in 32s**，退出0；XML独立核对策略11 + 状态4 = **15测试，失败/错误/跳过均0**。日志 `F:/temp/speed01-gradle-review-final-20261128-1948.log`；同一任务覆盖Mobile arm64生产/测试Java编译。renderer的Android运行环境限制及独立23/23证据见上。
- 仅一次实现brief run1/3，最终冻结恰好9个生产/测试路径；Lead另负责本文与索引，共11个任务路径。所有已发现问题已交回原子任务修正，无新增unrouted defect。普通1x直接/offload能力与PCM/FFmpeg路径保持，不更新依赖/native，不变更UI样式。
- 本地闭环：以 `Task-Guard: SPEED-01-BLACKOUT` 的原子提交为最终源码状态，annotated tag模式 `recovery/SPEED-01-BLACKOUT/<timestamp>`；完整commit/tag及验证文本由 `.codex/task-state/current` 的finish记录和本地Git保存，不推送。回滚仅对此提交执行 `git revert`。

## 8. 2026-11-28 emulator-5558 可覆盖场景验证

本节为触摸空指针修复前的阶段记录。后续已在 `8631e0be9aa983e5cf22ba62b21643c264c155c9` 修复 `VerticalPageSwitcher`，并在5558通过真实长按3x/松手1x、快速长按/短按及设备回归5/5；最终触摸验证以 [FORK-3-vertical-page-switch.md](FORK-3-vertical-page-switch.md) 为准，不把下面的历史阻断当作当前未修复状态。电视版设备实播及厂商压缩直出场景仍未验证。

- 用户要求仅在5558验证可覆盖场景，本轮不修改生产/测试代码或扩大UI修复。Android9/API28、x86_64模拟器（ARM64应用翻译），`1920x1080`；重新构建Mobile64 Debug一次，`BUILD SUCCESSFUL in 2m41s`，安装后直接读取BuildConfig确认源码revision为`d72f02ba9ed5533c147d300e82be205871ac1895`。APK：`app/build/outputs/apk/mobileArm64_v8a/debug/app-mobile-arm64_v8a-debug.apk`。
- 输入：设备已有 `/sdcard/Movies/mov_bbb.mp4`（320x176、约10.026s）；实际Exo输出为PCM。保留原设置，不删除应用数据，不操作其它模拟器。
- **完整触摸手势：阻断/未通过。** 真实 `adb -s emulator-5558 shell input touchscreen swipe 380 220 380 220 1200` 在ACTION_DOWN触摸链路导致 `VerticalPageSwitcher.onTouchEvent:70` 对空View调用animate，栈接到`VideoActivity:1993`，发生于速度回调之前。合成MotionEvent也复现，最终以真实ADB输入与CustomActivityOnCrash完整栈裁决；不是只因合成器选择旧Activity。该类不在本次音频修复diff中。本轮只记录，不擅自修UI，也不将完整长按记为通过。日志：`F:/temp/speed01-5558-touch-crash.log`。
- 为继续用户明确要求的可验证部分，临时Frida观察器以实际resumed VideoActivity在main线程调用已有`onSpeedUp/onSpeedEnd`，不修改其实现/生产代码/音频能力或设置。只读观察Player时钟、真实视频renderer生命周期和片源重建调用。此为**回调/内核集成验证，不是完整触摸验证，也不是厂商直出能力模拟**。

| 可验证场景 | 墙钟/媒体推进 | 实测速率 | 结果 |
| --- | --- | --- | --- |
| PCM正常播放 | 682ms / 678ms | 0.994x | 通过 |
| onSpeedUp进入3x | 696ms / 2145ms | 3.082x | 通过，不仅检查速度标签 |
| onSpeedEnd后过渡结束 | 800ms / 784ms | 0.980x | 通过 |
| 50ms及200ms两次快速速度回调后 | 898ms / 901ms | 1.003x | 通过，最终1x |

- 最终采样均`STATE_READY`、`playing=true`、PCM，Player hash始终`87892556`。观察注册覆盖：`PlayerManager.rebuildAudioPipeline/rebuildPlayer`、`ExoPlayerEngine.startInternal`、`MediaCodecVideoRenderer.onPositionReset/onDisabled/onReset/onCodecReleased`；测量阶段计数均0。测量前/场景间显式seek作为fixture准备排除，不冒充seek验证。速度回调计数：普通1Up/1End，快速2Up/2End。
- 首次紧接松手的窗口曾测得约1.56x，证明已缓冲音频的速率过渡并非瞬时；将最终验证窗口移到缓冲过渡结束后才得到0.980x/1.003x。不声称零切速延迟或立即1x。
- 同视口、同片源、同主题的Before/During/After实际screencap均有画面；证据拼图`F:/temp/speed01-5558-evidence.png`，原图`F:/temp/speed01-5558-{before,during,after}.png`。三张采样帧不能证明每一帧都不黑；结合测量期间video生命周期0重置，只确认这条PCM回调路径未重建视频。
- 可复用记录：`F:/temp/speed01-5558-results.json`；时钟/计数`F:/temp/speed01-5558-settled-clock.log`及同名JS；画面捕获`F:/temp/speed01-5558-visual-final.log`。测试观察器的初始线程、Activity或Python运行环境问题已分类纠正，不计作App速度回归；真实触摸崩溃独立保留。
- **未覆盖**：OnePlus厂商AAC压缩直出转PCM、HDMI/AVR直通、offload、隧道、DRM硬件输出；模拟器实际从PCM起播，不得沿用此前harness结果冒充这些设备能力已通过。
- 收尾：恢复原速度1x/非repeat，结束本轮播放并返回原Launcher；只停止本轮127.0.0.1:27058观察器、移除5558对应forward和本轮设备截图，保留本地证据及固定版APK。不清除数据，不改变持久用户配置。本轮没有生产代码改动。

## Recovery anchor

- 目标：在保留真实倍速和1x直通的前提下，非隧道EXO音频切PCM不重建视频或重载片源。
- 状态：实现run1/3已冻结并由Lead独立验收；Gradle15/15、实际renderer/状态/策略harness23/23、Mobile arm64Java编译及真实diff检查通过；进入guard finish本地原子提交/tag，不推送。
- 当前文件：本任务9生产/测试文件 + 本文/索引；所有276初始dirty路径保护，依赖/native/其它播放器保持。
- 发现风险已闭合：首输出前状态、foreign-owner/过期回调、DRM释放、提示本地化与pendingPCM参数顺序；本地回归不冒充目标手机显示或音频硬件实测。
- 回滚锚点：基线`7e51445e5cac6cb453ceb51774d5d77cc3a201b0`；最终状态以本地`Task-Guard: SPEED-01-BLACKOUT`提交及`recovery/SPEED-01-BLACKOUT/<timestamp>`tag定位。
- 下一动作：在目标OnePlus手机安装含本次提交的构建，复测非隧道AAC长按/快速松手；观察无video release/seek/重prepare、真实position/wall-clock倍速与1x恢复。
