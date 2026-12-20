# C-DV7-PLAYBACK-UPGRADE：P7 直通、双轨双层合轨（DTDL→STDL）与多内核 Dolby Vision 播放能力升级

## Recovery anchor

- **目标**：参考成熟开源实现（`quietvoid/dovi_tool`、`FFmpeg libavcodec/bsf/dovi_split.c`、`androidx/media#3486`、`NuvioTV/Nexio`、`just-plus-player`、`Kodi PR #19099/#22546`、`CoreELEC/vlc-fel-android`），在不破坏现有 MPV FEL / Exo DV5 / 预热与编解码器单测契约的前提下，补齐 `dottyback` 的 Dolby Vision Profile 7 原生直通比特流卫生、双轨双层（DTDL）合轨、MP4/fMP4/MKV/TS/M2TS 与 HLS 覆盖、解码器能力防误选、复用静态 `libdovi.a` 的单 RPU JNI 转换与 FEL/MEL 识别、以及 IJK 双层轨识别与防误选增强层能力。
- **验收标准**：
  1. Exo 支持显式两轨 DTDL（`video/hevc` BL + `dvhe.07`/`dvh1.07` EL，排除加密/越界/多视频轨歧义）按 PTS（±2000us）配对并保持 BL 解码顺序合轨为 STDL P7（`UNSPEC63` 封装 EL、补齐 MP4 同步帧带外 EL 参数集、继承并更新 `csd-2` 标志、尾部归一化 `UNSPEC62` RPU 与 4-byte 起始码）、P7→P8.1 实时转换或 HDR10 基底层降级，队列有界（32 BL / 64 EL / 16 MiB），seek 清空、段尾/流尾安全收尾。
  2. 原生 P7 直通与 P8.1 路径统一解析完整 SEI（含 RBSP 去转义、扩展 type/size 与尾部校验，不误删非 HDR10+ 或畸形 SEI），仅剥离冲突的 HDR10+ ITU-T T.35 ST 2094-40 消息；规范化 `UNSPEC62` `nuh_layer_id` 并在 `UNSPEC62/63` 强制 4-byte Annex-B 起始码。
  3. 复用 `libexo_dovi_renderer.so` 已静态链接的 `third_party/exo-dv5-native/prebuilt/{arm64-v8a,armeabi-v7a}/libdovi.a` 提供有界（≤256 KiB）单 RPU JNI 转换（mode 2/4）与 `FEL/MEL` RPU 头检测，并在 API 24–25 或无原生桥时回退 `ExoplayerHdrUtils`（同时保留 `P8` 输出校验与混合 SEI 过滤）。
  4. Exo HLS（`HlsMediaSource`）接入 `DolbyVisionHlsExtractorFactory`，跳过打包音频与 SAMPLE-AES 加密片段，在可复用分片提取器中按段刷新队列，并在清单预检阶段隔离计划格式与真实转换态，同时保持外挂字幕/裁剪/广告场景不回归。
  5. 补齐 `androidx/media#3486` 防护（通过包覆 `MediaCodecSelector` 阻止非 P7 解码器在 `supportsFormat` 与 `getDecoderInfos` 中认领 P7、禁止非后向兼容的 IPT-PQ-c2 P7 误降级 HDR10），在手动与自动播放均经过 `ExoRuntimeAwareVideoRenderer`（保持无目标预热/缓存工厂的 stock 渲染器契约），且隐藏 DV8 硬解兜底严格限定为清流转换 P8.1 + DV 显示器 + 硬件解码器 + 合法尺寸/帧率/码率/等级上限。
  6. IJK 正确识别 `dvhe`/`dvh1`/`dolby` 轨，在显式选中低分辨率 P7 EL 轨或未指定轨时切回更高分辨率 HEVC BL，不猜测普通多轨 HEVC。
  7. 新增与关联回归单测、双 ABI NDK CMake 编译与符号核验、电视版 arm64-v8a Debug APK 打包及仓库不变量检查全部通过。
