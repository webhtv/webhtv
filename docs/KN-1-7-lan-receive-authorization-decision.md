# KN-1 #7 · 局域网接收授权

> **已撤回（2026-12-03）**：用户要求相关改动全部回退。安全配对、TLS 控制通道、设备/敏感操作授权，以及依赖该模式的混合版本同步和旧版发送分流均已撤回；以下保留为历史记录，不再代表当前行为。当前恢复旧 HTTP 控制方式，详见 [回退记录](LAN-ROLLBACK-20261203-restore-legacy.md)。

> 状态：**整体实现已接通，最终验收见 §15**。§14 为收口契约；§13 是历史逐步记录，其中明文配对、吞写盘异常等中间态已被替代，不能再当作当前实现。
> 来源：`docs/KN-1-pc-parity-upgrade-backlog-20261126.md` 第 7 项（局域网同步/推送接收授权）。
> 调研日期：2026-11-27（本地时间 +08:00）。

## 1. 要实现的用户能力

用一句话说：**同一个 WiFi 下的其他人，不应该能随便往你的电视/手机上推视频、装 APK、改设置或拉走你的配置。**

局域网接收入口没有统一的身份校验：播放推送、偏好修改与配置同步不能仅凭请求里的设备信息区分已配对设备和其他设备。

## 2. 当前实现（本仓实测证据）

| 结论 | 证据 |
|---|---|
| HTTP 服务随应用启动，监听 9978–9998 | `App.java:300`；`server/Server.java:68` |
| `/action` 只按 `do=` 分发，**没有任何授权判断** | `server/process/Action.java:59-70`（`isRequest` 只判断前缀）、`:72-111`（`doJob` 直接 switch） |
| 可从局域网写入偏好 | `Action.java:93-96` → `do=setting` |
| 可从局域网推 URL / 推 APK / 触发同步 | `Action.java:78-88`（`push`/`cast`/`sync`/`apk`/`apk_url`） |
| 未知 `do` 返回 200（失败被伪装成成功） | `Action.java:109` `default -> Nano.ok()` |
| 请求参数全文进日志（含 URL 与参数） | `Action.java:68` |
| **PC 版文档所述"Android 返回 403 本机 API 修改未开启"在本仓并不存在** | 本仓无该开关；那是 KN-1 引用 PC 文档时的目标态描述，不是现状 |

**仓内已有、可复用的先例**

- `server/proxy/ProxyCapabilityToken.java:13-47`：32 字节 `SecureRandom` 生成、`matches(candidate)` 常量时间比较的 bearer token（目前只用于代理链路）。
- `server/process/ConfigImport.java`：`bodyGuard(session.getMethod(), headers)` —— "限制必须先于 parseBody"的守卫先例。
- `following/FollowingSettings.java:44` `isServerImportEnabled()`：端点级功能开关的先例（未开启抛 `IOException("服务端订阅导入未启用")`）。
- `server/process/ApkUrlPolicy.java`：推 APK 前的 URL 白名单式校验。

**会受影响的自家调用点**（都靠"知道对方 IP"直连，不带任何凭据）：

`ui/dialog/OneKeySyncDialog.java:371`、`ui/dialog/SyncDialog.java:161,170`、`ui/dialog/ApkPushDialog.java:233`、`ui/dialog/ApkPushUrlDialog.java:112`、`ui/dialog/PushPlayUrlDialog.java:100`、`ui/dialog/CastDialog.java:196`（mobile 与 leanback 各一份）、`server/process/Manage.java:639`。

## 3. 最佳实践研究

| 证据类别 | 来源与修订 | 等级 | 结论/用途 |
|---|---|---|---|
| 同族实现（主证据） | `Silent1566/webhtv-pc` @ `76a5096f00478d539874d6ac75d53767b067b288`，`apps/desktop-flutter/lib/services/sync_server.dart:56-60,324-336,454,499,566` | A（一手源码） | 服务端不自己判断，注入 `isPeerAuthorized` 回调；"同步未开启"与"对端未授权"**一律 403**；有一个端点刻意不要求 uuid（否则永远 403） |
| 同族协议设计 | 同仓库 `docs/phase5/design/02-android-sync-protocol.md:134-135,352-368` | A | 明确"默认关闭 + 用户授权"：只接受 uuid 白名单内对端的推送，未授权一律 403 |
| 同族测试 | 同仓库 `apps/desktop-flutter/test/phase5_sync_server_test.dart:643-663`（用例 11/12） | A | 403 语义有测试断言：`403 + 同步未开启`、`403 + 对端未授权` |
| 本仓先例 | 见第 2 节 file:line | A | 令牌原语、请求体守卫、端点开关、URL 策略都已存在，不需要新依赖 |
| 平台文档 | NanoHTTPD（`IHTTPSession.getHeaders()/getParms()`）、Android NSD | B（官方文档，仅作实现约束） | 令牌可走自定义头；发现层已由 `NsdDeviceDiscovery` 提供设备标识，不必新增协议 |
| 论文/技术博客 | —— | 不适用 | 本任务是访问控制工程问题，无算法或性能命题；按 AGENTS.md 记录"不适用"而不空跑搜索 |

