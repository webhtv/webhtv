# E-SP16-DEV2-READY-ADMISSION-20261218 — 暂停后再心跳不销毁就绪槽

## Recovery anchor

- 上游 `8c8140cd6205a548723d1cbe1cf5ce9d5544dfef` 已先修复、验证、推送，本地以 `b39f6ab213c2fc4edc083ec4b9ba1da531b03adb` 合入。
- 本轮只修改当前工作区的五秒加载许可边界及设备回归，不更改上游许可策略。起始工作区干净；范围为 ExoOffsetPreloader、设备测试、本文和评估索引。
- `VideoActivity.syncNextEpisodeOffsetPreload` 暂停/内存门禁时先 `setLoadingAllowed(false)`，但每次心跳仍会调用 `preload`；旧许可前置取消会无条件清掉已就绪槽，违背只停止未完成任务的设计。
- Next action：验收已完成，生成本地提交与恢复标签，推送dev2并更新PR #673及流水线结论。

## 选择与验收

- 无修改将继续丢弃已就绪数据；仅合上游同源更新仍不能解决许可失效先cancel；适配只把有效同源就绪槽原位分支放在新下载许可之前。
- 保留来源/前驱/媒体ID/URL/headers/MIME/字幕/目标/偏移的全部一致性校验。不允许在暂停时新建或继续未完成任务，仍按五秒许可回收未完成槽。
- HLS验收：10秒真实已缓冲，晚期同URL刷新，禁止新下载，setLoadingAllowed(false)后再心跳，原Source仍可接管，首帧<3s且前帧新增媒体字节为0。
- 若签名URL发生变化，旧槽不冒充新URI；暂停只保留原完整槽等待以后决定。
- 回滚：`git revert <本次修复提交>`，回退许可路径和新增回归，保留已验证上游提交。

## Checkpoint 1 — dev2就绪槽保留与实际接管

- 红测 `dev2-red-hls.log`：真实HLS已缓冲后刷新同URL，暂停许可再执行preload心跳，旧版报 `paused subsequent tick must keep the completed slot`。
- 修复只调整许可检查顺序。同一目标、来源、前驱、偏移与媒体输入的已就绪槽，在未获新许可时保留；未完成槽取消，不重启或新建下载，变化的目标不能冒用原槽。
- `dev2-accepted-device-10.log`：5555 API28 Mobile ARM64设备10/10通过；HLS夹具要求10秒实际缓冲、同一MediaSource、最新Prepared，暂停后再心跳并阻断新segment响应后仍能出首帧。
- Mobile/Leanback各6类73/73定向回归通过；五秒许可失效清理、签名URL/字幕配置变更拒绝复用及片头片尾边界保留；独立只读复核ready。仓库不变量、治理45项通过。
- 现场《逐玉》第6→7集：20:56:44原槽缓冲10320ms；调试接口确认ready，定位在线片尾前29.5秒。21:36:41晚期解析，21:36:55.301片尾接管仍 `bufferedMs=10320 ready=true`，21:36:55.348为 `used_by_player`。解析在切集时尚未完成而取消；该次只证明原缓冲接管，原位采纳新解析由受控HLS回归另行证明。
- 边界：现场仍有1201ms重新就绪，随后在线片头按实际时长调整落点而seek；不承诺零等待或所有源无缝切换。此次已确认缓冲没有丢弃。
- 已安装APK与构建SHA256一致：`1b017e266fae03c4faaec6b5cc52c703e8a49bb2f940ad8af48f1f5941f309f1`。证据目录 `/var/tmp/webhtv-preload-retention.dMKifLrV/`，包含 `accepted-dev2-summary.json`、`live-state-jdi.log`、`live-seek-jdi.log`、`final-live-webhtv-debug-log.txt*`；未把日志中的私有URL/配置写入文档。
