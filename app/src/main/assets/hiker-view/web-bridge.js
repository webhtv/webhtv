/*
 * 海阔视图的浏览器端宿主替身。
 *
 * 页面本身（app.js / render.js / focus.js）与手机端是同一份，它只认识一个 hikerHost：
 *   invoke(id, method, payload)  异步调用，跑完回调 HikerView.onResult(id)
 *   take(id)                     同步取一段 Base64 结果，取完返回 '#end'
 *   action(name, arg)            页面主动告知宿主（toast / external / exit）
 *
 * 手机端由 Java 注入 hikerHost；网页端没有这层注入，就用这个文件把三个方法接到
 * /webplayer/hiker 上——取数与点击仍然在手机里跑，浏览器只负责渲染。
 *
 * 播放：结果里带 vod / url 时不在 iframe 里播，postMessage 给外层的网播页面处理。
 */
(function (global) {
    'use strict';
    // 手机端 WebView 已经注入 hikerHost，下面这套网页替身就不需要装；但**不能整段 return**：
    // hikerLog 也在这个文件里定义（在文件末尾），一 return 就等于它从来没被定义过——
    // app.js 的取证日志都写在 `if (global.hikerLog)` 里，条件恒假，整份日志里一条 js 日志都没有
    //（连 console 兜底那条也没有，因为它同样挂在 hikerLog 里）。这里只摘掉「替身」和「自启动」。
    var injected = !!global.hikerHost;

    var CHUNK = 48000;
    var API = '/webplayer/hiker';
    var site = '';
    var configKey = '';
    var slots = Object.create(null);

    function query() {
        var search = (global.location && global.location.search) || '';
        var out = {};
        search.replace(/^\?/, '').split('&').forEach(function (pair) {
            if (!pair) return;
            var at = pair.indexOf('=');
            var key = decodeURIComponent(at < 0 ? pair : pair.slice(0, at));
            var value = decodeURIComponent(at < 0 ? '' : pair.slice(at + 1));
            out[key] = value;
        });
        return out;
    }

    var initial = query();
    site = initial.site || '';
    configKey = initial.configKey || '';
    var token = initial.k || '';

    function url(params) {
        var list = [];
        for (var key in params) {
            if (!Object.prototype.hasOwnProperty.call(params, key)) continue;
            var value = params[key];
            if (value === undefined || value === null || value === '') continue;
            list.push(encodeURIComponent(key) + '=' + encodeURIComponent(value));
        }
        if (site && !params.site) list.push('site=' + encodeURIComponent(site));
        if (configKey && !params.configKey) list.push('configKey=' + encodeURIComponent(configKey));
        if (token && !params.k) list.push('k=' + encodeURIComponent(token));
        return API + (list.length ? '?' + list.join('&') : '');
    }

    /** 与 Java 侧一致：整串 Base64，take 按块切片，前端循环取到 '#end'。 */
    function encode(text) {
        // 规则结果是 UTF-8 中文，btoa 只能吃 Latin-1，所以先转义再编码。
        return global.btoa(unescape(encodeURIComponent(String(text == null ? '' : text))));
    }

    function fetchJson(params) {
        return global.fetch(url(params), { credentials: 'same-origin', cache: 'no-store' }).then(function (res) {
            return res.text().then(function (text) {
                var data;
                try {
                    data = text ? JSON.parse(text) : {};
                } catch (e) {
                    throw new Error('服务返回的不是 JSON（HTTP ' + res.status + '）');
                }
                if (data && data.error) throw new Error(data.error);
                if (!res.ok) throw new Error('服务返回 HTTP ' + res.status);
                return data || {};
            });
        });
    }

    /** 播放类结果交给外层页面：iframe 里不放播放器，播放仍由网播页面自己那套负责。 */
    function forward(result) {
        var playing = !!(result && (result.vod || result.url));
        // 取证：网页端「点了一集没反应」时，要能分清是这一步没走到，还是外层没接到。
        // iframe 自己没法在控制台留痕，只能借主页面那条 /webplayer/log 上报。
        try {
            var p = global.fetch('/webplayer/log?k=' + encodeURIComponent(token) + '&m=' + encodeURIComponent(
                'hiker forward playing=' + (playing ? 1 : 0)
                + ' vodLen=' + (result && result.vod ? String(result.vod).length : 0)
                + ' url=' + (result && result.url ? '1' : '0')), {credentials: 'same-origin'});
            if (p && p.catch) p.catch(function () {});
        } catch (e) {
        }
        if (!playing) return result;
        try {
            if (global.parent && global.parent !== global) {
                global.parent.postMessage({
                    type: 'hiker-play',
                    site: site,
                    vod: result.vod || '',
                    url: result.url || '',
                    name: result.name || '',
                    pic: result.pic || '',
                    episode: result.episode || '',
                    header: result.header || null,
                    // 本集自带的嗅探规则（video:// 的 videoRules/videoExcludeRules）：
                    // 外层要靠它去嗅探，漏传等于规则给的挑地址条件不生效。
                    playerRule: result.playerRule || ''
                }, '*');
            }
        } catch (e) {
        }
        return { playing: true };
    }

    // 只有网页端才装这套替身；手机端的 hikerHost 是 Java 注入的，覆盖会打断 invoke/take 的分块协议。
    if (!injected) global.hikerHost = {
        invoke: function (requestId, method, payload) {
            // page 里的方法名就是后端的 ac：open / state / refresh / back / more / click / change。
            var body = {};
            try {
                body = payload ? JSON.parse(payload) : {};
            } catch (e) {
                body = {};
            }
            var params = { ac: method, site: site, configKey: configKey };
            if (body && body.index !== undefined) params.index = body.index;
            if (body && body.value !== undefined) params.value = body.value;
            fetchJson(params).then(function (result) {
                var data = forward(result);
                slots[requestId] = encode(JSON.stringify(data || {}));
                if (global.HikerView && global.HikerView.onResult) global.HikerView.onResult(requestId);
            }).catch(function (e) {
                slots[requestId] = encode(JSON.stringify({ error: (e && e.message) || String(e) }));
                if (global.HikerView && global.HikerView.onResult) global.HikerView.onResult(requestId);
            });
        },
        take: function (requestId) {
            var body = slots[requestId];
            if (body === undefined || body === null) return '#end';
            if (body === '') {
                delete slots[requestId];
                return '#end';
            }
            var chunk = body.slice(0, CHUNK);
            slots[requestId] = body.slice(CHUNK);
            return chunk;
        },
        action: function (name, arg) {
            if (name === 'external' && arg) {
                try {
                    global.open(arg, '_blank');
                } catch (e) {
                }
                return;
            }
            if (name === 'exit') {
                try {
                    if (global.parent && global.parent !== global) {
                        global.parent.postMessage({ type: 'hiker-exit', site: site }, '*');
                    }
                } catch (e) {
                }
                return;
            }
            if (name === 'toast' && global.HikerView && global.HikerView.toast) {
                global.HikerView.toast(arg || '');
            }
        }
    };

    /** 调试上报：手机端走宿主桥（hikerHost.log → 宿主调试日志），网页端退回 /webplayer/log。
     *  控制台只当最后兜底：实测 WebView 的 console 消息一条都没落进调试日志，不能拿它当取证通道。 */
    global.hikerLog = function (message) {
        var text = String(message || '');
        if (!text) return;
        // 1) 走宿主桥：手机端 hikerHost 是 Java 注入的，log() 会直接写进宿主的调试日志。
        //    不能指望 console：实测整份日志里 WebView 的 console 消息一条都没有落地。
        try {
            if (global.hikerHost && global.hikerHost.log) {
                global.hikerHost.log(text);
                return;
            }
        } catch (e) {
        }
        // 2) 网页端（http/https）没有桥，退回 /webplayer/log 上报。
        //    file:// 下的海阔视图没有这个接口，发了也必然 404，所以只按协议判断。
        if (global.location && global.location.protocol !== 'file:') {
            try {
                var p = global.fetch('/webplayer/log?k=' + encodeURIComponent(token) + '&m=' + encodeURIComponent(text),
                    {credentials: 'same-origin'});
                if (p && p.catch) p.catch(function () {});
            } catch (e) {
            }
        }
        // 3) 兜底留给控制台（实测不产出，但留着不占成本）。
        try {
            if (global.console && global.console.log) global.console.log(text);
        } catch (e) {
        }
    };

    // 手机端由 Java 在页面加载完后调 HikerView.start；只有网页端才由这里自启动一次。
    // 主题跟浏览器一致（海阔视图本来就跟随系统深浅色）。
    function boot() {
        if (injected) return;
        if (!global.HikerView || !global.HikerView.start) return;
        var dark = true;
        try {
            dark = !(global.matchMedia && global.matchMedia('(prefers-color-scheme: light)').matches);
        } catch (e) {
        }
        global.HikerView.start({ tv: false, theme: dark ? 'dark' : 'light' });
    }

    if (document.readyState === 'complete') global.setTimeout(boot, 0);
    else global.addEventListener('load', boot);
}(window));
