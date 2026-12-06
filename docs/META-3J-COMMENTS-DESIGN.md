# META-3J 评论阅读设计

## 目标与决定
2026-12-06 15:07 CST，dev2 基线6310791bc983853fb83aa8764f30fc81b105adba，quick-fix，初始脏文件0。用户确认“重做阅读面板”：详情摘要保留、完整面板固定分类与底部操作、正文独立滚动；短评删除原文入口，长评保留；两类评分共用五星+10分数字，TV焦点到查看更多时上方至少一条完整摘要可读。无评论隐藏规则、匹配/取数、分页、重试、推荐/图集/人物等既有功能不改。只用192.168.50.3:5557上的meta3etv/meta3ephone隔离包；正式设置只读保护，不push。

## 决策依据与方案
- PC现成标准：/home/maple/.dsh/worktrees/webhtv-pc-d700b86c/dev3/apps/desktop-flutter/lib/ui/external_rating_stars.dart:1-120（既有工作树，访问2026-12-06，A级实现证据）。独立评分行、五星半星、10分数值，未评分不用空星冒充0分；统一读屏描述，装饰星不重复朗读。采用而非重新定义。
- apple-design随附Apple HIG：references/hig/{layout,accessibility,typography,color,buttons,scroll-views,modality}.md（/home/maple/.agents/skills/apple-design，访问2026-12-06；官方文档本地摘录，A级设计指导）。采用内容优先、稳定层级、足够目标尺寸、非仅颜色区分焦点、维持阅读上下文，跨平台不照搬Apple控件。截图证据显示当前蓝色大标签压过正文、短评原文入口重复、更多按钮聚焦时摘要移出视口。
- WebHTV现状：MetadataCommentsView.java:53,195,240；MetadataCommentsDialog.java:96,310；layout/adapter_metadata_comment.xml与dialog_metadata_comments.xml；TmdbDetailActivity.navigateMetadataComments/scrollDetailChildIntoViewNow。已有固定dialog容器、共享controller和内联摘要，保留生命周期与数据责任。
- 比较：不改不能解决可读/焦点问题；只照PC页内全部展开会拉长TV详情并增加遥控成本；选窄适配：统一图形评分/控件样式、保留独立完整阅读面板、摘要感知滚动。用户已选择该推荐方案。无上游合并、协议/依赖/ABI/安全/性能算法变化，PR/论文/benchmark类证据不适用；既有PC实现和平台HIG足以决定本次局部视觉交互，不作泛化检索。

## 边界与执行
允许路径为guard META-3J-COMMENTS-DESIGN的19个明确文件（初始17个；16:17用户批准增加TmdbHeaderView与mobile VideoActivity手机阅读入口接线）。三路互不写同文件：
1. 共享组件：MetadataCommentRating.java、MetadataCommentRatingView.java、MetadataCommentsStyle.java、MetadataCommentRatingTest.java、两份metadata_comments.xml。
2. 页内/TV/手机入口：MetadataCommentsView.java、TmdbDetailActivity.java（仅评论滚动接线）、MetadataCommentsViewTest.java、StandaloneMetadataWiringTest.java、TmdbHeaderView.java、mobile VideoActivity.java（后两者仅评论面板回调）。
3. 面板：MetadataCommentsDialog.java、两份comment布局、MetadataCommentsDialogTest.java、MetadataCommentsWiringTest.java。
Lead独占InlineMetadataDeviceTest.java与本文档，负责原始/最终截图、保护哈希、集成构建与验收、原子提交及注释恢复标签。

### 冻结接口
MetadataCommentRatingView(Context)和(Context,AttributeSet)，bind(double rating,int ratingScale,String sourceLabel)，setTextColors(int primary,int secondary)。MetadataCommentsStyle静态方法tab(TextView,boolean selected)、action(TextView)、row(View)。样式用本地theme色和清楚但克制的焦点轮廓，焦点态与选中态必须区分；不可每次bind抢焦点。资源新增归组件任务独占，其他任务沿用已有string id。

## 验收
- 两宿主/两端短评无原文焦点；长评安全原文入口保留；五星/半星/未评分语义一致、单行数字稳定。
- 面板固定tabs/footer；分页、错误保留、重试、关闭恢复焦点和controller生命周期不回归。
- TV真实按键到查看更多仍可见至少完整末条摘要，焦点往返相邻行不跳级；无数据/仅长评/禁用仍有效。
- 同设备/视口/主题Before+After截图人工阅读；focused单元+双端ARM64隔离构建和必要仪器用例。正式24项受保护设置哈希不变。
- 完成原子commit和恢复tag，不push；回滚revert该任务commit，基线恢复标签recovery/META-3I-COMMENTS-EMPTY-FIX/20261206143954-6310791bc983。

## 实施与独立审查
三路run1/3交回，Lead已读取生产diff、评分/焦点/布局及新增回归。组件7个纯Java测试、面板4个离线JUnit接线+16静态检查、页内16个接线测试和SDK编译为代理证据，非最终Gradle或设备验收。Lead新增短评无原文、共享无焦点评分及真实DPAD下查看更多完整末条摘要可视断言。已保护正式24项hash，保存旧版同场景5557 TV/手机隔离包截图至/tmp/webhtv-meta3j/evidence/before-*。遗留Meta3cCommentsDeviceTest的旧入口/原始评分预期属于早期显式opt-in夹具，当前构建仅编入已更新Inline与Live仪器类，不作为本次验收路径。

