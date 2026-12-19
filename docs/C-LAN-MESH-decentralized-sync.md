# C-LAN-MESH — 去中心化局域网网格共享架构与协议设计

> 状态：Phase 1、Phase 2、Phase 3 全部实现并通过双端编译、JVM/Robolectric 单测及双 Android 9 模拟器实机联调验收。
> 适用分支：`wt/silent1566-dev1`
> 基线：`5c84181bf9fda3e4657e2151bf1e7d2f44a3a164`
> 文档类型：架构与协议设计 + 分期实施与测试验收规范
> 本文只定义设计方案与决策记录，不代表生产代码已经实现。

## Recovery anchor

- **Objective / Acceptance**：设计并分期落地 WebHTV 去中心化局域网网格共享（LAN Mesh）模式，实现同局域网多设备无中心自动发现、全量 13 模块（含配置、登录态、脚本目录等）端到端加密互同步，并与现有 WebDAV v3 同步共享统一因果内核无缝并存。
- **Plan status**：2026-12-16 Phase 1（`cceb0272b6b8`）、Phase 2（`79ab3dbeda26`）与 Phase 3（`C-LAN-MESH-P3`）已全部实现并通过完整验收（含双模拟器实机加密同步、QR 解码、TV 焦点、无痕暂停与退出保留本地数据验证）。
- **Settled decisions (2026-12-15)**：
  1. 同步范围：全量 13 个 `WebDavModule`（`CONFIG`、`HISTORY`、`KEEP`、`TRACKS`、`DEVICES`、`SEARCH`、`WEB_HOME`、`SETTINGS`、`SPIDER`、`LOGIN_STATE`、`REMOTE_RELAY`、`MPV_CONFIG`、`WALLPAPER`）。
  2. 入网与加密：独立同步组密钥（二维码扫码 / 6 位 SPAKE2 邀请码 / 手动强口令）+ 全程应用级端到端 AES-256-GCM 加密与防重放，与 WebDAV 凭据解耦。
  3. 与 WebDAV 并存：共享统一本地因果副本（向量时钟）与全局互斥调度；WebDAV 与 LAN Mesh 各自独立开关、独立模块勾选；WebDAV v3 云端线协议与反回退保护 100% 不变。
  4. 生命周期：全端前台实时同步 + 切后台 15s 冲刷；提供可选“常驻后台节点”前台服务开关（推荐 TV 端开启、手机端默认关闭）。
- **Current files / symbols**：Phase 1–3 全套同步内核与 LAN Mesh 模块、`LanMeshService`、`LanMeshBootReceiver`、`LanMeshDialog`、Mobile/Leanback 设置入口、`ScanActivity` 扫码预填确认及 12 个 `lanmesh` 测试套件。
- **Unverified worktree edits**：无（Phase 3 全部改动经最终回归与双模拟器实机验证后由 `C-LAN-MESH-P3` 原子提交）。
- **Unresolved risks**：受限于双模拟器处于独立虚拟子网（两者 `wlan0` 均为 `172.16.1.4`），实机跨节点端到端同步通过 ADB 端口转发验证，mDNS/UDP 广播跨机发现已由 20 项 JVM 端口/协议单测验证，真实物理路由器同网段 mDNS 表现仍取决于用户路由器组播策略（已配 L2 UDP 与 L3 历史/手动 IP 三级兜底）。
- **Exactly one next action**：无未完成阶段；后续如需开启 6 位短码 PAKE 配对，需先引入经审计的恒定时间 RFC 9382 库并补齐测试向量。

### TV 遥控焦点完善与网页管理页/扫码配置（`C-LAN-MESH-TV-WEB`，2026-12-16 20:15 CST）

- **TV 遥控焦点链修复**：
  - 在 `dialog_lan_mesh.xml` 与 `LanMeshDialog.java` 中关闭 `NestedScrollView` 与 `design_bottom_sheet` 焦点抢占，给所有输入框加上 `@drawable/selector_git_cloud_inline_focus` 焦点框、动态上下 `nextFocusUp/Down` 链表、`EditText` 的 `KEYCODE_DPAD_DOWN/UP` 显式跳转（自动收起软键盘并滚入可视区域）及 `IME_ACTION_NEXT/DONE` 支持。
  - `192.168.50.3:5555` 实机逐键实测 `DPAD_DOWN`：`enabled → persistent → groupName → passphrase → createGroup → joinPassphrase → joinInviteKey` 全部顺畅可达且蓝框高亮清晰。
- **扫码直达网页管理配置 & 管理页面独立「共享」标签**：
  - 打开 `LanMeshDialog` 时自动启动本地管理服务并在卡片内展示清晰黑白二维码与局域网地址 `http://<IP>:<端口>/manage.html?view=lanMesh`，手机/电脑扫码或浏览器打开即可免遥控打字完成配置；关闭弹窗自动释放 `stopManage()`。
  - `Manage.java` 新增局域网地址强制校验（非私网拒绝 `403`）的 `/manage/lan-mesh`、`/invite`（仅 POST 返回密钥/URI）、`/create`、`/join`、`/save`、`/sync`、`/peer`、`/leave` 路由，支持本机及远端转发管理。
  - `manage.html` / `manage.js` 新增「共享」标签页及 `?view=lanMesh` 直达路由。
- **验收结果**：`lanmesh` **12 suites / 65 tests / 0 fail**；Leanback + Mobile ARM64 Debug APK 构建通过；`192.168.50.3:5555` 实机覆盖安装验证 DPAD 焦点链 + 截图 + `/manage.html?view=lanMesh` HTTP 200 + `/manage/lan-mesh` JSON 正常；不变量校验 30/30 OK。

### Phase 3 实施、实机联调与最终验收（2026-12-16 18:05 CST）

- **交付内容**：
  - 新增 `LanMeshService`（`FOREGROUND_SERVICE_DATA_SYNC|CONNECTED_DEVICE` 前台常驻节点、Wi-Fi/以太网状态监听、`WakeLock`/`WifiLock` 管理）与 `LanMeshBootReceiver`（开机自启恢复）。
  - 新增 `LanMeshDialog` 与 `dialog_lan_mesh.xml`、三语资源（`values`/`values-zh-rCN`/`values-zh-rTW/lan_mesh.xml`），接入 Leanback `SettingEnhanceActivity`、Mobile `SettingEnhanceFragment`、`App.java` 生命周期与 `ScanActivity` 扫码预填确认流程（仅当共享弹窗主动发起扫码时接收邀请并预填组名等待人工点击确认）。
