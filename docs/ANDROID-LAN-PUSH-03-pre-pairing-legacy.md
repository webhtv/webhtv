# ANDROID-LAN-PUSH-03 — 新版主动向无对接码旧版发送APK/配置

> **已撤回（2026-12-03）**：用户要求相关改动全部回退。安全配对、TLS 控制通道、设备/敏感操作授权，以及依赖该模式的混合版本同步和旧版发送分流均已撤回；以下保留为历史记录，不再代表当前行为。当前恢复旧 HTTP 控制方式，详见 [回退记录](LAN-ROLLBACK-20261203-restore-legacy.md)。

Goal：旧端不用先升级或获取对接码，新版明确主动发送APK文件或接口地址列表。只补此单向操作，不把paired-only同步冒充用户原需求。
Architecture：独立typed LegacyLanPush sender，APK/配置界面每次选择旧版模式；不改LanClient/LanTlsServer/Action/Nano鉴权。默认安全配对仍在，旧HTTP是明确知情例外，不自动fallback。
Tech stack：Java21、已有OkHttp/Gson/Guava、Material dialogs、JUnit/MockWebServer与Android instrumentation；不加依赖。

## 1. 已定与安全限制
- 用户明确“要的就是能和之前的同步…至少新的能往旧的推送APK或配置”，授权该单向明文兼容；此前“所有旧端已有TLS”假设撤销，不再要求先升级旧端。
- 旧端无TLS不能由新端单方面获得加密/认证。HTTP可能被同LAN监听/篡改；UUID二次核对只防误投，不能认证身份；plain SHA256也不能防主动篡改。UI必须明确告诉目标IP/名称、动作/文件、明文风险，包括可能带token的配置URL。
- 每次产品操作显式选择“无对接码旧版发送”；这不是agent计划审批。安全默认发送不变，新接收端仍pairedTLS；证书错/403/超时不自动转HTTP。
- 排除双向同步/old→new接收、历史/收藏/设置/登录态/凭据、ZIP/脚本文件、apk_url代理下载、静默安装、PC/播放器/native/依赖。APK received不等于安装，配置received不等于已加载可播放。

## 2. 基线/保护/文件范围
Android F:/Workspace/webtv3/webhtv，dev3，3afab8522383326628a1e5e9db19020ff3bcc059，tracked clean，276预存untracked全保护。Guard ANDROID-LAN-PUSH-03 standard已active，13scope含本文。使用G:/Git/bin/bash.exe，不用System32 WSL。
Allowed production：main/server/LegacyLanPush.java(new)、main/ui/dialog/LegacyPushConfirmDialog.java(new)、main/ui/dialog/OneKeySyncDialog.java、mobile/ui/dialog/ApkPushDialog.java。
Allowed resource：main/res/layout/dialog_one_key_sync.xml（只新增独立全宽配置旧版按钮，不压挤原bar）、三locale values/values-zh-rCN/values-zh-rTW strings_legacy_push.xml。
Allowed tests：src/test server/LegacyLanPushTest.java、LegacyConfigPushTest.java、ui/dialog/LegacyPushEntryTest.java，src/androidTest server/LegacyPushCompatibilityTest.java。
共12代码/资源/测试文件cap；唯一doc为本文。不改既有安全传输/接收门禁/旧任务doc/其他测试/依赖。

## 3. 真正对接码前版本的接口
一手旧版本5c750e5d8fa7c4821a33053acf8b729ef58e3cb5，R已read-only核验，不是后来的paired baseline。
- Action.java:60-69与Nano.java:95-106无接收鉴权；/device JSON可查uuid/type（Device.java:33-34）。
- APK Action.java:210-245：POST /action?do=apk，multipart file字段apk；name默认app.apk，size正值才核对，sha256提供才核对，PM实际验证APK，成功200 “APK received”，只排队打开安装器，失败400。
- 配置 Action.java:186-207,368-404：POST /action?do=sync&mode=1&type=backup，options.config=true其他全部false、paths空、force=false，backup仅config数组的{id,type,name,url}。旧Backup.java:145-175,189-208按URL/type增加/更新（不发sourceinterfaceKey），无records就没有CID/key映射问题。
- 不调用Backup.create(options)：旧/新会夹带site/live/site_names等；sender必须专门生成config-only对象。接口地址types0/1/2可发，省略域不代表clear，forcefalse不清表。没有匹配老endpoint就清晰报不支持，不能称所有历史版本兼容。

