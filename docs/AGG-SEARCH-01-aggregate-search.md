# AGG-SEARCH-01 聚合搜索设置与跨源同名合并功能设计及实现记录

## Recovery anchor
- **Objective**: 在 WebHTV 双端（TV / Mobile）新增统一「聚合搜索」设置弹窗（默认全站聚搜开关、同名结果跨源合并开关、参与搜索站点管理）及对应的默认搜索范围策略、跨源同名结果聚合算法、搜索结果页快捷切换开关，以及多源合并卡片点击选源播放链路。
- **Acceptance criteria**:
  1. `Setting` 持久化 `search_aggregate`（默认 `true`）与 `search_aggregate_merge`（默认 `false`），与现有版本默认行为 100% 兼容。
  2. TV (`SettingPersonalActivity`) 与 Mobile (`SettingPersonalFragment`) 的「个性设置」中均提供「聚合搜索」入口行，展示当前双开关摘要，点击打开统一 `AggregateSearchDialog`（控制默认全站搜索、同名结果合并，并可直达现有 `SiteDialog.create().search()` 管理参与搜索站点及实时刷新可搜站数）。
  3. TV (`SearchActivity`) 与 Mobile (`SearchFragment`) 在未显式指定 `siteKey` 时遵循 `SearchScopePolicy`：全站聚搜开启默认「全部」；关闭且当前首页站可搜时默认「当前站」（不可搜时安全回退「全部」），且仍可在搜索页临时切换范围。
  4. TV (`CollectActivity`) 与 Mobile (`CollectFragment`) 在多站搜索的「全部」视角支持跨源同名合并（繁简/全半角/别名括号/画质语种后缀归一化、保留季数/版本与年份区分、单年份与缺年份自动归并、同源重复去重、择优封面与备注、角标显示「N个源」），并提供结果页「聚合/已聚合」快捷切换；单站视角保持原始列表与翻页。
  5. 点击单源/文件夹卡片直达原播放/目录逻辑；点击多源合并卡片弹出 `AggregateSourceDialog` 展示全部来源（按动态健康度或固定配置顺序排序），支持流式结果到达时实时更新，选中后完整复用既有历史续播/文件夹/详情播放链路。
  6. 双端编译及新增与既有搜索/设置相关单元测试全部通过。
- **Plan status**: 已完成实现与双端定向编译/单测验收，准备原子提交与恢复 tag。
- **Current files / symbols**: `Setting`, `SearchScopePolicy`, `SearchResultAggregator`, `AggregateSearchDialog`, `AggregateSourceDialog`, `SettingPersonalActivity/Fragment`, `SearchActivity/Fragment`, `CollectActivity/Fragment`, `leanback SearchAdapter`。
- **Completed actions**: 已完成开源先例调研、需求澄清、核心设置/策略/聚合算法、双端共享设置与选源弹窗、TV 与 Mobile 双端接入、3 套新增单元测试及双端定向回归验收。
- **Unverified worktree edits**: 无（仅本次文档收尾更新）。
- **Unresolved risks**: 本次为 JVM 单元测试 + 双端编译验收，未做真机截图实拍；另有两项与本次改动无关的基线问题已记录（`SearchFieldFocusStateTest` 在本机缺 `conscrypt_jni`；`TmdbDetailActivityLayoutTest` 存在基线 8 项失败）。
- **Next action**: 执行 `task_guard.sh finish` 完成原子提交并生成本地恢复 tag。

## 一、开源先例调研与设计依据