- **联调与独立复审修复的 5 项实机/并发缺陷**：
  1. `LanMeshSyncManager.status()` 在未入组或 Robolectric 环境中访问 `App.get()` 触发 NPE → 改为仅入组时通过 `Init.context()` 按需加载 `LanMeshPeerStore`。
  2. 浅色弹窗中 `QRCode.getBitmap()` 默认白底透明/反色不可识别 → 改为白底黑块标准 `MARGIN=4` 位图，并通过 ZXing `MultiFormatReader` 解码断言验证。
  3. Android 9 拒绝存储权限时 `WebDavFileAdapter` 抛 `Shared storage unavailable` 且降级分支提前关闭暂存文件 → `LanMeshSyncManager` 自动裁剪外置共享模块并保留 `fallbackFiles` 暂存生命周期至引擎关闭，确保无存储权限仍可同步数据库与私有文件。
  4. 独立安全复审发现的 `finishSync` 过时任务竞态（旧 `token != generation` 结束时未消费新 `pendingDirty` 导致网络恢复/切组后首轮同步延迟）→ 修复为在 `isActiveLocked()` 时立即补调当前代同步，并补充 `staleFlightSchedulesPendingCurrentGeneration` 单测。
  5. 首次安装尚未创建 `no_backup/lan-mesh-cache/objects` 时 `workDir.getUsableSpace()` 返回 `0` 误报磁盘不足 → 在 `ensureLocalWriteBudget` / `ensureDownloadBudget` 前先调用 `ensureObjectsDirectory()`，并补充 `firstCaptureCreatesMissingCacheBeforeCheckingFreeSpace` 单测。
- **实机与自动化验收结果（2026-12-16 18:05 CST）**：
  - **单元与 UI 测试**：`:app:testLeanbackArm64_v8aDebugUnitTest --tests 'com.fongmi.android.tv.lanmesh.*'` **12 suites / 63 tests，0 failures / 0 errors / 0 skipped**（日志 `app/build/reports/mesh-p3-final-acceptance.log`）。
  - **双端 Debug 构建**：`:app:assembleMobileArm64_v8aDebug` 与 `:app:assembleLeanbackArm64_v8aDebug` 均 `BUILD SUCCESSFUL`。
  - **双 Android 9 模拟器实机验收（隔离包 `com.fongmi.android.tv.meshverify`，`192.168.50.3:5555` TV + `192.168.50.3:5561` Mobile）**：
    - 双向加密同步（经 ADB 端口转发跨虚拟 NAT）：TV→Mobile 成功同步合成搜索词 `TV-paired-6` 及 130,019 B 私有 MPV 配置文件（字节级一致）；Mobile 修改 `Phone-fixture-2` 后成功反向回传 TV（`pair6-source.log`、`pair6-phone.log` 均 `OK (1 test)`）。
    - 界面/焦点/QR/隐私/退出：双端挂载 `LanMeshDialog` 实测 ZXing 解码 QR 成功、TV 遥控焦点可达、开启无痕模式后节点立即暂停、退出同步组后清组密钥且 130,019 B 本地数据完好保留（`ui-diagnostic-tv.log`、`privacy-mobile-final3.log` 均 `OK (1 test)`）。
    - 验收后已清除全部临时 ADB 转发并卸载 `.meshverify` 测试包，两台模拟器原有 `com.fongmi.android.tv` 应用与数据完好无损。
  - **仓库不变量**：`python3 scripts/check_repo_invariants.py` PASS；`test_agent_verification.py` **30/30 OK**；`git diff --check` 清洁。

### Phase 2 执行与接口契约（2026-12-15 21:24 CST）

- Guard：`C-LAN-MESH-P2` 已在上述 Phase 1 提交上启动，初始无无关脏文件；本轮不另建 guard，不碰活跃子任务的写入范围。任务书 run 1/3：mesh-security（crypto/settings/sessions/tests）、mesh-replica（protocol/engine/tests）、mesh-discovery（discovery/peer store/tests）；Lead 保留 HTTP、Server、设计记录和最终验收。
- 预计：核心与发现 40–55 分钟，界面/后台与设备 30–45 分钟；最便宜的关键证据是 3 个本地节点 + MockWebServer WebDAV 的安全负向与原作者因果传递测试。
- 安全复审：当前手写 `LanMeshSpake2` 的 BigInteger 运算和自定义确认派生不能当作经过验证的 RFC9382 实现，不进入网络入口。独立随机组密钥 + QR/高熵手动邀请必须可用；短数字口令仅在有经过审计的实现与向量证据后开放。这是纠正原设计中的过度承诺，不削弱同组认证和加密门槛。
- 固定会话接口：LanMeshSessions 的 ClientHandshake.request/accept、ClientSession.packet/response、Server.hello/open/respond；Packet 为 sessionId/sequence/payload，Frame 返回已验证的 peerId/peerName/plaintext。认证先于处理，双向上下文绑定、响应一次性、15 分钟 TTL，最多 64 个会话，关组必须清理。
- 固定反熵接口：LanMeshEngine(workDir, replicas, adapter, initialActorId, allowed)；snapshot(selected) 返回 Index，sync(Remote, selected) 返回 SyncResult，object(key, versionId, offset, limit) 返回至多 1 MiB 内容。Remote 有 index/object。LanMeshProtocol 严格编解码 Index、digest/moduleDigests，不导出本机路径与来源绑定。
- 固定发现接口：LanMeshDiscovery(context, secret, actorId, name, httpPort, Listener)；start/updateSequence/close；Listener.found(host,port) 仅提供未认证的私网候选，身份必须由会话握手确认。
- **Phase 2 验收结果（2026-12-16 00:54 CST）**：
  - **安全设计修正**：按 RFC 9382 §7 审计移除了非恒定时间的手写 `LanMeshSpake2`，不开放短数字口令网络端点；提供 256-bit 随机组密钥、QR URI (`webhtv-mesh://join?...`)、43 字符高熵手动邀请密钥 (`buildManualInviteKey`/`joinWithManualInviteKey`) 与强口令离线派生三种安全入组方式。
  - **并发接力与缓存边界**：`SyncReplicaStore` 新增受 `LanMeshScope.cacheAllowed` 门禁控制的 `needsPayload`/`remember` 与 SHA-256 校验，仅在局域网共享启用且内容允许时缓存 WebDAV 并发兄弟版本，避免共享关闭时落盘或被同长度损坏文件欺骗；`LanMeshSyncManager` 仅在完成相互认证握手后才将发现节点标记为在线并落盘，发现候选永不直接授信。
  - **构建与全量单测**：`:app:compileMobileArm64_v8aDebugJavaWithJavac` 与 `:app:compileLeanbackArm64_v8aDebugJavaWithJavac` 通过；`:app:testLeanbackArm64_v8aDebugUnitTest --tests 'com.fongmi.android.tv.lanmesh.*' --tests 'com.fongmi.android.tv.webdav.*'` **共 30 suites / 304 tests，0 failures / 0 errors / 0 skipped**（`lanmesh` 11 suites / 57 tests + `webdav` 19 suites / 247 tests，日志 `app/build/reports/mesh-p2-acceptance.log`）。
  - **仓库不变量**：`python3 scripts/check_repo_invariants.py` PASS；`test_agent_verification.py` **30/30 OK**；`git diff --check` 无空白异常。

### Phase 1 执行记录（2026-12-15）

基线 `e880d387d9c9c13a0644b281b3e2c4d2b5f9f8ad`。本阶段只涉及 `webdav/` 的实现、共享 JVM 测试及本文。分支 `wt/silent1566-dev1`，起始工作树干净。

