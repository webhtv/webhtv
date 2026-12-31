/*
 * col_type 渲染层。
 *
 * 一张表定「一行几列、左右留白多少」（照 ArticleColTypeEnum / help_col_type.json），
 * 一个分组器把需要连续 push 聚合的类型（scroll_button / flex_button）攒成一块，
 * 其余按格位顺序流式铺开——和海阔 RecyclerView(GridLayoutManager spanCount=12) 的打包规则一致。
 *
 * 这里只认 col_type，不做「这条是不是海报、是不是按钮」的判断：规则写什么就画什么。
 */
(function (global) {
    'use strict';

    /**
     * 海阔原生列表的栅格：GridLayoutManager(context, 60)，ItemDecoration 的 spanCount 就是 60。
     * 每个 col_type 占几格由 ArticleColTypeEnum.getSpanCountByItemType 给，竖屏取 spanCount、横屏取 landSpanCount。
     * 所以「一行几列」= 60 / span，别再拿 12 或别的基数去换算。
     */
    var GRID = 60;

    /**
     * code → [竖屏 span, leftRight, 横屏 span]，逐条从 ArticleColTypeEnum 的
     * <init>(name, ordinal, itemType, code, leftRight, spanCount, landSpanCount) 抄来。
     * leftRight 只有一份，横竖屏共用；变的只有 span（横屏列数变多）。
     */
    var COLTYPE = {
        // header 的左右留白跟海报卡同一档（12）：留白 0 时 chip 行会顶到屏幕边，跟下面的海报对不齐。
        movie_3: [20, 12, 10], header: [60, 12, 60], footer: [60, 0, 60],
        movie_1: [60, 0, 60], text_1: [60, 0, 60], text_2: [30, 10, 15],
        pic_1: [60, 0, 60], pic_2: [30, 12, 15], movie_2: [30, 12, 15],
        pic_3: [20, 3, 20], text_3: [20, 10, 20], text_4: [15, 10, 15],
        icon_4: [15, 10, 10], icon_small_4: [15, 10, 10], icon_round_4: [15, 10, 10],
        icon_round_small_4: [15, 10, 10], icon_2: [30, 10, 15], text_center_1: [60, 0, 60],
        pic_1_full: [60, 0, 60], movie_1_left_pic: [60, 0, 60], movie_1_vertical_pic: [60, 0, 60],
        long_text: [60, 0, 60], line: [60, 0, 60], rich_text: [60, 0, 60],
        icon_small_3: [20, 10, 20], line_blank: [60, 0, 60], movie_3_marquee: [20, 12, 10],
        avatar: [60, 0, 60], blank_block: [60, 0, 60], pic_3_square: [20, 0, 20],
        big_blank_block: [60, 0, 60], pic_1_card: [60, 0, 60], icon_1_search: [60, 0, 60],
        x5_webview_single: [60, 0, 60], icon_2_round: [30, 10, 15], icon_4_card: [15, 10, 10],
        flex_button: [60, 2, 60], scroll_button: [60, 2, 60],
        input: [60, 12, 60], text_5: [12, 5, 12], movie_1_vertical_pic_blur: [60, 0, 60],
        big_big_blank_block: [60, 0, 60], pic_2_card: [30, 10, 15],
        icon_5: [12, 10, 12], text_icon: [60, 0, 60], pic_1_center: [60, 0, 60],
        icon_3_round_fill: [20, 10, 20], icon_3_fill: [20, 10, 20],
        video: [60, 0, 60], icon_1_left_pic: [60, 0, 60], icon_5_no_crop: [12, 10, 12],
    };

    /** 当前行的已用格数，用来还原 GridLayoutManager 的 spanIndex。 */
    var flowUsed = 0;

    /** 海阔用 Configuration.orientation == ORIENTATION_LANDSCAPE 判横屏，取 landSpanCount。 */
    function isLand() {
        return window.innerWidth > window.innerHeight;
    }

    /**
     * 还原 BaseDividerItem.getItemOffsets（ArticleListAdapter$MyDividerItem 只覆写了 getLeftRight，
     * 即 dp(ArticleColTypeEnum.leftRight)，noBorder 恒 false，走的是常规分支）：
     *
     * <pre>
     * left  = (spanCount - spanIndex) / spanCount * lr
     * right = (spanCount + 1) * lr / spanCount - left
     * </pre>
     *
     * 独占整行（span == spanCount）时 left = right = lr。结果就是「外侧 lr、列间也是 lr」。
     */
    function offsets(type) {
        var v = COLTYPE[type] || [GRID, 0, GRID];
        var span = isLand() ? v[2] : v[0], lr = v[1];
        // 放不下就换行：GridLayoutManager 也是这么做的（spanIndex 超出可变列数即另起一行）。
        // 先判再加，否则上一行用到 57 格时再来一条 span=12，会被算成「还在这一行」，
        // 偏移按 57 算出来，整排就比下一排向右偏——正是「第一排对不齐」。
        if (flowUsed + span > GRID) flowUsed = 0;
        var spanIndex = flowUsed;
        flowUsed += span;
        if (flowUsed >= GRID) flowUsed = 0;
        if (!lr) return { span: span, left: 0, right: 0 };
        if (span >= GRID) return { span: span, left: lr, right: lr };
        var left = Math.round(lr * (GRID - spanIndex) / GRID * 10) / 10;
        var right = Math.round((lr * (GRID + 1) / GRID - left) * 10) / 10;
        return { span: span, left: left, right: Math.max(0, right) };
    }

    function esc(text) {
        return String(text == null ? '' : text)
            .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
    }

    /**
     * 富文本白名单：海阔的标题/简介里带 <font color="#00CED1"><b>热门电影</b></font> 这类标签，
     * 海阔按 Html.fromHtml 渲染，宿主要是一律 esc，页面上就直接露出标签源码。
     *
     * <p>只放行排版类标签：脚本/图片/链接一律拆成纯文本（<a> 不给，避免页内跳转框住用户）。
     * 属性也只留颜色，且颜色值要过格式白名单，别的属性（onclick、style 里的 url()）全删。
     */
    var RICH_TAGS = {
        B: 1, STRONG: 1, I: 1, EM: 1, U: 1, S: 1, STRIKE: 1, BR: 1,
        FONT: 1, SPAN: 1, SMALL: 1, BIG: 1, P: 1, DIV: 1
    };

    /** 颜色值白名单：#rgb/#rrggbb/#rrggbbaa、颜色名、rgb()/rgba()。 */
    function safeColor(value) {
        var v = String(value == null ? '' : value).trim();
        if (!v) return '';
        if (/^#[0-9a-f]{3,8}$/i.test(v)) return v;
        if (/^[a-z]{3,20}$/i.test(v)) return v;
        if (/^rgba?\(\s*[\d.%\s,]+\)$/i.test(v)) return v;
        return '';
    }

    /**
     * 规则给的文字色是按**浅色界面**写的：河豚详情页的简介就是
     * {@code title += '<br><font color="grey">' + 简介}，展开时脚本把 grey 换成 black
     * （{@code (…,{"show":"black","hide":"grey"})}）。在深色底上展开后就是纯黑，一个字都看不见。
     *
     * <p>海阔本体没做深色适配，靠 Android 10+ 对 targetSdk≤28 的 force dark 把浅色界面整体反色，
     * 写死的 black 也是被系统反色救回来的。我们是自绘，没有那一层，只能自己把颜色往当前主题那一侧翻：
     * 中性色（黑/灰/白）按相对亮度判断——深色底上太暗的字、浅色底上太亮的字，一律不落色、
     * 让它继承父级（.txt/.rich 都是 var(--fg)）；有彩色的强调色（青 #00CED1、红、橙）一律原样保留。
     */
    var COLOR_META = {};

    function channel(v) {
        v /= 255;
        return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    /** 颜色名/hex/rgb() 交给浏览器解析一次并缓存：返回 {lum 相对亮度, sat 彩度}，认不出来返回 null。 */
    function colorMeta(c) {
        if (Object.prototype.hasOwnProperty.call(COLOR_META, c)) return COLOR_META[c];
        if (!document.body) return null;
        var meta = null;
        var probe = document.createElement('span');
        probe.style.color = '';
        probe.style.color = c;
        if (probe.style.color) {
            probe.style.display = 'none';
            document.body.appendChild(probe);
            var got = getComputedStyle(probe).color || '';
            if (probe.parentNode) probe.parentNode.removeChild(probe);
            var m = /rgba?\((\d+)\s*,\s*(\d+)\s*,\s*(\d+)/.exec(got);
            if (m) {
                var r = +m[1], g = +m[2], b = +m[3];
                meta = {
                    lum: 0.2126 * channel(r) + 0.7152 * channel(g) + 0.0722 * channel(b),
                    sat: Math.max(r, g, b) - Math.min(r, g, b)
                };
            }
        }
        COLOR_META[c] = meta;
        return meta;
    }

    /** 返回要落在这个节点上的颜色；空串表示「不落色、继承父级」。 */
    function themeColor(c) {
        if (!c) return '';
        var meta = colorMeta(c);
        if (!meta) return c;
        if (meta.sat > 40) return c;            // 有彩色的强调色：青/红/橙，两种主题都看得见
        var light = document.documentElement.classList.contains('theme-light');
        if (light) return meta.lum > 0.72 ? '' : c;   // 浅底：近白的字交给父级（--fg 是深色）
        return meta.lum < 0.32 ? '' : c;              // 深底：近黑的字交给父级（--fg 是浅色）
    }

    /** 只保留白名单属性：font[color]、span/p/div 的 style 里只留 color。 */
    function stripAttrs(el) {
        var tag = (el.tagName || '').toUpperCase();
        var keepColor = '';
        if (tag === 'FONT') {
            keepColor = themeColor(safeColor(el.getAttribute('color')));
        } else if (tag === 'SPAN' || tag === 'P' || tag === 'DIV') {
            var style = el.getAttribute('style') || '';
            var match = /(?:^|;)\s*color\s*:\s*([^;]+)/i.exec(style);
            if (match) keepColor = themeColor(safeColor(match[1]));
        }
        var names = [];
        for (var i = 0; i < el.attributes.length; i++) names.push(el.attributes[i].name);
        for (var j = 0; j < names.length; j++) el.removeAttribute(names[j]);
        if (keepColor) {
            if (tag === 'FONT') el.setAttribute('color', keepColor);
            else el.setAttribute('style', 'color:' + keepColor);
        }
    }

    /** 逐个节点清洗：不认识的标签拆成它的子节点，认识的标签只留颜色。 */
    function cleanNode(node) {
        var child = node.firstChild;
        while (child) {
            var next = child.nextSibling;
            if (child.nodeType === 8) {
                node.removeChild(child);
            } else if (child.nodeType === 1) {
                if (!RICH_TAGS[(child.tagName || '').toUpperCase()]) {
                    // 不认识的标签剥壳保留文字，然后从头再走一遍（插入的子节点还没检查过）。
                    while (child.firstChild) node.insertBefore(child.firstChild, child);
                    node.removeChild(child);
                    cleanNode(node);
                    return;
                }
                cleanNode(child);
                stripAttrs(child);
            }
            child = next;
        }
    }

    /** 逐段文字套“红色”/‘橙色’着色（标签内部也照做，但不会破坏标签结构）。 */
    function paintText(node) {
        var child = node.firstChild;
        while (child) {
            var next = child.nextSibling;
            if (child.nodeType === 3) {
                var text = child.nodeValue || '';
                if (text.indexOf('“') >= 0 || text.indexOf('‘') >= 0) {
                    var span = document.createElement('span');
                    span.innerHTML = esc(text)
                        .replace(/“([^”]{0,80})”/g, '<span class="c-red">$1</span>')
                        .replace(/‘([^’]{0,80})’/g, '<span class="c-orange">$1</span>');
                    node.replaceChild(span, child);
                }
            } else if (child.nodeType === 1) {
                paintText(child);
            }
            child = next;
        }
    }

    /**
     * 海阔的文本标记：`““ … ””` 与 `‘‘ … ’’` 是**成对的区间标记**，本身不是要显示的字。
     *
     * <p>真值在 APK 的 {@code TextViewUtils.setSpanText}：以 `““` 把整串切段，第一段是普通文字，
     * 其后每一段再按 `””` 切成「标记内的内容 / 标记外的内容」，标记内包 {@code <font color=#FF0000>}；
     * `‘‘…’’` 同理，颜色换成 {@code #f0983c}。切完再交给 Html.fromHtml。
     *
     * <p>典型例子就是 {@code UI.chip} 的选中态：title = `““` + `””` + `<b><font color="#00CED1">剧集</font></b>`
     * —— 切开后红色段为空，正文照常输出，四个引号一个都不显示。
     * 之前只剥「首尾成对」的引号，中间那对 `””` 就原样露在界面上（用户看到的 `”` 就是这么来的）。
     */
    var MARK_OPEN = '\u201c\u201c', MARK_CLOSE = '\u201d\u201d';
    var MARK_OPEN2 = '\u2018\u2018', MARK_CLOSE2 = '\u2019\u2019';

    function spanText(text) {
        var s = String(text == null ? '' : text);
        if (!s) return '';
        if (s.indexOf(MARK_OPEN) >= 0) return marked(s, MARK_OPEN, MARK_CLOSE, '#FF0000');
        if (s.indexOf(MARK_OPEN2) >= 0) return marked(s, MARK_OPEN2, MARK_CLOSE2, '#f0983c');
        return s;
    }

    function marked(text, open, close, color) {
        var parts = String(text).split(open);
        var out = parts[0];
        for (var i = 1; i < parts.length; i++) {
            var seg = parts[i].split(close);
            if (seg[0]) out += '<font color="' + color + '">' + seg[0] + '</font>';
            for (var j = 1; j < seg.length; j++) out += seg[j];
        }
        return out;
    }

    /**
     * 还原标题里的 HTML 实体。规则常用 {@code &nbsp;} 当缩进（期刊目录的「&nbsp;&nbsp;&nbsp;&nbsp;· 篇名」），
     * 纯文本路径只做 HTML 转义、不还原实体，界面上显示的就是字面量「&nbsp;」（用户看到的杂乱字母）。
     * 带标签的文本走 DOMParser，那边本来就会解码，这里只补纯文本一路。
     */
    function decodeEntities(text) {
        var t = String(text == null ? '' : text);
        if (t.indexOf('&') < 0) return t;
        return t.replace(/&nbsp;/g, ' ').replace(/&ensp;/g, ' ').replace(/&emsp;/g, ' ')
            .replace(/&quot;/g, '"').replace(/&apos;/g, "'").replace(/&#39;/g, "'")
            .replace(/&lt;/g, '<').replace(/&gt;/g, '>')
            .replace(/&ldquo;/g, '\u201c').replace(/&rdquo;/g, '\u201d')
            .replace(/&hellip;/g, '\u2026').replace(/&mdash;/g, '\u2014')
            .replace(/&#x([0-9a-fA-F]+);/g, function (all, hex) {
                var code = parseInt(hex, 16);
                return isFinite(code) ? String.fromCodePoint(code) : all;
            })
            .replace(/&#(\d+);/g, function (all, dec) {
                var code = parseInt(dec, 10);
                return isFinite(code) ? String.fromCodePoint(code) : all;
            })
            .replace(/&amp;/g, '&');
    }

    /** 海阔的文本约定：标记区间着色 + 按白名单解析内嵌的排版标签。 */
    function colorize(text) {
        var raw = spanText(text);
        if (!raw) return '';
        if (raw.indexOf('<') < 0) {
            // 没有标签就按纯文本走，省掉建 DOM 的开销（列表里绝大多数条目都是这种）。
            return esc(decodeEntities(raw))
                .replace(/“([^”]{0,80})”/g, '<span class="c-red">$1</span>')
                .replace(/‘([^’]{0,80})’/g, '<span class="c-orange">$1</span>');
        }
        // 用 DOMParser 而不是 createElement+innerHTML：解析出来的是惰性文档，
        // 里面的 <img onerror>、<script> 不会加载也不会执行，清理前就等于安全。
        var doc = new DOMParser().parseFromString('<div id="rt">' + raw + '</div>', 'text/html');
        var box = doc ? doc.getElementById('rt') : null;
        if (!box) return esc(raw);
        cleanNode(box);
        paintText(box);
        return box.innerHTML;
    }

    /** 去掉标签与标记后的可见文字（判断空 chip / 空标题用）。 */
    function plainText(html) {
        return decodeEntities(spanText(html)).replace(/<[^>]*>/g, '').replace(/\s+/g, ' ').trim();
    }

    function extraOf(item) {
        var raw = item && item.extra;
        if (!raw) return {};
        if (typeof raw === 'object') return raw;
        try {
            var parsed = JSON.parse(raw);
            return parsed && typeof parsed === 'object' ? parsed : {};
        } catch (e) {
            return {};
        }
    }

    // ------------------------------------------------------------------ 规则原生组件

    var nvId = 0;

    /** 这一条是不是规则的原生组件（extra.nativeView）。不是就返回 null，走原来的 col_type 渲染。 */
    function nvOf(item) {
        var extra = extraOf(item);
        var nv = extra && extra.nativeView;
        if (!nv || typeof nv !== 'object') return null;
        return nv.kind ? nv : null;
    }

    /**
     * 规则给的配色可能按本体的浅色底给（ExpandableIntro 的默认 textColor 就是 #333333），
     * 直接照抄到我们的深色底上等于看不见字，暗色一律换成 --fg。
     */
    function nvColor(color, fallback) {
        var raw = String(color == null ? '' : color).trim();
        var m = /^#([0-9a-f]{3}|[0-9a-f]{6})$/i.exec(raw);
        if (!m) return fallback;
        var hex = m[1];
        if (hex.length === 3) hex = hex[0] + hex[0] + hex[1] + hex[1] + hex[2] + hex[2];
        var r = parseInt(hex.substring(0, 2), 16),
            g = parseInt(hex.substring(2, 4), 16),
            b = parseInt(hex.substring(4, 6), 16);
        var lum = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255;
        return lum < 0.45 ? fallback : raw;
    }

    function nvNum(value, fallback, min, max) {
        if (value === null || value === undefined || value === '') return fallback;
        var n = Number(value);
        if (!isFinite(n)) return fallback;
        return Math.max(min, Math.min(max, n));
    }

    /**
     * 影视详情头部（规则页 MovieDetailHeader.row() 的 spec）。
     *
     * 字段照 MovieDetailHeader.normalize()：item{title,original,cover,score,ratingCount,meta,
     * tags[],director,actors,actorLabel}，外加 backdropHeight/topInset/titleSize。
     */
    function nvHeader(nv) {
        var it = nv.item || {};
        var cover = /^(https?:\/\/|data:image\/)/i.test(String(it.cover || '')) ? String(it.cover) : '';
        var backdrop = nvNum(nv.backdropHeight, 300, 180, 480);
        var inset = nvNum(nv.topInset, 140, 80, 240);
        var titleSize = nvNum(nv.titleSize, 25, 18, 32);
        var score = Number(it.score) || 0;
        var count = Math.floor(Number(it.ratingCount) || 0);
        var title = String(it.title || '').trim();
        if (!title) return '';
        var tags = Array.isArray(it.tags) ? it.tags : [];
        var tagHtml = '';
        for (var i = 0; i < tags.length && i < 8; i++) {
            var tag = String(tags[i] || '').trim();
            if (tag) tagHtml += '<span class="nv-tag">' + esc(tag) + '</span>';
        }
        var credits = '';
        var director = String(it.director || '').trim();
        var actors = String(it.actors || '').trim();
        if (director) credits += '<div class="nv-credit"><span class="nv-credit-k">导演</span>' + esc(director) + '</div>';
        if (actors) credits += '<div class="nv-credit"><span class="nv-credit-k">' + esc(String(it.actorLabel || '主演')) + '</span>' + esc(actors) + '</div>';
        var rating = '';
        if (score > 0) {
            rating = '<div class="nv-rating"><div class="nv-score">' + esc(score.toFixed(1)) +
                '<span class="nv-score-max"> /10</span></div>' +
                (count > 0 ? '<div class="nv-count">' + (count >= 10000 ? (count / 10000).toFixed(1) + '万' : String(count)) + '人评分</div>' : '') +
                '</div>';
        }
        return '<div class="nv-header" style="--nv-h:' + backdrop + 'px;--nv-inset:' + inset + 'px;--nv-title:' + titleSize + 'px">' +
            '<div class="nv-backdrop">' +
            (cover ? '<img src="' + esc(cover) + '" alt="" loading="lazy">' : '') +
            '<div class="nv-veil"></div></div>' +
            '<div class="nv-body">' +
            '<div class="nv-ident"><div class="nv-names">' +
            '<div class="nv-title">' + esc(title) + '</div>' +
            (String(it.original || '').trim() ? '<div class="nv-original">' + esc(String(it.original).trim()) + '</div>' : '') +
            '</div>' + rating + '</div>' +
            (String(it.meta || '').trim() ? '<div class="nv-meta">' + esc(String(it.meta).trim()) + '</div>' : '') +
            (tagHtml ? '<div class="nv-tags">' + tagHtml + '</div>' : '') +
            credits +
            '</div></div>';
    }

    /**
     * 可展开收起的简介（规则页 ExpandableIntro.row() 的 spec）。
     *
     * 本体是一个 TextView + 「展开全文/收起」按钮。这里必须做成**能被遥控选中**的按钮：
     * 电视上没有鼠标，焦点集合只收 .focusable/button/input/textarea 与富文本里的 <a href>，
     * 一个纯 label 在电视上永远拿不到焦点，等于展不开。所以用带 tabindex 的 button，
     * 点击/回车由 app.js 的 click 分支统一切换（不伪造 data-i，不会被当成「点了第 n 条」）。
     */
    function nvIntro(nv) {
        var it = nv.item || {};
        var text = String(it.text || '');
        if (!text) return '';
        var lines = nvNum(nv.previewLines, 3, 1, 30);
        var size = nvNum(nv.textSize, 14, 10, 26);
        var titleSize = nvNum(nv.titleSize, 15, 10, 26);
        var inset = nvNum(nv.inset, 16, 0, 32);
        var textColor = nvColor(nv.textColor, 'var(--fg)');
        var titleColor = nvColor(nv.titleColor, 'var(--accent)');
        var moreColor = nvColor(nv.moreColor, 'var(--accent)');
        var uid = 'nv-intro-' + (nvId++);
        return '<div class="nv-intro" data-nv-intro="' + uid + '" style="padding-left:' + inset + 'px;padding-right:' + inset + 'px;' +
            '--nv-lines:' + lines + ';--nv-size:' + size + 'px;--nv-tsize:' + titleSize + 'px;' +
            '--nv-fg:' + textColor + ';--nv-tc:' + titleColor + ';--nv-mc:' + moreColor + '">' +
            '<div class="nv-intro-title">' + esc(String(nv.title || '剧情简介')) + '</div>' +
            '<div class="nv-intro-text">' + richHtml(text) + '</div>' +
            '<button type="button" class="nv-more focusable" data-nv-toggle="' + uid + '" tabindex="0" role="button">展开全文</button>' +
            '</div>';
    }

    function isOnChip(item) {
        var url = (item && item.url) || '';
        var extra = extraOf(item);
        if (extra.selected === true || extra.on === true) return true;
        return url.indexOf('hiker://empty') === 0;
    }

    function typeOf(item) {
        var t = item && item.type ? String(item.type).trim() : '';
        return t || 'text_1';
    }

    function imageOf(item) {
        return (item && (item.pic || item.img || (/(\.jpg|\.jpeg|\.png|\.webp|\.gif)(\?|#|$)/i.test(item.url || '') ? item.url : ''))) || '';
    }

    function openAttr(index) {
        return ' data-i="' + index + '" tabindex="0" role="button"';
    }

    function wrap(inner, cls, off, index, extraStyle) {
        // off 必须是 offsets() 的返回对象。误传数字（span）时 --span 会变成 undefined，
        // CSS 里 span 非法 → 该格只占 1 列，而且 offsets() 没被调用，flowUsed 不推进：
        // 这一行既没真正换行、也没占够格数，后面的条目就接着上一行继续排，
        // 表现就是「第一排少一格、最右那个被挤到第二排」。这里兜底成独占整行。
        if (!off || typeof off !== 'object') {
            flowUsed = 0;
            off = {span: GRID, left: 0, right: 0};
        }
        var style = '--span:' + off.span + ';--ol:' + off.left + 'px;--or:' + off.right + 'px;' + (extraStyle || '');
        var clickable = index === undefined || index === null ? '' : openAttr(index);
        var focus = index === undefined || index === null ? '' : ' focusable';
        return '<div class="item ' + (cls || '') + focus + '" style="' + style + '"' + clickable + '>' + inner + '</div>';
    }

    function pic(url, shape, alt) {
        if (!url) return '<div class="pic ' + shape + '"></div>';
        // 不再写 referrerpolicy="no-referrer"：规则站的图大多校验 Referer，
        // 主动摘掉来源只会让防盗链站点一律空白。请求头由宿主在 shouldInterceptRequest 里代发补齐。
        return '<div class="pic ' + shape + '"><img loading="lazy" src="' + esc(url) + '" alt="' + esc(alt || '') + '"></div>';
    }

    function titleOf(item) {
        return item && item.title ? String(item.title) : '';
    }

    // ------------------------------------------------------------------ 单条渲染

    function renderOne(item, index, tv) {
        var t = typeOf(item);
        // 海阔本体对认不出的 col_type 一律按 movie_3 画（ArticleColTypeEnum.getByCode 找不到就返回 MOVIE_3）。
        // 以前这里自己发明了 card_pic_* 的样式：封面当整卡底色做高斯模糊、标题再压在图上——
        // 本体根本没有这套，屏幕上就是「图糊得看不出是啥、字还盖着图」。
        if (!COLTYPE[t]) t = 'movie_3';
        var off = offsets(t);
        var title = titleOf(item);
        var desc = item && item.desc ? String(item.desc) : '';
        var url = (item && item.url) || '';
        var extra = extraOf(item);
        var img = imageOf(item);

        /*
         * 规则的原生组件（extra.nativeView）。
         *
         * 青花瓷这类规则的详情页不自己拼标题/海报/简介，而是 require 自己的
         * MovieDetailHeader / ExpandableIntro 子页，让子页生成一条
         * 「col_type=text_center_1、title=" "、extra.nativeView={kind,item,…}」的空条目，
         * 再由 NativeCarousel 的 Host.mount 把这一格换成原生控件。
         *
         * 那个 mount 是反射本体的视图树（field(activity,"articleListFragment")、
         * com.example.hikerview.R.id.frag_article_list_recycler_view、adapter.getHeaderLayoutCount、
         * fragment.clickItem/dealUrlPos）——这些名字 webhtv 一个都没有，所以在本体里能挂上、
         * 在我们这儿必定无声失败，屏幕上只剩那条空条目。
         *
         * 修法不是去模拟本体的反射（那是另一套 App），而是吃同一份 spec：
         * 组件要显示的数据全在 spec.item 里（标题/原名/封面/评分/评分人数/meta/标签/导演/主演，
         * 简介是 spec.item.text + previewLines/字号/配色），这里按本体的排版把它画成 HTML。
         * 规则侧一个字都不用改。
         */
        var nv = nvOf(item);
        if (nv) {
            // 这两类组件在规则里都占满整行（本体是整格替掉）。
            var nvOff = offsets('rich_text');
            if (nv.kind === 'movieDetailHeader') return wrap(nvHeader(nv), 'nv', nvOff, undefined);
            if (nv.kind === 'expandableIntro') return wrap(nvIntro(nv), 'nv', nvOff, undefined);
        }

        switch (t) {

            // ---------------------------------------------------------- 影视卡片

            // 海阔的 desc 是海报底部的角标（「蓝光超清」「更新至第8集」），不是图下的一行说明。
            // 三列 item_movie_tools：图 150dip、角标 14sp 居中；两列 item_movie_two_col：图 120dip、角标 12sp 右对齐。
            case 'movie_3':
                return wrap('<div class="card">' +
                    '<div class="poswrap">' + pic(img, 'poster round') +
                    (desc ? '<div class="badge">' + colorize(desc) + '</div>' : '') + '</div>' +
                    '<div class="name">' + colorize(title) + '</div></div>',
                    'movie poster-card', off, index);

            case 'movie_2':
                return wrap('<div class="card">' +
                    '<div class="poswrap">' + pic(img, 'poster round') +
                    (desc ? '<div class="badge">' + colorize(desc) + '</div>' : '') + '</div>' +
                    '<div class="name">' + colorize(title) + '</div></div>',
                    'movie poster-card poster-2', off, index);

            case 'movie_3_marquee':
                return wrap('<div class="card marquee">' +
                    '<div class="poswrap">' + pic(img, 'poster round') +
                    (desc ? '<div class="badge">' + colorize(desc) + '</div>' : '') + '</div>' +
                    '<div class="name"><span>' + colorize(title) + '</span></div></div>',
                    'movie poster-card', off, index);

            case 'movie_1':
                return wrap('<div class="card one">' + pic(img, 'wide round') +
                    (title ? '<div class="name">' + colorize(title) + '</div>' : '') +
                    (desc ? '<div class="desc">' + colorize(desc) + '</div>' : '') + '</div>' +
                    (extra.lineVisible === false ? '' : '<div class="hr"></div>'),
                    'movie', off, index);

            case 'movie_1_left_pic':
                return wrap('<div class="card one">' +
                    '<div class="row"><div class="thumb">' + pic(img, 'square round') + '</div>' +
                    '<div class="body">' + (title ? '<div class="name">' + colorize(title) + '</div>' : '') +
                    (desc ? '<div class="desc">' + colorize(desc) + '</div>' : '') + '</div></div>' +
                    (extra.lineVisible === false ? '' : '<div class="hr"></div>') + '</div>',
                    'movie', off, index);

            // 带 blur 的竖图卡（movie_one_col_vertical_pic_blur）：海阔本体是把封面放大、
            // 高斯模糊后当整卡底色。WebView 里这层模糊既救不回来（18px 模糊后只剩一团，
            // 再压暗就是「一大片阴影」），又盖不住清晰封面，所以直接按普通竖图卡渲染——
            // 封面本身清晰，外形与本体一致（95×130 圆角 + 右侧标题/简介）。
            case 'movie_1_vertical_pic':
            case 'movie_1_vertical_pic_blur':
                return wrap('<div class="card one">' +
                    '<div class="row"><div class="thumb vert">' + pic(img, 'poster round') + '</div>' +
                    '<div class="body">' + (title ? '<div class="name">' + colorize(title) + '</div>' : '') +
                    (desc ? '<div class="desc">' + colorize(desc) + '</div>' : '') + '</div></div>' +
                    (extra.lineVisible === false ? '' : '<div class="hr"></div>') + '</div>',
                    'movie', off, index);

            // ---------------------------------------------------------- 文本

            case 'text_1':
            case 'text_2':
                return wrap('<div class="txt' + (extra.textAlign === 'left' ? ' left' : '') + '"' +
                    sizeStyle(extra) + '>' + colorize(title) + '</div>',
                    'text', off, index);

            // 三/四/五列文本在海阔里不是一个纯文字的 TextView，而是等宽的圆角格：
            // item_rect_radius.xml —— CardView 4dp 圆角、高 40dp、底 ripple_grey(gray_rice #f7f7f7)、
            // 文字 black_666 居中单行。选集、序号、排序这些「一格一个按钮」都是它，
            // 按纯文本画就成了一片没底的数字，和海阔对不上。
            case 'text_3':
            case 'text_4':
            case 'text_5':
                // 内容必须包一层 span：格子宽是固定的（span/60），里面的文字要靠 span 自己
                // 贴左并省略，见 .cell/.celltext。直接把文字塞进格子里，超长时会以格子中点
                // 为轴对称溢出，两头一起被裁——线路名「R蓝光4K (RRSP)」这种首字就没了。
                return wrap('<div class="cell' + (extra.textAlign === 'left' ? ' left' : '') + '"' +
                    sizeStyle(extra) + '><span class="celltext">' + colorize(title) + '</span></div>',
                    'cellitem', off, index);

            case 'text_center_1':
                return wrap('<div class="txt center"' + sizeStyle(extra) + '>' + colorize(title) + '</div>',
                    'text', off, index);

            case 'long_text':
                return wrap('<div class="txt long"' + sizeStyle(extra) + '>' + colorize(title) + '</div>',
                    'text', off, index);

            case 'rich_text':
                // 海阔里 rich_text 的点击不是「打开这一条」：extra.click 为真时只把页面滚动一屏
                // （ArticleListFragment 里就是 smoothScrollBy(一屏)），没有 extra.click 才走点击分派。
                // 简介被截断、下面是长正文时，这个属性就是「翻一屏继续看」。
                return wrap('<div class="rich"' + richStyle(extra) + '>' + richHtml(title) + '</div>',
                    'rich' + (extra && extra.click === true ? ' rich-click' : ''), off, index);

            // ---------------------------------------------------------- 图片

            case 'pic_3':
                return wrap(pic(img, 'poster round'), 'picitem', off, index);

            case 'pic_3_square':
                return wrap(pic(img, 'square round'), 'picitem', off, index);

            case 'pic_2':
                return wrap(pic(img, 'poster round'), 'picitem', off, index);

            case 'pic_2_card':
                return wrap(pic(img, 'vertical round'), 'picitem', off, index);

            case 'pic_1':
                return wrap(pic(img, 'wide round'), 'picitem', off, index);

            case 'pic_1_full':
                return wrap(pic(img, 'natural'), 'picitem', off, index);

            case 'pic_1_center':
                return wrap('<div style="display:flex;justify-content:center">' +
                    '<div style="max-width:100%;max-height:45vh">' + pic(img, 'natural') + '</div></div>',
                    'picitem', off, index);

            case 'pic_1_card':
                // item_pic_one_card_col：图 150dip + 标题 18sp 粗体 + 简介 3 行（简介里的 \n 要保留换行）
                return wrap('<div class="card one">' + pic(img, 'wide round') +
                    (title ? '<div class="name">' + colorize(title) + '</div>' : '') +
                    (desc ? '<div class="desc">' + colorize(desc) + '</div>' : '') + '</div>',
                    'picitem', off, index);

            // ---------------------------------------------------------- 图标格

            case 'icon_4':
            case 'icon_4_card':
            case 'icon_small_4':
            case 'icon_round_4':
            case 'icon_round_small_4':
            case 'icon_3_round_fill':
            case 'icon_3_fill':
            case 'icon_small_3':
            case 'icon_5':
            case 'icon_5_no_crop': {
                var small = t.indexOf('small') >= 0;
                var circle = t.indexOf('round') >= 0;
                return wrap('<div class="iconcell' + (small ? ' small' : '') + '">' +
                    pic(img, circle ? 'circle' : 'square round') +
                    '<div class="label">' + colorize(title) + '</div></div>',
                    'iconitem', off, index);
            }

            case 'icon_2':
            case 'icon_2_round':
                return wrap('<div class="iconrow">' + pic(img, t === 'icon_2_round' ? 'circle' : 'square round') +
                    '<div class="label">' + colorize(title) + '</div></div>',
                    'iconitem', off, index);

            // ---------------------------------------------------------- 杂项

            case 'line':
                return wrap('<div class="hr"></div>', 'lineitem', off);

            case 'line_blank':
                return wrap('<div class="hr blank"></div>', 'lineitem', off);

            // 分段块（blank_block）在海阔里就是「换行 + 一段留白」：它占满整行，
            // 栅格指针必须推进到行尾，否则下一段会接着上一行排，整排就错位。
            case 'blank_block':
                return wrap('<div class="gap"></div>', 'lineitem', offsets('blank_block'));

            case 'big_blank_block':
                return wrap('<div class="gap big"></div>', 'lineitem', offsets('big_blank_block'));

            case 'header':
            case 'footer':
                return wrap('<div class="txt center">' + colorize(title) + '</div>', 'text', off, index);

            case 'avatar':
                return wrap('<div class="avatar">' + pic(img, 'circle') +
                    '<div class="name">' + colorize(title) + '</div>' +
                    (desc ? '<div class="extra">' + colorize(desc) + '</div>' : '') + '</div>',
                    'avataritem', off, index);

            case 'text_icon':
                // item_text_icon.xml：整行上下 10dip，左标题 15sp 单行、左缩进 14dip，
                // 右侧图标 28dip、左右各 14dip。（规则里的 icon_right5 是海阔内置图，这里画成箭头）
                return wrap('<div class="texticon"><div class="label">' + colorize(title) + '</div>' +
                    (img && img.indexOf('hiker://') !== 0
                        ? '<div class="pic"><img src="' + esc(img) + '" alt=""></div>'
                        : '<div class="arrow"></div>') +
                    '</div>', 'texticonitem', off, index);

            // ---------------------------------------------------------- 网页块

            case 'x5_webview_single':
                return wrap(x5(item, url), 'x5item', off);

            // ---------------------------------------------------------- 输入

            case 'input':
                // 输入框整体不是一个可点条目：data-i 挂在 .inputbox 上，由里面的按钮/回车触发
                return wrap(inputBox(item, index, extra, title, tv), 'inputitem', off);

            case 'icon_1_search':
                return wrap('<div class="searchbar"><div class="lens"></div><div>' +
                    colorize(title || '搜索') + '</div></div>', 'searchitem', off, index);

            default:
                // 未知 col_type：按一行一列的文本兜底，绝不丢条目——丢了就是用户眼里的「内容没了」。
                return wrap('<div class="txt">' + colorize(title || desc) + '</div>', 'text', off, index);
        }
    }

    function sizeStyle(extra) {
        var size = parseFloat(extra && extra.textSize);
        return size > 0 ? ' style="font-size:' + size + 'px"' : '';
    }

    function richStyle(extra) {
        var style = [];
        var size = parseFloat(extra && extra.textSize);
        if (size > 0) style.push('font-size:' + size + 'px');
        var spacing = parseFloat(extra && extra.lineSpacing);
        if (spacing > 0) style.push('line-height:' + (16 + spacing) + 'px');
        return style.length ? ' style="' + style.join(';') + '"' : '';
    }

    /** #originalSize# 只是「按原尺寸、别横向拉满」的标记，剥掉标记、让 CSS 放宽约束即可。 */
    function richHtml(html) {
        var s = String(html || '')
            .replace(/(<img[^>]*src=["'])([^"']*?)#originalSize#(["'])/gi, '$1$2$3');
        // 简介这段是原样输出的（里面的 <a href=lazyRule>、<small>、<br> 都得留着），
        // 所以不能走 stripAttrs 那套白名单；但里面写死的字色要按主题翻——河豚的简介就是
        // <font color="grey">，展开时换成 black。没有颜色的简介直接原样返回，不多绕一趟 DOM。
        if (!/color=/i.test(s) && !/color\s*:/i.test(s)) return s;
        return tintRich(s);
    }

    /** 只改颜色、其它属性原样保留地翻一遍富文本里的字色。 */
    function tintRich(html) {
        var doc = new DOMParser().parseFromString('<div id="rt">' + html + '</div>', 'text/html');
        var box = doc ? doc.getElementById('rt') : null;
        if (!box) return html;
        tintNode(box);
        return box.innerHTML;
    }

    function tintNode(node) {
        var el = node.firstElementChild;
        while (el) {
            if (el.tagName === 'FONT') {
                var c = themeColor(safeColor(el.getAttribute('color')));
                if (c) el.setAttribute('color', c);
                else el.removeAttribute('color');
            } else if (el.style && el.style.color) {
                var sc = themeColor(safeColor(el.style.color));
                if (sc) el.style.color = sc;
                else el.style.removeProperty('color');
            }
            tintNode(el);
            el = el.nextElementSibling;
        }
    }

    function x5(item, url) {
        var desc = String((item && item.desc) || '');
        var height = '240px';
        // fill：这块网页要铺多高，交给 fitX5 按真实可视区算（见下）。
        // 关键点：这里不能只用 CSS 的 vh。vh 等于「布局视口」的高度，而 WebView 的布局视口和
        // 真正可见的那块区域并不总是同一个数（缩放过、或页面上还挂着别的栏，就会差一截）。
        // 只信 vh 的结果是：网页块按 100vh 铺，屏幕上却只占一大半，下面留一截空白
        // （藏书阁「全网热搜」就是这么露出来的：内容出来了，底部空着）。
        var fill = '';
        var minus = 0;
        var screenMinus = /screen\s*-\s*(\d+)/i.exec(desc);
        if (screenMinus) {
            fill = 'screen';
            minus = parseInt(screenMinus[1], 10) || 0;
            height = 'calc(100vh - ' + minus + 'px)';
        } else if (/screen/i.test(desc)) {
            fill = 'screen';
            height = '100vh';
        }
        // 「float&&100%」是网页块铺满窗口的意思（藏书阁的「全网热搜」就是这么写的）。
        // 以前掉进下面的 px 兜底，被读成 100px —— 一块只有一百像素高的网页，看着像没打开。
        // 这里的窗口就是视图本身（WebView 已经在顶栏下面），没有页内顶栏要扣，不减去 96。
        else if (/float/i.test(desc)) {
            fill = 'float';
            height = '100vh';
        } else if (/video/i.test(desc)) height = '56.25vw';
        else if (/auto/i.test(desc)) height = '70vh';
        else {
            var px = /(\d{2,4})/.exec(desc);
            if (px) height = px[1] + 'px';
        }
        if (!/^https?:/i.test(url)) {
            return '<div class="card"><div class="name">' + colorize((item && item.title) || '网页块') + '</div>' +
                '<div class="desc">该网页块没有可直接打开的地址</div></div>';
        }
        return '<iframe class="x5" src="' + esc(url) + '" data-fill="' + fill + '" data-minus="' + minus +
            '" style="height:' + height + '" ' +
            'referrerpolicy="no-referrer" sandbox="allow-scripts allow-same-origin allow-forms allow-popups"></iframe>';
    }

    /**
     * 网页块按「真实可视区」定高。
     *
     * <p>取 visualViewport 的高度（就是屏幕上真正看得见的那块，CSS 像素），取不到再退
     * innerHeight/clientHeight。写入的是绝对像素，所以缩放、可视区变化都不会再让它算错一截。
     */
    function fitX5(root) {
        var host = root || document;
        if (!host || !host.querySelectorAll) return;
        var box = host.querySelectorAll('iframe.x5[data-fill]');
        if (!box || !box.length) return;
        var vv = window.visualViewport;
        var viewH = (vv && vv.height) || window.innerHeight || document.documentElement.clientHeight || 0;
        if (!viewH) return;
        for (var i = 0; i < box.length; i++) {
            var el = box[i];
            var mode = el.getAttribute('data-fill') || '';
            if (!mode) continue;
            var minus = parseInt(el.getAttribute('data-minus') || '0', 10);
            if (isNaN(minus) || minus < 0) minus = 0;
            var h = Math.round(viewH - minus);
            if (h < 160) h = 160;
            el.style.height = h + 'px';
        }
    }

    function inputBox(item, index, extra, title, tv) {
        var type = extra.type || 'text';
        var value = esc(extra.defaultValue || '');
        var goText = extra.titleVisible === false ? '' : colorize(title || '确定');
        var go = goText ? '<div class="go focusable" tabindex="0" role="button">' + goText + '</div>' : '';
        // 电视上方向键不该掉进输入框：先 readonly，按确定才进入编辑（webhome 的成熟做法）。
        var lock = tv ? ' readonly' : '';
        if (type === 'textarea') {
            var rows = parseInt(extra.height, 10);
            var h = rows > 0 ? (rows * 36) + 'px' : '96px';
            return '<div class="inputbox multi" data-i="' + index + '">' +
                '<textarea data-role="input" style="height:' + h + '"' + lock +
                ' placeholder="' + esc(extra.hint || '') + '">' + value + '</textarea>' + go + '</div>';
        }
        var inputType = type === 'password' ? 'password' : (type === 'number' ? 'number' : 'text');
        return '<div class="inputbox" data-i="' + index + '">' +
            '<input data-role="input" type="' + inputType + '"' + lock + ' value="' + value + '"' +
            ' placeholder="' + esc(extra.hint || '') + '">' + go + '</div>';
    }

    // ------------------------------------------------------------------ 分组与整页

    /**
     * flex_button：一组成「按内容宽度自动换行」的按钮，不是「挤在一行 + 右侧更多」。
     *
     * <p>海阔本体的 item_button 是 FlowLayout：每个按钮各自 wrap_content，一行放不下就换行
     * （详情页的「第01集 … 第10集」就是几行彩色按钮）。以前这里把 flex_button 和
     * scroll_button 一起当 chip 行，横向 nowrap + 右边一个「›」，于是选集只剩一行三个、
     * 其余全收进弹层，跟本体差得最远的就是这块。
     *
     * <p>颜色照规则给的 extra.backgroundColor / textColor 上；没给就用默认 chip 底色。
     */
    function renderFlexButtons(items) {
        var off = offsets('flex_button');
        var html = items.map(function (item) {
            var extra = extraOf(item);
            var bg = safeColor(extra.backgroundColor || extra.bgColor);
            var fg = safeColor(extra.textColor || extra.fontColor);
            if (!fg && bg) fg = '#ffffff';
            var size = parseFloat(extra.textSize);
            var style = '';
            if (bg) style += 'background:' + bg + ';';
            if (fg) style += 'color:' + fg + ';';
            if (size > 0) style += 'font-size:' + size + 'px;';
            var blank = plainText(item.title) === '' && !imageOf(item);
            return '<div class="flexbtn focusable' + (blank ? ' blank' : '') + '"' +
                (style ? ' style="' + style + '"' : '') +
                ' tabindex="0" role="button" data-i="' + item.__i + '">' +
                (blank ? '' : colorize(item.title || '')) + '</div>';
        }).join('');
        return '<div class="item flexbtns" style="--span:' + off.span + ';--ol:' + off.left + 'px;--or:' + off.right + 'px">' +
            html + '</div>';
    }

    /**
     * 分类/筛选行（col_type {@code header}，hiker 的 initHeaders + item_button_group）。
     *
     * <p>本体这一行是「分类：剧集 电影 综艺」那种横向可滑的 chip 行，当前取值是选中的 tab。
     * 这里的线序照本体：一条 chip 一条条目，行宽整行（spanCount 12 / 60），左右不留白（leftRight=0）。
     * 选中态由宿主给（条目 extra 里的 selected），前端不自己猜。
     */
    function renderHeaders(items) {
        var html = items.map(function (item) {
            var extra = extraOf(item);
            var on = extra.selected === true || extra.selected === 'true';
            var blank = plainText(item.title) === '' && !imageOf(item);
            return '<div class="chip focusable' + (on ? ' on' : '') + (blank ? ' blank' : '') + '"' +
                ' tabindex="0" role="button" data-i="' + item.__i + '">' +
                (blank ? '' : colorize(item.title || '')) + '</div>';
        }).join('');
        var off = offsets('header');
        return '<div class="item chipswrap" style="--span:' + off.span +
            ';--ol:' + off.left + 'px;--or:' + off.right + 'px">' +
            '<div class="chips scroll">' + html + '</div>' +
            '<div class="chip-more focusable" tabindex="0" role="button" aria-label="更多"></div>' +
            '</div>';
    }

    function renderChips(items, kind) {
        // 选中态不自己造（不套自造的「选中底」）：但规则自己给的颜色必须照画 ——
        // 海阔的 UI.chip 选中项就是靠 extra.backgroundColor / textColor 上色的
        // （有的规则则在 title 里写 <font color>，colorize 照画）。只按 title 画的话，
        // 「线路/选集」这排 chip 在宿主里就没有任何选中态，跟本体对不上。
        var html = items.map(function (item) {
            var extra = extraOf(item);
            var size = parseFloat(extra.textSize);
            var bg = safeColor(extra.backgroundColor || extra.bgColor);
            var fg = safeColor(extra.textColor || extra.fontColor);
            if (!fg && bg) fg = '#ffffff';
            var style = '';
            if (size > 0) style += 'font-size:' + size + 'px;';
            if (bg) style += 'background:' + bg + ';';
            if (fg) style += 'color:' + fg + ';';
            style = style ? ' style="' + style + '"' : '';
            // title 就是 "<b></b>" 这类空占位 chip 不画：它没有可看的文字，只会变成一道空白长条。
            var blank = plainText(item.title) === '' && !imageOf(item);
            return '<div class="chip focusable' + (blank ? ' blank' : '') + '"' + style +
                ' tabindex="0" role="button" data-i="' + item.__i + '">' +
                (blank ? '' : colorize(item.title || '')) + '</div>';
        }).join('');
        // 一行放不下时右侧浮一个圆形箭头，点开是「请选择」（跟海阔本体一致）。
        var off = offsets(kind);
        return '<div class="item chipswrap" style="--span:' + off.span + ';--ol:' + off.left + 'px;--or:' + off.right + 'px">' +
            '<div class="chips' + (kind === 'scroll_button' ? ' scroll' : '') + '">' + html + '</div>' +
            '<div class="chip-more focusable" tabindex="0" role="button" aria-label="更多"></div>' +
            '</div>';
    }

    /** 一行 chip 里被裁掉的还有没有、要不要给展开按钮。 */
    function overflowOf(row) {
        if (!row) return false;
        return row.scrollWidth - row.clientWidth > 2;
    }

    /**
     * 横幅的轮播数据。
     *
     * <p>规则里的横幅是 {@code $require("hiker://page/BannerCarousel6")} → {@code NativeCarousel50.row()}：
     * 它产出的条目 col_type 是 {@code text_center_1}（本体枚举里有的普通类型），图片一张都不在条目本身，
     * 全在 {@code extra.nativeCarousel} 里（{@code items:[{id,title,pic,blurb,url}], style, height,
     * cornerRadius, inset, autoplay}）。所以判横幅只能认这个字段，不能靠 col_type 或「没图没字」去猜。
     */
    function carouselOf(item) {
        var extra = extraOf(item);
        var c = extra && extra.nativeCarousel;
        if (!c || !c.items || !c.items.length) return null;
        return c;
    }

    /**
     * 是不是横幅行：带 nativeCarousel 的条目、未知 col_type 里长得像轮播的、以及确实叫 carousel 的类型。
     */
    function isBannerRow(item) {
        if (carouselOf(item)) return true;
        var type = typeOf(item);
        if (type.indexOf('carousel') >= 0) return true;
        return !COLTYPE[type] && !!imageOf(item) && !titleOf(item) && !(item && item.desc);
    }

    /**
     * 横幅行：整宽圆角海报，多张时横向滑动。
     *
     * <p>本体这里挂的是一个原生 ViewPager（style overlay、height 146、cornerRadius 12、inset 10），
     * 网页里没有原生控件，按它给的 spec 画成同尺寸的海报：左右各留 inset、圆角 12、高度取 spec 的
     * height。点击照 spec 每张自带的 url 走（本体点横幅就是打开那一张的链接）。
     */
    function renderBanner(items) {
        var first = items[0];
        var spec = carouselOf(first);
        var slides = [];
        if (spec) {
            items.forEach(function (item) {
                var c = carouselOf(item);
                if (!c) return;
                c.items.forEach(function (s) {
                    if (!s) return;
                    slides.push({ pic: s.pic || s.img || '', url: s.url || '', title: s.title || '' });
                });
            });
        } else {
            items.forEach(function (item) {
                slides.push({ pic: imageOf(item), url: '', title: '' });
            });
        }
        var height = spec && (spec.fixedHeight || spec.height) || 0;
        var radius = spec && spec.cornerRadius || 12;
        var inset = spec && typeof spec.inset === 'number' ? spec.inset : 10;
        var html = slides.map(function (s) {
            // hiker://empty 是规则里「点了什么都不做」的占位，别拿它当跳转地址。
            var url = s.url && s.url.indexOf('hiker://empty') !== 0 ? s.url : '';
            return '<div class="banner-card focusable" tabindex="0" role="button" data-i="' + first.__i + '"' +
                (url ? ' data-url="' + esc(url) + '"' : '') + '>' +
                (s.pic ? '<img src="' + esc(s.pic) + '" alt="" loading="lazy">' : '') + '</div>';
        }).join('');
        // 横幅独占整行；左右留白用 spec 的 inset（本体 overlay 就是 10），不跟网格对齐。
        var off = offsets('pic_1_full');
        return '<div class="item bannerwrap" style="--span:' + off.span +
            ';--ol:' + inset + 'px;--or:' + inset + 'px' +
            ';--bh:' + (height ? height + 'px' : 'auto') + ';--br:' + radius + 'px">' +
            '<div class="banners">' + html + '</div></div>';
    }

    /**
     * 整页渲染：按海阔的流式规则打包成块。
     * @param items  条目数组（每条的 __i 是它在规则结果里的下标，点击要用）
     * @param tv     电视模式
     * @returns {string} HTML
     */
    /**
     * 规则里那个「收藏」按钮：渲染时丢掉。
     *
     * <p>海阔的脚本没有收藏 API（{@code hiker://bookmark} 只是拿收藏当数据源），这类按钮在脚本里
     * 只能自己 toast("已收藏")，数据一条也不会写进去——留着它只会让人以为已经收好了。
     * 收藏改由顶栏那枚宿主按钮负责（照样落进宿主的本地收藏）。
     *
     * <p>判据只能是文案：条目字段上没有任何东西能说明「这个按钮按了是假动作」。
     * 所以只在按钮类条目（chip / 文本）上、且文字归一化后正好是「收藏 / 加入收藏 / 取消收藏」时才丢，
     * 片名、简介里出现「收藏」两个字不会误伤。
     */
    // 「♡ 收藏 / 加入收藏 / ♥ 已收藏」都是规则自己推的按钮，宿主不渲染（App 详情页有收藏）。
    // 少了「已」这一支，收藏过之后再进详情，按钮又冒出来。
    var DEAD_FAV = /^(加入|取消|已)?收藏$/;

    function isDeadFavorite(item) {
        if (!item) return false;
        var t = typeOf(item);
        if (t !== 'flex_button' && t !== 'scroll_button' && t.indexOf('text_') !== 0) return false;
        var text = String(item.title == null ? '' : item.title)
            .replace(/<[^>]*>/g, '')
            .replace(/[\s♥♡❤️\uFE0F]/g, '');
        return DEAD_FAV.test(text);
    }

    function render(items, tv) {
        var out = [];
        // 每轮整页重排都从第 0 格开始：spanIndex 决定左右偏移，不重置会越滚越偏。
        flowUsed = 0;
        for (var i = 0; i < items.length; i++) {
            var item = items[i];
            // 下标以宿主给的 index 为准：翻页时 append 回来的条目在原页里的位置不是这里的 i，
            // 用 i 去点会点到别的条目上。
            if (item.__i === undefined) item.__i = typeof item.index === 'number' ? item.index : i;
            var type = typeOf(item);
            if (isDeadFavorite(item)) continue;

            if (type === 'flex_button') {
                var btns = [];
                while (i < items.length && typeOf(items[i]) === 'flex_button') {
                    if (items[i].__i === undefined) items[i].__i = typeof items[i].index === 'number' ? items[i].index : i;
                    if (!isDeadFavorite(items[i])) btns.push(items[i]);
                    i++;
                }
                i--;
                if (btns.length) out.push(renderFlexButtons(btns));
                continue;
            }

            // 横幅（BannerCarousel6 / NativeCarousel50 这类 require 回来的轮播插件）：本体是一个原生
            // 轮播控件（style overlay、height 146、圆角 12、左右 inset 10），这里按「整宽圆角海报」画，
            // 多张时横向滑动。以前这类行没人认，落在文本兜底里就是一条空白，页面上横幅直接消失。
            if (isBannerRow(item)) {
                var slides = [];
                while (i < items.length && isBannerRow(items[i])) {
                    if (items[i].__i === undefined) items[i].__i = typeof items[i].index === 'number' ? items[i].index : i;
                    slides.push(items[i]);
                    i++;
                }
                i--;
                if (slides.length) out.push(renderBanner(slides));
                continue;
            }

            if (type === 'header') {
                var heads = [];
                while (i < items.length && typeOf(items[i]) === 'header') {
                    if (items[i].__i === undefined) items[i].__i = typeof items[i].index === 'number' ? items[i].index : i;
                    heads.push(items[i]);
                    i++;
                }
                i--;
                if (heads.length) out.push(renderHeaders(heads));
                continue;
            }

            if (type === 'scroll_button') {
                var chips = [];
                while (i < items.length && typeOf(items[i]) === type) {
                    if (items[i].__i === undefined) items[i].__i = typeof items[i].index === 'number' ? items[i].index : i;
                    if (!isDeadFavorite(items[i])) chips.push(items[i]);
                    i++;
                }
                i--;
                // 整行都是被丢掉的那种按钮时，这一行不留空壳。
                if (chips.length) out.push(renderChips(chips, type));
                continue;
            }

            out.push(renderOne(item, item.__i, tv));
        }
        return out.join('');
    }

    global.HikerRender = {
        render: render,
        fitX5: fitX5,
        typeOf: typeOf,
        esc: esc,
        colorize: colorize,
        decodeEntities: decodeEntities,
        spanText: spanText,
        overflowOf: overflowOf,
        extraOf: extraOf
    };
})(window);
