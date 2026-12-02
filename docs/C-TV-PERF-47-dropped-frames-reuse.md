# C-TV-PERF-47 — 同轮播放行与结论共用掉帧计数

## 范围与最小设计

- L1 / quick-fix，Lead直接执行，运行1/3；dev4基线a457216e1cc2d4ce4a635eb6f329dc795627042e。允许路径仅PlayerOsdController.java、新增PlayerOsdDroppedFramesReuseTest.java、本文；task_guard保护初始脏文件docs/C-TV-PERF-16-detail-overlap.md与docs/upstream-player-dependency-merge-assessment-2026-08-20.md，不编辑/暂存。
- 2026-12-01 16:43 CST（UTC+8）定界；红绿/实现8–12分钟、验收及本地闭合3–5分钟，目标16:54–17:00。不推送、不独立打包/安装APK、不操作设备。若单构建超时，只收集同一次构建的报告/完成证据，不启动重复构建。
- 完成标准：在原播放行求值位置取一次getDroppedFrames，传给droppedFrameText及getDiagnosis/excessiveDroppedFrames私有链；非Exo和Exo短播放期不再为结论重读计数。下一轮仍读取新值。保持原60帧阈值、Exo播放不足30000ms用原始计数、达到30000ms用4帧/秒阈值、原有结论提前返回优先级、显示格式、周期和统计器本身。
- 证据：Controller.java:1074调用droppedFrameText，:1120–1124取一次原始count；:1092调用getDiagnosis→:1162 excessiveDroppedFrames，:1133/:1136又在非Exo或Exo短播放读取count。四个helper全类仅各一个调用点，test/testLeanback无私有反射消费者；参数调整局限同一个类。
- Getter安全：PlayerManager.java:923–924委托engine；ExoPlayerEngine.java:1032–1033读analytics snapshot原字段，MpvPlayer.java:1414–1415合并两个cached计数，无采样或状态推进。只少读一次count，不改rate/playTime来源及原有调用时机。
- 决策沿用C41/C42/C44同轮局部读数复用，不新增字段或跨轮缓存；不改保留重复读取，缓存跨轮会漏状态变化；同轮参数传递是最小设计。无需跨模块/上游研究，不修改任何engine/API、诊断阈值、失败处理或音视频策略。

## 验证与回退

- 新六项真实运行setDiagnosticsPanel/getDiagnostics/droppedFrameText/excessiveDroppedFrames/getDiagnosis/TextView；仅PlayerManager边界计数原始count，GPU/采样Shadow复用C38；Exo playedMs/rate由Analytics边界供受控值，不替代被测阈值方法，既有DroppedFrameAccountingTest另验真实统计器。测试保存恢复静态snapshot和locale/settings。
- 覆盖非Exo三内核5次原始count10→5、新count更新与59/60帧边界；Exo29999ms仍按raw count、30000/30001ms按3.9/4.0/4.1速率；音频失败优先于掉帧；隐藏/无player恢复。手写播放文字/结论期望，不从被测helper生成预期。
- 最终ARMv7新增C47、DroppedFrameAccountingTest、C46带宽回退、C45重缓冲、C44百分比、C42轨道、C40音频和屏显设置；不全ABI/设备。纯逻辑无布局样式改动，不需视觉前后图。
- 收益严格按同轮getDroppedFrames调用10→5描述，不包括本来只读一次的长播放期Exo或提前返回结论场景，不宣称CPU、帧率、功耗/整机收益。通过task_guard finish原子本地提交和annotated恢复标签；独立revert回退，不推送。

## 实施与最终验收

- 有效旧版红灯：6项中1通过、5次预期AssertionError，0错误/跳过，184秒。非Exo5次绑定count读10（期望5），新计数4轮读8（期望4），Exo29999ms两轮读4（期望2），隐藏恢复读2（期望1），音频失败优先场景合计读3（期望2）。此前文字/阈值/优先级断言均通过，Exo30000ms及速率边界用例通过。证据c47-red.log、c47-red.xml。
- 生产仅在原播放行求值位置取得long droppedFrames，传给原掉帧文字与getDiagnosis/excessiveDroppedFrames私有链，替换原始计数重复读取；原rate/playTime取值位置、阈值、结论提前返回顺序不变。没有字段、跨轮缓存、新helper、公共API或播放器/统计器/布局改动。
- 最终唯一绿灯命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDroppedFramesReuseTest --tests com.fongmi.android.tv.player.exo.DroppedFrameAccountingTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdBandwidthFallbackTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdRebufferDurationTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdBufferedPercentTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdTrackSnapshotTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdAudioReadTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --offline --console=plain。262秒退出0，8份开始时间后生成的新鲜XML：新掉帧6、真实DroppedFrameAccounting8、带宽回退7、重缓冲6、百分比5、轨道6、音频4、屏显设置14，共56/56通过，失败/错误/跳过0。证据c47-green.log及green-TEST-*.xml；成功后不重复运行。
- 最终新套件实测IJK/MPV/系统各连续5次刷新：count读取5次；旧版基线在首个IJK场景实测10，后续内核最终覆盖不冒称各自测过旧版。新值59→60→0→61逐轮显示，60及以上保留原压力结论，其他正常；无跨轮缓存。
- Exo29999ms时即使rate=7.0仍使用原始59/60帧分界；30000/30001ms时保持速率3.9正常、4.0/4.1压力结论，原始count不取代速率。边界测试只替代analytics时间/速率数据源，真实阈值分支执行；另有8项真实DroppedFrameAccounting回归保护统计语义。音频失败优先于掉帧，恢复后采用当前计数；隐藏/无player不读，恢复读一次。
- Lead于2026-12-01 16:58 CST审查最终生产diff、私有调用点和新鲜XML后接受，git diff --check通过；仍只有原定三文件，初始两份脏文档由guard保护。计数陈旧、Exo短/长播放阈值、结论优先级、显隐及测试静态状态隔离风险已通过局部设计/保存恢复和行为验证处理，无未处理新产品缺陷。
- 纯逻辑复用同轮读数，无布局/样式变化，不需UI前后图。构建仍含既有Gradle弃用提示，不改构建或ABI；本轮无夹具/环境失败，未启动全ABI或设备验证。
- 收益严格限于原本两次读取的非Exo/Exo短播放结论路径；受控5次刷新count读取10→5。Exo长播放或提前返回结论原本就可能只读一次，不重复计算收益。未测总分配、getter耗时、CPU、帧率、功耗或整机提升。未推送、未独立打包/安装APK、未操作设备。
- 仓外证据目录：F:/temp/webhtv-tvperf/dropped-frames-stage/。

## Recovery anchor

- C47运行1/3；有效旧版红灯、最终56/56回归、Lead最终diff验收及边界记录均完成，生产候选之后未再修改。
- 任务文件仅Controller、新增DroppedFramesReuseTest及本文；初始两份脏文档不归本任务。回退为独立revert；本地提交和annotated恢复标签以task_guard finish成功输出为闭合凭证，不推送。
- 唯一下一动作：task_guard finish原子本地提交和恢复标签，不重跑成功检查。
