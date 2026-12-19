# C-TV-CALENDAR-MULTI-SOURCE：追更日历多源扩展（TMDB 追剧 + Bangumi 每日放送 + Trakt 排期）

## Recovery anchor

- **目标**：在完整保留 WebHTV 既有 `FollowingCalendarPolicy` / `FollowingCalendarRepository` / `FollowingCalendarViewModel` / `FollowingCalendarActivity` 对本地追更（TMDB 季集排期）的只读投影与全部既有单测契约的前提下，扩展支持 **Bangumi 每日放送（`api.kazumi.fyi` 镜像 + `next.bgm.tv` / `api.bgm.tv` 官方回退）** 与 **Trakt 公共剧集排期（`api.trakt.tv/calendars/all/shows`，可选用户配置 Client ID）**，并在 `FollowingCalendarActivity` 顶栏提供数据源切换与筛选（全部 / 追更 / Bangumi / Trakt）及点击跳转站源搜索。
- **分支 / 基线**：`dev1` @ `aa8516b6c0564918bfc771337ab99d8f8e207e9f`
- **参考来源**：`wobuhui666/TV` @ `e780dc9507b38fd58929d4cbe40cf28d5ad2252b`（`calendar/BangumiCalendarApi.kt`、`BangumiNetwork.kt`、`TraktCalendarApi.kt`、`CalendarQuery.kt`）
- **当前状态**：已完成编码、定向单测（32 例全绿）与 Leanback 编译验证，准备原子提交与本地 recovery tag。
- **回滚锚点**：`aa8516b6c0564918bfc771337ab99d8f8e207e9f`
- **验证结果**：
  - `bash gradlew :app:testMobileArm64_v8aDebugUnitTest --tests 'com.fongmi.android.tv.following.BangumiCalendarClientTest' --tests 'com.fongmi.android.tv.following.TraktCalendarClientTest' --tests 'com.fongmi.android.tv.following.FollowingCalendarPolicyTest' --tests 'com.fongmi.android.tv.following.FollowingCalendarRepositoryTest' --tests 'com.fongmi.android.tv.following.FollowingCalendarActivityTest' :app:compileLeanbackArm64_v8aDebugJavaWithJavac`：BUILD SUCCESSFUL；32 tests passed (0 failed, 0 skipped)。
- **下一步**：已完成 `C-TV-CALENDAR-PERSISTENCE-DETAILS` 补强：
  1. 定位模拟器「我的追更刚进来有数据随后消失」原因：本地追更剧集已播日期为 11/20、11/29，不在当前周（11/30–12/6），加载中显示本地占位记录，排期回来后投影为空；新增 `FollowingCalendarViewModel.nearestScheduledDay`，空周/空月提示展示最近排期日期并支持点击直接跳转。
  2. 为 TMDB / Bangumi / Trakt / 我的追更补齐响应内已有字段（`originalTitle` / `overview` / `year`），零额外请求支持列表项长按弹出详情弹窗（保留「续播 / 详情」或「站内搜索」动作）。
  3. 修复加载中切源被防抖吞掉与 `selectToday()` 未刷新跨周发现数据的竞态，并补充 `button.setSelected(selected)` 供无障碍与自动化校验。
  4. 36 例单元测试全过，Leanback 编译与 Mobile APK 打包安装通过，并在 `192.168.50.3:5555` 验证最近排期跳转、长按详情弹窗及切源重启持久化。
- **`C-TV-CALENDAR-LOADING-FLICKER` 修复**：
  - 根因：`FollowingCalendarPolicy.project` 将 `LocalReason.LOADING`（排期尚未返回）也放入 `localRecords`，导致刚进页面或点击刷新时先显示“本地记录”卡片，等排期返回后不在当前周的剧目（如《两京十五日》）又突然消失。手动刷新（`refresh=true`）本身已绕过缓存，无需缩短 `SEASON_CACHE_TTL`。
  - 修复：在 `FollowingCalendarPolicy.project` 中跳过 `reason == LocalReason.LOADING` 的本地占位卡片，加载中仅展示进度条与 `排期加载中 X/Y 季`，排期就绪后仅展示真实命中当前周/月的剧集。
  - 验证：新增 3 个 TDD 回归用例（`FollowingCalendarPolicyTest` 2 例 + `FollowingCalendarActivityTest` 1 例），39 例单元测试全过（0 失败，0 跳过），Leanback 编译与 Mobile APK 打包通过，已安装到 `192.168.50.3:5555` 并截图验证刷新加载期间不再闪现“本地记录”卡片。

---

## 1. 现状与窄适配设计

1. **WebHTV 现状**：
   - `FollowingCalendarRepository` 仅读取本地 `FollowingStore.list()` 中有 `tmdbId` 的剧集，通过 `TmdbService::seasonForCalendar` 拉取排期并投影到周/月网格。
   - 缺点：仅覆盖本地已添加追更的 TMDB 剧集，无法发现当前季度新番放送表（Bangumi）或欧美剧集公共排期（Trakt）；且没有配置 TMDB 或未加追更时日历为空。
2. **窄适配设计（不改 Room Schema、不引入 Compose/Kotlin）**：
   - **数据结构兼容**：
     - 在 `FollowingCalendarPolicy` 新增 `CalendarSource` 枚举（`ALL`, `FOLLOWING`, `BANGUMI`, `TRAKT`）及 `Provider` 枚举（`TMDB`, `BANGUMI`, `TRAKT`）。
     - `Entry` 保留既有 5 参/内部构造与全部字段，新增 `provider`、`weekly`（Bangumi 为周更放送索引，不伪造集号）与 `searchKeyword` / `remoteUrl` 元数据（供无 `identityKey` 的发现条目点击搜索或查看）。
     - `CalendarProjection` 保持 `days` / `undated` / `localRecords` / `warnings` 不变，外部公共排期条目按 `date` 并入 `days`（当同一剧集同时存在于本地追更与外部源且同日有排期时，优先保留本地追更的精确季集进度，不重复刷屏）。
   - **两个纯 Java 网络/解析客户端**：
     - `BangumiCalendarClient`：复用 `wobuhui666/TV` 的多路由策略（`https://api.kazumi.fyi/p1/calendar` -> `https://next.bgm.tv/p1/calendar` -> `https://api.bgm.tv/calendar`），使用 `ZoneId.of("Asia/Shanghai")` 判定当前自然周，过滤 `type == 2` 且非 `nsfw` 作品，严格校验证书与封面域名（`lain.bgm.tv` / `lain.bangumi.tv` 自动升级 HTTPS）。
     - `TraktCalendarClient`：查询 `https://api.trakt.tv/calendars/all/shows/{date-1}/2?extended=full`，将带显式时区偏移的 `first_aired` 换算到 `Asia/Shanghai` 自然日，按作品聚合当日剧集；使用用户在 `Setting` 中配置的 Trakt Client ID（未配置时不发请求并在 `Trakt` 源下给出清晰提示，不在仓库硬编码任何私钥）。
   - **交互与点击行为**：
     - `FollowingCalendarActivity`（mobile / mobile-land / leanback 三套布局同步）顶栏增加数据源切换按钮（`追更` / `Bangumi` / `Trakt` / `全部`），记住上次选择；选择 `Trakt` 且未配置 Client ID 时提供“设置 Client ID”弹窗入口。
     - 点击本地追更条目仍走原有 `onEntryIdentity`（续播或打开 `TmdbDetailActivity`）；点击 Bangumi / Trakt 公共发现条目直接跳转应用内聚合搜索（`SearchActivity` / `CollectActivity` 现有入口，安全兜底）找片播放。
