# CI-49717096318：Maven 下载限流修复

## Recovery anchor
- 目标：修复 Android Release run 49717096318 的依赖下载失败，不改业务、依赖版本或发布策略。
- 验收：配置回归 RED→GREEN；Gradle 实测默认镜像与 -D 覆盖生效；原 run 的 Leanback 与 Mobile 定向测试；仓库门禁通过；单提交与 recovery tag。
- 文件：settings.gradle、app/build.gradle、scripts/tests/test_gradle_maven_mirror_configuration.py、本文件。
- 已完成：3 项配置回归 RED→GREEN；Gradle 验证 4 个单测 JVM 默认走镜像且支持 -D 覆盖；Leanback UpdateDialogLayoutTest 10/10 通过；Mobile 102 项中 99 项通过，其余 3 项已在未改基线复现为 Windows 字体映射文件锁；仓库门禁 32/32 与 Git 原始 LF 校验通过。原 run 49717096318 重跑后，Release-critical tests 已在 Linux runner 通过。
- 未验证：本次本地改动未推送到远端，因此尚未在 GitHub runner 上跑过新提交；原 run 重跑仍在执行 LeanbackArm64_v8a 构建，不包含本次本地修改。
- 风险：镜像仍依赖外部网络。保护已有 .local/，不推送、不改写历史。
- 单一下一步：任务守卫提交并生成本地 recovery tag。

## 根因与证据
- [失败运行](https://github.com/Silent1566/webhtv/actions/runs/49717096318) head 711d469859016e45dcfcef61ba51e4c2100948e4（beta），最初失败两项：
  - Release-critical tests：73 tests completed, 6 failed，均为 classMethod 在 MavenArtifactFetcher.java:129 触发 ExecutionException / IOException。
  - Build LeanbackArm64_v8a APK：两次 assemble 均失败在 Chaquopy runtime 解析，Gradle Plugin Portal 转发到 repo.maven.apache.org 收到 429 Too Many Requests，仓库被禁用。
- Chaquopy plugin marker 是 packaging=pom，marker JAR 返回 404 属正常；Google 镜像的 marker POM、gradle-17.0.0.jar、libchaquopy_java POM 与 Robolectric SDK27 POM 均已确认 HTTP 200。
- 重跑原失败作业（attempt 2，未推送本地改动）：Release-critical tests 在 Linux runner 上已 completed/success，说明原测试代码无回归。

## 本地验证证据（2026-12-16，dev2）
- 配置回归：3 项 RED（缺少镜像配置）→ 3 项 GREEN（OK）。
- Gradle 求值验证：pluginManagement 首位为 Google 镜像；dependencyResolutionManagement 保持 third_party/maven 首位、镜像次位；4 个 DebugUnitTest JVM 默认继承镜像且 -Drobolectric.dependency.repo.url 可覆盖。
- 定向测试：Leanback UpdateDialogLayoutTest 10/10 通过；Mobile 102 项中 99 项通过，3 项 DanmakuFontsTest 因 Windows 内存映射字体锁失败，并在未改基线同命令确定性复现（6 tests, 3 failed），与本次配置无关。
- 仓库门禁：32 项 agent verification 全通过（仅显式指向 Git Bash 以避开失效 WSL bash）；仓库 invariants 按 Git 原始 LF 字节校验全部通过，23 个 CRLF 检出文本与 HEAD 一致，未触碰锁文件与二进制。
- 所有日志位于 ignored 目录 .codex/task-state/reports/CI-49717096318/。

## 回滚
- 撤销本任务的单一提交（git revert）；不 reset，不移动已发布 tag。
