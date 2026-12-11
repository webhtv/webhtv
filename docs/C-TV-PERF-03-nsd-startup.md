# C-TV-PERF-03 — 把电视 NSD 冷初始化移出主线程

## Recovery anchor

- 用户授权仅在 5556 上按阶段自行优化、验证电视 32 位；本单元不改对外接口、权限、发现协议、站源或首页。
- dev4 基线 153ddab1a62082d4a988754db73fc17874abb023，标签 recovery/C-TV-PERF-02-startup/20261129172550-153ddab1a620；开始时工作区干净。独立守卫 C-TV-PERF-03-nsd：NsdDeviceDiscovery.java、NsdDeviceDiscoveryTest.java、本记录、任务总索引；无受保护的已有脏文件。
- 完成标准：5556 ARMv7 三样本中，NSD 不再长阻塞主线程且实际成功注册；停止、失败、重入无迟到注册或双重注册；Mobile 路径不变。验收后原子提交并创建恢复标签。
- 01:29 CST 起估 25–40 分钟（01:54–02:09）：设计与测试 10–15 分钟，构建/采样 10–20 分钟，验收 5 分钟。01:42 已取得旧实现红灯（7 项中 5 项失败，均为新增调度类缺失；原 2 项通过），实现及类型化测试已接上，尚无 5556 应用动作。
- 证据目录 F:/temp/webhtv-tvperf/nsd-stage-tv32；原 APK 副本匹配 9d7195e65f813cc169e2d7670ec676eaaf0c36e90e49d65f330527a89508160c。采样器干跑 15.050 秒，原协议过滤 2 正/9 负与 NSD 提交/成功回调过滤 2 正/4 负通过，尚无候选数据。
- ARMv7 绿灯 21/21、无跳过，单 APK 与签名/入口通过（2m36s，green-tv32.log、四个 JUnit XML、candidate-identity.txt）；候选 SHA 130b943e0566967973b1fcc8ff056e5d70895c6e8754b910e7daf3cb9bb3ff20。Lead 已确认 App 只有原 register/unregister 两个调用，实例发现不改。
- 5556 采集 run1/3 在准备启动后约 105 ms 检查本包 HTTP 端口即未监听；此时未启用调试、正式样本 0 个。App 停止/启动后仍需经过原有延迟启动，AM 返回不等于诊断接口 ready。原 APK 哈希及两个未设置调试键已独立核验；证据 sampling-audit.txt / setup-am.txt。
- 01:48 CST：run2/3 干跑及本包诊断 HTTP 有界就绪检查通过（615 ms），三次同条件冷进程、42 条启动阶段和 6 条 NSD 记录均通过冻结门槛，5556 原包与两个偏好键已经 Lead 独立复核恢复。
- 唯一下一动作：用 task guard finish 原子提交与建恢复标签；下个阶段独立选择电视遥控浏览的代表路径建立基线。

## 决策与证据（2026-11-30）

