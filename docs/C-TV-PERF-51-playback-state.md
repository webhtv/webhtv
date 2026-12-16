# C-TV-PERF-51 — 同轮诊断共用播放状态

## 范围与最小设计

- L1 / quick-fix，Lead直接执行，运行1/3；dev4基线e97766c3f230de101caf96453febdcf1b00375d2。允许路径仅PlayerOsdController.java、新增PlayerOsdPlaybackStateTest.java、本文；task_guard已启动，保护初始脏文件docs/C-TV-PERF-16-detail-overlap.md和docs/upstream-player-dependency-merge-assessment-2026-08-20.md。
- 2026-12-01 18:51 CST（UTC+8）定界；红绿/实现10–16分钟，验收/本地闭合3–4分钟，目标19:04–19:11。不操作设备、不推送、不独立打包或安装APK。
- 完成标准：每轮getDiagnostics在原位置读取一次getPlaybackState，播放行与私有getDiagnosis的Exo未选中音轨判断共用该值；下一轮重新读取。保留STATE_READY限制、音轨条件、错误优先级、读取顺序与显隐，不改选轨或刷新周期。
- 证据：PlayerOsdController.java:1013播放行读取，:1148满足Exo/有音轨/未选中/snapshot无音频格式时再次读取；该私有getDiagnosis只有本类调用。PlayerManager.java:585–586仅委托播放器返回状态，没有采样副作用。
- 沿用C50同轮局部变量与私有传参模式，现有设计的局部优化；不新增字段/helper/API，不跨轮缓存，不改判断顺序。不变方案保留重复读取；缓存方案会陈旧，均不采用；不扩展到外部设计研究或上游依赖改造。

## 验证与回退

- 新测试运行真实setDiagnosticsPanel/getDiagnostics/getDiagnosis与TextView，只替换PlayerManager外部数据边界，并复用C38已有Controller/GPU/resource采样Shadow。analytics快照/locale/屏显设置保存恢复。
- 独立手写文字和结论期望；覆盖5次Exo未选中音轨绑定读取10→5、IDLE/BUFFERING/READY/ENDED切换、选中/无音轨/已有snapshot音频格式、非Exo、音频失败/播放器错误/不支持轨优先、state先于loading、隐藏恢复。
- 回归选择新播放状态、C50加载、C47掉帧、C42轨道、C40音频、屏显设置；ARMv7定向单测，不跑全ABI或设备。纯逻辑局部复用无布局样式变化，不需要视觉前后图。
- 收益仅为原先到达第二getter的Exo未选中音轨路径；其他路径原本一次不重复计收益。未测CPU、帧率、getter耗时或整机收益。完成后task_guard finish原子本地提交/annotated恢复标签，可独立revert回退。

## 实施与最终验收

- 有效旧版红灯：7项中非Exo通过，其余6项均仅重复getter次数/顺序AssertionError，错误/跳过0，构建220秒。5次Exo刷新状态读取10次（期望5），状态切换也10次，轨道条件及错误恢复各5次（期望4），隐藏恢复2次（期望1），顺序state/loading/state（期望state/loading）。文字/结论先行断言通过，无夹具错误。证据c51-red.log、c51-red.xml。
- 生产仅四处局部替换：原位置取得int playbackState并转为原文字、传给唯一私有getDiagnosis调用及签名、替换结论内重复getter。无新增字段、helper、公共API或跨轮缓存，不改选轨、诊断分支顺序、刷新周期或播放行为。
- 最终唯一绿灯命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdPlaybackStateTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdLoadingStateTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDroppedFramesReuseTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdTrackSnapshotTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdAudioReadTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --offline --console=plain。451秒退出0，BUILD SUCCESSFUL；开始时间后生成的6份新鲜XML：播放状态7、加载6、掉帧6、轨道6、音频4、屏显设置14，共43/43通过，失败/错误/跳过均0。证据c51-green.log、c51-green-start.txt与green-TEST-*.xml。
- 新套件实测Exo未选中音轨连续5次绑定stateReads=5（旧版10）；每轮IDLE/BUFFERING/READY/ENDED状态变化立即体现在播放行，只有READY触发未选中警告。音轨选中/无音轨/已有snapshot音频格式仍排除该警告；非Exo仍按原规则。音频失败、播放器错误、不支持音轨优先级不变，解除后恢复最新结论。隐藏/关闭/controlsVisible/无player不读取，恢复时只读一次；state先于loading。
- Lead于2026-12-01 19:07 CST审查最终生产diff、测试数据边界/静态状态恢复及本轮XML，接受；scoped git diff --check通过。仅原定三个任务文件；两份初始脏文档由guard保护。状态陈旧、音轨误判、错误优先级和共享Shadow隔离风险均通过局部设计及行为回归处理，未发现未处理的新产品缺陷。
- 首次Git Bash常见路径不存在，尚未运行guard或编辑；根据实际git.exe位置改用G:/Git/bin/bash.exe后启动成功。shell无rg的检查改用原生Select-String完成，不引入工具/配置变更。红绿过程无测试环境失败；既有API/Gradle弃用提示不属本次范围，不改构建或依赖。最终生产候选通过后未再修改，也不重复运行成功检查。
- 收益限原先到达第二次读取的Exo未选中音轨路径getPlaybackState 10→5；其他路径原本一次不重复计收益。未测getter耗时、CPU、帧率、功耗或整机收益。纯逻辑复用无布局/样式变化，无视觉前后图要求。不推送、不独立打包/安装APK、不操作设备。
- 仓外完整证据目录：F:/temp/webhtv-tvperf/playback-state-stage/。

## Recovery anchor

- C51运行1/3；有效旧版红灯、最终43/43回归、Lead差异验收与范围记录均完成，无未验证生产改动或未处理新缺陷。
- 三任务文件仅Controller、新增PlaybackStateTest及本文；原有两份脏文档不归本任务。基线e97766c3f230de101caf96453febdcf1b00375d2，独立revert回退；本地提交和annotated恢复标签以task_guard finish成功输出为闭合凭证。
- 唯一下一动作：task_guard finish原子本地提交和恢复标签，不重跑成功检查。
