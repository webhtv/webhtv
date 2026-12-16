# C-TV-ARTWORK — 播放临时封面与历史海报分离

## 授权、范围与基线
- 用户在 2026-12-05 明确回复“开始吧”，批准本子项；不包含既有 Headers/data URI/BitmapLoader 候选。
- lane: upstream；基线 Silent1566@9893f3c31db67ee7257eb6881bb8aef29ac09b6a；专题 upstream/artwork-history-20261205，复用现有隔离工作树 dottyback；初始工作树干净。
- 唯一采用来源：FongMi/TV e3fd411e3cb33f4ffb79a6d5107921ff92d0c28b（Separate playback artwork from history posters），处置：窄适配；观察头 e296b5905ddb2ba34914f55c205b8cfb92279bc6。无其他源提交授权。
- 完成标准：详情海报 A 持久保留；当前播放图 B 用于界面/媒体元数据；下一集无图回退 A，不串图；队列/Push 优先级、请求和图片回调身份保护、详情回填/ID 保护均不回归。
- 不改数据库/历史键/服务生命周期/图片加载器/布局/native/依赖；不推送。原子专题提交及 annotated recovery tag 后，本地 no-ff 合并回 Silent1566 并立刻打合并恢复标签。
- 集成验收发现既有弹幕测试竞态；用户通过 scope question 明确选“修正测试后再合并”。仅新增允许 app/src/testLeanback/java/com/fongmi/android/tv/ui/activity/VideoDanmakuOwnershipTest.java，不改弹幕生产逻辑；现有 guard 原基线/保护保持不变，仅添加批准的 scope 条目。该 L1 单文件补项由 Lead 直接执行，原审查者只作最终复核。
- 预计开始 19:09 CST (UTC+8)，证据 5–7 分、实现 10–15 分、验收闭环 8–12 分；初始目标 19:40。发现证据不足时只解决具体阻塞，不降低验收。

## 现有调用链与问题
- 两端 accepted setPlayer(Result, boolean) 在原有 lifecycle/service/prepared-owner 门禁之后调用 setArtwork(result.getArtwork())。
- TV VideoActivity.java:3838 / Mobile:4644 的 setArtwork(String) 将任何图写入 mHistory.vodPic；getEpisodeArtwork（TV:4583/Mobile:5402）优先队列图，否则读取该历史字段。故只删历史写入会让通知丢失当前播放图。
- 稳定海报入口：setDetail/checkHistory/checkId/updateVod；详情图片仍须明确更新历史及收藏，部分回填仍忽略 vod_id；临时结果图不得写历史/收藏/Intent。
- 既有 queue key、Push 显式图、loadArtwork 的迟到回调门禁、控制器请求实例/owner 门禁保留。所有代码在 main + 两 product flavor 的真实 Java 编译路径。

## 最佳实践研究与选择（2026-12-05 CST）
证据等级 A=精确源码/测试/官方契约，B=可归属维护者诊断，C=未经本地复现的实战报告。

