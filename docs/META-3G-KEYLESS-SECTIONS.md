# META-3G — 无 TMDB 凭据的推荐与外链

## 决策与完成标准

用户于本轮明确“开始实施”上一轮方案。AI、豆瓣推荐和外链独立按现有配置与可用数据展示；不新增推荐开关、站点或空卡片。站点禁止 TMDB 时，不得通过推荐隐式重新启用 TMDB 请求。可信 ID 才生成直链；片名搜索链接不要求 TMDB 详情。某一路空/失败不影响其他路；换片后旧请求不能回写。

保留元数据字段规则、人工匹配、原有 AI 配置与跳转方式。只操作 192.168.50.3:5557；不清生产数据、不补 Key、不修改真实设置、不推送。

## 本地证据与窄设计

基线 dev2 / 7c66ae637efa017a48e5a18767ea801dff6b65a9，工作区干净；quick-fix。

- `TmdbDetailActivity.java:3084-3089,3288-3445`：AI、豆瓣加载嵌在要求 bundle 与 TMDB 网络资格的媒体任务内，造成通用来源被统一截断。
- `TmdbDetailActivity.java:4958-4976`：外链先因缺 matchedTmdbDetail 退出，而豆瓣/烂番茄/Metacritic 搜索实际只需要片名。
- `PersonalRecommendationService.java:570-610`：已有独立豆瓣和 nullable item 的 AI 接口，可复用；无须新服务、协议或依赖。
- 已有 `loadGeneration`、`DetailTaskScope`、`runOnAliveUi` 是生命周期与旧结果隔离的本地标准。

选择：在通用详情绑定时启动彼此独立的豆瓣/AI任务，保留 TMDB 媒体与 TMDB 推荐专有流程；受限路径使用无 TMDB 凭据的服务实例。用影片对象与 generation 校验回调，并避免同一上下文重复启动。外链去除整块 TMDB 门槛，保留可信条目直链条件。沿用现有卡片、栏目与焦点规则，无布局改造。

对照：不修改继续缺栏；直接取消 TMDB 媒体入口限制会越过站点策略，拒绝；复用已有独立接口并保留专用限制，改动最小且可回退。本次属于已建立设计下的局部接线修复，不涉及上游候选、公共契约、依赖或性能重构；外部协议/论文/上游 PR 调研不适用，不声称全面最佳实践评估。

## 任务与验证记录

1. Lead-Core run 1：无匹配外链在基线上红灯（预期显示，实际隐藏）；空片名基线不显示。改为通用详情启动独立推荐；TMDB 专有任务只加载自己的推荐。同一已加载影片的补全不清除独立行；回调按影片对象、加载代次和请求代次过滤。AI 沿用原有缓存展示和刷新语义，非 exact 缓存先展示再刷新，刷新空/失败不抹掉可用数据。每行仍使用既有去重助手。
2. 设备验证 device-probe run 3/3：run 1 只读研究；run 2 写专用测试；run 3 补同片非 exact 缓存遇 AI 失败的用例。仅用 5557、隔离包；隔离数据不代表实时服务成功。
3. Lead 验收 run 1：聚焦 JVM 测试、隔离真机证据和风险审查；core-review run 1/1 仅审查代码。覆盖安装生产包、核对保护项；guard 原子提交与恢复标签。

### 审查与修正

- core-review 提出两个必须修复项，Lead 源码复核成立：同一 Vod 被手动改名/重匹配仍接纳旧回调；exact-only 误丢同片可用缓存。
- 已修：仅真正标题/匹配身份变更时清行、递增请求代次并重载；同身份补全保留行。另覆盖初次绑定被 TMDB 回调取消的情况，以加载代次判断是否需要启动。新增四项 JVM 回归；重匹配三项先红后绿。
- 已修：撤回 exact-only 限制，完整保留现有缓存展示和刷新策略，不增加服务 API 或改变既有缓存范围。隔离设备用例证实本地 HTTP 400 刷新失败返回空结果时仍保留同片 AI 缓存和豆瓣行。
- 最终 JVM/正常 ARM64 构建日志：`/home/maple/.cache/webhtv-meta3g/final-production.log`，BUILD SUCCESSFUL。

