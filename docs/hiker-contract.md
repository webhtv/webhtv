# 海阔视界（hiker）规则契约对照表

依据：hiker 官方开发手册 `app/src/main/assets/help_js.json`（82 节）、`help_rules.json`（35 节）、
`help_film_list_rules.json`（7 节）、`help_tag.json`（21 节），逐节核对本仓库 webhtv 的 hiker 运行时
（`hiker-core/.../service/parser/JSEngine.java`、`app/.../plugin/hiker/HikerSpider.java`）实现状态。

状态含义：

- ✅ 等价：语义与手册一致，规则可以照搬
- ◐ 近似：能用，但与海阔的实现有已知差异（差异写在说明里）
- ⚠ 占位：方法存在、调用不报错，但只打 WARN 不做实际动作
- ❌ 未实现：规则调用会拿不到预期结果（说明里给出原因）

## 1. 结果与解析

| 手册节 | API | 状态 | 说明 |
| --- | --- | --- | --- |
| 返回结果数据 | `setResult` | ✅ | `col_type` 走宿主的 `ArticleColTypeEnum` 映射 |
| 返回结果数据 | `setPreResult` | ✅ | 预结果按 callbackKey 暂存，`setResult` 到达时按「预结果 + 本次结果」合并下发；预结果那次也下发，但不摘 callback，避免后一条 `setResult` 丢失 |
| 解析规则增强 | `getResCode` / `setHomeResult` / `setError` | ✅ | |
| 解析规则增强 | `pdfh` / `pdfa` / `pd` | ✅ | JSoup + hiker 选择器语法（`@`/`&&`/`Text`/`Html`/`attr`） |
| 执行 XPath 规则 | `xpath` / `xpathArray` | ✅ | JAXP，命名空间按手册忽略 |
| 最新章节 | `setLastChapterRule` / `getResCode` | ✅ | |
| 工具 | `$.rule` / `$.lazyRule` / `$.x5Rule` / `$.toString` / `$.require` / `$.exports` | ✅ | 由 `Hikerurl.js`（脚本自带）提供，运行时已注入 `$.exports` 命名空间 |
| 模块引用 | `$.require(name)` 裸名 | ✅ | 手册：可不写 `hiker://page/`，直接传子页面名称（`$.require("gz70")`）；`?rule=别的规则名` 可跨规则取页 |
| 页面刷新 | 脚本里 `refreshPage()` | ✅ | 宿主没有可重刷的当前页，等价做法：本轮不等结果，立即按当前变量重跑页面脚本（最多 2 次，防死循环） |
| 伪地址详情 | `https://站点/@lazyRule=.js:…` 进详情 | ✅ | 先执行脚本拿副作用（`putVar` 写状态），返回值是 toast 就交给规则按状态自取详情页；根路径伪地址不发请求 |
| `refreshPage` 语义分层 | 列表层 vs 详情层 | ✅ | 列表层（首页/分类/搜索）带 `refreshPage` 的条目是「站内跳转进某部片」，保留；详情层才是换线路/翻页按钮，丢弃 |
| 工具 | `$.fn.image` / `$.fn.input` / `$.fn.confirm` | ❌ | 手册只描述用途、未给链接格式；上游 `Hikerurl.js` 只有 v2（缺这三项），无参考实现可照搬，不自造协议 |
| JS 域内变量 | `MY_URL/MY_PAGE/MY_NAME/MY_RULE/MY_PARAMS/MY_CALLBACK_KEY/...` | ✅ | `MY_CLASS_NAME/MY_CLASS_URL` 按手册仅首页且规则写了替换词时可用；`MY_KEYWORD` 由搜索链路注入 |
| JS 域内变量 | `MY_SORT_*` / `MY_AREA_*` / `MY_YEAR_*` | ✅ | 规则的 `area_name/area_url`、`year_name/year_url`、`sort_name/sort_url` 转成宿主筛选条，选中值回写成 `MY_*_NAME/MY_*_URL` 并替换 `fyarea/fyyear/fysort/fyAll` |
| 分类/筛选 | 页面脚本 push 的控件条目（`col_type=scroll_button` + `@lazyRule=`） | ✅ | 动态分类：`json` 是字符串（分类地址）的当分类、是对象（`{type,value}`）的当筛选（按 `type` 分组）；点击=执行该脚本写 MY_VAR，再重跑首页脚本取内容条目。`blank_block`/`line`/`text_center_*`/`input`/折叠按钮（`MY_RULE.group`）不占列表位 |
| 分类/筛选 | 规则未配 `class_name` 且首页一层全是目录条目 | ✅ | 该层映射成宿主分类栏（顺丰、玉米这类「一进来就是二级目录」的规则），下一层才是列表 |
| 条目类型 | 规则把按钮/纯文本写成普通条目（`col_type=text_1`） | ✅ | 按语义剔出：无地址的文本行、`hiker://home*`/`hiker://search*` 导航、`hiker://empty` 占位（无 `@lazyRule=`）、`javascript:`、脚本里带 `refreshPage(` 的换线路/换分类按钮；它们既不进首页列表也不进剧集列表 |
| 动态解析 | `@lazyRule=` 的脚本前缀 | ✅ | 手册固定写 `.js:`，兼容 `js:`：两种前缀都先剥再 eval；地址先按 `indexOf` 切分，不用 `split`（脚本正文里也可能出现 `@lazyRule=`） |
| 播放地址标记 | `#isVideo=true#` / `#noLoading#` / `#ignoreMusic=true#` / `#isLive=true#` | ✅ | 这些标记只给海阔自己的 UI 用，交给播放器前剥掉；`@lazyRule=` 返回 `toast://…` 表示规则自认解析失败，记日志后仍按原地址走嗅探 |

