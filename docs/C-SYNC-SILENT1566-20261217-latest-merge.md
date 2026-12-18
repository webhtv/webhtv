# C-SYNC-SILENT1566-20261217-LATEST：合并 Silent1566 最新预载、时移与 LAN Mesh 修复

## Recovery anchor

- Objective: merge the complete latest Silent1566 tree into dev2 with real ancestry, preserve downstream contracts, publish the verified branches/tags and verify all workflows triggered by these pushes.
- Baseline: dev2 `9131ab2d9703d0460faee9f864e968233087bbf2`; upstream `c59f5aaba9d070563f51c4f191aa2b726451ad06`; merge-base `9cd615e88825bcd39c66bcdc8d3ee72b3bfcb37e`.
- Allowed paths: the 53 incoming paths shown by git diff --name-only of the frozen merge-base/upstream pair, plus this task record; task_guard C-SYNC-SILENT1566-20261217-LATEST is active. Protected: `.local/state/gh/device-id`. No Gradle, dependency, lock, native, or packaged binary changes are incoming.
- Completed: all eleven conflicts resolved and reviewed; dual-flavor Java compilation and risk-selected regression acceptance complete, including repaired legacy TV seek/line switching. Standards and Spec confirmed review findings closed; governance, canonical-byte invariants and UI gates verified. Atomic merge publication and triggered downstream CI are the remaining closure steps.
- Rollback anchor: dev2 baseline above; after publication use git revert -m 1 of this merge, never rewrite shared history or move published tags.
- Next action: collect final regression results, close the atomic Chinese merge commit and tag, push dev2, and verify every triggered workflow.

## Authority and decisions

- Settled: user explicitly requested commit, merge latest Silent1566, push, Chinese descriptions and repair failing workflows triggered by this delivery; no new approval ceremony. Publish only Silent1566/dev2 and task recovery tags, no release or unrelated branches.
- Settled: upstream origin fish2018/webhtv redirects to webhtv/webhtv; requested source is the Silent1566 branch there. Destination origin is Silent1566/webhtv dev2, not beta. Do not create or merge an unrelated PR.
- Settled: retain dev2 playback ownership, native player sheet geometry, metadata placement, ed2k parser fixes, WebDAV diagnostics/aliases/PC sharing and semantic theme tokens; import all upstream offset preload/manual playback/live timeshift behaviors. Use upstream-compatible signatures without moving module responsibilities.
- Assumed: existing verified upstream runtime/device records are prior evidence only, not proof of this merged tree; no new performance/real-router/device decoding claim follows from JVM builds.

## Primary sources and alternatives

Sources inspected 2026-12-17 +08:00: frozen Git objects/diffs, actual task specs and workflow files. This is App-only same-project integration; no novel algorithm, native ABI, dependency packaging or licensing change. New performance papers and native rebuilds are not applicable.

| Source | Evidence / impact |
| --- | --- |
| https://github.com/webhtv/webhtv/tree/Silent1566 and git ls-remote/fetch | Exact frozen source c59f5aaba9d070563f51c4f191aa2b726451ad06; remote rename verified during push. |
| Upstream docs/E-SP15-offset-next-episode-preload.md and implementation/test diff | Media3 original-timeline offset preload; bounded 10s slot; route trust preservation; JAR/loopback lifetime and cancellation; manual selection with autoplay off. |
| Upstream docs/C-TV-LIVE-TIMESHIFT-live-source.md and implementation/test diff | JSON timeshift capability, moving timeline, same UI/system controller view, credential/redirect handling, PDT VOD crash follow-up. |
| Upstream c59f5aaba9d070563f51c4f191aa2b726451ad06 plus local ac564d388e1277c52baa981d60a94f67041d2d76 | LAN Mesh refresh/security fixes are already equivalent on dev2; preserve existing theme/StartupTrace adapters without duplicating behavior. |
| git merge-tree --write-tree HEAD fish2018/Silent1566 | 53 paths; 11 conflict files; exact incoming 6559 insertions/104 deletions before downstream overlap. |
| .github/workflows/ci-checks.yml, android-release.yml, cnb-release-sync.yml | Push/tag triggers Repo Invariants; Android release/CNB are workflow_dispatch only and will not be manually released. |
| AGENTS.md and upstream-integration-governor references | scoped guard, exact provenance, one atomic merge/recovery tag and risk-selected dual-flavor tests. |

| Option | Decision |
| --- | --- |
| No change | Rejected: fails explicit latest-merge request. |
| Replace dev2 with upstream tree | Rejected: drops downstream player/UI/WebDAV/beta contracts. |
| Adapted real three-way merge | Selected: preserve both histories and settle textual overlaps with exact base/ours/theirs and final integrated tests. |

## Complete incoming ledger

