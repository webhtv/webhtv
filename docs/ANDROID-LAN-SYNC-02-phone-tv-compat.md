# ANDROID-LAN-SYNC-02 — 手机 / 电视异版本安全同步

> **已撤回（2026-12-03）**：用户要求相关改动全部回退。安全配对、TLS 控制通道、设备/敏感操作授权，以及依赖该模式的混合版本同步和旧版发送分流均已撤回；以下保留为历史记录，不再代表当前行为。当前恢复旧 HTTP 控制方式，详见 [回退记录](LAN-ROLLBACK-20261203-restore-legacy.md)。

**Goal:** 手机与电视只升级任意一端后，只要双方已有固定证书TLS/配对安全基线，就能按共同协议同步基础数据；不要求应用版本相同，不给明文旧端补隐式降级。
**Architecture:** 共用main同步层新增独立能力协议；保持发现/device与/lan/info原文UUID契约。更旧安全端无能力路由时使用保守legacySecure档，新端先预检再写。所有修改复用现有TLS、配对、本机敏感权限和双向配对；不改PC。
**Tech stack:** Java21 / Android Mobile+Leanback / Gson / existing OkHttp+Nano / JUnit+existing Android instrumentation。

## 1. 已定/假设/排除/完成标准
- 已定：用户“开始吧”授权本任务直接执行；不请求计划审批。手机↔电视是本轮目标，不能用PC单向发送代替。
- 假设：当前c2acd4c9867d712f47cf6b83cd5dd343e267eeff作为“已具备TLS配对但无能力端点的旧版本”基线，不能代表任何历史APK。协议兼容而非应用版本相等；当前源码未发现app版本相等硬门槛，不声称删除了这条不存在的检查。
- 排除：HTTP自动fallback、信任未知证书、修改密钥/配对授权、native/依赖/播放器、PC、外网云同步、未经授权清设备/卸载/改用户数据。
- 完成标准：共用代码、Mobile/Leanback都能编译；新手机→旧电视、旧手机→新电视、新电视→旧手机、旧电视→新手机的TLS契约/内容测试；未知协议/畸形载荷/未授权无副作用，部分字段不清空本机数据，用户知道范围限制。真实设备测试等级与fixture等级必须分别记录。

## 2. 基线、保护与执行范围
- Android F:/Workspace/webtv3/webhtv，dev3，HEAD c2acd4c9867d712f47cf6b83cd5dd343e267eeff，tracked clean；276预存untracked全保护。
- task guard ANDROID-LAN-SYNC-02，standard，已用G:/Git/bin/bash.exe .codex/scripts/task_guard.sh start显式20scope登记，保护276path成功。WindowsSystem32 bash为WSL不可用，不再用它。
- 生产允许：server/LanSyncProtocol.java（new）、LanClient.java、LanTlsServer.java、server/process/Action.java、bean/Backup.java、bean/SyncOptions.java、main/ui/dialog/OneKeySyncDialog.java、mobile/ui/dialog/SyncDialog.java、server/process/Manage.java仅可修改以阻止绕过新协议/敏感日志，绝不重新开放被Nano拒绝的HTTP/manage/sync/start。
- 资源允许：main/res/values/strings_sync_compat.xml、values-zh-rCN/strings_sync_compat.xml、values-zh-rTW/strings_sync_compat.xml（new），values/strings_lan.xml若确有必要；无需样式/布局重做。
- 测试允许：test server/LanSyncProtocolTest.java、LanSyncClientTest.java，bean/BackupSyncCompatibilityTest.java、SyncOptionsCompatibilityTest.java，ui/dialog/OneKeySyncGenerationGuardTest.java仅相关源码契约随行为改，androidTest server/LanSyncCompatibilityTest.java。
- 唯一文档本文件，含research/plan/ledger/recovery，不另开spec/plan/research文件。不改其他追踪文件，新增fixture内嵌在现有允许测试中。

