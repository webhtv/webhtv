# 海阔视界规则移植一致性体检

- 语料：`../rules1`、`../rules-extra`
- 小程序规则 89 条，插件脚本 85 个；另有搜索引擎规则 114 条（另算，见第 7 节）
- 代码：`.`（19 个源文件参与证据匹配）

## 1. 规则字段使用情况

| 字段 | 含义 | 语料中出现的规则数 | 宿主证据 | 结论 |
| --- | --- | --- | --- | --- |
| `class_name` | 分类名（& 分隔） | 19 | 命中 | covered |
| `class_url` | 分类地址（& 分隔，可含 fyclass 占位） | 19 | 命中 | covered |
| `area_name` | 筛选-地区名 | 6 | — | - |
| `area_url` | 筛选-地区值 | 6 | 命中 | covered |
| `year_name` | 筛选-年代名 | 2 | — | - |
| `year_url` | 筛选-年代值 | 2 | 命中 | covered |
| `sort_name` | 筛选-排序名 | 2 | — | - |
| `sort_url` | 筛选-排序值 | 4 | 命中 | covered |
| `find_rule` | 首页/分类解析规则 | 89 | 命中 | covered |
| `searchFind` | 搜索解析规则 | 60 | 命中 | covered |
| `search_url` | 搜索地址模板 | 59 | 命中 | covered |
| `detail_find_rule` | 详情解析规则 | 25 | 命中 | covered |
| `detail_col_type` | 详情样式 | 71 | 命中 | covered |
| `sdetail_find_rule` | 搜索进详情的解析规则 | 19 | 缺失 | missing |
| `sdetail_col_type` | 搜索进详情的样式 | 69 | 缺失 | missing |
| `preRule` | JS 预处理（取 cookie 等） | 62 | 命中 | covered |
| `last_chapter_rule` | 最新章节规则 | 3 | 命中 | covered |
| `pageList` | 子页面表（pages） | 0 | 命中 | covered |
| `ua` | UA 类型 | 81 | 命中 | covered |
| `type` | 规则类型（video/live/picture…） | 58 | 命中 | covered |
| `group` | 分组 | 89 | — | - |

## 2. 语料结构画像

- `find_rule` 形态：js 83 条 / DOM 6 条 / 空 0 条
- 规则类型（`type`）：- 31、video 15、tool 12、all 10、picture 4、live 4、other 4、cartoon 3、news 3、read 3
- DOM 规则：6 条；分段数 {5: 5, 4: 1}；`&&` 6；`||` 1；`Text` 6；`Attr*` 2；行内 `.js:` 3；`==>` 0；`fy*` 占位 0
- 手册有、语料罕用的写法：url 层 `.js:` 表达式 0 处、请求串显式编码段（`;get;gbk`）2 处

| 链接形态 | 说明 | 出现次数（规则+插件） |
| --- | --- | --- |
| `hiker://page/` | 子页面 / 二级页面 | 49 |
| `hiker://empty` | 空地址壳（占位或承载参数） | 97 |
| `hiker://empty#` | 空地址 + 标记（#noLoading# 等） | 31 |
| `hiker://empty##` | 空地址 + 目标页面（去抓这个地址） | 28 |
| `hiker://empty?` | 空地址 + 参数（参数即详情入参） | 15 |
| `@lazyRule=` | 条目自带点击脚本 | 3 |
| `x5://` | 用内置浏览器打开 | 1 |
| `pics://` | 图集 | 6 |
| `toast://` | 提示动作 | 30 |
| `copy://` | 复制动作 | 4 |
| `javascript:` | 网页内脚本 | 2 |
| `#isVideo=true#` | 直链标记 | 8 |
| `#immersiveTheme#` | 沉浸式页面 | 15 |
| `#noHistory#` | 不进历史 | 17 |
| `#noLoading#` | 不显示加载 | 18 |
| `;get;` | 请求串（方法;编码;头表） | 2 |

## 3. 覆盖矩阵（写法 → 宿主证据 → 结论）