## 2. 网络

| 手册节 | API | 状态 | 说明 |
| --- | --- | --- | --- |
| 发起请求 | `fetch` / `post` / `request` / `buildUrl` | ✅ | okhttp 后端，`headers/body/method/timeout/toHex/withHeaders/onlyHeaders/withStatusCode` 语义照搬 |
| 发起请求类似 ajax | `http.fetch().headers().success().error().start()` | ◐ | 已封装，但 `start()` 内部同步执行，回调立即触发（海阔是异步） |
| 批量请求 | `batchFetch` / `batchExecute` | ✅ | 线程池并发，结果顺序与入参一致 |
| Cookie | `fetchCookie`、自动 Set-Cookie 回填、`#noCookie#` | ✅ | 进程内按 host 存 cookie；规则自带 `Cookie` 头优先；写 `#noCookie#` 表示本次不带 |
| 自定义 DNS | `registerDNS` | ◐ | 仅对 hiker 运行时的域名解析做映射，不影响宿主播放器 |
| ipping | `ipping` / `findReachableIP` | ✅ | 80 端口连通性探测 |
| 获取手机 IP | `getIP` | ✅ | |
| 本地文件下载 | `?url=` 后缀解析 | ✅ | m3u8 本地化下载时解析真实地址 |
| 下载文件到本地 | `downloadFile` / `requireDownload` | ✅ | |
| 搜索引擎链接 | `search_url` 的 `**`/`%%` 占位 + `searchFind` | ✅ | 关键词编码替换、`fypage` 固定首页、`searchFind` 写 `*` 时复用 `find_rule`，页面 `MY_TYPE=search` |
| 请求串后缀 | `;get` / `;POST` / `;编码` / `;{头表}` / `？？＆＆；；` | ✅ | `LinkOptions` 统一解析：方法、编码、头表逐段生效；`post` 时问号后的 query 搬进 body（按编码段做表单编码），`？？`→`?`、`＆＆`→`&`、`；；`→`;`；认不出的段整条当普通地址，不拆坏。检索关键词按编码段转义（GBK 站点用 UTF-8 编会搜不到） |
| JS 预处理 | `preRule` | ✅ | 首页与搜索解析前都会先跑一遍（规则常用来取 cookie） |
| WebView 获取源码 | `fetchCodeByWebView` | ✅ | 宿主无窗口 WebView（`HikerWebCapture`）：支持 `headers`、`blockRules` 拦截、`timeout`、`checkJs` 就绪判定，同步阻塞取 outerHTML |

## 3. 编解码

