import importlib.util
import json
import pathlib
import sys
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[3]
sys.path.insert(0, str(ROOT / "src/main/python"))
import app


class JavaShapedEmitter:
    def __init__(self):
        self.items = []
        self.detached = False

    def emit(self, text):
        if not self.detached:
            self.items.append(json.loads(text))


class Plugin:
    def __init__(self, result=None):
        self.callback = None
        self.stops = 0
        self.result = result

    def danmaku(self, ident, emit):
        self.ident = ident
        self.callback = emit
        emit({"text": "probe", "type": 1, "size": 42.5, "colors": [1, 16777215]})
        emit({"state": "ready", "msg": "connected"})
        return self.result if self.result is not None else self.stop

    def stop(self):
        self.stops += 1


class SpiderDanmakuBridgeTest(unittest.TestCase):
    def setUp(self):
        self.emitter = JavaShapedEmitter()
        self.plugin = Plugin()
        self.stop = app.danmaku(self.plugin, "room/one", self.emitter)

    def test_noncallable_java_emitter_receives_rich_content_and_state(self):
        self.assertFalse(callable(self.emitter))
        self.assertEqual(self.plugin.ident, "room/one")
        self.assertEqual(self.emitter.items, [
            {"text": "probe", "type": 1, "size": 42.5, "colors": [1, 16777215]},
            {"state": "ready", "msg": "connected"},
        ])

    def test_serialized_content_and_all_states(self):
        self.plugin.callback('{"text":"serialized"}')
        self.plugin.callback('{"state":"retrying","msg":"again"}')
        self.plugin.callback('{"state":"error","msg":"offline"}')
        self.assertEqual(self.emitter.items[2:], [
            {"text": "serialized"},
            {"state": "retrying", "msg": "again"},
            {"state": "error", "msg": "offline"},
        ])

    def test_invalid_serialized_input_never_reaches_java_emitter(self):
        initial = list(self.emitter.items)
        for value in ["{broken", "[]", "null", '"text"', '{"size":NaN}', '{"size":Infinity}']:
            with self.subTest(value=value):
                with self.assertRaises((ValueError, TypeError)):
                    self.plugin.callback(value)
        for value in [[], 1, None, {"size": float("nan")}]:
            with self.subTest(value=value):
                with self.assertRaises((ValueError, TypeError)):
                    self.plugin.callback(value)
        self.assertEqual(self.emitter.items, initial)

    def test_late_callback_detaches_before_stop_and_stop_is_once(self):
        initial = list(self.emitter.items)
        self.stop()
        self.stop()
        self.plugin.callback({"text": "late"})
        self.plugin.callback("not json")
        self.assertEqual(self.plugin.stops, 1)
        self.assertEqual(self.emitter.items, initial)

    def test_java_detached_emitter_ignores_late_callback(self):
        initial = list(self.emitter.items)
        self.emitter.detached = True
        self.plugin.callback({"text": "late-before-python-stop"})
        self.assertEqual(self.emitter.items, initial)
        self.stop()

    def test_rejected_start_detaches_saved_callback(self):
        class RejectedPlugin:
            def danmaku(plugin, ident, emit):
                plugin.callback = emit
                raise RuntimeError("rejected")
        plugin = RejectedPlugin()
        with self.assertRaises(RuntimeError):
            app.danmaku(plugin, "room", self.emitter)
        initial = list(self.emitter.items)
        plugin.callback({"text": "late-from-rejection"})
        self.assertEqual(self.emitter.items, initial)

    def test_invalid_stop_detaches_saved_callback(self):
        plugin = Plugin(result=42)
        with self.assertRaises(TypeError):
            app.danmaku(plugin, "room", self.emitter)
        initial = list(self.emitter.items)
        plugin.callback({"text": "late-from-invalid-stop"})
        self.assertEqual(self.emitter.items, initial)

    def test_callable_fixture_does_not_replace_java_interface(self):
        with self.assertRaises(TypeError):
            app.danmaku(Plugin(), "room", lambda text: None)


if __name__ == "__main__":
    unittest.main()
