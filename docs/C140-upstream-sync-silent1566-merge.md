# C140 — dev1 合并 Silent1566 最新改动（2026-12-10）

## Recovery anchor

- 目标：将 webhtv/webhtv:Silent1566 截至 e344d6eeb3f6e612ac1678014fc34cfed0deb710 的 12 个新提交合入 dev1；保留 dev1 产品合同与全部任务前脏改动，完成定向验证、本地两父提交及 annotated recovery tag；不 push、不发布 APK、不访问真实 WebDAV。
- 基线 HEAD 1a7ab263cbf83d16f1d01b0478e8060a2837e603；共同祖先/前次合并点 212e7423b106bbbd3ad71d0cfca8efa8f48fb386；目标 e344d6eeb3f6e612ac1678014fc34cfed0deb710。delta 为 12 commits、50 paths、+4302/−303；merge-tree 预览含多处文本冲突，需逐块保留两侧合同。
- 守卫 C140-upstream-sync-silent1566-20261210，lane upstream。scope 为 50 个来源路径、MPV 时间线/测试 2 paths、新生成的 app/schemas/com.fongmi.android.tv.db.AppDatabase/50.json、本文件及评估索引。首次无代码 guard 已归档并以同一 ID 重开；没有丢弃工作树内容。
- 保护项：task guard 初始快照保护 373 个脏路径，包括 .scratch-goal/ 及 ProxyChunkedResponsePolicy.java 和 ProxyChunkedResponsePolicyTest.java。MpvHlsAdBoundaryStateTest.java 原有 9 行测试改动以 /tmp/webhtv-C140-preexisting-mpv-test.patch 隔离（SHA-256 f226acc1f80f3a3b784b67f9d53f4fe288ce1feb47c57502a9dc34712d6ca53b）；仅为定向测试临时应用，C140 主提交后已原样恢复为未暂存保护改动。
- 拓扑/决策：Lead-Core。提交共同触及 WebDAV 数据协议、Room/Config、UI 与 MPV 终止事件。目标分支任务文档记录 2026-12-09 用户决定：默认明文、可选加密、旧云端 namespace 不读写/迁移/清理；根据本次直接合并请求采纳此较新决定，取代本地 12-06 的旧默认加密记录。dev1 Room v49、Config 身份/别名与播放身份为不可降级合同；不能照搬上游 v38。
- 时点/估算：2026-12-10 23:29 CST(+0800)；代码提交和 annotated recovery tag 已由 C140 guard 创建；为记录提交坐标，启动限定两份文档的闭合 guard，不重跑构建/测试。
- 下一步（唯一）：完成本次文档坐标记录并关闭文档 guard。

## Best-practice 研究与决策（访问日期 2026-12-10）

### 事实与证据

| 来源/等级 | 核对的证据与结论 | WebHTV 适用性与限制 |
|---|---|---|
| Silent1566 源码、测试及 PR #165（A） | 远端完整 diff、12 个 commit 与测试；GitHub 显示 2026-12-10 合并，PR 列出 9 个 WebDAV 提交。上游任务文档记录 v3 JSON master/模块 ZIP、CAS、附件回收、可选加密和本机测试/编译结果。 | 精确候选事实；上游自报测试不是本机验收。PR 页面未提供可读的实质 review 结论，不推断 maintainer 背书；本范围无 revert commit。 |
| dev1 HEAD 1a7ab263… 与旧 C-WEBDAV-FULL（A） | Room.VERSION=49；Config 有 interfaceKey、alias/resolution 字段和 (url,type) 非唯一索引；迁移链至 48→49。此前本地文档要求所有云载荷加密。 | 当前数据和身份合同；不得删除 35–49 schemas、丢 playback identity 或无迁移降级。12-09 新决策覆盖旧加密默认。 |
| IETF RFC 4918、RFC 9110（A） | WebDAV 资源操作与 HTTP 强 If-Match/If-None-Match 前置条件；412 表示前置条件失败。 | 保留 CAS；标准不提供多对象事务，也不证明每个服务端支持同等能力。 |
| RFC 8259（A） | JSON 交换使用 UTF-8；重复对象名的解析行为不可预测。 | 拒绝重复键；该规范不限定解析深度/节点数，不能单独防资源耗尽。 |
| Android Developers：Room migrations、Cryptography、Zip Path Traversal（A） | 显式 Room migration/schema 测试；平台 AEAD；ZIP 路径限制在 staging 目标目录内并防 traversal。 | 支撑 49→50 additive migration、数据保留、加密和包导入验证；官方文档不替项目选限额。 |
| OWASP Password Storage（A）与目标 WebDavCrypto.java（A） | PBKDF2-HMAC-SHA256 600,000 次、AES-GCM 128-bit tag、随机 salt/context 与有界流分帧。 | 加密是显式选项；默认明文必须说明服务端可读，不能宣称端到端机密或认证；遗失口令不可恢复。 |
| 目标 C-WEBDAV-FULL 的 S1–S9（A/B/C） | 读取实际 RFC、Android ZIP 文档、WebHTV/PC/downstream 代码与测试、Iceberg unknown-commit 测试、Dremio 原文及限制；记录 CAS 回读、unknown commit 不删包、严格 identity aliases、压缩限额和 PC/Android schema 不兼容。 | 延用其完整研究记录；Iceberg/Dremio 数值不是 Android 性能承诺。本任务不改 native/ABI/依赖，无需播放器 benchmark。 |

