# META-3D — 通用人物资料与作品预览

> 2026-12-05 12:16 CST：本阶段实现及独立验收完成，进入guard原子提交。整体设计仍缺IMDb/Wikidata；5557仅隔离测试包，未覆盖正式应用。

## 授权、基线与完成条件
用户询问完整元数据/TMDB通用化是否完成，若未完成进入下一步；核对后明确选择“先做通用人物扩展”，手机/TV同步，IMDb/Wikidata后续。现有META-1/2/3A/3B/3C均已提交；全路线尚未完成，故不做最终生产包安装。当前单元完成句：三来源人物资料可在手机/TV通用详情入口按需查看，作品可安全搜索，且来源、匹配、生命周期与播放数据隔离通过验收。

- 基线 dev2 / 1363bc9733c1f2e8d90f732aaa36dd7716188c78；恢复标签 recovery/META-3C/20261205021125-1363bc9733c1。起点干净，无保护脏文件。task_guard META-3D standard。
- 2026-12-05 09:16 CST估时：约2小时20分，目标11:36 CST；方案15分，实现65分，验收45分，收口15分。延误时停止可选扩展，不降低门禁。
- 仅任务guard列出的metadata、三来源/两service、人物panel/session/navigation、三host、专属资源/测试/本文件及META-3C闭环链接。无依赖、锁、native、构建配置改动，不push。

## 决策记录（settled / assumed / ruled out）
- Settled：独立按需人物入口，真实来源人物ID；保留旧TMDB演员行。人物简介、属性、照片、作品预览；双端；作品点击明确“搜索此作品”。
- Existing-standard：遵循PC的字段优先顺序TMDB→Douban→Bangumi，新增PEOPLE字段只支持PRIORITY；面板先选首个允许来源，并可显式切换允许来源。不自动跨源合并人物，来源列表受字段顺序/精确pin提升与总开关约束。SOURCE原始演员字符串不可造人物引用。
- Settled：Douban首批作品50、照片24，明确“预览/部分”；TMDB使用独立无持久缓存的credits/person/images/combined_credits端点，不追加无关字段、不人为截断；Bangumi照片是一张来源头像而非三张尺寸变体，个人/公司/团体保留。无资料时显示缺失，不用同名跨源照片补洞。
- Ruled out：完整片单分页、跨源同名人物合并/搜索、Bangumi虚构角色实体、IMDb/Wikidata、新播放器行为。依据：PC没有可靠身份映射；官方无对应统一分页；当前选择只授权人物阶段。

## 一手证据与最佳实践（访问2026-12-05）
PC固定commit a1a2ea98f31e38b8de73586999122070e119f26e，仓库 /home/maple/.dsh/worktrees/webhtv-pc-d700b86c/dev3（仅git show固定版本，工作HEAD已前移，不修改）。以下PC路径以apps/desktop-flutter为根。

