# E-SP14：普通剧集下一集起播预载（Silent1566 / Exo）

## 当前诊断：E-SP14-SKIP-TRACE（2026-12-09 10:33 CST）

- 授权/完成目标：用户已批准临时、无播放行为变化的生产路径追踪，观察A结束、B请求并对照录屏。不是生产修复批准；总验收仍为有片头片尾时达到既有无跳过体验，不新增固定33ms门槛。
- 基线/guard：Silent1566 @ f962b37a603983690cc22dd5f8904dcf91a55b94，保护原app/.cxx/35条脏路径。旧active assessment元数据原样归档至.codex/task-state/archive/E-SP14-SKIP-SEAMLESS-SPIKE-before-approved-trace，未伪称完成。新E-SP14-SKIP-TRACE为standard，只加观察，不合入upstream/native变更。
- 写范围：Leanback VideoActivity.java、player/engine/ExoPlayerEngine.java、本文件、既有评估索引、app/build/tmp/exo-skip-seamless/。不改其他生产文件、依赖、裁剪点、预载策略、队列门槛、PC或正式App数据。
- 估时：10:33开始，日志/隔离构建8–12分钟，对照/复核7–13分钟，目标10:58。此前重复查阅超时，停止额外研究，复用已有真实Activity夹具。

### 诊断设计与依据

- A级本地证据（当前HEAD，2026-12-09）：VideoActivity.java:1234,1242有opening/ending即拒绝原生队列；:3574–3587取prepared后仍stop/clear/getPlayer；:5853自然结束、:5914片尾进度门触发checkEnded。ExoPlayerEngine.java:1178–1184为setMediaItem/prepare/play。既有PlaybackTrace为事件日志先例。本轮不改调用顺序。
- 沿用本文件原研究及scratch result.md实验结论。官方资料已查询：https://developer.android.com/reference/androidx/media3/exoplayer/analytics/AnalyticsListener 、https://developer.android.com/reference/android/view/TextureView.SurfaceTextureListener 、https://developer.android.com/tools/adb#screenrecord 。云提取不视为源码核验；回调不作为可见呈现证明。
- 研究适用性：精确本地源码/既有测试适用；本次是批准的观察增量，没有拟合入的上游提交，新PR/revert、其他项目调度实现及论文不影响此步骤，不扩展搜索。后续任何播放架构/调度修复另过研究与批准门，不宣称本次已完成新播放方案的最佳实践研究。
- 三路比较：不改=生产触发/请求证据缺失；直接拿上游回调作呈现=拒绝（语义不足）；窄适配=默认关闭、事件级单tag日志加同条件录屏。禁逐帧刷日志、新seek/计时器/播放器、旧帧遮罩和绕过守卫。
- 冻结观测合同：tag=WHTV-CUTOVER，仅BuildConfig.DEBUG && Log.isLoggable(tag,Log.DEBUG)启用；每条event、elapsedNs（elapsedRealtimeNanos）、player identity，可附已有安全trace id；禁URL/header/解析结果。Activity记A_END_TRIGGER(reason=eof/ending_skip)及B_REQUEST(prepared命中/skip/当前位置)；Engine记QUEUE_APPEND、自动item/position转换回调、SET_MEDIA_REQUEST、PREPARE_REQUEST、PLAY_REQUEST、RENDER_FIRST_CALLBACK。明确request/callback不是presented；没有重复首帧回调不证明无画面。
- 拓扑/任务书：Lead负责合同、guard、文档、构建/设备与独立验收；夹具子任务只读复用路径(run1/3)，日志子任务仅两生产文件(run1/3)，禁止并行写同文件。

### 验证、风险与回退

- 最便宜否证：独立diff确认所有生产变化仅门控观察，原skip守卫、stop/clear、自然队列/fallback不动；单一Leanback ARM64隔离debug编译，不跑全ABI/native矩阵、不覆盖正式App。
- 设备192.168.50.3:5561已重连。复用真实VideoActivity夹具，同素材/视口/主题/录制方法，无跳过和跳过各两轮观察性能方差。全日志采一次后离线过滤；engine-only探针不替代生产路径。
- 阶段验收：A触发/B请求可辨识，prepared/原生队列路径明确，画面帧序列可核对。区分录屏采样与物理屏幕；缺少公共时基就报告各自相对量和未对齐边界，不虚构A-end到上屏耗时。日志观察干扰以事件级/默认关闭约束，隐私以禁止URL等字段约束。
- 已发现风险处理：双输出起播露帧/额外停顿与MPV根因未证codec错误均拒绝生产采纳；本次不修改那些实验或把缺陷随修复交付。总任务仍未完成。
- 回退：测量后只移除任务新增的两生产文件日志，保留诊断记录；卸载隔离包、恢复临时log tag，不触及正式包/数据。没有通过的生产修复不提交，只有验证过的任务记录可闭合。
- 夹具核对（10:46）：真实Activity可复用skip-preload-device/SkipPreloadDeviceProofTest.java:660–791及其type4/opaque服务器，但原六个skip测试没有同条件无skip对照。原夹具只读不动，在批准scratch内复制为ProductionCutoverTraceTest，分别0/0与2350/3000；无skip必须证实两项原生队列/自然commit，skip必须证实prepared在触发前就绪，任何失败不降门槛。NextEpisodePolicy.java:53,85当前8s片长门槛为实际播放800ms，是否满足tail健康仍交给运行证据。A同样跳片头，配置目标区间2350→5000ms，不是旧探针0→5000ms；实测ending触发为5535/5406ms，不能把5s阈值写作实际停止位置。
- 素材现状：first.mp4 SHA256 b0780d49ed68dcfff4b81af3ab72099807bfa86dfacb74d9ac7f1ba776547175；next.mp4 ada8f627279544d0bfe5b6bcbfd0e3cbf03332452890afa8d6b43be594ff9915。两者当前均8s H.264 30fps + AAC；旧结果称无声，其版本不能据此混同，本次另存asset-metadata.txt且不声称音频连续。
- 验收/返工：首次隔离ARM64编译33s失败，新增onPositionDiscontinuity与已有override重复。退回同一日志子任务run2/3，合入原回调且原有lease/watchdog顺序不动；Lead复核后第二次相同构建39s成功。最终临时差异两文件共60行纯新增（27+33），未改guard、seek或播放指令；保存diagnostic-only.patch后已精确逆向撤回，git diff --exit-code证明两文件与f962b37a603983690cc22dd5f8904dcf91a55b94一致。
- 运行：真实Activity四次instrumentation均OK (1 test)。无skip两次均先在A播放时观测到两项原生队列，再自然commit；两项skip均先prepared就绪、单项队列、随后fallback_reuse_result而无native commit。只安装com.fongmi.android.tv.cutovertrace及.test，未安装正式包；已恢复空log.tag.WHTV-CUTOVER并成功卸载两个新隔离包。正式包前后path、UID10148、versionCode560、firstInstallTime及lastUpdateTime完全一致，记录在production-trace/device-{before,after}.txt。
- 事件结果（同一播放器identity、elapsedNs；单位ms）：

  | 有skip轮次 | ending触发位置 | 触发→B_REQUEST | →SET_MEDIA | →PREPARE | →PLAY_REQUEST | →RENDER_FIRST_CALLBACK |
  | --- | ---: | ---: | ---: | ---: | ---: | ---: |
  | r1 | 5535 | 8.639 | 312.252 | 353.647 | 396.001 | 796.165 |
  | r2 | 5406 | 9.162 | 282.966 | 319.067 | 342.670 | 755.490 |

  原生无skip交接没有新的Activity EOF/B_REQUEST/SET/PREPARE/PLAY链；POSITION_DISCONTINUITY reason=0与newItemIndex=1证实自然播放列表切换。B_REQUEST命名是onRefresh入口的诊断标签，初始A启动也会出现，分析仅取A_END_TRIGGER之后的B请求。PREPARE/PLAY是请求、RENDER_FIRST是回调，不是可见呈现。上述量化只证明这次普通重建链占用数百ms，不把耗时分配给未观测到的内部步骤，也不声称唯一根因。
- 复现证据：app/build/tmp/exo-skip-seamless/production-trace/下trace.gradle、java/com/fongmi/android/tv/player/exo/ProductionCutoverTraceTest.java、capture.sh、build-r2.log、四组mp4/-test.log/-logcat.log、event-summary.json、asset-metadata.txt、apk-hashes.txt、diagnostic-only.patch及rollback-device.txt。录像统一screenrecord --bugreport --size 640x360 --bit-rate 6000000，原设备1920x1080。analysis/保存analyze.py、summary.json、report.md及四组同尺寸before/after PNG（11文件）；Lead独立验收另存lead-verification.json。scratch为本地未跟踪证据，本次Git提交只含两份诊断文档。

### 5561 安装交付（2026-12-09 11:53 CST）

- 用户明确要求安装最新包并启动；由 Silent1566 @ 47246f610c14f4215acbcf1e73062dbb4cb58349 构建 ARM64 电视版 Debug 正式包名 com.fongmi.android.tv，版本5.6.0（560）。此包仅含现有功能，不含无黑屏修复。
- 首次构建24s成功，但安装前检查发现资源缓存残留诊断素材，已拒绝安装该产物；只清理该变体的三个生成资源目录后，关闭配置/构建缓存重建8s成功。最终APK未含exo-skip-probe素材或WHTV-CUTOVER事件标签，签名校验通过。原生编译任务未运行；构建前后36个既有app/.cxx文件逐一SHA256相同，源码无新增差异。
- 192.168.50.3:5561覆盖安装返回Success，未卸载或清数据；UID10148及首次安装时间2026-12-02 21:11:09保持不变，最后更新时间2026-12-09 11:53:27。显式启动HomeActivity返回Status: ok，dumpsys确认其为mResumedActivity。用户自行测试播放体验，不将安装成功当作无缝验收通过。
- 构建、产物哈希、签名、安装与启动证据保留在app/build/tmp/install-5561-20261209/；APK与scratch均不提交。前文正式包未变化的结论仅适用于11:24诊断回退时点，本次安装是之后经用户明确授权的独立交付。

### 逐帧裁决与观测边界

| 实际VideoActivity轮次 | A最后推进源帧→B首个录到源帧（PTS秒） | 推进间隔ms | 最后A重复采样跨度ms | 黑画面采样跨度ms |
| --- | --- | ---: | ---: | ---: |
| 无skip r1 | 239@13.479200 → 0@13.512822 | 33.622 | 0 | 未采到 |
| 无skip r2 | 239@12.567811 → 0@12.602333 | 34.522 | 0 | 未采到 |
| 双skip r1 | 168@8.176078 → 72@8.959800 | 783.722 | 429.778 | 264.833（7帧，8.622278–8.887111） |
| 双skip r2 | 164@8.124211 → 74@8.883622 | 759.411 | 330.289 | 379.122（18帧，8.471656–8.850778） |

- 方法：原始ffprobe PTS逐帧解码，不定帧率重采样；排除顶部bugreport时间覆盖和底部toast，将烧入计数器与原素材240帧模板匹配。先定位最后一个持续推进的A源帧，重复停住期间不算新帧，直到首个可辨认B；B之后继续推进，不靠固定画面假接续。无skip路径红A→蓝片尾→洋红B片头；双skip路径红A→蓝片尾→黑→绿B。未采到skip组洋红片头或A前泄漏B，但不能排除小于采样间隔的瞬间事件。
- 实际结束越界：最终A计数168/164对应素材5.600/5.4667s，即片尾已经可见600/466.7ms；与日志5535/5406ms触发吻合为过阈值后仍有输出，不把阈值当精确停止时刻。记录为诊断发现，未借机修改ending调度或队列保护。
- 墙钟对齐：8张截图中的bugreport时间与TRACE-CASE wallMs/elapsedNs配对；同组前后PTS偏移吻合0.056–0.622ms。B首个录到画面r1/r2无skip为10:55:07.040/11:04:33.430，双skip为10:55:23.950/11:04:48.224（2026-12-09 +08:00）。双skip结束触发→首个录到B估计838.478/812.136ms，B play请求→首个录到B估计442.477/469.465ms；这只是录像覆盖时钟与应用锚点映射，不是解码器/物理屏幕呈现时钟的恒等证明。
- Lead独立验收：阅读匹配方法与四张r1原尺寸切换图；独立从四份原视频提取ffprobe PTS及另一区域像素，核对帧索引/间隔、skip中7/18个间隙采样全黑、无skip无间隙采样；独立读取日志校验wall/elapsed锚点与<1ms前后偏移一致。未只接受子任务结论。
- **裁决：本轮诊断目标完成；“有片头片尾达到无片头片尾预载体验”仍未通过。** 两次skip出现约0.76–0.78s推进间隔、停帧与黑画面，明显不同于当前无skip约一帧衔接。普通stop/clear/reload链已定位到数百ms请求与重新渲染等待；还未把每段内部耗时分解到可安全修改的责任点，不能宣布唯一根因或直接取消保护。33ms是本次30fps素材观测，不是新验收门槛。
- 风险处理：重复override已返工并编译通过；生产日志已撤回；短片资格由自然生产路径和严格测试证实，没有降门槛；来源AAC/旧无声描述已区分；片尾越界和可见停帧作为本次诊断结果保留，不提交带缺陷的候选修复。当前AAC素材不证明声音连续，录屏不是物理屏幕光学测量，DEBUG观测/录制开销适用于两组且没有量化无观测对照。未改依赖、API、解码器或正式包。
- 后续建议（未授权实施）：只围绕普通切集路径中已定位的重新装载等待设计最小候选；必须维持现有资源所有权、skip正确性、自动播放及队列保护，按同一对照重新验收。旧SPIKE guard保持未完成归档，不能把诊断完成写成E-SP14无缝修复完成。
- Recovery anchor：E-SP14-SKIP-TRACE诊断完成，记录基线f962b37a603983690cc22dd5f8904dcf91a55b94；日志run2/3、夹具run1/3、分析run1/3均经Lead验收，第二次构建成功、四次路径测试通过、可见衔接不等同。临时生产差异、tag与新隔离安装均已撤销；仅两份文档形成诊断记录提交，scratch原证据保留。下一动作仅在用户另行批准候选方案后实施生产修复，不自动扩展本次诊断权限。


- 用户授权：优先沿用上游预载架构并可纳入必要依赖提交。只在 webhtv/webhtv:Silent1566 的本地专题实施；F:/Workspace/webtv2/webhtv 是参考，不是实施目标。保持当前集预载、播放器切集/历史、Mobile/Leanback 差异；独立开关默认关闭。首版一集、累计实际播放 15 秒、最多 5 秒目标与 2 MiB 应用层预取载荷，不启用 DRM、外部解析或不能证明起点兼容的流。未授权升级制品或推送。
- 基线 66b9000becf0625addd5a8096e797ecc1c33adc6，干净 F:/wvod 专题 upstream/exo-next-episode-preload-20261128；主检出原 app/.cxx/ 不动。当前锁定 FongMi Media3 e3e922d5c01bc0b564849940fe589daf37360d15，已存在 DefaultPreloadManager。

## 上游与方案（2026-11-28，UTC+8）

