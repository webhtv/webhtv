# META-3B — 多来源剧照与图片聚合

## 目标与授权
延续阶段 3 拆分交付：在 META-3A（`39945d03f`）基础上交付多来源作品剧照/图片聚合与双端独立图集入口。用户已确认两项交互决策：
1. **进入详情自动聚合图片**（独立异步阶段，不阻塞文字详情与播放）。
2. **双端五种详情样式新增独立“图集”动作**，保留原有 TMDB 剧照/海报区与分季图片行为。

基线：dev2 / `39945d03f635b769739966e3bc4d9b3f2872c52f`，初始无脏文件，`task_guard META-3B standard`。PC 只读参照 commit `a1a2ea98f31e38b8de73586999122070e119f26e`。评论、人物扩展与 IMDb/Wikidata 仍属后续单元，不在本次提交。

## 已定契约
- **字段规则扩展**：`MetadataFieldRules.Field` 新增 `PHOTOS`（默认 `Mode.AGGREGATE`，顺序 `TMDB, DOUBAN`）。仅 `RATING` 与 `PHOTOS` 支持 `AGGREGATE`；`PHOTOS` 仅支持 `TMDB` 与 `DOUBAN`（`supports(PHOTOS, BANGUMI) == false`、`supports(PHOTOS, SOURCE) == false`），禁止把 Bangumi 单张封面或人物写真混入作品剧照。
- **模型兼容**：`DetailMetadata` 保留旧 10/11 参构造兼容，新增不可变 `List<String> photos`（去重、仅保留 `http(s)`、上限 24 张）与 `photos()` 访问器；`EMPTY` 与旧构造默认 `List.of()`。
- **两阶段异步解析（不阻塞文字与播放）**：
  - `DetailMetadataSession` 先执行文字/评分 `resolve(...)` 并立即回调渲染；随后在 `PHOTOS` 规则非空且全局增强开启时，独立异步执行 `resolvePhotos(...)` 并通过独立回调更新图集快照。
  - 两阶段共享同一 `token`、`resource`、`policyRevision` 校验，各持独立 `FutureTask`；换片、`onStop`、`reset`、`close` 撤销工作，策略/身份变化后的迟到结果不得应用。
- **来源协议与防护**：
  - **TMDB**：复用已加载 `TmdbBundle` / `TmdbService.detail(..., false)` 中的 `images.backdrops` + `backdrop_path`（经 `TmdbImageSelector.backdrops` 与 `photoTier` 缩略图，全屏查看/保存走 `PhotoViewerDialog` 原图升级），不新增网络请求；无 TMDB 凭据或站点禁用时不发 TMDB 请求。
  - **豆瓣**：`PersonalRecommendationService` 新增受保护 `loadDoubanMetadataPhotos(subjectId, isTv)`，复用 `DOUBAN_REQUEST_LOCK`、750ms 节流、7 天磁盘缓存与 `403/418/429`/挑战词 30 分钟冷却（`shouldCoolDownDoubanRequests` 纳入 `photos`）；请求 `https://m.douban.com/rexxar/api/v2/{tv|movie}/{id}/photos?start=0&count=24`，解析 `photos[].image.large.url`（回退 `normal.url`），校验非错误 JSON 与 `http(s)` URL，失败返回空列表。`Identity.type() == UNKNOWN` 时不猜测类型、不发请求。
  - **Bangumi**：不参与 `PHOTOS` 聚合。
- **独立图集入口与展示**：
  - 新增 `MetadataGalleryDialog`（复用 `TmdbPhotoAdapter` 与 `PhotoViewerDialog`，支持手机触摸与 TV DPAD，横屏/IME 可视边界与首次触摸不抢焦点）。
  - `TmdbDetailActivity` 与手机/TV `VideoActivity` 在绑定元数据会话且实际收到非空图片列表后提供独立“图集”入口（加载中/空结果不伪造图片）；不改动原有 `tmdbPhotos` / `tmdbPosters` / 分季剧照、`Vod`、`Episode`、播放地址或历史。

