# WebHTV Agent Contract

Keep work correct, narrow, reversible, and fast. Nested `AGENTS.md` files may add path-specific rules without weakening safety, scope, or rollback rules here.

## 1. Bounded Execution & Scope

- Before the first code edit, state: completion sentence, allowed paths, protected pre-existing dirty paths, current local time/timezone, realistic agent wall-clock estimate (split by phase when build/device waits differ) with expected finish time, and the cheapest decisive verification. Never quote human person-days.
- Start code-edit tasks with `bash .codex/scripts/task_guard.sh start --id <task-id> --mode <quick-fix|standard|assessment|upstream> --scope <path>...`. Exempt only governance-only maintenance (`AGENTS.md`, `.codex/skills/**`, `.codex/scripts/**`, or their review doc): diagnose from the observed failure/diff, apply one bounded patch, run one combined validation, and stop.
- Default a small bug to `quick-fix`. Modify only declared paths; never touch pre-existing dirty files or fix unrelated failing tests/warnings unless they block the task and the user approves widening scope.
- Classify command failures before escalating: fix local invocation/mode errors once in-scope (e.g. `bash ./gradlew`); escalate only genuine sandbox/network/permission denials. After two failed attempts on the same hypothesis, switch to a materially different approach.
- Under a user time constraint, reserve roughly the final quarter for verification, docs, commit, and tag; do not re-run unchanged passing checks or expand research once evidence settles the design. Never trade away correctness, compatibility, security, or rollback to meet the clock.

## 2. Verification & Closure

- Start with the cheapest check that can falsify the change; capture full output once (`python3 scripts/run_logged_check.py`) instead of re-running commands to re-filter output. Do not run full Gradle matrices, all ABIs, or native rebuilds unless the changed contract requires them.
- One task-guard session equals one atomic commit + unique local annotated recovery tag (`bash .codex/scripts/task_guard.sh finish --verified <evidence> --commit-message <message>`). Never hand-stage unrelated dirty work, push, move published tags, or rewrite history without explicit authorization.
- **Explicit closure fast path:** when the user confirms tested behavior (e.g. "没问题"/"通过") and asks to commit/tag, close immediately without extra builds, logs, or reassurance checks (at most one minimal task-doc update if required, then `task_guard.sh finish`). If the same message authorizes a push, push only the named/current branch and new tag.

## 3. Context Recovery

- Create `docs/<task-id>-<slug>.md` with a concise `Recovery anchor` (objective, acceptance criteria, current files/symbols, completed results, unverified edits, unresolved risks, single next action) only for work likely to cross compaction/session boundaries or risky long-running stages.
- On resume, reconcile in order: `git status`/HEAD/scoped diff -> task recovery anchor -> compaction summary, then execute the single next action without redoing completed work or reconstructing hashes from memory.

## 4. Upstream, Player Dependencies & Material Design Gate

- Material new features, architecture/performance/playback/security/API/binary changes, and upstream merge candidates require a decision-ready best-practice review in `docs/<TASK-ID>-<slug>.md` (comparing `no change`, unmodified upstream, and WebHTV-adapted options with real source citations, acceptance criteria, and rollback) and explicit user approval before editing. Exempt: narrow localized fixes and simple text/config changes.
- For FFmpeg, Media3/nextlib, Exo, mpv, mpv-android, libplacebo, JNI, native binaries, locks, patches, or player packaging — and for short requests like `下一个任务`, `继续上游播放器依赖合并计划`, or `梳理新的上游更新` — load and follow `.codex/skills/upstream-integration-governor/SKILL.md` (canonical; mirror `webhome-devkit/skills/upstream-integration-governor/` is enforced byte-identical by CI).
- Upstream selection is read-only unless the user explicitly approves implementation; preserve `Exo -> MPV -> common` ordering, stable task IDs (`E*`/`E-SP*`/`P*`/`C*`), one unique `docs/<TASK-ID>-<slug>.md` per started task, and full 40-character commit IDs in ledgers.

## 5. Automated Enforcement (CI & Local)

Run `python3 scripts/check_repo_invariants.py` and `python3 -m unittest discover -s scripts/tests -p 'test_agent_verification.py'` (mirrors `.github/workflows/ci-checks.yml`). Rules already enforced by code, tests, or `.codex/scripts/task_guard.sh` live in those executables rather than repeated here.

### Rule-to-enforcement map

| Rule / decision boundary | Enforced by |
| --- | --- |
| Declared scope, protected initial dirty paths, atomic commit and recovery tag | `.codex/scripts/task_guard.sh` |
| Preserve verification failure status and bind each Gradle `--tests` filter to its test task | `scripts/run_logged_check.py` + `TestLoggedVerificationExitStatus` |
| Mandatory verification shell scripts use baseline `grep`, not unprovisioned `rg` | `check_repo_invariants.py::check_verification_script_portability` + historical no-ripgrep regressions in `test_agent_verification.py` (local and CI) |
| Player `BottomSheetBehavior` sizing/position follows measured parent bounds, never raw display-height offsets in flavor/activity clones | `check_repo_invariants.py::check_player_sheet_parent_bounds` (local and CI); `PlayerSheetLayout` + attached Robolectric geometry tests |
| Test framework imports must have matching source-set dependencies; shared tests have one source | `check_repo_invariants.py` (test dependency and flavor-duplication checks) |
| Renderer wrappers forward secondary renderers; lockfiles name intact artifacts and full commits | `check_repo_invariants.py` (renderer and lockfile checks) |
| Mirrored skills and shared WebHome scripts do not drift | `check_repo_invariants.py` (mirror and shared-script checks) |
| Checkpoint verification must work with declared base commands, without optional developer tools. | `TestUpstreamCheckpointVerifier` runs valid and invalid inputs with an isolated executable PATH; the same suite runs locally and in CI. |
| Flavor-specific UI tests must use explicit assumptions instead of silent early returns. | `check_no_silent_flavor_test_returns` rejects `Util.isLeanback()` early returns in `@Test` methods; opposite-flavor tests must report skipped. |
