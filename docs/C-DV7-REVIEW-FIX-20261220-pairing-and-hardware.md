# C-DV7-REVIEW-FIX-20261220 · DV7 合轨证据与硬解选择器修复

## Recovery anchor

- 目标/授权：用户要求上游问题先在 `/home/maple/orca/workspaces/webhtv/dottyback` 修复，再合回 dev1；不推送。上游分支 Silent1566，基线 `840f2027336a37bdc4e7878f190d6c44d1f62d28`；初始工作树干净。
- 范围：DolbyVisionDualLayerJoiner.java、ExoUtil.java、对应 DolbyVisionDualLayerJoinerTest/ExoVideoHardwareDecodeTest、本记录和活动台账；guard upstream run 1。不改依赖、锁、native、UI 或其它播放器契约。
- 完成：独立复审 dv7-review run 1 发现两处新回归，run 2 验收通过（0 阻断）；最终字节精确复验通过（双端合轨+选择器定向测试、仓库不变量、34 项脚本单测及 checkpoint 校验全绿）。未验证编辑：无。
- 验收：显式 EL-only P7 才合轨，独立/缺配置轨不丢失且字节保持；ON/OFF 硬解仅选可用硬件、PREFER 保持完整列表、低 API DV 查询先拒绝；双端定向测试与仓库脚本检查通过。
- 风险：无真实 DV 硬件点灯/色彩/FEL 解码主张。既有非 DV 软件 P7 路由和下游完整设备测试旧 API 错误不在范围。下一步：task_guard finish 原子提交并合回 dev1（不推送）。

## 方案与一手依据（2026-12-20 CST，修改前）

| 选项 | 影响 | 裁决 |
| --- | --- | --- |
| no change | 清晰独立 HEVC/P7 轨也可能误合并；ON 接受软解抢先 | 不选 |
| 未修改升级实现 | 已由源代码及红测证实判断证据不足；下游已有硬解契约会回退 | 不选 |
| WebHTV 窄适配 | 只接受有效 P7 csd-2 flags6（RPU+EL、无BL）；恢复仅 PREFER 绕过硬件筛选 | 采用 |

- 引入提交：[25ca988a2fae4bb573bcc40f042dc5e0fc14402b](https://github.com/webhtv/webhtv/commit/25ca988a2fae4bb573bcc40f042dc5e0fc14402b)，`DolbyVisionDualLayerJoiner.java:107-128` + `DolbyVisionP81ExtractorsFactory.java:597-669` 原仅凭 MIME/分辨率把两轨合为一轨（A级代码证据）。
- 记录格式：冻结 `840f2027336a37bdc4e7878f190d6c44d1f62d28` vendored media3-common sources.jar 的 `CodecSpecificDataUtil.java:615-623,692-710` 定义 byte3 bits2/1/0=RPU/EL/BL，csd-2 容纳 DV 配置；media3-extractor sources.jar 中 `DefaultTsPayloadReaderFactory.java:225-237` 与 `H265Reader.java:346-350` 保留 TS descriptor CSD（A级）。
- 原有双层配置测试 `DolbyVisionDualLayerJoinerTest.java:330-344` 的 `{1,0,14,0x36,0x60}` 已明确 EL+RPU、BL另轨；ffprobe 对设备既有非商用 `/tmp/dv7-5561-fixtures/p7-dtdl.mp4` 和 `p7-dual.ts` 均报告 RPU=1/EL=1/BL=0。不把仅分辨率/缺 CSD 猜测为依赖关系。
- 解码器：本任务只将 `ExoUtil.getVideoCodecSelector` 的全列表提前返回从 `mode != OFF` 收窄为 `mode == PREFER`，保留前置 API DV 门及后续无硬件时由 fallback 开关控制的平台软解。下游 `3f861ac85aab921c37914c90953765984d753c69:ExoUtil.java:1529-1547` 已有该契约，集成 HARD+fallback 映射 ON，不能让 ON 绕过（A级）。
- 无依赖/native/API 架构改造，无性能收益主张；外部论文/benchmark 不适用。此修复不改变 P7 SOFTWARE 既有路由或假称相关设备测试通过。

## 实施与验证计划

- [x] 先复制合轨负例与显式 EL 正例，添加真实选择器 ON/OFF/PREFER 测试；上游红测复现。
- [x] 两处条件修复：显式 P7 EL-only CSD；仅 PREFER 提前返回。
- [x] 双端 DV/能力门/合轨/硬件选择器/预热定向测试；仓库不变量、脚本单测与可用检查；独立复审 run 2 通过（0 阻断）。
- [x] task_guard finish 原子提交 + 本地恢复标签；在 dev1 合入精确修复提交，不推送。

## 回滚

上游使用 `git revert <fix-commit>` 撤销；dev1 最终 merge 使用 `git revert -m 1 <merge-commit>`，不 reset/rebase、不移动标签。

## Checkpoint 1: 上游修复冻结

- 基线已冻结、6 条 guard 路径、无初始脏文件；源代码尚未修改；测试及修复证据待补。

## Checkpoint 2: 上游红绿验证与复审

- 红测日志：`app/build/c-dv7-review-fix-red.log`，18项中4失败；两项错误合轨、一项ON混合列表（预期失败），另一项API23测试框架因应用minSdk24拒绝，已改为API28 runner中临时SDK_INT=23并finally复原。没有改应用minSdk。
- 绿测日志：`app/build/c-dv7-review-fix-green.log`，TV/手机各16套87项，0失败/错误/跳过，覆盖15项合轨、3项真实选择器、DV能力与比特流/IJK/预热。Gradle exit0，40秒；仓库不变量PASS，脚本单测34/34。
- 绿测联合shell最终exit127：旧上游无 `.codex/scripts/check_governance.sh`，不是测试或源码失败；不补造脚本/不扩范围。`app/build/c-dv7-review-fix-supported-gates.log` 单独执行此工作树现有 checkpoint、guard与diff校验，exit0、0错误0警告。
- 修复冻结树 `272e121b0fe125842d5786fd1e035277e003eaeb` 已交原复审者 run 2；lead已读最终窄diff，生产仅8行合轨证据门与1行PREFER条件，没有其它生产改动。

## Checkpoint 3: 独立复审通过与收口

- 独立复审 dv7-review run 2/3（只读，未编辑文件，未运行 Gradle/设备）核验冻结修复树 `272e121b0fe125842d5786fd1e035277e003eaeb` 相对基线 `840f2027336a37bdc4e7878f190d6c44d1f62d28`：状态 `ready`，0 阻断缺陷，确认两处缺陷均已窄修。
- 最终字节精确复验日志：`app/build/c-dv7-review-fix-final-exact.log`（测试缩进整理后重跑双端 `DolbyVisionDualLayerJoinerTest` + `ExoVideoHardwareDecodeTest`、仓库不变量、34/34 脚本单测，全部 exit 0）。
- 下一步：在 dottyback 执行 `task_guard.sh finish` 原子提交并打本地恢复标签（不推送），再由 dev1 合入该精确提交。
