# C-WEBDAV-AUTO-MERGE-20261211 — Android WebDAV 自动合并

## 故障与范围

基线：wt/silent1566-dev1 @ 3b282ffb7a0d35ceced5c8025907bfa0eae9036b。此次只改同步引擎、对应测试及本文档。隔离的 MockWebServer 代替真实云端；不连设备、不改 v2、不改 Room。下游日志没有底层异常，不能据此断言某次真实同步的根因。

- 基线 WebDavEngine.plan 只为 HISTORY、KEEP 自动裁决。其他模块遇到并发版本会生成手动选择票据，运行结果为失败；初始红测在两个独立设置场景均收到 `WebDAV sync has conflicts`。
- WebDavDataAdapter.capture 对偏好使用 modifiedAt=0；SharedPreferences 没有逐键修改时间。0 仍表示未知，不使用运行时间、文件时间或服务器响应时间冒充编辑时间。
- 下游 dev1 提交 0a1ea8f78d67eb5800d696d1cc3b557110b8778f 和其 WebDavModule.LegacySettings 指明了 56 个发生分类变化的准确身份。与本项目 dd60007d49f76a76c0e5e408b8ce88e6657c4c38 的分类及当前 Backup.webDavPreferenceOwner 对照，本端将这些键归为 SPIDER，部分下游版本将它们标为 SETTINGS。wall 不在该表。不能对整个 SPIDER/SETTINGS 模块互开读取或删除权限。

## 决策（2026-12-11）

1. 所有模块先按逻辑键、再按向量时钟处理。因果上更新的操作优先，不受墙钟影响。真正并发时依次比较：删除优先、修改时间（已知时间优先于未知的 0，较新者优先）、内容摘要、文件标志与大小、版本 ID，取最大值。不同键自然取并集；同一原子偏好、文件或记录不会被假装成能逐字段无损合并的对象。
2. 非 History/Keep 项只在云端记录真实写入的因果前沿，不把选出结果当成新的编辑或删除。本机应用成功且复核后，在本地基线确认全部已见操作；下一次实际编辑基于该时钟递增。若上次发布成功但尚未确认，沿用自己的已发布计数，不把其他设备的未见修改算作自己的前序。相同字节及时间的未见偏好无需重复发布；不同时间的并发写入保有独立时钟。History/Keep 仍遵守 v3 单版本和可移植历史删除事件协议。保留既有时钟、版本数及包大小上限。
3. 只对上述 56 个准确身份接受历史标签。读取旧 SETTINGS 条目和 ZIP 时按原标签核验，不为一次仅读同步重写云端。本端筛选和应用遵循 Backup 的真实分类；创建或实际修改时按新旧客户端约定的 SPIDER 标签发布。若并发保留的旧版内容还在共享 ZIP 内，只复制经验证的成员，换成员 ID，不改时钟、摘要或未改动的同包项。普通设置不放行跨模块认领。过期手动选择被拒绝且不写云端。

### 依据和取舍