- **当前基线**：分支 `Silent1566`，基线提交 `fdba8d577ded3b3b1502da6c4a257090a77bdd9e`，task guard `C-DV7-PLAYBACK-UPGRADE`（`standard`），22 个受控路径（21 处代码/测试文件 + 本文档）。
- **关键文件与符号**：
  - 原生 JNI：`app/src/main/cpp/exo_dovi_renderer.cpp`（`nativeConvertRpu`、`nativeInspectRpu`）、`app/src/main/java/com/fongmi/android/tv/player/exo/ExoDv5Native.java`
  - 比特流与合轨：`DolbyVisionBitstream`、`DolbyVisionDualLayerJoiner`、`DolbyVisionP81ExtractorsFactory`、`DolbyVisionHlsExtractorFactory`、`MediaSourceFactory`
  - 能力与渲染路由：`DolbyVisionCapabilityPolicy`、`ExoRuntimeAwareVideoRenderer`、`ExoUtil`、`CodecCapabilityInspector`、`ExoDolbyVisionPlaybackState`、`ExoPlayerEngine`、`DolbyVisionFormatLabel`
  - IJK 选轨：`app/src/main/java/com/fongmi/android/tv/player/ijk/IjkSimplePlayer.java`
  - 测试：`DolbyVisionBitstreamTest`、`DolbyVisionCapabilityPolicyTest`、`DolbyVisionDualLayerJoinerTest`、`DolbyVisionP81ExtractorsFactoryTest`、`DolbyVisionFormatLabelTest`、`IjkDolbyVisionTrackSelectionTest`
- **已完成结果**：全部核心实现、双 ABI 原生库编译与符号检查、电视版 174 项回归、手机版 94 项定向测试、电视版 Debug APK 打包、以及仓库不变量与脚本单测均已通过（详见 §4）。
- **未验证修改**：无。
- **遗留风险与边界**：
  - 当前工作机仅连接 `LIO-AN00`（Android 9 / API 28，无 Dolby Vision 电视盒子/真机链路），未进行真实电视硬件 FEL 残差解码、杜比视界 TV EDID 点灯、真实双轨 MP4/M2TS/HLS 样片实机播放验证；本轮验证覆盖 JVM/Robolectric 字节级与容器级单测、双 ABI NDK 实编与 APK 集成。
  - Exo `PlayerEngine.VideoPlaybackDetails` 保持原有 9 字段契约不变；`dualLayerJoined` 与 `rpuElType` 保存在 `ExoDolbyVisionPlaybackState.Snapshot` 并在开启调试日志时由 `ExoPlayerEngine` 首帧通过 `DolbyVisionFormatLabel.codecText(...)` 输出，未改动播放器 OSD 展示字段，也不将封装/RPU 标记等同于硬件实际解码 FEL 残差。
- **唯一下一动作**：执行 `task_guard.sh check` 与 `task_guard.sh finish` 完成原子提交与本地恢复标签，并复核仓库状态。

## 1. 当前工作区基线审计（`dottyback` 实测）

当前工作区包含 **3 个播放内核**（`PlayerSetting.java:11-13`：`EXO = 0`、`IJK = 1`、`MPV = 2`，无独立 `SystemPlayerEngine`）：

| 模块 | 改造前基线（源码已核实） | 实测缺口 |
| --- | --- | --- |
| **Exo (`ExoPlayerEngine` / `DolbyVisionP81ExtractorsFactory`)** | 已有单轨 MKV `BlockAdditional` 补丁、单轨 P7 直通 / `ExoplayerHdrUtils 0.4.0` P8.1 / HDR10 回退，以及独立 Vulkan+`libplacebo`+`libdovi.a` 的 DV5 渲染器（`app/src/main/cpp/exo_dovi_renderer.cpp`） | 1) 无 DTDL（双轨 MP4 / 双 PID M2TS/TS）合轨；2) HLS 绕过 DV 提取器包装；3) 原生 P7 直通未剥离双 HDR 的 HDR10+ SEI、未强制 UNSPEC62/63 4-byte 起始码、未规范化非零 `nuh_layer_id`；4) `ExoplayerHdrUtils` 逐帧把整帧 AU 拷过 JNI 且未检出 FEL/MEL；5) 本地 Media3 `1.11.0-alpha01-fongmi` 缺 `androidx/media#3486` 防 P7 误选 P5 解码器与受控隐藏 DV8 硬解兜底 |
| **MPV (`MpvPlayerEngine`)** | 已有原生 P7、FFmpeg 9.0.1 `dovi_rpu` P8.1、`dovi_split` HDR10、以及 `libplacebo` FEL 双层重建 | 保持既有契约与测试不变 |
| **IJK (`IjkPlayerEngine` / `IjkSimplePlayer`)** | 锁定 `ShikinChen/ijkplayer-android` + FFmpeg 4.0（`libijkplayer.so` 仅支持 `video/hevc` 硬解，无 `video/dolby-vision`） | `sampleMimeType` 不识别 `dvhe`/`dvh1`/`dolby`；双轨双层源可能误选低分辨率 P7 EL 轨而非全分辨率 HEVC BL 轨 |

