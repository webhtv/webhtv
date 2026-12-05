# META-3E-INLINE-ANDROID：复用既有 TMDB 内容区

## 决策与验收
- 用户明确：PC 仅参照，只修改 Android；升级来源和多源合并，复用详情页，不新增平行按钮／页面。
- 完成：独立详情、Mobile、Leanback 的图片与演职人员进入原有内容区；重复图库／人物／评论主操作消失，必要的匹配纠错保留。评论使用内容区预览，完整评论功能仍可打开。
- 维持可信来源 ID、无姓名跨源合并、IMDb 精确 ID、Wikipedia 署名、策略／生命周期取消和原生 TMDB 人物导航。无数据和策略关闭恢复原始内容。

## 既有标准与最小方案
- Android 基线 7de8d4515fad745e3bfb3b03a989bc2e6fcaf3af；TmdbDetailActivity.bindTmdbSection、TmdbHeaderView.bind、Leanback VideoActivity.bindTmdbData 已有 cast/crew/photos/posters。
- PC 只读参考 ca431af87e7952003234c965f3fe0799519e8397，apps/desktop-flutter/lib/ui/tmdb_detail_view.dart:558-604：inline 图片／演员／主创墙与统一人物点击。
- 属于修正为既有展示标准，不引入新 UI 体系或依赖。保留现状不满足用户要求；照搬 PC 的数据身份策略不可取；选择适配 Android 的原有渲染区和严格来源身份。外部 API／上游变更／性能研究不适用于此次既有 UI 接线。
- Hybrid：Lead 固定共享内容快照及 session 失效防护；三端渲染器按快照接线；复用原适配器和各端现有图片查看器（独立详情为 showPhotoDialog，其他两端为 PhotoViewerDialog）。非 TMDB 人物卡片直接进入现有来源详情内容，不再打开人物列表。

## 固定接入契约
- MetadataDetailContent 不含 Android View：photos、credits、comment preview；EMPTY；mergePhotos(native)、mergeCast(native)、mergeCrew(native)。来源卡片通过 TmdbPerson.getMetadataRef() 携带来源限定 ID；纯原生 TMDB 无 ref。
- DetailMetadataSession 新增 setContentRenderer(Consumer<MetadataDetailContent>)，注册后 bind/update/match/policy 变更使旧快照清空并重新异步加载；showPerson(TmdbPerson) 返回是否已接管来源人物，false 时沿用原生 TMDB 导航。
- MetadataCommentsView 通过 bind(content, Runnable openAll) 绑定同一预览；仅放详情内容流，主题与焦点沿用当前上下文。

## 验证计划
- 先验证合并：URL 去重、来源限定人物身份、原有数据保留、空结果／策略关闭清理、旧 token/pin/resource 回调拒收。
- ARM64 Mobile/Leanback 编译和针对 metadata 的单测；不扩展 ABI。
- 独立测试应用核对顶栏、原图片／人物区、图片索引、人物点击与 TV 焦点；旧 Before 数据不同，不作为严格对照，验收采用 After 加限制说明。生产安装不在本任务授权范围。
- 审查最终 diff 与证据后通过 task_guard 原子提交及本地恢复标签；无 push。回滚锚点为上面的基线提交。

## 实施与风险处置
- 三端接线完成：standalone 2/3、mobile 1/3、TV 2/3；来源分类适配器1/3，独立复核2/3，设备夹具3/3。Lead独立审查最终接线、分类及夹具改动；未发现待处理生产缺陷。
- 角色文字误分：用 CreditKind CAST/CREW/UNKNOWN 保留明确来源分类，未知不猜；TMDB按cast/crew数组、豆瓣按profession token（不读character）、Bangumi按subject relation（不读career/eps）。保留同人跨演员/主创两个角色和来源限定ID，不按姓名合并。
- 人物scope抢占：inline people与人物弹窗共用顺序执行器；弹窗开启时暂停inline，销毁scope后恢复。复核通过；运行中的取消抵抗任务先清理再获取人物scope已由并发回归验证。
- 首次集成发现旧图库生命周期调用残留，owner修复；TV评论API名称修正。图库旧按钮测试改为各端真实viewer接线断言。
- 设备首轮失败属于测试夹具：Mobile无Leanback类、TV不存在getAdapter、独立viewer不是ViewPager2、弹窗关闭后的评论异步重载需等待。全部按实际实现修正，断言未删减；错误提前ready信号后Lead取消旧包构建，按实际源文件SHA重建。生产逻辑未为测试放宽。

