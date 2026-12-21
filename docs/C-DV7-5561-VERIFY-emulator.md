# C-DV7-5561-VERIFY：P7 升级模拟器验证

## 结论
**测试执行完成，但 P7 在 5561 的 Exo 端到端播放验收未通过。** JNI、原生/P8.1 容器输出及 HLS 数据路径通过；5 种 P7 软件播放场景均失败。本文不能作为“P7 直通/FEL 硬解/TV 点灯通过”的证据。本任务只新增设备测试与验证记录，不发布或修改播放器生产代码。

## Recovery anchor
- 目标：验证 25ca988a2fae4bb573bcc40f042dc5e0fc14402b 在 192.168.50.3:5561 的 JNI、容器合轨、HLS 与实际视频输出/seek，区分能力限制和软件路由问题。
- 范围：仅 app/src/androidTest/java/com/fongmi/android/tv/player/exo/DolbyVision5561DeviceTest.java 与本文；生产代码/锁/二进制不改，初始工作区干净。
- 完成：基线 3 测试；最终正向套件 5 测试（明确仅 HEVC 对照的播放）；8 容器输出场景；4 JNI 转换；HLS 4 分片完整输出；5 种 P7 播放失败均分别复现；仓库校验与 34 脚本单测通过。
- 未覆盖：真实 FEL 视频残差、TV 点灯、硬件直通、DRM、多码率 HLS、全量 VideoActivity 自动跨内核重试、IJK/MPV 设备路径。
- 已处理风险：不把正向套件的 5 tests 当作 P7 播放成功；软件路由缺陷保留可失败复现测试并使本次功能验收不通过；不在测试任务内改生产播放器。
- 下一动作：通过 task_guard.sh finish 关闭本测试/证据原子提交；后续定向处理“非 DV 设备的软件 P7/HDR10 路由”，用下述失败命令重新验收；硬件结论仍需真实 DV7 盒子。

## 环境和测试方法
- 当前代码：Silent1566，基线完整提交 25ca988a2fae4bb573bcc40f042dc5e0fc14402b。
- 安装包：app/build/outputs/apk/leanbackArm64_v8a/debug/app-leanback-arm64_v8a-debug.apk，182,453,770 bytes，package com.fongmi.android.tv，adb install -r -t 成功，保留既有数据。
- 测试包：app/build/outputs/apk/androidTest/leanbackArm64_v8a/debug/app-leanback-arm64_v8a-debug-androidTest.apk；AndroidJUnitRunner。
- 5561：HD1910，Android 9/API28，1920×1080；ABI x86_64,x86,arm64-v8a,armeabi-v7a,armeabi。
- 实际探针：hdr=[]，dvDisplay=UNSUPPORTED，dvDecoders=0；仅 OMX.google.hevc.decoder（profiles/levels 1:65536,4:65536）。
- JNI 探针：capabilities=97、rpuBridge=true；完整 DV5 Vulkan 输出 Probe.available=false（missing-capability）。原生 RPU 桥可用不代表原生 DV 输出可用。
- 测试接缝：真实上游 RPU/JNI；真实容器 Extractor/TrackOutput；生产 DolbyVisionHlsExtractorFactory；已有 debug AssPrototypeActivity 中的生产 ExoPlayerEngine。不通过 mock 解码器宣称设备能力。
- 设备测试 opt-in：缺少 dv7FixtureDir 时以 JUnit Assume 明确跳过，不静默返回。播放参数明确区分对照和 P7 失败复现。临时 HDR10 设置只恢复本测试改变的键，不清除整个偏好库。

## 已通过证据
| 检查 | 实际结果 | 日志 |
| --- | --- | --- |
| 既有渲染器设备回归 | 3 tests OK | /tmp/dv7-5561-renderer-baseline.log |
| 最终正向设备套件 | 5 tests OK，0 failure；播放参数仅 p7-base.mp4 + soft | /tmp/dv7-5561-final-device.log |
| FEL/MEL JNI | P7 正确识别；mode2/mode4 均转 P8；输入不变、offset/overflow/invalid mode 边界通过 | /tmp/dv7-5561-final-device.log |
| STDL MP4 原生/P81 | 各 192 帧；192 RPU；原生 192 EL wrapper，P81 0 EL；RPU profile7/profile8 | /tmp/dv7-5561-mp4-mkv-extraction.log |
| DTDL MP4 原生/P81 | 2 输入视频轨→1 输出；192 PTS/解码顺序完全一致；dualJoined=true | /tmp/dv7-5561-mp4-mkv-extraction.log |
| STDL MKV 原生/P81 | 各 192 帧，真实 RPU/正确 profile，0 帧丢失 | /tmp/dv7-5561-mp4-mkv-extraction.log |
| 双 PID TS 原生/P81 | 各 192 帧，dualJoined=true，192 RPU，P81 0 EL | /tmp/dv7-5561-ts-extraction.log |
| HLS fMP4 分片复用 | init + 4×2s 分片，显式 HDR10 retry 输出 192 帧，PTS/字节数与原样 MP4 一致，mime=video/hevc；无 hardware 时正常拒绝且不伪报 active P81 | /tmp/dv7-5561-final-device.log |
| Plain Main10/PQ HEVC 软件对照 | 实际首帧后 521ms（监听安装后计时）；seek 4s=86ms，position=4000，rendered=13，dropped=0 | /tmp/dv7-5561-final-device.log |
| 测试 APK 编译 | assembleLeanbackArm64_v8aDebugAndroidTest 成功 | /tmp/dv7-5561-final-build.log |
| 仓库不变量 / 脚本单测 | PASS / 34 tests OK | /tmp/dv7-5561-invariants.log /tmp/dv7-5561-script-tests.log |