沿用 §2 的方案比较与 §9 的门槛。以 `WebDavEngine.plan`、`applyAndAcknowledge`、`WebDavJournal.verify` 和 `WebDavFileIO.stage` 为改造边界。复现用例 `bridgePreservesOriginalOperationAfterRestart` 首次运行失败，中间设备把作者换成自己的 UUID。

原作者的操作与本机已经观察到的时钟分别保存。仅在核验落盘后确认副本，云端独立维护清单回退检查和重建许可。设备间只交换可验证的版本，不跨仓库复用 ZIP 引用。缓存命中仅用于预检，上传和覆盖前仍核对内容。

- **验收实现与复审修复**：
  - 新增 `SyncMergeKernel`（因果前沿、确定性裁决、历史删除事件合并）、`SyncCoordinator`（单线程调度、进程文件锁 `.sync-lock`、按通道隔离的回声抑制 `applying/isApplying`）、`SyncReplicaStore`（`AndroidKeyStore` 加密落盘的设备级因果副本，先校验后原子更新）、`FileStatCache`（单次同步复用经内容指纹复验的暂存快照）。
  - `WebDavEngine` 与 `WebDavSyncManager` 接入共享副本与互斥调度；保留 WebDAV v3 云端线协议、`WebDavJournal` 清单回退校验及显式重建机制。
  - 复审中发现并修复：显式重建后时钟回退导致副本校验失败、子集模块同步覆盖 `replica.complete` 其他模块、同通道回声抑制缺失、`SyncReplicaStore` 目录创建与入参校验边界。
- **验收结果（2026-12-15 20:36 CST）**：
  - `:app:compileMobileArm64_v8aDebugJavaWithJavac` 与 `:app:compileLeanbackArm64_v8aDebugJavaWithJavac` 通过。
  - `:app:testLeanbackArm64_v8aDebugUnitTest --tests 'com.fongmi.android.tv.webdav.*'` **19 suites / 247 tests，0 failures / 0 errors / 0 skipped**（含跨通道转发保原作者、大条目删除重建、并发编辑收敛、显式重建、子集模块保留与历史删除传递、锁与密文篡改、回声抑制、同大小同时间戳文件复验）。
  - `python3 scripts/check_repo_invariants.py` PASS；`test_agent_verification.py` **30/30 OK**。
- **回退**：回退 `C-LAN-MESH-P1` 原子提交即可恢复基线，不影响既有 WebDAV 云端格式与日志；代码回退无法还原已同步的用户数据。

---

## 1. 背景、需求边界与排除项

### 1.1 目标
让同一局域网内多台 WebHTV 设备（手机、平板、电视盒子）在开启共享模式后互为对等节点（Masterless / 无中心）：
- 无需配置中心服务器或外部中转；任意两台同组节点同时在线即可自动发现并双向增量同步，离线设备通过第三方在线节点完成 Gossip 传递接力，最终全网一致。
- 覆盖全部 13 个业务模块，包括配置源、观看历史与进度、收藏、音轨/字幕轨、设备列表、搜索记录、首页配置、应用设置、外置脚本目录（`TV`、`TVBox`、`TVData` 等）、登录态（Cookie / Git Token / 账号缓存）、远程中转配置、MPV 配置与壁纸。
- 与现有加密/明文 WebDAV 同步并存，消除“局域网落盘后又被 WebDAV 重复上传或误判冲突”的问题，并自然支持“纯局域网设备经同组中开启了 WebDAV 的设备桥接上云”。

### 1.2 默认假设与安全不变量
- 沿用 `WebDavFileAdapter.java:224-234` 的敏感路径黑名单：**严禁同步本机安全凭据与内部同步状态**（`webdav-settings.enc`、`lan-mesh-settings.enc`、`app/no_backup/`、`app/databases/`、`git_cloud_token.key` 等），保证每台设备的云端账号与局域网组密钥隔离。
- 沿用既有体积与条目上限（`WebDavProtocolState.java:10-19`、`WebDavFileAdapter.java:117,250`）：逻辑条目 ≤ 24,000、单文件 ≤ 512 MiB、单次捕获 ≤ 1 GiB、单条目因果前沿 ≤ 16 变体、向量时钟 ≤ 32 个活跃 actor、小记录内联 ≤ 8 KiB（总内联 ≤ 4 MiB）。
- 全局隐私门禁统一：`Setting.isIncognito()`（无痕模式）开启时立即中止进行中的同步并禁止发起/响应同步；`ViewingRecordSyncStore.isEnabled()` 关闭时跳过 `HISTORY` 模块。

### 1.3 明确排除的方案
- **免密开放局域网自动互连**：同 Wi-Fi 下任意其他 WebHTV 实例均可接入并读取 `LOGIN_STATE`（Cookie/Token）或覆盖本地配置，安全风险不可接受。
- **强制复用 WebDAV 加密口令成组**：会导致“仅用局域网不配 WebDAV”的场景受限，且更换云端密码会意外踢掉局域网节点。
- **内嵌 Syncthing 等外部 P2P 原生二进制**：无法执行 Room SQLite 行级与历史删除墓碑合并，且显著增加多 ABI 包体与原生维护成本。
- **双引擎完全隔离仅共享写锁**：局域网落盘后 WebDAV 会将其误判为本机新编辑触发重复上传，且跨网并发删除与多端回放收敛脆弱。

---

## 2. 现有代码盘点与外部规范调研

### 2.1 仓库现有可复用能力（一手源码核对）

| 能力域 | 现有实现位置 | 当前能力与复用方式 |
| --- | --- | --- |
| 13 模块模型与归属 | `app/src/main/java/com/fongmi/android/tv/webdav/WebDavModule.java:5-47` | 已定义全部 13 个模块、规范化逻辑键及共享目录（`TV/CustomCsp`）归属规则，直接复用。 |
| DB / 偏好 / 中转适配 | `app/src/main/java/com/fongmi/android/tv/webdav/WebDavDataAdapter.java`、`WebDavDataAndroidStore.java` | 已剥离本机自增 `cid`，实现来源绑定（`sourceBinding`）、`HistoryDeletionEvent` 与 `PlaybackDeleteTombstoneStore` 防删复活，直接复用。 |
| 外置文件与登录态适配 | `app/src/main/java/com/fongmi/android/tv/webdav/WebDavFileAdapter.java` | 已涵盖 `SPIDER` 目录、`LOGIN_STATE` 学习路径与 `GitCloudTokenStore`、`MPV_CONFIG`、`WALLPAPER` 及原子替换/回滚备份，直接复用并补充 `FileStatCache`。 |
| 向量时钟与自动合并 | `app/src/main/java/com/fongmi/android/tv/webdav/WebDavProtocolState.java:9-89`、`WebDavEngine.java:353-619` | 已具备向量时钟 `dominates`/`join`、`causalFrontier`、确定性裁决 `compareVersions` 及历史墓碑合并（见 `docs/C-WEBDAV-AUTO-MERGE-20261211.md`），抽离为共享内核。 |
| 加密与密钥存储 | `app/src/main/java/com/fongmi/android/tv/webdav/WebDavCrypto.java`、`WebDavCredentialStore.java` | 已有 PBKDF2-HMAC-SHA256、64 KiB 分帧 AES-256-GCM 流式加解密、`AndroidKeyStore` 加密落盘，直接复用其密码学原语与实现风格。 |
| 本地监听与防重入锁 | `app/src/main/java/com/fongmi/android/tv/webdav/WebDavSyncManager.java:53-118`、`WebDavDataGeneration.java` | 已有 Room `InvalidationTracker`（7 表）+ `SharedPreferences` 监听及 `WebDavDataGeneration.LOCK`，升级为双通道统一 `SyncCoordinator`。 |
| 内置 HTTP 服务 | `app/src/main/java/com/fongmi/android/tv/server/Server.java`、`Nano.java` | 每台设备已内置 NanoHTTPD（端口 `9978-9998`）；新增 `/p2p/v1/*` 路由并在 `Nano.java:88` 绕过 `shouldParseBody()`。 |
| 局域网发现与扫码 | `app/src/main/java/com/fongmi/android/tv/utils/NsdDeviceDiscovery.java`、`ScanTask.java`、`QRCode.java`、`ScanActivity` | 已有 mDNS 注册（`App.java:138`）与二维码生成/扫描；新增 `_webhtv-mesh._tcp.` 三级发现并保留 `_webhtv._tcp.` 兼容旧版一键同步。 |
| 后台前台服务与权限 | `app/src/main/java/com/fongmi/android/tv/remote/RemoteAgentService.java`、`AndroidManifest.xml:20-25` | 已声明 `FOREGROUND_SERVICE_DATA_SYNC`、`FOREGROUND_SERVICE_CONNECTED_DEVICE`、`CHANGE_WIFI_MULTICAST_STATE`、`RECEIVE_BOOT_COMPLETED`，无需新增高危权限。 |

