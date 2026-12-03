# C-TV-PERF-45 — 只在显示重缓冲时长时读取统计

## 范围与最小设计

- L1 / quick-fix，Lead直接执行，运行1/3；dev4基线671a408eee7f3ee5792b6b7e944375d6f2a7645b。允许路径仅PlayerOsdController.java、新增PlayerOsdRebufferDurationTest.java及本文。task_guard保护初始脏文件docs/C-TV-PERF-16-detail-overlap.md与docs/upstream-player-dependency-merge-assessment-2026-08-20.md，不编辑或暂存。
- 2026-12-01 15:34 CST（UTC+8）定界，红绿/实现6–10分钟、验收与本地闭合3–5分钟，目标15:43–15:49。不推送、不独立打包/安装APK、不操作设备。
- 完成标准：原rebufferCount<=0只显示0次时，不再读取/使用累计时长；正次数仍每次读取最新时长。Exo仍使用本轮analytics snapshot，非Exo仍使用PlayerManager统计；不改重缓冲计数器、时间计算、网络缓冲策略、显示文案/格式、采样或刷新频率。
- 直接证据：Controller.java:1019先按内核取次数，:1020无条件取时长，:1021仅在正次数分支才使用时长；零/负次数分支结果固定0次。PlayerManager.java:932–938读取当前elapsedRealtime并合并PlaybackBufferingTracker与MPV disc tracker的时长；PlaybackBufferingTracker.java:53–56及MpvDiscRebufferTracker.java:48–49只计算当前值，不推进状态；MpvPlayer.java:3247–3248直接委托。
- 方案沿用C38/C39现有显示条件内惰性求值：局部rebufferTotalMs在次数<=0时为0，正次数时才走原内核分支。否决跨轮缓存和改tracker，避免丢失动态持续时长；不改则保留无用读取。属于既有局部惰性读取设计，不引入新架构、外部API或依赖，不扩展到上游/原生研究。

## 验证与回退

- 新套件真实运行setDiagnosticsPanel/getDiagnostics/formatDuration/join/TextView，仅PlayerManager数据边界统计count/total读数；采样Shadow复用C38。Exo用实际Snapshot record并保存/恢复原静态snapshot，不替换getter或构造显示结果。
- 六项覆盖：IJK/MPV/系统各5次零计数时长5→0、正次数时长逐次增长、0/正/负次数转换、正次数但0/负时长的原格式、Exo不走原生计数、隐藏/缺少player与恢复。独立手写播放行片段期望，不能以源码字段存在性作为红灯。
- 最终定向ARMv7运行新增6项、C44百分比、C43合并、C42轨道、C41详情、C40音频、C32文字及屏显设置。不跑全ABI或设备，纯逻辑读取变化无布局/样式风险，无视觉前后截图要求。
- 收益只计无重缓冲记录的非Exo时长getter调用减少，不测耗时、CPU、帧率或整机收益。通过后task_guard finish本地原子提交并建annotated恢复标签；独立revert回退，不推送。

## 实施与最终验收

- 有效旧版红灯：6项中4通过、2项预期AssertionError，0错误/跳过，117秒。首个IJK场景连续5次零计数绑定读取累计时长5次（期望0）；次数切换7次中只有3次正次数，旧实现读取7次（期望3）。正次数动态时长、非正时长原格式、Exo快照来源和隐藏恢复用例通过，无夹具错误。证据c45-red.log、c45-red.xml。
- 生产唯一差异：long rebufferTotalMs在rebufferCount<=0时赋0，其余情况下沿用原player.isExo()分支取本轮snapshot或PlayerManager时长；最终重缓冲文字表达式未改。没有新增缓存、字段、helper、API或tracker/引擎/布局改动。
- 最终唯一绿灯命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdRebufferDurationTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdBufferedPercentTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDiagnosticsConcatTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdTrackSnapshotTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdVideoDetailsReuseTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdAudioReadTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDiagnosticsTextBindingTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --offline --console=plain。313秒退出0，8份开始时间后生成的新鲜XML：重缓冲6、百分比5、合并6、轨道6、详情5、音频4、诊断文字7、屏显设置14，共53/53通过，失败/错误/跳过0。日志c45-green.log及green-TEST-*.xml；成功后不重跑。
- 最终新套件实测IJK/MPV/系统各连续5次零计数刷新：countReads=5、totalReads=0；旧版基线只在循环首个IJK场景实测5次，后续内核最终覆盖不冒称逐个测量旧版。正次数仍逐轮显示1.0/2.5/12.0秒并各读3次；次数0→1→2→0→负值→3时只在3个正次数刷新读取时长，没有跨轮缓存。
- Exo测试使用实际Snapshot record，按0次→2次/4.5秒→3次/8秒更新；原生count/total getter始终0次，测试保存并恢复原静态snapshot。正次数但0或负时长保留原“1 次 / ”显示，不擅自改文案。关闭/控制层显示/diagnosticsVisible=false/缺少player不读计数或时长，恢复立即显示最新1次/3.5秒。
- Lead于2026-12-01 15:47 CST审查最终唯一生产差异与新鲜XML后接受，git diff --check通过。仅原定三文件，初始两份脏文档继续由guard保护。无用读取是否推进tracker、正次数时长新鲜度、Exo来源、非正数格式和静态测试状态污染等风险均通过调用链审查/行为断言及保存恢复处理，无未处理新产品缺陷。
- 最后进度口头称超出估时，但随后工具时间为15:47 CST，尚在原15:43–15:49预计窗口内，以工具时间为准；绿灯构建较慢（5分12秒），后续不做可选扩展或重复验证。纯逻辑按需读取，不改布局或样式，无视觉前后图要求；既有Gradle弃用提示不属本范围，不改ABI/构建。
- 收益严格限于非Exo且无重缓冲记录的时长getter调用5→0，计数仍每轮读取，正次数时长仍每轮更新。未测时长计算成本、总分配、CPU、帧率、功耗或整机提升。未推送、未独立打包/安装APK、未操作设备。
- 仓外证据目录：F:/temp/webhtv-tvperf/rebuffer-duration-stage/。

## Recovery anchor

- C45运行1/3；有效旧版红灯、最终53/53回归、Lead最终diff验收及边界记录已完成，生产候选之后未再修改。
- 三任务文件仅Controller、新增RebufferDurationTest及本文；原有两份脏文档不归本任务。回退为独立revert；本地提交和annotated恢复标签以task_guard finish成功输出为闭合凭证，不推送。
- 唯一下一动作：task_guard finish原子本地提交及恢复标签，不重跑成功检查。
