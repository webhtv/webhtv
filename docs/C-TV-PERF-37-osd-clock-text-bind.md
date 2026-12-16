# C-TV-PERF-37 — 避免时间 OSD 重复绑定相同文字

## 范围与决策

- L1 / quick-fix，Lead直接执行，运行1/3。dev4基线 bd22f0a960a1aab449d40b24922654319dfc0688；task_guard锁定 PlayerOsdController.java、新增 PlayerOsdClockTextBindingTest.java、本文。初始脏文件 docs/C-TV-PERF-16-detail-overlap.md 和 docs/upstream-player-dependency-merge-assessment-2026-08-20.md 受保护，不编辑、暂存或提交。
- 完成标准：常驻与控制层两条时间入口最终输出与当前TextView文字相同时不重复setText；每次可见绑定仍读取System.currentTimeMillis并走原formatTime/Date复用和格式器，不改秒级刷新、时区、格式、显隐、布局、播放或遥控行为。
- 本轮沿用已建立的本地设计 PlayerOsdController.java:370、412、437–438 的TextUtils.equals当前View文字判断，属于局部同型补全；不引入按秒缓存、全局状态、依赖、接口或新的优化机制。无需扩展到上游/原生播放器研究。
- 两入口当前在 :389–397 无条件setText；同一秒多次render/切换控制层可能得到相同输出。普通每秒内容变化时仍必须setText，不能宣称每秒刷新普遍可省。
- 不改动方案保留冗余通知；缓存上一条格式结果会漏掉外部改写；采用比较View实际文字的最小方案。所有当前时间和最新格式化结果仍每次取得，省掉的仅是相同内容的setter。
- 2026-12-01 09:53 CST（UTC+8）声明范围，目标10:03–10:09；红绿/实现7–11分钟、验收及本地闭合3–5分钟。不推送、不单独打包/安装APK、不操作设备。

## 验证设计

- 新测试使用真实view_player_osd、Controller和TextView/TextWatcher。测试注入SimpleDateFormat子类，使用合法的literal pattern固定最终显示内容，并仍调用super.format处理传入Date；只是隔离同一秒的输入，避免依赖真实时间恰好未跨秒，不替代绑定或伪造TextWatcher通知。
- 失败应由真实重复setText造成通知数过多；移除任一入口等值判断应被对应稳定绑定/预填充用例捕获。把View比较改成缓存字符串应被外部改写/清空用例捕获。把取时或format跳过应被C35实际毫秒与本轮format计数捕获。
- 本轮显示变化样例23:59:59、00:00:00、00:00:01、23:59:58是受控格式输出，不是本轮新测真实午夜；C35既有固定毫秒测试负责格式化午夜/回拨与时区，两个入口真实取时也由C35验证。
- 新用例覆盖两个入口各5次相同绑定、交替入口、变化与重复、外部修改/清空、已有相等CharSequence、关闭常驻与控制层强制时间、隐藏恢复；最终回归同时选择C35与相邻OSD/屏显设置。
- 逻辑-only，同样内容不再次赋值，无布局/样式/文案变化，不要求UI截图。收益只按受控文本通知计数描述，不换算CPU、帧率、功耗或整机提速。
- 回退：独立revert本任务提交；验证成功后task_guard finish原子本地提交并创建annotated recovery标签，不推送。

## 实施与验收

- 有效红灯：2026-12-01 09:55 CST，旧生产实现在真实Robolectric View上的新增7项测试退出1，7失败/0错误/0跳过、用时27秒。常驻与控制层各5次相同绑定，文本通知各期望1、实测5；交替6次期望1、实测6；已有相等文字5次期望0、实测5。所有失败都在重复文本通知断言，无夹具/JNI错误。日志与新鲜XML为仓外证据目录下`c37-red.log`、`c37-red.xml`。
- 最小生产差异仅`setTopRight()`和`setTopRightForControls()`两处：仍逐次读取System.currentTimeMillis并调用原formatTime，取最终String与topRight.getText用TextUtils.equals比较，不同才setText。没有添加任何字段、缓存、helper或public API；formatTime、Date复用、时区、格式、1秒更新循环及显隐调用顺序完全不动。
- 联合回归命令：`./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdClockTextBindingTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdClockBindingTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdBottomBindingTest --offline --console=plain`。35秒退出0，3份本次生成的新鲜XML：新增时钟文字7、C35真实取时/格式/Date身份7、底部绑定7，共21/21通过、失败/错误/跳过0。日志`c37-green.log`、`green-TEST-*.xml`。
- 既有屏显设置另行验证：`./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --offline --console=plain`，23秒退出0，新鲜XML 14/14通过、失败/错误/跳过0；`c37-settings.log`、`settings-TEST-*.xml`。没有重跑前面已经通过的21项。因此是同一未再修改的生产候选合计35项通过，不是单次命令35项。
- 新套件XML实测常驻和控制层各`formats=5 notifications=1`，红灯对应各`notifications=5`；两入口交替6次合计通知1次；预先已有相同文字则5次绑定通知0次。受控格式输出变化、外部改写与清空、常驻关闭/恢复、控制层强制显示、INVISIBLE恢复均已通过。C35仍验证两个真实入口逐次读取墙钟及固定输入跨秒/午夜/回拨/时区。
- Lead最终diff验收：生产只上述两入口6行增加/2行删除；无布局/资源/设置/播放器改动，`git diff --check`通过；新测试均走真实Controller/TextView/TextWatcher，仅注入合法固定pattern格式器以隔离同一秒条件。没有需要前后截图的样式或布局变更。缓存漏恢复、跨入口重复赋值、时间不新鲜和显隐风险均由对应测试处理，未发现未处理产品缺陷。
- 已有构建输出含ARMv7定向任务的CXX5202单32位ABI警告及Gradle deprecated提示，属于所选既有构建配置，不是本轮新增失败；本轮不改ABI或构建脚本。
- 收益边界：仅同内容重复绑定的文本通知5→1；普通每秒文字变化时仍setText。每次仍格式化并生成字符串，不能宣称减少这些分配，也未测量CPU、实际布局帧数、帧率、功耗或电视整机收益。
- 证据目录：`F:/temp/webhtv-tvperf/osd-clock-text-stage/`。没有推送、独立打包/安装APK或设备操作。两份初始脏文档保持任务外，由guard闭合检查保护。

## Recovery anchor

- C37运行1/3；有效红灯、最终21项联合回归＋14项设置契约均通过，Lead最终diff验收完成。三任务文件为Controller、新增ClockTextBindingTest、本文；生产候选之后未再更改。
- 回退方式为独立revert本任务提交；本地提交与annotated recovery标签以task_guard finish成功输出为闭合凭证，不推送。
- 唯一下一动作：task_guard finish原子提交和恢复标签，不重跑已通过的检查。