### 方案对比与选择

1. 不变更：风险最低但不满足用户明确的分支合并目标，排除。
2. 上游原样合入：拒绝。会将 Room v49 降到 38、移除 dev1 Config 播放身份/索引并依赖 destructive fallback；MPV generic END_FILE/IDLE 可绕过广告边界保护；unknown duration 的真实终止可能被永久压住；JSON 递归 decode 无深度/节点上限。
3. 窄幅 dev1 适配（采用）：保留 v49 迁移历史和 Config/playback identity；新增 HistoryDeletionEvent 用 49→50 手工迁移，仅增加必要同步字段/表；v3 使用独立 namespace，按 12-09 决策默认明文、加密可选，不触碰旧 v1 数据。MPV 终止入口共享边界判断，并使用已验证完整 ENDLIST timeline 补足缺失播放器时长。JSON 解析实施深度/节点/字节限制，超限在数据应用前拒绝。适配不改 native/ABI/依赖；成本是 schema migration 与安全回归。只做离线合成测试和单变体编译，不连接真实服务或发布。

### 固定验收与回滚

- Room 只能升至 v50；schemas 35–49 保留，schema 50 与实体一致；49→50 保留所有 Config/History/其他行与身份字段，不依赖 destructive fallback。
- WebDAV 保留选模块/完整快照、ETag CAS、unknown commit 保留附件、conflict reread；旧 namespace 不触碰。JSON 深度、节点或字节超限必须在本地 apply 前拒绝且不抛 StackOverflowError。
- MPV generic END_FILE、IDLE 与 idle-active property 不得绕过 ad EOF 保护；队列 hold 优先级不变；正常 EOF（包括 unknown mpv duration 但 ENDLIST 总时长已知）能结束。
- 测试覆盖 migration 前后 Config/History、深嵌套与超结构 JSON、广告边界 EOF/IDLE/真实 EOF/队列保持；跑 WebDAV/MPV 定向 Leanback ARM64 单测并构建同一变体。不访问真实云端、不删旧数据、不安装/发布 APK。
- 回滚：未发布/未向真实设备升级，可 git revert -m 1 <merge-commit> 回到 dev1 第一父提交；新 namespace 留在远端，不清理。若未来数据库已升级，应用必须继续支持 v50；不以 destructive fallback 做向下伪回滚。

## 全量上游提交台账

