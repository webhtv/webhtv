# META-3P — 统一人物介绍页

## 完成目标与边界
用户要求人物介绍页不再按 TMDB/豆瓣等来源分成不同版本，参考 PC，以来源差异而非页面差异呈现。无需再请求审批；不会把其他来源 ID 当作 TMDB ID，也不会用同名自动合并人物。

基线 dev2 / fe7cd0332e8258da4c9b5d9e5f6beb80876b8985，起始工作区干净。guard META-3P-PERSON-PAGE-UNIFICATION standard；未 push。允许路径为人物 Activity、其双端布局、来源 session、人物作品 adapter、Header 人物入口、专用 loader/测试、本文件。23:57 对照最终入口发现人物列表仍经 MetadataPeopleDialog.openPerson 进入旧简介，补入该对话框及其测试；这是原统一全部入口的必要路由，不改来源选择功能。guard 安全重启，仅采用本任务已写入路径；其他文件保护。

2026-12-06 23:20 CST 初估 20–30 分钟（实现12、验证12、收口6），目标23:50。23:34 已完成源流核对，进入实现；停止可选调研，只保留决定性的定点回归、构建与隔离包截图。23:53 超出初估：共享Activity接入同时需要scope与停止/恢复回调防护；不削减安全门禁，取消额外场景。剩余目标15–20分钟：实现接入约8、定点测试/双端增量构建/同场景截图约8、收口4，目标00:13 CST。

## 依据与设计决策
- 本地：DetailMetadataSession.showPerson 原把外部来源送 MetadataPeopleDialog，TMDB 则由 TmdbDetailActivity.loadPersonDetail 送 TmdbPersonActivity；TmdbHeaderView.onPersonClick 又送旧 TmdbPersonDialog。根因是入口与 loader 一起绑定了不同页面。
- PC 一手源码：固定 a1a2ea98f31e38b8de73586999122070e119f26e，apps/desktop-flutter/lib/ui/tmdb_detail_view.dart:3285-3314,3339-3349,3425-3451；服务 lib/services/external_meta_service.dart:297-347。2026-12-06 只读核对（A 级）。当前 PC HEAD 20b1a70988d7878087ba493af8cd6afa9a6891d8 亦维持单页分 loader。共享页照片/简介缺失则不展示；外部作品不要照搬成 TMDB identity。
- 已有本地标准 docs/META-3D-people.md:13-19：真实 source/ref、strict scope、取消和预览上限、不跨来源猜测身份；仓库 API 已有 resolvePeopleScope/person/personPhotos/personWorks/peopleCurrent/invalidatePeople，无需外部契约扩展。
- 比较：不改不满足用户；直接照搬 PC TmdbItem 外部包装会损失来源身份；只把原弹窗放大仍有不同的信息结构。采用现有 TmdbPersonActivity 为共同页面，TMDB 路径不变，外部资料复用原仓库 API 和同一卡片 renderer；TMDB 特有评分无资料时隐藏。
- 不改依赖/native/播放/公开源 API；平台文档、论文、upstream PR 调研不适用：本单元为既有页面和既有仓库能力的局部融合，PC 与本地已有明确设计标准。

## 接受条件
1. TMDB、豆瓣、Bangumi 人物同一 Activity/布局；Header 入口不再另开旧人物弹窗。
2. 来源身份与作品 nativeType 不丢失；不造 TMDB ID/评分，作品维持安全站内/全局搜索。
3. scope/策略变化、停止/销毁/返回后迟到结果不回灌，分端布局/焦点不回退；保留段落失败状态，不在共享人物页展示不完整列表文案。
4. 先定点失败测试，再实现后定点通过；增量双端编译，隔离包 Before/After；不操作正式包。

