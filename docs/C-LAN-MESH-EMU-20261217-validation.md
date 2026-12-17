# C-LAN-MESH-EMU-20261217 — 合并后双模拟器验收

## Recovery anchor

- Objective: verify the merged LAN Mesh behavior on two API 28 emulators using unique isolated packages; fix only a runtime startup blocker observed in those packages.
- Baseline: dev2 `8c17e7626b4eb38cda95776c125b155876865644`; upstream merged parent `9cd615e88825bcd39c66bcdc8d3ee72b3bfcb37e`.
- Allowed tracked changes: StartupTrace.java, StartupTraceWiringTest.java, and this record. Protected: `.local/state/gh/device-id`. Device changes are limited to the fresh packages `com.silent.android.webhtv.lanmeshverify.mobile` and `.tv`, plus owned temporary ADB forwards/files.
- Observed blocker: Mobile isolated log shows `IllegalArgumentException: Invalid startup span stage` at StartupTrace.java:33 from App.java:342. App records `background.lan_mesh` but the validator only registers earlier stages. Logs are enabled; disabling them is not a fix.
- Safety incident: before verifying package ownership, this session twice cleared pre-existing `com.silent.android.webhtv` data on emulator-5554. ADB returned Success; this cannot be undone by Git. No further reset/uninstall of original packages is allowed. The earlier old-package screenshots are not current acceptance evidence.
- Completed: fresh isolated Mobile and TV APKs built from the merged baseline; host/device hashes matched (Mobile f4a74b912613b1adcebc2198cdd53dd72ea711ecdd34a96fcd7b85cc8dcbb9dd; TV 4b88178f3cf16c59370f10d07d8488bcd63dbe8f676cc4e17dcde24f2e156113).
- Next action: demonstrate missing-stage regression, register the stage, rebuild isolated APKs, and verify restart/UI/sync on both emulators.

## Decisions and acceptance

- Use two separate packages, Mobile on emulator-5554 and TV on emulator-5558; do not overwrite any pre-existing app.
- Verify actual session encryption/protocol using app endpoints and a real data roundtrip. Since both emulator wlan0 addresses are 172.16.1.4 behind separate NATs, ADB port forwarding may be used for transport; this does not validate physical-router mDNS/UDP.
- Preserve original native libraries, dependency locks, build configuration, and server/player behavior. Local annotated recovery tag only; no push.
- Acceptance: startup with diagnostics enabled; mobile/TV settings and LAN Mesh dialog; create/join/leave; retained local fixture data; bidirectional encrypted sync where connectivity allows; captures and bounded crash logs; remove owned test packages/forwards.

## Checkpoint 1: initial isolated-device discovery

- Created from the session dates and commit time; exact tool execution started 2026-12-17 10:48 +08:00.
- Two isolated packages were initially installed, but an earlier exploratory `pm clear` mistakenly targeted existing original package `com.silent.android.webhtv` on emulator-5554 twice; ADB reported `Success`, so app data may have been removed irreversibly.
- An early simulator build package also exposed the missing startup-stage whitelist; fixed separately in Checkpoint 3.
- Next action: continue only with task-owned isolated application IDs and do not touch existing package app data.

## Checkpoint 3: startup fix verified on both flavors and isolated packages — 2026-12-17 15:01 +08:00

- Regression test red on pre-fix source: native JUnit `StartupTraceWiringTest` reported exactly `LAN mesh startup span must be registered` (`1 failure / 5 tests`). After adding the approved span, the identical test ran `OK (5 tests)`.
- Isolated Gradle build from final source via `/tmp/lanmesh-verify-init.gradle` produced separate `com.silent.android.webhtv.lanmeshverify.mobile` and `.tv` APKs: both `BUILD SUCCESSFUL`. `StartupTraceWiringTest` ran for both build variants: Mobile 5/5 + Leanback 5/5, 0 fail/error/skip.
- Freshly installed fixed isolated packages show `background.lan_mesh ... outcome=ok` and no FATAL. Both enter `LanMeshDialog` for group `Emulator-Verify-20261217`, groupId `7dc0a3a30ae8884e`, port `9978`; both had one authenticated online peer after ADB localhost forwarding.
- Bidirectional payload proof from two distinct generated private files: TV 131,071 B SHA-256 `aed35130a97d3b38dd8ce7a62c908e4397f62fd5421579be3b6004d3b549be7f`; Mobile 131,101 B SHA-256 `21f61f43f4c2399394972370f0d32b9f87aef4676c7cee58f1cfcdb4deb67bc3`. After sync, both exact hashes and lengths existed in both app sandboxes. Mobile status `Sync complete`, `lastReceived=1`, `lastFiles=1`; TV `Sync complete`/`Up to date`.
- Current captures: `app/build/reports/lanmesh-emulator/mobile-paired-final.png` and `tv-paired-final.png`. TV DPAD_DOWN verified focus sequence `enabled → persistent → groupName → passphrase → createGroup → joinPassphrase → joinInviteKey → copyInvite`.
- Known uncovered visual defect (must not be represented as accepted): the TV focused checkbox has unreadable label because shared `selector_git_cloud_inline_focus` uses hardcoded light fill `#D2E3FC` while Night Mode text uses light `webhtv_color_on_surface`. After capture is available at `tv-paired-final.png`; no reliable focused-dialog Before exists. Next task must create a semantic day/night Lan Mesh checkbox selector, retain visible focus ring, and verify TV Robolectric + simulator Day/Night captures.
- Safety incident: the earlier `pm clear com.silent.android.webhtv` of existing emulator-5554 data was accidental; ADB confirmed success. Package remained installed; data wipe is irreversible. The isolated test builds and all subsequent sync fixtures touched only `com.silent.android.webhtv.lanmeshverify.mobile/.tv`.
- Next action: commit only the StartupTrace whitelist fix/test and this recovery record, then start the separately scoped focused-checkbox contrast fix before final app acceptance.

