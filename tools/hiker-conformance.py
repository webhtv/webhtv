#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
海阔视界（hiker）规则移植一致性体检。

用途：拿一份真实规则语料（规则 txt / rules.json / 插件 js），逐条画像「这条规则用到了哪些写法」，
再对照本仓库的移植代码，输出「写法 → 宿主代码路径 → 覆盖状态」的矩阵和缺口清单。
只做静态分析，不联网、不编译，可在任何机器上跑。

用法：
    python3 tools/hiker-conformance.py --rules ../rules1
    python3 tools/hiker-conformance.py --rules ../rules1 ../rules-extra --src . --out docs/hiker-conformance.md
    python3 tools/hiker-conformance.py --rules ../rules1 --show-titles     # 报告里显示规则标题

语料支持四种形态（多个目录可一起传）：
  1. hiker 规则分享串        「文档标题￥video￥base64://@标题@<b64>」
  2. 规则 JSON 数组/集合      data/rules.json、data/base.json（find_rule / pages 等字段）
  3. 整包分享口令             「说明文字$<base64(JSON 数组)>」，.hiker 文件常见；
                             解出来可能是小程序规则，也可能是搜索引擎规则（basicUrl/find，单独统计）
  4. 插件 js                  规则用 preRule = eval(fetch('hiker://files/...')) 引用的脚本

设计约定：
  * 每条「写法」都明确属于某一层：规则字段 / JS API / 链接形态 / DOM 语法 / 运行时行为。
  * 判定宿主是否支持，靠在本仓库源码里找实现证据（正则），不做猜测；证据不足一律判 partial 并说明原因。
  * 规则标题默认脱敏（多数语料是个人收藏，不该随报告扩散）。
"""

import argparse
import base64
import glob
import json
import os
import re
import sys
from collections import Counter, OrderedDict, defaultdict

# ---------------------------------------------------------------- 语料解析


def decode_share_text(raw):
    """「标题￥类型￥base64://@标题@<b64>」→ 规则 dict；解析失败返回 None。"""
    if 'base64://' not in raw:
        return None
    try:
        b = raw.split('@')[-1].split('base64://')[-1].strip()
        b += '=' * (-len(b) % 4)
        d = json.loads(base64.b64decode(b).decode('utf-8'))
    except Exception:
        return None
    # pages 是 JSON 字符串，展开成 pageList，跟 hiker 落库后的形态对齐
    if isinstance(d.get('pages'), str):
        try:
            d['pageList'] = json.loads(d['pages'])
        except Exception:
            d['pageList'] = []
    return d if isinstance(d, dict) and ('find_rule' in d or 'url' in d) else None


def decode_bundle_share(raw):
    """
    「说明文字$<base64(JSON 数组)>」这种整包分享口令（.hiker 文件常见）。

    解出来是两类东西之一：小程序规则（find_rule/url）或「搜索引擎规则」
    （basicUrl/find/findAliUrl，属于设置里的搜索规则，不是小程序）。
    """
    if '$' not in raw:
        return []
    body = re.sub(r'[^A-Za-z0-9+/=]', '', raw.split('$', 1)[1])
    if len(body) < 32:
        return []
    body += '=' * (-len(body) % 4)
    try:
        data = json.loads(base64.b64decode(body).decode('utf-8'))
    except Exception:
        return []
    return data if isinstance(data, list) else []


def walk_rules(node, sink):
    if isinstance(node, dict):
        if 'find_rule' in node or 'findRule' in node:
            sink.append(node)
        else:
            for v in node.values():
                walk_rules(v, sink)
    elif isinstance(node, list):
        for v in node:
            walk_rules(v, sink)


