# C-TV-SUBTITLE-SEARCH — 上游在线字幕搜索、服务管理与 VTT 上传接入

## Recovery anchor

- 目标与验收标准：在 `Silent1566` 上完整合入 FongMi/TV 在线字幕搜索与管理模块（9 个字幕来源、服务配置与 VOD 配置继承、双端播放内搜索与来源筛选弹窗、安全有界下载与防 Zip-Slip/Zip-Bomb 解压及在用文件保护、双端播放设置入口、应用外挂字幕时保持点播播放进度/暂停/倍速/副字幕、以及本地 HTTP VTT 字幕上传支持）；不修改 Media3/MPV/FFmpeg 依赖、锁文件或原生二进制，不破坏既有 E4-LIBASS、双字幕、同名本地字幕发现和弹幕功能。
- 基线：`Silent1566@72cdffe646537cb136695c3e4f02ae7135236d86`；保护既有脏路径 `app/.cxx/`（35 项）。
- 上游对照冻结：`https://github.com/FongMi/TV`，`fongmi@e31a664b0fe55dcce2a60de711247c4599d6168d`（2026-12-10，v5.9.3），访问日期 2026-12-13。
- 守卫会话：`C-TV-SUBTITLE-SEARCH`（mode=`upstream`）。
- 当前阶段：代码实施、独立复审整改、双端编译、11 类 62/62 定向单测及双端中文夜间渲染图验收已完成，准备原子提交与本地恢复标签闭环。
- 回滚锚点：`72cdffe646537cb136695c3e4f02ae7135236d86`（完成后由本次原子提交及 `recovery/C-TV-SUBTITLE-SEARCH/<timestamp>` 恢复标签提供一键回滚）。
- 下一步：待用户需要时推进下一功能模块（建议点播目录/显式选集/首页刷新或播放服务生命周期）。

## 上游来源提交台账（完整 40 位 ID）

| 上游完整 commit ID | 作用与采纳范围 |
| --- | --- |
| `e526791866cf143862a74a3de600a18fe90cca40` | Add subtitle search and playback translation — 提取全部在线字幕搜索、服务配置、下载解压与 UI 链；字幕翻译与 Media3 引擎扩展另排后续阶段 |
| `42be9bf81c3159edd1eb2a23583271ca76a949c0` | Configure subtitle and translation services from VOD — 采纳 `Service` 模型与 `VodConfig` 的 `service.subtitle` 配置继承解析；剥离本期未消费的 translation 公共模型 |
| `7f5845815203580ecbadb10c07daac0e3ab74d77` | Add Xunlei subtitle search — 完整采纳迅雷字幕源（支持剧集 `SxxExx` 拼接与 HTTPS 白名单校验） |
| `21bd62f3e5ed78c397656c81bbee1c4ba01f64c8` | Show configured subtitle service tokens in settings — 采纳继承 Token 回显且未编辑不覆盖继承值语义，并配合密码遮罩切换 |
| `45c05443920c3056d49aabd4f0294dc6a0906b7a` | Sort subtitle services by language and token requirement — 完整采纳中文名优先、免 Token 优先、本地化排序 |
| `02cd16174e24afba781a7fa63226428e32e34146` | Improve ASSRT subtitle connection fallback — 完整采纳 ASSRT 主/备 API、仅临时故障允许镜像回退（401/429 不盲回退）及下载兜底链 |
| `8ec75c1bbc23e7321603c06bf42181d030e34e1f` | Restore local subtitle discovery and VTT upload support — Exo 同名扫描已由 `ef052f6253` 合入；本次补齐 `Action.java` 对 `.vtt`/`.ttml`/`.dfxp` 与大小写后缀上传识别 |
| `94acc63a83ee836e219375ef392fadf004e08f11` | Support direct subtitle downloads — 与最终 `SubtitleArchive` 统一实现直下（SRT/ASS/VTT/TTML）与压缩包有界解压 |

## 最佳实践设计研究与方案对比

### 1. 证据来源与核验（2026-12-13）