## 最终验证（2026-12-05 18:03 CST）
- 构建范围仅Mobile/Leanback ARM64隔离应用与AndroidTest，未动依赖或原生二进制。build-run4.log BUILD SUCCESSFUL（2m2s）；测试夹具最终SHA f375391aa0ac07d9d37ce20484ab6779ae11c6ce5f468a40d749b1282284232c，build-run6.log BUILD SUCCESSFUL（1m40s）。run5是提前ready被撤回后的取消构建，非通过证据。
- Mobile run3：284项中283通过、1条新增图库静态断言误用viewer类；run4修正后该类5/5，未受影响279项保留先前通过证据。Leanback run4：284/284，0失败/错误/跳过。
- 核心套件：MetadataDetailContent7、DetailMetadataSession26（含取消抵抗顺序）、TMDB17/豆瓣13/Bangumi22 provider、MetadataPeopleDialog7均通过。未声称新增生产回归经历完整先红后绿。
- 设备：after-phone-corrected.log 为 OK (2 tests)，17.554s；after-tv-corrected.log 为 OK (2 tests)，20.023s。Lead已独立读取原始结果。两种场景均执行去除重复按钮、保留原生与来源cast/crew、图片列表/索引与前后导航、来源人物资料、关闭人物弹窗后无需再注入的数据恢复、评论预览与打开现有完整评论弹窗、关闭策略清理。TV执行DPAD及Back焦点断言。
- 视觉：after-phone.tar、after-tv.tar包含各12张After；Lead查看了四种内容区及既有顶栏图，合并内容、来源标识与预览布局未见新增问题。1920×1080，沿用各端原生主题；手机density1.75、TV运行期density2.0。
- 明示限制：旧Before使用不同数据，不能声称严格同场景A/B；TV独立详情名为inline-comments的图实际只拍到图片/演员区，评论在视口下方，层级预览文本与DPAD打开弹窗断言通过。完整评论门禁验证弹窗打开，未等待其异步条目加载完毕；不声称在线API或完整评论加载结果已经设备验证。复用弹窗的单测另已通过。
- 安全：只安装com.silent.android.webhtv.meta3ephone/meta3etv及对应test包，无生产覆盖；测试finally恢复flags/providers/TMDB配置/detail mode/theme，隔离应用中保留测试VodConfig。PC另有非本任务改动，未触碰/纳入。本Session未记录子代理模型allowlist，不宣称逐任务路由授权。
- 证据根目录：/home/maple/.cache/webhtv-inline-device；构建产物：/home/maple/.cache/webhtv-meta3e/device/build/app/outputs/apk；Lead截图检查副本：/home/maple/.cache/webhtv-inline-lead-review。git diff --check最终通过。

## Recovery anchor
- 目标已验收：只改Android，复用现有TMDB图片/演员/主创内容区并融合多来源、内联评论预览、移除重复按钮；匹配、播放、来源身份与导航契约保留。
- 工作树dev2；基线7de8d4515fad745e3bfb3b03a989bc2e6fcaf3af；无初始受保护脏路径。guard META-3E-INLINE-ANDROID 管理唯一任务；用户批准增加MetadataPeople和三个来源适配器范围。
- Lead验收通过；应用/聚焦单测/四个设备场景均有上列证据。无未路由已知生产缺陷；视觉和在线验证范围限制见上。最后代码更动只在设备夹具，已按实际SHA构建并复测。
- 回滚：完成后反向还原本任务原子提交；恢复标签由guard生成 recovery/META-3E-INLINE-ANDROID/<timestamp>。不push、不覆盖生产安装。
- 初版已由 guard 原子提交并打本地标签；提交 3c10431d3，恢复标签 recovery/META-3E-INLINE-ANDROID/20261205180429-3c10431d3b0e。

