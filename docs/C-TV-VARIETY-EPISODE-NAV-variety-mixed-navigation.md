# C-TV-VARIETY-EPISODE-NAV：综艺“加更/纯享/上下期”与混版分集解析导航

## Recovery anchor

- **目标**：在 WebHTV 保留现有 `VodPlaybackController`、`Flag`、`Episode` 与倒序/越界契约的前提下，引入纯 Java 的分集标签解析（`EpisodeLabel` / `EpisodeLabelParser`）与同轨导航（`EpisodeNavigator`），解决单线路混杂多发布组/多版本及综艺正片/加更/纯享/上下期/播出日期连播切错集的问题。
- **分支 / 基线**：`dev1` @ `0cd70ff0506ed53932bfe110c73941620f5dc982`
- **参考来源**：`wobuhui666/TV` @ `e780dc9507b38fd58929d4cbe40cf28d5ad2252b`（`source/EpisodeLabel.java`、`EpisodeLabelParser.java`、`EpisodeNavigator.java`）
- **允许范围**：`docs/wobuhui666-tv-analysis-2026-12-03.md`、本任务文档、`Episode.java`、`Flag.java`、`playback/vod/{EpisodeLabel,EpisodeLabelParser,EpisodeNavigator,VodPlaybackController}.java` 及对应单元测试。
- **当前状态**：导航、自动刮削与未匹配原名回退已交付（§3）。C-TV-VARIETY-DISPLAY-TITLE 进一步分离内部TMDB序号与综艺展示：卡片和集详情不再给期号/日期/版本标题加“第几集”或数字前缀，186例回归和模拟器原场景通过，详见 §4。
- **回滚锚点**：`0cd70ff0506ed53932bfe110c73941620f5dc982`（独立原子提交 + 本地 recovery tag）。
- **验证结果**：
  - `bash gradlew :app:testMobileArm64_v8aDebugUnitTest --tests 'com.fongmi.android.tv.playback.vod.*' --tests 'com.fongmi.android.tv.bean.EpisodeVersionIdentityTest' --tests 'com.fongmi.android.tv.bean.FlagEpisodeTitleTest' --tests 'com.fongmi.android.tv.bean.FlagMergeEpisodesTest' --tests 'com.fongmi.android.tv.bean.FlagEpisodeIndexTest'`：128 passed (EpisodeLabelParserTest 30, EpisodeNavigatorTest 26, VarietyEpisodeNavigatorTest 22, VodPlaybackControllerTest 8, C129VodIntegrationContractTest 7, NextEpisodeResolutionTest 6, VodPreloaderTest 3, EpisodeVersionIdentityTest 17, Flag* 9)。
  - `bash gradlew :app:compileLeanbackArm64_v8aDebugJavaWithJavac`：BUILD SUCCESSFUL。
- **下一步**：本轮已通过验收并交付；无歧义候选才自动关联，未命中继续展示原文件名，可沿用手动匹配，不新增网络请求。

---

## 1. 现状与窄适配设计

1. **WebHTV 现状**：
   - `VodPlaybackController.relativeEpisode(episodes, offset)`（Leanback/Mobile `VideoActivity`、Leanback `EpisodeAdapter` 共用）当前仅按 `selectedEpisodePosition(episodes) + offset` 做线性索引加减并夹紧边界。
   - 当同一 `Flag` 列表混入 `[ANi] Show - 01` / `[Other] Show - 01` 或 `第1期` / `第1期 加更` / `第1期 纯享` / `第1期 上` / `第1期 下` 时，点“下一集”或自动连播会跳入加更/纯享/花絮或跳到另一发布组。
   - `Flag.setEpisodes` 在条目无标题时自动生成 `"%02d"` 占位名，需标记 `generatedLabel`，避免把自动编号误当真实剧集/版本证据。
