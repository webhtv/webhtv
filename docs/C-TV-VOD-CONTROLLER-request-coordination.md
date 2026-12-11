# C-TV-VOD-CONTROLLER：对齐 FongMi VOD 请求与结果协调（首阶段）

- 用户决定：按本分支惯例从 FongMi/TV 合入，以长期上游同步优先；目标 webhtv/webhtv:Silent1566。另一个 dev2 工作区仅参考，不读取或搬运其未提交候选。
- 冻结基线：`1da5e48154e5e8dd19d73d4939cd9268dda7a7e5`，与 public Silent1566 分支头相同；原工作树 `app/.cxx/` 保持不动。沿用 `9e070fe66b1bc9083a20b754e0bb772eaa1d80ac` 的隔离专题模式。
- 对齐两端的前台异步播放请求，不迁 Live、播放器构造、历史存储、失败回退、E-SP14、依赖或制品。换核直接请求和后台预载不在此阶段；改动不改变播放键、线路别名、源结果内容及现有错误回退。

## 证据与取舍（2026-11-28，UTC+8）

| 来源 | 结论和处置 |
| --- | --- |
| A — FongMi/TV [`163214c47820bb2ed65043f35272224cd01745ca`](https://github.com/FongMi/TV/commit/163214c47820bb2ed65043f35272224cd01745ca) | 引入完整控制器，21 文件；两端 Activity、ViewModel 周边高度耦合，整笔不合。 |
| A — FongMi/TV [`f803adce0bfffebd05a2115a126aa3334ae99a11`](https://github.com/FongMi/TV/commit/f803adce0bfffebd05a2115a126aa3334ae99a11) | 47 文件 Live/VOD 共同重构。采纳显式的请求及结果身份契约，不接管 Live 或整个 ViewModel。 |
| A — FongMi/TV [`2112cb48cf6570818ac578df011925a0a3494369`](https://github.com/FongMi/TV/commit/2112cb48cf6570818ac578df011925a0a3494369)，同版本 `playback/{PlaybackResult,vod/VodPlayRequest,vod/VodPlaybackController}.java` | 拷贝结果信封；保留请求字段和控制器的 `requestPlayer/applyPlayback` 职责。按本地线路覆盖和已进入主线程待处理队列的回调语义适配；上游预载和剩余控制方法另列。 |
| A — WebHTV `SiteViewModel.execute`、双端 `VideoActivity.getPlayer/setPlayer/onNewIntent` | 解析已有串行执行器；旧请求任务编号只在工作线程校验，`LiveData.postValue` 投递后换集仍可应用旧结果。保留当前失败对象、解析超时和 UI 行为；在主线程最后一步校验请求实例，不能只比较站点/线路/集三元组（同一集会重复请求）。 |
| A — AndroidX [`LiveData.postValue`](https://developer.android.com/reference/androidx/lifecycle/LiveData#postValue(T)) | 这是投递主线程任务，不是立即设置值。主线程校验和交付同一动作，比在 worker 校验后再异步投递更贴合归属约束。 |

不改：保留当前上游补丁难以定位的结构以及交付竞态。整并：带入大规模界面/Live 改造，可能覆盖本地回退与历史。采用窄结构迁移：请求身份、结果交付先形成共享模块，原播放器、所有权接口、缓存/代理、权限、ABI 和包体输入不变。没有涉及新的算法或性能宣称；未以论文或不相关的设备测速替代仓库竞态回归。后续以上游真实 follow-up 是否能主要改共享控制器评估同步价值。

## 验收与回滚

JVM 定向测试覆盖同一集重复请求、迟到结果、重复交付、退场后的失效；双端真实 Gradle 编译；独立审查 Play 路径的 serial/timeout/错误结果、服务未就绪缓存、切换详情意图与重入。回滚按基线/专题原子提交；无第三方制品。

- 隔离专题为 upstream/vod-controller-20261128，工作树 F:/wvod；项目内长路径工作树因 Windows 第三方 Maven 文件名过长未完成检出，短路径已正常建立。
- 基线已编译的 Result.class + JUnit 定向编译先因缺少请求信封、请求类型和协调器失败；移植后同样 classpath 的两个用例通过。首次 Mobile Gradle 通过（测试开始前已应用首版候选，不把该次称为红测）。
- 第 1 轮审查后保留三字符串入口（兼容双端和现有测试），补空结果早退、旧条目失效、Leanback 新意图重开详情请求；第 2 轮后两端同时清空待应用详情和播放结果，并在真正主线程派发详情时校验任务编号。已有的非详情结果投递语义保持原状。

## 最终验收（2026-11-28，UTC+8）

- 最后一轮复核确认：双端切换身份前清空旧详情与播放器缓存；详情成功和失败都在真正派发时再次校验请求。没有开放的必修项。
- 最终工作树运行 Mobile 和 Leanback ARM64 离线 Gradle 定向编译及单测：Mobile 请求协调 2 例；Leanback 请求协调 2 例、TV seek 归属 5 例、弹幕/真实 Activity 请求归属 22 例；共 31 例，失败、错误、跳过均为 0。没有运行设备播放或性能测试。
- 合入边界：仅请求与结果交付首阶段。完整 FongMi 控制器的选集、失败回退和历史协调及 E-SP14 均不包含在这次合入。

## 第二阶段：迁入选集导航（2026-11-28，UTC+8）

- 用户已明确开始。只在 webhtv/webhtv 对应的 Silent1566 上做本地专题合入，基线 e363750f8c886dcce19f8049783d3231077b3896；使用干净的 F:/wvod 热缓存工作树，原 app/.cxx/ 与另一个 dev2 均不改。
- A — FongMi/TV [2112cb48cf6570818ac578df011925a0a3494369](https://github.com/FongMi/TV/blob/2112cb48cf6570818ac578df011925a0a3494369/app/src/main/java/com/fongmi/android/tv/playback/vod/VodPlaybackController.java#L269-L290) 的 nextEpisode/prevEpisode/moveEpisode 将目标集与播放动作分开；该提交的全面控制器改造仍不整笔重放。采用其共享相对导航约定，不迁移预载、历史状态、失败回退或播放服务。现阶段没有与相对位置决策相关的独立平台、外部性能或算法方案需要引入。
- A — 本地 Mobile VideoActivity:1718,2007–2037,6132–6137 和 Leanback VideoActivity:2254,3198–3219,5749–5756、EpisodeAdapter:54–88：Mobile 在当前列表顺序移动，并在音频界面/无线路时用原适配器列表；Leanback 从原适配器列表取项，并以 isRevPlay 翻转方向。isRevSort 已反映在列表排列中，不再二次翻转。仍按第一标记选中项、无标记默认第 0 项、首末集保留当前项；空列表没有真实目标，不构造空集或索引空列表。提示、遥控 seek 清理、前台点播、K 歌/音频优先、历史恢复仍留在各端。
- 取舍：原样不动继续让双端维护两份位置运算；原样导入上游控制器会接管 WebHTV 本地历史、UI 和播放器。仅抽取共享相对目标计算：不引入依赖、ABI、制品或缓存/联网变更，既有差异由调用方输入，回滚该独立导航 merge 即可。
- 验收：红/绿测试覆盖正反方向、显示倒序、无选中、首末集、空/单条列表；双端 ARM64 定向编译和既有播放页回归；独立验收通过再用两父本地合入，不推送。不承诺性能变化。

- 红测：以已验证的基线 Android 编译类执行 javac，因缺共享导航方法失败。移植后首次双端 ARM64 Gradle 定向构建和 43 项测试全通过。审查未发现具体产品回归，但指出仅测试相对位置不足以验证列表来源。
- Mobile 不引入仅 Leanback 配置的 Robolectric。新增两个双端共用语义用例：显示队列与线路列表的顺序冲突时，验证无线路、音频界面、普通线路和空线路；以及电视倒序下一集达边界时仍定位到已选中项。手机的按钮边界和切集共用相同列表来源策略，电视边界提示与先取消遥控 seek 的顺序另由源码审查确认。未宣称新用例执行真机播放。

- 最终 Mobile ARM64 12 项、Leanback ARM64 35 项定向测试（含代码编译）均通过，失败/错误/跳过均为 0；既有电视 seek/弹幕归属回归和手机选集布局回归仍通过。第二轮独立复审确认列表来源、倒序边界及既有调用顺序，无未解决问题。未做设备播放、性能测试。

## 第三阶段：播放结果详情回填／当前选集保持（2026-12-05，UTC+8）

- 用户“开始吧”批准本阶段；隔离专题 upstream/vod-details-20261205，基线 `851db96e865d763d48df7f00b3690d9c440c8666`，工作树 `/home/maple/orca/workspaces/webhtv/vod-details-20261205`，初始干净。guard C-TV-VOD-CONTROLLER-details。验证后两父 merge 合回 Silent1566，不推送。
- 唯一新上游项 FongMi/TV [`ef58e5551f9a9d8679821b38422c06373185a04e`](https://github.com/FongMi/TV/commit/ef58e5551f9a9d8679821b38422c06373185a04e)：适配合入功能部分。其原控制器已在 applyPlaybackState 回填 list[0]；本地必须补齐调用链而非只复制新增行。
- 不含旧 RefreshEvent.Type.VOD/action 删除、E-SP14/代理/失败回退、显式选集、投屏、服务迁移、ZIP、依赖/native/ABI/资源。历史、音频队列、封面、字幕/弹幕优先级均为保留契约。

### 最佳实践证据与取舍

访问日均为 2026-12-05。完整证据暂存 `/tmp/webhtv-tv-assess-20261205-9nPhz3/vod-design-evidence.md`，以下记录足以独立恢复：

- A：上述上游 commit 及 [controller 同版本](https://github.com/FongMi/TV/blob/ef58e5551f9a9d8679821b38422c06373185a04e/app/src/main/java/com/fongmi/android/tv/playback/vod/VodPlaybackController.java#L168-L176)。patch SHA256 `6bbdcbca86a1c0a104feece3c47453053464cc87c823b9a18e24993999cf142b`。解析 flags、已接受播放时合并、头插后修复当前 Episode 位置；不采纳删除旧入口。
- A：本地基线 SiteApi.playerContent:205–267、SiteViewModel:147–191、VodPlaybackController:33–45、双端 setPlayer/updateVod/updateFlag、Flag:136–195。type 3/4 两个解析分支都要补齐；已有请求实例校验保留。详情入口必须位于 Activity prepared-owner/lifecycle/service deferral 之后。复用局部更新，不重跑 setDetail/checkHistory。
- A：[Android LiveData 官方参考](https://developer.android.com/reference/androidx/lifecycle/LiveData)说明 postValue 排队；保留同一主线程动作内校验和交付，不能以请求值相等代替实例身份。A：[Java SE8 List](https://docs.oracle.com/javase/8/docs/api/java/util/List.html)说明头插移动索引、indexOf 用 equals；保留原对象和 name+URL 判重。
- A/B：[AndroidX AsyncListDiffer](https://raw.githubusercontent.com/androidx/androidx/androidx-main/recyclerview/recyclerview/src/main/java/androidx/recyclerview/widget/AsyncListDiffer.java)及 [submitListReuse test](https://raw.githubusercontent.com/androidx/androidx/androidx-main/recyclerview/recyclerview/src/androidTest/java/androidx/recyclerview/widget/AsyncListDifferTest.kt)在 commit 前再次核验 generation，支持旧队列不覆盖新状态；只是旁证，不新增依赖。动态分支实读 SHA256 分别 `a3162f701f0e5512bd4c85d22affd2f0fc5ac210c2db46205faeaf7472414257`、`59a68c4deed07753243e0bbbfd49668525ef1b0773d104d5e541537195b827f4`。
- B：上游页面 0 comments；GitHub issues/PR 精确 hash 检索命中 0、incomplete_results=false；有界相关 issue/revert 检索未找到反例，不宣称证明没有回退。论文/基准不适用于确定性身份和索引决策，无算法/解码/性能宣称；平台、源码及回归足以证伪。

不改不能交付；原样整并跨越本地历史/预载/服务并删除公共入口，拒绝；采用窄适配补齐上游职责，保留后续同步锚点。现有 contains merge 增加一次 O(n) 位置恢复，无新 I/O、权限、协议、依赖或包体输入。风险为迟到结果、逆序插入、缺省字段覆盖、历史身份更新，以下定向验证。回滚专题提交或 `git revert -m 1 <本阶段 merge>`，保留前两阶段和 E-SP14，无数据迁移。

### 冻结接口、任务书与验收

核心提供 `public static void VodPlaybackController.applyPlaybackDetails(Result result, Consumer<Vod> apply)`：null/空 list no-op，只交首项给既有 updater；协调已被调用方接受的结果，不自建请求/service 状态。解析留 SiteApi 两个 JSON 分支，列表不变量留 Flag；两端 hook 在 setPlayer 所有 guard 后、结果专有 artwork/desc/metadata 前。

1. 共享核心（run 2/3，完成）：controller、Flag、SiteApi及对应共享单测。先红测 null/空/首项、旧/重复/取消请求、正反序追加、name+URL 判重、同名异 URL、无有效选中；最小实现后绿测。
2. Leanback（run 3/3，完成）：只改 leanback VideoActivity 及 testLeanback/.../ui/activity 测试。prepared/lifecycle/service 门槛之后复用 updateVod，不重入详情/历史选集；缺字段不清现值，result 专有封面/歌词及音频优先级不变，旧事件保留。
3. Mobile（run 3/3，完成）：只改 mobile VideoActivity 及 testMobile/.../ui/activity 测试；同样验收，保留 pending replay 与音频列表来源。
4. 主验收（Gradle run 2，通过）：完整 diff、串行 Gradle 双端 ARM64 debug 编译和核心/新增及已有 seek/弹幕/queue 相邻回归；首轮测试编译暴露 javax.tools Android classpath 问题后，只修测试启动器并重跑。保存日志。逻辑变更无需视觉对照。合格后 task_guard finish 原子提交及恢复 tag，再本地 --no-ff merge 与恢复 tag；不 push。

### 实施审查修正（2026-12-05 18:20 CST）

- 双端首轮 exact-method JavaCompiler/JUnit 回归分别 TV 14/14、Mobile 13/13；核心 17/17。已证实原倒序位置 expected=3/actual=1，以及缺省歌词被清空。已修局部详情更新，旧事件保持原行为；这些不是最终 Gradle/Android 验收。
- 主审阻断：复用旧 updateVod 会对非空且相同 ID 调用 History.replace，History.java:395–412 会删除历史及轨道。第二轮增加相等判断/ID-only 保存后，进一步核对上游 replaceVodId:115–124 还迁移 Keep 并清预载，本地两端 checkId 使用 PUSH 站点+裸 ID。只搬历史迁移会破坏保留契约，故拒绝第二轮方案。最终窄路径：**播放详情不采纳 vod_id，不改 Intent/历史键/导航归属；旧 VOD 事件保留原 ID 处理**。完整历史/入口迁移属于后续独立阶段。双端 run 3/3 已通过红绿回归和最终 Gradle。
- 共享核心 run 2/3：仅首条详情（空首项 no-op，不扫描后项），避免处理未消费行；用 Flag 原有 identity-first indexOf 保持重复相等对象的实际选中实例，无效下标不能随追加变成伪选中。
- 独立 reviewer run 2/3：Standards / Spec 最终 APPROVE，无剩余源码级阻断；报告 `/tmp/webhtv-tv-assess-20261205-9nPhz3/vod-review.md`。核心首项/精确对象回归及双端不采纳 ID 已复核。Activity fixture 的 Android/UI/服务/Room 副作用仍为 stub；实际生产代码编译与 JVM 回归已通过，不声称设备验收。

### 第三阶段最终验收（2026-12-05 18:35 CST）

- **通过**：真实 `:app:testMobileArm64_v8aDebugUnitTest`（8 类，91 tests）、`:app:testLeanbackArm64_v8aDebugUnitTest`（10 类，123 tests），合计 214 次测试执行，failure/error/skipped 均为 0；两端 production Java 编译及测试编译均成功。Gradle 9.5.1、JDK 21、`--offline --no-parallel --max-workers=2`；最终 BUILD SUCCESSFUL，4m8s。完整日志 `/tmp/webhtv-tv-assess-20261205-9nPhz3/gradle-both-final.log`，XML 在专题工作树 `app/build/test-results/test{Mobile,Leanback}Arm64_v8aDebugUnitTest`。
- 两端共同执行：VodPlaybackControllerTest(12)、FlagMergeEpisodesTest(8)、VodEpisodeQueueExplicitTest(16)、NextEpisodePolicyTest(7)、NextEpisodeResolutionTest(7)、MpvVodQueueRelayTest(3)、ExoPreparedVodAdvanceTest(19)；VideoPlaybackDetailsTest 为 Mobile(19)/Leanback(24)，Leanback 另含 VideoDanmakuOwnershipTest(22)、TvSeekOwnershipIntegrationTest(5)。这是执行次数，不是 214 个互不重复场景。
- 首轮真实 Gradle 生产编译成功、测试编译失败：Android 编译类路径无 javax.tools，廉价 javac harness 未暴露。双端已用尽 3 次子任务，主接管仅两个测试启动器，改为运行时反射获取 JDK Tool，第二轮真实 Gradle 证实修复；未改依赖或 production。失败证据 `gradle-mobile-final.log`。
- 红绿证据位于同一临时目录：核心 review-red(20/3失败) → review-green(20/0)，parser edge PASS；TV identity-preservation-red(24/5失败) → final(24/0)；Mobile preserve-id-red(19/3失败) → final-shared-merge(19/0)。永久可复跑断言已在四个测试文件，不依赖临时日志。
- 已处理风险：空/非首项解析、相等 Episode 的实例选择及无效下标增长、部分详情清空歌词/综合字段、push/结果专有封面覆盖、返回 vod_id 删除轨道或破坏历史身份。全部修正并有定向断言；旧 VOD 事件、请求身份门槛和 E-SP14 生产路径未迁移。末次 diff whitespace 检查通过。
- 界限：未打包/发布 APK、未设备播放；fixture 不证明真实 Room 写入、后台服务重连或渲染效果。仅逻辑和新增测试改动，无 layout/style/resource 变化，因此无视觉截图门槛。未发现待放行的源码缺陷。
- 闭环方式：下一个操作在当前 guard 中提交/tag，再从已核对的干净 Silent1566 基线 `851db96e865d763d48df7f00b3690d9c440c8666` 做 `--no-ff` 合并；合并树必须等于已验证的专题树，不重复未变代码构建。专题提交可通过 `upstream/vod-details-20261205` 定位；guard 恢复标签前缀 `recovery/C-TV-VOD-CONTROLLER-details/`，合并恢复标签 `recovery/C-TV-VOD-CONTROLLER-details-merge/20261205-final`。实际 hash/tag 以 git 与交付回执为准，避免为自引用再造文档提交。

**Recovery anchor：** 第三阶段功能适配、独立审查和双端 ARM64 定向验收完成；5 生产文件、4 测试文件、3 文档，同一 guard、无预存脏文件，未改依赖/资源/native。所有本次发现风险已修复；未设备验证不作为完成宣称。闭环待操作仅为已验证专题原子提交/tag及本地 --no-ff merge/tag（不 push）；回滚用本阶段 merge 的 `git revert -m 1`，不改前两阶段。