## 后续修正：统一匹配入口（META-3E-MATCH-ENTRY）
- 2026-12-05，dev2 / 3c10431d3b0e78a63dc1a20b3a27bcc4c6b0ed07，初始工作树干净。用户复现：5557 独立详情的「匹配资料」下又出现「匹配资料／TMDB」，并确认只保留统一入口而不丢失原生纠错。只触及三端 Activity、DetailMetadataSession、MetadataMatchDialog、关联测试和本文档，PC 只读。
- 依据（本地源码/直接路径，证据 A，2026-12-05）：三个外层入口分别见 TmdbDetailActivity:3948、Leanback VideoActivity:3625、Mobile VideoActivity:3190。MetadataMatchDialog:88/188 已提供 TMDB 及按来源 pin；旧原生选择器则复用各端 applyManualTmdb，保留选季、手动缓存和剧集绑定。仅删菜单会损失纠错；保留并改名仍需多一层。PC 只作内容区对照，无适用的 Android 原生应用管线；不引入外部方案、依赖、原生包、数据迁移或新存储。
- 已确认方案：点「匹配资料」直进现有多来源弹窗；成功固定有效 TMDB 电影/剧集结果时，按当前原生权限追加调用各端既有纠错入口，选择其他来源仍仅更新资料。无统一会话则保留原有原生回退；原资料固定重置、长按选季、政策限制和当前性守卫不变。
- 验收：三端无外层二选一且保留原生纠错/选季；非 TMDB 与无效 ID 不触发纠错；有资格时可修正电影/剧集类型。先执行三端接线红测，再应用共享回调及三端接线，两个 ARM64 变体风险相关验证，5557 覆盖安装与点开检查。回退用本次独立提交及其本地恢复标签；不 push。
- 回归：旧代码下三端接线 35 项中恰有预期的 3 项失败；新代码聚焦测试 63/63（Mobile 11、Leanback 10、独立详情 14、共享会话 28）。覆盖电影/剧集类型、非 TMDB 和不可转为原生 ID 的候选。Mobile 与 Leanback ARM64 Debug 装配任务通过；PC 未修改。
- 5557（192.168.50.3:5557）：正式包 com.silent.android.webhtv 5.6.0 (560) 用 install -r 覆盖成功，19:04:07 CST 更新，保留原安装与资料。同一部《两京十五日》、1920×1080、同主题：旧版首次点击出现「匹配资料／TMDB」；新版直达列表，三个来源均可用。点击搜索后 TMDB 返回 2 条；长按仍出现「匹配 TMDB 季度」，包含第 1 季 26 集。截图见 ~/.cache/webhtv-inline-device/match-entry/{before-menu,after-picker,after-season}.png。
- 验证边界：设备上未保存新匹配或切换季节，避免改动用户记录；TMDB 选择后的原生纠错由类型/ID、来源接线测试和既有原生加载守卫复核，不把它记为设备上的持久化或剧集重绑实测。复核未发现需扩大范围的问题；以本次 guard 生成的本地提交及恢复标签为交付，不 push。

## 搜索状态与候选内容修复（META-3E-MATCH-STATE）
- 2026-12-05，基线 1065e9da5a8c673682c39f31d658dc043b27c70f，dev2，工作树干净。用户要求：按 PC 保留切换来源后的搜索记录，恢复图片及旧 Android 结果内容；Android 修改，PC 只读。
- 根因/依据：MetadataMatchDialog.select:146 每次清空 rows；Row.bind:286 隐藏图片且只显示类型/年份/ID。旧 TmdbAdapter:75–82 已显示海报、副标题、简介。PC meta_match_dialog.dart:109–174 按来源保存 query/results/hint，219–262 显示 poster/overview/rating。复用既有设计，不更改播放、存储、权限、原生纠错；不是新 UI 方案或新数据源。
- 决策/边界：当前弹窗内保留每个来源的搜索词、结果、状态；显式搜索才替换该来源结果。请求期间切换不得串结果，关闭/资源或权限变化不得复用旧数据。Candidate 追加 subtitle/overview/nullable Rating，并保留四参数构造器；providers 只映射当前响应里已有信息，不逐条额外请求详情。旧卡片布局和图片工具复用。
- Hybrid：Lead 冻结兼容 Candidate（红测缺少字段，独立 javac/JUnit 3/3）；UI 子任务负责状态和卡片；provider 子任务负责三来源字段映射。边界为本次 guard 声明的 6 个生产路径、metadata tests、本文；最多修改 UI 4 个文件/provider 6 个文件，不动布局、PC、宿主纠错或依赖。
- 验收/回退：状态切回保留且显式刷新可替换，异步与来源限制无回归；海报、副标题、简介/现有评分恢复，缺字段优雅隐藏；聚焦测试和 Mobile/Leanback ARM64 构建，5557 同场景前后捕获，不保存匹配；独立提交及恢复标签，不 push。
- 验收结论：UI run 2/3 与 providers run 1/3 均由 Lead 独立审查接受。首轮双 ARM64 build successful 2m43s，10 类 131 测试全过（provider 54、模型3、状态/卡片11、入口/session63），日志 ~/.cache/webhtv-inline-device/match-state/build.log。视觉审查发现副标题混入简介造成重复评分/简介挤占，已回交原 UI 子任务修复；新增接线 red 5测试/1失败，修正后 green12/12。最终双 ARM64 重建 successful 1m26s，受影响状态/UI测试12/12，日志 card-rebuild.log；未重复未受影响的 provider/session 测试。
- 实机证据：仅 192.168.50.3:5557 两次 install -r，未清数据、未选候选改匹配/季度。两京十五日/1920×1080/同主题：before-results.png/xml 搜索2条、无海报、简介只有TMDB；before-return 切回为空。after-results/after-return 证明 TMDB2条保持，after-douban/return-douban 与 after-bangumi/return-bangumi 证明豆瓣1条、Bangumi10条的 query/status/可见候选均无需重搜且完全一致。最终 final-results.png/xml 显示海报、副标题“剧集 · 2026-11-20 · 评分 8.2 · TMDB”和独立完整简介，无重复评分/可见裁切；卡片外背景随原生详情自动更换，尺寸/主题未变。全部证据位于 ~/.cache/webhtv-inline-device/match-state/。
- 验证边界：手机端通过构建及接线测试，未操作手机真机；原生选择后的持久匹配/季度修正本轮未人为执行，既有63项入口/session测试覆盖接线。无新增逐条详情请求，缺失简介/评分保持空；没有剩余已知范围内缺陷。
- Recovery anchor：目标搜索状态与卡片内容恢复已实现并通过验收；全部13个变更文件均在本 guard 范围，起点1065e9da5a8c、初始无脏文件；状态只保留本次对话框生命周期，兼容四参Candidate，PC只读，播放/宿主/layout未改。回滚使用原恢复点 recovery/META-3E-MATCH-ENTRY/20261205190935-1065e9da5a8c；下一步：task_guard finish 原子提交并生成 META-3E-MATCH-STATE 恢复标签。

