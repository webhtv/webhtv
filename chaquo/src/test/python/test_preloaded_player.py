import importlib.util
import json
import pathlib
import sys
import tempfile
import types
import unittest


def load_app():
    stub = types.ModuleType("requests")
    previous = sys.modules.get("requests")
    sys.modules["requests"] = stub
    try:
        path = pathlib.Path(__file__).parents[2] / "main/python/app.py"
        spec = importlib.util.spec_from_file_location("preload_app_test", path)
        app = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(app)
        return app
    finally:
        if previous is None:
            sys.modules.pop("requests", None)
        else:
            sys.modules["requests"] = previous


class PreloadedPlayerTest(unittest.TestCase):
    def test_parallel_speculation_has_its_own_script_globals_and_instance(self):
        app = load_app()
        source = '''counter = 0
class Spider:
    def init(self, extend):
        self.extend = extend
    def playerContent(self, flag, episode, vip):
        global counter
        counter += 1
        return {"counter": counter, "content": self.extend, "flag": flag, "episode": episode, "vip": vip}
'''
        with tempfile.TemporaryDirectory() as directory:
            path = pathlib.Path(directory) / "known.py"
            foreground, owner = app.spider(directory, source, "known.py")
            foreground.init("foreground")
            self.assertEqual(1, foreground.playerContent("f", "a", [])["counter"])
            before = set(sys.modules)
            out = json.loads(app.preload_player_content(str(path), "fixture_site", "background", "f", "b", '["x"]'))
            self.assertEqual({"counter": 1, "content": "background", "flag": "f", "episode": "b", "vip": ["x"]}, out)
            self.assertEqual(before, set(sys.modules))
            self.assertEqual(2, foreground.playerContent("f", "a", [])["counter"])
            self.assertEqual(source, path.read_text())
            app._unregister_entry(owner)


    def test_declared_local_proxy_is_rejected_before_script_execution(self):
        app = load_app()
        source = "raise AssertionError('must not execute')\nproxy = Spider.getProxyUrl"
        self.assertIsNone(app.preload_player_content("probe.py", "site", "", "line", "episode", "[]", source))
        direct_bridge = "from com.github.catvod import Proxy\nraise AssertionError('must not execute')"
        self.assertIsNone(app.preload_player_content("probe.py", "site", "", "line", "episode", "[]", direct_bridge))


    def test_foreground_version_is_from_exact_compiled_bytes_even_with_stale_pyc(self):
        import hashlib
        import os
        import py_compile
        app = load_app()
        first = 'class Spider:\n    marker = 1\n'
        second = first.replace('1', '2')
        with tempfile.TemporaryDirectory() as directory:
            path = pathlib.Path(directory) / 'same_version.py'
            path.write_bytes(first.encode())
            previous = path.stat()
            py_compile.compile(str(path), doraise=True)
            write_file = app.writeFile
            def write_preserving_timestamp(filename, data):
                write_file(filename, data)
                os.utime(filename, ns=(previous.st_atime_ns, previous.st_mtime_ns))
            app.writeFile = write_preserving_timestamp
            instance, version = app.spider_with_version(directory, second, 'same_version.py')
            self.assertEqual(2, instance.marker)
            self.assertEqual(hashlib.sha256(second.encode()).hexdigest(), version)
            app._unregister_entry(app.spider_entry_owner(instance))


    def test_loader_preserves_local_entry_isolation_when_tracking_disabled(self):
        app = load_app()
        script = "if 'seen' not in globals():\n    seen = []\nclass Spider:\n    tokens = seen\n"
        with tempfile.TemporaryDirectory() as directory:
            first, first_owner = app.spider(directory, script, 'legacy_state.py')
            first.tokens.append(1)
            second, second_owner = app.spider(directory, script, 'legacy_state.py')
            self.assertIsNot(first.tokens, second.tokens)
            self.assertEqual([1], first.tokens)
            self.assertEqual([], second.tokens)
            app._unregister_entry(first_owner)
            app._unregister_entry(second_owner)


class ClientProxyWrapper:
    def __init__(self):
        self._localProxyConfig = {"enabled": True}
        self.requests = []
        self.posts = []
        self.failure = None
        self.payload = {
            "parse": 0, "url": "https://media.invalid/video", "header": {"Referer": "fixture"},
            "multiUrls": [{"name": "原画", "url": "https://media.invalid/original"}],
            "danmaku": "fixture-danmaku", "subtitles": [{"url": "fixture-subtitle"}],
            "extension": {"nested": [1, False, None]},
        }

    def init(self, extend):
        if self.failure == "init":
            raise RuntimeError("fixture init failed")
        self._localProxyConfig = json.loads(extend)["local_proxy_config"]

    def _play(self, play_id):
        proxy_type = "client-proxy" if self._localProxyConfig else ""
        self.requests.append({"id": str(play_id or ""), "type": proxy_type})
        return self.payload

    def post(self, path, payload):
        self.posts.append((path, payload))
        return dict(payload, url="http://127.0.0.1/rewritten")

    def _apply_local_proxy(self, result, play_id):
        return self.post("/player", result)

    def playerContent(self, flag, episode, vip):
        if self.failure == "init":
            self.init("{}")
        if self.failure == "player":
            raise RuntimeError("fixture player failed")
        self.arguments = (flag, episode, vip)
        return self._apply_local_proxy(self._play(episode), episode)