| 来源 | 链接 / 路径 | 访问日期 | 证据等级 | 关键机制 | WebHTV 适用性与决策影响 |
|---|---|---|---|---|---|
| MoonTV (`search/page.tsx`) | `https://raw.githubusercontent.com/huaduokantu/moontv-v0/main/src/app/search/page.tsx` | 2026-12-13 | 一手源码 | 环境变量 `NEXT_PUBLIC_AGGREGATE_SEARCH_RESULT` 控制默认聚合态；结果页提供「聚合」开关；按 `title + year` 聚合为 `AggregateCard` | 借鉴设置默认态 + 结果页快捷切换；改进其 `year || 'unknown'` 导致有年份与缺年份站源无法合并的缺陷，采用两级年份兼容归并 |
| TVBox Desktop (`hgtuj5688/tvbox-desktop`) | `https://github.com/hgtuj5688/tvbox-desktop` | 2026-12-13 | 一手仓库文档 | `mergeResults()` 归一化片名、去别名括号但保留分季/特别篇信息、卡片标「N 个源」、择优封面/备注 | 借鉴括号分季保留与择优代表项规则；针对同站不同清晰度/语种条目，保留不同 `vodId` 条目供弹窗选择，避免静默丢失粤语/高码率版本 |
| TVBox-Suite / TVBoxOSC 聚搜 | `https://github.com/zhiyuan411/TVBox-Suite` | 2026-12-13 | 一手仓库文档 | 设置中独立提供「聚搜」总开关区分单站与多源搜索，并配套管理搜索源 | WebHTV 已自带流式多源 `CollectActivity/CollectFragment`，将此能力自然映射为「默认全站聚合搜索」开关 + 直达 `SiteDialog.search()` |
| TvHub / LibreTV / KVideo | `https://github.com/wu529778790/TvHub`, `https://github.com/KuekHaoYang/KVideo` | 2026-12-13 | 一手仓库文档 | 同名同年份合并单卡、先到先渲染不乱跳、点击选源/多线路 | 借鉴首到稳定顺序、避免流式重排抖动，并通过 `SearchAdapter.syncSource` / `BaseDiffAdapter` 保持 TV 焦点与滚动位置稳定 |
| WebHTV 现有实现 | `app/src/main/java/com/fongmi/android/tv/utils/SearchResultFilter.java`, `CollectActivity.java`, `CollectFragment.java`, `SiteHealthDialog.java` | 2026-12-13 | 本地源码 | 已有繁简转换 `Trans.t2s`、季数正则、`SiteHealthStore.compareVods`、共享弹窗风格与主题 token | 复用既有繁简/季数语义与 `SiteHealthDialog` 视觉/焦点规范，双端共用核心逻辑与弹窗 |

## 二、方案对比与最终决策

1. **不变更（No change）**：搜索页每次打开硬编码默认「全部」，「全部」中 20+ 站源返回同一部影片时平铺重复卡片，无法按需切换默认单站或跨源合并。
2. **仅照搬单一路线（仅 TVBoxOSC 聚搜开关 或 仅 MoonTV 同名合并）**：无法覆盖「搜谁（检索范围）」与「怎么展示（结果合并）」两个正交需求。
3. **WebHTV 适配方案（采用）**：
   - 在「个性设置」新增 1 行「聚合搜索」，打开统一 `AggregateSearchDialog`（默认全站聚搜开关 + 同名结果合并开关 + 管理参与搜索站点）。
   - 默认态保持 `search_aggregate = true`、`search_aggregate_merge = false`，保证升级零回归、既有行为与契约测试全部保持。
   - 搜索结果页顶栏（TV）与 Toolbar（Mobile）提供「聚合 / 已聚合」快捷切换；多源合并卡片点击弹出 `AggregateSourceDialog` 选源后复用原有播放/续播/文件夹入口。

## 三、验证与回滚
- **验证结果（2026-12-13）**：
  - `leanbackArm64_v8aDebug` 编译 + 10 个测试类 **85/85 通过**（0 失败，含 `SearchResultAggregatorTest:7`、`SearchScopePolicyTest:4`、`AggregateSearchWiringTest:3`、`SearchResultFilterTest:14`、`SearchPageStateTest:8`、`SearchSourceVisibilityTest:4`、`SearchResultDownFocusTest:4`、`TvSearchSurfaceContractTest:4`、`TvSettingsHierarchyTest:4`、`GlobalHistoryResumeSourceTest:33`）。
  - `mobileArm64_v8aDebug` 编译 + 6 个测试类 **66/66 通过**（0 失败，含 `SearchResultAggregatorTest:7`、`SearchScopePolicyTest:4`、`AggregateSearchWiringTest:3`、`SearchResultLayoutTest:15`、`SearchScopePopupLayoutTest:4`、`GlobalHistoryResumeSourceTest:33`）。
  - `git diff --check` 通过，无空白字符违规。
  - 顺带记录的无关基线项（均未触及对应文件）：`SearchFieldFocusStateTest` 因宿主机 Robolectric 缺少 `conscrypt_jni` 失败；`TmdbDetailActivityLayoutTest` 中 8 项基线断言失败（190/198 通过，且与 `CollectActivity` 相关的全部断言通过）。