### 手动匹配多来源相似度排序（META-3E-MATCH-RANK）

- 完成目标：TMDB、豆瓣、Bangumi 手动搜索候选共用既有原生 TMDB 名称/年份排序，而非直接照 provider 顺序显示；现有搜索快照、海报/简介、可用性、原生选择回调不变。
- 根因与既有标准：MetadataRepository.java:103-111 去重后保留来源顺序；MetadataMatchDialog.java:201 原样转交搜索结果。TmdbMatcher.java:200-250 已实现简繁/标点/大小写归一的标题相似度优先、匹配年份距离、较新年份及地区/评分同分规则。候选未携带地区数据，保持中性，不编造。
- 最小方案：只开放现有三参数排序方法给同包候选适配器；候选投影成临时 TmdbItem，年份/评分提供给既有算法，再按对象身份映回原 Candidate（不改 ID/海报/副标题/简介）。显式 Query.year 优先，缺失时沿用关键词年份。评分统一10分尺度。仅手动对话框调用，repository 自动选择/缓存契约不变，不增加请求。无变化无法满足用户；复制算法会漂移，故采用既有排序实现而非新设计（局部修复，免外部研究）。
- Scope：ui/helper/TmdbMatcher.java、ui/helper/MetadataCandidateRanker.java、ui/dialog/MetadataMatchDialog.java、test/ui/helper/MetadataCandidateRankerTest.java 及本文档，最多5文件；quick-fix，初始干净。当前20:14 CST，目标20:24 CST，开发/定向测试约5分钟、构建/5557/提交约5分钟。
- 验收：每来源乱序候选的精确名称优先于模糊名称；同名按年份精确/相近/未知排序；关键词年份回退；简繁归一；评分同分与稳定顺序；保留原对象及输入，空/缺失数据安全；手动窗口在 state.complete 前排序、旧请求 guards 不变。聚焦新测试和原生 matcher/state/provider 相邻回归；双 ARM64 增量构建；仅5557 install-r，无清数据/修改匹配。
- 验收结果：8个新排序/接线测试在仅保持原顺序时全部按断言失败（red.log），复用原生排序后通过；Mobile ARM64 聚焦44测试全部通过：新ranker8、原TmdbMatcher7、简繁5、MatchPolicy4、窗口5、状态7、Repository8。Mobile/Leanback双ARM64构建成功（2m2s），git diff --check通过，日志 ~/.cache/webhtv-inline-device/match-rank/green.log。独立检查生产变更仅同包三参方法可见性、35行候选适配器、窗口一处导入与排序调用；原生算法本身和自动匹配均未修改。
- 实机：仅192.168.50.3:5557 install-r成功，保留数据/匹配；两京十五日 Bangumi 搜索10条，before-bangumi.xml 首位无年份电影，after-bangumi.xml/png 首位为“2026-11-20 · 影视 · Bangumi”，正确的同名/年份条目前置。切TMDB再回Bangumi后 after-return.xml 的query/status/title/subtitle/overview/poster与搜索后完全一致，原状态缓存无回归。截图为逻辑验收记录，布局未改变。候选完整乱序矩阵/名称年份优先级由上述确定性测试覆盖，不把单一实机样例当作所有来源线上结果的证明。
- Recovery anchor：dev2 起点251c621c1b3c3923f088b4244396cd7f04e37b27；guard META-3E-MATCH-RANK 活跃；5个任务文件已完成并通过上述 gate，无已知范围内缺陷。当前20:24 CST，完成目标实现，手机端未做真机测试，未人为修改原生持久匹配。回滚 recovery/META-3E-MATCH-STATE/20261205200019-251c621c1b3c；下一步：task_guard finish 原子提交/恢复标签。