### 最终验收（2026-12-06，CST）

- JVM：7 个聚焦测试类共 121 项，failures/errors/skipped 均为 0；包含新增 8 项接线及重匹配回归。正式 ARM64 debug APK 打包成功。完整日志：`/home/maple/.cache/webhtv-meta3g/final-production.log`。
- 设备：仅 `192.168.50.3:5557`，隔离包 `com.silent.android.webhtv.meta3etv`，opt-in `inlineFixture=true`。本地 source/config 提供普通详情，不注入 TMDB bundle、pin 或有效 Key；确定性 AI/豆瓣缓存无远程图片。
- 五个场景均通过：无 Key 两行及三条搜索外链；AI 关闭只保留豆瓣；总开关关闭隐藏两行；站点禁止 TMDB 时服务凭据为空且两行可见；同片非 exact AI 缓存刷新遭本地 HTTP 400 时保留两行。
- 验证按最小重跑分批完成：`device-focus-results.log` 中四项数据/开关/站点/失败用例通过；修正测试输入方式后的 `device-dpad-results.log` 明确 `OK (1 test)`，通过余下无 Key 导航场景。未为凑同批结果重复成功测试。上述日志均位于 `/home/maple/.cache/webhtv-meta3g/`。
- 遥控器：推荐卡片可聚焦；外链 Up 返回 AI 行；三条外链逐一打开已有 ChoiceDialog，Back 回原入口。未导航到公开外站，未验证真实在线 AI/豆瓣服务，不把缓存路径证据解释为全局零网络。
- 三张 After 截图：`/home/maple/.cache/webhtv-meta3g/device-evidence/after-{douban-row,ai-row,external-links}.png`；1920×1080，同一隔离详情/主题。Lead 已目检栏目、数据、焦点轮廓和三条外链；无可靠 Before，本次不改布局样式，仅恢复已有栏位可见性。
- 委派测试 run 3/3 后首次编译未过；R8 由 Lead 接手修正测试 API（`VodConfig.load`）、XML camelCase ID 和真实 DPAD 输入。焦点失败的诊断是 window=true、touch=true、卡片可聚焦但 current=null；真实 DPAD 退出触摸模式后通过，未为测试改生产焦点行为。
- 正式包 `com.silent.android.webhtv` 已 `adb install -r` 覆盖安装；SHA-256：`df400cd7e7956f046625f011c7cc61f014d5ac347a7f14157200a67fda77c39d`。制品：`app/build/outputs/apk/leanbackArm64_v8a/debug/app-leanback-arm64_v8a-debug.apk`。
- 安装期间 Android 报 package frozen 并移除启动任务；排除旧崩溃日志后，以 `am start -S -W` 不清数据重启，确认正式首页进程存在且 mResumed=true。日志：`production-install.log`、`production-restart.log`。
- 安装后 293 项偏好首次比对全部相同；成功重启后再核对 24 项保护设置（包括 1 条元数据绑定），全部相同。真实 Key、AI 配置、设置和绑定未改；没有清数据或推送。值仅保存在私密证据目录，不写入本文或输出。结果：`protected-comparison-final.log`。

## Recovery anchor

- 状态：实现、聚焦 JVM、ARM64 打包、五个隔离设备场景、截图和正式覆盖安装均验收通过；无未处理的本次审查缺陷。代码只改 Activity，新增 JVM/设备测试和本文，共四个允许路径。
- 风险处置：旧回调和缓存回归已修并重测；测试装配/输入问题已修；替换安装的启动竞争已用无损重启验证恢复。在线供应方与公开外站可用性不在本次隔离验收覆盖内。
- 提交/标签：与代码同一 task guard 原子提交；提交为包含本文的 META-3G 修复提交，唯一注释恢复标签由 `recovery/META-3G-KEYLESS-SECTIONS/*` 指向。保留 dev2 工作区，不合并、不推送。
- 回退：以本任务 guard 产生的提交为单位回退；修改前基线见上。需要恢复设备时重新构建回退版本并覆盖安装，不清数据。
- 下一步：交付本任务的本地提交与恢复标签，无剩余实施步骤。
