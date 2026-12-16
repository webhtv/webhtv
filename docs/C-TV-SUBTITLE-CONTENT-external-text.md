# C-TV-SUBTITLE-CONTENT 外挂文本字幕内容浏览

## Recovery anchor

- 用户选择按阶段 1 → 阶段 2 顺序实施。阶段一在 `Silent1566@f16b0dc4ca58978f971cfa45bb4c96585bc66dfd` 上启动同名 upstream 守卫，初始工作树干净。2026-12-15，JDK 21，Gradle 9.5.1。
- 范围：仅 App。先确认 Exo 主副轨，再接 MPV，双端共用内容层。在选轨页独立进入，不修改弹幕页。明确排除内嵌整轨、OCR、音频翻译及依赖升级。
- 当前：双端离线验收完成；下一步：按用户选定的顺序开展文字翻译。

## 决策与来源（2026-12-15）

能否用现有依赖读出当前外挂的完整时间轴？保持现状只能在线搜文件，不能在台词中定位。照搬上游需要本地 17 个 AAR 中没有的 SubtitleContent、SubtitleOffsets、SubtitleSelectionState 和两个引擎 loader。选用已有解析器、按播放实例和轨道身份校验的 App 级快照；内嵌轨不以相似标题或当前一帧冒充全轨。

| 来源 | 依据及处置 |
| --- | --- |
| [FongMi/TV](https://github.com/FongMi/TV/commit/e635d7dcca67e5633bebda5f23528d98ac9ddea9) `e635d7dcca67e5633bebda5f23528d98ac9ddea9` | A，#61 旧 `6a5d4b2e6176df819e8fa9b03b81d9ea23daa75f` 对应。只取 PlaybackContent.merge 按毫秒合排、筛选、跟随和跳转语义，不移植控制器。 |
| [行对齐](https://github.com/FongMi/TV/commit/a88f971c03ad566e96fbd6b9d1688a2d84a95e95) `a88f971c03ad566e96fbd6b9d1688a2d84a95e95` | A，时间与字幕垂直居中；保留本地深色面板和焦点。 |
| `FongMi/TV@ebb3b5b01325cd16da93e07646368e6df3a055c9` PlaybackContentPanel:234,340,482、SubtitleFileContent:19 | A，最终树复核；不移植弹窗底座或依赖。非全量波次更新。 |
| [Media3 SubtitleParser](https://github.com/androidx/media/blob/release/libraries/extractor/src/main/java/androidx/media3/extractor/text/SubtitleParser.java#L118) + 本地 javap | A，解析器有状态，每次载入单独创建，allCues 后按时序排序。锁 `e3e922d5c01bc0b564849940fe589daf37360d15`，extractor AAR SHA256 `c1eb0ab5118469c128d153665839fd4ecd3be1c22558e741d1670e1bb2ca2725`。 |
| [mpv v0.40.0](https://github.com/mpv-player/mpv/blob/v0.40.0/DOCS/man/input.rst#L3063) + 本地 MpvPlayer:3923,5922 | A，sub-text 只是即时对白，整轨必须追溯 external-filename 与实际 ID。 |
| ExoUtil:1082、AssInput:18、ExternalSubtitleInputTest:108、DanmakuContentPanel:240、[历史加载问题](C-TV-DANMAKU-CONTENT-UI.md) | A，保留 ASS 数字 ID 和非 ASS 空 ID，不因防御拷贝反复丢弃同一结果；已有搜索与动态热挂见 [搜索记录](C-TV-SUBTITLE-SEARCH-online-subtitle-search.md)。 |

无二进制、许可或算法性能变更，不主张播放性能提升；独立论文或性能基准不适用。未发现需要照搬的 PR 或回退；实际发布依据为上述源码与本地回归。

## 实施与验收

1. `player/subtitle`：独立、可取消、有界后台读取和解析 SRT、WebVTT、ASS/SSA、TTML，拒绝未知和损坏输入。按起止时间处理重叠、空档与偏移。
2. `PlayerManager` 与 `MpvPlayer`：主副轨来源跟随当前媒体，保留字幕热挂、选轨与原有 ASS 语义。换轨、换集、退出拒收旧结果。
3. `TrackDialog`、`SubtitleContent*`：双端复用弹幕阅读视觉，区分加载、无轨、不可用、失败和无匹配，支持筛选、恢复跟随和可寻址跳播。
4. 双端 ARM64 Debug 定向 JVM、UI 截图、仓库守卫与索引检查；失败或串轨不得发布。回滚用 `git revert` 撤销本守卫提交；若阶段二已落地，先按逆序撤销阶段二。

## Checkpoint 1：读取和选轨

- `SubtitleReader`、`SubtitleTimeline`、`SubtitleSelection`、`SubtitleSource` 和两个播放器接线已入工作树。SRT/ASS/VTT/TTML 使用原格式，文件限制 4 MiB、10 万行、2 万条；单独的网络读取不跟随重定向。避免业务日志带入正文和 URL，未改进程全局日志，Media3 自身解析畸形行时仍可能告警。
- 手机 ARM64 Debug 的八个测试类 48/48 通过，0 跳过，日志 `/tmp/subtitle-lead-mobile-core.log`；Leanback 分项 `/tmp/subtitle-parser-final.log`、`/tmp/subtitle-track.log` 构建成功。此处不代替最终 UI 验收。

## Checkpoint 2：浏览与跳播验收

- 选轨页增加独立入口。横屏/电视侧栏和手机底栏支持主副合排、筛选、定位和跟随；点击校验当前字幕快照、偏移、时长和可寻址状态。
- 两端渲染对照发现第二字幕文字未显示，像素断言复现。将 singleLine 改成 maxLines=1，文字及焦点断言、对照截图均通过。截图在 `app/build/reports/subtitle-ui/`。
- `app/build/reports/subtitle-browser-verified.log`：Leanback / Mobile ARM64 Debug 各 20 类 116 项，零失败、错误、跳过；包含 *Subtitle*Test、PlayerSetSubContractTest、DanmakuContentTest、PlaybackLifecycleOwnershipTest。仓库不变量通过、治理测试 30/30。未验证真实设备、真实远端字幕或播放器性能。