| Full commit | Cluster | Disposition |
| --- | --- | --- |
| 05a2a2cb8b320adebbe3ead9f5140571ea2d0472 | JSON live timeshift / timeline / dual controls | integrate with dev2 ownership and key-session guards |
| 35817b4b4b3b758d3a5809885563f49d060c131e | Offset next episode preload / route trust | integrate preserving foreground/preload/queue ownership |
| 26859fed9c27394e399a9b7847d57dbc925ebe72 | PDT-finished replay crash | integrate accompanying TimeshiftPlayer behavior and regression |
| d6f626c28a5320fae4764099c95f6df8afffb75d | Offset handoff/runtime and device tests | integrate code/tests; prior device runs not merged-tree acceptance |
| 32c0b67ff2e76d69743c1154dbbe9542b8d07c67 | Timeshift upstream merge ancestry | covered through real merge ancestry |
| 9a4fc886dfef27d5c98de0a9183abc02da876e20 | Manual select with autoplay off | integrate explicit user-request play without enabling passive autoplay |
| 8632a5913d02651a7b6707bbc2a23c1b90e65b0b | Offset/manual integration merge | covered through real merge ancestry |
| c59f5aaba9d070563f51c4f191aa2b726451ad06 | LAN Mesh refresh / pre-forward security / zeroization | equivalent local behavior already exists; preserve in merge |

## Task book and frozen ownership

- Runtime worker (run 1/3): PlayerManager.java, engine/PlaySpec.java, service/PlaybackService.java, shared ui/activity/PlaybackActivity.java; audit imported Timeshift classes/tests within declared scope. No API/preload or flavor activity edits.
- Preload worker (run 1/3): api/SiteApi.java, player/exo/NextEpisodePreload.java plus their incoming API/loader/model/Exo/setting policy auto-merges/tests. No PlayerManager/service/PlaySpec or flavor activity edits.
- UI worker (run 1/3): Leanback/Mobile LiveActivity.java and VideoActivity.java plus incoming settings UI/layouts; preserve downstream metadata, sheets, theme and ownership behavior. No shared core or API edits.
- Lead owns docs (including index conflict), git stage/commit/tag/push, Gradle verification and independent acceptance. Children never stage/commit/push or run parallel Gradle builds. Each brief max 3 total runs; exact file caps and command/test bounds in dispatched brief.

## Acceptance and verification

- [x] All conflicts resolved; upstream and downstream semantics retained; no protected/unrelated files changed.
- [x] Mobile and Leanback ARM64 Debug Java compile and risk-selected offset/queue/manual/timeshift/LAN Mesh tests pass with XML counts and explicit flavor skips.
- [x] No regression-risk visual styling changes; if any arise, capture matched before/after or after with no-before note. Additive settings are not a restyle.
- [x] git diff --check, guard check, UI token gate, governance and canonical-byte invariants; no dependency hash edits to mask Windows CRLF.
- [x] Standards/Spec review findings routed and resolved before acceptance.
- [ ] One real two-parent Chinese merge commit and annotated recovery tag; push destination dev2 and new tag only.
- [ ] Collect every workflow triggered by upstream/downstream branch and tag pushes at exact HEAD SHAs; diagnose/fix task-related failures until final result is known.

## Checkpoint 1: 2026-12-17 20:48 +08:00

- Guard active on frozen baseline. Upstream c59f5aaba9d070563f51c4f191aa2b726451ad06 and recovery/C-LAN-MESH-UPSTREAM-FIX-20261217/20261217113211-c59f5aaba9d0 were pushed without force.
- Current next action: execute no-commit merge and dispatch file-disjoint conflict resolution.

## Checkpoint 2: 2026-12-17 21:10 +08:00 — upstream publication and conflict workers
- Published upstream fix commit `c59f5aaba9d070563f51c4f191aa2b726451ad06` to `webhtv/webhtv:Silent1566` and recovery tag `recovery/C-LAN-MESH-UPSTREAM-FIX-20261217/20261217113211-c59f5aaba9d0` without force; remote tag object dereferences to that commit. Actions runs `50055288586` (Silent1566 push) and `50055313056` (recovery tag push) both completed success.
- Began actual `git merge --no-commit --no-ff c59f5aaba9d070563f51c4f191aa2b726451ad06` from dev2 `9131ab2d9703d0460faee9f864e968233087bbf2`; MERGE_BASE `9cd615e88825bcd39c66bcdc8d3ee72b3bfcb37e`; eleven conflicted files are allocated in three disjoint worker groups plus Lead owns the assessment-index conflict. Index stages remain un-staged by child agreement; pre-existing `.local/state/gh/device-id` hash-protected.
- Auto-merged player settings UI adds the ALWAYS/STANDARD offset-preload mode control. It uses existing selector/shape; `check_ui_tokens.py` on frozen merge worktree currently PASS (`layouts=441`, `hex_layouts=8`, contrast 38 pairs, zero failures, min 4.28). Additive UI only; no visual restyle.
- Runtime worker (run 1/3) completed four files and diff-check; self-check is not Java compile. Preload/API and dual-flavor activity groups remain active.
- The first governance suite run on current Windows runner saw 2 failures because its isolated PATH cannot find `grep`; this is an environment issue, not yet a verified repo defect. Lead will rerun unchanged tests with `G:\Git\usr\bin` / actual Git Bash resolution. Invariant gate was not rerun against merge tree yet.
- Next action: accept remaining conflict-worker reports, then read full integrated diff, stage all merge paths once, run serialized dual-flavor Java compile + risk-selected tests + gates + reviews, close and publish.

