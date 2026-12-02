# C-TV-PERF-48 — 同轮屏幕诊断只查一次 Display 与刷新率

## 范围与最小设计

- L1 / quick-fix，Lead直接执行，运行1/3；dev4基线2e6530115310fd90774a529d94843d77f8ad6c77。允许路径仅PlayerOsdController.java、新增PlayerOsdDisplaySamplingTest.java、本文。task_guard保护初始脏文件docs/C-TV-PERF-16-detail-overlap.md与docs/upstream-player-dependency-merge-assessment-2026-08-20.md，不编辑/暂存。
- 2026-12-01 17:05 CST（UTC+8）定界；红绿/实现8–12分钟、验收及本地闭合3–5分钟，目标17:16–17:22。不推送、不独立打包/安装APK、不操作设备。
- 完成标准：getDisplayText取得本轮Display，传给唯一私有getDisplayRefreshText；后者只取一次refreshRate供检查与格式化使用。下一轮重新读Display/刷新率，不缓存窗口/模式；原屏幕文字、metrics回退、mode/支持模式显示及格式/采样周期不变。
- 当前证据：Controller.java:1665已经取得display，:1668调用getDisplayRefreshText；:1621–1622该helper在正刷新率时又取root.getDisplay三次、getRefreshRate两次。合计每轮4次Display查询/2次当前刷新率查询；无Display时两次Display查询。helper全类仅这个私有调用，无测试反射旧接口，不改变外部API。
- 采用C41/C42/C44既有同轮局部读数复用模式，Display参数与float只在本次栈帧使用；保留旧的<=0判定（不改成>0），NaN/Infinity的原格式边界也不改变。mode.getRefreshRate仍是独立显示模式值，不合并成当前refreshRate，支持模式枚举方法不动。
- 方案比较：不改保留重复查询；跨刷新缓存可能漏掉换屏/刷新率变化；同轮传参和局部float是最小可回退选择，无字段、缓存、helper或public API/依赖变更。不涉及新视觉规则或上游/原生设计，不扩展到非必要研究。

## 验证与回退

- 新六项测试真实执行setDiagnosticsPanel/getDiagnostics/getDisplayText/getDisplayRefreshText及真实TextView。root只用FrameLayout子类计数并提供本轮Display；Display基于Robolectric新增虚拟显示器，每fixture独立且结束移除，计数Shadow继承原ShadowDisplay并调用super.getRefreshRate，不伪造格式化路径。独立55.5校准确保计数器委托真实测试框架API。
- 覆盖5次稳定刷新20次Display/10次刷新率→5/5，刷新率及替换Display更新、无Display metrics回退与恢复、0/负数/NaN/Infinity旧文字规则、隐藏/缺少player恢复。原数据/采样Shadow复用C38，避免GPU单例污染。计数断言与独立手写current文字期望一起验证，不以源码匹配代替运行。
- 最终ARMv7选择新Display、C47掉帧、C46带宽、C45重缓冲、C44百分比、C43合并、C32诊断文字及屏显设置，不全ABI/装机。纯逻辑查询复用无布局样式变更，不要求UI前后图。
- 收益仅限这条屏幕诊断查询入口的重复调用数量，不代表系统模式切换、帧率/CPU/整机提速。通过task_guard finish本地原子提交和annotated恢复标签；独立revert回退，不推送。

## 实施与最终验收

- 有效旧版红灯：6项中1通过、5次预期AssertionError，0错误/跳过，61秒。55.5Hz计数器校准通过；5次稳定刷新Display读取20（期望5）、当前刷新率读取10（期望5）；三次刷新并换屏Display读取12（期望3），无Display及恢复读取6（期望2），隐藏恢复读取4（期望1），无效值五轮Display读取17（期望5）。此前对应文字与显隐断言全部通过，没有夹具错误。证据c48-red.log、c48-red.xml。
- 最小生产差异仅私有getDisplayRefreshText接收getDisplayText已有的Display，在helper内取得一次float用于原<=0判断和格式化；无Display直接返回。下一轮仍重新getDisplay与getRefreshRate，原mode、supported modes和metrics路径不变，无字段、跨轮缓存、公共API、布局或播放器变更。
- 最终唯一绿灯命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDisplaySamplingTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDroppedFramesReuseTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdBandwidthFallbackTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdRebufferDurationTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdBufferedPercentTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDiagnosticsConcatTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDiagnosticsTextBindingTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --offline --console=plain。192秒退出0，8份开始时间后生成的新鲜XML：新Display6、掉帧6、带宽7、重缓冲6、百分比5、合并6、诊断文字7、屏显设置14，共57/57通过，失败/错误/跳过0。证据c48-green.log、c48-green-start.txt及green-TEST-*.xml；成功后不重复运行。
- 实测5次稳定绑定Display读取5、refreshRate读取5，对应旧版20/10。计数Display Shadow继承原ShadowDisplay并调用super.getRefreshRate，55.5Hz独立校准通过；root为真实FrameLayout子类，仅供给独立虚拟Display并计数读取，真实诊断生成和TextView执行。
- 每轮新鲜度：60Hz→59.94Hz→替换Display后75Hz立即更新；缺少Display时保留app尺寸metrics回退，恢复50Hz后正确显示；0、负值及负Infinity仍不显示当前刷新率，NaN与正Infinity保留原格式，不擅自修改异常值显示策略。隐藏、关闭诊断、控制栏显示、无player和diagnosticsVisible=false均不查询；恢复后各查询一次。虚拟Display结束时逐个移除，避免共享测试状态。
- Lead于2026-12-01 17:23 CST审查最终diff与新鲜XML后接受，git diff --check通过；只有原定三文件，两份初始脏文档继续由guard保护。下一轮换屏/刷新率更新、无Display回退、异常值原语义、显隐以及虚拟Display测试状态隔离风险已由局部设计和行为验证处理，无未处理新产品缺陷。
- 本轮略超原17:16–17:22目标，实际工作包括真实Display计数夹具与定向回归；验证完成后仅记录及闭合，不扩界或重复成功检查。本轮无夹具/环境失败；既有Gradle弃用提示不属本范围，不改构建或ABI。纯逻辑查询结果复用，不改布局/样式，无视觉前后图要求。
- 收益严格限于本屏幕诊断入口的Display及当前refreshRate查询数量20→5和10→5；mode.getRefreshRate及支持模式枚举仍独立执行，不宣称整块屏幕信息只有一次所有系统调用，也未测查询耗时、CPU、帧率、功耗或整机收益。未推送、未独立打包/安装APK、未操作设备。
- 仓外证据目录：F:/temp/webhtv-tvperf/display-sampling-stage/。

## Recovery anchor

- C48运行1/3；有效旧版红灯、最终57/57回归、Lead最终diff验收及收益边界记录均完成，生产候选之后未再修改。
- 三任务文件仅Controller、新增DisplaySamplingTest及本文；原有两份脏文档不归本任务。回退为独立revert；本地提交和annotated恢复标签以task_guard finish成功输出为闭合凭证，不推送。
- 唯一下一动作：task_guard finish原子本地提交和恢复标签，不重跑成功检查。
