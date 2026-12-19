# MERGE-BETA-TV-PERF-20261202 — dev4同步最新beta并提交电视性能PR

## 目标与决策

- 用户明确要求提交、推送、合并beta最新代码、PR到beta并使用中文描述。L2-Clear / Lead-Core分支集成；只读审查辅助，不重写或覆盖源分支。完成标准：将最新origin/beta合入dev4、保留所有已验收C37–C63性能改动、集成验证通过后原子提交/本地恢复标签、普通推送dev4并创建dev4→beta中文PR。不直接push beta、不自动合并PR、不强推。
- 现有功能已本地提交27次，无未提交功能代码；基线dev4=4089990774e19e409f4f9b85ac54267f0d8c4516，origin/dev4=bd22f0a960a1aab449d40b24922654319dfc0688。共同祖先为该origin/dev4提交；最新获取origin/beta=2ac9e86b8899427379c126c2c6dbce9e8fe8e5ed（beta侧独有6个提交）。保留已发布历史，不rebase或squash既有提交。
- 两份任务前脏文件：docs/upstream-player-dependency-merge-assessment-2026-08-20.md、docs/C-TV-PERF-16-detail-overlap.md，均保护，不stash、不清理、不提交。保护SHA256保存在仓外protected-before.json。
- guard MERGE-BETA-TV-PERF-20261202 / standard范围精确为beta增量31文件及本文共32个路径。传入仅Java/资源/测试/记录，未改依赖、native、ABI或二进制归属。不手工修改beta业务代码，不重新设计已验收同步功能。
- 2026-12-02约00:16 CST（UTC+8）定界：合并/复核3–5分钟、构建测试8–15分钟、提交/tag/push/中文PR3–5分钟，目标00:30–00:41。网络fetch先前约4分半；时间滑动后仅继续必要闭环，不增加APK/设备或全ABI验证。

## 合并证据

- beta传入31路径，dev4性能增量48路径，文件交集0，保护脏路径交集0。beta包含混版本手机/TV安全同步与无对接码旧版显式APK/config推送，以及其既有审查/验证记录；本任务保留原实现与安全提示，不新增兼容承诺。
- git merge-tree --write-tree预演退出0；实际git merge --no-ff --no-commit beta提交后MERGE_HEAD精确为2ac9e86b8899427379c126c2c6dbce9e8fe8e5ed，HEAD仍4089990774e19e409f4f9b85ac54267f0d8c4516。预测及实际index树均a67bdcc79b1ccc36891553435fda832aaaed90dd。
- 31个incoming blob与beta逐一相同，48个dev4 blob与原HEAD逐一相同，两侧mismatch0；unmerged index为空，两份保护文档SHA256均未变化。预演程序显示predictedTree=a是PowerShell把单个字符串[0]打印首字符，读取已保存完整预演日志并对比实际树确认一致，未重跑merge。
- 现有open dev4→beta PR查询为空；origin为https://github.com/Silent1566/webhtv.git，gh已登录，最终创建PR遵循同库base beta/head dev4。不新建远端beta写入，不创建重复PR。

## 任务书与验收

|任务|运行次数|状态|边界/验收|
|---|---:|---|---|
|M1 合并核心|1/3|已完成无提交合并|31个incoming路径及本文；两侧blob保留、脏文档不变|
|R1 只读审查|1/3|已返回并由Lead验收，无阻断|C37–C63的Controller净差异、相关测试/docs；无写权限，无测试/构建副作用|
|V1 Lead验证|1/3|通过：37组272项，手机Java编译成功|合并树上ARMv7定向单测、手机Java编译，记录新鲜XML/退出码/源码hash|
|P1 本地与远端闭合|1/3|最终验收通过，立即执行闭合|验证后guardfinish原子merge commit/tag，普通dev4 push，中文beta PR|

- R1交付为审查发现而非最终通过；Lead读取最终差异、核对每个验收条件并运行V1。审查工具列出deepseek-official/gpt-6.1-sol，无Session allowlist记录，不称为授权路由。使用显式provider/model；孩子只读C37–C63净差异与本任务相关文件，不改文件或代做Git闭合。
- V1最小风险覆盖：现有PlayerOsd定向套件与屏显设置；beta新增LAN同步/旧HTTP推送、Backup/SyncOptions和相关UI generation契约测试；受影响手机Java编译。不运行全ABI/native/完整APK或设备；beta已有设备fixture证据仅作背景，不冒称本轮实测。
- 编译/单测完整日志仅保存一次，读取尾部摘要和本轮新鲜XML；测试和审查并行。无重要/阻断发现才提交和推送，不将child结论或旧日志当作通过。代码内容未手改，无新增视觉风险，未追加截图。
- 回退：合并提交前可git merge --abort（两份脏文档未受碰触）；已提交后通过独立revert merge需新任务，不重写已推送历史。恢复标签记录安全已验证合并状态，按用户push权限仅推送当前dev4与本次新建恢复标签，不一并发布历史未推标签。
- PR中文描述使用origin/beta...合并HEAD的净差异，不把beta同步功能当成dev4新增功能；明确受控调用计数收益和未测CPU/帧率/整机收益。

