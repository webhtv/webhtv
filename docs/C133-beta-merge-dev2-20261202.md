# C133 · dev2同步最新beta并提交中文PR

## 授权与冻结基线

- 用户于2026-12-02明确要求提交、推送、合并beta最新代码、PR到beta，中文描述；允许push dev2和新建recovery tag，不直接合并PR，不强推/改写历史。
- 原工作区干净；dev2基线 f3cf360b16c49b7457ffabe965fe6de33bd2d03d，C132音频小窗已提交并先推送origin/dev2及recovery/C132-upstream-sync-silent1566-audio-mini-20261202/20261202181335-f3cf360b16c4，推送成功。
- fetch后冻结origin/beta=3651d89b639cfefdf25bd54a9b381f55a4761521，共同祖先4c96fbe4ce25e8197be6f772e0e1295318e7de2d；双侧各3提交。beta实际增量4文件+28/-1，与C132的15路径无交集。
- 路由：L2-Clear，Lead-Core保护性合并+两路只读评审，定向验证。guard C133-beta-merge-dev2-20261202；6路径（4个上游source/tests+本文件+评估索引），初始dirty保护0。
- 19:10 CST起估计10分钟，目标19:20；只做4路径增量/接缝检查，双端编译和定向测试，不重复已通过的C132全量验收、不重建native/设备部署。

## 完整提交台账

| 完整commit | 内容 | 处置 |
| --- | --- | --- |
| 74d7903117725f42114d6817212be13e4e976bd6 | fix(mpv): reset gpu-next output after surface loss | 原样纳入已合beta的Java层修复及2测试增量 |
| 3ad7586f240b4c2b999ac79e81768dbbaf8f218d | dev1合并origin/beta | 保留历史，不重做原修复 |
| 3651d89b639cfefdf25bd54a9b381f55a4761521 | Merge pull request #619 from Silent1566/dev1 | 本次冻结beta tip，保留历史 |

## 决策与来源（2026-12-02）

决策问题：已合入beta的gpu-next Surface丢失修复是否可原样并入含C132音频小窗的dev2，而不丢失任一侧行为？

| 证据 | 等级/支持事实 | 影响与边界 |
| --- | --- | --- |
| 上述真实Git对象、4文件完整diff及测试 | A，视频Surface销毁时新增gpu-next特例，其他输出保持false；终止保护在detach内部保留 | 无同路径交集，选择真实merge、4文件与beta精确匹配 |
| https://github.com/Silent1566/webhtv/pull/619 的完整正文和mergedAt；74d7903117725f42114d6817212be13e4e976bd6 | B，来源已合入beta，记录71定向项及API28仅gpu而非gpu-next | 继承既有功能，不把来源宿主或API28证据冒称本次gpu-next实机验证 |
| https://developer.android.com/reference/android/view/SurfaceHolder.Callback，2026-12-02已读正文，更新2026-08-03 | A，Surface仅在created与destroyed间有效，销毁返回后渲染线程不再访问 | 生命周期不变量保持；本轮不引入新线程/原生API |
| docs/P4-3-mpv-surface-teardown.md:28-41,68-75,116-135及当前MpvPlayer:3980-4066,4210-4238 | A/B，既有terminal guard、FIFO、direct-VO先detach、OSD次序和重新bind；先例记录mpv-android pin 99a60ad2141d5ace94453590903c2c6b9a0a2443及vo=null历史 | 仅gpu-next瞬态恢复特例，不回退terminal/direct/同Surface resize规则；旧研究按其已记录revision引用，不虚构新查证 |
| mpv stable manual reader聚焦wid/force-window | 不充分提取，仅返回wid标题 | 不作为主张依据；不声称文档证明具体Android Vulkan恢复 |

无新依赖/lock/AAR/SO/JNI/包体所有权或许可变动；没有优化算法或性能收益主张，学术论文/吞吐基准不影响这次机械集成，故不扩研究。独立field证据以PR619已记边界为准，不重复无法证明gpu-next的API28设备场景。

备选：不合并会违背用户最新beta请求；整文件覆盖所有本地代码会丢C132，拒绝；真实三方merge并核对两侧不相交路径为最小、可逆方案，采用。保留gpu/mediacodec_embed与terminal保护，不修改自动下一集策略。实际Android13+ Vulkan息屏恢复未证，本轮不将继承边界改成新性能/设备结论。

