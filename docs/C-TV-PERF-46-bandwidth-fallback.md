# C-TV-PERF-46 — 按网络行需要生成带宽回退文字

## 范围与最小设计

- L1 / quick-fix，Lead直接执行，运行1/3；dev4基线326bb9690cb1179ca0b8c38f436ebde5938ff007。允许路径仅PlayerOsdController.java、新增PlayerOsdBandwidthFallbackTest.java、本文。初始脏文件docs/C-TV-PERF-16-detail-overlap.md和docs/upstream-player-dependency-merge-assessment-2026-08-20.md由task_guard保护，不编辑/暂存。
- 2026-12-01 16:00 CST（UTC+8）定界；红绿/实现7–11分钟、验收及本地闭合3–5分钟，目标16:10–16:16。不推送、不独立打包/安装APK、不操作设备。
- 完成标准：currentNetworkSpeed仅在非本地Exo网络行会消费时生成，避免其它场景下lastSpeedText为空仍格式化被丢弃的带宽估计；远程Exo仍优先已有网速文字，再按analytics bandwidth>0、lastSpeedKBps估计、空值顺序回退。显示格式与来源选择、采样、网络保护/测速策略及刷新频率不变，不跨轮缓存。
- 证据：Controller.java:1036–1037无条件准备currentNetworkSpeed，:1038–1043只在远程Exo网络行消费；本地显示固定“不检测网速”，非Exo使用lastSpeedText或“-”而非此回退结果。:1484–1487的getBandwidthEstimateText只有数值读取、乘法和formatBitrate，不推动采样或网络策略。沿用C38/C39已有player.isExo()且!localSource分支按需计算，不新增API/字段或模块责任。
- 方案比较：不改保留丢弃的回退字符串；缓存增加失效责任；把currentNetworkSpeed准备放入现有远程Exo分支即可只在消费时求值。保持在该分支内网络保护策略文字构造之后计算，既有可见场景求值次序不变，不修改helper内部算法。属于已建立惰性模式的局部补全，不开展不影响决策的上游/架构研究。

## 验证与回退

- 新测试真实运行setDiagnosticsPanel/getDiagnostics/网络行、getBandwidthEstimateText及formatBitrate；观察器计数后Shadow.directlyOn调用真实helper，另有独立500Kbps校准用例，不能伪造回退输出。播放器/GPU/资源/采样边界复用C38既有Shadow；analytics Snapshot使用真实record且保存恢复原静态状态。
- 七项覆盖校准、file/content/绝对路径本地Exo、远程IJK/MPV/系统、远程Exo最新analytics/实时KB数/无估计、已有测速文字优先、片源/内核切换、隐藏及无player恢复。红灯应为不消费场景5次调用多于0，而不是夹具/私有字段缺失。
- 最终ARMv7定向新增回退、C38策略/C39网络指标、C45重缓冲、C44百分比、C43合并、C32诊断文字与屏显设置；不跑全ABI/设备。纯逻辑计算变化无布局/样式风险，无前后截图要求。
- 收益只按未显示回退helper调用减少描述，不宣称总分配、CPU、帧率或整机收益。task_guard finish本地原子提交并创建annotated恢复标签；独立revert回退，不推送。

## 实施与最终验收

