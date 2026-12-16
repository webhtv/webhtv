# C-TV-VOD-CATALOG — 点播目录筛选、显式选集、相对封面、简介裁剪与首页刷新

## Recovery anchor

- 目标与验收标准：在 `Silent1566` 上窄适配合入 FongMi/TV 点播与目录增强批次（`vod_play_id` 爬虫列表显式选集、目录内筛选与导航状态保持、按站点请求刷新首页分类与分页清理、XML/JSON 采集源相对路径海报按最终请求地址自动补全并保留图片请求头、以及影片简介首尾空白清理）；不修改 Media3/MPV/FFmpeg 依赖、锁文件、原生二进制或 Room schema，保留 WebHTV 既有 WebHome、E-SP14 预载、播放临时封面与历史分离、播放结果详情回填、双端 `wallPic`/预览及电视端分类定位/下键聚焦内容契约。
- 基线：`Silent1566@19e651dca42ef8a9fd5fcc5cce953efb3e798f24`；保护既有脏路径 `app/.cxx/`（35 项）。
- 上游对照冻结：`https://github.com/FongMi/TV`，`fongmi@e31a664b0fe55dcce2a60de711247c4599d6168d`（v5.9.3，2026-12-10），访问日期 2026-12-14。
- 守卫会话：`C-TV-VOD-CATALOG`（mode=`upstream`）。
- 当前阶段：点播功能及 5561 发现的媒体通知封面问题已修复。电视 115 项、手机 118 项定向测试通过，5561 通知图片复测 2 项通过，详见 Checkpoint 2。
- 回滚基线：`19e651dca42ef8a9fd5fcc5cce953efb3e798f24`。本任务按 `C-TV-VOD-CATALOG` 整体回退，无数据库迁移。
- 下一步：由 `task_guard.sh finish` 生成本地提交和 `recovery/C-TV-VOD-CATALOG/` 恢复标签。外部 Git 工作树元数据目录需要写权限；以守卫实际回执为准，不推送。

## 上游来源提交台账（完整 40 位 ID）

| 上游完整 commit ID | 提交标题 | 处置与采纳范围 |
| --- | --- | --- |
| `2d0cfc700fe2867c10ea188a4a36e62b9f9406ca` | Support explicit episode selection from crawler lists | 窄适配 — 采纳 `Vod.vodPlayId`、`Flag.findByName`、共享 `VodPlaybackController.resolveExplicitEpisode`/`matchesHistoryEpisode`、三语 `error_episode_not_found` 及双端 `VideoActivity`/列表入口；保留 WebHTV 双端 `VideoActivity` 架构、`wallPic`/预览与 E-SP14；不含 `website/` 文档 |
| `d5699909b61ff63f3aacfeaa5e7f53ae2a4b8cd9` | Refresh crawler home categories on request | 窄适配 — 采纳 `RefreshEvent.HomeContent`/`HomeContentLoaded`、`Action` `/action?do=refresh&type=home&siteKey=...` 返回 `"home"`、`SiteViewModel.refreshHomeContent` 静默刷新与失败保护、`CategoryPagerAdapter.clearPages`、双端 Activity 级 `action` 观察与首页/分类页刷新；保留本地 WebHome、`Action` 既有分支、`VodActivity` 初始位置与下键聚焦、`VodFragment` `typeMore`；不引入未合入的 `WebActivity.handleAction` |
| `0c12562ba9084b4631a3b20f9b7e7a4d07ce896f` | Fix folder filtering and preserve navigation state | 直接适配 — 采纳 Leanback `Cache.contains` + 子目录回退根分类筛选 + `new HashMap<>(extend)` 防御拷贝；Mobile `FolderFragment.getExtend` 停止原地修改共享 `Filter` + `getFilters()` 按当前子页 `mExtends` 复制筛选状态 + `VodFragment.onFilter` 读取当前子页筛选 |
| `227aa75fba1be98df4eb62de7240259d87b5a87a` | Resolve relative VOD cover URLs | 窄适配 — 在 `SiteApi` 为 type 0/1 XML/JSON 采集源的 `homeContent`/`categoryContent`/`detailContent`/`searchContent`/`fetchPic` 统一按 `response.request().url()` 解析相对/协议相对海报并保留 `@Headers`/`@Cookie`/`@Referer`/`@User-Agent` 后缀；保留 E-SP14 与 `WebHomeInlineVodStore` |
| `ec07d4cd34041407c860b8771829fd37be65dee6` | Trim leading and trailing whitespace in VOD descriptions | 直接适配 — `Util.clean` 对纯文本执行 `.trim()`，HTML 分支去除多余 `substring()` 改用 `sb.toString().trim()` 并安全处理空输入 |
| `2e6916baf80e1d005324b4a0c5e0eb9d27dae582` | Fix category filters after folder navigation | 已取代（忽略）— 早期强制清空目录返回栈方案已被 `0c12562ba9084b4631a3b20f9b7e7a4d07ce896f` 撤回并替换为保留导航栈的方案 |
| `27f07e2a9a93c7664af29ef0336a7fa42d495b37` | Fix filter scroll | 已覆盖（忽略）— 本地 `app/src/mobile/res/layout/dialog_filter.xml` 已使用 `androidx.recyclerview.widget.RecyclerView` 且无 `nestedScrollingEnabled="false"` |