## 4. Acceptance
### Typed transport
- LegacyLanPush仅允许APK文件和config rows两类，没有任意action/body API，不发Device/Credential、Authorization/Cookie或账号状态。每次fresh OkHttp.Builder，无全局interceptor/proxy/cookie/retry，Proxy.NO_PROXY、followRedirects=false、followSslRedirects=false、retryOnConnectionFailure=false、有限timeout。
- 目标只http literal RFC1918 IPv4、9978–9998端口/默认9978，无userinfo/query/fragment/其他路径；拒绝public/loopback/linklocal/multicast/IPv6/hostname。只显式包内test seam允许loopback随机端口，生产不可绕过。
- 每次先限大小GET /device，strict JSON UUID/type匹配snapshot，错误身份/超限/redirect/取消/超时零业务payload。确认IP/uuid不是密码或认证，UIwarn。操作取消和界面销毁在probe/prepare/post前都检查generation，并取消activecall，不能残旧callback复活旧意图。
- configuration构造只含configrows {id,type,name,url}，无其他字段；nonempty、types0/1/2、http(s)远程URL且无userinfo，拒绝local/file/clan/proxy/javascript。token query可存在但明确明文风险；不得导出设置/prefs/sites/脚本。无效行不假报全成功。
- APK来自现有preparedfile，非空/.apk/上限既有512MiB，typed上传name/size/sha256/type/apk，保留进度和取消，不称安装完成；HTTPerror不重发。
### UI
- APK开始prepare之前先显式选择安全配对（默认推荐）或无对接码旧版，旧选择经风险确认再prepare，不自动fallback，保留原选文件与cancel/lifecycle。
- OneKey新增“向无对接码旧版发送配置”按钮，仅selected+toRemote+notrunning可点击；只发接口地址，与历史/设置复选状态无关，读取DB与构造载荷必须在确认后。不偷偷改变现有securestart/pull/选项。
- 每次confirm目标snapshot、风险和有限范围；取消或换设备/关闭后不能发。成功copy区分旧端收到APK/配置，未安装、未加载、未传文件/登录态。布局与主题沿用，After窄窗/TVfocus证据，无可靠Before则说明。
### Evidence/tests
- TDD behavioral RED→GREEN：trueprepair旧HTTP接收APK原字节/元数据、configonly JSON与optionsallfalse，不是missingclass编译失败或仅role标签。
- Negative：privatehost/port、wrongUUID/malformed/oversize device、3xx外送、proxy/interceptor凭据隔离、cancelprobe/post、400403/5xx不重试、localconfig拒绝、零其他域。请求捕获断言真实wire。
- 实际旧接收器fixture按上述commit oldAction/Backup/Nano逻辑，APK校验包+bytes（不安装用户app），config用内存DB真实URL/type增加/更新/no clear。范围是该旧接口，不泛称所有旧APK。
- Lead独立JVM/security相关回归、手机TV构建、isolatedpkg runtime与After；子代理不assemble/install/commit/guard。证据只F:/temp/android-legacy-push03，别在非ignored.local污染guard。

