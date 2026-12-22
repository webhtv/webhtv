# WebHTV 特效弹幕设计评审与开源调研（C-DANMAKU-RICH-STYLES）

> 通用弹幕层 · 2026-12-22 · 已确认交互方向，交付评审与独立视觉样例。未修改 Android 应用、Media3、依赖锁、播放器或弹幕服务器。

## Recovery anchor

- 目标：开一个开关即有圆角胶囊、尖角框、火焰热评；能单独改变动效强弱与带框比例。用户确认缺少颜色和点赞时也要少量装饰。
- 基线：`Silent1566@66f9951496bad74a1133552f0d0f1c2ec859fb2c`，开始时工作区干净。现有弹幕接入 `af30e0c28dda553f8b818aa02650368942698dde`；`third_party/media-lock.json` 记录的媒体源码为 `e3e922d5c01bc0b564849940fe589daf37360d15`，以随包 sources JAR 和本地补丁为准。
- 结论：保留现有时钟、设置和排道，仅扩展单条弹幕的测量与绘制。不要用第二个悬浮层，两个独立排道器无法彼此避让。
- 状态：本地离线演示已覆盖两种片源、关闭与三档动效，数据和背景均为演示用。Android 原生效果、低配电视负载和用户的实际源未测。下一步：进入原生实施阶段前，按仓库要求单独确认评审范围。

## 播放时看到什么

入口：手机、电视的「弹幕设置 → 外观 → 颜色模式」下方。新控件不占用「显示 → 特效型」（`showSpecial`，只负责来源分类过滤），也不触碰对白字幕。以下数值为首版建议，不是上游协议。

| 控件 | 初始值 | 行为 |
|---|---|---|
| 特效弹幕 | 关 | 开启即可看到样式；关闭恢复现有渲染，保留原始内容、字体、描边、颜色及透明度。子项禁用并跳过遥控焦点，重新开启恢复所选值。 |
| 样式强度 | 局部微动 | 静态：照常滚动、无局部动画。局部微动：同一时刻最多一条，框内扫一次柔光或火焰轻亮。流光增强：最多两条，更亮的细边、单次扫光与小星芒；同一条不连续闪动。 |
| 带框比例 | 35% | 遥控左右或触摸拖动，0–100%，每步 5%。按条数同时计算圆角胶囊与多边形框，不代表屏幕面积；0% 仍可显示不带框的金色火焰热评。 |

比例调数量，强度只调表现。切换强度不重新抽样、不变速、不改总弹幕量。开关、强度和比例分别记忆；外观重置和全部重置都恢复表中默认值，密度/时间/显示重置不影响它们。演示页为了开箱对比从开启状态开始，仅在内存中记忆。

## 混排判定与示例

1. 先应用原有过滤、类型和显示区域规则。首版仅装饰普通滚动弹幕，固定、定位、字幕池及特殊池不参与；保留普通弹幕、倍速、暂停、拖动、列表跳播与偏移逻辑。
2. 只在展示副本中识别受支持的末尾标记。`这一帧好美<U+200A><U+FE0F>♡528` → 玫红圆角胶囊、心形徽标与原数值；蓝绿原色 → 深青半透明多边形、细金竖线；`这段配乐太绝了<U+200A>🔥3.9k` → 金色热评、矢量火焰、保留 `3.9k`。彩色热评可入暖金框。普通白字可带无点赞含义的点缀，不得生成虚假热度、身份或计数。
3. 以原色、源渐变、末尾标记选候选，不使用客户端强制彩色/渐变结果判断热度。颜色模式仍控制未入选文字；带框正文保证对比，框和徽标遵守全局透明度。异常后缀、长文本越界或资源缺失时完整保留原文。
4. 建议按播放时间分桶，用时间戳、正文与类型生成固定排序键；同内容同时间在回放、拖动或设备刷新后不换皮，不用每帧随机数或 XML 随机 ID。先取高赞与源颜色，纯白无标记只在余量内补少量。样例以 20 条为一组：35% 最多 7 条，65% 最多 13 条；其中无信号补位上限为总条数的 10%（纯白时最多 2 条）。不足不强填，不删普通弹幕。稀疏片段用累计配额而非每个小片段向下取整；直播只用已到达项，不等满组。
5. 可用空间不足时先去掉动效，再去框保留文本。关闭不修改原始数据，列表、复制、搜索、去重、重播仍使用同一个原文。