| 来源、版本/URL | 等级与支持结论 | WebHTV 适用性与限制 |
|---|---|---|
| [FongMi 精确提交](https://github.com/FongMi/TV/commit/e3fd411e3cb33f4ffb79a6d5107921ff92d0c28b)，读取本地冻结 bare repo | A：HistoryPolicy 写详情海报；PlaybackMedia 选择 result artwork 否则历史；render 不持久化；无图结果也主动回退；preload 用对应 result | 采用职责边界，不引入上游 Controller/HistoryPolicy 架构；本地队列/Push/owner 必须另验 |
| e3fd..e296b5905ddb2ba34914f55c205b8cfb92279bc6 共 6 个后续提交的标题和相关路径最终 diff | A：范围内未见相关 revert；Media/HistoryPolicy 未变，其他路径无 artwork hunk | 仅该冻结区间结论，不代表实时上游全部历史 |
| [Media3 Player](https://github.com/androidx/media/blob/b7bbc6e2bc3e45ff3ed99884c114c50f03bba5c9/libraries/common/src/main/java/androidx/media3/common/Player.java)、[MediaMetadata](https://github.com/androidx/media/blob/b7bbc6e2bc3e45ff3ed99884c114c50f03bba5c9/libraries/common/src/main/java/androidx/media3/common/MediaMetadata.java)、[BitmapLoader](https://github.com/androidx/media/blob/b7bbc6e2bc3e45ff3ed99884c114c50f03bba5c9/libraries/common/src/main/java/androidx/media3/common/util/BitmapLoader.java)，1.8.0 固定 b7bbc6e2bc3e45ff3ed99884c114c50f03bba5c9 | A：metadata 属于当前 MediaItem；item metadata 优先；更新 URI/data 时一起替换旧表示；loader bytes 优先 | 支持当前项生命周期，不规定 App 历史持久化；不是升级依赖建议 |
| [官方后台播放](https://developer.android.com/media/media3/session/background-playback)，滚动文档访问日同上 | A：通知使用当前媒体元数据，恢复时本地可用图优于依赖网络 | 验证界面/通知双消费者；不扩展服务 |
| [Media3 #964](https://github.com/androidx/media/issues/964)、[修复 35ac46b92e627c16245d8cdec6fd4260b4c0f8ac](https://github.com/androidx/media/commit/35ac46b92e627c16245d8cdec6fd4260b4c0f8ac)、[维护者 #1221](https://github.com/androidx/media/issues/1221#issuecomment-2018458283) | B 诊断/A 修复：旧 embedded bytes 可遮蔽新 URI；明确 item 优先级 | 不将 framework 合并策略等同本地 queue/Push 策略，不重做 loader |
| [成熟 MediaMetadataTest](https://github.com/androidx/media/blob/b7bbc6e2bc3e45ff3ed99884c114c50f03bba5c9/libraries/common/src/test/java/androidx/media3/common/MediaMetadataTest.java) | A：URI-only/data-only 更新均清除旧互斥表示 | 采用确定性替换/回退测试理念；未运行上游测试，不能替代本地测试 |
| [Expo 826d655adeb4d7005cd5d5612e95d477ec3cd5eb](https://github.com/expo/expo/commit/826d655adeb4d7005cd5d5612e95d477ec3cd5eb) | A 代码/C 实战说明：将 artwork URI 发布到当前 MediaItem，更新前检查 index；只通知 bitmap 不足 | 双消费者选择需一致；不宣称本地复现锁屏画质问题 |

论文/benchmark 不适用：本次是所有权与生命周期纠正，无新算法或量化性能主张。所需证据类别已覆盖；剩余门槛为本地验证。

### 备选与取舍
1. 不改：风险最小但保留临时图污染历史问题，不能达成授权目标。
2. 原样上游：依赖整套 Controller/HistoryPolicy/Preloader，扩大生命周期/同步责任且不能保证本地优先级，拒绝。
3. **选择窄适配**：稳定海报沿原详情路径持久化，临时图按播放剧集绑定，界面和 metadata 读取同一选择结果；复用现有 loader/cancellation，不增加 cache。

兼容性：维持双端、Exo/MPV 公共输入与已有 push/音频队列；无 ABI/协议/依赖变化。性能/质量：常量级几个字符串状态，不新增请求、图片副本或缓存，无性能收益主张；包体仅少量 Java，未量化。安全/来源：不扩展网络/权限/LAN 暴露，不日志输出私密 URL。维护：小型公共状态避免两端分歧，适配提交保留完整来源 ID。

## 冻结实现契约与任务簿
- 新增 main playback/vod/VodArtworkState：无 Android/数据库依赖。API 为 public void clear()、public void set(String episodeKey, String artwork)、public String get(String episodeKey, String fallback)。set 替换当前瞬态图；get 仅非空且匹配 episodeKey、非空图时返回图，否则返回 null-safe fallback；null/空 key 不建立有效匹配。调用方既有门禁负责接纳请求，不在此复制 controller。
- Adapter：每次新 VOD 请求的 prepareVodEpisodeUi（包括同集 onRefresh 重试）及影片/request 身份失效时 clear；同剧集质量/内核切换未建立新 VOD 所有权，不额外清理；结果图经既有门禁并仅在非受保护 Push 时 set；getEpisodeArtwork 保留队列优先，再瞬态匹配图，再稳定历史。初始详情/后续详情图仍写历史；结果图只渲染，metadata 同步选图。初始未建 episode 也能渲染稳定图。
- stale owner、同集重试、prepared 接管、服务延迟、详情刷新、切换影片的生命周期必须在实际 Activity 路径验证；发现接口前提不成立先 hand_back，不跨界迁移。TV 原 loadArtwork 只有 episode owner 判断；run1 RED 复现同 owner 旧成功回调覆盖新图、延迟颜色更新越过 invalidation。允许同 Activity 内最小 generation guard（success/failure/posted color），不改全局 loader；Mobile 保留现有 captured-request 检查。
- Fan-out（接口已冻结）：state+tests 2 files（artwork-state run 1/3）；TV Activity+两个 test 3 files（artwork-tv run 1/3）；Mobile 对称 3 files（artwork-mobile run 1/3）。Lead 独占本文件及两评估索引，审查每项最终 diff 并作一次集成验收。
- 不允许子代理改 guard、提交或切分支；测试先出现符合预期的 RED 再实现，单独 JVM 用精确生产源码而非只测 mock；双端 Gradle 统一由 Lead 执行。

## 验证计划与回滚
- baseline 已有同一 HEAD 的 ARM64 双 flavor 生产/测试编译、214 次测试执行成功，日志 /tmp/webhtv-tv-assess-20261205-9nPhz3/gradle-both-final.log；不为安心重跑未改变基线。
- 定向：A 历史/B 当前图/下一集无图、同集重试清理、详情更新仅稳定海报、queue/Push、null/空图、prepared/延迟/过期请求、图片回调不能串图、metadata 一致、保存/重开仍 A。
- 最终：双端 ARM64 Java 编译和 artwork/details/shared state/controller/Flag/queue/prepared 相邻 JVM 用例。无需全 ABI/native 矩阵；若无设备，只声明 JVM/编译事实，不声称 Room/service/通知实机通过。
- 本次逻辑-only，无布局/样式变动，不要求 UI 截图 gate；实机 A/B 操作是补充验证，未跑须明确记录。
- 回滚：专题独立提交可 revert；合并后 git revert -m 1 <merge-commit>。不重写历史，不移动已发布标签。

## 最终验证与处置
- 最终接受：Lead 已读全部生产/测试 diff；独立 review run1/3 对 Standards/Spec 无封面问题，run2/3 对获批弹幕测试同步增量无问题。shared/TV/Mobile 实现 brief 各 run1/3；单文件补项为 Lead L1 run1/3。Session 未记录子代理 allowlist；子代理均显式使用 deepseek-official/gpt-6-astra。
- 确定性子项 RED→GREEN：state 12/12；Mobile 初始33中11失败、invalidation41中1失败，最终43通过（24 artwork+19 details）；TV初始37中11失败、空adapter39中1失败，最终39通过（15 artwork+24 details）。日志分别在 /tmp/webhtv-artwork-state-q60pDQ、/tmp/mobile-artwork-verification、/tmp/tv-artwork-verify。
- Lead 集成门槛：JDK21 / Gradle9.5.1，offline、no-daemon、no-parallel、max-workers=2；仅 ARM64。两端生产及测试 Java 编译通过；Mobile 127/127、Leanback 151/151，合计278次，0 failures/errors/skipped。10个公共/相邻类别包括 VodArtworkState、VideoArtwork、VideoPlaybackDetails、VodPlaybackController、FlagMergeEpisodes、VodEpisodeQueueExplicit、NextEpisodePolicy、NextEpisodeResolution、MpvVodQueueRelay、ExoPreparedVodAdvance；TV另含 VideoDanmakuOwnership、TvSeekOwnershipIntegration。
- 保存证据根 /tmp/webhtv-tv-assess-20261205-9nPhz3：artwork-gradle-retry.log（Mobile成功及双端编译）；artwork-mobile-first-results（10 suites XML）；artwork-tv-final.log（TV最终成功，1m22s），当前 app/build/test-results/testLeanbackArm64_v8aDebugUnitTest（12 suites XML）。选择器逐类使用 --tests '*<ClassName>Test'；任务为 :app:testMobileArm64_v8aDebugUnitTest 与 :app:testLeanbackArm64_v8aDebugUnitTest。
- 失败分类保留：artwork-gradle-final.log 为 Lead 命令数组字符编码错误，仅任务解析失败；显式参数重试修正。第一次集成 TV150中1失败是既有测试竞态，不是封面生产路径；单项重跑成功仍未视为解决。经用户批准，仅改 VideoDanmakuOwnershipTest 的同步并加1个确定性用例：新结果已经应用后旧队列断言仍失败（artwork-danmaku-deterministic-red.xml / artwork-danmaku-red.log）；改为现有 HTTP completion latch + drain，保留 trace/精确结果/请求次数断言，最终TV151通过。弹幕生产代码未改。
- 风险已处理：TV同owner旧图片/颜色回调以Activity-local generation拒绝；Mobile失效时清captured URL/owner，含null/空边界；TV空adapter初始化保留稳定海报；详情刷新不覆盖当前B；质量/内核同owner重启保留B。审查未留下未处置的具体缺陷。原19:40目标因回调补测及批准的测试竞态修正顺延，未降低门槛。
- 能力边界：exact-source fixture与真实共享类验证选择/接纳路径；Android UI、History/Keep保存、prepared/service协作含替身，snapshot/reopen是代理而非Room实测；真实controller有独立回归，但不把fixture等同完整运行时。未安装APK、未验证实机通知/界面/Room；无布局变化，无截图gate；未重建native/全ABI，无性能或包体量化结论。既有Gradle10弃用及32位库配置警告不在本次依赖范围。

## Recovery anchor
- 状态：实现与验收完成，全部12个授权文件作为一个原子逻辑提交；初始0个脏路径，原guard基线/保护未重置。无代码待修项。
- 分支/基线：upstream/artwork-history-20261205，基线9893f3c31db67ee7257eb6881bb8aef29ac09b6a；目标Silent1566。变更为共享状态/测试、两端Activity/fixture/artwork tests、获批弹幕测试、本文与两个评估索引。
- 恢复锚：专题由task_guard finish创建唯一annotated recovery/C-TV-ARTWORK/<timestamp>-<commit>；合并锚预定 recovery/C-TV-ARTWORK-merge/20261205-final。实际专题提交可由该merge的第二父解析，首父应为上述基线；不为写入自引用hash新增文档提交。
- 回滚命令：git revert -m 1 recovery/C-TV-ARTWORK-merge/20261205-final；不reset、不删除其他工作树、不推送。
- 唯一下一步：执行guard原子提交/tag及本地no-ff merge/立即annotated tag；若上述合并锚已存在且两父/干净状态已记录，则本子项闭环，不继续实现Headers/data URI候选。
