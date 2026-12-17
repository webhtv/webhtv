# C-TV-RUNTIME-MODULES — Thunder、WASM 与 Python 内置扩展

## Recovery anchor

- 目标：在现有 WebHTV 播放与爬虫合同下增加 Thunder 增强、Java/QuickJS WASM、Python cryptography/pywasm；不引入 Node.js 或外置插件体系。
- 基线：Silent1566 `83ff40c2a4d2b4764f4745e8118f4433bfdafa78`；工作树干净；原 Media3/MPV/IJK 制品与锁保持不变。
- 授权：用户直接续办请求及三项范围选择为实施授权；2026-12-17 第二轮回答明确去掉 Node.js；不再询问实施批准。
- 当前阶段：已完成并验收。三路扩展保持内置，无 Node.js 或外置插件体系；WASM/ Python 独立复审通过，Thunder 终审遗留的 DIRECT parse 回归（P2）及 P3 已由 Lead 补齐并对最终快照复验；最终 63 文件快照零漂移。等待本次原子提交与本地恢复标签。
- 下一步：执行 task_guard finish 生成唯一中文本地提交与 annotated recovery tag；不自动 push。遗留范围与未验证设备环境见最终验收 Checkpoint。

## 决策记录

- Settled：Thunder、Java/QuickJS WASM、Python cryptography/pywasm 保持内置；Node.js 排除。Thunder 继续 Java 选集/任务/路径安全改进，保留现有 `.so`；新增原生格式暂缓，只有核实厂商许可与再分发权后再纳入。
- Assumed：保留旧 JS default object/factory/__jsEvalReturn、Python Spider、proxy/base64/弹幕/认证合同；优先添加纯 Java WASM 桥。
- Ruled out：整体上游 merge、整套插件框架、运行时在线下载、播放器依赖升级、外置 APK；与已选范围及兼容性目标不符。
- Completion：三项真实行为测试、双 flavor 编译/兼容回归、适用 ABI/制品来源检查、隔离设备烟测和独立 diff 验收；门槛未过不得外推。

## 一手来源与方案比较

### 本地与下游事实

- 本地 Thunder：`app/src/main/java/com/fongmi/android/tv/player/extractor/Thunder.java:28-67,99-117`，单可变 taskId、固定轮询与全局 release；`player/Source.java:41-50` 保留 Force/JianPian 等路由，`JianPian.java:22` 已拥有 FTP。
- 本地 JS：`quickjs/build.gradle:25-26` 使用 wrapper3.2.3；`quickjs/src/main/assets/js/lib/spider.js:3-9` 支持三种旧导出，`method/Global.java:46-64` 拥有 context/timer 清理；不能以新版 class-only spider.js 替换。
- 本地 Python：`chaquo/build.gradle:14-32` 为 Python3.10/双 ARM，`chaquo/requirements.txt:1-7` 为旧包；`Platform.java:55-65,90-92` 选择包内 ABI 并启动桥，须保留现有私有 assets/.imy 提取与失败清理。
- dev2 只读参考：`6808e57d15067c7badad372cfd9f90686e8b23e0`。`plugin/PluginManifest.java:35-49,92-143` 提供清单/限额/能力门禁；`QuickJsPluginRuntime.java:24-44,113-116` 提供独立 context、同线程释放和惰性加载。
- dev2 不可照搬：`node/NodeLib.java:48-50,75-82,99-104` 依赖非空文件与 marker 判断就绪；`PluginPackageImporter.java:493-498` 先删旧包，不符合失败保留现有版本。其 Node 加载不在本轮范围。

### 上游冻结来源（访问 2026-12-17）

