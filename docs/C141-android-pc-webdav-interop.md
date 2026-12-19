# C141：Android 与 PC WebDAV v2 互通

## Recovery anchor

### 2026-12-14 首次恢复单轮收敛（配置先行重建来源映射 + mpvConfig 隐式缺省目录）
- 现场日志（5555 `11:03:02` vs `11:03:54`）确认首次大量恢复时首轮报 **212 条警告**、52 秒后第二轮自动同步才变 0 警告：1 条为新装机缺少 `files/mpv` 目录触发的无条件 `mpvConfig: absent source; deletion inference disabled`，210 条为云端同时包含新 `Config` 与旧 `syncIdentity` 的 `History(205)/Keep(4)/Track(1)`（且本地 `source-aliases-v1.json` 全部 210 条均在云端存在同址 `localKey`），1 条为未确认汇总告警；另因批事务在首个未映射记录回滚而退化为逐条事务。
- 改动（基线 `cfe650c00`）：
  - `WebDavDataAdapter.apply` 在存在 `db/config/` 更新时分阶段提交：先按 `modifiedAt` 降序批量提交 `db/config/`（且禁止无别名覆盖已有非空 `syncIdentity`），随后在单事务内仅对本次成功应用的配置补齐 `activeBindings` 并重建 `source-aliases-v1.json`，再将剩余 `db/` 记录按 `modifiedAt` 降序分主记录/同 `localKey` 兄弟记录批量应用；同批次已通过关联 `localKey` 确认且载荷一致的兄弟记录以 O(1) `appliedLocalKeys` 确认，并在新建别名暴露便携式历史删除事件时阻止复活。
  - `WebDavApplyResult` 与 `WebDavSyncManager.Aggregate` 透传包内 `aliasesPrepared` 标记；`WebDavEngine.execute` 在单次 `run()` 内支持最多 1 次有界内部收敛（仅当非 `rebuild`、无冲突、存在新学习别名或别名引起未确认 DB 条目时触发，累加计数并继续保持单一在途态，不提前下发中间部分完成结果；真实失败如本地播放删除拦截仍直接保留告警），并顺带修复 `applyPortableHistoryDeletes` 使用不可变 `singletonList` 导致 `packageUploads` 清理抛 `UnsupportedOperationException` 的既有缺陷。
  - `WebDavFileAdapter.capture` 将不存在的内置 `files/mpv` 归入 `absentImplicitRoots("file/mpv")`（仍执行路径与可读性校验）：无 `file/mpv/` 基线的新装机不再误报告警，已同步过 `file/mpv/` 基线后目录消失仍严格保留 `mpvConfig: absent source; deletion inference disabled` 并禁用删除推断。
- 验证：先补 10 项 TDD 回归（含真实 Room 数据库、同址一致/分歧兄弟记录、同址双 Config、仅选历史、便携式历史删除不复活、真实拦截告警保留、以及 `files/mpv` 新装机无告警与建基线后消失必告警），修复前 8 项新行为红测与 1 项 Room 红测均按预期失败；最终代码上完整 WebDAV 套件 **27 类 394/394 零失败/错误/跳过**，Mobile ARM64 Debug Java 编译与 Leanback ARM64 Debug APK 构建通过；新 APK 通过 `adb push` + `pm install -r` 覆盖安装至 5555（保留用户数据，未清空本地/云端），冷启动后连续 2 轮手动同步均经历「正在同步…」→ 零警告完整成功（4.28s / 4.09s，含 UI 采集开销；注：5555 验证的是已收敛的真实环境，空库首次恢复收敛由上述含真实 Room 的自动化回归验证）。
- 下一步：原子提交并打本地恢复标签，不推送。

### 2026-12-14 手动同步值比较与实机验证（完成）
- 用户要求由代理操作 5555 独立验收，不再仅凭旧测试宣称修好。基线 `957d368a4`，工作区干净。实机断点确认点击未改设置的「保存并同步」仍调用 `WebDavSettings.save → WebDavSyncManager.cancel`；`Options` 没有 equals/hashCode，先前 `checked.equals(get())` 无变更保护实际一直为 false。
- 仅补不可变设置值对象的完整值比较（12 个字段）与对应直接保存回归。使用 `==` 的运行代际检查保持不变，真实修改、后台和隐私取消保护不调整。验收为冷启动进入设置、点击后保持在途文案、完整完成、连续两轮零告警；不清空本地或云端。
- 新增 `Options` 12 字段值比较/哈希一致性，以及实际对话框 `save()` 相同表单不取消测试。修复前 2 项失败，修复后设置、弹窗、Android 与 PC 同步管理器合计 114 项通过；Mobile ARM64 Java 和 Leanback ARM64 Debug APK 构建成功、已覆盖安装 5555。
- 5555 手动操作证据：连续两次点击的初始页面均为「正在同步…」，随后完整成功、v3/PC 均零上传零下载零警告；截图 `app/build/c141-jvm-tmp/manual-device/round{1,2}-{initial,completed}.png` 已安全裁剪，不含账户字段。日志时间 02:09:24.530 与 02:09:28.899；从点击到 UI 抓取完成分别 3.31 秒和 3.23 秒（包含截图/层级采集开销，不是纯网络耗时）。
- 冷启动脚本首次 UI 抓取发生在 Activity 尚未稳定时，未触发同步，视为环境未就绪；按钮挤出视口曾导致脚本误报超时，改为根据状态文字判定后通过。再次进程冷启动后两轮手动验证也通过，均显示「正在同步…」再到零警告完整成功。首次有 1 条记录上传，第二轮零记录变更，成功时间更新为 02:11:20 和 02:11:27；采集耗时 4.72 秒、3.28 秒。证据位于 `app/build/c141-jvm-tmp/manual-device-cold/`。
- 所有运行代际校验中的 `==/!=` 保持原样，真正设置变化和隐私/后台取消仍受原机制保护。首次无变更保护失败的真实原因是之前漏掉值比较，而不是通过隐藏 cancelled 文案修复。本轮没有清空日志、配置、数据库或云端。
- 下一步：提交本单元并创建 annotated recovery tag；不推送。

### 2026-12-13 跨设备来源身份兼容与实机验收

### 2026-12-14 弹窗状态机：在途同步不得被过期结果覆盖

### 2026-12-14 同步结果文案：区分「记录变更」与「文件对象传输」

