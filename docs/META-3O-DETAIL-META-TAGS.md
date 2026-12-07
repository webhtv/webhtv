# META-3O — 非 TMDB 详情标签

- 目标：非 TMDB 详情年份进入原有标签栏，隐藏独立年份行和无分类信息的“详情”标签；保留已匹配 TMDB 展示、评分、人员卡与匹配逻辑。
- 2026-12-06 22:43 CST，quick-fix，预计 8 分钟至 22:51。dev2 基线 c8ca9fc72ffeecad65965961be3d2f6edf95340b；原无 dirty。
- 仅 Activity、StandaloneMetadataWiringTest、本文件三个路径。沿用既有 chip 样式，不改全局布局与设计系统。
- 原因：getMediaTypeLabel 的无身份分支返回 detail_media_unknown；bindHeader 总是显示 displayHeaderSubtitle。
- 验收：先 RED 后定点 GREEN、一次 TV 构建、同一《逐玉》源页面/主题/视口 Before-After，年份只出现一次，详情占位消失，下方卡片保留；原子本地提交和注释恢复标签，不推送。

## 验收结果
- 生产改动仅 Activity：未匹配 TMDB 时隐藏 subtitle，在原有标签栏最前插入年份（优先 metadataOverlay 年份，回退 yearLabel）；无 TMDB 身份时返回空类型文字，addMetaChip 已有空值过滤，不再显示“详情”。有 TMDB 身份时保留原副标题与电影/剧集类型标签。
- 回归 RED：StandaloneMetadataWiringTest 共 21 项，新增 2 项准确失败。GREEN：Mobile 31 项、Leanback 27 项全部通过，无跳过；未运行全量测试。日志 /tmp/webhtv-meta3o/red.log、green.log、test-summary.json。
- TV arm64 debug 构建通过，日志 /tmp/webhtv-meta3o/build.log。仅安装隔离 com.silent.android.webhtv.meta3etv，不改普通应用或设置。
- 真实《逐玉》同站源、1920×1080、深色主题前后截图：/tmp/webhtv-meta3o/evidence/before.png 与 after-overlay.png。最终运行断言确认未绑定 TMDB、subtitle GONE、年份唯一、无“详情”，标签为 [2026, 剧情 / 爱情 / 古装, 中国大陆]，评分及简介正常。header-overlay-device.log：OK (1 test)。
- 截图验收曾截到测试退出后的桌面、以及元数据加载前的中间态，均未接受；改为测试内等待实际分类和评分就绪后再截图，未改生产逻辑。该采集修正使 22:51 目标延至约 22:57；没有扩展功能范围。
- 最终 diff 已复审、diff --check 通过；无未处置的本次范围内缺陷。

## Recovery anchor
- 目标与范围已完成；上述定点测试、构建及同场景视觉证据已通过。由 task_guard.sh finish 原子提交三个路径并创建唯一注释 recovery/META-3O-DETAIL-META-TAGS/<timestamp> 标签，不推送。回退基线 c8ca9fc72ffeecad65965961be3d2f6edf95340b；后续无待实施项。
