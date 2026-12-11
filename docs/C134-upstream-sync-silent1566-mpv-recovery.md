# C134 — Silent1566 sync: MPV recovery and Vulkan native review

## Recovery anchor
- Objective: merge the frozen five-commit Silent1566 wave into dev2, preserve local safeguards, and record source/native/App acceptance with reversible local closure.
- Status: **Lead acceptance complete; local C134 merge commit and recovery tag created; documentation-only closeout active; no push**. Both independent review axes found no outstanding defect.
- Frozen first-parent baseline **5743a6d95047adb8323177f4c577c55a2ba3cd1e**; second-parent target **b0d836de0fca05f4cc9edc56e6f73a627f9027c8**; merge-base **f50734b37cfc749c61344d695d1b97c7726d7412**; exact 5 source commits, 32 upstream paths and 8 integrated content conflicts.
- Accepted narrow three-way merge adaptation; probe source/assets unchanged, no MPV dependency/lock upgrade. This is not Vulkan playback or performance certification.
- Verified: native host test 49/49 and JVM capability test 14/14; merged App tests 111 pass/1 existing skip; Mobile ARM64 + Leanback ARM64 Java compilation; Mobile ARM64 + Leanback ARMv7 APK builds; both packaged probe hashes match exact NDK stripping and both APKs pass 16 KB alignment; locked native-asset gate passes. API33+ Vulkan/Surface/AHB/DV/FEL playback is not verified.
- Exactly one next action: task-guard commit and local recovery tag; never push.

## Authority, boundary and frozen state

User request: merge https://github.com/webhtv/webhtv/tree/Silent1566 latest into current dev2, no execution approval prompts and no push. The target is frozen; no later commit is silently included. Approval covers the merge, not native upgrades/broad rebuilds/new product decisions. C134 task guard is active under Lead.

