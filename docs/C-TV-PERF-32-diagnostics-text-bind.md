# C-TV-PERF-32 — 诊断文本相同时跳过重复赋值

## 范围与最小设计

- L1 / quick-fix，Lead直接执行，运行1/3；基线dev4 `766fa618b1ee4af4f01d5d8b556d1bc698f3898a`。只改 `PlayerOsdController.java`、新增 `PlayerOsdDiagnosticsTextBindingTest.java` 和本文。原有C16文档与上游合并评估索引两份脏文件受task_guard保护，不改/不暂存。
- 目标：诊断主栏/设备信息栏的最终显示字符未变时，跳过对应setText；每次仍调用getDiagnostics重新生成最新内容，更新窗口宽高、文字大小和显隐。没有新增缓存、状态、抽象或公开API，不降低采样/刷新频率。
- 当前 `PlayerOsdController.java:414–429` 无条件赋值两个TextView；`:981–1066`生成诊断内容，`:1866–1870` DiagnosticsText为两个String，不含Span。横屏主栏=main、附栏=extra；竖屏主栏=all、附栏隐藏。先前C28/C29已在本控制器建立比较TextView实际getText与新String的局部等值模式，本项沿用该设计。
- 拒绝缓存诊断快照、只按上次输入跳过、比较字符串引用或降低采样频率：它们会损失实时性或忽略外部View修改。只在最终呈现文字相同且仍正常更新显隐/布局的前提下跳过赋值。
- 开始2026-12-01 00:24 CST（UTC+8），目标00:34–00:39；测试/修正7–10分钟，验收和闭合3–5分钟。不操作设备、偏好、依赖或播放器/画质参数。

## 验收与回退

- 测试在真实Controller的setDiagnosticsPanel和真实view_player_osd布局上挂TextWatcher；只在测试中替代昂贵的实时诊断字符串获取及采样器启动/停止，用可变String构造实际私有DiagnosticsText，避免开启设备/GPU采样。PlayerManager仅使用无引擎构造shadow作为非null身份。不得shadow被测绑定方法/TextView.setText/TextWatcher本身。
- 红灯应证明5次稳定文字分别通知5次；绿灯只首次。变化输入、两栏独立变化、横/竖布局切换、外部View改写、空值输出、设置和控制层显隐/缺少播放器要保留；每次可见绑定依旧读取新的诊断字符串。
- 同主题与1280×720的Before/After PNG，要求图像一致。新增回归及C28–C31和既有屏显契约定向验证；不全ABI、不装机。
- 只报告TextView真实文本通知减少，不能称为CPU、帧率、功耗或整机平均提速；诊断主栏实时变化时仍会正常赋值。通过task_guard finish本地原子提交和唯一annotated恢复标签，不推送；回退为单独revert本项。

## 实施与最终验收

- 生产差异只有setDiagnosticsPanel内的两处赋值：先选择横屏main或竖屏all，再分别比较两个TextView当前字符；只有不同才setText。getDiagnostics、采样启动、窗口尺寸、文字大小与显隐路径仍每次照常执行，没有新缓存/状态/API。
- 有效红灯：原生产实现7项中5项在重复赋值断言处失败，另外显隐与截图2项通过，零环境错误；连续5次相同输入，实际TextWatcher通知main=5、extra=5。仓外 F:/temp/webhtv-tvperf/diagnostics-text-stage/c32-red.log/xml，用时3分05秒；Before图已在同轮生成。
- 最终唯一绿灯：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDiagnosticsTextBindingTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDiagnosticsBoundsTest --tests com.fongmi.android.tv.ui.custom.MiniProgressViewTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdBottomBindingTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdTitleBindingTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --tests com.fongmi.android.tv.ui.activity.TmdbDetailInlineOsdTitleTest --tests com.fongmi.android.tv.player.PlaybackSpeedMeterTest --offline --console=plain；1分17秒退出0，8份开始时间后生成的新鲜XML共70项，失败/错误/跳过均0。未重跑已经成功的不变测试。
- 新增7项真实绑定用例覆盖：两栏同值重复、两栏独立变化、横竖布局合并/拆开、外部View改写后恢复、不同CharSequence同字符不重复赋值、空内容隐藏及恢复、设置/控制层/缺少播放器/诊断隐藏。每次可见绑定均读取测试提供的新诊断快照，5次绑定读取5次，通知仅main=1、extra=1。测试替代只在诊断内容生成和采样启动/停止处，不替代被测setDiagnosticsPanel或TextView行为。
- 视觉证据：同R.style.Theme_App、同1280×720与固定文字，c32-before.png与c32-after.png均生成，PNG字节SHA-256完全相同：6fd1858af90b163248e1d5f849a799e52b50093baea247f35da1dbd15ac9ccf9。Lead已查看Before内容，After全文件相同；这是本机Robolectric渲染而非电视设备截图。
- 2026-12-01 00:34 CST Lead审查最终差异和测试契约，git diff --check通过。采样缓存/方向切换/外部修改/显隐风险已由保持原调用路径及上述用例处理，未发现待处理产品缺陷。原有Gradle弃用提示不属本范围，不扩界。
- 收益仅限稳定文字输入的两栏通知各5→1；实时变化的主栏仍正常setText，未测量通常播放期的平均变化率、布局次数、CPU、帧率、功耗或整机提速。没有独立打包或安装APK、操作设备或更改其偏好。
- 仓外证据目录：F:/temp/webhtv-tvperf/diagnostics-text-stage/，包含red/green日志、新鲜XML及Before/After PNG。原有两份脏文档继续由守卫保护。

## Recovery anchor

- 运行1/3，生产最小修正、70/70定向回归、同场景图像一致及Lead差异验收均完成；只待本地原子闭合。
- 当前任务文件仅PlayerOsdController.java、PlayerOsdDiagnosticsTextBindingTest.java和本文；无未处理的新产品缺陷。
- 回退：独立revert本任务提交；本地提交和annotated恢复标签以task_guard finish成功输出为闭合凭证，不推送。
- 唯一下一动作：执行task_guard finish原子提交和创建恢复标签，之后不重复已通过的回归。
