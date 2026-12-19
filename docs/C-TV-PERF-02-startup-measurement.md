# C-TV-PERF-02 — 启动分段测量与可验证基线

## Recovery anchor

- 目标：补齐当前版本电视端分段证据。在上一轮 5554 停止后，改在用户授权的 emulator-5556 电视 ARMv7 取得三次可比冷进程启动。仪表化与基线不等同于性能优化。
- 基线：dev4 / e426619ecb59117609b3f577ed2851a504df488c，初始工作区干净；第一阶段S1 8be04d6ae6b2dee12083e5b792fbd779bf591183、S2 e426619ecb59117609b3f577ed2851a504df488c已提交/tag，前文档“即将提交”为提交前记录，不重复finish。
- 决策：用户要求下一阶段，选择模拟器自动验证，并在发现其他测试包占用后明确“允许现在使用5554”。仅本包安装/受控启动，保留配置、不清数据、不修改/卸载其他包。
- guard：C-TV-PERF-02-startup，standard，明确11路径。代码/分析/设备准备并行，Gradle仅实现代理使用，Lead独立验收后才构建/安装采样。
- 时间：2026-11-29 22:49 CST起，35–50分钟，目标23:24–23:39；实现测试15–20分钟，构建采样15–20分钟，收尾5–10分钟。先验门禁不因耗时放宽。
- 当前状态（2026-11-30 00:38 CST）：Java 14/14、Python 19/19及电视APK已验收；C采样run1未通过：时间窗起点空、终点15.000，三个日志均空，合格样本0/3。候选/回退分别仅安装一次，已独立核验5554原包SHA和两个调试键均不存在。工作区11个任务路径仍由guard保护，未提交。
- C采样run2（00:51 CST）：15.050秒干跑与过滤门禁通过，#1 AM返回ok但无唯一新PID，停止，#2/#3未执行；有效样本0/3。原APK及两个未设置的debug键均恢复，Lead独立复核。设备日志恢复10条分段片段，但缺四项首页证据，只用于下一轮定位，不作为基线。未提交。
- C 采样 run3/3 已结束（2026-11-30 01:01 CST）：15 秒干跑和历史启动事件解析通过；设备在任何写入前已观测到 debug_log=true，与 run2 结束时的 absence 读回不同，成因未知。原包 SHA 与此前一致，categories 仍不存在。保护门拦截，未安装、启动、停包或改调试设置；本轮有效样本 0/3，无 run4。
- 5554 阶段此前已暂停并归档，诊断改动无提交保留；仍禁止对 5554 重采。2026-11-30 01:11 CST 用户新授权仅在 emulator-5556 上自主分阶段验证优化电视版 32 位（Leanback/armeabi-v7a）。归档 HEAD/干净起点及当前 11 个任务文件逐一相符，无其他脏或暂存路径；已按这些精确路径接续任务守卫，不改无关文件。
- 5556 运行条件：API 28、1920×1080/280dpi、约 4GB，x86 上使用 libnb ARM 转译，原装本包 versionCode 560、主 ABI armeabi-v7a 且有 Leanback 入口，原包 SHA-256 9d7195e65f813cc169e2d7670ec676eaaf0c36e90e49d65f330527a89508160c，两个调试键原未设置。不能用模拟器推断低配电视真实收益。
- 5556 回退 APK 已保留并核对 SHA/单签名证书，采样器无应用动作干跑通过（15.110 秒；旧/新/替换 PID、空日志和异常时间窗判定，协议过滤 2 正例/9 负例）。证据目录 `F:/temp/webhtv-tvperf/startup-phase2/tv32-5556`。尚未安装、启停本包或更改偏好。
- ARMv7 定向 JVM 测试 14/14（无跳过）与 Leanback Debug APK 构建通过，耗时 8m26s。5556 三次冷启动采集/恢复任务 `pwsh-0a1d5b3169f84e1d` 正在先验证候选签名、版本、ABI、入口及原包哈希。
- 5556 验收通过（2026-11-30 01:24 CST）：三个冷进程各 15.050 秒、14 条完整记录，共 42 条；Lead 离线复算 0 非法、0 缺失，逐一比对 AM 事件、协议 PID、窗口结束 PID。原 APK SHA 及两个偏好键已独立读回。
- 唯一下一动作：以本单元的原子提交及 `recovery/C-TV-PERF-02-startup/` 标签封存 5556 基线；在独立阶段审查 `background.nsd` 热点，不把后台阶段计入已绘制回调的提速。