注意：强制 NATIVE/P81 的提取测试验证真实样本封装/转换，不经过硬件视频解码，不能据此声称 native P7 播放成功。HLS HDR10 是有意保留原始 UNSPEC62/63 access unit 的“解码器可见格式视图”，并非剥离 RPU/EL；符合 DolbyVisionP81ExtractorsFactory.java:909–919 的既有兼容契约。

## 端到端失败与诊断
| 场景（dv7Decode=soft、HDR10 模式） | 结果 | 日志 |
| --- | --- | --- |
| p7-stdl.mp4 | FAIL：MediaCodecVideoRenderer-DV-HDR10，OMX.google.hevc.decoder | /tmp/dv7-5561-software-single-playback.log |
| p7-dtdl.mp4 | 同类 FAIL，未产生通过首帧证据 | /tmp/dv7-5561-software-dual-playback.log |
| p7-stdl.mkv | 同类 FAIL | /tmp/dv7-5561-software-mkv-playback.log |
| p7-dual.ts | 同类 FAIL | /tmp/dv7-5561-software-ts-playback.log |
| hls/master.m3u8 | 同类 FAIL | /tmp/dv7-5561-software-hls-playback.log |

1. **设备平台限制**：HARD 模式 P7 STDL 失败；移除全部 DV 数据的 p7-base.mp4 同样失败（FORMAT_EXCEEDS_CAPABILITIES）。平台 SoftHEVC 报 Fatal Error 0x43dd / OMX UnsupportedSetting 0x80001019，继而 MediaCodec.native_queueInputBuffer IllegalStateException，最终 ERROR_CODE_DECODING_FAILED。不能将这一点单独归因于双层提取。日志 /tmp/dv7-5561-hevc-control.log、/tmp/dv7-5561-playback-logcat.log。
2. **软件路由兼容性缺口**：同一个 BL 在 Exo SOFTWARE 模式走 FFmpeg 可输出视频/seek，但 P7 的 SOFTWARE 模式仍选 MediaCodecVideoRenderer-DV-HDR10（index=2），再次触发平台失败。这是实际观测到的 P7 软件路径验收阻断，不是用单测通过可以抹去的问题。
3. **路径定位**：DolbyVisionP81ExtractorsFactory.java:151–155 在用户 HDR10 模式直接返回 NATIVE，保留 video/dolby-vision；ExoUtil.java:1261–1274 追加平台 DV-HDR10 renderer，:1382–1392 按 HEVC 格式认领 P7。FFmpeg 能播放 plain HEVC 不代表能认领仍标为 DV 的 P7。这里只定位边界，未修改生产实现或夸大为全部内核行为。
4. **风险路由/验收**：本轮明确拒绝“5561 的 P7 全部播放通过”验收，仅交付测试和失败证据。后续修复目标是受控的 SOFTWARE + clear/backward-compatible P7 → decoder-visible HEVC/FFmpeg 路由；须保留真实 DV 硬件原生路径、DRM/能力守卫与既有 vendor HDR10 字节保留契约，并复测本失败用例。

## 样片与可信边界
- /tmp/dv7-5561-fixtures/：30 files，约 7.03 MiB；manifest.json/verification.json/commands.log/README.md/prepare.py 记录生成、源码出处与精确哈希。不存商业视频。
- BL=320×180 Main10/PQ/BT2020 limited-range；EL=160×90 synthetic gray；192 帧@24fps、8s。所有播放样片重复同一个真实上游 MEL RPU。**不是实际 FEL 残差或真实镜头序列。**
- 上游 RPU：quietvoid/dovi_tool，MIT，revision 41dae646193c12de152333ff5dbc33579cb9ef4a：
  - https://raw.githubusercontent.com/quietvoid/dovi_tool/41dae646193c12de152333ff5dbc33579cb9ef4a/assets/tests/fel_rpu.bin
  - https://raw.githubusercontent.com/quietvoid/dovi_tool/41dae646193c12de152333ff5dbc33579cb9ef4a/assets/tests/mel_rpu.bin
