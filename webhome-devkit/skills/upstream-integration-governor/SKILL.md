---
name: upstream-integration-governor
description: Inventory related upstream repositories, generate or refresh exhaustive commit-ledger assessment documents, and evaluate or implement dependency integrations safely, efficiently, and reversibly. Use when asked to inspect, compare, assess, port, merge, cherry-pick, rebase, rebuild, or update upstream commits, forks, locks, patches, AARs, native libraries, or binary dependency packages—especially WebHTV FFmpeg, AndroidX media/Media3/nextlib, mpv, mpv-android, libplacebo, IJK, JNI, Exo, MPV, or cross-repository player work; also use for short requests like `下一个任务`, `继续上游播放器依赖合并计划`, or `梳理新的上游更新`.
---

# Upstream Integration Governor

Turn upstream changes into bounded, evidence-backed, user-decidable stages and, only after explicit approval, reversible WebHTV changes. Do not use this workflow for ordinary App bugs that do not cross an upstream or native contract.

## Lanes & References

- `assessment`: read-only ledger/candidate analysis; only assessment and governance/evidence docs may change. Process one functional cluster or up to 25 straightforward commits per batch.
- `upstream`: one approved atomic implementation unit; declare all source, lock, patch, artifact, App, test, and doc paths in `bash .codex/scripts/task_guard.sh start`.
- Load references on demand only:
  - `references/integration-workflow.md`: when starting a stage, changing stage design, or implementing.
  - `references/evidence-and-research.md`: when an unresolved correctness, compatibility, performance, security, or architecture claim needs external evidence.
  - `references/webhtv-player-gates.md`: before recommending or implementing Exo/MPV/native/common player behavior.
- Run `bash .codex/skills/upstream-integration-governor/scripts/verify_upstream_checkpoint.sh <assessment-document>` at recovery points and before handoff.

## Task Ownership & Assessment Waves

- Expected plan branch is historically `fongmi-sync`, but always inspect actual branch/HEAD and preserve pre-existing dirty files before any mutation.
- Continue the active assessment wave from `docs/upstream-player-dependency-merge-assessment-2026-08-20.md` (and newer wave indexes such as `docs/upstream-player-dependency-merge-assessment-2026-11-08.md`); create a new dated file only when a materially new upstream wave starts, linking its predecessor.
- Preserve stable immutable task ID families: `E*`/`E*-*` (Exo), `E-SP*` (Exo perf), `P*`/`P*-*` (MPV), `C*`/`C*-*` (common). Never renumber or reuse an ID.
- Each started task owns exactly one file `docs/<TASK-ID>-<slug>.md` (research, alternatives, approval, implementation, fixes, verification, commit/tag records, rollback, recovery anchor, single next action). Never create parallel `plans/` or dated continuation files (checked by `verify_upstream_checkpoint.sh`).

## Mode A: Next-Task Selection (Read-Only Default)

Unless the user's newest message explicitly approves implementation, stay strictly read-only (no code, lock, patch, artifact, or ledger edits):

1. Read `README.md`, active `docs/upstream-player-dependency-merge-assessment-*.md`, and only task docs directly related to the candidate.
2. Choose the next genuinely unfinished, unimplemented candidate in `Exo -> MPV -> common` order. Check Git history and current code first—if already covered, superseded, unreachable, or without product value, recommend `忽略` directly.
3. Return this user-facing decision packet in ordinary language and stop for explicit approval (`开始实施` authorizes only this candidate):

```text
任务编号和名称：
所属分类：Exo / MPV / 通用
要实现的实际能力：
当前项目已有实现：
涉及仓库及完整 commit ID：
收益：
缺点与风险：
与现有功能的关系：
建议：实施 / 暂缓 / 忽略
最小实施步骤：
预计需要的验证：
```

## Mode B: Build / Refresh an Assessment Ledger

1. Discover the full repository graph from prior assessments, `.gitmodules`, `third_party/*lock*.json`, build scripts, and patches.
2. Freeze exact local and upstream baselines (URL/path, branch, previous vs current full 40-char commit, ancestry/force-push, lock/artifact hashes, access date, network/proxy limits).
3. Enumerate every commit in range with full 40-character IDs—inspect real diffs, parents, reverts, tests, and final-tree reachability (never judge by commit subject alone). Give every commit an explicit disposition; never omit merge/cleanup/low-value commits.
4. Group cross-repository chains into independently reversible `Exo`, `MPV`, or `common` stages ordered `Exo -> MPV -> common`. Attach common work to a player only when API/ownership requires it.

## Mode C: Mandatory Best-Practice Review & Approved Implementation

1. **Review before coding:** write the decision-ready review in `docs/<TASK-ID>-<slug>.md` and link it from the assessment index. Cover all applicable evidence classes (exact upstream source/tests/follow-ups, official specs/docs, PRs/issues/reverts, mature related projects, relevant papers/benchmarks; explicitly mark inapplicable classes) by reading actual sources—not snippets—with URL/path, revision, access date, evidence grade, and decision impact. Compare `no change`, unmodified upstream, and a WebHTV-adapted design with acceptance and rollback criteria. Use at most 3 query reformulations per decision question; stop once sources converge or record uncertainty as a gate.
2. **Review local code:** trace concrete files, symbols, callers, existing safeguards/patches, and build reachability before selecting a port.
3. **Implement after approval:** port one logical unit at a time, preserve local contracts and performance, avoid whole-file replacement when local evolution matters, and record full 40-char upstream provenance in commits/docs.
4. **Validate by risk & close:** run the smallest decisive check first (a successful build alone never proves behavioral, ABI, performance, or lifecycle correctness). Update the task doc, then close atomically via `task_guard.sh finish`.