## 5. Primary-source gate
访问2026-12-01。A当前/旧源码与官方规范、B成熟本地规则/测试。已read actualsources，非搜索snippet。
A old5c750完整Action/Backup/Nano/Device/Config，上述精确位置；R ready报告确认无pairHTTP/required metadata和config-onlyrow方案，事实不是新pairedbaseline。
A current3afab852 ApkPushDialog:106-124,252-310、OneKey:362-445、Action:352-386；强制pair facade阻旧投递，独立outbound不改接收鉴权。manifest usesCleartextTraffic=true，不需全局网络策略更改。
A Android official https://developer.android.com/privacy-and-security/security-config 已全文读取，HTTP允许不等于安全；API28默认禁明文可由应用optin，WebHTV已optin，本功能typed限界。
A RFC9110 https://www.rfc-editor.org/rfc/rfc9110 已读正文（reader50k截断，相关HTTP语义可读），拒绝redirect/retry避免把POST数据送别处；不能把HTTP/UUID当认证。
A RFC9325及此前本地LAN安全决定与tests：旧端无TLS无法同等secure，本轮是用户明确单向例外，保留receiver安全，不做全局fallback。
B ApkUrlPolicy/ApkUrlPolicyTest、LanSyncClientTest等已成熟literalIP/noProxy/noRedirect与请求捕获约定；现有公网HTTPS下载policy不可直接复用到反向privateHTTPupload，取其窄校验惯例，无新依赖。
证据分类适用说明：没有外部cherry-pick proposal，“上游”是精确旧本地receiver；相关维护/field evidence就是用户实际旧端需求与git历史、已有APK网络policy/tests。非新算法/性能优化，不需论文或benchmark，不做无界外部research。
Alternatives：nochange/先升级旧端不满足；全局关鉴权/自动明文fallback扩大风险拒绝；USB/云非主动LAN主需求；选explicit typedlegacyoutbound达到实际旧端投递但诚实暴露HTTP风险。Rollback revert本任务只移除旧入口，安全pairedcore不变，不清数据/不push。

## 6. Task book/runs
|Task|Boundary/evidence|Status runs|
|---|---|---|
|R|trueprepair旧wire只读|accepted1/3，fullcommit/metadata已核实|
|I|12code/resource/test paths，完整两个入口+typedtransport+TDD|accepted2/3；独立真实旧HTTP配置与206146145-byte APK接收/哈希/PM成功，超时/代理/取消竞态等具体缺陷全部修复，原新版接收保护不变|
|V|Lead独立diff/JVM/oldHTTPfixture/dualflavor/After|accepted2；独立初35与受影响15JVM各自exit0，配置/renderer+After及完整APK实际接收通过，正常手机/TV双APK Gradleexit0与hash一致|
|C|guard原子commit+tag，dirty保护，不push|closing1；所有结果已登记，立即task_guard finish只提交本任务13路径并创建annotatedtag|

## 7. Lead审查与当前证据
- I run1/3已ready12文件，真实HTTP transport/config 13与异步slot/GUARD等共35distinctJVM acrossbatches自报通过，生产Mobile/Leanback与MobileAndroidTestJava compile通过；没有设备/图片/APK最终assembly/commit。
- Lead亲读typedtransport完整host/probe/SocketFactory/cancel/whitelist与UI生命周期/slot、旧Nano/Roomfixture代码、3locale风险copy。没有改新版接收鉴权/依赖。标准review确认declared12paths、无trackedtestweakening、0具体Medium+。
- Spec首轮未读完statusblocked，不计通过；续审run2/3已读取指定核心transport/probe/cancel/whitelist/UIconfirmation/slot与旧Nano/Roomfixture，最终0具体Medium+。新接收安全保持不改，oldHTTP为用户明确单向例外；审查只读不等于runtime成功。
- Lead独立JVM+isolatedMobile/TV/APKtest build job pwsh-6579d06bdfe64e1d正在执行，源manifest F:/temp/android-legacy-push03/lead-source-manifest.json。图像目前无可靠Before、After尚未产生，不作视觉通过结论。

## 8. 实际设备发现与修复路由
- Lead独立job pwsh-6579d06bdfe64e1d exit0，35tests/0failure/error/skipped，隔离Mobile/TV与MobiletestAPK构建成功；12tasksource哈希未变化。隔离手机APK约204,871,737 bytes，SHA256 B5FE17E460AB440FAC36AA6FAA8F02A82F3B2BAF372954D06DE3A17116AB3548；test396DD39B1EB90552A522E4AC52FAB8EE12B5180D6C1A6A6365B0D2AB4F3633DC。
- 首次安装前检查误以为本任务pkg已存在，安全闸门准确停止、未安装；后确认app/testID均空，aapt核对包/target后仅安装com.silent.android.webhtv.legacypush03test与.test到emulator5554/API28，不碰用户包。
- 实际runtime class有3tests（不是2），adb instrument退出0不能当测试成功：config旧URL/type内存DB恢复与native renderer通过，完整sourceDirAPK上传1fail，InterruptedIOException/SocketTimeoutException等待响应。log F:/temp/android-legacy-push03/lead-final-device.log，运行45.34s，确实FAILURES1。
- 日志显示NanoHTTPD处理完成后客户端已经断开，响应Socketclosed；LegacyLanPush同时只有8sread/write与20scall，既有TIMEOUT_SYNC_TRANSFER为10minutes。已回I run2/3明确诊断分段耗时、适合大APK有限预算及延迟response回归；不缩小APK/不删除PM或hash验证/不降低取消与代理门禁。
- renderer生成externalfiles的legacy-config-after-360/720.png已pull到F:/temp/android-legacy-push03，Lead已read_image两图：360dp/1.3x与720dp下独立legacy配置按钮完整可见，保持原actionbar不重排，相关聚焦assert通过。无可靠Before，只有After及说明；不重复已成功config/renderer，不扩大UI修复。

