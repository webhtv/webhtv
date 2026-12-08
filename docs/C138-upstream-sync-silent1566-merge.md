# C138 · dev1 合并 Silent1566 最新 WebDAV、字幕与网络修复

## Recovery anchor
- 用户授权：合并 webhtv/webhtv 的 Silent1566 最新改动；在 dev1 本地完成 merge、验证与恢复标签，不 push。
- 基线 bf65a136d2854baf7ef7884c9281b750294a852e；目标 dd60007d49f76a76c0e5e408b8ce88e6657c4c38；共同祖先 3611171d6c5204014d32e6464a7d1452b21dac9e。
- Lane upstream；guard C138-upstream-sync-silent1566-20261207；范围为来源差异126个路径、本记录及用户追加批准的DebugLogStoreTest.java。
- 保护 .scratch-goal/、两个未跟踪 ProxyChunkedResponsePolicy Java 文件，共373个文件，SHA-256快照 /tmp/webhtv-c138.pe7ks2/protected.json；不编辑、不暂存。
- 2026-12-07 13:39 CST(+0800)估计30–40分钟，目标14:10–14:20；整合15–20分钟，验证10–15分钟，收尾3分钟。
- 当前：Lead验收通过，22个冲突已解决且无unmerged；双端ARM64 Java、App 35类267项、CatVod 5类45项、ASS双ABI产物和19项脚本测试通过。保留本地历史文档；373个保护文件未改、未暂存。
- 交付：由task_guard将本记录与全部任务范围变更原子闭合为一个两父merge提交和annotated recovery标签；实际提交/标签以包含本记录的Git提交和guard归档为准。
- 下一步：无后续实现；未push、未发布APK。如需发布或设备回归，另行授权。
- 恢复后14:13 CST确认仅/tmp的5.6GB tmpfs耗尽，主磁盘尚有88GB；原始证据复制至app/build/c138-verification/evidence-initial，未删除其他任务文件。双端ARM64 Java已编译通过；267项App测试有202项通过，65项受临时文件写入/Conscrypt加载环境阻塞。其余已通过门禁不重跑。
- 14:17 CST Lead将22个冲突路径精确暂存，373个保护文件字节仍一致且未暂存；收尾发现9份来源删除的历史文档仍在删除列表，按既定保留决策从HEAD恢复后，该删除列表已清空。

## 最佳实践与决策
访问/复核日期：2026-12-07。来源为用户明确指定的分支；不另行设计产品、网络协议或播放器架构。

|证据/等级|支持结论、适用性与限制|决策影响|
|---|---|---|
|webhtv/webhtv 下列26个提交及双方源码/测试，A|精确来源和本地差异；自动合并不能证明语义兼容|逐块保留双方意图并独立验证|
|本地 C137、E4-LIBASS 唯一任务记录及现有回归测试，A/B|预载所有权、字幕初始化与fallback为已有合同|不得整文件覆盖本地后续修复|
|冻结目标 docs/C-WEBDAV-FULL-encrypted-sync.md 及 WebDav* 测试，A/B|加密同步、因果恢复与焦点设计已有证据；来源设备结果非本机验收|复用方案，合并本地初始化与凭据保护|
|冻结目标 C-TV-LIVE-AUTH 与 C-TV-REDIRECT-PROXY 唯一任务记录，A/B|直播认证与逐跳代理路由已有设计及来源测试|保留认证作用域、取消和请求归属合同|
|冻结目标 exo-ass-lock.json、build-provenance.json、MANIFEST.sha256及验证脚本，A|双ABI预编译产物输入和完整性证据|校验哈希、ELF及包装，不盲目重建native|

证据类别：精确源码/提交/测试直接检查；官方规范、成熟项目及PR/issue/revert复用以上唯一任务记录的既有引用，并核查本次后续修复。不提出新算法或性能结论，额外论文/博客/benchmark不能改变三路保留方案，不重复通用研究；新发现的未决契约必须上报Lead。

替代方案：不变更不能满足合并目标；整文件照搬上游可能覆盖本地修复，排除；选择窄适配三路merge。上游删除本地开发文档与当前留档规则冲突，保留本地已跟踪记录及来源必要增量；所有来源提交进入合并祖先。

