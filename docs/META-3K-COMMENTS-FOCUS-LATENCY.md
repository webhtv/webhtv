# META-3K 评论原文焦点与加载延迟

## 目标、边界与决定
2026-12-06 17:09 CST，dev2基线32db80c59615e0b308a342be06bac38ea6b78c0e，初始脏文件0；用户报告评论慢及原文按钮聚焦时摘要消失。L2-Clear，Lead-Core修复共享焦点滚动，独立只读子任务comment-latency run1/3诊断延迟。quick-fix guard限定6文件：MetadataCommentsView、TmdbDetailActivity、MetadataCommentsViewTest、StandaloneMetadataWiringTest、InlineMetadataDeviceTest与本文。数据/外部请求暂不改；仅5557隔离包，正式设置不动，无push。

## 最小设计与验收
- 现状证据：MetadataCommentsView:95,138-173只有More请求末条摘要；EntryRow:356原文按钮没有对应上下文滚动；TmdbDetailActivity:6080,11565只豁免More，普通按钮顶部对齐覆盖摘要。用户截图与/tmp/webhtv-meta3k/before-live.png在当前隔离包复现（原文上方自身摘要不见，下一条仍在）。
- 既有标准：apple-design/references/hig/focus-and-selection.md与scroll-views.md，2026-12-06读取，来源Apple HIG；焦点必须保持上下文且不主动换焦点。继承上一任务同一设计，复用More视口/clipToPadding计算，不引入新视觉或服务协议；无需重新作广泛外部调研。
- 比较：不改保留缺陷；仅滚动按钮仍失去摘要；选共享按对应行计算的上下文矩形，并让独立宿主不再覆盖这类控件的滚动。保留老isViewMoreAction接口，新增上下文判定供宿主调用。超高摘要受视口约束，按钮始终可见，优先正文；手机触摸行为不变。
- 验收：焦点单测先红后绿；两宿主真实DPAD上下移动原文时各自摘要完整可见；More/面板返回焦点已有断言继续过；Before/After同viewport/theme。延迟结论区分实际请求链事实与缺测数据，不宣称未经测量的速度提升。
- 预计17:21完成，约3分钟定位、4分钟修复、5分钟定点构建/设备验证。回退基线为META-3J标签recovery/META-3J-COMMENTS-DESIGN/20261206165657-32db80c59615。

## 用户批准的加载优化（17:16）
用户选择“一并优化”，额外允许DetailMetadataSession.java与MetadataCommentsSessionTest.java两路径，总计8；guard无extend命令，仅追加批准scope，保持同一guard/base/protected。拓扑Hybrid：Lead处理共享焦点/宿主契约与设备验证；同一comment-latency继续2文件实现（实现brief run1/3），避免重复诊断。
- 根因：DetailMetadataSession:79,102-118,429-474仅onResolved启动评论，未绑定/豆瓣pin不依赖通用解析却等待其网络任务。MetadataRepository:501-537要求非豆瓣pin有verified snapshot，必须保留等待。
- 决策：不改保持已证串行等待；无现成上游补丁，盲目全部并行会破坏非豆瓣pin；选有限提前调度，复用现有worker/UI回调及token/revision/pin/current-resource检查，防重复首屏请求，不改Repository与API。
- 证据：本仓库上述源码与MetadataCommentsSessionTest（base32db80c59615，2026-12-06，直接一手）；Android官方Java异步任务说明 https://developer.android.com/develop/background-work/background-tasks/asynchronous/java-threads （2026-12-06，官方来源模型提取，说明现有Executor后台网络与主线程结果分发，不能作为延迟测量）。该修复无上游候选/第三方依赖/二进制，故上游commit、PR/issue及ABI无适用对象；成熟本地controller/engine取消与缓存测试为生命周期先例，不另引入框架；不作普遍性能/算法主张，论文及跨框架benchmark不适用。
- 验收：先证明通用任务未完成而首批评论可READY（未pin与豆瓣pin）；通用任务完成后不重复；非豆瓣pin仍等snapshot；换资源/政策/关闭不发布旧结果。只证明消除前置串行依赖，不宣称线上具体秒数。无新依赖/包体/设置/协议变化，按原子提交回退即可。
- 原文焦点RED：focus-red.log 22s，断言original link restores its own entire summary失败，确认测试测中根因。批准后的目标17:25 CST，停止可选探索。

## 实施与定点验证
- Lead复用视口上下文矩形，原文按自身EntryRow、More按末条；独立宿主的即时和延后通用对齐均不再覆盖这两类焦点。单元测试先复现摘要被裁切，更新测试坐标到带内边距的滚动容器坐标系，收敛后不减少可见性断言；仪器增加逐条DOWN/回到上一条UP的正文和按钮全高、相对位置、真实焦点检查，保留More与阅读面板返回检查。
- 会话调度comment-latency实现run1/3验收：session-red.log 9项、3个预期红；session-green.log 9/9。Lead审查提前回调的token、resource、bound、revision、enabled、pin、availability条件，验证现有controller去重和旧回调失效，未改匹配/缓存/拉取规则。
- 17:31 CST：acceptance-build.log成功（1m46s）；TV View14+Wiring18+Session9 = 41/41、手机View14+Session9 = 23/23，无跳过；TV ARM64隔离app/test构建成功。git diff --check通过，未出现越界文件。设备脚本首次在安装前因本机Python 3.10不支持hashlib.file_digest中止，已改用兼容SHA-256。

## 设备验收（5557）
- 同主题、1920×1080、独立详情同场景：安装仅限隔离测试包，在旧app跑新用例，原文按钮焦点正确但自己的摘要只可见12/65像素，测试按预期失败；更新隔离app后同场景画面完整显示第0条摘要及焦点，两个宿主用例2/2通过。逐条DOWN与UP、More显示末条、阅读面板返回原焦点均通过。原生入口留有After，未采集该入口同场景旧帧。
- 证据目录 `/tmp/webhtv-meta3k/evidence/{before,after}`，匹配截图 `standalone-review-original-down-focus.png`；原生 `native-review-original-up-focus.png`。设备日志 `before-instrument.log`、`after-instrument.log`。测试用本地fixture，不用于量化线上加载速度；手机只跑单元测试。
- APK包名及安装后SHA-256校验通过，正式版24个受保护配置指纹无变化。已启动 `com.silent.android.webhtv.meta3etv/com.fongmi.android.tv.ui.activity.HomeActivityCurrent`，`Status: ok`。

## Recovery anchor
META-3K验证通过；dev2基线32db80c59615e0b308a342be06bac38ea6b78c0e，获批8路径，初始脏文件0。本文随本任务原子提交，恢复标签由guard生成；未授权推送。需回退可使用META-3J标签。仅剩guard收尾，成功后无待办。
