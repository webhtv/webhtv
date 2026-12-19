# C-TV-PERF-52 — 同轮诊断共用Exo掉帧率

## 范围与最小设计

- L1 / quick-fix，Lead直接执行，运行1/3；dev4基线f7ad93d0fb83b72a53aaf75b887d7870ef778c18。允许路径仅PlayerOsdController.java、新增PlayerOsdDroppedRateReuseTest.java、本文。task_guard已启动并保护原有docs/C-TV-PERF-16-detail-overlap.md和docs/upstream-player-dependency-merge-assessment-2026-08-20.md。
- 2026-12-01 19:13 CST（UTC+8）定界；红绿及实现10–16分钟，验收及本地闭合3–4分钟，目标19:26–19:33。无设备操作、推送、APK独立打包或安装。
- 完成标准：Exo在原播放行附近读取一次原始掉帧率并传给私有文字/结论方法。下一轮重新读取，非Exo不查Exo率。保留playTimeMs的原有懒读取位置、30000ms分界、原始double >= 4.0判断、短播放期原始掉帧数>=60判断、文案格式和结论优先级。
- 证据：PlayerOsdController.java:1126播放行读取droppedFramesPerSecond，:1141满30秒时结论再次读取；方法仅本类调用，无测试反射调用这两个私有方法。PlaybackAnalyticsListener.java:163–164读取当前单调时钟后委托；DroppedFrameAccounting.java:88–101同步读取播放时长、计算totalDroppedFrames*1000d/measuredMs，无统计推进副作用。
- 沿用C47/C50/C51同轮原始数值复用；不跨轮缓存、不复用显示四舍五入值、不移动playTimeMs到提前返回前、不改统计器或公共API。保持不变继续重复读取；跨轮缓存可能陈旧，均不采用。现有设计局部优化，不扩展上游依赖或外部设计研究。

## 验证与回退

- 新测试真实执行setDiagnosticsPanel/getDiagnostics/掉帧文字与结论绑定，计数边界为PlayerManager/PlaybackAnalyticsListener；GPU/resource/Controller采样Shadow复用C38，其他诊断路径真实执行。独立手写文字与结论期望，不替换被测判断。
- 七项覆盖：5次Exo满30秒掉帧率查询10→5；3.96显示4.0但不触发>=4.0结论，4.0/4.1/0变化实时更新；29999ms使用59/60原始计数；非Exo查询0；切内核无缓存；音频失败优先、playTimeMs仍懒读取；隐藏/关闭/controlsVisible/无player不读取、恢复最新数值。
- ARMv7定向回归新掉帧率、C47掉帧计数、C50加载、C51播放状态、C40音频、DroppedFrameAccounting及屏显设置。无全ABI/设备验证，无布局样式变更，不要求视觉前后图。
- 收益只计原先到达满30秒掉帧结论分支的重复率查询；早退/短播放期原本一次不重复算收益。不声称CPU、帧率、功耗、getter耗时或整机提升。完成后guard finish本地原子提交及annotated恢复标签，独立revert回退。

## 实施与最终验收

- 有效旧版红灯7项中2通过、5项预期查询计数AssertionError，错误/跳过0；127秒。满30秒5次刷新率查询10次（期望5）、变化4轮8次（期望4）、隐藏恢复2（期望1）、音频失败恢复3（期望2）、切换内核4（期望2）。文字/优先级/原始率阈值断言通过，短播放和非Exo用例通过，无夹具错误。证据c52-red.log、c52-red.xml。
- 生产只在原播放行位置附近读取Exo原始double并传给文字、结论及掉帧判断三个私有方法，playTimeMs原有懒读取位置不动。没有新字段、公共API、跨轮缓存或统计器修改，不改诊断提前返回顺序。
- 最终唯一绿灯命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDroppedRateReuseTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDroppedFramesReuseTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdLoadingStateTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdPlaybackStateTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdAudioReadTest --tests com.fongmi.android.tv.player.exo.DroppedFrameAccountingTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --offline --console=plain。266秒退出0，BUILD SUCCESSFUL；7份开始时间后生成的新鲜XML，掉帧率7、掉帧计数6、加载6、播放状态7、音频4、统计器8、屏显设置14，共52/52通过，失败/错误/跳过0。证据c52-green.log、c52-green-start.txt与green-TEST-*.xml。
- 新套件实测Exo满30秒连续5次刷新rateReads=5，旧版10；playTimeReads仍为5，下一轮继续读新值。3.96显示4.0但结论正常，4.0与4.1触发告警，随后0恢复正常，判断不使用显示舍入值。29999ms仍按59/60原始计数边界，不用率判断。IJK/MPV/系统率及播放时长查询均0。
- 音频失败时仍显示本轮率，但结论提前返回，playTimeMs不读；恢复后读取最新率及原时长。Exo/MPV往返不缓存；隐藏/关闭/控制栏显示/无player不查询，恢复时读取最新率。相邻计数复用、加载、播放状态、音频及统计器回归通过。
- Lead于2026-12-01 19:23 CST审查最终生产diff、新测试边界、静态snapshot/locale/设置及计数恢复、7份本轮XML后接受；scoped git diff --check通过。范围仍仅三任务文件，原有两份脏文档由guard保护。状态陈旧、显示舍入误用于判断、30秒切换/原始计数、提前返回优先级及Shadow隔离风险均经局部设计与行为验证处理，未发现未处理的新产品缺陷。
- 生产候选通过后未再修改，不重复运行成功检查；没有测试环境或夹具失败。既有API/Gradle弃用提示不属本次范围，不改构建/依赖。不操作设备、独立打包/安装APK或推送；纯逻辑数据复用，不改变布局样式，无视觉前后图要求。
- 收益为原先到达满30秒掉帧结论分支的率查询10→5；早退、短播放期原本一次，不重复计算收益。测试替换analytics数据边界用于计数与阈值控制，不作为锁耗时/真实CPU基准；原统计器8项独立回归通过，未测CPU、帧率、功耗或整机收益。完整证据目录F:/temp/webhtv-tvperf/dropped-rate-stage/。

## Recovery anchor

- C52运行1/3；有效红灯、最终52/52回归及Lead差异验收完成，无未验证生产编辑或未处理新缺陷。
- 三任务文件仅Controller、新增DroppedRateReuseTest及本文；两份初始脏文档不属于任务。基线f7ad93d0fb83b72a53aaf75b887d7870ef778c18，独立revert回退；提交和annotated恢复标签以task_guard finish成功输出为闭合凭证。
- 唯一下一动作：task_guard finish原子本地提交和恢复标签，不重跑成功检查。
