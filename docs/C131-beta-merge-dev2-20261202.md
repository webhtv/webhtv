# C131 — dev2 合并 beta 最新代码并交付中文 PR

## Recovery anchor

- 目标：用户要求“提交，推送，合并beta分支最新代码，pr到beta分支，中文描述”。C130 已用 atomic push 将 dev2 与 recovery 标签推至 origin；本单位在 dev2 合入 beta 并在验收后再次推送、建立中文 PR，不直接合并 PR。
- 本地/回滚基线：d13758bbe5ce8e0c8e47c5fbfb90ffbbc2d33f5c；冻结 beta：3a4949852da22e736d32b5c212c6d2bacf431eac；共同祖先：c2acd4c9867d712f47cf6b83cd5dd343e267eeff。origin=https://github.com/Silent1566/webhtv.git，与 webhtv/webhtv 上游身份分开。初始工作树无 tracked/untracked 脏路径，原忽略诊断/构建证据保留。
- 本轮 77 个待合提交，真实树增量 164 路径 +18,625/-472；仅 App.java 与评估索引和本地 C129/C130 增量共触。merge-tree 预演 exit0，预测树 c86013551bf9f461a8cd706a788a4c378693dada。目录不做整体覆盖，保留本地 VOD/Exo/MPV/ASS 字幕和时钟补丁以及独立测试适配。
- 守卫 C131-beta-merge-dev2-20261202，upstream lane，scope 为上游 164 路径和唯一 C131 文档共165路径。不改 native/ABI/依赖/Media3锁，实际 beta 没有这些变更。回滚 git revert -m 1 <C131实际merge>，不 reset/rewrite。
- 已完成两路审查和定向验证。`dev2` 的本地基线与冻结的 `beta` 均保持在上述提交，暂存源码树与预演一致，未合并条目为零。下一步由任务守卫创建合并提交和恢复标签，随后推送 `dev2` 并创建针对 `beta` 的中文 PR。

## 已确定决定与最小计划

- Settled：当前 dev2 为目标；先前 C130 commit/tag 已推送。只推命名 dev2 和本次新 annotated tag；PR base=beta，head=dev2，中文标题及描述；不推beta、不合PR、不强推。
- 采用标准三方 merge --no-ff --no-commit，冻结当前beta而非不断追逐网络。若push被拒仅处理其原因，不对未经审查的新head重放。
- R1 topology：Lead负责唯一文档/索引、合并核心与最终closure；两个独立只读审查子任务各按Standards/Spec检查164源路径；一名验证执行者只写ignored evidence并跑风险相关检查，不修改生产或trackedtests。三项无写冲突，使用同类一致route。
- 本单位是已文档化同项目beta合并。风险主线是新增LAN版本/legacy明文兼容保护、startup/OSD/card/list去重性能逻辑以及本地App worker gate并存，不新增产品决定。

## 设计证据与方案裁定

- A/B，本次访问2026-12-02，来源为 frozen beta exact commits/files/tests。docs/ANDROID-LAN-SYNC-02-phone-tv-compat.md §1、§4 已决定 pinned TLS能力协商、404-only旧端兼容、401/403/TLS/unknown禁止降级、无副作用的载荷校验；docs/ANDROID-LAN-PUSH-03-pre-pairing-legacy.md §1、§4 已决定explicit legacy模式/riskconfirm、config-only范围和有限APK发送、不得自动明文fallback。必须按最终源树与安全tests验证，不能用“beta已merge”代替判断。
- A/B，docs/C-TV-PERF-01-low-end-tv.md §1、§3 保留decoder/buffer/cache/画质/布局/焦点默认，按源观测减少重复工作。beta各C-TV-PERF-02..相关记录与48个hosttests为主要验证来源。论文/一般博客不改变本次已定内部去重/惰性读策略；没有新性能收益保证，真实设备测量不外推。
- 外部规范已建立在本项目canonical upstream skill与前序任务记录；本轮不变更第三方依赖/native或外部协议，TLS/权限/载荷依据项目既有契约和beta单元/设备证据，若审查出现新安全决策再收敛，不凭推测加入实现。
- no change：不能满足用户合最新beta；unmodified beta tree replacement：会丢失C129/C130的上游播放器功能；窄三方合并：首选，无内容冲突，App初始化时保留VodResolveService轻量门，betastartup诊断仅普通App路径。逐个共触文件核验、保持所有相关测试。
- 所有源commit全部列下，不把文档/merge/性能测量标题省略。原已通过C130设备14/host93不重复，因为beta播放器源码与C130不共触；新增App/startup/OSD/LAN相关测试及编译覆盖最小关联风险。

