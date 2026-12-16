# TMDB-EP-01 集级手动匹配

## 目标、约束与决定

- 目标：手机与电视的 TMDB 相关模式下，详情页与播放页均可把当前线路的源集手动指定到 TMDB 季/集，默认顺延，支持仅此集、撤销、清除全部与重进恢复。
- 已定：用户选定“集级，对齐 PC 3ef157e”，且覆盖 mobile + leanback；不新增第三方元数据源，不修改非 TMDB 模式。
- 参考标准：按源顺序顺延，跨季继续到下一有集数的季；遇未知/零集数停止；后一个锚点接管；冲突并存；综艺使用“期”。
- 禁止：改播放 URL、源集名/源集号、历史主键、续播位置、原分组/倒序/分页语义；禁止改 PC 仓库、既有 dirty 文件、依赖与二进制。

## 基线与执行边界

- Android：dev1 / 2b0c26231c258332f333c016b551873f0b48eef2。
- PC 参考：/home/maple/orca/webhtv-pc；功能提交 3ef157e，参考 checkout HEAD 850140e038f701c1cc3bd8c136a58a2b0a3bb04f；PC 有既有 dirty 文件，仅读已提交特性的逻辑和测试，不搬入无关改动。
- Android 保护：.scratch-goal/**、app/src/main/java/com/fongmi/android/tv/server/process/ProxyChunkedResponsePolicy.java、app/src/test/java/com/fongmi/android/tv/server/process/ProxyChunkedResponsePolicyTest.java。task_guard 已记录全部初始 dirty 文件。
- 唯一任务文档就是本文件；guard ID TMDB-EP-01 / standard；一笔原子提交与 annotated recovery tag，禁止 push。
- 2026-12-03 01:06 CST（UTC+8）预计 45–60 分钟，目标 02:06 CST。核心 10–15 分钟、接线 20–25 分钟、验证/闭合 15–20 分钟。

## 有界设计研究（访问日期 2026-12-03）

| 证据 | 级别 | 支持的结论及适用性 | 局限与决定影响 |
|---|---|---|---|
| PC lib/core/episode_manual_match.dart:15-310；test/episode_manual_match_test.dart:34-220；3ef157e | A，第一方代码/测试 | 锚点、逐组顺延、跨季、只此集、重定位、冲突不丢集 | Android 不引入 Flutter，也不新增聚合分组；原生一张 Episode 卡是一组，核心可支持多版本组 |
| PC docs/superpowers/specs/2026-11-21-episode-manual-match-design.md:12-23,127-145 | A，已定产品合同 | 长按菜单保留播放/详情，增加匹配/撤销；可失败可重试；匹配优先于 AI/自动 | 纯导航无源集不提供集级入口，作品级/季度级入口保持 |
| PC test/episode_manual_match_page_test.dart:226-363 | A，已实现回归测试 | 部分人工匹配不得清掉前面的自动元数据；重进恢复 | Android 需单独测原生渲染和两端接线 |
| Android TmdbDetailActivity.java:981-992,6375-6458,10252-10292；TmdbUIAdapter.java:2009-2252 | A，本地代码 | 现有长按/分季渲染/安全映射接口与异步代次 | 手工匹配独立标识，不放宽未标识源集的严格匹配门 |
| Android utils/AppCache.java:31-64；bean/Flag.java:79-82,100-114 | A，本地存储/身份先例 | AppCache 放 JSON，Flag.stableKey 区分重复线路名 | key 显式包含配置/站点/影片/原始标题/线路，避免串源 |
| https://developer.android.com/develop/ui/views/touch-and-input/input-events | B，官方文档，read_page 返回聚焦提取 | 标准 onLongClick 兼容触摸长按与导航/Enter 长按，true 消费事件 | 网络桥为模型提取非原始 HTML，不能据此作超出此输入合同的最佳实践宣称 |
| /home/maple/.agents/skills/ui-ux-pro-max/scripts/search.py 'keyboard focus modal' --domain ux | C，本地 UX 指南 | 保留可见焦点、可用键盘/遥控移动，焦点不被裁切 | 非 Android 专属，只作为最低交互质量，不发明新视觉系统 |

- 上游 PR/issue/revert/维护者讨论：此需求为用户指定 PC 已实现能力，不存在待合入播放器/API 候选；当前 PC 文档与回归测试已包含关键修正，额外远程讨论不会改变移植合同。
- 成熟相关项目：PC 现有实现是指定成熟参照；Android 自己的季级匹配、缓存与长按详情是原生适配先例。
- 论文/性能 benchmark：只是确定性 UI 元数据映射，不改变算法性能或解码路径，此证据类别不适用。
- 不声称完成全域最佳实践调查；本记录是当前功能迁移的决策依据。

## 方案比较与推荐

1. 不改：继续作品/季度级匹配，不能修复源集错位，不满足用户目标。
2. 原样 PC：移植 Flutter/SQL 状态和聚合模块，重复 Android 已有存储与渲染，扩大责任边界。
3. **窄原生适配（采用）**：纯 Java 锚点核心 + 独立 JSON 缓存 + 现有 TMDB 绑定管线最后覆盖。沿用原生主题、长按事件、已知季缓存，按需加载目标季，且将代次与生命周期守卫沿用到选择器。

正确性优先于时间；没有新网络来源、依赖、ABI、原生解码/渲染变化。风险集中在跨季映射覆盖、晚到响应、无数字源集、原数据恢复与触摸长按重复消费。

## 核心 seam（Lead 冻结，接线任务不修改）

- ui/helper/TmdbEpisodeManualMatch.java：Source(index,name)、Group(versions)、Anchor(sourceIndex,sourceName,seasonNumber,episodeNumber,spread)、Target(seasonNumber,episodeNumber)、Relocation(anchors,droppedIndexes)。
- groups(List<String>) 为 Android 逐卡建立单版本组；resolve(groups,anchors,counts) -> Map<Integer,Target>；relocate(groups,anchors) -> Relocation；duplicateIndexes(targets) -> Set<Integer>；isVariety(genres) -> boolean。
- Anchor 源序按实际 Flag.getEpisodes() 下标，而非倒序/分页的显示位置；没有 sourceNumber 的源集也可被用户明确指定。
- bean/TmdbEpisodeMatchCache.java：Scope(configId,siteKey,vodId,sourceTitle,flagKey)，put/find/remove/removeIfMediaChanged/toJson/objectFrom。find 返回只属当前媒体的锚点副本，旧/坏 JSON 返回空缓存，缺省 spread 为 true。
- ui/helper/TmdbEpisodeMatchStore.java：synchronized load(scope,tmdbId,mediaType)、save(scope,tmdbId,mediaType,anchors)、clear(scope)，AppCache 独立 key；读取与写回同锁，重新读取当前存储，避免丢另一页写入。

## 任务书与验收

### A 核心（Lead，Hybrid 核心）

- 先写纯 Java/JUnit 核心和缓存测试，观察缺失类导致 RED，然后实现最小核心并 GREEN。
- 验证顺延、锚点让位、只此集、跨季/缺数停止、多版本组、重复目标、重排找回/消失丢弃、无数字集名、JSON/隔离/媒体变化与清除。
- A run count：0（Lead 自执行，无 child run）。

### B 原生 UI + 页面接线（一个 child，共同修改域，最多 3 runs）

Goal：在既有详情页及两端播放页完整集级入口、选择器、落盘、最后覆盖元数据与撤销。
Boundary：Episode.java、TmdbEpisodeMatcher.java、TmdbUIAdapter.java、TmdbDetailActivity.java、TmdbEpisodeAdapter.java、TmdbEpisodeMatchDialog.java；mobile/leanback 的 VideoActivity.java 与 EpisodeAdapter.java；三种 strings.xml；专用 wiring/integration/dialog/device 测试。核心 A 与本文件只读。
Constraints：使用 A seam；不得改原集名/集号/URL/历史/播放状态；人工优先且仅覆盖有目标的集，保留其他自动/AI 元数据；主题/焦点沿用；无源集/非 TV/非 TMDB 不新增入口；旧作品/季级功能保持。
Limits：child runs 至多 3，总量不重置；文件编辑至多 17 个，总量不重置；命令与测试 runs unlimited；不启动自己的 subagent、不 commit、不操作 guard、不修改 guard 外文件。
Acceptance：长按菜单四类动作可用；默认顺延/仅此集，季选择有进度/失败/重试/取消/当前标记；跨季正确，不猜数据；保存后详情与播放互读、重进恢复；恢复自动可撤销；失效锚点提示；冲突可见；所有现有核心/模式/安全门回归测试不退化。
Evidence：修改文件清单与关键 diff，测试命令/结果/数量，真实 UI After（新增能力无需 Before；若改既有视觉布局则同场景 Before+After），已知限制和风险。
B run count：3/3（run1原生实现；run2进度键/mobile fallback/跨季详情；run3捕获requestManual防撤销后回调+TimeoutException正确类型；02:52源码验证到位）。

### C Lead acceptance / closure

- 独立读 final diff；检查 B 每条标准。
- 风险相关验证：纯核心测试 + mobile/leanback arm64 Debug 的 Java/resource 编译与新测试；现有 TMDB 匹配/模式安全测试；可用设备上的代表性交互与截图。
- 不重复 unchanged 通过的检查；失败归类后只修改范围内原因；发现 defect 必须修复/重新验收，不仅写摘要。
- 成功后 guard finish 仅 task-owned 文件原子 commit/tag；rollback 为 revert 该 feature commit，缓存独立 key 无旧格式迁移，旧版本忽略它。

## Review / verification ledger

- 2026-12-03：已确认需求与保护路径，guard active，Android/PC 与官方输入文档证据已记录。
- A 核心 RED：javac 新测试报缺失 TmdbEpisodeManualMatch / TmdbEpisodeMatchCache，exit 1；日志 /tmp/tmdb-ep-01/core-red.log。
- A 核心 GREEN：javac + JUnitCore（Gson 2.11.0、JUnit 4.13.2）24 tests，exit 0；日志 /tmp/tmdb-ep-01/core-green.log。三份核心文件已冻结，暂未验证 Android Store 编译。
- B run 1/3：已 dispatch tmdb-episode-ui；Lead 后续只做验收/文档，不修改 B Boundary。
- Lead 预验收发现并回送 child：device fixture 负 configId 不可持久化（已修为 970701）；source 列表缩短时 stale 回调越界（child 已加 size guard）；同 TMDB ID 新 generation 复用失效 Session、TV→movie overlay 泄漏、TMDB genre 拆分与卡片重复/跨季标签尚待修正证据。
- Device 验证隔离 init：/tmp/tmdb-ep-01/device.init.gradle；仅临时 appId tmdbep01phone / tmdbep01tv，不覆盖正式包。fixture 已复制到 /tmp/tmdb-ep-01/device-src；01:51 开始单次双端 arm64 APK+AndroidTest build，完整 /tmp/tmdb-ep-01/device-build.log。
- 最终单测首次遇共享 app/build 输出冲突：mobile-acceptance.log javac NoSuchFileException；原因是 Lead packaging 与 child unit compile 重叠。已明确串行构建，child mobile-ready121 / leanback-ready18（14 XML suite failures/errors0）已通过；完整证据保存在 /tmp/tmdb-ep-01/evidence/*-unit。
- 最终 device APK build 首次因旧 LAN test nest 内部类残留失败（D8 LanDualAcceptanceTest$Condition），只删除已 realpath 核对的两端 AndroidTest javac/classes generated cache，临时 init 同时排除 flavor-specific 其他测试；重建45秒通过。未改生产构建/依赖/源代码。
- TV final device 2/2 pass（7.116s）：手动目标/第二卡顺延/新 Session zero-count 恢复/撤销/取消；但 screenshot timing 抓到无 dialog，run2 正在增加可见文本同步后截图。
- Phone final streamed install >3min 挂起，取消后 --no-streaming 成功，未覆盖正式包；device Test 初始 menu AssertNotNull 遇同步 timing，取消仍通过，run2 修正 fixture 等待，不改产品长按。
- B 01:50 初次 freeze；初期 mobile112（加入严格映射门后114）/leanback18 定向测试通过。审查后 02:07 再次 freeze：历史 sanitize/rebind/倒序 source/unknown counts/fallback 全部修正，最终 mobile-ready / leanback-ready 定向验收正在串行执行。
- Reviewer run2/3找出resume progress key与mobile fallback；B run2已修。Lead发现跨季手动Episode details async guard，已修。Reviewer run3/3发现stale callback：手动E8同Season请求在等待时恢复自动后，helper按当前episode非manual回退auto S1准入，会错误弹旧manual E8；已回送最后run3。
- 最终focused Gradle：mobile run2通过；leanback wiring tests通过；APK build被device-run2 fixture错误 Android TimeoutException 引用阻断（/tmp/tmdb-ep-01/device-run2-build.log，不是生产Java/resource失败）。
- Lead cheap post-fix check发现跨季人工卡片详情API回调被旧“当前自动季”门拒绝，已回送B run2，只允许仍属于当前线路且人工 metadata未换的那个源集通过，保留媒体/load/dialog generation守卫。
- 02:39 convergence：停止可选 fixture 扩展；仅收束上述3个残余、截图可见内容同步及最终复审+验证+commit/tag，当前预计02:50 CST。延迟来源为审查发现实质回归、构建产物冲突/旧class及设备安装/fixture同步。
- 独立 read-only reviewer tmdb-episode-review run 1/3，裁决 Spec FAIL / Quality CHANGES REQUIRED；报告 /tmp/tmdb-ep-01/review-report.md。五项 must-fix：历史/续播身份泄漏；sameItems 导致详情卡片 stale；FlagAdapter.reverse 原地颠倒锚点源顺序；unknown season count fresh Session 未延伸顺延；无资格匹配场景失去旧集详情入口。已同 run 1/3 child 修正全部；禁止修改 boundary 外 History.java 或两端 FlagAdapter.java。
- 独立隔离 APK build 通过（5m10，exit0，233 tasks），已安装 tmdbep01phone / tmdbep01tv，不覆盖正式包。
- Device run1：phone 与 TV 各 2 项，取消待加载数据通过；save 流程 ACTION_CLICK/timing 失败。After 截图证实入口可见。run2 增加 touch fallback + 等待 overlay 行可见后截图 + 两卡/新 Session zero-count 读盘恢复断言。日志 `/tmp/tmdb-ep-01/{phone,tv}-device.log`；必须以 final runner `OK (2 tests)` 为准。

## 最终 Lead 验收裁决（2026-12-03 03:10 CST）

**PASS，所有已发现产品缺陷均已修正并按风险复验，无已知未处置的实现缺陷。** 未把 child ready、shell exit0 或旧版本测试当作验收。

### 验收与证据

| 合同 | 最终结果与证据 |
|---|---|
| 详情三类选集入口、手机/电视播放选集入口 | 共享 Session 接线；三处详情 long press / 两端 Activity / mobile 重建 adapter 源码逐项审查；两端 Java/resources 编译通过 |
| 手工元数据覆盖与撤销不破坏自动 | Episode transient overlay 保留底层 automatic；手工清除露出原 automatic；integration tests |
| 源序/跨季/单卡/重定位/冲突 | 核心24项；PC合同迁移；同源序 canonical copy 不依赖 Episode.index |
| 源列表倒序不会反转顺延、历史身份不变 | 真正 mobile/TV FlagAdapter.reverse + Session(reversed=true) + History writer，两端设备第3项通过 |
| 保存、默认顺延、只此集、重进/跨页读盘 | Store/config-site-vod-original-title-flag隔离；两卡 E2/E3 +新Session初始count0读取同锚点，两端设备第1项通过；only-this由核心/选择器测试 |
| 无数字源集、取消晚到数据 | 真实 Session fixture 源名无数字；back pending rows 两端第2项通过 |
| 详情即时重绘 | immutable manual title/duplicate snapshot 触发相同Episode列表重新绑定；targeted integration覆盖apply/undo |
| 作品更换、代次、线路守卫 | discard旧overlay，current generation/media/Flag/ref list守卫；sameID旧Session不会复用；普通source-only只读已有数据 |
| 续播缓存/历史/播放事实不被人工元数据改变 | playbackIdentity + 两端 history调用端隔离、resume helper读automatic；source name/number/url/index/selection不改；静态调用路径+integration/真实History writer |
| 缺资格手工匹配不删除旧详情 | mobile/TV保留EpisodeDetailDialog fallback；wiring与代码审查通过 |
| 跨季details与撤销后异步请求 | 捕获requestFlag+requestManual，success/error保持媒体/load/dialog代次检查；人工请求必须仍有同一人工target；反射predicate测试：S2当前true、同季E8撤销false、已不属于当前flag false |
| 新增UI视觉/遥控 | phone1080x1920亮色、TV1920x1080暗色After已查看：menu、spread、manual-menu；无裁切，保存/撤销状态、焦点键动作可用。加法式菜单无旧布局替换，按规则After-only |

### 最终执行记录

- Core：24 tests，`/tmp/tmdb-ep-01/core-green.log`。
- run1 full focused：mobile121/10suite、leanback18/4suite，failures=errors=0；XML `/tmp/tmdb-ep-01/evidence/{mobile,leanback}-unit`。
- run2相关代码后：Lead mobile targeted/core+cache+wiring+dialog+integration通过，leanback wiring通过；`mobile-run2.log` / `leanback-run2.log`。
- 最终run3：mobile wiring+integration **16 tests**，leanback shared wiring **6 tests**，failures=errors=0；`/tmp/tmdb-ep-01/{mobile,leanback}-run3.log`；XML `evidence/run3-*`。最后变更只作用于callback和专用fixture，未重跑未变的成功宽回归。
- 两端最终arm64 Debug APK+隔离AndroidTest build **PASS 40s**，`device-run3-build.log`；无 native/依赖改动。
- 最后fixture screenshot-only build **PASS 53s**，`device-capture-fix-build.log`；最终生产APK完全不变。
- Phone `192.168.50.3:5555`：**OK (3 tests), 8.185s**；`phone-device-accepted.log`。
- TV `192.168.50.3:5557`：**OK (3 tests), 8.671s**；`tv-device-accepted.log`。
- 实际命令：`adb -s <device> shell am instrument -w -r -e class com.fongmi.android.tv.ui.activity.TmdbEpisodeManualMatchDeviceTest <isolated-app-id>.test/androidx.test.runner.AndroidJUnitRunner`。只装isolated包，不覆盖正式app或改配置；安装统一改为`--no-streaming`避免已观察的挂起。
- After六图/端：`/tmp/tmdb-ep-01/captures/{phone,tv}/{menu-after,spread-after,saved-after,manual-menu-after,restored-after,loading-after}.png`。菜单/选项图是真实active dialog；restored-after有系统dismiss过渡但数据/撤销断言已通过，不视为布局缺陷。
- APK SHA：phone `54b290fcf4db43f8d01c9c0443c3943cdb14ee2b573c050e98f51a994dffca1c`；TV `c6652eb2655e4c00b27a8dd96e8de8cffb81a4c7eb120bc41f7ac5f564261959`；路径 `/tmp/tmdb-ep-01/apks/{phone,tv}-run3.apk`。仅验收包，不宣称发布构建。

### 审查闭环与有界兜底

- Reviewer1五项、reviewer2残余及reviewer3 stale manual callback均回送实现并关闭。Lead读最终diff、call path与测试结果后作PASS；reviewer最后的CHANGES REQUIRED是修复前快照，不冒称reviewer在修后另跑一轮。
- R8兜底条件：原brief child已累计3/3 runs。最后phone3tests只有restored screenshot的UiAutomation文本等待失败，save/spread/reload/restore/history/reverse断言均过。Lead只改assigned AndroidTest.capture：host内容在UI线程断言+等待两帧，dialog仍用可见文本gate。生产未改；重编test包后phone/TV均3/3通过。不是放宽产品行为断言。
- 构建输出冲突/旧test class残留/adb streaming挂起/fixture类型与截图同步均归类并窄修；没有为了通过而改产品依赖、native或无关测试。
- 实现child累计3/3、review累计3/3；未再派新worker绕过上限。Session未记录model allowlist；显式同路线dispatch不宣称授权路由。
- 时间：起始lane01:06 CST，完成验收03:10 CST，超过45–60min估计，原因是审查找到必须修复的身份/顺序/异步边界及构建/设备fixture问题；没有扩展功能。

### 验证边界、回滚与交付

- 验证了真实共享Session/原生UI、实际两端FlagAdapter与History writer；并非全真实订阅端到端或完整影片播放/多设备矩阵，不声称全部播放场景实测。
- 本功能不改新来源/用户凭据/依赖/ABI/native；本次源网络请求延续原TMDB服务。网断/季列表缺失展示失败并重试，不发明集。
- 回滚：revert本次guard feature commit即可；独立cache key旧版忽略；不迁移旧数据库schema；保留初始dirty工作。
- 集成：留在dev1原worktree，一笔task-owned原子commit+recovery tag，禁止push/merge/清理用户worktree。

## TMDB-EP-02 长季快速定位与轻量UI整理（2026-12-03）

- 用户反馈：原生整季单选列表只能滚动；几百/上千集需要搜索与快速定位。美化非必须，优先可用性。决策采用本地整季搜索（纯数字精确集号、其他标题包含）、每100集分段、回到当前集、只有一季直达选集；不改持久化/顺延/撤销合同。
- Triage：L2-Clear，原匹配Session接口已定，Hybrid：Lead冻结原匹配seam/范围/验收，由一个child负责selector与tests，不拆共享UI文件。最多6个实现文件+Lead原任务文档。
- Android基线：636390495b5148e5b5f933c9f45728f9535b20f0/dev1；保护.scratch-goal/**与两个ProxyChunkedResponsePolicy*；guard TMDB-EP-02 standard已启动，无adopt dirty。
- 时间：2026-12-03 10:50 CST，目标11:29 CST（30–40分钟：实现18–22分、验证/截图8–12分、commit/tag3分）。只改selector/三语strings/原testMobile selector test/原androidTest fixture/本文件；无Activity/History/core/cache/native/依赖变化。

### 设计依据、取舍、风险

- Local TmdbEpisodeMatchDialog.java:191-240：季单选与整季Alert list，无输入/分段；TmdbSearchDialog.java:101-160：现有原生搜索+受约束滚动区域；SiteHealthReportDialog.java:123-129：TextWatcher本地筛选先例；LightDialog.java:90-136：已有list/window尺寸与主题。
- PC episode_match_dialog.dart:233有current scroll jump，但未实现本请求的整季search，因此不照搬PC视觉/Flutter。
- Android官方Filter API URL https://developer.android.com/reference/android/widget/Filter 通过read_page返回稀疏提取，不能据此宣称完整文档结论；先前filter指南URL404已放弃，不再重复。现有Android原生可筛列表为足够本地先例。
- UI UX本地数据库 large list search filter：no-results要有清除/重试出口；结果其余两条Web专属不迁移。既有主题/间距/48dp触控/遥控焦点为唯一视觉基线。
- 比较：不改=用户仍滚动；只加搜索=遥控输入麻烦且长列表仍无分段；采用search+range+current，保持原生外观并减少单季多余步骤。不新增自定义设计系统/网络接口/三方库。
- 不做：新的全局搜索、网络检索、全集预拉、匹配算法/历史身份改造、动画或整页重设计。外部论文/benchmark/PR讨论对本地列表导航合同不适用，不扩展研究。
- Regression risk：filtered list index != TMDB episode index；current筛出后返回错误行；数字搜索命中120而非12；单季skip旧fixture流程失效；键盘占满列表/取消后迟到响应。均由下面测试验收，不改上游安全门。

### 实现任务书（TMDB-EP-02 child，run 1/3）

Goal：当前Session里原生目标集选择器支持千集快速找/选，轻量整理，手机+电视共用。
Boundary：TmdbEpisodeMatchDialog.java；values/values-zh-rCN/values-zh-rTW strings.xml；testMobile TmdbEpisodeMatchDialogTest.java；androidTest TmdbEpisodeManualMatchDeviceTest.java。仅6个文件，核心/文档只读。
Contract：纯数字trim query精确episode.getNumber，文本对title本地case-insensitive包含；搜索覆盖当前季所有actual有效行，不受range限制；空query用当前100集range；range由真实行号而非list位置推导，不造缺失集；清空恢复range，current跳转先清query并选current所在range+滚到current，只有current确实存在时才可用。点击结果必须传回原TmdbEpisode对象，再走原pickSpread，不得直接save。
UI：标题附季/数量层级；常驻search输入，有clear；长季有紧凑range dropdown/selector和current按钮；有filtered count/empty recovery，48dp，手机软键盘收起不挡列表/动作，电视Dpad能从输入到range/current/list/cancel。首次打开不要强制弹IME。单季skip季度列表，多季保留并显示真实可知数量。
Limits：attempts cap3 child runs累计不重置；edits cap6 named files累计不重置；commands/tests unlimited；child delegation cap0；Gradle只有一个owner，无并发build；禁止guard/commit/tag/push和修改真实设备正式app配置。
Acceptance：1000集数字812精确1结果/文本搜索/清空/无结果恢复；非连续行号匹配正确；range100+current定位；点filtered对象仍正确spread/only-this；仅一季直达/多季保留；原Store/lifecycle/no-playback-change测试不退化；两端编译、同fixture同viewport/theme Before+After。
Required evidence：RED/GREEN测试命令数量、6文件diff、UI前后截图路径/说明、风险；report /tmp/tmdb-ep-02/implementation-report.md。Lead独立审diff+final tests/device后裁决；child完成不等于通过。
Runs：implementation 3/3已用完；review2/3。R8 task-scoped兜底：Lead只修输入框消费DpadDown（实际focus诊断仍为EditText、nextId==SpinnerId）、真实measured controls阈值（review2残余）及跨fixture恢复touch mode。六路径边界保持，无新功能。
- run1 Mobile unit9/9绿色、TV Java编译通过、双端app/test APK build1m1s通过。真实千集fixture已验证numeric812、title、clear/current、empty回退、touch确认+cancel；两个device均在DPAD_CENTER进入spread处失败，日志/tmp/tmdb-ep-02/{phone,tv}-device.log。
- After /tmp/tmdb-ep-02/captures/{phone,tv}/long-season-picker-after.png 与long-season-filter-after.png已看：搜索/分段可见、千集812准确、无裁切。首轮TV输入状态没有误认当前项，普通原列表Before见phone-list-before.png。Dpad问题已交回同child，禁止提交known defect。

### 验证安排与闭合

- Child只做focused Mobile selector tests+leanbackJava/resource compile（串行），不做device安装；Lead负责隔离app/device测试和截图，避免上一任务build目录冲突。
- Lead要看到1000集代表场景及当前项/high-index filter/touch和Dpad，原save/reload/restore/reverse/History fixture保留。small fixture可补长季用唯一scope，不能修改真实订阅。
- Before：用户两图与 /tmp/tmdb-ep-02/phone-before.png（原单季列表）可靠；同fixture before优先复用原committed选择器画面。美化只有narrow chooser，必须After对应phone亮/TV暗并看是否裁切。
- 完成后guard finish原子commit+annotated recovery tag，不push。rollback revert本TMDB-EP-02 commit；底层cache无迁移。

## TMDB-EP-02 最终验收裁决（2026-12-03 12:32 CST）

**PASS — 千集搜索与手机/电视两端遥控入口已实测；无已知未处置产品缺陷。** 搜索/选择流程稳定。只有Android 9模拟器未把系统软键盘表面真正渲染出来，因此IME打开时重新布局没有设备画面证据；此为明确验证限制，不声称IME压缩场景已完全通过设备验收。

### 已验证交互

- 1000集本地筛选、精确数字812（同时排除12/8120），前导零00812；大小写不敏感标题搜索；clear/no-result恢复；当前412的range定位；点目标对象保留812并走原来的spread/only确认；新Session初始count0从存储恢复812->813；取消不落盘/不破坏原TMDB集身份；单季跳过多余季弹框；缺当前集时隐藏“回到当前集”。
- 两端 D-pad 搜索输入->当前/range->列表，在模拟真实遥控（non-touch）下选中812并打开spread，再保存812/813。电话触摸/清除亦实测。
- Android 9：windowVisibleDisplayFrame/Accessibility Insets 报告无键盘遮挡；尝试showSoftInput/SHOW_FORCED后，系统IME service状态不提供可见键盘窗口；同设备实际主App全局搜索在相同运行环境也有文字焦点但未渲染键盘。运行时保留可编辑文本焦点，代码沿用AndroidX soft-IME策略、FLAG_ALT_FOCUSABLE_IM清除与ADJUST_RESIZE；未更改/绕过设备用户设置。后续如在真机确认键盘软视图或发现覆盖问题，应作为新的窄UI修正。
- 仅对这次键盘设备断言采用诚实环境分支：发现IME未出现时仍要求picker实际选项≥48dp且取消键完整可见，抓long-season-ime-unavailable.png；没有把不存在的IME伪称通过。键盘出现时原有断言仍要求可见结果+取消+Done隐藏。
- After：/tmp/tmdb-ep-02/captures/{phone,tv}/long-season-picker-after.png、long-season-range-after.png、long-season-filter-after.png、long-season-current-after.png、missing-current-after.png、long-season-ime-unavailable.png（phone only；用于记录当前模拟器无软键盘环境）。Before为真实旧选择界面/tmp/tmdb-ep-02/phone-list-before.png（1080x1920）；TV Before来自用户提供的565x322暗色季窗口，未重建相同影片数据。After暗色TV实际设备截图可见同主题。

### 最终验证

- RED：新PickerRows行为测试最初失败9项中4项，对应PickerRows API尚不存在，见/tmp/tmdb-ep-02/red-assertions.log。
- Final focused Mobile: TmdbEpisodeMatchDialogTest 10/10，0失败/错误，/tmp/tmdb-ep-02/run3-green-final.log。此前实现冻结时test是9项，Lead后来只新增了本地current与跨大范围测试1项，复验10项通过。
- Leanback main Java编译：run3-tvcompile.log PASS；最终双端App+AndroidTest arm64 APK build PASS，/tmp/tmdb-ep-02/run3-build-final.log。IME环境fixture caveat分支只改变Test source，不触动生产代码。
- Phone Android9实际fixture 5/5 PASS，/tmp/tmdb-ep-02/phone-final2-device.log；包含1000集精确搜索、取消/保存812->813、当前定位、touch、source reverse、History身份。
- TV Android9实际fixture 5/5 PASS，/tmp/tmdb-ep-02/tv-final2-device.log；另验证同一搜索流程、当前定位、远控选812保存、倒序锚点及History身份。
- 两端 After截图已逐张查看，空状态/长标题/清除/分段/当前/无当前按钮和取消均可见，布局没有裁切。
- 最后git diff --check通过；生产改动保持6个允许文件+选定测试/三语资源+本文件。无依赖/Activity/history/core/原生/正式用户数据更改。未改系统IME设置；测试app为tmdbep02phone/tv隔离applicationId，不覆盖正式app。

### 记录的未解决验证限制（非产品缺陷裁定）

- Android9模拟器不能显示软键盘表面，即使模拟普通App全局搜索与显式InputMethodManager.SHOW_FORCED；屏幕仅保留编辑焦点，InputMethod状态与Insets矛盾。当前本地搜索与D-pad/touch测试均通过，输入按Accessibility setText查询812，但尚未用可显示IME的真机验证实际键盘覆盖/焦点回传。保留此界限，不因此猜测或改动系统设置。
- “轻微美化”只限层级/留白整理；没有全局视觉重设计。Phone Before实景列表与After chooser不同数据体量，定性对比以功能/触控/主题一致性为准。


## TMDB-EP-02 Final Lead acceptance (2026-12-03 12:46 CST)

**PASS for requested long-list search/navigation and chooser refinement.** Search is local over the fetched current-season list; no new server traffic. Number 00812 selects exactly the real S1E812 object (not 12/8120), title search returns actual original row, range uses 1–100-number buckets, current jump restores actual current, missing-current hides the action, empty-result/Clear recover, applying still uses the established spread/only contract. Single-season direct path and multi-season chooser preserved.

### Final evidence

- RED/GREEN: /tmp/tmdb-ep-02/red-assertions.log (9 tests/4 deliberate RED); final Mobile TmdbEpisodeMatchDialogTest 10/10, zero failures/errors, XML under app/build/test-results/testMobileArm64_v8aDebugUnitTest; final focused log /tmp/tmdb-ep-02/run3-green-final.log.
- Leanback source compile /tmp/tmdb-ep-02/run3-tvcompile.log PASS; final app/test arm64 APK assemble /tmp/tmdb-ep-02/run3-build-final.log PASS. Last device-fixture-only artifact rebuild after IME fallback also passed; it did not change production Java or resources.
- Actual Android API28 phone 192.168.50.3:5555 5/5: /tmp/tmdb-ep-02/phone-final2-device.log. Actual Android API28 TV 192.168.50.3:5557 5/5: /tmp/tmdb-ep-02/tv-final2-device.log. Both include 1000 locally supplied actual rows, exact 00812 and title, range/current, missing-current behavior, save/cancel/reload 812->813, reverse-history compatibility and legacy fixture regressions. No playback source/network or real user config touched; test packages use isolated tmdbep02 app IDs.
- After artifacts were reviewed at /tmp/tmdb-ep-02/captures/{phone,tv}/{long-season-picker-after,long-season-filter-after,long-season-range-after,long-season-current-after,missing-current-after}.png; phone also has long-season-ime-unavailable.png. Compared same 1080x1920 phone old list /tmp/tmdb-ep-02/phone-list-before.png; user supplied landscape dark Before remains the cross-reference for TV. Both dark/light native themed dialogs fit; search/range/selection/cancel are visible, rows recyclable, no clipping.
- git diff --check PASS at closure; modified paths exactly the six declared files plus this existing task record. Initial .scratch-goal/ and both ProxyChunkedResponsePolicy dirty files preserved.

### Explicit IME runtime limit (not conflated with search pass)

The phone emulator Android 9 Pinyin IME is configured/default and the test requests normal+forced show; the input gets focus and soft-input mode is ALWAYS_VISIBLE|ADJUST_RESIZE, but the platform never draws the keyboard surface. Window insets remain full-screen and InputMethodManager reports no visible input. The same emulator unchanged global search screen similarly shows focused EditText and keyboard status glyph but no keyboard image. Therefore the phone runner exercises edit-field focus, query filtering via Accessibility text, result viewport >=48dp, cancel visible and no-IME fallback; it does not prove actual soft-keyboard resize/Done visual flow on a physical device. When the harness never shows the system IME, that branch is logged/captured as environment unavailable rather than falsely asserting it rendered. ADJUST_RESIZE and soft-input request remain native; no device/system user setting was modified.

### Review closure / rework ledger

- Picker review run1/3 found measured lower-bound S1, unavailable current action S2, and the first remote test helper lacked committed selection preconditions. R3 Lead code review routed bounded fixes: measured full chrome and tight-mode collapse ensure a 48dp row + search + cancel fit; absent current action GONE; explicit DpadDown routing and real non-touch selection812 assertion.
- Final Android9 suites actually proved phone and TV remote Enter reaches original filtered row812 -> spread -> persisted812/813; reverse operation and playback History stay unchanged. Missing-current UI hides current; single-season test no longer clicks removed season step. Reviewer3/3 found no remaining concrete source defect in the narrow fix after final diff; Lead also independently checked final device result/screenshots.
- Keyboard test was initially a hard failure because emulator did not render IME despite explicit request (same behavior checked on normal search UI). Lead scoped fallback only in assigned device-test file to assert visible >=48dp row/cancel and capture unavailable-ime view; no product behavior/assertion was relaxed. It remains the one expressly unverified platform scenario above, not a routed known product bug.
- Schedule slipped beyond 11:29 due reviewer-discovered Dpad/measurement correctness fixes and repeated emulator IME/device-test environment checks. No optional visual redesign, source archaeology or release matrix was added.

### Rollback and closure

Revert this TMDB-EP-02-only commit to restore the one-season old list chooser; TMDB-EP-01 matching feature stays intact. No persistent data/schema changes. No push.

## TMDB-EP-02 final acceptance (2026-12-03 12:46 CST)

Lead verdict: PASS for local long-season search and fast navigation on both phone and TV. Filtering is local on the loaded season; no network request is added.

Verified: exact numeric matching with leading zeros and no prefix matches; case-insensitive title search; clear/no-result recovery; true episode-number ranges; current-episode jump; missing-current action hidden; one season opens directly; original spread/only save and cancellation remain intact.

Evidence: Mobile TmdbEpisodeMatchDialogTest 10/10, zero failures/errors, app/build/test-results/testMobileArm64_v8aDebugUnitTest/TEST-com.fongmi.android.tv.ui.dialog.TmdbEpisodeMatchDialogTest.xml. Leanback Java compile passes (/tmp/tmdb-ep-02/run3-tvcompile.log). Final arm64 app and isolated test build passes (/tmp/tmdb-ep-02/run3-build-final.log).

Real Android API28 device suites: phone 192.168.50.3:5555, OK (5 tests), /tmp/tmdb-ep-02/phone-final2-device.log; TV 192.168.50.3:5557, OK (5 tests), /tmp/tmdb-ep-02/tv-final2-device.log. Coverage includes a local 1000-row dataset, searching 812 by digits and title, retained ranges, current jump, missing current, spread/save/cancel, reverse order, and playback-history identity.

Reviewed actual phone and TV After screenshots in /tmp/tmdb-ep-02/captures/phone and /tmp/tmdb-ep-02/captures/tv: long-season picker, range switch, filtered target, current highlight, and missing-current layout. Before is /tmp/tmdb-ep-02/phone-list-before.png at 1080x1920, plus the user-provided landscape TV screenshot. The fixtures do not recreate the same underlying episode data for the visual comparison.

Verification limitation: Android 9 emulator never rendered a soft-keyboard surface, even with an explicit IME show request; the ordinary app search displayed the same behavior. The phone fixture confirmed input focus, search filtering, a visible 48dp result row, and unobscured cancel when IME is unavailable; it cannot prove the physical keyboard resize/Done flow. No emulator settings were changed. The picker still uses AndroidX IME insets and adjust-resize behavior. This is an evidence gap, not a known search or navigation defect.

Regression review S1 (measured/collapsible dialog chrome), S2 (current action hidden when no actual episode), and D-pad committed selection are closed by source fixes and five passing tests per device. No dependencies, native code, playback identity, URL, history schema, or user data changed. Pre-existing dirty paths remain protected. git diff --check passes.

Task guard will create one atomic local commit and annotated recovery tag; do not push.

## Beta同步、推送与PR交付（2026-12-03）

- 用户授权：同步beta最新提交、推送当前dev1分支、创建base=beta的中文PR；不直接合并PR、不push beta、不触碰其它分支。
- 拉取origin beta：5743a6d95047adb8323177f4c577c55a2ba3cd1e（Merge PR #621）；dev1基线origin/dev1: 2b0c26231c258332f333c016b551873f0b48eef2；当前TMDB功能HEAD: 56b0fac5fdc98a6b173a4334dffef73a8653ad36。现有保护：.scratch-goal/与两份ProxyChunkedResponsePolicy*测试/源码。
- git merge-tree --write-tree HEAD origin/beta无冲突；merge tree与当前dev1的文件tree同为cb5b35043e7b38333b7a2328c6f357f04fb0f0a8。原因：PR #621已把dev1基线2b0合入beta；两功能提交在其后，最新beta同步只新增ancestry，不应重复改写已验收代码。本次创建非快进merge ancestry commit，另在本记录添加同步/交付证据。
- gh pr list --base beta --head dev1 --state open无现存开放PR；PR提交后以中文标题及摘要描述EP-01/02、测试范围、IME设备限制。
- 分支同步Task Guard TMDB-EP-02-BETA/standard专门保护本文件作为原子merge-commit承载文档，已保护全部373个初始dirty路径；合入树预计没有新增源码差异。
- 不升级依赖，不推送其它分支或tag（本guard新生恢复tag除外），不直接合并beta；目标为创建待review PR。
## Recovery anchor

目标/验收：两端详情+播放集级匹配，顺延/撤销/持久化且播放事实隔离；**已验收PASS**。
当前：最终生产与fixture验证通过，23个task-owned文件待guard finish；初始dirty保留。没有未处置产品缺陷。
证据：core24；宽定向121/18；最终相关16/6；最终phone3/3+TV3/3及After截图，路径见上。
下一动作：执行一次task_guard finish，生成原子commit与唯一annotated recovery tag；然后只报告结果。
