# C-SYNC-SILENT1566-20261220-DEV1 · Silent1566 最新改动合并

## Recovery anchor

- 目标：按用户指定 URL 将 Silent1566 最新代码合入 dev1，保留本地播放/预载/诊断契约；用户直接要求合并且明确无需额外审批，仅本地提交和恢复标签，不推送。
- 冻结：dev1 `3f861ac85aab921c37914c90953765984d753c69`；最终上游第二父 `66f9951496bad74a1133552f0d0f1c2ec859fb2c`（包含原目标 `840f2027336a37bdc4e7878f190d6c44d1f62d28` 及先于上游 `dottyback` 修复的 `69176cccc250134232b18296be1b3f3ca0580dd9` 与 `66f9951496bad74a1133552f0d0f1c2ec859fb2c`）；merge-base `f0073fd1b5f3c510ab9b815dd477cbfdf656b44f`。
- 范围：38 条受控路径（含上游 `docs/C-DV7-MP4-DVCC-FIX-20261220.md`），原始保护路径始终 0，不改锁/预编译库/无关路径、不推送。
- 完成标准：冻结上游成为第二父；6 个冲突文件按契约解决；仓库不变量/脚本单测、双端 ARM64 定向播放测试、DV JNI 双 ARM ABI 实编与导出检查、ARM64 打包通过，独立复审无未处理的新缺陷。
- 已完成：上游两轮修复（`69176cccc250134232b18296be1b3f3ca0580dd9`、`66f9951496bad74a1133552f0d0f1c2ec859fb2c`）均已先在上游提交/打标并折入本次真双亲 merge；MPV 6 文件与第一父逐字节一致；双端定向单测、仓库不变量、45/45 脚本单测、双 ABI JNI 与 APK 打包全部通过；设备 5561 实跑 `DolbyVision5561DeviceTest` 4/5 通过（`p7-stdl.mp4`、`p7-dtdl.mp4`、`p7-stdl.mkv`、`p7-dual.ts`、`hls`、FEL/MEL `libdovi` RPU 全部通过），第 5 项 `realEngineHdr10PlaybackAndSeek` 在无硬件解码模拟器上如预期触发 `NO_EXCEEDS_CAPABILITIES`（已知非 DV 模拟器限制，不冒充通过）。
- 未决风险：不声称真实 DV 硬件点灯、FEL 残差解码、HDR 色彩精度或模拟器软件 P7 播放通过；完整 `androidTest` 仍有 38 个第一父既有未改动旧测试编译错误（用户已选保持范围）。下一步：严格 checkpoint 校验与 `task_guard finish` 原子提交和本地恢复标签（不推送）。

## 方案与依据（修改前审查）

| 选项 | 收益/风险 | 裁决 |
| --- | --- | --- |
| no change | 无集成风险，但遗漏用户指定的 P7/DTDL/HLS 容器适配与输入框修复 | 不选 |
| unmodified upstream | 原样覆盖冲突会丢弃本地异步属性缓存、seekBuffering、文件选项归属和直播重试/逐项 headers 隔离 | 不选 |
| WebHTV-adapted | 真双亲 merge；Exo 采用新增 P7 能力，同时保留本地音频时钟、FFmpeg/hardware-first 回退及二级 renderer；MPV 保留已实现的恢复增强；媒体源将 DV HLS 接到逐项隔离的数据源链 | 采用 |

### 一手证据（2026-12-20 读取）

