# C-TV-DANMAKU-SETTINGS — 上游弹幕设置恢复与手动搜索请求隔离

## Recovery anchor

- 当前目标：完成用户新授权的全部上游弹幕能力（内容浏览/过滤/跳播、临时偏移、外部字体、Spider直播及相关所有权），通过专题分支真实双亲merge接入；只改弹幕，不整仓/不push/native不动。
- 当前基线：`3c3f22a6474519135a31b52c4938bda94d123986`（目标 `Silent1566`）；实施分支 `upstream/c-tv-danmaku-complete-20261213`，guard `C-TV-DANMAKU-COMPLETE`。首轮四页设置提交 `078515232fc296a86f2711b4db396c08a00794b4`/tag已在当前基线内，不重写。
- 上游对照冻结：`https://github.com/FongMi/TV`，`fongmi@e31a664b0fe55dcce2a60de711247c4599d6168d`，2026-12-13远端head verified；访问日期 2026-12-12。
- 当前状态：完整弹幕专题已验收并提交af30e0c28dda，附annotated recovery tag；本记录随真实双亲merge合入Silent1566。Mobile127/Leanback157、双端Java编译、12截图、独立复审通过；原35 app/.cxx受保护，不push。最终恢复锚点见文末。
- 回滚：续项验收后用 `git revert -m 1 <merge-commit>` 撤销该单元；merge第一父将为当前基线。首轮可独立revert `078515232fc296a86f2711b4db396c08a00794b4`；初始 `app/.cxx/` 35路径保护，未提交不做reset/删除。
- 下一步 / Next action：本次guard闭合合并/tag后，无剩余功能编辑；交付实际commit/tag与无实机验证限制。

## 为什么本地缺失（本地删除来源）

本地按“简化设置”连续删改，恢复前的实际状态是两页（外观/时间）且底部固定弹幕被强制关闭：

| 本地提交 | 行为 |
|---|---|
| `3668ed3be51a8d973d4ef5f642c9376ad42ce05b` Simplify danmaku display settings | 删除 `view_danmaku_density.xml`、把一个“显示行数”滑块塞进外观页，`getConfig()` 起改用固定默认值（`maxOnScreen`/`scrollAreaRatio`/`lineSpacing`/`showScroll`…不再读用户设置） |
| `dcaa55ee6b535d056bedda27e5ea4070744b9b11` Consolidate danmaku display settings tabs | 删掉“显示”页签，把行数滑块并进外观页 |
| `d1e3aadf682dd98c508d8a4a1b014141dd96a1ab` Disable bottom danmaku | `setShowBottom(false)`、`setMaxBottomLines(0)`，顶部/滚动行数被单一 `getDisplayLines()` 覆盖 |
| `3985011b083e10447e00bdfaa4a285c368a30b36` Add fixed danmaku row shortcuts | 顶部/底部分别独立行数（本地后续又被合并成单一滑块） |

## 上游提交台账与处置（完整 40 位 ID）

| 上游提交 | 上游意图 | 处置 |
|---|---|---|
| `e635d7dcca67e5633bebda5f23528d98ac9ddea9` Refine playback controllers, tracks and TV/mobile controls | 四页弹幕设置（外观/时间/密度/显示）+ 双端布局 + 外部字体 + `SettingPanelViews` 页签 | **窄适配**：恢复四页结构与全部控件、双端布局、`SliderUtil`；**不移植** `SettingPanelViews`/`PlaybackDialog`/`MaterialButtonRadioGroup`/外部字体 |
| `634ddc0684105bc85dc185fbb385a23ea1aa2bd5` Align playback danmaku search with subtitle search | `DanmakuApi` 改实例级 tag/requestId；手动搜索异常 post 到 UI；搜索弹窗增加 playback 观察者与恢复 | **窄适配**：新增实例级 `scopedTag` + `newScopedCall`/`cancelScoped`、`readResponse`（非 2xx/空体抛错）、陈旧响应先 `close()` 再丢弃、响应回调内二次校验 owner；**不移植** controller/`PlaybackDialog` 体系 |
| `0db8689c72c683b225d3f421f1f0cc1470076750` Keep playback speed and danmaku offset temporary | 删除持久化 offset，改为每次播放临时并在新媒体复位 | **本轮不实施**（评估台账行 128 已列“暂缓/产品语义”）。改为保留持久语义并把范围放宽到上游 ±300 s，`resetTiming` 仍清零 |
| `86f1393cfe5a7b3f38e81d513c40e3f71648b8e2` Fix danmaku show | 弹幕显示默认值与开启加载时同步显示 | **采纳**：`isShow()` 默认 true，`putLoad(true)` 时 `putShow(true)` |
| `9593061536361ec715728346779936400fb03e38` streamline subtitle timing settings | 时间页整理 | **部分采纳**：恢复时间页三控件与 ±300 s 范围；offset 临时化部分不采纳 |
| `0addfec68454b588c5c77cfbdaaf230714cbece8` Bind subtitle and danmaku overlays to PlayerView | 弹幕外部字体（`ExternalFont`/`MpvConfigFile`）与 typeface | **不移植**：本地无 `ExternalFont`/`MpvConfigFile.getSubtitleFontsDirectory()`，字体属 E4-LIBASS 增补候选 |
| `773cae11bf3b89ef26f7353ce8a534c775984df2` Integrate libass and advanced subtitle controls | libass/双字幕/字体 | **不适用**：本地已有等价或更强的 ASS 体系（E4-LIBASS） |
| `0591d49a818409979314eec97732645a62ce9ad2` Extend crawler networking and live danmaku | 单个 `player/LiveDanmaku.java`（`spider:` 订阅） | **不适用**：本地是自有 WebSocket 管线（Session/Buffer/Batcher/Retry/Metrics + 9 个测试），非缺失 |

## 设计方案比较

