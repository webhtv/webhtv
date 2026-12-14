# WebHTV Agent Contract

Keep work correct, narrow, reversible, and fast. Nested `AGENTS.md` files may add path-specific rules but may not weaken safety, scope, or rollback rules here.

## 1. Bounded lane & task guard

- Before the first edit, state: completion sentence, allowed paths, protected pre-existing dirty paths, local time/timezone, realistic wall-clock estimate for this agent, and cheapest decisive verification.
- Default small bugs to `quick-fix`. Do not widen declared paths or behavior without explicit user approval.
- Before code edits, start a guard session: `bash .codex/scripts/task_guard.sh start --id <task-id> --mode <lane> --scope <path>...` (exempt when editing only `AGENTS.md`, `.codex/skills/**`, or `.codex/scripts/**`).
- For governance-maintenance edits, keep changes bounded to one root cause and run `bash .codex/scripts/check_governance.sh`.

## 2. Closed scope

- Modify only declared paths needed for the completion sentence. No unrelated refactors, formatting sweeps, or speculative abstractions.
- Preserve every pre-existing dirty file; never include it in task scope or commits unless explicitly assigned.
- Report unrelated test failures or nearby defects; do not fix them unless they block the requested result and the user approves.

## 3. Minimal verification & closure

- Verify with the cheapest deterministic check that can falsify the change; run each final check once unless a relevant edit or inconclusive result requires a retry.
- After two failed attempts on the same hypothesis, discard it and change approach.
- Finish code changes atomically via `bash .codex/scripts/task_guard.sh finish --verified <evidence> --commit-message <message>` (creates `recovery/<task-id>/<timestamp>`). Never hand-stage unrelated dirty files.
- **Explicit closure fast path:** when the user accepts tested behavior and asks to commit/tag, stop optional verification immediately and close with `task_guard.sh finish`. Never push, move published tags, or rewrite history without explicit authorization.

## 4. Context recovery

- For tasks likely to cross compaction or sessions, maintain one `docs/<task-id>-<slug>.md` with a `Recovery anchor` (objective, acceptance criteria, files/symbols, completed evidence, unverified edits, risks, and one next action).
- On resumption, reconcile in order: `git status`/HEAD/diff -> task document -> compaction summary, then execute the documented next action.

## 5. Design research & upstream player work

- Before implementing a material new feature, architectural/API change, or upstream merge, complete a decision-ready design review (comparing `no change`, upstream, and narrow WebHTV-adapted options with acceptance criteria and rollback) in `docs/<TASK-ID>-<slug>.md`.
- For FFmpeg, Media3/nextlib, Exo, mpv, libplacebo, JNI, native binaries, locks, or patches—or short triggers like `下一个任务`, `继续上游播放器依赖合并计划`, `梳理新的上游更新`—load and follow `.codex/skills/upstream-integration-governor/SKILL.md` (expected branch: `fongmi-sync`; assessment-only first unless implementation is explicitly approved).
- `.codex/skills/upstream-integration-governor/` is canonical; `webhome-devkit/skills/upstream-integration-governor/` is a distribution mirror enforced by `bash .codex/scripts/check_governance.sh`.
