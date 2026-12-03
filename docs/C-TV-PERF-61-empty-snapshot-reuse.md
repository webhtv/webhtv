# C-TV-PERF-61 — 非Exo诊断复用不可变空analytics快照

## 范围与最小设计

- L1 / quick-fix，Lead直接执行，运行1/3。dev4基线2f319a25337d6f309901b7794f55462acdac09ba。仅允许PlayerOsdController.java、扩展PlayerOsdRebufferDurationTest.java、本文。task_guard已启动保护docs/C-TV-PERF-16-detail-overlap.md及docs/upstream-player-dependency-merge-assessment-2026-08-20.md，不编辑或暂存。
- 2026-12-01 23:02 CST（UTC+8）定界，红绿及实现9–15分钟、验收及本地闭合3–4分钟，目标23:14–23:21。无推送、设备操作、独立打包/安装APK。测试单次--offline --no-build-cache规避已知共享构建缓存锁，不改配置。
- 完成标准：Controller新增private static final空Snapshot常量，getDiagnostics非Exo分支复用它，不再每轮调用Snapshot.empty()创建对象。Exo仍每轮调用getSnapshot取得实时数据；不改变空值字段、原生重缓冲来源、诊断文案/优先级或刷新频率，不修改公共empty工厂或统计器。
- 证据：Controller.java:1012非Exo逐轮调用Snapshot.empty；PlaybackAnalyticsListener.java:956–959 immutable record包含空String、null Format与基本类型，每次empty均new Snapshot。Controller消费者不使用snapshot身份或修改该记录。空记录所有引用字段均null或不可变String，无跨刷新可变播放数据可缓存。
- 保持不变继续分配；控制器内部常量最窄，采用；改公共工厂影响所有消费者和外部身份契约，不采用；不缓存Exo活动snapshot、不扩大播放器边界。

## 验证与回退

- 复用既有6项RebufferDurationTest，新增5项共11项：真实empty工厂观察器校准并验证全部22个字段/仍每次创建独立对象；IJK/MPV/系统5轮工厂调用5→0；两个Controller共享空哨兵但原生数据独立；Exo/非Exo往返切换无错误或统计串用；关闭/隐藏/控制栏/无player不消费snapshot，恢复使用最新原生统计。
- 观察器直接调用真实Snapshot.empty和getErrorText；绑定、原快照消费及结论真实执行，计数在Controller完成构造后复位，收益不包含首次类初始化的一次空快照分配。analytics snapshot、locale、屏显设置及测试counter恢复，GPU/resource/controller采样Shadow复用C38，不修改共享测试类。
- 最终ARMv7：重缓冲/空快照11、C40音频4、C38网络保护5、C55系统代理7、屏显设置14。风险相关单ABI，不全矩阵/设备。纯不可变对象复用，无布局样式变化，无视觉前后图要求。
- 收益仅每轮非Exo空工厂调用5→0及相应new Snapshot路径；全类初始化仍创建1份，无分配字节/CPU/帧率/功耗/整机基准。guard finish原子本地提交及annotated恢复标签，可独立revert回退。

## 实施与最终验收

- 有效旧版红灯187秒：11项中7通过（原6项及真实empty工厂校准），新增4项仅空工厂次数AssertionError，错误/跳过0。五次非Exo刷新创建5份（期望0），两个Controller2份（期望0），Exo/非Exo往返2份（期望0），隐藏恢复1份（期望0）；全部先行字段/文案/来源断言通过，无夹具错误。证据c61-red.log、c61-red.xml及start.txt。三内核旧版循环在首个IJK断言处退出，不冒称逐个实测旧版次数。
- 生产最终diff仅两处：声明Controller内部private static final EMPTY_DIAGNOSTICS_SNAPSHOT，以及getDiagnostics的非Exo分支使用它。Exo仍每轮调用getSnapshot；公共empty工厂仍每次构造独立记录，统计器/刷新频率/所有诊断判断和显示逻辑不动。
- 最终唯一绿灯命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdRebufferDurationTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdAudioReadTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdNetworkStrategyTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdSystemProxyReadTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --offline --no-build-cache --console=plain。166秒退出0，BUILD SUCCESSFUL；5份开始时间后生成的新鲜XML：重缓冲/空快照11、音频4、网络保护5、系统代理7、屏显设置14，共41/41通过，失败/错误/跳过0。证据c61-green.log、c61-green-start.txt、green-TEST-*.xml。
- 最终IJK/MPV/系统各5次绑定empty工厂调用0，传入错误文字消费路径的5份snapshot均为同一引用，全部22个字段独立按字面期望保持空值；原生count仍每轮读取。两个Controller共享该空记录但各自显示1次/3.5秒、2次/8秒，统计未串用。
- Exo显示真实错误和2次/4.5秒快照，切MPV后使用全空哨兵并显示原生3次/8秒，错误行消失、结论正常；随后Exo读新的4次/6秒快照，再切IJK读最新原生5次/9.5秒。两个非Exo刷新复用相同空引用，Exo取得各自实时对象，没有活动快照缓存。
- 关闭/隐藏/控制栏/无player不消费snapshot，恢复后显示最新原生1次/3.5秒且无需新建空记录。真实公共empty工厂校准仍2次调用创建2个不同对象；不是修改全局工厂身份契约。原6项重缓冲回归及4组相邻回归均保留并通过。
- Lead于2026-12-01 23:13 CST接受：最终生产/测试完整diff、真实静态工厂及getErrorText直通观察器、实例级捕获/静态counter复位、原analytics snapshot/locale/屏显设置恢复和本轮5份新鲜报告均已检查；scoped git diff --check通过。三任务文件范围不变，两份初始脏文档由guard保护。
- 风险处理：共享空记录只含不可变空String、null及基本值，避免共享可变Format或活动统计；public factory未改，首轮静态初始化成本明确隔离于计数；Exo/非Exo错误与重缓冲数据串用、隐藏恢复陈旧及测试静态状态泄漏均由设计和行为回归排除。未发现本轮未处理的新产品缺陷。
- 收益仅非Exo每5次刷新空工厂调用5→0及其new Snapshot路径。类初始化仍创建1份且在类生命周期内保留，包括仅Exo使用控制器时的这份固定空值；不声称全场景分配都降低，未测分配字节、CPU、帧率、功耗或整机收益。
- 红绿无测试环境或夹具失败，成功后生产和测试未再修改，不重复成功检查。单次--offline --no-build-cache沿用既有共享缓存锁规避，不改构建配置；既有API/Gradle弃用提示不属本范围。纯逻辑对象复用无布局/样式变化，无视觉前后图要求。未推送、未独立打包/安装APK、未操作设备。
- 完整仓外证据目录F:/temp/webhtv-tvperf/empty-snapshot-stage/，最终scoped差异另存c61-review.diff。

## Recovery anchor

- C61运行1/3：有效红灯、最终41/41回归及Lead差异验收完成，无未验证生产编辑或未处理新缺陷。
- 三文件仅Controller、扩展RebufferDurationTest及本文；基线2f319a25337d6f309901b7794f55462acdac09ba，两份初始脏文档不归本任务。独立revert回退；提交及annotated恢复标签以task_guard finish成功输出为闭合凭证。
- 唯一下一动作：task_guard finish原子本地提交及恢复标签，不重跑成功检查。