| 手册节 | API | 状态 | 说明 |
| --- | --- | --- | --- |
| JS 里面编解码 | `decodeStr` / `encodeStr` / `base64Encode` / `base64Decode` / `aesEncode` / `aesDecode` / `rsaEncrypt` / `rsaDecrypt` | ✅ | |
| 编解码增强 | `getCryptoJS` | ✅ | 走规则资源里的 crypto-js |
| md5 | `md5` | ✅ | |
| RC4 加解密 | `rc4.encode/decode` | ✅ | 运行时内置实现，字符集按 UTF-8 |
| hexToBytes | `hexToBytes` | ✅ | |
| 16 进制转 base64 | `hexToBase64` | ✅ | |
| base64 / atob / btoa | `atob` / `btoa` / `window0.atob` / `window0.btoa` | ✅ | |
| base64 byte 数组 | `_base64.decode` / `decodeToString` / `encodeToString` | ✅ | flags 语义（NO_PADDING/NO_WRAP/URL_SAFE） |
| 图片转 base64 | `convertBase64Image` | ✅ | |
| 写入 16 进制文件 | `writeHexFile` | ✅ | |

## 4. 存储

| 手册节 | API | 状态 | 说明 |
| --- | --- | --- | --- |
| 常用方法 | `putMyVar` / `getMyVar` / `clearMyVar` / `putVar` / `getVar` / `clearVar` / `listMyVarKeys` | ✅ | 按规则标题隔离；`listMyVarKeys` 本轮补齐 |
| 私有化存储 | `getItem` / `setItem` / `clearItem` / `readFile` / `saveFile` / `deleteFile` / `fileExist` | ✅ | |
| 公开存储 | `setPublicItem` / `getPublicItem` / `clearPublicItem` | ✅ | 删规则不清，与手册一致 |
| `storage0` | `storage0.putMyVar/getMyVar/...` | ✅ | 运行时对象，本轮补齐 |
| 配置管理 | `initConfig` / `config` | ✅ | 运行时对象，仅在本页面内可见 |

## 5. 页面与界面

| 手册节 | API | 状态 | 说明 |
| --- | --- | --- | --- |
| 修改页面标题 | `getPageTitle` / `setPageTitle` | ✅ | 同时写 kv，供回读 |
| 修改页面图片地址 | `setPagePicUrl` | ✅ | |
| 修改页面附加参数 | `setPageParams` | ✅ | 本轮补齐 |
| 修改最新章节规则 | `setLastChapterRule` | ✅ | |
| 复制到剪贴板 | `copy` | ✅ | |
| 图片保存 | `saveImage` | ✅ | |
| 显示/隐藏 Loading | `showLoading` / `hideLoading` | ✅ | |
| 消息提示 | `toast` | ✅ | |
| 显示确认弹窗 | `confirm` | ⚠ | 需要宿主弹窗 sink，当前只记 WARN |
| 下拉选择框 | `showSelectOptions` | ⚠ | 同上 |
| 页面生命周期监听 | `addListener` | ✅ | |
| 动态刷新界面元素 | `addItemBefore` / `addItemAfter` / `updateItem` / `deleteItem` / `deleteItemByCls` / `findItem` / `findItemsByCls` | ✅ | 依赖宿主 ItemBridge；本轮补齐 `findItem/findItemsByCls` 的对外名字（原来只有 `_findItem`） |
| 关闭页面 | `closeMe` / `back` | ✅ | |
| 刷新页面 | `refreshPage` | ✅ | |
| 页面单独窗口 | `extra.newWindow` / `windowId` / `x5://` / `func://background` | ◐ | 宿主是单窗口：`x5://` 条目改为内置 WebView 打开（带规则 UA），`func://…` 回明确提示，`newWindow/windowId` 只记日志；同一 windowId 再点会重新打开一层，是单窗口的必然差别 |
| 沉浸式 | 手册本节无方法名（由页面类型决定） | — | 不适用 |

## 6. 规则与订阅