def load_rules(roots):
    """返回 (小程序规则 [(来源, 规则)], 搜索引擎规则 [(来源, 规则)])。

    小程序规则是 ArticleListRule 形态（url / find_rule / pages…）；
    搜索引擎规则是 basicUrl / find / findAliUrl 形态，两者字段完全不同，不能混着统计。
    """
    if isinstance(roots, str):
        roots = [roots]
    out, engines = [], []
    for root in roots:
        for path in sorted(glob.glob(os.path.join(root, '**', '*'), recursive=True)):
            if not os.path.isfile(path):
                continue
            low = path.lower()
            rel = os.path.join(os.path.basename(root.rstrip('/')), os.path.relpath(path, root))
            if low.endswith('.json'):
                try:
                    data = json.load(open(path, encoding='utf-8'))
                except Exception:
                    continue
                if isinstance(data, list) and data and isinstance(data[0], dict) and 'basicUrl' in data[0]:
                    engines += [(rel, r) for r in data if isinstance(r, dict)]
                    continue
                sink = []
                walk_rules(data, sink)
                out += [(rel, r) for r in sink]
            elif low.endswith(('.txt', '.hiker')):
                try:
                    raw = open(path, encoding='utf-8', errors='ignore').read()
                except Exception:
                    continue
                if len(raw) > 200000 or '$' in raw[:400]:
                    # 整包分享口令：一条文件里几十上百条
                    bundle = decode_bundle_share(raw.strip())
                    if bundle:
                        if isinstance(bundle[0], dict) and 'basicUrl' in bundle[0]:
                            engines += [(rel, r) for r in bundle if isinstance(r, dict)]
                        else:
                            out += [(rel, r) for r in bundle if isinstance(r, dict)]
                        continue
                for line in raw.splitlines():
                    r = decode_share_text(line)
                    if r:
                        out.append((rel, r))
    return out, engines


def load_plugins(roots):
    """插件 js：跳过 public/ assets/ 这类第三方库目录。"""
    if isinstance(roots, str):
        roots = [roots]
    files = []
    for root in roots:
        for path in glob.glob(os.path.join(root, '**', '*.js'), recursive=True):
            rel = os.path.join(os.path.basename(root.rstrip('/')), os.path.relpath(path, root)).replace('\\', '/')
            if rel.startswith(('public/', 'assets/', 'node_modules/')):
                continue
            files.append((rel, path))
    return files


# ---------------------------------------------------------------- 规则画像

RULE_FIELDS = OrderedDict([
    ('class_name', '分类名（& 分隔）'),
    ('class_url', '分类地址（& 分隔，可含 fyclass 占位）'),
    ('area_name', '筛选-地区名'),
    ('area_url', '筛选-地区值'),
    ('year_name', '筛选-年代名'),
    ('year_url', '筛选-年代值'),
    ('sort_name', '筛选-排序名'),
    ('sort_url', '筛选-排序值'),
    ('find_rule', '首页/分类解析规则'),
    ('searchFind', '搜索解析规则'),
    ('search_url', '搜索地址模板'),
    ('detail_find_rule', '详情解析规则'),
    ('detail_col_type', '详情样式'),
    ('sdetail_find_rule', '搜索进详情的解析规则'),
    ('sdetail_col_type', '搜索进详情的样式'),
    ('preRule', 'JS 预处理（取 cookie 等）'),
    ('last_chapter_rule', '最新章节规则'),
    ('pageList', '子页面表（pages）'),
    ('ua', 'UA 类型'),
    ('type', '规则类型（video/live/picture…）'),
    ('group', '分组'),
])


def rule_profile(r):
    """规则字段级画像。"""
    p = {}
    for k in RULE_FIELDS:
        v = r.get(k)
        if k == 'pageList':
            p[k] = len(v or []) if isinstance(v, list) else 0
        elif k in ('find_rule', 'searchFind', 'detail_find_rule', 'sdetail_find_rule',
                   'last_chapter_rule', 'preRule'):
            p[k] = bool((v or '').strip())
        else:
            p[k] = bool(v.strip()) if isinstance(v, str) else bool(v)
    fr = (r.get('find_rule') or '').strip()
    p['find_kind'] = 'js' if fr.startswith('js:') else ('dom' if fr else 'empty')
    return p


def rule_text(r):
    """一条规则里所有可能承载链接/脚本的文本（含 pages 子页面规则）。"""
    parts = [str(r.get(k) or '') for k in
             ('url', 'find_rule', 'searchFind', 'search_url', 'detail_find_rule',
              'sdetail_find_rule', 'preRule', 'class_url')]
    for page in (r.get('pageList') or []):
        if isinstance(page, dict):
            parts.append(str(page.get('rule') or ''))
    return '\n'.join(parts)


DOM_HINTS = OrderedDict([
    ('and_chain', lambda s: '&&' in s),
    ('or_fallback', lambda s: '||' in s),
    ('text', lambda s: re.search(r'(?:&&|\|\||^|;)\s*Text\b', s) is not None),
    ('html', lambda s: re.search(r'(?:&&|\|\||^|;)\s*Html\b', s) is not None),
    ('attr', lambda s: re.search(r'(?:&&|\|\||^|;)\s*Attr\w*', s) is not None),
    ('row_js', lambda s: '.js:' in s),
    ('extra_rule', lambda s: '==>' in s),
    ('plus_join', lambda s: '＋' in s),
    ('fy_placeholder', lambda s: re.search(r'fy(class|page|area|sort)', s) is not None),
])


