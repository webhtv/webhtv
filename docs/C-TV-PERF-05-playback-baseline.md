# C-TV-PERF-05 — 电视 32 位离线播放基线

## Recovery anchor

- 目标：在用户授权的 emulator-5556/Leanback ARMv7 上，三次完成独立播放器会话的起播出帧、向前/向后 seek、进度继续、退出解绑；为真实性能决策留下证据，不假设需改播放器。
- dev4 基线 9f54b058e5a87c58bb8e4f8686e66730b2437fbf。原工作区干净，守卫 C-TV-PERF-05-playback；允许路径：app/src/androidTestLeanback/java/com/fongmi/android/tv/perf/Tv32PlaybackPerformanceDeviceTest.java、本任务文档及索引。无其他脏路径；不编辑正式和 debug 生产逻辑、引擎、native、依赖、资源或配置。
- 2026-11-30 02:14 CST 起，估计 18–30 分钟（02:32–02:44）：夹具/构建 8–15 分钟、采样/恢复 6–10 分钟、分析 4–5 分钟。只操作 5556；不重做启动或目录阶段。
- 02:18 CST：首轮测试包构建后，直接核查 android-9.0.0_r1 的 java.io.InputStream 无 readNBytes(int)，test dex 未见其重定向。已把测试的 shell stdout 读取改为 API28 支持的 4096 字节有界循环。无生产修改或设备写入。
- API28 兼容夹具两包已独立构建成功（11 秒，保留 api28/build-tv32.log）；目标 SHA 456d4e03c59a6eae821102147649f4c558ac10128202e507aafe3391ea0e9a3c，测试 SHA b26a4d6402b207e86253dce48157a8fcc1276a33138a0edd816aaf8f22f97904。
- 02:23 CST：run1 功能 1/1、3 会话均有真实出帧、前后 seek 与解绑。原 APK 已覆盖恢复，临时 test 包已删且两项调试键未设置，Lead 独立读回。主偏好文件散列未恢复（采样器退出 3）；没有已知可验证的测试前偏好快照、持久化旧散列或 .bak，未猜测删除/覆盖设置。保存证据，守卫仍 active，本单元未提交。
- 02:33 CST：恢复方式选择工具超时，无可用答复；守卫仍 active，测试及记录保留、未提交，本轮未再操作设备。
- 02:35 CST：在等恢复授权时，仅本机准备隔离 applicationId 的测试构建 pwsh-bc8ad16532a64fc0，临时 Gradle init 和结果存 F:/temp/webhtv-tvperf/playback-stage-tv32/isolated-prep。不会修改生产构建配置或执行 ADB；包名、instrumentation 归属、sharedUserId、provider 授权、签名和媒体字节将离线核验。
- 离线准备通过（pwsh-bc8ad16532a64fc0，46 秒）：目标 com.silent.android.webhtv.tv32lab、测试包 com.silent.android.webhtv.tv32lab.test，未声明 sharedUserId，provider authority 与原包无交集；同签名 v2、32 位 ABI、测试 dex 和固定媒体字节已核验。目标 SHA-256 f86c98885f1c2e7f5d6b4faf0e034a83ff910ec36bf91d50efc780c3d3d58988；测试 SHA-256 119c7754b0a365fe3f36d372899131db291ea29a6c972a8b249811ecf1ecd418。核查记录 isolated-prep/offline-identity.txt；本轮零 ADB、设备/生产写入，守卫保留且未提交。
- 02:39 CST：仓外 isolated-prep/run_isolated_playback.py 离线门禁验证通过，绑住已核验的两包和片源，旧样本 3 条接受、无效样本 4 条拒绝、5 类去除归属断言通过，0 ADB。只允许移除安装成功且散列仍匹配的自有隔离包；安装归属不明时停止，不擅自删除。尚未运行设备选项。
- 2026-11-30 09:15 CST 接续：用户授权继续并指出 APP 内最近备份可用于回退。采用原守卫、原测试源及已核验的独立双 APK；保留现有设置，回退只清理自有隔离包，无需导入备份。
- 隔离重验与 Lead 独立读回通过，详见下文；本次不把首轮设置恢复失败改写为成功。仅提交设备测试及文档，不改生产行为。
- 唯一下一动作：封存离线播放基线；后续独立验证持续播放的内存与帧稳定性，先测量，不重调播放器。

## 依据与方案（2026-11-30）

