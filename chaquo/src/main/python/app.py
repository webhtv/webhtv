import requests
import os
import contextlib
import tempfile
import textwrap
import sys
from importlib.machinery import SourceFileLoader
from importlib.util import module_from_spec, spec_from_file_location, spec_from_loader
from itertools import count
import ast
import json
import hashlib
import sys
import types
import uuid


_entry_ids = count()


def spider(cache, source, file_name=None):
    name = file_name or os.path.basename(source)
    path = cache + '/' + name
    content = textwrap.dedent(source).encode()
    writeFile(path, content)
    prefix = '_webhtv_spider_' + name.split('.', 1)[0] + '_'
    entry_name = prefix + str(next(_entry_ids))
    while entry_name in sys.modules:
        entry_name = prefix + str(next(_entry_ids))
    spec = spec_from_file_location(entry_name, path, loader=SourceFileLoader(entry_name, path))
    module = module_from_spec(spec)
    owner = (entry_name, module)
    sys.modules[entry_name] = module
    try:
        # Compile these bytes, not a shared cache file another instance can replace.
        exec(compile(content, path, 'exec', dont_inherit=True), module.__dict__)
        return module.Spider(), owner
    except BaseException:
        _unregister_entry(owner)
        raise


def _unregister_entry(owner):
    name, module = owner
    if sys.modules.get(name) is module:
        del sys.modules[name]


def writeFile(path, content):
    # Write to a scratch file and rename it into place.  open(path, 'wb') truncates
    # immediately, so a failure part-way through (for example a full disk) would
    # leave a truncated script behind -- and this is the same cache file that
    # Loader.source() falls back to when the network is unavailable, so the last
    # working copy would be destroyed too.  rename() is atomic, so a reader never
    # observes a half-written script.
    if not isinstance(content, (bytes, bytearray)):
        content = str(content).encode()
    parent = os.path.dirname(path) or '.'
    handle = None
    temp = None
    try:
        os.makedirs(parent, exist_ok=True)
        # A unique scratch name per write: two threads writing the same script must
        # not share one temp file, or their bytes interleave and both lose.
        handle, temp = tempfile.mkstemp(dir=parent, prefix=os.path.basename(path) + '.', suffix='.tmp')
        with os.fdopen(handle, 'wb') as f:
            handle = None
            f.write(content)
            f.flush()
            os.fsync(f.fileno())
        os.replace(temp, path)
    except BaseException:
        # Never leave a partial scratch file next to the script we failed to replace.
        if handle is not None:
            with contextlib.suppress(OSError):
                os.close(handle)
        if temp is not None:
            with contextlib.suppress(OSError):
                os.remove(temp)
        raise


REDIRECT_TIMEOUT = 10
REDIRECT_MAX_HOPS = 10


def redirect(url, timeout=REDIRECT_TIMEOUT, maxHops=REDIRECT_MAX_HOPS, verify=True):
    # Manual redirect following, so it needs the two guards requests applies for us:
    # a per-hop timeout (a stalled server used to hang the calling thread forever)
    # and a hop limit (a redirect loop used to recurse until RecursionError).
    # verify defaults to True because each hop target comes from a remote Location
    # header: following those with TLS verification disabled lets a man-in-the-middle
    # choose the next URL.  Callers that genuinely need a self-signed host can pass
    # verify=False explicitly.
    if maxHops < 1:
        raise ValueError('redirect needs maxHops >= 1')
    for _ in range(maxHops):
        rsp = requests.get(url, allow_redirects=False, timeout=timeout, verify=verify)
        location = rsp.headers.get('Location')
        if not location:
            return rsp
        url = location
    raise ValueError(f'too many redirects (limit {maxHops})')


def spider_with_version(cache, source, file_name=None):
    name = file_name or os.path.basename(source)
    path = cache + '/' + name
    snapshot = textwrap.dedent(source).encode()
    writeFile(path, snapshot)
    instance, owner = spider(cache, source, name)
    instance._webhtv_entry_owner = owner
    return instance, hashlib.sha256(snapshot).hexdigest()

def spider_entry_owner(instance):
    return getattr(instance, '_webhtv_entry_owner', None)


def spider_from_snapshot(cache, snapshot, file_name):
    name = file_name.split('.')[0]
    path = cache + '/' + file_name
    if not isinstance(snapshot, bytes):
        snapshot = bytes(int(value) & 255 for value in snapshot)
    writeFile(path, snapshot)
    code = compile(snapshot, path, "exec")
    spec = spec_from_loader(name, SourceFileLoader(name, path))
    module = module_from_spec(spec)
    sys.modules[name] = module
    try:
        exec(code, module.__dict__)
        instance = module.Spider()
        instance._webhtv_entry_owner = (name, module)
        return instance
    except BaseException:
        sys.modules.pop(name, None)
        raise