| 方案 | 取舍 | 结论 |
|---|---|---|
| no change | 保留两页设置、底部弹幕强制关闭、手动搜索销毁时全局 `cancel(TAG)` 误伤自动搜索 | 不满足需求 |
| 原样上游 | 需 `PlaybackDialog`/`SettingPanelViews`/`ExternalFont`/`MaterialButtonRadioGroup` 与临时偏移生命周期；会改变持久偏移语义、引入字体子系统、把请求所有权搬出本地 manager | 拒绝 |
| 窄适配（采纳） | 四页结构与控件全恢复、`SliderUtil` 对齐 Slider 网格约束、双端自定义玻璃样式保持；手动搜索用实例 tag 隔离；偏移保持持久并加边界 | **选择** |

## 证据（accessed 2026-12-12）

| 来源 | 等级 | 支撑结论与本地适用性 |
|---|---|---|
| `developer.android.com/reference/com/google/android/material/slider/Slider` | A | `valueFrom<valueTo`；`stepSize` 必须整除区间，否则布局期 `IllegalStateException`；`setValue` 必须落在网格内 | 新增 `SliderUtil.snap` 在 `setValue` 前吸附历史非网格值，正是为此 |
| Material 1.14.0 AAR `res/color/m3_text_button_background_color_selector.xml`（本地缓存实读） | A | OutlinedButton/TextButton 的选中填充由 `state_checked` 驱动，`selected` 不参与 | 本地四页页签为 `MaterialButtonToggleGroup` 子项且未声明 `android:checkable`，`setSelected` 无法让高亮跟随；实测两次基于 `checked` 的修法均无效，故改为在面板代码中确定性设置页签文字色（仅 leanback，移动端沿 XML `state_selected`） |
| `raw.githubusercontent.com/square/okhttp/parent-4.12.0/okhttp/src/main/kotlin/okhttp3/Call.kt` | A | “Requests that are already complete cannot be canceled.”取消不是结果撤销原语 | 手动搜索隔离只解决跨 owner 互杀；应用结果前仍需 owner 复核（本地已有） |
| 同上 `ResponseBody.kt` | A | 响应体必须关闭，`string()` 一次性消费 | 陈旧响应在丢弃分支显式 `close()`，`readResponse` 用 try-with-resources |
| `developer.android.com/guide/fragments/lifecycle` | A | Fragment view 有独立生命周期，视图相关清理放 `onDestroyView` | 两个搜索弹窗在 `onDestroyView` 取消自己的 Call 与 scoped tag |
| 本地 `catvod/.../OkHttp.java:226-229` | A | `cancel(String)` 按 `request.tag().equals(...)` 精确匹配 | 实例 `scopedTag` 不会命中自动搜索的静态 TAG |

论文/benchmark 不适用：本单元无新算法、无性能或吞吐主张；性能收益一律不作声称。

## 接口与兼容性合同

- 保留 `DanmakuApi.canSearch/canAutoSearch/newCall/search/searchOwned/cancel/cancel(String)/arrayFrom` 公共签名与语义；新增 `newScopedCall`/`cancelScoped`/`readResponse` 为增量。
- 保留 `danmaku_max_scroll_lines`/`_top_`/`_bottom_`/`danmaku_time_offset` 等原有 pref key；`Backup.java:271` 以 `danmaku_` 前缀整体备份，旧备份仍可恢复。
- 恢复 `getMaxTopLines`/`getMaxBottomLines` 独立语义（0..10）与 `showBottom`，删除仅本地存在的 `getDisplayLines`/`putDisplayLines`（无残留调用）。
- 设备档默认值保持本地较保守值：TV `80`/`0.42`，移动 `150`/`0.5`（`getDefaultMaxOnScreen`/`getDefaultScrollAreaRatio`），`resetDensity` 回到该档位而非库通用默认。

## 验证（已执行）

- leanback：`DanmakuSettingTest` 12 + `DanmakuApiOwnershipTest` 5 + `VideoDanmakuOwnershipTest` 23 = **40 通过 / 0 失败**。
- mobile：`DanmakuSettingTest` 12 **通过 / 0 失败**（同一契约在两种 flavor 下各自断言设备档默认值）。
- 双端 `compileLeanbackArm64_v8aDebugJavaWithJavac` / `compileMobileArm64_v8aDebugJavaWithJavac` 通过。
- `git diff --check` 与全部弹幕 XML 解析通过。
- 截图：`app/build/reports/danmaku-ui/danmaku-{leanback,mobile}-zh-night-{appearance,timing,density,display}.png`，600×760dp、zh-CN、night；断言含非空白渲染、页签单行不截断、各页有尺寸。**无 Before 截图**（原两页布局未留存），据 R6 以 After + 本说明代替。
- 过程中两次“让 Material `checked` 跟随页签切换”的修法均被测试否决，已放弃并改为确定性高亮；失败日志留存在 `/tmp/c-danmaku-final{2,3}-*.log`。

## 未决门槛与已知限制

- **未设备/实机验收**：底部固定弹幕、四页遥控焦点手感、真实弹幕密度观感均未在电视/手机实机确认。
- 行数上限可能超过渲染器实际轨道数（`DanmakuView.getConfiguredTrackCount` 按视图高度与 `scrollAreaRatio` 收敛），此时标签显示值大于生效值——不阻塞，属语义提示问题。
- 历史非网格值只在拖动该滑块后写回；吸附本身已避免 Slider 网格崩溃。
- `putLoad(true)` 会覆盖已手动关闭的 `danmaku_show=false`（与上游一致，且 `DanmakuDialog` 开关本来同步两者）。
- 手动搜索的 HTTP 状态错误文案未本地化（沿用 `IOException("HTTP <code>")`）。
- 未移植：弹幕外部字体、`PlaybackDialog` controller、临时偏移语义。

## 完整弹幕接入续项 — 2026-12-13

### 当前授权与恢复锚点（覆盖上方本轮未实施说明）

