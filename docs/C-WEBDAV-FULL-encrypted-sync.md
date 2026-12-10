# C-WEBDAV-FULL — 当前项目全模块加密 WebDAV 同步

## 2026-12-09 · 模拟器组合输入误关闭重建确认框

### Recovery anchor
- Objective/acceptance: 用户在5561模拟器用键盘/虚拟遥控时确认框消失；重放方向键加遮罩触摸后确认框必须保持显示及按钮焦点，默认取消、左右切换、确认取消及返回仍正常，不执行真实同步或重建。
- Scope/lane: quick-fix / L1直接执行；仅WebDavSyncDialog.java、WebDavFocusInstrumentedTest.java、WebDavRuntimeDialogTest.java和本文档。基线eb44b2b79a63a2b7c06cc2b9039f358ab5474e77，恢复点recovery/C-WEBDAV-FULL/20261209230106-eb44b2b79a63；保护既有app/.cxx路径。23:23 CST开始，目标23:35收尾。
- Evidence/cause: 当前已装前轮新包，单独ADB右/左键均可到达重建/取消；用户报告操作后确认框消失，本轮方向键监听未捕获其当次完整输入。沿用本文既有5561方向键伴随遮罩触摸的现场记录，在真实附着窗口用合成设置重放：右键已聚焦重建，外侧手势随后关闭确认框。红测/tmp/webdav-rebuild-scrim-red.log，1 test/1 failure，断言Remote-associated outside gesture must not dismiss recovery confirmation；不把重放证据写成当次用户完整输入抓包。
- Fix/decision: 只对Leanback确认框设置setCanceledOnTouchOutside(false)，沿用父WebDAV面板既有防误关规则。手机端、布局/配色、显式取消/返回、恢复许可与同步引擎不变；无需新架构或外部研究。
- Verification: /tmp/webdav-rebuild-scrim-green-build-2.log离线构建成功（1m49s），13项recovery/missingIndex404定向测试，0 failure/0 error；Leanback ARM64 Debug及instrumentation APK构建成功。真实5561同输入绿测/tmp/webdav-rebuild-scrim-green.log，OK (1 test)，3.298s；保持重建焦点、左键后遮罩触摸保持取消焦点、确认取消及Back关闭、父面板保持、设置身份不变与无同步均通过。首次编译因Util未限定名称失败，改为本类既有全限定写法后通过；无未修复验收失败。
- Visual evidence: 同设备1920x1080、同主题和合成设置，修复前组合输入后/tmp/webdav-rebuild-scrim-red-after.png只剩父面板；修复后/tmp/webdav-rebuild-scrim-green-after.png确认框保留且重建蓝色焦点可见；此前状态/tmp/webdav-rebuild-scrim-red-before.png。Lead已审阅，不含真实凭据。
- Delivery/safety: 新APK已覆盖安装192.168.50.3:5561，HomeActivity启动Status ok（1542ms）。APK SHA256 6cf9fe8455030d423cfaa592452d4ee0d3ace3ca2dfbdf240089d344e6c2f3a6。测试仅临时替换内存缓存为example.invalid并finally恢复，不保存设置、不触发网络同步/重建、不清数据；监听已结束，未推送。精确用户虚拟键入口的当次事件未抓到；已用同设备已知组合输入完成红绿验收。
- Rollback: 撤销本轮4文件提交可回到上述eb44b2b79a63基线；无数据迁移或依赖/native变更。
- Exactly one next action: 用task_guard finish原子提交4文件并立即创建本地annotated恢复标签，随后交付。

## 2026-12-09 · 重建确认框遥控焦点与可读性修复

### Recovery anchor
- Objective/acceptance: 用户反馈重建按钮无法遥控选中且暗色确认框文字不可读；用户明确批准浅色圆角面板、深色标题/正文、蓝底白字焦点按钮、默认取消和左右切换。仅改确认框，不改同步、凭据、日志或云端数据行为。
- Scope/lane: quick-fix / L1直接执行；WebDavSyncDialog.java、selector_webdav_rebuild_button.xml、selector_webdav_rebuild_button_text.xml、WebDavRuntimeDialogTest.java及本文档，共5个文件。分支wt/silent1566-dev1，基线8dfc01553dda9462db79c1dce8b008eaa50d72a9，恢复点recovery/C-WEBDAV-FULL/20261209221852-8dfc01553dda；保护35个既有app/.cxx路径。
- Cause/fix: 5561 UI层级初始两个按钮均未聚焦，原onShow同步requestFocus没有touch-mode/布局后保障；浅色文字主题与实际深色面板混用。按既有CacheManagementDialog焦点做法，两个按钮允许touch-mode聚焦，布局后仅当前可见确认框聚焦取消；专用左右键处理和焦点方向保证可达，确认/返回键保留框架行为。此确认框显式白底、深色22sp标题/17sp正文、48dp按钮和蓝白焦点态，使用专用资源避免影响其他弹窗。
- Verification: 两条焦点/暗色对比度红测均复现失败（/tmp/webdav-rebuild-focus-red.log）；首轮11/11通过，原生实际左右键捕获另暴露仅靠方向ID不可靠，补充此弹窗专用事件处理后12项相关测试全部通过且Leanback ARM64 Debug构建成功（/tmp/webdav-rebuild-focus-final.log，3m21s）。终审补强“遥控OK在任何performClick前已发起一次恢复”断言，单测再次通过（/tmp/webdav-rebuild-focus-ok.log，31s）。重复点击不重复恢复、取消/返回不恢复、设置/生命周期过期拒绝仍通过。
- Visual evidence: Before为5561的1920x1080截图/tmp/webdav-rebuild-before.png。After为无网络Robolectric原生渲染，中文/night/280dpi，app/build/reports/webdav-ui/rebuild-zh-night-cancel.png及rebuild-zh-night-confirm.png；Lead已检查白底、文字清晰、两个焦点态和无截断。两种捕获环境/视口不完全一致，未获得可逐像素比较的同环境Before，按After加此说明验收，不声称5561新包实机验证。
- Status/risks: 实现、风险定向回归、构建和差异审阅通过；发现的实际键事件问题和OK测试遮蔽问题均已修复并复验，无未路由缺陷。原预计22:44完成，因原生截图及按键事件补强延后，已停止可选扩展。此轮未安装新包、未点击真实重建、未读取凭据、未清数据、未推送。之前显式恢复提交8dfc01553d已按用户要求覆盖安装5561且成功启动，与本轮尚未部署区分。
- Rollback: 撤销本次5文件原子提交可还原确认框；不涉及数据迁移、引擎或外部接口变更。
- Exactly one next action: task_guard finish将已验证5文件原子提交并立即创建annotated本地恢复标签。

## 2026-12-09 · 清空云端后的显式恢复（进行中）

### Recovery anchor
- Objective/acceptance: 普通同步在已有日志但清单缺失时准确报 missing_index；只经手动确认重建当前选中且可读取的数据，双模式保留本机数据/设置，失败不落盘清空日志，并发不能覆盖远端。随后普通同步无多余上传。
- Scope/lane: standard；Engine、Diagnostic、RuntimePolicy、SyncManager、Dialog、EN/ZH webdav资源、Engine/Policy/Dialog/Manager测试及本文档；保护35个既有 app/.cxx 路径。基线 589133d6bd92546bc5d7582908e4565847ca93e5，分支 wt/silent1566-dev1。无真实服务/设备操作、无依赖/native改动、无推送。
- Decision: 用户选“确认后重新建立同步”；HTTP404不是网络断开，也不能证明用户主动删除。拒绝静默恢复、移除防回退、删除残留对象和清空应用。仅当前引擎刚确认缺失清单的同设置/同选项一次性许可有效；恢复重查仍缺失才创建，竞争出现清单立即停止。恢复清单generation继续递增，已有日志只在回读验证及本机确认后替换。
- Plan/status: 管理器终态修复独立红测2/2复现，commit hook/生命周期临界区实现；独立终审run2/2认可，无剩余可执行缺陷。最终定向验收 Engine42 + Policy6 + Manager11 + Dialog9 = 68 tests，零失败/错误（/tmp/webdav-recovery-terminal-green-r2.log）；Leanback ARM64 Debug BUILD SUCCESSFUL（/tmp/webdav-recovery-arm64-final.log）。Dialog覆盖中英文诊断、实际确认/取消、表单/权限/忙碌状态及生命周期过期；Manager覆盖提交前取消/转后台、提交后排队取消/转后台和markSuccess存储失败。已验收，可执行原子提交及本地恢复标签。未安装设备、未连真实WebDAV、未推送。
- Risks/rollback: 保持现存清单回退/换盐保护；提交前失败/取消/上下文变化销毁许可并保留旧日志。提交点为验证后的原子日志替换，与管理器取消/转后台共用锁；提交后不可误报取消，成功时间存储失败仅给独立中英文提示，恢复仍成功。空选项/部分来源不允许推断删除。回滚至基线提交，未迁移旧namespace且不自动删除云端对象。
- Exactly one next action: task_guard finish提交全部恢复任务路径并创建annotated本地恢复标签。
- Progress 21:02 CST: Engine/Diagnostic/RuntimePolicy/SyncManager 核心run1完成；缺失映射红测34项仅1失败（missing_index vs network），修复后34/34通过。Hybrid recovery-ui run1/3（5路径）、recovery-tests run1/3（2测试路径）并行运行；原20:34预估已超时，已停止扩展调查。
- Progress 21:21 CST: applyAndAcknowledge 警告结果落盘风险已修复，临时日志只在完整确认成功时替换原日志；针对性双模式红测1/1通过（/tmp/webdav-recovery-core-fix-target.log）。recovery-tests交付有界测试修改并有效hand_back（报告旧日志后加了一个红测），Lead独立重跑 Engine + Policy：47 tests / 0 failures（/tmp/webdav-recovery-core-final.log）。

- Integration evidence: Lead离线定向重跑修正后的EN/ZH缺失索引诊断2/2通过（/tmp/webdav-recovery-ui-focused-final.log）；SyncManager 7/7通过（/tmp/webdav-recovery-manager-final.log）；Leanback ARM64 Debug assemble通过，复用现有native输出（/tmp/webdav-recovery-arm64-build.log）。未安装设备、未连接真实服务器。旧UI计数两测在当前Robolectric未初始化加密设置时失败，updateLastSuccess调用与基线一致，属于既有测试环境问题而非本次恢复变更；未为其改动生产代码。当前仅新增对话框，无既有布局/样式回归改动，不需前后视觉对比。

### Best-practice decision record
Access 2026-12-09. Local primary code: Engine.java:76,164 (缺失清单走verify(0,null)); Journal.java:51 (防回退); RuntimePolicy.java:32 (IOException误分类network); Transport.java:126-154 (临时PUT/回读/Overwrite:F MOVE); SyncManager.java:155-221; Dialog.java:225-281。既有EngineTest:538验证缺失不能重置日志，必须保留此默认行为。
- A normative: https://www.rfc-editor.org/rfc/rfc4918.html (DELETE/404与条件写，已读原文摘要)；404仅证明请求资源不存在，沿用条件发布，不自动判定删除原因。
- A mature implementation: https://raw.githubusercontent.com/owncloud/client/v5.3.2/src/cmd/cmd.cpp (aboutToRemoveAllFiles实际源码已读)；顶层删除需确认，不直接照搬通用文件镜像删除策略，本项目仅恢复选中记录。
- B incident/maintainer issue: https://github.com/nextcloud/desktop/issues/11114 (已读)；远端mount不可见被当删除可损失本地排除/未同步文件，要求缺失状态停止和人工确认。此为现场问题记录，不声称已修复。
- Exact upstream patch/commit/revert不适用：本地协议恢复能力，未采纳外部代码或依赖。独立论文/benchmark不适用：非新算法/性能课题；相关现场证据由上述issue覆盖。ownCloud配置文档读取失败（provider keyless限制），不依赖该文档推断默认值。
- Alternatives: no change保留保护但误导且无恢复；原样照搬ownCloud删除/重同步流程不匹配逐记录同步；推荐窄化适配：安全类型化缺失、当前上下文一次性确认、在内存构造新基线，仅创建不存在清单且用原条件发布，成功验证后才持久化。
- Tradeoffs: correctness/security保留反回退且无静默覆盖；兼容现有v2及账号/设置；恢复一次会重传选中内容，正常同步不新增请求；生命周期许可随操作/设置/背景取消失效；无ABI/依赖/包体实质变化；本地MockWebServer+Robolectric覆盖且单ARM64构建；本地原子commit+annotated recovery tag可回滚。



## Recovery anchor — 2026-12-09 小记录聚合（已批准且验收通过）
- Objective: 明文/加密两种模式一起减少小文件与请求；保留记录级合并、冲突、删除保护、本机账号设置；结果区分条目数和实际文件内容传输次数。
- Lane/base/scope: standard / Hybrid；wt/silent1566-dev1 @ 1bd9ba6acdf7e5d1bc78f3036cb877b06a973c1c。C-WEBDAV-FULL原子收尾单位；核心限 ProtocolState/Engine/Journal/Transport/RunResult，结果 Dialog + EN/ZH strings、四个对应测试及本文档。原有 app/.cxx/ 35 路径受保护。无依赖/native/业务适配器/设置存储改动；不连真实云端/设备、不推送。
- Settled: 用户已选择1批准双模式 8KiB/4MiB 内联、v2隔离与实际传输计数；旧远端兼容豁免继续成立，本机旧设置兼容必须保留。不迁移、不删除旧云端数据。
- Evidence: Engine.upload 逐对象发送；result.uploaded 是 plan.published 逻辑条目数。只读 batching-audit run 1 + 同子代理限定续查（3 个读取命令），结论由 Lead 对协议、发布、计数接口复核。截图不足以判断真实 606 条的字节大小或后续是否重复全量。
- Estimate: 原目标18:58 CST，18:54因核心隐私清理/日志隔离接入超时改为19:15；19:23验收发现测试子任务误删606用例且边界覆盖不完整，已退回补齐；run2逐条内容复验和最终构建均通过。超时原因记录保留，不降低验收门槛。
- Changes/verification: 双模式内联、v2命名空间、元数据日志、缓冲区清理、条目/传输分列已接入；协议53/53、其余130/130（含UI27）及Leanback ARM64 APK构建通过；guard确认35个既有.cxx路径未变。两测试逐条内容断言复验2/2通过；最终183个独立WebDAV用例全部通过。apply_patch不可用，使用精确编辑工具。
- Rollback: 基线为上述已验证提交；新单位通过 guard 原子提交并创建 annotated recovery tag。新旧远端命名空间隔离；回滚不自动回传新格式修改。
- Exactly one next action: task_guard finish 原子提交本验收单位并创建唯一annotated本地恢复标签；以该提交及标签交付，不推送。
- Task book: 核心run 1完成；compact-tests run 1的53项通过，run 2/3补两方法逐条内容断言且2/2复验通过；compact-copy UI run 1/3及只读review run 1/3已接受。Lead独立核对XML、diff、27项UI与其余测试、构建和guard。所有子任务不提交、不触真实云端/设备。