| 手册节 | API | 状态 | 说明 |
| --- | --- | --- | --- |
| 规则订阅 | `hasHomeSub` / `getHomeSub` | ✅ | |
| 常用历史规则 | `getLastRules` | ✅ | | |
| 小程序数量 | `getRuleCount` | ✅ | |
| 所有首页样式 | `getColTypes` | ✅ | |
| 刷新 X5 链接/内容 | `refreshX5Desc` / `refreshX5WebView` | ✅ / ⚠ | 前者可用，后者依赖 WebView 实例 |
| 云剪贴板 | `getPastes` / `parsePaste` / `sharePaste` | ◐ | 海阔服务端未开源：列表返回空，`parsePaste` 按普通链接抓取，`sharePaste` 返回空 |
| 提交规则到云仓库 | `publishRule` | ⚠ | 无云仓库服务端 |
| 远程模块引用 | `requireCache` / `fetchCache` / `deleteCache` | ✅ | 落在规则缓存目录 |
| 全局模块引用 | `requirejs` | ✅ | 支持 http/file/hiker://page 三类路径；返回 `module.exports` 对象本体（走 eval 注入，不是字符串） |

## 7. 播放相关

| 手册节 | API | 状态 | 说明 |
| --- | --- | --- | --- |
| 缓存 m3u8 索引 | `cacheM3u8` / `batchCacheM3u8` | ✅ | |
| 修正 m3u8 路径 | `fixM3u8` | ✅ | |
| 刷新播放地址 | `refreshVideoUrl` | ✅ | `HikerHost.PlayBridge` → `HikerPlay` → 两端 `VideoActivity.refreshPlayUrl` → `PlayerManager.refreshPlaybackResult`：换 Result、保内核与解码、按 `reset` 决定是否从 0；引擎重建有短暂中断（与自动换源同量级），非热替换 |
| 执行 webRule 代码 | `executeWebRule` | ✅ | 同一 WebView 通道：每 `checkTime`（默认 250ms）执行一次脚本直到返回非空，支持 `ua`/`blockRules`/`timeout` |
| 移除 M3U8 广告片段 | `clearM3u8AdLazy` / `clearM3u8Ad` | ✅ | lazy 形式把 `$.clearM3u8Ad(input, …)` 拼成 `@lazyRule`；立即形式下载 m3u8 → 删两段 `#EXT-X-DISCONTINUITY` 之间的分片 → 返回 `file://` |
| png 分段 m3u8 | `cacheM3u8WithPngProxy` / `convertM3u8WithPngProxy` | ⚠ | 代理已有；还缺「png 分段转 ts」的转换实现（海阔这段写在它自己的 JS 插件里，本仓库无源码可照搬） |
| 启动代理服务器 | `startProxyServer` | ✅ | 复用宿主 HTTP 端口，路径 `/hiker/m3u8/<token>.m3u8`；每次请求把 query 交给规则 JS（`MY_PARAMS`）；返回纯内容或 `{body,headers,statusCode}`，默认 Content-Type `application/vnd.apple.mpegurl` |
| 切换倒序/顺序 | `setPageReverse` / `isPageReversed` | ✅ | 输出选集/目录列表时按设置反转 |
| 多图模式 | `pics://图1&&图2…` | ✅ | 手册「从二级页面跳转多图模式」：末层解析出 `pics://` 时不再丢给嗅探，拆成图片数组走 `Result.content`（宿主看图/漫画链路，与 XBPQ 漫画同一条路），`pics://` 后面的 `&&` 分段、协议相对 `//`、单项 `;{头表}` 都还原 |
| 阅读（小说/漫画） | read / cartoon 类规则 | ⛔ | 宿主有「正文（`content` 字符串）→ 阅读器」通道（XBPQ 在用），但 hiker 适配层还没把 read 规则的正文/图集接进去；`last_chapter_rule` 只落库未解析。见 `docs/hiker-conformance.md` 第 5、7 节 |

## 8. 系统能力

