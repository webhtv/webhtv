# C-TV-MOTION-INTERPOLATION — 直播时运动插帧与播放器底层增强（依赖升级 gate）

- Task 记录：`C-TV-MOTION-INTERPOLATION`
- 日期：2026-12-17 CST
- 授权：用户在范围问询中选择「升级依赖做新运动插帧」
- 阶段：依赖升级可行性评审（只读评估）；未改源码、lock 或制品
- 本地基线：Silent1566 `32c0b67ff2e76d69743c1154dbbe9542b8d07c67`
- 上游快照：FongMi/TV fongmi 头 `7354aa2cacd15d5cddcefd5c6cbea3e7e78b561f`（2026-12-16）

## Recovery anchor

- 目标：评估并准备「新版运动插帧」依赖升级：Media3 `FfmpegMotionRenderersFactory` / `FfmpegMotionInterpolationController` 与 mpv/libplacebo motion 链，附带可落地的播放器底层增强窄适配。
- 当前结论：**blocked（依赖来源 gate 未过）**，不能开始实现或改 lock。
- 未决：Exo 运动类的上游产物不可公开取得；MPV 运动链需整体跨越 mpv/libplacebo 两大版本并重排 23 个本地 patch。
- 下一步：把 blocked 证据和可选路线交回用户；需要上游公开 Media3 motion 源/制品，或另行批准 MPV-only 大版本重建 spike。

## 1. 范围（用户选择）

2026-12-17 的本主题范围问询给出三档，用户选择：**升级依赖做新运动插帧**（C-TV-MOTION-INTERPOLATION 的依赖级路线）。
该路线要求：新版 Media3 fork（`FfmpegMotionRenderersFactory`）+ mpv 新 motion API + 同锁双 ABI 原生制品与设备性能/画质验收。
「播放器底层增强」同簇候选未纳入本轮单位，例如 `cdb8f80db3c156c890ed1c186ba412a8b4dcfaba`、`6633b202b711117b006e6a216771320c08be319e`、`a2703ee4aa621d885691453ce9d428e092b0befb`、`76d3a31a53e9eb05849f9a7af0da5a9c05b92d95`、`83b4a1ea6a0b50e305bf2b8d31cb77dbe79f602e`、`d867a95a09f2444ed21d38991b48ccba2e3cfe0d`。

## 2. 上游运动插帧来源（实际核验 2026-12-17）

### 2.1 FongMi/TV App 层调用（可公开读到）

- `04ab460fa5ae78f480b610b8ef6f91d77e65be6d` Add frame interpolation settings for mpv and ExoPlayer
- `1bc824711990dfbb0293a482a41ebb16020b1037` Unify frame interpolation settings and playback controls
- `7fcb63c9777e0901f3cc0a8ce897fa05ab9a8fda` Apply frame interpolation changes during playback
- `278891b4ebd69c455e6b970d1f11644814c318db` Hide unavailable frame interpolation hint

这些提交引用 `androidx.media3.decoder.ffmpeg.FfmpegMotionRenderersFactory`（构造参数为 `(context, motionFps, 480, enabled)`）与 `FfmpegMotionInterpolationController`，还引用 `MpvPlayerConfig.Builder.setMotionInterpolationFps` / `setAllowMotionInterpolationOutputChange`、`MpvPlayer.canSetMotionInterpolationFps` / `getMotionInterpolationEffectiveTargetFps`。

### 2.2 这些类/API 在公开依赖中不存在（blocker）

- Google Maven `androidx.media3` group-index 没有 `media3-decoder-ffmpeg` artifact；对 `media3-exoplayer` 1.11.1、1.12.0-alpha01、1.12.0-rc01 AAR 的 class 列表检查无 `FfmpegMotion*`（只有 CameraMotion）。
- FongMi/media 的 main、release（`2bc207851df311340767e913931ca7b28cab1794`）等 8 个分支的 `libraries/decoder_ffmpeg` 只有 `FfmpegAudioDecoder`、`FfmpegAudioRenderer`、`FfmpegLibrary`、`ExperimentalFfmpegVideoRenderer`，没有 `FfmpegMotion*`。
- GitHub code search 仅命中 FongMi/TV 的调用方和第三方兼容 shim（其自己注释为 unavailable）；无公开实现。
- FongMi/TV fongmi 头 `7354aa2cacd15d5cddcefd5c6cbea3e7e78b561f` 的 `gradle/libs.versions.toml` 未声明任何 media3 依赖（0 条），无法从公开构建配置得到其 motion 类来源。
→ Exo 新运动链的源码/制品不可得 → 不能升级。

