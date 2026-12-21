# META-3C — 按需短评与影评摘要

## 授权与完成目标
用户“下一步”延续总路线，并通过问题工具明确批准：短评＋影评摘要/原文链接；打开独立评论入口时加载；双端；不做全文阅读器。具体方案已通过“按方案实施”审批。完成目标是无需TMDB凭据也能从各详情入口查看可信作品的豆瓣短评和影评摘要、分页/重试及打开已验证链接，且不改变播放/季集/历史/图库。

基线dev2 / 3f08799e65ce168b02ab061b8b0f97594ae4a927，初始干净，task_guard META-3C standard；无保护脏路径。PC只读固定a1a2ea98f31e38b8de73586999122070e119f26e。实施开始约2026-12-04 22:07 CST，目标23:50；核心与来源25分钟、UI并行30分钟、验收预留40分钟。不push。

## 决策记录与交付边界
- COMMENTS字段只支持DOUBAN，默认启用；真实只有一个来源，UI不展示TMDB/Bangumi/SOURCE占位。全局增强/豆瓣开关/字段空规则任一关闭时不发请求。恢复字段默认不清除手动匹配或来源配置。
- 仅用户打开评论时请求第一页；切到另一页签才取该种类第一页；后续由“加载更多”触发，同页重复点击不重复请求。不在DetailMetadata/photos结果中塞评论，不自动阻塞文字/图片/播放。
- 短评和长评摘要用Kind明确区分；统一显示条目包含来源原生id、标题（短评可空）、纯文本预览、作者、原始评分/分制（未评分明确）、日期、有用数、回复数及原文链接。长评始终标明“摘要”，不假称全文，不请求全文API。
- 页长固定5；游标按原始服务返回数组元素数推进（不是过滤后items数）。非空短页但total较大仍可下一页；空/重复页不能无限循环，过滤无可读条目不被缓存为作品无评论。失败/限流/无匹配/明确空页的UI状态区分，失败重试保留已有条目，取消不得覆盖缓存。
- 原文只接受http(s)标准豆瓣主机链接，拒绝credentials/危险scheme/伪装域；采用ACTION_VIEW，找不到handler时提示。正文TextView纯文本，不WebView、不HTML执行/登录/代理绕风控、不加载外部avatar。无可靠spoiler元数据不虚构“已过滤剧透”，标题含必要提示或保留原文标记。
- Identity沿用source/type/id。已pin豆瓣直接使用精确ID；已pin其他来源时仅用当前已确认selectedSnapshot的title/year/type跨源匹配；无快照/同名歧义/UNKNOWN type不猜，不退回旧原片名。没有pin时沿用当前strict自动匹配年+标题规则。分页固定同一identity。
- 原resource(config interface key/site/vod)、pin、policyRevision、request token跨完整加载过程校验，关闭/换页签/换片/停用/配置切换取消FutureTask并丢迟到结果。网络工作在worker；显示与焦点不重建其他页面。
- 评论动作在eligible且session bound的页面可用，点击面板明确展示disabled/no-match/empty/error/loading状态；不能依赖评论返回才显示入口。与已有图集并列但不挤出屏幕，不抢选集焦点；布局遵循META-3B已验收的bounded row、完整Rect、52dp操作、touchmode不抢焦点。
- 人物、IMDb/Wikidata、TMDB影评新接入不属本单元；不动现有源协议之外的功能、播放器依赖、权限或网络客户端。

