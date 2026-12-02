# C-TV-PERF-31 — 诊断面板最大宽高相同时跳过重复布局请求

## 范围与决策

- L1 / quick-fix，Lead直接执行，运行1/3；dev4基线 `03042725af187b9fd1e157c27c42996a35af5cb4`。目标：只在诊断文本框当前像素最大宽高与实时计算结果不同时调用对应setter。不改尺寸公式、主题、排版、诊断内容/采样或播放。
- 允许路径：`PlayerOsdController.java`、新增 `PlayerOsdDiagnosticsBoundsTest.java`、本文；task_guard已启动。保护原有脏文件 `docs/C-TV-PERF-16-detail-overlap.md` 和 `docs/upstream-player-dependency-merge-assessment-2026-08-20.md`。不操作设备、设置、依赖或构建配置。
- 2026-12-01 00:10 CST（UTC+8）开始，目标00:23–00:29；红绿与修正8–12分钟、验收与闭合4–6分钟。

## 依据和最小设计

- `PlayerOsdController.java:487–598`媒体徽标已有signature/布局参数等值保护，不重复优化。当前候选为 `updateDiagnosticsWidth():432–454` 的两TextView各自setMaxWidth/setMaxHeight；构造器和诊断显示刷新路径调用它，每秒对相同值仍调用setter。
- 本机Android9框架实物：`C:/Users/Maple/.m2/repository/org/robolectric/android-all-instrumented/9-robolectric-4913185-2-i7/android-all-instrumented-9-robolectric-4913185-2-i7.jar`；2026-12-01以JBR javap反汇编验证原始instrumented TextView实现，setMaxWidth和setMaxHeight每次直接写字段并无条件requestLayout+invalidate；getMaxWidth/getMaxHeight在非像素模式返回-1。这是本项直接本地依据，不把getter调用减少本身当性能收益。
- 保持原状有4次/刷新无效布局请求；降低采样频率或缓存窗口尺寸会错过外部/方向变化，拒绝。沿用本控制器updateDiagnosticsWidth已对panel params.width比较后才setLayoutParams的既有局部模式，仅给4个文本框setter增加实际getter比较。
- 比较的是TextView当前真实像素模式值，不是上次输入；外部setMaxLines/setMaxEms后getter=-1，因此下次应正确恢复像素模式。保持每次读取root实际宽高、metrics回退、padding/scale及诊断字体。

## 验收与回退

- 先用真实view_player_osd布局、MaterialTextView子类（仅覆盖requestLayout计数并调用super）、实际Controller写红灯；稳定尺寸5次刷新时两文本框不再各产生10次多余布局请求。
- 覆盖root横/竖屏和尺寸变动、实际文本框外部上限修改、maxLines/maxEms模式转回像素；无上次输入缓存。
- 同viewport1280×720和主题对真实布局生成Before/After PNG，完整位图比较；不改视觉规则。新增回归及既有标题/底部/迷你进度/屏显契约定向验证，不跑全ABI、不装机。
- 成功由task_guard finish原子本地提交及annotated recovery tag，不推送；回退为单独revert本项。只报告减少的布局请求，不外推实际布局遍数、CPU、帧率、整机或真机平均提速。

## 实施与最终验收

- 生产差异只有updateDiagnosticsWidth内4个setter前增加真实getter比较；无新状态，无外部API/时序/布局公式变化。没有改字体、颜色、padding、scale、实际诊断内容、采样器、播放参数或1秒循环。
- 新增测试用真实view_player_osd和MaterialTextView子类，仅覆盖requestLayout计数并调用super。原实现：5项中4项语义用例通过，1项稳定上限断言按预期失败，零环境错误；5次相同尺寸更新时main=10、extra=10（合计20）。证据 F:/temp/webhtv-tvperf/diagnostics-bounds-stage/c31-red.log/xml。
- 最终唯一一次绿灯：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDiagnosticsBoundsTest --tests com.fongmi.android.tv.ui.custom.MiniProgressViewTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdBottomBindingTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdTitleBindingTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --tests com.fongmi.android.tv.ui.activity.TmdbDetailInlineOsdTitleTest --tests com.fongmi.android.tv.player.PlaybackSpeedMeterTest --offline --console=plain；40秒，退出0，7份开始时间后生成的新鲜XML总63项，失败/错误/跳过均0。新增5项的稳定请求main=0、extra=0，其他语义也通过。
- 风险验收：窗口1000×600→600×1000→800×600时两框宽高/缩放立即对应实时尺寸；外部改宽高后恢复；maxEms/maxLines切换会让getter返回-1，仍恢复像素模式。没有使用上次输入缓存，因此不会跳过实际View被外部更改的情况。
- 视觉证据：真实布局/同R.style.Theme_App、同1280×720、同文字，c31-before.png和c31-after.png均生成，PNG字节SHA-256完全一致：1938d0a6cf3f470e20663f6ff0a6d560cfa04686ef9dfe5c1d9955abd7db3a44。Lead已看Before内容，After全文件相等，证明本场景图像无差异；这是本机Robolectric渲染，不是电视设备截图。
- Lead审查最终4行生产差异、测试契约与风险门槛；git diff --check通过，守卫保护两份初始脏文档。发现的像素模式风险已通过真实getters和恢复测试处理；没有未处理的新产品缺陷。原有Gradle弃用提示不属本范围，不扩界。
- 收益严格限于helper内稳定宽高setter导致的requestLayout从本用例20→0；不代表整个诊断面板无布局，也不代表实际布局遍数、帧率、CPU或整机性能提升。没有独立打包/安装APK、操作设备或更改其偏好。
- 仓外证据目录：F:/temp/webhtv-tvperf/diagnostics-bounds-stage/，含red/green日志、新鲜XML及Before/After PNG。2026-12-01 00:17 CST完成Lead验收，未重跑成功测试。

## Recovery anchor

- 运行1/3，生产最小修正、63/63定向验证、同场景图像一致及Lead最终差异审查均完成；只待本地原子闭合。
- 当前任务文件仅控制器、PlayerOsdDiagnosticsBoundsTest.java和本文；原有两份脏文档不归本任务。
- 回退：单独revert本任务提交；本地提交/annotated标签以task_guard finish成功输出为闭合凭证，不推送。
- 唯一下一动作：task_guard finish原子提交和创建恢复标签，之后不重复已通过的回归。