**可借鉴但需改造的两点**（照搬会踩坑）

1. PC 的 `isPeerAuthorized(peerAddress)` 用的是**调用方 IP**；NAT/多网卡/热点共享下 IP 不稳定，uuid 才是主键。移植时以 uuid（本仓 `Device.getUuid()`）为主、IP 只作辅助提示。
2. PC 协议文档里 `do=setting` 那类"本机 API 修改"端点需要独立的本地开关（默认关）。本仓目前完全没有，必须一并补，否则令牌一发出，写偏好依然是全开的。

## 4. 方案对比（历史提案，最终决策见 §11–12）

| 方案 | 做法 | 优点 | 缺点 | 结论 |
|---|---|---|---|---|
| A. 不改 | 维持现状 | 零成本 | 同网段任何人可推流/装包/改设置/拉配置 | 否 |
| B. 只加总开关 | 一个"允许局域网控制"开关，默认关 | 半小时能做完 | 开了就全开，无法区分"我的手机"和"邻居的电脑"；自家 7 条链路每次都要手动开 | 不足 |
| C. 总开关 + 共享令牌（配对码） | 电视显示 6–8 位配对码，手机首次配对后本地保存 32B 令牌（复用 `ProxyCapabilityToken`），之后请求带 `X-WebHTV-Token` | 一次配对长期有效；不依赖 IP；实现面小（1 个校验点 + 1 个存储 + 5 处调用点带头）；可撤销（重新生成即失效） | 需要一条配对 UX；令牌是"全权"，不能按端点/按对端细分 | **推荐：S1** |
| D. 总开关 + 对端白名单（uuid+IP） | 照 PC：维护已授权 uuid 列表，未授权 403 | 粒度到设备；与 PC 行为一致 | 仍需要一次配对动作产出白名单；跨网段/热点时 IP 不可靠 | 推荐作为 **S2** |
| E. C + 端点分级 | 在 C 之上把写端点分层：`setting/file/sync/apk*` 需要令牌**且**本机开关；`push/cast/control` 仅需令牌；`/device`、`/tvbus`、只读查询保持开放 | 风险面收敛最干净；符合 PC 协议文档"settings 单独确认"的思路 | 端点分类表要写死并测 | **推荐：并入 S1** |

## 5. 初始推荐方案（已由 §11–12 替代）

**S1（本轮建议实施）**

1. 新增 `LanAccessControl`（纯逻辑 + 一层轻存储）：总开关（默认 **关**）、令牌生成/校验（复用 `ProxyCapabilityToken`）、端点分级表。
2. `Action.doResponse` 在 `doJob` 之前做一次校验：未授权 → `403` + 明确 message（`LAN access disabled` / `unauthorized peer`），**且不再把未知 do 当成功**（改 400）。
3. 配对 UX：设置 → 增强功能 → "局域网授权"，页面显示配对码与"重新生成"（重新生成即让所有旧令牌失效）；手机端首次推送失败时提示"请在电视上查看配对码"。
4. 自家 7 条调用点补齐请求头 + 一条"未配对则引导配对"的错误分支。
5. `/device`、`/tvbus`、只读查询类保持开放（发现层与 EPG 依赖它们，且不含隐私/写操作）。

**S2（后续，需重新授权）**：把单一令牌升级为"已授权设备列表"（uuid 白名单），支持按设备撤销；令牌退化为配对过程中的一次性凭据。

## 6. 验收标准

- 未配对客户端 `curl /action?do=push` → `403`，响应与日志都不含令牌明文。
- 关闭总开关时**任何** `do=` 都 403（含只读的 `search`），仅 `/device`、`/tvbus` 可用。
- 未知 `do=` → `400`（不再 200）。
- 配对后：手机推送 URL、一键同步、推 APK 三条链路在模拟器双端实测通过。
- 令牌只在内存与加密偏好中出现；`Action.java:68` 那行日志必须脱敏（当前会把 params 全量打进日志）。
- 单测覆盖：开关关闭、令牌错误、令牌正确、端点分级、未知 do —— 纯逻辑层（不依赖 Android）先红后绿。

## 7. 原实施草案（已由 §11–12 替代）

1. `LanAccessControl`（纯 JVM）+ 单测（分级表 / 403 语义 / 令牌撤销）。
2. `Action.doResponse` 前置校验 + 未知 do 改 400 + 日志脱敏。
3. 设置页配对码页面（显示/重新生成），复用既有设置行样式。
4. 7 条自家调用点补头 + 未配对分支。
5. 模拟器双端实测（5554 发送端、5556 接收端）。