## 一手证据与接入点

- **A · 来源**：[FongMi 适配器](https://github.com/huangxd-/danmu_api/blob/a1ffa6ce27a54c758bafae743833a5cfcb759dfe/danmu_api/apis/clients/fongmi-api.js#L386) 返回 `?format=xml` 链接。[handleDanmusLike](https://github.com/huangxd-/danmu_api/blob/a1ffa6ce27a54c758bafae743833a5cfcb759dfe/danmu_api/utils/danmu-util.js#L145-L194) 在启用时为至少 5 赞的条目附加 U+200A、`🔥` 或 U+FE0F + `♡`、数字或 `k` / `w` 缩写。热评阈值依来源为 100 或 1000，按后缀而非客户端重算。兼容心形前变体选择符被省略；仅匹配有细空格、完整锚定末尾的格式，不把正文里任意爱心、年份、普通数字当成平台计数。标记是提示，不能证明真实来源或还原未缩写的数字。无需改服务端。
- **A · 本地**：`DanmakuSetting.java:440,495` 的外观重置与配置构造；`DanmakuSettingPanel.java:87,161,238,313` 的控件绑定、特殊类型过滤、重置和依赖态；`app/src/{leanback,mobile}/res/layout/view_danmaku_appearance.xml` 使用相同 ID；沿 `PlayerManager.java:1543,1624,1654` 应用配置。不改播放器解码链。
- **A · 平台**：[AOSP ValueAnimator.areAnimatorsEnabled](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-14.0.0_r1/core/java/android/animation/ValueAnimator.java#L410)：API 26+ 系统禁用动画时不启用局部特效，保留已选档位；API 24–25 不调用该接口。暂停时冻结局部时间，跳播清理过期动画，不建立独立时钟。
- **B · 相关实现**：第 3 节的上游样例用于组合绘制与尺寸设计，非效果或性能保证。本次不合并外部提交，无待移植的修复、PR 或回退链；不声称对标厂商的内部算法或帧率。

## 离线预览验证（非 App 截图）

本地交付 `build/reports/preview-danmaku/index.html`，不联网、不写设置，不打包进 App，清理 build 目录会移除。切换「彩色与高赞 / 纯白片源」或暂停对照，20 条固定样本不是线上抓取。

- 浏览器实测 1360×808、390×844：三档均选中相同 7 条，65% 时 13 条，0% 时 0 条。纯白源 35% 时 2 条带框、0 个计数。关闭后 20 条与原文逐条一致，两个子控件禁用，重开记忆档位和比例。
- 每种尺寸采样 5 种状态各 360 帧，三档局部同时亮起上限分别为 0/1/2，轨道横纵间距均为正。直接截图超时，按屏幕断点固定样式导出浏览器打印帧用于目视核对。未测 Android 渲染性能。

---

## 1. 目标现象、能力分层与边界

用户截图展示了与普通纯文本混排的富样式弹幕：半透明粉红/洋红圆角胶囊（细描边 + 心形/点赞小徽标）、深青/暗色多边形/箭头轮廓胶囊、金色热词文本（带火焰图标与计数）。**单张静态截图无法确认是否存在动态特效，也无法识别原始视频/弹幕提供方。**

工程上必须区分三类复杂度完全不同的弹幕形态：

1. **样式化普通滚动胶囊/徽章弹幕（本调研核心）**：沿常规轨道滚动或固定显示，视觉由矢量圆角/多边形底框、细描边、内嵌小图标、计数文本与配色构成，本质是“自定义测量 + Canvas 组合绘制”。
2. **定位/高级脚本弹幕（如 B 站 mode 7 / BAS 脚本）**：含任意路径、关键帧、坐标定位或脚本求值，与样式胶囊不是同一类问题，复杂度和安全风险均显著更高。
3. **复杂动效/礼物动画（Lottie / SVGA / 粒子）**：虽 `gradle/libs.versions.toml:41` 已有 `lottie = "6.7.1"`，但将独立动效实例挂载到高密度 TV 弹幕轨道属于不同的架构问题，存在**未做基准实测的合成、内存与生命周期集成风险**，不应与常规样式胶囊混为一谈。

## 2. WebHTV 本地现状与真实约束

- **模块与控制器**：`gradle/libs.versions.toml:44,119` 使用 `androidx.media3:media3-ui-danmaku:1.11.0-alpha01-fongmi`（`minSdk=24`，`compileSdk=37`，AGP `9.2.1`）；`PlayerManager.java:1543,1624` 直接绑定 `DanmakuController`，并已在其上完成四页设置、内容浏览跳播、临时偏移、外部字体与 `spider://` / WebSocket 直播集成（见 `docs/C-TV-DANMAKU-SETTINGS-danmaku-four-tab-settings.md`）。
- **已验证渲染器源码限制（本地 sources JAR：`third_party/maven/androidx/media3/media3-ui-danmaku/1.11.0-alpha01-fongmi/media3-ui-danmaku-1.11.0-alpha01-fongmi-sources.jar`）**：
  - `Danmaku.java:36` 为 `final class`，`:47` `text` 为纯 `String`，`:59` 虽有 `sourceGradientColors`，但无 `styleId`/背景/图标/点赞等字段。
  - `DanmakuView.java:48` 为 `final class`，`:865` 私有 `drawText()` 仅调用 `Canvas.drawText`（`:869,:875,:884-885,:899-900`）；宽度仅以 `Paint.measureText(text)` 计算（`:222,:309,:955,:987,:1069`）；碰撞检测依赖 `d.measuredWidth`（`:674-689`），轨道行高也需计入垂直内边距；`POOL_SPECIAL` 仅映射 `config.showSpecial`（`:596-597`），无公开自定义渲染钩子。
  - 解析器保留度：`QQParser.java:44-57` 保留 `content_style.color`/`gradient_colors`，`YoukuParser.java:43-58` 保留 `propertis.color`/`gradientColors`（并非所有上游样式都被丢弃），但两者均未映射胶囊/边框/图标/点赞；`BiliParser.java:51-54` 仅读取 `p` 属性与文本。
- **直接结论**：若在现有 FongMi 弹幕模块上支持截图类富样式，**必须同时扩展数据模型 + 完整碰撞盒测量（总宽含全部 padding/内部间距/图标/计数，轨高含垂直 padding 与实际绘制高度） + 绘制钩子/补丁**，它**不是**配置项开关，也不能靠简单继承或传 `Spannable` 绕过。

## 3. 开源项目一手调研（精选 4 项）

> 访问日期：2026-12-22。源码锚点固定到本次核对的版本。

| 项目（一手仓库） | 已核验许可证 | 配置/归档状态（不做维护活跃度推断） | 渲染扩展核心 API（源码锚点） | 与截图样式差距 & WebHTV 适配成本 |
|---|---|---|---|---|
| **[bilibili/DanmakuFlameMaster](https://github.com/bilibili/DanmakuFlameMaster)** | **Apache-2.0**（[`LICENSE`](https://github.com/bilibili/DanmakuFlameMaster/blob/e2846461a09e33720a049f628f09c653f55531f0/LICENSE)） | 未归档；[`README.md`](https://github.com/bilibili/DanmakuFlameMaster/blob/e2846461a09e33720a049f628f09c653f55531f0/README.md) 仍列 `jcenter()` / `0.9.25`，[`build.gradle`](https://github.com/bilibili/DanmakuFlameMaster/blob/e2846461a09e33720a049f628f09c653f55531f0/DanmakuFlameMaster/build.gradle) 为 `compileSdkVersion 25`（本次未评估维护活跃度） | [`DanmakuContext.setCacheStuffer`](https://github.com/bilibili/DanmakuFlameMaster/blob/e2846461a09e33720a049f628f09c653f55531f0/DanmakuFlameMaster/src/main/java/master/flame/danmaku/danmaku/model/android/DanmakuContext.java#L626)、[`BaseCacheStuffer`](https://github.com/bilibili/DanmakuFlameMaster/blob/e2846461a09e33720a049f628f09c653f55531f0/DanmakuFlameMaster/src/main/java/master/flame/danmaku/danmaku/model/android/BaseCacheStuffer.java#L13)（`measure`/`drawDanmaku`）、[`SimpleTextCacheStuffer.drawBackground`](https://github.com/bilibili/DanmakuFlameMaster/blob/e2846461a09e33720a049f628f09c653f55531f0/DanmakuFlameMaster/src/main/java/master/flame/danmaku/danmaku/model/android/SimpleTextCacheStuffer.java#L81)、[`SpannedCacheStuffer`](https://github.com/bilibili/DanmakuFlameMaster/blob/e2846461a09e33720a049f628f09c653f55531f0/DanmakuFlameMaster/src/main/java/master/flame/danmaku/danmaku/model/android/SpannedCacheStuffer.java#L17)、[`BaseDanmaku.text: CharSequence`](https://github.com/bilibili/DanmakuFlameMaster/blob/e2846461a09e33720a049f628f09c653f55531f0/DanmakuFlameMaster/src/main/java/master/flame/danmaku/danmaku/model/BaseDanmaku.java#L57)；官方 [`BackgroundCacheStuffer`](https://github.com/bilibili/DanmakuFlameMaster/blob/e2846461a09e33720a049f628f09c653f55531f0/Sample/src/main/java/com/sample/MainActivity.java#L132) 示范矩形底框 + `ImageSpan` | 提供 Canvas 背景/`Spanned` 钩子，**不自带截图一整套成品**；配置较旧，替换接入需适配或重接现有控制器、设置、解析结果与直播契约 |
| **[KwaiAppTeam/AkDanmaku](https://github.com/KwaiAppTeam/AkDanmaku)** | **MIT**，含传递依赖 libGDX **Apache-2.0**（[`LICENSE`](https://github.com/KwaiAppTeam/AkDanmaku/blob/48c0af485b093593e944581ef57da730ff2d7258/LICENSE)） | 未归档；[`docs/Guide.md`](https://github.com/KwaiAppTeam/AkDanmaku/blob/48c0af485b093593e944581ef57da730ff2d7258/docs/Guide.md) 示例版本 `1.0.3`、[`gradle.properties`](https://github.com/KwaiAppTeam/AkDanmaku/blob/48c0af485b093593e944581ef57da730ff2d7258/gradle.properties) 为 `COMPILE_SDK_VERSION=30`（本次未评估维护活跃度） | [`DanmakuRenderer`](https://github.com/KwaiAppTeam/AkDanmaku/blob/48c0af485b093593e944581ef57da730ff2d7258/library/src/main/java/com/kuaishou/akdanmaku/render/DanmakuRenderer.kt#L40)（`updatePaint`/`measure(): Size`/`draw`）、[`TypedDanmakuRenderer`](https://github.com/KwaiAppTeam/AkDanmaku/blob/48c0af485b093593e944581ef57da730ff2d7258/library/src/main/java/com/kuaishou/akdanmaku/render/TypedDanmakuRenderer.kt#L39)（按 [`DanmakuItemData.danmakuStyle`](https://github.com/KwaiAppTeam/AkDanmaku/blob/48c0af485b093593e944581ef57da730ff2d7258/library/src/main/java/com/kuaishou/akdanmaku/data/DanmakuItemData.kt#L71) 分发）；官方 [`UpLogoRenderer.kt`](https://github.com/KwaiAppTeam/AkDanmaku/blob/48c0af485b093593e944581ef57da730ff2d7258/samples/app/src/main/java/com/kuaishou/akdanmaku/sample/UpLogoRenderer.kt#L15) 示范扩宽/高 `Size` + `drawRoundRect` + `Drawable` 徽标 | `TypedDanmakuRenderer` + `Size` 接口清晰，示例含圆角底+徽标但**不自带截图一整套成品**；[`library/build.gradle`](https://github.com/KwaiAppTeam/AkDanmaku/blob/48c0af485b093593e944581ef57da730ff2d7258/library/build.gradle#L31) 强依赖 **libGDX + Ashley ECS + 多 ABI `.so`**，包体与接入负担重 |
| **[bytedance/DanmakuRenderEngine](https://github.com/bytedance/DanmakuRenderEngine)** | **Apache-2.0**（[`LICENSE`](https://github.com/bytedance/DanmakuRenderEngine/blob/577d3f4e170283a5bdb198af3ca924b8c32d1ab4/LICENSE)） | **已确认归档（Archived）**；纯 Kotlin/AndroidX 无 `.so`，[`build.gradle`](https://github.com/bytedance/DanmakuRenderEngine/blob/577d3f4e170283a5bdb198af3ca924b8c32d1ab4/danmaku-render-engine/build.gradle#L4) 使用已弃用 `kotlin-android-extensions` | 数据/绘制分离：[`DanmakuData`](https://github.com/bytedance/DanmakuRenderEngine/blob/577d3f4e170283a5bdb198af3ca924b8c32d1ab4/danmaku-render-engine/src/main/java/com/bytedance/danmaku/render/engine/data/DanmakuData.kt#L26) + [`DrawItem<T>`](https://github.com/bytedance/DanmakuRenderEngine/blob/577d3f4e170283a5bdb198af3ca924b8c32d1ab4/danmaku-render-engine/src/main/java/com/bytedance/danmaku/render/engine/render/draw/DrawItem.kt#L30)（`onBindData`/`onMeasure`/`onDraw`/`recycle`）+ [`IDrawItemFactory`](https://github.com/bytedance/DanmakuRenderEngine/blob/577d3f4e170283a5bdb198af3ca924b8c32d1ab4/danmaku-render-engine/src/main/java/com/bytedance/danmaku/render/engine/render/draw/IDrawItemFactory.kt#L26) + [`DanmakuController.registerDrawItemFactory`](https://github.com/bytedance/DanmakuRenderEngine/blob/577d3f4e170283a5bdb198af3ca924b8c32d1ab4/danmaku-render-engine/src/main/java/com/bytedance/danmaku/render/engine/control/DanmakuController.kt#L120) + [`IRenderLayer`](https://github.com/bytedance/DanmakuRenderEngine/blob/577d3f4e170283a5bdb198af3ca924b8c32d1ab4/danmaku-render-engine/src/main/java/com/bytedance/danmaku/render/engine/render/IRenderLayer.kt#L27)；官方 Demo [`AdvancedDanmaku.kt`](https://github.com/bytedance/DanmakuRenderEngine/blob/577d3f4e170283a5bdb198af3ca924b8c32d1ab4/demo/src/main/java/com/bytedance/danmaku/render/engine/demo/demo/advanced/AdvancedDanmaku.kt#L25) + [`DiggDanmaku.kt`](https://github.com/bytedance/DanmakuRenderEngine/blob/577d3f4e170283a5bdb198af3ca924b8c32d1ab4/demo/src/main/java/com/bytedance/danmaku/render/engine/demo/demo/advanced/DiggDanmaku.kt#L32) 已给出**半透明点赞图标+计数圆角胶囊**现成示例 | 架构与组合示例最贴合需求，但**不自带截图一整套成品**（无截图同款粉红描边/多边形箭头/火焰素材）；仓库已归档，替换接入需适配或重接现有控制器、设置、解析结果与直播契约 |
| **[weizhenye/Danmaku](https://github.com/weizhenye/Danmaku)**（Web 设计参考） | **MIT**（[`LICENSE`](https://github.com/weizhenye/Danmaku/blob/e91bd7ad2ef6c1f8d6bc40d71698594696996e1e/LICENSE)） | 未归档；[`package.json`](https://github.com/weizhenye/Danmaku/blob/e91bd7ad2ef6c1f8d6bc40d71698594696996e1e/package.json) 当前为 `2.0.10`（本次未评估维护活跃度） | 每条弹幕支持 `render()` 钩子：DOM 引擎返回 `HTMLElement` 后以 `offsetWidth`/`offsetHeight` 测量（[`src/engine/dom.js`](https://github.com/weizhenye/Danmaku/blob/e91bd7ad2ef6c1f8d6bc40d71698594696996e1e/src/engine/dom.js#L22)）；Canvas 引擎返回预绘 `HTMLCanvasElement` 取 `cvs.width`/`cvs.height`（[`src/engine/canvas.js`](https://github.com/weizhenye/Danmaku/blob/e91bd7ad2ef6c1f8d6bc40d71698594696996e1e/src/engine/canvas.js#L30)）；碰撞器 [`src/internal/allocate.js`](https://github.com/weizhenye/Danmaku/blob/e91bd7ad2ef6c1f8d6bc40d71698594696996e1e/src/internal/allocate.js#L7) 只依赖统一 `width`/`height` | **仅作架构参考**：Android TV 叠 WebView 存在**未做基准实测的合成、内存、遥控焦点与播放同步集成风险**；其“渲染产出真实边界框 -> 碰撞器解耦”思路值得复用 |

> 示例审慎提示：[`DiggDanmaku.kt:74`](https://github.com/bytedance/DanmakuRenderEngine/blob/577d3f4e170283a5bdb198af3ca924b8c32d1ab4/demo/src/main/java/com/bytedance/danmaku/render/engine/demo/demo/advanced/DiggDanmaku.kt#L74) 计算 `width` 时仅累加了图标宽、数字宽与左右 padding，漏掉了 [`updateXY:105`](https://github.com/bytedance/DanmakuRenderEngine/blob/577d3f4e170283a5bdb198af3ca924b8c32d1ab4/demo/src/main/java/com/bytedance/danmaku/render/engine/demo/demo/advanced/DiggDanmaku.kt#L105) 绘制偏移用到的 `mCountMarginLeft`。上游 Demo 仅作为架构/扩展点设计证据，**不是可直接照搬的正确性模板**；实际实现的总宽与总高必须完整计入**所有**内部间距（margin/gap）与真实绘制边界。

## 4. 数据源元数据限制与输入安全边界

- **上游信息不可无中生有**：仅含 `(time, text, color)` 的 XML 没有结构化胶囊、边框、素材与点赞字段；部分来源已在文本末尾附上可显示的热度；即便 QQ/Youku JSON 源目前在本地解析器中也只保留颜色与渐变色，丢失的样式元数据无法事后重建，除非上游源（或 `spider://`/WebSocket 协议）显式提供结构化字段。
- **语义与运行时降级约束**：**关闭时保持原渲染；仅展示源中已有的点赞/热度标记；本地重复聚合计数不得伪称平台点赞数**（若未来做本地重复弹幕合并，语义须与平台点赞严格区分）。
- **安全归一化原则**：所有外部输入（XML/JSON/WS/`spider://`）都应归一为**有界结构体**（如白名单枚举 `styleTemplate`、白名单 `badgeType`、长度/数值钳制的 `badgeCount`、校验过的 ARGB/渐变色数组），并映射到**本地内置白名单 Canvas/Vector 模板**；**禁止**解析执行外部脚本、HTML/CSS 模板或加载未受控远程脚本资产。

## 5. 方案对比与推荐最小路线（选型）

| 方案 | 收益 | 成本与风险 | 建议 |
|---|---|---|---|
| **不改（No change）** | 保持现有链路，不新增本次变更风险 | 仅支持普通/描边/单色及已有渐变文本，无法呈现胶囊底框、多边形框与徽标计数 | 若产品暂不强需求富样式，可作基线 |
| **原样引入上游引擎（Unmodified upstream）** | 获得现成自定义渲染扩展点（DRE/AkDanmaku 较清晰，且 DRE Demo 含半透明点赞胶囊示例） | 均不自带截图一整套成品，DRE 已归档且其余两项配置较旧（本次未评估维护活跃度）；替换接入需适配或重接现有控制器、设置、解析结果与直播契约；AkDanmaku 还带 libGDX native `.so` | **不推荐**直接整库替换 |
| **WebHTV 窄适配方案（WebHTV-adapted）** | 保留现有播放器、设置页与全部数据源；按白名单模板精准覆盖截图类圆角胶囊、多边形框、心形/火焰徽标与计数 | 后续若立项，需要设计最小数据/测量/绘制扩展接口（涉及弹幕渲染模块变更，须走独立设计与制品评审） | **推荐路线**（来源已确认，原生实施另行评审） |

## 6. 原生接入顺序与风险

1. 在定向测试中固定源标记、输入上界、稳定排序和比率语义；再扩展 `DanmakuConfig` 的启用、档位和比例，关闭默认走旧逻辑。复用 `DanmakuController`，避免变动 WebSocket、`spider://`、主动换源取消和列表快照约定。
2. 单条样式在准备阶段解析并缓存。统一初次、追加、重测、配置变化和实时流的测量。正文、图标、计数、所有间距、尖角、描边和动效最大边界共同决定宽高；`DanmakuView.java:1161` 的轨高须容纳实际高度。宽度或字体变化重排，滑块拖动合并更新，不新建播放会话。
3. 在原画布按模板绘制底框、徽标、文本、角标和裁剪在内部的扫光；复用画笔、路径、图标及着色器。预留软绘制阴影路径（`DanmakuView.applyLayerTypeForStyle`），不挂每条独立动画实例。保留 `third_party/patches/media3-danmaku-live.patch`，仅定向重建、核验受影响的 `media3-ui-danmaku` 制品及来源，不重建无关 native 组件。
4. 两端同名控件接入后覆盖遥控焦点、触摸、即时生效、重置与本地化。新增样式不覆盖旧的「字体效果」「颜色模式」「特效型」选项。

## 7. 原生验收与回滚条件

- 正反例：`♡` / `🔥` 在正文中、普通空格、未开启点赞、缺省原色、异常数值、`k/w`、变体选择符、中文与 emoji；未匹配不删字，不虚构。固定种子样本验证比例单调、切档不改候选、纯白上限与开关恢复。
- 相同片源、时刻、字号、视口及主题，对比电视与手机开关前后；长句、最大字号、最小行距和高密度场景无新增重叠或裁切。测试暂停、倍速、拖动、切集、外部字体、过滤及直播追加。
- 真机按同一段密集弹幕对照关闭、微动、增强，检查帧耗时、丢帧、分配及内存增长。无法稳定在设备刷新预算内时优先取消增强效果，未完成性能对比不作真机通过结论。
- 回滚：关闭即恢复旧路径。若原生改动出现回归，整体退回对应原子提交，成套恢复补丁、锁与制品；本评审本身未触碰它们。
