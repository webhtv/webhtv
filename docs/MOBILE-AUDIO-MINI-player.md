# 手机音频小窗

用户从歌词页收起播放器，在应用内浏览、切歌、暂停或恢复，点曲名回到原曲进度。当前手机端的歌词、曲目列表和站点选集归 VideoActivity 管理。小窗跟随前台浏览页，以现有播放页和服务作为唯一的曲目与播放状态来源。

## 设计依据 · 2026-12-02

- 下游 dev1 的 AudioActivity.minimizeToFloatingPlayer、AudioMiniPlayer 和 view_audio_mini_player.xml 展示了可拖动播放条、封面、两行曲目信息、上一首、播放/暂停、下一首和关闭。按手机布局和可访问性调整触控区域。核对版本 3a4949852da22e736d32b5c212c6d2bacf431eac，直接源码证据。
- 本地 3de1258fcbe55e7a5531884cfa77d6e80a022d62 的 VideoActivity.onAudioMore、getNavigationEpisodes、PlaybackActivity.buildSessionIntent 和 PlaybackService.dispatchNavigate 已串起全屏音乐队列、通知与播放控制。系统在原任务内调回既有 Activity 可维持这套状态。[Android Intent.FLAG_ACTIVITY_REORDER_TO_FRONT](https://developer.android.com/reference/android/content/Intent#FLAG_ACTIVITY_REORDER_TO_FRONT) · [Android 任务和返回栈](https://developer.android.com/guide/components/activities/tasks-and-back-stack)
- 保留现状只能在歌词页操作。整体移植下游 AudioActivity 会引入第二套队列和结果解析。选择移动端复用现有播放页，浏览页按生命周期显示小窗，显式收起时让音频继续播放。界面变化不涉及解码、ABI 或媒体格式。对这一导航选择，参考项目源码、平台规范与本地回归能直接验证，独立性能论文、基准和上游依赖争议无决策影响。

## 验收与恢复

- 音频页有明确入口，收起与展开保留原会话与进度。浏览页和应用切换时小窗可见性正确，处理暂停、曲目边界、关闭和新播放接管。
- 用 Mobile ARM64 的定向测试及构建验证，指定设备可连接时再验证实际交互。回退以单次功能提交为单位。

## Recovery anchor

- 状态：实现、本地回归、原生截图和 ARM64 APK 均已验收；实际设备实播未执行。开始时间 14:51 Asia/Shanghai，15:52 完成本地验收。任务基点 3de1258fcbe55e7a5531884cfa77d6e80a022d62，原始工作树干净。
- 小窗模式保留同一 VideoActivity；展开只重排既有播放页，返回记录过的应用浏览页。新播放器绑定借用原有 replaceBinding 通知，旧小窗页只取消自己请求、解绑并结束，不触发 service shutdown，避免同 key 接管回归。普通播放和 PiP 原有路径保留。
- AudioMiniSession: 三项定向 JUnit 已通过，包含旧控制不能关闭新会话、不可用会话禁用、旧页面解除不能清掉新监听。
- 模拟器阻塞：192.168.50.3:5554 TCP 与 ADB 连接超时，设备清单为空；不把历史 5555/5563 当指定目标。项目 Robolectric 4.16 的 mobile runtime 已有 native 图形依赖和本地 API28，可验证真实 View 渲染但不是设备实播证明。
- 原估计 25 分钟已超出，原因是现有播放页拥有队列，需要补上同曲目新绑定替换的安全交接；停止可选研究和扩展，只做合并测试、ARM64 APK 构建、审查与关闭。
- ARM64 APK 通过 30 秒构建：`app/build/outputs/apk/mobileArm64_v8a/debug/app-mobile-arm64_v8a-debug.apk`，167120416 字节，SHA-256 `2e5222aa679d50c8fa680376c9cd193e3c4449bc954240aeddfac4c693ab53c7`，日志 `/tmp/webhtv-dottyback-audio-mini/assemble.log`。
- 审查发现并修复：从历史页收起后的返回栈不能露出保留的歌词页；用显式展开状态区分点击/通知与浏览页 Back，后者仍保持小窗并回有效浏览页。静态复核通过。
- 浮窗子任务 run 2/3 仅修测试：SDK37 移除指纹 API 导致 `Shadows.shadowOf` 重载编译失败，改用已确认存在的 `ShadowLooper` 方法，启用 native 图形模式及截图非空断言。原测试须真实派发子控件位置的点击。
- 定向回归：`WEBHTV_AUDIO_MINI_CAPTURE_DIR=/tmp/webhtv-dottyback-audio-mini bash ./gradlew --offline --init-script /tmp/webhtv-dottyback-audio-mini/cxx.gradle :app:testMobileArm64_v8aDebugUnitTest --tests "com.fongmi.android.tv.ui.audio.*"`，正式 Mobile Gradle 52 秒成功；AudioMiniSessionTest 3 项 + AudioMiniPlayerTest 4 项，failures=0/errors=0，日志 `/tmp/webhtv-dottyback-audio-mini/tests-native.log`。实测按钮暂停/继续、上一首/下一首边界、暂停时关闭、封面/文字展开、旧页面不能误关新会话、导航栏避让与拖动限制。
- 原生图形证据：Robolectric API28 + GraphicsMode.NATIVE，竖屏 320dp / 横屏 640dp 同一场景；PNG 为 `/tmp/webhtv-dottyback-audio-mini/portrait-320dp.png`（304×104）和 `/tmp/webhtv-dottyback-audio-mini/landscape-640dp.png`（480×56）。带非透明像素断言，已目视验收。小窗为新增布局，无可靠设备 Before；这些是本地真实 View 的 After，而不是 emulator 截屏或实播证据。
- 风险处理：同曲目新播放绑定采用既有 replaceBinding 解绑/关闭旧页，不改变全局 owner 判断；历史页 Back 回退问题已修复并复核；SDK37 测试编译问题已改用 ShadowLooper 并实际通过；离线依赖缓存问题联网补齐，未改项目依赖。审查未遗留已知改动内缺陷。
- 路由记录：本会话未记录子代理模型 allowlist，执行器使用默认继承路由；没有声称逐任务模型授权。
- 下一步：需要设备实播时，连接用户指定 192.168.50.3:5554 后安装本 APK，在音频页“更多 → 小窗播放”验证连续音频、展开进度和浏览页返回。


## 设备安装核验与交付说明 · 2026-12-02

- 功能提交：`7374a42fc8f0257743d9a3b2778a36ef89efb592`。手机音频页“更多 → 小窗播放”复用原有曲目、队列和播放会话；支持拖动、上一首、播放/暂停、下一首、关闭及展开。
- 用户指定可连接设备改为 `192.168.50.3:5555` 后，APK 安装返回 `Success`。后续核验发现第一次安装仅在设备用户 10 生效；已用 `cmd package install-existing --user 0 com.fongmi.android.tv` 给当前用户 0 安装，并实际启动 `HomeActivity`，`am start -W` 返回 `Status: ok`，前台包名确认为 `com.fongmi.android.tv`。设备首页截图：`/tmp/webhtv-dottyback-audio-mini/install-check/test-app-user0.png`。
- 测试包为 `com.fongmi.android.tv`（显示“影视”），原设备“默影视”为 `com.silent.android.webhtv`，两者包名和签名均不同。测试包是并存安装，不是原应用的覆盖更新；原应用和数据未删除、未清除。原应用是 TV 版，当前交付是手机测试版。不能将安装成功描述为原“默影视”已更新。
- 当前版本仍为 5.6.0（560），只核对版本号不足以证明覆盖更新；须核对包名、当前用户安装状态和实际启动界面。
- 当前分支小窗入口依赖默认关闭的“沉浸音频模式”：播放音乐后在播放器设置中开启，再在音频页“更多”选择“小窗播放”。独立测试包不继承原“默影视”的配置。
- 验证边界：七项定向测试、竖横屏原生渲染及 ARM64 APK 构建已通过；设备用户 0 的安装与应用启动已核验，设备连续音频、切歌和小窗进度实播尚未验收。不覆盖、卸载原应用，也不替换其签名。
- 用户要求以中文描述提交并推送。保留既有功能提交与恢复标签，不改写历史；本次仅补齐已知安装与交付事实。
