# C-TV-PERF-35 — 复用时间 OSD 的 Date 容器

## 范围与决策

- L1 / quick-fix，Lead直接执行，运行1/3；基线dev4 f753c62e566a7610469f1a172934ddcd32a47991。task_guard范围仅PlayerOsdController.java、新增PlayerOsdClockBindingTest.java与本文。原C16文档和上游评估文档两份初始脏文件受保护，不编辑/暂存。
- 目标：常驻/控制层两条时钟路径共用控制器实例内惰性Date；每次仍读System.currentTimeMillis，不缓存时刻/格式结果，保持已有SimpleDateFormat("HH:mm:ss", Locale.getDefault())和其时区语义。不改周期、显隐、样式、播放/采样、依赖或API，不操作设备。
- 当前PlayerOsdController.java:382–390两入口每次timeFormat.format(new Date())；每次可见时钟绑定有1个Date构造（入口互斥，不算成每秒2个）。只从UI render调用，既有SimpleDateFormat也是实例内串行使用。相邻C33已经建立controller范围对象复用，沿用最小模式。
- 方案：两个入口仍分别取得当前毫秒时间，调用私有formatTime(long now)，首次用new Date(now)，以后setTime(now)；沿用原timeFormat.format。比复用格式结果或按秒缓存更保守，能响应回拨与时间跳变。未显示时不创建Date，无全局共享或跨线程责任变更。
- 2026-12-01 01:27 CST（UTC+8）开始，预计01:36–01:41闭合；红绿/实现6–9分钟、回归/审查/提交3–5分钟。范围已锁定后先做测试。

## 验收与回退

- 真实view_player_osd与Controller、TextView；仅在测试中用SimpleDateFormat子类记录接收的Date身份/毫秒，实际format调用super，不替代绑定或伪造格式输出。旧两入口5次格式化应各收到5个Date，候选只1个；跨入口也共用单个。该红灯不得仅依赖新增helper不存在。
- 固定UTC输入验证跨秒、跨午夜、回拨，另用GMT+08与非默认Locale验证原格式规则。helper边界直接传long；绑定显隐/控制层强制时间仍走真实两个入口。Date仅是可变容器，不能使用上次时间或全局实例。
- 唯一最终ARMv7定向Gradle测试选择新增时钟、颜色/标题/诊断/屏显契约；无全ABI/设备。只计Date构造点复用，不测量其它formatter内部、String分配或CPU/帧率。
- 无布局/样式变化，属于逻辑-only；显示规则由逐字符/显隐断言验证，不需要UI截图。成功task_guard finish本地原子提交与annotated recovery标签，不推送；单独revert回退。

## 实施与最终验收

- 生产只有一个惰性Date字段和formatTime(long now)；两条原入口每次仍读取System.currentTimeMillis，再用new Date(now)或setTime(now)更新可变容器，调用原timeFormat。没有缓存时间/字符串，时区、Locale、文字、显隐和1秒循环不变，没有公共API/跨模块/设备变更。
- 有效红灯来自3个真实入口对象身份用例：常驻、控制层各5次绑定分别收到5个Date，交替6次收到6个，期望均为1；显隐用例通过。原实现另有2个固定输入用例因formatTime尚不存在未能执行，不算作有效行为红灯或产品错误。证据F:/temp/webhtv-tvperf/osd-clock-stage/c35-red.log/xml，首轮2分28秒。
- 首次候选回归45项中44项通过；唯一失败用例错误假设Robolectric nanoTime能替代本Java路径的实际wall clock，期望23:59:59但得到实际17:37:12。未改生产行为迎合假时钟；测试改为在实际绑定前后记录System.currentTimeMillis并检查送到格式器的毫秒值位于此范围，先用formatAt(0)覆盖旧缓存时刻，验证两个入口都再次读取新时刻。固定输入午夜/回拨用例保留且通过。
- 最终纠正后的时钟suite命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdClockBindingTest --offline --console=plain；46秒退出0，新鲜XML为7 tests/0 failures/0 errors/0 skipped。日志F:/temp/webhtv-tvperf/osd-clock-stage/c35-clock-final.log/xml。
- 同一未再修改的生产候选，前次联合命令另外6 suites已通过38项：PlayerOsdTextColorBindingTest(4)、PlayerOsdRatioFormatTest(2)、PlayerOsdDiagnosticsTextBindingTest(7)、PlayerOsdDiagnosticsBoundsTest(5)、PlayerOsdTitleBindingTest(6)、PlayerDisplaySettingSyncTest(14)。其日志c35-green-acceptance.log和green-TEST-*.xml保留，不重跑成功suite。因此验收为7项最终时钟＋38项既有屏显回归，合计45项；不是最后单次命令跑45项。
- 最终真实入口5次绑定均调用原SimpleDateFormat实际format 5次，Date身份仅1个；两入口交替也共用1个。读取真实毫秒样本：常驻before=1796060416070、sample=1796060416071、after=1796060416071；控制层before/sample/after均1796060416072。测试中RecordingFormat只观察Date并调用super，不伪造输出或重写输入。
- 固定UTC输入分别验证86399000→23:59:59、86400000→00:00:00、86401000→00:00:01、86398000回拨→23:59:58；GMT+08与Germany格式器保留原配置。关闭常驻时不format，控制层强制显示、恢复常驻也通过。
- 2026-12-01 01:40 CST Lead审查最终diff和测试契约，git diff --check通过。旧时刻缓存/两入口分开缓存/显示开关风险已通过实际值与身份测试处理；假时钟失败已改为明确真实墙钟与固定输入分层验证，无未处理产品缺陷。没有布局/样式变化，为逻辑-only，无额外UI截图要求。
- 收益只针对传入SimpleDateFormat的Date容器：5次稳定显示绑定由5个不同对象变1个；每Controller首次显示创建1次，后续本两调用点不再new Date。formatter内部及String等其他分配未测，不能折算CPU、掉帧、功耗或电视整体提速。
- 两份初始脏文档继续受guard保护，任务仅三文件。构建较估计偏慢且时钟适配增加一次必要验证；无可选扩展、全ABI或设备操作，不单独打包/安装，不推送。

## Recovery anchor

- C35运行1/3，最小生产修正、最终时钟7/7和同生产候选相邻回归38/38均通过；Lead于01:40完成最终差异审查，只待本地原子闭合。
- 任务文件仅PlayerOsdController.java、PlayerOsdClockBindingTest.java及本文；测试失败原因和修正均如上保留，不忽略任何失败。回退为独立revert本项。
- 提交与annotated recovery tag以task_guard finish成功输出为闭合凭证，不推送。
- 唯一下一动作：task_guard finish完成原子提交和恢复标签，不重跑已通过测试。
