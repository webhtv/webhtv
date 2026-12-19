# C-TV-PERF-10 — 电视 Exo 新进程首访与同进程再播

## Recovery anchor

- 目标：同一设备、隔离 APK、离线 AVC+PCM 文件，比较五组新应用进程的首个 Exo 会话与同 PID 的新 Exo 会话。按真实输出帧验证并定位耗时区间；不改正式播放行为。
- dev4 基线 `3c9d14eeeeedf8ffef12cd0bd25515f79f810302`，守卫 `C-TV-PERF-10-cold-first-frame`，只改 `AssPrototypeActivity.java`（debug）、`Tv32PlaybackPerformanceDeviceTest.java`、本任务文档、索引；初始没有脏路径。仓外 `F:/temp/webhtv-tvperf/cold-first-frame-tv32`。
- 2026-11-30 12:07 CST 开工，目标 12:30–12:42：准备/构建 13–22 分钟，设备 5–8，核对封存 3–4。仅 emulator-5556、Android 9、ARMv7，原应用和设置不动。
- ARMv7 Debug 双包构建通过（2m56s，`PERF_ISOLATED_SOURCE=Tv32PlaybackPerformanceDeviceTest.java`）；离线协议接受 1 例、拒绝 5 类异常，无 ADB。构建签名、ABI、组件、两包散列和固定媒体均已核对，仓外 `verified-apks.json`，尚未装包。
- 首次预检拒收：5556 在 12:06:53 更新了原包字节，未安装或停包。只读核对 Android 9 / SM-N9700，当前包名、版本、单一 v2 签名与原先一致，主偏好可验散列，隔离槽为空，前台为桌面。以读回 `original-5556-current.apk` 的 SHA-256 `2c6d8bf139c29332e090c5a4ff394e8e67f14ac515b862750ec6e0acb98a274a` 作为本阶段新保护锚；不覆盖用户已装版本，重新检查 provider/UID 及包散列。
- 五组十次通过：五个新 PID，组内两会话同 PID、同解码器且真实出帧并解绑；原 APK 与主偏好散列均与本轮开始前一致，两隔离包清空。主实验达到事先设定的稳定首访差距门槛。
- 唯一下一动作：对 Exo 构造中的缓存会话、播放器构建，以及 `start` 到选轨通知再做窄分段；若不能稳定归因，不调整播放器、缓冲或解码器。

## 方案与口径

