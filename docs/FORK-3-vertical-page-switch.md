# FORK-3 竖屏短剧整页上下滑切集

## 当前恢复锚点：2026-11-28 beta 同步

- 用户明确要求提交/推送、合并最新beta并中文PR；当前`dev3`基线`94fda2788987027a6e9066a243b14fac90cdc2d6`，merge head `be252a3d070b9e30eb3c8bc23e97a575f18603b5`，guard `FORK-3-BETA-SYNC`保护276初始dirty路径。
- 目标beta位于`Silent1566/webhtv`，本地beta追踪`origin/beta`；CLI默认上游和旧upstream remote没有beta，不修改remote配置，PR显式指定该fork仓库的`dev3 → beta`。最新远端SHA已通过Git fetch与GitHub分支API核对一致。
- 外部提交处置：`6acdda877ba54dd5b3ed6fc5ff59b95c34e4aaa9`是同一空peer触摸修复，保留；`be252a3d070b9e30eb3c8bc23e97a575f18603b5`是将它合入beta的PR #606 merge，保留。origin/dev3为前者且已是beta祖先，合并beta即保留远端dev3，不强推、不直接推beta。无依赖/native/接口升级。
- 单一add/add冲突：Mobile设备测试同名，本地5例与远端1例意图合并为6例，保留项目已有TestCase/main线程捕获风格；新增严格回调断言防止缺peer时查询/切换/预备集数或取消播放器手势。生产文件自动合并，保留远端全事件peer缺失放行与本地page/feature启用前置检查，不改阈值或动画。
- 边界仅guard声明的VerticalPageSwitcher.java、Mobile设备测试与本文；合并run1已完成验收。冲突复审发现新增用例插入时漏了page() helper声明，已在同一边界修正并经过最终编译/设备6用例验证，未交付错误代码。
- 合并后单次组合Gradle验证 **BUILD SUCCESSFUL in 11m**：Mobile64 Java、APK/设备测试APK，以及Leanback64 Java编译通过；定向XML为音频策略11、速度状态4、手势判定3，共 **18测试、0失败/错误/跳过**，日志`F:/temp/fork3-beta-merge-validation-20261128.log`。编译缓存/资源重建导致耗时超初估，未扩展矩阵或降低门槛。
- 安装合并后的Mobile64及设备测试APK到5558，同一设备回归套件 **OK (6 tests)**，日志`F:/temp/fork3-beta-merged-device-20261128.log`。电视版仅编译通过，遥控器实播未测；真实长按/松手实测为前述修复阶段证据，不混称合并后已重跑。厂商音频直出/HDMI/offload/DRM硬件仍未覆盖。
- 当前同步验收后以`Task-Guard: FORK-3-BETA-SYNC`原子merge提交和`recovery/FORK-3-BETA-SYNC/<timestamp>`annotated tag闭环；将推送dev3及本任务新标签，在Silent1566/webhtv创建中文dev3→beta PR，不直接推beta、不强推、不推全部tags。下一动作：执行该闭环并交付PR链接。历史触摸/倍速证据如下。

## Recovery anchor

- 目标：竖屏全屏播放时，上下滑直接切上一集/下一集（抖音式整页切换），不破坏既有亮度/音量/进度手势。
- 当前续修（2026-11-28）：用户要求修复5558长按触发崩溃；准确栈为`VerticalPageSwitcher.onTouchEvent:70`空peer动画调用，在倍速回调之前。最小修复为ACTION_DOWN先检查page/peer/功能启用，再访问View；不改变已启用的切页/回弹规则。
- 分支/基线：`dev3` / `d72f02ba9ed5533c147d300e82be205871ac1895`；guard `FORK-3-TOUCH-NULL`。本轮仅`VerticalPageSwitcher.java`、Mobile专用`VerticalPageSwitcherDeviceTest.java`、本文3路径。277初始dirty路径（包括未提交SPEED-01验证记录）全部保护，不纳入提交。
- 当前状态：已实施并验证，仅移动ACTION_DOWN检查顺序并补page/peer非空判断；设备回归RED 5例4失败→GREEN 5/5，已有判定单测3/3；Mobile64新APK构建/安装及5558真实长按/快速松手/短按通过。当前进程崩溃日志0行，视频生命周期/片源重建测量计数0；只待guard finish提交/tag。
- 验收：缺页/缺peer或disabled完整触摸序列返回false且不改View；enabled依然跟手/取消；设备红灯后最小修复转绿，最终安装APK用真实系统输入验证长按、松手/快速重复及实际3x/1x，不再用纯回调冒充完整手势。
- 回滚：本轮最终`Task-Guard: FORK-3-TOUCH-NULL`原子提交及`recovery/FORK-3-TOUCH-NULL/<timestamp>`；不改播放器/native/依赖，不推送。旧fork来源及历史设备记录保留如下。
- 下一步：完成本地guard finish原子提交与annotated恢复tag；更广泛厂商音频直出仍沿SPEED-01真机验证边界，不把本轮PCM/触摸修复冒充所有设备已验。