|证据/级别|支持的事实与适配|
|---|---|
|lib/core/meta_source.dart:76-108；external_detail_meta.dart:628-656,796-808（源码A）|source+nativeId人物引用；不用名字当身份；Bangumi person不等于character。|
|lib/services/external_meta_service.dart:297-347；lib/ui/tmdb_detail_view.dart:3339-3395,3700-3710（源码A）|来源分派、并发去重/代际门、标题搜索；不复制吞异常为空及tmdbId=0的work模型。|
|lib/services/douban_recommendation_service.dart:637-688,800-818（源码A/非公开协议）|作品credits、celebrity detail、works?start=0&count=50&sortby=time、photos?start=0&count=24；仅首窗不是全集。未实测live可用性，不能承诺官方API。|
|https://developer.themoviedb.org/reference/movie-credits.md 与 tv-series-aggregate-credits.md（官方A，页面云端提取）|电影credits/TV aggregate_credits，后者跨剧集；不以单季列表冒充整剧。|
|https://developer.themoviedb.org/reference/person-details.md 、 person-combined-credits.md 、 person-images.md（官方A）|person ID、作品/图片无分页参数；append最多20个端点；images.profiles。|
|https://bangumi.github.io/api/ 与 https://bangumi.github.io/api/dist.json（官方OpenAPI A，version2026-07-24）|/v0/subjects/{id}/persons、/v0/persons/{id}、/v0/persons/{id}/subjects；两关联列表为裸数组，无page/limit；v0_RelatedSubject.image为非必填string（不是人物images尺寸对象），eps是字符串，type=1/2/3个人/公司/团体；person缓存说明60s。|
|Android ui/activity/TmdbPersonActivity.java:93-109；ui/dialog/TmdbPersonDialog.java:514-519；ui/helper/TmdbNavigation.java:39-74（本地A）|旧UI需要TmdbPerson；work点击已有当前站点搜索→全局搜索，不改旧intent/adapter。|
|MetadataRepository.java:242-274,326-346；DetailMetadataSession.java:62-108,225-260（本地A）|沿用严格subject匹配、selectedSnapshot、pin/policy ABA/generation/resource；禁止跨源pin回退原始资源标题。|
|PersonalRecommendationService.java:1156-1287；BangumiMetadataProvider.java:202-245（本地A）|共享节流/冷却、User-Agent/cancellation；people要显式严格shape/identity错误，不新增独立HTTP网关。|

本轮不是上游合并，故上游PR/revert/maintainer历史不适用；无算法/ABI/吞吐改造，论文/benchmark不决定方案。成熟相关实现为固定PC源码与Android既有评论/图库/人物流，足以决定本阶段；不声称live Douban验证。

### 方案比较
1. 不变：通用详情没有来源人物能力，无法完成路线，拒绝。
2. 原样PC：TMDB-shaped外源模型、同名照片融合、静默异常、Bangumi作品强制TV均违反可信身份/状态契约，拒绝。
3. Android窄适配（采用）：来源内人物契约，独立按需panel，沿用可用网关；保留来源work ID/type，点击搜索而非伪装精确详情。预览标限，无新增持久缓存；生活周期/策略变化禁止旧结果或导航。

## 冻结公共接口 v1（所有owner共同契约；改变必须hand_back）
包com.fongmi.android.tv.metadata，以下所有列表/字符串immutable、null-safe，HTTP(S)图片URL复用DetailMetadata.normalizePhotos；文字去HTML脚本并保持可读换行；ID仅正整数字符串且最多18位。

### MetadataPeople（纯Java）
- enum EntityKind { PERSON, COMPANY, GROUP, UNKNOWN }
- record Ref(DetailMetadata.Source source, String id, EntityKind kind)；public java.net.URI safeExternalUri()返回从验证ID构造的TMDB/Douban/Bangumi来源人物页URI。
- record Credit(Ref ref, String name, String role, String portrait)
- record Attribute(String label, String value)
- record Person(Ref ref, String name, String biography, List<Attribute> attributes, String portrait)
- record Work(DetailMetadata.Source source, String id, String nativeType, String title, String originalTitle, int year, String poster, String role)；nativeType保存来源值，不能把Bangumi动画自动当TV。
- record Photos(List<String> items, boolean complete)
- record Works(List<Work> items, boolean complete)
- record Scope(DetailMetadata.Resource resource, DetailMetadata.Identity subject, long token)；由仓库返回，外界构造不授权请求。
- public static String plainText(String value)

### MetadataProvider default扩展（保留旧调用兼容）
- List<Candidate> searchPeople(Resource resource, Query query) throws Exception；默认search，真实三provider需确保people搜索不污染legacy候选缓存且异常不吞没。
- List<MetadataPeople.Credit> people(Resource resource, Identity identity, String language) throws Exception
- MetadataPeople.Person person(Resource resource, MetadataPeople.Ref ref, String language) throws Exception
- MetadataPeople.Photos personPhotos(Resource resource, MetadataPeople.Ref ref, String language) throws Exception
- MetadataPeople.Works personWorks(Resource resource, MetadataPeople.Ref ref, String language) throws Exception
- 默认新增load方法throw UnsupportedOperationException，不以空成功冒充支持。

