/* webhtv网页播放器前端：界面与播放器选型，解析/解密/请求头全部由手机端负责。 */
(function () {
    'use strict';

    var TOKEN = new URLSearchParams(location.search).get('k') || '';
    var API = '/webplayer/api';
    var STREAM = '/webplayer/stream';
    var STORE = '/webplayer/store';
    var STORE_KEYS = {
        settings: 'webplayer.settings', site: 'webplayer.site', speed: 'webplayer.speed',
        handoff: 'webplayer.handoff', configKey: 'webplayer.configKey', configName: 'webplayer.configName'
    };

    var state = {
        sites: [], site: '', style: null, page: 1, tid: '', mode: 'list', keyword: '',
        engine: null, group: null, index: 0, item: null, liveCtx: null, autoMuted: false,
        unmuteTried: false, bannerKind: '', progressTimer: null, progressMark: null,
        pendingSeek: 0, wantFullscreen: false, titleLines: 0, handoff: 'ask', lastProbe: null, fallbackView: null, hlsNativeTried: false,
        webPageProbe: null,
        configKey: localStorage.getItem('webplayer.configKey') || '',
        configName: localStorage.getItem('webplayer.configName') || '',
        panelMode: 'site',
        rotateDeg: 0,
        searchScope: 'current'
    };
    var SETTINGS_KEY = 'webplayer.settings';
    var settings = null;

    var el = {
        btnHome: document.getElementById('btnHome'),
        btnLive: document.getElementById('btnLive'),
        btnFile: document.getElementById('btnFile'),
        btnSmb: document.getElementById('btnSmb'),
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
        cats: document.getElementById('cats'),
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
        episodeSheet: document.getElementById('episodeSheet'),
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

    function pushView(view) {
        stack.push(view);
        try { history.pushState({ i: stack.length - 1 }, ''); } catch (e) { }
    }

    window.addEventListener('popstate', function (evt) {
        var value = evt && evt.state ? evt.state.i : undefined;
        var index = typeof value === 'number' ? value : -1;
        if (index < 0 || index >= stack.length) return;
        stack.length = index + 1;
        if (pendingHome) {
            pendingHome = false;
            stack = [{ view: 'list', tid: '', mode: 'list', page: 1 }];
        }
        applyView();
    });

    function topView() {
        return stack[stack.length - 1];
    }

    function applyView() {
        var view = topView() || { view: 'list', tid: '', mode: 'list', page: 1 };
        if (view.view === 'list') {
            closePlayer();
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
            playOrder: ['play', 'episodes', 'prev', 'next', 'speed', 'full', 'link', 'rotate'],
            playHidden: [],
            homeOrder: ['site', 'search', 'home', 'live', 'file', 'smb', 'history', 'favorites', 'settings'],
            homeHidden: [],
            homeOrderVersion: 3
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
        // 设置永远允许排序但禁止隐藏。
        settings.homeHidden = (settings.homeHidden || []).filter(function (key) { return key !== 'settings'; });
        applyLayout();
    }

    function saveSettings() {
        try { localStorage.setItem(SETTINGS_KEY, JSON.stringify(settings)); } catch (e) { }
        pushStore('settings', settings);
        applyLayout();
    }

    var HOME_BUTTONS = { home: 'btnHome', search: 'searchForm', live: 'btnLive', file: 'btnFile', smb: 'btnSmb', history: 'btnHistory', favorites: 'btnFavorites', site: 'sitePick', settings: 'btnSettings' };
    var PLAY_BUTTONS = { play: 'btnPlay', episodes: 'btnEpisodes', prev: 'btnPrev', next: 'btnNext', speed: 'speedSelect', full: 'btnFull', link: 'btnLink', rotate: 'btnRotate' };

    function applyLayout() {
        var i, key, node;
        for (i = 0; i < settings.homeOrder.length; i++) {
            key = settings.homeOrder[i];
            node = document.getElementById(HOME_BUTTONS[key]);
            if (!node) continue;
            node.style.order = String(i);
            node.style.display = settings.homeHidden.indexOf(key) >= 0 ? 'none' : '';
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
        var playLabels = { play: '播放/暂停', episodes: '选集', prev: '上一集', next: '下一集', speed: '倍速', full: '全屏', link: '链接', rotate: '旋转' };
        var homeLabels = { home: '首页', search: '搜索框', live: '直播', file: '本地', smb: 'SMB', history: '历史', favorites: '收藏', site: '站点', settings: '设置' };
        var rebuild = function () {
            settingsList(document.getElementById('setPlayButtons'), playLabels, settings.playOrder, settings.playHidden, function () { saveSettings(); rebuild(); });
            settingsList(document.getElementById('setHomeButtons'), homeLabels, settings.homeOrder, settings.homeHidden, function () { saveSettings(); rebuild(); }, ['settings']);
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
        if (!item || !item.vod_id) return null;
        var record = {
            vod_id: item.vod_id, vod_name: item.vod_name || '', vod_pic: item.vod_pic || '',
            vod_remarks: item.vod_remarks || '', type_name: item.type_name || '', __site: item.__site || state.site,
            time: Date.now(), position: 0, duration: 0, groupFlag: '', epIndex: 0, epName: ''
        };
        if (extra) for (var k in extra) if (extra[k] !== undefined && extra[k] !== null) record[k] = extra[k];
        return record;
    }

    function rememberHistory(item, extra) {
        var record = itemRecord(item, extra);
        if (!record) return;
        var list = libraryItems('history').filter(function (one) { return !(one.vod_id === record.vod_id && one.__site === record.__site); });
        list.unshift(record);
        saveLibrary('history', list.slice(0, 200));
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
            epName: view.ep && view.ep.name || view.title || ''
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

    function isFavorite(item) {
        var record = itemRecord(item);
        if (!record) return false;
        return libraryItems('favorites').some(function (one) { return one.vod_id === record.vod_id && one.__site === record.__site; });
    }

    function toggleFavorite(item) {
        var record = itemRecord(item);
        if (!record) return false;
        var list = libraryItems('favorites');
        var index = -1;
        list.forEach(function (one, i) { if (one.vod_id === record.vod_id && one.__site === record.__site) index = i; });
        if (index >= 0) list.splice(index, 1); else list.unshift(record);
        saveLibrary('favorites', list);
        return index < 0;
    }

    function openLibrary(kind) {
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

    /** 历史卡片直接按上次的线路/集数和进度起播，不再先进详情页。 */
    function resumeHistory(record) {
        if (!record || !record.vod_id) return;
        busy(true);
        api({ key: record.__site, ids: record.vod_id }).then(function (data) {
            var item = (data.list || [])[0];
            if (!item) throw new Error('详情为空');
            item.__site = record.__site;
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

    /* ---------------- 基础工具 ---------------- */

    function log() {
        var args = [].slice.call(arguments);
        var text = args.map(function (v) { return String(v); }).join(' ');
        try { console.log.apply(console, ['[webplayer]'].concat(args)); } catch (e) { }
        // 浏览器控制台用户拿不到；关键失败同时发到手机端日志端点，方便一次性排查。
        if (/hls error|probe failed|watchdog|fallback|video error|web resolve failed/i.test(text)) remoteLog(text);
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
        return request(API, params);
    }

    function request(path, params, timeout) {
        var query = qs(params);
        var url = withToken(path + (query ? '?' + query : ''));
        log('api', query);
        // 请求必须能失败：没有超时的时候，手机端一旦卡住，页面就是一个永远的转圈和「点啥都没反应」。
        var controller = typeof AbortController !== 'undefined' ? new AbortController() : null;
        var wait = timeout || 12000;
        var timer = controller ? setTimeout(function () { controller.abort(); }, wait) : null;
        var init = { credentials: 'same-origin' };
        if (controller) init.signal = controller.signal;
        return fetch(url, init).then(function (res) {
            if (timer) clearTimeout(timer);
            if (res.status === 401) throw new Error('令牌无效，请在手机端重新复制链接');
            return res.text().then(function (text) {
                var data;
                try { data = JSON.parse(text); } catch (e) { throw new Error('服务返回了非 JSON 内容'); }
                if (data && data.error) throw new Error(data.error);
                return data;
            });
        }).catch(function (e) {
            if (timer) clearTimeout(timer);
            if (e && e.name === 'AbortError') throw new Error('手机端 ' + Math.round(wait / 1000) + ' 秒没有响应（服务可能没运行或解析太慢）');
            throw e;
        });
    }

    /** 封面：站内代理地址才带令牌；站外 http 图片原样加载，绝不把令牌带给第三方。 */
    function imgUrl(pic) {
        if (!pic) return '';
        return pic.charAt(0) === '/' ? withToken(pic) : pic;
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

    function streamUrl(target, headers) {
        var url = STREAM + '?u=' + encodeURIComponent(target);
        if (headers && Object.keys(headers).length) url += '&h=' + encodeURIComponent(JSON.stringify(headers));
        return withToken(url);
    }

    /** 直播转封装入口：手机端把 RTP 重封装成 MPEG-TS。 */
    function liveUrl(target, headers) {
        var url = '/webplayer/live?u=' + encodeURIComponent(target);
        if (headers && Object.keys(headers).length) url += '&h=' + encodeURIComponent(JSON.stringify(headers));
        return withToken(url);
    }

    function cencUrl(target, headers, key) {
        var url = '/webplayer/cenc?u=' + encodeURIComponent(target) + '&key=' + encodeURIComponent(key);
        if (headers && Object.keys(headers).length) url += '&h=' + encodeURIComponent(JSON.stringify(headers));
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

    /* ---------------- 列表 ---------------- */

    function loadList(reset, toTop) {
        if (reset) state.page = 1;
        // 翻页是换了一屏内容：必须回到顶部，否则第一眼看到的是上一页翻到底的位置。
        if (toTop) {
            try { window.scrollTo(0, 0); } catch (e) { }
            el.grid.scrollTop = 0;
        }
        busy(true);
        return api({ key: state.site, t: state.tid, pg: state.page }).then(function (data) {
            renderCats(data.class || []);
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
        if (state.mode !== 'list') { el.cats.hidden = true; return; }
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

    function folderRootTid() {
        var view = topView();
        return (view && view.folderTid) || state.tid;
    }

    /** 选分类：同步到当前视图，这样返回上一级时能还原 tid，而不是拿旧的分类去请求。 */
    function selectTid(tid) {
        var view = topView();
        if (view && view.view === 'list') { view.tid = tid; view.page = 1; }
        state.tid = tid;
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
            var img = document.createElement('img');
            img.loading = 'lazy';
            img.alt = item.vod_name || '';
            img.src = imgUrl(item.vod_pic);
            img.onerror = function () { img.style.visibility = 'hidden'; };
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
            card.appendChild(img);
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
        pushView({ view: 'list', tid: tid, folderTid: tid, name: item.vod_name || '目录', mode: 'list', page: 1 });
        applyView();
    }

    /* ---------------- 详情 ---------------- */

    function openDetail(id, siteKey) {
        if (!id) return;
        busy(true);
        api({ key: siteKey, ids: id }).then(function (data) {
            var item = (data.list || [])[0];
            if (!item) throw new Error('详情为空');
            item.__site = siteKey;
            pushView({ view: 'detail', site: siteKey, item: item });
            renderDetail(item);
        }).catch(function (e) {
            showBanner(e.message || '详情加载失败');
        }).finally(function () { busy(false); });
    }

    function renderDetail(item) {
        if (!item) return;
        state.item = item;
        el.grid.hidden = true;
        el.pager.hidden = true;
        el.cats.hidden = true;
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
        var fav = document.createElement('button');
        fav.className = 'ghost';
        fav.type = 'button';
        fav.textContent = isFavorite(item) ? '★ 已收藏' : '☆ 收藏';
        fav.onclick = function () {
            var added = toggleFavorite(item);
            fav.textContent = added ? '★ 已收藏' : '☆ 收藏';
            showBanner(added ? '已加入收藏' : '已取消收藏');
        };
        info.appendChild(fav);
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
        var ep = group.episodes[index];
        busy(true);
        api({ key: item.__site || state.site, flag: group.flag, id: ep.url }).then(function (data) {
            hideFallback();
            hideBanner();
            var target = pickTarget(data.url !== undefined ? data.url : data.urls);
            if (!target) throw new Error('站源返回的播放地址无法识别（可能是本地文件或 SMB，网页端不支持）');
            if (!/^http/i.test(target)) {
                tip('这条是本地文件或 SMB 线路，网页端暂不支持，请在手机端播放。');
                return;
            }
            if (data.drm && !data.drm.key) {
                tip('该线路是加密源，但站源没有给出密钥，网页端无法解密；请换一条线路。');
                return;
            }
            if (Number(data.parse) === 1 && !looksLikeMedia(target)) {
                var sniffView = { view: 'play', item: item, group: group, index: index, ep: ep,
                    target: target, headers: pickHeaders(data.header || data.headers), drm: data.drm || null, title: ep.name || '' };
                state.fallbackView = sniffView;
                showFallback(sniffView, {
                    hint: '该线路需要站点解析（嗅探），网页端只能取到站源给的原始地址；下面是实际地址，可复制到支持嗅探的播放器。',
                    noHandoff: true
                });
                return;
            }
            var view = {
                view: 'play', item: item, group: group, index: index, ep: ep,
                target: target, headers: pickHeaders(data.header || data.headers), drm: data.drm || null,
                title: ep.name || '', fullTitle: (item.vod_name || '') + (ep.name ? ' - ' + ep.name : ''),
                seekTo: Number(opts.seekTo) || 0
            };
            rememberHistory(item, {
                position: view.seekTo, duration: 0, groupFlag: group.flag || '',
                epIndex: index, epName: ep.name || ''
            });
            pushView(view);
            openPlayerFrom(view);
            if (opts.forceFullscreen || (settings && settings.autoFullscreen)) autoFullscreen();
        }).catch(function (e) {
            tip(e.message || '播放失败');
        }).finally(function () { busy(false); });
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
        el.player.hidden = false;
        el.playerTip.hidden = true;
        el.video.style.display = '';
        el.ctrl.hidden = false;
        el.playerTitle.textContent = view.title || '';
        state.group = view.group;
        state.index = view.index;
        state.item = view.item;
        state.liveCtx = view.liveCtx || null;
        state.pendingSeek = Number(view.seekTo) || 0;
        applyOsdItems();
        renderPlayerEpisodes();
        startVideo(view);
    }

    function renderPlayerEpisodes() {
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

    function renderEpisodeSheet() {
        if (!el.episodeSheet || el.episodeSheet.hidden) return;
        var live = !!state.liveCtx;
        var list = live ? liveChannels(state.liveCtx) : (state.group ? state.group.episodes : []);
        if (el.epSheetTitle) el.epSheetTitle.textContent = live ? '选频道' : '选集';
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

    function switchEpisode(index) {
        var view = stack[stack.length - 1];
        if (!view || view.view !== 'play') return;
        if (view.liveCtx) {
            var channels = liveChannels(view.liveCtx);
            if (index >= 0 && index < channels.length) playLiveChannel(view.liveCtx, index, view);
            return;
        }
        var item = view.item;
        var group = view.group;
        if (index < 0 || index >= group.episodes.length) return;
        busy(true);
        api({ key: item.__site || state.site, flag: group.flag, id: group.episodes[index].url }).then(function (data) {
            hideFallback();
            hideBanner();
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
        }).catch(function (e) {
            showBanner(e.message || '切换失败');
        }).finally(function () { busy(false); });
    }

    /* ---------------- 直播 ---------------- */

    /** 直播列表来自手机端已加载的直播配置：线路 → 分组 → 频道。 */
    function openLive() {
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
        pushView({ view: 'file', path: path || '' });
        applyView();
    }

    function renderFile(view) {
        el.detail.hidden = true;
        el.grid.hidden = false;
        el.pager.hidden = true;
        el.cats.hidden = false;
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
        pushView({ view: 'smb', host: host || '', share: share || '', path: path || '' });
        applyView();
    }

    function renderSmb(view) {
        el.detail.hidden = true;
        el.grid.hidden = false;
        el.pager.hidden = true;
        el.cats.hidden = false;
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
        if (state.engine) {
            try { state.engine.destroy(); } catch (e) { }
            state.engine = null;
        }
        el.video.onerror = null;
        try {
            el.video.pause();
            el.video.removeAttribute('src');
            el.video.load();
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
        if (view.drm && view.drm.key) return cencUrl(view.target, view.headers, view.drm.key);
        var headers = view.headers || {};
        var engine = pickEngine(view.target);
        // flv.js 用 fetch/XHR 拉流，代理反而容易卡在 chunked 上；FLV 一律先直链，
        // 直链失败再退回代理（在 failPlay 里做，不在这里预判）。
        if (engine === 'flv') return view.target;
        if (engine === 'live') return liveUrl(view.target, headers);
        var needProxy = Object.keys(headers).length > 0
                || engine === 'hls' || engine === 'mpegts' || engine === 'auto';
        return needProxy ? streamUrl(view.target, view.headers) : view.target;
    }

    var probeCache = {};

    /**
     * 起播前探测容器/编码：MKV、HEVC 交给浏览器基本是黑屏，
     * 探测失败或超时一律按"可播"处理，绝不用探测结果去挡播放。
     */
    function probeTarget(target, headers) {
        var key = (target || '') + '|' + JSON.stringify(headers || {});
        if (probeCache[key]) return Promise.resolve(probeCache[key]);
        var guess = { supported: true, container: 'unknown', codec: 'unknown', live: true, hint: '' };
        var call = request('/webplayer/probe', { u: target, h: JSON.stringify(headers || {}) })
                .then(function (data) {
                    var info = {
                        supported: data.supported !== false,
                        container: data.container || 'unknown',
                        codec: data.codec || 'unknown',
                        live: data.live !== false,
                        hint: data.hint || ''
                    };
                    probeCache[key] = info;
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
        destroyEngine();
        updateOsdProgress();
        hideFallback();
        state.fallbackView = view;
        state.directTried = false;
        state.proxyTried = false;
        state.hlsNativeTried = false;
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
        probeTarget(view.target, view.headers).then(function (info) {
            state.lastProbe = info;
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
        var route = (view.drm && view.drm.key) ? '解密流'
                : (url === view.target ? '直链播放' : '代理播放');
        showBanner(route + ' · ' + shortUrl(url));
        log('engine', engine, container || '', route, view.target ? view.target.substring(0, 80) : '');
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
        hls.on(window.Hls.Events.ERROR, function (event, data) {
            if (!data) return;
            var response = data.response || {};
            var detail = 'hls error type=' + (data.type || '') + ' details=' + (data.details || '')
                    + ' fatal=' + !!data.fatal + ' code=' + (response.code || '')
                    + ' text=' + String(response.text || '').slice(0, 80)
                    + ' url=' + diagUrl(response.url || data.url || (data.frag && data.frag.url) || '')
                    + ' src=' + diagUrl(el.video.currentSrc || '');
            log(detail);
            if (!data.fatal) return;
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
            playVideo();
        });
        hls.on(window.Hls.Events.FRAG_LOADED, function () { retry = 0; markStarted(); });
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
                        ? streamUrl(view.target, view.headers)
                        : liveUrl(view.target, view.headers || {}));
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
        // 探测出的地址是网页（需要站点嗅探）时，交给本机播放器没有意义，只保留复制。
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
                && Object.keys(view.headers || {}).length > 0) {
            state.proxyTried = true;
            // 直链已经试过了，代理再失败就别绕回直链，直接进面板。
            state.directTried = true;
            state.retrying = true;
            log('flv direct failed, retry proxy');
            destroyEngine();
            showBanner('直链播放失败，已改用代理重试…', true);
            playByEngine(view, streamUrl(view.target, view.headers));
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
        updateHistoryProgress();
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

    function autoFullscreen() {
        if (document.fullscreenElement || document.webkitFullscreenElement) return;
        // 异步解析后浏览器可能已经不认这次手势：失败先记下，等用户下一次点按时补一次，
        // 不能把 Promise 拒绝留给 window 去弹“页面脚本出错”。
        state.wantFullscreen = true;
        requestStageFullscreen().then(function (ok) {
            if (ok) state.wantFullscreen = false;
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

    function onFullscreenChange() {
        // 退出全屏一律复位，下一次全屏从正常方向开始。
        if (!(document.fullscreenElement || document.webkitFullscreenElement)) resetRotate();
    }

    document.addEventListener('fullscreenchange', onFullscreenChange);
    document.addEventListener('webkitfullscreenchange', onFullscreenChange);
    el.video.addEventListener('webkitendfullscreen', resetRotate);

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
        el.grid.classList.remove('text-only');
        applyStyle();
        state.tid = view.tid || '';
        state.folderName = view.name || '';
        el.detail.hidden = true;
        el.grid.hidden = false;
        if (view.mode === 'search' && view.items) {
            state.mode = 'search';
            state.keyword = view.keyword || '';
            el.searchInput.value = state.keyword;
            el.pager.hidden = true;
            el.cats.hidden = true;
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
        el.siteFilter.focus();
    }

    function closeSitePanel() {
        el.sitePanel.hidden = true;
    }

    /** 切站点：跟原来的下拉一致，切完回首页列表；目录内换站时 openFolder 会自己处理。 */
    function selectSite(key) {
        if (!key) return;
        closeSitePanel();
        var changed = state.site !== key;
        state.site = key;
        state.style = siteOf(key).style || null;
        rememberSite(key);
        api({ ac: 'site', site: key }).catch(function () { });
        updateSiteLabel();
        applyStyle();
        if (!changed) return;
        state.tid = '';
        state.folderName = '';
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
    document.getElementById('epSheetClose').onclick = function () { el.episodeSheet.hidden = true; };

    state.speed = Number(localStorage.getItem('webplayer.speed')) || 1;
    state.brightness = 1;
    state.volume = 1;
    try { el.speedSelect.value = String(state.speed); } catch (e) { }

    el.btnLive.onclick = function () { openLive(); };
    el.btnFile.onclick = function () { openFile(''); };
    el.btnSmb.onclick = function () { openSmb('', '', ''); };

    el.searchForm.onsubmit = function (event) {
        event.preventDefault();
        var word = el.searchInput.value.trim();
        if (!word) { state.mode = 'list'; return loadList(true); }
        state.mode = 'search';
        state.keyword = word;
        state.folderName = '';
        applyStyle();
        pushView({ view: 'list', mode: 'search', keyword: word, items: [], tid: '', site: state.site, page: 1 });
        el.pager.hidden = true;
        el.cats.hidden = true;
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
        if (scope === 'current') {
            sites = [state.site];
        } else if (scope.indexOf('tag:') === 0) {
            var tag = scope.substring(4);
            sites = searchableSites().filter(function (site) { return siteGroups(site).indexOf(tag) >= 0; }).map(function (site) { return site.key; });
            if (!sites.length) { busy(false); showBanner('没有站点属于这个标签'); return Promise.resolve(); }
        } else {
            sites = searchableSites().map(function (site) { return site.key; });
            sites = sites.filter(function (key, index) { return index === 0 || key !== state.site; });
            if (sites.indexOf(state.site) >= 0) sites.splice(sites.indexOf(state.site), 1);
            sites.unshift(state.site);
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
        state.mode = 'list';
        state.tid = '';
        state.folderName = '';
        state.page = 1;
        el.searchInput.value = '';
        pendingHome = true;
        if (stack.length > 1) history.go(-(stack.length - 1));
        else { pendingHome = false; closePlayer(); loadList(true); }
    };

    el.btnBack.onclick = function () {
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
        log('window error', event.message);
        showFatal((event.message || 'unknown') + (event.filename ? ' @' + event.filename + ':' + event.lineno : ''));
    });
    window.addEventListener('unhandledrejection', function (event) {
        var reason = event.reason;
        log('unhandled rejection', reason && reason.message);
        showFatal((reason && (reason.stack || reason.message)) || String(reason));
    });
    window.addEventListener('unhandledrejection', function (event) {
        log('unhandled rejection', event.reason && event.reason.message);
    });

    /** 手机端拉回来的设置要覆盖内存里的初始值，否则启动后仍然按旧缓存走。 */
    function applyStoredState() {
        state.configKey = localStorage.getItem('webplayer.configKey') || '';
        state.configName = localStorage.getItem('webplayer.configName') || '';
        state.speed = Number(localStorage.getItem('webplayer.speed')) || 1;
        state.handoff = localStorage.getItem('webplayer.handoff') === 'always' ? 'always' : 'ask';
        try { el.speedSelect.value = String(state.speed); } catch (e) { }
    }

    function startWebPlayer() {
        loadSettings();
        applyOsdItems();
        updatePlayButton();
        try { history.replaceState({ i: 0 }, ''); } catch (e) { }
        try {
            loadConfig().then(function () { return loadList(true); }).catch(function (e) {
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
