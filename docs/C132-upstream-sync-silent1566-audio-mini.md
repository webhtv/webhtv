# C132 · Silent1566 手机音频小窗同步

## 目标、授权与基线

- 用户 2026-12-02 明确请求合并 `https://github.com/webhtv/webhtv/tree/Silent1566` 新改动，且要求不请求审批；按既有行为并集实施，禁止推送、发布或重写历史。
- 本地分支 `dev2`，基线/回滚锚点 `4c96fbe4ce25e8197be6f772e0e1295318e7de2d`；初始工作树干净，保护的初始 dirty 路径为 0。
- 来源 `webhtv/webhtv:Silent1566`，冻结目标 `f50734b37cfc749c61344d695d1b97c7726d7412`，共同祖先 `3de1258fcbe55e7a5531884cfa77d6e80a022d62`。增量 2 commits / 14 paths，+924/-7。
- Lane `upstream`，guard `C132-upstream-sync-silent1566-audio-mini-20261202`。首次检查 16:56 CST，范围冻结/guard 17:15 CST。原目标 17:26，审查同名类及资源碰撞耗时，若滑动停止可选研究，优先定向验收/原子收口。

## 完整上游提交台账

| 来源 | 完整 commit | 内容 | 处置 |
| --- | --- | --- | --- |
| webhtv/webhtv | `7374a42fc8f0257743d9a3b2778a36ef89efb592` | feat(mobile): add floating audio mini player | 合并并窄适配：隔离新旧组件/资源，保留已有播放器 |
| webhtv/webhtv | `f50734b37cfc749c61344d695d1b97c7726d7412` | 文档：记录音频小窗功能与设备安装核验 | 保留来源记录，明确非本地验收结果 |

## 最佳实践与本地合同（2026-12-02）

决策问题：如何接入上游 VideoActivity 小窗而不破坏本地 AudioActivity 已有小窗/服务所有权？

| 证据、revision/access | 等级 | 主张及适用性 | 决策影响/边界 |
| --- | --- | --- | --- |
| 上述两条真实 Git commit/diff/tests；`docs/MOBILE-AUDIO-MINI-player.md` 来源版本；2026-12-02 | A | 上游使用保留的 VideoActivity 和弱引用 AudioMiniSession，播放/队列仍由既有 service/page 控制 | 不另造播放引擎；原文设备安装/截图不当作本地验证 |
| 本地基线 `app/src/main/java/com/fongmi/android/tv/ui/audio/AudioMiniPlayer.java:61,153-163`；`AudioActivity.java:203-210,626-632`；common layout/drawable | A | main 下已有完全相同 FQCN 和资源，旧布局包含 backdrop/status；mobile 新类会重复，资源覆盖使旧类找不到子View | 新类命名 VideoAudioMiniPlayer，新布局/背景命名 video_audio_mini_player；main 所有旧文件逐字保留 |
| Android Intent 官方文档 https://developer.android.com/reference/android/content/Intent#FLAG_ACTIVITY_REORDER_TO_FRONT ，2026-12-02 | A | 现有 Activity 重排到前台（A/B/C/D → A/C/D/B），与 CLEAR_TOP 不同；线上 reader 聚焦提取而非 raw 全文 | 展开复用原页，审查 Back 返回与 onNewIntent；不声称自动覆盖进程死亡 |
| Android 官方后台播放文档 https://developer.android.com/media/media3/session/background-playback ，2026-12-02，已读 lifecycle/controller 原文段落 | A | Player/MediaSession 应由 service 持有，UI 通过 controller 控制；服务停止释放 | 不改变 PlaybackService，不引入第二个媒体实例；检查旧页接管不 shutdown 新 service |
| 上游设计引用下游 `3a4949852da22e736d32b5c212c6d2bacf431eac`，当前本地既有成熟 AudioMiniPlayer/AudioActivity 及 Git 历史 `20140c70b`/`341c12673`/`30ba0f48f` | A/B | 现有已集成实现是直接相关工程先例；具备已有历史、换歌和保活合同 | 必须并存，不全移植另一套 AudioActivity、不删除旧小窗 |
| GitHub 上述精确 commit 页面/精确 hash 搜索，2026-12-02 | B/限制 | 未检索到关联 PR/issue/revert；commit 自带 7 tests、构建及设备边界说明 | 不虚构 maintainer 讨论；当前冻结范围无后续源码修复 |
| AudioburstPlayer Android https://github.com/audioburst-labs/AudioburstPlayer-Android ，2026-12-02 | B/限制 | 文档声明 compact/fullscreen/background playlist；未暴露足够内部实现 | 仅辅助说明交互先例，不据此声称内部方案正确 |

