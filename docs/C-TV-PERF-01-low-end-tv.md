# C-TV-PERF-01 — 低配电视性能首轮优化

> 执行方式：Lead 分派有界子任务，按测试先行实施，Lead 独立验收；本文件兼任唯一方案、研究和恢复记录。

## Recovery anchor

- 目标：减少电视端可证明的重复工作，保留功能、画质、兼容性与安全；不承诺未测得的真机帧率收益。
- 用户已批准（2026-11-29，“开始吧”）：测速惰性读取；自动同步先复现后去重；启动 I/O 只定位；本地提交/恢复标签，不推送。
- 基线：dev4 / b842f54baa76f324f8425713b7c347f1de7567b5；初始工作区干净，无受保护脏路径。
- 当前阶段：S1已提交8be04d6ae6b2dee12083e5b792fbd779bf591183，恢复tag recovery/C-TV-PERF-01-speed/20261129131849-8be04d6ae6b2。S2 run2经Lead独验16/16通过，即将由guard C-TV-PERF-01-sync提交/tag；基线为S1提交。S3定位完成no-change。
- 执行预算：20:40 CST 开始，35–50 分钟；预计21:15–21:30完成。阶段时间：S1 10–15分钟、S2 15–20分钟、验收收尾10–15分钟；S3并行。
- 未闭合：本轮尚无运行期性能数据；仅有 Android 9 / 约4GB / ARM翻译模拟器，无目标低配真机。
- 唯一下一动作：finish S2 guard原子提交并创建恢复tag，随后向用户交付首轮结果与真机验证限制；不扩展优化。验证通过后的提交由Task-Guard: C-TV-PERF-01-sync定位，tag前缀recovery/C-TV-PERF-01-sync/。

## 1. 设计、边界和决策

**Goal**：移除无效测速快照与同源自动同步重叠，并定位启动主线程配置 I/O。
**Architecture**：复用现有Java/Task/Glide架构，不增依赖，不改引擎API。各逻辑单元单独guard、提交及恢复标签，公用本记录。
**Tech Stack**：Android leanback / Java 21 / Gradle 9.5.1；共享main代码需保持mobile语义。
**Spec**：用户批准的首轮方案与本节；完整审计由四个只读子任务完成，Lead核验关键源码。

- 不改decoder/buffer/cache默认值、native/ABI、画质、布局、动画、焦点、同步协议和时间间隔。
- 不重做已有后台预热、静态壁纸单次解码、Glide解绑和内存压力保护。
- 确定性调用数减少与用户可见性能收益分开报告；模拟器或debug数据不外推低配电视。
- 同步手动刷新保持原返回/执行合同；停止/重启及旧轮完成不得破坏新轮状态。
- S1生产边界：app/src/main/java/com/fongmi/android/tv/player/PlaybackSpeedMeter.java；测试：app/src/test/java/com/fongmi/android/tv/player/PlaybackSpeedMeterTest.java。
- S2待S1提交后开启：app/src/main/java/com/fongmi/android/tv/playback/PlaybackRemoteSyncer.java、必要的同包小型单飞策略及相应定向测试；不触及协议、Store/配置格式或UI。
- Lead文档边界：本文件及 docs/upstream-player-dependency-merge-assessment-2026-08-20.md。
- S3仅可读源码、现有模拟器诊断；不安装包、不改设置/数据、不改生产代码。临时日志可置于 F:/temp/webhtv-tvperf/，不得包含凭据/配置正文。
- 不新建worktree或重做依赖安装：继续用户批准的干净dev4工作区与已有热构建缓存，依靠窄scope、独占写入及guard隔离。

## 2. 本地证据与现有覆盖

