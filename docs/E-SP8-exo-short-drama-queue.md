# E-SP8：Exo 短剧队列连播设计

## 0. 状态与 Recovery anchor

- 状态：**IMPLEMENTING／用户已批准按本计划实施；尚未完成代码、设备验收或正式放量**。
- 日期：2026-09-08，Asia/Shanghai；本轮起始时间 20:58，预计 21:16 前完成文档。
- 用户目标：减少短剧自动下一集的重新起播、转圈和画面中断；识别依据使用现有“短剧源设置”，而不是时长猜测。
- 完成标准：第 11 节四阶段实施及第 12 节验收；请求／解析隔离、单实例有界队列、双端业务事务、受控预载全部接通，定向测试和双端编译通过，真实设备对照证据齐备，原子提交及 annotated recovery tag。实验默认关闭，正式放量保留用户批准门槛；不得以 queue-only 或编译通过替代完整完成。
- 本地基线：`dev1@ae64c42369a6b2ee660fee86cbe47c40382df667`；起始工作区干净，无受保护的既有脏文件。
- 实施基线：`dev1@655bf1a61e752dd5c6ccbbc3e92f92e2c6a35c02`；2026-09-08 21:20 首次恢复，工作区干净，无受保护脏文件。前一设计 guard 已 finished，不存在遗留实施进程。
- 本轮 lane：`upstream`；task guard：`E-SP8`（active）。
- 本轮允许路径：第 11 节明确列出的 App 文件、对应测试、本文件及索引；实际封闭列表见 guard scope。不改依赖／lock／AAR／native／布局／其他页面，不自动切换分支。
- 已完成证据：本地识别及切集调用链、请求头工厂、解析任务取消模型、预缓存保护、本地 AAR API／sources、官方播放列表与预加载资料、FongMi 对照源码、维护者讨论。
- 尚未验证：真实连续切集、各类 LoadControl 的准入组合、Spider 取消／重入、网络争用、字幕／历史时序及设备性能。文档校验不能替代这些验证。
- 当前改动／验证：仅更新本文件和索引记录实施授权；生产代码尚未修改，未运行新测试或构建。
- 回滚锚点：实施基线 `655bf1a61e752dd5c6ccbbc3e92f92e2c6a35c02`；后续只回滚 E-SP8 原子单元，不更换依赖产物。
- **下一步（唯一）：实现并验证每项 HTTP 请求／缓存身份隔离及队列取消身份契约。**

## 1. 设计结论与非目标

采用：**现有短剧源设置 + 单个 ExoPlayer + 当前集／下一集有界播放队列 + 下一集预解析 + 受控 playlist preload + 真实媒体项过渡提交业务状态**。

成功的自动过渡边界不主动调用播放器的 `stop()`、`clearMediaItems()`、`release()`、`setMediaItem(s)`、`setMediaSource(s)` 或 `prepare()`，也不走 Activity 的完整 `onRefresh()`。这里禁止的是播放器重启，不是禁止取消旧集后台缓存任务。

保证范围是同一次前台播放会话内的 App 行为：不主动重建 ExoPlayer、PlayerView、Surface，不主动重置页面。系统销毁 Surface、生命周期重建、播放器错误恢复和显式换源不属于这条成功路径。

不承诺所有资源使用同一个 MediaCodec、绝对零黑帧、绝对零音频间隙或跨集连续时间轴。每集仍是独立 MediaItem，进度从该集起点计算。编码、音轨、分辨率及渲染要求变化仍可能导致解码器重配置。

非目标：文件合并、本地 HLS／TS 伪直播、FFmpeg 转码、播放器内核迁移、双播放器方案、MPV／IJK／System 队列改造、全局缓存重写、依赖升级、短剧页面重新设计。

## 2. 当前实现与缺口（已核对）

以下代码位置均以本地基线为准，行号仅用于定位。

| 位置／符号 | 现有行为 | 本任务处理 |
| --- | --- | --- |
| `app/src/main/java/com/fongmi/android/tv/setting/Setting.java:922–932` | 读写 `short_drama_config`，统一调用 `isShortDramaSiteEnabled(key, name)` | 原样复用，不新增分类配置 |
| `app/src/main/java/com/fongmi/android/tv/bean/ShortDramaConfig.java:52–63,113–120` | 排除站点优先；启用规则匹配站点 key／名称；无自定义规则时使用 `[短]`、`短剧` | 不改识别语义 |
| 移动端 `VideoActivity.java:7679–7694` | `isShortDramaSource()` 判源；`isShortDramaSession()` 锁存短剧界面形态，避免换源后布局突变 | UI 会话标志不等于队列资格 |
| TV 端 `VideoActivity.java:7192–7199` | 短剧模式同样使用源设置 | 两端复用识别策略；不修改布局 |
| 移动端 `VideoActivity.java:3324–3338,4597–4607,7514–7515`；TV 对应切集路径 | 自动下一集最终进入 `onItemClick()`／`onRefresh()`，保存历史后 stop、clear、重新取流；倒序播放使用 `isRevPlay()` 选择相邻集 | 增加受控自动过渡分支；原路径作为回退 |
| `app/src/main/java/com/fongmi/android/tv/player/engine/ExoPlayerEngine.java:981–996` | 启动资源时设置单个 MediaItem、启动 PreCache、prepare、play | 首集保留；自动队列过渡不调用 start/restart |
| `app/src/main/java/com/fongmi/android/tv/player/exo/MediaSourceFactory.java:201–205,268–276` | 创建源前修改共享 `OkHttpDataSource.Factory` 的默认 headers；使用现有 DefaultMediaSourceFactory | 加入下一集前必须解决请求配置的独立所有权 |
| 同文件 `:208–214,250–265` | 保留 `***`／`|||` 的 ConcatenatingMediaSource2、多协议、提取器、共享磁盘缓存；前台缓存源不写磁盘 | 不替换成仅支持 Progressive 的工厂；特殊拼接首版走旧路径 |
| `app/src/main/java/com/fongmi/android/tv/model/SiteViewModel.java:141–155,221–231` | 同类 PLAYER 任务递增 taskId、取消上一个 Future，并投递到前台 LiveData | 下一集预解析不能直接复用这个结果槽，否则会覆盖／取消前台播放请求 |
| `app/src/main/java/com/fongmi/android/tv/player/exo/PreCache.java:149–193` | 绑定当前 MediaItem、磁盘 key、当前路线与生命周期；已有缓冲、seek、内存、系统条件及熔断保护 | 不是现成的“下一集预加载管理器”；真实过渡时需要重新绑定当前项 |
| `app/src/main/java/com/fongmi/android/tv/player/exo/AutoLoadControl.java:185–190,262–266` | 已有 `shouldContinuePreloading` 委托和内存暂停约束 | 保留并补足队列准入，不用默认 LoadControl 覆盖它 |
| `app/src/main/java/com/fongmi/android/tv/player/exo/ExoPreloadTrafficCoordinator.java` | 已统计 CUSTOM／MEDIA3 预载竞争，带会话身份与释放保护 | 可复用统计，**它不是互斥调度器**，不能误认为已经消除竞争 |
| `app/src/main/java/com/fongmi/android/tv/player/PlayerManager.java:8442` 起的 `Player.Listener` | 当前状态、轨道、不连续、错误与诊断回调 | 补媒体项身份桥接和自动过渡提交，不假定已有业务 Listener API |

本仓库已有的 UI 换源保持修复 `af0bc991d9e281a19238dc292f85d651304de696` 和短剧手势修复 `86d351d54c21c89f72d8559f0283a5887e5b792e` 必须保持。短剧 dock、全屏形态、上下滑切集不能被队列重构覆盖。

## 3. 短剧识别与首版准入

### 3.1 分类唯一依据

```text
Setting.isShortDramaSiteEnabled(currentSiteKey, currentSiteName)
    1. disabledSites 中站点 key 忽略大小写精确命中 → false
    2. enabledSites 非空 → 按自定义规则判断
    3. enabledSites 为空 → 按默认 [短]、短剧 判断
    4. 启用规则对站点 key 或名称进行忽略大小写的包含匹配
```

这是站点级分类，不识别每部作品的类型。综合源被配置成短剧源后，其中作品不会因时长不同而自动退出短剧分类；不要擅自加入标题、分辨率、竖屏比例或“少于五分钟”的猜测。清空启用规则会回到默认规则，不代表关闭全部短剧源。

### 3.2 分类、资格、时机分离

| 决策 | 依据 |
| --- | --- |
| 是否短剧场景 | 当前源设置；UI 锁存只负责界面 |
| 是否允许队列增强 | 下述首版准入条件、实验放量及用户现有预加载设置 |
| 何时解析下一集 | 当前首帧后、前台解析空闲、资源条件许可时尽早一次性解析 |
| 何时下载下一集数据 | 当前播放安全水位、seek 恢复、负载与取消完成状态；时长／进度仅作调度输入 |

首版准入条件全部满足才启用：

- 当前源命中短剧配置；Exo 视频点播；存在相邻集；实验开关允许；用户没有关闭相关预加载能力。
- 已获得或可以安全后台获得普通 HTTP(S) HLS VOD／渐进式 MP4 直链及完整请求配置；URL 后缀不能单独证明协议类型。
- 不需要 DRM 会话、嗅探／二次解析、内核切换、特殊解密或 renderer／特效重建；不包括直播、RTSP、光盘／ISO、内部多段拼接、音频／阅读器和未验证代理生命周期。
- 首版使用普通顺序或现有倒序规则；不支持的随机／重复模式继续走旧路径，不修改用户配置来强行准入。
- 下一集没有必须保留的非零起播点、片头／片尾跳过或其他提前切集语义；在这些语义接通并验证之前，**不进入增强路径**，不静默忽略它们。
- 当前会话未处于前台恢复、seek 恢复、内核降级或错误熔断；后台解析能够遵守第 5 节取消与线程约束。

这是首版功能覆盖限制，不是把这些资源重新分类为“非短剧”。不准入时仍保留短剧界面和原有播放功能。

## 4. 架构与数据契约（拟新增，不是当前已存在的 API）

```text
Mobile / Leanback VideoActivity
  ├─ 原首集／手动选集／失败回退路径（保留）
  └─ ShortDramaQueueCoordinator（共享业务状态机，拟新增）
       ├─ 短剧准入、按既有顺／倒序找相邻集
       ├─ 独立下一集解析结果通道、generation 取消隔离
       └─ PlayerManager 最小队列接口
            └─ ExoPlayerEngine
                 ├─ item-scoped MediaSource → addMediaSource
                 ├─ 现有 LoadControl + 有界 playlist preload
                 └─ 真实媒体项事件 → 当前业务状态提交
```

只新增一个共享业务协调器，避免在手机和电视端复制两套状态机；快照／结果类型优先作为嵌套不可变类型，不预先搭建泛化播放队列框架。

建议的引擎契约是 `supportsQueue()`、`appendNext(snapshot)`、`invalidatePending(generation, reason)` 及结构化过渡事件，具体签名在实施前按现有接口收敛。其他内核默认返回 unsupported，不增加实际队列行为；业务 Episode 对象不泄漏进底层引擎接口。

| 数据 | 内容与约束 |
| --- | --- |
| 会话身份 | `generation`、配置／站点 key、作品 ID、线路、画质、内核、顺倒序快照；与 UI 短剧会话锁存分开 |
| 剧集身份 | 使用作品／线路／剧集稳定 ID；若无 ID，则使用当前列表快照内不重复身份。不能只用标题或播放 URL |
| `mediaId` | 队列内唯一、可反查剧集，包含 generation；不携带明文 URL、Cookie、Token |
| 已解析项 | 不可变 URL、headers 副本、MIME／路线判断、字幕信息、起播策略、有效期（仅可信字段）、原 PlaySpec 必需语义 |
| 过渡快照 | old/new mediaId、旧集 position／duration 快照、新集 position、reason、generation、事件序号 |
| 幂等键 | `(generation, episodeIdentity)` 防重复入队；`(generation, oldMediaId, newMediaId, eventSequence)` 防重复提交 |

**播放器队列索引只是瞬时位置，不是剧集编号。** 用 `getCurrentMediaItemIndex()` 与真实 `mediaId` 校验；清理旧项后索引可以归零，禁止 `currentIndex++` 推导业务剧集。

