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


if __name__ == '__main__':
    unittest.main()
