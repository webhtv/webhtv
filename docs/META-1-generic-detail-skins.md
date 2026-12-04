# META-1 — 通用详情皮肤与 TMDB 解耦

## 授权与完成条件
用户 2026-12-03 确认手机与 TV 同时设计、完整 PC 元数据能力分阶段落地，并授权开始实施。当前原子单元是阶段 1：普通 Vod 无有效 TMDB 凭据、无 Vod.tmdb 时仍保持用户所选五种详情模式；皮肤与来源开关独立；通用详情设置从 TMDB 页面迁出。后续外部来源、15 字段管线与通用匹配不在本提交中。下一阶段见 [META-2](META-2-external-metadata.md)。

基线：dev2 / ebd676f14d60f14d402f4080fe9df1e5d1d36e08；初始工作树干净。task_guard: META-1 / standard。

## 决策与不变量
- 现有五种模式/三种主题与旧整数值保持；旧 CINEMA=3 仍迁移至炫彩详情+光影剧幕。
- 展示模式不依赖 TMDB 配置/站点 TMDB 许可。音频、短剧、投屏及现有特殊入口仍走原路径。
- TMDB 网络能力单独判断有效凭据、来源启用和站点许可；关闭来源和无凭据不得新增在线请求。源内合法 payload 仍保持身份校验和 source-first 补缺。
- 普通 Vod 是合法展示输入，不伪造 TmdbItem/TMDB ID、不伪造 Vod.tmdb。
- 真实线路/URL/原始集索引/季集身份/手动绑定/历史续播不受展示字段变更影响。
- 原生增强使用已有原生数据回退；独立详情使用原始 Vod 字段补足空的显示信息。
- 通用设置独立入口“详情页”：模式、主题、背景轮播、分集文件大小。TMDB 页仅保留来源配置、匹配模式、TMDB 历史聚合。手机与 TV 同步迁移。
- 不增加依赖、不改原生库、锁文件或构建配置。

## 最佳实践与证据（2026-12-03）
1. 当前 Android `setting/DetailRuntimeModePolicy.java:26-41` 将没有可渲染 TMDB payload 且无凭据的普通 Vod 降级；`Setting.java:1227-1240` 将皮肤写入和 tmdb_enabled 联动。直接源码，高等级：应拆展示决策与网络能力，而非只移设置。
2. PC HEAD a1a2ea98f31e38b8de73586999122070e119f26e，`apps/desktop-flutter/lib/core/source_detail_meta.dart:6-40` 与 `source_meta_resolver.dart:42-162`：原始站源构成展示快照，多源按字段合并。直接源码/相关测试，高等级：借鉴无身份展示，拒绝移植 Flutter 状态/播放映射。
3. https://developer.themoviedb.org/docs/authentication-application ：读取完整官方页面（云端 markdown 提取），Key/Bearer 必须存在才能访问在线资料；仅支持 TMDB 凭据约束，不推导皮肤权限。
4. https://raw.githubusercontent.com/bangumi/api/master/docs-raw/user%20agent.md ：官方原文要求标识应用/版本/项目 UA；属于后续来源阶段，本阶段不新增请求。
5. https://jellyfin.org/docs/general/server/metadata/nfo 与 Jellyfin MetadataService.cs：来源身份/人工覆盖与外部补全分开，参考级证据。阶段 1 保留既有 payload/手动绑定，不移植字段锁。
6. PC douban_recommendation_service.dart 非公开 Web/rexxar 端点、750ms 队列/7天缓存/限流冷却；官方开放性未核实，不对可用性承诺。本阶段不接入。
本阶段无依赖上游提交/PR 的代码合并，PR/revert 类不适用；没有算法/ABI/性能机制改造，论文/benchmark 不适用。既有源内契约以 Android 本地实现和契约测试为依据。

### 备选方案
- 不改/仅改入口：普通 Vod 仍退回原生，拒绝。
- 原样移植 PC：播放契约和 UI 平台不同、风险大，拒绝。
- 窄适配：复用现有详情页和 Vod 回退，拆展示/网络决策，迁移设置，采用。

## 任务书与验证
### A（Lead-Core，run 1/3）：共享策略/偏好
先补行为测试：五种模式×所有源状态×凭据/站点许可；切皮肤保持 TMDB 开关，旧配置迁移幂等。失败证据后最小实现；保留接口兼容以便下游设置直接调用。
### B（共享详情，run 3/3；已验收）
普通 Vod 无 key 不降级；原生增强与独立详情基本信息完整；站点禁用只禁止 TMDB。保护音频/短剧/投屏入口与播放数据。补运行时/展示适配测试。
### C（两端设置，run 1/3）
新详情页入口迁移四项通用设置；原 TMDB 留专属三项；使用现有 Setting 访问器，不修改其实现。补设置入口/迁移测试。
### D（验收：device run 2/3、review run 2/3；已验收）
独立 diff 审查；mobile/leanback arm64 定向单元测试与编译；同场景截图前后比较（可靠 Before 不可得则记录原因并提供 After）；无 key/合法 payload/普通 Vod/站点禁用与既有季集身份回归。
### E（交付）
全部必要验证通过后 task_guard finish 原子提交并立即创建恢复标签；不 push。失败不弱化门禁。