- 已定：用户明确要求“弹幕相关的都需要合入，采用合并提交的方式接入”；包含此前未合入的内容浏览/搜索跳播、临时偏移、外部字体和 `spider://` 直播弹幕。无需再次审批；无远端推送授权。
- 采用：保留 WebHTV 现有播放器、字幕、预载、WebSocket 弹幕及四页玻璃样式，在专题分支上补全能力后用 `--no-ff` 双亲 merge 接入；不直接合入上游整仓历史。
- 排除：无关上游功能、MPV/FFmpeg/JNI 原生制品或整套依赖升级；`app/.cxx/` 35 个任务开始前脏文件受 guard 指纹保护。
- 完成标准：冻结源提交逐项处置无遗漏；新增契约/生命周期/富文本弹幕测试、双端编译、相关 UI 验收及 Lead 差异审查通过，再创建原子提交/恢复标签和双亲合并提交/恢复标签。

- 本地基线：`3c3f22a6474519135a31b52c4938bda94d123986`；集成分支 `upstream/c-tv-danmaku-complete-20261213`；guard `C-TV-DANMAKU-COMPLETE`，lane `upstream`。
- 上游冻结：FongMi/TV `fongmi@e31a664b0fe55dcce2a60de711247c4599d6168d`，2026-12-13 经远端 `ls-remote` 确认；本机 `/tmp/fongmi-tv-ref` 为该精确源。配置代理 127.0.0.1:7897 不可达，直连 GitHub 查询成功。
- 实际进展回顾（2026-12-13）：跨模块编译/审查持续到08:xx CST，原因是worker续跑错误、测试 harness stale、R8审查发现的多项隐藏owner/lifecycle边界。阶段估时已过期，最终完成证据和设备缺口在 Final Lead Acceptance；不得据旧预计时间省略最后closure。
- 当前状态：最终wildcard测试与截图已通过，3个独立code review均无Critical/Important待处理。Git分支/提交状态在下面Closure记录更新。
- 已证实缺口：`catvod` Spider 无弹幕订阅 API，JS/Python 无对应桥；现有 WebSocket 不是 `spider://` 的等价实现。上游状态消息和富类型弹幕必须分别处理，不能静默降为纯文本。
- 回滚：最终 merge 用 `git revert -m 1 <merge-commit>`；其第一父提交须为本地基线。集成代码可整体回滚，不移动或重写现有提交/标签。
- 下一步：先修复 `DanmakuFontSelector.java` 的 `Task.execute` 编译引用；随后由 core 完成 accepted-media reset 与 SPIDER owner-routing，顺序运行 Red/Green 测试与双 flavor 编译，然后 runtime/UI scoped tests + 同视口截图，Lead review 后提交/tag/true two-parent merge。

### 方案与约束

| 方案 | 结果 | 选择 |
|---|---|---|
| 不改 | 保留四页设置，但遗漏新能力，不满足此次全量要求 | 否决 |
| 原样合并 FongMi/TV 分支 | 混入无关控制器、运行时及播放器变动，破坏已验证的本地所有权与制品边界 | 否决 |
| 全量弹幕行为 + WebHTV 窄适配 + 专题分支真实 merge | 每个弹幕行为有源映射；保持现有播放器，按需要补最小接口/运行时适配 | 采用 |

不声称性能改善。仅在已验证为必需时更改 Media3 弹幕模块的 Java API/同模块制品；不反射读取私有字段，不全量重建无关 Media3 模块或 native。共享文件只允许一个实现者持有；代码子代理不提交/切分支，最后由 Lead 统一原子闭合。

### 已冻结的实现计划 / 边界（2026-12-13 01:18 CST）

1. 核心/Media3：唯一持有 `PlayerManager.java`。补 `DanmakuController.getItems()` 返回不可修改的当前已加载有序快照，复用现有加载 generation，不拦截/复制全部 parser/fetcher。不变更版本，仅重编弹幕 Java 类与同模块 sources/AAR/module 校验并在 lock 记录 override，逐字节验证无关 class/资源及所有其他 AAR/native 不变。
2. 核心临时偏移：`PlayerManager` 独占偏移状态；普通 start/parse 的新媒体替换及两个预载接管成功路径归零，seek、设置页重绑、弹幕源重选、预载候选创建不归零。配置刷新叠加当前偏移；发布监听让常驻面板同步，不再读取/写入历史全局偏移。 ±300 秒钳制保留，播放倍速不属此次弹幕范围。
3. 设置/浏览/字体：唯一持有 `DanmakuSetting.java`、设置面板/弹窗、弹幕选择弹窗、相关双端资源及新内容/字体类。从现有弹幕菜单新增内容浏览入口，支持按时间展示、过滤关键词、当前跟随和选择跳播；字体提供系统默认/现有字体选择，缺失/无效字体回退，缓存不能每帧读盘。保持四页、遥控焦点、密度本地默认和原搜索所有权。
4. 爬虫订阅：唯一持有 `catvod` Spider、`SiteApi`、JS/Python 弹幕桥、`DanmakuUrlPolicy` 与新 `SpiderDanmakuSession` 及对应测试。新增 `AutoCloseable danmaku(String, Consumer<JSONObject>)` 和 URL helper；严格 authority + 单个解码 path segment，不用 DNS host 解释站点 key。保持 Java/JAR、JS/Python 可用的真实桥和取消句柄，不引入无关运行时升级。
5. 生命周期：核心仅调用 session 接口，现有 WebSocket 管线不替换。订阅 start/stop/close 与所有权在发布和主线程交付都验证；即使插件订阅阻塞，stop 立即阻断迟到回调，返回的旧句柄只关闭一次。富类型 scroll/top/bottom/reverse、size、RGB/gradient 不丢失，状态消息与内容分离，有界入队/批交付。

