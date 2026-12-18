# E-SP16-UPSTREAM-REFRESH-HANDOFF-20261218 — 刷新时保留下一集已缓冲媒体

## Recovery anchor

- 目标：修复用户反馈的下一集预载仍卡顿，不以开始解析或测试套件名代替实际缓冲接管。
- 现场 dev2 `017b92a14e0bb2402ce6ee185b7c397941b66e27`，本次上游基线 `657c2e13700b46f117182f4f33f02eccc23eaa03`；起始工作区干净。
- 已观察：5555 的 `17:58:09.251` 偏移 132000ms 已缓冲 11320ms；晚期解析刷新后 `17:59:53.685` 新槽，`17:59:54.714` 切集为 0ms/ready=false，前台缓冲1229ms。
- Next action：先建立同一 URL 的刷新/暂停可保留就绪槽回归，再验证实际 HLS 媒体源接管。
- 当前进展：已完成上游红测与修复。只读复核进行中；下一步完成守卫提交推送，上游落盘后 dev2 合入并复验。

## Checkpoint 1 — 上游实际HLS接管验收

- 红测 `red-refresh.log`（时间更新导致不可复用）及 `red-hls-device-api28.log`（已缓冲的同一HLS被替换Source）均按预期失败。夹具先确认10秒缓冲，再更新解析、关闭加载许可并阻断新的segment响应。
- 绿测 `green-hls-device.log`：`HLS_REFRESH_RETAINED bufferedMs=10000 firstFrameMs=155 newerResolution=true newMediaBytes=0`；same Source、ready、最新Result/Prepared全部断言通过。
- 复核发现同URL字幕对象equals只看URL，不能代表MIME/language/label/flags一致；补红测复现后改为比较实际Media3 SubtitleConfiguration，保持旧Source与新Spec归属一致。
- 上游完整 `ExoOffsetPreloadDeviceTest` 10/10通过；Mobile/Leanback各4类50/50定向回归通过；不变量与治理34项通过。复核字幕补测后最终 `final-device-10.log` 10/10再次通过。新测试只用API28存在的字节读取方式，不修改生产输入。
- 变更只对仍属于当前前台/配置/站源/版本的同一URL、headers、MIME、DRM、字幕输入、目标缓冲量、loopback、媒体ID和偏移采纳新鲜Prepared；变化仍重建。原版到本次没有播放器依赖或ABI变化。
- 证据：`/var/tmp/webhtv-preload-retention.dMKifLrV/`。旧任务的“开始预载”不能证明刷新后缓冲接管，本记录替代该项验收口径。

## 决策与来源

- [原始上游](https://github.com/webhtv/webhtv/commit/657c2e13700b46f117182f4f33f02eccc23eaa03)：`ExoOffsetPreloader.shouldReuseExistingSlot` 将较新的解析时间视为必须重建媒体期，但时间不是媒体身份。该缺陷上游共用；dev2 实际 HLS/在线片尾更易触发。
- A 级本地来源：`ExoOffsetPreloader.java:140–153,283–303,349–360,526–535`；`SiteApi.PreparedVodPlayer.matchesScope:666–682`；`ExoOffsetPreloadDeviceTest:79–220`。日志来自 `/var/tmp/webhtv-preload-diag2/5555-debug.txt.1`（19:01重新核准状态）。
- 不修改：已就绪的旧媒体期会被同 URL 晚期刷新抛弃。原样上游：保留同样的时间比较错误。选择适配：仅对 URL/请求头/MIME/偏移/媒体身份及仍有效来源完全匹配的槽原位采纳较新的已验证解析，不重建媒体源、不增加双槽内存。
- 保留授权安全边界：不忽略签名 URL 变更，不延长旧解析 TTL，不复用变化的来源/headers；暂停只关闭加载许可，已完成的槽保留，由现有 scope 及退役机制控制。
- 不改 FFmpeg/Media3/mpv/二进制依赖，不做性能宣称。性能验收使用本地延迟 HTTP 夹具和实际首帧计时。

## 验收与回滚

- 红测明确出现同 URL 刷新销毁缓冲；绿测检查同一 PreloadMediaSource、刷新后的最新 PreparedVodPlayer、ready=true、缓冲量非零。
- 设备 HLS：已缓冲后刷新再暂停，要求无需新下载重建即可接管、首帧正常、原时间轴可回 seek。变更 URL/头/来源仍使旧槽不可复用。
- 双端定向测试、仓库与任务守卫通过；安装5555新包并采集现场实际 HLS 切集。
- 回滚：`git revert <本次提交>`，同步回退原位采纳策略与回归测试。