- **A 级 — 上游精确源码**：逐行审阅 `/tmp/fongmi-tv-ref` 下 `SubtitleApi`、`SubtitleQuery`、`SubtitleRequest`、`SubtitleServiceSource`、`AssrtSource`、`AssrtMirrorSource`、`AssrtDownloadSource`、`AssrtResponse`、`AssrtListAdapter`、`SubtitleArchive`、`SubtitleFile`、`SubtitleServiceSetting`、`Service`、`SubtitleSearchDialog`、`SubtitleServiceDialog`、`SubtitleServicesDialog`、`SubtitleSourcesDialog`、`SubtitleAdapter`、`SubtitleServicesActivity`、`SubtitleServicesFragment` 与 `catvod/utils/Archive`。
- **A 级 — 本地源码审计**：核实 `TrackDialog.java`、`PlayerManager.java`、`PlaySpec.java`、`Sub.java`、`ExoUtil.java`、`MpvPlayerEngine.java`、`Config.java`、`VodConfig.java`、`Backup.java`、`Action.java`、`Download.java`、`catvod/utils/Path.java`、`SettingPlayerActivity.java`、`SettingPlayerFragment.java` 与 `mobile/HomeActivity.java`。
- **A 级 — 官方接口与安全规范**：
  - Android 官方 Zip Path Traversal 指南（`https://developer.android.com/privacy-and-security/risks/zip-path-traversal`，访问 2026-12-13）：ZIP 解压必须对每个 entry 校验 `canonicalPath.startsWith(targetDir.getCanonicalPath() + File.separator)`，防范 `../` 路径穿越。
  - OpenSubtitles REST API v1 官方说明（`https://blog.opensubtitles.com/opensubtitles/how-to-build-a-movie-subtitle-finder-cli-with-python-and-the-opensubtitles-api`，访问 2026-12-13）：所有请求需带 `Api-Key` 与应用标识 `User-Agent`，下载需 `POST /download` 传 `file_id` 换取临时 HTTPS 链接。
  - SubDL 官方 API 文档（`https://subdl.com/api-doc`，访问 2026-12-13）：查询支持 `api_key`、`film_name`、`season_number`、`episode_number`，响应 `url` 拼接至 `https://dl.subdl.com/` 下载 ZIP。
- **B 级 — 维护者讨论与成熟项目对照**：
  - IINA Issue #4671（`https://github.com/iina/iina/issues/4671`，访问 2026-12-13）：ASSRT 存在并发与限流限制；因此严格保留 401/429 不自动镜像重试策略，且仅按用户选中项触发单次下载。
  - Jellyfin Android TV `ExternalPlayerActivity.kt`（`bfd26387ba48ff26704d77abb4c3bcb130585f5d`，访问 2026-12-13）：对照外挂字幕格式推断与默认/显式选中标记语义。
- **不适用项说明**：性能论文/benchmark 不适用——本次为纯应用层网络检索与归档功能接入，无自研渲染/解码算法或吞吐承诺；不涉及原生库/ABI/许可证变更。

### 2. 方案对比与 WebHTV 适配决策