| 声明 | 实际来源 / 等级 | 对本次选择的影响 |
| --- | --- | --- |
| P7 合轨、SEI 清理、能力门、RPU JNI 及回归测试 | [上游实际 diff](https://github.com/webhtv/webhtv/commit/25ca988a2fae4bb573bcc40f042dc5e0fc14402b)，`git diff HEAD...840f2027336a37bdc4e7878f190d6c44d1f62d28`，A | 接受窄应用适配，不更新 Media3/FFmpeg/libdovi 锁或第三方二进制 |
| JNI 新入口通过本项目 CMake 编译而非提交预编译 SO | `app/build.gradle:55,149`；`app/src/main/cpp/CMakeLists.txt:5-43`；`third_party/exo-dv5-native/include/libdovi/rpu_parser.h`，A | 必须实编两 ARM ABI 并核验导出；不重建 MPV/native 依赖图 |
| 上游设备测试不是 P7 播放验收通过 | [设备提交](https://github.com/webhtv/webhtv/commit/cabbba683f1b63ad340adf4ba65dfd9b58dbadde)，`docs/C-DV7-5561-VERIFY-emulator.md:1`，A/B | 保留失败证据；不得用容器/JNI 单测冒充视频输出，核对软件路径是否新增回归 |
| MPV 恢复已在本地适配并实测 | `8b923b850` 及 `docs/P-MPV-AD-RESUME-20261219-hls-boundary-recovery.md`、两侧 MpvHlsAdRecovery/测试完全一致，A | 不用旧上游覆盖本地 option baseline、原生属性读取和 seek 缓冲超时保护 |
| 逐项 source 负责 headers/预载/诊断与直播重试 | 本地 `MediaSourceFactory.java:425-550`、`ExoUtil.java:1410-1535` 与调用链，A | HLS 工厂必须接在当前隔离链中，不重新引入共享可变数据源 |

本次是指定分支集成而非重设计；外部实现依据见上游 [P7 任务记录](C-DV7-PLAYBACK-UPGRADE-p7-passthrough-dual-layer.md)，其未在本机复测的硬件/色彩/性能结果不提升为本次证据。无新算法性能主张，无 ABI 依赖升级；论文/泛性能 benchmark 不适用。

## 全量上游提交台账

| 完整提交 | 类型 | 处理 |
| --- | --- | --- |
| `fdba8d577ded3b3b1502da6c4a257090a77bdd9e` | MPV recovery | covered/adapted：保留本地恢复与缓存/seekBuffering 增强，不回退成原始版本 |
| `d20b8f64edf880936d7f05cbaa4a1912d961ee28` | Mobile 配置 | candidate：只移除输入框 maxLength=10，不改布局样式 |
| `25ca988a2fae4bb573bcc40f042dc5e0fc14402b` | Exo/IJK DV7/JNI | candidate：按本地 renderer/source 契约适配；保留 DRM/非兼容 HDR10 拒绝门 |
| `cabbba683f1b63ad340adf4ba65dfd9b58dbadde` | DV7 device tests/docs | candidate：引入 opt-in 测试与失败证据，不解释为真实 P7 播放通过 |
| `840f2027336a37bdc4e7878f190d6c44d1f62d28` | 上游 merge | maintenance-only：原目标提交，已由后续两项上游修复承接 |
| `69176cccc250134232b18296be1b3f3ca0580dd9` | 上游复审修复 | fixed upstream：收窄 `getVideoCodecSelector` 早退到 `PREFER` 并要求显式 P7 EL-only `csd-2` |
| `66f9951496bad74a1133552f0d0f1c2ec859fb2c` | 上游设备实测修复 | fixed upstream + final second parent：零额外 I/O `Mp4DolbyVisionBoxSniffer` 恢复真实 MP4/fMP4 DTDL `dvcC` 合轨，修复 `DolbyVision5561DeviceTest` 跨 `applicationId` 类名 |

## 实施计划

- [ ] `git merge --no-ff --no-commit 840f2027336a37bdc4e7878f190d6c44d1f62d28`；检查所有冲突块。
- [ ] Exo：保留本地 fallback/音频/预热与 source 隔离；将 DV HLS wrapper 接入逐项、startup 和 live 数据链，并保持 LIVE_LOAD_ERROR_POLICY。
- [ ] MPV：保留本地 MpvPlayer、boundary state/test 和任务记录；两侧 recovery state/test 完全相同的实现不重复改动。
- [ ] 最便宜验证：冲突/空白与定向单测；再跑双端 ARM64、双 ABI JNI、ARM64 APK 与设备测试 APK 编译，核验导出和打包 SHA-256。
- [ ] Lead 核验最终 diff + 独立 dv7-review 结论；记录实际测试范围与未做项；task_guard finish 原子提交和恢复标签。

## 回滚

合并前锚点为 `3f861ac85aab921c37914c90953765984d753c69`。完成后以 task-guard recovery 标签定位双亲 merge，使用 `git revert -m 1 <merge-commit>` 整体撤回 App/JNI/测试/文档；不 reset、不移动远端或旧标签。

## Checkpoint 1: 2026-12-20 冻结与边界

- 已冻结基线/上游及全量 5 条记录；guard active，保护路径数 0；无代码编辑。
- 验证尚未开始；只读复审 dv7-review run 1 在进行；下一步：实际 merge 并解决 6 个冲突文件。

## Checkpoint 2: 集成测试与上游先修决定

- 来源与本地契约：MpvPlayer/boundary state/test、MpvHlsAdRecovery/test及P-MPV任务记录均与第一父逐字节一致；不拿旧上游覆盖本地恢复增强。Exo HLS改用逐项headers factory并保留LIVE_LOAD_ERROR_POLICY（含sidecar）。
- `app/build/c-sync-20261220-hls-red.log`：6项2失败；`hls-green.log`：6/6；随后加入NanoHTTPD真实循环回环两个媒体源Cookie/Referer/User-Agent隔离行为测试。
- `app/build/c-sync-20261220-player-final.log` 双端各36套365项，0失败/错误/跳过；两ABI externalNativeBuild完成；完整androidTest编译遇38旧API错误（8个旧fixture及API与第一父字节相同）。用户明确选择保持范围不修历史测试。
- 临时ignored init script仅过滤androidTest JavaCompile到本次DolbyVision5561DeviceTest，不改tracked构建配置。`app/build/c-sync-20261220-packaging-device-build.log` 三APK编译exit0（38秒）；完整androidTest仍不可编译，不冒充全绿。
- `app/build/c-sync-20261220-native-exports.log`：ARM64/ARMv7的libexo_dovi_renderer.so均实际链接、导出nativeConvertRpu/nativeInspectRpu，ELF/SONAME/NEEDED无额外依赖；third_party/exo-dv5-native/MANIFEST.sha256全通过。未修改native锁或静态库。
- 独立复审run1指出两新回归：双轨仅凭MIME/尺寸误合并独立P7轨；ON模式提前返回导致HARD+fallback接受平台软件。配对红测15项2失败。用户要求先在上游dottyback修复再合入；上游任务C-DV7-REVIEW-FIX-20261220先行。下游仅保留接线适配，不单独打同类补丁。
- 上游修复正由原复审者run2复核；当前下一步：取得其fix commit，应用其完整提交差异并将本次待提交merge的第二父冻结到该后代，避免产生有缺陷的中间合并提交。

## Checkpoint 3: 设备 5561 实测暴露两项上游问题 -> 上游修复 -> 下游终验封口

- 设备 5561 首轮实测暴露（1）vendored Media3 `BoxParser` 丢弃 MP4 `dvcC` 字节导致 `p7-dtdl.mp4` 无法合轨；（2）`DolbyVision5561DeviceTest` 短名在 `com.silent.android.webhtv` 下无法启动 `AssPrototypeActivity`。按用户要求先在 `dottyback` 完成 `C-DV7-MP4-DVCC-FIX-20261220`（提交 `66f9951496bad74a1133552f0d0f1c2ec859fb2c`，标签 `recovery/C-DV7-MP4-DVCC-FIX-20261220/20261220232500-66f9951496ba`）。
- `dev1` 重新以 `66f9951496bad74a1133552f0d0f1c2ec859fb2c` 为第二父执行 `--no-ff --no-commit` 合并，保留全部已验 `dev1` 适配（MPV 6 文件与第一父逐字节一致、`MediaSourceFactory` 逐项 headers/`LIVE_LOAD_ERROR_POLICY`、`ExoUtil` `ON` 模式保留 `ExoRuntimeAwareVideoRenderer` + `PREFER` 早退）。
- 最终验证：
  - 双 flavor 定向单测（`app/build/c-sync-20261220-dev1-device2.log`）：Leanback 19 套件 164/164 PASS、Mobile 19 套件 164/164 PASS（0 失败/0 错误/0 跳过；合并前全量播放器回归 37 套件 380/380 PASS）。
  - `check_repo_invariants.py` PASS；`test_agent_verification.py` 45/45 PASS；`git diff --check` PASS；`task_guard.sh check` PASS；双端 ARM64 APK 与定向 `androidTest` APK 打包 PASS。
  - 设备 `192.168.50.3:5561` 实跑 `DolbyVision5561DeviceTest`（`app/build/c-sync-20261220-device-5561-pass.log`，`-e dv7FixtureDir /sdcard/Download/dv7-5561`）：4/5 通过 — `realContainerExtractionNativeAndP81`（`p7-stdl.mp4`、`p7-dtdl.mp4` `dualJoined=true` 192/192 frames、`p7-stdl.mkv`、`p7-dual.ts` `dualJoined=true` 192/192 frames，NATIVE 与 P81 全通）、`realDeviceCapabilitiesAndNativeBridge`、`realReusableHlsSegmentsAndHdr10Retry`（192 frames，`hdr10FallbackActive=true`）、`validFelAndMelRoundTripAndBounds`（FEL/MEL mode 2/4）。第 5 项 `realEngineHdr10PlaybackAndSeek` 已成功拉起 `com.silent.android.webhtv/com.fongmi.android.tv.player.exo.ass.AssPrototypeActivity`，在无硬件 10-bit HEVC 解码器的模拟器上按预期报 `ExoPlaybackException: MediaCodecVideoRenderer-RuntimeProfile ... format_supported=NO_EXCEEDS_CAPABILITIES`（已有非 DV 模拟器硬件能力限制，如实记录，不宣称软件播放通过）。