验收：无unmerged条目和冲突标记；目标成为最终HEAD祖先；保护文件字节不变且不入提交；双端ARM64 Java编译、受影响JVM测试及ASS双ABI完整性验证通过；实际布局风险提供前后截图或After与无可靠Before说明；不声称未运行的设备/性能验证。
回退：基线见上；已提交后使用 git revert -m 1 <merge-commit> 创建新提交，不reset、不改写历史。

## 全量来源提交台账
仓库：https://github.com/webhtv/webhtv （Silent1566）
|完整commit ID|内容|处置|
|---|---|---|
|`3f3031748882713455a47ded88c58ce6956fcb1c`|fix: release download resources for the affected Pan proxy jar|合并并保留本地后续修复，定向验证|
|`f69db83746312b0ad98ea4c38eb907bb024a6fd0`|docs: research fully offline Android character voice replacement|合并并保留本地后续修复，定向验证|
|`78634fefd4faf1852b414b6ec9e309144de8b655`|docs: prioritize lightweight offline voice conversion candidates|合并并保留本地后续修复，定向验证|
|`f3f0eddf06df698979b857fb1fd79bee78e766cf`|docs: audit Exo ASS device compatibility and plan ARMv7 support|合并并保留本地后续修复，定向验证|
|`c5b447b3a55fbc74ce483c2b9cc7dd64238f5ea7`|feat(exo): ship ARMv7 libass and dual-ABI ASS verification|合并并保留本地后续修复，定向验证|
|`e519fdefefa46bccc6f7a86b97062f9d8e2b03e8`|chore: keep local task docs out of the repository|纳入历史，保留本地开发记录|
|`4e30ffaf219b1db15fe5662aeff6f9820e2b32bf`|fix(mobile): inset live player below the status bar|合并并保留本地后续修复，定向验证|
|`2275aaedb86ea8808c5c386a6269765f91301e48`|fix(cache): whitelist safe cache cleanup and protect history/keep on config delete|合并并保留本地后续修复，定向验证|
|`0eedf2f806dd569c95c82269945bb8ce30a5d495`|Merge pull request #163 from yyyyy114514/fix/safe-cache-preserve-userdata|合并并保留本地后续修复，定向验证|
|`b62afc277610eaa5ccbc8792f1d4fb83066fea87`|Merge origin/main into Silent1566 and align ASS publication verification|合并并保留本地后续修复，定向验证|
|`ef052f6253ca528725d2f1e888c2d14e2a1fde5b`|feat(exo): discover same-name local sidecar subtitles|合并并保留本地后续修复，定向验证|
|`58d3d5d84fb613c483b910cc8334d97787b010ca`|Merge E4-LIBASS Exo local sidecar discovery|合并并保留本地后续修复，定向验证|
|`b299c9901fa3f432076a38f69f5b7c0a2e7872d0`|Integrate C-TV-REDIRECT-PROXY upstream redirect routing|合并并保留本地后续修复，定向验证|
|`432f189791c00837da7d37e90560a0517c3a81c0`|Merge C-TV-REDIRECT-PROXY into Silent1566|合并并保留本地后续修复，定向验证|
|`f71344ca238200b7a2803949cb691bb499eb8a98`|合入 Exo 直播来源认证与 5561 模拟器验收记录|合并并保留本地后续修复，定向验证|
|`3481716b11b06cd2bf565873ade7160802e3ea7c`|feat(sync): add encrypted bidirectional WebDAV sync on Android|合并并保留本地后续修复，定向验证|
|`327f3432023808ad51638257a6ff7134bb85ff2c`|fix(webdav): allow explicitly configured HTTP collections|合并并保留本地后续修复，定向验证|
|`95c1e312b7f90a22138bd15e08dd649885dbd096`|fix(webdav): explain sync warnings and request storage access|合并并保留本地后续修复，定向验证|
|`91d052d35c3c1ff3189b851ac4720f4e0e15c6df`|fix(webdav): show safe failure stages and unconfirmed transfer totals|合并并保留本地后续修复，定向验证|
|`acf9736afc73f36cab0149f2a0d7fc2cd55838ab`|Fix causal WebDAV recovery conflicts|合并并保留本地后续修复，定向验证|
|`d5fbcdc14289195a6cc80a8f69bcfd42f3c675c0`|Fix WebDAV index HTTP 201 handling and checkbox focus visibility|合并并保留本地后续修复，定向验证|
|`810c526a05c85e15f46663721b488135fa9fd886`|fix(webdav): focus address field when TV dialog opens|合并并保留本地后续修复，定向验证|
|`b696e9accbd088bbe5341eb3112e82dc1158ed23`|fix(webdav): ignore outside touches on TV sync dialog|合并并保留本地后续修复，定向验证|
|`2e65cb3421c0499b8db8aabb08160cf2934b2523`|fix(webdav): preserve TV focus on outside touches|合并并保留本地后续修复，定向验证|
|`20c845d7e4eed5ef838ff584ed15e107c000ed09`|fix(webdav): explain local capture warnings safely|合并并保留本地后续修复，定向验证|
|`dd60007d49f76a76c0e5e408b8ce88e6657c4c38`|WebDAV: sync verified history without inferring missing data deletes|合并并保留本地后续修复，定向验证|