## 2026-11-28 横屏/平板触摸崩溃续修验收

- 根因：`episodePeer`只在默认layout声明，layout-land/layout-sw600dp/layout-sw600dp-land缺失；旧ACTION_DOWN先访问peer.animate再检查enabled，因此正常横屏触摸也崩溃，尚未进入倍速回调。修复在reset后、任何View操作前判断page/peer可用与enabled，不改监听器接线/阈值/动画。
- 五例Mobile专用真实Android测试位于`app/src/androidTestMobile/java/com/fongmi/android/tv/ui/custom/VerticalPageSwitcherDeviceTest.java`，避免影响Leanback编译：disabled+缺peer、enabled+缺peer、缺page完整DOWN/MOVE/UP/CANCEL放行；disabled不修改View状态；enabled仍跟手、显示peer并可取消。主线程异常转交JUnit而不吞掉失败。
- RED：对原安装版本运行同一测试，5测试4失败（空View第70/67行及disabled修改translation）；日志`F:/temp/fork3-touch-device-red-20261128.log`。测试APK构建成功2m33s。GREEN：安装修复APK后同一测试APK、同一命令，**OK (5 tests)**；日志`F:/temp/fork3-touch-device-green-20261128.log`。
- 同一次最终Gradle调用：`:app:testMobileArm64_v8aDebugUnitTest --tests *VerticalPageSwitchGesturesTest :app:assembleMobileArm64_v8aDebug`，**BUILD SUCCESSFUL in 3m26s**；已有单测XML3测试、0失败/错误/跳过；日志`F:/temp/fork3-touch-fix-build-20261128.log`。普通编译/APK测试不替代实际装机输入。
- 5558/API28实际样片为设备既有`/sdcard/Movies/mov_bbb.mp4`，PCM。因保留的用户详情模式将推送送到TMDB详情页，最终使用已有direct-mode Intent extras、app自身run-as identity与明确`--user 0`打开非exported VideoActivity，没有修改设置/manifest；冷启动/权限参数错误已纠正，不算生产回归。
- **真实输入而非回调模拟**：系统`input touchscreen swipe 380 220 380 220`，分别1600ms长按、650ms快速长按与200ms短按。Python驱动同步发送ADB输入，Frida仅观察真实原函数、主线程时钟与视频生命周期（使用工具官方Java bridge），不调用onSpeedUp/onSpeedEnd冒充触摸。初版CLI输出缓冲曾使输入晚到、不触发回调，改为同步RPC驱动后才裁决通过。
- 实际函数返回时观察：普通`onSpeedUp=3`→`onSpeedEnd=1`，快速同样3→1；普通/快速各1Up1End，200ms短按没有新增Up/End。有效回调时间普通1133ms、快速168ms，App PID始终22914、Player hash57326315、恢复后STATE_READY/playing=true/PCM。
- 稳定恢复窗口：普通506ms媒体/504ms墙钟≈1.004x，快速505/507≈0.996x。切速受已有音频缓冲影响；未声称零延迟或把跨3x→1x混合窗口称稳态3x。
- 观察注册覆盖`rebuildAudioPipeline/rebuildPlayer/startInternal`及video `onPositionReset/onDisabled/onReset/onCodecReleased`，测量阶段计数均0；fixture准备seek排除。当前PID crash buffer**0行**，`F:/temp/fork3-final-crash-buffer.log`。完整JSON及实际输入记录`F:/temp/fork3-native-result.json`、`fork3-native-speed-confirmed.log`、可复跑驱动`fork3-native-driver.py`/`fork3-real-rpc.js`。
- 同视口前/中/后实际screencap保存在`F:/temp/fork3-native-{before,during,after}.png`，中间帧有视频及倍速HUD；只证明采样画面，不扩展为全帧或厂商硬件证明。已仅清理本轮27158观察器、对应5558 forward与设备临时截图，保持新APK安装/原数据和速度1x；其它模拟器未操作。
- 最终生产diff仅一行检查移动/补null条件，`git diff --check`退出0；277初始dirty路径含SPEED-01未提交验证文档保持，任务提交恰好3路径。未改播放器/native/依赖/UI版式，无新发现未路由缺陷。
- 原子源码状态以`Task-Guard: FORK-3-TOUCH-NULL`提交及`recovery/FORK-3-TOUCH-NULL/<timestamp>`annotated tag定位；完整ID和验证文本由guard finish本地记录保存，不推送。回滚仅revert该原子提交。

## 决策：移植（窄适配），不引入新版式

三个选项的取舍：

