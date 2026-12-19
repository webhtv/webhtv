# META-3E — 通用 IMDb 评分与 Wikidata/Wikipedia 人物补充

> 2026-12-05 15:49 CST：已完成全部计划范围与针对性验收，正式应用已非破坏性覆盖安装到5557并启动验证；本记录随META-3E原子提交与本地recovery tag收口，未push。

## 目标、授权与验收
用户要求核实“元数据与TMDB通用化设计”是否全部完成，未完成则进入下一步、全部完成才打包安装5557。META-3D已交付，原先明确后续为IMDb/Wikidata。2026-12-05用户明确选择“加入简介补全”：原来源人物简介缺失时，精确ID唯一且kind一致才能补Wikipedia摘要，显示文章出处、实际语言、许可，不覆盖已有简介。
完成句：IMDb评分从TMDB专用入口解耦并进入通用详情评分规则；三来源人物可安全补Wikipedia简介，手机/Leanback来源/许可可见，生命周期/开关/错误隔离与播放数据不变，经针对性测试验收后原子提交和recovery tag。
基线：dev2 / 5b7cf321c8f8534755a7a6d1f36da2527acb7b7d；恢复点 recovery/META-3D/20261205121634-5b7cf321c8f8。起点干净，保护脏路径0。沿用当前linked worktree，不新建分支/依赖/ABI或native修改。
时间目标：13:01 CST起约2–3小时，期望15:30完成；约30–45分钟用于验收闭环。只做决定路径，不再扩展可选研究。

## 已定 / 假设 / 排除
- 已定：复用既有OMDb Key；无Key不请求，不抓IMDb网页；Wikidata只做精确来源ID的补充层，不新增独立搜索源；已有简介优先，人物仅PERSON有Wikipedia补全。
- 假设：首选当前请求语言（zh-Hans/zh-CN归zh），明确回退en；缺失、歧义、kind/claim冲突或网络异常留空并保留原结果；不保证覆盖率或国内可达性。
- 排除：按姓名选首项、描述猜kind、把消歧短描述当传记、Wikipedia图片/作品集/全量知识图谱、IMDb付费API接入、改播放/历史/个人推荐数据。
- 完成条件：严格身份和返回IMDb ID核对、来源和正文许可可追溯、按需网络/有界缓存、总开关及独立补充开关/策略revision有效、双端编译/单测/隔离设备实测；不作正式安装直到路线核对完成。