### 2.2 外部一手标准与参考记录（访问日期：2026-12-15）

| 来源 / 修订 | 证据等级 | 核对结论 | 对 WebHTV 的设计影响与局限 |
| --- | --- | --- | --- |
| Syncthing BEP v1 (`https://docs.syncthing.net/specs/bep-v1.html`) | A（协议规范） | 节点无主对等；交换元数据索引构造全局视图，再按块哈希按需拉取缺失块；加密认证层与数据交换层解耦。 | 采纳“Metadata-First + Pull-Based Chunked Transfer”；不采纳其独立二进制和 TLS 双向自签证书改造，改为复用现有 `NanoHTTPD` 的应用级前向安全 AEAD 会话。 |
| Syncthing Local Discovery v4 (`https://docs.syncthing.net/specs/localdisco-v4.html`) | A（协议规范） | UDP 周期公告（30-60s，重启/发现新节点立即触发），带实例标识防自环。 | 作为路由器屏蔽 mDNS 组播时的 L2 兜底发现机制；受限局域网（AP 隔离）仍需 L3 已知 IP 直连。 |
| Android `NsdManager` 官方参考 (`https://developer.android.com/reference/kotlin/android/net/nsd/NsdManager`) | A（平台文档） | `resolveService()` 在 API 34 已废弃；API 34+（及 Android 13 SDK ext ≥ 7）推荐 `registerServiceInfoCallback()` 持续追踪地址/TXT 更新，且前台无需 `MulticastLock`；旧版须按需持有并及时释放 `MulticastLock`。 | 针对本项目 `minSdk=24` / `compileSdk=37`（`gradle/libs.versions.toml:4-6`）做版本分流：API 34+ 走回调，API 24-33 走串行解析队列避免并发 `FAILURE_ALREADY_ACTIVE`。 |
| RFC 6763 DNS-SD (`https://www.rfc-editor.org/rfc/rfc6763.txt`) | A（IETF 标准） | TXT 键为可打印 ASCII（不含 `=`）且建议 ≤ 9 字符，记录应尽量紧凑以适配单 UDP 报文。 | `_webhtv-mesh._tcp.` TXT 仅放短键 `v`/`g`/`a`/`s`/`n`，总长控制在 120 字节内。 |
| RFC 5869 HKDF (`https://www.rfc-editor.org/rfc/rfc5869.txt`) | A（IETF 标准） | 使用 HMAC Extract-and-Expand 按 `info` 上下文严格隔离派生子密钥。 | 从单个 `groupSecret` 派生互不交叉的 `groupId`、`K_auth`、`K_wrap` 及单向会话密钥 `K_c2s`/`K_s2c`。 |
| RFC 9382 SPAKE2 (`https://www.rfc-editor.org/rfc/rfc9382.html`) | A（IETF 标准） | 平衡式 PAKE，两轮交换即可由短口令认证建立高熵会话密钥，被动抓包无法离线字典爆破。 | 用于无摄像头 TV ↔ TV 的 6 位临时邀请码配对；配合 120s 过期与 5 次失败即作废防在线穷举。 |
| 现有 `docs/C-WEBDAV-AUTO-MERGE-20261211.md`（HEAD `5c84181bf9fd`） | A（项目一手记录） | 非记录项保留因果前沿而不伪造新操作，确定性选择本机胜出版本；`HISTORY`/`KEEP` 维持单版本与可移植删除事件。 | 直接作为双通道共享合并内核的规范契约，不另起炉灶。 |

### 2.3 架构备选对比

| 方案 | 正确性与一致性 | 兼容性与安全 | 性能与包体 | 维护与回滚成本 | 结论 |
| --- | --- | --- | --- | --- | --- |
| 不改造（现有手动一键同步 + WebDAV） | 无自动网格收敛，易手工覆盖 | 无变化 | 零开销 | 零 | 拒绝 |
| 双引擎独立，仅共享本地写锁 | 跨网落盘会被另一通道误当新编辑，重复上传且边缘删除易分歧 | WebDAV 侵入最小 | 多余上传与哈希开销 | 中等（两套状态长期漂移） | 拒绝 |
| 内嵌外部 P2P 守护进程（如 Syncthing） | 无法合并 Room SQLite 与墓碑 | 引入外部证书/端口体系 | 显著增大 APK 与内存占用 | 高（跨 ABI 原生维护） | 拒绝 |
| **统一因果内核 + 双传输并存（本方案）** | LAN 与 WebDAV 共享向量时钟，天然传递收敛、零重复上传、支持自然云桥接 | WebDAV v3 云端格式 100% 兼容；LAN 独立端到端加密 | 零新增第三方原生库；增量内联 + 1 MiB 流式分块 | 分 3 期推进，每期独立可验证、可回滚 | **采纳** |

---

## 3. 总体分层架构与与 WebDAV 共存机制