## 一手研究（2026-12-04）与适配
| 证据 | 支持结论、适配与限制 |
|---|---|
| PC固定commit core/meta_pipeline.dart:176–178；external_meta_service.dart:908–1027 | 实际评论只有豆瓣，短评/影评共用COMMENTS字段；PC部分by-title用原query，不足以保护Android配置隔离与人工重绑，改复用已确认identity。 |
| PC services/douban_recommendation_service.dart:720–785 | GET m.douban.com/rexxar/api/v2/{movie或tv}/{subjectId}/interests?start&count&order_by=hot；reviews?start&count不伪造排序；Referer m.douban.com/movie/subject/{id}/；caller页长5。非官方Web端点，不保证稳定。 |
| PC core/external_detail_meta.dart:199–372,705–740 | 评论作者/评分/日期/点赞与长评标题/摘要/回复分开；现有按保留条数推进游标会重取/停滞，因此Android改按原始返回计数，不照搬缺陷。 |
| PC ui/detail_comments_section.dart:1–145；browse_pages.dart:2504–2558,5535后 | 星级单独一行、未评分占位、来源说明；长评切页签按需，Android按用户最新决定连短评也只打开面板后加载。 |
| 官方 https://developer.themoviedb.org/reference/movie-reviews.md 与 /reference/tv-series-reviews.md（OpenAPI实际读取） | TMDB确有movie/tv reviews、页码分页与应用凭据；PC“TMDB无影评”注释不正确，实际未接入而已。本单元对齐现有PC能力，不擅自扩大来源。 |
| Android metadata/MetadataRepository.java:resolvePhotos/selectedSnapshots；ui/helper/DetailMetadataSession.java；PersonalRecommendationService.java:1020–1118 | 可复用strict匹配、配置/pin隔离、串行请求750ms/7d缓存/30min冷却；新comments/reviews403及挑战检查必须加入同一网关，返回错误不写负缓存。 |
| 既有Android原生AlertDialog/RecyclerView与图集的真实设备证据（META-3B记录） | 双端共同评论面板，固定footer+滚动列表；不能依赖isShown判定可达，验收需实际Rect和触摸/DPAD。 |

官方豆瓣相关端点无公开稳定spec；以固定PC一手源码/测试作为尽力可用适配证据，不声称授权/可用性保证，不探测受保护内容。上游PR/revert与学术论文不决定此次只读分页适配，未引入新的调度/算法/二进制技术；请求/布局标准均复用已验证本地实现。研究agent只读，错误dirty状态已更正为PC自身脏目录，Android无脏；上述PC五个评论文件在其移动HEAD与固定commit间无差异，实施依据仍固定commit。

## 方案对比与推荐
- 不做：保持没有影视评论，不能满足阶段3目标。
- 原样移植PC：侵入现有详情滚动区、自动短评请求，并继承过滤后offset/未校验URL/错误=空的风险，不采用。
- 推荐窄Android适配（已批准）：单独不可变评论模型＋provider分页接口＋仓储身份/字段/缓存门禁＋独立对话框持有可取消按需分页状态；三入口仅调用session，不改现有渲染/播放。

## 冻结接口与任务书
A meta3c-core核心（run2/3，run1 clean hand_back后暖续接）：MetadataComments.Kind{SHORT,REVIEW}、Entry与Page不可变；MetadataProvider.comments(Resource,Identity,Kind,int offset,String language)默认不支持；MetadataRepository.resolveCommentsIdentity(Resource,Query)与comments(Resource,Identity,Kind,int offset,String language)，COMMENTS字段默认规则；纯JVM测试身份/分页/门禁/取消。先RED后最小GREEN。
B meta3c-provider来源（run2/3）：PersonalRecommendationService严格raw facade（kind/id/offset与pageSize5）及payload验证；DoubanMetadataProvider解析与原文URL/文本处理，复用原串行网关，不自建client。评论suggest及分页绕过无作用域磁盘缓存，仅允许Repository经Resource/pin/policy/generation校验的1h、128项正缓存；legacy7d缓存不变。该收窄解决失效响应/空页从底层缓存复活，避免新增跨模块令牌协议。
C meta3c-dialog共用面板（run1/3）：MetadataCommentsDialog.show(FragmentActivity,MetadataRepository,Resource,Query)返回instance，dismiss；含Kind页签、明确状态、更多/重试/原文、关闭，request generation/FutureTask；session.showCommentsDialog负责Activity生命周期关闭；PHOTOS/RATING字段不回归。
D meta3c-actions三入口（同一brief run1/3）：独立详情/手机/TV各自文件内并列独立comments action，动态位置与DPAD，禁止异步抢焦点和改旧图集/播放数据；用session.showCommentsDialog()。
E Lead验收（review run0/3；meta3c-device夹具准备run1/3，设备执行未授权）：独立diff审查＋双端定向编译/单测；隔离meta3cphone/meta3ctv，5557仅空闲且授权；禁动5555/5561/main包；fakeprovider真实分页、no eager call、取消/重试、原文安全与原Vod/Episode不变；After-only对新面板注明，布局变化尽量同场景Before/After。

## 回滚与验收
一task_guard/一commit/本地恢复tag，不push；新增COMMENTS偏好key字段回退旧版本忽略，其余手动绑定/图库/评分/历史无迁移。关闭COMMENTS或全局豆瓣即可停止请求。所有实质review发现先修复或明确范围决策，不能只记录风险后提交。

