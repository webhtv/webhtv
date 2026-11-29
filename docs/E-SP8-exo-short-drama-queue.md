# E-SP8：短剧 Exo 队列无重启过渡

- 本次授权：2026-11-29 00:15（Asia/Shanghai），用户明确开始实现、要求 Exo 和 MPV；先做可独立回滚的 Exo，再做 MPV。目标不是做上下滑 UI 或承诺所有网络零黑帧。
- 基线：webhtv/webhtv 的 Silent1566 @ bdec36b38fc05f9ae4c6189979790eab4a4d2ce3；独立 F:/wq。守护范围仅队列协调、播放器及播放器页面接缝、已有 E-SP14 候选的安全交付、对应定向测试与本文/索引。主工作树原 app/.cxx/、另一 dev2 工作树原修改和 5556 数据保留。
- A，参考下游 dev2 2b22c5240d52a8c2054299326f44fee6743ab26f／2bc1244a09ca5d0bd9992a4c5e617346827fe8a9（2026-11-29 查）：协调器所有者/媒体 ID/代际、单 Exo addMediaSource、定长预载和双端过渡事务可复用。原初提交 15 文件全量 git apply --check 失败；入口和共享源守护不同，不能整搬。先原样导入纯协调器及测试，后按本地已验证解析、守护传输适配，不合入 dev2 其他行为。
- A，锁定 FongMi Media e3e922d5c01bc0b564849940fe589daf37360d15 与 [Media3 Playlist](https://developer.android.com/media/media3/exoplayer/playlists)、[预载管理器](https://developer.android.com/media/media3/exoplayer/preloading-media/preloadmanager)（同日查）：已打包 ExoPlayer.PreloadConfiguration 单位微秒、默认关闭；顺序队列只放一个后继，不建第二播放器／不并用同候选 DefaultPreloadManager。限量目标不是就绪证据，也不是字节上限。
- A，FongMi/TV e296b5905ddb2ba34914f55c205b8cfb92279bc6 的 VodPreloader/VideoViewModel 是已查过的解析与业务接用，不当作已验证的无黑屏方案。Python 严格保留 Silent1566 独立 Binder 解析和版本/代理/取消边界，不能提前调普通 Source.stop/recent。
- B，KO 影视 0.3.5 APK（SHA-256 320308308a5cb7f1e49969501a83c15c156808a5dc031f9a4d8bdf7216b2a5f4）的 classes4.dex：KotvExoPlugin.queueNext @0077、onMediaItemTransition @0023；同头和无 DRM/直播的保守单后继；MPV append/原生预取是第二阶段方向。为闭源运行样本，不复制反编译代码/库。设备表面是否零黑帧未实测，论文/编码方案不改变本次 App 契约。
- 方案比较：现状已消掉站源等待但 stop/clear 后仍有首帧空隙；全量合并下游不适配且旧磁盘预载开关会挡住 5556；选复用 E-SP8 队列骨架、叠加 KO 保守准入和现有 E-SP14 开关/独立解析，当前集前台网络永远优先。持续用队列恰当媒体 ID 和会话代际更新选集、进度、历史、弹幕；未入队/未命中/换源/异常正常回退。最初应用于安全的单后一条，DRM/直播/本地代理或需要外部解析的数据不扩权。ABI 和包依赖不改。
- 验收：纯状态机身份、失效、重复、错误过渡；同一播放器两本地视频避免 App 主动 stop/clear/replace；受控在线＋5556 同短剧对照（上一集结束到首帧，黑帧/转圈，前台耗时不退化），兼顾 Mobile/Leanback。MPV 不以 Media3 Java 外观 addMediaItems 代替 native 实测，第二阶段独立验收。
- 回滚：关闭现有下一集预载或回滚本专题，保留 E-SP14 bdec36b38f，任何新阶段须记录接用和回退证据，未验收不合入、不推送。

- 00:16 阶段验证：全量 git apply 失败（双端、SiteViewModel、Exo 接口不兼容）；来自参考提交的纯协调器及测试经限路径 patch 原样导入，两个 blob 相等，JUnit 5/5。尚未接播放器。

- 00:32：首版已接双端和 Exo，沿现有 E-SP14 独立 Python 解析，只有安全的非 DRM 直连候选可入队；旧路径继续可用。按原 Site 版本/会话/媒体身份和保留时间判断，Exo 5 s 目标、AUTO 时接用并复用已有 Result 观察者而不重启。设备章新增实测断言：首集仍在播时队列为 2、同 Player 实例出现 AUTO、切后只保留当前 1 项。当前代码尚未验收、未装到 5556。
- MPV 并行只读证据已收集：法定 pin cca559b41ceb0bb7731cf6ef2e1f33276cd30c42 的 loadfile append 和 prefetch 存在；现有 Java 监听丢失 playlist_entry_id，且原生预取不预应用 per-file opts。第二阶段拟为 Lua 传真实 entry ID + 有租约的安全播放传输；不能将 Kotlin addMediaItems 假实现或裸 URL 声称为已完成。

- 00:44 首版 Mobile 5558 正常和拒绝两用例 2/2，日志 native_transition；此不是最终放行。修复电视参数、每集状态、旧集 clock 快照、guarded mediaId 拒绝路由及一次性回源、全先读/流量门槛；第二轮复验起播夹具失真（看到的已进入/结束下一集），未放宽断言，改为 unique fixture id / 独立 esp8proof 和分离进程。第二轮审查另提出未知 HLS/轨道、旧结束事件归属和重复失败，新增 off-main 有界 VOD 检查、媒体真实轨道及普通回退、样本 STOP、同对失败标记；最新 compile 通过，真机新结果未回。
- MPV P12 已另启 F:/wmq，独立实现传输和 Lua，不与 Exo 文件交叉，不改主线；完成后在已验收基线按原子阶段合成。

- 01:10 最后第三轮后修正 HLS 可取消、可选、不延迟普通预解析；URL/MIME 一致、真实 successor 不允许未知视频/字幕/直播/DV。最后 Mobile 和 Leanback 编译通过；5558 独立 esp8proof 两项实际视频播放页分别通过：同一 Exo AUTO、单队列收缩且只解析一次；拒绝候选确实入过队、未访问禁止目标、恰一次正常回源。旧集事件仅使用旧样本、不读新钟；失败标记针对原逻辑对，已知源码问题均修正。
- 此专题收录的是**App 级有界 Exo 路径的受控验收**，不是现场提速交付。5556 同包名候选可组装，但新版本尚未覆盖；不会以编译/控制用例宣称现场黑帧/网络已消失。

**Recovery anchor：** E-SP8 可以原子收尾为 P12 基础，不先改 5556/主线。唯一下一步：在该可回滚分支接已准备的 MPV 原生、传输和 Lua，再按阶段装机验收。

## 2026-11-29 同集跳转后的恢复

- 现场 5558 09:45 已打开下一集预载；两次 seek 后在 09:45:40.850 开始候选，8.52 s 后旧集结束，未见 ready/接管；下一集前置等待 9.19 s，起播缓冲 0.38 s。不能据旧日志归因某个具体取消条件。当前 bdec 后的正式双内核合并基线 fddc0b3102da2dd214f421bb2165862de847ceac；暖 F:/wmp 守护 E-SP8-seek-recovery，主 app/.cxx/、dev2 和各装机数据不改。
- A，当前 NextEpisodePreload.java tick/Job：同集 Seek 取消可选的网络探测，播放不稳定取消整份任务，此时一次性 attempted 永远不清；VodEpisodeQueue 对同集 seek 移除原生后继，MPV 的私有传输不可继续使用而可保留原始结果。已有 30 秒原始结果与 owner/config/request 身份；保留、必要时只补投影/传输，无有效结果且前台恢复才允许同一实际播放范围最多一次重试，不放宽 15 s/12 s/32 s。
- 验收：有效期和单次恢复定向 JVM；真实播放页拿到待播项后同集 seek，不能重复解析且回到原生切集；默认/换线路/拒绝等旧路径不绕过。仅阶段/原因诊断去重，与用户 credentials 无关。回滚本专题原子提交，保留 E-SP8/P12。

- 控制包首轮：5558 Exo 实际先入队再同集 seek，10:08:13.841 移除旧后继、14.739 重新入队（约 898 ms），35.577 真正 AUTO，解析一次。MPV 方案实验确实用同一结果重新建 lease 并 ARMED；但低于缓冲门槛后仍摘队列，需普通解析，无法作为这次恢复能力验收。狭义保留 Exo 恢复，MPV 不启用新的恢复/重新预取，保持基线并明确标注不能在普通 MPV 路径复用 Exo 结果。没有放宽任何媒体、前台或隐私门槛。

- **最后验证通过：** `esp8-seek-scoped-build.log` Mobile/AndroidTest 及 Leanback Java 编译、定向会话恢复 JVM 5/5；5558 独立 `espseekproof` Exo/MPV 各 1/1。Exo 10:19:04.864 同集 seek 摘除后继、05.800 重新入队（936 ms）、26.810 同实例 AUTO，解析仅一次。MPV 继续旧原生预载/接管（10:20:37.438），未启用本次新恢复政策。日志只记录脱敏阶段和离队原因。

**Recovery anchor：** E-SP8 同集拖动优化通过控制验证；本阶段只有 Exo 恢复和双端诊断，MPV 原策略保留；重新测试不等于已升级旧 `esp12proof`。唯一下一步：原子提交、恢复标签和本地独立合入，5556/用户原测试包不覆盖，不推送。