所有播放器读写及队列状态提交在 `player.getApplicationLooper()` 上串行执行。耗时解析、历史落盘和网络请求不阻塞该线程；跨线程只传不可变快照，不读取已经换集的 Activity 可变对象。

## 5. 下一集解析：独立结果、前台优先

1. 首集继续走现有 getPlayer／start／prepare 流程，成功建立会话后才初始化增强状态。
2. 当前首帧后，在准入和前台空闲条件允许时尽早解析一个相邻集；不强制等到 80%，避免很短的剧集准备过晚。
3. 复用现有 `SiteApi.playerContent(..., explicitPlayerType)` 语义，但**不得向 `SiteViewModel` 的前台 PLAYER LiveData 投递预取结果，也不得复用其取消槽**。
4. 后台结果先验证 generation、作品、源、线路、顺倒序及目标剧集，再生成不可变播放快照。预取完成不得选中下一集、更新标题、写当前播放历史或调用 start。
5. 同时最多一个下一集解析任务；取消／超时后旧结果只能丢弃，不能重新激活队列。下一集网络解析失败不消耗前台播放的重试预算。

独立结果通道不等于允许 Spider 并发重入。必须核对相应运行时的线程约束；复用受控执行器而不是每集建线程。手动取流优先，后台任务须可取消或在不阻塞前台的情况下让出资源。对会忽略中断、共享全局解析状态或需 WebView 嗅探的站点，首版不调度后台取流；已有可靠直链可以单独准入。不得为了预解析引入前台排队等待的回归。

签名 URL 不猜测失效时间，也不剥离 query。可信有效期不足以覆盖预计使用窗口时不入队；有效期未知仍可能在切集时失败，按第 9 节重新取流一次，不能宣传预解析后必然可播。

## 6. MediaSource、请求头与缓存隔离

本次发现的实质前置风险是：现有 `createMediaSource()` 修改共享 HTTP 工厂默认属性。在 A 正播放时为 B 改写这些属性，可能使 A 后续创建的请求继承 B 的配置；这属于由当前结构推导出的并发风险，尚不是已复现的串头事故。

首版使用 **item-scoped MediaSource**：基于现有 `MediaSourceFactory` 的构造链，为每个队列项持有独立、初始化后不再变更的 HTTP／上游工厂与 headers 副本，再通过 `player.addMediaSource(nextSource)` 追加。共享受管理的 Cache 和连接客户端，但不共享可变请求默认属性。

必须保留现有 DefaultDataSource／DefaultMediaSourceFactory、HLS／MP4 类型识别、UA 清理、EOF 恢复、优先级、提取器、轨道设置与缓存会话引用计数。不得创建额外 SimpleCache 指向同一目录，不能因新增工厂增加不配对的 acquire/release。

补充约束：

- A 的分片／Range 请求、B 的 playlist／分片请求分别使用各自快照；取消 B 不改变 A。
- 预加载与前台消费同一个队列项时使用相同缓存身份。涉及认证隔离的缓存命名空间必须覆盖站点和认证上下文，不能把同 URL 不同身份当成同一资源；不得删签名来追求命中率。
- HLS 子请求、重定向、CookieJar 和代理也要验证身份边界；headers 副本并不意味着共享 CookieJar 已完全隔离。无法保持这些约束的路线暂不准入。
- 下一集的资源判断、解码／DV 状态、字节位置统计不能提前覆盖当前集的运行上下文。实际切换时才提交新 PlaySpec／route／trace；依赖共享可变特殊媒体状态的路径先排除。

## 7. 预加载策略：不要把入队当作下载完成

区分四件事：URL 已解析、MediaSource 已构造、播放器已接受队列项、下一集数据已经可用。`addMediaSource()` 成功只证明追加操作成立，不能记录为 `preload_ready`。

### 7.1 方案选择

首选当前 AAR 已有的 playlist preload，不引入第二个播放器或 DefaultPreloadManager。内置能力可通过 `ExoPlayer.PreloadConfiguration` 设置目标时长；本地字节码确认支持，默认配置关闭此项，单位是**微秒**。这是配置示意，不是本轮已实施代码：

```java
// 仅在队列准入、安全调度与用户设置全部允许时配置。
player.setPreloadConfiguration(new ExoPlayer.PreloadConfiguration(5_000_000L));
// 非增强会话恢复原配置；首次启动仍沿用现有流程。
```

初始候选目标为下一集 5 秒，实验上限 10 秒，并受用户更严格设置限制；这些是待测参数，不是最佳实践结论。按时长限额不等于按字节限额，HLS 分片粒度、码率、allocator 和在途请求仍需预算控制。

### 7.2 与 PreCache 的所有权

- 当前集磁盘预缓存继续由现有 PreCache 负责；它不能直接被称为下一集预取器。
- 下一集额外内存预载由 playlist preload 负责；不再给同一下一集另开 PreCacheHelper／DefaultPreloadManager。
- 复用 `ExoPreloadTrafficCoordinator` 的会话统计，但补充明确的准入与让出策略：**前台当前集／seek 恢复 > 当前集缓存安全契约 > 下一集额外预载**。
- 首版不允许额外的下一集预载与活跃自定义磁盘预缓存无约束竞争；先等 PreCache 自然空闲／任务取消确认，再放行。不能仅调用 stop 后立刻认为旧网络任务消失。
- 不为提前下载下一集降低用户当前集缓冲水位、不删 E-SP3 的 seek 恢复与熔断保护。无法安全获得预载窗口时允许“已排队但未额外预载”，记录降级原因。
- 默认、增强、自动等所有可达 LoadControl 分支都要挂接相同准入；保留 AutoLoadControl 的内存暂停条件。依赖配置存在不等于整个 App 策略已经接通。

### 7.3 安全闸门与资源上限

进入 buffering、seek 恢复、后台／暂停策略限制、内存／存储／网络／电量限制、用户关闭预载、全局实验抑制或错误熔断时，停止提交额外预载并按现有生命周期处理在途任务。后台线程只读取线程安全的策略快照，不能读取 Activity。

当前集安全水位按**当前媒体项**计算，不能把下一集缓冲计入当前集保护量。队列稳定态至多当前集＋下一集；当前集结束后清理已消费项，再准备下下集。不预解析全剧、不同时下载多个后续集。

当前前台 MediaSource 的 CacheDataSource 已关闭磁盘写入；新增 playlist preload 不得偷偷开启它。磁盘容量、缓存写入、计量网络和用户暂停预载选择维持原契约。若用户明确关闭预载，首版整体不进入该增强路径，避免通过排队绕过选择。

## 8. 队列状态与自动切集事务

### 8.1 状态机

下表描述相对于当前集的“下一集槽”，额外保存当前播放身份；`QUEUED` 与 `PRELOADING` 不代表已经切集。

| 状态 | 触发／动作 | 后继 |
| --- | --- | --- |
| DISABLED | 不满足准入 | 原播放路径 |
| EMPTY | 当前集稳定、可准备相邻集 | RESOLVING |
| RESOLVING | 独立解析；结果通过 token 校验 | RESOLVED／EMPTY／DISABLED |
| RESOLVED | 不可变请求快照与隔离源完成 | 追加后 QUEUED |
| QUEUED | 等待播放器自然过渡；安全窗口内额外预载 | PRELOADING 或保持 QUEUED |
| PRELOADING | 有下一集身份的加载证据；受闸门控制 | QUEUED／TRANSITIONING |
| TRANSITIONING | 播放器当前 mediaId 已变为该项 | 一次性提交后 EMPTY |
| INVALIDATED | 手动操作、配置变化、退出或旧 token | 丢弃旧结果、取消旧后台任务 |
| FALLBACK | 已无法安全自然过渡 | 一次旧路径重播；本 generation 禁止再次自动尝试同项 |

所有状态变更幂等。收到空 mediaItem、初始化／清空列表事件时不得推进集数；同项 seek、repeat、playlist mutation、remove-old 引发的事件也不能当成“自动下一集”。

### 8.2 真实过渡提交

正常队列内部切换由媒体项事件驱动，不依赖每集都出现 `STATE_ENDED`：

1. `onPositionDiscontinuity(oldPosition, newPosition, reason)` 捕获旧集身份与结束位置快照；不能切换后读取 `getCurrentPosition()` 再写到旧集。
2. `onMediaItemTransition()`／同批次 `onEvents()` 对照播放器真实 mediaId、reason、generation、预期相邻项，形成一次提交；不得假定不同回调总以业务期望顺序到达。
3. 用旧快照提交上一集历史／远端进度，随后更新新集对应的选中状态、标题、当前历史对象、MediaSession／外部播放状态。
4. 引擎更新当前 PlaySpec、route、诊断身份和缓存绑定；取消旧 PreCache generation 后以新项重新建立当前集缓存会话，不调用播放器 start／prepare。
5. 切换字幕、弹幕和 TMDB 集信息；取消旧集异步任务，新回调均校验媒体身份。旧内容清除与新内容绑定按现有字幕／弹幕能力执行，不重建 PlayerView。
6. 提交完成后移除已消费队列项，再为下下集创建 EMPTY 槽。保留必要的旧历史不可变快照，不保留旧 MediaSource／Activity 引用。

保存历史不要求阻塞播放线程等待磁盘或网络完成，但写任务必须携带独立身份，并保持旧集／新集语义顺序。新媒体项的轨道、时长和首帧可能晚于 transition 到达，应按当前身份增量更新，不能拿上一集信息补成下一集的最终状态。

### 8.3 与 STATE_ENDED 及手动操作的关系

只有“当前会话有效、确有下一项且未落入失败状态”的自动边界由队列协调器消费。队列耗尽、未及时排入下一集或准入失效时，原结束处理仍可推进一次；不得全局屏蔽 STATE_ENDED，也不得仅凭 `nextReady=true` 永久等待。

手动选集、上下滑切集、换源、换线路、换清晰度、换内核、顺倒序变化、onNewIntent 和退出页：先使 generation 失效、清理未来项与后台请求，再走现有显式操作。首版**不把手动滑动伪装为自然过渡**。UI 短剧锁存保持原行为，新源的队列资格重新判断。

## 9. 错误与回退

| 失败位置 | 处理 |
| --- | --- |
| 解析失败／不支持／取消／签名预计过期 | 不影响当前播放；不追加；当前集结束时交给旧流程 |
| 下一集尚未成为当前项时的预载失败 | 能准确归属下一项时取消额外预载、必要时移除该项；不把当前集标为失败，不触发换内核／换源熔断 |
| 错误无法归属媒体项 | 不猜测是“无害预载错误”；走已有播放器恢复规则并禁用本次增强，保留诊断 |
| 已自动进入下一项但起播失败／401／403 | 按真实当前项保存业务身份；对这个目标集重新解析并走一次原 start 路径，不错误跳到下下集 |
| 已排队却未过渡 | 检查实际 timeline、播放状态和错误；仅在前台应继续播放且越过预先定义的等待门槛时一次回退，不在暂停、后台或反复 buffering 中循环 restart |
| 历史／字幕／弹幕新集任务失败 | 不重启正在正常播放的视频；隔离业务错误并提供原有重试／缺省展示 |

回退可以调用 stop／clear／prepare，但必须标为 `queue_fallback`，不统计为无缝成功。每个 generation／目标剧集最多一次队列到旧路径的接管；之后遵循既有错误处理，禁止死循环、双重推进或静默跳过失败集。

## 10. 方案比较与最佳实践审查

### 10.1 决策问题

在不迁移内核、不损失现有缓存／seek／请求安全契约的条件下，是否可用当前 Media3 的播放列表替代短剧自动切集的完整刷新？备选反假设是：仅复用上游预载或简单追加即可解决问题。源码显示还必须补解析隔离、请求头所有权与业务状态事务，因此不能只改一个播放器管理方法。

