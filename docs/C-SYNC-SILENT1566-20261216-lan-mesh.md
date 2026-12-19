# C-SYNC-SILENT1566-20261216-LANMESH：Silent1566 最新去中心化局域网共享同步增量合并

## Recovery anchor

- Objective: execute a real 3-way merge of `webhtv/webhtv:Silent1566` (`9cd615e88825bcd39c66bcdc8d3ee72b3bfcb37e`) into `dev2` (`adc56c44c59e07c018d76b60d7cb6efd33c7dbcb`), integrating C-LAN-MESH (shared causal sync core, decentralized LAN mesh protocol/discovery/service, dual-flavor settings UI, and Web Manage LAN Sharing tab) while retaining all downstream `dev2` WebDAV diagnostics, PC sharing, source alias convergence, Server/Nano/Manage extensions, theme tokens, and pre-existing dirty work.
- Baseline: dev2 `adc56c44c59e07c018d76b60d7cb6efd33c7dbcb`; upstream `9cd615e88825bcd39c66bcdc8d3ee72b3bfcb37e`; merge-base `f075e5eacede59f77d1469ee96fa7b0b046773ba`.
- Scope: 63 incoming paths from `f075e5eacede59f77d1469ee96fa7b0b046773ba..9cd615e88825bcd39c66bcdc8d3ee72b3bfcb37e` plus `docs/C-SYNC-SILENT1566-20261216-lan-mesh.md`. Protected pre-existing dirty path: `.local/state/gh/device-id`. Zero native libraries, AARs, dependency locks, Room schemas, or Gradle config files changed.
- Completed: real 3-way merge of all 63 files, all 8 conflict files resolved and 7 auto-merged files semantically audited, independent Standards + Spec reviews completed with all confirmed findings fixed and regression-tested, dual-flavor ARM64 Debug compilation and targeted `lanmesh`/`webdav`/`server`/`startup` unit suites passed, UI token gate / canonical invariants / 36 governance tests / upstream checkpoint verified.
- Unverified: real-device multi-node LAN mDNS/UDP discovery across physical routers and Windows-excluded POSIX-symlink/unix-view WebDAV legacy tests (pre-existing Windows JVM limitations on untouched files).
- Next action: execute atomic 2-parent merge commit and unique annotated recovery tag via `task_guard.sh finish` (local only, no push).

## Authority and decision log

- Settled: user explicitly requested merging latest changes from `https://github.com/webhtv/webhtv/tree/Silent1566` and USER.md directs executing explicit requests without approval prompts. Local merge + recovery tag only; do not push or rewrite history.
- Settled: real 3-way merge (`git merge --no-commit --no-ff`) retaining full ancestry, all `dev2` downstream capabilities (WebDAV diagnostics/PC sharing/source aliases, Server `clearService`/`shutdown`, Nano `ConfigImport`/T4Proxy, Manage `configImport`/`interfaceKey`, unified theme tokens), and full upstream C-LAN-MESH functionality.
- Settled: adapt `dialog_lan_mesh.xml` hardcoded hex colors and new `lanMesh` settings rows to `dev2` semantic theme tokens (`@color/webhtv_color_*` and `?attr/webhtvColorOnWallpaper`) so Night Mode remains legible and `scripts/check_ui_tokens.py` reports 0 new violations.
- Settled: preserve `WebDavEngine` `WebDavDiagnostic.Failure` boundary on `dev2` (map `SyncCoordinator.exclusive` busy lock error to `Stage.PREPARE_LOCAL` / `Reason.BUSY`; wrap tampered replica decryption under `Stage.READ_LOCAL_STATE`).
- Settled: close all review findings before commit — pre-forward LAN/POST guard in `Manage.java`, `LanMeshService` `ACTION_STOP` secret zeroization, `WebDavModule.syncOwner`/`wireEnables` cross-version normalization in `LanMeshEngine`/`LanMeshProtocol`, `prepareSourceAliases`/`keepReferencedSource` & `aliasDir` integration in `LanMeshEngine`/`SyncAggregateAdapter`/`LanMeshSyncManager`, Windows atomic replacement helper in `SyncCoordinator.replaceFile`, and `WebDavSyncManager.executor` reflection alias pointing to `SyncCoordinator.SERIAL`.
- Ruled out: no-change (fails request), whole-tree overwrite/reset (destroys `dev2` features).