### 2.3 MPV 原生链（有公开源码，但代价大）

- FongMi/mpv fongmi 头 `9b8f4190a35d977def8228fc8a520a7c95cce9a1`；motion 提交 `1ebb6dd72dba9c3c92d7936c6bfd3305522fac4c`（vo_gpu_next: add source-timed GPU motion interpolation；30 files，+12326/-291，parent `b01a4056cc02037a1468c995262d197aecee97fe`）。
- 需要配套 FongMi/libplacebo fongmi 头 `16207fa2a778dd57fc24faf424c4cba954f62eb7` 的 motion shader SDK（如 `83d53bf2bdb61f3d73d19265a37b770ff2d0e7ec`）。
- 本地 mpv lock `cca559b41ceb0bb7731cf6ef2e1f33276cd30c42` 与 fongmi 分叉：compare 结果 `ahead_by 858 / behind_by 19`；本地在其上还有 23 个 mpv patches 与 4 个 mpv-player-jni patches；本地 libplacebo 为 `b694a21bf2dc176c1e98b8a13c6421a0de5f3da5`。
→ 不是改一个 hash 能完成：要重排 20+ 本地补丁、重建两 ABI、重跑全部设备合同。

### 2.4 本地现有能力

- 本地只有 MPV 通用 `interpolation` 布尔「平滑运动」（`MpvPerformanceSetting.isInterpolation()`，`MpvPlayerEngine` option `interpolation=yes/no`），不是上游新光流 motion。
- 本地 Media3 lock：`e3e922d5c01bc0b564849940fe589daf37360d15`（1.11.0-alpha01-fongmi）；无 motion 类。

## 3. 方案对比

| 方案 | 结论 |
| --- | --- |
| no change | 保留现有 MPV 平滑运动；无新运动插帧 |
| unmodified upstream | 不可行：Exo 运动类无公开可构建来源；MPV 链跨 858 个提交并破坏本地 23 个补丁 |
| WebHTV-adapted | 需先拿到 Media3 motion 源/制品并单独批准 MPV 全链重建 spike；本次不开始 |

## 4. Gate 结论与下一步

- **Decision：blocked，不开始实现，不改 lock、源码或制品。**
- 需要的前提：1) 上游公开 Media3 `FfmpegMotionRenderersFactory` 及对应 media3 版本/制品的完整 40 位 hash；2) 单独的 MPV+libplacebo 原生重建 stage（按 Exo→MPV 顺序再确认）；3) 设备性能/画质验收能力。
- 可接受的替代：只做 MPV 线的可行性 spike（升级 `FongMi/mpv` + `FongMi/libplacebo` 到 fongmi 分支，重排 23 个 patch，两 ABI 重建）；这是高风险大工程，需另行批准 scope。
- 未验证：未运行 Gradle、native 构建或设备测试。本次仅为来源/可构建性 gate。

## Evidence accessed 2026-12-17

- https://github.com/FongMi/TV/commit/04ab460fa5ae78f480b610b8ef6f91d77e65be6d
- https://github.com/FongMi/TV/commit/1bc824711990dfbb0293a482a41ebb16020b1037
- https://github.com/FongMi/TV/commit/7fcb63c9777e0901f3cc0a8ce897fa05ab9a8fda
- https://github.com/FongMi/TV/commit/278891b4ebd69c455e6b970d1f11644814c318db
- https://github.com/FongMi/mpv/commit/1ebb6dd72dba9c3c92d7936c6bfd3305522fac4c
- https://github.com/FongMi/libplacebo/commit/83d53bf2bdb61f3d73d19265a37b770ff2d0e7ec
- https://dl.google.com/dl/android/maven2/androidx/media3/group-index.xml
- https://github.com/FongMi/media/tree/release/libraries/decoder_ffmpeg/src/main/java/androidx/media3/decoder/ffmpeg
