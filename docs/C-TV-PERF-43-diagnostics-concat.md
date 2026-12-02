# C-TV-PERF-43 — 避免为诊断判空合并两栏文字

## 范围与最小设计

- L1 / quick-fix，Lead直接执行，运行1/3；dev4基线5436bddfc90740d5416b29e3d71a09e96e4855eb。允许路径仅PlayerOsdController.java、新增PlayerOsdDiagnosticsConcatTest.java、本文。初始脏文件docs/C-TV-PERF-16-detail-overlap.md与docs/upstream-player-dependency-merge-assessment-2026-08-20.md受task_guard保护，不编辑/暂存。
- 2026-12-01 14:44 CST（UTC+8）定界；红绿/实现7–11分钟、回归验收与本地闭合3–5分钟，目标14:54–15:00。不推送、不独立打包/安装APK、不操作设备。
- 完成标准：setDiagnosticsPanel判断面板可见性直接检测原两栏是否同时为空，不再为判空调用DiagnosticsText.all；横屏不合并、竖屏只合并一次用于真实显示。仍每轮getDiagnostics获取新字符串，显示/显隐/排版/采样及周期保持不变，不缓存结果。
- 当前证据：Controller.java:440横屏使用main、竖屏调用all，:444又无条件调用all来判空；:1895–1896的all在extra非空时返回main+换行+extra。常见两栏均有内容时，横屏每轮多拼接1次，竖屏总计2次，其中判空1次无实际显示用途。
- 等价边界：extra为空（含null）时all返回main；extra非空时合并结果必非空，即使main为null也会保留原字符串化“null”与换行。两栏同时为空是唯一面板应隐藏的情况。空白不trim，extra-only和null/main语义保持原样。
- 决策：不改保留拼接；缓存合并字符串增加状态/失效责任且仍让横屏拼接；直接判断原两栏空值是最小既有TextUtils判空模式，无新设计、字段、API、依赖或跨模块责任。不修改all的拼接规则或调用次数以外的显示行为。

## 验证与回退

- 新套件复用C32的诊断内容/采样边界Shadow，真实setDiagnosticsPanel、TextView、TextUtils与DiagnosticsText.all均执行；all上观察器只增加计数并用Shadow.directlyOn调用真实实现。独立校准用例用手写合并期望确认观察器调用真实方法，避免私有字段存在性或重写伪逻辑作为红灯。
- 连续5次横屏实际合并入口旧版5次→候选0，竖屏10次→5，内容读取仍5；覆盖10组null/empty/单栏/空白输入与两方向、动态内容/方向切换、隐藏/缺少player与恢复。判空逻辑变化应被文字与实际View显隐断言捕获，跨轮缓存应被新内容断言捕获。
- 新测试共6项（含观察器校准）；最终定向ARMv7新增concat、C32诊断文字、C31宽高、C42轨道、C41详情及屏显设置。纯逻辑无布局/样式变更，不要求视觉前后图，不跑全ABI/设备。
- 收益只计all入口和其extra非空时的显式拼接，不声称总对象分配、CPU、帧率或整机提速。通过后task_guard finish原子本地提交和annotated恢复标签；独立revert回退，不推送。

## 实施与最终验收

- 有效旧版红灯：6项中2通过、4次预期AssertionError，0错误/跳过，53秒。真实all观察器校准、10组输入两方向的文字/显隐用例通过；5次横屏all调用5（期望0）、5次竖屏10（期望5），隐藏后恢复1（期望0），方向及内容变化8（期望3）。日志c43-red.log、c43-red.xml。
- 生产唯一差异为setDiagnosticsPanel的一行：面板显隐从TextUtils.isEmpty(text.all())改为TextUtils.isEmpty(text.main())且TextUtils.isEmpty(text.extra())。竖屏显示的text.all与每轮getDiagnostics均保留，不加字段、缓存、helper、API，不改变合并文字规则、窗口布局或采样。
- 最终唯一绿灯命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDiagnosticsConcatTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDiagnosticsTextBindingTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDiagnosticsBoundsTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdTrackSnapshotTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdVideoDetailsReuseTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --offline --console=plain。124秒退出0，6份开始时间后生成的新鲜XML：新增concat6、文字绑定7、宽高5、轨道6、视频详情5、屏显设置14，共43/43通过，失败/错误/跳过0。日志c43-green.log及green-TEST-*.xml；成功后不重复运行。
- 实测真实all调用：相同两栏均非空的5次绑定，横屏由5→0，竖屏10→5；两者内容源读取仍为5。观察器只增加计数，再Shadow.directlyOn调用真实all；独立校准验证真实合并结果State: playing加换行Device: TV及调用计数1，未伪造拼接结果。
- 10组null/empty/单栏/空白输入在横竖屏均保持原文字与显隐，包括main=null且extra非空时原有“null”字符串化、extra-only的前置换行，不擅自修正文案。方向与新内容切换不持有旧合并结果，隐藏/无player路径不读取或合并，恢复横屏无需合并。原C32/C31/轨道/详情与设置回归全部通过。
- Lead于2026-12-01 14:51 CST审查唯一生产差异、新测试观察器/独立期望及新鲜XML后接受，git diff --check通过，仅原定三文件；初始两份脏文档保持guard保护。判空等价性、null文本、空白非空、单栏、横竖切换与陈旧缓存风险均经行为验证，无未处理新产品缺陷。
- 纯逻辑去掉显示判空的中间拼接，不改布局或样式，不需UI前后图。本轮无夹具/环境失败；既有Gradle弃用提示不属本任务，不改构建/ABI，也未启动设备或全ABI验证。
- 收益严格限定为all方法调用及extra非空时本行明确产生的合并字符串工作减少，不能等价成全应用总分配、CPU、帧率、功耗或整机提升；竖屏实际显示的合并与诊断字符串生成仍照常执行。未推送、未独立打包/安装APK、未操作设备。
- 仓外证据目录：F:/temp/webhtv-tvperf/diagnostics-concat-stage/。

## Recovery anchor

- C43运行1/3；有效旧版红灯、最终43/43定向回归、Lead最终diff验收与边界记录全部完成，生产候选之后未再更改。
- 任务文件仅Controller、新增DiagnosticsConcatTest及本文；初始两份脏文档不归本任务。回退为独立revert；本地提交和annotated恢复标签以task_guard finish成功输出为闭合凭证，不推送。
- 唯一下一动作：task_guard finish原子本地提交与恢复标签，不重跑成功检查。