## 2. 方案对比与开源依据（`AGENTS.md` §4）

### 2.1 参考开源实现（核实记录，2026-12-20）

- **`quietvoid/dovi_tool` (`libdovi`, MIT)**（`https://github.com/quietvoid/dovi_tool`，含仓库本地记录的参考提交 `614c816b6446dcd1dbaf433403d499a6026fbb5a` 与预编译 `third_party/exo-dv5-native/prebuilt/{arm64-v8a,armeabi-v7a}/libdovi.a`、`include/libdovi/rpu_parser.h`）：核实 HEVC STDL `UNSPEC63` 封装格式为 `00 00 00 01 7E 01 + <raw EL NAL>`（不二次防竞争转义）、排除 `AUD(35)/EOS(36)/EOB(37)`、尾部追加 `UNSPEC62`；核实 `dovi_convert_rpu_with_mode`（mode 0–4）与 `dovi_rpu_get_header()->el_type`。
- **`FFmpeg` `libavcodec/bsf/dovi_split.c`**（`https://git.ffmpeg.org/ffmpeg.git`，参考提交 `177f090e0503b7e013922ca903bde14b1c375f18`）：反向确认 `HEVC_NAL_UNSPEC63` 直接剥离外层 2 字节 NAL 头（`0x7E 0x01`），与 `dovi_tool` 逐字节一致。
- **`androidx/media#3486`**（`https://github.com/androidx/media/pull/3486`，提交 `23f30658c9cf978cd148006e1b274c7e7f06a8a7` 与 `70e94470587f19072e2ab572f9c7100337869187`）：修复无 P7 解码器的 DV 设备将 P7 送给非 P7（如 P5-only）解码器导致绿紫屏的问题，同时拒绝 IPT-PQ-c2 全范围 P7 误回退 HEVC。
- **`NuvioTV / Nexio`**（`https://github.com/NuvioMedia/NuvioTV` 等开源 Exo 实践）：`UNSPEC62` `nuh_layer_id` 归零、`libdovi` mode 2 / mode 4、受保护的隐藏 DV8 硬解兜底。
- **`just-plus-player` / `CoreELEC` / `djnice/vlc-fel-android` / `mpv PR #17932`**（`https://github.com/mpv-player/mpv/pull/17932`）：双轨 MP4 与双 PID M2TS/TS 按 PTS 合轨 BL+EL、保持解码序与有界缓冲、失配时优雅降级。
- **`Kodi` (`PR #19099` / `PR #22546`) & 双 HDR 兼容实践**：MTK 解码器要求 `UNSPEC62/63` 使用 4-byte 起始码，且双 HDR（DV + HDR10+）需仅剥离 ITU-T T.35 ST 2094-40 SEI 消息并保留同包其他 SEI。

### 2.2 架构选型对比

| 选项 | 说明 | 优缺点 | 结论 |
| --- | --- | --- | --- |
| **A. 保持现状 (`no change`)** | 不做改动 | 双轨 MP4/M2TS 无法在 Exo 播放 DV、HLS 绕过 DV7、原生 P7 遇双 HDR/3-byte 起始码黑屏、P5-only 设备遇 P7 绿紫屏、整帧 JNI 拷贝开销高 | 拒绝 |
| **B. 原样搬运上游 / 重编 Media3 与 IJK 全量二进制 (`unmodified upstream`)** | 直接替换 Media3/NuvioTV Kotlin 类并重编 FFmpeg 8 + IJK native `.so` | 1) 引入 Kotlin/第三方依赖与大二进制变更风险；2) 破坏 `third_party/media-lock.json` 与 `ijk-native-lock.json` 锁定；3) 维护成本高且不可轻量回滚 | 拒绝 |
| **C. WebHTV 适配增强方案 (`WebHTV-adapted`)** | 1) 复用 `libexo_dovi_renderer.so` 已静态链接的 `libdovi.a` 新增单 RPU JNI（自动回退 `ExoplayerHdrUtils`）；2) 纯 Java 模块化新增 `DolbyVisionBitstream`、`DolbyVisionCapabilityPolicy`、`DolbyVisionDualLayerJoiner`、`DolbyVisionHlsExtractorFactory`；3) 在 `ExoRuntimeAwareVideoRenderer` / `ExoUtil` 实现 `#3486` 防误选与受控隐藏 DV8 兜底；4) 增强 `CodecCapabilityInspector`、`ExoDolbyVisionPlaybackState`、`ExoPlayerEngine` 日志诊断与 `IjkSimplePlayer` BL 优先选轨 | 零新第三方依赖、零锁文件改动、完全兼容既有 `media-lock`/`mpv-native-lock`/`ijk-native-lock` 与单测契约、高内聚易测易回滚 | **采用** |

