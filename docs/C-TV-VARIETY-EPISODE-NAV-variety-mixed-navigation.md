# C-TV-VARIETY-EPISODE-NAV：综艺“加更/纯享/上下期”与混版分集解析导航

## Recovery anchor

- **目标**：在 WebHTV 保留现有 `VodPlaybackController`、`Flag`、`Episode` 与倒序/越界契约的前提下，引入纯 Java 的分集标签解析（`EpisodeLabel` / `EpisodeLabelParser`）与同轨导航（`EpisodeNavigator`），解决单线路混杂多发布组/多版本及综艺正片/加更/纯享/上下期/播出日期连播切错集的问题。
- **分支 / 基线**：`dev1` @ `0cd70ff0506ed53932bfe110c73941620f5dc982`
- **参考来源**：`wobuhui666/TV` @ `e780dc9507b38fd58929d4cbe40cf28d5ad2252b`（`source/EpisodeLabel.java`、`EpisodeLabelParser.java`、`EpisodeNavigator.java`）
- **允许范围**：`docs/wobuhui666-tv-analysis-2026-12-03.md`、本任务文档、`Episode.java`、`Flag.java`、`playback/vod/{EpisodeLabel,EpisodeLabelParser,EpisodeNavigator,VodPlaybackController}.java` 及对应单元测试。
- **当前状态**：导航实现已交付。2026-12-04 补充自动刮削语义保护（C-TV-VARIETY-METADATA-GUARD）：151 例回归通过，Leanback 编译、Mobile 打包与原截图模拟器复测通过，详见 §2。
- **回滚锚点**：`0cd70ff0506ed53932bfe110c73941620f5dc982`（独立原子提交 + 本地 recovery tag）。
- **验证结果**：
  - `bash gradlew :app:testMobileArm64_v8aDebugUnitTest --tests 'com.fongmi.android.tv.playback.vod.*' --tests 'com.fongmi.android.tv.bean.EpisodeVersionIdentityTest' --tests 'com.fongmi.android.tv.bean.FlagEpisodeTitleTest' --tests 'com.fongmi.android.tv.bean.FlagMergeEpisodesTest' --tests 'com.fongmi.android.tv.bean.FlagEpisodeIndexTest'`：128 passed (EpisodeLabelParserTest 30, EpisodeNavigatorTest 26, VarietyEpisodeNavigatorTest 22, VodPlaybackControllerTest 8, C129VodIntegrationContractTest 7, NextEpisodeResolutionTest 6, VodPreloaderTest 3, EpisodeVersionIdentityTest 17, Flag* 9)。
  - `bash gradlew :app:compileLeanbackArm64_v8aDebugJavaWithJavac`：BUILD SUCCESSFUL。
- **下一步**：本轮仅交付错误匹配拦截；若需要跨 TMDB 集序号自动找到上下期，应另行评估候选唯一性与歧义回退，不按位置或“下期=下一集”猜测。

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