- 论文/算法基准不适用：本轮不变更解码、渲染、调度或网络算法，不主张性能收益。现场报告不适用额外决策：直接平台规范、两边源码及可重复本地回归足以决定命名隔离；设备实播边界仍单列。网络 research 使用会话既有代理/reader，Firecrawl 降级到 Keenable 已如实记录。
- 无 third_party/lock/patch/AAR/SO/JNI 变动；ABI、媒体格式、播放器选择、默认设置/质量不变。新增 Java/XML 小量体积，不声称测量过性能或包体积收益。

### 备选比较与结论

1. no change：保留旧 AudioActivity 小窗，但缺上游沉浸音频页收起，且未完成用户请求；不选。
2. 原样上游：mobile 与 main 同名类，资源遮盖旧布局；不具备编译/运行兼容性；拒绝。
3. 窄适配：保留原有 main 类/布局/背景，把新 mobile 组件及布局/背景隔离命名、接到现有 mobile BaseActivity；上游播放会话、弱引用与交接设计保留。选择此项，理由是纯命名/接线可消除碰撞而不搬移旧职责。

## 实施任务与验收

- [x] run 1/3：冻结两条提交、干净基线、完整范围与来源证据。
- [x] Lead-Core：真实 `--no-ff --no-commit` 合并；解决冲突只取双方行为并集，新 mobile 类/布局/背景隔离；不改既有 main AudioActivity/AudioMiniPlayer。
- [x] Standards P1 经 implementation run1/3 修复；Spec run3/3 复审确认 P2 和两项接缝闭合，所有必修完成。
- [x] Mobile audio.* 18项全过；39邻接项36通过/3条基线同失败；双端Java编译、XML/冲突/whitespace/scope门禁完成。
- [x] 新增UI的Robolectric API28 native portrait/landscape After已Lead目视，无可靠Before；旧UI未变，不外推设备实播。
- [ ] 独立 Lead 检查最终 diff、来源完整性、旧 main 文件/资源未变；所有必修项闭合后 guard finish 原子 merge commit+annotated recovery tag；不推送。

### 允许路径

上游 14 个路径、新 `app/src/mobile/java/com/fongmi/android/tv/ui/audio/VideoAudioMiniPlayer.java`、新 `app/src/mobile/res/layout/view_video_audio_mini_player.xml`、新 `app/src/mobile/res/drawable/shape_video_audio_mini_player.xml` 与本文件，完整列表已由 guard 冻结。main 原有小窗和 AudioActivity 为只读合同，不在编辑范围；禁止扩展 native/依赖/其他模块。

### 回滚

完成后用 `git revert -m 1 <C132 merge commit>` 撤销本次原子集成；禁止 reset --hard、禁止移动公开标签。提交用 `git log --all --grep="Task-Guard: C132-upstream-sync-silent1566-audio-mini-20261202"` 定位，标签由 guard 即时生成。

## 实际集成与审查记录