## 本次验证与审查
- 首次CatVod定向测试在编译测试阶段失败：DebugLogStoreTest仍调用已从生产代码移除的trimLines/readTail。对照HEAD证明生产/测试两文件都未被本次merge修改，分类为既有测试过期。
- 用户通过范围决策明确批准仅增加 catvod/src/test/java/com/github/catvod/crawler/DebugLogStoreTest.java，迁移等价断言至现有日志实现；不改日志生产行为、不削弱门禁。网络子任务run 2/3继续处理。
- CatVod重新同步离线缓存缺失的依赖后通过：5类45项，失败、错误、跳过均为0（lead-catvod-tests-online.log）。
- 独立ASS验证通过：19项Python测试；锁定ARM64/ARMv7产物、JNI及946个Media3 class条目通过（lead-ass-tests.log、lead-ass-verify.log）。未重建native二进制。
- 首次App Java编译定位本次合并遗漏PreCache的Nullable导入（app-gate.log:247–254），播放器子任务run 2/3补齐后双端ARM64 Java已通过。该轮额外ARMv7 APK任务因非必需Python依赖下载耗时，已取消；不把双ABI产物校验表述为APK构建通过。
- App JVM门禁：35类267项中首次202项通过；主磁盘临时目录解除了5项文件系统失败；Robolectric配置 `robolectric.conscryptMode=OFF`（本机无Android Conscrypt JNI，且相关用例不验证该JNI）后，60项中56项通过、4项实质失败。未改仓库构建、测试过滤断言或生产TLS。失败：LocalSubtitleDiscoveryTest.java:126/160（期望FORCED实际DEFAULT）、WebDavDataRoomTest.java:124（Following DAO主线程限制）、WebDavRuntimeDialogTest.java:60（默认态文本色不符）。日志 `app/build/c138-verification/app-{tmpfix,host-provider}-gate.log`。已重新派给原负责组，并由Lead逐项验收后闭合，见下文。

## 最终验收与关闭
- App 35类267个唯一用例全部通过，零失败、错误、跳过；按原始用例集合核对每个重跑结果，不重复计数或忽略失败。明细 `app/build/c138-verification/final-jvm-evidence.json`；末次构建 `app-final-manual-track-gate.log` 为 BUILD SUCCESSFUL（22秒）。这是分轮定向验证汇总，不表述为一次完整矩阵通过。
- 四项合并测试适配：提供方强制字幕fixture显式提供FORCED；手动选择按本地PlaySpec.defaultSelectionFlag既有逻辑断言DEFAULT|FORCED（与既有ExternalSubtitleInputTest/PlaySpecTest一致）；WebDAV旧备份fixture在worker调用create/restore；配色fixture绑定本地既有主题token，并补测pressed/disabled。生产字幕选择、Room主线程保护和配色未因测试适配改变。
- 播放器run 3/3后余下一项手动标记断言由Lead接手；实际失败expected 2/actual 3，核对两父PlaySpec.setSub与本地既有测试后修正。WebDAV run 2/3与其余3项已分别通过。不留已发现未路由缺陷。
- 两端ARM64 Java编译通过；CatVod 45项和ASS脚本19项通过；ARM64/ARMv7锁定ASS产物及946个Media3条目完整性验证通过。没有原生重编译、完整APK装配或本次设备播放证据。
- UI变更为新增WebDAV入口/对话框；Mobile Live源码和布局保留HEAD，对话框既有palette selectors保留HEAD。本次测试修复无生产布局/样式变化，不冒称有设备Before/After截图。
- 风险与处理：缺失Nullable导入已补；旧DebugLogStoreTest获用户授权后适配实际实现且保持等价断言；/tmp耗尽改用ignored build内临时目录；宿主Robolectric Conscrypt JNI缺失用既有受支持OFF模式运行非JNI断言。完整androidTest的既有无关fixture编译问题未扩展处理，本次不把设备门禁算作通过。
- 闭合调用适配：上游新增 `plans/REALTIME-VOICE-REPLACEMENT-RESEARCH.md` 已列入批准scope且工作树/索引/来源blob一致（9b4ba17ef7acc1561019ea27346cca366f69b800），但本地保留的 `plans/` ignore规则使guard普通add被拒。仅对guard此次该精确路径的add显式追加force；不改ignore、guard代码或范围/保护检查，其他Git操作原样执行。
- 最终范围审查：无unmerged、冲突标记、范围外tracked变更或历史文档删除；373个初始保护文件SHA-256一致且未暂存；guard finish负责最终暂存范围/空白检查、merge提交和紧随的本地annotated恢复标签。未push。