# 规则字段 → 宿主证据（用于第 1 节的结论列）
FIELD_CHECKS = {
    'class_name': [r'classOf\(|classes\('],
    'class_url': [r'classPageUrl\(|classOf\('],
    'area_url': [r'area_url|filters\('],
    'sort_url': [r'sort_url|filters\('],
    'year_url': [r'year_url|filters\('],
    'find_rule': [r'runPageJs|parseHomeCallBack'],
    'searchFind': [r'getSearchFind\(\)'],
    'search_url': [r'searchUrl\('],
    'detail_find_rule': [r'ruleFromDetail\('],
    'detail_col_type': [r'detailCol|getDetail_col_type\(\)'],
    'sdetail_find_rule': [r'getSdetail_find_rule\('],
    'sdetail_col_type': [r'getSdetail_col_type\('],
    'preRule': [r'preRule\('],
    'pageList': [r'getPageList\(|hiker://page/'],
    'ua': [r'UAEnum\.getByCode'],
    'last_chapter_rule': [r'lastChapter|last_chapter'],
    'type': [r'getType\(\)|ruleType'],
}


def dom_profile(rule_text):
    lines = [x for x in rule_text.split(';') if x.strip()]
    prof = {'segments': len(lines)}
    for k, fn in DOM_HINTS.items():
        prof[k] = fn(rule_text)
    return prof


# ---------------------------------------------------------------- 链接形态

URL_SHAPES = OrderedDict([
    ('sub_page', ('hiker://page/', '子页面 / 二级页面')),
    ('empty_plain', ('hiker://empty', '空地址壳（占位或承载参数）')),
    ('empty_hash', ('hiker://empty#', '空地址 + 标记（#noLoading# 等）')),
    ('empty_dbl', ('hiker://empty##', '空地址 + 目标页面（去抓这个地址）')),
    ('empty_query', ('hiker://empty?', '空地址 + 参数（参数即详情入参）')),
    ('rule_suffix', ('@rule=', '条目自带解析规则')),
    ('lazy_rule', ('@lazyRule=', '条目自带点击脚本')),
    ('headers_suffix', ('@headers=', '图片/播放请求头后缀')),
    ('js_suffix', ('@js=', '图片解密脚本后缀')),
    ('x5', ('x5://', '用内置浏览器打开')),
    ('func', ('func://', '调用功能（background 等）')),
    ('pics', ('pics://', '图集')),
    ('base64', ('base64://', 'base64 编码地址')),
    ('toast', ('toast://', '提示动作')),
    ('copy', ('copy://', '复制动作')),
    ('share', ('share://', '分享动作')),
    ('javascript', ('javascript:', '网页内脚本')),
    ('isVideo', ('#isVideo=true#', '直链标记')),
    ('isLive', ('#isLive=true#', '直播直链标记')),
    ('noCookie', ('#noCookie#', '本次不带 cookie')),
    ('immersive', ('#immersiveTheme#', '沉浸式页面')),
    ('noHistory', ('#noHistory#', '不进历史')),
    ('noLoading', ('#noLoading#', '不显示加载')),
    ('semicolon_get', (';get;', '请求串（方法;编码;头表）')),
])

REQ_SUFFIX = re.compile(r';(get|post)(;[\w-]+)?(;\{[^}]*\})?', re.I)


def url_shapes(text):
    return {k for k, (pat, _) in URL_SHAPES.items() if pat in text}


# ---------------------------------------------------------------- 宿主能力

# 证据：在哪些源文件里找、找什么。命中即视为「已实现」。
HOST_FILES = [
    'hiker-core/src/main/java/com/fongmi/hiker/service/parser/JSEngine.java',
    'hiker-core/src/main/java/com/fongmi/hiker/service/parser/HomeParser.java',
    'hiker-core/src/main/java/com/fongmi/hiker/service/parser/CommonParser.java',
    'hiker-core/src/main/java/com/fongmi/hiker/service/parser/HttpHelper.java',
    'hiker-core/src/main/java/com/fongmi/hiker/engine/HikerEngine.java',
    'hiker-core/src/main/java/com/fongmi/hiker/engine/PlayListParser.java',
    'hiker-core/src/main/java/com/fongmi/hiker/compat/HikerHost.java',
    'hiker-core/src/main/java/com/fongmi/hiker/compat/HikerEnv.java',
    'hiker-core/src/main/java/com/fongmi/hiker/compat/HikerFiles.java',
    'hiker-core/src/main/java/com/fongmi/hiker/utils/LinkOptions.java',
    'hiker-core/src/main/java/com/fongmi/hiker/utils/HttpParser.java',
    'app/src/main/java/com/fongmi/android/tv/plugin/hiker/HikerSpider.java',
    'app/src/main/java/com/fongmi/android/tv/plugin/hiker/HikerUi.java',
    'app/src/main/java/com/fongmi/android/tv/plugin/hiker/HikerSiteStore.java',
    'app/src/main/java/com/fongmi/android/tv/utils/XbpqContentUtil.java',
    'app/src/main/java/com/fongmi/android/tv/utils/PictureUtil.java',
    'app/src/main/java/com/fongmi/android/tv/ui/novel/NovelRouter.java',
    'app/src/leanback/java/com/fongmi/android/tv/ui/activity/VideoActivity.java',
    'app/src/mobile/java/com/fongmi/android/tv/ui/activity/VideoActivity.java',
]