### MetadataRepository扩展
- List<Source> peopleSources(Resource resource)：无IO，只列PEOPLE配置、enabled/provider.availability均允许的来源；pin在配置非空时提升但不复活被禁用来源。
- boolean peopleAvailable(Resource resource)
- MetadataPeople.Scope resolvePeopleScope(Resource resource, Source source, Query query) throws Exception
- List<MetadataPeople.Credit> people(MetadataPeople.Scope scope, String language) throws Exception
- MetadataPeople.Person person(MetadataPeople.Scope scope, MetadataPeople.Ref ref, String language) throws Exception
- MetadataPeople.Photos personPhotos(MetadataPeople.Scope scope, MetadataPeople.Ref ref, String language) throws Exception
- MetadataPeople.Works personWorks(MetadataPeople.Scope scope, MetadataPeople.Ref ref, String language) throws Exception
- boolean peopleCurrent(MetadataPeople.Scope scope)：no-IO门。
- void invalidatePeople(MetadataPeople.Scope scope)：只失效该scope，不误杀新scope；clearCache/pin变更清理旧状态。

约束：同源pin用精确subject；跨源pin只能来自当前selectedSnapshots的可信title/year/type，缺失拒绝，不回退raw。无pin也需唯一严格title/year/type候选。people请求不进入eager enrich/photos/comments，不新增磁盘缓存；scope状态有界CAP128，不做不必要正缓存。scope绑定resource、subject、pin、policyRevision、policy、generation及当前source许可；返回前和person下钻前重检。person ref须属于此scope已加载的credits且source一致；拒绝伪造/跨source/错kind refs。真实错误/非法shape/null payload抛异常；只有gated/stale/cancelled返回null。不缓存未接纳响应/搜索快照。

### UI/session/host冻结接缝
- MetadataPeopleDialog.show(FragmentActivity, MetadataRepository, Resource, Query)返回可dismiss的dialog；构造模式仿MetadataCommentsDialog。
- DetailMetadataSession.showPeopleDialog()；onStop/rebind/reset/close均dismiss取消；与comments/gallery独立。
- 入口统一R.string.metadata_people；host控件field/id语义统一metadataPeople（native fallback可带后缀，测试需明确）。与图库/评论同bounded动作栏，TV52dp可聚焦、完整可见，手机不抢焦点。
- 面板source选择仅列peopleSources；缺权限显示disabled不是隐去入口；列表/人物资料两级，资料内简介/照片/作品三tab，首次选择才请求该section；切源/切人/关闭/stop取消并拒绝旧回调。独立Retry、空/错误/加载/禁用/无匹配；作品/照片complete=false必须显示预览限制。
- TmdbNavigation新增 public static void openMetadataWork(android.app.Activity activity, String siteKey, MetadataPeople.Work work, java.util.function.BooleanSupplier current)。当前站点标题搜索→全局搜索，所有异步返回和跳转前current校验；不造TmdbItem。旧入口行为不变。
- MetadataFieldRules.Field.PEOPLE（仅三provider，PRIORITY，默认TMDB/Douban/Bangumi）；field editor用R.string.metadata_people_field。资源单独metadata_people.xml，避免巨型strings.xml冲突。