## 5555 实机补查：WebDAV 状态对比度与连接失败（2026-12-07）
- 设备 192.168.50.3:5555、用户 0；合并版 ARM64 电视 APK 安装成功。增强设置的 WebDAV 对话框：深色面板 #2A2F34 上固定深色字 #202124，在故障状态区域几乎不可读。Before: app/build/c138-webdav-device/before-status.png（1920×1080 原图在同目录，仅供本地核验）。
- 仅对已配置的 WebDAV 索引发起无凭据、禁止重定向的只读 GET，设备收到 HTTP 401，证明当时可以连到服务端。配置为内网 IPv4 HTTP（不涉及 DNS 或 HTTPS 握手）；401 只对应匿名探测，不能推断用户凭据有误。既有结果只显示通用网络错误，未保留原始异常，无法追溯当次失败；未重试同步、上传、删除或清理数据。
- 回退基线为合并提交 b7e3ccf7fbac4ccc4b071800fda6f64fd07745fa；保护 task guard 记录的 373 个初始脏路径。没有定位到传输代码根因，不修改传输。
- 状态、表单正文、提示和动态冲突文字改用与面板配对的 Material 明暗主题色；未改布局、焦点配置、按钮配色或同步逻辑。首轮 Robolectric 失败系通用测试主题缺少提示色属性；改用生产主题后，19 项对话框定向测试（含明暗对比度）全部通过，ARM64 电视 APK 构建成功（app/build/c138-webdav-device/lead-final.log）。
- 按用户批准在原设备先关闭自动同步并仅保存设置，再保留数据覆盖安装、启动；重启后确认自动同步仍为关闭。未更改地址、凭据和模块选择。同设备、同一深色主题及 1920×1080 视口下，以本地保存状态作对照，避免触发云端同步；文字对比度由 1.19:1 提升为 10.48:1。对照裁图：app/build/c138-webdav-device/{before,after}-saved-status.png。

## 5555 临时包：WebDAV 错误诊断修复（2026-12-07）
- 显式 HTTP 支持提交 327f3432023808ad51638257a6ff7134bb85ff2c 已包含在修复前的分支，已合并目标 dd60007d49f76a76c0e5e408b8ce88e6657c4c38 的 WebDAV 核心与修复前本地一致。复现确认：请求外的普通 IOException 被错误归为网络失败；之前的提示和保留日志不足以确认设备上那次失败的原因。
- 使用现有诊断类型区分本机状态准备/读取、索引校验、本机捕获/应用、状态保存等阶段，并细化常见传输异常与表单验证提示。仅记录固定阶段、原因及已知 HTTP 状态和 ETag 类别，不记录原始异常、地址、路径、凭据或响应内容。未改同步协议、传输许可或覆盖判断。
- 红测复现 unknown 被错误判为 network；在主磁盘临时目录运行 8 个 WebDAV 测试类共 98 项通过，包含本机状态失败零请求、只读 GET 后本机捕获失败、HTTP 200 索引无效、口令和中文表单/同步提示。宿主机 /tmp 空间不足导致的首轮环境失败已绕开；未扩大到无关 Room/JNI 门禁。ARM64 电视 APK 构建成功，日志 app/build/c138-webdav-temp-appid/diagnostics-verified.log。
- 只在 192.168.50.3:5555 保数据覆盖安装 com.silent.android.webhtv.webdavtmp；设备 APK 与本地构建字节一致，临时包加密配置文件校验值不变，原包安装时间不变。未确认临时包自动同步关闭，故未启动新进程；本轮未向真实 WebDAV 发请求，未验证真实同步。回退基线：35d10fa4a0f200d1d110c139bc00c998b12f7028。

