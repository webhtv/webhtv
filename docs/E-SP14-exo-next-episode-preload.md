# E-SP14：普通剧集下一集起播预载（Silent1566 / Exo）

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
