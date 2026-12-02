# P13 — MPV Vulkan 能力分层与 OpenGL 回退

## Recovery anchor
- 目标：在当前原生依赖不变的同一 APK 中，按真实能力提供普通 Vulkan 候选；旧系统/能力不足回退 OpenGL，DV5/DV7-FEL 保持原严格1.3门槛。
- 授权：用户已在上一轮方案后明确“开始吧”；不请求重复审批。基线 Silent1566 @ f50734b37cfc749c61344d695d1b97c7726d7412。
- 范围：task_guard P13-mpv-vulkan-capabilities；保护既有39个脏文件（%SystemDrive%/、app/.cxx/），不修改锁、libplayer、MPV/FFmpeg/libplacebo、Exo。
- 状态：实现与5556基础验证已提交；本轮完成OpenGL配置对照和MPV软解回退原因分析，未修改运行逻辑。默认fast仍为推荐；均衡画质档未证明有稳定收益。模拟器偏好/mpv.conf已逐字节恢复。下一步（未实施）：为MPV解码错误/持续无新视频帧设计一次性按条目软解恢复，并独立验证，不能用画面像素不变作为唯一判断。

## 决策与验收
使用当前库 + 独立动态Vulkan探测，不引入兼容旧依赖。API24–28平台cap1.0、API29–32 cap1.1；当前libplacebo floor1.2，所以这些系统继续OpenGL。API33+普通手动Vulkan要求loader、同一物理GPU、core features与WSI候选条件；硬解另查AHB/YCbCr/foreign queue。新1.2仅在用户已显式选择Vulkan时进入，不扩张自动DV规则；真实Surface/buffer初始化仍由mpv验证，失败按 direct→stable→OpenGL有界恢复。版本报告不是强制协商：当前mpv不暴露max_api_version，loader/device/platform不一致不得假称已cap。1.3仍保留既有DV判断。

轻量JNI独立库 libmpv_vulkan_probe.so，dlopen系统libvulkan、不链接MPV/FFmpeg/placebo；native方法 is.xyz.mpv.VulkanCapabilities.probeNative() 返回 int[4]：[loaderVersion, deviceVersion, flags, reason]。flags普通候选=1、MediaCodec/AHB候选=2；同一物理设备计算，不合并多GPU能力；失败关闭、资源释放、按进程缓存。无Surface时仅称候选。API<33 Java提前返回，不加载探测库。

验收：版本矩阵(含旧API、缺loader、缺features、1.2-only、1.3、版本不一致)、硬软解分层、DV门槛不变、仅视频输出失败/首帧超时触发一次OpenGL且不循环；双ABI ELF/导出/依赖；相关Java测试与Mobile/Leanback编译；API28模拟器验证拒绝。API33+实际Vulkan/画质/性能无设备不声称通过；新路径属于显式选择的候选能力，不宣传性能提升。回滚：revert本任务原子提交，同时移除双ABI探测库；未改既有原生资产，无依赖锁回退。

## Best-practice evidence（2026-12-02）
| 证据类/等级 | 固定来源 | 支持结论、适用性与限制 |
|---|---|---|
| 平台/规范 A | https://developer.android.com/games/develop/vulkan/native-engine-support | OS/loader/device共同上限；API29–32最多1.1；版本不代表驱动可靠，保留OpenGL。上一轮已完整读取。 |
| 精确源码 A | FongMi/libplacebo b694a21bf2dc176c1e98b8a13c6421a0de5f3da5 src/vulkan/context.c:339–373,1106–1109,1220–1282,1624–1636 | floor1.2、hostQueryReset、timelineSemaphore；WSI/队列仍需实际初始化。Lead复读required features，与子审计一致。 |
| 精确源码 A | FongMi/mpv cca559b41ceb0bb7731cf6ef2e1f33276cd30c42 video/out/vulkan/context.c:122–134,421–474; utils.c:10–24 | 没有vulkan-api-version/gpu-api-version选项，不伪造参数；探测不改变实际mpv协商。 |
| 后端实现 A | 同mpv hwdec_aimagereader_vk_direct.c:197–201,248–251; hwdec_aimagereader_vk_convert.c:258–282,1999–2073; hwdec_aimagereader_vk.c:97–109,183–209 | 多队列direct要求sync2；AHB+foreign+YCbCr；自动direct有conversion回退，不是OpenGL回退。保留现有stable策略。 |
| 框架版本 A | FongMi/mpv-android 99a60ad2141d5ace94453590903c2c6b9a0a2443 | 既有锁定框架，不更新。 |
| 成熟项目 A/B | https://android.googlesource.com/platform/external/skia/+/1a0368a6d941ed8bf680b66a25c4576742adf942/src/gpu/graphite/vk/VulkanSharedContext.cpp | 独立instance/device版本限制、缺EnumerateInstanceVersion回到1.0，不能只看PackageManager。已读取源码。 |
| Issue/现场报告 B/C | https://github.com/NVIDIA/open-gpu-kernel-modules/issues/354 (2022-08-19) | API/驱动存在仍可swapchain初始化失败；非Android、不用于推定本机缺陷，只支撑运行时失败恢复必要。已读取原issue。 |
| 论文/benchmark | 不适用 | 本任务无新算法/性能收益主张；仅能力守门和错误恢复，论文不能替代实际Android驱动/Surface验证。 |