## Checkpoint 3: 2026-12-17 23:53 +08:00 — integrated compile and fixture diagnosis

- All three implementation workers completed on run 1/3. Lead reviewed their actual complete diffs, preserved all 11 conflict resolutions and staged only declared files. No markers remain. Runtime preserved media signal/clock/session, subtitle lifecycle and key ownership; API kept PUSH and Python 5000–5009 cache-lease guards; UI kept TV focus/sheets, Mobile metadata and revPlay while adding explicit-vs-passive episode paths.
- Integrated compile found one silent auto-merge defect in ExoUtil: buildPlayerComponents omitted mediaSignals/mediaClock parameters while ExoPlayerEngine passed them. Lead repaired compatible overload forwarding so the local audio/clock consumers and upstream component builder coexist; dual-flavor Java compilation then BUILD SUCCESSFUL (2m56s). This is an App seam repair within declared incoming scope, not a binary/dependency change.
- Lead added null-owner return to both advancePreparedNext paths and mapped the additive preload mode row text to existing semantic wallpaper token; existing row geometry is unchanged and no regression-risk restyle was performed.
- First Mobile targeted test run BUILD SUCCESSFUL (7m); Leanback ran 287 tests, 20 failed and 4 explicit flavor skips. Every failure is in newly imported LiveTimeshiftControlTest before business assertions: API28 PlayerView inflates exo_icon_vr.png through ImageDecoder with zero reported dimensions. Fresh app clean reproduced 20/24 failures; the untouched upstream same test passed. Existing dev2 VideoDanmakuOwnershipTest uses SDK27 plus native graphics for the same resource. UI worker follow-up run 2/3 owns test-only graphics/SDK adaptation, not production resources.
- Important evidence retention note: app:clean removed earlier app/build report files. Current clean reproduction is retained at `.local/evidence/silent1566-latest-leanback-clean-live.log`; final full test matrix will be re-run and evidence saved outside app/build before closure. Do not treat absent first-run XML as current acceptance.
- All 45 governance tests pass with unchanged assertions/isolated PATH after provisioning Git MSYS DLLs only into the temporary FEL test fixture; raw native invocation failed because symlinked bash lacked DLL search paths (3221225781), not because the script checks failed. Captured `.local/evidence/latest-governance-provisioned.log`. No scripts edits.
- Invariants raw command reports exactly 24 existing SHA mismatches; all 24 were independently verified against BOTH LF-normalized file bytes and canonical git show HEAD blobs. Zero real-lock/non-lock errors; no dependency/lock/artifact modifications.
- Generated SkipPreloadHarness fixture files were preserved under ignored app/build/reports/latest-test-fixtures after exact absolute-path validation; task_guard scope check is PASS and `.local/state/gh/device-id` is unchanged.
- Read-only final Standards and Spec reviewers are running (each run 1/1). No downstream push yet. Next action: receive test-only fixture patch, run and retain final dual-flavor targeted tests, resolve any real findings, then commit/push and observe new CI.

## Checkpoint 4: 2026-12-18 — 最终审查整改与双端验收

