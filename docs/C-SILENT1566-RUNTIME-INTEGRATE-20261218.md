# C-SILENT1566-RUNTIME-INTEGRATE-20261218 — 合并运行时扩展与远端最新代码

## Recovery anchor

- 目标：保留 Silent1566 双方历史，合入远端最新 5 个提交；中文合并提交、推送当前分支及本次新标签，检查本次触发流水线并修复失败。
- 本地起点：`033da3fb56eb136ad1968a94ba5042e6c6dc6ebb`（运行时扩展已提交并经双端模拟器验证）。
- 远端起点：`c59f5aaba9d070563f51c4f191aa2b726451ad06`；远端含偏移预载、手动选集自动播放修复与局域网管理路由修复。
- 保护：开始工作树干净，无预存脏文件；task guard `C-SILENT1566-RUNTIME-INTEGRATE-20261218`，范围为远端变更文件、现有相关测试与本文。
- 决策：用户已明确授权合并并推送。选择保留双方历史的 no-ff merge；不变更原运行时依赖/二进制或远端已提交的设置 UI。
- 冲突：唯一文本冲突 `SiteApi.resolvePlayer` 的 usePrepared 条件，合并保留本地 `!TorrentUrl.match(selection)` 与远端 `EXTERNAL_LOOPBACK_RAW` 来源验证。双端 VideoActivity 与 SiteViewModel 自动合并，保留请求所有权及 offset 接管方法。
- 已完成：冲突解决，双端相关 JVM 与主包/测试包构建、隔离设备验证、仓库不变量及治理测试通过；最终 90 文件合并快照零漂移。
- 风险闭环：首次 Leanback 动态夹具抽取旧 selectEpisode 签名，遗漏远端新增重载。仅给双端测试夹具补齐真实重载与 requestManualEpisodeStart 桩，保留原断言；重跑完整相关测试通过。无未处理的合并缺陷。
- 单一步骤：完成中文合并提交与本地恢复标签，推送 Silent1566 和本次标签，再收取关联 Repo Invariants CI 终态。
- 回滚：推送后用本次 merge commit 的 `git revert -m 1 <merge-sha>` 撤回远端整合；原运行时提交与恢复标签保留，不重写已发布历史。

## 验证记录

- 证据目录：`/var/tmp/webhtv-silent1566-merge.B2LVKDAa/`；合并快照 `merged-source-manifest.json`，90 个文件与本地源码零漂移。
- 合并前：`/var/tmp/webhtv-runtime-merge-baseline.log`，仓库不变量 PASS、治理 34/34、diff 空白通过。
- 构建：合并快照双端 ARM64 Debug 主包与 AndroidTest APK 构建成功；未改 applicationId 源码，仅隔离副本使用 `com.fongmi.android.tv.runtimeproof`。Thunder AAR、WASM、Python 制品与版本锁未变。
- JVM：Leanback 275/275（20 套）、Mobile 175/175（18 套），均 0 failures/errors/skipped；包括 Thunder、WASM 宿主所有权、预载/偏移/吞吐/显式选集、局域网对话框与旧 Loader。完整日志 `merged-leanback-final-tests.log`、`merged-fixture-mobile-tests.log`，摘要 `merged-junit-summary.json`。
- 模拟器：5561 API28，Leanback 9/9（26.266s）、Mobile 9/9（22.498s），原 6 项运行时测试及新增 3 项：loopback ALWAYS 无 15 秒等待、真实 VideoActivity 片头预载/片尾接管、关闭自动播放后手动选集启动。日志 `merged-device-leanback.log`、`merged-device-mobile.log`；隔离主/测试包均已卸载，原 `com.silent.android.webhtv` 保留。
- 最终门禁：`final-repo-gates.log`，仓库不变量、治理 34/34、工作树/暂存区空白检查与守卫通过。推送前远端仍为上述远端起点。
- 流水线：`.github/workflows/ci-checks.yml` 对 push 自动运行 Repo Invariants；Android Release 与 CNB 同步仅 workflow_dispatch，本次不主动触发发布。检查本次分支/标签推送触发且 SHA 匹配的全部运行；结果在最终交付中列出。
- 边界：线上 BT/swarm、API24/ARM32/16KiB 真机等未验证场景沿用运行时交付记录；本次不外推。
