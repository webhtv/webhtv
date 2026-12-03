# C-TV-VARIETY-EPISODE-NAV：综艺“加更/纯享/上下期”与混版分集解析导航

## Recovery anchor

- **目标**：在 WebHTV 保留现有 `VodPlaybackController`、`Flag`、`Episode` 与倒序/越界契约的前提下，引入纯 Java 的分集标签解析（`EpisodeLabel` / `EpisodeLabelParser`）与同轨导航（`EpisodeNavigator`），解决单线路混杂多发布组/多版本及综艺正片/加更/纯享/上下期/播出日期连播切错集的问题。
- **分支 / 基线**：`dev1` @ `0cd70ff0506ed53932bfe110c73941620f5dc982`
- **参考来源**：`wobuhui666/TV` @ `e780dc9507b38fd58929d4cbe40cf28d5ad2252b`（`source/EpisodeLabel.java`、`EpisodeLabelParser.java`、`EpisodeNavigator.java`）
- **允许范围**：`docs/wobuhui666-tv-analysis-2026-12-03.md`、本任务文档、`Episode.java`、`Flag.java`、`playback/vod/{EpisodeLabel,EpisodeLabelParser,EpisodeNavigator,VodPlaybackController}.java` 及对应单元测试。
- **当前状态**：已完成实现与定向单测/编译验证（128 例全绿，0 失败，0 跳过；Leanback 编译通过），准备原子提交与本地 recovery tag。
- **回滚锚点**：`0cd70ff0506ed53932bfe110c73941620f5dc982`（独立原子提交 + 本地 recovery tag）。
- **验证结果**：
  - `bash gradlew :app:testMobileArm64_v8aDebugUnitTest --tests 'com.fongmi.android.tv.playback.vod.*' --tests 'com.fongmi.android.tv.bean.EpisodeVersionIdentityTest' --tests 'com.fongmi.android.tv.bean.FlagEpisodeTitleTest' --tests 'com.fongmi.android.tv.bean.FlagMergeEpisodesTest' --tests 'com.fongmi.android.tv.bean.FlagEpisodeIndexTest'`：128 passed (EpisodeLabelParserTest 30, EpisodeNavigatorTest 26, VarietyEpisodeNavigatorTest 22, VodPlaybackControllerTest 8, C129VodIntegrationContractTest 7, NextEpisodeResolutionTest 6, VodPreloaderTest 3, EpisodeVersionIdentityTest 17, Flag* 9)。
  - `bash gradlew :app:compileLeanbackArm64_v8aDebugJavaWithJavac`：BUILD SUCCESSFUL。
- **下一步**：执行 `task_guard.sh finish` 完成原子提交与 recovery tag。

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