## 1. 已批准范围和完成标准

本单元只测量，不改变原始初始化顺序、线程、延迟、异常处理、遥控/布局/画质或后台服务功能。当前阶段完成必须满足：

1. 调试开关关闭时无新增日志，开启后生成固定字段、脱敏的单调时钟阶段记录。
2. 正常/异常路径都有成对测量，计时不吞异常、不更改返回值/锁范围；原有worker/lightweight提前返回保持。
3. 包身份可核验（HEAD+dirty状态、flavor、ABI、APK hash），同设备/同配置三次启动；报告缺失证据，不凑数。
4. 采样后恢复debug开关与categories原值；不清数据、不保留用户内容日志，不操作其他测试包。
5. Lead读diff并运行风险相关验证；原子commit和本地恢复tag，不push。

不做：启动后台化、扩大图片缓存、关闭功能、原生/播放器依赖升级、低配硬件收益宣称。后续优化须由测量结果形成具体建议，不能借本授权扩大行为。

## 2. 既有事实与证据

- App.java:210–235 先处理主进程/轻量进程门禁，:219恢复调试开关；既有后台预热保留。
- App.java:298–306 顺序启动多个后台服务；:323–327只是主Looper延迟1200ms，不是后台线程。原日志是相对wall clock的整体cost，不能归因子阶段。
- RemoteAgent.java:69–72 synchronized start内同步reload；RemoteStore.java:46–61 synchronized方法内有文件检查/读JSON/序列化/偏好回退；2MiB限额保留。
- HomeActivity.java:172 inflate、:183 onCreate、:190 initView；:212–220在OnPreDraw后root.post回调。此回调不是硬件呈现或用户可操作状态，不命名为TTFD/真实首帧。
- DebugLogStore.java:29–39有现有启用/category门控；SpiderDebug.java:55–61提供startup tag日志与现有脱敏/缓冲。无需修改catvod或扩展DiagnosticEvent全局schema。
- 第一阶段S3缺安装revision及方法边界trace，本轮通过当前构建及新增边界补齐，不重复旧被动logcat检查。
- 22:46四台模拟器前台均为com.fongmi.android.tv.espseekproof；用户仅授权占用5554，不清理其他测试进程。

## 3. 设计与冻结输出接口

复用现有startup日志标签，新增App层StartupTrace辅助类，不更改catvod日志实现。所有阶段名来自固定白名单，不接受配置/URL/路径/异常message等数据。

每条日志消息的稳定正文：

    startup-perf-v1 pid=<decimal> kind=<span|marker> stage=<fixed-id> start_ns=<decimal> end_ns=<decimal> duration_us=<decimal> thread=<main|background> outcome=<ok|error>

- 时钟使用SystemClock.elapsedRealtimeNanos或等价Android单调时钟；duration_us=(end-start)/1000，不用currentTimeMillis测时。
- span起止同线程且end>=start；marker start=end、duration_us=0。pid用于按进程隔离，线程不输出用户线程名。
- 固定stage：app.on_create，home.on_create，home.inflate，home.init_view，home.after_predraw（marker），background.total，background.server，background.proxy，background.sync，background.remote，background.nsd，background.lab，remote.reload_call，remote.reload_body。
- app.on_create从正常主进程onCreate开始计时，在debug开关恢复后才可记录；允许入口一次无条件单调时钟读取，不提前读取配置以开启诊断。不对worker/lightweight增加功能工作。
- remote.reload_call在RemoteAgent调用前后；remote.reload_body在synchronized方法已持锁后。差值是锁等待及计时/日志开销的上界候选，不宣称纯锁等待。
- 记录嵌套阶段不能相加当总耗时；新增日志本身对timing有扰动，结果只用于同仪表版本比较。
- 基线构建信息沿用env.device与实际构建输入/APK hash；该计时行不复制用户配置。
- 现有OnPreDraw后的post点仅作为home.after_predraw观测标记，不增加监听器、不延迟UI、不调用虚假的reportFullyDrawn。

