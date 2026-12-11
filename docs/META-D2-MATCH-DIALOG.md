# META-D2 — 手机匹配弹窗紧凑布局

## 范围与决定
- 用户批准推荐方案：保留弹窗，来源名单行、状态独立，输入空间优先，空状态按内容收紧，结果和键盘受可用高度约束；TV与匹配流程不变。不做底部面板。
- quick-fix / Lead直接执行。dev2基线8e24e906215a8cb5edfd0f2654aac4d5f6f0e100；guard META-D2-MATCH-DIALOG仅含MetadataMatchDialog.java、dialog_metadata_match.xml、MetadataMatchDialogTest.java和本文。19个既有dirty paths保护，人物页不纳入。
- apple-design评估可读性、层级、空间和触控；保留Android Material控件。已批准的局部布局修正，不扩展网络能力。

## 实现与验收
- 手机标题/徽标分层，20dp水平内边距；来源按钮单行/48dp触控高，状态独立、按钮保留完整无障碍描述，选中态使用主题primaryContainer；搜索和底部操作缩减视觉权重。
- 手机窗口AT_MOST测量内容高度，受640dp上限与IME可见区域限制；TV不执行手机设置，新增状态行默认GONE。
- JUnit先RED：新增2项失败、既有5项通过；实现后GREEN：7/7。日志/tmp/webhtv-meta-d2/{red,green}.log。原匹配/取消/缓存/pin/native-match回调未改。
- 真实Activity/弹窗/Repository接内存Provider的设备夹具仅在/tmp/webhtv-meta-d2；隔离包meta3ephone/meta3etv。固定样本不代表网络匹配成功。

## 验收中发现并处理
- 初版手机截图发现LightDialog外壳上下各24dp inset未计入，导致输入框底边和空状态被裁切。新增回归先RED（7项中1项失败），按window background padding计算内容可用高度和总高度后GREEN 7/7；修正版截图可见完整边框与空状态。日志：red-insets.log、green-insets.log。
- 选中态改用ThemeController的实际应用主题token，避免基础Material紫色与应用蓝色混用。
- 初始waitForIdleSync阻塞：保存同场景Before后仅停止隔离包，改用有界双帧检查。TV的Back即时断言改为等待异步事件完成；TextInputEditText可见区域含父布局提示区，裁切断言改为可见高度不小于实际控件高度。未跳过生产行为验收。
- 双端arm64 main+AndroidTest构建成功（build-insets.log）；TV完整夹具OK (1 test)，包含24条结果滚动、底部操作可见、Back关闭弹窗但保留详情页、中英文截图。手机修正版名称单行、触控尺寸和空状态裁切检查通过；IME程序请求和真实点击均未显示键盘，旧版同设备也复现，仍不作为通过。

## Recovery anchor
- 用户明确选择“先收尾界面优化”：本次按已通过的视觉与交互范围验收，软键盘显示及遮挡验证留待另行处理，不扩展设备输入法排查。手机整条夹具因最后IME断言失败，不报告为全通过。
- 交付范围为两个生产文件、一项测试和本文；通过task_guard原子提交并创建本地恢复标签，不push。完整证据根目录/tmp/webhtv-meta-d2；TV验收日志tv-insets.log，手机诊断phone-diagnostic.log。
- /tmp空间不足已将本任务重复基线APK移至/home/maple/.cache/webhtv-meta-d2-evidence/baseline；未删除其他文件。
- 手机修正版phone-diagnostic.log：除IME显示门槛外，名称单行/48dp触控、410dp空状态、24条结果滚动与底部操作可见、Back保留详情页、中英文布局均通过。最终中英文与结果截图已目视复核。
- 旧版同设备同夹具对照phone-baseline-keyboard.log/phone-baseline-geometry.log：before-keyboard同样shown=false，frame=(0,72)-(1080,1920)；新旧IME均报告mInputShown=true/mIsInputViewShown=true，但屏幕未见键盘。输入法显示/遮挡验证仍未通过，未称作本次回归或已通过，交由用户决定验收范围。对照后已install -r恢复修正版（phone-restored.log Success）。
- 夹具仅临时修改内存interfaceKey并finally还原，不保存或改源地址；仅安装隔离包，未触碰正式包、5561端口或系统输入法配置。
- 回滚仅本任务文件/完成后revert本任务原子提交。
- 下一步：执行guard finish提交并打本地恢复标签；本次不继续IME排查，人物页既有工作保持原状。
