# C136 · dev1 合并 Silent1566 最新预载与 MPV 恢复

## Recovery anchor
- 追加已定范围：用户选择修正既有 `PyLoaderLifecycleTest.java` 的过期mock（单参数改为基线已用的双参数），该唯一干净路径已追加到同一active guard；不改生产factory、不重启guard。
- 目标：完整合并 webhtv/webhtv:Silent1566@851db96e865d763d48df7f00b3690d9c440c8666 至 dev1，保持本地播放、隔离 worker、字幕/弹幕、回退和取消所有权；验证后本地原子 merge commit + annotated recovery tag，不 push。用户要求不请求审批。
- 基线 HEAD 33604b8147c682cbdea65486667df6fdbb5e0605；共同祖先 b0d836de0fca05f4cc9edc56e6f73a627f9027c8；14 incoming commits、57 upstream paths、9 conflict files。任务守卫 C136-upstream-sync-silent1566-20261205 已启动，范围为57上游路径及本记录/索引。
- 保护初始未跟踪 .scratch-goal/（守卫展开371路径）、ProxyChunkedResponsePolicy.java（49f47e7480579b524318d96b29eb61be8f2d3a96）及 ProxyChunkedResponsePolicyTest.java（bd4cea3d718980eae0661b8972b4e47b1a94f534）；两者位于 app 的 main/test server/process，绝不修改、暂存、提交。
- 计划/进度：Lead已验收最终合并树；22类321项JVM测试0失败/0错误，Python10/10，Leanback/Mobile ARM64 Java编译通过。真实Vulkan RED/GREEN及未消费lease证据齐全；全部审查发现已修正且回归通过；9冲突worktree标记已清除。两名只读审查者完成run3/3，Lead-Core run1。下一步唯一动作：task_guard finish创建本地原子merge commit和annotated recovery tag，不push。
- 时间：2026-12-05 15:45 CST(+0800)开始；原16:17及修订17:06/17:22目标因编译冲突适配、环境JNI及九项失败定位超出；17:27验证完成，紧接记录与本地commit/tag。只处理证实问题，无可选研究/重建native/设备安装。

## 最佳实践、证据与决策（2026-12-05）
| 来源/revision/等级 | 真实支持及限制 | 决策 |
| --- | --- | --- |
| webhtv/webhtv 冻结14提交（完整台账见master index）、merge preview b22229db1f869693268a2662b8ac1dec7c39dddf，A | 已读实际冲突、相邻调用及测试；引入自适应预载、proxy归属接管、字幕/弹幕sidecars、MPV no-frame恢复、匿名指纹诊断 | 接受上游功能，逐块适配，不以整文件ours/theirs覆盖 |
| 目标 docs/E-SP14-exo-next-episode-preload.md:190-255,388-447,796-820，A/B | 上游已记录Media3 Cache精确覆盖、HTTP新鲜度与租约分离、mpv loadfile URL/flags/index/options及逐项解码恢复；成熟工程先例为当前Media3/MPV既有队列实现及本地C129/C134 | 复用已存在且仍适用的研究；不发明第二套预载/恢复机制 |
| 本地 SiteApi.java:333-350 / PyLoader.java:95-148、1568c6c5e72c37711a55bda839de2abafed8a4a3、PlayerManager.prepareMpvOutputForNewItem，A | 单独Source避免跨会话stop；loader退休/slot fence；本地EOF经修复路由；新项必须恢复渲染器 | 保留注入Source和PUSH fallback、worker Process、loader生命周期、Origin/短剧排除、现有EOF路由及MPV Vulkan回退保护 |
| 官方 https://mpv.io/manual/master/ 与 https://developer.android.com/media/media3/exoplayer/preloading-media，2026-12-05 reader，A/限制 | 页面可读取但聚焦云摘录未完整证明具体调用；不得将本次摘录当作新的参数正确性证明。准确合同取上游文档中的官方input.rst引用与运行测试 | 参数形状以源码+Lua运行回归决定；不声称超出实际证据的性能或设备兼容性 |
| GitHub exact commit/pull 搜索及 /commits/{sha}/pulls API，2026-12-05，限制 | 搜索无相关可用结果，API 403 rate limit；没有取得新的维护者讨论或revert证据 | 不虚构审查意见；本次merge不是依赖或native升级，不依赖未获讨论作为正确性证明 |
| 相关论文、benchmark、现场报告，适用性说明 | 不引入新算法/native/依赖、不主张速度或真机性能；来源部署报告不是本机验收 | 不为集成再做无关文献/设备扩展；以上证据足以决定最小适配 |

- no change：不能完成明确的上游合并要求，拒绝。
- 原样上游：会丢失Source/loader/Origin/EOF/MPV本地合同，拒绝。
- 选择窄适配：保留来源14提交历史与57路径增量；解决9冲突，补 explicit MPV advance 的 Vulkan item-owned fallback拒绝（不得消耗engine/lease），允许上游逐项decoder恢复；不扩展renderer/native/ABI、设置默认或可视布局。
- 成本/边界：复用已有引擎和预算，保持包体/二进制归属不变；若原JVM断言因上游明确替代合同变化，仅更新相应预期并保留旧保护。真实设备起播/画质/性能尚未验证。

