# C-TV-LOADER-OWNERSHIP 爬虫加载器生命周期、本地源 404 与 deflate 响应拦截修复

## 已确认范围与验收条件

2026-12-14 用户确认实施「爬虫加载、交互与网络增强」第一批窄适配单元：上游 #132（`8b499e0972b93f6173eac0e0414485c6b894294a`）、#111（`0234d3dcee079fb4d5406e7f42f06c73cd8d4fb1`）与 #133 网络拦截器子项（`de6fe8a0b4d5634eb2853066797f39690cd66971`）。基线为 `Silent1566` 分支 `265e29f8f6d5a092728eb59c0b5f31ba29b5083c`；保护 `app/.cxx/` 原有未跟踪路径，不升级依赖/原生库，不引入 #60 模块化运行时或 `NodeLoader`。

验收条件：
1. **#132 爬虫加载器所有权与生命周期**：
   - `BaseLoader.clear()` 原子切换 `JarLoader`/`PyLoader`/`JsLoader` 新一代 owner（复用底层 `chaquo.Loader`/`quickjs.Loader` 运行时句柄，不重复初始化），随后异步销毁旧一代 owner，跨 loader 清理异常互不阻断。
   - 同 key 并发 `getSpider` 共享单次初始化（single-flight），异 key 并发初始化不持全局元数据锁、互不阻塞。
   - `clear()` 标记 owner 退休并取消挂起任务；退休后迟到完成的 `factory`/`init` 不得发布到缓存且立即回收 `destroy()`，调用方保持非 null `SpiderNull` 回退契约。
   - `clear()` 中单条 `Spider.destroy()` 或 `ProxyMethod.close()` 抛错不得跳过其余实例释放，异常经 `addSuppressed` 聚合保留。
   - 每个 `JsLoader` owner 持有独立 `Module` 缓存并在创建 QuickJS `Spider` 时注入；旧 `JsLoader.clear()` 只清理自身 `Module`，不得清空新一代 `JsLoader` 或全局 `Module.get()`。
   - `JarLoader` 同步纳入失败不缓存/可重试、退休后拒绝发布新 `DexClassLoader`/`ProxyMethod` 与 `ProxyMethod.close()` 隔离；完整保留 `activePluginKeys`、Python `ext` 归一化、`PyLoader` 预载版本追踪、`PanProxyCompat` 与 `CspDexClassLoader`。
2. **#111 本地爬虫源 404**：`Local.getFile` 对既非目录也非文件的路径直接返回 `HTTP 404 (File not found)`；其余真实 I/O 或权限异常仍走 `Nano.error(...)` 500，Range/ETag/download 头与目录列表保持不变。
3. **#133 网络拦截器子项**：`ResponseInterceptor.deflate` 同时支持 RFC 1950 zlib 封装与 raw deflate，使用 `Okio.buffer(new InflaterSource(...))` 自动释放 `Inflater` 与底层响应流，移除过期 `Content-Encoding`/`Content-Length` 头，并在失败时关闭原响应；406 重定向分支先关闭原响应体再返回 302。

## 设计依据与方案取舍