## 设计依据（2026-12-04 一手源码与文档）
- PC `meta_pipeline.dart:159-167`、`external_meta_service.dart:226, 625-697`：`MetaField.photos` 默认 `tmdb + douban` 聚合，不混封面/人像，跨源解析不到豆瓣身份时不发请求。
- PC `douban_recommendation_service.dart:694-718`：`/rexxar/api/v2/{tv|movie}/{id}/photos` 读取 `photos[].image.large.url` / `normal.url`。
- 官方 TMDB `/3/movie/{movie_id}/images` 与 `image-basics`：`images.backdrops` 与 `w780`/`original` 分档；Android `TmdbImageSelector.java:107-129` 与 `PhotoViewerDialog.java` 已具备缩略图与原图查看/保存能力。
- Android `ImageHeaderPolicy.java:12-25` 与 `ImgUtil.java:149-150` 已自动为 `doubanio.com` 注入 Referer。

## 任务书与边界
- **A（Lead 核心，run1/3）**：扩展 `MetadataFieldRules`（`PHOTOS`）、`DetailMetadata`（`photos`）、`MetadataRepository.resolvePhotos` 与 `DetailMetadataSession` 两阶段图片回调；先 RED 后 GREEN。
- **B（提供方与图集弹窗，并行）**：
  - `meta3b-providers`：`PersonalRecommendationService` + `DoubanMetadataProvider` + `TmdbMetadataProvider` 图片提取与测试。
  - `meta3b-gallery-ui`：`MetadataGalleryDialog` + `MetadataFieldRulesDialog`（支持 `PHOTOS` 标签与仅 TMDB/豆瓣）+ 资源与测试。
- **C（双端详情入口，并行）**：`TmdbDetailActivity`、手机 `VideoActivity`、TV `VideoActivity` 独立“图集”入口与接线测试。
- **D（审查与设备验收）**：核心/UI 只读审查、双端定向单测、隔离设备实机与截图验收，通过后 `task_guard finish` 原子提交与本地恢复标签，不 push。

## 验证、审查与修复结果

- 核心先RED后GREEN：PHOTOS模式/来源限制、列表不可变与24张上限、URI校验、去重与优先/聚合；fill保留图片和多评分；停用/取消结果不缓存；重置清空与旧文字接口不新增图片任务；核心纯JVM29项通过。
- 提供方局部26项通过；实际provider方法及mapper覆盖未知类型不请求、ID错配拒绝、错误/挑战/无效图过滤、已加载TMDB快照/自定义图床/代理/绝对URL不重复detail请求。
- Lead统一双flavor定向Gradle（包括旧推荐、季集/身份及新的真实图库布局）成功：~/.cache/webhtv-meta3b/integration-final.log（1m14s）。核心身份修复后二次metadata/session增量成功：identity-fix-integration.log（37s）。最后手机/TV入口布局与会话/核心增量分别50和47项，零失败/错误/跳过：tv-placement-green.log（37s）。不把多轮重叠测试相加成独立用例数。
- 核心审查三轮闭环：修复TMDB pin错误退旧图/文、默认聚合用原query混图、来源请求中停用仍返回/缓存、重置残留和旧接口多余请求。跨源图片只依据已确认的当前resource/pin作品标题+年份+类型；身份不足时宁可少图，禁止回退旧作品。最后delta无新增实质问题。
- 实机布局修复：手机常规actionRow和header都不可见时，同一图集控件暂移到可见scroll内容、回切恢复原LayoutParams，最多一个可见入口；TV原水平条新增图集溢出到x2060..2252，改到既有scroll内满宽END独立行（24dp gutters、≥48dp），保留旧action条和视频尺寸及遥控邻接。
- 夹具修复没有降低门槛：关闭来源时不能pin，调整测试顺序；只查当前Activity且递归处理重复ID；清理必须等待旧Activity/decor销毁与旧provider结束；触摸前等完整Rect稳定，不容忍4px裁切；等真实ListView再选择PHOTOS；Cinema旧mode3按当前设置契约规范化Enhanced+Cinema主题。
- 最后手机失败由原始诊断确认是测试生命周期：HomeActivity.onDestroy在生产中调用VodConfig.clear("mobile-home-destroy")，测试finishAll后仍尝试使用已清空的站源，导致source detail hit=false且gallery session尚未创建。测试保留设置主页直到后续详情检查结束，仅修改androidTest；所有临时线程/调试开关诊断已移除。

