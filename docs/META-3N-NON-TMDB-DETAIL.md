# META-3N — 非 TMDB 详情人员与评论

## 目标、范围与决定
2026-12-06 19:39 CST，dev2，基线 `3e801a7e6b17ef22b85a1e2b96c2bc3dc8cd4278`，初始工作区干净。用户要求移除非 TMDB 详情重复人员字段，并检查评论未匹配。quick-fix，guard active；范围：TmdbDetailActivity、MetadataRepository、StandaloneMetadataWiringTest、MetadataCommentsCoreTest 及本文。不更改设置、依赖或普通用户应用，不推送。

## 实施计划与任务书
- 展示（personnel-rows，run 2/3 ready，Lead已接受）：只移除顶部 director/actor 芯片调用和无用私有方法；保留媒体类型、剧季、类别、地区、分级、评分与下方人员合并、导航。Boundary：Activity 与 StandaloneMetadataWiringTest。
- 评论（non-tmdb-comments，run 3/3）：run 2 只读探针确认实际原始类型 UNKNOWN，非网络故障。经用户批准，复用精确标题/年份且唯一的可信豆瓣身份，并修复已选非豆瓣条目仅启用评论时快照未加载。Boundary：Repository 与 CoreTest；原始 UNKNOWN 无证据、标题/年份不符、身份有歧义或过期仍拒绝。保留缓存/策略/绑定隔离、分页、请求去重。先 RED 后 GREEN。
- 视觉（metadata-visual，run 3/3）：run 2 clean hand_back，不计失败；同片名重开后来源名称不同，误拍剧集选择器也不能算人员验收。依据运行时确认的实际 History 资源拍顶部和真正人员卡片，After-only 加来源差异说明，不声称同来源对照。Boundary：隔离TV与临时图片，tracked edits 0。
- Lead：最终 diff/测试/设备证据验收，本文、guard 原子提交与注释恢复标签。

## 决策记录
- 已确认：人员卡片已承担人员展示，移除独立详情顶部两个冗余文字字段，保留其他字段。
- 用户明确批准（20:08 CST前）：原始类型 UNKNOWN 时可复用经精确标题/年份验证的唯一豆瓣身份；独立的“仅评论启用”快照缺失也本轮修复。
- 排除：模糊标题、年份兜底、从播放列表推测类型、跨资源/策略/绑定复用未经验证的身份。没有可信唯一身份仍拒绝。
- 完成标准：新回归 RED/GREEN、双端定点通过、真实逐玉评论复验、人员卡片与导航保留、最小差异验收后一次本地提交/恢复标签。

## 证据与纠错
- 实际条目《逐玉》(2026)，旧页来源名 💥热播┃秒播💥。1920×1080/280dpi/zh_CN、原主题，before 为 `/tmp/webhtv-meta3n/evidence/before/tv-detail-top.png` 与 `tv-personnel-scroll.png`，Lead已查看。顶部曾庆杰与长演员文字重复下方豆瓣六演员、两主创。不是旧任务《两京十五日》。
- 展示测试：`personnel-red.xml` 19项/1失败（新增顶部director断言），`personnel-green.xml` 19项全过。diff两文件21新增/13删除，Lead已审阅，`git diff --check`通过。TV隔离包assemble47s成功；安装包SHA256 `a1b24e8e7f2cf6c2af8fbb42e47a398f8d322dc909e14d46a884944600c54318`，包名 `com.silent.android.webhtv.meta3etv`，install-r前后prefs逐字节相同。
- 原始基线双端各86项全过（Core23、Session16及Controller/View/Access/Standalone）。变更后双端定点Core28+Standalone19+Access2均全过，49项/变体、合计98项；命令日志由最终任务记录。尝试额外跑全部评论类测试后，既有 `MetadataCommentsWiringTest:34` 的旧字符串断言失败：产品view已采用 `int limit = tv ? TV_PREVIEW_LIMIT : more != null ? PHONE_PREVIEW_LIMIT : list.size()` / `Math.min(limit, list.size())`；该失败文件此前无差异。用户批准一并把该断言更新到当前预览契约，加入guard范围，重验待执行。Mobile未过滤全量测试7091项中58项失败，代表性失败 `UiStyleSourceTest:86`，与本变更文件无关，不能以全量绿报告。
- 公开suggestion《逐玉》HTTP200，唯一豆瓣36554061/2026/episode40，provider解析为TV；有效TV/2026 query不依赖TMDB。
- 决定性探针 `/tmp/webhtv-meta3n/probe-result.json`：隔离包真实 History cid21/vodId75722，pin=null；rawQuery=逐玉/2026/UNKNOWN/zh-CN，rawSourceMetadata和当前Vod.typeName均空，sessionQuery仍UNKNOWN；comments.available=true，SHORT和REVIEW均NO_MATCH/0，resolvedIdentity=null。单次instrumentation 1 test通过。根因是旧commentsMatchKey在搜索前拒绝UNKNOWN，不是HTTP传输失败。
- History空字段不能代表实际Vod；本次已用真实加载对象证实。初报“原始query总是UNKNOWN”错误，MetadataAccess原本识别明确影/剧标签；初报commentsQuery/selectedMetadata符号不存在，已撤回，不据此改码。
- run2 after顶部无人员文字，但来源显示热播[采]，不能声称同来源before/after；另一张实际是剧集选择器，已更名tv-episode-picker.png并排除。run3待验收真实下方人员卡片。
- 原目标20:00因临时AndroidTest触发 `chaquo:installArm64_v8aDebugPythonRequirements` 耗时6m54s，之后构建成功，无取消重编。用户批准两项评论实现后更新目标20:25；停止可选探索。

