import pathlib, sys, threading, unittest
ROOT = pathlib.Path(__file__).resolve().parents[3]
sys.path.insert(0, str(ROOT / "src/main/python"))
import app

class JavaEmitter:
    def __init__(self):
        self.items = []
        self.stopped = 0
    def emit(self, text):
        self.items.append(text)
    def close(self):
        self.stopped += 1

class SpiderLifetimeTest(unittest.TestCase):
    def test_destroy_stops_registered_and_late_returning_subscription(self):
        entered = threading.Event()
        release = threading.Event()
        handles = []
        class Plugin:
            def danmaku(self, ident, emit):
                def stop():
                    handles.append("stopped")
                    emit.close()
                handles.append(stop)
                if ident == "late":
                    entered.set()
                    release.wait(2)
                return stop
            def destroy(self):
                handles.append("destroyed")
        plugin = Plugin()
        emitter = JavaEmitter()
        class Runtime:
            def danmaku(self, ident, callback):
                return plugin.danmaku(ident, emitter)
        proxy = Runtime()
        stop = app.danmaku(proxy, "active", emitter)
        stop()
        stop()
        self.assertEqual(1, sum(value == "stopped" for value in handles))
        self.assertEqual(1, emitter.stopped)
        app.danmaku(proxy, "late", JavaEmitter())
        self.assertTrue(entered.is_set())
        late_stop = handles[-1]
        release.set()
        late_stop()
        self.assertEqual(2, sum(value == "stopped" for value in handles))

if __name__ == "__main__":
    unittest.main()