- C-TV-PERF-05 的 1700/358/368 ms 是同 instrumentation 进程内三次会话，不是冷/热对照；C-TV-PERF-06 的 3525 ms 来自不同长文件，也不能相减。选择同一打包资产 `assets/exo-ass/sample-fonts.mkv`（SHA-256 `2512e6905fd36fdc8fa7617a0b89ac13cff4c453cd9bbb6e61efde8a4d56a6a9`），不重编码、不连网、不启用字幕。
- 本地实际调用 `AssPrototypeActivity.java:76–104,146–149`，`ExoPlayerEngine.java:184–220,540–562` 和既有 `ExoDiagnosticCollector.java:189–207`。通过选择性 `profile_startup` 采集：引擎构造、绑定及准备 PlaySpec、同步 `start` 返回、视频选轨通知、视频解码器初始化通知/上报耗时、首帧回调。注册监听器仍在 Debug Activity，正式 Exo、依赖、媒体和渲染默认值不变。
- [Media3 AnalyticsListener](https://developer.android.com/reference/androidx/media3/exoplayer/analytics/AnalyticsListener)（2026-11-30，官方 API B；本地 1.11.0-alpha01-fongmi 的实际 ABI 优先）：选轨和解码回调是播放线程事件通知，可能排队且不必互相有严格顺序；解码器初始化上报是 create/configure/start 的合计。首帧回调和输出缓冲不是物理屏幕呈现。各回调使用宿主单调时钟，重叠阶段不加总归因。
- 不直接预建/保留播放器，不调缓冲、解码或画质；现有波动可能来自应用内首访、系统缓存或宿主负载。先用同一夹具做成对测量，比重复绝对毫秒值或把长文件看作冷样本可靠。没有上游移植、协议/UI/ABI 决策，无关联 PR、第三方实现或论文用于更改这一测量设计。

## 验收和解释规则

- 仅在原包 SHA、主偏好 SHA、隔离包两槽、签名、UID、32 位与测试入口核验通过后安装测试包。每组仅停止本轮拥有的隔离目标并确认没有旧 PID；新 instrumentation 中记录两个相同 PID 的新 Activity/引擎，组间 PID 必须独立。保留系统缓存、保留同一 app 数据沙箱，不把它称作开机冷机或端到端启动。
- 十次均需实际出帧（AVC 960×540、已播放、至少 3 输出缓冲、无错）、紧随其后的释放解绑，以及同一个视频解码器；采样丢失、归属或阶段无效则不纳入。人眼以外的端到端输入到上屏不是本指标。
- 预设解释阈值：5 对中至少 4 对的 `引擎创建开始→首帧回调` 新进程比同进程慢 ≥150 ms，才说这台模拟器存在稳定首访差异；否则只报告波动。即便出现差异，也只用重复的分段线索选择下一项，不修改生产代码，不外推真机。结束卸载本轮自有双包，独立读回原 APK 和包槽，主偏好按前后散列核实，无需导入备份。

## 5556 实测与裁定（2026-11-30）

单夹具隔离构建退出 0（2m56s）；本地 `tv32-start-fixture.init.gradle` 只选择 `Tv32PlaybackPerformanceDeviceTest.java` 的 ARMv7 debug 测试输入，不是全量 AndroidTest。两个 APK 签名及 SHA、相同 AVC+PCM 资产及入口见 `F:/temp/webhtv-tvperf/cold-first-frame-tv32/{build-tv32.log,verified-apks.json}`。解析自检接受 1 条成对样本，拒绝 5 类异常，无 ADB。

使用 `measureOfflineColdAndWarmFirstFrame` 和 `-e coldPair 1..5`，每次覆盖一组 `first/repeat`。同一视频解码器 `OMX.qcom.video.decoder.avc`；五次 instrumentation 各 1/1，五个独立 PID，10 次均实际解码输出并解绑。证据 `pair-{1..5}.log` 和 `sampling-audit.jsonl`；Lead 独立重读每对并核对进程、清理和当前原 APK。

| 组 | 新进程引擎创建开始→首帧 (ms) | 同进程新会话 (ms) | 成对差 (ms) |
| --- | ---: | ---: | ---: |
| 1 | 11025.1 | 354.9 | 10670.1 |
| 2 | 2309.0 | 629.2 | 1679.8 |
| 3 | 1072.8 | 350.5 | 722.3 |
| 4 | 1037.8 | 512.1 | 525.7 |
| 5 | 2373.2 | 445.2 | 1928.0 |
| 中位数 | 2309.0 | 445.2 | 1679.8 |

5/5 成对差均 ≥150 ms；最慢的新进程样本约 11.0 s，不剔除。各行（尤其成对差）由未四舍五入原值计算；成对中位差不是两列中位数相减。

- **构造和选轨前都有重复差距。** `new ExoPlayerEngine` 约 800.9 vs 23.3 ms（各列中位数），成对中位差 +762.7 ms；`start` 调用进入→选中视频轨的通知约 1437.6 vs 257.1 ms，成对差 +1058.4 ms。选轨通知→首帧成对中位差 −58.4 ms，不是稳定增加。不同阶段的中位差不可直接相加，回调可能排队，不等同某个单独调用的执行时间。
- 解码器上报初始化耗时成对中位差 +166 ms；第 1 组新进程上报 5068 ms，其他组不出现同量级。不能由这份样本把首访差距全归因给解码器，也不能用于认定低配真机表现、正式播放页 TTFF 或设置策略优劣。
- 隔离后未覆盖当前原包、未修改原设置或导入备份；原 APK SHA 再次核实为本轮新保护锚，主偏好前后 SHA 一致，两个临时包均已移除。未修改生产、参数或依赖；恢复标签 `recovery/C-TV-PERF-10-cold-first-frame/`。
