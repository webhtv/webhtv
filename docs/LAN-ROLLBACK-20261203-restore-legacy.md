# LAN-ROLLBACK-20261203：恢复局域网控制旧模式

## 目标与边界

- 用户明确要求撤回局域网安全配对、加密连接、设备授权管理、默认关闭接收及单独敏感授权相关改动，恢复之前模式。
- 起点：dev2 @ 8298c928f65ece08e6b5417a06ba08395646ca75；开工前工作区干净。
- 历史行为基线：1dfde3df4bcd18da5f27077dcf9ce6c1436f2c29。
- 仅反向应用以下 16 个提交中的 app/ 补丁，文档保留并注明撤回。不 reset/rebase 历史、不推送、不改依赖与 native 产物。
- 71 个 app 路径与历史基线逐文件一致；独立的 Local.java 共享目录边界修复、播放器、TMDB 等当前改动保留。

## 计划与任务书

1. Lead-Core（run 1）：冻结提交/路径清单，task_guard 精确范围内逆序应用补丁。已完成。
2. Lead 验收（run 1）：检查历史等价和残留引用，运行同步定向 JVM 测试、双 flavor 构建及隔离 Android HTTP/UI 验证。全部通过。
3. 只读复核 lan-rollback-review（run 1/3）：检查误撤回、残留依赖、现有测试及无关变更保护。ready；Lead 独立验收 ACCEPT。
4. 记录证据后 task_guard finish，创建本地原子提交及唯一恢复标签；不推送。

## 回退提交清单

- 82b31af3c334999e7166444c67a5356565801a64 fix(lan): expose pairing input and explain missing APK receipts
- 107506447a7805e1c9de21c204f3b7d265810bc3 feat(lan): allow explicit APK and config pushes to pre-pairing apps
- 3afab8522383326628a1e5e9db19020ff3bcc059 feat(sync): support secure mixed-version phone and TV sync
- aecc65c0fe0ff0017cb3e7443ce7dae8ac9dbc47 feat(lan): finish secure pairing, authorization, and first-party integration
- c2dbf35c03742c8d274737b8d96394cb71c0e337 feat(lan): add the first-party client facade for LAN pairing
- 330ed65230677dfacc26d7d406e9eccf41899ee5 feat(lan): store the credentials this device presents to paired targets
- 7c2c2e1e2e5cde30f28e21d9b37059d9f197ed86 feat(lan): add the pairing endpoint that issues one credential
- fb5c3a900447c5417a296efe1dc1110f9c441826 feat(lan): expose the sensitive-write permission in the pairing dialog
- 59b41ed39f0ea3df63227748a474637f9244b00d feat(lan): enforce the LAN access policy on the action endpoint
- 5c750e5d8fa7c4821a33053acf8b729ef58e3cb5 feat(lan): add the settings entry for LAN pairing
- 564ed346e55b0bd2b849dbd06157b1fb8c8c2a22 feat(lan): add a single entry point for LAN pairing state
- 83eff6b96b16e19d462aa1cf0ee69e561d08fe23 feat(lan): store paired devices in the Android Keystore
- b087ebcfaa5f629639b1f645ce96066e3685f36d feat(lan): compose the paired-device registry with an encrypted store
- 80fb2fc83f15b96f0feac73593c0c044de9f93fb feat(lan): add a persistence format for paired devices
- effc209bc00061b6ea063be52856b35df253e2fc feat(lan): add a pinned mutual-TLS channel primitive
- 0ca91fd8fd85d4c7eacb8a75908de17be894b157 feat(lan): add paired-device authorization policy

## 行为与风险

- 恢复原 HTTP /action、管理与同步请求；发送端恢复原 OkHttp 请求路径；不再创建 TLS 监听、不需要配对和敏感权限开关。
- 移除手机/电视授权入口、发送端配对/指纹界面，以及依赖安全模式的混合协议协商与旧版分流。
- 不清除用户数据或既有 Keystore/偏好项；已移除代码不再读取这些授权数据。
- 明确取舍：撤销该批安全保护是用户指定目标，旧 HTTP 模式应只用于可信局域网。未涉及的安全控制继续保留。

