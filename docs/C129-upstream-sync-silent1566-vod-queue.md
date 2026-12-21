# C129 — Silent1566 VOD / Exo / MPV 队列同步到 dev2

## Recovery anchor

- 目标：把 https://github.com/webhtv/webhtv/tree/Silent1566 的本次新增提交合入本地 dev2；以用户指定的 Silent1566 实现为准，保留可并存的本地既有行为；不推送。
- 基线：dev2@c2acd4c9867d712f47cf6b83cd5dd343e267eeff；目标：Silent1566@842beb951a4b4d0aeee1d24833eb34dff8971e7a；merge-base：1da5e48154e5e8dd19d73d4939cd9268dda7a7e5。真正上游增量为 52 commits、78 paths（+13,066/-160）；HEAD 与目标快照的 3,471 路径差异混入本地分支自身历史，不是待合入的净变更。
- 初始未跟踪文件已由用户明确授权归档并按上游覆盖；原始字节、大小与 SHA-256 已核对，归档目录：.codex/task-state/archives/C129-pre-sync-20261201-093955。具体文件清单见下表。
- 旧 E-SP14 guard 基线 f03f7b43b4c24ceb4e46645c80e8c31524914525 与当前 HEAD 不同；其 check 明确拒绝继续，已用 guard abort 归档状态，工作区文件未动。新 C129 upstream guard 基于当前 HEAD 启动，并显式收编以下 4 个初始未跟踪路径。
- 回滚：以 C129 双父合并提交为单位执行 git revert -m 1 <C129-merge>；禁止 reset/rewrite history。最终Lead独立验收与两路run2复审通过；75个SOURCE/TEST路径的最终哈希逐项匹配，197个唯一Java定向测试与Python59项通过；3个已发现合并回退均有red/green并关闭。HEAD仍为c2acd4c9867d712f47cf6b83cd5dd343e267eeff，MERGE_HEAD为842beb951a4b4d0aeee1d24833eb34dff8971e7a，U=0。唯一下一步：task_guard finish原子合并提交并创建本地annotated恢复标签，不push。

## 用户决定、范围与状态

用户明确指令：“以 Silent1566 版本为准，先安全归档本地文件，再按上游内容继续同步。”这授权本次合并、对归档的未提交文件采用上游实现，并完成本地提交及恢复标签；没有授权推送或发布。

