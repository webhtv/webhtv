# C144 · 统一在线字幕服务

## Recovery anchor

- 用户要求彻底统一到上游字幕服务。基线 dev2 `120b060040d961e388bebf171bf73ba2ad94fb7e`，工作树初始干净，沿用 C143 合入的 Silent1566 `19e651dca42ef8a9fd5fcc5cce953efb3e798f24`。
- 本次只涉及 app/src 下字幕服务、设置、启动接线和相关测试，以及本记录和索引。无播放器、ABI、依赖与锁文件变化。可用 `git revert <C144 提交>` 回退，保留旧偏好。
- 当前状态：双端编译与 26 类定向回归全部通过（Leanback 209/209、Mobile 207/207，0 失败 / 0 错误 / 0 跳过）；准备通过 `task_guard.sh finish` 完成原子提交与本地恢复标签，不推送。

## 设计依据与验收（2026-12-14）

- A 级：本地 `SubtitleSearchDialog.resolveSearchSources/onItemClick`、`SubtitleApi.search/detail/loadSubtitle/cancel`、`SubtitleServiceSetting.getReadyOptions`、`SubtitleArchive` 及配套测试，上游提交见 [C143](C143-upstream-sync-silent1566-merge.md)。沿用现有服务过滤、令牌继承、绑定请求代次与下载解压的边界。
- A 级：`SubtitleMatchService`、`SubtitlePlaybackSession`、`SubtitleRanker` 及自动挂载测试。现状保留两个开关体系，单独隐藏旧入口仍会访问旧源。直接移植来源的手动弹窗会失去自动匹配。采用共享设置和查询 API，保留本地自动匹配、语言与季集筛选、手选优先、历史和 AI 翻译。
- 继承[来源专题](C-TV-SUBTITLE-SEARCH-online-subtitle-search.md)已记录的 Android ZIP 规范、服务商接口、Jellyfin 对照和 IINA 限流反馈（2026-12-13，A/B 级）。本轮为应用内已有调用的合并，不改协议、下载策略或解码算法，外部基准与论文无法裁决两个本地入口的接线。避免启动期导入脚本和按来源重复扇出。
- 验收：双端仅保留字幕服务管理，自动与手动按同一开关和令牌查询。全部关闭时不请求，旧结果不能跨集挂载。离线验证下载、选择、配置迁移与启动顺序。

## 实施与验收记录（2026-12-14 CST）

- **核心改动**：
  1. **自动匹配接入上游 9 源服务**：新增 `UpstreamSubtitleServiceProvider`，将 `SubtitleProviderRegistry` 默认注册统一切至上游 `SubtitleServiceSetting` / `SubtitleApi` / `SubtitleArchive`（零 CPython 启动，单次查询独立执行避免重复扇出；自动解析 ASSRT 详情包与 ZIP 多文件并结合 `SubtitleRanker` 按季集/语言/格式优选；下载产物输出 `C.SELECTION_FLAG_FORCED` 与手动搜索一致；服务禁用后拦截查询与解析；中断/超时即时 `api.cancel()`）。
  2. **双端设置页与旧弹窗清理**：从 `SettingSubtitleActivity` / `SettingSubtitleFragment` 及其 XML 布局移除旧「字幕源（`subtitleAssrtToken`）」行，仅保留「自动匹配字幕」「首选语言」「字幕服务（9 源）」；删除无生产调用的 `SubtitleManualSearchDialog` 及 `SubtitleSettingsDialog` 旧源配置方法（保留 AI 翻译与实时字幕弹窗）和对应废弃测试；在 `SubtitleUiTest` 补齐双端设置布局防回流断言。
  3. **旧 ASSRT 密钥一次性无损迁移**：在 `SubtitleServiceSetting` 通过 `subtitle_service_legacy_assrt_migrated` 标记一次性读取旧 `subtitle_source_environment`（嵌套 `assrt.ASSRT_TOKEN` 或根 `ASSRT_TOKEN`）与 `subtitle_assrt_token`，仅在未配置上游密钥且未显式操作开关时迁入；保留旧偏好以便回退，用户清空或禁用后永不回填。
  4. **移除启动期 Python 预热与内置脚本**：从 `App.java` 移除 `warmSubtitleProviders()`，删除 `app/src/main/assets/subtitle_sources/builtin/` 下 4 个废弃脚本，并更新 `AppStartupWarmupSourceTest`、`StartupTraceWiringTest` 与 `CrashActivityIsolationTest`。
- **验证证据（主机 `JAVA_TOOL_OPTIONS=-Drobolectric.conscryptMode=OFF`）**：
  - 双端主代码与单测编译全部 `BUILD SUCCESSFUL`。
  - `testLeanbackArm64_v8aDebugUnitTest`：**26 类 209/209 通过（0 失败 / 0 错误 / 0 跳过）**。
  - `testMobileArm64_v8aDebugUnitTest`：**26 类 207/207 通过（0 失败 / 0 错误 / 0 跳过）**。
  - 新增回归覆盖：`UpstreamSubtitleServiceProviderTest`（4 项：默认注册、关闭禁请求、中英文双题+季集映射、ASSRT 详情+ZIP 多文件季集语言优选及中途禁用拦截）、`SubtitleServiceSettingTest` 新增 7 项旧 ASSRT 迁移/防回填边界测试、`SubtitleUiTest` 双端布局与控制器防回流测试。
  - `git diff --check` 退出码 0；未修改任何播放器内核、原生库或锁文件；离线契约闭环，未做真机联机实测或推送。