| 方案 | 正确性／兼容性 | 性能、维护与结论 |
| --- | --- | --- |
| 不改动 | 现有行为稳定，保留全部功能 | 切集仍 stop／clear／prepare；作为基线及回退 |
| 原样采用用户最初 ConcatenatingMediaSource 示例 | 忽略当前多格式源和业务状态；不选择新功能的过时入口 | 不采纳；已有 ConcatenatingMediaSource2 内部拼接功能保留 |
| 原样移入当前 FongMi 的 DefaultPreloadManager 消费路径 | 其 Session／PlaySpec／字幕架构与本地不同；消费仍 setMediaItem/Source + prepare | 有预热价值，但不满足成功边界无刷新，不能作为直接补丁 |
| 仅 addMediaItem，无预解析／请求隔离／状态事务 | 无法保证下一项可播，可能串请求配置或错写历史 | 不完整，不批准作为成品 |
| **WebHTV 窄适配：隔离源 + 动态队列 + 受控原生预载** | 保留现有源设置、多格式工厂、缓存保护及旧路径；补充明确所有权 | **推荐**；先验证队列正确性，再启用有界预载，不升级依赖 |
| 本地 HLS／TS／双播放器 | 改变时间轴、容器或 Surface／解码器所有权 | 超出需求，拒绝首版引入 |

推荐是“补全并适配”，不是上游整类替换。只排队但未获得预载窗口可以作为运行时降级；不得将阶段性 queue-only 验证称为完整预加载优化完成。

### 10.2 固定来源与逐项处置

本任务是 App 新需求设计，不是上游提交范围合并；没有新增 cherry-pick 范围。以下完整 revision 均有明确用途，不能由本表推导出依赖升级授权。

| 仓库／组件 | 完整 revision | 处置 |
| --- | --- | --- |
| 当前 WebHTV 工作树 | `ae64c42369a6b2ee660fee86cbe47c40382df667` | 设计与回归基线 |
| `third_party/media-lock.json` 声明的 Media3，仓库 `fish2018/webhtv`，分支 `media/release-1.11.0-alpha01-fongmi` | `e3e922d5c01bc0b564849940fe589daf37360d15` | 保留锁定，不升级；以本地 AAR／sources 进一步确认所需 API |
| nextlib，`anilbeesetti/nextlib` | `6ff6cf9d0820382b3c233d018c52e4163b09d345` | 仅记录现有依赖，排除修改 |
| nextlib 对应 FFmpeg，`FongMi/FFmpeg` | `177f090e0503b7e013922ca903bde14b1c375f18` | 排除修改，不触及 ABI／软解产物 |
| 对照项目 `FongMi/TV`，2026-09-08 读取的 `fongmi` 分支快照 | `4afc4473e22a7ed3d98ee12233e0c2a490061000` | 仅参考 ExoPlayerEngine／ExoPlayerSession 预载消费，不移植整个架构 |

本地坐标：`androidx.media3:media3-exoplayer:1.11.0-alpha01-fongmi`；不是将官方稳定版 `1.11.0` 当成本项目版本。

- 本地 AAR：`third_party/maven/androidx/media3/media3-exoplayer/1.11.0-alpha01-fongmi/media3-exoplayer-1.11.0-alpha01-fongmi.aar`；SHA-256 `cfea29681799509923174cac7ce31b7e944e542db9df58fd56b7a86499a5c07e`。
- 同目录 sources JAR：`media3-exoplayer-1.11.0-alpha01-fongmi-sources.jar`；SHA-256 `83f4f83b4f44e621d52002c161f63fbcb77be6856af4b1e4a4cb0982b04549e1`。
- `javap` 已确认 `addMediaSource`、`setPreloadConfiguration`、`PreloadConfiguration(long)`、`targetPreloadDurationUs`；sources 中 `ExoPlayer.java:192–210` 确认微秒单位和默认关闭。`LoadControl.java:373` 的接口默认实现不放行，不能忽略自定义实现；`DefaultLoadControl.java:832–839` 先检查前台加载状态。

### 10.3 证据登记

访问日期统一为 **2026-09-08**。A＝直接源码／测试／官方契约；B＝维护者解释或成熟项目；D＝未经本项目复现的现场线索。所有来源只支持其列出的结论，不证明 WebHTV 性能已改善。

| 证据类别／等级 | URL／固定路径与版本 | 支持的结论、适用性及决策影响 |
| --- | --- | --- |
| 本地实现／A | 第 2 节代码，WebHTV 基线 revision | 源设置已有、自动切集刷新、前台解析单槽及共享 headers；决定必须跨引擎／业务桥接窄适配 |
| 精确依赖源码／A | 上述 AAR／sources SHA；ExoPlayer、LoadControl、DefaultLoadControl | 所需 API 已打包，无需升级；原生预载不会自动理解 App PreCache 竞争 |
| 本地测试／A（仅阅读，未运行） | `app/src/test/java/com/fongmi/android/tv/player/exo/AutoLoadControlTest.java`、`ExoPreloadTrafficCoordinatorTest.java`、`PreCacheTest.java`、`MediaSourceFactoryTest.java` | 已有内存暂停、会话隔离及源工厂验证入口；新增用例应补而不替换这些保护 |
| 官方播放列表指南／A | `https://developer.android.com/media/media3/exoplayer/playlists` | 支持播放期间修改列表及 mediaId 映射；自然过渡可报告媒体项事件，决定不用 currentIndex++ |
| 官方预加载说明／A | `https://developer.android.com/media/media3/exoplayer/preloading-media/preloadmanager` | 简单顺序队列适合 playlist preload，复杂候选管理才考虑 DefaultPreloadManager；本次只需一个下一项 |
| 官方技术文章／B | `https://developer.android.com/blog/posts/elevating-media-playback-introducing-preloading-with-media3-part-1` | 内存预载与磁盘缓存不是同一功能，前台加载优先；5／10 秒并非本项目实测最优值 |
| 维护者讨论／B；提问者现场／D | `https://github.com/androidx/media/issues/2804`，读取正文及 2025-09-25／26 评论 | 通过首帧／buffering 时间验证收益，不应因配置调用成功就认定生效；讨论是人工切项案例，不能直接代替自然过渡验收 |
| 成熟相关项目／B | `https://github.com/FongMi/TV/blob/4afc4473e22a7ed3d98ee12233e0c2a490061000/app/src/main/java/com/fongmi/android/tv/player/exo/ExoPlayerEngine.java` 及同目录 `ExoPlayerSession.java` | `usePreloadedMediaSource()` 后仍调用 set／prepare；说明预热和队列自然过渡不同，本地不整类迁移 |
| 历史修复／A | `docs/E-SP3-exo-seek-preload-isolation.md`，Media3 修复 `c9d3bd912b90ec0ca440c28455f3e6d9bba019ea`、App 修复 `17f1a4cfe2547b8f3ddc61fab34212e77ae719ff` | 已有 seek 取消延迟、恢复水位、HLS 请求竞态证据；下一集预载不能绕过这些约束 |

已使用 GitHub `gh` 阅读固定快照和完整 issue 正文／评论；公开网页读取官方正文，不以搜索摘要作结论。API reference 页面抓取未成功，相关 API 可用性以本地字节码和 sources 为依据；未据此臆造最新版 API 行为。

论文／算法 benchmark 不适用：本任务不发明解码、预测或调度算法，当前决策取决于既有 API、App 生命周期和设备对照结果。相关技术文章和现场线索已纳入；缺少本项目可比较性能数据，明确留待第 12 节，不能标注“实测无缝”或“最佳性能”。

## 11. 实施范围与阶段（2026-09-08 已批准）

仅增加一条 Exo 短剧路径。用户以“本文件按计划实施”批准以下实施范围；已再次核对实际分支与脏文件，保留 `dev1`，不默认切换 `fongmi-sync` 或合并其他任务。

| 范围 | 最小职责 |
| --- | --- |
| `app/src/main/java/com/fongmi/android/tv/ui/player/ShortDramaQueueCoordinator.java`（拟新增） | 识别／准入、相邻集、解析结果隔离、状态机及业务提交协调 |
| `app/src/main/java/com/fongmi/android/tv/player/PlayerManager.java`、`player/engine/PlayerEngine.java`、`player/engine/ExoPlayerEngine.java` | 默认 unsupported 的最小队列契约、Exo 入队、媒体项身份与当前上下文切换 |
| `app/src/main/java/com/fongmi/android/tv/player/exo/MediaSourceFactory.java` | 每项请求配置隔离，保留现有工厂功能 |
| 同目录 `PreCache.java`、`AutoLoadControl.java`、`ExoUtil.java`、必要时 `AutoTargetLoadControl.java`／`ExoPreloadTrafficCoordinator.java` | 复用当前缓存策略、LoadControl 准入、真实切换重绑定与竞争诊断；不泛化重构 |
| `app/src/main/java/com/fongmi/android/tv/model/SiteViewModel.java`（仅确需时） | 复用解析能力但隔离结果／取消槽；不得更改前台结果契约 |
| `app/src/mobile/java/com/fongmi/android/tv/ui/activity/VideoActivity.java` 与 `app/src/leanback/java/com/fongmi/android/tv/ui/activity/VideoActivity.java` | 区分自然过渡与显式刷新；复用共享协调器，不改 PlayerView 布局 |
| 上述对应的 `app/src/test/` 测试及唯一任务文档／索引 | 定向回归与证据 |

若实际调用链需要扩展其他播放器页面、HTTP 层或设置模块，先解释必要性并征得新范围批准，不把它悄悄并入“只改管理类”。特别是 TMDB 内嵌播放入口，首版仅对能走上述两端 VideoActivity 的会话放量；其他入口保持旧行为。

阶段顺序：

1. **契约与请求隔离**：先补队列身份、取消、headers／缓存隔离的可失败测试，核对前台解析及 LoadControl 可达分支；不启用功能。
2. **队列正确性**：一个当前项＋一个下一项，真实过渡只提交一次，两端状态同步与一次回退；实验仍关闭，queue-only 仅用于归因验证。
3. **受控预加载**：接通用户设置、资源／取消闸门与原有 PreCache 保护；确认真实下一集加载证据及前台不受损。
4. **对照验收与放量**：双端编译、风险场景、同源 HLS／MP4 性能对照通过后才批准首版启用。一个逻辑单元优先同 guard／原子提交；不能以阶段 2 结束冒充全部完成。

实施耗时不在本文虚报人日；用户批准时按当时工作树、热缓存、设备和样片可用性重新给出当前 agent 的分阶段墙钟估算。设备等待单列，文档产出时间不等于功能交付时间。

## 12. 验证与验收标准

### 12.1 最便宜的确定性验证

首批验证状态机／事件顺序和源隔离，不先全 ABI／全播放器构建：

- 短剧规则：默认关键词、自定义替换、排除优先、综合源、清空回默认；任何 duration 不改变分类。
- 队列：同集重复回调、旧 generation、移除旧项后索引变化、repeat／初始化／空项、不同时序的 discontinuity／transition／events。
- 解析：预取不触发前台 observer、不取消手动取流；不可中断 Spider 不准入；用户连续选集后旧结果不复活。
- 请求：A／B 不同 Referer、Cookie、UA；A 播放时 B 建源／取消，A 后续请求仍正确；同 URL 不同认证不错误命中缓存；HLS 分片与重定向覆盖。
- 缓存与负载：旧 PreCache 任务退出前不放行新额外任务；seek／内存／后台／用户关闭时抑制；计数释放幂等、不同会话不互相借用状态。
- 业务：上一集结束位置不写到下一集；新集标题／字幕／弹幕／历史／外部播放状态只提交一次；预加载从不写“已观看”。

补充测试应包含共享协调器测试和 Media3 可控时间线／假数据源的引擎桥接测试。仅测字符串／状态纯函数不足以证明真实 Player 回调时序。对已有 `PreCacheTest`、`MediaSourceFactoryTest`、`AutoLoadControlTest`、`ExoPreloadTrafficCoordinatorTest` 做必要定向回归，测试名称以实际新增类为准。

代码通过后按修改范围编译 Mobile／Leanback Arm64 Java；本任务不修改 native，不要求重编所有 ABI。真实播放仍需两端代表性验证，手机通过不冒充电视通过。

### 12.2 设备场景与正确性红线