1. **不改**：竖屏短剧仍需点开选集面板才能下一集，与主流短剧体验差距明显；fork 已有经过三轮真机修复的实现，改动面可控。
2. **原样整搬 fork 分支**：其 `VideoActivity` 同期还有 Compose→View 迁移、壁纸/主题等无关改动，整搬会把无关风险带进来，且必然冲突。拒绝。
3. **窄适配移植（选定）**：只取手势类与接线；判定逻辑拆成纯函数类以便单测；对端页几何在手势开始时从当前页同步，避免与 dev2 的内嵌/全屏切换逻辑耦合；不新增字符串资源（用箭头 + 集名，缺集时留空）。

## 与现有实现的关系

- dev2 `app/src/mobile/.../VideoActivity.java:1958` 的 `mBinding.video.setOnTouchListener` 已是手势总入口，插在 `dispatchDiscMenuTouch` 之后、`mKeyDown` 之前，保持既有优先级：碟片菜单 > 翻页 > 亮度/音量/进度。
- 只在 `isFullscreen() && player().isPortrait() && getEpisodeCount() > 1` 时启用；抬手不改集则回弹，纵向位移必须大于横向位移才会接管，因此横滑手势不受影响。
- 起手位置限页面中间 50% 宽度，左右两侧四分之一仍归既有亮度/音量手势。

## 验收标准

- 竖屏全屏、多集播放时，上滑切下一集、下滑切上一集，过程不出现应用背景。
- 位移不足或速度不够时回弹且不换集；无相邻集时拖动明显阻尼且松手回弹。
- 横滑、双击、亮度/音量、进度拖动行为不变。
- 内嵌（非全屏）竖屏不触发翻页。

## 回滚

删除本提交即可恢复：改动仅为新增两个类 + `VideoActivity` 一处接线 + `activity_video.xml` 一个 `View.GONE` 的对端页。

## 验证记录

- 单元测试：`VerticalPageSwitchGesturesTest` 3/3 通过（RED 先行：类缺失时用例失败，实现后转绿）。覆盖起手区域（中间 50% 手动宽度、未测量页面不启用）、纵向主导判定（slop 边界、横滑不接管）、位移/速度阈值（严格大于、比例与 dp 上限取小、快速上滑）。
- 构建：`:app:assembleMobileArm64_v8aDebug` BUILD SUCCESSFUL 2m36s，产出 `app/build/outputs/apk/mobileArm64_v8a/debug/app-mobile-arm64_v8a-debug.apk`。
- 设备冒烟（emulator-5556，1920x1080）：新包安装成功（versionName 5.6.0），冷启动进入首页无崩溃，点开影片进入 `TmdbDetailActivity` 无崩溃。截图 `F:/temp/vp_before.png`（旧包首页）、`vp_after_home2.png`（新包首页）、`vp_detail.png`（新包详情页）。

## 设备实测（2026-11-26 22:00–22:08，emulator-5556 竖屏 1080x1920）

场景：竖屏短剧《别触逆鳞》，`VideoActivity` 前台，`player().isPortrait()=true`，全屏。

| 用例 | 期望 | 实测 | 证据 |
|---|---|---|---|
| 正中上滑 | 切下一集 | 通过：第1集→第2集 | 截图 `F:/temp/vp_now.png`(第1集) / `vp_up.png`(第2集)；日志 `down rawX=540.0 width=1080 armed=true` + `settle dragY=-745.6 velocity=-992.6 threshold=240.0 commit=true` |
| 正中下滑 | 切上一集 | 通过：第2集→第1集 | 截图 `vp_down.png`(第1集) |
| 侧边四分之一滑（x=80） | 不换集 | 通过 | 日志 `down rawX=80.0 width=1080 armed=false`，无 settle |
| 40px 慢速小幅拖动 | 回弹不换集 | 通过 | 日志 `down rawX=540.0 armed=true` + `settle dragY=-29.3 velocity=0.0 commit=false` |
| 稳定性 | 无崩溃 | 通过 | `logcat -b crash` 全程无 `FATAL EXCEPTION` |

**过程中的一次自我纠错（值得留档）**：早前"侧边滑也换集"看起来像门控失效，实际是两层原因叠加——(1) 控制层显示时事件被其吞掉，我的 handler 根本没收到；(2) 那些集数变化是短剧**自动续播**（每个片段 1:26–2:05，而测试跨度约 8 分钟）。加日志后同一手势得到 `armed=false`，证明门控正确。为避免再误判，`VerticalPageSwitcher` 保留 DEBUG 级 `TV-vpage` 日志（与本仓既有 `TV-playback-progress` 同类），记录 rawX/width/armed 与 dragY/velocity/threshold/commit。