## 5555 临时包：旧偏好模块兼容（2026-12-07）

### Recovery anchor
- dev1 基线 257905337bed3e239915e6b46f6cd78b8950e814；guard C138-webdav-prepare-failure，quick-fix，保护记录的 373 项初始脏路径。真实服务权限已用完：仅临时包一次 GET 200，索引校验通过；后续只允许原加密索引在设备上离线重放，不改原包、配置或自动同步开关。
- API 28 用数据库副本及缓存索引复现 WebDavEngine.plan 归属校验失败：24 项偏好云端 SPIDER、本机 SETTINGS、无基线，24/24 属于相对上游的 APP_PREFS 增量。不记录键、内容、配置、ETag 或异常原文。
- 已批准并实现：冻结 56 个历史 SPIDER 偏好身份；对这组身份按 SETTINGS 选择、计划、应用和确认，保留既有云端标签，拒绝其他归属冲突。合成旧索引红测在原归属检查失败；首轮套件唯一失败由旧基线安全警告的测试断言过严导致，已修正断言并补全提示对本机同步历史的说明。
- 最终 Gradle 回归：17 类共 159 项全部通过（失败、错误、跳过均为零）；arm64 Leanback 临时 APK 构建成功。API 28 离线使用同字节候选 APK 回放缓存，24 个原不一致项不再阻断准备，识别到共 28 个旧标签项；HTTP、远端写入、本地应用均为零。回放副本与临时包原加密配置字节一致，确认未启用自动 WebDAV，安装包没有包替换接收器。
- 只读审查与 Lead 验收未发现本次批准范围内的阻断问题。线标签兼容不等于保留同一数据目录降级到旧上游后可继续同步：新版确认会使用本机逻辑归属，回退程序不应被当作迁移或重置同步日志的手段。
- 22:30 CST：仅在 192.168.50.3:5555 保数据覆盖安装并启动 `com.silent.android.webhtv.webdavtmp`（WebHTV WebDAV 临时）。已安装 APK 与离线验证候选字节一致，UID 与原包不同；临时包加密配置在安装前后及启动后不变，原包路径和安装时间不变。HomeActivityCurrent 已处于前台。未向真实服务再次发请求或执行真实端到端同步。
- 交付与回滚：由任务守卫把本次八个文件原子提交并打 `recovery/C138-webdav-prepare-failure/…` 本地恢复标签。需撤回时参考先前诊断提交 257905337bed 重新构建同 ID 临时包；不动原包、不清日志、不重置云端。

### 决策与验收
- 一手证据（2026-12-07）：合并目标 dd60007d49f76a76c0e5e408b8ce88e6657c4c38 的 Backup.webDavPreferenceOwner 对普通未知偏好默认 SPIDER；本地 APP_PREFS 增量使其归 SETTINGS。上游 WebDavModule 已将可选模块与固定索引所有者分开；WebDavDataCodec.identity 不以模块为偏好身份的一部分。现有别名测试和设备重放直接支持这一路径。
- 不改会反复阻断。原样沿用上游分类会让本版「设置」开关错失这些偏好；批量改写索引标签会让旧版反向报错。选窄兼容：冻结可确认的历史偏好身份，只识别 SPIDER/SETTINGS 这组差异。本地选择、应用和确认仍按 SETTINGS；保留已有线上归属，新建这些历史键时用上游可识别的归属。旧 SPIDER 基线不作为设置删除证据；不因别名本身发布。其余归属冲突仍阻断并显示具体原因。
- 上游未提供独立归属迁移可照搬；沿用同协议的模块选择与固定身份分离做法。HTTP/WebDAV 标准不规定加密索引内模块；其他项目、论文或性能报道不能确认本项目的历史清单。保留原数据校验、加密、因果边界和条件发布；不新增请求、依赖或 ABI，归属查表为固定小集合。
- 模拟服务验证旧索引的上传、空本地下载、冲突选择、未选设置不处理、不从旧标签推断删除，以及未知冲突安全阻断。设备用现存缓存离线通过准确的准备阶段且网络与应用为零；只覆盖安装临时包，启动须确认不会触发真实 WebDAV。回退以 git revert 或基线临时 APK 保数据覆盖，不回写云端。