- **5555 模拟器真机实测验证（2026-12-13，`192.168.50.3:5555`，`mobileArm64_v8aDebug`）**：
  - 实测捕获并修复 1 处真实触屏缺陷：`adapter_aggregate_source.xml` 静态声明 `focusableInTouchMode="true"` 导致手机端弹窗列表首次点击仅获焦不触发 `onClick`；已对齐仓库 `4a9b8f6ad` 约定改为 `clickable="true"` + `setFocusableInTouchMode(!Util.isMobile())`，并补充 `AggregateSearchWiringTest` 源码守卫。
  - 修复重装后完成全链路实测：设置页「聚合搜索」入口与摘要 (`全站 · 平铺` / `全站 · 合并同名`)、`AggregateSearchDialog` 双开关与「管理参与搜索站点 (226/238)」跳转 `SiteDialog`、`search_aggregate=false` 时搜索页默认「当前站」且单站结果自动隐藏合并按钮、`search_aggregate=true` 时默认「全部」、226 站并发搜索《云秀行》合并为 `15个源` 卡片、`已聚合`↔`聚合` 一键平铺/合并切换、`AggregateSourceDialog` 展示全部 15 个来源，以及手机端首次单击 `热播[采][广]` 立即进入 `TmdbDetailActivity`（零崩溃）。
- **样式美化与底部裁切修复（AGG-SEARCH-03，2026-12-13，5555 真机 Before/After 截图复验）**：
  - **站点栏芯片底部截断根因与修复**：`CollectFragment` 顶栏横向站点行 `SOURCE_ROW_HEIGHT_DP = 56dp` 扣去底部 8dp 内边距后剩 48dp，原 `adapter_collect.xml` 叠加 8dp 外边距（16dp）与 8dp 内边距（16dp），留给 14sp 文字的绘制区仅 16dp，导致 `全部`、`Emby[4K]`、`热播[采][广]`、`潮流APP[采][广]` 底部被裁。现改为对齐首页的胶囊形 `@drawable/shape_item_round`、`4dp` 外边距、`6dp/14dp` 内边距、`minHeight=36dp` 与 `includeFontPadding=false`，并平衡容器上下 4dp 内边距；实测芯片高 63px（36dp），文字上下留白充足、零截断。
  - **聚合搜索弹窗与选源弹窗苹果设计规范美化**：`AggregateSearchDialog` 改用内嵌白底分组卡片（`shape_aggregate_group_card` + 1dp 分隔线）、`checkable=true` 配合 `@color/dialog_toggle_button_bg`/`text` 呈现鲜明开关状态（启用=主色蓝底白字 6.39:1 / 禁用=浅灰底深字），站点管理升级为「左标题 + 右侧计数与 `›` 箭头」的导航披露行，底部操作按钮统一 44dp 胶囊；`AggregateSourceDialog` 去重行内重复片名、将站名提升为首行粗体、备注/差异片名次级排布并增加右侧 `›` 与列表纵向渐隐；双端 `SearchAdapter` 对多源角标加粗。
  - **验收**：`leanbackArm64_v8aDebug`（`AggregateSearchWiringTest`、`ThemeBaseWiringTest`、`SearchResultDownFocusTest`）与 `mobileArm64_v8aDebug`（`AggregateSearchWiringTest`、`ThemeBaseWiringTest`、`SearchResultLayoutTest`、`SearchScopePopupLayoutTest`）全绿通过，5555 模拟器安装实测三张 After 截图确认无截断、对比度与层级达标。
- **回滚**：通过本次 `task_guard` 生成的原子提交与 `recovery/AGG-SEARCH-01/*` 恢复 tag 可一键 `git revert` 回滚，且两个新增偏好键默认值与旧行为完全一致，无数据库 schema 变更。
