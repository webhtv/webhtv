# C137 · dev1 合并 Silent1566 最新点播与播放器修复

## 2026-12-06 MPV 续集诊断补点

- 用户复测仍失败，授权在日志不足时补齐诊断；只改可观测性，不调整播放、缓存、准入或交接策略。
- 13:07 留存路径见本机 /tmp/webhtv-5561-mpv-retest.6YrI14/logcat.txt；trace p-4hqzxt-9，durationMs=75697，positionMs=1100，13:07:02–32；没有续集阶段记录，不能以 not-hls 或 UI 缓存满认定续集失败原因。
- 已核实 Debug=true、debug_log=true、exo_next_episode_preload=true、player_auto_play=true。现有 trace 去重会永久抑制相同状态，部分早退和活动 worker 等待没有阶段日志。
- 采用现有 SpiderDebug + Debug Logcat 约定：同状态每 5 秒重报、状态变化立即报；记录 scheduler、准入实测输入/决策及 queue 结果，不记录 Target、片名、URI、Headers、异常消息或令牌。
- 对比：不变更无法解释再现；删除准入门槛会改行为且无根因证据；选择窄日志补点，无依赖/native/架构变更，不需拓展设计研究。
- 范围：NextEpisodePreload、VodEpisodeQueue、Leanback VideoActivity、NextEpisodeDiagnosticTest 与本记录；guard C137-mpv-next-diagnostics-20261206，基线 65d7a425cf2ac18b5af2f00ebb193623290d1b17，保护原有 373 个脏路径。
- 验证：限频反例 RED 3/3 按预期失败；最终 Leanback ARM64 定向 JVM 33/33 通过（诊断 3、策略 7、解析 7、队列 16）。审查发现服务未连接时播放器可空，已补空值判断并以最终代码重新验证。未修改预载策略、播放器引擎及队列决策表达式。
- 产物：2026-12-06 13:34:19 CST 生成 Leanback ARM64 Debug；验签通过，DEX 包含 scheduler、admission、resolver 与 queue 诊断。宿主重启后临时日志已不在，使用磁盘测试 XML、APK 和模拟器实际状态核实，未重复构建。5561 在 13:37:10 CST 覆盖安装成功；本地与设备 APK SHA-256 一致：`16e066c222490c099bfcf052f3b6d530826a669fe7eba26122ea8910400f2cb0`；MPV、调试日志、续集预载和自动播放设置保留。
- Recovery anchor：补点、定向测试、验签和安装已完成。回退基线 `65d7a425cf2ac18b5af2f00ebb193623290d1b17`。续集成败仍待真实复测，不宣称已修复。下一步：同源同集使用 MPV 自然切集，按 `E-SP14-RESOLVE`、`E-SP8-QUEUE`、`P12-MPV-QUEUE` 定位首次阻塞。


## Recovery anchor
- 目标：按用户明确的“合并最新改动”请求，把 `webhtv/webhtv:Silent1566@3611171d6c5204014d32e6464a7d1452b21dac9e` 完整合并到 dev1，保留本地后续修复；不推送。
- 基线 `5cdd88cc547d1c0b05cdee793a8aadb37581b44a`；共同祖先 `851db96e865d763d48df7f00b3690d9c440c8666`。36 个上游路径加本记录；11 个冲突路径。guard `C137-upstream-sync-silent1566-20261206`。
- 保护任务前未跟踪的 `.scratch-goal/`、`app/src/main/java/com/fongmi/android/tv/server/process/ProxyChunkedResponsePolicy.java`、`app/src/test/java/com/fongmi/android/tv/server/process/ProxyChunkedResponsePolicyTest.java`，不修改、不暂存。
- 拓扑：Lead 管理 Git/文档/最终验收；Exo、MPV、VOD 三个不重叠边界分别整合并自检。共享接口维持现有契约，变更接口必须 hand_back。
- 当前阶段：三组源码和文档冲突已解决，Lead 已审查；首轮发现的字幕初始化回退已修复，点播持久化测试模型已纠正。已完成分组 JVM 验证、双端 ARM64 Java 编译、Leanback 应用 APK 及四个渲染器优先级场景的编译；完整设备测试仍受基线旧用例阻断。
- 时间：2026-12-06 CST(+0800)，10:58 开始、原目标 11:14；双端源码提取夹具适配至 11:26，首轮 3 分钟回归及修复使目标延后；不扩大验证矩阵。
- 收尾：由 guard 创建双亲合并提交和本地注解恢复标签；提交和标签以 Git 记录为准。不推送，不改动 373 个初始 dirty 路径。

## 最佳实践与设计决策
访问/复核日期：2026-12-06。此次仅集成已有明确设计，不新增播放器架构、native/ABI/依赖或 UI 布局。

