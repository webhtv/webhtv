# C-DANMAKU-LAYER-TYPE · 滚动弹幕图层策略

## 决策（2026-12-23，通用渲染）

用户授权先修复并推送 [Silent1566](https://github.com/webhtv/webhtv/tree/66f9951496bad74a1133552f0d0f1c2ec859fb2c) 再合入本地开发分支。上游起点 66f9951496bad74a1133552f0d0f1c2ec859fb2c。不碰有独立改动的原工作树。

| 证据与等级 | 与本次决策的关系 |
| --- | --- |
| A · [Android 9 View.java](https://raw.githubusercontent.com/aosp-mirror/platform_frameworks_base/android-9.0.0_r1/core/java/android/view/View.java)，LAYER_TYPE_HARDWARE / LAYER_TYPE_NONE / setLayerType | 纹理缓存适于复用内容；NONE 随窗口加速，不等于强制 CPU 绘制。 |
| A · `third_party/media-lock.json`，[锁定媒体源码](https://github.com/fish2018/webhtv/tree/e3e922d5c01bc0b564849940fe589daf37360d15) + `media3-danmaku-live.patch`；WebHTV af30e0c28dda553f8b818aa02650368942698dde | 两分支 ui-danmaku AAR 均为 `86ea836add7d093aa4d12f54ffbf09ec57df8fc5c808210a6080802947fb5b7e`。原 sources.jar `17a1fdaa50f9205e1285c08e328ee40974fabd5e43d421201f9aecd108797a66` 中 DanmakuView 构造和 setConfig 都经过 applyLayerTypeForStyle；onDraw 在播放且有活动项时逐帧重绘。 |
| B · API 28 模拟器上的播放页 | 关弹幕时 UI 刷新次数不同，不能据此断言图层导致视频解码丢帧，必须比较弹幕都开启的两种实现。 |

- 不改：保留整屏动态纹理；直接合上游：同一构件，无差异。
- 选定：只取消非阴影样式的强制硬件离屏层；保留阴影软件层，不更改绘制内容、时钟、刷新率、轨道、数据源和播放策略。未发现需要引入其他播放器、原生制品、外部 PR 或论文算法的理由。
- 验收：锁定样式切换行为，检查源码/字节码、补丁及元数据可复现；同一 API 28 设备同片段、同密度重复至少三轮，每轮预热后取 20 秒。比较帧耗时、长帧及图层资源，要求消除强制离屏层且无明显画面、节奏或视频回退。只按实测报告耗时收益，不能用 UI 帧百分比代替视频丢帧率。
- 回滚：上游 revert 本任务提交；下游 revert -m 1 对应合并，整体恢复补丁链、制品、锁与测试并复核原摘要。

## 检查点 1：2026-12-23 CST · 制品与回归

- `scripts/build_media_deps.sh` 在 `media3-danmaku-live.patch` 后应用 `media3-danmaku-layer-type.patch`。从媒体锁定提交依次应用两者，所得 DanmakuView.java 与发布源码一致。
- `python3 scripts/build_media3_danmaku_layer_type.py --work-dir build/danmaku-check` 默认输出到工作目录下的 `artifacts`，显式 `--install` 才更新仓库。需保留基线 Git 对象、JDK 21、Android 37 和本地 Gradle 依赖缓存。修复了在仓库内重建时 Git 可能静默跳过补丁的问题，仓库内外重建一致。
- 仅替换 `DanmakuView.class` 和相应源码，保留嵌套类与控制器；15 个生成文件逐字节核对，5 个 POM 相关文件未改。AAR SHA-256 `18773c7f3f73802b7df4e94959b772ee0b27fb596de351c1d87cd52a84a7ed21`；源码包 `546d52cd15c5783c498fb60a61114e232c7acce4b655885bd188ffca381eb7bd`。
- `DanmakuViewLayerTypeTest` 在原制品 API 27/28 均因默认值为 2 而非 0 失败。新制品覆盖默认样式及阴影与三种非阴影样式来回切换。Arm64 debug 弹幕测试 Mobile 131、Leanback 161 全通过，无跳过；仓库约束及 34 项自动化校验通过。

## 检查点 2：2026-12-23 CST · 同条件交叉对照

独立 Exo 播放页，API 28 模拟器、1920×1080、60 Hz，同一 2160×1080 H.264 25 fps 本地测试片和 360 条按 100 ms 间隔投放的描边弹幕。A 为原版，B 为新制品，顺序 A1/B1/B2/A2/A3/B3。窗口硬件加速均开启，View 层类型从 2 变为 0。FrameMetrics 预热 5 秒后采 20 秒，六次回调丢失数均为 0；视频丢帧为开始播放至约 25 秒时 Exo 的累计计数，包含预热。

| 样本 | UI 帧数 | 帧耗时 P50 / P90 / P99（ms） | 视频丢帧 |
| --- | ---: | ---: | ---: |
| A1 | 1041 | 18.55 / 22.72 / 75.55 | 31 |
| B1 | 1111 | 34.72 / 38.62 / 100.65 | 12 |
| B2 | 1053 | 18.69 / 22.41 / 70.60 | 17 |
| A2 | 1078 | 19.72 / 37.22 / 134.99 | 24 |
| A3 | 1163 | 18.48 / 23.50 / 41.33 | 5 |
| B3 | 1122 | 18.90 / 21.89 / 33.93 | 25 |

各轮中位数：UI 帧数 1078 → 1111，帧耗时 P50 18.55 → 18.90 ms、P90 23.50 → 22.41 ms、P99 75.55 → 70.60 ms，视频丢帧 24 → 17。对照截图中描边和显示密度正常。B1 长帧较多，B2 仅有按进程取回的完整应用指标，SurfaceFlinger 未取得可用呈现时间戳。结果支持取消强制图层，但离散度大，不能证明视频丢帧归因或保证实际片源的改善幅度。

## Recovery anchor

回滚基线见决策。以 `git log -1 --format=%H -- third_party/patches/media3-danmaku-layer-type.patch` 和该提交的本地恢复标签定位版本。下一步：核实上游分支已包含通过校验的提交，再合入目标分支；不要将下游差异反向带入上游。
