# C143 · dev2 合并 webhtv/webhtv:Silent1566 在线字幕搜索与 MPV 动态热挂字幕（2026-12-14）

## Recovery anchor

- 目标与验收：按用户指示合并 [Silent1566](https://github.com/webhtv/webhtv/tree/Silent1566) 最新改动，并以更完善强大的上游在线字幕查询、服务管理及动态热挂字幕体系为准。`upstream` 模式；第一父 `198791e076ed103816d9e6a7ce7da31d24bae111`（`dev2`），第二父 `19e651dca42ef8a9fd5fcc5cce953efb3e798f24`（`webhtv/webhtv:Silent1566`），共同祖先 `72cdffe646537cb136695c3e4f02ae7135236d86`；0 个初始脏路径。
- 范围：仅涉及 `app/src/leanback`、`app/src/main`、`app/src/mobile`、`app/src/test` 与本次合并相关 `docs/`；未修改 `third_party/`、`catvod/`、`quickjs/`、`chaquo/`、`nodejs/`、原生库或任何锁文件。
- 验收结果：双端 Java 主代码与单测编译通过；Leanback ARM64 Debug 22 类 173/173、Mobile ARM64 Debug 22 类 164/164（共 337/337，0 失败 / 0 错误 / 0 跳过）；中夜间双端渲染图已生成并目视复核；保留双亲历史，不推送。
- 回滚锚点：可用 `git revert -m 1 <本次合并提交>` 单步回退，或按 `recovery/C143-upstream-sync-silent1566/*` 定位本验收点。
- 下一步：由 `task_guard.sh finish` 完成本地双亲原子提交与恢复标签创建，交付合并摘要；不执行 `git push`。

## 提交台账（`git fetch https://github.com/webhtv/webhtv.git Silent1566`，2026-12-14 CST）

| Silent1566 完整 commit ID | 处置 |
| --- | --- |
| `765fef0a57b7df292ee543b97af55a92ecf9c84c` | 完整合入上游 9 源在线字幕搜索、服务配置与 VOD 继承、`SubtitleArchive` 安全下载/解压/引用计数缓存、`Action.java` VTT/TTML/DFXP 上传及双端 UI；字幕查询入口统一至上游 `SubtitleSearchDialog`。 |
| `f3c9c39e39a9877a4290e3e5b2469b708fb2acc6` | 合入 MPV HLS/DASH 外挂字幕 `sub-add` 临时清除/恢复 `demuxer` 与 `demuxer-lavf-format`、`PlayerManager` 重载跳过历史关闭字幕轨；适配 `dev2` 的 `nativeStringProperty` 实时读属性。 |
| `b8407c1c086e4fac6a6677f0d882739bbef357ff` | 合入残缺 UTF-16LE ASS 字幕文件头补全与 `PlaySpec.setSub` 重复选择置顶。 |
| `19e651dca42ef8a9fd5fcc5cce953efb3e798f24` | 合入 `PlayerEngine.SubtitleAddition`、MPV 播放中零重载动态热挂与同源复用秒切、`PlaySpec.clearForcedSubtitles()` 与失败提示，并兼容 `dev2` 的 Surface Direct 退出、自动匹配确认和 `MpvPropertyCache` 数值轨 ID 读取。 |

## 集成决策、冲突处理与证据（2026-12-14）

- **证据来源**：A 级直接依据为上述 4 个上游提交全文、来源任务记录 [C-TV-SUBTITLE-SEARCH](C-TV-SUBTITLE-SEARCH-online-subtitle-search.md) 的架构/安全/实机分析、以及本地 `dev2` 源码与测试契约（`MpvPlayer`、`MpvPropertyCache`、`PlayerManager`、`PlaySpec`、`TrackDialog`、`HomeActivity`、`VodConfig`、`Backup`、`ThemeBaseWiringTest`、`SettingPlaybackDefaultsTest`）。本轮为上游已评审特性的分支集成，不引入新原生库、新协议或性能基准结论。
- **方案对比与取舍**：
  - 不合并会缺失 9 源在线搜索、MPV 零重载热挂与 HLS/DASH 外挂修复；整文件覆盖会丢失 `dev2` 的 AI 翻译/实时字幕、`HomeActivity` 5–10 号设置页、Surface Direct 退出策略、多线程代理起播、WebDAV/TMDB 凭据及主题色 token。
  - 采纳逐块三路合并 + 字幕查询以上游为准：统一 `TrackDialog`、`SubtitleDialog`、双端 `VideoActivity` 与 `TmdbDetailActivity` 的手动搜索入口至上游 `SubtitleSearchDialog`；保留本地 AI 字幕翻译、实时识别字幕与后台自动匹配链路。
- **11 个冲突及关键语义适配**：
  1. `AndroidManifest.xml`：同时保留 `SettingSubtitleActivity` 与新增 `SubtitleServicesActivity`。
  2. `HomeActivity.java`（Mobile）：`dev2` 已占用 `case 5..10`，将 `SubtitleServicesFragment` 分配至 `case 11`，新增 `openSubtitleServices(int returnPosition)` 以在返回键时回到来源设置页（播放器设置 `2` 或字幕设置 `6`）。
  3. `SettingPlayerActivity` / `SettingPlayerFragment` 及布局：合入 `subtitleServices` 入口而不恢复已迁往 `SettingAd*` 的 `adblock`；文本色适配为 `?attr/webhtvColorOnWallpaper` 以符合 `dev2` 主题 token 契约；同时在 `SettingSubtitleActivity` / `SettingSubtitleFragment` 增加“字幕服务”快捷入口。
  4. `dialog_track.xml`（双端）与 `TrackDialog.java`：去重自动合并产生的重复 `@+id/search` 与重复 `onSearch` 方法；保留 `dev2` 的玻璃面板样式、AI 翻译、AI 重新生成和实时字幕控件，点击搜索直接停止实时识别并拉起上游 `SubtitleSearchDialog`。
  5. `VodConfig.java`：`clear(String reason)` 同步清空 `config.setService(Service.EMPTY)`，保留 CatSource / 私有加载 / 失败切换 / HLS 与分组规则。
  6. `Backup.java`：`isAppPref` 同时纳入 `subtitle_service_*`、`subtitle_search_token` 与 `dev2` 全部设置键及旧代理迁移键。
  7. `Sub.java` 与 `PlaySpec.java`：`Sub.from(String)` 对齐上游 `C.SELECTION_FLAG_FORCED`；`PlaySpec.setSub` 保持先初始化 `subs`（兼容 `ExoExternalSubtitleConfigurationTest` 的 `setSub(null)`）再清除旧强制/默认标志为 `C.SELECTION_FLAG_AUTOSELECT`，无标志输入补 `DEFAULT`、已带 `FORCED` 保持 `FORCED`；同步更新 `PlaySpecTest`、`ExternalSubtitleInputTest`、`LocalSubtitleDiscoveryTest` 中针对旧强选残留行为的 3 处断言。
  8. `MpvPlayer.java` 与 `MpvSubtitleSourcePolicy.java`：合入动态 `addSubtitle` / 同源秒切 / HLS & DASH `demuxer` 临时重置，并针对 `dev2` 架构修复两处隐性缺陷——使用 `nativeStringProperty("demuxer" / "demuxer-lavf-format")` 读取真实未观察属性、使用 `propertyStringOrInt("track-list/i/id")` 兼容 `MpvPropertyCache` 的数值轨 ID；保留 `fd://` 场景下的 `lavfFormat` 提示并移除未再使用的旧私有方法；`normalizeSubtitlePath` 兼容 Windows 绝对路径单测与 Android `file:///` URI。
  9. `PlayerManager.java`：融合上游 `SubtitleAddition` 零重载分支、`SubtitleArchive` 引用计数、`PlaybackTraceListener`、`SubtitleReload`（保点播进度/暂停/倍速/副字幕且跳弹幕重载与历史关闭字幕）与 `dev2` 的 `setSub(Sub, boolean expectSelected)`、`callback.onSubtitleSelected(sub)`、`MpvAutoOutputPolicy.shouldLeaveSurfaceDirectForSubtitle`（Surface Direct 下先切 GPU 再挂字幕）及 `startWithProxy`；`retainedSubtitles()` 惰性初始化且 `getPlaybackTraceId()` 判空以兼容 `Unsafe` 测试夹具。
  10. 测试夹具适配：`PlayerManagerTest.bareManager` 补齐新 `PlayerEngine` 方法和最小 `Player` 代理；`MpvExternalSubtitleLoadTest` 同步注入 `MpvPropertyCache`；`SubtitleServiceSettingTest.ShadowBaseLoader` 适配 `dev2` 的 `Future<?> clear(String)` 签名。
  11. `docs/upstream-player-dependency-merge-assessment-2026-08-20.md`：保留双方 `C-TV-SUBTITLE-SEARCH` 与 `C137` 记录，并追加 `C143` 索引。

## 验收与验证记录（2026-12-14 CST）

- **双端编译**：`:app:compileLeanbackArm64_v8aDebugJavaWithJavac`、`:app:compileMobileArm64_v8aDebugJavaWithJavac` 及其 UnitTest 编译全部 `BUILD SUCCESSFUL`。
- **双端定向回归（主机 `JAVA_TOOL_OPTIONS=-Drobolectric.conscryptMode=OFF`）**：
  - `testLeanbackArm64_v8aDebugUnitTest`：**22 类 173/173 通过（0 失败 / 0 错误 / 0 跳过）**。
  - `testMobileArm64_v8aDebugUnitTest`：**22 类 164/164 通过（0 失败 / 0 错误 / 0 跳过）**。
  - 覆盖全部 10 个新增上游测试类（`MpvExternalSubtitleLoadTest`、`SubtitleProtocolTest`、`SubtitleSearchApiTest`、`BackupPreferenceFilterTest`、`PlayerSetSubContractTest`、`SubtitleUploadTest`、`SubtitleServiceSettingTest`、`SubtitleSearchDialogTest`、`SubtitleUiTest`、`SubtitleArchiveTest`）及 12 个本地受影响/邻接测试类（`MpvSubtitleSourcePolicyTest`、`MpvQueuedSubtitleTimingTest`、`PlaySpecTest`、`PlayerManagerTest`、`ExternalSubtitleInputTest`、`VodConfigSubscriptionCredentialWiringTest`、`SettingPlaybackDefaultsTest`、`SettingDetailNavigationWiringTest`、`PlayerDisplaySettingSyncTest`、`UiLayoutSourceTest`，以及电视端 `ExoExternalSubtitleConfigurationTest`、`SubtitleSettingsDialogTest` 和手机端 `TrackDialogTest`、`SubtitleManualSearchDialogTest`）。
- **视觉渲染复核**：通过 `WEBHTV_SUBTITLE_CAPTURES=app/build/reports/subtitles-c143` 导出并目视核对 `subtitle-search-leanback-zh-night.png`（1575×377）与 `subtitle-search-mobile-zh-night.png`（1575×352），标题/集数输入框、搜索与筛选图标、来源前缀与结果行显示清晰无裁切重叠（新增界面无既有基线对比图）。
- **独立记录的基线/主机环境限制（非本次引入）**：
  - `LocalSubtitleDiscoveryTest` 的 5 项本地同目录扫描用例在 Windows 主机因 `F:\temp\...` 非 POSIX 路径未命中而失败（`LocalSubtitleScanner` 未在本轮改动）；其余 5 项通过。
  - `ThemeBaseWiringTest.darkGlassSheetsUseAConstantLightForeground` 在既有未触碰的 `dialog_danmaku.xml` 上报错；本次修改的 `dialog_track.xml`、`fragment_setting_player.xml`、`fragment_setting_subtitle.xml` 均通过主题校验。
  - `FlagSwitchPlaybackWiringTest` 2 项关于 `mobile/VideoActivity.onRefresh` 的既有基线断言失败（本轮未修改 `onRefresh`）。
  - 未执行真机公网联机拉取 9 源或 APK 打包安装，离线契约与单测已闭环。