| 领域 | 当前基线事实 | 决策 |
| --- | --- | --- |
| 测速 | PlaybackSpeedMeter.java:93–147 在observe判断前调用kernelBitsPerSecond；MPV RuntimeMetrics还选择音视频轨并构造完整快照 | S1按需取值，不改变来源优先级 |
| 同步 | PlaybackRemoteSyncer.java:26–43 同时安排立即startup与3秒后periodic；:51–70 同源无在途合并，完成后才markResult；RemoteSyncConfig.java:70–74在正周期且已到期时可再次准入 | S2必须先以阻塞请求/确定性调度复现，再修复自动同源重叠 |
| 启动 | App.java:298–327 主Looper延迟调用RemoteAgent.start；RemoteAgent.java:69–72同步reload；RemoteStore.java:46–61有文件读取/JSON解析，2MiB上限 | S3先定位/计时，不直接异步化 |
| UI/图片 | 三个Vod holder解绑均清Glide；分类切换100ms合并；静态壁纸已单次像素解码并复用取色 | 保留；回调分配微优化暂缓 |
| 播放/内存 | 分阶段初始化、首帧后绑定/500ms兜底、30秒内存后台采样/PSS5分钟、Exo压力恢复、MPV AUTO/TTL门控均已有 | 保留；不改默认值 |
| 媒体徽标 | 正则已编译缓存，View签名已去重，但resolve仍可能重复 | 暂缓；失效键风险高于未量化收益 |

本轮审计未运行测试；已有测试断言不是本轮通过证据。C111历史A/B存在顺序漂移与framestats截断，不使用其数字作为当前收益。现有探针canSave=true是历史可保存条件，不是硬件首帧。

## 3. 最佳实践研究（访问日期2026-11-29）

问题：哪些成熟Android TV工作组织方式能用于本项目窄域减少冗余，而不改变质量与功能？

