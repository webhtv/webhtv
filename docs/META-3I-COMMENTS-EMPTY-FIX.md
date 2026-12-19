# META-3I — 评论实取与空区块修复

## 目标和边界
用户于 2026-12-06 明确要求去掉“暂无补充详情”模块、无评论时隐藏评论区块，并修复 Android 评论而非只验证受控数据。上一任务 META-3H 的“空态保留区块”决定被本次要求替代。保留手机分页、TV 三条预览/更多、严格身份校验、分页错误保留已读行。正式包 Key、偏好、绑定不写；仅设备 192.168.50.3:5557 的 meta3etv/meta3ephone 隔离包；不 push。

## 已验证根因与本地对照
- 基线 `80d97937d21055c98675067c94bbe526ed23fa7d` / dev2，开始工作区干净。
- `TmdbDetailActivity.java:7192-7201` 仍用 canMatchTmdb 等条件显示空容器，并写 detail_metadata_empty；用户截图对应仍存在的真实执行路径。
- `DoubanMetadataProvider.java:425` 只看 type/subtype；`MetadataRepository.java:585-605` 拒绝与查询类型不一致的候选。
- 2026-12-06 13:12 左右直接请求豆瓣 suggest 的实际 JSON：武动乾坤 / 26756260 / 2018 / type=movie / episode=40。原始响应 `/tmp/webhtv-meta3i-read.WmJXcp/suggest.json`。这会被 Android 判成电影，从而严格匹配排除。
- 当前设备实际作品已通过 UI 读取确认为《两京十五日》/2026。实际 suggest `/tmp/webhtv-meta3i/original-suggest.json` 唯一候选 35235320 / type=movie / episode=26，证明上述分类错误也适用于用户当前原片；当前 Before `/tmp/webhtv-meta3i/original-before.png`。正式包24项设置 baseline `/tmp/webhtv-meta3i/protected-before.json`（仅哈希，0600）。
- PC `cc682e11907ffb5ed799be7cee1912348d4906c7`，`apps/desktop-flutter/lib/services/douban_recommendation_service.dart:480-509` 优先以 episode 判定剧/影；`external_meta_service.dart:908-931`、`core/external_meta.dart:223-307` 展示完整选片路径。本次只纠正真实字段含义，不复制其较宽松标题/年份评分，也不拿查询类型强行覆盖未知候选。
- Android `MetadataAccess.java:51-56` 的来源类型识别范围过窄，按现有明确电影/剧集标签补齐；泛化“动漫”等仍未知，不猜电影/剧集。
- 无上游合并/依赖/ABI变更。已加载 apple-design；本次采用内容优先、空块不占位、保留焦点及单一外层滚动，平台依据沿用 META-3H。公开 live payload + 同项目 PC 源码 + 当前调用链足以决定此局部修复，无需再扩展外网研究。

## 决策、方案和验收
- 不变更身份选择的严格标题/年份/唯一性/季数约束，也不改持久化或 Key。无需新设置/新弹层。
- 不保留旧空占位，也不简单地只隐藏短评为空而丢掉仅长评的作品：首屏没有短评条目时，允许单次首屏长评探测；普通有短评时长评仍惰性。只有至少一类有真实条目时才展示评论区；已加载的行遇到错误仍保留。
- 只去掉空补充详情状态行/空容器；匹配入口、已有图集/人物/推荐/外部链接保留。
- 回归须包括 type=movie+episode>0 的剧集、无 episode 的电影、未知值不猜、无数据隐藏、仅长评可达、非空懒加载、分页保留/重试、异步焦点。
- 真实接口验收必须直接经过真实 provider/repository，不只 mock；设备证据须标明片名/类型/年份/豆瓣 ID、请求结果和可读评论区。仍按严格规则未命中的作品不伪装成修好。
- 双 flavor 单 ABI 隔离构建；空/有评论同场景 Before/After，不能同场景者 After-only 明示。完成后 task_guard finish 原子提交与注释恢复标签，不 push。

## 执行任务账本
- Lead: 决策/范围/文档与最终验收；1/1 计划记录。
- 数据解析: 2/3（comments-data-fix；首轮宿主中断，不记失败）；已交付四文件。Lead独立读取生产/测试完整差异和XML：新增8例红8/6失败，改后四组59例全通过（新6+2、现有33+18）；匹配规则/持久化未改，parser边界接受，待真实设备整体验收。日志 /tmp/webhtv-meta3i-data-{red,green}.log，XML已另存 /tmp/webhtv-meta3i/data-unit-results。
- UI/状态: 3/3（comments-empty-ui；用户批准增加 MetadataKeylessDetailWiringTest.java 为第九文件，同步两项旧空卡断言）；MetadataCommentsController、MetadataCommentsView、TmdbHeaderView、TmdbDetailActivity 及直接单元/接线测试。
- 设备回归: 3/3（comments-live-tests；首轮宿主中断，第二轮设备夹具部分失败后二派复用原子代理）；InlineMetadataDeviceTest、LiveMetadataCommentsDeviceTest。
- 当前 13:14 CST；修复/回归约12分钟，隔离构建/运行约10分钟，收尾约3分钟，目标13:40。