## 8. 回滚

删除 `LanAccessControl` 与 `Action` 的校验分支、移除 7 处请求头即可回到今天的行为；不涉及数据迁移，旧令牌留在偏好里无害。

## 9. 风险

- **兼容性**：老版本 App（没有配对逻辑）将无法再推送到新版设备。这是安全修复的必然代价，必须在更新说明里写清；总开关默认关也会让"升级后一切照旧"的预期落空，需要产品确认。
- **配对可发现性**：配对码藏在设置里，用户第一次推送失败容易懵；错误文案必须直指位置。
- **令牌泄漏面**：持有凭据即代表设备身份；不得经明文 HTTP 传送受保护请求，也不得进入日志、历史或推送记录。后续接线必须验证受保护通道确实成立（见 §12）。
- **误伤自家功能**：`Manage.java:639` 的远端同步与 `ApkUrlPush` 走的路径不同，改动要逐条实测，不能只看编译通过。

## 10. 初始决策问题（历史记录）

1. **总开关默认值**：默认关（安全，但升级后自家推送立刻失效，需引导配对）还是默认开（升级无感，但"开=任何人可推"只解决一半）？我推荐**默认关 + 首次推送失败时引导配对**。
2. **令牌还是白名单先行**：S1 只做令牌（1 天量级），还是直接做 S2 的 uuid 白名单（2–3 天）？
3. **端点分级边界**：`bookmark/search/refresh` 这类"非写但也不公开"的端点，要求令牌还是继续开放？
4. **是否限制网段**：要不要像 PC 那样只接受与设备同网段的请求？我倾向**不做**——热点共享/多网卡下误伤概率高，令牌已经解决了"谁在用"的问题。

## 11. 已定决策（2026-11-27，用户确认）

| # | 决策 | 结论 |
|---|---|---|
| 1 | 总开关默认值 | **默认关**；自家客户端首次推送被 403 挡住时，界面引导"去电视上看配对码" |
| 2 | 第一阶段范围 | **直接做 uuid 白名单**（对齐 PC 的 `isPeerAuthorized` 语义），不做"先令牌、后白名单"的两步走 |
| 3 | 令牌的定位 | 降级为**配对阶段的一次性凭据**（TV 生成配对码 → 手机带着自己的 uuid 提交 → TV 允许后写入白名单并立即作废该码） |
| 4 | 端点分级 | 按第 4 节 E 方案：`setting/file/sync/apk*` 需白名单**且**本机开关；`push/cast/control/refresh` 需白名单；`/device`、`/tvbus`、只读查询保持开放 |
| 5 | 网段限制 | **不做**。热点共享/多网卡下误伤概率高，白名单已解决"谁在用"的问题 |

因此第 5 节的 S1 调整为"白名单版"，S2 取消（其内容已并入 S1）。实施顺序随之改为：

1. `LanPeerAuthorization`（纯 JVM）：白名单增删查、配对码一次性校验、端点分级判定；单测先红后绿。
2. 持久化：参照 `GitCloudTokenStore`，接收端加密保存设备 UUID、凭据摘要及用于列表展示的信息；不存 IP。
3. 先验证身份与受保护通道，再在请求体解析、日志及副作用前校验（拒绝 403、未知动作 400）。
4. 设置页「局域网授权」：总开关（默认关）、已配对设备列表（可撤销）、本机发放配对码。
5. 第一方客户端经受保护通道提供设备标识和凭据；未授权时引导配对。
6. 模拟器双端实测（5554 发送、5556 接收）：未授权 403、配对后三条链路可用、撤销后立即失效。

## 12. 第 1 步范围与安全修正（2026-11-27）

本节覆盖 §4–11 中 UUID 与传输的旧口径。白名单按 UUID 管理、总开关默认关、不按网段限流的产品选择不变。`Device.identityUuid()` 来自 `Device.java:70–80,95–98` 的 Android ID，用作标识而非秘密；单独提交 UUID 不构成授权。`Util.getAndroidId()`（`Util.java:390–396`）异常时使用固定占位值；内核拒绝将该值登记为设备。保留现状不能限制接收；只移植 PC 的对端标识检查不能证明设备身份；采用按设备配对并校验独立凭据的窄适配，不引入新依赖。

