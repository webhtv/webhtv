# 合并最新 beta 并向 beta 提交电视性能优化 PR（2026-12-01）

## 范围与决定

- 用户明确要求：提交、推送、把最新beta合入当前dev4，再创建目标beta的中文PR；不自动合并PR、不强推、不改历史、不操作设备。
- L2-Clear / Lead-Core，运行1/3。工作分支dev4；基线cf428f00a1fd1c1864f51f587018fe298353717d，抓取后的beta为c2acd4c9867d712f47cf6b83cd5dd343e267eeff。远端dev4落后本地36/领先2，但这2个提交均已经包含在beta；所以只合入origin/beta即可保留全部远端工作。
- 守卫MERGE-BETA-TV-PERF-20261201，scope为beta相对共同基线的9个文件及本文。9文件：leanback与mobile的VideoActivity.java、leanback的VodListHolder/VodOvalHolder/VodRectHolder、FollowingPlaybackBridge.java、FollowingStore.java、FollowingContinueHistoryTest.java、VodPresenterRecycleTest.java。
- 原有脏文件docs/C-TV-PERF-16-detail-overlap.md、docs/upstream-player-dependency-merge-assessment-2026-08-20.md不在任务中、不提交。仓外F:/temp/webhtv-tvperf/beta-delivery-20261201/保存了合并前文件副本与SHA-256，合并不触碰这些路径，无需stash或丢弃。
- 2026-12-01 09:19 CST（UTC+8）定界；合并/审查3–5分钟、定向回归及双端编译3–8分钟、提交推送与PR2–3分钟；预计09:27–09:35。若构建慢只继续必要验收，不扩到全ABI/设备。

## 合并与冲突判定

- git merge --no-ff --no-commit origin/beta，自动合入追剧按季恢复历史/播放标识修复与对应双端入口。原36个电视优化/测量提交保留。
- 三个TV Holder的unbind发生同型冲突：本地db2c28ea3fe6052e8c96802e6f972abc2581609e要求clearClickItem防止回收条目引用/复用回调错绑；beta的eedcd69a09c2ee106e15b06e2550ff89c5811618要求Glide.with(ApplicationContext).clear以便Activity销毁后仍能回收。
- 解决为连续保留两者：先clearClickItem，再用binding.image.getContext().getApplicationContext()清理Glide请求。initView里的bindClickItem和复用监听器均不变。没有新行为、没有选ours/theirs整文件覆盖。
- beta的691dd8922f12f692a8f1c80a4e398e328be2fb28携带追剧续播修复及10项回归：按trackedSeason恢复所属历史、保留不透明的播放标识、同一配置/来源准确恢复，无跨季误续播。自动合并的实际差异已由Lead审阅。

## 验收与交付门槛

- 真实合并树上运行一个Leanback ARMv7定向Gradle目标：PR新增的18份回归 + 海报销毁/监听器复用/追剧续播/按季进度/恢复协调器/长剧集与徽标相关契约。另编译Mobile ARMv7 Java调用面；不跑全ABI，不生成或安装APK。
- 必须没有冲突标记，3个Holder同时保留两项保护；Beta新追剧回归与海报回收用例、之前TV优化回归都通过。
- task_guard finish本地原子merge提交及annotated恢复标签；随后非强制推送dev4和本次恢复标签，使用中文标题/说明创建dev4→beta PR，保留分支供后续审查。
- 说明严格区分已落地优化与测量夹具/归因阶段；不宣称模拟器验证等于真机或总体提速，不将修复Range夹具记作产品起播收益。PR应列验证范围和未做的设备验收。

## 合并树最终验收

- 三个Holder最终差异仅将Glide清理改为ApplicationContext；本地clearClickItem和bindClickItem仍保留。其余6个自动合并文件（含两份新回归）与抓取的beta逐字节一致，未混入自创修复。
- 本合并树一次Gradle验收：:app:testLeanbackArmeabi_v7aDebugUnitTest 选择28个suite，所有本分支新增JVM回归及追剧续播/回收/按季恢复/徽标/剧集去重相邻契约；同时执行 :app:compileMobileArmeabi_v7aDebugJavaWithJavac。--offline --console=plain，2分43秒退出0。28份开始时间后生成的新鲜XML合计209项，失败/错误/跳过均0；Mobile Java编译成功。
- suite清单与统计：F:/temp/webhtv-tvperf/beta-delivery-20261201/targeted-suites.json、merged-test-summary.json；完整日志merged-verification.log。不代表全测试矩阵、设备或APK验收，未构建/安装APK。
- Lead完成最终冲突差异审查，git diff --cached --check通过，无未解决冲突。两份原始dirty文档的实读SHA-256仍等于merge-baseline.json，保护通过，不进入提交或PR。
- 已处理的风险：remote/dev4领先2个提交由beta祖先链完整覆盖；三Holder冲突同时保留点击引用清理和销毁态Glide安全；追剧恢复由新旧定向用例通过。未发现需要扩界处理的新缺陷。

## Recovery anchor

- 运行1/3，最新beta合并与3处冲突解决、209/209定向测试及Mobile编译已通过，Lead验收完成；两份既有脏文档原位保持，不需恢复stash。
- 本任务仅9个合并文件及本文；通过task_guard finish原子merge提交与annotated恢复标签闭合。没有推送beta、自动合并PR或改写历史授权。
- 唯一下一动作：本地闭合成功后立即普通推送当前dev4和本次标签，再创建dev4→beta中文PR；提交和标签以finish成功输出为凭证。
