# META-2 — 通用详情元数据与跨来源匹配

后续实施/验收见 [META-3E — IMDb/Wikidata](META-3E-imdb-wikidata.md)。2026-12-05：META-2与META-3A～3E全部已批准范围均验收完成，5557正式应用已同签名保留数据覆盖更新并验证启动；具体证据与联网验证边界见META-3E最终记录。

关联：[META-1](META-1-generic-detail-skins.md) / PC a1a2ea98f31e38b8de73586999122070e119f26e。Android 起点 35128bacaec297cf3cdb78cce8d98d3ce7139f78（dev2，初始无改动）。用户确认 A + A：两个 Android 端所有既有详情模式可手动跨源匹配；按配置身份 + 站源 key + Vod ID 隔离手动绑定；手动来源优先、缺字段继续补全。

## 交付范围与接口

- 站源展示字段先显示，随后按字段合并。默认 TMDB（现有已加载的站源内嵌/在线结果）、豆瓣、Bangumi、站源；合法内嵌 TMDB 数据内部仍由原流程决定、网络只补缺。外部元数据阶段 2 包含标题、简介、海报、背景图（有支持时）、年份、类型、地区、演员/主创和带来源的评分。阶段 3 的逐字段配置、评论、图片聚合、人物扩展、IMDb/Wikidata 新接入不在此提交。
- 新的展示快照、作品匹配和选集绑定完全分离；不把外部身份写成 TmdbItem / Vod.tmdb，不改 Vod、Episode、播放地址、历史或季集映射，不代理旧 TMDB 网络许可。现有 TMDB 手动/季集结论原样继续生效；新的通用手动选择只覆盖显示。
- 作品引用使用已有稳定配置 interface key（未知时不生成全局作用域）与站源 key、源 ID；各字符串严格分段。元数据身份是来源/媒体类型/来源 ID；缓存按来源/语言与请求边界共用，不按订阅重复下载。同名/年份冲突/季号冲突/近似模糊结果不自动绑，允许用户手动选。
- 资料来源设置允许暂停新增在线增强、分别关闭豆瓣/Bangumi；TMDB 沿用已保存配置和站点许可。默认新增强开，源端不可用时静默退回。手动匹配可在无 TMDB 凭据时从已启用的来源选择；视图提示未配置/停用，不要求用户联网成功才能播放。只发送必要标题查询，不发送站源/配置/集 URL/历史或其他凭据。
- 固定/重置仅影响当前资源；回退时保留其他字段和历史。异步需要身份与代际校验：换片、重新匹配、退出页面或关闭增强后不得应用迟到结果；更新仅展示区域，不重建选集或切换焦点。错误/取消不覆盖已有有效资料。

## 设计依据（2026-12-04，PC/Android 一手源码及 API 证据）