2. **窄适配取舍**：
   - **不修改** `EpisodeSeasonPolicy`、`TmdbEpisodeMatcher`、`Flag.find` 等 TMDB 详情页映射逻辑，零风险影响现有详情页/选集缓存契约。
   - 将 `EpisodeLabel` / `EpisodeLabelParser` / `EpisodeNavigator` 放在 `com.fongmi.android.tv.playback.vod` 包下（独立纯 Java，不引入 `SmartSourceSelector` 依赖；`relativeCoordinate` 本轮不搬运，避免未验证依赖扩散）。
   - `VodPlaybackController.relativeEpisode(episodes, offset)` 改为委托 `EpisodeNavigator.relative(episodes, selectedEpisodePosition(episodes), offset)`。
   - 检查兼容性：普通线性列表（无标题/无混合版本/纯顺序列表）与 `VodPlaybackControllerTest` 全部已有断言（含倒序 `episodeOffset(true, true)`、边界夹紧、空列表）保持 100% 行为一致。
   - 注意 `Episode.create` 构造时做繁简转换（`trans()`）与 `setName` 时需清空缓存的 `label`，`Episode` 新增 `generatedLabel`（并保留 Parcelable 读写兼容）。


## 2. 2026-12-04：C-TV-VARIETY-METADATA-GUARD 自动刮削语义保护

- 本轮基线：dev1 @ 29f22c60fc855b86f44ac9160693a5bf9b327ea1；允许写入 TmdbEpisodeMatcher.java、TmdbEpisodeMatcherTest.java 与本文，保留所有原有未跟踪文件。
- 复现：192.168.50.3:5555，木偶[盘] / baidu /《现在就出发》第4季，源名 “[10.98G] 20261011 第1期下：目击狼人杀升级，小白安宇猜词再共脑” 被绑定到 TMDB 第1集“第1期上：看见蔚蓝生机”，连简介与播出日期一并错误。
- 根因：前轮只改连播导航，未动 TMDB 关联；自动绑定/展示主要校验源集号 1，未区分上下期。直接解析完整标题时，冒号后的剧情使 EpisodeLabelParser 的尾部上下期规则无法提取该标记。标题字符串重载原本无条件放行，不能只修对象绑定。
- 取舍：不修改通用标题解析器、不替换 TMDB 候选选择/跨季映射、不清空缓存、不增加网络调用。匹配器先解析冒号前的结构化标题，再用既有 EpisodeLabel 比较期号、分段、版本、预告/特别篇证据。所有自动绑定入口和标题回退入口共享校验，手动覆盖仍优先；冲突/分段不完整时退回源名，不猜 TMDB 编号。
- 回归中的修正：普通剧集标题“青丘脚下”会被既有解析器提取成 lower，故不把普通单侧剧情末字作为综艺判据。原有文件大小、普通剧集、跨季与手动覆盖测试保持通过。
- 验证：截图原文新增回归先出现 3 处断言失败；修复后 TmdbEpisodeMatcherTest 17、TmdbEpisodeMatchIntegrationTest 10、TmdbEpisodeInfoTest 7、TmdbEpisodeAdapterTest 15、playback.vod.* 102，共 151 tests / 0 failures / 0 errors / 0 skipped。Leanback arm64 Java 编译及 Mobile arm64 Debug 打包通过。
- 设备：覆盖安装成功，重开同一节目/线路验证：上期仍正常刮削，下期长按菜单保留原名；进入“集详情”显示“暂无 TMDB 数据”与源名，错误上期标题/简介不再出现。截图和 XML 留在 /tmp/webhtv-variety-metadata-evidence/（before.png、fixed-cards.png、after.png、after-details.png / .xml），测试日志 /tmp/webhtv-variety-metadata-{red,green}.log。
- 边界：这是保守防错而非完整综艺重映射；不宣称可自动把源第1期下定位到 TMDB 第2集。无法确定时可沿用原有“手动匹配此集”。回滚使用本次独立提交的 revert，不影响已交付连播导航。

## 3. 2026-12-04：C-TV-VARIETY-SEMANTIC-MATCH（已验收）

### 需求与边界
- 用户明确要求提高综艺自动刮削成功率，并在刮削失败时显示原文件名而非单一数字。不更改用户的已匹配标题开关；不追加网络请求、不改Episode源名/源集号/URL，不以列表位置猜匹配，手动映射优先。
- 基线 dev1 098f0df7d0fce91ca79dbd2e834874124f5ae5a2；原有 .scratch-goal/ 与 ProxyChunkedResponsePolicy* 未跟踪文件保护。Lead负责Matcher、TmdbDetailActivity、TmdbUIAdapter和对应测试；子任务仅负责TmdbEpisodeAdapter、EpisodeTitleFormatter及各自测试。共10个受控路径（含本文）。
- 完成标准：实际缓存中的第1期下能够唯一映射到本季TMDB E2；相同日期的正片/加更/纯享不串；候选冲突不选；不跨季；普通剧集和手动覆盖不回归；失败卡片显示原名。定向测试+TV编译+Mobile安装原场景验证后提交恢复标签。

