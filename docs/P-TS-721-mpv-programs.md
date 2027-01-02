# P-TS-721 让 MPV 打开多节目电视录制文件

## 决策与证据

2027-01-02，用户确认先做 MPV 适配，在同一台 Android 9 ARM64 转译模拟器串行验证。基线为 [webhtv/webhtv](https://github.com/webhtv/webhtv/commit/7e4eb0026d1f1b08ccd19367a005a76c3fb09050) 的 Silent1566。独立分支仅推送，保留现有本地分支和未跟踪日志。下游验证后向 beta 提 PR。

- A，现场复现 [#721](https://github.com/Silent1566/webhtv/issues/721)。网盘原画和原画（无限）均识别 MPEG-TS，约 19313 秒。17:14:00 的原生节目列表显示 J2、互动资讯台、高清翡翠台，默认 J2 只有宽高不明的 H.264 视频，没有音频。唯一明确的 1920×1080 25 fps 节目位于索引 2。网络超时分类不能直接证明带宽不足。
- A，锁定 [FongMi/mpv 的节目分组](https://github.com/FongMi/mpv/blob/cca559b41ceb0bb7731cf6ef2e1f33276cd30c42/demux/demux_lavf.c#L1089-L1219) 与 [可见轨道](https://github.com/FongMi/mpv/blob/cca559b41ceb0bb7731cf6ef2e1f33276cd30c42/player/loadfile.c#L298-L322)。本地 third_party/patches/mpv-p1-hls-edition.patch 保留显式 edition 优先级及首个非空节目的兜底。普通视频轨列表无法看到其他节目。
- A，[节目属性与切换](https://github.com/FongMi/mpv/blob/cca559b41ceb0bb7731cf6ef2e1f33276cd30c42/player/command.c#L8538-L8565)、[节目描述生成](https://github.com/FongMi/mpv/blob/cca559b41ceb0bb7731cf6ef2e1f33276cd30c42/demux/demux.c) 和 [flatten-editions 选项](https://github.com/FongMi/mpv/blob/cca559b41ceb0bb7731cf6ef2e1f33276cd30c42/DOCS/man/options.rst#L126-L135)。节目索引与视频轨 ID 分开。只有其余节目名称中的解码参数提示，无法直接保证该节目可解码或有音轨。实播是验收门槛。
- A，现有 third_party/mpv-player-jni/src/event.cpp 支持有界 NODE 回调。MpvPlayer.selectEdition 当前操作 chapter，TrackDialog 经 PlayerManager.getPlayer 可访问同一实例。遵循播放器属性事件代际，不新增同步属性读取。无依赖更新、上游代码移植、JNI、打包和 ABI 改动，无需新二进制或性能论文对比。

| 方案 | 结果与风险 |
| --- | --- |
| 维持现状 | 默认节目缺流，软硬解切换仍可能起播失败。 |
| 原生选项 | 手写 edition 只适合单个样片，全局展开会混入其他节目的音轨并影响 HLS。 |
| 本次选择 | 只对可定位、有时长的多节目 MPEG-TS，在首帧前、当前节目缺少可用视频信息且无音轨、有明确替代候选时尝试一次。保留手动选择及正常节目。视轨和音轨弹窗均可切换节目，文件级选项不跨片。 |

## 实现与验证（2027-01-02）

- 在 MpvPropertySnapshot 中按文件代际维护节目表。MpvTsPrograms 只接受连续索引、最多 128 项的列表，显式 edition、普通单节目、直播配置、HLS、DASH、光盘和其他容器不参与自动选择。视频尺寸来自 MPV 生成的节目描述，多个候选时由用户选择。节目名不能保证一定可播放。
- 原片动态切台及补定位都曾无法出首帧。因此首次遇到上述空节目时，MpvPlayer.reopenTsProgram 用文件级 edition 和断点重新加载，忽略旧节目的失败事件，加载命令被拒绝时立即走现有错误路径。同一轮加载最多自动选一次。正常播放时的手动切台用 file-local-options/edition，弹窗跨片后拒绝陈旧项。原有章节接口保持不变。
- 5561 上硬解曾在首帧后停画，伴随每秒数百条 FFmpeg MediaCodec 数据包属性不匹配警告。仅自动选台后、允许恢复、正在播放且未拖动时，在一秒内累计 128 条指定警告才交给现有单次软解重试。保留全局硬解偏好。阈值依据本例，无法覆盖所有设备的停帧表现，软解也可能增加功耗。未改原生依赖、Exo 或 IJK。
- 上游 Mobile ARM64 Debug APK SHA-256 为 7d94c8f5d8a0a896dfefc4c1ebf5cecb4f4e197c594bf39b370ce7136f9e749c，覆盖安装后校验一致。MpvTsProgramsTest、MpvPropertySnapshotTest、MpvVideoOutputRecoveryPolicyTest 共 31 项通过，含两项播放器事件回放。Leanback ARM64 Debug Java 编译通过。
- 5561（Android 9，x86_64 转译 ARM64）上原片从 413.130 秒自动选择索引 2，1920×1080、AC3 六声道。硬解异常后从 414.221 秒回退一次，恢复连续画面和 AudioTrack 48 kHz 输出。拖至 8313 秒后画面更新，播放、音频时钟分别推进至 8321.98、8321.94 秒。音频依据输出与时钟验证，未做听感评测。
- 可定位 HTTP 样片实测 101 视频 → 303 纯音频 → 从音轨菜单切到 202 视频 → 从视轨菜单切回 101，轨道和节目高亮对应。单节目样片正常，无节目按钮。未做 TV 真机和其他硬件的长时间回归。

## Recovery anchor

- 目标和验收已达成。上游 fix/mpv-ts-program-721 的改动涵盖 MpvPlayer、MpvPropertySnapshot、MpvTsPrograms、TrackDialog、三套文案和测试。保护原工作区日志和原分支未推提交。上游只推独立分支，不建 PR。
- 回滚时整体 revert 本任务提交，无数据库和配置迁移。下一步按上游提交在 dev1 保留下游差异并独立复测。

## 既有能力与致谢

感谢 [mpv-player/mpv](https://github.com/mpv-player/mpv) 的 Kacper Michajłow（[@kasper93](https://github.com/kasper93)）在 [#17748](https://github.com/mpv-player/mpv/pull/17748) 中提供多节目的 edition 映射，在 [#17829](https://github.com/mpv-player/mpv/pull/17829) 中补充编码和分辨率信息，并在 [#18238](https://github.com/mpv-player/mpv/pull/18238) 中稳定节目顺序、修复切换后的播放状态。感谢 [FongMi/mpv](https://github.com/FongMi/mpv) 的 FongMi 维护项目使用的 [锁定版本](https://github.com/FongMi/mpv/commit/cca559b41ceb0bb7731cf6ef2e1f33276cd30c42)，也感谢 [@hkshks683](https://github.com/hkshks683) 在 [Silent1566/webhtv#721](https://github.com/Silent1566/webhtv/issues/721) 提供样本。本次复用现有接口，未移植新的原生代码。

已在锁定版本中的相关提交为 6c165fe46e39c0e13c8be79ba0c93c5a7f220d0e、91b6d8fdd12401c5e06d9864db0ee9d502c51ee6、7f93b06797a55ff6c4aaf5c633f3f33dd47f249a 和 cef62fbc394296f9c8097557bbaa5de0572e7be1。ARM64 libmpv.so 的 SHA-256 为 9f231d28bb24c976c7ab89daf2d77ca3197eac3d182119bd4ae926674ebe3c65。
