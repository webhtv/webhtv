# P12：MPV 下一集有界队列

- 用户 2026-11-29 明确授权 Exo 及 MPV（无新 UI、无 native 或依赖升级）。完成标准：同 libmpv 上一个安全相邻后继，受控预取及真实条目过渡，任何失配回普通路径；MPV 分块验证/可回滚。起点当前已发布本地 bdec36b38fc05f9ae4c6189979790eab4a4d2ce3；F:/wmq 单独预备可独立验证的传输和 Lua，接入应用时以最终已验收 Exo 基线另行守护。原 Silent1566、现有 Exo queue 专题、dev2 和设备不覆盖。
- A，锁定 [FongMi/mpv cca559b41ceb0bb7731cf6ef2e1f33276cd30c42](https://github.com/FongMi/mpv/tree/cca559b41ceb0bb7731cf6ef2e1f33276cd30c42) 的 player/command.c cmp_loadfile 返回 playlist_entry_id；include/mpv/client.h:1500–1528 start/end payload 带 id；player/loadfile.c 1380–1389 的 prefetch 不应用后继逐文件参数。DOCS/man/lua.rst:416–432 支持脚本事件原位取 payload，不需要修改 JNI/lock。查于 2026-11-29。
- B，KO 0.3.5 APK SHA256 320308308a5cb7f1e49969501a83c15c156808a5dc031f9a4d8bdf7216b2a5f4，classes4.dex：KotvMpvPlugin.ensurePlayer@0265..0269启用 prefetch-playlist，queueNext@004d..0071 native append；只参考机制，不复制代码/库，也不能据此保证鉴权隔离。
- A，本地 MpvPlayer:495–496,592–595 只暴露单 MediaItem；MPVLib 当前回调丢失 native entry id，单凭 START/EVENT、时序猜测或后置路径属性不可确认接管。MpvHlsProxy 有 HlsPlaylistRewriter 可复用但共享会话、auth/缓存切换不适合提前注册。SiteApi 已有 prepared redirect/request guard，源地址沿用其校验与 direct-only。旧 E-SP14 与当前 MPV 其它行为不改。
- 做法比较：不变仍 stop/replace；照 KO 直接 append 不能证明身份与每项认证；选每槽独立回环 URL（只持已验证 HTTP(S)、独立 URL/headers、最多一待播、有效期关闭，沿 guard 负责各跳及 HLS，禁止原始签名泄露）＋Lua 顺序传条目身份。采用受限 app-only 改动，不接外部配置、自定义任意命令/本地路径、无 native ABI 变更。真机效果未知，先要求保护回退正确。
- **冻结的预备接口：** Java VodMpvQueueTransport.open(String upstream, Map<String,String> headers) throws IOException，instance playbackUrl() 返回 app-owned authenticated loopback URL，close() 幂等；有限 VOD HLS / MP4，未知协议回退。Lua script webhtv_vod_queue；webhtv-arm(epoch, uri)、webhtv-ack(epoch, seq)、webhtv-cancel(epoch)；观察 user-data/webhtv-vod-queue String，epoch|seq|event|baseId|nextId|reason，事件 ARMED, STARTED, LOADED, EOF, FAILED, DISCARDED。先由 Lua 确证 native ids，再通知 Java；禁止跨所有权槽误退。
- 验收：正常视频和失败回退，旧 EOF 不双 advance/淆入新条目，未就在途取消，worker stream 切后接管，HLS/重定向安全，首次原生近无缝时序；旧路和非已验证候选保持替换，不能用 script 单测代表实际播放。分别聚焦模块验证后，在 Exo 合格基线接双端。
- 回滚：仅撤此阶段，保留 E-SP8 及 E-SP14。无 GitHub push。

**Recovery anchor：** F:/wmq P12 guard active；唯一下一步：完成独立传输与 Lua，组合进最终已验收的 Exo 基线再做实机。

- 01:13 pass: F:/wmq 两独立模块已回执（传输专用 8 项加已有 rewriter 8 项绿；Lua fixture 打印 PASS 但 Windows 退出挂，另有桌面原生 IPC 观测 ARMED/EOF/STARTED/LOADED）。F:/wmn Java 原生语义分支测试 3/3。完整接入基线为已验证 Exo 9bcdac656a16da7c6857183ce4d7d25f3a073e8c，P12 此后只在 F:/wmp。

- 01:21 正式组合已接 MpvPlayer/Engine、双端 Activity、共用队列和租约转移；脚本用本地 App 资产和 scoped 原生事件，Java 严格 packet 3/3。控制夹具要求前一集还在播时已有真正非 Range 0-15 探测的原生请求；切后同 libmpv、verified LOADED ID 本身须成为当前、只解析一次。首包构建/设备测试进行中，尚未验收。

- 01:26–35：首轮两个装机用例失败；Exo 实际第一帧在 38.78/46.60 秒，距结束只有约 8 秒，不是足 15 秒的有效预载场景。定向回到 0 后 P12 组合里的 Exo 用例通过。MPV 尚无成功接用；本地 RFC1918 fixture 不能证明公网保护路径，不放宽 DNS，换公开 Media3 MP4，真实 token 化请求标志区别开服探测。同时修复独立审查三项：STARTED 不发布、保留旧原生时钟/普通错误、重建同项保持租约且不得重新开裸原址。

**Recovery anchor：** F:/wmp P12 代码未提交，Android 终局尚未通过。唯一下一步：收集公开 MP4 的 Android MPV 端到端结果及第二轮复审；没有真实提前媒体请求和 matching LOADED 不装 5556。

- 01:50：Android 5558 原生组件用例实际通过（同 libmpv、受保护真实媒体请求在上一集仍为 current 时到达、匹配 LOADED 并准确保留旧集 duration）。页面用例尚失败；固定暂停起点后证据为约 18.64/30.50 秒，MPV 返回 11833 ms，解析工作被 `event_buffer_gate` 取消而不是内核 append 失败。改用原生既有 eof-cached + 受限时间戳完整尾端，并不降低仍未读完整源的 12 s 门槛；新包运行双核复验。最近审查指出的后继属性重放、旧 READY、ARMED 超时、裸 URL 格式重试均修复。

**Recovery anchor（01:52）：** E-SP8 已验证限定控制场景并原子提交但没合入。P12 在 F:/wmp 未提交，5556 未变。唯一下一步：收集现版完整页面两核的检验与最后复审，再按通过的阶段安全交付。

## 02:10 最终验证

- 5558 Android esp12proof 完整 MPV 播放页 1/1：02:10:18.576 预解析启动，22.349 就绪，24.205 受保护租约可用、24.557 原生已入队；独立断言后继确有非探测的受保护媒体 GET 而前项仍在播；50.051 匹配 LOADED、同 libmpv 接管、站源仅一次。Mobile Debug 及 Leanback Java 编译通过。
- 同一组合代码下 Exo 完整页同实例 AUTO 通过（02:02:35.451）。最终小改仅为 MPV 预备 Request 的可变 UA 副本，未改变 Exo；E-SP8 原单后继/错误回退 2/2 已记录。已有 Android 原生双视频、Java 金丝雀协议 3/3、独立传输/重写器 16/16 和桌面真实 Lua ID 顺序。
- 审查三轮：旧 HLS/广告会话清空，广告过滤中的 HLS 走普通；后继终止使用精确原生 ID + scoped TERMINATED 并保留到 ack；后继匹配属性/TrackList 才重放、前项状态不可污染。没有推送、不覆盖 5556 暂停现场；这些验证不能作为所有线上来源零黑帧或具体首帧耗时的数据。

**Recovery anchor（02:10）：** F:/wmp P12 受限准入下的两内核受控实现通过，验收为 APK 测试，不对真实 5556 的窗口、黑帧或主清单/加密/广告等非适配来源作承诺。唯一下一步：原子提交并建恢复标签、在 Silent1566 保留 E-SP8 / P12 独立合并记录。


## 2026-11-30 MPV 下一集和本集磁盘预载的入口

- 5560 F:/temp/esp8-mpv-latest-5560/review.md：10:25、10:26 两次自然切集均没有 resolving/queued，结束后普通起播分别 4.076/7.509 秒。现存配置 exo_next_episode_preload=true、perf_mpv_preload=true；双端 2a66c66a433 的入口是设置互斥，因此当前配置必然阻止 MPV 下一集候选，跟源端解析慢不同。原日志不足以定位这两条线路各自的其他条件。
- A，2026-11-30，[mpv 官方 --prefetch-playlist](https://mpv.io/manual/stable/#options-prefetch-playlist) 说明前项读取完再开后一项；仓内 P12 最终记录实证已验证 pin 原生握手。NextEpisodePreload.safeBuffer 的 MPV 分支已经要求当前集尾部有完整缓冲或 MPV eof-cached 的保守证据，发布与入队已有前台复验；本集磁盘设置不代表此刻还在请求。原样会永久挡住两项都开的稳定会话；单纯强制关闭磁盘丢失本集收益；选移除设置级互斥，保留实际前台和单后继门槛，不改 MPV 配置、Lua、播放器库或 ABI。
- 顺手修同一入口的已知范围差异：仅将既有具备同源/直连约束的 Type4 GET 用于 MPV，当前可播远程 HTTP 不再必须有后缀；MPV 候选原地址不变，由原有本地租约凭实际 MP4 前缀确认无后缀渐进媒体，绝不放行不明内容。既有有限 HLS、广告、拒绝本地地址、DNS、逐跳和签名查询规则保留；不扩大到代理、多变体、加密或不同播放引擎。无可用候选时原播放不受影响；日志区分策略、站源、路由与传输拒绝。
- 回滚只撤本原子提交；F:/wmp、P12-mpv-preload-availability、基线 4fabc3da54，保护主线 %SystemDrive%/、app/.cxx/ 与 5560。红绿覆盖 Type4 MPV 调度、无后缀 MP4 租约/不放行错误媒体，跑 MPV/选集/EXO 相关回归。复用真实 MPV 接管夹具，启用两项并编译，设备由用户复测，不把受控测试或打包视为两条线上线路成功。

- 旧版确认红两项：Type4 在 MPV 候选范围还未绑定，符合响应内容的无后缀 MP4 未进租约。F:/temp/p12-mpv-preload-availability-red.log。第一轮绿测有 1 项已有保护失败（显式 `.ts` 未经放行却到了探测层）；已修正为仅放宽无后缀，并保留显式非 MP4/HLS 后缀在请求前拒绝，不改原断言。

- **最终验收：** 旧版 2 红，新版 50/50（传输 9、原生队列转发 3、取址/安全 27、解析时序 6、协调器 5）；Mobile ARM64 应用和 AndroidTest 完成（F:/temp/p12-mpv-preload-availability-verified.log）。独立只读及主审核对两端设置闸门、前台重验、Type4 同源 GET、直连与无后缀验证、原地址不变；未发现本差异引入的阻断。APK SHA-256 337ebbe79e2b18c0fd06da44f505c4a5f80283eadc829c0a18a35db1f10c9732。真实 MPV 双开关 Type4 接管夹具只编译，未装机；无后缀的字节和签名由传输 JVM 验证。不宣称用户两条线上线路已经原生接管，也未扩大 HLS master/加密或代理支持。

**Recovery anchor：** 本地守护闭合以原子提交及注释恢复标签为准；唯一现场下一步是在用户启动的 5560 新包保留双开关、用原线路自然切集，核对 queued 与 native_transition engine=mpv 或新增明确拒绝原因。主线、设备及远端未改。


## 2026-11-30 MPV 租约 Range 与拒绝定位

- 新包 5560 F:/temp/esp8-mpv-followup-5560/latest.txt：12:19:43.986 启动，45.054 取址成功，45.965 mpv_transport_refused，旧集结束到首帧 4.925 秒。旧版把地址、网络、响应和媒体校验合为一个原因；未保存具体响应，不推断该现场必然属于 Range。
- 已确定的可复现互操作缺陷：VodMpvQueueTransport 的 Content-Range 只收十进制总长；[RFC 9110 §14.4](https://www.rfc-editor.org/rfc/rfc9110.html#name-content-range) 原文 range-resp = incl-range "/" ( complete-length / "*" )。2026-11-30 从 RFC 原文读取；本仓 SiteApi.VOD_PREFIX_RANGE（锁定基线 c06278cda3）也已接受星号。选 MPV 允许带明确定义的起讫范围，当总长未知仍不能验证尾部 suffix，不照搬取消校验的做法；留住准确的起点、长度、包体及 MP4 验证，不改受保护地址/DNS/凭据/其他内核。
- 从现有守护复用最窄链路：在 MPV 传输失败处保留有限的固定原因（包括 HTTP 状态），不携带异常消息、URL、头、凭据或私网信息；NextEpisodePreload 打印该原因并保留普通切集回退。测试只用合成受保护响应，证明合法范围可读、未定尾部与不匹配响应仍拒绝，拒绝输出脱敏。F:/wmp，基线 c06278cda3，守护 P12-mpv-lease-content-range，以上 4 文件，自测不安装或启动 5560，不推送。

- 旧版已准确红 2 项（F:/temp/p12-mpv-lease-range-red.log）。已在同一受保护租约内允许合法未知总长的起始范围，保留未知总长的 suffix 拒绝；按解析后的起点复验 MP4，有限前缀也检查实际包体长度。加入固定脱敏拒绝码。

- 2 项旧版红，新版 52/52（MPV 传输 11，队列转发 3，取址与保护 27，解析时序 6，协调器 5），Mobile ARM64 APK 成功，F:/temp/p12-mpv-lease-range-final.log。复查 206 无总长仅对可证明起点的区间适用；未知总长的后缀请求、错位与长度不符失败，解析后的 0 起点继续验证 MP4。HTTP 状态码为固定脱敏串，未保存底层异常。APK SHA-256 e2a9706dab66feb2816e354e258614bd7a7d8e8450c7c43df9e4dbb85f47416a。

**Recovery anchor：** 原子闭合以 task_guard.sh finish、提交与恢复标签为准。唯一现场后续是用户在 5560 启动新包、用《沉靡》原线路自然切集，核对 queued/native_transition 或新增 mpv_transport_refused reason。未装机、无远端或主线变更；协议红绿不能证明这就是先前的线上拒绝原因。


## 2026-11-30 MPV HLS 单变体与租约请求标识

- F:/temp/esp8-mpv-range-check-5560/latest.txt：新版 12:54《藏海传》成功取址却被 mpv_hls_ad_policy 拒绝；《沉靡》12:56 mpv_transport_refused/http_403。后者不是 Range 校验，现有现场不知道 403 的跳转归属或具体授权原因。
- A，锁定工作树 e705982e02、2026-11-30：MpvHlsProxy.applyAdblock:815–836 的普通 MPV 路径保持原分片时钟，用 Media3 HlsAdsParser.process 和 HlsAdTimeline.from 算源时间切点。不能把过滤后的清单直接给下一集（会改变 seek、IV、分片同步），也不能忽略广告设置。选择只为普通判定无需跳过的有限 HLS 建租约；有可执行切点、检测异常或策略变化仍取原普通路径；普通映射未能产生可靠切点时两边均不跳过。单变体主清单复用此前审核的保守识别（29d9c59163 的 HlsQueueAdmission.singleVariantUri），只接一层、一个独立视频入口；媒体清单、加密、地址及资源仍用原有严格 P12 约束。保留原时钟，不新增依赖或上游变更。
- A，同日仓内普通 MpvPlayer.applyMediaOptions:3176–3188 经 MpvRequestHeaderPolicy 写入 User-Agent；SiteApi.PUBLIC_MEDIA_HEADERS:798–800 将 UA 列为可跨源的常规媒体头。MPV 租约对每个异源请求清掉输入头的方式会一并丢 UA。只保留 UA，仍清 Cookie、Authorization、Referer、自定义头，继续按跳验证目标、Range 和字节。HTTP 拒绝另记同源/跨源，不把源 URL 或服务器响应带进日志，也不宣称该差异定性了现场 403。原样将永久拦两种可复现类型；直接放行广告策略或所有转发头则错误，选择本单位的窄修复。
- 守护 P12-mpv-hls-ad-policy-relay，基线 e705982e02e0a243d8c6afa0efe5afaa9954cb89，限定 MPV 租约、共享入队调用、原 JVM 夹具和本文。原主线脏路径、EXO、正式与 5560 包不改；不推送。验收：单变体映射与有广告回退、策略快照、跨源 UA 与凭据拒绝定向对照、原有失败回退和 Mobile ARM64 构建；两条真实来源由用户复测。回滚仅撤本提交。

- 旧版 2 项红：受保护租约拒绝合法单变体、跨源去 UA 的对应夹具得到 403（F:/temp/p12-mpv-hls-ua-red.log）。实现后新增有切点回退、异源仍隔离凭据、多变体不请求子表及 HTTP 状态归属用例；宿主隔离 Android 的定位步骤以纯时间轴映射验证，运行时直接使用已锁定的原 HlsAdsParser.process。

- 首轮宿主 76/76、ARM64 构建后，独立审查以旧候选可能在开关回切后复活为阻断。保留原草稿，P12-mpv-ad-policy-generation 守护增加设置、队列、播放器提交候选回调及 Robolectric 用例，共八文件。无其它工作树变更。旧版回切用例准确红在 past HLS policy must not revive for admission（F:/temp/p12-mpv-ad-generation-red-direct.log）。同布尔值不表示同策略；实际变化递增代际，探测前后的快照必须一致，未入队清理旧租约，已入队在刷新及 MPV LOADED 发布前复核，由原一次普通回退接管。已提交播放的时间轴不动。

- **最终验收：** 独立复审通过；Lead 复核设置递增、草稿回收、队列校验和 MPV LOADED 发布前的普通回退。Robolectric 复现回切后草稿/已转移资格永久失效，不以它证明 libmpv 实机定时。七组宿主定向 77/77，Mobile ARM64 构建成功（F:/temp/p12-mpv-ad-generation-final.log）。SHA-256 94e08c80f4b919f7367f85c385326fbee8d3f80696098d9500b8fd0bca7b5a14。未安装设备，未合入主线、未推送。

**Recovery anchor：** 守护闭合以原子提交和本地注释标签为准。现场下一步是用户启动调试包在 5560 重放原两条线路，区分 queued/native_transition engine=mpv、HLS 有实际可执行广告切点而回退，或 http_403 同源/跨源。未证明《沉靡》的现场 403 成因。


## 2026-11-30 接管带广告跳过区间的保护 HLS

- 新版 d083b0ada4 已装 5560，F:/temp/esp8-mpv-policy-followup-5560/latest.txt：14:37:55.949 取址就绪，14:37:58.434 hls_ad_requires_ordinary_playback，无入队；旧集结束至第 9 集首帧 4.059 秒。用户要求继续修复该链路；《沉靡》的 403 及其它 HLS 类型另议。
- A，2026-11-30 仓内锁定代码：普通 MpvHlsProxy.applyAdblock:822 使用 Media3 HlsAdsParser.process 的输出和原清单计算 HlsAdTimeline。MpvPlayer:792–813 消费同一原始时间轴的起点、停止边界与跳过目标。P12 VodEpisodeQueue / MpvPlayerEngine.commitProtectedVod:221–232 在验证当前候选和租约后才提交；同一活跃租约可由 mediaItemForPlayback:256–261 在重载时恢复。无上游、依赖、Lua 或 native 更新；成熟做法是重用仓内原有时间轴/边界状态，不需要导入外部广告算法。协议规则沿用原 P12，未新增媒体类型。
- 比较：不改将继续回退有实际区间的普通有限 HLS；使用删片清单会改变源时钟、持续时间和 seek 语义，直接放行也会漏掉普通跳过；选维持目录映射但不删原分片，把既有 HlsAdTimeline 绑定已提交的唯一保护地址。只在实际接管或重载同一活跃租约时恢复；待接管、取消或不同源不得借用。在当前设置关闭时不跳；已准备的策略代际检验、地址/DNS、HLS 形态及 Range 检验不放宽。
- F:/wmp 基线 d083b0ada48b126ea36bbfe44ff210449ff1f762，守护 P12-mpv-prepared-hls-ad-timeline。限定 MPV 传输、播放/接管绑定、原广告边界对象及两个对应测试和本文。保护主线脏路径/设备。验收：旧版实测同类切点输入红；新保护清单保留三段且计算原源时间；地址作用域隔离、重载同一租约、广告边界回归和 ARM64。APP 由用户装机复测，代码提交及标签可独立回退；不推送。

- 旧版红测准确命中保护租约不能接受有切点的有限 HLS（F:/temp/p12-mpv-prepared-ad-timeline-red.log）。新增边界回归要求切点为原始时钟 6000–12000 ms、仍保留三段，以及只给已提交的唯一地址使用；错误检测仍拒绝并脱敏。

- 首轮宿主 85/85，但审查发现已接管源的临时广告封口会被 MPV 队列事件围栏消费，可能卡死、触发终止计时或误送 NEXT_EOF（MpvPlayer.holdVodQueueEvent、applyPropertyUpdate 与 webhtv_vod_queue.lua 的 end-file）。P12-mpv-prepared-hls-ad-eof 守护收纳原七文件草稿及 VodEpisodeQueue。改为队列掌握结束事件时不创建临时 native clip，沿用原 time-pos / 源时间 seek；真正结束仍走既有 native 确认。实际处于普通 clip 或待确认广告 seek 时只等待、不转移草稿，避免两种结束所有权同时生效。普通无队列的 native clip 逻辑不变。

- EOF 版已构建，但复审发现 `PLAYBACK_RESTART` 可以先清除广告 seek pending、尚未恢复临时 `keep-open`/`end` 等设置。本轮让原生选项仍在恢复这一事实也阻止入队；无后续临时边界的广告 seek 结束后立即恢复。保留原选项仅在仍由本广告临时接管时回写的规则；setter 或查询未成功，不清恢复状态、不让队列接管。宿主回归覆盖 seek 已落地但选项仍活跃的窗口。

- **最终验收：** 3/3 独立只读复审通过；Lead 复核原清单/租约绑定、广告对源时间 seek、真实 EOF 不经人工广告口及临时选项恢复失败不交接。8 组宿主定向 87/87，Mobile ARM64 构建成功（F:/temp/p12-mpv-prepared-ad-option-handoff-final.log）。APK SHA-256 570810d08712c6f2dc9e6dde7514bc12e619c3715d3f32f5dbaa06849fbf8e7b。宿主验证交接判定，不代替原生实际切集；不改 EXO、主线、远端或设备。

**Recovery anchor：** 原子闭合以守护提交和注释恢复标签为准。唯一现场后续：用户在 5560 启动新包并保持广告过滤，用《藏海传》原线自然切集，核对 queued/native_transition engine=mpv、mpv-adblock source=prepared 及随后的广告源时钟 seek；《沉靡》403 不在此修复范围。


## 2026-11-30 MPV 下一集结构化验收证据

- 5560 d083/84db 后续实测：F:/temp/esp8-mpv-ad-timeline-check-5560/events.txt 可见 15:52:29.361 旧集原生 EOF、同 MPV 实例 76 ms 后 START_FILE 和 1.215 秒恢复，但缺少 queued、已准备广告与真正跳过文本。用户要求完善观测。本轮仅日志，不等于改变排队、网络、广告或装机验证。
- A，同日仓内锁定代码 84dbcc5b88：已有 MpvDiagnosticCollector / PlaybackDiagnosticCollector.emit 与 DebugLogStore.acceptsEvent 的 mpv.* 管道，相关结构化 mpv.event 在现场持久。MpvVodQueueRelay 校验 ARMED/EOF/STARTED/LOADED 的原生条目；VodMpvQueueTransport.relay/Fetch.stream 是非 HEAD、通过保护的媒体 body；HlsPlaylistRewriter.UriRole 区分媒体与 MAP。普通时间点由 MpvPlayer.applyPropertyUpdate 验代际，MpvSeekPositionState 的缓存目标不能证明落地。选一个新会话内非 URI 的数字 queueId 和少数固定阶段；仍保留旧文字日志。全量打印头或请求不能建立因果且泄密，不选；仅重复旧文字可能再次被轮转，不选。使用现有诊断缓冲和有限固定 pin 键，不新增持久存储、外部算法或依赖。
- 证据定义：MEDIA_SEGMENT 或 MP4 的首个真实正数 body read；HEAD、清单、初始化分片和逾前缀探测不记。与 Java 收到已核实的 Lua 前驱 EOF 属性的单调时钟比较（不是精确视频首帧、渲染时长或包解析完成）。提交后才发广告计划阶段；自动 seek 请求与同代际、请求后真实 native restart/原始 time-pos 落点分开。人工/新 seek 和新媒体取消旧确认。若缺原生证据则标未知，不靠默认时间补。只记录数值/枚举，不传 URL、清单、媒体名或凭据。
- 守护 P12-mpv-vod-evidence-logs，F:/wmp 基线 84dbcc5b885814fd1f81c8bbb60cee5292f75d8b。八文件实现/测试及本文；保留主线原脏路径和所有设备。验收：纯时钟先后和广告 seek 归属、真实租约 body 及 HLS MAP 不计；旧播放/保护回归和 ARM64 调试 APK；现场由用户复测。不推送，回滚本提交。

- 初版固定阶段 queued / first_media_read / committed / cancelled / ad_plan_bound / ad_seek_requested / ad_seek_landed；三轮审查中的有效报告验证 mpv.vod.queue 及新字段会触发 DiagnosticEvent 白名单拒绝，另有并发捕获与 seek 拒绝误判。最终复用已登记 mpv.event（source=protected-vod，observed.operation=vod-queue，operationId 为候选 ID），不扩大守护或公共模型；原生同步返回、独占命令、随后同代际 SEEK/PLAYBACK_RESTART 和 raw 落点才算确认。首批正数 body 在同一锁内取单调时钟并发布，避免并发时较晚的时钟先占位。单调时钟采在属性/重启回调入口，证据记录在 app 处理/提交时；before_eof_observed 仅相对已观察的前驱结束。共享初始化/媒体字节范围的同一资源无法证明角色，保守不计。计划绑定与实际广告 seek 落地分开，持久化只占有限的固定 pin 槽位。

- **最终验收：** 前两次审查异常无结果，第三次定位三个上述阻断；在预算耗尽后由 Lead 在原八文件内修正和独立验收，无新的风险遗留到发布。实际白名单 10 个键均已登记，生产构造器的七个阶段均通过诊断事件序列化并进入实际 DiagnosticLogBuffer；已通过首读时钟/发布原子性、拒绝及重叠 seek 不记落地、新同代际 SEEK 与 RESTART/raw 位置的回归。十组定向 102/102，Mobile ARM64 调试包成功（F:/temp/p12-mpv-vod-evidence-verified.log），SHA-256 fa56289edab1c57799a7a9ed06e49f3b2141afb4a67ff3cc71334344136d490c。未装设备或推送，未改播放策略。

**Recovery anchor：** 原子闭合以守护提交和注释恢复标签为准。唯一现场后续：用户在 5560 用新版回放原线路；筛选 mpv.event/source=protected-vod/observed.operation=vod-queue，按 observed.operationId 关联。first_media_read.reason=before_eof_observed 才有提前观察证据；committed、ad_plan_bound 与 ad_seek_landed 分别确认正式接管、绑定区间、已观测原生跳转落点。


## 2026-11-30 MPV 开关与撤队后的单次恢复

- F:/temp/esp8-mpv-vod-evidence-followup-5560/latest.txt：f3105f9197 的候选 1/2 分别已原生入队、读到 7482/7477 字节，在旧集结束前因 detached_waiting_foreground 取消；《藏海传》随后一次 fallback_no_result / waiting_foreground_buffer。这不能证明拖动触发，也不能推断所有缓冲已完整。现有保护不放宽。
- A，同日仓内锁定代码：两端 setNextEpisodePreloadText 只显示 EXO，而 PreloadSetting 用共享 exo_next_episode_preload，两个 VideoActivity 均可用于 MPV。仅改可见性，保留原设置和 IJK 隐藏。NextEpisodePreload.tick:126–148 只许 EXO 恢复；VodEpisodeQueue.offer:85–92 有前台门槛变坏时撤掉候选，PlaylistDraft.takeTransport:213–216 已转移，不能复用旧租约。保持原状将卡在已消费草稿；继续保留候选等缓冲会削弱前台保护，不选。选同目标和当前媒体 / 已校验设置与会话，等原有 safeBuffer、真实可播窗口等均恢复后，复用仍有效的准备结果重新建立一次完整保护租约。不改 EXO 恢复、上游/native、网络约束或 TTL。
- F:/wmp 基线 f3105f9197fa2a5fc2afbbc175ebef8ea9699d1f，守护 P12-mpv-preload-setting-and-recovery；两端设置、队列与预载、现有 Robolectric 夹具及本文共六文件。验收：同一集的前台门槛未恢复不得消耗机会，恢复后最多一次；普通停止/切源不投递重试；MPV/EXO 同设置、IJK 不显示；Leanback 定向与 Mobile ARM64。主线脏路径/设备不动；本地提交与标签回滚，不推送。

- **最终验收：** 两端内核选择都会刷新既有设置行；MPV / EXO 显示并保留同一键，IJK 仍隐藏。Lead 对照原 foreground 门槛和接管模型未调整，只有确因前台撤队的同源同会话草稿才可复用仍有效的地址、受保护重建一次。六组宿主测试 65/65，覆盖未满足前台不耗次数、EXO 不进新路径、MPV 最多一次；编过 Leanback，Mobile ARM64 构建成功（F:/temp/p12-mpv-setting-and-recovery-final.log）。APK SHA-256 d59e14521f9f4398e8a7bc49daa062ba4eddda10b1c2d64a35eb7cdc5a920419。未装 5560、未推送。

**Recovery anchor：** 闭合以守护提交和恢复标签为准。现场下一步用新包在 MPV 播放设置核对开关，原线路恢复充分尾段缓冲后观察 mpv_retrying_after_foreground_yield 和后继 committed；这个改动不替未达到前台条件的线路主动入队。


## 2026-11-30 记录 MPV 前台保护的实际失败细节

- 5560 验证 ab4aa10bcb：18:02:46 candidate 1 queued，18:03:08 已读 8192 字节且 before_eof_observed，18:03:09 committed、计划 2 区间（《藏海传》11→12）。《沉靡》E12→E13 的 18:03:56.260 尾段未确认，探测本地 cancelled；18:03:59.261 日志 tail=true 但准备未完成，普通切集。没有证据表明当时为 HTTP 403，也不从分别采样的数字推断拖动或精确缓存缺口。证据 F:/temp/esp8-mpv-foreground-detail-5560/latest.txt。
- A，2026-11-30 锁定 ab4aa10bcb：NextEpisodePreload.tick/safeBuffer 与 PlaylistDraft.foregroundAllowsQueue 的差异是 MPV 准备阶段要求 native 完整或总缓冲到片尾，入队复查另外接受原 bufferedToEnd 容差。保留二者与系统/广告/播放门槛，不尝试放宽来隐藏问题；旧总括日志/事后采样不能解释这次失败，选择从原判断的同一快照记录固定失败码。现有注册 mpv.event / DiagnosticLogBuffer 已验证可用，不新增公共白名单、网络、依赖或落盘通道；本轮是已确定的 App 局部诊断修正。
- 事件 source=protected-vod。已入队以 operation=vod-queue、operationId、phase=foreground_blocked 关联撤队；未入队使用 vod-preparation / prepare_wait、prepare_interrupted 或 prepare_probe_disabled，以 playerInstanceId/mediaGeneration 关联。当前 Job 拖动直接禁用探测与缓冲、系统中断分开记录，避免把 seek 错算成尾段不足。reason 是第一个未满足的门槛，state/positionMs/durationMs/bufferedMs 为原样采样，value 为绝对缓冲位置（毫秒）。flags 位掩码：1 正在播，2 播放广告，4 缓存 EOF，8 native 确认全尾，16 有尚待落地的 app seek 目标；字段不含媒体地址或凭据。固定 pin、同等待原因去重，实际中断与撤队单独保留。
- F:/wmp ab4aa10bcb96e252ccdc5be4256b83c96e6949b7，守护 P12-mpv-foreground-decision-logs。限定 MPV 采样、日志、预载/队列门槛接点、两项现有测试及本文；不改主线路径/设备、阈值、重试或 EXO。以字段可入实际缓冲、准备与队列原规则对照、ARM64 构建验收；本地提交/恢复标签回滚，不推送。

- **最终验收：** 79/79 宿主定向测试，含准备/队列原门槛对照和真实诊断缓冲区序列化。Lead 对照原系统、缓冲与广告条件；新路径在暂停探测/撤队前记同一次判定，不修改门槛、EXO、网络或重试。Mobile ARM64 成功（F:/temp/p12-mpv-foreground-decision-verified.log），APK SHA-256 7e51bca2fc0e21d697246a730432f8fec67b00f8932696e38cf831ae07db16cf。未在 5560 安装或启动，未推送。


## 2026-11-30 保留尾段暂缺缓冲时已预热的 MPV 后继

- 用户明确授权：已入队且合法的 MPV 后继，不应只因尾段暂差缓冲就撤销。暂停/未播放、广告、自动续播/广告策略/范围变化、系统资源和换源等硬撤销仍保留。
- 现场 18:43 operationId=3 已读 7481 字节；旧集仍 READY/playing，foreground_blocked reason=tail_not_confirmed，position=820778/duration=836181，bufferedPosition=835962，差 219ms。撤销后 operationId=4 到 EOF 才完成首读/接管。VodEpisodeQueue.offer 对已 pending 项复查缓冲失败时无差别 cancel()，丢掉原生单后继及在途租约。F:/temp/esp8-mpv-foreground-detail-5560/18-43.txt。
- 修改边界：仅在系统、选源、策略与播放状态均通过、唯一失败为 tail_not_confirmed 或 at_end_without_full_tail（播放器仍 READY/playing、没有广告/seek、未确认已满尾）时保留已经追加的 MPV 单后继；原生自然 EOF、媒体请求与 LOADED 接管继续走既有验证。其他失败原因仍撤销并沿用已有单次重试。未追加的草稿仍受初始缓冲闸门。
- 基线 a8e549e1875c4f4bb0fcc03ffc7346e3ac3f61d4，任务守护 P12-mpv-retain-warm-successor，MPV 前台判据、episode queue、现有 Robolectric 文件和此 P12 文档四文件。Mobile ARM64、决策边界测试。不修改主线、Exo、Lua/native 或 5560；本地提交及恢复标签可回退，不推送。

- 实现窄分类：只有 tail_not_confirmed 或 at_end_without_full_tail，且同一 MPV item/session/ad-policy、仍 READY/playing、无广告/待 seek、无系统策略阻断、缓冲位置有效、尾部尚未达到完整缓冲容差时，已入队单后继保持 armed 并继续采样 predecessor；不提交第二个后继、不新开传输也不重试。暂停、BUFFERING、seek、autoplay、广告策略、scope 和系统资源等不通过时仍撤销。实际 handoff 仍由既有 native EOF/LOADED 触发。

- 最终验收：7 组定向 86/86（Extensionless 31、relay 3、传输 19、MPV 广告边界 9、源时间轴 13、解析 6、短剧协调器 5）；覆盖有效尾差/EOF 等待、暂停、BUFFERING、广告、seek、系统门槛与已满尾不保留。Mobile ARM64 和 AndroidTest 编译/打包成功，F:/temp/p12-mpv-retain-warm-successor-final.log。调试包路径 app/build/outputs/apk/mobileArm64_v8a/debug/app-mobile-arm64_v8a-debug.apk，测试 APK 为 outputs/apk/androidTest/mobileArm64_v8a/debug/app-mobile-arm64_v8a-debug-androidTest.apk；未安装 5560。

**Recovery anchor：** 等候尾差时仍只有原生一个 MPV 后继，真正 EOF/LOADED、广告策略及硬取消门槛未改；本地原子提交与恢复标签是唯一闭合步骤。

## 2026-11-30 MPV 准备阶段与尾段容差一致

- 基线 39eb4ff56de60bc2b61b8da9cd205844d2037465；用户要求继续最新日志对应的修复。前轮任务已提交，本轮保留并显式接纳两个任务自有修改，建立 P12-mpv-prepare-tail-tolerance 守护；限定 NextEpisodePreload、ExtensionlessMp4PreloadTest 与本文，不修改其他代码、主线保护路径或设备。
- 现场 20:16:31 prepare_interrupted/tail_not_confirmed：position=741643、duration=765419、bufferedMs=23755、bufferedPosition=765397，末尾差22ms；还没到 native queued。之前 219ms 案例属于已入队保留，本轮不是同一阶段。日志证据来自 2026-11-30 5560 新版读取；不以原始日志将未确认因果归给拖动。
- A，基线内 NextEpisodeResolution.bufferedToEnd 接受 duration-min(50,duration)，PlaylistDraft 的队列检查也用此标准；MPV prepare/tick 和 Job.onEvents/publishPrepared 的 safeBuffer 却要求总缓冲精确大于剩余时长。采用既有标准，不新定阈值。保持旧样会因22ms末包时戳差中止；扩大到数百毫秒缺证据不选；统一现有50ms容差是最小修正。无需上游、JNI、Lua、依赖或新取址策略。
- 最小验证：真实22ms、50ms容差边界、51ms/219ms拒绝，READY/playing/广告和未知时长等限制保留；tick、活动Job及发布检查一致，EXO逻辑不变。宿主定向与Mobile ARM64构建；现场仍由用户启动复测。不推送，原子提交与本地恢复标签作为回滚点。

- 实现验收：MPV tick、Job.onEvents 和 publishPrepared 共用 mpvBufferBlockReason，统一到既有 bufferedToEnd；EXO 的 enoughRunway 保持不变。已有旧版红测 F:/temp/p12-mpv-retain-warm-successor-tolerance-red.log 在 11ms 合法尾差断言失败；本轮额外固定现场22ms和0/1/49/50/51/58/219ms边界、暂停/BUFFERING/广告/未知时长与缓冲位置。没有改变219ms已入队保留逻辑，也不放行较大缺口的新准备任务。
- **最终验收：** Lead 完整检查两个代码/测试差异，8组定向90/90无跳过，实际22ms和容差边界用例通过。Mobile ARM64与AndroidTest构建成功，F:/temp/p12-mpv-prepare-tail-tolerance-verified.log。APK SHA-256 39fab536827a05ec550ef9a463d0ce4edf04ca8566fcb1914cafd73dd7bc1407，包名 com.fongmi.android.tv.espseekproof；旧已安装APK保存在 ignored task-state 的 baseline.apk。无新增待处理审查阻断。

**Recovery anchor：** 代码及构建已验收，原子提交和恢复标签标识本轮完成；现场唯一下一步由用户启动新包，以《沉靡》原线路验证22ms尾差不再中断准备，并核对同一operationId的提前媒体首读/committed。未安装或启动5560、未推送、主线未改。

## 2026-11-30 MPV 已入队生命周期不沿用解析缓存过期

- 目标：修复用户《沉靡》E16→E17未接管。当前完整轮转日志纠正此前只见E17启动信息的错误结论：21:02:38.173候选2 queued，21:02:39 waiting_foreground_tail保留；21:03:06.013 detached_scope_changed，06.022读到7478字节、06.023 cancelled，06.214旧集EOF，随后普通reload。不存在这一时段的foreground_blocked。F:/temp/esp8-mpv-latest-demilimi-5560/queue-events.txt；历史日志未输出prepared.created或scope各字段变化，因此30秒年龄与现场相符但需确定性回归证明代码缺陷，不假称线上唯一因果已原生复现。
- A，2026-11-30，48313cb901e657f1d26f4058fda30e808508960d：SiteApi.PreparedVodPlayer.matches:276–284把30秒重用TTL与matchesScope分开，EXO queued用无TTL的matchesQueuedExoVodScope:293–295；NextEpisodePreload.PlaylistDraft.isQueuedScopeCurrent:279–282却让MPV回到isCurrent的TTL。提交Source的SiteApi.commitExoPlaylistSource:537–542也给MPV套上相同TTL，必须同步修正，否则播放器已接管但旧Source未清理。VodEpisodeQueue.offer:85、advance:270都是已拥有native单后继的scope检查，首次入队仍走isCurrent:106。
- 方案：复用已有EXO的队列scope契约，保留当前session、site对象/type/cid/api/ext/header/vip flags/flag/id、预载开关，MPV另保留ad-policy代际。不重建租约、不延长未消费结果TTL、不新增候选数或请求，TTL不代表实际URL有效期：服务器拒绝、租约关闭或native失败仍走原普通回退。对比不改会到期撤队；无界延长全部解析缓存会用旧地址且超范围，不选；选择只对实际已提交的两处队列路径移除年龄限制。现有本地标准已明确，本轮不移植上游或扩展网络功能。
- F:/wmp基线48313cb901e657f1d26f4058fda30e808508960d，守护P12-mpv-queued-scope-lifetime；四文件SiteApi、NextEpisodePreload、现有Robolectric夹具与本文。保护主线%SystemDrive%/、app/.cxx/，设备不改。验收：31秒时未入队仍过期、已入队scope仍有效；真实scope/开关/广告代际变化仍拒绝；Source接管年龄无关但scope拒绝有效。Mobile ARM64与有限回归，提交/tag独立回滚，不推送。

- 旧版两个红测均精准命中：已转移真实HLS租约31秒后isQueuedScopeCurrent错误失效；已核实的MPV handoff在31秒后不清理旧Source。F:/temp/p12-mpv-queued-scope-lifetime-red.log。实现仅将这两处切至既有无年龄scope校验，保留首次入队TTL和MPV广告代际。基线APK已按指纹保存到忽略目录baseline.apk。

- **最终验收：** 两个31秒旧版红测已转绿，6组70/70无跳过。真实保护租约已转移后超过TTL仍有效；新建投影仍因过期拒绝；API变化、预载关闭和广告代际往返仍阻断旧候选；已提交MPV Source在31秒后可清理前驱，外来scope或关闭预载仍不执行。Lead复核首次入队isCurrent、重试usable以及native和来源安全链路未改；已发现的两个TTL误用均在本轮修复。
- Mobile ARM64及AndroidTest编译打包成功，F:/temp/p12-mpv-queued-scope-lifetime-verified.log。APK SHA-256 7fa6193b3a3723aa6995173dbf6e07c2490cf4e545077b32a2d711903800fe39。已安装旧版包按指纹保存在ignored任务目录baseline.apk。未安装或启动5560，未合并主线或推送。

**Recovery anchor：** 本轮由守护提交和恢复标签闭合。现场唯一下一步为用户在新包《沉靡》原线路自然切集，候选已入队后跨30秒不应仅因年龄出现detached_scope_changed，并核对同operationId的提前媒体首读及committed。当前回归证明可复现TTL缺陷已修，真实线上新包尚未实测。

## 2026-11-30 MPV 媒体能力与普通播放对齐

- 用户明确授权继续修复：正常 MPV 可播放的下一集不应被预载独立的格式、后缀、MIME 白名单拒绝；不是再补 MKV 一种特例。现场安装 287058507bcfda58cb39fc92faaffb2e068ef202 对应 APK 后，21:44:21 resolving、22.751 prepared、24.725 not_mp4_prefix，43.496 前驱自然 EOF；普通下一集 media-15 的原生 file-format=mkv（51.752、59.695）。证据 F:/temp/esp8-mpv-ttl-followup-5560/latest.txt；探测原始字节未保存，不假称已确认该响应逐字节内容。
- 基线 F:/wmp / fix/mpv-queued-scope-lifetime-20261130 / 287058507bcfda58cb39fc92faaffb2e068ef202，工作树干净。守护 P12-mpv-native-media-admission，允许 MPV 传输、SiteApi、MPV/Lua 本地地址契约、预载/队列接点、三组对应测试、AndroidTest 及本文；主线工作树、全部设备与第三方/native/ABI/依赖不改。初始无脏文件，仍不触碰主线历史保护路径。
- 设计问题：是否必须在 App 里识别每一种容器后，才能把下一集交给 MPV？A 级证据（2026-11-30）：锁定 mpv cca559b41ceb0bb7731cf6ef2e1f33276cd30c42 的 demux/demux_lavf.c:445–518（https://raw.githubusercontent.com/mpv-player/mpv/cca559b41ceb0bb7731cf6ef2e1f33276cd30c42/demux/demux_lavf.c）默认 MIME 提示，但常规探测禁用除 HLS 外的扩展名匹配，调用 stream_read_peek / av_probe_input_format2；demux/demux.c demuxer_list 含原生 Matroska 和 lavf。FFmpeg 固定 177f090e0503b7e013922ca903bde14b1c375f18 的 libavformat/format.c:156–253、256–352 提供通用内容探测（https://raw.githubusercontent.com/FongMi/FFmpeg/177f090e0503b7e013922ca903bde14b1c375f18/libavformat/format.c）；官方 API https://ffmpeg.org/doxygen/trunk/group__lavf__decoding.html 明确 fmt=NULL 自动探测。无需添加 App 容器解析器或升级 native。
- 已读外部源码、官方 API 与原 P12 的 KO 机制参考。上游改动/PR/回滚类别不导入：本轮不合并上游提交，相关 pin 未变；性能论文/算法基准不适用：只修两条路径不一致，不提出性能量化结论。成熟项目证据沿用 P12 已登记的 KO 原生 append/prefetch，只说明机制；不把本地格式白名单归因于 KO 或 mpv。现场日志是实际兼容失败证据，不等同所有来源实测。
- 比较：不改会继续拒绝 MKV；追加 MKV/TS 魔数白名单仍会错拒普通 MPV 支持的其他容器；选择通用内容转发，保留实际 MIME/缺失时 application/octet-stream，让同一 native demux 识别。使用不暗示 MP4 的 token 化本地 index.media，Java/Lua 精确允许该 App 自有地址，兼容原 index.mp4 夹具但不放开任意 URL。显式/不透明 HLS 应复用普通 HlsPlaylistRewriter，不以未知标签、多变体、加密误当格式不支持；引用资源仍必须逐跳受保护，不能简单透传会绕过凭据和目标边界的清单。
- 不引入无限并发/内存/下载，不改变广告时间轴、一次已验证接管、前台/系统调度、EXO、错误普通回退。接受的是能力一致，不承诺网络失败、不可安全解析的来源、用户主动取消或来不及完成的情况百分百命中。回滚为独立撤销本原子提交和恢复标签；不推送，不安装/启动5560。
- 验收：先让旧版 MKV/TS/任意安全后缀在真实 loopback 读/Range 用例失败；新版返回原始字节及 MIME、保留签名、探测不计媒体首读，真实 body 计首读；安全目标、跨源凭据、HTTP/Range 失败仍保持；HLS 不透明地址/多变体/加密逐跳和广告区间覆盖；Java/Lua token 化通用地址接管。宿主定向一次最终验证及 Mobile ARM64/AndroidTest 构建。实际站源仍由用户启动验证，不把宿主和构建当现场成功。
- 最新审查建议：先解除准入/传输的 MP4 与后缀分类；reference-bearing HLS 每条子请求均需重写回租约，禁止把清单原样交给 native；DASH/EDL 原样交给 MPV 可能按上游默认策略展开，不能绕过逐跳安全检查。只读审查完成无文件修改、无设备/媒体访问；细节见子代理交接。HLS 复用 HlsPlaylistRewriter 时 URI mapper 必须失败闭合；data: URI 有明确本地边界。
- 已按旧版新回归红：F:/temp/p12-mpv-native-media-red.log：MKV/TS/未知 MIME/任意后缀的真实 loopback lease 被原 not_mp4_prefix 阻断；MPV suffix gate 同样失败。额外在 F:/temp/p12-mpv-native-projection-red.log 复现 SiteApi MPV result 投影把 Matroska/WebM/TS/octet-stream MIME 判为 null。4/4 旧版失败，不以此推断播放编解码器拒绝；未改 MPV/MIME/native 识别。
- lead 已移除两个未入队 MPV 专用媒体类别闸门：SiteApi.prepareMpvPlaylistResult 不再猜全部为 video/mp4、不再仅因 format 不匹配拒绝；SiteApi.isMpvPreparedHttpUrl 仅保留已存在安全 HTTP/直接网络校验。MpvPlayer + Lua 只对受保护 token 增加 index.media；旧 index.mp4/index.m3u8 仍兼容。新增真实 MKV fixture 的 libmpv 同实例 handoff Instrumentation 测试，不接触 5560。
- 传输及其专属测试由 mpv-parity-audit 子代理完成，限 VodMpvQueueTransport.java / VodMpvQueueTransportTest.java；其余 contract 和真实 MKV AndroidTest 由 Lead 实现。队列保护、地址/DNS、凭据隔离、Range 校验都要保留；如果 HLS/DASH URI 无法安全重写，不得透传原始外部引用或宣称全面格式兼容。run=1/3；只读审查无更改。最新旧 APK SHA256 7FA6193B3A3723AA6995173DBF6E07C2490CF4E545077B32A2D711903800FE39 已拷到任务 ignored baseline.apk，便于恢复；不安装或修改任何设备。

- Lua 专项已过：独立执行新增的 exact index.media token 回归，Lupa 2.8/Lua 5.5 PASS。完整历史 fixture 在测试第9行报 expected empty/got TERMINATED/NEXT_EOF；Git HEAD 未修改版执行同样在该事件序列失败，归类为已有测试期待与当前终止事件协议的差异，不篡改事件语义或声称全量 Lua 通过。

- 2026-12-01：child 第1轮干净 hand_back，无生产修改/测试/越界，指出单个 adTimeline 不能保持多变体选中时间轴、原 DASH BaseURL 例子不含动态 SegmentTemplate，不按失败处罚。Lead 冻结复用 MpvHlsProxy.resolveAdTimeline 既有选择规则的新包内接口 adTimeline(long selectedBitsPerSecond)，原无参委托0，child 第2/3轮在原两文件内实现 HLS/DASH 逐资源受保护映射。未引入新的广告产品策略。
- Lead 新增异步清单后更新计划/切源隔离的测试 committedMpvAdTimelineReadsTheActiveLeaseAfterManifestSelection，当前 MpvPlayer 尚用固定快照；首个 red 运行撞上 child 活跃编辑时 Template 尚未完成的编译状态，已归为不完整并发快照，不谎称有效红测、不重跑同命令。等 child stable 后先运行该测试，再完成 MpvPlayer 选变体动态绑定。
- AndroidTest 使用真实 MKV fixture 经本次 lease 的安全调试 exchange；除同 MPV 实例与 verified LOADED 外，还须在旧集仍为 current 时观察 positive media body read（不是 hasNativeMediaRequest 请求开始标记）。测试只编译不装机，用户原线路尚未复测。

- 已有有效整体红测：F:/temp/p12-mpv-native-transport-run2.log，64 项仅 committedMpvAdTimelineReadsTheActiveLeaseAfterManifestSelection 精确失败，其余 transport/MIME/签名/Range/HLS/AES/多变体/DASH 路由回归通过。Lead 随后在 MpvPlayer 保存精确 URI 绑定的已提交租约，按 cachedSelectedHlsBitrate 动态读取与普通 HlsProxy 完全相同的 resolveAdTimeline 选择规则；未绑定或其它 URI 不借用。新接管/日志读同一实际选择计划。
- 检查发现的三个实质问题已交回作者修正：DASH init/index Template 被错记 media 首读；桌面 Xerces 特性在 Android Harmony DOM 不兼容；合法 RepresentationID 含点被不必要拒绝。作者报告补角色、actual Harmony DOM Robolectric、点ID回归，最终联验待收。真实媒体类型由 manifestMimeType() 传给原 queueResult：不透明 HLS canonical MIME、多变体和 DASH 的 native/队列类型不再靠后缀误判；不改实际签名 URI。
- 完整 Lua fixture 的原 TERMINATED/NEXT_EOF 期待已核对生产协议，不再期待无事件；新增断言 terminal 只发一次并需要 ack，未改 native 事件语义。F:/temp/p12-mpv-native-lua-final.log 完整协议 PASS，包含 index.media 及坏 UUID/Host/query/port 拒绝；先前所记“仅专项 PASS”已被完整结果替代。
- 独立只读安全审查 mpv-manifest-safety-review run1/3 查到 HLS 同行 URI 既 quoted 又重复 unquoted 可漏出原始私网地址，已有精确构造与 pinned FFmpeg 解析依据。Lead 已发回专属 Transport 作者修完整属性语法/重复 URI，要求真实 regression，不允许给 tag 做新白名单规避。当前不得交付或声明安全验收完成。

- 2026-12-01 后续独立审查发现并已路由修正：HLS quoted/unquoted/duplicate URI 与非 URI 属性嵌入引号、equals 前后空白；DASH inherited SegmentTemplate 在 Representation 实际 BaseURL 前提前解析；大继承 SegmentTimeline 扩展内存。最新代码完整语法校验、每 Representation 有效基地址 materialize、clone 前节点/字符预算和 bounded Writer，未知无害 EXT 标签保留。DASH init/index 不计真正媒体首读，Android Harmony DOM 实际解析回归覆盖 DTD/entity 拒绝。
- SDP/快捷方式/PLS/EDL 等是 native 自行打开外部引用的描述，不是普通二进制视频容器。锁定 mpv demux_lavf.c:62–63、510–517 的 PROBE_BUF_SIZE=10MiB；仅 4KiB 不能保护后续原生探测。当前不仅准备阶段，还在 native 实际收到的同一 GET Response（root/child）上完成有界检查，避免准入后源变化；超窗非ASCII/无版本 SDP、原始响应变化测试覆盖。已完整小文件、首字节NUL以及 native maximum-score EBML 可短探测，其余不按后缀或 MIME 拒绝，必要时检查最大 native probe 窗口；无法确认则回原普通播放。
- 子任务执行记录：只读审查之后 implementation run1 clean hand_back（不处罚）；run2 实现；run3 最终命令在测试源码 list 缺右括号编译失败，0 tests。F:/temp/p12-mpv-native-parity-final.log。不采纳旧绿结果代替新源码。R8 fallback 由 Lead 接手这个任务：修括号，修 URI 名与 equals 空白会漏改写的具体缺陷，再独立跑 F:/temp/p12-mpv-native-units-final.log：74项、73通过，唯一 AES fixture 用 split quotes 取到 X-UNKNOWN 而非 URI。修为定位 URI 属性，保留 key 同源/凭据/字节断言。
- 独立审查还发现性能回归：正常 TS 分片被强制读完整/最多10MiB再转发，不能以安全名义上线。已直接下载并读取固定 FFmpeg mpegts.c，任务忽略目录 mpegts-pinned.c；analyze:613–639、mpegts_probe:3579–3619。10个有效包、按204-byte探测计数和全部同步字节噪声处罚的 native 分数达到100，才可优于 SDP；不是原三同步字节弱规则。新增 largeTransportStreamStartsWithoutBufferingTheSegment 在4KiB后阻塞真实 Source，要求首字节不等整段，先跑 red（F:/temp/p12-mpv-native-ts-latency-red.log）。
- 完整 Lua 协议已通过 F:/temp/p12-mpv-native-lua-final.log，不重复验证。SDK/native/上游锁与主线无变更；未安装/启动5560。剩余未支持外部引用形态明确保留普通回退，不声称字面“所有能播的100%无条件预载”；网络时序、用户取消、调度/安全检查与媒体容器能力分开。

- 最终代码验收（Lead）：已完整检查所有变更路径。MPV 首次投影只移除旧 MP4/MIME/后缀闸门，安全 HTTP/direct/会话/设置策略保留；token 仅精确增加 index.media。content-classified HLS/DASH 的 MIME 传入现有队列与 native handoff，已提交 HLS 时间轴按现有 selected bitrate 解析；上一个当前项不借用待播计划。传输只本地token/已登记子路径，外来 Host/query/端口/UUID、循环/私网目标、Range错位与跨源凭据沿原校验。
- TS 性能回归已精确 red→green：F:/temp/p12-mpv-native-ts-latency-red.log 旧行为在真实上游 Source 的4KiB后阻塞，首字节timeout；新 transportStreamProbeWins 复用锁定原生2KiB初始窗口和 mpegts_probe/analyze 的 maximum-score判据，不靠后缀/MIME或三同步字节放行。锁定 mpv stream/stream.h:32 证明 STREAM_BUFFER_SIZE=2048；FFmpeg score源码已落任务忽略目录，10个有效包及 sync噪声处罚需native分数>=100才跳过额外探测。未知内容仍有界检查，错误文件仍由MPV识别失败回退。
- **最终宿主验收：112/112，无失败、无跳过**，F:/temp/p12-mpv-native-verified.log，Gradle exit0。9个suite覆盖 HostTransport37、Android Harmony DOM1、Extensionless/MPV投影与选计划37、HLS rewriter8、adblock6、ad boundary9、native relay3、resolution6、coordinator5。实际 HLS同源/跨源/AES/MAP/多变体、DASH按Representation继承/XML/template/range/expansion、SDP overscan与native响应变更、HEAD/初始化不算首读、取消/凭据/地址保护均在最终快照通过。完整 Lua PASS 已记录，不因纯Java更改重复执行。
- 不将范围说成字面上的全部能播场景无条件命中：普通自包含媒体由MPV识别，不再维护预载容器后缀白名单；VOD HLS多变体/AES与静态DASH受保护映射已实现。live/dynamic、外部content steering/未解析HLS变量、DASH XLink/Location/PatchLocation、需native另外打开的EDL/PLS/shortcut/SDP描述以及超出资源预算的清单走原普通回退。网络、前台/系统调度与用户失效取消也仍可能使实际预载未命中。不能把安全缺失伪装支持，不能把112宿主测试当用户线路已原生接管。
- 最后独立复审曾清除已确认的HLS解析/继承DASH/同响应SDP安全问题，并指出TS整段等待；Lead按上述锁定原生计分加回归修正并联验。子代理失败状态与最终验收分开：没有接受编译失败或旧快照的绿；本会话未记录Session路由allowlist，未宣称子模型获授权。

- **最终产物验收：** Mobile ARM64 应用包及 AndroidTest 包构建 exit0，F:/temp/p12-mpv-native-build-final.log（3m52s）；AndroidTest 新增真实 MKV 同实例、旧集前正数媒体 body 首读及实际起播断言，仅编译未装机运行。应用 APK 168807044 bytes，SHA256 0812174549cba6adeaf648c31f2fb7578e1b54f1616a488654ab0cc94d23d3a0；测试 APK SHA256 c0b4208e4a5d91b6eeeb2c6eb8a364679f7c413348faf806a0cb79aa9bb9625c。应用包 com.fongmi.android.tv.espseekproof / arm64-v8a，v2签名校验通过；与 baseline.apk 的27个 .so 字节身份完全一致，打包Lua与本轮源字节一致。
- 最终接受：Lead 在子代理第三轮编译失败后仅对该任务边界接手修正、独立检验；112宿主 + Lua全序列 + 两APK构建/签名/27库身份通过。审查指出的HLS目标漏出、DASH继承/扩展、Android XML、初始化首读误判、SDP实际Response与native探测窗以及TS整段延迟均已路由到回归和实现，不留已知阻断到交付。没有设备实际原线路成功证据；不宣称任意外部引用/所有协议百分百预载。

## 2026-12-01 实测 MPV HLS 后继有队列但 EOF 前没有媒体读取

- 目标：在用户持续要求普通播放与预载能力一致的授权下，补上 MPV 已证实的 HLS 实际分片预热；对同一候选、同一已选线路、仅一个有界媒体前缀使用同一受保护上游响应供 native 后续继续读，不预取完整集、不读多变体、不放松 DNS/凭据/Range/取消/前台/广告规则。
- 活动目标最近两部：沉靡 E18、藏海传15。原始设置和历史已备份至 F:/wmp/.codex/task-state/generated/P12-device-matrix/5560/20261201-024351/settings-history.tar。安装新包后实测沉靡 E17→E18：MPV operationId=1 在EOF前实际读取7477字节，committed和native_transition engine=mpv；E18实际播放。沉靡 EXO 同候选 queued/source_committed/native_transition engine=exo，但 ExoPlayer 在 E18 4K HEVC 3840x2160 初始化 OMX.google.hevc.decoder 失败，未首帧；不能报告 EXO播放通过。藏海传 EXO E16→17 同样在 EOF 前 queued、source_committed/native_transition engine=exo，E17 media3-first-frame-callback 后实际播放。
- 藏海传 MPV E15→16 的候选operationId=2 queued后至EOF没有first_media_read，cancelled reason=not_observed；再一轮 E17→18 候选operationId=3同样 queued并在EOF前not_observed取消；之后普通 MPV E18播放。两轮证据：生成路径下 canghai-mpv-e15-events.jsonl 和最新 capture-mpv-final.py。根因为锁定 MPV 上游的HLS机制，而不是后缀/解码猜测。
- A级一手来源：官方 https://mpv.io/manual/stable/#options 手册（2026-12-01），prefetch-playlist明确不影响HLS；HLS按单个media-item处理，分片预取由demuxer/cache负责。上一次实现只把下一集装入native playlist并打开prefetch-playlist，progressive确实会取媒体而下一集M3U8不会。当前代码/host测试没有创建或确认“候选HLS首segment body已在EOF前ready且接管后复用”的保证。官方资料与现场多候选 not_observed 连续red吻合。
- 方案比较：不变会持续queued但无片段、回普通切集；原生开关无效，继续调开关或任意放宽主集保护无效/会影响当前集；对所有变体或整段另发预取违反单候选和资源预算。采用lease内部仅选取实际bitrate对应的首个HLS Media Segment，发起一次限时受保护GET，最多warm前缀256 KiB，将同一Fetch响应绑在该resource直到loopback/native消费或close；音频rendition/AES key/MAP/初始化和master playlist均不得误当媒体。继承现有token/DNS/redirect/同origin认证/Range/身份编码/8并发请求、16本地连接和close取消。Range读同一暖响应可验证字节/原内容长度；缺少明确可选HLS媒体资源/多变体bitrate不匹配时不改用不对应线路伪造首读，记录候选未预热并安全回普通流程。
- 不改变 queue cancellation rules：用户seek/换线/关闭预载/广告代际变化/系统或当前集状态失效，原本会关闭transport和active Fetch；预热数据属于同一transport、单segment、每transport≤256KiB，与解析缓存TTL生命周期分开，close即清除。成功证据在一个queueId下是首segment有正数真实媒体body读取且 before_eof_observed → committed/native_transition；只有armed/HEAD/manifest/key/MAP不算。
- P12唯一文档复用；本子任务守护P12-mpv-hls-segment-prefetch已经启动，基线72f8a484dd，范围7路径：Transport、MpvPlayer HLS selected-rate getter、NextEpisodePreload调用、transport Robolectric、相关候选测试、MKV/HLS native instrumentation及本文。无pre-existing dirty路径。当前未修改代码，先进行同响应暖segment红测试。

Recovery anchor（2026-12-01 04:48 UTC+8）：MPV progressive场景已真机通过；藏海传两次MPV HLS候选确认为queued→not_observed。唯一下一步：为HLS selected media response与same-lease loopback replay添加 RED host test，并核验实际selected variant取值。


### 2026-12-01 设备矩阵与暖响应实现进展

- 受保护HLS单媒体前缀已接入openBound生产路径：当前MPV observed selected bitrate传入；master只选exact匹配/唯一variant，单条guarded Fetch/256KiB prefix供同一lease native读取和Range回放。状态ready不等同已提交，继续以同queueId下媒体实读、native LOADED/committed、实际画面验收；未知线路仅不预热，不能新设准入闸门。
- 本轮116定向宿主测试全过、真实5560 HLS instrumentation两次OK（同一libmpv、上集仍current时真实段读取、复用segment上游GET、native接管实际续播）。API28不支持InputStream.readAllBytes，设备fixture已换兼容读法；保留实际MKV与唯一可信HLS native测试，删除重复未运行草稿。
- 5560原线路藏海传E18→19：07:31:06.949 hls_media_warm status=ready；07:31:07.692 queueId1 queued；07:31:29.246 first_media_read before_eof_observed bytes=262144；07:31:30.182 committed和ad_plan_bound count2；07:31:30.217 native_transition engine=mpv；E19持续播放，07:36:31.650 ad_seek_landed。脱敏证据忽略目录20261201-024351/canghai-mpv-hls-final-events.jsonl。resume定位测试只改一行History position，事前完整DB/prefs归档并核对SQLite integrity，结束需恢复原始测试前记录/开关。
- 沉靡EXO的队列交接03:23:40.636已确认native_transition，随后E18本集解码配置失败；本轮直接打开E18并明确软解也仍MediaCodecVideoRenderer error，OMX.google.hevc.decoder 3840x2160 HEVC配置未成功，无首帧。暂不把“声明format_supported=YES”当可实际解码，也不因这个测试擅改EXO/native/依赖；它是失败验收案例，不能报告四组全过。
- 独立暖响应复审发现3个错误，均以新测试复现：shared MAP/segment字节被误作媒体；HLS BYTERANGE目标在2MiB但暖byte0；unknown-total chunked300KiB却伪造206 end400000。已修prewarm/replay共用countsAsMedia，byteRange资源不预热但原native Range保持，未知总长且超prefix请求回原已校验Range。重跑全套F:/temp/p12-mpv-hls-range-green.log，结果待收。

Recovery anchor（2026-12-01 08:10 UTC+8）：guard P12-mpv-hls-segment-prefetch active，6文件未提交，base72f8a484dd；最新设备测试包67e8…dffc但共享初始化/范围修正尚未重新打包。唯一下一步：收最终范围/证据回归及只读复审，再重建安装后跑最新包native HLS/MKV与原线路Canghai/EXO，恢复测试前历史与设置并闭合提交/tag。


### 最终验收（2026-12-01）

- 本子任务按Lead-Core完成，独立暖响应审查先指出shared MAP媒体首读、BYTERANGE错误前缀、unknown-total虚假206以及PART优先于完整segment。各项都有明确失败回归；最终仅从rewritten.segments第一个完整EXTINF资源定暖目标、共享role不计媒体、BYTERANGE不暖但保留原正确Range、未知总长超prefix回origin checked Range，Fetch正常/异常消费及close均释放。最后只读复核对新snapshot给出clean，最终接受由Lead独立完整diff与120宿主测试、实际native和原站证据共同决定。
- **120/120宿主测试通过，0失败/0跳过**：F:/temp/p12-mpv-hls-accepted-units.log；最终Mobile ARM64应用和AndroidTest构建exit0：F:/temp/p12-mpv-hls-accepted-build.log。真实5560原生HLS暖段同响应复用/EOF接管及真实MKV接管 **2/2通过**：F:/temp/p12-mpv-hls-final-native-device.log。设备fixture只使用已存在公开测试asset，未修改上游/ABI/native，27个.so与原基线逐文件SHA256完全相同，v2签名验证通过。
- 最终应用SHA256 **cabd30d58ce08c84a1d8ca8f94985deaa5a362051e83d6c98b34492e7cf7d4f8**，168807068bytes；AndroidTest SHA256 **1fd506f677b3dd1a52856ad85893350457dc646a251d17a1d31fafd3d7d88591**。两个包已install-r至emulator-5560，未卸载或清数据，其他模拟器不操作。真实原站矩阵见 F:/temp/p12-preload-matrix-5560/verification.md（配套4组脱敏JSONL与状态）。

| 真实来源 | 核心 | 最终自然切集 | 提前读取/交接 | 实际播放验收 |
|---|---|---|---|---|
| 藏海传 热播[采]原线路 | EXO | 19→20 | 08:22:35.686 queued；08:22:58.033 source_committed；08:22:58.041 native_transition | 08:22:58.223 media3-first-frame-callback，下一集持续播放，通过 |
| 藏海传同站同线 | MPV | 20→21 | hls_media_warm ready；op1 first_media_read=262144/before_eof_observed，08:25:51.003 committed，08:25:51.045 native_transition | 21集实际播放，通过；此前E18→19也实测成功并观察到ad_seek_landed |
| 沉靡 木偶[盘]baidu | MPV | E17→E18 | op1 first_media_read=7481/before_eof_observed，08:30:58.437 committed，08:30:58.474 native_transition | E18实际播放，通过 |
| 沉靡同站同线 | EXO | E17→E18 | 08:35:04.904 queued，08:36:18.966 source_committed，08:36:18.975 native_transition | **播放未通过**：E18 HEVC3840×2160的OMX.google.hevc.decoder在MediaCodec.native_configure抛IllegalArgumentException，STATE_ERROR=7，无E18首帧 |

- 未通过EXO案例在此前72f8a484dd及本轮直接E18/界面软解重试均存在，不把声明format_supported=YES当真实支持，也不把queue交接当画面成功；EXO/native解码改造不在HLS预热修复边界，本次未扩大到原生依赖。完成的是四组真实验证及本轮确认HLS缺口的修复，**不声称4组全部通过或已修复EXO的4K解码问题**。
- 原始DB/prefs在开始已备份。所有片尾resume fixture只在app force-stop后改测试进度、核心，再由应用自然EOF；无按“下一集”模拟自动事件。完成后恢复原两条History全部字段与初始应用preferences的精确字节：沉靡E18=7844ms，藏海传15=9129ms，player=2、两个预载true。意外测试新音乐记录仅删该新key，无关旧记录保留。恢复前后均有独立归档，SQLite integrity=ok；恢复JSON在ignored P12-device-matrix/5560/restore-20261201-083849/restoration.json，preferences SHA256 c90d3b61bfb8a227b51e085454e6d0527c481d9d604e29eeb96b1920a27c59cf。应用最终不继续播放。
- 主工作树%SystemDrive%/和app/.cxx/原有脏路径未触碰；isolated本轮生成app/.cxx归档至ignored任务输出，不纳入提交。仅HLS子任务6路径变更，允许7路径scope未扩展；无push/merge。此前估时已超，额外成本来自真实HLS缺口修复、独立边界回归、UI自动化就绪及4K慢解码等待；最终不以估时降低验收或跳过失败结果。

**Recovery anchor（最终闭合前）：** guard P12-mpv-hls-segment-prefetch active，base72f8a484dd；全部代码与构建验收完成，四组原站3通过/1独立解码失败已诚实记录，设备设置/原进度已恢复。唯一下一步：guard finish 原子提交与annotated recovery tag；随后按验证已全部执行的事实结束验证目标，不宣称四组播放全绿。
