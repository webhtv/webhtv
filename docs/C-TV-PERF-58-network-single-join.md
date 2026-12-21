# C-TV-PERF-58 — 非Exo网络行跳过单项通用拼接

## 范围与最小设计

- L1 / quick-fix，Lead直接执行，运行1/3；dev4基线bb3e626d8d5b9fc9e5a4f8fcca7b5e4fd99f9ab5。允许路径仅PlayerOsdController.java、扩展既有PlayerOsdBandwidthFallbackTest.java、本文。guard已启动保护docs/C-TV-PERF-16-detail-overlap.md及docs/upstream-player-dependency-merge-assessment-2026-08-20.md，不编辑或暂存。
- 2026-12-01 21:35 CST（UTC+8）定界；红绿及实现8–13分钟、验收和本地闭合3–4分钟，目标21:46–21:52。不操作设备、不独立打包/安装APK、不推送；测试继续使用--offline --no-build-cache规避已知共享缓存锁，不改构建配置。
- 完成标准：getDiagnostics的非Exo远程network分支直接使用“当前 ”+emptyDash(lastSpeedText)，不再调用只有这一非空参数的join。保持原分支条件、速度来源、空值/空串回退、空白字符语义及文字，下一轮仍读最新内容。
- 证据：Controller.java:1044–1049本地/Exo/非Exo三分支，非Exo仅一个非空String传给join；:1863–1870 join创建StringBuilder、遍历、toString，单项非空不会添加分隔符或改变内容。沿用C43去除不必要拼接及C46已有网络行测试；不改join通用实现、不增加字段/helper/API或跨轮缓存。
- 保持不变继续额外通用拼接；改通用join快返影响所有调用者并扩大边界，不采用；仅去掉此处包装是最小方案。网络逻辑和诊断布局不变，属于已有设计的局部简化，不开展无决策影响的上游或外部研究。

## 验证与回退

- 复用C46原真实诊断绑定及带宽观察器，新增5项共12项：真实join观察器校准（同时保留多项join的空值过滤行为）、IJK/MPV/系统各5轮单项join 5→0、null/空串/空白及新速度逐轮显示、Exo/非Exo和远程/本地切换、隐藏/关闭/控制栏/无player及最新速度恢复。
- 观察器只统计单项“当前 ”开头join，并调用真实join返回结果；真实getDiagnostics、TextView、其他拼接保持执行。既有7项带宽来源/优先级/显隐回归保留；locale/analytics snapshot/屏显设置原保存恢复保持不变。
- 最终ARMv7：扩展带宽套件12、C38网络保护5、C39网络指标4、C43诊断拼接6、屏显设置14。单ABI风险相关验证，无设备/全矩阵；纯逻辑拼接简化无布局/样式变化，不要求视觉前后图。
- 收益仅单项join调用5→0，按源码减少其Builder和字符串复制路径，不将调用次数当作实测字节、CPU、帧率或整机收益。通过后guard finish原子本地提交及annotated恢复标签，可独立revert回退。

## 实施与最终验收

- 有效旧版红灯595秒：12项中8通过、4项仅预期单项join次数AssertionError，错误/跳过0。非Exo五轮单项join=5（期望0），空值/新文字五轮=5（期望0），切换内核/片源=2（期望0），隐藏恢复=1（期望0）；所有先行网络文字断言通过。真实join/带宽校准和既有7项回归通过，无夹具错误。证据c58-red.log、c58-red.xml及c58-red-start.txt。三内核旧版循环在首个IJK断言处退出，不冒称逐个测过旧版基线。
- 红灯外层工具600秒达到时限后收到了同一pwsh完成通知；原日志与新鲜XML确认Gradle因预期断言失败退出1，不将工具超时当通过，未启动重复红灯构建。
- 生产最终diff仅一行：非Exo远程网络行从join(" / ", "当前 " + emptyDash(lastSpeedText))改为已有拼接表达式本身。原本单项必定非空，通用join不会添加分隔符或改变字符；其他分支、通用join本体、速度读取/格式、条件及刷新频率未改，无字段/helper/API或跨轮缓存。
- 最终唯一绿灯命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdBandwidthFallbackTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdNetworkStrategyTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdNetworkMetricsTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDiagnosticsConcatTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --offline --no-build-cache --console=plain。306秒退出0，BUILD SUCCESSFUL；开始时间21:50:31 CST之后生成的5份新鲜XML：带宽/单项join12、网络保护5、网络指标4、诊断拼接6、屏显设置14，共41/41通过，失败/错误/跳过0。证据c58-green.log、c58-green-start.txt、green-TEST-*.xml。
- 真实join观察器调用原实现并独立校准单项文字与多项空值过滤，计数不替代被测结果。最终IJK/MPV/系统各连续5次真实诊断绑定singleNetworkJoinCalls=0；null/空串仍显示当前 -，空白字符不trim，新网速逐轮更新。Exo带宽回退/测速文字优先、本地文件排除、内核/片源切换及隐藏恢复保持原输出；既有7项带宽回归保留并通过。
- Lead于2026-12-01 21:56 CST接受：已审查最终生产/测试完整diff、真实join直通校准、原有locale/analytics snapshot/屏显设置恢复及本轮新鲜报告；scoped git diff --check通过。三文件范围不变，两份初始脏文档由guard保护。三元表达式分支、空值/空白语义、实时测速优先级、恢复后文字陈旧及测试隔离风险均经局部等价设计与行为回归处理，未发现本轮未处理的新产品缺陷。
- 本轮超过21:46–21:52原预计窗口；首轮构建9分54秒、最终构建5分5秒，未推断系统负载原因。超时后收集同一构建结果，停止可选工作，只完成必要回归与闭合，不扩界或重复成功检查。通过后生产与测试未再修改；已有API/Gradle弃用及unchecked提示不属本次范围，不改构建或依赖。
- 收益仅非Exo远程单项join调用每5次绑定5→0，按原方法源码减少其Builder/遍历/字符串复制路径；未直接测分配字节、CPU、帧率、功耗或整机提升。不改变布局/样式，无视觉前后图要求。未推送、未独立打包/安装APK、未操作设备。完整仓外证据目录F:/temp/webhtv-tvperf/network-single-join-stage/。

## Recovery anchor

- C58运行1/3：有效红灯、最终41/41回归及Lead验收完成，无未验证生产编辑或未处理新缺陷。
- 三文件仅Controller、扩展BandwidthFallbackTest及本文；基线bb3e626d8d5b9fc9e5a4f8fcca7b5e4fd99f9ab5，两份初始脏文档不归本任务。独立revert回退；提交及annotated恢复标签以task_guard finish成功输出为闭合凭证。
- 唯一下一动作：task_guard finish原子本地提交及恢复标签，不重跑成功检查。
