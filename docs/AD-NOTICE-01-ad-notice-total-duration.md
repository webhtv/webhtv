# AD-NOTICE-01 去广告成功提示补充总广告时长

状态：已实现并完成定向验证 + 设备实测；PR #583 提示开关已窄适配并随 C-PR583-DEV1-INTEGRATION 本地合入 dev1（不推送）。

## 2026-12-04：PR #583 提示开关窄适配（ADBLOCK-NOTICE-583）

### Recovery anchor（当前）
- 目标：允许用户关闭广告拦截成功提示；默认开启，关闭后去广告、统计与既有文案/节流保持不变。
- 授权：用户在已给出的候选顺序后请求“下一步”，本轮仅执行第二项提示开关，不进入历史页焦点或其它 PR 功能。
- 基线：`feat/adblock-notice-toggle`、`feat/qr-render-and-manage-qr` 与 `feat/tv-history-initial-focus` 均从 `dev1@c66c14d3c5fdbe90f4d5cd88406d10cc72728da3` 独立创建；三项已保留原提交并本地集成。
- 保护：`.scratch-goal/`、`ProxyChunkedResponsePolicy.java`、`ProxyChunkedResponsePolicyTest.java` 及 guard 展开的 373 个初始脏路径；扩入本记录与总索引时，仅接纳本轮已产生的 11 个已知生产差异，原保护指纹一致。
- 状态：已合入本地 dev1 的 PR #583 选定功能 merge；双端编译及 54 项独立定向测试通过。本节源分支提交/tag 保留；dev1 集成提交 bbfa4affc75a7062f93a345609f3b5df5325851a；恢复标签 recovery/C-PR583-DEV1-INTEGRATION/20261204193900-bbfa4affc75a；未推送。
- 下一动作：无；可选后续为用户设备体验已合入开关。

### 来源与取舍

| 仓库/完整提交 | 处置 |
| --- | --- |
| https://github.com/AZHUZHITAN/webhtv / `091a5a494507ecd44f77577396621e520c399bdc`（Silent1566/webhtv PR #583） | 仅采用偏好、三通知出口、双端设置行与三语言标签；排除包名、版本、更新源及提示文案修改 |
| PR 审查冻结 head `56201b65372369c7b62e7d5e9817f7087877a83b` | 不整支合并、不整提交 cherry-pick；该 head 后的变化不在范围内 |

没有依赖/native/锁/二进制或网络协议改动。本任务沿用既有 AD-NOTICE-01，不另建平行计划文档。

### 设计依据与证据

访问日期均为 2026-12-04；源码和官方契约为 A 级，提交意图为 B 级。