### 证据与设计取舍
- A：TMDB官方 season-details OpenAPI，https://developer.themoviedb.org/reference/tv-season-details.md ，读取日期2026-12-04。当前文档含 episodes[].episode_number/season_number/id/name/air_date；这些是TMDB分集坐标，不是中文综艺期号。允许复用整季数组，不需要逐集请求。
- A：模拟器cache/tmdb/season_0213543512a42a40d7acd0de07ff9c82.json的第4季：E1=2026-10-10 第1期上；E2=2026-10-11 第1期下；E3=2026-10-17 第2期上；E4=2026-10-18 第2期下。按源期号查map的单候选方法必然漏掉上下期后半。
- A：本仓TmdbDetailActivity.bindTmdbEpisodes、TmdbUIAdapter.applyEpisodeMetadata、TmdbEpisodeAdapter.onBindViewHolder原本再次按源集号查map；单改Matcher拒绝条件不能增加命中。Episode.setMappedTmdbEpisode已有独立的自动绑定对象而不修改原始源集号，复用这一契约。
- A：EpisodeTitleFormatter.formatTmdbTitle(label,sourceName,tmdbTitle)在空TMDB标题时直接返回label，导致多个第1期条目只显示“1”。原始文件名仍存在于Episode.getName()。
- 参考：既有EpisodeLabelParser及VarietyEpisodeNavigatorTest覆盖日期/期号/上下期/加更分类，可在元数据匹配中复用；不原样移植外部SmartSourceSelector，避免把换源与历史坐标责任搬入。
- 其他证据类适用性：这次是现有App映射与展示修正，不涉及平台/native/ABI或外部服务写入；性能论文、原生基准不适用；没有需要依赖上游未合入PR才能解释的接口行为，不为流程重复抓取讨论。不宣称完成全行业最佳实践研究。
- 比较：不改（仅拦错）无法提升成功率；按期号/日期/列表下标盲猜会错配版本；推荐同季唯一候选：期号+分段+版本一致优先，可用明确播出日期交叉验证/辅助缺期号场景；日期/分段/版本冲突拒绝，多候选不凭数组顺序选。
- 性能/回滚：扫描已缓存同季候选，无新增网络或依赖；限定只在综艺/分段证据存在时启用。失败回原名，已匹配保持设置行为。独立提交可revert，源播放身份和手动映射数据无需迁移。