| 仓库 | 完整 commit ID | 内容 | 处置 |
|---|---|---|---|
| webhtv/webhtv | d4e83e739649a205c2c222bcb1f30c83ca362164 | MPV 去广告避免误跳下一集 | 合入并补 generic/IDLE/unknown duration 安全测试 |
| webhtv/webhtv | 35896db12ba3fe9176f9a178187c9492c75dd3c4 | 汇入预载更新并保留 MPV 修复的 merge | 纳入两父历史，按两父展开审阅 |
| webhtv/webhtv | 99d5620df711c0b5092f71c836cf13b669610ca6 | 可选 WebDAV payload encryption | 纳入；采用 12-09 默认明文/opt-in 决策和 warning |
| webhtv/webhtv | 6f7d37b50e190d7ddb831817eddbdd91ec1356c6 | 记录同步恢复参考 | 纳入相关证据 |
| webhtv/webhtv | 1bd9ba6acdf7e5d1bc78f3036cb877b06a973c1c | 恢复旧 WebDAV 设置 | 纳入；恢复旧凭据/选项不重置协议数据 |
| webhtv/webhtv | 589133d6bd92546bc5d7582908e4565847ca93e5 | 压缩明文/加密小记录 | 纳入并验证 v3 包限额 |
| webhtv/webhtv | 8dfc01553dda9462db79c1dce8b008eaa50d72a9 | 恢复缺失 WebDAV sync index | 纳入并验证未知/损坏状态不会静默删数据 |
| webhtv/webhtv | eb44b2b79a63a2b7c06cc2b9039f358ab5474e77 | 恢复弹窗焦点与对比度 | 纳入并跑界面定向回归 |
| webhtv/webhtv | 6e966997160f2b81e6a31a8e930198a73946646d | 保留 TV remote scrim 操作下恢复提示 | 纳入并保留焦点/显隐行为 |
| webhtv/webhtv | 33f590b4d95ed1d80359d92a805d96dbd8ab2eba | Android WebDAV v3 sync | 纳入并适配 Room49→50 与本地身份 |
| webhtv/webhtv | 3b282ffb7a0d35ceced5c8025907bfa0eae9036b | 保留旧备份 Config sync metadata | 纳入并验证旧备份不丢身份 |
| webhtv/webhtv | e344d6eeb3f6e612ac1678014fc34cfed0deb710 | Merge PR #165 | 纳入目标拓扑，无额外独立补丁 |

## 实施记录

- 当前状态：已完成 12 个上游提交的语义合并，MERGE_HEAD 指向 e344d6eeb3f6e612ac1678014fc34cfed0deb710；已解决文件全部暂存，git ls-files -u 为空。Room v50 保留 dev1 Config 播放身份字段/索引和 v49 历史链；MIGRATION_49_50 为非破坏迁移。
- 诊断修复：WebDAV v3 保持 CAS/rebuild/cancellation 语义；将 bounded phase/status/ETag 诊断补回，格式错误为 VERIFY_INDEX，失效 permit/回滚归类为 refresh。WebDavEngineTest 51/51 与 WebDavRuntimePolicyTest 7/7 通过。
- JSON/MPV：WebDAV JSON parser 限制深度 64、最多 1,000,000 节点，每 256 节点调用取消检查；WebDavJsonMasterCodecTest 9/9 通过。MPV END_FILE UNKNOWN/EOF 与 IDLE 先经过广告边界 guard；仅当原生 duration 未知时才用完整 ENDLIST duration 作为 EOF 兜底；HlsAdTimelineTest 14/14、MpvHlsAdBoundaryStateTest 20/20 通过（含临时应用的保护 hunk）。
- Room evidence：Robolectric migration test 无法启动，错误为 UnsatisfiedLinkError: no conscrypt_jni；失败发生在测试环境初始化、早于迁移执行，未改变依赖。另用 Python sqlite3 执行源码中精确 4 条 MIGRATION_49_50 SQL，断言两条 Config 记录原字段不变、新身份非空且唯一、别名默认为 []、History 原记录不变、HistoryDeletionEvent 初始行数为 0；PASS。
- 最终合并测试 225 项中 160 项通过，65 项均为同一 Conscrypt native 环境错误，没有断言失败。Leanback ARM64 debug 组装 :app:assembleLeanbackArm64_v8aDebug BUILD SUCCESSFUL（129 actionable tasks）；未安装 APK。diff --check 与 task_guard check 均 PASS；无冲突标记、无 unmerged index path。
- 保护状态：临时恢复的 pre-existing MPV test hunk 仅用于测试；必须在 finish 前反向移除，finish 后按原 patch 恢复。任务外 .scratch-goal/、ProxyChunkedResponsePolicy.java 和 ProxyChunkedResponsePolicyTest.java 保持未跟踪/保护状态。
- C140 主提交：ec05a9568fbe25ffe86f2ff329620aaec7bc9b18（Merge Silent1566 WebDAV v3 changes into dev1）；annotated recovery tag：recovery/C140-upstream-sync-silent1566-20261210/20261210232924-ec05a9568fbe。回滚：git revert -m 1 ec05a9568fbe25ffe86f2ff329620aaec7bc9b18。主任务 guard 已 finish；当前仅文档闭合 guard active。
