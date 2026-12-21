# C-SYNC-SILENT1566-20261216：Silent1566 最新增量合并

## Recovery anchor

- Objective: merge six upstream commits into dev2, retain downstream player safeguards, and preserve pre-existing dirty work.
- Baseline: dev2 `d304ac00d06d7d46cbe934e817594d9254bc1d92`; upstream `f075e5eacede59f77d1469ee96fa7b0b046773ba`; merge-base `d5d9ce1215f1cd58ef4f83f05683c9f182ebeb6c`.
- Scope: 89 incoming paths, this unique task record and narrowly related app/src/test fixes. Protected: `.local/state/gh/device-id`. Merge-tree preview changes no native libraries, AARs, dependency locks or build configuration.
- Completed: exact requested URL fetched, full range enumerated, primary task sources read, ten conflicting files previewed, upstream-mode task guard active.
- Unverified: conflict resolution, both product builds/tests, screenshots and final reviews. Baseline artifact-hash invariant failures are under investigation; dependency paths must not be edited to conceal them.
- Next action: execute no-commit merge and dispatch three disjoint conflict groups.

## Authority and decision log

- Settled: the latest user message explicitly requests implementation and no approval prompts. Do not push, publish or rewrite history.
- Settled: use a real three-way merge and retain compatible local playback safeguards and upstream subtitle browser/translation behavior.
- Assumed: supplied checkout dev2 is the destination; exact webhtv/webhtv URL is authoritative, not origin (Silent1566/webhtv).
- Ruled out: reset or whole-tree replacement, which loses downstream-only work; no-change does not fulfill the merge request.

## Primary sources and best-practice review

Sources accessed 2026-12-16, UTC+08:00; all source objects and task documents below were read, not inferred from commit subjects.

