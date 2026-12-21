# C-BETA-PR-20261217：局域网共享发布到 beta

## Recovery anchor

- Objective: merge latest origin/beta into dev2, preserve verified LAN Mesh changes/fixes, push dev2 and only current-session recovery tags, open a Chinese PR to beta, and resolve failing PR/push checks. User explicitly authorized all these actions; do not merge the PR or push beta.
- Frozen source: https://github.com/Silent1566/webhtv/tree/beta at 8f93f2d2bf651b64dfd6c03851134767636f5e7a; local ac564d388e1277c52baa981d60a94f67041d2d76; merge-base adc56c44c59e07c018d76b60d7cb6efd33c7dbcb.
- Scope: the 17 incoming paths plus this record. Protected existing dirty path: .local/state/gh/device-id. No dependency/native/Room schema changes.
- Known review issue: beta ed2k regex loses valid AICH/source extensions after the file hash; preserve complete extended links and filenames containing spaces with red-green unit cases before shipping.
- Completed: no-conflict beta merge, ed2k extension preservation and regression, Windows portable mandatory-check fixture; Android Mobile 34/34 + Leanback 32/32 and governance 45/45 pass.
- Next action: close atomic merge, push dev2/current-task recovery tags, create Chinese beta PR, verify all associated checks.

## Decision-ready comparison

| Option | Result | Decision |
| --- | --- | --- |
| No beta merge | Leaves branch behind user-requested beta | Rejected |
| Verbatim beta merge | Includes reviewed player-sheet/metadata/governance improvements but adds known ed2k suffix truncation | Rejected as final result |
| Non-ff beta merge plus narrow compatibility fix | Preserves ancestry, both feature sets, and complete ed2k link payload | Selected under explicit merge/fix authority |

## Primary evidence

- Upstream source frozen at https://github.com/Silent1566/webhtv/commit/8f93f2d2bf651b64dfd6c03851134767636f5e7a; accessed 2026-12-17 +08:00. git merge-tree --write-tree --name-only reported no conflicts.
- beta app/src/main/java/com/fongmi/android/tv/utils/PushParser.java:10,68 and Sniffer.java:25 stop after hash; source/test inspected directly. Review witness: valid `|h=...|/` suffix is discarded.
- PlayerSheetLayout.java and its attached Robolectric geometry tests cover parent-relative positions; beta AGENTS.md and check_repo_invariants.py add baseline grep and player-sheet single-source enforcement.
- Workflow .github/workflows/ci-checks.yml runs invariants and test_agent_verification.py on push and pull_request. Android release workflow is dispatch-only; no production release dispatch is authorized or needed.
- Existing src/main UI compatibility and LAN Mesh tests remain; narrow parser fix touches only shared utility and test code.

## Complete incoming ledger

| Commit | Parents | Subject / disposition |
| --- | --- | --- |
| 8f93f2d2bf651b64dfd6c03851134767636f5e7a | 06276adfafce8ccc2b0c995d01ea623281b27c7b 6808e57d15067c7badad372cfd9f90686e8b23e0 | Merge pull request #670 from Silent1566/fix/correct-player-sheet-verification / integrate |
| 6808e57d15067c7badad372cfd9f90686e8b23e0 | d309a5d2607452ca69ceb5deef3b70c330bf17bc 06276adfafce8ccc2b0c995d01ea623281b27c7b | merge: 合并 beta 最新代码（06276adfa）并保留 ed2k 推送解析修复 / integrate |
| d309a5d2607452ca69ceb5deef3b70c330bf17bc | 5abf3c064187fec5717579daaf0119e83956f772 | fix(push): parse ed2k links containing spaces / integrate |
| 06276adfafce8ccc2b0c995d01ea623281b27c7b | 52399ba1ba75519c38b3f9da5121cfc5705f76d1 5abf3c064187fec5717579daaf0119e83956f772 | Merge pull request #668 from Silent1566/fix/correct-player-sheet-verification / integrate |
| 5abf3c064187fec5717579daaf0119e83956f772 | 19c071b9f4748b06641c7ea4819cae933f7a7340 52399ba1ba75519c38b3f9da5121cfc5705f76d1 | merge: 同步最新 beta 并保留双方验证治理规则（PR #668） / integrate |
| 52399ba1ba75519c38b3f9da5121cfc5705f76d1 | 024d9d38b8b6b80487a0d5d20dff8360cc52db73 ad62f2121905219affb2022610d83fbb7acddf32 | Merge pull request #669 from Silent1566/dev3 / integrate |
| ad62f2121905219affb2022610d83fbb7acddf32 | 92e3ba11bd6ad0433c02be37d247856155836cb3 024d9d38b8b6b80487a0d5d20dff8360cc52db73 | merge: 合并 beta 分支最新代码（024d9d3） / integrate |
| 024d9d38b8b6b80487a0d5d20dff8360cc52db73 | c7f28e4cdf8a1b925e8fc208265a081a8695674f adc56c44c59e07c018d76b60d7cb6efd33c7dbcb | Merge pull request #667 from Silent1566/dev2 / integrate |
| 19c071b9f4748b06641c7ea4819cae933f7a7340 | a091723047f64993d8d91bbeaad26560f5481bad c7f28e4cdf8a1b925e8fc208265a081a8695674f | merge: 合入 beta 最新代码并验证播放器弹层与验证脚本纠错 / integrate |
| 92e3ba11bd6ad0433c02be37d247856155836cb3 | 711d469859016e45dcfcef61ba51e4c2100948e4 | fix(mobile): place native mode metadata below episode section / integrate |
| a091723047f64993d8d91bbeaad26560f5481bad | 5e35f9af9463dfb88d48c21bb359f9571e201981 | fix(correct): anchor player sheets to measured window bounds / integrate |
| 5e35f9af9463dfb88d48c21bb359f9571e201981 | 6611e31b8542945edef968739b2aa53545d559ac | chore(correct): prevent mandatory verification scripts from depending on rg / integrate |