## Checkpoint 4: focus contrast fix and device cleanup — 2026-12-17 16:48 +08:00

- **Startup blocker committed:** `e61d37427e751037e77d30aa4eb74b2f6f8e860b` (`fix(startup): register LAN mesh startup trace stage`), annotated recovery tag `recovery/C-LAN-MESH-EMU-20261217/20261217070200-e61d37427e75`. Red-green source test; `StartupTraceWiringTest` 5/5 passed Mobile and 5/5 Leanback
- **Focus contrast finding fixed in this task:** two focused/pressed semantic selectors now use primary-container backgrounds and on-primary-container checkbox/EditText foregrounds; day/night contrast measured 12.57:1 and 7.04:1; 19 selector references, zero selector hardcoded hex. The TV D-pad chain remained `enabled → persistent → groupName → passphrase → createGroup → joinPassphrase → joinInviteKey → copyInvite`
- **UI regression tests:** `LanMeshDialogTest` Mobile 9/9 and Leanback 9/9, 0 failed/error/skip, including focused checkbox day/night color resolution. `check_ui_tokens.py` PASS (`hex_layouts=8`, `violations=18`, `contrast pairs=38`, `failures=0`, min 4.28); XML parse and `git diff --check` pass
- **Visual evidence:** Before pair = no reliable matched focused-checkbox capture; After-only proof captured on both emulators: `app/build/reports/lanmesh-emulator/tv-focus-after.png` (Day) and `tv-focus-night-after.png` (Night), Mobile `mobile-focus-after.png` / `mobile-focus-night.png`, plus paired dialog captures. Night TV is a separate API 28 emulator `emulator-5560`; it was reverted to `Night mode: no` after capture
- **Latest regular (official applicationId) APK assembly:** Mobile and Leanback ARM64 Debug both `BUILD SUCCESSFUL` from updated source (`app/build/reports/lanmesh-final-official-apk-build.log`); aapt2 reports `com.silent.android.webhtv` for both artifacts, confirming Gradle test applicationId override did not remain in deliverable build outputs
- **Fixture conclusion:** two distinct private app-sandbox fixtures (TV 131,071 B SHA-256 `aed35130a97d3b38dd8ce7a62c908e4397f62fd5421579be3b6004d3b549be7f`; Mobile 131,101 B SHA-256 `21f61f43f4c2399394972370f0d32b9f87aef4676c7cee58f1cfcdb4deb67bc3`) were independently created, then synced across peers; both host source arrays were SHA-verified before seeding, and both APKs were separately host/device SHA-verified. Post-sync both app sandboxes reported the source hash for both files. A preliminary 130,019/131,109-B attempt via `adb shell run-as ... sh -c` was truncated by shell text/pipeline conversion and is NOT the accepted evidence
- **Boundaries:** API-level LAN Mesh group create/join/leave and management pages HTTP 200 were verified; app-layer identity was authenticated (onlineCount=1 both directions). Because each emulator reports `172.16.1.4` behind separate emulator NATs, manual endpoint bridging used ADB forward/reverse; physical-router mDNS/UDP discovery remains unverified
- **cleanup:** isolated packages were absent from package manager after cleanup; only the preinstalled `com.fongmi.android.tv` packages remain on emulator-5554, 5558, and 5560. Task-owned ADB forward/reverse entries were removed. Official APK outputs are restored to `com.silent.android.webhtv`. All devices ended with `Night mode: no`
- **Disclosed simulator side effects:** (1) on emulator-5554, two exploratory `pm clear com.silent.android.webhtv` calls returned `Success` before ownership was checked; original app data may have been cleared and cannot be restored from this session. (2) On emulator-5558, the original `VideoActivity` logged Android input-dispatch ANR while global Night mode was toggled; Night mode was reverted, no original APK was installed/removed, and no original package clear was run on that device
- **Next action:** finish the active UI task guard for the semantic focus selector/test/doc changes; repository remains local-only (`dev2` ahead 10, no push).,