## 最佳实践研究（访问日期2026-12-05，A=官方/精确源码，B=成熟实现）
|证据/版本|等级与已读取结论|适用与限制/决定|
|---|---|---|
|Android OmdbService.java:26–44，TmdbHeaderView.java既有consumer；baseline SHA见上|A：已有HTTPS OMDb请求按IMDb ID+Key；旧入口依赖TMDB external_ids且未核对返回ID|复用现有key/服务并加严格返回校验，不把OMDb当评分来源；Source identity仍三来源|
|PC a1a2ea98f31e38b8de73586999122070e119f26e，apps/desktop-flutter/lib/services/imdb_rating_service.dart；wikidata_service.dart:34,50–80,95–118,134–184；external_meta_service.dart:358–390|A：IMDb网页GraphQL/HTML抓取；Wikidata按姓名首项和描述猜kind、英文sitelink仍发中文host、出处不进入返回模型|拒绝原样策略；只借用补缺意图，不复制不安全匹配与端点混用|
|https://www.omdbapi.com/ 与 https://www.omdbapi.com/apikey.aspx（IMDb研究子任务已读HTML）；https://help.imdb.com/article/imdb/general-information/can-i-use-imdb-data-in-my-software/G5JTRESSHJBBHTGX|A：免费key限1000/day、内容CC BY-NC 4.0；IMDb禁止网页机器人抓取|沿用用户既有OMDb授权，不提供商业授权承诺，不新增付费服务；无key无请求。未做真实key联网评分，价格/SLA未知|
|https://www.wikidata.org/wiki/Help:Description ; /Help:Statements ; /Help:Sitelinks|A：description是消歧短语；claims有rank/qualifier/reference；sitelink含语言站点/title|短描述单独标明Wikidata，正文是独立来源；只读取身份claims，不展平未经展示的其他字段|
|https://www.wikidata.org/wiki/Property:P345、P4947、P4983、P4985、P4529、P5284、P5732、P6298|A：IMDb；TMDB电影/剧/人；豆瓣影视/影人；Bangumi subject/person|namespace与kind不可丢，P6298也可能群体；P5733不是Bangumi，不用|
|https://www.wikidata.org/wiki/Special:EntityData/Q2263.json revision2577561513；https://query.wikidata.org/sparql 精确P4985=31 LIMIT2实测|A：同一人物确有TMDB31/豆瓣1054450/Bangumi35447/IMDb nm0000158且P31=Q5|证明精确桥接可行，不证明全覆盖、强唯一；取完整claims二次校验，不信任首项|
|https://www.wikidata.org/wiki/Wikidata:Data_access；https://www.mediawiki.org/wiki/Extension:TextExtracts|A：精确WDQS→wbgetentities/实体JSON；Wikipedia Action API extracts为引言正文|按sitelink站点请求引言，绝不把英文标题发中文host；失败隔离|
|https://foundation.wikimedia.org/wiki/Policy:Terms_of_Use#7._Licensing_of_Content（Lead已独立读取）|A：Wikipedia正文CC BY-SA 4.0，文章URL可承担作者署名，需许可链接/修改标识；Wikidata结构数据CC0|持久契约携带原文链接、语言、许可证，来源可用遥控/触摸查看；图片另有许可故排除|
|https://www.mediawiki.org/wiki/API:Etiquette；https://www.mediawiki.org/wiki/Wikimedia_APIs/Rate_limits oldid8703424|A：可识别UA、GET/缓存/低并发、429/503尊重Retry-After，后台Action用maxlag|集中有界治理，无无界重试/阻塞sleep；取消与超时有效，失败不污染既有数据|
|https://www.mediawiki.org/wiki/RESTBase/deprecation；https://phabricator.wikimedia.org/T262315；官方REST示例|A：RESTBase后端迁移不等于summary路径废弃|本任务可直接用Action TextExtracts；不宣称summary端点已废弃|
|https://raw.githubusercontent.com/wikimedia/pywikibot/master/pywikibot/data/api/_requests.py :437–469,1175,1212–1213,1286（访问日master，未锁SHA）|B：maxlag、ratelimited、CachedRequest|成熟先例支持集中治理；不当固定版本依赖|

本题是API/身份/许可契约，不是性能研究假说；论文/基准不改变决定，故不适用。上游PR/revert类已由Wikimedia官方迁移追踪补齐，没有引入外部代码/二进制。未证实覆盖率/重复映射频率/设备可达性，测试不伪造其保证。

### 替代方案与决定
1. no change：没有额外请求/许可成本，但IMDb仍依赖TMDB界面且无法补人物简介，不满足已授权目标。
2. PC原样：代码较短但有网页抓取政策、同名误配、kind误判、host/语言错误和出处丢失，拒绝。
3. 窄Android适配（选定）：保留三来源匹配/搜索身份，只把IMDb分离为评分来源；Wikidata按已选来源native ID唯一精确桥接，Wikipedia仅补空简介。额外网络有缓存、错误隔离、策略revision和取消保护；无native/ABI/依赖变化。回滚为本原子提交revert或恢复上述META-3D tag，不改数据库。