以下一手证据于 2026-12-14 核对：
- A 级 上游 [#132](https://github.com/FongMi/TV/commit/8b499e0972b93f6173eac0e0414485c6b894294a)（`8b499e0972b93f6173eac0e0414485c6b894294a`）真实 patch：验证 `BaseLoader` 原子 swap owners + 异步聚合清理、各 loader 短元数据锁 + per-key `FutureTask` + `closed` 退休门禁与迟到销毁。本地不移植上游 `SpiderLoadException`/`CancellationException` 对外异常与 `RuntimeModule`/`NodeLoader`，窄适配保留 WebHTV `SpiderNull` 非空回退与 `SpiderInit` 失败日志契约。
- A 级 上游 [#111](https://github.com/FongMi/TV/commit/0234d3dcee079fb4d5406e7f42f06c73cd8d4fb1)（`0234d3dcee079fb4d5406e7f42f06c73cd8d4fb1`）真实 patch：仅将缺文件分支改为 `Nano.error(Status.NOT_FOUND, "File not found")`，不扩大至全文件迁移，保留本地 `download` 头与 `size` 字段。
- A 级 上游 [#133](https://github.com/FongMi/TV/commit/de6fe8a0b4d5634eb2853066797f39690cd66971)（`de6fe8a0b4d5634eb2853066797f39690cd66971`）真实 patch（仅 `ResponseInterceptor.java`）：验证 RFC 1950 zlib header 检测（CM=8、CINFO<=7、FCHECK%31==0）、`InflaterSource` 托管关闭、移除 `Content-Encoding`/`Content-Length` 与 406 `response.close()`。其余 Python/JS/Node 新运行时隔离部分因依赖 #60 不纳入本单元。
- A 级 本地源码审查：`BaseLoader.java:24-56`、`JarLoader.java:45-222`、`JsLoader.java:18-55`、`PyLoader.java:21-85`、`SpiderInit.java:18-60`、`quickjs/.../Spider.java:60-64,255-285`、`Module.java:11-38`、`Local.java:47-56`、`ResponseInterceptor.java:54-99`。
- 方案比较：不改则保留 clear/init 竞态、旧 `JsLoader.clear()` 误清全局 `Module` 缓存、单条 `destroy()` 抛错阻断清理、缺本地源误报 500 及 zlib deflate/响应泄露；原样移植 #132/#133 会破坏 WebHTV `SpiderNull` 契约并拉入未批准的 #60 模块运行时；选用窄适配方案，无依赖/ABI/原生库变化，可按本次原子提交单步 `git revert` 回滚。

## 实施与验证计划

1. 先新增 3 组定向单测（`CrawlerLoaderOwnershipTest`、`LocalFileServerStatusTest`、`ResponseInterceptorTest`），运行确认真实行为 RED。
2. 实施 `SpiderRegistry`、四大 loader、`quickjs/Spider` 独立 `Module` 注入、`Local.java` 404 与 `ResponseInterceptor.java` 窄适配。
3. 离线执行 `catvod`、`quickjs` 与 `app` 双端（Leanback / Mobile）ARM64 Debug Java 编译及定向/回归测试与 `verify_upstream_checkpoint.sh`，确认全绿后经 `task_guard.sh finish` 原子提交并打恢复标签。

## Recovery anchor

## Checkpoint 1（2026-12-14，通用层联合验收通过）

基线为 `Silent1566@265e29f8f6d5a092728eb59c0b5f31ba29b5083c`。原工作树留有前一任务的活动守卫，故在同一基线的 `upstream/c-tv-loader-ownership-20261214` 隔离工作树实施，保留原守卫和 `app/.cxx/` 的 35 个未跟踪文件。任务覆盖 App 加载器、QuickJS 模块注入、Local、CatVod 响应拦截器及对应测试和记录。

### 加载器决策与复核

- `VodConfig.clear()` 触发 `BaseLoader.clear()`。先让旧 Jar、Python、JS 注册表停止接收新实例，再发布新一组加载器并异步清理旧快照。第三方工厂、初始化与销毁在注册表锁外运行。等待者中断时保留中断标志，不取消其他调用共享的初始化。清理失败逐项收集，保留首错和后续异常。
- `Site`、`Live` 仍按原站点键路由。配置内的 JS 实例持有同代 Jar 和独立 `Module`，旧实例清理不影响新缓存。独立构造的 `JsLoader` 在使用时查找 Jar。旧 QuickJS 构造器和空模块参数仍使用默认缓存。Python 扩展归一化、预载脚本版本、插件缓存保护、Jar 下载及兼容钩子保留。
- 2026-12-14 核对 [OpenJDK 21u FutureTask](https://github.com/openjdk/jdk21u/blob/master/src/java.base/share/classes/java/util/concurrent/FutureTask.java) 的 `cancel` 和 `get`（A级，21u 分支）。取消会尝试中断执行线程，无法保证脚本停止，因此创建后、初始化结束和返回结果时分别核对归属。复用 [失败初始化记录](C-TV-PYTHON-CLEANUP-failed-init.md) 已核对的 Guava `Closer` 及测试（B级，`f06690fa3e874f65515e8fd338a74d636e2c792f`）的主异常保留原则。
- FongMi/TV #132 的维护者提交正文与后续 `c1c470b84e8111b0660316e842a9e4cb18fd83af` 的退出清理策略见上述记录。后者依赖新运行时，本次保留旧桥的销毁时机。没有采用新二进制、依赖、权限或数据格式。额外开销为每个初始化键的临时任务和配置切换时的旧快照。验收关注并发正确性及协议语义，不据此推断吞吐、内存或包体收益。

### 基线与修复验证

- #132 用原版加载器类复现 Jar 缺失后不重试、切换配置后旧 Python 实例仍返回。复审又复现并修复了工厂迟到仍执行初始化、独立 JS 构造时提前绑定 Jar 和空模块兼容问题。相同键共享初始化，不同键即使哈希冲突仍可并行。
- 联验首次发现 4 项 `LocalProxyPreloadTaskTest` 因过早启动 Chaquopy 失败。同一组用例用原版加载器类全部通过。已将 `get().owners` 移回 Python 分支，新增断言确保 `type=4` 只计算 API、换行和扩展的 SHA-256，不调用全局加载器。修复后加载器 13 项与本地预载 38 项全部通过。对照证据在 `/tmp/loader-acceptance-joint-7272IzTx/`，复测在 `/tmp/webhtv-loader-run3-DjQZEgWX/`。
- #111 原版缺失文件返回 500，现为 404 和 `File not found`。按 [RFC 9110 §15.5.5、§15.6.1](https://www.rfc-editor.org/rfc/rfc9110.txt) 区分缺失与异常。NanoHTTPD 2.3.1 的 `Response.send` 实际输出验证 `bytes=1-2` 只发送两个字节，另覆盖 ETag/304、下载头和目录响应。
- #133 原版保留过期的压缩头，替换 406 时未关闭原响应。按 [RFC 9110 §8.4.1.2](https://www.rfc-editor.org/rfc/rfc9110.txt) 及 [RFC 1950 §2.2–2.3](https://datatracker.ietf.org/doc/html/rfc1950) 识别 zlib、兼容 raw deflate，拒绝未支持的预置字典。核对 [Okio 3.17.0 源码](https://repo.maven.apache.org/maven2/com/squareup/okio/okio-jvm/3.17.0/okio-jvm-3.17.0-sources.jar) 的 `InflaterSource.close()` 先释放解压器再关闭上游，源码包 SHA-256 为 `5603dfecfe4c71b36d6a591616be345fdd9d41a0a63553a3bd883d5ab6ee09a6`。协议及依赖源码于 2026-12-14 核对（A级）。损坏流测试实际读取数据，并检查失败时的资源释放和关闭异常。

### 最终验收与回滚

JDK 21、Gradle 9.5.1 离线运行两端 ARM64 Debug Java 编译和定向单测。最后一次联合构建未加载基线替换脚本，耗时 56 秒。日志为 `/tmp/loader-final-OnD6lyqh/joint.log`。

| 验证项 | 通过 | 覆盖范围 |
| --- | ---: | --- |
| Leanback ARM64 | 158/158 | 16 类，含加载器、本地文件、代理响应、爬虫弹幕、下一集和本地代理预载 |
| Mobile ARM64 | 91/91 | 12 类，含共享加载器、本地文件、爬虫弹幕和预载 |
| CatVod 网络 | 46/46 | 5 类，含响应拦截器 8 项。最终构建复用同版通过结果 |
| Python 预载 | 10/10 | `python3 -B -m unittest discover -s chaquo/src/test/python -p test_preloaded_player.py` |

Gradle 的 295 项均无失败、错误或跳过。未进行设备实播、真实脚本原生资源释放、权限受限文件读取及 `PanProxyCompat.close()` 抛错注入。权限和 I/O 异常保留原有捕获路径。

本次源代码、测试和台账作为单个本地提交交付。通过 `git log -1 --format=%H -- docs/C-TV-LOADER-OWNERSHIP-crawler-lifecycle.md` 定位本次提交，通过 `git tag --points-at <提交>` 定位恢复标签。需要撤回时使用 `git revert <提交>`。

下一步可在设备上验证真实 Jar、QuickJS 和 Python 站点切换与播放。