## 最终验收与已处置风险（2026-12-06 14:39 CST）
- 数据59/59、原UI55/55和keyless6/6通过；新增TV焦点契约后StandaloneMetadataWiringTest最终16/16通过（包含新增用例，XML /tmp/webhtv-meta3i/lead-standalone-final.xml）。先前其余39项契约通过。不同组有交叉，不简单累加为不重复总数。
- 最终双端ARM64隔离App+Test构建成功，final-focus-acceptance-build.log；本次不改依赖、ABI或正式包。TV/mobile各2/2定向实机通过，日志{tv,phone}-inline-accepted.log，覆盖独立详情全空容器和有数据/分页错误保留/重试/禁用清理；既有native与REVIEW_ONLY通过记录继续有效，未重复无变更的成功用例。TV严格真实DPAD覆盖crew→类别、左右切换、逐行原文→查看更多及返回相邻内容。
- 空卡失败属夹具仍有有效外链及1条AI推荐：现在先断言真实内容保留，再移除夹具该内容后严格断言整个补充容器GONE，未放宽生产断言或掩盖内容。真实TV焦点缺陷已修：显式滚动到既有配置目标并请求焦点，仅处理ACTION_DOWN，避免ACTION_UP第二次移动；以上真实按键用例和新增接线断言均通过。初始设备进程scope/隐藏重复header问题只改夹具。所有已发现阻断项均已处置，无遗留已知阻断缺陷。
- 真实联网：两京十五日/2026/TV/豆瓣35235320，Android TV和mobile真实provider→repository→controller各1/1，SHORT/REVIEW各5条READY；原历史TmdbDetailActivity实际短评与长评均有真实作者/日期/评分/来源链接，身份规则未放宽。证据/tmp/webhtv-meta3i/evidence/{tv,phone}-live/与original-{comments,reviews}-after.{png,xml}，不以受控fixture代替实取。
- apple-design结论：正文直接展示、分类层级和TV焦点清楚、手机深底白字可读、无数据不占位；照片/人物/推荐/外链不丢。原片Before/After同1920×1080、同主题（无viewport/density覆盖）；EMPTY/REVIEW_ONLY为新场景，仅After，明确无可靠Before。品牌页live harness的紫底非正式详情设计，不当作宿主视觉依据；早期native手机截图评论在视口外，也不计可读视觉通过。最终手机真实独立详情截图evidence/phone-final/inline-evidence/standalone-inline-comments.png已人工核读；TV最终查看更多可达并打开分页弹窗截图tv-final/.../standalone-comments-page-recovered.png已核读。此处mobile flavor验证运行于获准的5557设备，不冒充另有实体手机。
- 14:37最终正式包24项受保护设置逐项哈希完全一致，无新增、无变更；只读检查和hash留/tmp/webhtv-meta3i/protected-{before,after}.json（0600）。git diff --check通过，17授权路径中16路径实际变更（6生产/7单元/2设备/本文档）。
- 延期原因：真实TV下缘焦点回归及夹具意外保留有效内容；14:18目标已告知未达，最终14:39完成必需验收，未省略失败门。代理数据2/3、UI3/3、设备3/3；设备三轮后Lead仅按R8任务级接手。路由deepseek-official/gpt-6-astra，本Session未记录Subagent allowlist（Unlisted），不宣称按任务强制路由或授权。

## Recovery anchor
2026-12-06 14:39 CST。dev2 / base80d97937d21055c98675067c94bbe526ed23fa7d；guard META-3I-COMMENTS-EMPTY-FIX active，初始保护脏文件0。目标：彻底去空补充/评论块并修正真实剧集评论；保留既有媒体/推荐/手动匹配/分页/TV焦点，严格身份与正式设置不动，仅5557隔离包，不push。生产6文件、单元7、设备2和本文档共16实际路径；所有必需门已通过，具体证据见上节，无未验收代码或已知未处置阻断。最终TV已从Home按截图确认的原片历史卡打开（可视状态见final-original-title.xml）。下一步唯一动作：task_guard finish记录以上验证、原子提交并立即创建本地注释恢复标签；不再运行构建/相邻检查。回退revert该任务原子提交，保留既有基线恢复标签。