| 维度 | 不改（维持现状） | 照搬上游原样 | WebHTV 窄适配（采纳） |
| --- | --- | --- | --- |
| 下载、解压与缓存治理 | 无在线搜索 | 替换 43KB `catvod/net/Download` 并经 `Path.create`（本地会触发 `chmod 777`），缓存无上限 | 保留本地 `utils/Download.java` 不动；在 `SubtitleArchive` 内实现有界流式下载（32 MiB 上限、原子临时文件、取消清理、自定义 `Call.Factory`）、基于 `java.nio.file.Files` 的安全 ZIP 解压（256 条目 / 128 MiB / canonical path 防 Zip-Slip / SHA-256 缓存），仅在内置 `subtitle/` 缓存根内执行 128 MiB / 256 条目软上限 LRU 淘汰，并提供 `retain(File)` / `release(File)` 引用计数保护在用字幕及其解压目录 |
| 字幕应用与播放状态保持 | 仅本地选文件，重载丢失进度与倍速 | 依赖上游重构后的 `engine.addSubtitle` 与 `PlaybackDialog` / `SideSheetDialog` 体系 | 复用本地 `PlayerManager.setSub(sub)` 与 `ExoUtil.buildSubtitleConfigs`；拒绝空/无源/已停止/已释放播放器；`SubtitleSearchItem.toSub()` 显式设 `C.SELECTION_FLAG_FORCED` 确保 Exo/MPV 自动选中；重载保留点播进度、暂停状态、用户倍速与副字幕且跳过重复加载弹幕；播放切集/停止/释放时成对 `release` 缓存引用 |
| 请求所有权与即时取消 | 无 | 依赖上游 `PlaybackDialog.observe` 与 `VodPlaybackMedia` | 结合 `playbackTraceId` 与预加载切集代次监听，切集、换源、关闭或销毁弹窗立即取消在途请求并解除监听，拒收迟到结果 |
| 配置继承、备份归属与凭据安全 | 无 `service` 解析 | 引入未消费的 translation 公共模型，新偏好未在本地 `Backup` 归类 | `Config` 增加 `@Ignore private transient Service service`（零 Room 迁移）；`Service` 仅保留 `subtitle` 模型且忽略未知字段；`VodConfig.clear()` 同步清除上站继承；`Backup.isAppPref` 将 `subtitle_service_*` 与 `subtitle_search_token` 归入 `settings`（普通备份与 WebDAV 一致）；SubSource 禁重定向、ASSRT 域白名单/魔数校验/401&429 禁回退、`textPassword` 遮罩与未编辑不覆盖继承值 |
| 双端设置与 UI | 无字幕服务管理页 | 依赖上游整套 `TranslationServiceAdapter` 样式重构 | TV 端 `SubtitleServicesActivity` + `SettingPlayerActivity`（D-pad 初始焦点 + 扫码 `ServerEvent.Type.SETTING` 远程输入及活跃窗口守卫）；Mobile 端 `SubtitleServicesFragment`（`HomeActivity` case 5 返回 `SettingPlayerFragment`）+ `SettingPlayerFragment`；`TrackDialog` 增加搜索入口 |

## 独立复审与整改记录

- 首轮独立复审（`sub-independent`）发现 2 项真实问题并已全部闭环：
  1. **中 — `subtitle/` 缓存无上限且自定义输出同级文件安全边界**：在 `SubtitleArchive` 补齐仅限定于内置 `Path.cache("subtitle/")` 的 128 MiB / 256 条目软上限 LRU 淘汰（不触碰自定义下载/解压同级文件），新增 `retain(File)` / `release(File)` 引用计数并在 `PlayerManager` 播放/切集/停止/释放时成对管理。
  2. **低 — 播放切换后在途搜索未即时取消与已释放态防护**：在 `PlayerManager` 增加播放代次监听与已释放守卫，`SubtitleSearchDialog` 绑定/关闭/取消/切集均即时调用 `api.cancel()` 并解除监听。
- 同步收尾项：`Service.java` 清理本期未消费的 `translation` 公共模型；`VodConfig.clear()` 清理继承服务；`Backup.isAppPref` 补齐 `subtitle_service_*` / `subtitle_search_token` 归属 `settings`；`AssrtMirrorSource` 采用纯 Java HTML 解析，零 Gradle 依赖变更。

## Checkpoint 1：2026-12-13 在线字幕搜索与服务管理验收完成