## 3. 代码证据与最小问题
- LanClient:89-137固定证书TLS+token；Nano/LanTlsPolicy明文控制路径拒绝；LanTlsServer:98-101 /lan/info只UUID；不能破此契约。
- Action:208-231 mode0双向/mode1接收/mode2反推，callback必须reciprocalpair；:348-419 选项控制归档先写再Backup.restore，缺少协议预检；malformed Backup.objectFrom返回空对象，SyncOptions.objectFrom缺失退高权限默认，force可先delete后空写。
- Backup:145-173同步整行insertOrUpdate；缺字段getX返回空列表；未知/缺失行字段可能被Gson默认覆盖。旧schema不得冒充删除或用默认零值覆盖新数据。
- OneKeySyncDialog:359-427目前在包装归档前不知对端能力；:435-467维护取消generation与call，保留。
- mobile/SyncDialog:180-226提供history/keep三mode+force路径，不可漏掉协商/安全失败语义；Manage:620-670有历史HTTP出站实现但入口被硬拒绝，不重新放行。

## 4. 决策完整的wire合同
### 4.1 安全能力协商
- 新增独立GET /lan/sync/capabilities（无body/query，先Action.authorize(session,"sync")，保持接收开关/配对/本机敏感写权限闸门），返回JSON对象 device=当前UUID、protocol=1、features=受支持选项名数组。features按现有SyncOptions名：config、history、keep、follow、search、settings、spider、webHome、loginState、remoteRelay、mpvConfig（只公布已有正确实现）。应用build号不参与判断。
- 发起协商复用当前paired pinned TLS。只在已配对、固定证书HTTPS得到404（路由缺失）时选legacySecure（旧unknownroute在鉴权前返回404，不能把它称凭据已验证；后续action仍由对端鉴权）（config/history/keep）。401/403/timeout/TLS失败/3xx/malformed/错误device/未知protocol必须失败，不降级、不缓存“legacy”、不发业务/归档。
- 未知optional feature忽略，已知feature交集；protocol不支持则明确拒绝。/lan/info继续UUID，PC S1兼容不受破坏。
- 每次独立操作先协商，不做长缓存；协商call应能随UI取消或最少generation gate确保取消后不打包/不发送。
### 4.2 两新端与新→旧安全端
- 两新端仅发已支持交集；全能力可保持当前行为。旧安全端404只允许config/history/keep，对所有其他SyncOptions显式false，paths=""，force=false。legacyBackup仍是现有字段JSON，不把新envelope套在旧backup字段外，不改mode语义。若backup选history/keep却未选config，旧接收端不会建cid映射，故必须在读取/打包前明确拒绝并提示补选接口；不静默config=true。单独history/keep路由有显式配置上下文，保留可用。收藏key内嵌@@@cid与cid字段必须一致重映射，不能只改cid。
- 在打包读取本地数据库/创建ZIP/导出凭据前，计算实际选项；若用户原选有被排除项，以现有本地UI确认/可行动提示明确列出旧端限制，再仅发送同意的基础子集；若交集为空失败而非空同步成功。此确认是产品交互，不是agent工作审批。
- 发给新端的参数携带syncProtocol=1（简单独立marker）；发旧端可省略marker以保持原wire。请求新端mode2时，同样携带能力或同步选项；反向callback也要协商目标能力，不能只保护UI发送点。
### 4.3 旧→新接收与安全校验
- 未带syncProtocol视为legacy payload（不是未授权）；只在既有pairedTLS内允许config/history/keep基础项。唯一旧合同例外：type=history且非空configKey且完全没有syncProtocol字段时，先进入既有PC scoped handler（保留授权/mode/force/载荷语义），不让本Android改造改变PC公共合同；显式携带任意syncProtocol时均需严格Android预检，不能用configKey绕过。未知/非整数syncProtocol拒绝400/409在归档、DB、pref、回推前；新协议选项类型严格，畸形JSON明确拒绝，不允许高权限默认。
- 未带marker且显式要求敏感/文件/未知选项：明确拒绝请求并提示只选接口/历史/收藏，不静默剥离仍返回全成功。旧端用户按基础子集发送可用；接受无options的单独history/keep老路由需专门安全投影，不启用默认敏感项。
- 对backup/targets先严格JSON类型、领域字段/选项存在性检查再任何副作用；配置映射用interfaceKey优先/完整URL匹配兜底，不把peer本地cid视为统一身份。缺领域字段保留本机而不是空列表替换，null/畸形不作删除。未知字段不写入偏好，不执行未知功能；缺少行字段保留本机当前行已知新字段。继续保护已有墓碑，不把缺行当删除。
- 兼容操作只非破坏merge；legacy或有能力削减时force=true拒绝/禁用，不能clearAllTables或整表delete。同key历史/收藏按时间与现有删除语义，旧快照不能覆盖本机新记录；新增项目可加入。旧包配置仅作interfaceKey或URL+type稳定映射，不更新已存在的本机完整行；history/keep单选同样需要映射上下文，无法可靠映射先拒绝，不套peer本地cid。tmdbSeasonProgress缺失保留本机，存在时仅新于本机者入库；历史导入必须保留本机墓碑截止，旧活记录不复活已删项。legacy不承诺传播删除/任意新版字段经旧端中转无损。
- 文件/设置在双方明确支持时才允许；必须先完成所有元数据校验，再保持现有对应处理顺序，验证失败零文件/DB/pref副作用。不同schema不应隐式转换成空Backup。

