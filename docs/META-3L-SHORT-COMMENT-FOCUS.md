# META-3L TV 短评整条焦点

## 目标与边界
2026-12-06 17:40 CST，L1 quick-fix，Lead直接执行；dev2基线2d5fa1cf476deb544c7e07580de4dd0cbfbb72a9，初始脏文件0。用户要求短评选中整条，包括用户名和评分，不再只选正文。限定4文件：MetadataCommentsView.java、MetadataCommentsViewTest.java、InlineMetadataDeviceTest.java与本文。保留长评原文焦点、More、手机触摸与加载调度。设备仅5557隔离包，不动正式设置，不推送。

## 最小设计与验收
- 当前MetadataCommentsView.EntryRow:351,395和updateVerticalFocusLinks:288把焦点背景、可聚焦状态和导航挂在body，元数据在容器之外；用户截图与/tmp/webhtv-meta3l/before-live.png是Before。
- 复用MetadataCommentsStyle.row既有整行通用样式，不新建视觉体系；将短评焦点、ID及上下链接移至EntryRow，正文取消独立焦点，内边距包住整条内容。既有handlesContextualFocus与requestContextOnScreen按整行处理，避免宿主只对齐正文。长评只保留原文按钮焦点，手机不新增行焦点。
- 本次用户明确选择整条评论为焦点单位；只框正文不满足目标，不新增点击动作、不增卡片按钮。延续META-3K已采纳的焦点上下文标准（Apple HIG focus-and-selection/scroll-views），本地已有样式和滚动算法，无外部依赖或新架构，局部修复无需重复研究。
- 验收：单测先红后绿，证明行可聚焦且正文不可聚焦、导航链完整、行复用到长评不残留、手机不新增焦点；匹配旧新fixture截图，5557两宿主实际DPAD选中整行，用户名/评分/正文全部可见；保持More、长评与返回用例。
- 预计8分钟，17:48收尾：测试与改动3分钟、定点构建2分钟、设备/文档/提交3分钟。回退锚点recovery/META-3K-COMMENTS-FOCUS-LATENCY/20261206173414-2d5fa1cf476d。

## 验证与交付
- 两项定向回归先RED（focus-red.log，2/2预期失败）：整行不是焦点，聚焦正文会裁切元数据；修复后完整View16项TV及手机均通过，TV宿主Wiring18项通过，合计50/50，无跳过。定点ARM64隔离TV app/test构建成功（acceptance-build.log，53s）。
- 仅将TV短评的焦点、背景、导航挂到EntryRow，正文不再独立聚焦，复用现有上下文滚动与样式；长评切换复用行取消行焦点，保持原文按钮焦点；手机不增加行焦点，加载与匹配未改。Lead已审查生产diff、回归覆盖及最终截图，无未处理的本次回归。git diff --check通过。
- 5557同一fixture、1920×1080、同一深色主题对比：旧版只正文聚焦且元数据被裁切，新的整行断言按预期失败（before-instrument.log）；新版真实DOWN逐条、UP返回整行焦点，用户名/日期、评分、正文都在焦点框内且全高可见。独立与原生入口2/2通过（after-instrument.log），原文、More及阅读面板返回原有用例保留且通过。
- 截图：/tmp/webhtv-meta3l/evidence/before/standalone-short-row-focus.png 与 /tmp/webhtv-meta3l/evidence/after/standalone-short-row-focus.png；原生After为after/native-short-row-focus.png（该入口无同场景旧帧）。
- 包名及安装后APK SHA-256核对一致；正式版24项保护配置哈希不变。最新TV隔离版com.silent.android.webhtv.meta3etv已启动HomeActivityCurrent，Status: ok。手机仅单测，未声称物理手机验证。
- 17:48目标未赶上设备验收，已告知延长约3分钟且停止可选工作；设备定点验收后立即收尾。不推送。

## Recovery anchor
META-3L已通过代码/单元/TV设备与视觉验收，4路径，无初始脏文件；本文随原子提交，guard生成恢复标签。唯一剩余动作：guard finish提交标签，成功后无待办；回退用上述META-3K标签。