## Task book
- PC 对照：run 1/3 ready，Lead 已读引用，与本地分叉一致。
- Before 证据：run 1/3 hand_back；有效相同机型/分辨率/主题截图 ` /tmp/webhtv-meta3p/evidence-before/03-person-douban-result.png` 和对应 XML。人物李宏毅、来源豆瓣，改前界面为豆瓣对话框；复现：从原cast位置点(245,245)，隔离包 `com.silent.android.webhtv.meta3ephone`。截图有效；由于可见组没有TMDB人物，未采集TMDB旧Activity Before，也未操作其他场景。子任务临时文件数超其上限但未改仓库，九个保留文件全在隔离证据目录。
- 实现：run 1/3 ready，00:14:29 冻结；11 个生产/测试/布局文件（另加 Lead 维护本文件）。Lead 已独立读取最终 diff，未改实施边界。
- 独立复核 run 1/3：发现并交原实施子任务修正（仍 run 1/3）：adapter 缺少新增字段声明（编译阻塞）；来源解析 null/throw 不结束加载（已修测试）；人物列表旧简介入口；作品/照片失败误报空数据；stop/start 后旧搜索的可变 current guard 重新授权；light 主题 preview 提示白字不可见；已排队偏好回调在 onStop 后重启 loader（需 started gate）。00:14 实施修正全部完成；独立 delta 复核 run 2/3 验证修正位置与回归断言，无剩余具体缺陷。
- Lead 验证 run 1：Gradle 定点 21 tests/0 failures/0 errors（loader8/wiring5/dialog8）；Leanback Java compile、isolated Mobile APK 与 AndroidTest APK 构建成功（1m18s），日志 `/tmp/webhtv-meta3p/final-build.log`，JUnit XML 位于 warm build/app/test-results/testMobileArm64_v8aDebugUnitTest。guard check 与 diff --check PASS。实机只安装 package 已核实的隔离包。
- 实机 fixture 子任务 run1–3/3 未通过 runtime gate：前两次错误要求同home/同CID；第三次跨CID读取96条真实历史、逐玉2条，但当前配置CID25/home Guazi对两条原生站点均不可解析（exactLoadedSiteMatches=0）。日志 `/tmp/webhtv-meta3p/probe-run3-device.log`；确认旧历史路线不可重放，未修改历史/偏好/配置。
- Lead task-scoped fallback：只改同一个临时 probe.java，使用项目 SearchTask 在当前home真实搜索逐玉，按真实返回 Vod ID 打开详情，保留 resource/query/ref 断言。两次临时脚本编译错误（Vod accessor 与旧report变量）修正后 AndroidTest构建通过15s；真实搜索/详情成功，但60s未出现李宏毅 cast（`/tmp/webhtv-meta3p/probe-native-search-device.log`）。下一次使用现有“全部人物→豆瓣”原生 selector，AndroidTest构建通过18s，仍60s没有可选豆瓣人物，未到统一人物页断言（`/tmp/webhtv-meta3p/probe-selector-device.log`）。不是人物页通过/失败的证据：缺失credits的具体原因未定位；不能据此宣称产品无回归。
- 当前结论：源实现、定点测试和编译已通过；真实人物页/视觉验收被上游场景数据阻塞，After不存在。仅隔离app/test包 install -r；无clear、源切换/偏好修改、生产包操作。停止重复构建与猜测场景，不伪造ID，不降级 required gate，不提交/打标签/push。

## 非 TMDB 作品筛选（已批准，2026-12-07 10:50 CST）
- 设计依据：`DoubanMetadataProvider.personWorks` 与 `DoubanPeopleProviderTest`（本地 A，`work.type` / `roles`，角色为自由文本）；Bangumi 官方 https://bangumi.github.io/api/dist.json（当日读取 A，`v0_RelatedSubject` 的 `type` / `staff` / `eps`，`SubjectType` 1书籍/2动画/3音乐/4游戏/6真人影视）；均只用于已加载作品，无权推断列表完整。TMDB 本地筛选栏、计数和焦点是 UI 先例；PC 同页分 loader 的既有证据见上。无上游合并、性能争议或新增依赖，论文/上游变更讨论不适用。
- 不改意味着外部作品仍无法筛；照搬 TMDB 的电影/剧集映射会误分 Bangumi 动画和真人条目。采用窄适配：原生作品类型和独立职务作为分类依据，只露有匹配项的选项，未知仍在全部；豆瓣明确电影/剧集，Bangumi 原生类别（不猜电视/剧场版）；角色命中精确词并允许一项多个角色。不会影响来源 ID、网络、TMDB 或作品跳转。
- 计划：定点分类红绿、复用筛选栏和 TV 焦点、双端构建与同样本前后截图并验证筛选/未知/返回焦点。先对比同尺寸/主题的固定样本；真实供应商人物验证另计。回滚仅撤回本段新增映射、取值和渲染接线；不触及防保护外的路径、不降原验收门槛。

