# C-TV-PERF-04 — 电视 32 位遥控浏览独立基线

## Recovery anchor

- 目的：在用户授权的 emulator-5556/Leanback ARMv7 上，采三个同输入的本地目录焦点移动与卡片绑定/帧数据，之后仅针对实测热点优化。不是首页、站源或播放全流程测量。
- dev4 起点 276b56b2f958ff508e5e754bc25193b6fbe6a2f3，原工作区干净，守卫 C-TV-PERF-04-browse。只修改 app/src/androidTestLeanback/java/com/fongmi/android/tv/perf/VodBrowsePerformanceDeviceTest.java、本任务文档和索引；生产及 debug 宿主均不改，无保护的其他脏路径。
- 2026-11-30 01:56 CST，预计 20–35 分钟（02:16–02:31），夹具/构建 12–20、5556 采样/复原 5–10、分析 3–5 分钟。遇阻先分类并停止可选工作。
- 现状：已确认原 Android 9/armeabi-v7a 包、Gradle、系统帧 API 与 Leanback 组件，尚未实验性修改设备。
- 02:03 CST：夹具已加入。原全量 AndroidTest 构建阻塞于未改的 OriginIsolationPlaybackTest.java:464（本变体无 R.id.errorText，日志 build-tv32.log）。保持其原状，改用仓库外 init 仅选择本夹具的 JavaCompile 输入；Release/目标包及其它任务不受影响，不将隔离构建当作全量测试通过。
- 02:04 CST：夹具独立构建通过（33 秒），保留于 F:/temp/webhtv-tvperf/browse-stage-tv32；目标包 SHA 5bd3914555fa7eeb5914c3ecab4731d72d7b2c9354064a6fd69d20c166c0c750，测试包 SHA d5e77d9c51bf134d43dcebf16e80813921b137a49c58766e28b6112af17348ff。
- 5556 run1/3 在宿主 Python 签名调用前置失败，0 安装。Lead 独立用 SDK apksigner 核验原包、目标包、测试包：均 v2 有效，单证书 SHA 95e4b2e7043f82a052bebfe1bd44a4a6df3eb383f2d01688144d60e27cff7e4d。第2次保留这项证据并以三个固定已核签字节的散列作启动门，不再走出错的子进程签名封装；候选不重建。
- run2/3 同样在预检（宿主 manifest 字符串处理）阻塞，设备零写入；Lead 用 AAPT 直接核实目标包和 androidx.test.runner.AndroidJUnitRunner 归属，依旧以已验证的三个 APK 字节作为签名/身份门。test dex 必须存在夹具。run3 正式测量前完整 --preflight 已只读通过。
- 02:09 CST：run3/3 三轮验收通过（仅这一次发生安装和设备测试），1/1 夹具、60 次有效焦点移动、1248 帧、0 回调丢弃、原包/设置恢复与临时测试包删除通过。
- 唯一下一动作：原子封存浏览基线，再验证帧耗时与卡片绑定是否有可量化相关性；没有根因证据就不改视觉和动画。

## 证据与方案（2026-11-30）

