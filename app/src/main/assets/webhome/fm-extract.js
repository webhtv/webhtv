/**
 * WebHome 网页结构抽取（不用规则，直接读 DOM）。
 *
 * <p>思路来自 ad 仓库的 XBPQ，但那边是在 Java 里拿 HTML 字符串做 subContent 截取，
 * 这里有真 DOM，所以判据原样保留、实现换成属性/节点读取：
 * <ul>
 *   <li>标题、海报、链接都走「多级回退」，一档取不到就退下一档，别指望第一档就准；</li>
 *   <li>海报要排除 .gif/.png/.js/.svg，且值必须是 http / 斜杠 / :// 开头，否则当没取到；</li>
 *   <li>海报等于链接、等于标题、含 logo. 的一律丢弃 —— 列表卡里的占位 logo 就是这么混进来的；</li>
 *   <li>条目按「标题 + 链接」去重，保留第一次出现的那条；</li>
 *   <li>分类/筛选按「同一行里成组短文本」判定，不按具体类名。</li>
 * </ul>
 *
 * <p>本脚本只产出数据，不做 UI、不改页面、不挂按键监听；宿主用 evaluateJavascript 取 JSON。
 */
(function (root) {
    'use strict';

    var VERSION = '1.1.5';

    // 站点自己 UI 的东西（嗅探面板、广告角标、悬浮球）不能被当成内容条目
    var OWN_UI_IDS = ['fm-sniffer-fab', 'fm-sniffer-panel', 'fm-sniffer-style',
        'fm-adblock-badge', 'fm-adblock-panel', 'fm-adblock-control'];

    /**
     * 控件行里出现这些词，这一整行就是操作/账号/导航栏，不是筛选。
     *
     * <p>判据沿用 XBPQ 的「不含:账号#登录#注册#APK#首页#电影」这套关键词过滤：那边是在 HTML 里
     * 按词表卡掉整块，这里对着一行里的每个控件卡，只要命中一个词就整行作废 —— 播放页的
     * 「刷新/上一集/下一集」、站点顶栏的账号入口都是这么混成筛选组的。
     */
    var CHIP_NOISE_TEXTS = ['上一集', '下一集', '刷新', '收藏', '登录', '注册', '忘记密码',
        '下载', '客户端', '更多', '展开', '收起', '返回', '关闭', '搜索', '排序', '筛选',
        '清空', '重置', '评论', '详情', '播放', '分享', '举报', '投诉', '首页', '关于',
        '帮助', '退出', '设置', 'APP'];

    /**
     * 内容页地址里的路径段：带这些段的链接指向的是影片/剧集页，不是筛选值。
     *
     * <p>沿用 XBPQ 的地址特征过滤（那边按 {@code play/}、{@code detail/} 这类段位认内容页）：
     * 播放页的播放源、详情页的线路都被它挡在筛选外面，线路/剧集另有 detail 那一路处理。
     */
    var CONTENT_PATH_TEXTS = ['play', 'detail', 'view', 'vod', 'info', 'video', 'movie',
        'read', 'book', 'article', 'post', 'topic', 'subject'];

    /**
     * 链接是不是指向内容页（影片/剧集）：只看路径段（查询串不算，搜索页就是 {@code ?m=vod-search}），
     * 每个段按非字母数字切开，段以特征词开头就算 —— {@code voddetail/}、{@code view/}、{@code play/} 都进。
     */
    function isContentUrl(url) {
        var path = text(url).replace(/^https?:\/\/[^\/]+/i, '').split('?')[0].toLowerCase();
        var tokens = path.split(/[^a-z0-9]+/);
        for (var t = 0; t < tokens.length; t++) {
            var token = tokens[t];
            if (!token) continue;
            for (var i = 0; i < CONTENT_PATH_TEXTS.length; i++) {
                if (token.indexOf(CONTENT_PATH_TEXTS[i]) === 0) return true;
            }
        }
        return false;
    }

    /**
     * 列表项标题里出现这些词的，是导航/榜单/栏目入口，不是影片（XBPQ 自动列表那段的
     * {@code [不含:首页#剧集#连续剧#电视剧#综艺#动漫#我想看#追剧#留言#APP#观看纪录#求片#福利#推荐#排行榜#热门]}）。
     */
    var LIST_TITLE_NO = ['首页', '剧集', '连续剧', '电视剧', '综艺', '动漫', '我想看', '追剧',
        '留言', 'APP', '观看纪录', '求片', '福利', '推荐', '排行榜', '热门', '广告', '公告'];

    /**
     * 列表项链接里出现这些段的是搜索/登录/标签/年份归档/脚本，不是影片页
     * （XBPQ {@code [不含:search#show#view#detail#type#script#read#/list#/login#/hot#index.html#/news#email#/tags#.xml#.js#.css#.app#?wd=#ttvip#/year/]} 里
     * 不指向内容页的那一半）。
     */
    var LIST_URL_NO = ['search', 'login', 'register', 'tags', 'year', 'news', 'email',
        '.xml', '.js', '.css', '.app', '?wd=', 'ttvip', 'index.html'];

    /** 剧集项标题里出现这些词的是「更新至第N集」这类备注（XBPQ 播放列表 {@code [不含:更新#网址#剧集]}）。 */
    var EPISODE_TITLE_NO = ['更新', '网址', '已完', '全集完结'];

    /**
     * 线路/播放源那一块的容器词（XBPQ 线路 guess2 的 {@code 换线路&&</ul}、{@code 选择播放源}、
     * {@code 节点列表}、{@code play_source_tab}、{@code playname}、{@code from*list"}）：这块里的控件是线路切换，
     * 不能当成剧集。
     */
    var LINE_CONTAINER_WORDS = ['换线路', '选择播放源', '节点列表', '播放源', '线路',
        'play_source_tab', 'playname', 'tab-title', 'nav-btn'];

    /** 线路名不能带这些词（XBPQ 的 {@code xlFilter} 只有「公告」，这里并上导航类噪声）。 */
    var LINE_NAME_NO = ['公告', '首页', '推荐', '热门', '排行', '福利', '留言', '求片', '登录', '注册'];

    /** 线路名：线路/播放源那一块里的短文本，按页面顺序取，长度 >0 且 <20（XBPQ 的同一条限制）。 */
    function collectLineNames() {
        var nodes = document.querySelectorAll('a,button,[role=button],li,span');
        var names = [];
        var seen = {};
        for (var i = 0; i < nodes.length; i++) {
            var el = nodes[i];
            if (!isVisible(el) || isOwnUi(el)) continue;
            if (!inLineContainer(el)) continue;
            var t = cleanText(el.textContent);
            if (!t || t.length > 19) continue;
            if (hitsAnyText(t, LINE_NAME_NO)) continue;
            if (looksLikeEpisode(t)) continue;               // 剧集项不是线路名
            if (seen[t]) continue;
            seen[t] = 1;
            names.push(t);
        }
        return names;
    }

    /**
     * 线路名必须与播放数组（剧集组）数量一一对上，对不上就当抓到的是假线路。
     *
     * <p>XBPQ 就是拿「线路名个数 == 播放列表组数」当校验的：两侧同时来自同一页，数量不等就说明
     * 抓错了块（比如把「换线路」旁边的按钮、公告条当成线路）。对不上这里一律退成「线路1…线路N」，
     * 宁可没有名字，也不给错名字。
     */
    function applyLineNames(groups) {
        if (!groups.length) return groups;
        var names = collectLineNames();
        var matched = names.length === groups.length;
        for (var i = 0; i < groups.length; i++) {
            groups[i].name = matched ? names[i] : ('线路' + (i + 1));
            delete groups[i].top;
            delete groups[i].left;
        }
        return groups;
    }

    /** 线路/播放源那一类控件行的词：组名找不到时按这些词命名，不跟着页面标题乱叫。 */
    var CHIP_LINE_TEXTS = ['播放源', '播放线路', '线路', '节点', '换线', '节点列表', '选择播放源'];

    /** 明显不是内容的行标文字
    var NOISE_TEXTS = ['更多', '查看更多', '上一页', '下一页', '首页', '尾页', '末页',
        '登录', '注册', '下载APP', 'APP下载', '广告', '公告', '搜索', '返回', '关闭',
        '展开', '收起', '全部', '排序', '筛选'];

    function text(value) {
        return value === null || typeof value === 'undefined' ? '' : String(value);
    }

    function cleanText(value) {
        // 标题清洗：XBPQ 里那几条固定前缀在这类站点上非常常见
        return text(value)
            .replace(/<[^>]*>/g, ' ')
            .replace(/[<>]/g, ' ')
            .replace(/立[即刻]播放/g, ' ')
            .replace(/影片信息/g, ' ')
            .replace(/\s+/g, ' ')
            .trim();
    }

    function absUrl(url, base) {
        var raw = text(url).trim();
        if (!raw || raw === '#' || raw.indexOf('javascript:') === 0 || raw.indexOf('data:') === 0) return '';
        if (raw.indexOf('http') === 0 || raw.indexOf('//') === 0) return raw.indexOf('//') === 0 ? 'https:' + raw : raw;
        if (raw.charAt(0) === '/') {
            var origin = '';
            try { origin = (base || window.location.href).match(/^[a-zA-Z]+:\/\/[^/]+/)[0]; } catch (e) { origin = ''; }
            return origin + raw;
        }
        try { return new URL(raw, base || window.location.href).href; } catch (e) { return raw; }
    }

    function isOwnUi(el) {
        var up = el;
        for (var i = 0; up && i < 8; i++) {
            if (up.id) for (var k = 0; k < OWN_UI_IDS.length; k++) if (up.id === OWN_UI_IDS[k]) return true;
            up = up.parentElement;
        }
        return false;
    }

    function isVisible(el) {
        if (!el || el.nodeType !== 1) return false;
        if (el.getAttribute && el.getAttribute('aria-hidden') === 'true') return false;
        var st = null;
        try { st = window.getComputedStyle(el); } catch (e) { st = null; }
        if (st && (st.display === 'none' || st.visibility === 'hidden')) return false;
        var r = null;
        try { r = el.getBoundingClientRect(); } catch (e) { r = null; }
        if (r && (r.width <= 1 && r.height <= 1)) return false;
        return true;
    }

    function isNoiseText(value) {
        var t = cleanText(value);
        if (!t) return true;
        if (t.length > 40) return true;
        for (var i = 0; i < NOISE_TEXTS.length; i++) if (t === NOISE_TEXTS[i]) return true;
        return false;
    }

    /**
     * 海报判据：值必须像图，且不能是 GIF/脚本/SVG，也不能等于标题或链接或带 logo。
     * XBPQ 第 1477 行那一串判据合并到这里。
     */
    function isBadPicture(pic, title, link) {
        var p = text(pic).trim();
        if (p.length < 9) return true;
        if (/\.gif(#|\?|$)/i.test(p)) return true;
        if (/(\.js|\.svg|\.css)(#|\?|$)/i.test(p)) return true;
        if (/logo\./i.test(p)) return true;
        if (title && p === text(title).trim()) return true;
        if (link && p === text(link).trim()) return true;
        if (!(p.indexOf('http') === 0 || p.charAt(0) === '/' || p.indexOf('://') > 0)) return true;
        return false;
    }

    function attr(el, name) {
        if (!el || !el.getAttribute) return '';
        return text(el.getAttribute(name));
    }

    /** 标题：title 属性 → title 标签 → name → alt → 文本。 */
    function pickTitle(container, anchor) {
        var candidates = [];
        if (anchor) {
            candidates.push(attr(anchor, 'title'), attr(anchor, 'aria-label'));
            var img = anchor.querySelector ? anchor.querySelector('img') : null;
            if (img) candidates.push(attr(img, 'alt'), attr(img, 'title'));
        }
        if (container) {
            candidates.push(attr(container, 'title'), attr(container, 'data-title'));
            var t = container.querySelector ? container.querySelector('figcaption,h3,h4,.title,.name') : null;
            if (t) candidates.push(cleanText(t.textContent));
        }
        if (anchor) candidates.push(cleanText(anchor.textContent));
        if (container) candidates.push(cleanText(container.textContent));
        for (var i = 0; i < candidates.length; i++) {
            var value = cleanText(candidates[i]);
            if (value && !isNoiseText(value) && value.length >= 2) return value;
        }
        return '';
    }

    /**
     * 海报：original → data-src → data-original → src → 任意 data-* → 行内 style 的 url()。
     *
     * <p>不只看内部的 {@code img}：不少模板（如 stui 系的 {@code stui-vodlist__thumb}）海报是挂在
     * 「链接自身的 data-original / 背景图」上，单元格里根本没有 img，只认 img 会导致整页条目都判「无图」，
     * 于是 usable 不达标、永远提示「这一页暂时抽取不成列表」。
     */
    function pickPicture(container, anchor, title, link) {
        var nodes = [];
        if (anchor) nodes.push(anchor);
        if (container && container !== anchor) nodes.push(container);
        // 容器里任何带懒加载图片属性的节点（img 或 div/a），优先 img 之外的那些也按同一套取值
        var lazy = container && container.querySelectorAll
            ? container.querySelectorAll('[data-original],[data-src],[data-bg],[data-background]') : [];
        for (var l = 0; l < lazy.length; l++) if (nodes.indexOf(lazy[l]) < 0) nodes.push(lazy[l]);
        if (anchor && anchor.querySelectorAll) {
            var found = anchor.querySelectorAll('img');
            for (var i = 0; i < found.length; i++) if (nodes.indexOf(found[i]) < 0) nodes.push(found[i]);
        }
        if (container && container.querySelectorAll) {
            var more = container.querySelectorAll('img');
            for (var j = 0; j < more.length; j++) if (nodes.indexOf(more[j]) < 0) nodes.push(more[j]);
        }
        for (var k = 0; k < nodes.length; k++) {
            var node = nodes[k];
            var values = [attr(node, 'original'), attr(node, 'data-src'), attr(node, 'data-original'),
                attr(node, 'data-bg'), attr(node, 'data-background')];
            var src = attr(node, 'src');
            if (src && src.indexOf('data:') !== 0) values.push(src);
            // 任意 data-* 里像图的属性（懒加载框架各站命名不一），以及行内背景图 url()
            if (node.attributes) {
                for (var a = 0; a < node.attributes.length; a++) {
                    var name = node.attributes[a].name || '';
                    if (name.indexOf('data-') === 0) values.push(node.attributes[a].value);
                    else if (name === 'style') {
                        var m = text(node.attributes[a].value).match(/url\((['"]?)([^'")]+)\1\)/);
                        if (m) values.push(m[2]);
                    }
                }
            }
            if (node.getAttribute && node.getAttribute('srcset')) {
                values.push(text(node.getAttribute('srcset')).split(',')[0].split(' ')[0]);
            }
            for (var v = 0; v < values.length; v++) {
                var pic = absUrl(values[v]);
                if (!isBadPicture(pic, title, link)) return pic;
            }
        }
        return '';
    }

    /** 条目容器：重复的兄弟节点（形状相近、至少 3 个），找不到就退化成「带图的链接」。 */
    function candidateContainers() {
        var best = [];
        var parents = document.querySelectorAll('div,li,ul,section,article');
        for (var i = 0; i < parents.length; i++) {
            var parent = parents[i];
            if (isOwnUi(parent) || !isVisible(parent)) continue;
            var kids = parent.children;
            if (!kids || kids.length < 3) continue;
            var anchors = 0;
            var withImage = 0;
            for (var k = 0; k < kids.length; k++) {
                var kid = kids[k];
                var a = kid.querySelector ? kid.querySelector('a[href]') : null;
                if (a) {
                    anchors++;
                    if (a.querySelector && a.querySelector('img')) withImage++;
                }
            }
            // 至少一半兄弟是「带链接的卡」才算列表容器，避免把导航栏、页脚当列表
            if (anchors >= 3 && anchors * 2 >= kids.length) {
                best.push({parent: parent, score: anchors * 10 + withImage * 6 - kids.length});
            }
        }
        best.sort(function (x, y) { return y.score - x.score; });
        return best.length ? best[0].parent.children : null;
    }

    function itemFrom(container) {
        var anchor = container.tagName === 'A' ? container : (container.querySelector ? container.querySelector('a[href]') : null);
        var link = absUrl(anchor ? attr(anchor, 'href') : '');
        if (!link) return null;
        var title = pickTitle(container, anchor);
        if (!title || title.length < 2) return null;
        var pic = pickPicture(container, anchor, title, link);
        var tags = container.querySelectorAll ? container.querySelectorAll('.tag,.badge,.remark,.note,.status') : [];
        var tag = tags.length ? cleanText(tags[0].textContent) : '';
        return {title: title, pic: pic, link: link, tag: tag.length > 12 ? '' : tag};
    }

    function dedupe(items) {
        var seen = {};
        var out = [];
        for (var i = 0; i < items.length; i++) {
            var item = items[i];
            var key = (item.title || '') + '|' + (item.link || '');
            if (seen[key]) continue;
            seen[key] = 1;
            out.push(item);
        }
        return out;
    }

    function collectItems(limit) {
        var max = limit || 60;
        var out = [];
        var containers = candidateContainers();
        if (containers) {
            for (var i = 0; i < containers.length && out.length < max; i++) {
                if (!isVisible(containers[i]) || isOwnUi(containers[i])) continue;
                var item = itemFrom(containers[i]);
                if (item && acceptListItem(item)) out.push(item);
            }
        }
        // 兜底：整页带图的链接（列表容器判错时至少还能拿到东西）
        if (out.length < 3) {
            out = [];
            var anchors = document.querySelectorAll('a[href]');
            for (var k = 0; k < anchors.length && out.length < max; k++) {
                var anchor = anchors[k];
                if (!isVisible(anchor) || isOwnUi(anchor)) continue;
                if (!anchor.querySelector || !anchor.querySelector('img')) continue;
                var found = itemFrom(anchor);
                if (found && acceptListItem(found)) out.push(found);
            }
        }
        return dedupe(out);
    }

    /** 列表项组合过滤：标题不能是栏目名，链接不能是搜索/登录/归档/脚本。 */
    function acceptListItem(item) {
        if (!item || !item.title) return false;
        if (hitsAnyText(item.title, LIST_TITLE_NO)) return false;
        if (hitsAnyText(item.href || '', LIST_URL_NO)) return false;
        return true;
    }

    /** 这个控件往上几层是不是线路/播放源那一块（容器词按 class/id/data-* 与块内标题一起看）。 */
    function inLineContainer(el) {
        var up = el;
        for (var i = 0; up && i < 4; i++) {
            var marks = [up.className, up.id, attr(up, 'data-title'), attr(up, 'data-type')];
            for (var m = 0; m < marks.length; m++) {
                if (marks[m] && hitsAnyText(text(marks[m]), LINE_CONTAINER_WORDS)) return true;
            }
            up = up.parentElement;
        }
        return false;
    }

    /**
     * 分类/筛选：同一行里成组、文本短、数量 ≥3 的可点元素。
     * 组名取容器上方最近的标题（h1~h4 / .title / [data-title]），取不到就叫「分类」。
     */
    function collectGroups() {
        var rows = [];
        var nodes = document.querySelectorAll('a,button,[role=button],[tabindex]:not([tabindex="-1"])');
        var list = [];
        for (var i = 0; i < nodes.length; i++) {
            var el = nodes[i];
            if (!isVisible(el) || isOwnUi(el)) continue;
            var t = cleanText(el.textContent);
            if (!t || t.length > 8) continue;
            var r = null;
            try { r = el.getBoundingClientRect(); } catch (e) { continue; }
            list.push({el: el, text: t, href: absUrl(attr(el, 'href')), top: r.top, left: r.left, height: r.height});
        }
        for (var m = 0; m < list.length; m++) {
            var cur = list[m];
            var row = null;
            for (var x = 0; x < rows.length; x++) {
                var tolerance = Math.max(8, Math.min(cur.height, rows[x].height) * 0.5);
                if (Math.abs(rows[x].top - cur.top) <= tolerance) { row = rows[x]; break; }
            }
            if (!row) { row = {top: cur.top, height: cur.height, items: []}; rows.push(row); }
            row.items.push(cur);
        }
        var groups = [];
        for (var y = 0; y < rows.length; y++) {
            var items = rows[y].items;
            if (items.length < 3) continue;
            if (isControlRow(items)) continue;
            items.sort(function (a, b) { return a.left - b.left; });
            var chips = [];
            var seen = {};
            for (var z = 0; z < items.length; z++) {
                var label = items[z].text;
                if (seen[label]) continue;
                seen[label] = 1;
                // 带地址：宿主点筛选、或在网页/列表之间切换时按 chip 自己的地址重新加载，
                // 这样切回来还是这一页的这一个筛选，不会被顶回站点首页。
                chips.push({text: label, index: chips.length, href: items[z].href || '',
                    selected: !!(items[z].el.classList && items[z].el.classList.contains('active'))});
            }
            if (chips.length < 3) continue;
            groups.push({name: groupNameOf(items, chips), chips: chips});
        }
        return groups;
    }

    var itemHrefCache = null;

    /**
     * 这一页已经抽成条目的地址。内容卡片里的链接不是筛选值 —— 奇优这类模板的列表卡没有 img
     * （海报走 {@code data-original}），标题/集数备注的对齐全靠这层判据才挡得住。
     */
    function itemHrefs() {
        if (itemHrefCache) return itemHrefCache;
        itemHrefCache = {};
        var items = collectItems(60);
        for (var i = 0; i < items.length; i++) if (items[i].href) itemHrefCache[items[i].href] = 1;
        return itemHrefCache;
    }

    /** 一条候选控件行最近公共祖先：海报卡片行的标志就是它里头带图，筛选栏里不会有图。 */
    function commonAncestor(items) {
        if (!items.length) return null;
        var node = items[0].el;
        while (node) {
            var all = true;
            for (var i = 1; i < items.length; i++) {
                var other = items[i].el;
                if (!node.contains || !node.contains(other)) { all = false; break; }
            }
            if (all) return node;
            node = node.parentElement;
        }
        return null;
    }

    /**
     * 这一行到底是不是一条筛选控件行。四条判据，任一不过整行作废（不逐项删，删剩两项也成不了组）：
     * ①每个控件都得有 http 地址 —— 「刷新/上一集」这类没地址的是按钮；②文本不命中操作词表；
     * ③最近公共祖先里没有图，而且行内没有一个地址是这一页已经抽到的条目地址、也不是内容页
     * 地址（路径带 {@code play/}、{@code detail/}、{@code view/} 这类段）—— 列表页一行三张
     * 海报的标题链接会对到同一水平线（这类模板的列表卡里往往没有 img，只能靠地址挡）；
     * ④至少三项不同文本（由调用方按 chips 再核一次）。
     */
    function isControlRow(items) {
        var seen = {};
        var distinct = 0;
        for (var i = 0; i < items.length; i++) {
            var href = items[i].href || '';
            if (!href || !/^https?:/i.test(href)) return false;
            if (hitsAnyText(items[i].text, CHIP_NOISE_TEXTS)) return false;
            if (!seen[items[i].text]) { seen[items[i].text] = 1; distinct++; }
        }
        if (distinct < 3) return false;
        var box = commonAncestor(items);
        if (box && box.querySelector && box.querySelector('img,picture,video,canvas')) return false;
        var content = itemHrefs();
        for (var c = 0; c < items.length; c++) {
            if (content[items[c].href]) return false;
            if (isContentUrl(items[c].href)) return false;
        }
        return true;
    }

    function hitsAnyText(value, words) {
        var t = cleanText(value);
        if (!t) return true;
        for (var i = 0; i < words.length; i++) if (t.indexOf(words[i]) >= 0) return true;
        return false;
    }

    /**
     * 组名：先看这一行是不是线路/播放源（按词表命名），再取容器上方的标题。
     *
     * <p>标题取到的是行内某个控件自己的文字时（列表卡标题就是这么被当成组名的）不能用，退回「筛选」。
     */
    function groupNameOf(items, chips) {
        for (var i = 0; i < chips.length; i++) {
            if (hitsAnyText(chips[i].text, CHIP_LINE_TEXTS)) return '线路';
            if (/^源\d/.test(chips[i].text)) return '线路';
        }
        var name = headingOf(items[0].el);
        for (var c = 0; c < chips.length; c++) if (name === chips[c].text) return '筛选';
        return name || '筛选';
    }

    /** 一组 chip 的组名：往上找到最近块级容器，取其中的 h1~h4/.title/[data-title]。 */
    function headingOf(el) {
        var up = el;
        for (var i = 0; up && i < 4; i++) {
            var head = up.querySelector ? up.querySelector('h1,h2,h3,h4,.title,[data-title]') : null;
            if (head && head !== el) {
                var value = cleanText(head.textContent || attr(head, 'data-title'));
                if (value && value.length <= 12 && !isNoiseText(value)) return value;
            }
            if (up.getAttribute && up.getAttribute('data-title')) {
                var own = cleanText(up.getAttribute('data-title'));
                if (own && own.length <= 12) return own;
            }
            up = up.parentElement;
        }
        return '分类';
    }

    // ---------------- 分类栏（全页猜链接） ----------------

    /** 分类项里不能当分类的标字（和筛选的 NOISE_TEXTS 不同：这里的「全部」是真分类）。 */
    var CATE_NOISE_TEXTS = ['更多', '查看更多', '上一页', '下一页', '首页', '尾页', '末页',
        '登录', '注册', '下载APP', 'APP下载', '广告', '公告', '搜索', '返回', '关闭',
        '展开', '收起', '排序', '筛选', '最新', '热门'];

    /** URL 形状：数字串统一成一个占位符。形状相同才说明两页是同一套地址模板，才敢互相替换。 */
    function shapeOf(url) {
        var raw = text(url);
        var out = '';
        var prevDigit = false;
        for (var i = 0; i < raw.length; i++) {
            var c = raw.charAt(i);
            var digit = c >= '0' && c <= '9';
            if (digit) { if (!prevDigit) out += '\u0001'; }
            else out += c;
            prevDigit = digit;
        }
        return out;
    }

    function digitsOf(url) {
        var m = text(url).match(/\d+/g);
        return m ? m : [];
    }

    /**
     * 分类栏：把整页里「同一套地址模板」的分类链接聚成一条轴。
     *
     * <p>为什么不用 chip 行：chip 行只认「同一行、成组、短文本」，导航栏那一横排经常因为
     * 折行/间距被拆成几组，成不了组。这里改按<b>地址模板</b>聚类 —— 同一模板下的链接
     * 天然就是同一个分类维度，跟排版无关，也能把「页脚/面包屑里出现的同类链接」并进来
     * （这就是 XBPQ 那套「前缀 + id + 后缀」猜链接的可验证版：id 段不同的链接归同一轴，
     * 轴里出现过的名字都算数，不另编页面没出现过的地址）。
     */
    function collectCates() {
        var nodes = document.querySelectorAll('a[href]');
        var buckets = {};
        var order = [];
        var seenUrl = {};
        for (var i = 0; i < nodes.length; i++) {
            var el = nodes[i];
            if (!isVisible(el) || isOwnUi(el)) continue;
            var name = cleanText(el.textContent);
            if (!name || name.length < 2 || name.length > 10) continue;
            var skip = false;
            for (var n = 0; n < CATE_NOISE_TEXTS.length; n++) if (name === CATE_NOISE_TEXTS[n]) skip = true;
            if (skip) continue;
            if (/^\d+$/.test(name)) continue;                       // 页码/年份行，不是分类
            var href = absUrl(attr(el, 'href'));
            if (!href || seenUrl[href] || isContentUrl(href)) continue;
            var shape = shapeOf(href);
            if (!//.test(shape)) continue;                       // 地址里没有可变段，聚不成轴
            seenUrl[href] = 1;
            if (!buckets[shape]) { buckets[shape] = {shape: shape, items: [], names: {}}; order.push(shape); }
            var bucket = buckets[shape];
            if (bucket.names[name]) continue;
            var r = null;
            try { r = el.getBoundingClientRect(); } catch (e) { r = null; }
            bucket.names[name] = 1;
            bucket.items.push({name: name, url: href, top: r ? r.top : 0, left: r ? r.left : 0});
        }
        var best = null;
        for (var k = 0; k < order.length; k++) {
            var b = buckets[order[k]];
            if (b.items.length < 3) continue;
            var top = Infinity;
            for (var t = 0; t < b.items.length; t++) top = Math.min(top, b.items[t].top);
            if (!best || b.items.length > best.items.length
                || (b.items.length === best.items.length && top < best.top)) {
                best = {items: b.items, top: top};
            }
        }
        if (!best) return [];
        best.items.sort(function (a, c) { return a.top - c.top || a.left - c.left; });
        var out = [];
        for (var z = 0; z < best.items.length; z++) out.push({name: best.items[z].name, url: best.items[z].url});
        return out;
    }

    // ---------------- 详情 ----------------

    /** 详情页里「导演：xxx」这类行：找文本以标签开头的节点，取冒号后内容。 */
    function labeled(html, labels) {
        var nodes = document.querySelectorAll('div,span,p,li,dd,dt,strong,a');
        var best = '';
        for (var i = 0; i < nodes.length; i++) {
            var el = nodes[i];
            if (!isVisible(el) || isOwnUi(el)) continue;
            var raw = cleanText(el.textContent);
            if (!raw || raw.length > 80) continue;
            for (var k = 0; k < labels.length; k++) {
                var label = labels[k];
                if (raw.indexOf(label) !== 0) continue;
                var value = raw.slice(label.length).replace(/^[：:\s/]+/, '').trim();
                if (value.length > best.length && value.length <= 60) best = value;
            }
        }
        return best;
    }

    function collectDetail() {
        var title = '';
        var heads = document.querySelectorAll('h1,h2,.title,[data-title]');
        for (var i = 0; i < heads.length; i++) {
            var value = cleanText(heads[i].textContent || attr(heads[i], 'data-title'));
            if (value && value.length >= 2 && value.length <= 40 && !isNoiseText(value)) { title = value; break; }
        }
        if (!title) {
            var og = document.querySelector('meta[property="og:title"],meta[name="og:title"]');
            title = og ? cleanText(attr(og, 'content')) : cleanText(document.title);
        }
        var pic = '';
        var ogImage = document.querySelector('meta[property="og:image"],meta[name="og:image"]');
        if (ogImage) pic = absUrl(attr(ogImage, 'content'));
        if (!pic) pic = pickPicture(document.body, null, title, '');
        var desc = labeled(document.body, ['简介', '剧情', '简介：', '剧情介绍']);
        if (!desc) {
            var meta = document.querySelector('meta[name="description"]');
            desc = meta ? cleanText(attr(meta, 'content')) : '';
        }
        var detail = {
            title: title,
            pic: pic,
            desc: desc.slice(0, 400),
            director: labeled(document.body, ['导演', '导演：']),
            actor: labeled(document.body, ['主演', '演员', '主演：']),
            type: labeled(document.body, ['类型', '影片类型']),
            area: labeled(document.body, ['地区', '国家']),
            year: labeled(document.body, ['年份', '年代', '上映']),
            remark: labeled(document.body, ['状态', '更新', '集数'])
        };
        return detail;
    }

    /**
     * 剧集：详情页里成组的短文本可点元素。容器分线（多组即多条线路），
     * 一组的项数明显占优时只取那组，避免把「相关推荐」当成集数。
     */
    function collectEpisodes() {
        var rows = [];
        var nodes = document.querySelectorAll('a,button,[role=button],li');
        var list = [];
        for (var i = 0; i < nodes.length; i++) {
            var el = nodes[i];
            if (!isVisible(el) || isOwnUi(el)) continue;
            var raw = text(el.textContent).replace(/\s+/g, ' ').trim();
            var t = cleanText(raw);
            // 只靠清洗后的文本判断会把「立即播放」判成空串——单集页就靠它撑一集，所以原始文本一起留着
            if (!raw || raw.length > 10) continue;
            var href = absUrl(attr(el, 'href'));
            var r = null;
            try { r = el.getBoundingClientRect(); } catch (e) { continue; }
            list.push({el: el, text: raw, clean: t, href: href, top: r.top, left: r.left, height: r.height});
        }
        for (var m = 0; m < list.length; m++) {
            var cur = list[m];
            var row = null;
            for (var x = 0; x < rows.length; x++) {
                var tolerance = Math.max(6, Math.min(cur.height, rows[x].height) * 0.5);
                if (Math.abs(rows[x].top - cur.top) <= tolerance) { row = rows[x]; break; }
            }
            if (!row) { row = {top: cur.top, height: cur.height, items: []}; rows.push(row); }
            row.items.push(cur);
        }
        var groups = [];
        for (var y = 0; y < rows.length; y++) {
            var items = rows[y].items;
            if (!items.length) continue;
            items.sort(function (a, b) { return a.left - b.left; });
            var episodes = pickEpisodes(items);
            if (!episodes.length) continue;
            var name = headingOf(items[0].el);
            if (hitsAnyText(name, LINE_NAME_NO)) continue;   // 导航/公告块不是线路
            groups.push({name: name, episodes: episodes, top: items[0].top, left: items[0].left});
        }
        if (!groups.length) return [];
        // 先按出现顺序排：线路名是按页面顺序对上的，数量降序会把这个对应关系打乱
        groups.sort(function (a, b) { return a.top - b.top || a.left - b.left; });
        return groups;
    }

    /**
     * 一行的项里挑出真正的剧集项。
     *
     * <p>「立即播放」这类按钮算不算一集是有条件的：
     * <ul>
     *   <li>这一行还有真实剧集（数字、第 N 集、EP…）时，「立即播放」只是播放入口，排除；</li>
     *   <li>这一行只有它一个（电影、只有一条源的剧），它就是唯一的一集，按「正片」收下。</li>
     * </ul>
     * 以前无条件排除，结果单集的电影/刚开播的剧直接抽成 0 集、被打回网页。
     */
    function pickEpisodes(items) {
        var episodes = [];
        var seen = {};
        var realCount = 0;
        for (var i = 0; i < items.length; i++) {
            if (looksLikeEpisode(items[i].text)) realCount++;
        }
        for (var z = 0; z < items.length; z++) {
            var item = items[z];
            var label = item.clean || item.text;
            if (seen[label]) continue;
            // 「更新至第N集」是备注不是剧集；线路/播放源块里的控件是线路切换也不是剧集
            if (hitsAnyText(label, EPISODE_TITLE_NO)) continue;
            if (inLineContainer(item.el)) continue;
            if (looksLikeEpisode(item.text) || looksLikeEpisode(label)) {
                seen[label] = 1;
                episodes.push({name: label, link: item.href || ''});
                continue;
            }
            // 只有真实剧集不存在时，单独的播放按钮才代表「这一集」
            if (realCount === 0 && looksLikePlayLabel(item.text)) {
                seen[label] = 1;
                episodes.push({name: '正片', link: item.href || ''});
            }
        }
        return episodes;
    }

    /** 播放入口的常见写法；单独出现时按一集算，和真实剧集同现时排除。 */
    function looksLikePlayLabel(value) {
        var t = text(value).replace(/\s+/g, '').trim();
        if (!t) return false;
        return /^(立即播放|立播放|播放|在线播放|在线观看|开始播放|点播|观看|Play|PLAY|播放正片)$/.test(t);
    }

    /** 「集」的样子：正片/第1集/EP1/HD/数字本身。单集页面全靠这条保住。 */
    function looksLikeEpisode(value) {
        var t = cleanText(value);
        if (!t) return false;
        if (/^\d{1,4}$/.test(t)) return true;
        return /^(正片|正劇|全集|抢先版|先导片|预告|花絮|HD|高清|TC|BD|第\s*\d+\s*[集话話期]|EP\s*\d+|\d+\s*[集话話期]|上集|下集)$/i.test(t);
    }

    /** 下一页地址：列表翻页要在网页/列表之间保持一致，不能翻了几页切一下就回第一页。 */
    function nextPageUrl() {
        var nodes = document.querySelectorAll('a,button');
        for (var i = 0; i < nodes.length; i++) {
            var el = nodes[i];
            if (!isVisible(el)) continue;
            var t = cleanText(el.textContent);
            if (t !== '下一页' && t !== '下页' && t !== '›' && t !== '»' && t !== '>') continue;
            var href = absUrl(attr(el, 'href'));
            if (href) return href;
        }
        return '';
    }

    // ---------------- 搜索 ----------------

    /** 搜索 URL：<form action> + <input name> 推模板；退而求其次找页面里带 search 的链接。 */
    function searchTemplate() {
        var form = document.querySelector('form');
        if (form) {
            var action = attr(form, 'action') || attr(form, 'data-action');
            var inputs = form.querySelectorAll('input');
            var name = '';
            for (var i = 0; i < inputs.length; i++) {
                var type = attr(inputs[i], 'type').toLowerCase();
                if (type === 'text' || type === 'search' || type === '') {
                    name = attr(inputs[i], 'name');
                    if (name) break;
                }
            }
            if (action && name) {
                var method = (attr(form, 'method') || 'get').toLowerCase();
                var base = absUrl(action);
                // POST 表单：地址里拼不出参数（奇优这类 maccms 站 GET 搜索会被 302 弹回首页），
                // 交给宿主用页面自己的表单语义提交，这里只报 action 与字段名。
                if (method.indexOf('post') >= 0) return {url: base, method: 'post', field: name};
                var sep = base.indexOf('?') > 0 ? '&' : '?';
                return {url: base + sep + name + '={wd}', method: 'get', field: name};
            }
        }
        var links = document.querySelectorAll('a[href]');
        for (var k = 0; k < links.length; k++) {
            var href = attr(links[k], 'href');
            if (!/search|sousuo|so\b/i.test(href)) continue;
            return {url: absUrl(href).replace(/[?&](wd|kw|key|q|s|word)=.*$/, '') + (href.indexOf('?') > 0 ? '&' : '?') + 'wd={wd}',
                method: 'get', field: 'wd'};
        }
        return null;
    }

    var api = {
        version: VERSION,
        list: function (limit) {
            var items = collectItems(limit);
            var groups = collectGroups();
            var withPic = 0;
            for (var i = 0; i < items.length; i++) if (items[i].pic) withPic++;
            return {
                version: VERSION,
                url: window.location.href,
                title: cleanText(document.title),
                cates: collectCates(),
                groups: groups,
                items: items,
                nextUrl: nextPageUrl(),
                stats: {
                    items: items.length,
                    withPic: withPic,
                    // 宿主用它决定「切原生列表还是留在网页」：条目够多、海报够全才算抽成
                    usable: items.length >= 6 && withPic * 100 >= items.length * 60
                }
            };
        },
        detail: function () {
            var detail = collectDetail();
            detail.groups = applyLineNames(collectEpisodes());
            // 命好名之后再按集数降序：宿主展示时大线路在前，名字仍是对应上的那一个
            detail.groups.sort(function (a, b) { return b.episodes.length - a.episodes.length; });
            detail.url = window.location.href;
            detail.version = VERSION;
            detail.stats = {
                episodes: countEpisodes(detail.groups),
                // 单集也算抽成：电影、刚开播的剧只有 1 集，按「≥2」判会把它们全打回网页
                usable: countEpisodes(detail.groups) >= 1 && (detail.title || detail.pic) !== ''
            };
            return detail;
        },
        search: function () {
            return searchTemplate();
        }
    };

    function countEpisodes(groups) {
        var n = 0;
        for (var i = 0; i < groups.length; i++) n += groups[i].episodes.length;
        return n;
    }

    // 只为单测把纯函数露出来，页面里正常用 FmExtract
    api._internal = {
        cleanText: cleanText,
        absUrl: absUrl,
        isBadPicture: isBadPicture,
        isNoiseText: isNoiseText,
        dedupe: dedupe,
        countEpisodes: countEpisodes,
        looksLikeEpisode: looksLikeEpisode,
        looksLikePlayLabel: looksLikePlayLabel,
        pickEpisodes: pickEpisodes,
        shapeOf: shapeOf,
        digitsOf: digitsOf
    };

    root.FmExtract = api;
    if (typeof module === 'object' && module && module.exports) module.exports = api;
})(typeof window === 'undefined' ? this : window);
