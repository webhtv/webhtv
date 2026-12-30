# P-DV5-20261230 — MPV Profile 5 软解追赶与不中断播放

## Recovery anchor
- 目标：修正 deee05f18e69fc21cf6b084b82f9b8907928aba2 中 P5 软解慢于音频时的漏判；用户要求优先恢复正常播放，质量问题不得暂停报错。沿用 [上一轮映射和压力测试](P-DV5-20261228-mpv-overload.md)。
- 范围：MpvDv5PlaybackPolicy.evaluate、PlayerManager.checkMpvDv5Playback、MpvPlayer.tryDv5DecoderCatchUp、同名策略测试；不改变 Exo 无可用视频轨、真正的播放错误或用户偏好。
- 已完成：现场序列回放、移动端定向测试和电视端编译；尚未在 NOP-AN00 验证真实片源、实际生效选项及同步效果。下一步：按本提交移植到 dev1。

## 现场与决策（2026-12-30）
- 不改：反馈包 `5a95f4addb208bf1ec824d9340be89d540c6d6a2`，3840×1608 60 fps。日志 `p-22wrhm-5`：13:18:12 硬解请求 `mediacodec-copy`，零拷贝受限、deviceVulkan=false；13:18:15 原生拒绝 P5 硬解，13:18:21 已为 `soft/opengl/gpu-next`。13:18:31–13:20:13 观察到偏差 +700→+47207 ms，输出丢帧计数 0。原逻辑每窗要求至少 50 次输出丢帧，漏掉这种滞后，又会在另一类过载时暂停并报错。不能据此推断用户选了哪种丢帧模式或其他播放器的实现。
- 原生现状：[MPV 判定](https://raw.githubusercontent.com/FongMi/mpv/cca559b41ceb0bb7731cf6ef2e1f33276cd30c42/player/video.c#L461-L479) 需要解码丢帧位、有效帧率和播放中的音视频；[选项](https://raw.githubusercontent.com/FongMi/mpv/cca559b41ceb0bb7731cf6ef2e1f33276cd30c42/options/options.c) 支持 decoder+vo，单用 vo 不启用解码追赶。[解码器](https://raw.githubusercontent.com/FongMi/mpv/cca559b41ceb0bb7731cf6ef2e1f33276cd30c42/video/decode/vd_lavc.c#L1268-L1277) 默认跳过非参考帧，[HEVC](https://raw.githubusercontent.com/FongMi/FFmpeg/04482c8d13ac27b2a9fe93f5d388929eef8af5f4/libavcodec/hevc/hevcdec.c#L3766-L3767) 只在相应 NAL 可丢弃时跳过。原生映射需要可用 GPU/输出，不能仅靠强开硬解保证颜色。
- 采用：保留实际软件解码、选中 P5、1× 点播、非 DRM 和已有 GPU 映射条件。连续两个有效窗口中，正偏差至少 1.5 s、视频相对墙钟损失至少 20%、损失与偏差增量之差不超过损失的 1/3，才请求一次追赶。仅允许当前 owner、非切片队列交接、性能优先、自动未覆盖、配置和实际均为 vo/audio，使用 [文件级属性](https://raw.githubusercontent.com/FongMi/mpv/cca559b41ceb0bb7731cf6ef2e1f33276cd30c42/player/command.c) 写入 decoder+vo。失败或持续失步只记日志；重掉帧仍可单次提示，不中断。中断清窗口，换片才重置预算。无 seek、改速、改音频延迟、持久化或原生依赖更新。

## 验收、限制与回退
- 原策略回放未请求追赶。以 seek 后邻近 time-pos 和 avsync 组成 22 组观测值（沿用已上报的输出计数），逐个对照原始双精度值取毫秒。新策略在相对 10077 ms 请求一次，若继续喂入原轨迹，仅在 25206 ms 记录一次持续失步，无停播动作。该回放验证决策，不是新版本实播。
- `testMobileArm64_v8aDebugUnitTest` 六组 66 项通过，含 17 个策略用例、5561 高丢帧及中断反例；`compileLeanbackArm64_v8aDebugJavaWithJavac` 成功。完整输出保存在 `build/dv5-sync-*.log`。
- 主机 FFmpeg 7.1.1 对照：合成 10-bit HEVC B 帧片段 `-skip_frame noref` 为 73/180 帧，保留帧哈希均匹配；旧 4K60 压测片前 8 秒两档均 480 帧。不能保证所有码流可追上，也未验证真机色准、实际帧率或回退硬解。验收实播应核对 `software catch-up result`、后续 avsync 是否收敛、继续播放及下一片选项恢复。
- 回退：分别通过本任务 guard 的本地 annotated tag 定位各自原子提交，按需 revert；不回退此前 gpu-next 映射修复。