分析脚本输入为每次启动单独日志文件，可含logcat前缀；只解析上述版本正文。每run按pid分组，对span汇总count/min/median/max_us；跨run给同stage的count/min/median/max，不求和嵌套span、不冒充CPU用时。输出JSON，记录缺失/非法记录及marker；非法数字/倒时钟/字段不合法不能静默当0。未知版本不能当v1。本工具不自动宣称瓶颈或优化收益。

## 4. 研究依据与备选

沿用第一阶段已实际读取的精确来源，不重做无关研究：

| 来源/访问日期 | 支持的设计与限制 |
| --- | --- |
| Android startup analysis，https://developer.android.com/topic/performance/appstartup/analysis-optimization，2026-11-29 | 先观察关键路径、主线程I/O与锁竞争，区分TTID与TTFD；不是把全部任务搬线程 |
| Android rendering，https://developer.android.com/topic/performance/vitals/render，2026-11-29 | 同设备同场景测量，区分布局/绑定/提交；debug与模拟器不可外推低配真机 |
| Android SystemClock API，https://developer.android.com/reference/android/os/SystemClock | elapsedRealtimeNanos用于单调经过时间；具体实现须核验SDK/API24可达，无新依赖 |
| Jellyfin SessionInitializer a99953e542c5680dd1911611cab891e21d54a755 | 保留初始化依赖与生命周期；不是本轮异步化许可 |
| SmartTube PlayerUIController d158f99dc86e3417e0b5bbb2f6486812c3c68c4b | 去重/清理原则已有先例；不借用其计时参数 |
| 本地App/Home/Remote及现有测试，e426619ecb59117609b3f577ed2851a504df488c | 固定测量边界及功能合同；直接代码依据优先于历史文档猜测 |

证据类别：官方/本地源码/成熟项目已覆盖；已有issue gralloc与本轮纯计时无关，不用作依据；不存在待移植上游提交及相关native测试，提交台账/ABI重建不适用。无算法或调度改变，论文不会改变这套最小单调计时设计。项目实测是本轮门禁，不能用外部benchmark替代。

备选：不改则仍缺细分证据；整体引入Macrobenchmark/JankStats增加构建与依赖范围且旧API指标有差异；推荐复用现有日志的窄计时+三次启动。保留以后Perfetto深挖入口，但本轮不新建完整benchmark框架。

风险：日志扰动/开关恢复、重复调用与异常路径、嵌套span误算、旧包身份、App同包签名安装冲突。分别以gate/单测/解析测试/包身份与保留APK处理；不允许卸载绕签名冲突。

## 5. Task book / Boundary

### A. 诊断辅助类与接线（run1/3）

允许编辑7文件：
- app/src/main/java/com/fongmi/android/tv/diagnostics/StartupTrace.java（新增）
- app/src/main/java/com/fongmi/android/tv/App.java
- app/src/main/java/com/fongmi/android/tv/remote/RemoteAgent.java
- app/src/main/java/com/fongmi/android/tv/remote/RemoteStore.java
- app/src/leanback/java/com/fongmi/android/tv/ui/activity/HomeActivity.java
- app/src/testLeanback/java/com/fongmi/android/tv/diagnostics/StartupTraceTest.java（新增）
- app/src/test/java/com/fongmi/android/tv/diagnostics/StartupTraceWiringTest.java（新增）

