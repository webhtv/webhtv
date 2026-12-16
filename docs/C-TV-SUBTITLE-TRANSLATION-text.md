# C-TV-SUBTITLE-TRANSLATION 外挂与实时字幕文字翻译

## Recovery anchor

- 用户选择按阶段 1 → 阶段 2 顺序推进。阶段二在 `Silent1566@1b926a2d64c9eed35377987bebdf35069b4a3213` 上启动 `C-TV-SUBTITLE-TRANSLATION` upstream 守卫，初始工作树干净。2026-12-15，JDK 21，Gradle 9.5.1。
- 范围：仅 App 层文字翻译。先确保 Exo 实时监听与译轨恢复，再接 MPV 动态热挂与即时文本，最后合入双端设置和选轨翻译弹窗。明确排除音轨语音、Silero、OCR/位图、MKV 内嵌整轨、ChatGPT 网页登录和任何 Media3/原生制品改动。
- 当前：双端离线验收通过。后续可使用授权测试账号开展公网与设备实播对照。

## 决策与来源（2026-12-15）

在不修改 Media3 或原生库、也不引入新增依赖的前提下，能否完整提供外挂整轨与实时逐句文字翻译？维持现状无法在线翻译外挂或实时对白；原样搬运上游需要缺失的 `WebvttWriter`、`addSideloadedSubtitle`、`SubtitleTrackInfo`、`PlayerView.addSubtitleView` 以及额外的第三方依赖。采纳窄适配：复用阶段一 `SubtitleReader` 与 `SubtitleTimeline`、以原生 Java 写出标准 WebVTT、在本地 `ExoSubtitleSession` / `MpvPlayer` 上提供纯文本对白观察，并仅按 URI 与原 MIME 识别外挂（保留 ASS 数字 ID 与非 ASS 空 ID）。