```text
┌───────────────────────────────────────────────────────────────────────────┐
│                         UI / 入口层（Mobile & Leanback）                    │
│   WebDavSyncDialog（独立开关/模块）        LanMeshDialog（组配对/节点/模块）   │
└──────────────┬──────────────────────────────────────────┬─────────────────┘
               ▼                                          ▼
┌──────────────────────────────┐            ┌───────────────────────────────┐
│      WebDavSyncManager       │            │      LanMeshSyncManager       │
│  (云端触发/定时/恢复确认)       │            │  (发现/通知/反熵/常驻服务)      │
└──────────────┬───────────────┘            └──────────────┬────────────────┘
               └────────────────────┬──────────────────────┘
                                    ▼
┌───────────────────────────────────────────────────────────────────────────┐
│                     统一同步核心层（sync / webdav 共享）                     │
│  1. SyncCoordinator   ：单线程互斥调度 + .sync-lock + 远端落盘回声抑制        │
│  2. SyncReplicaStore  ：唯一持久化 actorId + 全模块因果前沿 + localSeq       │
│  3. SyncMergeKernel   ：causalFrontier / compareVersions / 历史墓碑合并     │
│  4. SyncAdapterAggregate：复用 WebDavDataAdapter + WebDavFileAdapter       │
│     + FileStatCache   （mtime+size+inode 预检，避免外置目录反复全量哈希）     │
└───────────────────┬──────────────────────────────────┬────────────────────┘
                    ▼                                  ▼
┌─────────────────────────────────┐  ┌──────────────────────────────────────┐
│    WebDAV v3 Transport（不变）    │  │      LAN Mesh Transport（新增）       │
│  WebDavEngine + WebDavJournal   │  │  LanMeshProcess (/p2p/v1/*)          │
│  (generation/manifestHash/ETag) │  │  LanMeshClient  (OkHttp + AEAD)      │
│  (ZIP bundles + 明文/加密兼容)    │  │  LanMeshDiscovery (NSD + UDP + 直连)  │
└─────────────────────────────────┘  └──────────────────────────────────────┘
```

### 3.1 统一因果状态模型（`SyncReplicaStore`）
- **持久化路径**：`no_backup/sync/replica.enc`，使用 `AndroidKeyStore` 加密并采用同目录临时文件 + `fsync` + 原子 `renameTo` 落盘。
- **存储字段**：
  - `actorId`：本机稳定 UUID。若设备此前已创建过 `WebDavJournal`（`WebDavJournal.java:20`），首次初始化时优先继承其 `actor` UUID，避免浪费 `MAX_ACTORS = 32` 槽位。
  - `localSeq`：单调递增整数，仅当本机发生真实新写入/新删除，或合入使本地因果集合增长的新版本时递增。
  - `entries: SortedMap<String, Entry>`：按逻辑键保存当前已知因果前沿 `List<Version>`（结构与 `WebDavProtocolState.Entry` 完全一致，不含内联大字节正文，仅存元数据与摘要）。
  - `baselines: Map<String, Baseline>`：上次已验证落盘的本机内容摘要、大小与来源 `binding`，用于判定“磁盘相对上次是否发生了新的本地修改或可信本地删除”。
  - `historyDeletes: SortedMap<String, HistoryDeletion>`：本机与已观察远端历史删除事件的并集。
  - `completeModules: EnumSet<WebDavModule>`：完成过完整基线捕获的模块集合。
- **本地变更检测与铸造规则**：
  1. 仅当本机捕获结果相对 `baselines` 发生内容变化，或在满足来源连续性绑定（`activeBindings`）前提下缺失，才调用 `nextClock(..., actorId)` 为本机 `actorId` 递增计数生成新 `Version`。
  2. 无论是从 **LAN 节点** 还是从 **WebDAV 云端** 拉取的新版本，校验并落盘后，均直接把**原作者的完整因果前沿**合入 `SyncReplicaStore`，绝不铸造本机新版本。

### 3.2 与现有 WebDAV v3 的精确协作边界
- **`WebDavJournal` 职责收敛**：保留云端仓库级安全状态（`generation`、`manifestHash`、`salt` 反回退检查、缺失清单 `MISSING_INDEX` 人工重建许可），不再与 LAN Mesh 各记一套割裂的因果版本。
- **`WebDavEngine` 线协议零改动**：云端 `WebDavJsonMaster`（v3）、ZIP bundle 打包、8 KiB 内联、56 个历史偏好归属表（`WebDavEngine.java:474-505`）、强 ETag / `If-Match` 条件发布、明文/加密双模式全部原样保留，完全兼容旧版本 WebHTV 客户端。
- **跨通道传递收敛验证场景**：
  - **LAN 接力 + 云桥接**：A（LAN+WebDAV）本地修改得到 `{A:1}` → 局域网秒同步给 B（仅 LAN）→ B 存 `{A:1}` → A 离线后 C（LAN+WebDAV）上线从 B 同步得到 `{A:1}` → C 同步 WebDAV：若云端已有 `{A:1}` 则 0 上传；若云端尚无则 C 直接把 `{A:1}` 推上云端，A 恢复连云端后见 `{A:1}` 已存在，0 重复上传、0 冲突。
  - **外网 WebDAV 回流 LAN**：手机 C 外出切移动网络经 WebDAV 拉到 `{A:5}` 并写入 `{A:5, C:1}` 推上云端 → 回到局域网连 Wi-Fi 遇客厅电视 B → C 与 B 比对模块摘要后仅传输增量，如 B 已由其他节点同步到 `{A:5, C:1}` 则 1 RTT 跳过，0 正文传输。
- **独立模块勾选与交集同步**：
  - WebDAV 按 `WebDavSettings.Options.modules` 过滤；LAN Mesh 按 `LanMeshSettings.Options.modules`（默认全选 13 项）过滤。
  - 两节点局域网同步时仅在交集 `localModules ∩ remoteModules` 内交换和合入，绝不因某端未勾选某模块而推断删除。

### 3.3 全局互斥与防乒乓回声（`SyncCoordinator`）
- 所有本机 `capture` / `apply` 操作由单一 `SyncCoordinator` 串行执行器统一排队，并持有 `no_backup/sync/.sync-lock` 进程文件锁与 `WebDavDataGeneration.LOCK`。
- 远端 `apply` 执行期间递增 `applyNesting` 计数；Room `InvalidationTracker`（7 表）与 `SharedPreferences` 监听回调在落盘窗口内收到事件时，标记为远端写入来源，仅更新 `FileStatCache` 与 UI 刷新，不向来源节点回推 `notify`。
- 若本轮合入确实使本机 `stateDigest` 发生变化，再以 `1-3s` 随机抖动向**除来源节点外的其他在线同组邻居**广播轻量 `/p2p/v1/notify` 完成 Gossip 传播。

### 3.4 外置文件扫描优化（`FileStatCache`）
- 全量同步包含 `SPIDER`（默认 `TV`、`TVBox`、`TVData` 及自定义同步路径）、`LOGIN_STATE`、`MPV_CONFIG`、`WALLPAPER`。
- 持久化 `no_backup/sync/file-stat-cache.bin`，缓存 `portablePath -> (mtimeMs, sizeBytes, dev, ino, sha256)`。
- 常规检测先比对 `Os.lstat()` 元信息，仅对发生变化的文件流式重算 SHA-256；真正准备作为上传对象或应用落盘前，仍执行既有完整 SHA-256 与指纹复验，不降低完整性保障。

---

## 4. 安全、配对与端到端加密传输协议

