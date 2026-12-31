/*
 * 遥控焦点导航。
 *
 * 页面本身是普通 HTML，电视上没有鼠标也没有 Tab 键，全靠方向键：这里在 document 上劫持
 * keydown，按几何位置找「那个方向上下一个可聚焦元素」，找不到才让浏览器自己滚一屏。
 *
 * 做法：先把可聚焦元素按视觉位置归成行（top 相近即同行），行内按 left 排序，
 * 方向键只在行内左右移动、在相邻行之间上下移动。不再用「主轴距离 + 交叉轴偏移」的几何打分——
 * 海阔的页面是横幅、chip 行、三列海报、四列图标混排的，行首根本不对齐，
 * 任何按矩形距离算出来的「最近项」都会斜着跳（按左跑到左上、按右跑到右下、隔一个跳）。
 */
(function (global) {
    'use strict';

    var KEY_ALIAS = {
        37: 'Left', 38: 'Up', 39: 'Right', 40: 'Down',
        13: 'Enter', 23: 'Enter', 66: 'Enter',
        4: 'Escape', 27: 'Escape', 10009: 'Escape', 461: 'Escape',
        8: 'Backspace'
    };

    var KEY_TEXT = {
        ArrowLeft: 'Left', ArrowUp: 'Up', ArrowRight: 'Right', ArrowDown: 'Down',
        Enter: 'Enter', ' ': 'Enter', Escape: 'Escape', Esc: 'Escape',
        GoBack: 'Escape', BrowserBack: 'Escape', Backspace: 'Backspace'
    };

    var api = {
        onReachEnd: null,
        onBack: null,
        /**
         * 接管所有按键：图集/正文这类全屏浮层打开时，方向键是「翻图 / 翻页」而不是移焦点，
         * 浮层自己设这里，关掉时置回 null。
         */
        trap: null
    };

    var lastKey = '';
    var lastAt = 0;

    function normalize(event) {
        var byCode = KEY_ALIAS[event.keyCode];
        if (byCode) return byCode;
        var byKey = KEY_TEXT[event.key];
        return byKey || '';
    }

    function isTv() {
        return document.documentElement.classList.contains('tv-mode');
    }

    function isShown(el) {
        if (!el || el.disabled) return false;
        if (el.tabIndex < 0) return false;
        if (el.getAttribute('aria-hidden') === 'true') return false;
        // 「请选择」这类浮层打开时，背后的条目不该还能被遥控选中。
        var cover = document.getElementById('picker');
        if (cover && !cover.classList.contains('hidden') && !cover.contains(el)) return false;
        // 富文本块里带可点链接时（简介的「展开」「收起」、正文里的跳转），焦点要落在链接上，
        // 不能停在整块上：整块按 OK 走的是 extra.click 的「翻一屏」，简介永远展不开。
        if (el.classList && el.classList.contains('rich')
                && el.querySelector && el.querySelector('a[href]')) return false;
        var style = window.getComputedStyle(el);
        if (!style || style.visibility === 'hidden' || style.display === 'none') return false;
        if (style.pointerEvents === 'none' && el.tagName !== 'INPUT' && el.tagName !== 'TEXTAREA') return false;
        var rect = el.getBoundingClientRect();
        if (rect.width <= 1 || rect.height <= 1) return false;
        // chip 行是横向滚动容器，被裁在可视区外的项在电视上看不见，就不该占着一格焦点：
        // 留在集合里会让行内顺序错乱（它们的 left 比右侧箭头还大），
        // 而且焦点会跑到墙外，用户以为卡住了。这些项改由右侧箭头打开弹层访问。
        var clips = el.closest ? el.closest('.chips') : null;
        if (clips) {
            var box = clips.getBoundingClientRect();
            if (rect.left < box.left - 1 || rect.right > box.right + 1) return false;
        }
        return true;
    }

    function focusables() {
        // 富文本里的链接同样要能被遥控选中：简介的「展开」在规则里就是 <a href>，
        // 它不带你自己的 .focusable 类，不单独收进来就永远拿不到焦点。
        //
        // tv-generic：这份脚本也被注入到普通网页（内置 WebView 打开的海阔网页块）。那些页面
        // 没有 .focusable / .chips 这些结构，只认 button/input 等于没有焦点可用，
        // 所以带这个标记时把普通 <a href> 一起收进来；海阔视图的页面不带标记，行为一字不变。
        var generic = document.documentElement.classList.contains('tv-generic');
        var nodes = document.querySelectorAll(generic
            ? '.focusable, button, input, textarea, select, a[href], [tabindex]'
            : '.focusable, button, input, textarea, .rich a[href]');
        var out = [];
        for (var i = 0; i < nodes.length; i++) if (isShown(nodes[i])) out.push(nodes[i]);
        return out;
    }

    function current() {
        var active = document.activeElement;
        if (active && active !== document.body && isShown(active)) return active;
        return null;
    }

    function isEditable(el) {
        if (!el) return false;
        if (el.tagName === 'TEXTAREA') return !el.readOnly;
        return el.tagName === 'INPUT' && !el.readOnly;
    }

    /**
     * 把当前可聚焦元素按视觉位置分成行与列。
     *
     * <p>以前用的是纯几何打分（主轴距离 + 交叉轴偏移取最小），在混排页面里必然出错：
     * 海阔的页面是 banner 整宽、chip 一行、海报三列、分类图标四列混着排的，行首位置全不对齐，
     * 「主轴为负也放行」再叠加交叉轴权重偏高，按左会跳到左上、按右跳到右下，隔一个跳也是这么来的。
     * 现在先把元素归成行（top 相近即同行），行内按 left 排序，方向键只在行内左右、行间上下。
     */
    function layout() {
        var list = focusables();
        var rows = [];
        for (var i = 0; i < list.length; i++) {
            var el = list[i];
            var rect = el.getBoundingClientRect();
            var row = null;
            for (var r = 0; r < rows.length; r++) {
                var tolerance = Math.max(8, Math.min(rect.height, rows[r].height) * 0.5);
                if (Math.abs(rows[r].top - rect.top) <= tolerance) {
                    row = rows[r];
                    break;
                }
            }
            if (!row) {
                row = {top: rect.top, height: rect.height, items: []};
                rows.push(row);
            }
            row.items.push({el: el, left: rect.left, right: rect.right});
        }
        rows.sort(function (a, b) {
            return a.top - b.top;
        });
        for (var k = 0; k < rows.length; k++) {
            rows[k].items.sort(function (a, b) {
                return a.left - b.left;
            });
            for (var m = 0; m < rows[k].items.length; m++) {
                rows[k].items[m].el.__row = k;
                rows[k].items[m].el.__col = m;
            }
        }
        return rows;
    }

    function reveal(el) {
        var rect = el.getBoundingClientRect();
        var marginTop = 64;
        var marginBottom = 64;
        var viewH = window.innerHeight;
        var viewW = window.innerWidth;
        var needY = rect.top < marginTop || rect.bottom > viewH - marginBottom;
        // 电视上 chip 行不自动横移：行内走到最后一个可见项，下一格就该是右侧箭头。
        // 一自动滚，箭头永远等不到焦点，等于白放一个按钮。纵向仍然要滚（行可能在屏外）。
        if (isTv() && el.closest && el.closest('.chips')) {
            if (!needY) return;
            try {
                window.scrollBy(0, rect.top < marginTop ? rect.top - marginTop
                    : rect.bottom - (viewH - marginBottom));
            } catch (e) {
            }
            return;
        }
        var needX = rect.left < 8 || rect.right > viewW - 8;
        if (!needY && !needX) return;
        try {
            el.scrollIntoView({block: 'nearest', inline: 'nearest'});
        } catch (e) {
            el.scrollIntoView(false);
        }
    }

    function focusTo(el) {
        if (!el) return false;
        try {
            el.focus({preventScroll: true});
        } catch (e) {
            el.focus();
        }
        reveal(el);
        if (typeof api.onReachEnd === 'function' && nearEnd(el)) api.onReachEnd();
        return true;
    }

    /** 焦点落到最后一屏时就提前拉下一页，电视上没有「滚到底」这个动作。 */
    function nearEnd(el) {
        var list = focusables();
        if (!list.length) return false;
        var index = list.indexOf(el);
        return index >= list.length - 3;
    }

    function activate(el) {
        if (!el) return;
        if (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA') {
            if (isTv()) {
                el.readOnly = false;
                el.focus();
            }
            return;
        }
        el.click();
    }

    function scrollStep(dir) {
        // 这个方向上没有可聚焦元素：交还给页面滚动一屏，避免「按了没反应」。
        var step = Math.max(120, window.innerHeight * 0.6);
        if (dir === 'Up') window.scrollBy(0, -step);
        else if (dir === 'Down') window.scrollBy(0, step);
        else if (dir === 'Left') window.scrollBy(-step, 0);
        else window.scrollBy(step, 0);
    }

    function move(dir) {
        var from = current();
        var rows = layout();
        if (!from) {
            if (rows.length && rows[0].items.length) focusTo(rows[0].items[0].el);
            return;
        }
        var r = -1;
        var c = -1;
        for (var i = 0; i < rows.length; i++) {
            for (var j = 0; j < rows[i].items.length; j++) {
                if (rows[i].items[j].el === from) {
                    r = i;
                    c = j;
                }
            }
        }
        if (r < 0) {
            // from 已经不在可聚焦集合里（上一次重绘把它换掉了）：落到第一条，别把焦点留在虚空里。
            if (rows.length && rows[0].items.length) focusTo(rows[0].items[0].el);
            return;
        }
        if (dir === 'Left' || dir === 'Right') {
            var step = dir === 'Right' ? 1 : -1;
            var same = rows[r].items[c + step];
            if (same) {
                focusTo(same.el);
                return;
            }
            // 行首/行尾再往外：换到相邻行的另一端，跟海阔的横向列表手感一致。
            var wrap = rows[r + step];
            if (wrap && wrap.items.length) {
                focusTo(wrap.items[step > 0 ? 0 : wrap.items.length - 1].el);
                return;
            }
            scrollStep(dir);
            return;
        }
        var target = rows[r + (dir === 'Down' ? 1 : -1)];
        if (target && target.items.length) {
            // 上下只在相邻行里挑「水平位置最接近」的那个，绝不再跨行算斜向距离。
            var anchor = from.getBoundingClientRect().left;
            var best = target.items[0];
            var bestDelta = Math.abs(best.left - anchor);
            for (var k = 1; k < target.items.length; k++) {
                var delta = Math.abs(target.items[k].left - anchor);
                if (delta < bestDelta) {
                    bestDelta = delta;
                    best = target.items[k];
                }
            }
            focusTo(best.el);
            return;
        }
        scrollStep(dir);
    }

    function onKeyDown(event) {
        var key = normalize(event);
        if (!key) return;

        if (typeof api.trap === 'function') {
            api.trap(key, event);
            return;
        }

        var active = document.activeElement;
        var editing = isEditable(active);

        // 正在输入：只接返回键（退出编辑），其余键交给输入框
        if (editing) {
            if (key === 'Escape' || key === 'Backspace') {
                event.preventDefault();
                if (active.tagName === 'INPUT') active.readOnly = true;
                active.blur();
            }
            return;
        }

        if (key === 'Left' || key === 'Right' || key === 'Up' || key === 'Down') {
            event.preventDefault();
            if (isTv()) {
                // 遥控连按会一次跳好几个，压一下频率
                var now = Date.now();
                var gap = key === lastKey ? 56 : 38;
                if (now - lastAt < gap) return;
                lastAt = now;
                lastKey = key;
            }
            move(key);
            return;
        }

        if (key === 'Enter') {
            event.preventDefault();
            activate(current());
            return;
        }

        if (key === 'Escape' || key === 'Backspace') {
            event.preventDefault();
            if (typeof api.onBack === 'function') api.onBack();
        }
    }

    api.install = function () {
        document.addEventListener('keydown', onKeyDown, true);
    };

    /** 电视上进入页面先落在内容第一条，不要先停在顶栏的返回/刷新上。 */
    api.focusFirst = function () {
        var list = focusables();
        if (!list.length) return;
        var content = list.filter(function (el) {
            return el.closest && el.closest('#page');
        });
        focusTo(content.length ? content[0] : list[0]);
    };

    /** 按条目下标注入焦点：整页重绘后 DOM 全换了，得把焦点放回用户刚才那一条。 */
    api.focusByIndex = function (index) {
        // 分类/筛选行的下标是负数（宿主给的分区编号），照样能按下标找回：
        // 电视端点了第几个分类，重绘后就该停在第几个上。
        if (index === undefined || index === null) return false;
        var nodes = document.querySelectorAll('[data-i="' + index + '"]');
        for (var i = 0; i < nodes.length; i++) {
            if (isShown(nodes[i])) return focusTo(nodes[i]);
            // 富文本块自己不再占焦点（里面有链接），焦点要还给块里的那个链接。
            var link = nodes[i].querySelector ? nodes[i].querySelector('a[href]') : null;
            if (link && isShown(link)) return focusTo(link);
        }
        return false;
    };

    api.focusables = focusables;
    api.current = current;
    api.reveal = reveal;
    api.focusTo = focusTo;

    global.HikerFocus = api;
})(window);