## 5. Best-practice research（决策已就绪）
访问日期2026-12-01；A=现行源码/官方规范，B=成熟项目源码与测试；来源实际读取，不把搜索摘要当实现依据。
|等级/来源/版本|支持事实、适用/限制与决策影响|
|---|---|
|A 本repo @c2acd4c9867d712f47cf6b83cd5dd343e267eeff，§3精确代码点，docs/KN-1-7-lan-receive-authorization-decision.md:171-179,199-228|现有安全基线拒绝HTTP，已固定证书与配对，不能用旧端兼容撤回安全；保留原infoUUID，用独立caps路径|
|A RFC6709 https://www.rfc-editor.org/rfc/rfc6709 §4.1/4.7（已读全文提取，有50k截断但相关条款可读）|能力交集、未知必需扩展cleanfailure，版本不能假设全量向后单调包含；安全功能不静默discard。选独立protocol+feature清单，非app版本|
|A Proto3 official https://protobuf.dev/programming-guides/proto3/ 更新与UnknownFields（已读正文）|binary能保留unknownfields不等于JSON能保真；默认值/字段缺失需小心。WebHTV是JSON/Gson，不引入protobuf；使用presence-aware校验，未知字段非任意执行/保存|
|A RFC9325 §3/4 https://www.rfc-editor.org/rfc/rfc9325.html，前S1记录实际读取并保留在PC docs/phase5/research/ANDROID-LAN-SYNC-01-best-practices.md:49|TLS降级风险，协议降级不应变安全降级；继续TLS1.2基线|
|B Syncthing v1.29.2 d35213f2f555762be2f1f810075ad609219b8ac4，https://github.com/syncthing/syncthing/blob/v1.29.2/lib/protocol/deviceid.go 与tests；Kopia e8daf1138b836f13a512adc336b43eafc815917e internal/tlsutil.go/tests及PR5610/5637；前S1资料已读代码测试/maintainer讨论|固定证书设备身份与真实pin错误负例有成熟先例；不照搬其wire/语言，保留本机实现；不要求所有客户端始终最新版|
|A/B 已有Android LanSecureIntegrationTest/LanTlsPolicyTest与KN17设备证据；前S1本机135test/17analyze及scope结果|只读历史证据不是本轮通过；新协议与回调兼容要新TDD和手机/TV编译/真实TLS验证|
|限制/不适用|没有单一可原样cherry-pick的上游补丁，因此“上游方案”对比采用RFC/成熟特性协商模型；无需论文/性能benchmark（不涉及新算法/吞吐优化）。已有maintainer与实际fieldissue证据见前S1研究，若本轮发现Android特有未解阻断再定点补查，禁止漫游。|