## Recovery anchor
- META-3C已批准并启动standard守护；基线3f08799e，工作区起点干净。决策：按需独立入口，短评＋影评摘要/原文，不全文。
- 所需来源/PC/官方事实已核对，source-facts两次只读报告（run2/3），无实现分派。
- 2026-12-04 23:54 CST 恢复：HEAD/guard仍为3f08799e且active；遗留core-red.log仅缺失接口编译RED，无完成实现或运行中构建。保留docs/META-3B-gallery-aggregation.md的既有差异，不混入当前单元。新的收口目标约12-05 01:40 CST（核心/来源25–35分钟，面板/接线30–40分钟，验收25–35分钟）。
- 拓扑Fan-out：A核心、B豆瓣适配、C面板/设置/Session各run1/3，三个写边界互斥；随后D批量三入口、E独立审查/设备夹具。所有共享Gradle/adb由Lead串行授权；子任务不commit、不另开guard。
- 冻结Page(kind,entries,total,offset,rawCount)，nextOffset=offset+rawCount；先前测试helper将offset误名为nextOffset且首样例不一致，按原始数量推进的已批准语义修正，不降低断言。Provider.comments(Resource,Identity,Kind,int,String)与Repository同名；Repository.resolveCommentsIdentity(Resource,Query)返回可空Identity。
- 接口增量决策：core run1 javac＋44项纯JVM通过（core-green.log），clean hand_back指出MetadataAccess policy ABA seam，不计失败；run2暖续接。commentsAvailable(Resource)权威无IO gate已冻。value-only rules/predicate不能识别请求中关闭→开启(ABA)，增加LongSupplier revision兼容构造，由Lead仅改MetadataAccess接入既有policyRevision，core在同一run1内补RED→GREEN回归，不迁移旧调用。
- Guard实查initial-dirty/protected均为空，META-3B记录差异产生于原任务启动后且已有scope；此前“保护不混入”的恢复描述过于保守，保持原文件不覆盖，最终归属按原guard初始证据处理（同任务闭环跨链文档，不是外部脏工作）。
- 00:24 CST阶段：core run2 45项纯JVM通过；dialog run1 javac+AAPT2通过；actions run1 43项纯JVM（9项新接线）通过；device run1仅准备完成。双轴review run1一致发现身份匹配异常吞没与失效搜索缓存污染，已核对并路由：core run3评论专用strict searchComments直连且不复用搜索缓存；provider run1补严格suggest facade不改legacy；dialog run2补初次匹配错误/限流可重试回归。
- 审查run2先看已停写三Activity，随后收最终core/provider；真实Android/Gradle/设备尚未运行。夹具仅5557与隔离包已准备，未授权运行。无可靠同夹具Before，新面板及动作按After+明确限制验收。
- 00:49 CST阶段：全部实现者停写；core run3 47项JVM通过，dialog run2新增初次匹配IO/限流Retry回归；provider run2真实Repository+gateway clearCache回归RED旧A→GREEN新B，54项host测试51通过/3项Logger或TextUtils环境失败待Gradle判定。双轴三轮静态审查的三项缺陷全部路由并修复；最终cache改动由Lead独立验收。device run2加入standalone fusion、Mobile隐藏host回退、TV前驱→评论真实DPAD，不冒充liveDouban。
- 合并Gradle结果：Mobile/Leanback各194项，仅同一provider非法null页旧预期失败（应error而非scope unavailable）；来源层host的3项环境失败在完整Gradle均通过。产品双端compile/assemble已过；androidTest include未物理隔离，Leanback误编译旧播放器测试报移动端资源缺失，路由device run3改test-src只拷本夹具，禁止改播放器。dialog run3仅改错误旧预期；后续只复验这一用例双端及构建隔离test APK，不重跑已通过193项。
- 双端旧预期修正用例与物理隔离AndroidTest构建均通过（targeted-retry.log，46s/221 tasks）；此前Mobile/Leanback各193项已通过，故仅复验原失败用例。来源层Gradle结果含PersonalRecommendationServiceTest 37/37，host环境失败已关闭。
- 5557隔离设备实测已覆盖普通独立详情、原生手机/TV短评与影评摘要、raw offset分页/Retry/去重、手机隐藏host后的真实首次触摸。设备brief run3/3结束后，Lead按R8仅接手夹具验收：修正隔离资源包名、DecorView窗口归属、真实绘制时序；原低对比截图实为RecyclerView插入动画中途，稳定帧截图文字清晰，不改产品样式。
- 夹具失败分类：原生mClock及独立融合页inlineClock持续更新History.createTime，不能把后台播放时钟当作评论写历史；基线等待本次launch历史初始化，然后仅在隔离夹具release相应Clock，仍比较完整History。绑定/来源变化合法刷新图库（仅评论操作仍严格断言图库不变）；设置点击需等已选字段/保存；scope变化可由Activity重绑定关闭面板（随后真实入口重开必须禁用且无晚到评论）。不修播放器或设置产品代码。
- 02:08 CST诊断：settled批次双端设置/取消均通过；diagnostic定位剩余Mobile历史变化为第四条TmdbDetailActivity融合路线，而不是已通过原生路线。TV tmdbRematch获得焦点但236px宽仅80px可见，横向栏须滚动，不能以hasFocus冒充可见。routes批次Mobile四路线已通过（45.416s/OK 1 test）；TV右向导航通过，向下导航前须将content前驱重新滚回左侧。
- 测试APK来源已核对：物理test-src确实重新编译/打包；checks.txt追加保存跨批次，不能只看旧PASS行，最终判定以各批次instrumentation结果及本轮截图为准。无产品代码追加改动；01:40 CST目标因夹具诊断顺延，停止可选工作。

