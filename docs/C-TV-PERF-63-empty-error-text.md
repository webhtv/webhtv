# C-TV-PERF-63 — 无错误信息时跳过错误文字空拼接

## 范围与最小设计

- L1 / quick-fix，Lead直接执行，运行1/3；dev4基线f592e26e56dcfa689ef73d8a5497cdd2b943fdee。允许路径仅PlayerOsdController.java、扩展PlayerOsdRebufferDurationTest.java、本文。task_guard已启动保护docs/C-TV-PERF-16-detail-overlap.md及docs/upstream-player-dependency-merge-assessment-2026-08-20.md，不编辑或暂存。
- 2026-12-01 23:37 CST（UTC+8）定界；红绿/实现9–14分钟、验收/本地闭合3–4分钟，目标23:49–23:55。不操作设备、不独立打包/安装APK、不推送。构建沿用单次--offline --no-build-cache规避已知共享缓存锁，不修改构建配置。
- 完成标准：getErrorText仅在errorCode/errorMessage/errorDecoderName/errorDiagnosticInfo/errorCause全部TextUtils.isEmpty且errorSecureDecoderRequired=false时返回原空字符串；任何一项有内容或secure=true都走原格式化。原错误行显隐、解码说明、截断格式与结论优先级不变，不缓存错误状态。
- 证据：基线Controller.java:1276–1283无错误信息时仍调用raw及最终两次join；:1286–1289解释仅由错误码驱动，所有上述字段为空时必为空。快照的errorFormat等其他字段不参与错误文字，早退只省空结果，不修改统计器或播放器。沿用C55惰性读取/C43去掉无用拼接的局部模式，不更改通用join。
- 保持不变继续空拼接；完整判空早退最窄，采用；只凭错误码判空会漏消息/解码器/安全标记/原因，不采用；跨轮缓存会隐藏新错误，不采用。无产品或外部接口变更，无额外设计研究需求。

## 验证与回退

- 复用原重缓冲/空快照11项，新增5项共16项：四内核无错误5轮错误join10→0；null和空字符串；五个文本字段与secure逐项单独出现/空白仍显示；软硬解说明/错误结论及72/73长度截断；错误清除/隐藏后恢复最新内容。
- SnapshotObserver保留原快照捕获，getErrorText及join均直通真实实现；只有getErrorText调用范围内的join计数，不混入其他诊断拼接；try/finally恢复观察状态。@After还原analytics snapshot/locale/屏显设置和静态空快照counter，采样Shadow复用C38，不修改共享测试类。
- 最终ARMv7：扩展重缓冲/错误16、C40音频4、C51播放状态7、C62加载/内核10、屏显设置14。风险相关单ABI，不全矩阵/设备。纯逻辑短路无布局/样式变化，不要求视觉前后图。
- 收益仅无错误信息路径每5轮两次空join共10→0，不声称分配字节、CPU、帧率、功耗或整机收益。通过后guard finish原子本地提交及annotated恢复标签，可独立revert回退。

## 实施与最终验收

- 有效旧版红灯111秒：16项中13通过，3项仅错误join次数AssertionError，错误/跳过0。无错误五次刷新错误join=10（期望0），null/空字段两次=4（期望0），错误清除/隐藏恢复四轮=8（期望4）；先行错误字段、显隐和结论断言通过。各字段单独出现、空白、软硬解说明及截断格式用例通过，无夹具错误。证据c63-red.log、c63-red.xml、c63-red-start.txt。四内核旧版循环在首个Exo断言处退出，不冒称逐个实测旧版次数。
- 最终生产diff仅getErrorText入口三行完整判空：五个文本字段均TextUtils.isEmpty且secureRequired为false才返回原空字符串。其他格式化、错误解释、join、诊断结论与采样频率不变；不凭错误码单独判空，不trim空白，不缓存当前错误，不改公共接口。
- 最终唯一绿灯命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdRebufferDurationTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdAudioReadTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdPlaybackStateTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdLoadingStateTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --offline --no-build-cache --console=plain。285秒退出0，BUILD SUCCESSFUL；5份开始时间后生成的新鲜XML：重缓冲/错误文字16、音频4、播放状态7、加载/内核10、屏显设置14，共51/51通过，失败/错误/跳过0。证据c63-green.log、c63-green-start.txt及green-TEST-*.xml。
- 最终四内核各连续5次无错误绑定errorJoins=0，每轮getErrorText仍真实执行并消费新快照；null/空字符串都返回空结果且不拼接。errorCode、message、decoderName、diagnosticInfo、secure=true、cause各自单独存在仍显示原错误文字；空白文本不被当作空值，实际调用两次原join。观察器调用真实getErrorText/join，计数仅覆盖错误文字范围，不混入其他诊断拼接。
- 解码初始化失败仍区分硬解/软解中文说明和原结论优先级；72字符消息/原因不截断，73字符沿用71字符加三个点的原格式，未顺带改变截断规则。错误清除后行消失且结论恢复；隐藏/关闭/控制栏/无player不消费错误，恢复后即时显示新消息。原11项重缓冲及空快照回归完整保留通过。
- Lead于2026-12-01 23:53 CST接受：最终生产/测试完整diff（c63-review.diff）、观察器直通及insideErrorText try/finally恢复、原analytics snapshot/locale/屏显设置和空工厂counter恢复、五份本轮新鲜报告均已审查；scoped git diff --check通过。范围仅原定三任务文件，两份初始脏文档由guard保护。
- 风险处理：只查错误码会漏其它信息，使用完整六项条件并逐项验证；空白/空值误判、soft/hard说明遗漏、错误恢复陈旧及统计混入其它join均通过局部设计和行为验证排除。未发现本轮未处理的新产品缺陷。
- 红绿无测试环境或夹具失败，通过后生产和测试未再修改，不重复成功检查。最终构建4分44秒，收齐结果后只记录和闭合；单次--offline --no-build-cache沿用已知共享缓存锁规避，不改构建配置。既有API/Gradle弃用提示不属本范围。纯逻辑早退，无布局/样式变化，无视觉前后图要求。
- 收益仅无错误信息时每5次刷新错误join调用10→0及相应Builder/拼接路径；有错误时仍沿用原工作，新增短路检查不代表所有场景CPU更快。未测分配字节、CPU、帧率、功耗或整机收益。未推送、未独立打包/安装APK、未操作设备。完整仓外证据目录F:/temp/webhtv-tvperf/empty-error-stage/。

## Recovery anchor

- C63运行1/3：有效红灯、最终51/51回归及Lead差异验收完成，无未验证生产编辑或未处理新缺陷。
- 三文件仅Controller、扩展RebufferDurationTest及本文；基线f592e26e56dcfa689ef73d8a5497cdd2b943fdee，两份初始脏文档不归本任务。独立revert回退；提交及annotated恢复标签以task_guard finish成功输出为闭合凭证。
- 唯一下一动作：task_guard finish原子本地提交及恢复标签，不重跑成功检查。
