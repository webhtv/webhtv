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

## Device tests: 3/3 passed

1. Legacy context rejection and corrected channel creation: use the real Hook API to change App.getPackageName() to the existing foreign package com.android.settings. The caller UID is 10143; the foreign package UID is 1000. The old NotificationManagerCompat.from(app) call throws a real SecurityException. Notify.createChannel() succeeds for the real application's default channel and leaves the source hook active.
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
- Lead review: the final device-test addition was read, production tracked diff was empty, the three scoped test outcomes and three launch outcomes were checked, and the settled screenshot was inspected. No unresolved defect was found in the notification verification boundary. The unrelated full-suite compilation limitation remains explicitly excluded.

## Recovery anchor

- Objective/acceptance: scoped 5556 notification UID, allowed/disabled notifications and cold-start verification; passed as recorded above.
- Current files: NotifyDeviceTest.java and this record only. Production fix remains aede1304107fe42fc6cc43276d908332c798fd05.
- Completed evidence: focused build, matching certificates, preserving APK update, 3/3 real-device notification tests, three cold starts, settled home UI and restoration/cleanup.
- Unverified production edits: none. Remaining coverage limits: original TCL firmware/device and broader player/full-suite behavior.
- Recovery: original APK/private-data archive; local closure uses task_guard finish and the annotated tag prefix recovery/tv-notify-5556-20261129/.
- Next action: only if further device coverage is requested, reproduce the original scenario on the TCL television using a build containing the verified production fix.