- FongMi/TV 最终树：`7354aa2cacd15d5cddcefd5c6cbea3e7e78b561f`，https://github.com/FongMi/TV/tree/7354aa2cacd15d5cddcefd5c6cbea3e7e78b561f 。
- Thunder 选集/生命周期：`aaae92b62a61e8a24def19104d13a0226bb60d81`；媒体及任务增强：`0403e273b0b640f0dee86e5fd6afe19fece5e601`；后续删除补丁工具：`3e78d5f969244cc71bcd6bf52b99a393c9d21066`。
- Java/QuickJS WASM：`4c384bb16dcfefd2a2da972e71f8a99088823541`；QuickJS 制品更新：`738dc6710b7d906ae00d4f7072ae6c44027689fa`。
- FongMi/quickjs-wrapper：`158870281180f7dff4ec7da925cad4fe2d6a412b`，`WasmRuntime.java:161-194,311-324,898-1023` 有独立 Java compile/instantiate/callTimed/cancel/close；`Wasm.java:64-100` 则依赖新版 QuickJS，不能裸移植到旧 wrapper。https://github.com/FongMi/quickjs-wrapper/tree/158870281180f7dff4ec7da925cad4fe2d6a412b 。
- Python 原生/pywasm：FongMi/TV `791ecefcb56ae11340c07aa6d46c3d622c6be3f6`；FongMi/python-android `4cabf1d1bce37d1fc517d939c54b8087af8f9cd3` / v1.1.0。https://github.com/FongMi/python-android/tree/4cabf1d1bce37d1fc517d939c54b8087af8f9cd3 。
- 研究修正：PyPI JSON 的空 requires_dist 不足以判定 pywasm 无依赖。实际 FongMi/python-android v1.1.0 wheel（SHA-256 `f59608c11e049cdcb878db8110e6265dc3485f46d16a8999d049e3c153289bea`）METADATA 声明 numpy；其 sdist setup.py、execution.py/num.py 与发布 manifest 同样依赖 NumPy。以真实制品/源码为准，T3 按必要 NumPy 闭包实施。cryptography 的 CPython3.10/Chaquopy17.2/OpenSSL/cffi 需配套验证。Chicory JAR 的 API24/desugar 兼容性仍由真实检查决定。
- 制品证据不等于本机验证：所有采用的 JAR/AAR/wheel/.so 须锁 SHA-256、来源提交与许可证；原生须检查 ELF/DT_NEEDED。ARM64 16KiB、ARM32 按适用的 4KiB 要求验证，不把 64 位页约束强套 32 位。

| 方案 | Thunder | WASM | Python | 结论 |
| --- | --- | --- | --- | --- |
| no change | 保留基础播放但不补选集/任务可靠性 | 仍无 WASM | 缺所选扩展 | 不满足本次范围 |
| unmodified upstream | 依赖全 RuntimeModule/新 SourceUrl 控制器 | 新 QuickJS-NG/class-only spider 破坏旧协议 | 全外置 runtime 替换 | 排除整体迁移 |
| WebHTV-adapted | 旧 SDK 接口下窄适配；可复现媒体制品单独核验 | 先独立 Java WASM + 旧 wrapper 适配，真实夹具定门槛 | 包内锁定 wheel/依赖，保留 Python3.10 与宿主 | 采用，门槛不满足则 hand_back |

## 实施任务书与边界

统一限制：每份 brief 总共最多 3 runs；只改自身 Boundary；命令与测试不限次数；不得提交/推送/改 dev2/启动子代理；所有代码先行为 RED 后 GREEN。不得增加 App Node.js 运行时/制品；允许用主机 `node` 命令执行既有 JS 回归测试。不同子代理不得共同修改同一文件。

### T1 Thunder（run 3/3）

- T1 仅改动 App 的 Thunder、Source、SiteApi、Result、SourceUrl、TorrentUrl、必要的 VOD 模型、双端 VideoActivity 与 Thunder 专项测试，最多 22 个文件。现有 AAR 只读。
- 约束：不改 catvod/QuickJS/Python、不抢 FTP、不改变 ISO/MPD/去广告/预载/字幕/时移；保留正常源与旧 magnet 选集；当前播放与 pending/metadata 分离，停止/退出使旧任务失效。
- 用户决策（2026-12-17）：继续 Java 选集/任务/路径安全改进；保留现有 `app/libs/thunder-release.aar`，新增原生媒体格式暂缓。修改/分发 SDK `.so` 前须先独立核实厂商许可与再分发授权。
- 验收：选集身份与失败、切换/取消/迟到任务、路径越界、认证 torrent 下载。媒体扩展不在本次交付范围，不能宣称新增支持。