## 验证记录

- 初始静态验收：71/71 应用路径与历史基线相同；活动源码无 LanClient/LanPairing/LanPeer/LanTls/LegacyLanPush 等引用。
- 正常 APK 构建与定向 JVM：Gradle :app:testMobileArm64_v8aDebugUnitTest 指定同步相关 5 个测试类，26 tests / 0 failures / 0 errors；:app:assembleMobileArm64_v8aDebug 与 :app:assembleLeanbackArm64_v8aDebug 同轮 BUILD SUCCESSFUL（3m43s）。
- 5 个类：OneKeySyncGenerationGuardTest（8）、HistoryScopeSyncTest（7）、ConfigUseLiveSyncAcceptanceTest（4）、SyncFilesArchiveTest（1）、SyncFilesOptionsTest（6）。
- 隔离包/测试包构建：通过临时 init script 仅改变 applicationId 与 androidTest 源目录，未修改仓库构建脚本；双 flavor 与测试包 BUILD SUCCESSFUL（49s）。
- Android API28 / arm64 / 1920×1080，设备 192.168.50.3:5561：手机与 TV 各 OK (2 tests)。新装 com.silent.android.webhtv.rollbackphone / rollbacktv 及其 .test，不覆盖已有包、不清用户数据。
- 每端实际 HTTP 验证：/device、/action、空路径 file、无数据 sync 及未知探针动作返回 200；无 APK 文件返回原校验的 400，而非授权拒绝。未发送配对码/身份凭据，也未开启敏感权限。
- 每端设置验收：原一键同步/管理/远程托管控件保留，lanPairing 和 lan_pairing_entry 资源不存在；真实手机正常导航截图与 TV 页面截图已由 Lead 查看。
- Visual gate：本轮没有可靠同场景 Before，因此采用 After-only，未声称像素级比对。初次手机测试夹具用根容器替换导致标题叠层，已丢弃该截图作为视觉依据，改经正常设置导航获取 phone-settings-native-after.png；产品源码无此问题。
- 只读复核确认：71 个 app 路径完全匹配旧基线；无清单外后续非 merge 编辑或相关 merge 冲突解法丢失；46 个删除 Java 类名、56 个删除资源名均无活动引用；Local.java 与起点一致。Lead 自行复核差异、运行测试并 ACCEPT。
- 复核路由为 deepseek-official/gpt-6-astra；本 Session 没有记录子代理路由 allowlist，不声称路由白名单约束。
- 证据边界：HTTP 验证使用无副作用空请求和 APK 参数负例；未在本轮执行完整大文件传输、双设备数据迁移或 API24 ROM 验证。恢复行为的其他依据是精确历史源码一致性与同步定向回归。
- 本地证据目录：/tmp/webhtv-lan-rollback-1u4jwrxr/。

## Recovery anchor

- 目标/范围如上；guard LAN-ROLLBACK-20261203；代码、文档、定向回归、双端构建、隔离设备与 UI、独立复核均已通过。本记录与实现一并进入原子提交，提交和恢复标签由 guard finish 输出。
- 已处理风险：撤销安全防护是明确要求并已提示只在可信 LAN 使用；无关 Local.java 硬化保持不变；手机截图夹具叠层已改为原生导航核验。未发现未路由的产品阻塞缺陷。
- 回退本次变更：对本次最终原子提交执行 revert，不重写旧历史。
- 唯一下一步：交付本地回退提交和恢复标签，不推送。

## 构建产物注意

- 正常包留存于证据目录 phone-production.apk / tv-production.apk。随后隔离构建覆盖了 app/build 的同名输出；app/build 当前 APK 是隔离测试包，不能当正式包交付。
- 本轮测试包保留在设备，已 force-stop；没有覆盖、卸载或清理既有正式应用。
