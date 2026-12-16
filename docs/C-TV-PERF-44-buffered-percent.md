# C-TV-PERF-44 — 同轮诊断只读取一次缓冲百分比

## 范围与最小设计

- L1 / quick-fix，Lead直接执行，运行1/3；dev4基线a039110e41cf3f026c123579af5cd9ddb888f7aa。允许路径仅PlayerOsdController.java、新增PlayerOsdBufferedPercentTest.java、本文。初始脏文件docs/C-TV-PERF-16-detail-overlap.md与docs/upstream-player-dependency-merge-assessment-2026-08-20.md受task_guard保护，不编辑/暂存。
- 2026-12-01 14:59 CST（UTC+8）定界；红绿/实现7–10分钟、验收及本地闭合3–5分钟，目标15:09–15:14。不推送、不独立打包/安装APK、不操作设备。
- 完成标准：诊断缓冲百分比为正时不再读取两次，当前轮获取一次供判断和显示使用，下一轮仍刷新。百分比<=0隐藏、>0原样加%（本层不新增100上限裁剪），时长格式、缓冲策略、采样和显隐不变。
- 源码证据：Controller.java:1014先getBufferedPercentage()>0，再调用一次getBufferedPercentage拼接正值文字；PlayerManager.java:831–837在Exo会取duration并经getEffectiveBufferedPosition计算有效缓冲，非Exo委托播放器。仅复用当前返回值，不更改PlayerManager、磁盘缓冲范围或引擎。
- 原表达式先读取并格式化getBufferedDuration再读取percentage，保持此顺序：局部String bufferedDuration先按原formatDuration计算，再局部int bufferedPercentage读取一次，join原时长与百分比。无字段、跨轮缓存、helper或API变化。
- 不改保留多余读取；跨轮缓存会错过缓冲进展且需要失效状态；采用已有C41/C42同轮局部读数复用模式是最小适配。本项不引入外部契约或新性能机制，属于既有设计的局部重复读取消除，不扩大到播放器依赖研究。

## 验证与回退

- 新套件真实调用setDiagnosticsPanel/getDiagnostics、formatDuration、join和TextView；仅在播放器数据边界计数percentage/duration读取，采样Shadow复用C38，避免GPU单例夹具类型污染。
- 五项覆盖四内核5次正值刷新读10→5、下一轮数值变化、0/负数/int边界原显示规则、不存在时长及原读取顺序、隐藏/无player与恢复。独立手写播放行期望验证格式，不调用被测helper生成预期。删局部复用应被计数捕获；跨轮缓存/裁剪策略变化应被新值与边界文字捕获。
- 最终ARMv7选择新百分比、C43合并、C42轨道、C41详情、C40音频、C32诊断文字及屏显设置。不跑全ABI/设备；仅逻辑读取变化，不改布局/样式，无视觉截图要求。
- 收益只计Controller正百分比路径的入口读取次数，不测CPU、帧率、总分配或整机收益。成功后task_guard finish本地原子提交及annotated恢复标签；独立revert回退，不推送。

## 实施与最终验收

- 有效旧版红灯：5项均在重复读取次数或顺序断言处失败，0错误/跳过，287秒。5次正值绑定读取10（期望5），最新5值读取8（期望5），8组边界读取13（期望8），隐藏后恢复2（期望1），读取顺序DPP（期望DP）；此前真实显示文字断言均通过，无夹具错误。证据c44-red.log、c44-red.xml。首轮构建4分46秒，后续仅完成必要实现与回归，不扩展范围。
- 生产差异仅原buffer拼接处：先局部String bufferedDuration按原调用formatDuration(player.getBufferedDuration())，再局部int bufferedPercentage取得一次返回值，判断与显示共用该读数。仍先时长后百分比，下一轮仍取新数据；无字段、跨刷新缓存、helper或API/布局/引擎改动，零值和负值仍不显示百分比，正值在本层不新增裁剪。
- 最终唯一绿灯命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdBufferedPercentTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDiagnosticsConcatTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdTrackSnapshotTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdVideoDetailsReuseTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdAudioReadTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDiagnosticsTextBindingTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --offline --console=plain。145秒退出0，7份开始时间后生成的新鲜XML：新百分比5、合并6、轨道6、视频详情5、音频4、诊断文字7、屏显设置14，共47/47通过，失败/错误/跳过0。证据c44-green.log及green-TEST-*.xml；成功后不重复运行。
- 新套件实测EXO/IJK/MPV/系统各5次正值绑定，percentageReads均5、durationReads均5；旧版首个EXO场景percentageReads=10，其余内核最终循环覆盖不冒称各自测过旧版。边界-2147483648/-1/0不显示百分比，1/99/100/101/2147483647按原规则显示；五轮新值37→80→0→-1→100逐次更新。
- 时长0/负数不显示时长，1秒及12秒原格式不变，各轮顺序均DP；诊断关闭、控制栏显示、diagnosticsVisible=false或无player不读时长/百分比，恢复时立即显示新81%且各读一次。计数观察只在PlayerManager数据边界，真实绑定/formatDuration/join/TextView执行，未用生产helper计算期望。
- Lead于2026-12-01 15:11 CST审查最终生产diff及新鲜XML后接受，git diff --check通过，仍只有原定三文件。跨刷新陈旧读数、时长读取顺序、百分比裁剪/隐藏规则、无player及GPU单例夹具隔离风险均由局部设计和行为测试处理，无未处理新产品缺陷。初始两份脏文档由guard继续保护。
- 纯逻辑减少同轮重复读取，不改布局/样式/刷新频率或缓冲策略，无视觉截图要求。构建仍有既有Gradle弃用提示，不改构建或ABI；本轮无夹具/环境失败，未启动全ABI或设备测试。
- 收益只限Controller正百分比路径getBufferedPercentage调用10→5；零值/负值原本每轮一次，不宣称这类场景也减少。真实Exo每次getter可能计算有效缓冲位置，但本轮未测调用耗时、磁盘范围成本、CPU、帧率、功耗或整机提升。未推送、未独立打包/安装APK、未操作设备。
- 仓外证据目录：F:/temp/webhtv-tvperf/buffered-percent-stage/。

## Recovery anchor

- C44运行1/3；有效旧版红灯、最终47/47定向回归、Lead最终diff验收及收益边界记录均完成，生产候选之后未再更改。
- 三任务文件仅Controller、新增BufferedPercentTest及本文；原有两份脏文档不归本任务。回退为独立revert本项；本地提交和annotated恢复标签以task_guard finish成功输出为闭合凭证，不推送。
- 唯一下一动作：task_guard finish原子本地提交及恢复标签，不重跑成功检查。