### 备选裁定
- no change：当前新/旧无能力知情和缺字段保护，可能失败或覆盖，拒绝。
- 直接放开版本/HTTPfallback：当前根本无app版本equals门槛；不能解决安全/数据契约，拒绝。
- 原样采用成熟系统全新protocol/数据库复制：双端一次性升级、依赖与维护成本大，不满足最小迁移，拒绝。
- WebHTV窄适配：独立caps+TLS404基础档+presenceawaremerge，复用原backup/mode、双向pair，选用。代价是更早HTTP旧端仍需至少升级到安全基线，旧端只基础项；用明确提示而非静默假成功。
- 回滚：revert任务原子提交；保持TLS拒绝明文，不回退密钥/配对基线、不删用户数据。新增caps客户端404退基础档仍安全；无法保证的更早旧版本不宣称兼容。

## 6. 任务书与runs
|ID|边界/产出|状态/runs|
|---|---|---|
|R facts|只读旧wire/4方向matrix与关键风险|accepted 1/3；已定位整行DAO覆盖、cid映射、墓碑/TMDB进度与404鉴权边界，全部交I实现|
|I common|§2生产/测试/资源，共用协议+旧端适配+调用点TDD|accepted 3/3；17文件，3轮所有具体缺陷已修复，Lead独立46tests、API28隔离7runtimefixture通过，Standards/Spec scoped reviews fixed|
|V Lead|最终diff、独立定向JVM、双flavorAPK/隔离instrumentation与review|accepted 3；46JVM/7API28隔离runtime tests pass，正常Mobile/Leanback arm64 Debug双APK build exit0（13m55s），sourcehash不变；全部已知缺陷路由并解决|
|C Lead|一次guard finish原子commit+annotated recovery tag，不push|closing 1；最终独立证据与产物已登记，下一命令task_guard finish只提交本任务路径并立即tag|

## 7. 验证与证据
- RED先证明：未知协议在write前失败、404旧端真实能力/错误caps不降级、legacy缺字段不清空、旧快照不盖新、未授权/错误pin零业务请求；不能用contains替代真实行为测试。
- JVM优先：LanSyncProtocolTest/LanSyncClientTest/BackupSyncCompatibilityTest/SyncOptionsCompatibilityTest、相关Lan*和OneKey cancellation；共享core只一轮定向，不重复广域矩阵。
- Gradle使用JAVA_HOME的JDK21，G:/Git/bin/bash.exe ./gradlew；build/tmp/logs位于已有ignored构建或工作区.local路径（先确认ignore，否则放F:/temp/android-lan-sync02证据），避免新未跟踪侵入guard。outer run_code与pwsh超时都足够覆盖单轮，不拿timeout当任务结束。
- 最终mobile+leanback arm64 debug Java/assemble及需要的androidTest包同轮，不全ABI/native重编；日志保存一次后读摘要。每个成功check无相关修改不重复。
- 设备：已有4模拟器，用户包com.silent.android.webhtv在5554/5558都存在；不卸载/清除用户数据，不直接安装替换除非先识别隔离测试包与数据保护。无法安全隔离即使用真实TLSfixture+flavor构建明确证据等级，不能宣称设备互通。
- UI纯提示/添加兼容确认，无样式重做；如改变布局则按相同场景Before/After，可靠Before无则After+说明；逻辑纯文案无需像素证据。

