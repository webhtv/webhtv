import os
import requests
from importlib.machinery import SourceFileLoader
from importlib.util import module_from_spec, spec_from_loader
import ast
import json
import hashlib
import sys
import types
import uuid


def spider(cache, api, file_name=None):
    name = file_name or os.path.basename(api)
    path = cache + '/' + name
    download(path, api)
    name = name.split('.')[0]
    return SourceFileLoader(name, path).load_module().Spider()


def spider_with_version(cache, api, file_name=None):
    name = file_name or os.path.basename(api)
    path = cache + '/' + name
    download(path, api)
    name = name.split('.')[0]
    with open(path, "rb") as source:
        snapshot = source.read()
    code = compile(snapshot, path, "exec")
    spec = spec_from_loader(name, SourceFileLoader(name, path))
    previous = sys.modules.get(name)
    module = previous if previous is not None else module_from_spec(spec)
    sys.modules[name] = module
    try:
        exec(code, module.__dict__)
        return module.Spider(), hashlib.sha256(snapshot).hexdigest()
    except BaseException:
        if previous is None:
            sys.modules.pop(name, None)
        else:
            sys.modules[name] = previous
        raise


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
        return module.Spider()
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
    if api.startswith('http'):
        writeFile(path, redirect(api).content)
    else:
        writeFile(path, str.encode(api))


def writeFile(path, content):
    with open(path, 'wb') as f:
        f.write(content)


def redirect(url):
    rsp = requests.get(url, allow_redirects=False, verify=False)
    if 'Location' in rsp.headers:
        return redirect(rsp.headers['Location'])
    else:
        return rsp


def str2json(content):
    return json.loads(content)


def getDependence(ru):
    result = ru.getDependence()
    return result


def getName(ru):
    result = ru.getName()
    return result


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


def destroy(ru):
    ru.destroy()


def run():
    pass


if __name__ == '__main__':
    run()
