# C-TV-PERF-38 — 只在显示时生成动态网络保护文字

## 范围与最小设计

- L1 / quick-fix，Lead直接执行，运行1/3；dev4基线 f8ae378afb3945f5c075bf4320fe6cf65b9a05fe。允许路径仅PlayerOsdController.java、新增PlayerOsdNetworkStrategyTest.java、本文。task_guard保护初始脏文件docs/C-TV-PERF-16-detail-overlap.md与docs/upstream-player-dependency-merge-assessment-2026-08-20.md，不编辑或暂存。
- 完成标准：沿用getDiagnostics已有的“Exo且不是本地文件”显示条件，仅在此条件满足时读取状态/支持倍速并格式化动态网络保护行；可见行仍每次读取最新值。非Exo或本地文件不再产生被丢弃的策略文字。不改显示规则、采样、布局、时序、播放参数、依赖、接口或设备设置。
- 2026-12-01 10:17 CST（UTC+8）锁定范围；测试与实现8–12分钟、验收和本地闭合3–5分钟，目标10:28–10:34。不推送、不独立打包/安装APK、不操作设备。
- 选择证据：PlayerOsdController.java:1022–1026每次无条件生成strategy，:1073仅在player.isExo()且!localSource显示；同方法:1037–1038已采用按内核条件计算MPV专用文字的既有模式。PlayerManager.java:745–746的支持倍速getter仅返回字段，:698–699读取当前播放倍速；getNetworkProtectionText读取现有状态，不推动网络保护采样。这里只改变展示文本的求值时机，不改变策略本身。
- 先检查的文字缩放候选已排除：本机Android9 TextView原始instrumented字节码显示setTextScaleX内部先比较mTextPaint.getTextScaleX，相同则返回；不叠加同型保护，不把框架已避免的布局重新算作收益。
- 对比：不改仍有无用的格式化/字符串构造；缓存整行会增加失效责任并可能陈旧；采用现有显示谓词惰性计算，不加缓存/helper/公共API。本项是既有按内核条件格式化的局部补全，不涉及新的设计或上游依赖研究。

## 验证设计与回退

- 新测试走真实setDiagnosticsPanel/getDiagnostics/formatNetworkProtectionRatio/join及TextView，计数DecimalFormat子类调用super.format观察真实数值格式化。仅替代PlayerManager数据边界、采样启动/停止与GPU/资源requestSample，不启动真实播放核心或设备采样，不替代被测策略生成/绑定方法。
- 移除惰性条件应使隐藏场景5次刷新格式化10次而非0；把整行缓存会被同Controller上数值/状态/内核/URL与Locale变化用例捕获；错误删除可见行会被远程Exo文字断言捕获。不能以私有字段不存在作为红灯。
- 新用例覆盖IJK/MPV/系统远程、Exo file/content/绝对路径、Exo远程新数值/状态、片源与内核切换、空状态和Locale变化。显示效果、行内容/顺序仍由真实文本断言及相邻回归验证，属逻辑-only，无布局/样式变更。
- 最终选择新增套件、C33比率格式、C32诊断绑定、PlaybackDiagnosticsSourcePolicy和既有屏显设置定向ARMv7回归。收益只描述未显示行的真实格式化/读取次数，不外推CPU、帧率、功耗或整机提速。
- 成功后task_guard finish本地原子提交与annotated recovery tag；回退为单独revert，不推送。

## 实施与验收

- 原实现首轮：2项远程Exo显示/Locale用例通过，2项隐藏格式化断言有效失败，1项切换用例因MPV夹具getVideoPlaybackDetails返回null而未到断言；后者不作为产品回归。已只给该PlayerManager数据边界补返回其约定的PlayerEngine.VideoPlaybackDetails.empty，没有修改生产decoderText来迎合夹具。
- 修正后的完整旧实现红灯：5项中2通过、3项均为预期AssertionError；非Exo与本地场景各5次刷新，期望0次格式化、实测10；4次切换中仅2次显示，状态读取期望2、实测4。错误/跳过0，用时72秒。证据c38-red-corrected.log、c38-red-corrected.xml，初轮日志/XML另保留为c38-red.log/xml。
- 最小生产差异仅getDiagnostics中的strategy求值：先按原函数计算localSource，再以原显示条件player.isExo()且!localSource包住状态/支持倍速/当前倍速的读取和join格式化。最终row条件、网络行的消费/吞吐读取、采样请求与其余诊断生成完全不动。无字段/helper/API或缓存变更。
- 最终唯一绿灯命令：`./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdNetworkStrategyTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdRatioFormatTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdDiagnosticsTextBindingTest --tests com.fongmi.android.tv.player.PlaybackDiagnosticsSourcePolicyTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --offline --console=plain`。174秒退出0，5份开始时间后生成的新鲜XML：新增5、比率格式2、诊断绑定7、片源策略2、屏显14，共30/30通过，失败/错误/跳过0。日志c38-green.log及green-TEST-*.xml，未重复运行成功的检查。
- 新套件实测：IJK/MPV/系统远程各5次、本地Exo的file/content/绝对路径各5次，均formats=0、statusReads=0、supportedReads=0。旧红灯在对应首个非Exo与本地场景均formats=10；测试使用真实DecimalFormat super.format计数，不以格式器字段是否存在作为收益证据。其它内核与路径循环的绿灯覆盖不冒称独立逐个旧版测量。
- 远程Exo仍逐次读取：正常/1.25x/0.85x变更为手动倍速时停用/1.50x/2.00x，两个刷新格式化4次，状态与支持倍速各读取2次；同一Controller在远程Exo→本地Exo→远程MPV→远程Exo后立即正确隐藏/恢复且使用3.00x新值。空状态不增加多余分隔符、US→Germany的逗号小数格式均保持原规则。
- 2026-12-01 10:29 CST Lead最终diff验收及git diff --check通过。仅原定三文件，生产单个差异块8行增加/5行删除，原最终row条件与其它逻辑未动。初始脏文件仍由guard保护。MPV夹具NPE已修正并完成红绿复验；错误隐藏可见行、状态缓存陈旧、片源分类和Locale风险均有真实绑定/文字断言与相邻回归，无未处理产品缺陷。
- 纯逻辑惰性求值：不更改布局/样式或文字，显隐和字符串输出经真实TextView断言验证，不是视觉样式变更，无新增截图要求。构建输出含既有ARMv7定向CXX5202单32位ABI与Gradle弃用提示，本任务未改ABI/构建配置，不扩界处理。
- 收益严格限于不显示的策略文字路径：每次刷新不再进行这两次比率格式化及策略join/状态、支持倍速读取；其它显示行和底层网络保护、监控采样仍正常工作。未测量全应用分配量、CPU、帧率、功耗或电视整机收益。
- 仓外证据目录：`F:/temp/webhtv-tvperf/network-strategy-stage/`。未推送、未独立打包/安装APK、未操作设备。

## Recovery anchor

- C38运行1/3；有效旧版红灯、最终30/30定向回归、Lead最终diff验收和收益边界记录均已完成。三任务文件仅Controller、新增NetworkStrategyTest及本文。
- 回退为独立revert本任务提交；提交及annotated recovery tag以task_guard finish成功输出为闭合凭证，不推送。
- 唯一下一动作：task_guard finish原子本地提交及恢复标签，不重跑已通过的检查。
