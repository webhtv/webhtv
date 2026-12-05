# 手机端自定义按钮重复布局修复

## 范围与决定

- 用户批准 2026-12-05 只读诊断提出的最小修复：仅在左右按钮条 width 或 topMargin 实际变化时调用 setLayoutParams，保留全部尺寸、方向和显隐公式。
- quick-fix；基础 dev1@712d2d83928caed2538736a285c11518633e9acb。仅修改手机端 VideoActivity、VideoActivityCustomButtonLayoutTest 和本记录。
- 保护原有 .scratch-goal/ 与两个未跟踪 ProxyChunkedResponsePolicy 文件；不推送。
- 开始 18:42 CST；原预计 12–18 分钟、目标 19:00 前。构建/安装按期完成；设备自动转竖屏、短剧续播和控制栏延迟使对照超过预计，19:13 CST 完成必要验收后停止扩展场景。无需依赖、播放器或跨模块契约变更。

## 原因证据与方案

- 原日志 /tmp/webhtv-5561-latest-review.log：17:56:48.460–17:56:50.617 共 594 条 requestLayout 警告；左右 HorizontalScrollView 475 条，video FrameLayout 119 条；同期 237 次 video layout 新旧尺寸均为 1920×1080。
- VideoActivity#setVideoView 的布局监听器调用 updateCustomButtonLayout；旧方法无条件对左右按钮条 setLayoutParams，形成重复布局请求。该相关方法与合并第一父提交完全相同。
- 设备为 Android API 28，1920×1080，density=280；原公式得到宽 932、top=667、左右坐标 14–946 / 974–1906，与日志精确吻合。
- 选择逐视图比较 width/topMargin；不改位置公式、不加缓存、不延迟布局、不仅凭视频尺寸跳过，因为按钮测量高度和单侧参数也会变化。
- 最便宜决定性验证：真实 Android View 的 requestLayout 计数回归，旧实现应断言失败；新实现重复调用为零请求，变化仅更新相应视图。

## 验证记录

- 修复前 5561 当前视频暂停约 17 秒。已保存 /tmp/webhtv-layout-before-idle.png、/tmp/webhtv-layout-before-controls.png；单击显示控制栏即时日志已复现左右滚动条布局期间请求。
- 回归测试覆盖重复布局、单侧宽度/上边距变化、视频缩放、测量高度变化、竖屏/未测量视频与最小尺寸，并检查未修改的 gravity、margin、height 保留。
- RED：2026-12-05 18:48，7 项测试运行，6 项真实断言失败、0 error；未改变尺寸重复调用 expected 0 requests but was 2，单侧变化导致另一侧多请求。日志 /tmp/webhtv-layout-red.log，XML /tmp/webhtv-layout-red.xml。生产修复在取得此结果之后应用。
- 旧版设备再次显示一次控制栏，18:44:19.971–18:44:24.986 共 30 条警告（滚动区 24、视频容器 6）；日志 /tmp/webhtv-layout-before-window.log。
- GREEN：7/7 通过，0 failures/errors；测试 XML 时间 2026-12-05T10:50:29.957Z。相同测试未削弱断言。
- Mobile ARM64 debug assemble 与测试合并执行，BUILD SUCCESSFUL in 1m 42s；日志 /tmp/webhtv-layout-green-build.log。未跑无关 flavor/ABI 或原生重编译。
- 5561 覆盖安装返回 Success，未卸载或清应用数据；原安装包保留在 /tmp/webhtv-layout-base-mobile.apk。恢复原短剧第3集播放，过程中自动续播到第5集，最终保持横屏暂停。
- 稳定横屏窗口 19:11:00.617–19:11:27.046：22 次 video layout（1920×1080 新旧尺寸相同），0 条 requestLayout improperly 警告、0 FATAL EXCEPTION；日志 /tmp/webhtv-layout-after-stable.log。旧版 30 条与新版 0 条是各自复现场景计数，不是同长性能基准。
- 真实尺寸变化仍会更新参数：19:09:24.781 从 1080×1920 转 1920×1080 时左右条各有 1 条 requestLayout 警告，随后没有持续重复；日志 /tmp/webhtv-layout-after-landscape.log。本次消除参数不变时的冗余调用，不保证所有布局期间请求为零。
- 最终视图树 /tmp/webhtv-layout-after-same-scene-tree.txt：控制栏 VISIBLE；左右条分别为 14,667–946,667 和 974,667–1906,667，宽 932、top 667，与旧版一致。显隐与方向通过主线程调用现有 onPaused/onRotate/hideControl/showControl 方法完成；临时调试探针仅在 /tmp，结束后断开调试并移除 adb 转发，未加入应用。
- 画面证据 /tmp/webhtv-layout-before-controls.png 与 /tmp/webhtv-layout-after-final-paused.png 为同设备、1920×1080、同主题横屏暂停；但前后是第3/第5集不同帧，且截图未可靠显示自定义按钮，不能当作按钮外观或像素级同场景比较。暂停旋转后的首张截图有旧渲染残留，播放后再暂停画面恢复正常，最终截图保留恢复状态。
- 独立审查：生产差异仅左右条各自的 width/topMargin 比较；尺寸/方向/显隐公式、其它 LayoutParams、PiP 和播放器代码未改。7 项真实 View 回归覆盖单侧变化、测量高度、视口变化和原有早退边界；git diff --check 通过。没有发现本次代码引入的待修缺陷。
- 复核命令：bash ./gradlew -I /tmp/webhtv-c136-tests.init.gradle :app:testMobileArm64_v8aDebugUnitTest --tests com.fongmi.android.tv.ui.activity.VideoActivityCustomButtonLayoutTest :app:assembleMobileArm64_v8aDebug --console=plain。临时 init 复用本机既有的 Robolectric Conscrypt OFF 环境规避，无依赖改动。

## Recovery anchor

- 状态：VideoActivity#updateCustomButtonLayout 最小幂等修复、7 项测试和本记录完成验收；任务保护开启，仅这 3 个路径待原子提交。run 1 完成，无待验证生产改动。
- 风险边界：真实尺寸变化时的必要布局请求保留；初始触发点、帧耗时与其它每秒布局不在此修复结论内；未声明所有播放路径或按钮外观像素级验证通过。
- 回滚：提交后可 git revert 本次原子提交；设备可覆盖安装 /tmp/webhtv-layout-base-mobile.apk（不清数据）。
- 下一步：执行 task_guard.sh finish，仅提交上述 3 个文件并创建 annotated 本地 recovery 标签；不推送。