## 8. Run2验收缺陷与确定的适配补充
- Lead独立132tests、双DebugAPK+MobileandroidTest构建exit0，但不代替数据语义验收；review发现真实新→旧CID/key错配，原emptykeepfixture掩盖，未accepted。
- 新→旧映射接缝冻结：每次操作临时TLS listener使用现有证书/UUID/相互配对凭据，合法TLSport范围、只接受期望sender鉴权form keep回推，仅在内存收oldconfigs，不导入targets、不写DB/pref。旧mode2keep+临时devicebase会回送Config.findUrls，客户端只采验证URL/type/id（老projection不含interfaceKey）；出口投影config/rows/CID/key/legacy/sourceHistoryKey到目标ID。无法匹配/多匹配/超时/无空闲口时业务写入前拒绝；finally关listener，取消后晚回包不能落主服务。无永久staticmappingcache，无HTTP查询、不改配对。
- 旧→新baseline选项带paths但spider未选：在严格确认没有非基础项后ignore inertpaths；旧config自动syncFiles归档可以接收但必须当已披露ignored part清临时，不打开/解压/执行/落文件。仅syncFiles可ignore，login/MPV/unknownpart拒绝。结果/本地UI提示基础同步文件跳过，不误称全项。
- 其余必须修正：callback-onlyhistory严格config类型/身份验证且读数据不Config.find创建；墓碑legacyKey必须用legacySite/Vod身份匹配；Reader key cid在reader后缀前须正确map；归档保持原固定顺序；generation测试不得index=-1伪pass并保留每个归档cleanup断言。
- fixture升级：oldreceiver用独立内存DB模拟baseline仅改cid不改key，seedold4/new99并使用非空历史/收藏验证canonicallookup/no duplicates；oldsender携真实baselinepaths与autoZIP，验证新端零文件restore。角色标签不等于四个实际旧APK。

## 9. Run2剩余真实阻断（禁止带缺陷finish）
1. config projection保留source interfaceKey：old restoreConfig先按interfaceKey后URL，sourceURL U/keyB而oldU/keyA、V/keyB会将projectedid4转到old5，cid/key再错。出口须去掉不可信sourceinterfaceKey或目标映射真实key（旧keepmapping不含key），exactURL+type投影应主动去掉sourcekey。fixture必须模拟baseline优先级而非只URL，A/B交叉case。
2. old keepmapping仅Config.findUrlByType(0)；newbackup默认包含live/walltype1/2，projectLegacy要求全config匹配导致普通有直播设备失败。最终冻结legacy出口仅点播：保留type0configs及关联watchhistory/type0keeps，明确告知直播/壁纸配置和直播收藏不含；不要求非选点播项映射，不删远端数据，不静默全成功。入站oldbasic/fullcontext和newnew/本地backup保持原范围；点播无匹配/歧义仍先拒绝。
3. 临时capture只在parseBody前authorize，读body后accept前必须重复sendercredential/localWrite检查，与main Action.dispatchAuthorized的副作用前gate一致；revokewhilebodypause回归应证明collector不采/返回拒绝，后续业务不继续。

## 10. 隔离设备预验（Run2产物，不替代最终acceptance）
- 2026-12-01 18:43逐一aapt核验隔离APK applicationId=com.silent.android.webhtv.sync02test、test=.test且targetPackage匹配，设备emulator5554/API28上该ID不存在；只安装这两个新包，不替换用户应用com.silent.android.webhtv。5558已不可见，使用可用5554。
- 运行adb -s emulator-5554 shell am instrument -w -e isolatedSyncFixture true -e class com.fongmi.android.tv.server.LanSyncCompatibilityTest com.silent.android.webhtv.sync02test.test/androidx.test.runner.AndroidJUnitRunner，exit0，OK (6 tests)、10.922s。log F:/temp/android-lan-sync02/run2-device-fixture.log。实际测试应用生产TLS+临时capture及独立old/new内存DB，证明夹具能够执行；不是四个历史APK，不用于消除§9已发现缺陷。
- Run3仍必须新增sourceinterfaceKey交叉、普通直播/壁纸过滤及paused-body授权撤销负例，并在最终新包中重验；测试source/产物hash和code正确状态分别核对。