**一处口径修正（2026-11-27 复核）**：上表那条"40px 小幅拖动回弹"用的是慢速拖动（`velocity=0.0`），**快速小幅甩动仍会切集**——这是设计意图，不是漏判：`VerticalPageSwitchGestures.commits` 的判据是"位移超过 `min(18% 页高, 240dp)` **或** 速度超过 `FLICK_VELOCITY=350 px/s`"。本轮实测 40px 快速甩动得到 `settle dragY=-37.6 velocity=-457.3 threshold=240.0 commit=true`，即速度分支生效，与短视频类应用的"轻甩换条"手感一致。若要禁止这种情况，需要改的是速度阈值，不是位移阈值。

## 设备实测（2026-11-27 00:12–00:21，MPV 内核，emulator-5556 竖屏 1080x1920）

设置 → 播放设置 → 播放器内核 切到 MPV 后重放《别触逆鳞》，内核已确认为 MPV：`MPV_SIZE: video layout new=1080x1920 old=1080x1920 fullscreen=true land=false scale=0 player=MPV`。

| 用例 | 期望 | 实测 | 证据 |
|---|---|---|---|
| 正中上滑 | 切下一集 | 通过：第20集→第21集 | 截图前后对比；`TV-vpage: down rawX=540.0 armed=true` + `settle dragY=-990.0 velocity=32.0 threshold=240.0 commit=true` |
| 正中下滑 | 切上一集 | 通过 | 截图：`准备播放：第13集`（自第14集回退） |
| 左侧四分之一（x=80） | 不换集 | 通过 | `TV-vpage: down rawX=80.0 armed=false`，无 settle |
| 右侧四分之一（x=1000） | 不换集 | 通过 | `TV-vpage: down rawX=1000.0 armed=false`，无 settle |
| 横滑（900→300） | 进度改变、不换集 | 通过 | 进度 01:29 → 01:09，集数未变 |
| 双击中央 | 暂停/继续 | 通过 | 中央按钮由"暂停"变"播放"，进度在采样间隔内保持 01:15 |
| 稳定性 | 无崩溃 | 通过 | `logcat -b crash` 全程无 `FATAL` |

**再次踩到"自动续播"这个坑**：本轮采样窗口里出现过两次"无故换集"，事后都查明是 1:00–2:10 的片段自然播完续播（其中一次从 00:52/01:00 直接跳到"准备播放：第20集"）。判定手势是否生效只能看 `TV-vpage` 的 `down`/`settle` 行，不能只看画面集数——这也正是上一轮加日志的原因。

## 未验范围（仍然保留）

- **亮度/音量的实际生效值**：只验到"侧边竖向滑动不触发换集"和手势被正确过滤，没有测量亮度/音量数值是否真的改变；且贴边测点受系统手势导航干扰，测点需按下一节改正。
- **对端页（`episodePeer`）的"↓ 集名"提示**只在拖动过程中可见，两轮截图采样都落在动画完成之后，始终没有取得对端页可见帧。

## 补验尝试与一处方法论修正（2026-11-27 08:45–08:55）

**这轮补验没做成，两个原因都要写下来**：

1. **系统手势导航会吃掉贴边手势**。`settings get secure navigation_mode` 未设置（即默认手势导航）。此前用的 x=80 / x=1000 正好落在系统"边缘返回"手势区，`input swipe` 在这两个位置很可能被系统当成返回，而不是交给 App 的亮度/音量处理。所以"侧区竖滑不换集"虽然 `armed=false` 日志是真的，**但它并不能证明亮度/音量区仍然可用**——测点位本身就选错了。
2. **源不稳**。这段短剧在本次窗口里持续缓冲，并出现几十秒内连续换集（第3集→第4集→第6集→第8集→第9集），构造不出稳定的 60 秒手势窗口。

实测到的两条：x=900 竖滑得到 `TV-vpage: down rawX=900.0 armed=false`（handler 看到了并主动放行）；x=150 竖滑连 `down` 都没有——说明左侧竖滑在我这层之前就被既有消费者拿走了（接线顺序是 碟片菜单 → 翻页 → mKeyDown）。**没有观察到任何由这两个手势引起的换集**，但亮度/音量数值是否真的改变、对端页"↓ 集名"的可见帧，仍然没取到。

**下次补验按这个来**（写死，免得再走一遍）：
- 用一台**稳定、多集**的片源（真实 NAS 上的短剧文件夹最合适），连续播放 2 分钟以上不缓冲；
- 亮度用 x≈150、音量用 x≈900（都在边缘手势区之外），每次滑动后立刻截图找亮度/音量浮层；
- 对端页用"后台 `input swipe` + 滑到一半截图"（本轮已用此法，只是当时源在缓冲，画面是黑的）。
- **MPV 下的跟手动画观感**（拖动时页面跟手程度、回弹曲线）没有量化评估，只确认了判定与切集结果正确。