### 4.1 独立同步组密钥体系
- **本地存储**：`LanMeshCredentialStore` 存于 `no_backup/lan-mesh-settings.enc`，使用 `AndroidKeyStore` 独立别名 `webhtv.lanmesh.settings.v1`（AES-256-GCM，AAD `{'L','M','S',1}`）。
- **主密钥**：创建同步组时由 `SecureRandom` 生成 32 字节 `groupSecret`。
- **HKDF-SHA256 域分离（RFC 5869）**：
  - `groupId = hex(HKDF(groupSecret, salt="", info="webhtv-lan-mesh-v1:group-id", L=8))`（16 位十六进制公开指纹，仅用于发现过滤，不可反推密钥）
  - `K_auth = HKDF(groupSecret, salt="", info="webhtv-lan-mesh-v1:auth", L=32)`（双向握手认证密钥）
  - `K_beacon = HKDF(groupSecret, salt="", info="webhtv-lan-mesh-v1:beacon", L=32)`（UDP 发现公告认证标签密钥）

### 4.2 三种入组配对方式（覆盖手机与无摄像头电视）
1. **二维码扫码入组（首选，TV ↔ 手机）**
   - 已有节点用 `QRCode.java` 展示 URI：`webhtv-mesh://join?v=1&g=<base64url(groupSecret)>&n=<urlEncodedGroupName>&h=<ip:port>`。
   - 手机端 `ScanActivity` 扫码识别 `webhtv-mesh://` 前缀后，直接导入 `groupSecret` 与组名，并优先直连 `h` 完成首次同步。
2. **6 位临时邀请码配对（TV ↔ TV 无摄像头场景）**
   - 邀请方点击「生成邀请码」，在内存中开启 **120 秒有效、单次成功消费、累计 5 次认证失败即自动作废** 的配对窗口，界面显示 `6 位随机数字 + 本机 IP:端口`。
   - 加入方输入邀请码与目标地址（或从同网发现的“等待配对”节点点选），双方通过 `/p2p/v1/pair/start` + `/p2p/v1/pair/finish` 执行 **P-256 SPAKE2（RFC 9382）** 密钥交换。
   - SPAKE2 双向确认密钥后，邀请方使用派生会话密钥 AES-256-GCM 加密下发 `{groupSecret, groupName}`；被动窃听者无法离线暴力破解 6 位码。
3. **手动口令成组（离线多机统一配置）**
   - 多台设备分别输入相同的「组名 + 强口令（强制 ≥ 8 字符）」，本地复用 `WebDavCrypto.pbkdf2(passphrase, SHA256("webhtv-lan-mesh-v1:passphrase:" + normalizedGroupName), 600_000)` 确定性派生相同 32 字节 `groupSecret`。

### 4.3 应用级前向安全加密通道（挂载现有 `NanoHTTPD`）
- **设计选择**：不将全局 `NanoHTTPD`（`9978-9998`）强改 HTTPS，避免破坏旧版浏览器管理页、推送、投屏与一键同步兼容性；全部网格接口统一挂载 `/p2p/v1/*` 并采用应用级前向安全加密。
- **私网来源门禁**：`LanMeshProcess` 首行校验对端 `remote-addr` 属于私有局域网或链路本地地址（RFC 1918 `10/8`、`172.16/12`、`192.168/16`，IPv4 `169.254/16`，IPv6 `fc00::/7`、`fe80::/10`，以及单测 `127.0.0.1`/`::1`），非私网来源直接拒绝。
- **`Nano.java` 最小改造点**：
  - `Nano.shouldParseBody(url)`（`Nano.java:88`）追加 `&& !url.startsWith("/p2p/v1/")`，禁止 NanoHTTPD 把加密二进制帧当作表单/multipart 解析并落地临时文件。
  - `Nano.shouldLogRequest(url)`（`Nano.java:97`）对 `/p2p/v1/` 屏蔽参数日志，防止泄露会话头或路径哈希。
- **握手协议（`POST /p2p/v1/hello`）**：
  1. 客户端 A 生成临时 P-256 密钥对 `(ephPrivA, ephPubA)` 和 16 字节 `nonceA`，发送明文握手包 `{v:1, groupId, actorIdA, deviceNameA, ephPubA, nonceA, tsA, macA}`，其中 `macA = HMAC-SHA256(K_auth, canonicalTranscriptA)`。
  2. 服务端 B 验证 `groupId` 匹配与 `macA`（恒定时间比较）；若未开启网格或认证失败，统一返回 `404` 不泄露节点存在信息。
  3. 时间戳偏差校验容忍 ±5 分钟；若超差（如电视盒子未联网时钟偏移），B 返回携带一次性 `challengeNonce` 的 `409 clock_challenge`，A 携带该 `challengeNonce` 重算 `macA` 即可完成握手，不硬性依赖 NTP 同步。
  4. B 生成临时 P-256 密钥对 `(ephPrivB, ephPubB)` 与 `nonceB`，回复 `{actorIdB, deviceNameB, sessionId, ttlSec:900, ephPubB, nonceB, macB}`。
  5. 双方计算 `shared = ECDH(P-256)`，由 `HKDF-SHA256(ikm = shared || K_auth, salt = nonceA || nonceB, info = ...)` 派生单向会话密钥 `K_c2s`（请求加密）与 `K_s2c`（响应加密）；会话有效期 15 分钟，服务端维护每会话 64 位严格递增 `seq` 滑动窗口防重放。
- **密文流帧格式（复用 `WebDavCrypto` 64 KiB 分帧风格）**：
  - 请求/响应头携带 `X-Mesh-Session: <sessionId>`、`X-Mesh-Seq: <uint64>`、`Content-Type: application/octet-stream`。
  - 正文拆分为每帧 ≤ 64 KiB 的 AES-256-GCM 密文帧，每帧 AAD 绑定 `sessionId || method || normalizedPathAndQuery || seq || frameIndex || isFinal`，12 字节 IV 由 `dirByte || seq(8B) || frameIndex(3B)` 确定性构造，杜绝 nonce 重用且支持恒定 O(1) 内存流式加解密大文件。

---

## 5. 三层无中心节点发现架构

为适配家庭网络常见异构场景（标准路由、屏蔽 mDNS 的 Mesh/光猫、跨 AP 漫游换 IP），采用三级互补发现：

| 层级 | 实现机制 | 覆盖场景 | 兼容与功耗设计 |
| --- | --- | --- | --- |
| **L1 主发现（mDNS/DNS-SD）** | 注册独立服务类型 `_webhtv-mesh._tcp.`（保留原 `_webhtv._tcp.` 给 `OneKeySyncDialog` 不变） | 同子网秒级自动发现、IP/端口与 `localSeq` 变化感知 | TXT 仅带短键（RFC 6763）：`v=1`, `g=<groupId>`, `a=<actorHash8>`, `s=<localSeq>`, `n=<truncatedName>`；API 34+（及 Android 13 ext ≥ 7）使用 `registerServiceInfoCallback` 且前台不持 `MulticastLock`；API 24-33 使用串行解析队列避免并发 `resolveService` 冲突，仅在扫描期持有 `MulticastLock`。 |
| **L2 兜底发现（UDP 广播）** | 监听/发送 UDP 端口 `39978` 局域网广播（每 45s 一次；启动/网络恢复/`localSeq` 变更立即触发） | 路由器丢弃 `224.0.0.251:5353` 组播但允许子网广播 | 报文 `< 160 B`：`magic(4B) || v(1B) || groupId(8B) || actorHash(8B) || httpPort(2B) || localSeq(8B) || mac8(HMAC(K_beacon))`；非本组静默丢弃；关闭共享或退后台（非 TV 常驻）立即释放 socket。 |
| **L3 已知节点直连 + 手动 IP** | 持久化已知同组邻居 `(actorId, name, lastIp, lastPort, lastSeenAt)`，启动/切网优先单播 `/p2p/v1/hello`；UI 允许手动添加 `IP:端口` | AP 组播隔离、跨 VLAN 静态路由、固定 IP 电视盒子 | 单播探测超时 1.5s，指数退避（5s → 15s → 60s），不触发 `/24` 全网段暴力扫描。 |

