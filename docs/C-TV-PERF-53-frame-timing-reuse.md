# C-TV-PERF-53 — 帧调度诊断复用实验快照内帧时序

## 范围与最小设计

- L1 / quick-fix，Lead直接执行，运行1/3。dev4基线567e025b55f2d4e5dca7da5e2c9eec751befe946。仅允许PlayerOsdController.java、新增PlayerOsdFrameTimingReuseTest.java、本文。guard已启动保护docs/C-TV-PERF-16-detail-overlap.md及docs/upstream-player-dependency-merge-assessment-2026-08-20.md，不修改或暂存。
- 2026-12-01 19:32 CST（UTC+8）定界；测试/实现11–17分钟、验收及闭合3–4分钟，目标19:46–19:53。不推送、不操作设备、不独立打包/安装APK。
- 完成标准：summarizeFrameTiming直接读取本轮getFrameSchedulingExperimentSnapshot返回的timing()，不再提前额外调用getFrameTimingSnapshot。每轮仍重新取得实验及帧时序数据；诊断内容、优先级、A/B显示和阈值、采样频率不变。不改统计器、调度设置、公共API或跨模块职责。
- 证据：Controller.java:1498–1500先读独立timing再读experiment。PlaybackAnalyticsListener.java:173–178的experiment getter已调用FRAME_TIMING_METRICS.snapshot()，:147–148独立getter调用同一统计器。ExoFrameSchedulingExperimentMetrics.java:235、269–270保存timing且保证非null；ExoFrameTimingMetrics.java:125–134计算均值并创建Snapshot及四个分桶快照，只读统计数据。
- 沿用C41/C42已有同轮快照复用方式：只把timing来源改为experiment.timing()。保持不变有两次快照；跨轮缓存有陈旧风险，不采用。设计已由本地不可变record契约确立，不新增抽象，不扩展上游/外部研究。

## 验证与回退

- 六项真实TextView诊断绑定及一项真实snapshot观察器校准（共7项：校准、5次绑定、优先级变化、抖动边界、A/B变化、内核切换、隐藏恢复）。观察器直接调用真实ExoFrameTimingMetrics.snapshot，analytics两个getter和experiment snapshot构造均真实执行。保存恢复全部被测试修改的统计字段、实验决策、analytics snapshot、locale和屏显设置；GPU/resource/controller采样Shadow复用既有C38。
- 红灯应证明5次Exo绑定生成10份帧时序快照，优化后5份；断言真实文字与错误>释放滞后>批次滞后>抖动优先级、4999/5000/5001us边界、无抖动采样排除、A/B开关/阈值、无数据行隐藏、非Exo不查询和恢复最新值。
- 最终ARMv7定向新帧时序、ExoFrameTimingMetrics、ExoFrameSchedulingExperimentMetrics、C52掉帧率、C51播放状态及屏显设置回归；不跑全ABI或设备。纯逻辑复用，无布局样式修改，无视觉前后图要求。
- 收益只计快照调用10→5及因此省去的快照构造路径，不声称CPU/帧率/锁耗时或整机收益。完成后guard finish原子本地提交与annotated恢复标签，可独立revert回退。

## 实施与最终验收

- 初次构建305秒因G:/GradleCache/caches/build-cache-1共享缓存锁超时，未执行测试。日志Owner PID 45408，与本轮daemon 66912不同；现场同时存在另一个F:/Workspace/webtv3/webhtv的Gradle打包进程。未进一步归因其他任务，未终止进程或删除锁，后续仅命令行--no-build-cache绕过共享构建缓存，不修改仓库/用户配置。证据c53-red.log。
- 绕过缓存后332秒：观察器调用真实snapshot校准通过，4项有效计数红灯（5次Exo绑定10份，A/B3轮6份，隐藏/内核恢复各2份）；两项先在预期文字5ms/6ms处失败，实际现有DecimalFormat("#.0")为5.0ms/6.0ms，非生产回归。仅修正这两条测试期望，重跑两项165秒后均仅快照计数红灯8/4、10/5，文字、边界和优先级断言通过，错误/跳过0。证据c53-red-nocache.log/xml、c53-red-format.log/xml。
- 生产最终diff仅移除独立getFrameTimingSnapshot读取，将timing赋值放到原experiment getter后并使用experiment.timing()；其他格式、判断、调用者、统计器、线程/采样和调度参数全部不动。不新增字段、helper或公共API，不跨刷新缓存。
- 最终唯一绿灯命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdFrameTimingReuseTest --tests com.fongmi.android.tv.player.exo.ExoFrameTimingMetricsTest --tests com.fongmi.android.tv.player.exo.ExoFrameSchedulingExperimentMetricsTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDroppedRateReuseTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdPlaybackStateTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --offline --no-build-cache --console=plain。180秒退出0，BUILD SUCCESSFUL；6份开始时间后生成的新鲜XML：帧时序复用7、帧时序统计器8、实验统计器4、掉帧率7、播放状态7、屏显设置14，共47/47通过，失败/错误/跳过0。证据c53-green.log、c53-green-start.txt和green-TEST-*.xml。
- 真实snapshot观察器实测连续5次Exo绑定生成5份帧时序快照，旧版10；analytics getter和experiment snapshot构造均真实执行，不用伪造统计器返回值代替快照路径。下一轮的新错误/滞后/抖动数据立即更新，错误>释放滞后>批次滞后>抖动优先级不变；4999us不显示，5000/5001us显示5.0ms，无采样不显示。A/B阈值、耗时推进开关及无警告时单独单位文字保持原行为；非Exo不采样，切回或隐藏恢复使用新值。
- Lead于2026-12-01 19:57 CST审查最终生产diff、测试观察器直通/校准、8个测试改写统计字段及实验决策的保存恢复、analytics snapshot/locale/设置恢复和本轮XML后接受；scoped git diff --check通过。三任务文件范围不变；两份初始脏文档继续由guard保护。快照为空由既有record非null契约处理，陈旧数据/优先级/抖动边界/静态状态泄漏均通过设计和行为验证处理。缓存锁已通过单次构建参数绕开，测试格式预期已修复复验，未发现未处理的新产品缺陷。
- 本轮超过19:46–19:53原目标，主要额外等待为缓存锁305秒及两条预期修正复验165秒。发现后停止可选工作，只完成必要回归及闭合。通过后生产和测试未再修改，不重复运行成功检查。既有API/Gradle弃用提示不属本轮范围，不改构建或依赖。
- 收益仅帧时序snapshot调用10→5及减少其内部均值/快照构造路径；未测真实CPU、帧率、功耗、锁耗时或整机收益。不改布局样式，无视觉前后图要求。未推送、未独立打包/安装APK、未操作设备。完整仓外证据目录F:/temp/webhtv-tvperf/frame-timing-stage/。

## Recovery anchor

- C53运行1/3：旧版有效红灯、最终47/47回归和Lead验收完成，无未验证生产编辑或未处理新缺陷。
- 三文件仅Controller、新增FrameTimingReuseTest及本文；基线567e025b55f2d4e5dca7da5e2c9eec751befe946，两份初始脏文档不属于任务。独立revert回退；提交及annotated恢复标签以task_guard finish成功输出为闭合凭证。
- 唯一下一动作：task_guard finish原子本地提交与恢复标签，不重跑成功检查。