## 3. 回滚方案

- 所有改动集中于单个 `task_guard.sh` 原子提交与唯一本地 annotated recovery tag；任何回归均可通过 `git revert <commit>` 或回退至 `fdba8d577ded3b3b1502da6c4a257090a77bdd9e` 无损恢复，不触碰 `third_party/` 锁文件与预编译库。

## 4. 验证记录（2026-12-20 实测）

| 检查项 | 命令 / 产物 | 结果 |
| --- | --- | --- |
| 电视版回归单测 | `python3 scripts/run_logged_check.py --log /tmp/dv7-regression.log --tail 42 -- bash ./gradlew :app:testLeanbackArm64_v8aDebugUnitTest --tests '*DolbyVision*' --tests '*ExoDv5*' --tests '*ExoDecoderPrewarmingTest' --tests '*MpvFelOutputPolicyTest' --tests '*MpvDv7HandlingSettingTest' --tests '*MpvAutoOutputPolicyTest' --tests '*ExoDecoderRuntime*Test' --tests '*ExoFrameSchedulingRendererSettingsTest' --tests '*ExoPreparedVodAdvanceTest' --tests '*PlaybackMediaFactsMapperTest' --console=plain` | **PASS**（21 suites，174 tests，0 failures / 0 errors / 0 skipped；其中 DV 相关 8 suites 共 69 tests 全部通过） |
| 手机版定向单测 | `python3 scripts/run_logged_check.py --log /tmp/dv7-mobile.log --tail 42 -- bash ./gradlew :app:testMobileArm64_v8aDebugUnitTest --tests '*DolbyVision*' --tests '*ExoDv5*' --tests '*ExoDecoderPrewarmingTest' --console=plain` | **PASS**（15 suites，94 tests，0 failures / 0 errors / 0 skipped） |
| 双 ABI NDK CMake 编译与符号校验 | `python3 scripts/run_logged_check.py --log /tmp/dv7-native.log --tail 42 -- bash ./gradlew :app:externalNativeBuildLeanbackArm64_v8aDebug :app:externalNativeBuildLeanbackArmeabi_v7aDebug --console=plain` + `llvm-readelf -h --dyn-syms -W` | **PASS**（`arm64-v8a` AArch64 与 `armeabi-v7a` ARM 的 `libexo_dovi_renderer.so` 均导出 `Java_com_fongmi_android_tv_player_exo_ExoDv5Native_nativeConvertRpu` 与 `nativeInspectRpu`） |
| 电视版 arm64-v8a Debug APK 打包 | `python3 scripts/run_logged_check.py --log /tmp/dv7-apk.log --tail 42 -- bash ./gradlew :app:assembleLeanbackArm64_v8aDebug --console=plain` | **PASS**（产物 `app/build/outputs/apk/leanbackArm64_v8a/debug/app-leanback-arm64_v8a-debug.apk`，182,453,770 bytes；内含 `lib/arm64-v8a/libexo_dovi_renderer.so` 9,719,632 bytes） |
| 仓库不变量检查 | `python3 scripts/check_repo_invariants.py` | **PASS** |
| 代理校验脚本单测 | `python3 -m unittest discover -s scripts/tests -p 'test_agent_verification.py'` | **PASS**（34 tests OK） |
| 真机 DV7 电视盒子端到端播放 | 未执行（当前无 DV7 电视盒子连接，仅连接 API 28 非 DV 手机） | **未覆盖，需后续真机实测** |