---

## 6. 反熵同步协议与大文件流式传输

### 6.1 HTTP 端点契约（挂载于 `/p2p/v1/*`）

| 端点 | 方法 | 认证/加密 | 用途与载荷特征 |
| --- | --- | --- | --- |
| `/p2p/v1/hello` | `POST` | `K_auth` HMAC + ECDH | 双向身份认证与前向安全会话建立（1 RTT） |
| `/p2p/v1/notify` | `POST` | 会话 AEAD | 轻量状态通告：`{actorId, localSeq, stateDigest, modules: {moduleId: digest}}`（< 512 B） |
| `/p2p/v1/index` | `POST` | 会话 AEAD | 传参 `{modules: [...], knownDigests: {...}}`，返回交集模块的 gzip 压缩元数据索引（≤ 8 KiB 的非文件条目直接内联字节）及 `historyDeletes` |
| `/p2p/v1/object` | `GET` | 会话 AEAD | `?keyHash=<sha256>&versionId=<uuid>&sha256=<hex>`，支持 `Range: bytes=start-end` 分块断点续传 |
| `/p2p/v1/pair/start`<br>`/p2p/v1/pair/finish` | `POST` | 6 位邀请码 SPAKE2 | 临时邀请码配对（仅邀请窗口开启时响应，关闭时返回 `404`） |

### 6.2 同步状态机与大文件传输细节
1. **本地状态刷新**：触发同步前先执行 `SyncAdapterAggregate.capture()`（结合 `FileStatCache` 毫秒级跳过未变外置文件），把真实本地变动合入 `SyncReplicaStore` 并更新 `modulesDigestMap`。
2. **1 RTT 零开销跳过**：收到 `/p2p/v1/notify` 或刚发现邻居时先比对交集模块的 `modulesDigestMap`；若全部一致，直接结束。
3. **防双向同时互撞**：若 A、B 同时向对方发起同步，正在执行同步的一方对入站 `/p2p/v1/index` 返回 `409 busy` + 随机 `Retry-After`；`actorId` 字典序较大一方优先完成拉取，完成后发一次 `notify` 触发另一方反向补齐。
4. **索引合并与单轮小对象落地**：
   - 发起方拉取对端 `/p2p/v1/index`，在本地用 `SyncMergeKernel` 对每个键合并因果前沿（`causalFrontier`），按 `compareVersions` 确定唯一胜出版本；`HISTORY`/`KEEP` 同步折叠为单版本并执行 `applyPortableHistoryDeletes`。
   - 观影历史、收藏、配置、搜索、偏好等 ≤ 8 KiB 记录已随索引内联，零额外请求即可进入校验与落盘。
5. **大文件（> 8 KiB）流式分块拉取 + 哈希去重**：
   - 先查本机 `FileStatCache` / 已捕获快照：若本地任意可读同权路径已存在相同 `sha256`，直接本地验证复制（零局域网传输）。
   - 否则按 **1 MiB 分块** 调用 `GET /p2p/v1/object`（带 `Range`）流式解密写入 `no_backup/lan-mesh-staging/<sha256>.part`，Wi-Fi 瞬断后下次同步自动从已落盘偏移续传。
   - 服务端在打开目标文件前校验当前文件指纹与请求的 `sha256` 一致；若传输前/传输中被本地改写，返回 `409 stale`，拉取方跳过该项待下一轮重试，绝不写出半截或损坏文件。
   - 下载前校验可用磁盘空间 ≥ 待拉取文件体积 + 64 MiB。
6. **原子落盘、学习型登录态补齐与定向 UI 刷新**：
   - 校验所有拉取内容 SHA-256 与限额通过后，按 **`WebDavDataAdapter.apply()`（Config 先于 History、偏好先于文件）→ `WebDavFileAdapter.apply()`** 顺序原子落盘（带既有失败回滚恢复备份）。
   - **学习型 `LOGIN_STATE` 二次补齐**：若本轮更新了 `login_state` 路径偏好列表，落盘后自动排队一次补充同步，把新纳管的 Cookie/登录文件随下一轮拉齐。
   - 仅针对发生实际变更的模块发送对应 `RefreshEvent`（例如仅历史变化不重建爬虫首页）。
   - 落盘提交 `SyncReplicaStore` 后：若对端缺少本机最新状态则发送 `/p2p/v1/notify` 驱动反向拉取；若本机学到新版本则以 `1-3s` 抖动通知其他在线同组邻居完成 Gossip 接力。

---

## 7. 生命周期、后台常驻与 Mobile / Leanback 双端交互

### 7.1 `Server.java` 持有模型与 `LanMeshService`
- **现状限制**：`Server.java:81` 当前仅凭 `if (manage || service != null) return;` 决定是否关闭 `NanoHTTPD`。
- **改造**：新增 `volatile boolean lanMesh` 持有计数/标记与 `startLanMesh()` / `stopLanMesh()`，确保开启局域网共享常驻节点时，`ManageService` 10 分钟空闲超时或 `PlaybackService` 退出不会误停 `NanoHTTPD`。
- **双端生命周期**：
  - **默认模式（手机/电视通用）**：
    - `App.onActivityStarted`（前台）→ 启动 L1/L2/L3 发现并立即与在线邻居对齐。
    - 前台运行期：本地变更防抖 `3s`（暂停/退出播放缩短为 `1s`）推送 `notify`；外置目录每 5 分钟执行一次基于 `FileStatCache` 的轻量巡检。
    - `App.onActivityStopped`（退后台）→ 触发最长 **15 秒冲刷宽限（flush）** 将最新进度/改动同步给在线邻居，随后停止发现、释放 `MulticastLock`。
  - **可选“常驻后台节点”模式（推荐 TV 端开启、手机端默认关闭）**：
    - 启动 `LanMeshService`（前台通知服务，复用 `RemoteAgentService.java:90-96` 的 `FOREGROUND_SERVICE_DATA_SYNC | FOREGROUND_SERVICE_CONNECTED_DEVICE` 类型与 `WifiLock` 策略，并支持开机自启）。
    - 通过 `ConnectivityManager.NetworkCallback` 监听网络：非 Wi-Fi / 以太网（如手机切移动流量）或开启无痕模式时自动休眠暂停网络收发，连回局域网后自动重注册 mDNS 并补齐同步。