## 9. 超时修正独立复核
- Lead读修正execute/client factory：probe/config依旧4sconnect/8sread-write/20scall；APK独立freshclient使用已有600000msread-write/call和4sconnect。逐调用active指针/取消、finally两个client清理、Proxy.NO_PROXY+directsocket/noCookie/noRetry/noRedirect保持。Spec最后run3/3只读复核0具体Medium+，不把源码审查当device通过。
- 独立改动验证job pwsh-47f14e1cdd744770 exit0，15tests/0failure/error/skipped，Mobileisolated/testAPK成功，12tasksource在构建期间未变。log F:/temp/android-legacy-push03/lead-run2-isolated-build.log。修正isolatedmobile SHA256 01335652DC3E8903B55864E6E96BFFEAE3EC759D64D56181F823B9C72FCA4446；test B7C98311AE83EF055AFE86A021B323D4D5AA2B435777C6A0BD58B514C947877A。
- 已核验修正app/test包名targetPackage，仅更新本轮创建的.legacypush03test/.test，用户app不动；最终runtime只跑此前失败的完整sourceDirAPK方法，真实PM/hash断言不减，log lead-corrected-full-apk-device.log与external legacy-apk-timing.txt。配置/After未改已成功不重复。

## 10. Lead完整APK验收结果与已路由风险
- **实际完整APK成功**：job pwsh-ca7c3000bffd4cb0 exit0；emulator-5554/API28，仅本任务隔离legacypush03test及.test，执行原失败的originalHttpReceiverValidatesActualApkWithoutOpeningInstaller方法，**OK (1 test)，29.224s**，完整sourceDir **206,146,145 bytes**。哈希/PM/packageName断言全部保留，未触发安装器、未安装到用户包；不是缩水payload替代。
- 真实阶段记录F:/temp/android-legacy-push03/lead-corrected-full-apk-device.log与legacy-apk-timing.txt：sender_start98ms；firstbody6467ms；bodycomplete15014ms；receiverparsecomplete22986ms；metadatahash25033ms；PMvalidation25548ms；capturehash/ready27086ms；senderresponse27322ms；expectedhashverified28820ms。上传后的解析/校验窗口确实超过原8sread/20scall，分离APK预算与短probe修复已实证，而非猜测“慢网”。
- **其他成功证据不重复**：先前runtime配置URL/type rowinsert/update和不清原历史/收藏/live通过；renderer360dp/1.3font与720dp焦点/按钮通过，Lead读取两张After（原图路径本目录，未有可靠Before）。布局与config源在timeout修复中未改，不做成功检查reassurance重跑。
- **独立验证层级**：初轮35JVM含安全回归一次通过，超时修正后仅15受影响transport/config tests独立复验通过；两者有重叠，不称总50distinct。逐批源码manifest验证未改，最终来源lead-run2-source-manifest.json。新版TLS/client/receiver与接收鉴权未编辑。
- **风险闭环**：开发中实际发现的systemSocks ProxySelector绕过、APK销毁取消/按钮高度遗漏、旧projection覆盖新operation、完整APK响应timeout均修复并有行为RED/GREEN或完整runtime；没有已知阻断遗留。仅明文固有监听/篡改风险为用户明确的单向兼容取舍，产品确认文案逐操作提示。收到APK≠安装、配置地址收到≠加载，UI不假报。
- **标准/规格审查**：Standards0具体Medium+；Spec最后scope复核0具体Medium+，明确HTTP例外是用户需求不是自动fallback，splitfinite预算/cancel/双clientcleanup均保持；审查未替代runtime。没有Session路由allowlist记录，仅显式选择provider/model，不称authorizedroute。
- **证据限制**：接收器按真实prepair commit5c750e5d8fa7c4821a33053acf8b729ef58e3cb5的HTTPAction/Backup/Nano协议构造并实际收完整APK/配置，非四个历史APK全部安装实测。更早无apk或backup端点版本清晰失败，不泛称所有古老版本；同LAN literalprivateIP/9978–9998、目标uuid只防误投不是认证。