- [ ] 测试先行：时钟/关闭门控、span/marker、非法stage拒绝、异常透传、原调用顺序及warmup不变；优先真实helper行为，不复制实现。
- [ ] 无依赖变更、无同类cache/thread抽象；固定字段输出，off时无字符串/集合构造。
- [ ] 定向leanback测试及AppStartupWarmupSourceTest；生产只逻辑增加测量，不改视觉，无视觉Before/After要求。
- [ ] 报告红/绿日志与测试数量、最终diff、对应API/生产接线；不得提交/安装设备。

### B. 离线解析与测试（run1/3）

只可编辑scripts/perf/startup_stage_analyze.py和scripts/perf/test_startup_stage_analyze.py；无依赖安装。函数/CLI自己选择，必须消费冻结v1接口。

- [ ] 单测先行，覆盖多个文件/pid、日志前缀、span/marker、重复阶段、缺失、非法值、未知版本；3次样本的统计不混进warm run。
- [ ] stdlib JSON输出；便于Lead直接运行python脚本。不得更改运行期字段契约。

### C. 设备准备与后续采样（准备run1/3，采样待A+B验收）

repo编辑0；仅emulator-5554。准备阶段只读取本包元数据/可启动Activity/日志端口/调试开关原值；可将已有APK拉取到F:/temp/webhtv-tvperf/startup-phase2/rollback/作为恢复依据，不能读或打印用户配置正文。

- [ ] 记录本包签名/可用数据访问、原debug enabled/categories值、实际启动入口、显示尺寸/ABI；识别最短启用/恢复调试方法，优先现有HTTP接口。
- [ ] 安装必须adb install -r且签名不匹配则hand_back，不卸载不清数据。
- [ ] 采样时才授权force-stop本包、启动本包，三次固定场景；不得操作其他测试包或其他设备。
- [ ] 无固定sleep等待子代理；设备UI的有界就绪条件可使用，总采样窗口预先固定且记录缺失。
- [ ] 保留APK hash/构建身份及必要脱敏日志、恢复开关；禁止logcat -c清全设备日志。

### Lead责任与拓扑

Fan-out：A代码、B解析、C设备准备三个独立域。冻结日志接口后并行分派，写路径互不交叉；Lead拥有文档/索引、验收、包构建与阶段结论。A独占Gradle直到报告完成；C准备不操作应用，采样待Lead发包后开始。

每brief至多3 runs累计；各文件上限按上文，read/test按风险无限但不重跑已成功无变化门禁；报告遵守status/summary/evidence。任务board不作为dispatch替代。构建/环境沿用JDK21、G:/Git/bin/bash.exe；子进程必须补SystemDrive/SystemRoot/ProgramData/USERPROFILE/TEMP/PATHEXT，避免%SystemDrive%缓存副作用。

## 6. 验证、风险与回滚记录

### 5554 采样 run 1/3：未通过

三次AM启动均为ok，PID分别13356/13427/13496，AM TotalTime为2129/1942/1981ms；Android mksh时间戳拆分在竖线处异常，时间窗起点为空、终点为15.000，实际未保持15秒且三个runN.log均为空。脚本退出不等于验收完成，不采用上述数字评价任何启动阶段。子任务已只读确认cut拆分能得到正确时钟；重采前仍须干跑并拒绝无效起点/时长及空协议。保留device/sampling-run1-verdict.txt、sampling-run1-audit.txt与原脚本。Lead只读查找历史协议无可用行，不新增启动。

Lead已在5554读回原APK SHA-256 a4588b787703101cbf92da44013781ed10402fed5d6290a67e92112be95169f7，debug_log/debug_log_categories均不存在；未卸载或清数据。原采样额度已用完，未提交/tag。

### 5554 采样 run 2/3：未通过，恢复已验收

