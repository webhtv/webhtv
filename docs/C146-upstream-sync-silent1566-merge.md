# C146 · dev1 合并 upstream/Silent1566 最新改动（调试日志升级、应用内日志中心/悬浮窗与验证治理，2026-12-15）

## Recovery anchor

- 目标：将 `https://github.com/webhtv/webhtv/tree/Silent1566`（`upstream/Silent1566@5c84181bf9fda3e4657e2151bf1e7d2f44a3a164`）相对共同祖先 `42c5d4f98a229f6448f02a2fd99d3e948e75a3cb` 的 **4 项增量提交（含 1 个上游合并提交）** 以双父语义合并方式合入 `dev1@7d73ae5771474857e4dcf73b88b39565eeb8ddf8`，完整保留 `dev1` 的主题 token 体系、AI 日志诊断、崩溃会话（`CrashActivity`/`CrashLogSession`）、`SpiderDebug` 清理快路径、`App` 生命周期/插件宿主与 Gradle Version Catalog 依赖声明；在 `C146-upstream-sync-silent1566` 守卫内本地双父提交并打恢复标签，不推送。
- 允许路径：`.github`、`AGENTS.md`、`app`、`catvod`、`docs`、`scripts`（`task_guard`：`C146-upstream-sync-silent1566`，mode `upstream`）；受保护的既有脏路径：0 个；本地时间：`2026-12-15 11:37 CST (+0800)`；预计耗时：10–15 分钟。
- 方案比较：
  1. `no change`：缺少上游默认开启的有界轮转调试日志、应用内日志中心（实时查看/筛选/搜索/导出/15 分钟局域网授权二维码）、可拖拽悬浮按钮、按需详细播放诊断开关（非 verbose 跳过 DV7 P8.1 逐帧 NAL 统计），以及测试源集依赖校验与 `run_logged_check.py`。
  2. 盲目覆盖（直接采用 `theirs`）：会破坏 `dev1` 的 `check_repo_invariants.py`（上游正则未识别 `app/build.gradle` 中的 `libs.androidx.test.*` Version Catalog 别名）、破坏 `UiStyleSourceTest`/`DialogForegroundTokenTest`/`check_ui_tokens.py` 及深色模式可读性（上游新弹窗/布局/drawable 含 `ThemeOverlay_WebHTV_LightDialog`、裸 `AlertDialog.Builder` 与硬编码 `#202124`/`#5F6368` 等浅色十六进制色）、丢失 `DebugLogs` 的 `/debug/diagnose`（AI 诊断）、崩溃会话横幅与回到顶部按钮、导致 `CrashActivity` 局域网日志 URL 被 403 拦截、并使 `beginCrashSession()` 在首次安装（默认开启）时误判为临时内存会话。
  3. 窄语义双父合并（采用）：保留双父提交历史，完整合入上游功能与测试，并在 5 个集成缝隙做最小 WebHTV 适配：（a）`check_repo_invariants.py` 支持解析 `gradle/libs.versions.toml` 别名并补单测；（b）`DebugLogStore.beginCrashSession()` 复用 `resolveStartupEnabled` 并补单测；（c）`SpiderDebug` 保留 `addCleaned` 快路径并叠加 `logcatMirror` 守卫；（d）`DebugLogs` 保留 `/debug/diagnose`/崩溃会话/`ai-*`/`#topBtn`，将 `/debug/diagnose` 纳入局域网授权保护同时对 `DebugLogStore.isCrashSession()` 放行并补合同测试；（e）`DebugLogDialog`/`DebugLogAdapter`/`DebugLogFloatingView` 及新增 XML/drawable 全面改为 `WebHtvAlertDialogBuilder`、`ThemeController.current()` 与 `@color/webhtv_color_*` 语义 token。
- 回滚：`git revert -m 1 <C146-merge-commit>`；恢复标签 `recovery/C146-upstream-sync-silent1566/<timestamp>`。
- 当前状态：6 处冲突全部语义解决，5 处集成缝隙适配并补齐回归测试；治理/不变式/Python 单测/UI token 门禁全绿，`catvod` + 双端定向单测 **267/267 全绿**，Mobile + Leanback ARM64 Debug APK 均构建成功，5561 真机/模拟器（Mobile ARM64 Debug，SHA-256 一致）完成实机可视化、悬浮球收缩/展开与局域网 403/回环 200 验收且零崩溃；即将在 `C146-upstream-sync-silent1566` 守卫内本地双父提交并打恢复标签，不推送。
- 下一步：无（本地双父提交与恢复标签完成后结束任务）。

## upstream/Silent1566 增量提交台账（42c5d4f98..5c84181bf）

