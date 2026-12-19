# C-TV-PERF-33 — 复用诊断网络保护倍速格式器

## 范围与取舍

- L1 / quick-fix，Lead直接执行，运行1/3；dev4基线 5c6b2f5f81fb4fa87f786c0a5b1fe934143624e4。仅允许 PlayerOsdController.java、新增 PlayerOsdRatioFormatTest.java、本文三个路径；task_guard已锁定。原上游评估文档与C16旧脏文档受保护，不碰不暂存。
- 唯一生产调用位于 PlayerOsdController.java:421 的诊断绑定路径；getDiagnostics(:982)每次为网络保护“可支撑”和“当前”两数分别 new DecimalFormat("0.00x")(:1000–1001)。相邻格式器已按控制器实例字段复用(:132–136)。UI render循环约每秒驱动，诊断面板可见时重复构造两个格式器对象。
- 改为Controller实例懒建一个DecimalFormat并用于两种比率；调用前比较Locale.getDefault，locale切换就新建，以保留原来每次new DecimalFormat对默认locale动态取值的语义。仍对每次最新样本重新format，格式文本保持“0.00x”pattern及逐字符输出。不改变采样、播放、诊断周期、UI样式或接口；单一私有调用路径顺序复用，符合DecimalFormat非线程安全约束。
- 不做全局静态formatter（会跨UI线程共享非线程安全对象）；不抽公共format服务或缓存已格式字符串。每次刷新减少的是明确的两个formatter对象构造，输出String仍需生成。没有跨模块/API/依赖/产品决策。
- 2026-12-01 00:41 CST（UTC+8）开始；因收敛证据与红绿验证，00:54完成验收，仍在预计00:52–00:58闭合窗口内。

## 验收与回退

- 红灯先写真实PlayerOsdController实例行为测试：Locale.US和Germany的格式文本、同一Locale下复用相同的真实controller formatter对象、Locale改变后刷新formatter且后续复用。旧实现两项均在期望的“必须使用controller实例formatter”断言处失败，无编译或环境错误。日志与XML：F:/temp/webhtv-tvperf/ratio-format-stage/c33-red.log、c33-red.xml。
- 最小实现：controller惰性持有DecimalFormat及其Locale；同一个私有formatNetworkProtectionRatio接收并格式化每轮两个最新float值；Locale发生变化时新建，以维持原默认区域行为。最终差异审查确认getDiagnostics两处都调用同一个被测helper，其他诊断读取、CPU/网络采样及UI刷新未变。
- 最终唯一Gradle测试命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdRatioFormatTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDiagnosticsTextBindingTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDiagnosticsBoundsTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdTitleBindingTest --tests com.fongmi.android.tv.player.PlaybackSpeedMeterTest --offline --console=plain。耗时51秒，退出0；本次生成的5份新鲜XML共43项，失败/错误/跳过均0。仓外日志F:/temp/webhtv-tvperf/ratio-format-stage/c33-green-acceptance.log及green-TEST-*.xml。
- 逐项输出通过：US 1.2→1.20x / 0.85→0.85x / HALF_EVEN 1.235→1.24x；Germany 1.25→1,25x / 0.85→0,85x；Locale从US变Germany后对象替换，稳定后对象身份不变。测试在After中恢复全局Locale。
- 收益边界：稳定Locale、每次诊断绑定的2个DecimalFormat构造降为每个Controller该Locale初始化/变化时1个，后续诊断刷新为0个新ratio formatter对象；被格式化的字符串仍照常分配，其他getDiagnostics分配完全未计量。不能外推CPU、帧率、功耗或整机平均提速。
- 逻辑与文本结果逐值不变，无布局/样式更改，不需截图门槛。Lead于00:54检查最终差异；git diff --check通过，守卫保护两份初始dirty文档，未发现未路由风险。不操作设备、不打包/安装、不推送。

## Recovery anchor

- C33运行1/3，生产最小修改与43/43相关回归均通过，Locale语义已验证，Lead最终差异审查完成；只待task_guard本地原子闭合。
- 任务文件只有PlayerOsdController.java、PlayerOsdRatioFormatTest.java和本文；原有脏文件不归本任务。
- 回退：独立revert本任务提交；本地提交及annotated recovery tag以task_guard finish成功输出为闭合凭证，不推送。
- 唯一下一动作：task_guard finish原子本地提交和唯一恢复标签，之后不重复通过的回归。
