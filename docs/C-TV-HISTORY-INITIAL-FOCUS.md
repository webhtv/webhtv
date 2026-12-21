# C-TV-HISTORY-INITIAL-FOCUS — TV 历史页首次显示聚焦第一条

## Recovery anchor

- 目标：TV 历史页首次呈现非空记录时，若 RecyclerView 尚无条目焦点，把焦点交给第一条；后续刷新不得把用户从“删除 / 上报”按钮或当前条目上抢走。
- 范围：仅 leanback 的 HistoryActivity 与其回归契约；不改手机历史页、列表排序、删除、空态、焦点环或返回导航。
- 本地基线：dev1 @ c66c14d3c5fdbe90f4d5cd88406d10cc72728da3。实现分支：feat/tv-history-initial-focus。原子实现提交：d1ac784bb8ff164e7577d393c9fd32b19e76dc19。
- 唯一上游来源：Silent1566/webhtv PR #583 commit 4ec15e42339d32a6fdf378376da45f3b13f8a8f3（parent 82871935552f67f8297229272542867e9481e2f1）；最终已审 head 56201b65372369c7b62e7d5e9817f7087877a83b，base 3f469e2fe51716c2068a13b9d48f61de34a89e0d。该 hunk 在最终 head 中未再改动。
- 保护预存未跟踪路径：.scratch-goal/；app/src/main/java/com/fongmi/android/tv/server/process/ProxyChunkedResponsePolicy.java；app/src/test/java/com/fongmi/android/tv/server/process/ProxyChunkedResponsePolicyTest.java。
- 回滚：单原子提交可直接 revert；无偏好、数据库、API、二进制或迁移。
- 状态：实现完成并通过定向 TV source-contract 测试和 Leanback Java 编译；已随 PR #583 选定功能合入本地 dev1，不推送。dev1 集成提交 bbfa4affc75a7062f93a345609f3b5df5325851a；恢复标签 recovery/C-PR583-DEV1-INTEGRATION/20261204193900-bbfa4affc75a。
- RED：新测试在旧实现上按预期失败（缺少 initialHistoryFocusHandled 状态）。
- GREEN：TvStateSurfaceContractTest 10 tests / 0 failures / 0 errors / 0 skipped；编译任务 compileLeanbackArm64_v8aDebugJavaWithJavac 在该 test task 中成功执行；git diff --check 通过。
- 设备边界：本环境连接的 5557（SM-N9700）和 5561（HD1910）均为手机，未提供 TV-capable D-pad 设备；没有声称真机遥控验证或 Before/After 截图。无布局/样式改动。
- 下一动作：TV 遥控实机验证仍待真实 TV-capable 设备；无需改动源码或重跑当前定向测试。

## 决策问题 / 最佳实践

决策问题：初次显示列表无条目焦点时，是否应把遥控器焦点交给首条历史；同时如何避免 AsyncListDiffer 后续刷新把焦点从按钮或现有条目上夺回？

### 证据（访问日：2026-12-04）

| 来源 / 等级 | 事实 | 适用性、限制与决策影响 |
| --- | --- | --- |
| PR #583 精确源码 A：commit 4ec15e42339d32a6fdf378376da45f3b13f8a8f3，app/src/leanback/java/com/fongmi/android/tv/ui/activity/HistoryActivity.java:107-114；parent 82871935552f67f8297229272542867e9481e2f1 | 增加无焦点时 restoreFocus(0)，但每次 getHistory 回调都执行。最终 PR head 56201b65372369c7b62e7d5e9817f7087877a83b 的该文件不含后续修补。 | 证明能力缺口与上游修复意图；该无条件 fallback 会在 recycler 无焦点的后续刷新时抢走 header 的 Delete/Report 焦点，故只移植意图、不照抄实现。 |
| 本地源码 A：HistoryActivity.java:45-50,104-145；BaseDiffAdapter.java:47-50,70-88；FocusRestorer.java:32-59 | initView 初次调用 getHistory；RefreshEvent.Type.HISTORY 也会再次调用。setItems 的回调在 AsyncListDiffer 应用新列表后触发；focusedPosition 只报告 RecyclerView 内的条目焦点；FocusRestorer 通过下一次 pre-draw 恢复焦点并支持取消。 | 关键生命周期/竞态事实；一次性状态放在 Activity 实例，且只在非空列表确认后锁定；保留现有条目身份重定位和 onStop cancel。 |
| 本地契约 A：TvStateSurfaceContractTest.java:155-187；TV-HISTORY-EMPTY-20261013.md:5-10,39-49；TV-FOCUS-SCALE-20261012.md:92-101 | 已有 TV 历史空态测试和焦点表现记录，未覆盖“首次加载无 RecyclerView 焦点时落到第一项”及“后续刷新不得夺焦”。 | 使用同一 testLeanback source-contract 测试方式；不需要改空态/卡片缩放/焦点环。 |
| 官方平台 A：Android TV navigation, https://developer.android.com/training/tv/get-started/navigation （已阅读完整导航主体，2026-12-04） | TV 主要用 D-pad；方向键在可聚焦项间移动；平台指导要求应用启动后及空闲恢复时始终有可立即操作的焦点项，列表应能被 D-pad 导航。 | 直接适用 TV 首次进入体验；不规定 HistoryActivity 的具体回调写法，故用本地生命周期确定一次性范围。 |
| 维护者 discussion / 额外 issue / revert / follow-up | 本轮未发现针对该 hunk 的独立评审、问题或后续修复；最终 PR 源码仍保留无条件 restoreFocus(0)。 | 与精确源码一致；没有更高优先级反证。 |
| 成熟相关实现 | 本地 FocusRestorer、HistoryActivity 的既有焦点重定位，以及 TV 列表 UI 的 Android 系统导航 | 已是项目建立的实现标准；本次仅接入一次初始焦点，不新增通用框架。 |
| 论文、性能基准、技术博客/现场报告 | 不适用：是一次性 UI 焦点选择，不是算法、性能、渲染或设备兼容主张；设备真实 D-pad 验收单独记录。 | 不据此作性能结论。 |

