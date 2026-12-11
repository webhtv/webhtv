# META-D1 — 手机详情页操作区与评论对齐

## 范围与批准
- 用户指出《十万狂花入梦来》详情的评论缩进及播放下五个按钮过密，允许「更多」或拆位，明确不要自动换行。选择手机窄屏独立详情在原位保留换源、收藏、追更，匹配、外观移入「更多」。立即播放、现有主题和播放逻辑不变，TV 与原融合播放器不重排。
- dev2 / fe7cd0332e8258da4c9b5d9e5f6beb80876b8985；标准 guard META-D1-DETAIL-POLISH：仅独立详情 Activity、布局、该功能双语资源和本文。META-3P 活跃记录归档，其 19 个 dirty paths 由新 guard 保护；不得混提。恢复上一任务需重新启动 guard，按其归档清单精确采用原任务文件。

## 设计依据（2026-12-07）
- [Apple HIG Layout](https://developer.apple.com/design/human-interface-guidelines/layout) 与 [Buttons](https://developer.apple.com/design/human-interface-guidelines/buttons)，本地 apple-design 的 Apple 原文快照，官方一级：以对齐引导扫读，主要动作在视觉上更突出，页面宽度不应改变能力；移动触控尺寸按跨平台译法用 Android 48dp。无意复制 iOS 控件、材质或动画。
- Android [Menus](https://developer.android.com/develop/ui/views/components/menus#PopupMenu) 与 AndroidX AppCompat PopupMenu 为官方控件及实现依据：锚定弹层放同一区域的次要动作，使用原生菜单语义和 Back 关闭。AndroidX 已由现有应用引入，无新依赖。
- 本地一手：`activity_tmdb_detail.xml`:395–514 五个等权次动作紧挨主按钮；:870–911 评论与演员在同一容器，但 `MetadataCommentsView`:61 额外加了横向 12dp padding；`TmdbDetailActivity`:952–974 已有匹配/手动分季/主题回调，:2236–2249 已有主题可见性门槛。保留这些语义和大屏焦点，不改复用组件。
- 不修改会继续拥挤，原样照搬 iOS 组件破坏 Android 主题与反馈，换行是用户已排除的选择；窄屏原生「更多」多一次点击，但保留可发现的完整入口。仓库已有同类详情评论焦点/几何测试；无需引入上游 PR、第三方模板、跑分或交互文献（这是对现有标准控件的一处接线，没有新协议或性能假设）。

## 验收与回滚
- 以同设备、视口、主题验证前后：窄屏播放保持主层级，四项同排且无截断（中/英，常规字号）、触控区域达标；菜单可关可选，匹配、手动分季、浅深主题都保留；评论标题、分类条与演员主创同起点。TV 保持原入口，使用焦点键验证或明确缺失的证据。
- 回滚仅还原该任务 commit / 五个路径，不触及 person page。固定样本和线上真人物验收分开，均不得互相替代。

## 审查
- `detail-code-review` run1/3：ready，无具体缺陷。逐项核对 matching/season/theme 原回调相同、季菜单条件等于原对话框条件、fullscreen/inlinePiP/systemPiP 门槛、异步追更状态与可见性刷新、主题两态和仅手机评论去内缩；没有改文件或跑设备。
- Lead 独立检查最终 Java/XML/双语资源 diff；最终 theme-context 和 following-state 静态回归断言、scoped `git diff --check` 通过。独立阅读最终手机/TV日志、手机前后/双主题菜单/英文状态截图和TV同场景前后截图；再直接运行手机仪器测试，`lead-acceptance.log`为`OK (1 test)`，13.968s。

## 过程记录
- 11:58 CST：4 个生产文件已修改，静态 RED（新增按钮/菜单/宿主内缩尚不存在）→ GREEN（XML、四项无换行与48dp、三个原回调、双语资源、手机独有评论对齐）通过；未提交。Lead 复核发现全屏/PiP 可见性需要保持原门槛，已改为 showMobileButton 再构建验证。
- 12:14 CST：独立设备复核已取得同场景 Before/After：手机四项76×48dp（原五项约59×42dp）、评论额外12dp→0；TV 五项与12dp保持。真实菜单打开/Back关闭、主题1→2→1、手动季入口和原匹配回调通过；精确恢复隔离包原偏好。
- 两项证据驱动返修：真实英文未追更状态 Add to following 为285px>228px/ellipsis5，窄屏改用已有 Follow/追更，Following/已追更及非窄屏保留原样；菜单原继承全局浅色、与详情深色不符，改用随 lightTheme 的 Material3 Light/Dark ContextThemeWrapper。首项菜单截图曾截半，是入场动画尚未结束，测试改为等待稳定而非修改菜单。
- detail-visual-proof run1/3完成基线、缺陷发现与最终复核；它只写`/tmp/webhtv-meta-d1`，生产只读。最终结论见下。
- 旁路事实（不属于排版通过证据）：新片名真实人物探针在 TV `leanback-live-before.log` 为 OK(1 test)，实际豆瓣李宏毅简介429字/37部作品、原始 Ref/Resource/Query 保持且返回原详情。Mobile 停在 home/currentCID 初始化前置条件，`mobile-live-before.log` FAIL；不改变其源配置，不将 TV 结果当作双端验收。

## 最终验收与证据（2026-12-07）
- 手机1080×1920、density480（360dp宽）。五项约59×42dp→四项76×48dp，不换行。实际追更两态：追更78px、已追更117px、Follow114px、Following168px，均小于228px可用宽，单行/ellipsis0，选中状态通过。评论额外横向12dp→0，评论与演员容器同为x48px。
- 最终Mobile/Leanback arm64 main+AndroidTest离线增量构建`BUILD SUCCESSFUL in 43s`；phone `OK (1 test)`12.483s、TV `OK (1 test)`4.011s。深色菜单炭黑浅字、浅色菜单浅底深字；Back不退出详情，原主题回调1→2→1，手动季入口有条件出现并可打开原对话框，匹配菜单分发至原回调（不宣称网络匹配成功）。隔离包原主题偏好精确恢复。
- TV1920×1080仍五项、More GONE、评论12dp；前后actions截图SHA256同为`2914d74d3b53de2698443b202c64b6b42d30caa39342a1edcc2978b6fe84426f`。未额外重跑TV焦点键导航；布局、监听和焦点结构未变，接受同像/几何回归证据。
- 审查风险处理：全屏/PiP保留showMobileButton门槛；真实英文未追更状态截断、深色详情菜单错用浅色均已修复并复测；截图入场动画问题已改为等待稳定。没有遗留已知的本任务缺陷。
- 证据根`/tmp/webhtv-meta-d1/`：`build-final-seam.log`、`phone-proof-accepted.log`、`tv-proof-accepted.log`、`lead-acceptance.log`、`phone-geometry-accepted.log`/`tv-geometry-accepted.log`（最后START段）、`final-device-proof.log`。临时仪器不加入生产源码。
- 匹配截图在`captures/{phone,tv}/files/`：`d1-{before,after}-{phone,tv}-zh-dark-{actions,comments}.png`；双主题菜单`captures/phone/files/d1-after-phone-zh-{dark,light}-menu.png`；真实追更两态`captures/phone/files/d1-after-phone-{zh,en}-real-{add,followed}-actions.png`。使用files下已校正父容器可见性的基线，不用早期未显示评论截图。
- 最终main APK SHA256：Mobile `26af767a9596736adc2afd4d95feedcb4440208c0e6565aab8a9879b2ae20aa0`；TV `a57ca5ab1436722bd59eb37f92dc868bde978ecebe0f490d55fdfacc4d2bd309`。仅在192.168.50.3:5555/:5557对meta3ephone/meta3etv隔离包install -r；未触碰正式包、未清数据或改源。
- 复现构建：`ANDROID_HOME=/home/maple/android-sdk bash ./gradlew --offline -I /tmp/webhtv-meta-d1/probe.gradle :app:assembleMobileArm64_v8aDebug :app:assembleLeanbackArm64_v8aDebug :app:assembleMobileArm64_v8aDebugAndroidTest :app:assembleLeanbackArm64_v8aDebugAndroidTest`，再运行`bash /tmp/webhtv-meta-d1/run-final-proof.sh`。
- Lead独立验收命令：`/home/maple/android-sdk/platform-tools/adb -s 192.168.50.3:5555 shell am instrument -w -r -e phase after -e class com.fongmi.android.tv.ui.activity.CompactDetailProbe com.silent.android.webhtv.meta3ephone.test/androidx.test.runner.AndroidJUnitRunner`。

## Recovery anchor
- 本任务Lead验收通过；仅4个生产路径与本文交由guard原子提交并建立本地恢复标签，不推送。commit/tag以guard回执及本文所属提交为准，不为回填哈希另开文档提交。
- 静态RED→GREEN、双端构建、同场景视觉、原生菜单、真实双语追更状态、Lead独立手机测试均通过。两个复核子任务均run1/3完成，未修改生产；本会话未记录子代理路由白名单。
- META-3P的19个原dirty paths未纳入本任务；其Mobile真实人物页验收仍有初始化前置阻塞。回滚为revert本任务原子提交。
- 下一步：交付本次提交及本地恢复标签；未经新请求不扩展工作。
