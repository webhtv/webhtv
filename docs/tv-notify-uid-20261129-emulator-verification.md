# Notification UID regression — emulator 5556 verification

## Result and scope

- Task: tv-notify-5556-20261129; lane: quick-fix; run count: 1.
- User request: verify the available scenarios on emulator-5556.
- Scoped acceptance passed: three real-device notification tests and three cold starts. No production code, player, dependency or native-binary source was changed in this verification unit.
- Allowed tracked paths: this record and app/src/androidTest/java/com/fongmi/android/tv/utils/NotifyDeviceTest.java.
- Verified production fix: aede1304107fe42fc6cc43276d908332c798fd05 on dev3.
- Excluded: TCL ak30a5 firmware-specific behavior, the original app.orchard.tv UID assignment, playback/native-lifecycle correctness and the complete existing androidTest suite.

## Baseline and preservation

- Device: emulator-5556, SM-N9700, Android 9 / API 28; armeabi-v7a supported.
- Existing package: com.silent.android.webhtv; UID 10143; version 5.6.0 / code 560; minSdk 24 / targetSdk 28; DEBUGGABLE.
- Existing APK last update before testing: 2026-11-27 15:30:33.
- Notification baseline: no POST_NOTIFICATION operation entry; default mode allow. The master notification switch was enabled.
- Protected repository work: 276 pre-existing untracked files; no initially dirty tracked files. The guard owns the exact protected-path fingerprints.
- Original APK and shared_prefs/databases/files were backed up before update. Private-data archive size: 11,806,208 bytes. No backup contents are included in this document or chat.
- Both application and test APK were installed with install -r, with matching signing certificates. The application was never uninstalled and its data was never cleared.
- After verification, application UID remained 10143. shared_prefs remained present (20 KiB); databases/files remained present and grew during normal application initialization. This is not a claim that every private data file remained byte-identical.
- Original APK and private-data archive remain available for recovery in the local evidence directory.

## Build and APK provenance

- Application variant: leanbackArmeabi_v7aDebug; matching AndroidJUnitRunner test APK.
- Initial normal Android-test compilation was blocked by an existing unrelated error: OriginIsolationPlaybackTest.java:464 referenced R.id.errorText, which is absent from the TV resource set. That source was not edited.
- The successful retry used a task-local Gradle init script to compile only NotifyDeviceTest.java. The production application build remained unchanged. Compiler evidence: NOTIFY_DEVICE_TEST_SOURCES=NotifyDeviceTest.java.
- Focused application/test APK build passed in 34 seconds. This does not assert that the complete existing androidTest suite compiles.
- Command: :app:assembleLeanbackArmeabi_v7aDebug :app:assembleLeanbackArmeabi_v7aDebugAndroidTest -PchaquopyBuildPython=G:/Python310/python.exe --init-script <evidence-dir>/notify-only.gradle --offline --console=plain --max-workers=2.
- Signing certificate SHA-256 matched for the original APK, built application and test APK: 95e4b2e7043f82a052bebfe1bd44a4a6df3eb383f2d01688144d60e27cff7e4d.
- Built application SHA-256: 80967f8ae910149c44dde50c7f51dd26a5f5592b463317fff96a75d7b3db14c8.
- Built notification test APK SHA-256: aeb4a6e87347833b9a5b48da38ebe9a34a513b94db70fb58834d13b266b5237c.
- The runtime test log confirmed production revision aede1304107fe42fc6cc43276d908332c798fd05.

## Device tests: three state-matched scenario paths passed

1. Legacy context rejection and corrected channel creation: use the real Hook API to change App.getPackageName() to the existing foreign package com.android.settings. The caller UID is 10143; the foreign package UID is 1000. The old NotificationManagerCompat.from(app) call throws a real SecurityException. The initial focused test confirmed the default channel was available after Notify.createChannel(); the review follow-up below strengthens this to an observable metadata update while the source hook stays active.
2. Corrected posting with the source hook active: Notify.show() produces notification 9527 under the real application UID; the hook remains active. The real NotificationManager active-notification list supplies the assertion.
3. Notifications disabled: the actual system notification master switch is off and NotificationManager.areNotificationsEnabled() is false. Notify.createChannel()/Notify.show() do not crash; notification 9527 remains absent throughout a three-second observation; the source hook remains active.

- Allowed cases result: OK (2 tests), instrument-allow.log.
- Disabled case result: OK (1 test), instrument-master-disabled.log.
- The earlier appops-ignore-only attempt was inconclusive: it did not make areNotificationsEnabled() false on this Android 9 image and stopped at the test precondition. The corrected fixture used the actual system notification switch; no production-code change was needed.
- Tests preserve/restore the original Hook and any existing untagged notification 9527, and remove their temporary probe channel.

## Cold starts and visible UI