| 证据 | 结论与 WebHTV 适配 |
|---|---|
| 本仓 PlaybackConfigIdentity.java:72–96 / TmdbMatchCache.java:161–167（Android 35128baca） | 共享详情 TmdbDetailActivity 的 applyLoaded/applyTmdbResultNow 与两端 VideoActivity.setDetail 已有不同源渲染和生命周期；接独立展示快照，不调用会重建播放身份的方法。 |
| PC source_meta_resolver.dart、meta_pipeline.dart、external_meta.dart 及 external_metadata_service_test / meta_override_test | 一手源码/测试：先用站源，分字段取值，带来源的身份和手动覆盖。PC 裸 vodId 不直接照搬；采用配置隔离。 |
| PC bangumi_service.dart；[Bangumi OpenAPI](https://bangumi.github.io/api/) 和 [UA 官方原文](https://github.com/bangumi/api/blob/master/docs-raw/user%20agent.md) | subject 搜索/详情与可识别 UA；不增加账户登录；影视类型不确定时不伪造。采用有界超时、缓存和限速，不绕过拒绝。 |
| Android PersonalRecommendationService.java:840-954；PC douban_recommendation_service.dart | 两边已有豆瓣非公开 Web 端点。Android 已有串行队列、磁盘缓存与冷却：复用，不蜂拥、不暴露票据、不引入额外抓取链路。官方开放性未核实，不承诺可用性。 |
| [TMDB 应用认证](https://developer.themoviedb.org/docs/authentication-application)、[访问限制](https://developer.themoviedb.org/docs/rate-limiting)；Android TmdbService.java:128-213 | 复用当前有效凭据/配置及请求策略，不内置 Key，不把站点许可改成皮肤开关；手动显示匹配不污染旧绑定。复用既有署名体验，后续商业发布沿用 API 条款。 |
| [Jellyfin 元数据 NFO](https://jellyfin.org/docs/general/server/metadata/nfo) 及 MetadataService | 本地/人工与网络字段分离的成熟先例；不照搬全量字段锁或迁移 DB。 |

官方文档基于 META-1 已读取的原文和当前 PC/Android 读检；没有合并特定上游补丁，PR/revert 类不直接适用。无原生/ABI 改动、无吞吐优化主张，论文/媒体 benchmark 不决定本设计。提供方协议边缘用本地响应夹具与实读 schema 验证，失败可关闭。

替代方案：不改只能用 TMDB/站源、不能实现用户匹配；完整移植 PC 会带入 Flutter 状态和不兼容播放语义；选 Android 独立展示管线 + 既有 TMDB/豆瓣网络适配，隔离身份和生命周期，新增 Bangumi 仅做本阶段字段。不加 Gradle 或运行依赖。

## 任务书

| 任务 | 顺序 | 验收 |
|---|---|---|
| A 核心契约（Lead run1/3） | 先 RED 后冻接口 | 站源基线、逐字段补缺、手动优先/隔离、歧义回退、有界缓存与回退；不依赖 Android Activity 或播放模型。 |
| B 三家适配（各 run2/3，已验收） | A 后并行 | 豆瓣走既有网络/缓存，Bangumi 官方协议，TMDB 保留权限/读取现有服务。每家用可复现夹具测试挂载/异常。 |
| C 匹配会话/弹窗（run3/3）、展示（detail/mobile各2/3、TV1/3） | A 后并行 | 两端和所有模式可访问，入口复用原布局/弹窗，匹配/清除不触碰播放，换片和关闭后结果隔离。 |
| D 设置（run1/3，已验收） | A 后并行 | 新旧来源开关/旧偏好与 DPAD 不断链。 |
| E Lead 验收（review2/3、device3/3，最终设备检查中） | B–D 后 | 两端 compile/定向单测，本地响应夹具校验无 Key 及异常、普通源和旧 TMDB 路径；保留稳定播放/季集用例。可见变更 Before/After 同场景；无可靠 Before 则 After+说明。 |

## 回滚

设置可关闭新增在线增强；本阶段独立 local commit/recovery tag，可 git revert，旧 TMDB/季集/历史不迁移或删除。新增手动绑定用独立 key，回滚仅不读取新增元数据，不清理用户记录。第三方在线可用性不是交付承诺，不覆盖主 App 的测试包。

## 验证与风险处置记录

- 共享核心先RED后GREEN：最初策略7项/偏好3项通过；追加短暂空搜索回归后策略8项。开关修订号用例在综合验证中通过。
- 完整统一验收 mobile167、leanback93，0失败/0跳过，含既有推荐、季集/播放身份。日志 ~/.cache/webhtv-meta2/acceptance-unit.log。
- 评分刷新与手机平板摘要修复后的增量验收 mobile18、leanback12，全部通过。日志 ~/.cache/webhtv-meta2/ui-fixes-green.log。
- 核心review run2已确认：Douban/TMDB返回ID校验、实际provider方法测试、短暂空搜索不缓存、FutureTask取消和单调策略修订号、Bangumi最多1活跃+1有界等待（16秒、第三请求拒绝）。原疑似TV入口问题已撤回，播放器专用页排除符合边界。
- UI审查的评分清空和平板摘要问题均由原owner run2修复，Lead已读diff、跑增量验证。
- TV5557最终功能4/4（40.178s），同设备手机flavor功能4/4（36.69s）。隔离包.meta2tv/.meta2phone，覆盖5样式实际入口、无TMDB凭据、假来源匹配、原始播放URL/顺序、双配置隔离/重置、设置和评分刷新。日志位于 ~/.cache/webhtv-meta2-device/5557/instrumentation-final.log 与 5557-mobile/instrumentation-final.log。
- 视觉门禁尚未关闭：手机横屏After发现重置/取消越界，原programmatic click通过不证明屏幕可点。device run2 clean hand_back，dialog run3处理实际可视高度和固定footer；device run3准备完整Rect和物理Cancel/Reset断言，代码已停写。Before：~/.cache/webhtv-meta2-device/5557-mobile/after-final/meta2-match-dialog.png，最终After必须同场景对比。
- 其他新增界面无可靠Before，使用After-only并注明。彩条/假标题是本地测试夹具，不是上线占位内容。
- 最后修正TMDB说明：凭据也供新资料匹配使用，旧匹配模式/历史不关闭豆瓣或Bangumi。双端资源编译通过，日志 ~/.cache/webhtv-meta2/final-copy-resources.log。
- 第三方协议通过本地可重复夹具验证，没有声称真实公网一直可用；豆瓣非公开端点可降级，Bangumi人物字段只取已提供infobox。逐字段配置/评论/人物扩展/图片聚合仍属阶段3。
- 主应用未覆盖；5555在详情且有用户操作，5561播放中，不打断。改用空闲5557测试两flavor。产物在root磁盘缓存，不再填满/tmp。

## 最后设备触摸门禁

- dialog run3/3修复后Robolectric bounds+会话18项通过（手机横屏640×320dp/竖屏360×640dp/TV960×500dp/IME640×200dp）。可视区监听仅尺寸变化时更新Window，dismiss移除监听。
- Lead最终设备run发现Rect完整可见，但首次物理Cancel/Reset未生效。子任务均已用完3-run预算，按任务级fallback由Lead接手最后一个门禁，不延伸到其他模块。
- 诊断仅重跑1个原生模式用例，记录真实触摸DOWN/UP：目标按钮中心Rect(1422,554–1576,645)，raw1499,599.5正确落入按钮，focusableInTouchMode=true且原未聚焦。证据 ~/.cache/webhtv-meta2-device/touch-diagnostic-events.log。代码与既有TmdbAdapter/PlaybackPerformanceModal对照确认首次触摸只取焦点。
- 最小修复：本弹窗按钮与新结果行不在触摸模式抢焦点，仍保留普通focusable与DPAD导航。新增政策测试RED，随后两flavor各19项对话bounds/取消/焦点测试GREEN，日志 ~/.cache/webhtv-meta2/touch-focus-green.log。临时诊断OnTouchListener已移除，最终门禁保持屏幕完整Rect+真实触摸，不降级为performClick。
- 最后一次修复相关隔离APK构建进行中，使用root磁盘scratch及同一5557，不扰动5555/5561。

## 最终设备与物理触摸验收（2026-12-04）

- 隔离构建与双端 4/4 通过：手机包 `.meta2phone` 在 `192.168.50.3:5557`（API 28, 1920×1080）通过 `OK (4 tests)`（37.144s，`~/.cache/webhtv-meta2-device/mobile-touch-accepted-receipt.log`）；TV 包 `.meta2tv` 在同一空闲设备通过 `OK (4 tests)`（39.272s，`~/.cache/webhtv-meta2-device/tv-touch-accepted-receipt.log`）。
- 视觉与物理交互闭环：手机与 TV 的 `meta2-match-dialog.png` 均已同场景复核，`重置匹配` 与 `取消` 完整位于可视窗口内，物理 `UiAutomation` 触摸注入可立即触发取消与重置、清除当前绑定并保留另一配置绑定、原始选集与播放地址不变。匹配后独立详情、原生增强与元数据设置截图均已核对。
- 范围与安全：`task_guard.sh check` 与 `git diff --check` 均通过；`5555`、`5561` 与主应用 `com.silent.android.webhtv` 未被覆盖；仅使用本地可复现夹具，不依赖公网第三方可用性。

## Recovery anchor

- 状态：阶段 2 已提交 f3d443587c6df0a702352b9259736cbf736581ac，恢复标签 recovery/META-2/20261204133534-f3d443587c6d，未 push。
- 下一单元：[META-3A 字段来源优先级与多源评分](META-3A-field-priority-ratings.md)。
