# META-3A — 字段来源优先级与多源评分

## 目标与授权
用户在 META-2 完成后要求“下一步”，延续最初已确定的完整元数据能力分阶段落地。此单元交付逐字段来源排序/启停及多源评分，手机/TV共同覆盖；图片聚合、评论、人物扩展、IMDb/Wikidata新来源在阶段3后续单元，不提前添加无消费者接口。

基线：dev2 / f3d443587c6df0a702352b9259736cbf736581ac，初始无脏文件，task_guard META-3A standard。PC只读参照commit a1a2ea98f31e38b8de73586999122070e119f26e。

## 已定契约
- 每字段独立顺序：TITLE/OVERVIEW/POSTER/BACKDROP/YEAR/GENRE/REGION/ACTORS/DIRECTORS。来源选项TMDB/豆瓣/Bangumi/当前站源；站源是本地快照，不是网络提供方、不能形成手动身份。
- 标量/现有文字字段按优先级取第一个非空；评分支持优先/聚合两模式，默认聚合TMDB+豆瓣+Bangumi。评分来源和原始分制保留，每来源去重，不平均。未支持的来源不显示，无IMDb占位。
- 字段来源可以全部关闭，含义是停止此字段增强，仍回退站源原始字段，不删除已有播放页面内容。评分空规则不新增评分，旧页面原有评分按已有逻辑保留。
- 默认基础字段顺序TMDB→豆瓣→Bangumi→站源，兼容 META-2。手动选择仍对非空规则优先，缺字段按规则补齐；显式空规则不重新启用手动来源。全局来源关闭仍优先于任何规则/手动选择。
- 每次resolve只按所需字段拉取；同一来源/同一作品最多匹配和取详情一次。已提供的TMDB展示快照不重复触发搜索/网络，也不覆盖内嵌资料原有source-first约定。
- 新评分列表保持DetailMetadata旧10参数构造与rating()兼容，消费者逐步读ratings()；列表不可变/每源去重、invalid剔除，不扩大Source枚举和身份格式。
- 新规则单独持久化，有版本/字段稳定机器名。非法/未知规则安全回退，合法空列表保留。恢复默认只重置规则，不清除元数据手动绑定/来源开关/TMDB配置/历史；任意有效规则变更增加现有policyRevision，旧异步结果丢弃。
- 设置沿用元数据页新增“字段来源与评分”。手机/TV通过选择来源、上移/下移、启停、评分模式、恢复默认操作；不要求拖拽。用现有对话框/焦点视觉，底部操作必须在横屏/IME下可见，单次触摸生效且DPAD可达。
- 渲染只动展示快照，不改Vod/Episode/TMDB匹配/季集/播放器/历史；rating刷新/晚到原评分保持同源去重，清空overlay恢复旧视图。

## 设计研究与替代方案
2026-12-04实际读取一手源码：PC core/meta_pipeline.dart:14–35,76–132,143–216,285–330（字段规则、未知值回退、按需优先/评分同源聚合）；services/external_meta_service.dart:26–36（人工选择对非空字段提到首位）；core/source_meta_resolver.dart:42–162（原始快照与逐字段合并）；ui/meta_sources_page.dart:15–135（恢复默认、顺序与来源启停）。Android metadata/DetailMetadata.java、MetadataRepository.java、MetadataPreferences.java 和双端Rating显示已核对。

采用窄Android适配：纯规则模块+现有仓储按需加载+不可变评分列表；不改=仍固定链/单评分不能满足目标；照搬PC15字段及Dart UI=引入未支持的协议/页面、违背最小交付，因此分成后续3B/3C。

官方API/认证/限速与来源条款继承META-2已读原文并保持现有适配器；本单元不新增或修改网络端点，所以新协议/上游PR/revert与学术论文不决定本次实现。成熟先例是上述PC已运行代码和其meta_pipeline_test/crawler_meta_pipeline_test，必须本地测试覆盖相同规则语义。无需依赖/原生ABI/包体变更；风险主要为额外请求、旧评分重复/被误藏、异步旧策略覆写与TV焦点，均纳入验收。

## 任务书与边界
A Lead核心run1/3：先写RED字段排序、空规则、手动优先、rating聚合/去重、来源只访问一次；最小GREEN。字段纯模型/仓储/偏好和对应测试，freeze接口后再委派。
B 规则设置run0/3：双端现有设置页+共用字段编辑对话框+两语言独立资源，只改分配路径；持久化/恢复默认/遥控操作/物理触摸测试。
C 评分渲染run0/3：三个既有Activity分文件并行；列出所有来源，晚到legacy去重、清除恢复、禁止重新发网络/重置选集。
D review/device run0/3：Lead读diff；双端目标单测/编译；fake providers两来源不同分数+规则修改/恢复和两配置人工匹配保护；物理footer与排序触摸/DPAD；截图Before/After，无可信Before说明。
E 通过后task_guard finish原子提交与恢复标签，不push。

