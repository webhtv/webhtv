# C-TV-LIVE-TIMESHIFT — JSON 直播时移与直播源兼容实施计划

> Agentic workers: use subagent-driven-development within the task boundaries below. Lead owns acceptance, documentation, the atomic commit and recovery tag.

**Goal:** 声明时移能力的 JSON 直播源可在滑动窗口内 seek 与返回直播，不破坏普通直播、EPG 节目回看、来源认证或字幕功能。
**Architecture:** JSON 数据能力是显式准入；独立 TimeshiftPlayback 持有可取消请求及毫秒绝对时间；系统 Player 视图发布一致的滑动窗口，双端沿既有控制入口接入。保留本地播放器、Surface、预载、诊断、缓存与字幕所有权，不整文件移植上游控制器。
**Tech stack:** Java / existing Media3 1.11.0-alpha01-fongmi / OkHttp / Gson / JUnit / Robolectric. No new dependency, ABI or native artifact.
**Spec:** 本文的决策与验收标准；父评估 docs/upstream-player-dependency-merge-assessment-2026-11-08.md:197–210、420–421。

## Recovery anchor

- Baseline: Silent1566@f075e5eacede59f77d1469ee96fa7b0b046773ba; 2026-12-16 15:25 CST; initial dirty paths: none. At this checkpoint origin/Silent1566 matches HEAD.
- Authority: 用户续办直播时移及直播源兼容，当前明确无需询问审批；已选择推荐的 JSON timeshift 契约。新提交不自动推送，不覆盖正常设备安装或清数据。
- Scope: 三个实现边界（含终审后扩展接入的 PlaybackActivity.java）、8 组定向测试，本文与父评估索引；task_guard C-TV-LIVE-TIMESHIFT/upstream。
- Completed: 基础实现已提交 `05a2a2cb8b320adebbe3ead9f5140571ea2d0472`（标签 `recovery/C-TV-LIVE-TIMESHIFT/20261216235536-05a2a2cb8b32`）；随后在 5561 模拟器双端真机测试中暴露并修复了带 `#EXT-X-PROGRAM-DATE-TIME` + `#EXT-X-ENDLIST` 的回放 HLS 触发 Media3 `SimpleBasePlayer$State.getPlaylist()` 崩溃的真实缺陷，双端 5561 模拟器实测与回归测试全部通过。
- Unverified: 未执行真实线上时移服务商联调、遥控器物理按键/长播稳定性、MPV/IJK 真机解码路径或全量 Gradle/native ABI 矩阵；不据此外推。
- Risks: 模拟器暴露的 `TimeshiftPlayer.getState()` PDT 回放崩溃已定向修复并补充 JVM + 双端真机回归，无已知未路由阻塞。
- Next action: 执行 quick-fix 原子提交与注释 recovery 标签，交付 5561 双端实测结果；不自动推送。

## Settled decisions and global constraints

- Settled: JSON timeshift:{url,start,window} 沿上游协议；start/window/{time} 全为 Unix 毫秒或毫秒时长；{time}=0 表示返回直播。支持原始与百分号编码的 time token。
- Assumed: 仅显式声明且有效的来源具有这项能力；真实来源服务需自行提供该解析接口。无真实服务商样本不外推兼容承诺。
- Ruled out: 不杜撰 M3U 私有时移属性、不将 catchup-* 自动升级为时移、不新增本地录像/磁盘 DVR、不合入上游大规模控制器重构。
- Completion: JSON 传递与回看隔离、可控窗口/网络/取消证据、双端控制及定向 JVM/Java 编译、仓库检查、独立 Lead review、原子提交与注释 recovery tag。

### Protocol and error semantics

Resolver URL must be HTTP(S), contain {time} (or %7Btime%7D, case-insensitive), with start>0, start<now and window>0. Window is [max(start,now-window),now]. Seek positions are relative to its current start, clamped inside it; unset/default/at-or-beyond-end requests resolve {time}=0. Absolute replay epoch must remain consistent as the window moves, during pause and when the returned HLS window has a known windowStartTimeMs.