_LOCAL_BRIDGE_NAMES = {"Proxy", "getProxyUrl", "getCache", "setCache", "delCache", "removeCache"}
_LOCAL_BRIDGE_MODULES = {"java", "com", "android", "threading", "multiprocessing", "subprocess"}


def _preload_code(source, path):
    tree = ast.parse(source, filename=path)
    for node in ast.walk(tree):
        if isinstance(node, ast.Attribute) and node.attr in _LOCAL_BRIDGE_NAMES:
            return None
        if isinstance(node, ast.Name) and node.id in _LOCAL_BRIDGE_NAMES:
            return None
        if isinstance(node, ast.alias) and (node.name in _LOCAL_BRIDGE_NAMES
                                            or node.name.split('.')[0] in _LOCAL_BRIDGE_MODULES):
            return None
        if isinstance(node, ast.ImportFrom) and (node.module or "").split('.')[0] in _LOCAL_BRIDGE_MODULES:
            return None
    return compile(tree, path, "exec")


def _no_local_bridge(*args, **kwargs):
    raise RuntimeError("local proxy/cache unavailable while preparing another episode")


def preload_player_content(path, site_key, extend, flag, episode, vip_flags, snapshot=None):
    if snapshot is None:
        with open(path, "rb") as source:
            snapshot = source.read()
    if not isinstance(snapshot, (str, bytes)):
        snapshot = bytes(int(value) & 255 for value in snapshot)
    code = _preload_code(snapshot, path)
    if code is None:
        return None
    name = "_webhtv_preload_" + uuid.uuid4().hex
    module = types.ModuleType(name)
    module.__file__ = path
    sys.modules[name] = module
    try:
        exec(code, module.__dict__)
        instance = module.Spider()
        instance.siteKey = site_key
        for helper in _LOCAL_BRIDGE_NAMES - {"Proxy"}:
            setattr(instance, helper, _no_local_bridge)
        init(instance, extend)
        return playerContent(instance, flag, episode, vip_flags)
    finally:
        sys.modules.pop(name, None)


def download(path, api):
    # Spider.init() calls this once for every name returned by getDependence(), so the
    # contract is "materialise one dependency .py file at path".  Two sources exist:
    #   * http(s): fetch it, following redirects manually (redirect() already bounds
    #     each hop by timeout and the whole chain by maxHops).
    #   * anything else: the api string *is* the source, matching the inline-script
    #     convention the loader uses for non-http sites.
    # An error body must not be written: it would replace a previously cached, valid
    # copy with an HTML error page, and SourceFileLoader would then report a confusing
    # SyntaxError instead of the real download failure.  writeFile() is atomic, so a
    # raised error leaves any existing file untouched.
    # A 3xx status without a Location header also has to be rejected here rather than
    # written: redirect() returns that response only when there is nowhere left to go,
    # so its body is a redirect stub, not the dependency source.
    if api.startswith('http'):
        rsp = redirect(api)
        if rsp.status_code >= 300:
            raise ValueError(f'download failed ({rsp.status_code}): {api}')
        writeFile(path, rsp.content)
    elif '://' in api:
        # Such a source cannot be the script itself.  Writing the URL text would cache a
        # file that only fails later as a SyntaxError from SourceFileLoader, so a bad
        # getDependence() (for example one that returns a full 'file://' path) would
        # leave a permanently broken cache entry behind.  Raise the real reason instead;
        # Spider.init() logs it and continues.
        raise ValueError(f'download source is not http(s): {api}')
    else:
        writeFile(path, str.encode(api))


def str2json(content):
    # Deliberately strict: every caller passes JSON that the Java bridge produced, so
    # a decode failure means the contract was broken and must not be swallowed into a
    # silent empty result.  Only the error shape is normalised here, so callers and
    # the diagnostic log get one bounded, payload-free message instead of a raw
    # JSONDecodeError/TypeError running to arbitrary length.
    try:
        return json.loads(content)
    except Exception as error:
        raise ValueError(f'str2json: invalid JSON payload: {error}') from None


def getDependence(ru):
    # getDependence is a WebHTV bridge extension, not part of the TVBox/"cat" Python
    # spider contract.  The bundled base/spider.py supplies a default, but a
    # single-file spider that does not inherit from it has no such attribute, and
    # calling it raises AttributeError inside Spider.init().  PyLoader then degrades
    # the site to an all-empty SpiderNull, so home/category/search silently show
    # nothing.  Treat "not implemented" as "no dependencies".
    # Use getattr rather than try/except AttributeError so a real getDependence()
    # that raises internally still surfaces instead of being swallowed here.
    getter = getattr(ru, 'getDependence', None)
    if getter is None:
        return []
    return getter() if callable(getter) else getter


