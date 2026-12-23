# C-DANMAKU-RICH-STYLES-IMPL · 电视与手机原生特效弹幕

## Recovery anchor

- 用户已批准[三方案、来源、交互与验收条件](C-DANMAKU-RICH-STYLES-research.md)并要求实施。基线 `Silent1566@1c459371521ff7e771bf527377aa5264c074fcfc`，开工无脏文件。不替换引擎，不引入新依赖、远端代码或新的弹幕数据源。
- 范围：双端「弹幕设置 → 外观 → 颜色模式」下的特效弹幕，`DanmakuSetting` / `DanmakuSettingPanel`，两端 `view_danmaku_appearance`、三种文案、两组单测、弹幕模块补丁、锁与本地 Maven 镜像。
- 回滚：关闭特效立即恢复原绘制；代码按一个单元 revert 对应实施提交，应用、测试、补丁、脚本、AAR、源码、元数据、散列和锁一同退回。不要单独替换 AAR。

## 行为与边界

- 默认关闭，强度为局部微动，带框比例为 35%（0–100，每步 5）。禁用时保留子项值并跳过遥控焦点；拖动时立即保存，同一显示帧合并重排。重置外观或全部重置恢复默认。不复用「显示 → 特效型」，不改字幕、列表、搜索、去重、播放源或协议。
- 仅普通池正向滚动。`RichDanmakuStyle` 只拆展示副本的末尾 U+200A + `🔥` 或可选 U+FE0F + `♡` 及源数值；保留原文、大小单位和计数，不猜点赞。协议对照 [danmu_api 原始标记](https://github.com/huangxd-/danmu_api/blob/a1ffa6ce27a54c758bafae743833a5cfcb759dfe/danmu_api/utils/danmu-util.js#L145-L195)，仅 HTTP 互通。白色火焰热评始终无框，不挤占前排带框名额。
- `DanmakuController` 在时间排序后、滑窗前按最多 20 条分组，源点赞/颜色优先，同级按正文和时间稳定排序；每 20 条中 35% 最多 7 框、65% 最多 13 框，纯白装饰最多 2 条。分段尾部按当前加载代的游标累计。直播即时按到达次序分配槽位，不等满组；强度不参与选择。窗口跳播不重新抽样。
- `DanmakuView` 共用原播放时钟、轨道与 Canvas。将内边距、尖角、徽标和计数计入宽度，单独计算滚动轨高；超宽、过高回退原文。后台重测与 UI 入轨按布局版本交接，尚在测量中的直播批次切档后重测而非丢弃，真正清源才失效。
- `RichDanmakuRenderer` 复用画笔、路径与渐变。静态只滚动，微动/增强最多同时 1/2 条，时机受播放时钟控制。系统禁用动画时静态（API 24/25 读系统缩放）；漏桶检测帧间隔 ≥28 ms 累计达阈值后暂停局部动效，连续恢复 45 帧再开放，不动原文字和带框比例。



## 制品与复现

- 以 `third_party/media-lock.json` 的 [fish2018/webhtv](https://github.com/fish2018/webhtv/tree/e3e922d5c01bc0b564849940fe589daf37360d15/libraries/ui_danmaku) `media/release-1.11.0-alpha01-fongmi@e3e922d5c01bc0b564849940fe589daf37360d15` 为准。先应用 `media3-danmaku-live.patch`，再应用 `media3-danmaku-rich-styles.patch`；`scripts/build_media_deps.sh` 已登记顺序。保留上次 `af30e0c28dda553f8b818aa02650368942698dde` 的直播与列表快照契约。
- JDK 21、Android SDK 37.0、已缓存的项目依赖：`python3 scripts/build_media3_danmaku_rich_styles.py --install` 从固定 Git 基线校验并重建 `androidx.media3:media3-ui-danmaku:1.11.0-alpha01-fongmi`；省略 `--install` 为只校验。只编译 6 个源文件及嵌套类，保留其余 32 个 classes.jar 条目；同步 `sources.jar`、`.module`、四种散列与锁；不改 POM，不重建其他播放器或原生库。
- TV-FIX 后终版制品：patch SHA-256 `fbdbba8398f4936c6e4ba9e8957f04b8a13f6372d2e174340ef02013af37a58e`，AAR SHA-256 `bb45bf972ef080654ecb6edcda35d923024574b040bde0e91be9addce6d68818`，sources SHA-256 `90b64c9a1787b6ec850628eeb9b5508418a44cdc84385463a15df74e97ac1a3e`。`python3 scripts/build_media3_danmaku_rich_styles.py` 只读重建通过（15 class files compiled，32 个无关条目保留），patch 应用 `--whitespace=error` 通过。

## 验证与剩余限制

- 原实现阶段 Mobile 22 套 149 项、Leanback 24 套 179 项及双端 Arm64 Debug 构建曾通过；TV-FIX 后对变更的两类测试均重新定向验证：`DanmakuRichStyleTest` Mobile/Leanback 各 20 项，`DanmakuSettingTest` Mobile 17 项（1 项电视专属跳过）、Leanback 17 项；全为 0 failure/error。未在此修正后重跑完整测试矩阵。
- 仓库治理：`python3 scripts/check_repo_invariants.py`、`test_agent_verification.py` 34 项、`bash -n scripts/build_media_deps.sh`、`git diff --check`、`task_guard.sh check` 均通过。
- 视觉与设备回归：Robolectric 原生渲染完成双端外观页开关前后对照及多档位截图；测试机（HUAWEI LIO-AN00 API 28，独立隔离包 `com.fongmi.android.tv.richproof`，验后已卸载）确认原生 Canvas 渲染中文样式与原计数、触摸滑块 35%→65% 及关闭保留记忆。
- 剩余限制：测试机为虚拟化/转译环境且采样为 11 条合成压力场景，未覆盖低端真机电视长时播放性能；最终提交后不推送远端。

## C-DANMAKU-RICH-STYLES-TV-FIX follow-up

- 重复扫光继续使用播放时钟：局部微动 `window/period=1200/2300ms`，增强 `1000/2100ms`；新增完整轮次门槛 `cycleStart + window <= fullVisibleDuration`，避免离屏前最后一轮突然截断。8000ms、1920px 视口、局部 360px/增强 160px 的最后半轮都被跳过。
- 测试先红后绿：新增 `finalSweepDoesNotStartUnlessItCanFinishBeforeExit` 在修复前报 strength 1 `expected 0 but was 1`；修复后局部/增强档均跳过无法在离屏前完成的末轮。`richFrame` 对照以相同 item/style/time/config 直接调用绘制方法，仅把 `activeRichMotionsThisFrame` 从 strength 个占用槽位改为 0，因此边框/alpha 完全相同而扫光可单独比较；首轮后静默间隔和播放时钟/并发断言仍保留。
- 5561 真实 TV DPAD：`colorGradient` DOWN→`richStyleSwitch`，开关 DOWN→当前 `流光增强`，强度 UP→开关；通过 DPAD 切到 `局部微动` 后再按开关 DOWN，焦点目标随档位更新。关闭后强度组不可用且焦点在开关。
- 真实播放验证：最终 Leanback APK（SHA-256 `871d1a3feb9d0eedac6135e76a05a137229506dbc723ddafb584f32f27f13726`）在 5561 的《多喜一家人》第 3 集腾讯源捕获静态、局部微动、流光增强各约 12 秒，三段都有可见真实弹幕；state=3/speed=1.0 且每段播放位置前进。录屏在 `/tmp/tv5561/final-static.mp4`、`final-local.mp4`、`final-enhanced.mp4`。`Enhanced` 已恢复为设置。精确的像素差、播放时钟、末轮门槛与并发行为仍由双端 Robolectric 断言验收，录屏不替代这些定量测试。