## 差异验证与交接（筛选）
- 按来源明确字段分类，Bangumi 原作职务独立于显示用集数；两端复用筛选计数、样式和 TV 焦点，保留原生作品跳转。未知保留在“全部”，只有未知时隐藏筛选栏；不再显示应用自行添加的预览提示。
- 复核发现并修正：首次双端点选时作品数仍为 4，选项可用性只读取了 TMDB 作品；改为按当前来源计数，重新构建及验收通过。Mobile/Leanback arm64 Debug 与两端 test APK 构建成功，定点 68 tests / 0 failures / 0 errors。构建日志在 `/tmp/webhtv-meta3p-dual/`，文件名 `filter-selection-build.log`、`filter-fixture-final.log`。
- 固定样本双端验收：5555 Mobile（浅色）、5557 Leanback（深色）仅覆盖安装隔离 app/test 包。Before / After 装包后各端 `OK (1 test)`；豆瓣电影 4→1，Bangumi 动画 5→2，回“全部”恢复，Back 退出；TV 遥控器横移、确定、下入作品列表、上回当前筛选。`/tmp/webhtv-meta3p-dual/filter-{mobile,leanback}/` 有日志及 1920×1080 同场景同主题截图；Lead 核对 Mobile Bangumi、Leanback 豆瓣前后画面与 TV 焦点。
- 真实来源端到端仍待验：此前真实《逐玉》详情未返回可用的非 TMDB 人物入口（no-match / no tile），未走通真实详情→原生人物→简介及作品→返回。固定样本不替代这一门槛；未提交、未打恢复标签、未推送。

## 草稿交付范围确认（2026-12-07）
- 用户明确选择“先提交并创建草稿 PR”：本次按既有 68 项定点测试、双端固定样本及构建证据收口，只提交人物页相关 19 个文件；未完成的迷你进度条测试已独立保存，不进入本提交。
- 本决定只允许以草稿形式提交、推送并同步最新 beta，不代表真实来源端到端验收已通过，也不授权直接合入 beta。PR 使用中文说明，保留真实详情→非 TMDB 人物→简介及作品→返回/遥控焦点的待验收项。
- 先前“未提交/不推送”是当时完整验收范围下的状态；从本次明确授权起，变更为“允许草稿交付，正式验收仍阻塞”，不覆盖历史证据或伪称完成。

## Recovery anchor
- 2026-12-07：用户授权人物页按草稿范围交付；已有定点测试、双端固定样本及构建证据保持原记录，真实来源 E2E 尚未验收。当前交付步骤：提交人物页、推送 dev2、同步最新 origin/beta、创建中文草稿 PR。回滚人物页使用本次提交的父提交与 task guard 恢复标签；不包含迷你条试验。草稿交付后唯一下步：取得当前配置可返回非 TMDB 人物卡的真实作品，在双端验证入口、简介/作品、返回和 TV 遥控，采集可比截图后再解除草稿。

### 本轮前的恢复记录
- 后续文案调整（10:42 CST）：按用户要求从共享人物页移除应用自加的预览提示；保留相册/作品加载失败提示及来源数据。Mobile/Leanback arm64 Debug Java 双端编译通过（43s）；本次调整未重装，非 TMDB 作品筛选未改。
状态 blocked（2026-12-07 01:48 CST）：双端当前 APK 已构建并覆盖安装到远程 x86_64 Android 模拟器（5555/5557 内核 CPU flags 均含 hypervisor；华为/三星是设备标识，非物理手机）。Mobile 5555/meta3ephone APK 01:17、TV 5557/meta3etv APK 01:18，均 5.6.0/code560；构建 1m6s，aapt/pm 确认包名版本，app+test 共 4 次安装成功，未清数据/改配置/动正式包。run1/3 各端 2 例 1 失败：空态页面/筛选/基础导航 smoke 通过，真实《逐玉》豆瓣人员 selector 返回 credits=no-match/scope=false（5555 cid25/Guazi/128188，5557 cid21/WexAiReBo/75722，query=逐玉/2026/UNKNOWN/zh-CN）。run2/3 改普通详情的内联演员入口，AndroidTest 双端增量构建成功、test-only 安装成功；两端各 1 例在 12s readiness 断言失败，Lead 独立核对 adb logcat META3P_INLINE 01:47:43–44 均 NO_TILE total=0 nativeQualified=0；未进入 canonical Activity，未点击真实数据的作品、D-pad 或返回。不能据此确认人物页回归或完整通过。证据 /tmp/webhtv-meta3p-dual/{build,install,mobile-test,tv-test}.log，mobile-smoke.png/tv-smoke.png 仅空壳 light/dark，*after.png 为 launcher 且不算验收；未取得可比真实人物截图。run1 临时文件超限（8→10），run2 仅改既有临时 probe；生产文件无新增变化，任务 dirty 保留。21 个定点测试与既有代码审查保持通过；真实人物未验收，不提交/打标签/push。唯一下步：使用当前配置中已返回真实豆瓣/其他来源演员名单的作品，在两模拟器复验入口、简介/作品、返回及 TV 遥控并采集同条件截图。