# 每条：层 / 写法 / 宿主证据正则（全部命中才算 covered，部分命中算 partial）/ 说明
CHECKS = [
    # ---- 规则字段级 ----
    ('字段', 'class_name/class_url 分类栏', [r'classOf\(', r'classPageUrl\('], ''),
    ('字段', 'area/year/sort 筛选条', [r'filters\(', r'area_url', r'sort_url'], ''),
    ('字段', 'find_rule=js 脚本解析', [r'runPageJs', r'parseHomeCallBack'], ''),
    ('字段', 'find_rule=DOM 选择器', [r'HomeParser\.findList', r'getTrueElement', r'selectElements'], ''),
    ('字段', 'searchFind 搜索解析', [r'getSearchFind\(\)'], ''),
    ('字段', 'search_url 模板（** 关键词）', [r'searchUrl\(', r'\*\*'], ''),
    ('字段', 'search_url 分页表达式 fypage@', [r'fypage@'], ''),
    ('字段', 'search_url 请求方法后缀 ;POST', [r';\s*[Pp][Oo][Ss][Tt]'], ''),
    ('字段', 'detail_find_rule 详情解析', [r'ruleFromDetail\(', r'getDetail_find_rule\(\)'], ''),
    ('字段', 'sdetail_find_rule 搜索进详情', [r'getSdetail_find_rule\(', r'sdetail_find_rule'], ''),
    ('字段', 'preRule JS 预处理', [r'preRule\('], ''),
    ('字段', 'pages/pageList 子页面', [r'getPageList\(', r'hiker://page/'], ''),
    ('字段', 'ua 规则级 UA', [r'UAEnum\.getByCode'], ''),
    ('字段', 'last_chapter_rule 最新章节', [r'lastChapter|last_chapter'], ''),
    # ---- JS API ----
    ('JS', 'fetch/request/post 系列', [r'postRequest|__hikerHttp|alias = "fetch"'], ''),
    ('JS', 'getResCode 取当前页源码', [r'getResCode'], ''),
    ('JS', 'pdfh/pdfa/parseDom* DOM 解析', [r'alias = "pdfh"', r'alias = "pdfa"'], ''),
    ('JS', 'xpath / xpa', [r'alias = "xpa"', r'xpath'], ''),
    ('JS', '$().lazyRule 生成点击脚本', [r'getJsLazyPlugin|\$\s*\(\)\.lazyRule|lazyRule\(js'], ''),
    ('JS', '$.require 模块 / 子页面', [r'require\(', r'requirejs'], ''),
    ('JS', 'MY_URL / MY_RULE / MY_VAR', [r'MY_URL', r'MY_RULE', r'MY_VAR'], ''),
    ('JS', 'storage0 持久化', [r'setItem\(', r'getItem\('], ''),
    ('JS', 'setResult / setPreResult / setHomeResult', [r'setResult\(', r'setPreResult\(', r'setHomeResult\('], ''),
    ('JS', 'updateItem 单条刷新', [r'updateItem\('], ''),
    ('JS', 'refreshPage 重算本页', [r'refreshPage'], ''),
    ('JS', 'addListener 页面事件', [r'addListener\(|listen\(', r'registerTask'], ''),
    ('JS', 'toast / confirm / showSelectOptions', [r'toast\(', r'confirm\(', r'showSelectOptions\('], ''),
    ('JS', 'setPageTitle / setPagePicUrl / setPageParams', [r'setPageTitle', r'setPagePicUrl', r'setPageParams'], ''),
    ('JS', 'md5 / base64 / atob / btoa / aes / rc4', [r'md5\(', r'base64Decode|alias = "atob"', r'aesDecode|rsaDecrypt', r'rc4'], ''),
    ('JS', 'log 记录日志', [r'public void log\(|\blog\('], ''),
    ('JS', 'config / initConfig 配置管理', [r'initConfig', r'\bconfig\b'], ''),
    ('JS', '下载 / 文件读写（downloadFile、writeFile）', [r'downloadFile\(', r'writeFile\('], ''),
    ('JS', 'M3U8 工具（缓存/去广告/png 分段）', [r'cacheM3u8', r'clearM3u8Ad', r'convertM3u8WithPngProxy'], ''),
    ('JS', 'refreshVideoUrl 换流', [r'refreshVideoUrl'], ''),
    # ---- 链接形态 ----
    ('链接', 'hiker://page 子页面', [r'hiker://page/'], ''),
    ('链接', 'hiker://empty 空壳与参数壳', [r'hiker://empty'], ''),
    ('链接', '@rule= 条目自带解析规则', [r'@rule='], ''),
    ('链接', '@lazyRule= 条目自带点击脚本', [r'@lazyRule='], ''),
    ('链接', '@headers= / @js= 图片与播放头', [r'@headers=', r'@js='], ''),
    ('链接', 'x5:// 内置浏览器', [r'X5_PREFIX|x5://'], ''),
    ('链接', 'func:// 功能动作', [r'func://'], ''),
    ('链接', 'toast/copy/share 动作', [r'toast://', r'copy://|share://'], ''),
    ('链接', 'pics:// 图集', [r'pics://', r'picsOf\(|comicImages'], ''),
    ('链接', 'pics:// → Result.content 看图通道', [r'picsOf\(', r'comicImages|setContent|"content"'], '窄屏看图/漫画链路'),
    ('链接', '#isVideo=true# 等地址标记', [r'#isVideo=true#', r'stripMarks'], ''),
    ('链接', '#noCookie# 覆写 cookie', [r'#noCookie#'], ''),
    ('链接', ';get;UTF-8;{头表} 请求串', [r';get;|;post;', r'headersOfLink|getHeaders'], ''),
    ('链接', ';POST 方法后缀（query 转 body）', [r'LinkOptions', r'isPost\('], '手册「参数/header用JS处理」'),
    ('链接', ';get;gbk 编码段（解码与关键词编码）', [r'LinkOptions', r'op.get\("charset"\)'], '手册同上；GBK 站点靠它'),
    ('链接', '？？/＆＆/；； 冲突字符还原', [r'decodeConflictStr'], '手册：链接里写不下的 ? & ; 用全角'),
    ('阅读', '宿主正文 / 图集通道（Result.content）', [r'novelText', r'comicImages'], '宿主已用于 XBPQ 阅读；hiker 侧未接'),
    ('阅读', 'hiker 正文 → content（read 类规则）', [r'novelText', r'HikerSpider[\s\S]{0,4000}novelText'], '缺口：read 规则末层是正文，适配层没转'),
    ('阅读', 'hiker last_chapter_rule 解析', [r'getLast_chapter_rule\(\)[\s\S]{0,80}(parse|find|fetch)'], '缺口：字段有、解析没有'),
    ('链接', '#immersiveTheme# 沉浸式', [r'immersiveTheme'], ''),
    ('链接', 'extra.newWindow 单独窗口', [r'newWindow'], ''),
    # ---- 运行时行为 ----
    ('行为', '详情多线路枚举与切换', [r'detailLines\(', r'lineSwitches\('], ''),
    ('行为', '源码复用 / 请求节流', [r'beginSourceReuse', r'SITE_MIN_GAP_MS'], ''),
    ('行为', '网页播放退化', [r'WEB_FALLBACK_LINE'], ''),
]