class WorkerPlayerContentTest(unittest.TestCase):
    def test_helper_is_available(self):
        self.assertTrue(callable(getattr(load_app(), "playerContentForPreload", None)))

    def test_false_keeps_existing_rewrite_and_supports_unconfigured_spiders(self):
        app = load_app()
        wrapper = ClientProxyWrapper()
        result = app.playerContentForPreload(wrapper, "line", "1@episode", "[]", False)
        self.assertEqual(app.playerContent(ClientProxyWrapper(), "line", "1@episode", "[]"), result)
        self.assertEqual(1, len(wrapper.posts))
        plain = types.SimpleNamespace(playerContent=lambda flag, episode, vip: {"vip": vip})
        self.assertEqual('{"vip": ["x"]}', app.playerContentForPreload(plain, "f", "id", '["x"]', False))

    def test_true_preserves_client_proxy_config_requests_and_all_payload_sidecars(self):
        app = load_app()
        wrapper = ClientProxyWrapper()
        app.init(wrapper, '{"local_proxy_config": {"enabled": true, "slots": ["fixture"]}}')
        config = wrapper._localProxyConfig
        config_before = json.dumps(config, sort_keys=True)
        payload_before = json.dumps(wrapper.payload, ensure_ascii=False)
        result = app.playerContentForPreload(wrapper, "line", "1@episode", '["vip"]', True)
        self.assertEqual(payload_before, result)
        self.assertEqual(wrapper.payload, json.loads(result))
        self.assertEqual([{"id": "1@episode", "type": "client-proxy"}], wrapper.requests)
        self.assertEqual(("line", "1@episode", ["vip"]), wrapper.arguments)
        self.assertIs(config, wrapper._localProxyConfig)
        self.assertEqual(config_before, json.dumps(config, sort_keys=True))
        self.assertEqual([], wrapper.posts)
        self.assertNotIn("_apply_local_proxy", vars(wrapper))
        self.assertIs(ClientProxyWrapper._apply_local_proxy, wrapper._apply_local_proxy.__func__)

    def test_true_restores_exact_prior_instance_override(self):
        app = load_app()
        wrapper = ClientProxyWrapper()
        calls = []
        previous = lambda result, play_id: calls.append(play_id) or result
        wrapper._apply_local_proxy = previous
        self.assertEqual(wrapper.payload, json.loads(app.playerContentForPreload(wrapper, "f", "id", "[]", True)))
        self.assertIs(previous, vars(wrapper)["_apply_local_proxy"])
        self.assertEqual([], calls)

    def test_true_restores_method_on_player_init_and_serialization_failures(self):
        app = load_app()
        for failure in ("player", "init", "serialization"):
            for instance_override in (False, True):
                with self.subTest(failure=failure, instance_override=instance_override):
                    wrapper = ClientProxyWrapper()
                    wrapper.failure = failure
                    if failure == "serialization":
                        wrapper.payload = {"unsupported": object()}
                    previous = lambda result, play_id: result
                    if instance_override:
                        wrapper._apply_local_proxy = previous
                    config = wrapper._localProxyConfig
                    with self.assertRaises((RuntimeError, TypeError)):
                        app.playerContentForPreload(wrapper, "f", "id", "[]", True)
                    self.assertIs(config, wrapper._localProxyConfig)
                    self.assertEqual([], wrapper.posts)
                    if instance_override:
                        self.assertIs(previous, vars(wrapper)["_apply_local_proxy"])
                    else:
                        self.assertNotIn("_apply_local_proxy", vars(wrapper))
                        self.assertIs(ClientProxyWrapper._apply_local_proxy, wrapper._apply_local_proxy.__func__)

    def test_true_rejects_unsupported_wrappers_before_player_execution(self):
        app = load_app()
        for config in (None, {}, [], "configured"):
            with self.subTest(config_type=type(config).__name__):
                wrapper = ClientProxyWrapper()
                wrapper._localProxyConfig = config
                with self.assertRaises(RuntimeError):
                    app.playerContentForPreload(wrapper, "f", "id", "[]", True)
                self.assertEqual([], wrapper.requests)
                self.assertEqual([], wrapper.posts)
                self.assertNotIn("_apply_local_proxy", vars(wrapper))
        for hook in (None, "not callable"):
            with self.subTest(hook_type=type(hook).__name__):
                wrapper = ClientProxyWrapper()
                wrapper._apply_local_proxy = hook
                with self.assertRaises(RuntimeError):
                    app.playerContentForPreload(wrapper, "f", "id", "[]", True)
                self.assertIs(hook, vars(wrapper)["_apply_local_proxy"])
                self.assertEqual([], wrapper.requests)
                self.assertEqual([], wrapper.posts)
        unsupported = types.SimpleNamespace(playerContent=lambda *args: self.fail("must not execute"))
        with self.assertRaises(RuntimeError):
            app.playerContentForPreload(unsupported, "f", "id", "[]", True)


if __name__ == '__main__':
    unittest.main()
