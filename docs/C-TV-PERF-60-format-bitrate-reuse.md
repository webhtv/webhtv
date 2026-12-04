# C-TV-PERF-60 — 格式回退码率复用一次解析结果

## 范围与最小设计

- L1 / quick-fix，Lead直接执行，运行1/3。dev4基线e5ad699cd3d01513401401b077811a248e8dd2e1。仅允许app/src/main/java/com/fongmi/android/tv/ui/custom/PlayerOsdController.java、app/src/testLeanback/java/com/fongmi/android/tv/ui/custom/PlayerOsdFormatReuseTest.java、本文。guard保护初始脏文件docs/C-TV-PERF-16-detail-overlap.md及docs/upstream-player-dependency-merge-assessment-2026-08-20.md，不编辑或暂存。
- 2026-12-01 22:37 CST（UTC+8）定界；红绿/实现8–13分钟、验收及本地闭合3–4分钟，目标22:48–22:54。首次夹具编译错误额外耗时111秒，随后只完成必要修正、回归及闭合，不扩界或重复成功检查。
- 完成标准：在primary无正码率时，将formatBitrateValue(fallback)的原始int结果局部复用于正数判定及setAverageBitrate，不再重复解析备用格式。原null/同引用早退、完整主格式快返、七项补全规则与字段优先级不变；主格式码率为正时仍不读备用码率，不跨刷新缓存。
- 证据：PlayerOsdController.java:1357原条件在备用码率为正时调用该解析两次；解析器只读不可变Format字段。bundled third_party/maven/androidx/media3/media3-common/1.11.0-alpha01-fongmi/*-sources.jar的Format.java:430–444提供average/peak setter，:1295–1297的bitrate由peak（不为NO_VALUE）或average导出。WebHTV保持原formatBitrateValue的bitrate/average/peak正值选择顺序，不重新定义码率策略。
- 沿用C59局部结果复用。保持不变保留无用读取；局部int最窄，采用；全局缓存/改写解析器/其他合并条件会扩大责任或陈旧风险，不采用。不修改播放器、调度、网络行为、媒体格式本体或公共接口；无需重复外部设计研究。

## 实施与验证

- 复用C49/C56既有FormatReuseTest与真实Builder观察器，新增4项，共17项。新增BitrateValueObserver只在mergeFormat期间计数对其fallback同一引用的解析，merge及解析均Shadow.directlyOn调用真实方法；用try/finally恢复观察范围。未替换格式补全/显示结果，计数不混入主格式完整性检查或显示解析。原locale/屏显设置恢复保留，复用C38采样Shadow，未修改共享测试类。
- 首轮111秒在测试编译阶段失败：新夹具用了不存在的Format.Builder.setBitrate，未到断言，不能算红灯。读取本地已打包Format源码后删除无效API，修正字段/空输入构建期望，并将观察范围收紧到merge内fallback。生产在有效红灯前未改；证据c60-red.log、c60-red-start.txt。
- 修正后有效红灯76秒：17项中14通过、3项仅预期解析次数AssertionError，失败/错误/跳过分别3/0/0。五次正回退合并及真实诊断绑定各fallbackParses=10（期望5）；平均/峰值三例6（期望3）。先行字段和显示断言均通过，null/零/未知备用码率用例及原13项通过；证据c60-red-fixture.log/xml及start.txt。
- 最终生产diff仅将原primary无正码率条件保持在原位置，内部先解析一次fallback赋给局部int，再以原>0判定设置平均码率。Builder构造和其余setter不变，没有字段/helper/API或跨轮缓存。
- 最终唯一绿灯命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdFormatReuseTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdMediaBitrateReuseTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdVideoDetailsReuseTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdTrackSnapshotTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --offline --no-build-cache --console=plain。125秒退出0，BUILD SUCCESSFUL；开始时间后生成的5份新鲜XML：格式17、总码率7、视频详情/尺寸9、轨道6、屏显设置14，共53/53通过，失败/错误/跳过0。证据c60-green.log、c60-green-start.txt、green-TEST-*.xml。
- 受控五次正回退合并及真实诊断绑定各fallbackParses=5，旧版各10；缺失主码率时仍每轮build一次，未计为减少Format分配。仅average、仅peak、average与peak同时有效时分别按原规则补为2000000、3000000、3000000；输入不改写，结果peak字段不由本次回退赋值。有正码率但缺色彩的主格式保持原average和peak且备用码率解析0次；null/零/未知回退不误补。
- 下一轮主格式自身具备3000000码率后，立即显示3.0Mbps，备用码率解析0、build0，原完整格式快返仍生效。原13项覆盖完整格式、字段缺失、空值、同引用和新帧格式变化，全部保留并通过。

## Lead验收与收益边界

- Lead于2026-12-01 22:55 CST接受：最终生产/测试完整diff及scoped git diff --check已审查通过，确认观察器直通/try-finally隔离、原设置恢复以及本轮5份新鲜报告。三任务文件范围未变，初始两份脏文档由guard保护。
- 风险处理：初次夹具API错误按bundled源码修正；不正确的字段预期及混入主格式/显示解析计数已在有效红灯前修正；备用码率陈旧、码率优先级变化、主格式被覆盖、完整快返失效与空回退误补均经局部设计及相应行为验证处理。未发现本轮未处理的新产品缺陷。
- 收益仅备用格式有正码率且主格式无正码率时，五次合并/绑定的备用解析10→5。初始估计按全部解析15→10描述，实际隔离计数避免包含主格式完整性检查和显示路径，本记录及交付只报告实测fallback次数；不声称全路径总解析次数。解析只是字段选择，不宣称CPU、帧率、功耗、Format分配或整机收益。
- 使用单次--offline --no-build-cache参数规避既有共享缓存锁，不改构建配置。通过后生产和测试未再修改，不重跑成功测试。既有API/Gradle弃用提示不属本范围，不升级依赖或清理。纯逻辑局部复用无布局/样式变化，不需视觉前后图。未推送、未独立打包/安装APK、未操作设备。
- 仓外完整证据目录：F:/temp/webhtv-tvperf/format-bitrate-stage/。

## Recovery anchor

- C60运行1/3：有效红灯、最终53/53回归及Lead差异验收完成，无未验证生产编辑或未处理新缺陷。
- 三文件仅Controller、扩展FormatReuseTest及本文；基线e5ad699cd3d01513401401b077811a248e8dd2e1，两份初始脏文档不归本任务。独立revert回退；提交及annotated恢复标签以task_guard finish成功输出为闭合凭证。
- 唯一下一动作：task_guard finish原子本地提交及恢复标签，不重跑成功检查。
