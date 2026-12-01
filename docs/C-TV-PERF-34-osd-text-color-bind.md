# C-TV-PERF-34 — 跳过 OSD 已为纯白的重复颜色设置

## 范围与依据

- L1 / quick-fix，Lead直接执行，运行1/3；dev4基线 5216f89ead4408b743585d782efd83af12fb7ed9。仅修改 PlayerOsdController.java、新增 PlayerOsdTextColorBindingTest.java 与本文三个路径。两份初始脏文档 C-TV-PERF-16 和 upstream 合并评估继续受保护。
- OSD每秒经 render():266 调 setTextSize(miniSp)；原实现对四个角标与两个诊断文本框均重设纯白，共六次setTextColor(int)。Android 9 本机instrumented TextView：setTextColor(int)每次调用ColorStateList.valueOf、替换color list，再执行updateTextColors，即使最终颜色不变也会读取并解析drawable state。
- 最小改动仅当当前ColorStateList非stateful、default color已为白时跳过；若状态色表仍存在（即使当前状态显示白）或当前颜色非白，继续直接调用原setter将其重设为solid white，保持既有色彩契约。TextSize、文字、显隐、播放、采样和周期不变。渲染是单UI线程，不共享新状态。
- 初始脏路径 docs/C-TV-PERF-16-detail-overlap.md 和 docs/upstream-player-dependency-merge-assessment-2026-08-20.md 全程未编辑/暂存。无设备、设置、依赖或播放参数操作。
- 2026-12-01 01:02 CST（UTC+8）起；开始预计01:12–01:16，最终01:19完成验收，略超估时，原因是首次保留helper后撞见同套件既有静态源码契约要求保留四个直接setter调用，故调整为原调用点条件化而未改既有测试；之后只做必要复验。

## 验收与回退

- 红灯日志F:/temp/webhtv-tvperf/osd-text-color-stage/c34-red.log/xml。4项里2个颜色调用断言在旧实现上按预期失败，另有stateful色表和Before截图用例通过，零环境/编译错误。五次绑定时topLeft实际setter通知为5；原实现源中六个视图各有一处同样的无条件赋值。新测试通过真实MaterialTextView子类覆盖setTextColor(int)并调用super，不替代TextView绑定路径。
- 最小实现把六个调用点条件化，仍显式保留setTextColor(0xFFFFFFFF)调用和既有setTextSize位置。白色基线重复5次后，六个view的颜色setter调用都降为0；任意被外部改黑的具体View下轮恰好恢复一次；stateful（default白/pressed黑）selector依旧重置为solid white。并验证同场景图像不变。
- 初次最终合并验证中PlayerDisplaySettingSyncTest.playerOsdControllerForcesPersistentTextWhite以失败（该既有测试要求方法体包含四个直接setter调用，不是颜色回归）。根据失败行复核测试契约后将条件判断放回四个原调用点、且保持两个诊断setter原位。未修改其测试。修正后完整定向重跑通过。
- 最终唯一验收命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdTextColorBindingTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdRatioFormatTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDiagnosticsTextBindingTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDiagnosticsBoundsTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdTitleBindingTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --offline --console=plain。1分07秒退出0；本次新鲜XML共6 suites/38 cases，失败/错误/跳过均0。日志F:/temp/webhtv-tvperf/osd-text-color-stage/c34-green-final.log与final-TEST-*.xml。
- 视觉同场景证据：同Theme_App、1280×720、六栏固定文本，Before/After完整PNG SHA-256相同：b981dbfecbe0ca3a3a3cf2c0bca27d76e704dbe685718815c9735fd6730f4f39。是Robolectric渲染，不是电视设备截图；没有UI布局/样式变化。
- 收益边界：五次稳定纯白绑定场景内六视图原本有30次setter调用，本次实测全为0；这是已为solid white时减少setter执行，不折算CPU、掉帧、帧率、功耗或电视整机提速。
- Lead于01:19复审原六个调用点、状态色恢复、After图片和git diff --check；无其他待处理缺陷，保护脏文件不变。不打包、安装或推送。

## Recovery anchor

- C34运行1/3，红灯有效、原直接setter源码契约已通过保留调用点条件化来兼容；最终38/38定向测试及同场景像素一致均通过，Lead验收完成，只待原子闭合。
- 本任务只包含PlayerOsdController.java、PlayerOsdTextColorBindingTest.java和本文；原两份脏文档不归任务。
- 回退为独立revert C34提交；本地提交和annotated recovery tag以task_guard finish输出为闭合凭证，不推送。
- 唯一下一动作：task_guard finish创建本地提交与恢复标签，不重跑已通过测试。