## Task book

- beta code/CI read-only review: review-beta-publish, run 1/3; ed2k finding routed to Lead fix.
- Merge + parser compatibility: Lead-Core run 1/3; final risk-selected tests and diff acceptance owned by Lead.
- Publish/PR/checks: run 0/3 pending; only explicit dev2 and task-local recovery ref names may be pushed.

## Acceptance / rollback

- Both Android flavor compiles and affected parser/player-sheet/metadata tests pass; governance tests and canonical invariant checks pass (record any baseline Windows CRLF-only lock mismatches separately).
- No unmerged paths or whitespace errors. Current beta is ancestor of new dev2 HEAD. Chinese PR targets beta and its final head matches local/remote dev2. All applicable GitHub checks successful; fix confirmed failures and wait for new checks.
- Rollback before commit: git merge --abort; after publish use git revert -m 1 <merge> (no force push / tag rewrite).

## Checkpoint 1: 2026-12-17 18:58 +08:00

- Guard started on dev2 with 17 incoming paths and this record; no preexisting tracked dirty paths.
- Next action: execute no-commit merge and parser red-green regression.

## Checkpoint 2: 合并验证与已确认风险处置

- Task run counts: shared-dialog fix run 1/3 accepted as ac564d388e1277c52baa981d60a94f67041d2d76; beta merge Lead-Core run 1/3; beta reviewer run 1/3 identified ED2K regression, run 2/3 checks its remediation.
- Review finding fixed: hash-tail-only beta regex loses valid AICH (`|h=...|/`) and source (`|/|sources,...|/`) extensions. Preserved those optional sections in both PushParser.ED2K_URL and Sniffer.AI_PUSH. Regression iterates two filenames (with/without spaces), AICH/source/combined tails, and Chinese title suffixes. Pure Java red was ComparisonFailure at missing AICH; fixed test then ran 16/16 green. Shared Android matcher coverage verifies the identical Sniffer path without relying on android JSONObject stubs.
- Windows governance fixes: two new path diagnostics now call as_posix() so negative fixture assertions match on both operating systems. FEL no-rg isolated fixture keeps executable suffix on Windows and explicitly invokes selected bash instead of Windows System32 WSL shim; with installed Git Bash/grep on PATH all 45 tests pass without skipped cases. No mandatory check was removed.
- Final affected Android suites: Mobile ARM64 Debug 34/34 (PushParserTest 16, PlayerSheetLayoutTest 5, NativeMetadataPlacementTest 2, LanMeshDialogTest 11); Leanback 32/32 (PushParserTest 16, PlayerSheetLayoutTest 5, LanMeshDialogTest 11), 0 failures/errors/skips. Both production Java variants recompiled successfully as test dependencies. Evidence app/build/reports/beta-merge-targeted-green.log.
- Extended source assertions: first broad Android selection had 14 pre-existing failures across MobileMetadataWiringTest (5) and VideoActivityLayoutTest (9). Re-ran those exact same 14 compiled test methods on source-only git archive of pre-beta ac564d388e1277c52baa981d60a94f67041d2d76 and on merged working tree: 14/14 fail on each, same methods, no initialization errors. Evidence app/build/reports/beta-source-assertions-baseline.log and beta-source-assertions-merged.log. Leave pre-existing player behaviors and test assertions unchanged.
- Mandatory local CI command: python3 -m unittest discover -s scripts/tests -p test_agent_verification.py passes 45/45 with Git Bash/grep provisioned; check_repo_invariants.py reports only 24 existing Windows CRLF lock SHA differences, each checked against HEAD Git canonical bytes and disk LF normalization: 24 baseline-only, 0 true lock or non-lock errors. Evidence beta-governance-green-final.log and beta-publish-invariants.log.
- Prior simulator acceptance remains at docs/C-LAN-MESH-EMU-20261217-validation.md: startup guard and Night focus fixes verified, two private files (131071 / 131101 bytes) crossed isolated Android sandboxes with equal SHA-256; ADB bridging does not validate physical-LAN multicast. That record also discloses the earlier accidental pm clear of original emulator-5554 app; publishing does not undo device data loss.
- Retain no-push-beta/no-force/no-release constraints. Push only dev2 and current-session recovery tags; Chinese PR remains open for user review.
- Next action: final diff/guard/checkpoint verification then task_guard finish and publish.

## Checkpoint 3: 最终复核接受与发布交接

- Independent review-beta-publish run 2/3 accepted: zero blocking Critical/Important/Minor findings after inspecting ED2K and portable-check fixes; reviewer made no edits/test changes. Lead reviewed final diff and confirmed published-scope paths and dual-flavor test XML evidence.
- Local acceptance is complete: no conflicts, whitespace or task-scope violations; protected .local/state/gh/device-id unchanged. Beta merge head is frozen at 8f93f2d2bf651b64dfd6c03851134767636f5e7a.
- User authorization: commit, push current dev2 plus new task recovery tags, create Chinese PR into beta, and inspect/fix associated workflow failures. No force push, no beta push, no PR auto-merge, no manual release workflow.
- Next action: task_guard finish, then push the explicit branch/recovery refs and create the PR; final GitHub run results are collected against the resulting published head.