## 冻结共享接口（模块间契约）
### WikidataService（服务子任务独占）
路径 app/src/main/java/com/fongmi/android/tv/service/WikidataService.java。
- public static Entity resolve(DetailMetadata.Identity identity, String language) throws IOException：影片/剧集精确来源ID→QID→可信tt IMDb ID；不请求Wikipedia正文。
- public static Entity resolve(MetadataPeople.Ref ref, String language) throws IOException：仅PERSON且P31=Q5，补short description与Wikipedia摘要；非PERSON不请求正文。
- public record Entity(String qid, String imdbId, String description, String descriptionLanguage, Article article)。未匹配/冲突返回null；无正文article为null。short description不是biography。影片imdbId只接受tt[0-9]+，人物只接受nm[0-9]+。
- public record Article(String text, String title, String language, String url, String licenseUrl, boolean modified)。纯文本引言，https且host须与sitelink相符；licenseUrl固定https://creativecommons.org/licenses/by-sa/4.0/；不得自造或静默错误标注版权。
- 支持测试注入HTTP base/client或包内构造；public静态两接口不变。服务只能依赖现有Source三枚举，新增rating枚举不影响。精确查询最多2结果，完整claim反查且deprecated不采纳，拒绝重复/矛盾；P31人类与已知媒体kind核对。语言按请求主语言→en，来源/语言回退分开保存。安全URL/重定向、不抓图片、缓存有界、超时/中断/限速失败隔离。

### IMDb评分契约（评分子任务独占）
Source/Identity仍TMDB/DOUBAN/BANGUMI，不把IMDB/WIKIDATA变成独立搜索身份。DetailMetadata新增RatingSource{TMDB,DOUBAN,BANGUMI,IMDB}并让Rating持有它；保留new Rating(Source,double,int)兼容构造。Origin新增IMDB，仅支持RATING；所有既有字段不应获得IMDB或发生Source.valueOf("IMDB")异常。新增MetadataPreferences.isImdbEnabled()/setImdbEnabled(boolean)、isWikidataEnabled()/setWikidataEnabled(boolean)，均参与policyRevision和总开关。默认遵循现有补充来源默认开启模式；OMDb key未配置即不发任何IMDb/Wikidata影片查询。Wikidata关闭也禁止基于它的IMDb桥接。新增评分显示IMDb（经OMDb），来源许可说明可查。原评分优先/聚合/去重/手动优先语义保持。
已匹配TMDB/豆瓣/Bangumi Identity精确桥接获得IMDb ID；禁止OMDb title搜索或标题猜ID、禁止为获取IMDb强依赖TMDB账号/Key。OMDb请求及响应tt身份必须一致，Response=False/N/A/非数/超范围均无评分。评分adapter只返回ratings，不覆盖元数据文本。双端总开关与补充开关可见，生命周期拒绝旧结果；旧TmdbHeaderView评分不重复请求/不重复显示。

### 人物简介契约（人物子任务独占）
MetadataPeople.Person新增Bi​​ographyAttribution并保留现有5参数构造；推荐 record BiographyAttribution(String source, String language, String url, String licenseUrl, boolean modified)。来源值Wikipedia，url为文章URL（署名），licenseURL为CC BY-SA。返回ref/name/portrait及已有attributes不变；原简介非空不发补全请求。缺失时调用服务、仅接受PERSON且匹配；short description可作为标注Wikidata的独立属性，不当传记。新补充服务失败时仍返回原Person。仓储人物接口经受相同scope/version/policyRevision/取消校验，UI只显示当前Person。
人物子任务拥有Person模型、public static MetadataPeopleEnrichment.fill(Person person, String language)（失败保留原Person）及UI；评分子任务唯一拥有Repository并在person loader中调用该helper，仍保留peopleSection的最终scope/策略校验。因此不存在并发同文件写入。人物子任务不得修改Repository/Preferences；评分子任务负责共用enrichment资源，按下述冻结名称提供。