15:30离线Gradle在settings插件解析失败，实际jar/pom在缓存但offline元数据不可用；不改构建文件，转常规解析已进入两端实际Java编译与单元测试。15:40目标已延期告知，取消可选工作，完成本次必要验证/截图/提交为唯一收敛路线，预计15:55（取决于本次构建与实机断言结果）。

15:59实际结果：临时离线Maven缓存触发Gradle解析异常，已弃用；原构建路径加网络超时后两端生产Java均编译，TV app/test APK完成，未改仓库构建配置。focused TV单元51项50过1失败，MetadataCommentsDialogTest:399长文高度前提失败，交comment-panel run2/3诊断（禁止弱化滚动验收）。5557仅meta3etv及test更新，实机6项5过1失败：原生TV More焦点未保留完整末条长评摘要；独立详情同断言通过，交comment-inline run2/3修复。日志/tmp/webhtv-meta3j/{build-final.log,tv-instrument.log}；After /tmp/webhtv-meta3j/evidence/after-tv。TV旧standalone-comments-dialog截图实际为页内More，不能作为匹配的模态Before；新面板须After-only明确说明。

独立审查发现手机仍保留页内加载，两个入口不能触达阅读面板；补齐将新增TmdbHeaderView/mobile VideoActivity两个边界文件。已通过问题工具请求扩围（超时后按协议在回复中给两选项），待用户选择，不自行扩大。该问题和上述两项失败均阻塞提交。15:55预计已因真实门禁失败延后，取消所有可选检查，必需返工+重验收预计约15分钟，手机范围另依用户选择。

16:08三路run2/3已交回并完成Lead定点diff复核：页内按真实NestedScrollView的clipToPadding补偿请求矩形，真实缓存几何回归先红后绿；共享评分显式解析margin（AOSP/实际Android LayoutParams证实旧物理边距根因），修复首帧及LTR/RTL/横竖切换，缓存JUnit10项过；长文测试方法启用Robolectric NATIVE文字测量，所有原断言保留。Lead把仪器截图移动到断言前并补失败矩形详情，不弱化门禁。正式24项hash已比对一致（/tmp/webhtv-meta3j/protected-compare.json）。

## 最终验收与已路由问题
- 用户16:17批准的两个手机入口已接入同一阅读面板；手机5条预览，页码/分页错误重试在面板中；SHORT无原文，REVIEW只显示安全链接。评分五星/半星+10分、未评分、读屏均保留源语义。
- 子任务完成：component run2/3；panel run3/3；inline run3/3后Lead按R8接手视觉验收发现的对比度缺陷。长文NATIVE测量与真实非触摸焦点夹具修正后，阅读面板16/16两端均过；未削减长文高度/完整正文/上下滚动断言。
- 集成验收：acceptance-build.log成功（1m55s）；两端各46/46（View12+Dialog16+StandaloneWiring18），两端完整仪器acceptance-{tv,phone}-instrument.log各6/6。Rating8与Wiring4已在前序通过，不计作本次46项。
- 末轮截图找出手机浅色按钮被宿主文字色覆盖。两条路径均复现：setTextColors的直接覆盖，以及TmdbDetailActivity.tintTextTree整树染色。contrast-red.log与contrast-tint-red.log均红；保留内容色、恢复控件完整主题前景/背景配对后，contrast-tint-green-build.log成功（47s），View新增回归后两端各13/13、0跳过。
- 最终实机色值断言：contrast-tint-phone-instrument.log两个宿主2/2；TV独立宿主已过，同轮原生宿主RIGHT焦点超时。仪器补输入前idle同步并断言短评真正持焦，保留原RIGHT断言/超时/失败截图，focus-sync-build.log成功、focus-sync-tv-instrument.log原生1/1。生产TV导航未为夹具另行改动。先前失败不作通过证据。
- 最终视觉：evidence/contrast-tint-phone/inline-evidence/{standalone,native}-short-more-control.png确认查看更多可读；与before-phone/standalone-inline-comments.png同设备/viewport/主题的页内对照确认星级与移除短评原文。contrast-tint-tv中独立More、focus-sync-tv中native-short-more-focus.png确认完整末条摘要与焦点按钮同屏。此前final-phone的错位截图弃用；固定头尾完整阅读面板After已审，无可靠旧modal，明确After-only。面板跟随本地主题（手机默认浅色、TV深色），不做透明正文。
- 安全/限制：只操作5557四个隔离app/test包；最后仪器结束后正式24项受保护设置哈希仍全部一致（protected-final-compare.json），未覆盖/清除正式包，无push。手机flavor运行于同一TV设备1920×1080/density280，不宣称物理手机适配完成；评论使用确定性离线fixture，不宣称线上取数/播放验证。证据均在/tmp/webhtv-meta3j，非持久CI制品。

## Recovery anchor
2026-12-06 16:54 CST，dev2 / base6310791bc983853fb83aa8764f30fc81b105adba；META-3J-COMMENTS-DESIGN批准19文件，初始脏文件0，验收通过；git diff --check通过。目标/范围/已定设计如上，发现的滚动、长文夹具、手机入口及对比度问题均已修复并定点复验；无未路由缺陷。当前唯一下一步：task_guard finish将本任务19路径原子提交并立即建立注释恢复标签，不push。回退基线recovery/META-3I-COMMENTS-EMPTY-FIX/20261206143954-6310791bc983；本任务提交与标签以guard的finish收据为准，避免为自指ID追加无意义提交。
