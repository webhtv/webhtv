# C-TV-PERF-41 — 同一轮视频诊断复用详情快照

## 范围与最小设计

- L1 / quick-fix，Lead直接执行，运行1/3；dev4基线10e72a60d63a99c6954595bbe76dd4d5ba6c9ac3。仅允许修改PlayerOsdController.java、新增PlayerOsdVideoDetailsReuseTest.java及本文。初始脏文件docs/C-TV-PERF-16-detail-overlap.md、docs/upstream-player-dependency-merge-assessment-2026-08-20.md受task_guard保护，不编辑或暂存。
- 2026-12-01 11:29 CST（UTC+8）定界；红绿与实现7–11分钟、验收与闭合3–5分钟，目标11:39–11:45。不推送、不单独打包或安装APK、不操作设备。
- 完成标准：getDiagnostics已读取本轮VideoPlaybackDetails并交给summarizeVideo；MPV decoderText复用这个record，不再同轮重新getVideoPlaybackDetails。每次下一轮仍重新读取，原hwdec标签和软硬解fallback、Exo/IJK/系统标签、诊断显隐、字段含义与刷新周期不变。
- 当前调用链：PlayerOsdController.java:1050–1055取得videoDetails并传给summarizeVideo(:1302–1305)，:1322调用decoderText(player, decoder)，:1362在MPV重新取player.getVideoPlaybackDetails().hwdecCurrent。全类decoderText仅有此私有调用者，test/testLeanback也无反射该私有方法的消费者，允许局部增加details参数，不改公共API或模块契约。
- 实际成本依据：MpvPlayerEngine.java:482–516每次getVideoPlaybackDetails获取视频轨详情/备用详情、读取观察到的输出与硬解状态并new VideoPlaybackDetails；PlayerManager.java:911–914只是委托。这里只少调用一次该入口，不宣称具体减少多少内部对象或真机耗时。
- record契约：PlayerEngine.java:298–343提供不可变VideoPlaybackDetails，构造将hwdecCurrent的null规范成空串，默认empty非null；原显示已使用本轮details判断Dolby Vision。本项沿用同轮共享record，不持久缓存；否决跨刷新缓存以免错过状态变化，否决改引擎/新缓存/多线程同步，维持现状则保留重复构造。
- 本项是已有摘要参数的模块内复用，沿用既有不可变详情/按轮即时生成设计，不引入新架构或依赖，不需要扩展到原生/上游研究；仍用真实控制器执行验证正确性。

## 验证与回退

- 新测试走真实setDiagnosticsPanel/getDiagnostics/summarizeVideo/decoderText和TextView，只有PlayerManager数据边界计数详情读取，采样Shadow复用C38，避免GPU进程单例夹具污染；不替换被测摘要/解码器方法。
- 旧版红灯应为MPV5次绑定读取10次（期望5），删除复用传参应被捕获；错误跨轮缓存会被mediacodec-copy→mediacodec→no的新值与读取次数捕获。空hwdec仍硬解fallback=MPV mediacodec、软解fallback=MPV ffmpeg；Exo/系统decoder -、IJK硬解标签保持原状；隐藏、禁用、无player不读，恢复后读一次。
- 最终定向ARMv7选择新详情5项、C40音频、C39/C38网络诊断、C32文字绑定、既有DolbyVisionFormatLabelTest及屏显设置；不跑全ABI/装机。逻辑-only不变布局样式，无前后截图要求。
- 通过后task_guard finish本地原子提交和annotated恢复标签，不推送；独立revert回退。收益只按详情getter调用10→5描述，不折算CPU、帧率、整机或原生性能。

## 实施与最终验收

- 有效旧版红灯：5项中1通过、4次预期AssertionError，0错误/跳过，54秒。MPV5次刷新详情读取10（期望5），连续3次新状态读取6（期望3），两次软硬解fallback读取4（期望2），隐藏后恢复读取2（期望1）；此前对应文字和显隐断言全部通过，其他内核标签与单次读取用例通过。日志c41-red.log、c41-red.xml。
- 生产仅改三行：summarizeVideo将已有details交给decoderText；私有decoderText增加VideoPlaybackDetails参数；MPV的hwdec读取改为details.hwdecCurrent。getDiagnostics仍每次取得本轮新详情，未增加字段、持久缓存、helper、公共API或模块契约。媒体徽标的独立详情读取入口未动，不把整个render称为只读一次。
- 最终唯一绿灯命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdVideoDetailsReuseTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdAudioReadTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdNetworkMetricsTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdNetworkStrategyTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDiagnosticsTextBindingTest --tests com.fongmi.android.tv.player.DolbyVisionFormatLabelTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --offline --console=plain。127秒退出0，7份开始时间后生成的新鲜XML：新详情5、音频4、网络指标4、策略5、诊断绑定7、DolbyVision标签3、屏显设置14，共42/42通过，失败/错误/跳过0。日志c41-green.log、green-TEST-*.xml；成功后不重复运行。
- 新套件XML实测MPV5次绑定reads=5，对应旧版reads=10。三轮详情mediacodec-copy→mediacodec→no均逐轮新读并立即显示；空hwdec分别保留MPV mediacodec和MPV ffmpeg标签。EXO/IJK/系统各5次绑定读取仍为5，原标签保持；隐藏、诊断关闭、控制栏显示或无player不读，恢复后只读1次。
- Lead于2026-12-01 11:35 CST审查最终生产diff与新测试后接受，git diff --check通过，仍只有原定三文件。复用的是同轮不可变record，未改变下一轮获取或DolbyVision解释；参数仅跨类内单个私有调用点。空hwdec/其它内核/显隐与陈旧缓存风险均有行为验证，无未处理产品缺陷。初始两份脏文档仍由guard保护。
- 本轮没有夹具或环境失败；测试直接复用C38采样Shadow，联合回归未发生GPU单例类型冲突。既有ARMv7 CXX5202与Gradle弃用提示不属本范围，不改ABI或构建脚本。纯逻辑传参，不改布局/样式，不要求视觉前后截图。
- 收益只限MPV诊断摘要中详情getter的重复入口调用10→5；实际引擎按该入口生成的详情工作不再重复一次，但未测总对象分配、CPU、耗时、帧率、功耗或电视整机收益。不是跨刷新详情缓存，也不改变硬解/软解选择。未单独打包/安装APK、未操作设备、未推送。
- 仓外证据目录：F:/temp/webhtv-tvperf/video-details-stage/。

## Recovery anchor

- C41运行1/3；有效旧版红灯、最终42/42回归、Lead最终diff验收及收益边界记录全部完成，生产参数调整后未再更改。
- 三任务文件仅Controller、新增VideoDetailsReuseTest及本文；初始两份脏文档不归本任务。回退为独立revert；本地提交和annotated recovery标签以task_guard finish成功输出为闭合凭证，不推送。
- 唯一下一动作：task_guard finish原子本地提交及恢复标签，不重跑成功检查。
