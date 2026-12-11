# wobuhui666/TV（JetStream）对 WebHTV 借鉴价值评估（2026-12-03）

- **对比对象**：`https://github.com/wobuhui666/TV`（默认分支 `ui/apple-tv-redesign` @ `e780dc9507b38fd58929d4cbe40cf28d5ad2252b`，截至 2026-11-30）
- **WebHTV 基线**：`dev1` @ `0cd70ff0506ed53932bfe110c73941620f5dc982`（2026-12-03）
- **评估口径**：基于双方源码的只读静态核对（非 README 表面对比）。双方同源 GPL-3.0 与 FongMi/CatVod 生态，但技术路线已明显分化：对方聚焦 **TV 大屏 Compose/JetStream 视觉重构、原生片库、第三方账号聚合与播放周边体验**；WebHTV 聚焦 **WebHome 可编程首页、局域网 `/m` 管理台、远程托管、跨端观影记录同步、网盘/站点健康体系以及定制 Media3/nextlib/MPV native 链路**。**不建议整仓合并或直接 cherry-pick，应按“窄适配”提取高价值增量。**

---

## 一、高价值、低耦合：优先借鉴项

| 优先级 | 能力 | 对方源码证据 | WebHTV 现状 | 建议做法与风险 |
| --- | --- | --- | --- | --- |
| P0 | **OTA 安装前 APK 校验** | `app/.../update/UpdateApkValidator.java`（包名 / `versionCode` / ABI / `GET_SIGNING_CERTIFICATES` 签名一致性校验） | `Updater.java` 已有 `stable/beta` 与 SHA-256 校验，缺安装前 `PackageArchiveInfo` 证书比对 | 抽取为独立校验类接入 `Updater`，防镜像劫持或错包；极低风险 |
| P0 | **诊断包脱敏与分享隔离** | `diagnostics/DiagnosticShareArchive.java`（`FileProvider` 一次性只读快照，上限 3 份/3MB）+ `DiagnosticRedactor.java` | 已有完整分域调试日志、站点健康与网盘测速，缺外部 App 分享快照隔离 | 局部借鉴脱敏与一次性分享快照隔离，不替换现有日志体系 |
| P1 | **音频 5 段 EQ / 中置增强 / 响度归一化** | `player/audio/AudioDsp.java` + `AudioEffectProcessor.java`（独立 PCM 处理，不与 ASR 共享实例） | `PlaybackMediaAudioProcessor.java` 仅信号旁路/AI 字幕用 | 抽取纯算法接入 Exo 音频链；与编码直通互斥，需注意切轨/重建隔离 |
| P1 | **本地同名字幕有界发现** | `player/media/LocalSubtitleScanner.java`（上限 4096 项/16 字幕，支持 `片名.语言.srt`） | 已有 `AssrtSubtitleProvider`、`ExoAssSession`、双字幕，无本地同名字幕扫描 | 独立 IO 扫描器接入，风险低 |
| P1 | **预缓存 vs 下一集预载互斥租约** | `player/exo/PreloadBudget.java` + `PreloadCoordinator.java`（`Owner.CURRENT/NEXT` 单租约 + Seek 3s 冷却） | 已有 `PreCache`、`NextEpisodePreload`、`PlaybackSystemConditionCoordinator` | 借鉴互斥租约与防饥饿逻辑，避免抢占网盘单连接 |
| P1 | **综艺“加更/纯享/上下期”与混版分集导航** | `source/EpisodeLabel.java` + `EpisodeLabelParser.java` + `EpisodeNavigator.java` | `VodPlaybackController.relativeEpisode` 仅按显示列表索引 `±1` 切集 | 窄适配融入 `playback/vod/` 与 `VodPlaybackController`，保持倒序/防越界等已有测试契约（**已转入 `C-TV-VARIETY-EPISODE-NAV` 实施**） |
| P2 | **CI 增量门禁脚本思路** | `.github/scripts/compare-lint-reports.py`、`r8-smoke.py`（`workflow_dispatch` 触发） | `android-release.yml` 已有 `Release-critical tests`（Mobile+Leanback），缺 R8 启动冒烟/Lint 增量脚本 | 按需移植脚本思路，不照搬其 16 个重型 workflow |