- 官方 dovi_tool 2.3.4（commit 614c816b6446dcd1dbaf433403d499a6026fbb5a）解析为 P7 FEL/MEL CMv2.9；许可留在 upstream/LICENSE。FEL RPU 原始 L5 offsets=276/277，与合成画面不匹配，因此只用于 JNI，不伪造 FEL 播放样片。
- MP4 clear stsd=hvc1 BL + dvhe.07 EL；TS 标准 0xb0 descriptor（EL PID257，dependency BL PID256）；HLS dvhe init + 单码率4分片。DV record 已由 ffprobe 独立识别，但不等于 Dolby mux/conformance 认证。
- 子代理供给证据：6 probes、9 full ffmpeg -xerror decodes，192/192 DTDL PTS 完全配对；各 DV 运输可 copy-extract 192 个 byte-exact MEL RPU。Lead 再独立核验 DTDL ffprobe、哈希与设备真实提取结果。子代理 run1/3 已验收，无活跃写边界。Session 未记录子代理模型 allowlist，样片子代理使用继承路由。

| 文件 | SHA256 |
| --- | --- |
| p7-fel.rpu (382B) | f3df6c72b32ca330af494eb99a3232fc5df02fa2bdfa0e9d736d4597b1c47d43 |
| p7-mel.rpu (201B) | 875174683aa5d7e84564158e77fcd4534c79eadc1c2b741bd2c48131d2cc4e74 |
| p7-dtdl.mp4 | 91653b1e8e18a0446fc1542c10a7e5aae40492339e775d08e873c3510048cda1 |
| manifest.json | 9737384a26494c343b62a621412f079a05bfda3e89a0bb13c07e4d8ca39c4267 |

## 可复现命令
先 adb push 样片到 /sdcard/Download/dv7-5561/，安装上述 app/test APK，并授予 READ_EXTERNAL_STORAGE；记录全部输出，不仅依赖 adb/am 命令的 exit code（Instrumentation 失败也可能 shell 返回0）。

正向 5 tests（**只含 HEVC 对照播放**）：
```sh
adb -s 192.168.50.3:5561 shell am instrument -w -r -e class com.fongmi.android.tv.player.exo.DolbyVision5561DeviceTest -e dv7FixtureDir /sdcard/Download/dv7-5561 -e dv7ExpectedNoDv true -e dv7Decode soft -e dv7Playback p7-base.mp4 com.fongmi.android.tv.test/androidx.test.runner.AndroidJUnitRunner
```
P7 软件播放失败复现（每个文件分别跑，不以首个失败推断其他容器）：
```sh
adb -s 192.168.50.3:5561 shell am instrument -w -r -e class com.fongmi.android.tv.player.exo.DolbyVision5561DeviceTest#realEngineHdr10PlaybackAndSeek -e dv7FixtureDir /sdcard/Download/dv7-5561 -e dv7Decode soft -e dv7Playback p7-stdl.mp4 com.fongmi.android.tv.test/androidx.test.runner.AndroidJUnitRunner
```
将最后文件替换为 p7-dtdl.mp4、p7-stdl.mkv、p7-dual.ts、hls/master.m3u8，即得到各自失败记录。不传 dv7Decode soft 则使用平台 HARD，可复现 plain p7-base.mp4 的平台能力限制。

## 画面、执行决策与回滚
- /tmp/dv7-5561-evidence/dv7-5561/before-seek-p7-base.mp4.png 与 after-seek-p7-base.mp4.png：同一 1920×1080 debug 场景，画面时间码 00:00:00.000→00:00:04.000（帧96），可见真实 decoded video。仅作为视频/seek 证据，不能验证 HDR 色准。
- 不选“无新增检查”（设备 JNI/容器链路无法独立复现）；不直接套上游原始测试（不覆盖本 app 5561 路由）；选择 WebHTV 适配的 opt-in 设备测试 + 外部合成样片，保持生产代码与资产库不变。
- 日志与样片在 /tmp 属临时证据，跨机器需按 prepare.py/README 重建；不要在当前证据未归档前重新生成覆盖。
- 一个 task guard session → 一个原子测试/证据提交 + 唯一 local annotated recovery tag；仅上述2文件。可 git revert 本测试提交回退，无 push、amend、重写历史或改动前一升级提交。