## 回滚与验收
独立commit/tag可回退；新增规则key回退后忽略，原手动绑定/历史不迁移。可以一键恢复默认规则。任何发现回归返修并验证，不用“已记录”代替修复。

## 验证与修复记录

- 核心规则/解析RED→GREEN：纯JVM18项、首轮Android metadata/session93项；独立核心review run2未发现实质缺陷。字段设置run1局部4项，独立评分run2局部10项；原生run3修复TV异步评分刷新焦点和手机多行属性恢复。Lead已读最终diff。
- 宿主重启打断首轮集成；恢复后Android单测编译发现javax.tools/com.sun.source不在Android classpath，移除两项主机JDK-only语法检查，行为断言保留，实际Activity由Gradle分别编译。最终本轮手机194项、TV120项，0失败/错误/跳过；日志 ~/.cache/webhtv-meta3a/acceptance-final-android-test-fixed.log。测试时间戳已核对，不混入旧报告。
- 双端隔离APK构建成功，使用.meta3aphone/.meta3atv及各自.test；签名、instrumentation target与安装所有权通过脚本核验。产物/构建日志在 ~/.cache/webhtv-meta3a-device，未修改构建配置/依赖/原生库。
- 设备run3定位并修正夹具：Android 9设置页的ActivityScenario启动/全局idle等待阻塞，改为NEW_TASK启动、限定条件等待、短暂UI渲染间隔及finally显式finish；资源ID查找兼容隔离applicationId。TV旧设置入口首触摸只取焦点，保留生产行为、测试按实际交互点击；评分焦点测试先用DPAD退出触摸模式并聚焦真正可聚焦父chip。没有降级为隐藏view的performClick验收。
- 隔离手机首次安装的存储权限提示已确认归属.meta3aphone后处理，安装脚本加-g。权限/测试同步问题均在测试环境修复，没有改变生产权限代码。

## 最终验收（2026-12-04）

| 项目 | 验证结果与证据 |
|---|---|
| 手机flavor | 同一空闲设备192.168.50.3:5557，API28，1920×1080；OK (3 tests)，28.995s；~/.cache/webhtv-meta3a-device/5557-mobile/final-green/instrumentation.log |
| TV/Leanback flavor | 同设备隔离TV包；OK (3 tests)，28.908s；~/.cache/webhtv-meta3a-device/5557-leanback/final-green/instrumentation.log |
| 字段规则 | 实际设置入口、物理来源上移/下移/停用、评分优先/聚合、空规则、单次重置/取消及DPAD；完整可见Rect断言，两个配置手动pin和全局来源/TMDB设置保留 |
| 评分与播放隔离 | SOURCE标题+BANGUMI简介；TMDB7.3/10、豆瓣9.1/10、Bangumi87/100（独立详情格式87.0/100）分别保留，无平均/重复；关闭来源、空规则后清除；raw Vod/播放URL/集顺序不变 |
| 刷新焦点 | TV重绘保持评分行同来源焦点，选集行焦点不被抢；手机原生及融合头部评分可见 |
| 视觉 | Lead已读取手机规则重置、独立三评分、融合头部，以及TV空评分规则/原生三评分截图；各final-green/after目录含全部PNG与checks.txt |

视觉限制：本单元没有可靠的同场景Before，因此使用After-only并注明；测试彩条和假标题是本地夹具。手机融合额外检查通过直接header refreshTheme/show渲染入口，不宣称覆盖完整Fusion启动路由。测试无需公网，不据此保证各第三方端点实时可用。

证据修正：checks.txt是多次运行累计记录，其中旧说明字符串误写Bangumi87.5/100；实际fixture、断言及最终截图始终为87/100。Lead仅纠正该日志文案为87/100，不改变测试逻辑或验证结果。

安全：设备测试仅在5557空闲时运行任务自有包；5555/5561和主应用未覆盖/中断，设备最终回到Launcher。15:50目标因宿主重启、子任务中断及设备夹具阻塞延误，最终只处理验收必要问题，未扩展本单元功能。

## Recovery anchor

- META-3A：实现、核心审查、双端314项单元/定向回归、6项隔离设备测试及截图验收均已完成；当前基线dev2/f3d443587，无初始脏路径，PC只读。
- run记录：核心Lead1，规则设置1/3，独立详情2/3，原生评分3/3，核心审查2/3，设备3/3；全部已交回，无活跃编辑任务。
- 已处置风险：同源旧评分重复/晚到覆盖、TV评分行焦点丢失、手机多行恢复、Android测试编译与设备同步/权限；所有对应检查通过。
- 状态：已提交 `39945d03f635b769739966e3bc4d9b3f2872c52f`，恢复标签 `recovery/META-3A/20261204170700-39945d03f635`，未 push。
- 下一单元：[META-3B 多来源剧照与图片聚合](META-3B-gallery-aggregation.md)。
