# C-TV-PERF-19 — 普通详情跳过有标题剧集的备用编号

## Recovery anchor

- 目标：在相同普通 T4 双线路两组各 80 集且有标题的剧集夹具，对比原始无条件格式化与延迟备用格式化，单独测 `Vod.setFlags()` 与 `Source.parse()`，以真实可聚焦时间裁定。
- dev4 基线 `573c9b4c134f285de04ee76e354d23f8e4bcd73c`；守卫 `C-TV-PERF-19-episode-title`。只有 `Flag.java`、新增标题测试、临时 `SiteApi`/`DetailEpisodeProbe`/`TvDetailReadinessDeviceTest` 和本文；保护已有 C16 文档及总索引。仓外 `F:/temp/webhtv-tvperf/episode-title-tv32` 存 APK、日志、源码与还原清单。
- 2026-11-30 16:13 CST，目标 16:33–16:47。仅 emulator-5556 的独立 ARMv7 隔离双包，不改用户原包和设置。
- 旧实现红灯有效：两项实际语义测试通过，仅无条件生成备用编号的边界按预期失败；无错误或跳过。已做最小表达式候选，两个版本分别存仓外。
- 候选定向回归 23/23 通过（`green-tv32.log`），不含测量开关；离线协议 12 条有效、4 类拒收、相等数据不误判。已用散列清单临时安装同包 A/B 源码。
- 同包单夹具 ARMv7 构建通过（52 秒），签名、包身份与固定媒体通过；临时测量路径按 SHA 复原/删除，app 内只剩干净候选和新增回归。
- 六对全部实际聚焦并取到正确的第二集：回包→聚焦 6/6 更快，成对中位提前 31.4 ms；线路展开 5/6 更快，成对中位提前 13.1 ms。达预设门槛，保留最小 Flag 表达式与回归。CPU 来源段不是此次改动；进页全程未证明提速。
- 唯一下一动作：对照普通长剧集时先验证重复项检测的成本，明确保留标题+地址和首次出现顺序；证据不足则不继续改，不调播放器。

## 依据与裁定

- [C18](C-TV-PERF-18-detail-delivery.md) 的 `Vod.setFlags()` + `Source.parse()` 合计中位 100.1 ms；并未定位无条件数字格式化占多少。`Flag.java:101–108` 对每个输入项先 `String.format(Locale.getDefault(), "%02d", i + 1)`，仅缺分隔符或原始标签为空才使用。`Episode.java:260–263` 比较标题与 URL 去重，顺序不改；原始全空格标签只 trim 不补号，地址中追加 `$` 与括号内 `#` 保持。
- 比较保留原样、只将 `String.format` 放入备用分支、改变拆分/去重/缓存或来源处理。不改来源、格式、集合和任何外部契约，只选稳定 Java 条件表达式的单支求值（[JLS 15.25](https://docs.oracle.com/javase/specs/jls/se21/html/jls-15.html#jls-15.25)）；不适用上游移植、ABI、安全协议、论文或外部候选。以实际旧表达式、Locale 及现有 Flag/Episode 回归为准。
- 红/绿：显式标题/原始空与空格标签、无分隔符、默认 Locale、URL 与顺序去重等行为；源门禁捕捉无条件格式化。设备 A/B 使用同一测试 APK，热身后六个镜像次序配对，真实第二集焦点、遥控 OK 和对应媒体访问，未启用时默认跳过。只有成对中位聚焦改善 ≥20 ms、至少 4/6 更早聚焦且至少 4/6 线路展开更快才保留。否则按预设撤回，保留证据，不把开销减少自动称作页面提速。
- 四个 app 临时路径按散列在运行前恢复或删除；不提交对照开关。仅安装已签名、归属和 UID 合格且原位为空的隔离包，前后比较原 APK/主偏好，结束核对两槽清空。Lead 复算原始记录，基本语义与保护不为门槛让步。

## 5556 对照结果与保留裁定（2026-11-30）

- 旧实现的两个行为测试通过，只有“显式标签不应格式化备用数字”源检查按预期红灯。最终无临时探针的候选执行 `:app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.bean.FlagEpisodeTitleTest --tests com.fongmi.android.tv.bean.FlagMergeEpisodesTest --tests com.fongmi.android.tv.bean.EpisodeVersionIdentityTest --offline`：23/23、无失败、错误或跳过。其他变体未另测。

- 同一个已核验 ARMv7 隔离构建（52 秒，仅 `TvDetailReadinessDeviceTest.java`）执行每臂一次热身与六个交错对照组，真实两线路各 80 集，每组确实聚焦第二集、OK 只选对的媒体。1/1 instrumentation、12/12 有效；未启用参数得到 `-4`，无采样。离线门禁接受 12 样本、拒绝 4 种错误且相同臂不被误判为改善。原始证据 `F:/temp/webhtv-tvperf/episode-title-tv32/{red-tv32.log,green-tv32.log,build-tv32.log,verified-apks.json,instrumentation.log,sampling-audit.jsonl,default-optout.log,probe-sources/receipt.json}`。

| 指标 | 原分支中位 (ms) | 候选中位 (ms) | 对内提前中位 (ms) |
| --- | ---: | ---: | ---: |
| `Vod.setFlags()` 线路展开 | 61.6 | 45.4 | **13.1** |
| `Source.parse()` 后续来源处理 | 1.3 | 1.0 | 0.4（不改） |
| 开始回包 → 第二集实际聚焦 | 184.6 | 145.8 | **31.4** |
| 启动 Activity → 第二集实际聚焦 | 1190.8 | 1200.7 | −10.9（未证明改善） |

真实聚焦配对差 2.5 / 15.4 / 46.0 / 72.2 / 102.2 / 16.7 ms，6/6 提前、成对中位 ≥20 ms；线路展开 5/6 提前，符合预先条件。用户可感知的证据只覆盖开始回包到选择就绪，在模拟器上对详情页完整进入时长没有提速证明；也不等同于真实站源、低配真机或首帧性能。从开始回包计时，并非客户端已经读完。中位差基于逐对差，不能按前两列直接相减。该夹具的来源处理小不能外推需要展开的外链。

- 最小变更只把现有 `String.format` 移到未命名分支，原 Locale、原始空/空格标签语义、URL、分隔、相等规则和去重顺序不改。临时控制、`SiteApi` 探针、helper 及设备测试全部复原/删除；最终只提交 `Flag`、标题回归和本文。脚本核对原 APK 与主偏好散列前后一致；Lead 独立读回原 APK、两个隔离槽为空，复算配对并确认 app 影响范围。保护的 C16 两文件不变，未导入备份、未推送。本地恢复标签 `recovery/C-TV-PERF-19-episode-title/`。