- 源仓库：https://github.com/webhtv/webhtv.git，分支 Silent1566。
- 新守卫声明范围：app/src/**、catvod/src/**、chaquo/src/**、docs/**。来源树实际变化限定在 merge-base 至 target 的 78 条路径；task guard 为目录范围，供解决这 78 条路径及唯一 C129 任务记录/索引更新。
- 只读三方预演发现19个冲突路径，实际merge与预演一致，最终17源码/测试冲突及2文档冲突全部解决。SOURCE/TEST净差异75路径；另6个源端文档与本C129任务记录，共82个最终任务路径（含当前未stage的新C129文档）；无已跟踪删除路径。
- 以标准三方合并为基础：对本次用户指定的 Silent1566 行为变化，上游为冲突裁决优先；只保留与该变化无冲突且可证明独立的 dev2 行为。不得整文件覆盖失去既有播放器合同；文档冲突按本地历史与新增上游证据并集。

### 已归档本地文件

| 路径 | 大小 | SHA-256 | 上游对应 |
| --- | ---: | --- | --- |
| app/src/androidTest/java/com/fongmi/android/tv/player/exo/NextEpisodeCacheDeviceTest.java | 17,403 | 8faaa1f106a122938f0fe543a6a737ca117008e670b4eb4a4a1c6b8996931b89 | 上游无同路径文件；原文件仅保存在上述忽略归档 |
| app/src/main/java/com/fongmi/android/tv/player/exo/NextEpisodeCache.java | 11,640 | 83421785ac7c270723817965217dab1ea7543514ef0d07836b830a419c71b148 | 上游同路径版本优先 |
| app/src/main/java/com/fongmi/android/tv/player/exo/NextEpisodePreload.java | 14,229 | ea97ca83d99c6b44f28a116fc02f7a06f1447a543a53d956a8c2c69cf3ab222a | 上游同路径版本优先 |
| app/src/main/java/com/fongmi/android/tv/player/exo/NextEpisodeRequest.java | 4,138 | b8414f6e3102c24ed5c74938b3c91a8cf7595c849919c43d52e1f6cf592b51ea | 上游同路径版本优先 |

归档脚本以 SHA-256 与原文件大小逐个校验，结果全匹配；manifest 与副本均存于 Git 忽略的 task-state 归档中，不会进入提交。上游不含原 NextEpisodeCacheDeviceTest.java；同步后它也只留在归档，不伪称该测试属于上游实现。

## 上游功能与提交范围

已冻结共同祖先、远端完整 SHA 和净树差异。目标 tip 的第一父为共同祖先，另有 51 个可达提交；总范围为 52。用户可见能力包括 VOD 请求/结果归属与双端剧集导航；隔离 Python 下一集解析；Exo 下一集有界预载、排队和自然切集；MPV 受保护后继队列、广告区间与 seek/前台接管证据；后续针对 AES-HLS、同源单变体、type-4 GET、渐进式媒体、缓存/尾缓冲、失效身份与取消的修复。

完整 52-ID 账本如下；父提交、标题与处置据本地 Git 对象生成，18 个 merge 的树与第二父相等。以下每项均保留在 source range，final-tree 效果按末态归类。

| # | 完整 commit ID | 完整 parent ID(s) | subject | disposition |
| ---: | --- | --- | --- | --- |
| 1 | 9b5c24e9c1adff38c269fd066a9626207d20e472 | 1da5e48154e5e8dd19d73d4939cd9268dda7a7e5 | refactor(vod): align foreground request delivery with FongMi | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 2 | e363750f8c886dcce19f8049783d3231077b3896 | 1da5e48154e5e8dd19d73d4939cd9268dda7a7e5, 9b5c24e9c1adff38c269fd066a9626207d20e472 | merge(upstream): align VOD request coordination with FongMi | 纳入 merge 历史；最终树等于第二父，无独立净树改动 |
| 3 | 80c48854798f2302de3a91bc0844c0d757dd5aae | e363750f8c886dcce19f8049783d3231077b3896 | refactor(vod): share episode navigation while preserving flavor order | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 4 | 66b9000becf0625addd5a8096e797ecc1c33adc6 | e363750f8c886dcce19f8049783d3231077b3896, 80c48854798f2302de3a91bc0844c0d757dd5aae | merge(upstream): align shared VOD episode navigation | 纳入 merge 历史；最终树等于第二父，无独立净树改动 |
| 5 | eafac61691d94ccbcbc464cd20fba03166163f9b | 66b9000becf0625addd5a8096e797ecc1c33adc6 | feat(exo): preload the next VOD startup within verified bounds | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 6 | 95d575209702b6b34908588706de3835ea79f840 | 66b9000becf0625addd5a8096e797ecc1c33adc6, eafac61691d94ccbcbc464cd20fba03166163f9b | merge(upstream): land bounded Exo next episode preload | 纳入 merge 历史；最终树等于第二父，无独立净树改动 |
| 7 | 9e09ee51b01d72290fb8902ba6e4ca2a7af289d4 | 95d575209702b6b34908588706de3835ea79f840 | feat(vod): prepare next Python episode in an isolated worker | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 8 | bdec36b38fc05f9ae4c6189979790eab4a4d2ce3 | 95d575209702b6b34908588706de3835ea79f840, 9e09ee51b01d72290fb8902ba6e4ca2a7af289d4 | merge(vod): prepare Python next episodes before cutover | 纳入 merge 历史；最终树等于第二父，无独立净树改动 |
| 9 | 9bcdac656a16da7c6857183ce4d7d25f3a073e8c | bdec36b38fc05f9ae4c6189979790eab4a4d2ce3 | feat(exo): continue prepared VOD in a bounded playlist | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 10 | e4e5253edcb79fdc762f029aed0eca79816e4af1 | bdec36b38fc05f9ae4c6189979790eab4a4d2ce3, 9bcdac656a16da7c6857183ce4d7d25f3a073e8c | merge(exo): continue prepared VOD using bounded episode queue | 纳入 merge 历史；最终树等于第二父，无独立净树改动 |
| 11 | 2a66c66a43306707b01df78ec2064f83fd2c9cd7 | 9bcdac656a16da7c6857183ce4d7d25f3a073e8c | feat(mpv): continue VOD through a protected native queue | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 12 | fddc0b3102da2dd214f421bb2165862de847ceac | e4e5253edcb79fdc762f029aed0eca79816e4af1, 2a66c66a43306707b01df78ec2064f83fd2c9cd7 | merge(mpv): prefetch and continue VOD in a guarded native queue | 纳入 merge 历史；最终树等于第二父，无独立净树改动 |
| 13 | 1c4ac68fc812a92f1cbad6f5deab6e14fd689609 | fddc0b3102da2dd214f421bb2165862de847ceac | fix(vod): reuse valid Exo next-episode preparation after seek | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 14 | 015fb189b707d6440096ec00a3ab227ca136689c | fddc0b3102da2dd214f421bb2165862de847ceac, 1c4ac68fc812a92f1cbad6f5deab6e14fd689609 | merge(vod): recover valid Exo next episode preparation after seek | 纳入 merge 历史；最终树等于第二父，无独立净树改动 |
| 15 | 8d872eda55a3042df882e37ad8ceb0ba02f259ef | 015fb189b707d6440096ec00a3ab227ca136689c | fix(exo): queue guarded AES-128 HLS episodes | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 16 | bf0d6f3e935efc6b4fa66ddf8e97ac0ddad7e915 | 015fb189b707d6440096ec00a3ab227ca136689c, 8d872eda55a3042df882e37ad8ceb0ba02f259ef | merge(exo): admit guarded AES-128 HLS in the next episode queue | 纳入 merge 历史；最终树等于第二父，无独立净树改动 |
| 17 | 80c1eead31879a672e83733368c1c8807cff1fcb | bf0d6f3e935efc6b4fa66ddf8e97ac0ddad7e915 | fix(vod): show existing controls after final episode ends | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 18 | 7b95594af38970346cbc6ab25f248d0fc0b62bed | bf0d6f3e935efc6b4fa66ddf8e97ac0ddad7e915, 80c1eead31879a672e83733368c1c8807cff1fcb | merge(vod): retain controls at natural final episode end | 纳入 merge 历史；最终树等于第二父，无独立净树改动 |
| 19 | 980b7138e2dada0d98520d953bca9a9719f158f3 | 7b95594af38970346cbc6ab25f248d0fc0b62bed | fix(vod): retain seek provenance and episode queue decisions | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 20 | 0070c1313b7ec5ce7ad796d085af2f8159eccbbd | 7b95594af38970346cbc6ab25f248d0fc0b62bed, 980b7138e2dada0d98520d953bca9a9719f158f3 | merge(vod): retain actual seek and cutover diagnostics | 纳入 merge 历史；最终树等于第二父，无独立净树改动 |
| 21 | d9419772293c26f6b8b2e46a60e18ac6059895f1 | 0070c1313b7ec5ce7ad796d085af2f8159eccbbd | fix(exo): let active resolve finish through a buffered tail | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 22 | 16da901eb8cc93b61d4e4592ec00c752e0dc7bd4 | 0070c1313b7ec5ce7ad796d085af2f8159eccbbd, d9419772293c26f6b8b2e46a60e18ac6059895f1 | merge(exo): keep in-flight preload on confirmed buffered tail | 纳入 merge 历史；最终树等于第二父，无独立净树改动 |
| 23 | ee977cbb194351dc705157ffb629e6e8aa544132 | 16da901eb8cc93b61d4e4592ec00c752e0dc7bd4 | fix(exo): admit guarded same-origin single-variant VOD | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 24 | 80a8a30e6273f8c987d510a9a3b22a8a865fd79c | 16da901eb8cc93b61d4e4592ec00c752e0dc7bd4, ee977cbb194351dc705157ffb629e6e8aa544132 | merge(exo): queue guarded one-variant HLS VOD | 纳入 merge 历史；最终树等于第二父，无独立净树改动 |
| 25 | 839cb397c54489acbe0a665667375c2daaecd24c | 80a8a30e6273f8c987d510a9a3b22a8a865fd79c | feat(exo): queue vetted read-only type-four VOD | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 26 | a94785303a3e4538c1fd4cc95755e8ab8a9f8daa | 80a8a30e6273f8c987d510a9a3b22a8a865fd79c, 839cb397c54489acbe0a665667375c2daaecd24c | merge(exo): queue validated type-four GET results | 纳入 merge 历史；最终树等于第二父，无独立净树改动 |
| 27 | 0834bac02c6c514135dab095de0288a7f7a7e4e6 | a94785303a3e4538c1fd4cc95755e8ab8a9f8daa | fix(exo): retain admitted successor beyond raw resolve age | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 28 | fa5367ed535c338fb8ef4f37f610e0b91b04e5a9 | a94785303a3e4538c1fd4cc95755e8ab8a9f8daa, 0834bac02c6c514135dab095de0288a7f7a7e4e6 | merge(exo): preserve the lifetime of a native successor | 纳入 merge 历史；最终树等于第二父，无独立净树改动 |
| 29 | acf7a076dcb15924719a786ca4f079acbc32df88 | fa5367ed535c338fb8ef4f37f610e0b91b04e5a9 | fix(exo): admit preload when the tail is already buffered | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 30 | 28e623902e45f937a13c2567096da8d829ece83c | fa5367ed535c338fb8ef4f37f610e0b91b04e5a9, acf7a076dcb15924719a786ca4f079acbc32df88 | merge(exo): admit preload when the tail is already buffered | 纳入 merge 历史；最终树等于第二父，无独立净树改动 |
| 31 | 2c33a96c0f3fc11bb140e4537db3c22b1fb13076 | 28e623902e45f937a13c2567096da8d829ece83c | fix(exo): set preload runway below the measured buffer ceiling | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 32 | fbccaa4e6b7fb848e8ab170ae9e0fc6922931b2d | 28e623902e45f937a13c2567096da8d829ece83c, 2c33a96c0f3fc11bb140e4537db3c22b1fb13076 | merge(exo): set preload runway below the measured buffer ceiling | 纳入 merge 历史；最终树等于第二父，无独立净树改动 |
| 33 | 99d5d72bad19738d9f6e9bb150203c37a3d1a1a7 | fbccaa4e6b7fb848e8ab170ae9e0fc6922931b2d | fix(exo): distinguish next-episode resolver failures and route rejection | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 34 | 735e6b2d32f04285aae9bc85872e6cdae95b668b | fbccaa4e6b7fb848e8ab170ae9e0fc6922931b2d, 99d5d72bad19738d9f6e9bb150203c37a3d1a1a7 | merge(exo): preserve resolver failure stages and explicit route rejection | 纳入 merge 历史；最终树等于第二父，无独立净树改动 |
| 35 | 1688948d1087468d14919aaad0f13f8b00347740 | 735e6b2d32f04285aae9bc85872e6cdae95b668b | fix(exo): admit verified extensionless MP4 for next-episode preload | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 36 | 29d9c591630c15d52302f845a9604c53622d7438 | 1688948d1087468d14919aaad0f13f8b00347740 | fix(exo): admit progressive next episodes by detected media content | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 37 | b1175d7be21cc015b413b1d58539069e8975251a | 29d9c591630c15d52302f845a9604c53622d7438 | fix(exo): broaden HLS episode preload with isolated request state | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 38 | 3de1622f524d8f77ba4a1d01c395fa885b0e46fa | b1175d7be21cc015b413b1d58539069e8975251a | fix(exo): indicate rendering tail at the timeline endpoint | 被后续 4fabc3da54ab9dda2fa6af951390b06732b601b1 撤回；最终不显示该提示 |
| 39 | 4fabc3da54ab9dda2fa6af951390b06732b601b1 | 3de1622f524d8f77ba4a1d01c395fa885b0e46fa | revert(exo): remove the tail playback display hint | 保留撤回记录；使临时片尾提示不进入最终树 |
| 40 | c06278cda3caf945dd809d8afef445b298299795 | 4fabc3da54ab9dda2fa6af951390b06732b601b1 | fix(mpv): allow next-episode preload with disk caching enabled | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 41 | e705982e02e0a243d8c6afa0efe5afaa9954cb89 | c06278cda3caf945dd809d8afef445b298299795 | fix(mpv): accept valid ranges with unknown media length | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 42 | d083b0ada48b126ea36bbfe44ff210449ff1f762 | e705982e02e0a243d8c6afa0efe5afaa9954cb89 | fix(mpv): preserve HLS ad policy and scoped request identity in preload | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 43 | 84dbcc5b885814fd1f81c8bbb60cee5292f75d8b | d083b0ada48b126ea36bbfe44ff210449ff1f762 | fix(mpv): carry advertising time ranges through protected VOD handoff | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 44 | f3105f9197fa2a5fc2afbbc175ebef8ea9699d1f | 84dbcc5b885814fd1f81c8bbb60cee5292f75d8b | feat(mpv): record correlated VOD preload and ad seek evidence | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 45 | ab4aa10bcb96e252ccdc5be4256b83c96e6949b7 | f3105f9197fa2a5fc2afbbc175ebef8ea9699d1f | fix(mpv): show next episode setting and recover yielded preload once | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 46 | a8e549e1875c4f4bb0fcc03ffc7346e3ac3f61d4 | ab4aa10bcb96e252ccdc5be4256b83c96e6949b7 | fix(mpv): log exact foreground cancellation decisions | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 47 | 39eb4ff56de60bc2b61b8da9cd205844d2037465 | a8e549e1875c4f4bb0fcc03ffc7346e3ac3f61d4 | fix(mpv): retain armed successor through transient tail buffering | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 48 | 48313cb901e657f1d26f4058fda30e808508960d | 39eb4ff56de60bc2b61b8da9cd205844d2037465 | fix(mpv): align preparation with existing tail buffer tolerance | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 49 | 287058507bcfda58cb39fc92faaffb2e068ef202 | 48313cb901e657f1d26f4058fda30e808508960d | fix(mpv): keep queued successors alive beyond resolver cache TTL | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 50 | 72f8a484ddf5d69719b1f06f5a45dc7281a94206 | 287058507bcfda58cb39fc92faaffb2e068ef202 | fix(mpv): align protected episode preloading with native media formats | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 51 | f59ff7cde5e838213682c964ffb4872e12d31c93 | 72f8a484ddf5d69719b1f06f5a45dc7281a94206 | 修复(MPV)：预热下一集 HLS 首段并复用受保护响应 | 纳入目标提交历史；功能效果按其后续修正与最终树审查 |
| 52 | 842beb951a4b4d0aeee1d24833eb34dff8971e7a | 1da5e48154e5e8dd19d73d4939cd9268dda7a7e5, f59ff7cde5e838213682c964ffb4872e12d31c93 | Merge pull request #158 from webhtv/fix/mpv-queued-scope-lifetime-20261130 | 纳入 merge 历史；最终树等于第二父，无独立净树改动 |

本地审查补充：merge-base 到 dev2 有 3,431 个本地改动路径，上游新增 78 个路径，路径交集 37；真实 merge-tree 内容冲突为 19。18/18 个上游 merge 提交的树均与第二父相等，仅保留其集成历史，不重复计作额外树增量。ShortDramaQueueCoordinator 的本地/上游 blob 不同仅涉及 PROGRESSIVE_MP4 → PROGRESSIVE_HTTP；需把双端调用与回归测试统一改为上游枚举。OriginStorageContext.java 两侧 blob 均为 6983cb0299f36096ee3adce2c4c01a2906519765，是已覆盖内容，非功能冲突。上游和本地同步任务证据包括：

- target 中的 docs/C-TV-VOD-CONTROLLER-request-coordination.md：首阶段请求身份与主线程结果归属。
- target 中的 docs/E-SP14-exo-next-episode-preload.md：Exo 网络/缓存预载边界及回退证据。
- target 中的 docs/P12-mpv-episode-queue.md：MPV 本地租约/原生队列验收与未覆盖边界。
- docs/E-SP8-exo-short-drama-queue.md：本地设计历史与上游最新实现记录需要合并保留。
- 本地 app/src/main/java/com/fongmi/android/tv/ui/player/ShortDramaQueueCoordinator.java 已独立接线到两个 flavor；上游版本将 PROGRESSIVE_MP4 更名为 PROGRESSIVE_HTTP，属于可验证的准入扩展，调用点和测试必须同步采用上游语义。

## 最佳实践审查与方案比较

### 方案

1. 不变更：保留本地未接线的四文件原型而不合最新上游。这样不能把 52 个已提交更新同步进 dev2，且当前工作区原型缺少外部调用点，用户请求不满足。
2. 整支快照覆盖：把 dev2 文件逐个替换为 target 文件。不可取：HEAD 与 target 全树的 3,471 路径差异包含本地分支历史，不是本次上游增量；此法会丢失大量本地功能。
3. 本地适配的真实三方合并（推荐）：以共同祖先和完整 52 提交源 tip 建立双父合并；对已授权的 4 个未提交文件先验证归档，再由上游跟踪版本替代；按提交/最终代码评审 78 条源树增量，优先解决上游冲突语义，同时保留独立的本地分支行为与文档历史。验证具体 Exo/VOD/MPV/Python 路径，不升级依赖/native/ABI。

用户已经明确选定上游版本优先；第三方案不是再请求批准，而是将源权威决定限定在可审查的 merge-base 增量之内。

### 证据状态

### 2026-12-01 源证据复核与实施门结论

本次访问日期统一为 2026-12-01。以下证据可决定实现取舍，但不替代本地验证。

| 等级 / 来源与版本 | 已读取的具体合同 / 适用范围 | caveat / 决策影响 |
| --- | --- | --- |
| A — target 842beb951a4b4d0aeee1d24833eb34dff8971e7a 的 NextEpisodeRequest.java:35-55,91-178；NextEpisodePreload.java:753-785；NextEpisodeStartupDataSource.java:62-155 | HTTP 请求身份、strong ETag、206 和表示长度验证；先验证网络后缀再暴露缓存前缀；显式 max-age 加 Age/Date/response-delay，120秒复用上限 | 保留 fail-closed 行为；不得缩为只看 URL/原始解析时间。public/private/Vary 的全部拒绝是本项目保守策略，不是 RFC 要求的唯一方案 |
| A — RFC 9111（June 2022），https://www.rfc-editor.org/rfc/rfc9111.txt ，§§3.4,4.1,4.2.3,5.2.2.4–5.2.2.7 | partial response 拼接需 strong validator；Vary 需匹配；响应延迟计入年龄；no-store 禁止存储 | 私有 cache 可存 private，正确匹配时可存 Vary；本轮不扩张该支持。RFC 原文由只读研究实际读取，带 query 的模型摘录不作权威证据 |
| A — RFC 8216（August 2017），https://www.rfc-editor.org/rfc/rfc8216.txt ，§§4.3.2.2/4.3.2.4/4.3.2.5/4.3.3.4/4.3.3.5/6.2.1 | BYTERANGE、KEY、MAP、ENDLIST、PLAYLIST-TYPE；初始化和媒体片段不同，VOD 不变清单与结束标记含义不同 | bounded disk 路径保留 5s target/2MiB application-read budget、显式 VOD/同源/无加密/完整范围限制；不能把其限制复制到较广的 prepared/native HLS 队列 |
| A — target NextEpisodeCache.java:99-119,121-192,225-271；NextEpisodePreload.java:552-563,648-668；NextEpisodeRequest.java:59-75 | 真正取消 OkHttp calls 并等待 openSources 归零，cache-session 持有到资源实际关闭，独立命名空间写/只读消费 | 布尔取消不等于停止流量；2MiB 为 application-read 上限，非总 wire/TLS/kernel 字节；5s 为目标非完整解码时长保证 |
| A — AndroidX Media3 官方 https://developer.android.com/media/media3/exoplayer/downloading-media 与 https://developer.android.com/media/media3/exoplayer/preloading-media/preloadmanager/concepts （后页更新 2026-10-28） | cache instance 共用、read-only CacheDataSource 的 setCacheWriteDataSinkFactory(null)；PreloadManager 与 Exo 同 builder、实际 MediaSource 交付和 release | 本地 ASS/DV/diagnostic factory 合同优先保持，不能据官方示例重造播放器；non-evict offline download 示例不构成移除 transient cache 淘汰的依据 |
| A — MPV v0.40.0 DOCS/man/ipc.rst 和 input.rst，https://github.com/mpv-player/mpv/blob/v0.40.0/DOCS/man/ipc.rst 与 https://github.com/mpv-player/mpv/blob/v0.40.0/DOCS/man/input.rst | 异步回执可与事件交错、request_id 只关联命令；loadfile 返回不证明真正加载；remove current 会停止当前项 | target Lua 采用 epoch、exact base/successor native IDs、EOF/start/file-loaded 联合判断，不改为 optimistic append success；本地锁 sources.mpv 确认 pin cca559b41ceb0bb7731cf6ef2e1f33276cd30c42（0.41.0-940），本轮无 native/lock 改动，实际 shipped-binary 行为仍要由风险定向测试验证 |
| A — target webhtv_vod_queue.lua:95-126,167-225；VodEpisodeQueue.java:71-111；NextEpisodePreload.java:270-304 | 已入队的 native ownership 不等于 resolver TTL；仍需 selection/session/ad-policy 所有权 | 不复活被撤回的尾进度提示；原始解析、HTTP cache、native queue 三种生命周期不得混为一谈 |
| B/A — upstream PR https://github.com/webhtv/webhtv/pull/158 与 target 的 docs/P12-mpv-episode-queue.md:223-251 / f59ff7cde5e838213682c964ffb4872e12d31c93 的源码测试 | PR 确为 51 commits 经 target merge 纳入；最终 HLS selected-segment warm 256KiB，修复 MAP误报、BYTERANGE偏移、unknown-total伪206和 PART/full 选择 | 记录中的120 host tests和设备结果不复用为本地证据；实际源矩阵包括一项 Exo HEVC 3840×2160 decoder configure failure、无后继首帧，不能声称所有4组成功 |
| B — FongMi/TV@2112cb48cf6570818ac578df011925a0a3494369，ExoPlayerSession.java:27-80 与 VodPreloader.java:33-89 | mature upstream 的单候选、请求身份与实际 MediaSource handoff/release 模式 | 不照抄其64MiB/10s资源政策、不整移整个控制器 |
| C — https://github.com/androidx/media/issues/3445 （报告 Media3 1.11.1）与 https://github.com/mpv-player/mpv/issues/7225 （历史0.30.0） | 分别提供释放后保留风险、命令成功但未播放的现场反例 | 只用于确定生命周期/时序验证，不据此宣称本地存在相同缺陷，不扩大依赖升级范围 |

证据分类：精确代码/测试/历史、官方规范、上游PR/revert、成熟项目实现、现场问题报告均已有适用源。PR API review-comments/issue-comments 端点为403 rate limit，无法证明不存在额外讨论；现有 PR 页面、完整提交历史和 revert 可决定本次三方合并方案，此限制保留为审查边界而非假称讨论完备。无新算法、量化性能承诺，论文/一般博客对已确定协议与生命周期合同不适用。配置代理样例 127.0.0.1:7897 拒绝连接；读页桥由云端 reader 抽取源正文，非直接从本机代理成功获取。浏览器 query 摘录不是原文，已排除为规范依据。

只读研究子任务发生7个搜索字符串超过5个上限的流程违规，已立即停止其进一步查询并如实记录；该违规不产生任何代码/构建/外部状态变更。逐提交审查独立完成52项和78路径，两项审查均未运行测试。

实施门裁决：采用现有计划中的窄适配真实合并，不以代码审查当作 release acceptance。完整保留目标最终 HLS range/media-role 修复与 fail-closed 冷路径；本地缓存/工厂、native runtime 和两端接管合同待本轮验证，不在实施前伪称无回归。没有必须更换依赖/ABI或新增产品决定的证据；源身份/范围/归档/回滚已确定，可开始真实合并。验收门仍开放至本地定向编译、JVM/Python 和适用设备证据收集完毕。

### 执行拓扑与验证顺序

- Hybrid：Lead 冻结源/guard/归档、创建 merge 并处理文档并集；一个集成执行者在 app/src、catvod/src、chaquo/src 内处理所有耦合源码/测试冲突，Lead 不并行改其文件；另做独立验收。
- 顺序：先 VOD/Exo 接线和本地工厂/调用兼容，再 MPV 队列及 Python resolver 接管；同一次真实双父合并，不拆散必须同步编译的共享接口。
- 首次验证以双端 ARM64 Java 编译、VOD/queue/transport/changed source contract 测试、Chaquo Python 契约为主。共享 Lua 用原始 runtime fixture；若可用设备与隔离安装可行，再运行受控自然切集/取消/seek/cold fallback；不改变正在使用的播放器现场。
- 风险路由：枚举更名同步全部调用与测试；36+本地共触路径逐hunk保留无冲突合同；归档的未跟踪原型不参与目标编译；HLS后继与磁盘cache区别保持；原生队列成功必须看精确ID与实际loaded/首帧而非仅queued事件。未验证的性能只陈述边界。


## 验收、验证与回滚

1. 合并提交以 target 为第二父，完整包含 52 个可达提交；无冲突标记，最终 diff 只体现本次三方合并结果，不凭 HEAD-target 快照差误删本地代码。
2. 上游 78 条树增量每项均在完整账本有明确处置；三份同路径 Java 文件采用 target 版本，第四个本地测试保留在校验过的归档；ShortDrama 调用点及测试对齐新的 HTTP progressive 枚举，E-SP8/评估文档保留本地历史并加入上游记录。
3. 按风险运行VOD/Exo/MPV及本地接缝定向测试与双flavor ARM64 Java编译；Python/Chaquo变更运行相关discovery。执行过的定向组必须0failure/error，不以未执行的Android设备测试或mobile JVM全量冒称通过；设备端预载/队列若未实测，明确报告边界，不以JVM测试冒称端到端性能。
4. git diff --check、unmerged=0、仓库范围内冲突标记=0；task guard 最终 check/finish 通过，创建一个本地提交和唯一 annotated recovery tag，不 push。
5. 回滚只用 git revert -m 1 <merge-commit>；忽略归档副本仅作灾难恢复，不以回填到生产路径替代提交回滚。

## 集成 run1 结果与Lead独立验收（历史候选，后由run2修正放行）

- c129-integrator run1/3完成17个源码/测试冲突；Lead完成2个文档冲突，U=0。SOURCE/TEST73路径，+11,870/-216，HEAD/MERGE_HEAD未变，无依赖/lock/native/build文件改动。六个上游核心request/preload/cache/startup-source/MPV-transport/Lua对象与MERGE_HEAD逐blob相同。
- 源码决策保留local App轻量process/origin/crash门、独立Python模块owner/generation/诊断、显式kernel与playback-key、initial position、字幕/内容路由、历史与倒序、ASS/DV/diagnostic/extractor/cache namespace。新一般VOD预取对origin会话和已经拥有本地短剧队列的会话拒绝准入，防两个owner修改同一native playlist。
- Lead实际读取app/build/c129-integration/integration-evidence.md、全部source-paths/source-stats、六核心blob报告；并独立解析保存XML，以后组覆盖同名suite而非重复累计：当前候选23个唯一Java suite186项，0failure/error/skip（Exo/VOD98+MPV88）。这是run1候选证据，run2相关生产修正后必须另行验证。

| run1检查 | 实际结果 | 原始日志/证据 |
| --- | --- | --- |
| 双端ARM64 Java最终编译 | 两任务实际执行，mpv测试联合命令BUILD SUCCESSFUL 1m23s | app/build/c129-integration/mpv-tests-1.log |
| 第一次Exo选择组 | exit1；97测试中54通过43失败；失败均Robolectric setup前no conscrypt_jni | exo-tests-1.log与exo-xml-1/ |
| 失败组+硬化契约重跑 | exit0；47/47；0failure/error/skip，BUILD SUCCESSFUL5m26s | exo-tests-2.log与exo-xml-2/ |
| MPV选择组 | exit0；9suite88/88，0failure/error/skip | mpv-tests-1.log与mpv-xml-1/ |
| Python3.10 discovery | exit0；59/59，1.432s；按本地(instance,owner)API适配，保留byte-hash/stale-PYC/隔离断言 | python-5.log |
| 硬化契约独立host检查 | exit0；4/4；包含comment-only负向fixture | contracts-host.log |

失败诊断与重试：compile-4..8每次因具体merge语法/重复method/不正确flavor调用修正后才重试，详见integration-evidence.md；早期反斜杠损坏的shell invocation未实际执行，不作成功证据。Conscrypt环境修复仅给3个失败suite与MPV Android parser加仓库13处已有的@ConscryptMode(OFF)，不改生产TLS或业务断言。离线SDK jar仅复制进ignored任务目录，不改全局cache/config。成功未变的Python59及Exo54不做重复运行。

### Lead发现及路由的缺陷：run2/3已关闭（完整因果留档）

1. SPEC-P1：新native后继忽略本地EpisodePositionCache已有续播位置，isApplying分支跳过正常startPlayer/onPrepare/setPosition会从0起播；必须像既有短剧队列一样拒绝saved-position后继，让其走冷续播。
2. SPEC-P2：saveVodQueuePredecessor仅保存History总快照，未按分集cache保存捕获的前集position/duration，updateHistory(next,false)又绕过原先写入；必须复用本地saveShortDramaEpisodeProgress并保留incognito/TMDB-pending守卫。
3. INFRA-P1：MediaSourceFactory prepared/startup分支cache→tracked→priority直接建source，漏普通路径的ExoHlsAdblockDataSource，HLS可能绕过既有广告清单过滤；必须在运输验证/缓存之上保留既有adblock wrapper，确保prepared type4/scoped请求验证不被破坏。

三项均已路由原c129-integrator同brief run2/3。生产改动仅3文件+6/-3；两flavor logicalVodQueueTarget均拒绝hasShortDramaStoredPosition(next)，两predecessor回调在!incognito内复用saveShortDramaEpisodeProgress，MediaSourceFactory在selected cache/resolving之外、byte tracking之前包裹ExoHlsAdblockDataSource。既有TMDB-pending/ambiguous-season/cache-enabled守卫与read-only/validated transport保持；Lead未编辑该源码boundary。三个新source regression在修复前均红；实际prepared HLS链因无wrapper红、实际leanback cache两项因stored-successor准入与未存predecessor红。修后一次run2-green：双端Java真实compile，4suite11项0failure/error/skip，包含3source/2cache/1actual prepared-startup-chain+file://refusal/5existing matching-rule content-removal。原测试fixture失败均在run2-evidence.md分类，不把harness失败当语义red。两原reviewer随后按最小差异复审，三项原finding全部addressed，无新增具体问题。

### 运行环境与额外工件处置

- 只读reviewer在空env的Node子进程启动原生Windows PowerShell定位git，11:09生成字面目录%SystemDrive%/ProgramData/Microsoft/Windows/Caches，造成guard四项scope violation。该目录开工时不存在，具体调用与CreationTime吻合，但不把来源推断当作业务代码事实。Lead先列出精确4文件、大小与SHA256，安全移动到ignored .codex/task-state/archives/C129-windows-runtime-cache-20261201-1115 并逐个复核哈希，未删除或stage任何文件；guard重新PASS。后续review不再启动该原生PowerShell。
- Lead找到已安装desktop MPV解释器，运行原Lua fixture未改文件：log在0.034s写vod_queue_runtime_test: PASS并请求Quit。Windows mpv.com console launcher仍未在30s退出，已停止本次own launcher，后续确认无本任务残留进程；不重跑已完成的断言。仅记录Lua断言PASS/进程退出不确定，desktop v0.41.0-dev-g41f6a6450不代表Android pin或native切集/首帧。日志lead-lua-runtime.log/json留在ignored证据目录。
- 未安装/操纵设备，无native/decoder生命周期、首帧/真实切集时序、吞吐/功耗实测。上游开关默认false，功能只对主动开启且通过准入的会话运行；保持冷路径与现有功能合同，不宣称全场景无回归或提速。未测边界不会记作通过。

## 最终Lead独立验收与关闭决定

- 原执行者run2/3完成，同一brief未超过3次；两个独立只读reviewer各run2完成。SPEC复核确认cold续播位置保留、捕获predecessor写per-episode cache且incognito/TMDB-pending不变；INFRA复核确认prepared/startup HLS使用选定的validated/cache chain→local adblock→tracking→priority，目标拒绝仍位于内层。没有剩余本次已确认缺陷。
- Lead实际读取最终run2补丁、实际activity/cache与HLS source-chain fixture、原ad-cleaner matching-rule测试、red/green日志和新鲜XML；source-contract经quote-aware去注释与negative fixture防假绿，仍明确是源码接线证据非UI/native runtime。
- Lead重新计算逐testcase身份，以后组覆盖同名case：197个唯一Java定向检查当前0failure/error/skip；run1的原4个contract与run2新3个case合并而非按suite简单替换。Python59/59不重跑。最终双端ARM64 Java实际执行且BUILD SUCCESSFUL1m20s。没有重跑成功未变检查。
- Lead独立计算run2-before/after和当前工作文件：75/75 SHA256精确匹配；原本地归档4/4大小和SHA256精确匹配。中途Lead自写PowerShell验收脚本的紧凑表达式错误导致全部误报drift，后检查明确manifest schema并改为map+显式比较，实际无文件漂移；未为此重跑构建或测试。结果保存app/build/c129-integration/lead-acceptance-evidence.json。
- 78条上游增量中OriginStorageContext.java与catvod Path.java为已覆盖等价内容，无净差异；最终额外5个source/test路径仅C129契约/两项behavior测试和两项Conscrypt host配置，无产品范围扩张。无tracked删除，无native/lock/依赖/build改动；源端完整52提交保留在第二父历史，18merge记录不另算树增量，尾进度提示revert保持有效。E-SP8历史与评估索引按并集保留，未拿上游快照覆盖dev2。
- UI变化仅新增默认关闭的next-episode设置行及文案，未调整既有样式/布局语义，按加法变更无需before/after截图；没有安装设备或声称实机验收。Lua原fixture在现有desktop MPV中断言PASS且请求quit，但launcher未正常限时退出，保留该限制，不将其算作Android runtime通过。
- 未验收边界：mobile JVM全量/两端Android instrumentation、真实媒体连续切集与冷路径seek/decoder首帧、native生命周期及性能未运行。新功能开关默认false、严格准入与冷回退不变；本次交付定义是已审查并通过相关编译/host定向验证的源码同步，不是发布/设备/性能认证。已知上游HEVC失败现场不归因成本地新增缺陷；无性能收益保证。
- 代码审查发现的问题全部修正并复审；Conscrypt host环境仅test annotation按既有先例隔离；extra Windows cache四文件保全归档并恢复guard；PR discussion API限制与研究查询超额事件如上记实，不伪装证据完整。没有把确定回退留给用户自行承担。
- 最终checkpoint检查的首次失败是Git Bash PATH缺rg，而非文档内容：日志明确rg: command not found。已定位本机DSH bundled ripgrep-win32-x64/bin/rg.exe，仅为该验证子进程补PATH后运行同一只读检查，不改脚本或全局配置、不降低门槛。
- 关闭：仅一次task_guard finish提交与立即annotated recovery tag；提交与标签的真实坐标以finish输出为准，不为回填ID再造文档提交。task guard恢复ID为C129-upstream-sync-silent1566-20261201。回滚git revert -m 1 <真实merge commit>；本次不push、不PR、不发布。

## 当前执行状态

- 最终源码和定向验证由Lead独立接收；两个run2 scoped review均accept。唯一下一步是运行最终checkpoint/scope检查后task_guard finish原子提交并立即恢复tag。没有在文档中伪造尚不存在的commit/tag。