| 场景 | 验收要求 |
| --- | --- |
| 同源 HLS、同源 MP4，各连续多集 | 播放器／View／Surface 无 App 主动重建；成功自动边界无 stop／clear／set／prepare；集数正确 |
| 不同 CDN／headers、MP4→HLS、AVC→HEVC | 请求不串；允许 decoder 重配置；不宣称此组零黑帧 |
| 弱网、后台／前台、暂停、seek、临近结束手动滑动 | 前台优先；暂停不被后台回调强行恢复；旧队列不干扰手动操作 |
| 下一集超时、404、401／403、签名失效、无法归属的播放错误 | 当前播放不被预取错误误杀；目标集仅接管一次，不跳集、不死循环 |
| 末集、倒序、重复／随机、片头片尾／非零起播点 | 维持既有语义；未支持模式不准入，而不是悄悄关闭用户功能 |
| 普通长视频、音频、直播、MPV／IJK／System | 旧路径不启用队列副作用；挑选受共享接口影响的代表用例回归 |
| 远端历史同步、字幕／弹幕异步迟到 | 身份正确，旧任务不能覆盖新集，不出现预取即上报观看 |

功能红线：零串集、零串请求身份、零错误历史归属、零重复推进、零生命周期泄漏；任一失败不放量。

### 12.3 性能方法与候选目标

冻结基线／候选 App commit 和 APK SHA、设备／OS／内核／解码路径、样片、网络、缓存冷热、设置及温控。相同条件各至少 3 轮，每轮至少 30 个自然边界，记录全部数据及 p50／p95／离散程度；变异过大时不宣布改善。

主要指标：自然边界到下一集首帧的间隔、buffering 时长／次数、音频中断、掉帧与 A/V 同步、队列／预载命中率、失败回退率、当前集 startup／seek 延迟、PSS／Java heap、网络读量及放弃下一集的浪费量。

候选实验目标（测试前固定，非已有结果）：同源同编码受控样片自然边界首帧间隔 p95 ≤ 300 ms；若原基线明显高于 300 ms，目标至少降低 30%。基线已经较快时以不退化为主。不得通过降低画质、当前缓冲安全线或取消功能达标。

startup／seek、重缓冲和稳定播放质量不得发生可重复的实质退化；超过测量噪声的恶化必须分析，不能用连播收益抵消。首轮可把 `max(50 ms, 基线的 10%)` 作为 startup／seek 告警线而非允许回归额度。内存必须达到稳定平台；连续 100 次切集后不能随集数增长，队列稳定态不超过两项；额外下载只允许一个未来项并遵守既定预算。

`onMediaItemTransition()` 不是首帧。优先用带媒体身份的渲染／加载事件归因；若当前版本不能逐项提供可靠首帧事件，应标记指标不可用，并用帧时间戳／录屏及音频采样补证，不能把 transition 时间当作零延迟。`getTotalBufferedDuration()` 或设置了 5 秒预载目标也不能单独证明下一集已预载 5 秒。

### 12.4 日志与隐私

复用 PlaybackTrace／现有诊断，不逐帧打日志。记录 `queue_eligible`、`resolve_next`、`queue_append`、`queue_drop_stale`、`preload_allowed/suppressed`、`media_transition_commit`、`queue_fallback`、`queue_invalidate`。

字段限于 generation、脱敏剧集／mediaId、reason、阶段、耗时、字节／缓冲摘要、错误类别、是否自然过渡及计数。没有加载证据时不要发 `preload_started/ready` 成功事件；无法归属时标记 unknown。禁止明文记录 URL 签名、Cookie、Authorization 或 Referer 凭据。

## 13. 风险、兼容性、放量与回滚

- 正确性／生命周期：最高风险是旧回调污染、双重推进、旧历史写入新集、预缓存未退出与新任务竞争；由身份、单线程事务和确定性取消测试约束。
- 安全：请求头副本之外还须验证缓存、CookieJar、代理及日志隔离；来源未知时保守不准入。
- 性能／功耗：下一集预载可能增加内存、流量与电量消耗；必须保留前台优先和用户限制，以对照结果决定放量，不先承诺提升百分比。
- 兼容性／质量：首版范围之外不改变行为；同实例不代表同 decoder，不降低既有解码／渲染／字幕能力来换取“无感”。
- ABI／包体／许可／供应链：本设计不升级 Media3／nextlib／FFmpeg，不改 JNI、SO、AAR、lock 或 ABI；预计只有少量 App 字节码增长，实际 APK 差异实施后测量，不声称包体零变化。引用上游设计不等于复制代码，若后续移植代码须保留对应许可与来源。
- 维护：一个共享短剧协调器、现有引擎与工厂窄接口；不另建通用预载框架，不把架构较新的 FongMi Session 强行移入本地。

放量：开发／实验默认关闭 → 定向测试源启用 → 同源 HLS／MP4 两端验收 → 用户批准后启用首版范围。现有短剧源设置是分类入口，不新增另一份源名单；实验开关是发布／回退控制，不是内容识别。

回退：关闭实验策略并让当前会话安全失效，取消未来项及后台任务，当前集继续播放，到下一次显式／自然边界使用旧流程；不要为了关开关立即 stop 当前正常播放。代码回滚使用后续 E-SP8 实施原子提交的 `git revert`，同时回滚其桥接／策略／测试，不回滚其他任务和既有脏文件。不需要替换播放器依赖产物。

## 14. 实施前置条件与本轮验证记录

以下条件必须在批准实施后的首个单元中解决，不能默认为已通过：

1. 每项源工厂与所有相关子请求真正隔离，缓存身份和特殊媒体状态不会跨项污染。
2. 下一集解析结果与前台隔离，且对应 Spider／运行时不产生不可取消阻塞或并发重入；不能证明的站点不放量。
3. 所有实际可达 LoadControl 分支、PreCache 生命周期及用户／系统闸门有一致准入，额外预載不降低当前播放保护。
4. 两端真实 Player 回调顺序下，历史／字幕／弹幕／外部进度事务正确，并能一次回退。
5. 真实样片和设备对照达到第 12 节标准；没有设备数据时只能报告代码／测试状态，不能宣告播放优化完成。

本轮已做：只读源码及本地 AAR 字节码／sources 核对、固定上游参考快照、官方资料与维护者讨论阅读；未运行 Android 构建、单元测试或设备播放。文档归档采用一次组合检查：改动文件格式、相对路径／索引互链、来源 revision 格式、未授权状态声明、检查点脚本；具体通过证据写入 task guard 提交说明。

本文件是 E-SP8 唯一任务记录。后续批准、实现、测试、修复、完整 commit／tag、放量和回滚都追加于此，不另建同任务的 plan／implementation／fix 文档。本轮文档提交与 annotated recovery tag 由 `E-SP8-DESIGN` task guard 生成；实际完整 ID 以该提交元数据及交付回执为准，不在提交前虚填自身 hash。

## Recovery anchor（2026-09-09 10:08 Asia/Shanghai）

- 目标：按本文件已批准范围完成 E-SP8 Exo 短剧队列连播；当前仍未完成，实验保持默认关闭。
- lane/scope：`upstream` / `E-SP8`；仅修改本文件允许的 Exo、SiteViewModel、PlayerManager、两端 `VideoActivity`、队列协调器、测试及本任务索引。
- branch/HEAD：`dev1` / `655bf1a61e752dd5c6ccbbc3e92f92e2c6a35c02`；设计 recovery tag 已存在：`recovery/E-SP8-DESIGN/20260908211614-655bf1a61e75`。
- protected dirty paths：任务开始时为空；当前未提交任务改动均为 E-SP8 已声明路径，无预存脏文件混入。
- 已完成证据：MediaSource 前台按请求 headers 建立独立工厂；cache namespace 为 header 的 SHA-256；`PreCacheHelper` 通过 scoped `Cache` 使用同一 namespace；`SiteViewModel` 已有独立串行下一集解析 executor/future/callback，绝不写入前台 `player` LiveData；`ShortDramaQueueCoordinator` 已实现 generation、顺/倒序、当前/下一项有界队列、一次性 AUTO transition、准入拒绝和过期回调丢弃；`PlayerEngine`／`ExoPlayerEngine`／`PlayerManager` 已增加默认 unsupported 的只追加、未来项移除及自然过渡上下文提交契约；`ShortDramaQueueCoordinatorTest`（5 项）与 `MediaSourceFactoryTest`（5 项）已通过 Mobile Arm64 定向单测；`git diff --check`、guard `check`、Mobile Arm64 Java 编译通过。
- 未完成／风险：两端 `VideoActivity` 尚未接入协调器与独立解析；自然过渡后的历史、字幕、弹幕、外部播放状态事务尚未验证；受控 playlist preload 尚未接通；尚无 SiteViewModel 取消隔离测试、真实 Media3 fake timeline／bridge 测试、Leanback 编译或设备对照；尚未创建 E-SP8 实施 commit／最终 recovery tag。
- rollback anchor：`655bf1a61e752dd5c6ccbbc3e92f92e2c6a35c02`；保持不改依赖／native／lock。
- **唯一下一步：在 Mobile 与 Leanback `VideoActivity` 接入默认关闭的短剧 Exo 队列事务；先实现当前项首帧后的下一项独立解析、普通 HLS／MP4 入队、AUTO transition 身份校验与一次性业务提交，失败即回退旧路径。**

## Recovery anchor（2026-09-11 20:14 Asia/Shanghai）

- 目标：完成 E-SP8 当前实现的复评、修复、验证，并在合并 `origin/beta` 最新代码后继续复评；实验仍默认关闭。
- lane/scope：`upstream` / `E-SP8`；当前 guard 仍绑定 `dev1@655bf1a61e752dd5c6ccbbc3e92f92e2c6a35c02`，未提交改动仅在既定 E-SP8 scope 内。
- 远端基线核对：已 fetch `origin/beta`，当前头为 `be1b02e06b22a4fa2f08c791555536e3e6154c95`；尚未把该头写入本分支，避免在 E-SP8 guard 未关闭时污染其封闭 scope。
- 复评发现及修复：自然媒体项过渡时，原实现先由 `PlayerManager.commitPlaylistTransition()` 替换当前 `PlaySpec`，再发送上一集停止事件，可能使停止记录读取下一集地址/位置；两端现已在 commit 前发送停止事件，并移除 commit 后的重复发送。
- 已完成验证：`git diff --check` 通过；Mobile Arm64 定向 `ShortDramaQueueCoordinatorTest`、`MediaSourceFactoryTest`、`MediaSourceFactoryIsolationTest` 通过（2026-09-11 20:12，`BUILD SUCCESSFUL in 46s`）；Leanback Arm64 Java 编译通过（2026-09-11 20:14，`BUILD SUCCESSFUL in 40s`）。构建仅报告既有 CXX5202 32 位 native library warning。
- 尚未完成：E-SP8 实施 commit/tag 尚未生成；尚未在合并 beta 后复评 beta 新增提交与冲突组合结果；尚无真实设备连续切集／网络争用／字幕与弹幕时序证据。
- rollback anchor：`655bf1a61e752dd5c6ccbbc3e92f92e2c6a35c02`；已另存当前 E-SP8 工作树临时补丁于 `/tmp/webhtv-esp8-before-beta-20260911/`，不纳入仓库。
- **唯一下一步：用当前 guard finish 提交并标记已验证的 E-SP8 原子改动；随后以新的 beta-sync guard 合并 `origin/beta`，评审合并差异及已提交未推送提交。**

## Recovery anchor（2026-09-11 23:22 Asia/Shanghai）

- E-SP8 原子提交已完成：`2b22c5240d52a8c2054299326f44fee6743ab26f`，recovery tag 为 `recovery/E-SP8/20260911201514-2b22c5240d52`。
- 当前合并任务为 `beta-sync-review-dev1-20260911`（`standard`），在 `dev1@2b22c5240d52a8c2054299326f44fee6743ab26f` 上无冲突合入 `origin/beta@be1b02e06b22a4fa2f08c791555536e3e6154c95`；冲突组合保留 beta 的 EXO 上游恢复/速度选择/HLS 分类改动，并保留 E-SP8 的媒体 ID、独立取址、header-cache namespace 与队列事务。
- 合并后定向验证：Mobile/Leanback Arm64 Java 编译及播放器/EXO/UI-player Mobile 单测（1263 项）`BUILD SUCCESSFUL in 50s`；Mobile Arm64 Debug APK 组装 `BUILD SUCCESSFUL in 54s`；`git diff --cached --check` 与 task guard check 通过。
- 设备启动证据：V1923A（API 28）安装并启动 Mobile Debug APK 成功，首页与短剧内容卡片可见、无应用 `FATAL EXCEPTION`。详情页尝试随后被外部 `pid 5484` 执行 force-stop 中断；没有可重复的短剧站源/自然连续切集链路，因此不将该运行记录提升为播放优化或正式放量验收。
- 当前状态：**E-SP8 代码实现和合并后源码复评通过；实验默认策略及正式放量前的连续切集、网络争用、字幕/弹幕和 Leanback 实机验收仍保持未完成。**
- 回滚：代码层面可使用已有 E-SP8 recovery tag；当前 beta 合并提交完成后另以本 task 的 recovery tag 回滚整合层。
- **唯一下一步：完成 `beta-sync-review-dev1-20260911` 的 merge commit/tag，推送 `dev1` 并创建目标为 `beta` 的中文 PR。**

