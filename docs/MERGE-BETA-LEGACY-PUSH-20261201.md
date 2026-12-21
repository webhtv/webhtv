# 合并 beta 最新代码并提交旧版推送兼容 PR（2026-12-01）

## 目标与范围
- 用户明确要求：提交、推送、合并 beta 最新代码、PR 到 beta，标题/描述中文。执行为将 origin/beta 合入当前 dev3，再普通推送 dev3 与本次恢复标签并创建 dev3→beta PR；不直接修改远端 beta、不自动合并 PR、不强推或重写历史。
- L2-Clear / Lead-Core：纯分支集成，预演无冲突。基线 dev3 107506447a7805e1c9de21c204f3b7d265810bc3；已普通推送该已验证提交与 recovery/ANDROID-LAN-PUSH-03/20261201144627-107506447a78。没有未提交 tracked 功能代码，不制造重复提交。
- 最新远端 beta：27640216c55910a99d5c3a02b5bf40229957a557，共同祖先 c2acd4c9867d712f47cf6b83cd5dd343e267eeff；dev3 独有2提交，beta独有38提交。仅合远端origin/beta；本地beta8951225da0dbd0842ec6f84e13b49028cbbbfe1f不是本轮来源。
- 原276未跟踪路径全部保护，tracked tree初始干净；guard MERGE-BETA-LEGACY-PUSH-20261201 standard已active，scope精确78个beta增量文件与本文，共79路径。原dirty不stash、不清理、不纳入提交。
- 时间2026-12-01约23:05 UTC+08:00；合并/复核3–5分钟，定向测试与双flavor Java编译5–12分钟，提交/tag/推送/中文PR2–4分钟；目标23:25左右。若缓存/网络慢，只继续必要闭环，不扩全ABI/设备验证。

## 决策与合并证据
- git merge-tree --write-tree HEAD origin/beta 退出0，预测树811baf3989cbe2ab6a87309a32679cd0ea89a8c6，无冲突；两边改动路径交集0。旧版同步/推送文件不会被beta同文件修改覆盖。
- beta 78文件 +7654/-191：电视列表/海报绑定、OSD文本/布局无变化时减少操作、剧集索引与标题缓存、播放速度测量、启动trace、NSD/远程同步调度及相应测试/测量文档。没有依赖/native/ABI/二进制归属改变；不改既有beta业务设计，不重新研究其性能结论。
- 只读审查 exact beta diff（NsdDeviceDiscovery/PlaybackRemoteSyncer/RemoteAgent/RemoteStore）确认是初始化/去重/trace，接口未改；完整保留incoming代码。参考 beta docs/MERGE-BETA-TV-PERF-20261201.md 的原分支209定向测试与Mobile编译记录（既有证据，不当本轮通过）。
- 比较：no merge不满足用户最新beta要求；rebase会重写已推送功能历史、不选；整文件ours/theirs会丢代码、不选；选无冲突no-ff/no-commit merge并由guard在验证后一次commit/tag。
- 已有功能提交：3afab8522383326628a1e5e9db19020ff3bcc059（手机/TV安全基线混版本同步），107506447a7805e1c9de21c204f3b7d265810bc3（真正无对接码旧端APK/config显式HTTP推送）。PR净差异以origin/beta...HEAD为准，中文说明不得混淆两种旧版。

## 验收与任务书
|任务|状态/runs|证据/边界|
|---|---|---|
|P1 已验证功能推送|accepted1|git push --atomic origin dev3+本次legacy恢复tag，退出0|
|M1 beta集成|accepted1|实际merge tree 811baf3989cbe2ab6a87309a32679cd0ea89a8c6；78 incoming blob逐一与origin/beta一致，30 feature blob与dev3基线一致；0 conflict/0 path overlap；无手工代码编辑|
|V1 Lead验收|accepted1|2026-12-01 23:25 +08；同一Gradle进程BUILD SUCCESSFUL：41 suite/276 tests，0 failure/error/skip；Leanback ARM64定向JVM、Mobile与Leanback ARM64 Java compile均通过；源码hash运行中0变更；CRLF-aware staged diff --check退出0|
|C1闭环与PR|accepted1|guard finish生成merge commit 6ea99fe5e56c57bbb559cde5fed7861643d08ddd和annotated tag recovery/MERGE-BETA-LEGACY-PUSH-20261201/20261201153108-6ea99fe5e56c；原子push dev3+tag退出0；PR #614 标题/描述中文，OPEN，head=dev3@6ea99fe5e56c57bbb559cde5fed7861643d08ddd，base=beta@27640216c55910a99d5c3a02b5bf40229957a557；未直接push beta/自动合并|

- 实際合并后必须 MERGE_HEAD=27640216c55910a99d5c3a02b5bf40229957a557，HEAD仍107506447a…直到guardfinish。没有冲突标记或unmergedindex，不手工改业务文件。
- 验证关键同步/旧HTTP发送、取消、配置字段、TLS安全门槛、NSD与远程同步/启动trace、剧集索引/速度/OSD改动对应回归；同一Gradle进程 --offline --no-parallel，Leanback ARM64定向JVM以及Mobile ARM64 Java。仅Java/契约集成，不全ABI/native重建或再次完整APK/设备上传。
- 既有trueprepairHTTP完整206146145-byteAPK、config/After与paired混版本fixture已在原提交通过；beta无重叠修改，本轮不做无意义设备重复。PR明确旧HTTP固有风险、显式选择和仅APK/接口地址范围；没有旧APK静默安装或全部历史版本保证。
- 验证期间任务源码/merge树hash保持；完整输出保存F:/temp/merge-beta-legacy-push-20261201，只读尾部摘要，不重复成功检查。若失败分类为本轮集成、环境或既有beta未通过，拒绝带已知缺陷推PR。
- 回滚锚点已推送107506447a…；未commit merge若失败可仅git merge --abort恢复（保护dirty不清理），已commit则revert merge需后续明确任务，不移动已发布tag。

## Recovery anchor
合并提交 6ea99fe5e56c57bbb559cde5fed7861643d08ddd 父节点为已推送 dev3 基线107506447a7805e1c9de21c204f3b7d265810bc3与origin/beta27640216c55910a99d5c3a02b5bf40229957a557；恢复标签 recovery/MERGE-BETA-LEGACY-PUSH-20261201/20261201153108-6ea99fe5e56c 已推送。78 beta blobs+30 feature blobs保持，41 suite/276 tests全通过，Mobile/Leanback ARM64 Java与CRLF-aware whitespace检查通过；Gradle日志与摘要在F:/temp/merge-beta-legacy-push-20261201。dev3+tag原子推送成功；中文PR #614 https://github.com/Silent1566/webhtv/pull/614 已确认OPEN，head为合并提交，base为beta27640216c55910a99d5c3a02b5bf40229957a557。未直接push beta、未自动合PR；276个任务前未跟踪文件未纳入提交。交付完成。