## 11. 最终独立review（runtime未通过前不accepted）
### Standards
- android-sync02-standards只读复核：缺guard时indexOf=-1伪pass已修为非负要求；archive/MPV/login逐个cleanupassert恢复；生产归档恢复固定SyncFiles→MPV→LoginState。两项均fixed，未做runtime声明。
### Spec
- android-sync02-spec最终run3/3只读复核：legacy sourceinterfaceKey移除防老端key-first错配；非点播配置在明确合同/三语提示下过滤且old/new非点播数据保留；capture读body后授权/代际重新校验。三项均fixed，0 unresolved Critical/Important于这次scoped审查。
- 先前mode2historyconfig读操作不建配置、reader key CID slot、旧path/自动ZIP、lineage/timestamp/fieldpresence修复经前次复核；原emptyfixture被真实非空CID4/99+keyA/B/cid5旧优先级模型替换。
- 所有子代理审查只读；最终46test属于实现者，不替代Lead。Lead已亲读这些实际改动与新partialTLSbodylatch回归代码。最后尚需新隔离APK运行证明，而不是依据compiled fixture宣布成功。

## 12. Lead最终运行验收（正常APK构建完成后闭环）
- **接受范围**：新旧应用版本可不同，双方已有TLS1.2固定证书/配对/本机写权限且接口完整URL+type匹配时，兼容档只同步点播接口、观影历史、点播收藏。新旧四角色按共用协议在夹具中覆盖；没有执行四个真实历史APK安装组合，不宣称任意历史APK均兼容。
- **最终独立JVM与隔离构建**：job pwsh-6a46fce95a8f4fa6 exit0，BUILD SUCCESSFUL in8m33s；46tests，0failure/error/skipped；来源manifest F:/temp/android-lan-sync02/lead-run3-source-manifest.json，构建期间17源码/资源/测试SHA256 mismatch0。Log lead-run3-isolated-build.log。
- **隔离产物**：isolated-final-mobile.apk SHA256 EA57D939D513F17351E8A6770DF69C89BEEFF4013ADA33A4CD03325E1E85E150；isolated-final-mobile-test.apk SHA256 0D7C8E6B00776DE6752827B1685B331993560F3C82AB8225475699F233CDEF6D。aapt确认app/testapplicationId及targetPackage均仅本任务com.silent.android.webhtv.sync02test/.test；没有替换用户包。
- **API28真实TLS/Room运行**：emulator-5554，仅更新本任务隔离包。最终command adb -s emulator-5554 shell am instrument -w -e isolatedSyncFixture true -e class com.fongmi.android.tv.server.LanSyncCompatibilityTest com.silent.android.webhtv.sync02test.test/androidx.test.runner.AndroidJUnitRunner，实际exit0，**OK (7 tests)，12.307s**。log F:/temp/android-lan-sync02/lead-final-device-fixture-corrected.log。
- 七用例包含：新capability授权/方法/无query保护与原UUID响应、错误身份/写权限关闭拒绝；partialTLSbody parse-entry latch后撤销pair或关localwrite必须403且collector无结果/DB无写；独立old/new内存DB IDs4/99和keyA/B/cid5优先级冲突、非空历史/收藏及reversecallback的canonicalkey/cid/content/no-duplicate；旧自动无效ZIP只跳过不解压；mode0畸形内容不回调；旧history/keep无config选择的前置失败；字段presence/新旧时间与墓碑防复活/缺领域不清表。
- **调用故障分类**：首次am instrument参数用了PowerShell变量属性误解析，组件变为空导致测试未启动，APK已安装无需重装；改为明确component字符串后实际7测试通过。随后的日志regex闸门因转义误判，工具code1不是测试失败，直接读取已保存正文确认OK7无FAIL/INSTRUMENTATION_FAILED，不再次跑已成功测试。未要求提权，不清设备/用户数据。
- **尚未发布**：最后只生成正常applicationId的Mobile/Leanback arm64 Debug APK，用普通无init Gradle命令（offline/no-parallel），源hash再次核对；job pwsh-ddf2825679a549b6正在执行，正常APK最终坐标在完成后登记。代码验收通过但guardfinish尚未执行，不夸大产物完成。
- **风险已路由**：旧CID/key错配、sourceinterfaceKey优先级冲突、Reader key slot、legacy inertpath/implicitZIP、lineage删除截止、readonlyhistorycallback建配置、archive顺序/guard断言变弱、postbody授权race全部回原实现者修复并对应RED/GREEN或runtime负例；没有在已知缺陷未修情况下ship。非本任务Leanback instrumentation旧errorText资源失败保持不改，使用Mobile共享core实际runtime和双flavor生产构建，未声称TV instrumentation运行。