## 验收与回滚

- [x] C132提交和恢复tag推送成功。
- [x] 最新beta完整3提交/4文件台账与原始PR来源核对。
- [x] 真实no-ff/no-commit merge，0冲突、beta 4文件与C132 15文件分别与各自父提交字节一致。
- [x] Standards/Spec只读评审各run1/3完成，无实质合并缺陷；一项旧注释偏差已限定修正并验证仅注释差异。
- [x] Mobile/Leanback ARM64 Debug Java编译及定向测试104项（MPV 86、音频18）通过，0失败/错误/跳过，原XML和日志保留。
- [ ] scope/whitespace/checkpoint门，guard原子双亲merge及即时annotated tag，push dev2和新tag。
- [ ] 建立Silent1566/webhtv的dev2→beta中文PR（标题、变更、验证、边界、回滚），核对远端head/base；不直接合并PR。

回滚本次beta集成用git revert -m 1 <C133 merge commit>；C132独立提交f3cf360b16c49b7457ffabe965fe6de33bd2d03d已公开，禁止reset/force。tag和合并commit用Task-Guard C133-beta-merge-dev2-20261202定位。

## 本地合并和验证

- 真实合并停在提交前，MERGE_HEAD=3651d89b639cfefdf25bd54a9b381f55a4761521，无未解决路径；按共同祖先增量核对4个beta blob和15个C132 blob，索引与工作树均保留各自父提交字节，没有跨侧覆盖、文件丢失或依赖/native变化。19:22后远端复核beta及dev2仍分别指向3651d89b639cfefdf25bd54a9b381f55a4761521和f3cf360b16c49b7457ffabe965fe6de33bd2d03d。
- 单次Gradle执行compileLeanbackArm64_v8aDebugJavaWithJavac及Mobile ARM64 Debug UnitTest，筛选MpvSurface、MpvOsdSurfacePolicy、MpvPauseIntentPolicy、MpvMediaReplacementCoordinator、MPV Queue和ui.audio；1m26s BUILD SUCCESSFUL。Lead解析15类原XML：MPV 11类86项、音频4类18项，104项零失败/错误/跳过。证据/tmp/webhtv-C132/beta-delivery/beta-checks.log和reports/。
- 19:20目标已过：分支来源/PR核对、两路评审及验证收口超出初估；停止可选工作，不重复测试或部署。

## 最终复审与Lead裁决

- Standards run1/3无硬规范违规；Spec run1/3无实质合并缺陷。terminal/direct/OSD/rebind及队列门控保持；新增测试覆盖策略与源码接线，不声称证明gpu-next异步实际恢复。
- Standards提出MpvPlayer.surfaceDestroyed旧注释未限定direct输出且遗漏gpu-next重置例外；Lead仅修改该三行说明。对MpvPlayer移除独立行注释后与beta精确一致，其他3个beta路径逐字一致；C132除任务索引外14路径与f3cf360b16c49b7457ffabe965fe6de33bd2d03d逐字一致。此为唯一beta源偏差，无需重跑已通过构建/测试。
- Lead接受104项宿主定向回归、双端Java编译及两路报告。未处理改动内缺陷为0；已识别风险分别处置为注释更正、保存两侧代码、PR明确继承设备边界，无新产品决定。
- Session未记录子代理allowlist；两路显式使用同一deepseek-official/gpt-6.1-sol，不声称逐任务授权。

## Recovery anchor

- 状态：C132已push；beta真实merge零冲突；104项/双端Java编译及两路复审完成，Lead接受；验证run1/3，仅待原子提交/tag、push和中文PR。
- branch dev2，HEAD=f3cf360b16c49b7457ffabe965fe6de33bd2d03d；无初始dirty，无native产物变更；基线/目标如上。
- 风险：来源gpu-next实机恢复未验，继承且明确披露；C132边界仍为18项宿主及截图/安装，不声称设备连续实播。
- 下一动作：执行当前guard finish生成双亲提交/tag，push dev2及新tag，创建并核对中文PR。
