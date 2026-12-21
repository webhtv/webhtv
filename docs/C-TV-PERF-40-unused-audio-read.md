# C-TV-PERF-40 — 移除未使用的音频直通文字查询

## 范围与决策

- L1 / quick-fix，Lead直接执行，运行1/3；dev4基线1b507b0ad5f116796852d09bc09dc08d2ef609eb。允许路径仅PlayerOsdController.java、新增PlayerOsdAudioReadTest.java及本文。初始脏文件docs/C-TV-PERF-16-detail-overlap.md与docs/upstream-player-dependency-merge-assessment-2026-08-20.md由task_guard保护，不编辑/暂存。
- 2026-12-01 11:13 CST（UTC+8）锁定范围，红绿/实现6–10分钟，验收与本地闭合3–5分钟，目标11:22–11:28。不操作设备、不推送、不独立打包或安装APK。
- 完成标准：删除getDiagnostics内结果未被使用的getAudioPassThroughText查询，保留真实音频快照、音轨fallback、直通/PCM/卸载文字、设置与策略初始化及播放行为。生产只允许删除该单行，不清理其它代码。
- 直接证据：PlayerOsdController.java:1065的局部passThrough仅被赋值，全文没有消费位置；实际音频行在:1057–1061读getAudioPlaybackDiagnostics并经AudioPlaybackDiagnostics.format格式化，在:1076作为音频行展示。getAudioPassThroughText在PlayerManager.java:957–961读配置开关，MPV时读取SpdifCodec文字；MpvPlayer.java:953–954只返回activeAudioSpdif。
- 初始化安全：PlayerSetting.isAudioPassThrough(int)→KernelPerformanceSetting.isAudioPassThrough(:118–120)会ensureMigrated，不能误称完全无副作用；但原诊断后续紧接的PreloadSetting.isPreload(int)(:29–30)也调用KernelPerformanceSetting.isPreload(:53–55)，同样无条件ensureMigrated。该调用保留，旧配置迁移责任不因删除丢失。播放器设置和实际输出路径完全不改。
- 不改保留丢弃值；缓存这段未使用文字没有价值且增加状态；首选直接删除唯一死查询，符合YAGNI。属于既有诊断的无用读取消除，不引入新设计、上游依赖或外部契约，不开展不影响决策的额外研究。

## 验证与回退

- 新测试真实调用setDiagnosticsPanel/getDiagnostics/AudioPlaybackDiagnostics.format/TextView；仅替代播放器数据边界，统计实际getAudioPassThroughText及运行时快照读取。GPU/资源与采样启动/停止复用C38既有Shadow，避免C39已发现的进程GPU单例类型冲突。
- 旧版有效红灯须为连续5次可见诊断的配置文字查询5次而非0，真实运行时快照仍5次；内容更新用独立手写期望验证硬解PCM、DTS Core直通、AAC软解PCM及卸载、空快照fallback与隐藏后恢复。移除真实音频快照或缓存音频行应被文字/读取断言捕获，不以源码字符串匹配代替行为。
- 最终ARMv7定向新增音频读取、既有AudioPlaybackDiagnosticsTest、C38/C39网络诊断、C32诊断文字绑定及屏显设置回归；运行时设置迁移保留由具体调用链审查验证，不宣称真实设备设置迁移测试。
- 逻辑-only，无样式或布局改动，不需要UI前后图。只报告无用getter调用减少，不换算CPU、帧率、功耗或整机速度。成功task_guard finish本地原子提交和annotated恢复标签；独立revert回退。

## 实施与最终验收

- 有效旧版红灯：4项均在无用配置文字查询次数断言失败，0错误/跳过。稳定5次绑定配置文字查询5次、运行时快照5次；变化4次、隐藏后恢复1次、空快照恢复2次的无用查询分别4/1/2（均期望0）。此前真实音频文字断言全部通过，没有夹具错误。日志c40-red.log、c40-red.xml，137秒。
- 唯一生产修改：删除getDiagnostics原:1065的String passThrough = player.getAudioPassThroughText()一行。没有修改真实音频快照/AudioPlaybackDiagnostics.format/fallback/显示/播放器设置/底层输出策略。剩余PreloadSetting.isPreload调用与KernelPerformanceSetting.ensureMigrated链路按前述源码保留，不将配置迁移路径误计作可删除的责任。
- 最终唯一绿灯命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdAudioReadTest --tests com.fongmi.android.tv.player.AudioPlaybackDiagnosticsTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdNetworkMetricsTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdNetworkStrategyTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDiagnosticsTextBindingTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --offline --console=plain。136秒退出0，6份开始时间后生成的新鲜XML：新音频读取4、原音频格式8、网络指标4、策略5、诊断绑定7、屏显设置14，共42/42通过，失败/错误/跳过0。证据c40-green.log及green-TEST-*.xml。
- 新套件XML实测EXO/IJK/MPV/系统四种内核各连续5次绑定：runtimeReads=5、preferenceTextReads=0。旧实现红灯首个EXO场景为5/5；其余三内核的最终覆盖不冒称已逐个测过旧版基线。删除的调用点对所有内核一致。
- 同一Controller按实际快照依次显示E-AC-3硬解PCM、DTS-HD→DTS Core直通、AAC软解PCM、卸载；每次行文字与独立手写期望完全相等，快照读取4次。空快照显示原“未发现音轨”，恢复硬解PCM后立即更新。禁用/控制栏显示/无player时不读任一音频路径，恢复时读取新快照并显示面板。
- 2026-12-01 11:22 CST Lead已审查最终三文件与唯一生产删除行，git diff --check通过；guard继续保护两份初始脏文档。未消费结果、显示路径、设置迁移责任、GPU单例测试隔离等风险已通过完整消费搜索/调用链审查/行为测试处理，无未处理新产品缺陷。新测试直接复用C38采样Shadow，联合运行未发生C39夹具冲突。
- 纯逻辑无用读取消除，无样式或布局变化，不需视觉截图。构建仍含既有ARMv7 CXX5202单32位ABI警告及Gradle弃用提示，不修改ABI或构建脚本。成功后不重跑已通过的测试。
- 收益严格限于本调用点：受控5次可见刷新中未使用的配置文字查询5→0，每次仍读取当前音频状态。没有测量总分配、调用耗时、CPU、帧率、功耗或整机提速；这也不代表禁用任何音频直通/卸载功能。未单独打包或安装APK、未操作设备、未推送。
- 仓外证据目录：F:/temp/webhtv-tvperf/unused-audio-stage/。

## Recovery anchor

- C40运行1/3；有效旧版红灯、最终42/42回归、Lead最终差异验收与边界记录全部完成，生产删除后未再更改。
- 原定三任务文件为Controller、新增AudioReadTest及本文；两份初始脏文档在范围外。回退为独立revert本项；本地提交和annotated recovery tag以task_guard finish成功输出为闭合凭证，不推送。
- 唯一下一动作：task_guard finish原子本地提交和恢复标签，不重复成功检查。
