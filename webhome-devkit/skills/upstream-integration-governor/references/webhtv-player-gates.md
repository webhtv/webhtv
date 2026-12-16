# WebHTV Player Integration Gates

Use for FFmpeg, Media3/nextlib, Exo, mpv, mpv-android, libplacebo, JNI, native assets, and player-common changes.

## 1. Source of Truth & Player Boundaries

Inspect current repo state at stage start (never rely on memory): `README.md`, active `docs/upstream-player-dependency-merge-assessment-*.md`, `third_party/*lock*.json`, `third_party/mpv-native-build.md`, `scripts/build_{media_deps,mpv_native,mpv_player_jni}.sh`, `scripts/verify_mpv_native_assets.sh`, `third_party/patches/`, native overrides, JNI headers/sources, and packaged AAR/assets.

- Exo/nextlib and MPV are independent builds (separate toolchains, configs, exported names, artifacts, rollback units) even when sharing an FFmpeg commit. Never treat one player's pass as proof for the other or substitute `.so`/AAR/Surface/audio/JNI behavior across players.
- Preserve `Exo -> MPV` ordering; re-check shared assumptions from Exo results before MPV work.

## 2. Exo Gates

- Keep Media3 modules version-consistent; document unstable APIs and App consumers; verify new code is compiled and reachable in the shipped build.
- Preserve nextlib FFmpeg config, ABI level, exported names, AAR/POM coordinates, and native loading unless explicitly approved. Track AAR, POM, contained `.so`, license, source commit, patches, and SHA-256 as one unit; do not publish an AAR/API change before coupled App adapters compile.
- Local contracts to preserve unless explicitly superseded: AV3A/AVS3 support; FFmpeg software A/V renderer selection & fallback; soft-load-shedding/decoder recovery; Dolby Vision/HDR parsing, CSD/metadata, renderer/fallback; DTS/TrueHD passthrough/offload/AudioTrack; HLS/DASH/RTSP timing, SAMPLE-AES, proxy/Range/key/cache/live behavior; subtitle/ASS/Cue/track-name/artwork metadata; ISO/UDF/Blu-ray/DVD/SACD reader ownership/extents/cancellation; Mobile/Leanback & `armeabi-v7a`/`arm64-v8a` packaging.
- Candidate evidence: media/nextlib tests, AAR/ELF/ABI/license inspection, targeted JVM tests & Mobile/Leanback builds, representative playback with decoder/renderer/fallback diagnostics, malformed/seek/discontinuity/cancel cases, and baseline vs candidate perf/quality comparison when applicable.

## 3. MPV Gates

- Treat mpv, its FFmpeg, libplacebo, mpv-android, static deps, local patches/overrides, `libc++_shared.so`, and JNI bridge as one locked build graph. Build both ARM ABIs from the same lock/patch set.
- Preserve MPV FFmpeg ELF `SONAME`/`DT_NEEDED` isolation (`libmv*`/`libmw*`) from Exo/nextlib (`libav*`/`libsw*`) and static-vs-shared packaging (no accidental standalone network/graphics/codec/C++ `.so`). Rebuild `libplayer.so` only when JNI API/contract changes, but verify compatibility whenever `libmpv.so` changes.
- Local contracts to preserve: MediaCodec port-starvation/fallback & timestamped release; proxy Range & curl/HTTP2 vs App proxy/`stream_cb` separation; disc controls/Matroska seek/archive behavior; TrueHD/DTS-HD AudioTrack carrier/channel mask; DV profile 7 safety & HDR10 base-layer fallback; OpenGL & Vulkan direct/stable/legacy/generic paths; AImageReader/AHardwareBuffer bounded waits/fences/ownership; dual-Surface OSD lifecycle & rapid Surface recreation; HDR/LUT/subtitles/hw-sw decode/tracks/chapters; repeated prepare/play/stop/release without use-after-release. Never drop a local patch solely because upstream has a similar title.
- Candidate evidence: run `bash scripts/verify_mpv_native_assets.sh --require-elf` (verifies locks, two-ABI hashes, ELF/`SONAME`/`DT_NEEDED`, symbols, manifest), verify App APK packages the candidate assets, and run risk-selected OpenGL/Vulkan/decode/HDR-DV/audio/HLS/disc/lifecycle device checks recording device/API/GPU/settings/backend/VO/AO/fallback/artifact SHA-256. Compilation or marker checks alone never validate Surface, fence, decoder, audio, or lifecycle behavior.

## 4. Common-Function & Native Supply-Chain Gates

- Classify common work explicitly: (1) same source, separate build (validate/roll back per player); (2) shared sample/expected metadata with separate `exo_result`/`mpv_result`; (3) shared App adapter (attach to earliest player stage and regress the other); (4) experimental shared policy (feature-flagged, out of formal locks).
- Every rebuilt binary set must retain reconstructable provenance: repo URLs + full 40-char commits, build script & lock revision, JDK/SDK/NDK/API/ABI/flags, patch/override order & SHA-256 (`check_repo_invariants.py` checks lockfile local artifact hashes), dependency versions/licenses, build command/logs, final artifact SHA-256, ELF/symbol evidence, APK/AAR manifest, and tests tied to that exact artifact hash.

## 5. Risk-Based Matrix & Go/No-Go

Select only dimensions touched by the stage + critical neighbors: Product/ABI (`Mobile`/`Leanback`, `arm64-v8a`/`armeabi-v7a`), Player/path, Video output (Surface/GL/Vulkan variants), Codec/color (AVC/HEVC/AV1/VP9/AVS3; SDR/HDR10/HLG/DV), Audio (PCM/AAC/AC3/EAC3/TrueHD/DTS/AV3A), Container/protocol (MP4/MKV/TS/HLS/DASH/RTSP/ISO/disc), State transitions (prepare/seek/flush/switch/Surface recreate/bg-fg/repeat release), Adversarial inputs (truncated/malformed/short-read/cancel/network/decoder failure), and User features (subtitles/OSD/LUT/speed/chapters/diagnostics).

**No-go if any apply:** missing/abbreviated upstream commit in ledger; local contract/safeguard dropped without evidence + approval; source/lock/patch/artifact/doc hash mismatch; one ABI/player/product substituting for another; unresolved correctness/crash/lifecycle/ABI/security/material perf regression; uncorroborated perf claim or unapproved quality-for-speed tradeoff; unexecutable rollback; stale docs/provenance; or unapproved scope expansion. User-accepted risks must record risk, scope, evidence, mitigation, and rollback explicitly.
