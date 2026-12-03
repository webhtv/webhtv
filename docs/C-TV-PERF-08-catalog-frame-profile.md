# C-TV-PERF-08 — 电视遥控浏览逐帧拆分

## Recovery anchor

- 目标：复用 C-TV-PERF-04 的 14×5 固定目录和 3×20 个 D-pad 动作，测慢帧发生在 UI 工作、提交阶段还是其他等待；只观察已有生产卡片回调及图片交付，不改应用行为。
- dev4 基线 `db2c28ea3fe6052e8c96802e6f972abc2581609e`，守卫 `C-TV-PERF-08-catalog-profile`。只改 `VodBrowsePerformanceDeviceTest.java`、本文与索引，保护零个初始脏路径。仓外脚本、分析和 APK 放 `F:/temp/webhtv-tvperf/catalog-profile-tv32`。
- 2026-11-30 10:27 CST 开工，估计 10:45–10:55：实现/构建 10–15 分钟，设备采样/清理 4–7 分钟，分析 4–6 分钟。
- 11:16 CST 接续：可选采样和仓外分析器已经就位；离线协议接受 1 个有效样本、拒绝 4 类异常。前次构建随会话中断，未生成候选包，设备未安装。已恢复同一增量命令，使用独立续跑日志，不复用旧播放 APK。5556 当时关闭；已核对 LDPlayer 的索引 1 配置为 SM-N9700/端口 5557，仅启动这个测试实例。
- 续跑构建成功（12m48s，单夹具 `VodBrowsePerformanceDeviceTest.java`）；原 5556 Android 9 已上线。仓外已核 ABI、两包签名和测试归属、provider 及 SHA-256：见 `build-tv32-resume.log` 与 `verified-apks.json`，尚未安装候选。
- 运行 1 已记录实际 20 次移动，但默认 Glide 探针无事件，整轮拒收；独立核对原包 SHA 匹配、隔离包已清理，脚本也确认主偏好前后相同。Glide 5.0.7 缓存 AAR 的 `RequestBuilder.listener` 字节码清空默认监听器列表，且 `ImgUtil.java:122–124` 正调用它。
- 修正仅在设备测试的 inflater 克隆中给卡片 `ShapeableImageView` 加测量子类，保持实际绑定、图像样式和 `super.setImageDrawable` 行为，记录位图赋值开始/结束，仍要求捕获实际事件。该观测不能区分缓存、磁盘或后台解码。Android 9 `LayoutInflater.java` 原码确认克隆允许合并 Factory2，且新 Factory 对特定组件先匹配，其他组件继续原厂。
- 运行 2 已完成：ARMv7 双包构建、签名与 5556 单用例全通过；三轮 60 次真实焦点移动与 1206 帧，偏好保护与隔离清理通过，未混入运行 1。
- 唯一下一动作：封存；如能在低配电视上复现同一慢帧，优先分清缓冲区交换与未归属等待，暂不改海报、布局、焦点或动画。

## 依据、边界与验收