| 来源 | 取舍与限制 |
| --- | --- |
| A — FongMi/TV [2112cb48cf6570818ac578df011925a0a3494369](https://github.com/FongMi/TV/commit/2112cb48cf6570818ac578df011925a0a3494369)，同版本 [ExoPlayerSession](https://github.com/FongMi/TV/blob/2112cb48cf6570818ac578df011925a0a3494369/app/src/main/java/com/fongmi/android/tv/player/exo/ExoPlayerSession.java#L27-L83) | 采用单候选和同一 MediaSource 交接思路；原补丁 git apply --check 缺 ViewModel/Host/State 且双端和已有本地控制器冲突，不整笔合。保留本地 Exo 工厂和媒体请求身份。上游 64 MiB buffer 和 10 s 不是网络硬上限。 |
| A — FongMi/TV [c2e3ca0e89ccdc2b2c288c5f89aa16ba804c6678](https://github.com/FongMi/TV/commit/c2e3ca0e89ccdc2b2c288c5f89aa16ba804c6678) | 采用 15 秒实际播放及同集 seek 保留下一集身份；不改变本地当前集 PreCache seek 取消，不直接重放整 patch。 |
| A — AndroidX [PreloadManager 概念](https://developer.android.com/media/media3/exoplayer/preloading-media/preloadmanager/concepts) 与锁定源 JAR DefaultPreloadManager.java:379–422,853–877 / BasePreloadManager.java:add,getMediaSource,remove | 从同一个 Builder 获得 player 与预载 manager，前台用实际 MediaSource。Builder 会覆盖自定义 factory/renderers/track selector/load-control/bandwidth/looper；必须保留本地原值。取消是异步资源退出，记实际来源关闭。 |
| A — 本地 ExoUtil.java:193–243，ExoPlayerEngine.java:161–179,215–264,1017–1019，SiteApi.java:146+，双端 VideoActivity 与已有共享 VodPlaybackController | 本地 Exo 工厂上已有字幕/轨道/调度/渲染及缓存定制；旧播放器直接 setMediaItem。当前端无下一集隔离解析入口，须独立接缝；不能把旧页面观察者、当前集代理或已有播放器会话交给候选。 |
| B — 承接参考 dev2 的同 ID, 仅需求与测试思路 | 其原型走磁盘而非上游内存/MediaSource 路线，目前不移植其候选。若共享 Builder 不能保持本地行为或有界流量，才比较磁盘备选。不以 dev2 的测试证明此分支。 |

比较不变（无此功能）、原样上下游（丢本地契约/扩大资源）、窄适配复用上游（优先），以及当前缓存预取（仅后备）。上游提交/后续补丁是目前可适用的一手维护证据；没有可比的首帧基准或独立性能论文足以证明 WebHTV 收益，不作提速承诺。此轮为 App 接线、不换 Media3/ABI/许可证/产物。先真实媒体 handoff 和取消；未证实则不接开关。再验证资源、同 URL/真实请求身份/起点等价、失配退回原路，覆盖 MP4、VOD HLS、双端现有行为；按单专题原子合并可撤销。

## 初始设备证明（17:16 UTC+8）

5556，隔离 applicationId com.fongmi.android.tv.esp14proof，锁定版 Mobile ARM64 APK：构建通过、真实 DefaultPreloadManager 设备回归 3 例通过。测试 Exo 接用同一个已预载的 MediaSource 到 STATE_READY，无第二次起播请求；不同 MediaItem 未命中；remove 后监听到真实 HTTP 结束。logcat：MP4 234,679 字节，HLS 3,510 字节，起播 HTTP 请求数各为 1。设备夹具用最小 Exo 配置，不证明生产字幕/诊断或 2 MiB 硬上限、双端完整播放链或提速。

独立源码检查确认：同 looper 不等于同 Builder，替换播放器不得接用持有旧 looper 的资源；前台各配置仍需精确保留，字幕 selector 不能重复包装同一会话。

## 兼容性门与当前候选（17:37 UTC+8）

- 用真实 ExoUtil（含双字幕会话）和同 Builder 的局部验证 4 项通过，仍不能证明把已经准备好的源强行交给生产路径不破坏本地归属：ExoDiagnosticCollector.prepare 会在真实切集时开始新 trace、重置归属并设置本地 tag；MediaSourceFactory 会按这份 tag 绑定 extractor，同时 beginMediaFonts 切换附件归属，DolbyVisionP81ExtractorsFactory 又捕获会话状态。采用事先记录的磁盘备选，不把重构前台诊断/ASS/DV 作为本期依赖；撤下未接线的共享 Builder 原型，保留独立设备证明。
- 采用上游 15 秒、单候选方案；仅直连非 spider 的 HTTP(S) VOD，背景不运行共享 crawler 或 Source，不走 WebHome/解析、DRM、非零历史起点；只读明确 VOD 同源清单，不预载清单本身。目标 5 秒/实际读取 2 MiB，前台使用现有播放、字幕、解码和诊断流程；公开无 Vary 响应、真实请求身份校验与有界有效期，冷不命中保持原媒体源。参考环境的独立请求、鲜度及缓存校验代码适配后必须在当前分支重测。
- 当前候选 Mobile ARM64 APK + 测试 APK、Leanback ARM64 定向编译通过；VodPreloader JVM 3 项、5556 隔离设备 6 项通过。设备测试包括真实上游同 MediaSource MP4/HLS 复用、在途 HTTP 关闭、最终候选真实 MP4/VOD HLS 缓存命中/失配、2 MiB 精确触发网络读取上限。并非双端真实播放页切集或首帧测试。

## 安全复验（17:48 UTC+8）

- 审查定位：仅设置取消标志无法停止在途 HTTP；仅命中缓存首字节可能拼入另一版本的新网络响应；站点 header 应克隆；准备结果的发布必须在应用线程按当前会话确认；画中画可保持 STARTED。已实施候选 Call 跟踪/取消、预载低优先级不再等待、完整范围先以纯缓存读取后再交出字节、复制请求头和主线程发布守卫，两端退出/画中画禁入。
- 修订版离线 Mobile ARM64 构建/单测（3 例）、Leanback ARM64 Java 编译通过。5556 隔离 APK：7 例通过。包括流读超时设为 15 秒时主动取消 3 秒内关闭、2 MiB 实际载荷截断、完整 HLS 片段命中、带不同头/父清单回源、未缓存整段的开放式 MP4 请求安全回源。没有拼接两个潜在不同的内容版本。
- **尚未通过发布门：** 锁定 ProgressiveMediaPeriod 起播请求 DataSpec 不设长度；普通 MP4 只缓存前缀时必须回原网络，从当前试验无法声称标准 MP4 正常起播受益。上游独立 MediaSource 同源夹具已经命中，但还未验证其与生产诊断标记、ASS 附件、DV 会话绑定组合。双端完整页面（连续切集、后台、首帧）未验收。不能用夹具通过数代替这两个门。

- 第二轮复审核验：缓存只输出完整范围并不足以覆盖写入端的重连拼接。5556 红测证实截断的预载段以前会恢复读后半段、不抛异常；修订仅对下一集专用传输禁用 EOF 补读，原当前集/正式播放恢复逻辑不变。另拒绝同 HLS 资源的不同字节范围（包含相邻范围）、显式 Cache-Control/Pragma/If-* 请求；补两项回归。最终 Mobile ARM64 隔离 APK/单测（3 例）、Leanback ARM64 Java 编译通过；5556 `OK (10 tests)`，含上述截断红转绿；第三轮独立源核查确认三项修复有效，但明确不等于放行。

**Recovery anchor：** 只在 F:/wvod 的 E-SP14 专题保留未提交候选，原 Silent1566 仍为 66b9000becf0625addd5a8096e797ecc1c33adc6。不合入。EOF/Range/重新验证的最终回归已通过。

## 普通 MP4 开放请求（2026-11-28，UTC+8）

- 锁定版 WrappingMediaSource.updateMediaItem 只委托媒体源，ProgressiveMediaSource.updateMediaItem 仅替换字段；PreloadMediaSource.createPeriod 匹配则直接复用已创建的 period。不能用更新 MediaItem 假定已创建的 extractor/诊断/附件归属会重新绑定，不为此迁移本地会话。
- 本轮试用有界缓存的**强版本核验续读**：仅在预取各响应证明同一 URI、强 ETag、总长度时保存版本；正式 Exo 仍按原方式创建媒体源。启动先完整读取本地前缀，但不交付；只在条件续读得到同版本 206、精确 Content-Range/响应长度后接用这些字节。失配、缺字段或不支持条件时在交付首字节前走原路；已交付后重开和 EOF 续读继续要求同一版本，不切换结果。严格校验路径不改变 HLS 完整片段方案，也不放宽 2 MiB 的后台预算。
- 新增真实 MP4 流夹具（保持原文件，换成同长度的新版本，读过之后再换）；旧候选在 5556 红测证实开放请求没有发出条件续读（期望 1 次、实际 0 次）。修订版已接好，最终双端编译、5556 联合验证和独立复审进行中。真实播放页首帧收益仍需独立验证。

- 绿测：Mobile/Leanback ARM64 构建、Mobile 单测通过；5556 两个版本用例通过（同版本只取条件后缀，不同版本重新从 0 起、读后变更不混入）。实际 ExoPlayerEngine 首轮候选有首帧但未复用：锁定 ProgressiveMediaPeriod 实际生成 Icy-MetaData: 1。只例外允许已知 Media3 请求头和后续已绑定同 ETag 的 If-Range；拒收实际 ICY 响应、拒绝歧义 ETag/Content-Range、非 ASCII ETag，精确 EOF 本地返回并保留范围错误。5556 修订版 Mobile 14 项与 Leanback 实际引擎首帧用例通过，两端保留生产诊断 tag，实际起播未重开前缀。没有与禁用组计时对照，不宣称提速。

- 独立复审第二轮无剩余 MP4 版本安全问题。真实 VideoActivity 首轮 Mobile 手动相邻切集通过；Leanback 起播前的 fixture 假设失败（实测直接选中 /episode.mp4，首集请求数为 0，非预载回归）。Leanback 本地 checkFlag -> onItemClick(Flag) 支持使用 mark 定位；夹具现明确指定 Episode 1，按实际产品入口重跑双端，不改 TV 选集默认策略。

- 复跑在 5556 手机和电视的隔离 APK 均通过：明确从首集起播，页面 15 秒触发预取相邻集，手动切集时发同版本条件后缀且不重新从文件头请求。未改 TV 默认选集规则。

- 后台负例双端通过：首集继续真实播放超过 17 秒，无下一集 HTTP。自然切集双端隔离复现：预载已完成，实际切到同一下一集时条件续读计数为 0、文件头请求多 1 次；排除后台用例串扰。自动切集仍能正常回源播放，但本期验收要求不能算通过。

- 电视自然切集诊断：ready 快照有效，发动机起播标记存在，同内容 ID、mime=null、历史起点未设置。一次实际读取追踪确认同 URI 强版本有效、本地前缀成功读取 176815 字节，但正式条件尾段 open 以 HttpDataSourceException 拒绝，未向上层交付前缀，原路径回源。后一次抓取未得到更细错误层，不能据此推断是响应验证、网络或实际请求层。临时生产追踪已撤下，只保留测试中的失败快照。

## 自然切集连接复验（19:13 UTC+8）

- 5556 真实电视播放页的结构化红测：条件续读 open 的底层为 Http1ExchangeCodec.readResponseHeaders / EOFException，未收到状态行，不是 ETag 或 Content-Range 拒绝；夹具 NanoHTTPD 默认 socket 空闲超时 5 秒。自然切集前等待时间较长，原前缀/后缀客户端共享 OkHttp.player 的连接池且关闭连接重试。
- 只给正式版的条件续读创建独立零空闲连接池，保持代理、DNS、原版前台、现有当前集预载和所有版本/范围校验；撤下临时异常捕获。没有增加后台预算、依赖版本、证书宽松项或重试次数。

- 最终双端 ARM64 APK 和隔离测试 APK 构建通过（离线 Gradle 9m03s），Mobile 单测 3 项全通过；5556 上 Leanback 3 项、Mobile 17 项，共 20 项实测全通过，runner success。两端均走真实播放页，覆盖自然切集、手动切集和后台播放不预取；Mobile 同组覆盖真实 MediaSource/Exo 启动、MP4 同版本条件后缀和错配回退、HLS 隔离、主动取消、2 MiB 上限、重连及防拼接。最后独立源码复审无新增阻塞。未做禁用组与启用组的首帧计时对比，不宣称加速数值。
- 交付范围仍为 Exo 普通直连相邻一集，默认关闭；HLS 限可安全复用的明确 VOD 片段，MP4 开放读取要求强 ETag 及可校验的 206，条件不满足则原路；未改 DRM、站源脚本/外部解析或播放器依赖。回滚：revert E-SP14-merge 双父提交，恢复点为 task guard 生成的 annotated 标签。

**Recovery anchor：** 执行专题提交及 Silent1566 本地双父合入；不推送。最终以 E-SP14-merge 恢复标签定位；无后续发布动作。

## 补充：片尾提前解析直连的 Python 下一集（2026-11-28）

- 用户授权优化实际切集等待，优先复用上游提前解析思路。目标仍是 webhtv/webhtv 的 Silent1566，基线 95d575209702b6b34908588706de3835ea79f840；独立 F:/wres，保留 F:/wvod 未提交的现场诊断和现有 5556 应用数据。
- A：5556 时间戳 20:04:46.144–53.736，SiteApi.playerContent 7592 ms；同短剧另一段 20:17:31–43 约 11.9 s，应用日志 python-spider 在区间内实发 HTTPS 请求，最终 route=DIRECT_REMOTE_HTTP。现场旧版正式结果与 Python 共享运行时成立；未证明每个慢站源都相同。
- A：FongMi/TV [2112cb48cf6570818ac578df011925a0a3494369](https://github.com/FongMi/TV/commit/2112cb48cf6570818ac578df011925a0a3494369) 的 VodPreloader.consume、VodPlaybackController 选集和 VideoViewModel 独立 PRELOAD 任务证明上游确有逐集预解析与复用。[c2e3ca0e89ccdc2b2c288c5f89aa16ba804c6678](https://github.com/FongMi/TV/commit/c2e3ca0e89ccdc2b2c288c5f89aa16ba804c6678) 的单候选与累计实际播放思想已启用；不重放完整控制器。
- A：本地 SiteApi.java:151–175、PyLoader.java:37–42、chaquo Loader.java/spider 和 app.py：正常调用会设置 recent 并先停止 Source，Python 包曾以文件固定名称加载进 sys.modules；不能在前台播放时直接重跑普通入口。
- 取舍：现状无法解决现场；原样重放上游会引入本地共享 Source/recent 竞争；选窄适配：从已运行站源的缓存脚本创建临时独立**模块与实例**（仍同解释器，不是任意 Python 安全沙盒；共享依赖、文件或远程副作用未隔离，因此只允许当前直连、轻量无代理的候选，失败走原路），不访问现有 Spider 实例、不更新路由、不做 Source.fetch。仅在邻集与主会话确定、实际播放门槛过后、约片尾 25 秒内尝试，短时结果有严格站源、标题、线路、集、配置和当前 owner 校验、一次性交付。前台仍执行原 stop/fetch 和串行结果归属，不等待未完成预解析。保留默认关闭的 E-SP14 开关，不主动联网下载脚本、不升级依赖。
- 验收与回滚：Python 临时 module 红绿、JVM 精确匹配/超时/片尾窗口、双端编译、5556 播放请求节省及旧集仍正常。不得拿模拟 fixture 结果当作用户站源提速；实际源未能验收则不宣称完成。风险是第三方运行时共享依赖/池，当前未取得证据时按未命中走旧路。回滚为本阶段原子专题 merge，不联动已落地媒体缓存。

- 快速红绿通过：Python 旧实现缺隔离入口，新用例确认脚本全局/对象不与前台共用，退出后临时模块不留 sys.modules；Java 旧版缺候选类，新版三例确认一次性、跨标题拒绝、过期和真实时间片尾窗口。双端调用已接好，正式播放保持原选集和 Source 管理；新增受控 Python 站源的实际页面测试，部署到另一个无现有测试包的 5558，不打断 5556 当前用户播放。

- Mobile ARM64 离线构建/3 项定向单测、Leanback ARM64 编译通过；5558 Mobile 隔离真实 Python 播放页自动切集通过：当前集仍正常播放时于 20:42:13.505 启动、20:42:14.800 准备、20:42:38.498 正式接用，固定请求计数只发生一次。该用例是受控站源，不能作为用户真实短剧的提速证明。

- 初版同用例 Leanback ARM64 构建及 5558 自动切集测试通过。首轮独立复审拒绝放行，发现正式停播清理之后取候选、解析标记尚未填充就判断、已知 Python 本地桥可访问前台 recent、缓存脚本不等于正在运行版本。按项修正：于正式 teardown 前按原播放器/MediaItem/SessionToken 和线路取用；补旗标后只接受明确直连 MP4/HLS 并在使用时再验；按当前已成功载入的实例绑定 SHA-256，严格从同一读取快照执行；静态拒绝明确 Android/本地代理/缓存/线程入口，并在临时对象实例禁止本地 helper，不能当作任意脚本站源的系统安全沙盒。Python 两项通过，双端修订后真实 fixture 正在复验。

- 首轮修订后的 5558 手机/电视受控 Python 自然切集均通过。第二轮复审增加两项：MP4 后缀也可能匹配特殊提取主机；前台 SourceFileLoader 可能读取同时间戳/同大小的旧 pyc。现限定显式后缀并保守排除当前 Source 中唯一基于 HTTP 主机的 YouTube 匹配（不实例化其会初始化 NewPipe 的类）；正式 Python 从实际读取的明确字节编译并返回 SHA-256，预解析以该哈希验真并按同一字节解码规则编译。过期 pyc 等三项 Python 回归通过，最后双端设备复验运行中。

- 最后复审指出开关关闭仍改变常规 Python 具名 module 状态。红测同名脚本跨加载的 module 级对象被重置；修订为关闭时完全走旧的 SourceFileLoader，开启后才建立实际编译字节的版本记录，已在旧模式加载且无版本证明的实例继续冷路径。Python 4 项、本地 JVM 3 项、两端 APK/测试 APK 构建通过；5558 受控 Python 自然切集、提取主机拒绝 Mobile 2/2、Leanback 2/2 通过。
- 5556 仍有正在播放的原测试进程，未覆盖 APK。只读 AST 检查发现该应用当前缓存 Python 脚本含线程、本地代理和共享缓存接口；当前候选按设计跳过这类脚本。这证明当前方案的覆盖边界，不证明其 playerContent 每次都调用所有接口。仍没有实际站源提速结果。

**Recovery anchor（下一集预解析）：** F:/wres 专题未提交，Silent1566 仍停在 95d5752097。当前只证明受控的独立直连解析，不合入、不推送。唯一下一步：设计并验证依赖代理/缓存的 Python 解析隔离（独立运行时加独立的本地路由与缓存，当前播放及其 recent/代理状态不共享），以这次实际源的切集时序作验收，不放宽现有过滤规则。

## 独立 Python 进程接入下一集（2026-11-28，UTC+8）

- 用户明确要求加快解决同一短剧慢切集。目标仍 Silent1566 95d575209702b6b34908588706de3835ea79f840，本期只接用完成的原始 Python 播放结果，不改变正式切集、DRM/外部解析、其他播放器或既有媒体缓存策略。
- 源获取有三块：A，FongMi/TV 2112cb48cf6570818ac578df011925a0a3494369、e296b5905ddb2ba34914f55c205b8cfb92279bc6 的后台/正式交付分离只用策略，同进程 recent 不移植。A，参考下游 83d5a2a5839f39130880b62e08b47884dbd2423a 的 OriginStorageContext 直接按原提交导入，blob 6983cb0299f36096ee3adce2c4c01a2906519765 一致；不整笔合并。B，已验证的 F:/wis 5556/5558 独立 PID/代理/缓存和 F:/wres 5558 双端消费结果，经明确 Git diff 范围合在 F:/wf，两原工作树保留。
- 正式接线：前台 Python 装载精确字节的指纹，后台同版本 128 KiB 内快照交给单用的非导出独立进程。租约 UUID 绑定 Binder 消息和回环代理/缓存；拒绝无 token、不向脚本 proxy params 暴露 token；真实 Binder 死亡后删除该精确的隔离目录。独立进程同应用 UID，不声称是任意脚本的完整安全沙盒。
- 只在用户打开既有 E-SP14 开关、当前直连稳定播放且邻集/owner 仍匹配时开始；片尾窗口 32 秒以给独立 Python 冷启余量，前台不等待未完成的任务。播放页换集前原会话验证及一次性取用保持；Source 的正式前台管理不变。候选失配、外部解析、局域内部代理 URL、过期或失败走原请求。
- 验收：保持 5556 原播放记录；先在 5558 的隔离 APK 验证实际生效的自然切集（一集正在播放时准备，切集只一次源解析）、无租约 403、在途取消、同名 cache 隔离；独立审查后再安装同包名的实际可播放 APK 到 5556，记录真实用户源时序。若 5556 的现场不能复验则明确未证明提速，不把进程测试当作切集。回滚为独立专题提交，禁止更换依赖、推送或碰旧专题。

- 双端 ARM64 正式接线 APK / AndroidTest APK 离线构建通过（5m55s）；四项 Python 快测通过。构建成功不等于切集完成。

- 第一版已在 5558 实际播放页双端通过：Mobile 4、Leanback 2（受控 Python 邻集只解析一次；Mobile 含代理鉴权与取消）。首轮复审仍拦截 Binder 可能上主线程、站源身份／依赖、直连重定向及关闭开关后的结果。Bind/send/unbind 改到私有串行线程，取消立即释放本地调用；从精确快照设置 siteKey、无已验证依赖则不试；实际接用时复验开关。仅真正取用结果标记的 Exo 源使用专用 Http 请求与逐跳校验；普通播放与原缓存路径不变。ExoUtil/MediaSourceFactory 是这两处必要传输接缝，任务护栏沿用同基线并只收回本任务已改文件，旧护栏保留备查。

- 第二轮复审要求拒绝拼接与代理旁路、失败回原解析、依赖校验顺序一致。实现复用现有拼接识别，候选强制经可验证的直连路径（配代理的请求直接不接用）；正式播放器保留当前结果身份，拦到受保护连接的拒绝时只触发一次普通解析。Python 依赖在赋 siteKey 前读取一次，非空即退回，不修改脚本定义。PlayerManager 是一次性接管的唯一新增依赖。真实播放页补了受拒重定向后只正常解析一次的负例。

- 第三轮复审确认一度遗漏 PreCache 普通网络旁路与主线程系统代理选择器。只跳过标记了专用传输的项目的旧磁盘预载（正常项目不变）；UI 只判断 URL 形状，路由判断留在站源与实际传输线程。追加 PreCache 窄路径重建任务护栏，保留自己生成的构建缓存和旧护栏快照。

- 最终 Mobile ARM64 构建、Leanback ARM64 编译、NextEpisodeResolution 定向单测通过，5558 最终 Mobile 六项设备回归通过：真实同一集自然预解析仅一次；拒绝地址后正常重解析一次，不请求禁止地址；直接性筛选及私有代理和取消。5556 于 23:04:53 只覆盖安装实际播放包 com.fongmi.android.tv.esp14proof、保留数据；前台最终为该包，不是旧 esp14isolation。

- **5556 现场真实验收通过。** 保留的 exo_next_episode_preload=true，preload=false。第一次从历史续播时第 32 集实际只播放约 0.36 秒，未达到 15 秒，仍走正式 Python，站源耗时 12,297 ms（其中弹幕匹配等待约 12.22 s）；这是正常回退，不算命中。随后用原剧同线路从第 32 集片头起播，23:22:41.100 开始准备，23:22:54.381 结果就绪（13,281 ms，提前 18,454 ms）；当前集 23:23:12.835 ENDED、13.004 正式接用、13.250 BUFFERING、13.851 下一集首帧。切集至首帧 1,016 ms，放到后台的解析未再阻塞本次切集。单个实际站源不能外推到全部来源，失配及片头不足门槛保持原路径。
- 正式收尾：最终 Mobile APK/AndroidTest APK，Leanback 编译，3 项 JVM、4 项 Python、5558 Mobile 6/6、5556 实际命中。复审三轮发现的 Binder、路由、重解析、依赖、磁盘和 UI 旁路均逐一修正，最终设备用例覆盖守护失败一次冷回退。回滚专题或本地 merge，原 E-SP14 媒体预载独立保留；不推送。

**Recovery anchor（接入）：** F:/wf 完成最终验收；正式产物已经在 5556 的 com.fongmi.android.tv.esp14proof。唯一下一步：原子提交专题并加 recovery 标签，在原 Silent1566 上保留真实两父合并；不碰原工作树 app/.cxx/ 和旧专题。

## 2026-12-02 自适应下一集预载设计（仅方案，未实施）

### 1. 决策、范围与基线

- **已定目标：** 用户要求完善短剧预载设计，并选择同时覆盖“自然连播＋手动提前切集”。覆盖是尽早准备且命中时复用，不是承诺任意时刻、任意站源都瞬切；解析未完成、资源不足、结果失效仍立即走正常前台路径。
- **不可变约束：** 当前集优先、默认关闭、仅一个逻辑相邻候选、既有可支持的站源与协议不扩张；保留前台 Source 生命周期、字幕/字体、诊断归属、DV、历史和播放偏好。只设计 App Java 接缝；不升级 Media3、MPV、FFmpeg、JNI、锁或制品，不修改 Lua/native 队列协议。
- **设计假设：** 不新增用户可调阈值或“短剧”手动开关；按已知单集时长自动分类。短集分界 180 秒、以下时间/预算均为待测试的初始策略，不是 AndroidX 标准、最优值或已实测收益。若实际短剧大量超过此时长，只调整同一策略输入，不扩大站源权限。
- **现状基线：** Silent1566 / `f50734b37cfc749c61344d695d1b97c7726d7412`，设计开始工作树干净。媒体锁为 `e3e922d5c01bc0b564849940fe589daf37360d15` / `1.11.0-alpha01-fongmi`（third_party/media-lock.json:2–6，gradle/libs.versions.toml:44）。本节不是历史设备记录的再次验收，也不是代码实施授权。

### 2. 当前实现及不能只改常量的原因

下列路径相对 app/src/main/java/com/fongmi/android/tv/；双端 Activity 单独列出。

| 已核实事实 | 当前源码锚点 | 设计影响 |
| --- | --- | --- |
| 累计 15 秒**实际 playing 墙钟**，不是 seek 后 position；暂停不累计，单采样间隔须 ≤1500ms | playback/vod/VodPreloader.java:5–6,23–35 | 极短集、快进和高倍速可完全错过门槛；不能把 seek 到尾部算观看了 15 秒 |
| Python 剩余实际时间 ≤32 秒；type-four 再限制 ≤25 秒 | player/exo/NextEpisodePreload.java:48,135–138；playback/vod/NextEpisodeResolution.java:7,55–57 | 105 秒短集要约 73/80 秒才允许解析，不能覆盖几秒后主动 next |
| Exo READY/playing/非广告、已知时长，媒体缓冲 ≥6 秒或完整尾段；MPV 则要求完整剩余尾段等原生证据 | NextEpisodePreload.java:399–428 | 使用 buffered/speed 的真实可播余量；MPV 不套用 Exo 的 6 秒策略；现注释“12 秒”与常量不一致，实施时随该函数修正 |
| validated/unmetered、省电/热压/内存和 owner/前台等门仍在 | NextEpisodePreload.java:435–453；leanback/.../VideoActivity.java:1182–1217；mobile/.../VideoActivity.java:1357–1396 | 提前不等于放开计费网络、后台或危险站源；opening/ending、音乐、PiP 等排除不得静默删除 |
| raw 在收到解析结果后记录 created；结果与 SiteApi 各自检查 30 秒；投影/排队不刷新 created | SiteApi.java:266–295,572–577,646–652；NextEpisodePreload.java:723–724 | 不能重新 publish 或改时间戳续命；有效期和触发是不同问题 |
| 已 queued 用 scope-only 验证，未设独立墙钟启动期限 | NextEpisodePreload.java:270–304；playback/vod/VodEpisodeQueue.java:74–102,261–285 | 长时间暂停/等候会超出 raw 复用期限；新设计须明确“尚未启动的候选”和“已成为当前集”的寿命差异 |
| 手动 refresh 先 cancel queue 再 takePrepared；MPV/queueOnly 在 takePrepared 被明确拒绝；队列仅提交 AUTO | leanback/.../VideoActivity.java:3510–3528；mobile/.../VideoActivity.java:4175+；NextEpisodePreload.java:343–349；ui/player/ShortDramaQueueCoordinator.java:73–85 | 提前解析不自动带来手动收益；必须新增显式相邻意图及租约接管事务，不能把所有 MANUAL transition 放行 |
| MPV commit 要求 native 已 transitioned，timeline 并未暴露可直接 seek 的下一项 | player/engine/MpvPlayerEngine.java:222–234；androidx/media3/mpvplayer/MpvPlayer.java:557,760–761,1961–1963 | 不伪造 AUTO、EOF 或直接 commit；手动通过 Java 受保护正式起播接管，不改 Lua 协议 |
| Prepared record/scope 没有持久脚本指纹字段及消费时重验 | SiteApi.java:266–284,566–577 | 增加不可变 source revision/脚本摘要身份，不能把“生成时验证脚本”说成“消费时也已验证” |
| 进程单 worker/active；流量 coordinator 是登记计数，不是互斥锁；PreCache 会抢占下一集 | NextEpisodePreload.java:49–50,552–565,675–691；ExoPreloadTrafficCoordinator.java:39–72；PreCache.java:491 | 保留实际 I/O 关闭后才释放登记的顺序；显式实现 foreground-first，不能由计数推断互斥 |

5561 只读采样的 position≈8.6s/duration≈105.3s、开关 true、无专用预载 trace，只证明当时可观测状态，**不证明唯一故障原因，也不证明短剧分类或该 APK 与源码完全相同**。原始日志为临时本地采集，不将含地址/凭据的原文写入文档。

### 3. 一手依据、备选与裁决

访问日期均为 2026-12-02。A=规范/实际源码或测试；B=维护者说明/成熟项目先例。历史性能记录没有本轮重跑。

| 来源 / revision / 等级 | 支持的事实、适用性与限制 | 决策影响 |
| --- | --- | --- |
| [FongMi/TV 原预载](https://github.com/FongMi/TV/commit/2112cb48cf6570818ac578df011925a0a3494369)，2112cb48cf6570818ac578df011925a0a3494369，VodPreloader/ExoPlayerSession，A | 单相邻候选、解析与正式请求分离、身份消费；10 秒/64MiB 是缓冲目标，不是实际网络硬上限；该提交无配套测试变更 | 采纳单候选及交付分离，不替换本地生产媒体源创建链 |
| [FongMi seek 后续](https://github.com/FongMi/TV/commit/c2e3ca0e89ccdc2b2c288c5f89aa16ba804c6678)，c2e3ca0e89ccdc2b2c288c5f89aa16ba804c6678，A | 15 秒实际播放、同集 seek 保留身份；15 秒是项目策略而非平台要求 | 保留实际播放计时，短集采用较小自适应门槛 |
| [AndroidX 官方概念](https://developer.android.com/media/media3/exoplayer/preloading-media/preloadmanager/concepts)，live docs，A | 应用决定预载量；过量预载浪费电和带宽；同 Builder 创建 player 并接用返回的 MediaSource。live 文档不保证锁定版全部 interface | 保留可取消、有限预取；不把官方示例当固定秒数依据 |
| 锁定 sources JAR，DefaultPreloadManager:401–410、DefaultLoadControl:832–839、PreloadMediaSource:307–320,454–470，A；SHA256 f1d44a0ee7e38dbb7351a9beae3bf6ef796875e9b1b9c8f07ddd73fb0bd03def | Builder 覆盖本地 factory/renderers/selector/looper 等；前台 loading 时停止继续 preload，release 异步。它不能替第三方解析/HTTP 的取消兜底 | 保留本地 ASS/DV/诊断归属；单独管理取消与关闭凭据 |
| [RFC9111](https://www.rfc-editor.org/rfc/rfc9111.html) §3.3–3.4,4.1–4.3 与 [RFC9110](https://www.rfc-editor.org/rfc/rfc9110.html) §13.1.5,15.3.7，固定 RFC，A | 新鲜度、Vary、完整范围、强验证器和 If-Range/206 语义；URL 签名寿命不等同媒体版本 | 不延长未知 URL 寿命、不改变缓存版本校验；签名/元数据/字节分别验 |
| [AndroidX #3445](https://github.com/androidx/media/issues/3445)、[修复及测试](https://github.com/androidx/media/commit/10a6a1dfa2252bd30af9bc3a692bef2e87f8913c)，10a6a1dfa2252bd30af9bc3a692bef2e87f8913c，A/B | 重复 preload 会重复 onPrepared 而仅一次 onReleased；修复增加一次性保护及测试。锁定 JAR 仍有该模式；未证明当前窄缓存路径触发此缺陷 | 作为“换回 manager”备选的维护风险，**不授权修依赖、不把它列为当前生产故障** |
| [Shaka 预载生命周期修复](https://github.com/shaka-project/shaka-player/commit/b256e998d94e89e6a91f43c61ba8bbe02ba96019)，b256e998d94e89e6a91f43c61ba8bbe02ba96019，docs/tutorials/preload.md 与 test/player_unit.js，A/B | 有限 manifest/首段准备，归属创建它的 player；销毁清理并有复用测试 | 借鉴显式归属，不将浏览器 MSE 结论外推为 Android 性能证明 |

论文/基准类别：未找到能决定本项目阈值或证明短剧前台无损的可比证据；不扩大文献搜索。既有单站源 13.281 秒解析、约 1.016 秒切集首帧仅为历史现场，不是 A/B 性能基准。原抓取桥有一次模型摘要缺失，lead 已改用原始官方 HTML、RFC 文本及修复 patch 独立核验关键论断，无依赖升级。

| 备选 | 优点 | 代价/结论 |
| --- | --- | --- |
| 不改 | 最少风险、不增加后台请求 | 短剧早切空窗保留，不能满足已定目标 |
| 只扩大 25/32 秒或拉长 TTL | 改动少 | 不解决 15 秒、手动队列和资源争用；增加过期/无效请求风险，否决 |
| 原样 FongMi / 换 DefaultPreloadManager | 有同源复用先例 | 本地 ASS/DV/诊断/工厂归属改造、流量硬界及锁定版生命周期风险较大，暂不采用 |
| **推荐：自适应调度＋分层结果/载荷＋事务式交付** | 小 interface 集中触发、鲜度和取消，两个 engine adapter 保留现有实现 | 需补 Java 手动租约接缝及定向测试；收益取决于站源/时机，不能保证必中 |

### 4. 架构与状态：一个候选，分层准备

加深现有预载模块，不建立第二套播放控制器。页面只报告播放快照及切集意图；调度策略只返回带 reason 的决定；解析、缓存和 engine adapter 执行决定。所有状态变更与 claim 在应用线程串行，网络/脚本/指纹读取不放在 UI 线程。

拟新增的内部 seam（设计签名，不是已存在的方法）：

- **调度：** `NextEpisodePolicy.evaluate(PlaybackSample, CandidateView) -> Decision`。Decision 包含阶段动作、原因、解析/预取预算和下一次有意义的检查时刻；不在 Activity 重复阈值。
- **消费：** `claimNext(TargetKey, AdvanceIntent, SessionToken) -> ClaimOutcome`；结果为 MISS、解析结果保留凭据或受保护媒体租约。AdvanceIntent 只允许 NATURAL 与经过验证的 EXPLICIT_ADJACENT_NEXT，任意手动选集不是 next。
- **engine 适配：** `startClaimedNext(ClaimLease, Metadata) -> StartAcceptance`；一个本次 owner 专属、一次性的所有权事务。不得将新 interface 暴露为任意 URL/任意 index 跳转入口。

PlaybackSample 显式区分 position、duration、speed、累计实际 playing 墙钟、首帧、可播缓冲及样本时间、seek-pending、前台需求、系统/网络/资源决策。CandidateKey 包含 owner/generation/session、标题、站点对象与类型、配置版本、api/ext/header/VIP/playUrl、脚本摘要/源 revision、当前集与相邻集、线路/flag、质量及起点身份；最后两项仅采用播放器已有可稳定取得的身份，无法证明等价时 MISS。

状态不是“一个 ready 布尔”：

```text
WAIT_CURRENT -> RESOLVING -> RAW_READY -> VERIFYING -> STARTUP_READY -> QUEUED
                       |             |                    |            |
                       +---------- EXPIRED / YIELDED / INVALID --------+
RAW_READY / STARTUP_READY / QUEUED --claim--> RESERVED --accept--> ACTIVE -> RELEASED
任意未 ACTIVE 状态 --owner/target/config 改变或退出--> INVALID -> RELEASED
```

RAW_READY 只表示解析结果可考虑，**不是媒体安全已确认**；手动请求仍需正式路径要求的格式/路由/证书/身份验证。RAW_READY/验证/预取是同一个逻辑候选的不同阶段，不得并行占两个候选槽。cancelled 的实际 I/O 未退出前不启动第二个后台任务。

### 5. 自适应触发与前台优先（初始策略）

| 项目 | 决定 |
| --- | --- |
| 短集 | 已知 duration ≤180s；实际播放门槛 `clamp(duration/10, 0.5s, 3s)`。105s→3s，12s→1.2s，5s→0.5s。必须已有首帧；不能用媒体 position/seek 冒充实际播放 |
| 长集 | 实际播放累计 15s 后允许早期解析；不再要求进入片尾窗口，以覆盖前段手动 next。未知 duration 暂保留原排除，不猜测直播/短剧 |
| Exo 可播余量 | `runway = bufferedMediaMs / speed`，speed 必须有限正值。进入≥6s，退出<3s；入门连续健康 2s。已确认完整尾段可豁免余量，但仍需首帧且稳定 `clamp(duration/10,0.25s,1s)`，避免新 2s 稳定门再次挡住极短集 |
| MPV | 不降低原有完整尾段/原生缓存证据；显式拒绝 seek-pending、非 READY/playing、广告。满足完整尾段但 source/transport 仍不支持时不强行启用 |
| 快照陈旧 | 不超过现有 1500ms 采样间隔；长空洞不累计，也不把陈旧的“缓冲充足”当许可 |
| 当前集优先 | 当前集起播/重缓冲、seek、foreground PreCache 请求、缓冲恶化、AutoPreloadPolicy 暂停、系统阻断，任一可撤销所有下一集后台 I/O；单纯低优先级标记不等于让路 |
| 恢复迟滞 | 至少5s冷却、恢复后连续健康2s，并尊重现有 AutoPreloadPolicy 的10s/重缓冲后15s恢复限制，采用更保守者。恢复仍消耗本候选尝试额度，不重置计数 |
| 暂停/后台/PiP | 暂停停 I/O，已完成身份可保留但鲜度继续流逝；后台/PiP/owner失效撤销候选与未接管队列。seek 保留同集身份和真实累计，但停 I/O、重新采样；不把 seek 变成一次新预算 |
| 用户点 next | 立刻变成前台需求，不再受后台门槛；先撤销后台竞争。能安全 claim 的已完成部分立即使用，尚未完成/过期则普通前台解析，**不 join、不等待后台任务** |

短集不要求已播放固定百分比，也不一开始下载下一整集。以首次满足安全条件时尽早解析、健康余量许可时预取有限起播数据为准。长集可早解析但不提前长期 arm 原生后继；后面按鲜度管理自然切集。

### 6. 三种有效期与有限刷新

1. **解析 payload：** 保留从真实结果收到时起算的 30s 上限；可信来源明确的更早到期时间可进一步收紧，但不猜 URL 查询参数、不因 ETag 存在而延长签名有效期。跨进程时间统一用客户端接收时的单调时钟；新 request 才能产生新 created。生产者未知期限时，30s 只是应用上限，失败仍冷回退，不宣称保证有效。
2. **尚未启动的 queue/transport 租约：** `startBy=min(rawDeadline,可信凭据期限,transport可验证期限)`。创建 queue 前要求预计自然切集在 startBy 前并留3s余量；否则保留短时结果/载荷，不提前 arm 一个会长期过期的后继。期限耗尽只撤 successor，不能停止仍在播放的前驱。queue 阶段不再仅靠 scope 无限存活。
3. **HTTP 媒体缓存：** 继续使用 NextEpisodeRequest/Cache 的 Date/Age/max-age 最早 deadline、请求头命名空间、Vary/认证拒收、强 ETag/Range/206 等规则，不被 raw 或 lease 续期。HTTP 期限已过则不能为提高命中而交付旧字节。HLS 完整片段、MP4 强版本续读按原规则。
4. **已成为当前集：** RESERVED 尚未开始必须符合 startBy；正式播放接受事务后转 ACTIVE，raw TTL 不再截断当前集。后续网络/版本验证按既有正式播放契约；遇到401/403/版本不符按原有错误/一次冷回退，不把 ACTIVE 重新当后台续命。
5. **有界刷新：** 每个前驱/相邻目标最多2次后台解析发起，包含超时、取消恢复在内：一次尽早准备；一次进入自然切集预备区且第一份已过期或即将不足时刷新。新的 source/选集是新身份；同集 seek/暂停/倍速变化不重置额度。相同已知不支持原因不重复探测；无周期性30s轮询。一直安全且现有结果能覆盖切集时，不刷新。
6. **晚期刷新时刻：** 在首次早解析中分别记录本候选的实际解析墙钟耗时及投影/priming耗时（只存本会话，不做跨站持久学习）。已有成功样本时，`lead=clamp(解析耗时+max(3s,解析耗时/4)抖动余量+min(准备耗时,5s)+3s起播余量,8s,解析timeout+5s+3s)`；首次未完成/无可靠样本时取27s（30s raw上限扣3s余量），超过这个时间仍无法完成就明确冷回退。仅当剩余实际时间首次进入lead且旧结果无法覆盖切集时，消费唯一晚期刷新额度。**不固定提前33s，也不设32s最低值**：快速1s解析约8s前刷新，使新raw自然落在切集前；约13s解析+1s准备约20.25s前刷新。此有界抖动余量来自实施设备的实际解析波动，仍不增加后台请求数。执行耗时变动可导致MISS，完成时仍重新核验预计切集早于startBy，不因预测绕过TTL。按remainingMedia/speed比较；长集早期过期至晚期刷新之间手动next允许MISS，这是有限后台请求与未知URL寿命的边界，不承诺永久热备。
7. **刷新不是并行第二候选：** invalidate旧 generation，停止并确认其 I/O/lease 退出，再为同一逻辑 next 发新 request。已 RESERVED/ACTIVE 的候选不得被晚期刷新夺走。

### 7. 自然与手动共用交付，保留 engine 差异

**公共顺序：** 记录旧集 history 的快照 → 在更改选集/普通 refresh/cancel 前按当前 owner/key 进行原子 reserve → 确认仍为逻辑相邻集且未过期 → engine adapter 接受并转移租约 → 使用一次正式生命周期提交新集历史、元数据、字幕与诊断；任一步失配则撤销 reserve，旧路径刷新一次。reserve 是所有权保留，不是已消费；没有 engine 接受就不能记作命中。UI 不执行磁盘/网络/脚本校验，需使用已准备的不可变 revision 快照。

- **Exo：** 新鲜且可普通接用的 raw 继续正式 SiteApi/Source 生命周期；queueOnly 或已持有 prepared transport 的候选不能走旧 takePrepared 的豁免。已排队可由专属 adapter 请求明确的下一项位置，但用 EXPLICIT_ADJACENT_NEXT 验证并绑定 generation/mediaId/request nonce，不能接受任意 MANUAL 回调。未具备安全排队能力时使用原正式创建链，不挪用其他媒体会话创建的 MediaSource。
- **MPV：** 不调用 commitProtectedVod 假装 native 已切换，不伪造 EOF/AUTO，不用忽略 index 的 seek。增加 Java-only 的“保留受保护 transport、退出旧 queue arm、将 pending lease 移至正式 active slot、按普通受保护 URI 起播”事务；start/stop/cancel 中必须识别本事务保留的租约，不能先关闭再复用。重新绑定字幕/诊断/轨道和广告时间线；旧集停止可保留专属租约，其他资源照常清理。
- **MPV RAW_READY 无受保护 transport：** 允许进入正式验证/构建 transport 阶段，但这已经是用户触发的前台准备，不等待后台。只能省解析，不能宣称媒体已热备；验证失败正常冷路径一次。禁止直接把 raw URL 旁路交给 native。
- **竞态：** 自动 ENDED 与用户点击、双击 next、迟到 LOADED/resolve、取消/回调都按 generation+intent nonce 在同一线程裁决。最多一个 reserve、一次接管、一次 history 提交和一次释放。成功路径不再执行会关闭已移交租约的旧 refresh；失败路径恢复普通 refresh，不能一边启动正式播放一边保留后台重试。
- **保留边界：** 非相邻、上一集、跨线路/清晰度、opening/ending skip 等不证明等价时仍走旧路径；首版不顺便开放这些禁入场景。自然 autoplay=false不自动推进；明确用户 next仍按现有用户操作语义。MPV需要的接缝若被实际实现证明必须改变native/Lua协议，则该阶段阻塞并重新定界，不能偷改协议。

### 8. 请求、字节与资源预算

“5秒”是媒体缓冲目标，不是任务总期限；“2MiB”不是所有解析和队列的总流量。不得以单个 targetBufferBytes 推断 HTTP 总量。

| 资源 | 已有事实 / 本方案规则 |
| --- | --- |
| 逻辑候选/后台并发 | 1个next、1个后台解析/预取任务；第二次刷新须等旧请求实际退出。前台正常请求不受这个后台计数限制，但必须先取消与它争抢的候选 |
| 解析 | Python现有客户端25s超时、type-four单call8s；响应raw≤64KiB。每个前驱最多2次后台发起。Python隔离过程可能自行联网，**不宣称其网络字节能被Java2MiB计数覆盖**；取消须关Binder租约/进程任务，在退出证据前不重开 |
| Exo直连早期媒体 | 保留5s目标、最多2MiB应用层实际媒体读取，先到者停止；控制/manifest单独记账，不能并行偷偷再读2MiB。无法在预算内构成安全可复用范围时降为解析就绪，切集仍正常 |
| MPV早期阶段 | 先早解析；**不把原有10MiB native格式probe和长活warm连接直接提前到开头**。媒体priming首阶段仅在可用受保护transport支持早期预算/取消时进行，累计媒体读取2MiB内；不足以完成probe时不降低识别门，停早期priming并保留raw。用户next时转前台正式probe，或片尾使用原受保护路径 |
| MPV既有片尾路径 | 当前warm prefix256KiB、manifest单体512KiB、native probe10MiB、请求数上限8（VodMpvQueueTransport.java:60–75）；这些不是累计总量证明。首阶段保留已有片尾兼容路径及其上限，不缩成2MiB而导致原站源退化。早期/片尾必须分项记账，不能宣传整集next总上限2MiB |
| warm/transport寿命 | 持有底层连接也计入候选租约/实际I/O；raw或startBy到期、用户退出、前台需要带宽立即close，不能因clearTimeout而无限保留 |
| 系统与网络 | validated+unmetered、省电/热压/lowMemory/已有policy暂停仍阻断后台；前台用户请求走原正式策略，不借预载放宽内部地址、代理、证书、重定向和DRM限制 |

不新增下载线程池、跨站全局预测器、多集缓存或通用事件总线。第一阶段不试图给不受控第三方Python流量作虚假硬预算保证；若实际性能证明隔离取消不够，则关闭该适配路径的早触发，不降低当前集质量。

### 9. 可观测性与验收矩阵

复用已有SpiderDebug/播放诊断，不另建日志系统。按状态变化或拒绝原因变化输出一次，周期汇总限流；日志仅含trace/generation、脱敏target摘要、intent、phase/reason、actualPlayMs、runwayWallMs、remainingWallMs、rawAge/deadline余量、尝试序号、分项读取/取消关闭状态。禁止raw、完整URL、header值、脚本和凭据。即使在tick前被Activity挡住，也给出可诊断的disabled/no_adjacent/opening_skip/background等reason；不能靠“没日志”判断根因。

测试通过 seam 驱动真实策略/租约，不只测试常量。时钟为注入的单调假时钟；生命周期和实际网络以集成/设备测试补证。

| 验收组 | 必须观察到的结果 |
| --- | --- |
| 5/12/105秒短集、普通45分钟集 | 安全满足后按0.5/1.2/3/15s累计门槛发起；105s不再硬等73/80s。条件不足有明确reason；解析慢于整集时正常回退，不能承诺零等待 |
| 未知时长、无首帧、广告、非READY、0/负/非有限倍速 | 不误判短剧、不产生后台许可；位置跳变不冒充实际播放 |
| 0.5/1/2倍速、seek到片尾、暂停、采样空洞 | wall runway/remaining换算正确，actualPlay不按position增长；同集身份和额度不重置；恢复迟滞不抖动 |
| 当前集争用 | 注入foreground PreCache/BUFFERING/3s退出门/AutoPreloadPolicy暂停；先取消下一集，再确认Call/Binder/transport真实关闭，登记只释放一次；无新后台启动穿越旧I/O退出 |
| 30s新鲜度/queued期限/倒退时钟 | TTL边界遵循现有age≤30s，startBy要求留足3s；不重置created。过期successor撤销但前驱继续，ACTIVE不因旧raw TTL中断 |
| 早解析及晚刷新 | 总后台解析≤2，seek/暂停不能续预算；raw过期空窗MISS；1s快解析与13s慢解析分别按本候选耗时安排晚期刷新，快结果不因过早发起在EOF前过期；变慢导致MISS仍冷回退；新request取新created且不混旧generation，无每30s轮询 |
| 手动/自然Exo、MPV | 原子claim；手动相邻命中新鲜raw/租约不再普通解析；MPV不能通过取消关闭的transport起播；无安全部分时立即普通解析一次，不等待worker |
| 竞态及身份负例 | 双击、AUTO与手动同帧、迟到LOADED/resolve、改源/配置/脚本/header/质量、非相邻选集仅一次提交/释放；旧回调不能换集或污染history |
| 协议/内容负例 | HLS非VOD/片段不全/manifest不匹配、MP4 ETag/206/range/总长错、重定向/私有地址/认证/DRM拒绝均不越过既有检查；不拼接媒体版本 |
| 退出与兼容 | 后台/PiP/页面退出/opening/ending/autoplay/repeat等按原契约；字幕、字体、DV、音乐/音频、小窗、历史和诊断归属不回归 |
| 预算与性能 | 实际断言早期媒体≤2MiB、raw≤64KiB、现有MPV片尾分项上限及释放；同场景开关A/B同时看切集首帧、前驱重缓冲、丢帧/CPU和无效预载字节，不以“没崩溃”代替收益 |

性能发布门：受控慢解析夹具至少包含“约13秒解析的105秒集，播放30秒手动next”及自然EOF，解析次数明确且命中后不再解析；前驱在可控网络下新增重缓冲必须为0。实际5561同站源、同剧集、同网络按开/关各至少3次采样，报告中位数/范围而非宣称统计显著；若前驱可重复受损或新路径不优于旧路径，停止早priming或回滚，不以更大buffer/更多请求掩盖。设备安装/覆盖须另行按实施范围执行，本轮没有操作。

### 10. 实施任务书、顺序与交付门

拓扑：核心触发/身份/租约高度耦合，采用 **Lead-Core先冻结interface，再Hybrid分开engine adapter与测试**；不把同一Activity/队列文件交给并行写者。阶段独立可回滚，但整个目标只在Exo与MPV自然＋手动验收完成后才称完成。

| 阶段 | 写入范围/责任 | 依赖与验证 | 状态 |
| --- | --- | --- | --- |
| D0 策略与快照 | 新增playback/vod/NextEpisodePolicy.java及单测；修改VodPreloader、NextEpisodeResolution、NextEpisodePreload | 固定本文阈值/枚举/时钟输入；先以旧门槛红测覆盖5/12/105s与倍速，再绿测；不在Activity散落策略 | 代码/JVM已验收 |
| D1 新鲜度与有界候选 | SiteApi、NextEpisodePreload、NextEpisodeResolution及相关loader源revision快照 | 依赖D0；30s、source指纹、attempt计数、queued startBy、回调/取消测试；保持媒体缓存验证不变 | 代码/JVM及5561期限已验收 |
| D2 显式handoff核心 | VodEpisodeQueue、ShortDramaQueueCoordinator、PlayerManager、PlayerEngine；双端VideoActivity | 依赖D1；冻结ClaimLease/intent/StartAcceptance，手动入口在旧cancel前reserve，history与fallback恰一次；共享文件由同一写者负责 | 代码/JVM及Exo显式入口已验收 |
| D3 Exo adapter/实测 | ExoPlayerEngine与必要NextEpisodeCache/Request/StartupDataSource定向接线；已有ExtensionlessMp4PreloadTest、NextEpisodeMediaSourceDeviceTest | 依赖D2；真实MP4/HLS、自然/手动、版本错配/首帧/字幕诊断；先验收Exo、不触native | 5561自然/手动/TTL/字幕与慢解析A/B通过 |
| D4 MPV Java adapter/实测 | MpvPlayerEngine、androidx/media3/mpvplayer/MpvPlayer、VodMpvQueueTransport及对应Java测试 | 依赖D2/D3已冻结seam；保留full-tail、受保护URI和普通正式起播；验证lease转移/关闭恰一次；若需Lua/native变更即hand_back，不以Exo结果代MPV | Java20项及5561原生自然/受保护手动起播通过 |
| D5 总验收/收尾 | 同一任务文档/索引与已归属代码 | 只跑风险相关JVM/Python（若改loader）、双端Java编译和选定设备场景；无native重建/全ABI矩阵；记录A/B与失败分类后原子commit+recovery tag，不推送 | 设备与构建验收通过；本次guard原子闭合 |

既有回归锚点：app/src/test/java/com/fongmi/android/tv/playback/vod/{VodPreloaderTest,NextEpisodeResolutionTest}.java；app/src/test/java/com/fongmi/android/tv/ui/player/ShortDramaQueueCoordinatorTest.java；app/src/testLeanback/java/com/fongmi/android/tv/api/ExtensionlessMp4PreloadTest.java；app/src/androidTest/java/com/fongmi/android/tv/player/exo/NextEpisodeMediaSourceDeviceTest.java。新增测试穿过上述内部seam；不能用纯policy绿测声称MPV事务已安全。

**回滚：** 文档阶段无运行时变化。实施时默认off作第一层止损；各阶段单逻辑commit和annotated recovery tag；失败撤回该阶段，不回退已验收字幕/缓存/原生依赖，不删除用户数据，不移动已发布标签。未知URL有效期、早切miss、第三方解析无法完整计量是已知限制；分别以30s保守校验/一次普通前台回退/隔离取消及前驱性能发布门路由，禁止靠放宽安全或无界重试掩盖。

**本轮审阅结论：** 三项只读证据核验完成；lead独立复核实际源码、锁定JAR及官方原始资料。手动MPV不能复用、queued无墙钟期限、脚本身份缺口、分层预算等问题已明确纳入D1/D2/D4，不称已修复。未执行生产测试、构建、安装或性能对照；仅完成设计及文档验证。

## 2026-12-02 自适应实施记录

- 已授权：用户“开始实施”，对应本节D0–D5；基线5ccfea154013a8af5db490c0b965694a84a93cfc，Silent1566隔离worktree，初始dirty=0。guard E-SP14-adaptive-preload，仅已声明App Java/双端入口/定向测试/本文件及索引；native/依赖/锁/Lua不动。
- 基线：JDK21；纯JVM VodPreloaderTest/NextEpisodeResolutionTest/ShortDramaQueueCoordinatorTest，14项通过（0.038s）；Gradle warm cache、5561可连接。
- 执行裁决：保留既有tick/PlaylistDraft公开签名，调度/鲜度任务独立执行；Lead拥有共享手动claim/队列/PlayerEngine接缝与双端入口，接口冻结后才并行engine adapter。D0–D4作为一个获批逻辑单元，一次guard原子commit/tag；不让子任务单独提交。
- 任务次数：调度与鲜度3/3（首轮资源接缝干净交回、第二轮实现与红绿、第三轮处理Lead定位的worker线程取Player问题）；Exo adapter1/3；MPV adapter1/3；Lead core1/1。不以基线或child报告代替独立验收。

- 19:25 UTC+8进度：Exo 17项实际adapter测试Lead独立复跑通过；调度17项纯策略与41项Robolectric已报绿，但Lead锁定源验证发现Job.run在worker调用Player getter会触发线程约束，已交回原child第三轮修复。MPV仍在完成真实Java adapter测试。Lead显式claim协调器7项绿，双端入口/受保护MPV前台投影（最多5s，失配/取消不join）已接线，待集成测试。首次Gradle双端生产Java通过，unit编译被正在改写的MPV测试旧Builder调用阻断，非生产回归，等待child定版后重跑必要目标。
- 测试包使用/tmp/webhtv-adaptive-proof-skwD6b/proof.gradle仅在构建时applicationId=com.fongmi.android.tv.adaptiveproof，避免覆盖5561已有espsubproof。dry-run已取得精确CMake task名；真实打包须排除CMake编译并确认库hash保持。不修改Gradle源码或设备当前用户包。

- 20:20 UTC+8设备与性能：5561 Exo短集按钮<15s、type-four HLS自然队列、过期撤销后晚刷新各取得单项通过；embedded subtitle自然接管单项通过。105s/13s解析/30s手动next，开关各3次均前驱重缓冲0、丢帧0。关闭首帧中位13,442ms（13,414–13,511）；开启313ms（213–437），提前媒体每次65,536B；进程CPU中位关闭2640ms/开启2874ms，样本小且跨整个测试过程，不能称CPU显著改善。自然EOF首次失败是早17.6s、晚19.5s的解析抖动，原测量+3s使queue仅在EOF前约0.13s插入并冷回退，3次包含2后台+1前台，不是后台越预算。新红测后增加max(3s,测得resolve/4)抖动余量，仍min8s/max(timeout+8s)、3s自然起播margin；快1s不提前到固定33s，等待设备复验。
- MPV单项durable stream确认实际显式STARTED、source提交、native file-loaded/playback-restart及正播放进度；失败暴露MpvPlayerEngine.protectedMediaItem丢掉PREPARED_TRANSPORT元数据标记。已交原child第3/3轮，要求仅保留内部boolean标记、不把来源Authorization/Cookie/User-Agent交给loopback。此前一次前驱提前推进证据不完整，未归因adapter；本次前驱正常，可复验。自然夹具仍持旧18s窗口，已按fresh raw能覆盖native起播deadline改为45s，不放宽任何生产安全门。
- 19:58 UTC+8独立验收：串行Gradle双端生产Java、Leanback AndroidTest及定向JVM共121项通过（0失败/0错误；compile-tests-2.log）。MPV实际Java adapter/所有权20项包含同步错误及stop重入；Exo17项；scheduler worker零跨线程getter及过期取样测试通过。Lead新增真实VodEpisodeQueue事务测试先4红后9绿，修复启动异常残留claim、转场后异常冷回退恰一次、非相邻raw误接用、已接受ACTIVE跨旧TTL误取消。page前置disabled/background/no_adjacent等原因补限流报告，新增测试先红后绿；无新增日志系统。
- 第一轮5561设备4项未过，不当作成功：长集旧夹具要求early resolve后10s内queue，与新startBy必须覆盖自然起播不相容；TTL夹具要求19s媒体余量而忽略0.4倍速墙钟余量。两项已改为真实期限/墙钟断言。单独MPV捕获明确证明旧夹具在已播放首帧后再次seekTo(0)，触发auto_front-buffer-low的10s保守恢复等待，随后Python隔离启动约4.9s使按钮超过15s；短集及性能夹具删除这次不必要的测试seek，不放宽生产AutoPreloadPolicy。新APK/复验进行中；前驱native MPV播放可用，但下一集移交尚未验收。
- 独立包首次打包成功，无CMake配置/编译；native libexo_dovi_renderer.so SHA256保持ebf44244b58a43e279a5095dd9c9ed0826e8038faa50e4dde7d749c14a282102。仅安装adaptiveproof及其test；5561原espsubproof包/数据未覆盖。性能夹具新增105s前驱、13s解析、30s手动next开关各3次及自然EOF，记录实际首帧、重缓冲、丢帧、进程CPU及媒体读取，不把宿主单测当性能收益。

### 最终验收与交付

- **宿主：** 使用JDK21/离线Gradle，Mobile及Leanback arm64-v8a Java、Leanback AndroidTest Java编译及独立debug包装通过；分批124个定向JVM用例通过，最终受影响的策略/MPV 27项与Leanback 45项均0失败。覆盖短长集、倍速/seek、实际墙钟、来源快照、预算/鲜度、早晚调度、取消/并发、受保护传输、错误集和重复切换；设备结果单列，不以JVM替代。日志为`/tmp/webhtv-adaptive-gradle-final/{compile-tests-2,final-diagnostics}.log`、`/tmp/webhtv-adaptive-proof-skwD6b/final-acceptance-build.log`、`/tmp/esp14-late-jitter/{red,green}.log`、`/tmp/esp14-mpv-adapter/metadata-{red,green}.log`。

- **5561 Exo：** 实际短集“下一集”使用已完成draft，解析1次；type-four HLS自然切换、减速后过期后继移除并刷新、嵌入字幕接管均通过（`device-core-2.log`过期项、`device-core-3.log` Exo两项、`device-performance.log`字幕项）。慢解析105s夹具自然EOF复验首帧150ms、解析2次、前驱重缓冲0、丢帧0，排队比EOF早约6.36s（`acceptance-device.log`对应项及设备流）；不是第三次前台冷解析。
- **5561 MPV：** type-four、当前集磁盘预载开启时，原生自然队列接管通过，保持同一libmpv与真实LOADED身份。手动夹具改用同一安全type-four路径和可实证完整尾段的22.5s前驱；初始seek到0后不再重复seek。长夹具失败时日志显示46.5s片段到约28s才满足原生完整尾段，不放宽该门；另一次短夹具失败日志显示起播用到28.6s高于片长的初始位置并立即END_FILE，测试显式归零后通过。最终样本在累计实际播放3028ms、距EOF约19.2s时发起一次解析；真实按钮在15s媒体位置前从raw独占预约，另起前台投影，受保护URI、空来源header的内部标记、episode ID、同一player、视频帧提交与正进度均验证。记录`mpv-zero-device.log`：OK (1 test)，`mpv-zero-stream.log`见`manual_raw_result_reserved`→`explicit_next_projecting`→`source_committed`→`explicit_next_accepted`→native `file-loaded/playback-restart`。端到端手动慢解析收益来自Exo A/B，不外推MPV首帧耗时或全部站源。
- **边界：** 保持现有开关且默认关闭，失配/过期/抢带宽时回退普通前台；仅支持现有合格站源/协议。Python指纹覆盖验证过的根脚本，不声称覆盖导入脚本和未变化URL后的远端实现；30s不保证来源凭据真实寿命。2MiB是既有Exo媒体分支上限，非Python/MPV总网络上限。留存的性能结果为同一受控5561夹具3+3次，不是所有网络下的保证。
- **收尾：** 默认off和回滚至设计基线为止损方式；只安装`com.fongmi.android.tv.adaptiveproof`与测试包，原`com.fongmi.android.tv.espsubproof`及数据保持。未修改native/Lua/Media3/MPV依赖/锁/构建源码，未运行CMake编译，已核对缓存native SHA256不变。由`task_guard finish`同一动作生成实施提交和本地注释恢复标签`recovery/E-SP14-adaptive-preload/*`，不推送。

**Recovery anchor（实施）：** D0–D5上述宿主和5561受控设备验收齐备；基线5ccfea1540、初始dirty=0。仅任务声明App Java/双端入口/测试及文档；日志在`/tmp/webhtv-adaptive-proof-skwD6b`、`/tmp/webhtv-adaptive-gradle-final`。执行`task_guard finish`完成原子提交与注释tag；需撤回时使用该tag/基线，不改原设备包。

## 内容兼容修正（2026-12-02 23:19 UTC+8，用户直接授权实施）

- 现场依据：5561正式包23:09:02/19两次后台解析耗时约16.6s/15.0s，均在SiteApi直连候选结果校验被拒绝；当前集结束到下一集首帧5,907ms。前台结果包含1项弹幕；不能把这一事实当成后台唯一拒因。代码SiteApi.java:687–692把字幕、弹幕非空作为硬拒绝，与PlaySpec.from→ExoUtil字幕配置、普通PlayerManager.setDanmakus和MPV sub-add已有能力矛盾。
- 决策：完整保留Result及其侧挂内容，删除字幕/弹幕非空的排斥项，不丢弃原有内容以伪造命中。复用已存在Result/PlaySpec与切集身份接缝，分别验证正式raw消费、Exo投影、MPV投影及实际播放页；只有引擎已接受且当前Result身份匹配时交付弹幕，候选阶段不切换前驱弹幕。媒体字节校验、身份/版本/TTL、取消和当前集优先保持。解析/DRM/多质量等需要正式播放处理的场景不伪装成已准备的可排队MediaSource；剩余不兼容项须给具体原因并据责任边界修复，不能无声丢功能。
- 方案对照：不改保留已证实缺口；仅删两个判断会让队列路径清空弹幕、自然MPV外字幕交付遗漏等问题暴露；采用正常播放元数据能力并补齐接管，可在不改native/依赖的前提下修复。依据为本仓库PlaySpec.from/ExoUtil.buildSubtitleConfigs、MpvPlayer.loadExternalSubtitles和正常setMediaItemNow路径，均为当前锁定代码，非新框架或上游升级。此次是已授权App兼容缺陷修复，不重做依赖设计调研。
- 拓扑与任务书：Hybrid，既有Result/PlaySpec为冻结接口。API子任务仅SiteApi+Extensionless测试；Lead负责PlayerManager/双端Activity/必要MPV Java接管与设备测试；独立只读审查其余内容硬限制。子任务不得commit/guard/native；各brief最多3次，Lead按最终diff与实际验证接受，不以child绿测代替设备效果。
- 验收：带外字幕/弹幕/两者同时的结果均可进入兼容预载路径，raw消费无重复解析，Exo/MPV/自然/显式支持侧挂内容；前驱保持原弹幕，交接后不串集，失败侧挂不能重启媒体；不把切集后台额度或地址/网络错误的安全约束删除；双端编译+风险定向测试、5561设备完成实际frame/字幕或弹幕交付证据。无新UI，不需外观截图。
- 基线d885292fb767405270722e1b323cf2c48ab83f07，初始dirty=0；guard E-SP14-preload-content-compat。声明仅App Java/双端入口/相关测试及本文件/索引，native/锁/Gradle源码不变。预算：API1/3、独立检查1/3、Lead core1/1；预计实现20min、宿主/设备20–35min、闭合5min，目标00:05–00:25 UTC+8。回滚此独立commit/tag，不动已验收主实现及用户数据。

- 独立限制审查（preload-limit-audit，run 1/3）：原生排队资格与正式前台能否复用结果是两层。目前严格的直连结果在已有正式消费路径可直接接用；仅媒体投影不适用，不应被理解为解析失败。非独立代理、DRM 请求、解析器行为、质量/起播位置各有普通播放处理契约，不以删除安全检查模拟预载支持。本轮先验证完整侧挂结果，不从历史 `direct_result_declined` 反推唯一拒因。
- Lead 当前结果身份测试：基线因缺少交付入口失败；同 URL 两个身份的旧/新弹幕拒绝与接管、关闭弹幕设置回归后 `VodEpisodeQueueExplicitTest` 10 项通过（`/tmp/esp14-content-lead/{red,green}.log`）。两端播放页使用同一已接管 Result，外字幕交给既有 PlaySpec→MediaItem→渲染器；MPV 原生队列已在 `FILE_LOADED` 调用字幕配置，无需改内核或复制加载逻辑。

- 00:18 UTC+8进度与收敛：API run1已由Lead核对最终46项0失败（`/tmp/esp14-content-api/full-test.log`，旧`green-test.log`是失败历史，不能作为成功证据），侧挂红测针对基线确实失败。Lead补充raw-only夹具先红后绿，`VodEpisodeQueueExplicitTest`11项通过（`/tmp/esp14-content-raw/{red,green}.log`）；不适用MPV投影的结果不再被预约后丢失，普通切集允许单次接用raw，不把`queueOnly`或MPV引擎身份作为必须重新解析的理由。
- 审查发现并处理的剩余内容耦合：`preloadPythonPlayer/preloadTypeFourPlayer`与`playerContent`原来共用直连排队条件，解析/DRM/playUrl/多质量/起播位置或探测未识别会连整份raw一起丢弃。API run2/3在相同两文件边界内，保留error-free、flag匹配且全部可选媒体目标满足既有安全HTTP/直连约束的raw；正式切集仍执行原有`Source.fetch`及播放器解析/DRM/质量流程，绝不赋予不合格结果受保护媒体排队能力。地址/凭据/代理/取消、来源身份、30s鲜度、预算和当前集优先不变。若结果依赖已退出worker的本地桥接，仍不得把失效URI交给前台。
- 验证路径冻结：串行双端arm64-v8a Java、Leanback AndroidTest、受影响API与弹幕所有权JVM；独立adaptiveproof包只运行Exo/MPV各自然与手动的共同侧挂场景，实际下一集字幕文字与弹幕URL、候选不污染前驱、解析计数及真实起播断言。原定00:05–00:25目标因真实API夹具和进一步耦合修复顺延，取消可选排查，剩余API/宿主约10–15min、打包/设备约10–15min、闭合5min，目标00:45–00:55 UTC+8；未通过前不称完成。

- Lead独立复核只读审查发现的旧prepared回调副作用：两端原来在身份拒绝前执行`invalidateAutoDanmaku`（电视端还执行`cancelKeySeek`），会取消当前集工作。已把prepared身份/service校验移至null检查之后、所有取消及UI变更之前。真实Mobile Activity回归先因当前弹幕Call被取消而红、修正后`VodEpisodeQueueExplicitTest`12项绿（`/tmp/esp14-content-stale/{red,green}.log`）；该测试与raw接棒及弹幕归属一同位于既有guard允许的test路径。Leanback版本待串行集成验证，不能以Mobile替代。

- 01:10 UTC+8宿主/实机结果：API run2最终49项通过，Lead独立核对raw eligibility/marker/正常Source.fetch与取消处理。一次串行离线Gradle完成双端arm64-v8a生产Java、Leanback AndroidTest与独立debug包，定向JVM总98项（Mobile12、Leanback86）均0失败/0错误/0跳过；`/tmp/esp14-content-compat-final-gradle.log`及test XML。确认仅adaptiveproof+test安装成功，缓存native SHA256仍ebf44244b58a43e279a5095dd9c9ed0826e8038faa50e4dde7d749c14a282102。
- 5561 Exo自然/显式共同侧挂各单项通过，`/tmp/esp14-content-device-realExo{Natural,Explicit}NextKeepsExternalSubtitleAndDanmaku.log`；MPV未通过，不称完成。首次自然切集已进入下一集且精确MediaItem字幕URI/提供弹幕归属通过，App TEXT轨道缺失；补请求计数后原生事实为successor SRT请求1、predecessor SRT请求1、nativeTracks3、sid=no、subText=null、App tracks2。sid=no是现有surface-direct默认值，只能解释未选中而不能解释可用轨道缺失。只读审查确认已有generation保留/重放逻辑，无静态证据可盲改。
- 未过的风险路由：不重复sub-add、不强制字幕自动打开、不删App轨道断言、不降低generation或network/媒体门。新增exact native external-filename及App手动选中后文字断言；首次新夹具还未进入该检查，外部媒体起播失败；去除外网波动改为受控媒体后，在受保护后继预取门未通过，尚未归因生产缺陷或夹具。MPV显式路径补了early-return前的sidecar验证（此前会漏验），当前未执行。日志`/tmp/esp14-content-device-mpv-native-select.log`、`/tmp/esp14-content-device-controlled-realMpvNaturalNextKeepsExternalSubtitleAndDanmaku.log`与对应logcat。
- 用户01:12明确选择继续补齐MPV Java接缝。复核发现受控后继媒体实验用站点LAN URL，`VodMpvQueueTransport.requirePublicAddresses`明确拒绝site-local地址；因此后继预取未过是夹具违反安全契约，不是生产失败。恢复原已验收的公开MP4测试媒体。MpvPlayer仅加DEBUG count/generation node→apply→refresh阶段观测，不记录URL/native id/header；等待自然/显式侧挂复验决定有无实际缺陷。仍不触native/Lua/依赖，不安装正式包。

- 02:15 UTC+8决定性对照与修复：MPV后继字幕的精确native external-filename、App选中前TEXT轨道、sid=1、visibility=true、OSD attached=true均可确认，但自然预载接管后sub-text为空；相同媒体stop/prepare/play正常起播后立即渲染同一字幕（`/tmp/esp14-content-device-mpv-same-media-control.log`）。因此不是断言不适用，也不是快照缺失。最小Java时序调整仅对自然队列：LOADED转交时记录deferred字幕，跳过该模拟FILE_LOADED内的sub-add，在该后继第一次PLAYBACK_RESTART后加载一次；START_FILE重置，普通正式FILE_LOADED和手动路径保持原行为，不修改Lua/native。设备同一夹具从对照红变绿，sub-text=successor subtitle，native time6.375、sub-start6.0/sub-end7.9（`/tmp/esp14-content-device-mpv-deferred-subtitle.log`，OK1）。移除所有临时生产诊断；只保留正式时序修复及single-use回归。

### 内容兼容最终验收（2026-12-03 02:37 UTC+8）

- **实现：** 删除字幕/弹幕非空的预载排斥，完整Result侧挂保留；正常raw消费与受保护媒体排队资格分开。parse/DRM/playUrl/多质量/起播位置、未探测opaque地址可保留安全raw，普通切集仍调用原Source.fetch与既有播放器流程一次，不伪造可排队状态。失败/取消的媒体探测不给protected能力；全部可选目标仍执行安全地址、配置直连、身份/脚本revision/headers/flags/30s校验。不适用MPV投影的raw不会被预先claim丢失，Exo/MPV正常回退都可单次消费。
- **归属：** 双端仅在当前spec持有同一Result时应用已接管弹幕；旧prepared回调在取消当前自动弹幕/电视快进任务前拒绝。候选阶段不改变前驱弹幕。MPV自然队列只在已接受后继第一次PLAYBACK_RESTART加载外字幕，START_FILE重置且消费一次；普通起播与显式next保持原加载契约，无强制sid自动开启、无额外seek/reload/重复sub-add。
- **宿主最终：** 双端arm64-v8a生产Java及Leanback AndroidTest编译、隔离debug包构建通过。最终定向JVM116项（Mobile14、Leanback102）均0失败/0错误/0跳过，含API49项、真实Activity/弹幕所有权、raw单次接棒、MPV adapter/lease及延后字幕单次消费；`/tmp/esp14-content-compat-final-verified-build-2.log`与test XML。新增timing测试首次未配置Robolectric导致Android stub初始化错误，修正runner后通过，非生产失败；未降低断言。最终打包`/tmp/esp14-content-compat-final-apks.log`通过，明确排除CMake；native SHA256保持ebf44244b58a43e279a5095dd9c9ed0826e8038faa50e4dde7d749c14a282102。
- **5561最终四项：** 同一最终app/test、`192.168.50.3:5561`分别Exo自然27.330s、Exo显式8.025s、MPV自然35.063s、MPV显式19.515s，均`OK (1 test)`；这些是用例总耗时，不是切集首帧指标。日志`/tmp/esp14-content-device-closure-<method>.log`，method为`real{Exo,Mpv}{Natural,Explicit}NextKeepsExternalSubtitleAndDanmaku`。断言实际后继播放、前驱弹幕未被预载污染、后继提供弹幕URL与外字幕配置；Exo实际cue，MPV精确native external-filename、App选择前可用TEXT、App/native轨道ID一致、选中后观察到后继字幕文字。自然解析计数仍1–2，显式一次producer与受保护lease/历史归属均保留。MPV使用公开MP4，不能把站点LAN媒体强塞进原public-only transport；本轮不是现场第三方源全覆盖证明。
- **审阅风险闭环：** 任意侧挂拒绝→移除并API/设备通过；raw与排队混同→分层并真实producer/Source计数通过；旧回调副作用→入口拒绝且红绿；MPV自然字幕加载过早→同媒体ordinary对照红、PLAYBACK_RESTART延后一发绿及最终自然/手动通过；LAN受控媒体实验失败→确认违背原安全契约后恢复公开媒体；临时生产诊断与普通重启控制均撤回，无新native依赖或渲染器改动。未发现其他未路由阻塞；后续同站源若拒绝按新脱敏原因处理，不宣称所有能前台播放的源都可无条件提前下载。
- **交付/回滚：** 仅安装`com.fongmi.android.tv.adaptiveproof`及`.test`，未覆盖正式包`com.fongmi.android.tv`、未动`espsubproof`代理或用户数据。现有开关默认off、当前集优先、取消/TTL和媒体完整性门不变；本轮由guard E-SP14-preload-content-compat形成一个App兼容逻辑commit与annotated recovery tag，不推送。基线d885292fb767405270722e1b323cf2c48ab83f07；需要撤回时仅撤本次commit，不回退已验收主实现。

**Recovery anchor（内容兼容代码闭合）：** 已提交b9220e1a5a3d556962f09626bdd47a99044dd911，恢复标签`recovery/E-SP14-preload-content-compat/20261203024006-b9220e1a5a3d`。最终116 JVM/双端编译及5561四项侧挂验收通过；MPV时序只读审阅run3/3无具体阻塞。该阶段仅隔离包装机，后续正式包部署见下节。

## 正式包原位更新（2026-12-03 10:39 UTC+8）

- 用户报告继续失败后，只读检查确认前台是旧正式包`com.fongmi.android.tv`（最后更新12月2日21:11），不是已修复的隔离包。正式日志09:46:51发起下一集解析、09:47:01完成10,877ms后记为`resolver_no_usable_result`；09:47:22转`auto_throughput-deficit`（估算0.96Mbps低于媒体1.33Mbps），09:48:35普通回退。旧日志不能证明唯一Result字段拒因，因此不把本轮安装直接称为同站源修复验收。
- 用户选择“1”明确授权原位更新。以代码提交b9220e1a5a3d556962f09626bdd47a99044dd911、干净worktree构建正常Leanback arm64-v8a Debug APK，无proof applicationId覆盖、离线Gradle26s通过，排除CMake配置/编译；不重复已完成的播放测试。
- 安装前aapt核对包名`com.fongmi.android.tv`、唯一ABI `arm64-v8a`，签名SHA256与既有正式包一致：32d245c5deda22a35c7a0b7cbecfc5d0c9eee62d5b56b53a7473467c4cd8df2e。执行`adb -s 192.168.50.3:5561 install -r -t`返回Success，无卸载/清数据；设备安装后base.apk与本地SHA256均为b8308298404e892c0d96a258f006b20ceac05d762548a28c062e27fbadd26b8b。
- 数据与启动：UID10148与firstInstallTime=2026-12-02 21:11:09不变，lastUpdateTime=2026-12-03 10:39:36；原tv/exoplayer数据库和shared_prefs保留，`exo_next_episode_preload=true`、`debug_log=true`。HomeActivity启动Status ok（3286ms），新PID6957、捕获启动日志无FATAL EXCEPTION。native缓存指纹与安装前一致，代理/隔离包未操作。
- 验证边界：本次证明正式修复包已正确原位部署、原数据/开关保留及启动成功；当前停在首页，没有新同站源播放/预载样本，不宣称真实站源已预载成功。需重新打开刚才剧集后按新版具体拒因/成功接棒日志判断。
- 证据：`/tmp/webhtv-5561-formal-compat-install-Kp3mDr/`内source-head、formal-build.log、formal-badging/signing、install/launch日志、package-before/after、APK/native SHA256、startup logcat；设置原文仅本地存放，不复制入文档。APK `webhtv-b9220e1a5a3d-leanback-arm64-v8a-debug.apk`在该目录；旧包只读检查`/tmp/webhtv-5561-preload-latest-Ainika/`。本轮仅文档记录变更，不改生产代码，不推送。

**Recovery anchor（正式部署）：** b9220e1a5a3d修复代码已在5561正式包原位更新，10:39:36成功、数据保留、预载开关开启；当前首页、同站源未重新采样。代码恢复标签不变，本次文档部署记录由E-SP14-content-formal-install独立闭合；唯一后续动作：用户重新播放原剧集后读取新版预载结果，不把旧安装日志当新构建验收。

## 本地代理完整缓存后的串行下一集预载（2026-12-03，用户明确决定）

### 需求与运行事实
- 用户确认：保留现有本地加速代理；并行只有在代理任务独立性被实证后才启用，否则等当前集缓存足够/完成后再为下一集开任务。经单选确认首版门槛为当前有限VOD从当前播放位置到duration的连续磁盘缓存完整。不暂停当前播放器；未完成或来源不可判定则走原普通切集回退。
- 11:09设备日志中同一108368ms短VOD从当前position到片尾具有连续磁盘range；11:13正式包仍记录2个proxy task，state=PROBING、每任务concurrency=1、activeRequests=0。路由门在隔离Python调用前阻断。只读status显示多个task records，不证明运行中并行或cache完成语义。

### 最佳实践与证据
| Evidence, read/access 2026-12-03 | Grade / supported claim | Applicability / caveat / decision impact |
| --- | --- | --- |
| 用户设备当时提取的Atvp.py wrapper SHA256 6a7291b511f3424f6a2d824d20d45a8144c444bdd74a66b13a197a2db0f0e73c，_resolve_local_proxy_base:1494–1510、_apply_local_proxy:1512–1536；独立只读HTTP GET /status样本保存在/tmp/webhtv-5561-proxy-state-now-* | A exact installed wrapper: scans 127.0.0.1:5000–5009/status, then POST /player with taskSeed from play_id/localProxyConfig and receives rewritten result | This explicit user proxy adapter intentionally mutates the helper on each playerContent. No helper implementation is bundled; status has no trusted full-cache bytes or end/completion indicator. Do not call it until current remainder is safely disk-complete. |
| power721/alist-tvbox Atvp.py pinned at commit 6db04c40f783a9c52e42e030005360a0c33b8bdb; test_Atvp_cache.py same commit | B comparable source: one distinct seed per play_id; tests cover Python key-value cache only | Confirms intended per-player seed, not task isolation: no concurrent proxy/cache ownership test, deployment spring.jar differs or is opaque. Therefore parallel stays off. |
| Official AndroidX Media3 Cache API: https://developer.android.com/reference/androidx/media3/datasource/cache/Cache, getCachedLength/isCached | A official: getCachedLength is contiguous byte coverage and isCached checks a specific full byte range | WebHTV uses completed media-time range tracking rather than Go-proxy status. It proves only app-owned Cache coverage for a given MediaItem, not external helper completion. |
| Local PlaybackDiskBufferStore.java:41–56, PreCache.java:151–152/1096–1106, PlayerManager.java:723–728; external-proxy policy AutoPreloadPolicy.java:263–267 | A local: only completed PreCache tasks are recorded; contiguousEnd merges confirmed ranges with caller-specified gap tolerance; existing external route already has conservative buffer margin policy | New serial gate requires zero-gap contiguous range from actual current position to finite duration, no seek/live/ad/unknown-duration. It cannot use effectiveEnd's 2s merge as proof. Once complete, current Exo item can continue from its own cache while the existing Python resolver creates one next proxy task. |
| Prior local decision in docs/E-SP8-exo-short-drama-queue.md:148/154; current PlaybackRouteCapabilities.java and NextEpisodePreload.java:115–117 | A local: unknown external loopback route was deliberately rejected because shared helper task ownership wasn't proven | User explicitly approves a narrow exception only after current remainder is locally complete. No arbitrary local URL, arbitrary loopback, parallel task ownership, or media-probe exception. |
| Scope register | Upstream PR/revert is inapplicable: no upstream dependency or proxy server source/ABI is being changed. Paper/benchmark evidence cannot determine this local service's task semantics and no performance claim is planned. The source server's exact spring.jar/task state source is not bundled/identifiable in this workspace. | Mark concurrency unresolved; adapt existing single-task service conservatively rather than claim any generic proxy can parallelize. |

### Alternatives and WebHTV decision
1. No change: unchanged route rejects before resolve (formal logs say unsupported_current_route, attempts=0); fails user request.
2. Unmodified immediate resolver: runs the deployed Python wrapper now, which POSTs /player and can overlap current playback on opaque shared helper; rejected while cache incomplete.
3. Chosen WebHTV serial adapter: a new small pure LocalProxyPreloadPolicy recognizes only the deployed wrapper's literal HTTP 127.0.0.1 ports5000–5009 and exact same-origin candidate. For finite VOD, Python source only, no DRM/live/ad/seek, start resolver only when PlaybackDiskBufferStore.contiguousEnd(mediaKey,currentPosition,0)>=duration. Treat this positively proven remainder as a tail only in the existing scheduler/auto-policy sample. Keep setting, actual-playing/first-frame, system/network/memory gate, traffic/attempt count/30s freshness/identity/cancel contracts. The isolated worker's existing playerContent runs once and existing wrapper initiates the next /player task. Retain the result only as a same-origin RAW_ONLY candidate for normal Source.fetch at cutover; no protected transport, direct prefix probe, MediaSource queue, or unrestricted loopback. Exact direct-route behavior is unchanged. If full range never completes, normal foreground cold resolve on cutover. No Java-issued status/POST calls, preventing an extra request outside the existing script flow.

### Implementation plan and acceptance
1. RED pure tests: full-remainder predicate passes only if exact finite duration is covered continuously from current position with zero gap; incomplete end, hole, unknown duration, live/ad and pending seek fail. The current episode may have cached start bytes before position but a missing post-position hole always denies.
2. RED policy tests: only HTTP 127.0.0.1:5000–5009 current origin is eligible; same-origin proxy results stay on that origin, reject userinfo/fragments/status/player endpoints/different local ports/remote mixes; ordinary remote direct predicates remain unchanged.
3. Wire policy into NextEpisodePreload: incomplete proxy current reports proxy_waiting_current_disk_cache and starts no worker; complete route supplies proven disk tail to existing scheduler and runs exactly one existing Python job. Recheck same MediaItem/session/site/script and cancellation. Do not relax AutoPreloadPolicy/system safety.
4. Wire SiteApi Python raw handoff: validate every selectable URL and flag/error under existing rules; only same-origin proxy result gets weak-key raw-only mark; all Exo/MPV protected projection methods continue to reject it. At foreground, same identity/TTL match consumes it through existing Source.fetch once without another playerContent request and without setting PREPARED_TRANSPORT.
5. Validate targeted JVM, dual Mobile/Leanback arm64 Java and AndroidTest; rebuild same-signature official APK, install -r only. On 5561 repeat the same current source: collect full-cache gate, before/after read-only /status task hashes, resolver count, current playing continuity, ordinary next cutover and no second resolve. Capture failure safe, never dump URL/header. If helper offers no independently correlatable task and source full-range never becomes observable, maintain cold fallback and report exact residual boundary.
6. One guarded App/test/doc commit and recovery tag. Rollback this unit only; no uninstall/data clear, no native/Lua/dependency changes, no remote push.

**Recovery anchor（本地代理串行预载）**：guard E-SP14-proxy-serial-preload active; base 88d7b8ffa0e76bdbbb275c3fa41b66f34202e95b, initial dirty0. User's scope decision is serialized full-cache fallback; no route/parallel permit before exact contiguous-cache evidence. Proxy task status is opaque; do not POST it except via the existing Python playerContent after admission. No code edits yet. One unique task document remains E-SP14; next step is the RED full-range policy unit and same-origin raw-result guard tests.


## 本地代理完整缓存后的串行下一集预载（2026-12-03，用户明确决定）

### 需求与运行事实
- 用户确认：保留现有本地加速代理；并行只有在代理任务独立性被实证后才启用，否则至少等当前集缓存足够/完成后，再开始预载下一集。首版门槛进一步确定为当前有限时长VOD从当前播放位置至duration的连续磁盘缓存完整。不暂停当前播放器；未完整/来源不可判定则保持原普通切集冷回退。
- 正式版新日志 unsupported_current_route、attempts=0，发生在隔离解析/代理/player请求之前；播放器路由为 external_loopback_proxy。同一正式会话已有108368/108368ms的完整磁盘缓存观测（旧journal）。只读GET代理/status得到2个不同task entries，各自PROBING、per-task concurrency=1、当前activeRequests=0；这只证明两个对象可列出，不能证明并行读取或缓存完成契约。

### 事实、最佳实践与适用性
| Evidence（access 2026-12-03） | Grade / supported claim | Applicability / caveat / decision impact |
| --- | --- | --- |
| 设备部署脚本 /tmp/webhtv-5561-preload-after-fix-XrB5BT/known-script.py, SHA256 6a7291b511f3424f6a2d824d20d45a8144c444bdd74a66b13a197a2db0f0e73c, _resolve_local_proxy_base 1494–1510, _apply_local_proxy 1512–1536 | A, device-extracted code: probes loopback ports 5000–5009/status, then mutates service via POST /player, with taskSeed=play_id | Exact installed wrapper, not the opaque spring.jar service implementation. No background POST is allowed while current bytes still require proxy/upstream. |
| power721/alist-tvbox Atvp.py at pinned commit 6db04c40f783a9c52e42e030005360a0c33b8bdb; test_Atvp_cache.py same revision | B prior art: distinct taskSeed and /player rewrite are per playerContent; tests only cache getter/setter persistence, no concurrent task ownership | Corroborates per-episode task intent but not deployment server concurrency. Keep serialized fallback. |
| Official AndroidX Media3 Cache API https://developer.android.com/reference/androidx/media3/datasource/cache/Cache, getCachedLength/isCached; local PlaybackDiskBufferStore.java:41–56 and PreCache.java:1096–1106 | A official/local: Cache.getCachedLength returns contiguous byte coverage, isCached true means exact requested byte range fully cached; WebHTV only records completed time ranges | Gate uses existing completed-media-range store, strictly from current position with zero gap, through known finite duration. Range is app-owned playback cache, not opaque proxy-task status. |
| WebHTV PlayerManager.java:723–728, PlaybackDiskBufferStore.java and E-SP8 prior review docs/E-SP8-exo-short-drama-queue.md:148,154 | A local: app UI already derives effective disk buffer from completed ranges; earlier audit found local proxy is shared/external and did not verify concurrency | User explicitly supersedes the previous blanket route denial only for the post-full-cache serial branch. Does not authorize parallel, arbitrary loopback, or a proxy/source API mutation. |
| Applicability register | RFC9110/9111 are unchanged; this work adds no upstream dependency or proxy API. Upstream PR/issue/maintainer evidence for the opaque spring.jar implementation and academic/performance literature are inapplicable/unavailable. | The service task-isolation contract cannot be asserted. Do not claim parallel support. |

### Alternatives and chosen design
1. No change: exact current gate persists; latest logs show zero resolve attempts. Fails the request.
2. Unmodified concurrent workaround: ignore current route and resolve now; the Python wrapper can POST /player into a shared external helper while the current stream may still need it. Prior review and missing helper source leave that ownership unsafe; reject.
3. Chosen WebHTV adaptation: allow only Python VOD on the currently used exact loopback proxy origin when finite, nonlive, nonad, no pending seek, and strict contiguous app disk cache covers [currentPosition,duration]. Treat proven tail as safe runway in the existing policy; preserve actual-play thresholds, 30s freshness, attempt cap, identity, cancellation, traffic and memory gates. Then call the existing isolated Python playerContent once; it performs its normal /player task creation. A returned loopback candidate is same-origin RAW_ONLY foreground data: exact current proxy origin, no credentials/fragment/control endpoints, all selectable URLs bound to that origin; never mark PREPARED_TRANSPORT, probe local media, or enqueue a protected MediaSource. On cutover reuse the same raw Result via ordinary Source.fetch once. If full remainder is not cached by the existing start deadline, use normal cold foreground fallback. Do not enable parallel until the server exposes a verifiable independent-task/complete-state contract.

### Implementation plan and acceptance
1. RED tests: full remainder gate is false before exact contiguous end, true at/after duration, and false for range gaps, unknown duration, live/ad, seek pending. Confirm that a completed prefix alone cannot start the proxy resolver.
2. RED tests: proxy admission recognizes only HTTP 127.0.0.1 ports 5000–5009; local raw candidates must use that exact origin and safe result/flag rules; alternate loopback, credentials, fragments, control endpoints and mixed origins fail. Accepted candidate stays RAW_ONLY, never receives protected-media capability, and is single-use through ordinary foreground fetch.
3. Implement the smallest pure local-proxy/cache policy in player/exo, then wire NextEpisodePreload route gating and pass the current proxy origin only when the strict disk-cache gate is met. Preserve direct remote admission unchanged.
4. Wire SiteApi Python producer provenance for same-origin local result retention only; do not change Type4/direct-media guards or issue media probes to loopback. Distinguish proxy_waiting_current_disk_cache from unsupported route in diagnostics without outputting URLs/config/headers.
5. Validate dual-flavor Java + AndroidTest and targeted JVM. On the same formal source and 5561, confirm no resolver/no new proxy task while current remainder incomplete; after it becomes fully cached, exactly one resolver starts, a distinct proxy task appears, the predecessor remains playing without rebuffer, and next cutover consumes the raw result without a second playerContent call. Read-only status comparison must hash task IDs and never print proxy URLs/tokens. If status does not expose a distinct candidate task, report that boundary and retain serial/cold fallback.
6. Rollback by this one guarded commit/tag. No native, Lua, dependency, Gradle/plugin or user database/settings changes. No direct probe or generic loopback allowlist.

**Recovery anchor（本地代理串行预载）**：guard E-SP14-proxy-serial-preload active, base HEAD 88d7b8ffa0e76bdbbb275c3fa41b66f34202e95b, initial dirty0. Approved implementation is serialized full-remainder disk cache, not parallel. Current app uses formal package route; live evidence shows route denial before parser, disk-complete existing session and proxy status with two objects but no concurrency proof. Allowed files remain current guard scope only. No code edits yet. Next: RED full-cache predicate using existing completed ranges, then same-origin raw proxy policy; do not issue local /player from diagnostics.

### 串行准入前提复核：当前候选不可交付
- 独立review proxy-serial-review run1/3发现两项阻塞：PlaybackDiskBufferStore只保留历史成功时间区间，没有缓存span淘汰失效证据；当前PreCache每任务从缓冲端点后1250ms启动，且前台CacheDataSource禁用写缓存，零gap剩余覆盖不能从UI的2000ms容差推断。
- 真实缓存区间复核：reset后完成区间为9748–19748、70166–80166、81416–91416、92666–102666、103916–108368ms；区间有50418ms与1250ms空档。现有候选可能长期等待，历史完成时间也不足以保证不会重新请求当前代理。因此尽管定向JVM通过，禁止安装/提交/tag或声称代理预载已支持。
- 用户已确认保留加速代理、首版串行而非未证实并行。新证据只重开缓存覆盖定义，不重问已定的并行/保留代理决策。工具问答超时，等待用户选择是否按播放缓冲加实际保留磁盘覆盖，或扩展当前缓存调度补足真正完整磁盘缓存。UI的2秒间隙容差不是零网络证明；无论选择如何，实现仍须验证真实可读区间和缓存淘汰，不可直接以容差放行。
- 当前guard E-SP14-proxy-serial-preload active，代码与测试在声明Boundary内，尚未安装到5561正式包；正式包仍为已部署b9220e1a5a3d兼容版，未卸载、未清数据，代理不动。源码/测试阶段结果不构成同源设备验收。

### 真实保留字节覆盖与非破坏性代理任务（2026-12-03 16:04 UTC+8）
- 用户已选“播放缓冲＋实际磁盘缓存覆盖”，不再用历史时间区间或2秒容差作许可。LocalProxyPreloadPolicy现在只接受当前播放器已完整buffered-to-duration，或已确认progressive资源的内存连续读取前缀＋同cache key剩余真实CacheSpan文件至已知总字节长度的零缺口覆盖；逐span验证文件存在/长度，task运行时重查，LRU淘汰/索引残留/文件截断会撤销许可。manifest缓存不等于所选媒体缓存；重开的byte stream不能借前一stream内存前缀。新RED/Green文件/tmp/esp14-proxy-retained-coverage-{red,green}.log。PlaybackDiskBufferStore/PreCache/MediaSourceFactory仍无改动，先前计划的全局LRU observer与time-range补洞不再需要。
- 5561相同正式源受控回放证明route门已生效：先proxy_waiting_current_disk_cache零attempts，current buffered至108368ms后15:36:38.459才proxy_serial_resolving，worker10.742s后返回准备结果，前驱仍playing。该回放其后仅测试代码反射调用在非main线程失败；已修至main，未据此称完成。首次回放另外遇Android28缺String.lines方法，换成Arrays.stream(split)；不改生产API、不减断言。证据/tmp/esp14-proxy-live-api28.log。
- 已读实际部署helper artifact，JAR SHA256 13eb1b6ae4b9203f88564d4e98be830a73dc294a82588a2be537f79176160e67，DEX SHA256 0b2ed402036537f9347bcc470b760f4ebec228639a552472a685b8f42b55a2ad，focused dexdump/tmp/esp14-proxy-artifact-audit/classes.dexdump。serve121344、registerTask121260证明普通POST/player最终清掉/expire现存task；注册不fetch媒体。First GET/proxy在serveProxyTask11fb64发12byte remote probe后提供实际range，Range segments由createSegments11a7f4严格clamp requested extent。InputStream.close→releaseOnce117780→Runnable J105714→VideoStreamProxy.x120810→scope.cancelAll/executor.shutdownNow/thread.interrupt证明有限request可关闭，DELETE/task仅删除/expire，不等价I/O取消。
- 同artifact有POST/task/additional（serve1213f2/handler11bab4/registerAdditionalTask1211a8）：只替换同taskId，不清除其他task；这是可保持当前集代理/seek的接口事实，不是前台带宽并行许可。实现改为等当前覆盖完成后，先GET/version签名＋GET/status绑定确切current task；隔离worker暂时屏蔽仅_apply_local_proxy返回原远端Result（_localProxyConfig/client-proxy backend保持），再用随机独立taskId POST/task/additional。只对已核实单remote progressive Result构造同helper task。候选普通前台消费仍RAW_ONLY，副挂不丢。
- 非破坏性worker子任务run1/3已ready且停写，Lead读最终diff确认六参数Request兼容false、七参数bypassLocalProxyRewrite显式开关、Binder key同名；production Python helper仅temporarily覆盖instance hook并finally精确恢复，不改变init/extend/代理配置，不记录raw。Python17项green（/tmp/webhtv-worker-rewrite-green.log）；Java/真实worker编译待最终。
- 独立task adapter子任务run1/3在两新文件内实现GET/version/status、POST/task/additional、可取消的2MiB真实prefix CacheWriter及普通默认key复用、adopt/close清理；Lead核心只在warm>0和origin绑定完成后publish，失败/取消/过期/替换清理own task，不动current。首版仅progressive完整前缀预热，不宣称下载整部下一集。实际helper会根据任务设置并行取该单个next的range，但当前集已独立可播放；不允许提前并行两集。
- 时间收敛：最初12:15目标已明显失守，原因是初版缓存前提错误及实际helper注册会替换任务且不预热，直到获取DEX行为才有正确接缝。停止可选研究/原矩阵重复验证；现仅剩adapter自验收、集成编译/真实5561同源warm与cutover、必要回归及commit/tag。未提交。设备目前正式包是串行gate候选，但尚无非破坏性adapter，最终部署必须匹配完整代码并通过实机，不留旧实验当交付。

### 完整接缝集成与真实 CENC 场景（2026-12-03 16:46 UTC+8）
- adapter run1/3最终10项真实MockWebServer/Robolectric/SimpleCache绿（/tmp/esp14-proxy-task/final-green.log，7.667s）；除注册/签名/取消/adopt/不伤current，还用8MiB响应证明DEFAULT key前2MiB预热不会把正式LENGTH_UNSET读截成2MiB。Android不支持readNBytes问题及null format、extensionless manifest MIME均已修且没有放宽断言。
- Lead最终集成宿主（/tmp/esp14-proxy-complete-final-build.log）双端生产Java、AndroidTest及正式app/test构建均通过，110定向JVM=Mobile38+Leanback72均0失败/错误/跳过；其中local retainedCoverage绿、adapter10、API50、策略/one-use queue均通过。Python17项已独立通过。已有VideoDanmakuOwnershipTest多类一起跑的nativeSQLite UnsatisfiedLinkError在单类独立跑全部通过；该环境状态未改生产代码或weakening。
- 5561完整候选再次实际同源回放（/tmp/esp14-proxy-complete-live-pAdSk4/）缓存门过了，但adapter在Python启动前即拒绝；回放finally日志marker因滚动丢失而遮住了真实失败，已改为有界非抛错诊断收尾。读取真实CacheIndex只输出path shape，发现当前源实际为/cenc/<encoded task>/video.mp4，非普通/proxy。因此run1普通流adapter不可作为此源交付，未commit/tag。
- 精确DEX补证：parseCencMediaFragment11c924识别远端URL#hg-cenc=<URL-safe-base64 JSON>，spade_a为必需独立解密参数，可选audio/audio_spade_a。registerCencMediaProxy11e5f0通过TaskRegistration.cencSpadeA＋submitAdditionalTask保留旧任务，输出/cenc/<base64url(taskId)>/video.mp4；serveCencMedia11f1f4依据中间token解码ID并使用既有cencReader。更正先前泛化结论：普通/player分支clear旧tasks，但CENC/player现有路径本来就是additional；不能以普通路由注册过程描述CENC。本任务不解密或改变native，只正确传递后继独立参数、采用同款helper decrypt入口。
- adapter run2/3仍同两文件：增加taskIdFor对exact/proxy或/cenc路径识别；当前status选decodedcurrent，source fragment严格解析后继参数，additional只注册随机新ID与cencSpadeA，warm访问自己的cenc decrypted URI，拒绝无效fragment/非空audio而不是丢失双流。Lead已给出精确方法证据，保持正式Task/next当前归属/可取消2MiB、本地sidecars、neverprotected规则。新最终差异/green待回报；不宣称所有CENC/double-stream支持。

### CENC最终接线后的拒绝定位与许可撤销（2026-12-03 17:12 UTC+8）
- adapter run2/3已ready停写，14项green（/tmp/esp14-proxy-task/cenc-final-green.log），确实把#hg-cenc携带的successor.spade_a送到additional，再输出fragment-free /cenc/<encoded UUID>/video.mp4；8MiB读回证明cache前缀不是媒体总长度。Lead审阅撤回“播放URI必须保留fragment”的误判，原policy fragment拒绝不变。双端Java/AndroidTest/正式APK及114定向JVM（Mobile38/Leanback76）通过 /tmp/esp14-proxy-cenc-final-build.log。
- CENC真实同源回放仍未过：首轮（/tmp/esp14-proxy-cenc-live-uReEE2/）worker resolved但无可用候选。补固定阶段/枚举到持久日志后（/tmp/esp14-proxy-cenc-stage.log）精确定位register_task失败；verify_helper偶尔因任务已不存在拒绝，不能作为放松身份的理由。尚无proxy_media_warmed，未宣称预载成功。adapter run3/3同两文件只补可脱敏的固定拒因枚举/HTTP状态/路径不匹配分类，不扩大行为；Lead source-shape诊断仅布尔字段/sidecar数量，不输raw、URL、fragmenttoken、header。
- 独立core review run1发现prefix-only Coverage会在byte stream重开/reset后至下一tick仍有效；已用实际snapshot字段构造RED后添加stream token/session generation/continuity/position/total即时复核。/tmp/esp14-proxy-prefix-revocation/{red,green}.log为10tests红1→10绿；review run2确认修复、无新阻塞。真正whole-resource retained disk或native buffered-to-duration不依赖tracker，原有路径不变。
- 此阶段没有native/Lua/依赖更动，正式包是当前待验收候选且用户数据仍在。禁止commit/tag或成功交付直到actual same source出现真实warm bytes、独立current/next tasks和一发取址切集。

### 同源自然／手动验收与最终收敛（2026-12-03，UTC+8）

本节取代353–441行的阶段性设计和未验收状态；上文保留为调查历史，不再代表最终调用流程或当前阻塞。

- **已定契约：**用户选择“播放缓冲＋实际仍保留的磁盘缓存覆盖”；只在当前有限Exo VOD剩余部分可独立连续读取后，才启动下一集代理解析与媒体预热。不用历史时间journal、不合并真实缺口，不开放两集争用上游的提前并行。当前stream重新打开、session变化、prefix连续性失效、文件截断／淘汰会撤销相应许可；原生buffered-to-duration与whole-resource retained disk有各自证明，不借旧prefix。
- **最终流程：**验证确切loopback helper的/version签名和/status当前task；隔离Python仅临时屏蔽_apply_local_proxy，保留原playerContent取址语义并在finally还原；用随机独立taskId调用/task/additional，不调用会清旧任务的普通/player。CENC传递下一集自己的spade_a到既有解密入口；候选保留字幕、弹幕，普通Source.fetch前台消费一次，始终RAW_ONLY，不获PREPARED_TRANSPORT或媒体直排资格。
- **注册失败的实证修正：**同源独立注册和预热可成功，而完整流程间隔十余秒后快速CONTROL_IO；本地helper闲置连接不可复用。适配器使用无空闲连接池、不自动重试，特别不重试可能重复创建任务的POST。控制请求仍5秒；冷CENC媒体索引读取独立25秒上限，并受raw接收起算30秒新鲜度与实时许可取消约束。
- **自然连播有效期修正：**2MiB预热曾消耗多数30秒窗口，手动可消费但自然到EOF前已过期。没有重置created或延长TTL；本串行路径改为64KiB启动前缀，adapter通用接口2MiB上限不变；晚期重新取址最多一次，仍验证后继独立参数。helper可能另取文件头／尾部CENC索引，因此64KiB／2MiB只约束应用接收的媒体缓存前缀，不代表代理上游流量上限，也不宣称整集下载完成。

#### 最终已保存验证（不重复无关昂贵矩阵）

| Evidence | Result / acceptance |
| --- | --- |
| /tmp/esp14-proxy-natural-prefix-build.log，18:37 | 双端arm64 Java、Leanback AndroidTest及正常正式app/test APK构建通过，排除CMake配置／编译。 |
| /tmp/esp14-proxy-closure-regressions.log，18:44与对应JUnit XML | 119项定向JVM、0失败／错误／跳过：Mobile39（AutoPreloadPolicy22、NextEpisodePolicy7、LocalProxyPreloadPolicy10）；Leanback80（LocalProxyPreloadTask18、ExtensionlessMp4Preload50、VodEpisodeQueueExplicit12）。覆盖缺口、截断、淘汰、stream即时撤销、任务取消／接管、CENC后继参数、前缀不截断正式全长读取。 |
| /tmp/webhtv-worker-rewrite-green.log | Python17项通过；hook只在专用worker调用期替换，异常也还原，正常前台不变。 |
| /tmp/esp14-proxy-natural-prefix-live.log，18:40–18:42，5561正式包原站源第5集 | OK(1 test)。先proxy_waiting_current_disk_cache且attempts0；当前buffered-to-duration后才解析，早期warm65536bytes。片尾前只刷新一次，再warm65536；自然fallback_reuse_result，rawAge12393ms、attempts2。实际后继playing与episode身份、当前／next独立task保留、前驱0次rebuffer均有断言，不是仅观察成功日志。 |
| /tmp/esp14-proxy-final-manual-prefix-live.log，18:46–18:47，同一正式源 | OK(1 test)。warm65536bytes，准备后手动下一集fallback_reuse_result；总共1次解析、前驱0次rebuffer，两task均保留，后继以实际候选URI播放。增量journal无gap/reset，避免旧marker被滚动覆盖而漏计解析。 |
| 18:39安装候选＋19时接续只读校验 | com.fongmi.android.tv正常包lastUpdateTime=2026-12-03 18:39:28；UID/首次安装与用户数据保留。设备base.apk与当次本地APK SHA256均4fed7800ae07dff8b45e7ce80794943dedcdffb2f5e923e5e941ceb503530de6；不是adaptiveproof替代同源验收。 |

#### 终审发现与路由

- Lead发现成功fallback_reuse_result之后仍出现result_rejected/DESTINATION_SHAPE：SiteApi.playerContent先执行远端raw规则、记录loopback形状拒因，随后OR认可同代理候选。独立终审已确认是误导日志，不是播放拒绝。用现有真实API消费测试补DebugLogStore断言，/tmp/esp14-proxy-accepted-log/red.log明确1项失败；只调整同一布尔并集的短路顺序，先认可已绑定的本地来源，green.log为run1/failures0，真实不合格候选仍走原校验。受影响API50项（0失败／错误／跳过）、双端Java、正式app/test APK最终构建已通过，/tmp/esp14-proxy-accepted-log/final-build.log为BUILD SUCCESSFUL（66秒）；不重复同源播放矩阵。
- 独立只读终审proxy-final-review run1/3进行中；不让子代理改生产文件、不以报告代替Lead验收。缓存许可旧代次复用风险已在前述core review修复并回归，最终只接受无未路由阻塞的状态。
- 本次15个任务改动均属于同一active guard；initial dirty0，无保护中的用户改动。未改native、Lua、依赖、锁文件、构建脚本、既有代理实现；libexo_dovi_renderer.so实读SHA256仍为ebf44244b58a43e279a5095dd9c9ed0826e8038faa50e4dde7d749c14a282102。
- 能力边界：本次支持实际已核实的progressive及单流CENC helper任务；manifest、双流audio、无法确认的helper／缓存覆盖仍走普通切集回退。不承诺所有第三方代理、任意本地地址或下一集整集缓存；未推送远端。回滚以此guard的单个原子提交为单位，基线88d7b8ffa0e76bdbbb275c3fa41b66f34202e95b，不卸载或清数据。

- **最终正式包部署（19:24:46）：**日志误报修正APK包名com.fongmi.android.tv、唯一ABI arm64-v8a；签名SHA256仍32d245c5deda22a35c7a0b7cbecfc5d0c9eee62d5b56b53a7473467c4cd8df2e。adb install -r -t返回Success，UID10148、firstInstallTime=2026-12-02 21:11:09未变，无卸载／清数据；设备base.apk与最终本地APK SHA256均db506f9e4f8879c3e79b3de945c55f2e1e0a212b0905349f045bb94aab3d91d0，HomeActivity启动Status ok（6198ms）。证据在/tmp/esp14-proxy-accepted-log/{install.log,package-before.txt,package-after.txt,installed.sha256,local.sha256,launch.log}。这次仅纠正诊断短路次序，不重新宣称跑过同源矩阵；同源播放证据来自18:42／18:47已验收版本。

**Recovery anchor（最终验收）**：guard E-SP14-proxy-serial-preload，基线88d7b8ffa0e76bdbbb275c3fa41b66f34202e95b，initial dirty0。实际源自然／手动串行预载、119 JVM、17 Python、最终API50项及双端APK构建均已验收；误导日志红绿修复，无端侧功能阻塞。正式包19:24原位更新、数据不变，设备／APK哈希一致并成功启动。终审proxy-final-review结论status: ready/no blockers。唯一后续动作：task_guard finish提交本阶段并创建本地annotated recovery标签；不推送、不清数据。

## 代理源结果诊断措辞补正（2026-12-03 19:54 UTC+8）

- 用户报告仍显示预载失败后，只读读取5561正式包在19:35–19:36的滚动日志。该轮序列为：19:35:55 `RAW_ONLY_QUEUE_INELIGIBLE` → 随后`proxy_media_warmed bytes=65536` → 结果就绪；19:36:18晚期刷新再预热65536 bytes；19:36:31 `fallback_reuse_result`；19:36:32后继首帧（接用至首帧约1.17秒）。因此在这次已采样日志里，`RAW_ONLY_QUEUE_INELIGIBLE`是中间的远端源结果不适合直接入受保护队列，并不表示它未被保留：这个代理兼容流程本来就需要把该结果传给独立代理任务注册。
- 根因已由 `SiteApi.preloadPythonPlayer()`分支确认：对Python来源的排队资格检查无论`localProxyOrigin`是否存在都记录相同“拒绝”reason；本地代理源结果随后实际会进入helper注册，注册后的raw候选仍仅供普通前台消费。该reason在语义上真实表达“不能直接queue”，但作为整个候选的状态容易误导为“预载失败”。
- 修正：本地代理路径改记`actor=prepare phase=proxy_source_result_retained purpose=proxy_registration`，明确处于代理注册中间态；非代理RAW_ONLY候选仍保留原`result_rejected reason=RAW_ONLY_QUEUE_INELIGIBLE`拒绝诊断。没有改变地址校验、队列资格、结果身份／TTL、缓存字节、网络请求、所有权、取消或正常前台回退行为。
- 红绿证据：新增`proxySourceResultIsRetainedForRegistrationNotRejectedAsPlaybackCandidate`，分别断言本地代理分支发保留状态且不发拒绝，普通来源保留拒绝原因。无实现时在缺少分流函数处RED：`/tmp/esp14-proxy-raw-diagnostic/red.log` `run=1, failures=1`；实现后 GREEN：`green.log` `run=1, failures=0`，编译无warning/error。最终APK构建与原位部署待本次完整收尾。
- 边界：本次修复针对误导日志，不声称将下一个文件完整下载到磁盘。实际缓存仍是上一已验收方案的64KiB启动前缀，并在切集后由普通媒体请求继续读取；19:36记录的后继首帧来自真实同源日志。更大范围预读会改变网络／缓存消耗，不属于本次措辞修正，也没有在本轮实证开启。

- **本次最终验证：**`/tmp/esp14-proxy-raw-diagnostic/green.log`为新增分流测试`run=1, failures=0`；`final-build.log`中Mobile/Leanback Java及Leanback AndroidTest编译、API回归`51 tests, 0 failures/errors/skips`、正式APK构建均通过（Gradle `BUILD SUCCESSFUL in 1m 3s`）。`red.log`先以缺少分流helper按预期失败。非代理Raw-only原有`RAW_ONLY_QUEUE_INELIGIBLE`保持不变。
- **本次正式部署：**5561 `com.fongmi.android.tv`同签名原位更新，`adb install -r -t` Success；UID10148、firstInstallTime 2026-12-02 21:11:09保持不变，未卸载／清数据；lastUpdateTime 2026-12-03 20:00:55。设备与本地APK SHA256相同：`ccd620bb6d0b8302f95f7da0e55dbb76eeab7226e4d4de2e659fe860b3fb7f4a`；HomeActivity Status ok。证据：`/tmp/esp14-proxy-raw-diagnostic/{final-build.log,local.sha256,installed.sha256,package-before.txt,package-after.txt,install.log,launch.log}`。此次只改诊断，未重新播放同源短剧；前一次同源实际切集和首帧证据见本E-SP14记录及设备日志目录`/tmp/esp14-proxy-user-failure-XTTmw8/`。
- **范围边界：**日志现区分“源结果保留供代理注册”和真正“队列候选不合格”。这不改变64KiB预热策略；不是整集离线缓存保证，前次日志显示候选接用后约1.17秒出现下一集首帧。网络、缓存占用和起播体验未因本次诊断改动。

**Recovery anchor（诊断补正已验收）**：代理注册前日志状态改为`proxy_source_result_retained purpose=proxy_registration`，普通Raw-only仍保留明确队列拒因；API51项、双端Java/AndroidTest编译、正式APK构建通过，5561原位更新且数据／签名／APK SHA256核对通过，启动正常。代码提交`45f2db1eacbf87cce6d6edcf6eedcf064cf64655`，恢复标签`recovery/E-SP14-proxy-raw-diagnostic/20261203200256-45f2db1eacbf`。本诊断修正不改变64KiB预热范围，也未重跑同源切集；先前同源自然／手动结果仍按原记录引用。唯一后续动作：保存本提交及标签引用的文档闭环，然后交付。

## 代理切集冷准备与同播放器队列接缝（2026-12-03，用户确认实际症状）

- 用户明确确认失败现象是“下一集仍要明显加载／黑屏等待”。此前提出的“64KiB不够→整集缓存”方案现判为错误假设：完整缓存字节并不自动消除冷播放器prepare，未写生产代码、未落到设备。
- 5561诊断修正版正式包仍为20:00:55版本；新源样本证据 /tmp/esp14-proxy-failure-latest-L5GyDq/。时间线：20:07:48.335前驱ENDED；48.456 fallback_reuse_result；48.792新的普通播放request；48.800–48.997等local proxy ready；49.021 prepare；49.120发Range bytes=65536-；49.168返回206且总长度12602048；49.519 tracks；49.641视频decoder初始化10ms；49.864首帧；49.945 READY。ENDED至首帧1,529ms、普通prepare至首帧843ms，此外有197ms helper readiness wait。HTTP日志只有headers到达时刻；不能把剩余843ms全归给网络，也不能只归给decoder初始化。
- NextEpisodePreload.java:约139、208当前将local proxy排除protected queue；SiteApi.java:802–815绑定后的raw结果保持RAW_ONLY；SiteApi.prepareExoPlaylistResult()拒绝RAW_ONLY；远端prepared媒体仍由SiteApi.java:948–1005拒绝loopback；VideoActivity在EOF消费raw时走普通播放；PlayerManager.java:482–493 Exo队列要求普通remote prepared media、MPV queue另有transport；ExoPlayerEngine.java:198–218现有安全queue会向同一player addMediaSource()并提前5秒预载，转场使用seekToDefaultPosition(1)及commitVodPlaylistItem()，避免普通重新start。
- 接受只读review proxy-cutover-latency status hand_back（run1/3，0编辑/测试），指出当前短路由和不能“仅删proxyOrigin判断”：Exo需一个新的、窄scope代理媒体lease。
- 直接检查确认手交的两个合同边界：app/src/main/java/com/fongmi/android/tv/ui/player/ShortDramaQueueCoordinator.java:67–74只接受当前generation中精确相邻episode，且ResolvedItem要求HTTP(S)；它本身不排斥本地HTTP，也不泄露网络权限。app/src/main/java/com/fongmi/android/tv/player/PlayerManager.java:482–493把普通Exo结果交给engine.appendVodPlaylistItem，该参数仅允许带远程PREPARED_TRANSPORT；要支持代理需新增typed Exo lease overload，而不是设置remote标记。ExoPlayerEngine.java:198–219、230–285、296–309提供同player插入、自然/手动advance、commit、cancel生命周期；MediaSourceFactory.java:343–360、948–1005保护远程prepared transport，loopback继续拒绝。VodEpisodeQueue.java:135–190、453–493、516–553在插入前检查scope，负责pending/cancel/transition/commit；应消费typed lease并有确定取消语义。Coordinator无需修改。

### 已选窄修复（不采用整集下载）
- 复用现有Exo同播放器5秒预载，只让本轮已校验的当前代理raw candidate生成新型LocalProxyQueueLease。Lease绑定具体helper签名对应的origin、taskId、唯一playbackUrl、candidate identity和session/queue generation。只能给精确同一media URI发Range GET；不允许localhost其他路径、变体地址、loopback端点、跨origin重定向、应用cookie/auth header。远程PREPARED_TRANSPORT和checkPreparedDataSpec完全不放宽。
- LocalProxyPreloadTask继续拥有新注册helper task。lease在queued阶段同时要求当前剩余range证明实时有效、正确predecessor/session仍运行及raw freshness；queued I/O被取消不能删除raw候选的helper task，以便原普通前台fallback尚可用。Exo承接队列后通过强类型边界持有lease；同player commit时lease升级为active-playback owner（已transition后不再要求predecessor尾部cache proof），播放结束／换媒体／engine release关闭自己的lease和task。队列被取消/拒绝只取消queued requests，不删除还要供普通fallback使用的候选任务。
- Subtitle/danmaku仍从同一Result构建 MediaItem/PlaySpec；manifest、DRM、二次解析、多变体、CENC双流及不支持容器仍走普通切集。MPV path保持既有表现。首版不新增整集缓存；64KiB前缀仅为既有快速启动缓存，不作为延迟优化的唯一成功依据。
- Alternatives: (a) no change/只扩cache：保留20:07已测到的cold prepare，全文件落盘增加网络和缓存压力但无证据证明会消除进程prepare；不采纳。(b) 把结果直接remote PREPARED、放开generic loopback：违反现有安全门；拒绝。(c) 新建精确helper lease并接入现有Exo native queue：复用同一player、仅最小来源特权、明确取消/转正生命周期；选此路线。
- 预计边界：LocalProxyPreloadTask.java、SiteApi.java、NextEpisodePreload.java、VodEpisodeQueue.java、ExoPlayerEngine.java、ExoUtil.java、MediaSourceFactory.java、PlayerManager.java；测试LocalProxyPreloadTaskTest.java、ExtensionlessMp4PreloadTest.java、VodEpisodeQueueExplicitTest.java、ExoPreparedVodAdvanceTest.java、现有NextEpisodeMediaSourceDeviceTest.java。Coordinator保持只读，无接口扩展。若实现review证明还要扩更多文件，先停下收敛边界。
- Acceptance: 单测验证精确URL/origin/身份/headers、非代理结果仍被remote guard拒绝、queued cancel保留fallback但取消请求、activate仅精确task、replace/release只清理own task；同device/same-source/setting测试必须在EOF前观测queue phase=queued和播放器item count2，manual与natural均transition同一player；成功路线上不能有fallback_reuse_result或下一次前台解析；缓存tail撤销/过期/seek/abort后不得继续queued读取或更换current task。主要产品性能信号为同设备“最后前驱呈现帧→第一后继呈现帧”时间，不用ENDED-to-first-frame单独代替visual black gap，记录prepare/first-frame/queue logs以定位。候选需重复3次，报告median/range并与可用的20:07单次baseline明确区分，不承诺零黑帧。
- Rollback: 一个代码commit/tag，仅回退Exo queue lease stage；前序串行解析、safe local task adapter和ordinary fallback保留。native/Lua/dependency/plugin/build scripts不变，不清数据、不卸载既有代理。

### 同播放器租约接线与首轮复验（2026-12-03 21:56 UTC+8）
- 已实现8生产文件的窄接口：LocalProxyPreloadTask.QueueLease独立于remote PREPARED；SiteApi只有实际拥有task且原raw匹配时可提供queue Result/typed lease；NextEpisodePreload用现有候选身份和前驱实际cache proof控制queued读取；PlayerManager/ExoEngine通过typed lease overload进入相同Exo playlist；MediaSourceFactory只允许精确main URI或declared remote subtitles，源header/cookie不传给helper。Coordinator邻接/generation校验保持不变。
- 旧guard文档checkpoint提交4117daa0fa80031cb5e6bf33282ce426b85b8519已完成；本实施guard E-SP14-proxy-queue-handoff从该提交开始、initialdirty0。上文full-media-cache仅是被撤回的假设，不实施整集拷贝。
- 首轮任务回归22项绿色；API52、queue12、engine17分别独立运行通过。Gradle第一轮仅AndroidTest assertSame缺static import，已用全限定名修正；第二轮73秒构建绿色。新增字幕取消回归先RED（缺owner seam）再GREEN，lease.sidecarCalls纳入相同取消集合，保留remote URL guard及declared URI集合。
- 独立proxy-queue-review运行1/3和2/3均runtime failed无报告；继续同会话run3/3得到status blocked：activate可能绕过queuedPermission=false。Lead用invalidatedQueuedLeaseCannotActivateOrReenableItsCancelledIo复现RED（run1/failures1），再在activate中要求isCurrent()，GREEN run1/failures0。关闭/采用状态不能复活、active lease超出前驱TTL的合法生命周期保持。该brief三次已用完，不追加子审阅；Lead按Lead-Core修正并验收，发现的阻塞不带病交付。
- 最终隔离app/test构建55秒绿色（/tmp/esp14-proxy-queue-runtime/proof-build.log），119 JVM=Mobile29（engine19＋policy10）/Leanback90（task26＋API52＋queue12），无failure/error/skip；包含精确本地queued spec不走cold start、不相关spec不能借lease启动。APK com.fongmi.android.tv.adaptiveproof，arm64-v8a，SHA256157a145837b9178513700560326369595aaf6917c6b5bda9a0af90e72526204a。仅安装隔离app/test，正式包20:00:55版本、UID10148和首次安装不变。
- 同源隔离配置从正式包只读snapshot复制到proof；sqlite quick_check=ok，proof DB/prefs SHA256与snapshot一致，source-cache只有同一部署Python脚本。未删正式DB/prefs/cache，不对正式app强停。Android exec-out不会传tar stdin，已取消该阻塞任务并使用shell -T；tar无法还原host UID，但内容与proof ownership哈希已检查，没有重复修改正式数据。
- 未改的正式包Baseline natural第1次录屏测试失败在“同源READY”门，2次Python弹幕请求timeout拖长前台resolve，30秒测试时限在source准备中到期；没有有效转场、不得用这段视频说性能提高。设备测试仅把前台resolve＋READY等待改为60秒（不改生产timeout/gate），最终instrument仍必须真正READY和从0开始。候选首条manual同源隔离录屏/queue测试现在运行，源第6集；必须在片尾前count2且native/explicit接管，不得fallback_reuse_result。
- 官方PreloadConfiguration网页此次访问超时，记录为不可用而不是已读成功；可依据已锁定Media3 commit e3e922d5c01bc0b564849940fe589daf37360d15、现有ExoPlayerEngine 5,000,000us PreloadConfiguration及过去queue设备验证作为既有标准。新变化是App能力/所有权接缝，不改依赖/native算法；性能仍需实际视频，不以API文档代替证明。

### 手动同源run1失败的具体接缝修正（2026-12-03 22:16 UTC+8）
- manual-1隔离源录屏已回收，但验收失败：21:59:08.796已queue phase=queued，09.645原resolve policy_denied，09.648队列detached_waiting_foreground；09.819手动draft被reserve，随后DELETE任务及fallback_no_result，10–11秒重新cold prepare。证据 /tmp/esp14-proxy-queue-runtime/candidate-manual-1.log/.mp4与manual-failure-webhtv-debug-log.txt*。queued不等于成功，不引用这次为低延迟证据。
- 第一真实根因：tick把MEDIA3队列自己注册的traffic reservation当作新resolver竞争，令foregroundAdmitted=false并撤销local queue许可。修正只将健康前驱许可从新resolution traffic arbitration中分离；sample.resolutionAllowed仍保留traffic仲裁，不再另发背景解析。真实tick的queuedMedia3TrafficDoesNotRevokeTheHealthyProxyPredecessor红测通过Media3 reservation触发预期断言失败，GREEN通过；使用合法trace id，未修改production traffic API。
- 第二真实根因：takePlaylistResult()调用clearResolved()时释放heldRaw并关闭原helper，尚未交给explicit queue。新增localRawTransferred/localQueueAttached区分raw保留权、draft claim和engine实际接纳。reserve转移而不是release，unused claim才释放own task；新explicit local projection必须先append同player队列才能advance，不走remote PreparedTransport或cold start。reservingLocalDraftTransfersRawTaskInsteadOfDeletingIt先RED（task.closed），修正后GREEN，断言unused release只剩current task。
- proof-fix2-build.log于22:13前后完成：双端Java/AndroidTest/隔离app/test及121项定向JVM（Mobile29＋Leanback92）通过；不重复未改变的native/全ABI。第二次manual实际回放已派发，输出candidate-manual-2.log/.mp4；第1次失败已消费manual验收run1，当前run2/3。正式包仍20:00:55，未覆盖。
- 最初时间目标已因已实证的queue自取消与draft早释放竞态超出；可选研究／无关测试停下。现在只收敛这两个调用链并复验自然／手动和画面，不把失败测试改为宽松成功，也不扩cache或native。

### 接受转场但未READY的寿命接缝（2026-12-03 22:39 UTC+8）
- manual-2在队列前失败：同helper URI前次Cache metadata=10,242,988bytes，本次helper响应total=7,766,657；EOF重复读消失尾部。只对adaptiveproof重置明确核对的cache/exo和proof-only起播position=0的DB snapshot，哈希确认；正式DB/prefs/cache不改，失败不作为queue成绩。
- manual-3前驱独立buffered/queued且22:23:26.191 explicit_next_accepted，但后继BUFFERING/isPlaying=false撤销仍依赖前驱的queue许可；VodEpisodeQueue等READY才commit/activate，阻止了达成READY的媒体读取。22:23:29.780 PreparedTransportRefused后通用格式retry误重播前驱，视频录下加载等待；不删断言、不声称成功。
- 新增accepted-transition phase：beginTransition必须在旧queued许可有效时绑定精确mediaId，并检查新鲜raw/session/system handoff许可；后继BUFFERING时只按独立handoff许可读，不再要求旧前驱playing。task暂缓raw-owner close，取消/过期仍关I/O和own task；activate必须有效，不能复活失效候选。acceptedTransitionCanFinishBufferingButCannotOutliveItsFreshHandoffPermission先RED缺接口后GREEN，断言handoff读取/close延迟/freshfalse拒绝转正/DELETE仅current保留。
- delta review run1/3 clean hand_back两项具体问题已确认：rebuild删active helper后重启同URI（P1）；failed explicit commit/stale owner拿走pending不detach（P2）。修正保留same-media rebuild active lease，真正replace/release才清理；terminal pending exits统一cancelEntry。failedExplicitCommitDetachesTransferredLocalDraft RED→GREEN；真实VideoActivity fallback只reset/onRefresh，不自动adopt该raw，原leak成立。
- active媒体不能沿用25秒speculative total call deadline：queuedMediaHasAStallTimeoutWithoutAWholePlaybackDeadline RED25,000,000,000ns→GREEN0。独立queueClient保持finite socket read timeout、lease checks/cancel，预热mediaClient仍25秒。task30/queue13/engine19宿主测试绿；proxy-handoff-build.log最终双端Java/测试/app-test73秒通过。
- 当前冻结生产源，暖续delta review run2/3审阅新变化。设备验收需真实后继样本prebuffered，不是count2即成功；日志加manual_transition_requested以定位视频。原manual3未通过，不能靠重命名逃避失败；新seam是fresh pending owner，每次额外复测须有相关代码修正或前次环境失效的证据。

### native预载观测与同媒体硬解恢复复核（2026-12-03 22:55 UTC+8）
- fresh-handoff manual首测未通过“后继已prebuffer”断言，但该断言用了错误的getTotalBufferedDuration。已通过锁定Media3字节码确认：该值由getLoadingPeriod()计算，预载池用独立getPreloadingPeriod()，两者不合并。因此不据此认定预载失败，也不删除实际样本gate；AndroidTest通过ExoPlayer.createMessage在playback线程读取精确后继period的prepared及getBufferedPositionUs，必须至少2,000,000us或EOS，不依赖列表count2。仅测试使用锁定实现的反射，无production/native依赖变化。证据 /tmp/esp14-proxy-queue-runtime/pinned-native-preload-bytecode.txt。
- delta review run2/3确认P1剩余硬解retry：PlayerManager.retryHardDecodeSwitch调用engine.release然后buildEngine重启同target URI，仍删除active own-task。修正仅Exo分支走已有engine.rebuild(listener)；非Exo release/build不变。真实helper owner＋RecordingExo routing回归sameMediaHardDecoderRetryRebuildsWithoutReleasingTheHelperOwner先RED缺新seam后GREEN（rebuild1/release0、helper保留、终止释放只删own task）。来源 /tmp/esp14-proxy-queue-core/hard-retry-{red,green}.log；不声称已注入真机硬解失败。
- 暖续原delta review run3/3审阅该最终修正；生产源冻结。新proof-native-period-build后台构建中；之前125项JVM/双端通过只对应前一版本，不冒充本次最终构建。设备正式包仍20:00:55、未覆盖；隔离包样本所有失败证据保留。完成仍要求actual先预载、native或explicit业务commit、无cold fallback及真实画面黑屏改善。

### 原站源内存撤销与播放器替换边界（2026-12-03 23:30 UTC+8）
- native-period-manual在注册任务前退出（尚无queued）：22:59:16.204系统trimMemory=5，内存策略moderate，16.211 preloadPaused=true、cooldown30s，16.504 PERMISSION_LOST；原集仍缓冲到片尾且raw接收仅约300ms。这是确切内存保护撤销，必须保留，不能为了测量放开moderate保护或凭系统可用内存猜测安全。证据native-period-webhtv-debug-log.txt*。
- delta review最后run3/3指出切换到另一个player仍release old owner然后用同一dead helper URL重播。按当前已有接口，SiteApi仅对其mint的local queue Result保留原prepared source身份（弱键，不授予remote PREPARED）；fresh resolve以original key/flag/id、目标player执行。PlayerManager在释放后且旧spec被识别为owned queue结果时转fresh resolve，不再用dead URI；回调同时验证prepareSeq/expected spec/expected engine，避免迟到结果改后继。switchedPlayerResolvesTheOriginalEpisodeNotTheDeletedProxyUri先RED缺接口后GREEN：已删old task后实际API GET携带原episode ID，返回新remote结果，不是proxy URI；原task仅DELETE一次。
- 添加固定枚举proxy_queue_read_refused诊断，不打印URL、header或origin token，用于精确定位real queued open/read permission；这不是日志改名“修好”，未验收前不得交付。之前没有队列读错误就猜带宽/prepare的做法停止。
- 为缩短故障回路，新设备夹具ownedProxyLeasePreloadsNativePeriodAndAdvancesSamePlayer只使用现有生成短MP4和端口5009的独立fixture helper，不触碰原正式helper；真实Exo engine/current→typed lease successor，必须播放线程检测2秒native样本，然后commit同player。这只验证机制，不能替代同源画面门。当前proof-compact-build.log后台构建；fixture currentMp4赋值已修，避免404误验。

### native回路通过、最终画面门与重叠切换修正（2026-12-03 23:57 UTC+8）
- 短native夹具已通过 /tmp/esp14-proxy-queue-runtime/compact-native-2.log，OK(1 test)、1.483秒；对真实Exo预载池按精确UID检查2秒样本并commit同player。首测失败是漏查已完成的preloadPriorityList；getPreloadingPeriod只代表仍在加载的项。修正仅测试观测，生产算法不变。
- 原站源natural-native-1已经queued→native_transition且无fallback_reuse_result，OK1；但录像后继不足3秒，不能把content black0.240s或业务日志单独算visual latency pass。测试已要求后继playing≥3,000ms才返回，确保录下实际接棒后的画面；未删2秒native样本gate。原源manual observed period未达2秒，仍未验收；测试只将观察期限限定在当前remaining minus1秒（max20秒），到EOF前仍不达标必须失败。
- 最终switch-refresh review run1/3另确认P2：第二次切换空replacement player的position=0/repeat=false覆盖第一次保存值。真实manager调用refreshLocalProxyForPlayerSwitch两次的RED120000→0已复现；仅当!pendingSwitchRestore时设置续播参数，GREEN保留120000/1.5/repeattrue。Callback seq/spec/engine guards不变；review暖续run2/3核对该修正。
- 最终构建proof-final-overlap-build.log运行中；此前compact build127项JVM（Mobile29，Leanback98）有0失败证据；本次额外重叠切换测试不能预先算最终绿。临时目录空间不足时只删除已校验路径的8个过时隔离APK副本，sha256先存superseded-apk-hashes.txt；baseline/current proof APK、所有测试日志与视频均保留，用户与正式数据不动。

### 最终源码冻结与128项回归（2026-12-04 00:01 UTC+8）
- player-switch-refresh审阅run2/3 status ready，最后P2重叠switch已确认修复：只有首次pendingSwitchRestore初始化position/speed/repeat；后续空replacement不得覆盖。Async成功/失败仍同时检查prepareSeq/spec/engine。此前该审阅run1 request changes，named风险已真实RED/GREEN路由，不留未处理项。
- proof-final-overlap-build.log BUILD SUCCESSFUL 1m53s，最终128项JVM=Mobile29（engine19＋policy10）/Leanback99（task33＋API53＋queue13）0failure/error/skip；双端Java、AndroidTest和proof app/test包通过。candidate-final-proof.apk SHA256ea67c9d76968a7a204894e46d65a1a2cf22412cbddaf3803d163cde20d647270；本轮生产源码冻结。
- 最新短native-loop compact-native-2已OK1；原源natural-native-1路径OK1/no raw fallback，但video尾部不足且不能用content black场景推断黑屏间隔。设备测试已仅延长“后继playing≥3秒”保留录屏，不改生产播放延时；2秒样本门仍在。最终manual-1用当前source/same第6集和精确native pool UID观测，正在录制，候选只更新隔离包。
- 最初总工时目标严重滑移来自可复现的新queue lease生命周期与原测试观测不足，不再做可选扩展。只收取最终manual/natural视频，验证无cold fallback及实际画面间隔；通过后原位正式部署与原子commit/tag，未通过不交付。

### 最新快切门仍未满足，转为精确native读状态（2026-12-04 01:20 UTC+8）
- 最终manual-1发生trimMemory5/moderate preloadPaused，注册PERMISSION_LOST，未排队；保护保留。为了减少录屏负担，测试用instrument status事件通知host，native2秒样本已ready才开启40秒录屏并以test-owned ack继续；不是sleep/poll等待，也不修改production内存策略。
- short-manual-1第5集早期raw在片尾前52秒完成但普通30秒startBy不允许自然排队；晚期解析错误地用prefix-only timing把lead缩为约17.8秒。记录NextEpisodePreload.recordResolutionTiming：local proxy native queue不使用只有resolve＋64KiB的“准备”时间缩短既有27秒默认lead；direct adaptive不变，RED/GREEN行为测分别REFRESH/WAIT。这并未被证明为全部根因，不把这一调整称为修好。
- proof-native-window-build最终129项JVM=Mobile29＋Leanback100通过（2m54s），f67c3f896750d3253315474be884b61e3caee1245160edaf3675f5a6f715c87d proof安装后native-window-manual-1第6集仍失败：queued后片尾前只buffer975238us，门槛2,000,000us不降。生产定格在该版；失败必须继续路由，未正式部署或commit。
- /tmp tmpfs满导致最后source review dispatch发生ENOSPC（未收到activation，不算有效审阅）；明确核对路径后仅移除已保留hash的过时candidate-final-proof.apk，恢复空间。其余5个本任务APK（含baseline/current candidate）已复制到/home/maple/orca/workspaces/webhtv/dottyback-evidence/E-SP14-proxy-queue/，逐文件SHA256核对成功再删tmp原件，记录sha256.txt；所有runtime日志、视频和源码保留，不触碰非本任务tmp/用户数据。
- 短native机制仍绿；新optInSameSourceNativeQueueProbe把原源一个媒体排在受控current之后，可读到buffer2995374us、video/hevc3300000us94samples/audio2995374us130samples，loading=true，OK1。注意该probe原型解析的是history当前媒体，不是相邻下一集；只能证明helper传输可用，不可冒充完整live相邻转场通过。
- 为避免继续推断，live AndroidTest只加了playback-thread snapshot：exact successor UID holder、native buffered/nextLoad、conditionOpen/loaderLoading/fatal/loadingFinished、各轨道timestamp和writeIndex。production不加新下载量、不改readiness门。当前native-state-manual-1第6集正在采同源相邻队列差异；测试满足2秒才录，正式包仍20:00:55。

### 完整终态与实际画面（2026-12-04 01:34 UTC+8）
- native-state-manual-1原设备端实际成功：prebuffer2,020,136us，manual request01:24:25.250→first frame26.069（819ms）、同player explicit accepted与source_committed，视频4.488秒第6→7集无blackdetect黑屏。Host while-read中的adb录屏/截屏/touch继承instrument stdout作为stdin，吃掉JUnit末尾，故不能算完整自动验收；已仅给三条host命令加</dev/null，不改app/test生产行为。
- 修正collector后accepted-natural-1：OK(1 test)，队列01:28:42.555预先形成，01:29:04.142 native_transition，零前驱rebuffer且无fallback_reuse_result；后继继续播放≥3秒。accepted-manual-1：OK1，queue01:30:29.858，native sample2,020,136us、manual request50.611、explicit accepted50.929，exact候选URI在same player播放≥3秒，没有普通冷启动回退，resolver count遵守≤2。
- 录屏960x540固定场景，取真实内容区域crop126:206:161:28以去黑边。accepted-manual-1.mp4转场窗口无≥25ms近黑画面；accepted-natural-1.mp4唯一近黑段8.747–9.014s为片内黑场（第6集仍在播），实际切集约12–13s附近无新增黑场。before/after图片分别accepted-{natural,manual}-1-{before,after}.png，Lead已看见第6集/第7集内容。旧冷回退样本candidate-manual-1.mp4的加载黑段120.883–122.007s约1.124s，属于之前失败接管后普通回退；不是同签名配对A/B统计，不据此宣称百分比提升或零延迟。
- 再次natural重复样本accepted-natural-2未形成有效转场：01:33:28附近PERMISSION_LOST发生register前，需按memory证据分类；不能计入性能median，也不能删保护强制通过。预载本来只在健康/已覆盖前驱和有限新鲜度时启用，内存拒绝仍走既有前台播放，不承诺任意设备状态快切。
- 最终proxy-final-source-review run1/3 status ready：8生产文件立即合同无P1/P2，核对精确URI/headers/remote守卫、queued→transition→active、raw转移与terminal cleanup、same-media rebuild、player replacement原ID刷新、overlap恢复、active读不受25s总时限。所有先前named缺陷已有红绿修复。最终source仍是f67c3f...proof（对应129JVM）；没有因视频采集改production。

### Lead验收与交付边界（2026-12-04 01:36 UTC+8）
- 最终状态：8生产文件实现已验收；冻结生产源码对应隔离APK SHA256 f67c3f896750d3253315474be884b61e3caee1245160edaf3675f5a6f715c87d。129项定向JVM（Mobile29=engine19+policy10；Leanback100=API54+task33+queue13）0failure/error/skip，双端Java/AndroidTest编译、原站源accepted-natural-1与accepted-manual-1完整OK1，compact-native-2机制OK1，final-exo-sidecars自然/手动外字幕＋弹幕OK2。所有结果对应本源码；最后仅设备测试取样和host recorder变更，不再重复成功生产测试。
- 最终独立proxy-final-source-review run1/3 status ready，8文件立即合同无P1/P2；之前proxy-queue-review三次、proxy-handoff-delta-review三次、switch-refresh-review两次发现的问题全经具体测试/源码核对修复，不带已知缺陷交付。额外review最初ENOSPC未激活，不算一轮有效报告。
- Lead实际看过accepted-natural/manual before/after图：剧集标号6→7、后继内容确实显示；actual cropped video无新增加载黑屏。另一次native-state-manual真实首帧819ms且no black，但collector吞终态只作为辅助，不冒充JUnit完整结果。冷回退1.124秒黑段与本次非配对，日志初始1,529ms ENDED→firstframe不是visual interval；不报告虚构提升百分比、不保证零帧或固定延迟。
- 重复样本accepted-natural-2的取消已实证：01:33:28.317 trimMemory5/moderate，.319 preloadPaused=true，.454 register_task PERMISSION_LOST。系统无论可用内存多少，现有保护不能绕过；这是产品能力边界而非本次lease竞态，正常前台切集保留。实际两条完整成功＋一条辅助manual画面，不具备计划中3次全成功配对统计；本次交付只承诺条件满足时接管机制及实测快切，不宣称所有源/状态稳定零等待。
- 没有扩整集下载，没有proxy/native/Lua/Media3/MPV依赖或ABI修改，实际libexo_dovi_renderer.so SHA256仍ebf44244b58a43e279a5095dd9c9ed0826e8038faa50e4dde7d749c14a282102。当前范围只同一受验证helper持有的精确progressive/单流CENC后继；其他路径沿原有回退。前驱cache实际覆盖、同集身份、30秒freshness、max2 resolver、内存/网络/系统门、精确URL和请求取消都保留。
- 用户请求修好可见切集等待而非仅修日志。最终方案在EOF前把后继MediaSource放入同一Exo，并保持fresh QUEUED→TRANSITION→ACTIVE所有权；自然/手动不再普通setMediaItem/prepare，不借remote PREPARED放行loopback。same-media renderer recovery保留helper，实际换player重新取原集ID，不重播deleted URI；重叠switch保留原restore状态。

### 正式包同签名交付（2026-12-04 01:40 UTC+8）
- /tmp/esp14-proxy-queue-runtime/formal-final-build.log：不加proof applicationId的正常Leanback arm64-v8a APK构建20秒通过，仍排除CMake/native。aapt package=com.fongmi.android.tv，唯一ABI arm64-v8a，签名SHA256仍32d245c5deda22a35c7a0b7cbecfc5d0c9eee62d5b56b53a7473467c4cd8df2e。
- adb -s192.168.50.3:5561 install -r -t Success；lastUpdateTime=2026-12-04 01:40:44，UID10148、firstInstallTime=2026-12-02 21:11:09不变，databases/tv与shared_prefs主文件大小/mtime与安装前一致，无卸载或清数据。已安装base.apk及本地final SHA256均6491816780ca8832e79c54c384379a24a83e663f95eafe97dcf9483ce7dad5bd；HomeActivity Status ok、TotalTime1826ms。部署本身只验证安装/身份/启动，不冒充又跑了一轮同源播放。
- 最终证据归档到 /home/maple/orca/workspaces/webhtv/dottyback-evidence/E-SP14-proxy-queue/final/，含正常APK webhtv-proxy-queue-final-arm64-v8a-debug.apk、各natural/manual accepted log/mp4、before/after PNG、black分析、compact/sidecar输出、最终build/install/signature/hash/launch。复制逐个cmp/SHA256核对；不把源配置、数据库或token原文写入仓库。完整原始诊断仍仅本地保存。
- 完成边界：满足原有前驱实际覆盖、健康/网络/内存及新鲜度门时，已证明local proxy同player自然/手动接棒，不再只在EOF走普通cold prepare。memory moderate仍可取消并普通切集，未承诺无条件预载或全媒体提前下载；无严格3-run配对性能统计，不写虚构median/percent。之前错误假设和失败case都保留，最终用户交付以本节和上一Lead验收为准。

**Recovery anchor（同播放器代理接管已验收并部署）**：E-SP14-proxy-queue-handoff，以4117daa0fa80031cb5e6bf33282ce426b85b8519为基线、initialdirty0；15个任务文件（8生产/5测试/2文档）独立原子单元。129定向JVM、双端Java、compact原生队列、原源完整natural/manual视频、Exo自然/手动外字幕弹幕均通过；最终read-only review ready，所有已发现named风险已修并有回归。正常包01:40:44原位安装5561、数据保留、哈希一致且启动正常；无native/Lua/依赖改动，无push。唯一下一步：task_guard finish提交本阶段并立即创建annotated recovery/E-SP14-proxy-queue-handoff标签；用户可继续正式包原站源播放。


### MPV本地代理续修计划（2026-12-04 10:32 UTC+8）
- 用户确认Exo成功MPV失败，09:20:54–09:23:02 MPV全过程proxy_waiting_current_disk_cache/attempts0，EOF fallback_no_result，首帧普通解析延迟18.4秒。guard E-SP14-mpv-proxy-handoff，基线d755cedf9866d09805e669293ba137a38b9f4121 clean，唯一文档继续本档，不改native/Lua/dependency。
- 决策：不变始终禁用MPV代理；直接去掉mpv限制会把UI缓存视作足够证据，拒绝。采用已有完整demuxer-cache-state NODE观察（现JNI支持JSON）；native eof-cached必须为true，当前位置所在可用range连续连接native最大end，绑定propertyGeneration/原始输入URI/5秒快照/无seek，不以250ms或UI比例替代。官方https://mpv.io/manual/stable/ demuxer-cache-state说明ranges实用边界且eof-cached指终点；原capture子路径均unavailable，故必须读取whole NODE。来源已实际curl保留/tmp/esp14-mpv-proxy-core/mpv-manual.html，查阅2026-12-04。
- 复用现有P12有界MPV progressive queue，typed own-task QueueLease作为唯一精确loopback许可，remote PREPARED/DNS/redirect守卫不变，Range/HEAD及header isolation/取消由已有relay与task共同执行。正常切入前beginTransition、commit activate，原始task在pending/active保留，替换与release只删own。不扩大整集预载，不并行抢前驱。
- 最便宜反馈：native range proof RED（尚无实现）；后续独立helper mock lease->MPV relay实际Range/Header/cancel/ownership回归，真实device同源自然/手动实际媒体读和画面，保留Exo保护回归。现有上游/mpv-android标准与P12 progressive实证已在仓库，无新原生机制；论文/benchmark对本地缺失接缝不适用，不扩到新播放器研究。正式包维持01:40:44至隔离验收通过；回滚到基线恢复标签recovery/E-SP14-proxy-queue-handoff/20261204014223-d755cedf9866。

### MPV typed接管实现与红绿（2026-12-04 11:03 UTC+8）
- 原Native NODE范围proof2tests绿，实际MpvPlayer NODE与seeking回归red缺method→green；真实NextEpisodePreload.tick原先foregroundAdmitted=false red→green，不能用Exo cache路径误导MPV等待。typedMpvRelay实际独立helperRange4096 bytes/header isolation/transition activate→task.close仍保留active→transport.close只删own，先红后绿。证据/tmp/esp14-mpv-proxy-core/。
- 8生产路径改动（新增纯MpvLocalProxyTailProof），scheduler.coverage走native generation-rangeproof，localraw按已verifiedtask投射nativeMPVrelay；remoteprepared+DNSIndex不放开，LocalProxyLease给relay精确helper请求工厂。实际自动EOF/START进入pending-transition，业务commitactivate；explicit新source先验证item再begin/activate/owner transfer。logicalhelperURI与actualrelayURI只有已committedtypedtransport可映射，后继集仍可证明自己的cache。
- 当前proof-build.log后台执行scopedJVM/双端Java/arm64proofAPK，source冻结。mpv-proxy-handoff-review只读review run1/3，device未验收、正式包仍01:40:44；不同native门必须按actualmediaread/queuecommit验收，不把Exo2秒sample观测套到MPVtimeline。原scope cleaninitial0，未改native/Lua/依赖。

**Recovery anchor（MPV proof构建与审阅中）**：guardE-SP14-mpv-proxy-handoff active，base d755cedf9866d09805e669293ba137a38b9f4121 initialdirty0。8production+scopedtests未提交；native/actualscheduler/typedrelay三条RED/GREEN已过。proof-build与reviewrun1在运行。唯一下一步：收取构建/审阅并只装adaptiveproof，在5561同源MPV自然/手动实际native正媒体bytes+commit+画面验收；正式包不覆盖，Exo已确认路径不改。

### MPV实机准入仍阻塞，缩小到native读/显示时间轴（2026-12-04 11:33 UTC+8）
- 第一次187项定向JVM（Mobile85/Leanback102）0failures/error/skips，双端Java与proofbuild2m59s绿。之前todo写215是估计错误，实际XML总数187；所有通过日志保留，无编造更多用例。proofAPK11e5b0e2e3d3218f13ec3acf774e30bcbc69a36c478d1d65fb96896039409398，只装adaptiveproof，正式包保持01:40:44。
- 第一实机用默认硬解mediacodec_embed无submitted首帧导致禁止预载（条件未满足），不改first-frame gate；使用realManager.toggleDecode在隔离测试匹配用户日志软解mode。wholeNODE可实际得到EOFtrue且连续range，softsubmittedtrue，但实际覆盖会交替true/false，使waiting_steady_foreground2秒健康门无法满足，整集仍attempts0。
- 没有借此放宽cache/UI门；testonly短probe在收到EOF之后采3秒actualnativeRange/start/end/readerPTS/表示位置，提前返回不再播整集。native表明seekablerangestart以decoderpacket时钟、cachedposition以presentation时钟可能相差，必须先测。生产仍freeze，mpv-proxy-handoff-review run1在审。

**Recovery anchor（短native时间轴probe采样中）**：guardE-SP14-mpv-proxy-handoffactive，based755cedf9866d09805e669293ba137a38b9f4121 initialdirty0。8production+scopedtests未提交，nativeproof/nativeNODE/scheduler/typedrelay红绿及187JVM通过，但真实MPV相邻preload未过，不能交付。模式对齐软解后EOFproof会抖动导致neversteady；正在tail-probe.log采3秒判定一个时钟/age原因，testonly、不放宽保护。唯一下一步：收短probe区分真实unbuffered间隙与已在decoder内的display-queue时差，按证据修一个接口并复验；不重新研究或重放整集盲试。

### MPV当前reader EOF与typed逻辑URI修正（2026-12-04 11:55 UTC+8）
- 短实机tail-probe.logOK1实证seekablerangesstart最多领先presentationclock约2秒，rawreader/cacheduration却持续有包到EOF；把可seek关键帧范围等同正在解码的尾缓存会误拒绝steady门。官方v0.40demux_get_reader_state现读/tmp/esp14-mpv-proxy-core/mpv-v040-demux.c:4506–4590，eof是active reader的in->eof，duration取最小活跃stream queue last_ts-base_ts、seek/no packets则0，与seekranges分开。纯captured-node keyframe testRED误拒绝→GREEN：alternate必须reader EOFtrue+EOFcachedtrue+无underrun+single range+finitepositiveforwardDuration>=nativeEnd-reader，不设2秒/250ms容差；原range连通判定和generation/URI/5sage/seek仍在。
- reviewrun1确认P2manual/rendererrebuild将helperlogicalURI改成内部relay，导致下一集失去helper身份。真实own-task regressionlogical-uri-red为helperURIvsrelay差异；green经实际explicitSTARTED/rebuild/start，logicalhelper留存，private nativePlayableUri仅当前typedcommittedtransport精确source映射actualrelay，activehelper一直保留、最终release删除own一次。native slot的transport作为finalconstructor字段在arm前初始化，vodQueue volatile发布，修已观察跨线程窗口。
- correctedfullbuild2m40s通过189项JVM（Mobile86＋Leanback103，0failure/error/skips）、双端Java/arm64proofAPK/AndroidTest。之前187对应修正前，不能混算。productionsource冻结，reviewwarmrun2/3进行中；新correctedAPK只装adaptiveproof，开始MPV软解same-source第6集manual/natural短转场录屏，目标actualpositivebodybeforeEOF/sameplayer/commit/3秒画面，正式包仍01:40:44。

**Recovery anchor（MPV修正版实机与审阅中）**：guardE-SP14-mpv-proxy-handoff active based755cedf9866d09805e669293ba137a38b9f4121 initialdirty0。14任务文件已改（8production/5tests/1doc）未提交；nativekeyframe误判、typedURI身份和publication缺口经红绿修复，189JVM及双端build2通过。review2/3暖续、mpv-corrected-manual-1→natural-1正在隔离包运行。唯一下一步：收取实机与review，按第6→7actualmedia/同player/画面判定，不拿build成功代替preload成功，未通过不正式部署/commit。

### MPV cold prefix cache阻塞修正（2026-12-04 12:30 UTC+8）
- correctedmanual1已不再卡native缓存，11:58:27进入resolve，11:58:44注册POST200后立刻DELETE，晚期refresh同样重复；不是node/firstframe/relay新推断。实际代码warm前getCacheWriteDecision实际容量cache==null?0，MPV自身不创建ExoSimpleCache，因NO_ACTIVE_CAPACITY直接返回0；这是原共享prefixwarm假设缺口。
- 新cold-cache regression先验证原生only staticcache=null→NO_ACTIVE_CAPACITY，再真实taskregister→warmLocalProxyPrefix应预热≤64KiB。RED缺helper，greenrun1/failures0。最小修正将getCache初始化放在writeAllowed前，其后容量、availability、64KiB上限以及existing acquire/releaseSession finally均保持；不改MediaSourceFactory政策或全局kernel设置。
- proof-coldcache-build3m28s绿，XML实际190JVM=Mobile86/Leanback104，双端Java及proofAPK/AndroidTest过。冷cache delta让原warm gate真实可达，不表示device自动已过。最终review暖续run3/3只核对本delta；上一reviewrun2已接受nativeEOF/logicalURI/publication。当前coldcachemanual1→natural1在adaptiveproof采验收，正式仍01:40:44。

**Recovery anchor（MPV coldcache修正版实机中）**：E-SP14-mpv-proxy-handoffactive，base d755cedf9866d09805e669293ba137a38b9f4121 initialdirty0。所有已观察nativeEOF/keyframe、logicalURI和coldprefix初始化缺口均红绿修复，190JVM/双端build3通过。mpv-coldcache-manual-1后接natural1后台运行；review3/3只读finaldelta。唯一下一步：收取实机正媒体读取/队列commit/画面及review，不再跑全构建或重复调查；未验收不得正式部署或commit。

### MPV解析前冻结projectNow导致晚期结果不投射（2026-12-04 12:50 UTC+8）
- coldcache版190JVM及build已绿，实际原源12:32:57前缀已65536bytes但仅raw。查到late请求12:32:45.999时remaining27534ms，oldprojectNow计算要求remaining+3000<=30000，故固定false；12:32:56.070新raw到达，57.609warm完成remaining16533ms，actualdeadline余28400>19533，完全合法但固定false从不投射。先前“15秒超freshness”判断错误，已以时戳和公式纠正并删错误未运行断言，不能据此放宽TTL。
- 最小修正canAttemptQueueProjection仅对typedlocalproxy保留尝试资格；真实打开relay前已有canStartBy(actualraw.created, actualremaining)不变，未进入窗口仍return，普通remoteMPV/Exo时机不变。captured时序行为red明确expectedtruebutfalse（不是仅缺API），greenrun1/failures0，并验证early70秒仍真实deadline拒绝、falsepermission不放行。原每前驱2resolve/30秒raw/3秒余量不变。
- 既有reviewrun3已readycoldcache，预算用完，当前一谓词直接Lead-Core审阅并验证；不循环追加review任务。只重编双端与API受影响suite/隔离APK，不重复所有190条。proof-projection-build在运行。产品验收至今未过，正式包依旧01:40:44、未提交本轮。

**Recovery anchor（MPV投射许可时序修正构建中）**：guardE-SP14-mpv-proxy-handoff active based755cedf9866d09805e669293ba137a38b9f4121 initialdirty0。nativeproof/coldcache/typedlease/logicalURI已修红绿；最新实际已warm但项目标志在解析前冻结，修正一谓词capturedred→green。190条前版绿，最新只API重跑和双端APK构建中。唯一下一步：收构建后只装adaptiveproof复验manual/natural实际接管，失败读具体新阶段，不改TTL不虚报成功；无正式更新/commit。

### MPV原源已真实手动接管，完善完整日志采集（2026-12-04 13:00 UTC+8）
- projectionwindow行为red→green后增量build52s绿（仅API关联与双端Java/proofAPK）。mpv-projection-manual-1实际12:55:00.723 queued，01.929manualrequested，03.970explicit_next_accepted，逻辑第6→7、后继≥3秒并无fallbackreuse；录像7.073s before/after均看到有效画面，固定cropblackdetect无≥25ms近黑。不是正式完成：全局日志窗口在blockingnative切换期间被挤出，instrument以incrementalevidence incomplete失败，不能删除断言。
- Test-only ProxyLiveJournal独立single daemon scheduledcollector每30ms保存bounded128相关actor事件，capture/text同步，close终止，保留null/reset/gap/overflow全部失败断言。生产源码完全不变，不把测试采集错误算播放通过；async-evidence-test-build1m20s绿，仅更新testAPK。完整mpv-accepted-natural-1后manual-1正在运行。
- 审阅3轮配额已用，最新一谓词deadline行为由Lead-Core审读，noTTL/3秒margin变化。之前false15秒freshness解释已被公式反证且撤销，真正caller启动projectNow不可提前永久false；不扩大解析次数或nativeI/O许可。

**Recovery anchor（MPV完整natural/manual日志验收中）**：guardE-SP14-mpv-proxy-handoffactive，base d755cedf9866d09805e669293ba137a38b9f4121初始clean。8production/5tests/原docs未提交；nativeproof/typedrelay/logicalURI/coldprefix/投射时序均有redgreen。build3共190JVM绿，build4仅受影响API增量绿；manual设备已实际预读+同player接管且无黑，但末尾log完整性失败。Test-onlycollector已修并启动natural/manual双场景，唯一下一步收两场完整日志/视频；不改生产、不重复已过矩阵，仍未正式安装/commit。

### 当前停止点：MPV外字幕范围待用户决定（2026-12-04）
- 已授权“请完善”指MPV修复，未撤销任何代码。早先误称未授权、计划撤销的消息已更正；git基线仍d755cedf9866d09805e669293ba137a38b9f4121，guard E-SP14-mpv-proxy-handoff active，所有本轮改动未提交。
- mpv-final-natural-1和mpv-final-manual-1完整OK1，各有第6→7真实录屏、后继播放≥3秒、无fallback_reuse_result。MPV门验证实际正媒体读取，并非Exo的两秒样本门；先前将MPV手动称为“2.0秒样本”的消息不准确。原源本轮按用户日志匹配软解，硬解验证不在已通过范围。
- 自然成功日志仍出现一次PERMISSION_REVOKED，未忽略：native相邻snapshot清除已认证尾部的时序被5项纯Java测试复现并修复。snapshot-order-red.log实际断言失败→snapshot-order-green.log OK5。最新proof-snapshot-order-build.log47秒通过，只重跑该证明suite与双端Java/隔离APK。这一最终小修尚未装候选包重测自然转场，不能把此前设备成功自动视为本修设备通过。
- 风险验证：final-exo-unchanged-sidecars.log OK2；final-mpv-sidecars-exo-protection.log中Exo owned proxy native loop通过，MPV natural外字幕失败（轨道sid=1但text=null），MPV explicit在失败诊断处String.lines()遭Android NoSuchMethodError。已仅将该诊断改为Arrays.stream(split)，不削弱原断言，实际explicit首个失败原因尚未完整重采。
- 基线对照：只将adaptiveproof切回既有Exo交付候选candidate-native-window-proof.apk，baseline-mpv-natural-sidecar.log同测试失败于“successor subtitle must appear in App track list”。两个版本失败阶段不同，不能认定同一原因、不能以baseline失败自动排除回归；MPV外字幕仍是不通过/未归因风险。
- 正式com.fongmi.android.tv始终保持2026-12-04 01:40:44 Exo已确认版，未安装MPV修复。当前adaptiveproof是用于字幕对照的旧baseline，不是最新MPV候选。复工必须明确此状态，不能拿其后输出当候选验收。
- ask_user_question已发送范围选择（先完成预载字幕另立项 / 本轮一起修字幕 / 暂停保留）；调用等待120秒超时，无收到用户答案。不得自行将字幕风险当已获豁免、不得部署/commit，不重复追问同一决定。无push。

**Recovery anchor（等待MPV字幕范围决策）**：E-SP14-mpv-proxy-handoff active、base d755cedf9866d09805e669293ba137a38b9f4121、initialdirty0；本轮8生产及定向tests/doc未提交。原源natural/manual完整OK＋实际画面；最新snapshot-order修正构建/纯Java已过，尚未device复验；MPV字幕风险经baseline对照仍未归因，范围问题已发出未答。正式包保留01:40:44，adaptiveproof暂为对照baseline。唯一下一步：等待用户对已发字幕范围问题的决定，再据此恢复最新隔离候选并只跑剩余必要验收；未授权豁免/修复前不部署或commit。

### 用户批准字幕同轮修复（2026-12-04 14:32 UTC+8）
- 用户明确回复2，选择本轮一起修复字幕；不是runtime memory维护。既有guard E-SP14-mpv-proxy-handoff和原base/已改文件继续，字幕修复先限MpvPlayer/MPVEngine/PlayerManager/queue和已声明tests，保留所有既有MPV修复，不回退或换任务。
- 先恢复14:04已构建的latestproof（含snapshot-order）到adaptiveproof并装带Arrays.stream诊断修正的testAPK，再收natural/explicit字幕原始failure；正式01:40:44保留。只读mpv-subtitle-path-check run1并行核实sub-add/track refresh/选择/queuedcommit事件链，无mutations。
- 目标14:32开始至约15:00：10–15分钟查单一原因及红绿，8–12分钟build/device，收尾2–3分钟；超时删除可选验证不降低subtitle gate。无新native/Lua/依赖/其他scope。

### 字幕root cause与最小startup修正（2026-12-04 15:27 UTC+8）
- 恢复latestcandidate后的subtitle-current-pair.log实际natural走queue timeout/fallback，能瞬时显示cue但nativecommitassert失败；explicit已通过protectedstart，sid1后text瞬时出现6.0–7.9随后100ms消失且position停6.5。不是sub-add未成功，不是6.4秒短片EOF：MPVfixturepublicNext为BBBremote duration596.458。只读mpv-subtitle-path-check run3确认此证据与JavaOSD生命周期，不改代码。
- subtitle-seek-native.log342–410：sid选择40.636，cue40.638，OSD创建/attach40.732，nativeSEEK40.746、video-reconfig、mediacodec_embed重启，40.946cue消失；新OSD绑定发生在播放中会触发重定位。exact同场景test-onlysetInitialOsdSurfaceRequested(true)在explicitstart前，successor-prewarm-explicit.logOK1，原媒体/字幕/断言超时不变。local-subtitle-prewarm-false/true都OK1但后者无lateOSD重定位额外时延；不宣称native永远死锁，只证明本实例恢复>6s导致字幕丢失。
- 最小production仅MpvPlayer.openCurrent在初始化和applyMediaOptions后、bindVideoOutput前prepareDeclaredSubtitleSurface；已声明外字幕requestOSD，仍由requiresOsdSurface限制direct/ISO，existingisSurfaceReadyForLoad等待正确surface后loadfile。不改变sid/visibility/initial-track gate/sub-add自然PLAYBACK_RESTART时序、不将每部字幕元信息写持久initialflag。错误FILE_LOADED尝试已移除且stale测试job被终止，未据此算通过或正式部署。
- hostdeclared-osd-red.log缺earlyhelper→declared-osd-green.logrun1fail0，验证direct声明触发/无字幕next不继承/保留显式initialrequest/GPU不需单独OSD/不选轨不改gate。实机assert加强：选中后actualposition继续>2秒且有text，不接受短瞬时cue，nativeState与判定同一次sub-text读取。finalproof-subtitle-startup-build正在全相关定向suite与双端Java/APK构建（一次）。

**Recovery anchor（字幕startup修正版构建中）**：本轮用户选2已授权字幕修复，guardE-SP14-mpv-proxy-handoff active，base d755cedf9866d09805e669293ba137a38b9f4121 initialclean。MPV代理预载已originalnatural/manual通过但snapshotorder最终小修待合并device；字幕exactprewarm对照OK，最小MpvPlayerstartup变更host回归绿。唯一下一步收proof-subtitle-startup-build后同时更新隔离app/test包，原无override自然/手动字幕测试＋same-source预载复验，再正式部署和atomiccommit/tag；正式包还保持01:40:44。

### 字幕startup真实通过与显式replacement的OSD抖动（2026-12-04 15:45 UTC+8）
- proof-subtitle-startup-build1m36s绿，实际XML207=Mobile101/Leanback106、0failure/error/skips，相关nativeproof/queue/ownership/OSDgate/Exo回归俱过。latestapp/test已安装隔离包。subtitle-startup-pair natural完整code0，native_transition/sourcecommitted保持，同一MPV subtitletext在选轨后>2秒播放仍successor subtitle(time8.25/cue8–9.9)。
- explicit这次失败在开始播放，不是subtitle断言：15:40:08.874 setOsdRequestedfalse解绑request11，09.187在openCurrent又true，09.360detach完成/12attach，09.679再load，20秒无firstframe。原因handleSetMediaItems在新旧皆有声明字幕时仍用initialsavedflagfalse重置surface请求，导致不必要解绑。
- osd-replacement-red.log真实expectedtruebutfalse，greenrun1/fail0：handleSetMediaItems中per-item used/current请求以initialSaved OR 新MediaItem声明字幕为准；next无字幕仍false，initial字段本身不改；openCurrent helper保证初始化后VO判定/门限，GPU独立OSD仍false。只改MpvPlayer已有scope，没改native/MPV解码/字幕选择。stable-osd增量build与三项相关suite当前运行。

**Recovery anchor（stable OSD replacement构建中）**：E-SP14-mpv-proxy-handoffactive，base d755cedf9866d09805e669293ba137a38b9f4121 initialclean。MPV代理原源natural/manual旧candidateOK、snapshot-order最终修正待同源复验；字幕已有真实natural含持续2秒cue通过，explicit新旧字幕时OSDrequest抖动已行为redgreen。最新stable-osd构建中；唯一下一步：收构建安装隔离app/test，原explicitsubtitle无override复验和完整same-sourceMPV两种cutover，再正式部署commit/tag。正式仍01:40:44；所有改动未提交不可当已交付。

### 重启恢复与字幕完整验收（2026-12-04 16:23 UTC+8）
- 用户明确要求中断处继续且重试前核实；宿主重启清空/tmp，所有旧tmp日志/录屏/快速JVMrunner消失。核对git仍原base+任务dirty、guardactive；APK仍15:37旧版，XML207条是15:36旧成功，最后stableOSD构建未执行完成。adb重新连接5561，正式仍01:40:44，adaptiveproof15:39旧candidate；先恢复相同proof.gradle到持久证据目录再只续跑受影响构建（1m37s绿），没有重跑已过整矩阵。
- 所有新证据保存/home/maple/orca/workspaces/webhtv/dottyback-evidence/E-SP14-mpv-proxy-handoff/；宿主replay快照从idle隔离包read-only提取，生成hostzero副本只删除esp14-fixture历史并归零position，正式数据未读写。隔离db原件与重播副本加限制权限，仓库不含用户配置/凭据。
- stableOSD版自然字幕再次完整OK，manual成功开始后fail于Apptracklist6秒不可见，日志原生sub-add已成功，scheduleTrackRefresh startup受到持续estimated-vf-fps重置2秒deadline饥饿。真实handler RED：track-list后60msfps，121ms未发布；最小修正仅fileLoaded+playbackRestarted+声明字幕且App还无TEXT时，track-list采用已有120ms优先标记，后续fps不延长；无sidecar启动保留旧debounce。subtitle-track-starvation-red.log断言失败，green-build49s通过相关24tests（MPVAdvance12/OSD9/Initial3）及双端Java/app/testAPK。
- track-ready-mpv-sidecars.log naturalcode0、textsuccessor/time2.833，manual在原5秒投射deadline公网video超时并fallback（不是字幕失败，普通remote也14秒startup）。保持同代码/原timeout仅重试该不确定网络case，track-ready-manual-sidecar-retry.log OK1，sid1/textsuccessor/time8.208/cue8–9.9，选轨后播放推进>2秒。自然/手动subtitle+danmaku现均完整通过，没放宽gate、没有忽略risk。
- 代码冻结，启动accepted-final-natural-1→manual-1同源第6集隔离recorddriver，实际nativepositivebody/E-Scope/3秒后继画面/不coldfallback保留。所有UI/host采集记录独立文件，不复用先前state记录冒充新候选。

**Recovery anchor（最终同源cutover验收进行中）**：guardE-SP14-mpv-proxy-handoffactive，based755cedf9866d09805e669293ba137a38b9f4121初始clean。所有MPV缓存/lease/时序＋字幕OSD/trackpublication修复在同一未提交任务内；本轮sourcefrozen，既有207JVM成功＋最后增量24相关tests绿，natural/explicit字幕持续cue与弹幕均实机OK（manual网络超时重试一次后过）。新持久目录已代替丢失tmp证据。唯一下一步：收accepted-final natural/manual录屏结果并做必要Exo保护，Lead接受后正常包原位部署和task_guard原子commit/tag；正式还01:40:44不能冒充已交付。

### 最终native尾部失败的两个具体条件（2026-12-04 16:35 UTC+8）
- accepted-final-natural-1完整失败，不能部署。实际16:25:17.084permitrevoked，17.723detached_waiting_foreground，18.511fallbackreuse；完整原生trace保存于持久目录。最后节点不是仅前版设想的zeroempty：reader75.650612/end75.673832/cacheDuration0.02321995/EOFtrue/underrunfalse/ranges[]/eofcachedfalse，23ms音频仍可读但已无keyframe。previousproof完整，oldcode仅接受zeroempty故清掉证明。terminal-audio-red.log精确capturedtest断言失败（不是缺方法）。
- 同次main tick间隔真实>1500ms，phase=sample_gap，native新鲜tail仍在；queuedlocalpermission用UI now-sampledAt1500误取消已由nativeEOF证明的读。native-not-ui-proof-red.log实测实际MpvPlayer＋freshnode、sameURI/gen/videoFrame/stateREADY，2秒UIage时错误false；pause/seek/itemchange/6秒原生stale也在test。不是networkTTL问题，不扩30sraw。
- 最小改动：既有recent已认证同媒体tail的空ranges状态允许finitepositive剩余音频覆盖原nativeend，读头单调、end不缩小、无underrun且activeEOF；仍不凭emptyinventproof、不延长original5scert。queuedMPV读取用hasCurrentLocalProxyReadEvidence的真实MediaItemidentity/playing/首帧/nativeproof，而不是UI调度器时间；job解析/写缓存的1.5秒gate未改，Exoqueuedtimer未改，system/freshraw/session/typedURL门仍全部保留。
- 当前only相关nativeproof/engine/task/API/queue回归＋双端proof构建。代码始终本guard未commit，已授权目标不变，不把任何单次部分通过当整体通过。最终字幕两条实机通过已在持久日志，不重复它们直到受影响范围需要。

### 最终Lead验收与正常包打包（2026-12-04 16:47 UTC+8）
- 代码冻结并通过最后两条本源测试：accepted-native-natural-1.log OK1，first_media_read8192bytes在EOF之前（16:39:51.242），nativecommit16:39:52.341；accepted-native-manual-1.log OK1，排队后actualpositivebody读、16:41:38.299manualrequest→40.509explicitaccepted，同一nativeplayer后继≥3秒，no普通coldfallback。manual日志cancelled表示取消自动队列并把同ownedtransport交给explicitSTARTED，并非discardactivehelper（测试检查helper仍存在）。不把MPV说成Exo2秒samplebuffer。
- 每场source日志含restoredhistory，必须按recording起始本地时间＋行首2026过滤；accepted-current-run-evidence.json已按此核验本场permissionRefusals=0、rawFallbacks=0。此前直接grep包含历史出现1/1是旧失败日志而非本场，不以历史混合计数推翻或美化结果。
- 真实录屏accepted-native-natural-1.mp4 5.349s、manual9.597s，固定960x540相同预览crop126:206:161:28，blackdetect阈值d0.025/pic0.97/pix0.06均无近黑段；Lead实际读了before/after4PNG，剧集6→7与后继新内容确定，无UI改版或虚构性能百分比。原始09:23:02.514→09:23:20.920的18.4s普通加载与当前手动request→accepted约2.21s不是同一指标，不做配对median声称。
- MPV外字幕+弹幕：track-ready-mpv-sidecars.log naturalcode0/cue2.833s，track-ready-manual-sidecar-retry.log explicitOK1/cue8.208s，均exactsuccessor.SRT与native/Appsid一致，并要求选轨后播放推进>2秒仍有text；manual第一轮公网prepare5s超时，未放宽限时，仅env不确定项原样重试过。最后candidate的sharednative readproof变化不触字幕seam。
- Exo保护：accepted-final-exo-protection.log OK3（ownedProxyLease实际native预载/同player接管＋自然/手动外字幕弹幕）。最终相关125JVM无失败，xml在native-read-jvm；此前207phase各suite0failure的XML在pre-restart-jvm，不能把两批相加冒充独立332tests。最后只对实际改动重跑关联scope，双端Java/app/androidTest过。
- mpv-final-native-sub-review新scope run1/3 ready：只审最后currentEOF消耗证明、native-vsUIpermission和字幕OSD/首轨deadline，全部exactsource与测试证据无P1/P2。历史preloadreview3runs与subtitlefact3runs各独立完成，发现过的logicalURI/publication/sidlatency/trackstarve/terminal23ms/audio/UIdeadline缺陷已逐条redgreen路由修复；没有明知失败项留待用户自行承担。
- native/Lua/JNI/locks/buildscripts没有变更；libexo_dovi_renderer.so仍ebf44244b58a43e279a5095dd9c9ed0826e8038faa50e4dde7d749c14a282102；保留currentpriority/原始raw30s/≤2resolve/system-mem/thermal/network门及fresh独立taskexactURI授权。最新UI1.5s时间只取消MPV已入队读的错误依赖，使用同媒体native实时playing/frame+本身5s证明，解析/预热与Exo原有1.5s门不改。

**Recovery anchor（MPV＋字幕已验收，正式交付中）**：guardE-SP14-mpv-proxy-handoff active，base d755cedf9866d09805e669293ba137a38b9f4121 initialdirty0。最终same-sourceMPV natural/manual完整OK＋真实画面无新增黑屏；MPV字幕natural/manual持续cue与弹幕OK，Exo保护OK3；最新相关125JVM/双端构建绿，最终reviewready、Lead接受有保护条件的接管。正常包formal-build.log正在打包，无proofinit。唯一下一步：核对正常package/arm64/同signer后原位更新5561并记录身份/数据/installedSHA/启动，task_guard finish原子commit+annotatedtag，无push。正式目前仍01:40:44。

### MPV预载＋外字幕正式交付（2026-12-04 16:52 UTC+8）
- 正常applicationId=`com.fongmi.android.tv`、仅arm64-v8a、version5.6.0，formal-build.log21秒通过；签名SHA256仍32d245c5deda22a35c7a0b7cbecfc5d0c9eee62d5b56b53a7473467c4cd8df2e，无native重编。5561 `install -r -t` Success，lastUpdateTime=2026-12-04 16:52:17，UID10148、firstInstallTime2026-12-02 21:11:09不变；安装前后databases/tv及主shared_prefs大小/mtime完全一致。未卸载、未清正式数据，之前正式APK已备份formal-before.apk及SHA256。
- 本地正常APK与设备base.apk SHA256均`9989dce6b0e39f69cb6023bd9ad6d6792b3e86b0b9b7d02eb6bbdfb155b3294c`；正常产物归档`/home/maple/orca/workspaces/webhtv/dottyback-evidence/E-SP14-mpv-proxy-handoff/webhtv-mpv-proxy-and-subtitles-arm64-v8a-debug.apk`，复制cmp确认。HomeActivity Statusok/1880ms。正式安装只验证包/数据/启动，不冒充新增播放样本。
- 本轮解决：MPV不能使用Exo缓存证明、尾部关键帧/最后音频包/自然耗尽错误撤销、UItick抖动导致native读取消、MPV首次共享prefixcache未初始化、解析前固定projectNow漏掉合法投射、typedrelay源身份及same-media重建/EOF转场寿命；另按用户选2解决声明外字幕OSD过晚/连续集解绑重绑和track-list被fpsdebounce饿死。均不任意放行loopback、不扩大预热、不改RAW30秒/前驱2次resolve/3秒启动余量、memory和系统保护。
- 完成验证：207条阶段JVM+最后受影响125条复验各0failure（不同集合，不相加充数）；双端Java、隔离app/test和正常APK构建；当前源MPV自然/手动完整通过，positive媒体实读、sameplayer、no rawfallback/no permitrefusal、后继≥3秒录像，Lead看过4before/afterPNG，无转场新增近黑段；MPV natural/manual后继外字幕+danmaku、选轨后持续推进>2秒和cue通过；最后Exo owned-native＋natural/manualsidecar3项通过。最终scopedreviewready、Leadaccepted。
- 真实限制：原源MPV验收匹配用户软解模式，字幕用例是硬解direct-output；不承诺所有编码、所有站源和任意系统状态零等待。metadata声明外字幕保证当前media启动前OSD准备，不强制选择字幕；无字幕/GPU路径回归保持。安全门拒绝时既有普通前台回退保留，未做3次配对性能统计，不虚报提升百分比。旧失败与修正链保留在本唯一文档。
- 宿主重启丢失/tmp旧原始文件（记录中的旧路径仅历史出处）；最终关键录屏、完整日志、current-run JSON、XML、包/签名/安装/launch证据均已落非tmp的同一持久目录。仓库仅代码/测试/文档，不包含媒体原始URL凭据、用户数据库或配置。Session未记录subagent允许列表，children按默认继承；未宣称受强制模型路由。

**Recovery anchor（MPV预载与字幕已完成并正式安装）**：`E-SP14-mpv-proxy-handoff`基线`d755cedf9866d09805e669293ba137a38b9f4121`、initialdirty0；15任务文件为同一原子单元（8生产/5测试/2文档）。最后完整MPV两场、持续外字幕/弹幕、Exo保护、定向JVM与双端build俱过，最后reviewready，无未路由缺陷。5561正式包已16:52:17同签名原位更新，数据身份保留、installed/localSHA9989dce6…3294c一致且启动成功；不改native/Lua/依赖，无push。唯一下一步：task_guard finish原子commit并立即建annotated recovery/E-SP14-mpv-proxy-handoff标签；随后向用户交付，不再展开新验证。

### MPV硬解无首帧自动恢复续修计划（2026-12-04 17:35 UTC+8）
- 用户截图17:12第8集硬解封面/进度走，并明确“请完善”；自动记忆快照不是保存请求，不写RuntimeMemory。正式4c69559014dd5ff5bf83e7357ce22fb032a10eb9(16:52:17)只读日志持久保存E-SP14-mpv-decode-failure，17:12:05 HARDstart，07 READY，09 vid=no/aid1，FIRST_FRAME始终0，fallbacksettingtrue。此前预载实际源软解通过不能证明这项恢复。
- 未改过的PlayerManager恢复有空档：普通timeout在nonIDLE撤销，Exo-onlymaybeFallbackToSoftDecode忽略MPV，MPVstrictHW关闭native软回退。方案比较：不变留封面；直接开启nativefallback会在mediacodec_embed下混用softwareframe且UI仍硬解，不采纳；补应用层有边界的硬→软rebuild采用现有rebuildAndRestartMpv，保持同spec位置/速度/repeat/playWhenReady/已拥有任务，而非release新engine。无需更改native/JNI/Lua/依赖，普通App缺失guard补正不重走上游研究。
- L2Clear/Lead-Core，guardE-SP14-mpv-no-frame-recovery base4c69559014dd5ff5bf83e7357ce22fb032a10eb9初始clean。许可仅在MPV硬解、允许decoderfallback、存在视频轨、native真实ready/playing但无submittedframe、无用户显式禁video/seek/特定DV恢复时，现有5秒telemetry轮询连续观察5秒后每spec一次自动SOFT；已有FIRST_FRAME或本集成功过video不因seek重复fallback。Exo/纯音频/关闭fallback/新媒体/暂停不误触发。旧普通startup超时不全局修改，仅本缺失视频路径独立受现有telemetry驱动。
- 先purecontroller与真实MpvPlayer状态RED测试，再manager桥接状态保留，最后隔离包同源硬解自然呈现auto-switch/firstframe/position+ownedtask。最小档约17:50目标，所有证据非/tmp留存；正式包不变直至验收通过。只读mpv-recovery-contract-check独立核对existingrebuild/userintent，run1/3。

### 硬解无画面恢复实现与验证（2026-12-04 17:52 UTC+8）
- 已实现MpvVideoOutputRecovery：按PlaySpec对象绑定每media预算、连续eligible缺帧至少5秒才一次，已出过frame粘性抑制后续seek误触，clockreverse/newmedia重置待观察，paused/disabled/ineligible不消耗。MpvPlayer.hasMissingVideoOutput要求视频trackinventory即使unselected、fileLoaded/RESTART/READYplaying/position>0/无queue/seek/真实frame缺失，配置vid=no和用户setMpvTrack(no)排除；新media/naturalcommit清manualflag，auto/恢复video解除。
- PlayerManager existing5s playbackTelemetryTick发布后调用，不依赖被READY移除的startupRunnable。硬解且decoderfallback开，排除DV7native/P81/FEL及managedHLSreload，确认后明确decodeSOFT再调用existingrebuildAndRestartMpv(false)。保留sameengine/samespec/proxyowner，position/speed/repeat/playWhenReady原方法捕获重建；不设置UI假首帧不改nativehardfallback设置。
- no-frame-red.log缺控制器(编译RED)；no-frame-green及proof-build中19Mobile（controller3/nativeengine14/hwpolicy2）＋Leanback37helper实际任务测试0failures=56测试；explicitMpvAndRendererRebuildKeep...现包含SOFT/rebuild/start12345位置保留、samehelperURI/actualrelay、active任务不删、最终deleteonlyown。AndroidTest初次仅assertSame导入缺失编译失败，已qualify，未改变断言，也不重复已过56tests。
- optIn原源新增esp14AutoDecodeRecovery分支保留默认HARD，不再manualtoggle。READY必须无frame，seek10000/speed1.25/repeattrue，等待owner自动soft+player重建但sameengine/spec/helper、真实submittedframe、后续播放至少3秒。只装adaptiveproof，formal仍16:52:17。首轮automatic-hard-soft-1第8集正在录屏；matchedsoft原预载测试分支未变。

**Recovery anchor（MPV无帧自动恢复隔离实机中）**：guardE-SP14-mpv-no-frame-recovery active，base4c69559014dd5ff5bf83e7357ce22fb032a10eb9初始clean。新pure恢复控制器＋MpvPlayer意图/视频证据＋Managerexistingtelemetry，56定向JVM绿，AndroidTest导入修正后重包并实机。readonlycontractreviewrun2/3待回，actualautomatic-hard-soft-1正在第8集硬解复现、必须自动SOFT与真实画面，不可人工切解码蒙混。唯一下一步收device/review，若通过做相邻预载/字幕相关保护并原子交付；正式不提前更新。

### 无首帧自动恢复最终验收（2026-12-04 18:23 UTC+8）
- review run2两项真实缺口已修：cachedPosition>0不是推进证据；两次5秒轮询间暂停/恢复或seek/off-auto不能漏掉。recovery-interruption-red.log 5tests2failed；控制器改为observed原生位置前进、opaque interruption epoch变更立即清待确认计时但不重置已消耗budget。MpvPlayer实际app pause/resume、seek、native seeking/pause/cache pause、video选择/新media都更新epoch，三项旧控制器测试+两项新行为测试通过。
- 进一步核实UIgetCurrentPosition是PositionSupplier extrapolating，Manager最终使用observedVideoRecoveryPositionMs(cachedPositionMs)而非推算值；保持界面进度不改。native-position-build40秒通过，最终Mobile20（policy5+engine15）/Leanback37（owned helper）各0failure/error/skip，前版hardwarepolicy2已通过且无后续相关改动，不把重复矩阵叠加为更多独立测试。
- 独立mpv-recovery-contract-check最终run3/3 ready：确认actual原生推进、inter-tickepoch防误触、sameengine/spec/active lease保留、音频only/useroff/paused/seek/firstframe已出/DV7P81FEL和managedHLSreload排除。原owner CRITICAL猜测已撤回，经既有真实helperowner回归证明不删除active任务。
- automatic-hard-soft-1仪器测试读Player在非main线程失败，尚未触发回退，不冒充生产失败；修test main读后automatic-hard-soft-2.log完整OK1，原默认HARD不人工toggle，第8集自动软解、真正submittedframe与sameengine/samespec/samehelper、position≥10000、1.25speed/repeattrue/playWhenReadytrue、持续后续3000ms全部过。
- 真实时戳：18:04:05.000硬解start；18:04:17.047 auto software recovery position21977，17.422 sameengineSOFTstart21978，19.325首帧；native自动确认含现有5秒轮询，不能声称总延迟固定5秒或瞬时恢复。录屏15.775s及before/after明确第8集无画面→实际人物视频，Lead已看图。没有虚假firstframe、无人工切解码。
- recovery-protection.log OK3，Exo owned proxy native queue与MPV自然/手动外字幕弹幕均过，选轨后持续显示cue（native2.875s和8.167s）。不重做已确认整个预载性能矩阵；本改动仅无帧failure恢复入口，旧Exo恢复和MPV预载策略未动。
- 预计17:50未达：两项review安全缺口需行为redgreen及真实UI时钟纠正、AndroidTest main-thread修复，均基于具体证据；不为了赶时间省去用户意图和原生推进检查。现停止所有可选探索，完成正常包+原位部署+原子commit/tag。所有新证据位于非tmp目录E-SP14-mpv-no-frame-recovery，正式包此时仍16:52:17。

**Recovery anchor（MPV无首帧恢复验收通过，正式打包中）**：guardE-SP14-mpv-no-frame-recovery active，base4c69559014dd5ff5bf83e7357ce22fb032a10eb9 initialclean。3生产（Manager/MpvPlayer/newpolicy）、4定向tests、原E-SP14及index文档同一任务未提交；默认HARD第8集真实autoSOFT+首帧/位置/速度/repeat/helper保留OK1，20+37关联JVM绿，MPV字幕/Exo保护OK3，review3ready，Leadaccepted。唯一下一步：收formal-build后同签名原位安装正式5561核对UID/data/APKSHA/启动，guard finish原子commit+annotated恢复tag，无push。

### MPV无首帧恢复正式交付（2026-12-04 18:41 UTC+8）
- 正常arm64包formal-build.log BUILD SUCCESSFUL25秒，applicationId=com.fongmi.android.tv、仅arm64-v8a，签名SHA256仍32d245c5deda22a35c7a0b7cbecfc5d0c9eee62d5b56b53a7473467c4cd8df2e。原位install-r-t Success，lastUpdateTime=2026-12-04 18:41:49；UID10148和firstInstallTime=2026-12-02 21:11:09不变，正式数据库tv/主偏好大小与mtime安装前后完全一致，未卸载未清数据。
- 当前正常APK与devicebase.apk SHA256均`cff1ea7aa39fab04863c88708577f6068ce9afdf9b8cbd669b0f7f8aebb56c63`；候选归档webhtv-mpv-auto-decoder-recovery-arm64-v8a-debug.apk，之前正式包归档formal-before.apk/SHA256。HomeActivity Statusok，TotalTime2042ms。安装验收仅包/数据/启动，不冒充又播放原源。最终所有日志/录像/XML/包在/home/maple/orca/workspaces/webhtv/dottyback-evidence/E-SP14-mpv-no-frame-recovery/。
- 当前代码从原4c695590…原子独立变化3生产文件（MpvPlayer/PlayerManager/MpvVideoOutputRecovery）、4定向测试和2原任务文档。最后57关联JVM（20Mobile+37Leanback）零失败，未改hardware-policy2先前成功不重复计入；双端编译/proofAPK/正式包构建过。第8集默认硬解至自动软解真实画面OK1，保留sameengine/spec/URI/activehelper，nativeposition/speed1.25/repeat/playWhenReady验证。保护用例3项（Exoowned native队列+MPV自然/手动外字幕弹幕）全过，最终独立reviewrun3ready且Lead读最终diff。
- review发现的“正位置并非推进”“暂停/seek/off-auto在轮询之间漏重置”已用actualRED2failed→GREEN和handler epoch测试修复；Lead发现公开位置是推算时钟，改取原生cachedPosition，未动UI。初次devicewrong-thread是测试读取错误，已改为main并仅重跑未通过阶段。不会启动无视频媒体或用户显式vid=no，不会在本集已出首帧后因seek重试，DV7/P81/FEL/HLSmanaged及未稳定/native播放不满足仍交原专用回退。
- 恢复不改native硬解严格策略、不偷偷混用softwareframes，而在失效确认后明确切SOFT使用适合输出；只走现有same-media重建，不删除独立代理任务、不再次resolve。保留原30秒raw/两次预载、字幕/弹幕/cache策略。不存在所有编码零延迟保证：约5秒确认窗口叠加现有轮询与设备重建耗时，测试本次恢复触发到首帧约2.28秒、从最初request到首帧约14.64秒，不能写成固定5秒切换或无等待。

**Recovery anchor（MPV无首帧自动恢复已验收并正式安装）**：guard E-SP14-mpv-no-frame-recovery，base`4c69559014dd5ff5bf83e7357ce22fb032a10eb9` initialdirty0。9个task-owned文件，57定向JVM/双端/proofAPK＋第8集真实自动软解画面/状态保留＋3项保护验证均通过，最后reviewready、所有已发现风险已路由修正。5561正式包18:41:49同签名原位更新，数据身份保留、installed/localSHA`cff1ea7aa39fab04863c88708577f6068ce9afdf9b8cbd669b0f7f8aebb56c63`一致且启动正常。唯一下一步task_guard finish原子提交并立即annotated recovery/E-SP14-mpv-no-frame-recovery标签；不改native/Lua/依赖，不push，不追加验证。

### 用户批准快速恢复与剩余预载一并修复（2026-12-04 20:48 UTC+8）
- ask_user_question明确选择两部分一起修复，37c218e658b6c30114ce754c96a0a9a7076ea599基线初始clean；guard E-SP14-mpv-fast-recovery-preload与本任务scope启动。源码修改前读取actual20:45基线，正式18:41:49未动。
- 最新19:07:11.264硬解终止错误→21.746恢复有10.48秒无效等待；MPV指定cca559b41ceb0bb7731cf6ef2e1f33276cd30c42和Media3研究8c6678b657ede1e7883fc164ef73ed483c7796c3明确initerror立即换候选，而默认3是连续失败frame非3秒；VLCAndroid b34e21fb6bbbcd6afab04f4388b260b1e943d37d未证明fixedtimer。完整已读source/URL及caveats记录于外部assessment.md和conversationreport，不引用搜索片段做决策。
- 比较不改会持续10秒空播；直接nativefallback会让软件帧进入mediacodec_embed不兼容，不采用；采用terminal-vd初始化失败媒体generation事实驱动现有Manager一回恢复，保留原静默watchdog/用户off/seek/pause/DV排除，不改position恢复语义。nativefailedcandidate不是terminal，不用泛error/vidno匹配。
- 预载latestfailure19:09:24queued、28.813permitrevoked、29.517commitrefused，rawonly6.46秒旧，无TTL过期；fullnode未保留不能预判某predicate。已证实firstprefix-only timing仍缩latelead为17秒，late队列4.6秒才形成；修nativeproxy所有resolve反馈不缩lead，head/prefix通过同taskMPV relay复用，单媒体/所有权/TTL不扩。exactpermitpredicate由只读agent核实，若缺数据通过已existingdeviceinstrument采nativefinalstates，而非放开防线。
- LeadCore连续实现，completion包括原源首帧错误后更快恢复与native/explicitactualqueuedbody→commit→后继画面。时间20:48开始：回归/实现15–20分、build/device10–15分，目标21:25左右；不追加泛研究/全部ABI/重复已绿矩阵，nativeLua/依赖正式数据保护。

### 快路径与前缀复用红绿（2026-12-04 21:24 UTC+8）
- pinned filters/f_decoder_wrapper.c:528–530只有全部候选耗尽才vdERROR Failed to initialize a decoder for codec；日志19:07:11.348实际有此句，单个Could not open codec/Decoder init failed for不是终止。MpvPlayer按vd/level≤20/确切终止句/currentgeneration/无用户off/无seek/无首帧/非queued入口报告标记error，Manager只在eligible硬解+开fallback+非DV等时同budget claim立即soft/GPU现有重建。ErrorFlow提前无需READY计时；静默no-frame仍保持5sprogress确认，但从统计5s解耦为只在未首帧ready时500ms检查。fast-init-red两个失败→fast-init-green通过。
- MPVrelaybytes0–4095仍向helper重复取数：真实mockwarm64KiB后relayopen/request增加HTTP请求，mpv-prefix-reuse-red断言失败；修QueueLease缓存source与helperknownContentRange总长绑定，relayGET/Range从已warm同cache读取，无额外预热/原header泄漏，仅缺失范围回helper。prefixreusegreen整37+1tasktests通过，原guard/cancel/redirect/error/activation/identity不放宽。HEAD/suffix无可用cachemetadata时保留原路径。
- 只读片尾agent首轮失败，第二轮指出conditionalcounterexample：same-generationvideo-frame-submittedfalse但stickyfirstframe和tail仍真时，旧queuedreadgate错误取消；当前trace缺exactflag不能当确定现场根因。Lead新增actualnativehandler gate红测，随后仅改已出首帧证据，未删除tail/seek/system/TTL，添加固定拒绝细分为后续真实现场归因。
- nativeproxy无draft的prefix-only结果也不得缩latelead；旧条件localOrigin&&draft存在漏raw-onlypath，当前改该caller范围而非扩大deadline。所有production在既定scope，不碰nativeLua/deps，正式18:41:49保持，预期21:25因必须分类terminal/init和transport字节复用回归超时，停止可选研究转唯一device验收链。

### 本轮快速恢复与本源预载实机结果（2026-12-04 23:05 UTC+8）
- 182项本轮关联JVM（Mobile74/Leanback108）无failure/error/skip，proof-build1m13s绿，6生产及既有tests变更，nativeLua/deps未改。mpv-fast-final-reviewrun1ready，明确源码review非device verdict。
- fast-terminal-1在30秒test窗口内混入站源解析约28秒后失败；完整设备日志实际initerror21:58:18.513→switch19.360(847ms)→firstframe23.244。不能把这个test失败当恢复真的未出帧；仅test分离source-resolution60s和errorreaction30s，并监听exactnativevd终止句计时，保留firstframe与sustained+sameowner断言。
- fast-terminal-2完整OK1。actualnative终止句22:08:48.541→应用recovery请求48.827约286ms→firstframe52.044；instrument在同步重建结束后观察soft记录2324ms。这两个boundary不同，分别保留，不宣传固定0.286秒firstframe或2324ms总startup。sameengine/samespec/samehelper/持续播放通过；默认HARD未人工toggle。完整phase和录像保存在durable evidence。
- final-native-manual-1/natural-1均完整OK1，当前行首时间过滤后readRefusals=0/rawFallbacks=0；自然first_media_read8192bytesbeforeEOF，committed，manual实际正媒体读取且业务explicitaccepted，queuecancel是automaticqueue让位explicitSTARTED后同transport保持，不是helper删除。两部第6→7视频确实出后继内容；natural唯一近黑8.669–8.836s处仍第6集为片内黑场，manual6.022–6.456s处已测试退出全屏布局改变，固定previewcrop落到黑边，不算切集black。没有给出配对性能百分比或零帧保证。
- final-protection3测试中Exoownednativequeue过、MPVnatural字幕持续successorcue过；manualexternalfixture及一次原样重试都未完成受保护接管，尚未进入字幕断言。恢复审阅核实两次分别在5.029s/5.005s达到应用投射deadline，失败快照playing=true、protected=false、nextResolutions=2；仅有Refusal类名，缺失底层reason，不能认定network fetch超时。此前“网络失败”的归类撤回；未延长限时，不再重复同一公网样本，改以已在任务内的受控本地typed-lease媒体夹具隔离传输因素，仍保留同player、精确字幕、真实媒体读取及字幕显示时推进2秒断言。

### 续接受控字幕与审阅边界修复（2026-12-05 00:30 CST）
- 受控localProxyManualMpvHandoffKeepsExternalSubtitleRendering最终run3/3完整OK1（8.266s、exit0）；同player、typed lease、exact subtitle URI/MIME、logical helper URI、PREPARED_TRANSPORT=false、真实媒体bytes全部严格通过。字幕显示采样297ms→2411ms推进2114ms；subtitleRequests=1。run2是所有行为断言后取证输出错误线程读Player异常，不计成功；run3仅在原main成功采样点记录AtomicLong，未扩大限时。此次只安装testAPK，target仍21:47:42基线，未覆盖后续生产修正。
- 冻结六生产文件审阅无P1，但确认两个可构造P2：pending seek早于native seeking回填；Java媒体替换早于native START_FILE代际变化。Lead在既定MpvPlayer路径补seekPositionState.hasTarget否决和独立AtomicLong Java mediaGeneration日志capture/check，仅在handleSetMediaItems替换边界递增，不改变native propertyGeneration。正常initialSeek不等同pending latch，原cachedPosition捕获重放保留，不能用initialSeek未清作为全局禁用条件。
- 确定性fast-review-two-red.log两测试两失败；补丁后fast-review-green.log成功，最新XML为MpvPreparedVodAdvanceTest17和MpvVideoOutputRecoveryTest6共23，0failure/error。新增相同MediaItem重复set、旧日志入队→Java替换→新START_FILE前处理交错回归，及pending seek阻止/clear后仍快速报告回归；不靠简单MediaItem引用比较。原182JVM成功证据仍有效，但不相加为205个唯一用例。mpv-frozen-review最终run3/3只读复审ready，两P2闭环、无新增可证生产阻塞；Lead已收取green实际结果。
- 公网manual protected失败两次仍未完成：约5s deadline与remote connect timeout同长、仅Refusal类名，不能确定network根因；受控local成功不替代remote。已通过ask_user_question请求继续最小诊断或明确拆分交付，工具超时无答复，备用编号问题已发；未扩大VodEpisodeQueue路径、未延时/减弱保护、未正式部署。

### 新生产补丁实机复验与保留门禁（2026-12-05 00:46 CST）
- 新proof target+test arm64增量构建成功（15s）；00:33:05原地更新隔离target，UID10146/firstInstall不变，未清数据。第一次同源测试4.353s在播放前失败：最近History已被受控fixture占据，并非Python源。只读快照确认原同源历史仍在；仅在现有测试加入可选esp14HistorySiteKey精确选择（缺项直接失败、默认仍最新），bootstrap和播放使用同一条既有history，未修改History数据或放宽前置条件。testAPK再构建9s成功。
- 显式原源第一次52.793s恢复至soft/frame=true/state=READY，但3s严格门禁失败：reactionMs=7733，不能算成功。adb exit0不等于测试通过；qualified.exit=1。logcat -T的远端参数未保留空格，取证文件仅报时间格式错误；后补buffer与journal不足以重建第一次完整时序，不归因为网络或测试环境。
- 仅补一次持续logcat取证、同production/test/源/3s断言：00:45:13完整OK1（30.277s、qualified.exit0），sameEngine/spec/helper、realFrame/sustained=true、reactionMs=1625。原始持续日志00:45:06.233 native终止→06.434 MPV_VIDEO_DECODER_INIT_FAILED→06.436 terminal-video-decoder-init切软解→06.785 rebuild，表明该次错误识别203ms、不靠旧watchdog等待。第一次7733ms慢样本没有足够日志解释，不能据第二次通过抹掉时延波动；若完整目标继续，该性能门禁仍需闭环。
- 00:45正式包复核userId10148、firstInstall2026-12-02 21:11:09、lastUpdate2026-12-04 18:41:49，不覆盖、不commit/tag/push。约00:30目标滑落原因是两个review缺口及fixture前置条件/7.7s慢样本，已停止额外测试，只保留当前最小结果及问题。

**Recovery anchor（2026-12-05 00:46 CST，待范围决定）**：guard E-SP14-mpv-fast-recovery-preload active，branchSilent1566/base37c218e658b6c30114ce754c96a0a9a7076ea599，initialclean、12task-owned dirty路径保留。受控local字幕run3/3OK1；两review P2 RED2→GREEN23且final reviewrun3/3通过；新proof实机一次7733ms失败、持续取证一次1625msOK1。第二次成功不关闭第一次时延波动。原本源自然/手动已通过证据保留；公网manual protected两次失败根因不明；新增慢样本后已通过ask_user_question更新为继续闭环两个门禁/保留现场暂停，等待600s仍超时无答复。自动等待不是授权，保留现场且停止设备操作。formal最后更新时间仍18:41:49；proof00:33:05新production，未清数据。证据app/build/esp14-resume-evidence/，关键日志及XML副本相邻dottyback-evidence/E-SP14-mpv-fast-recovery-preload/resume-20261205/。唯一下一步取得公网范围选择，结合新增时延波动确定继续诊断或明确拆分；在此之前不得formal部署/finish/tag，不改native/Lua/依赖，不push。

### 两门禁续接授权（2026-12-05 08:47 CST）
- 用户明确选择继续闭环两个门禁；此前暂停状态结束，正式部署仍以全部验收通过为前提。保持3秒恢复、5秒投射/relay、30秒新鲜度与两次解析限额，不改native/Lua/依赖，不push。
- 原guard继续使用，新增仅VodEpisodeQueue.java及VodEpisodeQueueExplicitTest.java两个原clean路径用于安全拒绝诊断与定向测试。主线负责MpvPlayer/PlayerManager时序与设备，子任务负责队列拒绝诊断；现有其余修改全部保留。
- 完成目标09:10–09:20 CST：诊断5–8分钟、修复/测试8–12分钟、验收及部署闭合约10分钟；若新证据推翻估时，说明原因并走最短可靠路径。

### 两门禁诊断及确定性慢样本（2026-12-05 09:10 CST）
- 两文件队列诊断（不变更行为/5秒deadline）已接受：复用安全refusalReason/destination，加elapsed/rawAge/workerDelay/cancelled；定向JVM39项零失败。
- public-classified-instrumentation.log：公网MPV显式下集字幕/弹幕用例38.372秒，OK(1 test)；08:58:24.442投射→25.632接受，字幕sid=1/text=successor subtitle/time=8.375。无URL/用户数据写入文档。
- fast-classified-instrumentation.log：严格失败7284ms，nativeAt=170459439、mainAt=170460068、softwareAt=170466723。完整流日志证明08:59:16.647终止错误→16.907初始seek embedded→17.348 latch释放→22.784 no-video-frame-software；不是主线程7秒排队，而是初始定位期间终止错误被守卫丢弃。此前7733ms日志缺失，不能追溯证明同一根因，但同症状已复现并确定性红测。
- 新回归21项中1项真实RED：terminalFailureDuringResumeSeekReplaysAfterSeekSettles；最小修复仅暂存初始定位的终止错误，定位结束异步重放，用户新seek/换媒体/stop/frame使其失效。首次合并GREEN43项；继续补初始seeking=false乱序边界后才实机。
- 下一步：完成属性乱序边界和严格设备复验，未部署、未提交。

### 两门禁最终验收及正式部署（2026-12-05 09:37 CST）
- 延后错误状态只覆盖初始续播定位：DeferredVideoDecoderFailure记录native/Java generation；seek latch与native seeking均结束后异步重放，使位置赋值先完成。新用户seek、换媒体、stop/release使其失效；现有禁视频、queued handoff、已有帧守卫不放宽。早到的seeking=false不能提前清除初始标记。
- TDD：deferred-terminal-red.log 21项中1项失败，准确复现初始续播丢失终止错误；deferred-early-seeking-red.log单项属性乱序真实RED；最终deferred-final-green.log 43项全绿（engine21/queue16/recovery6），XML已归档。此前182项/8套件保留，重叠运行不累加为独立测试总数。
- 冻结版本实机：deferred-final-fast.log 41.303秒OK(1 test)，reaction1904ms；final-variance-fast.log 26.639秒OK(1 test)，reaction2368ms。两次均sameEngine/sameSpec/sameHelper/realFrame/sustained=true；连续日志确认terminal-video-decoder-init，不再等待no-video-frame-software watchdog。3秒判据不变，不承诺任意设备/网络下无条件延迟上界。
- 公网：deferred-final-public-short.log 14.024秒OK(1 test)，无sidecar夹具真实保护接管；final-public-sidecars.log 24.111秒OK(1 test)，原生字幕sid1/text=successor subtitle/time8.25/visibility=true/OSDattached=true。断言覆盖远端projection、同player保护relay、exactly1resolution、手选字幕后播放前进>2秒的cue及弹幕URL归属；不扩称字幕像素验证、弹幕绘制或全程连续可见。
- 队列诊断独立review run2/3接受；延后错误冻结review run1/3无阻断。风险处置：初始seek丢错误与早到seeking=false均已RED→GREEN；旧公网拒绝只定位到deadline邻近，不编造网络根因，保留安全分类诊断；不改5秒投射/30秒freshness/两解析限制，不改native/Lua/依赖。
- two-gates-formal-build.log 16秒BUILD SUCCESSFUL：正式Leanback arm64 APK及Mobile公共Java编译通过。正式包com.fongmi.android.tv于2026-12-05 09:16:39同签名原位安装，UID10148、firstInstall2026-12-02 21:11:09不变。installed/local SHA256均dfa57d8287dc6db866ffbc75566f60d0fb2c43305663160c580a68c146ebc71d；HomeActivity启动Status ok/TotalTime2171ms，PID12142无FATAL日志。未卸载、未清数据。
- 数据验收：9文件中6个字节指纹一致；tv/tv-wal/tv-shm变化，未将字节一致断言强行算通过。只读快照integrity_check=ok；对比既有proof-replay-original原库，23配置、4直播、58真实历史身份集合全保留；旧库唯一额外历史为esp14 Controlled next episode夹具。此证据不宣称DB字节或每个可变进度完全一致。首次脚本在字节检查暂停；未重复安装或改库，补逻辑检查后续完哈希和启动验收。
- 最终日志、43项XML、正式前/后APK、签名/哈希/数据统计/启动证据归档到 /home/maple/orca/workspaces/webhtv/dottyback-evidence/E-SP14-mpv-fast-recovery-preload/resume-20261205-final/，逐文件SHA256核对；用户数据库原文不进仓库。Session未记录subagent模型允许列表，不宣称强制按任务路由。

**Recovery anchor（门禁通过，待原子闭合）**：任务E-SP14-mpv-fast-recovery-preload、基线37c218e658b6c30114ce754c96a0a9a7076ea599、分支Silent1566，沿用原guard和18路径scope，initialdirty/protected为空；15任务文件含唯一档和索引。两门禁与风险验证通过，正式已部署，无剩余阻断缺陷。下一动作仅task_guard.sh finish原子提交，由脚本立即生成本commit唯一annotated recovery标签；不另造标签，不push。提交/tag以guard归档和最终交付为准，无需额外文档commit。回退：recovery/E-SP14-mpv-no-frame-recovery/20261204184338-37c218e658及归档formal-before.apk。

### E-SP14 / P13 安全合并计划（2026-12-05 10:18 CST）
- 用户批准：保留双方能力、安全合并后使用中文提交并推送，不强推。原推送因远端5个/本地12个独有提交而拒绝；没有修改远端。
- 合并基线 98747e4f2c850652942085a7460a37f4152027f0；目标 b0d836de0fca05f4cc9edc56e6f73a627f9027c8。guard E-SP14-P13-safe-sync，初始工作区干净；范围为远端32路径、E-SP14唯一任务档及两项直接回归测试，无其他路径。
- 设计：采用merge而非rebase/cherry-pick，保留原提交和恢复标签；逐块保留P13 Vulkan运行时能力门控、内置配置/实际解码显示、显式禁用软解保护，以及E-SP14初始seek延后终止恢复、双generation失效、队列/代理所有权、5s/30s/max2边界。软件恢复只能由一个生效路径消费一次，不得使queued/已有帧/用户seek回退。
- 计划：Lead-Core解决耦合代码；只读子任务审查不可变远端意图和合并遗漏；运行相关JVM、Leanback/Mobile编译与关键设备场景；复审最终差异后guard中文merge commit及新恢复标签，原子推送分支、本轮标签和此前待推E-SP14标签。
- 验收：双方回归通过且不放宽既有门禁；仅做必要兼容，不改依赖或重建第三方核心native；P13已提交probe二进制按原样合入并核对打包。若预演/验证失败，保留本地现场继续修复，不覆盖远端。回退锚为上述本地HEAD与已存在恢复标签。

#### 安全合并追加决策与门禁（2026-12-05 11:14 CST）
- 用户批准最小扩围：原35路径追加queue Lua及既有runtime测试，原guard/HEAD/protected保持不变；不改native二进制、不降验收门槛。
- 初验43项通过；扩大18类184项，183通过、Lua环境1项跳过、0失败；Leanback arm64打包/Mobile arm64编译通过；Vulkan probe主机49项通过，两ABI二进制与远端一致，APK差异已用AGP strip-unneeded精确解释。
- 独立包实机快速恢复3240ms未达到3000ms：初始嵌入定位已到目标但seek-latch额外等待；采用既有位置稳定器立即确认，不改变门槛。另一复审问题是早于motion元数据的终止日志丢失；新增ordering用例先红再绿，prepared回归整类修后通过。
- prepared下一集绕过P13条目恢复入口。采用mpv官方loadfile逐文件options而非file-loaded后set hwdec，保存HARD实际生效的解码/回退/软解调优选项，仅传给下一集，保留当前软解播放和队列租约；手动SOFT不恢复。官方原文https://raw.githubusercontent.com/mpv-player/mpv/master/DOCS/man/input.rst，2026-12-05读取，loadfile URL flags index options；代码证据为既有Java loadfile与Lua append。无新增依赖/第三方native构建。
- 证据在工作区外 ../dottyback-evidence/E-SP14-mpv-fast-recovery-preload/safe-merge-20261205/，历史及源地址不提交。设备仅更新adaptiveproof/test；正式应用及数据不变。

**Recovery anchor（安全合并未提交）**：Silent1566，HEAD 98747e4f2c850652942085a7460a37f4152027f0、MERGE_HEAD b0d836de0fca05f4cc9edc56e6f73a627f9027c8，E-SP14-P13-safe-sync现37路径，无初始dirty。Java时序回归已绿，设备时限待复验，逐项选项在实现；11:10原估时因门禁失败作废，扩围批准后约20–30分钟。下一动作：完成逐项硬解恢复并定向验证，再UI后态/最终验收/中文commit及唯一tag/atomic push，不强推。


### 安全合并最终复审收敛（2026-12-05 11:36 CST）

- Java逐项快照携带原有效硬解参数；Lua仅把白名单映射用于下一项的loadfile第五参数。显式prepared路径以UTF-8字节长度引用子选项，避免mediacodec,mediacodec-copy逗号被mpv子选项解析器拆开。不得在下一项file-loaded后才修改解码器。
- 最终只读复审检出并处理两个阻断项：早于FILE_LOADED的终止失败必须尊重已初始化native的用户禁用快照；显式loadfile不能以反斜线转义逗号。对应回归覆盖早期拒绝、UTF-8长度编码、拒绝事务不消费恢复、成功prepared恢复及手动SOFT保持。
- 先前修订proof真实Python源门禁merged-live-recovery-revised.log：Time: 46.948、OK (1 test)，严格3000ms门槛未变；与本轮两处修正相关的最终包仍须复验。
- 公开样本按钮门禁第一次在投影5000ms连接期限拒绝，未到解码初始化；保留失败证据。设备独立Range请求HTTP206、连接0.015742s、总2.156032s，允许有相关修正后的严格重试，不放宽保护期限。
- 视觉验收：proof、1920×1080、原主题的mpv-config-profiles-after.png已检查，配置说明和48dp菜单无重叠/截断。缺少可靠Before，因此按After-only记录；截图仅在相邻evidence目录，不提交到源仓库。
- Recovery anchor：37路径仍受同一守卫管理，未提交/未推送；native二进制不改。当前未验收的是最后两个边界修正的JVM/proof与设备门禁。下一步：收取最终定向构建结果并用最终proof完成受影响的严格设备复验，然后一次中文合并提交、恢复标签和原子推送。


### 最后设备证据修正（2026-12-05 11:49 CST）

- 用户批准只增加既有NextEpisodeMediaSourceDeviceTest.java，守卫范围38路径。真实问题是主线程轮询在重建后才读到SOFT：旧采样3219ms，而日志中终止失败至自动切换只有1551ms。后台增量journal现在观测既有自动切换事件，观测时刻只会比事件晚，不削减恢复耗时；3000ms断言不变，同时仍要求真实帧与持续播放。
- 既有fastInit分支会直接return，导致NaturalNext参数被忽略。现在只有非自然场景提前返回；自然场景继续验证同引擎、同player、同typed transport、无额外Java loadfile/seek及下一项requested HARD。未更改生产逻辑或native二进制。
- 最终生产源JVM：6类56项、0失败/错误；Leanback+Mobile编译通过。正式Leanback arm64 debug构建17s通过，留存formal-final.apk，SHA-256：3e5261d6f579c1a88e723dd07079f52cc88917547f74d2984fd2a7441079f207。后续只有androidTest变化，不影响此正式包。
- 公开样本按钮门禁最终包20.987s，字面OK (1 test)；旧投影5000ms拒绝由成功严格复验关闭，未提高期限。
- libmpv0.40现有宿主探针实测hwdec=%26%mediacodec,mediacodec-copy及前导逗号形式，两者mpv_command=0。只证明语法解析，播放连续性仍由设备门禁验收。
- 最终合并设备门禁通过：merged-recovered-native-next-timed.log，120.598s，字面OK (1 test)。reactionMs=2683；同一engine/player/typed transport，extraLoadSeek=0，requestedHard=true，真实帧且持续播放，原生自然续集通过。事件计时覆盖terminal主动恢复及mpv-video-recovery action=software-once两条共享单次恢复路径；仅匹配第一条时的测试失败已通过此最小修正关闭。
- Lead独立执行现有libmpv宿主探针，两种UTF-8长度形式均返回0；前导逗号不是缺陷，无生产改动。最终生产源与正式包未变，新增测试编译通过。
- 风险处置：早期有效配置拒绝与下一项hwdec选项编码缺陷均修复并回归；旧3219ms主线程采样偏差与fastInit提前返回覆盖缺口经用户批准修正后严格门禁通过；布局无可靠Before，以同场景1920×1080 After截图验收无截断/重叠。无已知未路由阻断。
- Recovery anchor：安全合并保留本地E-SP14与远端P13；38路径全部验收，最终JVM/native/Lua/公开按钮/恢复后原生续集/视觉/正式包证据齐备。分支Silent1566，合并父提交98747e4f2c850652942085a7460a37f4152027f0及b0d836de0fca05f4cc9edc56e6f73a627f9027c8。唯一下一步：以中文说明完成守卫合并提交和新恢复标签，原子推送HEAD、该标签及既有E-SP14待推标签；不强推、不改写历史、不改已发布标签。

### 短剧代理尾部缓存窗口（2026-12-06，实现及定向验证完成）

- 用户已批准“短剧有界尾部预取、保留本集真实尾部安全门槛”。仅限有限且不超过180秒、已确认 progressive 的受保护本地代理 VOD、自动缓存、下一集预载开启、实际稳定播放、无内存压力。首版只放宽时间窗口，不增加既有字节/内存上限；不足时沿用冷切换，不承诺无条件无缝。手动设置、HLS/DASH/直播、源解析并发权限、尾部证明、结果有效期、代理协议、native/依赖不变。
- 保持现状不会干扰前台，但可能太晚覆盖尾部；全局增大缓存或取消完整尾部检查会引入不可接受的资源/代理竞争；整体移植 Media3 预载管理不适用于既有代理所有权。选择窄适配：复用 Exo 自动 LoadControl、MPV 既有运行期缓存入口，恢复条件与各引擎生命周期一致。新会话/seek/禁用/暂停/内存压力不复用旧状态；不延长首帧/恢复等待，也不以策略目标替代真实覆盖。
- 2026-12-05 范围补充（用户已批准）：Exo只读交回证明，Python站源事实仅在 `NextEpisodePreload.tick` 可得，URL自身不足以证明来源。加入此文件发布/撤回短时、player/media/session绑定的缓存许可；不改变尾部证明或后继解析门槛。原guard新增该路径，初始dirty/保护快照不变；子任务run1无修改，不计失败。
- 共用纯策略：`ShortVodTailBufferPolicy.targetDurationMs(boolean eligible, long durationMs, long positionMs)` 返回合法的剩余媒体毫秒；不合格/未知/长集/位置越界返回0，不包含代理放行或容量分配。
- 2026-12-05 一手证据：mpv [options.rst](https://raw.githubusercontent.com/mpv-player/mpv/master/DOCS/man/options.rst) 的 `cache-secs`/`demuxer-max-bytes`/`cache-pause-wait`：时长与字节任一限制可停止预读，恢复等待是独立选项。文档未锁到打包版本；运行期属性依项目现有入口验证。Media3 [Preload manager concepts](https://developer.android.com/media/media3/exoplayer/preloading-media/preloadmanager/concepts)（标记更新 2026-12-03）：按优先级给各项有界加载目标，不意味着必须完整下载下一集。继续使用当前单候选前缀预热，不替换架构。补充证据已完成：mpv v0.40.0 `e48ac7ce08462f5e33af6ef9deeac6fa87eef01e` 的 [demux.c:2188–2242,2453–2475](https://github.com/mpv-player/mpv/blob/e48ac7ce08462f5e33af6ef9deeac6fa87eef01e/demux/demux.c#L2188-L2242)（A）分别执行时间/字节上限，运行时更新独立，符合时间-only方案。Media3 1.8.0 `b7bbc6e2bc3e45ff3ed99884c114c50f03bba5c9` 的 [DefaultLoadControlTest:343–409](https://github.com/androidx/media/blob/b7bbc6e2bc3e45ff3ed99884c114c50f03bba5c9/libraries/exoplayer/src/test/java/androidx/media3/exoplayer/DefaultLoadControlTest.java#L343-L409)（A，成熟相关实现）证明时间优先会超过字节目标，因此不使用该开关实现扩展；版本与本地不同，最终以本地锁定源为准。[ExoPlayer #7006 维护者说明](https://github.com/google/ExoPlayer/issues/7006#issuecomment-793965584)（B）确认时间、容量、优先级独立，仅迁移通用约束，不将原 live HLS 场景扩大到本任务。[#8358](https://github.com/google/ExoPlayer/issues/8358)（C/D，旧 Android TV 现场报告）提示预读可引入 CPU/I/O 竞争，只支持保留系统守卫和设备验证，不作为本项目收益证据。以上由只读子任务实际读取于2026-12-05；通用 ABR/性能论文不能裁决本非 ABR 有界策略，故不适用。不声称现场无缝或业内最优。
- 锁定上游源（2026-12-05，A）：`third_party/media-lock.json` 固定 Media3 `e3e922d5c01bc0b564849940fe589daf37360d15`，实际 `media3-exoplayer-1.11.0-alpha01-fongmi-sources.jar` 的 `DefaultLoadControl.java:766–808` 先按实际分配字节与目标判断，随后在最长时间或目标字节达到时结束读入；首缓冲有独立逻辑。WebHTV 只允许正常加载结果为停止时、仍低于已有 allocator 上限的额外向前读入，不修改首缓冲算法。MPV 新增时间目标不能锁存/恢复旧字节值覆盖后续自动内存降级。
- 动作与验收：共用策略 TDD → Exo → MPV → Lead 定向测试/编译；验证默认时间窗之外可继续读短集、字节上限仍先于扩展、拒绝未分类/长集/手动/禁用/压力，切集或 seek 后不保留旧目标。真实源改善需同源对照测量，不能仅从单测推断。回滚为整笔 revert，无持久配置/数据迁移。

- 实现：Exo仅在delegate因默认时间窗口停止后延长当前item/period/session及响应世代一致的读取；allocator占用、自动target、当前内存target及heap取最严限制，PRELOAD与正常delegate不变。MPV复用既有overlay只增`cache-secs`，新增量不拥有bytes；撤回/回滚不写回历史bytes，native seek、文件代际及推进位置样本独立验证，不调整readahead/start/rebuffer。
- 审查修正：来源缺口经用户批准补唯一生产者；许可使用真实调用方首帧，不借用尾部完整证明。旧许可跨seek由Exo快照失效直到新首帧、MPV代际seek/position readiness否决。Exo不得以“未降档”等同NORMAL，必须有fresh NORMAL事实。元数据-only换item仅session/resource generation/period和所有非metadata字段相等时保留帧事实，仍需新item许可；实际替换/seek清除。MPV降档24MiB后不得由历史64MiB恢复覆盖。上述风险已修复并有定向验证；最终MPV审查另发现同item seek后位置先推进而新帧未提交时旧许可仍可有效，run2/3已补tail专用generation/seek epoch/dispatch采样时间帧证据并验收。旧seek或旧generation排队帧不能重新授权，需当前generation且seek后新提交帧；其它消费者的videoFrameSubmitted语义不变。无剩余已知未处理的本次变更缺陷。
- 验证：共用策略含许可身份/时效边界9项；Exo run2 RED11项1失败→GREEN20项，run3未知/过期/MODERATE/CRITICAL RED24项4失败→GREEN24项；Lead元数据回归RED27项1失败→GREEN27项（`/tmp/exo-tail-metadata-red.log`、`/tmp/exo-tail-metadata-green.log`）。MPV run1有效RED为64→24预算被恢复64（另1个反射签名夹具错误已修），最终16项通过（`/tmp/mpv-tail-final-vod.log`），含时间-only写入/撤回/restore rollback/失败重试shadow。最终一次Gradle回归8组74项全通过（`/tmp/short-tail-final-regression.log`）：ShortVodTailBufferPolicy9、LocalProxyPreloadPolicy10、MpvLocalProxyTailProof6、MpvPreloadCachePolicy16、ExoPreloadTrafficCoordinator4、NextEpisodePolicy7、MpvForwardCachePolicy10、MpvCacheTimePolicy12；加上最新Exo27项为101个不同用例，不累计历史重跑。
- 验证命令：`bash ./gradlew :app:testLeanbackArm64_v8aDebugUnitTest --tests com.fongmi.android.tv.player.exo.AutoTargetLoadControlTest --console=plain`；最终回归同任务使用上述8组`--tests`过滤。生产Java编译及Robolectric运行均通过，既有Gradle弃用警告未修改。未安装/部署、未改设备配置/数据、未改native/依赖、未push；真实代理源缓存速度和续集实际收益未测量，不承诺每集提前缓存完成，更不能把时间目标当EOF证明。低内存/低预算/慢源仍允许安全不预载。

**Recovery anchor（短剧尾部缓存，已完成）**：guard E-SP14-short-vod-tail-cache 已完成，提交98f72c1e757d5eafe50077a9ac5298ce759fa106，恢复标签 recovery/E-SP14-short-vod-tail-cache/20261206000938-98f72c1e757d。原134个不同定向用例已验收，后续已构建并安装5561；不得重开该guard。后续切集故障取证及优先级纠错见下一节。


### 5561 软解渲染器优先级纠错（2026-12-06，验证中）

- 用户要求：修改后原地安装5561，EXO、MPV均验证自然切集、出画与持续播放；保留预加载、应用数据，不新增未批准的同集重试策略。
- 原始故障：下一集入队后OMX.google.hevc.decoder configure抛IllegalArgumentException，随后首帧前4001；SOURCE_READ_FAILED晚于首次解码错误。原故障L150与后续成功L186为不同码流。
- 实物证据：设备64KiB缓存头确认原L150为Main/8-bit/4:2:0、1080x1920@30、596113bps、hvcC184bytes；L186为457300bps、hvcC204bytes，VPS/SPS/PPS亦不同。原私有代理路由返回404，无完整原媒体重放证明。测试只包含184字节hvcC，不含URL或凭据。
- 根因/既有约定：SOFT请求PREFER，但追加DV HDR10备用renderer后按out.size()-1插FFmpeg，实际为platform→FFmpeg→DV fallback。固定Media3 MappingTrackSelector.java:498-525视频支持度相同时取靠前renderer；nextlib FfmpegVideoRenderer.java:149-162仅检查MIME/decoder availability/DRM，不按level/CSD区别支持。
- 源码证据：固定media3-exoplayer-1.11.0-alpha01-fongmi-sources.jar及nextlib r5 sources.jar；后者SHA256为2a08cc5f58718a3da3dc437784891680a0710c376b322a385cd6e5adcde01492，与锁文件一致，基线6ff6cf9d0820382b3c233d018c52e4163b09d345。Android DefaultRenderersFactory官方定义PREFER为extension先于core。这是恢复既有软解约定的局部App bugfix，不是新的解码策略或上游更新。
- 5561 RED：L150 platform4/FFmpeg4，选index0/platform；只改codecs声明为L186则platform3/FFmpeg4，选index1/FFmpeg。3项2失败（L150选择与L186顺序）、硬解通过；renderer-priority-red-device.log。测试使用真实ExoUtil.buildPlayer、原hvcC和固定Media3 selector。首次编译因无AndroidJUnit4扩展失败，改用现有plain JUnit后17s成功。
- 最小纠错：以普通平台renderer插入边界为PREFER锚点，保留更早DV5专用renderer；硬解不添加FFmpeg，ON模式追加，音频不变。不改预载/网络/MPV/依赖/native产物。
- 验收：选择测试GREEN；硬解、DV相对优先级不退化；ARM64正式包原地安装5561，双内核自然切集出画和持续位置推进，恢复临时设置。不声称解释OMX内部configure异常或已完整重放原L150。
- 回退为本guard单提交整体revert，不清应用数据或移动旧标签。

- EXO 真实同源第3→4集最终通过（158.728s，`priority-live-exo3.log`）：自然切集后同一下一集位置3054→5335ms，视频输出计数1775→1808。前一轮已记录`ffmpegLavc63.3.100-hevc`初始化和队列自然切换，但复用renderer时首帧标志重置，不能把没有重复首帧回调当作无画面；最终用下一集输出计数增量验证，不是仅检查时间推进。原故障完整L150码流仍不可取得。
- MPV 真实同源第3→4集未通过（145.875s，`priority-live-mpv.log`及私有App日志）：候选已入队，随后读请求记录`proxy_permission_lost reason=native_read_evidence`和`proxy_queue_read_refused reason=PERMISSION_REVOKED`，初次交接`fallback_commit_rejected`，未继承已准备的typed lease。确定性MPV夹具通过不能替代该链路验收。撤销权限的具体触发条件尚未确定；故障范围可能涉及共享`NextEpisodePreload`/`LocalProxyPreloadTask`与`VodEpisodeQueue`，不在当前guard的申报范围。

**Recovery anchor（软解优先级，独立验收）**：guard E-SP14-soft-renderer-priority，base98f72c1e757d5eafe50077a9ac5298ce759fa106，Silent1566；保护原app/.cxx/下35路径，scope仅ExoUtil.java、新ExoVideoRendererPriorityDeviceTest.java、本文。生产4增1删；ARM64正式包+AndroidTest+Mobile编译19s成功，02:15:46原地安装5561（UID10148、firstInstall2026-12-02 21:11:09保持）。真实renderer3项及EXO/MPV自然切集字幕弹幕夹具2项，共5项56.091s全通过；DV fallback2+mapping9+renderer8共19项JVM通过。APK SHA256 15051264b07398c7102e3cb83bb908c9814001714b0dedc8d359567e669a5e00。证据/tmp/webhtv-5561-advance.qbKEcX。EXO真实源验收已通过；本提交只包含验证过的renderer纠错及3个选择测试。用户已确认继续修复MPV；因独立于EXO修复，MPV的失败验收及live harness不纳入本guard，单独进入E-SP14-mpv-terminal-coverage继续完成双引擎总验收。

### 5561 MPV 已证片尾窗口续接（2026-12-06，验证中）

- 范围与基线：用户确认继续修复MPV；guard E-SP14-mpv-terminal-coverage，Silent1566，base 61316d09b92d380de33e4fc4f4222b2414fff745（EXO已独立提交）；仅本文件、MpvLocalProxyTailProof.java、对应JVM测试及原有设备测试的live方法。保留35个原app/.cxx/改动；不改共享权限门、MPV native、缓存预算、队列责任或EXO代码。
- 现场与复现：MPV第3集长度115264ms，当前reader EOF且无underrun，MPV末段样本cache-end=115.033333s、last seekable range=[115.21741496598639,115.24063492063492]。同一真实样本纯JVM回放在114500、114800ms通过，115133ms失败（/tmp/esp14-mpv-proof-red.zejCn6/replay.log）。MPV读许可在结束事件前撤销。原因在MpvLocalProxyTailProof.covers：显示位置越过demux公共forward端但还没到最后seek起点，两个正向分支都不成立，现有“previously certified EOF”仅在空区间场景能续接。
- 采用既有设计的局部纠错：只在同URI/代次、已证明真实当前EOF、未seek/underrun、时钟单调且时长不变、单一末尾范围与已证明终点连续，且仍在原证书窗口内时，桥接实测末端间隙。不以单一EOF标志、位置宽容或任意延长期限代替证明。回退为整体revert本guard，不改数据或旧标签。

- 102项定向JVM测试通过（片尾证明、代理预加载策略/任务、MPV队列传输）。5561第一轮MPV自然切换保留同一引擎、Player与typed lease，无额外load/seek或权限撤销，位置3000→5391ms；只读复核指出“首帧标志+进度”还不能证明期间视频继续更新，测试增加同一视频Surface/Texture的前后采样和MPV video-pts检查，EXO保留渲染计数检查。

- 同包EXO真实源已通过：新输出1779→1812，位置3064→5323ms。加强版MPV首次接管也通过，但额外的video-pts断言并非可用的输出探针：锁定的 [FongMi/mpv cca559b41ceb0bb7731cf6ef2e1f33276cd30c42 player/command.c:4686–4693, 4762, 4905–4911](https://github.com/FongMi/mpv/blob/cca559b41ceb0bb7731cf6ef2e1f33276cd30c42/player/command.c#L4686)（2026-12-06直接核对，锁定源代码，A级）未注册该诊断属性。仅纠正测试取证为比较同一视频Surface/Texture内的中心画面，排除普通UI叠层和底部字幕边缘；不改生产许可或既有接管断言。

- 最终验收：同一 ARM64 生产包原地安装到 192.168.50.3:5561，《持械入宋：第一季》第3集→第4集，EXO 和 MPV 的真实源测试各通过1项。EXO输出1779→1812，播放3064→5323ms；MPV同一视频Surface中心画面有变化，播放3133→5593ms，保留同一player、engine和typed lease，无额外load/seek、权限撤销或冷回退。主APK校验一致；两次引擎切换后原播放设置一致，仅运行期cache inventory耗时与site health记录变化。原始404媒体未重播。
- 证据：/tmp/webhtv-5561-advance.qbKEcX/ 下的 mpv-terminal-red.log、mpv-terminal-green.log、mpv-terminal-device-build.log、mpv-terminal-live-exo.log、mpv-terminal-picture-mpv.log。只读复核指出的首帧不足由直接视频画面对比关闭；无未处理的验收缺陷。

**Recovery anchor（MPV 末尾续接，验收完成）**：Silent1566；EXO独立提交61316d09b92d380de33e4fc4f4222b2414fff745。MPV修复红绿及102项定向JVM测试、ARM64与mobile构建、5561同包双引擎真实切集均通过。保持预加载、缓存预算、ABI和用户数据；保护35个原app/.cxx/路径。通过本任务唯一的本地recovery/E-SP14-mpv-terminal-coverage/标签定位提交；如需回退，独立revert该MPV提交。无后续任务。

### 短剧 HTTP / 多线程代理预载准入修复（2026-12-12）

- 已定：先修 Silent1566 公共逻辑，再补 dev1 MultiThreadProxy 适配；LAN 与公网 HTTP(S) 均支持，不要求与当前源同局域网 origin。
- 已定：明确非计费网络不因 Data Saver 暂停预载；计费/计费状态未知继续保护；省电、温控、内存、真实前台缓冲、首帧、两次解析及结果新鲜度限制保持。
- 排除：仅按端口拒绝远端源、无条件放行任意 loopback、从 URL 文本伪造代理归属、通过增大缓存/关闭保护绕过失败。
- 验收：真实注册对应的远端可准入，注销/超时/改写 URL 不能继承信任；本机服务 DNS 别名在发送 HTTP 前拒绝；定向回归及两 UI 变体 Java 编译通过后提交/tag。

#### 实施及审查决策

- 第一阶段公共提交：648bf0d9deb8f5285173b7c54ec55b594a6694a4；初验 130 项通过，恢复标签 recovery/E-SP14-short-drama-preload-fix/20261212170734-648bf0d9deb8。不将这次通过扩大为手机自然切集验证。
- SiteApi 的远端同端口识别与 VodMpvQueueTransport 的 RFC1918/CGNAT/IPv6 ULA 支持保留 loopback/any-local/link-local/multicast 等拒绝；不改依赖、native、缓存预算或播放器策略。
- dev1 以活动 MultiThreadProxy 注册解析上游用于准入，不改变播放器当前 MediaItem/请求地址；peekUrl 不延长注册 TTL。完整 scheme/host/port/path 与 credentials/query/fragment 检查排除非注册地址。
- 初审 High/Medium 已路由修复：本机 DNS 别名不再只依赖 URL 字面判断；checkPreparedConnection 在实际连接的网络拦截器、HTTP 发送前检查本机地址及服务端口，四个 prepared 客户端统一调用。允许 TCP/TLS 建连尝试，但不允许受保护服务收到 speculative HTTP；不替换用户 DNS、socket 或 TLS factory。
- 主线程形状检查使用 30 秒不可变本机接口快照，不反复调用 Util.getIp/WifiManager；实际连接仍用新鲜接口归属检查，不将快照作为发送许可。
- 地址测试取 fixture 实际绑定接口，并选择非本机远端地址；不依赖开发机持有某个固定 LAN IP，也不静默跳过本机拒绝断言。

#### 已完成证据与待验状态

- /tmp/phase2-preload-boundary-red.log：恢复旧 route 判断后，wrapped MPV 以 unsupported_current_route 正确 RED；注册 URL 别名用例也 RED。恢复适配并补严格 URL 字段后 GREEN。
- /tmp/phase2-endpoint-red.log：真实 MockWebServer 的 media/type-four DNS 别名请求均 RED；/tmp/phase2-endpoint-green.log：修复后与 wrapped MPV、注册生命周期用例同批 GREEN。
- dev1 夹具修正：使用合法 playback trace 和真实 cachedCacheDurationMs/cachedCacheEndMs；为源测试明确设置/恢复 in-memory VodConfig，避免无关数据库初始化。没有关闭断言、放宽 HTTP/解析期限或修改数据库实现。
- 之前误拆换行的后台命令跑了未授权的全套用例；shell exit 0、旧 SQLite/Conscrypt 环境错误均不是本任务的通过证据。最终仅采用精确过滤的完整回归结果。
- 最终验证（2026-12-12）：dottyback 定向 107 项、dev1 隔离分支 141 项，均 0 failures/errors/skipped；两个工作区 Mobile ARM64 Java 编译均通过，Leanback Java 编译随定向 JVM 任务通过。命令及 XML 在 ../dottyback-evidence/E-SP14-preload-20261212/；不累计历史重跑或把跨分支重复用例合并为独立总数。
- 公共安全补强独立复审 run2/3 接受，补强提交 bfd579c5e1efebd3ec9020c8bdfff773ec6fe9ba、恢复标签 recovery/E-SP14-preload-endpoint-safety/20261212182834-bfd579c5e1ef：四个 prepared 客户端、连接复用、逐跳重定向与快照失效均已检查，无剩余阻断。当前 network interceptor 顺序符合实际 ResponseInterceptor 行为，不为未来假设扩展改动。
- 代理适配复审 run1/3 的两项 P2 已在 run2/3 修复并由 Lead 独立验收通过：NextEpisodePreload 在 legacy Python helper 分支前识别保留的 127.0.0.1 /v1/stream/ 路径，未解析到有效注册时直接拒收；Job 捕获 RegisteredProxyRoute(streamUrl, targetUrl) 并在 Job.available()（含 publishPrepared()）无刷新复核，reset() 清除，未引入任何后台 Player getter 调用。
- 最终验证（2026-12-12 复验）：P2 回归 RED 3/3 按预期失败（/tmp/preload-proxy-rework-red.log）→ 聚焦 9 项 GREEN（/tmp/preload-proxy-rework-green.log）→ dev1 隔离分支最终全量定向 144 项全通过（VodMpvQueueTransportTest 46、ExtensionlessMp4PreloadTest 65、AutoPreloadPolicyTest 27、ExoPreloadSystemConditionBridgeTest 3、MultiThreadProxyTest 3，0 failures/errors/skipped），Mobile ARM64 Java 编译通过（/tmp/preload-final-dev1-v2.log）。
- 官方一手依据（B级，master 文档非锁定版本，2026-12-12）：https://raw.githubusercontent.com/square/okhttp/master/docs/features/interceptors.md 的 Network Interceptors 说明能取得 Connection，并逐跳观察 redirect/retry；实际适配以本地 OkHttp 5.4 与真实 listener RED→GREEN 为准，不声称通用最佳实践或无条件无缝。
- dev1 最终测试有 Robolectric TempDirectory 清理阶段 DirectoryNotEmptyException；XML 全绿、Gradle exit0，分类为测试运行库临时目录清理告警，不改生产代码、不借此重复已通过的验证。
- 原 dev1 已提交其他工作并前进至 96d0b4d85f0fa3b968329317b1faf7cc46cc4231，工作树 clean、无 active guard；相对隔离基线本任务 15 路径均无变更。此前“活动 WebDAV 任务”状态已过时，继续保留其已提交工作；待代理复审通过后才安全整合。

**Recovery anchor（2026-12-12，验收完成闭合）**：Silent1566 公共提交 648bf0d9deb8f5285173b7c54ec55b594a6694a4 与安全补强 bfd579c5e1efebd3ec9020c8bdfff773ec6fe9ba 均已提交并带恢复标签；dev1 隔离分支 fix/short-drama-preload-dev1（base c1d5de659a22e60d0129a6abf8a3aedfb472bfe8）144 项定向测试与 Mobile Java 编译全通过、两项 P2 复审缺口已 RED→GREEN 闭环，由本 guard 原子提交并生成恢复标签；证据归档 ../dottyback-evidence/E-SP14-preload-20261212/dev1/。未安装、未清设备数据、未 push。

回退：公共补强与 dev1 适配各自整笔 revert，保留既有 WebDAV 提交和用户数据；不移动已发布标签。

### Exo 下一集解码预热窄适配（2026-12-14，来源 `4bbdbce114e41dc5c2da748d24c19ad1a19cebca`）

- **上游来源与证据（A 级，访问日期 2026-12-14）**：
  - FongMi/TV [`4bbdbce114e41dc5c2da748d24c19ad1a19cebca`](https://github.com/FongMi/TV/commit/4bbdbce114e41dc5c2da748d24c19ad1a19cebca)（`Add decoder prewarming option for episode preload`）：新增 `preload_decoder_prewarming` 开关并控制 `DefaultRenderersFactory.experimentalSetEnableMediaCodecVideoRendererPrewarming(boolean)`。
  - 本地锁定 Media3 源码（`third_party/maven/androidx/media3/media3-exoplayer/1.11.0-alpha01-fongmi/media3-exoplayer-1.11.0-alpha01-fongmi-sources.jar`）：已核验 `DefaultRenderersFactory.java:309–313, 931–1005`、`RenderersFactory.java:62–70`、`ExoPlayerImplInternal.java` 与 `RendererHolder.java`，确认本仓已包含完整的 `MediaCodecVideoRenderer` 二级预热渲染器链路，无需升级 Media3 或原生制品；同时确认 `DefaultRenderersFactory.buildSecondaryVideoRenderer` 仅匹配 `renderer.getClass() == MediaCodecVideoRenderer.class`，若覆盖 `buildVideoRenderers` 则必须同步覆盖 `buildSecondaryVideoRenderer`，且外层 `RenderersFactory` 包装不得丢弃 `createSecondaryRenderer` 默认转发。
  - 其他外部材料适用性说明：本次为锁定 Media3 官方实验 API 在既有 `E-SP14` 队列内的开关接线，核心语义已由本地 Media3 源码与上游提交完整决定，无额外独立基准/论文可替代目标 TV 盒子实机测量，故不宣称无条件提速。
- **三路对比与 WebHTV 适配裁决**：
  - **不改**：无法通过设置启用 Exo 视频解码器预热。
  - **原样合入上游**：在 WebHTV 会静默失效并引入回归——① 本地 `ExoUtil.withAssObserver` 与 `ExoSubtitleSession.wrapRenderersFactory` 均以 Lambda 包装 `RenderersFactory`，会丢弃 `createSecondaryRenderer` 导致始终返回 `null`；② 本地 Exo 自动硬解默认使用 `ExoRuntimeAwareVideoRenderer`（子类），上游直接调用 `DefaultRenderersFactory` 无法为其创建二级渲染器且不会沿用本地硬解优先 `getVideoCodecSelector`；③ 上游默认开启 `preload_decoder_prewarming=true` 会影响低端盒子的双 MediaCodec 并发配额与既有 `E-SP14` 行为契约。
  - **选定窄适配**：`PreloadSetting` 新增 `preload_decoder_prewarming`（默认 `false`），实际生效门控 `shouldPrewarmDecoder() = isNextEpisodePreload() && isDecoderPrewarmingEnabled()`；双端播放器设置页（`SettingPlayerActivity` / `SettingPlayerFragment`）仅在 Exo 且开启「下一集预载」时显示「解码预热」项；`ExoUtil.withAssObserver` 与 `ExoSubtitleSession.wrapRenderersFactory` 改为显式匿名类并透传 `createSecondaryRenderer`；`FfmpegRenderersFactory` 覆盖 `buildSecondaryVideoRenderer`，按本地硬解优先与诊断选择器分别为 `ExoRuntimeAwareVideoRenderer` 和 `MediaCodecVideoRenderer` 构建匹配二级渲染器，明确排除 `ExoDv5GpuRenderer`、`DolbyVisionHdr10FallbackRenderer` 与 `FfmpegVideoRenderer`；`ExoPlayerEngine` 记录 `decoderPrewarmingEnabledForPlayer` 并提供 `requiresDecoderPrewarmingRebuild()`，由 `PlayerManager.prepareExoFrameSchedulingForNewPlayback()` 与 `applyPerformanceSettings()` 在开关变更时触发 Exo 重建。
- **验证结果（2026-12-14，JDK 21 / Gradle 9.5.1 / 离线 ARM64）**：
  - 红测：`build/exo-prewarm-red.log`（`run_logged_check.py` 退出码 `1`，确认缺失接口前失败）。
  - 双端编译：`:app:compileLeanbackArm64_v8aDebugJavaWithJavac` 与 `:app:compileMobileArm64_v8aDebugJavaWithJavac` 通过。
  - 共享定向单测（总计 90/90，Leanback ARM64 45/45 + Mobile ARM64 45/45，0 失败 / 0 错误 / 0 跳过；日志 `build/exo-prewarm-green.log`）：`ExoDecoderPrewarmingTest`（4）、`PreloadDefaultsPolicyTest`（3）、`ExoPreparedVodAdvanceTest`（19）、`NextEpisodeSkipPreloadTest`（6）、`PlaybackLifecycleOwnershipTest`（8）、`ExoFrameSchedulingPlayerSettingsTest`（3）、`ExoFrameSchedulingRendererSettingsTest`（2）。
  - 仓库不变量：`python3 scripts/check_repo_invariants.py` 通过（`0 error`）。
  - 未测范围：未做真机/5561 模拟器 Exo 双集开启解码预热实播与首帧耗时对比；不升级 Media3/native 制品，未推送远端。
- **Recovery anchor（2026-12-14，E-SP14-exo-decoder-prewarming）**：基线 `Silent1566@53ee59f6694d9b86dffbda3d300f3dc58b0549b7`；回退可直接单笔 `git revert` 本次原子提交（标签 `recovery/E-SP14-exo-decoder-prewarming/*`），不动依赖与原生库；下一步如需验收真实切集首帧收益，可在 5561 模拟器开启「下一集预载」+「解码预热」做同源对照实测。
