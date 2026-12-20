# C-DV7-MP4-DVCC-FIX-20261220 · 恢复真实 MP4/fMP4 DTDL dvcC 合轨证据与设备测试组件修复

## Recovery anchor

- 目标/授权：在 `/home/maple/orca/workspaces/webhtv/dottyback`（分支 `Silent1566`，基线 `69176cccc250134232b18296be1b3f3ca0580dd9`）修复真实设备验证暴露的两处上游问题再合回 dev1；不推送、不改写历史。
- 范围：DolbyVisionDualLayerJoiner.java、DolbyVisionP81ExtractorsFactory.java、DolbyVisionHlsExtractorFactory.java、DolbyVision5561DeviceTest.java、DolbyVisionDualLayerJoinerTest.java、本记录与活动台账。禁止改 third_party/maven、native、锁文件或无关路径。
- 完成：已在真实 `Mp4Extractor`/`FragmentedMp4Extractor` 补齐红测（2 项如期失败复现）并实现 `Mp4DolbyVisionBoxSniffer` 零额外 I/O 旁路观测与设备测试修复；双 flavor 定向单测各 14 套件 84/84 通过（含 `DolbyVisionDualLayerJoinerTest` 18/18）、不变量与 34/34 脚本单测通过。未验证编辑：无。
- 验收：真实 `Mp4Extractor`/`FragmentedMp4Extractor` 读取含 `dvcC` (`flags==6`) 的 DTDL 流（含 `moov` 在 `mdat` 之后）必合轨；含 `dvcC` (`flags==7`/`5`) 或缺失 `dvcC` 的多轨流必拒绝合轨；`Format.initializationData` 布局不被污染；设备 5561 实跑 `p7-stdl.mp4/p7-dtdl.mp4/p7-stdl.mkv/p7-dual.ts` 全部通过且组件名在跨 `applicationId` 下正常启动。
- 风险：无真实 DV 硬件点灯、FEL 残差解码或 HDR 色彩精度主张；既有模拟器无硬件解码的软件播放路径不做虚假通过承诺。下一步：先写 MP4/fMP4 红测复现，再实现零额外 I/O 的被动 `moov` `dvcC`/`dvvC` 旁路观测与设备测试修复。

## 方案与一手依据（2026-12-20 CST，修改前）

| 选项 | 影响 | 裁决 |
| --- | --- | --- |
| no change | 合法 MP4 DTDL（`p7-dtdl.mp4`）无法合轨；跨 `applicationId` 设备测试无法启动 Activity | 不选 |
| 放宽 `isDualLayerPair` 允许缺 `csd-2` 猜测合轨 | 重新引入独立 HEVC + STDL P7 误合并破坏性回归 | 不选 |
| 修改 `third_party/maven` Media3 `BoxParser` | 违反受保护依赖与最小改动约束 | 不选 |
| 零额外 I/O 被动观测 `moov->trak->(tkhd,stsd->dvcC/dvvC/dvwC)` 并按 `Format.id` 旁路传入 `isDualLayerPair` | 仅基于真实容器 `dvcC` 字节判 `profile==7 && (b3&7)==6`，不污染 `Format.initializationData`，零额外 seek/读 | 采用 |

- 实证依据：
  - vendored `media3-extractor-1.11.0-alpha01-fongmi-sources.jar` 中 `BoxParser.java:1706-1715,1906-1930,1961-1976` 解析 `dvcC`/`dvvC`/`dvwC` 为 `DolbyVisionConfig`（仅留 `codecs`）后丢弃字节，`Format.id` 设为 `tkhdData.id`（`:1918`）；`H265Reader.java:347-350`（TS）与 `HdrTrackOutput.java:161`（BDMV）仍写入 `csd-2`。
  - 设备 5561 实跑 `DolbyVision5561DeviceTest`：`p7-dual.ts`（`dualJoined=true`, 192/192 frames）通过，`p7-dtdl.mp4` 失败（`Only one output video track expected:<1> but was:<2>`），原因为其 `dvcC`（`01000e0e60...`，`rpu=1,el=1,bl=0`）未出现在 `csd-2`。
  - `DolbyVisionP81ExtractorsFactory.java:246-251` 明确约束不得为容器未提供的轨道合成空 `csd-1`/`csd-2`，因此 MP4 `dvcC` 以独立只读映射旁路传递，不修改 `Format.initializationData`。
  - `DolbyVision5561DeviceTest.java:337` 使用短名 `/.player.exo.ass.AssPrototypeActivity`，在 `applicationId=com.silent.android.webhtv` 时触发 `Activity class {com.silent.android.webhtv/com.silent.android.webhtv.player.exo.ass.AssPrototypeActivity} does not exist`，改为完整类名 `AssPrototypeActivity.class.getName()`，并在 `extract()` 改为走 `wrapExtractorForTesting` 覆盖真实 `DolbyVisionExtractor` 链路。

## 实施与验证计划

- [x] 在 `DolbyVisionDualLayerJoinerTest` 添加真实 `Mp4Extractor`/`FragmentedMp4Extractor` 红测（DTDL `flags=6` 含尾部 `moov` 应合轨；独立 STDL `flags=7` 应保留双轨），确认红测失败（2/18 失败，精确复现 `expected:<1> but was:<2>`）。
- [x] 实现零额外 I/O 的 `Mp4DolbyVisionBoxSniffer`，接入 `DolbyVisionExtractor`、`DolbyVisionHlsExtractorFactory`、`DolbyVisionExtractorOutput` 与 `DolbyVisionDualLayerJoiner.isDualLayerPair`，更新 `DolbyVision5561DeviceTest`（走 `wrapExtractorForTesting` 与完整类名 `AssPrototypeActivity.class.getName()`）。
- [x] 上游双端定向单测（Leanback & Mobile 各 14 套件 84/84 通过，0 失败/0 错误/0 跳过）、`check_repo_invariants.py`、`test_agent_verification.py`（34/34）、`verify_upstream_checkpoint.sh` 通过；`task_guard finish` 提交+恢复标签（不推送）。
- [ ] 合回 `dev1`，重跑双端定向测试、APK 打包、设备 5561 `DolbyVision5561DeviceTest` 实测并如实记录结果。

## 回滚

上游用 `git revert <fix-commit>`，下游用 `git revert -m 1 <merge-commit>`；不改写历史、不移动标签。

## Checkpoint 1: 基线冻结与问题定位

- 已在 `69176cccc250134232b18296be1b3f3ca0580dd9` 启动守卫 `C-DV7-MP4-DVCC-FIX-20261220`，7 条范围路径，初始工作树干净。

## Checkpoint 2: 红绿验证与上游封口

- 红测日志 `app/build/c-dv7-mp4-dvcc-red.log`：18 项测试中 2 项真实 MP4/fMP4 DTDL 合轨测试按预期失败（`expected:<1> but was:<2>`），独立 STDL P7 保留双轨通过。
- 绿测日志 `app/build/c-dv7-mp4-dvcc-green.log`：Leanback 与 Mobile ARM64 Debug 定向单测各 14 套件 84/84 通过（`DolbyVisionDualLayerJoinerTest` 18/18）；`check_repo_invariants.py` PASS；`test_agent_verification.py` 34/34 PASS；`git diff --check` 与 `task_guard.sh check` PASS。
- 真实 `p7-dtdl.mp4` 设备 5561 回归将在合回 `dev1` 后随完整 `DolbyVision5561DeviceTest` 实跑收口（本上游提交尚未宣称设备实测通过）。
