# C-TV-VOD-CONTROLLER：对齐 FongMi VOD 请求与结果协调（首阶段）

- 用户决定：按本分支惯例从 FongMi/TV 合入，以长期上游同步优先；目标 webhtv/webhtv:Silent1566。另一个 dev2 工作区仅参考，不读取或搬运其未提交候选。
- 冻结基线：`1da5e48154e5e8dd19d73d4939cd9268dda7a7e5`，与 public Silent1566 分支头相同；原工作树 `app/.cxx/` 保持不动。沿用 `9e070fe66b1bc9083a20b754e0bb772eaa1d80ac` 的隔离专题模式。
- 对齐两端的前台异步播放请求，不迁 Live、播放器构造、历史存储、失败回退、E-SP14、依赖或制品。换核直接请求和后台预载不在此阶段；改动不改变播放键、线路别名、源结果内容及现有错误回退。

## 证据与取舍（2026-11-28，UTC+8）

| 来源 | 结论和处置 |
| --- | --- |
| A — FongMi/TV [`163214c47820bb2ed65043f35272224cd01745ca`](https://github.com/FongMi/TV/commit/163214c47820bb2ed65043f35272224cd01745ca) | 引入完整控制器，21 文件；两端 Activity、ViewModel 周边高度耦合，整笔不合。 |
| A — FongMi/TV [`f803adce0bfffebd05a2115a126aa3334ae99a11`](https://github.com/FongMi/TV/commit/f803adce0bfffebd05a2115a126aa3334ae99a11) | 47 文件 Live/VOD 共同重构。采纳显式的请求及结果身份契约，不接管 Live 或整个 ViewModel。 |
| A — FongMi/TV [`2112cb48cf6570818ac578df011925a0a3494369`](https://github.com/FongMi/TV/commit/2112cb48cf6570818ac578df011925a0a3494369)，同版本 `playback/{PlaybackResult,vod/VodPlayRequest,vod/VodPlaybackController}.java` | 拷贝结果信封；保留请求字段和控制器的 `requestPlayer/applyPlayback` 职责。按本地线路覆盖和已进入主线程待处理队列的回调语义适配；上游预载和剩余控制方法另列。 |
| A — WebHTV `SiteViewModel.execute`、双端 `VideoActivity.getPlayer/setPlayer/onNewIntent` | 解析已有串行执行器；旧请求任务编号只在工作线程校验，`LiveData.postValue` 投递后换集仍可应用旧结果。保留当前失败对象、解析超时和 UI 行为；在主线程最后一步校验请求实例，不能只比较站点/线路/集三元组（同一集会重复请求）。 |
| A — AndroidX [`LiveData.postValue`](https://developer.android.com/reference/androidx/lifecycle/LiveData#postValue(T)) | 这是投递主线程任务，不是立即设置值。主线程校验和交付同一动作，比在 worker 校验后再异步投递更贴合归属约束。 |

不改：保留当前上游补丁难以定位的结构以及交付竞态。整并：带入大规模界面/Live 改造，可能覆盖本地回退与历史。采用窄结构迁移：请求身份、结果交付先形成共享模块，原播放器、所有权接口、缓存/代理、权限、ABI 和包体输入不变。没有涉及新的算法或性能宣称；未以论文或不相关的设备测速替代仓库竞态回归。后续以上游真实 follow-up 是否能主要改共享控制器评估同步价值。

## 验收与回滚

JVM 定向测试覆盖同一集重复请求、迟到结果、重复交付、退场后的失效；双端真实 Gradle 编译；独立审查 Play 路径的 serial/timeout/错误结果、服务未就绪缓存、切换详情意图与重入。回滚按基线/专题原子提交；无第三方制品。

- 隔离专题为 upstream/vod-controller-20261128，工作树 F:/wvod；项目内长路径工作树因 Windows 第三方 Maven 文件名过长未完成检出，短路径已正常建立。
- 基线已编译的 Result.class + JUnit 定向编译先因缺少请求信封、请求类型和协调器失败；移植后同样 classpath 的两个用例通过。首次 Mobile Gradle 通过（测试开始前已应用首版候选，不把该次称为红测）。
- 第 1 轮审查后保留三字符串入口（兼容双端和现有测试），补空结果早退、旧条目失效、Leanback 新意图重开详情请求；第 2 轮后两端同时清空待应用详情和播放结果，并在真正主线程派发详情时校验任务编号。已有的非详情结果投递语义保持原状。

## 最终验收（2026-11-28，UTC+8）

- 最后一轮复核确认：双端切换身份前清空旧详情与播放器缓存；详情成功和失败都在真正派发时再次校验请求。没有开放的必修项。
- 最终工作树运行 Mobile 和 Leanback ARM64 离线 Gradle 定向编译及单测：Mobile 请求协调 2 例；Leanback 请求协调 2 例、TV seek 归属 5 例、弹幕/真实 Activity 请求归属 22 例；共 31 例，失败、错误、跳过均为 0。没有运行设备播放或性能测试。
- 合入边界：仅请求与结果交付首阶段。完整 FongMi 控制器的选集、失败回退和历史协调及 E-SP14 均不包含在这次合入。

**Recovery anchor：** 通过最终双端回归和审查，专题在本地合回 Silent1566；以任务护栏的 C-TV-VOD-CONTROLLER-merge 恢复标签定位，必要时对该 merge 执行 git revert -m 1。不推送。后续单独评估上游控制器的选集/回退阶段。