| 证据/版本 | 支持的事实、适用性与限制 | 决策影响 |
| --- | --- | --- |
| [Jellyfin SessionInitializer](https://github.com/jellyfin/jellyfin-androidtv/blob/a99953e542c5680dd1911611cab891e21d54a755/app/src/main/java/org/jellyfin/androidtv/SessionInitializer.kt#L15-L26)，固定源码 | 显式Koin依赖、进程生命周期scope和IO调度；不证明首帧后执行或STOPPED即取消 | 保留依赖次序，禁止盲目搬线程 |
| [Jellyfin AsyncImageView](https://github.com/jellyfin/jellyfin-androidtv/blob/a99953e542c5680dd1911611cab891e21d54a755/app/src/main/java/org/jellyfin/androidtv/ui/AsyncImageView.kt#L64-L109)，固定源码 | 重绑取消旧loadJob；低RAM跳过BlurHash占位解码，非最终图片降质 | 仅借鉴所有权/取消，不迁移Coil或删效果 |
| [SmartTube PlayerUIController](https://github.com/yuliskov/SmartTube/blob/d158f99dc86e3417e0b5bbb2f6486812c3c68c4b/common/src/main/java/com/liskovsoft/smartyoutubetv2/common/app/models/playback/controllers/PlayerUIController.java#L644-L672)，固定源码 | remove-before-post、engineReady门控、释放取消；不是所有后台任务都停 | S2采用窄域去重/生命周期原则，不照抄周期 |
| [FongMi VodPresenter](https://github.com/FongMi/TV/blob/e296b5905ddb2ba34914f55c205b8cfb92279bc6/app/src/leanback/java/com/fongmi/android/tv/ui/presenter/VodPresenter.java#L60-L67)，固定源码 | bind/unbind委派holder；WebHTV已有 | 拒绝重复移植 |
| [Android startup](https://developer.android.com/topic/performance/appstartup/analysis-optimization)，官方活文档 | 避免主线程I/O；按trace识别非关键工作与锁等待；无WebHTV收益数据 | S3先测后改 |
| [Android large bitmaps](https://developer.android.com/topic/performance/graphics/load-bitmap)，官方活文档 | 解码按实际显示需求；不是降低可见质量许可 | 保留现有图像路径 |
| [Android rendering](https://developer.android.com/topic/performance/vitals/render)、[metrics](https://developer.android.com/topic/performance/benchmarking/macrobenchmark-metrics)，官方活文档 | 同设备多轮启动中位数与帧百分位；frameOverrunMs仅API31+ | 旧电视不能以缺少指标判定无卡顿 |
| [Jellyfin #5917](https://github.com/jellyfin/jellyfin-androidtv/issues/5917)，单一现场报告 | 特定低RAM设备硬件bitmap gralloc失败；未取得报告构建SHA或维护者认可 | 不作为全局禁硬件bitmap依据 |

证据等级：本地/固定源码为机制事实，官方文档为方法依据，issue仅现场线索；均非WebHTV实测性能结论。研究代理实际读取固定SHA源码；Lead核对本地代码及部分外部来源。README代理7897不可达；代理记录直连Git/raw可用；Lead网页桥回退模型提取，不能把该提取单独当一手原文。

证据类别覆盖：源码/提交、官方文档、成熟项目及issue已查；没有与本任务完全对应的上游自动化测试或维护者回退结论。论文/广泛基准对本次惰性求值与同源去重不会改变设计，不扩展；本地行为红绿证据是实施门禁。无上游移植提交、无锁/二进制变更，完整上游提交台账不适用。

### 备选方案

| 选择 | 正确性/维护与性能权衡 | 结论 |
| --- | --- | --- |
| 不改 | 无新增风险，但保留可证明冗余；没有局部缺口时最佳 | UI/缓存/内存策略采用 |
| 照搬其他项目 | Kotlin/Coil/DI及播放生命周期与本地不同；引入迁移和行为风险，参数无可比基准 | 拒绝 |
| 窄适配 | 复用原数据策略，仅延迟不需要的读取或合并自动工作；风险可被行为测试锁定 | S1/S2推荐并已获批准 |

安全、兼容、包体、ABI、许可：不变更协议/权限/依赖/native，不复制上游实现；无需native构建。生命周期风险为取值时序/停止重启代际，必须用定向测试覆盖。共享main代码保留mobile合同。

## 4. Task book 与验收

### S1 测速惰性读取（实施run 1/3）

- [x] 先添加真实生产采样路径的查询计数回归，观察旧实现失败（不是仅测mock或复制算法）。
- [x] 保留既有来源优先级、双计数器每次基线推进、reset中proven-live保留、本地播放门控、同毫秒行为。
- [x] 无有效时间/正流量/已证明可用后空闲时内核查询0；未知或冻结计数器且无增量时按需查询1。
- [x] 覆盖计数器倒退/失效、内核切换、reset及显示source/bytes/text等价。
- [x] 运行PlaybackSpeedMeterTest及必要定向邻居；Lead读完整diff并独立验证，检查leanback/mobile编译可达。
- [x] 更新记录，guard finish原子提交并创建恢复标签。

### S2 自动同步去重（准备run 1/3完成，实施run 2/3）

准备结论：现有Robolectric与MockWebServer足够；预计只改PlaybackRemoteSyncer.java并新增app/src/testLeanback/java/com/fongmi/android/tv/playback/PlaybackRemoteSyncerTest.java。控制Task.execute队列、推进真实App Handler周期、阻塞真实HTTP，基线需出现2≠1断言失败；不以测试锁类替代生产接线。保留TvAppExitSourceTest的started保护；准备阶段未运行测试。

- [x] 以固定到期源、阻塞第一轮请求并触发周期轮，验证基线同源重叠；复现不了则不改。
- [x] 仅自动入口同源单飞，不阻塞其他源、不吞手动刷新、不改时间/游标或伪造成功。
- [x] 覆盖异常释放、不同源并行、停止/重启、旧轮完成不得释放新轮；保留隐身/总开关/到期条件。
- [x] 定向真实调度/网络边界测试，Lead独立验收；第二guard单独提交/标签。

### S3 启动I/O定位（诊断run 1/3，Lead验收完成：no-change）

- [x] emulator-5554为Android9/API28，已装5.6.0/560 debug，但包元数据和现存日志无法确认gitRevision/state；不把其当当前HEAD。
- [x] 现存精确标签日志仅缓冲区头；当前PID共14条记录，身份/RemoteStore/StrictMode边界命中0。无该方法独立计时/trace，不能归因主线程耗时或锁等待。
- [x] Lead核对报告及三个指定生产文件diff为空。静态主线程I/O链成立，但成本未测，保持no-change。下一次需可核验包身份与获准的窄trace/受控启动，再到低配真机重复测量。

证据：F:/temp/webhtv-tvperf/startup/REPORT.md 及同目录脱敏日志/元数据。未安装、启动/强停App、改设置、读取配置正文或运行构建。工具副作用：子进程缺SystemDrive生成4个Windows缓存db；已完整隔离到F:/temp/webhtv-tvperf/tool-cache-quarantine-20261129，未删除，后续补齐进程环境。

### 拓扑与预检

| 任务关系 | 文件/接口 | 判定 |
| --- | --- | --- |
| S1自身 | speed meter与其测试，无外部API变更 | 自洽；调用计数必须覆盖生产路径 |
| S2自身 | 自动同步入口与定向测试，手动API不变 | 复现先行；超边界即hand_back |
| S3自身 | 只读取证、外部临时日志 | 不改生产代码 |
| S1 / S2 | 文件无交集；均使用共享Gradle输出 | 写入/Gradle串行；S1先完成guard |
| S1 / S3、S2 / S3 | 无共享写入；S3独占emulator-5554 | 可并行 |

Lead拥有文档与提交。子代理不得提交、启动guard或编辑其他任务边界。每brief最多3次执行；独立只读/诊断任务并行，代码单元因原子guard要求顺序收尾。

## 5. 验证记录与回滚

### S2 实现与测试证据

- 基线：8be04d6ae6b2dee12083e5b792fbd779bf591183。仅修改PlaybackRemoteSyncer.java并新增testLeanback PlaybackRemoteSyncerTest.java，无新依赖/协议/存储改动。
- 自动入口按源ID持有占用，锁内只做准入和状态；网络和结果处理在锁外。每代startup/periodic捕获generation；stop保留未结束请求占用，finally释放，旧排队任务和旧扫描不进入新代。sync(String)手动路径及后续算法未改。
- 有效红灯：真实start→3秒Handler周期→worker→HTTP，1测试/1断言失败，expected1 actual2；marker requests=2 peak=2 periodicCompleted=false。先前工具/Conscrypt/编译失败不算red。
- 最终子任务green：新增Syncer9/9、Payload7/7；重叠窗口requests=1 peak=1 periodicCompleted=true，restart peak=1；markResult外逸后真实重试retryRequests=2 storedCursor=true。
- 测试覆盖：同源去重/不同源继续、手动真实返回、HTTP及JSON失败、markResult外逸释放、stop/restart占用、旧worker/扫描隔离、3秒/5分钟原周期、启用/隐身/due门禁。使用既有Robolectric+MockWebServer，真实HTTP和Store，只有Task队列/配置以及单个异常方法的测试shadow。
- 环境：tools.pwsh子环境ENOENT、Node引号/PATHEXT及Conscrypt JNI分别修复；仅明文HTTP测试采用既有ConscryptMode.OFF，不改变产品TLS。4秒worker完成等待一度超时，改为测试专用20秒且不降低业务断言；生产10秒网络timeout不改。Lead确认同时存在其他工作区Gradle构建，争用只是可能因素；未终止他人进程。
- run1证据：F:/temp/webhtv-tvperf/sync/{red.xml,release-final-syncer.xml,final-com.fongmi.android.tv.playback.PlaybackRemoteSyncPayloadTest.xml,final.diff,HANDOFF.md}。Lead独立16项为15通过/1超时，日志lead-final-gradle.log，已退回run2，不接受run1绿色报告直接交付。
- run2决定性诊断：diagnostic-PlaybackRemoteSyncerTest.xml采样serverRequests=0，线程栈DefaultNativeRuntimeLoader.maybeCopyFonts → ShadowNativeSQLiteConnection.nativeOpen → Room → Config.find → PlaybackConfigIdentity.keyForCid → sync。Room创建是懒开库，首次native解压/字体复制落入业务等待；因此测试setup显式getWritableDatabase，保留真实Room和20秒等待。此前把争用列为可能因素，现不把它当根因。仅修测试、生产无追加改动；两次16项稳定性验证均通过（1m29s、1m19s，均实际执行）。
- Lead最终独验（2026-11-29 22:21 CST）：同一9项Syncer+7项Payload组合16/16，0失败/错误/跳过，BUILD SUCCESSFUL in 1m42s。marker保持requests=1/peak=1、restart peak=1、外逸异常retryRequests=2且storedCursor=true；git diff --check通过。日志run2/lead-final-gradle.log，原始XML在app/build/test-results/testLeanbackArm64_v8aDebugUnitTest。
- Lead最终审查通过：生产没有追加改动，setup只预开真实Room；固定127.0.0.1并断言NO_PROXY，成功路径诊断采样已移除，超时才输出栈。无未路由的已知缺陷。已知mobile旧断言按用户决定排除，真机CPU/帧/起播收益未测。
- 预计时间未达成：20:40–22:21约101分钟；主要超时来自mobile首次编译、Windows/Robolectric环境及夹具首次native初始化定位。已停止可选研究/验证，未用降门禁换收尾。

### S2 已路由的范围外测试问题

- Mobile TvAppExitSourceTest 共8项，7通过，backgroundResumeIsDebouncedAndWorkerStopIsVisible在:92失败：断言resumeBackgroundServices首句必须是removeCallbacks。原基线b842f54baa76f324f8425713b7c347f1de7567b5中首句已是OriginSessionBootstrap.isWorker()保护；Lead读取原基线并核对App.java与该测试本轮diff为空。
- 该失败不是本轮同步逻辑回归。用户通过existing_exit_test_scope选择“保持本轮范围，另行处理旧测试”；只排除这一个已证实的既有源码断言失败，不改安全保护，不宣称mobile全套全绿。
- Lead要求补充markResult外逸异常后的finally释放回归；HTTP/解析失败返回Result不能代替此边界。

### S1 执行证据

- tv-speed-impl run1：真实sample入口回归先行，旧生产实现23项/5个预期查询次数失败/0errors；修复后23项/0失败/0errors/0skipped。
- 命令：JDK21下 gradlew.bat :app:testLeanbackArm64_v8aDebugUnitTest --tests com.fongmi.android.tv.player.PlaybackSpeedMeterTest --console=plain。红灯6m56s，绿灯57s；含leanback编译。日志/XML：F:/temp/webhtv-tvperf/speed/{red,green}-*。
- 生产仅+7/-9：将原observe算法直接并回sample，在需要fallback的分支才取内核。无新字段、lambda或注入API。测试迁移到sample并补7项边界；不是复制算法测试。
- Lead已读生产及测试差异、红/绿XML；原外部sample API、local门控、双基线、proven-live/reset、来源优先级保留。未发现须退回缺陷。
- Lead mobile独立复验：gradlew.bat :app:testMobileArm64_v8aDebugUnitTest --tests com.fongmi.android.tv.player.PlaybackSpeedMeterTest --console=plain；23项/0失败/0错误/0跳过，BUILD SUCCESSFUL in 13m34s，含mobile Java/测试编译。原46条断言逐行对比一致。git diff --check通过。首次路径转义调用错误未执行Gradle，改./gradlew.bat后成功。
- 21:18 CST：首次mobile编译耗时超出预估，停止可选检查；S2与收尾预计21:40左右，若验证出现实质阻塞则据证据重新收敛。
- Lead验收：通过。未发现未路由缺陷；范围仅2个源码/测试及本记录/索引。提交可由Task-Guard: C-TV-PERF-01-speed定位，恢复标签由finish原子生成。
- 查询次数减少仅是确定性机制收益；CPU/帧时/功耗未测，不宣称整机收益。

回滚：S1/S2各自单独commit，可分别git revert其提交；无设置/数据迁移，无native二进制。初始基线为 b842f54baa76f324f8425713b7c347f1de7567b5。不要reset或动其他任务文件。
