# Staged Upstream Integration Workflow

Keep the cross-task index and exhaustive commit ledger in the active assessment doc; keep all task-specific phases in that task's unique `docs/<TASK-ID>-<slug>.md`.

## 1. Phase & Gate Flow

1. **Phase 0 (Recover & Bound):** record authority (assessment-only vs approved implementation), stable task ID and doc path, repo/range scope, branch/HEAD/dirty files, latest checkpoint, single next action, and cheapest decisive check. Pass `task_guard.sh start` before edits.
2. **Phase 1 (Freeze & Enumerate):** freeze remotes, branches, adopted vs observed full 40-char hashes, merge base, force-push status, locks/patches, toolchain/ABIs, and artifact SHA-256. Enumerate the entire commit range from diffs/final tree (Gate 1: every commit has one disposition: `candidate`, `covered`, `partial`, `superseded`, `reverted`, `dependency-only`, `maintenance-only`, `not applicable`, `experimental`, `needs evidence`).
3. **Phase 2 (Analyze & Evidence):** trace contracts, consumers, build enablement, and later fixes in both histories; run bounded best-practice research per `evidence-and-research.md` (Gate 2: benefit, gap, alternatives, and risks are evidenced).
4. **Phase 3 (Stage & Decide):** group related cross-repo commits into independently reversible `Exo`, `MPV`, or `common` stages ordered `Exo -> MPV`. Never bury an experimental architecture change inside a correctness/security batch. Pause at Gate 3 for explicit user approval.
5. **Phase 4 (Prepare):** re-check upstream head/plan drift, isolate branch/worktree if needed, record rollback target, freeze samples/artifact hashes/protected contracts, and define tests/thresholds/rollback commands (Gate 4).
6. **Phase 5 (Implement):** port one logical unit narrowly, preserve local evolution, inspect full diff/packaged outputs, run cheapest decisive check, update the task doc, and close atomically via `task_guard.sh finish`. Stop and re-approve if material design deviates.
7. **Phase 6–7 (Validate & Close):** run risk-selected checks against the frozen baseline; verify mandatory contracts, provenance/artifact hashes, and rollback feasibility (Gate 6). Record commit/tag IDs, source mappings, artifact hashes, tests, deviations, and remaining unapproved work. Never push/publish without explicit authorization.

## 2. Commit Ledger & Stage Packet Templates

Ledger rules: retain old hash + mapping note on force-push; patch-id similarity is not behavioral proof; `covered` cites local code/commit + semantic deltas; `skip` states why; merge/CI/docs/typo commits stay in the table.

```markdown
| # | Repository | Full commit | Parent/merge | Functional cluster | Local equivalent | Evidence | Disposition | Stage |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
```

Stage packet fields (`## <TASK-ID>: <related function>`): `User decision`, `Upstream sources (<repo>@<40-char>)`, `Local baseline/equivalents`, `Current gap`, `Proposed behavior`, `Atomicity & dependencies`, `Alternatives (no change / upstream / adapted / deferred)`, `Preserved contracts`, `Regression risks`, `Perf/quality/security/ABI/license/provenance`, `Expected files/artifacts`, `Validation matrix & thresholds`, `Rollout/rollback`, `Recommendation & unresolved gates`.

Commit message trailer shape:

```text
<area>: <behavioral outcome>

Upstream-Source: <repo>@<40-char-commit>
Task-Record: docs/<TASK-ID>-<slug>.md#<stage>
Test: <meaningful command or scenario>
```

## 3. Verification Selection by Failure Mode

| Change | Minimum useful evidence | Broaden when |
| --- | --- | --- |
| Docs/ledger | `verify_upstream_checkpoint.sh`, `git diff --check` | Source ranges or generated records changed |
| Build/packaging | Config/lock diff, `check_repo_invariants.py`, deterministic manifest/artifact SHA-256 | ABI, toolchain, native input, or packaged assets change |
| Parser/extractor/demux | Unit/fixture, truncated/malformed/seek cases, target sample | State machine, encryption, live timing, or security boundary changes |
| Renderer/decoder/A/V | Build + representative playback & fallback diagnostics | Surface, thread, buffer, codec selection, sync, quality, or device path changes |
| JNI/native ABI | Header/export/ELF/`DT_NEEDED` checks, both affected ABIs, lifecycle smoke | Ownership, callbacks, Surface, threading, exceptions, or client API changes |
| Performance | Frozen baseline vs candidate artifacts, repeated controlled runs | Noisy results, regressions, or quality/fallback differences |
| Security/malformed input | Regression fixture, sanitizer/fuzz where feasible, failure containment | Memory safety, parser bounds, native allocs, or untrusted network input changes |

## 4. Rollback & Checkpoints

- Prefer `git revert` for shared commits; revert coupled source, lock, generated artifact, App adapter, and docs as one compatibility set; never use a destructive reset around unrelated dirty files. Verify restored hashes/config and critical smoke path.
- Use namespaced annotated tags only at meaningful committed milestones (e.g. `upstream/exo/e1-baseline-YYYYMMDD`, `upstream/exo/e1-candidate-1`); `task_guard.sh finish` handles per-unit recovery tags.
- Append a checkpoint to `docs/<TASK-ID>-<slug>.md` after each substantial phase or before likely compaction, and keep a top/tail `Recovery anchor` pointing to it:

```markdown
## Checkpoint <N>: <date/time and scope>
- Completed / Source identities (<repo>@<40-char>):
- Decisions/evidence / Workspace (branch, HEAD, dirty/protected):
- Files/artifacts changed (paths + hashes) / Validation:
- Rollback anchor / Unresolved / Next action (single concrete step):
```
