# C-TV-PERF-36 — 用徽标记录比较替代字符串签名

## 范围与决策

- L1 / quick-fix，Lead直接执行，运行1/3；dev4基线 8f0a2800f1410a6574170cbefcbd477e4f60d112。只修改 PlayerOsdController.java、新增 PlayerOsdMediaBadgeReuseTest.java、本文；task_guard锁定此三文件。原有C16文档及upstream合并评估两份脏文件受保护，不编辑/暂存。无依赖、设备、播放参数或设置迁移变更。
- 原路径 PlayerOsdController.java:498–529 每次可见徽标绑定均创建StringBuilder，将有序的group/plate/text拼成签名String再比较。稳定时已有“不重建子视图”保护，本项不将这个既有行为重新算作优化。
- MediaBadgeResolver.java:92–97 的MediaBadge为不可变record(text, group, plate)，:110–123每次新建并按确定顺序返回列表。直接List.equals包含顺序和全部字段，避免为了变化检测而序列化；原解析、位置计算和createMediaBadge均保留。
- 实施：用当前一份已呈现的resolver列表替代字符串缓存；相等不重建，变化则保存新列表并重建；三条原清空签名路径改为List.of()（禁用/非全屏或无player、空结果、renderMediaBadgesOnly关闭）。不复制列表，不修改其内容，不缓存输入媒体数据。每次仍读取最新媒体、音轨、URL和title。
- 代价/边界：缓存保留当前一份列表和record，而非原拼接String；不会累积历史列表，也不持有额外Format/player对象。Resolver本来就为本次解析新建此列表；仅controller保留它，后续不修改。不是整个resolver的零分配方案。
- 排除保留签名Builder的方案：仍要产生签名String且仍有分隔符碰撞；排除只按Format引用缓存：会错过音轨/标题等变化。不改解析规则、展示顺序、牌图、样式、位置、遥控或API。

## 计划与实际进度

- 2026-12-01 08:47 CST（UTC+8）锁定范围，预计08:58–09:03；实际09:11完成Lead验收。延迟来自首个构建8分18秒及夹具codec字段遗漏的诊断；已在超时后停止可选工作，不重复启动在途构建，只完成本任务红绿与闭合。
- 原始测试夹具只设置sample MIME却预期编码徽标；生产resolver看codec字段，因此正确输出4枚而非预期5枚。已仅在夹具补齐avc1.640028；初轮c36-red.log/xml的数量失败不作为优化证据，初轮Before图亦非最终比较依据。
- 测试设计纠偏：不再以不存在的私有Builder字段为红灯；正常路径走真实resolver，针对不同合法record序列的签名碰撞仅在该测试替代resolver输出，直接断言真实子视图和文本。真实Controller/createMediaBadge/Flexbox布局没有被替代。

## 实施与验收证据

- 有效旧实现红灯：c36-red-corrected.log/xml，6项中5项通过，唯一失败为不同合法record列表被相同分隔符签名误判相等，期望2个新徽标实际保留1个旧徽标；无错误/跳过，用时1分01秒。记录是测试构造的接口边界反例，不宣称线上片源触发过此问题。
- 最终定向命令：./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdMediaBadgeReuseTest --tests com.fongmi.android.tv.player.MediaBadgeResolverTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdTextColorBindingTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdClockBindingTest --tests com.fongmi.android.tv.setting.PlayerDisplaySettingSyncTest --offline --console=plain。
- 最终1分36秒退出0：本轮开始后生成的5份新鲜XML，新徽标8、resolver27、颜色4、时钟7、屏显14，共60/60通过，失败/错误/跳过0。证据c36-green-acceptance.log及green-TEST-*.xml。成功后不重复运行。
- 新徽标8项覆盖：稳定6次追加绑定不重建且共7次读取最新视频；分辨率/帧率/码率/容器变化后重建一次；禁用再开；记录签名碰撞；顺序改变；空列表后恢复；同文字但group/plate变化；控制层/常驻/非全屏/无player和renderMediaBadgesOnly关闭后的清空恢复。
- 同Theme_App、1280×720、同5枚徽标的c36-before-corrected.png与c36-after.png完整PNG SHA-256相同：9a3d39244e685f6e8785c09eba7b31987e2bcab5ea59d43a8498fc7609bff496。Lead已查看修正后Before，After全文件一致；这是Robolectric渲染，不是电视设备截图。
- Lead审查最终diff：只有缓存字段类型、三个清空点和序列化比较替换；resolver/位置/createMediaBadge不变。git diff --check通过。夹具数量/私有字段测试问题已纠正；缓存失效、顺序及全字段比较风险均经行为验证，无未处理产品缺陷。
- 收益严格按删除的构造路径描述：每次可见非空徽标绑定不再创建签名StringBuilder与签名String；原resolver列表/record及变化时的View仍照常创建。没有测量总分配量、CPU、实际布局帧数、帧率、功耗或整机提速，不能外推净减少两个总对象或逐帧收益。
- 仓外证据目录 F:/temp/webhtv-tvperf/badge-content-stage/。未独立打包/安装APK、操作设备或设置；不推送。

## Recovery anchor

- C36运行1/3，最终60/60、同场景图像相同和Lead最终diff验收均完成，只待task_guard本地原子闭合。
- 当前任务文件仅PlayerOsdController.java、PlayerOsdMediaBadgeReuseTest.java及本文；原有两份脏文档不归本任务。
- 回退为独立revert本任务提交；本地提交和annotated恢复标签以task_guard finish成功输出为闭合凭证，不推送。
- 唯一下一动作：task_guard finish原子提交和创建恢复标签，不重跑已通过的回归。