- RFC 4918 §§7.2、8.6（2007，规范 A，[原文](https://www.rfc-editor.org/rfc/rfc4918.html)）：If-Match 防止覆盖未经观察的并发写入，但不定义应用内容如何合并。所以保留发布前置条件，不拿墙钟代替 CAS。
- [Automerge conflicts](https://automerge.org/docs/reference/documents/conflicts)、[CouchDB replication conflicts](https://docs.couchdb.org/en/stable/replication/conflicts.html)（2026-12-11，项目一手文档 B）：展示统一的确定性值与保留并发备选并不矛盾。这里沿用现有 v3 的操作时钟和内容模型，不引入这两个系统、依赖或新协议。
- 不改会继续阻塞后台同步。仅隐藏选择界面不会解决远端有效版本和本地基线分歧。直接照搬下游补丁只能解决归属，且本端分类方向不同。逐字段/逐集合元素合并需要各类型定义独立删除语义，拿字符串或 ZIP 强做并集会复活已删数据。本次只在已存在的同步项粒度收敛。

## 验收与交付

- 变更只涉及 WebDavEngine.java、WebDavEngineTest.java 和本文档；不含已有的 app/.cxx/。同步次数、模块选择、来源连续性、恢复确认、强 ETag 和数据完整性保护不变。非记录项的备选仍是合法的 v3 数据，不是永久备份；未升级的客户端仍可能展示自己的旧冲突处理界面。
- 先在基线上复现两项 “WebDAV sync has conflicts” 断言。修订后，独立运行历史墓碑、两种三端顺序、拒绝应用重试、两种旧标签 ZIP 场景共 6 项，全部通过。
- 最终 Leanback ARM64 Debug 单测：引擎 59、数据适配 23、JSON 主索引 6、因果协议 7、运行策略 6；共 **101/101，通过，零失败、错误、跳过**。包括中断在发布后/确认前的低时间新编辑及回到原值、17 个同值写者、未观察到的独立删除、明确重建、ZIP 成员字节和源包引用不变。两端偏好键表逐项核对 56/56。
- 复核否决了把非记录项的裁决写成新墓碑、用时间替代因果、仅读即重写共享目录。这些方案未交付。仅用本机 MockWebServer；未接触真实设备、凭据或云端。协作执行未记录会话级子代理模型白名单。
- 本地 guard：C-WEBDAV-AUTO-MERGE-20261211，创建任务提交和 annotated recovery tag，不推送。回退代码可 revert 该提交；Git 回退不还原用户同步数据。

## dev1 集成（2026-12-11）

- 目标与处置：用户指定将 [Silent1566](https://github.com/webhtv/webhtv/tree/Silent1566) 合入本地 dev1。共同祖先 `e344d6eeb3f6e612ac1678014fc34cfed0deb710` 之后仅两个提交：`b9f61c83338594fa8fbea5e5c0eff2a7d2b553b9` 适配引擎和用例；`2166d295bb23817dfbff3356d18ddcf6ca829056` 作为第二父保留来源合并历史。上节的 101 项为来源分支结果，不是 dev1 的测试结果。
- 本端依据：dev1 首父 `0a1ea8f78d67eb5800d696d1cc3b557110b8778f` 的 WebDavModule.syncOwner / newEntryOwner 已提供本端分类和兼容写入；引擎的 run / execute 还保护取消、恢复许可和类型化诊断。来源分支的引擎、测试和上节的一手依据决定自动裁决；不重设协议，不调用真实云端。本次适配没有新的平台、算法或性能主张，不另外引入基准或依赖。
- 不合并会保留人工冲突；整文件覆盖会丢掉 dev1 行为或颠倒 56 个身份的本地分类。采用按逻辑键的自动裁决并复用本端所有权约束，保留原始 ZIP 标签与条件写保护。验收使用 dev1 的 WebDAV JVM 测试、守卫指纹与第二父核对。代码回退使用 `git revert -m 1 <本次合并提交>`，不能还原已经同步的远端数据。

### dev1 Recovery anchor

- 解决引擎 7 处冲突并合并测试清单。两父的 56 个身份一致；读取 ZIP 按原 master 的模块与成员 ID 验证，只在实际写时重包。普通项保留并发前沿，确认后的 journal 保留合并时钟；过期人工选择不触发同步 I/O。保留 dev1 的恢复许可、取消、阶段诊断及条件发布。
- 本地验证：Leanback ARM64 Debug，离线 Gradle，过滤 `com.fongmi.android.tv.webdav.*`；19 个类共 252 项（引擎 65 项），0 失败、0 错误、0 跳过。仅测试 JVM 使用 `robolectric.conscryptMode=OFF`，未改应用 TLS 或构建配置。不连真机或真实云端。
- 审查补验：在同一编辑端重包后以未知时间再次修改，扩展用例 `concurrentForkAliasEditRepacksLosingMemberWithoutChangingOtherForeignZipReference` 单独重跑 1/1 通过。断言新版本严格支配原有两条并发时钟，另一端读到新值；同包未编辑成员的引用、时钟和原始字节不变。该用例属于上述 65 项，并非第 253 项。
- 两父提交已核对，冲突索引为零，检查点脚本 0 错误、0 警告；守卫保护已有 MPV 测试、`.scratch-goal/` 与两个未跟踪的 `ProxyChunkedResponsePolicy` 文件。本次合并只在本地交付，不推送；恢复标签可按 `recovery/C-WEBDAV-AUTO-MERGE-20261211-dev1/*` 查找。

## 5561 双应用设备验证（2026-12-11）

- 基线：`7b546ad0e916eaf3adeb220cb5ef77b3ab5023a7`。只测试本机回环服务器和模拟器 5561（Android 9/API 28）两个临时 appId `com.silent.android.webhtv.dav5561a1744`、`com.silent.android.webhtv.dav5561b1744` 的私有数据；原有包不升级、清除或卸载。实体设置键使用合成整数，仅选 SETTINGS，禁用自动同步。
- 目标：真实客户端上传/下载、两个离线编辑者的同键收敛与异键并集、删除传播、重复同步不额外写入；每个阶段均核对客户端回调/读值及隔离服务端证据。验证产物和原始日志位于 `app/build/webdav-5561-7b546ad0-1744/`。只增加这段验证记录，不改应用实现或构建文件。
- 实测：两个 ARM64 应用由同一基线构建，Android 分配独立 UID 10067 / 10070。各自使用真实 SharedPreferences、WebDavSettings、WebDavSyncManager、数据适配器和 HTTP 传输；AndroidJUnitRunner 的独立调用跨进程重启，两个同步身份各自保持不变。目标是 WsgiDAV 4.4.1 / Cheroot 11.1.2 的隔离空目录，文件按内容生成强 ETag，主机仅监听回环。
- 结果：23/23 次设备操作成功，其中 9 次同步回调全部成功、无警告或待选冲突。A 写入 1 后 B 读到 1；两端离线将同键改为 2 和 3，同时各新增一项。服务端确认这两次修改的向量时钟互不覆盖，两端最终均读到 2，且彼此新增项的值 3 和 4 均保留。B 删除 A 创建的项后，服务端留下墓碑，A 实际删除 1 项。三个测试键均按 SETTINGS 应用、以兼容的 SPIDER 标签发布。
- 协议证据：首次发布临时 PUT 201、强 ETag 的 MOVE（Overwrite: F）201，后续 3 次 If-Match PUT 204。两端最后各再同步一次，上传/下载/删除均为 0；该区间含主机核验共 5 次 GET、零写入，清单代数保持 4，ETag 和 SHA-256 不变。原始设备输出与清单摘要见上述目录 `evidence/`；`server/access.jsonl` 为逐请求元数据，`buildkit/artifacts.tsv` 为四个 APK 的标识和摘要。
- 清理与边界：已卸载本轮两个测试包及两个 runner，关闭临时服务并移除专用 reverse 规则。设备包清单、原包路径和安装更新时间、reverse 表均与测试前一致。未接触真实云端或凭据；仅实测匿名明文的设置同步，不据此推断加密、文件/历史模块、真实网盘或后台自动调度。仅提交这份验证记录，原有 MPV、`.scratch-goal/` 和 Proxy 工作不纳入。
