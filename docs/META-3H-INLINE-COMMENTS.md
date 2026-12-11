# META-3H — Android 页内豆瓣评论

## 结论与边界

2026-12-06 批准：手机像 PC 一样在详情内切换短评/影评并显式分页；电视每类直接显示最多 3 条摘要，「查看更多」打开原完整面板的对应分类。完整影评仍为摘要及原文链接。不新增排序、全文阅读、播放路径依赖或身份匹配规则；现有 Key、设置和绑定不改，不 push。补入手机共享头部与直接受影响的回归用例也已获批准。

## 设计证据（2026-12-06）

| 来源与版本 | 等级 | 影响与限制 |
| --- | --- | --- |
| [Android TV 导航](https://developer.android.com/training/tv/get-started/navigation)、[焦点指南](https://developer.android.com/design/ui/tv/guides/styles/focus-system)，当日在线版 | A，平台文档 | 遥控器方向键、可见焦点、Back 回到来源；不能把触屏交互直接移植到 TV。 |
| apple-design HIG Loading / Modality / Lists，当前安装版 | A，平台文档 | 明示等待、失败与空状态，内容优先；以渐进披露限制弹层范围，不照搬 iOS 外观。TV 采用 Android 遥控规范。 |
| PC `cc682e11907ffb5ed799be7cee1912348d4906c7`，`apps/desktop-flutter/lib/ui/{browse_pages,detail_comments_section,detail_reviews_section}.dart` | A，项目源码 | 单一外层滚动、独立分页、首次打开影评时加载；不复制短评为空隐藏两类入口的缺陷。 |
| Android `43b58b6e645afa566665b70a76a84e47395496fa`，`MetadataDetailContent.load`、`MetadataRepository.resolveCommentsIdentity`、`MetadataCommentsDialog` | A，项目源码；B，电视本地复现 | 聚合预览把匹配/请求错误折叠为空；面板独立请求，实机为「未找到已确认的豆瓣匹配」。不等于豆瓣返回零条。具体哪个条件未满足尚未证实。 |

无外部合并候选、协议/依赖/ABI 变更；平台设计指南、成熟项目实现和设备复现足以区分方案，无需用非平台评测或上游 PR 推断焦点。保持现状不能解决状态丢失；原样复制 PC 会引入空态、滚动和 TV 焦点问题；选窄适配，共享详情会话内的状态与分页，评论与图片、人物加载分开。匹配动作仍走现有人工流程。

## 接口与验收

- 详情会话持有同一评论控制器；初始短评在当前元数据解析后加载，影评惰性加载。图集/人物聚合保持独立。切资源、配置、绑定或关闭后旧结果不得回填；同一页不得重复请求。
- 手机：两类常驻；正文/作者可读；显式分页/重试。电视：每类最多 3 条、原面板从同类别进入；D-pad 可横切类目和上下进出，异步更新不抢焦点，Back 回来源。
- 不把取消、无确认身份、请求失败、被过滤或 total > 0 的矛盾空页标成真正无评论；分页失败保留已读条目并从原始偏移重试。
- 先做变体单元/接线断言，再在隔离包和 192.168.50.3:5557 实测。Before：本机 `/tmp/webhtv-comments-review-G6fj51/{tv-current,tv-comment-settled}.png`（1920×1080）；未改生产设置。不能获得等价 Before 的新场景标明差异。
- 原子提交并由任务保护创建注释恢复标签。回退使用该提交的 revert，不改既有绑定或缓存格式。

## 实现与验收记录（2026-12-06）

- 会话统一持有 `MetadataCommentsController` / `MetadataCommentsState`，页内与完整面板复用分类缓存及请求；照片/人物不再被评论请求阻塞。短评自动、影评惰性加载，资源/绑定/配置变化丢弃旧结果；按原始偏移分页、去重及错误保留已读内容。
- 手机保留短评和长评摘要分类及显式加载更多；TV 每类最多三条，更多面板进入当前分类，实际遥控器从 crew 向下进入、左右切换、上下逐项到更多、Back 回来源及异步不夺焦均通过。
- 聚焦 110 个不同测试最终全部通过：首轮 109/110，失败来自 REVIEW 夹具 rawCount=1 却提供两条；按真实仓库约束修正夹具后 controller 8 项定向重跑全通过，未改仓库校验。证据：`/tmp/webhtv-meta3h/unit-results-first/`、`unit-controller-fixed.log`、`accepted-unit-results.json`。
- 两个 flavor 的应用及 androidTest 隔离构建通过（ARM64 单 ABI）：`device-build-fixed.log`。正式 APK 未安装或覆盖。电视两入口与手机两入口均通过；手机第二入口首次在测试首页启动超时，单独进程重跑成功，未更改应用逻辑。日志：`device-leanback.log`、`device-mobile.log`、`device-mobile-standalone.log`；均位于 `/tmp/webhtv-meta3h/`。
- TV 取景初版未滚到评论区，未当作视觉通过；夹具等待布局、通过实际 DOWN 进入评论后对齐取景，最终 `device-tv-capture-{native,standalone}.log` 均通过。Lead 已查看 `leanback/{native,standalone}-inline-comments.png` 及对应面板、`mobile/{native,standalone}-inline-comments.png`。原片 Before 与离线受控 fixture 不同，故 fixture 明确为 **After-only**，不声称同场景视觉对比或原片在线数据成功。
- apple-design 审查落点：内容优先与单一外层滚动；分类不随空状态消失；正文、作者/日期/评分、原文动作分层；48dp 操作目标；TV 高对比焦点、渐进披露及回到来源。现有深色主题保留，不移植 iOS 外观。分页失败、未确认匹配、禁用、过滤与真正空结果不再统一折叠为空。
- 正式包 24 项受保护设置（含 1 项绑定）前后 XML SHA-256 全等，证据 `protection-result.txt`；Key/偏好/匹配严格度未改。设备仅 192.168.50.3:5557，物理 1920×1080 / density 280 已恢复，无覆盖值。
- 分工运行：UI 3/3、面板 2/3、夹具 3/3，core reviewer 1/3 无阻断；夹具具体编译/数据与取景修正由 Lead 依第三轮后的任务级 fallback 接续。Lead 已审最终差异并完成运行/视觉验收。审查发现的问题均在提交前修复验证，无已知新增未处置缺陷；原片匹配根因仍未证实，按已批准边界保留人工匹配入口，不猜测 Key 或零评论。本 Session 未记录子代理模型 allowlist，未声称逐任务授权路由。

## Recovery anchor

目标与已批准范围完成；分支 dev2，基线 43b58b6e645afa566665b70a76a84e47395496fa，初始无脏路径。实现、聚焦测试、双 flavor 隔离构建、两设备形态/两入口运行、视觉审查与正式设置保护均已验收。任务内文件为共享状态/控制器、会话/面板/页内视图、三类详情 host、直接测试/字符串和本文档，未改仓库匹配/持久化接口。所有发现的构建/夹具和取景问题已在证据链中闭环；不承诺未证实的原片匹配根因已解决。下一步：task_guard finish 原子提交并创建唯一注释本地恢复标签，不 push；回退使用该任务提交的 revert，保留原设置/绑定。