- **双端编译**：`:app:compileLeanbackArm64_v8aDebugJavaWithJavac` 与 `:app:compileMobileArm64_v8aDebugJavaWithJavac` 均 `BUILD SUCCESSFUL`。
- **双端 11 类定向单测（日志 `/tmp/c-tv-subtitle-search-final.log`）**：
  - `testLeanbackArm64_v8aDebugUnitTest`：**62 项全部通过（0 失败 / 0 错误 / 0 跳过）**。
  - `testMobileArm64_v8aDebugUnitTest`：**62 项全部通过（0 失败 / 0 错误 / 0 跳过）**。
  - 分项：`SubtitleProtocolTest`(3)、`SubtitleSearchApiTest`(4)、`SubtitleArchiveTest`(14)、`SubtitleUploadTest`(1)、`SubtitleServiceSettingTest`(6)、`PlayerSetSubContractTest`(3)、`SubtitleSearchDialogTest`(2)、`SubtitleUiTest`(5)、`ExternalSubtitleInputTest`(7)、`LocalSubtitleDiscoveryTest`(10)、`BackupPreferenceFilterTest`(7)。
- **视觉渲染复核**：导出并目视核验 `subtitle-search-leanback-zh-night.png`（1575×377）与 `subtitle-search-mobile-zh-night.png`（1575×352），片名/集数输入、搜索与筛选图标、来源前缀与结果行清晰无截断重叠。
- **已知未测边界**：未在真机/公网联机测试 9 个外部字幕站实时可用性、真实引擎上的双字幕同屏重载与真机 TV D-pad/扫码输入；不影响当前离线契约与单测结论。
- **保护与范围核验**：`task_guard.sh check` 通过，未触碰 `app/.cxx/`（35 项保护路径）、原生库或 Media3/MPV 锁文件。

## Checkpoint 2：2026-12-13 修复 MPV HLS/DASH 外挂字幕 `sub-add` 失败与持久关闭字幕覆盖

- **根因（5557 模拟器实机日志 `logSeq=3321..3363` 证实）**：
  1. `MpvPlayer.java:4575` 播放 HLS/DASH 时通过 `loadfile` 传入文件级选项 `demuxer=lavf,demuxer-lavf-format=hls`（或 `dash`），该选项在播放期间持续驻留于 `mpctx->opts`。随后 `event=file-loaded` 调用 `addSubtitleConfigurations()` 执行 `sub-add` 时，libmpv 仍按 `hls` 格式打开 `.srt`/`.ass` 字幕文件，导致 `[lavf] avformat_open_input() failed`、`sub-add` 返回 `errorCode=-12`、`track-list` 仅剩音视频轨（`sid=no`）。
  2. `MpvPlayer.addSubtitleConfigurations()` 原先一律使用 `"auto"` 且未传标题/语言、未在加载后刷新轨道，导致显式选择的外挂字幕不自动选中。
  3. 若当前影片在 Room `Track` 表曾保存 `关闭字幕`（`__disabled__`），`setSub()` 重载后 `onTracksChanged` 的 `restoreTrackSelection(Track.find(getKey()))` 会重新关闭字幕。
- **修复**：
  1. `MpvPlayer.addSubtitleConfigurations()` 执行 `sub-add` 前临时清空 `demuxer` 与 `demuxer-lavf-format` 并在 `finally` 恢复；对首个 `C.SELECTION_FLAG_FORCED` 字幕（即 `PlaySpec.setSub` 置顶的最新选择）使用 `"select"` 并透传 `label`/`language`，成功后置 `sub-visibility=true` 并刷新轨道，失败时记录 `SpiderDebug` 日志。
  2. `PlayerManager` 在 `setSub()` 触发的 `SubtitleReload` 期间标记 `skipPersistedTextTrackRestore`，跳过历史 `C.TRACK_TYPE_TEXT` 持久化记录（保留音视频轨恢复）。
- **验证**：双端定向单测通过（Leanback 15/15、Mobile 15/15，0 失败/0 错误/0 跳过：`MpvExternalSubtitleLoadTest` 2、`PlayerSetSubContractTest` 4、`MpvQueuedSubtitleTimingTest` 2、`ExternalSubtitleInputTest` 7），`mobileArm64_v8aDebug` APK（SHA-256 `ffb092195aa47a8bdd0c3b21aef772dc4b726a4a909b06c669f22596540ea80f`）已原位更新安装至 `192.168.50.3:5557` 并启动正常。