def load_source(src_root):
    blob = {}
    for rel in HOST_FILES:
        p = os.path.join(src_root, rel)
        if os.path.isfile(p):
            blob[rel] = open(p, encoding='utf-8', errors='ignore').read()
        else:
            blob[rel] = ''
    return blob


def check_host(blob, patterns):
    """返回 (状态, 命中说明)。patterns 里的每一项都必须在某个文件里命中。"""
    hit, miss = [], []
    for pat in patterns:
        where = [rel.split('/')[-1] for rel, txt in blob.items() if re.search(pat, txt)]
        if where:
            hit.append((pat, where[:2]))
        else:
            miss.append(pat)
    if not miss:
        return 'covered', ''
    if hit:
        return 'partial', '缺：' + ', '.join(miss)
    return 'missing', '缺：' + ', '.join(miss)


def js_api_surface(src_root):
    """从 JSEngine 抽宿主暴露的 JS API 名（注解 alias + 方法名 + 预置 function）。"""
    p = os.path.join(src_root, 'hiker-core/src/main/java/com/fongmi/hiker/service/parser/JSEngine.java')
    if not os.path.isfile(p):
        return set()
    src = open(p, encoding='utf-8', errors='ignore').read()
    names = set()
    # hiker 的 getFunctionStr 同时生成「方法名函数」和「alias 变量」，两个名字在 JS 里都可用；
    # 这里也按两名收录，否则会把已经可用的 API 误报成缺失。
    for m in re.finditer(r'@JSAnnotation(?:\([^)]*\))?\s*[^()]*?(\w+)\s*\(', src):
        ann = m.group(0)
        names.add(m.group(1))
        a = re.search(r'alias\s*=\s*"([^"]+)"', ann)
        if a:
            names.add(a.group(1))
    names |= set(re.findall(r'function\s+(\w+)\s*\(', src))
    return names