Reviewer start: **2026-12-03 10:51:27 CST UTC+08:00**, branch dev2/HEAD baseline. Original worktree clean per Lead; the assessment-index edit observed at entry was Lead-owned/protected. Reviewer reads app/, scripts/, third_party/, docs/, canonical skill, frozen Git and primary sources; tracked writes **only this file**, ignored outputs **only build/C134-native/**. No code/binary/lock/guard/Git-index changes, adb device mutation, install, commit/tag or push by reviewer. Attempts: at most 3 total, accumulating; current run 1/3; tracked files edited: at most 1 total, accumulating; read/search/test commands unlimited inside boundary. Planned 25-minute review shortened after decisive checks; no broad native rebuild.

Canonical Skill and integration-workflow/evidence-and-research/webhtv-player-gates references fully read. Scope is **32 incoming files + this document =33 unique paths**, computed merge-base→target, not baseline→target two-tree replacement (which includes unrelated downstream deletions).

## Complete five-commit ledger

Exact enumeration: git log --reverse --format='%H %s' 5743a6d95047adb8323177f4c577c55a2ba3cd1e..b0d836de0fca05f4cc9edc56e6f73a627f9027c8.

| # | Full upstream commit | Exact parent | Purpose / disposition |
|---|---|---|---|
|1|f4bbd450eb06e9b3d960b3d6ce4b0ee32d55a64f|f50734b37cfc749c61344d695d1b97c7726d7412|Runtime Vulkan candidate/probe, two ARM assets and explicit-path recovery. **Adopt with App-call-site adaptation**; unchanged native probe, strict DV1.3 retained.|
|2|d0c0efc33fa3b3c8f92370f9208a380c1ce43c33|f4bbd450eb06e9b3d960b3d6ce4b0ee32d55a64f|API28 emulator evidence. **Adopt documentary evidence**, historical rather than dev2 runtime verification.|
|3|89fbfe44d4bb811ee8029cc6161cbfa544b67539|d0c0efc33fa3b3c8f92370f9208a380c1ce43c33|Preset comparison/fallback diagnosis. **Adopt documentary evidence**, no default quality/performance upgrade inferred.|
|4|d2cf81afda92dba675890e7c636735c59268dfda|89fbfe44d4bb811ee8029cc6161cbfa544b67539|Separate builtins, finite native fallback, once-per-item initial no-video software recovery/UI/tests. **Adopt with local lifecycle/ownership adaptation**.|
|5|b0d836de0fca05f4cc9edc56e6f73a627f9027c8|d2cf81afda92dba675890e7c636735c59268dfda|Actual decode label/controls in both products. **Adopt with existing controls adaptation**; unknown observation must not fabricate actual mode.|

All five commits, including the documentation commits, are accounted for. Full final docs/P13-mpv-vulkan-capabilities.md:1–151 was read via git show target, including initial gate, emulator results, invalid-sample exclusions, follow-up recovery correction and final review. No extra upstream head/repository history reopened.

### Exact 32-path incoming manifest

Command: git diff --name-only f50734b37cfc749c61344d695d1b97c7726d7412 b0d836de0fca05f4cc9edc56e6f73a627f9027c8.

~~~text
app/src/arm64_v8a/jniLibs/arm64-v8a/libmpv_vulkan_probe.so
app/src/armeabi_v7a/jniLibs/armeabi-v7a/libmpv_vulkan_probe.so
app/src/leanback/java/com/fongmi/android/tv/ui/activity/VideoActivity.java
app/src/main/cpp/mpv_vulkan_probe.cpp
app/src/main/cpp/tests/mpv_vulkan_probe_test.cpp
app/src/main/java/androidx/media3/mpvplayer/MpvPlayer.java
app/src/main/java/androidx/media3/mpvplayer/MpvVideoOutputRecoveryPolicy.java
app/src/main/java/com/fongmi/android/tv/player/PlayerManager.java
app/src/main/java/com/fongmi/android/tv/player/engine/MpvPlayerEngine.java
app/src/main/java/com/fongmi/android/tv/player/mpv/MpvConfigStore.java
app/src/main/java/com/fongmi/android/tv/player/mpv/MpvSoftwareFallbackPolicy.java
app/src/main/java/com/fongmi/android/tv/player/mpv/MpvVulkanFallbackPolicy.java
app/src/main/java/com/fongmi/android/tv/ui/adapter/MpvConfigProfileAdapter.java
app/src/main/java/com/fongmi/android/tv/ui/dialog/MpvConfigDialog.java
app/src/main/java/com/fongmi/android/tv/ui/dialog/PlaybackPerformanceDialog.java
app/src/main/java/is/xyz/mpv/MPVLib.java
app/src/main/java/is/xyz/mpv/VulkanCapabilities.java
app/src/main/res/layout/adapter_mpv_config_profile.xml
app/src/main/res/values-zh-rCN/strings.xml
app/src/main/res/values-zh-rTW/strings.xml
app/src/main/res/values/strings.xml
app/src/mobile/java/com/fongmi/android/tv/ui/activity/VideoActivity.java
app/src/test/java/androidx/media3/mpvplayer/MpvVideoOutputRecoveryPolicyTest.java
app/src/test/java/com/fongmi/android/tv/player/engine/MpvHardwareDecodePolicyTest.java
app/src/test/java/com/fongmi/android/tv/player/mpv/MpvBuiltinProfileTest.java
app/src/test/java/com/fongmi/android/tv/player/mpv/MpvConfigStoreTest.java
app/src/test/java/com/fongmi/android/tv/player/mpv/MpvSoftwareFallbackPolicyTest.java
app/src/test/java/com/fongmi/android/tv/player/mpv/MpvVulkanFallbackPolicyTest.java
app/src/test/java/is/xyz/mpv/VulkanCapabilitiesTest.java
docs/P13-mpv-vulkan-capabilities.md
docs/upstream-player-dependency-merge-assessment-2026-08-20.md
scripts/build_mpv_vulkan_probe.py
~~~

## Decision-shaped source / native compatibility review

**Question:** can the explicit ordinary Vulkan candidate be adopted without replacing native dependencies, breaking old Android/failure isolation, or losing dev2 safeguards? Hypothesis: standalone unchanged probe plus adapted App callers is safe to integrate. Counter-hypothesis: unexplained asset/API/dependency, capability overclaim or local-contract loss blocks unchanged adoption. Exact frozen sources/tests/ELF/small rebuild answer this; actual driver/Surface behavior needs a device and is not inferred.

### Source and call/data flow (incoming citations at frozen target)

- VulkanCapabilities.java:32–47: API < 33 returns **before** nested library holder initialization; API 33+ synchronized cached load catches load/JNI failure and closes the result. :50–67 rejects malformed tuple/failure reason/unknown flags/version variant or major-minor mismatch; HARD additionally needs import. Cache is per-process, not a live GPU-change detector.
- mpv_vulkan_probe.cpp:119–145: only system libvulkan.so dynamically opened RTLD_LOCAL|RTLD_NOW; absent loader/proc/version/error fails closed. No MPV/FFmpeg/libplacebo/Exo/libplayer linked or loaded by probe.
- :46–87,147–170: enumeration bounded to 512 extensions, 32 devices, 64 queues, and 3 incomplete-enumeration retries; scoped allocations/library/instance release; cleanup preflighted, instance destroyed before dlclose. No Surface/swapchain/logical device/AHB or worker thread created.
- :172–218: required WSI/device entry points; exactly one integrated/discrete hardware GPU, CPU ignored, ambiguous GPUs fail closed; all versions/features/extensions queried from same selected GPU, never unioned. Loader and device core versions must be equal and within Vulkan 1.2–1.3. Deliberately conservative false negatives, not an mpv negotiation cap.
- :219–267: ordinary candidate requires hostQueryReset, timelineSemaphore, graphics+compute queues, and swapchain; MediaCodec additionally requires samplerYCbCr, AHB, foreign-queue, and import entry points. Real Surface presentation support/formats/buffer properties still require mpv initialization; candidate is not reliability certification.
- :273–284: sole JNI export returns int[4]; no existing JNI/libplayer contract changed. Native/Java allocation failure closes results. **Java catch cannot contain fatal vendor-native crashes or hung driver calls**; independence is dependency/context isolation, not a process crash sandbox.
- MPVLib.java:150–157 ordinary query/availability; MpvPlayerEngine.java:1055–1067 only explicitly requested non-Surface Vulkan uses new probe when existing strict 1.3 path does not qualify; HARD needs import. FEL remains strict 1.3. Existing capable1.3 path unchanged, not newly certified.
- MpvVulkanFallbackPolicy.java:7–12 bounds ordinary fallback/excludes FEL. Later initial-no-video recovery in P13:126–140 is not arbitrary continuous-texture-freeze detection; final integration requires Lead review.
- scripts/build_mpv_vulkan_probe.py:34–63,120–135 pins NDK 29/API 24, no C++ runtime, explicit SONAME/page flag/two ABIs. Default OUTPUT/--install exceed review boundary, so frozen module imported with OUTPUT redirected and install=False.
- Packaging: per-flavor prebuilt jniLibs, not CMake graph rebuild. Local app/build.gradle:35,72–78 NDK29/matching ABI flavors; app/src/main/cpp/CMakeLists.txt:5–50 is separate Exo renderer, not probe.

### Local baseline safeguards for merge adaptation

Base→local numstat: MpvPlayer +422/−99, PlayerManager +1806/−108, engine +61/−11, MPVLib +26/−8; whole-file incoming selection is unsafe.

- Local MpvPlayerEngine.java:70–88,428–471,1069–1189: LUT eligibility, zero-copy block affecting Surface/GPU hwdec, mediacodec-copy override/configuredHwdec and software-fallback tuning primed for native HARD→SOFT; retain when adding probe/removing hard-only fallback prohibition.
- Local MPVLib.java:238–289: init failure recovery, contextCreationAttempted rollback, refusal to create over a timed-out previous shutdown. Incoming helper insertion must preserve these guards.
- Retain local timeline live/VOD/seek-buffering/video-aspect adapters and larger PlayerManager/MpvPlayer session/seek/transport/watchdog/lease evolution. Lead reviews merged semantic hunks.
- Preserve P13 builtin legacy ID default/custom snapshots, OpenGL fast/subtitle baseline, explicit Vulkan selection and once-per-item ownership (P13:93–151); no automatic DV 1.2 or unproven quality/performance default change.

## Research evidence grades / revision / access

A=spec/exact source/reproducible check; B=maintainer/mature project reasoning; C=field report; E=unsupported, excluded. **Applicable P13 research fully read and reused, not reopened**. Historical full-source reads are attributed to P13; unchanged lock identities rechecked. Current access: 2026-12-03, original P13 reads2026-12-02.

| Class / grade | Source / revision / access | Claim, WebHTV applicability, caveat, and decision impact |
|---|---|---|
|Exact source/tests — A|webhtv/webhtv Silent1566 b0d836de0fca05f4cc9edc56e6f73a627f9027c8; citations above; git show, accessed 2026-12-03|Bounded dispatch/Java closure/build recipe/followups; 49 host cases, not driver behavior. Supports unchanged probe/adapted callers.|
|Dependent source — A, **reuse**|FongMi/libplacebo b694a21bf2dc176c1e98b8a13c6421a0de5f3da5 src/vulkan/context.c:339–373,1106–1109,1220–1282,1624–1636; P13:20|1.2 floor, hostQueryReset, timelineSemaphore, and real WSI; unchanged lock. Old systems remain OpenGL, candidate wording mandatory.|
|MPV source — A, **reuse**|FongMi/mpv cca559b41ceb0bb7731cf6ef2e1f33276cd30c42 video/out/vulkan/context.c:122–134,421–474; utils.c:10–24; P13:21–22|No exposed max_api_version option; AHB/foreign/YCbCr/directsync2 constraints remain. Probe is not mpv cap; preserve direct→stable/backend/DV protection.|
|Framework — A, **reuse**|FongMi/mpv-android @ 99a60ad2141d5ace94453590903c2c6b9a0a2443; P13:23/frozen lock|Unchanged graph; no reason to replace/rebuild MPV/libplayer/Exo.|
|Official Android — A, **reuse**|https://developer.android.com/games/develop/vulkan/native-engine-support ; P13:19, prior full read2026-12-02|OS/loader/device limits, API 29–32 max 1.1; version ≠ reliability; keep API < 33 closed. Fresh proxy fetch failed; not claimed as a new raw read.|
|Official Vulkan — A, access caveat|https://docs.vulkan.org/refpages/latest/refpages/source/vkGetPhysicalDeviceFeatures2.html and VkPhysicalDeviceFeatures2.html ; latest dynamic revision; cloud Markdown read 2026-12-03|Features queried on physical device through pNext; query ≠ device creation. Actual extracted page text read; dynamic/no immutable revision, validity sections may be omitted by extraction. Not driver certification.|
|Official Android paging — A, access caveat|https://developer.android.com/guide/practices/page-sizes ; last updated 2026-11-30 UTC, all 34,690 extracted characters read across pages starting at 0 and 24,000 on 2026-12-03|NDK 28+ 16 KB default, ELF LOAD/RELRO, and separate APK ZIP alignment. ELF/RELRO checked now; final APK zipalign remains a Lead gate. No WebHTV performance claim.|
|Mature related code — B/A, **reuse**|https://android.googlesource.com/platform/external/skia/+/1a0368a6d941ed8bf680b66a25c4576742adf942/src/gpu/graphite/vk/VulkanSharedContext.cpp ; P13:24, full read 2026-12-02|Independent instance/device limits, missing EnumerateInstanceVersion → 1.0; PackageManager inadequate for new 1.2 candidate. Corroboration, no Skia code adopted.|
|Discussion/field — B/C, **reuse**|https://github.com/NVIDIA/open-gpu-kernel-modules/issues/354 original 2022-08-19; P13:25/full issue read 2026-12-02|API/driver present yet swapchain can fail; non-Android, only runtime recovery justification. Incoming followup corrections retained in full P13, no unrelated latestissue survey.|
|Project field — A, **reuse**|P13:53–91,126–151 exact APK/sample/log hashes, API 28, 2026-12-02–03|Oldgate/controlled initial no-video evidence; invalid samples excluded; historical branch/device, not dev2/API 33+Vulkan certification.|
|Papers / algorithm benchmarks|**Inapplicable**|No newalgorithm/scheduler/performance claim; papers cannotprove loader/ABI/Surface capability. Field class applicable and retained.|
|License/provenance — A|Frozen root LICENSE.md (GPLv3); original repository source commit f4bbd450eb06e9b3d960b3d6ce4b0ee32d55a64f; NDK metadata and hashes below|No copied third-party renderer/object introduced, no MPV/Exo/C++ needed. Project source license applies, keep corresponding source/build recipe. No new standalone dependency notice is evidenced; not a commercial-license opinion on unchanged graph.|

**Access:** Lead supplied README:99 proxy http://127.0.0.1:7897; one curl batch returned exit7/HTTP000 connection refused. Initial focused read_page fallback model extracts **excluded** as evidence. Calls without a query fetched actual cloud Markdown with firecrawl/keyless-proxy→Keenable warnings; full Android page paged through 34,690/34,690 characters. Raw served HTML and a fresh immutable Vulkan revision were not obtained and not fabricated. Closed historical P13 research plus reproducible checks suffice for unchanged adoption; current paging claim supported by actual extracted text plus ELF checks. Receipts under build/C134-native/research/access.json, bridge-0.json…bridge-3.json. No unacknowledged documentation-paging gap.

## Alternatives / recommendation

| Alternative | Benefits | Correctness / compatibility / performance / maintenance / rollback |
|---|---|---|
|No change|No added library/UI/recovery|Retains explicit 1.2 rejection and documented HARD fallback prohibition, misses requested capabilities. No source-backed reason to prefer over guarded adaptation.|
|Unmodified incoming whole-tree/file take|Fast upstream equivalence|Probe itself compatible, but loses dev2 context/zero-copy/LUT/seek/lifecycle evolution. **Reject integration strategy**. No GPU quality/performance gain established.|
|Narrow merge-adapted|Requested features plus preserved local guards and unchanged assets|**Recommended**. Supplement callers, no native graph optimization/rebuild. Tiny: 12.8 KB/10.8 KB per ABI; cached synchronous query cost unmeasured. Isolation/finite retries/one merge rollback.|

Adopt/protect explicit ordinary 1.2 candidate layers, strict DV 1.3, OpenGL fast/custom migration, finite native+once-per-item App software recovery and observed decode display. Adapt overlapping local lifecycle/ownership/seek/zero-copy controls. Reject blind file take, automatic DV expansion, global quality upgrade, native replacement, invented mpv version cap or claim to fix every stuck texture. Security: bounded memory/iteration, no network/untrusted-media parsing; vendor-native fatal/hang not sandboxed. No measured performance/quality/power claim.

## Native checks and exact evidence — executed 2026-12-03

Frozen git-show blobs under build/C134-native/frozen/assets. NDK 29.0.14206865 / Linux x86_64; clang 21.0.0 / llvm-project 5e96669f06077099aa41290cdb4c5e6fa0f59349; API 24/C++17/O2/PIC/no-exceptions/no-RTTI/hidden visibility/nostdlib++; no-undefined/SHA-1 build ID/max-page-size 16384. Imported frozen builder with PYTHONDONTWRITEBYTECODE=1, OUTPUT=build/C134-native/verify, host_tests(directory), build(compiler,readelf,24,abi,False). **Small probe only**, not broad native rebuild; no `--install`.

| Input | SHA-256 |
|---|---|
|mpv_vulkan_probe.cpp|7b73b30319be76b98a1f1bb8a98cd8bd1cb6b116fec21e376d012a435af4530f|
|mpv_vulkan_probe_test.cpp|3982a5f125cdd6fb022a90815c529fe612a616082daf855bf42e7833b082f816|
|VulkanCapabilities.java|c250e21d48ed91909a431dded0ee0430491e59dcf423dd13b63fe5d210dcc5da|
|build_mpv_vulkan_probe.py|e9b808b218c6557fa0dda7029f40216284837a1ec15602696c2932546449f680|
|mpv-native-lock.json|2aaede3eca4e67e96507f23ee098752ee12641ca60e12713ef1a8170458a42e1|

| ABI | Incoming bytes / SHA-256 | Linux rebuild bytes / SHA-256 |
|---|---|---|
|arm64-v8a|12784 /5c44fe9fd58ddfeca63006d220cbf477a42dc4f38f64346926d904a0b7980731|12624 /6e542e2fd4460bf11aaac27ab19cbe8d8df3fce00fc2c5bac836a770d1f9922c|
|armeabi-v7a|10752 /97cfae847891ab61d446cb68d732ae153011ca947fc0077487838e54b156909d|10592 /943bc737f316716a4feba94af2f1c9085f79de9e321dfeae09620d01f6b4759d|

- Hosted compile: `clang++` -std=c++17 -Wall -Wextra -Werror -idirafter NDK/sysroot/usr/include `frozen/app/src/main/cpp/tests/mpv_vulkan_probe_test.cpp` -o build/C134-native/verify/mpv_vulkan_probe_test. Output **PASS 49 Vulkan probe behavioral cases**, exit0. Missing loader/functions, old/variant/mismatched versions, bounded counts, required features/queues, same-GPU selection, and resource cleanup, not JNI/device execution.
- Frozen-source host JVM check: javac compiled frozen VulkanCapabilities.java plus build/C134-native/C134CapabilitiesCheck.java; java with an empty java.library.path returned **PASS 14 host-JVM capability checks** (simulated SDK 24/28/29/32 early exit, software/hardware split, malformed/version/failure tuples, missing library fail-closed/cache). Explicitly **not Android runtime**.
- llvm-readelf -h -d --dyn-syms --wide -l --version-info -n bothincomingassets and frozen builder verify():pass. ELF64/AArch64, ELF32/ARM; SONAME libmpv_vulkan_probe.so; onlydefined dynamicexport Java_is_xyz_mpv_VulkanCapabilities_probeNative; NEEDED exactlylibdl.so,libm.so,libc.so. No libvulkan/libmpv/libplayer/FFmpeg/libplacebo/libc++/Exodependency.
- Android ident: **API 24/r29/build 14206865** both. All 10 undefined functions are present in NDK API 24 libc/libdl/libm stubs: __cxa_finalize,__cxa_atexit,__register_atfork,calloc,free,memset,strncmp,dlopen,dlsym,dlclose; missing=[] for both ABIs. DeclaredAPI24floor validated, not proof of loading below API 24 (Java waits until API 33).
- LOAD alignment 0x4000 and offset/vaddr congruence modulo 16384 pass. ARM64 RW LOAD/RELRO vaddr0x5dd0/memsz0x1230/end0x7000; ARMv7 vaddr0x5920/memsz0x6e0/end0x6000. RELRO occupies **the entire remaining writable LOAD**: no writable data on the protected tail despite non16Kend, official condition 3. Non-executable stack; no source use of PAGE_SIZE, mmap, 4096, or threads. Final APK ZIP alignment is a separate pending gate.
- **Whole-file rebuild parity = false**: Linux rebuilds are 160 bytes smaller. Every SHF_ALLOC section is byte-identical **except `.note.gnu.build-id`**; text/rodata/dynsym/dynstr/PLT/relocations match. `.comment` changes 493→335 bytes, dropping the incoming CRT’s second Android clang stamp; two ARM64 `.symtab` entries reference `.comment` (342→184 bytes). Metadata explains all differences; no unexplained loadable code/data. P13 records Windows build origin. Keep exact incomingassets; do not claim byte-for-byte or stripped-APK parity from thischeck.
- `.text` SHA-256: ARM64fb42543e9d1d4f56eb481611f358d3a3afd3740aa81e7420fdcfc5cb3d914f28; ARMv7 40f5b8eef0617483fc399aa3cdb71f68e8781b937a084672f26cd659cd89e910. Retained outputs per check: verify/*/compile.log,host_compile.log,host_test.log,assets/*/elf-full.txt/elf.txt,binary-comparison.json,verified-native.json. No unexplained probe-artifact/source/lock mismatch.

## Lead merge plan — execute after this record exists

1. Confirm frozen branch/baseline/active C134 guard/protected worktree and 32 incoming paths plus this document. Normal **non-fast-forward merge**, first parent local5743a6d95047adb8323177f4c577c55a2ba3cd1e, second parent targetb0d836de0fca05f4cc9edc56e6f73a627f9027c8; retain MERGE_HEAD until accepted. No reset-to-target/partial cherry-pick that drops ledger history.
2. Resolve shared App semantic hunks: retain MPVLib shutdown/init; engine zero-copy/LUT/copy/tuning/timeline; PlayerManager/MpvPlayer session/seek/transport/watchdog/lease; existingMobile/Leanback controls. Add incoming candidate/recovery/builtin/actual-decode behavior with tests. Index merge additive, preserve local records; neverwhole-file incoming take.
3. Preserve two exact probe hashes/source/build recipe; no dependency-lock/native-patch/existing-MPV/Exo-artifact/guard edits. A new public seam/product decision/native-artifact requirement → stop and route to Lead; do not invent a fix.
4. Review complete merged diff/five-commit dispositions; run focused VulkanCapabilities/VulkanFallback/hardware-decode/no-video/software-once/builtin/custom-snapshot tests plus critical DV/FEL/option-priority/zero-copy/seek/lifecycle neighbors. AffectedMobileARM64/LeanbackARMv7compile/buildwithoutbroadnative graph; retain exact results and classify environment failures, neverweaken gates.
5. Check final APK contains the intended per-ABI probe; account for NDK stripping if Gradle strips metadata, compare against the exact NDK-stripped frozen asset rather than blindly comparing unstripped hashes. Run SDK `zipalign -v -c -P 16 4` on final APKs. Capture Before/After for regression-risk UI in the same scenario/viewport/theme, or After plus an explicit missing-Before note. Device work only within Lead’s authority; none by reviewer.
6. Close after Lead acceptance: conflicts/tests/artifact hashes/routed risks/merge commit/annotated local recovery tag, guard-based atomic closure, **no push**. Build success ≠ Vulkan/Surface/visual/performance certification.

### Acceptance and remaining gates

- [x] Complete five-commit ledger/baseline/target/merge-base/32+1 scope/pre-integration recommendation/plan/rollback.
- [x] Full P13 reuse/applicable evidence classes/paper inapplicability/grades/access/revisions/paging caveats.
- [x] Probeisolation/oldAPI/missinglibrarysourceaudit; hosted49/49/twoARMELF, API 24, import/export, 16 KB, and RELRO/allocated-codeparity; no unexplainedartifact.
- [ ] Lead’s merged diff preserves local guards/once-only ownership and routes or fixes every known review defect.
- [ ] Focused merged App tests/two product-ABI compilations; packaged-probe identity/ZIP alignment or exact blocker.
- [ ] UI-risk visual evidence/bounded-recovery/lifecycle smoke if available within Lead’s authority.
- [ ] Lead’s final verdict/merge commit/tag/rollback/unverified-behavior list.

**Source-only unverified here:** realAPI 33+Vulkan1.2/1.3, vendor crash/hang containment, Surface/swapchain/AHB/MediaCodec/directsync2, DVplayback, physical-TV quality/performance/power, runtime lifecycle and arbitrary texture-freeze. Legacy 1.3 route unchanged, not newly tested. No adb/device commands. Dispatch/policy/ABI do not prove visual/performance. Final APK ZIP alignment is mandatory when packaged, notassumedfromELF.

## Rollback / stop conditions

Before commit, Lead may abort the active merge only after preserving task-owned evidence and unrelated edits. Aftercommit: **git revert -m 1 <C134-merge-commit>**, first-parent baseline5743a6d95047adb8323177f4c577c55a2ba3cd1e. Revert the coupled App/source/two-probe-assets/index/doc unit; no native-lock rollback is needed because the lock is unchanged. Verify critical restored paths/baseline asset absence or hashes and a smoke path; no broad reset/tag move/push.

Stop/re-scope forchangedtarget/localguardloss/unexpecteddependency/API/provenance/unsafeELForZIP/knownregression/unsettledproductdecision. Missing raw/fresh source is an explicit access limitation, neverreplacewithsnippet; an actual decision-changing mandatory gap blocks acceptance. Run1/3; assessment does not authorize reviewer production edits.

## Lead integration and acceptance

### Conflict decisions and independent reviews — 2026-12-03

- Completed a real non-fast-forward merge preserving first parent 5743a6d95047adb8323177f4c577c55a2ba3cd1e and second parent b0d836de0fca05f4cc9edc56e6f73a627f9027c8; merge-base f50734b37cfc749c61344d695d1b97c7726d7412. All 8 content conflicts are resolved. No unmerged index entries or conflict markers remain; staged whitespace validation passed.
- Standards-axis reviewer run 1/3: zero documented violations and zero actionable code-smell findings. Spec-axis reviewer run 1/3: no missing requirements, scope creep or incorrect implementation. These are independent evidence, not delegated acceptance.
- Dropped the incoming duplicate timeout method; wired Vulkan retry into the only live local timeout chain, preserving buffering, IJK, manual-switch, Exo offload and generic fallback logic. Kept configured-engine labels and the single local DecodeLabelPolicy composition; added visible-control refresh only.
- Preserved zero-copy/LUT/MediaCodec-copy selection, hwdec configuration and HARD-to-SOFT native fallback tuning; strict Dolby Vision FEL Vulkan 1.3 gates; local MPV cache/duration/paused-state and lifecycle behavior; local subtitles, ThemeController and text-color tokens.
- Recovery-owned automatic SOFT or per-item Vulkan-to-OpenGL fallback refuses only stale-engine prepared queue admission; manual SOFT and normal queue operation remain available. Protected transport/spec/ACK ownership is unchanged; software retry budget resets only after successful commit; no rebuild runs inside the queue ACK. Synthetic initial-video errors keep the marker for diagnostics and use the existing localized decode-failure message and terminal classification.

### Final verification

| Gate | Result / retained evidence |
|---|---|
| Frozen native probe source test | PASS 49 behavioral cases: build/C134-native/verify/host_test.log. Host-source test only; not a vendor-driver run. |
| Frozen Java capability test | PASS 14 checks: build/C134-native/verified-native.json. Covers Android API 24/28/29/32 early gating, flags, malformed/failure tuples, missing-library fail-closed/cache; not Android runtime execution. |
| Probe/native ELF and locked graph | PASS for both ARM assets: machine, API-24 imports, JNI export, SONAME, DT_NEEDED, 16 KB LOAD and RELRO. bash scripts/verify_mpv_native_assets.sh --require-elf passes both existing locked ARM graphs. Linux small-probe allocated code/data parity is documented; .note.gnu.build-id and non-allocated host metadata explain whole-file rebuild differences. No MPV/libplayer/native dependency graph was rebuilt. |
| Merged targeted mobile tests | PASS 111, 1 existing skip, 0 failures/errors across 18 XML suites; evidence in build/C134-verify/reports-targeted plus the final MpvBuiltinProfileTest XML. Selectors cover recovery policy, queue/SOFT ownership, Vulkan fallback/capabilities, builtin/custom profiles, decode/error label, cache/lifecycle/surface, DV/FEL and local manager fallbacks. Three new queue-admission and marker-localization regressions were observed RED before the in-scope fix and GREEN after. Initial five Robolectric builtin test cases failed during missing conscrypt_jni startup, not assertions; applied this repository's existing @ConscryptMode(OFF) test-only pattern and reran only that class: five pass. |
| Product Java compilation | Mobile ARM64 Java compile completed as part of APK build; Leanback ARM64 Java compilation task completed successfully in build/C134-verify/final-targeted.log. |
| Mobile ARM64 debug APK | BUILD SUCCESSFUL, 210,602,769 bytes; SHA-256 a009e5cf80c0ea6a267a6cb8b3314ea47f852509e1a0ae0ae4b5999faaaf5944. Embedded arm64-v8a probe is exact NDK29 llvm-strip --strip-unneeded output: 10,504 bytes, SHA-256 d4a0230017ece237ac0b22948a657de27f7b4ebf0d6aee852f5d21dc5205dd06. Zipalign 16 KB check passes. |
| Leanback ARMv7 debug APK | Initial offline attempt correctly exposed an uncached Chaquopy 17.0.0 ARMv7 runtime; the same bounded task was retried online without source/dependency changes and succeeded in 4m28s. APK 164,415,266 bytes, SHA-256 e21d2391066110d8759b924e11f08ce24dbe3744c398436c4ada60cfd79110b7. Embedded armeabi-v7a probe is exact NDK29 stripped output: 8,468 bytes, SHA-256 0c0d2ee0ee58a0d6abf760a54539b641ec604bd07f88b2697dea21419c280acf. Zipalign 16 KB check passes. |
| UI Before/After | Same Android 9/API 28 device 192.168.50.3:5555, 1080x1920 viewport and unchanged theme. Before: build/C134-ui/before-config.png; After: build/C134-ui/after-config.png. OpenGL and Vulkan builtins and the API-33+/driver fallback explanation fit the dialog. The builtin action popup exposes “查看 / 编辑副本”, not builtin deletion. API-28 Vulkan is intentionally unsupported; screenshot is not Vulkan-path proof. |
| Bounded device smoke | Candidate APK entered VideoActivity with local Download/probe.mp4 (656x1280, 17 seconds); MPV vo=gpu surface attach/resize/destruction is retained in build/C134-ui/probe-app-logcat.txt and an in-app video frame was visible. The observed controls were already 00:17/00:17/EOF, then the surface went black at end. This does not prove a fresh-from-zero decode, continuous motion, decoder-label transition, automatic recovery or Vulkan. No API-33+ Vulkan, AHB, DV/FEL, physical-TV quality, performance or power claim. |
| Device preferences restored | Preferences SHA-256 ea2c9b07347b7fe2162783e2533342f9e38c4fca8c30d953722e3be93dad0829 and files/mpv/mpv.conf SHA-256 941af30205752147c8ef4f1931a8d5dc15478fe3fcf5c8e3bd8fa788031b9282 match the pre-test archive. App was force-stopped after restore. Ignored build/C134-* evidence is not committed. |

### Risk, rollback and closure

- The P13 changes do not alter MPV/FFmpeg/libplacebo/libplayer binaries, lock files, CMake graph, or dependency pins. Existing MPV native asset checks pass. No Android API-33+ Vulkan, Surface/AHB/MediaCodec/vendor-driver, DV/FEL, or measurable playback-performance verification was performed; no generic stuck-texture fix is claimed.
- Roll back the single source/App/assets/index/doc merge using git revert -m 1 <C134-merge-commit>, returning to first parent 5743a6d95047adb8323177f4c577c55a2ba3cd1e. Do not reset shared history, move the recovery tag or push.
- **C134 merge commit:** 69ec1d23a010b5413d271482172f817ea61e54bd, first parent 5743a6d95047adb8323177f4c577c55a2ba3cd1e and second parent b0d836de0fca05f4cc9edc56e6f73a627f9027c8. Its local annotated recovery tag is recovery/C134-upstream-sync-silent1566-mpv-recovery-20261203/20261203115634-69ec1d23a010. Task-Guard finish reported both commit and tag created successfully; no push.
- Exactly one next action: finish the documentation-only Task-Guard closeout that records these exact IDs in this unique task record and the master index. Do not rebuild or rerun already conclusive checks.