共享接口固定：`PlayerManager.getDanmakuItems(): List<androidx.media3.ui.danmaku.Danmaku>`；`getDanmakuTimeOffsetMs(): long`、`setDanmakuTimeOffsetMs(long): void`、`addDanmakuTimeOffsetListener(LongConsumer): void`、`removeDanmakuTimeOffsetListener(LongConsumer): void`。新 `SpiderDanmakuSession(Listener)`，`start(Uri,long ownerToken)` / `stop()` / `close()`；Listener `onBatch(long,List<Danmaku>)` 与 `onState(long,State,String)`，State `CONNECTING/READY/RETRYING/ERROR/STOPPED/CLOSED`。核心使用统一单调 source owner token，不混用两个传输的内部计数。

| 子任务 | 首次实施 run | 写范围 / 交付 | 验收 |
|---|---|---|---|
| 核心/制品 | 1/3 | manager、ui-danmaku patch/产物/lock、核心测试 | 快照不可变、加载代次/清理正确，四种媒体替换复位/seek不复位，其他制品逐字节不变 |
| 设置/浏览/字体 | 1/3 | 设置、弹幕相关UI/资源、字体与内容模型及测试 | 临时偏移监听生命周期、浏览/过滤/跟随/跳播、字体故障回退、双端渲染/焦点 |
| 爬虫/会话 | 1/3 | Spider/SiteApi/JS/Python、URL策略、新会话及测试 | 富内容协议、非法URI/输入拒绝，close与迟到订阅竞态/背压通过，WebSocket不回归 |

验证统一串行 Gradle 锁 `/tmp/webhtv-danmaku-gradle.lock`，每次完整日志落盘再摘要；先测试失败证明缺口，再最小实现，相关改动后重跑。最终 Lead 阅读完整 diff、独立风险验证和同场景截图；当前8张四页截图已作 Before 证据，新增页只有 After。

### 上游弹幕提交差异核对补充（2026-12-13，run 2/3）

冻结 FongMi/TV `e31a664b0fe55dcce2a60de711247c4599d6168d`。共检查 243 个提交的相关路径索引，并对具名弹幕/content/font/Spider diff 看实际源码；不将 rebased ID 自动算新功能。文件名过滤遗漏 shared hooks：`b8beb5debf3def30b4ea70fc10a2be59b6e24078` 在 `PlaybackActivity` 回调中收紧 native playback owner；本地更细 controller gates 见 `PlaybackActivity.java:868,888,911` 与 `PlayerManager.java:1055–1072`，必须保留。`1fcb978dcfd26e0798d792b38939ab566bae18e8` 只是重排原设置项/focus，不加能力。

| FongMi/TV 完整 commit | Danmaku 实际 hunks 与处置 |
|---|---|
| `b802f538cb25bab7252bc170279101b6e409cec4` | 四页设置/resetAll/search presentation 后续；UI能力本地已恢复，保留 WebHTV menu。 |
| `179cd159266121932ab570b5188b1f9fccf65461` | HTTP/error隔离及手动source owner由本地隔离标签+当前trace guard覆盖，仍保留本地分组/玻璃交互。 |
| `8146efc17c91c4f75b1b8db36fbc11ceaf93b1a7` | Density 反向或滚动联动本地已有。 |
| `97afc7891181d1799fadcd19635b3edd893c4e50` | QR/API URL UI 后续，不是新弹幕协议；保留本地 URL 校验。 |
| `f803adce0bfffebd05a2115a126aa3334ae99a11` | 增 site `danmaku=0` 自动搜索禁用；`PlaySpec` 复制列表/重置 selected/默认首选；fallback Result.key。WebHTV `VideoActivity.java:312–328`/`:348–364` 无 site opt-out，`Site.java` 不存 flag，`PlaySpec.java:74–82,168–170` 直接别名列表。已授权的独立 `C-TV-DANMAKU-CONTRACTS` 子任务窄接入，不迁 VOD architecture。 |
| `2ae956ad57b8f60246192e64e2e2af9b0d389b48` | Danmaku dialog 允许直接 content URI；本地之前将 URI 转 `_data` path，需保持 URI 和 display name。 |
| `773cae11bf3b89ef26f7353ce8a534c775984df2` | 建立 ExternalFont/selector helper；仅导入/枚举能力，拒绝 libass stack。 |
| `0addfec68454b588c5c77cfbdaaf230714cbece8` | Danmaku font 设置及 Typeface 配置缺失；适配到现有 config builder。 |
| `970862c65bfe3eda1179759cfa7bc65aa584772a` | SiteApi/Spider Net/Local/proxy/runtime设施；实际 diff 无danmaku subscription，排除整套 runtime迁移。 |
| `e635d7dcca67e5633bebda5f23528d98ac9ddea9` | 新内容浏览/过滤/跟随/跳播、待用URI owner恢复、字体目录；共享内容快照和 dialog窄适配。 |
| `1ea131305b89bccfb3e5fd6c9068ccb7d05cbfe1` | SAF font 权限与 API 可见性；只纳字体导入权限，按 owner gating 应用。 |
| `0591d49a818409979314eec97732645a62ce9ad2` | 缺失 spider live callback 的起源：SiteApi、Spider、JS/Python subscription 与富内容数据。 |
| `25b716b6746e2699a7b263c16d3e568791fc4057` | Spider URL helper 由旧名改为 `danmakuUrl`，JS host emitter、Python start 同步；runtime兼容桥接。 |
| `279a74d0178f0c7aec5f1198f18c97b505e28041` | QuickJS stop bounded timeout/context companion；只按本地 bridge 能力适配。 |
| `4006adf0d8011c6a8e97af5b393f90f6dee782ae` | 删除可选 runtime/destroy 安全检查；不照搬删除防御代码。 |
| `0db8689c72c683b225d3f421f1f0cc1470076750` | 播放器实例临时偏移/新媒体复位缺失；不改 speed 语义。 |
| `84e3b5e37edeb79ead3b0c3d0c630e686a3753ba` | Python cleanup failure propagation 整理，不是新订阅能力；本地 exception containment 保持。 |
| `414421884cd28788762d0dc836fe9c31ac7a4ebc` | Subscription close/destroy分离、单次close/closed guard；按本地 QuickJS `destroy()` 适配。 |
| `827ea4d3b1259b8bd0476693eead4449b179953a` | 兼容旧 Spider `init(Context)`，不改变订阅能力。 |
| `10a1412e7c75e05aa64b60c41aa72d3f7501753b` | 异步自动 Danmaku 当前结果门已由本地 C-TV-ASYNC-RESULT-OWNERSHIP 适配，重复检查保留。 |
| `b8beb5debf3def30b4ea70fc10a2be59b6e24078` | shared `PlaybackActivity` callback 换 native-owner guard；本地强 owner/focus gates 保留。 |
| `1bd36bfb908885a1ce49f3c909d2f735e2e08d46` | Timeshift replay 时抑制 present-time Spider live；WebHTV无Timeshift模块，不仅此 gate引入。 |
| `3eff491663ab0ce900556f43a94ece93bf226ed1` | Font selector follow-up；仅适配字号选择器所需行为。 |
| `e526791866cf143862a74a3de600a18fe90cca40` | shared PlaybackContentDialog side-sheet sizing；本地 dialog 自适配，不迁 PlaybackDialog。 |
| `634ddc0684105bc85dc185fbb385a23ea1aa2bd5` | scoped HTTP isolation 已实现；source owner/rebind 与手动选择胜迟到自动结果需要本地守卫。 |
| `a88f971c03ad566e96fbd6b9d1688a2d84a95e95` | Content row gravity presentation companion，可按本地 row layout适配。 |
| `1fcb978dcfd26e0798d792b38939ab566bae18e8` | 原有TV Danmaku设置行/focus调整，无新功能。 |
| `55d0083a3e3a31b5a627533c092b59878e41edf9` | Danmaku source current transition通知；fontconfig为native字幕辅助，不是Danmaku依赖。 |
| `33737354570bb180527fea978107f0189a0a6ccf` | 站点 API 文档；不证明存在 send-to-provider REST API。 |
| `3afb0918d7e5b1978ebf9e38dea30e19fdfaa15c` | Content/setting sheet sizing hooks，本地UI适配。 |