## 最终验收证据

- R1运行1/3只读完成：精确审查bd22f0a960a1aab449d40b24922654319dfc0688..4089990774e19e409f4f9b85ac54267f0d8c4516的Controller全部净差异、20个对应测试类及C37–C63记录，无新增重要/严重回归或具体阻断；155个源码@Test仅是静态证据，不冒称运行通过数。未改文件/Git状态，未运行构建或测试。
- Lead独立读取最终Controller净差异，复核当前轮复用、Format七项补全与输入不变、空错误/sentinel、阈值和结论优先级；staged git diff --check退出0。结合两侧blob精确保留与新鲜集成结果，全部本任务验收条件通过，没有发现需要扩大范围或返工的具体缺陷。
- V1在本次合并源码上一次执行，2026-12-02 00:49:47 CST结束：Gradle退出0、BUILD SUCCESSFUL in 24m 4s；37个新鲜XML套件、272项测试，failures/errors/skipped均0。28个PlayerOsd套件201项，PlayerDisplaySettingSyncTest 14项，8个LAN/兼容/对话框契约套件57项；未把旧XML或审查静态计数当作结果。
- 同一命令的:app:compileMobileArmeabi_v7aDebugJavaWithJavac成功，日志第275行记录该任务；运行使用--offline --no-build-cache --no-parallel。编译/测试实际耗时超过原8–15分钟估计，保留同一进程收集结果，没有重跑或增加可选验证。
- 测试前后源码清单SHA256 mismatch=0；两份保护文档最终SHA256与protected-before.json逐一相同，未纳入任务范围。既有deprecation/unchecked与Gradle后续版本兼容提示未扩大本任务。
- 原始日志、37份本轮XML、test-summary.json、integration-result.json、Lead最终diff及保护清单保存在F:/temp/webhtv-tvperf/merge-beta-20261202/。

本轮一次性集成命令：

```text
./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests 'com.fongmi.android.tv.ui.custom.PlayerOsd*Test' --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --tests com.fongmi.android.tv.server.LanSyncProtocolTest --tests com.fongmi.android.tv.server.LanSyncClientTest --tests com.fongmi.android.tv.server.LegacyLanPushTest --tests com.fongmi.android.tv.server.LegacyConfigPushTest --tests com.fongmi.android.tv.bean.BackupSyncCompatibilityTest --tests com.fongmi.android.tv.bean.SyncOptionsCompatibilityTest --tests com.fongmi.android.tv.ui.dialog.LegacyPushEntryTest --tests com.fongmi.android.tv.ui.dialog.OneKeySyncGenerationGuardTest :app:compileMobileArmeabi_v7aDebugJavaWithJavac --offline --no-build-cache --no-parallel --console=plain
```

- 残余验证边界：未安装/发布APK、未做设备或全ABI实测；受控getter/Builder/join与分配减少不等于实测CPU、FPS、功耗或整机提升。刷新间隔、显示文本、诊断优先级、播放/选择行为不变；beta传入业务原样保留。
- 本文随最终guardfinish原子闭合；合并提交ID、恢复标签和远端PR以该命令输出及Git/平台记录为准，不为自引用哈希再增文档提交。推送仅dev4与本次新建恢复标签，PR base=beta/head=dev4，不自动合并。

## Recovery anchor

- MERGE-BETA-TV-PERF-20261202各任务运行1/3。R1/V1均已通过Lead验收；无未验证功能编辑或具体阻断风险。提交前dev4 HEAD4089990774e19e409f4f9b85ac54267f0d8c4516、MERGE_HEAD2ac9e86b8899427379c126c2c6dbce9e8fe8e5ed，合并业务树a67bdcc79b1ccc36891553435fda832aaaed90dd；两侧blob保留和保护文档hash通过。
- 本地提交/tag与远端闭合使用既定P1，不修改beta业务或保护文档；提交后回退需独立revert任务，不重写发布历史。远端结果以PR和Git记录为准。
- 唯一下一动作：执行P1闭合（guardfinish原子merge commit/tag → 普通push dev4及本次恢复标签 → 创建中文dev4→beta PR）。