### T2 Java/QuickJS WASM（run 2/3）

- T2 涵盖 catvod 的 WASM API、Spider 入口与 build.gradle，quickjs 模块、third_party/wasm、Wasm* 专项 App 测试及 verify_wasm_runtime.py/test_wasm_runtime.py。纳入下列宿主文件后累计最多 29 个文件。
- 2026-12-17 16:49 CST 已在原任务范围登记 `app/src/main/java/com/fongmi/android/tv/api/loader/SpiderInit.java` 和同目录 `SpiderRegistry.java`，两者原本干净。`SpiderInit.java:39,51` 与 `SpiderRegistry.java:84` 只调用可被覆盖的 destroy()，第三方实现可以跳过基类释放。由 T2 以 `WasmSpiderOwnershipTest.java` 验证初始化失败、迟到实例和退役时强制关闭，保留原始异常，且不影响仍在使用的实例。
- 约束：旧 wrapper3.2.3 与三种旧导出保持；不升级 Media3/MPV/IJK/Python、不引入 RuntimeModule 或 App Node.js；可运行现有 JS 测试所需主机 `node` 工具；纯 Java 引擎优先，必须实际编译/运行证明无需新 JNI，所有 context 资源同线程关闭。
- 验收：真实 wasm 算术/导入/线性内存、坏模块/越界/预算、超时取消/关闭/跨会话隔离；旧 JS proxy/base64/弹幕兼容。未支持的 WebAssembly 能力明确报错，不空成功或宣称全规范覆盖。

### T3 Python（run 3/3）

- Boundary：chaquo 模块；third_party/python-runtime；gradle/libs.versions.toml 仅 Python 版本项；Python* 专项 App 测试；verify_python_runtime.py/test_python_runtime.py。最多 30 个文件。
- 约束：Python3.10 与现有 Spider/日志/预载/弹幕/认证保持；新依赖只从实际 METADATA 闭包确定，不猜 pywasm 对 NumPy 的需求；来源/hash/ABI 不明的包不加载。
- 验收：双 ARM 的依赖解析、包内资产/原生 closure、cryptography 加解密与 pywasm 运算导入、旧 Python 行为测试；原生版本/页大小/共享 C++ 的兼容性不可仅用 BUILD SUCCESSFUL 替代。

## 验证与收尾