## 2026-12-09 · 小记录聚合最佳实践、决策与任务书

### 现有实现与不变量
- WebDavDataAdapter.java:24-112/144-209：独立记录捕获/应用和来源/隐私检查，不改。
- WebDavEngine.java:117-139 计划和发布；160-185 清单验证/封装；285-355 逐条合并；457-493 下载校验；502-519 逐对象上传；602-605 返回逻辑发布数。
- WebDavProtocolState.java:8-16 限额/格式；30-46 Version 含 id/object/hash/size/clock/file；81-156 状态及共享版本序列化。
- WebDavJournal.java:81-105 使用共享 Version 序列化；本地日志须保留原元数据格式，不保存内联敏感明文。WebDavSettings 与本机凭据格式不改。
- WebDavTransport.java:104-146 强 ETag/条件发布；已有清单用条件 PUT，首次创建为临时 PUT + 回读 GET + MOVE，不能说首次总共只有一次请求；149-175 为独立对象传输。
- WebDavSyncDialog.java:293-312 当前结果无计量单位；保留条目计数含义，另外展示文件内容传输操作数。

### 证据记录（访问日期 2026-12-09）
| 来源/修订 | 等级与事实 | 本项目影响、局限 |
| --- | --- | --- |
| 上述源码及 Engine/ProtocolState/Transport 测试，HEAD 1bd9ba6acdf7e5d1bc78f3036cb877b06a973c1c | A 一手源码 | 已有逐条因果关系和 CAS 清单，优化物理存储，不改合并算法；无上游补丁整合，因此候选 commit/revert 清单不适用。 |
| RFC9110 (2022), https://www.rfc-editor.org/rfc/rfc9110.txt §13.1.1/13.1.2，已取原文 | A 规范 | If-Match 防丢更新、If-None-Match 保护创建；保留现有强 ETag/首次发布路径。 |
| RFC4918 (2007), https://www.rfc-editor.org/rfc/rfc4918.txt §9.7.1，已取原文 | A 规范 | PUT 替换整个资源；不能假定 WebDAV 支持可移植追加/局部更新。 |
| restic v0.18.1 https://raw.githubusercontent.com/restic/restic/v0.18.1/doc/design.rst 及 internal/repository/packer_manager.go；https://restic.readthedocs.io/en/stable/100_references.html | A 一手源码/设计，网页摘要 B | 不可变 blob 合并 pack，索引保存位置；借鉴批量原则，不引入其备份格式、依赖或 GC。 |
| https://github.com/restic/restic/issues/5293 (0.17.3)，已读 issue 正文（API限流，页面提取成功） | B 一手 issue | 每轮可遗留小 pack；清理/重打包另有政策风险，支持本轮避免新建 pack/GC 子系统。不是本项目性能基准。 |
| https://forum.restic.net/t/uploading-details/4003/7 (2021)，已读真实 JSON 帖文 | B 维护者现场说明 | 同一轮多条小数据可共享包减少操作；单条一轮仍会留包。支持聚合，不承诺本机耗时倍数。 |
| 论文/外部性能基准 | 不适用 | 未引入新密码/合并算法、不承诺延迟；本地模拟服务器的确定性操作计数才是决定性证据。 |

### 比较与推荐
1. 不改：低风险，但几百小文件/PUT 不变，不满足目标。
2. 原样采用成熟 pack：不可变增量包 + 索引 offset/length/校验/压缩清理；适合大备份。增量包可只装变化项，并非必然整包重传，但新增提取接口、每轮小包积累和 GC 政策，对本项目过大。
3. 整模块快照：文件少，但选中/不完整模块、冲突处理需额外逐条索引，且更新一个记录重写模块，收益不优于下项。
4. **推荐最小适配：小记录内联进现有清单，大文件仍独立流式传输。** 每条独立 Version/因果钟/哈希不变，清单加存储标记；明文直接封装、加密仍整体认证加密。无依赖、ABI 或新设置开关。

### 批准后冻结的实现契约
- 单条非文件记录上限 8 KiB，所有内联数据（包括冲突分支）合计上限 4 MiB；现有清单总上限16 MiB保持。超单条/总量上限及所有文件继续独立对象；不可静默丢记录。
- 新明文/加密 v2 远端清单名及本地同步 namespace 防旧客户端误写；凭据不变、不迁移不删除旧格式。同步双方都需升级；旧云端文件不会因为优化自动消失。
- 仅创建/变化版本选择表示方式：保留 Version.id/object/hash/size/clock/time；显式存储标记+可选内联字节；按稳定键序和剩余总预算选择。不重新打包未变化条目；冲突复制保留内联数据；墓碑无载荷。
- 状态专用序列化新增内联字段，共享本地 journal 元数据序列化保持原状且不写内联敏感内容。读取前校验单条和总限额，拒绝不合法标记、文件/墓碑内联、大小/哈希错误、重复/尾随数据；保留取消检查与敏感临时缓存清理。
- 内联仍走选中模块/来源/隐私/History 资格与大小哈希校验、staged-data 限额；不应用/确认未选中条目。网络上仍读取整份清单，因此可能额外获取其他模块至多4 MiB内联数据，这是明确的带宽取舍。
- 原文件流式限额、强 ETag、412重读重算、首次MOVE、错误诊断保持。无变化不 PUT；修改一个内联记录只更新有上限的清单，不重传大文件。频繁小改仍会重传整个清单，不宣称任何数据规模都更快。
- 保留逻辑 uploaded/downloaded/deleted 和旧构造接口；另增每轮成功文件内容传输操作计数（清单含临时上传/回读、独立对象；成功重试重复计数；MOVE/MKCOL及失败不算文件内容传输）。结果明确“条目”与“文件传输次数”，不是云端存量文件数；失败未知数不显示已确认0。沿用现有结果区，不改布局/样式。

### R1/R5 任务书与验收
- Hybrid：Lead 核心负责 ProtocolState/Engine/Journal/Transport/RunResult 和文档；接口冻结后才并行下游测试/结果文案，不并发编辑同一文件。
- 核心 run 0：先写606小记录减少对象PUT的红测，再实现内联状态/预算/校验/日志隔离/格式namespace/传输统计。只用合成数据与本地模拟服务器。
- 协议回归子任务 run 0：边界 EngineTest/ProtocolStateTest/TransportTest。覆盖双模式606条每条<=4 KiB且合计<4 MiB：606逻辑记录、0对象PUT；已有清单1条件PUT；首次临时PUT+回读+MOVE。覆盖接收/重启一致、无变更0PUT、改1条0对象PUT、超阈值/总预算回退、冲突墓碑、部分History、坏格式/超限/哈希、并发412、错误口令和取消隐私。
- 结果文案子任务 run 0：边界 Dialog、EN/ZH资源、RuntimeDialogTest；条目与操作单位分离，未知失败不造零；不改焦点/布局。若需布局变更先 hand_back；纯文字/附加信息无需视觉回归证据。
- Lead验收 run 0：独立最终diff审查；整合后运行风险相关WebDAV JVM回归一次及Leanback ARM64 app构建（排除既有不变native CMake任务），保存日志并汇总条目/对象/清单操作数。发现缺陷先修复复验，不只在总结记风险。
- Closure：文档记录真实证据/限制；git diff --check；guard finish 一次原子提交+annotated本地恢复标签。若tracked docs忽略警告重现，仅使用之前已验证的精确路径git-add-f包装，不改.gitignore/guard。无推送或设备安装授权。

### 上线、回滚与完成条件
- 两端更新后首次新格式同步仍可能显示上传606条，但符合阈值的小记录不再生成606独立对象；旧文件保留不清理。
- 验收要求双模式、无变化/单条变化、并发/损坏/容量/隐私保护测试通过且目标APK构建成功；不检查私人真实606条大小，不保证其恰好只剩一个文件。
- 新单位提交/标签可回滚；旧客户端仍见旧格式远端状态，新格式产生的后续修改不会自动回传旧格式。无任何破坏性清理步骤。



## 2026-12-09 · 小记录聚合实施与验收证据

- 实现：非文件记录每条不超过8192字节、清单所有版本（含冲突）合计不超过4194304字节时内联。文件、超大记录及超预算记录仍为独立对象；只为新变化版本选择表示，不重打包未变外置版本。逻辑ID、因果钟、hash/size、删除保护与业务适配器不变。
- 隔离：远端使用 dottyback-plain-v2 / dottyback-encrypted-v2；加密清单context为 manifest-v2；本地日志命名空间随之隔离，日志序列化保持元数据且不写内联内容。本机设置与凭据代码未改。旧云端不迁移/不删除；旧客户端不会看到v2新修改，启用v2首轮重新建立该命名空间。
- 隐私：解析失败清零已分配内联buffer；Engine退出清零自有buffer与明文临时buffer；WebDavItem复制数据，Journal.Baseline剥离payload。只读复核曾怀疑apply后的数据被清零，读取WebDavItem.java:11确认防御性复制后排除。
- 计数：逻辑条目与成功文件内容PUT/GET分列；MOVE、404和被拒绝PUT不算内容传输；成功重试流量照实累计。旧构造/失败未知数量显示“—”，不伪造0；EN/ZH和保留冲突选择的错误分支有UI测试。
- 红绿：/var/tmp/webdav-compact-red.log 在旧实现断言失败；/var/tmp/webdav-compact-green.log 同一606双模式场景通过。核心Java编译 /var/tmp/webdav-inline-compile.log 通过。
- 协议验收：/var/tmp/webdav-compact-tests.log，Engine 33 + ProtocolState 7 + Transport 13 = 53项，失败/错误/跳过均0；XML保存在 /var/tmp/webdav-compact-protocol-results/。53项覆盖606、接收/重启/无变化/单条改动、8192/8193、4MiB预算及外置回退、文件排除、旧namespace不访问、日志元数据、畸形/截断/hash、冲突/墓碑/模块隔离/部分History/取消/错误口令与并发412。
- 合成操作证据（两个模式相同）：606条首发=1成功PUT、2成功GET、1 MOVE，另有1次缺失清单GET；远端最终仅1份清单。接收/无变化=0PUT+2GET；单条改动=1PUT+2GET。实际数据不保证只传1份文件，结果取决于每条大小和预算。517项边界数据=512条内联+2条外置记录+3文件，首发6PUT、接收7GET；容量释放后外置object ID不变。412场景1成功PUT/3GET，被拒绝PUT不计。
- Lead联合验收：/var/tmp/webdav-compact-final.log，剩余15套件130项通过（含RuntimeDialog27），失败/错误/跳过均0；XML保存在 /var/tmp/webdav-compact-final-results/。同次 :app:assembleLeanbackArm64_v8aDebug 成功，产物 app/build/outputs/apk/leanbackArm64_v8a/debug/app-leanback-arm64_v8a-debug.apk。未安装真机、未连真实云端、未推送。
- 审阅路由：发现606回归被误删/边界缺口后退回原子任务恢复；发现逐条接收内容断言不足后run2补齐。未发现需扩展范围的生产缺陷；最终 /var/tmp/webdav-compact-parity.log 中两方法2/2通过（0失败/错误/跳过），逐一核对606与513条接收内容，两个模式均运行。子任务使用deepseek-official/gpt-6-astra；本Session未记录模型allowlist，不将路由称为已授权。
- 原子收尾：本记录所在提交为本次优化单位，恢复标签命名 recovery/C-WEBDAV-FULL/<timestamp>-<commit>；使用既有C-WEBDAV-FULL guard的13条允许路径；guard check已通过branch/HEAD、protected dirty、scope及staged检查；最终finish负责提交及唯一注释恢复标签。不改.gitignore或guard脚本。

## Recovery anchor — C-WEBDAV-201-FOCUS (verified)
- Objective / settled scope: accept HTTP 201 only for existing-index conditional PUT, retaining exact strong ETag/If-Match and mandatory final readback. The 5561 baseline did NOT reproduce a D-pad movement failure; after viewing the evidence the user explicitly chose only full-row checkbox focus highlighting using the existing selector. Do not claim a movement root cause was found.
- Guard / rollback: C-WEBDAV-201-FOCUS, quick-fix, branch Silent1566, base acf9736afc73f36cab0149f2a0d7fc2cd55838ab; 35 initially dirty app/.cxx files remain protected. Eight declared paths, six changed files: WebDavTransport.java, WebDavTransportTest.java, WebDavEngineTest.java, dialog_webdav_sync.xml, new WebDavFocusInstrumentedTest.java, this document. Production dialog Java and runtime test are unchanged. Revert the single guarded commit to roll back both changes; its annotated recovery/C-WEBDAV-201-FOCUS/<timestamp>-<commit> tag is the local recovery anchor.
- Decisions / completion criteria: HTTP 201 is not proof of persistence; exact 200/201/204 allowlist only, 412 and other codes retain existing handling, no retry/downgrade. Reuse selector_git_cloud_inline_focus for the 16 checkbox rows; preserve layout, native Left/Right editing, D-pad traversal and Center activation. No speculative navigation rewrite, IME redesign, dependency/shared-resource changes or real-server experiment. Completion requires targeted tests, matched captures, Lead review and one guarded commit/tag; no push.
- HTTP evidence: /tmp/webdav-201-red.log has 28 tests and 4 expected failures on old 201 rejection; /tmp/webdav-201-green.log has 43 transport/engine/dialog tests, 0 failures/errors/skips. Regressions prove exact conditional request bytes/header/path, rejection of nonallowlisted statuses without retry, valid final readback plus transfer-free repeat, rejection of mismatched/missing index or weak/missing readback ETag, and safe retry after rejection. Acknowledgement/apply ordering in WebDavEngine.java:119–141 is unchanged.
- Device evidence: /tmp/webdav-focus-before2.log passed baseline traversal with complete focused-control visibility (not merely a nonempty clipped rect), settled-event capture timing, four fields' native cursor editing, anonymous skip/one-toggle and footer boundaries. /tmp/webdav-focus-red2.log then failed the newly approved full-row focus requirement: actual background RippleDrawable, not the required full-row state selector. The initial generic stateful-background assertion passed because RippleDrawable is stateful; tightened the assertion rather than claiming that pass was RED. /tmp/webdav-focus-after.log passed the final test, OK (1 test), 20.83s, API 28, 1920×1080 on 192.168.50.3:5561 only.
- Visual/build acceptance: reliable matched Before/After anonymous, wallpaper and close captures in /tmp/webdav-focus-captures/webdav-{before,after}-{anonymous,wallpaper,close}.png use the same scenario, viewport and theme; Lead inspected both checkbox highlights and the unchanged complete footer. /tmp/webdav-focus-green-build.log: TV ARM64 app + instrumentation APK build successful in 14s, both install -r operations succeeded. After the XML change, /tmp/webdav-dialog-final.log: 15 affected runtime/dialog tests, 0 failures/errors/skips, build successful in 18s. Static XML comparison proves only 16 background attributes changed; structure, text, dimensions, focus and other attributes identical. git diff --check passed. No redundant transport/engine test rerun after XML-only styling.
- Execution / risk routing: HTTP transport and engine regression briefs run 1/3 accepted; focus fixture used scoped Lead fallback after its 3/3 child runs, then concrete device evidence routed the non-reproduced movement report to the user-selected visual-only scope. Independent final review run 1/3 and Lead acceptance found no remaining in-scope defect; the targeted test and visual gates passed. Synthetic automatic=false settings were cached in memory before HomeActivity launch and restored after dialog/activity teardown; Save/Sync were never activated. No real endpoint, credential inspection, persisted test settings, permission change, app-data clearing, :5557 access or push. Actual provider behavior and IME-open navigation remain explicitly unverified, not represented by the synthetic test. Timing slipped on fixture isolation and visual decision; optional exploration stopped, closeout target 2026-12-07 00:33 CST.
- Handoff: use this task’s guarded commit and annotated recovery tag. If D-pad movement still stalls on another device, record the focused control, key, and whether the keyboard is open before changing navigation.

