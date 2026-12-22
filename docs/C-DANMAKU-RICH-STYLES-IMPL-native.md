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
- `RichDanmakuRenderer` 复用画笔、路径与渐变。静态只滚动，微动/增强最多同时 1/2 条，时机受播放时钟控制。系统禁用动画时静态（API 24/25 读系统缩放）；持续 3 个帧间隔 ≥48 ms 暂停局部动效，连续恢复 30 帧后再开放，不动原文字和带框比例。

## 制品与复现
- `RichDanmakuRenderer` 复用画笔、路径与渐变。静态只滚动，微动/增强最多同时 1/2 条，时机受播放时钟控制。系统禁用动画时静态（API 24/25 读系统缩放）；漏桶检测到持续或短时高频漏帧（帧间隔 ≥28 ms 累计达阈值）自动暂停局部动效，连续恢复 45 帧后再开放，不动原文字和带框比例。

## 制品与复现

- 以 `third_party/media-lock.json` 的 [fish2018/webhtv](https://github.com/fish2018/webhtv/tree/e3e922d5c01bc0b564849940fe589daf37360d15/libraries/ui_danmaku) `media/release-1.11.0-alpha01-fongmi@e3e922d5c01bc0b564849940fe589daf37360d15` 为准。先应用 `media3-danmaku-live.patch`，再应用 `media3-danmaku-rich-styles.patch`；`scripts/build_media_deps.sh` 已登记顺序。保留上次 `af30e0c28dda553f8b818aa02650368942698dde` 的直播与列表快照契约。
- JDK 21、Android SDK 37.0、已缓存的项目依赖：`python3 scripts/build_media3_danmaku_rich_styles.py --install` 从固定 Git 基线校验并重建 `androidx.media3:media3-ui-danmaku:1.11.0-alpha01-fongmi`；省略 `--install` 为只校验。只编译 6 个源文件及嵌套类，保留其余 32 个 classes.jar 条目；同步 `sources.jar`、`.module`、四种散列与锁；不改 POM，不重建其他播放器或原生库。
- 终版制品（build-6）：AAR SHA-256 `2e73863e3e0f9a4539afba2cdc484738dd709e8307a99009fc9787095f6bec4a`，sources SHA-256 `1b69bd2ba2008587557fe38a4bc118dd25737abe838d67d56aec1fba0e9ce849`。全量路径验证：`git archive e3e922d5c01bc0b564849940fe589daf37360d15 libraries/ui_danmaku` 叠加旧补丁后 `git apply --check --whitespace=error` 通过，定向脚本只读比对通过。

## 验证与剩余限制

- 单元测试：Mobile 22 套 149 项、Leanback 24 套 179 项，合计 328 项全部通过（0 失败 0 跳过）；双端 `assembleMobileArm64_v8aDebug` 与 `assembleLeanbackArm64_v8aDebug` 构建成功。
- 仓库治理：`python3 scripts/check_repo_invariants.py`、`test_agent_verification.py` 34 项、`bash -n scripts/build_media_deps.sh`、`git diff --check`、`task_guard.sh check` 均通过。
- 视觉与设备回归：Robolectric 原生渲染完成双端外观页开关前后对照及多档位截图；测试机（HUAWEI LIO-AN00 API 28，独立隔离包 `com.fongmi.android.tv.richproof`，验后已卸载）确认原生 Canvas 渲染中文样式与原计数、触摸滑块 35%→65% 及关闭保留记忆。
- 剩余限制：测试机为虚拟化/转译环境且采样为 11 条合成压力场景，未覆盖低端真机电视长时播放性能；最终提交后不推送远端。
