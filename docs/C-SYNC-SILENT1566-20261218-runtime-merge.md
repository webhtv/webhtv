# C-SYNC-SILENT1566-20261218 — dev2 合并 Silent1566 运行时扩展

## Recovery anchor

- 授权与目标：用户指定合并 [Silent1566](https://github.com/webhtv/webhtv/tree/2169ff4c9563183e26fbdb4d74bf73c96fee45cb) 最新改动。当前 dev2 为第一父提交，仅本地合并和打恢复标签。
- 冻结于 2026-12-18 UTC+8。dev2 `4718fe9be8c635d323ebe3e35e410fc346543cc3`，合并基点 `c59f5aaba9d070563f51c4f191aa2b726451ad06`。fetch 快进，ls-remote 与目标一致。起始工作区干净，无保护路径。
- 范围为上游差异 67 路径、本文、内联播放及相关隔离回归。守卫逐文件限定。
- 八个冲突文件均已解决。保留 dev2 的预载、推送与独立取址，运行时制品与指定上游一致。下一步用守卫生成本地合并提交与恢复标签，核验双亲。

## 来源和决定

| webhtv/webhtv 完整提交 | 处理 |
| --- | --- |
| `83ff40c2a4d2b4764f4745e8118f4433bfdafa78` | maintenance-only，保留[插帧评估](C-TV-MOTION-INTERPOLATION-motion.md)的 blocked 结论，不升级播放器。 |
| `033da3fb56eb136ad1968a94ba5042e6c6dc6ebb` | candidate，接入 Thunder、Java/QuickJS WASM、双 ARM Python 扩展、锁和回归。 |
| `2169ff4c9563183e26fbdb4d74bf73c96fee45cb` | candidate，保留合并历史及上游对偏移预载、手动选集测试的适配。 |

2026-12-18 查阅的 A 级证据为上述 Git 对象及源码、测试和制品。上游 [运行时记录](C-TV-RUNTIME-MODULES-extensions.md) 与[后续整合记录](C-SILENT1566-RUNTIME-INTEGRATE-20261218.md)提供 B 级设计和实测背景。无另需采纳的 PR、撤销或新算法，不作性能推断。

- 不合并会缺少点播多文件选择、脚本运行时及其验证工具。直接替换为上游代码会丢失 dev2 的推送回退、独立取址、显式内核和双端历史处理。
- 选择 common 层三方合并。`SiteApi`、`SiteViewModel` 和 `Source` 让同一前台请求拥有解析与发布，保留隔离取址和预载来源验证。两端 `VideoActivity` 复用现有标题与选集逻辑，验证过期任务、历史与手动选集。
- `app/build.gradle` 已直接依赖 QuickJS wrapper，保持模块 implementation 可见性。`chaquo/build.gradle` 保留本机解释器配置，`requirements.txt` 用上游含 certifi 的完整哈希锁。既有 Node.js、Thunder AAR、Exo 和 MPV 输入不动。
- 供应链依照 `third_party/wasm/lock.json`、`third_party/python-runtime/runtime.lock.json` 及配套来源、许可证和校验器。Chicory JAR SHA-256 `48d61c7a0a7830eddbf20f3cd5fd14862b030260d7f4814a450b5afdbd143d90`，ARM64/ARM32 wheelhouse 分别为 `96fd7efffb782d1b9cfe5460da42d0ac0c20cce84ff9458774a7ee35ca797a45`、`7250bdd8891d10909a8c03a9b56fdbff3c3eb243018daf299c56f267607f0b3e`。

## 验收和回滚

- 先验制品与冲突状态，然后验证 Python 双 ABI 产物、JS、WASM、双端 ARM64 受影响的点播用例及仓库门禁。要求零未解决冲突、零相关失败、两父提交可追溯。
- 任一关键回归须在提交前解决。提交后可执行 `git revert -m 1 <本次合并提交>`，把代码、构建配置和制品整体回退至上述 dev2 基线。

## Checkpoint 1 — 2026-12-18 合并验证

- 复核确认 `WebHomeInlineVodStore.playerInput` 拆分后的计时变量跨方法引用。已在 `player` 入口恢复计时，双端 ARM64 Debug 主代码编译通过。`ThunderHandoffTest` 新增的独立取址不打断前台和推送恢复指定文件用例均通过。
- Python 双 ARM AAR 实物校验通过，每个 ABI 25 个 wheel、75 个原生库，已核对插件、目标包、JNI 和打包资源。WASM 引擎校验通过，CatVod 9 项、JS 9 项、运行时校验器 15 项、治理 45 项及仓库不变量均通过。三个新增设备测试类在两个 flavor 单独编译通过，未执行设备测试。
- 定向单测 Leanback 223/223、Mobile 160/162。Mobile 的 `TmdbVideoPopupWiringTest` 旧布局顺序断言在原 dev2 同样失败。`SiteViewModelSubmitAfterClearTest` 在合并版触发未模拟的 `Looper`，原版常规运行通过，固定工作线程先于清理执行后，两版均在 `LiveData.setValue` 触发同一异常。保留该失败记录与原断言。
- 完整 AndroidTest 编译仍失败。对原 dev2 导出树和合并树按文件、行号和诊断逐项比较，双端共 74 条错误一致，涉及既有元数据设置方法、MPV 构造函数及错误页资源引用。未改动这些无关接口。
- 本机证据在 `/var/tmp/webhtv-dev2-merge.Jmn5n6xl/`，包括 `first-results/`、`app-retest.log`、`baseline-check.log`、`trace-*.log` 和 `runtime-device-compile.log`。
