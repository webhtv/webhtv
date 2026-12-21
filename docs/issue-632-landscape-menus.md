# #632 横屏菜单可达性修复

## 范围与决策

- 2026-12-07，用户在只读评估后明确回复「开始吧」，批准最小可达性修复，不批准重设计或播放器行为变更。
- 基线：`dev2` / `2d12360823bfb4fbf8e99133f31573225c87532c`；初始工作区干净。
- 仅允许 `ChoiceDialog.java`、`DanmakuSearchDialog.java`、`ChoiceDialogTest.java`、`PlaybackMenuLayoutTest.java` 和本文件。复用现有安全区能力，不修改公共安全区接口、依赖、资源主题或播放器。
- 可用验证设备：`192.168.50.3:5555`，Android 9 / API 28，1920×1080，280dpi。设备当前安装版本 5.6.0；issue 未提供可核对的版本。该设备不能代表所有曲面屏或 Android 手势导航实现。

## 已有证据与最小设计

- 来源：[issue #632](https://github.com/Silent1566/webhtv/issues/632)，原始三张截图的本地缓存位于忽略目录 `build/issue-632-review/`。
- 截图中的倍速和缩放外框完整，裁切发生在内部列表；仅露出半项不能证明末项不可达。弹幕截图外观与当前程序化深色面板不同，必须用当前代码重现，不直接宣布相同根因。
- 当前 `ChoiceDialog.onStart/adaptListHeight/addList` 已有 ScrollView、高度计算和焦点滚动。弹幕搜索由标题、搜索、来源及结果区域纵向组成，手机结果区有 260dp 最大高度。
- 设计沿用已批准评估：以窗口可用区域减去非滚动内容高度约束列表，保证滚动终点可达；不缩小字体来遮掩溢出，不删除选项，不改选择回调和播放行为。仅在证据要求时修复布局/滚动提示。
- Apple HIG 的布局、滚动和可访问性原则用于评估，不把 iOS 的控件或 44pt 直接移植到 Android；参考技能本地 `hig/layout.md`、`hig/scroll-views.md`、`hig/accessibility.md`。适用本仓库窄范围既有设计修复豁免，不引入新设计或依赖。
- 不变更：成本为零但保留用户报告的不可达问题；大幅重设计：改变操作习惯且缺少授权；选定：在现有弹窗中修复经测试证实的高度/滚动缺陷。

## 验收标准

1. 用实际控件/布局建立失败先行证据，证明问题与修复对应；保留针对性回归测试。
2. 横屏首末项可见且可点击，包含长列表和较大字体；竖屏不退化。
3. 原计划的弹幕真实键盘/adjustResize 验收保留为未完成项。用户最终选择「1」，批准先交付已验证的共用菜单独立修复；本次不宣布弹幕键盘问题已解决、不关闭整个 #632。
4. 保留当前项、选择回调及 TV 焦点导航；共用代码做最小构建/测试覆盖。
5. 同场景、视口和主题 Before/After；无法取得某项时明确证据边界，不把布局探针当成端到端播放验证。
6. 通过必要验证后，任务文件原子提交并创建本地 annotated recovery tag；不推送。

## 执行与验证

- 实现子任务 run 1/3，最多修改四个已声明代码/测试文件；本文件由主代理维护。
- 16:35 CST 阻塞：已新增 `PlaybackMenuLayoutTest.java`，覆盖 Choice/Danmaku 的横屏、短视口、1.5x 字体和竖屏共 8 个实际布局测试；尚未编译或运行，不能作为通过证据。
- 原始基线构建命令：`bash ./gradlew :app:assembleMobileArm64_v8aDebug :app:assembleMobileArm64_v8aDebugAndroidTest > build/issue-632-review/baseline-build.log 2>&1`。因 `~/.gradle/wrapper/dists/gradle-9.5.1-bin/...zip.lck` 只读失败。
- 主代理两次申请该命令的缓存写入权限，分别在 120s/600s 后超时。16:35 再检查：没有后台 job，日志仍为 16:19 的原始失败；确认未启动构建，不得使用 Dec5 旧 APK 冒充基线。
- 无生产代码修改；无提交/标签；任务保护保持 active，测试与本记录为仅有未跟踪文件。
- 19:36 CST 用户选择「调整权限后继续」；19:37 基线构建获得授权并启动，随后会话切换为 danger-full-access / 不再请求审批。
- 基线构建运行 1m55 后退出 1：`compileMobileArm64_v8aDebugAndroidTestJavaWithJavac` 因 36 个既有无关测试错误失败。错误在 NextEpisodeMediaSourceDeviceTest 和 Meta2/Meta3 系列设备测试，新增 PlaybackMenuLayoutTest 无编译错误。没有使用 Dec5 旧 APK。
- 已路由此阻塞：不修无关测试、不修改 build.gradle；实现子任务 run 2/3 使用忽略目录内临时 Gradle init 配置仅包含本次 androidTest 源码，记录为定向验证而非全套设备测试通过。
- 已恢复定向构建：忽略目录中的 `build/issue-632-review/playback-menu.init.gradle` 仅包含本任务测试，临时测试包名为 `com.silent.android.webhtv.issue632.test`，以保留设备上的旧测试包。已清理该测试变体的陈旧编译/DEX 中间产物；`baseline-isolated-build-v3.log` 记录成功的新包构建。
- 当前生产代码基线在 API 28 设备上验证（`baseline-instrumentation.log`）：8 项中 3 项失败，均为 ChoiceDialog 的横屏、短视口和 1.5x 字体测量场景。短视口滚到底时末项底部为 824px、根容器仅 490px。Choice 竖屏及四项弹幕布局用例未失败；这不是对真实 IME、曲面屏或 issue 所用版本的端到端结论。
- run 3/3 只修已复现的 ChoiceDialog 裁切；弹幕布局没有相同复现则保持不变。修复后通过同一仪器测试及前后布局对照，再独立复核。

## Recovery anchor

目标：修复 #632 横屏播放菜单末项可达性，维持原有视觉风格和播放行为。
验收：ChoiceDialog 最后选项在短横屏窗口内可见、可触摸选择；原滚动、回调和 TV D-pad 导航保持工作；DanmakuSearchDialog 无行为变化。
状态：ChoiceDialog 修复验收通过；用户选择「1」，批准本次独立提交及本地恢复标签。真实 IME 验收标准 #3 保留为未完成项，不关闭整个 #632。
文件：ChoiceDialog.addList 仅添加 params.weight = 1；PlaybackMenuLayoutTest 覆盖首末项真实窗口触摸、真实 Leanback 代码路径下的注入 D-pad 往返及绘制屏障；本文件记录证据。
结果：final-mobile-instrumentation.log 为 API 28 设备 10/10；endpoint-tv-build.log 构建手机/Leanback 测试 APK 成功；final-tv-instrumentation.log 为 1/1；green-build-unit.log 中 15 个现有焦点单元测试通过；手机前后 1120x490 匹配布局图证明末项由屏外移入可达窗口。
实窗：runtime-after/final-mobile-attached-choice-short.png（1920x1080，SHA256 6a94a2214a70634fcf8a8f5c5e762ad22336f702b8395c7c8cf18d0c773e3406）显示 Option 20 与取消按钮；绘制屏障修正了先前截图取到滚动前一帧的问题。
风险处理：独立审查指出首项点击/D-pad覆盖缺口，已补测并通过；广义 androidTest 源集仍因 36 个既有无关编译错误不可用，使用隔离测试变体。DanmakuSearchDialog 测试注入 20 条结果并显式隐藏 IME，故验收标准 #3 的真实键盘/adjustResize 行为未建立；不将截图中部分可见结果单独认定为不可达。另未测物理遥控器、系统字体倍率、新系统导航 inset、曲面屏或真实播放会话。
回滚：以基线 2d12360823bfb4fbf8e99133f31573225c87532c 为锚，后续用 revert，不改写历史。
提交与恢复点：本文件随共用菜单修复及回归测试原子提交，由 task_guard finish 创建 recovery/issue-632-landscape-menus/ 前缀的本地 annotated tag；不推送。
下一步：弹幕真实 IME 场景留待单独任务，本次不继续实现或宣布解决。