| 证据 | 支持的结论 / 适用与限制 |
| --- | --- |
| 上游完整提交及当前差异：Setting.java、M3u8.java、ExoHlsAdblockDataSource.java、MpvHlsProxy.java | 偏好默认 true；通知闸门位于 recordBlocks 之后、shouldNotify 之前。不能把开关放到净化入口或统计之前 |
| 本地 Setting.java:893–917、Prefers.java:63–98 | 已有广告总开关带 generation，本次独立 key 不触发其 generation；沿用 Boolean SharedPreferences 存储，不引入第二套配置系统 |
| 本文既有时长格式化与 C53 修复、HlsAdblockNoticeTest、HlsAdblockPipelineTest | 保留“总广告时长”及分钟进位/未知时长行为，不复制 PR 中缩短文案的变化 |
| [Android SharedPreferences.Editor.apply](https://developer.android.com/reference/android/content/SharedPreferences.Editor#apply())；[AOSP android-15.0.0_r1 SharedPreferences.java:230–239](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-15.0.0_r1/core/java/android/content/SharedPreferences.java#L230-L239)（已读取实际源码） | apply 立即更新进程内值，异步写磁盘；不能把替身存储测试描述为真机强杀后持久化测试 |
| [PR #583](https://github.com/Silent1566/webhtv/pull/583) 及该提交说明 | 开关与 fork 发布身份修改捆绑，后者不属于此需求；既有评审已决定拆分 |
| 成熟实现/平台惯例：本地双端相邻 setAdblock/setAiAdDetection、Android PreferenceManager 的 SharedPreferences 通道 | 复用已采用的点击行、getSwitch、setText、主题 token 和持久化方式；不新增开关框架 |
| 论文/性能基准/设备专题 | 不适用：本轮没有新算法、调度、渲染、native 或性能主张；仅命中去广后的布尔通知门控。设备截图/遥控体验未验证，不外推已验收 |

### 方案比较与验收合同

- **不改**：保留不可关闭的 toast，无法满足所选候选能力。
- **原样合入来源提交**：同时改变包名/版本/文案，违反本地身份与时长文案合同，拒绝。
- **选定窄适配**：`ad_block_notice` 默认 true；双端设置增加同风格一行；三个出口先统计、再检查开关、再既有节流/提示。默认行为与此前一致。
- 开关只决定事件进入提示队列时是否发送；已入队的提示不撤销。不开新线程、不改播放或净化过程、不改数据库/权限/网络端点。每个有效去广结果只多一次已有偏好读取，不宣称测得性能改善。
- 必测：默认开；false/true 写回；三个出口关闭后仍统计且不调用通知/节流；重新开启仍按既有节流；切换不改变广告总开关及 generation；双端字段/资源编译。
- 新增设置行属纯加法，不调整既有布局/主题 token；本轮不声称设备视觉验收。任何后续样式调整需同场景视觉证据。
- 回滚：revert 本原子提交即可恢复无条件提示；残留偏好 key 无副作用。恢复标签由 `task_guard.sh finish` 创建，不推送。

### 验证记录（2026-12-04）

- 双 flavor Java 编译：LeanbackArm64_v8aDebug + MobileArm64_v8aDebug，通过；日志 `/tmp/adblock-notice-583-compile.log`。
- 新增 `AdBlockNoticeSettingTest`：8 项。隔离编译当前源码提取的 Setting/Prefers、三个出口及统计计数方法，运行实际 HlsAdblockNotice 文案/节流；内存偏好、通知队列、时钟与持久化等外部依赖使用替身。不是手写重复门控；提取要求签名唯一并保留完整方法体。
- 负对照：仅在临时副本移除三个门控，8 项中 4 项失败（HLS/EXO/MPV/IJK 在关闭时仍入通知队列）；默认值改 false 时 1 项失败；原逻辑 8/8 通过。日志 `/tmp/adblock-notice-583-verify.7z3huL/{no-gates,default-off,green}.log`。
- Lead 最终 Gradle 定向验证：每个 flavor 分别运行新开关 8、既有提示 8、HLS 净化 6、Exo 数据源 5，共每端 27 项、双端 54 项；failures/errors/skipped 均为 0。日志 `/tmp/adblock-notice-583-targeted-tests.log`；两个结果目录均仅有预期的 4 份 XML。
- 命令注意：Gradle 的 `--tests` 必须紧跟每个测试任务分别指定；首次组合命令只过滤最后任务，前一任务误跑全套并触发既有 `conscrypt_jni` 环境错误，已取消。纠正过滤后通过；没有修改依赖或弱化门禁。
- 最终命令：`bash gradlew :app:testLeanbackArm64_v8aDebugUnitTest <四类 --tests> :app:testMobileArm64_v8aDebugUnitTest <同四类 --tests> --offline --console=plain`。四类为 `AdBlockNoticeSettingTest`、`HlsAdblockNoticeTest`、`HlsAdblockPipelineTest`、`ExoHlsAdblockDataSourceTest`（以 XML 全限定类名为准）。
- `git diff --check` 通过；最终 scope/protected/staged 安全校验由 task guard finish 执行。
- 验证边界：未做新开关真机 UI/遥控/播放器端到端、强杀后磁盘持久化；旧章节的历史设备结果不作为本轮证据。仅添加既有样式的设置行，没有主题/旧布局重写。
- 风险处理：统计位置与节流窗口通过负对照测试锁定；保留原时长文案和广告总开关 generation；不带来源提交的身份/发布内容；未发现需扩大生产范围的回归。


## 恢复锚点（原时长功能历史）

- 目标（用户原始需求）：目前去广告成功后提示信息只包含了总切片数，现在再新增总广告时长。
- 验收标准：
  1. 去广告成功后的提示同时包含**广告片段数（切片数）**与**总广告时长**；
  2. 三条 HLS 去广通道（nano `/m3u8` 代理、Exo `ExoHlsAdblockDataSource`、MPV/IJK `MpvHlsProxy`）行为一致；
  3. 结构化规则通道与 legacy 兜底通道**都**显示时长（原实现只有结构化通道显示，兜底通道只有条数——这正是用户看到「只包含总切片数」的根因）；
  4. 时长未知（0/NaN/负数）时退回只显示条数，不出现「0.0 秒」误导；
  5. 两个 flavor 编译通过、定向单测通过、设备实测 toast 文案含时长。
- 分支/基线：`dev1`，任务起点 `fe1f725a12925b9d3ce84801f52c9d2a047e26b6`。
- 保护 dirty：任务开始时工作区干净，protected 为 0。
- 回滚锚点：本任务提交及其 `recovery/AD-NOTICE-01/*` 标签。

## 缺陷定位

原提示文案在三处各自内联（重复三份）：

```java
String message = clean.structured() && clean.removedDurationSec() > 0
        ? String.format(Locale.US, "已跳过 %d 个广告片段（%.1f 秒）", removed, clean.removedDurationSec())
        : "已跳过 " + removed + " 个广告片段";
```

关键判据是 `clean.structured()`。`HlsAdblockPipeline.apply` 在结构化规则未命中而 legacy 兜底命中时返回
`structured=false, legacy=true`，此时**即使 `removedDurationSec` 已经算好**（
`HlsAdblockPipeline.legacyRemovedSegments` 逐片累加 `durationSec`），文案仍走无时长分支。
设备侧日志可直接复现：`removed=2 structured=false legacy=true` → 提示只有条数。

## 方案

- 新增 `HlsAdblockNotice.message(int removedSegments, double removedDurationSec)` 作为唯一文案入口，
  三条通道统一调用；只要时长 > 0 就追加「总广告时长 X」，不再以 `structured` 为条件。
- `HlsAdblockNotice.durationText` 负责时长呈现：< 60s 用 `%.1f 秒`，≥ 60s 用「N 分钟 / N 分 M 秒」，
  避免长广告块显示成 `185.0 秒`。
- 文案格式：`已跳过 2 个广告片段，总广告时长 45.5 秒`（保留原有条数表述，用户已熟悉的措辞不变）。

## 变更文件

| 文件 | 变更 |
| --- | --- |
| `app/src/main/java/com/fongmi/android/tv/utils/HlsAdblockNotice.java` | 新增 `message(...)` 与 `durationText(...)` |
| `app/src/main/java/com/fongmi/android/tv/server/process/M3u8.java` | 改用共享文案入口 |
| `app/src/main/java/com/fongmi/android/tv/player/exo/ExoHlsAdblockDataSource.java` | 改用共享文案入口 |
| `app/src/main/java/androidx/media3/mpvplayer/MpvHlsProxy.java` | 改用共享文案入口 |
| `app/src/test/.../HlsAdblockNoticeTest.java` | 新增文案/时长/分钟进位/三通道契约测试 |
| `app/src/test/.../HlsAdblockPipelineTest.java` | 结构化与 legacy 两条通道都断言含时长 |
| `app/src/test/.../ExoHlsAdblockDataSourceTest.java` | 断言精确文案（原为 `startsWith("已跳过 ")` 弱断言） |

## 验证证据

### 定向单测（mobile + leanback 双 flavor，各 15 项）

```bash
bash ./gradlew :app:testMobileArm64_v8aDebugUnitTest :app:testLeanbackArm64_v8aDebugUnitTest \
  --tests com.fongmi.android.tv.utils.HlsAdblockNoticeTest \
  --tests com.fongmi.android.tv.utils.HlsAdblockPipelineTest \
  --tests com.fongmi.android.tv.player.exo.ExoHlsAdblockDataSourceTest
```

`BUILD SUCCESSFUL`；XML 结果：两个 flavor 均 `tests=6/6/3, failures=0, errors=0`（合计 30 项）。
其中 `everyHlsAdblockChannelUsesTheSharedDurationNotice` 为源码契约测试，锁死三条通道必须走共享入口
且不得再出现无时长的内联文案。

### 设备实测（`192.168.50.3:5555`，LIO-AN00 / Android 9，mobile debug 覆盖安装）

用设备自身 `/m3u8` 代理触发真实去广链路，读取系统 Toast 队列中应用提交的原文
（Android 会打印 `Toast callstack! strTip=...`）：

| 场景 | 清单广告片段 | 设备日志 `strTip` | 日志旁证 |
| --- | --- | --- | --- |
| 修复前（旧 APK） | 2 片 | `已跳过 2 个广告片段` | 截图 `/tmp/adnotice/before_legacy.png`，无时长 |
| 修复后 legacy 兜底 | 2 片 × (20.0 + 25.5)s | `已跳过 2 个广告片段，总广告时长 45.5 秒` | `removed=2 structured=false legacy=true` |
| 修复后 legacy 兜底（单广告） | 1 片 × 7.0s | `已跳过 1 个广告片段，总广告时长 7.0 秒` | `removed=1 structured=false legacy=true` |

调用栈确认文案来自本任务改动的入口：

```text
at com.fongmi.android.tv.utils.Notify.show(Notify.java:55)
at com.fongmi.android.tv.server.process.M3u8.lambda$recordAndNotify$0(M3u8.java:120)
```

结构化通道在设备上未命中（内置 `hls_rules.json` 的 `rules` 为空数组，接口规则为用户自定义 host 规则），
因此结构化通道的时长断言由单测覆盖：`HlsAdblockPipelineTest` 对 `outcome.structured()==true` 的结果
断言 `已跳过 1 个广告片段，总广告时长 7.0 秒`。

### 产物核对

安装后的 APK dex 中只剩新文案 `总广告时长`，旧的 `已跳过 %d 个广告片段（%.1f 秒）` 已不存在；
源码中 `个广告片段（` 残留数为 0。

## 影响与风险

- 仅改提示文案构造，不触碰净化判据、删除阈值、回退闸门、序号重写或统计写入，播放行为不变。
- 统计写入（`AdBlockStatsStore.recordBlocks`）与去抖（`HlsAdblockNotice.shouldNotify`）均未改动。
- 文案为硬编码中文，与三条通道原实现一致（原本就是硬编码字符串，未走 `strings.xml`），未新增本地化缺口。
- MPV 通道仅在「已产出有效删除计划」时提示，逻辑保持原样。

## C53 复评补充（2026-10-09）

`docs/C53-beta-merge-review-dev1-20261009.md` 的复评在**时长文案格式化**上发现 2 个真实缺陷并已修复（同一提交）：

- **F1 时长跨单位边界自相矛盾**：原 `durationText` 用未舍入的原值分档，`[59.95, 60)` 被格式化成 `60.0 秒`（负对照实测），与仓库既有约定 `AdBlockTimeFormatter.formatSeconds`（`59.96 → 00:01:00.0`）冲突。已改为「先按 0.1 秒粒度舍入再分档」。
- **F2 低于显示粒度仍显示「0.0 秒」**：本文件验收标准第 4 条要求不出现「0.0 秒」误导，但 `0 < d < 0.05` 的正值仍会走秒档并被 `%.1f` 格式化成 `0.0 秒`（负对照实测）。已改为显示粒度以下返回空串、退回只显示条数。

两条缺陷均新增锁定用例（`HlsAdblockNoticeTest` 6 → 8 项）；修复后双 flavor 定向用例 34 项、双 flavor 全量 JVM 套件（leanback 4131 / mobile 4969）零失败。上文「缺陷定位 / 方案 / 变更文件 / 验证证据」的设备实测结论不受影响（文案主体与三条通道接线未变）。

## 下一动作

随 `docs/C53-beta-merge-review-dev1-20261009.md` 一并提交、推送 `dev1` 并创建 `dev1 -> beta` PR（只创建不合并）。