## 任务书 / 写入所有权 / run计数
|任务|写入边界（外均只读）|run / 状态|
|---|---|---|
|Lead契约/计划|本文件、docs/META-2-external-metadata.md；最终androidTest/验收统筹|1/3 accepted|
|Service|WikidataService.java；service/WikidataServiceTest.java|2/3 accepted；Lead复验19 tests/0 fail|
|Ratings|DetailMetadata/MetadataFieldRules/MetadataPreferences/MetadataAccess；新增metadata/MetadataImdb*.java；MetadataRepository（唯一写入者，含person调用新fill helper）；OmdbService/TmdbHeaderView；MetadataFieldRulesDialog；两端VideoActivity；mobile SettingTmdbFragment/fragment_setting_tmdb.xml；leanback SettingTmdbActivity/activity_setting_tmdb.xml；DetailMetadataSession（仅评分）；values*/metadata_enrichment.xml；对应metadata tests、OmdbServiceTest、TmdbHeaderViewTest、helper测试；用户批准追加main/ui/activity/TmdbDetailActivity.java|3/3 stopped；Lead R8任务级接手后accepted：双端277单测、双端评分设备用例通过|
|People|MetadataPeople.java；新增metadata/MetadataPeopleEnrichment.java；MetadataPeopleDialog.java；dialog_metadata_people.xml；MetadataPeopleEnrichmentTest/MetadataPeopleDialogTest/MetadataPeopleWiringTest|3/3 accepted；新补全策略键listener已返修，Lead diff/22tests及双端生命周期复验通过|
|Service review|只读service及直接model契约|1/1 completed；缺陷已返修并复验|
|Device|androidTest/.../Meta3eEnrichmentDeviceTest.java；隔离cache输出|3/3 stopped；Lead R8验收完成：每端首2项+定向生命周期1项通过，After截图审阅完成|

所有子任务：attempts最多3 runs累计；files edited最多任务书明确枚举/新文件约定内的文件；命令/只读/测试次数无限，但成功昂贵检查不重复；每次重派计run。不得commit/tag、安装正式包、修改guard/依赖/播放数据。Gradle与设备全局资源只由Lead调度，子任务默认先纯JVM/Maven测试或等许可再Gradle。每份报告status与diff/test证据；越界立即hand_back。

### 共用资源冻结（Ratings唯一写入）
人物UI使用以下资源：metadata_biography_source（Wikipedia · %1$s / 维基百科 · %1$s）、metadata_biography_attribution（Article & authors / 原文与作者）、metadata_biography_license（CC BY-SA 4.0）、metadata_biography_modified（Plain-text introduction; formatting adapted / 纯文本引言，格式已调整）、metadata_biography_unmodified（Source introduction / 原文引言）、metadata_biography_wikidata（Wikidata description / Wikidata 消歧描述）。所有正文URL/许可地址由模型提供，链接按钮至少48dp/TV52dp，沿用既有聚焦样式。

## 验证计划
先写RED：精确ID属性/唯一性、完整claim冲突、P31、语言/host、描述不当bio、缺key/开关关闭零请求、OMDb返回ID不符、评分规则兼容、原简介不覆盖及取消/旧策略拒绝。最小GREEN后一次相关unit suite（含现有三来源/规则/人物生命周期）。仅arm64_v8a两端编译；不跑ABI矩阵/全native。使用独立test applicationId，5555手机/5557TV（现有生产包不动）。人物新增出处为纯加法无旧布局改动则截图After即可；若旧布局移动/样式修改须同场景Before+After。至少核实点击/遥控焦点、长简介/语言与来源、开关后拒绝旧结果，来源条款可读。设备端无真实OMDb key时以本地确定性mock验证，不宣称真实评分可用。

