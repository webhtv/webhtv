# TV 配置重建诊断（2026-12-02）

## 目标与安全范围

只增加 Leanback 生命周期诊断，不改详情加载、主动重建、系统配置处理、方向选择、播放或手机端行为。原始证据是日志 09:09:55—09:11:01 出现 21 次 TMDB 详情启动和 21 次 configuration-change 销毁；未见致命崩溃。它证明了反复重建，不能单独证明某个系统配置变更原因。

- 分支基线：`dev3` / `22bf05dbca06d54a66ad273e51aa83e388913893`。
- `task_guard` 保护 276 个既有脏路径；只修改 TV `BaseActivity`、同目录 helper、对应 Leanback 测试与本文件。
- 用现有 `SpiderDebug` 导出通道、SYSTEM（“内核设备”）类别记录；关闭日志或未选择类别时不采集堆栈。日志仅含有限类名/方法名/行号及短语言标签，不包含 Intent、剧名、站点、媒体 ID、URI、凭据。配置对象先复制，绝不改平台回调实参。

## 验证证据

- 测试优先：生产改动前 `ActivityRecreationDiagnosticsTest` 6 项中 5 项按预期因缺少诊断日志失败，1 项日志关闭测试通过。
- 首轮补丁：11 项中 9 项通过；新增边界测试抓到两项缺陷：主题刷新调用绕过子类 `recreate()` 虚分派、历史配置缺失时误报零差异。已保留虚分派，并在基线缺失时输出 `unknown`。
- 最终 Leanback 聚焦测试：`ActivityRecreationDiagnosticsTest` 8 项通过，0 failures/errors；既有 `CustomWallViewStartupTest` 3 项通过，0 failures/errors。
- ARMv7 诊断包构建：`:app:assembleLeanbackArmeabi_v7aRelease -PfastRelease=true` 退出成功。产物 `app/build/outputs/apk/leanbackArmeabi_v7a/release/leanback-armeabi_v7a-config-diag.apk`（约 146 MB），package `com.silent.android.webhtv`，版本 `5.6.0` / `560`，ABI `armeabi-v7a`。`apksigner verify` 通过；签名 SHA-256 `95e4b2e7043f82a052bebfe1bd44a4a6df3eb383f2d01688144d60e27cff7e4d` 与本地旧 ARMv7 APK 相同。未读取用户电视已安装版本的签名；若安装提示签名冲突，不要卸载或清除原应用数据。文件 SHA-256：`42D22675B7764742D76919D08BE1551A9A7D571207FED7FEE3A4C78E5824C427`。
- 这只是诊断包，未在用户真实电视复现；本次**不声称闪屏已修复**。

## 真实设备复测

在完整日志捕获打开、SYSTEM 类别已选中的情况下，用此包复现，再导出包含 `activity-config` 的完整诊断日志。

同一活动的 `instance` 标识可串起生命周期：

- `event=recreate-request`：`reason=refresh.THEME/UI_SCALE/LANGUAGE` 是对应刷新事件，`reason=direct` 是别的代码直接调用；`caller` 的有限类名/方法名/行号用于定位调用方。
- `event=destroy`：`platformMask` 展开 Android 提供的配置变化位；`resourceDiff` 对比快照；`explicitRequests` / `lastRequest` 显示本应用主动请求。
- `event=orientation-request` 记录请求的 `from` / `to` 和调用方。`event=configuration-changed` 记录资源配置的前后快照与差异。

掩码为空、资源差异为空时不要推断“系统配置已确认”或猜测方向/焦点问题；把销毁前后相邻完整事件一起对齐。

## Recovery anchor

目标：只补足证据链，不改变 TV UI/播放行为。
当前：8 项诊断测试、3 项壁纸回归通过；ARMv7 fast-release 诊断包与本地旧包签名一致；提交及恢复点以 task guard 完成记录和 Git 为准。
文件：TV BaseActivity、局部诊断 helper、对应 Leanback 测试及本文；保护范围外文件未改。
风险：闪屏实际触发原因仍须用户设备新日志确认。
下一步：在电视打开调试日志和“内核设备”类别，复现 10—20 秒并立即导出新日志。