源码审计run1/3 ready，files edited=0；精确contents API base64源码与raw正文相互确认。未拉取新head或采用额外上游提交。无变更/上游原样/窄适配比较：不变继续把1.2全部排除；上游原样不解决Java门槛且缺OpenGL恢复；选窄适配并保留DV/后端保护。新增库只依赖系统dl/log/c++运行时（如需），每ABI单独编译；不共享Exo库，不改public播放配置、不强制改async队列策略。运行中发现mpv没有版本cap，故Java候选额外要求loader与device的Vulkan主次版本相同（忽略patch）；即使如此仍不是实播验收。

## 计划
- [x] 识别调用者、固定依赖和平台规则，审计普通/MediaCodec候选与上限选项。
- [x] RED：版本/硬软解/失败恢复测试先失败，再以纯Java单测确认能力矩阵12项通过；RED定位到失败阈值错误（一次性视频错误被错误拒绝），GREEN最小修正。
- [x] 完成 native loader 接线与自动路径门槛，原严格1.3 DV保持；Java能力/回退测试通过；DV7 FEL 输出明确不走新 OpenGL 回退策略。
- [x] 双ABI probe真实构建、ELF与功能测试，相关Java编译、APK打包和 API28 模拟器旧API验证。
- [x] Lead 完成差异验收；实现提交 `f4bbd450eb06e9b3d960b3d6ce4b0ee32d55a64f`，恢复标签 `recovery/P13-mpv-vulkan-capabilities/20261202115145-f4bbd450eb06`。未 push。

## 环境与执行记录
- 2026-12-02 18:57 UTC+08:00：NDK29/JDK21/SDK37存在；没有MPV native prefix。现有libplayer不可脱离其disc静态链盲重建，所以新增独立probe，不更换旧库。
- 三台可连接模拟器均API28、x86/x86_64带ARM转译，不能充当API33+ Vulkan证据。
- 初始Git Bash沙箱管道error5；当前用户切换danger-full-access后guard正常。guard已启动，HEAD一致，保护39路径。

## Checkpoint 1: 2026-12-02 19:35 UTC+08:00 — implementation and verification

- Completed: Java capability facade, ordinary Vulkan gating, one-shot output/first-frame OpenGL fallback; standalone probe and both ABI assets.
- Source identities: MPV cca559b41ceb0bb7731cf6ef2e1f33276cd30c42; libplacebo b694a21bf2dc176c1e98b8a13c6421a0de5f3da5; mpv-android 99a60ad2141d5ace94453590903c2c6b9a0a2443. No source lock or existing native asset changed.
- Native validation: py -3.13 scripts/build_mpv_vulkan_probe.py --test --install exit 0; 49 behavior cases; arm64 SHA-256 5c44fe9fd58ddfeca63006d220cbf477a42dc4f38f64346926d904a0b7980731, armeabi-v7a SHA-256 97cfae847891ab61d446cb68d732ae153011ca947fc0077487838e54b156909d; SONAME/JNI export/DT_NEEDED checked.
- Java/App validation: final focused Gradle tests and Mobile arm64 debug APK plus Leanback armeabi-v7a Java compile exit 0. API28 emulator runtime printed PASS API=28 native-library-absent old Android remains OpenGL. Final APK probe matches the exact NDK-stripped source artifact.
- Worktree: guard active P13-mpv-vulkan-capabilities; protected dirty paths remain untouched.
- Unverified: no API33+ physical device, real Surface/swapchain/AHB/MediaCodec playback, visual quality, performance or driver stability.
- Rollback anchor: f50734b37cfc749c61344d695d1b97c7726d7412; revert the task commit and remove the two probe assets.
- Next action: run final guard finish to commit and create the local recovery tag.

## Checkpoint 2：2026-12-02 — emulator-5556 实播验收