| 手册节 | API | 状态 | 说明 |
| --- | --- | --- | --- |
| 应用版本号 | `getAppVersion` | ✅ | |
| 获取文件绝对路径 | `getPath` | ✅ | |
| 手机 CPU 架构 | `getCpuAbi` | ✅ | |
| 加载 java 字节码 | `loadJavaClass` | ⚠ | 只支持宿主已内置的类，不做动态字节码加载 |
| 定时周期任务 | `registerTask` / `unRegisterTask` | ✅ | 真实调度（`ScheduledExecutorService`，最小 500ms），随页面解析结束自动清理 |
| 打开第三方软件 | `openAppIntent` | ⛔ | 按用户决定不放开，只记 WARN（策略不开放，非能力缺失） |
| 二维码 | `createQRCode` / `startQRScanPage` | ✅ | 走 `HikerHost.UiBridge`：二维码用宿主 `QRCode` 渲染（`showInput` 时可改文本重绘），扫码走双端 `ScanActivity` 的 `hikerRaw` 模式，结果交回规则动作分发 |
| 同步锁定任务 | `syncExecute` | ✅ | 本轮补齐 |
| 精准搜索模式 | `getSearchMode` / `setSearchMode` / `searchContains` | ✅ | 本轮补齐 |
| 获取子页面内容 | `request` | ✅ | |
| 获取 URL 参数 | `getParam` | ✅ | |
| WebView 取源码链接前缀 | `webview://` | ✅ | 在 `HikerEngine.fetch` 里剥前缀走宿主无窗口 WebView，之后沿用同一条规则解析链路 |
| 记录日志 | `log` | ✅ | |
| 二维码存文件 | `createQRCodeToFile` | ✅ | 本轮补齐：`HikerHost.FileBridge` → 宿主 `QRCode` 渲染写 `cacheDir/hiker-qr/`，返回 `file://` |
| 目录打包分享 | `shareDirectory` | ✅ | 本轮补齐：`p2` 空则包名「目录名.hk合集.zip」，非空按原样；zip 落 `cacheDir/_cache/` 后走系统分享 |
| epub 三件套 | `getEpubChapters` / `getEpubContent0` / `getEpubMetadata` | ✅ | 本轮补齐：接宿主 `ReaderEpub`，章节 `title/url/index`、正文按序号或相对路径取 |
| 复制文件 | `copyFiles` | ✅ | 本轮补齐：源为 `HikerFiles.path(dirKey)/p`，目标写目录时拼源名，目录递归、返回实际复制文件数 |

## 9. 本轮核对补记（界面/条目/动作/图片）