Shared-hook residual（2026-12-13 run3关闭）：此前28个missing blob已全部经批准的targeted lazy fetch水化并核对，26项无新弹幕不变量、2项当前等价覆盖，0 inaccessible。Lead已读取实际限定hunk日志并确认28个完整ID及冻结head不变；不再有该范围的未读共享hook对象。该结论只关闭源清单证据，不代替本地行为/测试验收。

### Checkpoint 1 — historical compile gate (2026-12-13 02:40 CST; superseded below)

- Branch/baseline: `upstream/c-tv-danmaku-complete-20261213` / `3c3f22a6474519135a31b52c4938bda94d123986`; root guard仍保护初始 `app/.cxx/` 35路径，无 push。
- Media3: `DanmakuController.getItems()` source patch replays from pin `13be3b9f229b5573a5e8a9bc19fc10fbfcd38e8f`; only `DanmakuController.class` changed. AAR SHA256 `86ea836add7d093aa4d12f54ffbf09ec57df8fc5c808210a6080802947fb5b7e`; sources SHA256 `17a1fdaa50f9205e1285c08e328ee40974fabd5e43d421201f9aecd108797a66`; patch SHA256 `bee18a1557a67d342a9af9873ef8f317b4201727801127995fcef7dff7186798`. 44 other AAR/native artifacts unchanged per `/tmp/C-TV-DANMAKU-COMPLETE-danmaku-core-artifact-entry-hashes.json`.
- At this checkpoint: core snapshot RED correctly failed when accessor absent; App javac first exposed UI symbol/import errors and zero JUnit tests executed. The then-pending App build/dual-flavor gates were later resolved in final verification below.
- At this checkpoint: media reset/preload handoff and SPIDER source ownership were unimplemented; core run3 later completed and passed isolated behavioral tests; final dual-flavor shared gates are below.
- At this checkpoint: Site/PlaySpec/UI work remained pending. Contract rework and search/picker/content owner gates were later addressed and validated below. No Android device was attached during final verification; no physical-device claim is made.
- Next: fix DanmakuFontSelector local `Task.execute` calls, allow core to run Manager red/green sequentially, then Runtime and UI run locked tests after core releases lock.

### Additional source-contract unit — same C-TV-DANMAKU-SETTINGS task

Run 2 source audit found two concrete missing behaviors in `f803adce0bfffebd05a2115a126aa3334ae99a11`; current baseline evidence: `app/src/main/java/com/fongmi/android/tv/player/engine/PlaySpec.java:74–82,168–170` keeps/returns the same list; `app/src/main/java/com/fongmi/android/tv/api/DanmakuApi.java:43–45` auto-search gate lacks per-site opt-out; `app/src/{leanback,mobile}/java/com/fongmi/android/tv/ui/activity/VideoActivity.java` automatic results call that gate with `result.getDanmaku()`. The user already authorized all Danmaku integration; no additional product decision is needed.

- Goal: preserve source-list selection ownership (copy, reset stale selected flags, default first item, internal mutability only) and honor site JSON `danmaku:0` before automatic search; explicit user-triggered manual search remains possible. Keep the existing `canAutoSearch(List<Danmaku>)` signature as a compatibility delegator if code/tests consume it.
- Boundary owner: new `danmaku-contracts` subagent exclusively edits `app/src/main/java/com/fongmi/android/tv/bean/Site.java`, `app/src/main/java/com/fongmi/android/tv/player/engine/PlaySpec.java`, `app/src/main/java/com/fongmi/android/tv/api/DanmakuApi.java`, and the per-flavor `VideoActivity.java` auto-search gate call only, plus new focused tests. It does not edit PlayerManager, UI dialogs, spider bridges, or current task document.
- Acceptance: Site missing/null flag defaults to enabled; exact integer zero disables automatic lookup; other/absent site keys preserve current default. `PlaySpec` structure mutation (select/add/toggle) cannot mutate caller-owned source list; incoming item selection flags reset before default selection; its public source list cannot be structurally mutated externally; VOD result key remains the lookup key. Test both Mobile and Leanback automatic-search callsites and preserve explicit search.
- Rollback: revert only the Site policy/API/VOD callsite/tests commit; this restores current defaults. No Room schema or Native/binary changes; the JSON field is an ignored/transient source config field. Next: dispatch this isolated contract unit while core/UI/runtime finish their non-overlapping code.