---

## 二、中长期可选扩展（需产品立项或原生/架构评审）

1. **网络抗封锁补强（Cloudflare 优选 / DoH POST / ECH）**：对方 `CloudflareRouteFallback`、`OkDns`（DoH POST）、`ConscryptEchSocketFactory`（Conscrypt 2.9.0）。WebHTV 已有 DoH GET、`OkProxySelector` 与 `TmdbProxy` 多线路；DoH POST 与 CF 回退可独立评估，ECH 强绑定 Conscrypt 版本需防老电视盒 TLS 握手回归。
2. **Spider 通用交互弹窗与内置 WASM**：对方 `wasm/`（Chicory 1.4.1）+ `DialogBridge`/`SpiderDialog` + `NativeBudget` + `ThreadGroup` 隔离。WebHTV 已有 `CspDexClassLoader`、QuickJS/Python/NodeJS；需评估包体积与 `child-first` 白名单膨胀带来的 `LinkageError` 风险。
3. **WebDAV 同步 & Syncplay 一起看**：对方 `tv-webdav-sync` v1（`ETag/If-Match` 乐观锁 + 敏感参数过滤）与标准 Syncplay TLS 协议。WebHTV 已有局域网一键同步、远程托管与 `PlaybackRemoteSyncer`；WebDAV 可补齐“无自建中转用户”场景，Syncplay 需同时适配 Exo/MPV 状态机。
4. **追更日历三源聚合**：对方在 TMDB 外聚合了 Trakt/Bangumi 与 `AndroidKeyStore` 扫码配对；WebHTV 已有 `FollowingCalendarRepository`（TMDB 周/月视图），可作为增量数据源扩展。
5. **大屏伴侣虚拟遥控 & ASSRT 压缩包多文件选择**：WebHTV 已有更强的 `/m` 管理台与 `AssrtSubtitleProvider`；虚拟遥控可轻量加进伴侣页，引入 `libarchive` 支持 RAR 需同步评估 native 体积与路径安全。
6. **直播实时时移（Timeshift）**：WebHTV 已有 EPG `Catchup` 回看；实时时移涉及 `pendingTimeshiftRebuild` 内核重建，须按播放器门槛验证。

---

## 三、已核实 WebHTV 已有能力（避免重复建设）

- **社区片头片尾跳过（TheIntroDB / IntroDB / TheOtherDB）**：`service/IntroSkipService.java` 已接入同款三源并支持 7 类片段及 AI HLS 去广（仅对方 `mergeMissingTypes` 互补与高优源渐进回调可参考）。
- **AI 实时语音字幕与翻译**：双方均基于 `sherpa-onnx`（WebHTV 为 `RealtimeSubtitleController` / `Recognizer` / `Translator`）。
- **主副双字幕、libass 与播放规格胶囊**：WebHTV 已有 `DualSubtitleTrackSelector`、`ExoAssSession`、MPV `secondary-sid` 与 `MediaBadgeResolver`。
- **追更日历、网盘检测、站点健康排序、调试日志**：WebHTV 均已成熟实现。

---

## 四、不建议直接移植项（结构性冲突）

1. **Jetpack Compose / `tv-material` 大屏 UI**：WebHTV 为纯 Java + ViewBinding + WebHome 体系，且已有 `TmdbDetailActivity` 与 `ThemeController`；引入 Kotlin 2.2 + Compose 会推高方法数、包体积与双栈维护成本（“三模式”与 `96x54` 氛围取色如需要可用 Java 原生实现）。
2. **Media3 `1.11.0` 与播放器底层替换**：WebHTV 维护着带 `1.11.0-alpha01-fongmi`、nextlib、AV3A、DV/HDR 策略及 `libmv*`/`libmw*` 隔离命名的锁定构建链。任何底层改动须严格遵守 `.codex/skills/upstream-integration-governor/references/webhtv-player-gates.md` 的 `Exo -> MPV` 门槛评审。