## 验证与回滚
使用共享flock与 `/tmp/webhtv-meta3i/isolation.gradle`，仅Leanback/Mobile arm64 Debug 的 Core/Session/Controller/View/Access/Standalone 定点测试；不跑完整ABI矩阵。视觉现有before来源不可精确重开时用After-only与明确限制。真实条目未复验成功则不声称评论已修好。完成用guard finish原子提交/注释标签，不推送。回滚为revert最终提交，基线见上。

## 人员追加与执行调整
- 用户批准本轮修复田曦薇简介。personnel-rows只读run2/3确认旧celebrity/1416752接口200迁移到subject/person 33455049，canonical url为https://www.douban.com/personage/33455049，转到m.douban.com同一路径；实际简介是HTML description，extra.short_info仅职业/作品摘要，禁止冒充简介。
- 21:12 CST保留所有既有任务编辑，abort旧quick-fix状态并在同一基线重启standard guard，显式adopt本任务dirty；额外只授权PersonalRecommendationService、provider/DoubanMetadataProvider及service/PersonalRecommendationServiceTest、provider/DoubanPeopleProviderTest。原始工作区无其他dirty，目标一次提交，不推送。
- PERSON-LOAD-IMPL brief run1/3派给既有personnel-rows，限上述4文件；严格显式URI/ID/person类型/姓名及canonical描述校验，保留旧数据协议、取消/失败和URL安全；先RED后GREEN，使用共享flock，不操作设备、不改Repository。
- 评论child run3/3 clean hand_back，Lead按R8 fallback run1接管Repository/CoreTest。RED-final 28项3失败，覆盖UNKNOWN唯一类型匹配、证据缓存与comments-only快照；首次GREEN 27过1失败是旧UNKNOWN拒绝/无快照期望，按用户批准的新契约改为缺年拒绝、跨资源重新验证和新绑定空快照拒绝，正复验。无模糊匹配/推测类型。
- 原21:05目标因交还与真实人物协议迁移诊断错过；停止可选探索，21:40 CST目标：独立双端定点、合并TV构建/真实场景、原子提交标签。

## 最终验收与恢复锚点
- 顶部删除重复演员/导演文字，保留下方人员卡与导航。UNKNOWN 评论匹配要求标题、年份精确且豆瓣候选唯一、类型明确；评论单开时补加载当前非豆瓣绑定的快照，并验证策略和绑定仍有效。
- 人员 child run2/3 独立复审接受：明确且校验通过的迁移才读取人物简介，保留普通 legacy URI 与 legacy API 姓名/头像，跨资源保留有界迁移缓存。三个批准的旧断言文件已同步。
- Mobile / Leanback arm64 debug 各 215 项定点通过，零失败、零跳过。证据：/tmp/webhtv-meta3n/final-test-summary.json、final-merged-unit-retest.log、final-merged-build.log。Mobile 保留首轮通过结果，仅补跑更新标题断言的测试类。
- 隔离 TV 实测通过（final-device-probe-retest.log: OK (1 test)，final-device-evidence.log）：真实《逐玉》源资源 vodId 75722，原始和会话类型 UNKNOWN、无 pin，命中豆瓣 TV 36554061，短评 READY 5 条；未主动打开长评。田曦薇旧卡 ref 1416752 加载真实简介正文 70 字，未把职业/作品摘要当作简介。普通应用及设置未改。
- 视觉证据 /tmp/webhtv-meta3n/evidence/run3/：After 顶部无人员行，下方演员/主创保留。之前站源未精确重开，不标记为严格同场景 Before/After。
- 此前误触发 Mobile 全量 7091 项、58 失败；范围内四项由定点覆盖。其余 54 项尚未逐项归因，经用户确认排除；不声称全量通过。日志 /tmp/webhtv-meta3n/final-unit-tests.log。
- 基线 3e801a7e6b17ef22b85a1e2b96c2bc3dc8cd4278，dev2，无任务外 dirty。由 task_guard.sh finish 原子提交 12 个路径并创建注释 recovery/META-3N-NON-TMDB-DETAIL/<timestamp> 标签，不推送。