用户仅授权本轮一份新额度并要求干跑通过。run2/dryrun.txt：API28同设备15.050秒完整窗，过滤2个正例/9个负例，空时钟及空协议拒绝；无应用操作。正式#1 AM ok 61ms/77ms，随后未获得唯一PID，立即停止，未执行#2/#3，run2/run1.log为空。AM事件窗口中，准备进程14543被停止，新主进程14697启动约213ms后被停止，又启动14719；3个停止原因粒度为stop，未能确定具体发起者。无匹配Java崩溃首行，不把退出断言为崩溃。

Lead用严格白名单/PID邻近窗口取回14719的10条计时（run2/lead-process-capture.txt），独立解析exit=1、invalid=0，缺home.on_create/home.inflate/home.init_view/home.after_predraw（run2/lead-partial-summary.json）；仅说明该进程协议能产出且后台主线程阶段的观测值为background.total 449.768ms，nsd 214.386ms，proxy 109.320ms，server 88.302ms。不是合格15秒或首页样本，不外推；后续优先用完整样本复测该路径。

恢复：首次进程尚未退出时保护拒绝改文件。原包已覆盖回退，再确认本包进程为0后精确移除唯一新debug_log，非目标字节不变；run2/final-recovery.txt。Lead独验原APK/A58…（完整SHA见下段）及两个debug键计数0。无卸载、清数据、其他包变更，未执行run3。新一轮不能继承额度；若继续，必须把“停并确认退出、开、事件和记录确认新PID、采满窗口、停并确认退出、恢复”分步，PID歧义仍算无效，不盲加样本。

### 5554 采样 run 3/3：设备前置状态变化，未执行启动

用户授权最后一次且不补跑。干跑 15.050 秒，进程事件读回通过；00:58:37 只读预检发现 `debug_log=true`、`debug_log_categories` 不存在，与上一轮恢复读回不同。Lead 于 01:01 再次只读确认这两个状态和原 APK SHA-256；变化来源未知，非本轮设置。候选和回退 APK 均未安装，本包未停、未启动、无任何设备写入；未擅自清除该键。记录见 `device/run3/{dryrun.txt,sampling-audit.txt,verdict.txt}`。三轮均无合格基线；停止 5554 尝试，不将单进程的后台片段作为可比较启动收益。

### 5556 电视 32 位基线：通过

2026-11-30 01:24 CST。原 APK 5.6.0/560/ARMv7，候选 Leanback ARMv7 Debug 同版本同签名（证书 SHA-256 `95e4b2e7043f82a052bebfe1bd44a4a6df3eb383f2d01688144d60e27cff7e4d`）；候选 SHA-256 `c9cf8d7b9db99415b6268f82edb00f933dc16daa43b02af3dac14c61fd18694d`，BuildConfig `e426619ecb59117609b3f577ed2851a504df488c+dirty`。`testLeanbackArmeabi_v7aDebugUnitTest` 计时/结构/预热 14/14、无跳过，与 `assembleLeanbackArmeabi_v7aDebug` 同一离线任务成功（8m26s）。分析代码未改、既有独立 Python 测试 19/19。

干跑（无应用动作）15.110 秒，通过新旧 PID、替换/退出 PID、无效窗口、空记录及协议 2 正例/9 负例门禁。正式采样：每次先确认旧进程退出，再启动 Leanback 入口；AM 新主进程依次 23015、23296、23587，与对应日志及窗口终点一致。三窗均 15.050 秒，各 14 条（13 阶段＋1 回调），0 缺失、0 非法、0 错误，均为主线程；安装后的 11.354 秒准备启动只用于启用诊断，不纳入样本。

