# C135 · dev2 同步 beta 并提交中文 PR

## Recovery anchor
- 用户授权提交、push dev2、同步最新 beta，并向 Silent1566/webhtv 的 beta 创建中文 PR；不直接合并 PR、不强推。
- 分支 dev2，基线 ac26f0ac285dd862f1e7b5a92a82c9837a8fa5d0；初始工作区干净。origin/beta=5743a6d95047adb8323177f4c577c55a2ba3cd1e，已是本地祖先，beta 新增 0 commit，无需空 merge。upstream/webhtv 没有 beta 分支。
- 冻结时origin/dev2=6be30ca849c9c4338fc875d5c8872d46ca87531a，本地0/12可FF；现已正常push至b4ae376831bc9fc3ebdb12d069f8aaee1ef61985，并创建OPEN/CLEAN中文PR #622：https://github.com/Silent1566/webhtv/pull/622（dev2 → beta），未merge。
- C135 Standards run1/3：0硬规范违规，1项非阻塞重复谓词维护建议，按YAGNI不扩重构；Spec run1/3发现的渲染摘要P2已修正。Standards和Spec run2/3均ready，Spec确认P2关闭、无新发现，Lead已独立验收，可提交推送。
- 摘要回归已真实RED：4项1失败，软件候选缺导入输出Vulkan，期望条件说明；初次测试调用不匹配已修成真实API并用probe-query shadow注入能力（非模拟summary）。最小生产/三语修正后，4类23项GREEN（0失败/错误/跳过）和Mobile/Leanback ARM64 Java编译通过，日志build/C135-verify/green-render-summary.log。播放引擎/probe/renderer选择不变。两轴run2增量复审已通过，代码/恢复tag已正常push，中文PR #622已OPEN/CLEAN。下一步仅完成当前文档收口并push，不重跑测试、不merge PR。

## 审查发现与最小设计
- 规格来源 docs/P13-mpv-vulkan-capabilities.md:106,111：设备不支持所选路径时必须显示回退说明。
- 直接证据：VulkanCapabilitiesTest.softwareRenderingDoesNotRequireHardwareBufferImport 的 [V12,V12,1,0]；MPVLib.isVulkanRendererAvailable 仅测试 ordinaryCandidate；MpvPlayerEngine.buildConfig 对普通硬解测试 supports(true)。PlaybackPerformanceDialog.mpvRenderText 因而在仅软解候选设备误报 Vulkan。
- no-change 保留错误；把全局普通候选改为硬解能力会错误禁用合法软解，拒绝；选择只补摘要“Vulkan 仅软解可用，硬解回退 OpenGL”，保持实际 renderer/native/回退逻辑完全不变。沿用官方/源代码 P13 已记录证据，不新增native/算法/依赖研究问题。
- 范围：PlaybackPerformanceDialog.java，三语 strings.xml，新测试 PlaybackPerformanceMpvRenderSummaryTest.java，本记录、master index。guard C135-beta-merge-dev2-20261203 已在无变更条件下重启声明准确范围，保护脏文件0。
- 验收：软件候选缺导入给出条件说明，完整导入和既有严格1.3路径仍显示Vulkan，不可用显示OpenGL回退；同样软件可用判断不变，双端Java编译。纯摘要逻辑/文案更正不改布局，无需新的视觉对照。
- 复用C134已验收111通过/1跳过及49native/14JVM/双APK/ELF16KB证据，仅重验本次摘要逻辑。不以API33+真实Vulkan/Surface/AHB/DV或性能未实测冒充通过。

## PR 七个已提交来源（beta..dev2）
|完整 commit|处置|
|---|---|
|f4bbd450eb06e9b3d960b3d6ce4b0ee32d55a64f|纳入C134探针与回退|
|d0c0efc33fa3b3c8f92370f9208a380c1ce43c33|保留历史设备证据|
|89fbfe44d4bb811ee8029cc6161cbfa544b67539|保留历史诊断|
|d2cf81afda92dba675890e7c636735c59268dfda|纳入配置和初始无视频恢复|
|b0d836de0fca05f4cc9edc56e6f73a627f9027c8|纳入实际解码刷新，保留本地composer|
|69ec1d23a010b5413d271482172f817ea61e54bd|保留C134真实双父合并与本地修复|
|ac26f0ac285dd862f1e7b5a92a82c9837a8fa5d0|保留C134验收记录|

## 交付与回滚
- 修正验收后task guard finish原子提交和annotated recovery tag；只push当前dev2与本次C135 recovery tag。创建中文PR到beta，不直接merge。
- C135摘要修正用git revert当前任务commit回滚；C134功能整体用git revert -m 1 69ec1d23a010b5413d271482172f817ea61e54bd；不reset或移动发布标签。
- 路由：Session没有记录allowlist，子任务使用工具枚举的deepseek-official/gpt-6.1-sol，不声称该路由被授权。
- 13:15 CST重新估计目标13:25；13:25时生产更正、23项GREEN和双端编译均完成，Standards run2已回收，等待Spec run2最终验收；无需新增设备/原生构建。

## 验收与交付进度
- RED证据：build/C135-verify/red-render-summary-fixture-fixed.log，4项测试1项期望失败（软件候选缺导入时误报Vulkan），初次compile的测试API调用已按本地API纠正，不作为产品RED。
- GREEN证据：build/C135-verify/green-render-summary.log，BUILD SUCCESSFUL 1m46s；4类23项测试0失败/错误/跳过（summary4、capabilities9、fallback5、builtin5），XML已保存在build/C135-verify/reports-green；Mobile/Leanback ARM64生产Java编译成功。
- 最终生产差异只有PlaybackPerformanceDialog.java条件摘要与三语单行文案；probe、native、renderer选择、布局完全未改；纯逻辑/文案不触发新的UI视觉证据要求。C134已打包APK是本摘要修正前的基线，不能声称本次新摘要已存在于旧APK。
- Standards复审run2：0硬规范违规、0新增行动smell；原重复谓词是维护建议非缺陷，按窄范围不扩重构。Spec复审run2明确P2已关闭、0新规格发现；实际dialog summary/真实能力构造与availability逻辑经RED/GREEN验证。Lead验收通过，立即guard finish和push。
- 中文PR正文位于忽略路径build/C135-verify/pr-body-zh.md，已通过gh pr create提交，不纳入代码提交。

## 最终交付坐标
- 代码/验收commit：b4ae376831bc9fc3ebdb12d069f8aaee1ef61985（fix(mpv): 明确仅软解 Vulkan 的硬解回退提示）。
- Annotated recovery tag：recovery/C135-beta-merge-dev2-20261203/20261203132902-b4ae376831bc；task guard报告0s创建成功。
- 普通非force push返回成功：origin dev2从6be30ca849c9c4338fc875d5c8872d46ca87531a推进至b4ae376831bc9fc3ebdb12d069f8aaee1ef61985，且只新推送上列C135 tag。
- PR：https://github.com/Silent1566/webhtv/pull/622，标题“MPV：加入 Vulkan 能力检测与有界软解恢复”，中文正文包含变更、beta已同步、验证/旧APK边界及未验证项。GitHub返回base=beta@5743a6d95047adb8323177f4c577c55a2ba3cd1e、head=dev2@b4ae376831bc9fc3ebdb12d069f8aaee1ef61985、state=OPEN、mergeStateStatus=CLEAN。没有直接merge PR。
- 当前仅docs/C135与master index交付坐标闭环，不改变已审查source、不构建、不重复成功测试。该文档收口也由独立guard生成提交/tag并正常push当前dev2。下一动作：维护者审查PR #622；本会话不自动合并。
