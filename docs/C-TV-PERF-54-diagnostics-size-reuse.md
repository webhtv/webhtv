# C-TV-PERF-54 — 两栏诊断共用本次字号计算

## 范围与最小设计

- L1 / quick-fix，Lead直接执行，运行1/3。dev4基线7653ceb0fc1dd797c45e2231faf485d60e7cad0a。允许路径仅PlayerOsdController.java、新增PlayerOsdDiagnosticsSizeReuseTest.java、本文。guard已启动保护docs/C-TV-PERF-16-detail-overlap.md及docs/upstream-player-dependency-merge-assessment-2026-08-20.md。
- 2026-12-01 20:05 CST（UTC+8）定界；红绿/实现9–15分钟、验收及本地闭合3–4分钟，目标20:17–20:24。不操作设备、不独立打包/安装APK、不推送。测试命令用--offline --no-build-cache，避开C53已确认的共享构建缓存锁，不改构建配置。
- 完成标准：setDiagnosticsPanel及setTextSize各自在原首个诊断字号赋值位置取得一次getDiagnosticsSp，供两栏setTextSize使用；下一次绑定仍重新求值。不改变SP单位、miniSp限制、横屏10.2/竖屏8.0及方形视口判定，继续调用两栏TextView.setTextSize，不缓存已绑定尺寸，不改布局/颜色/周期。
- 证据：Controller.java:438–439、968–970两个入口各读两次getDiagnosticsSp；:471–474每次检查方向并Math.min(miniSp,target)，isLandscape:477–480查询root尺寸或显示metrics。局部复用沿用C51/C52，保留不变有冗余，跨绑定缓存会漏方向变化，均不采用。

## 验证与回退

- 新7项：真实getDiagnosticsSp观察器校准；面板入口5轮10→5、统一字号入口5轮10→5；两入口横竖/方形切换；miniSp 6/8/9/10.2/14上限；隐藏/关闭/控制栏/无player不求值与竖屏恢复；外部改写后仍恢复真实字号。真实TextView像素字号按已知SP与scaledDensity验证，观察器调用真实尺寸计算。
- 测试复用已有DiagnosticsSourceShadow仅控制诊断内容及屏蔽采样外部动作，绑定与字号计算不替换；不改变测试共享类，屏显设置保存恢复。用既有C34截图用例同一1280x720场景/主题生成Before与After并比对，覆盖字号相关视觉风险。
- 最终定向ARMv7运行新字号7、C34文字颜色、C43诊断拼接、诊断文字绑定及屏显设置；不全ABI或设备。收益仅两个入口各5次绑定计算10→5，不声称CPU/帧率或整机收益。完成后guard finish原子本地提交及annotated恢复标签，可独立revert回退。

## 实施与最终验收

- 有效旧版红灯51秒：新7项中真实观察器校准通过，其余6项仅重复计算次数AssertionError（两入口5轮各10/5；miniSp40/20；方向切换20/10；外部恢复4/2；隐藏恢复2/1），错误/跳过0。实际字号、文字、方向和上限断言通过。C34截图用例1/1通过，Before已取得。证据c54-red.log、red-TEST-*.xml及before/c34-current.png。
- 生产仅在setDiagnosticsPanel和setTextSize原首个诊断字号读取位置各增加float diagnosticsSp局部变量，供两栏setter使用；getDiagnosticsSp自身、颜色/显隐/宽度/周期不变。每次绑定仍重新计算且调用两个TextView.setTextSize，外部改写仍能恢复，无字段缓存、API或布局改动。
- 最终唯一绿灯命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDiagnosticsSizeReuseTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdTextColorBindingTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDiagnosticsConcatTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDiagnosticsTextBindingTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --offline --no-build-cache --console=plain。61秒退出0，BUILD SUCCESSFUL；5份开始时间后生成的新鲜XML：字号7、颜色4、拼接6、诊断文字7、屏显设置14，共38/38通过，失败/错误/跳过0。证据c54-green.log、c54-green-start.txt和green-TEST-*.xml。
- 新套件实测两个入口各连续5次绑定sizeReads=5，旧版均10；横屏10.2sp、竖屏8sp、方形按横屏规则，miniSp 6/8/9/10.2/14上限及每次切换实时计算均保持原行为。关闭/隐藏/控制栏显示/无player时面板入口不求值；恢复竖屏为8sp；外部改写两栏字号后两个入口均恢复正确值。
- 视觉证据：同Theme_App、1280x720、六栏固定文本，before/c34-current.png与after/c34-current.png均20848字节，SHA-256均b981dbfecbe0ca3a3a3cf2c0bca27d76e704dbe685718815c9735fd6730f4f39，完整PNG字节一致。Before时间20:08:41、After时间20:11:26（CST），均为本轮生成。Lead查看After；既有C34用例setTextAndVisibility强制全部六栏可见，左上角重叠是这一人工夹具场景，Before相同，不是本轮引入的布局变化；截图仅用于同场景回归，不冒称正常播放或设备视觉验收。
- Lead于2026-12-01 20:27 CST审查最终两处生产diff、真实方法直通观察器、设置恢复、五份新鲜XML与一致截图后接受；scoped git diff --check通过。三任务文件范围不变，两份初始脏文档继续由guard保护。方向陈旧、miniSp上限丢失、外部改写不能恢复、测试设置泄漏及视觉差异风险均由局部设计和相应验证处理，未发现本轮未处理的新产品缺陷。
- 本轮红绿无测试环境或夹具失败，沿用单次--no-build-cache避免既有共享锁，未修改构建配置。既有API/Gradle弃用提示不属本次范围，不升级依赖。最终审查时已超过20:17–20:24预计窗口；测试分别51秒和61秒，未把额外经过时间归因于构建，之后仅记录/本地闭合，不扩界或重复成功检查。生产和测试通过后未再修改。
- 收益仅两个入口各5次绑定时字号计算10→5；两栏setter继续执行，不声称减少布局次数、CPU、帧率或整机收益。未推送、未独立打包/安装APK、未操作设备。完整证据目录F:/temp/webhtv-tvperf/diagnostics-size-stage/。

## Recovery anchor

- C54运行1/3：有效红灯、最终38/38回归、Before/After字节一致及Lead验收均完成，无未验证生产编辑或未处理的新缺陷。
- 三文件仅Controller、新增DiagnosticsSizeReuseTest及本文；基线7653ceb0fc1dd797c45e2231faf485d60e7cad0a，两份原有脏文档不属于任务。独立revert回退；提交及annotated恢复标签以task_guard finish成功输出为闭合凭证。
- 唯一下一动作：task_guard finish原子本地提交及恢复标签，不重跑成功检查。