- `emulator-5556`：Android 9（API 28），测试包装载 ARM64；本地样片 `sintel-trailer.mp4`（H.264，854×480，52.208 秒）。`adb install -r` 后设备 `base.apk` 的 SHA-256 与 `f4bbd450eb06e9b3d960b3d6ce4b0ee32d55a64f` 对应的 Mobile ARM64 Debug APK 一致：`d3eefdcc01dcbbd753cf7f45d834be6edf4f2b5c490cfc40acc75f01d3479aa5`。
- 旧系统能力门槛：在 5556 的 Android 运行时单独执行生产能力判断（测试包不带探测库），输出 `PASS API=28 native-library-absent old Android remains OpenGL`；loader/device 均为 `0.0.0`，ordinary/MediaCodec import 均为 `false`。
- MPV 硬解：显式请求 Vulkan，实际 `opengl/gpu`、`gpuContext=android`；原生记录 `Using hardware decoding (mediacodec)`，提交首帧并播放到片尾。
- MPV 软解：显式请求 Vulkan，实际 `opengl/gpu-next`、`hwdec=no`、`gpuApi=opengl`；原生输出 `VO: [gpu-next] 854x480 yuv420p`。应用内「刷新」可重新起播（233 ms 处处于播放状态）；暂停时位置稳定在 917 ms，暂停中跳到 34,371 ms 后保持暂停，继续后前进到 36,413 ms。
- 单独观察：片尾发送 Android 媒体播放键后，在 8 秒观察窗口内仍是 buffering（未通过片尾重播该场景）；应用内「刷新」和播放中暂停/继续正常。此次未对照旧包，不能归因为 P13。
- 未验证：API 33+ 实际 Vulkan 1.2/1.3、Vulkan 初始化失败后的运行时 OpenGL 重试、Vulkan MediaCodec/AHB、DV5/DV7-FEL。API 28 验证的是初始化前能力不足的 OpenGL 路径。
- 验证后原应用偏好按 SHA-256 确认逐字节恢复；5556 保留本次验证的 APK，未清空应用数据、未更换其他测试包。原始日志和控制状态保存在本机忽略目录 `build/p13-5556/`（不入库）。

## Checkpoint 3：2026-12-02 — 5556 OpenGL 配置与固定占位图诊断

