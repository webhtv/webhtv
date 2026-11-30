# C-TV-PERF-27 — 普通站源测试夹具 Range 语义对照

## Recovery anchor

- 目标：修正 C22 设备测试的 HTTP fixture，并对照请求 Range 仍返回完整 200 与正确单段 206 的两种行为。只涉及测试，不改产品播放器。
- dev4 基线 `9c4dac564bba95ba54dd5fdc6cea1e6629fcbbc1`，守卫 `C-TV-PERF-27-fixture-range-ab`。范围仅 `TvOrdinaryPlaybackFirstFrameDeviceTest.java` 与本文；原有 C16 文档和共享索引的两处脏路径受保护。
- 已完成：最终单夹具 ARMv7 隔离构建、验签、固定媒体哈希核验；HTTP 十个线级契约和 12 个独立 PID 的六对真实 A/V 通过。Lead 重新读取所有原始日志并独立复算响应字节、时序和计时，核对源码与成功构建的保存版本逐字节一致。
- 判定：修正 fixture，默认普通媒体测试支持 Range；只有显式 `tvRangeFixture` 和 `tvRangePair`/`tvRangeArm` 参数才启用旧完整200对照。两臂首帧和音频各只有 3/6 对更快，不能声称 Range 带来稳定起播提速。
- 唯一下一动作：后续性能实验以 Range 正确的夹具重新建立基线；不把 C22–C26 完整200下的时间当成正常 Range 站源瓶颈或生产优化收益。若继续产品优化，优先用实际低配电视或用户代表场景，不延长此合成 loader 归因链。

## 依据与范围

C26 的五个隔离 PID 均出现 `RESULT_SEEK`；最长 read 间隙内有 DataSource open/close，窄窗栈进入 `OkHttpDataSource.skipFully` 与 Okio discard。旧 C22 fixture 不解析请求头，对媒体总返回整个文件200。固定 Media3 本地 `OkHttpDataSource.java:323–340,464–...` 明确说明：非零 position 收到200时会本地读取/丢弃此前内容。这证明旧测试存在不支持 Range 的限定，不证明真实站源必然存在相同代价。

当前只处理隔离 fixture 的单段字节范围：
- 支持 `bytes=start-end`、`bytes=start-` 与 `bytes=-suffix`，终点超EOF时裁剪；响应206、准确Content-Range、Accept-Ranges及对应字节切片。
- 数字溢出、无有效范围或起点越界等返回416及 `Content-Range: bytes */size`；不实现多段 multipart Range、条件请求等完整HTTP服务器能力。
- `ignore` control 对有效Range返回完整200；`honor` treatment 返回206。通过每请求审计输出Range头、响应状态、实体起点/长度和源长度。无凭据、用户配置或媒体内容进入日志。
- 普通 C22 opt-in 路径默认使用修正后的Range响应；保留旧报告标签但不能与历史完整200样本当成同条件A/B。

## 验收与执行记录

初始19:05 CST的估时已因宿主脚本/路径和验签层级错误显著超出。首次host端SHA门禁拒绝的是误用旧任务清单，不是已证明APK损坏或源不一致；该次未安装临时包。最终直接复用正确的 `cold-first-frame-tv32/run_first_frame.py` 安全helper，仅写本任务产物清单，未覆盖旧任务的已验证资料。全量AndroidTest编译另遇既存 `OriginIsolationPlaybackTest.java:464` 对此变体不存在的 `R.id.errorText` 引用，未修改该测试；本次成功构建限定了本fixture，**不代表全套设备测试通过**。

最终契约版构建命令：
```text
./gradlew.bat -I F:/temp/webhtv-tvperf/ordinary-first-frame-tv32/tv32-ordinary-av.init.gradle :app:assembleLeanbackArmeabi_v7aDebug :app:assembleLeanbackArmeabi_v7aDebugAndroidTest --offline --console=plain
```
构建8m43s退出0；单一Java测试输入。签名、ARMv7-only目标、测试归属、无共享UID/冲突provider、DEX协议标记和固定媒体SHA由已复用的安全helper核验。源和产物留在 `F:/temp/webhtv-tvperf/ordinary-range-fixture-ab/`：`contract-built-source.java`、`build-contract.log`、`verified-apks.json`、`http-contract.log`、`pair-{1..6}-{ignore|honor}.log`、`sampling-audit.jsonl`、`default-optout.log`。