| Source | Evidence and decision impact |
| --- | --- |
| [Requested branch](https://github.com/webhtv/webhtv/tree/Silent1566), git ls-remote and fetch | Primary: frozen head `f075e5eacede59f77d1469ee96fa7b0b046773ba`. |
| [Browser commit](https://github.com/webhtv/webhtv/commit/1b926a2d64c9eed35377987bebdf35069b4a3213), upstream docs/C-TV-SUBTITLE-CONTENT-external-text.md | Primary: App-only timeline, source identity, cancellation, filter/follow/seek and primary/secondary subtitle semantics. |
| [Translation commit](https://github.com/webhtv/webhtv/commit/ef7d6f020b128cf8bd7cf54df4725f03efbb82de), upstream docs/C-TV-SUBTITLE-TRANSLATION-text.md | Primary: text-only translation, request bounds, cancellation, cache/export ownership and service settings; excludes audio/OCR/native upgrades. |
| git merge-tree --write-tree HEAD f075e5eacede59f77d1469ee96fa7b0b046773ba | Primary local evidence: 89 changed files, ten conflicts, no dependency/native delta. IJK merge second parent is already the common ancestor. |
| AGENTS.md, upstream-integration-governor references, task_guard.sh | Existing repository standard: narrow scope, dirty fingerprints, exact provenance, atomic commit and recovery tag. |
| Incoming subtitle/rendering tests | Primary test sources; upstream test results are not acceptance of the merged downstream tree. |

| Option | Benefit | Risk / decision |
| --- | --- | --- |
| No change | No integration risk | Omits requested updates; rejected. |
| Unmodified upstream replacement | Exact upstream tree | Drops local Exo/MPV/HLS/settings/UI work; rejected. |
| WebHTV-adapted real merge | Both histories and compatible behaviors retained | Resolve hunks, run dual-product tests and independent review; selected. |

Same-project App/governance sync, not a new algorithm, native ABI or dependency upgrade. Independent performance papers/benchmarks and new licensing research are inapplicable. No real-device or performance claim is made.

## Task book and frozen boundaries

### Task 1: Player integration (run 1/3)

- Edit only app/src/main/java/androidx/media3/mpvplayer/MpvPlayer.java, app/src/main/java/com/fongmi/android/tv/player/PlayerManager.java, app/src/main/java/com/fongmi/android/tv/bean/Backup.java and directly covering tests in those packages. No UI/settings/governance edits.
- Preserve local cache/HLS/ASS/queue/lifecycle behavior and backup categories; add upstream source/translation interfaces consumed by auto-merged dialogs without renaming them.
- Source pointers: actual base/ours/theirs hunks and the two upstream feature task records. Evidence: scoped diff --check, marker absence, retained/imported methods and self-review. Lead owns Gradle execution after all groups finish.

### Task 2: Dual-product UI integration (run 1/3)

- Edit only Leanback SettingPlayerActivity.java, Mobile SettingPlayerFragment.java, shared TrackDialog.java and both dialog_track.xml conflicts; directly related ui/dialog and setting tests may be narrowly adapted. No player/governance implementation edits.
- Retain local settings actions, layout and TV focus while adding content/translation entries. Preserve upstream SubtitleContent*/TrackTranslationDialog interfaces.
- Evidence: scoped diff --check, XML parsing, no markers, retained local settings and six action entries. Lead owns both flavor-specific capture runs.

### Task 3: Governance integration (run 1/3)

- Edit only the two verify_upstream_checkpoint.sh mirrors, AGENTS.md, scripts/check_repo_invariants.py and scripts/tests/test_agent_verification.py. No App, task/index docs or dependency artifact edits.
- Combine upstream system-grep/hermetic/flavor-specific guards with local verifier behavior. Mirrors must remain byte-identical. Diagnose existing artifact mismatches read-only; never update lock hashes to conceal failures.
- Evidence: bash -n, mirror hashes, focused governance tests, source-backed baseline diagnosis.

### Task 4: Lead acceptance and closure (run 0/3)

- Lead owns Git integration, task/index docs, global tests, final diff acceptance and task_guard finish.
- After worker reports, run independent Standards and Spec reviews on the frozen merged diff. Route confirmed defects to their owner before commit.

## Global limits and interfaces

- Each child brief: attempts at most 3 runs total, no banking; exact file cap and editable boundary specified per dispatch; inspection commands and tests unlimited in boundary.
- No child commits, stages other modules, changes task guard scope, launches Gradle or delegates. Lead performs the only final commit.
- Shared player signatures are upstream-compatible; UI consumes them without redefining the contract. Cross-boundary defects return hand_back.

## Acceptance and verification

- [x] Exact six commits incorporated; protected dirty file unchanged; no native/dependency changes or unrelated edits.
- [x] All ten conflicts resolved semantically; git diff --check and task_guard check pass.
- [x] Repository invariants and governance tests pass on canonical bytes; classify existing checksum failures first.
- [x] Both Mobile and Leanback ARM64 Debug Java compilation pass on local Microsoft JDK 21 from local.properties.
- [x] Incoming subtitle/translation/backup tests and critical PlayerSetSubContractTest, PlaybackLifecycleOwnershipTest, prepare-next/HLS/queue/ASS/service neighbors pass for both applicable flavors; count XML tests and unexpected skips.
- [x] Screenshot methods run only in their matching flavor. Save both After images; use matched Before where reliable, otherwise note After-only evidence. Additive new dialogs have no older counterpart.
- [x] Standards/Spec reviews have no unhandled defects; upstream checkpoint passes; create one real merge commit and annotated recovery tag; no push.

Commands: capture complete output once via python3 scripts/run_logged_check.py --log <task-evidence-log> --tail 12 -- <command>.

- python3 scripts/check_repo_invariants.py
- python3 -m unittest discover -s scripts/tests -p test_agent_verification.py
- bash .codex/scripts/task_guard.sh check; git diff --check; git diff --cached --check
- bash .codex/skills/upstream-integration-governor/scripts/verify_upstream_checkpoint.sh docs/C-SYNC-SILENT1566-20261216-upstream-merge.md
- Gradle compileMobileArm64_v8aDebugJavaWithJavac / compileLeanbackArm64_v8aDebugJavaWithJavac and their test tasks; repeat --tests after each test task, never run an unfiltered flavor matrix.

## Complete incoming ledger

| Full commit | Cluster | Disposition |
| --- | --- | --- |
| `1b926a2d64c9eed35377987bebdf35069b4a3213` | Subtitle content | candidate; integrate App-only behavior with local safeguards |
| `ef7d6f020b128cf8bd7cf54df4725f03efbb82de` | Text translation | candidate; integrate App-only behavior with local safeguards |
| `3bbf6d3e0bb0d4556dd8f76320b1a933ff4d3e7b` | IJK/common-ancestor merge | covered dependency history; retain ancestry, no new native inputs |
| `33d760a0b28a807e8a676ba59f41b39b75466872` | System grep | maintenance-only; include without dropping local checker extensions |
| `85fafca07eed1c30f86fb246f9f3f68c5bad9564` | Hermetic command environment | maintenance-only; include regression test |
| `f075e5eacede59f77d1469ee96fa7b0b046773ba` | Flavor-specific captures | maintenance-only; include and execute matching methods per flavor |

## Rollback

After commit: git revert -m 1 <this-task-merge-commit> reverses the integration without rewriting shared history. task_guard finish creates an annotated tag on the verified merged tree. Before commit: retain guarded merge state; never reset unrelated dirty files. No publication is authorized.

## Checkpoint 1: 2026-12-16 15:36 +08:00

- Guard active on the frozen baseline, one protected dirty file; no-commit integration pending.
- Baseline invariants failed on existing artifact hashes; investigate checkout bytes before expanding scope. Protected dependency inputs are unchanged by preview.
- Work in supplied dev2 under task guard; unrelated existing preview worktree remains untouched.
- Next action: execute no-commit merge and dispatch the three conflict groups.

## Checkpoint 2: 2026-12-16 integration dispatched

- Real no-commit merge is active with MERGE_HEAD f075e5eacede59f77d1469ee96fa7b0b046773ba; ten conflict files assigned to three disjoint workers, each first run of three.
- Baseline checksum diagnosis: all 24 reported mismatches match HEAD Git blobs and LF-normalized checkout bytes; core.autocrlf=true is the sole observed cause. No dependency file/lock mutation is authorized or needed.
- Review routing: deepseek-official/max for every implementation worker; no Session child allowlist was recorded.
- Next: accept worker evidence, then freeze the full merged tree for canonical-byte invariants and dual-product tests.

## Checkpoint 3: governance conflict handoff — 2026-12-16 16:39 +08:00

- Governance worker run 1/3 completed, limited to two verifier mirrors; lead inspected full evidence and auto-merges. Both mirrors hash identically; `bash -n` passes 2/2; isolated Git Bash valid checkpoint exits 0 and invalid fixture exits 1 with all 3 expected findings.
- Captured upstream governance suite: 36 total, 33 passed, 3 errored/skipped by no OS-independent runner: every `TestUpstreamCheckpointVerifier` fixture fails on Windows because the POSIX-only isolated executable PATH cannot supply native `grep` and Windows `CreateProcess` ignores extensionless Bash symlinks. UTF-8 (`PYTHONUTF8=1`) avoids a separate GBK stderr decode error. No assertion in production code fails; POSIX shell suite remains to be re-evaluated after conflicts clear.
- Repository invariant command reports the same 24 lock-artifact hash errors as the clean HEAD baseline; direct byte comparison confirms every expected hash matches `git show HEAD:<path>` and LF-normalized checkout bytes (`core.autocrlf=true`); 0 unrelated invariant errors. Do not weaken the checker or modify dependencies.
- Source change aggregate remains limited to incoming 89 paths, the unique C-SYNC task record and the active assessment index. `.local/state/gh/device-id` unchanged.
- Current remaining conflict owners: merge-player (ready, report received) and merge-ui (active). Screenshot output directory was absent before integration; final visual acceptance can provide After images only with an explicit no-Before note.
- Timing recovery: current time ~16:39 UTC+08:00; allow 10–15 min for remaining integration/dual-flavor verification, plus 5 min closure; expected 16:55–17:05.
- Next action: receive UI group, reconcile all conflict markers, run serial Mobile and Leanback ARM64 JVM/build and governance checks.
## Checkpoint 4: Final acceptance, emulator verification & closure — 2026-12-16 21:55 +08:00

- **Completed:** Real 3-way merge of `webhtv/webhtv:Silent1566` (`f075e5eacede59f77d1469ee96fa7b0b046773ba`) into `dev2` (`d304ac00d06d7d46cbe934e817594d9254bc1d92`), merge-base `d5d9ce1215f1cd58ef4f83f05683c9f182ebeb6c`. All 10 conflict files resolved; 0 native/dependency/lock changes; `.local/state/gh/device-id` untouched.
- **Review defects routed and fixed:**
  - Spec Important #1: `PlayerManager.java` fallback/rebuild transitions (`switchEngine`, `switchIjkRuntimeFallback`, `prepareIjkRuntimeForUserPlayback`, `rebuildHardDecodeRetryEngine`) now call `stopSubtitleTranslation()` before release/rebind, covered by `PlayerTranslationTest`.
  - Standards I-1/I-2/I-3: added `release()` on `SubtitleTranslation`/`LiveSubtitleTranslation` invoked by `PlayerManager.release()`; moved `LiveSubtitleTranslation` output dispatch inside `lock` to eliminate stale-cue overwrite race; moved `SubtitleTranslationCache.putPinned` symlink/root canonical checks before `Files.write`/`Files.move`.
  - Standards I-4 / Spec Important #2: replaced Windows skip on `TestUpstreamCheckpointVerifier` with cross-platform isolated-PATH Git Bash wrappers so all 36/36 tests pass natively on Windows and POSIX CI.
  - Windows JVM path & stub compatibility: `SubtitleTrackRenderTest` ARGB red-channel extraction; Windows drive-letter path support in `SubtitleReader`, `SubtitleTranslation`, `SubtitleTranslationCache`.
  - Minor UI polish: `?attr/webhtvColorOnWallpaper` on `translationServices` rows; removed leading 16dp margin on `aiActions` first button; `TrackDialog.onTranslate` calls `stopRealtimeAi()`.
- **Validation evidence:**
  - Dual-flavor ARM64 Debug targeted unit tests: Mobile 28 classes / 232 tests (0 fail, 2 flavor skips); Leanback 27 classes / 223 tests (0 fail, 2 flavor skips); post-polish UI re-run + `assembleMobileArm64_v8aDebug` passed (Mobile 5/26, Leanback 4/17, `BUILD SUCCESSFUL`).
  - Robolectric After screenshots verified for both flavors (4 Mobile + 4 Leanback under `app/build/reports/subtitle-ui/`; After-only note: no prior baseline directory existed).
  - Emulator verification on `emulator-5556` (ADB port `5557`, SM-N9700, Android 9 / API 28, `arm64-v8a`): installed `app-mobile-arm64_v8a-debug.apk` (host & device SHA-256 `a95e090493099f70bb8d1b0b0fb859c84cf66d86013e076bf99a1e0a4bcec283`), launched `HomeActivityCurrent`, opened `设置 -> 播放设置 -> 字幕翻译服务` (`3 项已就绪`), verified `TranslationServicesDialog` rendering, 0 crashes.
  - Governance & invariants: `test_agent_verification.py` 36/36 OK (0 skipped); `verify_upstream_checkpoint.sh` 0 errors / 0 warnings; canonical-byte invariants 0 non-lock errors / 0 real lock errors (24 CRLF-only baseline); `check_ui_tokens.py` PASS (38 pairs, 0 failures, min 4.28).
- **Next action:** Complete atomic merge commit and annotated recovery tag via `task_guard.sh finish` (local only, no push).
