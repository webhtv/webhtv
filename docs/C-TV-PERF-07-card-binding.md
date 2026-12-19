# C-TV-PERF-07 — 电视卡片复用点击与长按回调

## Recovery anchor

- 目标：列表、圆形、矩形电视卡片在同一个 Holder 重绑时不再创建新的点击/长按回调。保持当前条目的点击和长按返回结果、绑定顺序、焦点、布局和图片/Glide 生命周期。
- dev4 基线 `a0be2a93808c01c899452c9b04ab92f46be68f5f`；守卫 `C-TV-PERF-07-card-bind`。允许 `BaseVodHolder`、三个 TV `Vod*Holder`、`VodPresenterClickReuseTest`、本任务文档与索引，无其他初始脏路径。
- 2026-11-30 09:42 CST，预计 09:54–10:02。先写真实 Presenter 的测试，在原实现复现；只修回调所有权，定向 ARMv7 测试通过后审查并本地提交/建标签，疏漏或回归时不关闭本阶段。
- 红灯证据：原实现的 `threeCardStylesReuseHandlersAcrossBindsAndRecycling` 确实因 `list click allocated again` 失败（`red-tv32-final.log`），不是环境问题。Windows 上的 Conscrypt 缺失只通过该 UI 用例既有惯例 `@ConscryptMode(OFF)` 处理；不修改产品 TLS。另一个用例的无父容器长按回退在夹具中补上真实父容器，保留返回值与解绑断言。
- 实现及验收通过：共用 Holder 在首次构造分配一对回调，绑定时重挂同一对并更新当前条目，回收时先清条目、再执行原 Glide 清理；ARMv7 两个定向用例通过，覆盖各三种样式。
- 唯一下一动作：封存可回退的优化；若继续查遥控慢帧，沿 C-TV-PERF-04 用同场景跟踪主线程、渲染和图片阶段的帧内开销，不能由回调计数推断帧率。

## 依据与选择

- 本地 07 基线 `VodPresenter.java:52–67` 分派三个 Holder；`VodListHolder.java:24–36`、`VodOvalHolder.java:30–40`、`VodRectHolder.java:30–46` 的每次内容绑定均新建两个捕获当前 `Vod` 的回调，回收只清 Glide，回调仍持有旧条目。HomeActivity、CollectFragment、TypeFragment 用同一 Presenter。C-TV-PERF-04 实测各轮 85 次绑定，只能证明该路径频繁，不能把整体慢帧归因于回调。
- [Android RecyclerView.Adapter](https://developer.android.com/reference/androidx/recyclerview/widget/RecyclerView.Adapter#onBindViewHolder(VH,int))（2026-11-30，官方 B）明确区分绑定条目和可能变动的位置、允许回收释放旧资源。本次分派绑定对象，不记住 adapter position，解绑后不向旧条目分派。
- [FongMi/TV VodPresenter](https://github.com/FongMi/TV/blob/e296b5905ddb2ba34914f55c205b8cfb92279bc6/app/src/leanback/java/com/fongmi/android/tv/ui/presenter/VodPresenter.java#L50-L68)（2026-11-30，固定源码 A）同样将绑定/解绑委托给 Holder；已有等价实现，不移植上游 Presenter。AndroidX 既有 1.2.0 生命周期保持；此处不修改依赖、算法、协议或性能阈值，无对应的上游候选 PR、论文或 ABI 问题。
- 保持原状最保守，但 `B` 次绑定会创建 `2×B` 个回调。只在 Holder 构造时挂接会改变首绑/重绑时对其他监听器的覆盖顺序，不采用。选用每 Holder 一对回调，继续在原绑定位置挂接、回收时清引用；`H` 个 Holder 最多 `2×H` 个回调，不增加全局缓存，不改布局/样式、不动图像请求和释放。
- 验收：真实三种 Presenter Holder 的直接重绑及回收再绑后，两个监听器身份保持；点击/长按只分派当前对象，保留长按 true/false，回收不分派旧对象，并保留重绑对回调挂接的优先级。ARMv7 Robolectric 定向验证，`git diff --check`。不声称已提升实际帧率或完成真机对照；回退本地独立提交。

## 验收结果（2026-11-30）

- 旧版定向测试获得真实分配红灯：同一个列表 Holder 第二次绑定的点击回调对象与第一次不同。早先的 `Shadows.shadowOf` SDK 重载以及 Windows `conscrypt_jni` 均为测试适配问题，不记为业务失败。
- `./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.presenter.VodPresenterClickReuseTest --offline --console=plain`：构建成功（1m32s）；2/2 测试、无失败/错误/跳过。两项分别覆盖列表、圆形、矩形；直接重绑及回收再绑之后身份相同，点击/长按对象和长按返回值正确，重绑能重新挂接回调，解绑后不触发旧对象。证据在 `F:/temp/webhtv-tvperf/card-stage-tv32/{red-tv32-final.log,green-tv32.log}`。
- Lead 复核主代码差异与 `git diff --check`：没有改点击回调挂接顺序、卡片资源与尺寸、页面焦点或图片路径。此轮不安装 APK、不操作任何设备或设置。用本地 `recovery/C-TV-PERF-07-card-bind/` 标签定位回退单元。