- 用户截图质疑：显示「条目：已上传 0 条 · 已下载 0 条 · 已删除 0 条」却又「上传 1 次 · 下载 4 次」，读起来像什么都没同步到。
- 日志证据（5555）：`2026-12-14 00:12:21 v3Ok=true v3Up=0 v3Down=0 v3Del=0 v3Warnings=0 pcOk=true`，本机 `History` 287 条。该轮**确实没有记录变更**；传输次数是文件对象（打包上传、校验回读、已同步内容重取），不是记录条数。数据未丢失，问题在文案。
- 修复：新增 `webdav_result_none`，记录变更 0/0/0 时显示「本次无需变更，本机与云端已一致」而不是三个 0；`webdav_result_transfers` 改称「文件对象传输 …（含校验回读）」。记录行非零文案保持不变，避免无谓改动。
- 验证：新增 2 项回归（零变更必须用新文案、非零仍显示精确计数），修复前红；全量 WebDAV 381 项通过，Mobile ARM64 Java 编译与 Leanback APK 打包通过；APK 覆盖安装 5555 成功，并用 aapt2 核对 APK 内 `zh-rCN` 实际打包为新文案。实机 UI 未成功导航到该对话框，页面文案确认由用户后续进行。

- 用户截图显示：点击同步后仍停在旧文案「已请求取消同步」+「步骤：WebDAV 操作」+ 未确认计数。对应 `webdav_never`(lastSuccess) 与 `render()` 画出的 cancelled 结果，不是当前同步的真实结果。
- 根因（代码证据）：`render()` 无条件覆盖状态；挂起完成的回调可在新同步启动后才送达；`onResume()` 只刷新历史同步开关，不同步在途文案。
- 修复：`render()` 在 `isRunning()` 时保持「正在同步…」；`onResume()` 在在途时恢复（本对话框发起→正在同步，其它→已有同步正在运行）；后台完成观察者忽略 cancelled/busy 这类无变化结果。
- 验证：新增 3 项回归（在途时 render 不得画 cancelled / onResume 恢复在途文案 / 后台 cancelled 完成不得覆盖上次结果），修复前 3 项均失败（61 项通过），修复后全绿；全量 WebDAV 套件、Mobile ARM64 Java 编译、Leanback APK 打包通过。
- 说明：本轮未安装实机验证，安装与实机确认在文案修复单元一并完成。
- 用户已明确选择继续完整兼容。基线 `24000c90d`。方案：对已验证远端载荷，只在唯一完整地址/显式地址别名匹配时学习旧键→本地键的投影；保留本地 Config UUID/cid。映射保存在当前 WebDAV namespace 的私有 sidecar，绑定数据库 generation；不改变云端格式或 Room schema。
- 在引擎下载校验后、发布和应用前学习映射；若有新映射则重新抓取快照并重新规划，防止旧远端进度覆盖已存在的较新本地进度。每次 capture 与写后确认均产生相同投影，跨进程可复用。映射只是可重新推导的关系，不代表数据已写入。
- 对当前确实不存在的远端 Config tombstone，只确认该键已不存在，不按地址误删另一个身份的本地 Config。仍有实际引用的同身份配置继续受原保护。
- 比较：直接覆盖 UUID 会引发其他记录重键；同址复制 Config 会破坏 PC 唯一来源匹配；仅放宽写后比较仍无法通过引擎最终确认。投影选择复用旧数据协议和事务验证，代价是私有映射文件及一次重规划。
- 验收：同址异身份、不误并同 host 不同 URL/多义源；真实 Room 写后验证；连续同步无重复写；重启/数据库更换/取消安全；旧配置墓碑不误删；历史本地删除不复活。回滚可还原代码，sidecar 不改变业务数据库，不主动删除云端对象。
- 审查补充：映射旧身份删除只退休投影，原生历史继续保留；配置 tombstone 若确实命中仍被引用的原生配置，则把保留关系作为观察删除后的新本地操作发布，使用完整已观察前沿时钟，不能只沿旧基线造并发版本。等价历史在同批次已通过关联键成功写入，且 payload/来源绑定均相同，才可把兄弟投影确认为同一次应用。
- 验证：完整 WebDAV 单元测试 375 项全部通过（含真实 Room 重开、较新远端进度、旧身份删除隔离和引用配置因果收敛），Mobile ARM64 Debug Java 编译与 Leanback ARM64 Debug APK 打包通过。
- 5555 实机验收（不清空本地/云端数据）：首轮收敛警告从 213 降至 2（应用 71 条，配置数 66、历史 287，生成私有映射文件）；随后于 23:18:52（v3Ok=true, v3Up=1, v3Down=0, v3Warnings=0, pcOk=true）和 23:19:52（v3Ok=true, v3Up=0, v3Down=0, v3Warnings=0, pcOk=true）连续两轮零警告收敛。

### 2026-12-13 运行现场证据与窄范围性能修复

- 基线 `a9d601215`，工作区干净。5555 同步线程通过 JDB 采样，栈为 `String.format → WebDavDataCodec.digest → sourceBinding → captureOneItem → applyOne`。先前“213 条全是配置”和“秒级恢复”的说法无测量支撑，不作为本轮依据。
- 在写后确认失败断点提取字段相等性（不记录值）：远端与本地来源的 `url/type/syncAddressAliasesJson` 相同，`syncIdentity` 不同，读回 `after=null`。同址异身份不能静默确认；保留事务回滚与引用保护。此兼容缺陷尚未修复，不将性能修复宣称为完整同步成功。
- 选择最窄改动：复用 `WebDavJournal.hex`，维持 SHA-256 键逐字一致；History 在构建来源和负载之前按可移植 key/本地 cid 后缀预筛选，仍检查候选歧义。无新协议、网络、删除规则或持久字段。此为既有算法等价替换，沿用项目内成熟 hex 实现；未涉及新依赖/原生或外部上游研究。
- 新增同址异身份保护用例（证明失败，不降低门槛），300 条历史目标更新隔离用例，跨语言十六进制兼容用例。优化前 26 项通过，固定规模目标更新 0.147 秒；实机完整同步和网络耗时需独立验证。
- 验证：5 个定向测试类合计 131 项通过，Mobile ARM64 Debug Java 编译与 Leanback ARM64 Debug APK 打包通过；固定 300 条用例由 0.147 秒降为 0.045 秒（非设备端到端耗时）。5555 覆盖安装成功。
- 设备观测：旧版无调试器时 21:26:19.699 第一条 apply_pending 至 21:26:54.428 结果，区间 34.729 秒；新版 21:56:18.883 至 21:56:26.416 为 7.533 秒。两轮均 213 条警告，PC 成功；新轮有 1 条应用，故不是严格相同负载、也不是总同步耗时对比。不得宣称全部修复或固定秒级。
- 首次 tail 计时误读历史回放，0.2 秒测量作废。只读子任务因宿主 bootstrap protocol mismatch 无法执行，未参与代码修改；主线程独立取得全部证据。
- 下一步：将跨设备同址异身份兼容作为单独完整单元处理，禁止强制覆盖身份、清空基线或把未应用数据报告为成功。

### 2026-12-13 Android 端同剧历史聚合