## 验收标准

1. index中的source merge树与merge-tree预测相等（任务文档前），MERGE_HEAD是冻结beta；所有164paths纳入，仍保留上游Media3/Exo subtitle/tail核心和本地patch/锁。0 U/0真实conflict markers/无scope外tracked改动。
2. Standards/Spec两个只读回報所有具体问题要修正并复核；未证明的已有独立问题不扩修，实际阻断按界限路由，不带已确认回退发布。
3. mobile/leanback ARM64 Debug Java编译与所有可达incoming48hosttestclasses及最小本地C129/VOD邻接回归通过；scripts/perf测试和UI token检查通过。完整保存logs/XML，有0测试匹配的类不能谎称通过；环境失败按真实输出分类，不削弱断言。
4. UI本次仅新增legacyConfig按钮/confirm入口；原样式布局不回退，逻辑性能变化无需视觉capture，stock additive变化记录依据；如果审查发现风险视觉重排再要求同场景before/after。
5. Lead独立核完整diff/hash/XML和source范围，更新此记录及索引后由task_guard finish一次atomic logical commit立即annotated恢复tag；push--atomic只dev2/newtag，再gh pr create/update --repo Silent1566/webhtv --base beta --head dev2中文，不merge。

## 完整 beta 提交账本

| # | 完整commit | 完整parent(s) | subject | 处置 |
| ---: | --- | --- | --- | --- |
| 1 | 3afab8522383326628a1e5e9db19020ff3bcc059 | c2acd4c9867d712f47cf6b83cd5dd343e267eeff | feat(sync): support secure mixed-version phone and TV sync | 完整纳入 beta 历史；按最终树验证 |
| 2 | 107506447a7805e1c9de21c204f3b7d265810bc3 | 3afab8522383326628a1e5e9db19020ff3bcc059 | feat(lan): allow explicit APK and config pushes to pre-pairing apps | 完整纳入 beta 历史；按最终树验证 |
| 3 | 8be04d6ae6b2dee12083e5b792fbd779bf591183 | b842f54baa76f324f8425713b7c347f1de7567b5 | perf(player): query speed fallback only when needed | 完整纳入 beta 历史；按最终树验证 |
| 4 | e426619ecb59117609b3f577ed2851a504df488c | 8be04d6ae6b2dee12083e5b792fbd779bf591183 | perf(sync): coalesce overlapping automatic remote syncs | 完整纳入 beta 历史；按最终树验证 |
| 5 | 153ddab1a62082d4a988754db73fc17874abb023 | e426619ecb59117609b3f577ed2851a504df488c | perf(tv): add startup stage diagnostics and TV32 baseline | 完整纳入 beta 历史；按最终树验证 |
| 6 | 276b56b2f958ff508e5e754bc25193b6fbe6a2f3 | 153ddab1a62082d4a988754db73fc17874abb023 | perf(tv): prepare local discovery off the main thread | 完整纳入 beta 历史；按最终树验证 |
| 7 | 9f54b058e5a87c58bb8e4f8686e66730b2437fbf | 276b56b2f958ff508e5e754bc25193b6fbe6a2f3 | test(tv): add fixed-catalog D-pad performance baseline | 完整纳入 beta 历史；按最终树验证 |
| 8 | db4711bed4e688e785611b0584e4c1b14b74345d | 9f54b058e5a87c58bb8e4f8686e66730b2437fbf | test(tv): establish isolated TV32 Exo playback baseline | 完整纳入 beta 历史；按最终树验证 |
| 9 | a0be2a93808c01c899452c9b04ab92f46be68f5f | db4711bed4e688e785611b0584e4c1b14b74345d | docs(tv): record sustained TV32 Exo playback baseline | 完整纳入 beta 历史；按最终树验证 |
| 10 | db2c28ea3fe6052e8c96802e6f972abc2581609e | a0be2a93808c01c899452c9b04ab92f46be68f5f | perf(tv): reuse click callbacks on recycled VOD cards | 完整纳入 beta 历史；按最终树验证 |
| 11 | 62a5e02c5a17342762a2bdcc6eb6d09870910950 | db2c28ea3fe6052e8c96802e6f972abc2581609e | test(tv): profile D-pad frame stages and bitmap assignments | 完整纳入 beta 历史；按最终树验证 |
| 12 | 3c9d14eeeeedf8ffef12cd0bd25515f79f810302 | 62a5e02c5a17342762a2bdcc6eb6d09870910950 | perf(images): skip discarded VOD fallback drawable | 完整纳入 beta 历史；按最终树验证 |
| 13 | 0cf4dfec2081cb6d2d7870370d36fef018105aa1 | 3c9d14eeeeedf8ffef12cd0bd25515f79f810302 | test(tv): measure paired Exo first-frame startup phases | 完整纳入 beta 历史；按最终树验证 |
| 14 | 1c294bdfe22209bdf095c5aae544e6e7741d0faa | 0cf4dfec2081cb6d2d7870370d36fef018105aa1 | docs(tv): record Exo cold-start phase attribution | 完整纳入 beta 历史；按最终树验证 |
| 15 | 86cb191649c1d305715cbe860a4e2137a558ca16 | 1c294bdfe22209bdf095c5aae544e6e7741d0faa | docs(tv): isolate Exo post-selection startup delay | 完整纳入 beta 历史；按最终树验证 |
| 16 | 8224a08b7613ea7ab63ef7e4b4f12614e3266ee3 | 86cb191649c1d305715cbe860a4e2137a558ca16 | docs(tv): attribute Exo startup gap to update delivery | 完整纳入 beta 历史；按最终树验证 |
| 17 | b72baedf43c0f5400daf0be466424d8a56961054 | 8224a08b7613ea7ab63ef7e4b4f12614e3266ee3 | docs(tv): validate Exo dispatch gap without polling | 完整纳入 beta 历史；按最终树验证 |
| 18 | cde10fced96b3576fc531eaf01e9424bace69f9f | b72baedf43c0f5400daf0be466424d8a56961054 | test(tv): measure ordinary detail selection readiness | 完整纳入 beta 历史；按最终树验证 |
| 19 | e527506bdbdbc7735eafe1f778e4abd9dbf84c34 | cde10fced96b3576fc531eaf01e9424bace69f9f | docs(tv): attribute detail response-to-focus delay | 完整纳入 beta 历史；按最终树验证 |
| 20 | 573c9b4c134f285de04ee76e354d23f8e4bcd73c | e527506bdbdbc7735eafe1f778e4abd9dbf84c34 | docs(tv): attribute detail delivery delay to episode preparation | 完整纳入 beta 历史；按最终树验证 |
| 21 | 88b3bf475e01cfadcaa80d2e7fa3e3a1dbf80026 | 573c9b4c134f285de04ee76e354d23f8e4bcd73c | perf(tv): skip unused episode fallback titles | 完整纳入 beta 历史；按最终树验证 |
| 22 | 4d65bb0d0d7b2af2140c1f100a34242e94999bde | 88b3bf475e01cfadcaa80d2e7fa3e3a1dbf80026 | perf(tv): index deduplication for long episode lists | 完整纳入 beta 历史；按最终树验证 |
| 23 | a99392a534278234be9bb1f806141a744a954a28 | 4d65bb0d0d7b2af2140c1f100a34242e94999bde | docs(tv): measure long episode index allocation tradeoffs | 完整纳入 beta 历史；按最终树验证 |
| 24 | 43629b779b21acf8be442ee030684f8711a323d8 | a99392a534278234be9bb1f806141a744a954a28 | test(tv): baseline real detail-to-playback output | 完整纳入 beta 历史；按最终树验证 |
| 25 | 16592ce91e40940bb3a11a8b5a838b11c2d49c54 | 43629b779b21acf8be442ee030684f8711a323d8 | docs(tv): attribute formal playback media startup stages | 完整纳入 beta 历史；按最终树验证 |
| 26 | 15a93c5342f1664f48c20fc7c1f7d00a20372b71 | 16592ce91e40940bb3a11a8b5a838b11c2d49c54 | docs(tv): attribute formal playback extraction and selection | 完整纳入 beta 历史；按最终树验证 |
| 27 | 013168e8b41c42ae5b3c7f5238dd17ebd6db8104 | 15a93c5342f1664f48c20fc7c1f7d00a20372b71 | docs(tv): measure formal playback loader gaps | 完整纳入 beta 历史；按最终树验证 |
| 28 | 9c4dac564bba95ba54dd5fdc6cea1e6629fcbbc1 | 013168e8b41c42ae5b3c7f5238dd17ebd6db8104 | docs(tv): qualify range-confounded loader timings | 完整纳入 beta 历史；按最终树验证 |
| 29 | 40888d098665400e690b98f297a29169ead0e237 | 9c4dac564bba95ba54dd5fdc6cea1e6629fcbbc1 | test(tv): honor byte ranges in playback fixture | 完整纳入 beta 历史；按最终树验证 |
| 30 | 9eac1c87362885554a1483aa1f9127e4e1de6e28 | 40888d098665400e690b98f297a29169ead0e237 | perf(osd): skip unchanged title text assignments | 完整纳入 beta 历史；按最终树验证 |
| 31 | 4b715453d79d56b1ce02d1590731d2d53ff4af43 | 9eac1c87362885554a1483aa1f9127e4e1de6e28 | perf(osd): skip unchanged progress and traffic text | 完整纳入 beta 历史；按最终树验证 |
| 32 | 03042725af187b9fd1e157c27c42996a35af5cb4 | 4b715453d79d56b1ce02d1590731d2d53ff4af43 | perf(osd): skip unchanged mini progress invalidation | 完整纳入 beta 历史；按最终树验证 |
| 33 | 766fa618b1ee4af4f01d5d8b556d1bc698f3898a | 03042725af187b9fd1e157c27c42996a35af5cb4 | perf(osd): skip unchanged diagnostic size limits | 完整纳入 beta 历史；按最终树验证 |
| 34 | 5c6b2f5f81fb4fa87f786c0a5b1fe934143624e4 | 766fa618b1ee4af4f01d5d8b556d1bc698f3898a | perf(osd): skip unchanged diagnostics text assignments | 完整纳入 beta 历史；按最终树验证 |
| 35 | 5216f89ead4408b743585d782efd83af12fb7ed9 | 5c6b2f5f81fb4fa87f786c0a5b1fe934143624e4 | perf(osd): reuse diagnostics ratio formatter | 完整纳入 beta 历史；按最终树验证 |
| 36 | f753c62e566a7610469f1a172934ddcd32a47991 | 5216f89ead4408b743585d782efd83af12fb7ed9 | perf(osd): skip redundant white color resets | 完整纳入 beta 历史；按最终树验证 |
| 37 | 8f0a2800f1410a6574170cbefcbd477e4f60d112 | f753c62e566a7610469f1a172934ddcd32a47991 | perf(osd): reuse clock date container | 完整纳入 beta 历史；按最终树验证 |
| 38 | cf428f00a1fd1c1864f51f587018fe298353717d | 8f0a2800f1410a6574170cbefcbd477e4f60d112 | perf(osd): compare badge records without string signatures | 完整纳入 beta 历史；按最终树验证 |
| 39 | bd22f0a960a1aab449d40b24922654319dfc0688 | cf428f00a1fd1c1864f51f587018fe298353717d, c2acd4c9867d712f47cf6b83cd5dd343e267eeff | merge: 同步最新 beta 并保留电视性能优化 | 完整纳入 beta 历史；按最终树验证 |
| 40 | 27640216c55910a99d5c3a02b5bf40229957a557 | c2acd4c9867d712f47cf6b83cd5dd343e267eeff, bd22f0a960a1aab449d40b24922654319dfc0688 | Merge pull request #612 from Silent1566/dev4 | 完整纳入 beta 历史；按最终树验证 |
| 41 | 6ea99fe5e56c57bbb559cde5fed7861643d08ddd | 107506447a7805e1c9de21c204f3b7d265810bc3, 27640216c55910a99d5c3a02b5bf40229957a557 | 合并 beta 最新代码并保留旧版推送兼容 | 完整纳入 beta 历史；按最终树验证 |
| 42 | 22bf05dbca06d54a66ad273e51aa83e388913893 | 6ea99fe5e56c57bbb559cde5fed7861643d08ddd | 记录 beta 合并验证与 PR 交付结果 | 完整纳入 beta 历史；按最终树验证 |
| 43 | de954b065a5552e8131878d08ea73862e9360e8a | 22bf05dbca06d54a66ad273e51aa83e388913893 | diag(tv): trace activity recreation causes and configuration changes | 完整纳入 beta 历史；按最终树验证 |
| 44 | f8ae378afb3945f5c075bf4320fe6cf65b9a05fe | bd22f0a960a1aab449d40b24922654319dfc0688 | perf(osd): skip identical clock text bindings | 完整纳入 beta 历史；按最终树验证 |
| 45 | d398e36408ab990c52f9cdee7be25d8f7246b450 | f8ae378afb3945f5c075bf4320fe6cf65b9a05fe | perf(osd): skip formatting hidden network strategy | 完整纳入 beta 历史；按最终树验证 |
| 46 | 1b507b0ad5f116796852d09bc09dc08d2ef609eb | d398e36408ab990c52f9cdee7be25d8f7246b450 | perf(osd): read network rates only for remote Exo diagnostics | 完整纳入 beta 历史；按最终树验证 |
| 47 | 10e72a60d63a99c6954595bbe76dd4d5ba6c9ac3 | 1b507b0ad5f116796852d09bc09dc08d2ef609eb | perf(osd): remove unused audio passthrough text query | 完整纳入 beta 历史；按最终树验证 |
| 48 | 1ec178f088894c1d794fbbb559489c85d2265bba | 10e72a60d63a99c6954595bbe76dd4d5ba6c9ac3 | perf(osd): reuse current video details for MPV decoder text | 完整纳入 beta 历史；按最终树验证 |
| 49 | 5436bddfc90740d5416b29e3d71a09e96e4855eb | 1ec178f088894c1d794fbbb559489c85d2265bba | perf(osd): share track snapshot across diagnostic analyzers | 完整纳入 beta 历史；按最终树验证 |
| 50 | a039110e41cf3f026c123579af5cd9ddb888f7aa | 5436bddfc90740d5416b29e3d71a09e96e4855eb | perf(osd): avoid concatenating diagnostics only for emptiness | 完整纳入 beta 历史；按最终树验证 |
| 51 | 671a408eee7f3ee5792b6b7e944375d6f2a7645b | a039110e41cf3f026c123579af5cd9ddb888f7aa | perf(osd): read buffered percentage once per diagnostics refresh | 完整纳入 beta 历史；按最终树验证 |
| 52 | 326bb9690cb1179ca0b8c38f436ebde5938ff007 | 671a408eee7f3ee5792b6b7e944375d6f2a7645b | perf(osd): skip unused zero-count rebuffer duration reads | 完整纳入 beta 历史；按最终树验证 |
| 53 | a457216e1cc2d4ce4a635eb6f329dc795627042e | 326bb9690cb1179ca0b8c38f436ebde5938ff007 | perf(osd): compute bandwidth fallback only for remote Exo | 完整纳入 beta 历史；按最终树验证 |
| 54 | 2e6530115310fd90774a529d94843d77f8ad6c77 | a457216e1cc2d4ce4a635eb6f329dc795627042e | perf(osd): reuse dropped frame count within diagnostics refresh | 完整纳入 beta 历史；按最终树验证 |
| 55 | 44957d4b3dfdab0a9c8a87e3929f96e898884fe1 | 2e6530115310fd90774a529d94843d77f8ad6c77 | perf(osd): sample display and refresh rate once per diagnostics | 完整纳入 beta 历史；按最终树验证 |
| 56 | 20be0e47272a6579e5392e0ff9de518d6f3856ed | 44957d4b3dfdab0a9c8a87e3929f96e898884fe1 | perf(osd): skip copying identical Format references | 完整纳入 beta 历史；按最终树验证 |
| 57 | e97766c3f230de101caf96453febdcf1b00375d2 | 20be0e47272a6579e5392e0ff9de518d6f3856ed | perf(osd): reuse loading state within diagnostics refresh | 完整纳入 beta 历史；按最终树验证 |
| 58 | f7ad93d0fb83b72a53aaf75b887d7870ef778c18 | e97766c3f230de101caf96453febdcf1b00375d2 | perf(osd): reuse playback state within diagnostics refresh | 完整纳入 beta 历史；按最终树验证 |
| 59 | 567e025b55f2d4e5dca7da5e2c9eec751befe946 | f7ad93d0fb83b72a53aaf75b887d7870ef778c18 | perf(osd): reuse dropped frame rate within diagnostics refresh | 完整纳入 beta 历史；按最终树验证 |
| 60 | 7653ceb0fc1dd797c45e2231faf485d60e7cad0a | 567e025b55f2d4e5dca7da5e2c9eec751befe946 | perf(osd): reuse frame timing from experiment snapshot | 完整纳入 beta 历史；按最终树验证 |
| 61 | 55f51744f67e2ea8b0fd950bf46e51e00395e952 | 7653ceb0fc1dd797c45e2231faf485d60e7cad0a | perf(osd): reuse diagnostics text size within each binding | 完整纳入 beta 历史；按最终树验证 |
| 62 | e1a1793fbaf0ed751c0722673141ec5fdd4697aa | 55f51744f67e2ea8b0fd950bf46e51e00395e952 | perf(osd): skip proxy port lookup without a host | 完整纳入 beta 历史；按最终树验证 |
| 63 | 4f2eaf4a850330b458ac202a3858245b95a01eab | e1a1793fbaf0ed751c0722673141ec5fdd4697aa | perf(osd): reuse complete primary video formats | 完整纳入 beta 历史；按最终树验证 |
| 64 | bb3e626d8d5b9fc9e5a4f8fcca7b5e4fd99f9ab5 | 4f2eaf4a850330b458ac202a3858245b95a01eab | perf(osd): skip unused height lookup for invalid video width | 完整纳入 beta 历史；按最终树验证 |
| 65 | da845fd77e07c01b0175487702d3e2702ea98469 | bb3e626d8d5b9fc9e5a4f8fcca7b5e4fd99f9ab5 | perf(osd): avoid single-value network text join | 完整纳入 beta 历史；按最终树验证 |
| 66 | e5ad699cd3d01513401401b077811a248e8dd2e1 | da845fd77e07c01b0175487702d3e2702ea98469 | perf(osd): reuse parsed media bitrate values | 完整纳入 beta 历史；按最终树验证 |
| 67 | 2f319a25337d6f309901b7794f55462acdac09ba | e5ad699cd3d01513401401b077811a248e8dd2e1 | perf(osd): reuse fallback format bitrate value | 完整纳入 beta 历史；按最终树验证 |
| 68 | 39771468993107da0c61dda2c0d674affdb3bbf6 | 2f319a25337d6f309901b7794f55462acdac09ba | perf(osd): reuse immutable empty diagnostics snapshot | 完整纳入 beta 历史；按最终树验证 |
| 69 | f592e26e56dcfa689ef73d8a5497cdd2b943fdee | 39771468993107da0c61dda2c0d674affdb3bbf6 | perf(osd): share kernel type across configuration reads | 完整纳入 beta 历史；按最终树验证 |
| 70 | 4089990774e19e409f4f9b85ac54267f0d8c4516 | f592e26e56dcfa689ef73d8a5497cdd2b943fdee | perf(osd): skip assembling empty error diagnostics | 完整纳入 beta 历史；按最终树验证 |
| 71 | 2ac9e86b8899427379c126c2c6dbce9e8fe8e5ed | 27640216c55910a99d5c3a02b5bf40229957a557, 22bf05dbca06d54a66ad273e51aa83e388913893 | Merge pull request #614 from Silent1566/dev3 | 完整纳入 beta 历史；按最终树验证 |
| 72 | 0bf5b8e8b5d046a809a5f4b1cabbfbde523d46b0 | 4089990774e19e409f4f9b85ac54267f0d8c4516, 2ac9e86b8899427379c126c2c6dbce9e8fe8e5ed | merge: 同步最新 beta 并保留电视屏显性能优化 | 完整纳入 beta 历史；按最终树验证 |
| 73 | 6914ed9d1178e0c5489749571fc1347005f30568 | 0bf5b8e8b5d046a809a5f4b1cabbfbde523d46b0 | perf(osd): 复用芯片信息诊断文字 | 完整纳入 beta 历史；按最终树验证 |
| 74 | 3ac234cce30ce9080a425847bdeee6589ecb5980 | 6914ed9d1178e0c5489749571fc1347005f30568 | perf(osd): 时长未知时跳过进度位置读取 | 完整纳入 beta 历史；按最终树验证 |
| 75 | f1b3c8e45a53ccb74cd4635ad3a1b491048522a4 | 2ac9e86b8899427379c126c2c6dbce9e8fe8e5ed, 3ac234cce30ce9080a425847bdeee6589ecb5980 | Merge pull request #615 from Silent1566/dev4 | 完整纳入 beta 历史；按最终树验证 |
| 76 | f3e2edddea4ea6b1768c8790571c8bbb21a03ef0 | de954b065a5552e8131878d08ea73862e9360e8a, f1b3c8e45a53ccb74cd4635ad3a1b491048522a4 | 合并最新 beta 到 dev3，保留 TV 详情重建诊断 | 完整纳入 beta 历史；按最终树验证 |
| 77 | 3a4949852da22e736d32b5c212c6d2bacf431eac | f1b3c8e45a53ccb74cd4635ad3a1b491048522a4, f3e2edddea4ea6b1768c8790571c8bbb21a03ef0 | Merge pull request #617 from Silent1566/dev3 | 完整纳入 beta 历史；按最终树验证 |