## Recovery anchor（2026-09-12 01:00 Asia/Shanghai）

- 现场根因：短剧队列资格错误使用 `isDomainEnabled(EXO)`，这会在稳定策略默认关闭内部实验时直接拒绝队列，因此用户无法看到下一集预解析、播放列表追加和受控预载。
- 修复：新增生产自动优化动作 `EXO_SHORT_DRAMA_QUEUE`，Mobile 与 Leanback 改为通过 `isAllowed(EXO_SHORT_DRAMA_QUEUE)` 准入；安全条件、短剧源识别、Exo、预载设置、协议及恢复位置等既有门槛保持不变。
- 非目标保持不变：不会把多个剧集文件合并成一个文件；增强路径仍使用两个独立 MediaItem 的有界播放列表。
- 验证结果：`testMobileArm64_v8aDebugUnitTest` 中的 `PlaybackExperimentPolicyTest` 与 `ShortDramaQueueCoordinatorTest` 通过，Mobile 与 Leanback Arm64_v8a Debug Java 编译通过；Gradle 报告 `BUILD SUCCESSFUL in 20s`，仅有既有 CXX5202 与弃用 API 警告。
- 唯一下一步：执行 task guard 检查并提交本次准入修复；真实设备连续切集、网络争用、字幕与弹幕时序仍须后续验收。

---

## 上游 Silent1566 最终同步记录（C129 原文并集，2026-12-01）

以下为 target 842beb951a4b4d0aeee1d24833eb34dff8971e7a 所带 E-SP8 历史/源端验证原文。上半篇保留 dev2 的既有设计与交付历史；本节不把上游设备结果当作本地 C129 验收。当前本地集成结果仅以 C129 唯一任务记录为准。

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

## 2026-11-29 普通 AES-128 HLS 无法入队