## 实施与验收过程
目标/基线/保护：上述完成句；dev2@5b7cf321c；初始干净；guard META-3E standard active。
已完成：两个只读研究run1；用户Wikipedia选择；原子范围已声明；本计划冻结接口。
未验收改动：服务、评分、人物与UI均有本阶段未提交实现；只有子任务孤立测试结果，最终双端编译/单测/设备门禁尚未运行。
风险：覆盖率/网络未知；IMDb商业权利未知但不新增商业分发；UI skill loader先路径错误后正确程序SIGILL，已直接按Operate/Android规范和既有UI检查，不再次尝试。
13:51 CST：更正六个实际UI路径，属已授权功能的仓库事实而非新产品决策；不再等待误发的路径问题。原guard安全abort归档后以同一META-3E/base重启，9个任务自产改动明确adopt，protected仍0，无工作丢弃。Service run1/3 GREEN15/0；Lead独立执行15/0；只读review1/1临时探针发现首选语种摘要为空不回退en（1case/1fail），已返原服务作者run2/3最小修复。Ratings run1/3 clean hand_back不计失败，run2/3 active；People因guard窗口暂停后run2/3恢复，helper GREEN6、UI Requests GREEN7（isolated javac）。Device run1/3准备隔离夹具，未获Gradle许可。已核实META-3A/B/C/D前序记录；本阶段仍未完成，正式包未安装。14:05更新：Service run2 RED18/3→GREEN19/0，Lead独立复验19/0（/tmp/meta3e-lead/service-run2-acceptance.log）并接受空/缺摘要英文回退及瞬态失败不缓存修复；People run2 ready，Lead已读完整6路径diff/新文件，子任务focused GREEN28，最终设备门禁待运行。People报告的Source.valueOf(IMDB)中间态已交评分唯一作者处理。14:35更新：Ratings run2交付46 tests通过；combined build首轮1m43s停在compileMobile（共享TmdbDetailActivity有5处Source/RatingSource不兼容），单测/APK/设备尚未开始。旧DoubanProvider测试断言也需类型迁移。用户明确批准追加main/ui/activity/TmdbDetailActivity.java；guard以同一基线安全重启，33个任务自产dirty路径adopt，protected0。Ratings run3修复，review run1独立检查手动pin/重复评分/旧回调；device run2 clean hand_back，run3补充评分UI夹具，未获重建许可。14:42复核：review run1确认共享详情旧OMDb绕开IMDb策略/去重/可信hint以及native PRIORITY仍显示legacy IMDb，均已送评分原作者run3修复；手动pin后的跨源fallback符合既有测试语义，不作新缺陷。device run3已完成三项设备夹具准备且停止（尚未最终build/设备验收）；brief达到3run后依R8由Lead仅接手该设备任务的执行/验收，不再第4次dispatch。14:50评分run3交付65 tests与app-cwd5 tests，Lead开始combined增量门禁。再次编译暴露Mobile调用不存在isMetadataSessionBound；评分brief已达3runs且未获最终验收，Lead依R8只接管评分收尾，补现有metadataEligible+session.isBound语义的私有helper。随后生产Mobile编译通过，androidTest暴露fixture新增计数器调用不存在roots/descendants；Lead依已记录设备fallback改为ownedRoots+BFS遍历，不弱化唯一IMDb断言。两次失败日志已留build-run2/3-failed.log；当前同一门禁增量续跑，均为相关修复后的重试。15:29进展：双端生产/隔离androidTest APK均已编译通过（build-final.log/build-fixtures.log分阶段证据）；修正TV遗漏MetadataPreferences import与Android unit编译不提供jdk.httpserver（换标准ServerSocket测试服务器，不改服务）。Mobile相关suite277/7失败：两项新测试缺Robolectric Init，四项新增IMDB/RatingSource/设置焦点链的旧断言，一项基线已过期图库焦点断言；用户明确同意只同步后者到既有评论/人物焦点链，均已修复，双端unit-final.log验证中。设备首轮失败因未授予隔离包runtime permissions（dumpsys显示GrantPermissionsActivity），runner已加install -g，phone-run3/tv-run2运行中。15:30目标已受集成遗漏影响，停止一切可选研究，预估15:55左... (line truncated to 2000 chars)