## 测试/构建与交付记录

- 最终结果见本文验收记录。

## 实际合并状态

- 开始merge前Lead已更新本task评估索引，该task-owned文件导致git安全拒绝覆盖（未创建merge）。Lead保存该note到ignoredapp/build/c131-integration/lead-index-before-merge.md，恢复初始cleanindex后重试三方merge，再只append C131 note到实际自动合并结果，保留两侧索引历史。结果无冲突且predicted index tree精确匹配，未丢弃任何用户dirtyfile。
- 三项子任务：c131-standards run1/3只读安全/标准；c131-spec run1/3只读产品契约/本地保留；c131-verification run1/3只写ignored evidence并编译/定向测试。无production写范围委派，无parallelGradle。完整77行sourceledger已生成，分支源码只采用已有beta变更。

## 最终验收

- Standards 与 Spec 均在第 1 次执行完成审查，未发现需修正的问题。`App.java` 保留本地 VOD 解析进程隔离，普通进程继续执行 beta 的启动诊断。局域网同步保持固定证书与能力协商，旧端明文路径仍要求逐次确认。新增同步入口复用既有布局样式。
- Android ARM64 Debug 的手机端和电视端均完成应用 Java 和单测 Java 编译。手机端 17 类 121 项，电视端 52 类 360 项，两组均为零失败、错误或跳过。覆盖 beta 的全部 48 个定向测试类及 4 个本地播放回归类。
- Python 启动分析 19 项通过。现有 `scripts/check_ui_tokens.sh` 通过，38 对对比度检查零失败。首次组合命令在 Python 完成后超时，仅重试尚未得出结论的 UI 令牌检查。双端 Gradle 顺序执行分别用时 427.56 秒和 696.99 秒，超过最初时间预估。
- 验证执行者的 240 路径快照前后相同。Lead 独立核验 238 条非任务文档路径和原始 XML，将 17 个手机端报告及 52 个电视端报告逐一匹配到定向类。117 条原有本地非文档路径完全保留。两个 Media3 AAR、字幕与队列调用端、补丁和依赖锁未变更。
- 合并前写入评估索引造成 Git 首次拒绝覆盖，已保全本次索引文字并附到自动合并后的文件。四个本次会话生成的 Windows 缓存文件已按原大小与 SHA-256 核验并归档于 `.codex/task-state/archives/C131-windows-runtime-cache-20261202-144840/`，守卫已恢复通过。无悬而未决的合并缺陷。
- 原始日志、XML、类范围与快照均在 `app/build/c131-integration/verification-run1/`。本轮覆盖双端编译、宿主回归及静态检查。真实设备、历史安装包和性能测量以各自任务记录为准。
- 回滚使用 `git revert -m 1 <C131 合并提交>`。实际提交和恢复标签由 `task_guard.sh finish` 输出确认。