### 实现与验收记录
- Matcher新增同季候选选择：只有真实综艺/分段证据启用；比较期号、上下期、加更/纯享/预告等内容轨道，日期可补充无期号证据或消歧；明确冲突与并列最高候选返回null，不按数组顺序/数字相同强配。保持源名、源集号和URL不变。
- 原生详情和共享富集都绑定唯一候选，源期号与TMDB集号不同时沿用setMappedTmdbEpisode。卡片、标题、剧照、长按以及页面刷新检测消费实际有效绑定，不重复按源期号选回错误条目；手动覆盖仍优先。
- 刮削未命中、标题为空/空白时显示源名，不使用压缩displayName或单个数字；已匹配项目仍遵循既有刮削名/原文件名开关。原名自带大小不另重复加同样badge。没有改布局、数据库、网络请求路径或全局开关。
- 执行：Lead-Core负责Matcher/双入口/集成测试；显示子任务实施run 1、歧义fallback纠偏run 2、只读最终审查run 3，总计3 runs。其四文件由Lead独立读diff、运行统一测试验收。该Session未记录子模型allowlist。
- 审查发现并处理：普通剧集继续O(1)数字索引；非数字普通标签不能借mapped标记绕过旧校验；语义候选被拒后禁止卡片数字fallback复活；“期号”和“TMDB集号”在日期匹配后不再互相误判；空候选刷新清除旧自动绑定/旧显示但保留手动覆盖；撤回不必要的episodeNumbers替换，保留既有分页标签。
- 测试：新语义候选回归先红（23 tests，5 failed）；Formatter先红（返回1/带大小的1），纯JVM 12 tests后绿。最终统一Gradle涵盖TmdbEpisodeMatcherTest、TmdbEpisodeMatchIntegrationTest、TmdbEpisodeInfoTest、TmdbUIAdapterTest、TmdbEpisodeWiringTest、TmdbEpisodeAdapterTest、EpisodeTitleFormatterTest、EpisodeVersionIdentityTest、playback.vod.*，合计275 tests / 0 failures / 0 errors / 0 skipped。Leanback arm64 Java编译与Mobile arm64 Debug打包成功。日志 /tmp/webhtv-variety-semantic/accepted-build.log。
- 模拟器192.168.50.3:5555：覆盖安装Success，无卸载；重新打开木偶[盘]/baidu/《现在就出发》第4季。刮削模式上期显示“1. 第1期上：看见蔚蓝生机”，下期显示“2. 第1期下：神秘的热带雨林”，加更/还有加更显示原名。下期集详情核对TMDB E2、2026-10-11 / 111m、对应简介与剧照；原文件名模式所有条目保留完整原名，测试后恢复之前原名模式。
- 截图/XML证据保留 /tmp/webhtv-variety-semantic/：before.png、final-scraped.png、final-lower-details.png、final-original-names.png及对应XML。UI仅改变数据绑定与标题回退，未重新设计样式。
- 未覆盖边界：没有TMDB候选或多个冲突候选的加更/纯享不虚构详情；未宣称任意站点100%命中。只验证当前Mobile模拟器，TV完成编译而非遥控器实测。可用本次原子提交revert恢复旧关联策略，无数据迁移。

## 4. 2026-12-04：C-TV-VARIETY-DISPLAY-TITLE（已验收）

- 用户要求：综艺没有集数的内容不应继续显示“第几集”。本轮仅修改显示，基线c31d26d6c0b267e67f53c8a8eb426a083d202ed1；允许EpisodeTitleFormatter.java、TmdbEpisode.java、两个对应测试及本文，共5文件。保留原有未跟踪文件。
- 根因：EpisodeTitleFormatter对成功元数据加“2.”，TmdbEpisode.getDisplayTitle对详情加“第2集 -”；虽匹配到TMDB E2正确，但“第1期下”的展示不该再附加内部序号。
- 修复：共享usesVarietyLabel复用既有EpisodeLabelParser识别冒号前的期号、版本与无显式集数的日期标识；综艺标题直接返回标题文本，源名已提供综艺证据时卡片也不再加序号。详情number<=0不显示第0集/第-1集。普通剧集（包括S01E02加发布日期文件名）保留既有数字显示；未匹配原文件名与原名开关保留。
- 不变项：没有改Matcher、Episode的源集号/URL、TMDB内部集号、排序、连播和手动映射，只有两个生产文件的标题格式化行为变化。
- 回归：调整2处原本期望“2. 第1期下”的已过时断言，新增期号/日期/纯享/繁体、仅源名提供综艺证据、普通剧集、无效集号等5个用例。先红45 tests/6 failed，后绿EpisodeTitleFormatterTest、TmdbEpisodeAdapterTest、TmdbEpisodeMatcherTest、TmdbEpisodeMatchIntegrationTest及playback.vod.*合计186 tests/0 failed/0 errors/0 skipped；Leanback arm64 Java编译、Mobile arm64 Debug打包通过。
- 设备192.168.50.3:5555覆盖安装并启动成功，原节目《现在就出发》第4季的卡片显示“第1期上：看见蔚蓝生机”“第1期下：神秘的热带雨林”；下期集详情标题无第2集/2.前缀，仍显示2026-10-11 / 111m及正确简介、剧照。
- 证据：/tmp/webhtv-variety-display-title/{red.log,green.log,cards.png,details.png,details.xml}。属纯显示逻辑与文案修正，无布局改动。风险检查：普通剧情末字“下”不触发综艺判断，文件名日期伴随明确S/E集号不隐藏正常集号；未发现未处置回归。
- 回滚：revert本轮独立提交即可；内部元数据关联和数据表均未变更，不需要迁移。TV仅编译验证，设备显示验收为Mobile模拟器。