- 本地 debug AssPrototypeActivity.java:76–104,111–151,212–241：原 ExoPlayerEngine 用真实本地文件媒体、真实 PlayerView 和分析计数器；debug 字段 startupMs/seekMs 源于 onRenderedFirstFrame。测试不调用 dump/close 写证据、不启用 ASS，不走用户站源、历史、远程 worker、账户或网络。销毁调用 release，检查视图解绑。
- 本地 app/src/debug/assets/exo-ass/sample-fonts.mkv，SHA-256 2512e6905fd36fdc8fa7617a0b89ac13cff4c453cd9bbb6e61efde8a4d56a6a9；FIXTURE-NOTICES.txt：生成的 AVC 测试图与立体声 PCM、已有 CC0 附件来源。不新增媒体，不用网络下载。使用打包后的固定 debug 资产并核对散列。
- 本地既有 AssPlaybackTest.java:45–60 使用 shell 启动/ActivityMonitor；OriginIsolationPlaybackTest.java:811–839 把渲染和位置推进作为实际播放条件。后者全量 ARMv7 预先存在缺失 R.id.errorText（C-TV-PERF-04），不在本阶段改它。
- [AndroidX Media3 Player.Listener](https://developer.android.com/reference/androidx/media3/common/Player.Listener)（官方 B）：onRenderedFirstFrame 可跟随渲染器重置、Surface 或流变化。它不是物理呈现；seek 时还须证明新画面输出计数、进度命中，不能单凭 callback/RDY；以同设备同片源相对对照。
- 使用原引擎 debug 宿主而不是用户历史/真实 VideoActivity，避免污染数据和外部源；比纯 mock 足以验证解码、有声音片源、Surface 出帧和 seek，明确不覆盖正常 VideoActivity 入场、MPV/其他 codec、字幕、HDR、直播、网源、长播稳定性或真实电视。
- 本阶段是小范围测量而非上游/native 工作。没有候选 PR/issue/revert 或第三方播放器迁移，论文/格式改动不适用，不比较依赖；不修改性能参数和默认画质。

## run1 受控测量（功能通过，恢复门禁未通过）

F:/temp/webhtv-tvperf/playback-stage-tv32/api28/attempt1/{verified-identity.txt,sampling-audit.txt,tv32-playback.log}。播放器进程实际 32 位；固定 AVC 960×540，三次的起播回调 666/299/362 ms，向前 seek 364/345/320 ms、向后 seek 150/132/129 ms；解码器输出 45/42/44，计数器丢帧 0/0/2，音频 underrun 0/0/0，三次均解绑。此处仅是真实本地调试宿主数据，不宣称完整场景验收或提速。

回退原 APK SHA-256 为 9d7195e65f813cc169e2d7670ec676eaaf0c36e90e49d65f330527a89508160c，独立读回匹配；自有测试包移除，两调试键未设置。然而脚本自安装前对比主偏好文件 SHA 时失败并停在保护状态，未覆盖偏好；没有测试前内容备份，旧散列仅在已退出的控制脚本内存，无匹配 .bak。目标配置文件修改时间位于原包回退前的测试窗口。只读定位一条可能写入链：ExoPlayerEngine.java:115–121 首帧记录 → ExoDecoderRuntimeProfileStore.java:101–119,289 → ExoDecoderRuntimeProfiles.java:202–218 写入共享偏好的解码器学习记录；对应键当前存在，不能证明是唯一差异或推断原值。泄露防护：没有导出用户偏好正文，无手动改写或删任何键。

不再把候选覆盖到原包，不猜测性重置 decoder profile（可能包含既有历史）。此轮数据保留用于说明风险，不纳入已验收基线。

## run2 隔离测量（功能及隔离清理均通过）

在 emulator-5556（Android 9、Leanback ARMv7 Debug），用固定 960×540 AVC+PCM 片源，instrumentation **1/1** 通过，三次新 Activity/引擎均实际出帧、命中双向 seek 并继续播放，退出后视图均已解绑。证据为仓外 `F:/temp/webhtv-tvperf/playback-stage-tv32/isolated-prep/{isolated-sampling-audit.txt,isolated-tv32-playback.log}`；运行器退出 0。

| 会话 | 起播 (ms) | 向前跳转 (ms) | 向后跳转 (ms) | 输出帧 | 解码器记录的掉帧 | 音频 underrun |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1 | 1700 | 395 | 167 | 49 | 5 | 0 |
| 2 | 358 | 376 | 141 | 45 | 1 | 0 |
| 3 | 368 | 328 | 195 | 43 | 2 | 0 |
| 中位数 | 368 | 376 | 167 | — | — | — |

首次会话 1700 ms，不剔除。三次是同一 instrumentation 进程内的新会话，不能区分进程首访、解码器初始化和宿主负载，也不与 run1 当成优化前后对照。这是离线调试宿主基线，不是正式播放页、网络源、长时间播放或低配真机收益。

安装前两个 `tv32lab` 包槽均为空；运行时隔离包 UID 不同于原包。测试后 Lead 独立读取原 APK 与主偏好文件的 SHA-256，均与本轮安装前一致，两个隔离包均已移除。原包未覆盖、未清数据或导入备份；先前未能核实的偏好差异仍未被还原。该测试与文档可通过本地 `recovery/C-TV-PERF-05-playback/` 标签定位并单独回退。

## 验收与恢复

1. 5556、Leanback ARMv7 Debug、版本 5.6.0/560；原 APK 9d7195e65f813cc169e2d7670ec676eaaf0c36e90e49d65f330527a89508160c；目标与测量包同证书。SDK apksigner、AAPT 目标、测试 dex 与已核验的固定 SHA 均通过，再用只读 preflight 核对设备原包、空测试槽和主偏好。隔离重验只安装独立目标及自有独立 test 包；结束只移除本次测试的两个包，保持原 APK 和主设置散列前后一致。无清数据、清 logcat、其他包变更或其他设备动作。
2. 同一个 AVC+PCM 样本，不开字幕；三次新 Activity/引擎会话。每次真实首帧（视频 MIME/尺寸、rendered buffer 有效、无 error）；播放中前跳 6000 ms、后跳 2000 ms。分别等待 seek 后第一帧、播放时钟到达后继续、rendered buffer 继续增。按段记录启动/前后 seek 的渲染器回调耗时、帧/掉帧和 underrun 计数，关闭 Activity 后验证播放器解绑。所有时间仅属于本夹具，不外推真机。
3. 使用固定、无私有字段协议记录每轮；不能用缺样、仅 READY、崩溃或未恢复设备结束。仅有稳定异常/额外耗时时才进下一独立生产优化；若满足预设功能门，完成代表路径基线，不为达到阶段数量强改播放器。成功才 commit/tag，不推送。无视觉布局改动。
