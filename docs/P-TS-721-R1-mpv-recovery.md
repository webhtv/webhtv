# P-TS-721-R1 多节目 TS 续播和软解恢复

## 决策与验收

2027-01-02 UTC+8，用户确认先实施 P0，普通原画分段读取单独验证。上游 [webhtv/webhtv](https://github.com/webhtv/webhtv/commit/4e0caa5575473ec67921e6dcbb1abaeee253ea6f) 在 fix/mpv-ts-program-721 先验证再推送，不建 PR。下游 [Silent1566/webhtv](https://github.com/Silent1566/webhtv/commit/998e19c6f903c4d9de3aa81c7309725f92fc4fec) 独立验证后更新 [#723](https://github.com/Silent1566/webhtv/pull/723)。沿用 [P-TS-721](P-TS-721-mpv-programs.md) 的节目选择和手动切换契约。

- A 级，5561 上原片从 98.837 秒续播用 4 次 loadfile。硬解出画后触发 TS_MEDIACODEC_UNMATCHED，软解重复探测默认节目用时 6.597 秒，选定后到恢复另需 26.174 秒。另一次重复探测用时 7.701 秒。直接软解从 4232.606 秒续播用时 37.442 秒。各轮网络和断点不同，不能据此承诺固定提速。普通原画还出现短读和 HTTP 502。
- A 级，[锁定 mpv 的节目排序与选项](https://github.com/FongMi/mpv/blob/cca559b41ceb0bb7731cf6ef2e1f33276cd30c42/demux/demux_lavf.c#L1089-L1219)、[文件选项](https://github.com/FongMi/mpv/blob/cca559b41ceb0bb7731cf6ef2e1f33276cd30c42/DOCS/man/input.rst#L594-L607)、[FFmpeg 9.0.1 时间戳搜索](https://github.com/FongMi/FFmpeg/blob/177f090e0503b7e013922ca903bde14b1c375f18/libavformat/seek.c#L360-L491)。保持精确时间定位。现有 MpvPlayer.maybeSelectTsProgram 仅接受唯一明确候选，PlayerManager.retryMpvSoftwareDecode 和 MpvSoftwareFallbackPolicy 限制为本项一次。复用原生接口，不移植第三方代码，依赖、ABI、许可证、网络栈不变，无新算法或论文基准需求。

| 选择 | 结果和代价 |
| --- | --- |
| 维持现状 | 每次硬解失败都要重读一次默认节目，反复起播重复尝试失败解码。 |
| 直接使用原生配置 | 固定 edition 或 hwdec 会改变其他影片和用户偏好，不能表达单片成功条件。 |
| WebHTV 适配 | 只有已确认的自动节目才随本次软解恢复传递一次。重播保留首次节目探测，匹配来源、线路、分集、请求、配置和节目后才优先软解。短期内存记录不落盘，不打印地址、请求头或摘要。代价是软解较耗电，地址变化保守地不命中。 |

验收以首轮最多三次加载、恢复首条即目标节目和断点、同片重播无需再等硬解异常为准。检查手动选择、换片、直播和错误路径，无循环重试。不将普通线路无数据当作硬解失败学习。回滚用 git revert 本次提交，无迁移。

## 上游实现与验证

- SiteViewModel 在普通点播解析完成后给 Result 标记短期来源摘要，MpvPlayerEngine 将其与历史键、完整 HTTP(S) 地址、请求头、解码与输出偏好、mpv.conf 修改时间和大小一起计算摘要。仅进程内保存请求和节目快照的 SHA-256 摘要及时间，最多 16 项，10 分钟过期。地址、参数或配置变化可能使优化不命中。直播配置、预加载、时移、DRM、FEL 或禁止回退的请求不参与记忆，直出模式不强制软解。
- MpvPlayer 在自动选台出画后确认当前节目，只有指定 MediaCodec 告警触发的单次重建才传递 TsRetry。PlayerManager 为网络点播的自动选台软解重试沿用点播准备窗口 60 秒，比原先最多增加 45 秒。新播放器在请求一致时随第一次 loadfile 传入 edition 和 start。播放重启、已出帧、原生 hwdec-current 确认为软解，且原生位置和单调时钟都推进至少 3 秒、节目表一致才写入成功记录。暂停和拖动中断计时。重播仍检查默认节目和完整节目表，只在重开时传入文件级 hwdec=no。手动切换解码或选择节目清除记录，不改其他影片解码设置。
- 上游 Mobile ARM64 Debug 覆盖安装且设备 APK 校验一致，SHA-256 为 39029f090ad8fe0d2ea9aeaf4ae12e1b514310f5d290b7381935e5f3b3f82774。59 项定向测试和 Leanback ARM64 Debug Java 编译通过。5561 Android 9 模拟器，原片从 8338.421 秒播放，21:07:54 硬解异常，软解首次即 edition=2、start=8339.501。共 3 次打开，距请求约 31.1 秒恢复播放，21:08:10 写入记录。
- 从历史两次打开相同的 8361.291 秒断点，均 2 次打开且命中软解。第一次在 60 秒窗口结束时仍在定位，伴随 read_timestamp() failed in the middle。第二次首帧 11.958 秒，1920×1080，播放和音频时钟推进至 8384.061 和 8384.023 秒，AudioTrack 48 kHz，已核对连续画面。记录只证明减少打开次数，不能消除远程读取波动。未测试电视真机、听感或不同硬件性能。普通原画的分段读取另做实验，不随本次上游改动发布。

## Recovery anchor

- 上游 P0 已实测，回滚整体 revert 本次提交。保护原有日志及下游 .codex/config.toml。下一步依据上游独立分支提交在 dev1 保留下游代理、章节与缓冲逻辑并串行复测，按 [原任务的来源与致谢](P-TS-721-mpv-programs.md) 更新 #723。