- 经用户确认执行第一阶段，基线 `793600208c13357445004c67886d8e98a13eb797`。仅改 Android 端 PC 读写和展示，保持 v2 键、v3 字段、原始行与删除事件边界。
- 2026-12-13 查阅本地 `WebDavPcSyncCodec.historyKey`、`WebDavPcDataAdapter.applyHistory`、`HistoryDisplayPolicy.project` 和相应测试（直接证据）。PC v2 已带可选年份、类型和 ID，Android 投影遗漏这些列。参考 [TMDB 分集接口](https://developer.themoviedb.org/reference/tv-episode-details) 的剧、季、集层次，PC 资料沿用 §2。此次修正本地投影，未升级第三方组件，外部合并、性能论文和 ABI 评估不适用。
- 保持现状会留下重复卡，改协议或按名称覆盖会影响旧端与分集进度。选择 PC 专用列与展示聚合，先用可靠的 TMDB 身份，缺失时要求同配置、站点、完整片名、海报和单集证据，排除歧义。保留最新整行，弱匹配不扩大删除。关闭聚合恢复独立展示。
- 验收覆盖新建、跨集、重复同步、旧数据、换集续播和删除范围。无迁移或新网络访问，回滚可还原本次提交。
- 已实现 PC 专用列读写和旧记录展示聚合。相同配置、站源、片名与海报的剧集需至少一条明确季号，季号、年份或 ID 冲突则保留。弱匹配仅选择最新原始行，手动删除后旧行可重新显示。
- 修复前实测卡片为 2 张，年份为空。首次联合回归 466 项因临时盘不足等失败 43 项。Robolectric 使用 conscryptMode=OFF 和工作盘临时目录，失败类复跑 173 项剩代理接口问题，恢复原接口后最终 12 类 166 项全部通过，Mobile ARM64 Debug Java 编译通过。未使用用户真实 WebDAV 数据，未部署设备。

### 原互通任务记录

- **状态**：指定设备和代码审查均通过；346 项最终回归通过。原 guard active，正在执行本地提交/tag；未推送。
- **目标**：在不升级现有 PC 客户端的前提下，Android 通过同一 WebDAV 目录与 PC v2 共享可验证的观看历史/续播、可移植订阅地址和点播收藏。
- **基线**：Android `dev1@663c801d56e60258bab24cdf441d55645125f94c`；PC `dev1@35e6de6db9e4dd000b044ed11084c9f65e653deb`。Android 工作区已有 MPV 测试改动、`.scratch-goal/`、`ProxyChunkedResponsePolicy.java` 和对应测试，均为保护项。
- **下一步**：文档闭合 guard 已 active；写入功能提交/tag 收据后运行 guard finish 建立独立文档闭合提交，不推送。

## 1. 已确认的用户决策

- PC 端本轮不升级；Android 适配当前 PC `webhtv-pc-sync` version 2。
- 首版共享：观看历史/续播、可移植订阅地址、点播收藏。
- PC 共享默认关闭；Android 原有 v3 同步继续保留。
- Android 加密 v3 模式不向 PC 明文文件写入；不把加密关闭作为隐式降级。
- 不使用 Android 的破坏性 `Backup.restore` 作为跨端导入器。

## 2. 事实与证据

| 事实 | 证据与影响 |
| --- | --- |
| PC 文件是 `webhtv-pc-sync-v1.json`，内部 `format=webhtv-pc-sync`，支持 version 1/2；version 2 才有 subscriptions/preferences。 | PC `apps/desktop-flutter/lib/core/webdav_sync.dart:13-14,396-510`，`apps/desktop-flutter/lib/services/webdav_transport.dart:152,234-239`。Android 必须严格写已知字段，不能把 v3 master 放进 PC 文件。 |
| PC 历史键由 `sourceDigest/siteKey/vodId/flag/episodeId` 组成，位置、时长、更新时间均为毫秒；播放地址只写 SHA-256 摘要。 | PC `apps/desktop-flutter/lib/core/webdav_sync.dart:232-258,580-662`。PC 不能凭摘要还原 Android 的原始 episode URL；Android 只能在本地有精确 URL 摘要或唯一可验证 TMDB 映射时应用。 |
| PC 来源摘要为 `SHA-256(UTF-8(trim(LocalSourceKey.of(url))))`；普通来源为 `local|<去空白、去尾斜杠的 origin>`，不额外小写化。 | PC `apps/desktop-flutter/lib/core/source_key.dart:35-74`，`webdav_sync.dart:232-235`。Android 必须逐字节复刻，不能使用 Android v3 的 UUID `syncIdentity` 替代。 |
| PC 订阅只接受安全 HTTP(S) URL、名称和更新时间；不传账号、敏感查询、私网/桥接地址；接收后不自动切换或下载。 | PC `webdav_sync.dart:59-139`，`services/webdav_sync_service.dart:105-137,315-342`。Android 只投影可移植点播来源。 |
| PC 收藏键为 `(kind, siteKey, targetId)`，没有 Android `cid`；PC 当前只承诺点播收藏的全局身份。 | PC `webdav_sync.dart:260-265,671-711`；Android `Keep` 的 `type=0/siteKey/vodId` 在 `Keep.java:27-147`。直播收藏不跨端猜测。 |
| PC 使用更新时间裁决、同时间稳定指纹和历史/收藏墓碑；订阅没有删除墓碑。整份 PC 文件用强 ETag/CAS 和 412 重读合并。 | PC `webdav_sync.dart:837-1047,1164-1202`，`services/webdav_transport.dart:434-531`。Android bridge 必须有独立 journal、未选类别原样保留和重复同步零写入。 |
| Android v3 已有模块适配、强 ETag、ZIP/inline、History 删除事件和完整身份保护，但其 master 只接受 `all/site/item` history scope。 | Android `WebDavEngine.java:430-458`、`WebDavJsonMaster.java:90-94`、`WebDavDataAdapter.java:293-354`。不能把 PC 文档当 v3 master，也不能把 PC season 删除扩大成 item/all。 |

外部依据：IETF RFC 4918（2007，访问 2026-12-12，规范等级 A）确认条件请求/ETag 用于避免未观察写入覆盖；CouchDB 官方冲突文档（访问 2026-12-12，等级 B）确认确定性 winner 不等于删除其他并发叶子。两者支持保留 PC 的 CAS、墓碑和确定性裁决，但不授权改变 PC 字段语义。

## 3. 方案比较与决定

### 3.1 不变更（否决）
Android 继续只写 `dottyback-plain-v3`/`dottyback-encrypted-v3`，PC 继续写自己的文件。风险最低，但无法实现用户要求的跨端历史、订阅和收藏共享。

### 3.2 两端升级共同新协议（否决）
可以加入稳定来源、原始分集身份和更完整删除范围，但需要发布 PC 改版，违反“现有 PC 不升级”；还会扩大桌面端回归、迁移和发布范围。

### 3.3 Android-only 双格式 bridge（采用）
Android 在同一 WebDAV endpoint 下独立读写 PC `webhtv-pc-sync-v1.json`，保留 v3 文件和 journal。PC bridge 使用独立 transport/document codec/journal/data adapter，不能复用 v3 的加密 master 或破坏性 Backup restore。

采用理由：满足已确认的兼容目标，回滚为关闭 bridge；不修改 PC，不覆盖 Android 既有数据；PC 无法表示的记录可以安全跳过而不是猜测或删除。代价是 Android→PC/PC→Android 的历史完整续播受 PC 摘要契约限制，订阅删除不传播，Android 私有模块不进入 PC 文件。

## 4. 推荐架构与数据流

### 4.1 文件与生命周期

1. 现有 `WebDavSyncManager` 读取设置后，先按现有路径执行 Android v3；若 `pcSharing` 开启且 `encrypted=false`，再执行独立 `WebDavPcSyncManager`。两个结果分开统计、分开诊断；一方失败不回滚另一方。
2. `WebDavPcTransport` 只访问 PC 默认文件名 `webhtv-pc-sync-v1.json` 及其随机临时对象；沿用不跟随重定向、强 ETag、`If-Match`、首次 `If-None-Match:*` + GET 校验 + `MOVE Overwrite:F`。
3. `WebDavPcJournal` 使用按 endpoint/账号/profile 隔离的本地文件，保存上次 PC 文档、history/favorite/subscription 指纹、已观察墓碑和映射状态。它不能读取或改写 `WebDavJournal`。
4. PC 文件缺失时只以当前可导出的本地内容创建 version 2 文档；PC 文件格式、根字段、类别字段错误时拒绝本轮，不以空文档覆盖远端。

### 4.2 历史/续播映射

- 导出候选：Android `History` 必须能关联到唯一合法 `Config`；生成 PC `sourceDigest/siteKey/vodId/flag/episodeId`，`episodeId` 只写 `SHA-256(原 episodeUrl)` 或已是 64 位小写摘要的规范形式；`position/duration/create/update` 使用毫秒，不传原始 URL、cookie、请求头、token 或签名地址。
- 导入匹配优先级：同 `sourceDigest` 的唯一本地 Config → 同 `siteKey/vodId/flag` 的本地 History → episode URL 摘要精确相等；若无精确摘要，只有唯一且有明确 TMDB season/episode 证据时才允许映射。多个候选、来源不明、仅同名记录均跳过并保留远端。
- 应用导入记录时只更新本地已有可播放身份，保留 Android 本地 `cid`、原始 `episodeUrl`、播放内核、速度、画面比例等本地字段；不得把 PC 摘要伪装成播放地址。
- 导出/导入删除只处理 PC `historyTombstones` 能精确对应的历史身份；不把缺项、未选类别、部分捕获或 `season` scope 当成删除。

### 4.3 订阅地址映射

- 只处理 Android `Config` 中能证明为可移植点播 HTTP(S) 来源的 URL；按 PC 的安全 URL 检查拒绝内嵌凭据、敏感查询、私网、桥接来源和不可移植地址。
- Android→PC 写 `{url,name,updatedAt}`；PC→Android 创建未激活、无缓存的候选 Config，若相同规范来源已有条目则只更新名称/可移植元数据。
- 不自动切换当前源、不触发下载、不同步脚本/缓存/认证信息；PC 侧没有订阅墓碑，因此本地移除不传播删除。

### 4.4 点播收藏映射

- Android `Keep.type=0` 映射为 PC `kind=vod, siteKey, targetId=vodId`；只在 `(siteKey,vodId)` 与本地配置来源唯一时导入。
- `type=1` 直播收藏、缺站点/作品身份、多个 Android `cid` 竞争同一 PC key 的记录跳过；不把 `cid` 写入 PC 字段。
- 收藏使用 PC 更新时间/指纹和墓碑；Android 本地 journal 为没有独立更新时间的 Keep 记录保存捕获指纹，首次观察不产生删除。

### 4.5 UI 和安全边界

- 现有 WebDAV 对话框增加“PC 共享”总开关及历史、订阅、点播收藏三个子选项，默认关闭；取消勾选不是删除远端数据。
- `encrypted=true` 时 PC 共享控件禁用并说明 PC 文件不是端到端加密；不能自动切换明文或复制口令。
- 结果显示成功/跳过/未映射/冲突/删除计数和阶段错误，不显示原始 URL、凭据、签名地址或完整 PC 负载。

## 5. 实施边界

预计新增或修改的 Android 路径（实现阶段再冻结精确列表）：

- `app/src/main/java/com/fongmi/android/tv/webdav/WebDavPc*`：PC v2 codec、模型、transport、journal、engine 和 Android data adapter；
- `WebDavSyncManager.java`、`WebDavSettings.java`、`WebDavSyncDialog.java` 及中英文 WebDAV 文案：bridge 开关、选项和独立结果；
- `app/src/test/java/com/fongmi/android/tv/webdav/WebDavPc*Test.java` 与固定 PC v1/v2 fixture：协议、映射、CAS、删除和不泄露断言；
- 不修改 PC 仓库，不修改 Android v3 master/ZIP 协议，不修改已有 Android 加密语义，不改变其它 WebDAV 模块默认行为。

## 6. 测试与验收

### 6.1 JVM/fixture

1. 先写失败测试，证明 Android 当前不能读取 PC v2，再实现 codec 后转绿。
2. 用来自 PC HEAD 的固定 JSON fixture 验证：version 1/2、未知字段、凭据字段、URL 安全规则、sourceDigest/base64url 历史 key、毫秒字段、PC 收藏和订阅。
3. 反向 fixture 验证 Android 导出的 JSON 可被 PC 当前 Dart codec 解码；不修改 PC 源码。
4. 覆盖同时间稳定裁决、墓碑优先、412 重读合并、未选类别保留、空设备不产生删除、重复同步零写入和 journal 崩溃恢复。

### 6.2 真实跨端

- 使用隔离 WebDAV 服务和当前 PC `35e6de6db9e4dd000b044ed11084c9f65e653deb`，不使用用户现有文件或凭据。
- Android 模拟器 `192.168.50.3:5561` 用两个不同 package/UID：分别配置不同本地 Config ID，验证 Android→PC、PC→Android、两个端并发历史、可映射订阅、点播收藏、墓碑和重复同步。
- 断言 PC 旧客户端可打开 Android 写入的 version 2；未映射历史、直播收藏、不可移植订阅不会被删除或伪造。
- 记录 APK/PC commit、WebDAV 请求摘要、文档 SHA-256/ETag、应用回调和清理结果；测试结束卸载临时包、移除 reverse、关闭隔离服务。

### 6.3 不承诺

本阶段不承诺：只凭摘要直接从 PC 历史启动播放；Android/PC 的所有 `cid` 自动合并；直播收藏互通；订阅删除传播；season 删除跨格式往返；Android 加密 v3 与 PC 明文文件端到端兼容；真实第三方 WebDAV 服务的所有非标准行为。

## 7. 回滚与交付

- 代码回滚：使用任务提交的 `git revert`，不使用 broad reset；远端 PC 文件不删除。
- 行为回滚：关闭 PC 共享即可停止访问 `webhtv-pc-sync-v1.json`，Android v3 继续工作。
- 提交前 Lead 必须独立检查完整 diff、受保护脏路径、PC 文件兼容性和 5561 真实双向证据；完成后由 task guard 创建一个原子提交和 annotated recovery tag，不推送。

## 8. 设计确认记录

- 用户选择“现有 PC 不升级”。
- 用户选择“历史/续播 + 订阅地址 + 点播收藏”。
- 用户确认采用“Android-only PC v2 bridge，默认关闭 PC 共享，加密模式不写 PC 明文文件”。
- 用户随后明确要求开始实现。

## 9. 实施计划

> 依据仓库规则，本节与设计、实施、验证、回滚持续写在本任务唯一记录中，不另建同任务的 plans 文档。每个任务先写失败测试，再实现最小代码；所有 Android 代码、测试和资源均保持在本任务 guard 范围内。

### 全局约束

- PC 仓库固定为 `35e6de6db9e4dd000b044ed11084c9f65e653deb`；不修改 PC 源码、锁文件、配置或用户数据。
- Android v3 的 `dottyback-plain-v3` / `dottyback-encrypted-v3`、现有 journal、ZIP/inline、模块默认选择和加密语义不改变。
- PC bridge 默认关闭；`encrypted=true` 时不读取、不写入 `webhtv-pc-sync-v1.json`，不自动降级明文。
- 共享类别只有历史/续播、可移植订阅、点播收藏；直播收藏、Android 私有模块、来源不明记录和不安全 URL 必须跳过而非猜测。
- PC JSON 只接受并写入当前已知根字段：`format`、`version`、`history`、`favorites`、`historyTombstones`、`favoriteTombstones`、`subscriptions`、`preferences`；不向 version 2 增加 Android 字段。
- 每个 Gradle 进程串行；Android 单测使用 `bash ./gradlew :app:testLeanbackArm64_v8aDebugUnitTest --tests ...`；真实设备仅使用 `192.168.50.3:5561` 的临时包、隔离 WebDAV 和合成数据。
- task guard 保护的预存 dirty 路径（MPV 测试、`.scratch-goal/`、Proxy 文件及其测试）不可编辑、暂存或提交；不推送。

### Task 1：PC v2 模型、JSON codec 和固定 fixture

**Files:**
- Create: `app/src/main/java/com/fongmi/android/tv/webdav/WebDavPcSyncSelection.java`
- Create: `app/src/main/java/com/fongmi/android/tv/webdav/WebDavPcSyncDocument.java`
- Create: `app/src/main/java/com/fongmi/android/tv/webdav/WebDavPcSyncCodec.java`
- Create: `app/src/test/java/com/fongmi/android/tv/webdav/WebDavPcSyncCodecTest.java`
- Create: `app/src/test/resources/com/fongmi/android/tv/webdav/webhtv-pc-sync-v2.json`

**Interfaces:**
- `WebDavPcSyncSelection(boolean history, boolean favorites, boolean subscriptions)` exposes `any()` and immutable fields.
- `WebDavPcSyncDocument` exposes immutable maps `history`, `favorites`, `historyTombstones`, `favoriteTombstones`, `subscriptions`, nullable `preferences`, and `empty()`. Nested immutable records are `HistoryItem(sourceDigest,siteKey,vodId,vodName,vodPic,flag,episodeName,episodeId,positionMs,durationMs,updatedAt,completed,vodYear,tmdbId,mediaType)`, `FavoriteItem(kind,siteKey,targetId,title,subtitle,vodPic,updatedAt)`, and `SubscriptionItem(url,name,updatedAt)`.
- `WebDavPcSyncCodec.decode(byte[])` rejects non-object roots, non-PC format, version other than 1/2, unknown fields, credential fields, invalid digest/URL/number types, and missing required v2 containers; `encode(WebDavPcSyncDocument)` emits deterministic UTF-8 JSON with sorted keys.
- `sourceDigest(String url)` computes SHA-256 of UTF-8 `local|` plus trimmed URL with trailing slash removed; `episodeDigest(String)` returns empty for empty input, lowercases a 64-hex digest, otherwise SHA-256 hex; `historyKey(...)` and `favoriteKey(...)` use padded URL-safe base64 parts joined by `::` exactly as Dart `base64Url.encode`.

- [x] **Step 1: Write red codec tests.** Load the PC fixture and assert version 2 fields, one history item, one point-movie favorite, one safe subscription, millisecond values, exact source/episode digests, and the padded key. Accept v1 without v2 containers. Add negative tests for an unknown root field, `username/password`, weak digest, negative timestamp, unsafe subscription URL, and object-shaped range deletes. Preserve but do not interpret opaque tombstone keys.
- [x] **Step 2: Run the focused test and record RED.** Run `bash ./gradlew :app:testLeanbackArm64_v8aDebugUnitTest --tests 'com.fongmi.android.tv.webdav.WebDavPcSyncCodecTest'`; it must fail because the new codec types do not exist, not because the fixture is malformed.
- [x] **Step 3: Implement only immutable models and codec.** Use the existing Gson dependency, sort keys, use `Base64.getUrlEncoder().encodeToString`, and never retain raw episode URLs in a PC item.
- [x] **Step 4: Run GREEN.** Require zero failures/errors/skips and a stable normalized round trip.

### Task 2：PC transport、journal、确定性合并和 engine

**Files:**
- Create: `app/src/main/java/com/fongmi/android/tv/webdav/WebDavPcTransport.java`
- Create: `app/src/main/java/com/fongmi/android/tv/webdav/WebDavPcJournal.java`
- Create: `app/src/main/java/com/fongmi/android/tv/webdav/WebDavPcRunResult.java`
- Create: `app/src/main/java/com/fongmi/android/tv/webdav/WebDavPcEngine.java`
- Create: `app/src/test/java/com/fongmi/android/tv/webdav/WebDavPcMergeTest.java`
- Create: `app/src/test/java/com/fongmi/android/tv/webdav/WebDavPcTransportTest.java`

**Interfaces:**
- `WebDavPcTransport` mirrors the existing redirect-disabled OkHttp policy and exposes `Fetched fetch(Check)` and `boolean publish(byte[],String,Check)` for `webhtv-pc-sync-v1.json`; missing document is `(null,null)`; existing documents require strong ETag; first creation uses temporary `If-None-Match:*`, GET verification, then `MOVE` with `Overwrite:F`.
- `WebDavPcJournal.load(File)/save(File)` stores the last accepted document, category fingerprints, observed tombstones and generation; it never reads `WebDavJournal` and never treats an initial empty local snapshot as deletion.
- `WebDavPcEngine(WebDavPcTransport,WebDavPcJournal,WebDavPcDataAdapter,File)` exposes `WebDavPcRunResult run(WebDavPcSyncSelection)`; result fields are `success, uploaded, downloaded, deleted, skipped, warnings, conflicts, countsConfirmed`.
- Merge uses `updatedAt` descending then exact PC fingerprint; a history/favorite tombstone at `updatedAt >= item.updatedAt` wins; subscriptions have no tombstone; unselected categories copy newest remote maps unchanged. A 412 re-fetches/re-merges within the existing bounded retry policy and never clears the remote document.

- [x] **Step 1: Write red merge/transport tests.** Use MockWebServer for strong ETag, temporary creation, stale `If-Match` 412, `MOVE Overwrite:F`, and no redirect. Add equal-time winner, tombstone precedence, unknown remote retention, unselected-category retention, empty-local no-delete, and journal restart tests.
- [x] **Step 2: Run both focused tests RED.** Failures must identify missing engine/transport behavior, not fixture setup.
- [x] **Step 3: Implement transport and journal.** Reuse endpoint validation and cancellation shape, append only the PC filename, and atomically replace the local journal.
- [x] **Step 4: Implement engine/result accounting.** Capture local changes against the journal, merge with the latest remote, conditionally publish if changed, confirm the remote revision, then apply selected categories and commit only verified local results, and retain skipped items without converting them to deletions.
- [x] **Step 5: Run both suites GREEN and inspect requests.** Require zero failures/errors/skips and assert no request body contains credentials or an unhashed episode URL.

### Task 3：Android 历史、订阅和点播收藏 adapter

**Files:**
- Create: `app/src/main/java/com/fongmi/android/tv/webdav/WebDavPcDataAdapter.java`
- Create: `app/src/test/java/com/fongmi/android/tv/webdav/WebDavPcDataAdapterTest.java`

**Interfaces:**
- `WebDavPcDataAdapter(WebDavDataStore store)` exposes `capture(WebDavPcSyncSelection,WebDavPcJournal)` and `apply(WebDavPcSyncDocument,WebDavPcSyncSelection,WebDavPcJournal,Runnable guard)`; production uses `new WebDavDataAndroidStore()`.
- Capture history only when one `History.cid` resolves to one safe type-0 `Config`; map `key` parts to `siteKey/vodId`, `vodFlag` to `flag`, `vodRemarks` to `episodeName`, `episodeUrl` to the digest, and `position/duration/createTime` to PC milliseconds. Optional TMDB fields may be copied, but the URL never is.
- Capture `Keep.type==0` only as `kind=vod,siteKey,targetId=vodId`; reject live type, empty identity, ambiguous source and unsafe subscription URL. Capture subscriptions from unique type-0 configs as URL/name/positive timestamp; never include config JSON, scripts, cache, auth or credentials.
- Apply history only to an exact local source/history or one unique TMDB season/episode mapping; retain local cid/URL/player/speed/scale and update only progress/duration/episode name/createTime. Apply PC favorites only to unique `(siteKey,vodId)` point-movie rows. Apply subscriptions as an inactive, empty-cache type-0 Config candidate; never activate/download/delete it.
- Record first-observed local fingerprints in the PC journal; skip ambiguous/unmapped records and preserve them remotely. Convert only exact PC history tombstones; reject `season` scope and never infer deletion from absence.

- [x] **Step 1: Write red adapter tests with fake `WebDavDataStore`.** Cover source/episode digest mapping, millisecond preservation, live-favorite skip, duplicate-source skip, unsafe-subscription skip, exact history apply preserving URL/cid, unmatched-history retention, inactive subscription creation, and tombstone scope filtering.
- [x] **Step 2: Run adapter tests RED.** Confirm failures are missing adapter behavior, not fake-store setup.
- [x] **Step 3: Implement capture/apply with transaction and guard checks.** Do not call `Backup.restore`, delete complete tables, or write a PC digest as an Android episode URL.
- [x] **Step 4: Run GREEN and inspect serialized output.** Assert no raw URL token, cookie, header, password, script or Android cid appears in PC JSON.

### Task 4：Settings、manager 生命周期、dialog 和诊断

**Files:**
- Modify: `app/src/main/java/com/fongmi/android/tv/webdav/WebDavSettings.java`
- Modify: `app/src/main/java/com/fongmi/android/tv/webdav/WebDavSyncManager.java`
- Modify: `app/src/main/java/com/fongmi/android/tv/ui/dialog/WebDavSyncDialog.java`
- Modify: `app/src/main/res/layout/dialog_webdav_sync.xml`
- Modify: `app/src/main/res/values/webdav.xml`
- Modify: `app/src/main/res/values-zh-rCN/webdav.xml`
- Create: `app/src/test/java/com/fongmi/android/tv/webdav/WebDavPcSyncManagerTest.java`

**Interfaces:**
- Extend `WebDavSettings.Options` with `pcSharing, pcHistory, pcSubscriptions, pcFavorites`; encode in credential-store version 3, read version 2 with all false, and keep old constructors source-compatible by delegating false values.
- `WebDavSyncManager` constructs a separate PC engine only when `pcSharing && !encrypted`; it runs in the existing guarded executor, returns `WebDavPcRunResult` attached to the existing callback without changing old constructor call sites, and never marks v3 success from a PC-only result.
- The dialog adds `pcSharing, pcHistory, pcSubscriptions, pcFavorites` checkboxes default false; children are disabled unless parent is checked, and all four are disabled with an explanation when encryption is checked. Changing PC selection invalidates only the PC journal namespace.
- Status reports PC success/skip/conflict counts with safe reasons; it never prints URLs, credentials, signatures or the full PC document. Existing v3 text is unchanged when PC sharing is off.

- [x] **Step 1: Write red settings/manager tests.** Verify version-2 settings decode defaults false, version-3 round trip, encrypted mode suppresses PC transport construction, disabled parent causes zero PC calls, selected PC failure does not erase v3 success, and v3-only behavior is unchanged.
- [x] **Step 2: Run manager tests RED.** The failure must be a missing PC option/lifecycle contract, not resource compilation.
- [x] **Step 3: Implement serialization and manager seam.** Preserve selection epoch, cancellation, foreground/Incognito guards and callback timing; keep PC journal/transport independent.
- [x] **Step 4: Add UI controls and localized strings.** Use existing checkbox focus/background conventions, keep the dialog scrollable, and explicitly warn that PC v2 is not end-to-end encrypted.
- [x] **Step 5: Run manager tests and resource compilation GREEN.** Run `bash ./gradlew :app:testLeanbackArm64_v8aDebugUnitTest --tests 'com.fongmi.android.tv.webdav.WebDavPcSyncManagerTest'` and inspect Mobile/Leanback resource merge output.

### Task 5：跨端 fixture、5561 和 PC acceptance

**Files:**
- Modify: `docs/C141-android-pc-webdav-interop.md`
- Modify: `docs/upstream-player-dependency-merge-assessment-2026-08-20.md`
- No PC source files are changed.

- [x] **Step 1: Run the full Android WebDAV suites.** Run `bash ./gradlew :app:testLeanbackArm64_v8aDebugUnitTest --tests 'com.fongmi.android.tv.webdav.*'` once after the final relevant edit; retain counts and classify environment-only failures.
- [x] **Step 2: Run the PC codec against the Android fixture.** In `/home/maple/orca/webhtv-pc`, use `/home/maple/orca/webhtv-pc/.tools/flutter/bin/dart` and existing PC WebDAV tests or a temporary read-only Dart harness against the copied Android `webhtv-pc-sync-v1.json`; assert version 2 decode, maps, and no unknown fields. Do not modify the PC checkout.
- [x] **Step 3: Use an isolated WebDAV directory and two temporary Android package IDs on 5561.** Install only test APKs from the current HEAD, set different local Config IDs, and execute Android→PC, PC→Android, concurrent history, subscription candidate, point-movie favorite, tombstone and repeated zero-write scenarios. Capture callbacks, request/status/ETag summaries and final SHA-256.
- [x] **Step 4: Inspect the current PC client without changing its data.** Launch it only against the isolated directory or decode the file through its Dart codec; verify it accepts Android version 2 and preserves unselected/unknown records. Do not point it at a user WebDAV directory.
- [x] **Step 5: Clean up and close the record.** Uninstall temporary packages, remove only the task-owned reverse rule, stop the isolated server, compare original package/reverse state, append exact results/limitations/rollback, run `git diff --check` and task guard, then finish one atomic local commit and annotated recovery tag without push.

## 10. Plan self-review

- Design coverage: PC format/key encoding is Task 1; CAS/journal/merge/no-delete is Task 2; history/subscription/favorite identity and tombstones are Task 3; encryption/default-off/lifecycle/UI is Task 4; PC fixture and real 5561 acceptance is Task 5.
- Deliberate non-goals remain explicit: no PC source changes, no Android v3 migration, no original episode URL in PC JSON, no live favorites, no subscription deletion propagation, no season tombstone widening, and no encrypted-to-plaintext fallback.
- Type consistency: downstream tasks consume `WebDavPcSyncSelection`, `WebDavPcSyncDocument`, `WebDavPcTransport.Fetched`, `WebDavPcJournal`, `WebDavPcDataAdapter.capture/apply`, and `WebDavPcRunResult`; no task uses an undefined helper or a second document path.
- Gradle 变体使用当前工程的 Leanback ARM64 Debug。


## 实施接线与验收记录

- Android 实施基线 db49f2ede09a4a0a14a816ba739880e63e78e16d。协议样本 Android JUnit 11/11；未修改的桌面 Dart codec（PC 基线见首节）实读三类各一项并完成稳定往返。不是设备验收。PC 对删除标记的契约是非空不透明键和正毫秒，未识别键只保留，应用只能按具体本地身份精确匹配，不按字符串解释范围。
- 实际对话框在 ui/dialog。守卫重新登记这些已批准接线文件和受控设备测试入口，只接管本任务已生成的五个文件及实施计划，374 个原有保护指纹与原守卫逐字节一致。
- 冻结包内签名：WebDavPcEngine(File directory, WebDavPcTransport transport, WebDavPcDataAdapter adapter).run(WebDavPcSyncSelection selection, WebDavCrypto.Check check)；引擎内部负责私有 journal。WebDavPcTransport(String directoryUrl,String username,String password) 具有 cancel() 与 setRequestsAllowed(BooleanSupplier)。公开 WebDavPcRunResult 为不可变的安全结果：boolean success，int uploaded/downloaded/deleted/skipped/conflicts，String diagnostic。WebDavRunResult.pc 为可空独立结果；UI 不把部分成功显示为完整成功。
- 投影接口：WebDavPcDataAdapter(WebDavDataStore store)。Snapshot capture(WebDavPcSyncSelection selection, WebDavPcSyncDocument acknowledged, Map<String,String> acknowledgedBindings, WebDavCrypto.Check check)；ApplyResult apply(Snapshot expected, WebDavPcSyncDocument merged, WebDavPcSyncSelection selection, WebDavCrypto.Check check)。Snapshot.document 为有资格共享的本地文档，bindings 为逻辑键到数据库/来源连续性的本地证据，skipped 为数量。ApplyResult 提供 int downloaded/deleted/skipped 与 Snapshot confirmed；只确认经事务复查的行。未观察、未选择、来源不明、库被替换、正在播放/编辑或不能核验的行，都不能据此推断删除。
- 总开关和三子项独立于 v3：Options 追加 (boolean pcSharing, boolean pcHistory, boolean pcSubscriptions, boolean pcFavorites)，次序固定；旧凭据版本 1/2 全部关闭。关闭、加密和取消必须在每次发送/本地提交前生效。PC 与 v3 在普通同步中独立报告；不借用 v3 的修复许可、rebuild 或人工选择写 PC 文件。

### 使用与边界

两端填写同一 WebDAV **目录地址**。PC 端在「设置 → 连接与服务 → WebDAV 同步」勾选相应类别（订阅地址默认未选）；Android 在 WebDAV 同步中打开「与 PC 共享」，勾选观看历史与续播进度、可移植订阅地址、点播收藏，再执行同步。只想和 PC 交换数据时，可以取消 Android 自身的 v3 类别。PC 文件不是端到端加密的；Android 加密开启时暂停访问该文件，不自动降级。建议使用 HTTPS 和可信服务器。

- 历史：只更新能核实为同一来源、作品、线路和分集的本地可播记录，保留原播放地址、cid 和本机播放设置。PC v2 没有季、集编号，不能仅凭片名或 TMDB ID 安全选集。无匹配记录时保留云端数据，不把摘要写成播放 URL。
- 订阅：只交换安全地址和名称，不传播订阅删除。未激活的新订阅在空库也可见，不会切换活动源、下载配置或覆盖现有缓存。候选留在本地，用户选用后才参与 Android v3 备份，旧版 Android 不会意外启用它。
- 收藏：只同步能唯一确定站点和作品的点播收藏；直播、来源冲突和批量清理不转成远端删除。用户单条取消只有在数据库世代、来源、原始键和创建时间都与已确认的收藏相符时才发墓碑。私有不备份区最多保留 128 条明确删除意图（每份文件上限 256 KiB）；本地意图记不下来，不影响本地取消，也不猜测云端删除。

### 2026-12-12 实施与验收结果

| 验证 | 实际结果 |
| --- | --- |
| Android WebDAV 完整回归 | 在最终源码（包含 stale `config_0` 候选修复）重跑 Leanback ARM64 Debug，**26 类、346 项，零失败/错误/跳过**；同一构建 Mobile ARM64 Debug Java 编译成功。测试 JVM 使用项目已有的主机 Conscrypt 配置，未改变应用 TLS。 |
| 宿主真实双向互通 | 宿主 Android 9 Robolectric 执行生产引擎、Room 和 HTTP 客户端；另一个进程执行未改 PC 的 Dart 同步协调器、HTTP 传输和独立 SQLite；只连隔离的 WsgiDAV。PC 实际收到两条历史、一个收藏和一个订阅。11,000 ms → PC 回写 31,000 ms → Android 回写 73,000 ms；PC 精确删除一条历史，另一条仍保留。 |
| 点播收藏与空库订阅 | PC 新增一个点播收藏，Android 成功导入；Android 原生取消后 PC 实际移除，另一收藏未变。全新、独立的 Android 数据库实际导入两个候选订阅，启动源为空。 |
| 宿主双向 HTTP 证据 | 独立 Robolectric/真实 PC SQLite 主机回归最终文档 SHA-256 为 `20ec3888bb8779f20164bd1f1d6eff8fcdf536e4e33222efec9e52712c06d101`；覆盖历史、收藏、两订阅和精确删除，未含签名 URL。独立于下行的 5561 现场收据。 |
| 界面与构建 | 已对照相同场景的中英文 960×1080 主机渲染；加密态 PC 控件禁用，说明可读，旧表单未溢出。两套独立包名（c141x、c141y）及各自的 instrumentation APK 已构建；已核对签名、DEX 以及排除非任务的 Proxy 源码。 |
| 5561 真实设备 | 最终 APK 源指纹 5b1afeb474af858c9e883147e6448fd4b812be2eede86a3d6ee8c3d4d46b5d07；Leanback ARM64 5.6.0/560。测试包 com.silent.android.webhtv.c141x / com.silent.android.webhtv.c141y 为独立应用 UID 10157/10159、本地 Config cid 1/2。X 首发两条历史、一条点播收藏和一条订阅； 运行中的 PC GUI 保持打开且未读取或改变其个人配置；验收另用隔离 SQLite 调用原版 Dart WebDavSyncCoordinator、HTTP transport 和真实 storage。PC 读到 11 秒后回写 31 秒；X 读回后保留原播放地址/cid/画面设置；Y 先因缺少本地可播分集映射而安全跳过，完成来源映射后读到 31 秒。X/Y 再并发编辑到 52/73 秒；服务器对陈旧 X If-Match 返回实际 412，重算后两端均收敛到 73 秒。 PC 删除第二分集的精确墓碑，X/Y 实际各删除 1 条，第一分集 73 秒仍在。三端 idle 的上传/下载/删除均为 0，仅有 5 次 GET。14/14 个仪器步骤通过，驱动输出 C141 DEVICE PASS。全阶段 HTTP：GET 200×32、GET 404×1、PUT 201×1、MOVE 201×1、If-Match PUT 204×3、If-Match PUT 412×1。最终文件包含 2 条历史、1 个点播收藏、2 个订阅和 1 个历史墓碑，SHA-256 f1b884327d62c0df87253ed0c48c86184af92c25f96240c15dd864bf31ea3158，无原始播放 URL 或 token。 X app/test SHA-256：3f58af5564c837c5d1f1d11a2864fbd73f76c6d6f1411af2a7f92b33c3f3b211 / 96a264bbc543cb65429007fdc77d6907f8e0a2502ae894eee13797f6e226afdc；Y app/test：11b9156c0fc9cec09e6adaa7f47058b592fda592a9f62520d2043f1df23c9924 / f48fbd916ff8e2b392792b3fa2db7a4ca381e87bff6d972b272db0e12a63b0a4。四包共用签名证书 fingerprint 32d245c5deda22a35c7a0b7cbecfc5d0c9eee62d5b56b53a7473467c4cd8df2e。设备验收后四个临时包卸载、reverse tcp:39462 移除、隔离服务器停止；cleanupPassed=true，包清单和 reverse 均恢复原状。原 PC GUI/profile 与原 Android 包未改动，未测试其他设备、真实凭据或云端。 |

审查修复：陈旧 `config_0` 精确路径和 fallback 均拒绝 PC 待选候选；真实 Room 测试先在旧代码失败，修后断言“stale `config_0` + 仅导入 PC 候选 ⇒ `Config.vod()` 不返回它；用户显式 `Config.update()` 后才活动” **1/1 通过**。另外，在途 PC 历史上传会随授权撤销而取消，并逐块检查；重读后不会复活最新远端已移除的不认识的记录或墓碑。拒绝 v3 文件权限、v3 失败或有待解决冲突，不阻断有资格独立执行的 PC 同步。只有成功读回云端且本地写入已确认才更新本地基线。隐身或历史许可变化先撤销旧代次，凭据存储故障时不在本进程继续使用旧授权；如果所有可用持久化路径同时失效，无法保证跨重启写下撤权证据。 最小 Room regression 在旧实现 1/1 失败，新增防护后同例 1/1 通过，Android 全套回归 346/346 通过。

回退：未开启 PC 的凭据保持原 APK 可读；开启过 PC 的用户应先关闭「与 PC 共享」并成功保存，再原地降级；PC-only 选项则先选至少一个 Android 类别。代码回退不会回退远端已同步数据。PC checkout 和个人 GUI 配置未改。5561 清理完整，实机门禁通过；本任务差异尚未提交，未推送。

### 本地交付坐标

- 功能提交：`d12289750c0377ef84189e9d6e2527cc4c0004d3`（parent `db49f2ede09a4a0a14a816ba739880e63e78e16d`）；annotated recovery tag：`recovery/C141-android-pc-webdav-interop-implementation/20261212141348-d12289750c03`。不推送。
- 本记录最终由单独的 C141 文档闭合 guard 原子提交并贴恢复 tag；原有 MPV、`.scratch-goal/`、Proxy 文件未纳入。

证据目录（本机忽略的构建产物）：
- app/build/c141/lead/final-reports/：完整 JUnit XML；app/build/c141/interop/lead-room-6u8yewfg/：真实双端数据库、JUnit、HTTP 元数据；app/build/c141/c141-settings/：同场景前后图。
- `app/build/c141/interop/artifacts/manifest.json`：最终 APK SHA、包名及 source fingerprint；真实设备运行日志 `app/build/c141/lead/device-after-candidate-20261212-134049.log`；设备级 Room/HTTP 证据 `app/build/c141/interop/device-04in85z9/`（含成功的 `cleanup.json`）。Android 主机回归 XML `app/build/c141/lead/final-after-candidate-fix-reports/`。所有这些均在 ignored build 目录。 当前运行 PC 工作树相关 WebDAV/source-key 源码与冻结 PC 版本逐字节一致；现场 HTTP、Room 与清理收据见 app/build/c141/interop/device-04in85z9/。

设备复核命令已执行并输出 `C141 DEVICE PASS`；若将来重做，驱动拒绝接触其他设备/既有包，并在本轮后自动恢复 package 列表及 reverse 表。PC GUI 未改配置；隔离 PC SQLite 独立于 GUI 用户资料。

    PYTHONDONTWRITEBYTECODE=1 app/build/webdav-5561-7b546ad0-1744/server/venv/bin/python app/build/c141/interop/interop.py device
