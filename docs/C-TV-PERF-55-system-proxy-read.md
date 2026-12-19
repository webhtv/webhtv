# C-TV-PERF-55 — 系统代理关闭时跳过无用端口读取

## 范围与最小设计

- L1 / quick-fix，Lead直接执行，运行1/3。dev4基线55f51744f67e2ea8b0fd950bf46e51e00395e952。只允许PlayerOsdController.java、新增PlayerOsdSystemProxyReadTest.java、本文。guard已启动，保护docs/C-TV-PERF-16-detail-overlap.md及docs/upstream-player-dependency-merge-assessment-2026-08-20.md，不编辑或暂存。
- 2026-12-01 20:32 CST（UTC+8）定界；红绿及实现7–11分钟，验收及本地闭合3–4分钟，目标20:42–20:47。无设备操作、独立打包/安装APK或推送。单次测试命令--offline --no-build-cache避开此前共享缓存锁，不改构建配置。
- 完成标准：getSystemProxyText先读http.proxyHost，null或空串直接返回原system proxy 关；有主机才读http.proxyPort。保留TextUtils.isEmpty语义、不trim、不解析或验证端口，主机/端口变化下一轮可见，不缓存，不改系统属性或代理配置。
- 当前证据：Controller.java:1723–1726无条件读取host和port，但host为空时仅返回关闭文案；:1701–1702用于网络环境行；邻接getAppProxyText已先检查设置再读URL。沿用C38/C39/C45惰性读取局部模式，不扩展网络层或上游设计研究。保持不变保留无用查询；跨轮缓存会陈旧，均不采用。

## 验证与回退

- 新7项通过真实setDiagnosticsPanel/getDiagnostics和TextView网络环境行。CountingProperties调用真实Properties.getProperty并用真实System.getProperty校准；仅绑定期间临时安装属性副本，finally恢复原对象，@After再恢复设置/locale/analytics快照。不修改宿主系统代理配置，不替换被测getSystemProxyText。
- 覆盖null/空主机各四内核5次绑定端口5→0；主机和端口变化/null/空端口/字符串0保持显示；启停切换；空白host/port不被trim；显隐/控制栏/无player无读取及最新配置恢复。原始属性对象在绑定结束立即恢复。
- 最终ARMv7新代理、C38网络保护、C39网络指标、C46带宽回退、C53帧时序、屏显设置定向回归；不全ABI或设备。纯逻辑惰性读取无布局样式变更，无视觉前后图要求。
- 收益仅原本无主机的诊断场景端口读取5→0；主机仍每轮读取，开启时仍读端口。不声称CPU/帧率/耗时/整机收益。guard finish原子本地提交及annotated恢复标签，可独立revert回退。

## 实施与最终验收

- 有效旧版红灯70秒：7项中3通过，4项仅预期端口计数AssertionError，错误/跳过0。null/空主机5次绑定各读端口5次（期望0）；启停切换5次（期望2）；隐藏恢复及随后关闭2次（期望1）。文字先行断言通过，属性观察器校准、开启时新host/port和空白语义用例通过，无夹具错误。证据c55-red.log、c55-red.xml。四内核循环旧版在首个Exo计数断言处退出，不冒称逐个测过旧版基线。
- 生产最终仅在host读取后增加TextUtils.isEmpty提前返回，并移除原返回表达式中的同样条件；port只有主机非空时读取。无字段/缓存/公共接口/系统属性写入或代理配置变更，不修改网络请求或采样周期。
- 最终唯一绿灯命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdSystemProxyReadTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdNetworkStrategyTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdNetworkMetricsTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdBandwidthFallbackTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdFrameTimingReuseTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --offline --no-build-cache --console=plain。139秒退出0，BUILD SUCCESSFUL；6份开始时间后生成的新鲜XML：代理7、网络保护5、网络指标4、带宽7、帧时序7、屏显设置14，共44/44通过，失败/错误/跳过0。证据c55-green.log、c55-green-start.txt和green-TEST-*.xml。
- 新套件实测四内核null和空主机各连续5次刷新portReads=0、hostReads=5；开启代理5轮每次仍读host/port，最新主机/端口及null/空端口/字符串0按原格式显示。启停5轮仅开启的2轮读端口；空白host/port仍是非空值，未trim或新加合法性检查。隐藏/关闭/控制栏/无player不读属性，恢复立即显示新配置。
- Lead于2026-12-01 20:41 CST审查最终一处生产diff、真实Properties查询观察器、绑定try/finally恢复原属性对象、@After设置/locale/analytics恢复及六份新鲜XML后接受；scoped git diff --check通过。三文件范围不变，两份初始脏文档由guard保护。配置陈旧、空值与空白语义、端口回退格式、全局属性测试泄漏风险均经局部设计和行为回归处理，未发现本轮未处理的新产品缺陷。
- 红绿无测试环境或夹具失败，成功后生产和测试未再修改，不重复运行成功检查。单次--no-build-cache参数继续避开既有共享缓存锁，未修改构建配置；既有API/Gradle弃用提示不属本范围。纯逻辑惰性读取无布局/样式变化，无视觉前后图要求。
- 收益仅无主机诊断场景端口读取5→0，开启时仍读取最新端口、主机始终每轮查询；不声称CPU、帧率、getter耗时或整机收益。未推送、未独立打包/安装APK、未操作设备。完整仓外证据目录F:/temp/webhtv-tvperf/system-proxy-stage/。

## Recovery anchor

- C55运行1/3：有效红灯、最终44/44回归及Lead验收均完成，无未验证生产编辑或未处理的新缺陷。
- 三文件仅Controller、新增SystemProxyReadTest及本文；基线55f51744f67e2ea8b0fd950bf46e51e00395e952，两份原有脏文档不属于任务。独立revert回退；提交及annotated恢复标签以task_guard finish成功输出为闭合凭证。
- 唯一下一动作：task_guard finish原子本地提交及恢复标签，不重跑成功检查。