### Lead review / routed defects (2026-12-13; routed findings resolved/verified in final section below)

- Media3独立验收：Lead从本地基线 Git object 与当前ZIP逐项比较，只有 `DanmakuController.class` 及同名Java source变化；AAR其余4 entries、44其他class保持，12 checksum和module file size/hash及lock均一致；其他44 AAR/native制品与Git基线SHA256相同。该子门通过，不等于Manager/UI/运行时验收。
- F1 root red observation: actual Python app bridge initially invoked a Java Emitter object as a callable and failed with TypeError; fixed to use `.emit(serializedJSON)` and passed both eight Python tests and unrestricted Java app bridge tests.
- F2 root red observation: actual QuickJS VM initially observed a late-returned subscription handle wasn't closed after destroy; fix serializes start/stop/release on bounded worker, cancels pending futures, fences callbacks, then releases native objects on that owner executor. Node 6/6 and unrestricted Java tests passed.
- Interface ruling：对外 offset listener 保持 `LongConsumer`（任务已冻结），早期审阅建议的 Runnable 不作为接口变更；UI与core已确认，不改变消费者签名。
- UI compiler issue：`DanmakuFontSelector.java`所用本地线程工具为 `com.fongmi.android.tv.utils.Task.execute`，不是 catvod Task 或 App.execute；UI run3已确认修正。Core run3现在可进入behavior RED/GREEN；无为TDD人为去掉既定接口的进一步操作。
- At this checkpoint these review tasks remained open. All routed fixes and root-level verification are closed in the final section below.

### Checkpoint 2 — historical behavior RED and UI review routing (superseded below)

- At this checkpoint only: core behavioral RED used an isolated source include and 13 tests/7 expected failures; it was followed by a 14-test isolated GREEN. Final Mobile/Leanback no-init acceptance remains controlling.
- At this checkpoint only: contract-only source-isolated tests and flavor main compiles passed; a later no-init full target run supersedes that partial acceptance.
- At this checkpoint only: F3 required capture of original playback identity for picker URI and rejection on mismatched restored/rebound manager; fixed and covered by the final no-init lifecycle suite.
- At this checkpoint only: F4 required current native player command/seekable checks before seeking; fixed with command-unavailable/unseekable and accepted-seek tests in the final no-init suite.
- 制品附加ABI检查（Lead通过）：新旧DanmakuController的现有方法签名保持；11个synthetic access$桥bytecode语义逐项相同，新增API只有getItems；不因只换outer class破坏原有nested class。
- At this checkpoint final acceptance was still pending; final no-init target suites, visual captures, and R8 fallback closures are recorded below.

- F1/F2 Lead复验（相关源码修复后）：实际`app.py`函数对non-callable JavaShapedEmitter调用`.emit(String)`，富内容/状态JSON正常，stop两次仅调用一次plugin stop，stop后旧callback不发布；退出0。实际`spider.js` VM流程`start(pending)→destroy→late emit→resolve(handle)→stop`只close一次、emitted=0；退出0。两项发现已修复且独立验证通过，不将App编译/设备验收附带宣称通过。
- R8 (task-scoped Lead fallback) was used because core/UI/runtime briefs reached run3 without full acceptance and contracts run1 was rejected by review. Lead resolved all reported Critical/Important findings and ran the final unrestricted suite below; review verdicts after the fallback are recorded separately.
- UI fallback result: imports target app-private `files/fonts`; legacy TV/MPV roots remain read-only; SFNT content digest invalidates same-size/same-time replacements; resolved Typeface loads off-main with revision-safe callbacks; import cancellation closes source streams/fences stale listeners; content sheets have no-arg constructors and rebind only to matching owner; search retires old requests on owner changes/blank queries and saves editable keyword+episode. Exact final tests/After evidence follows.
- Runtime fallback result: Chaquopy tracks/idempotently stops active and late subscription handles; QuickJS uses serialized timed shutdown with pending callback fencing and no cross-thread JS object release; Spider ingress expires stale queued items, coalesces batches, and never calls Manager listeners under its state lock; strict `encodedPath` and URL-helper null/malformed input are tested. Existing WebSocket pipeline implementation files remain unchanged.

### Shared-hook residual final disposition (run3/3)

源证据：`/tmp/C-TV-DANMAKU-COMPLETE-hook-residual-review.md`，535行actual scoped diff；Lead核对28个`##` commit条目，无fatal/inaccessible，upstream仍为冻结head。`6633b202...`仅改PlayerView局部变量/输出接线，Danmaku bind/config/source顺序保持；`61cfb1fe...`为内容UI的本地化/样式伴随；`d2b16381...`远端弹幕入口由本地`Action→RefreshEvent→双端VideoActivity.reloadDanmaku`等价实现，不搬Remote service架构。

