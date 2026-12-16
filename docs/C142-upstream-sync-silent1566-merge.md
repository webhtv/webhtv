# C142 · dev2 合并 webhtv/webhtv:Silent1566（2026-12-13）

## Recovery anchor

- 用户指定合并 [Silent1566](https://github.com/webhtv/webhtv/tree/Silent1566) 最新改动。upstream 模式；本地 dev2 第一父 30a47576e6f4f0fa3a2e86e6a8d4ba2ab35b8184，第二父 72cdffe646537cb136695c3e4f02ae7135236d86，共同祖先 2166d295bb23817dfbff3356d18ddcf6ca829056。没有初始脏文件。
- 仅合并源分支这 7 项提交涉及的 app、catvod、chaquo、quickjs、third_party、docs 文件，另含本记录和因列表所有权变化直接受影响的 PlaySpecTest。保留两个父节点，不推送。可用 `git revert -m 1 <本次合并提交>` 回滚。
- 已解决 18 个冲突文件，定向回归通过。下一步仅为本地提交和创建恢复标签。可通过 `git log --merges --grep=C142` 与 `git tag -l "recovery/C142-upstream-sync-silent1566/*"` 定位该版本。

## 提交台账（git fetch upstream，2026-12-13 CST）

| Silent1566 提交 | 处置 |
|---|---|
| 648bf0d9deb8f5285173b7c54ec55b594a6694a4 | 收录历史；LAN MPV、非计费 Wi-Fi 与代理端口已由 dev2 的 e2b13c1e4e2c959adf7b1c393269c102a0804ee5 覆盖。 |
| bfd579c5e1efebd3ec9020c8bdfff773ec6fe9ba | 保留本地含别名检查、失效保护及测试的实现，不倒退 E-SP14 记录。 |
| 078515232fc296a86f2711b4db396c08a00794b4 | 合入四页设置和独立手动请求，适配本地搜索反馈、记忆和焦点。 |
| 3c3f22a6474519135a31b52c4938bda94d123986 | 合入来源研究与验收记录，索引保留双方条目。 |
| af30e0c28dda553f8b818aa02650368942698dde | 合入内容过滤/跳播、偏移、字体与 Spider 弹幕，配套引入 Media3 弹幕制品及锁。 |
| 107bae26119e866c997e5b891bcaa4a1a2192453 | 保留双亲历史，不重复应用专题补丁。 |
| 72cdffe646537cb136695c3e4f02ae7135236d86 | 使用末次快照修复和夜间搜索、内容面板样式。 |

## 集成决策与证据（访问 2026-12-13）

- A：上述两端提交、三方预演及源树 [C-TV-DANMAKU-SETTINGS](C-TV-DANMAKU-SETTINGS-danmaku-four-tab-settings.md) 的测试、修复记录和 FongMi/TV 对照。未变的专题设计沿用原审查；本次问题是两端请求所有权和已有用户操作能否同时保留，不另行选择播放器或重构 UI。
- A：dev2 `DanmakuApi.searchOwned`、两端 `VideoActivity.invalidateAutoDanmaku`、`DanmakuDialog` 的 identity/tmdb 和 `DanmakuSearchIntent`，结合 d11c72518c69e5ef9ba743293ad6c24e56d15bc2、4a9b8f6ad9b7d2aed9098ed747eeff4499c706db 及 [搜索实测](danmaku-search-feedback.md)（B，旧设备现场记录，不替代本轮测试）。保留自动搜索链和首次点击，手选后使旧自动结果失效。
- A：Android [Fragment 生命周期](https://developer.android.com/guide/fragments/lifecycle) 与 OkHttp 4.12.0 [Call](https://github.com/square/okhttp/blob/parent-4.12.0/okhttp/src/main/kotlin/okhttp3/Call.kt)、[ResponseBody](https://github.com/square/okhttp/blob/parent-4.12.0/okhttp/src/main/kotlin/okhttp3/ResponseBody.kt) 原文。已完成的请求不能靠 cancel 撤销，响应必须关闭；视图销毁清理自己的 Call，应用前复核播放和请求归属。用两端所有权与弹窗生命周期测试复核。
- A：本地 #645 合并点与 E-SP14 记录、来源专题后续评审和修复提交为本次合并直接依据。分支合并不引入新协议、算法或性能结论，外部争议 PR、论文和独立基准不能裁决本仓库特有的冲突，不据此宣称性能收益。
- 不合并会缺少最新功能；整文件取来源会丢掉本地字幕桥、搜索记忆、首次点击、预载恢复和代理释放。选逐块合并，兼顾 `SiteApi` 的 prepared/fallback 和来源关联、`PlayerManager` 的 mediaSession 与偏移重置、`PlaySpec` 列表所有权。本地二进制只接受上游同版本 media3-ui-danmaku、源码、补丁与锁的精确配套，不改原生 ABI、其它库或网络边界；有 Java 资源体积变化，不承诺包体不变。

## 验收

- 无未解决冲突，制品与补丁摘要、模块元数据匹配；两端弹幕、预载定向测试与 JS/Python 桥接通过，检查新界面渲染；最后核对两个父提交和干净工作区。

- 已校验锁文件仅追加 `media3-ui-danmaku` 覆盖与其补丁摘要，AAR SHA-256 `86ea836add7d093aa4d12f54ffbf09ec57df8fc5c808210a6080802947fb5b7e`，源码 `17a1fdaa50f9205e1285c08e328ee40974fabd5e43d421201f9aecd108797a66`，补丁 `bee18a1557a67d342a9af9873ef8f317b4201727801127995fcef7dff7186798`。与第一父相比仅替换 DanmakuController.class 和同名源码，AAR 增加 128 字节，模块元数据及 12 项旁路摘要均匹配。

## 冲突处理与验证记录

- 18 个文件有冲突。两个播放页使用站点的 `danmaku` 开关限制候选查询。保留 dev2 播放页先选站点来源、再追加自动结果的行为。`canAutoSearch` 继续判断是否允许自动替换，`canSearchCandidates` 判断是否允许查找可追加的候选。两条路径均有断言。
- 手动搜索按弹窗分配请求，继续用 DanmakuSearchIntent 保存已提交关键词，用 Host 和播放标识拦截过期结果。保留身份信息、TMDB 记忆、排序、电视焦点框和触摸反馈。
- 播放器保留 prepared 失败释放、诊断、媒体会话、字幕和本地弹幕包清理。合入后发现 WebSocket 重连时连接代次递增，但新 owner 仍要求旧代次，导致已重连的消息被丢弃。现在按当前会话、URL 与来源归属重新绑定代次，新增回归用例覆盖重连、旧状态、换源与释放。
- Python 保留字幕入口和按 owner 注销，QuickJS 同时保留 Module 注入和串行线程回收。Node 6 项、Python 弹幕 9 项、桥接 48 项和预载 10 项通过。QuickJS、Chaquopy Java 编译通过。初次双端单测编译定位到新增监听器夹具，修正后继续验证。

- 上游推送分支与本地 pushPlayer 提前返回路径不同，补齐后者的 PUSH 来源键。测试适配本地 OwnedSearch 取消标志。电视端 SDK 28 在解码 exo_icon_vr.png 时返回零尺寸，三个页面用例沿用 VideoDanmakuOwnershipTest 的 API 27 原生图形配置。
- PlaySpecTest 原先检查传入对象被修改，现检查副本列表和输入隔离。PlayerManagerDanmakuTest 另行验证未加载站点弹幕时，自动搜索项确实被选中并应用。独立手机搜索仍可验证输入和显示空结果，发起播放操作必须绑定播放器。
- 2026-12-13 14:46 CST 最终 ARM64 Debug 离线回归通过。使用项目已有的主机 `JAVA_TOOL_OPTIONS=-Drobolectric.conscryptMode=OFF` 规避缺失的 conscrypt_jni，未修改产品或项目构建配置。两端均运行 `*Danmaku*`，电视端另跑 ExtensionlessMp4PreloadTest、AutoPreloadPolicyTest、VodMpvQueueTransportTest、ExoPreloadSystemConditionBridgeTest、SiteApiTest、PlaySpecTest。Mobile 159、Leanback 372，共 531 项，零失败、错误或跳过。
- Robolectric 在 `app/build/reports/danmaku-ui/` 生成 14 张中文夜间截图，抽查了电视搜索和手机内容页。本地基线缺少同场景渲染用例，未做前后截图对照。未安装 APK 或进行真机验证。
