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

## Recovery anchor

目标/验收：两端详情+播放集级匹配，顺延/撤销/持久化且播放事实隔离；**已验收PASS**。
当前：最终生产与fixture验证通过，23个task-owned文件待guard finish；初始dirty保留。没有未处置产品缺陷。
证据：core24；宽定向121/18；最终相关16/6；最终phone3/3+TV3/3及After截图，路径见上。
下一动作：执行一次task_guard finish，生成原子commit与唯一annotated recovery tag；然后只报告结果。