def getName(ru):
    result = ru.getName()
    return result


def optionalBool(ru, name, *args):
    # Shared rule for the optional boolean bridge extensions: Spider.java calls these
    # from the web-sniffer path, but a spider that does not inherit base/spider.py has
    # no such attribute, and an unguarded call raises AttributeError.  Absent (or
    # present-but-not-callable) means "no opinion", i.e. false, while a present
    # implementation's own exception still surfaces instead of being swallowed here.
    getter = getattr(ru, name, None)
    if not callable(getter):
        return False
    return bool(getter(*args))


def manualVideoCheck(ru):
    return optionalBool(ru, 'manualVideoCheck')


def isVideoFormat(ru, url):
    return optionalBool(ru, 'isVideoFormat', url)


def init(ru, extend):
    ru.init(extend)


def homeContent(ru, filter):
    result = ru.homeContent(filter)
    formatJo = json.dumps(result, ensure_ascii=False)
    return formatJo


def homeVideoContent(ru):
    result = ru.homeVideoContent()
    formatJo = json.dumps(result, ensure_ascii=False)
    return formatJo


def categoryContent(ru, tid, pg, filter, extend):
    result = ru.categoryContent(tid, pg, filter, str2json(extend))
    formatJo = json.dumps(result, ensure_ascii=False)
    return formatJo


def detailContent(ru, array):
    result = ru.detailContent(str2json(array))
    formatJo = json.dumps(result, ensure_ascii=False)
    return formatJo


def searchContent(ru, key, quick, pg="1"):
    result = ru.searchContent(key, quick, pg)
    formatJo = json.dumps(result, ensure_ascii=False)
    return formatJo


def playerContent(ru, flag, id, vipFlags):
    result = ru.playerContent(flag, id, str2json(vipFlags))
    formatJo = json.dumps(result, ensure_ascii=False)
    return formatJo


def playerContentForPreload(ru, flag, id, vipFlags, bypassLocalProxyRewrite):
    if not bypassLocalProxyRewrite:
        return playerContent(ru, flag, id, vipFlags)
    config = getattr(ru, "_localProxyConfig", None)
    if not callable(getattr(ru, "_apply_local_proxy", None)) or not isinstance(config, dict) or not config:
        raise RuntimeError("local proxy rewrite bypass unavailable")
    missing = object()
    previous = vars(ru).get("_apply_local_proxy", missing)
    try:
        ru._apply_local_proxy = lambda result, play_id: result
        return playerContent(ru, flag, id, vipFlags)
    finally:
        if previous is missing:
            del ru._apply_local_proxy
        else:
            ru._apply_local_proxy = previous


def liveContent(ru, url):
    result = ru.liveContent(url)
    return result


def localProxy(ru, param):
    result = ru.localProxy(str2json(param))
    return result


def action(ru, action):
    result = ru.action(action)
    formatJo = json.dumps(result, ensure_ascii=False)
    return formatJo



def subtitle_init(ru, config):
    result = ru.init(str2json(config) if isinstance(config, str) and config.strip().startswith(('{', '[')) else config)
    return json.dumps(result if result is not None else {"code": 0, "data": {}}, ensure_ascii=False)


def subtitle_search(ru, request):
    result = ru.search(str2json(request))
    return json.dumps(result, ensure_ascii=False)


def subtitle_resolve(ru, request):
    result = ru.resolve(str2json(request))
    return json.dumps(result, ensure_ascii=False)

def destroy(ru, owner=None):
    try:
        ru.destroy()
    finally:
        if owner is not None:
            _unregister_entry(owner)


def danmaku(ru, id, emitter):
    emit_fn = getattr(emitter, "emit", None)
    if not callable(emit_fn):
        raise TypeError("Danmaku emitter must expose emit(json)")
    closed = False

    def emit_item(item):
        if closed:
            return
        if isinstance(item, dict):
            payload = json.dumps(item, ensure_ascii=False, allow_nan=False)
        elif isinstance(item, str):
            parsed = json.loads(item)
            if not isinstance(parsed, dict):
                raise TypeError("Danmaku callback requires a JSON object")
            payload = json.dumps(parsed, ensure_ascii=False, allow_nan=False)
        else:
            raise TypeError("Danmaku callback requires a JSON object")
        if not closed:
            emit_fn(payload)

    try:
        stop = ru.danmaku(id, emit_item)
    except BaseException:
        closed = True
        raise
    if not callable(stop):
        closed = True
        raise TypeError("danmaku must return a stop function")

    def close():
        nonlocal closed
        if closed:
            return
        closed = True
        stop()

    return close


def run():
    pass


if __name__ == '__main__':
    run()
