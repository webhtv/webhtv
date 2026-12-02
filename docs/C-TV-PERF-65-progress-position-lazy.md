# C-TV-PERF-65 — 总时长未知时延后读取屏显进度

电视播放界面每秒刷新。左下角的点播进度需要总时长和当前位置。基线中的 `setBottomLeft` 先取位置再查时长，时长无效时随即隐藏文字。位置读取会通过 `PlayerManager.getPosition()` 调用播放器的 `getCurrentPosition()`。相邻的 `setMiniProgress` 已按时长、位置的顺序读取。

本轮把文字绑定里的位置读取移到时长检查之后。有效时长仍逐轮采样，第一次取得有效时长就显示当时的播放位置。范围为屏显控制器、现有的底部文字绑定测试和本文。回退方式为单独 revert 本次提交，基线为 `dev4@6914ed9d1178e0c5489749571fc1347005f30568`。

## 验证

复用现有的播放器读取计数器和真实文字视图，连续传入零、Media3 的 `C.TIME_UNSET` 及其他负时长共五次，检查隐藏状态、原文字和位置读取次数。随后传入总时长 120 秒、位置 17 秒，检查恢复的第一轮文字和读取次数。回归范围为 ARMv7 Leanback 的 `PlayerOsdBottomBindingTest`。

在旧实现上，五轮隐藏期间记录到五次位置读取，其余文字、显隐和恢复断言均通过。移动位置读取后，同一用例记录到零次。总时长恢复的首轮读取一次位置，立即显示 `00:17 / 02:00`。

`./gradlew.bat :app:testLeanbackArmeabi_v7aDebugUnitTest --tests com.fongmi.android.tv.ui.custom.PlayerOsdBottomBindingTest --offline --no-build-cache --no-parallel --console=plain` 在 35 秒内完成。8 项测试全部通过，涵盖进度及网速文字绑定、直播和控制栏显隐、负位置及小时边界。
