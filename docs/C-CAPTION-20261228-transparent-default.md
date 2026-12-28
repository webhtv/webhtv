# C-CAPTION-20261228 · 普通字幕透明底与系统无障碍样式

## Recovery anchor
- 目标：Exo、IJK 共用的 Media3 字幕视图与 MPV 使用同一系统样式启用条件。用户在了解预设、系统选项、保留 ASS 的建议后明确要求「优化吧」。
- 范围：`PlayerSetting`、`ExoUtil`、`MpvPlayer`、`CaptionStyleTest`，保留设置值、默认播放器、字幕字号和位置，未改二进制、依赖、轨道选择和 ASS 解析。
- 上游基线 `2f797fcc58719c8b55554bf177333328ea98bb7a`；dev1 基线 `cd9e72c52c20fabe7a35ce084f83c7584196529b`。未引入外部提交。
- 上游完成：旧版 Android 9 用例 3 项中 2 项失败（背景预期透明，实际 `0xff000000`）；修复后 29/29 通过，包括系统启用时的黄字黑底、关闭后恢复预设、IJK/MPV/ASS 相关回归。电视 ARM64 javac、仓库约束、34 项流程检查、checkpoint 0 错误 0 警告。日志 `/tmp/C-CAPTION-20261228-u-{red,green}.log`。

## 判断依据与方案（2026-12-28）
- A：5561（Android 9）应用 `caption=true`，系统无障碍字幕开关和预设未设置。故障时段为 SubRip；`PlaybackActivity.initView` → `ExoUtil.setPlayerView/getCaptionStyle`，另一路 `ExoSubtitleSession.updateView`；`IjkSimplePlayer` 提供 Cue，MPV 单独从 `MpvPlayer.captionStyle` 配置 libass。
- A：[Android 9 CaptioningManager](https://android.googlesource.com/platform/frameworks/base/+/android-9.0.0_r1/core/java/android/view/accessibility/CaptioningManager.java) 在未开启时也可返回默认白字黑底。对照 [Media3 SubtitleView.getUserCaptionStyle](https://raw.githubusercontent.com/androidx/media/release/libraries/ui/src/main/java/androidx/media3/ui/SubtitleView.java)，使用非空服务且 `isEnabled()` 为真才读取系统配色；回退值采用本应用预设。
- 不改：切到「预设」可以避开，但由用户手动处理。照搬原上游：忽略系统开关，仍会出现黑底。采用最小适配：仅在应用选择系统且 Android 已启用字幕时读取系统样式，系统不可用时回落白字黑描边、透明底；不重写偏好、不清空 cue 内嵌样式。
- 仅在配置字幕视图或原生字幕样式时读取，不增加逐帧处理、监听器或缓存。边界：Android 未开启时不使用其保存的配色；重新启用后下次创建播放页可用。无新输入、网络、权限、原生或性能路径，外部补丁、论文、基准测试不适用。
- 验收：应用预设、系统未开启及开启后的系统配色、两端编译、字幕相关回归与仓库门禁；仅 5561 对照同一 SRT 样片。回滚：按本任务恢复标签定位对应提交，单独 revert；无需迁移或恢复偏好。
