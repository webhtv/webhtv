# C-TV-PERF-42 — 同轮音视频分析共用轨道快照

## 范围与最小设计

- L1 / quick-fix，Lead直接执行，运行1/3。dev4基线1ec178f088894c1d794fbbb559489c85d2265bba；task_guard仅允许PlayerOsdController.java、新增PlayerOsdTrackSnapshotTest.java、本文。保护初始脏文件docs/C-TV-PERF-16-detail-overlap.md和docs/upstream-player-dependency-merge-assessment-2026-08-20.md，不编辑或暂存。
- 2026-12-01 14:26 CST（UTC+8）定界，红绿/实现8–12分钟、验收及闭合3–5分钟，目标14:37–14:43。不推送、不单独打包或安装APK、不操作设备。
- 完成标准：getDiagnostics每次可见绑定先取得本轮Tracks，传给两个私有getVideoTrackState/getAudioTrackState；保留原遍历、候选优先级、支持/选中状态计数及后续文字。不跨刷新缓存，不更改轨道选择、玩家API、采样、显示周期或布局。
- 当前Controller:1052/1056调用两私有方法，:1382–1385/:1410–1413各自向player.getCurrentTracks取一次；这两个方法全类各只有该调用，test与testLeanback没有反射引用。PlayerManager:548–549直接委托engine；ExoPlayerEngine:794–795读取现有Tracks，Ijk:192–193和Mpv:260–261读现有快照，System:123–124返回Tracks.EMPTY。没有选择/刷新轨道的副作用。
- 沿用C41在同轮诊断内复用已读取结果的既有模式，局部Tracks仅在本次栈帧传递，原方法只遍历、不修改轨道。否决跨刷新缓存，避免新选轨/支持状态不更新；不合并音视频遍历，不改变模块责任或私有候选语义。与不改相比只减少一次显式轨道读取；实际引擎目前可能返回已缓存对象，不据此宣称必然少构造轨道或减少JNI调用。

## 验证与回退

- 新套件使用真实Tracks/Tracks.Group/TrackGroup/Format和真实Controller诊断绑定/TextView；仅播放器数据边界shadow提供轨道并计数入口，采样Shadow复用C38，避免GPU单例类型冲突。无布局/样式变更，不要求UI前后截图。
- 红灯：两个直接分析入口5次绑定旧版读取10，候选期望5；四内核各覆盖。下次换Tracks立即显示新分辨率/音轨，null/EMPTY与恢复，selected优先于handled，未选中时handled/exceeds/unsupported层级及支持计数，音频unsupported/视频DRM结论和隐藏恢复不变。除读取次数之外使用独立手写文本期望，不调用生产helper生成预期。
- 最终定向ARMv7选择新增Tracks、C41视频详情、C40音频、C39/C38网络、C32诊断绑定与屏显设置测试，不跑全ABI或设备。不变的成功套件不重跑。
- 收益只报告这两个Controller分析入口的getter调用10→5，不代表整个getDiagnostics或render中所有间接读取都只一次，也不测CPU/帧率/整机收益。任务通过后task_guard finish本地原子提交和annotated恢复标签；独立revert回退，不推送。

## 实施与最终验收

- 有效旧版红灯：6项中2通过、4次预期AssertionError，0错误/跳过，122秒。5次绑定直接轨道读取10（期望5），两次新轨道读取4（期望2），隐藏恢复2（期望1），null/EMPTY/恢复6（期望3）；先行显示断言通过，两项候选优先级/支持状态断言全部通过。证据c42-red.log、c42-red.xml。
- 最小生产差异：在原视频分析取轨位置读取本轮Tracks，传给getVideoTrackState和getAudioTrackState；两个私有方法改接收Tracks，保留null Tracks回退及全部遍历、候选优先级和计数。去掉的player空值检查由既有setDiagnosticsPanel入口的player==null提前返回覆盖，恢复/无player行为已测试。没有字段、跨刷新缓存、公共API、轨道选择或引擎改动。
- 最终唯一绿灯命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdTrackSnapshotTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdVideoDetailsReuseTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdAudioReadTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdNetworkMetricsTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdNetworkStrategyTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDiagnosticsTextBindingTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --offline --console=plain。185秒退出0，7份开始时间后生成的新鲜XML：新轨道6、视频详情5、音频4、网络指标4、策略5、诊断绑定7、屏显设置14，共45/45通过，失败/错误/跳过0。日志c42-green.log及green-TEST-*.xml；成功后不重复运行。
- 新套件实测EXO/IJK/MPV/系统各连续5次绑定，trackReads均为5；旧版首个EXO场景红灯为10，其余内核的最终循环覆盖不冒称逐个测过旧版。受控PlayerManager边界只统计本项直接读取，不能等同真实引擎的总轨道访问次数。
- 下一轮替换Tracks后视频1920x1080→1280x720、音频AAC 2ch→AC3 6ch立即更新；null及Tracks.EMPTY保留无轨道fallback并正常恢复。selected仍优先于handled，未选中时video保留handled→exceeds→unsupported顺序，audio保留handled优先；支持轨数、音频unsupported提示和视频DRM结论与独立手写期望一致。隐藏/关闭诊断/控制层显示/无player不读，恢复后读一次。
- Lead于2026-12-01 14:38 CST审查最终diff、新测试和新鲜XML后接受，git diff --check通过。仅原定三文件，两份初始脏文档由guard继续保护。轨道切换陈旧状态、空值、候选优先级、支持计数、无player与GPU单例测试隔离风险均已验证或审查处理，无未处理新产品缺陷。
- 纯逻辑同轮参数复用，不改布局、样式或遥控行为，无UI前后截图要求。Gradle输出仍有既有弃用提示，不改构建配置或ABI。本轮无夹具/环境失败，不启动全ABI或设备验证。
- 收益严格限于两个Controller分析入口合计getCurrentTracks调用10→5；两次音视频遍历仍存在，实际引擎也可能直接返回已缓存对象，不能宣称减少轨道对象构造、JNI访问或整个render的读取次数。未测量CPU、帧率、功耗、耗时或整机收益。未推送、未独立打包或安装APK、未操作设备。
- 仓外证据目录：F:/temp/webhtv-tvperf/track-snapshot-stage/。

## Recovery anchor

- C42运行1/3；有效旧版红灯、最终45/45定向回归、Lead最终diff验收及收益边界记录均完成，生产候选之后未再更改。
- 三任务文件仅Controller、新增TrackSnapshotTest及本文；原有两份脏文档不归本任务。回退为独立revert本项；本地提交和annotated recovery标签以task_guard finish成功输出为闭合凭证，不推送。
- 唯一下一动作：task_guard finish原子本地提交与恢复标签，不重跑成功检查。
