/*
 * 海阔视图的页面控制器。
 *
 * 职责边界：本文件只负责「把宿主给的一页数据摆上来、把点击交回去」，
 * 不解析规则、不拼地址、不判断这条该不该显示——那些都在 Java 侧的 HikerPageSession。
 *
 * 与宿主的协议（hikerHost 是 Java 注入的 JavascriptInterface）：
 *   hikerHost.invoke(requestId, method, payload)   异步调用，跑完回调 HikerView.onResult(id)
 *   hikerHost.take(requestId)                      同步取一段 Base64 结果，取完返回 "#end"
 *   hikerHost.action(name, arg)                    页面主动告知宿主（toast / external / exit）
 */
(function (global) {
    'use strict';

    var HOST = global.hikerHost;
    var pending = new Map();
    var seq = 0;
    // focusIndex 记「用户点的是第几条」：整页重绘后 DOM 全换，靠它把焦点放回原处（电视端必须）。
    var state = {title: '', kind: 'list', canBack: false, canPage: false, tv: false, busy: false, focusIndex: null, theme: 'dark',
        // 已渲染的条目和当前横竖屏：横竖屏一换，列数（landSpanCount）就变，整页得按新跨度重排。
        items: [], land: isLand()};

    function isLand() {
        return window.innerWidth > window.innerHeight;
    }

    var page = document.getElementById('page');
    var sentinel = document.getElementById('sentinel');
    var loadingEl = document.getElementById('loading');
    var toastEl = document.getElementById('toast');
    var pickerEl = document.getElementById('picker');
    var pickerGrid = document.getElementById('picker-grid');
    var pickerIndex = [];
    var toastTimer = 0;
    // 长按菜单（本体 onLongClick）：条目、标题、动作都由宿主给，页面只负责画与分发。
    var menuEl = document.getElementById('menu');
    var menuList = document.getElementById('menu-list');
    var menuTitleEl = document.getElementById('menu-title');
    var menuData = null;
    var menuAt = -1;
    // 长按之后手指抬起来还会派生一次 click，不能让它顺手把条目点开。
    var menuSuppressAt = 0;

    // ------------------------------------------------------------------ 与宿主通信

    function call(method, payload) {
        return new Promise(function (resolve, reject) {
            if (!HOST) {
                reject(new Error('宿主未就绪'));
                return;
            }
            var id = 'r' + (++seq);
            pending.set(id, resolve);
            try {
                HOST.invoke(id, method, payload ? JSON.stringify(payload) : '');
            } catch (e) {
                pending.delete(id);
                reject(e);
            }
        });
    }

    function pull(id) {
        var b64 = '';
        for (var guard = 0; guard < 100000; guard++) {
            var chunk = HOST.take(id);
            if (!chunk || chunk === '#end') break;
            b64 += chunk;
        }
        if (!b64) return null;
        var binary = atob(b64);
        var bytes = new Uint8Array(binary.length);
        for (var i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
        return JSON.parse(new TextDecoder('utf-8').decode(bytes));
    }

    // ------------------------------------------------------------------ 交互反馈

    function toast(text) {
        if (!text) return;
        toastEl.textContent = text;
        toastEl.classList.add('show');
        clearTimeout(toastTimer);
        toastTimer = setTimeout(function () {
            toastEl.classList.remove('show');
        }, 2200);
    }

    /** 忙不忙只看页面自己的居中转圈：不往宿主传状态，免得再加一层桥接。 */
    function setBusy(busy) {
        state.busy = busy;
        if (loadingEl) loadingEl.classList.toggle('hidden', !busy);
    }

    /** chip 行放不下时才露右侧展开按钮（和本体一致：裁切 + 圆形箭头）。 */
    function measureChips() {
        var wraps = page.querySelectorAll('.chipswrap');
        for (var i = 0; i < wraps.length; i++) {
            var row = wraps[i].querySelector('.chips');
            var over = global.HikerRender.overflowOf(row);
            wraps[i].classList.toggle('overflow', over);
        }
    }

    /**
     * 规则原生组件（ExpandableIntro）的按钮显隐。
     *
     * 本体是量完正文再决定：内容没被截断就不显示「展开全文」（见 ExpandableIntro.create 里
     * updateMore + canExpand）。照抄这个行为，否则短简介下面会多一个点了也没变化的按钮。
     * 量不出来（scrollHeight 与 clientHeight 相等）时保留按钮，宁可多显示一个也不要把展开入口藏掉。
     */
    function measureNativeIntro() {
        var intros = page.querySelectorAll('.nv-intro');
        for (var i = 0; i < intros.length; i++) {
            var intro = intros[i];
            var body = intro.querySelector('.nv-intro-text');
            var more = intro.querySelector('.nv-more');
            if (!body || !more) continue;
            if (intro.classList.contains('expanded')) {
                more.classList.remove('hidden');
                continue;
            }
            more.classList.toggle('hidden', body.scrollHeight - body.clientHeight <= 2);
        }
    }

    function closePicker() {
        pickerEl.classList.add('hidden');
        pickerGrid.innerHTML = '';
        pickerIndex = [];
    }

    /** 展开一行 chip：把这一行的项原样铺成网格，点哪项就等于点哪个 chip。 */
    function openPicker(wrap) {
        if (!wrap) return;
        var chips = wrap.querySelectorAll('.chip');
        if (!chips.length) return;
        var html = '';
        pickerIndex = [];
        for (var i = 0; i < chips.length; i++) {
            pickerIndex.push(chips[i].getAttribute('data-i'));
            html += '<div class="pick focusable" tabindex="0" role="button" data-p="' + i + '">' +
                chips[i].innerHTML + '</div>';
        }
        pickerGrid.innerHTML = html;
        pickerEl.classList.remove('hidden');
        var first = pickerGrid.querySelector('.pick');
        if (first && state.tv) {
            try { first.focus({preventScroll: true}); } catch (e) { }
        }
    }

    function pick(value) {
        var index = parseInt(value, 10);
        var target = pickerIndex[index];
        closePicker();
        if (target === undefined || target === null || target === '') return;
        click(parseInt(target, 10), '');
    }

    // ------------------------------------------------------------------ 长按菜单

    function closeMenu() {
        if (!menuEl) return;
        menuEl.classList.add('hidden');
        menuList.innerHTML = '';
        menuTitleEl.textContent = '';
        menuData = null;
        menuAt = -1;
    }

    function openMenu(result) {
        if (!result) return;
        if (result.error) {
            toast(result.error);
            return;
        }
        menuData = result;
        menuAt = typeof result.index === 'number' ? result.index : -1;
        menuTitleEl.textContent = result.title || '';
        var list = result.items || [];
        var html = '';
        for (var i = 0; i < list.length; i++) {
            html += '<div class="menu-item focusable" tabindex="0" role="button" data-m="' + i + '">' +
                global.HikerRender.esc(list[i].label || '') + '</div>';
        }
        menuList.innerHTML = html;
        menuEl.classList.remove('hidden');
        menuSuppressAt = Date.now();
        var first = menuList.querySelector('.menu-item');
        if (first) {
            try {
                first.focus({preventScroll: true});
            } catch (e) {
            }
        }
    }

    /** 长按一条条目：问宿主这条能做什么。宿主只读不跳，动作仍在这边选完再交回去。 */
    function menu(index) {
        if (state.busy) return;
        if (isNaN(index)) return;
        call('menu', {index: index}).then(function (result) {
            openMenu(result);
        }).catch(function (e) {
            toast('菜单打开失败：' + e.message);
        });
    }

    /** 复制到剪贴板：Android WebView 与浏览器都还认 execCommand，比宿主再开一层接口稳。 */
    function copyText(text) {
        if (!text) return false;
        try {
            var field = document.createElement('textarea');
            field.value = text;
            field.setAttribute('readonly', '');
            field.style.position = 'fixed';
            field.style.top = '-1000px';
            field.style.opacity = '0';
            document.body.appendChild(field);
            field.select();
            if (field.setSelectionRange) field.setSelectionRange(0, text.length);
            var ok = document.execCommand('copy');
            document.body.removeChild(field);
            return ok;
        } catch (e) {
            return false;
        }
    }

    /** 本体菜单项 → 宿主能力。「下载资源」「批量下载」「批量投屏」宿主没有对应能力，宿主那边就不给这几项。 */
    function performMenu(id) {
        var data = menuData;
        var at = menuAt;
        closeMenu();
        if (!data) return;
        if (id === 'open') {
            click(at, '');
        } else if (id === 'home') {
            open();
        } else if (id === 'external') {
            if (data.url && HOST) HOST.action('external', data.url);
        } else if (id === 'copy') {
            toast(copyText(data.url) ? '已复制链接' : '复制失败');
        } else if (id === 'copy_text') {
            toast(copyText(data.text) ? '已复制内容' : '复制失败');
        } else if (id === 'debug') {
            // 调试数据要能整段看、整段复制，所以走正文浮层而不是 toast。
            openReader({name: '调试数据', text: '<pre class="debug">' +
                global.HikerRender.esc(data.debug || (data.type + '\n' + data.url)) + '</pre>'});
        }
    }

    /** 站点名只给宿主顶栏用（document.title 供网页端），页面里不再自己画一条标题。 */
    function setTitle(text) {
        if (text === undefined || text === null) return;
        state.title = text;
        document.title = state.title || '海阔视图';
    }

    // ------------------------------------------------------------------ 渲染

    function renderState(result, append) {
        if (!result) return;
        if (result.error) {
            toast(result.error);
            return;
        }
        if (result.toast) {
            toast(result.toast);
            // 只弹提示的响应就到此为止；带上条目的是「提示 + 重绘本页」
            // （规则写成 putVar(...)；；refreshPage(false)；；return 'toast://已展开 …'），
            // 提示要弹，这一页也要照常渲染，否则界面停在旧内容上。
            if (!result.items) return;
        }
        if (result.external) {
            HOST && HOST.action('external', result.external);
            return;
        }
        if (result.playing || result.noop) return;
        if (result.back) {
            HOST && HOST.action('exit');
            return;
        }
        if (result.pics) {
            openGallery(result);
            return;
        }
        if (result.text) {
            openReader(result);
            return;
        }
        if (result.title !== undefined) setTitle(result.title);
        if (result.canBack !== undefined) state.canBack = !!result.canBack;
        if (result.canPage !== undefined) state.canPage = !!result.canPage;
        if (result.kind) state.kind = result.kind;

        var list = append ? (result.append || []) : (result.items || []);
        // 这一页一条新内容都没有：说明服务端已经到底（或规则每次都回同一批），
        // 立刻关掉翻页，否则「一屏没铺满就续下一页」会连着对同一个地址发请求。
        if (append && !list.length) state.canPage = false;
        // 留一份已渲染数据：转屏时要按另一套 spans 重排，不能只改 CSS。
        if (!append) state.items = [];
        for (var k = 0; k < list.length; k++) state.items.push(list[k]);
        if (!append) page.innerHTML = '';
        if (list.length) {
            page.insertAdjacentHTML('beforeend', global.HikerRender.render(list, state.tv));
            // 网页块（x5）铺多高只能按真实可视区算，插入后立刻定一次高，别让 100vh 算小一截。
            global.HikerRender.fitX5(page);
            // 取证：详情页每种 col_type 各占几列决定了「一行放几个」。排版对不上时，
            // 光看截图分不清是第一行少了一条、还是类型本来就是混的，这里把真实序列落一条日志。
            // 带上每条的前几个字：顶部海报/简介整块没出来时，要靠它分清「条目没下发」还是「画不出来」。
            if (global.hikerLog && state.kind === 'detail') {
                var seq = [];
                for (var d = 0; d < state.items.length && d < 40; d++) {
                    var it = state.items[d] || {};
                    var head = String(it.title == null ? '' : it.title).replace(/<[^>]*>/g, '').replace(/\s+/g, ' ').slice(0, 10);
                    seq.push(global.HikerRender.typeOf(it) + (head ? '「' + head + '」' : ''));
                }
                global.hikerLog('hiker detail items=' + state.items.length + ' types=' + seq.join(','));
                // 规则原生组件（extra.nativeView）：日志里要能看组件到底下发了没有、
                // 拿到的是什么 kind、标题是什么，否则「顶部空白」分不清是没下发还是画不出来。
                var nv = [];
                for (var n = 0; n < state.items.length && n < 40; n++) {
                    var itn = state.items[n] || {};
                    var exn = itn.extra;
                    if (typeof exn === 'string' && exn) {
                        try { exn = JSON.parse(exn); } catch (e2) { exn = null; }
                    }
                    if (!exn || typeof exn !== 'object' || !exn.nativeView || typeof exn.nativeView !== 'object') continue;
                    var nvt = exn.nativeView.item && exn.nativeView.item.title ? String(exn.nativeView.item.title).slice(0, 12) : '';
                    nv.push(String(exn.nativeView.kind || '?') + (nvt ? '「' + nvt + '」' : ''));
                }
                global.hikerLog('hiker detail native=' + (nv.length ? nv.join(',') : 'none'));
            }
        }
        if (!append) {
            window.scrollTo(0, 0);
            if (state.tv) {
                // 整页重绘把 DOM 换掉了，焦点也随之丢失：先按原下标放回同一条
                // （分类切换后用户还要接着往下走），找不到再落到第一条。
                var restored = global.HikerFocus.focusByIndex(state.focusIndex);
                if (!restored) global.HikerFocus.focusFirst();
            }
            if (!list.length) page.innerHTML = '<div class="loading">这一页没有内容</div>';
        }
        measureChips();
        measureNativeIntro();
        fillIfShort();
    }

    /** 一屏没铺满就直接续下一页：否则用户要先把内容滑到底才知道还有东西。 */
    function fillIfShort() {
        if (!state.canPage || state.busy) return;
        setTimeout(function () {
            if (!state.canPage || state.busy) return;
            if (document.body.scrollHeight <= window.innerHeight + 240) more();
        }, 80);
    }

    // ------------------------------------------------------------------ 动作

    function open() {
        setBusy(true, '正在加载页面…');
        call('open').then(function (result) {
            setBusy(false);
            renderState(result, false);
        }).catch(function (e) {
            setBusy(false);
            toast('页面加载失败：' + e.message);
        });
    }

    function more() {
        if (!state.canPage || state.busy) return;
        setBusy(true, '正在加载下一页…');
        call('more').then(function (result) {
            setBusy(false);
            // 宿主说这次没取到（网络/脚本错误），不是「到底了」：留着翻页能力，下次滑动再试。
            if (result && result.retry) {
                toast('下一页没加载出来，稍后再试');
                return;
            }
            renderState(result, true);
        }).catch(function () {
            setBusy(false);
            toast('下一页没加载出来，稍后再试');
        });
    }

    function click(index, value) {
        if (state.busy) return;
        state.focusIndex = index;
        setBusy(true, '正在打开…');
        call('click', {index: index, value: value || ''}).then(function (result) {
            setBusy(false);
            renderState(result, false);
        }).catch(function (e) {
            setBusy(false);
            toast('打开失败：' + e.message);
        });
    }

    /**
     * 宿主返回键先问这里：页面还开着浮层（线路「请选择」、图集、正文）就由页面收起，
     * 返回 true 让宿主这一次不要退页面栈——海阔本体里这些浮层是 Dialog，返回键先关的是它。
     */
    function backOverlay() {
        if (menuEl && !menuEl.classList.contains('hidden')) {
            closeMenu();
            return true;
        }
        if (pickerEl && !pickerEl.classList.contains('hidden')) {
            closePicker();
            return true;
        }
        if (overlay && !overlay.classList.contains('hidden')) {
            closeOverlay();
            return true;
        }
        return false;
    }

    function back() {
        // 浮层开着的时候，返回键先关浮层，不要直接把整页退掉。
        if (backOverlay()) return;
        if (!state.canBack) {
            HOST && HOST.action('exit');
            return;
        }
        setBusy(true, '返回中…');
        call('back').then(function (result) {
            setBusy(false);
            renderState(result, false);
        }).catch(function () {
            setBusy(false);
        });
    }

    // ------------------------------------------------------------------ 图集 / 正文浮层

    /**
     * 网页端（网播服务）把「返回 / 首页」转进来。
     *
     * <p>浏览器返回退的是**父页面**的历史条目，这一页收不到，所以由父页面 popstate 转发；
     * 转进来以后仍然走同一份 {@link back}，浮层（线路「请选择」、图集、正文）照样先收起。
     * App 端没有父页面，不会走到这里，宿主返回键仍调 backOverlay / back。
     */
    window.addEventListener('message', function (event) {
        var data = event.data;
        if (!data || typeof data !== 'object') return;
        if (data.type === 'hiker-back') back();
        else if (data.type === 'hiker-home') goHome();
    });

    /** 回站点首页：一路退到栈底，不重开 iframe（重开会丢会话和滚动位置）。 */
    function goHome() {
        if (backOverlay()) return;
        if (!state.canBack) {
            window.scrollTo(0, 0);
            return;
        }
        setBusy(true, '回首页…');
        var guard = 0;
        var step = function () {
            // 栈理论上会一路变浅；万一某次没退成功，别在这里转成死循环。
            if (++guard > 8) {
                setBusy(false);
                return;
            }
            call('back').then(function (result) {
                renderState(result, false);
                if (state.canBack) step();
                else {
                    setBusy(false);
                    window.scrollTo(0, 0);
                }
            }).catch(function () {
                setBusy(false);
            });
        };
        step();
    }

    var overlay = document.getElementById('overlay');
    var gallery = document.getElementById('gallery');
    var reader = document.getElementById('reader');
    var gStage = document.getElementById('g-stage');
    var gList = document.getElementById('g-list');
    var gTitle = document.getElementById('g-title');
    var rTitle = document.getElementById('r-title');
    var rBody = document.getElementById('r-body');
    var gClose = document.getElementById('g-close');
    var rClose = document.getElementById('r-close');
    var pics = [];
    var picIndex = 0;
    var picObserver = null;
    var lastFocus = null;
    /** 打开图集的那一条在列表里的下标：最后一张继续下滑就是「下一集」（hiker 的多图模式行为）。 */
    var galleryIndex = -1;

    /**
     * 图集是一列铺满屏宽、上下相接地排下来的图（本体看图页就是竖向列表），
     * 不再是「一张一屏、左右翻页」——漫画单张常常是一整段长条，按屏翻会把它切碎。
     *
     * 所有图一次性挂进列表，靠 {@code loading=lazy} 让浏览器按可视区取图；标题上的
     * 「第 x / y 张」由滚动位置反推，所以竖向滚动时计数也是对的。
     */
    function renderPics() {
        gList.innerHTML = '';
        picObserver = null;
        pics.forEach(function (src, i) {
            var img = new Image();
            img.className = 'g-img';
            img.decoding = 'async';
            img.setAttribute('data-i', String(i));
            img.setAttribute('data-src', src);
            img.onload = function () {
                img.classList.add('g-img-ready');
            };
            gList.appendChild(img);
            observePic(img);
        });
    }

    /**
     * 只解可视区那几张：漫画每张都要跑一遍规则的解密脚本（切条乱序再拼回来），
     * 一屏之外就先不去取，滚到跟前再放行。未取图的格子由 CSS 的 min-height 撑开，
     * 否则整列高度为 0，观察器会一次把所有图都判成「可见」。
     */
    function observePic(img) {
        if (!('IntersectionObserver' in window)) {
            img.src = img.getAttribute('data-src') || '';
            return;
        }
        if (!picObserver) {
            picObserver = new IntersectionObserver(function (entries) {
                entries.forEach(function (en) {
                    if (!en.isIntersecting) return;
                    var el = en.target;
                    if (el.getAttribute('data-loaded') === '1') return;
                    el.setAttribute('data-loaded', '1');
                    el.src = el.getAttribute('data-src') || '';
                    picObserver.unobserve(el);
                });
            }, {root: gStage, rootMargin: '150% 0px 150% 0px', threshold: 0});
        }
        picObserver.observe(img);
    }

    /**
     * 往这一列末尾续上新的一批图（下一话）：同一列、同一个滚动位置，视觉上就是接着往下看。
     */
    function appendPics(list) {
        var start = pics.length;
        list.forEach(function (src, i) {
            if (!src) return;
            pics.push(src);
            var img = new Image();
            img.className = 'g-img';
            img.decoding = 'async';
            img.setAttribute('data-i', String(start + i));
            img.setAttribute('data-src', src);
            img.onload = function () {
                img.classList.add('g-img-ready');
            };
            gList.appendChild(img);
            observePic(img);
        });
        updatePicTitle();
    }

    /**
     * 滚到快见底就静默取下一话，接着往下拼 —— 用户不用按一下、也不用等一屏空白。
     * 取回的不是图集（变成播放/列表）就什么都不做，把选择权留给用户手动下滑。
     */
    var galleryAppending = false;

    function maybeAppendGallery() {
        if (!pics.length || galleryIndex < 0 || galleryAppending) return;
        if (gStage.scrollTop + gStage.clientHeight < gStage.scrollHeight - gStage.clientHeight * 0.6) return;
        galleryAppending = true;
        call('click', {index: galleryIndex + 1, value: ''}).then(function (result) {
            galleryAppending = false;
            if (result && result.pics && result.pics.length) {
                galleryIndex = galleryIndex + 1;
                appendPics(result.pics);
                gTitle.textContent = '第 ' + (picIndex + 1) + ' / ' + pics.length + ' 张';
                return;
            }
            updatePicTitle();
        }).catch(function () {
            galleryAppending = false;
            updatePicTitle();
        });
    }

    function updatePicTitle() {
        gTitle.textContent = '第 ' + (picIndex + 1) + ' / ' + pics.length + ' 张';
    }

    /** 滚到第 i 张：按元素在列表里的实际高度定位，图片还没量出高度时等一次加载。 */
    function scrollToPic(i) {
        if (!pics.length) return;
        picIndex = Math.max(0, Math.min(pics.length - 1, i));
        var el = gList.children[picIndex];
        if (!el) return;
        if (el.offsetHeight > 0) gStage.scrollTop = el.offsetTop;
        else el.addEventListener('load', function () {
            if (parseInt(el.getAttribute('data-i'), 10) === picIndex) gStage.scrollTop = el.offsetTop;
        }, {once: true});
        updatePicTitle();
    }

    /** 视口顶端落在哪张图上，就是「第几张」：滚动后按这个刷计数。 */
    function syncPicIndex() {
        var top = gStage.scrollTop + 1;
        var kids = gList.children;
        for (var i = 0; i < kids.length; i++) {
            var box = kids[i];
            if (box.offsetTop + box.offsetHeight > top) {
                if (i !== picIndex) {
                    picIndex = i;
                    updatePicTitle();
                }
                return;
            }
        }
    }

    function atBottom() {
        return gStage.scrollTop + gStage.clientHeight >= gStage.scrollHeight - 8;
    }

    function openGallery(result) {
        pics = (result.pics || []).filter(function (src) {
            return !!src;
        });
        if (!pics.length) {
            toast('这一页没有可用图片');
            return;
        }
        lastFocus = document.activeElement;
        overlay.classList.remove('hidden');
        gallery.classList.remove('hidden');
        reader.classList.add('hidden');
        picIndex = 0;
        galleryIndex = typeof result.index === 'number' ? result.index : -1;
        renderPics();
        gStage.scrollTop = 0;
        updatePicTitle();
        global.HikerFocus.trap = galleryKeys;
        try {
            gClose.focus({preventScroll: true});
        } catch (e) {
        }
    }

    function openReader(result) {
        lastFocus = document.activeElement;
        overlay.classList.remove('hidden');
        reader.classList.remove('hidden');
        gallery.classList.add('hidden');
        rTitle.textContent = result.name || '正文';
        // 正文本身是 html（规则里的 <img>/<p>/<font>），和 rich_text 一样直接进来渲染
        rBody.innerHTML = String(result.text || '');
        rBody.scrollTop = 0;
        global.HikerFocus.trap = readerKeys;
        try {
            rClose.focus({preventScroll: true});
        } catch (e) {
        }
    }

    function closeOverlay() {
        global.HikerFocus.trap = null;
        overlay.classList.add('hidden');
        gallery.classList.add('hidden');
        reader.classList.add('hidden');
        gList.innerHTML = '';
        gStage.scrollTop = 0;
        rBody.innerHTML = '';
        pics = [];
        picIndex = 0;
        if (lastFocus && lastFocus.focus) {
            try {
                lastFocus.focus({preventScroll: true});
            } catch (e) {
            }
        }
        lastFocus = null;
    }

    /**
     * 看图浮层的按键：上下就是滚这一列图（连续滚动，不再一张一屏），
     * 滚到底还往下才是「下一话」；左右直接跳到上一张/下一张。
     */
    function galleryKeys(key, event) {
        event.preventDefault();
        var step = Math.max(160, gStage.clientHeight * 0.85);
        if (key === 'Down') {
            if (atBottom()) nextEpisode();
            else gStage.scrollBy(0, step);
        } else if (key === 'Up') {
            gStage.scrollBy(0, -step);
        } else if (key === 'Right') {
            scrollToPic(picIndex + 1);
        } else if (key === 'Left') {
            scrollToPic(picIndex - 1);
        } else if (key === 'Escape' || key === 'Backspace' || key === 'Enter') closeOverlay();
        setTimeout(syncPicIndex, 260);
    }

    /**
     * 多图模式到最后一张再往下就是下一集：取回来的还是图集就「接着往下拼」（不换容器、不回顶部），
     * 变成播放/列表才交回播放链路。与滚动到底的静默追加共用同一条路径。
     */
    function nextEpisode() {
        if (galleryIndex < 0 || galleryAppending) return;
        galleryAppending = true;
        setBusy(true, '正在取下一集…');
        call('click', {index: galleryIndex + 1, value: ''}).then(function (result) {
            galleryAppending = false;
            setBusy(false);
            if (result && result.pics && result.pics.length) {
                galleryIndex = galleryIndex + 1;
                appendPics(result.pics);
                return;
            }
            closeOverlay();
            renderState(result, false);
        }).catch(function (e) {
            galleryAppending = false;
            setBusy(false);
            toast('取下一集失败：' + e.message);
        });
    }

    function readerKeys(key, event) {
        event.preventDefault();
        var step = Math.max(160, rBody.clientHeight * 0.85);
        if (key === 'Down') rBody.scrollBy(0, step);
        else if (key === 'Up') rBody.scrollBy(0, -step);
        else if (key === 'Right') rBody.scrollBy(0, step);
        else if (key === 'Left') rBody.scrollBy(0, -step);
        else if (key === 'Escape' || key === 'Backspace') closeOverlay();
        else if (key === 'Enter') closeOverlay();
    }

    function bindOverlay() {
        gClose.addEventListener('click', closeOverlay);
        rClose.addEventListener('click', closeOverlay);
        // 竖向滚动本身交给浏览器（连续、带惯性）；这里只管计数跟手 + 快见底就静默接下一话。
        gStage.addEventListener('scroll', function () {
            syncPicIndex();
            maybeAppendGallery();
        }, {passive: true});
        // 手机上左右滑 = 上一张 / 下一张；已经滚到底再往上顶才是「下一话」。
        var startX = 0;
        var startY = 0;
        gStage.addEventListener('touchstart', function (event) {
            startX = event.touches[0].clientX;
            startY = event.touches[0].clientY;
        }, {passive: true});
        gStage.addEventListener('touchend', function (event) {
            var dx = event.changedTouches[0].clientX - startX;
            var dy = event.changedTouches[0].clientY - startY;
            if (Math.abs(dx) > 48 && Math.abs(dx) > Math.abs(dy)) scrollToPic(picIndex + (dx < 0 ? 1 : -1));
            else if (dy < -64 && Math.abs(dy) > Math.abs(dx) && atBottom()) nextEpisode();
        }, {passive: true});
    }

    // ------------------------------------------------------------------ 事件绑定

    function submitInput(box) {
        var index = parseInt(box.getAttribute('data-i'), 10);
        var field = box.querySelector('[data-role="input"]');
        if (isNaN(index) || !field) return;
        click(index, field.value || '');
    }

    function bind() {
        // 页面里没有返回/刷新按钮：返回走系统返回键（宿主转给 back()），刷新由宿主/规则触发。

        if (menuEl) {
            menuEl.addEventListener('click', function (event) {
                var cell = event.target.closest ? event.target.closest('[data-m]') : null;
                if (cell) {
                    var item = menuData && menuData.items ? menuData.items[parseInt(cell.getAttribute('data-m'), 10)] : null;
                    if (item) performMenu(item.id);
                    return;
                }
                closeMenu();
            });
        }

        // 长按条目出菜单（本体 onLongClick）：手机上按住 500ms 不动就算，桌面浏览器没有 touch，
        // 用鼠标按住同样时长兜底。输入框里长按是要选字，不抢那一手。
        var pressTimer = 0;
        var pressOrigin = null;
        var pressIndex = -1;
        function cancelPress() {
            clearTimeout(pressTimer);
            pressTimer = 0;
            pressOrigin = null;
            pressIndex = -1;
        }
        function startPress(target, x, y) {
            if (!target || !target.closest) return;
            if (target.closest('.inputbox')) return;
            var el = target.closest('[data-i]');
            if (!el) return;
            var index = parseInt(el.getAttribute('data-i'), 10);
            // 分类行是负下标，本体那行本来就没有长按菜单。
            if (isNaN(index) || index < 0) return;
            cancelPress();
            pressOrigin = {x: x, y: y};
            pressIndex = index;
            pressTimer = setTimeout(function () {
                pressTimer = 0;
                var at = pressIndex;
                cancelPress();
                if (at >= 0) menu(at);
            }, 500);
        }
        page.addEventListener('touchstart', function (event) {
            if (event.touches.length !== 1) {
                cancelPress();
                return;
            }
            startPress(event.target, event.touches[0].clientX, event.touches[0].clientY);
        }, { passive: true });
        page.addEventListener('touchmove', function (event) {
            if (!pressOrigin || event.touches.length !== 1) return;
            var dx = Math.abs(event.touches[0].clientX - pressOrigin.x);
            var dy = Math.abs(event.touches[0].clientY - pressOrigin.y);
            if (dx > 10 || dy > 10) cancelPress();
        }, { passive: true });
        page.addEventListener('touchend', cancelPress, { passive: true });
        page.addEventListener('touchcancel', cancelPress, { passive: true });
        page.addEventListener('mousedown', function (event) {
            startPress(event.target, event.clientX, event.clientY);
        });
        page.addEventListener('mousemove', function (event) {
            if (!pressOrigin) return;
            if (Math.abs(event.clientX - pressOrigin.x) > 10 || Math.abs(event.clientY - pressOrigin.y) > 10) cancelPress();
        });
        page.addEventListener('mouseup', cancelPress);
        page.addEventListener('mouseleave', cancelPress);

        pickerEl.addEventListener('click', function (event) {
            var cell = event.target.closest ? event.target.closest('[data-p]') : null;
            if (cell) {
                pick(cell.getAttribute('data-p'));
                return;
            }
            closePicker();
        });

        // 输入框外层的高亮：:focus-within 在部分老内核上不生效，这里补一层类名兜底，
        // 两套写法并存不影响结果（CSS 里 :focus-within 与 .focused 共用同一组样式）。
        page.addEventListener('focusin', function (event) {
            var box = event.target.closest ? event.target.closest('.inputbox') : null;
            if (box) box.classList.add('focused');
        });
        page.addEventListener('focusout', function (event) {
            var box = event.target.closest ? event.target.closest('.inputbox') : null;
            if (box) box.classList.remove('focused');
        });

        // 手指在 chip 行上横滑时，浏览器仍可能派生一次 click，结果「想滑动」变成「切了分类」。
        // 判定成横滑之后的 350ms 内不认点击，滑完手抬起来就松手不会再误触。
        var touchStart = null;
        var lastSwipeAt = 0;
        page.addEventListener('touchstart', function (event) {
            var row = event.target.closest ? event.target.closest('.chips') : null;
            if (!row || event.touches.length !== 1) {
                touchStart = null;
                return;
            }
            touchStart = { x: event.touches[0].clientX, y: event.touches[0].clientY };
        }, { passive: true });
        page.addEventListener('touchmove', function (event) {
            if (!touchStart || event.touches.length !== 1) return;
            var dx = Math.abs(event.touches[0].clientX - touchStart.x);
            var dy = Math.abs(event.touches[0].clientY - touchStart.y);
            if (dx > 8 && dx > dy) lastSwipeAt = Date.now();
        }, { passive: true });
        page.addEventListener('click', function (event) {
            if (Date.now() - lastSwipeAt < 350) return;
            // 长按抬起后的这一次 click 不能把条目点开：菜单刚弹出来就被点走等于白按。
            if (Date.now() - menuSuppressAt < 600) return;
            var box = event.target.closest ? event.target.closest('.inputbox') : null;
            if (box) {
                if (event.target.closest('.go')) submitInput(box);
                return;
            }
            var more = event.target.closest ? event.target.closest('.chip-more') : null;
            if (more) {
                openPicker(more.closest('.chipswrap'));
                return;
            }
            // 规则原生组件里的「展开全文 / 收起」：纯页面内切换，不上报宿主。
            // 必须先于 [data-i] 判定——遥控按 OK 走的是 el.click()，落在按钮上就是这一次 click。
            var nvToggle = event.target.closest ? event.target.closest('[data-nv-toggle]') : null;
            if (nvToggle) {
                toggleNativeIntro(nvToggle);
                return;
            }
            var el = event.target.closest ? event.target.closest('[data-i]') : null;
            if (!el) return;
            // 富文本里的 <a href> 优先：海阔本体点它就是把 href 当地址处理（简介「展开」、
            // 详情里的跳转都是这么写的，条目自己的 url 反而是 javascript:;）。
            // 不把 href 交上去，宿主只看到 javascript:;，于是永远「点一下闪一下就没了」。
            // 这一步必须排在「点一下翻一屏」前面：整块富文本带 extra.click 时，
            // 先滚屏就把链接吞掉了，展开永远点不动。
            var link = event.target.closest ? event.target.closest('a[href]') : null;
            if (link) {
                // 链接的跳转交给宿主（click 里带上 href 当地址处理），这里不能让浏览器按
                // href 自己导航，否则遥控按 OK 时整页会被换掉，展开动作反而丢了。
                event.preventDefault();
            }
            if (!link && el.classList && el.classList.contains('rich-click')) {
                // 富文本的「点一下翻一屏」：海阔本体就是这么处理的（extra.click），
                // 不是把这一条当条目再点开一次。
                window.scrollBy(0, Math.max(240, window.innerHeight - 80));
                return;
            }
            // 横幅每张自带 url（本体点轮播就是打开那一张的链接）：有它就把目标地址一起交给宿主，
            // 没有才按条目自己的 url 走。
            var slideUrl = el.getAttribute ? (el.getAttribute('data-url') || '') : '';
            click(parseInt(el.getAttribute('data-i'), 10),
                link ? link.getAttribute('href') : slideUrl);
        });

        page.addEventListener('input', function (event) {
            var field = event.target;
            if (!field || field.getAttribute('data-role') !== 'input') return;
            var box = field.closest('.inputbox');
            if (!box) return;
            submitChange(parseInt(box.getAttribute('data-i'), 10), field.value || '');
        });

        page.addEventListener('keydown', function (event) {
            var field = event.target;
            if (!field || field.getAttribute('data-role') !== 'input') return;
            if (event.key === 'Enter' && !event.shiftKey && field.tagName === 'INPUT') {
                event.preventDefault();
                var box = field.closest('.inputbox');
                if (box) submitInput(box);
            }
        });
    }

    var changeTimer = 0;

    /**
     * 规则原生组件（ExpandableIntro）的展开/收起。
     *
     * 只在页面内切 .nv-intro 上的 expanded 类，不上报宿主：简介的展开是纯显示动作，
     * 规则里也用 storage 记过一次「已展开」，但那是给重新进入详情页用的，
     * 这里不需要在每次点击时多跑一趟 Rhino。
     */
    function toggleNativeIntro(button) {
        var intro = button.closest ? button.closest('.nv-intro') : null;
        if (!intro) return;
        var expanded = intro.classList.toggle('expanded');
        button.textContent = expanded ? '收起' : '展开全文';
        // 收起后重新量一次：正文没被截断时按钮该消失（本体 updateMore 是同一逻辑）。
        measureNativeIntro();
    }

    function submitChange(index, value) {
        if (isNaN(index)) return;
        clearTimeout(changeTimer);
        changeTimer = setTimeout(function () {
            call('change', {index: index, value: value}).catch(function () {
            });
        }, 320);
    }

    // ------------------------------------------------------------------ 翻页触发

    // 字号/图片加载完宽度会变，chip 行是否溢出要重算一次，否则展开按钮会不出现或白占位。
    window.addEventListener('resize', function () {
        var land = isLand();
        if (land !== state.land) {
            state.land = land;
            relayout();
        }
        measureChips();
        measureNativeIntro();
        // 可视区变了（转屏、键盘收起、地址栏收放），网页块高度要跟着重定一次。
        global.HikerRender.fitX5(document);
    });
    // 部分 WebView 只更新 visualViewport 不派发 window.resize，单靠上面那条会漏。
    if (window.visualViewport && window.visualViewport.addEventListener) {
        window.visualViewport.addEventListener('resize', function () {
            global.HikerRender.fitX5(document);
        });
    }
    window.addEventListener('load', function () { measureChips(); measureNativeIntro(); });

    function watchPaging() {
        if (typeof IntersectionObserver === 'function') {
            var observer = new IntersectionObserver(function (entries) {
                for (var i = 0; i < entries.length; i++) {
                    if (entries[i].isIntersecting) more();
                }
            }, {rootMargin: '400px 0px'});
            observer.observe(sentinel);
        }
        global.addEventListener('scroll', function () {
            if (!state.canPage) return;
            var remain = document.body.scrollHeight - window.scrollY - window.innerHeight;
            if (remain < 600) more();
        }, {passive: true});
    }

    /** 转屏重排：整页按新的 span 表重画，滚动位置和电视焦点原样还回去。 */
    function relayout() {
        if (!state.items.length) return;
        var y = window.scrollY;
        page.innerHTML = global.HikerRender.render(state.items, state.tv);
        global.HikerRender.fitX5(page);
        measureChips();
        measureNativeIntro();
        window.scrollTo(0, y);
        if (state.tv && state.focusIndex !== null) global.HikerFocus.focusByIndex(state.focusIndex);
    }

    // ------------------------------------------------------------------ 启动

    global.HikerView = {
        // 宿主返回键先调这个：浮层开着就收起并返回 true，宿主据此不再退页面栈。
        backOverlay: backOverlay,
        // 只切配色，不重开页面：系统深浅色变化时宿主调这一个，
        // 页码、滚动位置、当前所在页面（列表/详情/正文）都保持不动。
        setTheme: function (theme) {
            state.theme = theme === 'light' ? 'light' : 'dark';
            document.documentElement.classList.toggle('theme-light', state.theme === 'light');
            // 富文本里规则写死的字色是渲染时按主题定的（render.js 的 themeColor），
            // 只切 class 不会重算，系统切深浅色时要整页重画一次。
            if (state.items.length) relayout();
            // color-scheme 不在这里设：内核「要不要暗化」在首次布局前就定好了，这里改已经太晚
            // （实测 setTheme 之后再设，日志里 txtFg 照样被压成 rgb(0,0,0)）。
            // App 端的声明改到 index.html 的 <head> 里同步执行，见那里的注释。
        },

        start: function (opts) {
            opts = opts || {};
            state.tv = !!opts.tv;
            document.documentElement.classList.toggle('tv-mode', state.tv);
            // 深色/浅色跟宿主保持一致（海阔视界自己也是跟随系统）：
            // 只切 html 上的 class，颜色全在 CSS 变量里，两种模式共用同一套布局。
            this.setTheme(opts.theme);
            if (state.tv) {
                // 电视上输入框默认只读，按确定才进入编辑
                document.addEventListener('focusin', function (event) {
                    var el = event.target;
                    if (el && el.tagName === 'INPUT' && !el.dataset.editing) el.readOnly = true;
                });
            }
            global.HikerFocus.install();
            global.HikerFocus.onReachEnd = function () {
                more();
            };
            global.HikerFocus.onBack = back;
            bind();
            bindOverlay();
            watchPaging();
            open();
        },

        onResult: function (id) {
            var result = pull(id);
            var resolve = pending.get(id);
            if (resolve) {
                pending.delete(id);
                resolve(result);
                return;
            }
            // 宿主主动推来的状态（本页内回退后的整页重绘）
            renderState(result, false);
        }
    };
})(window);