|证据来源与级别|适用性与限制|决策影响|
|---|---|---|
|webhtv/webhtv 下列完整提交、双方 Git 三路合并与本地源码/测试，A|精确实施来源；自动合并不能证明语义无回归|逐块保留双方逻辑，测试覆盖冲突路径|
|本地 `docs/C136-upstream-sync-silent1566-merge.md`，基线 5cdd88cc547d1c0b05cdee793a8aadb37581b44a，A|前次合并已验收的预载租约、隔离 worker、MPV 回退保护|不得以整文件 theirs 覆盖，必须保留现有回归测试|
|冻结目标 `docs/E-SP14-exo-next-episode-preload.md`、`docs/E4-LIBASS-exo-ass-rendering.md`，A/B|延续既有 Media3/MPV 官方接口、缓存/EOF 证据和字幕输入规范；上游设备结果不是本机验收|复用既有研究与方案，核对本地适配和变更测试|
|冻结目标 `docs/C-TV-ARTWORK-playback-history.md`、`docs/C-TV-VOD-CONTROLLER-request-coordination.md`，A/B|点播结果不改变身份、海报暂态与历史隔离|双端点播生命周期、历史海报及弹幕所有权回归|

证据类别：精确源码/提交/测试直接复核；官方规范和成熟项目先例复用以上唯一任务记录及其 Media3/MPV 引用；PR/issue/revert 以来源提交及既有任务记录为准。本次不提出新算法或性能结论，额外论文/博客/benchmark 不改变合并选择，不重新开展通用研究。任何新发现的未定设计回退到 Lead 决策，不能自行扩大接口。

比较：
1. 不变更：安全但不满足用户合并目标，排除。
2. 无修改照搬上游：会覆盖本地隔离 worker、预载所有权和 fallback 修复，排除。
3. 窄适配三路合并（选定）：完整纳入上游祖先，保留本地合同，冲突按来源意图结合；只作必要适配与回归测试。

验收：目标为最终 merge commit 祖先；无冲突标记；原始 dirty 路径字节不变且不入 commit；Leanback/Mobile ARM64 Java 与定向 JVM 测试通过；提交所有且仅任务文件，并创建唯一 annotated recovery tag。不声明未经执行的设备/画面/性能验收。
回滚：合并前 HEAD 为上述基线；若已提交需回退，以 `git revert -m 1 <merge-commit>` 建立新提交，不 reset、不改写历史。

## 全量提交台账
|仓库|完整 commit ID|内容|处置|
|---|---|---|---|
|webhtv/webhtv|`3b0bcd866bc9baf40231dc074a46d17ea452b3c4`|feat(vod): apply accepted playback details without changing identity|纳入本次合并；按本地合同窄适配并定向验证|
|webhtv/webhtv|`9893f3c31db67ee7257eb6881bb8aef29ac09b6a`|merge: integrate upstream VOD playback details stage 3|纳入本次合并；按本地合同窄适配并定向验证|
|webhtv/webhtv|`d6a800caf20ab3fb1c34d93f004a6c3ac64165b3`|fix(playback): separate transient artwork from history posters (C-TV-ARTWORK)|纳入本次合并；按本地合同窄适配并定向验证|
|webhtv/webhtv|`0ab4087301d7fc650b79e51da9683ed1364519d9`|merge: C-TV-ARTWORK playback artwork ownership|纳入本次合并；按本地合同窄适配并定向验证|
|webhtv/webhtv|`81b82c75f6c2384e0e3b10f7de9e9fd012a9b0dd`|fix(player): ignore invalid external subtitle inputs|纳入本次合并；按本地合同窄适配并定向验证|
|webhtv/webhtv|`58b6327c586b2ccf0d6ffe2e8c34430cf7da2ded`|Merge E4-LIBASS invalid external subtitle guard|纳入本次合并；按本地合同窄适配并定向验证|
|webhtv/webhtv|`1b51a762c9a422358a1cce4632c0bf67a2987ecb`|fix(player): infer missing external subtitle MIME from known extensions|纳入本次合并；按本地合同窄适配并定向验证|
|webhtv/webhtv|`d8028ec2570cd1088781168c9727665dcfc54f0e`|Merge E4-LIBASS missing subtitle MIME adaptation|纳入本次合并；按本地合同窄适配并定向验证|
|webhtv/webhtv|`98f72c1e757d5eafe50077a9ac5298ce759fa106`|优化短剧代理尾部缓存窗口并保持续集预载安全门槛|纳入本次合并；按本地合同窄适配并定向验证|
|webhtv/webhtv|`61316d09b92d380de33e4fc4f4222b2414fff745`|fix(E-SP14): prefer FFmpeg for EXO software video|纳入本次合并；按本地合同窄适配并定向验证|
|webhtv/webhtv|`3611171d6c5204014d32e6464a7d1452b21dac9e`|fix(E-SP14): retain MPV proxy EOF proof across the terminal clock gap|纳入本次合并；按本地合同窄适配并定向验证|