- 有效旧版红灯：7项中4通过、3项预期AssertionError，0错误/跳过，298秒。本地Exo和非Exo场景5次绑定回退调用5（期望0），四次片源/内核切换调用4（只有2次需要）。真实观察器500Kbps校准、远程Exo最新回退、测速文字优先和隐藏恢复用例通过。日志c46-red.log、c46-red.xml。
- 生产差异仅把currentNetworkSpeed初始化为空，再将原两行求值移到既有player.isExo()且!localSource条件内的策略文字构造之后；可见场景顺序不变，最终网络行、getBandwidthEstimateText及formatBitrate算法均未修改。无字段、持久缓存、helper或公共API/布局/播放器策略变更。
- 唯一最终回归命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdBandwidthFallbackTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdNetworkStrategyTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdNetworkMetricsTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdRebufferDurationTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdBufferedPercentTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDiagnosticsConcatTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDiagnosticsTextBindingTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --offline --console=plain。原执行工具在600秒达到时限，stdout日志c46-green.log停在test任务；没有获得该shell退出码，不能把工具超时本身当通过。
- 超时后没有启动重复构建。现场核对本工作区测试报告均于16:23:20写出，8份XML测试timestamp位于16:14:21–16:22:18（本地UTC+8）并属于当前候选；合计新增回退7、策略5、网络指标4、重缓冲6、百分比5、合并6、诊断文字7、屏显设置14，共54/54，失败/错误/跳过0。保留green-TEST-*.xml及c46-green-report-manifest.json，旧版红灯报告单独保存，不混算。
- 完成结论由额外原始构建证据确认：G:/GradleCache/daemon/9.5.1/daemon-36800.out.log记录Build{id=c04f793c-c3b7-474a-a632-1e8c4ae4cde4,currentDir=F:/Workspace/webtv4/webhtv}在16:10:33开始，16:23:26完成；中间明确BUILD SUCCESSFUL in 12m 53s。相关原始73512–73569行已保存为c46-green-daemon-excerpt.log。未宣称捕获到原shell退出0；证据为Gradle实际完成记录和8份本次新鲜完整XML。
- 新套件实测：IJK/MPV/系统远程各5次、Exo本地file/content/绝对路径各5次，真实getBandwidthEstimateText调用均0。旧版首个非Exo与本地场景各5次，后续循环绿灯覆盖不冒称分别实测过全部旧版基线。观察器用Shadow.directlyOn调用真实helper，独立500Kbps期望验证，不伪造格式化结果。
- 远程Exo仍逐次显示analytics 500Kbps→800Kbps；没有analytics时以lastSpeedKBps=50显示410Kbps；没有可用估计/负估计显示待采样。已有42 KB/s→84 KB/s测速文字优先且不调用回退，清空后立即使用当前analytics。远程Exo→本地Exo→远程MPV→远程Exo后只对两次消费回退的刷新调用、最终显示900Kbps，无跨轮缓存。隐藏或缺少player不求值，恢复使用最新700Kbps。
- Lead于2026-12-01 16:30–16:32 CST审查最终diff及新鲜报告/构建完成证据后接受，git diff --check通过。仅原定三文件，两份初始脏文档继续由guard保护。回退文字来源/优先级、隐藏行计算、状态切换、测试静态snapshot恢复及超时构建不明状态风险均已通过行为测试、保存恢复和原始日志取证解决，无未处理新产品缺陷。现场另有webtv3工作区构建进程，不属于本任务，未停止或修改。
- 估时超出来自最终构建用时12分53秒及超时后收集完整证据；已报告超时并停止可选扩展，不重复运行成功回归。没有推断具体CPU/系统争用原因。既有Gradle弃用及定向ARMv7警告不属本范围，不修改ABI/构建。纯逻辑计算变化，不改样式/布局，无视觉截图要求。
- 收益仅限不显示/不消费回退结果路径的helper调用5→0；lastSpeedText本来非空时原实现也不走回退，不能给这类情况重复算收益。可见远程Exo仍生成实际所需文字，未测总分配、CPU、帧率、功耗或整机性能。未推送、未独立打包/安装APK、未操作设备。
- 仓外证据目录：F:/temp/webhtv-tvperf/bandwidth-fallback-stage/。

## Recovery anchor

- C46运行1/3；有效旧版红灯、最终54/54测试报告、同一Gradle build成功完成取证及Lead最终diff验收全部完成，生产候选之后未再修改。
- 任务文件仅Controller、新增BandwidthFallbackTest及本文；两份初始脏文档不归本任务。回退为独立revert；本地提交及annotated恢复标签以task_guard finish成功输出为闭合凭证，不推送。
- 唯一下一动作：task_guard finish原子本地提交和恢复标签，不重跑成功检查。