## 11. 最终产物与验收闭环（2026-12-01 22:39 UTC+08:00）
- **本轮目标ACCEPT**：新版可通过明确选择的旧HTTP发送入口，把APK或接口配置地址列表主动推到没有对接码的旧端，不要求旧端先升级。新版默认安全配对发送与接收鉴权不变，不自动fallback。保留真实明文风险提示，UUID仅防误投非认证。
- **正常包构建**：job pwsh-873744dac6b8414b 的Gradle实际BUILD_EXIT=0，BUILD SUCCESSFUL in15m9s（169tasks），MobileArm64_v8aDebug与LeanbackArm64_v8aDebug均成功。aapt核对为正常com.silent.android.webhtv，12任务源码/资源/测试SHA256未变，未覆盖用户应用。
- 构建后的记录脚本写manifest时误用裸true导致PowerShell后处理exit1；这不是Gradle失败。仅改为布尔值并核对已存在产物/sourcehash，清单修正exit0，没有重跑成功构建。完整日志F:/temp/android-legacy-push03/lead-final-normal-phone-tv-build.log，清单final-normal-artifact-manifest.json。
- **手机arm64 Debug**：F:/temp/android-legacy-push03/final-mobile-arm64-debug.apk，204871717 bytes，SHA256 333BBE584CB4D1F4DC8D06C9F7C71A6A26E1165B9ABC6FE211454DD15B336A1C。
- **电视arm64 Debug**：F:/temp/android-legacy-push03/final-tv-arm64-debug.apk，204942516 bytes，SHA256 F894D7444B8A5187BD7FFB3EAB26C07A18808B45A955B995E976273E35D01ACE。
- **如何使用**：APK推送选目标/文件后选择“无对接码旧版…”并确认目标与明文风险；配置在一键同步选设备/推送方向后点击独立“向无对接码旧版发送配置”，发送远程接口URL类型0/1/2，不带本地文件、脚本缓存、历史收藏、设置或账号状态。配置URL含token也可能被明文旁观，提示已明确。
- **验收证据**：独立初35JVM及超时改动后15受影响JVM各批0fail（有重叠，不合计distinct）；真实API28旧HTTP/Nano/Room接收配置且不清其他domain、native360dp/1.3x与720dpAfter，Lead已看图；修正后的完整206146145-byte sourceDirAPK实际收到并全部hash/PM通过，29.224s，未打开安装器。没有真实历史APK全版本安装测试，不承诺所有古老版本都有这两个端点。
- **风险与缺陷已路由**：新客户端systemSOCKS proxy选择、APK销毁取消、按钮裁切、异步旧projection覆盖新operation、完整APK响应短timeout全部已针对性修复与行为验证，无未解决已知阻断。只有用户明确接受的旧HTTP固有无保密/防篡改能力，产品逐操作提示，不等同TLS。
- **闭环**：本任务12个代码/布局/资源/测试文件+唯一任务文档，共13guard scopes；276初始未跟踪路径保持。立即task_guard finish原子commit并创建唯一annotated recovery/ANDROID-LAN-PUSH-03/<timestamp>，不push、不发布、不替换设备用户包。手机/TVAPK是Debug而非签名Release发布。

## 12. 2026-12-02 用户反馈：配对入口与上传后接收确认