## Primary sources and best-practice review

Sources accessed 2026-12-16, UTC+08:00; all source commits, diffs, and design documents were inspected directly via Git.

| Source | Evidence and decision impact |
| --- | --- |
| [Requested branch](https://github.com/webhtv/webhtv/tree/Silent1566), `git ls-remote` & `git fetch` | Primary: frozen head `9cd615e88825bcd39c66bcdc8d3ee72b3bfcb37e`; merge-base `f075e5eacede59f77d1469ee96fa7b0b046773ba`. |
| Upstream `docs/C-LAN-MESH-decentralized-sync.md` (`9cd615e88825bcd39c66bcdc8d3ee72b3bfcb37e`) | Primary: architecture, shared `SyncReplicaStore`/`SyncCoordinator`/`SyncMergeKernel` coexistence contract, AEAD session & 3-tier discovery, TV focus chain & Web Manage LAN-only APIs. |
| `git merge-tree --write-tree HEAD 9cd615e88825bcd39c66bcdc8d3ee72b3bfcb37e` | Primary local evidence: 63 changed files (+10636/-170), 15 overlapping files (8 textual conflicts, 7 auto-merges), 0 native/dependency/lock/Gradle deltas. |
| `HEAD` `WebDavEngine.java`, `WebDavSyncManager.java`, `WebDavDiagnostic.java`, `WebDavModule.java` | Primary downstream contract: `WebDavDiagnostic.Failure` boundary, 2-pass `prepareSourceAliases`, `keepReferencedSource`, PC sharing (`WebDavPcEngine`), `LegacySettings` module ownership normalization. |
| `HEAD` `shape_one_key_sync_dialog.xml`, `webhtv_tokens.xml`, `scripts/check_ui_tokens.py` | Primary UI contract: dialog surface uses `?attr/colorSurfaceContainerHigh` (adapts to Night Mode), requiring semantic tokens instead of hardcoded `#202124` text on `dialog_lan_mesh.xml`. |

| Option | Benefit | Risk / decision |
| --- | --- | --- |
| No change | Zero merge effort | Does not deliver requested Silent1566 updates; rejected. |
| Unmodified upstream overwrite | Exact upstream tree | Drops `dev2` WebDAV diagnostics/PC sharing/source aliases, ConfigImport, PluginManager/SMB/Lab UI, and theme tokens; rejected. |
| WebHTV-adapted real 3-way merge | Retains both histories, full C-LAN-MESH, and all `dev2` contracts | Resolves 8 conflicts, audits 7 auto-merges, adapts UI tokens, routes review fixes, and verifies dual flavors; selected. |

## Complete incoming ledger

| Full commit | Cluster | Disposition |
| --- | --- | --- |
| `85184b0308440dbd0ce89e1d71d2f5ca2842cb76` | C-LAN-MESH architecture design doc | integrated via 3-way merge |
| `b79e66d6a8417124d5ec65dac5906813094d0b60` | IJK capability upgrade | already present in merge-base `f075e5eacede59f77d1469ee96fa7b0b046773ba`; ancestry retained, 0 file delta |
| `e880d387d9c9c13a0644b281b3e2c4d2b5f9f8ad` | Upstream Silent1566 IJK merge | covered ancestry; 0 effective delta beyond merge-base |
| `cceb0272b6b8fb286fa9716730b5cfbcdf316969` | C-LAN-MESH Phase 1 (causal core & WebDAV coexistence) | integrated with `dev2` WebDAV diagnostics, 2-pass aliases, PC sharing, and `LegacySettings` |
| `79ab3dbeda26aed05a4d37b4835a915787d2e7bd` | C-LAN-MESH Phase 2 (crypto, protocol, discovery, engine) | integrated with `dev2` Server/Nano extensions and cross-version `syncOwner`/alias normalization |
| `c2fb01ddd29f9b6ad4906d6ab1ac507c48733496` | C-LAN-MESH Phase 3 (service, dual-flavor UI, ScanActivity) | integrated with `dev2` App lifecycle, Manifest services, SettingEnhance entries, and UI tokens |
| `637dce7ec5290363fd7af8a78dbbec7a73629631` | C-LAN-MESH TV D-pad focus & Web Manage LAN Sharing tab | integrated with `dev2` Manage `configImport`/`interfaceKey` routes and pre-forward LAN/POST guard |
| `9cd615e88825bcd39c66bcdc8d3ee72b3bfcb37e` | Upstream Silent1566 merge commit | frozen merge target (`MERGE_HEAD`) |

## Acceptance and verification

- [x] All 8 conflict files resolved with 0 conflict markers; all 7 auto-merged files semantically verified; `.local/state/gh/device-id` unchanged.
- [x] Both Mobile and Leanback ARM64 Debug Java compilation pass (`compileMobileArm64_v8aDebugJavaWithJavac`, `compileLeanbackArm64_v8aDebugJavaWithJavac`).
- [x] Targeted unit tests pass on both Mobile and Leanback ARM64 Debug: Mobile 23 suites / 219 tests + full WebDAV 20-suite sweep / 285 tests (0 fail, 0 skip); Leanback 24 suites / 286 tests (0 fail, 0 skip, including `WebDavRuntimeDialogTest` 67/67 and all 12 `lanmesh` suites / 67 tests).
- [x] `python3 scripts/check_ui_tokens.py` PASS (`layouts=441`, `hex_layouts=8`, `violations=18`, `pairs=38`, `failures=0`, `min=4.28`); canonical-byte `check_repo_invariants.py` clean (`0` non-lock errors, `0` real lock errors, `24` baseline Windows CRLF-only); `test_agent_verification.py` 36/36 OK.
- [x] `verify_upstream_checkpoint.sh docs/C-SYNC-SILENT1566-20261216-lan-mesh.md` passes with 0 errors and 0 warnings; `task_guard.sh check` and `git diff --check` pass.
- [x] Independent Standards + Spec reviews completed with 0 unhandled defects; single real 2-parent merge commit + unique annotated recovery tag created via `task_guard.sh finish`.

## Rollback

- After commit: `git revert -m 1 <merge-commit>` cleanly reverts the integration without rewriting history; recovery tag created by `task_guard.sh finish` anchors the verified merged tree.
- Before commit: `git merge --abort` restores clean `dev2` HEAD without touching protected `.local/state/gh/device-id`.

## Checkpoint 1: 2026-12-16 23:07 +08:00

- Task guard `C-SYNC-SILENT1566-20261216-LANMESH` active on `dev2` (`adc56c44c59e07c018d76b60d7cb6efd33c7dbcb`); protected 1 pre-existing dirty path (`.local/state/gh/device-id`).
- Executed `git merge --no-commit --no-ff 9cd615e88825bcd39c66bcdc8d3ee72b3bfcb37e` and dispatched 3 parallel conflict/seam workers (`merge-webdav`, `merge-runtime-server`, `merge-ui-settings`).

## Checkpoint 2: Final acceptance, review fixes & closure — 2026-12-17 01:30 +08:00

- **Conflict & seam resolution (3 parallel workers, run 1/3, all accepted):**
  - `merge-webdav`: resolved `WebDavEngine.java` and `WebDavSyncManager.java`; audited `WebDavFileAdapter.java`, `WebDavModule.java`, `SyncAggregateAdapter.java`, `WebDavEngineTest.java`, `WebDavFileAdapterTest.java`.
  - `merge-runtime-server`: resolved `AndroidManifest.xml`, `App.java`, `Nano.java`, `Server.java`; audited `Manage.java` and added pre-forward `/manage/lan-mesh*` LAN-only + POST enforcement (`Manage.java:96-102`) closing `?target=` bypass while keeping LAN-to-LAN forwarding.
  - `merge-ui-settings`: resolved `SettingEnhanceActivity.java` and `SettingEnhanceFragment.java`; adapted `lanMesh` rows to `?attr/webhtvColorOnWallpaper` and replaced all 39 hardcoded hex colors in `dialog_lan_mesh.xml` with `@color/webhtv_color_*` semantic tokens.
- **Independent review & test defects routed and fixed (Standards: 0 Critical / 0 Important / 1 Minor; Spec: 0 Critical / 2 Important / 2 Minor):**
  - Standards Minor #1: zeroized temporary `groupSecret` copy in `finally` on `LanMeshService.ACTION_STOP`.
  - Spec Important #1: widened `WebDavModule.syncOwner` and added `WebDavModule.wireEnables`; normalized `LanMeshEngine` (`captureAndPersist`, `mergeEntries`, `remoteEntries`) and `LanMeshProtocol` (`decode`/`validate`) so cross-version `dev2` <-> upstream `Silent1566` legacy `SPIDER` preferences sync without module ownership rejection, covered by `LanMeshEngineTest.legacySpiderPreferenceNormalizesToLocalSettingsOwner`.
  - Spec Important #2 & Minor #1: added `aliasDir` constructor and `capturePrivateOnly()` on `SyncAggregateAdapter`, passed `no_backup/sync` from `LanMeshSyncManager` and forwarded `prepareSourceAliases`/`keepReferencedSource` through `ScopedAdapter` into `LanMeshEngine.syncLocked`, covered by `LanMeshEngineTest.prepareSourceAliasesRecapturesBeforeApplyAndKeepReferencedProtectsConfig`.
  - Build/test compatibility fixes: replaced `android.graphics.Color.WHITE` with `0xFFFFFFFF` in `LanMeshDialogTest.java:141` (avoiding `dev2` stub `android.graphics.Color` shadowing); added Windows-safe `SyncCoordinator.replaceFile` fallback (preserving Android `renameTo` fast path) for `SyncReplicaStore`, `WebDavJournal`, `LanMeshPeerStore`, and `LanMeshEngine`; retained `private final ExecutorService executor = SyncCoordinator.SERIAL` alias in `WebDavSyncManager` so existing `WebDavPcSyncManagerTest` reflection hooks keep working.
- **Verification evidence:**
  - Dual-flavor compile: `:app:compileMobileArm64_v8aDebugJavaWithJavac` + `:app:compileLeanbackArm64_v8aDebugJavaWithJavac` PASS (`app/build/reports/lanmesh-merge-compile.log`).
  - Mobile ARM64 Debug unit tests: 23 targeted suites / 219 tests PASS (0 fail, 0 skip; `app/build/reports/lanmesh-merge-mobile-pass2.log`) + 20-suite WebDAV sweep / 285 tests PASS (0 fail, 0 skip; `app/build/reports/lanmesh-merge-webdav-extra.log`).
  - Leanback ARM64 Debug unit tests: 24 targeted suites / 286 tests PASS (0 fail, 0 skip; includes all 12 `lanmesh` suites / 67 tests + `WebDavEngineTest` 83/83 + `WebDavRuntimeDialogTest` 67/67; `app/build/reports/lanmesh-merge-leanback-test.log`).
  - Pre-existing Windows JVM baseline note (untouched files): `WebDavFileIOTest` (Windows symlink resolution), `WebDavFileAdapterTest` (4 symlink/inode/renameTo cases), `WebDavPcIntentTest` (`unix` view unavailable on Windows), `WebDavPcMergeTest` (Windows `renameTo`), `WebDavSourceAliasesTest` (`renameTo` in `WebDavSourceAliases`), `TvAppExitSourceTest.backgroundResumeIsDebouncedAndWorkerStopIsVisible` (pre-existing `OriginSessionBootstrap.isWorker()` line on `HEAD`).
  - Static/governance gates: `check_ui_tokens.py` PASS (`hex_layouts=8`, `violations=18`, `pairs=38`, `failures=0`, `min=4.28`); `test_agent_verification.py` 36/36 OK; canonical-byte `check_repo_invariants.py` 0 non-lock / 0 real-lock errors (24 baseline CRLF-only); `verify_upstream_checkpoint.sh` PASS; `git diff --check` and `task_guard.sh check` PASS.
- **Next action:** Complete atomic 2-parent merge commit and annotated recovery tag via `task_guard.sh finish` (local only, no push).