## 最终验收记录
- 核心/来源/面板/入口的最终差异已完成Lead验收及双轴独立审查；发现的身份异常吞没、失效候选缓存污染、失效HTTP结果落盘三项缺陷均已修复并回归，没有未路由的已知缺陷。产品代码在设备验收期间未追加修改。
- 定向单测：Mobile与Leanback各194项；首次各193通过，唯一非法null页旧预期修正后双端定向复验通过（`targeted-retry.log`）。来源服务37/37通过；双端arm64_v8a产品与隔离AndroidTest构建通过。不把分批修正复验写成一次全绿整组。
- 设备：仅使用192.168.50.3:5557及隔离.meta3cphone/.meta3ctv，保持正式包不覆盖；每轮脚本先检查空闲桌面/无活动媒体，结束停止隔离包。证据根为`/home/maple/.cache/webhtv-meta3c/device`。
- 设备门按增量闭环：`{mobile,leanback}-settled.log`中设置disable/reset、pin/PHOTOS/RATING保持、横屏真实首触与pending关闭/重绑定/来源/字段禁用忽略晚到结果均通过，仅详情路线失败；随后`mobile-routes.log`（45.416s，OK 1 test）及`leanback-navigation.log`（46.14s，OK 1 test）关闭详情路线失败。两端各3个test方法全部获得通过证据，不声称最后一次整组重跑。
- 详情路线：普通独立、原生Enhanced、原生Cinema/文本配置、独立Fusion；真实入口、SHORT/REVIEW分离、raw offset 0/5/5/10、重试/去重、原始评分量纲、关闭、图库独立、Vod/Episode引用/URL/顺序/索引/完整History不变通过。Mobile两host隐藏后的回退首次触摸、TV图库隐藏时前驱RIGHT/DOWN→评论→CENTER通过；仅前驱可显式聚焦，未直接聚焦评论伪造导航。
- 视觉：Lead检查`5557-mobile/routes/after/route-3-review-after.png`与`native-2-both-hosts-hidden-fallback-after.png`，以及`5557-leanback/navigation/after/native-2-gallery-absent-down-comments-after.png`、`route-3-review-after.png`和`5557-leanback/settled/after/landscape-footer-first-touch-after.png`；文字、来源、评分、摘要、原文动作、焦点和页脚清晰可见，无裁切。无可靠同夹具Before，按After-only验收；桌面截图不是UI基线。
- 限制：设备使用注入豆瓣数据和不可播放fixture，不等同真实豆瓣联网/风控成功或播放回归测试。仅夹具在基线后release原生/融合Clock隔离既有计时写History，未修改产品播放/历史逻辑，也未移除History字段比较。来源解析、限流、scope/cache与安全原文URL由单测验收。
- 已收口：fixture服务已停止；原子本地commit `1363bc9733c1f2e8d90f732aaa36dd7716188c78`，annotated recovery tag `recovery/META-3C/20261205021125-1363bc9733c1`；未push。
- 下一单元：用户已选择先做手机/TV通用人物扩展，见唯一任务文档 [META-3D](META-3D-people.md)；IMDb/Wikidata后续，全路线完成后才打包安装5557。