JS_BUILTIN = set("""
if for while switch catch return function typeof new delete void do else try finally throw instanceof in of case break continue
var let const forEach map filter reduce some every find findIndex includes indexOf lastIndexOf push pop shift unshift splice slice concat join split replace
replaceAll match matchAll search test exec toString toFixed toUpperCase toLowerCase trim trimStart trimEnd substr substring charAt charCodeAt fromCharCode
startsWith endsWith padStart padEnd repeat parse stringify assign keys values entries fromEntries freeze sort reverse fill flat flatMap
setTimeout setInterval clearTimeout clearInterval parseInt parseFloat isNaN encodeURIComponent decodeURIComponent encodeURI decodeURI escape unescape
getTime getFullYear getMonth getDate getHours getMinutes getSeconds toLocaleString now querySelector querySelectorAll getElementById getAttribute
setAttribute appendChild createElement addEventListener removeChild classList then resolve reject all race valueOf hasOwnProperty isArray
String Number Boolean Array Object Math JSON Date RegExp Promise Map Set Error max min abs floor ceil round random pow sqrt
log warn error info debug alert require eval neval base64 fetch input
""".split())


def corpus_api_calls(plugins, rules):
    """语料里实际调用的标识符（排除本地定义的辅助函数与 JS 内置）。"""
    calls = Counter()
    for rel, path in plugins:
        try:
            s = open(path, encoding='utf-8', errors='ignore').read()
        except Exception:
            continue
        local = set(re.findall(r'function\s+(\w+)\s*\(', s))
        local |= set(re.findall(r'(?:const|let|var)\s+(\w+)\s*=\s*(?:function|\()', s))
        local |= set(re.findall(r'(?:const|let|var)\s+(\w+)\s*=\s*\([^)]*\)\s*=>', s))
        for m in re.finditer(r'(?<![\w.$])([A-Za-z_$][\w$]{1,28})\s*\(', s):
            n = m.group(1)
            if n in local or n in JS_BUILTIN or n[0].isupper():
                continue
            calls[n] += 1
    for _, r in rules:
        for k in ('find_rule', 'searchFind', 'detail_find_rule', 'sdetail_find_rule', 'preRule'):
            s = r.get(k) or ''
            if not s.strip().startswith('js:'):
                continue
            for m in re.finditer(r'(?<![\w.$])([A-Za-z_$][\w$]{1,28})\s*\(', s):
                n = m.group(1)
                if n not in JS_BUILTIN and not n[0].isupper():
                    calls[n] += 1
    return calls