| 来源（实际读取） | 结论与限度 |
| --- | --- |
| 本地 App.java:309–366,383–396、NsdDeviceDiscovery.java:26–65,170–172、AppExitCoordinator.java:21–31（基线同上） | 只有 App 后台服务启动/停止调用注册/注销。注册占用主线程；完整退出在关闭 Server 前注销；端口、名称、类型、错误降级和原 listener 是契约。实例 start/stop/resolve 供客户端发现，不改。 |
| Task.java:27,100–102；Util.java:420–424 | 可复用既有应用后台执行器；设备名只读取 Build 字段。 |
| [AOSP API28 SystemServiceRegistry](https://android.googlesource.com/platform/frameworks/base/+/android-9.0.0_r1/core/java/android/app/SystemServiceRegistry.java#416)、[NsdManager](https://android.googlesource.com/platform/frameworks/base/+/android-9.0.0_r1/core/java/android/net/nsd/NsdManager.java#480)，固定 android-9.0.0_r1，直接读源码（A） | 首次 getSystemService(NSD_SERVICE) 创建 NsdManager；init 另起 HandlerThread，但调用线程在 mConnected.await() 等待连接。registerService 和 unregisterService 走异步消息。测得阶段包含这些步骤，不能把全部耗时精确归给某一行。 |
| [Android NSD 指南](https://developer.android.com/training/connect-devices-wirelessly/nsd)（官方 B）、[AOSP NsdService](https://android.googlesource.com/platform/frameworks/base/+/android-9.0.0_r1/services/core/java/com/android/server/NsdService.java#427)（A） | 成功用 RegistrationListener 确认，注销传同一 listener。5556 可读系统 servicediscovery，回调成功不证明其他物理设备可达。 |
| [C-TV-PERF-02](C-TV-PERF-02-startup-measurement.md) / lead-tv32-baseline.json（同机 A） | 三次 15.050 秒窗口，background.nsd 主线程占用 210.980 / 211.372 / 214.783 ms，后台总中位 292.627 ms，均发生在首页 after_predraw 回调后，不是 TTID。 |

采用已有系统 API，不移植外部项目、依赖、二进制或协议。没有相关待合并 PR、issue 或 revert；学术参数与本次线程占用无关；使用同版平台实现、官方指南和本机基准作决策，不以其他产品的异构数字作判断。

- 不变/沿用平台直接取得 manager 再注册：协议不变但在老 API 上稳定阻塞调用线程。
- 整段注册/注销放到新串行线程：可移走平台操作，但会改变退出所有权并引入队列与线程税；不采用。
- 选择：仅 Leanback 以既有任务执行器准备 NSD manager，仍由 App 主线程交付原注册和注销。Mobile 同步路径、客户端发现、播放器都不动，不增加永久线程、依赖、权限或包体资源。

## 已验证结果：5556 TV32（2026-11-30 01:48 CST）

候选/基线同 Leanback ARMv7 Debug、5.6.0/560、同证书，无依赖/权限/配置变化；候选 130b943e0566967973b1fcc8ff056e5d70895c6e8754b910e7daf3cb9bb3ff20，构建 153ddab1a62082d4a988754db73fc17874abb023+dirty；基线 C-TV-PERF-02。原实现红测试 7 项中 5 项预期失败（调度准备类尚缺），原两测试保留。候选 ARMv7 定向 21/21、无跳过，同一离线任务成功构建及验证 v2 签名（2m36s）。实例发现/停止/解析段与原实现一致，App 启停调用位置不改；Mobile 仍同步获取，未运行 Mobile 设备测量。

三次正式窗口 15.070/15.050/15.050 秒，各 14 条启动协议、原有 13 阶段加首页 post-predraw marker，各有一条主线程提交、一条 Android 注册成功。运行 PID 25099/25407/25711，启动事件、时间窗、日志及结束进程一致。Lead 独立解析五项门槛全部通过：

| 指标（ms） | 基线中位数 | 候选中位数 | 候选最小–最大 |
| --- | ---: | ---: | ---: |
| 后台服务中的 NSD 同步主线程占用 | 211.372 | 0.929 | 0.830–1.636 |
| NSD 实际提交主线程占用 | 原含在上一段 | 0.273 | 0.245–0.277 |
| 后台服务总耗时（首页 post-predraw 后） | 292.627 | 85.527 | 81.468–89.773 |
| 应用入口到首页 post-predraw | 815.475 | 782.445 | 673.265–841.439 |
| 提出注册到系统注册成功 | 无单列 | 1014.637 | 1014.175–1106.421 |

后台服务中位约少 70.77%。实际提交仍在主线程，取消和重入通过定向队列测试。没有把注册排队算作注册成功、没有把 post-predraw 当作物理首帧或权威 TTID。原始 AM TotalTime 组间口径波动（基线小于 Java 首页创建分段），另以系统进程启动事件和单调窗口对齐复核：近似从进程事件到首页回调中位 2369→2387 ms，样本区间分别 2257–2458、2129–2745 ms，差异小于时钟对齐误差与实测波动；因此不声称端到端启动变快或变慢。API28/x86 ARM 转译、Debug 及三样本也不代表低配真机，单设备无法证明跨设备可发现性。

run1 准备检查发生得早，未采正式样本；run2 仅在证明同一 UID 的诊断 HTTP 200 后才启动正式采集。原包 9d7195e65f813cc169e2d7670ec676eaaf0c36e90e49d65f330527a89508160c 和 debug_log/debug_log_categories 都不存在，Lead 独立读回；原偏好非目标字节不变，无卸载、清数据、清 logcat、其他包或设备。证据 F:/temp/webhtv-tvperf/nsd-stage-tv32：red.log、red-nsd.xml、green-tv32.log、candidate-identity.txt、attempt2/{run*-am.txt,run*.log,run*-nsd.log,lead-tv32-nsd.json,lead-acceptance.json,sampling-audit.txt,lead-rollback.txt}。

## 实施和验收

- 生产范围仅 NsdDeviceDiscovery.java：准备去重；退出使排队或未交付的结果失效；失败可重试；旧完成/回调不能写新状态；真实提交时再次读取端口；注销用原 listener，避免退出时冷查询。
- 测试 NsdDeviceDiscoveryTest.java：保留原异常覆盖，用可控 Task/主线程队列验证不内联查找、准备去重、查询前及交付前取消、失败恢复、退出后重入。先见红再绿。
- 复用调试与 SYSTEM 分类开关，固定字段单列主线程真正提交耗时及成功回调，不记录服务名、地址或设备标识。background.nsd 仍测 App 同步占用，不把异步等待算 CPU 改善，也不把提交当实际成功。
- 5556 同版本/证书/Leanback ARMv7 Debug，三次相同 cold-process、15 秒窗，每次有注册成功证据（准备启动不计）。预先门槛：NSD App 占用中位 ≤20 ms、真实提交中位 ≤20 ms、后台总中位 ≤204.8 ms（比 292.627 ms 至少少 30%）、入口→after_predraw 中位 ≤890 ms（基线上界）、每次成功回调自请求 ≤3500 ms。阈值仅用于本机受控样本；不能外推真机。
- 最窄验证：ARMv7 NsdDeviceDiscoveryTest、StartupTrace/Test Wiring 和原预热测试，单一 Leanback ARMv7 Debug APK；设备采后独立确认原 APK 及两键状态恢复。已验证的原包和偏好为设备回退；源码原子单元可回滚至 153ddab1a62082d4a988754db73fc17874abb023，保留诊断基线。