## 最佳实践设计研究与方案对比（2026-12-14）

### 1. 证据来源与核验

- **A 级 — 上游精确补丁与最终树**：完整读取 5 条核心提交及 `2e6916baf8`、`27f07e2a9a`、`506e7cb8c3` 的真实 Git patch，并核验 `FongMi/TV@e31a664b0fe55dcce2a60de711247c4599d6168d` 最终树中的 `SiteApi.java`、`Notify.java`、`Result.java` 及 `website/app/spider/page.tsx` 的 `vod_play_id` 协议规范。
- **A 级 — 本地源码审计**：逐行核查 `SiteApi.java`、`SiteViewModel.java`、`Action.java`、`RefreshEvent.java`、`Vod.java`、`Flag.java`、`Episode.java`、`History.java`、`Util.java`、`VodPlaybackController.java`、`Trans.java`、Leanback `Cache`/`FolderFragment`/`TypeFragment`/`VodActivity`/`HomeActivity`/`CollectActivity`/`CollectFragment`/`VideoActivity`，以及 Mobile `FolderFragment`/`TypeFragment`/`VodFragment`/`TypeAdapter`/`FolderActivity`/`HomeActivity`/`CollectFragment`/`VideoActivity`。发现 4 处必须适配的本地差异：① Leanback `HomeActivity:608` 通过 4 参 `VodActivity.start(this, key, result, position)` 启动首页分类页，需新增 `startHome` 标记 `home=true`；② Leanback `HomeActivity` 具备自动展开首分类 `loadingHomeCategory` 与 WebHome，按站刷新须重置该标志并避让 WebHome；③ 双端 `CollectActivity`/`CollectFragment` 传递 `getPic()` 兜底与 `getWallPic()`，显式选集入口须保留；④ WebHTV 未合入 `WebActivity.handleAction`，Activity 级 `getAction()` 观察统一继续使用 `Notify.show(result.getMsg())`。
- **A 级 — 官方标准与框架源码**：
  - IETF RFC 3986 §3.1 & §5.2（`https://www.rfc-editor.org/rfc/rfc3986#section-5.2`，访问 2026-12-14）：URI scheme 语法为 `ALPHA *( ALPHA / DIGIT / "+" / "-" / "." )`，与 `[a-zA-Z][a-zA-Z0-9+.-]*:` 一致，可准确区分绝对 URI（`http:`/`https:`/`data:`/`file:`）与相对/协议相对引用。
  - OkHttp 4.12.0 `HttpUrl.kt`（`https://raw.githubusercontent.com/square/okhttp/parent-4.12.0/okhttp/src/main/kotlin/okhttp3/HttpUrl.kt`，访问 2026-12-14）：`HttpUrl.resolve(link)` 遵循 RFC 3986 解析相对路径与 `//host/path`，非法输入返回 `null` 不抛异常；结合 `response.request().url()` 可自然拿到重定向链最终地址。
  - AndroidX `FragmentStatePagerAdapter.java`（`https://raw.githubusercontent.com/androidx/androidx/androidx-main/fragment/fragment/src/main/java/androidx/fragment/app/FragmentStatePagerAdapter.java`，访问 2026-12-14）：父类在 `destroyItem` 中移除 Fragment；当子类为保活将 `destroyItem` 覆写为空操作时，直接替换 `ViewPager` adapter 会导致旧 `FolderFragment` 残留于 `FragmentManager`，必须通过 `CategoryPagerAdapter.clearPages(pager)` 显式清理。