| 完整 commit ID | 来源内容 | 处置 |
|---|---|---|
| `1980a4a4d0c151e7f8e9e0b24ab9021ea02ca9a9` | 治理：校验测试源集依赖并拦截仪器测试缺失导入 | 语义合入：扩展 `check_test_framework_dependencies` 解析 `gradle/libs.versions.toml` 别名并在 `test_agent_verification.py` 补正反单测 |
| `53ee59f6694d9b86dffbda3d300f3dc58b0549b7` | 治理：新增日志验证运行器 `run_logged_check.py` 与仪器日志校验 | 直接合入 |
| `98057fe7a6af10a0b45264435857c52116b5ab89` | `feat(debug)`: 默认开启有界轮转日志、应用内日志中心、15 分钟局域网授权、按需 verbose 诊断 | 语义合入：适配 `WebHtvAlertDialogBuilder`/`ThemeController`/语义 token；保留 `/debug/diagnose`、崩溃会话、`ai-*`、`#topBtn`；保护 `/debug/diagnose` 并对崩溃会话放行；对齐 `beginCrashSession()` 与 `SpiderDebug.addCleaned` |
| `588b17e20582102546f98cd26b2030e1ccf5ced4` | `feat(debug)`: 应用内可拖拽贴边悬浮日志按钮 | 语义合入：`App` 保留插件宿主/生命周期守卫并叠加悬浮窗回调；`DebugLogFloatingView`/`shape_debug_log_floating.xml` 适配语义 token |
| `5c84181bf9fda3e4657e2151bf1e7d2f44a3a164` | 上游合并提交（整合上述 4 项） | 作为本次双父合并第二父 |

## 最终验收证据（2026-12-15 12:20 CST）

- **静态治理、不变式与 UI Token 门禁**：
  - `bash .codex/scripts/check_governance.sh`：`OK: governance checks passed`。
  - `python3 scripts/check_repo_invariants.py`：`PASS: all repository invariants satisfied (skill mirror, flavor test dedup, test classpaths, .cxx gitignore)`。
  - `python3 -m unittest discover -s scripts/tests -p 'test_agent_verification.py' -v`：**14/14 PASS**（含新增 Version Catalog 别名解析正反用例）。
  - `python3 scripts/check_ui_tokens.py`：`UI_TOKEN_STATUS PASS`（`layouts=435 hex_layouts=3 drawables=587 hex_drawables=6 legacy=0 contrast_failures=0`；本次新增 2 个 layout 与 4 个 drawable 均 0 硬编码十六进制色）。
  - `git diff --check` 无空白异常，所有变更文件 0 残留冲突标记。
- **Gradle 单测与双端 ARM64 Debug 构建（日志 `app/build/c146-verified.log`）**：
  - `:catvod:testDebugUnitTest`：**15 类 / 94 项 PASS**（含 `DebugLogStorePolicyTest`）。
  - `:app:testMobileArm64_v8aDebugUnitTest`（定向 14 类）：**82/82 PASS**（含 5 个 `ui.debug.*`、`DebugLogsPageTest`、`CrashLogWiringTest`、`CrashLogTextTest`、`DialogForegroundTokenTest`、`ThemeContractTest`、`AiSubtitleTranslationServiceTest`、`SiteNameIntegrationSourceTest`、`ManagePageQrContractTest`、`MobileSettingsErrorContractTest`）。
  - `:app:testLeanbackArm64_v8aDebugUnitTest`（定向 14 类）：**91/91 PASS**（含上述共享类 + `TvErrorStateContractTest`）。
  - 合计 **267/267 全绿**（0 失败 / 0 错误 / 0 跳过）。
  - `:app:assembleMobileArm64_v8aDebug` 与 `:app:assembleLeanbackArm64_v8aDebug` 均 `BUILD SUCCESSFUL`。
- **5561 实机/模拟器验收（`192.168.50.3:5561`，HD1910 / Android 9 / 1920x1080，Mobile ARM64 Debug）**：
  - `adb push` + `pm install -r -t` 原位安装成功，本地与设备 APK SHA-256 一致：`9fdbdf9c087af780f26aa0901545725222a36cbfd1eee49adef3e2647e8931b2`。
  - 冷启动 PID `25343`；端口 `9979` 回环 `/debug/logs` HTTP `200`（含 `AI诊断`、`topBtn`、`调试日志`）、回环 `/debug/diagnose` HTTP `200`；非回环局域网地址 `172.16.1.4:9979` 未授权访问 `/debug/logs` 与 `/debug/diagnose` 均返回 HTTP `403 Forbidden`。
  - 视觉与交互闭环（深色模式下所有文案/卡片/徽章/按钮高对比度可读）：增强功能页「调试日志」摘要显示 `记录中 · 13805 KB`（`03-enhance-bottom.png`）-> 点击打开应用内日志中心（`04-log-center.png`）-> 点击「悬浮球」缩放为贴边悬浮按钮（`05-floating-bubble.png`）-> 点击悬浮按钮重新展开并切换「导出与局域网」页（`06-reexpanded-export.png`）；全程 `CRASHES=NONE`。
- **顺带发现的既有无关失败（按 AGENTS.md §2 仅报告不越界修改）**：
  - `ThemeBaseWiringTest.darkGlassSheetsUseAConstantLightForeground` 失败于未触碰文件 `dialog_danmaku.xml`（`app:tint="@color/white_90"`）。
  - `UiStyleSourceTest.legacyDialogNamesRemainAliasesOnly` 失败于未触碰文件 `WebDavSyncDialog.java`（仍引用 `ThemeOverlay_WebHTV_LightDialog`）。
  - `UiStyleSourceTest.dialogAndSettingLayoutsUseSemanticColors` 失败于未触碰文件 `dialog_subtitle_sources.xml`（含固定业务色）。
- **未测范围**：未连接 Leanback TV 真机实测与真实崩溃进程 `:error_activity` 端到端演练；仅本地双父闭合提交与恢复标签，不推送。