Resolver returns existing direct Result JSON (url, format, header), not another parse request or multi-source choice. HTTP error, malformed/empty/unsupported result, cancellation or stale callback must not replace the running media. Preserve playWhenReady; only the newest pending request and current playback owner may apply. Clear pending requests on new media, channel/line/source switch, stop, clear and release. Returned metadata must not recursively replace the original provider capability.

Resolver uses tagged source-scoped Auth.Context, never legacy host-cache fallback. Preserve noncredential request headers as appropriate, strip inherited credentials across origins; do not copy a previous media Authorization/Digest header to another origin or resource. Resolve returned media authentication using existing origin rules and explicit new headers; do not leak Authorization, Cookie, Proxy-Authorization or inherited query auth on redirects/source change. Exo's existing source-scoped media factory stays intact; native engines retain their existing explicit-header behavior, with no claim of newly implemented implicit native subresource authentication.

Ordinary playback remains untouched when capability is absent/invalid. EPG getUrl(Channel,EpgData) clears timeshift before format/rtsp_range and preserves authorization. Replay is still a live-origin session but suspends present-time WebSocket/Spider live danmaku; returning to live resumes the selected source without discarding stored selection. Preserve track/style and original-media HLS ad timeline mappings rather than inventing a second ad-removal timeline.

## Evidence and alternatives (accessed 2026-12-16)

