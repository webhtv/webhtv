# C-TV-DANMAKU-SETTINGS — 上游弹幕设置恢复与手动搜索请求隔离

## Recovery anchor

- 目标：把 WebHTV 为“简化设置”而删除、但上游仍存在的弹幕能力补回，并按上游修正手动弹幕搜索的请求隔离/错误语义；不整仓合并、不升级播放器依赖、不改锁与native。
- 基线：`bfd579c5e1efebd3ec9020c8bdfff773ec6fe9ba`（branch `Silent1566`）；实施提交 `078515232fc296a86f2711b4db396c08a00794b4`；恢复标签 `recovery/c-danmaku-upstream-sync/20261213002108-078515232fc2`。
- 上游对照冻结：`https://github.com/FongMi/TV`，`fongmi@e31a664b0fe55dcce2a60de711247c4599d6168d`，访问日期 2026-12-12。
- 当前状态：代码+测试已原子提交并打本地标签，双端定向测试与编译通过；本文件为提交后的唯一记录补充（守卫 scope 不含 docs，故单独一次文档提交）。
- 回滚：`git revert 078515232fc296a86f2711b4db396c08a00794b4`，同时撤销 `SliderUtil`、双端 density/display 布局与四页面板；不影响 `app/.cxx/` 等受保护脏路径。
- 下一步 / Next action：设备侧确认底部固定弹幕与四页焦点手感；`0db8689c72` 临时偏移语义需产品决策后再评估；外部弹幕字体沿 E4-LIBASS 增补。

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