- 真实合并产生 4 个冲突文件、13 个内容 hunk：PlaybackActivity 1、mobile VideoActivity 8、mobile BaseActivity 3、评估索引 1。按共同祖先到目标的真实增量逐点恢复，不复活本地已迁移的 800 行音频队列块和重复声明/生命周期。
- 保留 PlaybackActivity 的异步 controller build、连接拒绝门、activePlaybackKey；只增加上游 closeOnNewPlaybackBinding hook。保留 mobile 的 subtitle/novel/plugin/short-drama、mPlayerUi 和原 AudioMiniPlayer 的全部生命周期。
- 新 mobile 类改为 VideoAudioMiniPlayer，新 layout/drawable 用 video_audio_mini_player；来源代码除命名隔离外逐字等价，原 AudioActivity、main AudioMiniPlayer、main 旧 layout/drawable 四路径与初始 HEAD 字节一致（Lead 已验，日志在会话）。三语 5 键/占位符一致，5 XML 解析成功。
- Standards run1/3：硬规范违规 0；播放器深色 UI 有仓库既有豁免，不做主题扫改。发现 1 项 P1：旧 mini 静态 active 状态未在新 Video 会话实际接管后退役，旧控件会污染导航/历史甚至 shutdown 新 service；已交同执行者独立实现 brief C132-ownership run1/3，写范围仅 VideoActivity 和两个已列 audio 测试。
- Spec run1/3 + run2/3：发现并在当前 HEAD 独立确认 1 项 P2：绑定时通知 PendingIntent 带旧 id，updateVod 后 ID 改写，mini 通知展开会被当作新条目清播；已交同 ownership 执行者在相同三文件内测试先行修复。非 mini/非 owner/真实新播放必须保持原换片行为，浏览 Back 不走通知入口。
- 模型路由：工具返回 deepseek-official/gpt-6.1-sol，未记录 Session allowlist；两类评审使用相同显式 route，不声称逐任务授权。
- 原 17:26 目标滑动：实际环境有本地同名类/资源和两条跨会话兼容缺陷；17:37 起停止可选研究/设备部署，仅继续必需 RED/GREEN、双端编译、native View After 及原子收口。
- Lead 的严格 UI 全仓扫描输出保留于 `/tmp/webhtv-C132/acceptance/ui-tokens.log`：38 对对比度 0 failure，现有 5 个非本任务路径被标为 violation（fixed_light_focus_icon/text、plugin_manager_action_icon、shape_dialog_glass_chip_focused、shape_player_osd_badge）。已逐个与基线 Git blob 比对完全一致、无本次变更路径；不降低 strict 门、不修改旧 UI、不将其写成全仓 PASS。新增小窗无 scanner violation。

## 最终验收（2026-12-02，18:07 CST）

- C132-ownership implementation run1/3仅改VideoActivity和两个已列audio测试。真实RED为18项/4项预期失败，其余14过；GREEN为4类18项/0失败/0错误/0跳过，27秒，Mobile Java编译通过。Lead逐一解析原始XML、核对最终VideoActivity SHA-256 9209cad70162b49766ed0a680eac450d838dfe25caae71af1d1f6c30d0e68fc3及完整diff。
- P1：startPlayer同步dispatch前后trace改变才refresh；refresh须service+owner+旧mini active，调用既有deactivateForFull同步旧历史、清旧记录、取消旧保活，不reset/shutdown新引擎。真实旧static state/RecordingPlaybackService回归证明owner退休、nonowner/unbound不退休；accepted-start接线是source contract，不当作完整异步集成。
- P2：miniMode+REORDER+真实miniTrack有效才在任何队列/请求失效前展开返回，保留当前Intent；runtime调用真实onNewIntent证明旧id/site不会覆盖已解析条目。普通/直达/历史/沉浸launch helpers无REORDER，继续原换片路径；浏览Back保持小窗返回浏览页。Spec run3/3在当前工作树独立复审，两项均闭合，无本次已证明未处理接缝缺陷。
- 测试环境限制只改测试：Conscrypt OFF、App/Init context初始化、Color alpha等价位移；不改生产依赖/native。所有旧main音频四文件字节未变，source session/三语/来源记录逐字保留；新类/资源仅隔离命名，无scope越界。

### 可重复证据