## 任务书与并行边界（Fan-out，接口上文冻结）
|任务|独占文件|当前run/状态|
|---|---|---|
|Core|MetadataPeople/Provider/Repository/FieldRules、MetadataPeopleCoreTest/MetadataFieldRulesTest|1/3 accepted：JVM及双端fixture验收|
|Douban|DoubanMetadataProvider、PersonalRecommendationService、DoubanPeopleProviderTest、PersonalRecommendationPeopleTest|1/3 accepted：JVM及双端fixture验收|
|Bangumi|BangumiMetadataProvider、BangumiPeopleProviderTest|2/3 accepted：JVM37/37及双端fixture|
|TMDB|TmdbMetadataProvider、TmdbService、TmdbPeopleProviderTest、TmdbPeopleServiceTest|2/3 accepted 59 JVM；双端unit通过|
|Panel|MetadataPeopleDialog、MetadataFieldRulesDialog、DetailMetadataSession、TmdbNavigation、3专属layout、2专属values资源、PeopleDialogTest/PeopleSessionTest|2/3 accepted：native5及双端fixture|
|Actions|main/TmdbDetailActivity、mobile/VideoActivity、leanback/VideoActivity、MetadataPeopleWiringTest|3/3 accepted：23定向测试、真实DPAD及焦点视觉通过|
|Device|Meta3dPeopleDeviceTest；外部.cache/webhtv-meta3d独占夹具/脚本|3/3 accepted：双端各4case累计通过；Lead最终视觉补验通过|
|Lead acceptance|文档、独立diff/测试/图像审查、统一Gradle/设备槽、guard finish|accepted；进入原子commit/tag|

每brief至多3runs累计。各owner在声明文件内自测不限，Gradle/adb由Lead统一独占调度（设备owner获槽后才可用）。不得擅改他人Boundary或冻结接口。使用同一显式route deepseek-official/gpt-6-astra；本会话未记录allowlist，不宣称authorized。无需新worktree：现dev2已是隔离worktree；SDD workspace脚本不可用，保留现目录不创建副本。

## 验收与回滚
- RED→GREEN：源限定ID/实体kind/安全URL、严格候选匹配、pin跨源snapshot缺失、配置隔离、policy ABA、关停/关闭/换人/换源过期回调、错误与空/partial区别、no eager。
- 三provider夹具验证真实schema、裸数组、错ID/错误/challenge、caption/roles、eps字符串、照片尺寸去重、preview标限、共用节流/冷却；旧comments/gallery搜索行为不得回归。
- 双端arm64_v8a定向unit/compile一次；不跑ABI矩阵/全套native。先纯JVM核心失败最快定位。Gradle必须显式包含单引号保护的选择器 'com.fongmi.android.tv.ui.helper.MetadataPeopleSessionTest$NativeTest'（5个Robolectric真实生命周期用例，不能仅靠嵌套类自动发现）。
- 5557隔离包com.silent.android.webhtv.meta3dphone与.meta3dtv；不得覆盖com.silent.android.webhtv，不访问5555/5561。仅本用户授权5557；先确认idle，无活动媒体。注入fixtures不等于真实来源联网。
- 真手机触摸/TV DPAD：各详情入口、来源切换、人物/三section/返回/重试、disable/rebind/stop、实际作品搜索导航；不以performClick或直接聚焦目标伪造成功。原始Vod/Episode身份/URL/排序/索引/完整History不变。
- 入口布局回归有Before/After同viewport/theme；新增panel只需After。缺可靠Before必须说明，不能拿launcher作baseline。
- Lead独立读diff、检每条验收、定向测试与截图后方可finish。失败不tag，不假称全路线完成。回滚本单元原子commit（未来）；锚点1363bc9733c1f2e8d90f732aaa36dd7716188c78。