### 当前行为 / 调用链

- HistoryActivity.initView() 在布局创建后首次调用 getHistory()；页面还绑定 deleteButton 与 reportButton，RecyclerView 在布局中位于这两个可聚焦按钮之后。
- getHistory() 先记录 focusedPosition 及当时的 History 对象，再 submit History.getForDisplay()；BaseDiffAdapter 将 callback 放在 AsyncListDiffer 应用新列表后运行。
- 有既存条目焦点时，当前 reposition(focused, position) 会按 History 身份维持刷新后的焦点；没有焦点时当前代码不操作焦点，窗口/布局默认焦点因此落在更早的 Delete/Report 控件。
- RefreshEvent.HISTORY 会再次 getHistory；保留原始焦点恢复分支是行为合同。FocusRestorer 在 onStop、返回和长按路径上已有 cancel，调用不得替换/绕过。

### 方案比较与选择

| 方案 | 优缺点 | 决策 |
| --- | --- | --- |
| 不变更 | 对用户没有焦点夺回风险；但进入记录列表后先聚焦删除/上报，用户需额外按方向键才能操作第一条记录，违反 Android TV “立即可操作焦点”指引。 | 不选 |
| 原样 upstream | 一次性改变少；每次 getHistory 回调中只要没有条目焦点就 restoreFocus(0)，即使焦点在 Delete/Report、来源刷新或从 report 页面回来也抢焦点。 | 不直接移植，行为范围过宽 |
| WebHTV 窄适配（选定） | 新增一个 Activity 生命周期一次性状态；有条目焦点则保留当前位置并标记焦点已建立；首个非空结果没有条目焦点时只 restoreFocus(0) 一次；空结果不标记，等首个非空列表。后续无焦点刷新不抢用户焦点。 | 选定 |

## 实施与验收

- 修改路径：leanback HistoryActivity.java；testLeanback 中现有 TvStateSurfaceContractTest.java；本任务唯一记录及 2026-08-20 任务索引。
- 实施顺序（已完成）：新增 source-contract 测试并观察红灯；最小加入一次性状态；绿灯后运行整个 TvStateSurfaceContractTest 与 Leanback ARM64 Debug Java compile。
- 验收：非空列表第一次应用且 RecyclerView 无条目焦点 → restoreFocus(0) 恰一次；已有条目焦点 → 沿用 focused history/reposition 分支；空结果不标记“初次已处理”；第一次后 list refresh/用户焦点在 Delete/Report → 不调用 fallback；不改变列表重排、删除的 nextPosition、空态、手动焦点恢复及取消机制。
- UI/性能：不改布局、样式、焦点环、字符串或默认参数，无包体/性能改善主张。重点风险是首次恢复和异步 diff 回调相遇；由 one-shot state 与已有 pre-draw helper 管理。设备实测若没有 TV-capable target，就明确留为未验收，不能用手机 D-pad 冒充遥控器验证。
- 回滚：revert 此任务一个提交；没有用户数据或迁移需要恢复。
- 状态：实现与验收已完成，保留原子提交并随 C-PR583-DEV1-INTEGRATION 本地合入；未推送。