## 验证与审查
### 冲突协调与独立审查
- Exo（子任务两轮）：保留数字 ASS 身份、同名外挂反查、手动选择置首和 DEFAULT/FORCED；补入无效地址过滤、有限后缀 MIME 补全、SOFT/PREFER 的 FFmpeg 优先级。HARD/OFF 与 HARD/ON 的本地平台优先及让轨行为不变。短 VOD 许可仍绑定 owner/item/session。
- MPV（子任务一轮）：paused-for-cache 同时保留结束 seek-buffering 与撤销尾部增量；EOF 证明跨 terminal clock gap 但不延长证书寿命。PlayerManager 仅新增无效字幕早退，保留异步 apply pipeline、预载所有权与原内核恢复。
- VOD（子任务三轮）：保留隔离 SiteApi worker、content identity、双端预载接管/弹幕所有权及 Mobile CustomButton 后续修复；接纳播放详情但不改变资源身份，暂态封面与持久历史海报分开。Lead 核对 `History.replace` 事务语义，修复测试夹具里错误的未持久化状态；断言保持或加强，不把标题来源测试当作真实渲染验证。
- 文档保留双方历史证据，11 个完整来源提交分别列入本文件和主索引；来源设备/JVM 证据没有冒充本次验收。

### 本次验证
- 最终验收分组、按类去重：Leanback 37 类 461 项，Mobile 8 类 102 项，均无失败或跳过。Leanback 汇总采用首轮未受影响类、第二轮字幕及 VOD 结果，MPV 27 项采用临时补齐上下文的复验；不是默认配置下一次无失败的完整运行。
- 首轮 `/tmp/webhtv-c137-verify.sh`（离线、ConscryptMode.OFF 临时 init，不改项目依赖），日志 `/tmp/webhtv-c137-verify.log`：Leanback 37 类 461 项，450 通过、11 失败。11 项均为 `ExoExternalSubtitleConfigurationTest.java:250` 的同一初始化回归；将 `PlaySpec.setSub` 初始化恢复到无效输入早退之前，不改测试；第二轮字幕 11/11 通过。其他通过用例的结果保留于 `/tmp/webhtv-c137-first-results.json`。
- 第二轮 `/tmp/webhtv-c137-final-verify.log`：Leanback 6 类 91 项，字幕相关 11 项与 VOD 测试全部通过，MPV 租约三项 `STARTED → REJECTED`。相同三例/断言行在 C136 初测亦出现，且 C137 首轮该类 27/27；对应测试、引擎与 transport 未修改。排除新增 `setSub` 行和时钟假设：三例不调用 `setSub`，fixture 不持有本地代理租约对象，线程门槛不读时钟。独立重跑复现同三例；JDI 断点 `/tmp/webhtv-c137-accept.w8uci5/trace.log` 证明在 `MpvPlayerEngine.java:328–330` 构造 MediaItem 捕获 `Room.databaseBuilder(context=null)`，不是前置租约门槛。测试构造普通 `android.app.Application`，`App.get()` 未注入。对照本仓库 `LocalProxyPreloadTaskTest.TestApp`，在临时源码副本替换应用配置，不改生产或原始断言；仅临时补齐上下文后全部 27/27 通过，见 /tmp/webhtv-c137-mpv-context.6KLm4g/gradle.log。仓库中的既有测试配置未修改；默认配置仍可重现失败。
- `/tmp/webhtv-c137-mobile.log`：Mobile ARM64 Java 编译完成，8 类 102 项全部通过（0 跳过）。完整 Leanback androidTest 编译失败：未改动的 `NextEpisodeMediaSourceDeviceTest` 有旧 `MpvPlayerEngine` 构造调用及 `errorRetry` 引用，`OriginIsolationPlaybackTest` 有 `errorText` 引用；三处均与基线内容一致，本轮不扩大范围。Leanback ARM64 Debug 应用 APK 已生成，assembleLeanbackArm64_v8aDebug 完成（/tmp/webhtv-c137-renderer-build.log）。新增设备类含调用上述既有用例的真实站源 opt-in 包装，原类编译仍被既有问题阻断；不改仓库，用 `/tmp/webhtv-c137-accept.w8uci5/` 中只去掉真实站源包装的临时副本成功编译四个合并相关的渲染器优先级场景。未安装 APK，未运行设备测试。
- 子任务证据：MPV EOF proof 8/8 与 PlayerManager source contracts 25/25；短 VOD policy 9/9 与 CompatFFmpeg source contract 3/3；点播源码提取两端 39/39、43/43，以及 VodArtworkState 12/12。Lead 的 Gradle 集中验证覆盖相关用例，不以局部自检代替最终验收。
- 本轮不升级 native/依赖/ABI，不改 UI 布局；未运行真实站源自然切集、长时间播放、性能对比或完整设备矩阵。新增渲染器优先级场景只编译，不作 native 设备验收结论。
