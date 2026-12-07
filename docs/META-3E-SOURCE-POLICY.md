# META-3E-SOURCE-POLICY — 在线增强来源控制收拢

## 决策与范围

接续 [逐字段总览](META-3E-FIELD-OVERVIEW.md)。用户批准：保留一个在线增强总开关；移除豆瓣、Bangumi、IMDb 的独立开关，按字段需求启用；Wikidata 保留并标成补充能力。未批准改动合并优先级、站点回退、已有匹配、季选择或原生 TMDB。仅 192.168.50.3:5557 可用于覆盖安装验证。

| 证据 | 结论与限制 |
| --- | --- |
| Android 本地基线 `413e3edcaf13`，2026-12-05 CST；`MetadataPreferences` / `MetadataAccess` / `MetadataRepository`（直接代码） | 仓库请求由来源可用性拦截，字段规则另传给合并器；IMDb 有独立请求分支；TMDB 原生页也调用 IMDb，不能把原生 TMDB 和字段开关绑死。保留已有固定匹配优先级，对全字段都未选择的豆瓣/Bangumi 返回不可用，不清除匹配。 |
| PC 本地工作树 `apps/desktop-flutter/lib/ui/meta_sources_page.dart:37–80`，2026-12-05 CST（直接代码） | 一个总开关加逐字段来源，适合作为设置层级参照；Android 需单独兼容已安装用户的旧来源开关和原生 TMDB。 |
| [Android SharedPreferences.Editor](https://developer.android.com/reference/android/content/SharedPreferences.Editor)，2026-12-05 CST（平台 API） | `apply()` 原子更新进程内数据并异步写盘；把规则和迁移标记放在同一事务，不在主线程同步等待磁盘。未涉及新 SDK、依赖或二进制；没有上游合并、播放器性能或 ABI 证据类要求。 |

不变更会保留内外两层冲突；仅隐藏开关会留下无法恢复的隐藏限制；照搬 PC 会遗漏 Android 旧配置。采用小范围适配：迁移只对三个旧来源明确为关闭的用户，把对应来源从各字段移除，不改变其他字段条目与顺序；原键保留供旧版本读取。迁移完成后重新勾选或重置由新规则决定。总开关不修改字段规则；Wikidata 仍可独立关停，原生 TMDB 仍沿用原路径。

验收：旧关闭值不会重新启用，迁移幂等；部分字段仍选用来源时可用，全取消时不访问该来源；IMDb 按评分字段启用；总开关保留规则；Wikidata/原生 TMDB 与已有匹配、季选择不被修改；TV 焦点链和手机入口可用。以聚焦测试、两端 ARM64 构建、同场景 TV 前后截图与覆盖安装验证。回滚：回退本任务提交并覆盖安装前一版；原旧开关和匹配未删除，字段规则若需恢复，以升级前备份为准。

## 实现与任务账本

- Lead core run 1：偏好一次性原子迁移、保留旧键、按字段派生来源可用性，IMDb 由评分字段决定；JSON-keyed immutable cache 避免热路径重复解析。TMDB 原生分支及匹配/合并实现未改。
- settings-surface run 1/3，Lead 已接受：仅九个双端 UI/资源文件；删除三来源外层行及失效提示，保留总开关与字段编辑，补充能力/Wikidata 与原生 TMDB 分组，修正双向焦点。
- policy-regressions run 1/3，Lead 已接受：五个测试适配，保留关闭/重开及在途会话失效断言；Lead 独立审查 diff 并运行真实测试。
- 本会话未记录子代理路由白名单；没有将默认继承宣称为授权的按任务模型路由。

## 验证与证据（2026-12-05 CST）

完整日志、私有设备配置备份和截图位于本机 `~/.cache/webhtv-metadata-source-policy/`（不提交配置值）。

1. TDD red：旧实现下 Preferences 的 7 项中恰有新加的迁移/字段需求 2 项失败，见 `red.log`。
2. 合并验收 `acceptance-build.log`：Mobile/Leanback ARM64 Debug 均构建成功（3m40s）；两端各 36 项核心测试通过：Preferences 10、FieldRules 5、FieldRulesUi 10、FieldResolution 6、IMDb 1、Navigation 4。覆盖旧关闭迁移/幂等、reset 重新启用、无变动迁移不重写规则、真实 provider 请求计数及固定匹配保留。
3. 发现首轮评论/人物选择器误按文件目录推断 Java package，不能把 BUILD SUCCESSFUL 当作这些 suite 已执行；改用 `com.fongmi.android.tv.ui.dialog.MetadataCommentsDialogTest` 与 `com.fongmi.android.tv.ui.helper.MetadataPeopleSessionTest*` 补跑两端，各 18 项（11 + 2 + nested 5）全部通过，见 `runtime-regressions.log`。两端合计 108 项相关用例通过，0 fail/error/skip。
4. 额外运行准确包名 `com.fongmi.android.tv.ui.helper.TmdbSourceMergerTest`（Mobile），成功，见 `merger.log`。未经修改的原生合并契约继续通过。
5. 只对 `192.168.50.3:5557` 执行 `adb install -r` 成功；没有卸载/清数据/接触其它设备。
6. TV 同一 1920×1080、蓝紫主题、元数据页与 master 聚焦场景 Before/After 已由 Lead 读图检查。文件为 `before-setting-top.png`、`after-setting-top.png`、`after-setting-restored.png`；旧版 retained scroll 与新版绝对滚动偏移不同，比较的是同一聚焦场景而非像素级同位置。新页无旧三行，字段入口前置，无新增裁切/重叠。
7. 实机 D-pad：master 开时 4 次向下到原生 TMDB，再 4 次向上返回；master 关时跳过 Wikidata，3 次向下到 TMDB、向上可回字段；master-off 对话框可进入、控件可用且明确提示不会打开总开关，见 `after-master-off.png` 与 `after-field-overview-master-off.png`。没有在设备上改字段或重置。
8. 首次 UIAutomator 在过渡帧返回 null root，旧 XML 造成不可信断言；改用每次新的文件名、确认 dump 成功后解析，完成上述验证。非 App 缺陷，没有为了通过断言改业务代码。
9. 实机测试后恢复 master 为原始开启；对比私有 `before-preferences.xml` / `after-preferences.xml`，升级前全部 12 个 metadata/TMDB/season 键值相同（包括用户已有 field rules），仅新增迁移标记 true。六份 XML/绑定/资源静态检查与最终 `git diff --check` 通过。

审查结论：已知验证缺口均补齐；无待处理产品缺陷。手机端经过构建与 Robolectric/导航验证，本轮未做实体手机触摸操作或截图，不宣称已验证。原定 22:15/修订 22:25 目标延后，原因是双端适配、准确包名补跑及设备导航/可靠截图采集；未扩展功能范围。

## Recovery anchor

Base `413e3edcaf13bc7fb4dbfc70f196b71dd77d2041` on `dev2`，任务前无 dirty 路径；guard `META-3E-SOURCE-POLICY` 拥有本次 18 个文件。实现、两端回归/构建、5557 安装、视觉与配置保留验收全部完成；原生 TMDB、匹配和季选择不变。下一步仅执行 guard finish 原子提交并创建唯一 annotated recovery tag；本任务不推送。回滚以本文上方说明及基线提交为准。