## 最终验收与 Recovery anchor

- 目标/范围：完成元数据通用化最后一项META-3E（IMDb评分、精确Wikidata映射、仅补缺失Wikipedia人物简介及出处/实际语言/许可），整条路线完成后安装5557。dev2，基线`5b7cf321c8f8534755a7a6d1f36da2527acb7b7d`；protected dirty=0，仅guard声明路径。
- 路线结论：META-2、META-3A字段规则/评分、3B图库、3C评论、3D人物及本3E全部达到已批准验收标准；不含已排除的IMDb抓取、名字猜测合并或Wikipedia图片/作品。
- 独立验证：`device/unit-final.log`双端各277tests、0失败；最后People精确listener补丁`device/build-policy-fix.log`再次双端assemble、Gradle22tests通过。首轮设备`phone-run3.log`/`tv-run2.log`各前两项通过，最后定向`phone-lifecycle-final.log`/`tv-lifecycle-final.log`各OK(1 test)，合计每端3项完整门禁。Service19、People28、Ratings65focused先前证据仍保留。
- 图像/交互：Lead审阅`captures/{phone,tv}/meta3e-evidence/`的biography/license-focused/imdb-native-detail After；实际语言en/来源/CC BY-SA 4.0清晰可见，真实touch/DPAD链接通过；原简介不覆盖，IMDb8.8仅一次且RT91%/MC82保留。新增信息无可靠相同Before，明确After-only，不冒充视觉前后对比。
- 已发现风险均已闭环：Source/RatingSource迁移与legacy重复/策略绕过→统一owner与trusted-ID接线；缺helper/import→编译修复；HTTP夹具jdk模块不可用→标准ServerSocket；Activity启动竞态/权限弹窗→原子UI启动和隔离install -g；旧测试断言→契约同步（既有TV焦点断言获用户批准）；Wikidata/IMDb开关未即时关闭面板→两个精确键listener+RED/GREEN及双端设备复验。无已知未路由缺陷。
- 正式安装：2026-12-05 15:47:32 CST，`192.168.50.3:5557`，`com.silent.android.webhtv`，Leanback arm64 Debug（与现有安装保持相同证书/构建类型），versionName5.6.0/versionCode560。`adb install -r -t` Success；未卸载/清数据，firstInstallTime仍2026-12-03 12:37:05，首页原配置及观看历史可见。
- APK：`app/build/outputs/apk/leanbackArm64_v8a/debug/app-leanback-arm64_v8a-debug.apk`；SHA256 `a302c3e89e9126d668efbf4a3a6f2c7b584fe516ed7c48ee40079497a235189d`，已与设备pm path下base.apk哈希逐字比较一致。证书SHA256 `32d245c5deda22a35c7a0b7cbecfc5d0c9eee62d5b56b53a7473467c4cd8df2e`与安装前完全一致。
- 启动：am start -W Status:ok/2996ms，HomeActivityCurrent resumed；当前PID26174的AndroidRuntime致命异常0，`production-home-after.png`已审阅。初次logcat时间参数失配改为精确PID收集，不作成功证据。安装/启动/签名/哈希/截图完整证据根`/home/maple/.cache/webhtv-meta3e/device/production-*`。
- 边界：服务单测及设备使用受控数据；没有真实key的OMDb/Wikimedia端到端可用性/配额/风控保证，也不声称完成真实影片播放回归。
- 收口/回滚：本guard finish原子提交本任务并生成唯一annotated recovery/META-3E标签；未push。上一阶段恢复点`recovery/META-3D/20261205121634-5b7cf321c8f8`，安装前APK保存在上述证据根`production-before.apk`，可同签名保留数据覆盖回退。隔离fixture18587服务及双端reverse已移除。
- 下一动作：无待开发的已批准路线单元；本地提交/标签完成后向用户交付结果。