- 三个冲突组均在第 1/3 次执行完成；UI 第 2/3 次只调整 LiveTimeshiftControlTest 至本仓已有 SDK27 + NATIVE graphics 配置，业务断言、假设和真实 Activity/MediaSession/Controller 夹具不变。双端该测试均 24 项、0 failure/error，Leanback 4 项 / Mobile 11 项明确的异端跳过。
- Spec 初审无确认问题；Standards 提出 offset 生命周期与 JAR 阻塞两项问题。实现 worker 第 1/3 次长期无代码产出后由 Lead 主动停止，未发生用户停止或失控修改。Lead-Core 保持原范围修复并逐项复验，不采用未经验证的子代理报告。
- offset 的 5 秒准入按原设备测试语义确定为前台存活心跳，而非总预载硬时限：每个 true 心跳续租；缺失心跳的定时任务取消未完成 Slot 并释放 MEDIA3 流量租约和 LoadControl 窗口；false 准入不会被随后 preload 调用绕过。新真实生命周期测试已验证持续心跳允许超过 5 秒加载、失去心跳 5 秒后 Slot/租约/窗口清理，避免早停且租约泄漏。
- JAR playerContent 在有界 daemon 任务中执行；AtomicBoolean 确保始终最多一个真实插件调用。在取消/15 秒时限到达后调用者及时返回，单任务门控直到实际插件返回才释放，防止不响应 interrupt 的插件重入/无限线程增长；保留 Source、URL、header、缓存和 scope 校验。单测验证超时、取消、无重叠与退出后再试。
- 两项回归做过 RED/mutation→GREEN：重复前台心跳过早失效与禁用 JAR 调用均触发对应失败；恢复修复后聚焦用例通过。当前 ExoOffsetPreloaderTest 16 项（含原有 12 项），没有删减原测试。
- 门禁：UI tokens PASS（38 对比度组合，0 失败）；45 项治理在 Windows FEL fixture 仅补齐临时 Git DLL 后通过，原断言/隔离 PATH 不变；24 项工件 hash 差异均验证为 LF canonical Git blob 相等，未修改任何依赖、锁或二进制；checkpoint 0 errors/0 warnings。
- CI 范围严格限本次 push：上游 Silent1566 和其 recovery tag 的 Repo Invariants 已 success（50055288586、50055313056）。dev2 push/tag 将触发 Repo Invariants；Android Release/CNB 为手动触发，本任务不发布 Release。
- Routing record: explicit children used deepseek-official/max; no Session child-route allowlist was recorded. This does not imply per-task routing enforcement.
- 尚未声称：本次合并树的实体局域网自动发现、实机解码/耗时提升、真实直播供应商和长时间稳定性。来源任务已有模拟器证据保留为历史证据，不替代本次回归。
- Next action: collect and count final Mobile/Leanback JUnit XML, record acceptance, commit/tag/push and collect resulting workflows.

## Checkpoint 5: 2026-12-18 — Lead 最终验收与发布交接

- Mobile 完整定向选择：41 类 / 323 tests / 0 failures / 0 errors / 11 异端预期跳过（.local/evidence/latest-final-mobile.log；JUnit XML 对应当前 run）。
- Leanback 完整扩展选择：43 类 / 354 tests / 4 异端预期跳过；发现的 5 项既有 TvSeekOwnershipIntegrationTest 退化已全部修复。修复后对直接受影响的三套 UI/遥控测试联合复跑：TvSeekOwnershipIntegrationTest 14/0/0/0，LiveTimeshiftControlTest 24/0/0/4，CustomKeyDownSeekOwnershipTest 17/0/0/0；合计 55 项、0 failures/errors、4 预期跳过（.local/evidence/latest-tv-seek-final2.log）。此前其余 suite 均零失败，本次采用增量复验而非重复不变用例。
- 换线修复保持本地语义：普通直播加载/停止/换线后尚无 media spec 时仍可左右换线；用独立 service binding owner 抑制其他页面接管，时移/EPG 不退化为换线；原已知时长 EPG seek 仍保留。仅变更已声明 LiveActivity/PlaybackActivity，未修改旧测试或扩大资源/依赖范围。
- offset/JAR 四项新回归（共 16 项聚焦 suite）已通过，含实际心跳失效时 Slot、traffic 和 LoadControl window 清理；两轴最终只读复核均确认前述审查发现关闭。
- 最终双端 Java 编译 BUILD SUCCESSFUL（23s，.local/evidence/latest-compile-accepted.log）；UI token PASS、45 项治理通过、24 项 raw invariant SHA 差异逐一以 LF 标准化 bytes + Git HEAD blob 验证，0 真实工件/其他不变量错误。git diff --check、index check 与 task_guard 均通过。
- 发布前最后远端检查：webhtv/webhtv:Silent1566 仍为 c59f5aaba9d070563f51c4f191aa2b726451ad06，Silent1566/webhtv:dev2 仍为冻结基线 9131ab2d9703d0460faee9f864e968233087bbf2；无 force push 或未复核源漂移。
- 所有确认风险均已路由：ExoUtil 自动合并参数、Robolectric API28 图片夹具、心跳早停/租约、JAR worker 阻塞、TV 加载换线分别做窄修复和复验。无未处理确认缺陷；真实设备/路由器覆盖边界仍如 Checkpoint 4。
- Next action: task_guard finish 创建中文双亲合并提交与唯一恢复标签，推送 dev2 和该新标签，收集这两条以及已成功上游两条流水线，必要时修复任务引入的失败。
