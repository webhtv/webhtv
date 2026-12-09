# C-TV-LIVE-AUTH — 直播 HLS 来源限定认证

## 决策与设计计划

2026-12-06：批准 FongMi/TV 的公共契约和 Exo 接入，作为一个可独立回滚的合并单元。以 WebHTV 432f189791c00837da7d37e90560a0517c3a81c0 为基线；隔离分支 upstream/c-tv-live-auth-20261206。不涉及 MPV、时移、锁、原生二进制、推送或合并到 Silent1566。

| 证据（2026-12-06 检查） | 等级与结论 |
| --- | --- |
| FongMi/TV 16b1f3e10c3e9ca0877461b26c21308626fac77c；冻结 tip e296b5905ddb2ba34914f55c205b8cfb92279bc6 | A，实际 Git 源码。用 Auth.Context 从来源透传至 HTTP 请求，标签阻止全局回退；401 以 response.request() 为准。MPV 为 disc data-source hook，不能证明直连、App 代理和 stream callback 均能安全接入。 |
| TV 43bf0b0f1d4673a81c815d72df50e547bb4bc4e6；GitHub commits/16b1f3e10c3e9ca0877461b26c21308626fac77c/pulls 返回 0 条 | A，后继时移不是本次依赖；没有相关 PR 提供额外的兼容性证明，不从缺少报告推断已验证。 |
| [RFC 9110 §11.5](https://www.rfc-editor.org/rfc/rfc9110.html#section-11.5)、[RFC 7616 §3.4](https://www.rfc-editor.org/rfc/rfc7616.html#section-3.4)、[RFC 8216 §4.1](https://www.rfc-editor.org/rfc/rfc8216.html#section-4.1) | A，认证范围按 origin/realm 限定，Digest 依赖请求方法与 URI，HLS URI 相对于各自清单。不能把清单的 Digest 整头复制到分片或密钥。 |
| [OkHttp redirect](https://raw.githubusercontent.com/square/okhttp/parent-5.4.0/okhttp/src/commonJvmAndroid/kotlin/okhttp3/internal/http/RetryAndFollowUpInterceptor.kt)、[FFmpeg HTTP n8.0](https://raw.githubusercontent.com/FFmpeg/FFmpeg/n8.0/libavformat/http.c) | A，成熟项目代码：跨源重定向剥离 Authorization；HTTP 认证计算使用 local_path 与 method，origin 和 proxy 认证状态独立。仅作契约参考，不升级二者。 |

不采纳“不变”：旧版 AuthInterceptor 对主机名缓存进行回退且挑战重试基于初始 Request。也不整笔移植：本地逐跳代理、Exo 诊断 owner、预加载和本地代理均有不同所有权。选适配方案：沿用上游显式认证优先、来源对象和捕获规则；本地在既有逐跳链内执行，不跨 origin（scheme、规范化 hostname、有效 port），Digest 只对当前挑战现算。仅捕获成功、同源且与来源显式配置吻合的凭据；不把旧缓存状态晋升为来源凭据。保留未标记消费者与 MPV 的现有请求路径。无独立算法、ABI 或包体变化，论文/通用性能报告不能证明本次适配行为；以定向 fixture 和编译为门禁。

- 清单入口：Decoder、LiveConfig、LiveParser；只在内存经 Live → Channel → Result → PlaySpec。采用不可变对象，新源不会从上次播放继承状态；不放 Bundle/序列化/缓存键。直接 URL 自带凭据可在其 origin 内用于子资源；不把其他 origin 的上下文绑定过去。
- Exo：携带上下文的播放项使用现有播放器客户端和 HLS 数据源链。请求标签来自该 source 的工厂，不修改共享默认请求头或全局认证对象；预缓存入口若使用独立网络工厂，必须保留同一作用域或不跨用认证项。保持现有代理、Range、缓存和广告跳过行为。
- 验收：本地 master/media/segment/key，请求级 Basic/Digest/query，显式 header/URL/query 优先，同域名异端口/协议、跨源 302、来源切换及无上下文回归。Digest 重试目标、重定向和拒绝重试可验证。网络和 Leanback 定向测试，Mobile/Leanback ARM64 Debug Java 编译。不会据此声称实际设备直播或性能已验证。
- 回滚：保留基线分支；用恢复标签定位本次原子提交，如后续获批合入可整批 revert。时移/MPV 等各自持有独立验收和回滚边界。

## 实施与验收（2026-12-06）

- 完成公共认证上下文及 Exo 接入：直播清单 → Live → Channel（含收藏克隆）→ Result → PlaySpec → 当前前台与 PreCache 会话。显式凭据优先、origin 隔离、每个实际请求单独计算 Digest；保留旧未标记调用、逐跳代理和 Range 行为。
- 不改变诊断 MediaItem tag、ASS/Dolby Vision 路径或预读取消所有权。预读与前台共用受保护缓存视图；凭据地址对应的持久键是随机命名空间和序号，重定向元数据留在内存。下一会话不能读前一受保护会话的缓存；Context.NONE 使用原共享缓存。
- 初始红灯：未接通时 master.m3u8 返回 401（/tmp/webhtv-live-auth-red.log）；实现后转绿。扩大测试发现旧 MD5 帮助函数依赖 Android TextUtils，改为同算法的 Okio UTF-8 MD5；旧认证夹具修正为真实 401 后回退，未更改旧回退契约。
- 独立只读审查（1/3 次运行）发现收藏 Group.add → Channel.create/copy 遗漏来源认证；已补复制，也使无认证覆盖清除旧上下文。Lead 接受修复，定向测试覆盖收藏、PlaySpec 格式复制、JSON/Parcel 不持久化认证。
- CatVod：bash ./gradlew :catvod:testDebugUnitTest，66 tests / 0 failures / 0 errors / 0 skipped；环回测试覆盖 master/media/segment/key 的 Basic/query、实际 Digest 请求目标（含重定向）、跨端口剥离和 Range、显式凭据优先、协议隔离、捕获资格、NONE 与 legacy 回退。XML 在 catvod/build/test-results/testDebugUnitTest/；成功网络阶段日志 /tmp/webhtv-live-auth-verification-2.log。
- Leanback 定向：LiveAuthPlaybackTest、PreCachePolicyTest、ExoPreparedVodAdvanceTest、ExoPlaybackDiagnosticsTest、PreloadLifecycleTrackerTest、DolbyVisionP81ExtractorsFactoryTest、ExoPreloadTrafficCoordinatorTest、PlaybackInputDiagnosticsTest，共 75 tests / 0 failures / 0 errors / 0 skipped。验证实际 Media3 缓存写入→前台读取、切源隔离、元数据仅内存、共享缓存不被释放、收藏复制和序列化。XML 在 app/build/test-results/testLeanbackArm64_v8aDebugUnitTest/。
- 同一最终运行完成 Leanback / Mobile ARM64 Debug Java 编译，BUILD SUCCESSFUL in 1m 47s，日志 /tmp/webhtv-live-auth-app-final.log。git diff --check 通过。先前 SDK 34 测试被未缓存运行时下载阻塞，线程栈定位后取消；最终使用已缓存的 Robolectric SDK 28 完成相同定向用例，不依赖该下载。
- 验收结论：本地代码、定向测试和双端 Java 编译通过；未进行真机解码播放、性能测试或 native 构建，不据此声称这些已验证。MPV、时移、依赖/锁/原生二进制均未变更。审查发现的收藏缺陷已关闭，无已知未路由阻塞。

## 5561 模拟器补充验收（2026-12-06）

- 被测版本 `ae9b97fd62cf81685cf61e6cf22fb81f0d7f1ea4`，Leanback ARM64 Debug，Android API 28，ADB `192.168.50.3:5561`。使用独立 `com.fongmi.android.tv.liveauthproof` 与其 instrumentation 包、ADB 转发的环回 HTTP 服务，以及合成的 H.264/AAC AES-128 HLS；不使用实际直播账号或生产流。生产源码无改动。
- **设备 instrumentation：5/5 通过，7.262 s。** Basic、Query、Digest 都走 `LiveParser → 收藏克隆 → LiveApi/PlaySpec → ExoPlayerEngine`。服务端确认清单、HLS 主/子清单、AES 密钥和 TS 分片请求；Digest 对实际方法与请求目标验签。离屏 Surface 收到真正的首帧事件，读取到的播放进度分别为 Basic 257 ms、Query 287 ms、Digest 263 ms，诊断跟踪标识保留。
- 同一引擎 Basic → 无认证源，两边都出帧，新源的 HLS 请求不带旧凭据；标记 `Context.NONE` 的受保护地址请求不带认证并被拒绝。停播进入 `IDLE`，300 ms 稳定期后 900 ms 内无新增媒体请求。
- 设备上的 tagged CatVod 请求验证跨端口重定向：目标无 Authorization、query auth 或 Proxy-Authorization，`Range: bytes=0-63` 和两种请求 tag 保留；显式 Basic 优先于继承的 query token，预取消的 Call 正确失败。
- 首轮的三处断言失败由用例间共享的未标记清单 host 认证缓存造成，基线同样存在；实际 HLS 子资源未混入旧 token。在每个用例开始前清理 legacy 测试状态后五项全过；同一引擎切源中不清缓存，所有原验收断言保持不变。
- 本轮回执 `evidence/instrumentation-2.txt`、服务请求与首帧摘要 `evidence/run2-summary.txt`、APK 构建日志和临时测试源码均在 `/tmp/webhtv-live-auth-device-20261206/`。已卸载两份独立验收包、撤除 18961/18962 的设备转发，常用 `com.silent.android.webhtv` 未被覆盖安装、未清数据，原前台 Activity 保持。初次构建的包名被 Gradle 覆盖，曾覆盖安装次要测试包 `com.fongmi.android.tv`；未清数据，未找到可确认的旧 APK，因此未假定回滚。
- 不外推到实体设备、真实源、长时间直播、硬解兼容性或性能。设备上未单独验证 PreCache 字节命中（此前已有 Media3 JVM 覆盖），也未证明停止时的在途下载取消。MPV、时移未测试。

## Recovery anchor

- 隔离分支 `upstream/c-tv-live-auth-20261206`；不合入、不推送，不纳入任何既有 `.cxx` 文件。
- 代码原子提交 `ae9b97fd62cf81685cf61e6cf22fb81f0d7f1ea4`，注释标签 `recovery/C-TV-LIVE-AUTH/20261206135728-ae9b97fd62cf`。模拟器结果仅追加至本文，不改被测代码或代码恢复标签。
- 本地定向测试、双端 Java 编译与 5561 补充验收已完成，范围限制见上。若之后获准合入，可以代码标签定位并整批 revert。
- 下一步：无未完成的本轮验收；任何后续合并或推送另等明确授权。