# ---------------------------------------------------------------- 报告


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--rules', required=True, nargs='+', help='规则语料目录（可多个）')
    ap.add_argument('--src', default='.', help='webhtv 仓库根')
    ap.add_argument('--out', default='', help='报告输出路径（默认打印）')
    ap.add_argument('--show-titles', action='store_true', help='报告里显示规则标题')
    args = ap.parse_args()

    rules, engine_rules = load_rules(args.rules)
    plugins = load_plugins(args.rules)
    blob = load_source(args.src)
    api = js_api_surface(args.src)

    L = []
    add = L.append
    add('# 海阔视界规则移植一致性体检')
    add('')
    add('- 语料：%s' % '、'.join('`%s`' % r for r in args.rules))
    add('- 小程序规则 %d 条，插件脚本 %d 个；另有搜索引擎规则 %d 条（另算，见第 7 节）'
        % (len(rules), len(plugins), len(engine_rules)))
    add('- 代码：`%s`（%d 个源文件参与证据匹配）' % (args.src, sum(1 for v in blob.values() if v)))
    add('')

    # 1. 规则字段覆盖
    prof = [rule_profile(r) for _, r in rules]
    add('## 1. 规则字段使用情况')
    add('')
    add('| 字段 | 含义 | 语料中出现的规则数 | 宿主证据 | 结论 |')
    add('| --- | --- | --- | --- | --- |')
    for key, desc in RULE_FIELDS.items():
        used = sum(1 for p in prof if p.get(key))
        pats = FIELD_CHECKS.get(key)
        if pats:
            status, _ = check_host(blob, pats)
            mark = {'covered': '命中', 'partial': '部分', 'missing': '缺失'}[status]
        else:
            status, mark = '-', '—'
        add('| `%s` | %s | %d | %s | %s |' % (key, desc, used, mark, status))
    add('')

    # 2. 结构画像
    add('## 2. 语料结构画像')
    add('')
    kind = Counter(p['find_kind'] for p in prof)
    add('- `find_rule` 形态：js %d 条 / DOM %d 条 / 空 %d 条' % (kind['js'], kind['dom'], kind['empty']))
    types = Counter((r.get('type') or '-').strip().lower() for _, r in rules)
    add('- 规则类型（`type`）：%s' % '、'.join('%s %d' % (k, v) for k, v in types.most_common()))

    dom_profs = [dom_profile(r.get('find_rule') or '') for _, r in rules
                 if (r.get('find_rule') or '').strip() and not (r.get('find_rule') or '').strip().startswith('js:')]
    if dom_profs:
        add('- DOM 规则：%d 条；分段数 %s；`&&` %d；`||` %d；`Text` %d；`Attr*` %d；行内 `.js:` %d；`==>` %d；`fy*` 占位 %d' % (
            len(dom_profs),
            dict(Counter(d['segments'] for d in dom_profs)),
            sum(1 for d in dom_profs if d['and_chain']),
            sum(1 for d in dom_profs if d['or_fallback']),
            sum(1 for d in dom_profs if d['text']),
            sum(1 for d in dom_profs if d['attr']),
            sum(1 for d in dom_profs if d['row_js']),
            sum(1 for d in dom_profs if d['extra_rule']),
            sum(1 for d in dom_profs if d['fy_placeholder']),
        ))
    shapes = Counter()
    for _, r in rules:
        for s in url_shapes(rule_text(r)):
            shapes[s] += 1
    for rel, path in plugins:
        try:
            s = open(path, encoding='utf-8', errors='ignore').read()
        except Exception:
            continue
        for sh in url_shapes(s):
            shapes[sh] += 1
    # 手册里有、但要看语料用不用得上的两处写法：用不用决定改不改
    url_js, enc_seg = 0, 0
    for _, r in rules:
        t = rule_text(r)
        url_js += len(re.findall(r"https?://[^\s'\"`]{0,80}?\.js:", t))
        enc_seg += len(re.findall(r";(?:get|post);\s*(?:gbk|gb2312|gb18030|utf-8)", t, re.I))
    for rel, path in plugins:
        try:
            t = open(path, encoding='utf-8', errors='ignore').read()
        except Exception:
            continue
        url_js += len(re.findall(r"https?://[^\s'\"`]{0,80}?\.js:", t))
        enc_seg += len(re.findall(r";(?:get|post);\s*(?:gbk|gb2312|gb18030|utf-8)", t, re.I))
    add('- 手册有、语料罕用的写法：url 层 `.js:` 表达式 %d 处、请求串显式编码段（`;get;gbk`）%d 处' % (url_js, enc_seg))

    add('')
    add('| 链接形态 | 说明 | 出现次数（规则+插件） |')
    add('| --- | --- | --- |')
    for sh, (pat, desc) in URL_SHAPES.items():
        if shapes[sh]:
            add('| `%s` | %s | %d |' % (pat, desc, shapes[sh]))
    add('')

    # 3. 覆盖矩阵
    add('## 3. 覆盖矩阵（写法 → 宿主证据 → 结论）')
    add('')
    add('| 层 | 写法 | 结论 | 说明 |')
    add('| --- | --- | --- | --- |')
    gaps = []
    for layer, name, patterns, note in CHECKS:
        status, detail = check_host(blob, patterns)
        mark = {'covered': '✅', 'partial': '◐', 'missing': '❌'}[status]
        add('| %s | %s | %s | %s |' % (layer, name, mark, detail or note or ''))
        if status != 'covered':
            gaps.append((layer, name, status, detail))
    add('')

    # 4. 语料用到但我们没暴露的 JS API
    calls = corpus_api_calls(plugins, rules)
    unknown = [(n, c) for n, c in calls.items() if n not in api]
    unknown.sort(key=lambda x: -x[1])
    add('## 4. 语料调用、宿主未暴露的 JS 标识符')
    add('')
    if unknown:
        add('（多数是插件内部定义的辅助函数或库函数，需人工确认；仅列名字与次数）')
        add('')
        add('| 标识符 | 调用次数 |')
        add('| --- | --- |')
        for n, c in unknown[:40]:
            add('| `%s` | %d |' % (n, c))
    else:
        add('无。语料里出现的调用都能在宿主 API 表里找到。')
    add('')

    # 5. 缺口汇总
    add('## 5. 缺口汇总')
    add('')
    if gaps:
        for layer, name, status, detail in gaps:
            add('- **[%s] %s** — %s%s' % (layer, name, '缺失' if status == 'missing' else '部分', ('（' + detail + '）') if detail else ''))
    else:
        add('无缺口。')
    add('')

    # 6. 回归清单：每类结构各留一套
    add('## 6. 回归清单（按结构各取一套）')
    add('')
    buckets = defaultdict(list)
    for rel, r in rules:
        p = rule_profile(r)
        title = r.get('title') or '(无标题)'
        if not args.show_titles:
            title = title[:2] + '***'
        key = p['find_kind']
        if p['sdetail_find_rule']:
            key += '+sdetail'
        if p['detail_find_rule']:
            key += '+detail'
        if (r.get('preRule') or '').strip():
            key += '+preRule'
        buckets[key].append((title, rel, r.get('type') or '-', p['find_kind']))
    add('| 结构 | 规则（已脱敏） | 类型 | 来源 |')
    add('| --- | --- | --- | --- |')
    for key in sorted(buckets):
        for title, rel, typ, fk in buckets[key][:2]:
            add('| `%s` | %s | %s | %s |' % (key, title, typ, rel))
    add('')

    # 7. 阅读 / 漫画类规则
    add('## 7. 阅读 / 漫画类规则（read / cartoon）通道画像')
    add('')
    read_rules = [(rel, r) for rel, r in rules if (r.get('type') or '').lower() in ('read', 'cartoon', 'novel', 'comic')]
    if not read_rules:
        add('语料里没有 read / cartoon 类规则。')
    else:
        add('| 字段 | 有值的规则数 / 该类规则数 | 说明 |')
        add('| --- | --- | --- |')
        total = len(read_rules)
        for key, desc in (('detail_find_rule', '详情层（阅读类通常是章节列表）'),
                          ('sdetail_find_rule', '搜索进详情'),
                          ('last_chapter_rule', '最新章节'),
                          ('preRule', '预处理（取 cookie/token）')):
            n = sum(1 for _, r in read_rules if (r.get(key) or '').strip())
            add('| `%s` | %d / %d | %s |' % (key, n, total, desc))
        cols = Counter((r.get('col_type') or '-') + ' / ' + (r.get('detail_col_type') or '-') for _, r in read_rules)
        add('')
        add('- 列表/详情样式（`col_type` / `detail_col_type`）：%s'
            % '、'.join('%s × %d' % (k, v) for k, v in cols.most_common()))
        add('- 通道：宿主已有「正文（content 字符串）→ 阅读器」与「图片数组（content 数组）→ 看图」两条通道，'
            '海阔 read 类规则末层返回的是正文文本/图集，需要由适配层翻成这两个字段（见第 5 节缺口）。')
    add('')

    # 8. 搜索引擎规则
    add('## 8. 搜索引擎规则（`basicUrl` / `find`，不属于小程序）')
    add('')
    if engine_rules:
        keys = sorted({k for _, r in engine_rules for k in r})[:12]
        add('共 %d 条。字段：%s' % (len(engine_rules), '、'.join(keys)))
        add('')
        add('这类规则是海阔「设置 → 搜索引擎」用的，宿主目前只做小程序（ArticleListRule），没有对应概念；'
            '字段（`basicUrl` / `find` / `findAliUrl`）与小程序规则不通用，不计入第 1~6 节的覆盖率。')
    else:
        add('语料里没有搜索引擎规则。')
    add('')

    text = '\n'.join(L)
    if args.out:
        os.makedirs(os.path.dirname(os.path.abspath(args.out)), exist_ok=True)
        open(args.out, 'w', encoding='utf-8').write(text)
        print('报告已写入 %s（%d 行）' % (args.out, len(L)))
        print('缺口 %d 项' % len(gaps))
    else:
        print(text)


if __name__ == '__main__':
    main()