- 2026-12-17 16:50 CST 核对 `third_party/wasm/chicory-runtime-android.jar` SHA-256 为 `48d61c7a0a7830eddbf20f3cd5fd14862b030260d7f4814a450b5afdbd143d90`。T2 报告重建自 [FongMi/chicory](https://github.com/FongMi/chicory/tree/6bc7cf8bb6c1a8284d8346c32ea32a15c526d096)，独立 Java 测试 7/7。宿主清理和 QuickJS 实际运行仍待验收。已取得 API 24 编译用平台，设备覆盖仍仅限 API 28。
- 5561 的测试包名 `com.fongmi.android.tv.runtimeproof` 预检为空，原包已安装。大体积隔离构建使用磁盘目录，避免写满 `/tmp`。

### 2026-12-17 16:59 CST 双端包体基线

从 `83ff40c2a4d2b4764f4745e8118f4433bfdafa78` 导出独立副本，仅在副本中将 applicationId 设为 `com.fongmi.android.tv.runtimeproof`。离线构建 `:app:assembleLeanbackArm64_v8aDebug` 与 `:app:assembleMobileArm64_v8aDebug` 成功。aapt2 核对两包的包名及 minSdkVersion 24。每包有 28 个原生库，按路径比较的 SHA-256 清单一致。

| ARM64 Debug | APK 字节数 | assets/chaquopy 压缩后字节数 | APK SHA-256 |
| --- | ---: | ---: | --- |
| Leanback | 167915237 | 12142654 | `1d21ad3d545241355459275d80f8b931db675ec7fc187e58881771c00889ce4e` |
| Mobile | 168144453 | 12142654 | `1bdbc33729c85d2d99c262d9fede3cf146d541a1d2958ee6de88b8486df17434` |

本机对照文件在 `/var/tmp/webhtv-runtime-lead.x5qdQ0sN/` 下的 `baseline.log`、`baseline-sizes.txt`、`baseline-inventory.json`。扩展版须使用相同配置比较，逐个核实发生变化的原生库和 Python 资产。

### 2026-12-17 18:01 CST T2 WASM 隔离双端 ARM64 实测（终审进行中）

基于 `wasm-review-manifest.json` 冻结的 29 文件快照构建隔离包 `com.fongmi.android.tv.runtimeproof`，Lead 独立执行：
- 制品与兼容校验：`python3 scripts/verify_wasm_runtime.py`（SHA-256 `48d61c7a0a7830eddbf20f3cd5fd14862b030260d7f4814a450b5afdbd143d90`，180 classes，0 native libs）、`test_wasm_runtime.py` 4/4 OK、`node --test quickjs/src/test/js/*.test.mjs` 7/7 PASS。
- 双端包体增量：Leanback `168165217` 字节（`+249980B`）、Mobile `168378049` 字节（`+233596B`）；均含 `assets/js/lib/wasm.js`，28 个原生库无增删（除隔离目录重新编译的 `libexo_dovi_renderer.so` 外其余 27 个预编译库与基线逐字节一致）。
- 5561 模拟器（API 28）隔离包仪器化 `WasmQuickJsDeviceTest`：Leanback **2/2 PASS**（`1.285s`，`wasm-5561-leanback-instrument.log`）、Mobile **2/2 PASS**（`0.361s`，`wasm-5561-mobile-instrument.log`）；测试后卸载临时包并确认 `com.silent.android.webhtv` 完好。
- T2 只读终审 `wasm-final-review` 仍在运行，终审结论未回前 T2 暂不算最终验收通过。
- Lead 独立 JVM 回归（`wasm-lead-jvm.log`）：catvod WASM 9/9、Leanback 宿主/初始化/世代/弹幕38/38、Mobile相同38/38，均0失败/错误/skipped。

### 2026-12-17 Lead 原生差异与 RELRO 复核

- WASM 隔离包与基线的 `libexo_dovi_renderer.so` 仅 `.note.gnu.build-id` 不同；去掉该节后字节完全一致。4 个 C++ 源文件摘要全部相同。证据在 `/var/tmp/webhtv-native-diff.hmZSqhVT/`，不将重编译 build ID 差异称为功能变更。
- Python 私有 `libc++_shared.so` 与独立基线字节一致，SHA-256 `3e852764502d06e0cf1080d532ae7c608b7649d946a3a9d7e84e3d4b7d683214`。其 RW LOAD 与 GNU_RELRO 均从 `0x1392f0` 开始、MemSiz `0x9d10`，同在 `0x143000` 结束；后续可写段另起 `0x146e40`。
- [Android 官方 16 KiB 指南](https://developer.android.com/guide/practices/page-sizes?hl=en) 允许 RELRO 未对齐但占满所在 LOAD 段剩余部分、同段尾部无可写数据。已交回 T3 把严格末端对齐/哈希特例改为该通用规则，并补正反例。无需替换私有 Python 或 MPV C++ 库；不声称已在 16 KiB 设备运行。

### 2026-12-17 19:20 CST 验收中发现并路由的问题

- Python 早期隔离候选构建被仪器化 Java 文本块中单反斜杠 x00 阻断（`python-initial-build.log`），已交回 T3 修正；尚无该候选 Android 导入通过记录。
- 基线17项Python包对照：16项版本相同、无删除；urllib3从2.8.1意外降为2.8.0，已交回恢复2.8.1及真实hash/wheelhouse；新增8项为cryptography/pywasm/NumPy及必要依赖。
- T1 当前14路径源码冻结于 `thunder-review-manifest.json`、差异 `thunder-review.diff`；同轮继续处理已复现错误UI回调竞态与补受控SDK设备测试，终审须核实最终漂移。
- 终审任务：`wasm-final-review`、`thunder-final-review`、`python-final-review` 均run1/3，分别只读其范围；T1/T3实现仍run1/3。所有已知缺陷均回原实现者，不接受以记录风险代替修复。
- T2 终审未通过：SharedArrayBuffer-backed Uint8Array/DataView 未被拒绝（F1 Important，Lead独立复现host dispatch=2），以及 upstream_java_sha256 字段未被机器校验（Q1 Medium）；原会话续发 unavailable，使用同一路由替代第2轮修复，不重置3run总预算。
- T1 终审发现有效 thunder:// 由旧SDK解码ftp://后被白名单误拒；已交回当前轮修正，不抢显式FTP的JianPian路由。
- Python早期ARM64API28仪器化已编译/安装/执行，但读取Python字典结果时NPE（line91），已交回修正；该场景不能记PASS，最终还须版本修正后的完整包复验。
- 重启后正确字典读取与urllib3=2.8.1冻结候选已在5561API28ARM64Leanback通过1/1（4.784s）、Mobile通过1/1（3.373s），记录python-final-5561-leanback.log与python-final-5561-mobile.log；临时包已卸载，原应用保留。
- 三项合流源码已记录combined-manifest.json，在combined-candidate中构建双端ARM64主包/测试包与PythonARM32 AAR，并执行WASM、Thunder/宿主/VOD/字幕/时移/预载回归。后续源码漂移须记录并增量复验，早期快照不能替代最终交付。
- T3终审Q1Medium：upstream manifests文件hash被校验，但wheel.source/selectedChaquopy目标及源码hash尚未绑定，伪造字段仍可得到PASS。已交回机器验证或明确参考标签，不把上游重建native-manifest当官方Maven目标的实际字节证明。

- 基线：`/tmp/webhtv-runtime-baseline.log`，check_repo_invariants + test_agent_verification + git diff --check 已通过。
- 验证顺序：各子任务行为 RED/GREEN → Lead 最终 diff → 双 flavor 定向回归与 Java 编译 → 适用双 ABI ELF/制品/容量检查 → 隔离包设备烟测 → 仓库不变量/34 治理测试/checkpoint/guard。
- 设备不覆盖 `com.silent.android.webhtv`，不清数据；临时安装/转发必须清理；线上站源、真机长播和未跑的 ABI/flavor 不外推。
- 单守卫单原子中文提交及本地 annotated recovery tag；不自动 push、不重写历史；回滚用该单元 git revert 同时回退源码/制品/锁。
- 风险闭环：发现的缺陷交回所属 child 修复复验；未解决门槛不得作为完成项交付。

## Checkpoint — 合流验收与二轮终审

- 当前完整合流快照61文件，双端主/测试APK构建成功；catvod9/0/0/0、Leanback178/0/0/0、Mobile116/0/0/0，记录combined-build-test.log与combined-junit-summary.json。
- Lead独立source-integrity13/13、JS9/9、仓库不变量/治理34/34与scope通过；Python实际包内75ELFs与Maven插件/目标及JNI双ABI逐字节校验通过。
- WASM二轮复审F1/Q1已闭环，python二轮Q1已闭环但L1来源重分类与L2包大小校验交回run2；Thunder终审HTTP解码回归与清理/旧历史问题交回run2。
- 合流Leanback设备6项中5项通过，1项Thunder真实SDK对人工无tracker torrent返回版權限制，严禁绕过或改原生SDK；精确验证错误清理/其他任务存活的夹具交回，更新后重跑6项双端。
- 原包com.silent.android.webhtv未覆盖，临时runtimeproof及test包已清理。包体与原生变化存combined-package-audit.json；媒体/MPV/IJK/ThunderSDK输入未变。

## Checkpoint — 最终验收（2026-12-18）

- 结论：三项内置扩展（Thunder Java 改进、Java/QuickJS WASM、Python cryptography/pywasm）实现与验证完成。最终快照 `final-source-manifest-r2.json` 含 63 个源文件，工作区零漂移；`app/libs/thunder-release.aar` 未变（SHA-256 `a0c212caa235d94011932e00efa5b85c388f678873d31226754a73aa19e88606`）。

### 交付与兼容

- Thunder：新增 Java 层 BTC 选集/受控 `.torrent` 下载/任务代谢/认证隔离与路径校验；`thunder://` 解码到 HTTP(S) 时直接回放并保留原始 parse/header（修正 DIRECT 站点 parse 回归），解码 FTP 保留选中项守卫，显式 FTP 仍属 JianPian；旧历史 `magnet:///…name&index` 只在原 id、索引、路径严格匹配同一文件时恢复；失败/非 torrent 元数据目录与嵌套私有输出目录只清理自有目录，不干扰其他任务；`XLTaskHelper.parse` 空/空白 URL 显式报错；冒号普通文件名可用，盘符/换行/反斜杠/穿越仍拒绝；并发退出状态按代际隔离。现有 SDK `.so` 不改，故超过基线过滤限制的媒体格式与 ISO 扩展明确不在交付内。
- WASM：加入纯 Java Chicory WASM 引擎（`third_party/wasm/chicory-runtime-android.jar`，SHA-256 `48d61c7a0a7830eddbf20f3cd5fd14862b030260d7f4814a450b5afdbd143d90`，源 `6bc7cf8bb6c1a8284d8346c32ea32a15c526d096`，Apache-2.0；无原生库），适配 `com.github.catvod.wasm` 与旧 QuickJS 3.2.3；JS 侧 copy-based 壁垒明确拒绝直接及 Uint8Array/DataView 包装的 SharedArrayBuffer、超范围/坏模块/导入错误/超时/取消/过期句柄，限制 64 会话/16MiB/30s；Java 宿主蜘蛛与 QuickJS 会话在 `SpiderInit`、`SpiderRegistry` 中强制释放（即使第三方覆盖 `destroy()` 不调用 super 或抛错），保留原始异常。`adapted_java_sha256` 机器校验 8 个当前适配源；上游 Java 摘要明确标作人工参考。保留旧 JS 的 object/factory/__jsEvalReturn 与 proxy/header/base64/danmaku。
- Python：`chaquo` Python 版本从 17.0.0 升到 17.2.0（CPython 3.10.22、OpenSSL 3.5.9），保留全部 17 个基线包版本（含 `urllib3==2.8.1`），仅新增必要闭包 `cryptography==50.0.2`、`pywasm==1.0.8`、`cffi==2.0.0`、`pycparser==3.11`、`chaquopy-libffi==3.3`、`numpy==1.26.2`、`chaquopy-openblas==0.2.20`、`chaquopy-libgfortran==4.9`；双 ABI 离线 wheelhouse 和锁文件纳入仓库，25 wheels/75 ELF 每 ABI。通用 RELRO 判定按官方规则验证（无特例哈希），私有 `libc++_shared.so` 字节与基线相同。校验器绑定 release manifest 行、纯 PyPI 与非 release 分类、Chaquopy 有限白名单、wheelhouse 大小以及实际 Maven 插件/target 的字节与 JNI 字节；来源字段篡改/重分类均拒绝。`Platform.java`/`Loader.java`/Python 桥与共享 MPV C++ 不改。

### 验证证据（最终快照）

- JVM：`/var/tmp/webhtv-runtime-lead.x5qdQ0sN/final-complete-focused-jvm.log` `BUILD SUCCESSFUL`；catvod WASM 9/9；Leanback 定向 126/126（12 套）；Mobile 定向 125/125（12 套）；0 failures/errors/skipped。包含 Thunder 43/每 flavor、WASM/宿主所有权、VOD/历史、字幕、直播时移与旧弹幕回归。T1/T2 专项完整运行还分别记录 Leanback 148/86（run2）与 WASM 38/38 宿主回归。
- 设备实测：5561 模拟器 API 28，将最终快照以隔离包 `com.fongmi.android.tv.runtimeproof` 构建安装，双 flavor 均运行 `ThunderRuntimeDeviceTest,WasmQuickJsDeviceTest,PythonRuntimeExtensionDeviceTest`：Leanback **6/6 OK (3.641s)**、Mobile **6/6 OK (3.506s)**（`final-r3-5561-leanback.log`、`final-r3-5561-mobile.log`）。Python 覆盖真实 AES-GCM 加解密/篡改拒绝、NumPy、pywasm 整数/浮点/回调；WASM 覆盖实际 bridge/旧导出/proxy 与销毁；Thunder 覆盖真实打包 SDK 元数据/子路径/任务句柄/清理。原生无 tracker 样例统一返回 `mErrorCode=114004`「版權限制」并验证拒绝后只清理自有目录（`reports/final-device/thunder-native-rejection.txt`）；这只是业务拒绝错误路径，**不是 BT/swarm 播放成功**。临时包已卸载，`com.silent.android.webhtv` 未覆盖。
- 制品/包体：最终 `final-package-audit.json`；ARM64 Debug 相对基线（Leak）Leanback `183093128 B`（`+15177891 B`，SHA256 `c237a2521661818c8c239523972bde17f44371d6b50d10569e7d6409eee0e148`）、Mobile `183550836 B`（`+15406383 B`，SHA256 `f50cf9a0fe0151b123ed8d2b04d9bc483e14a2d323d81f8bd5afdc53d196a524`）；两侧 `assets/chaquopy` `24850541 B`（`+12707887 B`）。原生库 28→29：新增 `libpython3.so`；更新 `libpython3.10/libssl_python/libcrypto_python/libsqlite3_python`（Chaquopy17.2）与 `libexo_dovi_renderer.so`（最终仅 `.note.gnu.build-id` 不同；strip 后字节与基线相同）；无移除，MPV/IJK/Thunder `.so` 未改。
- 安全与治理：Lead 独立跑 `scripts/tests/test_{python,wasm}_runtime.py` **15/15 OK**、Node JS `spider-danmaku` + `wasm-bridge` **9/9 PASS**、`check_repo_invariants.py` PASS、`test_agent_verification.py` **34/34 OK**、`git diff --check`、`task_guard.sh check` 与 `verify_upstream_checkpoint.sh` 通过；Python 双 ABI 全量 verifier `PYTHON_RUNTIME_PASS`（25 wheels/75 ELFs），host Python 套件 **30/30 OK**。产物 SHA、manifest 与提取物摘要均见 `/var/tmp/webhtv-runtime-lead.x5qdQ0sN/final-checks/`、`reports/`。
- 评审闭环：WASM `F1`（SAB-backed views）+`Q1`（上游参考哈希与适配哈希）经复审 PASS；Python `Q1/L1/L2` 来源绑定、分类、wheelhouse 大小及 Maven/资产白名单与篡改拒绝经独立复审/Lead 复验；Thunder 的 FTP 解码、HTTP 直连、parse 保留、null、目录清理、历史恢复、冒号/盘符和竞态经复审及最终补丁复验。T1 最后一轮实现代理在 RED 后停滞，Lead 在范围内完成剩余 3 处修补并对最终 63 文件快照重新构建/验证。

### 未覆盖与回滚

- 未验证：真实 BT swarm/线上站点/播放器长播，真机操作，API 24 实际运行（仅 D8/AGP API24 编译、lint 与 391 个框架引用 0 个 post-24 审计），ARM32/16KiB 设备实跑（仅打包/ELF 静态检查与 ARM64 API28 设备测试），完整 Gradle/所有 ABI 矩阵，以及使用新原生媒体格式的 Thunder。
- 未引入 Node.js 功能、外置 runtime APK、RuntimeModule 或在线模块目录；既有 JS 回归可使用主机 `node` 命令仅作测试工具。
- 回滚：本次为单守卫原子提交，源码、测试、锁、wheelhouse 同提交；用该提交的 `git revert` 即可整体回退，恢复标签为 `recovery/C-TV-RUNTIME-MODULES/<时间>-<提交前缀>`。媒体3种播放器依赖、Thunder AAR 与既有数据无破坏性迁移。