- 参考：[OWASP Authorization Cheat Sheet（Deny by Default、Validate the Permissions on Every Request）](https://cheatsheetseries.owasp.org/cheatsheets/Authorization_Cheat_Sheet.html)；[NIST SP 800-63B-4（一次性认证秘密、限次与受保护通道）](https://pages.nist.gov/800-63-4/sp800-63b.html)。官方指南，2026-11-27 查阅。这里借用原则，不声明符合 NIST 身份认证等级。PC 同族源码及测试见 §3；本仓随机凭据与定时安全的比较先例是 `ProxyCapabilityToken.java:21–44`。
- **纯 JVM 验收**：总开关默认关闭；已知接收操作都要验证配对得到的 UUID 与设备凭据；`file/setting/sync/apk/apk_url` 再要求本机的敏感操作开关。`Action.java:127–131,172–176` 的 `search` 会触发搜索、`danmaku` 会写入播放会话，不能当只读放行。无效动作映射 400；已知但拒绝的动作映射 403。`/device`、`/tvbus` 不属于本内核。
- **配对验收**：进程内、同一时刻只有一个有效的随机 8 位码；有效期 2 分钟，失败 5 次失效，成功只消费一次。成功生成独立的 32 字节随机设备凭据，接收端内核只保留摘要；换码、撤销、重新配对不会继续接受对应的旧码或旧凭据。关闭接收清除未消费配对码，不清空已配对设备。
- **后续接线闸门**：不能仅传 UUID、不能把配对码或设备凭据送进明文 HTTP；先验证端到端的对端身份与受保护通道，再在解析请求体和产生日志/副作用前执行校验。持久层后续保存各设备的验证摘要，发送端保存对应凭据。此阶段没有客户端、监听端口、存储迁移或运行行为变化。
- **回滚**：撤回第 1 步提交即可；服务没有接线，无设备数据需要迁移。

### 历史 Recovery anchor（第 2 步；当前见 §14）

回滚基线 `dev2@1dfde3df4b`；第 2 步开工无既有脏文件。范围为 `LanPeerAuthorization`、`LanSecureChannel`、两份定向 JVM 测试、本文与 KN-1 索引。第 2 步验收：JDK 21/JUnit 4.13.2 下通道 1 例通过（正例交换应用数据、冒名对端在进入处理器前即被拒），内核 12 例与代理凭据 3 例仍通过；红灯先后由缺失类与模式配置错误证实。HTTP 仍走明文、未接入内核。下一步：把配对与控制入口挂到受保护监听上，并补持久化与 UI。

## 13. 受保护通道证据（2026-11-27）

- 互为身份的是**两份本地自签证书的 SHA-256 指纹**，不是 UUID、也不是平台信任库。客户端只接受固定指纹的服务端证书，服务端要求对端出示证书并校验指纹；两侧都用 `SSLContext` 注入固定指纹的 `X509TrustManager`，未使用 `OkHttp.hostnameVerifier(true)` 之类的全局放行。
- 出口只绑定 `127.0.0.1` 的临时端口，用一次握手交换一行应用数据后即关闭；**没有**接入 `Nano`/端口 9978，也没有改变现有 HTTP 行为。
- 复核依据：[RFC 9525 §6](https://www.rfc-editor.org/rfc/rfc9525.txt)（用 `subjectAltName` 核对对端身份）；[OkHttp 5.4.0 CertificatePinner KDoc](https://raw.githubusercontent.com/square/okhttp/parent-5.4.0/okhttp/src/commonJvmAndroid/kotlin/okhttp3/CertificatePinner.kt)（自签证书必须先被 `TrustManager` 接受才能固定）；本机 `nanohttpd-2.3.1` 的 `makeSecure`/`SecureServerSocketFactory` 签名（说明最小可用做法是独立 TLS 监听，而不是在原监听上叠加）。
- **Android 运行时已复验（2026-11-27，两台模拟器 API 28）**：把同一份 `LanSecureChannel` 打成临时 dex，用 `app_process` 分别在 emulator-5554（服务端，证书 a）与 emulator-5556（客户端，证书 b）上运行，经 `adb forward/reverse` 桥接后握手成功——客户端拿到 `ack-from-5554`，即服务端已验证对端指纹并与应用数据交换。
  - 负例 1（冒名对端）：客户端改用证书 attacker 连接同一服务端，服务端日志中 `SERVER_RECEIVED` 计数为 **0**——未通过对端校验的请求根本没有进入应用处理。
  - 负例 2（客户端指纹不符）：客户端把期望指纹换成 b 而服务端仍是 a，握手在客户端即被拒，服务端同样 0 次进入处理。
  - 过程中发现并修正的**测试夹具**问题（非产品缺陷）：JDK 21 默认生成的 PKCS12 用 PBES2，Android BC 报 `1.2.840.113549.1.5.12 SecretKeyFactory not available`；改用 `PBEWithSHA1AndDESede`/`PBEWithSHA1AndRC2_40` 后两端均可加载。`java.nio.file.Path.of` 在 API 28 上同样不可用（仅影响临时 runner）。
  - 观察到的残留现象：服务端完成一次交换后 `app_process` 在退出阶段会打印 `RuntimeInit` 的 kill 栈；正例的结论来自客户端收到的 `ack-from-5554`（该 ack 由处理器内部写出），负例结论来自服务端处理器零进入。
- **配对结果已有可落盘格式（2026-11-27）**：`LanPeerRegistry` 定义明文格式 `{"version":1,"devices":[{"id","key"}]}`，只存 UUID 与 32 字节摘要的十六进制；解码不抛异常、不信任载荷——版本不符、条目畸形、摘要长度不对一律丢弃，条目数超过 64 直接返回空表而不是截断。内核新增 `partners()`（防御性拷贝）与 `restore(...)`（校验后整体替换；空表或超限表不改动现状）。6 例 JVM 测试覆盖往返保真、坏数据、上限与恢复后旧凭据仍可用。
  - **落盘编排已就绪（2026-11-27）**：`LanPeerPersist` 把注册表与"加密盒 + 值存储"两个接口组合起来，保持纯 JVM 可测。规则：空注册表写空值（清空），封印后的值不含设备标识；**读取任何异常（密钥不可用、密文损坏）都只当作"没有已配对设备"并返回空表**，不抛异常、不误开放。5 例测试覆盖重启后仍可鉴权、存储值不含明文、坏密钥返回空、清空语义、垃圾数据不炸。
  - **Android 侧存储已实机验证（2026-11-27）**：`LanPeerStore` 提供两个薄实现——AndroidKeyStore AES/GCM（别名 `webhtv_lan_peer`，无该 provider 时退到 `local-v1:` + `noBackupFilesDir/lan_peer.key`，且"写入后读回比对确认落盘"才允许写入）与 `SharedPreferences`（`lan_peer_registry`）。**故意不复用账号令牌那套别名与密钥文件**：局域网配对材料不与云账号令牌共用密钥，代价是重复了约 60 行 AES-GCM 样板，换来两个安全域互不影响。
  - 设备实测（emulator-5556，Android 10）：`LanPeerStoreTest` **4/4 通过**——真实 Keystore 下配对结果可跨"重启"恢复并仍能鉴权、落盘值不含设备标识、塞入垃圾密文后 `load()` 返回空表且不抛、撤销后重载只剩一台、清空后存储真的为空。定向执行方式：`am instrument -e class …LanPeerStoreTest`（`connectedAndroidTest` 会连带跑另一台签名不匹配的模拟器，导致整任务失败，与本改动无关）。
  - **唯一入口已就位（2026-11-27）**：`LanPairingController` 把"总开关 + 一次性配对码 + 已配对登记表"收成一个对象，构造时一次性载入（开关状态来自明文偏好，注册表来自加密存储）。**每次变更立即写盘**——配对成功即落盘、撤销即落盘、开关切换即落盘；写盘失败只吞掉存储异常而不回滚内存状态（下一次成功写入即修复，读取端本来就把坏值当空表）。另新增只读设备列表接口，供设置页展示，只暴露 UUID，不暴露摘要。6 例 JVM 测试覆盖：默认关闭且关闭时发不出配对码、配对后重启仍可鉴权、撤销后重启即失效、关开关不清名单但一律 DISABLED、列表不含摘要、失败配对不登记。
  - **设置页入口已实机可用（2026-11-27，手机端）**：增强功能页新增"局域网控制授权"一行，摘要显示 `已关闭` / `已启用 · 已配对 N 台`；点开是三项操作（开启/关闭、生成配对码、撤销全部）。进程级持有者是 `LanPeers`（首次使用时才创建，启动不为未用功能付成本），开关状态单独存明文偏好 `control_enabled`，注册表存加密偏好。
  - 设备实测（emulator-5556）：行与摘要正确显示；关闭状态点开只列三项、不显示状态正文；**开启后摘要立刻变"已启用 · 已配对 0 台"**；点"生成配对码"弹出 8 位配对码提示（"2 分钟内有效，一次有效"）；**杀进程重启后仍是"已启用"**——即开关状态真的落盘了；测完已把开关恢复为关闭。
  - 过程中发现并修掉一个真缺陷：`AlertDialog` 同一次调用里既 `setMessage` 又 `setItems` 时，**消息会把列表项挤掉**，界面上只剩状态文字和"取消"（第一版就踩了）。改成"标题带状态 + 只留列表项"后才正常。
  - **`/action` 已经真正受控（2026-11-27）**：`Action.doResponse` 在分发前先问 `LanPairingController`——请求头 `X-WebHTV-Device` / `X-WebHTV-Credential` 提供身份，判定结果映射为 HTTP（403 `LAN access disabled` / 403 `peer not authorized` / 403 `local API write disabled` / 400 `unknown action`）。日志同时脱敏：不再打印参数值，只打印动作名与参数名集合。
  - 设备实测（emulator-5556，经 `adb forward` 从主机请求）：`/action?do=push` → **403 LAN access disabled**（改造前是 200 且会真的开播）；`/action?do=zzz` → **400 unknown action**；`/action`（无 do）→ 200（探针语义未变）；`/device` → 200（发现层不受影响）。开关保持默认关闭。
  - 两个必须记住的口径：**未知动作先于开关判定**，所以开关关着也返回 400 而不是 403；**敏感动作（`setting/file/sync/apk*`）还要求 `lan_local_write` 偏好**，而该偏好目前没有 UI，等价于"配对后仍被拒"——下一屏必须把它接到界面上，否则一键同步/推 APK 会被自己挡住。
  - **敏感操作开关已接到界面（2026-11-27，仅编译验证）**：偏好键统一收进 `LanPeerStore`（`control_enabled` / `lan_local_write`），`Action` 不再自己拼键名；对话框第四项"允许改设置 / 同步 / 推 APK：已允许/已禁止"直接切换该偏好。手机端 debug APK `BUILD SUCCESSFUL`。
  - **这一项没拿到设备证据**：两次尝试在模拟器上打开对话框时，App 进程都被系统结束（`app died` + `remove task`，无 FATAL、无崩溃栈），界面停留在旧快照上。同样的 `app died` 在本次改动之前的 14:25 也出现过一次，因此更像是模拟器/任务栈层面的不稳定，而不是本改动引入的崩溃——但既然没有拿到"第四项可见且能切换"的现场证据，就**不记为已验证**。下一轮补验方式：启动后先确认 `pidof` 非空再操作，逐步 dump 校验页面切换，避免在旧快照上盲点。
  - **配对接口已存在（2026-11-27）**：`POST /lan/pair`（请求头 `X-WebHTV-Device` + 查询参数 `code`）→ 成功时返回**一次性**凭据正文。这是唯一"未持有凭据也能访问"的写形状端点（设备必须先拿到凭据），但仍受总开关与一次性配对码双重约束；实现上开关判定先于参数校验，所以关闭时任何形态都返回 403 `LAN access disabled`。
  - 设备实测（emulator-5556）：开关关闭时 `/lan/pair` → **403 LAN access disabled**；`/action?do=push` 仍 403（无回归）。开关开启后的三条路径（缺设备/码 → 400、码错 → 403 `pairing code rejected`、码对 → 200 + 可用凭据）由 5 例 JVM 测试覆盖，**未在设备上跑到**（需先在界面开开关，本轮界面操作不稳定）。
  - **发送端门面已就位（2026-11-27）**：`LanClientHeaders.of(deviceUuid, credential)` 决定请求头（永远带设备 id，只有确实持有该目标的凭据时才带凭据，空 id 一律不发）；`LanClient` 用本机 `Device.identityUuid()` 与 `LanSenderCredentialStore` 组装头部，并提供 `pair(targetBaseUrl, targetUuid, code)` —— 调 `/lan/pair` 换凭据、**只有成功才落盘**（存储失败也按失败上报，避免"这次能用、下次失效"）。
  - 验证：JVM 4 例（配对后双头齐发、未配对只发设备 id、无设备 id 不发、值裁剪）+ 手机端 debug APK `BUILD SUCCESSFUL`。**设备侧仍未验**：没有调用点先写一次凭据，端到端要等接线。
  - 未做：第一方 7 个调用点接上门面（它们现在仍一律 403）、发送端配对 UI（输入电视上的配对码）、逐台撤销、TV 端入口、受保护监听（仍是明文 HTTP + 凭据头）。

## 14. 整体收口执行契约（2026-11-27 16:08，HEAD c2dbf35c03）

### 验收与裁定

- 完成目标：默认关闭；显式核对接收端身份后配对；推送、同步和推 APK 的第一方链路在配对后可用；未配对、错凭据、撤销、重启均有真实拒绝证据；手机/TV 都有接收设置入口和逐台撤销。
- 既有约束不变：UUID 是白名单索引而非秘密；配对码短期且限次；不新增网络明文秘密；不影响 /device、/tvbus 及播放器本地代理；不引入新依赖、不推送、不卸载现有应用或清除用户数据。
- **Ruling：§13 的 HTTP + 凭据头只是未完成中间态，不是可接受的传输。** 在带凭据迁移调用点之前接入独立 TLS 控制监听；旧 HTTP 的 /action 和 /lan/pair 先于请求体解析与参数日志拒绝，不能自动降级。代价是旧客户端必须配对/升级，符合已确认的默认关闭策略。
- **Ruling：不能把“写盘失败”当成功。** 配对凭据只有持久化成功才返回；撤销失败必须可见并保持接收关闭，不能重启后悄悄恢复授权。读存储失败保持关闭且不覆盖原密文。
- **Ruling：证书首次信任必须经过本地屏幕核对。** 采用已验证的固定证书 TLS；客户端发现的证书只作待确认公开身份，确认指纹与接收屏幕一致后才发送码；不复用 catvod 全局 trust-all HTTP 客户端。后续证书变化必须重新核对，不静默接受。

### 执行任务书（总预算：每份实现 brief 最多 3 runs）

| 任务 | 产出与边界 | 状态 / runs |
|---|---|---|
| T0 源码复核 | 传输接缝和持久化故障；只读，不重复先前 fork 调研 | 两份已复核，各 1/1 |
| T1 状态修复 | LAN 内核、注册表、加密存储和对应测试；不改 UI/HTTP | 3/3：60例JDK绿，补了独立故障journal和load健康闸门；待最终设备验收 |
| T2 安全传输核心 | 独立 TLS 监听、身份/固定证书、客户端门面；Nano 解析前拒绝和 Action 安全分发；对应测试 | 3/3 重验中：修真实Keystore签名/中文multipart，处理握手排队 |
| T3 界面与调用点 | 手机/TV 接收设置、发送端核对与配对；推送/同步/APK/管理/反向同步调用点 | ready，2/3：删除不证行为的源码contains测试；待最终UI验收 |
| T4 Lead 验收 | 最终 diff、LAN 定向 JVM + Android 测试、双 flavor 构建、UI 截图、双设备实际请求；失败返回原执行者修复 | 已通过：81 JVM、真实Android、双设备UI配对/3链路、双APK和手机/TV截图 |

### Review 与证据边界

T1/T2 核心必须给出失败用例→修复后的测试输出。TLS 错指纹/HTTP 明文携码不得进入处理器；未授权的 multipart 不得先落临时文件。UI 不得在尚未接线时宣称“已保护”，配对成功与撤销成功必须来自真实结果而非预先 Toast。不得依靠外部已删除的临时证书通过测试。

### Recovery anchor（收口中期，已由 §15 最终记录替代）

分支 dev2，基线 c2dbf35c03742c8d274737b8d96394cb71c0e337；开工无既有脏文件，guard KN-1-7-LAN-CLOSEOUT。Lead 负责文档和最终验收，子任务边界互不覆盖；测试日志保存在系统临时目录，不进库。上一轮仅证明 headers 与 sender 存储可编译，并不证明保护已接通。两个 T0 报告已证实 HTTP 日志泄码、parseBody 在校验前、撤销写盘失败后重启恢复问题；分别派给 T2/T1，T1 55 个定向 JDK 测试已绿。首次集成编译未报核心错误，因 T3 编辑中缺一条字符串停止；最终 Gradle 待 T2/T3 ready 后执行。Lead 新增真实 AndroidKeyStore+TLS 验收测试，使用空的 5558/5554 包，不清现有 5556 数据。下一步：运行集成构建与 Android 验收。

## 15. 最终实现、验收与兼容性（2026-11-27）

### 当前行为（替代 §13 的中间态）

- 接收默认关闭，手机和 TV 的增强功能设置都能打开接收、单独允许敏感操作、生成短期码、查看已配对 UUID 并逐台或全部撤销。屏幕显示完整的接收端证书 SHA-256 指纹与持续可见的码；没有仅靠 Toast 的秘密交接。
- 原 HTTP 端口 9978–9998 仍负责发现和本地播放代理。独立控制监听在原端口 +1000，使用 TLS 1.2 与 AndroidKeyStore 中的非导出 RSA 身份。服务端已准备好才公布可用端口和指纹；失败不退回 HTTP。
- 发送方第一次仅探测公开证书并中止握手，不发送码或凭据；在 UI 核对完整指纹并点击确认后，才使用固定证书客户端发送 8 位码。配对先在已固定的 TLS 中验证接收 UUID，再交换凭据；持久化成功才返回配对成功。客户端独立构造，不继承全局 trust-all/日志/重试/代理配置，拒绝重定向；指纹变化必须重新人工核对。
- 明文 /action（含旧前缀别名）、/lan/pair、/manage/action 与 /manage/sync/start 在 body 解析与请求参数日志之前直接拒绝。TLS 分发要求唯一的 query do，先鉴权再解析，禁止 body 覆盖 do，并在副作用前重新鉴权；未配对的 APK/multipart 不先落临时文件。请求头/体有长度、限时、重复字段与 framing 检查；连接工作线程/队列有界，慢握手不会占住 accept 线程。中文 multipart 按 UTF-8 解析且不改变 boundary。
- 配对表与发送方的“目标 UUID + 指纹 + 凭据”分别加密持久化。写入采用 checked commit；失败不提前发布凭据。撤销/关闭先写独立 noBackup journal，主偏好写失败也能在下次启动保持关闭；读/解密失败不签发码、不覆盖原密文。显式恢复会先清掉不确定的配对表再启用；相关设备需重新配对。**如果所有可用持久化介质都同时失败，只能报错并关闭当前进程，不能承诺已经完成永久撤销。** 界面不能把异常当成成功。
- 七个第一方 UI 发送文件均经 LanClient.newCall 与配对引导，目标/操作快照及取消代际保留；Action 的反向同步也走同一固定证书客户端。未配对先配对后继续同一意图一次；权限拒绝不自动重发敏感操作。

### 证据与复核结果

| 验收 | 真实执行结果 |
|---|---|
| JVM 定向回归 | Gradle :app:testMobileArm64_v8aDebugUnitTest --tests com.fongmi.android.tv.server.Lan*：**81 tests，0 failures**。不依赖预先存在的临时证书；证书夹具在测试内生成。 |
| 双 flavor 构建 | :app:assembleMobileArm64_v8aDebug、:app:assembleMobileArm64_v8aDebugAndroidTest、:app:assembleLeanbackArm64_v8aDebug：同轮 **BUILD SUCCESSFUL**。后续只改测试夹具，再构建 androidTest 成功。 |
| AndroidKeyStore 与生产 TLS | 隔离 emulator-5558/API28：instrument 报 **12 tests，0 failures**（其中 crossDevice role-only 1 个按设计跳过）。实际执行涵盖 prehashed TLS 签名、正确/错误 pin、读取请求体前拒绝、16 次连续连接、慢握手并发隔离、query/body 污染拒绝、配对状态重载/撤销、本机敏感权限、备份和真实 APK multipart 上传及 journal 恢复。 |
| 双设备和真实发送 UI | emulator-5554 发送，5558 接收，经 adb 桥接：核对展示指纹与接收本地身份一致 → 点击核对 → 输入码 → 点击确认配对 → 重载发送端加密凭据 → 推送、空备份同步、测试 APK 上传。**发送端 1/1、接收端 1/1 通过**；接收事件计数证实请求穿越两个 Android 进程，不只是本地 headers 单测。 |
| 手机/TV 界面 | 两种 flavor 都有接收行与状态；对话框默认关闭、敏感权限默认关闭；发送 UI 未核对前不能提交。After 截图已人工核对。新增/替换界面没有可靠的同场景 Before，因此按 After-only 留痕，不声称像素级回归。 |
| 独立最终复核 | lan-final-review 阅读完整差异和 NanoHTTPD bytecode 后 **ACCEPT**；写盘双失败、读取故障开启、UTF-8 multipart 三项缺陷已回原实现者修复并复核。真实 KeyStore 签名及握手排队问题也经过设备失败→修复→通过。 |

证据（本地测试产物，不入库）：F:/temp/kn17-final-evidence/{device-tests.txt,cross-sender.txt,cross-receiver.txt,phone-receiver-after.png,sender-verification-after.png,tv-receiver-after.png}；Gradle 日志位于系统 TEMP 的 kn17-ready-build.log、kn17-test-fixture-build.log。截图中的配对码均为本轮临时码，已消费或过期。测试只安装到本轮空的 5554/5558 目标包，未卸载已有用户应用，未清 5556 数据。

### 回归风险、处理与未声称覆盖的部分

1. **此前“写盘失败自行恢复”的结论撤回**：旧密文可能仍有效，现已用事务式状态发布、独立 journal 与显式恢复关闭该路径；失败明确显示，未偷偷放行。
2. **Android 签名**：实际 API28 Conscrypt 用 NONEwithRSA 签预哈希 TLS transcript，签名密钥必须声明 DIGEST_NONE；仅扩大签名摘要授权，TLS1.2 和固定证书不变。原本本轮临时开发身份生成于错误 spec，已在隔离测试包用显式 marker + opt-in 清掉再生成；生产代码不轮换/删除用户密钥。
3. **兼容性改变是明确的**：旧版无配对客户端、原浏览器明文管理动作/管理同步会得到拒绝，不能向这些入口自动附本机保存的凭据；使用新版配对推送/同步。拉取同步需要双方相互配对并允许接收方敏感写入，界面有双向授权指引。/device、/tvbus 和播放代理照旧。
4. **覆盖边界**：设备运行证据为 API28；minSdk24 相关 API 已静态/编译检查，但未实际运行 API24 ROM。真实同步测试用空备份避免修改用户资料；没有跑任意大文件/全部可选归档的矩阵，也不把 APK 收到等同于用户已确认安装。没有新依赖、native 二进制或播放器行为修改。
5. 本 Session 没有记录子代理路由 allowlist；子任务显式选择 deepseek-official/deepseek-v4.1-flash，不能称为授权路由约束。

### Recovery anchor（最终）

任务 KN-1-7-LAN-CLOSEOUT；基线 c2dbf35c03742c8d274737b8d96394cb71c0e337，无开工脏文件；实现与验收已完成。T1 3/3、T2 3/3、T3 2/3，独立复核 ACCEPT；差异与证据如上。回滚为本轮原子提交的 revert，不改已发布历史。下一步：交付已验收变更的本地提交与唯一恢复标签；不推送。
