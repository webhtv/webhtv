# C-DANMAKU-RICH-STYLES-TV-FIX — 5561 焦点与流光修复

## 决策评审

- **基线与范围：** 基于 `a5ff36eefdd121f5695ee0c682cf2150ac6a7c54`，延续已评审的原生特效弹幕方案（`docs/C-DANMAKU-RICH-STYLES-research.md`）；保持 Media3 本地 API、计时和播放契约不变。
- **不改：** 5561 当前能复现颜色选项向下跳过开关，且已设置的一次扫光只出现在完全入屏后的短窗口；不满足用户反馈验收。
- **换回未修改上游：** 不能修复 WebHTV 的特效开关焦点或既有富样式的扫描节奏，而且会移除当前应用定制行为；不作为适配候选。
- **WebHTV 适配（选择）：** 明确连通 Leanback 颜色芯片、开关与强度芯片；将单次扫描改为在弹幕整块可见区间内按播放时钟重复、间歇扫光。保留静态无动画、系统动画关闭时不动、同轨布局、局部微动/流光增强并发上限及持续掉帧保护。轻量帧差样本没有触发当前 `recordRichFrame()` 降级，因此本修复不放宽帧率阈值。

## 现场证据与实现位置

- `app/src/leanback/res/layout/view_danmaku_appearance.xml:419-424` 定义可聚焦开关；`DanmakuSettingPanel.java:321-338` 在关闭时禁用下游控件。此前没有明确 `nextFocusDown/Up`，5561 真实 DPAD 复现从 `colorDefault` 向下到 `richStyleStrengthStatic`，跳过开关。
- `build/danmaku-rich-style-dev/source/androidx/media3/ui/danmaku/DanmakuView.java:962-980` 当前只在完整入屏之后启动一次扫描；`RichDanmakuRenderer.java:162-179` 当前局部微动/增强扫描透明度为 0.32/0.64。
- 5561 `ANIMATOR_DURATION_SCALE=1.0`；一次 119 间隔采样中，`>=28ms` 为 `0/119`，当前降级计数为 `0`。这只能说明本次短样本未降级，不能代表长时间或更弱设备性能。

## 验收与回滚

1. Leanback 方向测试验证颜色芯片向下到开关、强度芯片向上到开关、开关向下到当前强度档；关闭后焦点仍可用且禁用子项不截断。手机 flavor 显式跳过电视专属断言。
2. Media3 测试验证静态零扫光、局部/增强末轮只有完整可见才启动、重复轮次与间歇静默、播放时钟稳定及 1/2 并发上限；像素对照使用相同样式和描边，只占用/释放扫光槽位。
3. 5561 最新 Leanback Debug APK 真实腾讯源播放下捕获静态/局部/增强三档实际弹幕输出；补丁重放、制品重现、双端定向测试及仓库治理检查通过。
4. 未覆盖完整 Gradle 测试矩阵和低端真机电视的长时性能；回滚保持为这次原子提交，不得只回滚 AAR/锁/散列中的一部分。
5. 本地完成提交与恢复标签，不推送远端。

## Recovery anchor

- **目标：** 修复 5561 特效开关遥控焦点路径，并确保扫光轮次不会在弹幕离屏前被截断。
- **验收：** 上述焦点边、完整末轮门槛、双端定向测试、最新 TV APK 的实际三档画面及治理检查；本地原子提交并创建恢复标签，不推送。
- **当前状态：** task guard `C-DANMAKU-RICH-STYLES-TV-FIX` 仍 active/upstream；分支 `Silent1566`，HEAD `a5ff36eefdd121f5695ee0c682cf2150ac6a7c54`；尚无提交或恢复标签。
- **RED 证据：** `build/logs/C-DANMAKU-RICH-STYLES-TV-FIX-review-red.log`；完整末轮门槛加入前 strength 1 以 `expected 0 but was 1` 失败；固定强度静态像素对照也在 review 中发现边框差异混杂，已由相同样式调用、仅切换扫光槽位的 `richFrame` 消除。
- **测试：** `build/logs/C-DANMAKU-RICH-STYLES-TV-FIX-pixel-control-final.log` 通过：Mobile/Leanback `DanmakuRichStyleTest` 各 20、`DanmakuSettingTest` 各 17，0 failure/error；Mobile 1 个电视专属 skip，Leanback 0 skip。
- **制品：** patch `fbdbba8398f4936c6e4ba9e8957f04b8a13f6372d2e174340ef02013af37a58e`；AAR `bb45bf972ef080654ecb6edcda35d923024574b040bde0e91be9addce6d68818`；sources JAR `90b64c9a1787b6ec850628eeb9b5508418a44cdc84385463a15df74e97ac1a3e`；只读重建、sidecar/lock 对照通过。
- **设备：** `5561` 已安装最终 Leanback APK，SHA-256 `871d1a3feb9d0eedac6135e76a05a137229506dbc723ddafb584f32f27f13726`。同一腾讯源《多喜一家人》第 3 集分别以静态、局部微动、流光增强录得约 12 秒实际弹幕（`/tmp/tv5561/final-{static,local,enhanced}.mp4`）；每段前后 `dumpsys media_session` 均为 state=3、speed=1.0 且播放位置递增。关闭后已恢复并核验 Enhanced strength=2；此前 DPAD 链及禁用时焦点恢复均在实机通过。
- **Review：** 独立只读复核 run 2/3 与 run 3/3 均为 ready、无阻塞缺陷；最后一轮确认 `richFrame` 保留描边并只变化扫光槽位。
- **剩余风险：** 未重跑完整 Gradle 矩阵；虚拟化设备上的短录屏不能代表低端电视长时性能。无未处理代码审查缺陷。
- **Final gates：** 最终 `git diff --check`、`python3 scripts/check_repo_invariants.py`、34 项 `test_agent_verification.py`、`bash -n scripts/build_media_deps.sh`、task-guard check 均通过；只读 Media3 制品复现为 15 class files、32 个无关条目保留。
- **下一步：** 仅剩 `bash .codex/scripts/task_guard.sh finish --verified "dual-flavor focused tests; 5561 DPAD and three-mode playback; artifact reproduction and governance checks" --commit-message "fix(danmaku): improve TV focus and sweep visibility"`，创建本地提交及恢复标签，不推送。