- 本地 #276b56b：TypeFragment.java:156–164,213–244 用 CustomVerticalGridView、ItemBridgeAdapter、ListRow、CustomRowPresenter、VodPresenter；VodPresenter.java:52–67 真实选择 ViewHolder、绑定、解绑。重绑分配与帧退化目前只是待验证，不为了凑数改卡片。
- TmdbScrimHostActivity / debug/AndroidManifest.xml:7–11 与 TmdbPersonScrimPixelDeviceTest.java:25–35：当前调试包中已有非导出横屏宿主及 ActivityScenario 先例，可隔离夹具，不启用真实用户站源或改主题设置。
- [Android API28 FrameMetrics.java](https://android.googlesource.com/platform/frameworks/base/+/android-9.0.0_r1/core/java/android/view/FrameMetrics.java)（直接解码实际源码，A）：TOTAL_DURATION 为纳秒、FIRST_DRAW_FRAME 单独过滤、INTENDED_VSYNC_TIMESTAMP 可按单调时间窗归属。合成场景仅比较同设备同窗，并单独记录被丢弃的回调；不是物理呈现/帧率高低。
- 不选择直接滑当前推荐：站源/缓存/数据不可控。也不只做脱离布局的 onBind 微测：不经过真实网格焦点和帧调度。选择只在测试 APK 构造生产同类目录控件，固定本地海报/容量和遥控输入。无上游候选移植，依赖、协议、布局、权限、性能参数与画质保持；不声称其他项目结果可外推。关于窗口/绑定测量依据是运行平台与本地调用点，第三方格式和论文不适用。

## 基线结果：5556 ARMv7 Leanback Debug（2026-11-30）

隔离构建命令：gradlew.bat -I F:/temp/webhtv-tvperf/browse-stage-tv32/tv32-fixture-only.init.gradle :app:assembleLeanbackArmeabi_v7aDebug :app:assembleLeanbackArmeabi_v7aDebugAndroidTest --offline --console=plain（33 秒成功）。临时 init 仅过滤指定 ARMv7 AndroidTest 的 JavaCompile 输入为本夹具；源集合由构建断言，test dex 类名、目标包与 runner、原/新/测试包单证书 v2 均通过。目标功能没有改动；不将旧 OriginIsolationPlaybackTest.java:464 的 R.id.errorText 编译问题归因于夹具，也没有放宽全量 AndroidTest 或声称它通过。

目标包 SHA-256 5bd3914555fa7eeb5914c3ecab4731d72d7b2c9354064a6fd69d20c166c0c750；测试包 SHA-256 d5e77d9c51bf134d43dcebf16e80813921b137a49c58766e28b6112af17348ff。run1/2 分别在签名/manifest 宿主封装前置失败，发生 0 次设备安装。run3 对实际 APK 先独立核查再按固定散列启动；com.silent.android.webhtv.test 原不存在，仅执行 VodBrowsePerformanceDeviceTest#measureFixedCatalogDpadMovement，同一测试进程里三次重建调试宿主与目录，1/1 通过。

| 样本 | 有效移动 | 帧数 | 超 16.7 ms 帧数 | 帧 p50 / p95 (ms) | 焦点稳定 p95 (ms) | 绑定数 / p95 (ms) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 1 | 20 | 401 | 315 | 18.390 / 38.819 | 383.809 | 85 / 2.597 |
| 2 | 20 | 417 | 356 | 18.678 / 35.616 | 380.908 | 85 / 1.771 |
| 3 | 20 | 430 | 338 | 18.375 / 21.171 | 378.809 | 85 / 0.954 |

每次冷画面排除、预热上下各一步；正式上下各十步，逐步要求目标行、实际子焦点和滚动空闲。总 1248 帧，帧回调丢弃均为 0。帧 p95 取三轮各自 p95，再描述波动，不把均值当作设备帧率；16.7 ms 是报表固定预算指标，不等于 Android 系统 jank 或物理掉帧。接收按键到焦点+滚动稳定包括平滑滚动、采样间隔，并非输入到画面延迟。绑定本身波动与帧 p95 同时存在，不能推出因果或适合更改焦点策略；固定本地海报数据不覆盖网络和高分辨率图。若后续需要改变可见动画，单独批准并做等场景视觉对照。

独立读回：恢复原 app SHA-256 9d7195e65f813cc169e2d7670ec676eaaf0c36e90e49d65f330527a89508160c、测试包不存在，前后主偏好文件散列一致，无改设置、清 app 数据、清 logcat、卸载目标 app、操作其他 app 或设备。日志与脚本 F:/temp/webhtv-tvperf/browse-stage-tv32/；以 attempt3/catalog-benchmarks.log、sampling-audit.txt、lead-catalog-baseline.json、lead-restoration.txt 为验收证据。

## 验收

- 固定 14 行 × 5 卡、测试生成内容及本地海报（无测试网络请求）、原生产卡片 presenter 和 grid；预热往返后用真实 D-pad 输入，下行 10 次、上行 10 次。每次目标行和实际子 View 焦点均确认；无切站/更改配置。每轮独立宿主布局，重复 3 轮同条件。
- 逐轮 test 输出固定协议：动作数、有效帧数、超过 16.7ms 的帧数、FrameMetrics p50/p95、焦点移动 p95、Vod bind 数/p95 及回调丢弃数。排除 first draw、未在动作时间窗的记录，不用空帧或无焦点的数据。不得用重试补齐无效样本，不将这个局部夹具等同整机流畅度。
- 必须验证只打 ARMv7 调试包和自己的 instrumentation；单证书、版本、包身份同原包，原 app 已保留 SHA-256 9d7195e65f813cc169e2d7670ec676eaaf0c36e90e49d65f330527a89508160c。只在 emulator-5556 临时覆盖指定 app；com.silent.android.webhtv.test 必须原不存在且使用签名验证的测试 APK，结束唯一移除本次安装的测试包并回退原 app。保留应用数据，不改设置，不读取用户站源、不操作其他包/设备。不保存原始 UI 或用户日志。
- 通过三轮有明确归属的仪表数据与原包独立恢复，归档基线后再决定是否有值得优化的热点；纯测量不算性能收益。无视觉布局改动，不主张视觉对照。
