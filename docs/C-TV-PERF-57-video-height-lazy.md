# C-TV-PERF-57 — 诊断宽度无效时跳过高度查询

## 范围与最小设计

- L1 / quick-fix，Lead直接执行，运行1/3；dev4基线4f2eaf4a850330b458ac202a3858245b95a01eab。允许路径仅PlayerOsdController.java、扩展PlayerOsdVideoDetailsReuseTest.java、本文。guard已启动保护docs/C-TV-PERF-16-detail-overlap.md及docs/upstream-player-dependency-merge-assessment-2026-08-20.md。
- 2026-12-01 21:07 CST（UTC+8）定界；红绿及实现7–11分钟，验收/闭合3–4分钟，目标21:17–21:22。不操作设备、不独立打包/安装APK、不推送。单次--offline --no-build-cache避开既有共享缓存锁，不改构建配置。
- 完成标准：getSize读取原优先级的width后若<=0提前返回空字符串，最终仍显示分辨率 -；正width时按原逻辑使用Format.height或PlayerManager.getVideoHeight，只有height也为正才显示wxh。下一轮仍读最新值，不跨刷新缓存。
- 证据：Controller.java:1464–1467先得width但无条件继续得height，最后才判width无效；PlayerManager.java:794–799两个getter只读videoSize字段，不推进采样或引擎状态。本轮不改尺寸、播放器、布局/格式或刷新频率；沿用C55先排除无用读取的局部早退模式，无新接口或抽象。
- 维持现状保留无用字段查询；宽度无效早退与原输出等价，采用；跨轮缓存或跳过整个视频摘要会改变数据新鲜度和其他字段，不采用。收益很小且只计getter调用，不宣称降低解码或整机耗时。

## 验证与回退

- 复用原C41真实诊断绑定夹具，保留5项详情/解码器测试，新增4项尺寸测试，共9项。真实setDiagnosticsPanel/getDiagnostics/summarizeVideo/getSize与TextView，播放器数据边界计数；analytics snapshot/locale/屏显设置保存恢复。
- 新增覆盖：四内核宽度0/-1，5次绑定height读取5→0且仍逐轮读width；Format各维优先与部分字段回退、null/未知/零尺寸及无效height；新尺寸恢复/再丢失、有效宽度时width先height；显隐/关闭/控制栏/无player不读，恢复最新尺寸。
- 最终ARMv7：视频详情/尺寸9、C56格式13、轨道6、屏显设置14。只风险相关单ABI，不跑全矩阵或设备。纯读取逻辑无布局样式改变，不要求视觉前后图。
- 完成后guard finish原子本地提交及annotated恢复标签，可独立revert回退。未测CPU、帧率、功耗或getter耗时，不把字段查询次数当作整机收益。

## 实施与最终验收

- 有效旧版红灯67秒：原5项全部通过，新增4项仅计数AssertionError/ArrayComparisonFailure，错误/跳过0。无效width连续5次heightReads=5（期望0）；尺寸变化5轮heightReads=5（期望3）；隐藏恢复2（期望1）；部分格式回退第4索引读取1（期望0）。先行尺寸文本、格式优先级断言全部通过，无夹具错误。证据c57-red.log、c57-red.xml。四内核旧版循环在首个Exo/width=0计数断言处退出，不冒称逐个测过旧版基线。
- 生产最终diff只把原width<=0判定提前到height读取之前，height<=0时的空返回保留。Format维度优先和各维缺失回退、有效宽度时width先height顺序不变，没有新增字段/helper/API、尺寸写入或跨刷新缓存。
- 最终唯一绿灯命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdVideoDetailsReuseTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdFormatReuseTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdTrackSnapshotTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --offline --no-build-cache --console=plain。316秒退出0，BUILD SUCCESSFUL；4份开始时间后生成的新鲜XML：视频详情/尺寸9、格式复用13、轨道快照6、屏显设置14，共42/42通过，失败/错误/跳过0。证据c57-green.log、c57-green-start.txt和green-TEST-*.xml。
- 最终测试覆盖四内核width=0/-1各5次刷新heightReads=0、widthReads=5。Format完整时不查询播放器维度；单维缺失仅该维回退，有效宽度但height=0/-1仍显示分辨率 -。五轮尺寸变化仅3轮查询height，width先height顺序通过，下一轮恢复最新尺寸。隐藏/关闭/控制栏/无player不读尺寸，恢复宽度仍无效时不读高度，随后宽度有效立即显示1920x1080。
- Lead于2026-12-01 21:20 CST审查最终生产/测试diff、真实诊断文字断言、计数和读取顺序、测试analytics snapshot/locale/屏显设置恢复，以及四份本轮XML后接受；scoped git diff --check通过。保留原5项详情回归，三文件范围不变，两份初始脏文档继续由guard保护。早退改变字段优先级、恢复后尺寸陈旧、无效高度漏判及测试静态状态泄漏风险均经局部设计及行为回归处理，未发现本轮未处理的新产品缺陷。
- 红绿无测试环境或夹具失败；最终构建316秒，完成后仅记录及闭合，不扩界或重复成功检查。生产和测试通过后未再修改。沿用单次--no-build-cache避免既有共享缓存锁，不改构建配置；构建中的API/Gradle弃用及unchecked提示不纳入本任务，不作依赖或通用清理。纯逻辑读取调整，无布局样式变更，无视觉前后图要求。
- 收益仅无效宽度且高度需回退时，height getter读取5→0；该getter是现有字段读取，不是引擎查询/采样，不声称降低解码耗时、CPU、帧率、功耗或整机负载。未推送、未独立打包/安装APK、未操作设备。完整仓外证据目录F:/temp/webhtv-tvperf/video-height-stage/。

## Recovery anchor

- C57运行1/3：有效红灯、最终42/42回归和Lead验收完成，无未验证生产编辑或未处理新缺陷。
- 三文件仅Controller、扩展VideoDetailsReuseTest及本文；基线4f2eaf4a850330b458ac202a3858245b95a01eab，两份初始脏文档不归本任务。独立revert回退；提交及annotated恢复标签以task_guard finish成功输出为闭合凭证。
- 唯一下一动作：task_guard finish原子本地提交及恢复标签，不重跑成功检查。