| 完整上游commit | 最终处置 |
|---|---|
| `394ffb518e6a8eae476403bac622acdf0c1deae9` | 无新的弹幕不变量（实际限定hunk已读） |
| `2d33aeed6871de3ce7414180b6c65351dcfe2938` | 无新的弹幕不变量（实际限定hunk已读） |
| `a2703ee4aa621d885691453ce9d428e092b0befb` | 无新的弹幕不变量（实际限定hunk已读） |
| `76d3a31a53e9eb05849f9a7af0da5a9c05b92d95` | 无新的弹幕不变量（实际限定hunk已读） |
| `6633b202b711117b006e6a216771320c08be319e` | 无新的弹幕不变量（实际限定hunk已读） |
| `7fcb63c9777e0901f3cc0a8ce897fa05ab9a8fda` | 无新的弹幕不变量（实际限定hunk已读） |
| `83b672761bde24eb53f10970346e05cc4a6f9291` | 无新的弹幕不变量（实际限定hunk已读） |
| `862cf0e7a6df0b5848775b20058d2a5ec919ee4e` | 无新的弹幕不变量（实际限定hunk已读） |
| `4bbdbce114e41dc5c2da748d24c19ad1a19cebca` | 无新的弹幕不变量（实际限定hunk已读） |
| `2d0cfc700fe2867c10ea188a4a36e62b9f9406ca` | 无新的弹幕不变量（实际限定hunk已读） |
| `9aad1f0adb63684588dd5bb558fbb65ecec50b8e` | 无新的弹幕不变量（实际限定hunk已读） |
| `1bc824711990dfbb0293a482a41ebb16020b1037` | 无新的弹幕不变量（实际限定hunk已读） |
| `0c18cf7dfbe642c9513ca4273e1408e30a8a0dad` | 无新的弹幕不变量（实际限定hunk已读） |
| `1687c8c25df92a3c0dc8c1084528ba73519d2975` | 无新的弹幕不变量（实际限定hunk已读） |
| `346f59e4823108050019bf6b6ac85dda3f109e51` | 无新的弹幕不变量（实际限定hunk已读） |
| `26eb236b64b4d48b7d49a9d4e535618b33ade1dc` | 无新的弹幕不变量（实际限定hunk已读） |
| `b8f90321be2613cc867800a6430b664983f2716d` | 无新的弹幕不变量（实际限定hunk已读） |
| `b4550c8fbed6fa37b1aec9b125a53bb8be37d559` | 无新的弹幕不变量（实际限定hunk已读） |
| `f405ed04c433439162542ac2242e3f759505c238` | 无新的弹幕不变量（实际限定hunk已读） |
| `e2e0ebab895fa16bbc111ab41b0cc23140e09b0e` | 无新的弹幕不变量（实际限定hunk已读） |
| `c344c8ae1561e489e337a4fe905bdfdd58d72b54` | 无新的弹幕不变量（实际限定hunk已读） |
| `fb88e10e7e600c4e1942a33fd02289bcceaebacd` | 无新的弹幕不变量（实际限定hunk已读） |
| `edb5d7536312197d26be52b7e9ff7dc040bf0b4c` | 无新的弹幕不变量（实际限定hunk已读） |
| `38aa774fab1929b691139422628557160c66cd0c` | 无新的弹幕不变量（实际限定hunk已读） |
| `c709d526d3c815d499374e54219ecf5c92a685d1` | 无新的弹幕不变量（实际限定hunk已读） |
| `61cfb1fe25c75b7f4dca33cd005241e06e576102` | 当前等价覆盖（本地内容UI文案/远端弹幕事件通路） |
| `d2b1638186d19631b1501ec1837fea6b882ee6f9` | 当前等价覆盖（本地内容UI文案/远端弹幕事件通路） |
| `441109b9ae1b6bcd2ada1b4c54ded0c991a3e3fe` | 无新的弹幕不变量（实际限定hunk已读） |

### Final Lead Acceptance — 2026-12-13

