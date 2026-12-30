# P-HEVC-20261230 — MPV ARM64 HEVC Main10 边缘滤波优化

## Recovery anchor
- 目标：不靠跳帧，验证 HEVC 10-bit SAO 边缘滤波的 ARM64 NEON 加速。2026-12-30 用户授权：上游先测后提交并推送，dev1 合并再测。
- 基线：Silent1566 `3ac09ad6a697977334f9e056f341d545b7dbcdca`，dev1 `b45e21ad252ed390f80d4537c662b7f7b16f3b88`。两仓起始干净。仅选定 MPV 解码库，保留原生命名隔离和所有硬解、回退、色彩及播放器设置。
- 进度：已完成上游构建、设备逐像素、逐帧与应用播放验收。涉及 `scripts/build_mpv_native.sh`、`scripts/test_hevc_sao_neon.sh`、`scripts/tests/hevc_sao_neon.c`、`third_party/patches/ffmpeg-hevc-sao-neon.patch`、ARM64 `libmvcodec.so` 与构建记录。发布后 dev1 通过双亲合并复验，不移除其 P5 适配。

## 评审与准入（2026-12-30）
- Exo：`ExoDv5GpuRenderer` 走 MediaCodec 与 GPU，`ExoUtil` 的 nextlib 软解降载可跳过所有环路滤波。当前 Media3 1.11.0-alpha01-fongmi 具有定制 Matroska RPU 透传；[1.11.2 发布说明](https://github.com/androidx/media/blob/1.11.2/RELEASENOTES.md)没有证据表明直接替换能解决这条 MPV 软解瓶颈，不改 Exo 制品。
- 不改：锁定的 [FFmpeg 9.0.1](https://github.com/FongMi/FFmpeg/blob/177f090e0503b7e013922ca903bde14b1c375f18/libavcodec/aarch64/hevcdsp_init_aarch64.c#L323) 对 Main10 边缘滤波使用 C。`libavcodec/hevc/filter.c:880–904`：SPS 未启用 SAO 或解码策略跳过滤波时不经过此路径。旧的两段 5561 HEVC 压测片均未启用 SAO，不能测此优化。
- 全量更新：新版 [MPV](https://github.com/FongMi/mpv/blob/37da869384c82c30f5c59d12db392916558a887e/video/decode/vd_lavc.c#L684) 仍排除 copy 映射。FFmpeg 9.1 还改动了 h26x 其他接口，整体替换会扩大 AVS3、MediaCodec、FEL 和 ABI 回归面。
- 选取 [FongMi FFmpeg 9.1](https://github.com/FongMi/FFmpeg/tree/6ce72d7d1b3fc03850fb07df8ac6443e92825e56/libavcodec/aarch64) 中独立的 10-bit HEVC SAO edge 路径，保留原有 8/12-bit、VVC 和非 ARM64 分支。只比对以上锁定树中的算法、声明和注册，不合并分支。源码与 [checkasm 用例](https://github.com/FongMi/FFmpeg/blob/177f090e0503b7e013922ca903bde14b1c375f18/tests/checkasm/hevc_sao.c) 为直接证据，按 [HEVC 规范](https://www.itu.int/rec/T-REC-H.265) 的样点自适应补偿语义与旧实现交叉验证。无新格式、协议、API 或硬件准入决定，外部论文、PR 标题及跨设备跑分不能替代像素验证。
- 验收：四个方向、偏移与裁剪边界、宽高与填充，NEON 对照原算法；5561（HD1910、API 28、x86_64 + Native Bridge）核对有 SAO 的 Main10 解码结果、应用真实出帧/进度和回退，不把局部计时当真机整体帧率。双 ABI、依赖、导出与 APK 入包核验，dev1 合并后复测。若不一致或回退失效不推送，回滚按 guard 标签定位原子提交并 revert。

## 构建与验证

- 原生构建以 [构建说明](../third_party/mpv-native-build.md) 为准。仅覆盖已有 FFmpeg `libavcodec`，不改变架构、锁、Kotlin/Java、渲染及媒体封装；既有补丁按原顺序全部重放。`libavcodec/aarch64/Makefile` 已编译 `h26x/sao_neon.S`，仅向 Main10 `sao_edge_filter[0..4]` 分发；`filter.c:274,339` 按向上取整的 8 像素块分组。上游的 16 字节整向量读取已收窄为五个 `int16_t`；10-bit 的 offset scale 为 0。
- 主机 Linux x86_64，NDK 29.0.14206865 / API 24。以锁定修订归档、仓内 override 和构建框架逐目标准备 ARM64 prefix，未把整套库覆盖回仓。FreeType 用官方镜像 `0a0221a1347e2f1e07c395263540026e9a0aa7c7`，GNOME 原站 TLS 失败，libxml2 用 [官方镜像同版标签 v2.15.3](https://github.com/GNOME/libxml2/tree/c94eb0210183b9d7cb43f8e7fddc6be55843ef49)，归档 SHA-256 `c1df055aa0b53ee525554313f527380a75379e1bd8978defd7683a3c16e0136e`，不声称与原站压缩包字节一致。libxml2 用于格式库，未替换 `libmvformat`。mbedTLS 构建使用系统 Jinja2 3.1.6 与 jsonschema。
- `build/p-hevc-20261230/` 存放本地日志。旧源码缺两个 Main10 符号；初选代码未通过五项偏移检查。修正后 `bounded-sao.log`：20,736 组、四方向、宽 1–64、9 种高度和边界填充全部匹配锁定 C 模板。64×64×2048 六轮中位数 C 28.802 ms、NEON 4.381 ms，仅为该滤波函数。
- `abi-final.log`：原、新库 178 个动态导出与 SONAME、依赖集合一致，LOAD 对齐 16 KiB；设备枚举 534 个解码器完全一致。`LC_ALL=C` 与 NDK `llvm-readelf` 核对双 ABI 和 Vulkan shader 合约；不使用本地化 GNU 输出解析。ARMv7 不重建、不改包。
- 5561（API 28，ARM64 原生桥）对照夹具：`testsrc2` 1280×720/24，24 s，x265 Main10 CRF 22、veryfast、`sao=1:selective-sao=0`，SHA-256 `08c278e35094a6b51aaf666b48ec01b05724323a51e756aa8df4e38f813c1b7e`。前两秒 50 个亮度与色度 SAO 标志均为 1。4 线程 HEVC 软解，不跳过滤波；旧库、新库和主机 framemd5 全 576 帧有效 YUV 样点一致（只取十六进制校验列，每行 LF，SHA-256 `f11b9d50fa688da916402ab0b72b18c1b5a251055353092ea5a9606c2fdeee6b`）。
- `com.fongmi.android.tv` Mobile ARM64 debug APK `418f56ce3a80377ac548aee5ee4da53a7bc595147a351fc30b7e55bdde4a8d20` 安装一致，`/proc` 映射及解包库与候选匹配。旧包的已配置推送站拒绝 file 直推，改用同机回环 HTTP 提供相同文件；旧包和新包均出帧。新包硬解尝试失败后仍持续播放；`up-sustain`：4979→7943→13992 ms，SurfaceFlinger 5.25 秒 127 次呈现，24 fps，两个观测窗口输出丢帧累计 73→73、解码丢帧 0、同步差 0 ms。另一次播放到 23917/24000 ms。不能由局部滤波加速推断无起播掉帧。
- `up-dv5`：480×270 12 fps 合成 P5 标签回退样片，硬解转 `decode=software`、`VO: [gpu-next] ... yuv420p10`，5407 ms 重新缓冲后推进到 12003 ms，返回首页进程存活。既有 libplacebo 未启用 LittleCMS 2；不以模拟器验证真实 RPU、HDR 色准、Vulkan、麒麟性能或 4K60 达标。`MpvDv5PlaybackPolicyTest` 等四组移动端策略测试共 47 项。
- 吞吐对照（`speed-test.log`、`warm-run.log`）：四线程，无跳帧、不计哈希、无渲染。冷启动每库三次，旧/新中位 4027.6/4662.8 ms；按新旧旧新各进程连续四遍，剔除首遍后每库六次，旧/新中位 3520.3/3497.85 ms，范围 2980.9–6742.0 / 3083.5–3864.8 ms。冷启动有变慢样本，预热差异小于波动；只认定滤波内核耗时降低和解码一致，不宣称整片变快。
- 交付门禁：仓库不变量、34 项验证工具回归、范围检查通过。Gradle 首次增量压缩资产失败，单独 `:app:compressMobileArm64_v8aDebugAssets --rerun` 后装包成功。回放采样末尾的瞬时窗口焦点查询为空，独立 `dumpsys activity` 确认已返回 HomeActivity、进程存活，不将失败的采集命令当作通过。
