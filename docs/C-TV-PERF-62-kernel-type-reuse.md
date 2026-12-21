# C-TV-PERF-62 — 性能与预载文字共用本轮内核类型

## 范围与最小设计

- L1 / quick-fix，Lead直接执行，运行1/3；dev4基线39771468993107da0c61dda2c0d674affdb3bbf6。允许路径仅PlayerOsdController.java、扩展PlayerOsdLoadingStateTest.java、本文。task_guard已启动，保护docs/C-TV-PERF-16-detail-overlap.md及docs/upstream-player-dependency-merge-assessment-2026-08-20.md，不编辑/暂存。
- 2026-12-01 23:21 CST（UTC+8）定界；红绿/实现8–13分钟、验收/本地闭合3–4分钟，目标23:32–23:38。无推送、设备操作、独立打包/安装APK。构建继续用--offline --no-build-cache规避既有共享构建缓存锁，不改配置。
- 完成标准：getDiagnostics在原性能配置位置读取一次getPlayerType，以局部int给getProfileName及PreloadSetting.isPreload；下一轮仍重新读取当前类型，两设置入口每轮仍执行，顺序和参数来源不变。不缓存内核、profile、预载设置，不改播放器或显示文字。
- 证据：基线Controller.java:1076–1077性能和预载两条相邻语句各调用getPlayerType；PlayerManager.java:1032–1033仅返回playerType字段。PlaybackPerformanceSetting.java:221–232及PreloadSetting.java:29–30读取指定内核的配置，不改变PlayerManager的内核类型。本轮不修改设置的迁移、合并或读取逻辑。沿用C51/C59同轮局部结果复用，无公共接口或模块职责变化。
- 方案：不改保留两次字段读取；局部int为最小等价改变，采用；跨轮缓存会陈旧，不采用。屏幕模式字符串复制候选需要专门JVM分配基准，本轮不引入基准框架或修改该路径。

## 验证与回退

- 复用C50既有6项加载/缓冲真实绑定测试，新增4项共10项。播放器数据边界计数getPlayerType；ProfileObserver及PreloadObserver记录实参后Shadow.directlyOn调用真实设置方法，不伪造返回值，也不修改设置公共接口。
- 覆盖四内核各5轮getter10→5且两真实设置入口各5次收到该内核；EXO/MPV/IJK/系统/EXO往返下一轮参数更新；读取顺序kernel/profile/preload；隐藏/关闭/控制栏/无player不读取，恢复传入最新类型。原6项加载及raw buffer行为保留。
- 静态观察日志逐测试复位，analytics snapshot/locale/屏显设置原保存恢复保留。最终ARMv7：加载/内核10、C51播放状态7、C61重缓冲/空快照11、C38网络保护5、屏显设置14。不全ABI或设备；纯字段复用，无布局/样式变化，无视觉前后图要求。
- 收益仅每5轮getPlayerType字段读取10→5，两设置方法照常每轮执行；未测getter耗时、CPU、帧率、功耗或整机收益。通过后guard finish原子本地提交及annotated恢复标签，可独立revert回退。

## 实施与最终验收

- 有效旧版红灯69秒：原6项全部通过，新增4项仅getter次数/读取顺序AssertionError，错误/跳过0。五次绑定读取10次（期望5），切换内核五轮10次（期望5），隐藏恢复2次（期望1）；顺序kernel/profile/kernel/preload（期望kernel/profile/preload）。两个真实设置入口的实参与调用次数断言先行通过，无夹具错误。证据c62-red.log、c62-red.xml及start.txt。四内核旧版循环在首个Exo断言处退出，不冒称逐个测过旧版次数。
- 最终生产diff只在原性能读取位置新增局部int playerType，并给原getProfileName和isPreload两次设置读取复用。没有字段缓存、公共API、播放器/设置迁移/预载策略修改或跨模块职责变化；其他文字与拼接表达式不变。
- 最终唯一绿灯命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdLoadingStateTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdPlaybackStateTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdRebufferDurationTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdNetworkStrategyTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --offline --no-build-cache --console=plain。180秒退出0，BUILD SUCCESSFUL；5份开始时间后生成的新鲜XML：加载/内核10、播放状态7、重缓冲/空快照11、网络保护5、屏显设置14，共47/47通过，失败/错误/跳过0。证据c62-green.log、c62-green-start.txt、green-TEST-*.xml。
- 最终四内核各5次绑定getPlayerType=5，两个真实设置入口各5次收到对应内核；观察器直通原设置方法，不伪造profile或preload返回值。EXO/MPV/IJK/系统/EXO逐轮切换后两个入口立即收到新参数，无跨轮缓存。隐藏/关闭/控制栏/无player不读类型或这两项配置，恢复传入最新IJK；读取仍位于profile前，preload不再重读类型。
- 原6项加载/原始缓冲边界、错误优先级及其他相邻回归保留通过。新用例验证设置调用参数而非增加配置迁移/档位修改测试；设置算法未改变，本轮不声称新增设置行为或测速收益。
- Lead于2026-12-01 23:30 CST接受：最终生产/测试完整diff（保存c62-review.diff）、实际设置直通观察器、静态日志逐测试清空和原analytics snapshot/locale/屏显设置恢复，以及五份本轮新鲜报告均已审查；scoped git diff --check通过。三任务文件范围不变，两份初始脏文档由guard保护。
- 风险处理：内核切换后参数陈旧、两项配置使用不同内核、调用顺序变化、隐藏时多余读取以及测试静态日志泄漏均由局部快照设计和行为回归排除。未发现本轮未处理的新产品缺陷。屏幕模式字符串复制候选未改，不引入JVM分配基准或测试框架。
- 红绿无测试环境/夹具失败；通过后生产和测试未再修改，不重复成功检查。单次--offline --no-build-cache沿用既有共享缓存锁规避，不改构建配置；既有API/Gradle弃用提示不属本范围。纯字段读取局部复用无布局/样式变化，无视觉前后图要求。
- 收益仅5次刷新getPlayerType字段读取10→5，两项设置读取仍逐轮执行。该getter只返回已有playerType字段，不是引擎查询；未测getter耗时、CPU、帧率、功耗或整机收益。未推送、未独立打包/安装APK、未操作设备。完整仓外证据目录F:/temp/webhtv-tvperf/kernel-type-stage/。

## Recovery anchor

- C62运行1/3：有效红灯、最终47/47回归和Lead差异验收完成，无未验证生产编辑或未处理新缺陷。
- 三文件仅Controller、扩展LoadingStateTest及本文；基线39771468993107da0c61dda2c0d674affdb3bbf6，两份初始脏文档不归本任务。独立revert回退；提交及annotated恢复标签以task_guard finish成功输出为闭合凭证。
- 唯一下一动作：task_guard finish原子本地提交及恢复标签，不重跑成功检查。