- 固定媒体：960×540 AVC+PCM、7,277,511字节；SHA-256 `2512e6905fd36fdc8fa7617a0b89ac13cff4c453cd9bbb6e61efde8a4d56a6a9`。
- HTTP契约：1/1测试、10次真实本地HTTP请求，验证200全文、封闭/开放/suffix范围、EOF裁剪、越界/反向/溢出/空范围416、旧200控制；有效响应内容长度和字节切片逐一比对。
- 播放对照：每臂独立新进程，奇偶区组镜像顺序，12个不同PID、12/12 instrumentation通过。两条80集线路，实际第二集聚焦、遥控OK、目标URI一致、AVC960×540、真实视频首帧和音频播放位置推进；两信号后900ms单次核验至少3帧、同媒体播放中、位置≥450ms。无周期主线程轮询、不清系统缓存、不拼接旧样本。
- 默认无opt-in：`INSTRUMENTATION_STATUS_CODE: -4`，没有播放测量行。离线解析接受12臂，拒绝7类错误，包括响应状态/字节偏移错误、汇总不符、PID归属错误和重复PID。

## HTTP Range 原始结果

两臂每次都实际请求三个范围：`bytes=0-`、`bytes=7277443-`、`bytes=28638-`；对应非零部分为68字节与7,248,873字节。每条审计的状态、起点、长度及总长度都由Lead依据原始请求重新计算，与汇总相符。

| 六个样本合计 | 忽略Range控制 | 正确Range响应 |
| --- | ---: | ---: |
| 实际Range请求 | 18 | 18 |
| 206响应 | 0 | 18 |
| Range被忽略并返回200 | 18 | 0 |
| 请求范围的字节总和 | 87,158,712 | 87,158,712 |
| 针对Range请求声明的响应体长度合计 | 130,995,198 | 87,158,712 |

正确响应少声明约33.5%的实体长度。这是仅针对这些Range请求的**响应体长度/切片**，不是实际socket发送量、总应用流量、用户网络节省或缓存收益证明，早关连接可能导致实体未完整写出。

## 起播时间：无稳定提速结论

| 指标 | 完整200中位(ms) | 正确206中位(ms) | 成对中位提前(ms) | 正确206更快 |
| --- | ---: | ---: | ---: | ---: |
| OK→所选集首帧回调 | 1159.1 | 1381.7 | +60.6 | 3/6 |
| OK→音频位置推进回调 | 1373.7 | 1608.7 | +3.9 | 3/6 |
| 首次媒体请求→首帧回调 | 749.1 | 796.0 | −28.3 | 3/6 |
| 首次媒体请求→音频位置推进 | 975.8 | 1134.5 | +46.1 | 3/6 |

OK→首帧逐对差为157.708 / −36.597 / −440.480 / 181.955 / −1000.253 / 394.677ms（200减206，正数代表206更早）。方向不稳定，保留所有慢样本，不重复采到达标。成对差中位不是两列中位相减。修改夹具证实HTTP语义差异，但本轮没有loader内部CPU探针，**不能量化C26间隙在206下消失多少，更不能确认生产端到端起播瓶颈或收益**。所测为Android9模拟器和本地固定片源，不是物理屏幕呈现、真实可听声音或低配真机结论。

## 保护、审查与回退

驱动核对原APK和主偏好文件在本轮开始/结束SHA一致，清理前确认临时包仍为本轮已核验散列；两个临时包均卸载。Lead另行读回原APK、确认两个隔离槽为空，重新解析12份原始日志、核对12不同PID及36条Range响应，确认最终源码等于成功构建的保存版本。原安装不覆盖、设置不修改、不导入备份。

本次发现并处理的风险：旧签名清单错位改为本任务独立清单；连续会话状态干扰改为每样本独立PID；单凭服务器长度不能声称实际网络字节，报告明确限制；旧无Range基线不能代表所有生产站源，本记录撤销该外推。未改正式播放器或参数；仅fixture及本文入提交，不纳入原两份C16脏资料。不推送。可用本地 `recovery/C-TV-PERF-27-fixture-range-ab/` 标签定位本任务回退。