- **B 级 — 维护者讨论与上游回退检查**：通过 `/tmp/fongmi-tv-ref` 完整日志检索确认 `2e6916baf8` 到 `0c12562ba9` 的演进（从强清返回栈修正为保留导航栈与筛选状态），且 5 条目标提交在 `e31a664b0fe55dcce2a60de711247c4599d6168d` 前无 revert；上游 #815 记录了 XML/JSON 相对封面在真实源上的复现。
- **不适用项说明**：性能论文/benchmark 不适用——本次为应用层导航状态、URI 解析、文本修剪与事件刷新，无新编解码/调度算法或包体/ABI 变更。

### 2. 方案对比与 WebHTV 适配决策

| 维度 | 不改（维持现状） | 照搬上游原样 | WebHTV 窄适配（采纳） |
| --- | --- | --- | --- |
| 显式选集 `vod_play_id` | 列表项无法指定集数，永远走历史/首集 | 需整体替换双端 `VideoActivity` 为上游 `VodPlaybackHost`/`VodHistoryPolicy` 体系，冲击 E-SP14/音频队列/封面预览 | 扩展 `Vod`/`Flag` 与薄 `VodPlaybackController` 纯 Java 匹配/历史判定辅助；双端 `VideoActivity` 与全列表入口保留 `wallPic`/预览/E-SP14，未命中显示 `error_episode_not_found` 且不回退首集或切源 |
| 目录筛选与导航保持 | 进入子目录后筛选失败或污染父级 `mExtends` 与共享 `Class` 筛选选中态 | 与本地基本一致，但 Mobile `VodFragment` 需兼顾 WebHome 与空页防护 | 直接采纳 `0c12562ba9` 状态保持设计（`new HashMap<>(extend)` + 按子页 `mExtends` 生成筛选拷贝 + Leanback `Cache.contains` 回退父分类筛选），并补齐空指针/空页守卫 |
| 按站刷新首页分类 | `/action?do=refresh&type=home` 仅粗粒度刷新且 `VodActivity` 不更新；替换 ViewPager 泄漏旧 `FolderFragment`；失败覆盖现有内容 | 丢弃本地 WebHome、`Action` 既有 `vod`/`apk` 分支、Leanback 初始位置 `position`/下键聚焦内容、`HomeActivity` 自动首分类及 `VodFragment` `typeMore`，且引入不存在的 `WebActivity.handleAction` | 新增 `CategoryPagerAdapter`、`RefreshEvent.HomeContent`/`HomeContentLoaded` 与 `SiteViewModel.refreshHomeContent`（含 `loadingHome` 失败保护）；保留全部本地扩展，`HomeActivity` 启动分类页传 `home=true`，Activity 级 `action` 观察沿用 `Notify.show` |
| 相对路径海报与简介裁剪 | 采集源 `/upload/...` 或 `//cdn/...` 海报无法加载；简介首尾留白 | `SiteApi` 上游结构无 E-SP14 与 `WebHomeInlineVodStore` | 仅在 `SiteApi` type 0/1 请求链接入 `readResult`/`callResult`/`parseResult`/`resolvePic`，不动 E-SP14/Spider/InlineVodStore；同步更新 `Util.clean` |

## 验收标准与回滚

- **验收标准**：
  1. `vod_play_id` 支持 JSON/Parcel/`isSameContent`，先精确匹配所有线路原始 `url`（历史线路优先，其余按详情顺序），再按 `Trans.s2t` + `Flag.findByName` 匹配；命中后仅生效一次、覆盖目录 `mark`、同 ID 保留进度/换 ID 清除进度；详情空/线路空/未命中时提示 `error_episode_not_found`，不播首集也不自动切源；`onNewIntent` 同影片带 `playId` 可重入。
  2. 目录内筛选不清空子目录返回栈，不污染父级 `mExtends` 或共享 `Class` 筛选选中态；Leanback 子目录缺失独立缓存时回退根分类筛选；Mobile 弹窗展示当前子目录实际选中状态。
  3. `/action?do=refresh&type=home&siteKey=...` 返回 `"home"` 并按站精准触发刷新；静默刷新成功时更新首页与打开中的首页 `VodActivity` 并通过 `CategoryPagerAdapter.clearPages` 清理旧页与 `FilterDialog`；静默刷新失败或返回非零 `code` 时不清空现有内容；跨页销毁时 Activity 级 `action` 回调不丢失；WebHome 站点不受原生刷新破坏。
  4. type 0/1 采集源在首页/分类/详情/搜索/`fetchPic` 全部按最终响应 URL 补全相对/协议相对封面并保留 `@Headers`/`@Cookie`/`@Referer`/`@User-Agent`，绝对 URI 与 type 3/4 保持不变；`Util.clean` 裁剪纯文本与 HTML 首尾空白。
  5. Leanback 与 Mobile ARM64 Debug 编译通过，全部新增定向测试与既有播放详情/封面/队列/上传回归通过。