| 验证 | 命令/结果 | 日志/证据 |
| --- | --- | --- |
| 音频18项 | WEBHTV_AUDIO_MINI_CAPTURE_DIR=/tmp/webhtv-C132/captures bash ./gradlew --offline --init-script /tmp/webhtv-C132/ownership/cxx.gradle :app:testMobileArm64_v8aDebugUnitTest --tests com.fongmi.android.tv.ui.audio.*；BUILD SUCCESSFUL | /tmp/webhtv-C132/ownership/green.log；Lead复制原XML到/acceptance/mobile-audio-green/ |
| 真实RED | 同上修复前18项中4项预期失败 | /tmp/webhtv-C132/ownership/red-final.log |
| 双端编译/邻接 | Lead一次组合Gradle：compileLeanbackArm64_v8aDebugJavaWithJavac + mobile UnitTest四filters；Mobile/Leanback Java成功；39tests/3failure/0error/0skipped，整体exit1不写成全PASS | /tmp/webhtv-C132/acceptance/lead-compile-neighbors.log；原XML复制于mobile-neighbors/ |
| 基线3条重现 | 仅取基线4c96fbe4ce25e8197be6f772e0e1295318e7de2d的Mobile/Leanback VideoActivity和SiteViewModel，在临时目录运行同一已编译JUnit类的三个Request.method；失败名称/消息逐项一致 | /tmp/webhtv-C132/acceptance/baseline-source-tests.log；VerifyBaseline.java |
| 新UI After | API28 native，portrait 320dp为304×104；landscape 640dp为480×56；同曲目/主题，Lead目视文字/控件可见，无可靠Before（新增布局且旧UI未变） | /tmp/webhtv-C132/captures/portrait-320dp.png、landscape-640dp.png |
| 静态/scope | 5XML parse、三语5keys/placeholder parity、FQCN/资源隔离、冲突扫描、git diff HEAD --check、guard scope通过 | 会话实测输出 |
| UI strict | 38对比度/0失败，5条旧未改non-task路径告警基线字节一致；无changed-file violation；不写成全仓PASS、不改allowlist | /tmp/webhtv-C132/acceptance/ui-tokens.log |

3条既有源码断言均为PlaybackOwnershipSourceTest：staleSwitchCallbacksRecheckPageAndPlaybackContext、itemSwitchesInvalidateInFlightPlayerRequests、staleSwitchCallbacksRecheckPageAndPlaybackContextWithApplyGuard。它们钉住taskIds与旧guard字符串写法，合并前逐项同失败；不删改测试，不扩旧请求模块，不当作本次回归。

### 风险处置与验证边界

- FQCN/资源碰撞→隔离命名，旧类/资源保持；旧新会话互控→trace+owner退休guard，RED/GREEN闭合；通知旧id清播→有效mini reorder守卫，RED/GREEN+最终Spec复审闭合。
- Robolectric JNI/alpha编译限制→仅测试配置窄修，真实测试已运行；5旧UI scanner告警和3旧source assertions→基线分类证据完成，非新增，不降门、不扩范围。
- 未做APK构建/安装、系统通知实际派发、完整异步解析/配置恢复连续播放、真机Exo/MPV/TV播放及性能测试；不将stub/source contract/native View截图外推为设备实播。
- 会话未记录子代理allowlist；两类评审均显式使用deepseek-official/gpt-6.1-sol，不声称逐任务授权。

## Recovery anchor

- 状态：本地集成及Lead独立验收完成，4冲突文件按并集修复，15最终路径；等待guard原子merge commit/tag，不推送。
- 固定本地基线和冻结source target不变，初始dirty0；子任务三文件边界结束，最终source hash如上，生产未验证改动为0；邻接整体3条旧断言已重现，不宣称全套测试通过。
- 恢复：用Task-Guard C132-upstream-sync-silent1566-audio-mini-20261202定位最终双亲提交及recovery标签；回滚git revert -m 1，无pending产品决策。
- 下一动作：执行task_guard.sh finish，创建本地双亲merge commit与即时annotated recovery tag后交付，不推送。