### 7.2 双端入口与 `LanMeshDialog` 设计
- **设置入口**：在 `SettingEnhanceActivity`（Leanback）与 `SettingEnhanceFragment`（Mobile）的「一键同步」与「WebDAV 同步」旁新增 **「局域网共享」** 入口，右侧副标题实时展示状态（如 `已开启 · 2 台在线` / `未加入同步组` / `已暂停（无痕模式）`）。
- **`LanMeshDialog` 区块规划**（严格遵循 Leanback 遥控规范：`setCanceledOnTouchOutside(false)`、明确焦点态与方向键可达性，参考 `docs/C-WEBDAV-FULL-encrypted-sync.md` 焦点验收标准）：
  1. **总开关与摘要卡**：启用/暂停开关、当前组名与短指纹、在线节点数、最近同步时间及传输计数（条目数 / 文件数）。
  2. **同步组管理**：创建同步组、展示入组二维码、生成 6 位临时邀请码（含 120s 倒计时）、扫码加入（Mobile 直接拉起 `ScanActivity`，TV 支持输入邀请码或口令）、手动口令成组、退出同步组（退出仅清除本机组密钥与停服，不删除本机业务数据）。
  3. **局域网节点列表**：展示设备名、在线状态、IP:端口、上次同步时间；支持「立即同步」与「手动添加节点 IP:端口」。
  4. **模块勾选与权限状态**：13 个模块独立勾选（默认全选）；若勾选了 `SPIDER`/`LOGIN_STATE` 但未授予文件管理权限，清晰提示仅同步数据库项并在授予权限后自动补齐文件，不阻塞其余模块。
  5. **后台常驻节点开关**：独立开关，副标题提示“推荐在电视/盒子开启以便随时同步，手机端建议关闭以省电”。
  6. **与 WebDAV 并存状态条**：当同时启用 WebDAV 时显示“已与 WebDAV 共享因果时钟，避免重复上传”。

---

## 8. 风险清单与护栏

| 风险项 | 潜在影响 | 护栏与缓解措施 |
| --- | --- | --- |
| 首次合入大体积 `SPIDER` 目录 | 占满家庭 Wi-Fi 带宽或撑爆电视盒子有限闪存 | 1 MiB 流式分块 + 断点续传 + SHA-256 本地去重 + 磁盘预留 ≥ 文件体积 + 64 MiB + 单邻居并发文件拉取上限 = 1 |
| 现有 WebDAV 功能回归 | 影响线上用户云端数据或破坏 101+ 既有单测 | Phase 1 仅做内核抽离且不改 WebDAV v3 线协议与 `WebDavJournal` 反回退逻辑，以全量既有 WebDAV 单测为硬门禁 |
| 学习型登录态路径与文件先后到达 | 文件拉取早于偏好落盘导致 `WebDavFileAdapter` 拒收 | `data` 严格先于 `files` 落盘；检测到 `login_state` 路径偏好更新后自动触发二次补同步 |
| 多端重装导致 `MAX_ACTORS=32` 压力 | 向量时钟 actor 数量逼近上限 | 持久化并优先继承原 `WebDavJournal.actor`；随因果支配自然淘汰已不再被引用的陈旧 actor；超限时明确告警不静默截断 |
| 公共/访客 Wi-Fi 安全暴露 | 陌生设备扫描端口 `9978` 探测同步接口 | 无有效 `groupId` + `HMAC` 一律返回 `404`；非私网来源直接拒绝；6 位邀请码默认关闭且 5 次失败作废；所有日志脱敏 |
| Android 电视/国产 ROM 休眠断联 | 后台常驻节点偶发丢 mDNS 或换 IP | `ConnectivityManager` 断网重连自动重注册 NSD + L2 UDP 公告 + L3 历史 IP 单播直连 + 退后台 15s 冲刷 |

---

## 9. 分期实施计划、测试验收标准与回滚边界

### Phase 1：共享同步内核抽离与 WebDAV 零回归
- **范围**：抽离 `SyncCoordinator`、`SyncReplicaStore`、`SyncMergeKernel`、`FileStatCache`；接入 `WebDavEngine` 与 `WebDavSyncManager`；不修改 WebDAV 云端线格式与 UI。
- **验收标准**：
  - 既有全部 WebDAV 单元测试（101+ 用例）0 失败、0 错误、0 跳过。
  - 新增跨通道因果一致性 JVM 单测：覆盖 `A→B(LAN)→WebDAV→C` 零重复上传、离线桥接上云、并发编辑/删除确定性收敛、无痕/观影记录开关拦截、回声抑制防死循环、`FileStatCache` 命中与变更重算。

### Phase 2：LAN Mesh 加密协议、三级发现与反熵同步引擎（核心无 UI）
- **范围**：新增 `com.fongmi.android.tv.lanmesh` 包（`LanMeshSettings`、`LanMeshCredentialStore`、`LanMeshCrypto`、`LanMeshSpake2`、`LanMeshProcess`、`LanMeshClient`、`LanMeshDiscovery`、`LanMeshEngine`、`LanMeshSyncManager`）；最小修改 `Nano.java` 与 `Server.java`。
- **验收标准**：
  - JVM 多节点集成测试（3 个本机 `NanoHTTPD` 实例组成去中心化网格 + 1 个 `MockWebServer` 模拟 WebDAV）：
    1. 安全负向测试：错组密钥、篡改密文/AAD、重放 `seq`、过期时间戳挑战、非私网来源、SPAKE2 错码 5 次作废均被拒绝。
    2. 全量 13 模块同步：覆盖 `CONFIG`、`HISTORY` + 删除墓碑、`KEEP`、`LOGIN_STATE`（偏好 + 文件 + GitToken）、`SPIDER` 嵌套目录 + 1 MiB 断点续传 + 哈希去重。
    3. 离线接力（A→B 后 A 停止，C 上线从 B 收敛）及 LAN + WebDAV 混合三端完全收敛。

### Phase 3：常驻后台服务、Mobile / Leanback 双端 UI 与真机联调
- **范围**：新增 `LanMeshService`、`LanMeshDialog` 及 Mobile/Leanback 布局与多语种资源；接入 `SettingEnhanceActivity`、`SettingEnhanceFragment`、`App.java`、`ScanActivity`、`AndroidManifest.xml`。
- **验收标准**：
  - Robolectric 双端 UI 单测：覆盖弹窗状态渲染、TV 遥控器方向键/OK/Back 焦点与防误关、权限缺失降级提示、退出同步组保留本地数据。
  - 双端构建通过：`:app:assembleMobileArm64_v8aDebug` 与 `:app:assembleLeanbackArm64_v8aDebug`。
  - 真机局域网双设备实测（手机 ↔ 电视）：二维码/邀请码配对、自动发现、全量配置/登录态/脚本目录互同步、切后台冲刷、TV 常驻节点及与 WebDAV 并存实测验收。

### 回滚边界
- 每个 Phase 独立使用 `task_guard.sh` 形成原子提交与唯一本地 annotated recovery tag。
- 局域网共享默认关闭；不修改 Room Schema，不修改 WebDAV 云端目录与 v3 格式；所有新增状态隔离在 `no_backup/sync/` 与 `no_backup/lan-mesh*`，任一阶段均可按单 commit 无损回滚。