## 回滚
每个阶段独立提交；保留旧偏好 key 与整数、匹配缓存和播放身份。回滚本阶段提交可恢复原行为，不删除用户数据。

## 验证与审查记录（2026-12-04）

| 范围 | 证据与结果 |
|---|---|
| 共享策略/偏好 | RED：策略 2 失败、偏好 4 失败；GREEN：DetailRuntimeModePolicyTest 4、DetailPreferenceIsolationTest 5、SettingDetailModeTest 7，共 16 项通过。`/tmp/META-1-core-green.log`。 |
| 设置迁移 | 手机与 TV 的 SettingTmdbSourceOnlyWiringTest、SettingPlaybackDefaultsTest、SettingDetailNavigationWiringTest 通过；相关主题与 TV 层级测试通过。 |
| 普通源与离线接线 | GenericDetailRenderingWiringTest 初始 5 失败；P1 新增用例先失败后通过，最终 6 项通过；相关 source-only/payload/VideoActivityRuntimeMode 测试在两端通过。 |
| Lead 独立季集回归 | TmdbEpisodeMatchIntegrationTest 10 项、TmdbSeasonResolverTest 34 项，通过；保护手动展示与播放身份、原始集索引、历史与续播季号。`/tmp/META-1-lead-identity-check.log`。 |
| P1 接线断言适配 | TmdbEpisodeMatchWiringTest 6 项通过。改为检查新的 showEpisodeDetailDialog 包装，不撤除长按详情与手动映射契约。`/tmp/META-1-ep-match-wiring.log`。 |
| 手机设备 | 192.168.50.3:5555，隔离包 `.meta1phone`，最终 `OK (4 tests)`，19.418s；普通源五模式、原始 URL/顺序、内嵌数据、设置持久化与 TMDB 页面分离。`/tmp/META-1-device/5555/instrumentation-final.log`。 |
| TV 设备 | 192.168.50.3:5557，隔离包 `.meta1tv`，最终测试文件更新后 `OK (4 tests)`，17.371s。`/tmp/META-1-device/5557/instrumentation-accepted.log`。 |
| 视觉 | 手机 1080×1920，TV 1920×1080；详情/通用设置/TMDB 设置 After 已人工查看。无可靠同场景 Before：初始设备停在已有主应用/其他测试包的首页，未为截图干扰其运行，采用 After-only 并明确记录。最终图片：`/tmp/META-1-device/5555/after-final/`、`/tmp/META-1-device/5557/after-accepted/`。 |

### 已发现风险与处理
- **本次 P1 回归已修复并复核**：站点禁用 TMDB 但存在有效凭据/内嵌集数据时，长按分集详情曾绕过许可进行远程拉取。两端 VideoActivity 与共享 TmdbDetailActivity 的离线路径改传非 null 空媒体列表，阻止对话框隐式网络取数；在线路径继续保留原行为。独立 reviewer 第 2 轮确认原 P1 路径均已覆盖。
- **设备测试假失败/挂起已处理**：手机 HomeActivity 缓存隐藏 Fragment，Activity 全局查找会找到已隐藏详情控件；测试改为只查询当前 Fragment。断言放到 instrumentation 线程，退出前显式结束 Activity；最终手机整组完成，不用中断/超时充当通过。
- **环境阻塞已绕开**：Robolectric 缺 conscrypt_jni 使用既有 @ConscryptMode(OFF)；`/tmp` tmpfs 曾写满导致日志/APK 不完整，清理仅本任务已核实旧备份后重建隔离产物，不使用截断 APK。
- **范围外基线保持不动**：TmdbDetailActivityLayoutTest 的 `colorfulDetailDoesNotKeepPlaybackServiceBoundBetweenEpisodeLaunches`、`episodeDetailDismissRestoresLongPressedCardFocus`、`episodeDetailUsesLongPressedCardMappingForManualSeason` 在精确基线 ebd676f14d60f14d402f4080fe9df1e5d1d36e08 与当前树运行均失败，原因是旧源码字符串断言。已向用户说明范围；未获得扩大修复授权，依照闭合范围保留，不称全量测试通过。
- **全量 androidTest 不作为本阶段通过结论**：TV 全量编译被 OriginIsolationPlaybackTest / NextEpisodeMediaSourceDeviceTest 的其他端资源引用阻塞。隔离 init script 只编译本任务 C16KeylessSourceDetailDeviceTest 与 Meta1DetailSettingsDeviceTest；未改构建文件或其他测试。
- `.meta1phone`/`.meta1tv` 包独立安装；未覆盖 `com.silent.android.webhtv`。发现 5561 有其他任务播放后未再使用。测试截图中的彩条是明确的本地测试海报，不是产品占位图。

## Recovery anchor
- 状态：阶段 1 实现、定向测试、两端设备与视觉验收完成；尚未进入多来源元数据阶段。
- 最终审查：生产代码 P1 已关闭；无已知本次新增缺陷未处理。三项旧布局断言及其他 androidTest 编译问题为已记录范围外基线。
- 变更范围：共享策略/偏好与详情调用、两端独立详情设置、相关测试和本任务文档；无播放器内核/依赖/站源协议变更。
- 下一动作：`task_guard.sh finish` 原子提交并创建恢复标签（不 push）；提交/tag 以 guard 回执为准，不为补写其 ID 再做文档提交。