### 授权与边界
- 用户要求：在5556对比OpenGL配置并分析固定图片且不自动软解的原因。本轮为实测/分析，未授权也未修改产品默认配置、回退逻辑或原生资产。基线 `d0c0efc33fa3b3c8f92370f9208a380c1ce43c33`；仅本任务文档纳入提交，临时脚本、截图和原生日志位于忽略目录 `build/p13-motion-5556/`。
- 原样保留其他测试包。早期 `dumpsys media_session` 以包名前缀匹配，误匹配 `com.fongmi.android.tv.espsubproof`；相关样本作废。之后用 `run-as com.fongmi.android.tv am start --user 0` 直接进入本地播放、目标进程Lua原生属性和视频ROI截图，避免用外推进度或首帧日志代替画面证据。
### 方法与有效结果
- 同一本地 H.264 样片 `sintel-trailer.mp4`，OpenGL ES、速度1、无补帧；比较fast、此前建议的spline36/mitchell/ordered/correct-downscaling均衡档，以及仅mitchell降采样+ordered抖动的轻量档。输出原生的实际hwdec/vo/gpu-api/缩放/抖动/时间/暂停/EOF/丢帧选项。
- 每轮采7张屏幕图，对视频内部ROI（避开控制栏和时钟）计算相邻图像平均绝对差；这是运动抽样，不是帧率或呈现延迟测量。连续不同画面可以否定“整个采样区间固定图片”，不能证明每一帧都正常。
| 有效对照 | 实际路径/采样区间 | 抽样变化 | 输出掉帧变化 | 结论 |
|---|---|---|---|---|
| hard-fast-final | mediacodec + OpenGL/gpu；6.29–13.29秒 | 6对中5对明显变化 | 0→0 | 当前样片硬解能持续更新，未复现原报告的硬解永久固定图片。 |
| fixed-fast-repeat | 显式允许软解 + OpenGL/gpu；15.88–23.88秒 | 6对中5对明显变化 | 0→5 | 可作为同renderer的软件基线。 |
| fixed-light-repeat | 显式允许软解 + OpenGL/gpu；15.71–23.67秒 | 6对中5对明显变化 | 0→3 | 轻量档可运行；单次少2帧不足证明更快。 |
| final-fast | 显式允许软解 + 应用软解使用的OpenGL/gpu-next；15.54–24.58秒 | 6对全部变化 | 0→6 | fast在该路径有效。 |
- 辅助CPU按同一进程 `/proc/<pid>/stat` 增量估算（假设CLK_TCK=100，允许多核>100%，含截图/日志测量干扰）：fixed-fast-repeat约123.45%、fixed-light-repeat约124.68%；不能解释成设备GPU负载、能耗或显著性能差。之前均衡档样本负载/掉帧偏高，但不同场景段/异步历史位置恢复会影响数值。
- `fixed-fast`、`fixed-balanced` 初轮发生异步seek回5秒；`final-balanced`未进入规定取样窗口；`final-light`中途被历史位置恢复到44秒并播到EOF。这些均排除定量优劣比较。均衡档40个输出丢帧的日志也不作为公平性能排名。没有证据支持将上一轮均衡配置升级为默认。
### 固定占位图可证伪对照与回退原因
- 在应用仍按HARD创建播放器时，只有自定义配置强制 `hwdec=no`：`software-fast`里视频ROI除初始界面变化外连续5对完全相同，屏幕为纸飞机占位图；原生时间6.79→13.77秒、pause=no、EOF=no，但没有实际hwdec/视频帧率/掉帧属性。原生日志明确 `Software decoding fallback is disabled.`、`Decoder init failed for h264` 和 `Failed to initialize a decoder for codec h264`。这不是把“成功软解”误判成固定画面，而是复现了硬解策略与配置冲突导致视频解码器根本未打开。
- 只补 `hwdec-software-fallback=yes`，维持OpenGL/gpu和同片源，`software-allowed-fast`即出现 `hwdec-current=no`、24fps输入属性和连续不同视频截图。这个差分证实该禁用项确实阻止了软件解码器，而不是fast画质设置导致。注意：这是可控配置冲突，不等同于用户原始站源的硬件解码器驱动故障；原始故障未稳定复现。
- 应用硬解明确禁用原生软解：`MpvPlayerEngine.java:62–63,162–165,1078–1080`的HARD返回 `hwdec-software-fallback=no`；手动SOFT才返回yes。`MpvPerformanceSetting.java:99–104`的 `mediacodec,mediacodec-copy`两项都还是硬解。
- App软解自动入口 `PlayerManager.java:1424–1431` 限制 `isExo()`，普通MPV不进入。Vulkan→stable/OpenGL和Surface直出→GPU只是换输出，不能解决已在OpenGL的解码失败；`onPlaybackTimeout():424–432`也没有普通MPV软解恢复。
- `MpvPlayer.java:1443–1453`首帧信号仅是VO接受过队列帧，不是屏幕持续呈现；`PlayerManager.java:7604–7606`收到任何非IDLE状态（包括BUFFERING）就取消启动计时器；`MpvPlayer.java:3207–3222`主要在终止错误/加载失败才向上报告。连续画面停更但没有终止错误没有现成MPV恢复触发。
- 锁定MPV `cca559b41ceb0bb7731cf6ef2e1f33276cd30c42` 的 `video/decode/vd_lavc.c`：no映射INT_MAX，yes映射1；连续解码错误可计数，EAGAIN/成功帧/普通EOF语义不同。FFmpeg锁 `177f090e0503b7e013922ca903bde14b1c375f18` 的本地port-starvation补丁只检测输入无空位且输出EAGAIN持续≥750ms，不检测“成功返帧但纹理/画面不更新”。源码审计child run1/3，Lead已独立复读Java关键门槛。
### 推荐和后续边界
- 5556默认继续 `profile=fast`；不将spline36、correct-downscaling或重型shader加入全局默认。轻量自定义可选：在fast之后加 `dscale=mitchell`、`dither=ordered`、`dither-depth=auto`、`deband=no`；本机可运行但未证明视觉或性能普遍更好，故不自动替换。
- 固定图片先区分：视频解码器未打开、硬解输出不再更新、Surface保留旧帧、正常静帧、暂停/缓冲/EOF。不要仅靠相同像素、帧率元数据或外推时间自动软解。后续应给MPV增加按条目一次、保留位置/播放状态的错误或视频产出看门狗，并排除暂停/seek/缓存不足/EOF；这是未实施的产品修复，不以此次分析冒充已修复。
### 恢复和验收
- 偏好和mpv.conf逐字节恢复，SHA-256分别为 `353d8c36abc273b6c2b8952785848d05f1fd2897209c7d42fa02a6b07507cc47` 和 `941af30205752147c8ef4f1931a8d5dc15478fe3fcf5c8e3bd8fa788031b9282`；临时Lua/telemetry/control文件已移除，目标应用停止，其他测试包未操作。
- 原始证据：`probe.py`（一次性harness）、`accepted-summary.json`、`restored.json`及各轮 `result.json`/`telemetry.txt`/`frame-*.png`/`player.logcat`。未新增产品配置，未重建App/native。API33+、真实电视性能、原始站源硬解停画和自动软解修复仍未验证。
