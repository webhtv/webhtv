# C-TV-PERF-39 — 按网络行需要读取消费与吞吐指标

## 范围与最小设计

- L1 / quick-fix，Lead直接执行，运行1/3；dev4基线 d398e36408ab990c52f9cdee7be25d8f7246b450。允许路径仅PlayerOsdController.java、新增PlayerOsdNetworkMetricsTest.java、本文。guard保护原有脏文件C-TV-PERF-16-detail-overlap.md及upstream-player-dependency-merge-assessment-2026-08-20.md，不编辑或暂存。
- 2026-12-01 10:44 CST（UTC+8）定界，红绿与实现6–9分钟、回归/验收/本地闭合4–6分钟，目标10:54–10:59。不推送、不独立打包或安装APK、不操作设备。
- 完成标准：只有非本地Exo的网络行使用getNetworkProtectionStableThroughput/getNetworkProtectionConsumption时才读取；远程Exo仍逐次读取最新值。保留网络行内容、顺序、计算公式、片源分类、底层网络保护策略、监控采样及周期，不改公共API/依赖/播放参数。
- 当前PlayerOsdController.java:1020–1021无条件读取两个getter，:1033–1038只在远程Exo网络行消费这些值；本地只显示“本地文件 / 不检测网速”，非Exo只显示既有测速文字。PlayerManager.java:737–742分别按已有字段计算吞吐及消费，消费可能读取当前倍速，均不推进网络保护采样。
- 采用C38同方法中既有player.isExo()且!localSource条件，两个rate局部量初始为0，仅在已有分支中读取赋值，不引入缓存或新helper。无修改保留丢弃值；缓存结果有失效责任；在已存在的显示分支读取是最小、可回退的同型补全。
- 历史PlaybackSpeedMeter审计候选已由当前源码:106–146和既有sampleSkipsKernelWithoutAnIntervalAndStillAdvancesBothBaselines测试覆盖，不重复实施，也不采用历史记录作当前状态依据。
- 本项沿用既有局部惰性求值设计，不新增性能机制或外部契约，属于已建立设计的局部改动，不扩大到上游、API或架构研究。性能证据仅限getter调用数量，不宣称已查明设备瓶颈。

## 验证与回退

- 新套件真实调用setDiagnosticsPanel/getDiagnostics/row/网络行和TextView，仅shadow播放器数据边界计数getter以及禁用真实GPU/资源采样。移除惰性条件会使本地/非Exo5次绑定每getter各5次而不是0；缓存或错误省略Exo行会被远程新数值与source/kernel切换的文字断言捕获。
- 覆盖file/content/绝对路径本地Exo，远程IJK/MPV/系统，远程Exo消费/吞吐/余量文字与最新值，远程Exo→本地→远程MPV→远程Exo。测试仅四项，新鲜红灯须为调用次数断言而非夹具错误。
- 最终ARMv7定向新增指标、C38策略、C33比率、C32诊断绑定、本地片源分类及屏显设置回归，不运行全ABI或设备测试。只移动逻辑求值，不变布局/样式，无视觉截图要求。
- 验证通过后task_guard finish原子本地提交并创建annotated恢复标签；单独revert回退。收益只计两getter无用调用减少，不能外推CPU、帧率或整机收益。

## 实施与验收证据

- 有效旧版红灯：新增四项真实绑定测试1通过、3次预期AssertionError。非Exo和本地场景5次刷新每getter实测5次（期望0），远程Exo→本地后计数实测2（期望仍1）；0错误/跳过。日志c39-red.log、c39-red.xml，耗时528秒（8分47秒）。首轮构建偏慢导致原估时接近上限后只做必须验证，不再扩界。
- 最小生产修正仅getDiagnostics中一个diff块：局部stableThroughput/consumption初始化为0，两个getter赋值移入已有player.isExo()且!localSource条件。远程Exo原读取顺序仍是吞吐、消费、策略文字；最后的网络行分支、格式/行顺序、策略行、CPU/GPU采样及其余诊断均不改。没有新增字段、缓存、helper、API、布局或依赖。
- 首次联合回归命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdNetworkMetricsTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdNetworkStrategyTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdRatioFormatTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDiagnosticsTextBindingTest --tests com.fongmi.android.tv.player.PlaybackDiagnosticsSourcePolicyTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --offline --console=plain。183秒，34项中29通过、5项失败；日志c39-green.log和green-TEST-*.xml。
- 五项失败不是产品断言：C38策略套件在GpuLoadMonitor.requestSample抛ClassCastException，把C39 GpuShadow转C38 GpuShadow失败。GpuLoadMonitor.java:21与:39–40为进程级静态final单例；新旧套件针对同一对象使用不同shadow类型，造成联合运行污染。只在新测试配置中复用既有PlayerOsdNetworkStrategyTest.GpuShadow，删除新测试的重复GpuShadow与其import；没有修改生产GPU代码或既有测试，也没有放宽任何断言。
- 受影响套件最终命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdNetworkMetricsTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdNetworkStrategyTest --offline --console=plain，93秒退出0，新鲜XML为指标4＋策略5共9/9，失败/错误/跳过0。证据c39-network-final.log、final-TEST-*.xml。已通过且不受此夹具修正影响的比率2、诊断绑定7、片源策略2、屏显设置14共25项不重跑；同一未再改动的生产候选最终有效证据合计34项通过，不宣称最后单次命令跑34项。
- 新套件最终XML实测：远程IJK/MPV/系统各5次、本地Exo file/content/绝对路径各5次，consumptionReads=0、stableThroughputReads=0。旧版基线在首个非Exo与本地场景分别两个getter各5次；其它循环场景绿灯覆盖不冒称全部独立测量了旧版。
- 远程Exo两次绑定读取各2次，真实网络行从消费500Kbps/吞吐800Kbps/余量+300Kbps更新为消费300Kbps/吞吐600Kbps/余量+300Kbps。远程Exo→本地→远程MPV→远程Exo，非Exo/本地期间不继续读取，恢复时使用消费250Kbps/吞吐600Kbps/余量+350Kbps新值，无缓存。C38既有策略行隐藏/恢复及locale用例也完成联合复验。
- 2026-12-01 11:05 CST Lead审查最终diff及新测试后接受；git diff --check通过，只有原定三文件，两个初始脏文档仍在guard保护外部范围。新测试框架隔离缺陷已在任务内修正并复验，无未处理产品缺陷；按需读取、远程新鲜度、片源/内核切换和行输出契约均通过对应断言。纯逻辑变化，无视觉样式风险，不需要UI前后图。
- 收益只针对这两个未被显示的数值读取及其计算：受控5次本地/非Exo刷新各5→0；没有测量getter成本、总分配量、CPU、帧率、功耗或整机提速。首轮构建与夹具联合污染导致超过原10:54–10:59估时，原因与必要修正均已报告，未做可选扩展。既有ARMv7 CXX5202及Gradle弃用提示不属本任务，不改ABI或构建脚本。
- 仓外证据目录：F:/temp/webhtv-tvperf/network-metrics-stage/。未推送、未独立打包或安装APK、未操作设备。

## Recovery anchor

- C39运行1/3；有效旧版红灯、最终9项网络回归与同生产候选25项相邻回归完成，Lead最终diff验收接受，生产修正后未再更改。
- 任务文件仅Controller、新增NetworkMetricsTest及本文；初始两份脏文档不归本任务。回退为独立revert；提交及annotated recovery标签以task_guard finish成功输出为闭合凭证，不推送。
- 唯一下一动作：task_guard finish原子本地提交及恢复标签，不重跑已通过检查。