- **回滚路径**：本次改动在单个 `task_guard.sh` 原子提交内完成并附带 `recovery/C-TV-VOD-CATALOG/<timestamp>` 恢复标签，可直接 `git revert <commit>` 单步回退，零数据库迁移、零依赖变更。

## 独立复审与整改记录

- 独立只读代码复审（`vod-reviewer`，Standards + Spec 双轴）发现 2 项高危、3 项中危及测试资源清理问题，已全部整改并补充回归用例：
  1. **高 — 显式选集未命中后触发 `RefreshEvent.Type.PLAYER` / `onRefresh()` 回退播放第 0 集**：双端 `VideoActivity.onRefresh(boolean)` 入口新增 `!getPlayId().isEmpty()` 守卫，直接维持 `error_episode_not_found` 并拦截播放派发，直至用户手动选集/换线或重新加载；并在 `onNewIntent`/`getDetail`/`showMissingEpisodeError` 及空适配器早退路径重置 `mPendingExplicitEpisodeHistoryMatch`，杜绝状态泄漏。
  2. **高 — 畸形 HTTP 200 HTML 或 5xx 首页响应被解析为空 `code=0` 覆盖现有首页**：`SiteApi.homeContent` 对 type 0/1/2/4 增加 `requireHomeBody` 与 `parseStrictHomeResult`（校验 HTTP 2xx、非空载荷、XML `<rss>` 根节点与 JSON 反序列化非空），确保合法空数据（`{}` / `<rss><list/></rss>`）通过而 5xx/HTML 故障页抛异常交由 `SiteViewModel` 静默保护现有首页；同步保护 `fetchPic` 在非 2xx 时保留已有列表。
  3. **中 — 电视端 `loadingHomeCategory` 自动首分类与按站刷新共用 `TaskType.RESULT` 竞态**：`SiteViewModel.categoryContent` 启用 `callbackExecutor` 主线程代次守卫交付（消除迟到分类结果在 `loadingHomeCategory=false` 后误清空首页分类），电视端 `HomeActivity.onHomeContent` 在 `loadingHomeCategory` 为真时先清 `"progress"` 再刷新，避免静默失败时进度条常驻。
  4. **中 — 显式选集失败后同片无 `playId` 重开被 `onNewIntent` 跳过**：双端 `VideoActivity.onNewIntent` 将同站同片跳过条件收紧为同时要求 `getPlayId().isEmpty()`，普通重复打开仍保持 no-op，前次未解决 `playId` 存在时则清空旧 `playId`/`mark` 并正常重开。
  5. **中 — `Util.clean` 纯文本路径未处理首尾 U+00A0 / U+3000**：与 HTML 分支统一将 `\u00A0`、`\u3000` 规范为空格再 `trim()`。
  6. **低与规范 — 测试清理、真实方法提取与忽略目录追踪**：为双端动态编译测试补齐 `URLClassLoader.close()` 与临时目录递归清理；提取真实 `onRefresh(boolean)` 与 Mobile `onItemClick(Episode)` 覆盖全屏跳过与 `duration` 清零；提交前显式 `git add -f` 纳入位于 `.gitignore` 下 `docs/` 的唯一任务文档。

## Checkpoint 1：2026-12-14 双端编译、定向单测与独立复审整改验收完成