## 验收与回退
1. 9冲突清零，冻结14提交成为merge祖先；本地Source/PUSH/loader、Origin/短剧排除、空结果清理/sidecar/EOF及MPV回退合同不丢失。
2. 定向JVM、Python及可用的Lua运行回归；双端ARM64 Java编译。新发现的explicit Vulkan advance问题先RED再修复GREEN；源测试变更必须可解释。
3. Lead独立读最终diff，既有两位审查者检查实际合并delta；仅在发现已路由/修复且风险相关验证通过后guard finish。本轮只逻辑变化和新增诊断，无布局/样式回归，无截图门。
4. 回退：保留基线与新merge commit的first parent；如已共享则 git revert -m 1 <C136 merge>，不用reset、不移动tag、不push。

## 执行/验证记录
- 首次RED被TV冲突多余括号/重复变量和自动合并的Inputs参数缺失阻断；逐项修正后遇到host Conscrypt JNI缺失，采用仓库已有ConscryptMode.OFF配置。实际RED日志 `/tmp/webhtv-c136-red4.log` 与 `/tmp/webhtv-c136-red-assertion.xml`：引擎调用expected 0 / actual 1。随后仅在MPV且item-owned Vulkan fallback时拒绝advance；新增断言校验transport未关闭。
- 首轮 `/tmp/webhtv-c136-suite.log`：22测试类321项、9失败，双端Java编译成功；Robolectric通过临时Gradle init脚本设置 `robolectric.conscryptMode=OFF`，不改变依赖/native。Python `/tmp/webhtv-c136-python.log` 10/10。Lua运行时缺失，不宣称执行通过。
- 已路由审查发现：TV重复声明/额外括号、双端显式请求EOF排除、Vulkan advance保护、Inputs本地foreground EOF字段、来源AV-DIAG-01/E-SP14索引，均由Lead窄修复；最终失败处置和通过证据如下。

## 最终 Lead 验收与本地收尾（2026-12-05 17:27 CST）
- 最终命令：`bash ./gradlew -I /tmp/webhtv-c136-tests.init.gradle :app:testLeanbackArm64_v8aDebugUnitTest` 加 `/tmp/webhtv-c136-test-args` 的22类过滤；`/tmp/webhtv-c136-final-suite.log` exit 0，BUILD SUCCESSFUL；XML汇总22类321项、0失败/0错误。最后相关生产修正后双端Java编译见 `/tmp/webhtv-c136-retest.log`，Python10/10见 `/tmp/webhtv-c136-python.log`（未改相关Python，不重复跑）。
- RED证据：生产guard改变前，`/tmp/webhtv-c136-red-assertion.xml` 显示manager引擎调用expected0/actual1；GREEN最终XML `MpvPreparedVodAdvanceTest.vulkanFallbackRejectsPreparedAdvanceWithoutCallingEngineOrConsumingLease`通过，断言REJECTED、调用0、receivedTransport为空、closed=false、closeCount=0。guard只作用MPV Vulkan item-owned回退，不禁止正常显式恢复硬解。
- 首轮9失败闭环：raw producer重复调用为真实合并回归，移除foreground两处分支的direct-only二次拒绝，保留safe-raw匹配、native-queue严格资格、Source/PUSH隔离与proxy释放；Inputs反射四处补本地foreground EOF age=Long.MAX_VALUE；OwnedSearch夹具替换旧Call并保留取消/身份/重试断言；3项Python lifecycle失败为HEAD已有双参数factory与过期单参数mock，按用户选项只修正该测试签名；3项MPV正常STARTED在局部及最终完整聚焦套件均通过，未改生产gate或放宽断言，诊断性额外MediaItem构造已移除，不声称已证实独立MPV根因。
- 审查处置：保留local loader退休/清理、Source隔离/PUSH、lease所有权、字幕/弹幕、MPV renderer/decoder恢复、队列/session语义及双端explicit-request EOF排除；TV语法/重复局部变量与Inputs调用修正已编译验证。来源AV-DIAG-01/E-SP14记录和14/14完整incoming SHA账目已保留；来源设备验证不冒充本地验收。
- 边界与限制：保护最初未跟踪`.scratch-goal/`及两条ProxyChunkedResponsePolicy路径，不暂存/提交；guard仅追加用户选择的一个干净Python测试路径，59路径同一session，不重启/abort。Lua可执行文件缺失，未执行Lua测试；未做Android设备/native/Vulkan实机验证。无视觉布局改动，不要求截图。Robolectric采用已有Conscrypt OFF临时配置，未升级依赖。
- 恢复：finish以初始HEAD与冻结MERGE_HEAD创建双亲merge，唯一tag命名`recovery/C136-upstream-sync-silent1566-20261205/<timestamp>`，确切commit/tag由守卫输出及其归档记录给出；两者均仅本地。需要撤销时使用该merge的第一父或`git revert -m 1 <merge>`，不改写已发布历史。