- **Verdict: accepted for local integration.** User-authorized scope includes all reviewed FongMi/TV danmaku behavior at `fongmi@e31a664b0fe55dcce2a60de711247c4599d6168d`, adapted to existing WebHTV ownership rather than importing unrelated player/runtime architecture. The 243-commit related-path inventory and all28 remaining shared-hook candidates were examined; no inaccessible relevant source objects remain.
- **Final unrestricted verification:** `flock /tmp/webhtv-danmaku-gradle.lock bash gradlew :app:testMobileArm64_v8aDebugUnitTest --tests '*Danmaku*' --offline --console=plain --max-workers=2` and the corresponding `:app:testLeanbackArm64_v8aDebugUnitTest` task both completed `BUILD SUCCESSFUL`. No init script/test-source exclusion was used: all App test sources compiled. XML sums include class-name and method-name wildcard matches: **Mobile127 tests/22 classes**, **Leanback157 tests/24 classes**, failures/errors/skipped=0 for both. Final logs: `/tmp/C-TV-DANMAKU-verified-mobile.log`, `/tmp/C-TV-DANMAKU-verified-leanback.log`. Included are preserved `LiveDanmaku*` tests, Manager/controller/source/Site/API/font/UI tests, the two `VodEpisodeQueueExplicitTest` Danmaku methods, and Leanback's23 dynamic Mobile/TV playback ownership probes. Earlier narrow/multi-filter totals were superseded; repeating Gradle `--tests` options after multiple tasks had produced misleading partial counts, not final acceptance.
- **Supplemental bridge verification:** QuickJS Java module compile passed. Actual `quickjs/src/test/js/spider-danmaku.test.mjs`6/6; actual noncallable Java-shaped Python emitter `chaquo/src/test/python/test_spider_danmaku.py`8/8; additional Python late-stop fixture1/1. `SpiderDanmakuLifetimeTest`5/5 and session/URL tests pass in each final App wildcard run. Source evidence/logs are in the recorded module reports; no deployed crawler service or Android hardware claim is made.
- **Core provenance:** isolated module RED ran13 tests with7 expected Manager behavior failures, then GREEN14/14; final unrestricted suites supersede module-only evidence. Media3 changed only `DanmakuController.class` and matching Java source entry to add immutable loaded-items `getItems()`. Patch reproduces from pinned blob `13be3b9f229b5573a5e8a9bc19fc10fbfcd38e8f`; AAR SHA256 `86ea836add7d093aa4d12f54ffbf09ec57df8fc5c808210a6080802947fb5b7e`; sources SHA256 `17a1fdaa50f9205e1285c08e328ee40974fabd5e43d421201f9aecd108797a66`; patch SHA256 `bee18a1557a67d342a9af9873ef8f317b4201727801127995fcef7dff7186798`. Twelve checksum sidecars, module hashes/sizes and media-lock agree. Existing method signatures/11 synthetic accessor bytecodes retain semantics; all44 other baseline AAR/native assets are unchanged. No MPV/FFmpeg/JNI dependency or native package upgrade.
- **Visual evidence:** twelve final native-Robolectric renders at600x760dp, zh-rCN, night,420dpi: `app/build/reports/danmaku-ui/danmaku-{mobile,leanback}-zh-night-{appearance,timing,density,display,content,font}.png`. Original8 four-tab Before images: `/tmp/C-TV-DANMAKU-COMPLETE-before/`. Six unchanged timing/density/display pages are byte-identical to Before. Appearance/font pages show legible Material Chip labels and selected state; new content pages show title/count/filter/rows/highlight and the visible `跟随中` button, validated by glyph-pixel tests. Additive content/font panels have no earlier Before. These are software renders, not physical TV/phone/remote evidence.
- **Independent reviews:** contracts Run3 PASS/PASS; runtime Run3 PASS/APPROVED; UI Run3 PASS/PASS; final-delta follow-up Run2 PASS/APPROVED, each0 Critical/Important residual findings. Reports: `/tmp/C-TV-DANMAKU-COMPLETE-danmaku-{contracts,runtime,ui}-review-final2.md`, `/tmp/C-TV-DANMAKU-final-delta-review2.md`. Lead read final source deltas and ran the risk-relevant test layer independently. The two last Important gaps—post-show episode DPAD listener overwrite and late Host binding in restored settings—were fixed and covered by attached-fragment tests, then the full wildcard suite reran.
- **Noticed risks routed and resolved before acceptance:** source-list item aliasing/preload mutation, null/empty/duplicate selection, missing SiteApi Result.key bypassing site opt-out; stale media picker/search callbacks and callback-before-selection ordering; unsupported native seek; non-restorable new sheets and late Host rebind; external/private font ownership, off-main digest/Typeface loading, same-stat font replacement, import cancellation, and stale DEFAULT delivery; Python emitter shape/destroy/late handles; JS late handles/pending futures/dropped executor callbacks/self-deadlock/native release; Spider TTL/under-lock listeners/ambiguous encoded paths/null IDs. Final tests and independent rereviews cover these. Named Minor notes were resolved with pending-origin cleanup, correct IME handling/IDs, duplicate import/assertion removal and a fresh active-session state-message bound test. The preserved baseline mobile white search surface was verified not a regression.
- **Known evidence limits:** no Android device attached; physical remote/touch feel, full live crawler-site interoperability and real bottom-fixed/gradient appearance remain unmeasured. No throughput/FPS/player capability improvement is claimed. A non-cooperative native/plugin call cannot be force-killed safely; callback ownership is invalidated immediately and late returned handles are closed exactly once. Existing playback/ASS/WS behavior remains an acceptance contract.
- **Integration and rollback:** atomic verified topic commit/tag under guard `C-TV-DANMAKU-COMPLETE`, then genuine `--no-ff` two-parent merge into `Silent1566`. Its first parent must be unchanged local baseline `3c3f22a6474519135a31b52c4938bda94d123986`, second parent the verified topic commit; unrelated upstream ancestry is not marked merged. Final durable merge alias will be `recovery/C-TV-DANMAKU-COMPLETE-MERGE/20261213-verified`; revert the unit with `git revert -m 1 recovery/C-TV-DANMAKU-COMPLETE-MERGE/20261213-verified`. Initial35 `app/.cxx/` paths remain protected; no remote push authorized or performed.
- **Next action:** close/tag the verified topic guard, create and tag the local two-parent merge, then deliver immutable commit/tag IDs. No further build/research is needed unless closure itself reports a direct safety error.

## Local merge closure / latest recovery anchor — 2026-12-13

- Verified topic commit: `af30e0c28dda553f8b818aa02650368942698dde` on `upstream/c-tv-danmaku-complete-20261213`; annotated source recovery tag `recovery/C-TV-DANMAKU-COMPLETE/20261213092111-af30e0c28dda`.
- Target: `Silent1566`; this record is included in the genuine `--no-ff` merge. First parent `3c3f22a6474519135a31b52c4938bda94d123986`, second parent `af30e0c28dda553f8b818aa02650368942698dde`. Before this documentation closure, the indexed merge tree exactly matched the verified topic tree; only this record changes afterward, not production/tests/artifacts.
- Durable merged recovery alias: `recovery/C-TV-DANMAKU-COMPLETE-MERGE/20261213-verified` (created immediately after the merge commit's guard-generated annotated recovery tag). Resolve the immutable merge ID with `git rev-parse recovery/C-TV-DANMAKU-COMPLETE-MERGE/20261213-verified^{commit}`. No extra documentation-only follow-up commit is required.
- Acceptance: Mobile127/Leanback157 wildcard tests, all0 failures/errors/skips; both Java variants; twelve same-scenario Robolectric captures; JS6/Python8+1; final independent reviews PASS, no Critical/Important unresolved. Original35 `app/.cxx/` dirty files remain protected. No remote push, no FongMi whole-history merge, no unrelated native upgrade.
- Merge rollback: `git revert -m 1 recovery/C-TV-DANMAKU-COMPLETE-MERGE/20261213-verified`. The source recovery tag remains available independently.
- Remaining limitation: no Android hardware/live crawler-site validation. All previously identified code defects were fixed and reverified; this is not a device-certification claim.
- Next action: none after local merge/tag completion; deliver the merge/source IDs, tags, and evidence limits.