- 本地源 `VodBrowsePerformanceDeviceTest.java:77–133,197–229` 已覆盖真实卡片绑定与活动窗口 `FrameMetrics`；`ImgUtil.java:112–138` 透传本地 data URL 给 Glide。沿现有时钟和场景，`catalogProfile=true` 才额外保存相对时间及回调范围；默认 `catalog-perf-v1` 输入与报表保持。
- [AOSP Android 9 FrameMetrics.java](https://android.googlesource.com/platform/frameworks/base/+/android-9.0.0_r1/core/java/android/view/FrameMetrics.java)（2026-11-30，源码 A）：实际 `DURATIONS` 的 UI 取样到 `SYNC_QUEUED` 为止，`SYNC_DURATION` 另从 `SYNC_START` 算。保留总时长未被公开阶段覆盖的残差，不把 RenderThread/GPU 提交计数当作实际屏幕呈现时间。AndroidX/Glide 不升级；位图事件只说明图片赋值在主线程何时发生、花了多久，不识别来源或后台解码。
- 不改目录与海报，避免将缓存/视觉变量加入同一实验。设备 `atrace --list_categories` 返回无 trace 目录，本轮不 root、开调试或修改系统。保留窗口 Phase 数据比只复测总 P95 更适合判断下一步；不因模拟器数据重做焦点、布局、图片策略或上游依赖。无可移植上游候选、PR/revert 或论文需要改变这个实验。
- 验收：每轮 20 次实际焦点移动、逐帧有效，三轮无溢出或丢回调。轮级统计与帧/绑定/交付三类记录交叉核对；划分总时长大于 33.333334 ms 的慢帧，比较独占阶段和绑定/交付是否落在对应 UI 工作区间。相关性不能证明因果，单一相同海报不覆盖真实网络。
- 只操作 emulator-5556；复用上阶段独立包标识，检查两包签名、ABI、instrumentation 从属、无共享 UID 或冲突 provider。设备仅装自有分离 APK；原 APK 和主偏好 SHA 前后一致，结束后独立核对两个临时包槽为空；不动备份和设置。仅测量，不作性能提升或真机结论。

## 5556 ARMv7 验收（2026-11-30）

- 隔离 Gradle 命令：`./gradlew.bat -I F:/temp/webhtv-tvperf/catalog-profile-tv32/tv32-catalog-only.init.gradle :app:assembleLeanbackArmeabi_v7aDebug :app:assembleLeanbackArmeabi_v7aDebugAndroidTest --offline --console=plain`。修正后 28 秒、退出 0，编译输入限定 `VodBrowsePerformanceDeviceTest.java`；不是全量 AndroidTest 验收。v3 脱敏解析自检接受 1 份合成数据，拒绝 4 种异常。

- 装置使用 `VodBrowsePerformanceDeviceTest#measureFixedCatalogDpadMovement` 与 `-e catalogProfile true`；既有 `catalog-perf-v1` 报表保留，用于交叉核对逐帧总数与分位数。新 `catalog-frame-profile-v3` CSV 记窗口、帧各阶段、卡片绑定区间和位图赋值区间（相对时钟，纳秒）。仓外 `instrumentation.log`、`sampling-audit.jsonl`、`tv32-catalog-profile-{1,2,3}.csv` 可复核。APK 内容及证书由 `verified-apks.json` 和采样审计固定。

| 轮次 | 动作 | 帧数 | >33.333334 ms | 帧总时长 p95 (ms) | UI 工作 p95 (ms) | 缓冲交换 p95 (ms) | 卡片绑定 p95 (ms) | 位图赋值 p95 (ms) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1 | 20 | 382 | 48 | 40.766 | 7.149 | 22.720 | 1.864 | 0.132 |
| 2 | 20 | 408 | 22 | 34.897 | 3.090 | 21.036 | 1.436 | 0.089 |
| 3 | 20 | 416 | 1 | 24.325 | 1.962 | 19.376 | 0.858 | 0.064 |

- instrumentation 1/1，回调无丢弃，无无效分段；每轮 85 绑定和 85 次位图赋值。71 个慢帧按该帧最长分段计：缓冲交换 28、未归属残差 18、UI 工作 14、UI 起始等待 11。57 个慢帧的 UI 工作区间没有卡片绑定重叠，14 个有重叠；这不排除绑定在特定慢帧有贡献，也不能证明任何一段决定 GPU 完成或屏幕呈现。
- 单一相同的合成海报仅测到测试 View 的位图赋值，不能当作网络、缓存来源或后台解码成本。三轮波动较大，不把本次与旧 v1 报表当成优化 A/B。保持生产代码不变，不外推低配真机。
- 脚本核对原 APK 和主偏好文件 SHA 前后不变，Lead 独立复核原 APK 哈希、两个隔离包槽为空，并重新计数三份 CSV（60/1206/71）；备份未导入，其他设备没有被用于采样。本地恢复标签 `recovery/C-TV-PERF-08-catalog-profile/`。