- **本轮范围**：guard `LAN-PUSH-INPUT-20261202`，quick-fix；基线 dev1 / 3ad7586f240b4c2b999ac79e81768dbbaf8f218d。仅配对弹窗、已有提示、旧发送失败诊断及直接回归测试；不改协议、接收鉴权、成功凭据或自动回退行为。
- **初始保护**：.scratch-goal/、ProxyChunkedResponsePolicy.java 和对应测试为先存未跟踪工作，guard 共登记373个初始dirty路径，均排除本轮提交。
- **已核实入口**：LanRemotePairDialog.java 原实现输入框初始GONE，仅证书探测成功且勾选完整指纹确认才显示；失败时一直隐藏。计划始终显示但禁用，只有成功探测且确认指纹才启用，并明确提示。电视现有入口为设置「局域网控制授权」生成8位码；HTTP9978对应安全TLS10978。发现HTTP设备不证明安全服务可达。
- **已核实回包**：LegacyLanPush.java 仅在HTTP200且APK正文不是精确APK received时产生截图错误。8586301eadae9ddb29f4f8d321c6864edb94ce7a的Action.java:64–99没有apk分支，完整读取POST后未知动作默认200/OK，足以产生100%却未收APK；支持始于57a10940052f38685fac34e93ea158f1c627d985。既定prepair版本5c750e5d8fa7c4821a33053acf8b729ef58e3cb5成功仍为APK received。当前新版明文/action应403，因此不能把截图目标身份或实际运行包认定为当前源码。
- **决策与验收**：不接受裸OK/HTML/空/任意JSON为APK成功。用MockWebServer复现完整写出后200/OK仍明确拒绝，不重试；补中文诊断且不泄露任意响应正文。配对UI以真实控件状态回归覆盖探测/失败/未确认/确认/撤销确认，保持8位码与指纹校验；视觉变更需After并注明Before限制。两子任务诊断run1、实施run2（各上限3）；Lead独立审diff、定向验证后原子提交与恢复标签，不push、不覆盖设备用户包。
- **证据边界**：用户192.168.1.11:9978不在可用ADB设备中，尚无其实际POST响应/运行包证据；本轮只能修复已证实的入口可用性与失败诊断，不能宣称真实电视已经接收成功。回滚为撤销本轮单一提交，不回退先存工作。

## 13. 本轮验收与已路由风险（2026-12-02，CST）

- **回归闭环**：旧发送新增3方法先RED3/3（/tmp/legacy-response-run2-red.log），修正后完整LegacyLanPushTest15+LegacyConfigPushTest3均GREEN，44s、exit0、18tests/0failure/error/skipped（/tmp/legacy-response-run2-green-retry.log）。配对5个真实控件回调用例先RED4/5（/tmp/lan-pair-input-red.log和.xml）；Lead独立定向批10方法中9通过，只有native renderer测试配置失败（/tmp/lan-push-input-lead-final.log）。只复验受影响截图方法，最终20s、exit0、1test/0failure/error/skipped（/tmp/lan-push-input-native-attached-compatible.log），不重复成功用例。18传输/配置方法与Lead4个传输方法有重叠，不相加称22独立；6个UI方法分别已验证。
- **视觉验收**：360px/mdpi、SDK28、日间Material实际对话框native Bitmap绘制；Lead读取并检查 /tmp/lan-pair-input-after-unconfirmed.png、after-confirmed.png、after-probe-failed.png。输入始终可发现，探测失败/未确认禁用，确认后启用，无裁切。无可靠Before，采用After-only并明确限制；不是用户电视截图或实机网络成功证据。
- **审查**：Lead独立核对最终diff和安全状态；只读lan-fix-review审查针对3ad7586f240b4c2b999ac79e81768dbbaf8f218d，未发现具体medium+缺陷。成功仍只接受APK received，配置仍只接受OK；指纹确认/8位码/固定安全消息/不自动HTTP回退保持。没有Session allowlist记录，显式模型路由不称authorized。
- **开发缺陷已路由**：共享Gradle结果目录竞争串行恢复；renderer参数顺序修正后还有未挂载ScrollView mAttachInfo空指针，配对子任务已到run3且未验收，因此Lead按R8任务级回退，仅修测试主循环挂载；Shadows重载访问已移除FingerprintManager的stub编译问题改用已javap确认的ShadowLooper.idleMainLooper，像素渲染最终通过。不关闭失败gate、不删除渲染测试、不改产品逻辑。
- **实机限制**：192.168.1.11:9978只读/device与10978/lan/info均2s连接超时；当前正常新版明文/action应403，而用户截图是200+非APK确认，目标运行包/接收服务尚未核实。历史未知apk动作默认200/OK只是已证实反例，不能当作用户实际回包。此次不宣称用户实机接收已恢复。