| 手册节 | API | 状态 | 说明 |
| --- | --- | --- | --- |
| 确认框 | `confirm` | ✅ | `WebHtvAlertDialogBuilder`，确认/取消分别执行回调 js；无需点击即可弹 |
| 下拉选择 | `showSelectOptions` | ✅ | 列表对话框，选中项作为 `input` 传给回调 js |
| 条目增删改 | `findItem` / `findItemsByCls` / `addItem` / `deleteItem` | ✅ | 引擎内页缓冲：id 取 `extra.id`、cls 取 `extra.cls`（空格分词），改动后整表回推；锚点缺失时追加并 WARN |
| 搜索回调 | `setSearchResult` | ✅ | 与 `setResult` 同语义（此前直接报「阶段2未接入」） |
| `@lazyRule=` 变量域 | `putMyVar` / `getMyVar` | ✅ | 点击脚本按手册 LazyRuleParser 带 `JSEngine.getMyRule(rule)` 执行，变量的 key 是「规则名@key」；不带规则跑会落到无主 key，表现为点分类/换线路没反应 |
| 条目地址 `hiker://empty?…@rule=` | 正片条目 | ✅ | 空地址当壳承载详情规则是手册里的正经写法；只有光秃秃的 `hiker://empty` 才是占位行，不能一起丢 |
| 纯文本行当分区标题 | `text_*` + `refreshPage` | ✅ | 规则用文本行做「电影·热门 ↦」这类分区标题，宿主列表没有文本行形态，按标签略过，分类走分类栏 |
| 详情层其实是列表 | `detail_find_rule` + `detail_col_type` | ✅ | `detail_col_type` 是 movie_/icon_/pic_ 这类海报形态时，条目 url 指向的是「分类影片列表」，首页这一层要映射成分类（YTB视频 25 个分类页）；是 text_* 时才是剧集行 |
| 条目本身就是播放地址 | `@lazyRule=Text.js:<表达式>` | ✅ | 取 url 页面正文当 `input` 执行表达式得到播放地址（DOM 规则的 Text 分支）；不是伪页面，详情层按单集交付，解析留到播放 |
| `@rule=` 不表示层级 | `hiker://empty?vod_id=…@rule=js:….detail()` | ✅ | 海阔客户端本身没有「目录 / 详情」判定：点条目时只有 `hiker://page/` 走子页面，其余带 `@rule=` 一律开 `FilmListActivity` 用该规则渲染这一层，靠 items 的 `col_type` 决定是海报墙还是剧集行。宿主拆成 folder/detail 两个界面，只能静态判定：`hiker://page/…`、`hiker://empty##…`、`@rule=` 脚本指向 `hiker://page/…`（或含 `fypage`）= 目录；`hiker://empty?<参数>@rule=…` = 用参数进详情 |
| 富文本描述行 | `col_type: rich_text` | ✅ | `rich_text` 是详情页的「剧情简介」行，展开/收起写在标题内嵌 `<a href='…@lazyRule=…'>` 里；列表层没有这种排版，剥标签只会把脚本源码当文字露出来，列表层整条略过 |
| 取流代理包直链 | `?m3u8=<直链>` | ✅ | 站点常把直链包进自己的代理地址；代理返回空（200 + content-length 0）时播放器只会报“不以 #EXTM3U 开头”，这时探测确认后改用内层直链，不做无条件替换 |
| 动作型条目 | `toast://` / `copy://` / `share://` / `refreshPage` / `refreshX5WebView` / `javascript:` | ◐ | 生成动作卡、点击走宿主动作分发；`toast`/`copy`/`share`/`refresh*` 可用，`javascript:` 需要网页上下文只记日志 |
| 图片解密 | `@js=` / `@headers=` 图片后缀 | ✅ | `HikerImageModel` + `HikerImageLoader`（Glide 注册）：按规则头取字节 → 跑脚本 → 解码；失败回落原图并记日志 |
| 播放地址请求头 | `@headers=` / `@Cookie=` / `@User-Agent=` / `@Referer=` | ✅ | 四种后缀统一由 `HikerEngine.headersOfLink` 拆出并入播放头，`urlOfLink` 把净地址交给播放器；单值后缀的值取到「下一个后缀」为止（值里带 `@` 不会被截断）。`@Referer=` 为空是「明确不带 Referer」，宿主按此不发该头，靠「表里有键、值为空」与「没写后缀」区分 |
| 目录分页 | `fypage` | ✅ | 目录内按页取（此前固定第一页） |
| 错误与日志 | — | ✅ | 五个入口方法统一 try/catch（异常带堆栈落宿主调试日志）；JS 报错、解析超时、空结果、被丢弃条目均有记录 |

## 10. 站点压力保护

对手册语义的正确理解，也包括**别把宿主自己的重试变成对站点的攻击**。以下三条是据此加的宿主侧约束：

| 场景 | 约束 | 说明 |
| --- | --- | --- |
| 同一页被重跑多次 | 源码复用覆盖宿主整页抓取 | `beginSourceReuse()` 作用域内，`HikerEngine.fetch` 也按 `GET+url+UA` 走缓存；详情枚举 N 条线路只抓 1 次整页 |
| 并发抓取 | 同 host 最小间隔 400ms | `HttpHelper` 按 host 排队（JSEngine 与宿主两条抓取路径都过），翻页多线程也不会同一瞬间打一堆请求 |
| 页面抓不到时 | 线路枚举连续 2 条取不到剧集即停 | 站点按 IP 拦截时，继续枚举只会继续灌请求；已拿到的线路照常返回 |

详情解析不出剧集时退化出唯一一条「网页播放」线路（那一集就是详情页本身，交给宿主网页/嗅探播放）；这条退化线路**不进详情缓存**，且详情缓存带版本号，历史脏缓存自动失效。

## 11. 已知缺口（宿主侧，非 API 契约）
1. **png 分段 m3u8**：代理通道已通，缺 png→ts 的字节转换实现（海阔把它写在自带 JS 插件里，本仓库无源码）。
2. **多窗口页面**：`extra.newWindow` 按单窗口降级（`x5://` 能打开、`windowId` 不能回到已开的那一页）。
3. **云仓库**：海阔未开源，相关接口只能降级。云剪贴板例外——用的是公开第三方面板，见第 12 节。
4. **`refreshVideoUrl`**：已接（`refreshPlaybackResult`），但宿主没有「一边解一边换流」的热替换，重建引擎时有一次短暂中断；做不到零中断。
5. **`$.fn.image/input/confirm`**：手册未给完整链接格式，按已公开的 `@headers=`/`@js=` 语义实现。
6. **阅读类规则（read / cartoon）**：宿主阅读器/看图器都在（`Result.content` 正文与图片数组两条通道），缺的是 hiker 侧把末层正文文本、章节列表、`last_chapter_rule` 翻成这两条通道；语料里这类规则 6 条，需要拿一套真实 read 小程序联调后再动。