## 最终设备验收（2026-12-04）

仅使用192.168.50.3:5557的任务隔离包.meta3bphone/.meta3btv及其.test，API28、1920×1080。每次安装核验package、testTarget、签名、所有权、空闲前台与无播放；-g只授隔离包运行权限，5555/5561及用户主包不覆盖、不导航。

| 验收项目 | 结果/路径 |
|---|---|
| TV三项整组 | OK (3 tests)，76.690s，~/.cache/webhtv-meta3b-device/5557-leanback/lead-final/instrumentation.log |
| 手机图集两项 | lead-final报告3项中仅settings末尾失败；native/独立图库两项及全部模式迭代通过，~/.cache/webhtv-meta3b-device/5557-mobile/lead-final/instrumentation.log与after/checks.txt |
| 手机剩余设置项定向复测 | 生命周期纠正后OK (1 test)，13.096s，~/.cache/webhtv-meta3b-device/5557-mobile/settings-lifecycle-fixed/instrumentation.log；不谎称手机同一整组运行3/3 |
| 图集交互 | 已覆盖独立Fusion/Enhanced/Cinema主题/Player，原生Fusion/OriginalEnhanced/Direct；先文字后图片、无额外TMDB/Bangumi请求、实际触摸/遥控、两张不同颜色图片真正解码、全屏左右分页/返回/关闭、旧图库集合及Vod/Episode对象和URL/顺序不变 |
| 配置与取消 | PHOTOS仅TMDB/豆瓣，优先/聚合/空规则/来源off/恢复默认，两个config pins保持，关闭Activity后图片结果不能更新新页面 |
| 可视性 | 控件完整Rect等于globalVisibleRect且在window frame内；Lead已读最终TV入口/图库/规则、手机Cinema入口/原生图库截图 |

### 视觉证据与限制
- TV回归同场景Before：5557-leanback/final-run3/after/native-0-failure.png；After：5557-leanback/lead-final/after/native-0-gallery-action-after.png。同设备/视口/主题，图集已完整显示并被实际遥控进入。
- 新增图集/字段场景无可靠旧版本同场景Before，采用After-only并注明。手机/TV各lead-final/after目录保留文字先显示、图集按钮、缩略图与全屏截图；红蓝图片和彩条是本地夹具，不是产品占位。
- 未以真实公网验证声明豆瓣端点长期可用；其非公开Web端点仍尽力提供且可停用/冷却降级。Bangumi公开接口只有封面，本次不混入剧照。已有满数据TMDB分季图库不重新生成视觉基线，通过旧集合不变断言、源码边界与既有回归保护；不夸大为全量季集视觉覆盖。
- 时间目标先18:35后19:10均超出：接口修复、分阶段编译与实机布局/夹具生命周期问题导致延误。没有通过降级门槛或跳过已知缺陷赶时间。

## Recovery anchor
- META-3B实现、三轮核心审查、双端回归与全部6个设备测试场景完成验收；基线dev2/39945d03f，无初始脏文件，PC只读，当前未提交。
- 任务run数：核心Lead1、source-facts1、providers1、galleryUI1、standalone1、mobile2、TV2、core-review3、device3；设备预算用完后Lead仅接管未通过验收点，所有child已停写。
- 所有发现风险已修复或证据澄清，没有待处理已知缺陷。最后仅测试夹具保持Home生命周期及删除临时诊断，生产未再变化。
- 状态：已提交 `3f08799e65ce168b02ab061b8b0f97594ae4a927`，本地恢复标签 `recovery/META-3B/20261204212950-3f08799e65ce`，未push。
- 下一单元：[META-3C 按需短评与影评摘要](META-3C-comments.md)。
