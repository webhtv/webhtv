# C145 · dev1（同步 origin/beta 后）合并 Silent1566 最新 10 项增量提交（2026-12-14）

## Recovery anchor

- 目标：在 `dev1` 快进同步 `origin/beta@ce58d239f79517045bb3537e6c390fc92ef76dda`（已完整包含 `C143` 在线字幕搜索/MPV 动态热挂与 `C144` 字幕统一重构）后，仅语义合入 `upstream/Silent1566@42c5d4f98a229f6448f02a2fd99d3e948e75a3cb` 相对共同祖先 `19e651dca42ef8a9fd5fcc5cce953efb3e798f24` 的 **10 个真正增量提交**，绝不重复改动 `beta` 已统一的字幕体系；经治理/不变式检查、catvod + 双端 ARM64 编译与定向回归、独立复审、5561 模拟器实机复测后在本地双父提交并打恢复标签，不推送。
- 基线：第一父 `ce58d239f79517045bb3537e6c390fc92ef76dda`（`dev1` 快进自 `origin/beta`）；共同祖先 `19e651dca42ef8a9fd5fcc5cce953efb3e798f24`；目标第二父 `42c5d4f98a229f6448f02a2fd99d3e948e75a3cb`；初始脏路径 0 个。
- 范围：task_guard `C145-upstream-sync-silent1566`（mode `upstream`，scope：`app`、`catvod`、`quickjs`、`docs`、`scripts`、`.codex`、`.github`、`.gitignore`、`AGENTS.md`、`webhome-devkit`）；不改 native assets、Media3/MPV locks、Room schemas，也不改 `C143`/`C144` 已统一的字幕搜索/服务入口。
- 方案比较：`no change` 缺少点播目录/显式选集、播放服务生命周期及 `#151` 恢复修复、爬虫加载器懒初始化/所有权隔离与本地 404/deflate 修复；盲目覆盖则会破坏 `beta` 的 `AGENTS.md` 精简结构、本地 HistoryResume/短剧队列/TMDB/WebHome/ActionCardHelper 与双端既有生命周期保护。采用保留双父的窄语义合并：治理文件合并 `HEAD` 精简主文与 `upstream` Rule-to-Enforcement Table，代码冲突逐块保留双方合同。
- 回滚：`git revert -m 1 <C145-merge-commit>`；恢复标签 `recovery/C145-upstream-sync-silent1566/<timestamp>`。
- 当前状态：32 处冲突全部语义解决，独立复审与边界自查缺陷全部闭环，治理/不变式脚本、`catvod` + 双端 ARM64 编译与 443/443 定向回归全绿，5561 模拟器实机原位安装（SHA-256 一致）验证通过；即将在 `C145-upstream-sync-silent1566` 守卫内完成本地双父合并提交与恢复标签，不推送。可通过 `git log --merges --grep=C145` 与 `git tag -l "recovery/C145-upstream-sync-silent1566/*"` 定位。
- 下一步：无（本地双父提交与恢复标签完成后结束任务）。

## Silent1566 10 项增量提交台账（19e651dca..42c5d4f98）

| 完整 commit ID | 来源内容 | 处置 |
|---|---|---|
| `6bd82bf27d3877a9a32af9efc48532c02e7d05a0` | 点播目录筛选、显式选集、相对封面、按站首页刷新与通知封面请求头 | 语义合入（保留 dev1 HistoryResume/短剧/TMDB/WebHome/ActionCardHelper 与单剧倍速保护，并修复 type-3 畸形首页、`@` 封面路径、`playId` 通知回跳） |
| `265e29f8f6d5a092728eb59c0b5f31ba29b5083c` | 播放服务生命周期激活闸门与媒体浏览重绑恢复 | 语义合入（保留 dev1 pinned session key/sameSession 与 B 退出 A 重夺归属 `onReclaim`） |
| `e06be4b406cce9601f4fb7be5f6e04593056e1b9` | 爬虫加载器所有权与清理隔离、本地源缺失 404 与 deflate 响应回收 | 语义合入（保留本地 Jar/JS/Py 扩展与日志诊断，整合所有权隔离与清理） |
| `22a82427025f79b82c3f0c179a574b47409ac1b5` | `.gitignore` 忽略 `.cxx/` | 直接合入 |
| `13f5a290580c1ec52b298dde4afe16cbd98a6279` | `task_guard.sh` 支持显式声明 gitignored 文件 | 语义合入（同时保留 dev1 已删除文件 `git update-index --remove` 分支） |
| `8b12774010dd3dcd7d02095ad102568cf869d98f` | `BaseLoader` 懒初始化 Python 与 QuickJS 运行时 | 语义合入 |
| `61dabb5b5bc8a324da524332d6e07b9f32bc4ca4` | 去重共享 `PlaybackLifecycleOwnershipTest` 至 `app/src/test` | 语义合入（保留共享单份 + 补充 B 退出 A 重夺回归） |
| `4faa8f0dddd0ab1aa6bced23f4c44172f2110116` | CI 仓库不变式脚本、skill mirror 同步与 AGENTS 规则表 | 语义合入（保留 beta 精简 AGENTS.md 主体并附上 Rule-to-Enforcement Table，确保 `check_governance.sh` 与 `check_repo_invariants.py` 全过） |
| `19d5cf62cd67411cc530f4f47fe872e12f00aefc` | 播放重建恢复实时视频尺寸与 owner 播放状态（#151） | 语义合入 |
| `42c5d4f98a229f6448f02a2fd99d3e948e75a3cb` | 守护恢复后的回调与 ended 状态（#151） | 语义合入 |