## 12. 云剪贴板（导入 / 导出）

海阔的云剪贴板不是自建服务，是 10 个公开第三方面板，各有自己的口令前缀。宿主照原版端点实现，不自建服务。

| 服务（hiker 类） | 口令前缀 | 站点 | 取内容 | 宿主 |
| --- | --- | --- | --- | --- |
| BailanImporter | `云6oooole/xxxxxx/` | pasteme.tyrantg.com | `/xxxxxx/` 换 `/api/getContent/`，JSON `data` | ✅ 导入 + 导出 |
| NetCutImporter | `云2oooole/apidb/`、`云2oooole/p/` | textdb.online、netcut.cn | `/apidb/` 取 URL-safe base64；`/p/` POST `api/note2/info/` → `data.note_content`，拿不到正文再开无头 WebView 读 `pre.innerHTML` | ✅ 导入 + 导出 |
| PastebinImporter | `云1oooole` | pastebin.com | raw 直取；否则 `api_raw.php`（show_paste） | ✅ 导入 + 导出 |
| CmdImporter | `云5oooole` | cmd.im | 页面 `.test_box` 文本 | ✅ 导入 |
| NotesImporter | `云7oooole` | note.ms | 抹掉 `/x/y` 后取 `textarea` 文本 | ✅ 导入 |
| HastebinImporter | `云10oooole/share/a/b/` | hast**d**tebin.com → hastebin.com | 换真站后取 `code` 文本 | ✅ 导入 |
| TxtPadImporter | `云9oooole/a/b/` | txtpbbd.cn → txtpad.cn | 抹成根路径后在 WebView 跑 JS 读 `textarea.value` | ⚠️ 导入 + 导出已实现，但**该服务已停运**（见下） |
| PastemeImporter | `hscGFzdGVtZS5jbg==` | pasteme.cn | 上传走 HTTP/2 伪头帧 | ⛔ 待核 |
| Pasteme2Importer | `hscGFzdGUueXVjaGVuLnRlY2g=` | paste.yuchen.tech | 同上，另有 `?json=true` 形态 | ⛔ 待核 |
| UbuntuImporter | `hscGFzdGUudWJ1bnR1LmNvbQ==` | paste.ubuntu.com | 同上 | ⛔ 待核 |

要点：

- 口令只认第一行（海阔 `String.split("\n")[0]`），后面跟的说明文字不算；
- 三个 pasteme 系的前缀是 base64（`hs` + `base64(host)`），不是「云N」形式，识别时别只匹配 `云\d+`；
- 导入入口三处都走同一条路：剪贴板自动识别、导入框粘贴、从剪贴板导入；命中口令先联网换原文再解析；
- 导出侧内容仍是标准分享口令（`home_rule_v2` + base64），只是换成短口令投递；云6、云2、云1、云9 四个面板都可上传；
- 云9 与云2 的笔记分支都不是纯 HTTP 能取全的：正文由页面脚本渲染，宿主复用已有的无窗口 WebView 通道 `HikerWebCapture`（它就是海阔 `executeWebRule`/`fetchCodeByWebView` 的宿主实现，等页面渲染完再反复执行脚本直到拿到非空值）；云9 超时 15s、云2 笔记兜底 10s，超时按失败处理；
- **云9（txtpad）服务端已停运**：`txtpad.cn` 现在返回“文本派已停止服务”提示页（无 `textarea`），`txtpbbd.cn` 已无解析，上传域名 `a6.qikekeji.com` 亦不可达。实现按海阔原样保留，实际效果是“取不到内容”/“上传失败”，不是宿主缺陷；
- 云2 的 `toSafeBase64` 对应 `Base64.NO_WRAP | URL_SAFE`，解不出 base64 时按失败处理，不把 base64 当原文。