| 指标 | 最小 / 中位 / 最大（ms） |
| --- | ---: |
| 应用入口到首页 `after_predraw` 回调 | 789.621 / 815.475 / 889.785 |
| `app.on_create` | 87.456 / 93.753 / 98.497 |
| `home.on_create` | 249.879 / 252.771 / 380.917 |
| `home.inflate` | 66.376 / 91.752 / 91.758 |
| `home.init_view` | 100.301 / 102.231 / 267.642 |
| `background.total`（在首页回调之后） | 286.380 / 292.627 / 296.873 |
| `background.nsd` | 210.980 / 211.372 / 214.783 |
| `background.server` | 25.562 / 26.444 / 29.740 |
| `background.proxy` | 21.722 / 25.003 / 25.997 |
| `remote.reload_body` | 13.566 / 14.002 / 17.163 |

`background.nsd` 约占后台服务分段中位数 72%，在三个样本中都持续超过 210 ms；优先研究调用方主线程阻塞和生命周期。`home.after_predraw` 是现有 post 回调，不是面板呈现、完整可交互或权威 TTID/TTFD；系统 AM 数字只用于确认命令完成。组成阶段嵌套，不求和；诊断有额外开销。Android 9、x86 宿主 ARM 转译结果只作为 5556 同配置对照，不外推真机。

回退后 Lead 独立用 ADB 核验原包 SHA-256 `9d7195e65f813cc169e2d7670ec676eaaf0c36e90e49d65f330527a89508160c`、`debug_log` 和 `debug_log_categories` 均不存在；无卸载、清数据、清 logcat、跨包或其他设备写入，非目标偏好字节未变。证据：`F:/temp/webhtv-tvperf/startup-phase2/tv32-5556/{leanback-armv7-verify-build.log,candidate-identity.txt,run1.log,run2.log,run3.log,run1-am.txt,run2-am.txt,run3-am.txt,sampling-audit.txt,lead-tv32-baseline.json}`。

### 已通过的离线验证

证据目录F:/temp/webhtv-tvperf/startup-phase2/。run1 中断后接续；run2 A 由14项旧实现红灯（12失败，2个预热测试保底通过）到14项全绿，B 由缺实现红灯及独立超长无关日志误报红灯到19项全绿，C 只读核验回退APK及原偏好状态，无设备写入。Lead于00:31 CST验收：gradlew.bat合并运行StartupTraceTest 8/8、StartupTraceWiringTest 4/4及AppStartupWarmupSourceTest 2/2（无skip）和:app:assembleLeanbackArm64_v8aDebug，--offline，BUILD SUCCESSFUL 4m40s；Python unittest 19/19。日志lead-leanback-verify-build.log及analysis/lead-unittest.log、Gradle JUnit XML。尚无设备性能数据。

候选APK app/build/outputs/apk/leanbackArm64_v8a/debug/app-leanback-arm64_v8a-debug.apk，206,096,844字节，SHA-256 56355345ecbdedf749e54c1bcde557e495bb9c648b59f3f386c5083211604249。构建标识：e426619ecb59117609b3f577ed2851a504df488c+dirty（当前计时源）、leanback/arm64-v8a/debug，版本5.6.0/560；apksigner v2通过、单证书与原包相同；打包清单别名HomeActivityCurrent→HomeActivity含LEANBACK_LAUNCHER。

C回退锚点：5554 Android 9/API28，1920×1080/280dpi，arm64-v8a翻译；F:/temp/webhtv-tvperf/startup-phase2/device/rollback/base.apk（204,773,341字节），设备与本地SHA-256同为a4588b787703101cbf92da44013781ed10402fed5d6290a67e92112be95169f7，单签名证书95e4b2e7043f82a052bebfe1bd44a4a6df3eb383f2d01688144d60e27cff7e4d，versionCode560。原APK无LEANBACK_LAUNCHER，不能用作TV候选。两个debug键均不存在；仅restore false不等同还原，采样必须能安全精确移除本轮新增的debug_log，不触及其它项。

回滚源码为本阶段独立commit revert；回滚设备只使用采样前保留的本包APK且签名兼容，不清应用数据。恢复调试enabled/categories必须有读回证据。交付写明三次结果与下一项建议，不能自动推进未批准行为修改。
