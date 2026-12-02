# C-TV-PERF-50 — 同轮诊断共用加载状态

## 范围与最小设计

- L1 / quick-fix，Lead直接执行，运行1/3；dev4基线20be0e47272a6579e5392e0ff9de518d6f3856ed。允许路径仅PlayerOsdController.java、新增PlayerOsdLoadingStateTest.java、本文。task_guard保护初始脏文件docs/C-TV-PERF-16-detail-overlap.md、docs/upstream-player-dependency-merge-assessment-2026-08-20.md，不编辑或暂存。
- 2026-12-01 18:14 CST（UTC+8）定界；红绿/实现7–11分钟、验收及本地闭合3–5分钟，目标18:24–18:30。不推送、不独立打包/安装APK、不操作设备。
- 完成标准：getDiagnostics原播放状态显示位置取一次isLoading，同轮私有getDiagnosis使用该值，不再为网络缓冲结论重读。下一轮仍重新读取，无跨刷新缓存。原始缓冲getNativeBufferedDuration与3000ms严格边界、结论优先级、本地源排除、播放文案/时序、采样和刷新频率不变。
- 当前证据：Controller.java:1013为播放行读取isLoading，:1160在getDiagnosis远程缓冲分支又读取一次；全类只有这两处isLoading调用，getDiagnosis只有一个本类调用者，既有tests无该私有方法反射接口。PlayerManager.java:848–849只委托播放器.isLoading，原始缓冲:819–820读当前位置/缓冲位置，不改变状态。本项不改engine或缓冲算法。
- 最小方案沿用C41/C42/C44/C47同轮局部状态复用。保留先读取并格式化getPlaybackState再取isLoading的顺序，局部boolean传给原私有结论函数；不新增字段/cache/helper或外部API。否决跨轮缓存，不动提前返回分支与原始缓冲getter懒读取，不扩展到其它状态优化或上游研究。

## 验证与回退

- 新六项真实执行setDiagnosticsPanel/getDiagnostics/getDiagnosis、缓冲判定与TextView；仅PlayerManager数据边界计数加载/原始缓冲/有效缓冲读取，采样Shadow复用C38，analytics snapshot保存恢复。独立手写播放文字和结论期望，不替代被测判定。
- 覆盖四内核远程5次加载/不加载状态10→5；下一轮false/true切换和新原始缓冲、2999/3000/3001ms边界（有效缓冲60s不能代替raw）、本地排除、音频失败优先与恢复、隐藏/关闭/无player。只在loading=true且原判断到达该分支时读取raw buffer；次数不因优化增加。
- 最终定向ARMv7新增加载6、C47掉帧、C46带宽、C45重缓冲、C44百分比、C42轨道、C40音频及屏显设置；不跑全ABI/设备。纯逻辑状态复用无布局样式变更，不要求视觉前后图。
- 收益只计原本到达第二读取的远程诊断路径isLoading10→5，早退结论/本地原本一次不重复算。未测CPU/帧率/功耗/整机收益。成功后task_guard finish原子本地提交及annotated恢复标签；独立revert回退，不推送。

## 实施与最终验收

- 有效旧版红灯：6项中1通过、5次预期AssertionError，0错误/跳过，120秒。远程5次绑定isLoading读取10（期望5），切换四轮及原始缓冲四轮各读取8（期望4），音频失败与恢复合计3（期望2），隐藏恢复2（期望1）；先行加载文字、结论和原始缓冲边界断言通过，本地源用例也通过，无夹具错误。证据c50-red.log、c50-red.xml。
- 生产仅在原播放状态位置取得当前轮boolean loading并传给唯一私有getDiagnosis调用；stateText仍先于isLoading，原始缓冲getter仍只在loading为真且到达该结论分支时读取。原3000ms阈值、结论提前返回顺序、片源分类及其他数据来源不变，无字段、跨轮缓存、helper、公共API或播放器/统计器/布局变更。
- 最终唯一绿灯命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdLoadingStateTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDroppedFramesReuseTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdBandwidthFallbackTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdRebufferDurationTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdBufferedPercentTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdTrackSnapshotTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdAudioReadTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --offline --console=plain。445秒退出0，8份开始时间后生成的新鲜XML：加载6、掉帧6、带宽7、重缓冲6、百分比5、轨道6、音频4、屏显设置14，共54/54通过，失败/错误/跳过0。证据c50-green.log、c50-green-start.txt及green-TEST-*.xml；成功后不重复运行。
- 新套件实测EXO/IJK/MPV/系统的远程加载和非加载场景，各连续5次刷新loadingReads=5；旧版首个EXO非加载场景红灯为10，其余最终循环覆盖不冒称逐个测过旧版基线。下一轮false/true切换立即更新，加载时才读原始缓冲，不加载时不读；无跨轮缓存。
- 原始缓冲0/2999ms保留缓冲偏少结论，3000/3001ms正常，即使有效缓冲显示为60秒也不替代原始缓冲判断。本地片源仍不作网络缓冲结论；音频失败仍优先，恢复后读最新原始缓冲。诊断关闭、控制栏显示、diagnosticsVisible=false或无player不读loading/raw buffer，恢复时各读一次。
- Lead于2026-12-01 18:33 CST审查最终生产diff、调用顺序和新鲜XML后接受，scoped git diff --check通过。仅原定三文件，两份初始脏文档继续由guard保护。状态陈旧、raw/effective缓冲混用、严格阈值、早退优先级及测试静态snapshot隔离风险均经局部设计和行为验证处理，无未处理新产品缺陷。
- 本轮超过原18:24–18:30目标，最终构建用时7分24秒；验证完成后只记录与闭合，不扩界或重复成功检查。不推断具体系统负载原因。本轮无夹具/环境失败；既有Gradle弃用提示不属本范围，不改构建或ABI。纯逻辑状态复用，不改布局样式，无视觉前后图要求。
- 收益只限原本到达第二次读取的远程诊断路径isLoading10→5；本地或提前返回结论原本可能只读一次，不重复算收益。原始缓冲计算和下一轮实时查询仍保留，未测getter耗时、CPU、帧率、功耗或整机提升。未推送、未独立打包/安装APK、未操作设备。
- 仓外证据目录：F:/temp/webhtv-tvperf/loading-state-stage/。

## Recovery anchor

- C50运行1/3；有效旧版红灯、最终54/54回归、Lead最终diff验收及边界记录均完成，生产候选之后未再修改。
- 三任务文件仅Controller、新增LoadingStateTest及本文；原有两份脏文档不归本任务。回退为独立revert；本地提交和annotated恢复标签以task_guard finish成功输出为闭合凭证，不推送。
- 唯一下一动作：task_guard finish原子本地提交和恢复标签，不重跑成功检查。
