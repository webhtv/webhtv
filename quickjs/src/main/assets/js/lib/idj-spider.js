/* iDuanJu idj1 → webhtv 站源适配器（在 idj-prelude.js 与插件源码之后执行）
 * 插件源码里的 export default 已被替换为 globalThis.__IDJ__ = {...}，这里把 idj1 的接口
 * 映射成 CatVod JS 站点协议需要的 JSON 字符串。
 *
 * 三类插件按能力区分（插件 manifest 的 type 决定，宿主没把 manifest 交给 JS，所以看方法）：
 *   novel：有 chapters()+content() → detail 把章节当剧集，play 返回 novel://{title,content}
 *   comic：有 pages()             → detail 把章节当剧集，play 返回 pics://url1&&url2
 *   video：有 play()              → 原来的短剧/视频路径，play 返回可播放直链
 * 直播、弹幕、代理变换仍不在本适配器范围内。
 */
(function () {
  'use strict';
  var plugin = globalThis.__IDJ__;
  if (!plugin || typeof plugin !== 'object') throw new Error('idj 插件没有导出默认对象');

  var KIND = detectKind(plugin);

  function detectKind(p) {
    if (typeof p.chapters === 'function' && typeof p.content === 'function') return 'novel';
    if (typeof p.pages === 'function') return 'comic';
    return 'video';
  }

  function need(name) {
    if (typeof plugin[name] !== 'function') {
      var e = new Error('插件未实现 ' + name + '()');
      e.code = 'E_UNSUPPORTED';
      throw e;
    }
  }

  function text(v, max) {
    if (v === null || v === undefined) return '';
    if (typeof v === 'object') return '';
    return String(v).trim().slice(0, max || 2000);
  }

  function itemId(o) { return text(o && o.id, 2000); }

  /** 正文段落/图片地址不能按 2000 字截断，单独给一个长文本取值。 */
  function longText(v, max) {
    if (v === null || v === undefined) return '';
    if (typeof v === 'object') return '';
    return String(v).trim().slice(0, max || 200000);
  }

  /** 章节 → 剧集（CatVod 用 episodes 承载章节目录，小说/漫画都只有一组）。 */
  function episodesOf(list, nameKey) {
    var out = [];
    (Array.isArray(list) ? list : []).forEach(function (c, i) {
      var id = text(c && c.id, 2000);
      if (!id) return;
      var name = (text(c && c[nameKey], 80) || text(c && c.title, 80) || text(c && c.name, 80)
        || ('第' + (i + 1) + (KIND === 'comic' ? '话' : '章'))).replace(/[#$]/g, ' ');
      out.push({ name: name, id: id });
    });
    return out;
  }


  function item(o) {
    return {
      vod_id: itemId(o),
      vod_name: text(o && o.title, 200),
      vod_pic: text(o && o.cover, 2000),
      vod_remarks: text(o && o.remarks, 40),
      vod_content: text(o && o.desc, 4000),
      vod_actor: Array.isArray(o && o.actors) ? o.actors.map(function (x) { return text(x, 60); }).filter(Boolean).join(' ') : '',
      type_name: text(o && o.group, 40)
    };
  }

  function items(res) {
    var list = res && Array.isArray(res.items) ? res.items : [];
    return list.map(item).filter(function (o) { return o.vod_id && o.vod_name; });
  }

  function pageBody(res, p) {
    var list = items(res);
    var more = !!(res && res.hasMore) && list.length > 0;
    return JSON.stringify({
      page: p,
      pagecount: more ? p + 1 : p,
      limit: list.length,
      total: more ? 0 : (p - 1) * list.length + list.length,
      list: list
    });
  }

  function parsePage(p) {
    var n = Number(p);
    return isFinite(n) && n > 0 ? Math.floor(n) : 1;
  }

  function token(itemIdRaw, line, epId) {
    var json = JSON.stringify([itemIdRaw, line, epId]);
    try { return 'b64:' + host.codec.base64Encode(json); } catch (e) { return encodeURIComponent(json); }
  }

  function parseToken(value) {
    var raw = String(value || '');
    try {
      var json = raw.indexOf('b64:') === 0 ? host.codec.base64Decode(raw.slice(4)) : decodeURIComponent(raw);
      var arr = JSON.parse(json);
      if (Array.isArray(arr) && arr.length >= 3) return { id: String(arr[0]), line: String(arr[1]), ep: String(arr[2]) };
    } catch (e) {}
    // 兼容手写的 `name$id` 形式：只有一集时仍可播
    return null;
  }

  var spider = {
    init: async function (ext) {
      if (typeof plugin.init === 'function') await plugin.init({});
      return '';
    },
    home: async function (filter) {
      need('home');
      var res = await plugin.home({});
      var cats = res && Array.isArray(res.categories) ? res.categories : [];
      var classes = cats.map(function (c) {
        return { type_id: text(c && c.id, 200), type_name: text(c && c.name, 40) };
      }).filter(function (c) { return c.type_id && c.type_name; });
      var body = { class: classes, filters: {}, list: items(res) };
      globalThis.__IDJ_HOME__ = body.list;
      return JSON.stringify(body);
    },
    homeVod: async function () {
      return JSON.stringify({ list: globalThis.__IDJ_HOME__ || [] });
    },
    category: async function (tid, pg, filter, extend) {
      need('category');
      var p = parsePage(pg);
      var res = await plugin.category({ id: text(tid, 200), page: p, filters: {} });
      return pageBody(res, p);
    },
    search: async function (key, quick, pg) {
      need('search');
      var p = parsePage(pg);
      var res = await plugin.search({ keyword: text(key, 200), page: p });
      return pageBody(res, p);
    },
    detail: async function (id) {
      need('detail');
      var bookId = text(id, 2000);
      var res = await plugin.detail({ id: bookId });
      if (!res || !text(res.title)) throw hostError('E_PARSE', '插件未返回详情');
      var groups = [];
      if (KIND === 'novel') {
        // 小说的目录走 chapters()，detail() 只给书名/作者/封面/简介。
        need('chapters');
        var toc = await plugin.chapters({ id: bookId });
        var chapters = toc && Array.isArray(toc.chapters) ? toc.chapters : [];
        if (!chapters.length) throw hostError('E_NOT_FOUND', '目录为空');
        groups.push({ name: '正文', eps: episodesOf(chapters, 'title') });
      } else if (KIND === 'comic') {
        var comicChapters = Array.isArray(res.chapters) ? res.chapters : [];
        if (!comicChapters.length) throw hostError('E_NOT_FOUND', '目录为空');
        groups.push({ name: '章节', eps: episodesOf(comicChapters, 'name') });
      } else {
        var lines = Array.isArray(res.lines) ? res.lines : [];
        lines.forEach(function (line) {
          var eps = Array.isArray(line && line.episodes) ? line.episodes : [];
          var name = text(line && line.name, 40) || '默认';
          var mapped = [];
          eps.forEach(function (ep, i) {
            var eid = text(ep && ep.id, 2000);
            if (!eid) return;
            mapped.push({
              name: (text(ep && ep.name, 80) || ('第' + (i + 1) + '集')).replace(/[#$]/g, ' '),
              id: eid
            });
          });
          if (mapped.length) groups.push({ name: name, eps: mapped });
        });
      }
      var from = [];
      var url = [];
      groups.forEach(function (g) {
        if (!g.eps.length) return;
        from.push(g.name);
        url.push(g.eps.map(function (ep) {
          return ep.name + '$' + token(bookId, g.name, ep.id);
        }).join('#'));
      });
      return JSON.stringify({
        list: [{
          vod_id: bookId,
          vod_name: text(res.title, 200),
          vod_pic: text(res.cover, 2000),
          vod_content: text(res.desc, 4000),
          vod_director: text(res.director, 80),
          vod_actor: Array.isArray(res.actors) ? res.actors.map(function (x) { return text(x, 60); }).filter(Boolean).join(' ') : '',
          vod_year: text(res.year, 10),
          vod_area: text(res.area, 40),
          vod_remarks: text(res.remarks || res.latestChapter, 40),
          vod_play_from: from.join('$$$'),
          vod_play_url: url.join('$$$')
        }]
      });
    },
    play: async function (flag, id, vipFlags) {
      var tk = parseToken(id);
      if (!tk) throw hostError('E_PARSE', '无效的剧集 id');

      if (KIND === 'novel') {
        // 小说：一整章正文以 novel://{title,content} 返回，宿主阅读器直接渲染，不再走播放器。
        need('content');
        var ch = await plugin.content({ id: tk.id, bookId: tk.id, chapterId: tk.ep });
        var paras = [];
        var plist = ch && Array.isArray(ch.paragraphs) ? ch.paragraphs : [];
        plist.forEach(function (p) {
          var t = longText(p && p.text, 20000);
          if (t) paras.push(t);
        });
        if (!paras.length && ch && ch.content) {
          longText(ch.content, 200000).split(/\r?\n/).forEach(function (line) {
            var t = line.trim();
            if (t) paras.push(t);
          });
        }
        if (!paras.length) throw hostError('E_NOT_FOUND', '这一章没有正文');
        return JSON.stringify({
          parse: 0,
          url: 'novel://' + JSON.stringify({
            title: text(ch && ch.title, 200) || '',
            content: paras.join('\n')
          })
        });
      }

      if (KIND === 'comic') {
        // 漫画：一章是一组图片，pics://url1&&url2，宿主漫画阅读器接管。
        need('pages');
        var pgs = await plugin.pages({ id: tk.id, mangaId: tk.id, chapterId: tk.ep });
        var imgs = pgs && Array.isArray(pgs.images) ? pgs.images : [];
        var urls = [];
        imgs.forEach(function (im) {
          var u = longText(im && im.url, 4000);
          if (/^https?:\/\//i.test(u)) urls.push(u);
        });
        if (!urls.length) throw hostError('E_NOT_FOUND', '本章没有图片');
        return JSON.stringify({ parse: 0, url: 'pics://' + urls.join('&&') });
      }

      need('play');
      var res = await plugin.play({ line: tk.line, episodeId: tk.ep, id: tk.id });
      var streams = res && Array.isArray(res.streams) ? res.streams : [];
      var usable = streams.filter(function (s) { return s && /^https?:\/\//i.test(text(s.url, 2000)); });
      if (!usable.length) throw hostError('E_UNSUPPORTED', '插件没有返回可播放地址');
      var first = usable[0];
      var headers = {};
      if (first.headers && typeof first.headers === 'object') {
        Object.keys(first.headers).forEach(function (k) {
          var v = first.headers[k];
          if (typeof v === 'string' && !/[\r\n]/.test(v)) headers[k] = v;
        });
      }
      // 插件按 TVBox 约定用 parse 说明这条地址的性质：0=直链可直放，1=播放页，需要宿主嗅探。
      // 以前这里写死 parse:0，把插件的意图吞掉，播放页地址被当直链直接播 → 必然失败。
      var wantParse = Number(first.parse);
      var needParse = wantParse === 1;
      var body = {
        parse: needParse ? 1 : 0,
        url: text(first.url, 2000),
        header: JSON.stringify(headers)
      };
      // format 只有直链才可信（hls/mp4）；要嗅探时真实格式由宿主嗅探结果决定，不能先写死。
      if (!needParse && typeof first.format === 'string' && /^(hls|mp4)$/i.test(first.format.trim())) {
        body.format = first.format.trim().toLowerCase();
      }
      if (Array.isArray(res.subtitles) && res.subtitles.length) {
        body.subtitles = res.subtitles.map(function (s) {
          return { url: text(s && s.url, 2000), name: text(s && (s.name || s.lang), 40), lang: text(s && s.lang, 20) };
        }).filter(function (s) { return s.url; });
      }
      return JSON.stringify(body);
    },
    destroy: function () { return ''; }
  };

  function hostError(code, message) {
    var e = new Error(message);
    e.code = code;
    return e;
  }

  globalThis.__JS_SPIDER__ = spider;
})();
