/* webhtv网页播放器前端：界面与播放器选型，解析/解密/请求头全部由手机端负责。 */
(function () {
    'use strict';

    var TOKEN = new URLSearchParams(location.search).get('k') || '';
    var API = '/webplayer/api';
    var STREAM = '/webplayer/stream';
    var STORE = '/webplayer/store';
    /** 手机端 WebHome 推送包：长轮询取最新一条；只有剧集页链接时再请求 episode 解析。 */
    var PLAY = '/webplayer/play';
    var EPISODE = '/webplayer/episode';
    var SNIFF = '/webplayer/sniff';
    var EPISODES = '/webplayer/episodes';
    /** WebHome 站点：后端加载过滤后的网页并返回临时页面链接。 */
    var HOME = '/webplayer/home';
    /** 海阔小程序源：网页端直接跑手机端那套 hiker-view 页面，数据走这条接口。 */
    var API_HIKER = '/webplayer/hiker';
    var API_HIKER_VIEW = '/webplayer/hikerview/index.html';
    var STORE_KEYS = {
        settings: 'webplayer.settings', site: 'webplayer.site', speed: 'webplayer.speed',
        handoff: 'webplayer.handoff', configKey: 'webplayer.configKey', configName: 'webplayer.configName'
    };

    var state = {
        sites: [], classes: [], filters: {}, filterValues: {}, site: '', style: null, page: 1, tid: '', mode: 'list', keyword: '',
        engine: null, group: null, groups: null, index: 0, item: null, liveCtx: null, autoMuted: false,
        unmuteTried: false, bannerKind: '', progressTimer: null, progressMark: null,
        pendingSeek: 0, wantFullscreen: false, titleLines: 0, handoff: 'ask', lastProbe: null, fallbackView: null, hlsNativeTried: false,
        // 用户自己退出过一次全屏：同一部剧内切集不再自动进全屏；换剧起播时清掉（见 resetAutoFullscreen）
        autoFullOff: false, wasFullscreen: false, videoSwapAt: 0,
        videoWatch: 0, videoWatch2: 0, frameCount: 0, frameHandle: null, lumaCanvas: null, decodedBase: -1,
        introApplied: false, outroHandled: false, introSeconds: 0, outroSeconds: 0,
        webPageProbe: null,
        configKey: localStorage.getItem('webplayer.configKey') || '',
        configName: localStorage.getItem('webplayer.configName') || '',
        panelMode: 'site',
        rotateDeg: 0,
        searchScope: 'current',
        webhome: null,
        pushRev: 0,
        // 服务端能力位：书架为空就不显示书架按钮，局域网里没有 SMB 主机在线就不显示 SMB 按钮。
        // 默认 true，接口失败时保持按钮可见，不因为一次网络抖动把入口藏掉。
        caps: { books: true, smb: true }
    };
    var SETTINGS_KEY = 'webplayer.settings';
    var settings = null;

    var el = {
        btnHome: document.getElementById('btnHome'),
        btnLive: document.getElementById('btnLive'),
        btnFile: document.getElementById('btnFile'),
        btnSmb: document.getElementById('btnSmb'),
        btnBooks: document.getElementById('btnBooks'),
        reader: document.getElementById('reader'),
        readBack: document.getElementById('readBack'),
        readTitle: document.getElementById('readTitle'),
        readChapters: document.getElementById('readChapters'),
        readPrev: document.getElementById('readPrev'),
        readNext: document.getElementById('readNext'),
        readBody: document.getElementById('readBody'),
        readFoot: document.getElementById('readFoot'),
        readBackFloat: document.getElementById('readBackFloat'),
        btnHistory: document.getElementById('btnHistory'),
        btnFavorites: document.getElementById('btnFavorites'),
        btnSettings: document.getElementById('btnSettings'),
        settingsBox: document.getElementById('settingsBox'),
        sitePick: document.getElementById('sitePick'),
        siteBtn: document.getElementById('siteBtn'),
        siteLabel: document.getElementById('siteLabel'),
        sitePanel: document.getElementById('sitePanel'),
        siteFilter: document.getElementById('siteFilter'),
        siteList: document.getElementById('siteList'),
        sourceBtn: document.getElementById('sourceBtn'),
        repoBtn: document.getElementById('repoBtn'),
        searchForm: document.getElementById('searchForm'),
        searchInput: document.getElementById('searchInput'),
        main: document.getElementById('main'),
        webhome: document.getElementById('webhome'),
        webhomeTitle: document.getElementById('webhomeTitle'),
        webhomeFrame: document.getElementById('webhomeFrame'),
        webhomeMsg: document.getElementById('webhomeMsg'),
        webhomeReload: document.getElementById('webhomeReload'),
        webhomeEpisodes: document.getElementById('webhomeEpisodes'),
        webhomeSniff: document.getElementById('webhomeSniff'),
        webhomeMediaFilter: document.getElementById('webhomeMediaFilter'),
        webhomeOpen: document.getElementById('webhomeOpen'),
        webhomeClose: document.getElementById('webhomeClose'),
        cats: document.getElementById('cats'),
        filters: document.getElementById('filters'),
        grid: document.getElementById('grid'),
        pager: document.getElementById('pager'),
        pageInfo: document.getElementById('pageInfo'),
        prevPage: document.getElementById('prevPage'),
        nextPage: document.getElementById('nextPage'),
        detail: document.getElementById('detail'),
        player: document.getElementById('player'),
        stage: document.getElementById('stage'),
        video: document.getElementById('video'),
        playerTip: document.getElementById('playerTip'),
        playerTitle: document.getElementById('playerTitle'),
        playerLines: document.getElementById('playerLines'),
        episodes: document.getElementById('episodes'),
        banner: document.getElementById('banner'),
        loading: document.getElementById('loading'),
        btnHome: document.getElementById('btnHome'),
        btnBack: document.getElementById('btnBack'),
        ctrl: document.getElementById('ctrl'),
        osd: document.getElementById('osd'),
        seek: document.getElementById('seek'),
        timeLabel: document.getElementById('timeLabel'),
        osdClock: document.getElementById('osdClock'),
        osdProgress: document.getElementById('osdProgress'),
        osdRes: document.getElementById('osdRes'),
        btnPlay: document.getElementById('btnPlay'),
        dim: document.getElementById('dim'),
        gestureHud: document.getElementById('gestureHud'),
        speedSelect: document.getElementById('speedSelect'),
        btnPrev: document.getElementById('btnPrev'),
        btnNext: document.getElementById('btnNext'),
        btnFull: document.getElementById('btnFull'),
        btnRotate: document.getElementById('btnRotate'),
        btnLink: document.getElementById('btnLink'),
        btnEpisodes: document.getElementById('btnEpisodes'),
        btnIntro: document.getElementById('btnIntro'),
        btnOutro: document.getElementById('btnOutro'),
        episodeSheet: document.getElementById('episodeSheet'),
        epSheetLines: document.getElementById('epSheetLines'),
        epSheetList: document.getElementById('epSheetList'),
        epSheetTitle: document.getElementById('epSheetTitle'),
        fallback: document.getElementById('fallback'),
        fallbackText: document.getElementById('fallbackText'),
        fallbackUrl: document.getElementById('fallbackUrl'),
        fbCopy: document.getElementById('fbCopy'),
        fbOpen: document.getElementById('fbOpen'),
        fbRetry: document.getElementById('fbRetry'),
        fbNative: document.getElementById('fbNative'),
        fbM3u: document.getElementById('fbM3u'),
        linkBox: document.getElementById('linkBox'),
        linkMeta: document.getElementById('linkMeta'),
        linkUrl: document.getElementById('linkUrl'),
        linkCopy: document.getElementById('linkCopy'),
        linkClose: document.getElementById('linkClose'),
        fbRemember: document.getElementById('fbRemember')
    };

    /* ---------------- 历史栈：浏览器返回键逐层退，不直接退出页面 ---------------- */

    var stack = [{ view: 'list', tid: '', mode: 'list', page: 1 }];
    /** 用户按「首页」时，把返回栈整体重置到列表，而不是退回上一层详情。 */
    var pendingHome = false;
    /**
     * 点「首页」时要回收的历史条目数。
     *
     * <p>history.go(-N) 会连发 N 次 popstate。这一串返回是「回首页」这个动作造成的，
     * 必须让父页面栈一格一格消费掉；半路被海阔视图截走，go() 剩下的回退会和补的哨兵交错，
     * 首页就落不干净。用计数而不是 pendingHome 判：pendingHome 依赖 popstate 里 index 有效
     * 才会被清掉，一旦某次 index 无效它就一直挂着，海阔视图的返回反而被永久禁用。
     */
    var homeHops = 0;

    function pushView(view) {
        stack.push(view);
        try { history.pushState({ i: stack.length - 1 }, ''); } catch (e) { }
    }

    /**
     * 海阔视图的返回哨兵：进去时压一条同文档历史。
     *
     * <p>海阔视图是整页 iframe，页面层级在后端那份页面栈里，父页面只有进入时这一条历史。
     * 不压这条的话，浏览器一后退就退到进入网播服务之前，直接离开整个网播页。
     */
    var hikerGuard = 0;

    function armHikerGuard() {
        if (hikerGuard) return;
        hikerGuard = 1;
        try { history.pushState({ hikerGuard: 1 }, ''); } catch (e) { }
    }

    window.addEventListener('popstate', function (evt) {
        // 海阔视图此刻真的露在面上：这次返回属于它自己的层级（浮层→详情→列表首页），
        // 转给 iframe 去退，然后把哨兵原地补回去，父页面栈一动不动。
        //
        // 判据只能是「界面现在是不是海阔视图」。不能看 evt.state：popstate 拿到的是**退到之后**
        // 那一条的状态，而哨兵恰恰是被退掉的那一条。用它判断永远错位——退到哨兵前一条时
        // state 里没有 hikerGuard，就被当成普通返回继续往下退，用户看到的就是
        // 「不管多少层，一下直接离开网播页」。
        //
        // 也不能用 state.mode === 'hiker'：进历史/书架/直播时只把整页 iframe 收起来，mode 仍是 hiker，
        // 那样判会把那些视图里的返回全吞掉，父页面再也退不动。
        // homeHops：用户点了「首页」，正由 history.go(-N) 连着往回退。这一串返回属于
        // 「回首页」这个动作，要交给父页面栈消费（并在根上把 pendingHome 用完），
        // 半路不能被海阔视图截走，否则 go() 的剩余回退会和补的哨兵交错、首页落不干净。
        if (homeHops > 0) {
            homeHops--;
        } else if (hikerVisible()) {
            hikerGuard = 1;
            try { history.pushState({ hikerGuard: 1 }, ''); } catch (e) { }
            postHikerFrame({ type: 'hiker-back' });
            return;
        }
        var st = evt && evt.state;
        var value = st ? st.i : undefined;
        var index = typeof value === 'number' ? value : -1;
        if (index < 0 || index >= stack.length) return;
        stack.length = index + 1;
        if (pendingHome) {
            pendingHome = false;
            // 已经落到根上了，回首页这件事到这里结束：剩下的跳数作废，
            // 免得万一 go(-N) 少退了几步，把后面用户正常按的返回也当成「回首页」吞掉。
            homeHops = 0;
            stack = [{ view: 'list', tid: '', mode: 'list', page: 1 }];
        }
        applyView();
    });

    function topView() {
        return stack[stack.length - 1];
    }

    function applyView() {
        var view = topView() || { view: 'list', tid: '', mode: 'list', page: 1 };
        // 从阅读页切走（返回书架/回主页）前把当前滚动位置落地。
        if (view.view !== 'read') flushReadScroll(true);
        // WebHome 是覆盖在列表上的整页 iframe；进入历史/直播/文件等其它视图时必须先让出界面，
        // 否则它一直盖在 main 上面，用户点历史只会看到空网格或原网页。
        if (view.view !== 'list') hideWebHomeOverlay();
        if (el.reader) el.reader.hidden = view.view !== 'read';
        if (view.view === 'list') {
            closePlayer();
            // 回到主页时顺手复核一次入口能力位（30 秒内不重复问）：App 里新加了书、
            // 或者局域网里的 SMB 主机刚上线，按钮不用刷新页面就会出现。
            var now = Date.now();
            if (!state.capsAt || now - state.capsAt > 30000) {
                state.capsAt = now;
                refreshCaps();
            }
            showList(view);
        } else if (view.view === 'detail') {
            closePlayer();
            renderDetail(view.item);
        } else if (view.view === 'play') {
            openPlayerFrom(view);
        } else if (view.view === 'live') {
            closePlayer();
            renderLive(view);
        } else if (view.view === 'file') {
            closePlayer();
            renderFile(view);
        } else if (view.view === 'smb') {
            closePlayer();
            renderSmb(view);
        } else if (view.view === 'books') {
            renderBooks(view);
        } else if (view.view === 'read') {
            renderReader(view);
        } else if (view.view === 'library') {
            // 从播放页返回时重新读本地库，历史里刚写入的进度才会显示出来。
            view.items = libraryItems(view.kind);
            renderLibrary(view);
        }
    }

    /* ---------------- 设置与本地库 ---------------- */

    function defaultSettings() {
        return {
            autoFullscreen: true, searchScope: 'current',
            osd: { res: true, time: true, progress: true },
            playOrder: ['play', 'episodes', 'prev', 'next', 'speed', 'full', 'link', 'rotate', 'intro', 'outro'],
            playHidden: [],
            homeOrder: ['site', 'search', 'home', 'live', 'file', 'smb', 'books', 'history', 'favorites', 'settings'],
            homeHidden: [],
            homeOrderVersion: 4
        };
    }

    function loadSettings() {
        var saved = {};
        try { saved = JSON.parse(localStorage.getItem(SETTINGS_KEY) || '{}') || {}; } catch (e) { }
        settings = defaultSettings();
        for (var k in settings) if (saved[k] !== undefined) settings[k] = saved[k];
        // 旧版本保存过 osdAlways 与控制栏「屏显」项，升级后统一迁到三项多选，避免按钮残留。
        settings.osd = { res: true, time: true, progress: true };
        if (saved.osd && typeof saved.osd === 'object') {
            ['res', 'time', 'progress'].forEach(function (key) {
                if (saved.osd[key] !== undefined) settings.osd[key] = !!saved.osd[key];
            });
        }
        if (!settings.playOrder || !settings.playOrder.length) settings.playOrder = defaultSettings().playOrder;
        ['intro', 'outro'].forEach(function (key) { if (settings.playOrder.indexOf(key) < 0) settings.playOrder.push(key); });
        settings.playOrder = settings.playOrder.filter(function (key) { return key !== 'osd'; });
        settings.playHidden = (settings.playHidden || []).filter(function (key) { return key !== 'osd'; });
        if (!settings.homeOrder || !settings.homeOrder.length) settings.homeOrder = defaultSettings().homeOrder;
        // 旧版设置里没有“搜索/设置”这两个可排序项：搜索补在首页后面，设置补在末尾。
        if (settings.homeOrder.indexOf('search') < 0) settings.homeOrder.splice(1, 0, 'search');
        if (settings.homeOrder.indexOf('settings') < 0) settings.homeOrder.push('settings');
        // 只迁移仍保持旧默认顺序的用户；用户自己拖过的顺序原样保留。
        if ((Number(saved.homeOrderVersion) || 0) < 3) {
            var legacyOrder = ['home', 'search', 'live', 'file', 'smb', 'history', 'favorites', 'site', 'settings'];
            var v2Order = ['site', 'search', 'settings', 'home', 'live', 'file', 'smb', 'history', 'favorites'];
            var sameOrder = function (order) {
                return settings.homeOrder.length === order.length
                        && order.every(function (key, i) { return settings.homeOrder[i] === key; });
            };
            // 只迁移仍保持旧默认顺序的用户；自己拖过的顺序保留。
            if (sameOrder(legacyOrder) || sameOrder(v2Order)) settings.homeOrder = defaultSettings().homeOrder;
            settings.homeOrderVersion = 3;
        }
        // v4 新增「书架」：只有仍保持 v3 默认顺序的用户才自动插到 SMB 与历史之间。
        if ((Number(saved.homeOrderVersion) || 0) < 4) {
            var v3Order = ['site', 'search', 'home', 'live', 'file', 'smb', 'history', 'favorites', 'settings'];
            var sameV3 = settings.homeOrder.length === v3Order.length
                    && v3Order.every(function (key, i) { return settings.homeOrder[i] === key; });
            if (sameV3) settings.homeOrder = defaultSettings().homeOrder;
            else if (settings.homeOrder.indexOf('books') < 0) {
                var at = settings.homeOrder.indexOf('history');
                settings.homeOrder.splice(at < 0 ? settings.homeOrder.length : at, 0, 'books');
            }
            settings.homeOrderVersion = 4;
        }
        // 设置永远允许排序但禁止隐藏。
        settings.homeHidden = (settings.homeHidden || []).filter(function (key) { return key !== 'settings'; });
        applyLayout();
    }

    /** 当前站点的嗅探关键词；新站点默认 m3u8，空串表示不限制。 */
    function webhomeFilterKey() {
        var site = (state.webhome && state.webhome.site) || state.site || '';
        return site ? 'webplayer.webhomeFilter.' + site : '';
    }

    function webhomeMediaFilter() {
        try {
            var key = webhomeFilterKey();
            if (!key) return 'm3u8';
            var saved = localStorage.getItem(key);
            return saved === null ? 'm3u8' : saved;
        } catch (e) {
            return 'm3u8';
        }
    }

    function saveWebhomeMediaFilter(value) {
        try {
            var key = webhomeFilterKey();
            if (key) localStorage.setItem(key, String(value == null ? '' : value).trim());
        } catch (e) { }
    }

    function syncWebhomeMediaFilter() {
        if (el.webhomeMediaFilter) el.webhomeMediaFilter.value = webhomeMediaFilter();
    }

    function matchesMediaFilter(url, filter) {
        if (!url) return false;
        filter = String(filter == null ? '' : filter).trim();
        if (!filter) return true;
        var target = String(url).toLowerCase();
        var parts = filter.split('#').map(function (part) { return part.trim().toLowerCase(); }).filter(Boolean);
        if (!parts.length) return true;
        // 先跑完所有排除项，再做普通关键词的任一匹配。
        for (var i = 0; i < parts.length; i++) {
            var part = parts[i];
            if (part.charAt(0) !== '!') continue;
            var excluded = part.slice(1).trim();
            if (excluded && target.indexOf(excluded) >= 0) return false;
        }
        var hasPositive = false;
        for (var j = 0; j < parts.length; j++) {
            var keyword = parts[j];
            if (keyword.charAt(0) === '!') continue;
            hasPositive = true;
            if (target.indexOf(keyword) >= 0) return true;
        }
        return !hasPositive;
    }

    function packageHasMediaFilter(play, filter) {
        if (play && play.currentUrl && !matchesMediaFilter(play.currentUrl, filter)) return false;
        var groups = (play && play.flags) || [];
        for (var i = 0; i < groups.length; i++) {
            var eps = groups[i].episodes || [];
            for (var j = 0; j < eps.length; j++) {
                var media = eps[j].mediaUrl || '';
                if (media && !matchesMediaFilter(media, filter)) return false;
            }
        }
        return true;
    }

    function saveSettings() {
        try { localStorage.setItem(SETTINGS_KEY, JSON.stringify(settings)); } catch (e) { }
        pushStore('settings', settings);
        applyLayout();
    }

    var HOME_BUTTONS = { home: 'btnHome', search: 'searchForm', live: 'btnLive', file: 'btnFile', smb: 'btnSmb', books: 'btnBooks', history: 'btnHistory', favorites: 'btnFavorites', site: 'sitePick', settings: 'btnSettings' };
    var PLAY_BUTTONS = { play: 'btnPlay', episodes: 'btnEpisodes', prev: 'btnPrev', next: 'btnNext', speed: 'speedSelect', full: 'btnFull', link: 'btnLink', rotate: 'btnRotate', intro: 'btnIntro', outro: 'btnOutro' };

    /** 服务端能力位：决定首页按钮是否还该出现（书架无书 / 局域网无 SMB 主机）。 */
    function capOn(key) {
        return !(state.caps && state.caps[key] === false);
    }

    function applyLayout() {
        var i, key, node;
        for (i = 0; i < settings.homeOrder.length; i++) {
            key = settings.homeOrder[i];
            node = document.getElementById(HOME_BUTTONS[key]);
            if (!node) continue;
            node.style.order = String(i);
            node.style.display = (settings.homeHidden.indexOf(key) >= 0 || !capOn(key)) ? 'none' : '';
        }
        for (i = 0; i < settings.playOrder.length; i++) {
            key = settings.playOrder[i];
            node = document.getElementById(PLAY_BUTTONS[key]);
            if (!node) continue;
            node.style.order = String(i);
            node.style.display = settings.playHidden.indexOf(key) >= 0 ? 'none' : '';
        }
        // 设置按钮不参与隐藏，但和其它首页按钮一起参与排序；搜索表单也一样。
        el.btnSettings.style.display = '';
        el.btnRotate.style.order = String(settings.playOrder.length);
    }

    function settingsList(container, labels, order, hidden, onChange, locked) {
        container.innerHTML = '';
        order.forEach(function (key, index) {
            var row = document.createElement('div');
            row.className = 'settings-item';
            var label = document.createElement('label');
            label.style.flex = '1';
            var box = document.createElement('input');
            box.type = 'checkbox';
            box.checked = locked && locked.indexOf(key) >= 0 ? true : hidden.indexOf(key) < 0;
            box.disabled = !!(locked && locked.indexOf(key) >= 0);
            box.title = box.disabled ? '该项固定显示，不能隐藏' : '';
            box.onchange = function () {
                var at = hidden.indexOf(key);
                if (box.checked && at >= 0) hidden.splice(at, 1);
                if (!box.checked && at < 0) hidden.push(key);
                onChange();
            };
            label.appendChild(box);
            label.appendChild(document.createTextNode(' ' + labels[key]));
            row.appendChild(label);
            var up = document.createElement('button');
            up.className = 'ghost'; up.type = 'button'; up.textContent = '↑'; up.disabled = index === 0;
            up.onclick = function () { if (index > 0) { order.splice(index, 1); order.splice(index - 1, 0, key); onChange(); } };
            var down = document.createElement('button');
            down.className = 'ghost'; down.type = 'button'; down.textContent = '↓'; down.disabled = index === order.length - 1;
            down.onclick = function () { if (index < order.length - 1) { order.splice(index, 1); order.splice(index + 1, 0, key); onChange(); } };
            row.appendChild(up); row.appendChild(down);
            container.appendChild(row);
        });
    }

    function openSettings() {
        if (!settings) loadSettings();
        el.settingsBox.hidden = false;
        document.getElementById('setAutoFull').checked = !!settings.autoFullscreen;
        document.getElementById('setOsdRes').checked = !!settings.osd.res;
        document.getElementById('setOsdTime').checked = !!settings.osd.time;
        document.getElementById('setOsdProgress').checked = !!settings.osd.progress;
        fillSearchScopes();
        var playLabels = { play: '播放/暂停', episodes: '选集', prev: '上一集', next: '下一集', speed: '倍速', full: '全屏', link: '链接', rotate: '旋转', intro: '设片头', outro: '设片尾' };
        var homeLabels = { home: '首页', search: '搜索框', live: '直播', file: '本地', smb: 'SMB', books: '书架', history: '历史', favorites: '收藏', site: '站点', settings: '设置' };
        var rebuild = function () {
            settingsList(document.getElementById('setPlayButtons'), playLabels, settings.playOrder, settings.playHidden, function () { saveSettings(); rebuild(); });
            settingsList(document.getElementById('setHomeButtons'), homeLabels, settings.homeOrder.filter(capOn), settings.homeHidden, function () { saveSettings(); rebuild(); }, ['settings']);
        };
        rebuild();
    }

    function libraryItems(kind) {
        try {
            var list = JSON.parse(localStorage.getItem('webplayer.' + kind) || '[]');
            return Array.isArray(list) ? list : [];
        } catch (e) { return []; }
    }

    function saveLibrary(kind, list, callback) {
        var data = list || [];
        try { localStorage.setItem('webplayer.' + kind, JSON.stringify(data)); } catch (e) { }
        // 本机缓存保证页面秒开；真正的主存储在手机端，换浏览器/换访问 IP 也能读到。
        pushLibrary(kind, data);
        if (callback) callback();
    }

    /** 历史/收藏写回手机端；失败不影响当前页面，下一次播放还会再写。 */
    function pushLibrary(kind, list) {
        try {
            fetch(withToken('/webplayer/library?kind=' + encodeURIComponent(kind)), {
                method: 'POST',
                headers: { 'Content-Type': 'application/json; charset=utf-8' },
                body: JSON.stringify({ list: list || [] }),
                keepalive: true
            }).catch(function () { });
        } catch (e) { }
    }

    /** 设置/站点/倍速等键值写回手机端；令牌就是身份，换令牌就是另一份数据。 */
    function pushStore(key, value) {
        if (!STORE_KEYS[key]) return;
        try {
            fetch(withToken(STORE), {
                method: 'POST',
                headers: { 'Content-Type': 'application/json; charset=utf-8' },
                body: JSON.stringify({ key: key, value: value }),
                keepalive: true
            }).catch(function () { });
        } catch (e) { }
    }

    function localStoreValue(key) {
        var raw = localStorage.getItem(STORE_KEYS[key]);
        if (raw === null) return undefined;
        try { return JSON.parse(raw); } catch (e) { return raw; }
    }

    /** 启动时拉取手机端设置；拉不到就完全沿用本地缓存，不阻塞进入页面。 */
    function hydrateStore() {
        var request = fetch(withToken(STORE), { cache: 'no-store' })
                .then(function (res) { return res.ok ? res.json() : null; })
                .then(function (data) {
                    var remote = data && data.data;
                    var hasRemote = false;
                    if (remote && typeof remote === 'object') {
                        Object.keys(STORE_KEYS).forEach(function (key) {
                            if (remote[key] === undefined || remote[key] === null) return;
                            hasRemote = true;
                            var value = remote[key];
                            var text = typeof value === 'string' ? value : JSON.stringify(value);
                            try { localStorage.setItem(STORE_KEYS[key], text); } catch (e) { }
                        });
                    }
                    if (!hasRemote) {
                        // 手机端还没有这个令牌的数据：把浏览器现有设置迁上去。
                        Object.keys(STORE_KEYS).forEach(function (key) {
                            var value = localStoreValue(key);
                            if (value !== undefined) pushStore(key, value);
                        });
                    }
                })
                .catch(function () { });
        return Promise.race([request, new Promise(function (resolve) { setTimeout(resolve, 1600); })]);
    }

    function libraryHasBadText(list) {
        return (list || []).some(function (one) {
            try { return /\uFFFD/.test(JSON.stringify(one)); } catch (e) { return false; }
        });
    }

    /** 从手机端拉取历史/收藏；手机端为空时把浏览器里的旧记录迁过去。 */
    function pullLibrary(kind) {
        return fetch(withToken('/webplayer/library?kind=' + encodeURIComponent(kind)), { cache: 'no-store' })
                .then(function (res) { return res.ok ? res.json() : null; })
                .then(function (data) {
                    var local = libraryItems(kind);
                    if (!data || !Array.isArray(data.list)) return local;
                    // 修复前的旧版本把中文按 ASCII 解码，服务端可能已经是乱码；
                    // 浏览器里如果还有正常记录，以本地为准并写回去，避免坏数据覆盖好数据。
                    if (data.list.length && libraryHasBadText(data.list) && local.length && !libraryHasBadText(local)) {
                        pushLibrary(kind, local);
                        return local;
                    }
                    if (data.list.length) {
                        try { localStorage.setItem('webplayer.' + kind, JSON.stringify(data.list)); } catch (e) { }
                        return data.list;
                    }
                    if (local.length) pushLibrary(kind, local);
                    return local;
                })
                .catch(function () { return libraryItems(kind); });
    }

    function itemRecord(item, extra) {
        var vodId = item && (item.vod_id || item.__id);
        if (!vodId) return null;
        var record = {
            vod_id: String(vodId), vod_name: item.vod_name || '', vod_pic: item.vod_pic || '',
            vod_remarks: item.vod_remarks || '', type_name: item.type_name || '', __site: item.__site || state.site,
            time: Date.now(), position: 0, duration: 0, groupFlag: '', epIndex: 0, epName: ''
        };
        if (extra) for (var k in extra) if (extra[k] !== undefined && extra[k] !== null) record[k] = extra[k];
        return record;
    }

    /** 每部剧自己的片头/片尾，存在历史记录里；换剧就换一组，不跟设置走。 */
    function historyRecordOf(item) {
        if (!item || !item.vod_id) return null;
        var site = item.__site || state.site;
        var list = libraryItems('history');
        for (var i = 0; i < list.length; i++) {
            if (list[i].vod_id === item.vod_id && list[i].__site === site) return list[i];
        }
        return null;
    }

    function seriesTiming(item) {
        var record = historyRecordOf(item);
        var intro = record ? Number(record.introSeconds) : NaN;
        var outro = record ? Number(record.outroSeconds) : NaN;
        if (!isFinite(intro)) intro = Number(item && item.__introSeconds) || 0;
        if (!isFinite(outro)) outro = Number(item && item.__outroSeconds) || 0;
        return { intro: Math.max(0, intro), outro: Math.max(0, outro) };
    }

    function rememberHistory(item, extra) {
        var record = itemRecord(item, extra);
        if (!record) return;
        var list = libraryItems('history');
        for (var i = 0; i < list.length; i++) {
            if (list[i].vod_id === record.vod_id && list[i].__site === record.__site) {
                // 更新进度/切集时不能把已设的片头片尾冲掉。
                if (record.introSeconds === undefined && list[i].introSeconds !== undefined) record.introSeconds = list[i].introSeconds;
                if (record.outroSeconds === undefined && list[i].outroSeconds !== undefined) record.outroSeconds = list[i].outroSeconds;
                list.splice(i, 1);
                break;
            }
        }
        list.unshift(record);
        saveLibrary('history', list.slice(0, 200));
    }

    function saveSeriesTiming(kind) {
        var view = topView();
        if (!view || view.view !== 'play' || view.liveCtx || !view.item) return;
        var current = el.video.currentTime || 0;
        var total = el.video.duration;
        var list = libraryItems('history');
        var record = historyRecordOf(view.item);
        if (!record) {
            record = itemRecord(view.item, { position: current, duration: isFinite(total) && total > 0 ? total : 0 });
            if (!record) return;
            list.unshift(record);
        }
        var value = 0;
        if (kind === 'intro') {
            value = Math.round(current);
            record.introSeconds = value;
            view.introSeconds = value;
            state.introSeconds = value;
        } else {
            value = isFinite(total) && total > 0 ? Math.round(Math.max(0, total - current)) : 0;
            record.outroSeconds = value;
            view.outroSeconds = value;
            state.outroSeconds = value;
        }
        view.item.__introSeconds = Number(record.introSeconds) || 0;
        view.item.__outroSeconds = Number(record.outroSeconds) || 0;
        saveLibrary('history', list);
        showBanner(kind === 'intro' ? ('片头已设为 ' + fmt(value)) : ('片尾已设为最后 ' + fmt(value)));
        updateTimingButtons();
    }

    /** 按钮直接显示本剧已设置的时间，点过之后不用再打开设置确认。 */
    function updateTimingButtons() {
        var view = topView();
        var intro = view && view.view === 'play' ? Number(view.introSeconds) || 0 : 0;
        var outro = view && view.view === 'play' ? Number(view.outroSeconds) || 0 : 0;
        if (el.btnIntro) el.btnIntro.textContent = intro > 0 ? ('片头 ' + fmt(intro)) : '片头';
        if (el.btnOutro) el.btnOutro.textContent = outro > 0 ? ('片尾 ' + fmt(outro)) : '片尾';
    }

    /** 播放中把进度写回同一条历史，不改变历史排序，也不刷整页。 */
    var lastHistorySave = 0;
    function updateHistoryProgress(force) {
        var view = topView();
        if (!view || view.view !== 'play' || !view.item || view.liveCtx) return;
        var current = el.video.currentTime || 0;
        var total = el.video.duration;
        if (!current && !force) return;
        var now = Date.now();
        if (!force && now - lastHistorySave < 5000) return;
        lastHistorySave = now;
        var record = itemRecord(view.item, {
            position: current, duration: isFinite(total) && total > 0 ? total : 0,
            groupFlag: view.group && view.group.flag || '', epIndex: view.index || 0,
            epName: view.ep && view.ep.name || view.title || '',
            __webhome: view.item.__webhome,
            __pageUrl: view.ep && view.ep.pageUrl || view.item.__pageUrl || '',
            __mediaUrl: view.ep && view.ep.mediaUrl || view.target || '',
            __headerKey: view.headerKey || (view.ep && view.ep.headerKey) || ''
        });
        if (!record) return;
        var list = libraryItems('history');
        var found = false;
        for (var i = 0; i < list.length; i++) {
            if (list[i].vod_id === record.vod_id && list[i].__site === record.__site) {
                record.time = list[i].time || Date.now();
                list[i] = record;
                found = true;
                break;
            }
        }
        if (found) saveLibrary('history', list);
    }

    function openLibrary(kind) {
        hideWebHomeOverlay();
        busy(true);
        pullLibrary(kind).then(function (list) {
            busy(false);
            if (!list.length) { showBanner(kind === 'history' ? '还没有播放历史' : '还没有收藏'); return; }
            pushView({ view: 'library', kind: kind, items: list });
            applyView();
        }).catch(function () { busy(false); });
    }

    function renderLibrary(view) {
        closePlayer();
        el.detail.hidden = true;
        el.pager.hidden = true;
        el.cats.hidden = false;
        el.filters.hidden = true;
        el.grid.hidden = false;
        el.cats.innerHTML = '';
        var clear = document.createElement('button');
        clear.className = 'chip';
        clear.textContent = view.kind === 'history' ? '清空历史' : '清空收藏';
        clear.onclick = function () {
            if (!window.confirm(clear.textContent + '？')) return;
            saveLibrary(view.kind, [], function () { showBanner('已清空'); history.back(); });
        };
        el.cats.appendChild(clear);
        el.grid.className = 'grid portrait';
        el.grid.style.setProperty('--ratio', '0.75');
        el.grid.innerHTML = '';
        view.items.forEach(function (item, index) {
            var card = document.createElement('div');
            card.className = 'card';
            if (item.vod_pic) {
                var img = document.createElement('img');
                img.src = imgUrl(item.vod_pic);
                card.appendChild(img);
            }
            var name = document.createElement('p');
            name.className = 'card-name';
            name.textContent = item.vod_name || '未命名';
            card.appendChild(name);
            var remark = document.createElement('p');
            remark.className = 'card-remark';
            var progress = view.kind === 'history' && item.position > 0
                    ? (item.epName ? item.epName + ' · ' : '') + '看到 ' + fmt(item.position)
                    + (item.duration ? ' / ' + fmt(item.duration) : '')
                    : '';
            remark.textContent = progress || item.vod_remarks || item.type_name || '';
            card.appendChild(remark);
            card.onclick = function () {
                // WebHome 历史记录用的是首页源，不能直接拿播放包里的 inline id 起播；
                // 先回到详情，再由详情里的剧集入口播放，跟 App WebHome 走同一条链路。
                if (view.kind === 'history' && item.__webhome) {
                    openWebHomeDetail(item);
                    return;
                }
                if (view.kind === 'history') resumeHistory(item);
                else openDetail(item.vod_id, item.__site);
            };
            var del = document.createElement('button');
            del.className = 'card-del';
            del.textContent = '删除';
            del.onclick = function (ev) {
                ev.stopPropagation();
                var list = libraryItems(view.kind).filter(function (one) { return !(one.vod_id === item.vod_id && one.__site === item.__site); });
                saveLibrary(view.kind, list);
                view.items = list;
                if (!list.length) history.back(); else renderLibrary(view);
            };
            card.appendChild(del);
            el.grid.appendChild(card);
        });
    }

    /* ---------------- 书架：读手机端书架，按章取正文 / 图片 ---------------- */

    /** 当前正在读的那一章：上一章/下一章按钮与章节下拉都按它算。 */
    var readView = null;

    function openBooks() {
        hideWebHomeOverlay();
        busy(true);
        fetch(withToken('/webplayer/books'), { cache: 'no-store' })
                .then(function (res) { return res.ok ? res.json() : null; })
                .then(function (data) {
                    busy(false);
                    var items = (data && data.list) || [];
                    if (!items.length) { showBanner('手机端书架是空的，先在 App 里导入或收藏一本书'); return; }
                    pushView({ view: 'books', items: items });
                    applyView();
                })
                .catch(function () { busy(false); showBanner('书架读取失败'); });
    }

    var BOOK_SOURCE = { local: '本地', legado: '书源', site: '站源' };

    function bookSourceLabel(type) {
        return BOOK_SOURCE[type || 'local'] || '本地';
    }

    function bookMatchesSource(item, source) {
        if (!source) return true;
        return (item.type || 'local') === source;
    }

    function renderBooks(view) {
        closePlayer();
        el.reader.hidden = true;
        el.detail.hidden = true;
        el.pager.hidden = true;
        el.cats.hidden = false;
        el.filters.hidden = true;
        el.grid.hidden = false;
        el.cats.innerHTML = '';
        el.grid.className = 'grid portrait';
        el.grid.style.setProperty('--ratio', '0.75');
        el.grid.innerHTML = '';
        view.source = view.source || '';
        // 来源筛选：书架里几千本时，先按「本地 / 书源 / 站源」筛一遍再翻。
        [['', '全部'], ['local', '本地'], ['legado', '书源'], ['site', '站源']].forEach(function (pair) {
            var chip = document.createElement('button');
            chip.className = 'chip' + (view.source === pair[0] ? ' on' : '');
            chip.type = 'button';
            chip.textContent = pair[1];
            chip.onclick = function () {
                if (view.source === pair[0]) return;
                view.source = pair[0];
                renderBooks(view);
            };
            el.cats.appendChild(chip);
        });
        var items = (view.items || []).filter(function (item) { return bookMatchesSource(item, view.source); });
        var crumb = document.createElement('span');
        crumb.className = 'crumb';
        crumb.textContent = '共 ' + (view.items || []).length + ' 本' + (view.source ? '，' + bookSourceLabel(view.source) + ' ' + items.length + ' 本' : '');
        el.cats.appendChild(crumb);
        view.visible = items;
        view.shown = 0;
        view.batchDone = false;
        appendBookBatch(view, 60);
        bindBookScroll(view);
    }

    /** 分批往网格里塞卡片：几千本一次性挂封面会把页面拖死，滚到底再续下一批。 */
    function appendBookBatch(view, size) {
        var items = view.visible || [];
        var end = Math.min(items.length, (view.shown || 0) + size);
        for (var i = view.shown || 0; i < end; i++) el.grid.appendChild(bookCard(view, items[i]));
        view.shown = end;
        view.batchDone = end >= items.length;
    }

    function bindBookScroll(view) {
        if (view.scrollBound) return;
        view.scrollBound = true;
        window.addEventListener('scroll', function () {
            if (topView() !== view || view.view !== 'books' || view.batchDone) return;
            var scrolled = window.scrollY + window.innerHeight;
            if (scrolled >= document.documentElement.scrollHeight - 400) appendBookBatch(view, 60);
        }, { passive: true });
    }

    function bookCard(view, item) {
        var card = document.createElement('div');
        card.className = 'card';
        if (item.cover) {
            var img = document.createElement('img');
            img.src = imgUrl(item.cover);
            img.loading = 'lazy';
            card.appendChild(img);
        }
        // 不再往卡片上贴来源角标：它会压住书名（无封面的卡片还压住正文首行）。
        // 来源用顶部筛选 chips 区分，卡片只显示书名/作者/进度。
        var name = document.createElement('p');
        name.className = 'card-name';
        name.textContent = item.title || '未命名';
        card.appendChild(name);
        var remark = document.createElement('p');
        remark.className = 'card-remark';
        var total = Number(item.chapters) || 0;
        // 优先用这个令牌自己的阅读进度（resume），没有时才退回 App 书架里的进度。
        var at = Number(item.resume != null ? item.resume : item.chapter) || 0;
        var progress = total ? '看到 ' + Math.min(total, at + 1) + ' / ' + total : '';
        remark.textContent = [item.author, progress].filter(Boolean).join(' · ');
        card.appendChild(remark);
        card.onclick = function () { openBook(item, at); };
        return card;
    }

    function openBook(item, chapter) {
        if (!item || !item.id) return;
        pushView({ view: 'read', id: item.id, title: item.title || '', chapter: Math.max(0, chapter || 0) });
        applyView();
    }

    /* ---------- 阅读页的章内滚动位置 ---------- */

    // 会话内缓存（站源阅读没有书 id 时只靠它）+ 服务端按令牌持久化（书架里的书重开也能接着读）。
    var readScrollCache = {};
    var readScrollTimer = 0;
    var readScrollBound = false;

    function readKey(view) {
        if (!view) return '';
        return (view.id || ('site:' + (view.siteKey || ''))) + '#' + (Number(view.chapter) || 0);
    }

    function readBodyPercent() {
        var body = el.readBody;
        if (!body) return 0;
        var max = body.scrollHeight - body.clientHeight;
        if (max <= 0) return 0;
        return Math.min(1, Math.max(0, body.scrollTop / max));
    }

    function applyReadScroll(percent) {
        var body = el.readBody;
        if (!body) return;
        var value = Math.min(1, Math.max(0, Number(percent) || 0));
        body.scrollTop = value * Math.max(0, body.scrollHeight - body.clientHeight);
    }

    /** 记录当前滚动位置：先写本地缓存，节流后再提交给手机端。 */
    function trackReadScroll() {
        if (readScrollBound) return;
        readScrollBound = true;
        el.readBody.addEventListener('scroll', function () {
            if (!readView) return;
            var percent = readBodyPercent();
            readScrollCache[readKey(readView)] = percent;
            if (readScrollTimer) return;
            readScrollTimer = setTimeout(function () {
                readScrollTimer = 0;
                flushReadScroll(false);
            }, 1200);
        }, { passive: true });
    }

    function flushReadScroll(immediate) {
        if (!readView) return;
        var percent = readBodyPercent();
        readScrollCache[readKey(readView)] = percent;
        // 站源阅读（view.eps）没有书 id，只在本次会话里记，服务端不存。
        if (!readView.id) return;
        request('/webplayer/progress', {
            id: readView.id,
            chapter: Number(readView.chapter) || 0,
            scroll: percent
        }, 8000).catch(function () { });
    }

    /** 回到同一章时接着上次的位置读；图片章不做恢复。 */
    function restoreReadScroll(view, data) {
        var percent = Number(data && data.scroll) || readScrollCache[readKey(view)] || 0;
        if (percent <= 0) return;
        applyReadScroll(percent);
        // 正文分页/图片懒加载会改变高度，稍后再校一次。
        setTimeout(function () { applyReadScroll(percent); }, 400);
    }

    function renderReader(view) {
        closePlayer();
        readView = view;
        el.detail.hidden = true;
        el.grid.hidden = true;
        el.pager.hidden = true;
        el.cats.hidden = true;
        el.filters.hidden = true;
        el.reader.hidden = false;
        el.readTitle.textContent = view.title || '';
        trackReadScroll();
        // 默认按小说显示底部翻章栏；取到内容后若是图集则换成浮动返回按钮。
        el.readFoot.style.display = 'flex';
        el.readBackFloat.style.display = 'none';
        el.readBody.innerHTML = '<div class="empty">正在解析…</div>';
        el.readChapters.innerHTML = '';
        el.readPrev.disabled = true;
        el.readNext.disabled = true;
        busy(true);
        readerRequest(view, Number(view.chapter) || 0)
                .then(function (data) {
                    busy(false);
                    if (!data || data.error) { renderReaderError(data && data.error); return; }
                    renderChapter(view, data);
                })
                .catch(function (e) { busy(false); renderReaderError((e && e.message) || '章节读取失败'); });
    }

    /** 一章的内容请求：书架里的书按书 id + 章号，直接浏览站源时按线路的集地址。 */
    function readerRequest(view, chapter) {
        if (view.eps) {
            var ep = view.eps[chapter] || {};
            return request('/webplayer/read', {
                key: view.siteKey || '', flag: view.flag || '',
                url: ep.url || '', title: ep.name || ''
            }, 30000);
        }
        return request('/webplayer/book', { id: view.id, chapter: chapter }, 30000);
    }

    function renderReaderError(message) {
        el.readFoot.style.display = 'flex';
        el.readBackFloat.style.display = 'none';
        el.readBody.innerHTML = '';
        var box = document.createElement('div');
        box.className = 'empty';
        box.textContent = message || '这一章读不出来';
        el.readBody.appendChild(box);
        el.readPrev.disabled = true;
        el.readNext.disabled = true;
    }

    function renderChapter(view, data) {
        var total, names;
        if (view.eps) {
            // 站源阅读：章节就是这条线路的集数，正文由服务端按集地址现场解析
            view.chapter = Number(view.chapter) || 0;
            total = view.eps.length;
            names = view.eps.map(function (ep, i) { return (ep && ep.name) ? ep.name : ('第 ' + (i + 1) + ' 集'); });
        } else {
            view.chapter = Number(data.current) || 0;
            total = Number(data.total) || 1;
            names = data.chapters || [];
        }
        if (data.title) view.title = data.title;
        el.readTitle.textContent = view.title || '';
        el.readPrev.disabled = view.chapter <= 0;
        el.readNext.disabled = view.chapter >= total - 1;
        el.readChapters.innerHTML = '';
        names.forEach(function (name, index) {
            var option = document.createElement('option');
            option.value = String(index);
            option.textContent = name;
            if (index === view.chapter) option.selected = true;
            el.readChapters.appendChild(option);
        });
        el.readBody.innerHTML = '';
        var head = document.createElement('div');
        head.className = 'read-chapter';
        head.textContent = (data.chapterTitle || '') + '　' + (view.chapter + 1) + ' / ' + total;
        el.readBody.appendChild(head);
        if (data.kind === 'pics') {
            // 图集/漫画没有“上一章/下一章”的概念，底部那一行整条收掉，只留一个浮动返回。
            el.readFoot.style.display = 'none';
            el.readBackFloat.style.display = 'inline-block';
            var images = data.images || [];
            if (!images.length) { renderReaderError('这一章没有图片'); return; }
            var wrap = document.createElement('div');
            wrap.className = 'read-images';
            images.forEach(function (one, index) {
                var img = document.createElement('img');
                img.src = bookImageUrl(one);
                img.loading = 'lazy';
                img.alt = '第 ' + (index + 1) + ' 张';
                wrap.appendChild(img);
            });
            el.readBody.appendChild(wrap);
            return;
        }
        var text = String(data.text || '');
        if (!text.trim()) { renderReaderError('这一章没有正文'); return; }
        text.replace(/\r\n|\r/g, '\n').split('\n').forEach(function (line) {
            var value = line.trim();
            if (!value) return;
            var p = document.createElement('p');
            p.className = 'read-p';
            p.textContent = value;
            el.readBody.appendChild(p);
        });
        // 长章节每次重进都从头翻太难受：恢复到上次读到的地方（同章才有值）。
        restoreReadScroll(view, data);
    }

    /** 图片带防盗链头时走 /webplayer/stream 代理，服务端补 Referer / User-Agent。 */
    function bookImageUrl(one) {
        if (!one) return '';
        if (typeof one === 'string') return isHttpUrl(one) ? streamUrl(one) : one;
        return streamUrl(one.u || '', one.h || null);
    }

    function isHttpUrl(value) {
        return /^https?:\/\//i.test(String(value || ''));
    }

    function goChapter(delta) {
        if (!readView || !readView.id) return;
        flushReadScroll(true);
        var next = (Number(readView.chapter) || 0) + delta;
        if (next < 0) return;
        pushView({ view: 'read', id: readView.id, title: readView.title, chapter: next });
        applyView();
    }

    /** 历史卡片直接按上次的线路/集数和进度起播，不再先进详情页。 */
    function resumeHistory(record) {
        if (!record || !record.vod_id) return;
        busy(true);
        api({ key: record.__site, ids: record.vod_id }).then(function (data) {
            var item = (data.list || [])[0];
            if (!item) throw new Error('详情为空');
            item.__site = record.__site;
            item.__introSeconds = Number(record.introSeconds) || 0;
            item.__outroSeconds = Number(record.outroSeconds) || 0;
            var groups = parseEpisodes(item);
            if (!groups.length) throw new Error('该片没有可播放的剧集地址');
            var group = groups.filter(function (one) { return one.flag === record.groupFlag; })[0] || groups[0];
            var index = Number(record.epIndex) || 0;
            if (!group.episodes[index] || (record.epName && group.episodes[index].name !== record.epName)) {
                index = 0;
                for (var i = 0; i < group.episodes.length; i++) {
                    if (group.episodes[i].name === record.epName) { index = i; break; }
                }
            }
            play(item, group, index, { seekTo: record.position, forceFullscreen: true });
        }).catch(function (e) {
            showBanner(e.message || '历史续播失败');
        }).finally(function () { busy(false); });
    }

    /** 没有详情页/线路特征时，用历史里的最后媒体地址构造单集播放视图。 */
    function resumeWebHomeSnapshot(record) {
        if (!record || !record.__mediaUrl) return false;
        var ep = {
            name: record.epName || '播放',
            url: record.__mediaUrl,
            pageUrl: record.__pageUrl || '',
            mediaUrl: record.__mediaUrl,
            headerKey: record.__headerKey || ''
        };
        var group = { flag: record.groupFlag || 'WebHome', episodes: [ep], webhome: true };
        var item = {
            vod_name: record.vod_name || 'WebHome',
            vod_pic: record.vod_pic || '',
            vod_id: record.vod_id || '',
            __webhome: true,
            __webhomeGroups: [group],
            __pageUrl: record.__pageUrl || '',
            __site: record.__site
        };
        play(item, group, 0, {
            seekTo: Number(record.position) || 0,
            forceFullscreen: true
        });
        showBanner('已按上次媒体地址续播');
        return true;
    }

    /**
     * WebHome 历史记录不能用 /api 取详情：WebHome 是网页源，没有 /vod/api 的详情接口。
     * 记录里保存了最后一次播放页，回到该播放页跑一次 App WebHome 嗅探，用返回的剧集重建详情。
     */
    function openWebHomeDetail(record) {
        if (!record) return;
        // WebHome 页面没有详情页、也没有线路特征时，重新提取剧集必然失败；
        // 这时直接用历史里保存的最终媒体地址按原进度续播。
        if (!record.__pageUrl) {
            if (resumeWebHomeSnapshot(record)) return;
            showBanner('这条 WebHome 历史缺少播放页或媒体地址，请在 WebHome 里重新打开该片一次');
            return;
        }
        busy(true);
        var params = { u: record.__pageUrl, site: record.__site };
        if (state.configKey) params.configKey = state.configKey;
        // 历史续播必须用“剧集”按钮的 HTML 提取，不能再用 /sniff：
        // /sniff 只返回当前播放页的一集，历史里的多集线路会被压成单集。
        // 剧集/单集在服务端已有时限（按站点取：海阔源 130 秒，其它 40 秒），前端不再自己掐：
        // 前端 abort 只会让用户看到失败，而后端其实已经跑完并把结果丢掉了。
        request(EPISODES, params, 0).then(function (data) {
            var payload = data && data.play;
            if (!payload) throw new Error('没有拿到 WebHome 剧集数据');
            var groups = (payload.flags || []).map(function (flag, i) {
                var episodes = (flag.episodes || []).map(function (ep) {
                    return {
                        name: ep.name || ('第' + (i + 1) + '集'),
                        url: ep.pageUrl || ep.mediaUrl || '',
                        pageUrl: ep.pageUrl || '',
                        mediaUrl: ep.mediaUrl || '',
                        headerKey: ep.headerKey || ''
                    };
                }).filter(function (ep) { return ep.pageUrl || ep.mediaUrl; });
                return episodes.length ? { flag: flag.name || ('线路' + (i + 1)), episodes: episodes, webhome: true } : null;
            }).filter(Boolean);
            if (!groups.length) throw new Error('该片没有可播放的剧集地址');
            var item = {
                vod_name: payload.name || record.vod_name || 'WebHome',
                __introSeconds: Number(record.introSeconds) || 0,
                __outroSeconds: Number(record.outroSeconds) || 0,
                vod_pic: payload.pic || record.vod_pic || '',
                vod_id: record.vod_id || '',
                __webhome: true,
                __webhomeGroups: groups,
                __pageUrl: payload.pageUrl || record.__pageUrl,
                __site: record.__site,
                __resumeMediaUrl: record.__mediaUrl || '',
                __resumeHeaderKey: record.__headerKey || '',
                __resumeEpIndex: Number(record.epIndex) || 0,
                __resumeEpName: record.epName || '',
                __resumePageUrl: record.__pageUrl || ''
            };
            pushView({ view: 'detail', site: record.__site, item: item });
            renderDetail(item);
            var group = groups.filter(function (one) { return one.flag === record.groupFlag; })[0] || groups[0];
            var index = Number(record.epIndex) || 0;
            if (!group.episodes[index] || (record.epName && group.episodes[index].name !== record.epName)) {
                index = 0;
                for (var i = 0; i < group.episodes.length; i++) {
                    if (group.episodes[i].name === record.epName) { index = i; break; }
                }
            }
            play(item, group, index, { seekTo: Number(record.position) || 0, forceFullscreen: true });
        }).catch(function (e) {
            if (resumeWebHomeSnapshot(record)) return;
            showBanner(e.message || 'WebHome 历史加载失败');
        }).finally(function () { busy(false); });
    }

    /* ---------------- 基础工具 ---------------- */

    function log() {
        var args = [].slice.call(arguments);
        var text = args.map(function (v) { return String(v); }).join(' ');
        try { console.log.apply(console, ['[webplayer]'].concat(args)); } catch (e) { }
        // 浏览器控制台用户拿不到；关键失败同时发到手机端日志端点，方便一次性排查。
        // 编码证据（hls codecs / video none）必须在内，否则判断“是不是 HEVC”永远没有实据。
        if (/hls error|hls codecs|video none|video check|mse recover|switch native|switch line|frag loaded|stage fixed|probe failed|watchdog|fallback|video error|web resolve failed|codec block|decode dead/i.test(text)) remoteLog(text);
    }

    function remoteLog(message) {
        try {
            var text = String(message || '').replace(/[\r\n]+/g, ' ').slice(0, 1500);
            if (!text) return;
            fetch(withToken('/webplayer/log?m=' + encodeURIComponent(text)), { cache: 'no-store', keepalive: true }).catch(function () { });
        } catch (e) { }
    }

    function diagUrl(url) {
        return String(url || '').replace(/([?&](?:k|h)=)[^&]*/g, '$1***').slice(0, 160);
    }

    function showBanner(text, sticky, kind) {
        state.bannerKind = text ? (kind || '') : '';
        el.banner.textContent = text || '';
        el.banner.hidden = !text;
        if (text && !sticky) setTimeout(function () {
            if (el.banner.textContent === text) hideBanner();
        }, 6000);
    }

    /** kind 只清指定类型，避免播放成功时误清“线路失败”等另一条提示。 */
    function hideBanner(kind) {
        if (kind && state.bannerKind !== kind) return;
        state.bannerKind = '';
        el.banner.hidden = true;
        el.banner.textContent = '';
    }

    /** 短提示：成功类反馈只闪现一下，不占用底部提示位。 */
    function showQuickBanner(text) {
        showBanner(text);
        setTimeout(function () {
            if (el.banner.textContent === text) hideBanner();
        }, 1200);
    }

    function busy(on) {
        // 海阔视图是 iframe 里的 hiker-view，它自己有居中转圈（页面里的 #loading）：
        // 父页面此时再叠一个圈，屏幕上就是两个圈。父页面的圈只管它自己发起的请求。
        if (on && hikerVisible()) return;
        el.loading.hidden = !on;
    }

    function withToken(url) {
        if (!TOKEN) return url;
        return url + (url.indexOf('?') >= 0 ? '&' : '?') + 'k=' + encodeURIComponent(TOKEN);
    }

    /** 把参数拼成查询串，空值跳过（用于 api、探测、m3u 一处规则）。 */
    function qs(params) {
        return Object.keys(params).map(function (key) {
            var value = params[key];
            if (value === undefined || value === null || value === '') return '';
            return encodeURIComponent(key) + '=' + encodeURIComponent(value);
        }).filter(Boolean).join('&');
    }

    function api(params) {
        params = params || {};
        // 网页端自选接口时，后续请求都带 configKey：网关按该配置解析，不切换手机端当前源。
        if (state.configKey && !params.configKey) params.configKey = state.configKey;
        // 站源解析（首页/分类/详情/搜索/播放包）不给前端超时：站点本身慢，12 秒掐断后用户只能再点一次，
        // 等于对同一站点连发两遍请求，慢站和解封风险都是这样来的。等它返回，真正断网时 fetch 自己会失败。
        return request(API, params, 0);
    }

    function request(path, params, timeout) {
        var query = qs(params);
        var url = withToken(path + (query ? '?' + query : ''));
        log('api', query);
        // 请求必须能失败：没有超时的时候，手机端一旦卡住，页面就是一个永远的转圈和「点啥都没反应」。
        var controller = typeof AbortController !== 'undefined' ? new AbortController() : null;
        // timeout 传 0 表示不设超时：站源解析这种要靠外站响应的请求等到底，别在半路掐断再重发。
        var wait = timeout === 0 ? 0 : (timeout || 12000);
        var timer = controller && wait > 0 ? setTimeout(function () { controller.abort(); }, wait) : null;
        var init = { credentials: 'same-origin' };
        if (controller) init.signal = controller.signal;
        return fetch(url, init).then(function (res) {
            if (timer) clearTimeout(timer);
            if (res.status === 401) throw new Error('令牌无效，请在手机端重新复制链接');
            var status = res.status;
            return res.text().then(function (text) {
                if (status === 204) return null;
                var data;
                try {
                    data = JSON.parse(text);
                } catch (e) {
                    // 后端异常时可能是纯文本/HTML；把状态码和开头内容带给用户，别一律说“非 JSON”。
                    var brief = String(text || '').replace(/\s+/g, ' ').trim().slice(0, 120);
                    throw new Error('服务返回 HTTP ' + status + (brief ? '：' + brief : '：空响应'));
                }
                if (data && data.error) throw new Error(data.error);
                if (!res.ok) throw new Error('服务返回 HTTP ' + status);
                return data;
            });
        }).catch(function (e) {
            if (timer) clearTimeout(timer);
            var message = e && e.name === 'AbortError'
                ? '手机端 ' + Math.round(wait / 1000) + ' 秒没有响应（服务可能没运行或解析太慢）'
                : (e && e.message) || String(e);
            remoteLog('request failed ' + path + ' ' + message);
            if (e && e.name === 'AbortError') throw new Error(message);
            throw e;
        });
    }

    /** 封面：站内代理地址才带令牌；站外 http 图片原样加载，绝不把令牌带给第三方。 */
    function imgUrl(pic) {
        if (!pic) return '';
        return pic.charAt(0) === '/' ? withToken(pic) : pic;
    }

    /* ---------------- 手机端 WebHome 推送 ---------------- */

    var pushTimer = null;
    var pushBusy = false;
    var pushStopped = false;
    var pushStartedAt = 0;

    /**
     * 播放包只接收、不解析：当前集有 mediaUrl 就直接起播；其他集只有 pageUrl，
     * 点中时再让手机端 WebView 解析。这样浏览器不需要跑站点 JS，也不暴露 Cookie。
     */
    function startPlayQueue() {
        pushStartedAt = Date.now();
        state.pushRev = Number(localStorage.getItem('webplayer.playRev')) || 0;
        pollPlayQueue();
    }

    function pollPlayQueue() {
        if (pushBusy) return;
        pushBusy = true;
        var controller = typeof AbortController !== 'undefined' ? new AbortController() : null;
        var timer = controller ? setTimeout(function () { controller.abort(); }, 30000) : null;
        var init = { credentials: 'same-origin', cache: 'no-store' };
        if (controller) init.signal = controller.signal;
        fetch(withToken(PLAY + '?since=' + encodeURIComponent(state.pushRev)), init).then(function (res) {
            if (res.status === 204) return null;
            if (res.status === 401) throw new Error('令牌无效，请在手机端重新复制链接');
            return res.text().then(function (text) {
                var data;
                try { data = JSON.parse(text); } catch (e) { throw new Error('推送服务返回了非 JSON 内容'); }
                if (data && data.error) throw new Error(data.error);
                return data;
            });
        }).then(function (data) {
            if (!data || !data.play) return;
            var rev = Number(data.rev) || 0;
            if (rev <= state.pushRev) return;
            state.pushRev = rev;
            try { localStorage.setItem('webplayer.playRev', String(rev)); } catch (e) { }
            // 页面刚打开时不重播很久以前的包；只接受本次打开之后（留 30 秒余量）的推送。
            var ts = Number(data.ts) || 0;
            if (ts && ts < pushStartedAt - 30000) return;
            applyPlayPackage(data.play);
        }).catch(function (e) {
            if (e && e.name === 'AbortError') return;
            if (e && e.message && e.message.indexOf('令牌无效') >= 0) pushStopped = true;
            log('play queue failed', e && e.message);
        }).finally(function () {
            if (timer) clearTimeout(timer);
            pushBusy = false;
            if (!pushStopped) pushTimer = setTimeout(pollPlayQueue, 2000);
        });
    }

    function applyPlayPackage(play) {
        var flags = play && play.flags ? play.flags : [];
        if (!flags.length) return;
        var groups = [];
        flags.forEach(function (flag, i) {
            var episodes = (flag.episodes || []).map(function (ep) {
                return {
                    name: ep.name || ('第' + (i + 1) + '集'),
                    url: ep.mediaUrl || ep.pageUrl || '',
                    mediaUrl: ep.mediaUrl || '',
                    pageUrl: ep.pageUrl || '',
                    headerKey: ep.headerKey || ''
                };
            }).filter(function (ep) { return ep.url || ep.pageUrl; });
            if (episodes.length) groups.push({ flag: flag.name || ('线路' + (i + 1)), episodes: episodes, webhome: true });
        });
        if (!groups.length) return;

        var flagIndex = Math.max(0, Math.min(Number(play.currentFlag) || 0, groups.length - 1));
        var group = groups[flagIndex];
        var index = Math.max(0, Math.min(Number(play.currentIndex) || 0, group.episodes.length - 1));
        // 播放包只允许当前集带直链。其他集即使被后端误挂了 mediaUrl，
        // 也必须清掉，点它们才会走 /episode，避免所有剧集都播第一集。
        groups.forEach(function (g, gi) {
            (g.episodes || []).forEach(function (ep, ei) {
                if (gi !== flagIndex || ei !== index) {
                    ep.mediaUrl = '';
                    ep.url = ep.pageUrl || ep.url || '';
                }
            });
        });
        var item = {
            vod_name: play.name || 'WebHome',
            vod_pic: play.pic || '',
            vod_id: play.id || '',
            __webhome: true,
            __webhomeGroups: groups,
            __pageUrl: play.pageUrl || group.episodes[index].pageUrl || '',
            __site: state.webhome ? state.webhome.site : state.site
        };
        var ep = group.episodes[index];
        if (ep.mediaUrl && !matchesMediaFilter(ep.mediaUrl, webhomeMediaFilter())) {
            ep.mediaUrl = '';
            ep.url = ep.pageUrl || ep.url;
        }
        var view = {
            view: 'play', webhome: true, pendingOpen: true,
            item: item, group: group, index: index, ep: ep,
            target: ep.mediaUrl || play.currentUrl || '',
            headerKey: ep.headerKey || play.headerKey || '',
            headers: {}, drm: null,
            title: ep.name || '', fullTitle: (item.vod_name || '') + (ep.name ? ' - ' + ep.name : '')
        };
        if (play.mediaList && play.mediaList.length && state.webhome) state.webhome.mediaList = play.mediaList;
        showBanner('已接收手机端推送：' + (play.name || 'WebHome'));
        if (view.target) {
            view.pendingOpen = false;
            finishPushedPackage(view);
        } else {
            openWebHomeEpisode(view, index, true);
        }
    }

    /** 推送的播放页替换当前播放页，不继续压栈，避免返回键要按很多次。 */
    function finishPushedPackage(view) {
        resetAutoFullscreen();
        var timing = seriesTiming(view.item);
        if (!view.introSeconds) view.introSeconds = timing.intro;
        if (!view.outroSeconds) view.outroSeconds = timing.outro;
        updateTimingButtons();
        // WebHome 播放包不会经过普通 play() 的 history 写入，必须在这里补一条，
        // 否则历史页只有站源播放，网页 WebHome 播放完全不可见。
        rememberHistory(view.item, {
            position: Number(view.seekTo) || 0, duration: 0,
            groupFlag: view.group && view.group.flag || '',
            epIndex: view.index || 0, epName: view.ep && view.ep.name || '',
            __webhome: true,
            __pageUrl: view.ep && view.ep.pageUrl || view.item.__pageUrl || '',
            __mediaUrl: view.ep && view.ep.mediaUrl || view.target || '',
            __headerKey: view.headerKey || (view.ep && view.ep.headerKey) || ''
        });
        var top = topView();
        if (top && top.view === 'play') {
            stack[stack.length - 1] = view;
            openPlayerFrom(view);
        } else {
            pushView(view);
            applyView();
        }
        if (settings && settings.autoFullscreen) autoFullscreen();
    }

    function canResumeFromSnapshot(view, index, ep) {
        if (!view || !view.item || !view.item.__resumeMediaUrl) return false;
        if (Number(view.item.__resumeEpIndex) !== Number(index)) return false;
        var resumePage = view.item.__resumePageUrl || '';
        var resumeName = view.item.__resumeEpName || '';
        return !resumePage || !ep || !ep.pageUrl || ep.pageUrl === resumePage
                || (resumeName && ep.name === resumeName);
    }

    function useResumeSnapshot(view, index, ep, openAfter) {
        if (!canResumeFromSnapshot(view, index, ep)) return false;
        ep.mediaUrl = view.item.__resumeMediaUrl;
        ep.headerKey = view.item.__resumeHeaderKey || ep.headerKey || '';
        setWebHomeEpisode(view, index, ep.mediaUrl, ep.headerKey);
        if (openAfter) finishPushedPackage(view);
        else {
            view.pendingOpen = false;
            startVideo(view);
            if (settings && settings.autoFullscreen) autoFullscreen();
        }
        return true;
    }

    /** 当前集只有 pageUrl：把解析交给手机端，前端只拿最终地址。 */
    function openWebHomeEpisode(view, index, openAfter) {
        var group = view.group;
        var ep = group && group.episodes ? group.episodes[index] : null;
        if (!ep) return;
        if (ep.mediaUrl) {
            setWebHomeEpisode(view, index, ep.mediaUrl, ep.headerKey || view.headerKey || '');
            if (openAfter) finishPushedPackage(view);
            else {
                view.pendingOpen = false;
                startVideo(view);
                if (settings && settings.autoFullscreen) autoFullscreen();
            }
            return;
        }
        if (!ep.pageUrl) {
            if (useResumeSnapshot(view, index, ep, openAfter)) {
                showBanner('已按上次媒体地址续播');
                return;
            }
            tip('这一集没有可解析的播放页地址');
            return;
        }
        busy(true);
        var siteKey = view.item && view.item.__site || (state.webhome ? state.webhome.site : state.site);
        var params = { u: ep.pageUrl, site: siteKey, filter: webhomeMediaFilter() };
        if (state.configKey) params.configKey = state.configKey;
        request(EPISODE, params, 0).then(function (data) {
            if (!data || !data.url) throw new Error('手机端没有返回媒体地址');
            if (!matchesMediaFilter(data.url, webhomeMediaFilter())) {
                throw new Error('这一集没有匹配关键词“' + (webhomeMediaFilter() || '不限') + '”的媒体');
            }
            ep.mediaUrl = data.url;
            if (data.headerKey) ep.headerKey = data.headerKey;
            setWebHomeEpisode(view, index, data.url, ep.headerKey || '');
            if (openAfter) finishPushedPackage(view);
            else {
                view.pendingOpen = false;
                startVideo(view);
                if (settings && settings.autoFullscreen) autoFullscreen();
            }
        }).catch(function (e) {
            if (useResumeSnapshot(view, index, ep, openAfter)) {
                showBanner('已按上次媒体地址续播');
                return;
            }
            showBanner(e.message || '剧集解析失败');
            if (openAfter) {
                tip(e.message || '剧集解析失败');
            }
        }).finally(function () { busy(false); });
    }

    function setWebHomeEpisode(view, index, mediaUrl, headerKey) {
        var ep = view.group.episodes[index];
        view.index = index;
        view.ep = ep;
        view.target = mediaUrl;
        view.headerKey = headerKey || '';
        view.headers = {};
        view.title = ep.name || '';
        view.fullTitle = (view.item.vod_name || '') + (ep.name ? ' - ' + ep.name : '');
        state.index = index;
        state.pendingSeek = 0;
        el.playerTitle.textContent = view.title;
        rememberHistory(view.item, {
            position: 0, duration: 0,
            groupFlag: view.group && view.group.flag || '',
            epIndex: index, epName: ep.name || '',
            __webhome: true,
            __pageUrl: ep.pageUrl || view.item.__pageUrl || '',
            __mediaUrl: mediaUrl || ep.mediaUrl || '',
            __headerKey: headerKey || ep.headerKey || ''
        });
        renderPlayerEpisodes();
        renderEpisodeSheet();
    }

    /** 后端 /livelink 已经给出 /webplayer/stream 代理地址，前端不能再套一层代理。 */
    function isOwnProxy(target) {
        return /\/webplayer\/(stream|cenc|live|file|smbfile)(\?|$)/.test(String(target || ''));
    }

    /** 从本机代理地址里取出上游原始地址，代理失败时用来尝试直链。 */
    function originalTarget(target) {
        if (!isOwnProxy(target)) return target;
        try {
            var value = new URL(target, location.href).searchParams.get('u');
            return value ? decodeURIComponent(value) : '';
        } catch (e) { return ''; }
    }

    function streamUrl(target, headers, headerKey) {
        var url = STREAM + '?u=' + encodeURIComponent(target);
        if (headers && Object.keys(headers).length) url += '&h=' + encodeURIComponent(JSON.stringify(headers));
        else if (headerKey) url += '&hk=' + encodeURIComponent(headerKey);
        return withToken(url);
    }

    /** 直播转封装入口：手机端把 RTP 重封装成 MPEG-TS。 */
    function liveUrl(target, headers, headerKey) {
        var url = '/webplayer/live?u=' + encodeURIComponent(target);
        if (headers && Object.keys(headers).length) url += '&h=' + encodeURIComponent(JSON.stringify(headers));
        else if (headerKey) url += '&hk=' + encodeURIComponent(headerKey);
        return withToken(url);
    }

    function cencUrl(target, headers, key, headerKey) {
        var url = '/webplayer/cenc?u=' + encodeURIComponent(target) + '&key=' + encodeURIComponent(key);
        if (headers && Object.keys(headers).length) url += '&h=' + encodeURIComponent(JSON.stringify(headers));
        else if (headerKey) url += '&hk=' + encodeURIComponent(headerKey);
        return withToken(url);
    }

    function fmt(seconds) {
        seconds = Math.max(0, Math.floor(seconds || 0));
        var h = Math.floor(seconds / 3600);
        var m = Math.floor((seconds % 3600) / 60);
        var s = seconds % 60;
        var mm = (m < 10 ? '0' : '') + m;
        var ss = (s < 10 ? '0' : '') + s;
        return h > 0 ? h + ':' + mm + ':' + ss : m + ':' + ss;
    }

    /* ---------------- 站点与样式 ---------------- */

    function rememberSite(key) {
        localStorage.setItem('webplayer.site', key);
        pushStore('site', key);
    }

    function loadConfig() {
        busy(true);
        var localSite = localStorage.getItem('webplayer.site') || '';
        updateSourceLabel();
        return Promise.all([api({ ac: 'config' }), api({ ac: 'mysite' }).catch(function () { return {}; })])
                .then(function (res) {
            var data = res[0], mine = res[1] || {};
            state.sites = (data.sites || []).filter(function (site) { return site && site.key; });
            if (!state.sites.length) throw new Error('当前没有可用的站点配置');
            var saved = localSite || mine.site || '';
            var site = state.sites.filter(function (item) { return item.key === saved; })[0] || state.sites[0];
            state.site = site.key;
            state.style = site.style || null;
            state.classes = [];
            state.filters = {};
            state.filterValues = {};
            state.titleLines = Number(data.titleLines) || 0;
            updateSiteLabel();
            updateSourceLabel();
            renderSiteList('');
            fillSearchScopes();
            applyStyle();
            applyTitleLines();
            log('sites', state.sites.length, 'current', state.site);
        }).finally(function () { busy(false); });
    }

    /** 站点 style：rect 且 ratio>1 横图，ratio<=1 竖图，list 文字列表。 */
    function applyStyle() {
        var style = state.style || {};
        var type = style.type || 'rect';
        var ratio = Number(style.ratio) > 0 ? Math.min(4, Number(style.ratio)) : 0.75;
        el.grid.classList.remove('portrait', 'land', 'list', 'text-only');
        if (type === 'list') {
            el.grid.classList.add('list');
            el.grid.style.setProperty('--ratio', '0.75');
            return;
        }
        el.grid.classList.add(ratio > 1 ? 'land' : 'portrait');
        el.grid.style.setProperty('--ratio', String(ratio));
    }

    /**
     * 标题行数跟随 App「设置 → 标题行数」：0 表示不限（自然换行），1/2/3 表示固定行数。
     * 网页端没有"设置"入口，用户改 App 设置后重开页面即可生效。
     */
    function applyTitleLines() {
        var lines = state.titleLines;
        var clamp = lines > 0 && lines < 100;
        el.grid.classList.toggle('title-clamp', clamp);
        if (clamp) el.grid.style.setProperty('--title-lines', String(lines));
        else el.grid.style.removeProperty('--title-lines');
    }

    function siteOf(key) {
        return state.sites.filter(function (item) { return item.key === key; })[0] || {};
    }

    /* ---------------- WebHome 页面 ---------------- */

    function isWebHomeSite(site) {
        return !!(site && site.webHome && site.homePage);
    }

    function showWebHomeMsg(text) {
        if (!el.webhomeMsg) return;
        el.webhomeMsg.textContent = text || '';
        el.webhomeMsg.hidden = !text;
    }

    function showWebHomeView() {
        if (!state.webhome) return;
        syncWebhomeMediaFilter();
        el.webhome.hidden = false;
        el.main.hidden = true;
        el.detail.hidden = true;
    }

    /** 海阔视图的显示侧：和 WebHome 共用 #webhome 容器，区别只是 iframe 里跑的是 hiker-view。 */
    function showHikerView() {
        if (state.mode !== 'hiker') return;
        if (el.webhome) el.webhome.hidden = false;
        if (el.main) el.main.hidden = true;
        if (el.detail) el.detail.hidden = true;
        // 只要海阔视图真的露出来了，返回就得先落在它身上：补一条哨兵。
        armHikerGuard();
    }

    /**
     * 海阔视图此刻是不是真的在显示。
     *
     * <p>不能只看 state.mode：进历史/书架/直播时只把整页 iframe 收起来，mode 仍是 hiker。
     * 用 mode 判断的话，那些视图里的返回会被转给看不见的海阔视图，父页面栈就再也退不动了。
     */
    function hikerVisible() {
        return state.mode === 'hiker' && !!el.webhome && !el.webhome.hidden && !!el.main && el.main.hidden;
    }

    /**
     * 暂时收起覆盖层（WebHome 页面或海阔视图），但保留 state.webhome / state.hikerSite，
     * 返回列表时 showList 会重新显示。
     *
     * <p>两者共用 #webhome 这一个整页 iframe：只判 state.webhome 的话，海阔视图下点
     * 直播/书架/历史等视图明明切了、界面还停在 iframe 上（只有 position:fixed 的设置能露出来）。
     */
    function hideWebHomeOverlay() {
        if (!state.webhome && state.mode !== 'hiker') return;
        if (el.webhome) el.webhome.hidden = true;
        if (el.main) el.main.hidden = false;
        if (el.detail) el.detail.hidden = true;
    }

    function hideWebHome() {
        if (state.webhome) {
            try { el.webhomeFrame.src = 'about:blank'; } catch (e) { }
            state.webhome = null;
        }
        if (state.mode === 'hiker') {
            // 关掉海阔视图：顺手把手机端那条会话丢掉，下次进来从首页开始。
            try { el.webhomeFrame.src = 'about:blank'; } catch (e) { }
            postHiker('drop');
            // 哨兵作废：下次再进海阔视图要重新压一条，否则返回会直接穿出去。
            hikerGuard = 0;
        }
        if (el.webhome) el.webhome.hidden = true;
        if (el.main) el.main.hidden = false;
        if (el.webhome) el.webhome.classList.remove('hiker-mode');
        if (state.mode === 'webhome' || state.mode === 'hiker') state.mode = 'list';
    }

    /**
     * 海阔小程序源：网页端一律用海阔视图渲染，不跟随手机端的视图设置。
     *
     * <p>只认清单里的 hiker 标记：清单里的 api 已被改写成网关地址，拿 api 前缀判断永远为假。
     */
    function isHikerSite(site) {
        return !!(site && site.key && site.hiker);
    }

    function hikerUrl(siteKey) {
        var query = 'site=' + encodeURIComponent(siteKey);
        if (state.configKey) query += '&configKey=' + encodeURIComponent(state.configKey);
        // iframe 里也要能取数：令牌随页面参数带进去（浏览器禁用 Cookie 时也能用），
        // 与 iframe 自己的同源请求一起走。
        if (TOKEN) query += '&k=' + encodeURIComponent(TOKEN);
        return API_HIKER_VIEW + '?' + query;
    }

    function postHiker(ac) {
        if (!state.hikerSite) return;
        var query = 'site=' + encodeURIComponent(state.hikerSite) + '&ac=' + encodeURIComponent(ac);
        if (state.configKey) query += '&configKey=' + encodeURIComponent(state.configKey);
        try {
            fetch(withToken(API_HIKER + '?' + query), { credentials: 'same-origin', cache: 'no-store' });
        } catch (e) {
        }
    }

    /** 给 iframe 里的海阔视图发指令：返回/回首页都由它自己的页面栈决定，父页面别直接退。 */
    function postHikerFrame(message) {
        try {
            if (el.webhomeFrame && el.webhomeFrame.contentWindow) {
                el.webhomeFrame.contentWindow.postMessage(message, '*');
            }
        } catch (e) {
        }
    }

    function openHikerView(siteKey) {
        var site = siteOf(siteKey);
        if (!isHikerSite(site)) {
            hideWebHome();
            return loadList(true);
        }
        closePlayer();
        state.mode = 'hiker';
        state.hikerSite = siteKey;
        state.webhome = null;
        armHikerGuard();
        if (el.main) el.main.hidden = true;
        if (el.webhome) {
            el.webhome.hidden = false;
            // 海阔视图没有网页抓取那套动作：刷新/媒体关键词/嗅探/剧集/新窗/关闭整排都不适用。
            el.webhome.classList.add('hiker-mode');
        }
        if (el.webhomeTitle) el.webhomeTitle.textContent = site.name || siteKey;
        showWebHomeMsg('');
        // 海阔视图要在 iframe 里跑脚本、并且和父页面同源（接口走同源 fetch），
        // 只需要这两个权限；不给弹窗/表单权限。
        el.webhomeFrame.setAttribute('sandbox', 'allow-scripts allow-same-origin');
        el.webhomeFrame.src = hikerUrl(siteKey);
        return Promise.resolve();
    }

    function openCurrentSite() {
        var site = siteOf(state.site);
        if (isWebHomeSite(site)) return openWebHome(state.site);
        // 海阔小程序源不看手机端的视图设置：浏览器本身就是 WebView，整页渲染更贴近小程序原样。
        if (isHikerSite(site)) return openHikerView(state.site);
        hideWebHome();
        return loadList(true);
    }

    /**
     * 所有站点页面都通过同源导航代理加载，iframe 始终是本站地址：
     * /webplayer/home/page?p=<pageId>&u=<真实页面URL>。
     * 这样父页面能准确知道当前页，刷新/嗅探不会退回上一次点击；代理页仍不放令牌。
     * allow-same-origin 是页面脚本读写 localStorage/cookie 需要的，不能去掉；
     * 但不能再给 allow-popups / allow-popups-to-escape-sandbox：站点脚本一旦拿到弹窗权限，
     * 点击广告就会绕过父页面的跨域判断直接开新窗。顶层导航仍由 sandbox 默认禁止。
     */
    function setWebHomeFrame(url) {
        if (!el.webhomeFrame) return;
        el.webhomeFrame.setAttribute('sandbox', 'allow-scripts allow-forms allow-same-origin');
        el.webhomeFrame.src = url;
    }

    function webHomeProxyUrl(target) {
        if (!target || !/^https?:/i.test(target)) return target || '';
        if (!state.webhome || !state.webhome.pageId) return target;
        return '/webplayer/home/page?p=' + encodeURIComponent(state.webhome.pageId) +
            '&u=' + encodeURIComponent(target);
    }

    function reloadWebHomeCurrent() {
        if (!state.webhome) return;
        var target = state.webhome.frameUrl || state.webhome.lastUrl || state.webhome.pageUrl;
        if (state.webhome.direct && target) setWebHomeFrame(webHomeProxyUrl(target));
        else if (state.webhome.url) setWebHomeFrame(state.webhome.url);
    }

    function openWebHome(siteKey) {
        var site = siteOf(siteKey);
        if (!isWebHomeSite(site)) {
            hideWebHome();
            return loadList(true);
        }
        closePlayer();
        state.mode = 'webhome';
        state.webhome = { site: siteKey, url: '', pageId: '', pageUrl: '', homePage: '', lastUrl: '', frameUrl: '', direct: false };
        syncWebhomeMediaFilter();
        if (el.main) el.main.hidden = true;
        if (el.webhome) {
            el.webhome.hidden = false;
            el.webhome.classList.remove('hiker-mode');
        }
        if (el.webhomeTitle) el.webhomeTitle.textContent = site.name || siteKey;
        showWebHomeMsg('正在让手机端加载并过滤网页…');
        busy(true);
        var params = { site: siteKey };
        if (state.configKey) params.configKey = state.configKey;
        return request(HOME, params, 60000).then(function (data) {
            if (!data || !data.url) throw new Error('后端没有返回 WebHome 页面');
            if (state.site !== siteKey || state.mode !== 'webhome') return;
            state.webhome = { site: siteKey, url: data.url, pageId: data.pageId || '', pageUrl: data.pageUrl || '', homePage: data.homePage || data.pageUrl || '', lastUrl: '', frameUrl: '', direct: false };
            syncWebhomeMediaFilter();
            setWebHomeFrame(data.url);
            showWebHomeMsg('');
        }).catch(function (e) {
            var message = e.message || 'WebHome 页面加载失败';
            remoteLog('webhome open failed site=' + siteKey + ' ' + message);
            showWebHomeMsg(message);
            showBanner(message);
        }).finally(function () { busy(false); });
    }

    function webHomeBridgeCall(method, args) {
        args = args || [];
        var siteKey = state.webhome ? state.webhome.site : state.site;
        if (method === 'vod.home') return api({ key: siteKey });
        if (method === 'vod.category') {
            var params = { key: siteKey, t: String(args[0] || ''), pg: Number(args[1]) || 1 };
            var ext = bridgeExtend(args[2] && args[2].extend);
            if (ext) params.ext = ext;
            return api(params);
        }
        if (method === 'vod.detail') {
            var detail = args[0] || {};
            return api({ key: siteKey, ids: detail.ids || detail.vod_id || detail.vodId || detail.id || '' });
        }
        if (method === 'player.playVod' || method === 'vod') {
            var playSite = args[0] || siteKey;
            return openDetail(args[1], playSite, true).then(requireDetail);
        }
        if (method === 'navigation.openDetail') {
            var open = args[0] || {};
            if (typeof open === 'string') open = { siteKey: open, vodId: args[1] };
            return openDetail(open.vodId || open.vod_id || open.id, open.siteKey || siteKey, false).then(requireDetail);
        }
        if (method === 'app.search') return api({ key: args[1] || siteKey, wd: args[0] || '' });
        if (method === 'navigation.back') {
            hideWebHome();
            return Promise.resolve({});
        }
        if (method === 'navigation.reload') {
            reloadWebHomeCurrent();
            return Promise.resolve({});
        }
        if (method === 'ui.getViewport') {
            return Promise.resolve({ width: window.innerWidth, height: window.innerHeight, top: 0, left: 0, scale: 1 });
        }
        remoteLog('webhome bridge unsupported method=' + method);
        return Promise.reject(new Error('网页端暂不支持这个操作'));
    }

    function bridgeExtend(value) {
        if (!value || typeof value !== 'object') return '';
        try {
            var json = JSON.stringify(value);
            return btoa(unescape(encodeURIComponent(json))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
        } catch (e) {
            return '';
        }
    }

    function requireDetail(item) {
        if (!item) throw new Error('详情加载失败');
        return item;
    }

    /** 与后端 sameHost 同一口径：同域或当前站域名的子域才允许在 WebHome 里导航。 */
    /** iframe 里经常混入广告跳转；只把真正的播放页/详情页收作 frameUrl，避免广告地址覆盖当前页。 */
    /** 广告 iframe/跳转页常见于 /HereByAD*、/ad*、magsrv 等，不能当成当前页。 */
    function webHomeAdPage(url) {
        return /(?:HereByAD|magsrv|doubleclick|\/ads?\b|\/ad[-_/])/i.test(String(url || ''));
    }

    function webHomePlayPage(url) {
        try {
            var path = new URL(url).pathname || '';
            return /\/(?:play|vodplay|player|episode)\//i.test(path) ||
                /\/index\.php\/vod\/play\//i.test(path) ||
                /-\d+-\d+\.html?$/i.test(path);
        } catch (e) {
            return false;
        }
    }

    function webHomeSameSite(url) {
        try {
            var base = new URL(state.webhome.homePage || state.webhome.pageUrl || '');
            var target = new URL(url);
            if (!base.hostname || !target.hostname) return false;
            return target.hostname === base.hostname || target.hostname.endsWith('.' + base.hostname);
        } catch (e) {
            return false;
        }
    }

    /** 海阔视图里点了一集：有片 id 就走详情（线路/剧集由手机端算好），否则直接用给的地址起播。 */
    function onHikerPlay(data) {
        var siteKey = data.site || state.hikerSite || state.site;
        // 观测点：浏览器的海阔视图点了一集，是否真的把结果交到了外层。
        // 网页端出问题只能靠这条日志判断是「iframe 没发」还是「外层没接着」。
        remoteLog('hiker-play site=' + siteKey + ' vodLen=' + (data.vod ? String(data.vod).length : 0)
            + ' url=' + (data.url ? '1' : '0') + ' name=' + (data.name || ''));
        if (data.vod) {
            openDetail(data.vod, siteKey, true).then(function (item) {
                // 详情这条路要先回手机端再算一遍线路/剧集，多一个环节就多一个失败点。
                // 取不到详情时用同一次点击里已经解析好的地址直接起播，别让用户点了没反应。
                if (!item && data.url) {
                    remoteLog('hiker-play 详情为空，改用直传地址起播');
                    inlinePlay(data, siteKey);
                }
            });
            return;
        }
        if (!data.url) {
            showBanner('这一集没有解析出可播放的地址');
            return;
        }
        inlinePlay(data, siteKey);
    }

    /** 用 hiker-play 里带的那一条地址直接起播（详情这条路走不通时的兜底）。 */
    function inlinePlay(data, siteKey) {
        var item = {
            vod_id: 'hiker_inline',
            vod_name: data.name || '',
            vod_pic: data.pic || '',
            __site: siteKey,
            vod_play_from: '海阔视图',
            vod_play_url: (data.name || '播放') + '$' + data.url
        };
        var groups = parseEpisodes(item);
        if (!groups.length) {
            showBanner('这一集没有解析出可播放的地址');
            return;
        }
        play(item, groups[0], 0);
    }

    function onWebHomeMessage(event) {
        var data = event.data;
        // 海阔视图（iframe 里那套 hiker-view）点了一集：播放交给外层页面，
        // 详情仍由手机端按同一条通道给（线路/剧集都在手机端算好了）。
        if (data && data.type === 'hiker-exit') {
            // 页面的返回键已经在根页面（canBack=false）：网页端到此为止，不退出海阔视图。
            // 浏览器里没有"退出去还有上一级页面"这回事，退出去只会剩一片空白；
            // 想离开请用顶部的直播/书架等按钮或重新选站。
            remoteLog('hiker exit ignored at root site=' + (data.site || state.hikerSite || ''));
            return;
        }
        if (data && data.type === 'hiker-play') {
            onHikerPlay(data);
            return;
        }
        if (!state.webhome || !el.webhomeFrame || event.source !== el.webhomeFrame.contentWindow) return;
        if (!data || data.__wpHome !== 1) return;
        if (data.type === 'log') {
            remoteLog('webhome page ' + (data.level || 'log') + ' ' +
                (data.message || '') + (data.source ? ' @' + data.source + ':' + (data.line || 0) : '') +
                (data.stack ? ' stack=' + data.stack : ''));
            return;
        }
        if (data.type === 'loaded') {
            // 页面自己用 form / location 跳转时没有可拦截的点击；代理页加载完成后
            // 会把 document.baseURI 报上来，父页面只更新当前地址，不再重新设 src。
            var loaded = String(data.url || '');
            if (!/^https?:/i.test(loaded) || webHomeAdPage(loaded)) return;
            // 入口页 /enter 的 loaded 消息可能晚于真实播放页到达；此时不能把
            // 已经跳到的播放页再覆盖回入口页，否则刷新会退回上一页。
            if (state.webhome.homePage && loaded === state.webhome.homePage
                && state.webhome.pageUrl && state.webhome.pageUrl !== state.webhome.homePage) return;
            // 外层页面可能是首页，详情在它内嵌的 iframe 里；已有内嵌页地址时
            // 不能被“外层首页”覆盖；但外层真的跳到了详情页，仍要更新。
            if (state.webhome.frameUrl && loaded === state.webhome.homePage) return;
            if (state.webhome.frameUrl && loaded !== state.webhome.homePage) state.webhome.frameUrl = '';
            state.webhome.lastUrl = loaded;
            state.webhome.pageUrl = loaded;
            state.webhome.direct = true;
            return;
        }
        if (data.type === 'visited' || data.type === 'navigate') {
            // 每次点击都由桥交出来：前端记录真实地址后，把 iframe 切到同源代理 URL。
            // 跨域链接不跳转，否则 iframe 会落到后端 400 提示页，用户还得返回一次。
            var visited = String(data.url || '');
            if (!/^https?:/i.test(visited) || webHomeAdPage(visited)) return;
            if (!webHomeSameSite(visited)) {
                showBanner('该链接指向外站，已拦截');
                return;
            }
            state.webhome.lastUrl = visited;
            state.webhome.pageUrl = visited;
            state.webhome.frameUrl = '';
            state.webhome.direct = true;
            setWebHomeFrame(webHomeProxyUrl(visited));
            return;
        }
        if (data.type === 'frame') {
            // 内嵌 iframe 的真实播放页：只记录地址，不替换外层页面，
            // 嗅探/剧集按钮优先使用它。
            var frame = String(data.url || '');
            if (/^https?:/i.test(frame) && webHomeSameSite(frame) && webHomePlayPage(frame)) {
                state.webhome.frameUrl = frame;
                state.webhome.lastUrl = frame;
                state.webhome.pageUrl = frame;
            }
            return;
        }
        if (data.type !== 'call') return;
        var id = data.id;
        var reply = function (ok, value) {
            try {
                el.webhomeFrame.contentWindow.postMessage({
                    __wpHome: 1, type: 'reply', id: id, ok: ok,
                    data: ok ? value : undefined,
                    error: ok ? undefined : String((value && value.message) || value || '操作失败')
                }, '*');
            } catch (e) { }
        };
        Promise.resolve().then(function () {
            return webHomeBridgeCall(data.method, data.args);
        }).then(function (value) {
            reply(true, value);
        }).catch(function (e) {
            remoteLog('webhome bridge failed method=' + data.method + ' ' + ((e && e.message) || e));
            reply(false, e);
        });
    }

    window.addEventListener('message', onWebHomeMessage);

    /**
     * 嗅探按钮：把前端记录的当前页面地址交给手机端，由手机端 WebView 解析媒体。
     * 不经过逐页抓 DOM 的代理链路，页面在 iframe 里直接加载。
     */
    function sniffWebHome() {
        if (!state.webhome) return;
        var url = state.webhome.frameUrl || state.webhome.lastUrl || state.webhome.pageUrl;
        if (!url || !/^https?:/i.test(url)) {
            showBanner('还没有可嗅探的页面，请先在网页里打开一集');
            return;
        }
        var siteKey = state.webhome.site;
        busy(true);
        showWebHomeMsg('正在让手机端嗅探当前页面…');
        var params = { u: url, site: siteKey, filter: webhomeMediaFilter() };
        if (state.configKey) params.configKey = state.configKey;
        return request(SNIFF, params, 90000).then(function (data) {
            if (!data || !data.play) throw new Error('后端没有返回播放包');
            var filter = webhomeMediaFilter();
            if (!packageHasMediaFilter(data.play, filter)) {
                throw new Error('未嗅到匹配关键词“' + (filter || '不限') + '”的媒体');
            }
            if (data.mediaList && data.mediaList.length) state.webhome.mediaList = data.mediaList;
            showWebHomeMsg(data.mediaList && data.mediaList.length > 1 ? ('嗅到 ' + data.mediaList.length + ' 条媒体，采用第一条') : '');
            applyPlayPackage(data.play);
        }).catch(function (e) {
            var message = e.message || '嗅探失败';
            remoteLog('webhome sniff failed url=' + url + ' ' + message);
            showWebHomeMsg(message);
            showBanner(message);
        }).finally(function () { busy(false); });
    }

    /**
     * “剧集”按钮：只让后端做上一版的 HTML 剧集提取，和嗅探完全分开；
     * 不走隐藏 WebHome、不解析媒体，点某一集时再走 /episode。
     */
    function packageWebHomeEpisodes() {
        if (!state.webhome) return;
        var url = state.webhome.frameUrl || state.webhome.lastUrl || state.webhome.pageUrl;
        if (!url || !/^https?:/i.test(url)) {
            showBanner('还没有可打包的页面，请先在网页里打开剧集页');
            return;
        }
        var siteKey = state.webhome.site;
        busy(true);
        showWebHomeMsg('正在按内置剧集规则打包当前页…');
        var params = { u: url, site: siteKey };
        if (state.configKey) params.configKey = state.configKey;
        return request(EPISODES, params, 0).then(function (data) {
            var play = data && data.play;
            if (!play) throw new Error('后端没有返回剧集包');
            showWebHomeMsg('');
            showWebHomeEpisodeDetail(play);
        }).catch(function (e) {
            var message = e.message || '剧集打包失败';
            remoteLog('webhome episodes failed url=' + url + ' ' + message);
            showWebHomeMsg(message);
            showBanner(message);
        }).finally(function () { busy(false); });
    }

    /** 只展示剧集包，不自动起播；具体某一集点下去才让后端解析。 */
    function showWebHomeEpisodeDetail(play) {
        var groups = [];
        (play.flags || []).forEach(function (flag, i) {
            var episodes = (flag.episodes || []).map(function (ep, j) {
                return {
                    name: ep.name || ('第' + (j + 1) + '集'),
                    url: ep.pageUrl || ep.mediaUrl || '',
                    pageUrl: ep.pageUrl || '',
                    mediaUrl: ep.mediaUrl || '',
                    headerKey: ep.headerKey || ''
                };
            }).filter(function (ep) { return ep.url || ep.pageUrl; });
            if (episodes.length) groups.push({ flag: flag.name || ('线路' + (i + 1)), episodes: episodes, webhome: true });
        });
        if (!groups.length) throw new Error('剧集包为空');
        var item = {
            vod_name: play.name || 'WebHome',
            vod_pic: play.pic || '',
            vod_id: play.id || '',
            __webhome: true,
            __webhomeGroups: groups,
            __pageUrl: play.pageUrl || groups[0].episodes[0].pageUrl || '',
            __site: state.webhome ? state.webhome.site : state.site
        };
        pushView({ view: 'detail', site: state.webhome ? state.webhome.site : state.site, item: item });
        renderDetail(item);
    }

    /* ---------------- 列表 ---------------- */

    function loadList(reset, toTop) {
        if (reset) state.page = 1;
        // 翻页是换了一屏内容：必须回到顶部，否则第一眼看到的是上一页翻到底的位置。
        if (toTop) {
            try { window.scrollTo(0, 0); } catch (e) { }
            el.grid.scrollTop = 0;
        }
        busy(true);
        var params = { key: state.site, t: state.tid, pg: state.page };
        var ext = filterExt();
        if (ext) params.ext = ext;
        return api(params).then(function (data) {
            if (Array.isArray(data.class) && data.class.length) state.classes = data.class;
            mergeFilters(data.filters);
            renderCats(state.classes);
            renderFilters();
            renderGrid(data.list || []);
            el.pager.hidden = state.mode !== 'list';
            el.pageInfo.textContent = '第 ' + state.page + ' 页';
            el.nextPage.disabled = (data.list || []).length === 0;
            el.prevPage.disabled = state.page <= 1;
        }).catch(function (e) {
            showBanner(e.message || '加载失败');
            renderGrid([]);
        }).finally(function () { busy(false); });
    }

    function renderCats(cats) {
        el.cats.innerHTML = '';
        if (state.mode !== 'list') { el.cats.hidden = true; el.filters.hidden = true; return; }
        el.cats.hidden = false;
        // 二级目录：从首页的目录卡钻进来时，给出「上级」入口和当前目录名，
        // 否则用户只能靠浏览器返回键退出去。
        if (state.folderName) {
            var up = document.createElement('button');
            up.className = 'chip';
            up.textContent = '‹ 上级';
            up.onclick = function () {
                if (stack.length > 1) history.back(); else selectTid('');
            };
            el.cats.appendChild(up);
            var current = document.createElement('button');
            current.className = 'chip on';
            current.textContent = state.folderName;
            // 目录里的子分类点过后，state.tid 会变成子类 id；点目录名要回到目录根。
            current.onclick = function () { selectTid(folderRootTid()); };
            el.cats.appendChild(current);
        }
        // 二级目录里"全部"就是目录本身，已经由上面那枚高亮 chip 表示，不再重复。
        if (!state.folderName) {
            var all = document.createElement('button');
            all.className = 'chip' + (state.tid ? '' : ' on');
            all.textContent = '全部';
            all.onclick = function () { selectTid(''); };
            el.cats.appendChild(all);
        }
        cats.forEach(function (cat) {
            var button = document.createElement('button');
            button.className = 'chip' + (state.tid === String(cat.type_id) ? ' on' : '');
            button.textContent = cat.type_name || cat.type_id;
            button.onclick = function () { selectTid(String(cat.type_id)); };
            el.cats.appendChild(button);
        });
    }

    /** 合并站源返回的 filters。分类接口常常只回列表，不回筛选；不能把首页拿到的分组清掉。 */
    function mergeFilters(map) {
        if (!map || typeof map !== 'object') return;
        Object.keys(map).forEach(function (key) {
            var group = map[key];
            if (Array.isArray(group) && group.length) state.filters[key] = group;
        });
    }

    /** 当前分类对应的筛选组；首页筛选组按 TVBox 约定用空字符串做 key。 */
    function currentFilterGroup() {
        var group = state.filters[state.tid || ''];
        return Array.isArray(group) ? group : [];
    }

    function filterExt() {
        var payload = {};
        Object.keys(state.filterValues || {}).forEach(function (key) {
            var value = state.filterValues[key];
            if (value !== undefined && value !== null && String(value) !== '') payload[key] = String(value);
        });
        if (!Object.keys(payload).length) return '';
        try {
            var text = JSON.stringify(payload);
            var binary = '';
            if (typeof TextEncoder !== 'undefined') {
                var bytes = new TextEncoder().encode(text);
                for (var i = 0; i < bytes.length; i++) binary += String.fromCharCode(bytes[i]);
            } else {
                text = unescape(encodeURIComponent(text));
                for (var j = 0; j < text.length; j++) binary += String.fromCharCode(text.charCodeAt(j));
            }
            return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
        } catch (e) {
            return '';
        }
    }

    function renderFilters() {
        if (!el.filters) return;
        el.filters.innerHTML = '';
        if (state.mode !== 'list') {
            el.filters.hidden = true;
            return;
        }
        var filters = currentFilterGroup().filter(function (filter) {
            return filter && filter.key && Array.isArray(filter.value) && filter.value.length;
        });
        if (!filters.length) {
            el.filters.hidden = true;
            return;
        }
        filters.forEach(function (filter) {
            var group = document.createElement('label');
            group.className = 'filter-group';
            var name = document.createElement('span');
            name.textContent = filter.name || filter.key;
            var select = document.createElement('select');
            select.className = 'filter-select';
            select.setAttribute('aria-label', filter.name || filter.key);
            var all = document.createElement('option');
            all.value = '';
            all.textContent = '全部';
            select.appendChild(all);
            filter.value.forEach(function (value) {
                if (!value) return;
                var v = value.v == null ? '' : String(value.v);
                if (!v) return;
                var option = document.createElement('option');
                option.value = v;
                option.textContent = value.n || v;
                select.appendChild(option);
            });
            select.value = state.filterValues[filter.key] || '';
            select.onchange = function () { applyFilter(filter.key, select.value); };
            group.appendChild(name);
            group.appendChild(select);
            el.filters.appendChild(group);
        });
        if (Object.keys(state.filterValues || {}).some(function (key) { return state.filterValues[key]; })) {
            var reset = document.createElement('button');
            reset.type = 'button';
            reset.className = 'ghost filter-reset';
            reset.textContent = '重置';
            reset.onclick = resetFilters;
            el.filters.appendChild(reset);
        }
        el.filters.hidden = false;
    }

    function applyFilter(key, value) {
        if (value) state.filterValues[key] = value;
        else delete state.filterValues[key];
        var view = topView();
        if (view && view.view === 'list') view.filterValues = state.filterValues;
        state.page = 1;
        loadList(true, true);
    }

    function resetFilters() {
        state.filterValues = {};
        var view = topView();
        if (view && view.view === 'list') view.filterValues = state.filterValues;
        state.page = 1;
        loadList(true, true);
    }

    function folderRootTid() {
        var view = topView();
        return (view && view.folderTid) || state.tid;
    }

    /** 选分类：同步到当前视图，这样返回上一级时能还原 tid，而不是拿旧的分类去请求。 */
    function selectTid(tid) {
        var view = topView();
        var values = {};
        if (view && view.view === 'list') { view.tid = tid; view.page = 1; view.filterValues = values; }
        state.tid = tid;
        state.filterValues = values;
        state.mode = 'list';
        state.page = 1;
        loadList(true);
    }

    function renderGrid(list, withSiteLabel) {
        el.grid.innerHTML = '';
        el.detail.hidden = true;
        el.grid.hidden = false;
        if (state.mode === 'search') {
            var searchView = topView();
            if (searchView && searchView.mode === 'search') searchView.items = list;
        }
        if (!list.length) {
            el.grid.innerHTML = '<p class="empty">没有内容</p>';
            return;
        }
        var isList = el.grid.classList.contains('list');
        list.forEach(function (item) {
            var isFolder = item.vod_tag === 'folder';
            var card = document.createElement('div');
            card.className = 'card' + (isFolder ? ' folder' : '');
            var pic = imgUrl(item.vod_pic);
            var img = document.createElement('img');
            img.loading = 'lazy';
            img.alt = item.vod_name || '';
            // 没有海报就整块收紧（目录卡尤其常见），不要留一个按比例撑开的空图位。
            if (!pic) card.classList.add('no-pic');
            img.onerror = function () {
                card.classList.add('no-pic');
                if (img.parentNode) img.parentNode.removeChild(img);
            };
            if (pic) img.src = pic;
            var body = document.createElement('div');
            if (isList) body.className = 'card-body';
            var title = document.createElement('div');
            title.className = 'card-title';
            title.textContent = (item.vod_name || '未命名') + (withSiteLabel && item.__siteName ? ' · ' + item.__siteName : '');
            var remark = document.createElement('div');
            remark.className = 'card-remark';
            remark.textContent = item.vod_remarks || (isFolder ? '目录 · 点开看下级' : '');
            body.appendChild(title);
            body.appendChild(remark);
            if (pic) card.appendChild(img);
            card.appendChild(body);
            card.onclick = function () {
                if (isFolder) openFolder(item);
                else openDetail(item.vod_id, item.__site || state.site);
            };
            el.grid.appendChild(card);
        });
    }

    /** 目录卡：把它的 vod_id 当作 tid 钻进去，和 App 端 Result.folder 的行为一致。 */
    function openFolder(item) {
        var siteKey = item.__site || state.site;
        if (siteKey && siteKey !== state.site) {
            state.site = siteKey;
            state.style = siteOf(siteKey).style || null;
            updateSiteLabel();
            rememberSite(siteKey);
            applyStyle();
        }
        var tid = String(item.vod_id || item.type_id || '');
        if (!tid) { showBanner('这个目录没有可用标识'); return; }
        if (/^http/i.test(tid)) { showBanner('这个目录指向外部网页，网页端暂不支持'); return; }
        pushView({ view: 'list', tid: tid, folderTid: tid, name: item.vod_name || '目录', mode: 'list', page: 1, filterValues: {} });
        applyView();
    }

    /* ---------------- 详情 ---------------- */

    function fetchDetail(id, siteKey) {
        if (!id) return Promise.reject(new Error('缺少详情 ID'));
        return api({ key: siteKey || state.site, ids: id }).then(function (data) {
            var item = (data.list || [])[0];
            if (!item) throw new Error('详情为空');
            // 有的站源详情不下发 vod_id（XBPQ 金牌就是），缺了它历史/收藏都写不出来，用请求的 id 补上。
            if (!item.vod_id) item.vod_id = String(id);
            item.__site = siteKey || state.site;
            return item;
        });
    }

    function openDetail(id, siteKey, autoPlay) {
        if (!id) return Promise.resolve(null);
        busy(true);
        return fetchDetail(id, siteKey).then(function (item) {
            pushView({ view: 'detail', site: siteKey, item: item });
            renderDetail(item);
            if (autoPlay) {
                var groups = parseEpisodes(item);
                if (groups.length) play(item, groups[0], 0);
            }
            return item;
        }).catch(function (e) {
            showBanner(e.message || '详情加载失败');
            return null;
        }).finally(function () { busy(false); });
    }

    function renderDetail(item) {
        if (!item) return;
        state.item = item;
        if (el.webhome) el.webhome.hidden = true;
        if (el.main) el.main.hidden = false;
        el.grid.hidden = true;
        el.pager.hidden = true;
        el.cats.hidden = true;
        el.filters.hidden = true;
        el.detail.hidden = false;
        el.detail.innerHTML = '';

        var head = document.createElement('div');
        head.className = 'detail-head';
        if (item.vod_pic) {
            var img = document.createElement('img');
            img.src = imgUrl(item.vod_pic);
            head.appendChild(img);
        }
        var info = document.createElement('div');
        var name = document.createElement('h2');
        name.textContent = item.vod_name || '';
        info.appendChild(name);
        [item.vod_year, item.vod_area, item.type_name].filter(Boolean).forEach(function (text) {
            var span = document.createElement('span');
            span.className = 'tag';
            span.textContent = text;
            info.appendChild(span);
        });
        var content = document.createElement('p');
        content.className = 'detail-content';
        content.textContent = item.vod_content || item.vod_remarks || '';
        info.appendChild(content);
        // 详情页不再摆收藏按钮：收藏只在 App 自己的详情页做。
        // 网页端这一颗点了只写手机端一条记录，和海阔视图里规则自带的那颗一样，两处并存只会让人误点。
        head.appendChild(info);
        el.detail.appendChild(head);

        var groups = parseEpisodes(item);
        if (!groups.length) {
            var tip = document.createElement('p');
            tip.className = 'empty';
            tip.textContent = '该片没有可播放的剧集地址';
            el.detail.appendChild(tip);
            return;
        }
        groups.forEach(function (group) {
            var row = document.createElement('div');
            row.className = 'ep-row';
            var label = document.createElement('span');
            label.className = 'ep-flag';
            label.textContent = group.flag;
            row.appendChild(label);
            group.episodes.forEach(function (ep, index) {
                var button = document.createElement('button');
                button.className = 'chip';
                button.textContent = ep.name;
                button.onclick = function () { play(item, group, index); };
                row.appendChild(button);
            });
            el.detail.appendChild(row);
        });
    }

    function parseEpisodes(item) {
        if (item && item.__webhomeGroups) return item.__webhomeGroups;
        var from = (item.vod_play_from || '').split('$$$');
        var urls = (item.vod_play_url || '').split('$$$');
        var groups = [];
        for (var i = 0; i < urls.length; i++) {
            var raw = urls[i];
            if (!raw) continue;
            var episodes = raw.split('#').map(function (seg) {
                var cut = seg.indexOf('$');
                if (cut < 0) return { name: '播放', url: seg };
                return { name: seg.substring(0, cut), url: seg.substring(cut + 1) };
            }).filter(function (ep) { return ep.url; });
            if (episodes.length) groups.push({ flag: from[i] || ('线路' + (i + 1)), episodes: episodes });
        }
        return groups;
    }

    /**
     * 站源返回的 url 不一定是纯字符串：XBPQ 这类站源会直接吐
     * {"parse":0,"url":["1080","http://...m3u8","720","http://...m3u8"],"header":"{...}"}
     * 这种「画质名 + 地址」成对的数组，甚至整个对象被序列化成一个字符串。
     * 这里统一摊平成一条可直接播放的 http 地址，取第一档（通常最高画质）。
     */
    function pickTarget(raw, depth) {
        if ((depth || 0) > 4 || raw === null || raw === undefined) return '';
        if (typeof raw === 'string') {
            var text = raw.trim();
            if (!text) return '';
            if (text.charAt(0) === '{' || text.charAt(0) === '[') {
                try { return pickTarget(JSON.parse(text), (depth || 0) + 1); } catch (e) { }
            }
            if (/^https?:\/\//i.test(text) || text.charAt(0) === '/') return text;
            return '';
        }
        if (Array.isArray(raw)) {
            for (var i = 0; i < raw.length; i++) {
                var one = pickTarget(raw[i], (depth || 0) + 1);
                if (one && /^https?:\/\//i.test(one)) return one;
            }
            return '';
        }
        if (typeof raw === 'object') {
            return pickTarget(raw.url !== undefined ? raw.url : (raw.urls || raw.playUrl || raw.play_url || ''), (depth || 0) + 1);
        }
        return '';
    }

    /** header 可能是对象，也可能是 JSON 字符串。 */
    function pickHeaders(raw) {
        if (!raw) return {};
        if (typeof raw === 'string') {
            try { return pickHeaders(JSON.parse(raw)); } catch (e) { return {}; }
        }
        if (typeof raw === 'object' && !Array.isArray(raw)) {
            var out = {};
            Object.keys(raw).forEach(function (key) {
                var value = raw[key];
                if (typeof value === 'string' || typeof value === 'number') out[key] = String(value);
            });
            return out;
        }
        return {};
    }

    /* ---------------- 播放：解析地址 ---------------- */

    function play(item, group, index, opts) {
        opts = opts || {};
        resetAutoFullscreen();
        var ep = group.episodes[index];
        if (item && item.__webhome) {
            var wo = {
                view: 'play', webhome: true, pendingOpen: !ep.mediaUrl,
                item: item, group: group, index: index, ep: ep,
                target: ep.mediaUrl || '', headerKey: ep.headerKey || '',
                headers: {}, drm: null,
                pageUrl: ep.pageUrl || item.__pageUrl || '',
                title: ep.name || '',
                fullTitle: (item.vod_name || '') + (ep.name ? ' - ' + ep.name : ''),
                seekTo: Number(opts.seekTo) || 0,
                introSeconds: seriesTiming(item).intro, outroSeconds: seriesTiming(item).outro
            };
            rememberHistory(item, {
                position: wo.seekTo, duration: 0, groupFlag: group.flag || '',
                epIndex: index, epName: ep.name || '',
                __webhome: true, __pageUrl: wo.pageUrl,
                __mediaUrl: ep.mediaUrl || '',
                __headerKey: ep.headerKey || ''
            });
            pushView(wo);
            if (wo.pendingOpen) {
                openWebHomeEpisode(wo, index, true);
            } else {
                finishPushedPackage(wo);
            }
            if (opts.forceFullscreen || (settings && settings.autoFullscreen)) autoFullscreen();
            return;
        }
        busy(true);
        api({ key: item.__site || state.site, flag: group.flag, id: ep.url }).then(function (data) {
            hideFallback();
            hideBanner();
            // 站源给的是阅读内容（content 正文/图片数组，或 novel:// / pics:// / manga://）
            // 或者干脆没有播放地址时，先让手机端按阅读解析一次；能读就进阅读页，读不了再当视频处理。
            return maybeRead(item, group, index, ep, data).then(function (read) {
                if (read) return;
                playData(data, item, group, index, ep, opts);
            });
        }).catch(function (e) {
            tip(e.message || '播放失败');
        }).finally(function () { busy(false); });
    }

    /** 站源结果看起来像阅读内容：正文/图片放在 content，或地址是阅读协议。 */
    function needsServerRead(data) {
        if (!data) return false;
        if (data.content !== undefined && data.content !== null && data.content !== '') return true;
        return /^(novel|pics|manga):\/\//i.test(String(data.url || ''));
    }

    /**
     * 问手机端这条能不能当阅读内容看。
     *
     * @return Promise<boolean> true 表示已经切到阅读页，调用方不要再走播放
     */
    function maybeRead(item, group, index, ep, data) {
        var target = pickTarget(data.url !== undefined ? data.url : data.urls);
        if (!needsServerRead(data) && target) return Promise.resolve(false);
        return request('/webplayer/read', {
            key: item.__site || state.site, flag: group.flag || '',
            url: ep.url, title: ep.name || ''
        }, 30000).then(function (rd) {
            if (rd && rd.error) {
                // 站源本来就是阅读内容，解析失败要把手机端给的原因带出来，别退回“地址无法识别”。
                if (needsServerRead(data)) throw new Error(rd.error);
                return false;
            }
            if (!rd || (rd.kind !== 'novel' && rd.kind !== 'pics')) return false;
            openSiteReader(item, group, index);
            return true;
        }).catch(function (e) {
            // 请求本身失败（超时/断网）不算阅读内容，按普通播放继续走。
            if (e && e.message && !/^(Failed to fetch|NetworkError|The operation was aborted)/.test(e.message)) throw e;
            return false;
        });
    }

    /** 直接浏览站源时的阅读页：章节列表就是当前线路的集数。 */
    function openSiteReader(item, group, index) {
        var eps = (group && group.episodes) || [];
        if (!eps.length) return;
        pushView({
            view: 'read', eps: eps, siteKey: item.__site || state.site,
            flag: group.flag || '', title: item.vod_name || '',
            chapter: Math.max(0, Math.min(index, eps.length - 1))
        });
        applyView();
    }

    /** 真正起播放（原来的 play 主体，阅读分支不经过这里）。 */
    function playData(data, item, group, index, ep, opts) {
        var target = pickTarget(data.url !== undefined ? data.url : data.urls);
        if (!target) throw new Error('站源返回的播放地址无法识别（可能是本地文件或 SMB，网页端不支持）');
        if (!/^http/i.test(target)) {
            // 原生能接这些：磁力/电驴/迅雷交给 P2P 边下边播，ftp/ftps 交给宿主 FTP 代理，
            // file/smb 走本地播放器。网页端确实播不了（浏览器 + 局域网服务给不出这些通路），
            // 但提示必须按协议说清楚，混成一句「本地文件或 SMB」只会把人带偏。
            tip(schemeTip(target));
            return;
        }
        if (data.drm && !data.drm.key) {
            tip('该线路是加密源，但站源没有给出密钥，网页端无法解密；请换一条线路。');
            return;
        }
        if (Number(data.parse) === 1 && !looksLikeMedia(target)) {
            var sniffView = { view: 'play', item: item, group: group, index: index, ep: ep,
                target: target, headers: pickHeaders(data.header || data.headers), drm: data.drm || null,
                playerRule: data.playerRule || '', title: ep.name || '' };
            state.fallbackView = sniffView;
            // 这条要「动态解析」才能拿到流。手机端有这能力（隐藏 WebView 跑内置嗅探脚本），
            // 以前网页端只能停在「需要嗅探、请复制地址」的提示上——麦田影院这类站于是每条线路都播不了，
            // 而手机端点同一集是能播的。这里先让手机端解析一次，成功就照它的结果起播，失败才退回提示。
            dynamicResolveAndPlay(sniffView, item, group, index, ep, opts);
            return;
        }
        var view = {
            view: 'play', item: item, group: group, index: index, ep: ep,
            target: target, headers: pickHeaders(data.header || data.headers), drm: data.drm || null,
            title: ep.name || '', fullTitle: (item.vod_name || '') + (ep.name ? ' - ' + ep.name : ''),
            seekTo: Number(opts.seekTo) || 0,
            introSeconds: seriesTiming(item).intro, outroSeconds: seriesTiming(item).outro
        };
        rememberHistory(item, {
            position: view.seekTo, duration: 0, groupFlag: group.flag || '',
            epIndex: index, epName: ep.name || ''
        });
        pushView(view);
        openPlayerFrom(view);
        if (opts.forceFullscreen || (settings && settings.autoFullscreen)) autoFullscreen();
    }

    /**
     * 让手机端对「需要动态解析」的地址跑一次内置嗅探（/webplayer/sniff），拿到媒体地址后再走正常起播。
     *
     * <p>语义与手机端的动态解析一致：页面在隐藏 WebView 里加载、内置脚本截获媒体。
     * 解析到就当作这条线路的直链播放；解析不到才把原始地址与提示交给用户。
     */
    function dynamicResolveAndPlay(view, item, group, index, ep, opts) {
        var siteKey = item.__site || state.site;
        var url = view.target || '';
        remoteLog('dynamic resolve start site=' + siteKey + ' url=' + url);
        busy(true);
        var params = { u: url, site: siteKey, filter: '' };
        if (state.configKey) params.configKey = state.configKey;
        // 本集 UA/Referer/Cookie 必须跟着嗅探过去：页面要这些头才肯给出播放器，
        // 手机端同一条地址能嗅到、网页端嗅不到，差的就是这一份头。
        var sniffHeaders = view.headers || {};
        if (Object.keys(sniffHeaders).length) params.h = JSON.stringify(sniffHeaders);
        // 规则自带的嗅探条件（video:// 的 videoRules/videoExcludeRules）：不传就只能用宿主固定正则猜。
        if (view.playerRule) params.rule = view.playerRule;
        request(SNIFF, params, 90000).then(function (data) {
            // 播放包里的当前集带着媒体地址和 headerKey：headerKey 是手机端登记好的请求头，
            // 播放时走 /stream 由手机端带上，这条才是能播的关键（裸地址在浏览器里没有 Referer/Cookie）。
            var flags = (data && data.play && data.play.flags) || [];
            var flag = flags[Number(data.play && data.play.currentFlag) || 0] || flags[0] || null;
            var first = flag && flag.episodes ? flag.episodes[0] : null;
            var media = (data && data.media) || (first && first.mediaUrl) || '';
            if (!media) throw new Error('没有解析到媒体地址');
            remoteLog('dynamic resolve ok site=' + siteKey + ' media=' + media);
            hideFallback();
            hideBanner();
            var view2 = {
                view: 'play', item: item, group: group, index: index, ep: ep,
                target: media, headerKey: (first && first.headerKey) || '', headers: {}, drm: null,
                title: ep.name || '', fullTitle: (item.vod_name || '') + (ep.name ? ' - ' + ep.name : ''),
                seekTo: Number(opts.seekTo) || 0,
                introSeconds: seriesTiming(item).intro, outroSeconds: seriesTiming(item).outro
            };
            rememberHistory(item, {
                position: view2.seekTo, duration: 0, groupFlag: group.flag || '',
                epIndex: index, epName: ep.name || ''
            });
            pushView(view2);
            openPlayerFrom(view2);
            if (opts.forceFullscreen || (settings && settings.autoFullscreen)) autoFullscreen();
        }).catch(function (e) {
            var message = (e && e.message) || '动态解析失败';
            remoteLog('dynamic resolve failed url=' + url + ' ' + message);
            showFallback(view, {
                hint: '这条线路需要动态解析：手机端没能解析出媒体（' + message + '）。下面是站源给的原始地址。',
                noHandoff: true
            });
        }).finally(function () { busy(false); });
    }

    /** 非 http 地址按协议说明「为什么网页端播不了、该去哪播」。 */
    function schemeTip(url) {
        var lower = String(url || '').toLowerCase();
        if (lower.indexOf('magnet:') === 0 || lower.indexOf('thunder://') === 0 || lower.indexOf('ed2k://') === 0) {
            return '这条是磁力/电驴/迅雷线路，网页端不能做 P2P 下载播放，请在手机端播放。';
        }
        if (lower.indexOf('ftp://') === 0 || lower.indexOf('ftps://') === 0) {
            return '这条是 FTP 线路，网页端不能直连 FTP，请在手机端播放（手机会用本机代理出流）。';
        }
        if (lower.indexOf('smb://') === 0) {
            return '这条是 SMB 共享线路，网页端播不了，请在手机端播放。';
        }
        if (lower.indexOf('rtsp://') === 0 || lower.indexOf('rtmp://') === 0) {
            return '这条是直播协议（RTSP/RTMP），浏览器不支持，请在手机端播放。';
        }
        return '这条是本地文件线路，网页端播不了，请在手机端播放。';
    }

    function looksLikeMedia(url) {
        var lower = (url || '').toLowerCase();
        return lower.indexOf('.m3u8') >= 0 || lower.indexOf('.mp4') >= 0 || lower.indexOf('.flv') >= 0 || lower.indexOf('/proxy') >= 0;
    }

    /** 在播放器里提示（保留浮层，只把画面区换成文字）。 */
    function tip(text) {
        el.player.hidden = false;
        el.playerTip.hidden = false;
        el.playerTip.textContent = text;
        el.video.style.display = 'none';
        el.ctrl.hidden = true;
        el.osd.hidden = true;
        showBanner(text);
    }

    function openPlayerFrom(view) {
        if (!view) return;
        if (el.webhome) el.webhome.hidden = true;
        el.player.hidden = false;
        el.playerTip.hidden = true;
        el.video.style.display = '';
        el.ctrl.hidden = false;
        el.playerTitle.textContent = view.title || '';
        var groups = view.item ? parseEpisodes(view.item) : [];
        if (!groups.length && view.group) groups = [view.group];
        if (view.group) {
            var same = groups.filter(function (one) { return one === view.group || one.flag === view.group.flag; })[0];
            if (same) view.group = same;
        }
        state.groups = groups;
        state.group = view.group;
        state.index = view.index;
        state.item = view.item;
        state.liveCtx = view.liveCtx || null;
        state.pendingSeek = Number(view.seekTo) || 0;
        state.introSeconds = Number(view.introSeconds) || 0;
        state.outroSeconds = Number(view.outroSeconds) || 0;
        updateTimingButtons();
        applyOsdItems();
        renderPlayerEpisodes();
        startVideo(view);
    }

    function renderPlayerEpisodes() {
        renderPlayerLines();
        el.episodes.innerHTML = '';
        var live = !!state.liveCtx;
        var list = live ? liveChannels(state.liveCtx) : (state.group ? state.group.episodes : []);
        if (live) renderLiveGroups(el.episodes, state.liveCtx);
        el.btnPrev.textContent = live ? '频道-' : '上一集';
        el.btnNext.textContent = live ? '频道+' : '下一集';
        el.btnEpisodes.textContent = live ? '选频道' : '选集';
        el.btnPrev.disabled = state.index <= 0;
        el.btnNext.disabled = state.index >= list.length - 1;
        if (!list.length) return;
        list.forEach(function (ep, i) {
            var button = document.createElement('button');
            button.className = 'chip' + (i === state.index ? ' on' : '');
            button.textContent = ep.name;
            button.onclick = function () { switchEpisode(i); };
            el.episodes.appendChild(button);
        });
        renderEpisodeSheet();
    }

    /** 播放页线路行：详情页能看到的全部线路，播放页也必须能切。 */
    function renderPlayerLines() {
        if (!el.playerLines) return;
        el.playerLines.innerHTML = '';
        var groups = state.liveCtx ? [] : (state.groups || []);
        if (groups.length < 2) {
            el.playerLines.hidden = true;
            return;
        }
        el.playerLines.hidden = false;
        groups.forEach(function (group, i) {
            var button = document.createElement('button');
            button.type = 'button';
            button.className = 'chip line-chip' + (group === state.group || (group.flag && state.group && group.flag === state.group.flag) ? ' on' : '');
            button.textContent = group.flag || ('线路' + (i + 1));
            button.onclick = function () { switchLine(i); };
            el.playerLines.appendChild(button);
        });
    }

    /** 切线路：保持当前集索引，越界回落到该线路第一集。 */
    function switchLine(lineIndex) {
        var view = topView();
        if (!view || view.view !== 'play' || view.liveCtx) return;
        var groups = state.groups || [];
        var group = groups[lineIndex];
        if (!group || !group.episodes || !group.episodes.length) return;
        var index = Math.max(0, Math.min(Number(view.index) || 0, group.episodes.length - 1));
        view.group = group;
        view.index = index;
        view.ep = group.episodes[index];
        state.group = group;
        state.index = index;
        state.item = view.item;
        renderPlayerEpisodes();
        if (view.webhome) {
            view.pendingOpen = !view.ep.mediaUrl;
            view.target = view.ep.mediaUrl || '';
            view.headerKey = view.ep.headerKey || '';
            if (view.pendingOpen) {
                openWebHomeEpisode(view, index, false);
            } else {
                setWebHomeEpisode(view, index, view.ep.mediaUrl, view.ep.headerKey || '');
                startVideo(view);
            }
            return;
        }
        switchEpisode(index);
    }

    function renderEpisodeSheet() {
        if (!el.episodeSheet || el.episodeSheet.hidden) return;
        var live = !!state.liveCtx;
        var list = live ? liveChannels(state.liveCtx) : (state.group ? state.group.episodes : []);
        if (el.epSheetTitle) el.epSheetTitle.textContent = live ? '选频道' : '选集';
        renderEpisodeSheetLines(live);
        el.epSheetList.innerHTML = '';
        if (live) renderLiveGroups(el.epSheetList, state.liveCtx);
        list.forEach(function (ep, i) {
            var button = document.createElement('button');
            button.className = 'chip' + (i === state.index ? ' on' : '');
            button.textContent = ep.name;
            button.onclick = function () { switchEpisode(i); };
            el.epSheetList.appendChild(button);
        });
    }

    /** 选集弹层也要显示线路，明确当前剧集属于哪条线路。 */
    function renderEpisodeSheetLines(live) {
        if (!el.epSheetLines) return;
        el.epSheetLines.innerHTML = '';
        var groups = live ? [] : (state.groups || []);
        if (groups.length < 2) {
            el.epSheetLines.hidden = true;
            return;
        }
        el.epSheetLines.hidden = false;
        groups.forEach(function (group, i) {
            var button = document.createElement('button');
            button.type = 'button';
            button.className = 'chip line-chip' + (group === state.group || (group.flag && state.group && group.flag === state.group.flag) ? ' on' : '');
            button.textContent = group.flag || ('线路' + (i + 1));
            button.onclick = function () { switchSheetLine(i); };
            el.epSheetLines.appendChild(button);
        });
    }

    /** 选集弹层里切线路：只更新线路和剧集列表，不点具体剧集就不起播。 */
    function switchSheetLine(lineIndex) {
        var view = topView();
        if (!view || view.view !== 'play' || view.liveCtx) return;
        var group = (state.groups || [])[lineIndex];
        if (!group || !group.episodes || !group.episodes.length) return;
        var index = Math.max(0, Math.min(Number(view.index) || 0, group.episodes.length - 1));
        view.group = group;
        view.index = index;
        view.ep = group.episodes[index];
        state.group = group;
        state.index = index;
        state.item = view.item;
        renderPlayerLines();
        renderPlayerEpisodes();
        renderEpisodeSheet();
    }

    function switchEpisode(index) {
        var view = stack[stack.length - 1];
        if (!view || view.view !== 'play') return;
        if (view.liveCtx) {
            var channels = liveChannels(view.liveCtx);
            if (index >= 0 && index < channels.length) playLiveChannel(view.liveCtx, index, view);
            return;
        }
        if (view.webhome) {
            if (index < 0 || index >= view.group.episodes.length) return;
            openWebHomeEpisode(view, index, false);
            return;
        }
        var item = view.item;
        var group = view.group;
        if (index < 0 || index >= group.episodes.length) return;
        busy(true);
        api({ key: item.__site || state.site, flag: group.flag, id: group.episodes[index].url }).then(function (data) {
            hideFallback();
            hideBanner();
            var ep = group.episodes[index];
            return maybeRead(item, group, index, ep, data).then(function (read) {
                if (read) return;
            var target = pickTarget(data.url !== undefined ? data.url : data.urls);
            if (!target) throw new Error('站源返回的播放地址无法识别（可能是本地文件或 SMB，网页端不支持）');
            if (!/^http/i.test(target)) {
                tip('这条是本地文件或 SMB 线路，网页端暂不支持，请在手机端播放。');
                return;
            }
            view.index = index;
            view.ep = group.episodes[index];
            view.target = target;
            view.headers = pickHeaders(data.header || data.headers);
            view.drm = data.drm || null;
            view.title = view.ep.name || '';
            view.fullTitle = (item.vod_name || '') + (view.ep.name ? ' - ' + view.ep.name : '');
            state.index = index;
            state.pendingSeek = 0;
            el.playerTitle.textContent = view.title;
            rememberHistory(item, { position: 0, duration: 0, groupFlag: group.flag || '', epIndex: index, epName: view.ep.name || '' });
            renderPlayerEpisodes();
            renderEpisodeSheet();
            startVideo(view);
            if (settings && settings.autoFullscreen) autoFullscreen();
            });
        }).catch(function (e) {
            showBanner(e.message || '切换失败');
        }).finally(function () { busy(false); });
    }

    /* ---------------- 直播 ---------------- */

    /** 直播列表来自手机端已加载的直播配置：线路 → 分组 → 频道。 */
    function openLive() {
        hideWebHomeOverlay();
        var top = topView();
        if (top && top.view === 'live') { renderLive(top); return; }
        busy(true);
        api({ ac: 'live' }).then(function (data) {
            state.lives = data.lives || [];
            if (!state.lives.length) throw new Error('当前没有直播配置');
            pushView({ view: 'live', live: 0, group: 0 });
            applyView();
        }).catch(function (e) {
            showBanner(e.message || '直播加载失败');
        }).finally(function () { busy(false); });
    }

    /**
     * webview:// 频道是网页直播。先在手机端 WebView 里把页面跑一遍，
     * 让后端截出真正的媒体直链（带 Cookie/Referer）再交给网页播放器；
     * 解析不出来才退回“直接在浏览器打开这个网页”。
     */
    function openWebChannel(channel, liveCtx, replaceView) {
        var real = String(channel.url || '').replace(/^webview:\/\//i, '');
        if (!/^https?:\/\//i.test(real)) {
            showBanner('这个频道没有可直接打开的网页地址');
            return;
        }
        log('web channel', channel.name, real.substring(0, 80));
        showBanner('正在让手机端解析网页直播…');
        request('/webplayer/livelink', { u: channel.url || real, h: '{}' }, 25000).then(function (data) {
            if (!data || data.mode !== 'stream' || !data.target) {
                log('web resolve failed', data && data.error);
                openWebUrl(channel, real, data && data.error);
                return;
            }
            log('web resolved', String(data.target).substring(0, 80));
            var view = {
                view: 'play', item: null, index: liveCtx ? (liveCtx.channelIndex || 0) : 0,
                group: { flag: '', episodes: [{ name: channel.name, url: data.target }] },
                ep: { name: channel.name, url: data.target },
                target: data.target, headers: data.headers || {}, drm: null, title: channel.name,
                webChannel: true, webPage: real,
                liveCtx: liveCtx ? { liveIndex: liveCtx.liveIndex, groupIndex: liveCtx.groupIndex, channelIndex: liveCtx.channelIndex } : null
            };
            hideBanner();
            finishPlayerView(view, replaceView);
        }).catch(function (e) {
            openWebUrl(channel, real, e && e.message);
        });
    }

    function openWebUrl(channel, real, reason) {
        // 原网页里的播放器/解密由站点自己的 JS 负责；我们只能把页面交给浏览器。
        // 自动播放和全屏受跨域与浏览器策略限制，这里用窗口特性尽力请求，不能保证。
        var full = !!(settings && settings.autoFullscreen);
        var features = 'popup=yes,width=' + (screen.availWidth || 360)
                + ',height=' + (screen.availHeight || 640) + ',left=0,top=0';
        if (full) features += ',fullscreen=yes';
        var win = null;
        try { win = window.open(real, '_blank', features); } catch (e) { }
        if (!win) {
            // 被浏览器拦了弹窗：退回当前窗口打开，浏览器返回键还能回来。
            log('web page popup blocked, navigate current tab', shortUrl(real));
            location.href = real;
            return;
        }
        // 这是频道配置里的可信页面；断开 opener，避免网页反过来改网播页地址。
        try { win.opener = null; } catch (e) { }
        if (full) {
            // Chrome 通常忽略 fullscreen 特性；桌面窗口能靠 resizeTo 铺满，手机浏览器不保证。
            try { win.focus(); win.moveTo(0, 0); win.resizeTo(screen.availWidth || 360, screen.availHeight || 640); } catch (e) { }
        }
        log('web page opened', channel.name || '', reason || '');
    }

    function renderLive(view) {
        el.detail.hidden = true;
        el.grid.hidden = false;
        el.pager.hidden = true;
        el.cats.hidden = false;
        el.filters.hidden = true;
        var lives = state.lives || [];
        if (!lives.length) return;
        var live = lives[Math.min(view.live || 0, lives.length - 1)];
        var groups = live.groups || [];
        var group = groups[Math.min(view.group || 0, Math.max(groups.length - 1, 0))];

        // 线路 + 分组都做成 chip：线路在第一行，分组在第二行。
        el.cats.innerHTML = '';
        lives.forEach(function (item, i) {
            var chip = document.createElement('button');
            chip.className = 'chip' + (i === (view.live || 0) ? ' on' : '');
            chip.textContent = item.name;
            chip.onclick = function () {
                view.live = i;
                view.group = 0;
                renderLive(view);
            };
            el.cats.appendChild(chip);
        });
        var br = document.createElement('div');
        br.className = 'cats-break';
        el.cats.appendChild(br);
        groups.forEach(function (item, i) {
            var chip = document.createElement('button');
            chip.className = 'chip' + (i === (view.group || 0) ? ' on' : '');
            chip.textContent = item.name;
            chip.onclick = function () {
                view.group = i;
                renderLive(view);
            };
            el.cats.appendChild(chip);
        });

        el.grid.className = 'grid text-only';
        el.grid.innerHTML = '';
        if (!group || !(group.channels || []).length) {
            el.grid.innerHTML = '<div class="empty">这个分组没有频道</div>';
            return;
        }
        var ctx = { liveIndex: view.live || 0, groupIndex: view.group || 0 };
        group.channels.forEach(function (channel, channelIndex) {
            var card = document.createElement('div');
            card.className = 'card text';
            card.textContent = channel.name;
            card.onclick = function () { playLiveChannel(ctx, channelIndex); };
            el.grid.appendChild(card);
        });
    }

    function liveGroups(ctx) {
        if (!ctx) return [];
        var lives = state.lives || [];
        var live = lives[Math.min(ctx.liveIndex || 0, Math.max(lives.length - 1, 0))];
        return live && live.groups ? live.groups : [];
    }

    /** 播放页和选频道浮层都显示分组：只列当前分组的频道，换组时自动落到该组第一个频道。 */
    function renderLiveGroups(container, ctx) {
        var groups = liveGroups(ctx);
        if (!groups.length) return;
        groups.forEach(function (group, index) {
            var chip = document.createElement('button');
            chip.type = 'button';
            chip.className = 'chip group-chip' + (index === (ctx.groupIndex || 0) ? ' on' : '');
            chip.textContent = group.name || ('分组' + (index + 1));
            chip.onclick = function () { switchLiveGroup(ctx, index); };
            container.appendChild(chip);
        });
    }

    function switchLiveGroup(ctx, index) {
        var groups = liveGroups(ctx);
        if (!ctx || !groups[index]) return;
        ctx.groupIndex = index;
        var view = topView();
        var channels = liveChannels(ctx);
        if (view && view.view === 'play' && view.liveCtx === ctx && channels.length) {
            playLiveChannel(ctx, 0, view);
            return;
        }
        state.index = 0;
        renderPlayerEpisodes();
        if (!channels.length) showBanner('这个分组没有频道', true);
    }

    /** 当前直播分组里的频道列表；播放页和频道浮层都用它，换频道不必退回列表。 */
    function liveChannels(ctx) {
        if (!ctx) return [];
        var lives = state.lives || [];
        var live = lives[Math.min(ctx.liveIndex || 0, Math.max(lives.length - 1, 0))];
        if (!live) return [];
        var groups = live.groups || [];
        var group = groups[Math.min(ctx.groupIndex || 0, Math.max(groups.length - 1, 0))];
        return group && group.channels ? group.channels : [];
    }

    /** 初始从直播列表点频道就压栈；播放中换频道只替换当前播放页，返回时仍回到原列表。 */
    function finishPlayerView(view, replaceView) {
        if (replaceView && topView() === replaceView) {
            stack[stack.length - 1] = view;
            openPlayerFrom(view);
        } else {
            pushView(view);
            applyView();
        }
        if (settings && settings.autoFullscreen) autoFullscreen();
    }

    /** 频道起播：ua/referer 交给代理补头，其余交给原有引擎流程。 */
    function playLiveChannel(ctx, channelIndex, replaceView) {
        resetAutoFullscreen();
        var channels = liveChannels(ctx);
        var channel = channels[channelIndex];
        if (!channel) return;
        if (channel.web || /^webview:\/\//i.test(channel.url || '')) {
            return openWebChannel(channel, { liveIndex: ctx.liveIndex, groupIndex: ctx.groupIndex, channelIndex: channelIndex }, replaceView);
        }
        var headers = {};
        if (channel.ua) headers['User-Agent'] = channel.ua;
        if (channel.referer) headers['Referer'] = channel.referer;
        // 频道可能有多条线路：先播第一条，失败后由 retryLiveLine 顺序换下一条。
        var lines = (channel.urls && channel.urls.length) ? channel.urls.slice() : [channel.url];
        var view = {
            view: 'play', item: null, index: channelIndex,
            group: { flag: '', episodes: [{ name: channel.name, url: lines[0] }] },
            ep: { name: channel.name, url: lines[0] },
            target: lines[0], headers: headers, drm: null, title: channel.name,
            liveLines: lines, liveLine: 0,
            liveCtx: { liveIndex: ctx.liveIndex, groupIndex: ctx.groupIndex, channelIndex: channelIndex }
        };
        finishPlayerView(view, replaceView);
    }

    /** 直播换线：当前线路两条通路都失败后，自动试这个频道的下一条线路。 */
    function retryLiveLine(view, reason) {
        if (!view || !view.liveLines || view.liveLine + 1 >= view.liveLines.length) return false;
        view.liveLine++;
        view.target = view.liveLines[view.liveLine];
        view.ep.url = view.target;
        view.group.episodes[0].url = view.target;
        view.liveTried = {};
        view.liveLink = null;
        destroyEngine();
        hideFallback();
        state.fallbackView = view;
        state.retrying = false;
        log('live switch line', (view.liveLine + 1) + '/' + view.liveLines.length, reason || '', shortUrl(view.target));
        showBanner('当前线路失败，自动换线重试（' + (view.liveLine + 1) + '/' + view.liveLines.length + '）', true);
        startVideo(view);
        return true;
    }

    /* ---------------- 本地文件 ---------------- */

    function openFile(path) {
        hideWebHomeOverlay();
        pushView({ view: 'file', path: path || '' });
        applyView();
    }

    function renderFile(view) {
        el.detail.hidden = true;
        el.grid.hidden = false;
        el.pager.hidden = true;
        el.cats.hidden = false;
        el.filters.hidden = true;
        busy(true);
        api({ ac: 'file', path: view.path || '' }).then(function (data) {
            view.path = data.path || '';
            state.fileParent = data.parent || '';
            el.cats.innerHTML = '';
            var up = document.createElement('button');
            up.className = 'chip';
            up.textContent = '‹ 上级';
            up.disabled = !data.parent;
            up.onclick = function () { if (data.parent) openFile(data.parent); };
            el.cats.appendChild(up);
            var crumb = document.createElement('span');
            crumb.className = 'crumb';
            crumb.textContent = view.path.replace(/^.*\/emulated\/0\/?/, '内部存储/');
            el.cats.appendChild(crumb);

            el.grid.className = 'grid text-only';
            el.grid.innerHTML = '';
            var items = (data.items || []).filter(function (item) {
                return item.dir || item.playable;
            });
            if (!items.length) {
                el.grid.innerHTML = '<div class="empty">这个目录没有可播放的文件</div>';
                return;
            }
            items.forEach(function (item) {
                var card = document.createElement('div');
                card.className = 'card text' + (item.dir ? ' folder' : '');
                card.textContent = (item.dir ? '📁 ' : '▶ ') + item.name;
                card.onclick = function () {
                    if (item.dir) openFile(item.path);
                    else playLocal(item);
                };
                el.grid.appendChild(card);
            });
        }).catch(function (e) {
            showBanner(e.message || '读取目录失败');
        }).finally(function () { busy(false); });
    }

    /**
     * 本地文件用和首页「推送」一致的地址格式：http://手机:端口/file/<相对共享根路径>。
     * 这种地址外部播放器才认；/webplayer/file?path=<绝对路径> 会被当成音乐或直接拒播。
     */
    function playLocal(item) {
        var target = item.lan || withToken('/webplayer/file/' + encodeURIComponent(item.name || 'file.mp4')
                + '?path=' + encodeURIComponent(item.path));
        var view = {
            view: 'play', item: null, index: 0,
            group: { flag: '', episodes: [{ name: item.name, url: target }] },
            ep: { name: item.name, url: target },
            target: target, headers: {}, drm: null, title: item.name
        };
        pushView(view);
        applyView();
    }

    /* ---------------- SMB（只用 App 保存过的主机） ---------------- */

    function openSmb(host, share, path) {
        hideWebHomeOverlay();
        pushView({ view: 'smb', host: host || '', share: share || '', path: path || '' });
        applyView();
    }

    function renderSmb(view) {
        el.detail.hidden = true;
        el.grid.hidden = false;
        el.pager.hidden = true;
        el.cats.hidden = false;
        el.filters.hidden = true;
        busy(true);
        api({ ac: 'smb', host: view.host || '', share: view.share || '', path: view.path || '' }).then(function (data) {
            el.cats.innerHTML = '';
            var up = document.createElement('button');
            up.className = 'chip';
            up.textContent = '‹ 上级';
            up.disabled = !view.host;
            up.onclick = function () { goSmbUp(view); };
            el.cats.appendChild(up);
            var crumb = document.createElement('span');
            crumb.className = 'crumb';
            crumb.textContent = ['SMB', view.host, view.share, view.path].filter(Boolean).join(' / ');
            el.cats.appendChild(crumb);

            el.grid.className = 'grid text-only';
            el.grid.innerHTML = '';
            var items = (data.items || []).filter(function (item) { return item.dir || item.playable; });
            if (!items.length) {
                el.grid.innerHTML = '<div class="empty">' + (view.host ? '这里没有内容' : '没有在线的 SMB 主机（离线的不显示，可在手机端确认网络）') + '</div>';
                return;
            }
            items.forEach(function (item) {
                var card = document.createElement('div');
                card.className = 'card text' + (item.dir ? ' folder' : '');
                card.textContent = (item.dir ? '📁 ' : '▶ ') + item.name;
                card.onclick = function () {
                    if (!item.dir) { playSmb(item); return; }
                    if (!view.host) openSmb(item.host, '', '');
                    else if (!view.share) openSmb(view.host, item.share || item.name, '');
                    else openSmb(view.host, view.share, item.path || '');
                };
                el.grid.appendChild(card);
            });
        }).catch(function (e) {
            showBanner(e.message || 'SMB 读取失败');
        }).finally(function () { busy(false); });
    }

    function goSmbUp(view) {
        if (view.path) {
            var cut = view.path.lastIndexOf('\\');
            openSmb(view.host, view.share, cut > 0 ? view.path.substring(0, cut) : '');
            return;
        }
        if (view.share) { openSmb(view.host, '', ''); return; }
        openSmb('', '', '');
    }

    /** 播放地址由手机端的 SMB 代理生成（自带 Range 和短期 token），网页端只负责播。 */
    function playSmb(item) {
        busy(true);
        api({ ac: 'smb', act: 'open', host: item.host || '', share: item.share || '', path: item.path || '' }).then(function (data) {
            if (!data.url) throw new Error('SMB 没有返回播放地址');
            var name = item.name || 'SMB';
            var view = {
                view: 'play', item: null, index: 0,
                group: { flag: '', episodes: [{ name: name, url: data.url }] },
                ep: { name: name, url: data.url },
                target: data.url, headers: {}, drm: null, title: name
            };
            pushView(view);
            applyView();
        }).catch(function (e) {
            showBanner(e.message || 'SMB 打开失败');
        }).finally(function () { busy(false); });
    }

    /* ---------------- 播放器内核 ---------------- */

    function destroyEngine() {
        clearProgressWatch();
        clearWebPageProbe();
        clearTimeout(state.videoWatch);
        clearTimeout(state.videoWatch2);
        clearFrameCount();
        if (state.engine) {
            // hls.js 必须先 detach 再 destroy，否则旧 MSE 的画面会残留在同一个 video 上：
            // 换集后声音已经是新流，画面却停在上一条流的最后一帧。
            try { if (state.engine.detachMedia) state.engine.detachMedia(); } catch (e) { }
            try { state.engine.destroy(); } catch (e) { }
            state.engine = null;
        }
        el.video.onerror = null;
        try {
            el.video.pause();
            el.video.removeAttribute('src');
            el.video.load();
            el.video.currentTime = 0;
        } catch (e) { }
        hideCtrl();
    }

    /** 起播看门狗：flv/mpegts/hls 卡住时不会抛 error，只能靠"有没有真的走时间"判断。 */
    function armWatchdog() {
        clearWatchdog();
        var webChannel = !!(state.fallbackView && state.fallbackView.webChannel);
        state.watchdog = setTimeout(function () {
            if (!state.engineStarted) {
                log('watchdog fire', state.lastProbe ? state.lastProbe.container : '');
                failPlay(webChannel
                        ? '网页直播长时间没有画面（源流可能编码异常或已加密），已转兜底。'
                        : '播放超时：流没有返回可用画面（可能是编码不兼容、CORS 或线路失效）。');
            }
        }, webChannel ? 10000 : 15000);
    }

    function clearWatchdog() {
        if (state.watchdog) {
            clearTimeout(state.watchdog);
            state.watchdog = null;
        }
    }

    function clearWebPageProbe() {
        if (state.webPageProbe) {
            clearInterval(state.webPageProbe.timer);
            state.webPageProbe = null;
        }
    }

    /**
     * 网页直播的画面体检：代理流是本站同源，才能用 canvas 读像素。
     * 绿屏/全黑通常不是没收到数据，currentTime 会继续走，原来的“时间不前进”看门狗抓不到。
     * 只在前 20 秒做 3~6 次连续采样，正常暗场景不因单帧误判。
     */
    function startWebPageProbe() {
        var view = state.fallbackView;
        if (!view || !view.webChannel || view.webPageOpened || state.webPageProbe) return;
        var probe = {
            started: Date.now(), green: 0, black: 0, noVideo: 0,
            canvas: null, ctx: null, timer: null
        };
        state.webPageProbe = probe;
        probe.timer = setInterval(function () { checkWebPageQuality(view, probe); }, 1200);
    }

    function checkWebPageQuality(view, probe) {
        if (state.webPageProbe !== probe) return;
        if (!state.fallbackView || state.fallbackView !== view || view.webPageOpened) return clearWebPageProbe();
        // 只体检开头 20 秒：正常出画后不再持续读像素，避免长时间占用 CPU。
        if (Date.now() - probe.started > 20000) return clearWebPageProbe();
        if (el.player.hidden || el.video.paused || el.video.readyState < 2 || el.video.currentTime <= 0.5) return;
        // 有声音、时间在走，但没有视频尺寸：只有音频轨或视频轨根本没解出来。
        if (!el.video.videoWidth || !el.video.videoHeight) {
            probe.noVideo++;
            if (probe.noVideo >= 4) {
                log('web page quality', 'no video track', 'ready=' + el.video.readyState);
                failPlay('网页直播只有声音没有视频画面');
            }
            return;
        }
        probe.noVideo = 0;
        if (!probe.ctx) {
            probe.canvas = document.createElement('canvas');
            probe.canvas.width = 160;
            probe.canvas.height = 90;
            probe.ctx = probe.canvas.getContext('2d', { willReadFrequently: true });
        }
        var data;
        try {
            probe.ctx.drawImage(el.video, 0, 0, probe.canvas.width, probe.canvas.height);
            data = probe.ctx.getImageData(0, 0, probe.canvas.width, probe.canvas.height).data;
        } catch (e) {
            // 视频被跨域污染时读不了像素，直接停掉体检，别影响播放。
            log('web page quality probe disabled', e && e.name);
            clearWebPageProbe();
            return;
        }
        var green = 0, black = 0, count = 0;
        for (var i = 0; i < data.length; i += 16) {
            var r = data[i], g = data[i + 1], b = data[i + 2];
            count++;
            if (g > 60 && g > r * 1.35 && g > b * 1.35) green++;
            if (r < 18 && g < 18 && b < 18) black++;
        }
        var greenRatio = count ? green / count : 0;
        var blackRatio = count ? black / count : 0;
        if (greenRatio > 0.82) {
            probe.green++;
            if (probe.green >= 3) {
                log('web page quality', 'green screen', 'ratio=' + greenRatio.toFixed(2));
                failPlay('检测到网页直播绿屏（视频轨编码异常）');
            }
        } else {
            probe.green = 0;
        }
        // 纯黑只在前 15 秒且连续 6 次（约 7 秒）才判；避免正常暗场误伤。
        if (blackRatio > 0.995 && Date.now() - probe.started < 15000) {
            probe.black++;
            if (probe.black >= 6) {
                log('web page quality', 'black screen', 'ratio=' + blackRatio.toFixed(2));
                failPlay('检测到网页直播画面全黑');
            }
        } else {
            probe.black = 0;
        }
    }

    /** 网页直播流不可用时，直接切原网页；页面自己跑 JS/WASM，加密流也能解。 */
    function webPageFallback(view, reason) {
        if (!view || !view.webPage || view.webPageOpened) return false;
        view.webPageOpened = true;
        log('web page fallback', reason, shortUrl(view.webPage));
        clearWebPageProbe();
        clearProgressWatch();
        destroyEngine();
        openWebUrl({ name: view.title }, view.webPage, reason);
        return true;
    }

    function clearProgressWatch() {
        if (state.progressTimer) {
            clearInterval(state.progressTimer);
            state.progressTimer = null;
        }
        state.progressMark = null;
    }

    /**
     * 直播看门狗：只在时间轴真的前进时重置。黑屏但分辨率已出来、或花屏后
     * 声音很快停住的源，currentTime 会长期不动，10 秒内直接进兜底，不再死等。
     */
    function startProgressWatch() {
        // markStarted 会被 timeupdate 反复调用，已有计时器时不能再重置基准时间。
        if (state.progressTimer || !state.liveCtx) return;
        state.progressMark = { time: el.video.currentTime || 0, at: Date.now() };
        state.progressTimer = setInterval(function () {
            if (el.player.hidden || el.video.paused || el.video.seeking || el.video.ended) {
                if (state.progressMark) state.progressMark = { time: el.video.currentTime || 0, at: Date.now() };
                return;
            }
            var now = Date.now();
            var time = el.video.currentTime || 0;
            if (time > state.progressMark.time + 0.1) {
                state.progressMark = { time: time, at: now };
                return;
            }
            if (now - state.progressMark.at < 10000) return;
            log('live progress stalled', 'time=' + time.toFixed(2), 'ready=' + el.video.readyState);
            failPlay('直播画面长时间没有前进（源流可能编码异常或已加密），请换线路。');
        }, 2000);
    }

    function markStarted() {
        state.engineStarted = true;
        clearWatchdog();
        startProgressWatch();
        startWebPageProbe();
        if (state.retrying) {
            state.retrying = false;
            hideBanner();
        }
    }

    function pickEngine(url) {
        var lower = (url || '').toLowerCase();
        if (lower.indexOf('.flv') >= 0) return 'flv';
        // http 包 RTP 的直播地址（/rtp/239.x.x.x:port）：浏览器解不了，交给手机端转封装成 TS。
        if (lower.indexOf('/rtp/') >= 0 || lower.indexOf('rtp://') >= 0) return 'live';
        // 音频直接交给 <video> 原生解码，别丢给 HLS/flv 引擎。
        if (/\.(mp3|m4a|aac|ogg|oga|wav|flac)(\?|$)/.test(lower)) return 'native';
        if (lower.indexOf('.mp4') >= 0 || lower.indexOf('.m4v') >= 0 || lower.indexOf('.webm') >= 0
            || lower.indexOf('.mkv') >= 0 || lower.indexOf('.mov') >= 0) return 'native';
        if (lower.indexOf('m3u8') >= 0) return 'hls';
        if (/\.ts(\?|$)/.test(lower)) return 'mpegts';
        return 'auto';
    }

    /**
     * 播放地址：能不代理就不代理。
     * - CENC 加密源必须走 /webplayer/cenc（密钥只有手机端有）；
     * - hls.js / flv.js / mpegts.js 走 fetch，跨域会被 CORS 拦住，仍走代理；
     * - 原生 <video> 直接播的 mp4 这类，没有请求头就直接用原始直链，少包一层。
     */
    function sourceUrl(view) {
        if (!view) return '';
        // webview 直播拿到的已经是后端代理地址（可能已带 h），直接补令牌使用，
        // 否则会变成 /stream?u=/stream?... 的二次代理，探测和起播都会失败。
        if (isOwnProxy(view.target)) return withToken(view.target);
        if (view.drm && view.drm.key) return cencUrl(view.target, view.headers, view.drm.key, view.headerKey);
        var headers = view.headers || {};
        var engine = pickEngine(view.target);
        // flv.js 用 fetch/XHR 拉流，代理反而容易卡在 chunked 上；FLV 一律先直链，
        // 直链失败再退回代理（在 failPlay 里做，不在这里预判）。
        if (engine === 'flv' && !view.headerKey) return view.target;
        if (engine === 'live') return liveUrl(view.target, headers, view.headerKey);
        var needProxy = !!view.headerKey || Object.keys(headers).length > 0
                || engine === 'hls' || engine === 'mpegts' || engine === 'auto';
        return needProxy ? streamUrl(view.target, view.headers, view.headerKey) : view.target;
    }

    var probeCache = {};

    /**
     * 起播前探测容器/编码：MKV、HEVC 交给浏览器基本是黑屏，
     * 探测失败或超时一律按"可播"处理，绝不用探测结果去挡播放。
     */
    function probeTarget(target, headers, headerKey) {
        var key = (target || '') + '|' + JSON.stringify(headers || {}) + '|' + (headerKey || '');
        if (probeCache[key]) return Promise.resolve(probeCache[key]);
        var guess = { supported: true, container: 'unknown', codec: 'unknown', live: true, hint: '' };
        var params = { u: target };
        if (headers && Object.keys(headers).length) params.h = JSON.stringify(headers);
        else if (headerKey) params.hk = headerKey;
        var call = request('/webplayer/probe', params, 0)
                .then(function (data) {
                    var info = {
                        supported: data.supported !== false,
                        container: data.container || 'unknown',
                        codec: data.codec || 'unknown',
                        live: data.live !== false,
                        hint: data.hint || ''
                    };
                    probeCache[key] = info;
                    // 真实探测结果可能晚于起播才到：补进 lastProbe；已确认 HEVC 且一帧都没出来时，直接换线路。
                    var playingView = state.fallbackView;
                    var current = topView();
                    if (playingView && current && current.view === 'play'
                            && String(playingView.target || '') === String(target || '')) {
                        state.lastProbe = info;
                        if (codecBlockReason(info) && (state.frameCount || 0) === 0) {
                            tryOtherLine(playingView, 'probe ' + (info.codec || ''));
                        }
                    }
                    return info;
                }).catch(function (e) {
                    log('probe failed', e && e.message);
                    return guess;
                });
        var timeout = new Promise(function (resolve) {
            setTimeout(function () { resolve(guess); }, 2500);
        });
        return Promise.race([call, timeout]);
    }

    function startVideo(view) {
        // 记住最近一次换媒体的时刻：视频元素换地址时原生全屏被打断，不算用户手动退出
        state.videoSwapAt = Date.now();
        destroyEngine();
        state.introApplied = false;
        state.outroHandled = false;
        updateOsdProgress();
        hideFallback();
        state.fallbackView = view;
        state.directTried = false;
        state.proxyTried = false;
        state.hlsNativeTried = false;
        state.decodeDead = false;
        state.decodeHandled = false;
        // view.lineTried 特意不重置：换线路是链式尝试，重置会来回打转。

        // 已在代理里的地址不再探测：相对代理地址对 /probe 来说没有令牌，必然报“不支持”。
        if (isOwnProxy(view.target)) {
            state.lastProbe = null;
            playByEngine(view, sourceUrl(view));
            return;
        }
        if (pickEngine(view.target) === 'live') {
            // /rtp/ 网关不能先探测：Range/HEAD 会被上游拒绝，还会白读一段直播流。
            // 通路由后端 /livelink 决定，失败再由 liveTry 换另一条。
            state.lastProbe = null;
            playByEngine(view, sourceUrl(view));
            return;
        }
        probeTarget(view.target, view.headers, view.headerKey).then(function (info) {
            state.lastProbe = info;
            // 浏览器解不了时：勾了「自动交接」就直接交给本机播放器，否则先给兜底面板让用户点。
            if (!info.supported && state.handoff === 'always') {
                handoff(view);
                showFallback(view, info);
                return;
            }
            if (!info.supported) {
                showFallback(view, info);
                return;
            }
            playByEngine(view, sourceUrl(view));
        });
    }

    /**
     * hls.js 解析出的线路编码：主列表的 CODECS 属性，以及媒体列表解析后的 videoCodec/audioCodec。
     * 只取编码、尺寸这类能拿证据的字段，判断“有声音没画面”到底是不是 HEVC/10bit。
     */
    function hlsCodecText(engine) {
        try {
            var levels = (engine && engine.levels) || [];
            var parts = [];
            for (var i = 0; i < levels.length; i++) {
                var level = levels[i];
                if (!level) continue;
                var one = [];
                if (level.attrs && level.attrs.CODECS) one.push('attr=' + level.attrs.CODECS);
                if (level.videoCodec) one.push('video=' + level.videoCodec);
                if (level.audioCodec) one.push('audio=' + level.audioCodec);
                if (level.width) one.push('dims=' + level.width + 'x' + level.height);
                if (one.length) parts.push(one.join(','));
            }
            return parts.join(' | ') || 'unknown';
        } catch (e) {
            return 'unknown';
        }
    }

    /**
     * 本机浏览器对 MSE 各类编码的支持矩阵。有声音没画面时，"解码器拒收"和"我们代码写错"
     * 靠这张表分开：isTypeSupported 为 false 的编码，走 MSE 一定黑屏，不用再试。
     */
    function mseSupportText() {
        try {
            var ms = window.MediaSource;
            if (!ms || !ms.isTypeSupported) return 'noMSE';
            var list = [
                ['h264', 'video/mp4; codecs="avc1.640028"'],
                ['h264-main', 'video/mp4; codecs="avc1.4d401f"'],
                ['h264-high10', 'video/mp4; codecs="avc1.6e0028"'],
                ['hevc', 'video/mp4; codecs="hvc1.1.6.L120.90"'],
                ['aac', 'audio/mp4; codecs="mp4a.40.2"']
            ];
            var out = [];
            for (var i = 0; i < list.length; i++) {
                var ok = false;
                try { ok = !!ms.isTypeSupported(list[i][1]); } catch (e) { ok = false; }
                out.push(list[i][0] + '=' + (ok ? 'y' : 'n'));
            }
            return out.join(' ');
        } catch (e) {
            return 'unknown';
        }
    }

    /** 已缓冲区间：追加失败时是"缓冲满了"还是"根本没进去"，看这个就知道。 */
    function bufferedText() {
        try {
            var v = el.video;
            if (!v || !v.buffered) return '-';
            var b = v.buffered, out = [];
            for (var i = 0; i < b.length && i < 3; i++) {
                out.push((Number(b.start(i)) || 0).toFixed(1) + '-' + (Number(b.end(i)) || 0).toFixed(1));
            }
            return out.join(',') || 'empty';
        } catch (e) {
            return '-';
        }
    }

    /** hls.js 抛出来的原始异常：bufferAppendError 的真身在这里，不是 response.code/text。 */
    function errText(data) {
        var err = data && data.err;
        if (!err) return 'none';
        return (err.name || 'Error') + ':' + String(err.message || '').slice(0, 120) + ':' + (err.code || 0);
    }

    /**
     * 视频解码器是否已经判死。
     *
     * <p>日志事实：PIPELINE_ERROR_DECODE（code=3）总是先出现，bufferAppendError 随后才来——
     * 媒体管线被判死后 SourceBuffer 不可写，hls.js 的 appendBuffer 才抛异常。所以追加失败
     * 只是尾巴，重建 MediaSource 救不回来（try=1/2 都失败已自证）。</p>
     */
    function decodeDeadNow(data) {
        if (state.decodeDead) return true;
        var verr = (el.video && el.video.error) || {};
        if (verr.code === 3) return true;
        var err = data && data.err;
        if (err && err.name === 'InvalidStateError') return true;
        return false;
    }

    /** 某种编码在本机 MSE 里能不能用：只问浏览器，自己不下结论。 */
    function mseSupports(kind) {
        try {
            var ms = window.MediaSource;
            if (!ms || !ms.isTypeSupported) return false;
            if (kind === 'hevc') {
                return !!ms.isTypeSupported('video/mp4; codecs="hvc1.1.6.L120.90"')
                        || !!ms.isTypeSupported('video/mp4; codecs="hev1.1.6.L120.90"');
            }
            if (kind === 'high10') return !!ms.isTypeSupported('video/mp4; codecs="avc1.6e0028"');
            if (kind === 'h264') return !!ms.isTypeSupported('video/mp4; codecs="avc1.640028"');
            return false;
        } catch (e) {
            return false;
        }
    }

    /**
     * probe 报出来的编码，本浏览器能不能用 MSE 放。
     * 返回 '' 表示可用/未知（继续正常流程），否则返回给用户看的原因。
     */
    function codecBlockReason(probe) {
        probe = probe || state.lastProbe || {};
        var codec = String(probe.codec || '').toLowerCase();
        if (!codec || codec === 'unknown') return '';
        var support = mseSupportText();
        if ((codec === 'hevc' || codec.indexOf('h265') >= 0) && !mseSupports('hevc')) {
            return '视频是 HEVC（H.265），本机 MSE 不支持（' + support + '）';
        }
        if (codec.indexOf('10bit') >= 0 && !mseSupports('high10')) {
            return '视频是 H.264 High 10（10bit），本机 MSE 不支持（' + support + '）';
        }
        if (codec === 'mpeg2') return '视频是 MPEG-2，本机 MSE 不支持（' + support + '）';
        return '';
    }

    /** 取当前这一帧的平均亮度：真黑帧（HDR/10bit/加密）和“解出来了但没显示”是两回事。 */
    function frameLuma() {
        try {
            var v = el.video;
            if (!v || !v.videoWidth || v.readyState < 2) return -1;
            var canvas = state.lumaCanvas || (state.lumaCanvas = document.createElement('canvas'));
            canvas.width = 64;
            canvas.height = 36;
            var ctx = canvas.getContext('2d', { willReadFrequently: true });
            if (!ctx) return -1;
            ctx.drawImage(v, 0, 0, canvas.width, canvas.height);
            var data = ctx.getImageData(0, 0, canvas.width, canvas.height).data;
            var sum = 0;
            for (var i = 0; i < data.length; i += 4) sum += (data[i] * 299 + data[i + 1] * 587 + data[i + 2] * 114) / 1000;
            return Math.round(sum / (data.length / 4));
        } catch (e) {
            // 直链跨域时 canvas 会被污染，读到 SecurityError：拿不到亮度，不能当成结论。
            return -1;
        }
    }

    /** 出帧计数：requestVideoFrameCallback 在走 = 确实在出帧，与 videoWidth 一起判断解码是否活着。 */
    function armFrameCount() {
        clearFrameCount();
        state.decodedBase = (el.video && typeof el.video.webkitDecodedFrameCount === 'number')
                ? el.video.webkitDecodedFrameCount : -1;
        if (!el.video || !el.video.requestVideoFrameCallback) return;
        var tick = function () {
            state.frameCount = (state.frameCount || 0) + 1;
            if (state.frameHandle !== null && el.video.requestVideoFrameCallback) {
                state.frameHandle = el.video.requestVideoFrameCallback(tick);
            }
        };
        state.frameHandle = el.video.requestVideoFrameCallback(tick);
    }

    function clearFrameCount() {
        state.frameCount = 0;
        if (state.frameHandle !== null && state.frameHandle !== undefined && el.video && el.video.cancelVideoFrameCallback) {
            try { el.video.cancelVideoFrameCallback(state.frameHandle); } catch (e) { }
        }
        state.frameHandle = null;
    }

    /** 呈现层复位：元素被藏起来、或亮度遮罩压到接近全黑，都会是“有声无图”而不是解码失败。 */
    function normalizeStage() {
        try {
            if (el.video) {
                if (el.video.style.display === 'none') el.video.style.display = '';
                el.video.hidden = false;
            }
            if (el.stage) el.stage.hidden = false;
            if (el.dim && parseFloat(el.dim.style.opacity || '0') >= 0.9) {
                el.dim.style.opacity = '0';
                state.brightness = 1;
            }
        } catch (e) { }
    }

    /** 手机竖屏 / 内嵌 webview 里 .stage 的 flex 高度可能算成 0，按视口高度补一层 inline 兜底。 */
    function fixStageHeight() {
        try {
            var h = window.innerHeight || 0;
            if (h <= 0 || !el.stage || !el.player) return el.stage ? el.stage.clientHeight : 0;
            var head = document.querySelector('.player-head');
            var headH = head ? head.offsetHeight : 44;
            el.player.style.height = h + 'px';
            el.stage.style.height = Math.max(120, h - headH) + 'px';
            // 兜底高度只针对这一次方向；旋转后再按新视口重算，不然旧的固定像素会一直压着布局。
            if (!state.stageFixBound) {
                state.stageFixBound = true;
                window.addEventListener('orientationchange', function () { setTimeout(clearStageFix, 300); });
                window.addEventListener('resize', clearStageFix);
            }
            return el.stage.clientHeight;
        } catch (e) {
            return 0;
        }
    }

    function clearStageFix() {
        try {
            if (state.stageFixBound && el.player && el.stage) {
                el.player.style.height = '';
                el.stage.style.height = '';
                state.stageFixBound = false;
            }
        } catch (e) { }
    }

    /** hls.js 的 MSE 自愈：追加失败后重建 MediaSource，多数情况下能接着放，不必直接进兜底。 */
    function recoverMse(reason) {
        var engine = state.engine;
        if (!engine || !engine.recoverMediaError) return false;
        try {
            engine.recoverMediaError();
            log('mse recover ' + reason);
            return true;
        } catch (e) {
            return false;
        }
    }

    /** 换浏览器原生解码再试一次；Chrome 没有原生 HLS 时返回 false，交由下一分支处理。 */
    function switchToNative(reason) {
        var view = state.fallbackView;
        if (!view || !el.video || state.hlsNativeTried) return false;
        if (!el.video.canPlayType('application/vnd.apple.mpegurl')) return false;
        state.hlsNativeTried = true;
        log('switch native ' + reason);
        var url = state.playingUrl || sourceUrl(view);
        destroyEngine();
        showBanner('已改用浏览器原生解码重试…', true);
        playNative(url);
        armFrameCount();
        armVideoWatch(view);
        return true;
    }

    /** 当前线路序号：按对象或 flag 认，和切线路按钮用的是同一套判断。 */
    function currentLineIndex(view) {
        var groups = state.groups || [];
        for (var i = 0; i < groups.length; i++) {
            var group = groups[i];
            if (!group) continue;
            if (group === (view && view.group)) return i;
            if (group.flag && view && view.group && group.flag === view.group.flag) return i;
        }
        return -1;
    }

    /**
     * 同一条影片换另一条线路：HEVC/10bit 这类编码在某些线路上有、某些线路上没有，
     * 那就不该让用户在黑屏前干等，直接换到还没试过的线路，并从同一集继续。
     */
    function tryOtherLine(view, reason) {
        var groups = state.groups || [];
        if (!view || view.liveCtx || view.webhome || groups.length < 2) return false;
        var current = currentLineIndex(view);
        if (current < 0) return false;
        view.lineTried = view.lineTried || [];
        if (view.lineTried.indexOf(current) < 0) view.lineTried.push(current);
        for (var i = 0; i < groups.length; i++) {
            var group = groups[i];
            if (!group || !group.episodes || !group.episodes.length) continue;
            if (view.lineTried.indexOf(i) >= 0) continue;
            view.lineTried.push(i);
            log('switch line ' + reason + ' from=' + ((groups[current] && groups[current].flag) || current)
                + ' to=' + (group.flag || i));
            showBanner('这条线路解不出画面，已自动换到「' + (group.flag || ('线路' + (i + 1))) + '」…', true);
            switchLine(i);
            return true;
        }
        return false;
    }

    function showVideoNone(view, evidence) {
        var probe = state.lastProbe || {};
        var codecs = hlsCodecText(state.engine);
        log('video none ' + evidence + ' codecs=' + (codecs || 'unknown')
            + ' container=' + (probe.container || 'unknown') + ' codec=' + (probe.codec || 'unknown'));
        showFallback(view, {
            hint: '这条只有声音没有画面（' + evidence + '，编码 ' + (probe.codec || codecs || '未知')
                    + '；本机 MSE 支持：' + mseSupportText()
                    + '，所有线路都试过）。可以换一个站源，或在本机播放器里看这条线路。'
        });
    }

    /** 体检只在“确实在播、且还停在这条线路”时进行，用户切走或自己暂停都不打扰。 */
    function videoCheckGate(view) {
        if (!view || !el.video || !el.player) return false;
        if (el.player.hidden) return false;
        if (el.fallback && !el.fallback.hidden) return false;
        if (state.fallbackView !== view) return false;
        var current = topView();
        if (!current || current.view !== 'play') return false;
        var time = Number(el.video.currentTime) || 0;
        return time >= 2.5 && !el.video.paused;
    }

    /**
     * 观影体检：把「有声无图」的几种可能各走一条处理分支，而不是只记日志。
     *
     * <ol>
     *   <li>呈现层：尺寸塌陷补高度、元素被藏起来或遮罩残留则复位；</li>
     *   <li>有帧且亮度正常：画面本身没问题，复位后不再打扰；</li>
     *   <li>videoWidth=0（视频轨没解出来）：先 hls.js 自愈，再换原生解码，最后才进兜底；</li>
     *   <li>有帧但整帧接近全黑（HDR/10bit/加密）：换引擎试一次，仍黑才进兜底；</li>
     *   <li>亮度读不到（直链跨域污染 canvas）：不下结论，只记录，留给下一轮。</li>
     * </ol>
     */
    function checkVideo(view, round) {
        if (!videoCheckGate(view)) return;
        // 解码器已判死（PIPELINE_ERROR_DECODE / SourceBuffer 不可写）：体检和自愈都没意义，只换线路。
        if (state.decodeDead) {
            if (state.decodeHandled) return;
            state.decodeHandled = true;
            log('video check r' + round + ' decode dead, skip recover');
            if (tryOtherLine(view, 'decode dead r' + round)) return;
            showVideoNone(view, 'decode dead');
            return;
        }
        var width = el.video.videoWidth || 0;
        var frames = state.frameCount || 0;
        var luma = frameLuma();
        var stageH = el.stage ? el.stage.clientHeight : 0;
        var time = Number(el.video.currentTime) || 0;
        log('video check r' + round + ' t=' + time.toFixed(1) + ' width=' + width + ' frames=' + frames
            + ' luma=' + luma + ' stageH=' + stageH + ' disp=' + (el.video.style.display || 'default')
            + ' codecs=' + hlsCodecText(state.engine));
        var decoded = (typeof el.video.webkitDecodedFrameCount === 'number') ? el.video.webkitDecodedFrameCount : -1;
        // 视频轨停住：音频还在走、currentTime 在涨，但解码帧数一直不涨——MSE 里视频轨已经废了。
        var frozen = decoded >= 0 && state.decodedBase >= 0 && decoded <= state.decodedBase;
        normalizeStage();
        if (stageH < 80) log('stage fixed h=' + fixStageHeight());
        log('video check decoded=' + decoded + ' base=' + state.decodedBase + ' frozen=' + frozen);
        // 画面有内容（含正常暗场或轻微暗场）就到此为止。
        if (width > 0 && luma >= 3 && !frozen) return;
        if (round === 1) {
            // 先换线路：同片源常有 H.264 线路，比让用户对着黑屏等更省事。
            if ((frozen || (!width && el.video.currentTime >= 8)) && tryOtherLine(view, 'r1 frozen')) return;
            if (!width) { recoverMse('no video track'); return; }
            if (frozen) { recoverMse('video frozen'); return; }
            if (luma < 0) return;
            switchToNative('black frames');
            return;
        }
        if (!width || frozen || luma < 3) {
            if (tryOtherLine(view, 'r2 width=' + width + ' frozen=' + frozen + ' luma=' + luma)) return;
            if (!width || frozen) {
                if (recoverMse('no video track r2')) return;
                if (switchToNative('no video track r2')) return;
                showVideoNone(view, (!width ? 'width=0' : 'video frozen') + ' frames=' + frames + ' decoded=' + decoded);
                return;
            }
            if (luma >= 0) {
                if (switchToNative('black frames r2')) return;
                showVideoNone(view, 'black frames luma=' + luma + ' frames=' + frames);
            }
        }
    }

    function armVideoWatch(view) {
        clearTimeout(state.videoWatch);
        clearTimeout(state.videoWatch2);
        // 纯音频本来就没有画面，不能当成“解不出画面”。
        if (view && /\.(mp3|m4a|aac|ogg|oga|wav|flac)(\?|$)/i.test(String(view.target || ''))) return;
        state.videoWatch = setTimeout(function () { checkVideo(view, 1); }, 8000);
        state.videoWatch2 = setTimeout(function () { checkVideo(view, 2); }, 20000);
    }

    function playByEngine(view, url) {
        if (!view || !url) return;
        if (view.drm && view.drm.key) log('cenc', String(view.drm.key).substring(0, 12) + '…');
        hideFallback();
        state.engineStarted = false;
        state.unmuteTried = false;
        state.playingUrl = url;
        armWatchdog();
        var engine = pickEngine(view.target);
        // 直播地址常常没有扩展名（rtp/ts、无后缀 flv），按探测到的容器纠正引擎。
        var container = state.lastProbe && state.lastProbe.container;
        if (engine === 'auto' && container === 'ts') engine = 'mpegts';
        if (engine === 'auto' && container === 'flv') engine = 'flv';
        if (engine === 'auto' && container === 'm3u8') engine = 'hls';
        // 探测不出容器（音频、普通 http 文件）就交给原生 <video>，别默认套 hls.js：
        // 直链重试时 auto 走 HLS 会把 mp3 当播放列表加载，必然失败。
        if (engine === 'auto' && container === 'unknown') engine = 'native';
        // 编码已经在 probe 里测出来了：HEVC / H.264 High10 / MPEG-2 浏览器 MSE 一律放不了，
        // 别让用户对着纯黑等 8 秒体检，直接换线路，换完还不行就给本机播放器。
        var block = (engine === 'hls' || engine === 'auto') ? codecBlockReason() : '';
        if (block) {
            log('codec block ' + block);
            if (tryOtherLine(view, 'codec ' + ((state.lastProbe && state.lastProbe.codec) || ''))) return;
            showFallback(view, { hint: block + '。这条线路网页端出不了画面，本机播放器可以看（走系统硬解），也可以换一个站源。' });
            return;
        }
        var route = (view.drm && view.drm.key) ? '解密流'
                : (url === view.target ? '直链播放' : '代理播放');
        showBanner(route + ' · ' + shortUrl(url));
        log('engine', engine, container || '', route, view.target ? view.target.substring(0, 80) : '');
        // 每次起播都复位一次呈现层：上一条线路走过兜底时可能留下 display:none、遮罩或塌陷的尺寸。
        normalizeStage();
        armFrameCount();
        armVideoWatch(view);
        if (engine === 'flv' && window.flvjs && window.flvjs.isSupported()) return playFlv(url);
        if (engine === 'live') {
            if (window.mpegts && window.mpegts.isSupported()) return liveStart(view);
            tip('当前浏览器不支持 TS 播放（缺少 mpegts.js），请换浏览器。');
            return;
        }
        if (engine === 'mpegts' && window.mpegts && window.mpegts.isSupported()) return playMpegts(url);
        if ((engine === 'hls' || engine === 'auto') && window.Hls && window.Hls.isSupported()) return playHls(url);
        if ((engine === 'hls' || engine === 'auto') && el.video.canPlayType('application/vnd.apple.mpegurl')) return playNative(url);
        if (engine === 'hls' || engine === 'auto') {
            tip('当前浏览器不支持 HLS（缺少 hls.js 且原生不支持），请换浏览器。');
            return;
        }
        playNative(url);
    }

    function playHls(url) {
        var hls = new window.Hls({ enableWorker: false, maxBufferLength: 30 });
        var retry = 0;
        var mseRecover = 0;
        hls.on(window.Hls.Events.ERROR, function (event, data) {
            if (!data) return;
            var response = data.response || {};
            var verr = (el.video && el.video.error) || {};
            var detail = 'hls error type=' + (data.type || '') + ' details=' + (data.details || '')
                    + ' sn=' + ((data.frag && data.frag.sn) || '?')
                    + ' err=' + errText(data)
                    + ' vcode=' + (verr.code || 0) + '/vmsg=' + String(verr.message || '').slice(0, 40)
                    + ' fatal=' + !!data.fatal + ' code=' + (response.code || '')
                    + ' text=' + String(response.text || '').slice(0, 80)
                    + ' vw=' + ((el.video && el.video.videoWidth) || 0)
                    + ' buffered=' + bufferedText()
                    + ' codecs=' + hlsCodecText(hls) + ' codec=' + ((state.lastProbe && state.lastProbe.codec) || 'unknown')
                    + ' mse=' + mseSupportText()
                    + ' url=' + diagUrl(response.url || data.url || (data.frag && data.frag.url) || '')
                    + ' src=' + diagUrl(el.video.currentSrc || '');
            log(detail);
            if (!data.fatal) return;
            // 解码器已经判死（code=3 / SourceBuffer 不可写）：重建 MediaSource 无效，直接换线路。
            if (decodeDeadNow(data)) {
                state.decodeDead = true;
                log('decode dead ' + errText(data) + ' codec=' + ((state.lastProbe && state.lastProbe.codec) || 'unknown')
                    + ' mse=' + mseSupportText() + ' buffered=' + bufferedText());
                if (tryOtherLine(state.fallbackView, 'decode ' + (data.details || ''))) return;
                // 解码器拒收跟"代理/直链"无关，别再走"代理失败换直链"那条重试，白等一轮。
                state.directTried = true;
                failPlay('这条线路的视频编码本浏览器解不了（' + errText(data) + '），请换一条线路或在本机播放器里看。');
                return;
            }
            // MSE 追加失败（bufferAppendError 之类）不是不可恢复：先让 hls.js 重建 MediaSource，
            // 常见于某一片 TS 被 SourceBuffer 拒绝，重建后能接着放。以前这里直接进兜底，就成了“有声无图”。
            if (data.type === window.Hls.ErrorTypes.MEDIA_ERROR && mseRecover < 2) {
                mseRecover++;
                try {
                    hls.recoverMediaError();
                    log('mse recover error handler try=' + mseRecover + ' ' + (data.details || ''));
                    return;
                } catch (e) { }
            }
            // 网络错误只重试一次：无限 startLoad 会一直黑屏，用户永远等不到失败提示。
            if (data.type === window.Hls.ErrorTypes.NETWORK_ERROR && retry < 1) {
                retry++;
                hls.startLoad();
                return;
            }
            // hls.js 失败但浏览器声明支持原生 HLS 时，换原生解码再试一次。
            if (!state.hlsNativeTried && el.video.canPlayType('application/vnd.apple.mpegurl')) {
                state.hlsNativeTried = true;
                try { hls.destroy(); } catch (e) { }
                state.engine = null;
                log('hls fatal, try native hls', diagUrl(url));
                playNative(url);
                return;
            }
            failPlay('HLS 播放失败（' + (data.details || data.type) + '），请换一条线路。');
        });
        hls.on(window.Hls.Events.MANIFEST_LOADING, function (event, data) {
            log('hls manifest loading', diagUrl(data && data.url));
        });
        hls.on(window.Hls.Events.MANIFEST_LOADED, function (event, data) {
            log('hls manifest loaded levels=' + ((data && data.levels) || []).length);
        });
        hls.on(window.Hls.Events.LEVEL_LOADED, function (event, data) {
            log('hls level loaded', data && data.details ? ('frags=' + (data.details.fragments || []).length) : '');
        });
        hls.loadSource(url);
        hls.attachMedia(el.video);
        hls.on(window.Hls.Events.MANIFEST_PARSED, function () {
            // 把真实编码记下来：只有声音没画面时，这是判 HEVC/10bit 的唯一证据。
            log('hls codecs', hlsCodecText(hls));
            playVideo();
        });
        hls.on(window.Hls.Events.FRAG_LOADED, function (event, data) {
            retry = 0;
            markStarted();
            // 分片是否完整，只有“读到多少字节”能证明；和 /webplayer/stream 的 sent 日志一对就知道有没有被截断。
            var len = data && data.payload && data.payload.byteLength ? data.payload.byteLength : 0;
            log('frag loaded sn=' + ((data && data.frag && data.frag.sn) || '?') + ' len=' + len);
        });
        state.engine = hls;
    }

    /**
     * FLV：直播流必须用直播模式。上游直播 FLV 是 chunked、没有 Content-Length 也不认 Range，
     * 用静态模式时 flv.js 会按 Range 请求去等文件长度，拉一小段就停。
     * 直播与否由服务端 /webplayer/probe 判定（live），探测失败按直播处理。
     */
    function playFlv(url, retried) {
        var live = retried ? true : !(state.lastProbe && state.lastProbe.live === false);
        var player;
        try {
            player = window.flvjs.createPlayer({ type: 'flv', url: url, isLive: live }, {
                enableWorker: false, autoCleanupSourceBuffer: true, stashInitialSize: live ? 384 : 128
            });
        } catch (e) {
            log('flv create failed', e && e.message);
            failPlay('FLV 引擎初始化失败（' + (e && e.message) + '），可换线路或交给本机播放器。');
            return;
        }
        player.attachMediaElement(el.video);
        player.load();
        player.on(window.flvjs.Events.ERROR, function (type, detail) {
            log('flv error', type, detail, 'live=' + live);
            if (!live && !retried) {
                destroyEngine();
                playFlv(url, true);
                return;
            }
            failPlay(live
                    ? 'FLV 直播流起播失败（' + detail + '），请换一条线路。'
                    : 'FLV 播放失败（' + detail + '），可能是 H.265 编码，请换一条线路。');
        });
        state.engine = player;
        playVideo();
    }

    /**
     * 直播两条通路，运行期自动选、失败自动换，不靠重新打包：
     * - direct：网关本来就是 TS over HTTP，走 /webplayer/stream 直通代理（只透传，延迟最低）；
     * - remux ：载荷是 RTP，交给手机端重封装成 TS。
     * 探测说 container=ts 就先直通，否则先转封装；任一失败且另一条没试过就换过去。
     */
    function liveStart(view) {
        view.liveTried = {};
        view.liveLink = null;
        // 由后端探测后给出「可播直链」（直通代理或转封装），前端只负责播。
        return request('/webplayer/livelink', { u: view.target, h: JSON.stringify(view.headers || {}) })
                .then(function (data) {
                    if (!data || !data.url) throw new Error('没有可用直播通路');
                    view.liveLink = data;
                    liveTry(view, data.mode === 'direct' ? 'direct' : 'remux');
                })
                .catch(function (e) {
                    log('livelink failed', e && e.message);
                    view.liveTried = {};
                    liveTry(view, 'remux');
                });
    }

    function liveTry(view, mode) {
        if (!view || !view.liveTried) return;
        view.liveTried[mode] = true;
        state.liveMode = mode;
        log('live mode', mode, shortUrl(view.target));
        var url = (view.liveLink && view.liveLink.mode === mode)
                ? withToken(view.liveLink.url)
                : (mode === 'direct'
                        ? streamUrl(view.target, view.headers, view.headerKey)
                        : liveUrl(view.target, view.headers || {}, view.headerKey));
        playMpegts(url, view, mode);
    }

    function playMpegts(url, view, mode) {
        var player = window.mpegts.createPlayer({ type: 'mpegts', url: url, isLive: true }, {
            enableWorker: false, lazyLoad: false
        });
        player.attachMediaElement(el.video);
        player.load();
        player.on(window.mpegts.Events.ERROR, function (type, detail) {
            log('mpegts error', type, detail, 'mode=' + (mode || ''));
            if (mode && view && view.liveTried) {
                var other = mode === 'remux' ? 'direct' : 'remux';
                if (!view.liveTried[other]) {
                    destroyEngine();
                    liveTry(view, other);
                    return;
                }
            }
            if (retryLiveLine(view, detail)) return;
            failPlay(mode
                    ? '直播两条通路都失败了（' + detail + '），请换一条线路或交给本机播放器。'
                    : 'TS 流播放失败（' + detail + '），请换一条线路。');
        });
        state.engine = player;
        playVideo();
    }

    function playNative(url) {
        el.video.src = url;
        el.video.onerror = function () {
            var err = el.video.error || {};
            log('video error code=' + (err.code || '') + ' message=' + (err.message || '')
                    + ' src=' + diagUrl(el.video.currentSrc || el.video.src || ''));
            var web = !!(state.fallbackView && state.fallbackView.webChannel);
            failPlay(web
                    ? '网页直播流无法解码（源流编码异常或已加密），请换线路或交给本机播放器。'
                    : '浏览器无法解码该视频（可能是 MKV/HEVC 编码），可以交给本机播放器。');
        };
        playVideo();
    }

    function showFallback(view, info) {
        remoteLog('fallback reason=' + ((info && info.hint) || '') + ' target=' + diagUrl(view && view.target));
        state.retrying = false;
        hideBanner();
        el.player.hidden = false;
        el.playerTip.hidden = true;
        el.fallback.hidden = false;
        el.video.style.display = 'none';
        el.ctrl.hidden = true;
        el.osd.hidden = true;
        var detail = info && info.container && info.container !== 'unknown'
                ? '（' + info.container + (info.codec && info.codec !== 'unknown' ? ' / ' + info.codec : '') + '）'
                : '';
        el.fallbackText.textContent = ((info && info.hint) || '浏览器可能无法解码这条线路') + detail;
        var real = view && view.target ? absoluteTarget(view) : '';
        el.fallbackUrl.hidden = !real;
        el.fallbackUrl.textContent = real;
        el.fbCopy.hidden = !real;
        // 交给本机（外部）播放器是有效路径，保留；网页端不往 WebHTV App 的播放队列里塞。
        var noHandoff = !!(info && info.noHandoff);
        el.fbOpen.hidden = noHandoff;
        el.fbOpen.textContent = canDirect(view) ? '复制并打开直链' : '用本机播放器打开';
        if (el.fbM3u) el.fbM3u.hidden = noHandoff || !view;
        // 只有本来没走原生解码的线路才给这个按钮，方便对比"引擎失败 vs 浏览器真不支持"。
        el.fbNative.hidden = !view || pickEngine(view.target) === 'native';
        el.fallbackUrl.dataset.url = real;
        el.fbRemember.checked = state.handoff === 'always';
        state.fallbackView = view;
    }

    function hideFallback() {
        el.fallback.hidden = true;
        el.video.style.display = '';
    }

    /** 只留主机和路径，去掉长查询串，方便肉眼确认到底是直链还是代理。 */
    function shortUrl(url) {
        try {
            var clean = String(url || '').replace(/^https?:\/\//, '').split('#')[0];
            return clean.length > 72 ? clean.substring(0, 72) + '…' : clean;
        } catch (e) { return ''; }
    }

    /** 站内相对地址（本地文件）要补成浏览器能访问的绝对地址，否则复制出去外部播放器打不开。 */
    function absoluteTarget(view) {
        var target = (view && view.target) || '';
        if (target.charAt(0) === '/') return location.origin + target;
        return target;
    }

    function canDirect(view) {
        return !!view && !(view.drm && view.drm.key) && Object.keys(view.headers || {}).length === 0;
    }

    /** 元素缺失时跳过绑定，避免一行 null.onclick 把整个初始化打断。 */
    function bind(node, fn) {
        if (node) node.onclick = fn;
    }

    function copyText(text, okText) {
        var done = function () { showBanner(okText || '已复制'); };
        var fallback = function () {
            try {
                var area = document.createElement('textarea');
                area.value = text;
                area.style.position = 'fixed';
                area.style.opacity = '0';
                document.body.appendChild(area);
                area.select();
                document.execCommand('copy');
                document.body.removeChild(area);
                done();
            } catch (e) { tip('复制失败，请长按地址手动复制'); }
        };
        if (navigator.clipboard && window.isSecureContext) navigator.clipboard.writeText(text).then(done, fallback);
        else fallback();
    }

    /** 生成 m3u 交给系统默认播放器：地址里带令牌，播放器只需要会发 HTTP 请求。 */
    function handoff(view, forceM3u) {
        if (!view) return;
        // 本来就能直连的源，默认直接复制裸地址；forceM3u 时仍生成播放列表，
        // 交给只认 m3u 的播放器（比如海阔视界开 avi 那条）。
        if (!forceM3u && canDirect(view)) {
            var raw = absoluteTarget(view);
            log('handoff direct copy+open', raw.substring(0, 80));
            copyText(raw, '直链已复制，并已在新窗口打开');
            // 复制的同时直接开一个新窗口：浏览器能放的原生就放，
            // 放不了的会落到下载/外部应用，省得用户再去粘贴一次。
            try {
                var opened = window.open(raw, '_blank', 'noopener');
                if (!opened) location.href = raw;
            } catch (e) {
                try { location.href = raw; } catch (e2) { }
            }
            return;
        }
        var params = { u: view.target, t: view.fullTitle || view.title || '' };
        if (view.headers && Object.keys(view.headers).length) params.h = JSON.stringify(view.headers);
        if (view.drm && view.drm.key) params.key = view.drm.key;
        var href = withToken('/webplayer/playlist.m3u?' + qs(params));
        log('handoff', view.target ? view.target.substring(0, 80) : '');
        // 服务端带 Content-Disposition: attachment，跳转只会触发下载、不会离开当前页；
        // 比隐藏 <a> 点击更不容易被浏览器拦截。
        try {
            location.href = href;
        } catch (e) {
            log('handoff jump failed', e && e.message);
        }
        showBanner('正在把播放列表交给本机播放器；没反应就再点一次，或手动打开下载的 m3u', true);
    }

    /** 引擎报错时：如果探测已判定浏览器解不了，就直接落到兜底面板，而不是只丢一句提示。 */
    /** 播放地址自查面板：完整 URL（带查询串）、实际在播地址、引擎与探测结果。 */
    function showLinkBox() {
        var view = state.fallbackView;
        var target = view ? absoluteTarget(view) : '';
        var playing = state.playingUrl || '';
        var route = (view && view.drm && view.drm.key) ? '解密流' : (playing && playing === target ? '直链' : (playing ? '代理' : '未起播'));
        var probe = state.lastProbe ? (state.lastProbe.container + '/' + state.lastProbe.codec + (state.lastProbe.live ? ' 直播' : ' 点播')) : '未探测';
        var engine = playing ? pickEngine(playing) : (view ? pickEngine(view.target) : '');
        el.linkMeta.textContent = '引擎 ' + (engine || '-') + ' · 线路 ' + route + ' · 探测 ' + probe
                + (state.lastError ? ' · 最近错误：' + state.lastError : '');
        el.linkUrl.textContent = playing || target || '（无地址）';
        el.linkBox.hidden = false;
    }

    function failPlay(text) {
        clearWatchdog();
        clearProgressWatch();
        state.lastError = text || '';
        var view = state.fallbackView;
        // 直播频道的多条线路：当前线路失败就自动换下一条，最后一条才进兜底。
        // 网页直播：能正常出画面的继续直连；绿屏、只有声音、解码失败或卡死都改走原网页。
        if (view && view.webChannel && view.webPage && webPageFallback(view, text)) return;
        if (view && view.liveLines && retryLiveLine(view, text)) return;
        // 用"当前真正在播的地址"判断是不是代理，而不是重新算一遍 sourceUrl：
        // flv 现在默认直链，重算会永远得到直链，代理失败时就会漏掉回退。
        // 直播的两条通路由 liveTry 自己换，不能再走"代理失败换直链"的通用重试：
        // 那条会把 /rtp/ 原地址再交给 liveStart，来回重入，表现就是一串提示闪一下就进兜底。
        var live = !!(view && view.liveTried);
        var proxied = !!(view && state.playingUrl && state.playingUrl !== view.target
                && !(view.drm && view.drm.key));
        var direct = view ? originalTarget(view.target) : '';
        if (!live && !(view && view.webChannel) && proxied && !state.directTried && direct && direct !== view.target) {
            state.directTried = true;
            state.retrying = true;
            log('proxy failed, retry direct', diagUrl(direct));
            destroyEngine();
            // 常驻到出画面或再次失败为止，避免一闪而过看不到。
            showBanner('代理播放失败，已改用原始地址重试…', true);
            playByEngine(view, direct);
            return;
        }
        // FLV 现在默认走直链：直链被 CORS/防盗链挡住时，用代理再试一次。
        if (view && pickEngine(view.target) === 'flv' && !proxied && !state.proxyTried
                && (view.headerKey || Object.keys(view.headers || {}).length > 0)) {
            state.proxyTried = true;
            // 直链已经试过了，代理再失败就别绕回直链，直接进面板。
            state.directTried = true;
            state.retrying = true;
            log('flv direct failed, retry proxy');
            destroyEngine();
            showBanner('直链播放失败，已改用代理重试…', true);
            playByEngine(view, streamUrl(view.target, view.headers, view.headerKey));
            return;
        }
        // 浏览器放不出来就进兜底面板：面板上有「用本机播放器打开」「仍在网页里试」和自动交接勾选。
        if (view) showFallback(view, { hint: text });
        else tip(text);
    }


    /**
     * 静音起播后的自动开声：只在视频真正进入 playing 后试一次。
     * 起播慢时不再提前判失败；撤销静音若被浏览器暂停，恢复静音并保留点按解锁提示。
     */
    function tryAutoUnmute() {
        if (!state.autoMuted || state.unmuteTried) return;
        state.unmuteTried = true;
        try { el.video.muted = false; } catch (e) { return; }
        setTimeout(function () {
            if (!state.autoMuted) return;
            if (el.video.paused || el.video.muted) {
                // 自动开声被拒绝：恢复静音继续播，首次点按仍会开声。
                try { el.video.muted = true; } catch (e) { }
                var again = el.video.play();
                if (again && again.catch) again.catch(function () { });
                showBanner('自动开声失败，请点一下屏幕开启声音', true, 'unmute');
            } else {
                // 自动开声成功，不再要求用户额外点一次，也清掉之前的拦截提示。
                state.autoMuted = false;
                hideBanner('unmute');
                hideBanner('blocked');
            }
        }, 400);
    }

    function playVideo() {
        try { el.video.playbackRate = state.speed || 1; } catch (e) { }
        // 上一次被静音兜底后，换一集/换频道先恢复用户音量重新争取带声音起播。
        if (state.autoMuted) {
            state.autoMuted = false;
            try { el.video.muted = state.volume <= 0.001; } catch (e) { }
        }
        var promise = el.video.play();
        if (promise && promise.catch) promise.catch(function () {
            // 异步解析（尤其 webview 直播）会丢掉用户手势，Chrome 拒绝带声音自动播放。
            // 先静音起播保证出画面，播放事件到时再自动尝试开声；不能让它落到超时。
            log('autoplay blocked, retry muted');
            state.autoMuted = true;
            el.video.muted = true;
            var retry = el.video.play();
            if (retry && retry.catch) retry.catch(function () {
                showBanner('浏览器拦截了自动播放，点一下继续', true, 'blocked');
            });
            updatePlayButton();
        });
        showCtrl();
        startClock();
    }

    // 静音兜底后，任意位置第一次点按（包括控制栏按钮）都恢复声音，避免必须点画面。
    document.addEventListener('pointerdown', function () {
        if (state.wantFullscreen) {
            state.wantFullscreen = false;
            requestStageFullscreen();
        }
        if (state.bannerKind === 'blocked' || state.bannerKind === 'unmute') hideBanner();
        if (!state.autoMuted) return;
        state.autoMuted = false;
        el.video.muted = false;
        showQuickBanner('声音已开启');
        if (el.video.paused) {
            // 等本次点击的按钮逻辑先执行，避免点“暂停”时又被这里自动拉起。
            setTimeout(function () {
                if (!el.video.paused) return;
                var again = el.video.play();
                if (again && again.catch) again.catch(function () { });
            }, 0);
        }
    }, true);

    /* ---------------- 控制栏与屏显 ---------------- */

    var hideTimer = null;
    var clockTimer = null;
    var dragging = false;

    function startClock() {
        if (clockTimer) return;
        tickClock();
        clockTimer = setInterval(tickClock, 1000);
    }

    function tickClock() {
        var now = new Date();
        var mm = (now.getMinutes() < 10 ? '0' : '') + now.getMinutes();
        el.osdClock.textContent = now.getHours() + ':' + mm;
    }

    /** 屏显三项（分辨率/时间/进度）独立多选，播放时始终显示，控制栏隐藏也不收起。 */
    function applyOsdItems() {
        var items = (settings && settings.osd) || {};
        el.osdRes.hidden = !items.res;
        el.osdClock.hidden = !items.time;
        // 直播没有固定总时长，进度项只对点播生效；直播时即使勾选也不显示。
        el.osdProgress.hidden = !items.progress || !!state.liveCtx;
        el.osd.hidden = !settings || el.player.hidden || !el.playerTip.hidden
                || !(items.res || items.time || (items.progress && !state.liveCtx));
    }

    function showCtrl() {
        el.ctrl.hidden = false;
        applyOsdItems();
        if (hideTimer) clearTimeout(hideTimer);
        hideTimer = setTimeout(hideCtrl, 3000);
    }

    function hideCtrl() {
        if (hideTimer) { clearTimeout(hideTimer); hideTimer = null; }
        el.ctrl.hidden = true;
    }

    function updatePlayButton() {
        el.btnPlay.textContent = el.video.paused ? '播放' : '暂停';
    }

    function updateOsdProgress() {
        var current = el.video.currentTime || 0;
        var total = el.video.duration;
        var text = fmt(current) + ' / ' + (isFinite(total) && total > 0 ? fmt(total) : '直播');
        el.osdProgress.textContent = text;
        el.timeLabel.textContent = text;
        if (!dragging && isFinite(total) && total > 0) {
            el.seek.value = String(Math.round(current / total * 1000));
        }
    }

    function updateResolution() {
        var width = el.video.videoWidth;
        var height = el.video.videoHeight;
        el.osdRes.textContent = width && height ? width + '×' + height : '';
    }

    el.video.addEventListener('timeupdate', function () {
        if (el.video.currentTime > 0.2) markStarted();
        updateOsdProgress();
        if (state.pendingSeek > 0 && isFinite(el.video.duration) && el.video.duration > 0) {
            try { el.video.currentTime = Math.min(state.pendingSeek, Math.max(0, el.video.duration - 1)); } catch (e) { }
            state.pendingSeek = 0;
        }
        // 片头：只在起播时跳一次；续播进度已经超过片头时不动用户位置。
        if (!state.introApplied && Number(state.introSeconds) > 0
                && isFinite(el.video.duration) && el.video.duration > Number(state.introSeconds) + 1
                && el.video.currentTime > 0.1 && el.video.currentTime < Number(state.introSeconds)) {
            state.introApplied = true;
            try { el.video.currentTime = Number(state.introSeconds); } catch (e) { }
        }
        // 片尾：到达本剧设定点直接切下一集（没有下一集则允许正常播完）。
        if (Number(state.outroSeconds) > 0 && !state.outroHandled
                && isFinite(el.video.duration) && el.video.duration > Number(state.outroSeconds) + 1
                && el.video.currentTime >= el.video.duration - Number(state.outroSeconds)) {
            state.outroHandled = true;
            var next = state.index + 1;
            var list = state.liveCtx ? [] : (state.group ? state.group.episodes : []);
            if (next < list.length) switchEpisode(next);
        }
        updateHistoryProgress();
    });
    // 播完自动下一集；片尾已提前切集时 outroHandled 会拦住重复触发。
    el.video.addEventListener('ended', function () {
        var view = topView();
        if (!view || view.view !== 'play' || view.liveCtx) return;
        var list = view.group && view.group.episodes ? view.group.episodes : [];
        if (view.index + 1 < list.length) switchEpisode(view.index + 1);
    });
    function handlePlaying() {
        markStarted();
        updatePlayButton();
        if (state.autoMuted) {
            tryAutoUnmute();
            return;
        }
        if (!el.video.muted) {
            hideBanner('blocked');
            hideBanner('unmute');
        }
    }

    el.video.addEventListener('playing', handlePlaying);
    el.video.addEventListener('loadedmetadata', function () {
        updateOsdProgress();
        updateResolution();
        if (state.pendingSeek > 0 && isFinite(el.video.duration) && el.video.duration > 0) {
            try { el.video.currentTime = Math.min(state.pendingSeek, Math.max(0, el.video.duration - 1)); } catch (e) { }
            state.pendingSeek = 0;
        }
    });
    el.video.addEventListener('resize', updateResolution);
    el.video.addEventListener('play', updatePlayButton);
    el.video.addEventListener('pause', function () {
        updatePlayButton();
        updateHistoryProgress(true);
    });

    el.seek.addEventListener('input', function () {
        dragging = true;
        var total = el.video.duration;
        if (isFinite(total) && total > 0) {
            el.osdProgress.textContent = fmt(Number(el.seek.value) / 1000 * total) + ' / ' + fmt(total);
        }
    });
    el.seek.addEventListener('change', function () {
        var total = el.video.duration;
        if (isFinite(total) && total > 0) el.video.currentTime = Number(el.seek.value) / 1000 * total;
        dragging = false;
        showCtrl();
    });

    /** 倍速：控制栏选择，长按临时提到 2 倍（低于设定值时不降速）。 */
    function applySpeed(rate) {
        state.speed = Number(rate) > 0 ? Number(rate) : 1;
        if (!fastPlaying) {
            try { el.video.playbackRate = state.speed; } catch (e) { }
        }
        el.speedSelect.value = String(state.speed);
    }

    el.speedSelect.onchange = function () {
        applySpeed(el.speedSelect.value);
        localStorage.setItem('webplayer.speed', String(state.speed));
        pushStore('speed', state.speed);
    };

    el.btnPlay.onclick = function () {
        if (el.video.paused) el.video.play().catch(function () { });
        else el.video.pause();
        showCtrl();
    };
    el.btnPrev.onclick = function () { switchEpisode(state.index - 1); };
    el.btnNext.onclick = function () { switchEpisode(state.index + 1); };
    el.btnFull.onclick = function () { toggleFullscreen(); };

    function seekBy(delta) {
        var total = el.video.duration;
        var target = (el.video.currentTime || 0) + delta;
        if (isFinite(total) && total > 0) target = Math.min(total - 0.2, Math.max(0, target));
        if (target > 0) el.video.currentTime = target;
        updateOsdProgress();
        showCtrl();
    }

    /** 视频是横是竖：以真实画面宽高为准，还没拿到元数据时按横屏处理。 */
    /** requestFullscreen 返回 Promise；权限被 WebView 拒绝时要吞掉，否则会弹“页面脚本出错”。 */
    function requestStageFullscreen() {
        var stage = el.stage;
        var request = stage.requestFullscreen || stage.webkitRequestFullscreen;
        if (request) {
            try {
                var promise = request.call(stage);
                if (promise && promise.catch) return promise.then(function () { return true; }).catch(function () { return false; });
                return Promise.resolve(true);
            } catch (e) { return Promise.resolve(false); }
        }
        if (el.video.webkitEnterFullscreen) {
            try { el.video.webkitEnterFullscreen(); return Promise.resolve(true); } catch (e) { return Promise.resolve(false); }
        }
        return Promise.resolve(false);
    }

    /** 新一次起播（新剧、换剧、历史续播、换频道）恢复自动全屏；同一部剧内切集不恢复。 */
    function resetAutoFullscreen() {
        state.autoFullOff = false;
    }

    function autoFullscreen() {
        if (document.fullscreenElement || document.webkitFullscreenElement) return;
        // 用户手动退出过全屏：这部剧后面的切集不再自动进全屏，换剧起播时由 resetAutoFullscreen 恢复
        if (state.autoFullOff) return;
        // 异步解析后浏览器可能已经不认这次手势：失败先记下，等用户下一次点按时补一次，
        // 不能把 Promise 拒绝留给 window 去弹“页面脚本出错”。
        state.wantFullscreen = true;
        requestStageFullscreen().then(function (ok) {
            if (ok) {
                state.wantFullscreen = false;
                state.wasFullscreen = true;
            }
        });
    }

    function toggleFullscreen() {
        if (document.fullscreenElement || document.webkitFullscreenElement) {
            (document.exitFullscreen || document.webkitExitFullscreen || function () { }).call(document);
            return;
        }
        requestStageFullscreen();
    }

    /**
     * 不锁屏幕方向（浏览器在全屏下也常直接拒绝 lock），只把 video 画面转 -90°。
     * 转向后按屏幕长短边比缩放，保证整幅画面仍在可视区域内；转回去就清掉变换。
     */
    function applyCssRotate(deg) {
        var v = el.video;
        if (!deg) {
            v.style.transform = '';
            v.style.transformOrigin = '';
            return;
        }
        var sw = window.innerWidth || 1;
        var sh = window.innerHeight || 1;
        // 按画面内容而不是整个 video 盒子算缩放：video 在竖屏里通常上下留黑边，
        // 直接缩盒子会把实际画面越转越小。转完后要让画面“盖住”整个屏幕。
        var cw = v.videoWidth || sw;
        var ch = v.videoHeight || sh;
        var fit = Math.min(sw / cw, sh / ch);
        var dw = cw * fit;
        var dh = ch * fit;
        var scale = Math.max(sw / dh, sh / dw);
        v.style.transformOrigin = 'center center';
        v.style.transform = 'rotate(' + deg + 'deg) scale(' + scale.toFixed(4) + ')';
    }

    function resetRotate() {
        state.rotateDeg = 0;
        applyCssRotate(0);
    }

    /** 旋转按钮：全屏下在「画面转 -90°」和「恢复」之间切换，不限制次数。 */
    function rotateManually() {
        if (!(document.fullscreenElement || document.webkitFullscreenElement)
                && !el.video.webkitDisplayingFullscreen) {
            showBanner('先进入全屏，再点旋转');
            return;
        }
        state.rotateDeg = state.rotateDeg ? 0 : -90;
        applyCssRotate(state.rotateDeg);
        showHud(state.rotateDeg ? '画面已转 -90°' : '画面已恢复');
        hideHudSoon();
    }

    /** 当前是否处于全屏（含 video 元素原生全屏）。 */
    function isFullscreenNow() {
        return !!(document.fullscreenElement || document.webkitFullscreenElement || el.video.webkitDisplayingFullscreen);
    }

    function onFullscreenChange() {
        if (isFullscreenNow()) {
            state.wasFullscreen = true;
            return;
        }
        // 退出全屏一律复位，下一次全屏从正常方向开始。
        resetRotate();
        // 进入过程中的中间态不算“用户退出”；确实是从全屏退出来，才抑制后续自动全屏。
        if (!state.wasFullscreen) return;
        state.wasFullscreen = false;
        state.autoFullOff = true;
        state.wantFullscreen = false;
    }

    document.addEventListener('fullscreenchange', onFullscreenChange);
    document.addEventListener('webkitfullscreenchange', onFullscreenChange);
    // video 元素原生全屏（webkitEnterFullscreen 兜底路径）退出时也要按“用户退出”处理
    el.video.addEventListener('webkitendfullscreen', function () {
        // 刚换过媒体（切集/换线路）导致的原生全屏结束，是程序行为，不是用户退出
        if (state.videoSwapAt && Date.now() - state.videoSwapAt < 1500) {
            resetRotate();
            return;
        }
        state.wasFullscreen = true;
        onFullscreenChange();
    });

    /* ---- 手势 ---- */
    /* 单击显隐控制栏；长按 2 倍速；左右滑动快进/快退；
       竖滑分三区：左三分之一亮度（临时遮罩）、右三分之一音量、中间上滑下一集/下滑上一集。 */

    var pressTimer = null;
    var fastPlaying = false;
    var press = null;
    var tapTimer = null;
    var lastTapAt = 0;
    var lastTapX = 0;
    var hudTimer = null;

    function isControlTarget(node) {
        return !!(node && node.closest && node.closest('button, input, select, .episodes, .player-head, .fallback'));
    }

    function showHud(text) {
        if (!text) {
            el.gestureHud.hidden = true;
            return;
        }
        el.gestureHud.textContent = text;
        el.gestureHud.hidden = false;
        if (hudTimer) clearTimeout(hudTimer);
    }

    function hideHudSoon() {
        if (hudTimer) clearTimeout(hudTimer);
        hudTimer = setTimeout(function () { el.gestureHud.hidden = true; }, 600);
    }

    function fastRate() {
        return Math.max(2, Number(state.speed) || 1);
    }

    function canSeek() {
        var total = el.video.duration;
        return isFinite(total) && total > 0;
    }

    function applyBrightness(value) {
        state.brightness = Math.max(0.1, Math.min(1, value));
        el.dim.style.opacity = String(Math.round((1 - state.brightness) * 100) / 100);
    }

    var audioCtx = null;
    var audioGain = null;
    var audioFailed = false;

    /** 软件增益：系统音量本身很低时，浏览器把 video.volume 开到 1 也还是小声，
        只能把音频接到 WebAudio 的 GainNode 上再放大（>100% 部分）。失败就退回纯 video.volume。 */
    function ensureAudioBoost() {
        if (audioFailed) return false;
        var Ctx = window.AudioContext || window.webkitAudioContext;
        if (!Ctx) { audioFailed = true; return false; }
        try {
            if (!audioCtx) {
                audioCtx = new Ctx();
                var source = audioCtx.createMediaElementSource(el.video);
                audioGain = audioCtx.createGain();
                source.connect(audioGain);
                audioGain.connect(audioCtx.destination);
            }
            if (audioCtx.state === 'suspended') audioCtx.resume();
            return true;
        } catch (e) {
            audioFailed = true;
            log('audio boost off', e && e.message);
            return false;
        }
    }

    function applyVolume(value) {
        state.volume = Math.max(0, Math.min(3, value));
        var base = Math.min(1, state.volume);
        try { el.video.volume = base; } catch (e) { }
        el.video.muted = state.volume <= 0.001;
        var boost = Math.max(1, state.volume);
        if (boost > 1 && ensureAudioBoost() && audioGain) audioGain.gain.value = boost;
        else if (audioGain) audioGain.gain.value = 1;
    }

    /** 手势落点分区：左 35% 亮度、右 35% 音量、中间切集。 */
    function zoneOf(x) {
        var rect = el.stage.getBoundingClientRect();
        var ratio = rect.width > 0 ? (x - rect.left) / rect.width : 0.5;
        if (ratio < 0.35) return 'brightness';
        if (ratio > 0.65) return 'volume';
        return 'episode';
    }

    function beginPress(event) {
        if (!el.playerTip.hidden || isControlTarget(event.target)) return false;
        press = {
            id: event.pointerId,
            x: event.clientX, y: event.clientY,
            mode: '', zone: '', switched: false,
            seekTarget: el.video.currentTime || 0,
            brightness: state.brightness, volume: state.volume
        };
        try { el.stage.setPointerCapture(event.pointerId); } catch (e) { }
        if (pressTimer) clearTimeout(pressTimer);
        pressTimer = setTimeout(function () {
            if (!press) return;
            fastPlaying = true;
            try { el.video.playbackRate = fastRate(); } catch (e) { }
            showHud(fastRate() + ' 倍速播放中（松手恢复）');
        }, 500);
        return true;
    }

    function movePress(event) {
        if (!press || press.id !== event.pointerId) return;
        var dx = event.clientX - press.x;
        var dy = event.clientY - press.y;
        if (fastPlaying) { press.mode = 'fast'; return; }
        if (!press.mode) {
            if (Math.abs(dx) < 12 && Math.abs(dy) < 12) return;
            // 长按未到 500ms 就开始移动：按手势处理，取消长按计时
            if (pressTimer) { clearTimeout(pressTimer); pressTimer = null; }
            if (Math.abs(dx) > Math.abs(dy) * 1.3) press.mode = 'seek';
            else if (Math.abs(dy) > Math.abs(dx) * 1.3) {
                press.mode = 'vertical';
                press.zone = zoneOf(press.x);
            } else return;
        }
        if (press.mode === 'seek') {
            if (!canSeek()) { showHud('直播流不支持快进快退'); return; }
            var rect = el.stage.getBoundingClientRect();
            var span = Math.max(90, rect.width);
            var target = press.seekTarget + (dx / span) * 120; // 划满整屏约 ±2 分钟
            target = Math.max(0, Math.min(el.video.duration - 0.2, target));
            var diff = target - (press.seekTarget || 0);
            showHud((diff >= 0 ? '快进 +' : '快退 ') + Math.round(Math.abs(diff)) + 's → ' + fmt(target));
            press.seekTarget = target;
            return;
        }
        if (press.mode === 'vertical') {
            var height = Math.max(120, el.stage.getBoundingClientRect().height);
            if (press.zone === 'brightness') {
                applyBrightness(press.brightness - dy / height * 1.2);
                showHud('亮度 ' + Math.round(state.brightness * 100) + '%');
            } else if (press.zone === 'volume') {
                applyVolume(press.volume - dy / height * 1.2);
                showHud('音量 ' + Math.round(state.volume * 100) + '%' + (state.volume > 1.001 ? '（软件增益）' : ''));
            } else if (el.episodes.children.length > 1 && !press.switched) {
                if (Math.abs(dy) < 60) return;
                press.switched = true;
                if (dy < 0) {
                    showHud('下一集');
                    switchEpisode(state.index + 1);
                } else {
                    showHud('上一集');
                    switchEpisode(state.index - 1);
                }
            }
        }
    }

    function endPress(event) {
        if (pressTimer) { clearTimeout(pressTimer); pressTimer = null; }
        if (!press || (event && press.id !== event.pointerId)) return;
        var current = press;
        press = null;
        try { el.stage.releasePointerCapture(current.id); } catch (e) { }
        if (fastPlaying) {
            fastPlaying = false;
            try { el.video.playbackRate = state.speed || 1; } catch (e) { }
            hideHudSoon();
            showBanner('');
            return;
        }
        if (current.mode === 'seek') {
            if (canSeek() && typeof current.seekTarget === 'number') {
                el.video.currentTime = current.seekTarget;
                updateOsdProgress();
            }
            hideHudSoon();
            return;
        }
        if (current.mode === 'vertical') { hideHudSoon(); return; }
        // 没形成手势：单击显隐控制栏（延迟 260ms 以区分双击），双击全屏/退出全屏。
        if (state.bannerKind === 'blocked' || state.bannerKind === 'unmute') hideBanner();
        if (state.autoMuted) {
            state.autoMuted = false;
            el.video.muted = false;
            showQuickBanner('声音已开启');
        }
        if (el.video.paused) {
            var again = el.video.play();
            if (again && again.catch) again.catch(function () { });
        }
        var now = Date.now();
        var x = event ? event.clientX : current.x;
        if (now - lastTapAt < 300 && Math.abs(x - lastTapX) < 100) {
            if (tapTimer) { clearTimeout(tapTimer); tapTimer = null; }
            lastTapAt = 0;
            toggleFullscreen();
            return;
        }
        lastTapAt = now;
        lastTapX = x;
        if (tapTimer) clearTimeout(tapTimer);
        tapTimer = setTimeout(function () {
            tapTimer = null;
            if (el.ctrl.hidden) showCtrl(); else hideCtrl();
            updateOsdProgress();
        }, 260);
    }

    el.stage.addEventListener('pointerdown', beginPress);
    el.stage.addEventListener('pointermove', movePress);
    el.stage.addEventListener('pointerup', endPress);
    el.stage.addEventListener('pointercancel', endPress);
    /* 电脑上用鼠标左键拖动同样是 pointer 事件；顺手挡掉 <video> 的原生拖拽，避免拖出半张画面 */
    el.stage.addEventListener('dragstart', function (event) { event.preventDefault(); });
    el.stage.addEventListener('contextmenu', function (event) {
        if (!isControlTarget(event.target)) event.preventDefault();
    });

    el.fbOpen.onclick = function () { handoff(state.fallbackView, false); };
    bind(el.fbM3u, function () { handoff(state.fallbackView, true); });
    bind(el.btnLink, showLinkBox);
    bind(el.linkClose, function () { if (el.linkBox) el.linkBox.hidden = true; });
    bind(el.linkCopy, function () {
        var text = (el.linkUrl && el.linkUrl.textContent) || '';
        if (text) copyText(text, '已复制播放地址');
    });
    el.fbCopy.onclick = function () {
        var text = (el.fallbackUrl.dataset.url || '').trim();
        if (text) copyText(text, '已复制线路地址');
    };
    el.fbNative.onclick = function () {
        var view = state.fallbackView;
        if (!view) return;
        hideFallback();
        state.engineStarted = false;
        state.playingUrl = absoluteTarget(view);
        armWatchdog();
        playNative(absoluteTarget(view));
        showBanner('改用原生解码试试 · ' + shortUrl(state.playingUrl));
    };
    el.fbRetry.onclick = function () {
        var view = state.fallbackView;
        if (!view) return;
        hideFallback();
        playByEngine(view, sourceUrl(view));
    };
    el.fbRemember.onchange = function () {
        state.handoff = el.fbRemember.checked ? 'always' : 'ask';
        localStorage.setItem('webplayer.handoff', state.handoff);
        pushStore('handoff', state.handoff);
        log('handoff mode', state.handoff);
    };

    function closePlayer() {
        destroyEngine();
        hideFallback();
        showBanner('');
        // 亮度和音量是"临时"的，退出播放器就恢复，不动系统设置
        applyBrightness(1);
        applyVolume(1);
        el.gestureHud.hidden = true;
        if (el.episodeSheet) el.episodeSheet.hidden = true;
        el.player.hidden = true;
        if (clockTimer) { clearInterval(clockTimer); clockTimer = null; }
    }

    /* ---------------- 页面导航 ---------------- */

    /**
     * 列表视图：普通分类页或二级目录页。
     * 搜索页把结果存在视图里，返回时直接重绘，不用再请求一次站源。
     */
    function showList(view) {
        view = view || { view: 'list', tid: '', mode: 'list', page: 1 };
        if (state.mode === 'webhome' && state.webhome) {
            showWebHomeView();
            return;
        }
        // 海阔视图同样是一整页：从直播/书架等视图回到列表时把它重新露出来，
        // 而不是重新请求站点列表（那会让人觉得"退出去了，得刷新网页才回得来"）。
        if (state.mode === 'hiker') {
            showHikerView();
            return;
        }
        el.grid.classList.remove('text-only');
        applyStyle();
        state.tid = view.tid || '';
        state.folderName = view.name || '';
        state.filterValues = view.filterValues || {};
        el.detail.hidden = true;
        el.grid.hidden = false;
        if (view.mode === 'search' && view.items) {
            state.mode = 'search';
            state.keyword = view.keyword || '';
            el.searchInput.value = state.keyword;
            el.pager.hidden = true;
            el.cats.hidden = true;
            el.filters.hidden = true;
            renderGrid(view.items, true);
            return;
        }
        state.mode = 'list';
        state.page = view.page || 1;
        loadList(false);
    }

    /* ---------------- 站点选择：可输入，按拼音/首字母/汉字筛 ---------------- */

    /** 去掉空白并转小写：拼音输入常带空格，中文也可能误带空格。 */
    function normWord(text) {
        return String(text == null ? '' : text).toLowerCase().replace(/\s+/g, '');
    }

    /** 服务端在 config 里下发每个站点的全拼（py）与首字母（initial），中文名本身也能直接匹配。 */
    function matchSite(site, word) {
        if (!word) return true;
        var name = String(site.name || site.key || '').toLowerCase();
        if (name.indexOf(word) >= 0) return true;
        if (String(site.py || '').toLowerCase().indexOf(word) >= 0) return true;
        if (String(site.initial || '').toLowerCase().indexOf(word) >= 0) return true;
        return false;
    }

    function renderSiteList(text) {
        var word = normWord(text);
        var list = state.sites.filter(function (site) { return matchSite(site, word); });
        el.siteList.innerHTML = '';
        if (!list.length) {
            var empty = document.createElement('div');
            empty.className = 'site-empty';
            empty.textContent = '没有匹配的站点';
            el.siteList.appendChild(empty);
            return;
        }
        list.forEach(function (site) {
            var row = document.createElement('div');
            row.className = 'site-item' + (site.key === state.site ? ' current' : '');
            row.textContent = site.name || site.key;
            row.onclick = function () { selectSite(site.key); };
            el.siteList.appendChild(row);
        });
    }

    function updateSiteLabel() {
        var site = siteOf(state.site);
        el.siteLabel.textContent = site ? (site.name || site.key) : '站点';
    }

    /** 接口（配置）名称：默认表示跟随手机端当前源，选了仓库接口则只影响网页端。 */
    function updateSourceLabel() {
        el.sourceBtn.textContent = '接口：' + (state.configName || '默认');
        el.sourceBtn.title = state.configKey
                ? '当前接口仅作用于网页端，手机端仍用原来的源；点此可重新选择'
                : '当前跟随手机端源；可在这里临时切换其它仓库接口，不影响手机端';
    }

    /** 接口/仓库列表：直接在选站面板里列出来，选中后回到站点列表。 */
    function renderSourceRows(title, rows) {
        state.panelMode = 'source';
        el.siteList.innerHTML = '';
        if (title) {
            var head = document.createElement('div');
            head.className = 'site-empty';
            head.textContent = title;
            el.siteList.appendChild(head);
        }
        rows.forEach(function (item) {
            var row = document.createElement('div');
            row.className = 'site-item';
            row.textContent = item.name;
            row.onclick = item.action;
            el.siteList.appendChild(row);
        });
    }

    function showRepos() {
        state.panelMode = 'source';
        renderSourceRows('正在读取多仓…', []);
        api({ ac: 'repos' }).then(function (data) {
            var rows = [{
                name: '默认（跟随手机端当前源）',
                action: function () { applyInterface('', ''); }
            }];
            (data.repos || []).forEach(function (repo, index) {
                rows.push({
                    name: repo.name || repo.url,
                    action: function () { showDepots(index, repo.name || repo.url); }
                });
            });
            if (rows.length === 1) rows[0].name = '默认（没有配置多仓仓库）';
            renderSourceRows('选择仓库', rows);
        }).catch(function (e) {
            renderSourceRows('读取多仓失败：' + (e && e.message ? e.message : ''), [
                { name: '← 返回站点', action: function () { state.panelMode = 'site'; renderSiteList(''); } }
            ]);
        });
    }

    /** 「接口」按钮：列出 App 里保存过的点播接口历史；「多仓」仍走仓库列表。 */
    function showInterfaces() {
        state.panelMode = 'source';
        renderSourceRows('正在读取接口…', []);
        api({ ac: 'interfaces' }).then(function (data) {
            var rows = [{ name: '默认（跟随手机端当前源）', action: function () { applyInterface('', ''); } }];
            (data.interfaces || []).forEach(function (item) {
                rows.push({
                    name: item.name || item.url,
                    action: function () { applyInterface(item.url, item.name || item.url); }
                });
            });
            if (rows.length === 1) rows.push({ name: 'App 里还没有保存过的接口', action: function () { } });
            renderSourceRows('选择接口（最近使用）', rows);
        }).catch(function (e) {
            renderSourceRows('读取接口失败：' + (e && e.message ? e.message : ''), [
                { name: '← 返回站点', action: function () { state.panelMode = 'site'; renderSiteList(''); } }
            ]);
        });
    }

    function showDepots(repoIndex, repoName) {
        renderSourceRows('正在读取接口…', []);
        api({ ac: 'depots', repo: String(repoIndex) }).then(function (data) {
            var rows = [{ name: '← 返回仓库', action: showRepos }];
            (data.depots || []).forEach(function (depot) {
                rows.push({
                    name: depot.name || depot.url,
                    action: function () { applyInterface(depot.url, depot.name || depot.url); }
                });
            });
            if (rows.length === 1) rows.push({ name: '这个仓库里没有可用接口', action: function () { } });
            renderSourceRows('选择接口 · ' + repoName, rows);
        }).catch(function (e) {
            renderSourceRows('读取接口失败：' + (e && e.message ? e.message : ''), [
                { name: '← 返回仓库', action: showRepos }
            ]);
        });
    }

    /** 应用网页端接口：写入 localStorage，只作为 configKey 下发给网关，不改 VodConfig。 */
    function applyInterface(url, name) {
        state.configKey = url || '';
        state.configName = url ? (name || url) : '';
        localStorage.setItem('webplayer.configKey', state.configKey);
        localStorage.setItem('webplayer.configName', state.configName);
        pushStore('configKey', state.configKey);
        pushStore('configName', state.configName);
        closeSitePanel();
        state.panelMode = 'site';
        busy(true);
        loadConfig().then(function () {
            showBanner(url ? '已切换网页端接口：' + state.configName + '（手机端不受影响）' : '已跟随手机端当前源');
            // 直播和点播共用同一个接口选择：切换后如果正停在直播页，列表也要换成新配置的。
            var top = topView();
            if (top && top.view === 'live') {
                return api({ ac: 'live' }).then(function (data) {
                    state.lives = data.lives || [];
                    top.live = 0;
                    top.group = 0;
                    renderLive(top);
                }).catch(function (e) {
                    showBanner(e && e.message ? e.message : '直播列表加载失败');
                });
            }
            return openCurrentSite();
        }).catch(function (e) {
            showBanner(e && e.message ? e.message : '接口切换失败');
        });
    }

    function openSitePanel() {
        showBanner('');
        state.panelMode = 'site';
        el.sitePanel.hidden = false;
        el.siteFilter.value = '';
        updateSourceLabel();
        renderSiteList('');
        // 站点多时当前站点可能在列表底部；打开面板先把它滚到可视区域中间，
        // 用户一眼能看到当前位置，不用自己往下翻。
        requestAnimationFrame(centerCurrentSite);
        el.siteFilter.focus();
    }

    function centerCurrentSite() {
        var list = el.siteList;
        var current = list && list.querySelector('.site-item.current');
        if (!list || !current) return;
        var listRect = list.getBoundingClientRect();
        var rowRect = current.getBoundingClientRect();
        var target = list.scrollTop + rowRect.top - listRect.top
                - (list.clientHeight - rowRect.height) / 2;
        list.scrollTop = Math.max(0, target);
    }

    function closeSitePanel() {
        el.sitePanel.hidden = true;
    }

    /** 切站点：跟原来的下拉一致，切完回首页列表；目录内换站时 openFolder 会自己处理。 */
    function selectSite(key) {
        if (!key) return;
        closeSitePanel();
        var changed = state.site !== key;
        var site = siteOf(key);
        var webHome = isWebHomeSite(site);
        state.site = key;
        state.style = site.style || null;
        syncWebhomeMediaFilter();
        rememberSite(key);
        if (!webHome) api({ ac: 'site', site: key }).catch(function () { });
        updateSiteLabel();
        applyStyle();
        if (webHome) {
            state.tid = '';
            state.folderName = '';
            state.classes = [];
            state.filters = {};
            state.filterValues = {};
            state.mode = 'webhome';
            state.keyword = '';
            state.page = 1;
            el.searchInput.value = '';
            stack = [{ view: 'list', tid: '', mode: 'list', page: 1 }];
            try { history.replaceState({ i: 0 }, ''); } catch (e) { }
            return openWebHome(key);
        }
        // 海阔小程序源：网页端一律用海阔视图渲染（不看手机端的视图设置）。
        // 少了这一支，切过去会先走 loadList 出原生列表，要刷新或点首页才变成海阔视图。
        if (isHikerSite(site)) {
            state.tid = '';
            state.folderName = '';
            state.classes = [];
            state.filters = {};
            state.filterValues = {};
            state.keyword = '';
            state.page = 1;
            el.searchInput.value = '';
            stack = [{ view: 'list', tid: '', mode: 'hiker', page: 1 }];
            try { history.replaceState({ i: 0 }, ''); } catch (e) { }
            return openHikerView(key);
        }
        hideWebHome();
        if (!changed) return;
        state.tid = '';
        state.folderName = '';
        state.classes = [];
        state.filters = {};
        state.filterValues = {};
        state.mode = 'list';
        state.keyword = '';
        state.page = 1;
        el.searchInput.value = '';
        stack = [{ view: 'list', tid: '', mode: 'list', page: 1 }];
        try { history.replaceState({ i: 0 }, ''); } catch (e) { }
        loadList(true);
    }

    el.siteBtn.onclick = function (event) {
        event.stopPropagation();
        if (el.sitePanel.hidden) openSitePanel();
        else closeSitePanel();
    };
    el.sitePanel.onclick = function (event) { event.stopPropagation(); };
    if (el.webhomeReload) el.webhomeReload.onclick = function () {
        if (!state.webhome) return openWebHome(state.site);
        reloadWebHomeCurrent();
    };
    if (el.webhomeMediaFilter) {
        syncWebhomeMediaFilter();
        el.webhomeMediaFilter.onchange = function () {
            var value = el.webhomeMediaFilter.value == null ? '' : el.webhomeMediaFilter.value;
            saveWebhomeMediaFilter(value);
            showBanner(value.trim() ? ('嗅探关键词：' + value.trim()) : '嗅探不限制媒体格式');
        };
        el.webhomeMediaFilter.onkeydown = function (event) {
            if (event.key === 'Enter') {
                event.preventDefault();
                el.webhomeMediaFilter.blur();
            }
        };
    }
    if (el.webhomeEpisodes) el.webhomeEpisodes.onclick = packageWebHomeEpisodes;
    if (el.webhomeSniff) el.webhomeSniff.onclick = sniffWebHome;
    if (el.webhomeOpen) el.webhomeOpen.onclick = function () {
        var previewUrl = state.webhome && (state.webhome.frameUrl || state.webhome.lastUrl || state.webhome.pageUrl || state.webhome.url);
        if (!previewUrl) return;
        try { window.open(previewUrl, '_blank', 'noopener'); } catch (e) { showBanner('浏览器阻止了新窗口'); }
    };
    if (el.webhomeClose) el.webhomeClose.onclick = function () {
        hideWebHome();
        showWebHomeMsg('');
        showBanner('已关闭 WebHome 页面，可重新选择站点');
    };
    el.btnRotate.onclick = rotateManually;
    el.sourceBtn.onclick = showInterfaces;
    el.repoBtn.onclick = showRepos;
    el.siteFilter.oninput = function () {
        if (state.panelMode !== 'site') return;
        renderSiteList(el.siteFilter.value);
    };
    el.siteFilter.onkeydown = function (event) {
        if (event.key === 'Escape') { closeSitePanel(); el.siteBtn.focus(); return; }
        if (event.key !== 'Enter') return;
        event.preventDefault();
        var first = state.sites.filter(function (site) { return matchSite(site, normWord(el.siteFilter.value)); })[0];
        if (first) selectSite(first.key);
    };
    document.addEventListener('click', function () { if (!el.sitePanel.hidden) closeSitePanel(); });

    el.btnHistory.onclick = function () { openLibrary('history'); };
    el.btnFavorites.onclick = function () { openLibrary('favorites'); };
    el.btnSettings.onclick = function () { openSettings(); };
    document.getElementById('settingsClose').onclick = function () { el.settingsBox.hidden = true; };
    document.getElementById('setAutoFull').onchange = function () { settings.autoFullscreen = this.checked; saveSettings(); };
    document.getElementById('setOsdRes').onchange = function () { settings.osd.res = this.checked; saveSettings(); applyOsdItems(); };
    document.getElementById('setOsdTime').onchange = function () { settings.osd.time = this.checked; saveSettings(); applyOsdItems(); };
    document.getElementById('setOsdProgress').onchange = function () { settings.osd.progress = this.checked; saveSettings(); applyOsdItems(); };
    document.getElementById('setSearchScope').onchange = function () { settings.searchScope = this.value; saveSettings(); };
    document.getElementById('settingsReset').onclick = function () {
        settings = defaultSettings();
        saveSettings();
        openSettings();
    };
    el.btnEpisodes.onclick = function () {
        el.episodeSheet.hidden = !el.episodeSheet.hidden;
        renderEpisodeSheet();
    };
    el.btnIntro.onclick = function () { saveSeriesTiming('intro'); };
    el.btnOutro.onclick = function () { saveSeriesTiming('outro'); };
    document.getElementById('epSheetClose').onclick = function () { el.episodeSheet.hidden = true; };

    state.speed = Number(localStorage.getItem('webplayer.speed')) || 1;
    state.brightness = 1;
    state.volume = 1;
    try { el.speedSelect.value = String(state.speed); } catch (e) { }

    el.btnLive.onclick = function () { openLive(); };
    el.btnFile.onclick = function () { openFile(''); };
    el.btnSmb.onclick = function () { openSmb('', '', ''); };
    el.btnBooks.onclick = function () { openBooks(); };
    el.readBack.onclick = function () { flushReadScroll(true); history.back(); };
    el.readBackFloat.onclick = function () { flushReadScroll(true); history.back(); };
    el.readPrev.onclick = function () { goChapter(-1); };
    el.readNext.onclick = function () { goChapter(1); };
    el.readChapters.onchange = function () {
        if (!readView || !readView.id) return;
        flushReadScroll(true);
        pushView({ view: 'read', id: readView.id, title: readView.title, chapter: Number(this.value) || 0 });
        applyView();
    };

    el.searchForm.onsubmit = function (event) {
        event.preventDefault();
        var scope = (settings && settings.searchScope) || 'current';
        // 只有“当前源”才必须用 WebHome 页面内搜索；选择全部/标签时应继续走站源搜索。
        if (state.mode === 'webhome' && scope === 'current') {
            showBanner('当前源是 WebHome 站点，请使用页面内搜索；也可以把搜索范围切到全部/标签');
            return;
        }
        var word = el.searchInput.value.trim();
        if (!word) {
            hideWebHomeOverlay();
            state.mode = 'list';
            return loadList(true);
        }
        // 只要存在 WebHome 覆盖层就收起：搜索范围不是当前源时也要看到网页搜索结果，
        // 不能只依赖 applyView 对 state.mode 的判断。
        hideWebHomeOverlay();
        state.mode = 'search';
        state.keyword = word;
        state.folderName = '';
        applyStyle();
        pushView({ view: 'list', mode: 'search', keyword: word, items: [], tid: '', site: state.site, page: 1 });
        el.pager.hidden = true;
        el.cats.hidden = true;
        el.filters.hidden = true;
        runSearch(word);
    };

    /** 站点名里的分组标签：方括号 [听]、竖线 | PQ，与 App 的分组规则一致。 */
    function siteGroups(site) {
        var name = String(site && site.name || '');
        var groups = [];
        var bracket = /\[([^\]]+)\]/g;
        var match;
        while ((match = bracket.exec(name))) if (match[1].trim()) groups.push(match[1].trim());
        var pipe = name.match(/[|｜]\s*([^|｜]+?)\s*$/);
        if (pipe && pipe[1].trim()) groups.push(pipe[1].trim());
        return groups.filter(function (one, index) { return groups.indexOf(one) === index; });
    }

    function searchTags() {
        var tags = [];
        (state.sites || []).forEach(function (site) {
            siteGroups(site).forEach(function (tag) { if (tags.indexOf(tag) < 0) tags.push(tag); });
        });
        return tags;
    }

    /** 搜索范围选项跟着当前接口的站点名实时重建；接口切走后旧标签自动回落到当前源。 */
    function fillSearchScopes() {
        if (!settings) return;
        var wanted = settings.searchScope || 'current';
        var options = [{ value: 'current', label: '当前源' }, { value: 'all', label: '全部源' }];
        searchTags().forEach(function (tag) { options.push({ value: 'tag:' + tag, label: '标签：' + tag }); });
        var exists = options.some(function (one) { return one.value === wanted; });
        if (!exists) { settings.searchScope = 'current'; saveSettings(); wanted = 'current'; }
        var select = document.getElementById('setSearchScope');
        if (!select) return;
        select.innerHTML = '';
        options.forEach(function (one) {
            var option = document.createElement('option');
            option.value = one.value;
            option.textContent = one.label;
            select.appendChild(option);
        });
        select.value = wanted;
    }

    function searchableSites() {
        return (state.sites || []).filter(function (site) { return Number(site.searchable) === 1; });
    }

    function runSearch(word) {
        var view = topView();
        if (view && view.view === 'list' && view.mode === 'search') {
            view.keyword = word;
            view.items = [];
        }
        busy(true);
        hideBanner();
        var scope = (settings && settings.searchScope) || 'current';
        var sites;
        var webHomeCurrent = isWebHomeSite(siteOf(state.site));
        function serverSites(list) {
            return list.filter(function (site) { return !isWebHomeSite(site); });
        }
        if (scope === 'current') {
            sites = [state.site];
        } else if (scope.indexOf('tag:') === 0) {
            var tag = scope.substring(4);
            sites = serverSites(searchableSites().filter(function (site) { return siteGroups(site).indexOf(tag) >= 0; })).map(function (site) { return site.key; });
            if (!sites.length) { busy(false); showBanner('没有站点属于这个标签'); return Promise.resolve(); }
        } else {
            sites = serverSites(searchableSites()).map(function (site) { return site.key; });
            if (!webHomeCurrent && sites.indexOf(state.site) >= 0) {
                sites.splice(sites.indexOf(state.site), 1);
                sites.unshift(state.site);
            }
            if (!sites.length) { busy(false); showBanner('没有可搜索的站点'); return Promise.resolve(); }
        }
        showBanner(scope === 'current' ? '正在搜索当前源…' : '正在按所选范围搜索…', true);
        var merged = [];
        var seen = {};
        var chain = Promise.resolve();
        sites.forEach(function (siteKey) {
            chain = chain.then(function () {
                return searchSite(siteKey, word).then(function (list) {
                    decorate(list, siteKey);
                    list.forEach(function (one) {
                        var id = siteKey + '|' + (one.vod_id || one.vod_name);
                        if (seen[id]) return;
                        seen[id] = true;
                        merged.push(one);
                    });
                    renderGrid(merged, true);
                    var v = topView();
                    if (v && v.view === 'list' && v.mode === 'search') v.items = merged;
                }).catch(function (e) { log('搜索源失败', siteKey, e && e.message); });
            });
        });
        return chain.then(function () {
            hideBanner();
            if (!merged.length) showBanner('没有搜到结果');
        }).finally(function () { busy(false); });
    }

    function searchSite(siteKey, word, tid) {
        var params = { key: siteKey, wd: word, quick: 1, pg: 1 };
        if (tid) params.t = tid;
        return api(params).then(function (data) {
            return data.list || [];
        });
    }

    /** 当前站没结果时串行补搜其他可搜站点，最多 3 个，避免把手机端并发压满。 */
    function searchOthers(word) {
        var candidates = state.sites.filter(function (site) {
            return site.key !== state.site && Number(site.searchable) === 1;
        }).slice(0, 3);
        if (!candidates.length) {
            renderGrid([]);
            showBanner('当前站点没有结果，其他站点也不可搜索');
            return Promise.resolve();
        }
        showBanner('当前站点没有结果，正在搜索其他站点…', true);
        var found = [];
        var chain = Promise.resolve();
        candidates.forEach(function (site) {
            chain = chain.then(function () {
                if (found.length) return null;
                return searchSite(site.key, word).then(function (list) {
                    if (list.length) {
                        decorate(list, site.key);
                        found = list;
                    }
                }).catch(function (e) {
                    log('搜索其他站点失败', site.key, e && e.message);
                });
            });
        });
        return chain.then(function () {
            renderGrid(found, true);
            showBanner(found.length ? '已在其他站点找到结果' : '所有站点都没有找到相关内容');
        });
    }

    function decorate(list, siteKey) {
        var site = siteOf(siteKey);
        list.forEach(function (item) {
            item.__site = siteKey;
            item.__siteName = site.name || siteKey;
        });
    }

    el.btnHome.onclick = function () {
        if (state.mode === 'webhome') {
            openWebHome(state.site);
            return;
        }
        // 海阔源的「站点首页」就是海阔视图本身，没有可落地的网页列表首页：
        // 点首页必须回到海阔视图，否则用户只能刷新整个网页才进得去。
        if (isHikerSite(siteOf(state.site))) {
            if (state.mode !== 'hiker') { openHikerView(state.site); return; }
            // 已经在海阔视图里：交给它自己一路退回栈底，父页面不重开 iframe（否则丢当前位置）。
            if (stack.length > 1) {
                pendingHome = true;
                homeHops = stack.length - 1;
                history.go(-(stack.length - 1));
            }
            // 海阔视图可能正被书架/历史/直播盖着，首页必须把它露回来。
            showHikerView();
            postHikerFrame({ type: 'hiker-home' });
            return;
        }
        state.mode = 'list';
        state.tid = '';
        state.folderName = '';
        state.page = 1;
        el.searchInput.value = '';
        pendingHome = true;
        homeHops = Math.max(0, stack.length - 1);
        if (stack.length > 1) history.go(-(stack.length - 1));
        else { pendingHome = false; closePlayer(); loadList(true); }
    };

    el.btnBack.onclick = function () {
        // 海阔视图确实在眼前：它的层级在 iframe 自己的页面栈里，转给它处理。
        // 被书架/历史/直播盖住时不能转，否则父页面栈再也退不动。
        if (hikerVisible()) { postHikerFrame({ type: 'hiker-back' }); return; }
        if (stack.length > 1) history.back();
        else { closePlayer(); showList(topView()); }
    };

    el.prevPage.onclick = function () {
        if (state.page <= 1) return;
        state.page--;
        var view = topView();
        if (view && view.view === 'list') view.page = state.page;
        loadList(false, true);
    };
    el.nextPage.onclick = function () {
        state.page++;
        var view = topView();
        if (view && view.view === 'list') view.page = state.page;
        loadList(false, true);
    };

    // 脚本在初始化前就抛出时，页面只会剩一个空壳、接口一条都不发，
    // 现场看起来就是「点啥都没反应、日志也没有」。这里把错误直接甩到屏幕上。
    var fatalTimer = null;
    function showFatal(message) {
        try {
            var text = String(message || '未知错误');
            // 「Script error.」是跨域脚本被浏览器抹掉细节后的通用文案，没有任何定位价值，
            // 只在控制台留痕，不往屏幕上甩红条。
            if (/^Script error\.?$/i.test(text.trim())) return;
            var box = document.getElementById('bootError');
            if (!box) {
                box = document.createElement('div');
                box.id = 'bootError';
                // 贴底显示：顶部导航和搜索框必须能点，错误不能再盖住它们。
                box.style.cssText = 'position:fixed;left:8px;right:8px;bottom:64px;z-index:99;'
                        + 'max-height:28vh;overflow:auto;padding:10px 12px;border-radius:10px;'
                        + 'background:rgba(122,29,29,.96);color:#fff;font-size:12px;line-height:1.5;'
                        + 'white-space:pre-wrap;box-shadow:0 4px 16px rgba(0,0,0,.4);';
                box.onclick = function () { box.hidden = true; };
                document.body.appendChild(box);
            }
            if (box.textContent === '页面脚本出错：' + text && !box.hidden) return;
            box.textContent = '页面脚本出错（点此关闭）：' + text;
            box.hidden = false;
            if (fatalTimer) clearTimeout(fatalTimer);
            fatalTimer = setTimeout(function () { box.hidden = true; }, 10000);
        } catch (e) { }
    }
    window.addEventListener('error', function (event) {
        var text = 'window error ' + (event.message || 'unknown') +
            (event.filename ? ' @' + event.filename + ':' + event.lineno + ':' + event.colno : '') +
            (event.error && event.error.stack ? ' stack=' + event.error.stack : '');
        log(text);
        remoteLog(text);
        showFatal((event.message || 'unknown') + (event.filename ? ' @' + event.filename + ':' + event.lineno : ''));
    });
    window.addEventListener('unhandledrejection', function (event) {
        var reason = event.reason;
        var text = 'unhandled rejection ' + ((reason && (reason.stack || reason.message)) || String(reason));
        log(text);
        remoteLog(text);
        showFatal((reason && (reason.stack || reason.message)) || String(reason));
    });

    /** 手机端拉回来的设置要覆盖内存里的初始值，否则启动后仍然按旧缓存走。 */
    function applyStoredState() {
        state.configKey = localStorage.getItem('webplayer.configKey') || '';
        state.configName = localStorage.getItem('webplayer.configName') || '';
        state.speed = Number(localStorage.getItem('webplayer.speed')) || 1;
        state.handoff = localStorage.getItem('webplayer.handoff') === 'always' ? 'always' : 'ask';
        try { el.speedSelect.value = String(state.speed); } catch (e) { }
    }

    /** 启动时问一次服务端：书架是否为空、局域网里有没在线的 SMB 主机。 */
    function refreshCaps() {
        fetch(withToken('/webplayer/features'), { cache: 'no-store' })
                .then(function (res) { return res.ok ? res.json() : null; })
                .then(function (data) {
                    if (!data) return;
                    state.capsAt = Date.now();
                    state.caps = { books: data.books !== false, smb: data.smb !== false };
                    if (settings) applyLayout();
                })
                .catch(function () { });
    }

    function startWebPlayer() {
        loadSettings();
        refreshCaps();
        applyOsdItems();
        updatePlayButton();
        startPlayQueue();
        try { history.replaceState({ i: 0 }, ''); } catch (e) { }
        try {
            loadConfig().then(function () { return openCurrentSite(); }).catch(function (e) {
                showBanner(e.message || '连接手机端失败');
                log('boot failed', e && e.message);
            });
        } catch (e) {
            showFatal((e && (e.stack || e.message)) || String(e));
        }
    }

    // 先拉手机端同一令牌下的持久化数据，再初始化；拉取失败或超时就退回本地缓存。
    hydrateStore().finally(function () {
        applyStoredState();
        startWebPlayer();
    });
})();
