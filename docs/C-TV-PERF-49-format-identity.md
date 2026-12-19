# C-TV-PERF-49 — Format 自合并跳过无用复制

## 范围与最小设计

- L1 / quick-fix，Lead直接执行，运行1/3；dev4基线44957d4b3dfdab0a9c8a87e3929f96e898884fe1。仅允许PlayerOsdController.java、新增PlayerOsdFormatReuseTest.java、本文。task_guard保护初始脏文件docs/C-TV-PERF-16-detail-overlap.md与docs/upstream-player-dependency-merge-assessment-2026-08-20.md，不编辑/暂存。
- 2026-12-01 17:35 CST（UTC+8）定界，红绿/实现7–11分钟、验收及本地闭合4–6分钟，目标17:46–17:52。不推送、不独立打包或安装APK、不操作设备。
- 完成标准：mergeFormat的primary与fallback为同一引用时，直接返回原primary，避免buildUpon/Builder.build复制；两个不同对象完全沿用现有七项字段补全条件和优先级。null回退、真实诊断文字和每轮新数据读取不变，无跨刷新缓存、公共API、引擎、格式选择或依赖修改。
- 直接代码：Controller.java:1340–1351在非null两输入时必定primary.buildUpon再build；相同对象无法给自己补充任何“primary缺失但fallback存在”的字段。mergeFormat只用于本类summarizeVideo的诊断合并；不改变媒体/解码Format本体。
- 既有标准/原始依据：bundled third_party/maven/androidx/media3/media3-common/1.11.0-alpha01-fongmi/*-sources.jar，Format.java:1359–1360 buildUpon=new Builder(this)、:917–918 build=new Format(this)；:1365–1368 withManifestFormatInfo也先this==manifestFormat直接return this（No need to copy from ourselves）。2026-12-01本机实物读取，证据format-source-evidence.txt。沿用本项目已打包Format自身的同对象快返标准，不改依赖，也不开展无决策影响的上游合并研究。
- 方案：不改保留自复制；改equals或通用缺字段判定可扩大条件但增加比较/分支和证据范围，本轮排除；只加primary==fallback保护最窄。保留原null早退，身份判断不深比较Format，不新增缓存或抽象。

## 验证与回退

- 新套件七项真实执行mergeFormat与Format.Builder.build；Builder观察器计数后Shadow.directlyOn真实build，独立校准检查真实对象字段。实际诊断用相同Format作为播放器当前值和选中TrackGroup格式，真实setDiagnosticsPanel/summarizeVideo/TextView跑五轮，核对build调用数与视频文字。只替代播放器/采样数据边界。
- 覆盖完整同对象、不完整同对象、不同对象补全全部七字段、相等但不同对象仍走旧copy路径、null组合、真实五次绑定与下一轮新格式。期望由独立手写字段和文字组成，不能只以字段存在性或假构造做红灯。
- 最终定向ARMv7新Format7、C42轨道、C41视频详情、C48屏幕、C47掉帧、C40音频、DolbyVision标签和屏显设置；不全ABI/设备。纯逻辑避免复制，无布局样式变化，无UI前后图要求。
- 收益仅同对象自合并的显式Builder/build构造路径减少，不宣称所有刷新都会命中，也不测总分配、CPU/帧率/功耗/整机。task_guard finish本地原子提交及annotated恢复标签；独立revert回退，不推送。

## 实施与最终验收

- 有效旧版红灯：首轮7项中4通过，两项在真实build计数处失败（完整同对象合并5次build=5、实际诊断绑定5次build=5，期望均0）；另1项在构造夹具时传入frameRate=0，被Format.Builder.setFrameRate拒绝，不算产品失败或有效红灯。首轮289秒，日志c49-red.log、c49-red.xml。
- 夹具按bundled Format.java:672–677规定改为Format.NO_VALUE，未知帧率期望为-1。仅重跑此项得到有效AssertionError：自合并build=1（期望0），0错误/跳过，110秒；c49-red-incomplete.log、c49-red-incomplete.xml。未改生产Format输入约束或放宽任何构造/显示断言。
- 唯一生产改动：在原fallback==null早退条件追加primary==fallback；primary为null的回退、不同对象的七字段补全条件及原build逻辑完全不变。没有字段、缓存、helper、公共API、媒体格式选择、播放器或布局变更。
- 最终唯一绿灯命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdFormatReuseTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdTrackSnapshotTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdVideoDetailsReuseTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDisplaySamplingTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDroppedFramesReuseTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdAudioReadTest --tests com.fongmi.android.tv.player.DolbyVisionFormatLabelTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --offline --console=plain。277秒退出0，8份开始时间后生成的新鲜XML：Format7、轨道6、视频详情5、屏幕6、掉帧6、音频4、DolbyVision3、屏显设置14，共51/51通过，失败/错误/跳过0。证据c49-green.log、c49-green-start.txt及green-TEST-*.xml；成功后不重复运行。
- 新套件实测：5次同对象合并、5次同轨Format诊断绑定，build均0；对应旧版均5。观察器统计后调用真实Format.Builder.build，独立校准字段/构造计数通过。未知字段/空串同对象不被规范化或补充；不同对象仍补齐七字段且不改变输入；相等但不同引用仍构造原copy；null组合仍按原方式返回。
- 同一Controller实际诊断读取当前Format仍每轮进行，分辨率1920x1080→1280x720下一轮立即更新；24fps、2.0Mbps文字保持原样。同对象快返的既有依据是bundled Format.withManifestFormatInfo(:1365–1368)同样跳过自复制，原buildUpon/build明确创建Builder/Format，相关证据已保存。
- Lead于2026-12-01 18:02 CST审查最终唯一生产diff、测试契约和新鲜XML后接受；scoped git diff --check通过，仍只有原定三文件，初始两份脏文档由guard保护。无效帧率夹具风险已定位、修正并单项红灯复验；自引用/不同对象/null输入及诊断新鲜度风险由真实构造和文字断言处理，无未处理新产品缺陷。
- 本轮超过原17:46–17:52目标，时间用于实际依赖源码核对、首轮构建和必要夹具诊断/单项复验及最终回归。超时目标后已停止可选扩展，验证完成只记录并闭合，不重复成功检查。纯逻辑去掉自复制，无布局/样式变更，不需视觉前后图；既有Gradle弃用提示不属本范围，不改构建/ABI。
- 收益只针对同一引用自合并的显式buildUpon及build路径，受控5次构造5→0；不同对象（包括内容相等对象）仍沿用原复制。未测真实片源身份命中率、总对象分配、CPU、耗时、帧率、功耗或整机收益。未推送、未独立打包/安装APK、未操作设备。
- 仓外证据目录：F:/temp/webhtv-tvperf/format-identity-stage/。

## Recovery anchor

- C49运行1/3；有效旧版红灯、纠正夹具后的单项红灯、最终51/51回归、Lead最终diff验收及边界记录全部完成，生产候选之后未再修改。
- 任务文件仅Controller、新增FormatReuseTest及本文；初始两份脏文档不归本任务。回退为独立revert；本地提交及annotated恢复标签以task_guard finish成功输出为闭合凭证，不推送。
- 唯一下一动作：task_guard finish原子本地提交和恢复标签，不重跑成功检查。