## 13. 最终正常APK产物与闭环
- **构建**：job pwsh-ddf2825679a549b6 exit0，BUILD SUCCESSFUL in13m55s；普通无init/offline/no-parallel的MobileArm64_v8aDebug和LeanbackArm64_v8aDebug，aapt核对均applicationId=com.silent.android.webhtv。完整日志 F:/temp/android-lan-sync02/lead-final-phone-tv-build.log，manifest F:/temp/android-lan-sync02/final-artifact-manifest.json；17任务源码/资源/测试hash在构建期间未变化。
- **手机Debug APK**：F:/temp/android-lan-sync02/final-mobile-arm64-debug.apk，204,845,581 bytes，SHA256 BC6273B407427BC505185813D6D42934C14FF96D8A4DB765FA0B24E4DF549F36。
- **电视Debug APK**：F:/temp/android-lan-sync02/final-tv-arm64-debug.apk，213,369,060 bytes，SHA256 01EAAC4D5E2632182ABA0FE018A632D028016917BB8266A27D0FC216BBA34DC0。
- **未发布/未覆盖安装**：正常APK仅构建并保存到证据目录，用户包未替换；测试只在本轮新增isolatedsync02test/.test运行，API28 7 tests通过。不是签名Release交付，不推送/发布。
- **兼容界限**：只升级手机或电视一端，可在双方已有固定证书TLS配对/授权、点播接口完整地址与类型匹配的前提下使用基础兼容档；临时反向mapping需要相互配对/本机接收与写权限。无此安全基线的历史HTTP旧端仍拒绝。旧档仅点播接口/历史/点播收藏，非点播/登录态/文件/删除传播/任意新版字段经旧端中转不承诺；新端capabilities协商只用现有feature交集，不按app版本号相等判断。
- **最终验收结论：ACCEPT本任务范围**。独立46JVM、真实API28隔离7TLS/Room、正常双flavorAPK通过；两轴scoped源review固定，已发现的全部具体缺陷修复并回归。未在四个真实历史APK/双真机中运行，不将fixture角色矩阵升级为该证据。
- **原子闭环**：按AGENTS.md用任务guard finish，verified记录46JVM+7API28+双APK和范围，提交本任务17代码/资源/测试文件及本唯一文档，自动annotated recovery/ANDROID-LAN-SYNC-02/<timestamp>。保留276初始dirty，不push。若finish安全闸门失败则不强行commit，直接处理其准确原因。

## Recovery anchor
Irun3/3与Lead验证已accepted。最后正常手机/TVarm64DebugAPK build exit0，两包正常ID/上述SHA256/17任务文件hash未变化；独立46JVM+API28隔离7TLS/Room成功，Standards/Spec所有具体阻断fixed。guardANDROID-LAN-SYNC-02仍active，dev3basec2acd4c9867d712f47cf6b83cd5dd343e267eeff，276初始dirty受保护。无未路由已知缺陷；更早HTTP旧APK拒绝、legacy点播范围/相互配对要求、fixture不是四真实历史APK已明确。下一步唯一：立即task_guard finish创建本任务原子commit+annotatedrecoverytag（不push），交付commit/tag与最终APK路径，不追加构建/测试/搜索。