## 复审整改与最终验收证据（2026-12-15 01:41 CST）

- **字幕零重复确认**：`dev1` 已先快进同步 `origin/beta@ce58d239f79517045bb3537e6c390fc92ef76dda`（含 `C143`/`C144` 统一字幕服务），本合并 `git diff --cached --name-only` 未改动任何字幕搜索/服务代码。
- **独立复审与子代理自查发现并闭环的 5 项缺陷**：
  1. **高 — Mobile `VideoActivity.start(Activity, String, Vod, String)` 传参错位**：修正为 12 参重载（补齐 `wallPic = null`），确保 `item.getPlayId()` 传入 `playId` 而非 `searchKeyword`，并在 `VodExplicitEpisodeMobileTest` 补源码断言。
  2. **高 — Mobile `VideoActivity.onItemClick(Episode)` 误吞显式 `playId` 播放**：`else if` 补齐 `!mPendingExplicitEpisodeHistoryMatch &&`，并在 `showMissingEpisodeError` 补齐 `isOwner()` 守卫、`invalidatePlayerContent()`、短剧与字幕会话清理。
  3. **高 — `BaseLoader` 丢弃 `beta` 串行清理与 `retiringKeys` 活跃键保留**：在保持 `OwnerSet` 懒初始化 Python/QuickJS（不提前构造运行时）且兼容 `Task.execute` 调度的前提下，恢复清理串行队列与退休中 `activePluginKeys()` 快照追踪。
  4. **高 — `PlaybackActivity` 返回释放窗口与通知重放 `playId`**：`onPause()` 在 `isFinishing()` 时提前释放 binding owner 与导航回调，保障 A 在 B `onDestroy()` 前回到前台重夺归属并触发 `onReclaim()`；`buildSessionIntent()` 移除 `playId`；`SiteApi.parseSpiderHomeResult` 防护 type-3 畸形非空首页；`ImgUtil` 仅在真实请求头指令处截断以保护含 `@` 的封面文件名。
  5. **测试适配（零削弱断言）**：按 `SpiderRegistry`/`OwnerSet`/SDK 27 NATIVE/`VOD_CORE`/8-arg `TypeFragment.newInstance` 适配既有反射与提取测试，并新增 B 退出 A 重夺 `onReclaim()`、type-3 畸形首页、`movie@2x.jpg@Referer=...`、`EpisodePositionCache` 显式集绕过与 `start(Vod)` 传参断言。
- **离线构建与自动化验收**：
  - 治理与仓库不变式：`bash .codex/scripts/check_governance.sh` PASS；`python3 scripts/check_repo_invariants.py` PASS。
  - 编译与单测（日志 `app/build/c145-verified.log`）：`catvod` **1 类 / 8 项** + Leanback **29 类 / 247 项** + Mobile **26 类 / 188 项**，合计 **443/443 全绿**（0 失败 / 0 错误 / 0 跳过）；双端 ARM64 Debug 编译与 Mobile Debug APK 打包 `BUILD SUCCESSFUL`。
- **5561 模拟器实机复测（`192.168.50.3:5561`，HD1910 / Android 9 / ARM64）**：
  - 分阶段 `adb push` + `pm install -r` 原位安装成功，本地与设备 `/data/app/.../base.apk` SHA-256 完全一致：`4e63f5206b6858edb88f6c50869a14eef39b56818733859bbfd30a4e046258eb`。
  - 冷启动加载真实站源「玩偶哥哥[盘]」分类栏与筛选入口正常（`app/build/reports/c145-5561/01-home-c145.png`），播放设置页正常显示 `C144` 统一字幕服务「已启用 6 项」（`02-player-settings-c145.png`）；HTTP 网关 `/action?do=refresh&type=home&siteKey=nonexistent` HTTP 200、`/action?do=refresh&type=category` HTTP 200、`/file/nonexistent_c145_probe.txt` HTTP 404；进程 PID `21227` 全程零崩溃（`CRASHES=NONE`）。
- **未测范围**：未连接真机做公网视频/MPV 热挂播放与 Leanback TV 安装实测；仅本地闭合提交，不推送。
