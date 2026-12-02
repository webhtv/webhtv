# C-TV-PERF-56 — 完整主格式跳过诊断合并复制

## 范围与最小设计

- L1 / quick-fix，Lead直接执行，运行1/3；dev4基线e1a1793fbaf0ed751c0722673141ec5fdd4697aa。允许路径仅PlayerOsdController.java、既有PlayerOsdFormatReuseTest.java、本文。task_guard已启动并保护docs/C-TV-PERF-16-detail-overlap.md及docs/upstream-player-dependency-merge-assessment-2026-08-20.md，不编辑/暂存。
- 2026-12-01 20:51 CST（UTC+8）定界，红绿及实现8–13分钟、验收/本地闭合3–4分钟，目标21:02–21:08。无推送、设备操作、独立打包/安装APK。使用--offline --no-build-cache避免既有共享构建缓存锁，不改构建配置。
- 完成标准：mergeFormat中primary已有非空sampleMimeType/codecs、正width/height/frameRate、formatBitrateValue>0、非null colorInfo时返回primary，不创建Builder/Format。缺任一字段仍走原补全逻辑；null/同引用早退保留，无跨刷新缓存。
- 证据：Controller.java:1316仅诊断视频摘要调用mergeFormat；:1345–1356原先两对象不同时必定buildUpon/build，但只在七项缺失时setter，完整primary没有字段可补。:1546–1551码率按bitrate/averageBitrate/peakBitrate正值读取。C49已建立同轮不可变Format复用及真实Builder观察器，本轮仅扩大到“主格式七项齐全”，不做equals深比较、通用merge重构或依赖/API修改。
- 不改方案保留冗余分配；完整主格式快返最窄且不需读取fallback字段，采用；逐字段惰性Builder或所有无改动都复用扩大改写范围，不采用。C49原“相等不同对象仍复制”用例是当轮的范围边界，本轮明确更新其分配预期而保留内容相等断言；其他既有行为不弱化。

## 验证与回退

- 复用C49原套件、Builder观察器和绑定夹具，不另建同类测试。修改相等不同对象用例，新增6项，共13项：完整primary与冲突fallback五次无复制；逐项缺失七字段仍补全；空字符串/零尺寸/零码率补全；平均或峰值单独有效码率；缺字段但fallback不可补时仍沿用旧路径；真实不同Format诊断5次复制5→0及下一轮完整/缺字段变化。
- Builder观察器调用真实build，原校准保留；先验证旧版计数红灯，文字及字段独立期望均保持。不修改媒体格式本体、选轨、播放器、刷新周期或布局，无视觉前后图要求。
- 最终定向ARMv7：格式复用套件、轨道快照、视频详情复用及屏显设置。仅风险相关单ABI，不跑全矩阵或设备。收益仅额外Builder.build次数，不声称CPU/帧率/整机收益。
- 完成后guard finish原子本地提交和annotated恢复标签，可独立revert回退。

## 实施与最终验收

- 有效旧版红灯46秒：13项中9通过、4项仅预期额外build次数AssertionError，错误/跳过0。完整主格式合并5次及真实诊断5次各额外build 5次（期望0）；相等但不同对象1次（期望0）；平均/峰值单独有效码率2次（期望0）。先行字段/显示断言通过，逐项缺失七字段、空串/零值、原同引用与null快返、观察器校准均通过，无夹具错误。证据c56-red.log、c56-red.xml。
- 生产仅在原null/同引用早退后添加三行完整主格式判断，七项均满足才直接返回primary。原Builder及所有补全条件/setter未改；不增加字段/helper/公共API、深比较或跨刷新缓存。不修改播放器、选轨、源Format或诊断刷新周期。
- 最终唯一绿灯命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdFormatReuseTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdTrackSnapshotTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdVideoDetailsReuseTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --offline --no-build-cache --console=plain。115秒退出0，BUILD SUCCESSFUL；4份开始时间后生成的新鲜XML：格式复用13、轨道快照6、视频详情5、屏显设置14，共38/38通过，失败/错误/跳过0。证据c56-green.log、c56-green-start.txt、green-TEST-*.xml。
- 完整主格式与冲突备用格式合并5次及真实诊断绑定5次，额外Builder.build均为0，旧版各5；完整主格式字段和id保持优先。平均码率单独有效及峰值单独有效均可快返，保留原字段值。七个字段任一缺失时仍各构建一次并仅补缺项；空文本、零尺寸、零码率保留原补全，fallback无可补数据时仍走原路径，不擅自扩大优化。
- 下一轮完整主格式从1920x1080切到640x360立即更新且无复制；再缺失width时从track补为1280x360并构建一次。既有同引用/空输入快返、全部字段补全及不改写输入的断言均保留并通过。C49旧相等不同对象分配预期按本轮明确范围更新，内容相等断言仍保留。
- Lead于2026-12-01 20:59 CST审查生产与测试完整diff、四份本轮XML后接受；scoped git diff --check通过。范围仍仅三任务文件，两份初始脏文档由guard保护。遗漏字段导致错误快返、码率来源误判、主格式优先级丢失、输入改写及下一轮状态陈旧风险均通过最小条件及行为验证处理，未发现本轮未处理的新产品缺陷。
- 红绿无测试环境或夹具失败；通过后生产和测试未再修改，不重复运行成功检查。单次--no-build-cache沿用既有缓存锁规避，不改构建配置；既有API/Gradle弃用提示不属本次范围。纯逻辑对象复用无布局/样式变化，无视觉前后图要求。
- 收益只计完整主格式场景额外Format.Builder.build 5→0；不完整主格式仍走原复制路径，并增加一次短路完整性检查，未测该分支耗时，也不声称所有场景CPU更快。未测帧率、功耗或整机收益。未推送、未独立打包/安装APK、未操作设备。完整仓外证据目录F:/temp/webhtv-tvperf/complete-format-stage/。

## Recovery anchor

- C56运行1/3：有效红灯、最终38/38回归和Lead验收完成，无未验证生产编辑或未处理新缺陷。
- 三文件仅Controller、扩展FormatReuseTest及本文；基线e1a1793fbaf0ed751c0722673141ec5fdd4697aa，两份初始脏文档不归本任务。独立revert回退；提交和annotated恢复标签以task_guard finish成功输出为闭合凭证。
- 唯一下一动作：task_guard finish原子本地提交及恢复标签，不重跑成功检查。
