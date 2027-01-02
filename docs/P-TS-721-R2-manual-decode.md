# P-TS-721-R2 自动选台后手动切换解码

2027-01-02 UTC+8。落实 [P-TS-721-R1](P-TS-721-R1-mpv-recovery.md) 约定的同片手动覆盖。仅修复验证中发现的同一文件手动切换被提前终止问题。

- A 级实测，下游 5561 上 #721 无限线路重播从 4843.638 秒出画需 40.377 秒。触摸“软解”后已请求硬解，但 21:49:52 和 21:50:08 两次准备各只有 15000 ms，21:50:24 超时。自动重试和手动切换解码是不同入口。
- A 级源码，上游 [PlayerManager 的三个入口](https://github.com/webhtv/webhtv/blob/0286be36c7b5e971ecee711baff419868b90a70a/app/src/main/java/com/fongmi/android/tv/player/PlayerManager.java#L2201-L2373) 与 [点播起播规则](https://github.com/webhtv/webhtv/blob/0286be36c7b5e971ecee711baff419868b90a70a/app/src/main/java/com/fongmi/android/tv/player/PlaybackStartupPolicy.java)。切换时 beginPlaybackTrace 取消了上一轮准备窗口。保持原样或直接沿用原生选项都不能恢复应用层窗口。延长全局时限会影响切核、字幕和直播。
- 采用现有 [网络点播策略](C-WAIT-20261228-vod-startup.md)，仅在 MPV 已自动选台且点播历史键相同的手动切换中重新标记点播准备。保留请求协议、时移、特殊超时和字幕检查。最多多等 45 秒，不增加重试次数。清除后续重播记忆，保留本文件实际解码状态供按钮判断方向。无原生、网络配置或第三方代码改动。
- 验收以 5561 从软解点击一次能请求硬解、超过 15 秒仍能出画、手动覆盖后不复用旧记录为准。硬解自身仍可能异常。回滚时单独 revert 本次提交，无数据迁移。

## 上游实测

5561 Android 9，Mobile ARM64 Debug APK 覆盖安装前后 SHA-256 一致，为 74710efe726c042fba060776350de137598242be7470e77130e4c5bbf4badb48。44 项定向测试、Leanback ARM64 Debug Java 编译、仓库约束和 34 项脚本测试通过。

原片自动选台，从 8412.941 秒恢复软解并记录成功。重播从 8454.529 秒直接用文件级软解，首帧 13.807 秒，控制栏显示软解。21:59:39 手动切回硬解，准备窗口为 60000 ms，17.397 秒出首帧，原生 hwdec-current 为 mediacodec。随后硬解再次异常，已清除记忆的这次手动刷新按原流程重新探测节目，22:00:18 从 8507.021 秒恢复软解，播放与音频时钟推进至 8519.541 和 8519.505 秒。手动切换成功不保证硬解持续可用。未验证电视真机及其他线路。

## Recovery anchor

- 基线 0286be36c7b5e971ecee711baff419868b90a70a，保护上游原有日志。PlayerManager.beginManualDecodeSwitch 与 MpvTsProgramsTest 已验证，下一步在下游适配切换归因日志并复测。
