# C-TV-SUBTITLE-SEARCH — 上游在线字幕搜索、服务管理与 VTT 上传接入

## Recovery anchor

- 目标与验收标准：在 `Silent1566` 上完整合入 FongMi/TV 在线字幕搜索与管理模块（9 个字幕来源、服务配置与 VOD 配置继承、双端播放内搜索与来源筛选弹窗、安全有界下载与防 Zip-Slip/Zip-Bomb 解压及在用文件保护、双端播放设置入口、应用外挂字幕时保持点播播放进度/暂停/倍速/副字幕、以及本地 HTTP VTT 字幕上传支持）；不修改 Media3/MPV/FFmpeg 依赖、锁文件或原生二进制，不破坏既有 E4-LIBASS、双字幕、同名本地字幕发现和弹幕功能。
- 基线：`Silent1566@72cdffe646537cb136695c3e4f02ae7135236d86`；保护既有脏路径 `app/.cxx/`（35 项）。
- 上游对照冻结：`https://github.com/FongMi/TV`，`fongmi@e31a664b0fe55dcce2a60de711247c4599d6168d`（2026-12-10，v5.9.3），访问日期 2026-12-13。
- 守卫会话：`C-TV-SUBTITLE-SEARCH`（mode=`upstream`）。
- 当前阶段：在线字幕搜索、服务管理、MPV 播放中零重载动态热挂/同源秒切/失败提示及 Exo 安全回退均已完成验收，详见 Checkpoint 4。
- 回滚基线：`2fb99bc472b52b4a3e519e62b449bacb363e55dd`；本次动态热挂提交及 `recovery/C-TV-SUBTITLE-DYNAMIC-ADD/<timestamp>` 恢复标签可单步回退。
- 下一步：在线字幕搜索与动态加载模块已闭环，后续按计划推进下一功能模块（点播目录、显式选集、相对封面与首页刷新）；Exo 免重载侧载待未来 Media3 升级阶段评估。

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

- 5557 的原始日志与分析
  1. 19:13 的 HLS 播放中，`subs=3` 后三次 `sub-add` 均返回 `-12`，伴随 `avformat_open_input() failed` 和 `Can not open external file`。刷新后仅音视频轨，`sid=no`。日志能确认加载失败，未单独证明强制 HLS 格式是唯一原因。
  2. 原有 `sub-add` 一律使用 `auto`，没有显式选中用户指定的字幕。`f7d00f29f00017e20fd712c963d93c4e5bb4aaa6` 调整了主流解封装参数处理及选轨。21:26 用同片原始 SRT 重放时已成功选中 `sid=1`。
  3. 当前影片没有保存的字幕轨道记录。对持久化关闭状态的过滤是预防措施。
- **修复**：
  1. `MpvPlayer.addSubtitleConfigurations()` 执行 `sub-add` 前临时清空 `demuxer` 与 `demuxer-lavf-format` 并在 `finally` 恢复；对首个 `C.SELECTION_FLAG_FORCED` 字幕（即 `PlaySpec.setSub` 置顶的最新选择）使用 `"select"` 并透传 `label`/`language`，成功后置 `sub-visibility=true` 并刷新轨道，失败时记录 `SpiderDebug` 日志。
  2. `PlayerManager` 在 `setSub()` 触发的 `SubtitleReload` 期间标记 `skipPersistedTextTrackRestore`，跳过历史 `C.TRACK_TYPE_TEXT` 持久化记录（保留音视频轨恢复）。
- **验证**：双端定向单测通过（Leanback 15/15、Mobile 15/15，0 失败/0 错误/0 跳过：`MpvExternalSubtitleLoadTest` 2、`PlayerSetSubContractTest` 4、`MpvQueuedSubtitleTimingTest` 2、`ExternalSubtitleInputTest` 7），`mobileArm64_v8aDebug` APK（SHA-256 `ffb092195aa47a8bdd0c3b21aef772dc4b726a4a909b06c669f22596540ea80f`）已原位更新安装至 `192.168.50.3:5557` 并启动正常。

## Checkpoint 3：2026-12-13 5557 上的 ASS 文件头与重复选轨验证