- 现场 5558 espseekproof：10:42、10:43 两次都有有效原始结果却 queue_projection_unavailable。10:50 只挂投影工作线程，实际没有 position／自定义 MIME，HTTP 200，3893 字节 #EXTM3U 有 ENDLIST、不是主清单、无交替轨道、含非 NONE KEY，投影返回 null。已解析媒体对象的 128 个样本分片均有整段 AES-128 key URI，零 DRM、全为 HTTP(S)；未输出 URI／密钥，诊断端口已清理。
- A，2026-11-29，[RFC 8216 §4.3.2.4 / §5](https://www.rfc-editor.org/rfc/rfc8216#section-4.3.2.4) 明确定义 AES-128 identity 整段、NONE、Key URI、IV、密钥格式—not SAMPLE-AES/DRM。[锁定 Media3 HlsPlaylistParser](https://github.com/fish2018/webhtv/blob/e3e922d5c01bc0b564849940fe589daf37360d15/libraries/exoplayer_hls/src/main/java/androidx/media3/exoplayer/hls/playlist/HlsPlaylistParser.java) 只将 identity + AES-128 映射为 fullSegmentEncryptionKeyUri，且现有普通 guarded Media3 路径已成功播放该线路；采用于既有标准，不更换库/ABI。不是新的协议设计；同 pin 真实 H264 测试样例 [sample_h264.ts](https://github.com/fish2018/webhtv/blob/e3e922d5c01bc0b564849940fe589daf37360d15/libraries/test_data/src/test/assets/media/ts/sample_h264.ts)，SHA256 BA13E872DC7B002CC609873F80F1E0617A80A0B0FEBF9EC172FE55DDFB1CE259、48880 bytes，仅测试 APK。单纯规则误拒不需要 benchmark 或他库加密架构；设备试播验证实际。
- 比较：不改会在已取址后仍停止/替换；完全把清单资格交给上游会提前读取尚未明确合格的非 VOD／DRM／主清单资源；选择利用现有 Media3 解密能力，只允许有限媒体清单的标准 AES-128 identity / NONE，密钥 URI 在预检使用原有安全目标函数；实际请求继续通过 MediaSourceFactory 同一 DataSpec/DNS/每跳重定向防护。保持 SAMPLE-AES／非 identity／不明密钥／DRM／主清单／直播回退。MPV 和所有业务时钟、15/12/32 s/有效期不改。
- 用户当前“请修复”针对上述黑屏及清单误拒；F:/wmp E-SP8-aes-hls，基线 015fb189b707d6440096ec00a3ab227ca136689c，保留 Silent1566 预存 app/.cxx/、dev2 和现有用户包。验收：可接受与拒绝策略正反用例，设备真实 AES 视频仍是同一播放器，密钥和分片在自然结束前被读到且仅一次站源解析；拒绝线路不绕过；回滚仅撤销此原子提交。

- **验收通过**：策略 JVM 4/4；Mobile/AndroidTest 和 Leanback Java 编译；5556 原数据未覆盖，独立 `espseekproof` 重定向安全回退 1/1、真实 AES H264 视频 1/1。11:16:40.422 `hls_admission=accepted`、41.019 `queued`；测试断言旧集仍在播时密钥和密文分片已实际 GET、Python 解析仅一次；11:17:06.220 同一 Exo AUTO 并移除旧项。首次两次加密测试问题分别是 Android InputStream API 及旧 MP4 断言地址，修测试后保留全部断言。

**Recovery anchor：** 旧 `KEY` 全拒已改为只接纳标准 AES-128 identity／NONE；有界和受保护请求不变，5556 通过。唯一下一步：原子提交和恢复点，在本地 Silent1566 合入。5558 原应用不覆盖；没有此 APK 在用户剧集上的间隔或黑帧测量。

## 2026-11-29 自然回退等待时保留末帧

- 5558 同步实拍 12:28:17.966 AUTO、18.151 首帧、无 BUFFERING 或全黑；另外两段全黑在旧集仍 READY，不能认定是队列清屏，禁止修改或跳过视频内容。已确认可优化的 App 行为：早前 11:39:56.278 ENDED → 11:40:05.479 setMediaItem → 06.004 首帧；两端 VideoActivity.onRefresh 先 stop/clear 再发起下一集取址。
- A，已有本地 PixelDiagnosticProbe.java:78 使用 Platform PixelCopy(SurfaceView)，API24 与原 Surface 受保护路径不改；[Android PixelCopy 官方接口](https://developer.android.com/reference/android/view/PixelCopy#request(android.view.SurfaceView,android.graphics.Bitmap,android.view.PixelCopy.OnPixelCopyFinishedListener,android.os.Handler)) 按 Handler 异步返回结果或失败。Media3 Player.Vod 默认不留旧画面；同一已完成解码可以读取 Surface 最后一帧、不能从 API 推断新内容首帧。仅 App 表现与生命周期补充，无需修改 native、算法、依赖或上游 commit；不扩展无关 prior art。
- 比较：不改等待全黑；全局 keepContentOnPlayerReset 或保留旧播放器能影响手动/错误甚至媒体键重播；选择只在自然 Exo 普通回退读取一张非黑 Surface 末帧、极短采集超时，保持真实进度提示、旧播放器照常 stop/clear。新实际首帧、错误、其它源/销毁均撤，有展示时限，不关闭 DRM 或取得媒体凭据，不触碰已确认的 AUTO。
- 用户明确要求继续优化；F:/wmp E-SP8-fallback-frame，原 Silent1566 bf0d6f3e935efc6b4fa66ddf8e97ac0ddad7e915，保留原 app/.cxx/、用户或旧分支数据。验收：同一受控慢取址/原画面大小前后截图；可见末帧、不阻止原回退、首帧后撤掉，成功原生轨道回归。仅回滚此项原子提交。

- **反证/未发布**：5556 同一套旧 APK 在真实全屏、下一集请求挂起 1.4 s 后仍保留末帧和等待动画，`F:/temp/esp8-fallback-fullscreen-before.png`，用例通过（`BASELINE_ALREADY_RETAINS_FRAME`）。小窗第一次取样区域不对，不作为改动证据。未安装/发布候选主包，撤销新增 PixelCopy/对应测试，保留用户已有未跟踪数据。不提交这种无收益的显示路径。

- **重定位可修问题**：5558《抚远不远》选集确认共 33 集，33 播毕时屏幕亮、VideoActivity 全屏前台，原生停止于 174120 ms，实拍全黑、没有可见操作；未证明集内两段源黑帧。采用既有 `showControl`，仅在真正 ENDED 且没有下一集的全屏非音频/PiP VOD 保留标题及控件，停止原控件隐藏定时器；其它自然切集、片源和像素完全不改。没有新 UI 或依赖，回滚只撤两端终局 hook。

- **最终验收**：5556 单集全屏自然结束，旧版精确红在“末集必须显示已有控件”，`F:/temp/esp8-last-episode-before.png` 无控件。修正后等两次绘制实际取得不同画面 `F:/temp/esp8-last-episode-after.png`，标题、返回、播放、进度和操作条可见，源没有被再次解析。Mobile 和 Leanback 编译成功；同一版本真实 AES 视频在 13:27:00.848 仍原生切集（通过）。测试图同一内容/尺寸/主题，未部署到 5558。

**Recovery anchor：** 原生切集视觉本轮未证实 App 黑帧，不加覆盖层；已验证的原子改动仅为末集既有控件保留和相应测试。唯一下一步：提交、恢复标签与 Silent1566 本地合入。

## 2026-11-29 跳转来源及持久换集证据

- 5558 13:37:02.631 仅一次 setMediaItem，03.429 首帧；13.724 请求 10076→2722168 ms，15.110 同集跳转首帧。13:38 第三集亦单次装载；两次实际 ENDED→IDLE，都走普通回退。持久版没有调度源，旧 E-SP8/E-SP14 短时日志已被 256 KiB logcat 滚动。
- A，当前 CustomSeekView 签入进度条，PlaybackService.wrap 是同一 MediaSession 正式分发；锁定 [Media3 Session 调用上下文](https://github.com/fish2018/webhtv/blob/e3e922d5c01bc0b564849940fe589daf37360d15/libraries/session/src/main/java/androidx/media3/session/MediaSession.java) getControllerForCurrentRequest（2026-11-29），没有请求上下文时必须标为未知；不按 SEEK 框架回调或时间猜发起者。复用本地 PlaybackAnalyticsListener 和 SpiderDebug（启用时持久化、脱敏、旧 logcat 不变）。只是完善诊断，无需改 seek 时序、预载资格、配置、网络或依赖。
- 采用在实际派发前打标、已验证原生提交后记录终局、去重状态记录上一步；不全帧采样、不记录标题、URI、控制器实际包名。相比无改动可追溯；相比全局原生调用栈 hook，对性能及兼容影响更小。F:/wmp 守护，原 Silent1566 7b95594af38970346cbc6ab25f248d0fc0b62bed；主 app/.cxx/、dev2 和 5558 现用包不动。验证真实进度条、MediaSession 同一请求，同实例接管、持久诊断。回滚只撤此诊断提交。

- **验收通过**：手机 APK 与电视变体 Java 编译；5556 同一真实进度条路径，旧包仅在缺失来源记录时红，修复后 1/1：持久日志分别记同一目标的 `time_bar` 启动和 `app_controller` 实际送到 MediaSession。另一真实 AES H264 用例 1/1：原始准备、实际入队及同一 Exo 接管均留下持久记录。未改变跳转/切集功能；未覆盖 5558。此前笼统的控件-队列捆绑用例在旧机启动/投影资格失败，分离两现有路径后验证留存事实。

**Recovery anchor：** 身份可确认的请求有标签，无法识别 source=observer_only；可见到实际原生接管或回退上一步（非猜原因）。唯一下一步：原子提交、标签和本地合入；不推送、不动 5558。

## 2026-11-29 已缓完的 Exo 片尾不误取消在途解析

- 5556 14:09:51.159 启动下一集，14:10:10.831 因前台缓冲中断，14:10:21.834 ENDED、22.207 BUFFERING、24.673 首帧。现场日志未证明当时片尾已全缓完；本阶段仅修复这个可验证的条件。
- A，现有 NextEpisodePreload.java:181/261 用于保留队列的“以同一个 READY 媒体项的有效时长和已缓冲终点证明 50ms 精度内到片尾”已在 WebHTV 使用；AndroidX Media3 Player 的 getBufferedPosition 是当前位置所在媒体项的已缓冲位置，不应替换成跨周期量。此处沿用同一行为定义，不换库、网络/探测协议、页面或 ABI，不需要另选上游。相比保持每次误取消、全局下调 12 秒、提前新开任务，选择只允许已真正启动的 Exo/Python 本轮请求及其原有完成路径在同一安全范围结束。
- 用户“开始吧”批准此明确修复；F:/wmp E-SP8-buffered-tail 基线 0070c1313b7ec5ce7ad796d085af2f8159eccbbd，主 app/.cxx/、dev2、5558 现用包不动。证据：普通/未知/不足片尾单测；5556 真 AES 测试将响应扣到当前剧集 <12 秒且已缓到尾，仍同一 Exo AUTO、一次解析；无结论不宣称复测用户长剧。只回滚这个原子提交。

- **验证通过**：尾部有效/未知/不足边界与既有解析恢复 JVM 6/6。手机、AndroidTest 及电视 Java 编译成功。5556 真 AES 视频 1/1：已发过 Python 请求后故意扣住响应到旧集仅余 4.5–10 秒、已缓到结尾；观察到 `continuing_buffered_tail`，旧集仍播时后继入队及请求密钥/分片，14:35:43.316 同实例 AUTO，站源解析一次。没有对此前用户长剧做满缓冲归因。

**Recovery anchor：** 已启动的同范围 Exo raw Job 可继续确认已缓完片尾；初始 12s、时间窗、25s 超时、换源/真正缓冲不足与无候选回退保持。唯一下一步：原子提交、恢复标签和本地合入；不覆盖 5558。

## 2026-11-29 单变体同源 HLS 主清单误拒

- 5556 14:45:58.265 已解析、59.192 投影失败、14:46:19.575 真缓冲到 24.547 首帧。后台原生内存观察已暂停的同个节目接班项：一个 STREAM-INF 变体，无交替轨道，实际子清单同 scheme/host/port、hasEndTag=true，时长 3179280000 us、非 DRM。现有投影在 STREAM-INF 就返回 UNSUPPORTED_LAYOUT。仅保留脱敏结构。
- A，[RFC 8216 §4.3.4.2](https://www.rfc-editor.org/rfc/rfc8216#section-4.3.4.2) 定义 STREAM-INF 后的 URL；当前锁定 [Media3 HlsPlaylistParser](https://github.com/fish2018/webhtv/blob/e3e922d5c01bc0b564849940fe589daf37360d15/libraries/exoplayer_hls/src/main/java/androidx/media3/exoplayer/hls/playlist/HlsPlaylistParser.java) 388–390、555/639 区分主清单及相对 URI（2026-11-29）。既有普通 guarded Media3 已实际播此类，使用现成标准，不增加 codec 或轨选择。
- 比较不改（仍普通起播）、完全交给上游（过宽）和窄方案：保留原播放 URL，只在识别一个无其他轨/会话密钥/变量的单一变体时增加同源子清单预检，原有时限/总字节预算不放宽；校验有限点播、密钥与重定向仍防守。不给多变体、跨源、嵌套、直播、DRM 放行。预检结果持久化，只记类型。
- 用户“请修复”对应实际验证入口，F:/wmp E-SP8-single-variant-hls 基线 16da901eb8cc93b61d4e4592ec00c752e0dc7bd4。保留 primary app/.cxx/、dev2、5556/5558 数据。验收：单清单与边界 JVM，5554 同实例 AUTO、旧集未结束前实际媒体请求，一次取址。回滚仅撤此原子改动。

- **验收通过**：判定 JVM 6/6；Mobile/AndroidTest 和电视端 Java 编译成功；5554 设备 2/2。跨端口重定向用例确认请求了同源子项、其它源收到 0 请求。真实加密 TS 单变体用例在旧集仍播时实际获取后继密钥和分片、站源取址一次、15:08:54.982 同一 Exo AUTO，原主清单 URL 没替换。诊断里有 `actor=hls_preview phase=single_variant_vod`。没有把该数据当作 5556 原线路的切集延时。

**Recovery anchor：** 同源单变体修复与边界均已验证；唯一下一步：原子提交、本地恢复标签和合入，不覆盖 5556/5558 或推送。

## 2026-11-29 type=4 只读取址接入

- 5554 15:32:54.830 resolving 到 15:33:23.714 fallback_no_result，非清单阶段。运行时同一个暂停活动及配置对象，site type=4、HTTP GET、无播放解析覆盖，15 个分集原值均非已直放 URL。原 SiteApi:473 显式拒绝 type>=3 的直链旧采样，Python 隔离也只接 type3/.py。因此不拿模糊的流量阶段当根因。仅观察类型，不记站源、URL、Cookie 或分集 ID。
- A，WebHTV SiteApi.java:77,221–231 与 catvod OkHttp.java:193：正常 EP 调用是 play/flag/extend，extend≤1000 为 GET，否则 POST。A，[RFC9110 §9.2.1](https://www.rfc-editor.org/rfc/rfc9110#section-9.2.1)（2026-11-29）GET 按语义只读；不是确认站点无任何日志，不预执行 POST、插件、全局解析或 Source。沿用原先请求编码/身份和既有 DataSpec/DNS 保护，预读专用有限 8s/64KiB 路线、最多同源跳转、可随原 Job 取消，普通路径不降级不等待。
- 不改（API4 慢取址保持旧回退）、直接在后台调用普通 playerContent（会碰共享 Source/POST，不采用）、窄方案（仅在已开继播预载的 Exo，安全 type4 GET 读出同一个已经直放的结果）。沿用同一个可验证快照与已有媒体准备，包括单变体清单；响应未到或无效立即走普通路径。不换依赖或 ABI。其他生态/论文不改变本地既存的私有 HTTP 接口约束。
- 用户“优化”，F:/wmp E-SP8-api4-readonly，基线 80a8a30e6273f8c987d510a9a3b22a8a865fd79c，原 app/.cxx/、dev2、三台设备现存用户包不覆盖。验收：type4 真实 opaque ID 单变体 AES，同一 Exo 仅一次取址/提前密钥和分片/native AUTO，及 GET 越界不访问反例。只撤此原子变更。

- 安全反例首次实机通过；正例 15:58:49.521 已就绪、50.472 入队、15:59:20.462 过期摘掉、20.891 旧集结束，证实快 GET 用通用 32s 窗口会撞 30s 新鲜度。仅 API4 启动窗限制到 25s（留给 GET 8s 和清单 3s），不延寿、不变 Python 策略。

- **验证通过**：Mobile/Leanback 编译；5558 独立 `esp4proof`，API4 越界（相同编码的一次 GET、跨源零访问、POST 零额外请求）1/1，真实 opaque ID 的单变体 AES H264 1/1：16:02:48.400 候选 ready、48.470 子清单通过，旧集仍播已取密钥和分片，16:03:12.892 同 Exo AUTO、12.925 提交，仅一次取址。通用 handoff 改动后同源 Python AES 回归 1/1。没有把该控制复现冒称为 5554 现用包复测。

**Recovery anchor：** 受限 type4 GET 和专用时窗均已验证；仅 Exo，普通路径/原有保护不变。唯一下一步：原子提交、本地标签及合入；保留所有旧用户包、数据和分支，未推送。

## 2026-11-29 S1：Exo 真实入队所有权不随 raw 取址过期

- 用户“开始吧”批准先做 S1；S2 按需刷新、双候选、API4 25s 启动窗均不改。现象同本文 102–104：加入原生队列的项在片尾前 0.43s 被 30s raw 淘汰。SiteApi.java:256–270/358、NextEpisodePreload.java:184–201、VodEpisodeQueue.java:52–71/207–238 及 SiteViewModel.java:171 证实前置取址、续留、AUTO 和 Source 交接错误共享一个寿命。准备结果无效时仍须正常回退；不让 raw 获得长期播放权。
- A，锁定 Media3 e3e922d5c01bc0b564849940fe589daf37360d15，1.11.0-alpha01-fongmi 源包 ExoPlayerImpl.java:807–829 和 HlsMediaSource.java:522–531：改变 URI 不能原位更新，需要新建媒体源移除旧项。无上游合并候选/ABI/依赖变更，不照搬播放器替换实现。A，[RFC 5861 §3](https://www.rfc-editor.org/rfc/rfc5861.html#section-3)；B，[Caffeine Refresh](https://github.com/ben-manes/caffeine/wiki/Refresh)（2026-11-29，SHA256 17551fdbca0050214df6994b2fd6ad382081315ac3918c857d5a4de269095cd1）：支持刷新与淘汰解耦，仅为机制参考，非源授权证明；当前设计不引库、不依据第三方论文推断私有源签名寿命。较完整分析：F:/temp/E-SP8-preload-lifecycle-design-20261129.md。
- 不改继续依赖 25s 会被倍速等打破；全局移除 TTL 让 raw 过期也能起播；直接替换会丢已有缓冲。选窄方案：保持入队前/普通起播的站点、新鲜度、路由检查；只在确实入队且同播放器/当前项/配置/目标/开关的 Exo 队列里解除 raw 年龄门槛，原有轨道、鉴权、重定向、前台/系统规则都保留。正式接管后由队列发出仅内部创建的已提交凭证，跟随现有 ViewModel 任务取消；MPV 继续年龄检查。
- F:/wmp，Silent1566 基线 a94785303a3e4538c1fd4cc95755e8ab8a9f8daa。限定八路径守护。主 app/.cxx/、dev2 和所有设备原用户包不动。验收：独立 esp4proof 上同一真实 API4 后续项跨 31s 旧版摘掉/新版仍 AUTO 且取址一次；已过期 raw 不能新入队、原有受限媒体失败回退；Mobile/Leanback 编译。回滚只撤 S1 原子提交。

- **红测确认**：5558 未更新的 esp4proof 实际入队并在旧集请求到后继 AES 密钥和分片，旧集继续播且已跨 31 秒时队列从 2 项掉到 1，精确失败 `raw result age alone must not evict`。保持该场景和断言不变。

- **验收通过**：Mobile APK、AndroidTest APK 与 Leanback Java 编译成功。5558 独立 esp4proof 红绿对照 3/3：16:32:55.703 候选就绪、56.623 同一 Exo 队列接受、16:33:38.989 AUTO，候选年龄 43.286s，接管完成并唯一一次取址；16:33:39.023 `source_committed`。31s 裸结果不能生成草稿，真实受限媒体失败仍只走原普通回退。本轮没有增加任何请求、未改变其它用户包。

**Recovery anchor：** S1 验收通过。唯一下一步：提交、本地恢复标签及合入。S2 未实施，不推送。

## 2026-11-29 片尾起播门槛结构性不可满足

- 5558 esp4proof 17:11：13.889 起持续 `waiting_foreground_buffer`，24.922 ENDED（pos 2911.99s）、25.021 `fallback_no_result`、29.264 才重新装载，ENDED 到首帧 5.45s。旧 safeBuffer 要求 totalBufferedDuration ≥ 12s，而进入最后 12s 后该条件在数学上不可能成立，即便整段已缓到片尾；仅“已启动任务”的 canFinishInBufferedTail 认这条，新任务永远起不来。
- A，本地 NextEpisodePreload.java:274 与 PlaylistDraft.foregroundAllowsQueue 已有 `NextEpisodeResolution.bufferedToEnd` 判据（本仓库既有），本次只把它补进起播门槛，MPV 分支保持原样；不放宽 15s 实际播放、32s 时间窗、流量/系统与轨道检查。B，Media3 Player.getBufferedPosition 语义见锁定 e3e922d5 源包，未改依赖。
- 诊断：`waiting_foreground_buffer` 与 `resolving_on_buffered_tail` 现在带上 bufferedMs/positionMs/durationMs/tail，供真实线路判定是否整段已缓。

- 实施：`safeBuffer` 在非 MPV 时改用极小的 `enoughRunway`（12s 余量 **或** 已缓到片尾，复用既有 `NextEpisodeResolution.bufferedToEnd`）；MPV 保持 isCurrentInputFullyBuffered 原逻辑，未新增跨模块公共 API。`waiting_foreground_buffer` 增加 bufferedMs/positionMs/durationMs/tail，起播时若余量 <12s 追加 `resolving_on_buffered_tail`。
- **已验证**：Mobile 与 Leanback `JavaWithJavac` BUILD SUCCESSFUL；`assembledMobileArm64_v8aDebugAndroidTest` 亦 BUILD SUCCESSFUL（含本次新增夹具）。`bufferedToEnd` 的 JVM 边界用例在此前任务已提交并通过，本次未修改该函数。
- **未验证**：设备端红绿。`assembleMobileArm64_v8aDebugAndroidTest` 用 9m48s 成功，但随后 `am instrument` 在 5558 挂起 11 分钟、应用进程消失、无 TestRunner/崩溃记录，只能终止；未再重复该昂贵且不稳定的步骤。真实线路是否整段已缓到尾，将由下一条 `waiting_foreground_buffer`/`resolving_on_buffered_tail` 的 tail 字段判定。

- **2026-11-29 20:47 真机实测（5558，含 tail 修复的新包）**：20:47:26.796 起解析；20:47:30.733 `bufferedMs=11722 tail=false` → `interrupted_by_foreground_buffer`；31.734 `bufferedMs=11359`；42.741 `waiting_system_or_traffic`；57.752 窗口关闭；57.791 ENDED、57.856 `fallback_no_result`；普通取址 4.15s 后 setMediaItem，20:48:06.082 READY。三段采样 1120/11359/11722 ms 说明该线路稳定态缓冲上限 ≈11–12s，**12s 门槛几乎永远不满足**，即使整段未缓完（tail=false）也不是判据本身的问题。
- 修正：`BUFFER_MS` 12s → **6s**（仍高于重缓冲水位；`interruptForBuffer` 在真正塌陷时仍取消）。`tail` 判据保留，用于整段已缓完的更晚窗口。

**Recovery anchor：** 余量阈值已按实测下调并双端编译通过。唯一下一步：提交、本地合入、构建并覆盖安装 5558 后由用户复测。

## 2026-11-29 独立解析阶段与代理准入诊断

- 用户“开始完善”批准上一轮日志诊断的最小后续。基线 fbccaa4e6b7fb848e8ab170ae9e0fc6922931b2d；F:/wmp 隔离分支 fix/exo-resolve-diagnostics-20261129，守护 E-SP8-resolver-diagnostics。保护主线 app/.cxx/、其它工作树与全部设备用户数据。
- 现场证据：5558 espseekproof 21:10:36.851 开始解析，21:11:01.945 无可用结果（25.094s）；另一路 external-loopback 在 21:16:24.637 ENDED 到 34.595 首帧 9.958s，全程未解析下一集。原始只读抓取 F:/temp/esp8-latest-20261129-2124，敏感数据不入库。
- 已有实现复核：VodResolveClient.java:40–56/80–105 把服务错误、断连、25s 终止都折叠为 null；VodResolveService.java:87–113 的 runtime/snapshot/init/playerContent 阶段没有传回主进程。NextEpisodePreload.java:106–120 将当前 URI 安全资格并入 withinWindow，代理被误报 outside_preload_window。
- 窄方案为诊断纠正，不修改播放准入：沿已有同 UID、同 lease Messenger 协议传有限阶段码与终局码，主进程去重并持久化；绝不记录脚本、URL、ext、异常消息或凭据。保留25s界限、立即取消、独立进程和前台资源隔离。将地址/DRM/直播资格与时间窗口分别诊断，但资格真值不变。现有 Android Messenger 消息/租约机制是本地标准，无新依赖/ABI/网络能力；无上游合并，不需要重做协议/性能研究。
- 比较：不改继续误诊；延长超时/降低水位不针对证据；直接允许代理会接管已关闭或共享资源。选阶段可观察性及取消/终局一致性，先用真实进程夹具区分初始化失败、取址超时、成功和取消，再据实测决定是否存在同范围可修缺陷。代理所有权由只读审查确认，不绕过安全检查。
- 验收：旧包准确红在缺失阶段/错误分类；新包用真实独立Python进程成功/脚本错误/25s取址超时和取消分类，敏感异常文字不泄漏；local current route 不再误报时间窗且仍不发请求；Mobile/Leanback编译、已有隔离及安全回退验证。临时独立测试包只装空闲5560，不覆盖5558。回滚本原子提交。

**Recovery anchor：** 已完成只读定位和方案；生产代码未改。唯一下一步：补设备红测并采集旧包失败证据，再实现有限阶段诊断。

- 22:00 旧主包 + 新测试包在5560准确红2/2：初始化异常只得到null、没有终局分类；当前loopback路径没有独立拒绝原因。包为com.fongmi.android.tv.espseekproof，与5560原com.silent.android.webhtv隔离。构建先因缺Python PATH失败（恢复现有G:/Python310，不改依赖），再修测试缺assertFalse导入；没有弱化断言。
- 只读代理审查：真实wrapper先探测同设备外部VideoStreamProxy，再POST /player重写下一集；并非私有VodResolveBridge。现有bridge在返回前stop，不能拿它作为媒体租约。NEXT解析也可能修改共享外部helper，故本单元保留current-route限制。源码结论与实际对照见F:/temp/esp8-latest-20261129-2124/review.md；不声称解决外部代理预载。
- 已实现有限进度码runtime/snapshot/initializing/player、同UID/lease校验与单次终局，主进程记录bind_failed/send_failed/worker_error/timeout/cancelled等固定原因；不透传异常消息。独立时间窗口和currentRouteAllowed，准入真值保持不变。

**Recovery anchor：** 5560红测证据已保存；生产诊断补丁尚未编译/绿测，未提交。唯一下一步：Mobile/AndroidTest+Leanback定向编译，再跑真实隔离进程成功/错误/超时/取消与原有隔离回归。

- **最终验收通过（5560）**：Mobile APK/AndroidTest + Leanback Java编译成功（esp8-resolver-final-build.log）；真实独立Python进程与路由7/7（esp8-resolver-final-device.log），覆盖成功、初始化错误、真实25s超时、截止后回包、单次取消终局、前台缓存/代理隔离以及20s资格期内本地路由仍不解析。原有真实AES下一集提前密钥/分片GET、同一Exo AUTO且只解析一次回归1/1（esp8-resolver-native-regression.log）。所有证据位于F:/temp。
- 审查发现并已修：等待超时与回包竞争可能把过期结果接用。用真实worker与控制截止时间先复现红（esp8-resolver-race-red-device.log），随后接收端校验截止时间并保留await失败即null，绿测通过。其余未发现阻断缺陷。代理并发资源所有权未证实，已路由为本单元明确保留安全拒绝；不得宣称代理预载已修好。
- 产物：F:/wmp/app/build/outputs/apk/mobileArm64_v8a/debug/app-mobile-arm64_v8a-debug.apk，com.fongmi.android.tv.espseekproof，SHA256 bd16ee918b33a4daeb99300764403b712d8df82033eb3e085dc2005d1e654eb1。仅5560独立测试包更新；5558及其它用户包/设置/数据未改。运行时没有加入定时重试，没有增加媒体请求或延长25s/放宽6s门槛。

**Recovery anchor：** 本诊断单元通过8项设备验证、双端编译和独立审查；所有代码属于当前守护六文件，native生成目录已移回任务状态区。唯一下一步：守护原子提交/恢复标签并本地合入Silent1566，不推送。实际5558解析超时的具体阶段仍待含新诊断的现场复测；external-loopback预载仍不支持，不能将本次验收等同用户线路预载成功。


## 2026-11-29 无后缀远程MP4准入

- 用户“请完善”授权针对5560实际线路兼容修复。基线735e6b2d32f04285aae9bc85872e6cdae95b668b，F:/wmp守护E-SP8-extensionless-mp4，四文件闭合范围；主线app/.cxx/及%SystemDrive%/、5558/5560用户数据不动。
- A，22:27–22:30现场unsupported_current_route、无解析/入队、普通取址1390ms、结束至首帧4529ms；只读JDI读取现有PlaySpec字段证实HTTPS、非loopback、非拼接、path无后缀、query有单个pipe。未读取/输出凭据，调试端口已删除；普通302后206 video/mp4，实际解码正常。SiteApi.java:480–485、NextEpisodePreload.java:106–108的后缀判据就是拒绝点。PlaybackRoute URI.create对pipe严格仅导致旁路诊断OTHER，不改其独立策略。
- A，锁定Media3 e3e922d5c01bc0b564849940fe589daf37360d15，extractor/mp4/Sniffer.java（2026-11-29读取原文）：sniffUnfragmented返回null表示匹配，默认4KiB可因moov/uuid扩展，因此必须先以本地有界前缀供给，不能让sniffer直接无界读网络。A，https://developer.android.com/media/media3/exoplayer/progressive.md.txt 同日完整读取：MP4渐进流由URI构建MediaItem，不以文件后缀为必要播放条件。A，OkHttp HttpUrl parent-3.14.9文档/源码指出URI拒绝pipe但HttpUrl容错编码，不能把OTHER当传输安全依据。初次HTML抓取不完整，已改官方md和固定源码读取。
- 方案比较：不改继续拒绝可播MP4；完全移除后缀要求会让HTML/HLS/任意内容作为候选；上游自动嗅探是播放能力而非提前安全准入，不能直接取代本地政策。采用Exo独立opt-in、只放宽无后缀远程HTTP形状；NEXT必须一次3s/64KiB Range前缀、206范围/长度/编码/MIME检查和上游非分片MP4嗅探通过，才由内部PreparedVodPlayer标注已验证资格。能力随scope/TTL，不能从raw MIME伪造；普通raw fallback仍严格，native已提交接管复用，禁止重复探测。
- 保留MPV旧入口、HLS VOD准入、当前6s/15s/32s及API4窗口、原有DNS/每跳地址/凭据隔离。安全跨源媒体302沿既有followPreparedRedirects去敏感头允许；本地/受限目标仍拒绝，不能声称所有跨源都禁止。无依赖/native/ABI变化。已有成熟Media3 sniff/OkHttp实现为标准，无另建解析器；性能限额由确定性测试验证，非新的算法，不需要论文或全ABI评估。
- 验收：旧版对无后缀MP4准入失败；新版本合格范围/媒体只探测一次，错误MIME/HTML/片段MP4/错误范围/过期/本地跳转不接用，取消立即关闭；普通回退和MPV行为不变，双端编译。真实线路间隔需用户启动新版反馈，不覆盖或启动其现用包。回滚本原子提交。

**Recovery anchor：** 准入根因已证实，独立只读审查同意窄方案。唯一下一步：补无后缀候选边界红测，再实现有界探测与Exo入口接线。

- 验证路径调整：遵守用户构建/启动分工，不安装或启动设备包。守护增加同范围宿主测试 app/src/testLeanback/java/com/fongmi/android/tv/api/ExtensionlessMp4PreloadTest.java；Robolectric真实OkHttp/Media3 sniff/Prepared投影正反验证，设备自动切集夹具仅编译，实际播放效果由用户启动反馈。

- 23:37 恢复验证：F:/temp/esp8-extensionless-red.log 与宿主 XML 表明旧版 1 项按预期红在 `verified extensionless MP4 must survive resolution`；未重跑。额外发现 `VodEpisodeQueue` 的协调器只接收严格 URI 描述，故守护增加该文件一处交接：仅对已验证候选传规范化的描述，实际播放器继续使用原始带签名的结果。
- 审查找到并修复两个阻断项：前缀请求沿用播放器请求拦截器，但保留独立连接池和默认 TLS 验证；在发送前拒绝覆盖 `Range`/`Accept-Encoding` 或跨源重新引入凭据的请求。注册探测时重新核验系统和会话资格，取消后不执行请求。保留既有逐跳、DNS 与普通回退规则；3 秒为 HTTP Call 超时，不是独立 DNS 查询的硬截止。
- 红绿验证：旧候选的播放器请求规则、强制范围和解析期间切到计费网络三个新用例均按预期失败（`F:/temp/esp8-extensionless-review-red.log`）；修复后 `ExtensionlessMp4PreloadTest` 9/9 + `ShortDramaQueueCoordinatorTest` 5/5，Mobile ARM64 应用与测试 APK 同次构建成功（`F:/temp/esp8-extensionless-review-final.log`）。设备夹具已编译，未安装或运行。
- 最终 APK：`F:/wmp/app/build/outputs/apk/mobileArm64_v8a/debug/app-mobile-arm64_v8a-debug.apk`，独立包名 `com.fongmi.android.tv.espseekproof`，SHA-256 `bbcfbc1d64b27d74724b125cb27bd3b5e24b72355e506bed3f88722a5283f3e4`。

**Recovery anchor：** 原守护六文件验收通过；提交/注释标签以 `task_guard.sh finish` 记录为准，回滚仅撤本原子提交。保留 F:/wmp 工作树及 APK，不改 `Silent1566`、设备或远端。闭合后下一步：由用户启动复测 5560 同一线路，核对自然换集是否出现 `queued → native_transition` 与出首帧时间；外部本地代理仍不支持。

## 2026-11-30 按实际媒体扩大下一集预载

- 用户要求取消无效格式限制，尽可能覆盖可播场景。当前目标为 Exo，区分提前取址、读取下一集媒体和原生接管。基线 1688948d1087468d14919aaad0f13f8b00347740，F:/wmp、守护 E-SP8-multiformat-vod-preload。只改 SiteApi、新一集预载和队列投影、其状态机/测试及本文；保护主线已有脏路径和设备，依赖/MPV/普通播放不改。
- A，2026-11-30：锁定 Media3 e3e922d5c01bc0b564849940fe589daf37360d15，[DefaultExtractorsFactory](https://github.com/fish2018/webhtv/blob/e3e922d5c01bc0b564849940fe589daf37360d15/libraries/extractor/src/main/java/androidx/media3/extractor/DefaultExtractorsFactory.java) 与 [BundledExtractorsAdapter](https://github.com/fish2018/webhtv/blob/e3e922d5c01bc0b564849940fe589daf37360d15/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/source/BundledExtractorsAdapter.java) 会对多候选嗅探；[DefaultMediaSourceFactory](https://github.com/fish2018/webhtv/blob/e3e922d5c01bc0b564849940fe589daf37360d15/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/source/DefaultMediaSourceFactory.java) 和同 pin Util.inferContentTypeForUriAndMimeType 在读数据前把 HLS/DASH/SS 分流。[官方文档](https://developer.android.com/media/media3/exoplayer/media-items#non-standard-file-extensions-for-adaptive-media) 确认无后缀自适应 URI 应显式设类型。播放器目标缓冲时长不是流量配额，不以入队代替媒体读取验证。此为 App 复用已锁定方法，无新依赖、框架/ABI 或算法，不采用不匹配版本的实现或性能结论。
- 不改仍依赖 MP4、后缀和精确 Content-Type；完全取消检查、直接复用上游 playlist 会误把 HLS 当渐进，或把直播/未知响应提前入队；选保留常规成功直通、对其他直连用可取消限量预览，复用 Media3 extractors 确认渐进容器。HTTP 200 可在预算内预览，206 校验零起点/范围；错误响应头不能代替实际内容，也不是唯一拒绝理由。识别到 HLS 时显式设类型，并用现有有限点播/实际传输检查，不能判定时不原生入队。结果仍绑定同站源、会话、地址、请求头和 TTL；失败正常回退，保留前台优先与逐跳保护。
- 先验收直连：普通和切换签名参数的 MP4、分片 MP4、MPEG-TS 等渐进容器、无/误后缀 HLS、服务器忽略 Range 正反、live/HTML/错误范围、取消/计费网络与原队列回归。宿主夹具验证实际探测器与 HTTP 路径；设备夹具要能区分前缀读、真实下一集媒体提前读、原生接管，设备由用户启动复测。回滚独立提交，不影响上轮恢复点。DASH/SS 多资源、外部共享代理、DRM、需额外解析和交替轨道须按资源所有权和缓存接用另验收，不以拒绝或仅解析声称已预载。

- 独立审查确认：常规后缀也可能与媒体内容冲突；206 未知总长合法，而 chunked 响应实际长度仍须吻合。4 项审查用例红转绿（F:/temp/esp8-multiformat-review-red.log）。新增 HLS 会扩大分片/密钥独立请求的凭据与 DNS 保护缺口，已撤回新增 HLS 入队，只留原有 HLS VOD 准入；无/误后缀 HLS 的接入应跟完成逐请求隔离的传输一起交付。已确认图片、无受支持视频轨道、直播及不适配轨道不会走原生接管（VodEpisodeQueue.advance/hasSupportedSuccessorVideo）。
- 最终验收：最初三项误拒红测（F:/temp/esp8-multiformat-red.log），最终 Leanback 宿主 33/33（准入 16、HLS 6、解析会话 6、队列 5），Mobile ARM64 应用与测试 APK 同次成功（F:/temp/esp8-multiformat-review-final.log）。真实 H.264 TS 用例覆盖误后缀及前集结束前的实际媒体请求，已编译、未装包/运行。合法无 Range 200、未知总长 206、误后缀渐进媒体按内容识别；无后缀 HLS 与 .mp4 伪后缀 HLS 未进入新传输，原 .m3u8 正常 VOD 保留。
- APK：F:/wmp/app/build/outputs/apk/mobileArm64_v8a/debug/app-mobile-arm64_v8a-debug.apk，独立测试包 com.fongmi.android.tv.espseekproof，SHA-256 c9ff4ecb503cc60756f30db4d7b1370782a2e7588035618973f28f32c340dbd6。上一版 APK 保存在守护忽略产物区。

**Recovery anchor：** 本原子阶段仅扩大安全直连渐进媒体，八文件验收通过，提交和注释标签以 task_guard.sh finish 记录为准。现有 HLS/MPV、主线、设备及远端不动。闭合后唯一下一步：在独立原子阶段收紧已准备 HLS 的实际子请求凭据和 DNS 边界，再接入无/误后缀 HLS；后续扩多变体、其他自适应和有状态源。设备真实切集由用户启动实测。


## 2026-11-30 HLS 下一集复用普通播放解析与传输

- 用户要求在当前集可播放的前提下尽量减少预载特有限制。现场 F:/temp/esp8-5560-20261130-0055/events.txt：00:49 HLS 被 URL 形状门槛拒；00:52 正常清单预览 3 秒失败，随后有界前缀很快读到 HLS；只复用取址。另一次无可用解析结果，不能归因 HLS。本阶段修前两条；从 29d9c591630c15d52302f845a9604c53622d7438 开守护 E-SP8-hls-preload-parity，主线脏路径与 5560 现用包不动。
- A，2026-11-30：[锁定 DefaultHlsPlaylistParserFactory](https://github.com/fish2018/webhtv/blob/e3e922d5c01bc0b564849940fe589daf37360d15/libraries/exoplayer_hls/src/main/java/androidx/media3/exoplayer/hls/playlist/DefaultHlsPlaylistParserFactory.java) 与 [DefaultHlsPlaylistTracker](https://github.com/fish2018/webhtv/blob/e3e922d5c01bc0b564849940fe589daf37360d15/libraries/exoplayer_hls/src/main/java/androidx/media3/exoplayer/hls/playlist/DefaultHlsPlaylistTracker.java#L410-L448) 用同一解析器区分多变体和媒体清单，实际从主播放组开始而非遍历所有码率；[RFC 8216 §4.3.3.4](https://www.rfc-editor.org/rfc/rfc8216#section-4.3.3.4) 以 ENDLIST 表示不再添加分片，并不要求 URL 后缀。现有 NextEpisodeCache 已用同 pin 解析器及 2 MiB 预算；不另建格式清单/协议或变更依赖、ABI。协议判据和行为由一手代码/标准与现有夹具足够核对，不依赖二手基准或他家未锁版本。
- 比较：不改保留两条确定误拒；完全交给原生入队会在未区分直播、后台目标/凭据前开始准备，且未来项错误可能使当前集 onRefresh；选复用 Media3 解析与普通 HLS 媒体源，完整首读用于资格判断，不重复独立 3 秒确认；必要时读清单，主清单只核验首个声明的媒体流，实际多码率选择由 Media3。解析后仍区分有限点播、DRM 及资源目标；当前优先、取消与一次回退保留。传输中源站剧集凭据不转交其他源，但准许公共 CDN 和目标自身的已配置请求规则；DNS 和直接 IP 同样拒绝环回/未指定/链路本地。仅影响 prepared，普通播放、MPV 和共享代理会话策略不改变。
- 验收：过去被当成普通播放回退的无/误后缀和正常后缀 HLS 使用同一个首次完整清单达成候选；主清单多码率只探初始流并隔离跨源凭据；直播、不合格资源、取消及原渐进/MPV 路径回归。设备夹具须证明当前集结束前真正 GET 密钥和分片，真实 5560 由用户启动复测。回滚此阶段原子提交。

- 红绿证据：旧版无/误后缀及多码率 2 项准确失败（F:/temp/esp8-hls-parity-red.log）；审查普通 Media3 的清单头后，另补宽松空白+AES-128 正常播放同等准入红测（F:/temp/esp8-hls-parity-whitespace-red.log）。新版宿主 32/32：通用/HLS 与保护 21、解析会话 6、队列 5；应用及 AndroidTest ARM64 APK 成功（F:/temp/esp8-hls-parity-final.log）。设备用例包含无后缀有签名的双变体清单、旧集结束前实际读取分片/密钥、同一 Exo 原生切集；只编译，未操作 5560。
- 候选 APK：F:/wmp/app/build/outputs/apk/mobileArm64_v8a/debug/app-mobile-arm64_v8a-debug.apk，包名 com.fongmi.android.tv.espseekproof，SHA-256 34f43df1947e6df6e01f94eb8092520ddd79fbb53b67b5e6b88c4063e23ca44b。上一版 APK 已归档到原守护忽略区。

- 独立审查的两项阻断均通过红绿验证：候选请求的 auth 按 scheme/host/port 复制为私有状态，不写前台；站源头只保留源内，跨源仅带通用媒体头，目的端显式配置通过单独拦截器快照处理；预载源自身的 401/403 绑定 mediaId 并触发一次普通回退。未入队的预解析复用不再标记预载传输。另拒绝只有 preload hint 的空表。现有 MPV 拦截器入口仍使用原重定向语义。
- 新守护 E-SP8-hls-preload-isolated 领用本任务原七文件草稿，加两处 catvod 拦截器。五项审查红测 F:/temp/esp8-hls-isolation-red-direct.log；用 --no-build-cache 避开共享 Gradle 缓存竞争后，绿测 36/36 和 Mobile ARM64 应用/设备夹具构建成功（F:/temp/esp8-hls-isolation-final.log）。最终候选 APK SHA-256 f148ce8b50c8c9b26d4c0540b0c7b737a268c1659e27f4de59716dbbe2743ecb。
- 用户设置本轮无人值守实播目标，已通过只读历史确认 5560 的隔离包 com.fongmi.android.tv.espseekproof 最近两条为《藏海传》《沉靡》。只允许同包保留数据更新；旧包 c9ff4ecb… 在前一守护忽略产物区，主线和正式包不动。

- **5560 两条实际线路验收通过。** 只对隔离包使用保留数据的升级，设备 APK 摘要核实为最终候选。通过原最近观看线路、定位在片尾前、让当前集自然播完，未手点下一集。《藏海传》热播[采] 线路2(lz) 第 4→5 集：HLS 首读和单变体通过，01:53:29.172 入队、01:53:50.301 原生接管；《沉靡》木偶[盘] E03→E04：渐进前缀通过，02:01:01.093 入队、02:02:22.165 原生接管。媒体会话和历史记录分别确认目标集，退出回到最近观看。脱敏证据 F:/temp/esp8-5560-night-replay/review.md。读字节事件不能可靠按未来集归因，不据此报预读字节或全线路覆盖。正式包未动。

**Recovery anchor：** 用户指定两条实际验收已通过，源的局部回滚以本原子提交/本地恢复标签为准。守护闭合以 task_guard.sh finish 结果为准。正式包、主线和远端未改。