## 14. 正常构建与交付（2026-12-02，CST）

- **构建通过**：job bash-fdfb85486c824158，BUILD_EXIT=0，2m28s、169tasks；命令 bash ./gradlew :app:assembleMobileArm64_v8aDebug :app:assembleLeanbackArm64_v8aDebug --console=plain。日志 /tmp/lan-push-input-final-apks.log。aapt2对真实APK及output-metadata均确认正常包名com.silent.android.webhtv，不是旧wakeproof隔离缓存。arm64 Debug产物，未安装/发布/推送到用户设备。
- **mobileArm64_v8a**：/home/maple/Workspace/webhtv/dev1/webhtv/app/build/outputs/apk/mobileArm64_v8a/debug/app-mobile-arm64_v8a-debug.apk；204972886 bytes；SHA256 42d8aa86c1e42b195e8bb4e4b9028f9c4b283129bdb7c700e0f29c8fd943f3ab。
- **leanbackArm64_v8a**：/home/maple/Workspace/webhtv/dev1/webhtv/app/build/outputs/apk/leanbackArm64_v8a/debug/app-leanback-arm64_v8a-debug.apk；205060021 bytes；SHA256 9a23cdb1ff975b15b08c25a2c567ed0dae85cc2b0d0bfbffc661fa82e249dfd4。
- **源码一致**：两生产Java与strings_lan哈希在最终构建前后已核对，未发生额外修改；既有未跟踪工作保持。验收内容仅为已证实的输入发现性和错误诊断，不承诺用户无法连接的电视实机接收成功。

## 15. 2026-12-02 授权模拟器双包实测

- **授权与边界**：用户指定模拟器并允许不同包名安装；原输入192.165.50.3:5555探测超时后，经工具明确选择已连接192.168.50.3:5555（LIO-AN00/API28/x86_64，多ABI含arm64）。基线82b31af3c334999e7166444c67a5356565801a64；新guard LAN-DUAL-VERIFY-20261202仅本文件，373初始dirty保护。生产代码和既有测试源码只读。
- **隔离执行**：仅新建com.silent.android.webhtv.lanverifyphone、com.silent.android.webhtv.lanverifytv及各.test四包（安装前确认均不存在）；不覆盖/清数据/停用现有正常包或其他旧测试包。临时init脚本、附加instrumentation、APK与证据均放/tmp/lan-dual-verify-20261202，忽略构建输出可变。子任务dual-device-verify run1/3独占设备和Gradle，Lead仅文档。
- **验收标准**：两个真实独立进程经证书探测与真实输入/勾选完成8位码配对，实际pinned TLS上传有效完整APK，收到APK received并核对receiver文件size/hash/PM；采集未确认/确认/成功截图与日志；验证新receiver拒绝旧明文HTTP。只有fixture/构建通过不能算产品实测通过，不承诺用户TCL实机复现。

- **实测阶段更新（23:31 CST）**：临时隔离构建先修init调用，再绕开无关leanback旧androidTests的R.id引用，仅setSrcDirs本任务fixture；生产源码未变。最终build3 57s通过，四包aapt身份与target已核、安装Success，独立APK保存在/tmp/lan-dual-verify-20261202。首轮两个角色各1test/1failure，电视生成码成功，但Android9单UiAutomationService被电视截图占用，手机截图在配对前失败；未传输、不作通过结论。子任务只修临时截图资源释放并重跑。Lead读取失败截图发现58–64byte ASCII cat错误，而非PNG，要求runner仅保存成功二进制输出并清旧result/done，防陈旧产物误验收。

## 16. 双包实机集成验收通过（2026-12-03 00:07 CST）