- **红-绿复审验证**：新增 `SiteApiRelativeCoverTest.homeContentRejectsHttpErrorsAndMalformedBodiesWhileAcceptingValidEmpty` 首次执行暴露了 SimpleXML `strict=false` 接受 `<html>` 根节点的真实缺陷（红灯），改用 `NodeBuilder.read` 校验 `<rss>` 根节点后立即转绿。
- **双端编译与 11 类定向单测（离线 Gradle 9.5.1 / JDK 21 / ARM64）**：
  - `:app:compileLeanbackArm64_v8aDebugJavaWithJavac` 与 `:app:testLeanbackArm64_v8aDebugUnitTest`：**110/110 全部通过（0 失败 / 0 错误 / 0 跳过）**。
    - 分项：`VodExplicitEpisodeTest`(9)、`SiteApiRelativeCoverTest`(9)、`HomeRefreshContractTest`(11)、`VodExplicitEpisodeLeanbackTest`(6)、`VodDirectoryHomeRefreshLeanbackTest`(3)、`VodPlaybackControllerTest`(12)、`FlagMergeEpisodesTest`(8)、`VodArtworkStateTest`(12)、`SubtitleUploadTest`(1)、`VideoPlaybackDetailsTest`(24)、`VideoArtworkTest`(15)。
  - `:app:compileMobileArm64_v8aDebugJavaWithJavac` 与 `:app:testMobileArm64_v8aDebugUnitTest`：**113/113 全部通过（0 失败 / 0 错误 / 0 跳过）**。
    - 分项：`VodExplicitEpisodeTest`(9)、`SiteApiRelativeCoverTest`(9)、`HomeRefreshContractTest`(11)、`VodExplicitEpisodeMobileTest`(5)、`VodDirectoryHomeRefreshMobileTest`(3)、`VodPlaybackControllerTest`(12)、`FlagMergeEpisodesTest`(8)、`VodArtworkStateTest`(12)、`SubtitleUploadTest`(1)、`VideoPlaybackDetailsTest`(19)、`VideoArtworkTest`(24)。
- **保护与边界核验**：`app/.cxx/`（35 项既有未跟踪路径）、原生库、Room schema 及 Media3/MPV 锁文件零改动。
- **已知未测范围**：本次为离线 JVM/Robolectric + MockWebServer 验收，未在真机/模拟器运行 TV 遥控焦点遍历、真实 CMS/爬虫公网源封面加载或 WebHome 实机交互。

## Checkpoint 2：2026-12-14 5561 设备验证与通知封面修复

- 设备：5561，Android 9，Leanback ARM64 Debug，独立包 `com.fongmi.android.tv.vodcatalog5561`，本机合成视频和可控 HTTP 源。修复前 8 个场景通过：指定 ID、按集名选集、未指定集、缺集后手选、子目录筛选返回、按站刷新、同 ID 续播及异 ID 重置。首次冷启动超时，后续按控件出现在屏幕上、服务端收到请求和播放器出帧分别判定。
- 另行复现：应用内图片由 `ImgUtil.getUrl` 解析附加请求头，媒体通知与系统会话却把 `@Referer=https://vod.test/` 当成路径的一部分，绝对与相对地址均返回 404。用户要求修复本次发现的通知封面问题。
- 方案：沿用 [FongMi/TV 保留播放封面](https://github.com/FongMi/TV/commit/1eba5a1aecf6c0a80b7d512a4251ba375bd72380) 的会话级加载方式，对照 [最终源码](https://github.com/FongMi/TV/blob/e31a664b0fe55dcce2a60de711247c4599d6168d/app/src/main/java/com/fongmi/android/tv/player/media/ArtworkBitmapLoader.java) 和本地锁定 Media3 AAR 的 BitmapLoader、DataSourceBitmapLoader.Builder、CacheBitmapLoader 接口（2026-12-14，A级）。默认加载会继续误发 URL，单纯删除后缀则会丢掉源要求的请求头。只在 `PlaybackService` 为 `MediaLibrarySession` 注册缓存的 `ArtworkBitmapLoader`，不引入上游局域网图片缓存或修改播放历史。
- 实现：复用 `ImgUtil.getUrl` 与 OkHttp 异步加载带头图片，网络响应按声明长度和流式读取双重限制为 16 MiB，取消会传递给请求；Media3 解码限制输出尺寸，同一 URI 的相邻请求可复用。未改播放器依赖、历史海报、墙纸或点播页面。
- 双端 ARM64 Debug 编译通过。原有 11 类用例与新增 `ArtworkBitmapLoaderTest` 一起执行，电视 115/115、手机 118/118，失败、错误、跳过均为 0。新增 5 项覆盖四种附加请求头、重复请求、HTTP 错误和空/超限响应、data URI 委托及取消。
- 5561 修复包 SHA-256 `e5776ecce197ba736228982863a8f0cde03158ca6191d108b9f1785fd61e9b2a`。相对海报与绝对地址对照两项设备测试均通过。5 次图片请求（包含列表和额外解码检查）使用 `/catalog/covers/card.png`，均携带 `Referer: https://vod.test/`，没有拼接错误的路径或 bitmap 加载错误。额外检查解码出 240×350 位图并验证复用。第 4 集及默认第 1 集正常播放。
- 证据位于 `build/vod-5561-20261214/evidence/r5-artwork/`，属本地构建输出。临时应用和测试包均已卸载。验证的是请求、日志和解码结果，未检查系统通知栏实际渲染，未使用公网源、手机实机或 MPV。