| 层 | 写法 | 结论 | 说明 |
| --- | --- | --- | --- |
| 字段 | class_name/class_url 分类栏 | ✅ |  |
| 字段 | area/year/sort 筛选条 | ✅ |  |
| 字段 | find_rule=js 脚本解析 | ✅ |  |
| 字段 | find_rule=DOM 选择器 | ✅ |  |
| 字段 | searchFind 搜索解析 | ✅ |  |
| 字段 | search_url 模板（** 关键词） | ✅ |  |
| 字段 | search_url 分页表达式 fypage@ | ✅ |  |
| 字段 | search_url 请求方法后缀 ;POST | ✅ |  |
| 字段 | detail_find_rule 详情解析 | ✅ |  |
| 字段 | sdetail_find_rule 搜索进详情 | ❌ | 缺：getSdetail_find_rule\(, sdetail_find_rule |
| 字段 | preRule JS 预处理 | ✅ |  |
| 字段 | pages/pageList 子页面 | ✅ |  |
| 字段 | ua 规则级 UA | ✅ |  |
| 字段 | last_chapter_rule 最新章节 | ✅ |  |
| JS | fetch/request/post 系列 | ✅ |  |
| JS | getResCode 取当前页源码 | ✅ |  |
| JS | pdfh/pdfa/parseDom* DOM 解析 | ✅ |  |
| JS | xpath / xpa | ✅ |  |
| JS | $().lazyRule 生成点击脚本 | ✅ |  |
| JS | $.require 模块 / 子页面 | ✅ |  |
| JS | MY_URL / MY_RULE / MY_VAR | ✅ |  |
| JS | storage0 持久化 | ✅ |  |
| JS | setResult / setPreResult / setHomeResult | ✅ |  |
| JS | updateItem 单条刷新 | ✅ |  |
| JS | refreshPage 重算本页 | ✅ |  |
| JS | addListener 页面事件 | ✅ |  |
| JS | toast / confirm / showSelectOptions | ✅ |  |
| JS | setPageTitle / setPagePicUrl / setPageParams | ✅ |  |
| JS | md5 / base64 / atob / btoa / aes / rc4 | ✅ |  |
| JS | log 记录日志 | ✅ |  |
| JS | config / initConfig 配置管理 | ✅ |  |
| JS | 下载 / 文件读写（downloadFile、writeFile） | ✅ |  |
| JS | M3U8 工具（缓存/去广告/png 分段） | ✅ |  |
| JS | refreshVideoUrl 换流 | ✅ |  |
| 链接 | hiker://page 子页面 | ✅ |  |
| 链接 | hiker://empty 空壳与参数壳 | ✅ |  |
| 链接 | @rule= 条目自带解析规则 | ✅ |  |
| 链接 | @lazyRule= 条目自带点击脚本 | ✅ |  |
| 链接 | @headers= / @js= 图片与播放头 | ✅ |  |
| 链接 | x5:// 内置浏览器 | ✅ |  |
| 链接 | func:// 功能动作 | ✅ |  |
| 链接 | toast/copy/share 动作 | ✅ |  |
| 链接 | pics:// 图集 | ✅ |  |
| 链接 | pics:// → Result.content 看图通道 | ✅ | 窄屏看图/漫画链路 |
| 链接 | #isVideo=true# 等地址标记 | ✅ |  |
| 链接 | #noCookie# 覆写 cookie | ✅ |  |
| 链接 | ;get;UTF-8;{头表} 请求串 | ✅ |  |
| 链接 | ;POST 方法后缀（query 转 body） | ✅ | 手册「参数/header用JS处理」 |
| 链接 | ;get;gbk 编码段（解码与关键词编码） | ✅ | 手册同上；GBK 站点靠它 |
| 链接 | ？？/＆＆/；； 冲突字符还原 | ✅ | 手册：链接里写不下的 ? & ; 用全角 |
| 阅读 | 宿主正文 / 图集通道（Result.content） | ✅ | 宿主已用于 XBPQ 阅读；hiker 侧未接 |
| 阅读 | hiker 正文 → content（read 类规则） | ◐ | 缺：HikerSpider[\s\S]{0,4000}novelText |
| 阅读 | hiker last_chapter_rule 解析 | ❌ | 缺：getLast_chapter_rule\(\)[\s\S]{0,80}(parse|find|fetch) |
| 链接 | #immersiveTheme# 沉浸式 | ✅ |  |
| 链接 | extra.newWindow 单独窗口 | ✅ |  |
| 行为 | 详情多线路枚举与切换 | ✅ |  |
| 行为 | 源码复用 / 请求节流 | ✅ |  |
| 行为 | 网页播放退化 | ✅ |  |

## 4. 语料调用、宿主未暴露的 JS 标识符

（多数是插件内部定义的辅助函数或库函数，需人工确认；仅列名字与次数）

| 标识符 | 调用次数 |
| --- | --- |
| `baseParse` | 44 |
| `secParse` | 44 |
| `he` | 33 |
| `de` | 27 |
| `ur` | 22 |
| `searchParse` | 20 |
| `fn` | 19 |
| `_i` | 19 |
| `nc` | 19 |
| `li` | 18 |
| `url` | 17 |
| `wr` | 17 |
| `ve` | 16 |
| `dr` | 16 |
| `$c` | 16 |
| `color` | 16 |
| `define` | 15 |
| `$e` | 15 |
| `ln` | 15 |
| `ae` | 14 |
| `yt` | 14 |
| `translateX` | 12 |
| `_r` | 12 |
| `fs` | 12 |
| `et` | 11 |
| `us` | 11 |
| `translate` | 10 |
| `$r` | 10 |
| `hr` | 10 |
| `ta` | 10 |
| `getApi` | 10 |
| `translate3d` | 9 |
| `xe` | 9 |
| `vr` | 9 |
| `qr` | 8 |
| `xr` | 8 |
| `ra` | 8 |
| `zc` | 8 |
| `indexUrl` | 8 |
| `paramHandle` | 8 |

## 5. 缺口汇总

- **[字段] sdetail_find_rule 搜索进详情** — 缺失（缺：getSdetail_find_rule\(, sdetail_find_rule）
- **[阅读] hiker 正文 → content（read 类规则）** — 部分（缺：HikerSpider[\s\S]{0,4000}novelText）
- **[阅读] hiker last_chapter_rule 解析** — 缺失（缺：getLast_chapter_rule\(\)[\s\S]{0,80}(parse|find|fetch)）

## 6. 回归清单（按结构各取一套）

| 结构 | 规则（已脱敏） | 类型 | 来源 |
| --- | --- | --- | --- |
| `dom` | Hs*** | video | rules1/data/nsfw.json |
| `dom` | NS*** | video | rules1/data/nsfw.json |
| `dom+detail+preRule` | er*** | - | rules1/data/base.json |
| `dom+sdetail+detail` | Dr*** | - | rules1/data/base.json |
| `dom+sdetail+detail+preRule` | po*** | - | rules1/data/base.json |
| `js` | Mi*** | video | rules1/data/nsfw.json |
| `js` | Ja*** | video | rules1/data/nsfw.json |
| `js+detail+preRule` | Tw*** | - | rules1/data/base.json |
| `js+detail+preRule` | Ed*** | - | rules1/data/base.json |
| `js+preRule` | 斗鱼*** | - | rules1/data/base.json |
| `js+preRule` | 虎牙*** | - | rules1/data/base.json |
| `js+sdetail+detail` | 4K*** | - | rules1/data/base.json |
| `js+sdetail+detail+preRule` | AC*** | - | rules1/data/base.json |
| `js+sdetail+detail+preRule` | 触站*** | - | rules1/data/base.json |
| `js+sdetail+preRule` | ya*** | - | rules1/data/base.json |
| `js+sdetail+preRule` | 聚影*** | video | rules-extra/2024-12-13-38个小程序.json |

## 7. 阅读 / 漫画类规则（read / cartoon）通道画像

| 字段 | 有值的规则数 / 该类规则数 | 说明 |
| --- | --- | --- |
| `detail_find_rule` | 1 / 6 | 详情层（阅读类通常是章节列表） |
| `sdetail_find_rule` | 1 / 6 | 搜索进详情 |
| `last_chapter_rule` | 0 / 6 | 最新章节 |
| `preRule` | 2 / 6 | 预处理（取 cookie/token） |

- 列表/详情样式（`col_type` / `detail_col_type`）：movie_3 / movie_1 × 4、movie_3 / movie_3 × 1、icon_small_4 / movie_1 × 1
- 通道：宿主已有「正文（content 字符串）→ 阅读器」与「图片数组（content 数组）→ 看图」两条通道，海阔 read 类规则末层返回的是正文文本/图集，需要由适配层翻成这两个字段（见第 5 节缺口）。

## 8. 搜索引擎规则（`basicUrl` / `find`，不属于小程序）

共 114 条。字段：author、basicUrl、find、findAliUrl、group、lastModify、magnetUrl、name、page、registerUrl、ruleType

这类规则是海阔「设置 → 搜索引擎」用的，宿主目前只做小程序（ArticleListRule），没有对应概念；字段（`basicUrl` / `find` / `findAliUrl`）与小程序规则不通用，不计入第 1~6 节的覆盖率。

## 9. 本轮一致性复核（地址后缀 / 详情选集 / 云剪贴板 / 文件 API）

| 项 | 修订前 | 修订后 | 依据 |
| --- | --- | --- | --- |
| 地址后缀请求头 | 只认 `@headers={…}`；`@Referer=`、`@User-Agent=`、`@Cookie=` 原样留在地址里，播放器拿到的不是净地址 | 四类后缀统一由 `HikerEngine.headersOfLink` 拆出，`urlOfLink` 给净地址；单值取到「下一个后缀」为止 | hiker `GlideUtil.getGlideUrl` 逐个 `split` 这四种后缀 |
| `@Referer=` 空值 | 会发一个空 Referer | 剥离且不发，靠「有键值为空」与「没写后缀」区分 | 手册语义 + 图片侧既有结论 |
| `@js=` 边界 | 取到串尾，`@Referer=…` 被吃进脚本 | 取到下一个后缀为止 | 同上 |
| 详情选集 | `isDetailChrome` 把 `col_type` 以 `scroll_button` 开头的一律当控件滤掉，导致 4K影视 这类把线路/选集全写成 `scroll_button` 的规则只剩 1 集 | 只在阅读目录（`readDirItems`）里单独特判 `scroll_button`，详情页不再滤 | 8.83 里线路/选集就是 `scroll_button` + `extra` |
| 云剪贴板 | 无 | 7 个面板可导入（云9/云10/云6/云5/云2/云1/云7），其中云6/云2/云1/云9 可导出 | `ui/rules/service/*Importer` 的 `ID`/`URL`/`parse`/`share` 常量 |
| 云剪贴板联网时机 | 识别即联网 | 先弹「是否导入」，确认后才发请求；同一口令拒绝后不再问 | 联网等于把口令发给第三方站点，需用户同意 |
| 文件类 JS API | `qrCodeToFile` 等 6 个方法宿主缺失 | `HikerHost.FileBridge` + `HikerFileBridge` 全部实现并在 `JSEngine` 暴露 | `JSEngine.smali` 同名方法签名 |
| 规则 `proxy` 与 `options.proxy` | 字段只有 getter、无消费点；`options.proxy` 被忽略，地址原样请求 | `HikerEngine.proxyUrl` 按行 `旧=>新`、命中第一条即替换；解析入口（`parse`）与抓取入口（`fetch`）都用 `rule.getProxy()`，页面脚本 `MY_URL` 因此拿到替换后地址；JS 抓取用 `options.proxy` | `JSEngine.proxyUrl`、`ArticleListModel:159`、`SearchModel`、`JSEngine.proxyRequire` |

仍缺（与第 5 节合看）：

- `pasteme.cn` / `paste.yuchen.tech` / `paste.ubuntu.com`：上传走 HTTP/2 伪头帧，解析侧另依赖 `?json=true` 形态，未核完；
- `png2Ts`：png 分段转 ts 的算法在海阔自带 JS 插件里，无源码可照搬；
- 云9（txtpad）：代码已按海阔原样补齐，但服务端已停运（`txtpad.cn` 返回“文本派已停止服务”，上传域名 `a6.qikekeji.com` 无解析），实际不可用。