| 来源 | 依据及处置 |
| --- | --- |
| `FongMi/TV@e526791866cf143862a74a3de600a18fe90cca40` | A，拆取文字翻译主链、ASS 样式保护、原生 WebVTT 写出、缓存导出和逐句浮层；剥离语音、OCR、ChatGPT 网页登录与新增 Gradle 依赖。 |
| `FongMi/TV@42be9bf81c3159edd1eb2a23583271ca76a949c0` | A，恢复 `Service.translation.subtitle` 继承并在 `Backup.isAppPref` 归入 `settings`；保持剥离 `translation.audio`。 |
| `FongMi/TV@4c69aa045e71e851020ace1a1584c2fa8f4f6851` | A，接入仅 HTTPS 443、512 KiB 上限的模型列表发现与缓存。 |
| `FongMi/TV@ac1bb19386cbb3ca32a21744ea32d271a3a7970b` / `0e5a87fa4e366edb682bab817b91d81a7b513551` | A，按轨拆出文字翻译弹窗，仅在字幕轨展示；配置表单回显继承凭据且未改不覆写。 |
| `FongMi/TV@b5df48e65634cda03470f8225ed18e6ec8977c2b` / `b1fa165dd948eaf525317672be718565c090ce60` | A，仅采纳文字 `CUSTOM` 服务协议（`/v1/translate` 分段校验）并始终允许用户配置。 |
| `FongMi/TV@45ca463cde4c14baa35162a4b5f5c9d1bf2268f8` / `90fb5e28a04d714de376bfeaa7e82c060b3fcd02` / `8339370b2e45bd806bff0e62fd141e3e1f221e77` / `3849af3b8db91900cc4e393eaeaeef4663698650` | A，对齐稳定 Gemini 端点、低延迟推理参数、运行中显示实际回退后的活动服务与 TV 排序间距。 |
| `FongMi/TV@e97f06765ff9173f045def51011f8d69f23e0fc5` / `40041b781786a5a3927db47752c3e34ecdd30c6c` | A，采纳编号 JSON 严格校验、DeepL 16/批与 Gemini 8/批、连续 3 次失败切换服务、429 退避及禁止重定向的 OkHttp 客户端。 |
| `FongMi/TV@e92b1ee44beae0f50f7ca48b7ab1f494c7068dfb` / `b4943960c5f01c38ae7b140f4f8d539477e8771f` | A，对齐翻译服务弹窗间距，不改其他弹窗。 |
| [W3C WebVTT](https://www.w3.org/TR/webvtt1/) / [DeepL OpenAPI](https://github.com/DeepLcom/openapi/blob/main/openapi.yaml#L602) / [mpv v0.40.0](https://github.com/mpv-player/mpv/blob/v0.40.0/DOCS/man/input.rst#L3063) | A，核实 WEBVTT 文件头与有序时间戳、DeepL 批量顺序与 128 KiB 请求体边界、MPV `sub-text`/`secondary-sub-text` 只读即时对白。 |
| 本地 `ExoSubtitleSession:159`、`PlayerManager:1074`、`SubtitleArchive:230`、`Backup:270` | A，浮层直接挂在主 `SubtitleView` 同级容器；译轨复走 `setSub` 与引用计数缓存保护。 |

纯 App 网络与 UI 功能，不改 Media3/MPV 制品或编解码路径，不主张性能提升；独立基准论文与公网实测不适用。暂缓 `ef631d5933bf47637ebfdd3a9f0063547fbfdfb4`、`55d0083a3e3a31b5a627533c092b59878e41edf9`、OCR 与音频翻译链。

## 实施与验收

1. 配置与模型发现：`Service.translation.subtitle`、`Backup.isAppPref`、`SubtitleTranslationSetting`（含 `CUSTOM` 与优先级）、`TranslationModelSource` / `TranslationModelCatalog`（仅 HTTPS 443、不跟随重定向）。
2. 翻译引擎：整轨翻译（保留 ASS 样式标签/跳过绘图、原生 WebVTT 写出、缓存与 `SubtitleExport`）、实时逐句（防过期、2.5s 预算）、批量与回退（编号严格校验、连败 3 次切换、限流与取消）。
3. 播放接线：Exo 主/副轨纯文本观察与 `LiveSubtitleOverlay` 附着/释放；MPV 即时文本观察与热挂译轨；切集、换轨、停止、退出均即时取消并清理浮层与缓存引用。
4. 双端界面：`TrackDialog` 翻译入口（填用预留槽位）、`TrackTranslationDialog`（整轨/实时/语言/当前活动服务/进度/导出/停止）、双端设置页入口与 `TranslationServicesDialog` / `TranslationServiceDialog`（支持排序、密码遮罩、凭据继承回显和模型拉取）。
5. 离线 MockWebServer、两端 ARM64 Debug 定向单测、双端 UI 渲染对照、仓库守卫与索引检查全通过后本地提交并打恢复标签；用 `git revert` 即可单步回滚，不影响阶段一。

## 集成裁决与风险路由

- 2026-12-15：实测 SubtitleArchive.cachePath 只接纳其字幕缓存树，不接纳引擎 noBackupFilesDir/subtitle-translations。播放模块在完成回调工作线程复制译轨到唯一 subtitle/translation-player 子目录，分别保护 last-result 与 setSub 播放引用；引擎在回调移交期间保护原文件。两处 canonical 命名空间均识别为译轨，防再翻译。
- 预备切集 advancePreparedVod / commitPreparedVod 不经过 stopSubtitlePlayback；播放模块补即时取消及引用释放，并覆盖代次更新前的旧任务拒收。
- UI brief 列出 29 文件而 cap28，纠正为 29 的单轮累计上限；原有验收和编辑边界不变，避免为了额度削弱测试。

## 交付与验收（2026-12-15）

- 在播放器设置中管理 11 项文字翻译服务的启用状态、优先级与模型。在字幕选轨页选择翻译图标，可选 12 种目标语言，按主副轨启动外挂整轨或实时逐句翻译，并可停止翻译或导出译轨。启动翻译后，所选服务和自动回退服务会收到需要翻译的文字。
- 普通服务的本地连接和 VOD 连接按来源成对选择，避免混用密钥与端点。CUSTOM 连接只使用本地设置。模型发现限官方 HTTPS 443，使用系统证书校验并禁用重定向。配置归入备份的设置类别。
- 已验证 ASS 非末尾 Text 列、样式及绘图保护，WebVTT 文本转义、译文编号和批量回退。错误提示不回显供应商响应或私有路径。引擎在复制期间保护缓存源文件，播放器保留译轨，导出排队前独立持有引用，在完成、失败或拒绝执行时释放。预备切集和普通停止均取消旧翻译。
- 组合回归日志 `app/build/reports/subtitle-translation-accept.log`。JDK 21、Gradle 9.5.1、离线 ARM64 Debug，Leanback 和 Mobile 各 34 类 207 项，均为 0 失败、0 错误、0 跳过。覆盖字幕浏览、翻译、备份、外挂热挂、预备切集、生命周期、解码预热和弹幕浏览。全部 64 个 App 文件均早于两端最终测试报告。
- 复核 `app/build/reports/subtitle-ui/` 中两端选轨前后图、翻译弹窗和服务列表。360dp 手机六个图标同排，第二字幕标签可见，电视焦点与选中态可区分。新增弹窗没有旧版对照。
- 验证限于本地模拟服务、JVM 与 Robolectric。没有使用真实密钥、访问公网翻译服务或在 Android 设备上验证原生播放、导出及延迟。上游参考固定在 `FongMi/TV@ebb3b5b01325cd16da93e07646368e6df3a055c9`，未合并其他分支。