- Notification master switch disabled: Status ok; HomeActivityCurrent reached; PID 5416; TotalTime 2683 ms / WaitTime 2690 ms.
- Default notification state, first recorded successful start: Status ok; PID 5607; TotalTime 2623 ms / WaitTime 2633 ms; resumed activity and focused window were HomeActivityCurrent.
- Default notification state, second recorded successful start: Status ok; PID 5672; TotalTime 2748 ms / WaitTime 2778 ms; resumed activity and focused window were HomeActivityCurrent.
- The initial implicit LEANBACK_LAUNCHER invocation did not resolve on this image. Successful checks resolved the currently enabled LAUNCHER component before starting it explicitly. An earlier combined status query was inconclusive; completed checks separately retained launch, process, resumed-activity and window-focus evidence.
- The first screenshot captured the initial loading frame. The follow-up capture showed the actual home controls (search, favorites, push, settings, recent watching and recommendations) and PID 5672 was still alive. Evidence: home-settled.png and home-settled.xml.
- No playback or recommendation-content correctness is inferred from these startup checks.

## Restoration and evidence

- Master notification switch restored to enabled; POST_NOTIFICATION restored to its original default mode.
- Temporary com.silent.android.webhtv.test APK removed successfully; temporary device XML files removed.
- The verified TV debug application remains installed on 5556; last update 2026-11-29 11:25:43. No APK was published and no commit/tag was pushed.
- Local evidence/rollback directory: C:/Users/Maple/AppData/Local/Temp/webhtv-notify-5556-20261129.
- Key evidence: before-device.txt, before-app.apk, before-data.tar, apk-provenance.json, build-notify-only.log, instrument-allow.log, instrument-master-disabled.log, disabled-live-logcat.txt, cold-notifications-disabled.log, cold-default-1.log, cold-default-2.log, their retained state logs, notification-settings-restored.xml, restored-appop.txt, device-after.txt, device-summary.json, home-settled.png and home-settled.xml.
- Initial lead acceptance covered the focused, state-matched device outcomes and cold starts. A subsequent PR review identified test-discovery/API compatibility issues and a channel-observability gap; all were routed to the bounded test-only repair below. The production notification diff remained unchanged.

## PR review and test-portability follow-up

- Read-only PR review run 1 found three new harness issues: conflicting state precondition assertions in an ordinary class run; unguarded API-26 channel operations on API 24–25; and a pre-existing-channel check that did not prove the fixed channel call executed.
- Repair run 1 edited only NotifyDeviceTest.java. Production Notify.java and other tests were not changed.
- Added class-level SdkSuppress(minSdkVersion = 26) for all channel-dependent fixtures/tests. API 24–25 exclusion is source-gated and compiled; no lower-API device execution is claimed.
- State-inapplicable scenarios now use explicit JUnit assumeTrue/assumeFalse guards. Assumption skips are not counted as executed scenario passes.
- The channel case saves original metadata, sets and reads back a unique temporary channel-name marker using the real manager, calls Notify.createChannel() under the foreign Hook, and requires the name to become TV. A missing call or swallowed rejection leaves the marker and fails. Teardown restores the original metadata; no pre-existing default channel is deleted.
- Focused repair APK build passed in 4m 58s, exit 0; compiler source list was NotifyDeviceTest.java only. Repaired test APK SHA-256: 3b243b32763ef91773cd1c8de16e909250e84a5d5c70aa117d18f10fb9fb9430, independently checked by Lead before installation.
- Parent ran the entire class, without method filters, in both platform notification states on 5556:
  - Notifications enabled: two executed tests passed, one state-inapplicable test assumption-skipped; zero failures.
  - Notifications disabled: one executed test passed, two state-inapplicable tests assumption-skipped; zero failures.
- Across those two runs, all three scenario paths executed successfully, including the channel-marker assertion. Original master-switch/app-op state and visible channel names were restored (enabled / default; TV and Advanced labels unchanged); the temporary test APK was removed.
- Evidence: C:/Users/Maple/AppData/Local/Temp/webhtv-notify-portability-20261129/{build-notify-only-repair-run1.log,build-summary.json,unfiltered-enabled.log,unfiltered-disabled.log,device-matrix-summary.json,before-state.json,restored-state.json,matrix-live-logcat.txt}.
- Final read-only PR review run 2/3 accepted the repair: all three original findings resolved; no new critical, important or minor blocker. Lead independently checked the diff, repaired APK hash, native pass/skip matrix and restoration evidence.

## Recovery anchor

- Objective/acceptance: scoped 5556 notification UID, allowed/disabled notifications and cold-start verification; passed as recorded above.
- Current files: NotifyDeviceTest.java and this record only. Production fix remains aede1304107fe42fc6cc43276d908332c798fd05.
- Completed evidence: initial focused build/device scenarios/cold starts/UI/restoration; PR-review harness repair; rebuilt test APK; unfiltered enabled/disabled class matrix with explicit pass/skip counts and channel metadata restoration.
- Unverified production edits: none. Remaining coverage limits: original TCL firmware/device and broader player/full-suite behavior.
- Recovery: original APK/private-data archive; local closure uses task_guard finish and the annotated tag prefix recovery/tv-notify-5556-20261129/.
- Next action: only if additional runtime coverage is requested, reproduce the original scenario on the TCL television. The guarded repair closure and Chinese dev3-to-beta PR delivery are recorded by the integration task and local recovery tags.
