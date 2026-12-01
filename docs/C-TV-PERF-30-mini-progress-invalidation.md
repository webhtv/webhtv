# C-TV-PERF-30 — 相同迷你进度条值跳过重复重绘

## 范围与决策

- 目标：MiniProgressView 在输入的位置/时长经过自身原有裁剪后数值相同时，不重复调用 invalidate。位置或时长改变仍立即 invalidate；绘制公式、刷新周期、尺寸/生命周期及外观保持不变。
- L1 / quick-fix，Lead 直接执行，运行1/3；dev4 基线 `4b715453d79d56b1ce02d1590731d2d53ff4af43`。仅允许修改 `app/src/main/java/com/fongmi/android/tv/ui/custom/MiniProgressView.java`、新增 `app/src/testLeanback/java/com/fongmi/android/tv/ui/custom/MiniProgressViewTest.java` 与本文。
- 原有脏文件 `docs/C-TV-PERF-16-detail-overlap.md`、`docs/upstream-player-dependency-merge-assessment-2026-08-20.md` 受保护。不得加入任务、改动或提交；无设备、设置、依赖、画质或播放器参数操作。
- 2026-11-30 23:35 CST（UTC+8）起，预计23:41–23:45结束。

## 代码依据与取舍

- Controller `PlayerOsdController.java:468–479` 每秒读取当前位置和时长，并对 MiniProgressView 调用 `setProgress`；`MiniProgressView.java:38–41` 原来每次归一化两值并无条件 `invalidate()`，即使播放暂停后位置/时长稳定也会重复请求重绘。线上只有该控制器一个生产调用点。
- 原代码将 duration clamp 到 0 下限，再将 position clamp 到 `[0,duration]`，duration=0 时 position 恒为0；此规范化契约必须保持。局部最小修正应先完成相同归一化，再与实际保留字段比较，不引入“原始输入”缓存或不同相等判定。
- Android 官方 API 入口 `https://developer.android.com/reference/android/view/View`（2026-11-30 访问，读取桥仅返回聚焦的模型摘录而非原文，不单独作为正确性证明）。本轮按既有源码状态和真实回调/Bitmap 红绿测试决定局部等值跳过；无新依赖/产品行为/外部接口，不改变平台布局生命周期。
- 不更改 render 的1秒循环或播放采样：仅当归一化后的 position 和 duration 均等于当前 View 实际状态时提前返回；若只有 duration 变而已播放宽度相同，仍 invalidate，以准确遵循承诺的两字段绘制状态更新。

## 验收与回退

- 先用 Robolectric SDK28 的真实 MiniProgressView subclass/方法回调写 `setProgress` 行为测试，在现有实现运行，证实相同值会重复 invalidate 且真实 Canvas/Bitmap 区别可见，再实现最小等值跳过。
- 覆盖首个请求、连续相同位置/时长、位置变、时长变但比例不变、pause等值、duration≤0、负值/超过边界的 clamp；Canvas 像素守卫保持 track/played 配色和宽度语义。
- 最终跑唯一 `:app:testLeanbackArmeabi_v7aDebugUnitTest` 任务的新增 View 行为、C29 底部屏显、C28 标题及 `PlaybackSpeedMeterTest`/屏显设置/内嵌标题风险相关测试；不全 ABI、不操作设备。图形行为由真实 Bitmap 断言；本改动不修改视觉布局或样式，不需 UI 前后截图。
- 只报告同一输入不再提交无变化的 invalidate；不推断 CPU、掉帧或整机平均提速。通过 `task_guard finish` 原子本地提交并创建唯一 annotated recovery tag；不推送。回退为单独 revert 该提交即可。

## 实施、风险处理与验收

- 生产差异限于原 setProgress 方法：先保留原 Math.max/Math.min 归一化；只有两个字段与新规范值不同才赋值并 invalidate。无额外缓存字段，没有改绘制方法或调用者，尺寸/显隐/播放器采样/1秒周期不变。
- 初始测试未产生业务证据：Windows 测试 JVM 缺少 conscrypt_jni，已仅在本测试沿用 C28 的 @ConscryptMode(OFF)；有输出截断的首次工具调用并未自动重跑，先收集实际进程和 XML 后才归类。
- 绘图断言先前把透明画笔原色直接当成最终像素，漏掉预乘舍入及 source-over；已修为正确的alpha（track=72、played叠加=244）和RGB通道±2的回转舍入精度。旧实现的两个纯Bitmap用例通过；实际颜色/边界未修改。测试桩缺少Color通道API，则用标准ARGB位运算替代，只改测试。
- 有效最终红灯：c30-red-decisive.log/xml，7项测试中5个等值重绘断言失败、2个绘制行为通过，零环境错误；5次相同有效输入实际invalidate=5而预期1。期间 c30-red-final.log 是测试编译错误，其后误复制的旧3项XML不是新测试结果，明确弃用；后续按开始时间校验XML新鲜度。
- 唯一最终绿灯命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.MiniProgressViewTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdBottomBindingTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdTitleBindingTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --tests com.fongmi.android.tv.ui.activity.TmdbDetailInlineOsdTitleTest --tests com.fongmi.android.tv.player.PlaybackSpeedMeterTest --offline --console=plain。退出0，用时2分41秒，6份新鲜XML总58项，失败/错误/跳过0。仓外 F:/temp/webhtv-tvperf/mini-progress-stage/c30-green-acceptance.log 和 green-TEST-*.xml。
- 覆盖：相同5次、position变化、duration变化、同比例的双字段变化、不同原始值归一为相同、零初始化、Long极值、负/过大位置、未知duration、精确已播放边界、颜色及透明混合、尺寸/显隐变化后绘制。图形用例通过，不是截图或物理显示测量。
- Lead已读最终生产diff和测试契约；git diff --check通过，未发现需跨界的产品缺陷。原有Gradle/JVM native access、32位库及弃用API提示非本项变更，不扩界。原有两个脏文档被守卫保护。
- 收益仅为本受控用例5次相同setProgress的invalidate请求5→1，初始归一值全0不再发重复请求；不报告实际少绘制的帧数、CPU/功耗或整机平均提速。没有独立打包或安装APK，没有操作设备或偏好。
- 原23:41–23:45估时被测试JNI、像素假设/桩API适配及较慢Gradle超出；已停止可选探索，只完成本三文件最小单元，于2026-12-01 00:02 CST进入本地闭合。

## Recovery anchor

- 状态：运行1/3，实施与Lead验收通过，58/58；生产只有一个方法的归一化等值判断。保持画质/兼容/绘制契约，无待处理产品缺陷。
- 当前文件：MiniProgressView.java、MiniProgressViewTest.java及本文；其他改动不归本任务。风险/环境问题均已在上方说明处理，红绿日志仓外可追溯。
- 回退：独立本地提交可单独revert，唯一恢复标签由task_guard finish生成，不推送；以finish成功输出为提交/标签闭合凭证。
- 唯一下一动作：执行task_guard finish完成原子提交和标签，之后不重复成功回归。
