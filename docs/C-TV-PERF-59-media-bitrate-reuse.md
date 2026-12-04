# C-TV-PERF-59 — 网络诊断总码率每个格式只解析一次

## 范围与最小设计

- L1 / quick-fix，Lead直接执行，运行1/3。dev4基线da845fd77e07c01b0175487702d3e2702ea98469。允许路径仅PlayerOsdController.java、新增PlayerOsdMediaBitrateReuseTest.java、本文。guard已启动保护docs/C-TV-PERF-16-detail-overlap.md和docs/upstream-player-dependency-merge-assessment-2026-08-20.md。
- 2026-12-01 22:10 CST（UTC+8）定界；红绿/实现8–14分钟，验收/本地闭合3–4分钟，目标22:21–22:28。无设备操作、独立打包/安装APK或推送。命令--offline --no-build-cache规避既有共享缓存锁，不改构建配置。
- 完成标准：getMediaBitrate对非null视频/音频Format各调用一次formatBitrateValue，使用局部int结果作正数判定并累加到原long总量。null仍不调用解析，不改变bitrate/averageBitrate/peakBitrate优先级、零/未知处理、网络结论130%严格边界或提前返回位置。
- 证据：Controller.java:1543–1547正码率两次解析用于判断与累加，:1550–1555解析仅查询不可变Format字段；:1160–1162仅远程网络结论读取总量。沿用C44/C51本轮局部结果复用，不改helper公共接口、统计器、播放器、源码格式或跨轮缓存。
- 不改保留重复解析；局部变量最小且不移动责任，采用；整体缓存码率或调整网络估算来源会扩大契约，不采用。视频详情用于DolbyVision和解码标签，不能仅凭解码器名存在跳过，本轮已排除。模式去重等其他候选未编辑。

## 验证与回退

- 七项真实解析/求和与绑定：观察器直通formatBitrateValue和getMediaBitrate，计数只包围总量计算，不混入视频/音频显示解析；5轮正值总量解析20→10；null/零/未知不变且null不解析；平均/峰值/两者值优先级及两个INT_MAX相加为4294967294；新Format立即更新；真实网络结论1559999/1560000/1560001边界及新音频码率；隐藏/本地不求和，恢复最新来源。
- PlayerManager数据边界隔离、真实TextView绑定及真实网络结论；GPU/resource采样Shadow复用C38。analytics snapshot/locale/屏显设置保存恢复，不替换被测判断或码率结果。
- 最终ARMv7：新总码率7、C56格式13、C50加载6、C38网络保护5、屏显设置14；不全ABI或设备。纯逻辑局部复用，无布局样式变化，无视觉前后图要求。
- 收益只计总量计算中的重复解析，不声称CPU、帧率、getter耗时或整机收益。guard finish原子本地提交及annotated恢复标签，可独立revert回退。

## 实施与最终验收

- 有效旧版红灯82秒：7项中2通过，5项仅预期解析次数AssertionError，错误/跳过0。5次正码率求和解析20次（期望10）；混合null/未知/零解析8（期望6）；平均/峰值及大数求和12（期望6）；新格式4次求和8（期望4）；真实网络4轮16（期望8）。先行总量、码率优先级、long大数及网络结论边界断言通过；真实观察器校准和隐藏/本地用例通过，无夹具错误。证据c59-red.log、c59-red.xml。
- 生产最终diff仅将非null视频/音频各自的formatBitrateValue结果放入局部int，复用作正数判定与原long累加。视频先音频、null不解析、零/未知忽略不变；解析器本体和网络结论条件/优先级未改，没有字段缓存、公共API或跨模块职责变更。
- 最终唯一绿灯命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdMediaBitrateReuseTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdFormatReuseTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdLoadingStateTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdNetworkStrategyTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --offline --no-build-cache --console=plain。193秒退出0，BUILD SUCCESSFUL；5份开始时间后生成的新鲜XML：总码率7、格式13、加载6、网络保护5、屏显设置14，共45/45通过，失败/错误/跳过0。证据c59-green.log、c59-green-start.txt、green-TEST-*.xml。
- 真实方法观察器实测5次音视频正码率求和parses=10，旧版20；每轮按video/audio顺序各解析一次。平均、峰值、两者同时有效时的原优先级和总量均保持；两个INT_MAX相加仍为4294967294，避免int溢出。混合null/未知/零值保留原总量，null不调用解析；下一次传入新Format立即更新，无跨轮缓存。
- 真实诊断网络结论中，总码率1200000时可用码率1559999触发警告，1560000及1560001不触发；新音频码率改变后结论即时变化。隐藏/关闭/控制栏/无player不求和，本地排除网络总量判断，恢复远程使用原来源。计数只覆盖getMediaBitrate内部，不混入显示/其他诊断的解析。
- Lead于2026-12-01 22:24 CST接受：已审查最终生产diff、新测试直通观察器的insideSum try/finally恢复、原analytics snapshot/locale/屏显设置恢复，以及五份新鲜报告；scoped git diff --check通过。仍仅原定三任务文件，两份初始脏文档由guard保护。码率来源/正值判定、整数溢出、网络130%严格边界、状态陈旧和测试隔离风险均经局部设计及行为回归处理，未发现本轮未处理的新产品缺陷。
- 红绿无测试环境或夹具失败；最终构建3分12秒，通过后生产和测试未再修改，不重复运行成功检查。单次--no-build-cache继续避开既有共享缓存锁，未改构建配置；已有API/Gradle弃用提示不属本范围。纯逻辑局部复用，无布局样式变化，无视觉前后图要求。
- 收益仅总量计算中的正码率重复解析20→10，零/未知值原本各一次、不重复计收益；解析器只读取Format字段，不声称降低真实CPU、帧率、功耗、网络耗时或整机负载。未推送、未独立打包/安装APK、未操作设备。完整仓外证据目录F:/temp/webhtv-tvperf/media-bitrate-stage/。

## Recovery anchor

- C59运行1/3：有效红灯、最终45/45回归及Lead验收完成，无未验证生产编辑或未处理新缺陷。
- 三文件仅Controller、新增MediaBitrateReuseTest及本文；基线da845fd77e07c01b0175487702d3e2702ea98469，两份初始脏文档不归本任务。独立revert回退；提交及annotated恢复标签以task_guard finish成功输出为闭合凭证。
- 唯一下一动作：task_guard finish原子本地提交及恢复标签，不重跑成功检查。