- 测试使用手机端《X战警2》的 MPV / HLS 线路。切换外挂调用 `PlayerManager.setSub()` 后仍通过 `setMediaItem()` 重载主视频，期间会重新缓冲。
- 原缓存的 SRT 可识别。两个 137042 字节的 ASS 内容相同，UTF-16LE 解码后均从 `ipt Info]` 开始。仅补回 10 字节的字节序标记和 `[Scr` 后，`ffprobe` 识别出 930 条 ASS 数据包。21:40 在同次播放中，对照副本、原文件和 SRT 的 `sub-add` 结果依次为 0、-12、0，`currentSub=1` 选中 ASS。临时副本已清理。截断发生在服务端还是传输环节尚无证据。
- 重选同一 URL 原来不会更新列表顺序。21:45 重新点 SRT 后仍选中 ASS。`PlaySpec.setSub` 现在先移除同 URL 的旧项，再把本次选择置顶。`SubtitleArchive` 仅在应用管理的直接下载 `.ass` 文件精确匹配上述 UTF-16LE 残缺开头和脚本声明时补头。校验 HTTP 原始长度，补入的字节也计入 32 MiB 限额。保留原缓存，重新下载时生效。
- 两个新增回归测试修复前均失败。修复后手机、电视 Arm64 Debug 各 8 类 47 项通过，无跳过、失败或错误。涵盖缓存、重选、MPV 加载及队列、原有外挂和同名文件、搜索归属与请求。
- 手机包 SHA-256 `c22c2fed64665d212cb6efc408788b224b5bf3a6f5ff94b300be41b8dbbf422e` 与 5557 安装文件相同。原位更新前后 UID 和首次安装时间相同。线上迅雷搜索后，22:18 选 SRT、22:32 选 ASS、22:39 重选同一 SRT 均成功。选轨页与 MPV 最终快照一致，暂停位置为 218463 ms，字幕列表只保留这两条。线上 ASS 是另一个文件，损坏样本通过上述对照与独立回归用例验证。未验证所有提供方、DASH 或字幕时间轴匹配。

## Checkpoint 4：2026-12-14 补齐播放中动态热挂字幕、同源复用秒切与失败明确提示

- **上下游与双引擎边界**：
  - 对照上游 `FongMi/TV@e31a664b0fe55dcce2a60de711247c4599d6168d` 的 `PlayerEngine.SubtitleAddition`（`SUBMITTED` / `MEDIA_ITEM_CONFIGURATION` / `REJECTED`）、`PlayerManager.setSub` 与 `PlaySpec.clearForcedSubtitles()`。
  - 核查本地锁定的 17 个 `third_party/maven/androidx/media3/*/*/*.aar`：均不含上游新版 `FongMi/media` 的 `addSideloadedSubtitle` / `getSideloadedSubtitleSupport` 接口。因此 `ExoPlayerEngine` 与 `IjkPlayerEngine` 沿用 `MEDIA_ITEM_CONFIGURATION` 安全回退（不改 Media3 制品，保留位置/暂停/倍速/副字幕恢复及 E4-LIBASS），`MpvPlayer` / `MpvPlayerEngine` 实现真正的零重载动态热挂。
- **实现要点**：
  1. `PlayerEngine` 新增 `SubtitleAddition`、`addSubtitle(Sub, Consumer<Boolean>)` 与 `cancelPendingSubtitleSelection()`；`PlaySpec.setSub()` 补齐 `clearForcedSubtitles()` 将旧强制字幕降级为 `C.SELECTION_FLAG_AUTOSELECT`。
  2. `MpvPlayer` 新增 `canAddSubtitle()`、`addSubtitle()` 与 `cancelPendingSubtitleSelection()`：播放中命中 `loadedExternalSubtitleIds` 或 `track-list` 中 `external-filename` 已加载的同源字幕时直接 `setMpvTrack` 秒切（零 `sub-add`、零重复轨、零重载）；新外挂字幕临时清空/恢复 `demuxer` 与 `demuxer-lavf-format` 后执行 `sub-add <path> select [title] [lang]`，并在 `refreshTracks()` 中持续从 `external-filename` 同步映射。实机日志捕捉到异步 `track-list` 到达前 `resolveAddedSubtitleTrackId` 可能回落到旧 `beforeIds` 的竞态，已修正为严格排除 `beforeIds` 并交由 `scheduleTrackRefresh("sub-add")` 收敛。
  3. `PlayerManager.setSub()` 接入 `SubtitleAddition` 分支与 `subtitleSelectionRevision` 过期守卫：热挂成功直接更新 `spec` 并回调 `onTracksChanged()`（零 `setMediaItem`）；失败或 `REJECTED` 时不污染 `spec`、成对释放新增的 `SubtitleArchive` 缓存引用并弹出 `R.string.error_subtitle_add` 提示。
- **验证**：
  - 红-绿验证：`PlaySpec.clearForcedSubtitles()` 新断言修复前红灯（`PlayerSetSubContractTest:80`），修复后通过。
  - 双端编译与 8 类定向单测全部通过：`testLeanbackArm64_v8aDebugUnitTest` **50/50**、`testMobileArm64_v8aDebugUnitTest` **50/50**（0 失败 / 0 错误 / 0 跳过）。
  - 5557 模拟器（`192.168.50.3:5557`）MPV + HLS《X战警2》实机日志证实：连续执行 **热挂 SRT → 热挂 ASS → 重选原 SRT（`dynamic sub-select reused existing id=1`）→ 热挂损坏 ASS（`dynamic sub-add failed err=-12`）** 全程 **0 次 `setMediaItem` / 0 次 `start mpv` / 0 次 `context released`**，无重复轨道，失败后当前 SRT 轨保持不变；修复竞态后的最终包（SHA-256 `ef1248229a88ccfcb7694ac1a43567eb6cc17abb3235e22ac9bf976bc363643c`）已原位更新安装至 5557。