- **结果与执行链**：子任务三轮因UiAutomation截图占用和错误安装旧temp快照均未验收，Lead按R8仅接手这一任务。生产/既有测试源码未改。先把最新app/build测试APK复制到owned temp并安装，设备pm path/base.apk的SHA256与构建源逐包相等，证据 /tmp/lan-dual-verify-20261202/lead-installed-test-hashes.json。手机test SHA256 353628a1c03258822aeaf36288c3a8f491b5ddcd1dd5b3e556582105b8483be9；TVtest SHA256 451fba4547955029d1a37cb7e753fee47eb5a145c2514b5ecc0949208e450de1。
- **新增阻断已闭环**：正确测试包实际走到配对UI，但首次启动文件权限弹窗遮挡数字输入。Lead读截图与dumpsys focus、HomeActivity/PermissionUtil调用确认后，仅对两个owned包授READ/WRITE_EXTERNAL_STORAGE，逐条确认granted=true，并在host输入前强制断言前台为phone包。只改temp runner，保留真实控件勾选/8位输入/提交回调，不直调pair绕开UI、不弱化断言。
- **真实运行通过**：命令 python3 /tmp/lan-dual-verify-20261202/lead-permission-run.py；job bash-dab7f07a60704609、DEVICE_SCENARIO_EXIT=0。sender: 24.803s / OK (1 test)；receiver: 37.384s / OK (1 test)。Lead独立解析两个新结果JSON、检查日志OK而非只看adb退出码；生成脱敏acceptance清单 /tmp/lan-dual-verify-20261202/lead-permission-run/lead-acceptance.json。
- **跨进程与配对**：手机 com.silent.android.webhtv.lanverifyphone PID 10301、TLS 10979；电视 com.silent.android.webhtv.lanverifytv PID 9843、TLS 10978。真实TV弹窗生成码、phone完整指纹探测后未勾选输入可见禁用且无凭据；勾选启用、Android输入事件输入8位码、点击提交成功callback并重载持久凭据。两进程在同模拟器、AndroidId相同但app私有数据/Keystore/凭据隔离，不伪称两实体设备。
- **完整APK验收**：生产ProgressRequestBody+LanClient向真实TV TLS/action上传phone完整sourceDir：206249669 bytes；发送进度等于总长，HTTP200/精确APK received。receiver保留实际pushed缓存文件，PackageManager解析为com.silent.android.webhtv.lanverifyphone；发送/接收SHA256均 a7cf1f4b892255b43f34470c2cb7de5c225357224267008b26625ca757be00a1，Lead独立assert大小/哈希/包名全等。旧明文/action?do=apk明确HTTP403 / Secure LAN transport required；不放宽成功校验、不回退HTTP。
- **真实视觉证据**：/tmp/lan-dual-verify-20261202/lead-permission-run 下phone-unchecked.png、phone-checked.png、phone-code-entered.png、phone-paired.png、tv-code.png、tv-received-installer.png均有效PNG；Lead已读未勾选/勾选/配对后及安装确认四图。电视收到后显示约196MB系统安装确认页，未点安装、不覆盖phone或正式包。没有可靠同场景Before，After-only限制保持。
- **设备与产物交付**：四个owned phone/tv及.test包保留已安装，只force-stop owned app；已有正式/旧测试包未清数据、未覆盖、未停用。本次app/build APK路径已是隔离applicationId，不能再当第14节正式包使用；保存的隔离包为/tmp/lan-dual-verify-20261202/{phone,tv,phone-test,tv-test}.apk。
- **覆盖边界**：实际配对UI与生产传输facade/真实receiver通过，未走完整ApkPushDialog选文件与方法选择链；同机回环不覆盖实体手机-TV路由、防火墙或原192.168.1.11 TCL运行版本。此次测试不作该实机已修复/已安装结论。无新增未路由产品缺陷；所有已发现阻断为上述测试执行/启动权限配置，已纠正并取得真实证据。

## Recovery anchor
LAN-DUAL-VERIFY-20261202以dev1/82b31af3c334999e7166444c67a5356565801a64为基线，单文档scope、373初始dirty保护。双owned应用各1设备测试通过，真实UI配对、206249669byte完整APK size/hash/PM/ACK及明文403通过；6张有效After、Lead审图与独立断言完成，安全摘要/tmp/lan-dual-verify-20261202/lead-permission-run/lead-acceptance.json。子任务3轮后Lead只修temp安装来源/权限/前台输入。无repo生产变更，原TCL未测；app/build现为隔离包。下一步唯一：立即guard finish提交本次验收记录和恢复标签，不push，不重复成功检查。