## Recovery anchor
- 目标/基线：META-3D三来源独立人物panel与作品搜索，双端完成且播放数据不变；dev2 / 1363bc9733c1f2e8d90f732aaa36dd7716188c78，guard standard active、初始保护脏文件0。全部task-owned改动未提交；范围仍为上文任务表，无依赖/lock/native改动。
- 源码实现全部ready；Core71、Douban72、Actions19、Bangumi run2 37、TMDB run2 59已由Lead独立JVM复跑通过。review run1唯一Bangumi严格search问题已闭环；TMDB section请求耦合经Lead审查退回run2，简介/images/combined_credits现严格分离。
- 已修复并验证：sanitizer转义、Photos错误24张截断、cross-source snapshot ABA、Bangumi非法row静默no-match、TMDB不安全path及预取/错误耦合、Panel acquired-scope release race、同步dismiss取消窗口、无变化setLayout导致循环、Mobile fallback同parent重排。
- build run1在Mobile117项中3失败，根因fixture App初始化+Panel同步cancel；实际native执行又暴露layout循环，两production修正纳入Panel run2。真实NativeTest5/5通过（meta3d-panel/native-run2-green.xml），Lead读XML/diff确认，不删弱化用例。
- build run2成功6m3s（device/build-incremental.log）：受影响Mobile8/8、Leanback117/117（含native5）；以前Mobile其余114通过且相关native5/面板8已修复后单独通过，不重复无关成功用例。4个isolated app/test APK已生成；aapt包ID .meta3dphone/.meta3dtv及各.test均核对。
- 11:11 CST转device run2执行：授予192.168.50.3:5557独占安全preflight/测试槽，仅读写隔离包；production com.silent.android.webhtv禁止覆盖/force-stop。仅test/fixture更改才准相应AndroidTest增量assemble，不再重跑已通过unit/full build。所有production owner idle。
- 当前未验：设备四case双端真实touch/DPAD、所有入口/三section/错误重试/导航/完整History与Vod/Episode不变、After-only图像。无同场景Before可用必须说明；fixture不等于live来源或实际播放。未通过不得finish/tag。
- Device run2 clean hand_back：mobile4case中2通过（4route×3source按需section/完整raw不变、fallback/error/retry/empty），2失败在主动rebind的gallery与Search往返History identity。Lead核对Engine.bind及HEAD证实换片主动clearPhotos是既有逻辑，测试不可要求A旧图片跨B继续存在。run3同owner最小修：以换片后稳定gallery作late回写比较，其他Vod/Episode/全History仍原baseline；History仅在无People同等Search往返control证明原有重建且全JSON完全相等后方可跨Activity改等值比较，panel内引用断言全保留。
- Device run3于11:22启动，目标11:35；只重跑mobile两失败case，leanback首次4case。test-only screen location/Android兼容流读取已验证，无production修改。原生产目标11:36尚在，但若失败只继续最短必需修复，不降低门禁。
- Lead视觉review：mobile route2 Douban biography、route3 Bangumi works、native1 fallback三张实际1920×1080 After已读，文字/来源/tab/preview/返回关闭可见，fallback不被隐藏host吞掉；无同场景Before已说明。TV与最后两case仍待验，fixture不是live/播放实证。
- Mobile累计4case全部通过：run3-late14.194s与run3-work7.265s日志Lead独立读取。无People搜索对照证明引用重建但当前对象全JSON等价；raw断言现对actualHistory比较而非旧引用。Vod/Episode/选择引用与全部字段仍严格，panel内History assertSame保留。
- TV run3首次4case：native两route fallback/error/retry/empty通过，其余3失败。SearchActivity.direct:118-120实际CollectActivity，Lead代码核对为fixture目标错；Device同run3修正。共享TmdbDetail route0前驱rightId指向People但真实DPAD后target无focus，已退回Actions run2/3只读定位/原4文件最小修，禁止并行Gradle/adb。不准直聚焦target绕过真实门。
- 11:30 CST收口预计可能超过11:36，原因是首次TV runtime阻塞；停止可选工作，仅修目标页夹具和已证实焦点问题再跑相关失败case。正式包未改动，不作未完成提交。
- Actions run2 ready：TmdbDetailActivity.onDetailHorizontalButtonGroupKey只按same-row几何选取后吞RIGHT，忽略已配置People独立行/换行链接。最小修仅当focus或显式target属metadataPeopleActions时尊重可见/启用/可聚焦链接，其余仍原算法；新增回归RED20/1→GREEN20/0，syntax2PASS。Lead读取handler/callers/scroll helper与diff-check确认窄边界；runtime尚待。
- 11:34 CST Device run3尚未结束，仍同run授予双端main isolated APK增量assemble；Search目标页夹具已增量成功54s。新版复制/hash后只跑TV三个失败case及受共享host修正影响的mobile四route入口case，不重复其余通过unit/runtime。目标11:43 CST。production包保护保持，不push。
- 11:44:45 Device run3完成：TV focus-routes85.570s/late27.867s/work11.477s +此前native case通过；mobile新版focus-routes70.430s +此前native/late/work均通过。Main增量1m12。Lead独立读取4份新版log、TV source-qualified全raw证据与biography/works/photo-viewer图，布局内容无重叠。fixture已停，独占槽释放。
- 视觉门未过：TV `run-3-focus-routes/after/people-entry-432544371-after.png` 中native People已真实RIGHT聚焦且两帧后capture，但仅裸字无selector焦点环；同屏既有按钮可见边框。Actions run3/3只在原4文件内诊断/最小修，不改theme/旧按钮，禁止Gradle/adb。Device第三run已停止，Lead按R8仅接该设备验证子任务，不开启第4run。此现成图作本修Before，需同场景After。
- Actions run3 ready：从本地Material1.14.0 AAR字节码确认setBackgroundOverwritten会把OutlinedStyle透明backgroundTint转移到AppCompat，导致selector包含焦点stroke被透明着色。leanback VideoActivity仅在setBackgroundResource后新增setSupportBackgroundTintList(null)，不动主题/既有按钮/手机。RED23/1→GREEN23/0，syntax2PASS；Lead读实际diff与字节码。
- Lead R8设备补验：12:08 CST启动leanback app增量34s通过；首次entry在未改动的route0 predecessor.requestFocus失败，尚未到native新代码。源fixture未显式退出上一轮mobile触屏模式；test-only新增initialTouchMode记录、ins.setInTouchMode(false)与assertFalse，真实predecessor/RIGHT/target.hasFocus门未改变。AndroidTest-only增量13s通过，`lead-focus-style-mode`正在运行。保留首次失败`lead-focus-style`，不据此宣称production回归或根因已证实。
- 12:15 CST最终设备门通过：`5557-leanback/lead-focus-style-dpad/instrumentation.log` OK1、83.287s。当前证据`after/evidence-435460768.txt`四route全部PASS；真实前驱RIGHT后target.hasFocus，完整raw断言保持。最终4次entry initialTouchMode均false；此前失败记录true，测试以真实DPAD_UP+await作为触屏模式防护（本次未进入该条件分支），不再用立即生效未获保证的setInTouchMode。
- Lead实际检查Native两route同1920×1080/theme/fixture After `people-entry-435407992-after.png`、`people-entry-435432567-after.png`，背景和白色焦点框清晰、完整、无重叠。对应run3 Before `people-entry-432544371-after.png`缺环；新面板其余截图无可靠Before，按After-only记录。模拟fixture播放错误不是实网播放验证。
- 已发现风险全部闭环：生命周期release/布局循环→panel修复和native5；严格候选/端点独立性→providers测试；真实RIGHT被同排拦截→actions run2+双端设备；透明tint吞焦点→actions run3+Before/After；gallery reset/History引用差异→既有行为对照与更严格actual fullJSON断言；TV搜索页→CollectActivity；残余触屏模式→输入状态记录与防护。无已知未路由的本阶段阻塞缺陷。
- 最终验证边界：累计双端各4case（其中run-2-touchfix/run-3仅其已通过native case，非整轮全绿），新共享host后mobile four-routes70.430s，TV focus-routes/late/work85.570/27.867/11.477s；最后仅TV样式改动后再four-routes83.287s。最终TV app增量34s、AndroidTest13s/9s，未重跑全矩阵。fixture已停止，未修改生产应用数据，未push。
- 唯一下一动作：执行guard finish提交本阶段并创建恢复标签；交接IMDb/Wikidata后续单元，整体完成才正式安装5557。
