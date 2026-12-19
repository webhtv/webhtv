# C-TV-REDIRECT-PROXY — 代理重定向重新选路

## 已批准决策（2026-12-06 CST）

在 WebHTV 基线 58d3d5d84fb613c483b910cc8334d97787b010ca 上合入 FongMi/TV 的完整代理重定向功能链：

- [2d84dc637908a0ca8e7b86a55da631b143c9cf6b](https://github.com/FongMi/TV/commit/2d84dc637908a0ca8e7b86a55da631b143c9cf6b)：保留 Policy、ProxyRedirectInterceptor、认证、客户端接线和上游测试。本地已有 JUnit，无须重复变更依赖。
- [0a4e0f93641d82b205ab5a5dd40a18e249a666a9](https://github.com/FongMi/TV/commit/0a4e0f93641d82b205ab5a5dd40a18e249a666a9)：合入 HttpUrl 策略目标且保留无 host 的 URI 保护。
- [d00701d238dfceb69da408405d09e084b3faa986](https://github.com/FongMi/TV/commit/d00701d238dfceb69da408405d09e084b3faa986)：保留禁止跳转契约，以本地 builder 接线替代 Net/NetOptions。用户批准同时修正 SiteApi、MediaSourceFactory、NextEpisodePreload 三处兼容接线。

不含 C-TV-LIVE-AUTH、爬虫重构、依赖升级或原生改动。冻结源码 e296b5905ddb2ba34914f55c205b8cfb92279bc6；浅克隆未能证明共同祖先，采用保留来源的整组移植，不称为上游历史合并。

## 设计和依据（2026-12-06 查阅）

| 证据 | 采用理由和局限 |
|---|---|
| A：上述 FongMi/TV 提交、OkProxySelectorTest 与后续维护修复 | 提供完整模块边界和可运行测试，后续提交证明新策略需覆盖 URI/HttpUrl 和禁止跳转。不能以此代替 WebHTV 调用者回归。 |
| A：[OkHttp 5.4.0 Interceptor](https://github.com/square/okhttp/blob/parent-5.4.0/okhttp/src/commonJvmAndroid/kotlin/okhttp3/Interceptor.kt)、[RealInterceptorChain](https://github.com/square/okhttp/blob/parent-5.4.0/okhttp/src/commonJvmAndroid/kotlin/okhttp3/internal/http/RealInterceptorChain.kt) | 可以按应用拦截器链覆盖代理选择；跳转开关来自客户端，只读且没有同级覆盖。共享客户端由一处处理跳转，禁止跳转的派生客户端显式移除它。 |
| A：[OkHttp 5.4.0 RetryAndFollowUpInterceptor](https://github.com/square/okhttp/blob/parent-5.4.0/okhttp/src/commonJvmAndroid/kotlin/okhttp3/internal/http/RetryAndFollowUpInterceptor.kt)、[RFC 9110 §15.4](https://www.rfc-editor.org/rfc/rfc9110.html#section-15.4) | 保留跳转次数、方法、不可重放请求体和 SSL 跳转语义；跨来源不沿用源站认证，代理认证不得跨不等价策略继承。 |
| A：WebHTV 基线 OkProxySelector、OkAuthenticator、OkHttp 与 SiteApi/Exo 预加载及续播 builder | 保留通配、localhost/127.0.0.1 回退、系统代理、规则删除/清空和节流诊断。库版本为 OkHttp 5.4.0 和 JUnit 4.13.2。 |

不改则欠缺独立跳转策略和对应认证；原样照搬会覆盖 WebHTV 的规则、诊断及若干禁止跳转路径。选择保留上游功能结构，在本地 builder 边界兼容。不改变 ABI 或运行时依赖；无适用的外部性能基准，包体和实际吞吐不作未测声明。

验收：跑上游定向测试和本地回归，覆盖代理切换及继承、系统回退、本地地址、规则更新、凭据隔离、禁止跳转、方法和循环语义，核对受影响的站点和播放器接线，经独立审阅后集成。回滚用本次本地合并提交的 revert（主线父提交 1），不改已发布历史。

## 审阅修正与验证

- 首轮审阅发现：同策略重定向可能复制 Proxy-Authorization；OkHttp 5.4.0 从 Route 建独立、无业务标签的 CONNECT 请求；回环匹配还须区分 IP 字面量与合法域名。查阅本机 okhttp-android 5.4.0 的 RealRoutePlanner#createTunnelRequest、ConnectPlan#createTunnel 与 RealInterceptorChain#address（A级，实现事实），应用层每跳清除代理认证头，认证从路由选择器取该跳策略；匹配回环仅阻止自动继承，不改原显式规则。HTTP 已认证后的重定向可能多一次 407 往返；HTTPS CONNECT 可对实际代理预认证，无未测性能结论。
- 首次测试执行仅因禁用诊断时进入 Android TextUtils 桩而失败；选择器沿用既有 isEnabled 保护日志，未变更任何构建文件或依赖。恢复运行后先复现三条审阅红测，另将上游连接池夹具从回环字面量改为由夹具 DNS 指向本地的测试域名，继续验证先前直连连接不绕过继承代理。红测日志：/tmp/webhtv-c-tv-redirect-review-red.log。
- bash ./gradlew :catvod:testDebugUnitTest --tests 'com.github.catvod.net.*' --console=plain：32 项通过，0 failures/errors/skipped。通过本地实际 CONNECT 请求观察预认证已发至选定代理、业务请求未带代理头；夹具故意拒绝隧道，不等同于真机 HTTPS/HLS 联调。日志：/tmp/webhtv-c-tv-redirect-green.log。

- `bash ./gradlew :app:compileMobileArm64_v8aDebugJavaWithJavac :app:testLeanbackArm64_v8aDebugUnitTest --tests '*NextEpisode*' --tests '*LocalProxyPreloadPolicyTest' --tests '*VodMpvQueueTransportTest' --console=plain`：Mobile/Leanback ARM64 Debug Java 编译通过；播放器定向 71 项通过，0 failures/errors/skipped。日志：`/tmp/webhtv-c-tv-redirect-player.log`。未运行设备实播、全量 ABI/构建矩阵或吞吐基准。

- 第二轮复审实证：同一代理主机配置两个端口时，首个代理跳转到未匹配 CDN 后断开监听，随后选中的第二端口却得到首个端口的 CONNECT 凭据。在托管规则内先核对实际代理属于该规则；同主机端口有歧义时按 HTTP 代理 URI 的主机与显式端口找凭据，否则沿用原查找；找不到精确匹配时不回退到别的端口。保留非托管/SOCKS 路径。红测日志：`/tmp/webhtv-c-tv-redirect-port-red.log`。

- 多端口修正后的最终复测：网络 **33 项**，App 播放器定向 **71 项**，均 0 failures/errors/skipped；Mobile/Leanback ARM64 Debug Java 编译均通过。最终日志：`/tmp/webhtv-c-tv-redirect-final-network.log`、`/tmp/webhtv-c-tv-redirect-final-player.log`。

- 独立只读复审第 3/3 轮通过，主审核对最终差异、禁跳转调用点和两套 XML；未保留已发现的认证或回环缺陷。

## Recovery anchor

集成分支 `upstream/c-tv-redirect-proxy-20261206`，工作树 `redirect-proxy-20261206`，基线 `58d3d5d84fb613c483b910cc8334d97787b010ca`；主工作树的 35 个未跟踪 `app/.cxx/` 路径不在范围。10 个文件已通过定向门禁和复审。任务提交及注解标签可由 `git for-each-ref refs/tags/recovery/C-TV-REDIRECT-PROXY/` 定位；本地合并通过 `git log --first-parent --grep=C-TV-REDIRECT-PROXY Silent1566` 定位。如尚未落地，下一步是完成 guard 提交与恢复标签后本地合入 `Silent1566`，不推送。