## Recovery anchor — C-WEBDAV-FAILURE-DETAIL
- Objective / acceptance: explain interrupted WebDAV sync with allowlisted step, HTTP code, ETag condition and safe next action; never render 0 for unconfirmed counts. Explicitly distinguish index publication from immutable data-object upload; no cloud retry/write during diagnosis.
- Base / lane: branch Silent1566, HEAD at start 95c1e312b7f90a22138bd15e08dd649885dbd096; guard C-WEBDAV-FAILURE-DETAIL quick-fix. Protected pre-existing: app/.cxx/ 35 paths. Staged boundaries: Diagnostic/RunResult/manager/UI/resources/tests owned by lead; Transport/TransportTest delegated after freezing the new type; Engine and EngineTest are read-only (existing exception propagation retained).
- Verified root cause: WebDavTransport.java HTTP and strong-ETag exceptions become broad strings; WebDavRuntimePolicy.errorCode maps every remaining 3-digit HTTP response and malformed index into “server”. WebDavSyncManager.run catches and returns zero-valued result. WebDavEngine uploads data objects before conditional encrypted-index publication; a later failure can therefore leave updated object timestamps without a completed sync record. Source: WebDavTransport.java:91-160, WebDavEngine.java:132-136, WebDavSyncManager.java:151-172, 196-198.
- Design/research: RFC 9110 §8.8.3 (https://www.rfc-editor.org/rfc/rfc9110.html#name-etag; read 2026-12-06; A, normative): weak validators are not interchangeable with strong; §13.1.1/15.5.13 (https://www.rfc-editor.org/rfc/rfc9110.html#name-if-match; read 2026-12-06; A): 412 means a request precondition evaluated false, not generic unsupported server. OWASP Logging Cheat Sheet (https://cheatsheetseries.owasp.org/cheatsheets/Logging_Cheat_Sheet.html; read 2026-12-06; A, project security guidance) excludes passwords, tokens, sensitive URL parameters and keys. Existing app transport/UI/tests are the exact implementation evidence. External upstream change / PR / maintainer evidence is inapplicable: this is a local failure-reporting correction, not adoption or attribution of an upstream change. Third-party logging framework/example comparison is inapplicable; the typed local diagnostic must deliberately not rely on exception text and existing MockWebServer tests already model the protocol. No third-party implementation or dependency is proposed.
- Alternatives: no change preserves false zeros and unsupported-protocol wording; rejected. Raw exception display is easy but could expose URL, server body, credentials/keys or filesystem details; rejected. Recommended narrow adaptation: typed enums for stage/reason/ETag category plus validated integer HTTP status; result factory marks thrown-run counts unconfirmed and UI uses an explicit unknown marker, while completed counts are unchanged. Continue strict CAS/encryption; no changed request/order/retry policy, protocol schema, layout, credential use, cloud repair or deletion behavior. Do not infer global capability from a non-specific status.
- Acceptance: deterministic MockWebServer regression proves failure after an acknowledged data PUT is typed as publish-index with exact HTTP response or ETag category; tests preserve generic passphrase/credential mapping, no raw URL/header/body/value leaks, unknown counts show an em dash rather than zero, and no-complete-success wording says objects may have transferred. Prior clean results and partial-warning numeric counts remain unchanged. Dialog size/layout/gestures stay unchanged (additive copy in existing status and result rows); verification is logic/copy only.
- Status: implementation and Lead acceptance complete. Transport brief run 1 was a clean guard hand-back; run 2 was accepted after final diff review. RunResult public constructor/fields and defensive-list semantics match base; completed/partial-warning counts remain numeric, thrown/interrupted counts are unconfirmed. Safe diagnostic exceptions have no raw cause. The UI red/green evidence is /tmp/webhtv-webdav-failure-ui-red.log and /tmp/webhtv-webdav-failure-ui-green.log; final suite covers Chinese copy, confirmed counts, cancellation and status bounds. No Engine/RuntimeManagerTest edits or real endpoint rerun.
- Verification: final offline pass /tmp/webhtv-webdav-failure-final-verified-2.log: 57 tests in 7 WebDAV suites, 0 failures/errors/skips; mobile Java compilation and assembleLeanbackArm64_v8aDebug passed in 1m 2s. Final command excluded unchanged configureCMakeDebug/buildCMakeDebug and externalNativeBuildLeanbackArm64_v8aDebug. The initially incorrect TV task selector and a removed-constructor test compile error were corrected before this pass. Guard audit confirmed all 35 protected app/.cxx paths unchanged; final diff hygiene passed. Only copy/logic changed, not layout/style.
- Delivery / rollback: adb -s 192.168.50.3:5561 install -r succeeded (/tmp/webhtv-webdav-failure-install.log); its advertised ABI list supports ARM64 translation. No app launch, sync, credentials inspection, cloud mutation, uninstall/data clearing, permission change, push or 192.168.50.3:5557 access. Real-provider runtime behavior remains deliberately untested. Atomic guarded commit and unique annotated recovery/C-WEBDAV-FAILURE-DETAIL/<timestamp>-<commit> are the rollback anchor (exact IDs in guard output/commit metadata).
- Next action: hand off the verified local commit and recovery tag; perform no further device or cloud operations.

## Recovery anchor — C-WEBDAV-DIAGNOSTICS
- Objective / acceptance: make WebDAV partial results explain safe module/reason/action details; reuse existing file-permission request before manual shared-storage sync only; preserve encryption, deletion safety, gestures and user data.
- Base / lane: Silent1566 / 327f3432023808ad51638257a6ff7134bb85ff2c; quick-fix guard C-WEBDAV-DIAGNOSTICS. Five declared files: dialog Java, default/zh-rCN WebDAV strings, runtime dialog test, this document. Protected: existing app/.cxx/ 35 paths.
- Confirmed evidence: 5561 runs API 28, com.fongmi.android.tv 5.6.0, READ_EXTERNAL_STORAGE and WRITE_EXTERNAL_STORAGE granted. /sdcard/TV and TVBox exist, /sdcard/TVData absent. Old result popup is closed and its exact three warnings were not recovered; no real-cloud sync retried and no credentials read. WebDavSyncDialog.java:173 compresses warnings to a count; WebDavFileAdapter.java:56 warns for absent sources; WebDavEngine.java:273,516 can add summary/repeated warnings.
- Decision: local UI repair using existing PermissionUtil/Setting patterns, not a storage or sync protocol redesign. Keep missing-source deletion protection. Never display raw exception/warning bodies, keys, credential values or arbitrary paths. An absent source alone is not evidence of denied permission. No gesture/layout/palette changes, no new permissions.
- Verdict / execution: accepted by lead after full scoped diff review; UI brief run 1/3. Existing concrete design made additional external research unnecessary for this localized repair. Permission checks use saved modules and existing PermissionUtil; denial/stale/dismissed/changed-selection callbacks do not start a run. Missing-source/capture/apply/privacy/concurrent-change warnings map to fixed localized reasons/actions, repeated messages are counted, raw warnings/paths/keys/secrets never rendered; partial/conflict results no longer say outright failure.
- Verification: actual existing errorText seam failed before repair (/tmp/webhtv-webdav-diagnostics-red-seam.log); final 11 dialog tests passed, 0 failures/errors/skips (/tmp/webhtv-webdav-diagnostics-green-final.log, 17s). Lead read XML and red/green logs, verified 77 matching locale keys and git diff --check. Independent mobile Java compile + TV ARM64 assemble passed (/tmp/webhtv-webdav-diagnostics-build.log, 24s), unchanged native tasks excluded. No layout/style changes: visual before/after gate inapplicable (copy/logic only).
- Device / artifact: verified com.fongmi.android.tv 560/5.6.0 ARM64; adb -s 192.168.50.3:5561 install -r returned Success at 20:16:42 CST, without uninstall/clear data or permission mutation. APK app/build/outputs/apk/leanbackArm64_v8a/debug/app-leanback-arm64_v8a-debug.apk SHA-256 60222a73424e5bff9b0ea9835a44635a42e39201152a6c0521dd5ec739f9d141. Did not start an activity after install, to avoid opt-in foreground automatic sync accessing the real server.
- Review risks routed: raw-error leakage prevented by fixed message mappings and secret-suppression tests; permission callback lifecycle/duplicate/settings races guarded and regression-tested; absent-source false deletion protection deliberately retained. No unresolved acceptance defect found. Limitations: original warning triplet not retained, real provider not retried, native Android permission prompt and granted engine continuation not device-tested because permission already granted and real cloud writes excluded.
- Rollback: guarded atomic commit and annotated recovery tag recovery/C-WEBDAV-DIAGNOSTICS/<timestamp>-<commit> at closure; no push. Target 20:21 CST retained (20:06 start; acceptance/install complete 20:16).
- Next action: user opens the updated app and, when intentionally syncing, reviews the newly detailed result; no further automatic repository or cloud actions.

## Prior accepted implementation anchor
- Objective: 在当前 dottyback/WebHTV 实现安卓设备间完整模块双向 WebDAV；独立同级入口；云内容端到端加密；冲突保留；仅前台自动。
- Base: Silent1566 / f71344ca238200b7a2803949cb691bb499eb8a98; package com.fongmi.android.tv; app TV. 下游 /home/maple/Workspace/webhtv/dev1/webhtv 仅只读参考，之前 24ce2a962 不迁移其精简协议。
- Guard: C-WEBDAV-FULL / standard；初始 app/.cxx/ 35 条 dirty 受保护。唯一任务文档为本文件。
- Verdict: accepted. P run1/3; D run2/3; F run3/3 (run2 clean boundary hand-back); U run3/3 plus lead fallback limited to UI/tests. Independent parity, privacy, recovery and TV-device defects fixed and verified.
- Verification: combined 115 tests passed (0 failures/errors/skips), mobile/TV Java compile and leanback ARM64 assemble passed in /tmp/webhtv-webdav-final-gradle.log. After device fixes, 10 manager and 6 dialog tests passed in targeted runs (/tmp/webhtv-webdav-focus-final.log, /tmp/webhtv-webdav-palette-final.log). Only unchanged native CMake tasks excluded. Device 5561: verified com.fongmi.android.tv 5.6.0 ARM64, install -r preserved data, same 1920×1080 settings theme showed WebDAV directly after one-key sync; DPAD reached actions and empty form rejected without starting sync. Before/After: /tmp/webhtv-webdav-current-before.png, /tmp/webhtv-webdav-current-after.png; final action evidence /tmp/webhtv-webdav-dialog-final-actions.png. No real service credentials; interoperability verified only against MockWebServer.
- Risks: destructive old restore, cid remapping, loss of StringSet, partial file/token export, concurrent devices, local TLS bypass. All routed to new isolated engine/adapters/tests; no global client or old restore rewrite.
- Rollback: atomic guarded commit/recovery tag at closure; prior base above. Do not revert/uninstall downstream or clear device data.
- HTTP follow-up: C-WEBDAV-HTTP accepted; explicitly configured HTTP allowed, HTTPS defaults/security otherwise unchanged; 26 targeted tests and fresh TV ARM64 package passed. User chose to keep existing scroll/dismiss behavior. Detailed approved exception and evidence below.
- Next action: no further repository work; install the updated APK and verify provider interoperability when a real HTTP/HTTPS WebDAV collection is available.

## 1. Settled scope and assumptions
- Settled (user 2026-12-06): correct current repository; independent WebDAV adjacent to one-key sync in mobile/leanback enhance settings; union of existing sync and backup modules/fields; Android only.
- Settled: bidirectional record merge and non-destructive conflicts for configuration/login/scripts/files; all cloud payload encrypted using a shared passphrase; foreground auto only.
- Assumed defaults: manual works without enabling auto; auto off initially; select modules explicitly, offer select all. Preserve existing one-key defaults where names match; added track/devices/wallpaper off until selected. Strict HTTPS and anonymous mode explicit; no insecure TLS toggle.
- Ruled out: direct full-backup restore (clears tables); unconditional last writer for settings/files; modifying existing public network security; background WorkManager dependency; cross-PC schema; changing package/branding; automatically deleting historical cloud blobs.
- Completion: full declared matrix round-trip, deterministic same-record convergence, configuration/file conflicts retained and resolvable, deletions and reenabling safe, wrong key/corrupt/network failures leave local data unchanged, selected-module isolation, no secret logs/cloud plaintext, foreground cancellation, actual peer-level entries, focused regression/compile/device smoke, atomic commit/tag.

## 2. Existing code evidence / full parity matrix
Paths below relative to app/src/main/java/com/fongmi/android/tv/.

| Module ID | Coverage and identity | Evidence |
|---|---|---|
| config | Config all persisted fields (id portable reference only): type,time,url,json,name,logo,home,parse; logical (url,type). Site key/searchable/changeable. Live name/keep/boot/pass. | bean/Backup.java:55-78,107-118,147-157; Config.java:22-43; Site.java:44-110; Live.java:45-132 |
| history | Full persisted History key,vodPic,wallPic,vodName,vodFlag,vodRemarks,episodeUrl,revSort,revPlay,createTime,opening,ending,position,duration,speed,scale,cid; current local update metadata must not leak IDs. | History.java:34-72; Backup.java:124-127 |
| keep | VOD and live Keep key,siteName,vodName,vodPic,createTime,type,cid. | Keep.java:22-38; Backup.java:119-123 |
| tracks | Track type,key,name,format,selected; logical (key,type), not id/playerId. | Track.java:15-28; Backup.java:63,102 |
| devices | Saved Device uuid,name,ip,type; logical (uuid,name), not autoincrement id; importing never changes own Android ID. | Device.java:27-65; Backup.java:64,103 |
| search | keyword,hot,hot_* preferences. | Backup.java:184 |
| webHome | web_home_extension*, web_home_ext_enabled_*, sources; TV/CustomCsp files included for config OR webHome. | Backup.java:181,192-193; utils/SyncFiles.java:46-51 |
| settings | Full application prefs incl network, player, live, subtitle/danmaku, update, wallpaper selectors, recording switches, profiles; exact classifier reused. Full-backup-only keys remain supported, not silently dropped. Typed StringSet/int/long/float/bool/string. | Backup.java:36,169-250 |
| spider | Unknown preferences as existing fallback; cache_* assigned deterministically (webHome else spider); shared TV/TVBox/TVData UNION configured custom paths when spider selected. | Backup.java:182,189; SyncFiles.java:26-51 |
| loginState | Learned app/sdcard paths plus login_state_*; Git accounts & portable decrypted tokens with destination re-encryption; no pretending device-bound third-party cookies universally migrate. | LoginStateSync.java:153-180,306-423,704-767; gitcloud/secure/GitCloudTokenStore.java:62-92 |
| remoteRelay | serverUrl,serverOrigin,enabled,keepOnline; no pairing IDs/tokens/trust. | remote/RemoteStore.java:282-319 |
| mpvConfig | mpv_config_* AND union of raw app-files/mpv except subfont.ttf, not just one-key allowlist. | utils/AppBackup.java:345-351; utils/MpvConfigSync.java:21-30 |
| wallpaper | Private wallpaper_* except wallpaper_cache, all files; selectors remain settings; shared assets may belong spider. | AppBackup.java:345-351 |

Known mismatches: Backup.create() seven tables/unfiltered prefs; one-key omits Track/Device, LAN force=false (OneKeySyncDialog:369-390), remote force=true (RemoteSyncTransfer:87-91). Full restore clears all Room including unexported PlaybackDeleteTombstone (Backup:96, db/AppDatabase:36). NEVER call these destructive restore paths from new sync. Keep tombstones intact and use engine per-item deletion metadata.
Shared exclusions retained: WebHTV/RemoteTrust, TV/lib/log/LogVar/cache_*, subtitle caches, backup archives, .DS_Store/._*. Login selection has distinct filters: do not expand it into arbitrary private files. Deduplicate overlapping physical ownership; login selection wins over shared classification; mpv/wallpaper private ownership cannot be overwritten through generic login files. Unknown/ambiguous source mapping is reported and retained, never assigned by numeric cid coincidence. WebDAV transport config, device-local sync state and encryption key are never portable.

## 3. Best-practice review
Access date 2026-12-06. Local code is fixed baseline above; external live documents have no fixed revision unless noted.
- A, RFC4918 (2007), https://www.rfc-editor.org/rfc/rfc4918 sections 8.6/10.4/12.1: strong ETag conditional mutation, 412 means conflict; not application merge nor multi-file transaction. Apply isolated strict transport, immutable payload objects and one conditionally published encrypted index; do not assume LOCK support.
- A, Android WorkRequest https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work : persistent periodic work >=15min and inexact, retry/backoff bounded; no WorkManager dependency locally. User chose foreground, so activity count lifecycle + existing executor, no background service.
- A, Android crypto https://developer.android.com/privacy-and-security/cryptography : AES-256 GCM / SHA256; fetched exact page locally /tmp/webhtv-webdav-android-crypto.html. Use authenticated encryption and no plaintext fallback for local credentials.
- A, OWASP https://raw.githubusercontent.com/OWASP/CheatSheetSeries/master/cheatsheets/Password_Storage_Cheat_Sheet.md : PBKDF2-HMAC-SHA256 600000 iterations. Applicable platform-compatible password derivation, not claim FIPS validation. Salt >=16 random bytes, nonce 12 bytes, authentication tag 128 bits; bound incoming work factors. Derive once per session/repository, not per large file. Verify Android 24 support or implement tested standards-compliant HMAC-based PBKDF2 fallback without new dependency.
- A/B, mature Joplin official spec https://joplinapp.org/help/dev/spec/sync/ and https://joplinapp.org/help/dev/spec/e2ee/ : per-item state, local changes pushed promptly, periodic pull, target abstraction, end-to-end encryption. Adopt per-item causal tracking / conflict preservation, not Joplin wire format or undocumented Android scheduling guarantee.
- B, current source tests bean/BackupPreferenceFilterTest, utils/SyncFilesOptionsTest, utils/AppBackupTest, utils/LoginStateLearningNoiseTest expose filters and minimal naming-only backup tests. No existing full round-trip proof; new tests required.
- B, downstream Android WebDAV implementation commit 24ce2a962322a3e81c3dbafb4aa20b01cb477d14 is reference for strict CAS/cancel/Keystore only; narrower DTO protocol and package identity rejected. No upstream candidate merge, native/binary/dependency change.
- Maintainer PR/issues/reverts: no proposed third-party patch/dependency to ingest; standards and current source decide this seam. No claim of specific hosted WebDAV interoperability without a server. Research papers/benchmarks inapplicable to user-facing parity; OWASP implementation guidance supplies crypto cost baseline. Device timing/performance bounded by streaming and debounce rather than unmeasured performance claims.

Alternatives: no change fails user goal. Unmodified full ZIP upload/restore covers some files but clears data and loses concurrent updates, rejected. Old downstream precision DTO drops fields/modules, rejected. Selected design: encrypted immutable per-item blobs + encrypted manifest CAS + per-device causal journal; generic portable items with narrowly owned Room/prefs/file adapters. It costs extra cloud objects and retained old blobs, but a manifest is one publication point and conflict versions survive; no automatic destructive cloud GC in v1. This is not atomic filesystem+database transaction: stage and validate all, conditional per-item application and baseline only for confirmed post-apply items, report/retry unapplied work rather than acknowledge partial failure.

## 4. Frozen interfaces / ownership
Package: com.fongmi.android.tv.webdav. Public seam below frozen before dispatch. Implementations may add private helpers; changes to public seam require lead approval. Pure model/protocol owns exact definitions; consumers can compile once that sibling lands. Do not create substitute stubs in another task.

### Portable types (protocol owner)
- WebDavModule enum constants CONFIG,HISTORY,KEEP,TRACKS,DEVICES,SEARCH,WEB_HOME,SETTINGS,SPIDER,LOGIN_STATE,REMOTE_RELAY,MPV_CONFIG,WALLPAPER; id() stable lowerCamel names above; recordLike() true HISTORY/KEEP only. Package-private enables(key, owner, modules) preserves three overlapping legacy selections without changing wire ownership: shared TV/CustomCsp path canonical CONFIG, enabled by CONFIG|WEB_HOME|SPIDER; pref/cache/<hash> canonical WEB_HOME, enabled by WEB_HOME|SPIDER; pref/accounts/<hash> canonical LOGIN_STATE, enabled by LOGIN_STATE|SPIDER|SETTINGS. Ordinary keys only use owner. Reserved prefixes with wrong canonical module rejected; adapters verify identity from original logical name/path. Use the same key predicate for selection/completeness/continuous selection/resolution/acknowledgement; aliases never enable other items of the canonical owner.
- WebDavItem immutable fields public final String key; WebDavModule module; byte[] data; File file; long modifiedAt; String binding. Constructors (String key,WebDavModule module,byte[] data,long modifiedAt,String binding) and (...,File file,long modifiedAt,String binding), exactly one payload; file exists until operation finishes; payload stream/hash handled by engine. Key encodes portable kind+logical identity; no raw cid or local path root. binding is local-only source/file observation fingerprint (never uploaded); changing it invalidates deletion inference for that item. Empty binding means no stable source guarantee: do not infer its disappearance as deletion.
- WebDavSnapshot public final Map<String,WebDavItem> items; Set<WebDavModule> completeModules; List<String> warnings; Set<String> activeBindings. Three-argument constructor retained with empty activeBindings, additive four-argument constructor appends activeBindings. Engine may infer an absent baseline item deletion ONLY when its binding is nonempty AND remains in current activeBindings AND module complete/continuously selected. binding identifies local source/root generation; source/root lost or recreated must remove old active token. Blank bindings are conservative fallback only, not blanket disabling ordinary deletion. A selected module absent from completeModules must NOT infer deletion, MUST report warning; capture should fail on silent truncation/permissions/required export errors.
- WebDavApplyResult public final Set<String> applied; List<String> warnings; ctor both. applied includes confirmed no-op/deletion keys only, not failures. Engine recaptures afterwards, never acknowledges a stale snapshot.
- WebDavAdapter interface: WebDavSnapshot capture(Set<WebDavModule> modules) throws Exception; WebDavApplyResult apply(Map<String,WebDavItem> upserts,Set<String> deletes,WebDavSnapshot expected) throws Exception. Only mutate if current value/fingerprint still matches expected; re-evaluate source mapping; delete only key/module-owned items; preserve unselected modules. Remote upserts contain portable payload in data or staged file. Engine dispatches each adapter only its recognized keys. No clearAllTables / broad restore.
- WebDavConflict public final String key; WebDavModule module; String localVersion; String remoteVersion; String description; enum Choice LOCAL,REMOTE. Description is safe UI label, no credential/raw JSON; versions opaque. Add boolean localMatches; long localModifiedAt,remoteModifiedAt; boolean localDeleted,remoteDeleted, appended in that order to a ten-argument constructor; retain original five-argument constructor. LOCAL/REMOTE are candidate slots. If localMatches=false on a fresh peer, UI calls them cloud version A/B, not local/remote; show time/short version fingerprint/deletion markers, never invent a local deletion or silently resolve. More than two retained versions resolve pairwise with remaining-versions warning.
- WebDavRunResult public final boolean success; int uploaded,downloaded,deleted; List<WebDavConflict> conflicts; List<String> warnings; String message. Constructor all seven fields. Conflicts imply partial/pending, not silent success.

### Engine/transport (protocol owner)
- WebDavEngine(File stateDir, WebDavAdapter adapter, WebDavTransport transport, char[] passphrase, String deviceId). stateDir scoped to endpoint/account AND logical vault; sensitive local state encrypted, not main backup prefs. run(Set<WebDavModule> selected,Map<String,WebDavConflict.Choice> resolutions) -> WebDavRunResult throws Exception; cancel(). A resolution is allowed only against same conflict version set retained from UI; reject/refresh if cloud changed. cancel, bounded bytes/counts/deadline checked every exchange and stream; never overwrite outside verified CAS. Do not persist passphrase plaintext.
- WebDavTransport(String baseUrl,String username,String password) production strict HTTPS, no redirect/fallback. Package-private/testing injected OkHttpClient allowed for loopback fixture only. Contract details private to protocol; engine uses immutable UUID payload objects + encrypted manifest, strong ETag If-Match update, first creation safe temp+GET verification+MOVE Overwrite:F (201 only), no unconditional publish. Provider lacking semantics reports unsupported; don't downgrade. UTF8 paths encoded safely. No use catvod OkHttp client (trust-all baseline at catvod/.../OkHttp.java:251-285).
- Metadata/paths/values all inside authenticated encrypted index/payload. Outer visible only protocol header/salt/nonce/size and random object names. Unknown version/invalid password/tamper fail before local apply. Strong typed parsing, bound keys/entries/vector/bytes, authenticated metadata. Causal versions prevent sequential overwrites becoming conflicts; concurrent record values pick deterministic newest per verified record timestamp+tie breaker while retaining deletion semantics. Nonrecord concurrent variants retained for user choice; conflict resolutions preserve expected versions; unselected cloud items remain untouched.
- Local journal namespaces endpoint/account/vault. Fresh journal or toggling modules cannot synthesize deletion. Source recreation/binding changes must not synthesize mass tombstones; if reliable source generation unavailable, fail conservative deletion and report, never data-loss inference. Cloud file/object publication is preconditioned; per-item apply after verified publication, exact post-apply acknowledgement. Immutable blobs may remain after cancellation/conflict; no unsafe cleanup or cloud GC. Journal may store encrypted prior values for conflict recovery, always outside portable app backups.

### Android adapters (data owner vs file owner)
- WebDavDataAdapter implements WebDavAdapter, no-arg ctor. Owns keys db/config/, db/site/, db/live/, db/history/, db/keep/, db/track/, db/device/, pref/, relay/. Full persisted field payloads plus typed preferences (StringSet explicit), portable source references (url,type), application mapping to local ids. Need stable exact source URL identity; preserve raw episode URLs/headers because user selected full encrypted parity; do not assume downstream reduced playback contract. Prefer existing PlaybackProgressWriter only if no field loss; otherwise transaction with current model semantics and tombstone coexistence. Device/Track local IDs remapped. Relay uses existing source logic but no cloned trust. Source delete/recreate fail conservative if no persistent generation identity exists; not allowed to mutate Room schema without hand_back.
- WebDavFileAdapter implements WebDavAdapter, no-arg ctor. Owns file/shared/, file/mpv/, file/wallpaper/, file/login/, secret/gitToken/. Include actual union file coverage; preserve file bytes, relative path, last-modified where meaningful. Validate canonical containment/symlink traversal/zip slip, reserved sync state exclusion, shared/login overlap deterministic ownership. Use staging and atomic same-directory file replacement; conflict decisions happen before writes. Login shared_prefs typed merge must use public adapter semantics to avoid cached preferences overwrite and preserve local vault. Git tokens use target encryption with explicit error count, not silent export/import. Existing adapter helpers may gain strict overloads preserving old caller behavior. No arbitrary whole-app data export. No silent >4MB/permission skip marked as success. Cap resource use with explicit actionable errors, stream files (do not hold all files/base64 in one object).

### Manager/settings/UI (runtime owner)
- WebDavSettings.Options public final fields url,username,password,passphrase (Strings), anonymous,automatic (booleans), modules (Set<WebDavModule>); ctor in that order. defaults(): mirrors existing one-key selections, extra full-backup-only modules off; explicit all module checkboxes/select-all exposes full coverage. WebDavSettings.get() static -> Options; save(Options) static throws Exception; lastSuccess() long; deviceId() String. Independent Keystore-encrypted AtomicFile in noBackupFilesDir; own transport credentials never export. Saving any config cancels old operation and uses new journal namespace. Normalize user URL to collection; no credentials in URL/query/fragment; passphrase required; missing anonymous acknowledgement fails.
- WebDavSyncManager.get() singleton; isRunning(), cancel(), onForeground(), onBackground(); sync(Callback) and resolve(Map<String,WebDavConflict.Choice>,Callback); callback interface void onComplete(WebDavRunResult result). Callback always main thread; only one in-flight operation; UI can observe status not accidentally cancel unrelated auto request. Aggregate data/file adapters and run engine off UI; automatic off by default. Foreground entry, database invalidation/prefs changes debounced ~3s minimum 60s between full runs, foreground pull ~15min, no busy-loop from own writes. File-only changes found by periodic/next entry capture. Background promptly cancels timers/network; foreground generation guards stale callbacks. Incognito or disabled history sync checked before requests and each apply; incognito stops all WebDAV; history option effective intersects viewing-record switch. Crypto keys never logged/autofilled/saved instance state. Refuse settings/module conflicts that alter local connection security; local WebDAV config is excluded.
- UI WebDavSyncDialog.create().show(Activity); standalone enhanced settings entry next to oneKeySync in both variants and reorderItems; do not add WebDAV inside OneKeySyncDialog. Same style, TV DPAD focus. Fields endpoint/user/passphrase/password/anonymous, automatic and ALL 13 modules, save/test-sync/cancel/result/conflict resolution. Save-before-sync; failed save retains drafts; clear privacy warning for login/scripts and passphrase unrecoverability. Named module errors/pending conflicts, no false all-success. No secrets in text/status logs. Existing one-key UI untouched.

## 5. Execution topology / task book
Fan-out after frozen seam; lead owns shared design/acceptance/docs only. No active child boundary overlap.
| Task | Owner / writes | Run count | Acceptance |
|---|---|---:|---|
| P | Protocol: WebDavModule,Item,Snapshot,ApplyResult,Adapter,Conflict,RunResult,Engine,Transport,Crypto,Journal and protocol-only helpers/tests | 1/3 | fake two-device + MockWebServer conflict/CAS/E2E/deletion/cancel proofs |
| D | Room/preferences: WebDavDataAdapter and helper/tests; additive Backup restore-generation/classifier hooks | 2/3 | all seven tables+typed prefs+relay; CID/key remap, unselected and baseline safety |
| F | Files/secrets: WebDavFileAdapter and helpers/tests; strict helper overloads SyncFiles/LoginStateSync/GitCloudTokenStore | 3/3 (run2 clean hand-back) | full union parity, token failure explicit, path isolation, overlap, streaming, conditional apply |
| U | Runtime/UI: WebDavSettings/CredentialStore/SyncManager, App lifecycle, shared dialog/layout/new values XML, two enhance Java/layout files, matching tests | 3/3 + scoped Lead TV-focus fallback | independent entries, modules, encrypted credentials, foreground/debounce/cancel/privacy, conflict UX |
| A | Lead acceptance, targeted integration, fixed-point review, device evidence, docs/commit/tag | 1/3 | no unresolved acceptance defects |

Test/build runs must not race Gradle output dirs. Child direct javac/pure tests allowed with unique /tmp dirs. Lead owns final single Gradle integration; children request shared Gradle slot before running. Commands/read checks unlimited within boundary, attempts <=3 total per brief. Do not commit/tag/push; lead closes one guard session. No child may modify other owner's public seam.

## 6. Verification plan / risk routing
1. Pure model/engine tests: two distinct stores; insert/update/delete, first-sync empty, disable/reenable, ambiguous/recreated sources, stable and competing version clocks, record tie, nonrecord variants+stale resolution, replay/wrong key/corrupt payload/header limits; canceled/failed request no unverified apply.
2. MockWebServer: strict redirects/auth boundaries, missing/weak ETag, successful CAS/412 retry bound, first-create race, immutable attachments, timeout/cancellation and orphan safety. Ciphertext excludes fixtures' secret and logical path strings.
3. Room/Robolectric + temporary file adapters: full persisted field matrix including live Keep, Track/Device and StringSet; partial config selections don't leak cid; concurrent local edit not overwritten; unknown prefs preserved; local vault excluded; shared/mpv/login/wallpaper bytes and deletions; path traversal; secret decrypt failures not success.
4. Actual Gradle focused WebDAV suite plus existing BackupPreferenceFilterTest/SyncFilesOptionsTest/AppBackupTest and relevant playback regressions; mobile/leanback arm64 Java compile. No full ABI matrix/native rebuild absent concrete blocker.
5. UI additive peer row follows existing visual truth. After screenshot same 5561 theme/viewport; before if reliable existing screen can be captured; no baseline claim if unavailable. Wrong downstream package left untouched. Build current leanback arm64 APK; inspect package com.fongmi.android.tv before install -r; no uninstall/clear. Start explicit correct Home activity; confirm resumed package. Test dialog navigation/secret field behavior without real account/network side effects.
6. Existing vulnerabilities outside scope (trust-all global client, old backup StringSet/deletion/partial warnings) are not newly fixed globally: isolate new module and document that unchanged legacy behavior is outside scope. New code must not reproduce them. No known defect in new scope ships unresolved.
7. Record exact tests/counts/logs/screenshots, final diff review, task_guard finish atomically commits/tag. No push. Real provider compatibility remains explicitly unverified without supplied server.

## Decision / execution log
- 2026-12-06 17:00 CST: guard opened, scope frozen, estimate target 18:05 CST (~5m seam/docs +35m parallel implementation +20m integration/device +5m closure).
- 17:07: four implementations dispatched run1/3; protocol shared types created. First Gradle lane reserved for runtime after shared types ready.
- 17:12: baseline device com.fongmi.android.tv version5.6.0/560 arm64 installed14:07; current original settings opened via run-as and explicit --user0 (activity is not exported). Before screenshot /tmp/webhtv-webdav-current-before.png, 1920x1080, package independently verified resumed. Prior downstream app left untouched.
- 17:14: early seam review found blanket empty binding would prevent all deletion; approved additive activeBindings scope-generation guard, routed all owners. Main app prefs exclusively data adapter; raw git token XML excluded, token adapter strict. Module set changes rotate encrypted journal generation, even toggled between runs; no-change save retains baseline.
- 17:21: found three overlap keys otherwise change owner when only one original module selected. Approved fixed wire owners and exact selection aliases above; routed all four owners. Learned login/shared physical overlap must not result in double-write; non-owning incoming item remains pending with warning.
- 17:27: source adapters now present; runtime receives first shared Gradle lane for focused tests/mobile+leanback javac (dry-run excludes native). Approved instance-local package-private setApplyAllowed(BooleanSupplier) on both adapters: runtime binds foreground/generation/incognito; adapter checks each effect and transaction commit, cancellation stops and retains only proven applied keys.
- 17:40: independent runtime review confirmed history-disable request/effect window, canceled-dialog stuck, dropped mid-run local invalidations and missing safe error status. U returned for run2/3; tests required for each.
- 17:44: independent parity review plus Lead exact source inspection confirmed full legacy Backup.restore reuses SQLite inode/Config IDs/time, resurrecting old bindings. Routed to D: private restore epoch invalidated before destructive restore, real Room regression. Data combined44 tests previously passed; relay/epoch and U run2 remain unverified.
- File rollback preservation now uses finish(success): retain originals for canceled/failed/unacknowledged rounds, clean only this round confirmed-success recovery, preventing automatic sync from accumulating every historical file replacement forever. Arbitrary uncooperative external-writer races cannot be locked across processes; fingerprint checks and preserved originals make detected races recoverable.
- Protocol encryption uses random per-message128-bit header, HMAC-derived per-message key and96-bit frame-sequence nonce, authenticated header/context/sequence/length and terminal empty frame; AES256-GCM128 tags, random128-bit vault salt, PBKDF2-HMAC-SHA256600000. This refines the initial single-random-nonce sketch for bounded streaming.

### Acceptance closeout
- Final device APK SHA-256: c5352c08a1116afa5aaa8377098dd82a3666fe6b45ca1e40dffef23021df6f25. Package identity checked before install on 5561 only.
- TV smoke caught credential field DPAD trapping and invisible theme-derived actions. Added explicit leanback field navigation and reused existing dialog action colors; verified both on the final APK. The isolated scheduler fixture now injects and restores cached options without a production Android Keystore dependency.
- Full restore advances a persistent DB binding epoch. Preferences and relay verify expected values and the current run gate immediately before nontransactional effects; arbitrary outside writers are not serialized. Successful file stages are cleaned only after verified apply; failure/race recoveries stay local, excluded from legacy export.

## C-WEBDAV-HTTP — 显式 HTTP 兼容实施计划（2026-12-06 CST）

目标与授权：用户确认像 PC 的使用方式一样允许手填 http://，不限制内网域名/IP/自定义端口，但提示仅用于可信内网；保留现有弹窗拖动/关闭行为。仅 Android；不承诺 PC 密文仓库互通。基线 3481716b11b06cd2bf565873ade7160802e3ea7c；app/.cxx 的 35 个预存路径受保护。Lead-Core，验收通过，独立原子提交与恢复标签收口。

| 证据（2026-12-06 实读） | 作用与局限 |
| --- | --- |
| [RFC 4918 §20.1](https://www.rfc-editor.org/rfc/rfc4918#section-20.1)、[RFC 7617 §4](https://www.rfc-editor.org/rfc/rfc7617#section-4)，A级规范 | 明文连接中 Basic 口令可被截取；RFC 4918 不允许用不安全连接发送 Basic。此处是用户选择的显式内网兼容例外，不声称该用法合规。推荐 HTTPS。 |
| [rclone v1.70.3 WebDAV](https://github.com/rclone/rclone/blob/v1.70.3/backend/webdav/webdav.go#L453-L516)，B级成熟客户端源码 | 采用调用者配置的 URL 和独立账号，不硬编码源 URL scheme；本项目不照搬其全量认证、重定向或后端语义。未找到可读的 PC 源码，PC 使用要求以用户为准。 |
| 本地 AndroidManifest.xml:71、WebDavSettings.validate、WebDavSyncManager 的传输创建、WebDavTransport 和 BaseBottomSheetDialog.setBehavior，A级当前源码 | Android 已允许应用内其他功能使用明文网络；只需放开 WebDAV 校验，无需改 manifest。WebDAV 并无独有滑动关闭实现；保持已确认的底部弹窗行为。 |

比较：不改保留仅 HTTPS 的安全边界，但无法连接纯 HTTP 内网服务；全量复制其它客户端的认证/重定向不可验证且会扩张范围。采用显式 scheme 的窄改动，不做 IP 猜测、自动降级、重定向或放宽 TLS 证书校验。HTTP 不提供 TLS 的服务器认证、凭据/请求保密性或抗篡改；密文和完整性检查仍由现有同步协议提供。无依赖升级或特定服务端 workaround，相关 PR/revert、性能论文、ABI 和播放器实测不构成这一 URL 兼容变更的决策证据。

执行和验收：在测试先复现显式 HTTP 被拒，验证 http://nas.local:5005 规范化并在切换 scheme 时轮换基线；生产构造器对 HTTP MockWebServer 发出请求，拒绝任何跳转且不将请求发到跳转目标。仅修改 Settings/Transport 两处校验、测试和中英文提示；保留路径限制、协议 CAS 与加密。回归运行设置、传输和端到端引擎测试，重新打包 leanback ARM64（复用未变更 native 产物）；无需真服务器或改动设备。回退：单独 revert HTTP 提交或使用上述 HTTPS-only 基线；旧版无法使用新填入的 HTTP 地址，需改回 HTTPS。

验收结果：
- 红灯 /tmp/webhtv-webdav-http-red.log：两个新增测试均因现有 HTTPS-only 校验抛异常，确认复现要求。
- 绿灯 /tmp/webhtv-webdav-http-green.log：Settings 7、Transport 7、Engine 12，共 26 项，失败/错误/跳过均 0；正式构造器实际请求 HTTP MockWebServer，302 不跟随，目标服务请求数为 0。
- 同一次 Gradle 运行完成 mobile 单元测试、leanback ARM64 打包，BUILD SUCCESSFUL in 1m16s；只排除未修改的 native CMake tasks。包身份 com.fongmi.android.tv / TV / 5.6.0 / arm64-v8a。此轮未更新 5561 设备，未实际连接用户内网服务器。
- 审阅差异确认只改 8 个授权文件；底部弹窗、布局和 Manifest 均无变更。云端加密、强 ETag/CAS、安全证书验证、URL 用户信息/路径拒绝与不跟随跳转保持不变。UI 仅更新中英文提示，无布局/样式回归风险，不要求新截图。
- 已路由风险：HTTP 凭据暴露由用户明确选定，页面新增可信内网提示；滑动关闭用户明确保留。未发现新的未路由缺陷。没有改全局 HTTP/证书策略，也没有自动从 HTTPS 降级。
当前唯一下一步：需要实际使用时安装最新 APK，并提供真实 WebDAV 服务做兼容性验证。

## 2026-12-07 · C-WEBDAV-ENTRY-FOCUS（quick-fix）
- 目标：从增强功能的真实 WebDAV 入口打开时，电视端自动聚焦地址输入框；第一次方向下键不关闭弹窗。范围限定 WebDAV 对话框、现有焦点测试与本文，不改公共弹窗/布局/关闭策略。
- 原因与修复：原测试主动 requestFocus 掩盖了首次打开无输入焦点的问题；现在只聚焦设置入口，以遥控确认打开弹窗。生产代码在 WebDavSyncDialog.setBehavior 中先执行公共行为，再仅对 Leanback 请求 endpoint 焦点。
- 红灯：/tmp/webdav-entry-red.log 记录初始焦点为 no-id，endpoint 断言失败；同次第一次下键进入 endpoint，未直接复现用户报告的下键关闭。
- 绿灯：/tmp/webdav-entry-accepted.log，真实设置入口打开后 endpoint 自动聚焦，第一次下键到 username 且弹窗保持显示；完整上下导航、左右编辑光标、匿名复选框及禁用字段跳过均通过，OK (1 test)，18.498s。
- 重开时紧接确认发送下键，验证弹窗仍在且焦点为 endpoint 或 passphrase；若按键早于窗口完成显示而仍在 endpoint，随后一次下键必须进入匿名模式下的 passphrase。测试不把未显示时注入的事件当成已由弹窗消费。
- 测试修正：撤回与本需求无关、未证实的单次 Back 必须关闭假设，使用 dismiss 清理首个弹窗；未修改生产关闭行为。匿名模式的下一可用字段为 passphrase，不是已禁用的 username。
- 构建与单测：/tmp/webdav-entry-accepted-build.log，离线定向 AndroidTest 构建 BUILD SUCCESSFUL in 6s；仅排除未改动 CMake tasks。现有 WebDavRuntimeDialogTest 结果为 15 tests / 0 failures / 0 errors / 0 skipped。
- 视觉证据：同一 1920×1080 设备、主题、合成场景；Before /tmp/webdav-entry-captures/webdav-entry-before-entry.png，After /tmp/webdav-entry-captures/webdav-entry-accepted-entry.png；地址栏获得焦点下划线，无布局改动。
- 安全与审阅：仅操控 192.168.50.3:5561；使用合成缓存配置并在 finally 恢复，不读取凭据、不清应用数据、不保存或同步；35 个原有 app/.cxx/ 脏路径不纳入修改。下键关闭现象未直接复现，已如实保留证据边界；未发现新的未路由缺陷。

### Recovery anchor · C-WEBDAV-ENTRY-FOCUS
- 验收完成：自然入口首焦点/第一次下键、双向导航和匿名重开均已有设备证据；生产仅 WebDavSyncDialog.java，回归 WebDavFocusInstrumentedTest.java，记录本文。
- 回退锚点：父提交 d5fbcdc14289195a6cc80a8f69bcfd42f3c675c0；本次提交及唯一 recovery/C-WEBDAV-ENTRY-FOCUS/* 标签由 task_guard finish 原子收尾输出定位，不重复创建闭环文档提交。
- 本轮已闭环：810c526a05c85e15f46663721b488135fa9fd886；恢复标签 recovery/C-WEBDAV-ENTRY-FOCUS/20261207011832-810c526a05c8；未推送。

## 2026-12-07 · C-WEBDAV-DOWN-DISMISS（quick-fix）
- 目标：从电视版真实设置入口打开 WebDAV 时，仍默认聚焦地址；按下方向下键并伴随遮罩触摸时，移动焦点而不关闭。用户批准只禁用电视版 WebDAV 的遮罩关闭，不改返回、关闭按钮、滑动及手机版行为。
- 现场定因：/tmp/webdav-remote-5561-touch.dialog.log（11:02:42 CST），方向下键先将焦点从 endpoint 移到 username，随后同设备投递的触屏 ACTION_DOWN/MOVE/UP 落到 Material 的 touch_outside 遮罩。遮罩 UP 后 29ms 销毁弹窗视图，没有进入隐藏状态；宿主在测试清理阶段才结束。仅合成方向键不能复现。
- 实现：WebDavSyncDialog.setBehavior 仅在 Leanback 调用 setCanceledOnTouchOutside(false)，保留首焦点和原有可取消/可隐藏设置。Material 1.14.0 的该方法传入 false 不会改动 cancelable、hideable 或 Back 注册状态。未改公共弹窗、布局或样式。
- 红灯：/tmp/webdav-scrim-red.log（5561）从真实入口打开、首焦点 endpoint，重放方向下键及遮罩触屏手势后，弹窗保持显示的断言失败。
- 绿灯：/tmp/webdav-scrim-final.log（5561），同一输入后弹窗仍显示且聚焦 username；双向导航、关闭按钮、匿名重开跳过禁用项并聚焦 passphrase、弹窗收到 Back 后关闭均通过，OK (1 test)，17.886s。已移除临时按键及触摸探针，保留确定性的组合输入回归。
- 验证边界：仿真器输入层的单次 Back 注入在旧版已有相同失败（/tmp/webdav-entry-green2.log）；本轮直接验证弹窗收到 Back 后依然关闭，不改设备转发。滑动和手机端由代码分支确认未改，未做额外设备测试。无布局/样式变更。
- 离线定向构建日志：/tmp/webdav-scrim-green-build.log、/tmp/webdav-scrim-final-build.log；只排除未变更的 CMake tasks。仿真器 192.168.50.3:5561 已装修复 APK；所有用例采用合成设置，未读取真实凭据、清数据、保存或同步。

### Recovery anchor · C-WEBDAV-DOWN-DISMISS
- 红绿回归已完成，范围仅 WebDavSyncDialog.java、WebDavFocusInstrumentedTest.java、本文；原有 35 个 app/.cxx/ 脏路径保护不动。
- 回退基线：Silent1566 / 810c526a05c85e15f46663721b488135fa9fd886。本轮提交及唯一 recovery/C-WEBDAV-DOWN-DISMISS/* 标签由 task_guard finish 输出；不推送。

## 2026-12-07 · C-WEBDAV-ROW-FOCUS（quick-fix）
- 现象：电视版从真实设置入口打开 WebDAV，按遥控下键到「仅在应用前台时自动同步」时焦点消失。上轮不再因遮罩误触退出，但触摸模式仍可能清掉复选框焦点。
- 红灯：/tmp/webdav-row-focus-red.log（5561），方向键先聚焦 automatic；同一手势落到遮罩后 focus=none，断言失败。
- 修复：仅 WebDavSyncDialog 的 Leanback 分支，在进入触摸模式前暂存当前焦点；本次手势落到不执行关闭的遮罩且焦点被清空时恢复。快照不供后续手势使用，监听在视图销毁时清理。不改表单内触摸、滑动、关闭、其他弹窗或手机端，不改布局。
- 绿灯：/tmp/webdav-row-focus-final.log（5561），重放相同输入后仍聚焦 automatic，继续下键到 selectAll，双向导航、关闭按钮及匿名模式回归通过，OK (1 test)，19.061s。截图 /tmp/webdav-row-before.png 与 /tmp/webdav-row-after.png 为同一模拟器、主题和尺寸（1920×1080）的合成设置场景。未保存或同步，已安装修复 APK。
- 回退基线：Silent1566 / b696e9accbd088bbe5341eb3112e82dc1158ed23。独立本地提交和恢复标签由 task_guard finish 生成；保留原 35 个 .cxx 脏路径，不推送。

## 2026-12-07 · C-WEBDAV-LOCAL-DIAGNOSTICS（quick-fix）
- 5561 只读排查：现有 logcat 未找到对应 WebDAV 捕获原因。应用身份使用只读 SQLite 查询（仅输出计数），59 条观影记录中 1 条缺少关联 Config、0 条关联 Config 为空地址；应用身份检查内置共享目录发现 TV、TVBox 存在而 TVData 不存在。未访问云端、未再次同步或清理，也未输出数据内容。
- 用户选择仅改善日志和提示。新增观影来源缺失/无地址的专项提示，明确本次跳过该模块；所选模块未完整读取的汇总提示与模块原因分开。活跃结果在 WebDAV tag 下以预定义的阶段、模块、原因码记录观影来源不可用、观影读取不完整或本地来源缺失，同次相同日志去重；不记录原始告警、路径、片名、地址或凭据。
- 保留原有模块完整性、同步结果和删除推断；引擎、共享文件适配器和布局均未改动。合成孤立记录测试先在旧实现失败（/tmp/webdav-local-diagnostic-red.log，仍收到通用捕获警告），修改后通过并验证模块保持不完整、本地记录未改动。诊断白名单与对话框告警测试通过；WebDavDataAdapterTest 15 项、WebDavRuntimeDialogTest 16 项、WebDavEngineTest 16 项，全部通过（/tmp/webdav-local-diagnostic-green.log）。本轮未将新补丁安装到设备。
- 回退基线：Silent1566 / 2e65cb3421c0499b8db8aabb08160cf2934b2523；独立本地提交和恢复标签由 task_guard finish 生成；保留原 35 个 .cxx 脏路径，不推送。


## 2026-12-07 · C-WEBDAV-PARTIAL-SAFETY · approved implementation plan
- Scope: preserve orphan History locally, sync positively verified live History records while capture stays incomplete; defer remote-only records, tombstones and multi-version conflicts. No inference, application or acknowledgement of History deletions from a partial snapshot. File warning suppression applies only to healthy, strictly absent implicit built-ins without acknowledged item evidence in the current device/vault journal (not lifetime history). Saved matching paths remain explicit. User approved both policies and the current-journal history interpretation.
- Lead-Core production seam: immutable per-key History eligibility and optional-missing-root metadata in WebDavSnapshot; DataAdapter captures all rows but grants partial eligibility only on otherwise successful History capture; Engine limits planning, publication preflight and acknowledgement; transactional partial apply updates only the same existing source/row. Aggregate carries metadata. FileAdapter verifies shared-root health and missing errno without adding an absent-root binding; Engine classifies against retained live or deleted baselines. No remote protocol or journal format migration.
- Alternatives: no change preserves blockage; blindly marking incomplete modules complete risks inferred deletions; rclone-style fail-closed deletion while permitting verified transfers is adapted narrowly rather than adopting its one-way sync wholesale. No native/dependency/ABI work, no broad refactor, no privacy relaxation. New metadata is local/in-memory, old snapshot constructors retain fail-closed defaults.
- Evidence (accessed 2026-12-07): current source at 20c845d7e4, WebDavDataAdapter capture/apply, Engine inspect/plan/applyAndAcknowledge, FileAdapter capture/AndroidAccess and Journal baselines (grade A local source). https://rclone.org/commands/rclone_sync/ explicitly does not delete destination files if errors occurred (official project documentation, grade A). https://docs.syncthing.net/users/ignoring.html documents non-destructive ignored items; https://docs.syncthing.net/v1.27.0/users/faq.html#marker-faq protects missing/unmounted roots (official documentation, grade A). Oracle Java File API and Android libcore File/UnixFileSystem sources show exists=false is not reliable absence and listFiles=null is not empty (official platform source/docs, grade A; moving main not exact device revision). Applicable lesson is independent health checks and retained deletion guards, not importing marker directories. No upstream patch is being integrated: upstream commit/PR/revert matching is inapplicable; research papers/benchmarks are inapplicable to this bounded correctness change. Local synthetic fake-store/cloud tests provide the behavior evidence.
- Verification: first RED proves a valid row after an orphan is no longer lost. Then tests cover partial upload/live convergence, orphan preservation, privacy/errors, remote-only/tombstone/multiversion deferral, concurrent mutation and final acknowledgement; directory explicitness/healthy absence/prior journal/restart/root failure with no false deletion. Existing data/file/engine/runtime suites and the offline arm64 Leanback build are the acceptance gate. No real credentials, device data mutation, real sync or cloud cleanup during verification.
- Rollback: parent 20c845d7e4eed5ef838ff584ed15e107c000ed09; task guard protects 35 existing .cxx paths. One verified local commit and annotated recovery tag; no push. Target implementation window 12:33–12:53 CST; tests only synthetic.
### Recovery anchor — partial safety
- State: implementation and acceptance complete. The orphan-in-middle RED passed after implementation. Initial joint tests hit /tmp ENOSPC; isolated /var/tmp resolved it. The next run found one real failure: a remote-only tombstone incorrectly established local directory usage. Fixed by skipping its baseline for an absent implicit root with neither a local item nor retained baseline; repeated fresh-device sync remains quiet, retained local tombstones still warn after restart.
- Verified: 81 non-engine adapter/file/Room/runtime tests passed in the isolated joint run; all 23 Engine tests passed on final code. Offline Leanback arm64-v8a debug assemble passed, APK 170303930 bytes, existing native outputs reused. No real WebDAV, device installation or data mutation. Publication preflight and final binding verification narrow, but do not make atomic, the local-database/remote-manifest race.
- Closure: guard protects 35 pre-existing .cxx paths, rollback base 20c845d7e4eed5ef838ff584ed15e107c000ed09; close as one verified local commit and annotated recovery tag, no push. No next action within approved scope.

## 2026-12-09 · 默认非加密、可选加密（本轮实施记录）

### 已定范围与设计依据
- 用户要求默认非加密、允许开启加密，并明确功能尚未上线，可忽略旧数据兼容；不做旧配置/云端迁移。此前批量冲突/恢复点仅完成设计，尚无代码，暂停该方案。本轮保留现有冲突选择和因果语义。
- PC 事实：../webhtv-pc-d700b86c/dev3/apps/desktop-flutter/lib/core/webdav_sync.dart:13–14 定义 webhtv-pc-sync/version 2；services/webdav_transport.dart:152 使用 webhtv-pc-sync-v1.json；docs/webdav-pc-sync.md:25 明确不兼容 Android。本轮对齐默认无需共享口令的使用方式，不承诺 PC/Android 数据互通。
- 本地依据：WebDavSettings.java:14–37 当前无模式字段且默认模块已固定；:74–84 强制口令；WebDavSyncManager.java:157–164 在 no-backup 目录按运行命名空间创建引擎。WebDavTransport.java:19、:89–135 的清单路径、ETag/If-Match/create-only 独立于内容加密；WebDavEngine.java:93–139 先校验与规划、条件发布、再应用。Journal 是本地私有因果基线。不能通过一个公共固定口令伪装成“非加密”。
- 方案比较：不改无法满足简化请求；照搬 PC JSON/范围会丢失 Android 当前模块语义；窄改推荐保留 Android 序列化、冲突计划、内容哈希和条件写，只在内容编解码增加明确明文分支。明文意味着服务端可读、无法抵御恶意服务端改写，不承诺端到端认证；HTTPS 仍保护传输。加密继续使用现有流式 AEAD。账号密码的本地系统安全存储不变。
- 一手依据沿用本文件已研究的 RFC 9110 §13.1.1/§13.2.2（https://www.rfc-editor.org/rfc/rfc9110.html#section-13.1.1，2022 标准，2026-12-09 查阅），条件写保护适用于两种载荷；PC 本地源码/测试为直接先例。此改动不引入依赖/native/ABI，不是上游合并，无适用 PR/revert；算法与性能论文不改变这个用户指定的存储模式决策。没有采纳新的第三方实现代码。

### 固定接口与任务书（Fan-out）
- Settings.Options 新增 final boolean encrypted；新构造器 (url,username,password,passphrase,anonymous,automatic,encrypted,modules)。旧 Java 构造器可委托 encrypted=true 以保持现有测试调用约定，不代表持久化兼容。defaults 使用 encrypted=false；仅 true 要求口令。设置存储编码显式包含模式，不实现迁移；模式切换重置基线与 lastSuccess。
- Transport 增加 public WebDavTransport(String url,String user,String password,boolean encrypted)，保留旧构造器默认 true，提供包内 boolean encrypted()。Engine 构造器不变，从 transport 获取模式；明文允许空口令，不能使用固定口令加密。明文清单使用 dottyback-plain-v1，加密使用 dottyback-encrypted-v1；namespace 必须包含模式。对象 ID 随机、不可变、条件创建，不转换或清理另一模式数据。
- 运行管理：新 Transport 构造器接 options.encrypted；本地目录 namespace 也区分模式（epoch 参数加入模式即可，无需改 RuntimePolicy）。保持取消、前台、隐私、权限和已选模块保护。
- UI：新增“加密同步（可选）”勾选；默认不勾，口令标签与输入随开关隐藏/显示、禁用时跳过 TV 导航。加载/保存/dirty fingerprint 包含模式；标题、传输、错误文字改为中性，明确非加密可被服务端读取以及切换不迁移、不清理旧模式数据。保留所有既有模块、匿名访问、同步/冲突操作。
- 核心子任务（core-mode，run 2/3，审阅返修）：只写 WebDavEngine.java、WebDavTransport.java、WebDavJournal.java、可新增 WebDavPayloadCodec.java，以及 WebDavEngineTest.java、WebDavTransportTest.java、可新增 WebDavPayloadCodecTest.java。
- 配置子任务（settings-mode，run 3/3，旧调度回调返修）：只写 WebDavSettings.java、WebDavSyncManager.java、WebDavSettingsTest.java、WebDavSyncManagerTest.java。
- UI 子任务（ui-mode，run 2/3，界面与冲突保护返修）：只写 WebDavSyncDialog.java、dialog_webdav_sync.xml、values/webdav.xml、values-zh-rCN/webdav.xml、WebDavRuntimeDialogTest.java、必要时 WebDavFocusInstrumentedTest.java。无真实设备操作。Lead 负责本文件、最终 diff 与集成验收。

### 验收、风险与恢复锚点
- 明文双端同步和重启基线不要求共享口令，上传对象可直接读取原始数据；加密上传不出现合成敏感文本，错误口令 fail-closed。两模式清单与本地基线隔离，模式切换不覆盖另一模式。两种模式保留内容哈希、限额/流式读取、取消、ETag、冲突/删除保护；不把明文哈希描述为恶意篡改认证。
- 配置单测覆盖默认关闭、可空口令/加密必填、序列化模式、模式切换；UI 覆盖开关显示/持久化/dirty 状态/TV 跳过隐藏输入。保留已有模块、匿名与冲突操作。不允许测试连接真实服务器、设备或真实数据。
- 最小集成验证：单一 Leanback arm64 定向 Settings/Engine/Transport/RuntimeDialog/Manager 单测（新增 Codec 单测若存在同批运行），离线复用 native 输出，不跑全矩阵。UI 必须 Before/After 同场景捕获；无法取得可靠 Before 时提供 After 并注明。测试/编译失败先定因，不把已知风险留到交付。
- 本轮 14:07 CST 估计总计 40 分钟（设计5/并行实现20/验证收尾15），目标 14:47。保护35个既有 app/.cxx/ 路径，不读真实云端或设备。基线 35896db12ba3fe9176f9a178187c9492c75dd3c4，分支 wt/silent1566-dev1，原 C-WEBDAV-FULL guard 保持同一原子单元，仅根据用户新增模式要求扩展 scope 清单，保护指纹不变。
- 最终验收：离线 Leanback ARM64 单变体定向 Gradle 任务成功，/var/tmp/webdav-mode-integration-2.log；WebDavEngine 30、WebDavPayloadCodec 2、WebDavRuntimeDialog 25、WebDavSettings 11、WebDavSyncManager 7、WebDavTransport 13，合计 88 tests / 0 failures / 0 errors / 0 skipped。第一次集成运行 76 项时有两项界面断言/qualifier 失败，已修复并在这次完整重跑通过。核心隔离合成 JUnit 9 项、配置独立 JUnit 11 项也分别通过。
- 四张真实 Robolectric Android View 的 After-only 捕获已检查：app/build/reports/webdav-ui/after-{en|zh-rCN}-{plain|encrypted}.png（960×1080）；没有可靠 Before，按用户确认使用 After-only。英文和简中均明确默认不加密及服务器可读风险；开关状态和加密口令字段显隐正确。
- 独立只读复审已回查并确认修复此前提出的旧调度回调、隐藏口令、冲突操作模式不一致、成功时间标签和明文格式诊断问题；新增模式隔离、条件写、流限额/取消、格式损坏、文件、墓碑、配置和队列测试均通过。`git diff --check` 与任务守卫范围/保护路径检查通过；既有 35 个 app/.cxx/ 受保护路径未纳入提交。
- 风险已显式路由并处理：默认明文会让 WebDAV 服务器读取同步载荷（设置页警示 HTTPS 与可信端点）；加密模式由用户启用，所有设备须用同一口令，口令遗失不可恢复；切换模式保留另一模式远端数据且不迁移、不删除；本次不承诺 PC/Android 格式互通。没有未解决的已知审阅缺陷。
- 实现已按 guard 原子提交：`99d5620df711c0b5092f71c836cf13b669610ca6`（Add optional WebDAV payload encryption）；本地 annotated recovery tag：`recovery/C-WEBDAV-FULL/20261209160239-99d5620df711`。没有推送。以下文档闭合提交仅补录本次提交与恢复标签，不包含实现变更。

## 2026-12-09 · 本机旧版 WebDAV 设置读取修复（quick-fix）
- 现场与根因：5561 的只读 AndroidTest 解密本机设置文件后报告 schema=1；当前 restore 仅接受 schema=2，因而设置加载失败并禁用 Save/Sync。已核对基线源码：schema 1 不包含加密模式字段，模式切换功能出现前保存的记录一律应按原有加密模式解释。
- 修复：restore 接受 1/2；旧版选项解码时固定 encrypted=true，保留原账号和本机加密语义；新写入仍用 schema 2。回归覆盖旧版字段、凭据/选项/设备/基线恢复、明文选项校验及模式切换基线失效；schema 3 和截断/附加数据仍拒绝。
- 红灯证据：旧实现的单测在 schema 1 解码处失败（/var/tmp/webdav-settings-red.log），5561 探针失败为 Encrypted WebDAV settings unavailable（/var/tmp/webdav-settings-5561-red.log）。绿灯：WebDavSettings 13、WebDavRuntimeDialog 25、WebDavSyncManager 7，合计45项，0失败/错误/跳过；Leanback ARM64 app 和 AndroidTest APK 离线构建成功（/var/tmp/webdav-settings-green.log、/var/tmp/webdav-settings-androidtest.log）。
- 设备：仅对 192.168.50.3:5561 `install -r`，不清数据。只读验证通过 OK (1 test)，报告 schema=1、encrypted=true、automatic=true、endpointConfigured=true；保存文件前后 SHA-256 相同。没有读取凭据、保存设备设置、访问服务器、清数据或操作另一设备。因用户的自动同步已开启，本轮未显式打开主 Activity 或设置弹窗，以免将其带入前台后触发真实 WebDAV 请求；因此未在真实表单按下 Save。成功加载本地配置使保存流程可恢复，真实服务器互操作未验证。
- 闭环：单次 guarded commit 可同时回滚代码与记录；原 35 个 app/.cxx/ 路径保持未纳入。由当前 C-WEBDAV-FULL quick-fix 守卫原子提交并创建本地 annotated recovery tag；不推送。

### 2026-12-10 · JSON master 与附件包设计研究

#### 研究范围与结论

本节是一次只读的一手资料核查；建议仅用于当前 Android WebDAV 方案，不改 PC 或下游仓库，不迁移、覆盖或清理旧云端命名空间，也不改代码。建议新命名空间用一个有版本号的 JSON master 描述跨模块记录、版本/墓碑和不可变附件引用；数据较多时以模块（必要时再按有界分片）打 ZIP 附件，master 保存附件 ID、长度及 SHA-256。加密模式沿用既有端到端加密边界；明文/加密 master 和附件分别隔离，任何模式都不读写旧命名空间。[S1–S5]

这是协议适配，不是 JSON 序列化替换：JSON 本身不定义记录合并、因果顺序、冲突处理或删除含义。实体仍须按现行协议身份/时钟/journal 规则合并；History 的显式业务删除意图是另一个域事件，不能借“记录不在包里”或传输 tombstone 代替。[S3,S5]

#### 方案比较

| 方案 | 结果与代价 | 判断 |
|---|---|---|
| 不变更格式 | 保留 Android 现有清单、不可变独立对象、按需 inline 的行为；无需迁移，冲突及对象完整性路径最少。但不具备 JSON master + ZIP 附件目标，也不能解决稳定 Config 身份和显式 History 删除意图的跨设备映射。[S5] | 合法回退 / 当前风险最低；未满足新设计目标。 |
| 不适配地照搬 PC / 下游 | PC 已有完整、专属 schema 的 JSON 整文档协议、ETag 条件更新、临时文件 MOVE 和自己的记录 tombstone；其测试明确拒绝 Android/partial document。下游 identity resolver 依赖其接口身份/地址管理模型，而当前 Android Config 以本机自增 ID 和 (url,type) 唯一索引为主。直接共用格式或仅用主机/服务器 endpoint 关联，会混合协议或误并不同订阅；也不会自动获得附件 ZIP 的合并/清理语义。[S5–S7] | 不采纳；借鉴稳定 ID 和条件发布原则，不复用整套 schema 或依赖服务器的 resolver。 |
| 窄幅 Android 适配（建议） | 新命名空间使用版本化 JSON master + 不可变 ZIP 附件；保留模块选择、加密、CAS、冲突重读/合并和现有显式/因果删除保护；新旧命名空间互不触达。仅迁移单个 Android app 内 Config 身份/地址映射，采用下游 stable-interface 思路；不接入 PC/下游运行时。[S1–S8] | 推荐；改动有界，可回退到旧 Android 同步格式；验收重点为多端 CAS、历史包回收和 legacy Config 映射。 |

#### JSON master、CAS 发布和附件生命周期

1. **主文档协议**：定义 schema/version、必需字段、记录主键、模块 ID、源身份/clock、inline 或附件引用、内容哈希、传输因果 tombstone 和显式 History deletion event。重复 JSON 对象名应拒绝；互操作 JSON 用 UTF-8。未知主版本拒绝，不把 JSON parse 成功当作可安全合并。把 MAX_INLINE = 8 KiB、MAX_INLINE_TOTAL = 4 MiB、现有限额、加密封装和选择模块语义视为兼容合同；不能因新格式变成无界整文档/解压内存读取。[S3,S5]
2. **发布顺序**：先上传不可变新附件（首次创建用 If-None-Match: *），校验响应、长度和摘要；再以读取 master 得到的强 ETag 执行 PUT If-Match 条件替换。预条件失败时重新读取当前 master、按现有因果/journal 和 History 删除规则重合并，重试有上限；随后重新读取并验证已提交 master 及附件引用。RFC 9110 规定 If-Match 用强比较，失败的前置条件阻止方法生效；当前 Android 已有条件发布和冲突循环，应保留而非改成无条件覆盖。附件先于 master 上传会产生孤儿文件，不能提前清理；若网络中断使提交状态未知，先重读确认是否已发布，不可按“失败”猜测并删除候选附件。[S1,S2,S5,S8]
3. **包粒度与写放大**：避免每次改一条 History 都压缩/上传包含全库的单个 ZIP。按模块生成包可把非变更模块的上传成本降为零；但某个大模块包中的一条变化仍需重写该整个压缩对象。模块特别大时应比较模块整包、按大小/稳定分片打包与当前单对象；以未压缩/压缩字节、ZIP 构建时间、HTTP 请求数、重试成本、模块选择覆盖率测量，而非推断“附件数少必然快”。RFC 9110 的 PUT 语义替换完整资源表示；不能假设常见 WebDAV 服务支持 ZIP 内增量写。[S2,S5,S9]
4. **CAS 后回收**：仅对新命名空间中明确记录的单个附件 URI 操作，不 DELETE 父集合/未知旧对象。稳态只保留当前 master 明确引用的活动包；其它未引用包进入安全 grace 后回收。只有 master 发布已确认、再读取的当前 master 确实不再引用此附件，且超过可配置安全 grace period 后，才可删除；删除前再检查当前引用，删除按幂等失败处理。grace 应大于一次同步/下载的最大操作时限并明确读者遇附件缺失时重新取 master/重试行为；网络结果未知、仍被引用、当前 master 不可读或 namespace 不符时一律不删。为避免旧并发计划再引用已回收对象，冲突后必须从新 master 重建附件引用并上传新的附件 ID，不能把孤儿包 ID 当作可复用缓存。grace 不是无限期旧读者租约，不能声称保证任意暂停客户端；这是须以接口期限与缺件恢复测试落实的风险。[S2,S5,S8]

#### 身份、模块选择、删除及安全边界

- **稳定 Config 身份**：stable UUID/interface key 是跨设备同步主身份；地址别名仅使用原样完整 URL 精确相等，不以 host、DNS 解析结果或 server endpoint 单独推断两个配置相同。已读的两个 Android ConfigDialog 均以原地址及 type 查找既有行后更新该行，故应保留现有行生命周期，在其上增加身份/累积旧地址；数据库升级、备份/恢复和旧 playback key 映射要一起覆盖。歧义时停止自动合并，不能靠最近一次修改或 endpoint 猜测。当前 Android Config 主键是本机自增 id，(url,type) 唯一。[S5,S6]
- **选中模块和安全删除**：只为选中且完整读取的模块产生替换/删除结论；任何不完整快照不推导全模块删除，不触碰未选中的 master 条目/附件引用。附件 ZIP 归档项名须按官方 Android 指引 canonicalize 并确认目标始终为目标目录的子路径；隔离应用私有 staging 目录，拒绝 traversal/越界以及重复 JSON key。另设 entry 数、单项/总解压大小和工作时间上限、校验 hash/长度并在全部验证后再导入；Android 页面直接证实 traversal 与 symlink 风险，但没有为所有 ZIP bomb 阈值给出数值，阈值需由本项目限额和测试确定。[S4,S5]
- **History tombstone**：跨设备同步明确 all/site/item scope、配置稳定身份和时间/因果规则；删除 marker 必须能覆盖另一端旧 History，同时删除意图显式保留/复制，不与底层传输“缺记录/版本 tombstone”合并。当前 PlaybackDeleteTombstoneStore 已有 all/site/item 和 90 天本地保留规则；不要未经产品核对就把该本地保留期限直接当云端安全期限。没有 Following 模块，不引入也不借 Following 规则构造 schema。[S5,S6]

#### 验收与回退门槛

- Fake WebDAV 并发两个 If-Match 写者：只有一个基础版本提交，另一个重读合并；覆盖 412/ETag 缺失、发布响应丢失但实际提交、预上传孤儿、冲突重试上限，确保 unknown commit 前不删包。
- 覆盖改 Config URL 保留 Config 主身份、严格 aliases / 同 host 不同地址不误并、数据库迁移及备份恢复、旧 identity fallback；不同设备用同一 stable key round trip。
- 覆盖模块部分选择/传输不完整不删其他数据、History all/site/item 删除跨端传播并胜过旧记录、传输 tombstone 不冒充 History 删除；ZIP traversal、绝对路径、symlink/重复名、超限、错误摘要/截断档案均在本地 staging 拒绝。
- 在 fake service 中对“每条独立对象”与“按选中模块 ZIP”的相同 fixture 记录 HTTP 方法/次数、真实上传下载字节、压缩/导入时间及 CAS 冲突开销，并测小/大模块、单条变更、部分选择和并发；不访问真实云端/凭据。失败时保留旧 namespace 实现、既有本地 journal 和旧云端数据；不自动迁移，不对旧格式发 DELETE。[S1–S9]

#### 来源与证据登记（访问日期均为 2026-12-10）

- **[S1] IETF RFC 4918**, <https://www.rfc-editor.org/rfc/rfc4918.html>，§8.6 (ETag)、§9.6.1 (DELETE)、§9.9 (MOVE)，规范等级 A。实际核对条件请求与集合操作语义；支持保留 ETag 条件和单对象范围清理，不支持把集合 MOVE/DELETE 当跨资源事务。WebDAV 是目标协议的直接标准，但具体服务是否实现原子 MOVE/强 ETag 仍须做兼容测试。
- **[S2] IETF RFC 9110**, <https://www.rfc-editor.org/rfc/rfc9110.html>，§9.3.4 (PUT)、§13.1.1 (If-Match)、§13.2 (preconditions)、§15.5.13 (412)，规范等级 A。实际核对 PUT 替换表示与 If-Match 强比较/前置条件失败语义；支持 JSON master CAS，而不是无条件覆盖；不提供多对象事务或垃圾回收锁。
- **[S3] IETF RFC 8259**, <https://www.rfc-editor.org/rfc/rfc8259.html>，§4、§8.1，规范等级 A。实际核对 object names SHOULD 唯一、重复名解析行为不可预测、开放生态交换 UTF-8；支持拒绝重复字段及明确 UTF-8。它不定义应用 schema、跨记录 merge、删除或并发语义，须由本协议设计。
- **[S4] Android Developers, “Zip Path Traversal”**, <https://developer.android.com/privacy-and-security/risks/zip-path-traversal>，官方安全文档，等级 A。实际读取 traversal 风险说明、Kotlin canonical-path 子目录校验和受控 staging 目录的 symlink caveat；支持逐项拒绝越界归档路径。文档没有制定本项目 ZIP 总解压阈值，不能引用它声称阈值已选定。
- **[S5] 本 Android checkout**, 完整 HEAD 6e966997160f2b81e6a31a8e930198a73946646d，等级 A（当前产品事实）；实际读取 WebDavProtocolState.java:16–20（8 KiB/4 MiB inline、staging 限额）、WebDavTransport.java:17–29,125–170（明/加密 namespace、manifest 限额、If-Match/If-None-Match、对象上传）、WebDavEngine.java:162–185,262–279,370–404（staging、上传、CAS 发布/回读，模块选择和删除保护）、WebDavDataAdapter.java:99–143,224–248 / WebDavDataAndroidStore.java:141–160（数据源/History）、PlaybackDeleteTombstoneStore.java:18–27,43–64,66–126（scope、身份、90 天本地保留）、Config.java:22–35 及 mobile/leanback ConfigDialog 地址变更段。支持上述兼容边界、URL 身份和删除生命周期；局部源代码审查不是设备或真实服务互操作证明。仓库 git ls-files '*Following*' '*following*' 无跟踪 Following 源文件。
- **[S6] 下游只读 checkout**, 完整 HEAD 1a7ab263cbf83d16f1d01b0478e8060a2837e603，等级 A（该 checkout 的实现事实）；实际读取 PlaybackConfigIdentity.java、PlaybackIdentityResolver.java、PlaybackDeleteTombstoneStore.java 和 StableInterfaceIdentityAcceptanceTest.java:14–58（addressChangesKeepTheExistingConfigIdentity、failoverAndRemoteUpdatesStayInsideOneInterface、migration/backup test）。支持在本 Android adapter 中借鉴 stable ID、地址别名与行身份保留，并说明 resolver 还涉及下游自己的接口/服务器配置契约；该仓库只读，不可把 server resolver 当作 WebDAV 能力或本任务移植要求。
- **[S7] PC 只读 checkout**, 完整 HEAD d552e764af9696fd2a8fa5b61782b0bb79b93d5c，等级 A（PC 当前实现事实）；实际读取 apps/desktop-flutter/lib/core/webdav_sync.dart（webhtv-pc-sync/versioned schema）、services/webdav_transport.dart（webhtv-pc-sync-v1.json、If-Match/If-None-Match 临时 PUT + MOVE）、docs/webdav-pc-sync.md、test/webdav_store_test.dart:36–69（Android/partial document 格式拒绝、source digest 隔离）、test/webdav_selection_test.dart:333–352（冲突后重读/重合并并保留未选模块内容）、test/webdav_transport_test.dart:110–122（拒绝 weak/wildcard/list/malformed ETag）及 :566–599（If-None-Match/If-Match 和临时 PUT/MOVE 请求头）。支持 PC 协议有独立 schema、合并/条件发布边界且不能假定 JSON 与 Android 兼容；测试使用 fake，不是实服基准。
- **[S8] Apache Iceberg**, 官方 TableOperations.java 与 TestGlueCatalogCommitFailure.java，revision ccb8bc435062171e64bc8b7e5f56e6aed9c5b934（apache-iceberg-1.10.1 peeled commit），等级 B（成熟项目实现先例）；实际读 TableOperations.commit 对 atomicity/base-current/unknown commit state 的接口要求，以及 testFailedCommitThrowsUnknownExceptionWhenStatusCheckFails、testSucceededCommitThrowsUnknownException 等 Glue commit-failure integration tests（unknown state 下断言 metadata files still exist）。支持“提交状态未知时保留文件，不做激进回收”与以当前 metadata 为快照根的原则；Iceberg 使用 catalog/object store，与 Android WebDAV 非同一存储协议，不能照搬其锁/事务能力。
- **[S9] Dremio, “Fine-Tuning Apache Iceberg Tables”**, <https://www.dremio.com/blog/compaction-in-apache-iceberg-fine-tuning-your-iceberg-tables-data-files>，无公开代码 revision，2026-12-10 读取原文，等级 C（供应商领域文章/示例）。实际读到 Flink 每分钟 checkpoint 说明及 1,440 × 1 MB 与 6 × 256 MB 示例表（约 2s/0.1s planning、1,440/6 GETs、15–30s/1–3s）；文字为 “Consider” 的 Iceberg 查询场景，未提供 Android/WebDAV 原始数据、可重复脚本或统计方法，因此不是可迁移基准。有限结论是资源文件数会影响该存储/查询工作负载；WebDAV 请求数/字节和 ZIP 重写代价应由 fake service 本地实测。
- **上游 PR/issue/revert/维护者讨论类：不适用。** 本任务没有指定外部候选 commit、PR 或拟 cherry-pick 改动；这是现有 Android 协议的本地格式设计，不把外部提案当作“上游方案”，故没有候选 PR/revert 审查结论。若实现阶段另提出上游候选，需按候选另行核查。

**性能与风险结论：**本轮没有找到可直接比较 Android WebDAV JSON-master+ZIP 与现有 Android 逐对象方案的可复现基准。Iceberg/Dremio 数据分析路径与 WebDAV 小设备加密/压缩、冲突重试、模块选择差异大；将 GET 次数换算成真实总耗时会误导。提交冲突或状态未知时清理过早可能造成已提交数据缺附件；未界定 reader deadline 时 grace 单独不是绝对保证；alias 过宽会误合 Config；整模块 ZIP 会在单条变更时放大带宽。这些限制由 CAS 回读、unknown-state 保留、严格 alias、只重打包变更模块和本地请求/字节测量处理，不以外部大数据表的数值作 Android 性能承诺。[S1–S9]

## 实施计划与固定接口（2026-12-10）

### 固定协议

- 只在新版本化明文/加密 namespace 工作；旧 Android namespace 和 PC/下游 schema 不读写、不迁移、不回收。新 master 使用 UTF-8 JSON、显式 version=1、generation 和按既有 canonical key/module 分组的 causal entries。每个 version 保留 UUID、clock、hash、size、mtime、file/deleted 与 inline/object 两种形式；沿用现有 8 KiB 单项、4 MiB inline 总量及 item/actor/staging 限额，拒绝未知版本、重复字段、非 canonical key 和超限输入。
- 大项按模块打包到不可变 ZIP；每个新 version 使用自身 version UUID 作为 ZIP entry，version.object 指向同一新 ZIP package UUID。每个 package 只装本次改变的模块记录；旧活动 package 在完整 causal state 不再引用之前保持不变，从而避免每次局部变化重打包全库/所有模块。明文与加密仍沿用独立 transport namespace 和既有对象认证/端到端加密；只在私有 staging 中流式读取 entry，校验 member 名、数量、单项/总解压上限、原内容长度/hash，禁止路径写出。
- CAS 顺序不变：读取强 ETag → 先条件创建不可变新 package → 加密/封装 JSON master → If-Match 发布 → 重读确认。每次 CAS 失败必须重读、重新按当前 causal state 构造版本/包引用；响应未知时只重读对账，绝不删除不确定 package。first publication 仍用原强条件创建。
- 仅针对新 namespace 中已知 package UUID 回收。发布 master 把被移出的 package 写入退休队列和 retire time；之后再次读取 master、确认不被引用、超过 30 分钟（大于引擎单次 20 分钟 run 上限）后才幂等删除单个资源，再用 CAS 清退休记录。旧 namespace/未知路径永不删；无 ETag/current master/删除结果不明确时保留。30 分钟不是暂停读者租约，若取包缺失须重读 master 并重新同步；不声称防护任意长暂停客户端。
- Config 跨设备 source 身份优先 stable UUID + config type；否则只接受同 type 下唯一、完整 URL 字符串精确别名；名称、host、DNS、server endpoint 不构成证明。多个匹配不合并，保持独立且报告冲突。别名只能累积。播放既有 URL-hash external identity 不变；仅同步来源标识携带稳定身份。
- History deletion intent 是独立 portable domain event，携带 stable source ID、scope、target/site、原 deletedAt；不含本地 cid。同一事件按 idempotent max-time 合并，导入 tombstones 后与 History upserts 在同一数据库事务内应用；仅 History 已选且捕获完整时应用。Master 保留已发布删除意图，即便本地 90 日墓碑回收也不会因较旧 History 重放而复活。

### 文件与执行拓扑

- Lead-core：app/src/main/java/com/fongmi/android/tv/webdav/ 内协议 JSON codec、ZIP bundle codec、transport namespace/package staging、WebDavEngine 发布/CAS/grace/retry、数据 adapter 的 stable source resolver 与 portable History intent 映射。
- 独立身份适配：bean/Config.java、db/AppDatabase.java、db/Migrations.java、mobile/leanback ConfigDialog.java、app/schemas/.../38.json 及 bean/db tests；身份与 aliases 为可供数据 codec 调用的本地字段，不改变 playback identity。
- History intent 模型/store 使用 playback/、bean/ 和迁移/测试；通过上述 data adapter 契约接入。只改本 Android 仓库任务 guard scope 内文件；初始 app/.cxx/ 既有未跟踪树保持不动。

### 失败优先验收

1. JSON schema/version、重复 key/未知版本/bounds 与 ZIP traversal、重复 member、压缩炸弹、缺项、篡改 hash 测试先红后绿。
2. first concurrent writers、强 ETag CAS 冲突重读、网络结果未知不删、package 完整读回/确认、退休 grace/仍引用不删与成功后清理；明文/加密及模块选择均覆盖。
3. stable ID 改地址、重复/歧义地址、DB 重建/备份、类型隔离；playback URL-hash 不变；首次同步 scoped deletion、较旧 History replay、90 日 pruning、未选/不完整 History 不应用远端 intents。
4. 跑相关 Robolectric/JUnit 回归与 mobileArm64_v8aDebug build；按实测记录请求计数、总上传/下载 bytes 与 zip 重写量，不进行真实 WebDAV/设备操作。
5. 任务提交前 lead 独立检查完整 diff；通过的定向证据记录在本文档。若兼容服务不支持强 ETag 条件写入/单资源 DELETE、ZIP 成本超限或协议风险不能消除，停在可回退状态，不宣称完成。

### 回退

新 namespace 可整体停用；旧 Android WebDAV 与本机数据不改，Room 新列向前兼容地保留，不下行降级/删除本地用户数据。任何无法安全合并或清理的 package 先留存，不以降低 CAS、身份唯一性、模块完整性或 tombstone 保留换取上线。

### Recovery anchor

- Objective/acceptance: complete Android-only v3 JSON-master + module ZIP sync, verified package upload and conditional publish, safe retirement after 30-minute grace/reference proof, stable Config identity, and portable append-only History deletion events; preserve encryption, module/incomplete-History safeguards, local settings/playback identity, v2 cloud data, and concurrent-write protections. Active task guard `C-WEBDAV-FULL`; branch `wt/silent1566-dev1`, baseline HEAD `6e966997160f2b81e6a31a8e930198a73946646d`; protected pre-existing path `app/.cxx/` (do not stage or modify).
- Scope/status: active in-scope edits cover Config identity and aliases, Room schema/migration 38 and History tombstone storage, WebDAV v3 JSON/ZIP codecs + transport/data adapter/engine/sync manager, tests, and this record. No commit/tag yet. No real credentials, WebDAV server, cloud, or device used.
- Evidence: focused WebDAV/data/identity integration passed 35 tests using `/var/tmp/webdav-v3-integration-final.log`, including event-only publication race protection, selected/complete History, resurrection/newer recreation, package retirement/grace/unconfirmed publication, identity, wrong-key/concurrency/download mapping. The final filtered regression reports contain 231 tests with failures=0 and errors=0.
- Build: `:app:assembleLeanbackArm64_v8aDebug` completed with BUILD SUCCESSFUL; artifact `app/build/outputs/apk/leanbackArm64_v8a/debug/app-leanback-arm64_v8a-debug.apk`. The combined invocation was corrected to run the filtered test task before the assemble task because Gradle rejects `--tests` on assemble.
- Lead acceptance: final scoped diff review and task-guard scope check passed; protected pre-existing `app/.cxx/` remains unmodified and unstaged. No real credentials, WebDAV server, cloud, or device used. Old Config backup compatibility fix remains separately approved only after this task closes. Rollback: disable the isolated v3 namespace; legacy v2 cloud data and local records remain.
- Next action: run one atomic task-guard commit and create its annotated local recovery tag; do not push.