| Evidence | Grade | Decision impact |
| --- | --- | --- |
| FongMi/TV 43bf0b0f1d4673a81c815d72df50e547bb4bc4e6 ([patch](https://github.com/FongMi/TV/commit/43bf0b0f1d4673a81c815d72df50e547bb4bc4e6.patch), [Timeshift source](https://raw.githubusercontent.com/FongMi/TV/43bf0b0f1d4673a81c815d72df50e547bb4bc4e6/app/src/main/java/com/fongmi/android/tv/bean/Timeshift.java)) | A source | Provider resolver, moving shared timeline, return-live=0 and explicit EPG separation. |
| FongMi/TV 939747b3f174aef9f9b91e6b7b1a71117104eed2 ([patch](https://github.com/FongMi/TV/commit/939747b3f174aef9f9b91e6b7b1a71117104eed2.patch)) | A source | pending-future identity rejects post-cancel callbacks. Must carry with 93. |
| [Media3 live streaming](https://developer.android.com/media/media3/exoplayer/live-streaming), [RFC 8216 §6.2.2](https://www.rfc-editor.org/rfc/rfc8216.html#section-6.2.2) | A official | seek relative to current window; default near live edge; segment identity/window motion must be respected. |
| catvod/src/main/java/com/github/catvod/utils/Auth.java:42–119; catvod/src/main/java/com/github/catvod/net/OkHttp.java:54–57; docs/C-TV-LIVE-AUTH-live-hls-auth.md | A local source / recorded fixtures | Existing explicit credentials and origin isolation; keep tagged network requests and Exo factory/cache safeguards. |
| LiveApi.java:47–69; PlayerManager.java:1063–1109,1355–1357,1893–1949; PlaybackService.java:471–545; both LiveActivity seek handlers | A local source | Current catchup and live seek rejection; adapt existing contracts rather than port upstream MediaItemFactory or new LivePlaybackController. |

External web readings were cloud-extracted exact source, not a local upstream checkout; compare adapter behavior with local fixtures rather than assume upstream tests. The 6a5d4b2e6176df819e8fa9b03b81d9ea23daa75f large controller/UI refactor and preload-only c2e3ca0e89ccdc2b2c288c5f89aa16ba804c6678 / 23fbfdfc01e8c003eca396f60f6916e354803307 are not this unit's dependencies. No algorithm/ABI change: papers and general performance benchmarks are not applicable. No performance benefit or universal provider compatibility is claimed.

| Alternative | Verdict |
| --- | --- |
| No change | Safe but leaves the selected JSON capability and live seek unavailable. |
| Unmodified upstream | Reject: upstream media/service/control architecture differs; lacks WebHTV source/auth/cache/diagnostic ownership adaptations. |
| WebHTV-adapted | Select: additive capability, standalone cancellation/timeline adapter and existing dual-end controls, no dependency/native changes. |

## Frozen interfaces and task book

Data produces bean.Timeshift with boolean isValid(long nowMs), long getStart(long nowMs), String getUrl(long epochMs); nullable Timeshift getTimeshift()/void setTimeshift(Timeshift) on Channel and Result; nullable Timeshift getTimeshift() on engine.PlaySpec. Constructors from Result/fromParse/copyWithFormat and favorite cloning retain capability/auth; missing capability remains null. No JSON schema migration.

Runtime produces PlayerManager.boolean canSeek(), TimeshiftPlayback getTimeshift(); TimeshiftPlayback.boolean isActive()/isReplaying(), ListenableFuture<?> seekTo(long positionMs), long getPosition()/getDuration(). Existing getPosition/getDuration/getBufferedPercentage and system controller's timeline describe the same window. UI consumes only canSeek and existing playback seek/progress APIs; it never calls provider network APIs.

| Task | Owner / runs | Write boundary | Acceptance |
| --- | --- | --- | --- |
| Data + source compatibility | timeshift-data / 1 of 3 | bean/Timeshift, Channel, Result; engine/PlaySpec; api/LiveApi; new TimeshiftTest, PlaySpecTimeshiftTest, LiveTimeshiftContractTest | JSON validity/units/token cases, copy/fromParse preservation, absent/invalid no-op, EPG clears capability and keeps auth/range. |
| Runtime + system timeline | timeshift-runtime / 2 of 3 | player/TimeshiftPlayback, TimeshiftPlayer, TimeshiftTimeline, PlayerManager; service/PlaybackService; new TimeshiftPlaybackTest, TimeshiftTimelineTest, TimeshiftPlayerTest, PlayerManagerTimeshiftTest | Moving/pause/default timeline; latest-only/stop/switch/release; failure leaves current media; tagged origin auth; same system timeline/commands; selected realtime danmaku suppression/resumption. |
| Dual-end controls | timeshift-controls / 2 of 3 | shared PlaybackActivity; mobile/leanback LiveActivity; new ui/activity/LiveTimeshiftControlTest | Valid capability seeks through existing controller and CustomSeekView; ordinary live retains line switch; controller/owner/lifecycle/key-session gates stay intact; both flavors exercise applicable tests explicitly. |
| Lead acceptance/closure | lead / 2 of 3 | This document and parent index only | Final diff + combined relevant tests/compilation/invariants/checkpoint verifier; every noticed defect repaired or scoped; commit/tag only after acceptance. |

- [x] Each child writes its behavior tests first and records the observed RED, then minimal GREEN implementation and self-review within its boundary.
- [x] Lead checks each returned diff against the task/spec, then runs combined risk-relevant tests. Passing reports are evidence, not acceptance.
- [x] Lead records final verified counts, paths and remaining coverage limits. Do not run the full Gradle/native matrix.
- [x] Finish one atomic task-guard commit and a unique annotated recovery tag; do not auto-push.

### Execution limits and verification

All children: one brief has at most 3 total runs, accumulating; workspace writes only in its table boundary; scratch/logs under /tmp are allowed. File caps: data 8, runtime 9, controls 3 (single-brief totals). Read/search/commands/test runs unlimited inside the boundary. No nested implementation/review agents, no task-guard start/finish, staging, commit, tag, push, native build, dependencies or device install by children. Gradle calls serialize through flock /tmp/webhtv-live-timeshift-gradle.lock, with targeted classes and --max-workers=2; report transient sibling compilation dependencies rather than widening scope.

Use python3 scripts/run_logged_check.py --log /tmp/webhtv-live-timeshift-<owner>-<phase>.log --tail 25 -- bash ./gradlew --console=plain --max-workers=2 :app:testLeanbackArm64_v8aDebugUnitTest --tests <the named test class> (the owner/phase/class names are actual task choices, not provider data). Repeat --tests after every test task if batching flavors. Lead also compiles Mobile/Leanback ARM64 Debug Java, runs check_repo_invariants.py plus scripts/tests/test_agent_verification.py, git diff --check, task_guard check and upstream checkpoint verifier. Core behavioral tests use controlled clock/player and actual local HTTP or recorded request responses; no wall-clock sleep guesses.

## Checkpoint 1 — 2026-12-16 15:53 CST / parallel implementation

- All three children are still on run 1/3; no acceptance verdict yet. Data reports the frozen getters are published and independent bean RED→GREEN (8 cases); subsequent contract tests reached actual behavioral RED (10 cases / 8 failures). Lead will review final logs/diff rather than accept these interim reports.
- Shared compilation failures are routed to their owners, not treated as behavioral RED: data removed its temporary bean.Class reflection collision; controls corrected its test Shadow API; runtime owns the current PendingCall/OkHttp tag interface error. Lead independently read the controls log at lines 123–146 confirming the exact missing generic tag method.
- Runtime confirmed locked Media3 has ForwardingSimpleBasePlayer and will wrap the existing service ForwardingPlayer without replacing raw engine Player. Resolver credential inheritance is suppressed; the reported legacy Cookie redirect gap is mitigated within resolver construction, with final request/redirect fixtures still required.
- Controls reports a planned 17-case real Activity/MediaSession matrix (Mobile 9 applicable + 8 opposite-flavor skips; Leanback 14 + 3). It preserves line-switch owner/lifecycle admission and adds a Mobile preview→commit trace snapshot within the two Activity boundary; evidence not yet accepted.
- Shared compile follow-up: runtime now reports testCompile success and 8 expected lifecycle behavioral REDs in /tmp/webhtv-live-timeshift-timeshift-runtime-red-lifecycle-fixed3.log. Data and controls were notified to resume their own evidence runs; all remain run 1/3, not accepted.
- Next action: collect final self-verification from the children, then Lead reads final diff and runs combined risk-relevant verification. No polling, unrelated edits, device installation or push.

## Lead data review — run 1/3 report received

Data returned 8 files and its final 25-case GREEN with saved XML snapshots. Lead independently read the full production diff/new Timeshift source and all three new behavior-test files: explicit JSON admission, favorite copies, snapshot fromParse/copyWithFormat and clear-before-EPG-format preserve the frozen contract. No named defect found in that diff; acceptance remains pending the integrated Lead verification.

Lead compiled Timeshift + TimeshiftTest directly from final source against cached Gson/JUnit and ran JUnitCore in a fresh temporary classes directory: /tmp/webhtv-live-timeshift-lead-bean-compile.log and /tmp/webhtv-live-timeshift-lead-bean-test.log, 9 tests / 0 failures. This does not substitute for integrated Result/LiveApi/PlaySpec and dual-flavor verification. Runtime and controls remain active on run 1/3; their scopes are not edited by Lead.

## Checkpoint 2 — 2026-12-16 19:14 CST / unblock shared seam

The original 16:25 estimate was missed. This is not accepted work: runtime's test-fixture conversion repeatedly blocked shared test compilation. All child briefs remain run 1/3; no user stop or cold replacement occurred. Lead resumed systematic debugging rather than repeat status polling.

Lead's fresh read confirms TimeshiftPlayback.java, TimeshiftPlayer.java and PlayerManager.canSeek()/getTimeshift() now exist. The remaining helper errors are concrete: stale ControlledCalls.items references, old cancelled/fail API, PendingCall.respond references an unowned server, and newCall pre-executes the Call before returning it for the runtime to enqueue. Runtime received those exact source lines and must retain one stable MockWebServer/Dispatcher model with unexecuted Call creation and test-owned cleanup; no further fake/real model oscillation.

Controls has been told the frozen interface now exists and to implement its two Activity changes from its already captured 17-case RED. It must stop repeated grep/Gradle loops and defer shared verification until runtime supplies one successful compileTest. Final verification will still run all 19 control cases and the integrated runtime/data suite; no gate is waived.

Next action: collect runtime's successful compilation and behavior verification, controls' final self-report, then run the independent Lead acceptance. Service timeline wiring and failure/credential ownership remain required, not assumed from the presence of methods.

## Checkpoint 3 — 2026-12-16 20:10 CST / Lead acceptance and closure

- Independent read-only review (`timeshift-final-review`, run 1) flagged 3 Critical + 5 Important defects across runtime/service/controls (player switch/decode rebuild triggering redundant seek or stale live epochOffset; live HLS sliding window drifting to 00:00 when epochOffset was locked; `PlaybackActivity` binding `CustomSeekView.progressPlayer` to raw engine instead of `TimeshiftPlayer`; `applyTimeshift` re-enabling `Danmaku.empty()` or clearing static danmaku; off-main-thread `sourceSpec` read and unguarded header build in `seekTo`; missing `setCurrentAd(INDEX_UNSET, INDEX_UNSET)` / `COMMAND_SEEK_TO_MEDIA_ITEM` in `TimeshiftPlayer`; missing `controller() != null` guard and warm-window `seekToEnd` race; and corresponding test coverage gaps).
- Scope widened strictly to add `app/src/main/java/com/fongmi/android/tv/ui/activity/PlaybackActivity.java` under active `task_guard`; all 8 defects were routed back to `timeshift-runtime` (run 2/3) and `timeshift-controls` (run 2/3) and fixed with targeted behavioral regression tests.
- Lead ran fresh combined verification (`/tmp/webhtv-live-timeshift-lead-combined-r2.log`, `BUILD SUCCESSFUL in 58s`):
  - Compilation: `:app:compileLeanbackArm64_v8aDebugJavaWithJavac` and `:app:compileMobileArm64_v8aDebugJavaWithJavac` passed.
  - Leanback unit tests (`:app:testLeanbackArm64_v8aDebugUnitTest`, 16 suites): 134 tests / 0 failures / 0 errors / 4 skipped (opposite-flavor `Assume` in `LiveTimeshiftControlTest`), covering `TimeshiftTest` (9), `PlaySpecTimeshiftTest` (4), `LiveTimeshiftContractTest` (8), `LiveAuthPlaybackTest` (4), `TimeshiftTimelineTest` (1), `TimeshiftPlaybackTest` (11), `TimeshiftPlayerTest` (2), `PlayerManagerTimeshiftTest` (3), `PlayerManagerDanmakuTest` (13), `PlayerSetSubContractTest` (6), `ExoRtspLiveLagControllerTest` (10), `ExoRtspLiveLagPolicyTest` (9), `LiveTimeshiftControlTest` (24: 20 passed / 4 skipped), `PlaybackLifecycleOwnershipTest` (8), `TvSeekOwnershipIntegrationTest` (5), `CustomKeyDownSeekOwnershipTest` (17).
  - Mobile unit tests (`:app:testMobileArm64_v8aDebugUnitTest`, 8 suites): 62 tests / 0 failures / 0 errors / 11 skipped (opposite-flavor `Assume` in `LiveTimeshiftControlTest`), covering `TimeshiftTest` (9), `PlaySpecTimeshiftTest` (4), `LiveTimeshiftContractTest` (8), `TimeshiftTimelineTest` (1), `TimeshiftPlaybackTest` (11), `TimeshiftPlayerTest` (2), `PlayerManagerTimeshiftTest` (3), `LiveTimeshiftControlTest` (24: 13 passed / 11 skipped).
  - Invariants & governance: `git diff --check`, `task_guard.sh check`, `python3 scripts/check_repo_invariants.py`, `python3 -m unittest discover -s scripts/tests -p 'test_agent_verification.py'` (34/34 OK), and `verify_upstream_checkpoint.sh` passed.
- Scoped re-review (`timeshift-final-review`) returned `status: ready` with all 8 findings verified closed and zero remaining blockers.
- Upstream provenance: FongMi/TV `43bf0b0f1d4673a81c815d72df50e547bb4bc4e6` and `939747b3f174aef9f9b91e6b7b1a71117104eed2` (adapted narrowly to WebHTV; no dependency, lockfile, ABI, or native binary changes).
- Uncovered verification explicitly kept out of scope: real provider live/timeshift endpoints, on-device/remote Exo/MPV/IJK decoding & long-play stability, full Gradle/native ABI matrix. No push or device installation performed.

## Checkpoint 4 — 2026-12-17 01:05 CST / 5561 模拟器双端实机验证与 PDT 崩溃修复

- 测试环境：ADB `192.168.50.3:5561`（HD1910，Android API 28，x86_64 + ARM64 兼容），独立隔离包 `com.fongmi.android.tv.timeshiftproof` + `.test`（经 `aapt2` 验证包名；`com.silent.android.webhtv` 未覆盖、未清数据），主机双源环回 HTTP 服务（18971/18972，经 `adb reverse` 接入）与 `ffmpeg` 合成的 H.264/AAC HLS 直播流与回放流（含 `#EXT-X-PROGRAM-DATE-TIME` + `#EXT-X-ENDLIST`）。证据保存在 `/tmp/webhtv-live-timeshift-emulator-20261217/evidence/`。
- **模拟器暴露的真实生产缺陷（已修复）**：在 5561 模拟器实测进入带 `#EXT-X-PROGRAM-DATE-TIME` 与 `#EXT-X-ENDLIST` 的回放 HLS 时，ExoPlayer 产生的 `Timeline.Window` 同时具备 `windowStartTimeMs != C.TIME_UNSET` 与 `liveConfiguration == null`，导致 `TimeshiftPlayer.getState()` 调用 `state.getPlaylist()` 触发 Media3 `IllegalArgumentException: windowStartTimeMs can only be set if liveConfiguration != null` 进程崩溃。
- **TDD 修复 (`C-TV-LIVE-TIMESHIFT-FIX-PDT`)**：
  - 先在 `TimeshiftPlayerTest#finishedReplayWithProgramDateTimeTimelineDoesNotCrashGetState` 精准复现 `IllegalArgumentException`（RED：`/tmp/webhtv-live-timeshift-pdt-red.log`）。
  - 最小修复 `TimeshiftPlayer.java`：不再调用 `state.getPlaylist()` 物化底层 VOD 窗口，直接基于 `getPlayer()` 的 `currentMediaItem` / `currentTracks` / `mediaMetadata` / `currentManifest` 构造合成的时移 `MediaItemData`。
  - 双 flavor JVM 回归全绿（`/tmp/webhtv-live-timeshift-pdt-final-jvm.log`，`BUILD SUCCESSFUL in 49s`：`TimeshiftPlayerTest`、`TimeshiftPlaybackTest`、`PlayerManagerTimeshiftTest`、`LiveTimeshiftControlTest`）；`check_repo_invariants.py`、`test_agent_verification.py`（34/34 OK）均通过。
- **5561 模拟器双端真机验收结果（修复后）**：
  - **Leanback ARM64 Debug**：`OK (4 tests)`，耗时 `10.968s`（`/tmp/webhtv-live-timeshift-emulator-20261217/evidence/leanback-instrument-3.log`）。
  - **Mobile ARM64 Debug**：`OK (4 tests)`，耗时 `10.518s`（`/tmp/webhtv-live-timeshift-emulator-20261217/evidence/mobile-instrument-3.log`）。
  - 实测覆盖项：1) JSON 直播源（Basic 认证 + `LiveParser` → 收藏克隆 → `LiveApi` → `PlaySpec` → `PlaybackService` + `ExoPlayerEngine`）离屏 Surface 渲染真实首帧、`MediaController` 与 `CustomSeekView` 同步呈现 ~02:00 滑动窗口、`controller.seekTo(30_000L)` 切入带 PDT 的回放流并渲染新首帧、`controller.seekToDefaultPosition()` 发 `{time}=0` 返回直播流并渲染首帧；2) 302 跨源重定向至 18972 返回 401 时不泄露 `Authorization` 与 `Cookie`，且原直播继续播放；3) EPG 回看清除 `timeshift` 且按 VOD 可 seek，普通无时移直播不可 seek；4) 慢解析途中调用 `stop()` 取消在途请求，3s 后保持 `STATE_IDLE` 不误启播。
- 清理核验：已卸载 `com.fongmi.android.tv.timeshiftproof` 与 `.test`，撤除 18971/18972 `adb reverse`，确认 `com.silent.android.webhtv` 完好。

## Rollback and delivery

Before commitment, revert only this task's declared paths to the baseline if acceptance cannot be reached; do not use a destructive reset. After atomic commitment, use the generated recovery tag to identify the whole compatibility set, and git revert that single implementation commit if needed. Keep source/adapter/tests/docs together; no shared upstream branch or published tag moves. Real provider/device/long-play coverage must be reported separately from JVM/Java compilation, not inferred.
